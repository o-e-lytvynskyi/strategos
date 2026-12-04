# M11 on dev/o-e-lytvynskyi/m11

**Developer:** o-e-lytvynskyi (Claude Code, Opus) · **Branch:** dev/o-e-lytvynskyi/m11 · **Work:** M11 · **Base:** main @ 56840b46 · **Claimed:** 2026-12-04 · **Status:** in progress

**Note:** the owner's word in the developer session, 2026-12-04: «берем в работу м11, сделай мр». The claim covers the M11 spec and every M11 task (AI-10 to AI-15, PERF-11). The seven cards are `proposed`; the spec is written first, and the cards become `specified` once the owner approves them.

## Now

- **Milestone:** M11 Adaptive AI, 0 of 20 tasks; spec [M11-adaptive-ai.md](../milestones/M11-adaptive-ai.md).
- **In progress:** M11 T4 since 2026-12-04 (T2 and T3 wait for their quiet-machine runs).
- **Last finished task:** T1 (2026-12-04).
- **Next task:** the intermittent `constructiontests.field_is_built_and_equals_its_blueprint` (a bug, fixed next), then T2.
- **Merged from main last:** 171e6114 (2026-12-04).

## Depends on unfinished work

From the assessment before the claim (procedure §2a step 0). Every dependency of the M11 cards
(AI-07, AI-09, BLD-10, QA-07, QA-16, TERR-02) is `done` or `accepted` on `main`; M7–M10 are merged.

- None.

## Log

Newest first; one entry per session in the worklog's shape.

### 2026-12-04 — M11 T1

