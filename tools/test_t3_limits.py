"""Tests for tools/t3_limits.py: the readings and the route."""

import datetime as dt
import json
import os
import tempfile
import sys
import contextlib
import io
import unittest
from pathlib import Path
from unittest import mock

sys.path.insert(0, str(Path(__file__).resolve().parent))  # `python3 -m unittest tools/test_t3_limits.py` from the root

import t3_limits as L  # noqa: E402

USAGE = """\
You are currently using your subscription to power your Claude Code usage

Current session: 17% used · resets Dec 6 at 8pm (Europe/Kiev)
Current week (all models): 48% used · resets Dec 10 at 12pm (Europe/Kiev)
Current week (Fable): 0% used · resets Dec 10 at 12pm (Europe/Kiev)

Last 24h · 1068 requests · 6 sessions
  68%  Start fresh when you switch tasks · run /clear
"""


def cache(windows, unavailable=None, checked=None):
    usage = {"checkedAt": checked or L.iso(L.now()), "windows": windows}
    if unavailable:
        usage["unavailable"] = {"reason": "unsupported", "message": unavailable}
    return {"installed": True, "enabled": True, "usageLimits": usage}


def win(wid, pct, label=None):
    return {"id": wid, "label": label or wid, "usedPercent": pct, "resetsAt": "2026-12-06T20:00:00Z"}


CLAUDE_OK = cache([win("five_hour", 17, "Session"), win("seven_day", 49, "Weekly"), win("seven_day_fable", 0)])


class ReadingTest(unittest.TestCase):
    def test_claude_cli_text_maps_to_t3_ids(self):
        ws = {w["id"]: w for w in L.parse_claude_usage(USAGE)}
        self.assertEqual(set(ws), {"five_hour", "seven_day", "seven_day_fable"})
        self.assertAlmostEqual(ws["five_hour"]["used"], 0.17)
        self.assertEqual(ws["seven_day"]["resets"], "Dec 10 at 12pm (Europe/Kiev)")

    def test_t3_cache_without_windows_is_unknown(self):
        r = L.reading_from_t3_cache(cache([], "Sign in with Google to see Antigravity limits."))
        self.assertEqual(r["status"], "unknown")
        self.assertIn("Sign in", r["error"])


    def test_malformed_caches_read_as_missing_or_unknown_never_crash(self):
        for payload in ([], "x", None, 3):
            self.assertEqual(L.reading_from_t3_cache(payload)["status"], "unknown")
        for usage in ({"windows": None}, {"windows": "x"}, {"windows": [None, 3]}, {"unavailable": "x"},
                      {"windows": [{"id": "five_hour", "usedPercent": None}]},
                      {"windows": [{"id": 5, "usedPercent": 10}]},
                      {"windows": [{"id": "five_hour", "usedPercent": True}]}, {"checkedAt": 5}):
            r = L.reading_from_t3_cache({"usageLimits": usage})
            self.assertEqual((r["status"], r["windows"]), ("unknown", []), usage)
        self.assertIsNone(L.parse_time(12345))


class RouteTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.env = {k: os.environ.get(k) for k in ("T3_CACHE_DIR", "STRATEGOS_T3_STATE", "STRATEGOS_AG")}
        os.environ["T3_CACHE_DIR"] = self.tmp.name
        os.environ["STRATEGOS_T3_STATE"] = self.tmp.name
        os.environ.pop("STRATEGOS_AG", None)
        self.cfg = L.load_config()
        self.cfg["providers"]["claude"]["cli_fallback"] = False  # tests never start the CLI

    def tearDown(self):
        for k, v in self.env.items():
            if v is None:
                os.environ.pop(k, None)
            else:
                os.environ[k] = v
        self.tmp.cleanup()

    def write(self, name, payload):
        Path(self.tmp.name, f"{name}.json").write_text(json.dumps(payload))

    def route(self, tier, marks=(), after=None):
        readings = {n: L.read_provider(n, self.cfg, False) for n in self.cfg["providers"]}
        return L.route_tier(tier, self.cfg, readings, list(marks), after)

    def test_antigravity_first_while_gemini_window_has_room(self):
        self.write("antigravity", cache([win("gemini-pro", 40)]))
        self.write("claudeAgent", CLAUDE_OK)
        r = self.route("worker")
        self.assertEqual((r["provider"], r["model"], r["verdict"]), ("antigravity", "gemini-4-hydrogen", "ok"))

    def test_gemini_at_80_percent_falls_through(self):
        self.write("antigravity", cache([win("gemini-pro", 80), win("claude-models", 10)]))
        self.write("claudeAgent", CLAUDE_OK)
        self.assertEqual(self.route("worker")["model"], "claude-sonnet-5-5")
        fast = self.route("fast")
        self.assertEqual((fast["provider"], fast["model"]), ("claude", "claude-haiku-5-5"))

    def test_unknown_antigravity_quota_still_tries_it(self):
        self.write("antigravity", cache([], "Sign in with Google to see Antigravity limits."))
        self.write("claudeAgent", CLAUDE_OK)
        r = self.route("worker")
        self.assertEqual((r["provider"], r["verdict"]), ("antigravity", "try"))

    def test_mark_holds_until_its_reset(self):
        self.write("antigravity", cache([]))
        self.write("claudeAgent", CLAUDE_OK)
        later = L.iso(L.now() + dt.timedelta(hours=1))
        earlier = L.iso(L.now() - dt.timedelta(hours=1))
        self.assertEqual(self.route("fast", [{"provider": "antigravity", "match": "hydrogen", "until": later}])["provider"], "claude")
        self.assertEqual(self.route("fast", [{"provider": "antigravity", "match": None, "until": earlier}])["provider"], "antigravity")

    def test_missing_antigravity_means_claude(self):
        self.write("claudeAgent", CLAUDE_OK)
        r = self.route("architect")
        self.assertEqual((r["provider"], r["model"]), ("claude", "claude-opus-5-5"))

    def test_wait_when_everything_is_spent(self):
        self.write("antigravity", cache([win("gemini-pro", 95), win("claude-models", 99)]))
        self.write("claudeAgent", cache([win("five_hour", 93), win("seven_day", 50)]))
        self.assertEqual(self.route("worker")["provider"], "wait")

    def test_reviewer_of_another_family_than_the_implementer(self):
        self.write("antigravity", cache([win("gemini-pro", 10), win("claude-models", 10)]))
        self.write("claudeAgent", CLAUDE_OK)
        self.assertEqual(self.route("reviewer", after="gemini-4-hydrogen")["model"], "claude-sonnet-5-5")
        r = self.route("reviewer", after="claude-sonnet-5-5")
        self.assertEqual((r["provider"], r["model"], r["options"]), ("antigravity", "gemini-4-hydrogen", {"thought_level": "xhigh"}))

    def test_same_family_reviewer_only_as_a_fallback_and_said(self):
        self.write("antigravity", cache([win("gemini-pro", 90), win("claude-models", 10)]))
        self.write("claudeAgent", CLAUDE_OK)
        r = self.route("reviewer", after="claude-sonnet-5-5")
        self.assertEqual((r["provider"], r["model"], r["verdict"]), ("antigravity", "claude-sonnet-5-5", "same-family"))
        self.assertIn("same family", r["why"])

    def test_hydrogen_worker_thinks_at_its_default(self):
        worker = self.cfg["tiers"]["worker"]["candidates"][0]
        self.assertEqual((worker["model"], worker["options"]["thought_level"]), ("gemini-4-hydrogen", "high"))

    def test_antigravity_ok_without_the_claude_window_still_tries(self):
        self.write("antigravity", cache([win("gemini-pro", 90)]))
        self.write("claudeAgent", CLAUDE_OK)
        r = self.route("worker")
        self.assertEqual((r["provider"], r["model"], r["verdict"]), ("antigravity", "claude-sonnet-5-5", "try"))

    def test_claude_cli_fallback_when_the_cache_is_stale(self):
        self.cfg["providers"]["claude"]["cli_fallback"] = True
        stale = L.iso(L.now() - dt.timedelta(hours=2))
        self.write("claudeAgent", cache([win("five_hour", 10)], checked=stale))
        cli = {"status": "ok", "source": "claude-cli", "checked_at": L.iso(L.now()), "windows": []}
        with mock.patch.object(L, "read_claude_cli", return_value=cli):
            self.assertEqual(L.read_provider("claude", self.cfg, False)["source"], "claude-cli")
        with mock.patch.object(L, "read_claude_cli", return_value={"status": "missing", "error": "no"}):
            r = L.read_provider("claude", self.cfg, False)
            self.assertEqual((r["source"], r["status"]), ("t3-cache", "ok"))
            self.assertIn("min old", r["note"])

    def test_a_mark_without_a_time_has_lapsed(self):
        self.write("antigravity", cache([]))
        self.write("claudeAgent", CLAUDE_OK)
        self.assertEqual(self.route("fast", [{"provider": "antigravity", "match": None, "until": None}])["provider"], "antigravity")

    def main(self, *argv):
        out = io.StringIO()
        with mock.patch.object(L, "read_claude_cli", return_value={"status": "missing", "error": "test"}), \
                contextlib.redirect_stdout(out):
            code = L.main(list(argv))
        return code, out.getvalue()

    def test_cli_flags_after_the_subcommand_and_roles_as_agents(self):
        self.write("antigravity", cache([win("gemini-pro", 10)]))
        self.write("claudeAgent", CLAUDE_OK)
        code, out = self.main("route", "--no-antigravity")
        self.assertEqual(code, 0)
        self.assertNotIn("antigravity", out)
        code, out = self.main("--no-antigravity", "route", "api-lookup", "--json")
        row, = json.loads(out)
        self.assertEqual((row["tier"], row["provider"], row["agent"]), ("fast", "claude", "api-lookup"))
        code, out = self.main("route", "implementer")
        self.assertIn("gemini-4-hydrogen thought_level=high", out)
        self.assertNotIn("agent=", out)

    def test_exit_codes(self):
        self.write("antigravity", cache([win("gemini-pro", 95), win("claude-models", 99)]))
        self.write("claudeAgent", cache([win("five_hour", 93), win("seven_day", 50)]))
        self.assertEqual(self.main("route")[0], 1)
        self.write("claudeAgent", CLAUDE_OK)
        self.assertEqual(self.main()[0], 0)
        os.remove(Path(self.tmp.name, "antigravity.json"))
        os.remove(Path(self.tmp.name, "claudeAgent.json"))
        self.assertEqual(self.main()[0], 2)

    def test_exhausted_and_clear_persist_and_lapse(self):
        self.write("antigravity", cache([]))
        self.write("claudeAgent", CLAUDE_OK)
        self.main("exhausted", "antigravity", "--match", "hydrogen", "--hours", "1")
        self.main("exhausted", "claude", "--hours", "0")  # lapses at once: --hours 0 is not the default 5
        marks = L.load_state()["exhausted"]
        self.assertEqual([m["provider"] for m in L.live_marks(marks)], ["antigravity"])
        self.assertIn("passed over", self.main("route", "fast")[1])
        _, summary = self.main()
        self.assertNotIn("mark         claude", summary)
        self.main("clear", "antigravity")
        self.assertEqual(L.load_state()["exhausted"], [])
        with self.assertRaises(SystemExit), contextlib.redirect_stderr(io.StringIO()):
            self.main("clear", "bogus")

    def test_every_role_has_a_tier(self):
        self.assertTrue(set(self.cfg["roles"].values()) <= set(self.cfg["tiers"]))


if __name__ == "__main__":
    unittest.main()
