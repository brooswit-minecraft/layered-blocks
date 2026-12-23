#!/usr/bin/env python3
"""Modrinth steps of the Layered Blocks release (.github/workflows/modrinth-publish.yml).

Adapted from Dynamic Atmosphere's release scripts. The jar given is always the asset of the
GitHub release, so Modrinth gets byte-for-byte the file GitHub already ships.

  modrinth_release.py identity     checks that PROJECT_ID is the Layered Blocks project (its id,
                                   slug layered-blocks and type mod) before anything edits it.
  modrinth_release.py check JAR    prints exists=true|false. Fails if Modrinth already has this
                                   version number with a different file or metadata: a version is
                                   never overwritten.
  modrinth_release.py verify JAR   authenticated read-back by the jar's sha512, with retries:
                                   project, version number, both hashes, loader, game version
                                   and channel. Prints modrinth_version_id, sha1, sha512, download_url,
                                   file_name.
  modrinth_release.py sync JAR     sets this version's environment from modrinth/project.json and,
                                   when submit_for_review is true, submits a draft project for
                                   review. Older versions are left alone.

Environment: MODRINTH_TOKEN, PROJECT_ID, VERSION.
"""
import hashlib
import json
import os
import sys
import time
from pathlib import Path
from urllib.error import HTTPError, URLError
from urllib.request import Request, urlopen

USER_AGENT = "brooswit-minecraft/layered-blocks-release"
GAME_VERSIONS = ["1.21.1"]
LOADERS = ["neoforge"]
CHANNEL = "release"
EXPECTED_SLUG = "layered-blocks"
EXPECTED_TYPE = "mod"


def metadata_errors(record):
    """How a version's loader, game version and channel differ from what this workflow publishes."""
    errors = []
    for key, expected in (("loaders", LOADERS), ("game_versions", GAME_VERSIONS), ("version_type", CHANNEL)):
        if record.get(key) != expected:
            errors.append(f"{key} is {record.get(key)!r}, expected {expected!r}")
    return errors


def matches(record, version, artifact):
    files = record.get("files", [])
    return (
        record.get("version_number") == version
        and not metadata_errors(record)
        and len(files) == 1
        and files[0].get("hashes", {}).get("sha512") == hashlib.sha512(artifact).hexdigest()
    )


def _get(fetch, url, token):
    request = Request(url, headers={"Authorization": token, "User-Agent": USER_AGENT})
    with fetch(request, timeout=30) as response:
        return json.load(response)


def lookup_version_file(sha512, token, fetch):
    """The version holding a file with this sha512, or None while it isn't visible yet."""
    try:
        return _get(fetch, f"https://api.modrinth.com/v2/version_file/{sha512}?algorithm=sha512", token)
    except HTTPError as error:
        if error.code == 404 or 500 <= error.code <= 599:
            return None
        raise
    except (URLError, TimeoutError):
        return None


def identity(project, token, fetch=urlopen):
    """Fails unless PROJECT_ID names the Layered Blocks project itself."""
    found = _get(fetch, f"https://api.modrinth.com/v2/project/{project}", token)
    errors = []
    if found.get("id") != project:
        errors.append(f"MODRINTH_PROJECT_ID should be the project's id; Modrinth's id for it is {found.get('id')!r}")
    if found.get("slug") != EXPECTED_SLUG:
        errors.append(f"slug is {found.get('slug')!r}, expected {EXPECTED_SLUG!r}")
    if found.get("project_type") != EXPECTED_TYPE:
        errors.append(f"project type is {found.get('project_type')!r}, expected {EXPECTED_TYPE!r}")
    if errors:
        raise SystemExit("::error::MODRINTH_PROJECT_ID is not the Layered Blocks project: " + "; ".join(errors))
    return found


def check(project, version, artifact, token, fetch=urlopen):
    versions = _get(fetch, f"https://api.modrinth.com/v2/project/{project}/version", token)
    existing = [v for v in versions if v.get("version_number") == version]
    if not existing:
        # A version published moments ago can be missing from the cached project listing.
        found = lookup_version_file(hashlib.sha512(artifact).hexdigest(), token, fetch)
        if found is not None:
            if found.get("project_id") != project:
                raise SystemExit("::error::This jar is already published in a different Modrinth project.")
            existing = [found]
    if existing and (len(existing) != 1 or not matches(existing[0], version, artifact)):
        raise SystemExit(f"::error::Modrinth already has version {version} with a different file or "
                         "metadata. It is never overwritten; release a new version instead.")
    return bool(existing)


