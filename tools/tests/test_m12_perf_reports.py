"""L0 contract fixtures for the eight reports emitted by the M12 dispatch."""

import json
from pathlib import Path
import sys
import tempfile
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import m12_perf_reports as reports

CORE = "m12_core_state_384"
GEN = "m12_generation_384"
LARGE = "m12_generation_512"
START = "m12_startup_512"
BASE = "m12_workload"
STRESS = "m12_workload_stress"
PATH = "m12_path_latency"
NET = "m12_network_600"
SECOND = 1_000_000_000
RATE = 102_400


def measurement(name, **fields):
    seconds = {BASE: 1200, STRESS: 300, PATH: 10, NET: 60}.get(name, 62)
    return dict(test=name, verdict="pass", terrainHash="a" * 64, foreignCpu=0.02,
                foreignLoad=dict(available=True, logicalCpus=12, mean=0.02, gateLimit=0.075,
                                 intervals=seconds, seconds=seconds, windowSeconds=seconds, intervalSeconds=1,
                                 preflight=dict(seconds=0, mean=1), reasons=["proposed: short preflight"]),
                **fields)


def budget(gate, percentile, limit, value):
    return dict(gate=gate, percentile=percentile, limit=limit, ns=value, p50=0 if gate == "b" else value,
                max=value, verdict="pass" if limit > 0 else "report-only")


def workload(stress):
    ticks, pop = (6000, 300) if stress else (24000, 150)
    factions = []
    recovery = []
    for f in range(4):
        factions.append(dict(faction=f, population=dict(min=pop-1, mean=pop-0.5, max=pop),
                             livingUnits=dict(min=pop-1, mean=pop-0.5, max=pop),
                             finishedBuildings=dict(min=59, mean=60, max=61)))
        recovery.append(dict(faction=f, samples=ticks, minLivingUnits=pop-1, maxLivingUnits=pop,
                             deficitTicks=ticks//2, longestMeasuredDeficitTicks=6, overshootTicks=0,
                             wrongCapTicks=0, missedRefillDeadlines=0, pendingRefill=False))
    load = dict(samples=ticks//20, populationPerFactionAtStart=pop, populationCapPerFactionAtStart=pop,
                factions=factions, populationEveryTick=recovery, populationRecoveryTailTicks=5,
                unitReplacements=1, buildingReplacements=0, fightDeaths=0, fightHits=int(not stress),
                constructionCompleted=int(not stress), secondsWithWorkersCarryingResources=[int(not stress)] * 4)
    if stress:
        budgets = dict(a=budget("a", .99, -1, 11_000_000), d=budget("d", .99, -1, 3_000_000),
                       c=budget("c", .95, 50_000_000, 50_000_000))
    else:
        budgets = dict(a=dict(budget("a", .50, 5_000_000, 5_000_000), max=10_000_000), a_p99=dict(budget("a", .99, 10_000_000, 10_000_000), p50=5_000_000),
                       b=budget("b", .95, 17_000_000, 17_000_000), c=budget("c", .95, 23_000_000, 23_000_000),
                       d=budget("d", .99, 2_000_000, 2_000_000), e_bodies_paired_most=12, e_bodies_paired_mean=2.5,
                       e=[dict(bytesPerSecond=RATE, totalEncodedBytes=RATE*1200, limit=RATE) for _ in range(4)])
    return measurement(STRESS if stress else BASE, samples=ticks, ticks=ticks+200, units=4*pop-int(stress), factions=4,
                       mapSize=512, seed=17, terrainExcludedFromE=False, baselineIncludesBetweenTicks=True,
                       baselineRegisteredMatches=0, baselineChunks=1296, baselineVanillaViewers=4, baselineSamples=600,
                       baselineBetweenTicksP50=1, baselineBetweenTicksP95=2, baselineCombinedP50=2,
                       baselineCombinedP95=3, baselineTickP50=1, baselineTickP95=1, tickP50=1, tickP95=2,
                       betweenTicksMax=1, violations=[], budgets=budgets, workload=load, unitOrders=5, failedOrders=1,
                       ladderRungs=[0, 1, 1, 1, 1, 1],
                       navBytes=32 << 20, multiplayer=dict(saveNanos=100_000_000,
                       perUnit=dict(units=4*pop, aP95PerUnitNs=200, aP95PerUnitWithAiNs=201,
                                    bP95PerUnitNs=12, aBasePerUnitNs=100, aGrowth=2)))


