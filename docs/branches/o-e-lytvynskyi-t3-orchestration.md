# t3-orchestration on dev/o-e-lytvynskyi/t3-orchestration

**Developer:** o-e-lytvynskyi (T3 Code, Claude Opus) · **Branch:** dev/o-e-lytvynskyi/t3-orchestration · **Work:** t3-orchestration · **Base:** main @ 37d710fe · **Claimed:** 2026-12-06 · **Status:** in progress

**Note:** the owner's word in the T3 session 2026-12-06: move the sessions to T3 Code, spend Antigravity's quota first and the Claude subscription after, same tiers (Opus architect; Sonnet/Hydrogen workers; the smallest models for fast, simple work); a demo to refine while working. Tooling and docs only; claim and delivery in one pull request on the owner's word.

## Now

- **Work:** the T3 Code orchestration, demo.
- **In progress:** trials on real work (M13 continues in T3).
- **Last finished task:** the skill, the limits/route script, the docs (2026-12-06).
- **Next task:** install Antigravity's ACP runtime in T3, read its model ids, run the first trials, tune `tools/t3_routing.json`.
- **Merged from main last:** 37d710fe (2026-12-06).

## Depends on unfinished work

- None.

## Log

### 2026-12-06 — the T3 orchestration (demo)

- **t3-orchestration** — `.claude/skills/t3-orchestrate/SKILL.md` (the architect's route per tier,
  delegation to Antigravity through T3 child threads and to Claude through the existing roster, the
  quota-error fallback); `tools/t3_limits.py` + `tools/t3_routing.json` (Claude's `/usage`,
  Antigravity's quota from `$STRATEGOS_AG_QUOTA_CMD` or the local IDE, exhausted marks, the route);
  8 tests in `tools/test_t3_limits.py`. Docs: docs/agents.md "T3 Code", AGENTS.md, CLAUDE.md,
  strategos-dev §10.

## For the owner

- T3 reports Antigravity as not installed ("Antigravity ACP runtime is not installed"): install it in
  T3's provider settings; until then the route runs with `--no-antigravity` (full Claude).
- The quota script from the other server is not in this repository: point `STRATEGOS_AG_QUOTA_CMD`
  at it (adapter JSON in the skill §5), or bring it here to replace the IDE probe.
- Proposed allowlist line for `.claude/settings.json` (not edited — AGENTS.md "Permissions"):
  `"Bash(python3 tools/t3_limits.py *)"`.

## Decisions taken

- 2026-12-06 · The architect's provider is chosen at thread start and never switched mid-thread — a
  switch loses the thread's context — undo: drop the rule in the skill §1.3.
- 2026-12-06 · Unknown Antigravity quota means "try Antigravity, learn from the first quota error"
  rather than "use Claude" — the owner wants Antigravity spent first — undo: in `route_tier`, fall
  through to Claude when the reading is unknown.
- 2026-12-06 · State outside the repository (`~/.local/state/strategos/`) so all worktrees and
  threads share the exhausted marks — undo: `STRATEGOS_T3_STATE`.

## Pitfalls
