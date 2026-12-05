#!/usr/bin/env python3
"""Apply the MAP-04 verdict to complete same-commit fixed-seed shard reports."""
import argparse
from collections import Counter
import json
from pathlib import Path
import re

SCRIPTS = ("mainland", "river", "highlands", "forest")
SEEDS = 200
SEED_COUNT = 50
STARTS = tuple(range(0, SEEDS, SEED_COUNT))
LIMIT_TICKS = 72_000
MAX_SIDE_WINS = 120
SHARD_FILE = "shard.json"
ROW_KEYS = {"script", "seed", "winnerSlot", "ticks", "stateHash", "commands", "wallMillis", "failure"}
LONG_MAX = (1 << 63) - 1


def unique_object(pairs):
    result = {}
    for key, value in pairs:
        if key in result:
            raise ValueError(f"duplicate JSON key {key}")
        result[key] = value
    return result


def integer(value, minimum, maximum):
    return type(value) is int and minimum <= value <= maximum


def validate_row(match, script, start):
    if not isinstance(match, dict) or match.keys() != {"row", "ended"} or type(match["ended"]) is not bool:
        raise ValueError("invalid match termination fields")
    row = match["row"]
    if not isinstance(row, dict) or row.keys() != ROW_KEYS:
        raise ValueError("invalid row fields")
    seed = row["seed"]
    if row["script"] != script or not integer(seed, start, start + SEED_COUNT - 1):
        raise ValueError(f"unexpected script or seed: {row['script']!r} {seed!r}")
    if row["failure"] != "":
        raise ValueError(f"{script} seed {seed} contains a match error: {row['failure']!r}")
    commands = row["commands"]
    if (not integer(row["winnerSlot"], -1, 1)
            or not integer(row["ticks"], 1, LIMIT_TICKS)
            or not integer(row["stateHash"], -LONG_MAX - 1, LONG_MAX)
            or not integer(row["wallMillis"], 0, LONG_MAX)
            or not isinstance(commands, list) or len(commands) != 2
            or not all(integer(command, 0, LONG_MAX) for command in commands)):
        raise ValueError(f"{script} seed {seed} has an invalid match outcome")
    if not match["ended"] and (row["winnerSlot"] != -1 or row["ticks"] != LIMIT_TICKS):
        raise ValueError(f"{script} seed {seed} did not reach the tick limit or emit a match end event")
    return dict(row, ended=match["ended"])


def read_shard(directory, script, start, commit, generator_version):
    if directory.is_symlink() or not directory.is_dir():
        raise ValueError(f"expected an artifact directory: {directory.name}")
    path = directory / SHARD_FILE
    if {entry.name for entry in directory.iterdir()} != {SHARD_FILE} or path.is_symlink() or not path.is_file():
        raise ValueError(f"{directory.name}: expected exactly {SHARD_FILE}")
    expected = dict(schemaVersion=1, script=script, seedStart=start, seedCount=SEED_COUNT,
                    generatorVersion=generator_version, sourceSha=commit, size=256, players=2,
                    limitTicks=LIMIT_TICKS)
    try:
        report = json.loads(path.read_text(encoding="utf-8"), object_pairs_hook=unique_object)
        if not isinstance(report, dict) or report.keys() != expected.keys() | {"rows"}:
            raise ValueError("unexpected report fields")
        for key, value in expected.items():
            if type(report[key]) is not type(value) or report[key] != value:
                raise ValueError(f"incorrect {key}: expected {value!r}, found {report[key]!r}")
        rows = report["rows"]
        if not isinstance(rows, list) or len(rows) != SEED_COUNT:
            raise ValueError(f"expected {SEED_COUNT} rows")
        rows = [validate_row(row, script, start) for row in rows]
        seeds = {row["seed"] for row in rows}
        if seeds != set(range(start, start + SEED_COUNT)):
            raise ValueError("missing or duplicate seeds")
    except ValueError as error:
        raise ValueError(f"{directory.name}: {error}") from error
    return rows


