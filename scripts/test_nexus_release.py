import contextlib
import hashlib
import io
import json
import tempfile
import unittest
import zipfile
from pathlib import Path
from unittest import mock
from urllib.error import HTTPError, URLError

import nexus_release as nr
from test_curseforge_release import Response, make_jar, make_release

OFF = "nexus_publishing=disabled\nnexus_mod_id=1624\nnexus_file_id=\n"
ON = "nexus_publishing=enabled\nnexus_mod_id=1624\nnexus_file_id=77\n"
NEEDS = """[[dependencies.layeredslopes]]
modId="othermod"
type="required"
versionRange="[0.3.0,)"
"""


def entry(number, version, category="main", scan="clean"):
    return {"id": str(number), "version": version, "category": category, "security_scan_status": scan}


class FakeNexus:
    """The reads and small writes around the upload. offline_nexus_upload.py covers the upload itself."""

    def __init__(self, versions=(), files=("77",), changelogs=(), requirements=()):
        self.versions, self.files = {"77": list(versions)}, list(files)
        self.changelogs, self.requirements, self.requests, self.fail = list(changelogs), list(requirements), [], {}

    def __call__(self, request, timeout=None):
        path = request.full_url.removeprefix(nr.API)
        self.requests.append((request.get_method(), path, json.loads(request.data) if request.data else None))
        if path in self.fail:
            raise self.fail[path]
        if path == "/games/minecraft/mods/1624":
            data = {"id": "900"}
        elif path == "/mods/900/files":
            data = {"mod_files": [{"id": f} for f in self.files]}
        elif path.startswith("/mod-files/"):
            data = {"versions": self.versions[path.split("/")[2]]}
        elif path.endswith("/dependencies/ranges"):
            data = {"dependency_definitions": self.requirements}
        elif path.startswith("/mods/900/changelogs"):
            data = [{"version": v} for v in self.changelogs]
        else:
            raise AssertionError(path)
        return Response(json.dumps({"data": data, "meta": {"total_count": len(self.changelogs)}}).encode())

    @property
    def writes(self):
        return [r for r in self.requests if r[0] != "GET"]


