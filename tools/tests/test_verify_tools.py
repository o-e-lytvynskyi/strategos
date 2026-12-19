"""Regression tests for the tools gate and small standalone utilities."""

import json
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import patch

TOOLS = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(TOOLS))
import alter_golden
import desktop_load
import m8_perf_reports
import png_diff


class VerifyToolsTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        (self.root / "tests").mkdir()
        shutil.copy(TOOLS / "verify_tools.py", self.root)
        for directory, name in [(self.root, "first"), (self.root / "tests", "second")]:
            (self.root / f"{name}.py").write_text("def answer(): return 42\n")
            (directory / f"test_{name}.py").write_text(
                f"import unittest, {name}\nclass Case(unittest.TestCase):\n"
                f"    def test_answer(self): self.assertEqual({name}.answer(), 42)\n")

    def verify(self, directory=None):
        return subprocess.run([sys.executable, "verify_tools.py"], cwd=directory or self.root,
                              capture_output=True, text=True)

    def test_both_directories_run_without_packages(self):
        result = self.verify()
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("Ran 2 tests", result.stderr)

    def test_import_only_does_not_cover_a_new_tool(self):
        (self.root / "unused.py").write_text("class Example: pass\ndef setup(): pass\nsetup()\n")
        (self.root / "test_first.py").write_text(
            "import unittest\nclass Case(unittest.TestCase):\n    def test_import(self):\n"
            "        import first, unused\n        first.answer()\n")
        result = self.verify()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("unused.py", result.stderr)

    def test_unexercised_nested_tool_fails(self):
        folder = self.root / "helpers"
        folder.mkdir()
        (folder / "extra.py").write_text("def unused(): pass\n")
        result = self.verify()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("extra.py", result.stderr)

    def test_empty_test_file_fails(self):
        (self.root / "tests/test_forgotten.py").write_text("def test_missing(): pass\n")
        result = self.verify()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("test_forgotten.py", result.stderr)

    def test_missing_test_group_fails(self):
        root = self.root / "fixture"
        (root / "tests").mkdir(parents=True)
        for name in ("verify_tools.py", "test_first.py", "first.py"):
            shutil.copy(self.root / name, root)
        result = self.verify(root)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("No test files in tests", result.stderr)

    def test_skipped_case_fails_even_when_the_tool_is_exercised(self):
        with (self.root / "test_first.py").open("a") as file:
            file.write("    def test_skipped(self): self.skipTest('disabled')\n")
        self.assertNotEqual(self.verify().returncode, 0)


class UtilityTest(unittest.TestCase):
    def test_scaled_load_is_capped_at_one_core(self):
        with patch.object(desktop_load, "time") as clock, patch.object(desktop_load, "signal"), \
                patch.object(desktop_load, "busy_for") as busy:
            clock.monotonic.side_effect = [0, 0, 0, 1]
            desktop_load.app("demo", 0.6, 20, (1, 2), 0.1, 1, 2, 1)
            busy.assert_called_once_with(desktop_load.SLICE)
            clock.sleep.assert_called_once_with(0)

    def test_altered_png_diff_is_confined_to_the_centre(self):
        with tempfile.TemporaryDirectory() as temp:
            original, copy = Path(temp) / "original.png", Path(temp) / "copy.png"
            alter_golden.write_png(original, 65, 65, [bytes(65 * 3)] * 65)
            shutil.copy(original, copy)
            alter_golden.alter(copy)
            self.assertEqual(png_diff.compare(original, copy), (65**2, 63**2, 63**2, [1, 1, 63, 63]))

    def test_fog_report_rejects_failed_measurement_and_missing_fog_edge(self):
        with tempfile.TemporaryDirectory() as temp:
            folder = Path(temp)
            fog = dict(fogEdge=False, vision={}, retracking={}, pairing={})
            for verdict, reason in [("fail", "failed measurement"), ("pass", "fogEdge")]:
                report = dict(test="demo", verdict=verdict, violations=[], fog=fog)
                (folder / "demo.json").write_text(json.dumps(report))
                with self.assertRaisesRegex(ValueError, reason):
                    m8_perf_reports.check_fog(folder, "demo", 1, 1, False)
