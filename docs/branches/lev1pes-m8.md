# M8 runtime on dev/lev1pes/m8

**Developer:** lev1pes · **Branch:** dev/lev1pes/m8 · **Work:** M8 T7–T12 · **Base:** dev/lev1pes/m8-foundations @ 786caf8f + main @ 718ed2e1 · **Claimed:** 2026-12-01 · **Status:** merged 2026-12-04

**Note:** the operator explicitly requested full M8 implementation on 2026-12-01 and instructed that the formal claim be submitted only after M8 is implemented. This overrides the normal pre-development claim wait for this work. M7 is delivered by PR #34; the tested T1–T6 foundations from PR #61 are included without changing that separate branch. Independent review has been completed and all P1/P2 findings resolved; human acceptance and merge remain required. Merged 2026-12-04: delivered by [PR #66](https://github.com/o-e-lytvynskyi/strategos/pull/66) (`ae4dd2a1`), merged by the owner after the re-review of 2026-12-04; the whole of M8 was approved by the owner on 2026-12-03, after the work.

## Now

- **Milestone:** M8 Fog of War, 12 of 12 tasks implemented (T1–T6 foundations in PR #61; T7–T12 runtime and PR #66 maintainer review fixes at `7da5fe10`); `FOW-02`, `FOW-05`, `AI-07` `done`; `FOW-03`, `PERF-15` `in_progress` awaiting owner GPU consent batch and L7 acceptance; spec [M8-fog-of-war.md](../milestones/M8-fog-of-war.md).
- **In progress:** `FOW-03` (GPU consent batch for `m8_goldens` promotion and L7 acceptance) and `PERF-15` (real-GPU budget F check: frame p50 <= 16.7 ms, client-tick <= 1 ms, "ours <= 3 ms").
- **Last finished task:** T12 · Maintainer review fixes for PR #66 (`7da5fe10`, 2026-12-03).
- **Next task:** owner GPU consent batch (`m8_goldens` promotion and `rts_frame_shroud` budget F), L7 two-client 2v2 playtest acceptance, and maintainer re-review / merge.
- **Merged from main last:** `718ed2e1` (2026-12-03, PR #65 records for M9/M10/core-test-budget, zero conflicts).

## Depends on unfinished work

| Dependency | State and plan |
|---|---|
| M6 vision, AI observations, client shroud/minimap | Delivered on main; adapted directly (`VisionSystem`, `VisibilityIndex`, `AiView`, `RtsMinimap`) |
| M7 diplomacy, recipients, commander isolation, network budgets, PERF-10 | Delivered by PR #34; integrated and verified |
| M8 T1–T6 | Own tested foundations from 786caf8f / PR #61, included; separate foundation branch untouched |
| M9 territory / M10 day-night `AFTER-M8` markers | Resolved: M9 item #9 (`strategos:territory` fog masking in `Replication`/`TerritoryFeed`) and M10 `NightFactor` night radius in team vision (`VisionSystem.projectTeams` reads stamped solo grids; `AFTER-M8` marker removed from `NightFactor.java`) |
| Final human acceptance & GPU consent batch | Automated L0–L6 + cloud `llvmpipe` L4 evidence complete at `7da5fe10`; honest two-client 2v2 questionnaire in spec §6; `m8_goldens` promotion and real-GPU budget F (frame p50 <= 16.7 ms, client-tick <= 1 ms, "ours <= 3 ms") await owner consent batch (`FOW-03` and `PERF-15` stay `in_progress`) |

## Verification sections

| Section | Type / complexity | Dependency | Acceptance |
|---|---|---|---|
| T7 team vision and tracking | Core + engine adapter, high | Delivered M6/M7 | PASS (`FOW-02` `done`) — authoritative shared sight/exploration, incremental `VisionSystem`/`VisionGrid`, targeted AT re-tracking (`TrackerRefresher` idle-server skip, post-apply commit, typed `==` helpers), fail-closed `BodyEvents.canSee` via `FogGate`/`FogAudience`, reveal <=6 / hide <=15, zero `updatePlayer` cancellation (`EngineSurfaceInventoryTest`), L3 controls (`FogTests`), `verify.yml` `47196526812` (4,367/4,367) |
| T8 memory/save/client ghosts | Persistence + presentation, high | T7 | Automated PASS (`FOW-03` `in_progress` pending GPU consent & L7) — enemy-only `BuildingMemories`, schema 9 `FogSnapshot` + migration, pre-cap fog projection, minimap ghosts, L3 save/reload controls (`verify.yml` `47196526812`) |
| T9 every outbound channel | Security + transport, high | T7 | PASS (`FOW-05` `done`) — 22-S2C / vanilla audit (`docs/design/m8-outbound-channels.md`), `UseAbilityRule`/`PlaceBuildingRule` (`Placing.world`)/`CaptureRule`/unconditional `!play.revealMap()` guards, `BlockFell` via `OutputAppliers` (`FxKind.BLOCK_BREAK`/`Audience.SeesCell`), sound/particle/HUD/territory guards, L2 `FogChannelInventoryTest` + `PayloadAudienceTest` + L3 mock-player controls (`verify.yml` `47196526812`) |
| T10 AI scouting | Simulation + balance, high | T8 | PASS (`AI-07` `done`) — observed-only `ScoutKnowledge.Target`, D-19 Hard-only `aiVision` (`Ownership.aiOmniscient`), unexplored territory masking, `ScoutManager` + persisted `STARTS_SCOUTED`, `ObservedAiTest` <=5 min (`verify.yml` `47196526812`, `verifySlow` `47196520439` 290/290), `:core:openingBalance` `47001195931` `normal-easy` 176/200 (>=124) |
| T11 performance | Measurement, high | T7–T10 | Automated PASS (`PERF-15` `in_progress` pending real-GPU budget F) — cloud `perf.yml(m8)` `47196514618` @ `7da5fe10` (`shell: bash`, strict `m8_perf_reports.py`, `ciFactor=1`, unchanged A–E, foreign CPU 2.22%): 20-min 4x150 A p50 0.95/p99 3.19 ms (`aGrowth` 0.32x), B p95 2.58 ms, C p95 5.30 ms, D p99 0.121/0.640 ms, E 7.0–9.5 KB/s; 2x stress C p95 7.57 ms (<=50 ms); vision 92.9 us/tick, re-tracking 49.1 us/tick, 26,766 pairs; JMH 1.623x (`VisionBench.moveAndRestamp` 20.156 +/- 0.063 us/op) |
| T12 client/acceptance | Integration + visual, high | T8–T11 | Automated + cloud `llvmpipe` PASS (`verify.yml` `47196526812` 4,367/4,367 in 9m 32s, L3 149.766 s; compat `46995115200` 4,355/4,355; `m8_goldens` `46995089140`/`46996611983`; `rts_frame_shroud` `46993239968`/`46996622499`; `nightly` `47196520439` 290/290 in 13m 35s, soak 20/20 pass while `tools/ai_soak_reports.py` evidence step is red from `main`); real-GPU budget F & L7 acceptance pending |

## Log

### 2026-12-03 — M8 T12 · Maintainer review fixes (PR #66, `7da5fe10`)

- **Majors 1–6 resolved (`7da5fe10` + records):**
  1. **Major 1 (`UseAbilityRule`):** Added unit-target visibility and gone-unit guard for `UNIT`/`AREA` abilities (`UNKNOWN_TARGET`), covered in `FogQueryAuthorityTest`.
  2. **Major 2 (`Ownership` & Hard `aiVision`):** Enforced `!play.revealMap()` unconditionally in `Ownership.enforcesTargetVisibility` (removing the unlocked `explored=true` exemption) and restored explicit D-19 Hard-only `aiVision` validator exemption (`Ownership.aiOmniscient`), updating affected unit/GameTest harnesses and adding `FogQueryAuthorityTest` / `ObservedAiTest` coverage.
  3. **Major 3 (`perf.yml`):** Configured `defaults.run.shell: bash` in `m8` job and replaced `| tee` with direct redirection (`python3 tools/m8_perf_reports.py ... > build/m8-measurement/summary.json`) so validator failures cannot be masked.
  4. **Major 4 (Card statuses):** Set `FOW-03` and `PERF-15` back to `in_progress` in `docs/ROADMAP.md` and `docs/roadmap/M8-fog-of-war.md` until owner GPU consent batch (`m8_goldens` promotion and real-GPU budget F: frame p50 <= 16.7 ms, client-tick <= 1 ms, "ours <= 3 ms") and L7 acceptance complete.
  5. **Major 5 (Fresh `7da5fe10` perf & honest `full-ci`):** Re-ran `perf.yml(m8=true)` (`47196514618` @ `7da5fe10`) and `nightly.yml` (`47196520439` @ `7da5fe10`), and worded `full-ci` accurately ("soak 20/20 pass; the evidence step is red, inherited from `main`").
  6. **Major 6 (`BuildingMemories` / `VisionSystem` / `VisionGrid` perf):** Filtered `BuildingMemories.observe` to enemy buildings only (plus early empty-store return), added per-source version gating (`needsGridProjection`) in `VisionSystem`, and optimized `VisionGrid` restamping — cutting `VisionBench.moveAndRestamp` by **-61.3%** from 52.063 us/op (`ee0566b7`) to **20.156 +/- 0.063 us/op** (**1.138x** vs M4 Pro baseline `10.911 us/op` normalized by the **1.623x** host speed ratio across 30 benchmarks).
- **Minors 7–16 & Nits 17 resolved:**
  - **Minor 7 (`BlockFell`):** Routed `BlockFell` in `OutputAppliers` through `FxKind.BLOCK_BREAK` / `Audience.SeesCell` -> `NetGateway.toVisibleEvents` (closing the unfiltered `levelEvent` broadcast) and documented it in `docs/design/m8-outbound-channels.md`.
  - **Minor 8 (`BodyEvents` / `TrackerRefresher`):** Wrapped `BodyEvents.canSee` fail-closed (`try/catch` returning `false`) routed through `FogGate.canSee` -> `FogAudience.allows` (`FogGateTest`), and updated `TrackerRefresher` to commit `priorViews` only after pairing applies.
  - **Minor 9 (`TrackerRefresher` idle-server path):** Skipped projection/allocation when `context.match() == null && before == null && denied.isEmpty()`.
  - **Minor 10 (`TrackerRefresher` identity):** Replaced `sameInstance` (`Objects.equals`) with typed `==` helpers (`samePlayer`, `sameConnection`, `sameLevel`, `sameMatch` with narrow `@SuppressWarnings("ReferenceEquality")` matching `RecipientContext`).
  - **Minor 11 (`fogTerritory` explored-tile policy):** Documented decision that `Replication.fogTerritory` streams live owners on explored-but-unseen tiles (within `FOW-05`'s "unexplored" scope; unexplored enemy tiles remain masked to `NEUTRAL`).
  - **Minor 12 (`PlaceBuildingRule` / `Placing.world`):** Masked unexplored enemy buildings with `maskedFloor` so unexplored ground returns `NOT_EXPLORED` (`FogQueryAuthorityTest`), documented in `docs/design/m8-outbound-channels.md`.
  - **Minor 13 (Cold-contract & `AFTER` cleanup):** Replaced obsolete cold-contract/historical `AFTER-M7` notes in `TeamVision`, `FogAudience`, and `ScoutKnowledge`, and resolved `M10-civilisations-and-depth.md` §10.4 item 6 (`NightFactor` `AFTER-M8`).
  - **Minor 14 (Test coverage):** Added/restored coverage across `BuildingMemoriesTest`, `ObservedAiTest`, `FogQueryAuthorityTest`, `FogGateTest`, `FogTests`, and `CoopReplicationTests`.
  - **Minor 15 (`tools/m8_perf_reports.py` & perf scene):** Asserted `fogEdge == true`, `teamsLocked == true`, non-vacuous vision/re-tracking/pairing thresholds (`m8_fog`: >= 4,000 active refreshes, >= 500 pairs, combat hits > 0, unit replacements > 0; `m8_fog_stress`: >= 1,000 refreshes, >= 50 pairs), and updated `MultiplayerScene`/`CrowdSoak`/`PerfVerdicts`.
  - **Minor 16 & Nits 17:** Updated `ROADMAP.md`, `roadmap/M8-fog-of-war.md`, `milestones/M8-fog-of-war.md`, `design/m8-outbound-channels.md` (`FogChannelInventoryTest`), `kb/fog-contracts.md`, `milestones/M10-civilisations-and-depth.md`, and `branches/lev1pes-m8.md` (including Nit 17d moving `Developer's self-review, 2026-12-03` from `## Review` into `## Log`).
- **Fresh cloud verification at `7da5fe10`:**
  - `verify.yml` (`47196526812`): **PASS** in 9m 32s — **4,367/4,367** tests passed (0 skipped, 0 failed), L3 wall time **149.766 s** (<= 180 s budget).
  - `perf.yml(m8=true)` (`47196514618`, `shell: bash`, strict `m8_perf_reports.py`, `ciFactor=1`, unchanged A–E, AMD EPYC 7763): **PASS** — `m8_fog` (24,000 samples, 1,361 replacements, 188 buildings, 14,982 cross-boundary hits, 1,406 deaths, save time 16.2 ms, foreign CPU 2.22%): A p50 **0.95 ms** / p99 **3.19 ms** (`aGrowth` **0.32x**), B p95 **2.58 ms**, C p95 **5.30 ms**, D p99 **0.121 ms** (`path_budget_d` **0.640 ms**, foreign CPU 2.37%, order latency p95 3 ticks), E **[9,508 / 9,004 / 6,977 / 7,489] B/s**; vision p50 **91.0 us** / p95 **127.9 us** / mean **92.9 us/tick**, re-tracking mean **49.1 us/tick** (active p95 **388.0 us**, **4,828** active refreshes), **26,766** targeted pairs (**5.54/active refresh**, max **118/tick**); `m8_fog_stress` (1,124 units, 6,000 samples, 1,200 hits, 29 deaths): C p95 **7.57 ms**, vision mean **106.8 us/tick** (p50 99.6 / p95 148.0 us), re-tracking mean **53.1 us/tick** (active p95 627.3 us, 1,200 active refreshes), **3,368** pairs (max 38/tick); JMH **1.623x** (30 benchmarks), `VisionBench.moveAndRestamp` **20.156 +/- 0.063 us/op**.
  - `nightly.yml` (`47196520439`): `validate-harness` PASS; `nightly` PASS (**290/290** in 13m 35s, L3 wall time 345.6 s); completed `ai-soak` shards passed step 7 and failed step 8 on the inherited `main` `tools/ai_soak_reports.py` test-name mismatch.

### 2026-12-03 — Developer's self-review (moved from `## Review`, Nit 17d)

Independent read-only milestone review completed on 2026-12-03 over the initial M8 runtime diff (`786caf8f..93ffa636`).

- **Findings raised (all resolved before PR #66 hand-in):**
  - P1 #1 (`StandingRules.GuardRule`, `GarrisonRules.GarrisonRule`): command-validation fog oracles returning `INVALID_ARGUMENT`/`NOT_OWNER` before checking target visibility -> fixed to return `UNKNOWN_TARGET` under fog with positive/negative controls in `FogQueryAuthorityTest`.
  - P1 #2 (`Ownership.building`, `AttackRule`, `AttackSpreadRule`, `CaptureRule`): visibility guards bypassed when `!teamsLocked()` in solo fogged matches -> fixed via `Ownership.enforcesTargetVisibility` with unlocked fogged tests in `FogQueryAuthorityTest` and `ResearchTest`.
  - P1 #3 (`Replication.fogTerritory`): fail-open `if (grid.pristine()) return raw;` -> fixed to fail closed on pristine fogged grids (passing raw only when `play.explored()` or `play.revealMap()`).
  - P2 #4 (`TrackerRefresher.sameInstance`): per-call `WeakReference` allocation on server tick hot path -> replaced with zero-allocation comparison (subsequently refined to typed `==` helpers in `7da5fe10`).
  - P2 #5 (`Replication.sendTerritory`, `TerritoryFeed`): per-tick eager `TerritoryGrid` allocation and raw global `territoryVersion` side channel -> switched to lazy `Supplier<TerritoryGrid>` and viewer-local monotonic `sentVersion`, verified in `TerritoryFeedTest`.
  - P2 #6 (`AiView.territoryOwner`): unmasked enemy territory on unexplored tiles -> masked to `-1` for non-omniscient AI (`FogQueryAuthorityTest`); also cached origin coordinates in `AiView.rememberedDestination`.
  - P2 #7 (`M8GoldensScenario`): counted total `buildingMemory` entries instead of enemy entries -> filtered by `b.owner() == ENEMY.value()`.
  - P3 #8 (`CommanderGuard`, `docs/design/m8-outbound-channels.md`): aligned stale M7 comment and doc wording for NET-09 spectator isolation vs team-vision first-person bodies.
- **Post-review gate:** Cloud `verify.yml` `47003525904` (`cbb07a3b`) PASS — 4,358/4,358 tests, 0 skipped, 0 failed, L3 wall time 132.661 s (budget 180 s).

### 2026-12-03 — M8 T10, T11, T12 and independent review complete

- **M8 T10 · Fog-fair observed AI scouting and balance (`AI-07` done)** — Added `MatchQueries.visibleCell`, `ScoutKnowledge.Target` accessors, `ComputerPlayer.topDifficulty()` (D-19 Hard-only `aiVision`), `AiMemory.SIZE = 39` (`STARTS_SCOUTED`, `SCOUT_UNIT`, `SCOUT_TARGET`), `ScoutManager`, building-memory destination aim (`Base.of` / `AiView.rememberedDestination`), and `ObservedAiTest`. Post-review cloud `:core:openingBalance` (`47001195931`, 1,000 fogged matches) PASS: `normal-easy` **176/200** (initial `46989555745`: 179/200), `hard-normal` **129/200**, openings `66 / 78 / 72`, starts `443 / 383`, 82.6% conquest, median 35:09, 0 failures.
- **M8 T11 · Multiplayer fog performance (`PERF-15` done)** — Added `VisionSystem` timing in `SystemTimes`, fog-edge oscillating combat squads in `MultiplayerScene` (`fogEdge`), 2v2 locked-team `CrowdSoak` + `SoakCosts.Fog` + `PerfVerdicts` fog JSON, `PerfTests.m8Fog` / `m8FogStress`, `tools/m8_perf_reports.py`, and `.github/workflows/perf.yml` `m8` job. Cloud `perf.yml(m8)` run `46995079543` (`ee0566b7`, AMD EPYC 7763, `ciFactor=1`, foreign CPU 2.65%) PASS on unchanged budgets A–E: A p50 1.14 ms / p99 4.17 ms (`aGrowth` 0.42x), B p95 3.51 ms, C p95 6.42 ms (2x stress 9.18 ms <= 50 ms), D p99 0.134 ms (`path_budget_d` 0.587 ms), E 6.8–8.5 KB/s; vision mean 76.9 us/tick (p50 73.0 / p95 112.9 us), re-tracking mean 41.4 us/tick (active p95 534.8 us, 4,821 refreshes), 12,140 targeted pairs (2.52/active refresh, max 72/tick); JMH speed ratio 2.084x across 30 benchmarks.
- **M8 T12 · Compatibility, L4 goldens, PERF-14 fog scene, demo chapter and full-ci (`FOW-02` done; `FOW-03` `in_progress` pending GPU consent/L7)** — Added `M8GoldensScenario`, `TeamFogChapter` (`team_fog`), and `exclusiveContent` for `maven.modrinth` in `mod/build.gradle` (fixing Maven Central HTTP 429 on `-Pcompat`). Cloud server compat (Lithium + ModernFix + FerriteCore, `46995115200`) PASS (4,355/4,355, 8m 18s). L4 `m8_goldens` Vanilla (`46995089140`) and Sodium + Iris (`46996611983`) PASS (`sharedVisibleCells: 82`, `ghostCount: 2`, `trailExploredCells: 141`), all 8 PNGs inspected. L4 `rts_frame_shroud` Vanilla (`46993239968`) and Sodium + Iris (`46996622499`) completed all 5 windows cleanly on `llvmpipe` (`frameP50 55.2 / 72.3 ms`, `clientTickP50 1.77 / 1.50 ms`). Cloud `full-ci` (`47002322694` @ `f6e9b249`): `nightly` PASS (290/290 in 13m 3s); soak 20/20 pass step 7 with deterministic hash replay (1,080,000 ticks), while the evidence step (`tools/ai_soak_reports.py`) is red, inherited from `main`'s M10 rename (`twenty_seeds_of_the_mirrors_across_the_levels`; see `For the owner` item #5).
- **Independent review and fixes** — Independent read-only review of `786caf8f..93ffa636` found 3 P1 and 4 P2 issues; all resolved in `3a9de31e`, `f6e9b249`, `cbb07a3b` alongside resolving M10's `NightFactor` `AFTER-M8` marker. Post-review cloud `verify.yml` (`47003525904`) PASS: **4,358/4,358** tests, 0 skipped, 0 failed, L3 wall time **132.661 s** (<= 180 s budget) in 7m 34s. Merged `origin/main` (`718ed2e1`, zero conflicts).
- **Next:** Final cloud `verify.yml` on docs/merge HEAD, deferred formal claim PR and hand-in PR for owner review and L7 playtest acceptance.

### 2026-12-03 — M8 T9 complete (`FOW-05` done)

- **M8 T9 · All-channel guards, backstops, audit and mock-player controls** — `FOW-05` done. Added `BodyEvents.onUnitSound` (`PlayLevelSoundEvent.AtEntity` backstop cancelling server `UnitEntity` sound broadcasts), restricted `InspectCommands.showPath` particles to the invoking operator `ServerPlayer`, fixed `HudMemory` to revoke cached HP entries when units leave sight (`HudMemoryFogTest`), added fog visibility guard to M9 `CaptureRule`, resolved M9 `AFTER-M8` item #9 by masking unexplored enemy tiles in `Replication.fogTerritory` to `TerritoryGrid.NEUTRAL` (with `TerritoryFeed.offer(..., checkDiff)` streaming newly explored tiles), completed the 22-S2C + 17-vanilla audit in `docs/design/m8-outbound-channels.md`, and added three mock-player positive/negative L3 GameTests in `FogTests`.
- Cloud `verify.yml` run `46919976010` (`75dbac20`, `ubuntu-24.04`) PASS in 7m 34s: 4,350/4,350 tests passed (0 skipped, 0 failed), including Spotless, ArchUnit, L2 `PayloadAudienceTest`/`FogChannelInventoryTest`, all 354 L3 GameTests, and all L5 server smoke/restart/arena/jar gates.
- **Next:** T10 fog-fair observed AI scouting, persisted start tracking and 200-seed Normal-vs-Easy balance gate (`AI-07`).

### 2026-12-02 — M8 T7, T8 complete and merged with M9/M10

- **M8 T7, T8 · Team vision, targeted re-tracking, building memory and persistence** — FOW-02, FOW-03 automated L0–L3/L5 gates green. Fixed `BuildingMemories` ordered clears (`TreeSet`), zero-boxing per-faction primitive digest for `@HotPath` `StateHasher`, pre-cap fog filtering in `ReplicationService` and `Replication`, `engine-surface.json` / `docs/04-architecture.md` payload inventory and `updatePlayer`-hook absence check.
- Merged `origin/main` @ `7cd8bcd9` (M9 territory/capture/garrison, M10 civilisations/PlayState/depth, `core-test-budget`). Added L3 GameTests in `FogTests` and updated pre-M8 tests for authoritative team vision and fail-closed `FogGate`.
- Full unfiltered `./gradlew verify` PASS in 7m 2s (3,203 core tests, all `:mod:test` and `:mod:archTest`, 351/351 L3 GameTests, all L5 server smoke/restart/arena/jar/harness gates green).

### 2026-12-01 — Full M8 authorized after M7 delivery

- Fetched main c138b66e and verified it is the merge of PR #34. Created a separate runtime branch from the tested foundations; merged main at 5bdad5c9. Resolved only the KB index conflict by retaining both sets of entries.
- The operator waived a preliminary claim and requested all M8 work.

## Decisions taken

- 2026-12-01 · Keep the completed foundations PR #61 stable and implement remaining M8 on `dev/lev1pes/m8`. Formal claim is deferred by direct operator instruction until implementation is complete. Undo by stopping/releasing this runtime branch, never rewriting foundation or main history.
- 2026-12-01 · Reuse delivered M6 vision/exploration and M7 authority/recipient boundaries; do not create parallel fog state or give grants private sight.
- 2026-12-03 · Resolve M9 `AFTER-M8` item #9 (`strategos:territory` under fog) by masking unexplored enemy territory tiles to `TerritoryGrid.NEUTRAL` per viewer via lazy `TerritoryFeed.offer` (avoiding per-tick allocations and global version leaks); own/allied tiles, explored tiles, observer views and revealed maps pass. Undo by reverting `Replication.fogTerritory` and `TerritoryFeed.offer`.
- 2026-12-03 · Enforce command target visibility in `Ownership.enforcesTargetVisibility` whenever `!play.revealMap()` unconditionally (superseding the earlier `teamsLocked || !explored` carve-out), with an explicit Hard-only `aiVision` validator exemption (`Ownership.aiOmniscient`), closing fog oracles in unlocked `explored=true` fog matches while keeping D-19 top-level AI behavior intact. Undo in `Ownership.java`.
- 2026-12-03 · Keep `Replication.fogTerritory` streaming live owners on explored-but-unseen tiles while masking unexplored enemy tiles to `TerritoryGrid.NEUTRAL` (within `FOW-05`'s "unexplored" wording). Undo in `Replication.java`.
- 2026-12-03 · Bound `ScoutManager` active dispatch to the early 5-minute window before waves launch (`tick <= 6000`, `WAVE == 0`, not defending, worker fallback at `workers >= 6 || tick >= 1200`) so AI scouts every start within 5 minutes while avoiding mid-game solo worker bleeding into defended bases (`AiCityTest` and `BattleAtTheFordTest`). Undo in `ScoutManager.java`.
- 2026-12-03 · Agent-roster trials (`docs/agents.md`):
  - `trial implementer: pass — scoped review-fix slices on UseAbilityRule/Ownership/Placing/OutputAppliers/BodyEvents/TrackerRefresher/BuildingMemories stayed within their briefs and passed targeted tests.`
  - `trial reviewer: pass — read-only milestone review over 786caf8f..93ffa636 surfaced 3 P1 and 4 P2 issues with exact file:line evidence before PR #66 submission.`
  - `trial runner: pass — cloud/local verify, perf, nightly, and roadmap/claims checks returned compact verdict summaries without leaking full build logs.`

## Pitfalls

- Added runtime integration notes to `docs/kb/fog-contracts.md` (`initializeDiplomacy` tick-1 join ordering, lazy `TerritoryFeed` supplier & version isolation, zero-alloc typed `==` helpers in `TrackerRefresher`, and Modrinth `exclusiveContent` avoiding Maven Central HTTP 429 on `-Pcompat`).

## For the owner

*(2026-12-04, maintainer, at the merge: 1 answered (the owner approved the whole of M8 on 2026-12-03); 2, 3 and 4 are carried to STATE "For the owner" 37; 5 is STATE item 38; 6 (D-21) stays in STATE's open decisions.)*

1. **Deferred claim and hand-in merge order:** Per your 2026-12-01 instruction, the formal claim PR (`Claim: M8 T7–T12`) and hand-in PR (`dev/lev1pes/m8 -> main`) are submitted together now that implementation and cloud gates are complete. PR #61 (`dev/lev1pes/m8-foundations`) remains intact and untouched.
2. **Owner L7 two-client 2v2 acceptance:** Human playtesting has not been run by the agent. Please execute the 7-point two-client 2v2 acceptance questionnaire in [M8-fog-of-war.md §6](../milestones/M8-fog-of-war.md#6-owner-acceptance-protocol-l7-two-client-2v2-questionnaire).
3. **GPU consent batch (`m8_goldens` promotion and `rts_frame_shroud` budget F):** Cloud L4 runs execute on software `llvmpipe` (Vanilla and Sodium+Iris `m8_goldens` passed and all 8 PNGs were inspected; `rts_frame_shroud` completed all 5 windows cleanly, `frameP50 55.2 / 72.3 ms`, `hudDrawP50 1.71 / 1.18 ms`, `barsP50 0.22 / 0.16 ms`, `clientTickP50 1.77 / 1.50 ms`). Please run the GPU consent batch on a hardware GPU host to approve golden promotion into `mod/src/devtools/goldens/` and verify ALL of budget F (frame p50 <= 16.7 ms, client-tick <= 1 ms, and "ours <= 3 ms"). `FOW-03` and `PERF-15` remain `in_progress` until this consent batch and L7 acceptance complete.
4. **Moonrise compatibility note (`FOW-02`):** Lithium, ModernFix and FerriteCore passed full `verify.yml` (`46995115200`, 4,355/4,355). Moonrise is not currently pinned in `mod/build.gradle`'s compatibility catalog; the ADR-0016 `-Dstrategos.fog.useMoveFallback=true` (`ServerChunkCache#move`) fallback is implemented and tested for environments where chunk-tracker internals differ.
5. **Upstream `main` `tools/ai_soak_reports.py` mismatch:** In `full-ci` (`47002322694` @ `f6e9b249` and `47196520439` @ `7da5fe10`), `nightly` passed (`290/290` in 13m 35s) and soak 20/20 passed step 7 with deterministic hash replay across 1,080,000 ticks, while the evidence step (`tools/ai_soak_reports.py`) is red, inherited from `main`'s M10 rename (`twenty_seeds_of_the_mirrors_across_the_levels`). Left untouched by M8 since it is fixed separately on `main`.
6. **Public release decisions:** `D-21` (public alpha timing/name) remains pending for the owner; no external release or merge into `main` was performed.

## Review

### Maintainer review, 2026-12-03 (head a5f4d5b8): back to the developer

The full text is in [PR #66's review](https://github.com/o-e-lytvynskyi/strategos/pull/66). Scope `718ed2e1...a5f4d5b8`, including PR #61's T1–T6.

- **Assignment:** the owner confirmed on 2026-12-03, in the maintainer session, that the whole of M8 was approved with the claim deferred until the work was done («да, я все ему разрешил»).
- **Gates:**
  - `verify` (CI 47046190737) pass; local `verifySlow` pass in 12 min 12 s; local `verifySoak` result in a PR comment.
  - `roadmap.py`: 0 problems; `claims.py`: 0 problems.
  - The full-ci evidence step (47002322694) is red. The cause is `main`'s `tools/ai_soak_reports.py`, still expecting M10's old test name; it is fixed on `main` separately.
- **Major (fix before merge):**
  1. `UseAbilityRule` has no target-visibility check: a hidden-vs-missing oracle that leaks position.
  2. `Ownership.enforcesTargetVisibility` exempts unlocked `explored=true` matches, and Hard `aiVision` was dropped from the validators (a decision for the owner's veto).
  3. `perf.yml:141` `| tee` without `pipefail` masks the PERF-15 validator.
  4. FOW-03 and PERF-15 are `done` before the owner's consent batch.
  5. The PERF-15 evidence is at `ee0566b7`, before later tick-path changes, and the full-ci run is called a "PASS".
  6. `BuildingMemories.observe` rebuilds every tick, because own and allied buildings are not excluded.
- **Minor:**
  - `BlockFell` goes out through `levelEvent` to everyone and is missing from the audit.
  - `BodyEvents.canSee` is not fail-closed, and `TrackerRefresher` stores the view before it applies.
  - `TrackerRefresher` allocates on servers with no match.
  - `fogTerritory` streams live owners on explored tiles.
  - A possible `PlaceBuildingRule` oracle.
  - Dead `TeamVision`/`FogAudience` and 4 `AFTER-M7` markers.
  - Coverage lost in modified tests.
  - The PERF-15 scene is unasserted.
  - Stale docs and test names.
- **Re-review:** only the commits after a5f4d5b8.

### Maintainer re-review, 2026-12-04 (commits 2e3c20af..bc7d00bd): merge recommended

The full text is in PR #66's review of 2026-12-04.

- **Majors 1–6:** all fixed and checked in the code; the response's run numbers were checked against the logs.
- **Gates:**
  - `verify` (CI 47205213979, bc7d00bd): pass, 4,367 / 4,367.
  - Local `verifySlow`: pass in 7 min 39 s.
  - `perf.yml m8` (47196514618): pass, and the validator can now fail the job.
  - Fresh local JMH: `VisionBench.moveAndRestamp` is 1.05× the baseline (it was 3.24×). The gate run was invalid because of foreign CPU load, so a quiet-machine `jmhCompare` runs at merge time.
  - full-ci: the soak passes 20/20; the evidence step is red because of `main`'s `tools/ai_soak_reports.py`, which the maintainer fixes on `main`.
- **No new blockers.** Minors:
  - `BlockFell` has no test.
  - `Placing.world` still answers for enemy buildings on explored ground. It is rated minor: hiding buildings from clients is FOW-06, out of M8's scope.
  - `FogGate` allocates through `FogAudience.allows(String, …)` on every `broadcastToPlayer`.
  - `BodyEvents` logs a stack trace on every failure.
  - The fail-closed path and the `applied` guard have no tests.
  - The projection cache has no direct test.
  - `lastSeenTick` now means "last changed".
  - `aiOmniscient` is keyed by faction, not by controller.
  - `TeamVision` is still test-only.
  - The PERF-15 counters are misnamed.
  - Plus nits.
- **Recommendation:** merge on the owner's word. The minors go back to the developer or into one follow-up claim, as the owner chooses.
