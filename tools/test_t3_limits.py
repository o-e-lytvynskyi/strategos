"""Tests for tools/t3_limits.py: the readings' parsers and the route."""

import datetime as dt
import os
import tempfile
import unittest

import t3_limits as L

USAGE = """\
You are currently using your subscription to power your Claude Code usage

Current session: 17% used · resets Dec 6 at 8pm (Europe/Kiev)
Current week (all models): 48% used · resets Dec 10 at 12pm (Europe/Kiev)
Current week (Fable): 0% used · resets Dec 10 at 12pm (Europe/Kiev)

Last 24h · 1068 requests · 6 sessions
  68%  Start fresh when you switch tasks · run /clear
"""

AG_STATUS = {
    "userStatus": {
        "cascadeModelConfigData": {
            "clientModelConfigs": [
                {"label": "Claude Sonnet (Thinking)", "quotaInfo": {"remainingFraction": 0.6, "resetTime": "2026-12-06T20:00:00Z"}},
                {"label": "Claude Opus (Thinking)", "quotaInfo": {"resetTime": "2026-12-06T21:00:00Z"}},
                {"label": "Gemini Flash", "quotaInfo": {"remainingFraction": 0.05, "resetTime": "2026-12-06T19:00:00Z"}},
                {"label": "No quota model"},
            ]
        }
    }
}

CLAUDE_OK = {"status": "ok", "session": {"used": 0.2, "resets": "8pm"}, "week": {"used": 0.5, "resets": "Dec 10"}}


class ParseTest(unittest.TestCase):
    def test_claude_usage(self):
        r = L.parse_claude_usage(USAGE)
        self.assertAlmostEqual(r["session"]["used"], 0.17)
        self.assertEqual(r["session"]["resets"], "Dec 6 at 8pm (Europe/Kiev)")
        self.assertAlmostEqual(r["week"]["used"], 0.48)
        self.assertEqual(r["models"], {"fable": {"used": 0.0, "resets": "Dec 10 at 12pm (Europe/Kiev)"}})

    def test_ag_status_exhausted_model_reads_zero(self):
        models = {m["name"]: m["remaining"] for m in L.parse_ag_user_status(AG_STATUS)["models"]}
        self.assertEqual(models, {"Claude Sonnet (Thinking)": 0.6, "Claude Opus (Thinking)": 0.0, "Gemini Flash": 0.05})


class RouteTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        os.environ["STRATEGOS_T3_STATE"] = self.tmp.name
        self.cfg = L.load_config()
        self.ag = {"status": "ok", **L.parse_ag_user_status(AG_STATUS)}

    def tearDown(self):
        del os.environ["STRATEGOS_T3_STATE"]
        self.tmp.cleanup()

    def test_antigravity_first_while_quota_lasts(self):
        r = L.route_tier("worker", self.cfg, CLAUDE_OK, self.ag, {})
        self.assertEqual((r["provider"], r["model"]), ("antigravity", "Claude Sonnet (Thinking)"))

    def test_claude_when_antigravity_out_or_low(self):
        self.assertEqual(L.route_tier("architect", self.cfg, CLAUDE_OK, self.ag, {})["model"], "claude-opus-5-5")
        fast = L.route_tier("fast", self.cfg, CLAUDE_OK, self.ag, {})
        self.assertEqual((fast["provider"], fast["agent"]), ("claude", "runner"))

    def test_unknown_quota_still_tries_antigravity(self):
        r = L.route_tier("worker", self.cfg, CLAUDE_OK, {"status": "unknown"}, {})
        self.assertEqual(r["provider"], "antigravity")
        self.assertIsNone(r["remaining"])

    def test_mark_holds_until_reset(self):
        later = (L.now() + dt.timedelta(hours=1)).isoformat()
        earlier = (L.now() - dt.timedelta(hours=1)).isoformat()
        state = {"exhausted": [{"provider": "antigravity", "match": "sonnet", "until": later}]}
        self.assertEqual(L.route_tier("worker", self.cfg, CLAUDE_OK, {"status": "unknown"}, state)["provider"], "claude")
        state = {"exhausted": [{"provider": "antigravity", "match": None, "until": earlier}]}
        self.assertEqual(L.route_tier("worker", self.cfg, CLAUDE_OK, {"status": "unknown"}, state)["provider"], "antigravity")

    def test_wait_when_claude_is_spent_too(self):
        spent = {"status": "ok", "session": {"used": 0.95, "resets": "8pm"}, "week": {"used": 0.5, "resets": "x"}}
        r = L.route_tier("architect", self.cfg, spent, self.ag, {})
        self.assertEqual(r["provider"], "wait")

    def test_every_role_has_a_tier(self):
        self.assertTrue(set(self.cfg["roles"].values()) <= set(self.cfg["tiers"]))


if __name__ == "__main__":
    unittest.main()
