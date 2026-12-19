# M16 · Hardening

Feature cards of milestone M16. [ROADMAP.md](../ROADMAP.md) holds the overview, the conventions
and the status of every card (the source of truth); the statuses below mirror it.

## Milestone

**Goal.** Close every problem found while M0–M15 were built and reviewed and left open as
"not blocking": red CI evidence, flaky and wall-clock tests, test gaps the reviews named, fog and
network cleanups, the M12 map pipeline's deferred minors, honest perf evidence, classes over the
size limit, and the defects in delivered features (open wall-tower stairs, the commander's first-person
view). No new gameplay. The owner asked for it on 2026-12-18: «запиши все находки по всем
проблемам, которые мы находили по мере разработки … как что-то типа майлстоун с решением всех
проблем».

**Where the list comes from.** A sweep of `main` at `2d47bd8e` (M15 merged), 2026-12-18: STATE.md
"For the owner" and "Known follow-ups", every milestone spec's follow-ups and health checks, the
branch files' "For the owner", "Maintainer follow-ups" and "Decisions taken", the last maintainer
review round of the hand-in pull requests (#30, #34, #66, #77, #82), and the code's `AFTER-M`
markers. Each item was checked against the code on `main`; items already fixed are not listed.
Items marked *(verify first)* were recorded as open but not confirmed in the code: their card starts
by confirming them, and closes them with the evidence if they are already gone.

**The owner plays.** Nothing new: the M15 demo again, plus an enemy army that cannot climb a wall
tower, and the commander's `V` view on the hero.

**Done gate** (automated; plus the cumulative rule): every acceptance criterion of the approved
M16 cards passes, **and** `verify`, `verifySlow` and `verifySoak` are green on CI (not only on a
local rerun), with `nightly` and `full-ci` green on `main` for three consecutive runs.

**Acceptance** (owner): the review of the flake and gap list against this file, and a short session
for BLD-18 and CAM-08.

**Rules for this milestone.** Never weaken a check to get green: a wall-clock assertion becomes a
tick count or a load-guarded measurement, never a larger number; a flaky test gets its race fixed,
never a retry. Splits of large classes are pure moves, proven by unchanged state hashes and goldens.

**Retires.** No risk from the register.

**Size and critical path.** 17 cards (3 S, 11 M, 3 L), at most 66 card-days. QA-20 goes first:
the CI gates must be trustworthy before the rest can be proven green on CI.

---

## Cards

#### QA-20 · CI gates green and trustworthy
- **Value:** Every gate says what it claims, on CI as well as on the developer's machine (P4, P5 by
  proxy: what is not measured is not known).
