# M15 on dev/lev1pes/m15

**Developer:** lev1pes (Antigravity) · **Branch:** dev/lev1pes/m15 · **Work:** M15 · **Base:** main @ 484b3cba · **Claimed:** 2026-12-05 · **Status:** in progress

**Note:** Converts `lev1pes`'s merged reservation ([PR #72](https://github.com/o-e-lytvynskyi/strategos/pull/72)) into an active M15 claim per the owner's assignment recorded in `o-e-lytvynskyi-m13.md` ([PR #73](https://github.com/o-e-lytvynskyi/strategos/pull/73): «м15 на того, кто делает м12, м13 на того, кто делает м11»). On 2026-12-05 the user explicitly authorized autonomous M15 development, taking recommended design decisions, pushing verified green tasks to `dev/lev1pes/m15` without waiting for claim merge or card approvals, and imposed a cloud-only testing restriction («тесты в облаке»: all Gradle builds/tests run in cloud CI, not locally). All eight M15 cards remain `proposed` in `ROADMAP.md` and `docs/roadmap/M15-long-tail.md` pending formal owner approval. The frozen claim-only PR head is `dev/lev1pes/m15-claim` (`efead2a1`); this authorization does not include merging into `main` or waiving gates.

## Now

- **Milestone:** M15 Long tail, 11 of 18 tasks done (T1–T11 done and pushed; T12 compat/perf checks dispatched on `b971306d`); spec [M15-long-tail.md](../milestones/M15-long-tail.md).
- **In progress:** M15 T12 (`FOW-06` compat/perf verification in cloud CI) and T13–T14 (`MATCH-12` scenarios & campaigns with merged M12 `UI-18`) since 2026-12-08.
- **Last finished task:** T10–T11 (`FOW-06`, 2026-12-08).
- **Next task:** Close T12 once compat/perf complete, complete T13–T14 (`MATCH-12`), then T15 (`CIV-04`), T16 (`AUD-03`), T17–T18 (demo/L4, full gates, review & PR).
- **Merged from main last:** `15d6787e` (2026-12-08).

## Depends on unfinished work

From the pre-claim dependency assessment (`strategos-dev` §2a step 0). Existing completed foundations (M0–M10) are reused on `main`.

| Milestone | What this work needs from it | Plan: independent / against a contract / after | `AFTER-M<n>` markers |
|---|---|---|---|
| M12 (`lev1pes`, in progress) | `UI-18` tutorial/scenario integration for `MATCH-12` | Core trigger/condition/action engine, objective tracker, and campaign format are **independent**; tutorial/scenario hook is built **against a contract** | `AFTER-M12` at the `UI-18` integration seam |
| M14 (unclaimed, proposed) | `CIV-02` / `CIV-03` four final civilisations for `CIV-04` mechanics and 4-civ `QA-16` balance matrix | Generic rule-seam variants (`PHASE` landmark advancement, premium-resource mercenary recruitment), `AiHint`s, AI support, and probe-civ L1/L3 tests are **independent** on M10's `CIV-05` foundation; binding to M14's four civs and running the 4-civ `QA-16` matrix is **after** M14 | `AFTER-M14` on `CIV-03` binding and 4-civ `QA-16` matrix |
| M15 card approvals (owner) | All eight M15 cards (`MATCH-12`, `MATCH-13`, `FOW-06`, `CIV-04`, `DATA-05`, `UI-19`, `NET-07`, `AUD-03`) are `proposed` | Spec is written first; code tasks start **after** owner approval of each card | Not applicable |

`MATCH-13` (`CORE-11`, `MATCH-04`), `FOW-06` (`FOW-05`), `DATA-05` (`DATA-03`, `CIV-01`), `UI-19` (`UI-17`), `NET-07` (`NET-02`, `FOW-02`), and `AUD-03` (`UI-21`) have all roadmap dependencies `done` on `origin/main @ 484b3cba` and are ordered ahead of dependent slices.

## Log

Newest first; one entry per session in the worklog's shape.

### 2026-12-08 — M15 origin/main merge & T6–T7 (`NET-07`)

- **M15 · Merge `origin/main` (`15d6787e`)** — Merged M11 adaptive AI ([PR #75](https://github.com/o-e-lytvynskyi/strategos/pull/75)), `t3-orchestration` ([PR #76](https://github.com/o-e-lytvynskyi/strategos/pull/76)), and M12 maps/setup/tutorial ([PR #77](https://github.com/o-e-lytvynskyi/strategos/pull/77)) into `dev/lev1pes/m15` (`232b2d99`), preserving M15 `UI-19` localisation and `PaletteMode` in extracted `HudSelectionPanel` and `RtsOutlines`. Cloud `verify.yml` run [47941581947](https://github.com/o-e-lytvynskyi/strategos/actions/runs/47941581947) at snapshot `4a7079d4` passed in 6m21s with 0 failures/errors/skipped (`:core:test` 3,573, `:mod:test` 596, `archTest` 13, `soak` 200, `replayJournals` 73, `smoke` 5, GameTests green). Note: M12 (`UI-18`) is now merged on `dev/lev1pes/m15`, retiring the `AFTER-M12` wait for `MATCH-12`.
- **M15 T10–T11 · FOW-06 terrain secrecy, `Placing.world` fix and `FogGate` zero-alloc** — `FOW-06` (`proposed` pending owner approval); fixed `Placing.world` (#37B) to project viewer-safe placement occupancy/centres/floors from current visibility + `BuildingMemory` and enforce `hasPlacementSight` on commit (`PlaceBuildingRule`, `PlaceWallRule`) so blind probes cannot distinguish hidden enemy buildings (`FogQueryAuthorityTest`); removed `Channel.values()` and `Evidence` allocations from `FogGate.canSee` -> `FogAudience.allows(Channel, ...)` (#37C, `FogAudienceTest`, `FogGateTest`); added match-start `FogTerrainBaseline` + `FogTerrainService` + detached-chunk `FogChunkPacket` masking (blocks, block entities, heightmaps, sky/block light, auxiliary light, bundles) via minimal inventoried mixins (`ServerCommonPacketListenerImplMixin` + `SectionBlocksUpdateAccessor`, routed strictly through `NetGateway` B6 single-sender boundary and registered in `strategos.mixins.json`, `engine-surface.json`, and `docs/04-architecture.md` §2.5); added reveal resync and L2/L3 tests (`FogTerrainServiceTest`, `FogTests.fogTerrainBlockChangeSecrecy` & `fogTerrainRejoinReceivesSnapshot` with `@AfterBatch` in `StrategosGameTests`). Cloud `verify.yml` run [48097133834](https://github.com/o-e-lytvynskyi/strategos/actions/runs/48097133834) at snapshot `b971306d` passed all 4,850 XML tests with 0 failures/errors/skipped (`:core:test` 3,586, `:core:soak` 200, `:core:replayJournals` 73, `:mod:test` 607, `:mod:archTest` 13, `:mod:gametest` 366, `:mod:smoke` 5). Dispatched T12 cloud checks (`verify.yml compatibility=server` Lithium & `perf.yml m8=true` 4×150 budget A) on `b971306d`; Sodium client compat runs in T17 `scenario.yml` (note: Moonrise is not pinned in `gradle/libs.versions.toml`, and transport-boundary packet filtering is chunk-engine agnostic).
- **M15 T8–T9 · MATCH-13 replays, seeking and playback HUD** — `MATCH-13` (`proposed` pending owner approval); added binary-search `Journal.segmentIndexForTick`, `ReplayDriver.seekToTick` returning `SeekResult` with boundary checkpoint verification, incremental v2 full-match `DiskJournal` archival (`StrategosConfig.recordFullReplays`, default `true`, 128 MiB cap, atomic replace while preserving bounded `journalRingMinutes` RAM ring), `:core:replaySeekPerf` wired into `verifyPerf` and `perf.yml`, pure-core `ReplayBarModel` + `ReplayPlaybackController` + `HudLayout` replay bar geometry, `ReplayBrowserScreen` + `ReplayMap` + `RtsHud`/`RtsScreen`/`RtsMode` read-only playback with command lockout and camera controls, `en_us.json` localisation, and L1/L2 tests (`ReplaySeekTest`, `JournalArchiveTest`, `DiskJournalArchiveTest`, `ReplayLayoutTest`, `core/client/replay/*`). Cloud `verify.yml` run [47957198764](https://github.com/o-e-lytvynskyi/strategos/actions/runs/47957198764) at snapshot `6f73cadb` passed all 4,841 XML tests with 0 failures/errors/skipped (`:core:test` 3,582, `:core:soak` 200, `:core:replayJournals` 73, `:mod:test` 604, `:mod:archTest` 13, `:mod:gametest` 364, `:mod:smoke` 5). L6 `:core:replaySeekPerf` (`< 5 s`) runs in T18 `perf.yml`, and L4 replay HUD golden runs in T17 `scenario.yml`.
- **M15 T6–T7 · NET-07 spectators and observers** — `NET-07` (`proposed` pending owner approval); implemented `ObserverScope` (`ALL` / faction-team vision), `LobbyConfiguration.Kind.OBSERVER`, wire codecs (protocol v11 + fuzz corpus), `MatchRoster` save/load with legacy `ALL` fallback, `NetGateway`/`C2sHandlers`/`CommanderGuard` `IngressReason.OBSERVER` command & ping denial, scoped `Replication`/`FogGate`/`TrackerRefresher`/`OutputAppliers` (`VisionDeltaPayload` allowing `FACTION, PLAYER` in `m8-outbound-channels.md`), client lobby/HUD handling + `en_us.json`, and L1–L3 tests (`ObserverScopeTest`, `FogGateTest`, `LobbyLaunchPlanTest`, `MatchRosterTest`, `LobbyWireTest`, `FogTests` `observer_commands`/`observer_vision` with `@AfterBatch` hooks in `StrategosGameTests`). Cloud `verify.yml` run [47951704881](https://github.com/o-e-lytvynskyi/strategos/actions/runs/47951704881) at snapshot `8670cc61` passed all 4,831 XML tests with 0 failures/errors/skipped (`:core:test` 3,575, `:core:soak` 200, `:core:replayJournals` 73, `:mod:test` 601, `:mod:archTest` 13, `:mod:gametest` 364, `:mod:smoke` 5).
- **Next:** T10–T12 · `FOW-06`: `Placing.world` fog-leak fix, `FogGate` zero-alloc, match-start terrain snapshot, chunk/block-change gating mixins, compat & 4×150 perf.

### 2026-12-06 — M15 T4–T5

- **M15 T4–T5 · UI-19 localisation, colour-blind palettes and HUD scale** — `UI-19` (`proposed` pending owner approval); added 67 `strategos.*` entries to `en_us.json` (344 total, duplicate-free), externalised client UI strings via shared `HudCardPresentation.tr` in `HudBanners`, `HudBuildingCard`, `HudCardPresentation`, `ResourceBarSegments`, `RtsHud`, `RtsMode`, and `RtsScreen`, added `LocalisationCompletenessTest` (2/2 L2), added `PaletteMode` (`DEFAULT`, `DEUTERANOPIA`, `PROTANOPIA`, `TRITANOPIA`, `HIGH_CONTRAST` with Viénot 1999 separation in `PaletteModeTest` 5/5 L1) wired across `StrategosClient`, `FactionPalette`, `UnitRenderer`, `HudBuildingCard`, `RtsMinimap`/`MinimapImage`, and `BorderRenderer`/`BorderGeometry`, and added `paletteMode` + `hudScale` (`0.75..1.50`) in `StrategosClientConfig` and `HudLayout` (`HudLayoutTest` 6/6 L1). Cloud `verify.yml` run [47579656331](https://github.com/o-e-lytvynskyi/strategos/actions/runs/47579656331) at snapshot `f40ecb5e` passed 4,385 XML tests with 0 failures/errors/skipped (`:core:test` 3,228, `:mod:test` 511, `archTest` 13, `soak` 200, `replayJournals` 73, `smoke` 5, GameTests 355).
- **Next:** T6 · NET-07: observer slots, team/all scopes and command denial.

### 2026-12-05 — M15 T3

- **M15 T3 · External unit packs, dynamic skin lint and authoring guide** — `DATA-05` automated AC#1–3 satisfied (`proposed` pending owner approval); added `TemplateLint.isAllowedSkin` for external `<namespace>:<path>` unit skins while rejecting unknown `strategos:` skins, wrote [content-authoring.md](../content-authoring.md) covering every content section, and verified `ExternalDataPackTest` (2/2 L2) and `contenttests.external_data_pack_unit_loads_and_plays` (L3, 0.090s) in cloud `verify.yml` run [47558729720](https://github.com/o-e-lytvynskyi/strategos/actions/runs/47558729720) at snapshot `2c06a4cd` (4,377 tests passed, 0 failures/errors/skipped, 8m11s).
- **Next:** T4 · UI-19: localisation externalisation and completeness check.

### 2026-12-05 — M15 T2

- **M15 T2 · Schema versioning, migrations and author diagnostics** — `DATA-05` (`proposed` pending owner approval); added `ContentSchema` (`schemaVersion` 0→1 migrations for templates, techs, civs, and scenarios, stripping `schemaVersion` before canonical `TemplateSet` hashing, rejecting invalid/future versions at `/schemaVersion`, and deterministic Levenshtein typo suggestions in `Fields`, `TechDef`, and `StartKit`). Cloud `verify.yml` run [47558729720](https://github.com/o-e-lytvynskyi/strategos/actions/runs/47558729720) at snapshot `2c06a4cd` passed 4,377 XML test cases with 0 failures/errors/skipped (`ContentSchemaTest` 4/4 L1, `ContentSchemaModTest` 3/3 L2, `:core:test` 3,222, `:mod:test` 509, `archTest` 13, `soak` 200, `replayJournals` 73, `smoke` 5, GameTests 355 in 142s, total run 8m11s).
- **Next:** T3 · DATA-05: external unit packs, dynamic skin lint and authoring guide.

### 2026-12-05 — M15 T1

- **M15 T1 · Specify M15 and dependency plan** — Wrote `docs/milestones/M15-long-tail.md` (18 tasks, independent cards ordered before `AFTER-M12`/`AFTER-M14` integration, all 8 cards kept `proposed`); `roadmap.py check` and `claims.py check --base origin/main` passed with 0 problems.
- **Next:** Await `Claim: M15` PR merge and owner card approvals before starting T2 (`DATA-05`).

### 2026-12-05 — M15 claim

- **M15 · claim** — Converted `lev1pes-m15.md` from `reserved` ([PR #72](https://github.com/o-e-lytvynskyi/strategos/pull/72)) to `claimed` on `dev/lev1pes/m15` (base `main @ 484b3cba`, frozen claim PR head `dev/lev1pes/m15-claim`) with pre-claim dependency plan; isolated worktree keeps active M12 WIP untouched.
- **Next:** T1 · Specify M15 (`docs/milestones/M15-long-tail.md`), then await `Claim: M15` PR merge and owner card approvals.

### 2026-12-04 — Future M15 reservation

- **Request** — Reserve M15 for lev1pes on the user's explicit request; preserve the active M12 working copy.
- **Conflict check** — No existing M15 branch-file claim/reservation or open claim pull request on the checked main revision.
- **Next:** Maintainer/owner review of this claim-only reservation; no development starts here.

## For the owner

1. Merge the `Claim: M15` pull request (`dev/lev1pes/m15-claim`, editing `docs/branches/lev1pes-m15.md` only).
2. Approve or select which of the eight `proposed` M15 cards (`MATCH-12`, `MATCH-13`, `FOW-06`, `CIV-04`, `DATA-05`, `UI-19`, `NET-07`, `AUD-03`) should enter implementation (recommendation: approve the six dependency-ready cards plus `MATCH-12` core and `CIV-04` seam-level foundations; hold `CIV-04` 4-civ binding for M14).
3. Confirm M15 scope/product choices recorded in the spec: including the `Placing.world` fog-leak fix in `FOW-06` (per `STATE.md` #37), whether Moonrise should be pinned in the compat catalog or verified via existing `-Pcompat` plus fallback, `CIV-04` chosen signature mechanics (landmarks and premium-resource mercenaries), and clean-room original audio sourcing for `AUD-03`.

## Decisions taken

- 2026-12-05 · Continue M15 autonomously and push verified green tasks to `dev/lev1pes/m15` — explicitly authorized by the user in chat («делай дальше, решения сам принимай. ненужно ниче ждать»); keep `dev/lev1pes/m15-claim` frozen at `efead2a1` and keep cards `proposed` until formal owner approval — reversible by stopping branch work or declining at review.
- 2026-12-05 · Convert the merged `reserved` file into a `claimed` branch file on frozen head `dev/lev1pes/m15-claim` and write `docs/milestones/M15-long-tail.md` first while keeping cards `proposed` until owner approval — follows `strategos-dev` §2a/§4 and the owner assignment in `o-e-lytvynskyi-m13.md` — undo by releasing the claim or editing the spec.
- 2026-12-04 · Propose `reserved`, rather than starting a whole-milestone implementation claim — M15 is future work with proposed cards and unfinished dependencies — undo by declining the reservation or releasing it through the normal process.

## Pitfalls

- None; no code or runtime changes.

## Review

Pending maintainer/owner review of the M15 claim and spec.
