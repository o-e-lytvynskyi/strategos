#!/usr/bin/env python3
"""Safely restore the Maven-module archive shared within a full-ci run."""

import argparse
import json
from pathlib import Path, PurePosixPath
import re
import subprocess
import tarfile

MAX_BYTES = 2 * 1024**3
MAX_MEMBERS = 100_000


def restore(archive_path, caches):
    caches = Path(caches).resolve()
    caches.mkdir(parents=True, exist_ok=True)
    modules = caches / "modules-2"
    if modules.is_symlink():
        raise ValueError("dependency destination cannot be a symlink")
    with tarfile.open(archive_path, "r:gz") as archive:
        members = []
        total = 0
        # Validate the complete bounded member list before writing even the first module.
        for member in archive:
            path = PurePosixPath(member.name)
            if (not path.parts or path.is_absolute() or ".." in path.parts or "\\" in member.name
                    or path.parts[0] != "modules-2" or not (member.isfile() or member.isdir())
                    or (len(path.parts) == 1 and not member.isdir())):
                raise ValueError(f"unsafe dependency archive member: {member.name!r}")
            target = (caches / member.name).resolve()
            if not target.is_relative_to(modules):
                raise ValueError("dependency member escapes its module directory")
            total += member.size
            if member.size < 0 or total > MAX_BYTES or len(members) >= MAX_MEMBERS:
                raise ValueError("dependency archive exceeds bounded module limits")
            members.append(member)
        if not members:
            raise ValueError("dependency archive is empty")
        archive.extractall(caches, members=members, filter="data")
    print(f"Restored {len(members)} module entries ({total} bytes); no credentials or project outputs")


def positive_run(value):
    if not re.fullmatch(r"[1-9][0-9]{0,19}", value):
        raise argparse.ArgumentTypeError("cache run must be a positive numeric workflow run id")
    return int(value)


def github_json(path):
    # The runner's authenticated CLI handles credentials; no token is written to disk or command arguments.
    result = subprocess.run(["gh", "api", path], check=True, text=True, capture_output=True)
    return json.loads(result.stdout)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="command", required=True)
    extract = commands.add_parser("restore")
    extract.add_argument("--archive", type=Path, required=True)
    extract.add_argument("--caches", type=Path, required=True)
    args = parser.parse_args()
    restore(args.archive, args.caches)


if __name__ == "__main__":
    main()
