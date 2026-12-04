"""Require complete PERF-15 fog reports (budgets A-E, 2x stress C p95 <= 50 ms, vision/re-tracking/pairing costs)."""

import argparse
import json
from pathlib import Path
import sys

from m7_perf_reports import check_budget, read, soak
from s11_reports import LIMIT, require

BASE = "m8_fog"
STRESS = "m8_fog_stress"


def check_fog(folder, name, min_active_retrack, min_total_pairs, require_combat):
    report = read(folder, name)
    fog = report["fog"]
    vision = fog["vision"]
    retracking = fog["retracking"]
    pairing = fog["pairing"]
    require(fog["fogEdge"] is True, f"{name}: fogEdge must be true")
    require(fog["teamsLocked"] is True, f"{name}: teamsLocked must be true")
    require(
        vision["totalNanos"] > 0 and vision["p95"] > 0 and vision["meanPerTick"] > 0,
        f"{name}: missing or vacuous vision cost telemetry",
    )
    require(
        retracking["totalNanos"] > 0 and retracking["activeTicks"] >= min_active_retrack,
        f"{name}: re-tracking activeTicks {retracking['activeTicks']} below {min_active_retrack}",
    )
    require(
        pairing["totalPairs"] >= min_total_pairs and pairing["activeTicks"] > 0,
        f"{name}: targeted pairs {pairing['totalPairs']} below {min_total_pairs}",
    )
    hits = fog["crossBoundaryHits"]
    deaths = fog["crossBoundaryDeaths"]
    require(isinstance(hits, int) and not isinstance(hits, bool) and hits >= 0, f"{name}: invalid crossBoundaryHits")
    require(
        isinstance(deaths, int) and not isinstance(deaths, bool) and deaths >= 0,
        f"{name}: invalid crossBoundaryDeaths",
    )
    if require_combat:
        require(hits > 0, f"{name}: no cross-boundary combat hits recorded")
        require(
            report["workload"]["unitReplacements"] > 0,
            f"{name}: no unit replacements recorded during fog-edge skirmish",
        )
    return {
        "fogEdge": fog["fogEdge"],
        "teamsLocked": fog["teamsLocked"],
        "crossBoundaryHits": hits,
        "crossBoundaryDeaths": deaths,
        "visionP50Ns": vision["p50"],
        "visionP95Ns": vision["p95"],
        "visionMeanNs": vision["meanPerTick"],
        "retrackingMeanPerTickNs": retracking["meanPerTick"],
        "retrackingActiveP95Ns": retracking["active"]["p95"],
        "retrackingActiveTicks": retracking["activeTicks"],
        "targetedPairsTotal": pairing["totalPairs"],
        "targetedPairsMeanPerActiveRefresh": pairing["meanPerActiveRefresh"],
        "targetedPairsMaxPerTick": pairing["maxPerTick"],
    }


def verify(folder):
    budgets = soak(folder, BASE, 150, 30, 24_000)
    for key, percentile, limit in (
        ("a", 0.50, 5),
        ("a_p99", 0.99, 10),
        ("b", 0.95, 17),
        ("c", 0.95, 23),
        ("d", 0.99, 2),
    ):
        check_budget(budgets[key], percentile, limit * 1_000_000)
    require(
        len(budgets["e"]) == 4
        and all(
            item["limit"] == LIMIT
            and 0 < item["bytesPerSecond"] <= LIMIT
            and 0 < item["totalGameplayBytes"] <= LIMIT * 1_200
            for item in budgets["e"]
        ),
        "budget E needs four passing, active recipients",
    )
    base_fog = check_fog(folder, BASE, 4_000, 500, True)
    stress = soak(folder, STRESS, 300, 60, 6_000)
    check_budget(stress["c"], 0.95, 50_000_000)
    stress_fog = check_fog(folder, STRESS, 1_000, 50, False)
    paths = read(folder, "path_budget_d")
    require(
        0 < paths["p99"] <= paths["p99Limit"] == 2_000_000 and 0 < paths["group_p95_ticks"] <= 5,
        "path main-thread or 100-unit order latency budget failed",
    )
    return {
        "aP50Ns": budgets["a"]["ns"],
        "aP99Ns": budgets["a_p99"]["ns"],
        "bP95Ns": budgets["b"]["ns"],
        "cP95Ns": budgets["c"]["ns"],
        "dP99Ns": budgets["d"]["ns"],
        "clientGameplayBytesPerSecond": [item["bytesPerSecond"] for item in budgets["e"]],
        "stressCP95Ns": stress["c"]["ns"],
        "orderLatencyP95Ticks": paths["group_p95_ticks"],
        "fog": base_fog,
        "stressFog": stress_fog,
    }


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("reports", type=Path)
    args = cli.parse_args()
    try:
        print(json.dumps(verify(args.reports), indent=2))
    except (ValueError, KeyError, TypeError, OSError) as failure:
        print(f"PERF-15: {failure}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
