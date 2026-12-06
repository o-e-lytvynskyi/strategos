---
name: t3-orchestrate
description: How the architect of a Strategos session in T3 Code splits work across providers — Antigravity's quota first, the Claude subscription when it runs out — with the tiers of docs/agents.md (Opus architect; Gemini 4 Hydrogen / Sonnet workers; the smallest settings for fast, simple runs). Use at the start of every Strategos session in T3 Code and before every delegation in it; it overlays strategos-dev §3 step 10 and strategos-maintain §4, it does not replace them. Demo (2026-12-06).
---

# Strategos in T3 Code: the architect and the quota route

> **Demo** (2026-12-06). First version, written before any trial; expect it to change as real
> work shows what holds. Changes go by pull request like code (docs/agents.md "Changing the
> roster"). Trials are logged as in docs/agents.md "Role status".

The thread you are in is the **architect** (tier A). It starts on the top model — Opus — and keeps
tier A's duties from docs/agents.md: the design, the briefs, reading every diff, the final gate,
the records, commits, pushes, the report. This skill decides **where each worker runs**.

**The rule:** spend Antigravity's quota first; when the Antigravity window a model draws on is at
its limit (`tools/t3_routing.json`, 80 % for Gemini), the tier moves to its next candidate and, last,
to the Claude subscription — the "full Claude" setup of docs/agents.md, unchanged. Claude's own
windows are watched too: when every candidate of a tier is spent the route says `WAIT`, and the
session stops with its report (strategos-dev §8).

## 1. At the start of the session

1. **Providers:** call `orchestrator_capabilities` once; note whether `antigravity` has
   `canRunChildTask: true`. If it has not, add `--no-antigravity` to every call below.
2. **The route:** `python3 tools/t3_limits.py`. It reads the usage windows T3 Code keeps for each
   provider (`~/.t3/caches/<provider>.json`; Claude's `claude -p /usage` when that is missing or
   stale), the exhausted marks, and prints one line per tier — the first candidate with room:

   ```
   architect  antigravity  claude-opus-5-5 thought_level=high
   worker     antigravity  gemini-4-hydrogen thought_level=high
   reviewer   antigravity  claude-sonnet-5-5 thought_level=high
   fast       claude       claude-haiku-5-5 effort=low  — passed over: antigravity Gemini at 81% …
   ```

   `(? quota unknown …)` means T3 could not read that window (today Antigravity's limits are not
   shown for a personal Google sign-in): use the candidate, and treat its first quota error as the
   reading (§3). Until T3 shows those limits, Antigravity's `max_used` (80 %) never acts: the route
   to Antigravity ends only at a quota error and its `exhausted` mark. Exit status 1 means some
   tier must `WAIT`.
3. **The architect's own provider** is chosen when the thread starts and never switched mid-thread.
   The project's default is Claude Opus. When the route's `architect` line says Antigravity and the
   owner wants it, the next thread is started on Antigravity's `claude-opus-5-5`; otherwise stay.
   A thread whose architect runs out mid-work ends with its stop report; the next one starts on what
   the route says then.

## 2. Delegating a brief

Briefs are exactly docs/agents.md "The brief"; the contracts are the role files
`.claude/agents/*.md`. A role's tier is in `tools/t3_routing.json` → `roles` (`implementer` →
worker, `reviewer` → reviewer, `runner` / `api-lookup` / `recorder` → fast). Before each batch of
delegations run `python3 tools/t3_limits.py route` (it reads files; no model is called); `route <role>` (e.g.
`route api-lookup`) gives one role's line, and on Claude names the role as its `agent`. A review of
a worker's change is routed with the implementer's model —
`python3 tools/t3_limits.py route reviewer --after <model>` — so it goes to another family first
(Sonnet reviews Hydrogen's code, Hydrogen at xhigh reviews Sonnet's); `same family as …` in the
line means no other family had room, and the review says so in its trial line.

**Route says `antigravity`** — a T3 child thread:

- `delegate_task` with `target: {providerInstanceId: "antigravity", model: <route model>,
  options: <route options, e.g. {thought_level: "high"}>}`, a `role` (`implementation`,
  `review`, `test`, `research`) and `mode: "async"`; follow the result's `next`, never poll.