class Base(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.dir = Path(folder.name)
        self.jar = make_jar()
        self.write()

    def write(self, settings=ON, jar=None, version="0.8.0", **release):
        self.jar = jar or self.jar
        (self.dir / f"layeredslopes-{version}.jar").write_bytes(self.jar)
        (self.dir / "release.json").write_text(json.dumps(make_release(self.jar, version, **release)))
        (self.dir / "settings").write_text(settings)

    def run_step(self, command, site=None, **environ):
        environ = {"VERSION": "0.8.0", "NEWEST": "true", "NEXUSMODS_API_KEY": "the-key",
                   "APPROVED_SHA256": hashlib.sha256(self.jar).hexdigest(), **environ}
        (self.dir / "output").write_text("")
        self.printed = io.StringIO()
        with contextlib.redirect_stdout(self.printed), \
                mock.patch.dict("os.environ", {"GITHUB_OUTPUT": str(self.dir / "output")}):
            nr.main([command, str(self.dir / "release.json"), str(self.dir)], environ, self.dir / "settings",
                    site or self.no_contact, lambda seconds: None)
        return dict(line.split("=", 1) for line in (self.dir / "output").read_text().splitlines())

    def no_contact(self, request, timeout=None):
        raise AssertionError("contacted Nexus")

    def assertStops(self, text, *args, **kwargs):
        with self.assertRaises(SystemExit) as stopped:
            self.run_step(*args, **kwargs)
        self.assertIn(text, str(stopped.exception))
        self.assertNotIn("the-key", str(stopped.exception) + self.printed.getvalue())


class SettingsTest(unittest.TestCase):
    def test_shipped_settings_keep_sending_off(self):
        settings = nr.read_settings(nr.SETTINGS_FILE.read_text())
        self.assertEqual((settings["enabled"], settings["mod"]), (False, "1624"))

    def test_unclear_or_incomplete_settings_stop(self):
        for text in (OFF.replace("disabled", "yes"), OFF.replace("disabled", ""), OFF.replace("disabled", "enabled"),
                     ON.replace("77", "abc"), "nexus_mod_id=1\nnexus_file_id=2\n", ON + "nexus_publishing=enabled\n"):
            with self.subTest(text=text), self.assertRaises(SystemExit):
                nr.read_settings(text)


class ZipTest(unittest.TestCase):
    def test_zip_holds_only_the_same_bytes_every_time(self):
        jar = make_jar()
        data = nr.make_zip(jar, "layeredslopes-0.8.0.jar")
        self.assertEqual(data, nr.make_zip(jar, "layeredslopes-0.8.0.jar"))
        with zipfile.ZipFile(io.BytesIO(data)) as archive:
            self.assertEqual(archive.namelist(), ["layeredslopes-0.8.0.jar"])
            self.assertEqual(archive.read("layeredslopes-0.8.0.jar"), jar)


class PlanTest(Base):
    def test_plan_needs_no_key_and_contacts_nobody(self):
        self.write(OFF)
        self.assertEqual(self.run_step("plan", NEXUSMODS_API_KEY=""),
                         {"sha256": hashlib.sha256(self.jar).hexdigest(), "enabled": "false"})
        self.assertIn("disabled in distribution.properties", self.printed.getvalue())

    def test_a_changed_draft_or_mislabelled_release_stops(self):
        for change in ({"draft": True}, {"tag_name": "v0.8.1"}, {"assets": []}):
            self.write(**change)
            with self.subTest(change=change), self.assertRaises(SystemExit):
                self.run_step("plan")
        self.write(jar=make_jar("0.9.0-alpha.1"), version="0.9.0-alpha.1")
        with self.assertRaises(SystemExit):
            self.run_step("plan", VERSION="0.9.0-alpha.1")
        self.write(jar=make_jar())
        (self.dir / "layeredslopes-0.8.0.jar").write_bytes(self.jar + b"x")
        with self.assertRaises(SystemExit):
            self.run_step("plan")


class PrepareTest(Base):
    def test_disabled_stops_before_contact(self):
        self.write(OFF.replace("nexus_file_id=", "nexus_file_id=77"))
        for step in ("prepare", "finish"):
            self.assertStops("disabled", step)

    def test_missing_key_other_jar_and_debug_logging_stop_before_contact(self):
        self.assertStops("no NEXUSMODS_API_KEY", "prepare", NEXUSMODS_API_KEY="")
        self.assertStops("isn't the one checked", "prepare", APPROVED_SHA256="0" * 64)
        self.assertStops("isn't the one checked", "prepare", APPROVED_SHA256="")
        self.assertStops("debug logging", "prepare", RUNNER_DEBUG="1")

    def test_the_key_goes_only_to_nexus(self):
        for base in ("https://example.com/v3", "http://api.nexusmods.com/v3", "http://127.0.0.1.example.com/",
                     "https://api.nexusmods.com/v3/"):
            with self.subTest(base=base):
                self.assertStops("not Nexus's official address", "prepare", NEXUSMODS_API_BASE=base)

    def test_new_version_is_prepared_for_the_action(self):
        site = FakeNexus([entry(1, "0.7.0")])
        output = self.run_step("prepare", site)
        self.assertEqual({k: output[k] for k in ("send", "version", "file_id", "category", "update_mod_version")},
                         {"send": "true", "version": "0.8.0", "file_id": "77", "category": "main",
                          "update_mod_version": "true"})
        self.assertIn(hashlib.sha256(self.jar).hexdigest(), output["description"])
        self.assertLessEqual(len(output["description"]), 255)
        self.assertEqual(Path(output["filename"]).read_bytes(), nr.make_zip(self.jar, "layeredslopes-0.8.0.jar"))
        self.assertEqual(site.writes, [])

    def test_a_version_on_nexus_is_never_sent_again_whatever_its_category(self):
        for category in ("main", "optional", "old_version", "archived", "removed"):
            for name in ("0.8.0", "v0.8.0"):
                with self.subTest(category=category, name=name):
                    site = FakeNexus([entry(1, name, category)])
                    self.assertEqual(self.run_step("prepare", site)["send"], "false")

    def test_a_version_listed_twice_or_a_file_of_another_mod_stops(self):
        self.assertStops("2 times", "prepare", FakeNexus([entry(1, "0.8.0"), entry(2, "0.8.0")]))
        self.assertStops("not a file of mod 1624", "prepare", FakeNexus(files=["78"]))

    def test_no_answer_from_nexus_never_counts_as_not_there(self):
        for problem in (TimeoutError(), URLError("x"), HTTPError("u", 500, "", {}, io.BytesIO(b"the-reason")),
                        HTTPError("u", 401, "", {}, io.BytesIO(b"no"))):
            site = FakeNexus()
            site.fail["/mod-files/77/versions"] = problem
            with self.subTest(problem=problem):
                self.assertStops("Nexus", "prepare", site)
                self.assertNotIn("send=true", (self.dir / "output").read_text())

    def test_prereleases_and_older_versions_keep_the_page_version(self):
        self.assertEqual(self.run_step("prepare", FakeNexus(), NEWEST="false")["update_mod_version"], "false")
        self.write(jar=make_jar("0.9.0-alpha.1"), version="0.9.0-alpha.1", prerelease=True)
        output = self.run_step("prepare", FakeNexus(), VERSION="0.9.0-alpha.1")
        self.assertEqual((output["category"], output["update_mod_version"]), ("optional", "false"))


class FinishTest(Base):
    def test_what_nexus_lists_decides_not_what_the_action_said(self):
        for result in ("success", "failure", "skipped", "cancelled"):
            with self.subTest(result=result):
                site = FakeNexus([entry(5, "0.8.0")])
                self.run_step("finish", site, ACTION_RESULT=result)
                self.assertEqual([w[1] for w in site.writes], ["/mods/900/changelogs"])
                self.assertStops("it was not published", "finish", FakeNexus(), ACTION_RESULT=result)

    def test_changelog_is_added_once(self):
        site = FakeNexus([entry(5, "0.8.0")], changelogs=["0.8.0"])
        self.run_step("finish", site, ACTION_RESULT="skipped")
        self.assertEqual(site.writes, [])

    def test_quarantined_file_fails_the_run(self):
        self.assertStops("quarantined", "finish", FakeNexus([entry(5, "0.8.0", scan="quarantined")]))


class RequirementsTest(Base):
    def setUp(self):
        super().setUp()
        self.write(jar=make_jar(extra=NEEDS))

    def test_a_required_mod_must_be_known(self):
        with self.assertRaises(SystemExit) as stopped:
            self.run_step("plan")
        self.assertIn("othermod", str(stopped.exception))
        with mock.patch.object(nr, "OFF_SITE", {"othermod"}):
            self.run_step("plan")

    def test_required_range_starts_at_the_lowest_version_that_fits(self):
        site = FakeNexus([entry(5, "0.8.0")])
        site.versions["88"] = [entry(1, "0.2.9"), entry(3, "0.10.0"), entry(2, "0.3.1", "old_version"),
                               entry(4, "0.3.0", "removed"), entry(6, "0.3.0-alpha.1")]
        with mock.patch.object(nr, "NEXUS_FILES", {"othermod": "88"}):
            self.run_step("finish", site)
            self.assertEqual(site.writes[0], ("PUT", "/mod-file-versions/5/dependencies/ranges", {
                "dependency_definitions": [{"ranges": [{"min_version_id": "2", "max_version_id": None}]}]}))
            site.requirements, site.requests = [{"ranges": []}], []
            site.changelogs = ["0.8.0"]
            self.run_step("finish", site)
            self.assertEqual(site.writes, [])
            site.requirements, site.versions["88"] = [], [entry(1, "0.2.9")]
            self.assertStops("no othermod 0.3.0 or newer", "finish", site)


if __name__ == "__main__":
    unittest.main()
