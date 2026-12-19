"""Regression tests for the versioned, non-exempting advisory record."""
import copy
from pathlib import Path
import sys
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import review_advisories as review


class ReviewTest(unittest.TestCase):
    def setUp(self):
        self.book = review.read_record()
        self.entry = self.book["libraries"][0]
        self.item = self.entry["advisories"][0]

    def test_checked_in_record_is_consistent(self):
        alerts = review.validate(self.book)
        self.assertTrue(alerts)

    def test_empty_duplicate_or_unexplained_decisions_are_rejected(self):
        for field, value in [("reason", ""), ("decision", "ignore"), ("advisories", []),
                             ("advisories", [self.item, self.item])]:
            with self.subTest(field=field):
                book = copy.deepcopy(self.book)
                book["libraries"][0][field] = value
                with self.assertRaises(ValueError):
                    review.validate(book)
        self.book["libraries"].append(self.entry)
        with self.assertRaises(ValueError):
            review.validate(self.book)

    def test_missing_version_or_public_only_advisory_cannot_hide_behind_open_alerts(self):
        for coordinate in ("io.netty:netty-handler@4.1.97.Final", "org.apache.commons:commons-lang3@3.9"):
            book = copy.deepcopy(self.book)
            entry = next(row for row in book["libraries"] if row["coordinate"] == coordinate)
            if coordinate.startswith("io.netty"):
                entry["advisories"] = [item for item in entry["advisories"] if item["alert"] is not None]
            else:
                book["libraries"].remove(entry)
            with self.assertRaisesRegex(ValueError, "inventory"):
                review.validate(book)
        self.entry["coordinate"] = "com.google.guava:guava@0.0"
        with self.assertRaisesRegex(ValueError, "inventory"):
            review.validate(self.book)

    def test_platform_change_requires_reassessment(self):
        self.book["platform"]["neoforge"] = "0.0.0"
        with self.assertRaisesRegex(ValueError, "platform"):
            review.validate(self.book)

    def test_open_alert_must_match_number_advisory_package_and_severity(self):
        expected = review.validate(self.book)
        alert_rows = [{"number": i, "dependency": {"package": {"name": package}},
                       "security_advisory": {"ghsa_id": ghsa, "severity": severity}}
                      for i, (package, ghsa, severity) in expected.items()]
        review.compare(expected, alert_rows)
        changed = copy.deepcopy(alert_rows)
        changed[0]["security_advisory"]["severity"] = "unknown"
        for broken in ([], changed, alert_rows[1:], alert_rows + [alert_rows[0]],
                       alert_rows + [dict(alert_rows[0], number=999999)]):
            with self.assertRaises(ValueError):
                review.compare(expected, broken)
