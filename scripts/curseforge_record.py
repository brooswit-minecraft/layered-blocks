#!/usr/bin/env python3
"""Remembers what was sent to CurseForge, because its upload API can't list a project's files.

Each upload is a GitHub deployment of the release's tag with the task `curseforge-upload`, visible on
the repository's Deployments page. It is created just before the upload and gets a status afterwards:

  success   CurseForge answered with a file id. The version is never sent again.
  failure   nothing was kept (a check stopped it, or CurseForge refused it). It may be sent again.
  error, or no status at all   unknown: CurseForge may have the file. Not sent again until a person
                               has looked at the project's Files page and recorded what is there.

  curseforge_record.py check    writes the output state (clear or sent); stops when it is unknown
  curseforge_record.py start    the same, stops unless clear, then records the upload as started
  curseforge_record.py finish   records OUTCOME (sent, not-sent, anything else is unknown)
  curseforge_record.py settle   records what a person found: FOUND is `sent` or `not-sent`. `sent` also
                                records a version someone uploaded on CurseForge's own site.

Environment: GH_TOKEN, GITHUB_REPOSITORY, VERSION; SHA256 for check, start and settle; DEPLOYMENT, OUTCOME and
FILE_ID for finish; FOUND for settle. Never sees a CurseForge token.
"""
import json
import os
import sys
from urllib.request import Request

from distribution import PUBLISHER, USER_AGENT, VERSION_RE, default_fetch, fail, write_env_file

TASK = "curseforge-upload"
# Its own name, so the `curseforge` environment with the secret holds only real approvals.
ENVIRONMENT = "curseforge-record"


class Record:
    def __init__(self, environ, fetch=default_fetch):
        self.version = environ["VERSION"]
        if not VERSION_RE.fullmatch(self.version):
            fail(f"version must look like 0.8.0, got {self.version!r}")
        api = environ.get("GITHUB_API_URL", "https://api.github.com")
        self.url = f"{api}/repos/{environ['GITHUB_REPOSITORY']}/deployments"
        self.run = f"{environ.get('GITHUB_SERVER_URL', 'https://github.com')}/{environ['GITHUB_REPOSITORY']}" \
                   f"/actions/runs/{environ.get('GITHUB_RUN_ID', '')}"
        self.token, self.fetch = environ["GH_TOKEN"], fetch

    def call(self, path="", body=None):
        request = Request(self.url + path, method="POST" if body else "GET",
                          data=json.dumps(body).encode() if body else None,
                          headers={"Authorization": f"Bearer {self.token}", "User-Agent": USER_AGENT,
                                   "Accept": "application/vnd.github+json"})
        with self.fetch(request, timeout=30) as response:
            return json.load(response)

    def uploads(self):
        """Every recorded upload of this version, newest first, each with all the states it ever had."""
        found = self.call(f"?task={TASK}&environment={ENVIRONMENT}&ref=v{self.version}&per_page=100")
        return [{"id": d["id"], "sha256": (d.get("payload") or {}).get("sha256"),
                 "states": {s["state"] for s in self.call(f"/{d['id']}/statuses?per_page=100")}}
                for d in found if (d.get("creator") or {}).get("login") == PUBLISHER]

    def state(self, sha256):
        """clear or sent. Stops when an earlier upload has no known end, or was of another jar."""
        uploads = self.uploads()
        for upload in uploads:
            if "success" in upload["states"]:
                if upload["sha256"] != sha256:
                    fail(f"v{self.version} is already on CurseForge with another jar ({upload['sha256']}). "
                         "A sent version is never replaced; make a new release.")
                return "sent"
        if any("failure" not in upload["states"] for upload in uploads):
            fail(f"an earlier upload of v{self.version} ended without a clear answer, so CurseForge may already have "
                 "it. Nothing was sent now. Look at the project's Files page, then run this workflow by hand with "
                 "`found` set to what is there (docs/publishing-setup.md).")
        return "clear"

    def start(self, sha256):
        # required_contexts and auto_merge: this only records something, it must not wait for or merge anything.
        made = self.call(body={"ref": f"v{self.version}", "task": TASK, "environment": ENVIRONMENT,
                               "payload": {"version": self.version, "sha256": sha256}, "auto_merge": False,
                               "required_contexts": [], "description": f"CurseForge upload of {self.version}"})
        return made["id"]

    def status(self, deployment, state, description):
        self.call(f"/{int(deployment)}/statuses", {"state": state, "description": description[:140],
                                                   "log_url": self.run, "auto_inactive": False})


def main(argv, environ=os.environ, fetch=default_fetch):
    if len(argv) != 1 or argv[0] not in ("check", "start", "finish", "settle"):
        raise SystemExit(__doc__)
    record = Record(environ, fetch)
    if argv[0] in ("check", "start"):
        state = record.state(environ["SHA256"])
        write_env_file("GITHUB_OUTPUT", f"state={state}")
        print(f"CurseForge upload record of v{record.version}: {state}")
        if argv[0] == "start":
            if state != "clear":
                fail(f"v{record.version} was already sent to CurseForge. Nothing was sent now.")
            write_env_file("GITHUB_OUTPUT", f"deployment={record.start(environ['SHA256'])}")
    elif argv[0] == "finish":
        outcome = environ.get("OUTCOME")
        if outcome == "sent":
            record.status(environ["DEPLOYMENT"], "success", f"CurseForge file {environ.get('FILE_ID')}")
        elif outcome == "not-sent":
            record.status(environ["DEPLOYMENT"], "failure", "Nothing was kept by CurseForge; it may be sent again")
        else:
            record.status(environ["DEPLOYMENT"], "error", "Unknown whether CurseForge kept the file")
    else:
        found = environ.get("FOUND")
        if found not in ("sent", "not-sent"):
            fail(f"FOUND must be sent or not-sent, got {found!r}")
        who, uploads = environ.get("GITHUB_ACTOR", "someone"), record.uploads()
        unknown = [u["id"] for u in uploads if not u["states"] & {"success", "failure"}]
        if not unknown and found == "sent" and not any("success" in u["states"] for u in uploads):
            unknown = [record.start(environ["SHA256"])]  # someone uploaded it on CurseForge's own site
        if not unknown:
            fail(f"v{record.version} has no upload with an unknown end, so there is nothing to record")
        for upload in unknown:
            if found == "sent":
                record.status(upload, "success", f"{who} found the file on CurseForge")
            else:
                record.status(upload, "failure", f"{who} found no file on CurseForge; it may be sent again")
        print(f"Recorded v{record.version} as {found}.")


if __name__ == "__main__":
    main(sys.argv[1:])