def verify(project, version, artifact, token, *, attempts=5, delay_seconds=5, fetch=urlopen, sleep=time.sleep):
    sha1 = hashlib.sha1(artifact).hexdigest()
    sha512 = hashlib.sha512(artifact).hexdigest()
    last_error = "read-back never ran"
    for attempt in range(1, attempts + 1):
        record = lookup_version_file(sha512, token, fetch)
        entry = None
        if record is None:
            last_error = f"no version holds sha512 {sha512[:12]}... yet"
        elif record.get("project_id") != project:
            last_error = f"the file is in project {record.get('project_id')!r}, expected {project!r}"
        elif record.get("version_number") != version:
            last_error = f"the file is in version {record.get('version_number')!r}, expected {version!r}"
        else:
            entry = next((f for f in record.get("files", []) if f.get("hashes", {}).get("sha512") == sha512), None)
            if entry is None:
                last_error = "the version has no file with the expected sha512"
            elif entry.get("hashes", {}).get("sha1") != sha1:
                last_error = f"sha1 differs: built {sha1}, Modrinth {entry.get('hashes', {}).get('sha1')}"
                entry = None
            elif metadata_errors(record):
                # The right file under the wrong metadata won't change by waiting.
                raise SystemExit("::error::Modrinth version " + version + " has the wrong metadata: "
                                 + "; ".join(metadata_errors(record)))
        if entry is not None:
            return {"modrinth_version_id": record["id"], "sha1": sha1, "sha512": sha512,
                    "download_url": entry["url"], "file_name": entry["filename"]}
        if attempt < attempts:
            sleep(delay_seconds)
    raise SystemExit(f"::error::Modrinth read-back failed after {attempts} attempts: {last_error}")


def read_until(api, path, predicate=lambda value: True, wait=time.sleep):
    # Modrinth's read replicas can lag a successful write briefly.
    for attempt in range(6):
        try:
            result = api(path)
            if predicate(result):
                return result
        except HTTPError as error:
            if error.code != 404 and error.code < 500:
                raise
            if attempt == 5:
                raise
        if attempt < 5:
            wait(min(2 ** (attempt + 1), 30))
    raise SystemExit(f"::error::Modrinth read-back did not settle: {path}")


def sync(api, project, version, settings, sha512, wait=time.sleep):
    published = read_until(api, f"/version_file/{sha512}?algorithm=sha512", wait=wait)
    if published["project_id"] != project or published["version_number"] != version:
        raise SystemExit("::error::The published file belongs to a different project or version.")
    target = f'/version/{published["id"]}'
    api(target, {"environment": settings["environment"]})
    read_until(api, target, lambda item: item.get("environment") == settings["environment"], wait=wait)
    result = read_until(api, f"/project/{project}", wait=wait)
    if settings.get("submit_for_review") and result["status"] in ("draft", "rejected"):
        api(f"/project/{project}", {"status": "processing"})
        result = read_until(api, f"/project/{project}",
                            lambda item: item["status"] in ("processing", "approved", "unlisted"), wait=wait)
    return result["status"]


def _v3_api(token):
    headers = {"Authorization": token, "User-Agent": USER_AGENT, "Content-Type": "application/json"}

    def api(path, patch=None):
        request = Request(f"https://api.modrinth.com/v3{path}",
                          data=None if patch is None else json.dumps(patch).encode(),
                          headers=headers, method="GET" if patch is None else "PATCH")
        with urlopen(request, timeout=30) as response:
            raw = response.read()
            return json.loads(raw) if raw else None
    return api


def main(argv):
    if not ((len(argv) == 2 and argv[1] == "identity")
            or (len(argv) == 3 and argv[1] in ("check", "verify", "sync"))):
        print(__doc__)
        return 2
    command = argv[1]
    project, token = os.environ["PROJECT_ID"], os.environ["MODRINTH_TOKEN"]
    if command == "identity":
        found = identity(project, token)
        print(f"Modrinth project {found['id']} is {found.get('title')!r} (slug {found['slug']}).")
        return 0
    version = os.environ["VERSION"]
    artifact = Path(argv[2]).read_bytes()
    if command == "check":
        print(f"exists={'true' if check(project, version, artifact, token) else 'false'}")
    elif command == "verify":
        for key, value in verify(project, version, artifact, token).items():
            print(f"{key}={value}")
    else:
        settings = json.loads(Path("modrinth/project.json").read_text())
        status = sync(_v3_api(token), project, version, settings, hashlib.sha512(artifact).hexdigest())
        print(f"Version environment: {settings['environment']}. Project status: {status}.")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
