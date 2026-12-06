#!/usr/bin/env python3
"""Plan limits and the provider route for T3 Code sessions (demo, 2026-12-06).

The architect asks this script where each tier's worker should run. The rule
(docs/agents.md "T3 Code"): spend Antigravity's quota first; fall back to the Claude
subscription when the Antigravity window a model draws on is spent.

    python3 tools/t3_limits.py                 # the windows, any marks, the route per tier
    python3 tools/t3_limits.py --json          # the same, machine-readable
    python3 tools/t3_limits.py route [tier]    # one line per tier
    python3 tools/t3_limits.py --no-antigravity route   # as if Antigravity were absent
    python3 tools/t3_limits.py exhausted antigravity [--match hydrogen] [--hours 5 | --until ISO]
    python3 tools/t3_limits.py clear [provider]

Exit status of the default and `route` commands: 0 every tier has a provider, 1 some
tier must WAIT, 2 no reading at all.

Readings come from T3 Code's provider caches, `<cache>/<provider>.json` → `usageLimits`
{checkedAt, windows: [{id, label, usedPercent, resetsAt}], unavailable?}; the cache
directory is $T3_CACHE_DIR, else ~/.t3/caches. T3 refreshes them while it runs. When
Claude's cache is missing or older than `cache_max_age_minutes`, Claude is read with
`claude -p /usage --no-session-persistence` instead (no model call, ~4 s). Antigravity
windows T3 cannot read are "unknown": the route still tries Antigravity, and a quota error
from a child is recorded with `exhausted` until its reset.

Marks live outside the repository, shared by all worktrees and threads:
$STRATEGOS_T3_STATE, else $XDG_STATE_HOME/strategos, else ~/.local/state/strategos.
Standard library only.
"""

from __future__ import annotations

import argparse
import datetime as dt
import json
import os
import re
import shutil
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent
CONFIG = ROOT / "t3_routing.json"

USAGE_LINE = re.compile(
    r"^(?P<label>[^:\n]+?):\s*(?P<pct>\d+(?:\.\d+)?)%\s*used(?:\s*[·\-]\s*resets\s+(?P<reset>.+?))?\s*$"
)


# ---------------------------------------------------------------- time, state, config


def now() -> dt.datetime:
    return dt.datetime.now(dt.timezone.utc)


def parse_time(text: object) -> dt.datetime | None:
    if not isinstance(text, str) or not text:
        return None
    try:
        t = dt.datetime.fromisoformat(text.replace("Z", "+00:00"))
    except ValueError:
        return None
    return t if t.tzinfo else t.replace(tzinfo=dt.timezone.utc)


def iso(t: dt.datetime) -> str:
    return t.isoformat(timespec="seconds")


def state_path() -> Path:
    env = os.environ.get("STRATEGOS_T3_STATE")
    if env:
        return Path(env) / "t3-limits.json"
    xdg = os.environ.get("XDG_STATE_HOME")
    return (Path(xdg) if xdg else Path.home() / ".local" / "state") / "strategos" / "t3-limits.json"


def load_state() -> dict:
    """The saved marks; a missing or malformed file reads as no marks."""
    try:
        state = json.loads(state_path().read_text())
    except (OSError, ValueError):
        return {}
    if not isinstance(state, dict):
        return {}
    marks = state.get("exhausted")
    state["exhausted"] = [m for m in marks if isinstance(m, dict) and isinstance(m.get("provider"), str)] \
        if isinstance(marks, list) else []
    return state


def live_marks(marks: list[dict]) -> list[dict]:
    """Marks whose reset is still ahead; a mark without a readable time has lapsed."""
    t = now()
    return [m for m in marks if (parse_time(m.get("until")) or t) > t]


def save_state(state: dict) -> None:
    p = state_path()
    p.parent.mkdir(parents=True, exist_ok=True)
    p.write_text(json.dumps(state, indent=2, sort_keys=True) + "\n")


def load_config() -> dict:
    return json.loads(CONFIG.read_text())


def cache_dir() -> Path:
    env = os.environ.get("T3_CACHE_DIR")
    return Path(env) if env else Path.home() / ".t3" / "caches"


# ---------------------------------------------------------------- readings


