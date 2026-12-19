"""Validate MAP-03 and PERF-12 reports from a factor-one M12 dispatch."""

import argparse
import json
import math
from pathlib import Path
import re
import sys

MINUTE = 60_000_000_000
NAV = 32 << 20
HEAP = 64 << 20
RATE = 100 * 1024


def require(condition, message):
    if not condition:
        raise ValueError(message)


def unique_object(pairs):
    result = {}
    for key, value in pairs:
        require(key not in result, f"duplicate field {key}")
        result[key] = value
    return result


def finite_float(token):
    value = float(token)
    require(math.isfinite(value), f"non-finite {token}")
    return value


def exact(row, **expected):
    for key, value in expected.items():
        require(type(row[key]) is type(value) and row[key] == value, f"{key} must be {value!r}")


def number(row, key, low=0, high=math.inf, *, integer=True):
    value = row[key]
    valid = type(value) is int or (not integer and type(value) is float and math.isfinite(value))
    require(valid and low <= value <= high, f"{key} out of range: {value!r}")
    return value


def rows(row, key, size):
    values = row[key]
    require(isinstance(values, list) and len(values) == size, f"expected {size} entries in {key}")
    return values


def window(report, minimum_seconds):
    load = report["foreignLoad"]
    exact(load, available=True, intervalSeconds=1)
    number(load, "intervals", 1)
    elapsed = number(load, "windowSeconds", minimum_seconds, integer=False)
    number(load, "seconds", elapsed, integer=False)
    limit = min(.10, .9 / number(load, "logicalCpus", 1))
    exact(load, gateLimit=limit)
    mean = number(load, "mean", 0, limit, integer=False)
    require(number(report, "foreignCpu", integer=False) == mean, "foreign CPU mean mismatch")
    preflight = load["preflight"]
    if number(preflight, "seconds", integer=False) > 0:
        number(preflight, "mean", 0, limit, integer=False)
    # The burst policy and short preflights are explicitly report-only in ForeignLoad.
    require(isinstance(load["reasons"], list) and all(reason.startswith("proposed:") for reason in load["reasons"]),
            "invalid foreign load")


def heap(report):
    exact(report, verdict="PASS", root="dev.strategos.core.sim.MatchCoreImpl", limitBytes=HEAP,
          publishedPages=576, factions=4, unitsPerFaction=150, units=600)
    exact(report["map"], script="mainland", seed=17, sizeX=384, sizeZ=384)
    control = report["negativeControl"]
    exact(control, verdict="FAIL")
    number(control["census"], "bytes", HEAP + 1)
    exact(control["census"], objects=1)
    samples = rows(report, "samples", 5)
    start = number(samples[0], "tick")
    peak = 0
    for sample, elapsed in zip(samples, (0, 1, 8, 32, 96)):
        exact(sample, phase=f"movement+{elapsed}" if elapsed else "cohort", tick=start + elapsed)
        peak = max(peak, number(sample["census"], "bytes", 1, HEAP))
        number(sample["census"], "objects", 1)
        for key in ("pathRequests", "pathsDecided", "routablePaths", "pathExpansions", "searchedJoins"):
            number(sample, key)
    number(samples[-1], "routablePaths", 1)
    number(samples[-1], "pathExpansions", 1)
    exact(report, maxSampleBytes=peak)


def generation(report, size):
    exact(report, script="mainland", seed=17, size=size, factions=4)
    if size == 384:
        exact(report, limitNanosExclusive=MINUTE)
    nanos = number(report, "generationNanos", 1, MINUTE - 1 if size == 384 else math.inf)
    window(report, nanos / 1_000_000_000)


def startup(report):
    exact(report, script="mainland", seed=17, size=512, factions=4, lifecycle="RUNNING",
          expectedPages=1024, publishedPages=1024, prewarmLimitNanosExclusive=MINUTE, navLimitBytes=NAV)
    number(report, "navBytes", 1, NAV)
    launch = number(report, "launchNanos", 1)
    window(report, launch / 1_000_000_000)
    elapsed = launch - number(report, "importMillis") * 1_000_000
    exact(report, prewarmUpperBoundNanos=elapsed)
    number(report, "prewarmUpperBoundNanos", 0, MINUTE - 1)


