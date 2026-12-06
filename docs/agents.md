# Delegation: the orchestrator and its workers

How a session splits its work between models so that tokens go where judgement is needed.
The rules are tool-neutral and bind every developer; each tool has its own roster files
(Claude Code: `.claude/agents/*.md`; Codex: see [developer-setup.md](developer-setup.md)).
Adopted 2026-10-25.

> **Status:** `implementer`, `reviewer` and `runner` are stable after M5–M11's trials;
> `api-lookup`, `recorder` and the T3 Code routing are demo. Roles, models, contracts and the split
> itself still change as real tasks show what works. Each role's status is in "Role status" below;
> changes go by pull request ("Changing the roster").

## Tiers

| Tier | Model class | Does | Never does |
|---|---|---|---|
| **A — orchestrator** | the strongest (Claude Opus; Codex's top model at high reasoning) | orients, picks the task, reads the spec and ADRs, makes design calls and spec deviations, writes briefs, reads every worker diff, runs the final gate, records decisions, commits, pushes, talks to the owner | read whole build logs, grep sources jars, type bookkeeping by hand when a brief would do |
| **B — worker** | mid-size (Claude Sonnet; Codex's standard coding model) | implements a brief test-first, reviews a diff | commit, push, edit records (branch file, STATE, ROADMAP, worklog), change the spec, spawn agents |
| **C — runner** | small (Claude Haiku; Codex's mini model) | runs commands and summarises them, looks up engine APIs, applies bookkeeping edits whose content the orchestrator gave | judge design, edit code, decide anything |

## The roster

| Role | Tier | Use it for | Returns |
|---|---|---|---|
| `implementer` | B | one task or a slice of one (≈ 50–800 lines), described by a brief | files changed, tests added, the `verifyFast` result, open questions |
| `reviewer` | B (high reasoning) | a diff against its spec, the ADRs and the hard rules: risky changes, a milestone close, another developer's branch | findings ranked by severity with `file:line`, or "no findings" |
| `runner` | C | any Gradle task, `roadmap.py`, a CI run's log, `jmhCompare` | ≤ 30 lines: verdict, failing tests and the first error of each, timings, numbers asked for |
| `api-lookup` | C | "does `X.y()` exist in 1.21.1, what is its signature, who calls it" — sources jar grep, `javap` | signatures with `file:line`, or "not found" plus the nearest names |
| `recorder` | C | the procedure's §5 records from facts the orchestrator lists: spec checkbox, card statuses, the branch file (STATE and the worklog only in a maintainer session), `roadmap.py check` | the files edited and the check's result |

A role that keeps being improvised inline is a candidate for a new one: the `new-agent` skill
(`.claude/skills/new-agent/SKILL.md`) is the procedure.

## When to delegate

- **Delegate** anything whose output is large and whose conclusion is small (runs, logs,
  lookups), and code a brief can describe completely.
- **Keep inline:** edits under ~40 lines in one or two files the orchestrator already has open;
  design and spec decisions; anything that needs the owner's words from this session; the final
  `verify` before a commit when its result decides the commit (a runner may run it, the
  orchestrator reads the verdict).
- **Parallel** workers only on disjoint files, each in its own worktree; at most one Gradle build
  per working copy, and nothing at all next to an L6 measurement or a client window.
- **Escalate, don't loop.** A worker that fails a brief twice hands back; the orchestrator takes
  the task over or rewrites the brief. A runner never "fixes" anything it ran.

## The brief (what the orchestrator sends a worker)

```
Task: M5 T4 · <title> — slice <n> of <m>
Read: docs/milestones/M5-combat.md §4.3 (lines 120–168); card CMB-05 acceptance; ADR-0008
Touch: core/src/main/java/dev/strategos/core/combat/Shot*.java; core/src/test/.../ShotTest.java
Do not touch: anything else; no new dependencies
Behaviour: <the acceptance criteria, numbered, as tests should state them>
APIs already verified: <names and signatures, so the worker does not re-check>
Done when: ./gradlew verifyFast green; ShotTest covers criteria 1–4
Return: the format in the role file
```

A brief cites line ranges, not whole documents, and lists what the orchestrator already knows
so the worker does not rediscover it.

**Where a worker works.** Claude Code's `isolation: worktree` cuts the worker's worktree from
`main`, not from the branch being developed (M6, 2026-11-14: two workers found none of the code
they were to test). For work on a `dev/*` branch, add a detached worktree at the branch head yourself
(`git worktree add --detach ../strategos-wt/<task> <commit>`), name it in the brief, carry the
worker's diff back with `git diff --binary` and `git apply --index`, and remove the worktree. A
worker under `isolation: worktree` that changed files leaves its worktree in `.claude/worktrees/`
and a `worktree-agent-*` branch: remove both once its diff is carried over (AGENTS.md "Worktrees"). Two workers can build side by
side in two worktrees, but `runServerSmoke` binds one fixed port: at the same moment one of them
fails "FAILED TO BIND TO PORT" ([minecraft-mod-build.md](kb/minecraft-mod-build.md)).

**How a worker waits.** A long run goes to the background and its end comes as the tool's
notification. A hand-made wait loop must never look for its target by a name its own command line
contains: `until ! pgrep -f "v3.sh"; do sleep 5; done` matches the loop's own shell, never ends, and
kept a worker "waiting on background work" after its report (M10 T25, three such loops). Wait on a
file the run writes last, or on the run's own PID.

## Quality gates that do not move

- The orchestrator reads `git diff` of every worker change before committing it.
- The `reviewer` runs before committing: an architecture change, a `@HotPath` kernel, a network
  payload, a change over ~500 lines, a milestone close; and in every branch validation
  (`strategos-maintain` §3), from a session that did not build the branch.
- Every gate of the Definition of Done runs as before; delegation changes who reads the log, not
  what must pass.
- The maintainer's review is delegated the same way — runners for gates, the diff map and the
  records, reviewers per area, the orchestrator for the verdict — with its own cost rules
  (`strategos-maintain` §4).

## Role status

| Role | Status | Trials passed | Since |
|---|---|---|---|
| `implementer` | stable | M11 T18.2, T19, T20 in a row (about 85 passes, 7 fails or partials through M5–M11, the last fail M11 T6, passed on its retry) | 2026-12-06 |
| `reviewer` | stable | 26 passes, no fail (M5–M11) | 2026-12-06 |
| `runner` | stable | 4 passes on M5 and lev1pes's M8, no fail | 2026-12-06 |
| `api-lookup` | demo | 1 of 3 (M9's nine questions) | 2026-10-25 |
| `recorder` | demo — never used | 0 of 3 | 2026-10-25 |

Counted 2026-12-06 from the branch files' trial lines; no contract changed since 2026-10-25.
`recorder` gets its trials in T3 Code, where the fast tier runs on Antigravity's quota: unused
through M13, it is retired.

**After `stable`, log only fails** (`trial <role>: fail — …`); a pass is logged again only for a
new provider or model (T3 Code below), until that pairing has three.

A trial is one real use on claimed work, logged in the branch file's "Decisions taken" as
`trial <role>: pass | fail — <why>`. It passes when the worker stayed in its brief's scope, its
return kept its format and limit, the orchestrator could act on the return without re-reading
what the worker read, and the result was right (the orchestrator re-ran or read it).

## T3 Code: two providers, one roster (demo)

Adopted 2026-12-06 (the owner), **demo**. A session run from T3 Code can delegate to more than one
provider. The tiers, the roster, the brief and the gates above do not change; only where a worker
runs does:

- **Antigravity's quota is spent first, then the Claude subscription.** `python3
  tools/t3_limits.py` reads both from T3 Code's provider caches (Claude's `/usage` as a fallback)
  and prints the route per tier; the candidates per tier and the limits (Gemini: 80 %) are in
  `tools/t3_routing.json`.
- **Tier A — the architect** is the thread itself, started on Opus. **Tier B** (`implementer`,
  `reviewer`) runs on Antigravity's Gemini 4 Hydrogen or Claude Sonnet, else Claude Sonnet on the
  subscription. **Tier C** (`runner`, `api-lookup`, `recorder`) on Hydrogen at low thinking, else
  Claude Haiku.
- **Levels are per model, not copied across.** Gemini's `thought_level` and Claude's `effort` are
  different scales: Hydrogen implements at `high` (its default) and reviews at `xhigh`, where
  Sonnet works at `medium` and `high`; the extra thinking is paid from Antigravity's quota.
- **A reviewer of another family** than the implementer's: `t3_limits.py route reviewer --after
  <model>`.
- **A `delegate_task` child has no settings guard** (`.claude/settings.json` does not reach it,
  whatever its provider): its task lists the forbidden commands, and the architect checks git's
  state after it (the skill §2).
- An Antigravity worker does not load `.claude/agents/`: its task opens by pointing it at AGENTS.md
  and its role file, which stays the single contract for both providers (as for Codex, R2 in
  [developer-setup.md](developer-setup.md)).
- A quota error is recorded (`tools/t3_limits.py exhausted …`) and the same brief re-sent on Claude;
  when both are spent the session stops with its report.
- Trials name the provider, model and level (`trial implementer (antigravity gemini-4-hydrogen
  high): pass — …`), so the routing
  can be tuned from evidence.

The procedure is the [`t3-orchestrate`](../.claude/skills/t3-orchestrate/SKILL.md) skill.

## Changing the roster

Any developer may add a role, change one, or take one out of demo — always by pull request on
their own branch (a claim such as `dev/<you>/agents-<role>`), reviewed and merged like code. The
procedure is the `new-agent` skill.

- **A new or changed role:** the role file in `.claude/agents/`, its row in "The roster" and in
  "Role status" (a changed contract resets its trials), its row in
  [developer-setup.md](developer-setup.md) R2; the trial that justified it, in the pull request.
- **Out of demo — decided by the developer's agent itself:** when a role has passed three trials
  in a row on at least two different tasks with no fail since its last contract change, the agent
  may set it to `stable` without asking: the "Role status" row, the demo line removed from the
  role file, the trials cited, a "Decisions taken" line. It lands through the pull request; the
  review checks the cited trials.
- **Back to demo or retired:** a failed trial on a `stable` role sets it back to `demo` with the
  fix; a role unused for a whole milestone, or always overridden by its brief, is removed.
- A Codex-only role follows the same path; Claude's roster gets the matching file so both tools
  keep parity.