def reading_from_t3_cache(payload: object) -> dict:
    """A T3 provider cache → {status, checked_at, windows, message?}. Malformed parts read as unknown:
    a window without a string id or a numeric usedPercent is dropped, never guessed as 0 %."""
    usage = payload.get("usageLimits") if isinstance(payload, dict) else None
    usage = usage if isinstance(usage, dict) else {}
    raw = usage.get("windows")
    windows = [
        {"id": w["id"], "label": w["label"] if isinstance(w.get("label"), str) else w["id"],
         "used": float(w["usedPercent"]) / 100.0,
         "resets": w["resetsAt"] if isinstance(w.get("resetsAt"), str) else None}
        for w in (raw if isinstance(raw, list) else [])
        if isinstance(w, dict) and isinstance(w.get("id"), str)
        and isinstance(w.get("usedPercent"), (int, float)) and not isinstance(w.get("usedPercent"), bool)
    ]
    checked = usage.get("checkedAt")
    out = {"checked_at": checked if isinstance(checked, str) else None, "windows": windows, "source": "t3-cache"}
    if windows:
        return {"status": "ok", **out}
    unavailable = usage.get("unavailable")
    message = unavailable.get("message") if isinstance(unavailable, dict) else None
    return {"status": "unknown", "error": message if isinstance(message, str) else "no usage windows in the T3 cache", **out}


def read_t3_cache(provider_file: str) -> dict:
    path = cache_dir() / f"{provider_file}.json"
    try:
        payload = json.loads(path.read_text())
    except OSError:
        return {"status": "missing", "error": f"no T3 cache {path.name}"}
    except ValueError as e:
        return {"status": "missing", "error": f"unreadable T3 cache {path.name}: {e}"}
    if not isinstance(payload, dict):
        return {"status": "missing", "error": f"unreadable T3 cache {path.name}: not an object"}
    if payload.get("installed") is False or payload.get("enabled") is False:
        return {"status": "missing", "error": f"{provider_file} is not enabled/installed in T3"}
    return reading_from_t3_cache(payload)


def parse_claude_usage(text: str) -> list[dict]:
    """`claude -p /usage` text → windows with the ids T3 uses (five_hour, seven_day, seven_day_<m>)."""
    windows = []
    for raw in text.splitlines():
        m = USAGE_LINE.match(raw.strip())
        if not m:
            continue
        label = m["label"].strip()
        low = label.lower()
        if "session" in low:
            wid = "five_hour"
        elif "week" in low and "all models" in low:
            wid = "seven_day"
        elif "week" in low:
            inner = re.search(r"\(([^)]+)\)", low)
            wid = "seven_day_" + (inner.group(1) if inner else "other").replace(" ", "_")
        else:
            continue
        windows.append({"id": wid, "label": label, "used": float(m["pct"]) / 100.0,
                        "resets": (m["reset"] or "").strip() or None})
    return windows


def read_claude_cli() -> dict:
    exe = shutil.which("claude") or next(
        (str(p) for p in (Path.home() / ".local/bin/claude", Path("/opt/homebrew/bin/claude")) if p.exists()), None
    )
    if not exe:
        return {"status": "missing", "error": "claude CLI not found"}
    d = state_path().parent
    d.mkdir(parents=True, exist_ok=True)
    try:
        proc = subprocess.run([exe, "-p", "/usage", "--no-session-persistence"], cwd=d,  # keep the
                              capture_output=True, text=True, timeout=60)  # project entry out of the repo
    except (OSError, subprocess.TimeoutExpired) as e:
        return {"status": "missing", "error": f"claude /usage failed: {e}"}
    windows = parse_claude_usage(proc.stdout + "\n" + proc.stderr)
    if not windows:
        return {"status": "missing", "error": "no limits in claude /usage output"}
    return {"status": "ok", "source": "claude-cli", "checked_at": iso(now()), "windows": windows}


def read_provider(name: str, cfg: dict, refresh: bool) -> dict:
    pcfg = cfg["providers"][name]
    r = read_t3_cache(pcfg["t3_cache"])
    max_age = cfg.get("cache_max_age_minutes", 30)
    at = parse_time(r.get("checked_at"))
    stale = at is None or (now() - at).total_seconds() > max_age * 60
    if pcfg.get("cli_fallback") and (refresh or r["status"] != "ok" or stale):
        cli = read_claude_cli()
        if cli["status"] == "ok":
            return cli
    if r["status"] == "ok" and stale:
        r["note"] = f"T3 cache is {int((now() - at).total_seconds() // 60)} min old" if at else "T3 cache has no time"
    return r


# ---------------------------------------------------------------- route


