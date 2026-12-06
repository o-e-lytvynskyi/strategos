#!/usr/bin/env python3
"""Plan limits and the provider route for T3 Code sessions (demo, 2026-12-06).

The architect asks this script which provider each tier should run on. The rule
(docs/agents.md "T3 Code"): spend Antigravity's quota first, and fall back to the
Claude subscription when Antigravity is out (or near out) for that tier's model.

    python3 tools/t3_limits.py                 # summary: readings + the route per tier
    python3 tools/t3_limits.py --json          # the same, machine-readable
    python3 tools/t3_limits.py route [tier]    # one line per tier: tier provider model-hint
    python3 tools/t3_limits.py --no-antigravity route   # when T3 cannot run Antigravity
    python3 tools/t3_limits.py exhausted antigravity [--match sonnet] [--hours 5 | --until ISO]
    python3 tools/t3_limits.py clear [provider]

Readings:
- Claude: `claude -p /usage --no-session-persistence` (prints the plan limits without
  calling a model, ~4 s); cached for `cache_seconds` in the state directory.
- Antigravity, the first that answers:
  1. `$STRATEGOS_AG_QUOTA_CMD` — any command printing the adapter JSON
     {"models": [{"name": "...", "remaining": 0.0-1.0, "resets": "..."}]};
  2. the local Antigravity language server's GetUserStatus (the IDE must be running);
  3. otherwise "unknown": the route still tries Antigravity, and a quota error from a
     child is recorded with `exhausted`, which holds until the given reset.

State (cache, exhausted marks) lives outside the repository, shared by all worktrees:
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
import ssl
import subprocess
import sys
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parent
CONFIG = ROOT / "t3_routing.json"

USAGE_LINE = re.compile(
    r"^(?P<label>[^:\n]+?):\s*(?P<pct>\d+(?:\.\d+)?)%\s*used(?:\s*[·\-]\s*resets\s+(?P<reset>.+?))?\s*$"
)


# ---------------------------------------------------------------- state


def state_dir() -> Path:
    env = os.environ.get("STRATEGOS_T3_STATE")
    if env:
        return Path(env)
    xdg = os.environ.get("XDG_STATE_HOME")
    base = Path(xdg) if xdg else Path.home() / ".local" / "state"
    return base / "strategos"


def now() -> dt.datetime:
    return dt.datetime.now(dt.timezone.utc)


def parse_time(text: str | None) -> dt.datetime | None:
    if not text:
        return None
    try:
        t = dt.datetime.fromisoformat(text.replace("Z", "+00:00"))
    except ValueError:
        return None
    return t if t.tzinfo else t.replace(tzinfo=dt.timezone.utc)


def load_state() -> dict:
    path = state_dir() / "t3-limits.json"
    try:
        return json.loads(path.read_text())
    except (OSError, ValueError):
        return {}


def save_state(state: dict) -> None:
    d = state_dir()
    d.mkdir(parents=True, exist_ok=True)
    (d / "t3-limits.json").write_text(json.dumps(state, indent=2, sort_keys=True) + "\n")


def load_config() -> dict:
    return json.loads(CONFIG.read_text())


# ---------------------------------------------------------------- Claude


def parse_claude_usage(text: str) -> dict:
    """`/usage` text -> {"session": {...}, "week": {...}, "models": {label: {...}}}."""
    out: dict = {"models": {}}
    for raw in text.splitlines():
        m = USAGE_LINE.match(raw.strip())
        if not m:
            continue
        entry = {"used": float(m["pct"]) / 100.0, "resets": (m["reset"] or "").strip() or None}
        label = m["label"].strip().lower()
        if "session" in label:
            out["session"] = entry
        elif "week" in label and "all models" in label:
            out["week"] = entry
        elif "week" in label:
            inner = re.search(r"\(([^)]+)\)", label)
            out["models"][inner.group(1) if inner else label] = entry
    return out


def find_claude() -> str | None:
    found = shutil.which("claude")
    if found:
        return found
    for cand in (Path.home() / ".local/bin/claude", Path("/opt/homebrew/bin/claude")):
        if cand.exists():
            return str(cand)
    return None


def read_claude(cache_seconds: int, state: dict, refresh: bool) -> dict:
    cached = state.get("claude_cache")
    if cached and not refresh:
        at = parse_time(cached.get("read_at"))
        if at and (now() - at).total_seconds() < cache_seconds:
            return {**cached["reading"], "source": "cache", "read_at": cached["read_at"]}
    exe = find_claude()
    if not exe:
        return {"status": "unknown", "error": "claude CLI not found"}
    d = state_dir()
    d.mkdir(parents=True, exist_ok=True)
    try:
        proc = subprocess.run(
            [exe, "-p", "/usage", "--no-session-persistence"],
            cwd=d,  # Claude Code keeps a project entry per cwd; keep it out of the repo
            capture_output=True,
            text=True,
            timeout=60,
        )
    except (OSError, subprocess.TimeoutExpired) as e:
        return {"status": "unknown", "error": f"claude /usage failed: {e}"}
    reading = parse_claude_usage(proc.stdout + "\n" + proc.stderr)
    if "session" not in reading and "week" not in reading:
        return {"status": "unknown", "error": "no limits in /usage output", "raw": proc.stdout[-400:]}
    reading["status"] = "ok"
    stamp = now().isoformat(timespec="seconds")
    state["claude_cache"] = {"read_at": stamp, "reading": reading}
    return {**reading, "source": "cli", "read_at": stamp}


# ---------------------------------------------------------------- Antigravity


def parse_ag_user_status(payload: dict) -> dict:
    """GetUserStatus JSON -> adapter form {"models": [{name, remaining, resets}]}."""
    user = payload.get("userStatus", payload)
    configs = (user.get("cascadeModelConfigData") or {}).get("clientModelConfigs") or []
    models = []
    for c in configs:
        q = c.get("quotaInfo")
        if q is None:
            continue
        name = c.get("label") or (c.get("modelOrAlias") or {}).get("model") or "?"
        # An exhausted model reports a reset time and no remainingFraction.
        remaining = q.get("remainingFraction", 0.0 if q.get("resetTime") else None)
        models.append({"name": name, "remaining": remaining, "resets": q.get("resetTime")})
    return {"models": models}


def _ag_from_command(cmd: str) -> dict:
    proc = subprocess.run(cmd, shell=True, capture_output=True, text=True, timeout=60)
    if proc.returncode != 0:
        raise RuntimeError(f"STRATEGOS_AG_QUOTA_CMD exit {proc.returncode}: {proc.stderr.strip()[:200]}")
    data = json.loads(proc.stdout)
    if "models" not in data:
        data = parse_ag_user_status(data)
    return data


def _ag_language_servers() -> list[tuple[int, str]]:
    """(pid, csrf token) of running Antigravity language servers."""
    try:
        ps = subprocess.run(["ps", "-axo", "pid=,command="], capture_output=True, text=True, timeout=10)
    except (OSError, subprocess.TimeoutExpired):
        return []
    found = []
    for line in ps.stdout.splitlines():
        low = line.lower()
        if "language_server" not in low or "antigravity" not in low:
            continue
        tok = re.search(r"--csrf_token[ =](\S+)", line)
        pid = line.strip().split(None, 1)[0]
        if tok and pid.isdigit():
            found.append((int(pid), tok.group(1)))
    return found


def _listening_ports(pid: int) -> list[int]:
    try:
        out = subprocess.run(
            ["lsof", "-nP", "-a", "-iTCP", "-sTCP:LISTEN", "-p", str(pid)],
            capture_output=True, text=True, timeout=10,
        ).stdout
    except (OSError, subprocess.TimeoutExpired):
        return []
    return sorted({int(m) for m in re.findall(r":(\d+) \(LISTEN\)", out)})


def _ag_from_language_server() -> dict | None:
    path = "/exa.language_server_pb.LanguageServerService/GetUserStatus"
    body = json.dumps({"metadata": {"ideName": "antigravity", "extensionName": "antigravity", "locale": "en"}}).encode()
    insecure = ssl.create_default_context()
    insecure.check_hostname = False
    insecure.verify_mode = ssl.CERT_NONE  # a localhost self-signed certificate
    for pid, token in _ag_language_servers():
        for port in _listening_ports(pid):
            for scheme in ("https", "http"):
                req = urllib.request.Request(
                    f"{scheme}://127.0.0.1:{port}{path}",
                    data=body,
                    headers={
                        "Content-Type": "application/json",
                        "Connect-Protocol-Version": "1",
                        "X-Codeium-Csrf-Token": token,
                    },
                )
                try:
                    with urllib.request.urlopen(req, timeout=3, context=insecure if scheme == "https" else None) as r:
                        return parse_ag_user_status(json.loads(r.read()))
                except Exception:  # noqa: BLE001 — probing; any failure means "next port"
                    continue
    return None


def read_antigravity() -> dict:
    cmd = os.environ.get("STRATEGOS_AG_QUOTA_CMD")
    if cmd:
        try:
            return {"status": "ok", "source": "command", **_ag_from_command(cmd)}
        except Exception as e:  # noqa: BLE001
            return {"status": "unknown", "error": str(e)}
    data = _ag_from_language_server()
    if data and data["models"]:
        return {"status": "ok", "source": "language-server", **data}
    return {"status": "unknown", "error": "no quota source (set STRATEGOS_AG_QUOTA_CMD or run the Antigravity IDE)"}


# ---------------------------------------------------------------- route


def active_marks(state: dict, provider: str) -> list[dict]:
    t = now()
    return [m for m in state.get("exhausted", []) if m["provider"] == provider and (parse_time(m.get("until")) or t) > t]


def _matches(name: str, patterns: list[str]) -> bool:
    low = name.lower()
    return any(p.lower() in low for p in patterns)


def route_tier(tier: str, cfg: dict, claude: dict, ag: dict, state: dict) -> dict:
    spec = cfg["tiers"][tier]
    th = cfg["thresholds"]
    ag_spec = spec.get("antigravity")
    reasons = []
    if ag_spec and cfg.get("antigravity_enabled", True):
        patterns = ag_spec["match"]
        marks = [m for m in active_marks(state, "antigravity") if m.get("match") in (None, "*") or _matches(m["match"], patterns) or any(_matches(p, [m["match"]]) for p in patterns)]
        if marks:
            reasons.append(f"antigravity marked exhausted until {marks[0].get('until')}")
        elif ag.get("status") == "ok":
            cands = [m for m in ag["models"] if _matches(m["name"], patterns) and m.get("remaining") is not None]
            best = max(cands, key=lambda m: m["remaining"], default=None)
            if best and best["remaining"] >= th["antigravity_min_remaining"]:
                return {"tier": tier, "provider": "antigravity", "model": best["name"], "remaining": best["remaining"], "resets": best.get("resets")}
            reasons.append(
                f"antigravity {best['name']} at {best['remaining']:.0%}, resets {best.get('resets')}" if best
                else f"antigravity has no model matching {patterns}"
            )
        else:
            return {"tier": tier, "provider": "antigravity", "model": f"match {patterns}", "remaining": None,
                    "note": "quota unknown: try it; on a quota error run `exhausted` and fall back"}
    c = spec["claude"]
    sess, week = claude.get("session"), claude.get("week")
    if sess and sess["used"] >= th["claude_session_max_used"]:
        return {"tier": tier, "provider": "wait", "reasons": reasons + [f"claude session {sess['used']:.0%}, resets {sess['resets']}"]}
    if week and week["used"] >= th["claude_week_max_used"]:
        return {"tier": tier, "provider": "wait", "reasons": reasons + [f"claude week {week['used']:.0%}, resets {week['resets']}"]}
    return {"tier": tier, "provider": "claude", "model": c["model"], "effort": c.get("effort"), "agent": c.get("agent"), "reasons": reasons}


def build_report(refresh: bool = False, skip_claude: bool = False, no_antigravity: bool = False) -> dict:
    cfg = load_config()
    if no_antigravity or os.environ.get("STRATEGOS_AG") == "off":
        cfg["antigravity_enabled"] = False
    state = load_state()
    claude = {"status": "skipped"} if skip_claude else read_claude(cfg.get("cache_seconds", 300), state, refresh)
    ag = read_antigravity() if cfg.get("antigravity_enabled", True) else {"status": "disabled"}
    save_state(state)
    routes = [route_tier(t, cfg, claude, ag, state) for t in cfg["tiers"]]
    return {"read_at": now().isoformat(timespec="seconds"), "claude": claude, "antigravity": ag,
            "marks": state.get("exhausted", []), "route": routes, "roles": cfg["roles"]}


def _fmt_route(r: dict) -> str:
    if r["provider"] == "antigravity":
        rem = "?" if r.get("remaining") is None else f"{r['remaining']:.0%} left"
        return f"{r['tier']:<10} antigravity  {r['model']}  ({rem}){'  — ' + r['note'] if r.get('note') else ''}"
    if r["provider"] == "claude":
        why = f"  — {'; '.join(r['reasons'])}" if r.get("reasons") else ""
        return f"{r['tier']:<10} claude       {r['model']} effort={r.get('effort')}{why}"
    return f"{r['tier']:<10} WAIT         {'; '.join(r['reasons'])}"


def print_summary(rep: dict) -> None:
    c = rep["claude"]
    if c.get("status") == "ok":
        parts = [f"{k} {v['used']:.0%} (resets {v['resets']})" for k, v in (("session", c.get("session")), ("week", c.get("week"))) if v]
        print("Claude:      " + "; ".join(parts) + f"  [{c.get('source')}]")
    else:
        print(f"Claude:      {c.get('status')} — {c.get('error', '')}")
    a = rep["antigravity"]
    if a.get("status") == "ok":
        models = ", ".join(f"{m['name']} {('?' if m['remaining'] is None else format(m['remaining'], '.0%'))}" for m in a["models"])
        print(f"Antigravity: {models}  [{a.get('source')}]")
    else:
        print(f"Antigravity: {a.get('status')} — {a.get('error', '')}")
    for m in rep["marks"]:
        print(f"Mark:        {m['provider']} {m.get('match') or '*'} exhausted until {m.get('until')}")
    print("Route:")
    for r in rep["route"]:
        print("  " + _fmt_route(r))


def main(argv: list[str]) -> int:
    ap = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    ap.add_argument("--json", action="store_true")
    ap.add_argument("--refresh", action="store_true", help="ignore the Claude cache")
    ap.add_argument("--no-claude", action="store_true", help="skip the Claude CLI reading")
    ap.add_argument("--no-antigravity", action="store_true",
                    help="route as if Antigravity were absent (T3 cannot run it; also STRATEGOS_AG=off)")
    sub = ap.add_subparsers(dest="cmd")
    r = sub.add_parser("route")
    r.add_argument("tier", nargs="?")
    e = sub.add_parser("exhausted", help="record a quota error until its reset")
    e.add_argument("provider", choices=["antigravity", "claude"])
    e.add_argument("--match", help="model substring (default: the whole provider)")
    g = e.add_mutually_exclusive_group()
    g.add_argument("--until", help="ISO time of the reset")
    g.add_argument("--hours", type=float, help="hours from now (default 5)")
    c = sub.add_parser("clear")
    c.add_argument("provider", nargs="?")
    args = ap.parse_args(argv)

    if args.cmd == "exhausted":
        until = parse_time(args.until) if args.until else now() + dt.timedelta(hours=args.hours or 5)
        if until is None:
            ap.error(f"bad --until: {args.until}")
        state = load_state()
        state.setdefault("exhausted", []).append(
            {"provider": args.provider, "match": args.match, "until": until.isoformat(timespec="seconds"), "at": now().isoformat(timespec="seconds")}
        )
        save_state(state)
        print(f"{args.provider} {args.match or '*'} exhausted until {until.isoformat(timespec='seconds')}")
        return 0
    if args.cmd == "clear":
        state = load_state()
        state["exhausted"] = [m for m in state.get("exhausted", []) if args.provider and m["provider"] != args.provider]
        save_state(state)
        print("cleared")
        return 0

    rep = build_report(refresh=args.refresh, skip_claude=args.no_claude, no_antigravity=args.no_antigravity)
    if args.cmd == "route":
        rows = [x for x in rep["route"] if not args.tier or x["tier"] == args.tier]
        if args.json:
            print(json.dumps(rows, indent=2))
        else:
            for x in rows:
                print(_fmt_route(x))
        return 0
    if args.json:
        print(json.dumps(rep, indent=2))
    else:
        print_summary(rep)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