def path_latency(report):
    exact(report, groupResults=100, routesReturned=100, workSamples=200, positiveWorkSamples=200,
          groupLimitTicks=5, workLimitNanos=2_000_000)
    number(report, "requestsAhead", 200)
    number(report, "groupP95Ticks", 0, 5)
    number(report, "workP99Nanos", 1, 2_000_000)
    paced_window(report, report["workSamples"])


def network(report):
    exact(report, samples=1200, mostVisibleMoving=600, limitBytesPerSecond=RATE, unencodablePackets=0)
    seconds = number(report, "secondsWith600SimultaneouslyVisibleMoving", 5, 60)
    rates = rows(report, "qualifyingBytesPerSecond", seconds)
    total = sum(number(rates, i, 0, RATE) for i in range(seconds))
    require(total > 0, "no traffic during full exposure")
    number(report, "allEncodedBytes", total)
    paced_window(report, report["samples"])


def paced_window(report, ticks):
    # TickPacer holds the server at 20 TPS. The window starts and ends inside a tick.
    window(report, (ticks - 1) / 20)


def population(load, ticks, target, stress):
    seconds = ticks // 20
    exact(load, samples=seconds, populationPerFactionAtStart=target, populationCapPerFactionAtStart=target)
    for index, faction in enumerate(rows(load, "factions", 4)):
        exact(faction, faction=index)
        for key in ("population", "livingUnits", "finishedBuildings"):
            metric = faction[key]
            minimum = number(metric, "min", 1 if key == "livingUnits" else 0)
            maximum = number(metric, "max", minimum, target if key == "population" else math.inf)
            floor = target // 5 if key == "finishedBuildings" else 0
            number(metric, "mean", max(minimum, floor), maximum, integer=False)
    # Consecutive losses can extend a deficit. The producer tracks individual refill deadlines.
    number(load, "populationRecoveryTailTicks", 1, 5)
    for index, proof in enumerate(rows(load, "populationEveryTick", 4)):
        exact(proof, faction=index, samples=ticks, overshootTicks=0, wrongCapTicks=0,
              missedRefillDeadlines=0, pendingRefill=False)
        minimum = number(proof, "minLivingUnits", 1, target)
        number(proof, "maxLivingUnits", minimum, target)
        deficit = number(proof, "deficitTicks", 0 if minimum == target else 1, ticks)
        number(proof, "longestMeasuredDeficitTicks", int(deficit > 0), deficit)
    for key in ("unitReplacements", "buildingReplacements", "fightDeaths"):
        number(load, key)
    for key in ("constructionCompleted", "fightHits"):
        number(load, key, 0 if stress else 1)
    carrying = rows(load, "secondsWithWorkersCarryingResources", 4)
    for i in range(4):
        number(carrying, i, 0 if stress else 1, seconds)


def budget(budgets, key, percentile, limit):
    row = budgets[key]
    exact(row, gate=key[0], percentile=percentile, limit=limit, verdict="report-only" if limit == -1 else "pass")
    # B subtracts the baseline and clamps at zero.
    ns = number(row, "ns", 0 if key == "b" else 1, math.inf if limit == -1 else limit)
    number(row, "p50", ns if percentile == .50 else 0, ns)
    number(row, "max", ns)


