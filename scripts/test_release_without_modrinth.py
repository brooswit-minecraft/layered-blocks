"""A GitHub release must be planned the same way, and stay on GitHub, with the old Modrinth settings present."""
import os
import subprocess
import sys
import tempfile
import textwrap
import unittest
from pathlib import Path

import modrinth_publishing

ROOT = Path(__file__).resolve().parents[1]
WORKFLOWS = ROOT / ".github/workflows"
LEGACY = {"MODRINTH_TOKEN": "legacy-token", "MODRINTH_PROJECT_ID": "legacyID", "PROJECT_ID": "legacyID"}


def plan_step():
    """The shell of release.yml's own "Compute version" step."""
    step = (WORKFLOWS / "release.yml").read_text().split("- name: Compute version\n", 1)[1]
    return textwrap.dedent(step.split("run: |\n", 1)[1].split("\n      - name:", 1)[0])


class ReleasePlanTest(unittest.TestCase):
    def plan(self, extra_env):
        with tempfile.TemporaryDirectory() as directory:
            repo = Path(directory)

            def git(*args):
                subprocess.run(["git", "-c", "user.name=t", "-c", "user.email=t@example.invalid",
                                "-c", "commit.gpgsign=false", *args], cwd=repo, check=True, capture_output=True)

            (repo / "scripts").symlink_to(ROOT / "scripts")
            (repo / "changelog.d").mkdir()
            (repo / "changelog.d/old.md").write_text("bump: minor\n\nOld\n")
            git("init", "-q")
            git("add", "changelog.d")
            git("commit", "-qm", "old")
            git("tag", "v0.8.0")
            (repo / "changelog.d/new.md").write_text("bump: patch\n\nNew\n")
            git("add", "changelog.d")
            git("commit", "-qm", "new")
            env = {k: v for k, v in os.environ.items() if k not in LEGACY}
            env.update(extra_env, GITHUB_OUTPUT=str(repo / "output"))
            subprocess.run(["bash", "-e", "-o", "pipefail", "-c", plan_step()], cwd=repo, env=env,
                           check=True, capture_output=True)
            return (repo / "output").read_text(), (repo / "release-notes.md").read_text()

    def test_legacy_modrinth_config_changes_nothing(self):
        plain = self.plan({})
        self.assertEqual(plain, ("version=0.8.1\nnew=true\n", "New\n"))
        self.assertEqual(self.plan(LEGACY), plain)

    def test_release_workflow_has_no_way_to_another_site(self):
        release = (WORKFLOWS / "release.yml").read_text()
        for word in ("modrinth", "secrets.", "vars.", "uses: ./"):
            self.assertNotIn(word, release.lower())


class ModrinthOffTest(unittest.TestCase):
    def test_checked_in_setting_refuses_even_with_legacy_config(self):
        run = subprocess.run([sys.executable, str(ROOT / "scripts/modrinth_publishing.py")],
                             env={**os.environ, **LEGACY}, capture_output=True, text=True)
        self.assertEqual(run.returncode, 1)
        self.assertIn("Nothing was sent to Modrinth", run.stderr)

    def test_unclear_setting_refuses(self):
        for text in ("", "modrinth_publishing=yes", "modrinth_publishing=enabled\nmodrinth_publishing=disabled",
                     "#modrinth_publishing=enabled"):
            with self.assertRaises(SystemExit, msg=text):
                modrinth_publishing.modrinth_enabled(text)
        self.assertTrue(modrinth_publishing.modrinth_enabled("modrinth_publishing=enabled"))

    def test_only_manual_and_the_check_comes_before_any_token(self):
        publish = (WORKFLOWS / "modrinth-publish.yml").read_text()
        create = (WORKFLOWS / "modrinth-project-create.yml").read_text()
        for workflow in (publish, create):
            triggers = workflow.split("\non:\n", 1)[1].split("\npermissions:", 1)[0]
            self.assertEqual([l for l in triggers.splitlines() if l.startswith("  ") and l[2] != " "],
                             ["  workflow_dispatch:"])
            jobs = workflow.split("\njobs:\n", 1)[1]
            self.assertLess(jobs.index("python3 scripts/modrinth_publishing.py"), jobs.index("secrets."))
        self.assertIn("  publish:\n    needs: allowed\n", publish)
        for other in WORKFLOWS.glob("*.yml"):
            self.assertNotIn("uses: ./.github/workflows/modrinth", other.read_text(), other.name)


if __name__ == "__main__":
    unittest.main()
