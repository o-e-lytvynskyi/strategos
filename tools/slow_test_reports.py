#!/usr/bin/env python3
"""Verify the six Gradle slowTest artifacts against the checkout's class manifest."""
import argparse
import json
from pathlib import Path
import re
import xml.etree.ElementTree as ET

MANIFEST = Path(__file__).resolve().parents[1] / "core/slow-shards.json"
SHARDS = tuple(str(i) for i in range(1, 7))
FQCN = re.compile(r"(?:[A-Za-z_$][\w$]*\.)+[A-Za-z_$][\w$]*")
# Only the structure of a passing Gradle report is accepted, even if counters say zero.
CHILDREN = {
    "testsuite": {"properties", "testcase", "system-out", "system-err"},
    "testcase": {"properties", "system-out", "system-err"},
    "properties": {"property"},
}


def unique_keys(pairs):
    result = dict(pairs)
    if len(result) != len(pairs):
        raise ValueError("duplicate key in manifest")
    return result


def read_manifest():
    manifest = json.loads(MANIFEST.read_text(encoding="utf-8"), object_pairs_hook=unique_keys)
    if not isinstance(manifest, dict) or set(manifest) != set(SHARDS):
        raise ValueError("manifest must contain exactly shards 1 through 6")
    seen = set()
    for shard, classes in manifest.items():
        if not isinstance(classes, dict) or not classes:
            raise ValueError(f"shard {shard}: expected a nonempty class inventory")
        for cls, cases in classes.items():
            if not isinstance(cls, str) or not FQCN.fullmatch(cls) or cls in seen:
                raise ValueError(f"shard {shard}: invalid or duplicate class {cls!r}")
            if (not isinstance(cases, list) or not cases
                    or not all(isinstance(name, str) and name.strip() for name in cases)
                    or len(set(cases)) != len(cases)):
                raise ValueError(f"shard {shard}: invalid case inventory for {cls}")
            seen.add(cls)
    return manifest


def inspect_suite(path):
    try:
        suite = ET.fromstring(path.read_text(encoding="utf-8"))
    except ET.ParseError as error:
        raise ValueError(f"{path}: {error}") from error
    cls = suite.get("name")
    if suite.tag != "testsuite" or not cls:
        raise ValueError(f"{path}: expected one named testsuite")
    for counter in ("errors", "failures", "skipped"):
        if suite.get(counter) != "0":
            raise ValueError(f"{path}: expected zero {counter}")
    for parent in suite.iter():
        for child in parent:
            if child.tag not in CHILDREN.get(parent.tag, ()):
                raise ValueError(f"{path}: unexpected {child.tag} in {parent.tag}")
    cases = suite.findall("testcase")
    if not cases or suite.get("tests") != str(len(cases)):
        raise ValueError(f"{path}: missing cases or incorrect test count")
    names = set()
    for case in cases:
        name = case.get("name", "")
        if case.get("classname") != cls or not name.strip() or name in names:
            raise ValueError(f"{path}: invalid or duplicate case {name!r} in {cls}")
        names.add(name)
    return cls, sorted(names)


def inspect_shard(directory, expected, commit):
    marker = directory / "commit.txt"
    if marker.is_symlink() or not marker.is_file():
        raise ValueError(f"{directory}: missing or invalid commit.txt")
    if marker.read_text(encoding="utf-8") not in (commit, commit + "\n"):
        raise ValueError(f"{directory}: commit mismatch")
    classes = {}
    for path in sorted(directory.iterdir()):
        if path == marker:
            continue
        if path.is_symlink() or not path.is_file() or not path.match("TEST-*.xml"):
            raise ValueError(f"unexpected artifact entry {path}")
        cls, names = inspect_suite(path)
        if cls in classes:
            raise ValueError(f"{directory}: duplicate suite for {cls}")
        classes[cls] = names
    missing = set(expected) - classes.keys()
    extra = classes.keys() - set(expected)
    if missing or extra:
        raise ValueError(f"{directory}: missing {sorted(missing)}, unexpected {sorted(extra)}")
    for cls, names in classes.items():
        if names != sorted(expected[cls]):
            raise ValueError(f"{directory}: case inventory mismatch for {cls}, got {names}")
    return classes


def aggregate(root, commit):
    if not re.fullmatch(r"[0-9a-f]{40}", commit):
        raise ValueError("invalid commit SHA")
    manifest = read_manifest()
    entries = list(root.iterdir())
    if ({p.name for p in entries} != {f"core-slow-{i}" for i in SHARDS}
            or any(p.is_symlink() or not p.is_dir() for p in entries)):
        raise ValueError("expected exactly core-slow-1 through core-slow-6 directories")
    shards = {i: inspect_shard(root / f"core-slow-{i}", manifest[i], commit) for i in SHARDS}
    return dict(commit=commit, classes=sum(map(len, shards.values())),
                cases=sum(len(names) for shard in shards.values() for names in shard.values()),
                shards=shards)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--root", type=Path, required=True)
    parser.add_argument("--commit", required=True)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    try:
        result = aggregate(args.root, args.commit)
    except (ValueError, OSError) as error:
        parser.exit(1, f"Slow test evidence rejected: {error}\n")
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(result, indent=2) + "\n", encoding="utf-8")
    print(f"Slow test evidence verified: {result['classes']} classes, {result['cases']} cases")


if __name__ == "__main__":
    main()
