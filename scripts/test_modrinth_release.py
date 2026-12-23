import hashlib
import io
import json
import unittest
from urllib.error import HTTPError

import modrinth_release as mr

JAR = b"layeredslopes-0.8.0.jar bytes"
SHA512 = hashlib.sha512(JAR).hexdigest()
SHA1 = hashlib.sha1(JAR).hexdigest()


def record(version="0.8.0", project="P", sha512=SHA512, sha1=SHA1, **overrides):
    value = {"id": "V1", "project_id": project, "version_number": version, "loaders": ["neoforge"],
             "game_versions": ["1.21.1"], "version_type": "release",
             "files": [{"hashes": {"sha512": sha512, "sha1": sha1}, "url": "https://cdn/x.jar",
                        "filename": "layeredslopes-0.8.0.jar"}]}
    value.update(overrides)
    return value


class FakeResponse(io.BytesIO):
    def __enter__(self):
        return self

    def __exit__(self, *exc):
        return False


def fake_fetch(routes):
    def fetch(request, timeout=None):
        for prefix, value in routes.items():
            if request.full_url.startswith(prefix):
                if isinstance(value, int):
                    raise HTTPError(request.full_url, value, "status", {}, None)
                return FakeResponse(json.dumps(value).encode())
        raise AssertionError(f"unexpected request {request.full_url}")
    return fetch


LIST = "https://api.modrinth.com/v2/project/P/version"
FILE = "https://api.modrinth.com/v2/version_file/"


class CheckTest(unittest.TestCase):
    def test_new_version(self):
        self.assertFalse(mr.check("P", "0.8.0", JAR, "t", fake_fetch({LIST: [], FILE: 404})))

    def test_same_file_already_published(self):
        self.assertTrue(mr.check("P", "0.8.0", JAR, "t", fake_fetch({LIST: [record()]})))

    def test_found_only_by_hash(self):
        self.assertTrue(mr.check("P", "0.8.0", JAR, "t", fake_fetch({LIST: [], FILE: record()})))

    def test_different_file_is_never_overwritten(self):
        with self.assertRaises(SystemExit):
            mr.check("P", "0.8.0", JAR, "t", fake_fetch({LIST: [record(sha512="other")]}))

    def test_file_in_another_project(self):
        with self.assertRaises(SystemExit):
            mr.check("P", "0.8.0", JAR, "t", fake_fetch({LIST: [], FILE: record(project="Q")}))


    def test_same_file_with_other_metadata_is_refused(self):
        with self.assertRaises(SystemExit):
            mr.check("P", "0.8.0", JAR, "t", fake_fetch({LIST: [record(version_type="beta")]}))


PROJECT = "https://api.modrinth.com/v2/project/P"


class IdentityTest(unittest.TestCase):
    def project(self, **overrides):
        value = {"id": "P", "slug": "layered-blocks", "project_type": "mod", "title": "Layered Blocks"}
        value.update(overrides)
        return value

    def test_layered_blocks_project(self):
        self.assertEqual(mr.identity("P", "t", fake_fetch({PROJECT: self.project()}))["slug"], "layered-blocks")

    def test_wrong_slug(self):
        with self.assertRaises(SystemExit):
            mr.identity("P", "t", fake_fetch({PROJECT: self.project(slug="dynamic-atmosphere")}))

    def test_slug_given_instead_of_id(self):
        with self.assertRaises(SystemExit):
            mr.identity("P", "t", fake_fetch({PROJECT: self.project(id="Q")}))

    def test_wrong_type(self):
        with self.assertRaises(SystemExit):
            mr.identity("P", "t", fake_fetch({PROJECT: self.project(project_type="modpack")}))


class VerifyTest(unittest.TestCase):
    def test_match(self):
        result = mr.verify("P", "0.8.0", JAR, "t", fetch=fake_fetch({FILE: record()}), sleep=lambda s: None)
        self.assertEqual(result["modrinth_version_id"], "V1")
        self.assertEqual(result["sha512"], SHA512)

    def test_never_appears(self):
        with self.assertRaises(SystemExit):
            mr.verify("P", "0.8.0", JAR, "t", attempts=2, fetch=fake_fetch({FILE: 404}), sleep=lambda s: None)

    def test_wrong_project(self):
        with self.assertRaises(SystemExit):
            mr.verify("P", "0.8.0", JAR, "t", attempts=1, fetch=fake_fetch({FILE: record(project="Q")}),
                      sleep=lambda s: None)

    def test_wrong_loader(self):
        with self.assertRaises(SystemExit) as raised:
            mr.verify("P", "0.8.0", JAR, "t", fetch=fake_fetch({FILE: record(loaders=["forge"])}),
                      sleep=lambda s: self.fail("metadata errors must not be retried"))
        self.assertIn("loaders", str(raised.exception))

    def test_wrong_game_version(self):
        with self.assertRaises(SystemExit):
            mr.verify("P", "0.8.0", JAR, "t", fetch=fake_fetch({FILE: record(game_versions=["1.21"])}),
                      sleep=lambda s: None)

    def test_wrong_channel(self):
        with self.assertRaises(SystemExit):
            mr.verify("P", "0.8.0", JAR, "t", fetch=fake_fetch({FILE: record(version_type="alpha")}),
                      sleep=lambda s: None)

    def test_wrong_sha1(self):
        with self.assertRaises(SystemExit):
            mr.verify("P", "0.8.0", JAR, "t", attempts=1, fetch=fake_fetch({FILE: record(sha1="x")}),
                      sleep=lambda s: None)


class SyncTest(unittest.TestCase):
    def make_api(self, status):
        state = {"environment": None, "status": status, "patches": []}

        def api(path, patch=None):
            if patch is not None:
                state["patches"].append((path, patch))
                state.update(patch)
                return None
            if path.startswith("/version_file/"):
                return {"id": "V1", "project_id": "P", "version_number": "0.8.0"}
            if path == "/version/V1":
                return {"environment": state["environment"]}
            return {"status": state["status"]}
        return api, state

    def test_sets_environment_without_submitting(self):
        api, state = self.make_api("draft")
        status = mr.sync(api, "P", "0.8.0", {"environment": "client_and_server", "submit_for_review": False},
                         SHA512, wait=lambda s: None)
        self.assertEqual(status, "draft")
        self.assertEqual(state["patches"], [("/version/V1", {"environment": "client_and_server"})])

    def test_submits_a_draft_when_asked(self):
        api, state = self.make_api("draft")
        status = mr.sync(api, "P", "0.8.0", {"environment": "client_and_server", "submit_for_review": True},
                         SHA512, wait=lambda s: None)
        self.assertEqual(status, "processing")


if __name__ == "__main__":
    unittest.main()
