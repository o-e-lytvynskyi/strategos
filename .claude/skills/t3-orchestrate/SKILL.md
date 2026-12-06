---
name: t3-orchestrate
description: How the architect of a Strategos session in T3 Code splits work across providers — Antigravity's quota first, the Claude subscription when it runs out — with the same tiers as docs/agents.md (Opus architect; Sonnet/Hydrogen workers; Flash/Haiku for fast, simple runs). Use at the start of every Strategos session in T3 Code and before every delegation in it; it overlays strategos-dev §10 and strategos-maintain §4, it does not replace them. Demo (2026-12-06).
---

# Strategos in T3 Code: the architect and the quota route

> **Demo** (2026-12-06). First version, written before any trial; expect it to change as real
> work shows what holds. Changes go by pull request like code (docs/agents.md "Changing the
> roster"). Trials are logged as in docs/agents.md "Role status".

The thread you are in is the **architect** (tier A). It starts on the top model — Opus — and keeps
the tier A duties of docs/agents.md: the design, the briefs, reading every diff, the final gate,
the records, commits, pushes, the report. This skill only decides **where each worker runs**.

**The rule:** spend Antigravity's quota first; when a tier's Antigravity model is out (or below
the threshold in `tools/t3_routing.json`), that tier runs on the Claude subscription — the
"full Claude" setup of docs/agents.md, unchanged. Claude's own limits are watched too: when both
are spent the route says `WAIT`, and the session stops with its report (strategos-dev §8).

## 1. At the start of the session

1. **Providers T3 can run:** call `orchestrator_capabilities` once. Note whether the
   `antigravity` provider has `canRunChildTask: true` and which model ids it lists.
2. **The route:** `python3 tools/t3_limits.py` (add `--no-antigravity` if T3 cannot run
   Antigravity). It prints Claude's session and weekly use, Antigravity's per-model quota when a
   source answers, any exhausted marks, and one line per tier:

   ```
   architect  antigravity  Claude Opus (Thinking)  (64% left)
   worker     antigravity  Claude Sonnet (Thinking)  (64% left)
   reviewer   antigravity  …
   fast       claude       claude-haiku-5-5 effort=low  — antigravity Gemini Flash at 4%, resets …
   ```

   `match [...]` with `(?)` means Antigravity's quota could not be read: try Antigravity, and
   treat its first quota error as the reading (§3).
3. **The architect's own provider** is set when the thread starts and never switched mid-thread.
   The project's default is Claude Opus. If the route's `architect` line says Antigravity and the
   owner wants it, the next session's thread is started on Antigravity's Opus; otherwise stay.
   A thread whose architect runs out mid-work ends with its stop report (strategos-dev §8); the
   next one starts on what the route says.

## 2. Delegating a brief

Briefs are exactly docs/agents.md "The brief"; the contracts are the role files in
`.claude/agents/*.md`. The tier of a role is in `tools/t3_routing.json` → `roles`
(`implementer` → worker, `reviewer` → reviewer, `runner` / `api-lookup` / `recorder` → fast).
Before each batch of delegations: `python3 tools/t3_limits.py route` (Claude's reading is cached
for 5 minutes, so it is cheap).

**Route says `antigravity`** — a T3 child thread:

- `delegate_task` with `target: {providerInstanceId: "antigravity", model: <the id from
  orchestrator_capabilities whose label matches the route's model>}`, `role` (`implementation`,
  `review`, `test`, `research`), and `mode: "async"`; follow the result's `next`, never poll.
- The child gets nothing but `task`, and it does not load Claude's agent files, so the task
  begins with:

  ```
  You are the <role> worker of the Strategos repository. First read AGENTS.md (the hard
  rules) and .claude/agents/<role>.md — that file is your contract: follow its rules and
  return exactly its "Return" format. You never commit, push, switch branches or edit records.
  <the brief>
  ```

- **Where it works.** One worker at a time on files the architect is not editing:
  `isolation: "shared"` (the architect's checkout). Parallel workers on disjoint files:
  `isolation: "worktree"` — T3 cuts it from the parent's commit (unlike Claude's
  `isolation: worktree`, which cuts from `main`), so commit first; carry the diff back with
  `git diff --binary` / `git apply --index`, and remove the worktree when its diff is in.

**Route says `claude`** — the existing roster, unchanged: when the architect itself runs on Claude,
the native `Agent` tool with `subagent_type` = the role (`implementer`, `reviewer`, `runner`,
`api-lookup`, `recorder`; their models are in their frontmatter), `run_in_background: false`.
An architect on Antigravity reaches Claude with `delegate_task` and `target: {providerInstanceId:
"claudeAgent", model: <the route's model>, options: {effort: <the route's effort>}}`, with the same
preamble as above.

**Route says `WAIT`** — no delegation; finish what is already in the architect's hands, record,
commit, push, and stop with the report, naming the reset time.

## 3. When a child hits a quota

A child that fails with a quota, rate-limit or "resource exhausted" error:

1. Record it, with the reset time if the error gives one (else the default 5 hours):
   `python3 tools/t3_limits.py exhausted antigravity --match <sonnet|opus|flash|…> --until <ISO>`
   (no `--match` for the whole provider).
2. Re-send the **same brief** on the route's next answer (Claude). Never shrink the brief or a
   gate because of the switch.
3. When the reset has passed, the mark lapses on its own; `python3 tools/t3_limits.py clear
   antigravity` drops marks early.

## 4. The architect checks and helps

Unchanged from docs/agents.md, whichever provider a worker ran on:

- Read `git diff` of every worker change before committing it; re-run the gate (a runner may run
  it, the architect reads the verdict).
- A worker that fails a brief twice hands back: the architect rewrites the brief, moves it up a
  tier (fast → worker → architect), or takes it over. Prefer a better brief over a bigger model.
- The `reviewer` gates (risky changes, milestone close, branch validation) run as before. A
  reviewer from the other provider's model family is welcome as a second opinion, never as a
  replacement for the gate.
- Note in the branch file's "Decisions taken" which provider ran each trial:
  `trial implementer (antigravity Sonnet): pass — …`. That is the evidence for tuning
  `tools/t3_routing.json`.

## 5. Antigravity's quota source

`tools/t3_limits.py` reads, in order: the command in `$STRATEGOS_AG_QUOTA_CMD` (any script that
prints `{"models": [{"name", "remaining" 0..1, "resets"}]}` — the place to plug a quota script
kept outside the repository), then the local Antigravity IDE's language server (when the IDE is
running), else "unknown" (try, and learn from the first quota error). The state — Claude's cached
reading and the exhausted marks — lives outside the repository (`~/.local/state/strategos/`), so
every worktree and thread sees the same marks.