def fixture():
    small = dict(script="mainland", seed=17, size=384, factions=4)
    large = dict(small, size=512)
    samples = [dict(phase=f"movement+{n}" if n else "cohort", tick=1+n, pathRequests=n, pathsDecided=n,
                    routablePaths=n, pathExpansions=n, searchedJoins=0, census=dict(bytes=64 << 20, objects=12))
               for n in (0, 1, 8, 32, 96)]
    return {
        CORE: dict(verdict="PASS", limitBytes=64 << 20, maxSampleBytes=64 << 20, samples=samples,
                   root="dev.strategos.core.sim.MatchCoreImpl", publishedPages=576, factions=4,
                   unitsPerFaction=150, units=600, map=dict(script="mainland", seed=17, sizeX=384, sizeZ=384),
                   negativeControl=dict(verdict="FAIL", census=dict(bytes=(64 << 20)+16, objects=1))),
        GEN: dict(measurement(GEN, **small, violations=[], generationNanos=60*SECOND-1,
                              limitNanosExclusive=60*SECOND), terrainHash="b"*64),
        LARGE: dict(measurement(LARGE, **large, generationNanos=61*SECOND), verdict="report-only"),
        START: measurement(START, **large, violations=[], lifecycle="RUNNING", launchNanos=61*SECOND-1,
                           importMillis=1000, prewarmUpperBoundNanos=60*SECOND-1, prewarmLimitNanosExclusive=60*SECOND,
                           expectedPages=1024, publishedPages=1024, navBytes=32 << 20, navLimitBytes=32 << 20),
        BASE: workload(False), STRESS: workload(True),
        PATH: measurement(PATH, requestsAhead=200, groupResults=100, routesReturned=100, workSamples=200,
                          positiveWorkSamples=200, groupP95Ticks=5, groupLimitTicks=5, workP99Nanos=2_000_000,
                          workLimitNanos=2_000_000),
        NET: measurement(NET, samples=1200, mostVisibleMoving=600, secondsWith600SimultaneouslyVisibleMoving=5,
                         qualifyingBytesPerSecond=[RATE]*5, limitBytesPerSecond=RATE, allEncodedBytes=RATE*6,
                         unencodablePackets=0),
    }


