"""The default hosted matrix must partition the local perf and perfLong batches."""

import re
import unittest
import sys
import xml.etree.ElementTree as ET
from pathlib import Path


ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "tools"))
from perf_shards import scenes, verify_report

JOB = (ROOT / ".github/workflows/perf.yml").read_text().split("\n  perf:\n")[1].split("\n  m7:\n")[0]
ROWS = re.findall(r"^ +- shard: (\S+)\n +tasks: (.+)\n +filter: '([^']+)'$", JOB, re.M)


class PerfShardsTest(unittest.TestCase):
    def check_partition(self, rows):
        gradle = (ROOT / "mod/build.gradle").read_text()
        prefixes = re.search(r"def PERF_LONG = '([^']+)'", gradle)[1]
        local = {}
        for suffix, key in [("", "PERF_FILTER"), ("Long", "PERF_LONG_FILTER")]:
            pattern = re.search(rf'def {key} = "([^"]+)"', gradle)[1]
            local[":mod:runGameTestPerf" + suffix] = pattern.replace("${PERF_LONG}", prefixes)
        inventory = scenes() + ["future", "prewarm_512_generated_extra", "m_14_other"]
        inventory.extend(prefix + "future" for prefix in prefixes.split("|"))
        for scene in inventory:
            expected = [task for task, pattern in local.items() if re.match(pattern, scene)]
            actual = [task for _, tasks, pattern in rows if re.match(pattern, scene)
                      for task in tasks.split() if task in local]
            self.assertEqual(expected, actual, scene)

    def test_complete_disjoint_inventory(self):
        self.check_partition(ROWS)

    def test_missing_or_duplicate_shard_is_detected(self):
        prewarm = [row for row in ROWS if row[0] == "prewarm"]
        others = [row for row in ROWS if row[0] != "prewarm"]
        for broken in (others, ROWS + prewarm):
            with self.assertRaisesRegex(AssertionError, "prewarm_512_generated"):
                self.check_partition(broken)

    def test_report_requires_every_selected_case_once(self):
        cases = ("one", "two")
        for names in (cases, ("one",), ("one", "one"), ("one", "extra"), cases + ("extra",)):
            xml = ET.Element("testsuite")
            for name in names:
                ET.SubElement(xml, "testcase", classname="perftests", name=name)
            if names == cases:
                verify_report(xml, cases)
                ET.SubElement(xml[0], "skipped")
            with self.assertRaises(ValueError):
                verify_report(xml, cases)

    def test_hosted_jobs(self):
        self.assertCountEqual([name for name, _, _ in ROWS], ["regular", "prewarm", "early", "late"])
        self.assertEqual(len(ROWS), JOB.count("- shard:"))
        for name, tasks, pattern in ROWS:
            if name == "regular":
                self.assertEqual(tasks, ":core:jmh :core:jmhSpeedRatio :mod:runGameTestPerf :core:replaySeekPerf")
            elif name == "prewarm":
                self.assertEqual(tasks, ":mod:runGameTestPerf")
                self.assertEqual(pattern, "prewarm_512_generated$")
            else:
                self.assertEqual(tasks, ":mod:runGameTestPerfLong")
                self.assertEqual(pattern, "(mvp_|territory_|m_10_)" if name == "early" else "(m_11_|m_13_|m_14_expansion)")
        for setting in ("runs-on: ubuntu-24.04", "timeout-minutes: 180", "fail-fast: false",
                        "name: perf-reports-${{ matrix.shard }}", "if-no-files-found: error",
                        "python3 tools/perf_shards.py", "${{ matrix.tasks }}",
                        "'-Pperf.filter=${{ matrix.filter }}'", "-Pperf.ciFactor=3 -Psoak.ticks=2400 -Ploop.ticks=3600"):
            self.assertIn(setting, JOB)
