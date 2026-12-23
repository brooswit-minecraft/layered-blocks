import hashlib
import io
import json
import tempfile
import unittest
import zipfile
from pathlib import Path
from unittest import mock
from urllib.error import HTTPError, URLError

import curseforge_release as cr
import distribution

ROOT = Path(__file__).resolve().parents[1]
OFF = "curseforge_publishing=disabled\ncurseforge_project_id=\ncurseforge_project_slug=\n"
ON = "curseforge_publishing=enabled\ncurseforge_project_id=1234\ncurseforge_project_slug=some-mod\n"
VERSIONS = [{"id": n, "gameVersionTypeID": 1, "name": name, "slug": name}
            for n, name in enumerate(cr.GAME_VERSION_NAMES)]


def make_jar(version="0.8.0", mod="layeredslopes", minecraft="[1.21.1]", extra=""):
    toml = f'''[[mods]]
modId="{mod}"
version="{version}"
[[dependencies.{mod}]]
modId="neoforge"
type="required"
versionRange="[21.1.250,)"
[[dependencies.{mod}]]
modId="minecraft"
type="required"
versionRange="{minecraft}"
{extra}'''
    out = io.BytesIO()
    with zipfile.ZipFile(out, "w") as archive:
        archive.writestr("META-INF/neoforge.mods.toml", toml)
    return out.getvalue()


def make_release(jar, version="0.8.0", **overrides):
    value = {"tag_name": f"v{version}", "draft": False, "prerelease": False, "body": "### Fixed\n- a thing",
             "assets": [{"name": f"layeredslopes-{version}.jar",
                         "digest": "sha256:" + hashlib.sha256(jar).hexdigest()}]}
    value.update(overrides)
    return value


class Response(io.BytesIO):
    def __init__(self, body, status=200):
        super().__init__(body)
        self.status = status


class FakeCurseForge:
    def __init__(self, answer=b'{"id": 20402}', status=200, versions=VERSIONS):
        self.answer, self.status, self.versions, self.requests = answer, status, versions, []

    def __call__(self, request, timeout=None):
        self.requests.append(request)
        if request.get_method() == "GET":
            return Response(json.dumps(self.versions).encode())
        if isinstance(self.answer, Exception):
            raise self.answer
        return Response(self.answer, self.status)

    @property
    def uploads(self):
        return [r for r in self.requests if r.get_method() == "POST"]