def workload(report, stress):
    ticks, target = (6000, 300) if stress else (24000, 150)
    exact(report, samples=ticks, ticks=ticks + 200, factions=4, seed=17, mapSize=512,
          terrainExcludedFromE=False, baselineIncludesBetweenTicks=True, baselineRegisteredMatches=0,
          baselineVanillaViewers=4, baselineSamples=600)
    paced_window(report, ticks)
    # 512 blocks span 32 or 33 chunks per axis, with two more on each side.
    require(number(report, "baselineChunks") in (36 * 36, 36 * 37, 37 * 37), "wrong baseline extent")
    number(report, "units", 1)
    number(report, "unitOrders", 1)
    # SoakResult.failedOrders adds Stuck.GIVE_UP to the refused command count.
    rungs = rows(report, "ladderRungs", 6)
    exact(report, failedOrders=number(rungs, 5))
    for prefix in ("baselineBetweenTicks", "baselineCombined", "baselineTick", "tick"):
        low = number(report, prefix + "P50", 0 if prefix == "baselineBetweenTicks" else 1)
        number(report, prefix + "P95", low)
    number(report, "betweenTicksMax")
    population(report["workload"], ticks, target, stress)
    number(report, "navBytes", 1, math.inf if stress else NAV)
    costs = report["multiplayer"]
    number(costs, "saveNanos", 1, math.inf if stress else 100_000_000)
    # PERF-12 gates absolute A at 600 units. Per-unit growth against M5 is diagnostic.
    per_unit = costs["perUnit"]
    exact(per_unit, units=4 * target)
    cost = number(per_unit, "aP95PerUnitNs", integer=False)
    number(per_unit, "aP95PerUnitWithAiNs", cost, integer=False)
    number(per_unit, "bP95PerUnitNs", integer=False)
    base = number(per_unit, "aBasePerUnitNs", 1, integer=False)
    require(number(per_unit, "aGrowth", integer=False) == cost / base, "inconsistent per-unit growth")
    budgets = report["budgets"]
    if stress:
        budget(budgets, "c", .95, 50_000_000)
        budget(budgets, "a", .99, -1)
        budget(budgets, "d", .99, -1)
        return
    budget(budgets, "a", .50, 5_000_000)
    budget(budgets, "a_p99", .99, 10_000_000)
    exact(budgets["a_p99"], p50=budgets["a"]["p50"], max=budgets["a"]["max"])
    budget(budgets, "b", .95, 17_000_000)
    budget(budgets, "c", .95, 23_000_000)
    budget(budgets, "d", .99, 2_000_000)
    most = number(budgets, "e_bodies_paired_most", 1)
    number(budgets, "e_bodies_paired_mean", 0, most, integer=False)
    seconds = ticks // 20
    for viewer in rows(budgets, "e", 4):
        total = number(viewer, "totalEncodedBytes", 1, RATE * seconds)
        exact(viewer, limit=RATE, bytesPerSecond=(total + seconds // 2) // seconds)


def verify(root):
    terrain = None
    summary = {}
    for name, check in (
        ("m12_core_state_384", heap),
        ("m12_generation_384", lambda report: generation(report, 384)),
        ("m12_generation_512", lambda report: generation(report, 512)),
        ("m12_startup_512", startup),
        ("m12_workload", lambda report: workload(report, False)),
        ("m12_workload_stress", lambda report: workload(report, True)),
        ("m12_path_latency", path_latency),
        ("m12_network_600", network),
    ):
        module = "core" if check is heap else "mod"
        path = root / module / "build/reports/perf" / f"{name}.json"
        try:
            report = json.loads(path.read_text(encoding="utf-8"), object_pairs_hook=unique_object,
                                parse_float=finite_float, parse_constant=finite_float)
            require(isinstance(report, dict), "expected a JSON object")
            if module == "mod":
                verdict = "report-only" if name == "m12_generation_512" else "pass"
                exact(report, test=name, verdict=verdict)
                if "violations" in report or (check not in (network, path_latency) and verdict == "pass"):
                    exact(report, violations=[])
                digest = report["terrainHash"]
                require(re.fullmatch("[0-9a-f]{64}", digest), "malformed terrain hash")
                if name != "m12_generation_384":
                    terrain = terrain or digest
                    require(digest == terrain, "different 512 terrain")
            check(report)
            summary[name] = report["verdict"]
        except (KeyError, TypeError, AttributeError, ValueError, OverflowError) as error:
            raise ValueError(f"{name}: {error}") from error
    return summary


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--root", type=Path, default=Path("."))
    args = parser.parse_args()
    try:
        print(json.dumps(verify(args.root), indent=2))
    except (OSError, ValueError) as error:
        print(f"PERF-12: {error}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