def tally(script, rows):
    wins = Counter(row["winnerSlot"] for row in rows)
    max_side_wins = max(wins[0], wins[1])
    ticks = sorted(row["ticks"] for row in rows)
    return dict(script=script, seeds=len(rows), start0Wins=wins[0], start1Wins=wins[1], draws=wins[-1], errors=0,
                maxSideWins=max_side_wins, medianTicks=ticks[len(ticks) // 2], longestTicks=ticks[-1],
                passed=max_side_wins <= MAX_SIDE_WINS)


def aggregate(root, scripts, commit, generator_version):
    if not scripts or set(scripts) - set(SCRIPTS) or len(scripts) != len(set(scripts)):
        raise ValueError("expected distinct MAP-04 scripts")
    if not re.fullmatch(r"[0-9a-f]{40}", commit) or not integer(generator_version, 1, (1 << 31) - 1):
        raise ValueError("invalid source SHA or generator version")
    artifacts = {f"map-bias-{script}-{start}" for script in scripts for start in STARTS}
    actual = {entry.name for entry in root.iterdir()}
    if actual != artifacts:
        raise ValueError(f"incorrect artifact set (missing {sorted(artifacts - actual)}, "
                         f"unexpected {sorted(actual - artifacts)})")

    all_rows = []
    tallies = []
    for script in SCRIPTS:
        if script not in scripts:
            continue
        rows = []
        for start in STARTS:
            rows.extend(read_shard(root / f"map-bias-{script}-{start}", script, start, commit, generator_version))
        rows.sort(key=lambda row: row["seed"])
        tallies.append(tally(script, rows))
        all_rows.extend(rows)
    complete_gate = set(scripts) == set(SCRIPTS)
    thresholds_met = all(t["passed"] for t in tallies)
    result = dict(sourceSha=commit, generatorVersion=generator_version, seedsPerScript=SEEDS,
                  maxSideWinsAllowed=MAX_SIDE_WINS, completeGate=complete_gate,
                  passed=complete_gate and thresholds_met, scripts=tallies, rows=all_rows)
    if not complete_gate:
        result["diagnosticPassed"] = thresholds_met
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--root", type=Path, required=True, help="parent of downloaded map-bias-SCRIPT-START artifacts")
    parser.add_argument("--script", action="append", choices=SCRIPTS,
                        help="repeat to select scripts; a subset produces a diagnostic (default: all)")
    parser.add_argument("--commit", required=True, help="expected checkout's full Git SHA")
    parser.add_argument("--generator-version", required=True, type=int, help="expected MapGeneratorVersion.CURRENT")
    parser.add_argument("--output", required=True, type=Path, help="aggregate JSON path outside the artifact root")
    args = parser.parse_args()
    try:
        if args.output.resolve().is_relative_to(args.root.resolve()):
            raise ValueError("aggregate output must be outside the artifact root")
        result = aggregate(args.root, args.script or SCRIPTS, args.commit, args.generator_version)
        args.output.parent.mkdir(parents=True, exist_ok=True)
        args.output.write_text(json.dumps(result, indent=2) + "\n", encoding="utf-8")
    except (ValueError, OSError) as error:
        parser.exit(1, f"MAP-04 evidence rejected: {error}\n")
    good, bad = ("PASS", "FAIL") if result["completeGate"] else (
        "DIAGNOSTIC within threshold", "DIAGNOSTIC exceeds threshold")
    for entry in result["scripts"]:
        verdict = good if entry["passed"] else bad
        print(f"{entry['script']}: {entry['start0Wins']} / {entry['start1Wins']} wins, "
              f"{entry['draws']} draws over {entry['seeds']} seeds ({verdict})")
    return 0 if result["passed"] or result.get("diagnosticPassed", False) else 1


if __name__ == "__main__":
    raise SystemExit(main())
