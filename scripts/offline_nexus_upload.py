#!/usr/bin/env python3
"""Runs the whole Nexus send job against a pretend Nexus on this machine.

  offline_nexus_upload.py ACTION_DIR

ACTION_DIR is a checkout of Nexus-Mods/upload-action at the commit nexus-publish.yml pins. The real
prepare step, that action's real code (with the inputs nexus-publish.yml gives it) and the real finish
step run in order, for first uploads, repeats, lost answers and refusals. Nothing leaves this machine:
every address is 127.0.0.1 and the key is made up.
"""
import hashlib
import io
import json
import os
import re
import subprocess
import sys
import tempfile
import threading
import zipfile
from contextlib import redirect_stdout
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

import nexus_release as nr
from test_curseforge_release import make_jar, make_release

KEY = "made-up-key-for-the-offline-test"
WORKFLOW = Path(__file__).resolve().parents[1] / ".github/workflows/nexus-publish.yml"
FILE = "77"


class PretendNexus:
    """Enough of the v3 API to upload to, keeping what it was sent."""

    def __init__(self):
        self.uploads, self.versions, self.changelogs, self.calls = {}, [], [], []
        self.trouble = {}  # "METHOD path" -> "refuse" (does nothing) or "lose answer" (does it, then breaks)
        nexus = self

        class Handler(BaseHTTPRequestHandler):
            def do(self):
                body = self.rfile.read(int(self.headers.get("Content-Length") or 0))
                self.reply(*nexus.answer(self.command, self.path, dict(self.headers), body))

            do_GET = do_POST = do_PUT = do

            def reply(self, status, value, headers=()):
                if status is None:  # the connection breaks
                    self.close_connection = True
                    return
                data = json.dumps(value).encode()
                self.send_response(status)
                for name, text in (*headers, ("Content-Length", str(len(data)))):
                    self.send_header(name, text)
                self.end_headers()
                self.wfile.write(data)

            def log_message(self, *args):
                pass

        self.server = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
        self.address = f"http://127.0.0.1:{self.server.server_port}"
        threading.Thread(target=self.server.serve_forever, daemon=True).start()

    def answer(self, method, path, headers, body):
        name = f"{method} {path.split('?')[0]}"
        self.calls.append(name)
        storage = path.startswith("/storage/")
        has_key = any(k.lower() == "apikey" for k in headers)
        if storage == has_key or not storage and {k.lower(): v for k, v in headers.items()}["apikey"] != KEY:
            return 401, {"detail": "the key goes to the API, and only there"}
        trouble = self.trouble.get(name)
        if trouble == "refuse":
            return 503, {"detail": "try later"}
        result = self.act(method, path.split("?")[0], body)
        return (None, None) if trouble == "lose answer" else result

    def act(self, method, path, body):
        parts = path.strip("/").split("/")
        if parts[0] == "storage":
            upload = self.uploads[parts[1]]
            if method == "PUT":
                upload["parts"][int(parts[2])] = body
                return 200, {}, [("ETag", f'"{hashlib.md5(body).hexdigest()}"')]
            upload["data"] = b"".join(upload["parts"][n] for n in sorted(upload["parts"]))
            return 200, {}
        if (method, path) == ("POST", "/uploads/multipart"):
            asked, number = json.loads(body), str(len(self.uploads) + 1)
            size, part = int(asked["size_bytes"]), 300
            count = -(-size // part)
            self.uploads[number] = {"parts": {}, "size": size, "filename": asked["filename"]}
            at = f"{self.address}/storage/{number}"
            return 201, {"data": {"id": number, "part_size_bytes": part, "complete_presigned_url": f"{at}/complete",
                                  "part_presigned_urls": [f"{at}/{n + 1}" for n in range(count)]}}
        if parts[0] == "uploads":
            upload = self.uploads[parts[1]]
            ready = len(upload.get("data", b"")) == upload["size"]
            return (200, {"data": {"id": parts[1], "state": "available"}}) if ready else (409, {})
        if path == f"/mod-files/{FILE}/versions":
            if method == "POST":
                self.versions.append({"id": str(500 + len(self.versions)), "security_scan_status": "pending",
                                      "sent": json.loads(body), "version": json.loads(body)["version"],
                                      "category": json.loads(body)["file_category"]})
                return 201, {"data": {"version": self.versions[-1]}}
            return 200, {"data": {"versions": self.versions}}
        if path == "/games/minecraft/mods/1624":
            return 200, {"data": {"id": "900"}}
        if path == "/mods/900/files":
            return 200, {"data": {"mod_files": [{"id": FILE}]}}
        if path == "/mods/900/changelogs":
            if method == "POST":
                self.changelogs.append(json.loads(body))
                return 201, {"data": {}}
            return 200, {"data": self.changelogs, "meta": {"total_count": len(self.changelogs)}}
        return 404, {}


def action_settings():
    """The `with:` lines nexus-publish.yml gives the action."""
    block = WORKFLOW.read_text().split("uses: Nexus-Mods/upload-action@", 1)[1].split("        with:\n", 1)[1]
    return dict(re.findall(r"^          (\w+): (.+)$", block.split("\n\n", 1)[0], re.M))


class SendJob:
    def __init__(self, action, folder):
        self.action, self.folder, self.log = Path(action), Path(folder), ""
        self.nexus, self.jar = PretendNexus(), make_jar()
        (self.folder / "layeredslopes-0.8.0.jar").write_bytes(self.jar)
        (self.folder / "release.json").write_text(json.dumps(make_release(self.jar)))
        (self.folder / "settings").write_text(
            f"nexus_publishing=enabled\nnexus_mod_id=1624\nnexus_file_id={FILE}\n")

    def script(self, command, **environ):
        output, printed = self.folder / "output", io.StringIO()
        output.write_text("")
        environ = {"VERSION": "0.8.0", "NEWEST": "true", "NEXUSMODS_API_KEY": KEY,
                   "NEXUSMODS_API_BASE": self.nexus.address,
                   "APPROVED_SHA256": hashlib.sha256(self.jar).hexdigest(), **environ}
        os.environ["GITHUB_OUTPUT"] = str(output)
        try:
            with redirect_stdout(printed):
                nr.main([command, str(self.folder / "release.json"), str(self.folder)], environ,
                        self.folder / "settings", wait=lambda seconds: None)
        finally:
            self.log += printed.getvalue()
        return dict(line.split("=", 1) for line in output.read_text().splitlines())

    def upload(self, prepared):
        environ = {"PATH": os.environ["PATH"], "NEXUSMODS_API_BASE": self.nexus.address,
                   "GITHUB_OUTPUT": str(self.folder / "action-output")}
        (self.folder / "action-output").write_text("")
        for name, value in action_settings().items():
            step = re.fullmatch(r"\$\{\{ steps\.prepare\.outputs\.(\w+) \}\}", value)
            if value == "${{ secrets.NEXUSMODS_API_KEY }}":
                value = KEY
            elif step:
                value = prepared[step[1]]
            elif "${{" in value:
                raise SystemExit(f"unexpected action input {name}: {value}")
            environ[f"INPUT_{name.upper()}"] = value.strip("'")
        done = subprocess.run(["node", str(self.action / "dist/index.js")], env=environ, capture_output=True,
                              text=True, timeout=120)
        self.log += done.stdout + done.stderr
        return "success" if done.returncode == 0 else "failure"

    def run(self, trouble=None):
        """The send job's steps in order: what became of the upload step, and whether the job is green."""
        self.nexus.trouble = trouble or {}
        result = ""
        try:
            prepared = self.script("prepare")
            result = self.upload(prepared) if prepared["send"] == "true" else "skipped"
            self.script("finish", ACTION_RESULT=result)
            return result, True
        except SystemExit as stopped:
            self.log += str(stopped)
            return result, False


def check(what, true):
    print(("ok    " if true else "WRONG ") + what)
    if not true:
        raise SystemExit(f"::error::{what}")


def main(action):
    os.environ["no_proxy"] = os.environ["NO_PROXY"] = "127.0.0.1"
    os.environ.pop("GITHUB_STEP_SUMMARY", None)
    if not (Path(action) / "dist/index.js").is_file():
        raise SystemExit(f"{action} has no dist/index.js")
    create, changelog = f"POST /mod-files/{FILE}/versions", "POST /mods/900/changelogs"

    def job(name):
        folder = tempfile.TemporaryDirectory()
        folders.append(folder)
        print(f"\n{name}")
        jobs.append(SendJob(action, folder.name))
        return jobs[-1]

    folders, jobs = [], []

    first = job("First upload")
    first.nexus.versions.append({"id": "400", "version": "0.7.0", "category": "main", "security_scan_status": "clean"})
    earlier = dict(first.nexus.versions[0])
    check("the job is green", first.run() == ("success", True))
    sent = first.nexus.versions[-1]["sent"]
    check("one version was added and the earlier one is unchanged",
          len(first.nexus.versions) == 2 and first.nexus.versions[0] == earlier)
    check("nothing is archived or replaced", sent["archive_existing_file"] is False)
    check("it is a main file that sets the page's version",
          (sent["version"], sent["file_category"], sent["update_mod_version"]) == ("0.8.0", "main", True))
    [stored] = first.nexus.uploads.values()
    with zipfile.ZipFile(io.BytesIO(stored["data"])) as archive:
        check("the zip Nexus got holds only the release's exact jar",
              archive.namelist() == ["layeredslopes-0.8.0.jar"] and archive.read(archive.namelist()[0]) == first.jar)
    check("it was sent in several parts", len(stored["parts"]) > 1)
    check("the release's changelog was added once", [c["version"] for c in first.nexus.changelogs] == ["0.8.0"])
    calls = len(first.nexus.calls)
    check("running it again sends nothing", first.run() == ("skipped", True)
          and not [c for c in first.nexus.calls[calls:] if not c.startswith("GET")])

    lost = job("Nexus adds the version, but its answer is lost")
    check("the job finds the file and is green", lost.run({create: "lose answer"}) == ("failure", True))
    check("running it again sends nothing", lost.run() == ("skipped", True) and len(lost.nexus.versions) == 1)

    refused = job("Nexus refuses the new version")
    check("the job is red and nothing is listed",
          refused.run({create: "refuse"})[1] is False and refused.nexus.versions == [])
    check("a retry sends it once", refused.run() == ("success", True) and len(refused.nexus.versions) == 1)

    early = job("The upload is refused before any file is sent")
    check("the job is red", early.run({"POST /uploads/multipart": "refuse"})[1] is False)
    check("a retry sends it once", early.run() == ("success", True) and len(early.nexus.versions) == 1)

    blind = job("Nexus can't say which versions exist")
    check("the job is red and the action never runs",
          blind.run({f"GET /mod-files/{FILE}/versions": "refuse"})[1] is False and blind.nexus.uploads == {})

    notes = job("The file arrives, but the changelog is refused")
    check("the job is red", notes.run({changelog: "refuse"})[1] is False and len(notes.nexus.versions) == 1)
    check("a retry adds only the changelog", notes.run() == ("skipped", True)
          and len(notes.nexus.versions) == 1 and len(notes.nexus.changelogs) == 1)

    print()
    # The action writes its request headers as debug lines. GitHub drops those, and masks a secret in any
    # line; prepare also refuses to go on while debug logging is on.
    shown = [line for job in jobs for line in job.log.splitlines() if not line.startswith("::debug::")]
    check("the key is in no line GitHub shows", shown and not any(KEY in line for line in shown))
    debug = job("Debug logging is on")
    try:
        debug.script("prepare", RUNNER_DEBUG="1")
        stopped = False
    except SystemExit:
        stopped = True
    check("the job stops before the key is used", stopped and debug.nexus.calls == [])


if __name__ == "__main__":
    if len(sys.argv) != 2:
        raise SystemExit(__doc__)
    main(sys.argv[1])
