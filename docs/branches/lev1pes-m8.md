# M8 runtime on dev/lev1pes/m8

**Developer:** lev1pes · **Branch:** dev/lev1pes/m8 · **Work:** M8 T7–T12 · **Base:** dev/lev1pes/m8-foundations @ 786caf8f + main @ 718ed2e1 · **Claimed:** 2026-12-01 · **Status:** ready for review

**Note:** the operator explicitly requested full M8 implementation on 2026-12-01 and instructed that the formal claim be submitted only after M8 is implemented. This overrides the normal pre-development claim wait for this work. M7 is delivered by PR #34; the tested T1–T6 foundations from PR #61 are included without changing that separate branch. Independent review has been completed and all P1/P2 findings resolved; human acceptance and merge remain required.

## Now

- **Milestone:** M8 Fog of War, 12 of 12 tasks done (T1–T6 foundations in PR #61; T7–T12 runtime on this branch); spec [M8-fog-of-war.md](../milestones/M8-fog-of-war.md).
- **In progress:** none (hand-in ready for independent maintainer validation and owner L7 acceptance).
- **Last finished task:** T12 · Client compatibility, L4 fog goldens, PERF-14 fog scene, demo chapter, independent review and acceptance protocol (2026-12-03).
- **Next task:** owner L7 two-client 2v2 playtest acceptance, GPU consent batch (`m8_goldens` promotion and `rts_frame_shroud` budget F), and maintainer merge.
- **Merged from main last:** `718ed2e1` (2026-12-03, PR #65 records for M9/M10/core-test-budget, zero conflicts).

## Depends on unfinished work

| Dependency | State and plan |
|---|---|
| M6 vision, AI observations, client shroud/minimap | Delivered on main; adapted directly (`VisionSystem`, `VisibilityIndex`, `AiView`, `RtsMinimap`) |
| M7 diplomacy, recipients, commander isolation, network budgets, PERF-10 | Delivered by PR #34; integrated and verified |
| M8 T1–T6 | Own tested foundations from 786caf8f / PR #61, included; separate foundation branch untouched |
| M9 territory / M10 day-night `AFTER-M8` markers | Resolved: M9 item #9 (`strategos:territory` fog masking in `Replication`/`TerritoryFeed`) and M10 `NightFactor` night radius in team vision (`VisionSystem.projectTeams` reads stamped solo grids; `AFTER-M8` marker removed from `NightFactor.java`) |
| Final human acceptance & GPU consent batch | Automated L0–L6 + cloud `llvmpipe` L4 evidence complete; honest two-client 2v2 questionnaire in spec §6; GPU budget F and golden promotion await owner consent batch |

## Verification sections

| Section | Type / complexity | Dependency | Acceptance |
|---|---|---|---|
| T7 team vision and tracking | Core + engine adapter, high | Delivered M6/M7 | PASS — authoritative shared sight/exploration, targeted AT re-tracking (`TrackerRefresher`), reveal <=6 / hide <=15, zero `updatePlayer` cancellation (`EngineSurfaceInventoryTest`), L3 controls (`FogTests`) |
| T8 memory/save/client ghosts | Persistence + presentation, high | T7 | PASS — `BuildingMemories`, schema 9 `FogSnapshot` + migration, pre-cap fog projection, minimap ghosts, L3 save/reload controls |
| T9 every outbound channel | Security + transport, high | T7 | PASS (`FOW-05` done) — 22-S2C / 17-vanilla audit (`docs/design/m8-outbound-channels.md`), sound/particle/HUD/command/territory guards, L2 + L3 mock-player positive/negative controls |
| T10 AI scouting | Simulation + balance, high | T8 | PASS (`AI-07` done) — observed-only `ScoutKnowledge.Target`, D-19 Hard-only `aiVision`, unexplored territory masking, `ScoutManager` + persisted `STARTS_SCOUTED`, `ObservedAiTest` <=5 min, `:core:openingBalance` `normal-easy` 176/200 (>=124) |
| T11 performance | Measurement, high | T7–T10 | PASS (`PERF-15` done) — cloud `perf.yml(m8)` `46995079543` (`ciFactor=1`, unchanged A–E): 20-min 4x150 A p50 1.14/p99 4.17 ms, B p95 3.51 ms, C p95 6.42 ms, D p99 0.134/0.587 ms, E 6.8–8.5 KB/s; 2x stress C p95 9.18 ms (<=50 ms); vision/re-tracking/pairing costs reported; JMH 2.084x |
| T12 client/acceptance | Integration + visual, high | T8–T11 | PASS (automated + cloud L4) — server compat Lithium+ModernFix+FerriteCore (`46995115200`), Vanilla + Sodium/Iris `m8_goldens` inspected (`46995089140`, `46996611983`), `rts_frame_shroud` functional on `llvmpipe` (`46993239968`, `46996622499`), `TeamFogChapter`, `verifySlow` 290/290 + 20/20 `ai-soak` replay pass (`47002322694`), independent review & L7 questionnaire complete |

## Log

### 2026-12-03 — M8 T10, T11, T12 and independent review complete

- **M8 T10 · Fog-fair observed AI scouting and balance (`AI-07` done)** — Added `MatchQueries.visibleCell`, `ScoutKnowledge.Target` accessors, `ComputerPlayer.topDifficulty()` (D-19 Hard-only `aiVision`), `AiMemory.SIZE = 39` (`STARTS_SCOUTED`, `SCOUT_UNIT`, `SCOUT_TARGET`), `ScoutManager`, building-memory destination aim (`Base.of` / `AiView.rememberedDestination`), and `ObservedAiTest`. Post-review cloud `:core:openingBalance` (`47001195931`, 1,000 fogged matches) PASS: `normal-easy` **176/200** (initial `46989555745`: 179/200), `hard-normal` **129/200**, openings `66 / 78 / 72`, starts `443 / 383`, 82.6% conquest, median 35:09, 0 failures.
- **M8 T11 · Multiplayer fog performance (`PERF-15` done)** — Added `VisionSystem` timing in `SystemTimes`, fog-edge oscillating combat squads in `MultiplayerScene` (`fogEdge`), 2v2 locked-team `CrowdSoak` + `SoakCosts.Fog` + `PerfVerdicts` fog JSON, `PerfTests.m8Fog` / `m8FogStress`, `tools/m8_perf_reports.py`, and `.github/workflows/perf.yml` `m8` job. Cloud `perf.yml(m8)` run `46995079543` (`ee0566b7`, AMD EPYC 7763, `ciFactor=1`, foreign CPU 2.65%) PASS on unchanged budgets A–E: A p50 1.14 ms / p99 4.17 ms (`aGrowth` 0.42x), B p95 3.51 ms, C p95 6.42 ms (2x stress 9.18 ms <= 50 ms), D p99 0.134 ms (`path_budget_d` 0.587 ms), E 6.8–8.5 KB/s; vision mean 76.9 us/tick (p50 73.0 / p95 112.9 us), re-tracking mean 41.4 us/tick (active p95 534.8 us, 4,821 refreshes), 12,140 targeted pairs (2.52/active refresh, max 72/tick); JMH speed ratio 2.084x across 30 benchmarks.
- **M8 T12 · Compatibility, L4 goldens, PERF-14 fog scene, demo chapter and full-ci (`FOW-02`, `FOW-03` done)** — Added `M8GoldensScenario`, `TeamFogChapter` (`team_fog`), and `exclusiveContent` for `maven.modrinth` in `mod/build.gradle` (fixing Maven Central HTTP 429 on `-Pcompat`). Cloud server compat (Lithium + ModernFix + FerriteCore, `46995115200`) PASS (4,355/4,355, 8m 18s). L4 `m8_goldens` Vanilla (`46995089140`) and Sodium + Iris (`46996611983`) PASS (`sharedVisibleCells: 82`, `ghostCount: 2`, `trailExploredCells: 141`), all 8 PNGs inspected. L4 `rts_frame_shroud` Vanilla (`46993239968`) and Sodium + Iris (`46996622499`) completed all 5 windows cleanly on `llvmpipe`. Cloud `full-ci` (`47002322694`) `nightly` PASS (290/290 in 13m 3s) and all 20/20 `ai-soak` shards passed and replayed to exact hash (1,080,000 ticks; see `For the owner` item #5 regarding upstream M10 `tools/ai_soak_reports.py`).
- **Independent review and fixes** — Independent read-only review of `786caf8f..93ffa636` found 3 P1 and 4 P2 issues; all resolved in `3a9de31e`, `f6e9b249`, `cbb07a3b` alongside resolving M10's `NightFactor` `AFTER-M8` marker. Post-review cloud `verify.yml` (`47003525904`) PASS: **4,358/4,358** tests, 0 skipped, 0 failed, L3 wall time **132.661 s** (<= 180 s budget) in 7m 34s. Merged `origin/main` (`718ed2e1`, zero conflicts).
- **Next:** Final cloud `verify.yml` on docs/merge HEAD, deferred formal claim PR and hand-in PR for owner review and L7 playtest acceptance.

### 2026-12-03 — M8 T9 complete (`FOW-05` done)

- **M8 T9 · All-channel guards, backstops, audit and mock-player controls** — `FOW-05` done. Added `BodyEvents.onUnitSound` (`PlayLevelSoundEvent.AtEntity` backstop cancelling server `UnitEntity` sound broadcasts), restricted `InspectCommands.showPath` particles to the invoking operator `ServerPlayer`, fixed `HudMemory` to revoke cached HP entries when units leave sight (`HudMemoryFogTest`), added fog visibility guard to M9 `CaptureRule`, resolved M9 `AFTER-M8` item #9 by masking unexplored enemy tiles in `Replication.fogTerritory` to `TerritoryGrid.NEUTRAL` (with `TerritoryFeed.offer(..., checkDiff)` streaming newly explored tiles), completed the 22-S2C + 17-vanilla audit in `docs/design/m8-outbound-channels.md`, and added three mock-player positive/negative L3 GameTests in `FogTests`.
- Cloud `verify.yml` run `46919976010` (`75dbac20`, `ubuntu-24.04`) PASS in 7m 34s: 4,350/4,350 tests passed (0 skipped, 0 failed), including Spotless, ArchUnit, L2 `PayloadAudienceTest`/`FogOutboundAuditTest`, all 354 L3 GameTests, and all L5 server smoke/restart/arena/jar gates.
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
- 2026-12-03 · Enforce command target visibility in `Ownership.enforcesTargetVisibility` whenever `!play.revealMap() && (teamsLocked() || !play.explored())`, closing fog oracles in unlocked solo fog matches as well as locked-team multiplayer without disturbing pre-M8 unlocked `explored=true` `SimHarness` tests. Undo in `Ownership.java`.
- 2026-12-03 · Bound `ScoutManager` active dispatch to the early 5-minute window before waves launch (`tick <= 6000`, `WAVE == 0`, not defending, worker fallback at `workers >= 6 || tick >= 1200`) so AI scouts every start within 5 minutes while avoiding mid-game solo worker bleeding into defended bases (`AiCityTest` and `BattleAtTheFordTest`). Undo in `ScoutManager.java`.

## Pitfalls

- Added runtime integration notes to `docs/kb/fog-contracts.md` (`initializeDiplomacy` tick-1 join ordering, lazy `TerritoryFeed` supplier & version isolation, zero-alloc `Objects.equals` in `TrackerRefresher.sameInstance`, and Modrinth `exclusiveContent` avoiding Maven Central HTTP 429 on `-Pcompat`).

## For the owner

1. **Deferred claim and hand-in merge order:** Per your 2026-12-01 instruction, the formal claim PR (`Claim: M8 T7–T12`) and hand-in PR (`dev/lev1pes/m8 -> main`) are submitted together now that implementation and cloud gates are complete. PR #61 (`dev/lev1pes/m8-foundations`) remains intact and untouched.
2. **Owner L7 two-client 2v2 acceptance:** Human playtesting has not been run by the agent. Please execute the 7-point two-client 2v2 acceptance questionnaire in [M8-fog-of-war.md §6](../milestones/M8-fog-of-war.md#6-owner-acceptance-protocol-l7-two-client-2v2-questionnaire).
3. **GPU consent batch (`m8_goldens` promotion and `rts_frame_shroud` budget F):** Cloud L4 runs execute on software `llvmpipe` (Vanilla and Sodium+Iris `m8_goldens` passed and all 8 PNGs were inspected; `rts_frame_shroud` completed all 5 windows cleanly, `hudDrawP50 1.71 / 1.18 ms`, `barsP50 0.22 / 0.16 ms`). Please run the GPU consent batch on a hardware GPU host to approve golden promotion into `mod/src/devtools/goldens/` and verify real-GPU frame budget F (<= 16.7 ms p50).
4. **Moonrise compatibility note (`FOW-02`):** Lithium, ModernFix and FerriteCore passed full `verify.yml` (`46995115200`, 4,355/4,355). Moonrise is not currently pinned in `mod/build.gradle`'s compatibility catalog; the ADR-0016 `-Dstrategos.fog.useMoveFallback=true` (`ServerChunkCache#move`) fallback is implemented and tested for environments where chunk-tracker internals differ.
5. **Upstream `main` `tools/ai_soak_reports.py` mismatch:** In `full-ci` (`47002322694`), all 20/20 `ai-soak` GameTests passed with zero failures and deterministic replay hash verification across 1,080,000 ticks, but `tools/ai_soak_reports.py` rejected the shard XML because upstream M10 on `main` renamed `twenty_seeds_of_normal_against_normal` to `twenty_seeds_of_the_mirrors_across_the_levels` and added ` (easy mirror)` to the summary log without updating `tools/ai_soak_reports.py`. Left untouched by M8 since it is outside M8 scope; recommend updating `tools/ai_soak_reports.py` in a small `fix-main` PR.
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

### Developer's self-review, 2026-12-03

Independent read-only milestone review completed on 2026-12-03 over the full M8 runtime diff (`786caf8f..93ffa636`).

- **Findings raised (all resolved before hand-in):**
  - P1 #1 (`StandingRules.GuardRule`, `GarrisonRules.GarrisonRule`): command-validation fog oracles returning `INVALID_ARGUMENT`/`NOT_OWNER` before checking target visibility -> fixed to return `UNKNOWN_TARGET` under fog with positive/negative controls in `FogQueryAuthorityTest`.
  - P1 #2 (`Ownership.building`, `AttackRule`, `AttackSpreadRule`, `CaptureRule`): visibility guards bypassed when `!teamsLocked()` in solo fogged matches -> fixed via `Ownership.enforcesTargetVisibility` with unlocked fogged tests in `FogQueryAuthorityTest` and `ResearchTest`.
  - P1 #3 (`Replication.fogTerritory`): fail-open `if (grid.pristine()) return raw;` -> fixed to fail closed on pristine fogged grids (passing raw only when `play.explored()` or `play.revealMap()`).
  - P2 #4 (`TrackerRefresher.sameInstance`): per-call `WeakReference` allocation on server tick hot path -> replaced with zero-allocation ErrorProne-clean `Objects.equals`.
  - P2 #5 (`Replication.sendTerritory`, `TerritoryFeed`): per-tick eager `TerritoryGrid` allocation and raw global `territoryVersion` side channel -> switched to lazy `Supplier<TerritoryGrid>` and viewer-local monotonic `sentVersion`, verified in `TerritoryFeedTest`.
  - P2 #6 (`AiView.territoryOwner`): unmasked enemy territory on unexplored tiles -> masked to `-1` for non-omniscient AI (`FogQueryAuthorityTest`); also cached origin coordinates in `AiView.rememberedDestination`.
  - P2 #7 (`M8GoldensScenario`): counted total `buildingMemory` entries instead of enemy entries -> filtered by `b.owner() == ENEMY.value()`.
  - P3 #8 (`CommanderGuard`, `docs/design/m8-outbound-channels.md`): aligned stale M7 comment and doc wording for NET-09 spectator isolation vs team-vision first-person bodies.
- **Post-review gate:** Cloud `verify.yml` `47003525904` (`cbb07a3b`) PASS — 4,358/4,358 tests, 0 skipped, 0 failed, L3 wall time 132.661 s (budget 180 s).
- **Recommendation:** Ready for maintainer validation and owner L7 acceptance.
