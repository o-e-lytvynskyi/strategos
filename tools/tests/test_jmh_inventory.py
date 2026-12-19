"""L0: perf.yml must not advertise individual JMH scores outside the comparison gate."""

import json
from pathlib import Path
import re
import sys
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from jmh_pair_reports import key

ROOT = Path(__file__).resolve().parents[2]


class JmhInventoryTest(unittest.TestCase):
    def test_workflow_benchmarks_have_comparison_coverage(self):
        workflow = (ROOT / ".github/workflows/perf.yml").read_text(encoding="utf-8")
        suite = json.loads((ROOT / "perf/jmh-suite.json").read_text(encoding="utf-8"))
        baseline = json.loads((ROOT / "perf/baseline-m4pro.json").read_text(encoding="utf-8"))
        expected = {key(row) for row in suite["configurations"]}
        self.assertEqual(len(expected), len(suite["configurations"]))
        self.assertFalse(expected - {key(row) for row in baseline})
        methods = {name for name, _ in expected}
        self.assertEqual(len(methods), suite["benchmarkMethods"])
        self.assertIn("dev.strategos.core.bench.VisionBench.moveAndRestamp", methods)
        self.assertIn("--manifest candidate/perf/jmh-suite.json", workflow)
        self.assertIn(":core:jmhCompare", workflow)
        for reference in re.findall(r"\b(?:\w+\.)*\w+Bench\.\w+", workflow):
            matches = [name for name in methods if name == reference or name.endswith("." + reference)]
            self.assertEqual(len(matches), 1, reference)

    def test_no_ungated_jmh_score_prints(self):
        workflow = (ROOT / ".github/workflows/perf.yml").read_text(encoding="utf-8")
        # The M8 presence check and template diagnostic may inspect and archive JMH data.
        for step in workflow.split("      - name: "):
            if re.search(r"\b\w+Bench\.\w+|primaryMetric|reports/jmh/result\.json", step):
                self.assertNotRegex(step, r"\bprint\s*\(|\bcat\s+[^\n]*\.json")
