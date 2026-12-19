"""Regression checks for roadmap cards and the ADR index."""

import contextlib
import io
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

import roadmap


class RoadmapTest(unittest.TestCase):
    row = "| [0001](0001-one.md) | One | Accepted (S5) | 2026-10-21 | §2 |\n"
    record = "# ADR-0001: One\n\n## Status\n\nAccepted; amended by 0022\n"

    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.docs = Path(self.tmp.name)
        (self.docs / "roadmap").mkdir()
        self.adr = self.docs / "adr"
        self.adr.mkdir()
        self.doc_patch = patch.object(roadmap, "DOCS", self.docs)
        self.doc_patch.start()
        self.addCleanup(self.doc_patch.stop)
        roadmap.DUPLICATES.clear()
        roadmap.RESERVE.clear()

    def index(self, rows):
        (self.adr / "README.md").write_text("## Index\n\n" + rows, encoding="utf-8")

    def adr_fixture(self):
        self.index(self.row)
        (self.adr / "0001-one.md").write_text(self.record, encoding="utf-8")

    def fixture(self, card_status="specified", with_adr=True):
        if with_adr:
            self.adr_fixture()
        (self.docs / "ROADMAP.md").write_text(
            "## Features per milestone\n### M5 · Combat\n"
            "| CMB-04 | Ranged combat | L | CMB-01 | specified |\n",
            encoding="utf-8",
        )
        (self.docs / "roadmap" / "M5-combat.md").write_text(
            "#### CMB-04 · Ranged combat\n- **Status:** " + card_status + "\n",
            encoding="utf-8",
        )

    def check(self):
        with contextlib.redirect_stdout(io.StringIO()):
            return roadmap.check()

    def test_utf8_documents_are_parsed_when_the_host_default_is_cp1251(self):
        self.fixture()
        original = Path.read_text

        def host_read(path, encoding=None, errors=None):
            return original(path, encoding=encoding or "cp1251", errors=errors)

        with patch.object(Path, "read_text", host_read):
            self.assertEqual(1, len(roadmap.roadmap_cards()))
            self.assertEqual(0, self.check())

    def test_empty_documents_fail_instead_of_succeeding_with_zero_cards(self):
        self.adr_fixture()
        (self.docs / "ROADMAP.md").write_text("# Roadmap\n", encoding="utf-8")
        self.assertEqual(1, self.check())

    def test_a_status_mismatch_fails(self):
        self.fixture("approved")
        self.assertEqual(1, self.check())

    def test_adr_status_formats_and_explanations(self):
        self.fixture()
        self.index(self.row + "\n| [0032](0032-two.md) | Two | Proposed (M7) | date | §5 |\n"
                   "## Other\n" + self.row)
        (self.adr / "0032-two.md").write_text(
            "# ADR-0032: Two\n\n- **Status:** Proposed - pending spike S1\n", encoding="utf-8")
        self.assertEqual(0, self.check())

    def test_empty_adr_index_and_directory_fail(self):
        self.fixture(with_adr=False)
        self.assertEqual(1, self.check())
        self.index("")
        self.assertEqual(1, self.check())

    def test_unlisted_file_fails_even_with_a_valid_index_entry(self):
        self.fixture()
        (self.adr / "0002-two.md").write_text(self.record.replace("0001", "0002"), encoding="utf-8")
        self.assertEqual(1, self.check())

    def test_adr_index_requires_each_file_exactly_once_and_matching_status(self):
        self.fixture()
        for rows in ("", self.row * 2, self.row + self.row.replace("0001", "0002"),
                     self.row + self.row.replace("Accepted", "Invalid"),
                     self.row.replace("one.md", "other.md"), self.row.replace("[0001]", "[0002]"),
                     self.row.replace("Accepted", "Proposed")):
            with self.subTest(rows=rows):
                self.index(rows)
                self.assertEqual(1, self.check())

    def test_duplicate_adr_number_in_distinct_files_fails(self):
        self.fixture()
        self.index(self.row + self.row.replace("one.md", "other.md"))
        (self.adr / "0001-other.md").write_text(self.record, encoding="utf-8")
        self.assertEqual(1, self.check())

    def test_adr_requires_matching_heading_and_leading_status(self):
        self.fixture()
        for record in (self.record.replace("0001", "0002"), self.record.replace("## Status", ""),
                       self.record.replace("Accepted", "Previously Accepted")):
            with self.subTest(record=record):
                (self.adr / "0001-one.md").write_text(record, encoding="utf-8")
                self.assertEqual(1, self.check())


if __name__ == "__main__":
    unittest.main()
