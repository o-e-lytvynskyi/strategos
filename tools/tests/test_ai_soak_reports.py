import importlib.util
import json
from pathlib import Path
import tempfile
import unittest

spec = importlib.util.spec_from_file_location("ai_soak_reports", Path(__file__).parents[1] / "ai_soak_reports.py")
reports = importlib.util.module_from_spec(spec)
spec.loader.exec_module(reports)
COMMIT = "a" * 40
CASE = "twenty_seeds_of_the_mirrors_across_the_levels"
TOTALS = 'aisoak: 1 matches, 1 by conquest, 0 to the limit, 49873 game ticks in all\n'
LEVELS = ('very_easy', 'easy', 'normal', 'hard', 'very_hard')


def completed(seed, level=None):
    level = level or LEVELS[(seed - 1) % 5]
    return (f'aisoak seed {seed} ({level} mirror): conquered at tick 49873 (41.6 min), '
            'civic centres 0/1, buildings 4/19, phases 1/1 (2 is City); the journal replays to its hash\n')


class AiSoakEvidenceTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)

    def evidence(self, root, seed, case=CASE, inner=''):
        (root / reports.XML).parent.mkdir(parents=True, exist_ok=True)
        (root / reports.XML).write_text(
            f'<testsuites><testsuite><testcase classname="aisoak" name="{case}">{inner}</testcase></testsuite></testsuites>')
        (root / reports.LOG).parent.mkdir(parents=True, exist_ok=True)
        (root / reports.LOG).write_text(completed(seed) + TOTALS)

    def fixture(self, root, seed, commit=COMMIT):
        self.evidence(root, seed)
        result = reports.inspect(root, seed, commit)
        (root / reports.SUMMARY).parent.mkdir(parents=True, exist_ok=True)
        (root / reports.SUMMARY).write_text(json.dumps(result))
        return root

    def full_set(self):
        for seed in reports.SEEDS:
            self.fixture(self.root / f'aisoak-{seed}-reports', seed)

    def test_complete_set_has_every_seed_once(self):
        self.full_set()
        self.assertEqual(reports.aggregate(self.root, COMMIT)['seeds'], list(range(1, 21)))

    def test_current_case_accepts_each_mirror_level(self):
        self.evidence(self.root, 1)
        for seed, level in enumerate(LEVELS, 1):
            with self.subTest(level=level):
                (self.root / reports.LOG).write_text(completed(seed, level) + TOTALS)
                self.assertEqual(reports.inspect(self.root, seed, COMMIT)['ticks'], 49873)

    def test_stale_or_parenthesized_case_is_rejected(self):
        for case in ('twenty_seeds_of_normal_against_normal', CASE + '()'):
            with self.subTest(case=case):
                self.evidence(self.root, 1, case)
                with self.assertRaisesRegex(ValueError, 'expected exactly one AI soak case'):
                    reports.inspect(self.root, 1, COMMIT)

    def test_mixed_old_and_new_completions_are_rejected(self):
        self.evidence(self.root, 1)
        stale = 'aisoak seed 2: conquered at tick 500; the journal replays to its hash\n'
        (self.root / reports.LOG).write_text(completed(1) + stale + TOTALS)
        with self.assertRaisesRegex(ValueError, 'completed seed'):
            reports.inspect(self.root, 1, COMMIT)

    def test_single_seed_shard_cannot_restart_the_level_rotation(self):
        self.evidence(self.root, 7)
        (self.root / reports.LOG).write_text(completed(7, 'very_easy') + TOTALS)
        with self.assertRaisesRegex(ValueError, 'completed seed'):
            reports.inspect(self.root, 7, COMMIT)

    def test_missing_shard_is_rejected(self):
        self.fixture(self.root / 'aisoak-1-reports', 1)
        with self.assertRaises(ValueError): reports.aggregate(self.root, COMMIT)

    def test_mixed_commits_are_rejected(self):
        self.full_set()
        self.fixture(self.root / 'aisoak-20-reports', 20, 'b' * 40)
        with self.assertRaises(ValueError): reports.aggregate(self.root, COMMIT)

    def test_duplicate_or_wrong_completed_seed_is_rejected(self):
        root = self.fixture(self.root, 3)
        for text in [completed(3) * 2, completed(4), completed(3).replace(' (normal mirror)', '')]:
            (root / reports.LOG).write_text(text + TOTALS)
            with self.assertRaisesRegex(ValueError, 'completed seed'):
                reports.inspect(root, 3, COMMIT)

    def test_failed_skipped_empty_or_truncated_xml_is_rejected(self):
        root = self.fixture(self.root, 1)
        for inner in ['<failure/>', '<error/>', '<skipped/>']:
            self.evidence(root, 1, inner=inner)
            with self.assertRaises(ValueError): reports.inspect(root, 1, COMMIT)
        (root / reports.XML).write_text('<testsuite/>')
        with self.assertRaises(ValueError): reports.inspect(root, 1, COMMIT)

    def test_truncated_xml_is_rejected(self):
        root = self.fixture(self.root, 1)
        (root / reports.XML).write_text('<testsuite><testcase')
        with self.assertRaises(reports.ET.ParseError): reports.inspect(root, 1, COMMIT)

    def test_missing_final_summary_is_rejected(self):
        root = self.fixture(self.root, 1)
        (root / reports.LOG).write_text(completed(1))
        with self.assertRaises(ValueError): reports.inspect(root, 1, COMMIT)

    def test_changed_evidence_is_rejected_even_when_xml_passes(self):
        self.full_set()
        path = self.root / 'aisoak-1-reports' / reports.LOG
        path.write_text(path.read_text() + 'changed after manifest\n')
        with self.assertRaises(ValueError): reports.aggregate(self.root, COMMIT)


if __name__ == '__main__': unittest.main()
