# M8 runtime on dev/lev1pes/m8

**Developer:** lev1pes · **Branch:** dev/lev1pes/m8 · **Work:** M8 T7–T12 · **Base:** dev/lev1pes/m8-foundations @ 786caf8f + main @ c138b66e · **Claimed:** 2026-12-01 · **Status:** in progress

**Note:** the operator explicitly requested full M8 implementation on 2026-12-01 and instructed that the formal claim be submitted only after M8 is implemented. This overrides the normal pre-development claim wait for this work. No claim pull request has been submitted. M7 is delivered by PR #34; the tested T1–T6 foundations from PR #61 are included without changing that separate branch. Independent review and human merge remain required.

## Now

- In progress: T10 fog-fair observed AI scouting and balance since 2026-12-03 (all test/verification gates execute in GitHub Actions cloud per operator instruction).
- Done: T7 (authoritative team vision, query/command visibility boundaries, targeted AT-based re-tracking and stationary/allied/role L3 controls), T8 (live building memory, schema 9 persistence, pre-cap fog projection, minimap ghosts and L3 save/reload controls), and T9 (`FOW-05` done: all-channel guards, `PlayLevelSoundEvent.AtEntity` sound backstop, operator-only path particles, `HudMemory` sight-loss revocation, `CaptureRule` fog guard, M9 `strategos:territory` fog masking, full 22-S2C/17-vanilla audit, and L3 mock-player positive/negative controls verified green on cloud `verify.yml` run `46919976010`).
- Formal claim and final hand-in remain deferred until full M8 implementation is complete as instructed by the operator. Keep this branch pushed at green checkpoints; do not write main's STATE/worklog or merge either PR.

## Depends on unfinished work

| Dependency | State and plan |
|---|---|
| M6 vision, AI observations, client shroud/minimap | Delivered on main; adapt the actual APIs rather than replacing them |
| M7 diplomacy, recipients, commander isolation, network budgets, PERF-10 | Delivered by PR #34 at c138b66e; included in this branch |
| M8 T1–T6 | Own tested foundations from 786caf8f / PR #61, included; preserve the separate foundation hand-in |
| Final human acceptance | Produce the complete automated/visual evidence and an honest two-client protocol; do not invent playtest observations |

## Verification sections

| Section | Type / complexity | Dependency | Acceptance |
|---|---|---|---|
| T7 team vision and tracking | Core + engine adapter, high | Delivered M6/M7 | Authoritative shared sight/exploration; hidden bodies never paired; reveal <=6 ticks / hide <=15; only flipped pairs refreshed; real chunk/standing-viewer/role controls |
| T8 memory/save/client ghosts | Persistence + presentation, high | T7 | Observed state only; same-tick clears, save/reload, minimap ghosts and inspected client frames |
| T9 every outbound channel | Security + transport, high | T7 | Exact sender inventory and per-channel hidden/visible real packet tests, with documented accepted leaks |
| T10 AI scouting | Simulation + balance, high | T8 | Observed-only orders, scouting all starts within five minutes, Normal wins >=124/200 against Easy |
| T11 performance | Measurement, high | T7–T10 | Full 20-minute 4x150 and 2x stress A–E; valid CPU/JMH evidence with unchanged budgets |
| T12 client/acceptance | Integration + visual, high | T8–T11 | Vanilla/Sodium/Iris/Moonrise coverage, inspected frames, honest two-client acceptance record and no open P0/P1 |

## Log

### 2026-12-03 — M8 T9 complete (`FOW-05` done)

- **M8 T9 · All-channel guards, backstops, audit and mock-player controls** — `FOW-05` done. Added `BodyEvents.onUnitSound` (`PlayLevelSoundEvent.AtEntity` backstop cancelling server `UnitEntity` sound broadcasts), restricted `InspectCommands.showPath` particles to the invoking operator `ServerPlayer`, fixed `HudMemory` to revoke cached HP entries when units leave sight (`HudMemoryFogTest`), added fog visibility guard to M9 `CaptureRule`, resolved M9 `AFTER-M8` item #9 by masking unexplored enemy tiles in `Replication.fogTerritory` to `TerritoryGrid.NEUTRAL` (with `TerritoryFeed.offer(..., checkDiff)` streaming newly explored tiles), completed the 22-S2C + 17-vanilla audit in `docs/design/m8-outbound-channels.md`, and added three mock-player positive/negative L3 GameTests in `FogTests`.
- Cloud `verify.yml` run `46919976010` (`75dbac20`, `ubuntu-24.04`) PASS in 7m 34s: 4,350/4,350 tests passed (0 skipped, 0 failed), including Spotless, ArchUnit, L2 `PayloadAudienceTest`/`FogOutboundAuditTest`, all 354 L3 GameTests, and all L5 server smoke/restart/arena/jar gates.
- **Next:** T10 fog-fair observed AI scouting, persisted start tracking and 200-seed Normal-vs-Easy balance gate (`AI-07`).