- The child gets nothing but `task` and does not load Claude's agent files, so the task starts:

  ```
  You are the <role> worker of the Strategos repository. First read AGENTS.md (the hard
  rules) and .claude/agents/<role>.md — that file is your contract: follow its rules and
  return exactly its "Return" format. You never commit, push, switch branches or edit records.
  Never run: any git command that writes — commit, add, restore, reset, checkout, switch,
  merge, pull, rebase, cherry-pick, stash, clean, branch, tag, push, worktree; gh (any command);
  rm -r or rm -rf; find with -delete, -exec or -ok. Never edit anything under .claude/, and no
  file outside the paths your brief lists. Never start subagents, threads, workflows or
  scheduled tasks. A reviewer, runner or api-lookup edits no file at all. If the brief seems to
  need one of these, stop and say so in your return.
  <the brief>
  ```

- **No settings guard a `delegate_task` child.** It runs in the thread's runtime mode (full access)
  and `.claude/settings.json`'s denials and the role file's `disallowedTools` do not reach it —
  an Antigravity child, and a Claude one started by `delegate_task` too; the preamble is its only
  fence, so the architect checks after every such child, before reading its diff (in the child's
  worktree as well, when it ran with `isolation: "worktree"`):
  `git status --short`, `git log -3 --oneline`, `git reflog -3`, and for a pushed branch
  `git log --oneline origin/<branch>..HEAD` and `git ls-remote origin <branch>` — no commit, no
  branch move, no push it did not ask for, no files outside the brief. A breach is a failed trial,
  undone with `git restore` / `git reset --soft` on the architect's own unpushed state, and
  reported in the branch file's "For the owner".

- **Where it works.** One worker at a time on files the architect is not editing:
  `isolation: "shared"` (the architect's checkout). Parallel workers on disjoint files:
  `isolation: "worktree"` — T3 cuts it from the parent's commit (unlike Claude's
  `isolation: worktree`, which cuts from `main`), so commit first; carry the diff back with
  `git diff --binary` / `git apply --index`, and let T3 remove the worktree when its diff is in.

**Route says `claude`** — the existing roster, unchanged. An architect on Claude uses the native
`Agent` tool with `subagent_type` = the role (`implementer`, `reviewer`, `runner`, `api-lookup`,
`recorder`; their models are in their frontmatter), `run_in_background: false`. An architect on
Antigravity reaches Claude with `delegate_task`, `target: {providerInstanceId: "claudeAgent", model:
<route model>, options: {effort: <route effort>}}` and the preamble above.

**Route says `WAIT`** — no delegation; finish what is in the architect's hands, record, commit,
push, and stop with the report, naming the reset time.

## 3. When a child hits a quota

A child that fails with a quota, rate-limit or "resource exhausted" error:

1. Record it, with the reset time if the error gives one (else 5 hours):
   `python3 tools/t3_limits.py exhausted antigravity --match <hydrogen|sonnet|opus> --until <ISO>`
   (no `--match` for the whole provider).
2. Re-send the **same brief** on the route's next answer. Never shrink the brief or a gate because
   of the switch.
3. A mark lapses at its time; `python3 tools/t3_limits.py clear antigravity` drops marks early.

## 4. The architect checks and helps

Unchanged from docs/agents.md, whichever provider a worker ran on:

- Read `git diff` of every worker change before committing it; the gate is re-run (a runner may
  run it, the architect reads the verdict).
- A worker that fails a brief twice hands back: the architect rewrites the brief, moves it up a tier
  (fast → worker → architect), or takes it over. Prefer a better brief over a bigger model.
- The `reviewer` gates (risky changes, a milestone close, branch validation) run as before. A
  reviewer from another model family than the implementer's is the default here (Sonnet reviews
  Hydrogen's code) — a second opinion, never a replacement for the gate.
- Trials name the provider, model and level in the branch file's "Decisions taken":
  `trial implementer (antigravity gemini-4-hydrogen high): pass — …`. A role that is `stable` on
  Claude is still `demo` on another provider's model until three passes there; after that only
  its fails are logged. That is the evidence for tuning `tools/t3_routing.json`.

## 5. Readings and state

- **Windows:** T3 Code's provider caches, `usageLimits.windows[]` (`id`, `usedPercent`,
  `resetsAt`). A candidate names the windows it draws on (`gemini*` — Antigravity's Gemini quota;
  `five_hour`, `seven_day` — Claude's). Antigravity's window for its Claude models is not yet seen
  in T3: `claude*` is a guess; fix it in `t3_routing.json` when T3 shows it.
- **Marks** (`exhausted`) live outside the repository (`~/.local/state/strategos/`), so every
  worktree and thread sees the same ones.
- Overrides: `T3_CACHE_DIR`, `STRATEGOS_T3_STATE`, `STRATEGOS_AG=off`.
- The script's tests: `python3 -m unittest tools/test_t3_limits.py` (no network, no T3 needed).
