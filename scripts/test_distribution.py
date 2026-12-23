"""Which events and releases may be sent, and the shape of the workflows that hold the credentials."""
import io
import json
import re
import tempfile
import unittest
from pathlib import Path
from unittest import mock

import distribution as d

ROOT = Path(__file__).resolve().parents[1]
WORKFLOWS = ROOT / ".github/workflows"
REPO = "brooswit-minecraft/layered-blocks"
MAIN = "refs/heads/main"
SHA = "a" * 40


def release_run(**overrides):
    run = {"event": "push", "head_branch": "main", "conclusion": "success", "head_sha": SHA,
           "head_repository": {"full_name": REPO}, "path": ".github/workflows/release.yml"}
    return {"workflow_run": {**run, **overrides}}


def release(version="0.8.0", commit=SHA, **overrides):
    bot = {"login": "github-actions[bot]"}
    return {"tag_name": f"v{version}", "target_commitish": commit, "draft": False, "prerelease": "-" in version,
            "author": bot, "assets": [{"name": f"layeredslopes-{version}.jar", "uploader": bot}], **overrides}


class AskedTest(unittest.TestCase):
    def test_finished_release_run_on_main_asks_to_send_its_commit(self):
        self.assertEqual(d.asked("workflow_run", release_run(), MAIN, REPO), {"commit": SHA, "send": True})

    def test_pull_request_fork_branch_failed_and_other_runs_stop(self):
        for wrong in ({"event": "pull_request"}, {"event": "workflow_dispatch"}, {"head_branch": "feature"},
                      {"head_repository": {"full_name": "someone/layered-blocks"}}, {"head_repository": None},
                      {"conclusion": "failure"}, {"conclusion": "cancelled"},
                      {"path": ".github/workflows/ci.yml"}, {"path": None}):
            with self.subTest(wrong=wrong), self.assertRaises(SystemExit):
                d.asked("workflow_run", release_run(**wrong), MAIN, REPO)

    def test_other_events_and_refs_stop(self):
        by_hand = {"inputs": {"version": "0.8.0", "send": True}}
        for name in ("pull_request", "pull_request_target", "push", "release", "schedule", "issue_comment"):
            with self.subTest(name=name), self.assertRaises(SystemExit):
                d.asked(name, {**release_run(), **by_hand}, MAIN, REPO)
        for ref in ("refs/pull/9/merge", "refs/heads/feature", "refs/tags/v0.8.0"):
            for name, event in (("workflow_run", release_run()), ("workflow_dispatch", by_hand)):
                with self.subTest(name=name, ref=ref), self.assertRaises(SystemExit):
                    d.asked(name, event, ref, REPO)

    def test_by_hand_only_checks_unless_send_is_on(self):
        for send, expected in ((False, False), (None, False), ("false", False), (True, True), ("true", True)):
            event = {"inputs": {"version": "0.8.0", "send": send}}
            self.assertEqual(d.asked("workflow_dispatch", event, MAIN, REPO), {"version": "0.8.0", "send": expected})
        for version in ("", "v0.8.0", "0.8", "0.8.0 x", "0.8.0\nsend=true", "../0.8.0"):
            with self.subTest(version=version), self.assertRaises(SystemExit):
                d.asked("workflow_dispatch", {"inputs": {"version": version}}, MAIN, REPO)