class M12ReportsTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        for name, data in fixture().items():
            path = self.path(name)
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(json.dumps(data), encoding="utf-8")

    def path(self, name):
        return self.root / ("core" if name == CORE else "mod") / "build/reports/perf" / (name + ".json")

    def reject(self, name, **changes):
        path = self.path(name)
        original = path.read_text(encoding="utf-8")
        for field, bad in changes.items():
            with self.subTest(report=name, field=field, value=bad):
                data = json.loads(original)
                node = data
                *parents, leaf = field.split(".")
                for part in parents:
                    node = node[int(part) if part.isdigit() else part]
                node[int(leaf) if leaf.isdigit() else leaf] = bad
                path.write_text(json.dumps(data), encoding="utf-8")
                with self.assertRaises(ValueError):
                    reports.verify(self.root)
                path.write_text(original, encoding="utf-8")

    def test_complete_at_limits_including_report_only_exceptions(self):
        reports.verify(self.root)

    def test_every_file_is_required_and_bound_to_its_verdict(self):
        for name in fixture():
            self.reject(name, verdict="invalid")
            if name != CORE:
                self.reject(name, test="other", foreignCpu=True, **{"foreignLoad.seconds": 0})
            path = self.path(name)
            original = path.read_text(encoding="utf-8")
            for text in ("{}", "[]", "null", "{", '{"verdict":"fail",' + original[1:],
                         '{"extra":[NaN],' + original[1:]):
                with self.subTest(name=name, text=text[:20]), self.assertRaises(ValueError):
                    path.write_text(text, encoding="utf-8")
                    reports.verify(self.root)
            path.write_text(original, encoding="utf-8")
        with self.assertRaises(OSError):
            reports.verify(self.root / "absent")

    def test_short_windows_and_busy_host_cannot_claim_pass(self):
        for name in (GEN, LARGE, START, BASE, STRESS, PATH, NET):
            self.reject(name, **{"foreignLoad.windowSeconds": 1, "foreignLoad.preflight.seconds": 3,
                                 "foreignLoad.reasons": ["gate: excessive load"]})

    def test_report_only_costs_and_partial_exposure(self):
        stress = fixture()[STRESS]
        stress["multiplayer"]["saveNanos"] = 200_000_000
        stress["navBytes"] = 33 << 20
        self.path(STRESS).write_text(json.dumps(stress), encoding="utf-8")
        net = fixture()[NET]
        net["qualifyingBytesPerSecond"][0] = 0
        self.path(NET).write_text(json.dumps(net), encoding="utf-8")
        reports.verify(self.root)

    def test_generation_and_startup(self):
        self.reject(GEN, limitNanosExclusive=61*SECOND, generationNanos=60*SECOND, size=512, violations=["bad"])
        self.reject(LARGE, generationNanos=0, verdict="pass", seed=18, terrainHash="x")
        self.reject(START, launchNanos=1, importMillis=-1, prewarmUpperBoundNanos=60*SECOND, publishedPages=1023,
                    lifecycle="FAULTED", navBytes=(32 << 20)+1, navLimitBytes=64 << 20, terrainHash="c"*64)

    def test_workload_scope_and_population(self):
        for name in (BASE, STRESS):
            self.reject(name, ticks=24000, samples=0, baselineSamples=599, baselineVanillaViewers=3,
                        baselineRegisteredMatches=1, terrainExcludedFromE=True, unitOrders=0, violations=["bad"],
                        baselineChunks=1, failedOrders=2,
                        **{"workload.samples": 10, "workload.factions.2.faction": 1,
                           "workload.factions.0.finishedBuildings.mean": 20, "workload.populationRecoveryTailTicks": 6,
                           "workload.populationEveryTick.1.pendingRefill": True,
                           "workload.populationEveryTick.1.samples": 100,
                           "workload.populationEveryTick.1.missedRefillDeadlines": 1,
                           "workload.populationEveryTick.3.wrongCapTicks": 1,
                           "workload.populationEveryTick.0.overshootTicks": 1,
                           "workload.populationEveryTick.2.minLivingUnits": 0})
        self.reject(BASE, **{"workload.secondsWithWorkersCarryingResources.2": 0, "workload.fightHits": 0,
                            "workload.constructionCompleted": 0})

    def test_budgets_and_telemetry(self):
        self.reject(BASE, **{"budgets.a_p99.p50": 1, "multiplayer.perUnit.aGrowth": 1,
                             "workload.factions.1.population.max": 151})
        self.reject(BASE, navBytes=(32 << 20)+1, **{
            "budgets.a.ns": 5_000_001, "budgets.a_p99.limit": 11_000_000, "budgets.b.percentile": .9,
            "budgets.c.verdict": "report-only", "budgets.d.ns": 0, "budgets.e.1.totalEncodedBytes": RATE*1200+1,
            "budgets.e.2.bytesPerSecond": 1, "budgets.e.3.limit": RATE+1, "budgets.e_bodies_paired_most": 0,
            "multiplayer.saveNanos": 100_000_001, "multiplayer.perUnit.aGrowth": float("nan"),
            "foreignLoad.mean": .2, "foreignLoad.gateLimit": .9, "foreignLoad.available": False})
        self.reject(STRESS, **{"budgets.c.ns": 50_000_001, "budgets.a.verdict": "pass", "budgets.d.limit": 1})

    def test_focused_probes(self):
        self.reject(PATH, requestsAhead=199, groupResults=99, routesReturned=99, workSamples=199,
                    positiveWorkSamples=199, groupP95Ticks=6, groupLimitTicks=6, workP99Nanos=2_000_001,
                    workLimitNanos=3_000_000)
        self.reject(NET, samples=1199, mostVisibleMoving=599, secondsWith600SimultaneouslyVisibleMoving=4,
                    qualifyingBytesPerSecond=[0]*5, unencodablePackets=1, allEncodedBytes=1,
                    limitBytesPerSecond=RATE+1, **{"qualifyingBytesPerSecond.1": RATE+1})

    def test_heap_control_and_samples(self):
        self.reject(CORE, limitBytes=65 << 20, maxSampleBytes=1, publishedPages=575, units=599,
                    **{"negativeControl.verdict": "PASS", "negativeControl.census.bytes": 64 << 20,
                       "samples.1.census.bytes": (64 << 20)+1, "samples.2.tick": 8,
                       "samples.3.phase": "other", "samples.4.routablePaths": 0})

    def test_dispatch_validates_both_modules(self):
        workflow = (Path(__file__).resolve().parents[2] / ".github/workflows/perf.yml").read_text(encoding="utf-8")
        job = workflow.split("\n  m12:\n", 1)[1]
        self.assertIn("python3 tools/m12_perf_reports.py", job.split("uses: actions/upload-artifact", 1)[0])
