# t3-orchestration on dev/o-e-lytvynskyi/t3-orchestration

**Developer:** o-e-lytvynskyi (T3 Code, Claude Opus) · **Branch:** dev/o-e-lytvynskyi/t3-orchestration · **Work:** t3-orchestration · **Base:** main @ 37d710fe · **Claimed:** 2026-12-06 · **Status:** in progress

**Note:** the owner's word in the T3 session 2026-12-06: move the sessions to T3 Code, spend Antigravity's quota first and the Claude subscription after, same tiers (Opus architect; Sonnet/Hydrogen workers; the smallest models for fast, simple work); a demo to refine while working. Tooling and docs only; claim and delivery in one pull request on the owner's word.

## Now

- **Work:** the T3 Code orchestration, demo.
- **In progress:** trials on real work (M13 continues in T3).
- **Last finished task:** the skill, the limits/route script, the docs (2026-12-06).
- **Next task:** the first trials (M13 continues in its own T3 thread), then tune `tools/t3_routing.json`.
- **Merged from main last:** 37d710fe (2026-12-06).

## Depends on unfinished work

- None.

## Log

### 2026-12-06 — the T3 orchestration (demo)

- **t3-orchestration** — `.claude/skills/t3-orchestrate/SKILL.md` (the architect's route per tier,
  delegation to Antigravity through T3 child threads and to Claude through the existing roster, the
  quota-error fallback); `tools/t3_limits.py` + `tools/t3_routing.json` (the usage windows of T3
  Code's provider caches — the owner's earlier Gemini-quota script read the same file — Claude's
  `/usage` as a fallback, exhausted marks, the first candidate with room per tier); 9 tests in
  `tools/test_t3_limits.py`. Docs: docs/agents.md "T3 Code", AGENTS.md, CLAUDE.md,
  strategos-dev §10.

## For the owner

- T3 does not show Antigravity's limits for a personal Google sign-in ("Sign in with Google to see
  Antigravity limits."): until it does, the route tries Antigravity and learns from the first quota
  error (skill §3). Antigravity's window id for its Claude models is a guess (`claude*`).
- Proposed allowlist line for `.claude/settings.json` (not edited — AGENTS.md "Permissions"):
  `"Bash(python3 tools/t3_limits.py *)"`.

## Decisions taken

- 2026-12-06 · Tiers on Antigravity: worker `gemini-4-hydrogen` (medium) then `claude-sonnet-5-5`;
  reviewer `claude-sonnet-5-5` (high) then Hydrogen — another family than the implementer's; fast
  Hydrogen at low thinking; architect `claude-opus-5-5`; Gemini's limit 80 % as in the owner's earlier
  script — undo: `tools/t3_routing.json`.
- 2026-12-06 · The architect's provider is chosen at thread start and never switched mid-thread — a
  switch loses the thread's context — undo: drop the rule in the skill §1.3.
- 2026-12-06 · Unknown Antigravity quota means "try Antigravity, learn from the first quota error"
  rather than "use Claude" — the owner wants Antigravity spent first — undo: in `route_tier`, fall
  through to Claude when the reading is unknown.
- 2026-12-06 · State outside the repository (`~/.local/state/strategos/`) so all worktrees and
  threads share the exhausted marks — undo: `STRATEGOS_T3_STATE`.

## Pitfalls