class PickTest(unittest.TestCase):
    def pick(self, request, *releases, commit=SHA):
        return d.pick(request, releases, lambda tag: commit)

    def test_the_release_made_by_that_run(self):
        old = release("0.7.0", "b" * 40)
        self.assertEqual(self.pick({"commit": SHA}, old, release()), "0.8.0")
        self.assertIsNone(self.pick({"commit": "c" * 40}, old, release()))
        self.assertIsNone(self.pick({"commit": SHA}, release(draft=True)))

    def test_moved_tag_or_two_releases_stop(self):
        with self.assertRaises(SystemExit):
            self.pick({"commit": SHA}, release(), commit="b" * 40)
        with self.assertRaises(SystemExit):
            self.pick({"commit": SHA}, release(), release("0.8.1"))
        with self.assertRaises(SystemExit):
            self.pick({"version": "0.9.0"}, release())

    def test_a_tag_that_is_no_version_stops(self):
        for tag in ("nightly", "0.8.0", "v0.8", "v0.8.0 x"):
            with self.subTest(tag=tag), self.assertRaisesRegex(SystemExit, "not a release version"):
                self.pick({"commit": SHA}, {**release(), "tag_name": tag})

    def test_a_release_or_jar_put_there_by_hand_stops(self):
        person = {"login": "someone"}
        jar = "layeredslopes-0.8.0.jar"
        for change in ({"author": person}, {"assets": [{"name": jar, "uploader": person}]}, {"assets": []},
                       {"assets": [{"name": jar}]}):
            for request in ({"commit": SHA}, {"version": "0.8.0"}):
                with self.subTest(change=change, request=request), self.assertRaises(SystemExit):
                    self.pick(request, release(**change))

    def test_newest_is_the_highest_full_release(self):
        releases = [release("0.9.0"), release("0.10.0"), release("0.11.0-alpha.1"), release("0.12.0", draft=True)]
        self.assertTrue(d.is_newest("0.10.0", releases))
        self.assertFalse(d.is_newest("0.9.0", releases))
        self.assertFalse(d.is_newest("0.11.0-alpha.1", releases))


class TagTest(unittest.TestCase):
    def test_only_a_tag_on_main_passes(self):
        with tempfile.TemporaryDirectory() as folder:
            def git(*args):
                return d.subprocess.run(["git", "-c", "user.name=t", "-c", "user.email=t@example.invalid",
                                         "-c", "commit.gpgsign=false", "-c", "tag.gpgsign=false", *args],
                                        cwd=folder, check=True, capture_output=True, text=True).stdout.strip()
            git("init", "-q", "-b", "main")
            git("commit", "-q", "--allow-empty", "-m", "one")
            git("tag", "-a", "v0.1.0", "-m", "annotated")
            git("checkout", "-q", "-b", "side")
            git("commit", "-q", "--allow-empty", "-m", "side")
            git("tag", "v0.2.0")
            git("checkout", "-q", "main")
            on_main, real = git("rev-parse", "main"), d.subprocess.run
            with mock.patch.object(d.subprocess, "run", lambda *a, **k: real(*a, cwd=folder, **k)):
                self.assertEqual(d.tag_commit("v0.1.0"), on_main)
                for tag in ("v0.2.0", "v0.3.0"):
                    with self.subTest(tag=tag), self.assertRaises(SystemExit):
                        d.tag_commit(tag)


class FindTest(unittest.TestCase):
    def find(self, event, releases, name="workflow_run"):
        with tempfile.TemporaryDirectory() as folder:
            (Path(folder) / "event").write_text(json.dumps(event))
            environ = {"GITHUB_EVENT_NAME": name, "GITHUB_EVENT_PATH": f"{folder}/event", "GITHUB_REF": MAIN,
                       "GITHUB_REPOSITORY": REPO, "GH_TOKEN": "t"}
            with mock.patch("sys.stdout", io.StringIO()), \
                    mock.patch.dict("os.environ", {"GITHUB_OUTPUT": f"{folder}/output"}):
                d.main(["find"], environ, lambda request, timeout: io.BytesIO(json.dumps(releases).encode()),
                       lambda tag: SHA)
            return dict(line.split("=", 1) for line in (Path(folder) / "output").read_text().splitlines())

    def test_outputs(self):
        self.assertEqual(self.find(release_run(), [release()]), {"version": "0.8.0", "send": "true", "newest": "true"})
        self.assertEqual(self.find(release_run(head_sha="b" * 40), [release()]),
                         {"version": "", "send": "false", "newest": "false"})