class Base(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.dir = Path(folder.name)
        self.jar = make_jar()

    def write(self, release=None, jar=None, version="0.8.0", settings=OFF):
        jar = self.jar if jar is None else jar
        (self.dir / f"layeredslopes-{version}.jar").write_bytes(jar)
        (self.dir / "release.json").write_text(json.dumps(release or make_release(jar, version)))
        (self.dir / "settings").write_text(settings)

    def run_main(self, command, fetch, **environ):
        environ = {"VERSION": "0.8.0", **environ}
        with mock.patch("sys.stdout", new_callable=io.StringIO) as out, mock.patch.dict("os.environ", clear=True):
            cr.main([command, str(self.dir / "release.json"), str(self.dir)], environ, self.dir / "settings", fetch)
        return out.getvalue()

    def planned(self):
        """The hash the plan job would hand to the send job for what is on disk now."""
        output = self.dir / "plan-output"
        output.write_text("")
        with mock.patch("sys.stdout", io.StringIO()), mock.patch.dict("os.environ", {"GITHUB_OUTPUT": str(output)}):
            cr.main(["plan", str(self.dir / "release.json"), str(self.dir)], {"VERSION": "0.8.0"},
                    self.dir / "settings", FakeCurseForge())
        return dict(line.split("=", 1) for line in output.read_text().splitlines())["plan"]

    def approved(self, **extra):
        return {"APPROVED_PLAN": self.planned(), "CURSEFORGE_TOKEN": "t", **extra}

    def assertStops(self, words, call, *args, **kwargs):
        with self.assertRaises(SystemExit) as stopped:
            call(*args, **kwargs)
        self.assertIn(words, str(stopped.exception.code))


class SettingsTest(Base):
    def test_checked_in_settings_are_off_with_no_project(self):
        settings = cr.read_settings((ROOT / "distribution.properties").read_text())
        self.assertEqual(settings, {"enabled": False, "project": "", "slug": ""})

    def test_enabled_needs_both_project_values(self):
        self.assertEqual(cr.read_settings(ON), {"enabled": True, "project": "1234", "slug": "some-mod"})
        self.assertStops("without both", cr.read_settings, ON.replace("1234", ""))
        self.assertStops("without both", cr.read_settings, ON.replace("some-mod", ""))

    def test_unclear_settings_stop(self):
        for text in ("", OFF + "curseforge_publishing=enabled\n", OFF.replace("disabled", "true"),
                     ON.replace("1234", "0"), ON.replace("1234", "12/../9"), ON.replace("some-mod", "Some Mod")):
            with self.subTest(text=text), self.assertRaises(SystemExit):
                cr.read_settings(text)


class ReleaseTypeTest(Base):
    def test_kept_from_github(self):
        self.assertEqual(distribution.release_type(False, "0.8.0"), "release")
        self.assertEqual(distribution.release_type(True, "0.8.0"), "beta")
        self.assertEqual(distribution.release_type(True, "0.8.0-beta.1"), "beta")
        self.assertEqual(distribution.release_type(True, "0.8.0-alpha.1"), "alpha")

    def test_prerelease_version_marked_as_full_release_stops(self):
        self.assertStops("prerelease version", distribution.release_type, False, "0.8.0-alpha.1")


class CheckReleaseTest(Base):
    def test_exact_asset_passes(self):
        self.write()
        self.assertEqual(cr.check_release(make_release(self.jar), "0.8.0", self.dir), self.jar)

    def test_other_bytes_stop(self):
        self.write(jar=self.jar + b"x")
        self.assertStops("not the file GitHub published", cr.check_release, make_release(self.jar), "0.8.0", self.dir)

    def test_missing_digest_draft_wrong_tag_and_missing_jar_stop(self):
        self.write()
        no_digest = make_release(self.jar, assets=[{"name": "layeredslopes-0.8.0.jar"}])
        for release in (no_digest, make_release(self.jar, draft=True), make_release(self.jar, tag_name="v0.7.0"),
                        make_release(self.jar, assets=[]), make_release(self.jar, prerelease=None)):
            with self.subTest(release=release), self.assertRaises(SystemExit):
                cr.check_release(release, "0.8.0", self.dir)

    def test_published_sha512_file_must_match(self):
        self.write()
        release = make_release(self.jar)
        release["assets"].append({"name": "layeredslopes-0.8.0.jar.sha512"})
        checksum = self.dir / "layeredslopes-0.8.0.jar.sha512"
        checksum.write_text(hashlib.sha512(self.jar).hexdigest() + "  layeredslopes-0.8.0.jar\n")
        cr.check_release(release, "0.8.0", self.dir)
        checksum.write_text("0" * 128 + "  layeredslopes-0.8.0.jar\n")
        self.assertStops(".sha512", cr.check_release, release, "0.8.0", self.dir)


class CheckJarTest(Base):
    def test_layered_blocks_needs_no_other_mod(self):
        self.assertEqual(cr.check_jar(self.jar, "0.8.0"), [])

    def test_wrong_identity_or_minecraft_stops(self):
        for jar in (make_jar(version="0.7.0"), make_jar(mod="other"), make_jar(minecraft="[1.21,1.22)"), b"no zip"):
            with self.subTest(), self.assertRaises(SystemExit):
                cr.check_jar(jar, "0.8.0")

    def test_relations_come_from_the_jar(self):
        extra = ('[[dependencies.layeredslopes]]\nmodId="base"\ntype="required"\n'
                 '[[dependencies.layeredslopes]]\nmodId="nice"\ntype="optional"\n')
        found = cr.check_jar(make_jar(extra=extra), "0.8.0")
        self.assertEqual(cr.relations(found, {"base": ("base-mod", 7), "nice": ("nice-mod", 8)}), [
            {"slug": "base-mod", "projectID": 7, "type": "requiredDependency"},
            {"slug": "nice-mod", "projectID": 8, "type": "optionalDependency"}])
        self.assertStops("no verified project", cr.relations, found, {"base": ("base-mod", 7)})
        self.assertStops("dependency type", cr.relations, [{"modId": "x", "type": "discouraged"}], {"x": ("x", 1)})


class PlanTest(Base):
    def test_never_contacts_curseforge(self):
        for settings in (OFF, ON):
            self.write(settings=settings)
            site = FakeCurseForge()
            self.assertIn("checked, not sent", self.run_main("plan", site))
            self.assertEqual(site.requests, [])

    def test_empty_notes_stop(self):
        self.write(make_release(self.jar, body=" "))
        self.assertStops("no notes", self.run_main, "plan", FakeCurseForge())


class SendTest(Base):
    def test_off_wrong_hash_or_no_token_sends_nothing(self):
        site = FakeCurseForge()
        self.write(settings=OFF)
        self.assertStops("disabled", self.run_main, "send", site, **self.approved())
        self.write(settings=ON)
        for plan in ("0" * 64, "", None):
            self.assertStops("isn't what the plan job checked", self.run_main, "send", site,
                             **self.approved(APPROVED_PLAN=plan))
        self.assertStops("CURSEFORGE_TOKEN", self.run_main, "send", site, **self.approved(CURSEFORGE_TOKEN=""))
        self.assertEqual(site.requests, [])

    def test_anything_that_changed_since_the_plan_sends_nothing(self):
        self.write(settings=ON)
        approved, site = self.approved(), FakeCurseForge()
        other = make_jar(extra="# another build\n")
        for change in ({"settings": ON.replace("1234", "1235")}, {"settings": ON.replace("some-mod", "other-mod")},
                       {"release": make_release(self.jar, body="other notes")},
                       {"release": make_release(self.jar, prerelease=True)}, {"jar": other}):
            self.write(**{"settings": ON, **change})
            with self.subTest(change=change):
                self.assertStops("isn't what the plan job checked", self.run_main, "send", site, **approved)
        self.write(settings=ON)
        with mock.patch.object(distribution, "code_revision", return_value="b" * 40):
            self.assertStops("isn't what the plan job checked", self.run_main, "send", site, **approved)
        self.assertEqual(site.requests, [])

    def test_unknown_game_version_sends_nothing(self):
        self.write(settings=ON)
        site = FakeCurseForge(versions=VERSIONS[1:])
        self.assertStops("1.21.1", self.run_main, "send", site, **self.approved())
        self.assertEqual(site.uploads, [])

    def test_sends_the_exact_jar_once(self):
        self.write(settings=ON)
        site = FakeCurseForge()
        text = self.run_main("send", site, **self.approved())
        self.assertIn("20402", text)
        self.assertIn("not public yet", text)
        [request] = site.uploads
        self.assertEqual(request.full_url, "https://minecraft.curseforge.com/api/projects/1234/upload-file")
        self.assertEqual(request.get_header("X-api-token"), "t")
        self.assertIn(self.jar, request.data)
        metadata = json.loads(request.data.split(b"\r\n\r\n", 1)[1].split(b"\r\n--", 1)[0])
        self.assertEqual(metadata, {
            "changelog": "### Fixed\n- a thing", "changelogType": "markdown", "displayName": "Layered Blocks 0.8.0",
            "gameVersionNames": ["1.21.1", "NeoForge", "Client", "Server"], "releaseType": "release",
            "isMarkedForManualRelease": False})

    def test_anything_but_a_file_id_is_never_success_or_retried(self):
        url = "https://minecraft.curseforge.com/"
        cases = [
            (b"{}", "unknown whether"), (b"<html>", "unknown whether"), (b'{"id": true}', "unknown whether"),
            (b'{"id": 0}', "unknown whether"), (b"[]", "unknown whether"),
            (URLError("lost"), "unknown whether"), (TimeoutError(), "unknown whether"),
            (HTTPError(url, 502, "", {}, io.BytesIO(b"")), "unknown whether"),
            (HTTPError(url, 302, "", {}, io.BytesIO(b"")), "unknown whether"),
            (HTTPError(url, 408, "", {}, io.BytesIO(b"")), "unknown whether"),
            (HTTPError(url, 403, "", {}, io.BytesIO(b"no\n::add-mask::x")), "refused the upload (HTTP 403): no ::add"),
        ]
        for answer, words in cases:
            with self.subTest(answer=answer):
                self.write(settings=ON)
                site = FakeCurseForge(answer)
                self.assertStops(words, self.run_main, "send", site, **self.approved())
                self.assertEqual(len(site.uploads), 1)

    def test_redirects_are_not_followed(self):
        self.assertIsNone(distribution.NoRedirect().redirect_request(None, None, 302, "", {}, "https://elsewhere"))


if __name__ == "__main__":
    unittest.main()
