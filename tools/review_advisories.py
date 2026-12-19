"""Validate the dependency decisions without suppressing any GitHub findings."""
import argparse
import hashlib
import json
from pathlib import Path
import re
import sys

ROOT = Path(__file__).resolve().parents[1]
RECORD = ROOT / "docs/security/advisories.json"


# SHA-256 of the independently collected coordinate, GHSA, severity and alert rows.
# Refresh from GitHub's graph and advisory database, including rows without an open alert.
REVIEWED_INVENTORY = "a6ea9a4d9de57f5e12ce62f0e514f202305be1833f708a9539d1fedc6f80136d"


def read_record():
    return json.loads(RECORD.read_text(encoding="utf-8"))


def validate(book):
    catalog = (ROOT / "gradle/libs.versions.toml").read_text(encoding="utf-8")
    versions = dict(re.findall(r'^([\w-]+)\s*=\s*"([^"]+)"', catalog, re.M))
    platform = {key: versions[key] for key in ("moddev", "neoforge", "parchment-minecraft")}
    if book["platform"] != platform:
        raise ValueError("platform changed: reassess the recorded advisories")
    inventory = []
    alerts, coordinates = {}, set()
    for library in book["libraries"]:
        coordinate = library["coordinate"]
        if coordinate in coordinates or not re.fullmatch(r"[\w.-]+:[\w.-]+@[\w.+-]+", coordinate):
            raise ValueError(f"duplicate or invalid coordinate: {coordinate}")
        coordinates.add(coordinate)
        if library["decision"] != "defer-to-platform-update" or not library["reason"].strip():
            raise ValueError(f"{coordinate}: missing reviewed decision or reason")
        if not library["advisories"]:
            raise ValueError(f"{coordinate}: empty advisory list")
        seen = set()
        for item in library["advisories"]:
            ghsa, severity, number = item["ghsa"], item["severity"], item["alert"]
            if ghsa in seen or not re.fullmatch(r"GHSA(?:-[a-z0-9]{4}){3}", ghsa):
                raise ValueError(f"{coordinate}: duplicate or invalid {ghsa}")
            seen.add(ghsa)
            if severity not in ("low", "medium", "high", "critical"):
                raise ValueError(f"{ghsa}: invalid severity")
            inventory.append(f"{coordinate} {ghsa} {severity} {number if number is not None else '-'}")
            if number is None:
                continue  # Published advisory with no open repository alert.
            if type(number) is not int or number <= 0:
                raise ValueError(f"{ghsa}: invalid alert number")
            # One repository alert can apply to multiple versions of the same library.
            identity = (coordinate.split("@")[0], ghsa, severity)
            if alerts.setdefault(number, identity) != identity:
                raise ValueError(f"conflicting identities for alert {number}")
    if not alerts:
        raise ValueError("empty alert inventory")
    digest = hashlib.sha256("\n".join(sorted(inventory)).encode("utf-8")).hexdigest()
    if digest != REVIEWED_INVENTORY:
        raise ValueError("inventory differs from the reviewed GitHub snapshot")
    return alerts


def compare(expected, rows):
    actual = {}
    for row in rows:
        number = row["number"]
        if number in actual:
            raise ValueError(f"duplicate open alert {number}")
        advisory = row["security_advisory"]
        actual[number] = (row["dependency"]["package"]["name"], advisory["ghsa_id"], advisory["severity"])
    changed = sorted(i for i in actual.keys() | expected.keys() if actual.get(i) != expected.get(i))
    if changed:
        raise ValueError(f"reassess new, changed or closed alerts: {changed}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--alerts", action="store_true", help="compare with open Dependabot alerts, one JSON object per stdin line")
    args = parser.parse_args()
    try:
        expected = validate(read_record())
        if args.alerts:
            compare(expected, (json.loads(line) for line in sys.stdin))
    except (KeyError, OSError, TypeError, ValueError) as error:
        parser.exit(1, f"Advisory review failed: {error}\n")
    print(f"{len(expected)} recorded alerts" + (" match the supplied inventory" if args.alerts else " (offline check)"))


if __name__ == "__main__":
    main()