class WorkflowTest(unittest.TestCase):
    """The rules that keep credentials away from pull requests, other jobs and unreviewed code."""
    senders = {"curseforge-publish.yml": ("curseforge", "CURSEFORGE_TOKEN", 1),
               "nexus-publish.yml": ("nexus", "NEXUSMODS_API_KEY", 3)}

    def jobs(self, name):
        text = (WORKFLOWS / name).read_text().split("\njobs:\n", 1)[1]
        parts = re.split(r"^  ([a-z-]+):\n", text, flags=re.M)
        return dict(zip(parts[1::2], parts[2::2]))

    def test_only_a_finished_release_on_main_or_a_person_starts_them(self):
        for name in self.senders:
            triggers = (WORKFLOWS / name).read_text().split("\non:\n", 1)[1].split("\npermissions:", 1)[0]
            self.assertEqual(re.findall(r"^  (\w+):", triggers, re.M), ["workflow_run", "workflow_dispatch"], name)
            self.assertIn("    workflows: [Release]\n    types: [completed]\n    branches: [main]\n", triggers)
        self.assertTrue((WORKFLOWS / "release.yml").read_text().startswith("name: Release\n"))

    def test_the_credential_is_only_in_the_approved_job(self):
        for name, (environment, secret, uses) in self.senders.items():
            jobs = self.jobs(name)
            for job, text in jobs.items():
                with self.subTest(workflow=name, job=job):
                    self.assertEqual(re.findall(r"secrets\.(\w+)", text), [secret] * uses if job == "send" else [])
                    self.assertEqual("environment:" in text, job == "send")
            self.assertIn(f"\n    environment: {environment}\n", jobs["send"])
            self.assertIn("if: needs.plan.outputs.send == 'true' && github.ref == 'refs/heads/main'", jobs["send"])
            self.assertIn("steps.plan.outputs.enabled == 'true'", jobs["plan"].split("    steps:", 1)[0])
            # No job-wide secret: each step that needs it names it.
            self.assertNotIn("secrets.", jobs["send"].split("    steps:", 1)[0])

    def test_no_step_has_both_the_github_token_and_the_credential(self):
        for name in self.senders:
            for step in self.jobs(name)["send"].split("\n      - ")[1:]:
                self.assertFalse("github.token" in step and "secrets." in step, step)

    def test_no_other_workflow_has_the_credentials_or_environments(self):
        for path in WORKFLOWS.glob("*.yml"):
            if path.name not in self.senders:
                text = path.read_text()
                for word in ("CURSEFORGE_TOKEN", "NEXUSMODS_API_KEY", "environment: curseforge", "environment: nexus",
                             "secrets: inherit"):
                    self.assertNotIn(word, text, path.name)

    def test_permissions_are_the_least(self):
        expected = {
            "curseforge-publish.yml": {"plan": {"contents: read", "deployments: read"},
                                       "send": {"contents: read", "deployments: write"},
                                       "settle": {"contents: read", "deployments: write"}},
            "nexus-publish.yml": {"plan": {"contents: read"}, "send": {"contents: read"}}}
        for name, jobs in expected.items():
            self.assertIn("\npermissions: {}\n", (WORKFLOWS / name).read_text())
            found = {job: set(re.findall(r"^      (\w+: \w+)$", text.split("    permissions:\n", 1)[1]
                                         .split("\n    outputs:")[0].split("\n    steps:")[0]
                                         .split("\n    concurrency:")[0], re.M))
                     for job, text in self.jobs(name).items()}
            self.assertEqual(found, jobs, name)

    def test_every_action_is_pinned_and_code_comes_from_main(self):
        for name in self.senders:
            text = (WORKFLOWS / name).read_text()
            used = re.findall(r"uses: (\S+)", text)
            self.assertTrue(used)
            for action in used:
                self.assertRegex(action, r"^(actions/checkout|Nexus-Mods/upload-action)@[0-9a-f]{40}$")
            checkouts = text.count("uses: actions/checkout@")
            self.assertEqual(text.count("          ref: main\n"), checkouts)
            self.assertEqual(text.count("persist-credentials: false"), checkouts)

    def test_a_person_s_text_never_becomes_shell(self):
        for name in self.senders:
            for step in (WORKFLOWS / name).read_text().split("\n      - "):
                if "run:" in step:
                    self.assertNotIn("${{", step.split("run:", 1)[1].split("\n\n")[0], name)

    def test_ci_tries_the_same_action_commit(self):
        [pinned] = re.findall(r"Nexus-Mods/upload-action@([0-9a-f]{40})", (WORKFLOWS / "nexus-publish.yml").read_text())
        ci = (WORKFLOWS / "ci.yml").read_text()
        self.assertIn(f"repository: Nexus-Mods/upload-action\n          ref: {pinned}\n", ci)

    def test_earlier_nexus_versions_are_never_archived(self):
        self.assertIn("archive_existing_version: 'false'", (WORKFLOWS / "nexus-publish.yml").read_text())


if __name__ == "__main__":
    unittest.main()