- **M11 T1 · Health: core splits** — moves only: `BuiltinTemplates` 1,298 → 322 (`BuiltinUnits`, `BuiltinBuildings`, `BuiltinTechs`; assembly order untouched, the template set's pinned SHA unchanged); `MatchSnapshot` 928 → 321 (`MatchSnapshot.Play` → top-level `PlaySnapshot`); `QueriesImpl` 855 → 758 (`VisibilityQueries`, `FactionLooks`); `MatchState` 877 → 796 (`MatchScratch`: the derived, measured, never-saved data — agents, leaders, deliveries, tiers, rungs, night flag, damage ranks, the economy/combat/system times — through `state.scratch()`). No hash, golden or pin touched. `verify verifySlow` 7 min 56 s: all green but `:mod:runGameTestServer` 1 of 354, `constructiontests.field_is_built_and_equals_its_blueprint` ("is air, not wheat[age=0]"); `runGameTestServer` alone then passed 354 of 354 in 40 s. The test touches nothing T1 moved; it is an intermittent failure, treated as a bug and fixed next (procedure §3.6).
- **Spec fix** — §0.3: the snapshot schema is 9 since M7/M8, not 3.
- **Fix · the intermittent field GameTest** — cause: a race in the test, not the game. The core's `COMPLETE` does not wait for the `BlockWriter`, whose queue (64 writes a tick) is shared by every match in the batch; the field's wheat, its last layer, could still be queued at the +20-tick check (reproduced about one full run in three with the writer's writes logged after the failure line; deterministic with the budget forced to 1). `builtEqualsBlueprint` and the three other COMPLETE-then-check sites (two houses, the tower) now wait for `writesLanded`. 15 isolated runs and a full `runGameTestServer` green; `verify` 3 min 3 s. Pitfall in docs/kb/minecraft-mod-gametest.md.
- **M11 T2 · client splits** (code committed, not yet ticked) — `RtsHud` 885 → 706 (`HudSelectionPanel`, `HudCommandCard`), `RtsMode` 850 → 738 (`RtsPicks`, `RtsOutlines`), `CommandCard` 827 → 686 (`CardGate`, `CardBreakdown`); `walk_600` is paced (it never called `TickPacer.pace`, so 600 samples took about 0.4 s; paced they span 30 s, every bound unchanged). `verify` 1 min 41 s. Waits for `walk_600` alone and `runClientSmokeJar` on a quiet machine.
- **M11 T3 · AI timers** (code committed, not yet ticked) — `AiTimers` (core.diag, the Clock port, never saved or hashed), `ModuleObserver` around each module, `:core:aiCostReport`; `AiTimersTest`, and a ticking clock changes no state hash. Smoke reading (2 seeds, no warm-up, not meaningful yet): the worst thinks are about 3 ms, nearly all `BuildManager`'s placements. The full 20-match report waits for a quiet machine.
- **Next:** T4 (running), then the quiet-machine batch: `:core:aiCostReport`, `walk_600`, `runClientSmokeJar`.

### 2026-12-04 — M11 spec

- **M11 · spec** — `docs/milestones/M11-adaptive-ai.md`: 20 tasks (T1–T3 scope-neutral: core and client splits, the AI's cost per module; T4–T7 AI-10, T8–T9 AI-11, T10–T13 AI-12/AI-13 and the depth block, T14–T17 AI-14/AI-15, T18 PERF-11, T19 consent, T20 close). Design: a blackboard with facts instead of static calls between managers, `AiState` beside `AiMemory`, a central `Treasury` with one priority queue and reservations, jobs and think slices for PERF-11, base managers, attack plans, defence armies, openings and personalities as data, a five-level ladder with `AiDisclosure`. Found: PERF-09's archived AI phase (p95 1.41 ms, max 16.2 ms) is already above PERF-11's bound (§1.6 row 5); a think could reuse a command id above 128 commands (row 1). The claim PR #70 merged; `main` merged in at 171e6114; verifyFast green.
- **M11 · cards approved** — the owner approved AI-10 to AI-15 and PERF-11 as specified (chat, the recommended option); all seven `specified`.
- **Next:** T1.

### 2026-12-04 — M11 claim

- **M11 · claim** — the owner's word above; the cards' dependencies are all on `main`, nothing waits for an unfinished milestone.
- **Next:** the M11 spec once the claim merges.

## For the owner

1. ~~Merge the claim pull request~~ — merged as #70, 2026-12-04.
2. ~~Approve M11's seven cards~~ — approved by the owner in the developer session, 2026-12-04 (the recommended option); `specified`.
3. **Known follow-up for after M12:** split `MatchRegistry` (829 lines) and `NetGateway` (885); M11 leaves them alone so as not to collide with M12's lobby and setup work (spec §1.5).

## Decisions taken

- 2026-12-04 · `hard` becomes an honest level and `very_hard` the labelled top level with today's bonus (spec §1.6 row 9). Why: a five-level ladder with bonuses only at the top (D-19). Undo: map `HARD` back to the top knobs in `Levels`.
- 2026-12-04 · `SetAi.SCRIPT_BYTES` 3,000 → 12,000 (row 10). Why: openings and personalities travel in the self-contained script, so journals replay alone. Undo: a content-set route for AI data instead.
- 2026-12-04 · AI-11's "documented time": a second centre by 20:00 on `first_skirmish` from Normal up, 9 of 10 seeds (row 7). Undo: a refinement with the measured bound.
- 2026-12-04 · `MatchRegistry` and `NetGateway` splits deferred past M12 (§1.5). Undo: add them to T1.
- 2026-12-04 · The field-test race is fixed in the test (wait for the writer), with no dedicated regression test: reproducing it needs a starved write budget that breaks the whole batch. Undo: a solo batch with the budget lowered.
- trial `implementer` (field-test diagnosis): pass — real cause with evidence, hypotheses ruled out by runs, temporary logging removed.
- trial `implementer` (T2, T3): pass — clean moves, the pacing pattern reused, the clock kept out of `sim.ai`.
- trial `implementer` (T1, move-only splits of four core classes): pass — clean moves, gates run, the flake reported honestly; `MatchState` only 4 lines under the limit.
- trial `Explore` (mapping the AI package for the spec): pass — accurate file:line map; two facts (PERF-09's AI numbers, `SCRIPT_BYTES`) re-checked by hand and held.

## Pitfalls

- None yet.

## Review

Written by the validation (`strategos-maintain` §3): gate results, findings, recommendation.
