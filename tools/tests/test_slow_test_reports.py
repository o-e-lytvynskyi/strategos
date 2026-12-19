import json
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import slow_test_reports as reports

COMMIT = "a" * 40
CLASS = "example.Slow1"


def suite(cls=CLASS, names=("run()",)):
    cases = "".join(f'<testcase classname="{cls}" name="{name}"/>' for name in names)
    return (f'<testsuite name="{cls}" tests="{len(names)}" failures="0" errors="0" skipped="0">'
            f'<properties/>{cases}<system-out/><system-err/></testsuite>')


class SlowTestEvidenceTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.repo = Path(temp.name)
        script = self.repo / "tools/slow_test_reports.py"
        script.parent.mkdir()
        shutil.copyfile(Path(__file__).parents[1] / script.name, script)
        self.root = self.repo / "build/slow-evidence"
        self.output = self.repo / "build/reports/slow.json"
        self.manifest = self.repo / "core/slow-shards.json"
        self.manifest.parent.mkdir()
        self.classes = {str(i): {f"example.Slow{i}": ["run()"]} for i in range(1, 7)}
        self.classes["1"]["example.More"] = ["run()"]
        self.manifest.write_text(json.dumps(self.classes))
        for shard, classes in self.classes.items():
            directory = self.root / f"core-slow-{shard}"
            directory.mkdir(parents=True)
            (directory / "commit.txt").write_text(COMMIT + "\n")
            for cls in classes:
                (directory / f"TEST-{cls}.xml").write_text(suite(cls))
        self.first = self.root / "core-slow-1"
        self.xml = self.first / f"TEST-{CLASS}.xml"

    def run_cli(self, commit=COMMIT):
        return subprocess.run(
            [sys.executable, "tools/slow_test_reports.py", "--root", "build/slow-evidence",
             "--commit", commit, "--output", "build/reports/slow.json"],
            cwd=self.repo, capture_output=True, text=True)

    def assert_rejected(self, commit=COMMIT):
        result = self.run_cli(commit)
        self.assertEqual(result.returncode, 1, result.stdout + result.stderr)
        self.assertIn("evidence rejected", result.stderr)
        self.assertNotIn("Traceback", result.stderr)
        self.assertFalse(self.output.exists())

    def test_manifest_matches_checked_in_layout(self):
        manifest = reports.read_manifest()
        self.assertEqual(set(manifest), set(self.classes))
        self.assertTrue(all(manifest.values()))

    def test_complete_shards_count_actual_cases(self):
        self.xml.write_text(suite(names=("run()[1]", "run()[2]")))
        self.classes["1"][CLASS] = ["run()[1]", "run()[2]"]
        self.manifest.write_text(json.dumps(self.classes))
        result = self.run_cli()
        self.assertEqual(result.returncode, 0, result.stderr)
        summary = json.loads(self.output.read_text())
        self.assertEqual(summary["commit"], COMMIT)
        self.assertEqual(summary["classes"], 7)
        self.assertEqual(summary["cases"], 8)
        self.assertEqual(summary["shards"]["1"][CLASS], ["run()[1]", "run()[2]"])

    def test_dropped_or_substituted_case_with_consistent_counters(self):
        self.classes["1"][CLASS] = ["run()[1]", "run()[2]"]
        self.manifest.write_text(json.dumps(self.classes))
        for names in [("run()[1]",), ("run()[1]", "other()")]:
            self.xml.write_text(suite(names=names))
            self.assert_rejected()

    def test_missing_extra_or_renamed_shard(self):
        extra = self.root / "core-slow-7"
        extra.mkdir()
        self.assert_rejected()
        self.first.rename(self.repo / "missing")
        self.assert_rejected()
        extra.rename(self.repo / "extra")
        self.assert_rejected()

    def test_missing_mixed_or_invalid_commit(self):
        marker = self.root / "core-slow-6/commit.txt"
        marker.write_text("b" * 40)
        self.assert_rejected()
        marker.rename(self.repo / "missing")
        self.assert_rejected()
        for directory in self.root.iterdir():
            (directory / "commit.txt").write_text("bad")
        self.assert_rejected("bad")

    def test_invalid_or_duplicate_manifest_entries(self):
        original = self.manifest.read_text()
        self.manifest.write_text('{"1": ["example.Other"], ' + original[1:])
        self.assert_rejected()
        for invalid in [[], {}, None, CLASS, {"bad name": ["run()"]}, {CLASS: []}, {CLASS: [1]},
                        {CLASS: [""]}, {CLASS: ["run()", "run()"]}, {"example.Slow2": ["run()"]}]:
            with self.subTest(invalid=invalid):
                self.manifest.write_text(json.dumps({**self.classes, "1": invalid}))
                self.assert_rejected()
        self.classes.pop("6")
        self.manifest.write_text(json.dumps(self.classes))
        (self.root / "core-slow-6").rename(self.repo / "sixth")
        self.assert_rejected()

    def test_swapped_classes_even_when_global_set_matches(self):
        second = self.root / "core-slow-2/TEST-example.Slow2.xml"
        self.xml.rename(second.parent / self.xml.name)
        second.rename(self.first / second.name)
        self.assert_rejected()

    def test_file_instead_of_shard_and_link_instead_of_report(self):
        original = self.repo / "original"
        self.xml.rename(original)
        self.xml.symlink_to(original)
        self.assert_rejected()
        self.xml.rename(self.repo / "link")
        original.rename(self.xml)
        self.first.rename(self.repo / "directory")
        self.first.write_text("not a directory")
        self.assert_rejected()

    def test_missing_duplicate_extra_and_unexpected_files(self):
        self.xml.rename(self.repo / "missing")
        self.assert_rejected()
        self.xml.write_text(suite())
        extra = self.first / "TEST-extra.xml"
        extra.write_text(suite())
        self.assert_rejected()
        extra.write_text(suite("example.Other"))
        self.assert_rejected()
        extra.rename(self.first / "unexpected.xml")
        self.assert_rejected()

    def test_failed_skipped_and_errored_even_when_counters_disagree(self):
        for counter, tag in [("failures", "failure"), ("errors", "error"), ("skipped", "skipped")]:
            for xml in [suite().replace(f'{counter}="0"', f'{counter}="1"'),
                        suite().replace(f'{counter}="0"', ""),
                        suite().replace('name="run()"/>', f'name="run()"><{tag}/></testcase>')]:
                with self.subTest(xml=xml):
                    self.xml.write_text(xml)
                    self.assert_rejected()

    def test_invalid_xml_suite_counts_or_case_identity(self):
        for xml in ["<testsuite", suite().replace("testsuite", "testsuites"),
                    suite().replace('tests="1"', 'tests="2"'), suite().replace('tests="1"', ""),
                    suite(names=()), suite(names=(" ",)), suite(names=("run()", "run()")),
                    suite().replace('name="run()"', ""),
                    suite().replace(f'classname="{CLASS}"', 'classname="example.Other"'),
                    suite().replace(f'name="{CLASS}"', 'name="example.Other"'),
                    suite().replace("<properties/>", "<other/>"),
                    suite().replace('name="run()"/>', 'name="run()"><rerunFailure/></testcase>'),
                    suite().replace("<properties/>", f"<properties>{suite()}</properties>")]:
            with self.subTest(xml=xml):
                self.xml.write_text(xml)
                self.assert_rejected()
