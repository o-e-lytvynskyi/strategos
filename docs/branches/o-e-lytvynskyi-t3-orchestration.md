# t3-orchestration on dev/o-e-lytvynskyi/t3-orchestration

**Developer:** o-e-lytvynskyi (T3 Code, Claude Opus) · **Branch:** dev/o-e-lytvynskyi/t3-orchestration · **Work:** t3-orchestration · **Base:** main @ 37d710fe · **Claimed:** 2026-12-06 · **Status:** merged 2026-12-06

**Note:** delivered by [PR #76](https://github.com/o-e-lytvynskyi/strategos/pull/76), merged into `main` by the owner 2026-12-06 («давай запушим»), claim and delivery in one pull request; reviewed by a `reviewer` on Antigravity Gemini 4 Hydrogen xhigh (the route's first trial). the owner's word in the T3 session 2026-12-06: move the sessions to T3 Code, spend Antigravity's quota first and the Claude subscription after, same tiers (Opus architect; Sonnet/Hydrogen workers; the smallest models for fast, simple work); a demo to refine while working. Tooling and docs only; claim and delivery in one pull request on the owner's word.

## Now

- **Work:** the T3 Code orchestration, demo.
- **In progress:** none — merged; trials go on in M13's branch file.
- **Last finished task:** the skill, the limits/route script, the docs (2026-12-06).
- **Next task:** the first trials (M13 continues in its own T3 thread), then tune `tools/t3_routing.json`.
- **Merged from main last:** 37d710fe (2026-12-06).

## Depends on unfinished work

- None.

## Log

### 2026-12-06 — the hand-in review's fixes (PR #76)

- The `reviewer` on Antigravity Gemini 4 Hydrogen xhigh: 4 major, 5 minor, every one confirmed and fixed.
- `tools/t3_limits.py`: malformed caches and state read as unknown or empty, never a crash (no window is guessed
  at 0 %); `--json`, `--refresh`, `--no-antigravity` accepted after the subcommand (the skill's own `route
  --no-antigravity` failed); lapsed marks and marks without a time no longer show or hold; `--hours 0` honoured;
  `clear` and `route` refuse unknown names; `route <role>` routes a role on its tier and, on Claude, names it as
  the agent (the fast tier no longer says `agent=runner` for every role). 19 tests (7 new).
- The skill: Hydrogen's examples at `high`; the child's preamble forbids every writing git command, `rm -r`,
  `find -delete/-exec`, edits under `.claude/` and starting agents; the git check covers every `delegate_task`
  child, Claude ones too, and a worktree child's worktree; strategos-dev §3 step 10. docs/agents.md, developer-setup
  and strategos-dev: the roster's status, the trial example with model and level, M11 T6 as the last fail.

### 2026-12-06 — the review pass: levels per model, a cross-family reviewer, the roster's status

- **Levels per model** — Hydrogen implements at `high` (its default; was `medium`) and reviews at
  `xhigh` (was `high`): Gemini's `thought_level` and Claude's `effort` are different scales.
- **A reviewer of another family** — `t3_limits.py route reviewer --after <model>` puts the other
  family's candidates first; the same family only as a fallback, flagged `same-family`. The skill
  §2 routes every review with it.
- **The Antigravity child's fence** — the preamble lists the forbidden commands, and the architect
  checks git's state after every Antigravity child (skill §2): `.claude/settings.json` does not
  reach it.
- **Role status** — `implementer`, `reviewer`, `runner` set `stable` from the branch files' trial
  lines (no contract change since 2026-10-25); `api-lookup` demo (1 of 3), `recorder` demo and
  never used — its trials in T3, retired if unused through M13. After `stable`, only fails are
  logged, except a new provider or model.
- 12 tests in `tools/test_t3_limits.py` (3 new); `python3 -m unittest tools/test_t3_limits.py` now
  runs from the root (it failed on the import).

### 2026-12-06 — the T3 orchestration (demo)

- **t3-orchestration** — `.claude/skills/t3-orchestrate/SKILL.md` (the architect's route per tier,
  delegation to Antigravity through T3 child threads and to Claude through the existing roster, the
  quota-error fallback); `tools/t3_limits.py` + `tools/t3_routing.json` (the usage windows of T3
  Code's provider caches — the owner's earlier Gemini-quota script read the same file — Claude's
  `/usage` as a fallback, exhausted marks, the first candidate with room per tier); 9 tests in
  `tools/test_t3_limits.py`. Docs: docs/agents.md "T3 Code", AGENTS.md, CLAUDE.md,
  strategos-dev §10.

## For the owner

- An Antigravity child runs with the thread's full access and without `.claude/settings.json`'s
  denials; the preamble and the architect's git check after it are the only fence (skill §2). A
  stricter T3 runtime mode pauses for a person's approval, which the no-questions sessions cannot
  give. If Antigravity offers its own command deny list, it should mirror the project's.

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
- 2026-12-06 · trial reviewer (antigravity gemini-4-hydrogen xhigh): pass — 4 major and 5 minor findings on PR #76,
  each reproduced and real (two crashes, a CLI flag the skill used that did not parse, a too-narrow child fence); it
  stayed read-only (git check after it clean) and kept the return format.
- 2026-12-06 · Hydrogen's levels: worker `high`, reviewer `xhigh`, fast `low` — not copied from
  Sonnet's `effort`, the scales differ; the implementer's past fails were reasoning fails (invented
  semantics, a wrong diagnosis), and the thinking is paid from Antigravity's quota — undo:
  `tools/t3_routing.json`.
- 2026-12-06 · The reviewer is routed `--after` the implementer's model, another family first —
  undo: drop `--after` from the skill §2.
- 2026-12-06 · `implementer`, `reviewer`, `runner` → `stable` by docs/agents.md's own criterion
  (three passes in a row on two tasks, no fail since the contract) — undo: the "Role status" rows
  and the role files' demo line.
- 2026-12-06 · State outside the repository (`~/.local/state/strategos/`) so all worktrees and
  threads share the exhausted marks — undo: `STRATEGOS_T3_STATE`.

## Pitfalls
