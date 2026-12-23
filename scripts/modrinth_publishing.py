#!/usr/bin/env python3
"""Stops unless distribution.properties says modrinth_publishing=enabled.

Modrinth distribution is retired: GitHub releases never use it, and the two workflows that can write
to Modrinth run this first, before any step that has the token. The setting must appear exactly once,
as `enabled` or `disabled`; anything else also stops.
"""
import sys
from pathlib import Path

SETTING = "modrinth_publishing"
DEFAULT_FILE = Path(__file__).resolve().parents[1] / "distribution.properties"


def modrinth_enabled(text):
    values = []
    for raw in text.splitlines():
        key, sep, value = raw.strip().partition("=")
        if sep and key.strip() == SETTING:
            values.append(value.strip())
    if len(values) != 1:
        raise SystemExit(f"::error::distribution.properties must set {SETTING} exactly once (found {len(values)})")
    if values[0] not in ("enabled", "disabled"):
        raise SystemExit(f"::error::{SETTING} must be enabled or disabled, not {values[0]!r}")
    return values[0] == "enabled"


def main(path=DEFAULT_FILE):
    if not modrinth_enabled(Path(path).read_text(encoding="utf-8")):
        raise SystemExit("::error::Modrinth publishing is disabled in distribution.properties. "
                         "Nothing was sent to Modrinth.")
    print("Modrinth publishing is enabled in distribution.properties.")


if __name__ == "__main__":
    main()