### 2026-12-02 — M8 T7, T8 complete and merged with M9/M10

- **M8 T7, T8 · Team vision, targeted re-tracking, building memory and persistence** — FOW-02, FOW-03 in progress (automated L0–L3/L5 gates green; L6 perf and L4 visual goldens remain in T11/T12). Fixed `BuildingMemories` ordered clears (`TreeSet`), zero-boxing per-faction primitive digest for `@HotPath` `StateHasher`, `WeakReference#refersTo` instance-identity checks in `TrackerRefresher` (zero ErrorProne suppressions), pre-cap fog filtering in `ReplicationService` and `Replication` (with >64 deposit, >512 building and >512 visible-memory exclusion regressions), `engine-surface.json` / `docs/04-architecture.md` payload inventory and `updatePlayer`-hook absence check.
- Merged `origin/main` @ `7cd8bcd9` (M9 territory/capture/garrison, M10 civilisations/PlayState/depth, `core-test-budget`). Fixed cross-platform path separator in `TemplateIdLiteralTest` and schema-9 assertions in `AbilitySnapshotTest` / `FormationSnapshotTest`. Added L3 GameTests `FogTests.alliedVisionPairsEnemyForStationaryViewerAndUnpairsOnRetreat` and `FogTests.buildingMemoryAndSharedExplorationSurviveSaveAndLoad`, and updated pre-M8 tests (`NetTests`, `CoopReplicationTests`, `RecipientFxTests`, `BuildingTests`, `ReplicationTests`) for authoritative team vision and fail-closed `FogGate`.
- Full unfiltered `./gradlew verify` PASS in 7m 2s (3,203 core tests, all `:mod:test` and `:mod:archTest`, 351/351 L3 GameTests, L3 wall time 231.8 s on 6-core Windows host, all L5 server smoke/restart/arena/jar/harness gates green).
- **Next:** T9 all-channel guards, vanilla backstops, M9/M10 channel audit and mock-player controls (all subsequent tests run in GitHub Actions cloud per operator instruction).

### 2026-12-01 — Full M8 authorized after M7 delivery

- Fetched main c138b66e and verified it is the merge of PR #34. Created a separate runtime branch from the tested foundations; merged main at 5bdad5c9. Resolved only the KB index conflict by retaining both sets of entries.
- The operator waived a preliminary claim and requested all M8 work; no new claim or unfinished hand-in PR is opened. Baseline fast checks, independent core/runtime mapping and actual engine API verification run before implementation.

## Decisions taken

- 2026-12-01 · Keep the completed foundations PR #61 stable and implement remaining M8 on dev/lev1pes/m8. Formal claim is deferred by direct operator instruction. Undo by stopping/releasing this runtime branch, never rewriting foundation or main history.
- 2026-12-01 · Reuse delivered M6 vision/exploration and M7 authority/recipient boundaries; do not create parallel fog state or give grants private sight. Record concrete T7–T12 subdivisions before code changes.
- 2026-12-03 · Resolve M9 `AFTER-M8` item #9 (`strategos:territory` under fog) by masking unexplored enemy territory tiles to `TerritoryGrid.NEUTRAL` per viewer while keeping own/allied tiles, explored tiles, observer views and revealed maps intact; `TerritoryFeed` streams newly explored tiles at `SUMMARY_EVERY`. Undo by reverting `Replication.fogTerritory` and `TerritoryFeed.offer`.

## For the owner

- Final public/release decisions, human acceptance and every merge remain separate from delegated working decisions. No main merge or external release is performed by this session.
- Local Windows 6-core `verify` wall time reached 7m 2s (L3 wall time 231.8 s against the 180 s budget target); cloud Linux `verify` wall time will be reported with T9–T12 gates. No check was moved or skipped.

## Review

Pending independent review of completed runtime slices.