def _window_matches(wid: str, patterns: list[str]) -> bool:
    return any(wid.startswith(p[:-1]) if p.endswith("*") else wid == p for p in patterns)


def _mark_applies(mark: dict, cand: dict) -> bool:
    if mark["provider"] != cand["provider"]:
        return False
    pat = (mark.get("match") or "*").lower()
    return pat == "*" or pat in cand["model"].lower()


def check_candidate(cand: dict, reading: dict, cfg: dict, marks: list[dict]) -> tuple[str, str]:
    """→ ("ok" | "try" | "skip", why)."""
    if reading.get("status") == "missing":
        return "skip", f"{cand['provider']}: {reading.get('error')}"
    for m in live_marks(marks):
        if _mark_applies(m, cand):
            return "skip", f"{cand['provider']} {cand['model']} marked exhausted until {m.get('until')}"
    if reading.get("status") != "ok":
        return "try", f"quota unknown ({reading.get('error')}): try; on a quota error run `exhausted`"
    limit = cfg["providers"][cand["provider"]]["max_used"]
    windows = [w for w in reading["windows"] if _window_matches(w["id"], cand.get("windows", []))]
    for w in windows:
        cap = limit.get(w["id"], limit.get("*", 1.0)) if isinstance(limit, dict) else limit
        if w["used"] >= cap:
            return "skip", f"{cand['provider']} {w['label']} at {w['used']:.0%} (max {cap:.0%}), resets {w['resets']}"
    if cand.get("windows") and not windows:
        if cand["provider"] == "antigravity":  # a window T3 does not list is not known to be spent
            return "try", f"no {cand['windows']} window in the reading: try; on a quota error run `exhausted`"
    return "ok", ", ".join(f"{w['label']} {w['used']:.0%}" for w in windows)


def family(model: str) -> str:
    """The model family, for a reviewer of another family than the implementer: gemini-4-hydrogen → gemini."""
    return model.lower().split("-")[0]


def route_tier(tier: str, cfg: dict, readings: dict, marks: list[dict], after: str | None = None) -> dict:
    """The first candidate with room. With `after` (the implementer's model), candidates of another
    family go first, in their order; the same family is the fallback, said in `why`."""
    cands = [c for c in cfg["tiers"][tier]["candidates"] if cfg["providers"].get(c["provider"], {}).get("enabled", True)]
    if after:
        cands = [c for c in cands if family(c["model"]) != family(after)] + [c for c in cands if family(c["model"]) == family(after)]
    reasons = []
    for cand in cands:
        verdict, why = check_candidate(cand, readings.get(cand["provider"], {"status": "missing", "error": "not read"}), cfg, marks)
        if verdict in ("ok", "try"):
            if after and family(cand["model"]) == family(after):
                why = f"same family as {after}: no other family has room" + (f"; {why}" if why else "")
                verdict = "try" if verdict == "try" else "same-family"
            return {"tier": tier, **cand, "verdict": verdict, "why": why, "passed_over": reasons}
        reasons.append(why)
    return {"tier": tier, "provider": "wait", "verdict": "wait", "passed_over": reasons}


def build_report(refresh: bool = False, no_antigravity: bool = False, after: str | None = None) -> dict:
    cfg = load_config()
    if no_antigravity or os.environ.get("STRATEGOS_AG") == "off":
        cfg["providers"]["antigravity"]["enabled"] = False
    readings = {name: read_provider(name, cfg, refresh) for name, p in cfg["providers"].items() if p.get("enabled", True)}
    marks = live_marks(load_state().get("exhausted", []))
    routes = [route_tier(t, cfg, readings, marks, after if t == "reviewer" else None) for t in cfg["tiers"]]
    return {"read_at": iso(now()), "readings": readings, "marks": marks, "route": routes, "roles": cfg["roles"]}


# ---------------------------------------------------------------- output


def fmt_route(r: dict) -> str:
    if r["provider"] == "wait":
        return f"{r['tier']:<10} WAIT — " + "; ".join(r["passed_over"])
    opts = " ".join(f"{k}={v}" for k, v in (r.get("options") or {}).items())
    agent = f" agent={r['agent']}" if r.get("agent") else ""
    line = f"{r['tier']:<10} {r['provider']:<12} {r['model']} {opts}{agent}"
    if r["verdict"] in ("try", "same-family"):
        line += f"  (? {r['why']})"
    if r["passed_over"]:
        line += "  — passed over: " + "; ".join(r["passed_over"])
    return line


