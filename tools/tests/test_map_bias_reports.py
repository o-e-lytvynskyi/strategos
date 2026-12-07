import importlib.util
import json
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

spec = importlib.util.spec_from_file_location("map_bias_reports", Path(__file__).parents[1] / "map_bias_reports.py")
reports = importlib.util.module_from_spec(spec)
spec.loader.exec_module(reports)

COMMIT = "a" * 40
GENERATOR_VERSION = 2


class MapBiasEvidenceTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name) / "shards"
        self.root.mkdir()

    def fixture(self, script, start, start0_wins=120, start1_wins=79):
        directory = self.root / f"map-bias-{script}-{start}"
        directory.mkdir(exist_ok=True)
        rows = []
        for seed in range(start, start + 50):
            winner = 0 if seed < start0_wins else 1 if seed < start0_wins + start1_wins else -1
            ticks = 72_000 if winner == -1 else 40_000
            row = dict(script=script, seed=seed, winnerSlot=winner, ticks=ticks,
                       stateHash=-seed, commands=[7, 10], wallMillis=5, failure="")
            rows.append(dict(row=row, ended=winner != -1))
        path = directory / "shard.json"
        payload = dict(schemaVersion=1, script=script, seedStart=start, seedCount=50,
                       generatorVersion=GENERATOR_VERSION, sourceSha=COMMIT, size=256, players=2,
                       limitTicks=72_000, rows=rows)
        self.write(path, payload)
        return path, payload

    def write(self, path, payload):
        path.write_text(json.dumps(payload), encoding="utf-8")

    def full_set(self, scripts=("highlands",), **wins):
        for script in scripts:
            for start in (0, 50, 100, 150):
                self.fixture(script, start, **wins)

    def aggregate(self, scripts=("highlands",)):
        return reports.aggregate(self.root, scripts, COMMIT, GENERATOR_VERSION)

    def test_complete_gate_preserves_all_eight_hundred_outcomes(self):
        scripts = ("mainland", "river", "highlands", "forest")
        self.full_set(scripts)
        result = self.aggregate(scripts)
        self.assertTrue(result["completeGate"])
        self.assertTrue(result["passed"])
        self.assertNotIn("diagnosticPassed", result)
        self.assertEqual([(row["script"], row["seed"]) for row in result["rows"]],
                         [(script, seed) for script in scripts for seed in range(200)])
        for tally in result["scripts"]:
            self.assertEqual((tally["start0Wins"], tally["start1Wins"], tally["draws"], tally["errors"]),
                             (120, 79, 1, 0))

    def test_121_wins_on_either_side_fails_the_complete_verdict(self):
        for wins in (dict(start0_wins=121, start1_wins=79), dict(start0_wins=79, start1_wins=121)):
            with self.subTest(wins=wins):
                self.full_set(reports.SCRIPTS, **wins)
                result = self.aggregate(reports.SCRIPTS)
                self.assertTrue(result["completeGate"])
                self.assertFalse(result["passed"])
                self.assertEqual(result["scripts"][0]["maxSideWins"], 121)

    def test_missing_and_unexpected_artifacts_and_files_fail(self):
        self.full_set()
        path = self.root / "map-bias-highlands-0" / "shard.json"
        path.unlink()
        with self.assertRaisesRegex(ValueError, "exactly shard.json"):
            self.aggregate()
        path.parent.rmdir()
        with self.assertRaisesRegex(ValueError, "incorrect artifact set"):
            self.aggregate()
        self.full_set()
        extra = path.parent / "summary.json"
        extra.touch()
        with self.assertRaisesRegex(ValueError, "exactly shard.json"):
            self.aggregate()
        extra.unlink()
        (self.root / "unexpected.txt").touch()
        with self.assertRaisesRegex(ValueError, "incorrect artifact set"):
            self.aggregate()

    def test_mismatched_shard_metadata_fails(self):
        self.full_set()
        for key, invalid in (("script", "river"), ("seedStart", 150), ("seedCount", 49),
                             ("sourceSha", "b" * 40), ("generatorVersion", 3), ("limitTicks", 71_999)):
            with self.subTest(key=key):
                path, payload = self.fixture("highlands", 100)
                payload[key] = invalid
                self.write(path, payload)
                with self.assertRaisesRegex(ValueError, f"incorrect {key}"):
                    self.aggregate()

    def test_bad_rows_fail_even_with_an_apparently_complete_shard(self):
        self.full_set()
        for key, invalid in (("seed", 101), ("seed", 150), ("script", "river"), ("winnerSlot", True),
                             ("ticks", 0), ("commands", [3]), ("stateHash", "bad"), ("wallMillis", -1),
                             ("failure", "setup command rejected")):
            with self.subTest(key=key, invalid=invalid):
                path, payload = self.fixture("highlands", 100)
                payload["rows"][0]["row"][key] = invalid
                self.write(path, payload)
                with self.assertRaises(ValueError):
                    self.aggregate()

    def test_early_draw_requires_a_match_end_event(self):
        self.full_set()
        path, payload = self.fixture("highlands", 150)
        draw = payload["rows"][-1]
        draw["row"]["ticks"] = 71_999
        self.write(path, payload)
        with self.assertRaisesRegex(ValueError, "seed 199 did not reach the tick limit"):
            self.aggregate()
        draw["ended"] = True
        self.write(path, payload)
        result = self.aggregate()
        self.assertTrue(result["diagnosticPassed"])
        self.assertEqual(result["scripts"][0]["draws"], 1)
        self.assertTrue(result["rows"][-1]["ended"])

    def test_subset_cli_reports_diagnostic_only_with_threshold_exit_status(self):
        output = self.root.parent / "diagnostic.json"
        for wins, exit_code in ((120, 0), (121, 1)):
            with self.subTest(wins=wins):
                self.full_set(start0_wins=wins, start1_wins=79)
                process = self.run_cli(output)
                self.assertEqual(process.returncode, exit_code, process.stderr)
                self.assertIn("DIAGNOSTIC", process.stdout)
                self.assertNotIn("(PASS)", process.stdout)
                result = json.loads(output.read_text(encoding="utf-8"))
                self.assertFalse(result["completeGate"])
                self.assertFalse(result["passed"])
                self.assertEqual(result["diagnosticPassed"], exit_code == 0)
                self.assertEqual(len(result["rows"]), 200)

    def test_cli_rejects_output_inside_artifact_root(self):
        output = self.root / "summary.json"
        result = self.run_cli(output)
        self.assertEqual(result.returncode, 1)
        self.assertIn("aggregate output must be outside the artifact root", result.stderr)
        self.assertFalse(output.exists())

    def run_cli(self, output):
        cli = Path(__file__).parents[1] / "map_bias_reports.py"
        return subprocess.run([sys.executable, str(cli), "--root", str(self.root), "--script", "highlands",
                               "--commit", COMMIT, "--generator-version", str(GENERATOR_VERSION),
                               "--output", str(output)], capture_output=True, text=True)

    def test_truncation_missing_seed_and_duplicate_keys_fail(self):
        self.full_set()
        path, payload = self.fixture("highlands", 100)
        path.write_text(json.dumps(payload)[:-1], encoding="utf-8")
        with self.assertRaisesRegex(ValueError, "map-bias-highlands-100"):
            self.aggregate()
        path.write_text(json.dumps(payload).replace('"seedStart": 100', '"seedStart": 99, "seedStart": 100'),
                        encoding="utf-8")
        with self.assertRaisesRegex(ValueError, "duplicate JSON key"):
            self.aggregate()
        payload["rows"].pop()
        self.write(path, payload)
        with self.assertRaisesRegex(ValueError, "expected 50 rows"):
            self.aggregate()


if __name__ == "__main__":
    unittest.main()
