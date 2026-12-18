# Worklog

Append-only session log, newest first. Each entry says:
- what was done (milestone tasks and cards);
- the results, with numbers;
- the problems met;
- what comes next.

The owner reads it to see what happened since the last visit; [STATE.md](STATE.md) shows where
things stand now. Commits are named `Mx Tn: …`, so `git log --grep "M0 T3"` finds a task's work.

## 2026-12-18 — maintainer: M14 and M15 merge records (#83, #82); M16 Hardening proposed

- **M15 Long tail** (`lev1pes`) merged by the owner 2026-12-18 ([PR #82](https://github.com/o-e-lytvynskyi/strategos/pull/82),
  2d47bd8e): scenarios and campaigns, full-match replays with seeking, terrain secrecy (FOW-06), landmarks and
  mercenaries, a versioned content API, localisation and accessibility, spectators, music; 18 of 18 tasks; the eight
  cards stay `proposed` until the owner approves them. Five maintainer review rounds; the last (697a8c15, 2026-12-17)
  found no blocker or major. Gates on 697a8c15: `verify` green on CI; `:core:slowTest` 96/96, `:mod:runGameTestSlow`
  54/54 in 4 of 5 runs, `:core:soak` 200/200, `:mod:runGameTestSoak` 1/1 (72 min). The fifth slow run failed M14's
  `decaytests.in_game`: it samples on match tick 10 while `building_state` goes out on server ticks % 10, so the phase
  between the two counters decides it (pre-existing; 5/5 isolated and 3/3 full runs on `main` passed). `jmhCompare`
  was not run before the merge. Log: [branch file](branches/lev1pes-m15.md).
- **M14 Expansion** merged by the owner 2026-12-11 ([PR #83](https://github.com/o-e-lytvynskyi/strategos/pull/83),
  d71c5681): trade, heroes, catapults, walls, naval play, victories, sacred sites, decay; Parts A–D, 28 of 33 tasks;
  Part E (the civilisations) is `m14-civs` after D-03. Gates at the hand-in: `verify verifySlow verifySoak` green at
  99c00060; PERF-18 A p99 2.40 ms, C p95 7.38 ms; `jmhCompare` green. Its records were not folded at the merge, so
  `claims.py check` and every pull request's `records` run were red until now. Log:
  [branch file](branches/o-e-lytvynskyi-m14.md).
- **M16 Hardening proposed** on the owner's word: every open finding of M0–M15, swept from the records, the review
  rounds and the code and checked against `main`, as 17 cards ([roadmap/M16-hardening.md](roadmap/M16-hardening.md)).
- STATE: the header, items 42–44, the Milestones rows, Decisions taken, Known follow-ups. README's status table up to
  M16. Both branch files `merged`.
- **Release 0.1** on the owner's word («давай сбилдим мод и положим его куда-то в гитхаб, типа как релиз … я бы
  назвал версию 0.1»): the pre-release [v0.1](https://github.com/o-e-lytvynskyi/strategos/releases/tag/v0.1), tag at
  2d47bd8e, `strategos-0.1.jar` (`./gradlew :mod:jar :mod:checkJarContents -Pmod_version=0.1`; SHA-256 `52d3aeeb…`),
  with install and playtest notes for friends. The production jar was booted on a real NeoForge 21.1.264 dedicated
  server: it loads with 0 errors and registers every `/strategos` command; the client side waits for the owner's
  launcher. `mod_version` is 0.1 on `main` from this pull request. The repository is public, so the release is too.
- Next: the owner approves M16's and M15's cards; `m14-civs` after D-03.

## 2026-12-08 — maintainer: M11, M12 and M13 merge records (#75, #77, #78)

- **M13 Open world** merged by the owner 2026-12-08 ([PR #78](https://github.com/o-e-lytvynskyi/strategos/pull/78)):
  open-world areas with abstract travel (ADR-0034), area terrain store, capture without loading, ten captured terrains,
  the AI on area starts. MAP-06, CORE-09, PATH-13, MATCH-09, AI-16 `done`; PERF-13 `in_progress`
  (`m_13_open_world_cap` A p99 10.41 of 10 ms). Gates at the hand-in: `verify verifySlow` green (13 min 29 s),
  `verifySoak` green (3 h 9 min), `jmhCompare` green, `m_13_open_world` green (A p99 6.93 ms). The owner's answers of
  2026-12-08 applied on the branch; the camera-clamp goldens approved (ba25042b). Log:
  [branch file](branches/o-e-lytvynskyi-m13.md).
- **M12 Maps and game setup** (`lev1pes`) merged by the owner 2026-12-07
  ([PR #77](https://github.com/o-e-lytvynskyi/strategos/pull/77)): generated and authored maps, the setup screen,
  MATCH-08 with M11's personalities and levels. UI-18 and PERF-12 `in_progress`. Branch file set `merged` on
  2026-12-08 (PR #79). Log: [branch file](branches/lev1pes-m12.md).
- **M11 Adaptive AI** merged 2026-12-06 ([PR #75](https://github.com/o-e-lytvynskyi/strategos/pull/75)); its records,
  left as a follow-up then, folded now. Six of seven cards `done`; PERF-11 re-based on the owner's word of 2026-12-08
  and closes on a fresh `m_11_ai` run. Log: [branch file](branches/o-e-lytvynskyi-m11.md).
- STATE: the header, items 39–42, the Milestones rows, Decisions taken, Known follow-ups. README's status table brought
  up to M13.
- Next: M14 Expansion, claimed by `o-e-lytvynskyi` on the owner's word («готовимся брать м14»); the spec first.

## 2026-12-06 — T3 Code orchestration merged (dev/o-e-lytvynskyi/t3-orchestration)

- In T3 Code the architect thread routes each worker by quota: Antigravity first (Gemini 4 Hydrogen, Claude models),
  then the Claude subscription — the `t3-orchestrate` skill, `tools/t3_limits.py` (12 tests) and
  `tools/t3_routing.json`. Hydrogen implements at `high` and reviews at `xhigh`; a review goes to another family than
  the implementer's (`route reviewer --after`); an Antigravity child is fenced by its task text and a git check after it.
- docs/agents.md: `implementer`, `reviewer`, `runner` stable from M5–M11's trial lines; `api-lookup` and `recorder`
  demo (`recorder` retired if unused through M13).
- M11's branch file set `merged` (PR #75 had left it `ready for review`, which failed every records gate); folding its
  records is a follow-up.
- Next: M13 T5.1 in T3 Code, on the new route.

## 2026-12-04 — maintainer: M8 re-review and merge records (#66, #61)

- Re-reviewed PR #66's fixes (`2e3c20af..bc7d00bd`). Majors 1–6 of the 2026-12-03 review are fixed, and nothing new blocks. Minors A–J are listed in the PR review; one of them, `Placing.world` on explored ground, is rated minor because hiding buildings from clients is FOW-06.
- Gates:
  - CI `verify` 47205213979: 4,367 / 4,367.
  - Local `verifySlow`: pass in 7 min 39 s.
  - `perf.yml m8` 47196514618: pass; its validator can now fail the job.
  - Fresh local JMH: `VisionBench.moveAndRestamp` 11.48 µs/op, 1.05× the baseline (it was 3.24×). The gate run was invalid because of foreign CPU load at 16–25 %.
  - full-ci 47196520439: soak 20/20; the evidence step is red because of `main`'s `tools/ai_soak_reports.py`.
- The owner merged PR #66 on 2026-12-04 (`ae4dd2a1`). PR #61 (T1–T6) is contained in it, and GitHub marked it merged.
- Next:
  - the owner's L7 playtest and GPU consent batch, before FOW-03 and PERF-15 close;
  - a quiet-machine `jmhCompare` on `main`;
  - the `ai_soak_reports.py` fix;
  - M8's minors as a follow-up claim.

## 2026-12-03 — M8: T12 · Maintainer review fixes (PR #66, `7da5fe10`) (dev/lev1pes/m8)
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

## 2026-12-03 — M8: Developer's self-review (moved from `## Review`, Nit 17d) (dev/lev1pes/m8)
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

## 2026-12-03 — M8: T10, T11, T12 and independent review complete (dev/lev1pes/m8)
- **M8 T10 · Fog-fair observed AI scouting and balance (`AI-07` done)** — Added `MatchQueries.visibleCell`, `ScoutKnowledge.Target` accessors, `ComputerPlayer.topDifficulty()` (D-19 Hard-only `aiVision`), `AiMemory.SIZE = 39` (`STARTS_SCOUTED`, `SCOUT_UNIT`, `SCOUT_TARGET`), `ScoutManager`, building-memory destination aim (`Base.of` / `AiView.rememberedDestination`), and `ObservedAiTest`. Post-review cloud `:core:openingBalance` (`47001195931`, 1,000 fogged matches) PASS: `normal-easy` **176/200** (initial `46989555745`: 179/200), `hard-normal` **129/200**, openings `66 / 78 / 72`, starts `443 / 383`, 82.6% conquest, median 35:09, 0 failures.
- **M8 T11 · Multiplayer fog performance (`PERF-15` done)** — Added `VisionSystem` timing in `SystemTimes`, fog-edge oscillating combat squads in `MultiplayerScene` (`fogEdge`), 2v2 locked-team `CrowdSoak` + `SoakCosts.Fog` + `PerfVerdicts` fog JSON, `PerfTests.m8Fog` / `m8FogStress`, `tools/m8_perf_reports.py`, and `.github/workflows/perf.yml` `m8` job. Cloud `perf.yml(m8)` run `46995079543` (`ee0566b7`, AMD EPYC 7763, `ciFactor=1`, foreign CPU 2.65%) PASS on unchanged budgets A–E: A p50 1.14 ms / p99 4.17 ms (`aGrowth` 0.42x), B p95 3.51 ms, C p95 6.42 ms (2x stress 9.18 ms <= 50 ms), D p99 0.134 ms (`path_budget_d` 0.587 ms), E 6.8–8.5 KB/s; vision mean 76.9 us/tick (p50 73.0 / p95 112.9 us), re-tracking mean 41.4 us/tick (active p95 534.8 us, 4,821 refreshes), 12,140 targeted pairs (2.52/active refresh, max 72/tick); JMH speed ratio 2.084x across 30 benchmarks.
- **M8 T12 · Compatibility, L4 goldens, PERF-14 fog scene, demo chapter and full-ci (`FOW-02` done; `FOW-03` `in_progress` pending GPU consent/L7)** — Added `M8GoldensScenario`, `TeamFogChapter` (`team_fog`), and `exclusiveContent` for `maven.modrinth` in `mod/build.gradle` (fixing Maven Central HTTP 429 on `-Pcompat`). Cloud server compat (Lithium + ModernFix + FerriteCore, `46995115200`) PASS (4,355/4,355, 8m 18s). L4 `m8_goldens` Vanilla (`46995089140`) and Sodium + Iris (`46996611983`) PASS (`sharedVisibleCells: 82`, `ghostCount: 2`, `trailExploredCells: 141`), all 8 PNGs inspected. L4 `rts_frame_shroud` Vanilla (`46993239968`) and Sodium + Iris (`46996622499`) completed all 5 windows cleanly on `llvmpipe` (`frameP50 55.2 / 72.3 ms`, `clientTickP50 1.77 / 1.50 ms`). Cloud `full-ci` (`47002322694` @ `f6e9b249`): `nightly` PASS (290/290 in 13m 3s); soak 20/20 pass step 7 with deterministic hash replay (1,080,000 ticks), while the evidence step (`tools/ai_soak_reports.py`) is red, inherited from `main`'s M10 rename (`twenty_seeds_of_the_mirrors_across_the_levels`; see `For the owner` item #5).
- **Independent review and fixes** — Independent read-only review of `786caf8f..93ffa636` found 3 P1 and 4 P2 issues; all resolved in `3a9de31e`, `f6e9b249`, `cbb07a3b` alongside resolving M10's `NightFactor` `AFTER-M8` marker. Post-review cloud `verify.yml` (`47003525904`) PASS: **4,358/4,358** tests, 0 skipped, 0 failed, L3 wall time **132.661 s** (<= 180 s budget) in 7m 34s. Merged `origin/main` (`718ed2e1`, zero conflicts).
- **Next:** Final cloud `verify.yml` on docs/merge HEAD, deferred formal claim PR and hand-in PR for owner review and L7 playtest acceptance.

## 2026-12-03 — M8: T9 complete (`FOW-05` done) (dev/lev1pes/m8)
- **M8 T9 · All-channel guards, backstops, audit and mock-player controls** — `FOW-05` done. Added `BodyEvents.onUnitSound` (`PlayLevelSoundEvent.AtEntity` backstop cancelling server `UnitEntity` sound broadcasts), restricted `InspectCommands.showPath` particles to the invoking operator `ServerPlayer`, fixed `HudMemory` to revoke cached HP entries when units leave sight (`HudMemoryFogTest`), added fog visibility guard to M9 `CaptureRule`, resolved M9 `AFTER-M8` item #9 by masking unexplored enemy tiles in `Replication.fogTerritory` to `TerritoryGrid.NEUTRAL` (with `TerritoryFeed.offer(..., checkDiff)` streaming newly explored tiles), completed the 22-S2C + 17-vanilla audit in `docs/design/m8-outbound-channels.md`, and added three mock-player positive/negative L3 GameTests in `FogTests`.
- Cloud `verify.yml` run `46919976010` (`75dbac20`, `ubuntu-24.04`) PASS in 7m 34s: 4,350/4,350 tests passed (0 skipped, 0 failed), including Spotless, ArchUnit, L2 `PayloadAudienceTest`/`FogChannelInventoryTest`, all 354 L3 GameTests, and all L5 server smoke/restart/arena/jar gates.
- **Next:** T10 fog-fair observed AI scouting, persisted start tracking and 200-seed Normal-vs-Easy balance gate (`AI-07`).

## 2026-12-02 — M8: T7, T8 complete and merged with M9/M10 (dev/lev1pes/m8)
- **M8 T7, T8 · Team vision, targeted re-tracking, building memory and persistence** — FOW-02, FOW-03 automated L0–L3/L5 gates green. Fixed `BuildingMemories` ordered clears (`TreeSet`), zero-boxing per-faction primitive digest for `@HotPath` `StateHasher`, pre-cap fog filtering in `ReplicationService` and `Replication`, `engine-surface.json` / `docs/04-architecture.md` payload inventory and `updatePlayer`-hook absence check.
- Merged `origin/main` @ `7cd8bcd9` (M9 territory/capture/garrison, M10 civilisations/PlayState/depth, `core-test-budget`). Added L3 GameTests in `FogTests` and updated pre-M8 tests for authoritative team vision and fail-closed `FogGate`.
- Full unfiltered `./gradlew verify` PASS in 7m 2s (3,203 core tests, all `:mod:test` and `:mod:archTest`, 351/351 L3 GameTests, all L5 server smoke/restart/arena/jar/harness gates green).

## 2026-12-01 — M8: Full M8 authorized after M7 delivery (dev/lev1pes/m8)
- Fetched main c138b66e and verified it is the merge of PR #34. Created a separate runtime branch from the tested foundations; merged main at 5bdad5c9. Resolved only the KB index conflict by retaining both sets of entries.
- The operator waived a preliminary claim and requested all M8 work.

## 2026-12-01 — M8: Resume and verify the foundation contracts on delivered M6 (dev/lev1pes/m8-foundations)
- Continued the assigned T1–T6 work after M7's reviewed corrections were verified and handed back. Merged main e18bcddb as 96f5a597 without conflicts or rewriting published history; M6 is delivered, while M7 runtime integration remains a future claim.
- Independent review found mutable read-time scouting evidence, same-tick resurrection of cleared building memory, overbroad enemy DETAIL access, and a stale M6 payload inventory. The local red regression run failed those exact three behavioral/audit cases (12 core tests, two failures; one inventory test, one failure), before production corrections.
- Captured scouting starts by value, preserved same-watermark clear handles through the standalone codec, kept DETAIL owner/explicit-observer-only, and updated the exact inventory to 14 S2C and eight C2S registrations. No runtime sender, tracker, live save schema or state hash was changed. Cross-review of both slices found no remaining defects.
- Targeted green verification: 23 core and one mod test, zero failures/errors/skips. Unfiltered verifyFast passes in 3m18s with 1,921 core cases plus architecture/jar/fixture gates; no new warnings. Full unfiltered verify then passes in 5m50s, with 2,194 core and 405 mod canonical cases, all zero failures/errors/skips. Expected negative guard fixtures fail only inside their dedicated successful harness selftests; all main guards and smoke/restart/arena/jar markers pass.
- One bounded local L4 smoke passes in 37s, ok=true, 1280x720, focused window, all five units visible. Personally inspected smoke-20/40/60 raw PNGs and all three 640x360 candidates. No approved Windows/NVIDIA goldens exist; preserve the [three inspected candidates and result](../media/m8/foundations-2026-12-01/) without promoting them. No second client run, timeout change or visual feature change was needed.
- T5/T6 are complete and the bounded claim is ready for independent review. Roadmap: 245 cards, zero problems. Claims: one inherited main M6 delivery-status error; no M8 claim error. The four runtime cards stay in_progress and PERF-15 stays specified. No live fog/AI/save integration, multiplayer performance or full-card acceptance is inferred.
- Opened completed hand-in [PR #61](https://github.com/o-e-lytvynskyi/strategos/pull/61) after local gates passed. Automatic Verify [46602925798](https://github.com/o-e-lytvynskyi/strategos/actions/runs/46602925798) on `6699c80b` passes 2,599 cases with zero failures/errors/skips; dependency review passes. The following record-only commit adds the PR/CI links without changing the verified runtime/test/build source.
- Automatic approval review declined pre-hand-in manual CI under the project's local-until-hand-in policy. The safe authorized path is local verification, followed by the finished hand-in. No unauthorized dispatch or helper copy ran.

## 2026-10-30 — M8: synchronize with current main (dev/lev1pes/m8-foundations)
- Merged origin/main at 8111c0a without conflicts; upstream save/reload and performance-validity changes are included. No additional M8 implementation task is claimed or completed by this synchronization.
- Claims check: 14 claims, zero problems. Roadmap check: 245 cards, zero problems. verifyFast passed in 4m 28s; log: build/branch-refresh-verifyFast.log. Full verify and runtime/performance gates were not rerun for this branch synchronization; T5/T6 remain unfinished.

## 2026-10-29 — M8: Rebase onto current main (dev/lev1pes/m8-foundations)
- Rebased onto 134271f after main-save-reload, independently on main. Preserved fog foundations and all current main updates; resolved the KB index conflict by retaining its current performance entry and both fog/Windows entries.
- Main already replaces the old ProtectedBlockIndex timing comparison with structural coverage; the earlier failed run remains historical evidence. Fresh verifyFast plus FogChannelInventoryTest and ProtectedBlockIndexTest pass in 2m28s: 1645 core tests and 3 targeted mod tests, zero failures/errors/skips. Claims: 13/0; roadmap: 245/0. Runtime/test/build trees equal the independently calculated main-plus-original-branch merge result. No full verify, slow/soak, JMH or client acceptance was rerun; T5/T6 completion is unchanged.

## 2026-10-28 — M8: owner-requested M8 dependency assessment and claim (dev/lev1pes/m8-foundations)
- No active M8 assignment or competing claim PR exists in the freshly fetched registry/open PRs. Main is bb800d0; open PRs #29/#30 remain separate work.
- M8's five cards are FOW-02, FOW-03, FOW-05, AI-07 and PERF-15. All currently say proposed and no M8 specification exists. The owner's session instruction authorizes the independent phase; it does not erase prerequisites or final acceptance.
- Existing usable seams: core sim.replicate.Visibility, ReplicationService and the single NetGateway/Audience sender. M6 specifies sim.vision.VisionGrid and VisibilityIndex, so this phase uses contracts rather than a competing solo-fog implementation.
- Claim changes only docs/claims.md and this branch file. No production, test, workflow, owner record or roadmap status edits before assignment merge.

## 2026-10-28 — M8: implementation session (dev/lev1pes/m8-foundations)
- Claim PR #31 merged; fast-forwarded the dedicated worktree to main 3c1f430. New specification preserves every card criterion and separates assigned T1–T6 from future T7–T12 integration. No runtime wiring or prerequisite implementation is claimed.
- Initial sandboxed Gradle startup could not open the global wrapper lock; rerun with the required cache access. This was environment setup, not a failed test.
- T1 complete: all five cards specified; full T1–T12 plan and acceptance/dependency matrix; only T1–T6 assigned. No production or test source changes. Owner requested stopping after T1 and resuming with T2 the next day; no hand-in PR for unfinished foundations.
- Verification: verifyFast 2m 49s; roadmap 245/0 problems; claims 7/0; full serial verify 6m 8s, 1,310 core + 95 mod + 212 GameTests, zero failures/errors/skips. Smoke, restart and both arena markers ok. git diff --check clean.
- Initial default parallel verify failed in 3m 12s at existing ProtectedBlockIndexTest.aLookupCostsTheSameAtAnySize: 269.1ns versus 54.1ns, ratio 4.977 against <3. Saved the original XML as build/m8-t1-first-protected-block.xml. One isolated diagnostic passed in 18s; full verify --max-workers=1 then passed. Preserve both outcomes: variability is established, its cause is not. No test, threshold or baseline changed.
- Local logs: build/m8-baseline.log, build/m8-t1-verify.log, build/m8-t1-protected-confirm.log and build/m8-t1-serial-verify.log. These are ignored evidence, not repository artifacts.

## 2026-10-28 — M8: resumed T2 (dev/lev1pes/m8-foundations)
- Owner resumed assigned T2–T6. Fresh main remains 3c1f430; registry still assigns this phase to lev1pes, no competing M8 PR. Latest main workflow list includes the historical perf failure 40176248614 already repaired by merged #21; no new failure is inferred.
- Baseline verifyFast passes in 31s. New TeamVisionTest first failed all four behavior tests against the deliberately denying implementation (14s); implementation unions direct authorized views and the existing ReplicationService now exercises the contract in L1.
- AFTER-M6 in TeamVision: adapt VisibilityIndex/cell queries. AFTER-M7: frozen diplomacy, persistent received exploration and materialized O(1) tracking views. The runtime is unchanged; FOW-02 is in_progress, not complete.

- T2 final gates: verifyFast 2m 5s; full serial verify 7m 37s; 1,314 core + 95 mod + 212 GameTests, zero failures/errors/skips. No new compiler findings. Existing threshold/baseline files unchanged.

## 2026-10-28 — M8: T3 building memory (dev/lev1pes/m8-foundations)
- Six L1 tests, initially three expected failures against the incomplete empty-site implementation (14s). Immutable snapshots hold stable TemplateId, full generation-bearing building handle, observed owner/placement/health and time; absent hidden buildings do not update memory.
- Source inspection found valid negative signed handles (Handle uses 20 index + 12 generation bits). Correct the specification's sign restriction: validate generation and building index instead. Pin a generation-2048 round trip and independent reused-generation identity.
- Persist a monotonic event watermark, including removal and unknown empty-site events, so old queued observations cannot resurrect a cleared mirage after save/load. No MatchSnapshot/schema change or live persistence integration.
- AFTER-M6/M7 in BuildingMemory: match/viewer-scoped save/hash adapters, recipient authorization and positive remembered-footprint emptiness. Full FOW-03 remains in_progress.

- T3 final gates: verifyFast 2m 26s; full serial verify 8m 58s; 1,320 core + 95 mod + 212 GameTests, zero failures/errors/skips. No new compiler findings or existing codec/threshold/baseline changes.

## 2026-10-28 — M8: T4 channel decisions and audit (dev/lev1pes/m8-foundations)
- Five L1 tests, initially four expected failures against the denying stub (18s). Outside-match recipients and unknown/null channels deny; observers/owners have explicit controls; enemy commanders stay hidden; allied bodies use direct sharing; destination sight permits only projectile FX and memory permits only mirages. Scoreboard membership is always forbidden. Exhaustive switch has no default permission for future channels.
- Audited 13 registered S2C payloads, all seven C2S exclusions and vanilla/semantic routes. Current SeesCell broadcasts, live building/deposit frames, page-batched FX and operator debug particles need real guards after M6/M7. Public WAVE telegraph is intentional under merged M6 spec §1.6 row 17.
- New L2 FogChannelInventoryTest compares real ModPayloads with unique documented rows; existing PayloadAudienceTest still checks unknown-type refusal and declared audiences. Add the audit file as a test input so documentation edits invalidate the Gradle test result. No sender, transport or runtime guard changes.
- AFTER-M5/M6/M7 remain in FogAudience and the audit. Full FOW-05 is in_progress; packet controls wait for integration.

- T4 verifyFast + targeted L2 audience/inventory tests pass in 3m 8s (five new L1 cases, four targeted L2 tests). Existing L4 smoke passes in 49s with ok=true; inspected smoke-20/40/60 PNGs: normal scene and all five units. No Windows/NVIDIA goldens exist, so comparison produced candidates only; no golden changed. Initial invocation failed before opening a window because PowerShell split the unquoted dotted -P argument; corrected by quoting it, preserving both logs.

- T4 final serial verify passes in 7m 1s: 1,325 core + 96 mod + 212 GameTests, zero failures/errors/skips. Supporting test metadata adds only the audit input file; no task, threshold, timeout or sender is weakened.

## 2026-10-28 — M8: T5 observed AI/scouting input (dev/lev1pes/m8-foundations)
- Four L1 tests, initially two expected failures against an unfiltered/non-expiring capture (14s). Filter own/allied/hidden candidates using explicit enemy and visibility queries; retain only public Target fields, never UnitView.target/private orders. Targets expire outside their captured tick.
- Keep immutable building memory separate from current unit targets and public starts in map order. Defensive copies, duplicate-handle and nonfinite-start checks, future-memory rejection and private-order noninterference are pinned. This is knowledge preparation, not a new controller or evidence of five-minute scouting/200-match balance acceptance.
- AFTER-M6/M7 in ScoutKnowledge: authoritative AI-18 observations, ordinary validated commands, diplomacy and viewer-scoped building memories. AI-07 remains in_progress until T10 integration.

## 2026-10-28 — M8: T5 verification blocker and T6 preparation (dev/lev1pes/m8-foundations)
- T5 verifyFast passes in 1m 47s; all 19 new L1 tests are green, as is the new L2 audit. Full serial verify failed in 7m 21s: ProtectedBlockIndexTest.aLookupCostsTheSameAtAnySize measured 88.6ns/27.5ns = 3.219218 against unchanged <3. Other 1,329 core, 95 remaining mod and 212 GameTests pass. Original XML retained as build/m8-t5-protected-failure.xml; full log build/m8-t5-verify.log.
- The protected-index production and test sources are byte-for-byte unchanged from main (git diff is empty). One unchanged isolated diagnostic passes in 19s; this confirms variability, not a repair. CPU context collected over that later 20.05s window: six logical CPUs, system busy 0.7196, Java CPU fractions total about 0.4497; remaining work includes the profiler and other processes. This is not the missing original failure window and does not retroactively invalidate it. Preserve build/m8-t5-protected-confirm.log and build/m8-t5-protected-context.json.
- Read-only fastutil 8.5.12 probe audit: stride-4 probes cover z modulo 4 == 0 only. That subset averages 1.26855 key probes versus 1.29028 across all keys, so this asymmetry does not explain the high large/small timing ratio. Diagnostic source stays in ignored build/IndexProbeAudit.java. No gate or fixture was changed.
- Prepared T6 API/KB notes, reviewed all four production classes (87/134/70/91 lines; no new Minecraft imports, TODOs, suppressions or mutable static collections). Runtime fog/AI, MatchSnapshot, hashes, tracking and network senders remain untouched. Fresh origin/main is still 3c1f430. All AFTER dependencies remain explicit.
- T5/T6 are not marked done and no hand-in PR is opened while the full gate is red. This is a WIP checkpoint; investigate/fix the pre-existing test only after the owner clarifies assignment scope, keeping the limit and workload intact.

## 2026-12-02 — maintainer: M9, M10 and core-test-budget merge records (#58, #60, #64)

- M9 Territory, capture and defence, [PR #58](https://github.com/o-e-lytvynskyi/strategos/pull/58): 21 tasks, all ten cards done; T21 (2026-12-01) took M7: real teams for `Allies`, M7's authority in M9's rules, wire ids 33–35; `verify` and `verifySlow` green, the AI soak's seeds 1–16 on M9 and 1–20 on M10's merge, every journal replaying to its hash;
- M10 Civilisations foundation and depth, [PR #60](https://github.com/o-e-lytvynskyi/strategos/pull/60): 34 tasks; T32 (2026-12-01) took M9 and M7: wire ids 36–40, the play codec in two groups, the lobby's setup length-prefixed; `verify verifySlow`, `openingBalance` and the two-shard AI soak green; three JMH benchmarks without a verdict (foreign load);
- core-test-budget, [PR #64](https://github.com/o-e-lytvynskyi/strategos/pull/64): thirteen whole-match and scene core tests moved to `slowTest`; `:core:test` 162 s → 61 s locally; CI's `verify` green again (8 min 2 s);
- all three merged by the owner on 2026-12-02, without a separate maintainer review; these records are folded by the developing session on the owner's word («закрой задачи официально, сделай мр»);
- the branch files' 9 log entries follow, newest first.

## 2026-12-02 — core-test-budget T1 (dev/o-e-lytvynskyi/core-test-budget)

- **T1 · the heavy core tests to `slowTest`** — `:core:test` took 162 s locally (456 classes, one fork) and passed its 5-minute timeout on CI's two cores since M10 (PR #60's `verify`). Thirteen classes playing whole headless matches or perf scenes (AI-04, AI-08, AI-09, AI-18, CIV-05, MATCH-04, QA-11, QA-12, PERF-06, -09, -16, -17), 107 s of the 160, are tagged `slow` at class level: `:core:test` 61 s, `:core:slowTest` 402 s (20-minute timeout); `slowTest` now gets `strategos.repoRoot`, which three of the scenes read. Gates: `verify` green but for the moved scenes' missing property, fixed and `slowTest` rerun green; 348 + 1 GameTests. The Done gate changes: those tests run in `verifySlow`, not `verify` (docs/05-testing.md).
- **Next:** hand in; CI's `verify` on the pull request.

## 2026-12-01 — M9 T21 (after M7) (dev/o-e-lytvynskyi/m9)

- **M9 T21 · after M7: real teams** — M7 merged into `main` (c138b66e) after the hand-in; merged it here, 25 files in conflict. M7's `SetControl` took wire id 32, so `Capture`, `UpgradeBuilding` and `PlaceWall` are 33–35 (spec §1.6 row 28); `MatchSnapshot.Play` holds M9's four lists and M7's diplomacy and presentation (16 fields). `MatchState.allies()` is an adapter over the match's `DiplomacyState`; setting or restoring the teams calls `gates().touch()`; the tests' `setAllies` went (`KernelAccess.teams` sets real locked teams). M9's rules and client checks ask M7's authority (row 29). New tests: `walltests.gate_passes_a_real_ally`, `CaptureOrderTest.anAllysBuildingIsRefusedInARealTeamMatch`. Two of main's tests met M9: `CivilisationArtTest` (the sentry tower takes the Roman masonry, the palisade stays wood) and `CoopCommandAuthorityTest`'s house (moved into its faction's land: TERR-02). Gates: `verify` and `verifySlow` green (338 + 29 GameTests); `verifySoak` stopped at its 4-hour task limit after seeds 1–16, every one conquered at 27.9–43.0 game minutes with its journal replaying to its hash. Not a slowdown of the merge: seed 1 took 21.5 min of wall time before it (fdc2c38, alone) and 22.0 after; 20 seeds at 12–15 min each do not fit 4 hours unsharded. Seeds 17–20 run with M10's sharded soak, which holds all of M9. All AFTER-M7 markers are gone.
- **Next:** M10's merge of this branch and its gate.

## 2026-12-01 — M10 T32 (after M7) (dev/o-e-lytvynskyi/m10)

- **M10 T32 · after M7** — M7 merged into `main` after the hand-in; M9 took it first (M9 T21) and M10 merged M9: 31 files in conflict. M10's commands moved to wire ids 36–40 after M7's `SetControl` (32) and M9's 33–35; the golden journals were rebaselined for their command table (journals carry it). `MatchSnapshot.Play` has seventeen components, so its codec groups M7's diplomacy and presentation in one map codec; the saved JSON is unchanged and the schema stays M7's 8 (spec §1.6 row 34). `MatchJoin` carries M7's authority, then M10's civilisations, both appended. M10's code asks M7's authority (row 35): ability target filters follow the teams, the AI's allied centres use the civilisation's centre class, the client's guard target may be an ally's, the hotkeys and the placement preview read the primary faction. Two merges of behaviour: `CombatSystem` keeps M10's allocation-free loop with M7's team-damage filter; Escape drops a standing-order target first, else leaves the screen as M7's does. Found by the gate: M7's lobby embeds M10's `SkirmishSetup`, whose civilisations and day-and-night are appended to its end, so the lobby now carries it length-prefixed; the client mixins are listed by full name in the engine inventory; the temple takes the Roman masonry. Gates so far: `verifyFast` green (3,192 core tests); `:core:openingBalance` every criterion holds (8 min 26 s); `verify verifySlow` green but for the lobby and inventory tests fixed after it (348 + 30 GameTests); `jmhCompare` invalid on foreign load (9.97 % on `CrossingBench.cross512`), rerun overnight. The commits e1061b5a, ded981b0 and a944f525 say "T31" by mistake: they are T32.
- **M10 T32 · the overnight gates** — `verify verifySlow` green, 5 min 48 s (348 + 30 GameTests; the one failure is `selftests.two_of_three`, the retry self-test). The AI soak in two shards, seeds 1–10 (1 h 33 min) and 11–20 (1 h 36 min): every seed's journal replays to its hash; hard mirrors conquer at 18.9–30.1 min, normal at 26.8–35.0 min with seeds 5 and 12 at the 45-minute limit, every easy mirror at the limit (the known flag, "For the owner" 8). This covers M9 T21's seeds 17–20 on the merged code. `jmhCompare`: no regression, no allocation finding; three benchmarks (`ShotBench.volley60` collateral and miss, `TerrainEditBench.rebuildOnePage`) invalid on foreign load 11–12 % (the window server with the screen on), to rerun on a quiet machine: `./gradlew :core:jmh :core:jmhCompare`.
- **Next:** none ready; the review of PR #60.

## 2026-11-27 — M10 T29–T31 (dev/o-e-lytvynskyi/m10)

- **M10 T31 · The close** — the health check (classes over 800 lines: `BuiltinTemplates` 1,298, `RtsHud` 847, `QueriesImpl` 810, `MatchState` 811; no new TODO; ArchUnit's rules unchanged since aec0d46; one new marker, `AFTER-M8` in `NightFactor`), the results in spec §10 with six follow-ups, the hand-in in [PR #60](https://github.com/o-e-lytvynskyi/strategos/pull/60) with the milestone report. `roadmap.py check` 0 problems; M10 19 cards: 17 done, 2 deferred.
- **M10 T30 · The consent batch** — TECH-05, CMB-11, UI-17, CAM-06 and MATCH-16 **done**; all 17 active cards done. Windows one at a time, announced, about 20 minutes in all. `m10_goldens` (the tree screen, insignia at 40 blocks, idle cycling twice, the orthographic view and the switch back, the night; each scene shot twice): the first runs failed on the night scene — the harness pinned the client's light to noon every tick, so the level's night (13,060 on the server) never reached the client (6,000); `ScenarioContext.worldLight()` releases the pin for a scene about the light and for the demo (spec §1.6 row 33). Every frame looked at and taken for macos and macos-sodium; reruns within 1e-5 on every frame (vanilla at most 1.3e-6, the night; Sodium at most 5.6e-9). Under Sodium and Iris the orthographic option alone is refused and, opted in, the view is drawn. PERF-14 on `rts_frame_veterans` (the battle scene with every unit ranked): vanilla medians of three runs frame p50/p99 5.07/10.27 ms, units 3.61, our drawing 0.12, client tick 0.997 ms of 1 (runs 1.004, 0.973, 0.997); Sodium 3.77/8.06, 2.96, 0.07, 0.855; the same scene without ranks read a client tick of 1.128 ms in its one run, so the tick's growth is not the insignia (an M11 follow-up); archived in `perf/client/m4pro.json`. `runClientSmokeJar` green (13 s); the demo `-Pdemo=m10` showed all nine chapters, none failed (6 min 20 s), and its night chapter, shot alone, goes dark. On the head before the windows: `:core:openingBalance` every criterion holds (818 of 1000 by conquest, median 34:49 — as on T26; 8.3 min) and `:core:balanceMatrix` flags nothing (Normal 104/86 and Hard 89/103 by start slot of 200; 3.8 min). Frames in `docs/media/m10/`.
- **M10 T29 · The close's long runs** — QA-16 **done**. Two chains in the long-run worktree. On T28 (ec90298a): `verify verifySlow verifySoak` green (3 h 10 min); `jmhCompare` red only on `volley60{preferred}` against the old row, green against the approved 6.636; the perf batch passed every scene but `crowd_soak_600`, which gave up one order of 18,437, and `walk_600`, invalid (a 0.35-s window in which the CPU counters did not advance). The give-up was a step refused at a corner the leg check had passed (spec §1.6 row 32): `MotionMoves.tryMove` walks such a step through the column its leg crosses first, at corners whose sides both link; a wall's corner stays refused (the broad version broke `head_on_groups_through_gap`, 1.01 against 1.0, and two golden journals). `RampCornerTest`; the scene's journal replayed with the fix: no order given up, the highest net count 400. On the fix (25b942cb's code): `verify verifySlow verifySoak` green, 3 h 02 min (the aisoak's 20 matches across the levels: 10 by conquest in 19.6–42.5 minutes, 10 to the limit, 872,830 ticks, every journal replayed to its hash); `jmhCompare` green (`volley60` 6.774 µs/op); the perf batch's 27 scenes pass, foreign load at most 2.6 % — `crowd_soak_600` gives up none (most stuck 220 ticks), `walk_600` valid, `m_10_soak` A p50/p99 1.58/8.58 ms, C p95 9.05, `m_10_stress` C p95 12.09, `mvp_soak` A 0.73/6.14 — and the batch hit its 180-minute watchdog before `battle_soak`, which passed alone on the same code (304 units, A p50/p99 1.27/3.15 ms, C p95 6.0 ms, foreign load 2.1 %). The watchdog is 210 minutes now.

## 2026-11-26 — M10 T16–T28, T25b (dev/o-e-lytvynskyi/m10)

- **M10 T25b · City as a capability** — AI-09 **done** (the owner's option (a)). The depth path learned to save for a big price (spec §1.6 row 31): the phase's price is the reserve as soon as it heads the plan, no spend takes a resource of it below its amount above the army floor, blocked build steps are skipped and caught up, gatherers follow the lack; three T25a review fixes (a hold expires, a march measures from the soldiers it orders, a veteran walking home stays resting). `AiCityTest` against an opponent that never attacks: City in 11 of 12 seeds (26–32 min), tier 2 in 10, tier 3 in 9, healers and formations in 12, charges in 9 (78 s in `slowTest`). The shipped AI is unchanged: the opening balance at `-Pseeds=4` equals HEAD's. Unopposed, the first attempts reached City in 0, 1, 0 and 7 of 12: iron (about 1,065 a start before expansion) went elsewhere first.
- **M10 T28 · The demo chapters** — nine chapters in the group `m10` (`-Pdemo=m10`), each run headless on the fake stage in `DemoScriptsTest` and checked by its end state: `city` (a house outside the border refused, Town and City, the same house then built), `tree` (Phalanx researched, its exclusive partner refused), `healers` (a temple's healer and its garrison heal a hurt squad), `veterans` (a survivor ranks up), `formations` (box, then line; one member leaves, eleven re-slot), `patrol` (a patrol engages and resumes; two guards defend a worker), `hunt` (horsemen hunt a boar and bring the carcass home; a kill's loot in a caption), `charge` (the ability and its cooldown), `night` (day and night on, dusk and night). verify 1 min 18 s. The window run is the consent batch's (T30).
- **M10 T27 · The perf gate** — PERF-17 **done**, ECO-10 **done**. `M10Scene` (four Hard factions on MAP-02, a formation of 40 each re-ordered every 10 ticks, two wild-boar herds a quadrant, `charge` every 600 ticks, Town and City researched) in `perftests.m_10_soak` (18,000 ticks) and `m_10_stress` (2×, 6,000 ticks); the reports add `systems.formation`, `fauna`, `ability`, the formed fraction and the scene's counts. Soak: 435 units, A p50 1.92 ms, A p99 8.99, B p95 5.44, C p95 10.33, D p99 0.32, E 7.6 KB/s; stress: 1,088 units, C p95 13.4 ms; formations p95 31 µs a tick, fauna 4.5, abilities 11.2 (`perf/m10-m4pro.json`). The combat path: a dying-this-tick bitset replaces the attacker's max-health read, the death pass allocates no rows, `CombatSystemTest` (mutual kill, self-hit, row and bitset growth, no carry-over); the cost of `volley60` is the ranks' own (row 30) — 6.636 µs/op, proposed. The fauna timer reads the clock per run of Gaia units, not per animal (`FaunaTimerTest`). Gates: verify + verifySlow 5 min 11 s; `jmhCompare` red only on `volley60{preferred}`.
- **M10 T26 · Three causes of stalled walkers in long matches** (found by the matrix's 90-minute easy matches; each with a test that failed first): the AI's base became a captured centre on the enemy's start, so its waves marched onto that footprint (`Base.homeCentre`, the finished centre nearest the own start; BaseTest); the net-progress backstop restarted its count only after 8 blocks, while the invariant restarts on any nearer distance, so it ran out up to 276 ticks late (`StuckLadder.net` now keeps the best squared distance and its target, hashed while it runs, saved as optional snapshot fields); a new order to the same place restarted the count (an AI alternating Burn and Capture). A landing tick counts but never fails an order, so Arrived and a failure never meet in one tick. The golden journals were rebaselined for the hash only: a per-tick digest of every unit's motion, AI state, order and health, replayed on the old and the new code, was identical on all 3,140 ticks of the five goldens. Gates: verify + verifySlow 5 min 2 s; `:core:openingBalance` every criterion holds, no exception (818 of 1000 by conquest, median 34:49, 8 min 46 s); `:core:balanceMatrix -Pseeds=60` no exception (it exits 1 on the easy mirror's known flag, "For the owner" 8). `jmhCompare` follows with T27, which also touches the hot path.
- **M10 T26 · The balance matrix** — QA-16 in progress (its 20-seed L3 run is the close's `verifySoak`). `:core:balanceMatrix` (`BalanceMatrix`, on OpeningBalance's runner, whose output is byte-for-byte unchanged at `-Pseeds=2`): every ordered civilisation pair × easy, normal, hard — today the three mirrors — 200 seeds of whole matches up to 90 minutes; wins per side and start slot, unfinished matches, lengths, Town and City times; a pairing outside 40–60 % of the seeds (80–120 of 200) per start slot in a mirror, per side otherwise, is flagged and the run exits 1; the report lists the balance sheet's rows changed since the previous run. `BalanceMatrixTest`: the pairings for one and two civilisations, the band's edges, reproduction from seeds, the sheet diff. The aisoak samples rotate the levels (`twentySeedsOfTheMirrorsAcrossTheLevels`; 3 seeds passed in 27 min, each replayed to its hash). The full matrix: 600 matches in 8 min; normal 104/87 by start slot, hard 90/100 — inside the band; the easy mirror is flagged (16/21: 163 of 200 end by no conquest in 90 minutes), and 18 easy matches raised "WALKING without progress" past minute 45 — a defect QA-12's 45-minute matches never reached, fixed next. Nobody reaches City (the `depth` block is off, "For the owner" 7).
- **M10 T25a · The AI's machinery for the new content, and what its matches found** — AI-09 in progress (City in contested matches and `AiCityTest` are T25b's; spec §1.6 row 29). The script's optional `depth` block: the tree in order from a minute with its holds, healers kept behind the army, veterans retreating first, `charge` on the approach, formation marches, workers growing with the phase (`Depth`, `TechManager`, `HealerManager`, `Charge`, `March`), each with its L1 test (TechManagerTest, HealerManagerTest, VeteransTest, ChargeTest, MarchTest, NoDepthTest, DepthWorkersTest, each checked by breaking its rule); the shipped script leaves the block out until T25b and gains a tower and a temple after Town. City 600/700/350/250, the temple 150 wood and 100 stone, the small quarry 2,000. The L3 sample (two Normal players to Town, 11.8 min, journal replayed in the test and exported) in the slow batch `ai_sample`. Six defects the matches exposed, each with a test that failed first: a storehouse on a gatherer's work slot (`SiteFinder`, AiStorehouseSlotTest), a formation slot left stale when the layout shrank (`Marching.arrived`), a capture walking on to a fallen building (`Capturing.arrived`), a standing formation's member that never reaches its place (leaves after 200 ticks), a boxed-in unit's stuck count zeroed on every re-request (`MotionMoves.passedLast`, StuckLadderTest), and stone workers sent 340 blocks across the map while their near slots stayed claimed (`EconomyManager.FAR_NODE`, FarNodeTest; DifficultyTest's seed 3 never reached Town — HEAD passed by placement luck). A diagnosis of 100 matches found why City and a decisive late game clash (row 29), which T25b answers. Gates: verify + verifySlow 5 min 23 s (core:test from an identical verifyFast run, 2 min 27 s), `:core:openingBalance` every criterion holds — conquest 814 of 1000, median 34:47, rush 75 and 74 of 200, boom 69, hard 154, normal 170, no exception (8 min 37 s); `jmhCompare` red only on the known `ShotBench.volley60{preferred}` (6.555 µs/op, item 6, T27); `SpatialBench.rebuild1000` read 5.839 right after the balance run and 4.805 on a quiet rerun (baseline 4.773).
- **M10 T24 · Day and night** — MATCH-16 in progress (night goldens are the consent batch's). `PlayRules.dayNight` (off by default, in the setup screen, the command and RuleChange); `DayClock` and `NightFactor` (spec §1.6 row 28): night scales vision by 0.6 through a faction modifier refreshed at the boundaries, lights on buildings keep their radius; `MatchSky` drives the level's time for a lone match, a client tint (`NightTint`) when the level holds more matches; engine names verified (`ServerLevel#setDayTime` :455, `GameRules.RULE_DAYLIGHT` :65, `MinecraftServer#forceTimeSynchronization` :1103, the GUI layer API). The pre-TECH-01 reconstruction strips the new vision paths, including from the abstract bases, so that historical pin holds; the content version re-pinned (409a9f8e… → 079773f9…). Tests: `DayClockTest`, `NightVisionTest` 6, `LightSourceTest` 2, `NightReplayTest` 2, `DayNightWireTest` 3, `MatchSkyTest`, `NightTintTest`, the setup's size pin. No state hash, golden or replay changed with the rule off. `verify verifySlow` green, 4 min 57 s; `jmhCompare` red only on the known `volley60` row (6.755 µs/op).
- **M10 T23 · The orthographic view** — CAM-06 in progress (switching and Sodium/Iris are the consent batch's). `Orthographic` (core: the half height from the camera height and pitch, the matrix), `Mat4.orthographic`, `View.orthographic()`; client mixins on `GameRenderer#getProjectionMatrix` and `Frustum#offsetToFullyIncludeCameraCube` (names verified in the decompiled sources) under a second, client-only mixin config; `OrthoView` (the option, Ctrl+O, the render-mod rule, the fault fallback); the inventory lists both mixins (spec §1.6 row 27). Tests: `OrthoPickingTest` 4 (a grid of poses and cursors round-trips through the matrix within 1e-6; perspective picking unchanged), the inventory test. No state hash, golden or replay changed. `verify verifySlow` green, 4 min 38 s (two earlier runs were red from the worker's own overlapping builds and the arch rules, both fixed).
- **M10 T22 · Hotkeys** — UI-17 in progress (idle cycling on screen is the consent batch's). Fourteen new actions with default bindings (spec §1.6 row 26), modified bindings resolved before plain keys; `DeleteUnits` (wire 39) behind a two-press confirmation; garrison into the nearest admitting holder; back to work through the all clear; idle soldiers and workers skip units holding a standing order, which the server flags per own unit in `unit_summary` (a second trailing field; frames without one unchanged) — a guard whose charge died becomes idle again; camera bookmarks; the key reference generated from the bindings, its columns fitted to the screen. Tests: `HotkeyCoverageTest`, `KeyReferenceTest`, `IdleSoldiersTest`, `UnitRoleTest`, `CameraBookmarksTest`, `DeleteConfirmTest`, `HotkeyOrdersTest`, `DeleteUnitsTest`, `StandingReplicationTest`, the payload and wire pins. No state hash, golden or replay changed. `verify verifySlow` green, 4 min 49 s.
- **M10 T21 · Wild herds and hunting** — ECO-10 in progress (the L6 budget is T27's). The wild boar (Gaia, 150 meat, flees 16 blocks when hurt, never breeds); horsemen hunt (`Hunter`, 5 food/s, carry 20), workers gather a carcass slowly; a kill leaves a carcass node where the boar fell and sends its hunters to gather it; herds from an optional `MapManifest.herds`, four on `first_skirmish` (spec §1.6 row 25). The pre-TECH-01 reconstruction leaves the boar and the hunting additions out, so that historical pin holds; the content version re-pinned (303c703b… → 409a9f8e…). Tests: `HuntTest` 3, `FleeStanceTest` 2, `HerdTest` 4; count and index pins grown. No state hash, golden, replay, map test or opening balance moved with the herds on the map (the AI soak on that map runs at the close). `verify verifySlow :core:soak` green, 5 min; `:core:test` after the re-pin, 140 s.
- **M10 T20 · Patrol and guard** — ORD-07 **done**. `Patrol` (wire 36) loops its points with attack-move on every leg and resumes after a fight; `Guard` (wire 37) follows a friendly unit or building, engages what threatens it within its stance radius, leashes back and ends with its charge; per-order anchors saved and hashed only when present; card buttons and hotkeys O and G, a patrol and a guard targeting mode, Enter as a fixed confirm (spec §1.6 row 24). The rate limiter counts both (and FormationMove, uncovered before). Tests: `PatrolTest` 8, `GuardTest` 6, `GuardTransitionRows`, `StandingCardTest`, the wire pins, `ordertests.patrol_and_guard`; the inventory lists the two keys. No state hash, golden or replay changed. `verify verifySlow :core:soak` green from scratch, 317 s; `jmhCompare` red only on the known `volley60` row (6.653 µs/op).
- **M10 T19 · Formations in the game** — ORD-06 **done**. Card buttons (box, line) for two or more movable units and hotkeys M and U (F/L and X/C collided with vanilla keys; `DefaultKeysTest` caught both) arm a formation march; the next ground click sends `FormationMove` (REPLACE). Each of the viewer's own units carries its formation id in `unit_summary` (a trailing optional field, written only when some unit is formed), so Alt+click selects a member's whole visible formation and a plain click only the member. Tests: `FormationSelectTest` 7, `FormationCardTest` 6, `FormationReplicationTest`, the payload pins, `formationtests.march` (spearmen and archers through a wall gap, all arrive within a block of their slots, ranged behind). The engine-surface inventory lists the two new key mappings. No state hash, golden or replay changed. `verify verifySlow` green, 4 min 59 s.
- **M10 T18 · Formations in the core** — ORD-06 in progress (the march GameTest and click selection are T19). `FormationMove` (wire 38, box or line, REPLACE only); `FormationController` in a saved, hashed `FormationStore`: slots by class (melee front, ranged rear) assigned by sorted projection with handle tie-breaks, chosen only at creation and on a membership change; one route per formation searched by the path kernel with gates, on the most confined member's grid, re-searched from a partial end; the slowest member's speed; members in FORMATION_MARCHING/FORMATION_HOLDING steer to a place ahead and plan only when out of line of walk; gather, attack and attack-move dissolve it, an own order, stop, death or garrison removes a member and the rest re-slot, a formation of one dissolves. `Play.Depth` nests the M10 play sections (still flat in the save). Review round fixes: gates, the path budget, the re-plan grid, no mid-march state flips, no per-tick allocation. Measured: slot error max 0.78 block for 40 on terrain, under 0.8 through 90° turns; path searches 5.8 % of members per tick on the proving ground, none on flat ground. Tests: `FormationSlotTest`, `FormationSpeedTest`, `FormationBreakTest`, `FormationLeaveTest`, `FormationSnapshotTest`, `FormationRuleTest`, `FormationRouteTest`, `FormationMarchTest`, `FormationPathLoadTest`, the transition rows, the wire pins. No pinned hash, golden or replay changed. `verify verifySlow :core:soak` green, 5 min 1 s; `jmhCompare` red only on the known `volley60` row (6.616 µs/op), nothing new.
- **M10 T17 · The tree screen** — TECH-05 in progress (its goldens wait for the consent batch). `TokenLists.effective` (core.content, pure): a template's effective token list for a faction — base, civilisation bonuses, researched techs' TOKENS effects in the stat service's canonical order, superseded tiers dropped; the card's research, train and build lists and the phase panel read it, so Town's and City's tiers, `iron_weapons`, `chainmail` and City now appear (missing since M6); `CardLists` carries the card's list helpers (CommandCard 801 → 760 lines). `TechTreeModel` (states: researched, researching, available, needs phase/previous/buildings, locked by its pair, outside the roster) and the mod's `TechTreeScreen` (phases as columns, lines as rows, tooltips), opened by a "Tree" button on the phase panel or Y. Tests: `TechTreeModelTest`, `CommandCardEffectiveResearchTest` (client lists equal the server's `blockTokens` for six research states over every template and three lists). No state hash, golden or replay changed. `verify verifySlow` green, 4 min 52 s; `verify` after the split, 78 s.
- **M10 T16 · The technology set** — TECH-05 in progress. 32 technologies (22 new): five resource lines to three tiers (×1.2/×1.4/×1.6, carry +5/+10/+15; tier 2 Town, tier 3 City, each superseding the last), weapons and armour to three tiers (armour to vanilla's IRON and DIAMOND, weapons to diamond and netherite through `Look`), masonry 1–2, arrow slits, carpentry, two exclusive pairs (lumber or mining guild; phalanx or skirmish drill); researched at the storehouse, farmstead, barracks and arsenal; City's unlocks filled. `excludes` in `TechDef`, linted both ways, refused by `ResearchRules` (queued or researched), shown on the card as "Locked by …". Content mirrored and the version re-pinned (1a27f72e… → 303c703b…, this content only). Tests: `TechEffectsTest` (34, one generated case per technology), `TechPairsTest`, `techtests.economy/military/buildings`, the balance sheet's tiers, the view under 128 KB; count and list pins grown for the new techs. No state hash, golden or replay changed. `verify verifySlow` green, 296 s. Found: the card lists only base research lists, so phase-added techs never show (since M6) — first in T17.
- **Next:** T25b (spending that follows the stock, a mop-up that finds the last remnants, then the `depth` block on and `AiCityTest`).

## 2026-11-25 — M10 T1–T15 (dev/o-e-lytvynskyi/m10)

- **M10 T15 · The City phase** — TECH-04 **done**. `phase_city` (ordinal 2): researched at the civic centre once Town adds it; requires Town and three `Town`-class buildings (tower, arsenal and temple gain the token; no filter read it before); costs food 800, wood 900, stone 600, iron 400, 90 s (a step above Town); effects: the civic centre's territory radius ×1.3, building arrows +2 on the civic centre and the towers (named, so a structure without arrows gains none); `unlocks` empty until T16. The content version re-pinned (bb892438… → 1a27f72e…, this content only). Tests: `CityPhaseTest`, `CityTerritoryTest`, `phasetests.city_bonuses` (territory in the real level; arrows at L1 — a refinement in roadmap-changes §8). No state hash, golden or replay changed. `verify verifySlow` green, 293 s.
- **M10 T14 · Loot** — CMB-13 **done**. `Loot/resources` on six units and twelve buildings (soldiers five food and about a tenth of cost, the worker a twentieth, the ram and buildings a fifth, the civic centre 60 wood, 60 stone, 50 iron — from the behavioural notes); `Loot` pays the killer's faction (an enemy player faction; a building's kill pays its owner) at the death pass in handle order; the victim's carry moves to the killer as gathered; a new `looted` counter: granted + gathered + refunded + looted = stock + spent, saved and hashed only once a kill has paid (old saves load). The content version re-pinned (a1bfc575… → bb892438…, the Loot data only). Tests: `LootTest` 7, `LootPersistenceTest` 4, the invariant over five seeded fights, `loottests.kill_pays`. No state hash, golden or replay changed. `verify verifySlow :core:soak` green, 297 s. `jmhCompare`: only `ShotBench.volley60{preferred}`, now 6.828 µs/op (+22.5 %; +16.5 % after T12, the rest the death pass's loot) — recorded; the optimisation is planned first in T27 instead of a creeping baseline ("For the owner" 6).
- **M10 T13 · Healing** — CMB-12 **done**. The temple (a Town building: 3 HP/s garrison healing against the civic centre's 1, ten places, trains the healer; a placeholder blueprint) and the healer (Organic, no ranks, weak; a `heal` ability: range 12, 5 HP every 40 ticks, autocast on `most_wounded_ally`), from the behavioural notes in `docs/research/mechanics.md`; the picker `most_wounded_ally` (largest share lost, mendable, in range, ties by handle, allocation-free); the default civilisation's `temple` and `healer` roles; all mirrored in the built-in set. The content version re-pinned (f6f3bf00… → a1bfc575…, this content only). Tests: `HealRateTest` 3, `HealTargetTest` 4, `HealFilterTest` 3, the temple in `GarrisonHealTest`, `healtests.healer_heals`; count and list pins moved for two new templates. No state hash, golden or replay changed. `verify verifySlow` green (4 min 32 s with `:core:test` alone after the re-pin, 140 s). The procedure's blueprint command corrected (`-Pblueprints.update=true`; `-D` never reached the test JVM).
- **M10 T12 · Ranks** — CMB-11 in progress (the insignia golden waits for the consent batch). `PromotionDef` and its lint; `unit_soldier` with values, thresholds and three rank sets (spec §1.6 row 22); `ExperienceStore` and `Ranks` — experience per damage packet, ranks that replace each other, max HP keeping its ratio, re-applied at restore and content swap, saved and hashed only when present; `UnitRanked`; rank and experience in `unit_detail`, the rank in the spawn data and the body's synched data, pips drawn over the health bar. Review fixes: a dying attacker earns nothing and stays lethal through the rescale; negative experience refused on restore; the earned rank kept as state and clamped where it is shown. The content version re-pinned (b90547d7… → f6f3bf00…, the Promotion data only). Tests: `ExperienceTest` (15, through real packets), `RankModifiersTest`, `RankReplicationTest`, `PromotionLintTest`, the spawn-data and payload pins. No state hash, golden or replay changed; `BattleAtTheFordTest`'s seeds end at 12,351 and 44,410 ticks (60,224 before ranks). `verify verifySlow` green, 271 s. `jmhCompare`: `ShotBench.volley60{preferred}` 5.576 → 6.499 µs/op (+16.5 %, two optimisation rounds from +21.5 %) — the feature's own cost (two stat reads per hit); the row is proposed in `perf/baseline-m4pro.proposed.json` ("For the owner" 6).
- **M10 T11 · Abilities in the game** — UNIT-10 **done**. Command-card ability buttons from the template (icon, name, hotkey slot, cost, a cooldown sweep), a targeting mode for aimed abilities, a `none` ability fired at once (PUSH_FRONT, so a march goes on); `unit_detail` carries each ability's remaining cooldown (a trailing optional field, pinned); the horseman's `charge` (target none, cooldown 600, walk speed ×1.5 and melee hack ×1.2 for 100 ticks, no cost) in data and mirrored in the built-in set; provenance notes and a new Abilities section in the balance sheet. The template-set version re-pinned with the owner's approval (88d461f9… → b90547d7…, the only cause the charge); three tests updated for a built-in set that now has one ability (`AbilityLintTest` asserts exactly `charge`; the pre-TECH-01 reconstruction strips `Abilities`; the transition rows look the ability index up by id). Tests: `AbilityCardTest`, `AbilityCooldownReplicationTest`, payload pins, `abilitytests.charge`. No state hash, golden or replay changed. `verify verifySlow` green.
- **M10 T10 · Abilities in the core** — UNIT-10 in progress. `AbilityDef` in templates (target none/point/unit/area, range, radius, cooldown, cost, autocast with a picker, effects), linted; `UseAbility` (wire 35) with an ABILITY order that approaches and fires; `AbilityRules` (cooldown, range by edge gap, refusals, the cost paid once at firing); the closed `AbilityEffects` registry — damage, heal, apply_modifiers for N ticks (`TimedModifiers`), spawn, capture_strength, teleport; autocast every 10 ticks per idle unit (`self`, `nearest_enemy_in_range`); cooldowns and timed entries saved and hashed only when present; `AbilitySwap` keeps ability indices stable across content swaps and restores. One review round (index stability, spawn refusals before payment, heal and `on` targeting, queued uses, ON_COOLDOWN, allocation on the hot path). Tests: `AbilityValidationTest`, `AbilityEffectsTest`, `TimedModifiersTest`, `AbilitySnapshotTest`, `AutocastTest`, `AbilityLintTest`, `AbilitySwapTest`, the wire pins; the rate limiter counts `UseAbility` units. No pinned hash changed. `verify verifySlow` green, 5 min 1 s. `:core:jmh :core:jmhCompare` green on a quiet machine (551 s) — this also clears the comparison owed since T3/T5.
- **M10 T9b · The probe civilisation** — CIV-01 and CIV-05 **done**; ADR-0028 Accepted. `strategos:probe` in test resources only (`mod/src/gametest/resources/probe/`): a fixed cap of 60, direct delivery, self-building, no house or storehouse, citizen-soldier infantry by template inheritance, its own barracks, kit, bonus and AI script. `ProbeMatchesTest` (3 seeds × 8 min in `verify`, 8 s; 20 seeds × 20 min `slow`, 130 s; every journal replayed, four restored mid-match through the save codec), `AiProbeTest` (Town with no house, dropsite or builder), `ProbeFixtureTest`, `civtests.two_civilisations` (the default against the probe in the GameTest server). The probe needed no production edit but one, which it found: the AI read a building's static trainer list, now `MatchQueries.trains` (effective list and roster; `AiTrainsEffectiveTest`; hash-neutral). `verify verifySlow` green, 304 s; `:core:openingBalance` every criterion holds, summary identical (535 s).
- **M10 T9a · The AI's hints** — CIV-05 and AI-09 in progress. `AiHint` (needs housing, dropsites, builders) declared by each seam's rule (`hints()`, the variants clearing their own) and combined in `CivRules` at bind; `AiView.needs`. The managers branch on hints: no houses and a back-off at the cap without housing; no dropsite steps without drop-off (the farmstead stays, it reseeds fields); foundations placed with no crew without builders. The AI reads refusal facts from state, not notices (spec §1.6 rows 17–18). Tests: `AiHintsTest` 5 (each variant against the default AI, 3 seeds × 12 minutes, growing and never stalling; checked to fail without the change); `AiRolesTest`'s house setup moved to the default rules. No pinned hash or AI result changed; `:core:openingBalance` every criterion holds, summary identical (11.6 min). `verify verifySlow` green, 4 min 44 s.
- **M10 T8 · Roles and the vocabulary** — CIV-05 in progress. The AI's template-id constants became the faction's civilisation roles through `MatchQueries.role` and `AiView.civRole` (house, centre, siege, ranged, cavalry; the scripts' omitted `worker`/`soldier` resolve to the `worker`/`infantry` roles at use); a missing role skips its behaviour. Guards: `CivBoundaryArchTest` (the systems' packages do not depend on `CivId`/`CivDef`; no violation existed) and `TemplateIdLiteralTest` (no template-id literal in the core's rules or client outside the built-in set and migrations). Architecture §8.9 lists the engine's 18 class tokens with their readers. Tests: `AiRolesTest` 7. No pinned hash or AI result changed; `:core:openingBalance` 1,000 matches, every criterion holds, its summary identical to the previous run (8 min 57 s). `verify verifySlow` green, 5 min 2 s.
- **M10 T7 · Construction** — CIV-05 in progress. `ConstructionRule`: `onPlaced` (called where `PlaceBuildingRule` and `PlaceWallRule` create a foundation) and `progress` (asked by `Construction.step`); `default` is today's builder work, moved bit for bit; `self{rate}` commits the foundation at placement through `Construction.commit` (world writes, eviction) and adds a fixed work per tick with no builders, builders adding nothing; walls and gates alike; `EconomySystem` already steps every site. Tests: `ConstructionSelfTest` 6 (committed at placement, on time with no builders, walls and gates, a default faction beside it, replay and codec restore), `SeamDefaultsTest` +1, `RuleCatalogueTest` +1. No pinned hash changed. `verify verifySlow :core:soak` green, 275 s (an earlier run that overlapped another Gradle build in the same copy was red and was rerun alone, green).
- **M10 T6 · Population and delivery** — CIV-05 in progress. `PopulationRule` owns the cap and the population part of production's reservation with its refusal: `default` (today's housing + `base` under the match maximum, HOUSING_NEEDED) and `fixed{cap}` (no houses, a new POPULATION_CAP notice, wire code 8, "Population limit reached"); the cap's every reader (production, replication, the AI) asks it. `DeliveryRule`: Gathering's six entries into GATHER_RETURNING now go through one `turnHome`; `default` walks home, `direct` credits the carry as `gathered` where the gatherer stands (conservation holds). Tests: `PopulationFixedTest` 7, `DeliveryDirectTest` 4 (both replay and restore through the save codec to the live hashes), `SeamDefaultsTest` +2, `RuleCatalogueTest` +1. No pinned hash changed. `verify` 2 min 11 s; `verifySlow :core:soak` green, 3 min 46 s. `jmhCompare` still owed on a quiet machine (Gathering is per tick).
- **M10 T5 · The catalogue and the quiet seams** — CIV-05 in progress. `core.sim.civ`: `SeamKind`, `RuleFactory` (with `RuleParams`), `RuleCatalogue` (`DEFAULT` with a pinned id set, `with`, `problems`), `CivRules`; five seams with today's code moved behind them — `PhaseRule` (phase and `reached`, the only source: techs, requirements, replication and the client), `DefeatRule` (`holds`, the latch kept in `VictoryCheck`), `PlacementRule` (a parameter of the pure `PlacementRules`, server and client preview alike), `ResourceRule` (one `MatchState.canGather` for gathering, gather and slaughter commands, rallies and the AI), `UpkeepRule` (per faction per economy step); one centre class per civilisation (`FactionCivs.centreClass`) for defeat, placement and the AI; the catalogue threaded through create, restore, replay and swap; the lint in `ServerTemplates` reports and never throws. Two review rounds (the resource and phase seams were not yet the single source; lint could crash on wrong-shaped parameters; seam-less overloads removed). Tests: `RuleCatalogueTest`, `SeamDefaultsTest`, `SeamVariantsTest` (a test variant per seam, journaled replays, a negative control through the wrong catalogue, client parity for placement, walls and phases), `ViewerRulesTest`. No pinned hash changed. `verify verifySlow` green, 4 min 41 s. `jmhCompare`: T3's hash guard allocated an iterator (`ShotBench.hashActive300` 32 B/op), fixed; the last run had no allocation or regression failure, but six benchmarks were invalid for foreign CPU load (7.6–11.5 %, ADR-0026), so the comparison is not a pass yet — rerun on a quiet machine, at the latest in T29.
- **M10 T4 · Setup and start kits** — CIV-01 in progress. `SkirmishSetup.civs` (a trailing optional field, written only when one is not the default), per-slot civilisation buttons on the skirmish screen, `/strategos skirmish … civ=<id>[,<id>]`, unknown civilisations refused before the match is created, the computer's profile from its civilisation's `ai.profile`. Scenarios: a slot's `civ` and `kit`, an entry's `"civ": true`; a slot playing the civilisation it was written for emits its list as written, another civilisation's kit replaces the flagged entries in place, turned by the slot's yaw (spec §1.6 rows 12–13); `first_skirmish` flags its civilisation entries in both slots. Tests: `ScenarioKitTest` 7, `SkirmishSetupTest` +2, `SkirmishOptionsTest` +1, `SkirmishCivsTest` 4, the setup's size pin. No pinned hash changed. `verify verifySlow` green, 4 min 49 s.
- **M10 T3 · Binding, roster and bonuses** — CIV-01 in progress. `MatchConfig.civs` (optional, empty = the default for all, size = factions otherwise; `withRules` keeps it); `StateHasher` mixes the ids as strings only when a faction plays a non-default civilisation; `core.sim.civ.FactionCivs` binds each faction's `CivDef` and roster bitsets at start, restore and content swap, refusing a missing civilisation (`CivBindException`, turned into `MatchRefusedException` at start), and a swap that removes one in use; the roster rule in `Production.trains`, `Placing.listed`, `ResearchRules` and the command card, by the owner's faction (a captured building trains its new owner's roster; admin spawns bypass it); `CivBonuses` under `MIN_VALUE + 1`, re-derived at restore and swap; breakdowns name the civilisation; phase names per civilisation in the HUD; `match_join` gains the civilisation ids only when one is not the default; `CivId` at most 48 bytes. The review found a blocker — `setRules` rebuilt the config without `civs` — fixed, and the new test was checked to fail on the old code. Tests: `CivRosterTest` 6, `CivBonusBreakdownTest` 3, `DefaultCivCompatibilityTest` 4, `FactionCivsTest` 8, `CommandCardRosterTest` 4, `CivIdTest`, `NetGatewayCivsTest`, payload cases. No pinned hash changed. `verify verifySlow` green, 4 min 52 s.
- **M10 T2 · Civilisations as content** — CIV-01 in progress. `CivId`, `RawCiv`, `CivDef`, `CivRoles`, `StartKit`, `CivChecks`; `strategos/civs` read, compiled after templates and techs, linted (11 cases); `TemplateSet.civs()`; the default civilisation `strategos:default` ("Settlers") in `civs/default.json` and built in, 14 roles, today's first-skirmish civilisation entities as its kit. **The implied default:** a set whose civilisations are exactly the built-in default has no `$civs` entry, so no template-set version or pin changed; any other set carries `$civs` and the view a `+c` mark. Tests: `CivDefLoadTest` 7, `CivLintTest` 11, `CivSetVersionTest` 5, `TemplateSetViewTest` +6, `ShippedCivsTest` 5 (L2), payload size +1. `verify` green, 134 s.
- **M10 T1 · Health check moves** — M9 §10.4 items 1 and 3. `MatchState` 815 → 761 lines: the capture, gate, breach and territory state moved by moves only into `PlayState` (78 lines), reached by `MatchState.play()`; 34 files, callers renamed. New `RestoreEqualsLiveTest`: all 200 seeds of `m0-200` restored at tick 1,000 through the save codec and stepped 500 ticks beside the live match, and the proving-ground soak scene restored at 600 of 1,200, hashes equal at every tick; 8 s, so in `verify`; no divergence. `verify verifySlow` green, 275 s.
- **Next:** T2.

## 2026-11-25 — M10 spec (dev/o-e-lytvynskyi/m10)

- **M10 · spec** — [M10-civilisations-and-depth.md](../milestones/M10-civilisations-and-depth.md), 32 tasks; [ADR-0028](../adr/0028-civilisations-and-rule-seams.md) Proposed (civilisations as content, eight rule seams, a closed variant catalogue, a test-only probe civilisation); architecture §8.9; ADR-0010 and ADR-0021 amended. Cards: CIV-05 added; CIV-02 and ART-04 `deferred (M14)`; CIV-01, AI-09, QA-16, PERF-17 rewritten (spec §1.6); 17 cards `specified`; CIV-04 (M15) depends on CIV-05; D-03 needed by M14. `roadmap.py check` 246 cards, 0 problems; `verifyFast` green after the merge of M9. A reviewer pass on the spec and ADR found twelve points (placement seam in the pure `PlacementRules`, the centre as a class token, `DefeatRule.holds` with the latch, the commit at placement for self-building, a stateless direct delivery at `headHome`, one owner for the population reservation, the template view's SHA, kit mirroring, the wildcard roster, a source-id table, T9 split, T22 after T20); all applied.
- **Next:** T1.

## 2026-11-25 — M10 claim (dev/o-e-lytvynskyi/m10)

- **M10 · claim** — the owner's word above; assessment of unfinished work in the table; the core's readiness for civilisations that differ by rules was surveyed first (two read-only audits): the content model (templates with components, faction-scoped modifiers, data resources, phases as technologies) is ready for data differences; rules are match-wide (`MatchRules`) with no per-faction part, and the AI assumes houses, dropsites and builders — seams per rule are enough, no core rewrite.
- **Next:** the M10 spec once the claim merges.

## 2026-11-24 — M9 spec, T1–T20 (dev/o-e-lytvynskyi/m9)

- **M9 T20 · the close** — on the lazy slice hash: the unfiltered `:mod:runGameTestPerf` green, all 26 scenes, 2 h 36 min, foreign load at most 4.4 %; `territory_soak` A p50/p99 0.80/7.19 ms, C p95 7.96; `mvp_soak` 0.70/6.98 ms, C p95 7.27; `territory_stress` C p95 7.80, `mvp_stress` 9.05. `verify verifySlow verifySoak` green, 3 h 16 min: the AI soak's 20 matches end on the same ticks as on bade2c53 (18 by conquest, 856,314 ticks), every journal replays. T20 done; M9 handed in.
- **M9 T20 · the perf tail at the limit (spec §1.6 row 27)** — the second unfiltered `:mod:runGameTestPerf` (2 h 36 min, foreign load 2 %) held 24 of 26 scenes; `territory_soak` and `mvp_soak` broke budget A's p99 by about 2 % (10.19 and 10.22 ms; `mvp_soak` also its per-unit p95, 9637 against 9009 ns). JFR and a core-only tail diagnostic (per-system times of the slowest 1 % of ticks, hard against hard on MAP-02, 72,000 ticks, the same on `main`: no M9 growth) found the terrain rebuild every 20 ticks, each rebuilt page hashing its slice twice for nothing. `VoxelSlice` hashes on first use: the diagnostic's p99 2.48 → 1.90 ms, the rebuild's share of the slow ticks 1.85 → 0.69 ms; `TerrainEditBench.rebuildOnePage` 186 µs; `verify` 2 min 8 s, `:core:jmh :core:jmhCompare` green. The full batch runs again on the fix.
- **M9 T20 · the cumulative perf batch and the client smoke** — the unfiltered `:mod:runGameTestPerf` ran 25 of 26 scenes without a failure in 148 minutes and was stopped by the task's 150-minute timeout in `perf_battle`; the timeout is now 180 (a Decisions line). `perf_battle` and `perf_battle_stress` alone passed their tests but were INVALID (foreign CPU load 9.8–10.1 % above 7.5 %: the machine was in use); the full batch reruns on a quiet machine. `runClientSmokeJar` green (the title screen, no dev class loaded).
- **M9 T18 · the AI soak, green** — `:mod:runGameTestSoak` on bade2c53 (worktree, unsharded, 3 h 12 min): 20 matches, 18 by conquest at 27.9–43.5 min, seeds 7 and 8 at the 45-minute limit, 856,314 game ticks, every journal replays; `verifySlow` 3 min 57 s green on the fix. T18 done.
- **M9 T18 · the AI soak's second divergence** — the soak on 1c819323 (2 h 38 min) ran seeds 1–14 green, replays matching (12 by conquest at 27.9–43.0 min, seeds 7 and 8 at the 45-minute limit; seed 13 now conquers at 35.7 min), then seed 15's replay diverged at checkpoint 21620. Alone with the per-component diagnostic it diverged on tick 21601, the first after its journal start: one archer. A stack trace at `finishOrder` showed the restored archer giving its attack up through `PathService.failSettled`, while the live one asked for a path: `PathStore.wanted`, set in MOVEMENT and the combat phases after the tick's request pass, outlived its tick unsaved. Fixed: `UnitPath.wanted` saved (codec field, default false) and hashed when set (spec §1.6 row 26); `MidTickMoveRestoreTest.aPathAskedForAfterTheRequestPass…` failed before the fix.
- **M9 T20 · the cumulative gates** — `:core:openingBalance` on 1c819323 (after the grid fix, which changes every match): every criterion holds; 1,000 matches in 11.7 min; openings 76, 72, 81 of 200 against each other; Hard 141 of 200 against Normal, Normal 182 against Easy; no start above 92 of 200; medians 23:54–37:37.

- **M9 T20 · the close's review** — a reviewer read the T18 and T19 fixes (c2085736..3ac26001): no major finding. Applied: `BreachLog` saves and hashes living units' records only (a dead breacher's record is inert and would have grown every save), and refuses a repeated or oversized handle (`BreachLogTest`); stale comments in `Snapshots` and `MatchCoreImpl`; `RtsFrameScenario` reads its volatile match once; `BorderEcho` clears on any other join, not only another match id. `:core:test verify` green, 2 min 38 s. These follow the soak's start, so the soak runs 7b61227f: the save-side change touches only dead units' records, which no step reads.

- **M9 T19 · the consent batch** — windows one at a time, announced. Found and fixed: (1) `rts_frame_borders` hung to its timeout: it sent its two civic centres on tick 1 while the match was still PREPARING, and `MatchRuntime.submit`'s refusal died silently on the server thread; it now sends them once the match runs. (2) The demo's palisade chapter: the 9th segment (four blocks from +16, the last one reaching past the line's end) stood on the north rock, `NOT_FLAT`; the rock now starts at +20. The L1 fake has no terrain, so `DemoScriptsTest` could not see it. (3) The border scene's selection check counted a unit on screen by its mid-height point while the box takes the feet or the head (`Seen.inBox`): 100 selected of "99"; it now counts by the box's own rule. (4) Under Sodium the border goldens showed gaps that a full re-mesh closed: some first dirty marks were lost to builds already in flight; `BorderRenderer` now dirties the touched sections once more 10 client ticks later, and the Sodium frames match vanilla's. Results: `m9_goldens` (six frames, macos and macos-sodium) looked at and taken; reruns give nmse 0 on every frame, with the two top corners of `m9_borders_meet` masked (the horizon's unloaded chunks show sky in some runs, as `rider_high`'s). PERF-14's `rts_frame_borders` (200 units, 100 selected of 100): vanilla frame p50 3.72 / p99 8.88 ms, ours 0.72, units 2.21, client tick p50 0.97; Sodium p50 1.75 / p99 4.70 ms, ours 0.68, units 0.43, client tick p50 1.00 — budget F holds (16.7 / 25, 3, 6, 1). The demo `-Pdemo=m9`: five chapters shown, none failed (7 min 34 s).

- **M9 T18 · perf and JMH** — alone on a quiet machine after the fixes: `runGameTestPerf -Pperf.filter=territory` green in 25 min 24 s. `perf_territory` (18,000 ticks, 134 units, 156 buildings at the end): A p50 0.93 ms (limit 5), A p99 9.89 ms (limit 10), C p95 9.12 ms (limit 23), B p95 4.91 ms and D p99 0.19 ms report-only, E 2.9 and 3.8 KB/s (limit 100); territory system p50 0.4 µs, p99 16.5 µs, max 123 µs; the tick's join on the job p99 0, max 25 µs (limit p99 0.5 ms); 53 recomputes, never more than 1 in a 20-tick window; A per unit 0.94 × M5's base. `perf_territory_stress` (6,000 ticks, 223 units): C p95 9.0 ms (limit 50), territory p99 119 µs, join max 13 µs, 33 recomputes; foreign CPU 5 %. `:core:jmh :core:jmhCompare` green in 9 min 9 s; `BorderBench.extractSection` 0.069 µs/op (no baseline yet: proposed), `SpatialBench.rebuild1000` 5.2 µs/op.

- **M9 T18 · the AI soak's replay divergence** — the unsharded soak (worktree, 2 h 13 min) ran 12 seeds green (9 by conquest at 28.7–38.0 min, seeds 1, 3, 7 to the limit) and failed on seed 13: its replay diverged at tick 31220, 20 ticks after the journal's start at 31200 (the ring had rolled, so the replay began from a mid-match snapshot). A diagnostic run of seed 13 alone (a throwaway worktree, per-component snapshot text at each checkpoint) reproduced it and showed an archer's place and yaw differing by 0.005 blocks and 1.2°. On the way, `BreachLog` (the wall-breach cooldowns) turned out neither saved nor hashed, which diverges any mid-match replay after a failed breach. Fixed: `Play.breaches` (codec field optional, older saves read empty), restored and mixed into the hash while non-empty; `GateMovementTest.aBreachCooldownSurvivesASaveSoTheRestoredMatchWalksTheSame` fails without the restore and passes with it; kb `save-reload-identities.md` gains the pitfall. Seed 13 alone still diverged with that fix; compared per tick and per unit, it diverged on the first tick after the journal start (31201): an archer's avoidance deflected round an infantryman in the live run and not in the replay. The unit grid is rebuilt where MOVEMENT ends, so a unit set down after it (put out of a gate, out of a building) leaves the live grid behind the poses for the next tick — `gridMatches` false, the wide scan — while the restored match builds it from the poses. Fixed: `MatchCoreImpl.step` rebuilds the grid before the first phase, so every tick starts from the grid a restore builds (one more O(units) rebuild a tick; PERF-16's batch measures it). `MidTickMoveRestoreTest` sets a unit down beside a walker outside MOVEMENT, restores and steps both: it failed on tick 1 before the fix and passes after; `:core:test` green, 1 min 57 s; `verify verifySlow` green, 5 min 14 s; seed 13 alone (the diagnostic worktree, both fixes) now conquers at tick 42873 and its journal replays to its hash.

- **M9 T17 · the palisade chapter** — `PalisadeChapter` (a wall with a gate across a gap, own units through the gate, raiders at the wall), the m9 group's five chapters; `DemoScriptsTest` runs it in the fake (9 segments with the gate complete and registered); the fake has no terrain, so whether raiders stop at the wall is for the window (T19); `verify` green, 2 min 31 s (worktree).

- **M9 T13, T14 · review fixes** — BLD-13 and PATH-12 done; a unit restored inside a gate takes its floor from y and finishes its crossing (its test failed before the fix); an enemy in a gate when it completes or changes hands is put out; a ram never enters a 2-column gate; the breach only when the goal is unreachable, on the goal's side, with a 200-tick cooldown (`BreachLog`, transient); `WallLine` counts in long, `PlaceWall` refuses fewer than 1 or more than 64 segments and a gate past 64 with LIMIT; `GateDoorBlocks` prunes and retries; the selection box hidden only in wall mode; style guide §4 gains the Wall row; spec §1.6 row 22; the once-seen `constructiontests.field_is_built_and_equals_its_blueprint` failure did not recur (3 runs of the suite, 1 full run, 268 GameTests); `verify verifySlow` green, 4 min 49 s (worktree), `verify` 2 min 24 s merged.

- **M9 T17 (part) · the demo chapters** — `Stage`, an interface over `DemoStage` (helpers as default methods, so the fake runs the same code), `FakeStage` on a core harness; chapters `territory`, `capture`, `garrison_heal`, `towers` (group `m9`); `DemoScriptsTest` (6: each new chapter to its end, `tower` and `garrison` as the fake's guard), `DemoCatalogTest` (8); the fake caught a capture chapter with no housing and villages placed off the map before any window; `verify` green, 1 min 21 s merged. The `palisade` chapter follows the walls' fixes; windows wait for T19.

- **M9 T13, T14 · BLD-13, PATH-12 · Palisades and gates** — BLD-13 and PATH-12 in progress until the review's fixes; `WallLine`, `PlaceWall` (wire 34), `palisade` and `palisade_gate` (a completed gate registers its middle columns), movement through allied gates without a stop (eviction exempt, `LineOfWalk` and group jobs take the pass), the breach (an attack-move that ends short attacks a wall), door blocks from `GateDoors`, the client's drag mode; `WallLineTest` (7), `PlaceWallTest` (10), `WallGateTest` (8), `GateMovementTest` (9), `ClientWallTest` (5), `walltests.segments_match_layout`, `walltests.gate_allies_only` (allies at L1, AFTER-M7 in the GameTest), `walltests.enemies_around_or_through`, `pathtests.own_gate_no_stop`; spec §1.6 rows 20–21; `verify verifySlow` green, 5 min 20 s merged, 268 GameTests. The reviewer found a unit restored mid-gate stuck (its floor not restored) and missing tests; fixes follow.

- **M9 T16 · PERF-16 · The perf gate's scene** — PERF-16 in progress (the measured run on a quiet machine, T18; the four-client pass AFTER-M7); `TerritoryScene` (four Hard AI factions of 150 on MAP-02, churn every 30 s, 40 garrisoned; stress: every 15 s, 80), `perf_territory` and `perf_territory_stress` with A–C and E, C p95 ≤ 50 ms under stress, the territory join p99 ≤ 0.5 ms and one recompute per 20 ticks at most; `SystemTimes` (territory run and join, garrison, capture) and the report's `systems.territory` and `systems.garrison`; `TerritorySceneTest` (3), `SystemTimesTest` (2); a 2-minute trial ran both batches in 6 min 15 s, both `invalid environment` (foreign load 32 % and 9 %), territory run p99 99 µs, join max 6.8 µs, 13 recomputes; `verify` green, 2 min 51 s merged. The full run: `tools/longrun.sh -- :mod:runGameTestPerf -Pperf.filter=territory` on a quiet machine.

- **M9 T15 · AI-08 · The AI uses territory and capture** — AI-08 and TERR-02 done; `Seize` (capture when the squad's effect beats 1.5 × the regeneration, burn otherwise or after 90 s), waves and the mop-up capture barracks and towers, `DefenceManager` garrisons attacked towers and houses (once per 200 ticks), a second centre on neutral land in Town; read-only queries on `MatchQueries`/`AiView`; `AiMemory.SIZE` 34; `AiCaptureTest` (3), `AiGarrisonTowerTest` (3), `AiTerritoryPlacementTest` (2); `:core:openingBalance` every criterion holds, 10 min 36 s (rush–boom 88/200, normal–easy 176/200, hard–normal 135/200, Town 11:30–11:31); `verify` green, 2 min 36 s merged.

- **M9 T12 · review fixes** — the reviewer's eight findings on 46e8a0f0: `FootprintOverlay` counts per column (a gate over a footprint stays blocked until both go), `GridAStar` tests `closed` before `step` again, gates validated before anything is blocked (owner, bounds, repeats, at most 64), crossings only between opposite sides, the AFTER-M7 note at `GateOverlay.touch()`, the restored hash asserted, `GateThreadCountHashTest` (0, 1, 4 threads), spec §1.6 row 18 for the API; `FootprintOverlayTest`, `GateValidationTest`; `CrossingBench` cross384 0.52 ms, flat384 4.81 ms (no earlier numbers); `verify verifySlow` green, 4 min 48 s (in a worktree), `verify` 2 min 14 s merged. A unit does not walk through a gate yet: the movement side is T14's.

- **M9 T8, T9 · CMB-10 · The capture order and capture in the game** — CMB-10 done; `Capture` (wire 32), `CaptureRule`, the order kind and UnitAi's CAPTURE states (walk, then capture within reach); `BuildingState.Entry`'s capture shares (a byte a faction, only while captured); the capture bar in the building card; the capture key N (spec §1.6 row 17); `CaptureOrderTest` (20 infantry take an undefended barracks in 17–32 s and go idle), `CaptureTransitionRows` (~60), `CaptureShareTest`, `CaptureBarTest`, `capturetests.captured_barracks_trains`; merged with T11's `UpgradeBuilding` (33); `verify` green, 2 min 5 s.

- **M9 T11 · BLD-12 · The sentry tower and upgrades** — BLD-12 done; `building/sentry_tower` (Village, 100 wood, 400 health, 1 + garrison arrows, garrison 3, its blueprint 5×7×5); `UpgradeBuilding` (wire 33) puts an upgrade at the head of the queue, `Upgrades.apply` swaps the template in place (health ratio, garrison, capture points kept; the blueprint rewritten); `TowerDataTest` (3), `UpgradeTest` (6), `towertests.upgrade_keeps_garrison`, the sentry tower through the construction and damage-stage GameTests; `verify` green, 1 min 21 s (in a worktree). The kb entry on shared writer budgets gains its M9 case.

- **M9 T12 · PATH-12 · Gates in navigation** — PATH-12 in progress (acceptance 2 with T14's palisades); `GateOverlay` (gates blocked in the base grid, saved and hashed only when present), `GateLinks` (crossings beside a gate at door cost), `Reach` per faction through allied gates, `GridAStar` and `PathJob` take the requester's pass, `GateDoors.open` (an allied unit within 3 blocks); `GateReachabilityTest` (7), `GateStateTest` (2); 63 gates: links 1.9 ms, reach 0.02 ms, a 7-wall path 4.6 ms; with no gates paths and hashes are unchanged; `verify verifySlow` green, 5 min 12 s (in a worktree). `verifySoak` for the movement change runs with T18's long runs.

- **M9 T7 · CMB-10 · Transfer and capture maths** — CMB-10 in progress, BLD-10 done; `BuildingLife.transfer` (eject, refund, unhouse, rally cleared, rehouse; vision, territory and stats follow); `CaptureMaths` (effect ÷ (0.1 + 0.9 × health), owner first, ownership only at zero, ties to the lowest index, allies never), `CaptureStore` (hashed and saved only while a capture runs; `Play.capture`), `CaptureSystem` in COMBAT once a second per building with the garrison's regeneration; data: `Capturable` on seven buildings, `Capture/strength` on four units, Town +0.5 garrison regeneration; `CaptureMathsTest` (6: 20 infantry take an empty centre in 98–100 s, 12 make no progress at full health and take it at half in 80–83 s), `TransferTest`, `CaptureRegenTest` (2).

- **M9 T6 · TERR-03 · Borders** — TERR-03 in progress (goldens and PERF-14's border scene in T19's consent batch); `BorderGeometry` (`@HotPath`): strips inside each owned tile on a differing edge, own/ally/enemy colours, dashed when unconnected, wound counter-clockwise from above; `BorderRenderer` on `AddSectionGeometryEvent` with immutable copies, `setSectionDirty` over the match's band; the minimap's 1-pixel owner outline; `BorderGeometryTest` (7, its hash pinned), `MinimapBordersTest` (3); `BorderBench.extractSection` 0.08–0.17 µs/op, 0 B/op, in `hotPathKernels`; engine names in spec §0.4; `verify` green, 1 min 21 s (in a worktree).

- **M9 T10 · BLD-10 · The garrison finished** — BLD-10 in progress (criterion 3, capture regeneration, comes with T7's capture system); `GarrisonSystem` in ECONOMY: healing (`GarrisonHolder/heal`, the centre 1 HP/s) and ejection below `ejectBelow` (0.1); a rally point on a building garrisons the trained unit; houses hold 5 workers, the defence tower 5 infantry with one more arrow each; allies garrison (`Allies` in `admits`, `GarrisonRule`, restore); `GarrisonHealTest` (2), `GarrisonEjectTest`, `GarrisonRallyTest` (4), the ally test with `FakeAllies`, `garrisontests.rally_garrisons`; `verify` green, 1 min 18 s, 260 GameTests (in a worktree).

- **M9 T5 · TERR-02 · The build rule** — TERR-02 in progress (criterion 3 waits for T15's AI test); `PlacementRules.Rule.TERRITORY`, a column rule in place of BLD-02's `REACH`; `Placement/territory` 1 (own) on every building, 2 (own or neutral) on the civic centre; Town's `Limit/count +1` on civic centres; `RejectReason.OUTSIDE_TERRITORY` (wire 19; `OUT_OF_REACH` kept unused); the client's prediction reads the sent grid; `PlacementTerritoryTest` (2), `PlacementRulesTest` rewritten, `territorytests.refused_outside`; the first land immediate (spec §1.6 row 10); `verify` green, 1 min 20 s, 259 GameTests.

- **M9 T4 · TERR-01 · The payload and the client grid** — `strategos:territory` (S2C, public, cap 8 KB): full runs at join, deltas after, a version split into parts above 7 KB, one part a tick per player (`TerritoryFeed`); `ClientTerritory` in `ClientMatchModel`; `TerritoryCodecTest` (40 versions of churn on 384² and 1,024², a full 128² checkerboard in parts), `TerritoryFeedTest` (4), the payload's cap pinned; the 04 payload table and inventory; `verify` green, 1 min 19 s. Commits 76a9c5b and b691c18 do not build (the moved grid's edits were left unstaged); 4e6dcca fixes them.

- **M9 T3 · TERR-01 · The system, the job and the save** — `TerritorySystem` in `WORLD` after vision: sources gathered on a building or stats change, a recompute at most once per 20 ticks as a `PureJob` joined on the next tick, the first grid at once; `Play.territory` (the delivered and pending source sets; SchemaVersion stays 3); `TerritoryGrid` moved to `core.shared` (rule B3 keeps the client out of `sim`); `MatchCore.territory()`; `TerritorySystemTest`: the same grid every tick on 0, 1 and 4 threads, the cadence, a save mid-recompute restores the same future; `verify` green, 1 min 43 s. **`jmhCompare` invalid:** 20 of 21 benchmarks over ADR-0026's 7.5 % foreign load (7.6–9.9 %, the machine in use); the one valid comparison, `SpatialBench.rebuild1000` 4.77 → 5.90 µs (+24 %), measures code M9 has not touched, so it is put down to the same load until a quiet rerun (T18, `tools/longrun.sh`).

- **M9 T2 · TERR-01 · The kernel and the reference** — TERR-01 in progress; `Allies` (the M7 seam, `MatchState.allies()`), `FakeAllies`; `TerritoryGrid`, `TerritorySources`, `TerritoryKernel` (`@HotPath`, integer fixed point, stamping by bounding box); `TerritoryReference` equals the kernel on 500 random layouts (64² to 1,024², 1–4 factions, 1–60 sources); `TerritoryInfluence` on eleven buildings with provenance, the balance sheet regenerated, the template set's two pins rebaselined; `verify` green, 1 min 54 s.
- **M9 T1 · Health check moves** — `MotionSystem` 910 → 658 (`MotionMoves`), `PathService` 837 → 752 (`PathRoutes`), `BuildingStore` 798 → 576 (`BuildingQueues`, `buildings.queues()`); moves only, hash and save formats unchanged; `verify verifySlow` green, 4 min 58 s (in a worktree).

- **M9 spec** — the ten cards approved by the owner and `specified`; 20 tasks, T1 the M6 health check's moves; six §1.6 rows (relations, ownership transfer, the capture key, the payload split, building colour, scale); M7 met by the `Allies` contract.
- **Next:** T1.

## 2026-12-01 — maintainer: M7 merge records (#34)

- M7 Multiplayer delivered by `lev1pes` in [PR #34](https://github.com/o-e-lytvynskyi/strategos/pull/34): 27 of 28 tasks (T24 / QA-14 on its own schedule), 12 of 13 cards done;
- review 2026-11-26 sent it back with six majors; re-review 2026-12-01 found all fixed with regression tests;
- gates on 5ff5a963: verify 3,110 tests (run 46598418506), full-ci all 23 jobs (run 46598418469), paired JMH 30 configurations, worst slowdown 3.28 % (run 46544543429 on b890feef);
- the owner's word 2026-12-01 accepted every pending recommendation;
- the branch file's 77 log entries follow, newest first.

## 2026-12-01 — M7: Correct the independent M7 review (dev/lev1pes/m7)


- Final acceptance: Verify [46543451293](https://github.com/o-e-lytvynskyi/strategos/actions/runs/46543451293), full-ci [46543451286](https://github.com/o-e-lytvynskyi/strategos/actions/runs/46543451286) and paired JMH [46544543429](https://github.com/o-e-lytvynskyi/strategos/actions/runs/46544543429) pass. All 23 full-ci jobs succeed, with 250 nightly cases and all 20 distinct AI seeds / 896,421 ticks. Aggregate commit `c3ae035bbdccfd63b8e2570d3832881ed27b154e` is the normal PR merge of `e18bcddb` and `b890feef`; its tree `05d733b386f33c46d35a77b13cc41c1c387119a5` exactly equals the tested branch source. Verify has 3,110 cases and zero failures/errors/skips. JMH validates 30 matching configurations and passes the original comparison; maxima are 3.2752% time and 0.3192% normalized allocation growth.
- Monitoring correction: repeated unchanged API URLs returned stale in-progress data after successful completion. A fresh query nonce established the actual final status and artifacts; record UTC start/update times and force fresh mutable metadata before extending a wait. This did not require repeating a passing test. Main's M6 delivery-status records error remains inherited.
- Checkpoint `0f77900e`: Verify 46541985563 ran 2,832 canonical cases with one architectural failure: FrozenDamageSources used forbidden Map.of(), even for an empty map. Replace it with a deterministic empty TreeMap; keep the B4 collection rule. The new behavioral regressions in that run passed.
- First integrated checkpoint 1a4a8b99: Verify 46541336523 and full-ci 46541336633 stopped at ErrorProne ReferenceEquality in the shutdown helper, before mod tests. Use exception equality for duplicate suppression; keep -Werror and every gate unchanged. The paired JMH measures the unchanged core/build inputs independently.
- Test-first checkpoint 1456051e: cloud Verify [46539941863](https://github.com/o-e-lytvynskyi/strategos/actions/runs/46539941863) failed six core cases, including three missing-presentation migration cases and the hidden/allied attack contracts. The positive spread fixture also exposed a non-attacking test unit; replace it with explicitly verified infantry. Formatting violations were separate and corrected with the pinned standalone formatter.
- Diagnostic full-ci [46539941589](https://github.com/o-e-lytvynskyi/strategos/actions/runs/46539941589) was stopped after the baseline Verify established the regressions; its partial jobs are not acceptance evidence. Required corrected-commit gates remain pending.
- Implementation checkpoint: raw schema-four shot migration, locked-team spread visibility and allied-attack refusal, bounded stale-epoch ingress and paused inputs, terminal-seat transfer to another lobby, and cleanup-independent stop-time saving. Add actual wire feedback/sequence, second-lobby and released-shape v3 fixture coverage.
- Remove cross-run Gradle module import and historical T7 completion dispatch. Keep bounded same-run AI fanout and checksum-pinned formatter recovery; archived JMH acceptance now requires the current checkout SHA. Tools changes trigger Verify.
- Static worker review: core/ping cache and workflow helpers have no outstanding findings. Server feedback-count finding corrected with separate target counting and a wire regression. Cloud acceptance pending; no gate, timeout, threshold or baseline changed.

## 2026-11-26 — M7: Recheck native 2v2 findings in the cloud (dev/lev1pes/m7)


The owner confirmed dedicated 2v2 admission and Open to LAN. Commit `47230968` closes the RTS screen before opening Minecraft's pause menu and applies diplomacy when choosing combat targets. The Sodium scenario [45731571127](https://github.com/o-e-lytvynskyi/strategos/actions/runs/45731571127) passed the new Escape assertion. The allied-arrow regression, Conquest and AlliedWave tests also passed. The extended allied-order transport test failed in [45732644401](https://github.com/o-e-lytvynskyi/strategos/actions/runs/45732644401). It now reports missing feedback separately from a rejection. T25 remains open.

Slow/Soak [45731571141](https://github.com/o-e-lytvynskyi/strategos/actions/runs/45731571141) measured 12.265 seconds at Team Skirmish admission against the existing ten-second limit. The separate team map now uses 384 × 256 blocks and 96 tiles, with the four starts and their relative positions preserved. The cloud generator [45733256075](https://github.com/o-e-lytvynskyi/strategos/actions/runs/45733256075) verified its terrain hash. Client Verify [45734144026](https://github.com/o-e-lytvynskyi/strategos/actions/runs/45734144026), Slow/Soak [45734144707](https://github.com/o-e-lytvynskyi/strategos/actions/runs/45734144707) and paired JMH [45731885955](https://github.com/o-e-lytvynskyi/strategos/actions/runs/45731885955) are the follow-up runs.

Verify [45735638010](https://github.com/o-e-lytvynskyi/strategos/actions/runs/45735638010) confirmed the three allied-order cases. A hidden unit returns `UNKNOWN_TARGET` while the grant is active. A scout from the recipient's primary faction reveals the unit and the move is accepted. Once revoked, the still-visible unit returns `NOT_OWNER`. L4 [45734872668](https://github.com/o-e-lytvynskyi/strategos/actions/runs/45734872668) confirmed the Escape path into Share control, four passing goldens and four rejected altered controls. All eight frames were inspected. Paired JMH [45731885955](https://github.com/o-e-lytvynskyi/strategos/actions/runs/45731885955) passed the existing timing and allocation gates across 30 configurations and 28 methods. The server slow phase confirmed both admissions within ten seconds and both allied victory messages, with all 29 server GameTests passing.

Full Slow/Soak [45734144707](https://github.com/o-e-lytvynskyi/strategos/actions/runs/45734144707) passed all 23 jobs, 250 slow and core replay cases, and 20 distinct AI seeds. The aggregate contains 896,421 ticks and matches the exact workflow commit `4b37402d`. The final Verify commit `cc1296e7` has identical production core and mod trees. The owner accepted the combined evidence for hand-in. The roadmap check passes all 245 cards. For the owner item 6 records the inherited M6 Claims/Records failure.

## 2026-11-25 — M7: Confirm the optimized import and lobby visuals (dev/lev1pes/m7)


On `442efe8f`, client-profile Verify [45650068357](https://github.com/o-e-lytvynskyi/strategos/actions/runs/45650068357) passed and published the production playtest jar. On the same runtime, canonical L4 [45650588329](https://github.com/o-e-lytvynskyi/strategos/actions/runs/45650588329) passed both the normal and altered-golden checks. Full-ci [45649126601](https://github.com/o-e-lytvynskyi/strategos/actions/runs/45649126601) passed all 29 GameTests in its server slow job. The shipped Team Skirmish case completed in 9.102 seconds, including its 10-second admission check and allied victory. Existing co-op and four-human admission cases completed in 5.522 and 4.829 seconds. Core replay soak passed. The workflow completed all 23 jobs. Its aggregate matches exact commit `9e457c10`, with all 20 seeds, 20 matches and 896,421 ticks. Live T25 observations remain open.

## 2026-11-25 — M7: Verify the shipped team skirmish and optimize map import (dev/lev1pes/m7)


Team Skirmish ships four mirrored starts and a two-human, two-computer lobby preset beside the existing First Skirmish. Cloud Verify 45644492870 passed. Canonical L4 45646136029 matched all seven normal frames and rejected all seven altered controls. The local production-jar playtest opened the four-seat lobby. The first attempt lost its second client to native Java memory pressure, and the second attempt was interrupted before match start.

Slow/Soak 45643899913 did not meet the ten-second admission gate. The arena import completed about 10.5 seconds after the test requested start and logged 6.660 seconds in the importer. The final retry message of 92.207 seconds did not report first-admission time. Commit `e1996f19` streams the foundation merge without temporary block records or a mixed sort, preserving the exact Y/X/Z order and the fluid pass. The GameTest samples the same deadline immediately after both clients receive admission. Verify 45648866416 was dispatched on that commit. Slow/Soak and live acceptance are pending.

## 2026-11-25 — M7: Record partial two-client acceptance (dev/lev1pes/m7)


The owner confirmed match start, opponent isolation observations, shared-faction orders and reconnect on the dedicated arena. The server recorded a 219-second rejoin interval. Physical structures visible above shroud follow the existing FOW-06 limitation. The dedicated pause command behaved as expected under MATCH-05. Separate alliance victory and Open to LAN remain open, along with any unreported per-client details. See the [acceptance record](../testing/m7-multiplayer.md#acceptance-record).

## 2026-11-25 — M7: Close T21 integration and compatibility (dev/lev1pes/m7)


Client-profile Verify 45632292032 on `869f3884` and ordinary Verify 45634199109 on `180bbec2` each passed 3,096 tests with no skips or failures. Both included 323 GameTests. Full S 45629092616 validated all 23 jobs, 249 nightly tests and exact-commit replay for all 20 seeds (896,421 ticks, 17 conquests and three game-limit runs). The T20 evidence commit changed only documentation and the performance reports. The separate T25 playtest remains open.

## 2026-11-25 — M7: Accept the PERF-10 reference (dev/lev1pes/m7)


The owner accepted 45088024574. The archive passes `tools/m7_perf_reports.py` and includes the standard, stress and path reports from the exact-census candidate. Synced `origin/main` at `e18bcddb` (M9/M10 claim records only). T21 and T25 remain open.

## 2026-11-22 — M7: Complete T14 and start the two-client protocol (dev/lev1pes/m7)


- The owner approved all three T14 llvmpipe goldens, promoted intact in feaa4cfa. Default-path scenario 45059965221 passes at zero difference and rejects every altered frame. T14 is complete (19/28). T25 retains actual two-client ping usage.
- The owner selected Roman antiquity, delegated all art assets and recorded the M6 timing verdict as playable but difficult. T22 can start under the existing D-04 style. QA-13's other release-candidate evidence still applies.
- T19 begins the two-client protocol while T17 runs in cloud. It records the fixture-to-manual evidence map and separates QA-15/NET-05/UI-15 hand-in evidence from the S11 real-client byte comparison.

## 2026-11-22 — M7: Complete T16 channel budgets and pending state (dev/lev1pes/m7)


- Verify 45058126895 on c2d56f5b passes 3,089 cases with zero failures, errors or skips. Inspected the FX/critical delivery, coalesced removal/epoch and fresh-reprojection GameTests. The earlier FX/credit checkpoint 45057449370 passes 3,087 cases. Record the visibility pitfall in [recipient boundaries](../kb/recipient-rejoin.md).
- T16 is complete. M7 progress is 18/28. NET-04 remains in progress for T17 mock S11 measurements and T18 native comparison. T14's cloud evidence is ready, with golden promotion pending owner approval.

## 2026-11-22 — M7: Complete T15 and AI-06 (dev/lev1pes/m7)


- Verify 45034358354 on 8313bfb5 passes 3,082 cases. Inspected the target filtering, idle/active/hidden defence, live adapter and staggered-wave replay cases. Full S 45034406274 passes all 23 jobs, with 249 nightly cases and 20 exact-commit matches over 896,421 ticks. Paired JMH 45034212255 passes unchanged timing and allocation gates (30 configurations, 28 methods, maximum ratio 1.02257). Checked both archived report hashes and commit identities.
- AI-06 is done in both roadmap views. M7 progress is 17/28. T14 visual references still need owner approval. Next ready task is T16 (NET-04).

## 2026-11-22 — M7: T14 cloud evidence and T15.1 start (dev/lev1pes/m7)


- The full verify repaired missing ping inventory/corpus coverage, then exposed a nine-character mock prefix exceeding the test harness's eight-character cap. The 98337aad fixture uses a valid prefix and retains all delivery and cooldown assertions. Formatter recovery uses the verified pinned bytes from 44417846067. No test gates were weakened.
- Client run 45030768799 supplies inspected baseline candidates. Two exact repeats pass with no pixel differences and reject all intentionally inverted copies at the unchanged 1e-5 threshold. Candidates are in goldens-proposed, pending owner approval. Co-op 45031507337 exposed duplicate roster information behind the sharing modal. The fix restricts roster rendering to the RTS input screen. Co-op 45031953038 passes all four existing comparisons and their altered controls, with changed candidates inspected.
- Independently begin T15.1. Filter visible allied units/buildings and allied indexed starts from AI attack candidates. Preserve fog checks and the distant fallback on maps without indexed starts when no ally exists. T15.1 verification, T15.2 defence and T15.3 wave coordination remain pending.

## 2026-11-22 — M7: Close T13 and NET-09 (dev/lev1pes/m7)


- Closed T13.4 using the [archived cloud evidence](../handoffs/m7-2026-11-22.md). Normal 44966352132, server compatibility 44967370715 and client profile 44968393924 each pass 3,063 cases. Actual Sodium movement 44968610434 and fog 44968388209 pass with inspected captures; these scenes have no Sodium goldens. Full S 44966357778 passes all 23 jobs, including 249 nightly cases and 20 seeds, with 896,421 ticks. No production or core tree changed during records reconciliation.
- NET-09 is done in both roadmap views. M7 progress is 16/28. The current claims checker still reports the single inherited M6 status error recorded in For the owner item 6.
- **Next:** T14 team HUD and allied pings.

## 2026-11-19 — M7: Complete T8 and MATCH-06; begin T9 contracts (dev/lev1pes/m7)


- Confirmatory full paired JMH 44616013773 on a1afd2cc passes all thirty configurations. Independently checked exact configuration keys, both archived report SHA-256 values and strict manifest guard. Maximum candidate/control ratio is 1.03549 (snapshot encode); the unchanged compiler is 12.37384→12.64483 ms/op, ratio 1.02190. Allocation gates pass. Original 44606464578 breach remains recorded with unknown transient cause; fixed A/A and bytecode-identical ABBA diagnostics plus the predeclared reversed-order comparison do not reproduce it. No runtime optimization, baseline change, skipped gate or raised threshold.
- Functional verify 44614567652 passes 2,793 canonical cases; full-ci 44606455194 passes all 23 jobs, including 249 slow/core cases and twenty AI replays. Independently checked actual human-only scoreboard packet assertions in the passing four-human/co-op production cases (8.463 s/9.498 s), not merely client palettes.
- Personally inspected co-op and refreshed lobby PNGs; cloud repeats 44613485447/44616116638 pass normal comparisons and reject every altered reference. Lobby normal NMSE is zero for all seven scenes. No image mask or threshold changes.
- T8 complete (11/28); MATCH-06 done in both roadmap views. Begin specified T9/NET-03 under the operator's continuing whole-M7 instruction, as with NET-02. Split current recipient generation/queue boundaries, callback/query/rejoin boundaries, and complete actual recipient/inventory acceptance before code. Human L7 and later art/product decisions remain separate.
- Inherited main M6 claim-record failure remains For the owner #6; current roadmap checks pass. Main is still d39069e7, zero commits behind. No other developer records changed.

## 2026-11-18 — M7: Complete T5; retain independent T7 gates (dev/lev1pes/m7)


- Verify 44209974849 on d7a8911b passed 2,696 canonical cases with zero failures/errors/skips. Complete full-ci 44208443663 passed every constituent job on identical production source 73cee49d; the only d7 code change is the stricter initial-empty table regression test.
- Independently inspected nightly artifact 14384873468: all 248 slow/core cases passed; persistent two-human import/transaction case 6.000 s, cancellation 1.348 s, unchanged four-player deadline case 4.822 s. Complete aggregate artifact 14388611554 has exact commit 73cee49db52c070e3b423e3e8ed4c9a200f2709c, seeds 1–20, twenty matches, 896,421 ticks, seventeen conquests and three complete game-limit runs, with each shard's XML/log hashes.
- T5 is complete. The session envelope, raw-preserving malformed/conflict/pending-launch refusal and actual paused connection events are accepted; authenticated reclaim and once-only expiry actions remain T10. MATCH-06 remains in progress for allied victory/co-op; no whole-M7 completion is inferred.
- Tooling L4 smoke 44215498818 on dd0cc212 passed; personally inspected all three 640-pixel candidate frames and `ok: true`. T7 verify 44215494159 instead has four failures: the forbidden hash-map dependency, the old explicit schema-4 writer assertion, and two new fixtures snapshotting a manually removed source before a completed tick updates visibility/hysteresis. Use the required ordered map, assert the current schema, and kill the source through the normal journaled tick before taking the snapshot. Exact hash and continuation assertions remain; no fixture or gate is relaxed.

## 2026-11-18 — M7: T7.1 final allied-damage contracts while T5 gates run (dev/lev1pes/m7)


- T7 is independently ready against completed T2b.2 and the delivered M5/M6 contracts; MATCH-06 remains in progress. Split the final damage/provenance/adapters from coalition outcome work before growing the implementation. T5 gates continue on their immutable checkpoints and are not superseded.
- The recorded source-provenance finding is still present: delayed/collateral damage contains an attacker handle but no launch faction, and a dead shooter's index can be reused. Add detached final-application and release/impact contracts before implementing a frozen provenance model. Unit/building, environmental/consequence, current-relation and hostile positive controls retain separate coverage.
- T5 verify 44209974849 passed on d7a8911b: 2,696 canonical cases with zero failures/errors/skips, including all new storage and connection contracts. Main was fetched again unchanged at d39069e7. Full-ci 44208443663 passed its slow/core job on identical production source 73cee49d; all twenty AI seeds/aggregate remain pending. The only d7a8911b code difference is the stricter full-table queue-replication test.
- Test-first T7.1 checkpoint 084d1f11 failed cloud verify 44211638044 at core test compilation because frozen damage origins were absent; zero cases ran. Added current/legacy snapshot, dead-source continuation/hash and no-guessed-origin contracts before implementation.
- Implemented final locked-team unit/building damage checks with a primitive relation query, queued-hit/release source capture, origin-preserving collateral retargeting and source-sensitive hashes. Unproven stale hostile handles fail closed; world and trusted structural consequences remain separate. Added schema 5, conservative full-handle legacy source recovery and explicit current-shot validation without changing released fixtures.
- External inputs append attributed journal tag 10 while preserving legacy tag 6. The body adapter captures server-owned unit identity or a same-match authenticated primary player once; locked matches refuse observer, foreign/unseated player sources rather than treating them as world damage. New core contracts cover ingest, both relation directions, buildings/archers, dead/reused sources, current/legacy snapshots and continuation/hash; the real-body engine scenario retains hostile and world positive controls.
- Checkpoint 52d43c7a / verify 44214855979 compiled the production implementation but failed the new continuation test's compilation: `MatchCore.step` takes `TickInputs`, not an event list. Correct both branches to step with identical explicit empty tick inputs. No test ran and no acceptance is inferred from that checkpoint.
- Restore the previously used optional same-host JMH route in `perf.yml`, now pinned to fully verified T5 source d7a8911b. Standard 22-scene performance mode remains intact and is required separately; both routes keep their existing bounds, 27-configuration comparability and unchanged 15%/allocation gate. The route is supplemental Linux evidence, not a native baseline promotion. Cloud tooling L4 smoke is pending with the corrected verify and performance runs.
- **Pending:** T5 complete aggregate and T7.1 cloud functional/replay, complete slow/soak and matched JMH/allocation gates. No T7 acceptance is claimed by these tests.

## 2026-11-18 — M7: T5.2 remaining-duration persistence contracts (dev/lev1pes/m7)


- While the immutable T5.1 fix is checked in cloud verify 44205162665, prepare the next test-first boundary. A restored UUID binding is disconnected; a live connection never survives a save. Legacy roster rows receive the configured reclaim duration. A disconnected seat saves its remaining monotonic duration rather than an absolute clock value; duplicate disconnect notifications must not extend it.
- Four detached contracts cover legacy/default migration, live-to-disconnected restore, decreasing remaining duration across restart, expiry at the exact boundary, arbitrary/wrapping monotonic clock origins, and required typed/bounded current duration fields. No wall-clock timestamp or encoded private frame is persisted.
- Added explicit blob-2 envelope/missing-duration and version-1 migration contracts, plus an actual-server four-player/two-faction restore with a directional control grant: preserve the core hash and every binding, restore paused/disconnected, and do not extend the grant to the other co-op player. Runtime co-op commands still retain T8's separate acceptance.
- T5.1 passed full cloud verify 44205162665 on 2f3aef91: 2,686 canonical cases, zero failures/errors/skips, including the actual cross-match rejection and its positive control. The T5.2 test-first checkpoint d68f644c failed cloud verify 44206827470 at compilation because its new session APIs were absent; no session/engine acceptance is inferred from partial core reports.
- Implemented adapter blob 2 (ADR-0029), explicit typed/bounded remaining durations, disconnected legacy/current restore, idempotent disconnect bookkeeping and authenticated login/logout metadata updates that mark paused blobs dirty. Keep the five-minute default; injected clocks test restart origins and wrap, with a 24-hour storage bound. Core schema 4, hashes and M6 outcome fields remain unchanged.
- Production preparation now brackets allocation/setup/admission with a durable pending flag. Loading a saved unfinished launch fails closed without rewriting the raw tag, rather than silently restoring tick-zero identity authority. The actual two-human terrain case now uses a persistent fixture and checks pending saves before setup, after installed authority and successful commit after all initial admission frames; its original completion assertions remain. The four-human ten-second case is unchanged.
- **Pending:** complete cloud verify plus slow actual-import/launch-transaction acceptance and the required aggregate gates. Reconnect authentication, session revocation and the once-only expiry policy remain T10, not acceptance inferred from these duration contracts. T5 remains unchecked.

- Checkpoint 73cee49d passed full-ci 44208443663's slow/core job, including the persistent import/transaction case and unchanged four-player deadline; its twenty AI seeds are still running. Verify 44208436272 instead crashed in the pre-existing queue-replication test: it indexed row zero of the newly valid first-empty building snapshot before checking the table. Record tick-zero and completed-tick server tables, compare every full received table (including empty), then retain the original queued-state count and midway-progress assertions. This is a test-only correction; no runtime snapshot suppression or threshold is changed. The earlier partial 1,944 XML cases do not constitute full verify acceptance.

## 2026-11-18 — M7: Complete T4 and NET-02; continue T5 (dev/lev1pes/m7)


- Full cloud verify 44202558089 passed on 7c17da65: 2,682 canonical XML cases, zero failures/errors/skips, including all sixteen lobby-service contracts and four admission cases. The earlier b5fad06a verify was superseded during L5 and remains incomplete despite its passing partial XML reports.
- Third cloud L4 44203471758 passed on 5f7d18be: seven presentation fixtures, every actual widget enabled-state/bounds assertion, five production menu/intent clicks, expected `match_join`, STARTED and active RTS screen/rig. Every normal golden has NMSE exactly 0 under the unchanged 1e-5 threshold; deliberately altered copies fail. The archived final diff report belongs to that negative guard; the job log preserves the preceding seven zero-error comparisons.
- The three cloud candidate sets agree without masks or threshold changes; all seven new baseline images were personally inspected at raw and normalized sizes. T4 and NET-02 are complete. Dedicated four-player/start/private-state acceptance remains the T3b evidence, not the DTO fixtures. Reconnect, co-op command routing and the remaining M7 gates are still their own work.
- Continue the independent test-first T5.1 checkpoint bc23e56c in cloud verify 44203883447. It is expected to expose the newly specified persisted-roster defects; no production fix or T5 acceptance has been claimed yet.

## 2026-11-18 — M7: T5.1 persisted-roster validation contracts (dev/lev1pes/m7)


- While T4.2's immutable cloud checkpoint runs, prepare the independent T5 dependency on completed T2b.2/T3b. Split the adapter work into strict roster/restore validation and the versioned session/deadline envelope before implementation grows.
- Source inspection found that legacy roster decoding silently overwrites a duplicate UUID; a malformed roster type is ignored as absent; a valid numeric player slot can be loaded without a saved primary authority binding. Add failing contracts first. Valid legacy identity bindings and explicit administrator observers remain supported; malformed authority must be quarantined without rewriting its raw file.
- Test-first cloud verify 44203883447 on bc23e56c failed the new actual-server restore contract: after its valid unrelated-roster positive control, a conflicting saved UUID was accepted. The job stopped at GameTests, before the new unit contracts ran; its partial 1,944 canonical XML cases do not establish unit or full acceptance.
- Implemented duplicate-UUID rejection, original NBT roster shape validation, and non-administrator primary-binding validation against the already decoded core authority. Malformed blobs use unchanged raw-preserving quarantine. Restore rejects cross-match conflicts before core/world reconciliation; a faulted restore is retained diagnostically without publishing its untrusted roster into the global membership index.
- **Pending:** complete cloud verify of the fix, including the new unit contracts and real-server positive/negative restore flow; then the complete T5 session/deadline envelope and migration/engine gates. No T5 completion is claimed. The core schema, hashes and M6 outcome representation are unchanged.

## 2026-11-18 — M7: T4.2 actual lobby screen and cloud visual checkpoint (dev/lev1pes/m7)


- Fresh main remains d39069e7, with no commits missing from this branch. T4.1 checkpoint 49aad4b9 passed cloud verify 44198552285: 2,682 canonical cases, zero failures/errors/skips, including idempotent pending-admission cancellation.
- Added the connected pause-menu entry and screen over canonical private session state, server-confirmed edits/readiness, bounded refusals, frozen preparation, leave/cancel and logout cleanup. The host edits vacant seat kinds and faction team/colour, available civilisation and shared skirmish settings; members view the same configuration without host controls. No names or UUIDs confer authority.
- Added the L4 scenario before the screen: seven detached presentation fixtures followed by real menu/button/transport flow through create, AI seat edit, ready, start, admission and automatic closure. Fixture screenshots are distinguished from real server acceptance. Compact layout keeps all four seats visible; an opaque background avoids moving-world golden noise.
- Initial checkpoint 652bed22 failed cloud verify 44200621297 before tests: ErrorProne rejected reference equality for the record view. Use value equality when deciding whether widgets need rebuilding; retain the strict warning gate. Cancel the obsolete first visual run, which has the same uncompilable source.
- Visual checkpoint b5fad06a / scenario 44201293302 captured all seven PNGs and completed all five real clicks, but its final assertion incorrectly required no screen. Existing `RtsMode` automatically opens/restores `RtsScreen` for the admitted commander. Correct the final assertion to require STARTED, the expected player/faction admission, the RTS screen and its camera rig; keep the same bounded timeout. Failure diagnostics now identify the final lobby phase, screen type and whether admission arrived.
- Personally inspected every cloud PNG: entry, host, ready, member, preparing, preparation failure and refusal; all text/rows/settings fit with clear disabled states and recipient highlighting. Promote these unchanged Linux/Mesa frames as the first baseline; the next run must pass strict comparison and the altered-golden negative guard. Add actual enabled-state and on-screen-control assertions to the presentation fixture run. These fixtures do not certify runtime start or the cloud runner's import speed.
- Scenario 44202564835 on 7c17da65 proves the real five-click transport flow, expected admission, STARTED, active RTS screen/rig and every enabled-state/bounds assertion (`ok: true`). Its visual diff correctly refused the mistakenly committed raw 1280×720 frames: repository goldens use the harness's 640×360 normalized candidates. Replace them with the cloud-generated candidates, personally inspected as well. All seven candidates from the first two cloud runs are byte-identical; a third run must still pass the unchanged comparison and altered-golden guard. No threshold or mask changes.
- **Pending:** corrected cloud compilation/full verify and the first cloud L4 run, then personal inspection of every new PNG and strict approved-golden rerun. T4 and NET-02 remain unchecked. All checks/tests run in the cloud; the local formatter edits source only.

## 2026-11-18 — M7: T4.1 private join/refusal and client session state (dev/lev1pes/m7)


- Split T4 before its UI/transport integration grows: T4.1 owns detached presentation/session contracts and the small private join/refusal adapters; T4.2 owns the actual screen, entry point and inspected L4 goldens. No NET-02 scope or parent acceptance is removed.
- A roster is private until admission, so `JoinAvailable` asks the server to pick the first vacant HUMAN seat. Explicit slot joins remain supported. The test-first contract skips AI/closed seats, rejects full lobbies without publishing their roster, and resends only an authenticated existing member's view without resetting readiness or configuration. Actual registered-ingress coverage now uses this intent.
- Added a two-byte `LobbyReply`/payload for REFUSED, INVALID, ERROR and RATE_LIMITED. It goes only to the requesting player and contains no membership or exception details. Stream/audience/version/length contracts and the actual outsider refusal are covered; machine-readable inventory and architecture catalogue include the new type. Existing chat feedback remains while screen wiring is unfinished.
- The pure `LobbyClientSession` accepts views only after an explicit request, keeps server acknowledgements canonical, renders bounded errors, and ignores late views/replies after leaving or disconnecting until a new request. Three test-first session contracts cover these transitions. No Minecraft client hook is installed by this foundation alone.
- Added bounded idempotent `Cancel` for a screen closing before its join/open acknowledgement arrives: it removes only the authenticated caller's editing/preparing membership, ignores unknown callers, and cannot leave a started match. The test-first contract covers no lobby, an outsider, duplicate cancellation and host closure; ordinary explicit `Leave` keeps its existing strict membership checks.
- **Pending:** complete cloud verify, then T4.2 screen/connection handling and cloud scenario goldens. All tests/checks remain cloud-only; local formatting only edits source files. T4 remains unchecked.

## 2026-11-18 — M7: T4 detached presentation contract (dev/lev1pes/m7)


- Added five test-first view-model contracts for explicit host/operator permission, all-human readiness including empty seats, AI/closed seats, own-ready intents tied to configuration revision, every frozen phase, immutable ordered rows and safe status translations.
- `LobbyScreenModel` reads only the immutable private recipient DTO. It does not optimistically change acknowledgements or infer authority from a display name. Start/ready affordances are presentation only; server validation remains authoritative.
- **Pending:** cloud verification of this foundation, actual screen/session wiring, visible refusals and inspected cloud-rendered lobby goldens. T4 and NET-02 remain in progress. Formatting is an edit operation; no local tests or verification builds are run under cloud-only testing.

## 2026-11-18 — M7: Complete T3b cloud acceptance; start T4 (dev/lev1pes/m7)


- Fresh main remains d39069e7 and is already merged. The pending push completed: e382f7b6 is present on origin. Verify 44148921127 passed 2,669 canonical cases with zero failures/errors/skips, including sixteen service contracts and the new initial-empty snapshot/header checks.
- Full-ci 44148929120 passed its evidence-checker job and 248 canonical slow/core-soak cases. Actual preparation passed in 5.287 s, cancellation in 1.202 s, and four-player initial-state acceptance in 4.710 s for the complete case under the unchanged ten-second start limit.
- Every original AI seed 1–20 passed its full match/replay assertion, and `complete-soak` passed. Independently inspected aggregate artifact 14362975462: exact commit e382f7b6008a34bfc1cfff804cf14c8e5401709b, twenty matches, 896,421 ticks, seventeen conquests and three complete game-limit runs, with per-shard XML/log hashes. No partial matrix is accepted. The same-run Maven-module sharing route succeeded without bypassing source compilation or tests.
- T3b is complete; specification progress is checked. NET-02 remains in progress until T4's screen and inspected goldens pass. T4 starts against the delivered private state/intents; reconnect, durable roster and co-op control keep their own gates. No local tests are started under the operator's renewed cloud-only instruction.

## 2026-11-17 — M7: Resume with local tests and isolate incomplete initial snapshots (dev/lev1pes/m7)


- The operator authorized local testing, use of computer resources and closing applications when needed. No application needed closing for these headless checks. Main was fetched unchanged at d39069e7; roadmap validation passed.
- The unchanged four-player case failed locally at 11,961 ms. Metadata-only inspection removed redundant full tile decoding from preflight/arena bounds and the faithful test placer. Its new real-server contract passed: world manifests take precedence without tile reads, full loading still refuses missing exported tiles, malformed manifests do not fall back, and cleanup restores resource lookup. The four-player case still reached 10,008 ms, so metadata work alone did not resolve acceptance.
- A smaller actual-network regression isolated the missing initial table: a newly seated player received zero building snapshots for an empty world. Buildings and deposits used the same first-empty suppression. The fix sends their first projected table even when empty, remembers it, and continues suppressing unchanged frames. The regression covers one frame per type, no repeat and no outsider delivery. The four-player assertions retain the ten-second deadline and now also require initial deposits; timeout diagnostics expose lifecycle and per-recipient frame counts without weakening the checks.
- Targeted local checks passed before the operator restored cloud-only testing: the initial-empty building/deposit regression passed, and the four-player deadline case passed (9.817 s for the entire case, including fixture setup). The ten-second start bound is unchanged. The metadata-only/export-precedence contract also passed.
- The broader local `verify` produced 265 passing ordinary GameTests but no terminal build verdict; its processes are no longer running. It is incomplete evidence, not a successful gate. The operator subsequently required all further checks in the cloud.
- **Pending:** complete cloud verify and slow/20-seed evidence on this exact source. No further local tests start. T3b and all downstream task/card completion states remain unchanged.

## 2026-11-17 — M7: Pause on the four-player deadline regression (dev/lev1pes/m7)


- The operator requested stopping until tomorrow. No new implementation or test run starts after that request.
- Verify 43990044644 on 8e4e86a2 succeeded. Full-ci 43990049824 failed its functional slow job: the four-player initial-state case reached 10,002 ms before all frames were available. The ten-second limit remains unchanged. The two-player preparation case passed in 9.633 s and shutdown cancellation in 2.124 s; passing subsets do not establish the full gate. The dependent AI matrix was correctly skipped, so no AI acceptance is claimed.
- Source audit found avoidable full tile/NBT loads when only manifest metadata is used: `LobbyBackend.validate` and `LobbyPreparation.start` each inspect the map through a full package load; the arena allocator and test placer also load full tiles for bounds/starts before creation loads the actual package. No optimization has been applied yet. Resume test-first with manifest-only inspection that preserves validation, exported-map precedence and full-load rejection of missing/malformed tiles; use it for metadata-only callers and retain actual import/hash verification. Then rerun the unchanged deadline and complete all required gates.
- T3b stays unchecked. Optional T24 remains in the requested completion scope. No auto-join or T4/T7 implementation was begun during the wait.

## 2026-11-17 — M7: Include optional work in the session's completion scope (dev/lev1pes/m7)


- The operator explicitly requested completing optional work too, including T24. This session retains responsibility for all 23 remaining checklist items, rather than stopping when the mandatory M7 subset is handed in.
- T24's independent status and its own decision/spike acceptance remain intact; this instruction does not pre-approve its technical conclusion or waive the owner's art, gameplay, platform-decision or merge roles.

## 2026-11-17 — M7: Verify protocol integration and exercise four-player start (dev/lev1pes/m7)


- Verify 43963085367 on 0a80ddb4 passed all 2,668 canonical cases, zero failures/errors/skips, including 16 service contracts, intent/view/payload checks and actual registered ingress with the production solo guard. Fresh `origin/main` is unchanged at d39069e7, already merged.
- Added a four-player actual-import case with four distinct player/faction identities, commander admission, per-recipient lobby/match_join/initial-summary assertions and an outsider negative control. Its ten-second wall-clock bound begins before start validation/allocation and ends only after every initial frame arrives. It does not use four co-op identities to bypass the unfinished T8 routing work.
- The devtools-only scenario uses four independent workers. The engine fixture copies the shipped M6 terrain unchanged into the isolated GameTest world's map exports, preserving the hash/jobs/palette and adding four non-overlapping starts inside the original clearings. No production map, default setup, balance value or art asset changes. The test placer now preserves the requested faction count while retaining unsaved GameTest ownership. The new solo slow batch has its explicit standard cleanup hook.
- **Pending:** verify and complete slow/soak on the source containing this case; the previous matrix's HTTP 429 failures remain failed historical evidence. No parent task/card is marked complete until its required gates pass.

## 2026-11-16 — M7: Correct the protocol inventory and stale-ready assertion (dev/lev1pes/m7)


- Verify 43961428636 on f893a0f5 compiled and reported 2,665 canonical cases with six unit failures. Five were the exact engine-surface inventory guard/counterexamples: both registered payload ids were present in the architecture but missing from `engine-surface.json`. Added their actual ids to the machine-readable inventory; no comparison or negative case changed.
- The remaining failure was the new intent fixture expecting `IllegalArgumentException` for an existing member's stale acknowledgement. The established aggregate contract throws `IllegalStateException` for changed settings. Corrected this exact assertion, retaining refusal and the empty ready-set check; no production rejection behavior changed.
- The actual registered two-member network/privacy case passed in 0.732 s, but its passing subset does not establish the whole gate. Subsequent verification includes the legacy solo guard and must pass in full before the slow/AI batch starts.

## 2026-11-16 — M7: Register private lobby ingress and lifecycle ownership (dev/lev1pes/m7)


- Verify 43958753086 on 50de3e72 passed 2,658 canonical cases, zero failures/errors/skips, including the real backend preflight and seven new bounded-wire tests. It does not certify subsequent intent/view or lifecycle changes.
- Test-first 0a573e0c covers shutdown cancellation, completed-match preservation and fail-closed cleanup propagation; 7d400d17 covers actual stream codecs, consumed malformed bytes and exclusive PLAYER state audience. Checkpoint 977c8eed adds registered real-connection ingress, stale/outsider refusal and recipient-private views, plus STARTED views in the actual M6 preparation case; the new solo batch has its explicit cleanup hook.
- `ServerLobby` now owns the service on the production server, ticks after imports, publishes only through the gateway to admitted recipients, and cancels transient preparation before `prepareSave` on stop. Names retained for final disconnect views are bounded by the actual roster. Unresolved cleanup propagates rather than reaching the normal persistence call.
- Registered lobby intents/state in `ModPayloads`, inventory and audience checks. Oversized/malformed intent bytes are consumed without allocation above the cap and arrive as a bounded violation. Connection authentication, existing ingress budgets and violation counting are shared with commands; T11 retains its full security acceptance. User-visible refusals use bounded translated messages, never backend exception text.
- T3b.3 checkpoint 3dc7f0d3 specifies refusal of the legacy solo payload while a lobby owns start. The production `ServerPlayer` solo entry (payload and command) now shares the one-active-match guard; explicit UUID/test placers retain the M6 two-isolated-matches harness. This is not removal of developer/test registry capability.
- **Pending:** combined-source verify, actual service-driven slow preparation/cleanup, full twenty-seed same-source AI gate. T3b.3's four-player start/deadline and legacy-entry reconciliation, T4 client reset/rendering, and T5 durable roster/launch restore remain incomplete. No task/card is marked complete by this integration checkpoint.

## 2026-11-16 — M7: T3b.2 bounded wire values (dev/lev1pes/m7)


- Split the oversized parent into preparation/backend, protocol/lifecycle adapters and four-player acceptance; parent T3b and the 5/28 completion count remain unchanged.
- Added test-first wire contracts in 40b63756: all six intent shapes (including both ready values), private four-member views in every phase, field/list bounds, detached collections, truncation and 100,000 seeded malformed inputs for each decoder. The intent schema contains no connection UUID or authoritative occupant assignment.
- Implemented detached `LobbyConfiguration`, sealed `LobbyAction` and recipient `LobbyState` using existing bounded wire primitives. Configuration reuses the aggregate's seat/faction consistency rules. Explicit version/op/enum codes reject unsupported messages; decode failures stay `WireException`. Views carry names, player seats, self and authority/readiness flags; UUIDs remain server-side.
- **Pending:** cloud verification. Backend verify 43957222786 remained queued without a job while this next step was prepared; combined-source verification supersedes it. These values are not registered payloads and install no network admission or global service.
- Test-first d6e72867 specifies intent translation and recipient projection. `LobbyIntents` assigns the authenticated sender on open/join and preserves server occupants during edits; `LobbyViews` refuses outsiders before display-name lookup. Actual gateway publication and tick/stop integration still require engine tests.

## 2026-11-16 — M7: Connect the real lobby backend and avoid matrix dependency stampedes (dev/lev1pes/m7)


- Verify 43952117807 on 504a73a1 passed 2,651 canonical cases with zero failures/errors/skips. Full-ci 43954269214 passed functional slow/core replay; its actual preparation/cancellation GameTests passed (6.372 s / 1.585 s). The full AI gate is not green: seeds 10 and 15 failed before tests because Maven Central returned HTTP 429 while compiling build-logic.
- Test-first checkpoint 1905e9f4 replaces the direct positive preparation call with authenticated `LobbyService` and the real `LobbyBackend`, retaining all import, authority, commander and private initial-frame assertions. Verify 43956229197 failed at compilation with the expected missing `LobbyBackend`; all 1,944 reported core cases passed and no backend acceptance is inferred.
- The backend checks actual online membership, owner/operator permissions, occupied seats and retained active/faulted runtimes; it uses the same no-allocation preflight as preparation and requires an explicit private-state publisher. The fast fixture also checks actual operator authority and invalid preflight before allocation. No global service, lobby payload or shutdown hook is claimed yet.
- The matrix now restores Maven dependency artifacts packed by its own successful functional job. This removes twenty simultaneous downloads of identical dependencies without replacing source compilation, assertions, replay, the twenty seeds or the aggregate evidence gate. Only dependency modules are shared; no credentials or project outputs are archived.
- **Next:** verify the backend and exercise its service-driven map start in slow GameTests; obtain a complete same-commit AI gate on the repaired route. T3b remains incomplete.

## 2026-11-16 — M7: Complete registration of the preparation batches (dev/lev1pes/m7)


- Verify 43950556665 on 7bc8aa1a correctly rejected all three new batch names because their mandatory `@AfterBatch` hooks were absent (QA-04.6); 1,944 core cases passed and no engine acceptance is inferred.
- Added explicit hooks for `lobby_preflight`, `map_lobby_start` and `map_lobby_cancel`, each using the standard shared cleanup and end-of-batch verification. Reviewed the generator's complete rejection/registration path: each solo batch now has one case and a hook. No isolation, cleanup or report guard was weakened.
- Strengthened the invalid-civ fixture with actual connected members, so an unrelated missing-player rejection cannot make that check pass. Subsequent AI matrices now wait for functional slow/core success before consuming long-runner capacity; the complete twenty-seed gate is unchanged.
- **Next:** verify the corrected registration and real preflight; then run the mandatory full slow/soak against this runtime source. These are concrete fixture corrections, not retries of unchanged code.

## 2026-11-16 — M7: Correct the preparation test's isolated batch (dev/lev1pes/m7)


- Verify 43768987265 on 33728b65 compiled the implementation, then the generator correctly rejected the new solo preflight test in the shared `default` batch (QA-04.5). Its engine suite did not run; 1,944 canonical core cases passed. This is a test declaration error, not an accepted runtime result.
- Assigned the test its own `lobby_preflight` batch, retaining `solo`, the timeout and every assertion. No isolation guard or gate was changed.
- **Next:** full verify of the corrected fixture; only then launch complete slow/soak for the new runtime path.

## 2026-11-16 — M7: Implement real M6 preparation and atomic admission (dev/lev1pes/m7)


- Test-first cloud verify 43767063415 on 89efdf1a failed at GameTest compilation for absent `LobbyPreparation`, as intended; 1,944 core cases passed. Implemented actual map/scenario/template preflight, import allocation, queued first-tick authority/admin setup and checked command replies before admission.
- A fresh importing runtime accepts only trusted admin initialization after authority is queued; ordinary player submissions remain refused. Prepared terrain/starts/templates are checked again before entering commanders and sending match_join. The real test also requires initial unit/faction/building frames for both members and none for an outsider.
- Cancellation disposes the partial runtime and drops unsent data without resetting the incoming violation limiter. Failed begin with retained runtime state, or explicitly incomplete cleanup after registry removal, keeps the service frozen rather than advertising safe retry; two new service counterexamples cover these cases. Original and cleanup failures remain linked.
- Production preparation refuses non-identity player/faction layouts until T8 installs their command/client/recipient routing; the canonical co-op plan remains tested independently. This is a safe intermediate boundary, not a cut to M7 or completed T3b. Global service/shutdown wiring and private lobby intents/state remain to be installed before production use and whole-card acceptance.
- **Next:** cloud verify of this implementation, then full slow/soak on the same source after compile/fast gates pass. Continue with the actual backend/protocol integration; no owner decision is pending.

## 2026-11-16 — M7: T3b real preparation test-first checkpoint (dev/lev1pes/m7)


- Added real-world engine contracts for the shipped M6 map/scenario: initialization before two commander admissions, member-only match_join delivery, invalid preflight before the world allocator, and cancellation of an importing partial runtime.
- `LobbyPreparation` is intentionally absent. Tests use the existing MockViewer and the M6 placer seam, not a substitute runtime or a network stub. Verified the relevant Minecraft/NeoForge 21.1.264 connection, permission and GameTest callback APIs in the source artifact.
- **Next:** inspect the expected missing-API cloud result, implement the preparation transaction and queued import initialization, then full cloud verify/slow/soak. Private lobby intents and roster payloads remain separate required T3b work.

## 2026-11-16 — M7: Full cloud soak repaired and preflight verified (dev/lev1pes/m7)


- Full-ci [43763260481](https://github.com/o-e-lytvynskyi/strategos/actions/runs/43763260481) on 6043f74e passed every constituent job and `complete-soak`. Independently read its aggregate manifest: exact seeds 1..20, 20 completed matches, 896,421 game ticks, 17 conquests/3 full-limit matches, one commit, all per-seed XML/log hashes verified. Its checker has eight counterexample tests; 24 slow GameTests, 21 core slow cases and 200 core replay seeds also passed. The inherited 25-minute cancellation is resolved without shrinking the workload or changing its simulation assertions.
- Cloud verify [43765638626](https://github.com/o-e-lytvynskyi/strategos/actions/runs/43765638626) on f1260963 passed: 2,648 canonical cases, zero failures/errors/skips, all seven preflight contracts. Earlier smoke 43763264065 is green; all six PNGs were inspected and no golden changed. The later matrix concurrency cap is scheduling only; all twenty seed jobs and aggregate evidence remain mandatory.
- The runtime first-tick/admission step from 263a137b is now verified through the unchanged production code on 6043f74e; the later pure preflight changes no running tick, core kernel or codec. No JMH/baseline claim is inferred from functional cloud timings.
- **Next:** real M6 allocation, pending import initialization, commander admission and rollback, then private lobby protocol; T3b remains unchecked. No owner input or permission is needed for this authorized continuation.

## 2026-11-15 — M7: Implement validated M6 lobby launch preflight (dev/lev1pes/m7)


- Cloud verify 43764218449 on b9772439 failed at unit-test compilation for the absent `LobbyLaunchPlan`, as intended; 1,944 core cases passed. Implemented the immutable preflight via actual M6 `ScenarioSetup.commands`, `SkirmishSetup` resource presets and shipped AI level resolution.
- A frozen ready lobby now yields one initialization per economy faction, distinct player bindings, locked teams, the chosen play/population rules and a frozen template-set hash. Unsupported map/scenario capacity, civ assets, templates or controller combinations are rejected before allocation. Closed factions receive no starting assets. Seven contracts include the real shipped Hard AI strategy.
- Reserve hosted-runner capacity for development by capping subsequent AI matrices at 16 parallel jobs; all twenty seeds and the aggregate coverage gate remain mandatory. The first complete route invocation continues undisturbed on 6043f74e.
- **Next:** full cloud verify for preflight, finish monitoring all twenty seeds, then implement the M6 allocation/preparation/admission backend and private protocol. No world start or payload is certified by this pure plan.

## 2026-11-15 — M7: Cloud route preliminary gates green; T3b launch-plan checkpoint (dev/lev1pes/m7)


- Cloud verify 43763256587 on 6043f74e passed: 2,641 canonical XML cases, zero failures/errors/skips, including all three seed-range contracts. Full-ci's evidence-checker counterexamples and slow/core job passed; all twenty AI jobs are still running and the aggregate is not accepted yet.
- Headless smoke 43763264065 passed on linux-llvmpipe. Inspected all six generated/candidate PNGs: scene visible, no black frames or new visual defect. No golden was changed.
- Added six test-first launch-plan contracts using the real M6 scenario command builder: four co-op members/two faction initializations, map/scenario capacity, supported civilisation, frozen readiness and map identity, resource scaling/closed seats, invalid templates, and AI/human controller conflicts/script requirements.
- `LobbyLaunchPlan` is intentionally absent at this checkpoint. **Next:** inspect its cloud missing-API result, implement pure preflight, then the actual M6 preparation backend and private protocol. The complete AI soak remains monitored independently on 6043f74e.

## 2026-11-15 — M7: Implement the complete cloud soak route (dev/lev1pes/m7)


- Cloud test-first checkpoint 43762586891 on e3463a9b failed at unit-test compilation for the absent `AiSoakSeeds` selector; 1,944 core cases passed. Implemented validated seed ranges afterward; default seeds remain 1..20, with the same 45-game-minute limit and replay/fault assertions.
- Full-ci now runs its original slow/core replay gates separately from twenty isolated AI seed jobs. Every AI job must produce one successful case, exactly its requested completed replay, and a same-commit manifest; an aggregate gate checks all twenty artifacts and their original XML/log hashes. Missing/duplicate seeds, mixed commits, skipped/failed/empty/truncated XML and incomplete logs have explicit checker counterexamples.
- Complete/incomplete AI logs and crash reports are archived, unlike the inherited route. Pinned download-artifact v8.0.2 to the commit verified against the official release/ref/action.yml. No production dependency or simulation behavior changes.
- **Next:** full cloud verify, complete sharded slow/soak, and headless smoke for the build/workflow change. Do not accept the route or runtime step until the full evidence set is green.

## 2026-11-15 — M7: Continue with deterministic cloud soak sharding (dev/lev1pes/m7)


- Operator explicitly requests continuation without another permission pause. Main remains d39069e7; the worktree was clean and no other session lock exists.
- Test-first contract: default seed range remains 1..20; twenty single-seed shards cover exactly that range; invalid/overflowing ranges and indices are refused. Added GameTest output to the unit-test classpath only so the pure test-harness selector can be checked without shipping it in the production jar.
- **Next:** cloud missing-selector checkpoint, then bounded per-seed jobs, complete XML/log coverage validation, and full cloud gates. No simulation duration, assertion or local default seed coverage is reduced.

## 2026-11-15 — M7: Runtime verify/slow passed; cloud soak route cannot finish (dev/lev1pes/m7)


- Cloud verify [43759504619](https://github.com/o-e-lytvynskyi/strategos/actions/runs/43759504619) on 263a137b passed: 2,638 canonical XML cases, zero failures/errors/skips; all 11 service contracts and four runtime admission/setup/replay GameTests ran. No new ErrorProne/NullAway finding is present in the changed code; the reported warnings name unchanged core tests/fixtures.
- Cloud full-ci [43759507763](https://github.com/o-e-lytvynskyi/strategos/actions/runs/43759507763), same checkpoint: `verifySlow` completed (24 GameTests, L3 wall time 427.149 s; 21 core slow cases), and the 200-seed core replay soak passed. Its 245 canonical cases have zero failures/errors/skips. The M6 AI soak began, but produced no final XML before runner cancellation.
- GitHub's job annotation is explicit: `The job has exceeded the maximum execution time of 25m0s`. The run is cancelled, not a passing verifySoak. M6 added `:mod:runGameTestSoak` (20 AI matches); its accepted M6 report records 3 h 13 min for verifySoak, while the existing cloud full-ci still has its older 25-minute whole-job bound. Its artifact paths also omit `gametest-soak/logs`.
- **Stop:** developer procedure §8, environment failure: the only currently configured cloud route cannot complete the required gate. The operator requires cloud tests, so no local fallback, shortened seed set, relaxed assertion or blind rerun was used. The runtime step stays WIP, T3b stays unchecked, and the PR stays draft. All launched runs have ended.
- **Next:** provide a cloud execution route for all 20 unchanged AI seeds with per-seed evidence and preserved logs (recommend deterministic sharding and an aggregate coverage check), then finish T3b's actual M6 start/backend and private payload integration. This does not open later cards or accept art/owner decisions.

## 2026-11-15 — M7: T3b runtime authority/admission implementation (dev/lev1pes/m7)


- Test-first cloud verify 43759001528 on d94284ac failed at GameTest compilation for the absent `initializeDiplomacy` API, as expected; 1,944 canonical core cases passed. No runtime test acceptance is inferred from that checkpoint.
- Added single-use authority setup for a fresh, unseated runtime; the normal first tick journals it before commands. Admission is refused while authority is queued. Thereafter primary bindings, not the economy faction count, validate player slots; legacy unbound-seat and administrator behavior are preserved.
- Four engine cases cover four players/two factions, early admission without a partial seat, duplicate/late setup, wrong faction count without consuming the setup slot, unchanged legacy refusal and replay to the live hash.
- NET-02 is now `in_progress` in the overview and card: resumed implementation follows the operator's 2026-11-15 instruction to finish M7, within the existing specification. No card acceptance, new roadmap scope or art/owner decision is implied.
- This runtime queue is transient: the production preparation backend must cancel on server stop until T5 covers its persistence. No production start, C2S endpoint, client snapshot privacy or whole T3b acceptance is installed by this step. Recorded the admission/persistence boundary in the lobby KB.
- **Next:** cloud verify plus verifySlow/verifySoak on this exact checkpoint; only accept after all required gates finish. Then implement the production M6 preparation backend and private protocol.

## 2026-11-15 — M7: T3b runtime admission test-first checkpoint (dev/lev1pes/m7)


- Added three engine regressions: four distinct player seats controlling two economy factions, single-use first-tick authority installation, and preserved refusal of unbound legacy seats without partial roster changes.
- `MatchRuntime.initializeDiplomacy` is intentionally absent in this checkpoint. These tests establish runtime/registry integration, not mock-client transport or whole-lobby start acceptance. Verified GameTest sequence APIs in the NeoForge 21.1.264 source artifact.
- **Next:** inspect the expected missing-API cloud failure; install the bounded runtime setup path and diplomacy-based seat validation; verify/slow/soak in the cloud before accepting this tick-boundary step.

## 2026-11-15 — M7: T3b authority/preparation service implementation (dev/lev1pes/m7)


- Test-first cloud verify 43757256933 on 193c84b7 failed at `:mod:compileTestJava` because `LobbyService` did not exist, as intended; this is not a runtime failure.
- Added authenticated lobby admission/edit/readiness and a frozen preparation transaction behind a backend boundary. Only admitted online members receive state; client configuration cannot assign UUID occupants. A failed/disconnected preparation cancels partial runtime state before readiness resets; failed cleanup keeps the lobby frozen instead of admitting another launch.
- Added asynchronous failure and cleanup-failure cases (11 service contracts total). The production M6 backend, payload registration/client projection and real mock-player start remain unimplemented; this code alone does not close T3b or certify networking/privacy at runtime.
- Cloud verify [43757985631](https://github.com/o-e-lytvynskyi/strategos/actions/runs/43757985631) on f9f002d2 passed: 2,634 canonical XML cases, zero failures/errors/skips, all 11 new service contracts. This pre-match service changes no engine API, payload, running simulation tick or core hot path.
- **Next:** test-first runtime authority installation and player-slot admission, then M6 start/backend and private payload integration. T3b remains unchecked.

## 2026-11-15 — M7: T3b service test-first checkpoint (dev/lev1pes/m7)


- Added nine L2 service contract tests for host authority, member-only publication, authenticated readiness, occupied-seat/duplicate-member rejection, configuration invalidation, validation before allocation, frozen single preparation, allocation rollback, disconnect cancellation and the one-active-match restriction.
- `LobbyService` is intentionally absent at this checkpoint. The cloud compilation must fail for that missing API before implementation; this is not runtime acceptance. Production M6 import, admission/payloads and mock-player start remain required parts of T3b.
- **Next:** inspect the cloud red checkpoint, implement the service and its M6 backend, then full required gates.

## 2026-11-15 — M7: Reconcile delivered M6 before resuming T3b (dev/lev1pes/m7)


- Fetched main at d39069e7 (PR #55, M6 delivery); reconciled snapshot composition with schema-4 diplomacy, preserving M6 research progress, statistics and vision in compatibility constructors and `withDiplomacy`.
- Added a regression for installing authority over populated M6 fields; stance absence remains checked alongside required diplomacy and optional M6 state.
- Owner requests all tests in the cloud. This merge checkpoint is not accepted until full cloud verify reports pass. M6 runtime dependencies are now available; final art/MVP acceptance prerequisites still require their own evidence.
- Cloud verify [43756194393](https://github.com/o-e-lytvynskyi/strategos/actions/runs/43756194393) on 213d0564 passed in 7m 22s: 2,623 canonical XML cases, zero failures/errors/skips, including the new composition regression and 11 diplomacy cases. No engine API, network path or running tick hot path changed in the conflict resolution.
- Roadmap validation: 245 cards, zero problems. Claims validation inherits one main record error: PR #55 is merged but the M6 branch file remains `ready for review`; the maintainer owns that status correction.
- **Next:** production lobby/start integration (T3b), test-first in the cloud.

## 2026-10-30 — M7: T3a accepted; ready work exhausted (dev/lev1pes/m7)


- Cloud verify 41057526203 on 0f0ae4a passed in 9m 3s: 2,321 canonical cases, zero failures/errors/skips; all 12 MatchLobbyTest cases ran. The model uses no engine API or world mutation, adds no payload and touches no running simulation hot path; its exact L1 contract plus full verify is the required foundation evidence. Real mock-player admission/start/privacy and lobby L4 remain T3b/T4 gates.
- Covers four-member acknowledgements of one configuration, stale-ack rejection, co-op field consistency, immutable canonical views, reset/no-op rules and preparation/rollback. AFTER-M6 marker in MatchLobby names real setup validation, atomic freezing and partial-world cleanup still needed in LobbyService. Added the lobby-readiness KB entry.
- **T3a complete (5/28).** T3b requires M6 MATCH-02, which is still unmerged/assigned separately. T4/T5/T6/T8/T9 and later networking tasks follow that production/test-kit chain; T7 also needs M6 MATCH-03 and a safe frozen-damage provenance policy (new KB finding); AI/HUD/final performance need their M6 deliveries; art/floating-platform work retains the MVP/owner/date gates. No further implementation task in the current dependency matrix is ready.
- **Stop:** strategos-dev §8, "nothing is ready". This is the missing runtime prerequisite, not a wait for assignment approval or D-20. All launched cloud runs are finished; the branch and draft PR remain the continuing M7 claim, with no main merge or whole-M7 acceptance implied.

## 2026-10-30 — M7: T3a implementation after the missing-API checkpoint (dev/lev1pes/m7)


- Cloud verify 41056261681 failed at mod test compilation because MatchLobby did not yet exist, as expected; 1,686 core cases had passed. This is the preserved test-first checkpoint, not a runtime failure or a hand-in.
- Installed an immutable bounded lobby aggregate with canonical seats, UUID uniqueness outside core, explicit player/faction separation, co-op faction consistency, readiness invalidation and preparation/rollback. It performs no world mutation, network admission, asset lookup or production start.
- Refined ready intents to require the observed configuration revision. State revision still advances on every real update; configuration revision changes only for actual settings changes/rollback, so peers may confirm one configuration concurrently. Added the stale-acknowledgement regression before installing that API. All changes are bounded pre-match logic, not a running simulation hot path.
- AFTER-M6: authenticated LobbyService must validate the real supported setup, freeze it atomically with this value, invoke M6 and clean up partial world state. T3a alone does not prove NET-02 admission/privacy/start acceptance. Full cloud verify is required before acceptance.

## 2026-10-30 — M7: T3a test-first checkpoint (dev/lev1pes/m7)


- Published independent lobby-contract tests before MatchLobby exists: canonical detached configuration, player/member/faction bounds, shared-faction consistency, readiness invalidation/no-op updates, open seats/AI, and preparation/rollback. No network payload, player admission, match creation or asset choice is installed.
- T3a starts after the accepted T2b checkpoint 9a8ab27. The expected initial cloud compilation failure establishes the missing API; implementation follows those contracts. Hosting is the owner's accepted D-20 choice; actual production start remains AFTER-M6 in T3b.

## 2026-10-30 — M7: T2b accepted; advance to T3a (dev/lev1pes/m7)


- Standard L6 41048400982 passed in 59m 51s: all 22 required GameTests, 27 JMH configurations, 19 passing and two existing report-only scene reports, no invalid report. Foreign CPU mean windows were 0.002102–0.006453; idle ratio 0.270785/0.30, path D p99 0.825912 ms/6 ms, protected-lookup ratio 2.412562/3.0. Current accepted validity policy applies, no threshold or native reference changed.
- Combined current task evidence is complete: verify 41051799948 (2,309 cases), core slow/soak 41050854156 (216), matched server slow 41048580649 (19 M7 cases, identical control set), paired JMH 41051803906 (27 matching configurations, unchanged allocation/time/validity gates), L4 smoke 41054233370 (three inspected original frames and three candidates). All have zero failures/errors/skips where applicable. Earlier red/interrupted evidence remains unchanged in this log.
- The standard server/perf source 42032ea has identical production runtime to the final verified checkpoint e7a75bd. Its JMH allocation evidence is superseded by the repaired identical-probe paired experiment; the probe-only change does not modify the GameTest/perf runtime. No aggregate failed job is relabelled as passed.
- Removed temporary paired slow/core-only/JMH workflow modes and their concurrency branches after collection. Standard nightly command, 25-minute job bound and ten-minute server task bounds are unchanged; standard perf retains only its documented 90-minute aggregate resource window. Telemetry/log retention remains.
- **T2b.1 and T2b.2 complete (4/28).** Proceeding to T3a contract tests before implementation; no M7 feature card or full multiplayer acceptance is declared complete by these foundations. PR #34 stays draft.

## 2026-10-30 — M7: profiler repair validated without relaxing gates (dev/lev1pes/m7)


- Verify 41051799948 on e7a75bd passed in 8m 25s: 2,309 canonical cases, zero failures/errors/skips, including the four new Linux counter tests. Core slow/soak 41050854156 completed 216 cases in 4m 23s; server slow 41048580649 completed all 19 M7 cases within its original ten-minute task bound. These complete components are separate raw runs, not a relabelled pass for the older interrupted aggregate jobs.
- Paired JMH 41051803906 passed all 27 matching configurations with the identical measurement repair on both sides. Maximum runtime ratio 1.099172; StateHash 1.000098 and Motion 1.000922. Both sides had valid cumulative CPU telemetry (maximum per-benchmark mean 0.007754/0.005631 against 0.10) and zero observed steal.
- Non-event GC allocation rate fell from about 0.208 MB/s to 0.0073 MB/s; candidate StateHash 0.166 B/op, Motion 2.452, Spatial 0.037 and ShotHash 0.236. Every existing kernel allowance passed. No acceptance threshold, background allowance, production kernel or approved reference changed. See the new JMH-profiler KB entry for the source/experiment distinction.
- Full standard L6 41048400982 and required tooling L4 smoke 41054233370 are still pending; both T2b checkboxes remain open until their evidence is accepted.
- L4 smoke 41054233370 subsequently passed in 3m 16s under Linux llvmpipe/Xvfb, result.ok=true. Inspected all three full-resolution frames and their three resized candidates: rendered terrain/units present, no black frames. The smoke scenario has no approved golden frames (empty diff frame list); this is client/tooling smoke evidence, not golden or M7 lobby acceptance. Standard L6 remains pending.

## 2026-10-30 — M7: D-20 hosting decision received (dev/lev1pes/m7)


- The owner explicitly selected dedicated servers plus Open to LAN through the same service, with one active match per server, in this session. Recorded the decision in the M7 card/spec; dedicated-server tests remain authoritative, multiple-match discovery stays outside M7. Main STATE remains the maintainer's record to reconcile.

## 2026-10-30 — M7: matched slow passed; Linux profiler allocation defect (dev/lev1pes/m7)


- Matched server run 41048580649 passed on both sides: main 7m 24s, M7 7m 55s, identical 19-case sets, no failures/errors/skips, original ten-minute bounds. Previous interrupted runs remain evidence; a server runtime regression was not established by this control.
- Paired JMH 41048405027 failed the unchanged allocation gate, not the 15% timing or validity gate. All 27 configurations matched; maximum timing ratio 1.061640, CPU load valid on both sides. Five kernels showed essentially identical unexpected allocations in main and M7: steady GC allocation rate about 0.208 MB/s (e.g. Motion 116.49/115.91 B/op), pointing to shared measurement overhead rather than M7's runtime.
- The newly delivered InternalProfiler invokes the Linux MXBean CPU-load reader inside GC measurement callbacks. Replace that Linux path with reusable-buffer cumulative /proc counters, keeping the same validity limit, unavailable verdict and non-Linux behavior. Regression coverage checks counter semantics, malformed/overflowing input and bounded sampling allocation. No allowance, threshold, kernel code or approved baseline changes.
- Next paired measurement applies the identical measurement-only repair to both pinned main and candidate, retaining the control patch and source digests. This isolates runtime differences and tests whether the shared profiler caused the observed allocation rate; no pass is claimed before that experiment completes.

## 2026-10-30 — M7: operator resumed T2b and M7 (dev/lev1pes/m7)


- The operator explicitly resumed T2b to completion and then available M7 work. The previous stop and its three failed slow attempts remain recorded; this resume starts a fresh investigation, not an unchanged retry.
- Integrated main 8111c0a, including delivered PR #30 and accepted ADR-0026 part B. Resolved shared persistence conflicts by retaining schema-4 authority plus main's stable-template implementation, review cleanup in ContentTests and ADR-0027's ended-match consequence. No released fixtures changed.
- Added a temporary opt-in matched slow job: current main 8111c0a and M7 on one runner, both built before measurement, then sequential unchanged ten-minute server gates. Both exit statuses and logs are preserved even if the first gate fails. This diagnoses server/harness timing before selecting a fix; new main's validity rules apply unchanged.
- Reintroduced temporary paired JMH against delivered main 8111c0a so both sides use ForeignLoadProfiler and the current validity gate. Standard cloud L6 is rerun under the accepted policy; old Linux passes are not silently relabelled as current-policy acceptance.
- Diagnostic run 41048334339 stopped during checkout of the abbreviated control SHA; no build or test executed. Pinned the full 40-character SHA for actions/checkout, as in paired JMH; preserved the failed setup evidence.
- Current merged-head verify 41048293613 passed in 8m 37s, 2,305 canonical cases with no failures/errors/skips. Isolated core slow/soak is collected separately from the matched server run; acceptance requires both complete components, with their original task bounds and all cases present. This is task-level evidence, not a claim that the old aggregate full-ci failures passed.

## 2026-10-30 — M7: full cloud L6 passed, checkpoint and stop (dev/lev1pes/m7)


- [Standard perf 40972197958](https://github.com/o-e-lytvynskyi/strategos/actions/runs/40972197958) on 33ecb12 passed in 1h 1m 55s. The server log explicitly confirms all 22 required tests passed; all 27 JMH configurations completed. The 21 scene reports contain 19 `pass` and two unchanged `report-only` verdicts (page capture/publication and viewer bytes), no failed/invalid report or CPU-counter validity reason. Nested report-only metrics retain their existing policy.
- Measured foreign CPU ranged from 0 to 0.009142 (0.9142%); idle/moving ratio 0.218495 against 0.30, path D p99 0.484812 ms against the unchanged Linux CI limit of 6 ms, protected-lookup ratio 1.162653 against 3.0. This is full standard Linux CI evidence with factor 3, not native Mac or final multiplayer PERF-10 acceptance.
- Runtime sources are unchanged since the verified/measured 33ecb12 checkpoint. Later commits only record results and adjust diagnostics. Records checks pass: 14 claims, 245 cards, zero problems. No performance reference or threshold was changed.
- **Stop:** strategos-dev §8, "a task fails three times". The slow gate failed in three honest attempts, including true process isolation; T2b.1/T2b.2 remain open (2/27 steps complete). All launched cloud runs and local monitors are finished. The branch is pushed, PR #34 remains draft, and no merge/approval or full-M7 completion is claimed. On resume, investigate a matched server control and harness timing; later M7 runtime work retains the documented M6/hosting dependencies.

## 2026-10-30 — M7: third slow failure, isolation did not explain the deadline (dev/lev1pes/m7)


- [Full-ci 40975691944](https://github.com/o-e-lytvynskyi/strategos/actions/runs/40975691944) completed core slow/soak successfully in 3m 48s (216 cases, no failures/errors/skips), then started server slow in a separate Gradle process. The server again hit its unchanged ten-minute timeout; 18/19 server cases had completed.
- `map_fifty` started at 00:02:53 UTC and was interrupted at 00:04:31, after about 97 seconds. The earlier prerequisite control finished that scenario in roughly 105 seconds, but on a different runner; these timings cannot establish a runtime regression or justify a relaxed deadline.
- Retained 898 vmstat intervals: mean runnable queue 2.31, idle 51.26%, zero observed CPU steal. Core workload overlap is not a sufficient explanation because this run eliminated it. Paired core JMH remains green, but does not certify server/harness performance.
- Removed the ineffective diagnostic scheduling changes; retained vmstat and slow-server logs, the original gate command, every test and every timeout. No fourth slow attempt or new feature task is started under strategos-dev §8. Both T2b steps remain unchecked; standard L6 was already running and will be collected before stopping.
- A resumed investigation should compare the prerequisite and candidate server suites on one cloud host, inspect scenario/tick/terrain/GC timing, and preserve failed evidence. No new baseline or threshold is proposed from the current data. Other M7 runtime tasks still need M6/D-20 or later multiplayer dependencies; QA-14 has its own MVP/date gate and branch.

## 2026-10-30 — M7: scheduling hypothesis not yet isolated (dev/lev1pes/m7)


- [Full-ci 40974064459](https://github.com/o-e-lytvynskyi/strategos/actions/runs/40974064459) again hit the ten-minute server timeout, after 216 passing core cases and 18/19 finished server cases. `map_fifty` had 38 seconds before termination. The logs still show core soak executing during the server run despite `--no-parallel`; the attempted isolation was ineffective.
- Retained vmstat: 777 intervals, zero CPU steal, mean runnable queue 3.79, mean idle 33.04%; these whole-machine counters cannot attribute load to the mod or core soak individually.
- Split the existing required tasks into two separate Gradle invocations: core slow/soak completes before server slow starts. Added slow-server logs to retained artifacts. No test, timeout, threshold or workload change. The two unsuccessful runs remain recorded; the next run tests actual process isolation.
- Fetched main at this checkpoint: zero commits behind 134271f.

## 2026-10-30 — M7: paired JMH accepted, diagnostic workflow removed (dev/lev1pes/m7)


- [Paired JMH 40972202260](https://github.com/o-e-lytvynskyi/strategos/actions/runs/40972202260) passed on 33ecb12 against pinned prerequisite 0debda5 on the same runner. Both sides contain 27 matching configurations with equal measurement/JVM settings; the unchanged 15% and allocation comparator passed.
- Maximum candidate/control time ratio was 1.050607 (`CrossingBench.cross384`); codec encode ratio 1.013487. Each JMH took about 8m 42s. vmstat retained 522 control and 521 candidate intervals, zero observed CPU steal on either side, mean idle 67.33%/67.19%. These are supplemental Linux results, not native Mac baseline acceptance or a baseline promotion.
- Removed the temporary opt-in paired job/input and its mode-specific concurrency after collecting its complete evidence. Standard perf keeps its original command/measurements and the documented 90-minute aggregate resource limit. Isolated slow/soak run 40974064459 and standard perf 40972197958 remain pending; T2b steps stay unchecked.

## 2026-10-30 — M7: slow gate timeout and isolated scheduling (dev/lev1pes/m7)


- Merged-head verify [40972188768](https://github.com/o-e-lytvynskyi/strategos/actions/runs/40972188768) passed in 8m 49s: 2,303 canonical cases, zero failures/errors/skips.
- Full-ci [40972193346](https://github.com/o-e-lytvynskyi/strategos/actions/runs/40972193346) failed at the unchanged 10-minute `runGameTestSlow` timeout. Core slow/soak passed all 216 cases; 18 of 19 server cases had finished, with `map_fifty` starting only 17 seconds before termination. No full slow pass is claimed.
- The logs show core soak concurrent with the server on the two-core runner. The prerequisite control completed the same server suite, including `map_fifty`, in the earlier green run 40941840635. Neither observation proves a runtime regression or excludes one.
- Changed full-ci scheduling to `--no-parallel` and added retained vmstat evidence to test the contention hypothesis. All tests, scene lengths, individual timeouts and the 25-minute job limit are unchanged. The failed run remains evidence; no unchanged retry.

## 2026-10-30 — M7: functional authority gate passed, main synchronized (dev/lev1pes/m7)


- Verify 40970846751 on 82ee012 passed in 9m 2s: 2,303 canonical XML test cases, zero failures/errors/skips, including ten core authority cases, two journal-input cases, the NBT authority round trip and both schema-4 fixture readers. Existing shot/stance allocator/hash assertions pass with the mandatory authority-only JSON block.
- Merged main 134271f. Incoming changes are CI dependency-graph submission, security documentation and its branch record; `git diff` confirms zero core/mod runtime changes relative to the verified checkpoint.
- **Next:** final merged-head verify/slow/soak, complete 22-scene L6 under the corrected Actions resource limit, and pinned same-host JMH with the unchanged 15%/allocation gate. Both T2b checkboxes stay open until accepted.

## 2026-10-30 — M7: resumed after usage interruption, schema-shape compatibility (dev/lev1pes/m7)


- The operator resumed after the automatic approval reviewer hit a usage limit. No blocked action was bypassed; the same reviewed cloud-read route succeeded on resume.
- Previous verify 40954525926 on 52a563c ran 1,913 canonical cases: two failures, zero skips. All ten new MatchDiplomacyTest cases, both input-codec cases and all sixteen foundation cases passed. The two failures were old shot/stance tests asserting that an unused `play` block is absent; schema 4 now requires authority there.
- Refined those assertions to require exactly the `diplomacy` key while leaving allocator-history, stance, round-trip and hash assertions intact. No scenario, check, fixture or performance criterion is removed.
- **Next:** complete cloud verify, then slow/soak, full L6 and the pinned same-host comparison.

## 2026-10-29 — M7: T2b.2 static-check correction (dev/lev1pes/m7)


- Verify 40953293646 on b1239f5 reached ErrorProne and failed `OperatorPrecedence` under the unchanged `-Werror` policy: mixed `||`/`&&` in value equality needed explicit grouping. Added parentheses; no warning was suppressed and no test case had run in that attempt.
- **Next:** third implementation verification attempt. If it fails again, stop this task line under the developer procedure and record the concrete result.

## 2026-10-29 — M7: T2b.2 compilation correction (dev/lev1pes/m7)


- Implementation checkpoint e340d0f failed verify 40952453183 at core compilation: the setup diagnostic omitted MatchLog.warn's required simulation-tick argument. No test cases ran. Verified the actual signature and corrected the call; no check or threshold changed.
- **Next:** complete cloud verify before starting the expensive post-implementation gates.

## 2026-10-29 — M7: T2b.2 test-first and implementation (dev/lev1pes/m7)


- Test-only checkpoint ac81511 failed cloud verify 40951563816 at compilation because the new setup/query/hash APIs were absent, as intended; zero test cases ran. Added the implementation after inspecting that failure.
- MatchState now owns immutable authority; MatchQueries exposes a detached view. Trusted locked setup is canonicalized, journaled with bounded tag 9, and accepted only once on tick 1. Legacy identity hashes are preserved, with a primitive mixer for non-default authority.
- Schema 4 carries immutable authority in Play, requires its block, migrates old schemas to identity, and validates bounded/canonical data. Existing schema-1/2/3 fixtures remain untouched; new JSON/NBT v4 fixtures/readers are append-only. Added ADR-0028 and a source AFTER-M6 marker for outcome/statistics reconciliation.
- **Next:** cloud verify/slow/soak, full standard perf under the corrected runner limit, and pinned same-host JMH. Both T2b steps remain unchecked until required acceptance completes.

## 2026-10-29 — M7: composition gates and CI execution limit (dev/lev1pes/m7)


- Composition 0debda5: verify run 40941835647 passed in 5m 48s with 2,288 canonical XML cases; full-ci 40941840635 passed in 10m 21s with 235 cases. Both have zero failures/errors/skips.
- Standard perf run 40941845938 was cancelled by the GitHub job limit: annotation explicitly says maximum execution time 55m0s. It completed 27 JMH configurations and 16/22 GameTests, with 14 passing perf reports plus one report-only byte report. No full L6 pass is claimed.
- GitHub cancelled during map setup for the next scene; JMH started at 19:42:52 UTC, speed ratio at 19:51:26, and 22 GameTests at 19:52:41. The job ended at 20:33:16. This is the aggregate runner deadline, not evidence of a per-test budget failure.
- Raised only the aggregate Actions resource deadline to 90 minutes so all existing serial scenes can run; individual game-test timeouts, workload lengths, CI factors, performance thresholds and baselines remain unchanged. Added an opt-in pinned same-host JMH job with the existing 15%/allocation comparator.
- Refined phasing: T2b.2 may use the verified persistence contract while T2b.1 stays incomplete; the corrected full L6 closes both steps only after the combined result passes. No performance gate is removed or accepted from the partial run. Publishing test-first contracts before runtime code.
- **Next:** cloud red checkpoint, then production implementation and full combined gates.

## 2026-10-29 — M7: T2b.1 explicit persistence prerequisite composition (dev/lev1pes/m7)


- Stacked corrected PR #30 at 588fa57 without treating it as delivered or changing its branch/status. Its M5 snapshot merge and legacy-reference review fixes are now present in this composition; full combined gates are pending.
- Resolved ADR index conflict by keeping main ADR-0026 performance validity and renumbering the imported save-identity ADR to 0027, with policy links updated. The original dependency branch/review records retain their historical numbering. No semantic policy, threshold or baseline change.
- Split T2b before implementation: T2b.1 prerequisite composition/gates, T2b.2 authority installation with versioned snapshots and journaled setup. No live authority integration starts without preservation across restore/replay.
- Main merge checkpoint 760a3b4 passed [cloud verify 40940234420](https://github.com/o-e-lytvynskyi/strategos/actions/runs/40940234420) in 8m 51s: 2,267 canonical XML cases, zero failures/errors/skips, including the 16 T2a cases.
- **Next:** cloud verify, full slow/soak and standard cloud performance on the combined prerequisite; then T2b.2 with failing contract tests first.

## 2026-10-29 — M7: resumed, main synchronization and claims migration (dev/lev1pes/m7)


- The operator resumed work, lifting the earlier session stop. Cloud-only testing and pre-merge development authorization remain in effect.
- Merged main through b893a0d: the shared claims registry is removed, claims live in branch headers, the M7 planning delivery is on main, and performance-validity instrumentation/ProtectedBlockIndex structural tests are included. Preserved the implementation specification because the planning document on main is identical to our original planning baseline; retained all T1/T2a implementation changes.
- Removed the obsolete registry conflict and represented M7 ownership in this file; no other claim is changed locally.
- PR #30 now records implemented review fixes and a resolved M5 composition conflict, with verify/soak passing, but full slow/L6 gates are unaccepted. Reassess the corrected contract and actual cloud evidence before installation; do not carry forward stale claims that review fixes are missing.
- **Next:** cloud merge gate and T2b readiness assessment.

## 2026-10-29 — M7: verified main merge and operator stop (dev/lev1pes/m7)


- **Main synchronization** — [cloud verify](https://github.com/o-e-lytvynskyi/strategos/actions/runs/40789677322) on merge 4e1ff97 passed in 6m 2s: 2,253 canonical XML test cases, zero failures/errors/skips; all 16 diplomacy cases executed. Expected negative harness failures were caught by their gates.
- Final fetch retains main dcb5013; main is an ancestor, zero commits behind. No main push, rebase or force-push. Claim and roadmap checks cover 8 rows and 245 cards with zero problems.
- **Stop:** the operator explicitly requested stopping for today once T2a and the main merge were finished. Both are complete. T2b and all later tasks remain unstarted; no continuation or new test run is scheduled. PR #34 stays draft because the whole milestone is not complete.
- **Next on resume:** verify the persistence prerequisite fixes before authority/schema integration; missing M6 runtime and owner/product acceptance gates remain explicit.

## 2026-10-29 — M7: requested main synchronization (dev/lev1pes/m7)


- Fetched main from 267da40 to dcb5013 (five commits). Merged current central records and M5 delivery status; resolved the claims.md conflict by keeping all main rows and appending our M7 assignment, without rolling back M6/M5 status fixes.
- The Windows wrapper delta has no executable changes when line endings are ignored; no history is rewritten. T2a runtime sources and tests are retained.
- Reassessed PR #30 at c9dd148: the new commit is a maintainer review record, not a persistence repair. Its open major finding concerns legacy indices reinterpreted against the expanded M5 built-in table; SavedTemplates.resolve still uses the current built-in index table for legacy references. This is a reported unresolved compatibility risk, not a new locally reproduced test failure. T2b/T5 need the verified migration policy and M5 snapshot composition before installation; waiting for claim approval is not the blocker.
- **Next:** cloud verify on the merge checkpoint, then record its result.

## 2026-10-29 — M7: T2a complete (dev/lev1pes/m7)


- **T2a** — [cloud verify](https://github.com/o-e-lytvynskyi/strategos/actions/runs/40788528341) on e8438cd passed in 7m 20s. Canonical XML reports contain 2,253 test cases, zero failures/errors/skips, including all 16 new DiplomacyStateTest cases. Existing static/architecture, adapter, GameTest, server-smoke and negative harness gates pass. No running tick, order or hash kernel changes; no slow/soak/JMH gate is waived. MATCH-06 remains in progress; no card acceptance is claimed.
- A read-only merge-tree assessment against our own save/reload PR #30 found one conflict in Snapshots.java with M5; no prerequisite merge or conflict resolution was applied during T2a. Reassess after fetching current main.
- **Next:** operator-requested main merge, cloud gates, then T2b readiness.

## 2026-10-29 — M7: T2a test-first and implementation checkpoint (dev/lev1pes/m7)


- Added 16 L1 contract tests before publishing production classes. [Cloud red checkpoint](https://github.com/o-e-lytvynskyi/strategos/actions/runs/40788100711), commit 4817ee5, failed at core test compilation because DiplomacyState/DiplomacyView were absent, as intended; it ran zero test cases and is not runtime failure evidence.
- Added immutable state/view, explicit legacy identity setup, primary-faction bindings, locked teams, faction-owned non-transitive grants, stale-authority revocation, validated detached snapshot reconstruction and canonical hash contribution. No MatchState, command, save codec, network or step/hash kernel is wired by this foundation.
- **Next:** full cloud verify on the implementation; do not mark T2a complete until its XML reports and gate results pass.

## 2026-10-29 — M7: T1 readiness and task split complete (dev/lev1pes/m7)


- **T1** — imported our planning spec, reconciled M5 delivery and pending M6/persistence decisions, split T2a/T2b before implementation. [Cloud verify](https://github.com/o-e-lytvynskyi/strategos/actions/runs/40787146879) on 40e770d passed in 6m 46s with 2,237 canonical XML cases, zero failures/errors/skips. Negative harness inputs were rejected as intended; no runtime defect is inferred from their expected log failures. Records check also passed.
- **Next:** T2a test-first cloud checkpoint, followed by implementation and full cloud verify.

## 2026-10-29 — M7: pre-merge development authorized (dev/lev1pes/m7)


- The operator explicitly instructed development without waiting for claim approval. This is a procedural exception for this session, not an independent review, merge, missing prerequisite or product-decision waiver.
- Incorporated our M7 planning specification, reconciled M5 delivery and pending M6/persistence contracts, and split T2 into independent foundations (T2a) and authority/persistence installation (T2b) before runtime changes.
- MATCH-06 enters in progress for those bounded foundations; no card acceptance is complete.
- The operator requested cloud tests. The initial local baseline verifyFast was interrupted on that instruction; it is not passing evidence. Use the existing workflow_dispatch route without changing gates. Publish a WIP checkpoint for cloud verification, then record green task completion only after reading the reports.
- **Next:** cloud T1 gates, then failing L1 tests for T2a.

## 2026-10-29 — M7: whole-milestone assignment request (dev/lev1pes/m7)


- The operator requested M7 ownership and available work. Fetched main at 267da40 includes M5 delivery PR #33. The main registry has no M7 implementation holder or reservation; the open PR list contains planning PR #32, save/reload PR #30 and records PR #29, with no competing M7 implementation claim.
- Prepared an assignment-only change: this branch record and one registry row. No runtime, tests, roadmap statuses, STATE or worklog changes.
- Validation: UTF-8 claim check covers 8 rows with zero problems; roadmap check covers 245 cards with zero problems; `git diff --check` passes. No Gradle run is needed for this assignment-only change; no implementation gate is claimed.
- Reviewed the 25-task planning breakdown and separated independent core rules from missing M6 adapters, pending persistence fixes, owner decisions and real-client acceptance.
- **Next:** independent claim review and human merge, then T1/T2; implementation remains unstarted.

## Undated — M7: Historical T7–T13 continuation notes (dev/lev1pes/m7)


Moved from Review on 2026-12-01; these are development notes, not independent review findings.

- 2026-11-18 · T7.2 test-first: both victory rules must emit ordered surviving winners once, exclude defeated allies, draw on simultaneous elimination, retain unlocked legacy individual wins, and restore terminal results. T7.1 verify 44217598204 remains in progress; shared final T7 slow/soak and paired JMH gates will cover both substeps without superseding an active required run.

- 2026-11-18 · T7.1 functional source 1053f0e0 passed cloud verify 44217598204: 2,715 canonical cases, zero failures/errors/skips. T7 remains incomplete until shared slow/soak/performance gates and T7.2 acceptance.
- 2026-11-18 · T7.2 test-first source d3d511b9 failed cloud verify 44218692849 at the missing coalition APIs as expected (zero canonical cases). Implemented both-rule resolution after all defeats, schema 6 and conservative 5→6 migration, bounded live/restored winner sets, terminal client reconstruction and all-winner banner. Added actual NBT stale-paused-record coalition restore/resume refusal coverage. All acceptance remains pending.
- Decision 2026-11-18 · ADR-0031 uses only surviving allies, preserves unlocked individual outcomes and their hashes, and adds explicit bounded coalition extensions under network version 2. This implements the approved deterministic surviving-coalition criterion; undo before schema-6 data exists, otherwise require an explicit conversion. T8 must replace the identity-seat UI perspective before enabling co-op admission.

- 2026-11-18 · T7.2 verify 44219656157 on 9703c503 stopped at ErrorProne InvalidParam: the changed MatchEnded record retained an obsolete single-winner Javadoc. Corrected the description to the full set; no check was weakened and no tests had executed.

- 2026-11-18 · T7.2 acceptance additions: real three-faction conquest ends with both allied winners, one result to every member and none to an outsider, then no core advancement; current outcome masks also require a locked allied coalition. New bounded cloud L4 m7-results uses actual faction-1 admission and decoded terminal-state presentation fixtures for non-first allied Victory, Defeat and draw, each captured twice. Visual/functional acceptance remains pending.

## 2026-11-18 — M7: Operator requested continuation tomorrow (dev/lev1pes/m7)


- Stopped on the operator's request; T7 remains incomplete. Main fetched again at d39069e7, zero commits behind. No local tests/check builds ran; formatter tasks were source edits only.
- Verify 44220026205 on 0312a383 failed two new unlocked-legacy fixture cases (CIVIC_CENTRE and CONQUEST): DiplomacySetup correctly requires locked teams. The fixture must use the genuine legacy identity path rather than submit an invalid unlocked setup. Preserve the individual-victory assertions and the setup guard. Canonical reports contain 2,246 cases with two failures and no errors/skips; this is not acceptance.
- Latest pushed implementation f9f37ed7 additionally contains locked/allied terminal-mask validation, actual three-member coalition delivery/privacy coverage and L4 m7-results. Cloud scenario 44220491804 is still running at stop; let it finish and inspect its result and all six PNGs on resume. Do not supersede a required active run.
- After fixing the fixture, final cloud verify must include the latest actual delivery test and persistence validation. Combined full-ci, paired JMH (control d7a8911b), standard L6 and visual acceptance remain outstanding; neither T7 substep nor whole M7 is closed. No final T7 performance workflow has been launched.

- 2026-11-18 · Resumed T7.2. Corrected the two unlocked legacy fixtures to use untouched legacy identity authority rather than construct an invalid unlocked production setup. Kept both-rule individual-victory assertions and the constructor guard. L4 44220491804 completed with failure; investigating its bounded log before rerunning.

- 2026-11-18 · L4 44220491804 failed before any PNG: its fixture called MatchRegistry.join while diplomacy was still initializing. Changed only the scenario to admit on the first completed core tick, after setup is applied. No production guard, timeout or visual threshold changed.

- 2026-11-18 · Inspection found the new coalition-delivery test read NetFixtures.payloads without draining its mock channels. Added per-tick polling for members and outsider, as required by QA-19, so both positive payload checks and negative audience assertions inspect actual received traffic. Verify on de4d6c1f is left to finish; the next functional gate must include this test-only repair.

- 2026-11-18 · L4 44295766126 on de4d6c1f produced all six m7-results frames, ok=true, actual admitted primary faction 1. Personally inspected all six raw 1280×720 PNGs and all six normalized 640×360 candidates: non-first allied Victory (Factions 1, 2 win), Defeat and explicit draw, each repeated. Promoted the normalized candidates at unchanged m7 visual threshold 1e-5 and copied the small allied-win frame to docs/media/m7. A fresh cloud golden comparison and altered-image negative guard remain required.
- 2026-11-18 · Verify 44295758848 on de4d6c1f failed only coalition capture [] as predicted by the missing poll; 2,247 canonical cases, one failure, no errors/skips. Repair 4dd51afa changes test polling only. Dispatched final verify, full-ci, paired JMH against verified T5 control d7a8911b, and unchanged standard L6 on 4dd51afa; all acceptance pending. They use independent cloud runners and must not be superseded by later task runs.
- 2026-11-18 · T6 readiness assessed: T3b/NET-02 and QA-19 dependencies are delivered. Split the ready engine-kit work into bounded owned groups and real-ingress helpers/smoke before implementation; QA-15 remains incomplete until its separately tracked L7 criterion. No engine-kit code has started at this checkpoint.

- 2026-11-18 · Started T6.1 test-first while the immutable T7 cloud gates run. QA-15 dependencies are delivered; its status is in progress, with L7 still T19/T25. Contracts require four acknowledging players, isolated private payloads and byte counters, a strict 30-second smoke, atomic rejected admission and idempotent owned cleanup that preserves an unrelated player. No global MockViewer cleanup is allowed inside the fixture.

- 2026-11-18 · T7 functional acceptance: verify 44296700394 on 4dd51afa passed 2,731 canonical cases, zero failures/errors/skips, including the actual coalition fan-out/privacy test and NBT terminal restore. L4 44297120970 on 811d4952 passed all six inspected goldens at NMSE 0 with threshold 1e-5, and all six deliberately altered images failed at NMSE 0.008922657662829112. Shared slow/soak, standard L6 and paired JMH remain in progress; T7 stays unchecked.
- 2026-11-18 · With T7 verify complete, dispatched the T6.1 test-first source 66bbf476; its new harness API intentionally has no implementation in that pushed checkpoint. Do not confuse that expected red with T7's immutable accepted source.

- 2026-11-18 · T6.1 implementation uses the existing QA-19 mock/counter, up to four explicit bound seats, automatic polling/acknowledgement, snapshot payload reads and owned idempotent disposal with best-effort cleanup of every acquired resource. Added T6.2 test-first contracts: malformed/oversized frames must traverse real violation policy without journaling commands, with accepted commands before and after, a generic packet positive control and refusal after close. Ingress helper methods are intentionally absent in this checkpoint.

- 2026-11-18 · T6.1 test-first verify 44298083709 on 66bbf476 failed at missing MultiplayerHarness as intended; 1,976 partial core cases passed, but the gate is red and provides no kit acceptance. Implemented bounded typed/raw/generic packet routes using QA-19's existing actual channel and production CommandsPayload decoder, always releasing the temporary buffer. The new test proves exact valid journal sequences and two gateway violations, with working commands before/after the hostile frames and rejection after close. No production networking policy changed.
- 2026-11-18 · A local source formatter could not write one file (AccessDenied); direct scoped write access was available, and a fresh formatter process completed successfully. Only source formatting ran locally, never a test/check build. No formatter success or green task is inferred from the earlier checkpoint; final cloud acceptance is still required.

- 2026-11-18 · T6 verify 44299217041 on 9537acda stopped before tests: Maven Central returned HTTP 429 while build-logic resolved unchanged Spotless 4.10.4 modules. This is not functional acceptance. No blind rerun or repository/version substitution: add an optional dispatch-only hand-off from this branch's successful nightly producer, reusing the established cloud-gradle-modules artifact. Test-first counterexamples cover foreign producer metadata, failed jobs, archive traversal/links/scope/size and destination symlinks before enabling extraction; tests will run only in cloud.

- Decision 2026-11-18 · Optional verify dependency-cache hand-off uses only a validated successful same-repository/branch dispatched nightly producer, the existing pinned download action and bounded modules-2 extraction. It addresses observed Maven 429 without mirrors, new library versions, retries or weakened checks; ordinary dispatch/PR selection is unchanged. The artifact does not imply AI/performance acceptance. Undo by removing the optional input/helper after throttling is resolved; no game/save/protocol data changes.
- 2026-11-18 · Implemented cache-producer and extraction guards after their adversarial unit contracts; the cloud workflow always runs these counterexamples first. All security and T6 functional acceptance remains pending on the next cloud run with producer 44296705408 (its nightly job passed all 248 cases).

- 2026-11-18 · Paired JMH 44296711409 failed only its stale completeness wrapper: both original reports contain the same 30 unique configurations, while the restored pre-M6 wrapper expected 27. Source inventory has 28 annotated methods, with ShotBench.volley60's three parameter values adding two cases; M6 added MinimapBench, ShroudBench and IdleBench. Both measurement jobs succeeded. Preserve these original bytes/VM telemetry and commits; do not repeat measurement. Test-first strict full-suite manifest/archived-report guards will reject missing/extra/duplicate cases, changed settings/units/source IDs and any failed measurement or prior performance-gate failure. The existing 15%/allocation comparison must then run in cloud on the saved reports.

- Decision 2026-11-18 · Replace the stale 27-case wrapper with the exact full M6 suite inventory: 28 declared methods/30 parameter configurations, checked against source annotations and strict matching data keys. No score/allocation threshold changes. Permit archived review only for this branch's own paired producer whose two measurements succeeded and whose sole failed step was the completeness wrapper; reject measurement failures or an already failed performance gate. Verify can download immutable original reports, validate source IDs/settings/units/byte hashes and run unchanged :core:jmhCompare on those bytes, without repeating CPU measurements. Undo by removing archived review; the strict current-suite guard remains necessary for the delivered M6 benchmarks.

## 2026-11-18 — M7: Complete T6 engine kit; retain T7 performance gates (dev/lev1pes/m7)


- Verify 44300748747 on f329fc55 passed 2,734 canonical XML cases without failures/errors/skips. Dependency producer validation/restoration and all six hostile cache-counterexample methods passed in the cloud, resolving the observed Maven throttling without policy/version changes.
- Independently inspected MultiplayerKitTests XML: four acknowledging players with private per-player payloads, actual vanilla/custom byte counters and owned cleanup in 1.099 s (limit 30); atomic invalid-then-valid admission 0.770 s; two malformed-frame violations with only three valid journal commands and positive generic ingress/closed refusal 1.319 s. No global cleanup or production networking behavior was changed.
- T6 is complete; QA-15's L7 protocol/use acceptance remains T19/T25. T7 functional and inspected L4 gates pass on their recorded immutable sources. Full-ci/standard L6 and the unchanged JMH timing/allocation comparison on the preserved measurement data remain required before T7 closes.

- 2026-11-18 · Assessed and split ready T8 before code. Existing command ownership still equates issuer number with faction; placement currently creates for that number, while follow leaders and sequence keys correctly remain player identities and must not be bulk-replaced. Preserve primary-private projections and grant-without-fog/private-data escalation. First bounded work is core ownership/primary costs; grant journaling and actual co-op transport/palette/name-only integration retain their own substeps.

- 2026-11-18 · T7 archived-data review 44303346246 on 2b062747 passed 2,734 canonical tests, the six cache and four paired-report counterexample methods, trusted producer/source/full-matrix validation and unchanged :core:jmhCompare (15% timing/allocation gates). The measured candidate remains 4dd51afa and control d7a8911b; no CPU measurement was rerun. Full-ci 44296705408 passed all 23 jobs; independently inspected complete artifact 14428235294: exact source 4dd51afa, seeds 1–20, twenty matches, 896,421 ticks, seventeen conquests and three full game-limit runs, with per-shard XML/log hashes. Standard 22-scene L6 44296716682 remains active; T7 stays unchecked.
- 2026-11-18 · Started T8.1 test-first: real core moves, primary-slot/faction separation, explicit grants and tick-time revoke, fog/unknown target equivalence, shared production's exact owner charges/refunds, and primary-owned placement. No new production authority code is implemented yet; T8 integration/private-state/grant-command/name-only gates stay separate.

- 2026-11-18 · Operator instruction: finish T7, then stop until evening; do not advance T8 implementation now. T8.1 cloud test-first 44306541248 on feccb1c8 confirmed seven failing core ownership/cost/fog contracts (1,983 canonical cases, seven failures, no errors/skips); the run also reported a GameTest-server task failure without a corresponding failing XML case, which still needs bounded log inspection on resume. No T8 production logic has changed.
- 2026-11-18 · Parked one additional unrun AI identity contract. AiSystem currently uses new PlayerSlot(faction), while LobbyLaunchPlan binds every non-closed human/AI seat and enforces one AI controller per AI faction. The future fix should resolve the bound primary controller (canonical lowest when trusted debug co-op exists), not impersonate a human whose seat happens to equal the faction number. Follow leader/sequence keys remain player-domain values. The new test uses the existing first_loop strategy and requires faction-1 AI commands from its bound P2 and owner treasury only; it has not yet run.

- 2026-11-18 · Standard L6 44296716682 hit the 90-minute outer job cap after 21 of the actual 24 scenes passed. No failed/invalid verdict was recorded. Preserve those exact report bytes and finish only battle_soak, group_paths_budget_d and the full 36,000-tick mvp_soak at immutable source 4dd51afa. Completion requires an exact 21+3 inventory, original SHA-256 hashes, passing new XML, unchanged verdicts and soak lengths; T7 remains open until this gate passes. The parked T8 test-first checkpoint does not enter these measurements.
- Decision 2026-11-18 · Split the interrupted L6 execution at its completed-scene boundary; no performance threshold, foreign-load rule, sample count or production source changes. Each scene retains its own baselines. Undo by removing the one-time completion dispatch after review; retain the immutable measurement evidence.

- 2026-11-18 · Completion run 44314975700 on bdb9466e passed four completion-guard and six dependency-cache counterexample methods, trusted producer validation and dependency restoration before measuring the three missing scenes. Future standard orchestration is aligned with the unchanged existing 150-minute process timeout (180 minutes including build/report overhead); measured gates and windows are untouched. This avoids another purely orchestration-driven cancellation without repeating accepted T7 measurements.

## 2026-11-18 — M7: Complete T7; resume the whole epic (dev/lev1pes/m7)


- Completion 44314975700 on bdb9466e succeeded. Independently inspected artifact 14434942206: exact source 4dd51afa, 24 distinct report hashes, original run 44296716682 plus exactly three new passing XML cases, no failures/errors/skips. battle_soak passed 6,000 ticks (342.256 s), group_paths_budget_d passed (10.891 s), and mvp_soak passed all 36,000 ticks (1,851.188 s). All three verdicts pass with no violations and foreign CPU approximately 0.0135–0.0137. Original standard JMH/speed-ratio covered all 30 configurations (ratio 1.7183396688959356). T7 is complete; MATCH-06 still requires T8.
- The owner resumed the entire epic, including optional work, with cloud-only testing. Main fetched at d39069e7, zero commits behind. The earlier automatic permission-review service usage limit has expired; cloud access works again. No local tests/check builds ran. Continue T8 from the recorded test-first source; do not repeat completed T7 measurements.

- 2026-11-18 · T8.1 implements primitive bound-primary/control queries and canonical AI controller selection; existing unit/building commands consult current immutable diplomacy at application, debit/refund the existing asset owner and use only primary fog. Explicit grants cannot resign the granting faction. Trusted ADMIN tools retain their explicit bypass; ordinary unbound players fail closed. Player-domain sequences/follow leaders are unchanged. New contracts cover hidden buildings/attack targets, absent seats and primary-only resignation in addition to the eight original ownership/cost/AI cases. Acceptance pending.
- 2026-11-18 · Investigated the additional GameTest-server failure in T8 red run 44306541248: ReplicationTests.depositsReachEveryPlayerAsTheyFall indexed the first captured deposit before queued SpawnDeposit had applied, crashing the server instead of recording XML. Keep equality checks for all captured states; allow only the initial empty prefix, require exactly one published deposit thereafter, reject disappearance and retain monotonic decrease/actual mining assertions. This is fixture sequencing, with no production timing or retry change.

- 2026-11-18 · T8.1 implementation 336f27c6 is under cloud verify 44387274452 with the trusted dependency cache; no local tests/check builds. T8.2 test-first contracts now require primary-only grant/revoke, immutable prior views, no transitive delegation, rejection of enemies/absent/admin/same-faction targets, FIFO revoke-before-order enforcement, binary-journal replay and snapshot continuation plus bounded malformed-wire rejection. SetControl is deliberately not implemented in this test-first checkpoint.

- 2026-11-18 · T8.1 verify 44387274452 passed all twelve co-op command/AI contracts and the primitive-authority contract; actual GameTests no longer crashed. Seven legacy building-command contracts refused UNKNOWN_TARGET instead of their released NOT_OWNER. Restrict the new building-fog boundary to locked-team matches, as with explicit attack targeting; retain legacy behavior rather than changing their assertions. Full acceptance remains pending.
- Decision 2026-11-18 · SetControl appends command/wire/hash id 32 with recipient player and boolean action. Its authority always comes from the authenticated issuer's current primary faction, never a payload source faction or received grant; only distinct bound live allied participants in locked teams are allowed. Either co-op primary may revoke. ADMIN uses trusted setup, not participant delegation. Existing persisted diplomacy/schema and generic command journal suffice; protocol 3 refuses old peers. Undo by reverting before these commands enter persisted journals, otherwise retain a decoder/migration.

- 2026-11-18 · T8.2 test-first d6c09653 failed cloud verify 44388460282 at the missing SetControl/catalogue API as expected, before any canonical case executed. Implemented the bounded command/rule, append-only registration, single-writer immutable diplomacy update and protocol-3 refusal of old peers. Functional acceptance of T8.1's legacy-boundary fix and T8.2 is pending the combined cloud gate.

- 2026-11-18 · Combined T8 source a318b3a9 cloud verify 44389174223 stopped before tests (zero canonical cases): Maven Central HTTP 429 resolving the unchanged pinned palantir-java-format 2.102.0 POM; the trusted nightly module archive does not contain this formatter. Added an opt-in official Central endpoint alias, repo1.maven.org, guarded by the exact known POM/JAR SHA-256 from the already used pinned formatter. It changes only the official Central host in the CI invocation, including the included build; all versions, repository content filters and the full verify task remain unchanged. No retry or skipped gate.
- Decision 2026-11-18 · Use the official alternate Central endpoint only when its pinned formatter bytes match, to resolve a demonstrated HTTP-429 infrastructure failure. Default repository configuration is unchanged. Undo by omitting central_alternate on dispatch and deleting the CI-only init script once the standard endpoint/cache is reliable.

- 2026-11-18 · Split T8.3 before implementation into backend primary/private-routing (a), bounded control-view/client identity/order/HUD integration (b), and actual co-op production admission/transport acceptance (c). The lobby refusal stays until all are ready. New T8.3a four-peer transport contract binds P0/P1→F0, P2→F1, P3→F2 and grants F0 control to P2: both co-op primaries must get F0 treasury/queue and faction-private traffic; the granted ally must retain only F1 private state, never F0 queue/rally. No T8.3 production change yet.

- 2026-11-18 · The official Central alias passed both pinned checksum controls and started full verify 44390429314. Diagnosed the recurring cache miss: basic setup-gradle has no compatible setup-java key and manual branch runs defaulted to read-only. Permit only manually dispatched verify runs to save their own GitHub branch-scoped cache; PR jobs remain read-only. No new cache provider, dependency version or test selection.

- 2026-11-18 · Official-alias verify 44390429314 on efa00e20 executed 1,984 core cases and the engine batch; all T8.1/T8.2 new cases and all seven legacy-building regressions passed. Two strict pre-existing catalogue fixtures lacked the newly appended command: add SetControl to the one-of-every-kind JSON vector and append id 32 to the exact fingerprint, keeping every old byte/id and all strict assertions. Canonical partial XML: 2,270 cases, two failures, no errors/skips; final full acceptance pending.
- Finding for T8.3/T9: generic NOT_ENOUGH_RESOURCES feedback currently carries exact missing amounts. An ally controlling a foreign building must receive the refusal without learning its owner's treasury through that vector; add a counterexample and redact foreign-owner amounts while retaining exact primary-owner feedback before enabling co-op production admission.

- 2026-11-18 · T8.3a test-first includes a direct foreign-control affordability counterexample: refuse an empty owner treasury without exposing missing amounts to the granted ally, preserve exact 60,000-food feedback for a co-op primary, and change neither stock nor queue. The actual four-peer transport contract is registered; all production co-op admission remains closed. Current required T8.1/T8.2 verify must finish before dispatching this deliberately red checkpoint.

- 2026-11-18 · Records gate 44392182878 passed all 24 checker-tool tests but correctly refused NET-02's done status because its existing complete evidence used the nonstandard **Evidence:** label. Rename that one label to the required **Done:**; retain all source/run IDs, acceptance facts and strict checker behavior. No roadmap scope/status is changed.

- 2026-11-18 · T8.1/T8.2 full functional acceptance: verify 44392174326 on 6e259162 passed all 2,754 canonical cases, no failures/errors/skips, including twelve co-op ownership/cost/fog/AI cases, the primitive-authority case, five grant/revoke/replay/snapshot cases and both bounded wire cases. Strict command-catalogue fixtures now include appended id 32 and all older IDs. Whole T8 remains incomplete until backend/client/private-admission/presentation and its shared final gates.
- 2026-11-18 · T8.3a first-red run 44394248985 pins 1cef7fe0 before any backend implementation. Current changes route faction-private traffic by bound primary membership, add explicit valid-perspective guards, use primary faction for summaries/private data/body fog/commander exploration, and suppress exact missing resource amounts for foreign-control commands. Co-op admission remains refused pending client/control-view integration; backend acceptance pending.

- 2026-11-18 · T8.3a red verify 44394248985 on 1cef7fe0 confirms the exact foreign-treasury leak: the new affordability case received [60000, 0, 0, 0]. The new four-peer transport case stopped at setup, before its privacy assertions: its second civic centre at (26,26) exceeds the default 32-block arena. Use the existing 48-block arena explicitly, keep two required centres, all four peers, all privacy assertions and the same 400-tick deadline, and include the building count/tick in setup diagnostics. Do not call that first run transport-negative evidence.

- 2026-11-19 · Resumed the whole epic with cloud-only tests; fetched main d39069e7, zero commits behind. Backend verify 44416905663 on 76615634 stopped before executing cases because the existing PaymentTest called the old common-affordability helper signature. Supply its actual identity-primary payer context and keep its exact 35,000-wood assertion; no permissive overload or weakened private-feedback boundary is added.

- 2026-11-19 · T8.3b test-first defines a recipient-specific bounded PlayerAuthority (player identity, primary faction, command-control mask, allied-faction mask and core tick). MatchJoin must carry it initially; later updates may change permissions without changing the world/join identity, and stale/equal-tick/wrong-match/wrong-player/primary-rebinding/out-of-match updates are ignored. Observer authority is explicit and cannot be an unbound player fallback. Existing protocol caps and exact maximum-size assertions are retained. New APIs are deliberately absent in this checkpoint; wait for backend acceptance before its red dispatch.

- 2026-11-19 · Client selection contracts distinguish command control from primary perspective: click/box/type selection admit granted visible assets, other factions remain inspect-only, revocation prunes command handles, and a formerly controlled building remains inspectable without an actionable selection. No change to primary-private data is implied. Backend verify on ff08ef8f must finish before the next deliberately red dispatch.

- 2026-11-19 · T8.3a accepted by full cloud verify 44417846067 on ff08ef8f, 2,756 canonical cases with zero failures/errors/skips. Independently inspected the foreign-control missing-amounts case (0.041 s) and actual four-peer private-state/faction-audience case (1.139 s), both passing; the explicit 48-block arena fixes setup without changing peers, assertions or deadline. T8.3b test-first source 4ac4cf9e dispatched as 44419724225 before its new authority/selection APIs exist.
- Decision 2026-11-19 · Initial MatchJoin and later recipient-only PlayerAuthority use the same bounded identity/tick/mask record. Protocol 4 refuses older peers; no saved core schema changes. Control updates keep the same match/player/primary identity and strictly increase the tick; immutable-source memory avoids rebuilding unchanged masks. Observer frames carry zero command rights. Existing exact-size/max-cap assertions stay strict, with the actual widest new valid record. Undo by reverting the unreleased client/server wire change together; retain journaled SetControl decoding, which is independent of this view protocol.

- 2026-11-19 · T8.3b red verify 44419724225 on 4ac4cf9e failed at the deliberately missing PlayerAuthority/selection APIs before any canonical case. Implemented bounded initial/update context and protocol 4, primary-only perspective throughout client HUD/placement/results, control-aware selection/orders with ally targeting, and delegated-building request cards that do not consult the issuer's unrelated economy or expose foreign queues/research. Explicit next-item cancellation and reseed enable/disable work without reading private flags. Extended the actual four-peer contract with authenticated P0 revoke, P1 co-op-primary regrant, recipient identity/tick checks and unchanged private-faction routing. Acceptance pending.

- 2026-11-19 · T8.3b verify 44425177099 on 9ccf9485 stopped before tests: ErrorProne rejects reference comparison on value-based DiplomacyView. Compare immutable diplomacy by equals instead; unchanged values still avoid rebuilding permission masks, with no check suppression or changed gate. Acceptance pending.

- 2026-11-19 · T8.3c test-first adds a real four-human production-lobby start with P0/P1 sharing F0 and P2/P3 on F1/F2, preserving the ten-second initial-frame deadline and outsider negatives. The client configuration contract requires atomic adoption of a human faction settings, collision-free co-op splitting, no AI/human mixing and normal host/edit-phase permission. Production admission is still refused and the new intent API deliberately absent; wait for T8.3b acceptance before the red dispatch.

- 2026-11-19 · T8.3b verify 44425915994 on 955a8efc stopped before Gradle: the optional official Central alias probe returned HTTP 404. The log confirms an exact restored Gradle cache; use the normal Central endpoint with the existing validated modules archive, leaving every version, checksum and test gate unchanged.

- 2026-11-19 · T8.3b verify 44426325791 on 955a8efc executes 2,763 canonical cases with five failures, all the strict engine inventory reporting the omitted player_authority payload. All ten new authority/selection/delegated-card cases pass; independently inspected the actual four-peer revoke/regrant/private-recipient case, passing in 0.967 s. Add the registered payload to the exact inventory and architecture catalogue; retain every negative inventory assertion. No full acceptance is claimed before the cumulative green run. T8.3c test-first 62efc1aa dispatched after this run completed.

- 2026-11-19 · T8.3c test-first verify 44427629063 on 62efc1aa stops before compilation: normal Central now also returns missing palantir-java-format 2.102.0, so this run is not negative implementation evidence. Successful own-branch verify 44417846067 retains the exact formatter POM/JAR; independently checked both bytes against the already pinned SHA-256 values. Add optional same-branch successful-verify recovery of only those two hash-approved files into an exclusive exact-coordinate repository, with foreign/failed producer, altered/missing file and symlink counterexamples. No dependency version or quality gate changes. Current co-op implementation adds atomic human faction selection, unique-colour splitting and actual production admission while retaining mixed-AI rejection; cumulative cloud acceptance pending.

- 2026-11-19 · T8.4a test-first specifies detached bounded civilisation/colour values, exact wire bounds, first-tick-only installation, snapshot migration preserving legacy appearance/hash, current-save missing-field refusal, binary-journal replay and exact continued hashes. The new journal setup must use append-only tag 11: tag 10 already belongs to T7 attributed external damage. APIs remain deliberately absent while T8.3 cumulative acceptance runs.

- 2026-11-19 · Recovery run 44428454953 on c2b17106 passes all five formatter cache counterexamples and both approved checksums. It stops in build-logic compilation: the added project repository shadows that included build settings repositories. Scope recovery to the main strategos build only. Also discard downloaded producer reports immediately after extracting the two approved files, before candidate compilation/report discovery: the displayed 2,756 XML cases in that run belong to the producer, not the candidate, and are not candidate evidence. No candidate implementation test executed.

- 2026-11-19 · T8.4a candidate adds bounded public presentation, cached configuration hashing only for non-legacy choices, trusted first-tick setup, append-only journal tag 11 and schema 7 migration/refusal. Existing typed Play constructors normalize legacy presentation; withDiplomacy preserves it. No client transport/palette/scoreboard installation is claimed yet. Cloud verification remains required.

- 2026-11-19 · Verify 44428959445 on d9042407 confirms corrected recovery: five formatter guard counterexamples and pinned bytes pass; compilation reaches the deliberately absent T8.4a FactionPresentation/PresentationSetup APIs, zero candidate XML cases. Producer reports are removed before discovery. Submit the formatted T8.4a implementation for cumulative T8.3/T8.4a acceptance; retain proposed ADR status until green.

- 2026-11-19 · Cumulative verify 44429809090 on 93afc3b2 reaches core compilation with recovered dependencies, but ErrorProne requires explicit grouping in FactionPresentation.equals. Add the grouping parentheses without changing equality or suppressing the check; no candidate tests executed.

- 2026-11-19 · T8.4b test-first defines bounded public presentation/name wire context, exact 3,200-byte worst-case budget below 4 KiB, canonical co-op name bindings and malformed participant refusal; palette tests retain released colours/dyes and selected palette IDs independently of player/faction numbers. Existing real four-human production-lobby tests now require actual public frames and recipient-only vanilla team packets containing only authenticated human names, correct co-op team/colour and outsider negatives. Verified Scoreboard/PlayerTeam/ChatFormatting, team-packet factories/parameters, profile-cache lookup and DyeColor RGB APIs in the cached 1.21.1/NeoForge sources before using them. APIs deliberately absent pending the current T8.3/T8.4a gate.

- 2026-11-19 · Cumulative verify 44430390908 on 64023f81 executes 2,017 canonical cases: every ten new presentation/persistence/journal cases passes. One existing ShotPersistenceTest exact minimal-Play assertion must now include the required presentation field alongside diplomacy, while still excluding unused shot state. GameTest registration correctly refuses the new map_lobby_coop batch without its cleanup hook; register the existing afterBatch cleanup for that batch. No engine co-op acceptance is claimed from this rejected registration. T8.4b test-first fff08826 remains deliberately incomplete remotely.

- 2026-11-19 · T8.4b candidate installs lobby presentation in the trusted authority transaction before admission and seats every human before publishing initial views. Protocol 5 adds a separate 3,200-byte public MatchPresentation; an adapter publication revision, independent of the paused core clock, orders changed names/status. The client drops stale/foreign/wrong-shape frames and clears presentation at rejoin/logout. Selected palette drives HUD markers, outlines and equipment while legacy looks remain unchanged. Isolated recipient-local name teams contain connected human names only, restore prior vanilla name membership on removal and never mutate the global scoreboard. Actual packet byte accounting remains the existing QA-19 capture/encoder. Cumulative cloud acceptance pending.

- 2026-11-19 · T8.4b red verify 44431578804 on 889992a0 reaches the deliberately missing MatchPresentation/FactionPalette APIs before any canonical case. Candidate now includes protocol/client context/palette, initial and changed public frames, isolated name-team publication and removal, exact registered inventory/catalogue, real stream-codec/audience checks and all sixteen RGB values checked against the pinned engine. No cloud result is inferred from local formatting.

- 2026-11-19 · T8.4c test-first specifies named, connected allies of a distinct primary faction; exclude the issuer, same-faction co-op, enemies, offline players, observers and missing/foreign/inactive contexts. Explicit grant/revoke intents remain SetControl commands, with no outgoing grant-state guess. Use the existing pause-menu options row for the sharing entry during a match, and the existing RtsMode.send producer for sequencing; the broader multiplayer HUD remains T14.

- 2026-11-19 · T8.4c candidate adds the live-match pause-menu sharing entry and a bounded paginated named-ally panel with explicit Allow/Revoke actions. It rechecks the current public context at every request and uses the existing RtsMode.send sequence producer; sent requests are labelled as sent, never as accepted. Empty co-op-only contexts explain that primary partners already share their faction; no private or outgoing grant state is exposed. Cloud and visual acceptance remain pending.

- 2026-11-19 · Verify 44432830780 on 156ce7a8 executes 2,300 canonical cases with one failure: core B8 correctly rejects the palette static RGB/name arrays. Replace both with immutable enum values and an explicit id switch, preserving all sixteen mappings without ordinal dependence or per-lookup allocation. Keep the architecture rule and exact engine RGB/name assertions unchanged; the cumulative gate is not accepted yet.

- 2026-11-19 · T8.4c red verify 44434089378 on 20d791dc fails at the deliberately absent ControlSharing API, zero canonical cases. The palette enum compiles without shared static arrays. Submit the formatted named-ally panel and model for cumulative verification; no cloud or visual acceptance is claimed yet.

- 2026-11-19 · T8.5a integration contract uses four real mock connections with P0/P1→F0: camera training and movement, actual first-person transition/follow from P1, player-1 follow leader identity, primary-owner cancellation/refund, unchanged foreign treasury and independent per-player sequences. It uses the existing engine API patterns and unchanged 400-tick bound. T8.5b visual and T8.5c cumulative gates remain pending.

- 2026-11-19 · Cumulative verify 44434547695 on 747b9895 executes 2,788 canonical cases, one failure only: the new engine palette comparison masked the candidate to RGB while DyeColor.getTextureDiffuseColor returns opaque ARGB (constructor uses FastColor.ARGB32.opaque, verified in sources). Compare complete ARGB directly for all sixteen ids, retaining exact name assertions. All other executed cases pass; production map_lobby_* acceptance still requires full-ci slow batches. Register the new T8.5a suite explicitly so its actual transport case cannot be silently omitted.

- 2026-11-19 · The T8.5a formatting process took 2m12s and was still running when 8b9bfaa6 was committed/dispatched. It completed successfully afterward; preserve its source-only changes as a separate commit without rewriting history. The required 8b9bfaa6 cloud run is not superseded. No local test or build gate ran.

- 2026-11-19 · Evening resume: main remains d39069e7, zero commits behind. Verify 44603770702 on 8b9bfaa6 stops before compilation because the one-day cloud-gradle-modules archive from 44296705408 expired. The log confirms exact branch Gradle cache 60e7a58c restored. Dispatch the fully formatted candidate without the optional expired module archive, keeping the pinned formatter recovery and every gate. No candidate tests executed in the expired-artifact run.

- 2026-11-19 · T8.5b adds finite m7-coop visual fixtures after actual P1→F0 admission with core-selected red/blue styles and granted F1 control. Eight captures cover the selected primary worker, primary private queue, delegated public building card and named-ally panel. The panel names are explicitly decoded visual DTO fixtures, not evidence of real extra clients; treasury/queue/palette assertions come from actual authoritative transport. Retain the 600-tick bound, paired captures and existing image thresholds. Cloud execution and personal PNG inspection remain pending.

- 2026-11-19 · Functional cloud verify 44604492044 on 5d83af52 passes all 2,793 canonical cases with zero failures/errors/skips. Independently inspected the real co-op camera/first-person/leader/owner-refund ingress case (0.596 s) and complete sixteen-id engine ARGB/name comparison (0.003 s), both passing. Full-ci 44606455194 and paired JMH 44606464578 are dispatched on the same immutable source 5d83af52; do not supersede them. Production map_lobby_* cases run in the slow gate. New m7-coop visual code changes only devtools; parent T8, slow, performance and inspected L4 remain pending.

- 2026-11-19 · First m7-coop cloud run 44607544295 on ae99eff9 stops in devtools compilation, before any frame: Seen expects the received integer template index, not the stable TemplateId constant, and the nested Entry return needs its nullable annotation on the actual type. Use the actual client unit summary template index and an imported Entry type. No visual acceptance or new golden is claimed from this run.

- 2026-11-19 · m7-coop run 44609030152 on fdbca573 reaches ok=true and eight images, but personal inspection rejects the batch: panel labels are blurred and the camera misses the town. Verified Screen.render in pinned engine sources calls renderBackground before widgets; the panel had drawn it twice. Override the repeated virtual pass, keep one initial blur, and use readable text with a bordered faction swatch. Frame the actual RTS rig with the existing centreOn/zoomTo pattern instead of holding only player pose. Queue exactly five setup workers per centre and require every setup reply accepted. No rejected image becomes a golden; keep all image thresholds.

- 2026-11-19 · Paired JMH 44606464578 preserves all 30 complete configurations but fails the unchanged 15% gate only at TemplateCompileBench.compile500: 7.1298→8.6843 ms/op. Relevant content/compiler source, fixture resources and benchmark source are unchanged from the T5 control. Candidate fork means are 7.6112 and 9.7574 ms/op; its reported error is ±2.2501 ms/op versus control ±0.3846, while normalized allocation decreases (19.405→19.292 MB/op). Both vmstat traces report zero steal and the existing foreign-CPU check remains valid. Keep the failure open, do not assume noise or change a threshold. Add one finite four-sample identical-binary A/A diagnostic with the existing warmup/measurement/fork/JVM settings; it records bytecode hashes and cannot accept the candidate or replace the full paired gate.

- 2026-11-19 · GitHub does not register a newly added dispatch workflow until it exists on the default branch (API returned 404). Move the exact fixed four-sample diagnostic into the already registered perf workflow behind an exclusive template_diagnostic input. No measurements ran in the unregistered workflow; preserve original failed paired evidence and all acceptance gates.

- 2026-11-19 · m7-coop 44611984512 on ed430809 succeeds with eight captures. Personally inspected all eight raw and eight normalized images: correct town framing, visible primary queue, hidden delegated queue/private treasury, red/blue public palette and readable sharing panel. Accept four normalized scene references; repeat cloud comparison and altered-image rejection remain required. Paired second captures remain evidence, not duplicate reference files.

- 2026-11-19 · Fixed A/A diagnostic 44613292948 on bde62b4b completes all four planned samples, same compiler bytecode: 6.6516, 6.8706, 6.6216, 6.9182 ms/op (4.48% max/min spread), valid foreign-load readings. This does not reproduce or explain the original 21.8% paired breach, and cannot accept T8. Next attribution experiment is fixed ABBA (T5 control/current/current/T5 control), with both binaries compiled before measurement, complete content-package bytecode equality checked, unchanged JMH settings and all samples retained. This isolates implementation from run order; no production optimization or baseline/threshold change is justified yet.

- 2026-11-19 · m7-coop repeat 44613485447 succeeds against the inspected references. Lobby 44613492893 executes its actual transport flow successfully but correctly rejects six outdated references after the faction column change. Personally inspected seven raw and seven normalized lobby images; reject this candidate batch as references because the narrow colour button scrolls/clips long colour names. Fit the visible label with an explicit ellipsis and retain the complete translated colour in its tooltip. No threshold or mask changes; await fresh cloud captures.

- 2026-11-19 · Independently checked m7-coop repeat 44613485447 log: all four normal comparisons pass (max NMSE 1.3751e-8 < unchanged 1e-5); both scenario and altered-golden steps succeed, with all four altered references rejected. The final artifact diff/report.json is deliberately overwritten by that negative step, so its false verdicts are negative-control evidence, not normal comparison failure.

- 2026-11-19 · ABBA attribution 44614237120 stops before any sample: unchanged Spotless 8.10.4 transitive modules spotless-lib/spotless-lib-extra 4.10.4 are unavailable from public repositories. Preserve this infrastructure failure; no runtime conclusion. Restore only module bytes from fresh successful same-branch full-ci producer 44606455194 through the existing producer/archive guards, retaining exact versions and planned four samples. No local tests/builds/windows ran.

- 2026-11-19 · Preserve normal-report.json before the cloud visual negative guard, and altered-report.json after it. Previously the guard overwrote report.json, requiring logs to distinguish accepted normal frames from deliberately rejected altered references. Both raw verdicts now travel in the same artifact; image thresholds and negative checks are unchanged.

- 2026-11-19 · Full-ci 44606455194 on immutable functional source 5d83af52 succeeds, all 23 jobs including nightly, twenty AI seed jobs and aggregate. Slow evidence includes 249 canonical cases and both real production admission deadlines; no thresholds changed.

- 2026-11-19 · ABBA diagnostic 44614909267 on 65e3b567 succeeds with identical bytecode for the entire content package across T5/current: control 9.9423, candidate 9.9695, candidate 10.1268, control 9.6898 ms/op. Mean candidate/control ratio 1.0237; largest candidate versus nearest later control 1.0451, all existing profiler means valid. Absolute speed differs substantially from the earlier A/A host (~6.6–6.9 ms/op). No confirmed compiler runtime regression or justified production optimization follows. Predeclare one full 30-configuration confirmatory comparison with candidate before control (opposite the original order), both prebuilt, unchanged report completeness/15%/allocation gates, trusted exact dependency modules, and every result retained. A further breach requires profiling/attribution, not another repeat. Original failed 44606464578 remains recorded; diagnostic results never substitute for the full gate.

- 2026-11-19 · Lobby capture 44614557622 on c6fe4902 completes actual transport flow and all seven scenes. Its reference mismatch is expected against the old T4 layout. Personally inspected all seven raw and seven normalized PNGs after the colour-label fix: faction settings/readiness/host/member/error states remain readable, long colour labels are stable ellipses with full-name tooltips. Accept these seven normalized references; repeat normal and altered-golden cloud checks remain pending.

- 2026-11-19 · Recorded verified Screen background-dispatch blur and positive/negative visual report overwrite pitfalls in the existing client-render/cloud-gate knowledge-base files. No acceptance or measurement rule changes.

- 2026-11-19 · Final UI-fix verify 44614567652 on c6fe4902 passes all 2,793 canonical cases, zero failures/errors/skips. Independently inspected full-ci aggregate complete.json: exact source 5d83af52, distinct seeds 1–20, 20 completed matches/replays, 896,421 ticks; 17 conquest and three configured time-limit outcomes. Current production source changes after the functional full-ci source affect only client menu rendering; core/server production code remains identical.

- 2026-11-19 · Lobby repeat 44616116638 on 307d9ca3 succeeds: actual transport flow ok, all seven normal comparisons exactly NMSE 0, all seven altered references rejected. Independently read both newly preserved normal-report.json and altered-report.json. T8.5b visual evidence is complete. Refetched main: still d39069e7, zero commits behind.

- 2026-11-19 · Records 44616923535 checks all 245 roadmap cards with zero problems. The sole claims failure is the already recorded inherited M6 branch-file status after merged PR #55 (For the owner #6), not an M7 claim overlap. Preserve the gate; do not edit another developer's claim or main's records.

- 2026-11-19 · T9.1 test-first contracts require per-player live recipient generations: unrelated admissions do not invalidate existing frames; disconnect immediately invalidates, reconnect and unseat/reseat/observer changes cannot reuse an old generation; repeated connected lifecycle notifications are idempotent; saved membership never restores a live transport token. The generationOf API is deliberately absent in this red checkpoint. Actual gateway/callback/query boundaries retain their separate engine contracts.

- 2026-11-19 · T9.1 red verify 44620488628 on ec2ef8d5 fails at the deliberately absent generationOf API; 2,028 executed canonical cases pass, adapter tests cannot compile yet. Implement per-seat non-persisted monotonically increasing live generations, preserving other participants and disconnect deadlines. Add and explicitly register an actual two-connection queued-private-frame contract for reseat, reconnect and observer role change, with current-recipient and unrelated-peer positive markers. Gateway filtering is deliberately unchanged in this next red integration checkpoint.

- 2026-11-19 · Queue red checkpoint 44621508800 on 698ae05a stops in GameTest before the intended assertion: the fixture sent vision_delta through PLAYER even though its catalogue permits FACTION only, correctly rejected by the gateway. Partial canonical output is 2,028 passing core cases; no adapter/engine acceptance inferred. Replace the marker with a valid PLAYER FeedbackPayload and keep all audience declarations/production filtering unchanged in this corrected red checkpoint. Gateway context filtering remains uncommitted until the actual stale-queue failure is reproduced.

- 2026-11-19 · Corrected queue red verify 44622814463 on c693f84c executes 2,305 canonical cases with exactly one failure: recipientqueuetests.queued_private_frames_cannot_survive_reseat_reconnect_or_observer_role_change reports "private frame survived a new seat generation". This reproduces the intended boundary failure without a server crash; do not confuse it with the rejected vision fixture. Implement origin capture and send-time validation of actual ServerPlayer/connection identity, runtime/slot, live generation and primary. Preserve the actual player object for PLAYER sends instead of resolving its UUID to a later connection. Unchanged contexts, including unrelated peers, remain eligible. Verified ServerPlayer.connection's exact ServerGamePacketListenerImpl type in pinned engine sources; no wire/persistence version change. Full cloud acceptance pending.

- 2026-11-20 · Context-filter verify 44623883519 on 38a7d3ae stops in main compilation, zero executed canonical cases: ReferenceEquality flags the deliberate ServerPlayer identity comparison. Verified pinned Entity.equals compares numeric entity ids, not object identity; replacing the check with equals would change the boundary. Document and narrowly suppress only this intentional comparison method, retaining exact ServerPlayer/connection identity and all global ErrorProne/Werror settings. Full cloud acceptance remains pending. The following delayed-callback contract is drafted separately and is not part of this fix.

- 2026-11-20 · T9.1 acceptance: verify 44624637029 on 5d969b64 passes all 2,798 canonical cases, zero failures/errors/skips. Actual two-peer queue case and four live-generation cases are present and pass; same-recipient fresh frames and unrelated peer frames remain delivered. No wire/persistence version or global lint/threshold changes. Parent T9 remains unchecked.

- 2026-11-20 · T9.2 test-first adds a delayed command result across an issuer's role/generation change. Submit through the synchronous typed gateway so the command is queued before reseating; the result still arrives asynchronously. Require actual original core movement orders and a second peer's accepted reply before asserting absence of the old issuer reply. This avoids treating rejected ingress or missing transport as privacy success. Callback production code intentionally still resolves UUID only in this red checkpoint.

- 2026-11-20 · T9.2a red verify 44626091098 on 3b6562f0 executes 2,306 canonical cases with exactly one failure: delayed feedback rebinds to a changed recipient. The prior queue case passes; original command application and the unrelated peer's accepted reply are positive controls. Capture the issuing recipient context before asynchronous submission and validate that same origin before producing feedback; do not resolve a later UUID seat as the response's origin. Full cloud acceptance pending.

- 2026-11-20 · T9.2b/c test-first: actual two-peer full join must renew the recipient generation, drop pre-join private frames, resend unchanged treasury/building/deposit/full-vision snapshots, clear the old query while preserving the other peer's query, and accept a fresh query. Client m7-coop adds an atomic same-match full-join DTO replay after its eight captures, requiring established private data to be cleared; it explicitly does not claim an actual network reconnection. Existing image references/thresholds remain unchanged. Production reset code is deliberately absent.

- 2026-11-20 · T9.2a acceptance: verify 44627171948 on 14a4528b passes all 2,799 canonical cases with zero failures/errors/skips. Independently read the passing actual delayed-feedback case; original movement applies and the unrelated peer receives its accepted reply, while the stale issuer reply is absent. T9.2b/c test checkpoints are committed separately at 77b90c16; their production reset behavior is not implemented/accepted yet.

- 2026-11-20 · T9.2b red verify 44628605124 on 974573de executes 2,307 canonical cases with exactly one failure: full_join_renews_the_view_and_resends_stable_private_snapshots_without_old_queries reports reuse of the live recipient generation. T9.2c cloud m7-coop 44627964174 on 77b90c16 reaches the actual established view and reports "same-match full join retained a previous client view". Both boundaries are reproduced independently; no reference or threshold change.

- 2026-11-20 · Candidate full joins validate the actual connected seat/player, renew only its non-persisted recipient generation, and reset replication/query memories when their captured context changes. Rebuild the primary faction's full vision delta for a new/co-op view; retain unrelated subscriptions. Query acceptance also validates the supplied connection/seat context. Client full joins clear private model/state/debug views even for the same match id. Add a pure live-renewal contract preserving the seat, reservation and unrelated peer. All global gates/wire/save formats stay unchanged; cloud verify and m7-coop acceptance pending.

- 2026-11-20 · T9.3 structural candidate inventories actual Strategos attachment registrations (currently none), with an injected unlisted-id counterexample, and adds a B6 bytecode rule forbidding AttachmentType.Builder.sync. A server-only fixture remains allowed and a client-sync fixture must be rejected. Verified the exact NeoForge registry and builder API in pinned sources; architecture-only SDK stubs are never shipped. Runtime private state continues through explicit recipient projections. No dependency/version or existing gate change; cloud execution pending.

- 2026-11-20 · T9.2b/c acceptance on 39495d50: full verify 44629974163 passes all 2,801 canonical cases, zero failures/errors/skips. Independently inspected full-join engine case (0.875 s) and pure renewal preservation case (0.001 s), both passing. Cloud m7-coop 44629985316 reports sameMatchFullJoinClearsPrivateView=true and eight captures; personally inspected eight raw and eight normalized PNGs. Four normal comparisons pass (max NMSE 1.2883e-8 < 1e-5), all four altered references are rejected. No golden changes. Recorded recipient/full-join pitfalls in the knowledge base. T9.3 matrix/final gates remain open.

- 2026-11-20 · T9.3 structural verify 44632733511 on 2aeee13b passes all 2,803 canonical cases, zero failures/errors/skips. The live attachment inventory, unlisted-registration counterexample and B6 local-only/synced-fixture rule execute and pass. Add actual unbound-spectator denial versus explicit-observer query/zero-command-rights acceptance, and a paused-full-join initial snapshot contract. The paused producer currently excludes PAUSED; retain its expected red evidence before changing that boundary. No new observer mode or reconnect policy is introduced.

- 2026-11-20 · Matrix red verify 44634072909 on 3a2dd1a4 executes 2,310 canonical cases with exactly one failure: paused full join receives a current transport marker but no initial private snapshots/full vision. Independently read the passing actual spectator-denial/explicit-observer/zero-rights case (0.866 s).

- 2026-11-20 · ce817013 contains the two added transfer contracts and suite registration only. Its attempted producer edit stopped at an incorrect four-site precondition (the file actually has five gated producers, including HUD), but the shell continued to formatting/commit. Preserve that pushed history and its immutable test run; do not call ce817013 a runtime fix. Add explicit native-command exit guards to subsequent edit pipelines. Apply the actual five-site RUNNING-or-PAUSED projection change separately, without resuming or stepping the core.

- 2026-11-20 · Transfer contracts cover identical UUID/connection/slot/primary across different runtimes with deliberately reused match-local unit handles, clearing the former subscription before a fresh query, plus a real replacement MockViewer connection with the same UUID. The replacement test also invokes a producer retaining the old ServerPlayer after new admission, so UUID lookup cannot silently rebind it. Current/unaffected-peer positive deliveries are required. Full acceptance pending.

- 2026-11-20 · Transfer checkpoint 44635868869 on ce817013 executes 2,312 canonical cases with only the expected paused-full-join failure. Both cross-match and replacement-connection cases pass. Actual paused projection fix 56777778 is under cloud verify 44638836035. Main fetched: zero missing commits. Add an actual fog-engine counterexample for mixed visible/hidden world events within one 16-block batching page and shots with either visible endpoint; both recipients must receive their own positive FX. This restores the existing M6 solo-visibility privacy floor in NET-03, without M8 shared vision or new observer policy. Production FX fan-out intentionally remains unchanged in this red checkpoint.

- 2026-11-20 · Individually inspected transfer XML from 44635868869: replacement connection 0.588 s and cross-match/reused handle 0.625 s pass. New same-branch workflow concurrency automatically cancelled verify 44638836035 when the next checkpoint was pushed/dispatched; it is not accepted evidence. Preserve this cancellation and await 44639190722 on 1eaa5bf5 before pushing another edit. That checkpoint includes the paused fix and intentionally unfiltered FX test.

- 2026-11-20 · Verify 44639190722 on 1eaa5bf5 aborts the GameTest server on the new fixture's overlong profile prefix (10 characters; harness allows at most 8). Its 2,029 completed pure/structural cases pass, but no canonical engine XML is produced: do not accept paused or FX engine behavior from this run. Correct the prefix to fx-priv and extend the same counterexample to four peers (co-op primaries, a granted-control ally and an opponent), with explicit visibility preconditions and positive events for every connection. Keep production FX filtering uncommitted until this corrected fixture reproduces the actual leak.

- 2026-11-20 · Corrected fog checkpoint 44640134328 on bddc0d10 executes 2,313 canonical cases with exactly one failure: co-op primary receives hidden FX. Every peer's visible-event positive control and the actual grid preconditions passed before the negative assertion. Independently read the passing paused-full-join case: the five-site RUNNING-or-PAUSED snapshot change fixes its reproduced failure. Apply per-event primary-faction FX projection, retaining either-end shots, revealed maps, explicit ADMIN observers and vanilla body trackers. Extend the final engine matrix with an explicit observer who receives all seven events and an unbound connection that receives none. Full acceptance pending.

- 2026-11-20 · Candidate c3e653f3 runs verify 44641187086 and full-ci 44641218952 in the cloud. Start independent specified T11.1 test-first while those gates finish: current authenticated connection/sequence boundaries, then all-C2S field validation and rejection/rate/kick policy in T11.2/T11.3. No scope, wire token, fuzz acceptance or parent completion is implied. Retain local commits until the existing cloud runs complete to avoid branch-concurrency cancellation.

- 2026-11-20 · T11.1 test-first actual-engine contract replaces a MockViewer connection with the same UUID, then invokes the typed gateway with a retained predecessor ServerPlayer and with the fresh player. Distinct owned units prevent the fresh move from hiding the old move. Require fresh accepted feedback and an actual core order before asserting that the predecessor's unit remains unordered. Production ingress deliberately unchanged; no acceptance until the cloud counterexample and fix pass.

- 2026-11-20 · T9 candidate c3e653f3 full-ci 44641218952 passes all 23 jobs. Verify 44641187086 runs 2,313 canonical cases with one failure, existing nettests.shot_fx_audience (no shot FX). Independently read the passing six-connection primary/co-op/granted/enemy/observer/non-member FX matrix (1.179 s) and paused full join (1.792 s). The old shot fixture uses Explored, not Revealed, and has no vision-producing unit; membership alone no longer authorizes its synthetic volley. Add an own unit at the release point and wait for its actual current vision stamp before the one-shot send, retaining all original three-launch/one-impact/data/non-member assertions. No runtime visibility fallback, threshold or retry change. T11.1 test-first contract is now a separate local commit and may intentionally fail the next combined verify.

- 2026-11-20 · Verify 44744811440 on cd193572 executes 2,314 canonical cases with exactly the intended T11.1 failure: predecessor command mutates the replacement connection's match, after fresh accepted feedback and a distinct fresh unit's actual order. All T9 cases, including the corrected original shot audience fixture, pass. Apply a current RecipientContext/actual online connection check at the commands entry before UUID seat lookup and rate accounting. A stale handler receives the stable stale_connection counter and cannot spend the replacement's violation budget; delayed replies retain the same captured origin. No same-connection match-epoch, replay-window or whole-T11 acceptance is claimed.

- 2026-11-20 · Prepare T11.1b replay counterexample: two legitimate queued orders, a duplicate batch, an older batch, a partially overlapping batch and a fresh non-overlapping positive order. Distinct queue destinations expose repeated application. Require fresh accepted feedback and its actual final destination before comparing the exact three permitted orders. Production replay handling remains unchanged. Unify the ordinary-order and placement client sequence source before enforcing a per-view high-water mark, preserving the wire shape.
- 2026-11-20 · Local C: free space exhausted while writing the next test; the tracked file was truncated before any commit. Restored it from HEAD, removed only ignored downloaded archive copies and generated test worlds inside this worktree, and rebuilt the pending edit. Use temporary-file replacement for subsequent source writes so a failed write cannot truncate the original. Existing remote commits and cloud gates are unaffected; no local tests were run.

- 2026-11-20 · T9 complete (12/28 parent steps): verify 44746013321 on e501bf96 passes all 2,809 canonical cases, zero failures/errors/skips; individually read seven relevant engine cases (current/predecessor connection, FX matrix, spectator/observer, replacement connection, paused full join, full reset, cross-match reused handles), all passing. Full-ci 44641218952 on c3e653f3 passes all 23 jobs, with 249 canonical slow/core cases independently counted. Same-match client reset retains inspected scenario 44629985316 and unchanged goldens/negative controls. NET-03 remains in_progress for T14's existing ping/marker criterion; M8 shared vision and native human gates are not claimed. T11.1a origin guard is accepted by the same full verify; whole T11 remains open and the newly separate replay contract is expected red.

- 2026-11-20 · T11.1b red verify 44747481877 on 294b0e72 executes 2,315 canonical cases with exactly the intended repeated/older/overlapping batch queue failure after fresh accepted feedback and its actual destination are present. Apply the bounded whole-range cursor per current recipient context; permit gaps, reject overlap and int overflow before submission, and prune invalid contexts each flush/logout. All four production client CommandBatch constructors now use one RtsMode-owned non-wrapping counter. Protocol 6 explicitly rejects older independent-counter clients; wire record layout and saved schema stay unchanged. Four pure cursor boundary contracts and actual full-view renewal/continuing-order positive controls accompany the fix. Full cloud acceptance pending.

- 2026-11-20 · Begin independent T11.2a test-first decoder foundation while replay verification runs: inventory all nine registered C2S types, with four malformed-input shapes and a byte-exact valid positive for each. Existing Commands/LobbyAction already return refusal values; the other seven use strict ByteBufWire decoding and currently throw out of the network codec. These tests target the actual registered StreamCodecs, not a detached decoder. T11.2b retains handler/current-sender/field/state contracts; T12's permanent corpus is not claimed here.

- 2026-11-20 · T11.1a/b acceptance: verify 44748687209 on 1f70e195 passes all 2,814 canonical cases, zero failures/errors/skips. Independently inspected the actual queue replay/older/overlap/full-view-renewal case and all four pure range contracts, passing. Current-origin protection remains included. Protocol 6 is declared for the shared-counter semantic contract; binary layout and save schema remain unchanged. T11.2a's next decoder fixture is separate and expected red; field/handler/rate/kick and T12 corpus acceptance remain open.

- 2026-11-20 · T11.2a red verify 44750079802 on 6077e340 executes 2,857 canonical cases with exactly 28 decoder failures: seven strict C2S types throw for the four malformed shapes. Independently checked all 46 cases in the new fixture, including nine byte-exact valid positives, passing. Commands and LobbyAction's existing refusal behavior remains valid. Apply a bounded consumed-refusal server codec to the other seven, with nullable refusal markers and stable handler reasons before state/permission operations; strict S2C decoding and legacy command/lobby refusal descriptions remain unchanged. Add an actual decoder-to-registered-handler mixed-type contract: 100 violations retain legitimate own/peer command application and match membership/lifecycle; stable reasons cover all nine, and the 101st disconnects only the offender. New state/kick evidence is pending cloud execution, not implied by the unit result.

- 2026-11-20 · Main fetched again: still d39069e7, zero missing commits. Begin T11.2b field contracts while decoder/handler foundation verifies: actual registered camera/mode/control decoders must refuse non-finite fields and unsupported SPEED values before any state mutation. Construct raw wire vectors so constructor validation cannot hide a decoder escape. Existing byte-exact valid controls remain required; current-sender and remaining rate/handle contracts stay separate.

- 2026-11-20 · T11.2a foundation acceptance: verify 44751375106 on cfd9f0f6 passes all 2,861 canonical cases, zero failures/errors/skips. Independently inspected all 46 actual codec contracts and the engine mixed-type 100/101 violation case, passing. Each of nine stable handler reasons is present; legitimate owner/peer commands actually apply at the allowed boundary, membership/lifecycle stay valid, and only the offender is disconnected on the 101st. This accepts consumed decoding refusals and that shared-policy boundary, not remaining field/current-sender/rate/fuzz work. The next separate field checkpoint adds 41 raw vectors for non-finite camera/mode/control values and unsupported finite SPEED values; production numeric validation is deliberately unchanged.

- 2026-11-20 · Numeric-field red verify 44752933204 on d57837cb executes 2,899 canonical cases with exactly 41 intended field failures, no errors/skips. All raw NaN/infinity camera/mode/control and unsupported finite SPEED vectors escaped as valid records. Apply canonical typed-message invariants and preserve WireException at each core decoder boundary; add three L1 typed-model/wire-fault contracts. Existing nine valid byte-exact controls and the actual 100/101 engine policy remain unchanged. Full cloud verify pending; core codec changes also retain the required cloud L6/JMH gate before T11 closure. T11.2b current-sender work and T11.3/T12 remain open.

- 2026-11-20 · Prepare the independent T11.2b all-C2S current-origin counterexample while numeric-field verification runs. Establish a fresh same-UUID connection as the actual lobby host with private transport and backend-positive controls, then invoke the real registered timed lobby handler with the retained predecessor context and a legitimate Cancel intent. The old context must not cancel the replacement's lobby, and a fresh Ready intent must still apply. Verify IPayloadContext.player and IPayloadHandler.handle signatures in the pinned NeoForge source jar before constructing the narrow test context; use a solo batch for the shared lobby service.

- 2026-11-20 · Numeric-field functional acceptance: verify 44754651943 on 9935db19 passes all 2,905 canonical cases, zero failures/errors/skips. Independently inspected the 41 actual decoder field vectors and three L1 typed-model/WireException contracts, all passing. The existing nine byte-exact controls and mixed 100/101 engine contract remain green. L6/JMH for the core codec changes remains required before T11 closure. Add the separate actual timed-handler/lobby/backend predecessor-context counterexample; common all-C2S origin production changes remain uncommitted until its immutable red result. Verified IPayloadContext.connection/listener, public ServerCommonPacketListenerImpl.getConnection and Connection.isConnected in pinned sources for the subsequent transport-level fix; pre-seat current template/lobby traffic must remain allowed.

- 2026-11-20 · Origin checkpoint 44756615244 on 97fd1806 stops before engine execution because the new solo batch lacks its mandatory AfterBatch hook. Its 2,032 executed canonical cases pass, but no origin/backend behavior is accepted from this run. Register the batch's normal cleanup through afterBatch (close mock viewers, dispose test matches and verify batch-end invariants), retaining all harness checks. Keep the production origin candidate uncommitted until the corrected fixture reaches its actual counterexample.

- 2026-11-20 · Begin independent T11.3 kernel-policy contracts while the corrected origin counterexample and core JMH run: fixed approved limits (80-command burst, 40 commands per 20 server ticks, 3,000 handles, rolling 100/101 violation threshold over 1,200 ticks), failed-admission atomicity, capped idle refill and isolated forget. Tests use literal public limits so raising implementation constants cannot silently weaken the gate. No rate-policy implementation change or all-C2S aggregate-rate acceptance is implied.

- 2026-11-20 · Corrected origin red verify 44774512088 on 70da61a3 executes 2,320 canonical cases with exactly one failure: the retained lobby context cancels the replacement's actual lobby after fresh backend/private-view host controls passed. Apply the common timed-handler gate against the exact current player/listener/open IPayloadContext transport, without requiring a match seat. Existing queued-context checks reuse the same transport identity method; stale handlers count stale_connection without spending the replacement's rate/kick budget. Add six fixed kernel rate-policy contracts prepared independently. Full functional acceptance pending. Paired core JMH 44774432743 runs separately on 97fd1806; its core source tree is identical to accepted numeric source 9935db19, and the existing baseline/threshold/allocation/report guards are unchanged.

- 2026-11-20 · Prepare the T11.3a real auxiliary-burst counterexample in its own solo batch with a normal cleanup hook. Send 81 valid-shape mismatched template acknowledgments, establish an actual backend resend and accepted owner/peer movement, then require exactly one auxiliary-rate refusal. After at least 40 ticks, repeat the full capped burst and prove both command paths still work. Numeric kernel refill boundaries remain in L2, avoiding a timing-dependent engine assertion. Production auxiliary-rate admission is deliberately unchanged in this checkpoint.

- 2026-11-20 · The auxiliary-rate fixture invokes the real registered timed template-ack handler synchronously with the actual live player/listener/transport context, fixing each burst to one server tick. Core command positives still traverse the mock connection pipeline and acknowledgments cause real backend resends. This avoids making the exact burst threshold depend on asynchronous packet scheduling; it does not claim raw-wire ingress timing.

- 2026-11-20 · Current-origin functional acceptance: verify 44776130049 on b93d8f1d passes all 2,912 canonical cases, zero failures/errors/skips. Independently inspected the real stale-lobby-context/backend case and six fixed kernel-policy contracts, all passing. Fresh lobby creation/private state/ready/cancel still works; predecessor cancellation is absent. Existing numeric fields, nine decoded refusals and mixed 100/101 engine controls remain green. The new independent auxiliary-burst fixture is expected red because production auxiliary processing has no shared admission bucket yet. Core L6 comparison 44774432743 is still finishing its report publication; no performance verdict is claimed here.

- 2026-11-20 · Auxiliary red verify 44778064896 on e1dc2d01 executes 2,321 canonical cases with exactly one failure: no single refusal at the 81st auxiliary request. Actual backend template resend and accepted owner/peer orders passed before that assertion. Apply the separate 80-burst/40-per-20-tick auxiliary bucket to seven well-formed auxiliary handlers and lobby intents, after nullable refusal checks, preserving tighter per-type checks and the independent command/handle budget. Strengthen the stale-context case with 100 predecessor intents plus one current malformed frame and a valid Ready control, proving stale audit does not consume the current connection's kick budget. Full cloud acceptance pending.
- 2026-11-20 · Core L6 acceptance: paired JMH 44774432743 on 97fd1806 passes the unchanged completeness, 15 percent and allocation gates against verified control d7a8911b. All 30 configurations/28 methods are present; both result SHA-256 values match report-guard.json. Maximum primary-time ratio is 1.0438057444 (ShotBench.volley60), below 1.15. Candidate core source tree equals accepted numeric source 9935db19. This is the existing same-host supplemental cloud comparison, not a claim of new native Mac or L7 evidence.

- 2026-11-20 · Begin T11.3b stable rejection-code contracts while auxiliary admission verifies. Strengthen the existing actual non-operator debug refusal with an exact increment of a stable debug_permission code, retaining its original no-feed and total-violation controls. Current producer embeds permission prose/config in the reason key. Close the protocol/audit reason catalog in the subsequent implementation; ordinary semantic refusals must be auditable without spending the protocol kick budget.

- 2026-11-20 · Extend T11.3b with a real non-host skirmish refusal with accepted owner/peer movement controls: it must be recorded under a stable semantic reason without spending the protocol violation budget. Close the subsequent reason catalog rather than accepting arbitrary diagnostic strings; no new wire field or kick threshold is implied.

- 2026-11-20 · Auxiliary admission acceptance: verify 44780066073 on 38faac03 passes all 2,913 canonical cases, zero failures/errors/skips. The actual two-burst template backend counterexample and strengthened 100-stale-context/current-malformed/fresh-ready control pass. Simulation commands retain their independent allowance. Begin the stable debug/semantic rejection counterexamples with production reason handling unchanged.

- 2026-11-20 · Prepare three L2 catalog/counter contracts before implementing typed reasons. Implement the closed catalog and producer wiring while immutable counterexample source 0134fc3a continues in cloud verify 44783227554; no replacement run or acceptance before its outcome. The stable debug_permission producer and semantic skirmish_permission audit retain their real no-feed/accepted-command/unchanged-violation controls.

- 2026-11-20 · Stable-reason red verify 44783227554 on 0134fc3a executes 2,322 canonical cases with exactly the two intended engine failures: missing stable debug_permission and missing semantic skirmish_permission audit. Original no-feed/total-violation and actual two-peer applied-command controls execute before those assertions. No errors/skips. Apply typed reasons and audit-only semantic counters; extend the semantic fixture to all three dedicated match-control actions, unchanged server tick rate and continued owner/peer commands. Add three catalog/counter contracts and nine match-control policy cases. Functional acceptance and full network gates remain pending.

- 2026-11-20 · Add the remaining per-type subscription engine contract with literal four-query/two-debug request caps. The refused fifth empty query/third unsubscribe must retain the accepted own-unit detail/debug output. Repeat after 20 server ticks, prove continued actual two-peer commands, exact stable audit increments and only the established debug violation charges. Reuse a narrow captured real transport context in the existing auxiliary fixture; no production limits, retries or harness cleanup checks change. Existing camera-jump fifth-request and first-person request/switch-cooldown cases remain intact. Source-only formatting completed; cloud functional run 44784613770 still verifies the earlier reason/policy candidate.

- 2026-11-20 · Typed-reason and control-authorization acceptance: full verify 44784613770 on 855f83b8 passes all 2,926 canonical cases, zero failures/errors/skips, including its required L5 smoke/restart gates. Independently inspected all three catalog/counter tests, nine owner/publication/lifecycle policy cases and both debug/skirmish-control engine regressions (14 cases). Stable permission codes now exist; ordinary skirmish and dedicated pause/speed/resume refusals retain actual two-peer commands and do not consume the protocol kick budget or change tick rate. Remaining per-type subscription fixture receives its own immutable full verify next; parent T11 stays open until then. Main refreshed at d39069e7, zero missing commits.

- 2026-11-20 · T11 acceptance: full verify 44786479783 on f7103b2d passes all 2,927 canonical cases with zero failures/errors/skips. Independently inspected the final per-type subscription scene: actual detail/debug output, exact two/four caps and refill, new post-refill frames and continued two-peer commands all pass. Existing L3/L5, sequence/rate/handle/100-101/current-origin/finite-field contracts remain green. Accepted core JMH 44774432743 covers unchanged production core with all original gates. Mark T11 complete (13/28), retain NET-06 in_progress for T12. Start the specified independent T12.1 sharing the unchanged nine-codec fixture catalog, 27 permanent malformed cases and committed decoder seeds; no fuzz acceptance yet.

- 2026-11-20 · T12.1 test checkpoint: share the unchanged nine-type valid codec catalog with L2/L3 test support; retain every existing malformed/byte-exact decoder contract. Add 27 permanent refusal cases, three committed seeds and 100,008 actual random/mutated/resized generated probes across nine codecs (valid/oversize/truncated/trailing controls are additional and excluded from that count). Each accepted decode must consume all bytes and survive bounded canonical encode/decode; unexpected exceptions/assertions archive exact bytes and seed/index/kind under cloud reports, then propagate. Failure filenames include the permanent case ID to preserve distinct inputs. No production source, limits, layout or build configuration changes. Source-only formatting passed; first cloud gate pending.

- 2026-11-20 · With T11 complete, prepare T12.2 engine corpus/state contracts while T12.1 verifies on immutable 72f894a7. Mirror the 27 permanent vectors into the bounded L3 subset; require byte-identical entries/all-type coverage in L2. Actual codecs produce refusal values for the existing MockViewer registered connection pipeline (not a new raw-framing claim). First prove two applied owner/peer commands and their real journal entries; pause, snapshot the core hash/journal, process all vectors and require unchanged state/authority/lifecycle/journal with exact three-per-type audit counts. Resume and prove two further actual applied/journaled commands and an unaffected peer. No production changes or new timeout/retry allowances.

- 2026-11-20 · T12.1 acceptance: full verify 44789454855 on 72f894a7 passes all 2,964 canonical cases with zero failures/errors/skips. Independently inspected all 37 fuzz cases: nine seeded codec tests, 27 permanent vectors and complete inventory (JUnit parameter names contain their values rather than method names). Each codec executes 11,112 random/mutated/resized probes: 100,008 total across three committed seeds; additional valid/byte-boundary controls are excluded. No unexpected decoder exception or crash artifact was produced. T12.2 candidate checks the entire command journal before/after pause and exactly two added total commands/four player commands after resume, plus unchanged unit count. Its engine/subset gates remain pending; parent T12/NET-06 stay open.

- 2026-11-20 · Begin independently ready T10.1 under the continuing whole-M7 scope; T5/T6/T9 are delivered and NET-05 is in_progress in both roadmap views. Split reclaim/lifecycle, configured once-only expiry and client epoch/cache work before code. Prepare strict monotonic before/at/after/restored-zero unit boundaries and a real fresh-replacement handshake/command positive followed by the predecessor's retained logout event, replay denial and continued two-peer commands. Pinned NeoForge PlayerEvent constructors and PlayerList login/logout event placement verified. Production reconnect/expiry/event handling deliberately unchanged; T12.2 still verifies independently on de4dd109.

- 2026-11-20 · T12 acceptance: full verify 44791164065 on de4dd109 passes all 2,966 canonical cases, zero failures/errors/skips; independently inspected actual paused-state/full-journal corpus and exact L2 subset controls. No malformed entry changes hash/journal/authority/lifecycle; after resume both peers apply exactly two additional total journal commands, four player entries total, unit count unchanged. All 100,008 seeded probes and 27 permanent vectors remain green. Mark T12 and NET-06 done in both roadmap views (14/28). Preserve T10 test-first counterexamples as the next source checkpoint: three expected pure expired-reclaim failures, then actual stale lifecycle continuity; production behavior is deliberately unchanged.

- 2026-11-20 · Extend the prepared T10.1 lifecycle counterexample before guard implementation to the predecessor's late login as well as logout, with distinct fixtures. Both require a positively established fresh same-faction handshake/command path, unchanged fresh recipient generation, retained replay denial and continued actual owner/peer commands. First immutable reclaim run 44793004006 on 449d3fb7 still verifies; it is expected to expose the three pure expired-reservation cases before engine lifecycle acceptance. No production event/clock changes yet.

- 2026-11-20 · First T10.1 red: verify 44793004006 on 449d3fb7 executes 2,325 canonical cases with exactly one actual engine failure: the predecessor logout revokes the fresh replacement's seat after its positive handshake/commands. Zero errors/skips. The aggregate runs L3 before mod:test, so no pure deadline-red evidence is claimed. Isolate the prepared deadline prototype (unchanged exact backup under ignored build), apply only the observed logout identity guard and add the separately prepared late-login counterexample. Next full verify should expose the independent stale-login epoch/reset defect; deadline guards stay unapplied until the primitive gate is actually observed. Normal closed-transport logouts and idempotent timer behavior remain allowed.

- 2026-11-20 · Lifecycle candidate 6db5cf14 verify 44794751509 stops in compileJava, zero canonical test cases: factoring the player identity helper accidentally removed the original method-scoped ReferenceEquality annotation from the listener/raw-transport identity checks. Restore that existing narrow documented annotation as well as the new player-only helper annotation; replacing these identities with value equality would weaken the ownership boundary. No liveness/identity condition, compiler setting, threshold or test gate changes. No logout/login functional acceptance is inferred from this build; the previous observed stale-logout counterexample remains 44793004006.

- 2026-11-20 · Prepare the actual restored-expired login counterexample before applying the preserved deadline prototype. Use a real persistent co-op match/accepted command, save its disconnected sessions, set only the identified slot-0 remaining duration to zero, unload and restore the valid blob through the production registry. Record whether expired login revived it, then positively establish the unexpired co-op peer's handshake/actual shared-faction command before checking denial. Refused login must not enter commander/observer mode or receive match identity; its real command must leave paused hash/whole journal unchanged, with the valid peer still functional. The old harness is closed after unload and the restored owned match is explicitly disposed. No wall-clock sleeps, test-only state injection or short global timeout.

- 2026-11-20 · Source inspection confirms T9 already rejects stale private joins before rotating generation. Refine the late-login counterexample before adding any guard: first establish the fresh first-person observer and its actual boundary clamp, then retain every handshake/generation/sequence/peer control and require the clamp still to work after the predecessor event. CommanderService.enter removes observing state by UUID, so frame-generation assertions alone do not cover this role boundary. Add a bounded owned-transport reconnect helper so polling/cleanup follows the fresh peer rather than the removed predecessor; it never reseats or bypasses authenticated login. No stale-login guard has been applied yet.

- 2026-11-20 · Corrected lifecycle build 44795925980 on 249c7e23 compiles and executes 2,969 canonical cases: exactly three ReconnectAdmissionTest failures (at 1,000 ns, after at 1,001 ns, and restored zero); before-expiry positive and both existing lifecycle engine controls pass, zero errors/skips. Independently inspected all six relevant cases. The original stale-logout counterexample is resolved; T9 already protects generation/private join against old login, while the prepared observer-role clamp counterexample covers its remaining UUID-map side effect. Apply the preserved deadline/result/service prototype only now, retaining the accepted logout identity guard. Add the actual restored-zero positive-peer case and stronger observer-role login case; no current-player login guard yet, so the independent observer clamp regression is deliberately exposed next. Parent T10 remains open.

- 2026-11-20 · Observer counterexample red: verify 44798298229 on 479cb7e1 executes 2,327 partial canonical cases with exactly one failure, zero errors/skips. Independently inspected the fresh observer clamp positive then its loss after stale login; original stale-logout control passes. The actual persistent zero-duration restore now denies role/handshake/commands while its unexpired co-op peer continues, also passing. Add a side-effect-free current open-transport predicate before any ReconnectService login mutation; lifecycle lateness is not a protocol violation. Packet ingress reuses the same predicate and retains its existing stale audit/kick policy. Do not change the counterexample, clamp, clock/sequence/rate threshold or save/wire format. Final T10.1 functional acceptance remains pending.

- 2026-11-20 · T10.1 acceptance: full verify 44821434059 on fa91c15e passes all 2,973 canonical cases, zero failures/errors/skips, including L5. Independently inspected four exact before/at/after/restored-zero boundaries and three actual lifecycle/restore controls: fresh sequence and observer clamp survive predecessor events, expired login cannot regain body/private view/commands, unexpired co-op peer still acts. Current lifecycle predicates are side-effect-free; stale packet audit remains unchanged. Begin specified T10.2a configuration (300-second default, 1..86,400 range, typed DEFEAT/AI_TAKEOVER) then T10.2b once-only faction policy. Keep parent T10 unchecked (14/28) and NET-05 in_progress.

- 2026-11-20 · Prepare T10.2a typed server-start configuration after nine boundary/default/schema contracts: reconnectSeconds defaults to the literal five-minute contract (300), accepts 1..86,400 seconds, and reconnectPolicy is a validated DEFEAT/AI_TAKEOVER enum. The startup settings snapshot captures the policy; roster public nanos constants share the same defaults without changing their limits. NeoForge defineInRange/defineEnum/getSpec/getDefault signatures verified in pinned sources. Fresh/legacy/restored window routing and actual expiry actions remain the next integration, not accepted by this configuration checkpoint.

- 2026-11-21 · Configuration checkpoint: nine explicit default/range/null/schema contracts accompany the typed policy and registered server fields. Source-only Java formatting completed; no local tests or check builds. First cloud verify validates this startup configuration before fresh/restored window routing and expiry effects are integrated. T10.1 immutable acceptance remains 44821434059; parent T10 stays open.

- 2026-11-21 · Before window-routing implementation, add four exact-clock blob contracts: fresh duration, legacy configured window, preserved explicit remaining duration across a shorter future window/save, and zero expiry retained across a larger window. Snapshot equality remains mandatory. Expose the roster's configured window as read-only diagnostics, not a connection mutation; retain default overloads and add configured factory/live/load routes. Production registry/runtime/quarantine routes will consume the captured startup setting. No save/wire version change or wall-clock timing allowance.

- 2026-11-21 · Route the captured timeout into fresh persistent blobs, nonpersistent runtimes and configured quarantine/factory disk reads. Legacy membership receives the configured new window; v2 explicit remaining duration stays unchanged even when longer than the new future window, and zero remains expired. A package-level clock seam makes blob contracts exact without sleeps; existing overloads retain the original five-minute contract. Runtime and live blob still share one roster. No core/wire/save-layout change; policy execution remains T10.2b. Cloud configuration gate on ddccefe8 is independent and still pending.

- 2026-11-21 · Prepare eight pure co-op expiry eligibility contracts before the selector: lone expiry, connected/one-nanosecond retention, duplicate collapse, observer exclusion, independent ordered factions, empty/held sets and invalid negative duration. The selector returns decisions only; live scheduling, canonical policy effects and once-only persistence/restart handling remain unimplemented T10.2b. Window routing and blob contracts share the next cloud checkpoint after the independent configuration gate.

- 2026-11-21 · Configuration acceptance: full verify 44825483804 on ddccefe8 passes all 2,982 canonical cases, zero failures/errors/skips. Independently inspected all nine default/range/null/schema contracts; established T10.1 and prior networking controls remain green. The next checkpoint adds four exact-clock blob/window contracts and eight pure primary co-op eligibility cases, with configured production fresh/restore routing. No policy action is executed by the selector; live once-only action/pause/restart/replay gates stay pending.

- 2026-11-21 · Prepare default DEFEAT policy engine counterexamples before live scheduling: real persistent CONQUEST match/owner command, exact expired slot-0 session after production restore, paused hash/tick unchanged while the live opponent receives its actual private handshake/detail. After resume require the opponent's actual command, canonical single administrative Resign and sole surviving winner. A second scene saves/restores the paused unresolved expiry again to prove recovery without renewing the zero grace or duplicating the action. The selector/configuration routes currently apply no policy; these are deliberately unaccepted until observed red/green and later AI/victory-disabled/replay/S coverage.

- 2026-11-21 · Window/eligibility acceptance: full verify 44827196833 on 592b8261 passes all 2,994 canonical cases, zero failures/errors/skips. Independently inspected the four fresh/legacy/explicit-positive/expired blob-window cases and all eight primary-owner eligibility cases. Live policy actions remain pending; the two new real-engine scenes establish their counterexamples next.

- 2026-11-21 · Repair missing structured Done evidence lines on the already completed MATCH-06 and NET-06 cards. Their detailed milestone evidence was present, but tools/roadmap.py requires the explicit card field. No status, acceptance scope or checker is changed.

- 2026-11-21 · Policy counterexamples: cloud verify 44828656582 on d8c71b0d reports exactly the two new expiry scenes failing at missing configured faction defeat, after their actual paused handshake/detail and resumed opponent-command controls pass (2,329 partial canonical cases). First live slice queues canonical administrative Resign at a running tick only, once per runtime/faction. A read-only defeated query also recognizes resolved restored factions without copying the whole snapshot. AI takeover and victory-disabled trusted defeat remain unimplemented; no parent acceptance.

- 2026-11-21 · Add the ongoing-match resolved-expiry restoration control: three surviving factions initially, one expired owner, actual opponent commands before and after each real restore. Require exactly one canonical resignation before the second save, persisted defeated ownership, a surviving opponent and no reissued command in the restored journal. This covers the runtime-scoped issued set being intentionally absent from persistence. Pending its own cloud gate after the current default-policy gate.

- 2026-11-21 · Prepare a parallel policy contract using immutable explicit AI_TAKEOVER settings at the same production expiry entry, without changing global server configuration. Require one canonical SetAi carrying the shipped battle profile/script, persistent computer control and no later default-policy defeat or controller reset after restore. This intentionally fails until the takeover is implemented. Add replay of the actual policy journal to exact final tick/hash/checkpoints. The battle profile is the existing general combat strategy; undo by choosing another shipped profile in the canonical action.

- 2026-11-21 · Implement the takeover after writing its contract: canonical administrative SetAi carries the actual data-pack battle strategy; refusal fails the match rather than silently marking success. Existing persistent computer control or defeat resolves the expired human ownership across runtime replacement and even a later policy configuration change. Explicit immutable settings allow the engine test to exercise the same production resolver without mutating the global config. AI and resolved-restore/replay contracts are not yet accepted; next cloud checkpoint verifies them together.

- 2026-11-21 · D-05 implementation after writing six core/codec contracts: trusted FactionExpiry journals append-only tag 12, validates the actual match faction, sorts simultaneous factions canonically and persists the existing once-only defeated outcome. Existing tags and Resign semantics are untouched; Victory.NONE stays running. The adapter queues this fact at a running boundary only. Add a third ongoing-match engine variant for the sandbox policy and an explicit paused AI-entry guard. These core ingest/codec changes require fresh S and paired L6 evidence before acceptance; prior finite-value JMH is no longer final for this core tree.

- 2026-11-21 · Default-policy slice accepted by cloud verify 44829406985 on ed6e3893: all 2,996 canonical cases pass, zero failures/errors/skips, including both independently inspected real-engine paused/default-defeat scenes. The initial expiry and an additional paused save/restore each preserve the live opponent and issue exactly one administrative resignation. Subsequent AI/sandbox/resolved-restore/replay additions remain pending their own gate; no T10.2b/S/L6 acceptance yet.

- 2026-11-21 · Cloud performance support: the old hard-coded dependency artifact producer 44606455194 has expired. Expose a dependency_cache_run dispatch input for the paired/completion paths, defaulting to the previously accepted same-branch full-ci 44641218952 (artifact 14585919577 confirmed unexpired until 2026-11-20T23:59:50Z). Pass it through an environment variable to the unchanged positive-id/repository/branch/workflow/job-success validator before download. This also permits using the forthcoming fresh S producer without another workflow edit. No benchmark, gate, threshold, retry or dependency version changes. Undo by pinning a validated producer again.

- 2026-11-21 · Strengthen the actual co-op restore regression under both sandbox and CONQUEST rules: keep the original expired-login denial and accepted same-faction peer controls, add the default-victory policy variant, then require no core defeat, computer takeover or canonical resignation after further live ticks. This verifies the pure primary-retention selector through the real production scheduler; the combined policy run predates this one additional scene and remains immutable.

- 2026-11-21 · Combined policy verify 44831846476 on 2b173058 is NOT accepted: all 2,038 reported core cases (including six new expiry/codec contracts) pass, but the GameTest server crashes at a repeated RUNNING -> RUNNING transition after a one-shot assertion. No L3/XML or AI/sandbox/replay acceptance is inferred. Verified pinned GameTestSequence source: thenExecute catches an assertion, marks failure, and continues later sequence actions in that same tick. Add explicit completed-phase barriers before any following restore/resume so the first failure remains reportable; include exact replay diagnostics. Also add the AI-disable/save counterexample before durable resolution metadata; no unchanged retry.

- 2026-11-21 · D-06 implementation after six persistence contracts: adapter blob 3 requires canonical unique ordered in-range expiryResolved metadata. Valid blob 1/2 migrate with no fabricated resolution history; every existing blob-2 launch/session refusal remains enforced and saved grace is unchanged. Runtime records the durable marker only after the canonical core defeat/controller is present at a completed step; later AI disable and a new runtime cannot re-arm that policy. The marker is adapter reservation bookkeeping, not a replacement for core outcomes/controllers. Core snapshot 7 and protocol 6 stay unchanged. New disabled-controller engine counterexample is already running on the pre-fix immutable checkpoint.

- 2026-11-21 · Guarded diagnostic verify 44833255748 on 7dc964b8 completes without the server crash and reports 2,340 partial cases with exactly five actual final-hash replay mismatches. Checkpoints are absent at these early ticks, so ReplayResult.matches alone would falsely accept them; exact final hash remains mandatory. Both core expiry replay/codec groups still pass. AI-disable does not yet reach its later save counterexample because its earlier replay check fails. Preserve every failure and add bounded snapshot field differences, rather than dropping final-hash checks or retrying unchanged. Blob-3 bookkeeping is prepared independently, not claimed to fix replay.

- 2026-11-21 · Add an independent actual moving-match restore/replay control with no expired reservation and no policy action, so replay attribution does not assume the new timeout action caused the mismatch. Order core/mod unit tests explicitly before the unchanged verify task in the cloud command: Gradle executes the same tasks once, but a GameTest failure can no longer prevent the lower-level blob migration contracts from running. No gate is removed or relaxed; this is execution order only.

- 2026-11-21 · Field diagnostic verify 44834380667 on f3d00ef1 reports 2,340 partial cases/six failures: the five replay failures differ at paths.lastPageChange (live 1 versus replay 4), with one extra unit repath flag; the remaining existing persistence scene pins old adapter version 2 and is updated to the intentional blob-3 contract. Root cause verified in source: MatchTerrain.expect retains a missing restored slice hash without publishing geometry, but pageRefs only returns published pages, so Snapshots.take and the journal start drop that pending baseline. Split T10.2c/D-07 before code to preserve explicit pending references in core schema 8; keep exact replay hashes and strict actual slices for published pages. The no-expiry control and lowest-level-first cloud order provide the next immutable pre-fix checkpoint.

- 2026-11-21 · T10.2c implementation after four terrain/replay and three schema contracts: PageRef now explicitly distinguishes a pending known baseline from published geometry; the three-argument API remains published. Snapshots retain both known categories and restore pending references without eagerly publishing a supplied slice. Schema 8 migrates every schema-7 reference to published meaning, overriding unknown legacy pending fields. Journals need actual slices for every published reference as before; only explicit pending references need no geometry, including across segment starts. This preserves first-capture change detection without inventing geometry or altering hash/input meanings. Actual unchanged and genuinely changed captures, paused re-save, binary replay, segment rollover and the strict published-slice refusal are covered; cloud acceptance pending.

- 2026-11-21 · Lowest-level-first checkpoint 44835831573 on 91fd205d stops at mod:test: 2,420 reported cases/two stale version assertions. All six new expiry-resolution migration/strict-metadata contracts pass independently inspected XML. The roster still expected current blob 2, and the old future-version fixture used 3 (now intentionally current); update the current contract to 3 and the future fixture to VERSION + 1, preserving quarantine and message assertions. L3/no-expiry control did not run in this checkpoint; no additional replay acceptance is claimed. The prepared terrain repair has four continuation/segment/binary-replay and four schema/malformed-legacy contracts, including positive slice availability without early pending publication.

- 2026-11-21 · Stop checkpoint at the operator's request to save and resume tomorrow: implementation ec7067f7 is committed and pushed, with a clean tree before this records update. Cloud verify 44837053433 is still in_progress; no green result, parent completion, S or fresh L6 acceptance is claimed. No new workflows are started at the stop. Resume by reading its immutable report and the compact local session checkpoint, then complete T10.2b/c gates and T10.3 before the remaining M7 work.

- 2026-11-21 · Resume: refreshed main/claims, zero missing main commits. Functional checkpoint 44837053433 on ec7067f7 passes all 3,022 canonical cases, zero failures/errors/skips. Independently inspected four pending-terrain/binary/segment contracts, four schema-8/malformed-legacy contracts, six completed-expiry persistence contracts, seven actual expiry/no-expiry/replay engine scenes and both actual co-op restore variants. Exact final replay hashes now agree without relaxed checks. S and fresh paired L6 remain pending; parent T10/NET-05 stays open.

- 2026-11-21 · Split T10.3a/b before code while immutable T10.2 S/L6 gates run. Write eight bounded transport-envelope contracts before the primitive: exact header/body layout, all signed epoch boundaries preserved as untrusted data, every truncation, over-bound refusal before body decode and integer-overflow rejection. The helper is adapter-only and does not yet change any payload, protocol, admission decision or body limit. Endpoint authentication, protocol 7, counters, seeded ingress corpus and client restoration remain pending; no epoch protection is claimed from the primitive alone.

- 2026-11-21 · After writing the actual six-endpoint stale-view contract, wire protocol 7: an eight-byte server-issued epoch on MatchJoin and the six match-scoped C2S payloads. Keep every body bound; transport caps and MatchJoin byte counters include exactly the required header. Authenticate the live player/transport first, then the decoded epoch against the exact current recipient/runtime/generation before handler state or budgets. Malformed markers retain their existing violation paths. Fresh joins mint globally distinct server-lifetime epochs; disconnect/pruning releases old origins. Client producers capture the current epoch centrally; explicit captured old epochs are preserved. The mock client learns epochs only from actually delivered private handshakes and bounds initial waiting intents; it never reads a server epoch to fabricate a positive. Direct server-side gateway tests still model authority after dispatch; registered RPCs enforce the epoch. Pending cloud acceptance, including existing rate/fuzz/layout checks; camera/group restoration remains T10.3b.

- 2026-11-21 · Preserve the existing operator debug overlay outside a match: epoch 0 is allowed only for an unseated debug request, still through the unchanged permission, auxiliary and type-rate backend. Once seated, debug requests require the same current match epoch as the other five scoped endpoints. Nonpositive epochs on match intents are protocol refusals; actually issued positive old epochs are audited without charging the fresh violation budget. This retains expired/unseated hostile-ingress controls while protecting current-view state. Pending cloud proof; no permission or rate check is bypassed.

- 2026-11-21 · Add a second actual epoch contract before acceptance: the same physical connection moves between distinct runtimes with equal local roster generations and colliding unit handles. An old maximum sequence must not address the new unit or poison its fresh sequence window; the new handshake and actual command remain positive controls. The initial multiplayer group now dispatches its legitimately queued private handshakes after all admissions succeed and polls the actual packets before issuing initial client intents; no core/server-clock step or fabricated epoch is used. Manual clients retain bounded waiting for their first delivered private join; raw sendPacket remains available for intentionally malformed/hostile protocol cases.

- 2026-11-21 · Give the positive wire-epoch counter a cryptographic 62-bit boot namespace with at least 2^62 increments of headroom. A new server process therefore does not predictably reuse an old client-retained epoch; current player/transport/runtime/generation checks remain mandatory. Tokens are ephemeral adapter metadata and do not affect seeds, snapshots, hashes or the measured core tree. The cross-runtime fixture enters the actual commander mode on each admission, matching production reconnect bootstrap.

- 2026-11-21 · Add D-08 before callback changes: source inspection finds MatchRuntime replies keyed by issuer/sequence with put overwriting an older pending callback. A new actual SDK counterexample pauses an admitted own-unit command, issues a full fresh view, admits a foreign-unit command under the same sequence, then resumes. Both commands must stay canonical, only the fresh REJECTED result may be delivered, and the old origin must remain stale. This scene is added before the planned per-submission/FIFO repair; no red result is yet claimed.

- 2026-11-21 · Envelope-only full verify 44906886294 on 17f3d3f3 passes all 3,030 canonical cases, zero failures/errors/skips; all eight envelope contracts independently inspected. The protocol-7 wiring, mock-client bootstrap and three actual epoch/result-origin scenes are a later checkpoint and remain unaccepted. Full-ci 44906327499 and paired JMH 44907123792 are running on the unchanged measured core tree; no final S/L6 result is yet claimed.

- 2026-11-21 · T10.2 S 44906327499: all 24 jobs succeed, including twenty distinct exact-commit AI/replay seeds and complete-soak aggregation. Paired L6 44907123792: both JSON SHA-256 values match report-guard, 30 configurations/28 methods, maximum candidate/control time ratio 1.059109803, existing allocation and 15% gates pass. No baseline or threshold changed. T10.3 first wire verify 44910715258 stops at one legacy error-message expectation; update its framed cap from 4096 to 4104 before rerunning, without changing production bounds.

- 2026-11-21 · T10.3a reply-origin repair: write identity/value and callback-collision contracts first. Inspection shows AI commands use the same positive sequence space, so issuer/sequence FIFO cannot safely route all outputs. Carry the original envelope only in transient CommandResult metadata; retain legacy constructors, value equality/hash and diagnostic rendering, and route adapter callbacks by IdentityHashMap. Restored/core-generated/no-reply submissions cannot consume a live callback. Commands, canonical order and wire/save/journal/hash formats are unchanged. This core output allocation change needs fresh S/paired L6; no new green acceptance yet.

- 2026-11-21 · Counterexample verified: 44911384604 on cf94c07f fails the actual fresh-view/reused-sequence scenario with retargeted old feedback. Its other failures identify legacy fixture ingress without an actual private handshake/header. Update commander/order fixtures to join, flush and consume the real private handshake; direct typed rate probes and raw positive packets capture only that delivered epoch. Keep raw hostile routing unchanged and extend its oversized probe by exactly the new eight-byte header. An unseated camera intent now must fail epoch admission, with an explicit violation assertion and unchanged-position check; backend camera-bound refusal remains separately asserted. No production zero-epoch bypass or gate relaxation.

- 2026-11-21 · Verify 44912220509 stops at ErrorProne IdentityHashMapUsage: a concrete identity map must not be declared as ordinary Map. Keep the identity-specific field type explicitly, without suppression or weakening -Werror; rerun unchanged behavioural gates.

- 2026-11-21 · T10.3b.1 foundation: five pure cache contracts cover confirmed same-match reconnect, separate match state, realm/account collisions, unconfirmed saves and unknown-realm refusal. Wire the private delivered join and logout boundaries to a session-only scoped cache; reset automatic RTS entry and transient selection/placement/jump state while preserving the old confirmed camera/groups before revocation. Verified Minecraft 1.21.1 source APIs for current server address, account UUID and integrated-world root; these keys stay in memory and are never logged or persisted. T10.3b.2 generation validation and b.3 actual cloud client evidence remain separate pending gates.

- 2026-11-21 · Verify 44912627074 passes the paused reused-sequence regression and the new origin contracts; one camera expectation remains. The backend refusal count is two (out-of-bounds plus its existing rate cap), independently of the unseated epoch refusal. Restore that original count and keep the new explicit unseated violation/unchanged-position checks. Full green remains pending.

- 2026-11-21 · T10.3b.2 D-09: add bounded group_restore private validation after a full view, with exact epoch/match and live controlled handles under the existing primary-visibility floor. No hidden ally or visible enemy handle is disclosed; observers receive empty validation. Pure contracts cover the full 8,207-byte bound, signed generations, truncations, duplicates, immutable data, privacy and exact-generation cache intersection. Restore only after the matching first frame; ignore stale/wrong-match/duplicate frames, retain pose and discard reused/dead/foreign cached handles. Wire explicit player-only registration, real byte accounting and an actual two-peer private-delivery assertion. Existing summaries, their cadence, command budgets and body bounds remain unchanged. Pending cloud acceptance and actual client restoration evidence.

- 2026-11-21 · T10.3 functional checkpoint: verify 44913415547 on 9b8deabb succeeds with all 3,043 canonical cases, zero failures/errors/skips. Individually inspected 2 core identity/value cases, 3 callback cases, 3 actual epoch scenes and 5 realm/account cache cases. Dispatch fresh full S and paired L6 on that exact verified candidate for the changed core output allocation path. T10.3b.2 later mod-only validation and actual L4 restoration remain pending. No parent or NET-05 completion inferred.

- 2026-11-21 · Fresh core gates are full-ci 44914443023 and paired-jmh 44914446919, both pinned to verified 9b8deabb. The following group-restore changes are adapter/docs only and keep that core tree. Validate cached handles once at the new private frame, not on every local camera re-entry: groups created later in the confirmed view must survive first-person round trips. A seventh cache contract covers that control.

- 2026-11-21 · T10.3b.3 actual client counterexample/evidence scenario m7-reconnect: create and pause a persistent match, cache a real owned group and settled camera, Save and Quit, reopen the same world without manual re-admission, require automatic UUID reclaim under a fresh epoch and retained camera/group, then open a distinct world deliberately reusing match id and unit handle and require empty old groups and a different camera. Capture all three states. The runner still requires every section rendered but recognizes the actual RTS screen as a loaded gameplay screen; otherwise automatic reconnect entry would deadlock its loading phase. Only this new three-load scenario has a finite 360-second process budget; all existing scenario bounds and image/result checks remain unchanged. Pending cloud run and visual inspection, not native/human L7 acceptance.

- 2026-11-21 · Verify 44914619279 stops at compileTestJava: a type-use nullable annotation on a nested Scope belongs after the enclosing type qualifier. Correct the test helper parameter to ClientResumeSession.@Nullable Scope; retain all seven cache/negative controls and rerun full verify. The 2,035 completed core cases are not full validation of the new adapter change.

- 2026-11-21 · Client scenario 44914977463 stops before opening a world at the same nested type-use syntax in its saved Pose field. Correct to ClientResume.@Nullable Pose and document the compiler pitfall. Strengthen the actual restoration case to a nondefault 60-block camera height so the initial commander-body reset cannot hide a restoration/rebase error. No runtime/visual acceptance inferred from compilation; rerun the bounded actual scene.

- 2026-11-21 · B12 source audit identifies the new group_restore registration missing from engine-surface.json. Add the exact new payload id to the existing inventory; keep registry-to-inventory equality strict. The current 81039568 verify is an obsolete candidate for this inventory gate and cannot be accepted as green; no check is relaxed. T13 source audit only: pinned engine confirms teleport threading at line 1205, spectator camera attack at 1767 and broadcast eligibility at 957; no T13 code or acceptance yet.

- 2026-11-21 · Actual L4 44915473101 on 81039568 compiles and performs Save and Quit/reopen. It confirms automatic UUID reclaim and retained owned group, then refuses acceptance because the 60-block camera pose is lost. Inspected its before_reconnect PNG (real paused RTS view); no accepted golden is claimed. D-10 repairs only the restoration/body-follow ordering: reuse the ordinary local RTS body placement immediately after the authenticated camera jump, preserve server correction/clamps and remove the prematurely consumed pending marker. Repeat the exact real reopen/other-world scenario with unchanged pose tolerances and archive explicit expected/actual pose fields.

- 2026-11-21 · Paired L6 44914446919 on 9b8deabb passes all four expected job outcomes (paired success, three skipped), the unchanged 15% and allocation gates, and all 30 configurations/28 methods. Both report SHA-256 values and the canonical Git manifest digest match report-guard; maximum time ratio 1.035634975. Current HEAD has the identical core tree. Full S remains running. Verify 44915658592 on 81039568 confirms seven cache and four frame cases with zero issues, but six strict B12 inventory counterexamples fail solely on the missing new payload id; the exact inventory entry was already committed in 2b3505e5. Dispatch latest full verify with that fix and the actual-camera repair; no thresholds or inventory checks changed.

- 2026-11-21 · L4 44916205994 remains red with explicit expected/actual data: X/yaw/height match, but focus Z moves from -28 to -2.79252862445, exactly the default-to-saved height projection difference (60-24)/tan(55 degrees). Source confirms zoomTo updates the requested height but not the rig current/last published poses. Write two pure contracts for the very first restored eye and unchanged focus clamping, then bootstrap the saved rig with zoomTo plus jumpTo before producing the authenticated jump/body placement. This is adapter-only; core source and accepted L6 remain identical. No pose tolerance or actual-world check changes.

- 2026-11-21 · Full verify 44916531948 on 530de165 passes all 3,049 canonical cases, zero failures/errors/skips, including strict B12 and the actual two-peer private group-frame contract. Actual L4 44917002509 on 64f4055a succeeds: automatic saved-world UUID reclaim, a new epoch, retained group, exact expected/actual focus (-36,-28), yaw 0 and height 60, and no camera/group restoration in the other world with colliding numeric identities. Inspected all three PNGs. The restored frame still shows unloaded outer viewport chunks, so these are functional evidence, not accepted goldens. Stabilize only the fixture viewport: force-load 224 flat chunks (below vanilla 256), disable ambient spawns, require every engine-defined view chunk plus a drained renderer queue, and wait for HUD/capture completion. Spectator chunk generation stays disabled; no result/pose tolerance is relaxed. Capture baselines only after this stronger readiness gate.

- 2026-11-21 · Stable-viewport L4 44918194693 on 1cb19efd succeeds with all actual reopen/realm checks and exact expected/actual camera. Inspected all three canonical candidates: no sky holes, group 1:1 visible before/after, private detail panel reset after reconnect, and no old group/camera in the other world. Copy exact cloud bytes to the scene goldens and docs/media/m7/reconnect with portable result/image-hash evidence. No image masks or threshold changes. Repeat on a fresh worker for normal comparison and the existing inverted-golden refusal.

- 2026-11-22 · Close T10 automated implementation: verify 44918199224 all 3,051 cases pass, inspected nine cache/four frame/three actual epoch cases. Full S 44914443023 all 23 jobs pass, 249 slow/soak cases, distinct seeds 1–20 all from 9b8deabb and 896,421 total ticks. Paired L6 44914446919 already verified unchanged 15%/allocation gates, all 30 configurations/28 methods and report/manifest hashes; subsequent core tree is identical. Repeat L4 44918953137 proves all actual reopen/realm checks, three NMSE-0 frames identical to the inspected baselines and all three inverted copies rejected at the unchanged 1e-5 threshold. NET-05 stays in_progress for its explicit T25 two-client mid-fight L7 criterion. Begin T13.1 under the whole-M7 instruction; no human/native/art/main approval inferred.

- 2026-11-22 · T13.1 tests before hooks: two actual vanilla packet scenarios first prove unseated vanilla spectator teleport/camera positives, then deny the same routes for a seated commander without disconnecting it. Capture the denial before logout cleanup can restore state and mask a failure. Attack targets a real unit body within the engine interaction range. Both tests use the real authenticated mock connection and vanilla handlers, not direct policy calls. Pending expected counterexamples on the unprotected implementation; no production guard or mixin is installed yet.

- 2026-11-22 · T13.1 implementation prepared after the two actual packet counterexamples: the teleport mixin delegates only after vanilla PacketUtils thread handoff (the exact ServerLevel overload is verified in pinned source and javap bytecode), before any target lookup. The attack hook delegates at ServerPlayer.attack HEAD. CommanderGuard derives active connected membership/mode from the current matching server and authenticated live transport; ordinary/non-match spectators retain vanilla behavior, and own-payload budgets are untouched. Add strict mixin-class and injection-target inventory probes over declared configs/original own class bytes, with unlisted-class and unlisted-hook counterexamples; no direct loading of mixin classes. Pairing, body bounds and compatibility/S closure remain T13.2–4. Pending cloud acceptance; no parent criterion marked complete.

- 2026-11-22 · Baseline 44959018059 on 4a2838ce confirms both real counterexamples after their vanilla positives: the member teleport moves the commander, and the commander attack takes the actual unit camera. No other failure among 2,775 completed cases; the failed run is not a full acceptance result. Install the narrowly scoped server-thread hooks and strict class/injection inventory, then run the same full verify unchanged. T13.2 pairing and T13.3 bounds are still unimplemented.

- 2026-11-22 · Verify 44960146887 stops at ReferenceEquality in the explicit server comparison before running tests. Reuse the already-tested gateway authentication as the single identity check: it reads this server player list and pins the exact player/listener/open transport (RecipientContext.connectionCurrent), so the separate server comparison is redundant. Retain the server-thread guard before any lookup and all active-member/mode checks. No equals substitution, suppression, budget or check-policy change; repeat full verify.

- 2026-11-22 · T13.1 accepted: cloud verify 44960721926 on fc81d04e passes all 3,055 canonical XML cases, zero failures/errors/skips. Individually inspected the two real vanilla packet cases and strict mixin inventory counterexamples. Begin T13.2 test-first: visible enemy-to-commander removal with same-primary co-op control, and stationary player-body fog removal/return while the core-unit visibility version stays unchanged. New regression code is pending cloud compilation and expected counterexamples; no body-pairing production change yet. Main remains d39069e7 with zero commits missing after fresh claims fetch.

- 2026-11-22 · T13.2 implementation prepared: reduce vanilla broadcastToPlayer at RETURN; derive same-match authenticated primary identity, explicit observer permission, same-primary co-op permission, spectator denial and current-cell fog for other bodies. No shared allied vision is introduced. TrackerRefresher uses the primary faction, compares denied player subjects independently of unit bits, pins viewer cache to match/generation/transport, prunes disconnected viewers and deduplicates the public move fallback. Strict inventory includes the new injection. Add a separate stationary P2-to-F0 core-unit reveal control so the player-body refresh cannot mask the original slot/faction defect. Source API checked against pinned ServerPlayer:957; expected baseline run 44961890378 remains pending.

- 2026-11-22 · Cloud baseline 44961890378 on c029ca5d confirms both intended regressions after their real visible/co-op positives: enemy commander stayed paired; stationary enemy body leaked through explored fog. All other 2,777 completed cases pass; incomplete verify is not acceptance. Submit prepared T13.2 policy/refresh repair and independent stationary co-op unit regression for full cloud verification.

- 2026-11-22 · Prepare T13.3 test-first while T13.2 full verify 44962371158 is running: actual vanilla Pos packets cross all six commander limits by five blocks, an unseated spectator must cross and a member must be clamped at the exact boundary within one tick without disconnect. No bounds production guard is installed yet. Prepare optional typed cloud compatibility inputs: verify profiles none/client/server are explicit and mutually exclusive; scenario client profile adds the existing pinned -Pcompat set to the actual client. Normal defaults and every verification/golden gate remain unchanged. Client and server flags cannot be combined because the existing dependency profile uses if/else-if. Pending compilation/counterexample and all profile acceptance.

- 2026-11-22 · T13.2 accepted: full cloud verify 44962371158 on 0d676f53 passes all 3,058 canonical XML cases, zero failures/errors/skips. Individually inspected all three actual pairing/co-op refresh cases and strict hook inventory. The two expected baseline failures are repaired without altering core vision or allowing vanilla-false pairing. Begin T13.3 actual packet boundary counterexample; no bounds guard is installed yet. Parent T13 and compatibility/S gates remain open.

- 2026-11-22 · T13.3 cloud baseline 44963282430 on 3af54805 confirms the accepted vanilla move bypass: the unseated spectator crosses the lower X boundary and the member remains four blocks beyond it. Exactly one failure among 2,781 completed cases; incomplete verify is not acceptance. Prepared fix registers the verified server-side PlayerTickEvent.Post and clamps current authenticated saved commanders to the existing REACH limits, returning foreign dimensions via the pinned teleportTo API. Add real Nether-to-match one-tick correction and finite/NaN/infinity/idempotence math tests; do not inject nonfinite coordinates into engine chunk-loading state. First-person/non-match modes retain their routes. All-six-axis, dimension, pure numeric, inventory and existing regression acceptance remains pending full cloud verify.

- 2026-11-22 · Cloud compatibility harness finding: ScenarioRunner already isolates Sodium frames in linux-llvmpipe-sodium, but the workflow's altered-copy control assumed linux-llvmpipe. Select the same existing platform from the typed client-profile input for that control; preserve normal defaults, thresholds and required altered-copy rejection whenever that profile has a baseline. Absence of profile goldens is not visual acceptance; inspect runtime candidate frames and report functional compatibility separately.

- 2026-11-22 · T13.3 first guard verify 44963906001 on a933f679 fails both actual bounds scenarios; pure finite tests compile/pass. Source audit establishes that MockViewer.placeNewPlayer does not insert its EmbeddedChannel into ServerConnectionListener's accepted socket list, so these fixtures must drive the real player.connection.tick once per GameTest tick to reach doTick/Post. Also fix a production timing issue found in the pinned listener: tick restores firstGood coordinates after doTick, while teleport does not update them. After a guard teleport call the public resetPosition so the actual listener cannot restore the rejected position. Keep full connection tick in both tests, not a direct policy/event call. Pending repeated full cloud acceptance; no skipped assertions or relaxed deadlines.

- 2026-11-22 · Client compat 44964015439 on 38e8f99f passes actual rts_basics under linux-llvmpipe-sodium: ten exact picks, chat/pause return, zero server attacks/uses, ok true. Both full-resolution frames personally inspected; no viewport holes. No Sodium-profile goldens exist for this scene, so this is functional compatibility, not a claimed visual comparison. M6 fog/town compat 44964018840 fails at unchanged client-settle step 17 before fog: no the client to settle within 1,200 ticks. Setup screenshot inspected; its second is byte-identical. Add only failed-gate diagnostics (renderer, completed buildings, minimap corner/hash/calm count) and a failure screenshot before choosing a fix. No condition, timeout or threshold is relaxed; pending diagnostic cloud run.

- 2026-11-22 · Full verify 44964683366 on 6f1b1372 passes all 3,062 canonical XML cases, zero failures/errors/skips; inspected both actual six-axis/dimension cases and the two finite-math cases. T13.3 remains open for the newly audited skip: pinned ServerPlayer.doTick:568 skips Player.tick/Post when touchingUnloadedChunk (Entity:3400). Add a test with a real unloaded neighbour, assert the full listener leaves that branch uncorrected, then require next-server-tick repair. No server-post backstop is installed in this counterexample commit; D-10 records the planned same-scope refinement.

- 2026-11-22 · Fog diagnostic 44964934365 confirms renderer ready and all six buildings complete, but minimap corner zero; inspected failure_settle image shows a partial minimap. Keep the original all-conditions/calm/1,200-tick gate. Prepare the fixture's full bounded map forceload (Town 16x16 chunks=256, Fog smaller), disable incidental vanilla mob spawning and centre the actual camera at world zero before freeze/settle in both worlds. This fixes fixture coverage rather than accepting a missing terrain sample; pending actual client retry. Record tick/transport/visibility pitfalls in the new focused knowledge-base entry instead of extending the already oversized network file.

- 2026-11-22 · Cloud 44965704920 on b4347d7f confirms exactly the intended unloaded-neighbour bypass after both actual engine fixture controls: one failure among 2,785 completed cases. Implement D-10 using the existing server Post as a backstop before replication/tracking/net flush; share the same correction and exact authentication with Player Post, scan only saved commanders, retain listener resetPosition. This closes the skipped-event path without changing the core tick or allowing client position authority. Pending full cloud verification and S.

- 2026-11-22 · Map preparation alone does not resolve the old M6 client-settle failure: compat run 44965710503 on b4347d7f still reports ready renderer/completed buildings but zero minimap corner; its three candidate images are byte-identical to the already inspected diagnostic set. Keep all readiness conditions unchanged. Add read-only failure evidence of server forced-chunk count/corner presence/view distance at freeze, current client view/physical position, HUD tick count, match origin, client corner-chunk presence and sampled surface block. This separates incomplete server generation, client delivery and texture refresh before another fix; pending diagnostic run.

- 2026-11-22 · Diagnostic 44966560228 on c25e2467 shows 256 server-forced chunks, server corner present, both view distances 12 and 1,454 HUD ticks, but physical camera at (144, 127.195), at the match edge, and a void-air sample. The prior client presence probe was invalid: pinned ClientLevel.hasChunk:343 always returns true; ChunkSource.hasChunk:30 checks an actual FULL cached chunk. Disable incidental edge pan only in this scripted visual fixture (as reconnect already does), use the correct cache probe and wait for the complete map's actual client chunks before freeze, retaining every original post-freeze readiness condition and timeout. Inspect the changed setup image; its pair is identical, failure image matches the previously inspected bytes. Record the engine API pitfall in cloud-gates. Pending actual compat rerun; no fog acceptance inferred.

- 2026-11-22 · T13.3 accepted: full cloud verify 44966352132 on 715bede7 passes all 3,063 canonical XML cases, zero failures/errors/skips; individually inspected the three actual boundary/dimension/unloaded cases and two numeric cases. Full S 44966357778 on the same production commit has its initial two jobs successful and twenty exact-commit seeds running/queued; no final S acceptance yet. Enter T13.4; server compatibility and actual client fog remain pending.

- 2026-11-22 · Compat 44967250464 still fails the original post-freeze settle at the same displaced physical position; the correct cache probe now confirms the corner is absent. The strengthened full-map delivery gate passes before that point, so loading alone is not enough. A far centreOn is asynchronous: require the actual rig focus and local player to have reached the scripted origin before spawning/freezing the visual scene, with a bounded 600-tick gate. Add camera focus/edge-pan state to timeout evidence for that gate too. No old settle condition is removed, nor is any timeout raised. Failure image is byte-identical to the inspected missing-map image; the changed setup pair needs inspection with this run's evidence.

- 2026-11-22 · Server compatibility verify 44967370715 on 0e864739 passes all 3,063 canonical XML cases, zero failures/errors/skips. Individually inspected every commander power/pairing/bounds/finite case under Lithium/ModernFix/FerriteCore. Current production mod tree equals 715bede7 (d33cff0c82742e4a00b35fb3b7499d9d8bda60f0), and core remains 19ebfdbc8627f7f7d19298f2d27d2836ef846845. Client-profile verification and actual client fog remain separate pending gates; full S is still running.

- 2026-11-22 · Actual client 44967938081 isolates the camera failure before any Town spawn/freeze: the new 600-tick origin gate fails with effective edgePan=true despite the first-tick override, focus exactly (144,144) and displaced body. Setup pair matches already inspected bytes; new empty-town failure image inspected. Maintain the fixture's required edge-pan-off setting on each scenario tick only when the effective value differs, so later configuration loading cannot silently invalidate it. Preserve the origin-arrival/full-map/original-settle gates and all timeouts. Pending actual retry; no client-fog acceptance yet.

- 2026-11-22 · Operator requested PAUSE and a fast handoff to another chat, explicitly not completion of the phase. Current source checkpoint bda6fae5 is pushed. Client-profile verify 44968393924 passes all 3,063 cases; actual Sodium movement 44968610434 and full fog/town 44968388209 pass, all unique new frames inspected, with native fog review. Full S 44966357778 finished successfully while preparing the pause: all 23 jobs, 249 nightly XML cases with zero failures/errors/skips, exact seeds 1-20, twenty matches/896,421 ticks and aggregate commit 715bede7149e09cad8c0dc8efb1aa6bb2d79649a. Normal/server/client gates share unchanged production/core trees. Records 44968388172 still fails only the pre-existing main M6 claim status (roadmap 245 cards passes); owner item 6 remains unchanged. T13.4/NET-09 closing records deliberately remain pending, parent T13 unchecked/count15of28, T14 not started. Resume from docs/handoffs/m7-2026-11-22.md; do not reconstruct the long debugging history or repeat unchanged passing tests. No new manual runs started after the pause request.

## 2026-12-01 — maintainer: main's records for #55 (M6) and the owner's word on M7

- M6's merge records were folded into main 16 days late. The owner merged [PR #55](https://github.com/o-e-lytvynskyi/strategos/pull/55) on GitHub on 2026-11-15 without them, and `claims.py check` was red on every later pull request, because the M6 branch file still said `ready for review`.
- STATE.md was brought up from its last update (2026-10-30): the M6 merge, the milestone table, the open claims, the decisions taken (the M6 branch's decisions, tagged with the branch) and the owner's items.
- The owner's word on 2026-12-01 («принимаю все что надо, если от тебя что-то надо - сделай рекомендуемые решения») accepts M7's scope, its assignment to `lev1pes` (never merged as a claim on main) and the approvals cited in the M7 branch file.
- M7 hand-in [PR #34](https://github.com/o-e-lytvynskyi/strategos/pull/34) was reviewed on 2026-11-26 (six majors, back to the developer) and re-reviewed on 2026-12-01: all fixed, merge recommended.
- The M6 branch file's log (five entries, 2026-11-14 to 2026-11-15) is copied below, newest first; the file stays in `docs/branches/`.

## 2026-11-15 — M6: T23, T24, T27, T28 (dev/o-e-lytvynskyi/m6-t2-t17)

- **T23 · QA-12** — the AI under fog, the net-progress backstop, openings and levels tuned (rows 60–70); QA-12.1 amended twice on the owner's word (≥ 75 % by conquest, median 20–38). Final `:core:openingBalance`: 1,000 matches in 19.3 min; openings 80, 81, 89 of 200 against each other; Hard 142 against Normal, Normal 169 against Easy; starts 60–92; medians 26:24–38:23; every criterion holds.
- **T24 · PERF-09** — `MvpScene`, `perftests.mvp_soak` and `mvp_stress`; the AI's placement world cached per tick (row 71); `perf/mvp-m4pro.json`.
- **T27 · the consent batch** — `m6_goldens` (23 frames) and new sets for m3, m4, m5, rts_goldens and art_look proposed, each three runs in agreement; seven fixes the windows found (row 72); PERF-14 archived in `perf/client/m4pro.json`.
- **T28 · the close** — `constructiontests` for every MVP blueprint (arsenal, storehouse, farmstead, field built and staged; deposits as their blueprints); `runClientSmokeJar`; the per-unit check without the AI.
- **Gates** (M4 Pro, 2026-11-15): `verify verifySlow` green, 4 min 47 s (258 GameTests); `runServerSmokeJar` green; `verifySoak` green, 3 h 13 min; `:core:openingBalance` green; `runGameTestPerf` green, 2 h 11 min (A per unit without the AI 6.66 µs against 7.83); `runClientSmokeJar` green, 13 s; `jmhCompare` red on `step600` only (item 3).

## 2026-11-14/15 — M6: T18–T22, T25, T28.1 (dev/o-e-lytvynskyi/m6-t2-t17)

- **T18 · TECH-03** — five Village techs and two Town techs (iron weapons, chainmail) with sheet and provenance rows; the tiers as faction values on `match_state`'s `looks` (cap 1,024 → 1,056), redressing bodies (`UnitLook`). Rows 50–51.
- **T19 · CMB-09** — `unit_large`, the ram (own cube model; crush through the BURN states; restricted targets refused and never picked), the arsenal; the worker's build list `Builder/buildings` (Town adds the tower and the arsenal; the B key and the card follow it). Two rams 49 s on a centre, torch-bearers ~348 s on stone. Row 53. CMB-09 done.
- **T20 · BLD-17** — the defence tower (100 wood 150 stone; 10 pierce every 40 ticks to 28 blocks; vision 24). Row 52. BLD-17 done.
- **T21 · AI-04** — openings, waves at a marked camp (`camp.minDistance`, 40 by default, 0 for M3–M5's scripts so their tests keep their timings), the raid bar, DefenceManager, RebuildManager. Found on the way: the battle bot re-ordered a wave on its target every think, resetting the stuck count, so units in a burners' lane never gave up (a 641-tick stall; `FieldWaveTest`, kb rts-sim); and its own GameTest lane collided with `SkirmishTests`' (the "b is not seated yet" flake). Rows 54–56.
- **T22 · AI-05** — `ai/skirmish.json`, three levels resolved into `SetAi`'s script, `ai_handicap` (penalties only), research and phase steps; Normal's Town 10.7–11.9 min over 10 seeds; the skirmish seats `ai:skirmish` at the setup's level. Rows 57–59.
- **T25** — the m6 demo chapters (research, town, fog, raid, siege, tower, notices); the demo stage runs revealed by default, only the fog chapter fogged; `docs/testing/playtest.md` the MVP protocol. Chapters not yet run (the window batch).
- **T28.1** — `checkNaming` (verifyFast), `CommandCardIconsTest`, `runServerSmokeJar` (verify, ~10 s), `docs/provenance.md`, spec §8.1's regression map.
- **Gates** after T21's merge: `verify` 249 GameTests and `verifySlow` 23, 4 min 51 s; each later task's `verify` green.
- **Delegation:** implementer trials pass for T1 (×3), T18–T22, T25, T28.1; one T18 worker looped on its report and was stopped; workers' own diffs were read and two more fixes asked (the B key's list, the demo's fog default).

## 2026-11-14 — M6: T1 and the vision fix (dev/o-e-lytvynskyi/m6-t2-t17)

- **M6 T1 · health check from M5's close** — the classes over 800 lines split by moves only: `RtsHud` 1,100 → 756 (`HudNews`, `HudBuildingCard`, `HudOverlays`, `HudTooltips`), `TemplateCompiler` 1,013 → 597 (`TechChecks`, `Fields`), `MatchState` 897 → 732 (`MobilityCache`, `TemplateSwap`, `BuildingRestore`, `UnitLifecycle`, `NodeIndexCache`, `DamageRankCache`, `PopulationCost`); same API, pinned set SHA and hashes (1,795 core tests rerun). The largest class is now `BuildingStore` (798). M5's other follow-ups: cavalry and buildings and the bots' trees stay with the owner and T23's tuning; the thin perf margins are measured at the close (`verifyPerf`). `verify` 1 min 31 s, `verifySlow` 22 GameTests in 3 min 27 s.
- **Vision** — `jmhCompare` red on `MovementBench.step600` (+51 % against the M4 Pro baseline; 34.4 µs against main's 24.7 here), bisected to the T2–T6 merge and profiled: the fog's stamping (24.7 µs with `VisionSystem` stubbed). On the way: no per-tick pass over the explored grid (a stamp marks its cells), building stamps revisited only when buildings or a faction's modifiers change, and buildings see by their faction's `Vision/range` (`BuildingVisionTest`: fails without it). For the owner 3.

## 2026-11-14 — M6: T13–T17: tests, fixes, gates (dev/o-e-lytvynskyi/m6-t2-t17)

- **M6 T13 · MATCH-02** — `SkirmishSetupTest` (8: defaults, every combination on the wire, the cap's bounds, the map id, resource presets, stable codes, malformed input), `SkirmishOptionsTest` (3: the command's options), GameTests `skirmishtests.setup_makes_the_match_with_the_chosen_settings`, `a_second_skirmish_is_a_match_of_its_own` (both `map_` batches, slow) and `the_payload_needs_the_host_or_an_operator`; the arena smoke's run 2 checks two skirmishes take slots 3 and 4. Fixes: a malformed `SkirmishSetup` is a `WireException`, not an `IllegalArgumentException`; a player with a skirmish still importing cannot start another. Spec rows 46–47.
- **M6 T14 · UI-21** — `NotificationFeedTest` (8), `AlertSoundPlanTest` (2), `PhaseNewsTest` (2), `NoticeKindCodecTest`, TRAINED/BUILT/RESEARCHED cases in `ProductionTest`, `ConstructionTest`, `ResearchTest`, `PhaseTest`. The sound mapping and its limit move into core `AlertSoundPlan` (`AlertSounds` is its adapter; ids checked in the sources). Fixes: J keeps the newest alert after it fades; the feed and the HUD's news counts reset when the model forgets a match (`clears()`), else a second match's first alerts, waves and phases went unheard (row 49).
- **M6 T15 · UI-13** — `PhasePanelTest.theChecklistMirrorsTheServer` (eight states of a real match, through the wire into `ClientFactionView`), `anEnemyBuildingOrAFoundationIsNeverCounted`, `CommandCardResearchTest` (6), two `WireCodecSizeTest` cases for `faction_state`'s new fields, GameTest `persistencetests.research_progress_survives_save_and_load`. No production fix needed; `CommandCardTest`'s unused local removed (ErrorProne).
- **M6 T16 · UI-20** — `MinimapOrderTest` (3), `MinimapTilesTest` (5), GameTest `nettests.a_minimap_order_applies`, `MinimapBench` (0.76 µs a tile, M4 Pro, under load). `MinimapOrders`, `MinimapPings` and `DirtyTiles` are pure core; `RtsMinimap` and `RtsHud` adapt them. Fix: a building that appears or goes away marks its tiles too (row 48).
- **M6 T17 · UI-14** — `HintBookTest` (8), `ControlsOverlayTest` (3); the overlay's rows come from core `ControlsOverlay`.
- **Gates** (M4 Pro, 2026-11-14): `verify` green after each task (1 min 24–34 s); `verifySlow` green, 3 min 24 s; `verifySoak` green (200 seeded replays, up to date on the same inputs); `:core:jmh` ran, `jmhCompare` **invalid environment** for all 30 benchmarks (foreign load 8.8–16.3 % against the 7.5 % limit: chat, editor and window server of the person at the machine) — not a failure (ADR-0026), not yet a pass: to rerun on a quiet machine.

## 2026-11-14 — M6: claim (dev/o-e-lytvynskyi/m6-t2-t17)

- **Claim** — M6 T2–T17 taken over from dyadik on the owner's word; the release is #54 (merged by the owner). Merged dyadik's head 7f08f40 and `origin/main` a24572d; the code equals 7f08f40, on which `verifySlow` (20 required GameTests, 3 min 19 s) and `verifySoak` passed locally. Draft pull request #55.

## 2026-10-30 — maintainer: main's records for #32, #36, #39, #41, #43, #45

- On the owner's word («наводить красоту по всем фронтам»), STATE.md caught up with the merges whose branch files
  were updated but whose main records were not: the M7 spec (#32, `lev1pes`), claims-check (#36), claims in branch
  files (#39), perf validity A and B (#41, #45, issue #22, ADR-0026 Accepted), the dependency graph (#43). Each
  branch file's full log stays in docs/branches/; it is not copied here.
- Perf validity (#41, #45): a run is `invalid environment` when the mean foreign CPU load over at least the window's
  last 60 s exceeds `min(10 %, 0.9 / N)` (7.5 % on 12 CPUs), replacing QA-07's 25 %; preflight, unavailable
  counters and sleep invalidate too; JMH carries the same telemetry and `jmhCompare` an invalid-environment verdict.
  Calibration round 5: one busy CPU 9.10–11.03 % (all invalid), quiet ≤ 5.91 %, a simulated desktop 4.25–6.44 %.
  The `ProtectedBlockIndexTest` timing moved from L1 to the L6 perf batch.
- Dependency graph (#43): `main`'s graph is submitted on each push, so dependency review judges only a pull
  request's own changes; green on later pull requests (e.g. #45).
- STATE: the M6 row (spec merged 2026-10-25, T2–T17 held by `dyadik`), M7 and M8 rows, "Open for claims",
  "Decisions taken", "CI and budgets", "History", "Known follow-ups"; "For the owner" 20–21 annotated with ADR-0026,
  items 23–26 lifted from the branch files; "Since the owner's last visit" reset (the owner was here today, the #30
  line moved to History).
- `tools/claims.py check` and `tools/roadmap.py check` pass.

## 2026-10-30 — main-save-reload: maintainer fixes and merge (dev/lev1pes/main-save-reload)

- On the owner's word, the maintainer merged `origin/main` e6ef880 into the branch and applied the re-review's minors (bundled set restored in `finally` in two GameTests, an import, ADR-0027's ended-match consequence, branch-file records).
- Gates on d64ebb7: `verify` (core 1,930, mod 127, GameTests 233 + 1 batch), `verifySlow` (19), soak 200/200, JMH 25 benchmarks worst 1.108; all green.
- The owner accepted that legacy M4 saves with built-ins at indices 5..15 refuse to load; no further migrations.

## 2026-10-29 — main-save-reload: Rebase onto current main (dev/lev1pes/main-save-reload)

- Owner requested rebasing this branch and then M8; only the two developer branches are updated. Main is unchanged.
- Rebased onto 134271f; kept all M5 snapshot fields and save/reload bindings, both ADR decisions, and the assignment note. Renumbered the branch save-identity ADR to 0027 because main now owns 0026. Backup refs retain both original tips.
- Fresh synchronization checks: verifyFast passes in 2m39s with 1,639 core tests; targeted MatchSnapshot L2 tests pass in 20s (7 tests). Both report sets have zero failures/errors/skips. Claims: 13/0; roadmap: 245/0; all 21 claims-tool tests pass. An initial formatter failure from CRLF after resolving the snapshot conflict was corrected to LF before the passing run. Runtime/test/build trees equal the independently calculated main-plus-old-branch merge result. No full slow/L6 gate was rerun or reclassified.

## 2026-10-29 — main-save-reload: PR #30 review corrections (dev/lev1pes/main-save-reload)

- Integrated main 45c97ee in 8d4bdc3. Baseline verifyFast passed (up-to-date tasks).
- New regressions first failed for legacy remapping and schema-3 saves without bindings.
  Historical inspection also found early M3 house index 5 later became the field (47d7cbf,
  1a2f675 versus the later built-in table). Migration now supplies only the common reserved
  prefix 0..4; all later building/queue references fail explicitly. Re-saving migrated data
  keeps those conservative bindings instead of re-enabling implicit legacy resolution.
- Schema-3 decoding refuses live buildings without bindings. Runtime restore always resolves
  bindings; it never infers a legacy table from an empty list or a content hash.
- Server reload excludes terminal matches from both validation and queued swaps, preserving
  their frozen queryable set. The adapter rechecks a published swap before advancing the
  simulation; an invalidated swap throws through the existing match fault barrier.
- Added core coverage for template-backed nodes, kind changes, M4/M5 custom-index collisions
  and early M3 house/field ambiguity. Added L3 ENDED/FAULTED reload and publication-boundary
  fault regressions. The terminal-outcome save test now uses Outcome.save(); fixed fixture nits.
- ADR-0027 owns the persistence/legacy policy and reload boundary; ADR-0012 and ADR-0018 point
  to it. Architecture and the save/reload KB describe the compatibility limitation explicitly.
- First edit-batch verifyFast passed in 3m10s; refined historical-prefix batch in 1m54s.
  `verify` passed, including all 233 normal L3 tests (74.940s), 73 journal replays,
  200 soak seeds, 111 L2 tests, 12 mod architecture tests and 4 smoke tests. All 1,625
  normal and 16 slow core tests pass; complete reports total 2,274 tests with no failures,
  errors or skips. The combined `verify verifySlow verifySoak` invocation stopped after
  21m34s: runGameTestSlow hit its unchanged 10-minute task timeout, with 18/19 scenarios
  complete and map_fifty still running. No assertion failure or final slow XML exists;
  this is a failed/incomplete slow gate, not a passing functional aggregate.
- The unchanged control at 8d4bdc3 also hits the same 10-minute runGameTestSlow timeout
  (whole build 10m13s). Its worktree stays clean; all 55 navigation classes and MatchCore
  are byte-identical to the candidate. This establishes that the timeout also occurs without
  the review fixes; it does not turn either failed gate green or prove a particular CPU cause.
  The isolated map_fifty diagnostic passes: 1/1 required test, 19.142s reported L3 time,
  whole invocation 38s; verifySoak is confirmed (the same 200-seed result). That filtered
  diagnostic does not replace the failed full slow gate. No timeout, threshold, fixture
  or baseline changes.
- Paired local JMH completed: 27/27 configurations match, all 131 benchmark classes are
  byte-identical, seven breaches above 1.15 (maximum 1.382045), no allocation breaches.
  Candidate weighted foreign CPU is 28.000%, versus control 17.144%; neither a clean L6
  result nor a production regression is established. Full evidence and raw hashes are in
  [performance evidence](../testing/main-save-reload-perf.md). No further unchanged retry.
- During verification main advanced to cc43715: records for #36 were repaired in #37;
  #39/#40 move claims into branch-file headers. No runtime/build sources changed. Integrate
  those maintainer-owned changes rather than editing another developer's records.
- Main cc43715 is now merged via f91f212; verifyFast passes in 3s (no source rebuild).
  Run the new claims checker with Python UTF-8 mode on Windows: the default cp1251
  decoder misreads the UTF-8 header delimiters. Move the auxiliary performance report
  to docs/testing/main-save-reload-perf.md, since docs/branches now contains claims only.
  Every link in this branch record is updated; report content and raw evidence are retained.
- Post-merge records checks pass: 12 claims, 245 roadmap cards, zero problems; all 21
  claims-tool unit tests pass. Runtime/build trees match 4eef24d, so the completed functional
  evidence and recorded red slow/JMH gates apply unchanged to this synchronization.

## 2026-10-28 — main-save-reload: hand-in report (dev/lev1pes/main-save-reload)

- **Built:** #23 keeps ENDED across restore and rejects resume/commands; #24 shares complete in-use template validation before server publication/core swap; #25 resolves saved building/production references by stable IDs across session index changes.
- **Gates:** verifyFast 2m 18s; verify/slow/soak 19m 16s, 1,936 tests with no failures/errors/skips. Independent cloud paired JMH [40595834693](https://github.com/o-e-lytvynskyi/strategos/actions/runs/40595834693): all 21 configurations and unchanged 15%/allocation gates pass, maximum ratio 1.095538; each measurement 6m 16s. Standard cloud [40594606609](https://github.com/o-e-lytvynskyi/strategos/actions/runs/40594606609): all 18 required GameTests pass in 37.67m, whole build 45m 59s. All raw reports and verdicts inspected. This is Linux CI evidence, not native Mac-budget validation. L4 is not required for these persistence/reload fixes.
- **Deviations:** schema 3 protects against silent downgrade; legacy fixed built-ins remain supported, ambiguous custom indices explicitly fail. Released fixtures unchanged; new JSON/NBT fixtures pin buildings, queued products, progress and bindings.
- **Decisions taken:** share the reload seam and conservatively remap before reading templates. Reverting implementation removes the repairs/schema-3 support. Use trusted pristine bb800d0 as the same-runner comparison input, without promoting a baseline; retain every earlier failure. Remove the one-off paired workflow from the final diff after successful validation; its exact version remains at 8e98d8b.
- **For the owner:** independent maintainer review/human merge and the serial Windows verify-duration decision below. No gate or limit is weakened.
- **Links:** [hand-in PR #30](https://github.com/o-e-lytvynskyi/strategos/pull/30), this branch record and [performance evidence](../testing/main-save-reload-perf.md). Main was freshly fetched and remains bb800d0, already merged here; core/mod/build-logic trees are identical to the verified candidate.

## 2026-10-28 — main-save-reload: cloud verification requested (dev/lev1pes/main-save-reload)

- The owner requested cloud tests and continuation of the assigned work. Standard perf run 40594606609 targets f9f9846 and is still running. It checks JMH speed ratios and server budgets, but deliberately does not run jmhCompare.
- Add an opt-in paired-JMH mode to the existing workflow_dispatch route, without opening an unfinished hand-in PR. The control is the trusted pre-repair main bb800d0; both versions run on one Ubuntu runner with the same JDK, heap, forks and iterations. All 21 benchmark keys and configurations must match before the existing comparison runs.
- Workflow validation: YAML parse, all pinned action hashes, read-only token permissions, Bash syntax of every run block, embedded Python syntax and roadmap checks pass. Production/test sources and benchmark settings are unchanged, so the completed 1,936-test functional evidence is retained. No new local Gradle run is started.
- No new approved baseline, raised limit or skipped gate. Cloud outcome and artifacts must be inspected before declaring this claim ready.
- First paired workflow run 40595484377 stopped before measurement because the preparation step used jmhJar, which this plugin-free harness does not define. Inspect the actual source-set convention and replace that preparation with jmhClasses; no benchmark result was produced or discarded. Preserve the failed run and logs. This is a workflow repair, not another unchanged performance retry.
- Corrected paired run [40595834693](https://github.com/o-e-lytvynskyi/strategos/actions/runs/40595834693) passed. Pin pristine bb800d0 and candidate 8e98d8b on the same Ubuntu four-vCPU EPYC 9V74 runner, Temurin 21.0.12.1+1. Both full JMH measurements took 6m 16s; all 21 configurations match, the unchanged jmhCompare gate and allocation checks pass. Maximum ratio 1.095538; SnapshotCodec 1.006691. All raw scores, hashes, CPU context and prior failures are in [performance evidence](../testing/main-save-reload-perf.md). Standard perf remains pending.

## 2026-10-27 — main-save-reload: implementation and regressions (dev/lev1pes/main-save-reload)

- #23: permanent isolated L3 regression failed with `ended match restored as PAUSED`. Restore now preserves an ENDED record or a terminal saved outcome. Regressions also cover an older PAUSED record and rejection of resume/commands.
- #24: permanent L1 regression failed when a live building lost its template. One shared guard now checks units, buildings, every queued product and template-backed resource nodes before either server publication or core INGEST. L3 checks that a refused building reload preserves both set and id table.
- #25: permanent L1 regression failed by restoring a custom house as a newly inserted custom id. Snapshots now carry optional index-to-stable-id bindings; restore validates/remaps buildings and production queues before footprint/stat/production reads. Tests cover JSON and NBT, queue batches/progress, missing templates and legacy policy.
- Initial baseline verification was invalidated by overlapping Gradle invocations; its results are not evidence. Subsequent early edit checks exposed the core API boundary and forbidden hash collections, both corrected. Source edits during compilation also invalidated one compiler run; final gates run serially with separate logs and no source edits.
- Serial verifyFast passed in 2m 21s with no new compiler warnings. The first full run stopped at the solo-batch guard: the new building reload test shared a batch with an existing solo case. Give it its own batch; no guard is weakened.
- Diff review also exposed a downgrade hazard in the initial additive-schema proposal: old builds would ignore bindings. Write schema 3 and test the conservative 2-to-3 migration and rejection by schema-2 readers.
- Schema-3 JSON/NBT fixtures were generated once and pass their recorded hash checks (two civic centres, two queued workers, 16 bindings). Versions 1 and 2 fixtures remain unchanged. The current schema-3 `verifyFast` passes in 2m 18s.
- The full main verification stage passed in about 9m 10s with one Gradle worker (215 normal L3 tests); slow/soak are still running. Record the final aggregate and exact total before hand-in.
- Reuse the accepted full same-host JMH result from 2026-10-27 01:40 local as control: 21 benchmarks, SHA-256 `4658f73d256e5f99d47627a13070f3df5fabda4edd53692396ee387496210614`, identical to `build/fix-main-final-jmh.json` and the original checkout's full result. Between f25e2c9 and bb800d0 only docs changed; runtime, benchmark and build sources are identical. Freeze a copy under `build/save-reload-control-jmh.json`; run the changed candidate against it. This is diagnostic same-host evidence, not an approved replacement for the Mac baseline.
- Final functional aggregate: `verify verifySlow verifySoak` passed in 19m 16s; 1,936 tests, zero failures/errors/skips (L1 1,319; slow L1 3; soak 200; journal replays 73; L2 97; mod ArchUnit 12; normal L3 215; slow L3 13; smoke 4). Normal L3 passed in about 79s; slow L3 in 487.235s.
- First full candidate JMH against the historical accepted control: RED, 6m 51s. All 21 benchmarks and matching JVM/arguments are present; six scores exceed 1.15, maximum 1.238304 (`SnapshotCodecBench.encode500`). Unchanged NodeDiscovery/Idle/Crossing kernels also slow by 15–23%. Preserve the raw candidate as `build/save-reload-first-jmh.json` and its complete comparison summary; do not treat this as a passing or invalid run.
- Next diagnostic: one fresh full JMH measurement of unmodified bb800d0 in isolated detached worktree `build/save-reload-control`, under current conditions, to separate source changes from drift in the historical control. Do not rerun the candidate until green, pause applications, weaken thresholds or replace approved baselines.
- Fresh pristine control: 21 benchmarks, 6m 41s. The unchanged candidate still fails comparison: TemplateCompile, TerrainEdit and four Crossing cases, maximum candidate/control 1.330130. SnapshotCodec is instead below this fresh control. Every JMH class is byte-identical, all 54 navigation classes are byte-identical, and shared fixture classes differ only in the unused schema-3 fixture helper. JVM, arguments, benchmark configuration and parameter sets match. This is not a passing gate and no specific foreign-CPU cause is established.
- One bounded confirmatory candidate run is planned with same-window Windows system/Java CPU telemetry, using the same 1.15 gate and fresh control. Retain every earlier failure. No further candidate retry in this session if it remains red; document and hand off unresolved measurement validity instead of weakening checks. The diagnostic monitor is local under ignored build output and changes no production or CI gate.
- Confirmatory candidate: RED, two Crossing breaches, maximum 1.253488, 6m 33s. CPU telemetry: 395 windows, zero errors, foreign busy mean 11.035%, peak 68.010%, 64 windows above 25%. This does not establish a particular cause or a production regression. All raw results are retained.
- Stop under strategos-dev section 8 after three failed verification comparisons. No more perf retries in this session; no threshold or approved baseline changes; no applications paused/closed. The code is saved as WIP and no hand-in PR is opened.
- Full score table, controls, binary/workload checks, CPU context and raw hashes: [local JMH evidence](../testing/main-save-reload-perf.md).

## 2026-10-27 — main-save-reload: audit and assignment request (dev/lev1pes/main-save-reload)

- Baseline: isolated, unmodified main `verifyFast` passed in 1m 57s (34 actionable tasks).
- **#23 (P2):** one isolated L3 GameTest ended a persistent match, verified its record was ENDED, saved/unloaded/restored it, and failed with `ended match restored as PAUSED`. Source tracing confirms that resume and command submission are then allowed; VictoryCheck already has an ended outcome and emits no new end event.
- **#24 (P1):** isolated L1 ContentSwap probe spawned a finished house and supplied a valid set omitting its template. The unsafe swap was accepted; building queries then threw ArrayIndexOutOfBoundsException through StatService.block -> BuildingLife.maxHp -> QueriesImpl.buildings. Both server and core reload guards check live units only. Real data-pack /reload was traced in source, not executed with a modified pack.
- **#25 (P1):** isolated L1 probe retained built-in indices and restored a saved custom audit:z_house against a new-session table with audit:a_house inserted before it. The restored identity was audit:a_house, without rejection. This models fresh custom-ID assignment using two valid compiled sets, not two live server processes. Production queues share numeric persistence and require follow-up inspection; their corruption was not independently reproduced.
- All issues are assigned to lev1pes. Diagnostic sources and logs remain local under the original checkout's ignored build/audit-tools; temporary edits were restored byte-for-byte. This claim includes no implementation or test changes.
- **Planned scope:** #25 stable building/production template identity with explicit legacy-save handling; #24 atomic validation of all in-use template references; #23 preserve terminal lifecycle and reject resume/commands after load. Do not silently reinterpret legacy indices, weaken gates, or change performance thresholds/baselines.
- **Validation plan:** failing core and persistence/reload GameTests before fixes; verifyFast per edit batch; verify before task commits. Run the additional slow/soak/JMH gates if a fix touches their required change types. Keep malformed/missing-template saves explicit and preserve existing fixtures or migrate with a documented policy.

## 2026-10-29 — M5 T18: the close, hand-in (dev/o-e-lytvynskyi/m5)

- `first_loop_soak` margin: a comparison of HEAD and b53c960 (alternating runs) found no growth — the core step is equal headless (833 vs 850 µs mean), and unchanged code spreads 11,123–12,368 ns per unit across runs (phase p50s by 40 %); HEAD 12,744 and 12,910. The one red run (13,399, 4 ns over) is this machine's spread: For the owner 13.
- `navtests.own_writes_never_dirty` failed once ("No sequences finished"): it waited for the whole level's writer queue, which the batch's other matches keep busy; it waits for its own match's writes now (kb entry extended).
- Results written into the spec (§11 "M5 close"); T18 ticked; Status ready for review; the hand-in pull request carries the milestone report.

## 2026-10-28 — M5 T18: standing units cheaper (dev/o-e-lytvynskyi/m5)

- `idle_300` read 0.304 in the next full `verifyPerf` (the only red of 20). In the game a paced tick makes short bursts about twelve times slower than a warm loop, so the standing side pays dearly for every instruction; MOVEMENT is 87 % of it and the idle avoidance neighbour query about 45 %. `Avoidance` now reads its neighbours unordered (the top ten picked by distance², then index — the same set) and decides the crowd from a 1.5-block query first (separation ignores anything farther), falling back to the old full query whenever a pose was set since the grid's rebuild (`MotionStore.writes`). State hashes identical (pinned in `AvoidanceTest.aStandingCrowdKeepsItsHistory`); `SpatialOrderTest` +2. `idle_300` 0.261, 0.259, 0.243 (foreign CPU 0.10); paced MOVEMENT of the standing scene −37 %; `IdleBench.step300` 23.4 µs.
- The grid's new rebuild bookkeeping moved `SpatialBench.rebuild1000` to 7.7–7.9 µs in all five forks (a different compiled shape of the kernel, not noise); the kernel now sits in its own method with the bookkeeping outside it: all forks 4.8 again.
- Gates: `verify verifySlow verifySoak` 5m 33s green; `jmhCompare` green.

## 2026-10-28 — M5 T18: the bots and the idle horseman (dev/o-e-lytvynskyi/m5)

- Battle bot against itself now ends (For the owner 11): a reserve of `spears` (6) oldest spearmen held out of field waves and sent at the enemy centre once the wave stands within arrow range of it with no enemy soldier near (`CLEAR`, a new AI memory slot, 16 → 17 values; older saves restore the first 16), a spearman floor `line` (400 ‰), and archers marching to the front when nothing is in reach (both bots' waves used to stall at the hold line forever). `BattleAtTheFordTest` plays bot against bot: seed 1 ends at 17,011, seed 2 at 60,224 (cap 72,000; a chaotic match length); the scripted general is gone. `BattleBotTest` +2. `aitests.battle_seed_replays_to_its_hash` sets `spears` 0 in its test script (its six spearmen would all be reserve; the assertion is unchanged).
- Economy bot's wood (For the owner 8): the static gatherer ratio food 7 : wood 11 (was 5 : 5) in both scripts; EconomyBotTest's ten seeds still all win (mean winner tick 19,188 → 19,933 with the earlier variant: seven faster, three slower). The proving ground's trees run out on a bot's half by about minute 13; a need-based allocation moved too little inside the test's 10 % share check.
- The idle horseman (For the owner 7): melee ring places were 0.8 blocks apart for every body, so 1.4-wide horsemen blocked each other and late arrivals got far-side places; places are now spaced by the attacker's width and a unit takes a free place within its reach first. Longest horseman stand-still over 200 duels 84 → 46 ticks (`HorsemanStallTest`, threshold 50). A first variant jammed a horseman in the ford battle (BattleSceneTest's stuck invariant), replaced. DuelTest: spearmen over horsemen 200, horsemen over archers 196, archers over spearmen 200.
- Gates: `verify verifySlow verifySoak` 5m 22s green; `jmhCompare` green.

## 2026-10-28 — M5 T18: the idle measurement and stance replication (dev/o-e-lytvynskyi/m5)

- `perftests.idle_300_costs_a_third` interleaved (For the owner 12, choice (b)): two matches stepped together in two order-swapped rounds; 0.297 and 0.294 (limit 0.30) under foreign CPU 0.11–0.18 — passing with a thin margin; a standing crowd seems to cost relatively more under contention (a hypothesis). Refinement in docs/design/roadmap-changes.md.
- Stance replication (For the owner 6): `unit_detail` carries each own unit's explicitly set stance as an append-only trailer (old frames byte-identical); the card's active stance comes from received data (else the template's), the controller's "last sent" memory removed. `StanceReplicationTest` (2), `CommandCardTest`. Gates: `verify verifySlow verifySoak` 5m 23s, `jmhCompare` green.

## 2026-10-28 — M5 T18: the perf regression fixed (dev/o-e-lytvynskyi/m5)

- The owner asked to follow every recommendation and fix the regression here. Cause (headless first-loop harness with phase timers and JFR, against 152ca9d): T2a–T2b's `LargeNavigation.publish` rebuilt the large-class grid (up to nine pages with halo, border signatures, slice decode) on every page publication and every footprint or edit rebuild, even with no large unit alive — WORLD mean 29 → 80–89 µs, p99 0.73 → 2.3 ms. The grid is now built lazily: skipped while no large unit lives and no footprint/edit change awaits its rebuild, rebuilt on first read from the pages skipped, with the overlay/edits snapshot of the last publication so a same-tick placement and horseman see what the eager grid saw; a refresh reports no changed pages. `perftests.first_loop_soak` per-unit A p95 11,430 ns (gate 13,395; 0.98 of M1's base). `LargePublicationTest` (6, two of which failed before the review fixes), `LargeMovementTest` adjusted to a live large unit. Review (reviewer): two divergences from the eager grid (a capture inside the rebuild window dropping the snapshot; refresh reporting every page changed) and the snapshot's garbage — all fixed with tests.
- JMH forks: per class now (`@Fork(2)` on every benchmark class, `@Fork(5)` on `SpatialBench.rebuild1000`; the jmh task no longer passes `-f`), the owner's choice (b) of For the owner 5. First run: rebuild1000's forks 4.83, 7.75, 4.87, 4.83, 4.84 — one slow fork, mean 5.43, the gate holds.
- Gates: `verify verifySlow verifySoak` green, `jmhCompare` green.

## 2026-10-28 — M5 T18: `verifyPerf` red (dev/o-e-lytvynskyi/m5)

- The milestone's first `verifyPerf` in this session (99 min, foreign CPU 0.11, valid) fails three tests: `perftests.first_loop_soak` per-unit A p95 16,349 ns (gate 13,395 = M1's 11,648 + 15 %), `perftests.idle_300_costs_a_third` 0.3325 (0.30), `perftests.mounted_cost` 1.286 (1.20; T6 measured 1.162–1.179). `verify verifySlow verifySoak` (294 s) and `jmhCompare` are green. A performance budget is a stop condition: no further work until the cause is found and fixed. Bisecting across the branch's commits (one perf run each).
- **Cause narrowed:** `first_loop_soak` per-unit A p95 — main a10a8fd and M5 T1 152ca9d pass (11,644 computed); M5 T2a–T2b 40491df fails at 14,449 (+24 %); M5 T3a 08da21c 16,313; every later commit 14,273–15,960 (this session's tasks add nothing measurable beyond run-to-run noise). The fix is the next task: profile the first-loop scene's MOVEMENT/UNIT_AI and the per-tick shot/combat step against 152ca9d.
- Bisection (one `runGameTestPerf` per commit, foreign CPU 0.11–0.13 unless noted): `first_loop_soak` per-unit A p95 fails at every M5 commit from 16a7e8b to b1eba24 (14,273–15,960 ns) and at ed7e0cd before the fix-main merge (14,883), but passes on main a10a8fd — the regression predates this session's tasks and lies in T1–T3a (being narrowed). `idle_300_costs_a_third` fails on main too (0.3077) and passes only on a quiet machine (ed7e0cd at foreign CPU 0.004: 0.155): a background-load sensitivity of the test on this Mac, not an M5 regression (For the owner 12). `mounted_cost` is noisy run to run (1.03–1.29; HEAD 1.107 passes).

## 2026-10-28 — M5 T18 (in progress): the demo chapters (dev/o-e-lytvynskyi/m5)

- Seven demo chapters, group `m5`: archers, high-ground, stances, horsemen, focus-spread, garrison, attack-lines (`./gradlew :mod:runScenario -Pscenario=demo -Pdemo=m5 -Pscenario.timeoutSeconds=1200`); all seven pass in a window. The first run failed two: the garrison chapter ordered horsemen to attack a building (they carry no torch; now they attack-move into the town), and the high-ground chapter exposed a core defect — a stand-ground or defensive ranged unit noticed targets by its flat reach, so archers on a rise never took the targets their height lets them hit. Notice now widens by the largest height bonus and each candidate is held to its own effective reach (`Stances.reachTo`); `StanceTest.aStandGroundArcherOnHighGroundTakesATargetBeyondItsFlatReachAndNeverMoves`. Gates: `verify verifySlow verifySoak` green, `jmhCompare` green.
- Health check: two classes just over 800 lines (`RtsHud` 801, `MatchState` 806); no ArchUnit change; no TODO added; one AFTER-M8 marker (NetGateway, shot FX audience); `verify` 1m 12s warm.

## 2026-10-28 — M5 T14 done, T17 (dev/o-e-lytvynskyi/m5)

- **T14** — the JMH confirmation passed on a quieter machine (load about 3): `jmhCompare` green with T14's and T15's code; T14 ticked.
- **T17 · The consent batch** — client windows on this Mac, one at a time, each closing itself: `m5_goldens` (new, nine frames: riders at three heights, a volley's launch and impact, attack lines, the bell's walk and the empty town, the battle at the ford) five times on macos and twice with Sodium; `art_look` with the M5 roster (two new frames each platform); PERF-14's new battle scene `rts_frame_battle` (202 units on screen at render distance 16): vanilla frame p50 5.03 / p99 10.56 ms, units 3.55, ours 0.06, client tick p50 0.96 (budget 1); Sodium 4.04 / 8.90, 3.18, 0.05, 0.82 — every budget holds, archived in perf/client/m4pro.json (not yet approved as a baseline). UNIT-06 and CMB-17 done.
- Found and fixed in the batch: arrow arcs used the running partial tick (`getGameTimeDeltaPartialTick(true)`), so a frozen frame jittered; they now freeze with the world like the level renderer (`false`). The battle scene first spawned across both fords (only 104 of 200 on screen at the camera's 64-block ceiling); it now gathers at the north ford.
- Goldens: post-fix runs agree within 1e-5 except masked corners (`rider_high`), one spot (`volley_impact`) and the live battle frame (`ford_battle`, threshold 0.01: a bot battle frozen within a tick of its target). Copies of three frames in docs/media/m5/.
- **Next:** T18.

## 2026-10-28 — M5 T15 (dev/o-e-lytvynskyi/m5)

- **T15 · The battle scenario** — `battle_at_the_ford.json` on the proving ground: a centre, a barracks, 5 workers on nodes and 60 soldiers a side (24 spearmen, 20 archers, 16 horsemen) at their banks of both fords, 8 of the player's archers at the foot of the mesa's south ramp, the battle bot in slot 1. `BattleAtTheFordTest` (setup, counts; slow: the bot against a scripted player side ends with a winner — seed 1 the bot at 13,831, seed 2 at 13,884, cap 20,000, repeatable); `maptests.battle_at_the_ford_loads`. The skirmish now picks it first for the proving ground (scenarios list alphabetically) and seats `ai:battle` in a human slot of a battle scenario.
- T13 fix found here: the battle bot's wave attacked the enemy centre directly, which only spearmen accept, so archers and horsemen idled; it now attack-moves to 16 blocks in front of the centre and sends the spearmen at the building once no enemy soldier is in reach. Bot against bot still stalls once both armies are spent (archers cannot burn; wood runs short): For the owner 11.
- Gates: `verify` (without the JMH self-test while the machine is loaded) `verifySlow verifySoak` green.
- **Next:** T14's JMH, T17.

## 2026-10-28 — M5 T14 (dev/o-e-lytvynskyi/m5)

- **T14 · PERF-08 The battle soak** — PERF-08 done; CMB-04 done (its check 5). `BattleScene` (SoakScene: 150 fighters a side, roster 6:5:4 for equal cost, 10 workers garrisoned a side, refilled every 100 ticks, attack-move across the fords into arrow range) and `BattleSceneTest` (slow). `perftests.battle_soak`, 320 units, 5 minutes: A p50 1.23 ms (5), A p99 4.13 (10), B p95 4.10 (17, report-only), C p95 7.85 (23), D p99 0.47 (2), E 9.2 KB/s a viewer (100); per-unit A p95 1.139 × M4 (gate 1.15). `perftests.battle_stress`, 640 units: C p95 9.35 ms (50). Combat costs a tick at p95: targeting 90 µs, volleys 15, shots 56, damage 51 — about 3 % of A; MOVEMENT (1.11 ms) and UNIT_AI (0.60) carry it. `CombatTimes` hooks are measured, never saved or hashed.
- Thin margins: per-unit A 1 % under its gate; foreign CPU 0.217 and 0.242 against the 0.25 invalid line. A refill burst once jammed the fords (a horseman stood past the stuck invariant); refilling every 100 ticks avoids it — For the owner 10.
- Gates: `verify verifySlow verifySoak` green. JMH not yet green: under foreign load (load average 4–6: Discord, Chrome, WindowServer) the first run flagged `SpatialBench.query1000` 306 us (+18 %, forks 304/308) and the single rerun flagged `CrossingBench.cross384` 0.321 ms (+17 %) while query1000 read 283; no row was red twice and T14 adds only clock reads outside those kernels. Committed as WIP; JMH is rerun on a quiet machine before T14 counts as done.
- **Next:** T15; JMH for T14 when the machine is quiet.

## 2026-10-28 — M5 T13 (dev/o-e-lytvynskyi/m5)

- **T13 · AI-03 Battle tactics** — AI-03 done. `battle.json` (economy.json plus a `battle` block: focus wounded, archers 4 blocks behind, retreat 0.6, re-plan 1,200 ticks, reach 28, defence 600, launch 0.6; every knob off by default so economy.json behaves as in M4); `Tactics` (one shared most-wounded focus in reach, re-issued only on change; archers moved behind the melee centroid; retreat when strength = Σ cost × HP fraction falls below 0.6 × the enemy's in reach plus the defence near its centre; a wave launches only at 0.6 × enemy army plus defence) and `Composition` (counter shares each minute). The barracks now trains spearman, archer and horseman (template SHA re-pinned); the economy bot still trains only spearmen. Tests: `BattleBotTest` (5), `aitests.battle_seed_replays_to_its_hash`. EconomyBotTest unchanged and green.
- Gates: `verify verifySlow verifySoak` 4m 53s green; `jmhCompare` green (7m 37s) before the data-only barracks change.
- **Next:** T14.

## 2026-10-27 — M5 T12 (dev/o-e-lytvynskyi/m5)

- **T12 · CMB-17 Attack lines and the flash** — CMB-17 in_progress (1 passes at L1, 2's bench passes; 2's battle scene and 3's goldens in T17). `unit_detail` carries each unit's attack target as an append-only trailer, only for a live unit the viewer owns or sees; `AttackLines` and `Flashes` (@HotPath, reusable buffers) extract the selection's lines and own units' recent hits from received data; `HealthBarOverlay` draws red ground lines and a 400 ms glow. Tests: `AttackLinesTest` (4: `onlyWhatTheViewerMayReceive`, the server's audience, wire compatibility, the flash). `AttackLinesBench.extract300`: 0.430 us/op, 0.003 B/op (budget 300 us); its first profile added to the baseline. Spec finding 13.
- Gates: `verify verifySlow verifySoak` green after the allocation fix; `jmhCompare` green.
- **Next:** T13.

## 2026-10-27 — M5 T11 (dev/o-e-lytvynskyi/m5)

- **T11 · BLD-11 Garrisoned arrows** — BLD-11 done, tests only (T9 and T10a built the mechanism). `TownArrowsTest.basePlusGarrisoned`, `dpsWithAGarrison`, `aGarrisonBreaksTheRaidTheBareCentreCannot` (L1: from three horsemen up the bare centre leaves raiders alive at 3,000 ticks while ten inside break them; six: bare leaves 5, garrisoned 1,483 ticks), `garrisontests.a_garrisoned_centre_breaks_a_horse_raid` (L3, with the replay check).
- Seen: horsemen never damage the centre (2,000 of 2,000 throughout): buildings burn only from `Attack/Structure` torches (CMB-03), which the horseman, a raider of units, does not carry. Left as designed (For the owner 9).
- Gates: `verify verifySlow verifySoak` 4m 54s green; no main code changed.
- **Next:** T12.

## 2026-10-27 — M5 T10b (dev/o-e-lytvynskyi/m5)

- **T10b · The bell and the bodies** — BLD-16 done. `RingBell` (28) pushes a bell-marked GARRISON order (slot 1) to the front of every own worker's queue within 64 blocks, to the nearest holder with room; `AllClear` (29) drops the faction's bell orders and releases those the bell called in (a saved, hashed-when-used bell flag), so plain garrisons stay; `FxKind.BELL` (8, `block.bell.use`); card buttons; a garrisoned unit's body is removed and recreated on release, none materialised on restore; a seated player's right click on the civic centre's bell block (added to its placeholder blueprint, .nbt regenerated) rings it, with a one-second cooldown per player. Tests: `BellTest`, persistence and command pins, `CommandCardTest`, `BlueprintFilesTest`, `CommandHandlesTest`, `garrisontests` (4).
- Gates: `verify verifySlow verifySoak` 4m 54s green; `jmhCompare` green (MovementBench.step600 23.5, rebuild1000 4.79 in both forks).
- **Next:** T11.

## 2026-10-27 — M5 T10 split, T10a (dev/o-e-lytvynskyi/m5)

- Split T10 into T10a (garrison in the core) and T10b (the bell, bodies, first person) before implementing: the estimate passed 1,500 lines.
- **T10a · Garrison in the core** — BLD-16 in_progress (checks 1–2 pass at L1). `GarrisonHolder` (civic centre: 20, Worker or Infantry), `Garrison` (26) and `Ungarrison` (27) with their rules and limiter counts, GARRISON/GARRISON_APPROACHING/GARRISONED states, `GarrisonStore` (optional, validated on restore both ways, hashed only when used), GARRISONED units out of the grid, motion, targeting, shots and town arrows; ejection ring by ring when the building falls; the town arrows' garrison seam filled. Tests: `GarrisonTest` (`capacityAndClasses`, `handleHpAndOrdersSurvive`, untargetable, ejection, walk interrupted, no free ground, release stays put), `GarrisonPersistenceTest` (7 restore rejections, resume mid-walk and across a falling centre), `GarrisonTransitionRows` (37), data and command pins.
- Review (reviewer): restore accepted any row; ejection after the grid rebuild could split a live and a resumed run; an empty Ungarrison cost nothing at the limiter; the bot mustered garrisoned infantry; the door check ignored Y. All fixed with tests; the reported latch return was already cleared by `OrderReceived`, now also explicitly.
- JMH: the first grid exclusion slowed `SpatialBench.rebuild1000` (7.7 us in both forks) and `MovementBench.step600` (+17.5 %); excluding in a separate pass only when someone is inside brought them to 4.87/4.82 and 23.9 (+8.6 %). Gates: `verify verifySlow verifySoak` and `jmhCompare` green.
- **Next:** T10b.

## 2026-10-27 — M5 T9 (dev/o-e-lytvynskyi/m5)

- **T9 · CMB-07 Civic centre arrows** — CMB-07 done. `Attack/Building` (arrows 3, perGarrisoned 1, interval 80, pierce 8, range 24) on the civic centre with validation and provenance; `TownArrows` (UNIT_AI) picks enemies in range by preference then distance, arrow k on enemy k mod n, and requests CMB-04 shots from the footprint's middle at its top; the volley phase is derived ((tick + slot) % interval), no new state; the garrison seam returns 0 until T10. Tests: `TownArrowsTest` (4), `combattests.the_centre_breaks_a_small_raid`.
- The arrows broke M4's `EconomyBotTest.tenSeededMatchesEndWithAWinnerWithinThirtyMinutes` (seeds 3, 5 no winner; 4, 6, 7, 9, 10 stalled): the bot sent waves of any size, the arrows shot them down, and wood-starved replacement left it silent past the stall check. Fixed in the bot's data (`ai/economy.json` attack.min 1 → 14), the test unchanged: all ten seeds win, at 18.9k–19.6k ticks (before arrows seven took 26k–33k). `DefendedCentreWaveTest`. Bot follow-ups for T13 in For the owner 8.
- Gates: `verify verifySlow verifySoak` green; `jmhCompare` green (rebuild1000 once bimodal 4.85/7.70, then 4.82/4.82 twice).
- **Next:** T10.

## 2026-10-27 — M5 T8 (dev/o-e-lytvynskyi/m5)

- **T8 · ORD-05 Focus, spread, force attack** — ORD-05 done. `Attack` gains `force` (bit 0x10 of its queue byte; old journals, bytes and hashes unchanged); `AttackSpread` (30; 26–29 stay for T9–T10) assigns the group round-robin over the enemies in the target's vision by distance, each attacker re-picking among its spread's living targets; forced attacks may hit own units and buildings, never Gaia's animals; Ctrl + right click forces, Alt + right click spreads; a red focus ring on the selection's shared target. Tests: `FocusTest` (4), `ForceAttackTest` (4), `FocusTargetsTest` (5), `OrderIntentTest`, codec pins, `combattests.force_attack_on_an_own_building`.
- The orchestrator added `AttackSpread` and `SetStance` (T5a) to the rate limiter's unit count (`NetGateway.handles`, which counted them as 0) with `CommandHandlesTest`.
- Gates: `verify verifySlow verifySoak` green; `jmhCompare` green (7m 22s); `verify` again after the limiter fix.
- **Next:** T9.

## 2026-10-27 — M5 T7 (dev/o-e-lytvynskyi/m5)

- **T7 · UNIT-07 the roster** — UNIT-07 in_progress (1–3 pass; 4, the owner's silhouettes, at L7); CMB-16 done (its duel check 2). The spearman's ×2.5 against Cavalry through a new template leaf `Attack/Melee/bonus/<Class>` carried into the damage packet; silhouettes (archer bow, horseman sword and shield, spearman spear) in `UnitLook`. Duel harness `DuelLayout` (Rng stream 1002, equal cost food+wood+iron: 6 spearmen vs 4 horsemen, 6 vs 5 archers, 4 horsemen vs 5 archers) and `Duel` on a published floor. `DuelTest` (slow, ~1.5 s): spearmen over horsemen 200, horsemen over archers 193, archers over spearmen 200 of 200; every unit wins one and loses one; hill 188 of 200 (flat 90). L3 smoke 20 seeds: 20, 18, 20. `MeleeBonusTest`.
- Tuning (template numbers only, each with a provenance row): archer pierce 6 → 16, repeat 25 → 20, HP 50 → 70; horseman HP 120 → 200, hack 5 → 10. The starting numbers lost both counters (archers over spearmen 0 of 200). §2.7's table updated.
- L1 first said 199 of 200 for horsemen over archers while L3 said 7 of 20: the L1 duel had no terrain published, so its fight differed from the server's. The harness now publishes a floor; L1 and L3 agree. Observed in both: a horse sometimes idles ~80 ticks beside the back-rank archer it focuses (For the owner 7).
- Gates: `verify verifySlow verifySoak` 4m 37s green; `jmhCompare` green.
- **Next:** T8.

## 2026-10-27 — M5 T6 (dev/o-e-lytvynskyi/m5)

- **T6 · UNIT-06 Mounted units** — UNIT-06 in_progress (1–3 pass; 4, the L4 look, in T17); PATH-11 done. `strategos:unit_mount` (1.4 × 2.0, tracking 10, interval 3) and `MountModel`/`MountRenderer`: vanilla `HorseModel.createBodyMesh` in our own layer plus the existing unit renderer's seated rider; `MountPose` (gallop from speed, strike pose) in core; the horseman template (§2.7 numbers, LARGE, index 17) with provenance and label. Tests: `UnitMountTypeTest` (L2), `bodytests.a_horseman_is_one_entity` (12 horsemen, 12 entities, no passengers, no vanilla horse), `maptests.thirty_horsemen_cross` (rungs [0,16,0,0,0,0]), `perftests.mounted_cost` (200 walking, p50 foot 1.011 ms vs mounted 1.175 ms, 1.162 ≤ 1.20), `MountPoseTest`, `HorsemanTemplateTest`, two `ShotSystemTest` collateral cases.
- Found on the way: (1) `bodytests.materialises_one_body_per_unit` asserted after a fixed two ticks while the server-wide body budget (64 a tick) serves the batch's matches in turn; a test sorting before it made it fail. It now waits for the count (kb: shared per-tick budgets). (2) One large template made every default match run the large-body eviction scan each tick; it now depends on live large units. (3) `ShotBench.volley60{miss}` doubled (1.08 → 2.00 us) because the collateral query took the largest template radius (the horseman's); it counts large templates only while one lives (1.04 us now).
- Gates: `verify verifySlow verifySoak` 4m 35s green; `jmhCompare` green (7m 19s, rebuild1000 4.76 in both forks).
- **Next:** T7 roster and duels.

## 2026-10-27 — M5 T5b (dev/o-e-lytvynskyi/m5)

- **T5b · FLEEING, the card and the GameTests** — CMB-05 done. FLEEING (state 21, think 5) holds its attacker in the FLEE order's target (saved and hashed), re-plans its point from the attacker's current place each think, ends at the flee distance from the attacker or on its death, turns on a new attacker; the card's five stance buttons (slots 5–9, active when the whole selection shares a stance) send one `SetStance`; `strategos.stance.*` labels. Tests: `FleeingTest` (6), `FleeTransitionRows` (23), four `CommandCardTest` cases, `combattests.stance_aggressive/defensive/stand_ground/passive`. No golden changed.
- Gates: `verify verifySlow verifySoak` 4m 37s green. JMH: `SpatialBench.rebuild1000` again read one fork at 7.39 us and one at 4.81 (6.10 averaged, +27 %), as on T3b.1's first run; the single rerun gave 4.69/4.73 and the whole gate passed. Second occurrence: For the owner 5.
- **Next:** T6 mounted units.

## 2026-10-27 — M5 T5 split, T5a (dev/o-e-lytvynskyi/m5)

- Split T5 into T5a (core stances) and T5b (FLEEING, card, GameTests) before implementing: the estimate passed 1,500 lines. Spec finding 11 (a passive unit flees its template's `Behaviour/flee`, else 12; the worker keeps M4's 8) and 12 (where §2.4's table is silent).
- **T5a · Stances in the core** — CMB-05 in_progress (checks 1–3 pass at L1; 4 in T5b). `Stance` (5, wire codes 0–4), `Behaviour/stance` by name (worker passive), `StanceStore` (explicit stance and spot, cleared on spawn and removal, saved and hashed only for live rows), `SetStance` (25) with its rule, stance-aware notice, retaliation, leash and return, the out-of-vision end of a chase, `preferred` classes before distance. Tests: `StanceTest` (`theTable` per stance, `targetPreferences`, `aChaseEndsOutOfVision`, archer defensive/stand-ground, no chain kills past the leash, passive worker flees 8, handle wrap), `StancePersistenceTest`, `SetStanceRuleTest`, `SetStanceTest`, `StanceDataTest`. No golden changed; a stance-free match saves and hashes as before.
- Review (reviewer): a defensive archer's notice radius (35.5) passed its vision (32) and looped engage/finish every think; per-call `values()` clone; next-target search off the leash; dead rows reviving after 4,095 reuses. All fixed with tests.
- JMH: `TemplateCompileBench.compile500` read 6.48 ms (+17.8 %): the compiler split every value path's string once a template; splitting once a set brings it to 5.36 ms, under the baseline. Gate green, no baseline touched.
- Gates: `verify verifySlow verifySoak` 4m 14s green; `jmhCompare` green.
- **Next:** T5b.

## 2026-10-27 — M5 T4 (dev/o-e-lytvynskyi/m5)

- **T4 · CMB-16 High ground** — in_progress (checks 1, 3, 4 pass; 2 in T7). `Attack/Ranged/highGround/{rangePerBlock 0.05, damagePerBlock 0.04, maxBlocks 8}` core defaults with provenance and template validation; `HighGround` (height = the difference of the units' floor Ys, capped, 0 on flat ground) grows the range of `Ranged`'s approach, chase and the shot intent and its damage; the command card's breakdown shows the ranged weapon and three "High ground" lines. Tests: `HighGroundTest` (5: 0/3/6/10/−4 blocks, 1.3 × range and 1.24 × pierce at six, template override, engagement at 25 vs 27 blocks), `RangedValidationTest`, `CommandCardTest`, `combattests.high_ground_reaches_farther` (raised archers fire unmoved at 25.4 blocks; the ground twins walk).
- A GameTest failed 6 runs in 7 once T4 joined the batch: `persistencetests.the_reconciler_converges_a_crash_between_saves` ("rewrote 62"). Cause: the test saved once one wall block was protected, while the shared writer budget (64 a tick for the batch) still had the house queued. It now waits for `BlockWriter.pendingIn` of its match to empty; two full runs 215/215. The new test's first platform also stood above its 4-block arena (blocks GameTest never clears); it moved into `arena_flat_48_high`. Both in docs/kb.
- Gates: `verify verifySlow verifySoak` 4m 09s green; JMH not rerun (no benchmark has a ranged unit; ShotBench drives ShotSystem directly).
- **Next:** T5 stances.

## 2026-10-27 — M5 T3c.2 (dev/o-e-lytvynskyi/m5)

- **T3c.2 · Shot FX delivery and client** — CMB-04 in progress (criteria 1–4 pass; 5 waits for T14's budget E). `ShotFx` turns `ShotFired`/`ShotLanded` into path events (core Y made origin-relative like FLAME) grouped by the pages of both ends, 64 to a payload, sent once to the new `Audience.SeesEither`; client `ShotArcs` (cap 512, dropped at landing, on the matching impact, on match change) drawn as the vanilla arrow texture on crossed quads at AFTER_ENTITIES; bow cue at the launch, arrow-hit cue at the landing point. Tests: `ShotArcTest` (4, L1), `ShotArcsTest`, `ShotFxTest`, `PayloadRoundTripTest.aShotFxPayloadRoundTripsWithinItsCap` (L2), `nettests.shot_fx_audience` (member gets 3 launches and 1 impact, outsider none).
- Engine names checked in the 1.21.1 sources: `TippableArrowRenderer.NORMAL_ARROW_LOCATION`, `RenderType.entityCutoutNoCull`, ArrowRenderer's UVs, `LightTexture.FULL_BRIGHT`, `OverlayTexture.NO_OVERLAY`, `RenderLevelStageEvent.Stage.AFTER_ENTITIES`. The arc's look is unseen until T17's window batch.
- `verify` green (about 71 s); no core tick change, so no slow gates or JMH.
- **Next:** T4 high ground.

## 2026-10-27 — M5 T3c.1 (dev/o-e-lytvynskyi/m5)

- **T3c.1 · Shot FX state and wire** — CMB-04 in progress. `ShotStore.Release` (origin and tick) frozen at launch, persisted as an optional `release` key and hashed only when present (release-less shots keep their bytes and hash); `ShotFired` per launch and `ShotLanded` per impact, misses (`Handle.NONE`) and dead shooters included; `FxKind.SHOT_LAUNCH`/`SHOT_IMPACT` (codes 6, 7) with a path (other end, flight ≤ 16,383 ticks), old kinds' bytes unchanged, `Fx` max size 6 + 64 × 21; bow and arrow-hit cues. Tests: `ShotFeedbackTest` (4), `ShotStoreTest`, `ShotPersistenceTest`, `WireCodecSizeTest` (2), `FxMappingTest`.
- Gates: `verify verifySlow verifySoak` 4m 24s green. JMH found three things: (1) `jmhCompare` never reported missing benchmarks — a Groovy line starting with `+` was a separate statement — and died once `ShotBench.volley60` went missing; fixed through `JmhGate.all`, which `jmhSelftest` now exercises (kb entry). (2) The volley fixture counted all outputs and threw on the new `ShotLanded`; it now counts hits, the measured path unchanged. (3) `volley60{miss}` 0.827 → 1.085 us (+31 %, both forks 1.05/1.13): 60 `ShotLanded` records, +3,840 B/op, the required miss feedback; baseline row re-taken (Decisions). preferred +3.5 %, collateral +8 %. Watch: `TemplateCompileBench.compile500` +14.2 % (T3b.1's nine ranged default paths per template, +5.9 % B/op) and `MovementBench.step600` +13 % sit under the 15 % limit.
- **Next:** T3c.2 delivery to viewers of either endpoint, client arcs and sounds.

## 2026-10-27 — M5 T3b.2 (dev/o-e-lytvynskyi/m5)

- **T3b.2 · Archer content and engine integration** — CMB-04 in progress, UNIT-07 stays specified until T7's duel matrix. The archer template with the §2.7 numbers (builtin and datapack copy), every number's provenance row, regenerated balance sheet, `strategos.unit.archer` label; builtin indices made explicit for farmstead/storehouse before the archer (index 16). `ArcherTemplateTest` (values, unchanged index prefix); `combattests.archer_volley_replays_as_the_core_predicts` (L3, 1.15 s): five archers damage core units, living bodies' vanilla health stays full, the journal replays to the same hash.
- Merged origin/main a10a8fd (fix-main PR #21); two docs conflicts kept both sides.
- Gates: `verify verifySlow verifySoak` 4m 52s, 1,987 tests (core 1,662, mod 325), 0 failures/errors/skips. The first run failed only on TemplateSetTest pins (17 templates, new SHA) and formatting, both expected from the archer. JMH not rerun: no hot path or codec changed since T3b.1's green run.
- **Next:** T3c.1 shot FX state and wire.

## 2026-10-27 — M5 T3b.1 (session moved from Codex to Claude Code) (dev/o-e-lytvynskyi/m5)

- **T3b.1 · Ranged behavior** — CMB-04 in progress. Typed `Attack/Ranged` stats with validated ranges, `Ranged` approach without a melee ring, wind-up/repeat on M2's timer, `ShotRequested` intents released in COMBAT after MOVEMENT with flat-world lead from transient displacement; `CombatActions` dispatches melee/ranged. Tests: `RangedStatsTest`, `RangedValidationTest`, `RangedOrdersTest`, `MovingShotTest` (constant-velocity positive control, direction changes).
- Gates: `verify verifySlow verifySoak` green in about 4.5 min, 1,985 tests, 0 failures/errors/skips; roadmap 245 cards, claims 5 rows. JMH: first run flagged `SpatialBench.rebuild1000` 6.28 us vs 4.79 (one fork 7.7 us, the other 4.87 us; spatial code untouched); the single confirming rerun passed the whole gate in 7m 03s with rebuild1000 at 4.88 us in both forks. Recorded as a one-fork outlier of the benchmark, not of T3b.1; a repeat would make it a gate-noise item for the owner.
- The uncommitted Codex worktree state was adopted as is after reading its diff; the T3b.2 draft from a second worktree is kept as a patch and applied next.
- **Next:** T3b.2 archer template, provenance, balance sheet and the L3 volley; merge origin/main (PR #21) first.

## 2026-10-27 — bounded presentation tasks and ranged review (dev/o-e-lytvynskyi/m5)

- Split T3c into core FX state/wire and server/client presentation before implementation: the combined estimate exceeds 1,500 source/test lines. Same approved launch/impact, visibility, images and byte-budget criteria remain required.
- Ranged review found and fixed automatic sight loss, sub-block chase stalling, stale weapon wind-ups and disabled-weapon fallback. Tests pin the initial prepare deadline and weapon changes. Full functional and performance gates remain pending before completing T3b.1.

## 2026-10-26 — split ranged behavior and archer integration before expansion (dev/o-e-lytvynskyi/m5)

- Split T3b into T3b.1 typed stats/AI/release timing and T3b.2 content/provenance/L3 integration before adding the controller. Their combined estimate exceeds the per-task source/test target. Every original gate and acceptance criterion remains required; CMB-04 stays in_progress.
- Preserve all existing builtin network indices: the current explicit pinned prefix is followed by implicit farmstead/storehouse indices, which must be made explicit before appending the archer. No old fixture is rewritten to hide renumbering.
- **Next:** finish typed ranged stats, implement range-based approach and post-MOVEMENT firing, then validate full gates/JMH before the archer integration task.

## 2026-10-26 — complete T3a integration (dev/o-e-lytvynskyi/m5)

- **T3a** — owned shot store registered before CombatSystem; optional nested Play snapshot state, pristine omission, used-empty allocator persistence, dead-shooter restoration, full frozen-packet codec and allocation-free hash loops. Six pipeline/persistence tests pass, including real used-empty relaunch; independent review has no remaining findings.
- verifyFast 49s; final verify verifySlow verifySoak 4m 39s, 1,958 cases, no failures/errors/skips. Full JMH 7m 02s, 25 configurations present, no regression/missing/allocation failures. Hash 300 active shots 32.394 us,0.223 B/op profiler background within unchanged gate; volley60 among 300 fighting infantry 5.348 us preferred, 6.270 us collateral, 0.827 us miss.
- First profiles for four new shot cases; all 20 prior primary metrics, 15% limit and allocation criteria unchanged. Added the active-shot hash gate. Benchmark uses direct package access rather than reflection and trial assertions prevent empty/depleted workloads. Evidence saved without personal paths.
- **Next:** T3b core ranged behavior and archer data, then T3c presentation. CMB-04 stays in_progress until all criteria including T14 budget E pass.

## 2026-10-26 — resume the remaining M5 work (dev/o-e-lytvynskyi/m5)

- The owner requested completion of all M5 work. Claim remains assigned, no standing restrictions and no main changes since b207e50; the existing gradlew.bat checkout difference remains excluded. Reoriented from 08da21c and refreshed the worktree session lock.
- Initial verifyFast passes in 654ms; roadmap checks 245 cards and the current claims registry is valid. Resume T3a integration before T3b/T3c and the remaining approved tasks.
- **Next:** test in-flight and used-empty saved continuations, connect optional nested Play shot state without changing released snapshot/journal semantics, then run full gates and JMH.

## 2026-10-26 — verified T3a model checkpoint; stop on usage limit (dev/o-e-lytvynskyi/m5)

- **T3a model slice** — ShotAim, ShotStore and standalone ShotSystem, SHOT stream 2 and deterministic log helper; 13 new tests. Exact independently verified 126/500 hits and 0.4921875 damage, immutable snapshots, due compaction, exhaustion/failed-launch atomicity, full packet preservation, shooter death and recycled handles are covered. No in-game firing path is registered yet.
- Independent source review found no defects. Orchestrator then removed empty/in-flight-only due-list allocations; final verify verifySlow verifySoak passes in 4m26s: 1,952 functional cases, 0 failures/errors/skips. Roadmap 245 cards and claims check pass. The current slice changes neither the running core step nor snapshot codecs, so integration/JMH remains in the unfinished T3a step, not claimed complete here.
- Implementation worker returned usage limit on the follow-up. Finish and push the green model step, then stop under strategos-dev §8. No source edits remain uncommitted except the pre-existing gradlew.bat normalization difference.
- Added analytic-combat KB notes, including post-MOVEMENT release construction for T3b's constant-velocity control. No new owner permission is required to resume the approved work when execution capacity is available.
- **Next:** T3a state/scheduler/optional-Play persistence and allocation-free hash integration, legacy save/replay canaries, in-flight and used-empty continuation tests, then required full gates/JMH. T3b orders/data and T3c FX remain untouched. Historical main CI stays a separate unresolved claim.

## 2026-10-26 — restore bounded T3 planning and start T3a (dev/o-e-lytvynskyi/m5)

- Restored the legacy e8cf0c2 split into shot lifecycle, ranged orders/data and presentation before implementation. CMB-04 enters in_progress; no criterion or approved scope changes. T2a–T2b is pushed as 40491df; all its gates are green.
- Normalized trailing whitespace in the two baseline artifacts without changing parsed JSON; the new proposal inherited an extra EOF blank line from the old baseline. No source or numeric result changes.
- **Next:** inspect existing combat, RNG, snapshot and hash contracts; write T3a behavior tests first and implement the smallest lifecycle slice.

## 2026-10-26 — accept recovered T2a–T2b after full validation (dev/o-e-lytvynskyi/m5)

- **M5 T2a–T2b · Mobility and performance** — six integration regressions, nine further cache/publication cases, verifyFast 49s, final verify verifySlow verifySoak 4m24s (1,939 tests), plus two targeted perf tests in 18s; no failures/errors/skips. Navigation on populated 512x512 with bridge is 10,114,672 bytes / 32 MiB.
- Full JMH and comparison pass in 5m56s: 21 measured configurations, no regression/missing/allocation failures. Movement 24.904 us/op; terrain 515.312 us/op against conservative documented two-grid profile 481.023; both-class page building 112.663 us/op gets its first tracked profile. Metadata-only comparison then passes (21 measured / 20 tracked, 445ms). NodeDiscovery remains informational as before.
- Absolute path p99 0.427499 ms / 2 ms; idle ratio 0.218951 / 0.30; both have valid low foreign load. Independent final source review has no findings. Preserve all historical branches and original control numbers in the new sanitized evidence report; no old central records or Windows baselines are imported.
- **Next:** restore the planned T3 split and continue T3a. The local red-budget stop is resolved; the separately assigned historical main investigation remains open and is not claimed as repaired by these Mac results.

## 2026-10-26 — isolate recovery performance cost (dev/o-e-lytvynskyi/m5)

- Same-host T1 control (152ca9d), unchanged JMH settings and Temurin 21.0.12.1: MovementBench.step600 23.249 ± 0.462 us/op; TerrainEditBench.rebuildOnePage 290.034 ± 6.111 us/op. The focused diagnostic ran once in 36s; it is not a replacement for the full comparison gate.
- The original terrain benchmark edits page (0,0), but the recovery rebuilt four large pages on every operation. MovementBench uses the flat-world fallback, yet WORLD eviction reclassified all units every tick even with no footprints. Target those avoidable costs, retaining full clearance semantics and the existing workloads.
- **Next:** validate mobility reload/sparse-index caching, footprint presence and incremental-versus-full terrain publication, then repeat full gates and unchanged-baseline JMH.

## 2026-10-26 — split recovery after measured regressions (dev/o-e-lytvynskyi/m5)

- T2 integration regressions first reproduced the defects, then all six cases passed; verifyFast 55s and verify verifySlow verifySoak 4m27s pass (1,930 deduplicated tests; no failures/errors/skips). Independent final review has no findings.
- JMH on the current M4 Pro / macOS 27.0.1 / Temurin 21.0.12.1 failed in 5m59s: MovementBench.step600 22.003 to 27.479 us/op (+24.9%); TerrainEditBench.rebuildOnePage 291.665 to 1027.918 us/op (+252.4%). No missing benchmarks or allocation findings. Baselines and thresholds are unchanged.
- Split T2a–T2b before expanding the recovery beyond its size target. Preserve all original gates and accept the two code steps atomically only after performance is green. The planning commit contains no product code; current recovery source remains uncommitted.
- **Next:** measure the T1 control, then remove repeated mobility classification, empty-footprint scans, unnecessary halo builds and duplicate decoding. No new features before resolving the measured regressions.

## 2026-10-26 — recover and verify T1 (dev/o-e-lytvynskyi/m5)

- **M5 T1 · Health check** — selectively imported nine reviewed source/test files from a13850b. Reproduced the scene-verdict failure and two roadmap failures before fixing them. Initial verifyFast 1m20s; recovered verifyFast 47s; verify verifySlow verifySoak 4m39s, 1,908 deduplicated tests, no failures/errors/skips. All 12 Python tool tests pass. No central records, baselines, thresholds or images were imported or changed.
- Added the UTF-8/empty-discovery pitfall to minecraft-mod-build.md. Confirmed extracted HUD calls in the exact NeoForge 21.1.264 Minecraft sources; no new engine API is introduced.
- Independent T2 review found adjacent-footprint eviction, mixed-class slot trading and repeated changed-page traversal gaps; reproduce and fix these during recovery before accepting T2.
- **Next:** recover T2 with regression tests and review fixes; validate full movement gates and JMH. The separate main perf claim is unresolved; no new feature work starts yet.

## 2026-10-26 — resume assigned M5 recovery (dev/o-e-lytvynskyi/m5)

- The owner merged assignment #19 and authorized autonomous development and recommended decisions. Merged main b207e50 without rewriting history. Main merges remain human actions.
- Started T1 recovery with a current-main verifyFast runner and an independent read-only review of legacy T1. Product source on main matches the parent of legacy T1; selectively reuse reviewed changes rather than replaying old central records.
- **Next:** import and verify T1, then review and recover T2; preserve the unresolved separate perf dependency before new feature work.

## 2026-10-26 — request the successor M5 assignment (dev/o-e-lytvynskyi/m5)

- The owner merged release PR #18 as cb4044b and requested adoption to continue. Fast-forwarded this branch to the merged main without rewriting history.
- Added the M5 assignment request for o-e-lytvynskyi. The released lev1pes row and both historical branches are preserved. No code, build surface, thresholds or measurement baselines are changed.
- Assignment assessment: M0-M4 are merged, the legacy T1-T2 are recoverable within M5, and M6 is outside this claim. The separate fix-main investigation still belongs to lev1pes; reconciliation can precede new feature work, which remains blocked by its unresolved perf failures.
- **Next:** obtain a human merge of this assignment, then review and selectively import T1-T2 with current records and fresh verification. No product implementation started while assignment is pending.

## 2026-10-26 — inspect M5 and prepare owner-directed takeover (dev/o-e-lytvynskyi/m5)

- The owner explicitly authorized transfer in this session. This is an owner-directed exception to the normal holder-approved release procedure; no approval by lev1pes is asserted.
- Read the developer procedure, security rules, people/claims, standing restrictions, delegation rules, M5 task design and legacy progress. Confirmed the authenticated identity is o-e-lytvynskyi.
- Assignment #15 and fix-main assignment #13 are merged; both assign work rather than deliver implementation. The latest M5 branch commit 6bf30df records a pause after T2 and possible future migration; no T3 implementation exists.
- T1 splits oversized classes and makes failed scene checks fail scenario comparison. T2 implements LARGE clearance and class-specific navigation. Historical full verification was on Windows with an older toolchain; it must not be presented as current Mac validation.
- The original working copy has an existing gradlew.bat line-ending difference. A separate worktree preserves it; the fresh worktree also shows the same checkout normalization difference, excluded from all commits.
- **Next:** merge release, obtain assignment, inspect/import T1-T2 with current records and sanitized measurement paths, run required gates, then implement T3a-T3c. The red perf dependency remains open.

## 2026-10-27 (later) — Docs: the owner's answers after fix-main

- **The owner («согласен, да»):** the Windows host cost of lev1pes's full gates (17 min 38 s) is accepted, no
  test-placement proposal; both fix-main decisions (`RestingGround` with the rest shortcut, UNIT-05's paced and
  preconditioned idle gate) stand, no veto; the review's minor findings stay in STATE "Known follow-ups" for
  whoever next works in that code, no separate claim.

## 2026-10-27 — fix-main merged (lev1pes, PR #21)

- **Done:** the two perf failures of CI run 40176248614 (idle_300_costs_a_third 0.3255 / 0.30, path_budget_d p99
  50.3 ms / 6 ms) are repaired. Measurement: `StepPacer` restores the real interval before the first STRICT K=2
  deadline; the idle gate runs paced at 20 TPS with symmetric preconditioning (UNIT-05); Windows foreign CPU is
  measured over one shared window; one proving-ground voxel world instead of 576. Core: `RestingGround` caches and
  a conservative zero-velocity shortcut in `Avoidance`. No limit, sample count or baseline changed.
- **Results:** lev1pes (Windows 10, i5-9400F): 1,918 tests green; the 18-case CI perf profile passes, idle 0.284,
  D p99 0.60 ms. Maintainer on the M4 Pro: `verifySlow verifySoak` green (4 min 17 s); `verifyPerf` green
  (1 h 22 min): JMH max ratio 1.109, idle_300 0.285 / 0.30, path_budget_d p99 0.295 ms / 2 ms, join p99 13.6 µs,
  no INVALID run.
- **Problems:** the fixture alone still read 0.3038; the pass rests on the core change. The review's minor findings
  are in STATE "Known follow-ups"; the branch file has the full history ([branches/lev1pes-fix-main.md](branches/lev1pes-fix-main.md)).
- **Next:** M5 recovery on `dev/o-e-lytvynskyi/m5`; PR #26 (save/reload defects #23–#25) waits for a maintainer.

## 2026-10-26 (later) — Docs: merges and approvals are a human's

- **The owner caught it:** PR #4 had pre-allowed `gh pr merge`, `gh pr review` and `gh pr close`. An agent's `gh` is
  logged in as its developer, so GitHub cannot tell their approval from the agent's: an unattended session could have
  approved and merged in the owner's name, past the ruleset's owner bypass.
- **Fixed in `.claude/settings.json`:** merge, close, edit, ready and the GitHub tools' merge, review and update moved
  to `ask`; `gh pr review --approve`, the `gh api` reviews and merge endpoints, and pushes to `main` denied; review
  comments stay allowed. security.md §1.5, strategos-maintain §3 and §5, AGENTS.md "Roles" and developer-setup R3
  say it: agents comment, people approve and merge.
- **Next:** the owner merges this pull request on GitHub, then switches the visibility.

## 2026-10-26 — Docs: ready to go public (branch dev/claude-owner/public-readiness)

- **Licence (D-07, the owner's word):** PolyForm Noncommercial 1.0.0 in LICENSE (the official text) with the
  owner's Required Notice; `mod_license` set; CONTRIBUTING.md licenses contributions to the owner with the right to
  relicense; ROADMAP, the M8 card and ADR-0005 record the decision. "Strategos" stays a working title.
- **Security:** docs/security.md — untrusted input is data (prompt injection), outsiders' code built on CI first and
  locally only after the owner read its build surface, dependencies, privacy, the GitHub settings for the owner;
  AGENTS.md hard rules; CODEOWNERS on instruction and build files; SECURITY.md, CODE_OF_CONDUCT.md.
- **Dependencies:** Dependabot (monthly, capped; NeoForge by hand), dependency review on dependency and workflow
  changes (public only); verification metadata, SonarQube Cloud and CodeQL listed for later.
- **CI on pull requests only:** `verify` on hand-ins (no pushes, no drafts), `full-ci` (was nightly) and `perf` by
  label, a new `records` workflow for claims and roadmap checks. Tests are local until a milestone is done.
- **Forks** equal developer branches at a lower priority (claims, reviews, outside claims accepted by the owner).
- **STATE.md** rebuilt around milestones for parallel work (a Sonnet worker; spot-checked): "Now" folded into
  "Milestones" and "CI and budgets"; settled items moved to History.
- **README** rewritten; CONTRIBUTING.md; issue and pull request templates; Windows untested and the one-Mac baselines
  stated in README, CONTRIBUTING and STATE. Personal paths scrubbed from the tree; a privacy rule for the future.
- **Next:** the owner's GitHub settings (STATE item 1), then the visibility switch.

## 2026-10-25 (night) — Docs: assignment by pull request, the delegated review

- **Assignment before development** — docs/claims.md is the registry; a claim is a pull request adding the
  developer's row and branch file, merged before any code. `tools/claims.py check` refuses unknown statuses, two
  active rows over the same work (a milestone covers its spec's tasks; ranges follow the spec) and, against the
  pull request's base, a takeover whose note lacks the holder's approval. `tools/test_claims.py`: 9 tests; tried by
  hand on an overlap, a bad status and a takeover with and without the note. STATE "Assignments" folded into it.
- **M5 opened for claims** on the owner's word; the colleague claims it; the owner's own sessions do not.
- **The maintainer's review** — strategos-maintain §3 (claim and release pull requests, accepted without the
  owner's word) and §4 (review delegated: runners for gates, diff map and records; reviewers per area; the
  orchestrator for the verdict; sized to the diff, no re-runs of what CI ran on the same commit).
- **The allowlist change for the owner** (`.claude/settings.json`), item 23:
  add to `allow` `Bash(python3 tools/claims.py *)`, `Bash(python3 -m unittest *)`, `Bash(git worktree *)`,
  `Bash(gh pr create *)`, `Bash(gh pr list *)`, `Bash(gh pr view *)`, `Bash(gh pr diff *)`, `Bash(gh pr checks *)`,
  `Bash(gh pr comment *)`, `Bash(gh pr review *)`, `Bash(gh pr close *)`; remove the nine `~/work/pet_projects`
  entries (seven `git -C ~/work/pet_projects …`, the `Read` and the `Edit` of the old knowledge base);
  optionally `"model": "opus"` at the top level.
- **Dependencies on unfinished milestones** — before claiming, the developer assesses what the work needs from
  milestones not yet merged (procedure §2a step 0, the branch file's "Depends on unfinished work"): independent work
  first, contracts and fakes where possible, `AFTER-M<n>: …` markers where something must be finished or validated
  later; `tools/claims.py after` lists them; a milestone cannot close with markers for a merged milestone; the review
  checks them.
- **Next:** the colleague's claim of M5; a maintainer session accepts it («прими клеймы»).

## 2026-10-25 (evening) — Docs: onboarding, the roster by pull request, reports per milestone

- **Onboarding** — docs/onboarding.md for any developer, whatever AI tool or none: the project, tools and everyday
  commands, the approach, working with an agent, claim to merge, reports, a first-day list. developer-setup.md keeps
  the tool-specific part; README and AGENTS.md link both.
- **The roster by pull request** — docs/agents.md "Role status" (all five `demo`, 0 of 3 trials) and "Changing the
  roster": any developer adds or changes roles on their branch; their agent may take a role out of demo itself after
  three passed trials on two tasks, through the pull request; the maintainer's validation checks the trials.
- **Reports** — a mandatory milestone report at every hand-in (the pull request's body, also in chat, no pause);
  tasks are documented, never reported one by one (AGENTS.md, procedure §11).
- **Next:** the owner's word on M5 (item 21) and the allowlist (item 24).

## 2026-10-25 (later) — Docs: every developer external, claims, the knowledge base moved in

- **Roles and claims** — AGENTS.md: owner, maintainer, developers; every developer is external, the owner's own
  agent sessions included. Work is claimed by pushing a `dev/<developer>/<work>` branch with its branch file;
  `tools/claims.py` lists claims and the developers' questions (tried on two fake refs: a claim and a branch
  without a file). STATE gains "Open for claims"; "Assignments" holds the owner's reservations.
- **Procedures split** — `strategos-dev` is the developer loop on a branch (records in the branch file, hand-in by
  pull request); `strategos-maintain` is the only path into `main` (validation by a session that did not build the
  branch, fixes on «с правками», merge on «влей», folding the branch file into STATE and the worklog).
- **Knowledge base** — the ten Minecraft and RTS files moved from the owner's private notes into docs/kb/,
  translated to English by three Sonnet workers (the roster's first use), with an index.
- **Setup for any developer** — docs/developer-setup.md (was codex-setup.md): Claude Code works from the repository
  as is; Codex keeps its specification. The worker roster is marked a demo throughout.
- Context economy is now a rule (AGENTS.md); the allowlist changes the claims need are item 24 for the owner.
- **Next:** the owner's word on M5 (item 21) and the allowlist (item 24).

## 2026-10-25 — Docs: orchestration, autonomy defaults, parallel developers

- **Rules made tool-neutral** — AGENTS.md is the single source (CLAUDE.md imports it); Codex reads it as is.
  New defaults by the owner's word: client windows allowed and batched, the recommended decisions taken and listed in
  STATE "Decisions taken", no pauses for reports; restrictions go to "Standing restrictions".
- **Delegation** — docs/agents.md (tiers A/B/C, roster, brief, gates); five workers in `.claude/agents/`:
  `implementer`, `reviewer` (Sonnet), `runner`, `api-lookup`, `recorder` (Haiku); the `new-agent` skill for new roles.
  Not yet trialled on a real task: M5 T1 is their first use.
- **Parallel developers** — skill §12 (hand-over, branch work, validation, merge), docs/branches/ with the branch-file
  template, STATE "Assignments"; docs/codex-setup.md specifies the Codex side for a colleague.
- STATE's "Since your last visit" reset (the owner was here); its history is in this log.
- **Next:** M5 on the owner's word, here or on a colleague's branch.

## 2026-10-24 (evening) — the watched demo

- **What:** a `demo` scene in the L4 harness, `mod/src/devtools/java/dev/strategos/devtools/demo/`: one class per
  mechanic (`DemoChapter`: id, title, version, groups, a script of steps), each on a plot of its own with its own
  match, shown one after another in RTS mode with a title and short lines on the screen; the log's `DEMO start`,
  `DEMO say` and `DEMO end` lines are for a narrator in the chat. A failed chapter is listed and the show goes on.
  Selection by id, group, `new` (a seen file outside the repository) and skip. Twelve chapters for M1–M4; the
  skill's §7a says how to show it and when to add to it (a milestone's close, not each task).
- **Results:** all twelve pass in one run of 6 min 27 s; `DemoCatalogTest` (L1, five tests) checks the catalog,
  the selection, the seen file and that every line fits the screen; `verify` green.
- **Problems:** a plot away from the player read its floor from an unloaded chunk, whose heightmap says the
  world's bottom (−64 for a floor at −60): every node and order there missed by four blocks and the workers stood
  idle without an error (knowledge base). `PlaceBuilding` takes a faction's seat, never the admin's.
- **Next:** the owner's queue, items 18, 20, 21 and 22.

## 2026-10-24 (later) — M4 T1–T28, M4 Done; M5 spec

- **M4 T1 · the health check from M3's close.** The four classes over 800 lines split along their seams, with
  every golden frame identical after the HUD's split (`RtsHud`, `MatchState`, `NetTests`, `CrowdSoak`);
  `cameratests.chunk_sent_repair` gets twice the ticks after one CI timeout under load.
- **M4 T2 · `Build`.** Workers sent to an own foundation help build it (right click, or the bot for any site left
  without builders). M3 had no way to send anyone back to a foundation, which is how its bot lost a barracks.
- **M4 T3 · vanilla's crowd level of detail.** 200 armoured spearmen on vanilla: frame 47 → 4.9 ms. A selection
  outline is the body's alone (the outline pass had redrawn every armour piece and item as a batch of its own), and
  without Sodium only the first 50 bodies a frame, within 128 blocks, draw armour and items. Two `m3_goldens`
  frames re-recorded; `approveGoldens` now refuses another scenario's candidates (it had copied `art_look`'s).
- **M4 T4 · UNIT-05 done.** Measured first: standing units already cost a fifth of walking ones, and a message
  wakes a unit at once, so the tiers became explicit (state plus a recent order) for the queries and the overlay,
  with no behaviour change; a watched match's hash equals an unwatched one's.
- **M4 T5 · ECO-07 done.** Rock outcrops above the ground round them are nodes, mined top-down and outside-in, so a
  hill lowers and no pit opens; workers gather stone. Stone needed a second sink, so the barracks now costs 100
  stone and the first loop's starts bring 100 (BLD-08's, early).
- **M4 T6 · ECO-08 done.** Quarries and iron mines, small (1,000, 3 slots) and large (5,000, 6 slots), are spawned
  building templates nobody owns; each quarter mined turns a quarter of their blocks to stone, and empty they free
  their slots. The first loop puts a quarry and an iron mine by each start, through the scenario rather than the map
  (one path for scenarios, tests and maps; the proving ground stays v2). Iron is now spent: civic centre 100, barracks
  50. A click on a deposit shows what it has left (`deposit_state`, a new payload). The ten headless seeds still end
  with a winner; faction 0 wins all ten, as it did before T6 (for AI-02, T19).
- **M4 T7 · ECO-16 built, its goldens left for T27.** Gaia is the slot after the players'. Sheep, pigs and chickens
  stand by each start, never flee and cost no population; each has its meat node from its spawn, so a worker sent to
  one (the right click, an attack for a unit that cannot fight) slaughters it and gathers the carcass, whose body lies
  where it fell until it is empty. A new body type, `strategos:unit_fauna`, draws vanilla's pig, chicken and sheep
  models. M3's bot leaves animals alone: their 820 food a side unbalanced its economy (its build order slipped from
  6:00 to past the first wave), so livestock waits for AI-02.
- **M4 T8 · BLD-04 done.** M3's sites already stood on the highest ground with their lower columns filled; two
  GameTests prove it on a hillside (a barracks refused on a 3-block step, raised on a 2-block one with no gap, its
  preparation within a writer budget of 8 and before its first layer).
- **M4 T9, T10 · BLD-05 and BLD-06 done.** A building's blocks fall at 85, 65 and 35 % of its hit points, in an order
  of its own that never leaves a block in the air nor touches the foot of its walls, with a block's dust; they come
  back as it is repaired, only 2 % over a threshold. Workers repair an own damaged building (the right click, or
  `Build`), free, at half the build speed; stages survive a save.
- **M4 T11 · BLD-07 done.** No player, entity, explosion, piston, mob or fluid changes a building's block; an
  explosion crushes the building instead; anything else that changes one behind the writer's back is undone by the end
  of the tick. Nine GameTests, each with its control.
- **M4 T12 · BLD-08 done.** A storehouse (wood, stone, iron) and a farmstead (food) join the village; one civic centre
  a faction. The built-in templates' indices are now pinned in full, so a new template never moves an old one's.
- **M4 T13 · BLD-09 done.** A foundation or site can be cancelled, its cost back but for the share built; a
  finished building demolished, for nothing, its housing gone with it. Buttons come with the command card (T16).
- **M4 T14 · PROD-02 done.** Shift on a train button queues five at once, paid together, in 5^0.8 of a unit's time,
  stepping out together to the rally point.
- **M4 T15 · ECO-17 done.** A farmstead sows the empty fields round it (24 blocks) as soon as their wood can be paid;
  its toggle on the card turns that off, and the manual reseed stays.
- **M4 T16 · UI-08 built, its goldens left for T27.** The card's cells answer Alt and the grid's keys (the bare grid
  would take the camera's W, A, S, D); a disabled button says why; the tooltip shows the unit's numbers; a site can be
  cancelled and a building demolished, with a second click to confirm; a batch shows its ×5.
- **M4 T17 · UI-09 built, its goldens left for T27.** Shift places several foundations for the same builders, taken in
  order; each own site shows an amber progress bar over it.
- **M4 T18 · MATCH-04 done.** A match saved and resumed plays on exactly as if it never stopped: the first loop from
  minute 10 to 15 hashes the same. Getting there found three restore bugs, now fixed: a save with animals would not
  load, fields blocked their own farmers after a load, and the under-attack alerts were forgotten, so the computers
  woke again. After a crash between saves the match's own blocks are put back before it resumes; the journal keeps the
  last ten minutes (configurable); the client keeps each match's camera and control groups.
  Next: T19, the AI economy (AI-02).
- **M4 T19 · AI-02 done.** The economy script (`ai/economy.json`) plays both sides of ten seeded 15-minute matches in
  `EconomyBotTest`: each finds its own sites (40 blocks round its centre, two clear of other buildings, by what a step
  wants, and never walling off a node or unit), completes its build order, keeps every worker busy (longest idle under
  30 s), holds the ratio within 10 % (a minute's mean), slaughters the animals, gathers all four resources, puts a
  storehouse by a resource running out, holds the fields' reseeding while it saves for the next building, and stays
  within its budget; a GameTest seed replays to its hash. The matches found four core faults, each fixed with a
  test: a worker pushed out of a foundation onto a berry bush, a unit that walked onto a foundation's columns before
  the grid had them, a drop point behind a trunk, and a queued order ended on entry that crashed the unit's machine.
  `NodeDiscoveryBench` had failed since M3 T9 (the map's groves and bushes) unseen, being in no baseline; it runs
  again. The proving ground's wood runs out by minute 8 (STATE item 16).
- **M4 T20 · ART-02 built, its goldens left for T27.** A selected deposit now has a ring round it on the ground, a
  quarter-block band in the HUD's accent following the slope. `m4_goldens` lays out every node at its stages and
  works it there under `/tick sprint` (deposits at four quarters and spent, outcrops whole and half mined, fields
  ripening, full, half and bare, three animals and a carcass), freezes and frames each group from 60 blocks, then the
  selected mine with its ring and "750 / 1000"; its first run on this Mac passed, the frames wait for T27.
- **M4 T21 · PERF-07 done.** The economy soak (`EconomyScene`: 150 workers at trees, quarries, mines, fields and sheep,
  150 spearmen in waves, towns of 28 laid out by the placement rules, five constructions and two repairs running)
  holds every budget for 15 minutes at 20 ticks a second (C p95 5.9 ms; stress, 632 units, 7.9 ms) and reports the node
  index's and dropsite queries' times. It found that in the arena, below height 0, every scene's workers and the
  economy AI took a node's negative height for "nothing left" and gathered nothing; fixed, M3's per-unit base was
  re-taken (5,728 ns on map v2; on v3 in T22 11,648, STATE items 17–18) and the economy reads 0.59 of it.
- **M4 T22 · QA-11 on M4.** The proving ground's version 3 gives each start a wood of thirty oaks north of it (two
  first places failed: one jammed a crowd at a ford, one stood in the east's yard). The economy script's ten
  30-minute matches now all end with a winner (3 west, 7 east), with no worker idle over 30 s and no food wait. The new
  map caught a restore fault: a resumed match's deposits blocked nothing, so units walked through them after a load. The
  soaks re-run on v3 put the first loop at 11,648 ns a unit, twice M1's walkers, mostly the server's surroundings (the
  L1 replay of the same match: 0.37 ms at p95); it is now both soaks' base, and the report splits budget A by phase.
- **M4 T27 · the consent batch; every M4 card done.** `m4_goldens` recorded on macOS and with Sodium, repeatable once
  the last ticks before its freeze run at the normal pace (a sprinted crush left its dust frozen in the frames). The
  older scenes re-recorded where M4 changed them; `rts_goldens` had failed a check since M3 that no pixel diff could
  see, its "empty" click landing under the selection panel. PERF-14 holds every budget with M4's HUD.
- **M4 T28 · M4 is Done.** Results in §8.1: every card done, the gates green but CI's (three pushes past
  `:core:test`'s five minutes, now `:core:slowTest` nightly) and the owner's demo (STATE item 20). Planned at most 51
  card-days, done in one day of autonomous work, as M3 was. The health check's follow-ups, M5's first tasks: three
  classes over 800 lines, a scenario's failed check that should fail its run, the server's tick p95 against the L1
  replay, Linux CI's goldens. The perf GameTests' task got 110 minutes for the two new soaks; CI's weekly run shortens
  the scene soaks to three minutes. `economy_loop` is the skirmish's scenario: the economy bot on both sides.
- **M5's spec.** [milestones/M5-combat.md](milestones/M5-combat.md): 17 tasks over the 13 approved cards, from the
  research's behavioural notes (analytic shots, stances, garrison and town arrows) and M4's code; starting balance
  numbers for the archer and the horseman, tuned against the duel matrix in T7. It waits for «начинай M5».

## 2026-10-24 — M3 T9–T31, M3 Done; M4 spec

- **The owner, past midnight:** «можешь любые тесты проводить и как закончишь м3 - начинай м4, все решения
  принимай сам, которые рекомендуешь» (STATE item 6).
- **M3 T9 · ECO-05, gathering, dropsites and berry bushes; ECO-03 done.** Workers take a free slot at a tree or a
  bush, gather at their rate in a fixed-point remainder (the worker: 1 food or 0.6 wood a second, 10 a trip), carry
  the load to their nearest dropsite that takes it and come back; a spent node gives way to the nearest of its kind
  within 24 blocks, and with none the worker takes its load home and idles with a notice. A spearman gathers once
  its template says so. The economy's books balance every step: what nodes held, regrew and lost against what is
  carried, gathered and dropped. Bushes regrow slowly while they hold some, show their amount as their age, and grow
  by no random tick inside a match. A right click on a resource block gathers there; a worker shows its axe and its
  load in its hands. The proving ground v2 has a grove near each start and berry bushes behind it. ECO-05 waits for
  its golden and the owner's look; ECO-03 is done. Lessons in the knowledge base: the GameTest arena's barrier roof
  keeps vanilla trees from growing, a body without a server tick sends no equipment change, an unsynced data map is
  invisible to clients.
- **The owner asked how destruction works now;** answered in chat: buildings fall whole at 0 HP, top-down under
  the writer's budget, the floor left; nothing in play can hit one until T21's torches; damage stages, repair and
  protection are M4's.
- **M3 T10 · AUD-04, the world's edits seen and heard.** The next log of a tree being chopped shows vanilla's crack,
  a stage for each tenth of it; a felled log and a fallen building's blocks break with their particles and sound, and
  every block a building gains plays its place sound, for those who see the cell. The golden of a cracked log waits
  for T30's batch.
- **M3 T11–T12 · BLD-02, placement; BLD-03 done, construction.** One set of placement rules judges for the client
  and the server: inside, free, on land, flat within 2, civic centres 64 apart, others within 48 of an own centre,
  affordable; a refusal names its rule. In RTS mode B arms placement and cycles the buildings, R turns the ghost,
  a left click places with the selected workers. The first builder's arrival commits the site, units on it step off,
  and the blocks rise in build order as the work adds up, n builders finishing in ceil(T ÷ n^0.7) ticks; a save
  mid-build resumes at the same block, and the writer's budget never changes the hash. The ghost's goldens wait for
  T30's batch.
- **M3 T13–T15 · ECO-06 and PROD-01 done, PROD-03; ECO-01 done.** Population is counted as units and buildings come
  and go: the civic centre houses 20, a house 5, the cap never past the match's 150. A building trains up to five in
  turn, paid on joining and refunded on cancel; a head at the cap waits with one "housing needed" notice, and a
  trained unit steps out by the door. A rally point on a tree sends new workers to chop it, on the ground walks them
  there, and survives a save. The rally marker's golden waits for a selected building (UI-06) in T30.
- **M3 T16 · ECO-09 done, fields with manual reseed.** A field (5 × 5, 60 wood, walked over) ripens for 30 s, its
  wheat rising through every age, then holds 300 food; up to five farmers reap it, each extra one adding less
  (0.9 of the one before, as in 0 A.D.), and the crop's age shows what is left. Reaped empty it stays bare until its
  owner pays 40 wood to sow it again. Vanilla never grows a crop inside a match: the core alone sets the ages.
- **M3 T17 · UI-06, the selection panel and command card.** A click on a building selects it; the panel shows a
  building's health, construction, queue (a click on an entry cancels it) and a field's crop, a unit's health, state
  and load, several units as an icon per type with a count. The command card trains what a building trains, reseeds
  an empty field, stops units, and opens a build page whose buttons arm placement; costs show on hover, and a button
  the stock does not cover is dimmed. A right click with a building selected sets its rally point. Escape now
  disarms placement however it was armed (it paused the game after the build key). A client scenario, run here in a
  window, clicks through it all; its two frames wait as golden candidates for T30.
- **M3 T18 · UI-07, the resource bar.** Along the top: each resource's stock and income a minute, the population
  (red at the cap) and the idle workers; a hover tells who gathers what, or that houses are needed. The income is
  exactly what was gathered over the last minute.
- **M3 T19 · UI-10, idle workers and notices.** I (or a click on the idle count) selects the next idle worker and
  takes the camera there, visiting each in turn. Top right, "not enough wood", "population capped: build houses" and
  "a worker is idle" show once per cause, not every time the server repeats it. The language file now names the
  field and the newer keys.
- **M3 T20 · ART-01, the placeholder look.** Units now show who they belong to and what they do: every worker and
  spearman wears a tunic in its faction's colour; a spearman adds an iron helmet, a trident and a shield with its
  faction's banner; workers' tools and loads, which the server had been sending all along, are finally drawn (the
  renderer had no layers). The debug walker stays bare, so the accepted goldens hold. The style guide
  ([docs/art/style-guide.md](art/style-guide.md)) fixes colours, roles and per-building ranges, and a test holds the
  blueprints to them. Frames from 24 and 64 blocks wait for T30's golden batch.
- **M3 T21 · CMB-03 done, torches.** A right click on an enemy building sends spearmen to burn it: each takes a
  place round it, lights a torch and strikes once a second; wood takes every blow whole, stone about half, so ten
  spearmen burn a house in 13.5 s and a civic centre in about two and a half minutes (the balance sheet's new burn
  table). Flames and smoke show on the walls, and never a fire block: with fire tick on, nothing in the match catches
  while a control fire outside spreads. A burnt house leaves the match and its blocks go.
- **M3 T22 · MATCH-01, scenarios, rules and a first victory.** A match can now be won: under the civic-centre rule a
  faction whose last centre falls, or who resigns, loses, and the last one standing wins the same tick; everyone in
  the match hears it and sees a Victory or Defeat screen with the winner and the time. Rules change only by a
  journaled command (`/strategos match config`), so replays agree. Scenarios live in data: `first_loop` gives each
  side a civic centre, five workers and 300 food (`/strategos match scenario`). No monster spawns inside a match.
  Resigning is a command rather than a control message, so it is journaled too.
- **M3 T23–T24 · UI-11 and UI-12, the minimap and the under-attack alert.** Bottom left, the map as vanilla's maps
  colour it, with every unit and building in its faction's colour and the camera's frame; a click there takes the
  camera to the spot. When something of yours is struck, one alert per attack (not per blow): a bell, "Under
  attack! (J)" and a blinking ring on the minimap; J goes there. Two `Long.MIN_VALUE` "long ago" stamps overflowed in
  `now - then` and hid the image and showed a false alert; caught in a window run and fixed.
- **M3 T25 · MATCH-05, pause and game speed.** In singleplayer, F9 pauses the match (camera, selection and orders
  still work; the orders apply on resume) and `[` / `]` play it at half or one and a half speed through the server's
  tick rate, put back to normal when the match ends.
- **M3 T26–T28 · AI-01, AI-17 and QA-11, the computer opponent; all three done.** A computer player thinks inside
  the core step every second, reads the match through a read-only view and acts only through ordinary commands,
  which the same validators check and the journal records; a think costs at most 5,000 evaluation units (the largest
  seen: 235). The first bot follows `ai/first_loop.json`: workers to 20 on a 3:2 food-to-wood ratio, barracks,
  fields and houses on a build order, spearmen two at a time, and a wave every 3 minutes from 7:30, mustered in view
  and announced 30 s ahead with a raid horn and a countdown for its opponents. Ten seeded bot-versus-bot matches
  run headless in about 10 s from `:core:headlessMatches` and all end with a winner at 15:19–15:34; two of them replay
  in the server to the same hash; the server smoke plays 600 ticks of it; `/strategos skirmish <map> observe
  seed=<n>` opens one to watch, the watcher seated as an observer who sees every faction and commands none.
  Problems met: built houses gave no room and built fields never ripened (completion never called production's
  hook; fixed with a regression test), workers sent to a resource with no nodes left stood idle, the bot ran short
  of wood without a stock-weighted ratio, Brigadier's `word()` refuses `seed=3`, the roster refused observers and
  replication built a faction from the observer's slot -1 (both crashed the test server). Faction 0 wins every seed:
  the west wave arrives sooner and the bot does not defend (STATE item 12).
- **M3 T29 · PERF-06, the first-loop perf gate; PERF-06 and MATCH-05 done.** The first loop as one scene, the
  same in the core and on the server: 20 buildings, 120 workers gathering, 80 spearmen in waves at the fords, three
  barracks always going up. Fifteen paced game minutes on this Mac: A p50 0.27 ms (5), C p95 4.2 ms (23), D p99
  0.04 ms (2), E 3.9 KB/s (100), the save 5 ms (100); the core's cost per unit is half of M1's. Twice the scale holds C
  at 5.3 ms (50), and at 1.5× speed C stays at 4.2 ms (15.3). Placement checks cost about 1 ms a placing tick, the
  writer 0.07 ms a tick at p99, fx 0.04. Problems met: the soak's stuck histogram was sized for the units at its start
  and broke when the waves added more; a construction ring 10 blocks apart ran out of sites by minute 10.
- **M3 T30 · the consent batch, under the owner's word of the day.** One pinned scene, `m3_goldens`: its world
  changes only through commands the server sends at fixed core ticks and freezes at the first tick a condition
  holds (the first crack, the first load on its way home, the first blow, the end), so its nine frames are
  identical run after run. Making it found three things: the rally marker was never drawn (now a flag in the
  owner's colour), placement's ghost follows vanilla's mouse handler, which a scene must set itself, and no scene
  ever told the server its render distance, so the server sent 5 chunks whatever the client drew: that was M2's
  open `pose_high`, and PERF-14's earlier numbers came from a small world. Goldens re-recorded for M3's HUD,
  `art_look` frozen, with and without Sodium. PERF-14 again: everything within budget once the minimap rebuilds
  four chunks a tick. ART-01.5: 200 armoured spearmen cost 1.6 ms with Sodium; on vanilla 8.9 ms, and outlining a
  selected hundred 37 ms more, so vanilla needs a level of detail (M4 T3). Seven cards done on their goldens.
- **M3 T31 · M3's close; M3 Done.** The food criterion of §8.4 measured: nine seeds of ten keep the bot's
  training fed within a minute; on the way the bot's worst bug showed, a placement taking builders off the site
  they were on (fixed, with a test; M4 adds the missing `Build` command). `verify`, `verifySlow`, `verifySoak`
  green; JMH named only `MatchBusBench`, whose untouched code reads 17.7 % slower on this Mac than in M1, so its
  baseline entry was re-taken; the perf GameTests ran again. Health check: four classes over 800 lines (M4 T1).
- **M4's spec**, written as M3 closed (24 tasks, every card specified): resources first (activity tiers, stone,
  deposits, livestock), then the town (slopes, damage stages, repair, protection, the building set, cancel and
  demolish, batches, auto-reseed), the full command card and build menu, save and resume, and the bot's economy.
  Next: M4 T1.

## 2026-10-23 (evening) — M3 spec, T1–T8

- **M3 T8 · ECO-03, felling and the canopy.** A log's worth gathered takes the highest log; the
  canopy thins by vanilla's own distance rule, which the writer's flags keep vanilla from applying
  (ADR-0024, superseding ADR-0021's leaves-at-the-end rule); on ten species' shapes, 2 × 2 trunks
  and leaning acacias included, no leaf vanilla would decay is ever left, and a neighbour's leaves
  stay. A log someone else breaks leaves the tree and credits nobody. Also: the `.gitignore` rule
  `build/` had kept the `core.sim.build` package out of git, so CI failed on T7's second part;
  fixed, and the pitfall is in the knowledge base. Next: T9, gathering.

- **M3 T7 · BLD-01, buildings and blueprints.** Building templates (civic centre, house, barracks)
  with their blueprints in the flattened JSON, so journals and clients carry the shape; three
  placeholders drawn in code from non-flammable blocks and shipped as structure files that read
  back equal; buildings in a store of their own whose handles sit above the units' indices; an
  admin `SpawnBuilding` and `/strategos build place`; footprints blocked by the core, walked round,
  with no page job; buildings fall at 0 HP and give their ground back; `building_state` to each
  player, the owner's fields to the owner only. Next: T8, woodcutting.

- **M3 T6 · ECO-02, resource nodes.** The `resource_yield` data map (logs 20 wood, berry bushes 60
  food; rock and iron ore indexed for M4) gives every block state a material; captures carry them in
  the slice; the core finds trees (logs joined through 26 neighbours) and bushes once every page is
  in, with work slots round each base, and an index answers the nearest node as brute force does.
  The proving ground indexes in 32.8 ms (budget 2 s); its one forest is in the east, so its v2 adds a
  western one. Next: T7, buildings and blueprints.

- **M3 T5 · the core's own terrain edits** (for ECO-03 and BLD-01). The core records the voxels it
  changes and the footprint columns it blocks, and rebuilds those pages itself from their last
  slices every `pageK` ticks; a capture from the adapter lays the writer's waiting writes over the
  world and names its tick, so edits it already holds are forgotten and the rest stay applied.
  Measured: a rebuild costs 0.31 ms, most of it the grid's publication, hence one publication every
  4 ticks. `jmhCompare` is red, mostly from this Mac's state (STATE item 11). Next: T6, nodes.

- **M3 T4 · ECO-01, resources and the treasury.** Resources are match rules copied from
  `strategos/resources/*.json` when a match is created; amounts in thousandths; each faction's
  stock with granted, gathered, spent and refunded counters, balanced by the core itself every step;
  an admin `Grant`; refusals for want of resources name what is missing; `faction_state` to each
  seated player of the faction when it changes. 200 seeded streams balance; the GameTest shows a
  faction's state never reaches the other. ECO-01 stays in progress until the first paying commands
  (T11, T14). Next: T5, the core's own terrain edits.

- **M3 T3 · UNIT-04, the worker.** 50 hit points, 60 food, 10 s, `+Gatherer +Builder`; the
  spearman's cost derives from it (60 food, 15 s) plus 40 wood. Gathering and building are class
  tokens through the modifier pipeline, so citizen-soldiers stay a data change (D-02). A worker hit
  while idle runs 8 blocks from the blow (`OrderKind.FLEE`). The template set's SHA changed, no
  golden journal did. Next: T4, the treasury.

- **M3 T2 · DATA-04, the balance sheet** ([balance/sheet.md](balance/sheet.md)).
  - **Results:** relationships are `$derive` values in the templates (`from`, `path`, `factor`,
    `offset`, `round`, with a note), evaluated exactly after flattening for each concrete template,
    so one in an abstract parent derives in every child; `$override` with a reason is the only way
    past one. Markers never reach a set, so journals and clients see numbers as before. The sheet
    lists every number of every concrete template with its source (the template that sets it, the
    relationship, an override, or the core's default) and its provenance note, the overrides, the
    resource sinks and the Normal opening's targets (first house 1:30, barracks 4:00, first wave
    8:00, a match within 30:00). `BalanceSheetTest` (6) fails while `docs/balance/` is stale.
  - **First relationships:** a spearman's pierce is its hack, its pierce resistance its hack
    resistance; the set's SHA and the golden journals did not change.
  - **Next:** T3, the worker.

- **M3 T1 · health check.** `HfsmTransitionsTest` split in two (82 cases as before), the perf
  suite's shared verdict code moved to `PerfVerdicts` (test names kept), `RtsMode`'s orders moved
  to `RtsOrders`; `rts_select` and `rts_first_person` pass on CI's Linux route with it.

- **The M3 spec** ([milestones/M3-first-loop.md](milestones/M3-first-loop.md)), at the owner's word
  «начнем м3 пока без окон».
  - **Results:** 27 cards specified in 31 tasks over four slices; the critical path DATA-04 → UNIT-04
    → ECO-05 → ECO-09 → AI-17 → QA-11. Twenty differences resolved while specifying (§1.6), the main
    ones: the core learns materials from a sparse list in each captured page; buildings are entities
    in the one `EntityStore`, nodes have a store of their own; the core edits its own terrain and
    rebuilds its pages, and a later capture is the world plus the writer's pending writes, so only
    newer edits are re-applied; leaves thin by vanilla's distance rule (ADR-0024 to come); "wooden"
    buildings are a template value, since palettes stay non-flammable.
  - **Windows:** none from now; L4 checks go to CI's Linux route, macOS goldens and the looks to
    the consent batch (T30).
  - **Also:** `tools/roadmap.py` no longer counts a reserve card as holding its milestone open, so
    the summary names M3 as current, not M1.
  - **Next:** T1, the health check from M2's close.

## 2026-10-22 — M1 start, T1, T2, T11, T3, T4, T5, T6, T7, T8, T19, T28, T9, T12, T10, T13, T14, T15.1, T15.2, T21, T17, T18, T25, T20, T23, T22, T24, T16, T26; M2 spec, M2 T1, T3, T5, T11, T13, T9, T21, T8, T6, T19, T2, T4, T14, T10 (part), T7, T10, T17, T18, T15, T16, T20; M1 T27, T29; M2 T23

- **The owner's decisions of 2026-10-23 · M1 T29 · M1 and M2 Done.**
  - **Results:** «Давай примем все решения что ты рекомендуешь и начнем м3 пока без окон»: the JMH
    baseline is a full run of 18 benchmarks; `JmhGate.EVENT_BYTES` gives `OrcaBench` 16 B a step for
    the stuck ladder's messages (an allocation-free bus is a known follow-up, as the owner said);
    gates `a,c,d,e,g` by default, which makes the block writer's limit a gate; PERF-14's baselines
    approved, card done; every golden approved but `pose_high`. T29: `Footing`, the body standing on
    the highest surface under its footprint within a step, three `MotionSystemTest` cases, the
    golden journals rebaselined (only `crossing_synthetic` changed).
  - **Measured:** `MotionBench` 272 µs and `OrcaBench` 466 µs with T29 (baseline 262 and 453);
    `pose_traces` 0 on every surface; 153 GameTests.
  - **Problems:** the camera tilt I had suggested for the top pose's world edge would also have hidden
    the far markers, which need the view to reach 160 blocks; the edge more likely comes from the
    scene's fresh flat world still generating chunks. The tilt was written and taken out again;
    `pose_high` waits for a window. `MotionSystem` passed 800 lines with T29: the footing moved out.
  - **Next:** the M3 spec, then M3's tasks without windows.

- **M1 T27 (part) · M1's close** — all but the movement benchmarks.
  - **Results:** five crowd-soak runs of one commit and the gate decision (`d` gates now; `c` and
    `e` proposed); `-Pcompat.server` with every GameTest; schema 2 released with the `match_v2`
    fixtures (JSON and NBT, the same match, the same hash) in `released-fixtures.txt`; M1 spec §10.1
    and D rows 168–169; 05-testing.md and 02-tooling.md; `jmhCompare` fails on a missing
    benchmark; the skill runs `jmhCompare` on changes to the core's step or saves.
  - **Measured:** the soak, five runs: A p50 1.75–1.90 ms, B 2.6–4.5, C 6.9–9.3, D 0.36–0.40 ms,
    E 7.1–10.3 KB/s; stress C 9.3 ms; the melee soak again 28,082 hits and 953 deaths (the same
    run); 153 GameTests with Lithium 0.15.4, ModernFix 5.27.26 and FerriteCore 7.0.3 in 27 s;
    `verify` 50 s, `verifySlow` 2 min 39 s, the perf batch 22.5 min.
  - **Problems:** `jmhCompare` red since M1: `MovementBench.step600` 14.1 → 22.3 µs and
    `SnapshotCodecBench.encode500` 220 → 285 µs against M0's baseline, grown with M1's features
    (measured at four commits: 21.3 and 275 already at M1 T26); a new baseline proposed.
    `MotionBench` and `OrcaBench` had not run since M1 T22 (their set-up waited four ticks for paths
    the admission window spreads over eight, and JMH skips a benchmark whose set-up throws). Running
    again, they measured crowds at the stuck ladder's last rungs, avoidance off; putting the units
    back now restarts their ladder: `MotionBench` 255 µs (T21 340), `OrcaBench` 450 µs (T21 577) and
    7.3 B a step, the ladder's `Stuck` messages, against 6.3 allowed. Recorded in the knowledge base.
  - **Next:** the movement benchmarks, then M1 is Done; M2 T23.

- **M2 T20 · First-person orders** — CAM-07 done (its inspect panel for the owner's look).
  - **Results:** the `LeaderUpdate` input (where each first-person commander stands, every tick,
    journaled), the `Follow` command and rule, the FOLLOW states with `Following`; `CrosshairPick`;
    G attacks the enemy in view, R follows, the inspect panel by the crosshair. Tests: `FollowTest`
    (2), `CrosshairPickTest` (2), an `OrderIntentTest`, 18 more rows of UNIT-02.1's table,
    `firstpersontests.followers_keep_places_behind_a_walking_player`, and `rts_first_person`'s new
    phases on this Mac.
  - **Problems:** the scenario's first G on an enemy sent a Move: an own unit stood in the line of
    sight, which the crosshair rightly picked; the scene now aims at an enemy the crosshair really
    picks. The latch walk-back would have replaced a waiting follower's order; it now walks back
    only units without one.
  - **Next:** M1 T27 (close), then M2's consent batch (T22, the owner's) and close (T23).

- **M2 T15 and T16 · Melee, attack and attack-move** — CMB-02 done, ORD-04 done, CMB-01 done (its
  unit-on-unit half).
  - **Results:** the COMBAT subtree (approaching, attacking, chasing; finding a new target as a
    step) and walking and fighting in `UnitAi`; `Melee` and `Engagement` (places round a target);
    the order kinds ATTACK, ATTACK_MOVE and ENGAGE, the target in the order queue, saved and hashed
    only when set; `Attacked`, `UnitStruck`, `PlaceMoved`; the melee and vision core paths; the
    spearman; the `Attack` and `AttackMove` commands and rules; the client's right click on an
    enemy, Z for attack-move, H for stop, coloured markers. Tests: `MeleeTest` (7), 43 rows of
    UNIT-02.1's table, `OrderIntentTest`, codec tests, two GameTests whose journals replay in L1 to
    the live hash, `perftests.melee_soak_200`, and `rts_select`'s new phases.
  - **Measured:** the melee soak, 2 × 100 spearmen at the fords for 6,000 paced ticks: 10 waves,
    28,082 hits, 953 deaths; A p50 0.79 ms (p99 1.97), B p95 1.95 ms, C p95 6.07 ms, all within
    their budgets. A spearman kills another in 29 hits.
  - **Problems:** a reach of 1.2 failed at 1.2000000000000002 (rounding: compared with 1e-9 now);
    places were picked from the units near the target only, so ten attackers on their way all took
    the same one; the enemy scan read a unit killed since the grid's last rebuild; the journal
    reader refused M1's journals once the catalogue grew (it now reads any journal whose kinds keep
    their numbers); UNIT-02.1's table wanted a row per declared transition, so the tree declares
    only the transitions it makes; a GameTest name from `meleeSoak2x100` is `melee_soak_2x_100`.
  - **Next:** T20, first-person orders (CAM-07), then M1 T27 and M2's close.

- **M2 T18 · Sounds** — AUD-01 done (its checklist the owner's).
  - **Results:** core `Fx` and `FxKind` with their codec, `Sounds` and `SoundBudget`
    (`core.client.audio`); the mod's `fx` payload, `FxSender` (a hit or death once per unit per tick,
    to the body's trackers), `FxPlayer` (`playLocalSound`, volume raised for the RTS camera, six a
    tick per kind), acknowledgements from `feedback`; silent bodies. Tests: `FxMappingTest` (3), a
    codec test, `combattests.no_server_sounds`, `nettests.fx_audience`, and sound counts in two
    scenarios.
  - **Measured:** 6–7 bytes an event; five hits, five sounds; one order, one acknowledgement.
  - **Problems:** two seated players cannot share a slot; the far one sits in the other faction. The
    first `no_server_sounds` passed without `isSilent` too, since no tested vanilla path sounded; it
    now makes the bodies call `playSound` and `makeSound`, and fails without it. The architecture
    said `AtEntity` would catch a body's sound; `Entity#playSound` posts `AtPosition`. Corrected, and
    recorded in the knowledge base.
  - **Next:** T15, melee (CMB-02) and its soak.

- **M2 T17 · Health bars** — CMB-06 done (its goldens proposed).
  - **Results:** core `HealthBars` (which units get a bar, where, how wide, what colour) with
    `HealthBarsTest` (2) and `HealthBarBench`; the mod's `HealthBarOverlay` at `AFTER_PARTICLES`,
    hidden with F1; `rts_goldens` hurts five units before its shots, so every frame has bars at its
    height; `rts_frame` times the bars' pass.
  - **Measured:** extraction of 300 units 0.92 µs (card: under 0.5 ms); PERF-14 with bars over
    the selected hundred: frame p50 2.70 ms (1.86 with Sodium), our drawing 0.82 ms (0.87), of which
    the bars 0.024 ms (0.011); budgets 16.7 and 3 ms.
  - **Problems:** the fill was nudged along the camera's left × up, which is its look direction, so
    it sat behind its back and the depth test hid it; it goes against the look now. Recorded in the
    knowledge base.
  - **Next:** T18, the `fx` payload and sounds (AUD-01).

- **M2 T10 · Replication tiers 2 and 3** — NET-08 done; UNIT-03 done (T7).
  - **Then:** `unit_hud` (core `HudMemory`, 5 Hz, changes only, per player), `ui_query` and
    `unit_detail` (10 Hz, own units only), the client model's hit points and details, the HUD's
    query on a selection change; `HudAndDetailTest` (3) and two GameTests. The test visibility rule
    is per match now: two tests in one batch overwrote each other's.

- **M2 T10 (part) · Summaries and far markers** — NET-08 in progress; UNIT-03 done (T7).
  - **Results:** core `UnitSummary` and its codec, `ReplicationService` with `Visibility`,
    `ClientMatchModel`; the mod's `unit_summary` payload and `Replication` sender at 2 Hz;
    `FarMarkers`; the scenario `far_markers`; tests in L1 (5) and L3 (1).
  - **Measured:** 6.0 bytes a unit; four frames in 2 s; on screen 5 bodies and 12 markers for the
    17 units in view.
  - **Problems:** ArchUnit's B2 wanted `@CoreApi` on the replication types; the scene's first unit
    count was off by six; in a 512² or 384² space the integrated server's stop never finished its
    chunk unloading (a thread dump: the server thread in `ChunkMap#processUnloads`, G1 busy), not
    found yet, 256² works.
  - **Next:** `ui_query`, `unit_detail` and `unit_hud`.

- **M2 T14 · Damage model** — CMB-01 in progress (its unit-on-unit check with T15).
  - **Results:** `sim.combat` (damage packets, the formula, damage taken per unit, the COMBAT
    phase's system), the core paths for health and resistances, `UnitHurt`, `UnitDied`, the notice
    `UNIT_LOST`, `MatchState#removeUnit`; the bodies' flash and death; tests in L1 (10) and L3 (2,
    plus a rewritten M0 test).
  - **Measured:** the golden journals keep their hashes; 935 core tests and every GameTest green.
  - **Problems:** M1's `ExternalDamageTest` asserted that damage changed nothing, and M0's
    `vanilla_kill_ignored` that `/kill` was ignored; both now check the opposite. A notice reaches a
    mock player only after the gateway's flush at the tick's end. The smoke's place reach failed
    again (2.53 of 2.5), now 3.0. `StatService` already had a field named `classes`.
  - **Next:** CMB-02, melee and its soak.

- **M2 T2 · Health check** — no card.
  - **Results:** `StrategosCommands` split into the root and five subtree classes, the test kit's
    `Scenarios` into its facade and three classes by area; the largest file is now 311 lines.
    CAM-02 closed as well (T4): its pose goldens are proposed.
  - **Problems:** none; the formatter dropped the imports each part did not use.
  - **Next:** combat, headless: CMB-01.

- **M2 T19 · First person and back** — CAM-05 done; UI-04 done (T12).
  - **Results:** core `ModeSwitch`, the payload `mode_switch`, `CommanderService#switchMode` (rate,
    cooldown, drop point, applied at the tick's start, the observer kept inside the space),
    `ObserverRules`, the client's switch (V, F6, G and its game mode watched), `firstpersontests`
    (3), the scenario `rts_first_person`; the HUD now hides with F1.
  - **Measured:** a column of ten through a one-block gap: 113 ticks with the observer in it, 116
    without; on screen to first person in a tick and back in 2 ticks, selection and group 1 kept.
  - **Problems:** a heightmap put every column's top above a GameTest arena's barrier roof, so the
    drop point scans the space's band; the batch's tests share the service's counters, so refusals
    are counted per player; in the full run the test's body came later than alone; the engine
    inventory test asked for the new payload, key and events in 04 §2.5.
  - **Next:** CI's frames for the overlay again; then T20 (CAM-07) or the headless tasks.

- **M2 T6 · HUD framework** — UI-02 done.
  - **Results:** `core.client.hud` (`HudLayout`, `HudRect`, `HudTheme`, `SelectionSummary`,
    `GroupBar`), `mod.client.hud.RtsHud` (three GUI layers, the vanilla survival layers cancelled
    in RTS mode, view-models once a tick, its own timers), the hover tooltip, the units' names in
    the language file; `HudLayoutTest` (5), `HudViewModelTest` (3), `HudBench`; the HUD in
    `rts_goldens` and PERF-14.
  - **Measured:** `HudBench` 1.47 µs for 200 units; on screen 0.028 ms a frame and 0.042 ms a tick;
    PERF-14 with the HUD still within every budget (vanilla 2.56 / 6.11 ms a frame).
  - **Problems:** ArchUnit's B8 caught a static array of colours and a static set of layer ids;
    a template's name is a translation key; the tooltip never saw a cursor moved with GLFW, so it
    follows the RTS screen's `mouseMoved`.
  - **Next:** CI's Linux frames of the HUD, then the headless tasks: T2's split, combat.

- **M2 T8 · Scenario diff and goldens** — QA-18 done; M2 T22 early: M1's QA-19.4 and PATH-10.3,
  the `-Pcompat` pass.
  - **Results:** `scenarioDiff` after every scenario run (frames shrunk to 640 across, normalised
    mean squared error outside masks, threshold 1e-5) and its selftest; `approveGoldens`; the
    scenes `rts_goldens` and `overlay_goldens`; goldens proposed for macOS and linux-llvmpipe; the
    CI job's altered-golden check; the procedure in `mod/src/devtools/README.md`. The spike `qa19`
    with its client scenario.
  - **Measured:** three Mac runs and two CI runs of `rts_goldens` identical to the pixel; an
    inverted square 3.2e-3 to 3.7e-3; the outline 1.3e-4 of its frame; the overlay's three runs
    within 1.7e-8. QA-19.4: JFR 719,780 bytes against the encoder's 719,736, 0.006 %.
  - **Problems:** on llvmpipe a shot is taken frames after it is asked for, so the scene had moved
    on (the outline gone, the turn half done), which first looked like llvmpipe not drawing the
    outline; the scene now waits for each shot. Frozen bodies still swung their arms by their
    age, which differs per run, and stood mid-interpolation; they are pinned. Sodium's frames
    differ from vanilla's by 1.2e-5, so a Sodium run is its own platform. Two dispatches of one
    workflow cancelled each other; the group now includes the scenario. The JFR dump holds other
    events, filtered by type. At the top height the view shows the loaded world's edge (for the
    owner).
  - **Next:** the owner's approval of the goldens; then UI-02, the HUD, while the Mac is lent.

- **M2 T21 · Client frame gate** — PERF-14 in progress (the HUD's re-run and the owner's approval
  open).
  - **Results:** the scenario `rts_frame` (2 × 100 walking units in the RTS view at render distance
    16, the own hundred outlined, a marker), the budgets checked in the scenario, the archive
    `perf/client/m4pro.json`, `-Pscenario.jfr` for scenario runs; the runner's tick listeners now
    run first and last on the bus, so the client tick timer spans every mod's work.
  - **Measured (medians of 3 runs):** vanilla frame 2.59 / 5.73 ms (p50 / p99), units 1.36 ms, our
    drawing 0.53 ms, client tick 0.80 / 0.92 ms; Sodium and Iris 1.56 / 4.40, 0.32, 0.60, 0.81 /
    1.01 ms.
  - **Problems:** the first runs failed the client tick at 2.0–2.5 ms: with no frame limit vanilla's
    animated-texture upload in the tick waits for the GPU (JFR's native samples), so the tick is
    timed at vanilla's 120 frames a second. A tick with no units ran longer than with them under the
    compat set, so it is no baseline. The real OS cursor's edge pan moved the camera off the armies
    in one run; the scene now holds the cursor mid-window and fails if the camera moves. JFR's JSON
    export of a 1 ms sampling run was 4.6 GB; the recording is read with `jdk.jfr.consumer` instead.
    `runServerSmoke` failed once on a unit 3.1 blocks from its place: the smoke kept each unit's
    first place, while M1's place trading changes it; it now follows the orders (M2 §1.6 row 31).
  - **Next:** the rest of today's window work (QA-18's goldens), then the headless tasks.

- **M2 T9 · Commander body, jumps, chunk-sent re-pair** — CAM-03 done.
  - **Results:** `mod.server.commander.CommanderService` (enter, leave, jumps at the tick's start,
    the re-pair after `ChunkWatchEvent.Sent`), the payload `camera_jump` (core `CameraJump`), the
    registry's unseat hook; the client enters RTS mode on its seat and centres far by a jump.
    Tests: `cameratests` (4), `perftests.commander_pan_move_cost`, a rig test; `rts_select` jumps.
  - **Measured:** 20 position packets for 20 jumps in 12,000 ticks of panning; pairings within a tick
    of their chunks; `ChunkMap#move` 0.10 ms at p99 with 600 units.
  - **Problems:** the first tests asked the fixture for spaces beyond their structure (refused) and
    beyond 512 blocks; a match without a map holds no tickets, so the units' chunks needed the
    test's own; a mock's first move from where the seat put it was 22 blocks, a snap-back; a player
    name of 17 characters. The re-pair test was checked by switching the re-pair off: it fails.
  - **Next:** combat (CMB-01, CMB-02, ORD-04), headless.

- **M2 T13 · Order feedback and destination preview** — UI-05 done.
  - **Results:** `core.client.order` (`OrderIntents`, `SlotPreview` on `SlotLayout`), the right
    button previews on press and orders on release, Move commands from the RTS screen, forced dust
    for places and markers. Tests: `OrderIntentTest`, `SlotPreviewParityTest` (2); `rts_select` now
    orders 150 units and queues a second order, green on the owner's Mac.
  - **Problems:** the scenario's second press of 1 within 300 ms was a double tap, as designed, and
    centred instead of recalling; the preview follows the OS cursor, which the scenario now moves;
    the first order point lay beyond the window's top; plain particles more than 32 blocks from the
    camera are never made, so they are forced.
  - **Next:** CAM-03, the commander's server side, then combat.

- **M2 T7, T11, T12 · Selection, control groups, the outline** — UI-03 done; UI-04, UNIT-03 in
  progress.
  - **Results:** `core.client.select` (`Selection`, `ControlGroups`, `Seen`), `CameraRig#panTo`; the
    body's client glow and faction colour, a 192-block render distance, no name tags; the RTS screen
    selects, boxes, takes a type and keeps groups; the scenario `rts_select`. Tests: 9 new in L1,
    `bodytests.no_unit_on_a_team`, `rts_select` green on the owner's Mac.
  - **Problems:** the first `rts_select` looked for an enemy in the window's middle that was not
    there, and its exception killed the client; scenario steps now fail into the result. Name tags
    over every unit (vanilla shows them within 64 blocks). The outline effect darkens the faction
    blue.
  - **Next:** orders from the RTS screen and the destination preview (UI-05), then CAM-03.

- **M2 T3–T5 · Input layer, camera rig, RtsScreen and picking** — UI-01 and CAM-04 done, CAM-02 in
  progress.
  - **Results:** `core.client.input` (actions, contexts, bindings, `ActionMap`, `InputState` with
    gestures, `ScreenKeys`), `core.client.camera` (`CameraRig`, its eye capped at 5 blocks a tick),
    `core.client.pick` (`Picking`, `Mat4`, `View`); `mod.client.rts` (`RtsKeys` in an RTS-only
    conflict context, `RtsMode`, `RtsScreen`); `strategos-client.toml`; the scenario
    `rts_basics`. Tests: 20 new in L1; `rts_basics` twice on the owner's Mac, all checks green.
  - **Problems:** NeoForge's `UNIVERSAL` context conflicts with everything, so vanilla's universal
    keys (Q, E, the digits) rule out the classic rotate keys and make the control groups fixed for
    now (spec §1.6 rows 11–12). A frame-rate test of a mouse drag cannot be exact, since a drag lands
    in the tick of its frame; the rig's linear scaling of a step overshot the 5-block cap on
    rotations, now bisected. ErrorProne refused reference comparisons and a static assignment in
    the client's constructor.
  - **Next:** M2's selection and the unit renderer while the Mac is lent, then M1 T27.

- **M2 spec, T1 · Spike S9, the commander camera** — CAM-01 done; ADR-0017 Accepted.
  - **Results:** the M2 spec (`docs/milestones/M2-command.md`, 23 tasks, the 20 cards
    `specified`). S9: `S9Camera` (spike server: a 384² match, 1,000 walkers, a mock commander at 8
    blocks a tick), `S9CameraScenario` (client: picking, pans, jumps taken over), the scenario
    runner joins a server when a scenario names one, `LogCapture.containing`. Four runs on the
    owner's Mac with its window, the last vanilla and two with `-Pcompat` reported.
  - **Measured:** no snap-back at 10–100 blocks a second, none at jumps; coverage 0.30 s after
    300-block jumps, every body in range paired; picks 20 of 20 exact on a 2× framebuffer, gold in
    every sampled pixel; `ChunkMap#move` 0.19–0.22 ms at p99 per commander. Under Iris and Sodium
    8 blocks a tick snapped back 89 and 4 of 200 packets.
  - **Problems:** jumps teleported in `ServerTickEvent.Post` drew 2–3 "moved too quickly" each,
    since the client's answer is measured against the tick's old first good position; in `Pre`
    none. The harness's render distance of 5 limited tracking to 80 blocks; the client sets 10.
    The client read the floor from a heightmap it does not have and aimed four blocks into the
    ground. The mock's turn moved 30, then 8 + 8 blocks in one packet. Gradle killed the client at
    its 5-minute task timeout; it now follows `-Pscenario.timeoutSeconds`.
  - **Next:** M1 T27 and M2's tasks; L4 items while the Mac is lent.

- **M1 T26 · Crowd soak and the M1 perf gate** — PERF-05 done.
  - **Results:** `CrowdSoak` (gametest) drives the soak on the imported proving ground with
    `SoakOrders` (test kit) from `seeds/soak.txt`; `perftests.crowd_soak_600` and
    `perftests.stress_1200` in `verifyPerf`, paced by `TickPacer`; `maptests.crowd_soak_orders` in
    `verifySlow`; `SoakSeedReplayTest` (L1); `BetweenTicks` adds our post-tick work and payload
    handlers to budget C; `runGameTestPerf` gets 40 minutes and `-Pperf.filter`, CI's nightly run
    shortens the soak to 2,400 ticks. `verify verifySlow verifySoak` green.
  - **Measured:** the soak: A 1.6 / 3.1 ms, B 4.7, C 7.3, D 0.34 ms, E 3.3 KB/s, G 2.9 MB; 18,437
    unit orders, none failed, no nudge, at most 214 ticks without progress. Stress at 1,200: C p95
    9.4 ms. Three valid repeat runs: C, D and E vary by at most 4.3 %, B by 17 % with its baseline.
  - **Problems:** unpaced, the GameTest server gave the path workers no time and budget D read
    6.0 ms at p99; paced in `ServerTickEvent.Post`, after the tick's time is stored, it reads 0.34.
    Our own post-tick work runs after that point too and was outside budget C. Spawns above 300 are
    refused. Bodies wait for their chunks' entities in wall time, not ticks. A compile of the next
    task's code during the repeat runs broke two of the five: gates `b`–`e` stay report-only until
    T27's runs (D row 166).
  - **Next:** M2 T1 (S9) on the Mac while it is lent; M1 T27 headless after.

- **M1 T16 · Content loading, client sync and spike S12** — DATA-03 done; ADR-0012 confirmed.
  - **Results:** `TemplateReloadListener` reads `data/*/strategos/templates/**.json` off the main
    thread and hands the files whose conditions hold to `StrategosServer#loadTemplates`, which
    compiles them against the session's append-only `TemplateIdTable`, lints them (`TemplateLint`:
    entity type, model, skin) and, when nothing is wrong and no running match loses a live unit's
    template, installs the set and queues a journaled `ContentSwap` in every match; the core swaps
    stats, spatial classes and templates at the tick boundary. `template_set` (the set at its net
    indices and the id table, ≤ 256 KB) goes to each player at `OnDatapackSyncEvent`, at once; the
    client stores it and answers `template_ack` with its SHA-256, a mismatch resent at most every 20
    ticks. `/strategos templates reload|errors|dump`. Tests: `TemplateIdTableTest` (3),
    `TemplateLintTest`, `ContentSwapReplayTest` (2), `BundledTemplatesTest` (2),
    `TemplateSetPayloadSizeTest`, `contenttests.*` (3, each alone in its batch),
    `nettests.template_set_before_pairing`, `nettests.template_hash_mismatch_resends` (135
    GameTests, 8 slow); the engine-surface inventory probes reload listeners now;
    `verify verifySlow verifySoak` 2 min 48 s.
  - **Measured (S12, two runs):** `/reload` 0.26–0.33 s end to end with 20 test templates (two
    levels of inheritance, four mixins), the templates' own work 1.4–2.3 ms of it; each of 12
    planted errors reported at its file and JSON pointer, and no other.
  - **Problems:** the startup reload applies before `StrategosServer` exists, so the server reads
    the packs itself at its start (D row 154). S12's packs cannot live in the gametest resources,
    which every dev run loads as part of the mod; they are world packs of the spike's game
    directory (D row 159). A mock viewer joining beside standing bodies was never paired with
    them: their chunks were pending at its join, and in 1.21.1 sending a chunk pairs nothing, only
    the client's next position packet does; `MockViewer#moved` sends one (D row 160). The lint's
    two static lists broke rule B8, and an M0 check that a player gets no payload of ours before
    NET-01 now has to let the template set through.
  - **Next:** T26 (crowd soak and the M1 perf gate), then T27 (M1 close) and M2.

- **M1 T24 · Shared group path** — PATH-09 done.
  - **Results:** a group order of eight or more long moves makes one request (`GroupJob`): one
    search from the members' centroid to the place nearest their places' centroid, and in the same
    job every member's path, joined by line of walk or a search of at most 2,000 expansions,
    following the group's path in lanes at its place's offset (closing up to half and a quarter in
    narrow ways), leaving for its place 8 blocks from the goal. Members in a crowd trade places, and
    pass an intermediate waypoint within 2 blocks after 10 ticks without progress. Tests:
    `GroupPathTest` (7), `maptests.two_hundred_cross`, `perftests.group_paths_budget_d`;
    `group_of_50_slots` and `head_on_gap` re-recorded (130 GameTests, 8 slow);
    `verify verifySlow verifySoak` 2 min 33 s; the perf batch passes.
  - **Measured:** 150 units, 1 request where one by one makes 150. 200 across the proving ground:
    the slowest in 1.21 times its ideal time, at most 57 ticks without progress, rung 1 only (32).
    600 units in four groups: 0.49 ms at p99 on the main thread, 10 requests, 14 joins searched.
  - **Problems:** 200 units arriving at once at a 15 by 14 formation left a unit 133 ticks without
    progress: the crowd pushed members past their places and they could not get back. A wider
    arrival radius broke ORD-03.2 for fifty; trading places fixed it (D row 151), after three bugs
    found by tracing one unit: the partner kept walking its old path to the place it gave, the
    trader's aim still pointed at the old place so a partner touching it settled there, and a
    partner whose step this tick was already planned toward the given place took it. Lanes
    collapsed onto one corner point at walls; half and quarter offsets close them up instead. The
    test kit's 400-tick stuck invariant predates the ladder's 600 (D row 152).
  - **Next:** T16 (content loading, client sync, spike S12).

- **M1 T22 · Worker pool, ADAPTIVE delivery and spike S7** — PATH-16 done; ADR-0015 Accepted.
  - **Results:** `PooledJobExecutor` (`strategos-path-N` daemons) and `PathThreads` (the setting,
    or `clamp(cores / 3, 1, 4)` integrated and `clamp(cores / 2 - 1, 1, 4)` dedicated) in
    `mod/server/jobs`; requests wait for admission within W, `BUSY` past 2,048 outstanding with a
    retry 10 ticks later, `ADAPTIVE` delivery from a journaled `JobDelivery` (input kind 3) with a
    join 8 ticks after due; the admission queue is saved and hashed while it holds a request.
    Tests: `ThreadCountHashTest` (4), `AdmissionTest` (2), the canary on 0, 1 and 4 threads,
    `PathThreadsTest` (4), `pathtests.save_quiesces_and_continues`, `perftests.path_budget_d`;
    `head_on_gap` re-recorded (130 GameTests); `verify verifySlow verifySoak` 1 min 48 s.
  - **Measured (S7, 34 configurations):** with any worker the main thread's path work is at most
    0.56 ms at p99 (slow-host proxy) and `STRICT`'s join at most 0.03 ms; inline it is 34 ms. A
    100-unit order behind 200 requests waits 30 ticks at W = 200,000 and 4 at 1,600,000, now the
    default; `k` stays 2, `STRICT` is live everywhere. The perf test: 0.26 ms at p99, 4 ticks.
  - **Problems:** the first S7 run stepped ticks back to back, so the workers had no time between
    them and the main thread joined half the jobs unfinished; ticks are paced 50 ms now (D row
    146). `perf.fakeForeignLoad` only fakes a measured number, so the slow-host proxy loads the
    host with 24 busy threads. The perf test's first run in a cold JVM joined 17 unfinished jobs
    (11.6 ms on one tick); it warms up twice and pools ten runs. The save test first had 24 units,
    which the new W admits in one tick, so none waited at the save; it has 96.
  - **Next:** T24 (shared group path).

- **M1 T23 · Stuck ladder** — PATH-07 done.
  - **Results:** `core/sim/move/StuckLadder` acts on the stuck monitor's count: at 40 ticks a new
    path, at 100 a walk of up to 40 ticks to the nearest free spot within 3 columns, at 200 a
    60-tick walk with avoidance off, at 400 a nudge of up to 4 blocks along the path to the first
    free column, at 600 a failed order and a STUCK notice. Every rung is posted as `Stuck` and
    counted per match (`MatchQueries.ladderRungs()`); each unit's rung is on the overlay's markers;
    the detour and the ghost walk are saved and hashed only while set; `core/sim/nav/Spiral` is
    shared with slot snapping. The monitor's count now goes on through a new route and restarts
    with a new order. Tests: `StuckLadderTest` (5), `SpiralTest` (2),
    `pathtests.boxed_in_frees_or_fails`; `head_on_gap` re-recorded (129 GameTests);
    `verify verifySlow verifySoak` 1 min 54 s.
  - **Measured:** in `head_on_gap` 15 units reach the first rung and one the second, none higher;
    a unit walled in by eight units held still walks out at the third rung.
  - **Problems:** the monitor restarted its count at every new aim, so the first rung's new path
    would have kept a stuck unit on that rung for ever; a new route is no progress now, passing a
    waypoint is (D row 138). A box of terrain ends a move with no path rather than failing it, and
    units are no wall to a walk with avoidance off, so the L1 test's unit "with no exit" is one
    held at walk speed 0 (D row 141). The GameTest's pen first stood two columns ahead of the unit,
    which walked into its walls before their pages were rebuilt; it stands five ahead now. The
    first full gate failed the server smoke: a group member 2.55 blocks from the target against a
    2.5 check. The smoke's match seed is random; its scenario over 400 seeds in L1 fails the same
    10 seeds at the same points before T23 as after it, so since T20 the check was tighter than the
    rules (1.5 blocks of a member's place, which can be 2.1 from the target). It now measures each
    unit against its own place, within 2.5.
  - **Next:** T22 (worker pool, ADAPTIVE delivery, spike S7).

- **M1 T20 · Group destination slots** — ORD-03 done.
  - **Results:** `core/shared/SlotLayout` (rows across the facing, 4 radii apart, centred, inside
    the match) and `core/sim/order/SlotPlanner` (snapped in a spiral to the target's component,
    assigned column by column, front places first), wired into the Move rule for several units;
    group members arrive within 1.5 blocks of their places when stuck; standing units part only to
    0.6 and avoid walkers' steps rather than velocities. Tests: `SlotLayoutTest`, `SlotSnapTest`
    (fifty from sixteen spawns), `ordertests.fifty_settle_in_slots`, the `group_of_50_slots`
    golden (128 GameTests); `verify verifySlow verifySoak` 2 min 3 s.
  - **Measured:** fifty settle in 174–236 ticks across sixteen spawns (one unit alone: about 146);
    `maptests.fifty_units_one_by_one` 1.04 times the ideal time, at most 24 ticks without progress;
    `OrcaBench.step600` 583 µs.
  - **Problems:** the spec's spacing (2 radii and 0.1) walled members out of places the first
    arrivals surrounded; 4 radii and 0.1 leave room to pass (D row 132). The spec's single sort
    crossed ways inside columns; filling by rows and swapping crossing ways each walled a member out,
    so places fill column by column, front first (D row 134). Settled members a little off their
    places pushed each other round for ever, and a standing crowd never made way for a walker that
    had stalled, because it avoided the walker's velocity, zero: standing units now part only to
    0.6 and avoid the walker's step (D row 136, pet-projects knowledge base). Places beyond the
    edge of a match without terrain sent `canary`'s units out of its space; they are drawn inside.

- **Fix after CI (T21's avoidance)** — CI's `verifySlow` failed `maptests.fifty_units_one_by_one`
  from T17's push on: a walker stuck for 100 ticks among the idle units at the proving ground's
  west start, counting on them to make way for half while they plan only every 4 ticks. A walking
  unit now takes the whole of the avoidance of a unit that is not walking (spec §1.6 D row 131);
  the slowest of the fifty takes 1.09 times its ideal time. The local gate had run `verify` only;
  the skill now runs CI's `verify verifySlow verifySoak` before pushing movement changes.

- **M1 T25 · Movement debug overlay and dev payloads** — PATH-10 done; its overlay goldens wait for
  M2's consent batch, as planned.
  - **Results:** `core/protocol/{DebugLayer, DebugSubscribe, DebugFeedMsg}` with exact sizes; the
    optional payloads `debug_subscribe` and `debug_feed`; `mod/server/debug/{DebugFeed, DebugFrames,
    PerfDump}` (operators only, per layer at 2–10 Hz); `/strategos perf start|stop|dump` and
    `/strategos debug subscribe`; `mod/client/debug/{DebugOverlayHost, MovementOverlay,
    OverlayPanel, ClientDebugState}` with the F8 key and `/strategos-client overlay`; the path
    latency p95; inventory entries. Tests: `DebugFramesTest` and the payload size, round-trip and
    audience tests, `MockViewer#operator`, `debugtests.unsubscribed_gets_no_dev_payload` and
    `debugtests.subscribed_gets_feed` (127 GameTests); `verify` 46 s, the smoke loading no client
    class.
  - **How:** the parallel agent built everything but the GameTests on a branch and committed it when
    the owner stopped the agents; the main tree took it onto T18, resolving two conflicts with
    T15.2 by keeping both sides, added the operator viewer and the two GameTests, and ran `verify`.
  - **Problems:** GameTestServer gives operators level 0, so the test operator needs an ops entry of
    its own level; `:mod:test` runs as a dedicated server, so the client's registrations are
    checked against the architecture's table only; Brigadier merges a second `/strategos` root into
    the first (pet-projects knowledge base, which now keeps the build pitfalls in a file of their
    own).

- **M1 T18 · Order queue: move and stop** — ORD-02 done.
  - **Results:** `core/sim/order/{OrderQueues, OrderKind, ContextResolver}` replace `OrderStore`:
    16 orders a unit, `REPLACE`, `QUEUE`, `PUSH_FRONT`, `finishOrder` going on to the next, Stop
    clearing; group ids for commands to several units; `QUEUE_FULL`; the queue in the snapshot as
    optional fields, no migration; `MatchQueries.orders`; `/strategos order move|stop` with
    `@units`, `@group`, a handle, a column or a map waypoint and a mode. Tests: `OrderQueueTest`,
    `QueuedWaypointsTest`, `ordertests.commands_payload_applies_next_tick`,
    `commandtests.order_commands_queue_group_and_stop` (125 GameTests); `verify` 43 s.
  - **Problems:** group ids changed `canary`'s hashes and the S6 golden, both re-recorded with the
    reason; the other goldens only reordered their snapshot keys. The server smoke caught a unit
    left walking 0.12 block from a shared target: T21's "target taken" looked only at the unit
    nearest the point, which was the unit itself; it now counts every unit covering the point (D
    row 119). A 0.5-block tolerance for stuck units was tried again and again jammed the head-on
    formation.

- **M1 T17 · UnitAI HFSM** — UNIT-02 done.
  - **Results:** `core/sim/unitai/{Hfsm, StateDef, StateId, AiMessage, UnitAi, HfsmCheck}`, with
    `UnitAiSystem` and `AiStateStore` rewritten: a tree of states with handlers that bubble,
    transitions after the handler, enter and leave hooks, thinks by period, two data words per unit
    saved and hashed only once set; messages `OrderFinished`, `PathDelivered`, `PathInvalidated`,
    `Stuck`. Tests: `HfsmTransitionsTest` (36), `HfsmPersistenceTest` (5), `HfsmExitPathTest` (7),
    an NBT round trip; every golden replays unchanged; `verify` 47 s (123 GameTests).
  - **How:** a parallel agent built the framework, the tree and `HfsmTransitionsTest` on a branch;
    when the owner stopped the agents it committed its work in progress there. The main tree took
    the commit onto T21 without conflicts, sent T21's repath on a lost line through the new
    `PathInvalidated`, wrote the persistence and exit-path tests and the NBT case, and ran `verify`.
  - **Problems:** none in the merge. The agent met one Gradle trap: `spotlessApply` and compiling in
    one invocation race under the configuration cache, which runs unrelated tasks in parallel, and
    ErrorProne crashed reading a file being rewritten (pet-projects knowledge base).

- **M1 T21 · Local avoidance (ORCA)** — PATH-06 done; UNIT-09 done with its avoidance check, and
  ADR-0011 Accepted (2026-10-23).
  - **Results:** `core/sim/move/{Orca, OrcaLine, Separation, Avoidance}`: RVO2 2.0.3's solver and
    agent lines ported (Apache-2.0; `NOTICE`, `licenses/Apache-2.0.txt`, the changes in `Orca`'s
    header), blocked surface edges as static limits, separation in crowds, idle units stepping aside
    every 4 ticks; `MotionSystem` plans every unit before any moves; arrival beside a taken target and
    on touching a crowd that arrived; a lost line of walk asks for a new path. `core/sim/{Agent,
    AgentUpdate}` (journal input 5) and `mod/server/body/AgentTracker` (players outside the match and
    mobs, not members: D-08). Tests: `OrcaTest`, `AvoidanceTest`, `AgentUpdateTest`, `NoticeFileTest`,
    the `head_on_gap` golden (crossing_synthetic re-recorded; walking_skeleton and canary
    byte-identical), `avoidtests.head_on_groups_through_gap`, `walk_around_mock_player`,
    `member_avatar_passed_through` (123 GameTests); `verify` 42 s.
  - **Measured:** `OrcaBench.step600` 577 µs, 0.96 µs a unit (budget 5); `MotionBench.step600`
    340 µs; `SpatialBench.query1000` 0.39 → 0.25 ms. Both groups of 50 arrive in about 350 ticks
    (one unit alone: 166).
  - **Problems:** plain ORCA brakes a head-on pair on one line to a stop: a bound preference is
    turned 0.001 radian and solved again (D row 93). The gate found 19.6 KB a step in
    `MotionBench`: `Arrays.sort` on a grid query's results allocates a merge buffer once it sorts 44
    or more indices in several runs; the grid now reports through a bitmask (D row 102). JMH's own
    threads add about 0.007 B per µs of an op, so the 0-allocation gate now allows that over long
    ops, its self-test extended (D row 103). With avoidance a crowd sent to one point never landed,
    which broke 52 GameTests and the smoke: arrival beside a taken target and on touching an
    arrived crowd (D row 98); a 0.5-block tolerance and stuck walkers sent elsewhere counting as
    occupants both jammed the head-on formation and were dropped. A straight path pushed past a
    gap's edge left units on the wall until they repath on a lost line of walk (D row 99).

- **Parallel work:** at the owner's suggestion T17 (UnitAI HFSM) and T25 (debug overlay) are built
  by two agents in their own worktrees while the main tree goes on; each branch is reviewed,
  verified and merged here, and its docs are written here.
- **M1 T15.2 · Roster and the fog-gate stub** — NET-01 done.
  - **Results:** `MatchRoster` (a player's UUID bound to a slot, saved in the match blob once
    someone sits in it) with the registry's seat index and `/strategos match join <id> <slot>
    [player]`; `NetGateway` resolves `Faction`, `SeesCell` and `Match` to the roster, sends
    `match_join` on joining and at login with a seat, `match_state` to a match's members on every
    lifecycle change and every 5 s, and submits a seated sender's commands as its slot, each result
    back as `feedback`; `mod/server/fog/{FogGate, InterestSets}` behind
    `UnitEntity#broadcastToPlayer`, `startSeenByPlayer` and `stopSeenByPlayer`. Tests: `FogGateTest`,
    `MatchRosterTest`, `nettests.same_match_paired_and_informed`, `nettests.other_match_gets_nothing`,
    `nettests.issuer_from_uuid_slot`, `nettests.unseated_player_commands_ignored`,
    `nettests.seated_player_rejoins_informed` (120 GameTests); `verify` 43 s.
  - **Problems:** `joined` first sent the state to the new player alone, which `match_state`'s
    audience (a match) forbids; the next flush now sends it to all the members (spec §1.6 D row
    87). A player in no match keeps seeing every match's bodies, as the M0 demo's observer needs (D
    row 89). Rejoin at login was in the architecture's table but not the task; it is one handler
    and one test.

- **M1 T15.1 · Payload layer and gateway** — NET-01 in progress (T15.2 seats players); UNIT-01
  done (its criterion 5).
  - **Results:** `core.protocol`: `CommandBatch`, `MatchJoin`, `MatchStateMsg`, `FeedbackMsg`
    (`Feedback`, `NoticeMsg`), `NoticeKind`, with exact wire sizes; `core.sim.Notice` as an output.
    `mod/server/net`: `NetGateway` (the only sender: audience checks, a queue per player flushed
    once a tick, trackers through vanilla, no payload to a client without our channel, the
    `commands` reader with its violations), `Audience`, `PayloadSpec`, `ByteBufWire`,
    `RateLimiter`, `NetCounters`, `C2sHandlers`; the four M1 payloads; `ModPayloads`;
    `ClientPayloads` through a `PayloadArrived` event (B5). `BodyRegistry` clears a body's dirty
    data before adding it. `MockViewer` is a configured NeoForge client and can send. Tests:
    `WireCodecSizeTest` (payloads), `PayloadRoundTripTest`, `PayloadAudienceTest`, the
    engine-surface inventory with payloads probed, `nettests.bad_batches_dropped_and_disconnect`,
    `nettests.pose_same_tick_no_entity_data` (115 GameTests); `verify` 46 s.
  - **Problems:** the pose test found two things. A walking body sent an entity-data packet with its
    health: the constructor's value stayed dirty after the spawn packet carried it (fixed in
    `BodyRegistry`, one packet less per body). And the test first saw each tick's pose a tick late:
    the server holds packets unflushed until it sends chunks, after the GameTest ticker, so the
    viewer now flushes before reading (spec §1.6 D row 84). NeoForge refuses our payloads on a
    connection that never negotiated channels, which `configureMockConnection` sets up (D row 85).
    A codec that throws makes NeoForge disconnect at once, so the `commands` codec reads leniently
    (D row 80).
- **M1 T14 · Network test kit** — QA-19 done; its JFR check (QA-19.4) is in M2's consent batch.
  - **Results:** `gametest/net`: `MockViewer` (a player on an `EmbeddedChannel` that keeps its
    packets, unbundles them and answers chunk batches; closed at a batch's end), `PacketCapture`
    (per type), `ByteCounter` (each packet encoded with `GameProtocols.CLIENTBOUND_TEMPLATE`, per
    type, ours apart, encode failures kept). `nettests.acknowledging_viewer_tracks_view`,
    `nettests.capture_per_player_and_type` (113 GameTests); `perftests.viewer_bytes_600` in a new
    `perf_viewer` batch; `verify` 42 s.
  - **Measured:** one viewer at the arena's centre while 600 units walk: 41 KB/s (budget E 100),
    1,920 bytes a tick at the median and 3,456 at p99, nearly all of it position updates (190 a
    tick, 10 bytes each).
  - **Problems:** the first perf run crashed the GameTest server: a viewer named with 21
    characters made `player_info_update` unencodable (a profile name has at most 16), which a mock
    connection never notices but the byte counter does. Viewers now refuse such names, and the
    counter records failures instead of throwing (pet-projects knowledge base).
- **M1 T13 · Spatial index** — CORE-08 done.
  - **Results:** `core.sim.spatial`: `UnitGrid` (`@HotPath`; 8-block cells, a counting sort of
    (cell, unit index) every tick, a faction bitmask per cell; `forEachInRadius`, `countWithin`,
    `nearest` by rings of cells), `StaticIndex` (buildings, nodes and dropsites by page, sorted
    indices, nearest node and dropsite), `UnitFilter` (a faction mask and required classes),
    `SpatialQueries` (the match's index; the system that rebuilds the grid at the end of
    `MOVEMENT`; rebuilt on restore too). `SpatialBruteForceTest` (1,000 seeds) and
    `SpatialOrderTest` (776 core tests in all); `SpatialBench`; `verify` 40 s.
  - **Measured:** `SpatialBench.rebuild1000` 4.8 µs, no allocation; `query1000` (1,000 radius-16
    enemy queries among 1,000 units in a 128² battle) 0.39 ms against the 1 ms budget.
  - **Problems:** "handle order" is taken as the slot index, the order systems iterate in, not
    the handle's numeric value, which a reused slot's generation would reorder (spec §1.6 D row
    72). `query1000` shows 2.7 B/op: JMH's background over a long operation, so like §4.2 only
    the rebuild joins the allocation gate (D row 74). The brute-force test was checked against a
    nearest search that stops a ring early, which it fails.
- **M1 T10 · Spike S10: kinematic fidelity, external damage** — UNIT-09 in progress (it closes with
  T21's avoidance check).
  - **Results:** `ExternalDamage` (hack, pierce, crush or lethal; from a player, a mob or nothing)
    is a journaled input (kind 6), recorded but not applied until CMB-01; `DamageBridge` makes it
    from `UnitEntity#hurt`, and the runtime queues it after the commands.
    `fidelitytests.pose_traces` (eight walled lanes on the new 8-high `arena_flat_48_high`) and
    `fidelitytests.player_melee_and_arrow_journaled` (a `FakePlayer`'s blow and arrow); the
    `s10_steps` client scenario, run twice on the Linux route; `tools/png_diff.py`;
    [the S10 report](spikes/S10-kinematic-fidelity.md) with five frames; a dated note on ADR-0011.
    `ExternalDamageTest` (770 core tests in all); 111 GameTests; `verify` 40 s.
  - **Measured:** the floor error against vanilla's rest height is 0 on all eight surfaces (73
    ticks each, 145 in the pool, 25 after the drop); the drop falls half a block a tick. On the
    client, 0 a block or more from a patch's edge, up to 1/6 block within half a block, mid-step at
    the edge. The two runs' frames differ only round the unit, by up to one tick's walk.
  - **Problems:** the first `verify` failed `faulttests.unit_entity_override_fault_contained`: it
    injected its fault through `DamageSource#getMsgId`, which the bridge no longer calls; it now
    throws from `getEntity` (the bridge reads it inside the fault barrier). A four-high arena could
    not hold the drop's platform or the lanes' walls, which A* needs, or it goes round a strip it
    may avoid (spec §1.6 D row 69). The frames show feet cutting into a step's edge for about two
    frames per step: a proposal for the owner (STATE item 6).
- **M1 T12 · Modifier pipeline** — DATA-02 done.
  - **Results:** `core.sim.stats`: `Modifier` (replace, multiply, add, or a token edit `+a -b`;
    a class filter, stage, priority and source id), `ClassFilter` (clauses OR-ed, `+` and `!`,
    compiled to bitsets), `StatService` (`@HotPath`): blocks per template and faction plus
    overlays for units with modifiers of their own, evaluated per stage in a canonical order and
    clamped to the path's declared range, invalidated exactly where a change reaches, posting
    `StatsChanged` on the match bus; `StatBreakdown`. `TemplateSet` gains token paths, base values
    and the core's paths with their typed defaults (`CorePaths`). `MotionSystem` reads speed and
    turn rate through the service. `/strategos stats <handle> [path]` and
    `MatchQueries.stats`. Five test classes (15 tests) and a motion test (767 core tests);
    `commandtests.stats_show_values_and_breakdowns` (109 GameTests); `verify` 40 s.
  - **Measured:** `StatReadBench.cachedRead` 2.4 ns (budget 50 ns), no allocation;
    `MotionBench.step600` 24.4 µs with the reads through the service (23.8 µs before).
  - **Problems:** `StatsChanged` cannot live in the stats package, since the sealed bus message
    type of an unnamed module permits only its own package (spec §1.6 D row 61). Turn rate and
    radius have typed defaults a template's JSON may leave out, so the core's paths are interned in
    every set at those defaults (D row 63). The order test was checked against an evaluation in
    insertion order, which it fails. Modifiers are not yet saved or hashed: nothing adds them in a
    real match before TECH-01 (D row 66).
- **M1 T9 · Motion on surfaces** — PATH-05 done.
  - **Results:** `MotionSystem` replaces `MovementSystem`. On terrain a unit stands on a floor (in
    sixteenths, which a page rebuild does not shift), climbs a step over two ticks, falls half a
    block a tick, walks at ×0.5 in shallow water and ×0.6 on slow ground, never enters a hazard,
    turns at its template's rate, slides along walls (X, then Z) and lands exactly on its
    waypoint; a stuck monitor counts the ticks without progress; the arrival latch walks a unit
    pushed more than a block back; `MotionSystem.impulse` moves a unit in short steps along
    walkable surfaces. Without terrain it is M0's movement to the bit, and the terrain fields are
    hashed and saved only once used. Requests keep the unit's exact point and paths are pulled
    from it. `MotionStore.Extra` in snapshots, `MatchQueries.motion`, `BodyFrame.Builder.reset`.
    `MotionSystemTest` (10) and a string-pulling property test (751 core tests in all);
    `maptests.unit_crosses_proving_ground`, `body_y_follows_core_floor` and
    `fifty_units_one_by_one` in the slow map batches; `MotionBench` joins the `@HotPath`
    allocation gate; `verify verifySlow` 1 min 54 s.
  - **Measured:** `MotionBench.step600` 23.8 µs a tick for 600 units (0.04 µs per unit against
    the 5 µs budget), 0.16 B/op; the slowest of the fifty units in 0.96 of its ideal time (the
    ideal follows the grid path, which string pulling shortens), at most 1 tick without progress.
  - **Problems:** slowing within a block of the target made the scenario GameTests, now on
    terrain, arrive three ticks late; units land exactly instead (spec §1.6 D row 54). The fifty
    units first failed with a unit pressed into a corner for 100 ticks: paths were pulled from the
    start column's centre while the unit stood at its edge, a line M0's straight movement ignored
    but motion on surfaces does not; requests now keep the exact point (D row 59). The canary
    golden came out byte-different with every hash unchanged: a new field of the unit codec
    reorders the JSON keys (pet-projects knowledge base).
- **M1 T28 · Hierarchical long-range planner (HPA*)** — PATH-08 done; R3 resolved.
  - **Results:** `Portals`, the abstract graph, updated with the grid on publish: entrances along
    page borders, a portal at every fifth crossing and at each end, costs between a page's portals
    by a Dijkstra over its own links (pages now store each link's target layer). `HierarchicalSearch`:
    start and goal joined by Dijkstras inside their pages, A* over the portals (at most 4,000
    expansions, `PARTIAL` beyond), each step refined inside its page. `PathJob` searches goals four
    pages away or more in two levels, nearer ones flat within 4,000 expansions and in two levels
    when that is not enough. A path delivered after a page changed in flight is walked on the
    current grid and asked again for if broken. `pathtests.hierarchical_paths_follow_a_new_wall`
    on a new 96 × 96 arena; `HierarchicalSearchTest` (5, 740 core tests in all); `CrossingBench` gains flat variants; `verify` 41 s, `verifySlow` and the perf GameTests green.
  - **Measured:** the 384² and 512² crossings within 1 % of full A*'s cost with 9.4 % and 9.7 % of
    its expansions; the worst of 300 random pairs +4.05 % and +3.65 %. `CrossingBench`: the two-level crossing 0.28 ms p50, 0.31 ms p95 (384²) and 0.31 / 0.33 ms (512²), against flat A*'s 4.3 / 4.5 ms at its cap. Components and
    portals of a 512² prewarm 216 ms once; one republished page about 0.3 ms.
  - **Problems:** A* inside the corridor (the architecture's wording) was exact but expanded a
    quarter of flat A*'s nodes; step-by-step refinement meets both of PATH-08's numbers (spec §1.6 D
    rows 47–48). The wall test found units walking into a wall whose last page was published while
    their request was in flight; results are now checked on arrival (D row 51). Its first negative
    check passed, since stale portals fall back to a flat search; the test now bounds the
    expansions (D row 52).
- **M1 T19 · Components and reachability** — PATH-04 done; taken before T9 (spec §1.6 D row 46).
  - **Results:** each page labels its local components (surfaces linked both ways) and keeps its
    one-way links between them; `Components` joins pages across their edges, recomputing only the
    changed pages and their neighbours, and keeps a column mask per local component;
    `SurfaceGrid.reachableFrom` gives a unit's component and those downstream by drops;
    `makeGoalReachable` in `PathJob` moves an unreachable goal to the nearest reachable column.
    A tick's pages are published together. 8 new core tests (735 in all) with 500 random grids
    checked against a flood fill along the links; `navtests.wall_splits_components`, with a
    negative check that fails; `verify` 42 s.
  - **Measured:** on the 512² generated terrain, a full prewarm's components take 23 ms once; one
    republished page 0.11 ms p50, 0.27 ms p95; a goal in a closed box or across a lake resolves in
    under 200 inspected columns.
  - **Problems:** links are one-way at drops of more than a step; joining them both ways let a
    three-high wall with a walkable top join the floors on its two sides. Components now join only
    two-way links, and drops are a DAG between them (D row 43). Pages are captured whole, so a page
    past the match's edge gets its labels again from the match's own columns (D row 44).
- **M1 T8 · Path service: A*, string pulling and STRICT delivery** — PATH-03 and PATH-15 done;
  PATH-08 (HPA*) leaves the reserve as T28.
  - **Results:** `LineOfWalk` (supercover, corners need both sides), `GridAStar` (8 neighbours, the
    cost rules, octile heuristic, a heap by f, h, id, stamped open-addressing scratch that follows
    the cap), `StringPuller` (doubling probes and bisection, at most 64 waypoints, the goal point
    last), `PathJob` and `PathService`: short moves decided at once, provisional steering on the
    order's tick, `STRICT` delivery at t+2 in id order, superseded results dropped, re-asks at the
    48th waypoint and at the end of a partial path, repaths when a changed page crosses a route (at
    most once in 20 ticks). `MatchRules` gain the path rules with codec defaults; `CorePorts` gain
    `jobs` and `journal` (`JournalSink`; `journal = off|memory|disk`, disk writing
    `match-<id>.strj`); snapshots carry each unit's path and the requests in flight, joined when
    taken. `/strategos nav show|path|rebuild`. The `crossing_synthetic` golden. 41 new core tests
    (727 in all), among them a replay from every segment of a journal with requests in flight;
    `pathtests.unit_crosses_steps_and_ford` and `pathtests.new_wall_blocks_path`, each with a
    negative check that fails; `verify` 41 s with 106 GameTests; `verifySlow` green.
  - **Measured:** `CrossingBench`: both crossings hit the 20,000 cap and return `PARTIAL` (p95 4.60
    ms at 384², 4.70 ms at 512²); uncapped they need 29,293 and 30,930 expansions. Budget D (2 ms a
    tick) is missed, so R3 fires: PATH-08 joins M1 as T28, after T19.
  - **Problems:**
    - A match without terrain must keep M0's hashes, so a request does nothing until a page is
      published, and the hash mixes path state only once a unit has asked: every M0 golden and
      fixture is unchanged (the two goldens were re-recorded only to journal format 2).
    - GameTest positions count from the structure block, a block under the floor; the first path
      tests built their terrain a block low. The far-walking body test now lays a causeway through
      the barrier wall GameTests build round each arena, since its unit walks a path.
    - A page is captured whole, so a match not a multiple of 16 had walkable columns beyond its
      edge; the grid now keeps the match's size (spec §1.6 D rows 31–42).
- **M1 T7 · Live capture, page rebuilds and the router** — BLD-15 done; PATH-15 in progress (its
  wall test needs T8's paths).
  - **Results:**
    - Core:
      - `TerrainPage` inputs are published in INGEST into a copy-on-write `SurfaceGrid`.
      - Snapshot schema 2 holds the page references, with migration 1 → 2.
      - The journal format, version 2, stores each segment's slices in 'L' records.
      - The job port (`PureJob`, `JobHandle`, `JobExecutor`, `JobScratch`).
      - `TerrainReplayTest`: rebuilt pages carry the published hashes, from the start and from the
        second segment alone.
    - Mod:
      - `LevelChunkMixin` feeds `BlockChangeRouter`: own writes are skipped, and only a change of
        nav class dirties a page.
      - `SliceCapture` copies sections on the main thread; `PageJob` builds the page anywhere.
      - `PageJobs` waits 4 quiet ticks (at most 40), takes 4 pages a tick and delivers 4 ticks
        later; it prewarms at prepare and at resume.
      - Rule `JOBS_NEVER_TOUCH_THE_LEVEL`.
    - Two nav GameTests; page capture at 245 µs p95; a 512² prewarm in 1.1 s at 1.07 MB; the
      router at 37 ns a change outside matches.
    - `verify verifySlow` 71 s, 104 + 4 GameTests, 698 core tests.
  - **Problems:**
    - The state hash leaves the grid out, so a resumed match keeps its hash while its pages are
      republished from fresh captures.
    - B4's ordered-collection rule shaped the journal's slice maps.
    - Spec §1.6 D rows 26–30.
- **M1 T6 · Map packages, importer and the proving ground** — MAP-01 done.
  - **Results:**
    - Core: `MapManifest`, `StartSlot`, `MapWaypoint`, `TerrainHash`.
    - `ProvingGround`, the deterministic 384² generator, is the source of truth. `ProvingGroundTest`
      checks it against the committed package and walks the surface grid: every start slot and
      waypoint is reachable from the west start; the ridge top and the deep river are not.
    - `runMapgen` writes the package: 144 tiles, 612 KB. `MapTile` is read and written in vanilla's
      structure format, both ways (`MapTileCodecTest`).
    - `MapPackageLoader` (world exports first, then data packs) and `MapImporter`: tiles through
      the block writer, base fill, Y order, fluids last, then the light wait and the hash check.
    - `MapExporter`; matches on maps (`PREPARING` until the import ends); `/strategos map` and
      `match create map`.
    - Three map tests in `runGameTestSlow`; the server smoke's map step.
    - The proving ground imports in 1.2–2.4 s on the GameTest server and in 7 s on a sprinting
      dedicated one. `verify verifySlow` 71 s, 102 + 4 GameTests, 697 core tests.
  - **Problems:**
    - The writer's shape pass made leaves at tile edges recount their distance, so imports skip it.
    - A column with air under a lintel must also store the stone below the air, or the import
      fills the opening.
    - The map tests need lanes 2,048 blocks apart.
    - Disposing a preparing match has to fault it first (spec §1.6 D rows 21–25).
    - The negative check behaves as specified.
- **CI:** the M0 chunk-ticking GameTest flaked once: 1,600 ticks ran out in 3 s while entity data
  was still loading. Its timeout is now 16,000 ticks; pitfall recorded.
- **M1 T5 · Block writer and the config file** — BLD-15 in progress (its acceptance 2 is T7's).
  - **Results:**
    - Core: `WorldEffect` (a new output), `WritePriority`, `WriteSite` and `WriteScheduler`, which
      sets the shared budget, the round-robin bursts at most every 4 ticks, and priority then
      arrival within a site.
    - `FakeWorld` in the test kit; `FakeWorldOrderTest`, 6 cases.
    - Mod: `BlockWriter`, the only block writer (rule B7), with one scheduler per level, `OwnWrite`
      around every write, `ProtectedBlockIndex` keyed by match and handle, the shape pass when a
      site empties, and the drop of a disposed match's writes and protection.
    - `StrategosConfig` (`strategos-server.toml`, every key of spec §4.4); the arena's lobby pad.
    - `writertests.budget_holds_across_two_matches` checks at most 64 a tick, bursts 4 ticks apart
      and the scheduler's exact order. `perftests.block_writer_cost` measures 0.32 µs a block and
      20 µs per tick of 64 (65 µs at p99), report-only.
    - `verify` 35 s, 102 GameTests, 691 core tests.
  - **Problems:**
    - A sealed `OutputEvent` outside a named module permits only its own package, so `WorldEffect`
      sits in `core.sim`.
    - Solo GameTests need batches of their own, `writer` and `perf_writer`.
    - The sink for `journal = disk` moves to T8, with `CorePorts.journal` (spec §1.6 D rows 17–20,
      row 2 corrected).
- **M1 T4 · Arena world, slots and tickets** — MAP-07 done.
  - **Results:**
    - The `strategos:arena` world preset (a void flat overworld, biome `strategos:arena`, the
      vanilla nether and end) is listed in `#minecraft:normal` and bakes stable.
    - `ArenaWorld` applies D-13's rules on an arena's first start and records that in the
      registry blob, so the owner's later changes stick; other worlds are never touched.
    - `SlotAllocator` places matches 2,048 blocks apart, and the registry counts the slots.
    - `ArenaTickets` force a match's space under the `strategos:match` controller and release it on
      dispose; the validation callback drops dead matches' tickets.
    - The arena smoke runs twice on a dedicated server; the inventory now probes world generation
      data and ticket controllers.
    - `verify` 33 s, 101 GameTests, 54 L2 tests.
  - **Problems:** the lobby pad needs the block writer (rule B7), so it moves to T5; the preset is
    checked in a GameTest, since world presets exist only on a server (spec §1.6 D rows 14–16).
    The negative check holds: applying the rules on every start fails run 2.
- **M1 T3 · Spike S8, terrain census** — PATH-01 done.
  - **Results:** `./gradlew :mod:runSpike -Pspike=s8` measures 11 vanilla 512² squares (6,800
    distinct pages) and the three L1 fixtures in 1 min 30 s, under three Y-band rules. The cap of 4
    never drops a surface within 16 blocks of the terrain. In a band per page 99.992 % of columns
    need at most 4 surfaces (worst square 99.977 %); pages average about 2 KB, nav at most 3.4 MB at
    512², a page builds in 42–84 µs median. The surface layout is fixed: floor 12 bits, cost code
    2. [The report](spikes/S8-terrain-census.md); ADR-0015 carries the numbers, still Proposed
    pending S7. `verify` 34 s, 685 core tests, 99 GameTests.
  - **Problems:**
    - The spec's band per square, from its lowest terrain, failed the exit (98.18 %). Pits pull
      it down, and up to 12.7 % of a square's columns end up above it. Terrain taken from existing
      worlds gets a band per page; PATH-13 (M13) carries it (spec §1.6 D rows 11–13).
    - Forcing chunks through `forceChunk` generates them synchronously and hung the spike server
      once; the census loads through its own region tickets now. Pitfall recorded in the
      knowledge base.
- **M1 T11 · Template engine** — DATA-01 done.
  - **Results:** `TemplateCompiler` (parent chains with cycle detection naming the chain, mixins,
    `$op`, `$disable`, `$append`, `$remove`, class-token edits, abstract templates), every problem
    collected with file and JSON pointer, `TemplateFilter` (foundation, preview, mirage),
    canonical JSON and SHA-256 versions, class tokens and value paths interned; the builtin set
    (debug walker, infantry) compiled from the bundled JSON; `/strategos spawn`. 26 content tests
    (16 merge rows), the golden spearman; 500 templates in 4.15 ms; `verify` 34 s, 99 GameTests.
  - **Problems:** mixins merged in flattened form turned class edits into replacements; they are
    now overlays applied as written (spec §1.6 D rows 8–10).
- **M1 T2 · Block classes and surface pages** — PATH-02 done.
  - **Results:** `BlockClass` (16 bits: collision top and flags), `VoxelSlice` with its run-length
    form, `PageBuilder` (up to 4 surfaces a column, kinds, in-page links, cost codes, footprints),
    `SurfaceGrid` (copy-on-write pages, links across page edges by the same rule), `VoxelWorld` and
    `VoxelFixtures` for L1; `BlockClassTable` over every block state with the `strategos:nav_class`
    data map, now probed by the inventory test; the `HOT_KERNELS_MARKED` rule. 22 nav tests, 3 L2
    tests; a page builds in 27 µs against 0.5 ms; `verify` 31 s.
  - **Problems:** tags are unbound in L2, so vanilla blocks are classified by class and fluid type,
    with tags as an addition and a rebuild on tag reloads (spec §1.6 D rows 4–7).
- **M1 T1 · Wire codec and the binary journal** — CORE-11 done; NET-01 in progress (its codec base).
  - **Results:** `WireWriter`/`WireReader` (bounded varints, zigzag, raw doubles, UTF-8 checked)
    and `WireCodec`s for the commands (a one-unit Move is 20 bytes, 300 consecutive handles 320) and
    the command envelope; journals in 1,200-tick segments, each with its snapshot; the binary
    `.strj` format replaces M0's JSON in GameTest exports, fault reports and the restart smoke; two
    golden journals (`walking_skeleton`, `canary` across two segments) with `rebaselineJournals`
    and its log; `/strategos journal save <name>`. `:core:test` 637 tests; `verify` 33 s; 98
    GameTests; 73 journals replay.
  - **Problems:** ErrorProne's `EnumOrdinal` and rule B8's ban on static arrays shaped the codecs;
    the spec's checkpoint period and header changed (spec §1.6 D rows 1–3).
- **M1 started** on the owner's go-ahead, with consent for every kind of test.
- **Next:** T15.2, the roster and the fog-gate stub (NET-01).

## 2026-10-22 — M0 approvals, the client batch, M0 accepted

- **The owner's approvals** («м0 принимаю и все одобряю»): the JMH baseline committed as
  `perf/baseline-m4pro.json`, `jmhSpeedRatio` (0.98 locally), ADR-0019 Accepted with every budget
  unchanged; PERF-01 and CORE-04 done. `.github/workflows/perf.yml` runs `:core:jmh
  :core:jmhSpeedRatio :mod:runGameTestPerf -Pperf.ciFactor=3` nightly and by hand; its first run,
  39740227029, was green in 3 min 42 s.
- **The client batch** (consent given with the acceptance) — QA-06, PERF-04 and CORE-01 done.
  - **S3** ([report](spikes/S3-client-scenario-harness.md)): 25 smoke runs on the Mac in four
    batches; the window had the focus at the end of 21; frames repeat to the pixel at tick 60 once
    the scene is pinned; `stall` ends through the watchdog; `.github/workflows/scenario.yml` runs
    any scenario on Linux under Xvfb and llvmpipe in 2–3 minutes, frames repeatable at tick 60
    except the units' idle animation; goldens per platform.
  - **S4** ([report](spikes/S4-client-frame-time.md)): twelve runs; 200 bare humanoids cost
    0.69 ms of the frame with the compat set and 4.47 ms without it, the client tick 0.72 ms p50;
    D-01 stays at 150; budget F measured for bare humanoids, armoured with ART-01.
  - `world_switch` passed (CORE-01.5).
  - **Problems, each fixed in the harness:** the player's spawn point moves within the spawn
    radius (a fixed anchor now); light changed with the load time (time frozen at noon); chat lines
    in the frames (`sendCommandFeedback` off); a focused window's mouse turned the spectator
    camera (held each tick and frame, the mouse released); FPS capped at 60 and only the CPU side
    timed (no cap, the frame interval timed too); Sodium crashed on the classpath, its JarJar
    libraries not unpacked (the client set now goes into the run's `mods` folder,
    `installClientCompat` for the owner's client runs); on Linux the vignette was still fading
    after a load of varying length (pinned at 0).
- **The owner's rule:** a static scene is repeated two or three times, not ten — D-22 amended,
  QA-18.1 three runs, the skill's consent batch.
- **M0 accepted** on the owner's word: 25 of 26 cards `accepted`; UNIT-01 stays `in_progress`
  until NET-01 (M1); the L7 demo waived (spec §1.6 row 64), ADR-0022's confirmation moved to the
  first L7 session. CI about 220 of 2,000 minutes this month.
- **M1 specified** ([milestones/M1-movement.md](milestones/M1-movement.md)): 27 tasks in slices 1A
  (one unit on real terrain), 1B (a group of 50), 1C (an army) and a content track; every
  acceptance criterion of the 26 cards traced to a check; the design of the terrain model,
  path service with deterministic delivery, motion, ORCA, orders and HFSM, the binary journal,
  the arena world, the block writer, map import and the proving ground, content loading and
  the payload layer; the engine APIs checked in the 21.1.264 sources (Appendix A). Deviations:
  UNIT-09.3's screenshots on the Linux route; a `template_ack` payload for DATA-03.6;
  `/strategos match join` for seating in M1 (§1.6). The 26 cards are `specified`; PATH-08 and
  PATH-17 stay in reserve.
- **Next:** «начинай M1» from the owner, then T1.

## 2026-10-22 — M0 T9, the tripwire checkpoint, T9b, T11, T10, T11b, T12, T13, T14, T16, T15, T17

- **M0 T17 · M0 close** — QA-08 done; M0 is Done, pending the owner's Acceptance.
  - **Results:**
    - T17's runs, each on its own: `verify` 30.7 s; `verifySlow verifySoak` 5.8 s; `verifyPerf`
      ran JMH (83 s) and stopped at `jmhCompare` with "No approved JMH baseline", as designed; the
      perf batch alone passed (A p50 0.054 ms, G median 0.72 ms);
    - T15's job for CI: `release.yml` (on `v*` tags and by hand), whose manual run 39697935330
      started the production jar on a headless NeoForge 21.1.264 client: the game entered a world
      and finished cleanly (QA-08.4);
    - spec §10 walked row by row (§10.1): rows 1–13 pass, 14–16 wait for the owner;
    - health check: the largest main class has 423 lines, no ArchUnit exceptions, no TODOs,
      `verify` grew from 19.8 s (T3) to 31 s; CI about 170 of 2,000 minutes this month;
    - 05-testing.md has M0's commands, times and options; 01-feasibility.md §6.5 is
      re-estimated (the MVP at about 20–30 weeks, bounded by the owner's playtests);
    - STATE.md: the acceptance session with exact commands, the two approvals and the consent
      batch for the owner.
  - **Problems:** none.

- **M0 T15 · S5 final, S6 report, ADR updates** — QA-01, QA-03 and CORE-05 done.
  - **Results:**
    - S5 final: all 17 checks hold; cold `clean verify` without the build cache 39.3 s, warm 31.2 s;
      `clean verifyFast` 8.6 s, warm 0.4 s, the configuration cache reused; `:mod:test` 4.0 s; L3
      4.2 s; smoke 11.5 s, with the restart run 19.3 s; `verifyHarness` 12.3 s; `:core:soak`
      9.1 s; `verifySlow` 6.2 s;
    - [the S6 report](spikes/S6-determinism-canary.md): the canary equals its golden at all 20
      checkpoints on macOS and Linux, 400 seeded replays equal their live runs, all 73 GameTest
      journals replay to their live hashes;
    - ADR-0007 and ADR-0009 carry the final evidence; the ADR index's pending table and 04 §1.4
      row 9 are updated.
  - **Problems:** none.

- **M0 T16 · Client harness prepared; S3 and S4 plans** — QA-06 and PERF-04 in progress (their runs
  wait for the owner's consent); CORE-01 waits for `world_switch` the same way.
  - **Results:**
    - `mod/src/devtools`: `ScenarioRunner` with its watchdog, `ScenarioContext`, `ScenarioWorld`,
      `FrameTimer`, and the scenarios `smoke`, `stall`, `world_switch` and `s4_units`;
    - the `scenario` run with `prepareScenario` and its `result.json` guard; root `verifyClient`;
      `scenario-gamedir/options.txt`;
    - every client API checked against the 21.1.264 sources; `verifyFast` compiles it;
    - [S3](spikes/S3-client-scenario-harness.md) and [S4](spikes/S4-client-frame-time.md) written as
      plans pending consent; STATE asks for the consent batch.
  - **Problems:** none; nothing of it was run.
  - Spec §1.6 D row 62.

- **M0 T14 · S2 and the budget proposal** — PERF-03 done; PERF-01 in progress (the owner's approval
  of the revision left).
  - **Results:**
    - `S2ArenaCost` on the spike server; the driver now runs any `Spike` (`S1Run`, `S2ArenaCost`);
    - S2 in 9 s: idle MSPT p50 0.065, 0.056 and 0.103 ms at 256, 576 and 1,024 chunks; with 600
      walking bodies under 0.35 ms p99 at every size; autosave medians 5–8 ms (the first save of a
      fresh 256² arena 104 ms); heap about 0.06 MB per flat chunk;
    - keep-alive: the probe ticked 11,999 of 12,000 times with nobody online on `ticking=false`
      tickets, which ADR-0010 is right about;
    - `ticking=true`, for the record: no extra cost under the arena's rules, 0.13 ms more under
      the defaults;
    - [the S2 report](spikes/S2-force-loaded-arena.md); ADR-0019's revision proposal (every budget
      unchanged, the matrix as it is), awaiting the owner; ADR-0010 and D-17 carry the numbers;
    - `verify verifySlow` green in 34 s.
  - **Problems:**
    - T13 had taken over a wrong belief that `ticking=false` tickets freeze entities without a
      player; S2 disproved it (DistanceManager.java:197–202), so S1 was rerun on the spec's
      tickets (same verdicts), and the knowledge base entry, D row 60 and a test helper's comment
      were corrected;
    - zsh passes an unquoted `$args` as one word: the first Lithium rerun got
      `spike="s1 -Pcompat.server"`.
  - Spec §1.6 D row 61.

- **M0 T13 · Spike runner and S1** — PERF-02 and QA-05 done; PERF-03 in progress (S2 is T14).
  - **Results:**
    - the spike runner: `runSpike` on a self-terminating dedicated server, `SpikeDriver`,
      `SpikeRegistry`, `SpikeArena`, `SpikeMob` (P), `SpikePhysicsBody` (L), `TickSampler`,
      `SpikeReport`, `S1BodyCost`;
    - S1, 35 configurations in 67 s: a kinematic body costs 0.12 µs at 500 moving, 0.10 beyond
      the core (exit ≤ 4), against about 5 µs for P and for L; with Lithium P 2.3 and L 1.9, K the
      same (the numbers of T14's rerun);
    - the verdict: S1's exit met, D-01's default stays at 150 per player;
    - JFR: 93 % of the server thread in the entity loop, 75 % in `LivingEntity#travel`;
      `MatchRuntime#tick` 0.3 %, `NaturalSpawner` 0.2 %;
    - [the S1 report](spikes/S1-server-cost-per-body.md) and its data; ADR-0011 and ADR-0019
      carry the numbers; D-01 records the check;
    - `verify verifySlow` green in 33 s.
  - **Problems:**
    - the first S1 run used ticking tickets, on the wrong belief that `ticking=false` freezes
      entities without a player; T14's S2 disproved it, and S1 was rerun as the spec says;
    - a 500-unit Move broke the 300-unit limit and crashed the first run; moves go out in 300s;
    - the first K rows ran on a cold JIT; an unrecorded warm-up pass now runs first;
    - the `-Pspark` and `-Pcompat` profiles had never worked (`localRuntime` in `dependencies {}`
      is the script variable); they use `add('localRuntime', …)` now.
  - Spec §1.6 D row 60.

- **M0 T12 · Performance harness** — QA-07, CORE-02 and CORE-07 done; PERF-01 (T14 left) and
  CORE-04 (the approved baseline left) in progress.
  - **Results:**
    - JMH without a plugin (`:core:jmh`, `-prof gc`, heap and GC pinned), 5 benchmarks in µs/op:
      `MovementBench.step600` 14.1, `StateHashBench.hash600` 22.8 at 0.16 B/op,
      `SnapshotCodecBench.encode500` 220, `MatchBusBench.publish1000` 13.7,
      `PhaseTimersBench.overhead` 0.113 (0.80 % of a step); 1 min 23 s;
    - `jmhCompare` (15 % gate, 0 B/op for `@HotPath` kernels) and `jmhSelftest` in `verifyHarness`;
      without an approved baseline `jmhCompare` fails with "No approved JMH baseline", by design;
      the candidate is `perf/candidate-m4pro.json`;
    - `runGameTestPerf` with JFR, gates, the foreign-load check and `PerfTests`:
      `walk_600_budget_a` p50 about 50 µs and p99 about 0.3 ms against 5 and 10 ms;
      `snapshot_500_budget_g` median 0.7–1.3 ms against 100 ms;
    - five runs of one tree: p95 CV 4.9 % (A) and 3.2 % (G), so both gates stay on; an earlier
      tree's five gave 6.4 % for A;
    - `-Pperf.ciFactor=0.001` failed naming both budgets with the measured and allowed values;
      `-Pperf.fakeForeignLoad=0.3` ended `INVALID run, not a regression`;
    - `verifyPerf` exists; `verify verifySlow` green in 35 s.
  - **Problems:**
    - the phase timers cost 1.29 % of a step, above CORE-02.8's 1 %; `PhaseTimers.nextPhase`
      reads the clock once per phase boundary, which made it 0.80 %;
    - `^perftests\.` reached the server with its backslash doubled (MDG's VM-args file) and
      matched nothing; the filter is `^perftests[.]`;
    - ten foreign-load readings within milliseconds once gave 0.28 and a false `INVALID`; the
      saves are now 20 ticks apart and the window opens with a discarded reading;
    - the server's exit value hid the budget message; the perf guard now names it.
  - Spec §1.6 D row 59; a pitfall for the knowledge base.

- **M0 T11b · Fixture catalogue and its checks** — QA-17 and CORE-12 done; CORE-05, CORE-07 still
  in progress.
  - **Results:**
    - the fixture catalogue in `docs/05-testing.md`;
    - `released-fixtures.txt`: both `match_v1` save fixtures with their expected-hash files and the
      7 corrupted-save files, append-only;
    - root `checkFixtures` (in `verifyFast`) and `checkFixturesSelftest` (in `verifyHarness`), with
      the broken inputs in `gradle/selftest/fixtures/`;
    - three tests passed literal seeds; two now take `Seeds.first("m0-200")`, and the golden spawn
      positions keep seed 7 in the new set `golden-spawn`;
    - `verify verifySlow` green in 33 s.
  - **Problems:** none.
  - Spec §1.6 D row 58.

- **M0 T10 · Fault containment complete, log tagging** — CORE-10 and QA-10 done.
  - **Results:**
    - `FaultReport`: `strategos/faults/<match>-<tick>/` with `fault.txt` (where, tick,
      lifecycle, versions, stack trace), `snapshot.json` and `journal.json`; a file that cannot be
      written becomes `<name>-error.txt`, never an exception;
    - `FaultBarrier` writes it, logs once with the report's path and tells the players standing in
      the match;
    - `faulttests.*` (4): a fault in the tick, in `UnitEntity#hurt` and in a command's reply each
      stop only their match while the other steps on; RETHROW throws after the record; every
      report's journal replays to the fault's hash;
    - the GameTest guard's log scan (QA-10.2): a planted untagged INFO line in `BodyRegistry`
      failed it, naming the lines; removed;
    - 97 GameTests, 4.6 s of L3 wall time; `verify verifySlow` green in 35 s.
  - **Problems:** the stray-body refusal in `BodyEvents` belongs to no match, so it now starts
    with `[no match] `, which the scan accepts (spec §1.6 D row 57).

- **M0 T11 · Static gates complete** — CORE-06 done; QA-17, CORE-05, QA-10 still in progress.
  - **Results:**
    - `CoreArchitectureTest`: 13 rules (B1, B3, B3+ twice, B4a–e, B8, B9, B13, QA-10) over core's
      shipped classes, each also run on its violating fixtures: one per banned API, 22 for B4;
    - `ModArchitectureTest`: 11 rules (B2, B4, B5, B5+, B6, B7, B8, B9, B10, B11, B13) with their
      fixtures and same-named Minecraft and NeoForge stubs;
    - `engine-surface.json` and `EngineSurfaceInventoryTest` (L2, 5 tests): entity types,
      saved-data names, the command root, no mixins and no access transformers equal the
      inventory, every id appears in 04 §2.5, and an unlisted entity type, a `[[mixins]]` entry
      and an access-transformer line are each reported;
    - no production class broke a rule; the five `@HotPath` classes were already annotated;
    - negative check: a temporary `HashMap` field in `MovementSystem` failed
      `noHashOrderedCollections` on the real code; removed;
    - `:core:test` 615 tests, `:mod:test` 45, `:mod:archTest` 11; `verify verifySlow` green in
      34 s.
  - **Problems:** none.
  - Spec §1.6 D row 56.

- **M0 T9b · Restart round trip and the holder's lifetime** — QA-05, CORE-01, CORE-06, all still in
  progress (QA-05 waits for T13, CORE-01 for T16, CORE-06 for T11).
  - **Results:**
    - `runServerSmokeRestart`, run 2 of the smoke in run 1's game directory, with its marker guard
      and a JUnit case; `verify` runs it;
    - run 1: a saved 16 x 16 match, the 8 units ordered back after the check, saved at tick 120
      mid-walk, the journal exported to `journal-run1.json`;
    - run 2: the match back `PAUSED` at tick 120 with run 1's hash; 8 bodies for 8 units and no
      other; 60 ticks later the live hash equals the replay of both journals (9 checkpoints, tick
      181);
    - both markers say `holderAtAboutToStart` and `holderClearedOnStop` true (CORE-01.6);
    - `ReplayRunner.chain` in the core test kit, which also checks the join between the journals;
      `ReplayRunnerTest` +3 (a saved and restored run, a journal from elsewhere, a restore from
      another state); `:core:test` 602 tests;
    - a mutant restoring no body wishes fails run 2 ("no verdict within 600 ticks");
    - both smoke runs 19.2 s; `verify verifySlow` green in 35 s (the second server boot runs after
      the first: they share port 25599).
  - **Problems:** none.
  - Spec §1.6 D row 55.

- **Tripwire checkpoint:** T1 started 2026-10-21, T9 green 2026-10-22, 2 of 10 M0 work days;
  nothing simplified.

- **M0 T9 · Persistence and quarantine** — CORE-07, CORE-12 (now in progress), CORE-01, ORD-01,
  QA-03, QA-09; all still in progress (CORE-07.6 is T12's, CORE-12's fixture check T11b's).
  - **Results:**
    - `server/persist/`: `MatchData` (one blob per match: LIVE, LOADED, QUARANTINED, DISPOSED;
      loading never throws), `RegistryData` (records, ids, save epochs; quarantined, it refuses
      new saved matches), `Quarantine` (guard 2: an unreadable file is copied to
      `<name>.dat.corrupt-<epoch>` and nothing is registered under its name), `NbtBridge`;
      `MatchRecord`;
    - the registry loads saved matches at server start (`loadSaved` per record: restored `PAUSED`,
      or `FAULTED` with the reason) and marks them for the shutdown save; `match create` makes
      saved matches; dispose deletes the record and the blob file;
    - core: a slot table that breaks its invariants is now a decode error, not an exception thrown
      inside DFU (`EntitySlots.problem`, `MatchSnapshotCodec.decode`);
    - L2: `MatchSnapshotNbtTest`, `MatchSnapshotFixtureTest` (`match_v1.nbt`, hash
      6dcbd3d871040342), `MatchDataTest`, `RegistryDataTest`, `CorruptCorpusTest` over 5 corrupted
      blobs; `:mod:test` 40 tests, `:core:test` 599;
    - L3: `persistencetests.*` (3) and `commandtests.match_create_list_dispose` with the record
      and the blob file; mutants caught: a quarantined blob allowed to get dirty
      ("was written again") and `computeIfAbsent` in guard 2 ("its blob is DISPOSED");
    - `verify verifySlow` green in 25 s; 93 GameTests, 4.5 s of L3 wall time; slow run 3.4 s.
  - **Problems:**
    - NeoForge writes saved data on an IO worker: the file tests wait with
      `IOUtilities.waitUntilIOWorkerComplete()`;
    - a quarantined blob rewritten keeps its bytes (gzip writes no time), so the test pins the
      planted file's modification time; byte comparison alone let the first mutant live;
    - `bodytests.bodies_follow_entity_ticking_chunks` (from the T7b review) failed in about half
      the runs, alone too: its far chunk, 72 blocks out, was sometimes two chunks from the
      arena's forced chunks and stayed FULL (loaded, entities tracked, not ticking), so it never
      unloaded. Now 88 blocks out, always three chunks or more: 8 of 8 runs green, and the
      mutant without the no-reason branch still fails;
    - pitfalls in the knowledge base (`minecraft-mod-data.md`, new, and `minecraft-mod.md`).
  - Spec §1.6 D row 54.

- **Next:** M1 · specify Movement (`docs/milestones/M1-movement.md`).

## 2026-10-22 — the owner's setup, M0 T7c, T8

- **M0 T7b review** (rerun after the usage limit; three lenses, each finding checked by a skeptic):
  four findings confirmed, two engine defects, both fixed; two refuted.
  - **Results:**
    - a real chunk unload reaches `BodyRegistry#onLeft` with no removal reason (the leave event
      comes before `unloadEntity`); such a body is now stale, discarded at the next materialise,
      and its unit waits quietly for a body;
    - `KinematicDriver` now takes the level and retires a body whose next pose leaves where
      entities tick, so no body drops into an unloaded chunk or freezes past the simulation distance;
    - new GameTest `bodytests.bodies_follow_entity_ticking_chunks` (batch `chunks`, solo): the old
      code fails it ("a body stands where entities do not tick"), and without the no-reason branch
      it fails with "left the level (null)";
    - `GameTestTickets.forceTicking`; spec §6.6, the engine-fact row and §1.6 D row 53.
  - **Problems:** a passing GameTest's entities are removed by vanilla (`GameTestInfo#succeed`), so
    its match logs one line per re-made body until the batch ends; noted in the GameTest README.

- **M0 T8 · Commands, the walking skeleton end to end, the playtest kit** — QA-04 and CORE-03 done;
  ORD-01, QA-05, QA-09, QA-10, CORE-01, CORE-02.
  - **Results:**
    - `StrategosCommands`: `/strategos match create|list|pause|resume|dispose`, `debug
      spawn|move|stop|replay`, `hash`, all at permission level 2; debug orders go through the
      inbox and reply after the step;
    - `RuntimeScenarioContext` and `ScenarioGameTests`: `scenarios.*` (3), the 20
      `scenarios.walking_skeleton_seed_*` in batch `skeleton` and the 50 `isolation.match_*` in
      batch `isolation`; each stops on the same tick with the same hash as its L1 twin and exports
      its journal;
    - `commandtests.*` (3): permission level 2, the command path, match create, list and dispose;
    - `:core:replayJournals` replays all 73 journals to their live hashes; it is part of `verify`;
    - the server smoke runs a 16 x 16 match at the spawn: 8 units on the target after 100 ticks,
      8 bodies, median tick 0.38 ms;
    - the functional GameTest run: 89 tests, 3.8 s of L3 wall time; `verify` green in 23 s;
    - `clientJoin` run, `scripts/playtest.sh` (checked with `sh -n` only, never run) and
      `docs/testing/playtest.md`; `createLaunchScripts` writes `runClientJoin.sh`.
  - **Problems:** none in the code; `match create`'s Y band is cut to the build height, since the
    GameTest floor lies 6 blocks above it (spec §1.6 D row 52).

- **M0 T7c · Body and match GameTests, the batch-end check** — UNIT-01, CORE-01, CORE-06, QA-04,
  QA-01, all still in progress (UNIT-01's criteria 1–4 pass; 5 is NET-01's, in M1).
  - **Results:**
    - finished from `wip/M0-T7c` after a rebase onto `main`;
    - `GameTestTickets` with its controller, `BatchEndCheck` after every batch's `@AfterBatch`
      cleanup, `MatchFixture`, `JUnitXmlReporter#recordFailure`, `LogCapture`;
    - `bodytests.*` (9, the 6,000-tick one in batch `slow`) and `matchtests.*` (3) pass;
    - the functional run: 13 GameTests in 1.9 s of L3 wall time; the slow run: 3.0 s;
    - `verify verifySlow` green in 22 s; `verifyHarness` runs `runGameTestTicketLeak`;
    - S5 check 17: `-Pstrategos.selftest=ticketLeak` failed with
      `GameTest failures in TEST-gametest.xml: [batchend.selftest]`, naming the chunk;
    - CI now runs `verify verifySlow verifySoak`.
  - **Problems:**
    - `/tp` rejected the body's coordinates: the arenas lie millions of blocks out, where
      `Double.toString` writes `1.13E7`; commands now format coordinates with `%.6f` (README);
    - `Entity#push` ignores two entities on the very same point, so the push control's pigs stand
      0.1 apart (spec §1.6 D row 51).
- **Commit prefixes:** two of the assistant's docs commits of 2026-10-21/22 (92b7757, b8fcf74) start
  with `State:` instead of `Docs:`; the skill's owner-commit search lists them, but they are not
  the owner's. The owner's commit is 021f641.

- **Owner's setup items done** (STATE "For the owner" 1a and 1b of 2026-10-21):
  - the allowlist is active: `.claude/settings.json`, identical to the proposal (commit 021f641);
  - `gh` is installed and logged in as `o-e-lytvynskyi`, so sessions read CI on `main`.
  - **Results:** CI on `main` is green; the newest run (M0 T7b, 39670656358) passed 825 tests,
    the S6 canary on Linux against the macOS golden among them (QA-08.3). The cancelled runs (T4b,
    T6b, the T5b review fixes) were cancelled by the next push, whose run passed. About 61 of the
    month's 2,000 minutes are used.
  - **Problems:** T7b's review did not run: its three reviewers stopped at the usage limit of
    2026-10-21, so the workflow returned nothing. Run it again before finishing T7c.
- **Next:** M0 T9 · persistence and quarantine.

## 2026-10-21 — M0 T1, T2, T3, T18, T4a, T4b, T5a, T5b, T6a, T6b, T7a, T7b, T7c (started)

- **M0 T7c · Body and match GameTests, the batch-end check** — started, not finished: the session
  stopped as usage ran low. The work is on `wip/M0-T7c` (commit c064b5f, unverified).
  - **Done on the branch:** `GameTestTickets` (the ticket controller and its held chunks),
    `BatchEndCheck` (leftover tickets, GameTest matches and unit bodies are recorded as
    `batchend.<batch>`, then cleared), `MatchFixture`, `JUnitXmlReporter#recordFailure`.
  - **Left:**
    - register the controller in `GameTestBootstrap` (`RegisterTicketControllersEvent`, GameTest
      server only);
    - in `StrategosGameTests`, the `@AfterBatch` hooks of every batch (`MatchFixture.disposeAll`,
      then `BatchEndCheck.verify`), and the slow-batch rule (`strategos.gametest.slow`);
    - `Suites`: `BodyTests` and `MatchTests` in the default run, `ticketLeak` →
      `TicketLeakSelfTest`; the three suites of spec §7.4;
    - `mod/build.gradle`: the runs `gameTestSlow` and `gameTestTicketLeak`, the guard's failed-case
      check, the slow run's guard, the ticket-leak run's `expectVerdicts`; root `verifySlow`,
      `verifyHarness` gains `:mod:runGameTestTicketLeak`; CI runs `verify verifySlow verifySoak`;
    - the README's notes on the batch-end check and the slow batch.
  - **Notes for the tests:** "one log line" in `discarded_body_rematerialises` needs a log capture
    (a Log4j2 appender filtered by the match prefix); in `no_vibrations_no_push` the pig controls
    must stay more than 8 blocks from the unit's sensor (the sculk sensor's range) and run first,
    with the pigs discarded before the unit part.
  - **Reviews:** T6b's review (three lenses, each finding checked by a skeptic) confirmed nothing.
    T7b's review was still running when the session stopped: if its result is not recorded here,
    run it again before finishing T7c.

- **M0 T7b · Holder, match registry, tick driver, bodies** — CORE-10 in progress; CORE-01, CORE-02,
  CORE-06, UNIT-01.
  - **Results:**
    - `StrategosServer`, the per-server holder from `ServerAboutToStartEvent` to
      `ServerStoppedEvent`, with `StrategosSettings`;
    - `server.match`: `MatchSpace` with its codec, `MatchOptions`, `MatchRegistry` (size, height,
      build-height and 2-block overlap checks; create, pause, resume, dispose, unload),
      `MatchRuntime` and the chunk-based `MatchRegionIndex`;
    - `server.tick`: `TickDriver` in `LevelTickEvent.Pre`, gated by `/tick freeze`;
      `InputCollector`, `OutputAppliers` and `FaultBarrier`;
    - `server.body`: `BodyRegistry` (bodies in handle order where entities tick, within the 64-per-tick
      budget; parked after a chunk unload, re-made after any other removal), `KinematicDriver`,
      `SpawnBudget`, `BodyEvents`; `UnitEntity#hurt` reaches the match through the fault barrier;
    - every engine name was checked in the 21.1.264 sources first;
    - `:mod:test` passes 23 tests; `verify` is green, and the smoke also checks the holder and the
      registered body type.
  - **Problems:** the spec's `MatchException` clashes with Java 21's `java.lang.MatchException`;
    it is `MatchRefusedException` now (spec §1.6 D row 50, with three small API additions).

- **M0 T7a · Unit entity, registry, renderer** — UNIT-01 in progress; QA-03.
  - **Results:**
    - `ModEntityTypes` registers `strategos:unit_humanoid` (MISC, `noSave`, `noSummon`, fire
      immune, tracking range 10, interval 3, no velocity packets) with its attributes;
    - `UnitEntity`: a kinematic view; the server tick is empty, no pushing, loot, riding, portals,
      damage or equipment; the spawn data rides the complex-spawn packet;
    - `UnitSpawnData`: four VarInts and a byte, 13 bytes at most;
    - `Ids`, the client entry `StrategosClient` and `UnitRenderer` (the player model with the
      vanilla wide Steve skin, never copied);
    - `:mod:test` passes 8 tests: the type's settings, its attributes, the spawn data round trip
      and size, and `CodecSizes`, which fails above a cap with "UnitSpawnData encoded to 8 bytes,
      cap 7";
    - every engine name was checked in the 21.1.264 sources first;
    - `verify` green in 19 s; the dedicated and the GameTest server start with the type.
  - **Problems:** none.

- **M0 T5b review** (three lenses, every finding checked by a skeptic): five findings confirmed, all
  in tests and the spec; the kernel was right.
  - **Results:**
    - `MoveRuleTest`: "a refused Move changes nothing" compares the state hash with a twin match;
      the old assertion could never fail;
    - `StopRuleTest`: ownership is checked on a walking unit, plus stale and never-issued handles;
    - `SpawnUnitsRuleTest`: the unit cap with units already alive; golden positions in the stored
      units, on a floor at y 4;
    - the empty unit set's `INVALID_ARGUMENT` for Move and Stop is now in the spec (§1.6 D row 49);
    - each strengthened test fails under the mutation the review named (Stop applied before the
      ownership check, a cap that ignores live units, poses stored at `minY` or at the centre).
  - **Problems:** none.

- **M0 T6b · Test kit, scenarios, seeded runs, S6 canary** — QA-02 done; PERF-01 in progress;
  CORE-05, CORE-07, ORD-01, QA-01.
  - **Results:**
    - the rest of the test kit:
      - `SimHarness` checks `Invariants` after every step and throws `seed=<n> tick=<t>: …`;
      - `restore`, `replay`, `runUntil`, `run` and `play`;
      - `FakeBodies`, `ThrowingMetrics`, `RandomCommands`, `ReplayRunner`, `JournalFiles`,
        `Seeds`, `Percentiles` and `BudgetCheck`;
    - the scenarios `walking_skeleton`, `out_of_bounds`, `stop_mid_walk`, `patrol` and `canary`;
    - the seed sets `m0-200`, `skeleton-20`, `isolation-50` and `canary`;
    - `:core:test` passes 593 tests in 3.8 s wall, 2.9 s of it in tests (QA-02.1: under 10 s);
    - the walking skeleton arrives exactly at tick 81 for all 20 seeds;
    - 200 seeds × 1,000 ticks of random commands break no invariant;
    - 200 seeds × 2,000 ticks replay with every checkpoint equal;
    - the soak, 200 seeds × 10,000 ticks, takes 8.5 s and is part of `verify` and `verifySoak`;
    - the S6 canary gives equal hashes twice in one JVM and matches its golden
      (`golden/s6-canary.json`);
    - the released save fixture `fixtures/match_v1.json` (the canary at tick 500) decodes to its
      recorded hash, and a test-only step migrates it to version 2;
    - with a checkpoint every tick, dropping the command at tick 137 names tick 137;
    - negative checks, both reverted:
      - a deliberately broken seed failed as `seed=1627107988357113642 tick=501: …` and reran
        alone with `-Dstrategos.seed` (QA-02.2);
      - `testFixturesImplementation libs.assertj` failed `checkTestFixturesDeps` (QA-02.4);
    - CI runs `verify verifySoak`.
  - **Problems:** none in the code. `run` is split into `forScenario` and `play`, so a test can read
    the journal of the run it played (spec §1.6 D row 48).

- **M0 T6a · Journal, snapshot, migrations, replay** — CORE-07 in progress; CORE-05, CORE-03.
  - **Results:**
    - journal recording in INGEST, checkpoints and re-basing in FINAL;
    - `MatchCore.snapshot`, `restore` and `journal`;
    - `JournalCodec`, `ReplayDriver` and `MatchSnapshotCodec` with `"v"` and `Migrations`;
    - `:core:test` passes 140 tests;
    - a 2,000-tick random run replays with all 100 checkpoints equal;
    - removing one recorded command reports the first checkpoint after it;
    - a 500-unit snapshot survives JSON with an equal hash, and the restored core matches the original
      for 200 more ticks;
    - pending commands survive a snapshot.
  - **Problems:** none; the codec's two extra fields are spec §1.6 D row 47.

- **M0 T5b · `MatchCore`, commands, UnitAI, movement** — ORD-01 and QA-02 in progress; CORE-02,
  CORE-03, CORE-05.
  - **Results:**
    - the driving port and its records;
    - `MatchCoreImpl` with the nine-phase step;
    - `StateHasher`;
    - Move, Stop and SpawnUnits rules with ownership and `UNKNOWN_TARGET` for missing and stale
      handles;
    - 256 commands per tick, the rest next tick in order;
    - bus-driven UnitAI and exact movement;
    - the first cut of the test kit (`SimHarness`, clocks, `RecordingMetrics`);
    - `:core:test` passes 124 tests;
    - a clock ten times slower leaves 1,000 ticks of state hashes identical;
    - the spawn positions match an independent implementation of the formula bit for bit.
  - **Problems:**
    - The spec's snap rule `d <= speed` made a 3-4-5 move take 21 steps instead of 20; a 1e-6
      tolerance restores ⌈d / speed⌉ (spec §1.6 D row 46).
    - `MatchCore`'s snapshot and journal belong to T6a (row 45).

- **M0 T5a · Kernel internals** — CORE-01 and CORE-04 in progress; CORE-02, CORE-06.
  - **Results:**
    - `MatchLifecycle`, checked against an independent table of its 15 transitions;
    - `Phase`, `Cadence`, `Stagger` and `Scheduler`;
    - `MatchBus`: FIFO after the current message, a 10,000-deep chain without stack growth;
    - `EntityStore` with `EntitySlots`, which reuses the lowest free index and bumps generations;
    - the component stores;
    - `:core:test` passes 81 tests.
  - **Problems:** the spec put `MatchState` in T5b although T5a's scheduler needs it; T5a brings it
    with only its tick, and `UnitState` with explicit codes (spec §1.6 D row 44). NullAway caught
    an unchecked `EnumMap.get`.

- **M0 T4b · Core `protocol`, `content`** — CORE-03 in progress.
  - **Results:**
    - the sealed `Command` with `Move`, `Stop` and `SpawnUnits`, each hashable;
    - `UnitSet`, capped at 300 on decode too;
    - `CommandKinds`, whose codec dispatches on `kind` and names an unknown one;
    - `QueueMode`, `RejectReason` and `CommandOutcome`;
    - `TemplateSet.builtin()` with the debug walker and a golden hash;
    - `:core:test` passes 61 tests; `verify` passes in 20 s.
  - **Problems:** ErrorProne refused hashing `QueueMode` by its ordinal, which would let a
    reordered enum change state hashes silently; it hashes the mode's id.

- **M0 T4a · Core `shared`, `port`, `diag`** — CORE-05, CORE-02 and QA-10 in progress.
  - **Results:**
    - ids with JSON codecs, `DetMath`, the counter-based `Rng`, `Hasher`, `Hex64`, `Clock`,
      `MetricsSink`, `RingHistogram`, `PhaseTimers` and `MatchLog`;
    - `:core:test` passes 46 tests;
    - the golden values of `Rng` and `Hasher` were computed by an independent Python
      implementation of the spec's formulas, and the Java code matches it bit for bit;
    - `below` passes chi-square 8.6 against the 21.67 limit.
  - **Problems:** the test kit's `ManualClock` arrives in T5b, so `PhaseTimersTest` advances a
    clock lambda by hand.

- **M0 T18 · Continuous integration** — QA-08 and CORE-05 in progress.
  - **Results:**
    - one `ubuntu-24.04` job runs `verify` on pushes to `main` and on pull requests;
    - the first run, with a cold cache, passed in 6 min 11 s (budget 20 min, QA-08.2);
    - [pull request #1](https://github.com/o-e-lytvynskyi/strategos/pull/1) shows the check
      "verify: test results" with the L1, L2, L3 and L5 cases (QA-08.1); `main` was then
      fast-forwarded to the branch;
    - the actions are pinned to the commits of their tags;
    - documentation-only pushes run nothing, and a newer push cancels an older run.
  - **Problems:**
    - The current GitHub tools read a pull request's checks but not runs on `main`, so "Now"
      shows CI as not readable for `main` until the owner's setup item 1b.
    - `jmhSpeedRatio`, the soak and the slow batch join with T12, T6b and T7c
      (spec §1.6 D row 43).

- **M0 T3 · Smoke, the first ArchUnit rules, `verify`, `verifyHarness`, the first S5 report** —
  QA-05 and QA-17 in progress; QA-01, QA-04.
  - **Results:**
    - `verify` is green in 18.9 s warm and 19.8 s after `clean` (budget 5 min);
    - the server smoke takes 6.1 s (budget 60 s), L2 with the game bootstrap 3.8 s;
    - ArchUnit B5 and B11 hold on the shipped classes and flag their fixtures;
    - every `verifyHarness` run ends with its designed verdict;
    - every negative check and probe fails as designed (S5 checks 5–12, 15, 16), and disabling
      the retry-reason rejection makes its inverted guard fail the build;
    - ADR-0007 is Accepted on the S5 evidence ([spikes/S5-build-wiring.md](spikes/S5-build-wiring.md)).
  - **Problems:**
    - The `prepare*` `Sync` tasks stayed UP-TO-DATE after a server run, so the next smoke saw the
      last run's crash report; they now run every time (spec §1.6 D row 42; pitfall in the
      knowledge base).
    - `clientRef` crashes through NeoForge's dist cleaner, not `NoClassDefFoundError`; the guard
      catches it either way.
- **M0 T2 · GameTest harness** — QA-04 in progress, QA-01.
  - **Results:**
    - `runGameTestServer` passes `buildtests.core_in_mod_module` and
      `buildtests.testfixtures_in_mod_module`: core and the test kit run inside the mod module;
    - L3 wall time 1.2 s of the 180 s budget;
    - `verifyFast` plus the GameTest run take 6 s warm;
    - all four negative checks behave as designed (S5 checks 5, 7, 15, 16);
    - both SNBT arenas are generated and committed.
  - **Problems:**
    - Retries never ran on the 1.21.1 GameTest server: its tracker counts only first attempts,
      so it halted before a rerun and exited with the first failure. `RerunTracking` keeps the
      tracker on the newest attempt (spec §1.6 D row 41; pitfall in the knowledge base).
    - ErrorProne flagged `LocalDateTime.now()` without a zone: the report's timestamp is UTC.
    - A review of the commit (three lenses, each finding checked by a skeptic) corrected the
      README's account of a vanilla `server.properties` error. It also hardened the report:
      seconds always in the timestamp, no characters XML 1.0 forbids. Test names now treat a
      digit run as a word (`permission_2`), as T8's names need.
- **M0 T1 · Build skeleton** — QA-01, QA-03, QA-09 and CORE-06 in progress.
  - **Results:**
    - the wrapper checksum matched the MDK's;
    - the daemon runs on Temurin 21;
    - the first build took 55 s: NeoForge 21.1.264 downloaded and decompiled, 787 MiB of assets;
    - a clean rebuild without the build cache takes 5.9 s;
    - `HandleTest` passes 8 tests, `ModLoadsTest` 2 (the mod loads, Dist `DEDICATED_SERVER`);
    - the jar holds `Handle.class`;
    - no Gradle deprecation warnings.
  - **Problems, recorded in spec §1.6 D:**
    - Spotless was loaded twice because `core` and `mod` apply different plugin sets; the root now
      declares the convention plugin with `apply false` (row 38; pitfall in the knowledge base);
    - Gradle 9's property syntax (row 39);
    - a three-lens review with adversarial checks found that `checkVersionCatalog` missed `2+` and
      versions inside `group:name:version` strings (row 40), now proven on a broken catalog; two
      comments that strayed from the spec were removed;
    - `HandleTest` pins the bit layout with literals, since handles are saved.
- **Next:** finish M0 T7c from `wip/M0-T7c` (skill §9: rebase onto `main`, finish, green gate, fast-forward, delete the branch).

## 2026-10-21 — design closed, roadmap approved, autonomy set up

- **Owner decisions.**
  - Approved M0–M6. CMB-08 is deferred, because D-08 chose the observer avatar.
  - Took every decision needed by M6 as recommended.
  - Asked that every unit can always be controlled on its own, which is now pillar P3 and
    ORD-06's criteria 5–6.
  - Allowed commits and pushes to the private repository without asking.
  - Asked for autonomous development with occasional visits.
- **Done:**
  - the design round: three architectures, judged and synthesised into 04-architecture.md;
    ADRs 0001–0023;
  - feasibility and testing documents;
  - the roadmap reviewed by a game designer, a tech lead and QA (224 change requests);
  - the M0 implementation spec (T1–T18);
  - document reconciliation after the approval;
  - the promo draft;
  - the private GitHub repository `o-e-lytvynskyi/strategos`;
  - the autonomy kit: the `strategos-dev` skill, this worklog, the STATE.md layout, and
    `tools/roadmap.py`;
  - a dry run of the kit by a fresh agent: 30 issues, all fixed;
  - a permission allowlist for unattended sessions, proposed in `tools/claude-settings.json`;
  - a way for sessions to read CI (M0 T18 "Reading results").
- **Results:** `tools/roadmap.py check` passes on 245 cards, 0 problems. Open decisions: D-03,
  D-06, D-07, D-20, D-21, all needed after the MVP.
- **Problems:**
  - Usage limits cut several multi-agent runs short. Prefer inline work and small review
    workflows.
  - Auto mode refused to let the assistant write its own permission settings, as it should, so
    the allowlist waits for the owner (STATE "For the owner" 2a).
  - The GitHub MCP server's default tools cannot read Actions runs on `main` (2b).
- **Next:** M0 T1 (build skeleton), as soon as the owner says to start M0.

## 2026-10-20 — research

- **Owner decisions:**
  - Minecraft 1.21.1;
  - a bounded match arena first;
  - solo against an AI first, then 2–4 players;
  - RTS camera plus first person;
  - a hybrid world.
- **Done:**
  - two independent, fact-checked research passes on six topics;
  - a toolchain check: the NeoForge 1.21.1 MDK builds in 98 s on the owner's Mac;
  - decompiled 1.21.1 sources prepared for API checks;
  - tooling and process documents.
- **Next:** design.