def print_summary(rep: dict) -> None:
    for name, r in rep["readings"].items():
        if r.get("status") == "ok":
            ws = "; ".join(f"{w['label']} {w['used']:.0%} (resets {w['resets']})" for w in r["windows"])
            extra = f" — {r['note']}" if r.get("note") else ""
            print(f"{name:<12} {ws}  [{r['source']}, {r.get('checked_at')}]{extra}")
        else:
            print(f"{name:<12} {r.get('status')} — {r.get('error')}")
    for m in rep["marks"]:
        print(f"mark         {m['provider']} {m.get('match') or '*'} exhausted until {m.get('until')}")
    print("route:")
    for r in rep["route"]:
        print("  " + fmt_route(r))


def exit_code(rep: dict) -> int:
    if not any(r.get("status") in ("ok", "unknown") for r in rep["readings"].values()):
        return 2
    return 1 if any(r["provider"] == "wait" for r in rep["route"]) else 0


def main(argv: list[str]) -> int:
    cfg = load_config()
    common = argparse.ArgumentParser(add_help=False)  # accepted before or after the subcommand
    common.add_argument("--json", action="store_true", default=argparse.SUPPRESS)
    common.add_argument("--refresh", action="store_true", default=argparse.SUPPRESS,
                        help="read Claude with the CLI even if T3's cache is fresh")
    common.add_argument("--no-antigravity", action="store_true", default=argparse.SUPPRESS,
                        help="route as if Antigravity were absent (also STRATEGOS_AG=off)")
    ap = argparse.ArgumentParser(description="Plan limits and the provider route for T3 Code sessions.", parents=[common])
    sub = ap.add_subparsers(dest="cmd")
    r = sub.add_parser("route", parents=[common], help="the route of every tier, or of one tier or role")
    r.add_argument("tier", nargs="?", choices=sorted(set(cfg["tiers"]) | set(cfg["roles"])),
                   help="a tier, or a role (routed on its tier; a Claude route names the role as its agent)")
    r.add_argument("--after", metavar="MODEL", help="the implementer's model: the reviewer is routed to another family first")
    e = sub.add_parser("exhausted", parents=[common], help="record a quota error until its reset")
    e.add_argument("provider", choices=["antigravity", "claude"])
    e.add_argument("--match", help="model substring, e.g. hydrogen, sonnet (default: the whole provider)")
    g = e.add_mutually_exclusive_group()
    g.add_argument("--until", help="ISO time of the reset")
    g.add_argument("--hours", type=float, help="hours from now (default 5)")
    c = sub.add_parser("clear", parents=[common], help="drop the marks of one provider, or all")
    c.add_argument("provider", nargs="?", choices=sorted(cfg["providers"]))
    args = ap.parse_args(argv)
    as_json, refresh, no_ag = (getattr(args, k, False) for k in ("json", "refresh", "no_antigravity"))

    if args.cmd == "exhausted":
        until = parse_time(args.until) if args.until else now() + dt.timedelta(hours=5 if args.hours is None else args.hours)
        if until is None:
            ap.error(f"bad --until: {args.until}")
        state = load_state()
        live = live_marks(state.get("exhausted", []))
        live.append({"provider": args.provider, "match": args.match, "until": iso(until), "at": iso(now())})
        state["exhausted"] = live
        save_state(state)
        print(f"{args.provider} {args.match or '*'} exhausted until {iso(until)}")
        return 0
    if args.cmd == "clear":
        state = load_state()
        state["exhausted"] = [m for m in state.get("exhausted", []) if args.provider and m["provider"] != args.provider]
        state["exhausted"] = live_marks(state["exhausted"])
        save_state(state)
        print("cleared")
        return 0

    rep = build_report(refresh=refresh, no_antigravity=no_ag, after=getattr(args, "after", None))
    if args.cmd == "route":
        role = args.tier if args.tier in cfg["roles"] else None
        tier = cfg["roles"][role] if role else args.tier
        rows = [dict(x, agent=role) if role and x["provider"] == "claude" else x
                for x in rep["route"] if not tier or x["tier"] == tier]
        print(json.dumps(rows, indent=2) if as_json else "\n".join(fmt_route(x) for x in rows))
    elif as_json:
        print(json.dumps(rep, indent=2))
    else:
        print_summary(rep)
    return exit_code(rep)


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