- **In scope:**
  - `tools/ai_soak_reports.py:22` and its test still expect the case `twenty_seeds_of_normal_against_normal`,
    renamed by M10 to `twentySeedsOfTheMirrorsAcrossTheLevels` (`AiSoak.java:75`), so `complete-soak`'s
    evidence step is red on every branch (PR #66 re-review 2026-12-04; STATE item 38).
  - `:core:slowTest` hits its 20-minute timeout on 2-vCPU runners (`core/build.gradle:62-68`), so `nightly`
    and `verifySlow` cannot pass on CI. Shard it the way `:mod:runGameTestSlow` is sharded, with an aggregator.
    Raising the timeout is not a fix (STATE item 40; PR #77 review; M15 spec §8).
  - `perftests.prewarm_512_generated` timed out on the 2-vCPU runner, and `perf.yml`'s perfLong half is a
    180-minute job that M14 grew by about 24 minutes (M15 spec §8; M14 spec §10.4 item 8) *(verify first)*.
  - `tools/t7_perf_completion.py`, its test and `perf/t7-l6-completion.json` are run by no workflow: add them
    to `verify` or delete them (PR #34 re-review).
- **Out of scope:** new gates.
- **Acceptance:**
  1. `tools/tests` cover the current case name, and a stale name makes `ai_soak_reports.py` fail (L0).
  2. `nightly` runs `:core:slowTest` in shards that each finish under the unchanged 20-minute limit, and
     the aggregator fails if any shard is missing (D: a green `nightly` run on `main`).
  3. The perf workflow's jobs finish inside their limits on the hosted runner, or the job is moved to the
     self-hosted runner with the owner's word (D: a green `perf` run).
  4. No Python tool in `tools/` is run by no workflow (L0: a check in `verify`).
- **Tests:** L0, D · **Depends on:** — · **Size:** M · **Tier:** —
- **Status:** in_progress
- **Note:** 2026-12-19 — [M16 T1–T3](../milestones/M16-hardening.md#4-progress) passed the local
  evidence checks, a real seed 7 replay, all six slow shards (96 cases) and the isolated
  generated prewarm. Hosted full-ci and perf results are outstanding.

#### QA-21 · Race-free and load-proof tests
- **Value:** A red test means a defect, never a busy machine.
- **In scope:**
  - `decaytests.in_game` (M14) samples at match tick 10, while `Replication.sendBuildings` sends
    `building_state` only when the *server* tick is a multiple of 10 (`DecayTests.java:128-131`,
    `Replication.java:256`). The phase between the two counters decides the first sample, so it failed in
    1 of 5 full slow runs on `697a8c15` (PR #82 review, 2026-12-17). Fix: wait for the first
    `building_state` before the first decay sample.
  - `LobbyPreparationTests.java:285,383` assert `elapsed < 10_000` ms of wall time. They failed at
    10,011 ms in nightly 48183638541 and at 12.3 s in an M7 run.
  - `CameraTests.java:255` asserts coverage within 3,000 ms of wall time, with no load guard (STATE item 23).
  - `PerfTests` `mounted_cost` (`:340-348`) measures its foot phase, then its mounted phase. A CPU-speed
    change between them skews the ratio (1.77 under the simulated desktop). Interleave them, as
    `idle_300` does since M5 T18.
  - The server smoke's arrival latch flaked once (run 40037838166, eight walkers, 3.1 blocks from the
    place): reproduce under load and fix, or record the bound with evidence *(verify first)*.
- **Out of scope:** raising any limit.
- **Acceptance:**
  1. `decaytests.in_game` passes 20 of 20 full slow-batch runs on CI shards and under a local CPU-load
     generator (L3).
  2. The lobby and camera checks count ticks, or measure only under the perf-validity load guard
     (ADR-0026); none compares wall time with a constant on a shared runner (L3).
  3. `mounted_cost` interleaves its phases, and its ratio holds under the simulated desktop (L6).
- **Tests:** L3, L6 · **Depends on:** QA-20 · **Size:** M · **Tier:** —
- **Status:** in_progress

#### QA-22 · The test gaps the reviews named
- **Value:** Every guard the code relies on has a test that fails without it.
- **In scope:**
  - **From the M8 re-review (PR #66, minors A, E, F and nits).**
    - The `BlockFell` → `FxKind.BLOCK_BREAK` / `Audience.SeesCell` route has no test
      (`OutputAppliers.java:112,381`), and the audit row `design/m8-outbound-channels.md:59` cites a test
      that does not drive it.
    - `BodyEvents.canSee`'s fail-closed path has no test.
    - `TrackerRefresher`'s `applied` guard has no test (`:232-259`).
    - `VisionSystem`'s team-projection cache has no direct comparison with a fresh reprojection after an
      ally moves, a team locks or unlocks, and a restore.
    - Fogged variants of `GuardTest.anEnemyChargeAnUnknownOneAndOneselfAreRefused` and of `BuildCommandTest`'s
      NOT_OWNER case are missing.
    - The `FogTests` tick alignment may make two assertions vacuous *(verify first)*.
  - **From the M7 re-review (PR #34).**
    - No test makes a C2S handler throw (`C2sHandlers.java:57-70`).
    - No test covers the group-restore drop-then-reset path (`NetGateway.java:283-299`).
  - **From the M15 review (PR #82).**
    - No test compares the state hash of an uninterrupted run with a restore without slices after a
      summary page's last footprint is released (`MatchTerrain.java:~923`, `ReplaySeekTest`).
  - **From the fix-main review (2026-10-27).**
    - No differential test of the rest shortcut: state hashes with it on and off in a dense, settled scene.
    - `RestingGround`'s reliance on `SurfaceGrid.version()` rising with every change, and its slot reuse
      after a unit's removal, are untested.
    - `IdleBench` does not assert that its units settled.
- **Out of scope:** new behaviour.
- **Acceptance:**
  1. Each listed gap has a test, and the test is shown to fail when its guard is removed (L1, L2 or L3,
     one level per gap, named in the spec).
  2. The M8 audit table cites only tests that drive its rows (D).
- **Tests:** L1, L2, L3, D · **Depends on:** — · **Size:** M · **Tier:** —
- **Status:** in_progress

#### FOW-08 · Fog and terrain-secrecy cleanups
- **Value:** The fog stays fair and cheap, and its logs stay readable under a fault (P5).
- **In scope:**
  - **Fixes.**
    - `BodyEvents.canSee` logs a full stack trace on every failed call (`BodyEvents.java:159-165`): log the
      first, then rate-limit.
    - `trackerRefresher.tick()` runs with no catch (`StrategosServer.java:535`).
    - `FogTerrainService.PacketFilter.isClosed` takes the monitor of a `Collections.synchronizedMap(WeakHashMap)`
      on every outbound packet on every Netty thread (`FogTerrainService.java:170,185,239`). Make it
      lock-free, for example with a per-transport `volatile` flag, or consult it only for packets that
      carry terrain (PR #82 review).
    - Convert the terrain filter's inventoried `@Redirect` mixin (`ServerCommonPacketListenerImplMixin.java:16`)
      to MixinExtras `@WrapOperation` (M15 "Decisions taken", 2026-12-12).
    - Gate `Placement.footprintVisible` by `!legacyReplay`, or record why legacy AI replays may differ
      (`Placement.java:136`; PR #82 review).
  - **Decisions to record.**
    - `Seen.tick` and `BuildingMemoryState.Entry.lastSeenTick` (`:30`) mean "last changed", not "last
      observed". Rename or document them before any "seen N ago" display.
    - The `aiOmniscient` exemption is keyed by faction, not controller (`Ownership.java:34-39`), so a human
      in a Hard + `aiVision` faction is exempt too. Fix it or record it (STATE item 37).
    - `TeamVision` is referenced only by its own test, yet `kb/fog-contracts.md` lists it as integrated.
      Delete it, or test it against `VisionSystem.projectTeams`.
- **Out of scope:** new fog channels.
- **Acceptance:**
  1. A persistent `canSee` fault logs one stack trace and then a counted summary (L2).
  2. The packet filter takes no shared lock on a non-terrain packet: a JMH or L2 contention test with 32
     sender threads shows no monitor (L2).
  3. The mixin inventory lists `@WrapOperation`, and the terrain-secrecy GameTests pass unchanged (L3).
  4. The `aiOmniscient` exemption follows the decision taken, with a negative control (L1).
- **Tests:** L1, L2, L3 · **Depends on:** — · **Size:** M · **Tier:** —
- **Status:** done
- **Done:** 2026-12-19 · verifyFast and verify passed (421 GameTests, 834 mod tests). FogTerrainServiceTest held the logout monitor through 32 concurrent senders. BodyEventsTest, FogCommandTest, ScriptedPlacementTest and the engine inventory cover failure logging, AI policy, legacy placement and the wrapped send. See the [branch log](../branches/o-e-lytvynskyi-m16.md#log).

#### NET-10 · Ingress and damage-path hardening
- **Value:** Refused work is visible, and a misbehaving client stays bounded.
- **In scope:**
  - `MatchRuntime.damage()` returns a refusal (paused queue full, match over) that `BodyEvents.java:112` and
    `Protection.java:184` ignore: log it once per runtime.
  - The stale-epoch rate bucket tolerates 40 stale packets a second indefinitely (`NetIngress.java:85,138-150`):
    escalate to a disconnect after a bounded time, or record the bound (PR #34 re-review).
- **Acceptance:**
  1. A refused damage call is logged once per runtime (L2).
  2. A client sending stale-epoch packets forever is handled by the decided rule, with a control that an
     honest reconnect is not affected (L2).
- **Tests:** L2 · **Depends on:** — · **Size:** S · **Tier:** —
- **Status:** done
- **Done:** 2026-12-19 · verify passed, including MatchRuntimeDamageTest and NetIngressTest. One warning per runtime, 100 ticks to disconnect a continuous stale sender. Reconnect, overflow and rollover controls passed.

#### MAP-09 · The map pipeline's deferred minors
- **Value:** Authoring and starting maps never stalls the server or loses a package.
- **In scope:** the M12 review's deferred items (PR #77, 2026-12-07; STATE item 40):
  - **Server tick and the skirmish start.**
    - An authored map is read and parsed on the server tick (`FullSkirmishes.java:112,126-128`). Move it
      to the jobs executor, as generated maps are.
    - `FullSkirmishes.pending()` is one global slot with no deadline or cancel, so a hung generation blocks
      every skirmish and tutorial. Its failure paths have no tests: generation failure, a disconnect while
      queued, shutdown mid-generation, and changed templates.
  - **Authoring commands and export.**
    - `/strategos map` lets any creative non-op export to any id. It has no per-player namespace, no
      cooldown, no eviction of `MapDrafts` on logout (`MAX_DRAFTS = 64`, global), and no permission test.
    - `MapExporter` overwrites tiles in place, with the manifest written last. Write to a temporary
      directory, fsync it, then move it atomically.
  - **Production code and validation.**
    - The test-only synchronous `createGenerated*` helpers live in production `MatchRegistry` (`:169-185`).
      Move them to the test fixtures, and give `createConfiguredInArena` an L3 test.
    - `FullSetupPlan.create` does not check that pinned personalities exist (`:183-210`) *(verify first)*.
    - `SetupPresets.loadWithReport` has no production caller, so `FullSetupEditor` (`:272`) never shows
      skipped presets, and the next save drops them silently.
  - **Test gaps.** Export → restore with population, and `WorldReconciler`'s spent-treasure cleanup
    *(verify first)*.
- **Acceptance:**
  1. No authored-map IO runs on the server thread (L0: an arch test over the tick path).
  2. A hung or failed generation times out, cancels, and frees the slot. Each failure path has a test (L3).
  3. Export is atomic: a failure injected midway leaves the previous package intact (L2).
  4. Map commands enforce the namespace, cooldown and permissions, with a non-op negative control (L3).
  5. Skipped presets are shown to the player and kept on save (L2).
- **Tests:** L0, L2, L3 · **Depends on:** — · **Size:** L · **Tier:** —
- **Status:** in_progress

#### PERF-19 · Honest perf evidence
- **Value:** Every perf number is what it claims to be.
- **In scope:**
  - **PERF-15's counters (M8 minor J).** `crossBoundaryHits/Deaths` count every hit and death in the window,
    and `fogEdge` is asserted from the scene's own config (`PerfVerdicts.java:315-317`).
  - **Missing verdicts.**
    - `perf.yml` prints `VisionBench.moveAndRestamp` but sets no limit on it.
    - No M12 perf report validator exists (`tools/m12_perf_reports.py`).
    - `GeneratedMultiplayerScene` has no §1.6 D rows for its skipped budget A and `populationEveryTick`.
  - **Due re-runs.**
    - A quiet-Mac `:core:jmhCompare` on `main` after M15. It needs the owner's go.
    - Re-measure the client tick: `perf/client/m4pro.json` has not been re-measured since M10, and p50 sits
      at its 1 ms edge (STATE items 32, 40) *(verify first)*.
- **Acceptance:**
  1. PERF-15's counters count only boundary events, and `fogEdge` is measured, not configured (L6).
  2. Every printed benchmark has a limit or is removed (L0: a check of `perf.yml` against `perf/jmh-suite.json`).
  3. The M12 perf reports are validated like M11's (L0).
  4. `jmhCompare` on `main` is green on a quiet Mac, with the run's validity recorded (L6).
- **Tests:** L0, L6 · **Depends on:** QA-20 · **Size:** M · **Tier:** —
- **Status:** in_progress

#### PERF-20 · Hot-path costs the reviews found
- **Value:** Large matches stay inside budget A as content grows.
- **In scope:**
  - `AiView.units()` scans every unit handle, and the 5,000 `budget.spend` cap no longer bounds it
    (`AiView.java:278-292`). The M11 cost items are partly fixed by M13 T1: a view allocated per unit and a
    list built per view (M11 spec §10.4 item 2) *(verify first)*.
  - `TreasureStore.collect` scans every live entity each tick while any pile exists (`:167`). Add a spatial
    prefilter, and give it an L6 scene.
  - M13's static-world churn: 303 of 2,254 pages change hash with nothing happening, and publishing peaks at
    about 4 ms per tick in the cap variant (M13 spec §10.4 items 2–3) *(verify first)*.
- **Acceptance:**
  1. `AiView` scans are bounded by the budget, and its JMH bench improves or holds (L6).
  2. `collect`'s cost is independent of entities far from every pile (L1: an operation count; L6: the scene).
  3. A static world publishes no page whose content did not change (L1).
- **Tests:** L1, L6 · **Depends on:** PERF-19 · **Size:** M · **Tier:** —
- **Status:** in_progress

#### CORE-13 · Classes back under the size limit
- **Value:** Code a new developer can read; reviews that fit in one sitting.
- **In scope:**
  - Production classes over 800 lines on `main`: `MatchTerrain` (1,108), `RtsMode` (970), `CommandCard` (913),
    `RtsHud` (893), `StrategyScript` (866), `PlaySnapshot` (845), `MatchState` (839), `QueriesImpl` (820),
    `AiView` (808), `Placing` (803) and `Portals` (800).
  - The test harness `PerfTests` (1,421) and `PerfVerdicts` (1,061).
  - "Splitting is the next spec's first task" was promised at M9, M10, M13 and M14.
- **Out of scope:** behaviour changes.
- **Acceptance:**
  1. No production or harness class exceeds 800 lines (L0: a size check in `verify`, so it cannot drift again).
  2. Every golden journal, state hash and golden image is unchanged (L1, L3).
- **Tests:** L0, L1, L3 · **Depends on:** QA-20 · **Size:** L · **Tier:** —
- **Status:** in_progress

#### CORE-14 · Terrain and persistence correctness leftovers
- **Value:** A restart is indistinguishable from an uninterrupted match (P1).
- **In scope:**
  - `BuildingLife.destroy` leaves a demolished building's `y == 0` layer untouched in `editVoxel`, so demolished
    floors on uneven ground can differ across a restart (M3; M15 "Decisions taken" 2026-12-12) *(verify first)*.
  - A scenario slot with no lobby `civs` draws its palette while the lobby shows the default (M14 spec §10.4
    item 6) *(verify first)*.
  - Kept give-ups (followers, guards) are not counted, because `ladderRungs()[GIVE_UP]` counts failed orders
    only, so the crowd soak cannot see them (M14 spec §10.4 item 7) *(verify first)*.
- **Acceptance:**
  1. A building demolished on uneven ground hashes the same after a restart without slices (L1).
  2. The lobby and the match agree on a civ-less scenario slot's palette (L1).
  3. The crowd soak reports kept give-ups (L1).
- **Tests:** L1 · **Depends on:** — · **Size:** M · **Tier:** —
- **Status:** in_progress

#### BLD-18 · Wall towers closed to the enemy
- **Value:** Walls resist everything but siege, as BLD-14 promised (P4).
- **In scope:** a wall tower's stairs are open to every faction, so an enemy can enter the doorway, climb to the
  wall walk and drop inside (`WallTops.java`; M14 spec §1.6 row 23, §10.4 item 3). Add a per-faction doorway
  rule to path search and motion. Allies may pass if the diplomacy rules say so.
- **Acceptance:**
  1. An enemy unit's path never uses a tower's stairs, and its motion cannot enter the doorway. Controls: the
     owner's units and allies' units can (L1).
  2. In game, an enemy army ordered inside a wall goes round it or attacks it, and never climbs it (L3).
- **Tests:** L1, L3 · **Depends on:** — · **Size:** M · **Tier:** —
- **Status:** in_progress

#### ORD-09 · Force attack on one's own unit in locked teams
- **Value:** Orders do what ORD-05 says (P3).
- **In scope:** in locked teams a forced `Attack` on one's own unit is refused, because `alliedFactions(f, f)`
  is true (`AttackRule.java:113,132-134`), while ORD-05 says force attack covers one's own units (PR #34
  re-review). Exempt the own faction, or record the deviation in ORD-05.
- **Acceptance:**
  1. The decided rule holds, with a control for an ally's unit (L1).
- **Tests:** L1 · **Depends on:** — · **Size:** S · **Tier:** —
- **Status:** in_progress

#### UI-22 · Replay browser follow-ups
- **Value:** Replays of modded matches play, and opening one never freezes the client.
- **In scope:**
  - The replay browser uses the default `RuleCatalogue` (`StrategosClient.java:267`), because custom
    catalogues are not persisted with the archive.
  - `RtsMode.openReplay` decodes archives synchronously on the render thread (`RtsMode.java:474-483`).
  - Both were accepted for M15 (M15 "Maintainer follow-ups" 1; "Decisions taken" 2026-12-12).
- **Acceptance:**
  1. A replay recorded with a custom catalogue plays back with that catalogue (L2).
  2. Decoding runs off the render thread, with a progress state and cancel (L3; L4 with consent for the screen).
- **Tests:** L2, L3, L4 · **Depends on:** — · **Size:** M · **Tier:** —
- **Status:** in_progress

#### DATA-06 · Content and scenario diagnostics follow-ups
- **Value:** Content authors see every mistake at load time.
- **In scope:** M15's content follow-ups (M15 "Maintainer follow-ups" 2) *(verify first)*:
  - diagnostics for unknown keys;
  - retiring the speculative content aliases;
  - campaign carry-over;
  - reporting a scenario rejected for lying outside the arena.
- **Acceptance:**
  1. An unknown key is reported with its file and path (L1).
  2. An out-of-arena scenario is rejected with a message the player sees (L2).
  3. Campaign carry-over follows the decided rule (L1).
- **Tests:** L1, L2 · **Depends on:** — · **Size:** M · **Tier:** —
- **Status:** done
- **Done:** 2026-12-19 · CampaignDefTest and ContentSchemaTest cover incoming flags, canonical fields and unknown keys. CampaignValidationTest checks the resource, exact JSON Pointer and player diagnostic. FullSetupPlanTest refuses the script before producing commands.

#### CAM-08 · The commander's first-person view on the hero
- **Value:** First person shows the commander's own body (P2).
- **In scope:** `CommanderService.java:165` (`AFTER-M14`): `V` on the faction's hero needs an observer-on-a-body
  avatar and camera binding. Today it falls back to a drop at the camera's focus (M14 spec §1.6 row 22,
  §10.4 item 5).
- **Acceptance:**
  1. `V` binds the player's view to the hero's body and follows it, and leaving restores the camera (L3).
  2. The view frames the hero's surroundings correctly (L4, with consent).
- **Tests:** L3, L4 · **Depends on:** — · **Size:** L · **Tier:** —
- **Status:** in_progress

#### QA-23 · Records and documentation drift
- **Value:** The documents tell the truth about the code.
- **In scope:**
  - **ADRs.** The ADR index lists 0025 and 0033 as `Proposed` while the files say `Accepted`, and two files
    carry the number 0028 (`docs/adr/README.md:36,47`).
  - **Milestone specs and cards.**
    - The M10 spec still describes `AFTER-M8` as open (`:22,170,395,564`).
    - PERF-11 is still `in_progress`, though M14's quiet-Mac run meets the re-based bound (STATE items 39, 41).
  - **Repository hygiene, listed for the owner** (deleting someone else's branch needs the owner's word):
    - leftover remote branches: `dev/lev1pes/m12-*-check`, `m12-startup-regression`, `m15-cloud-check`,
      `m15-claim` and `dev/o-e-lytvynskyi/long-runs`;
    - worktrees outside `../strategos-wt`.
- **Acceptance:**
  1. `roadmap.py check` and `claims.py check` are green, and a new check fails on a duplicate ADR number or
     an index status that differs from the file (L0).
- **Tests:** L0, D · **Depends on:** — · **Size:** S · **Tier:** —
- **Status:** done
- **Done:** 2026-12-19 — M16 T23. `RoadmapTest` caught the duplicate and both status mismatches
  before correction. The index now matches 36 records. Roadmap and claim checks pass. See
  [the remote branch and worktree inventory](../branches/o-e-lytvynskyi-m16.md#for-the-owner).

#### QA-24 · Dependency alerts triaged
- **Value:** Known vulnerabilities are either fixed or consciously accepted.
- **In scope:**
  - Dependabot reports 36 alerts on `main` (1 critical, 16 high).
  - The bump pull requests #48–#52 have been open since 2026-11-01.
  - 38 advisories sit in game-pinned libraries (Netty, LZ4, Log4j, Guava) and are accepted until
    Minecraft or NeoForge moves (STATE items 25, 35).
  - Merge or close each bump. Record every accepted advisory with its reason, in a file
    `dependency-review` reads.
- **Acceptance:**
  1. No Dependabot alert stays open without a recorded decision. `verify` and `dependency-review` are green
     after the bumps (D).
- **Tests:** L0, D · **Depends on:** — · **Size:** M · **Tier:** —
- **Status:** in_progress
- **Note:** 2026-12-19 — [Inventory and decisions](../security.md#31-pinned-advisory-decisions)
  checked against 36 current alerts. Bump disposition and hosted evidence remain open.

---

## Not in this milestone (product scope: the owner's word first)

These were also found during development, but they are new behaviour or wait for a decision, so they
are proposals, not M16 cards:

- **The AI does not use M14's mechanics:** catapults, walls, trade, corrals, ships, heroes, relics and sacred
  sites (M14 spec §1.5, §10.4 item 4). Recommended as its own card, size L, in a later AI milestone.
- **Personality balance:** aggressive vs economic wins 17–60 of 200, and five of six pairs fall outside 60–140.
  The owner accepted this for M11 and asked for a card (M11 spec §10.4 item 3).
- **The `depth` block** (City, tree, march, charge, veterans) is off in the shipped script until the ladder can
  afford it (M10 and M11 specs §10.4 item 3).
- **Part E, `m14-civs`:** CIV-02, CIV-03, ART-04, ART-05, the QA-16 four-civilisation matrix, and CIV-04's
  binding of landmarks and mercenaries. It is blocked by decision D-03 (civilisation themes).
- **QA-14:** the floating-platform gate (M7 T24), on its own claim, due at the formal MVP exit or 2027-Q2.
- **The owner's own steps:**
  - golden sign-offs that keep cards `in_progress` (`m14_goldens`, `m15_replay_ui`, Linux `m12_*`, Mac
    `m11_goldens`, `m8_goldens` on a real GPU);
  - the L7 demos and playtests of M0–M15.

**Not a card: the maintainer's records.** M14's and M15's merge records were folded into `main` with this
milestone's proposal (2026-12-18).
