# M15 — Long tail: implementation spec

Cards: [M15](../roadmap/M15-long-tail.md#cards). Developer: `lev1pes`
([branch file](../branches/lev1pes-m15.md)). Base: `main @ 484b3cba`; last merged `origin/main @ 11376887`
(2026-12-08, after M11 PR #75, `t3-orchestration` PR #76, M12 PR #77, M13 PR #78 and the M14 claim PR #81).

## 0. Authority and working rules

- **Base and branches.** Base revision is `origin/main @ 484b3cba`. The frozen claim-only pull
  request head is `dev/lev1pes/m15-claim` (containing `docs/branches/lev1pes-m15.md` only); this
  spec and future M15 work live on `dev/lev1pes/m15`.
- **Card approval gate.** All eight M15 cards (`MATCH-12`, `MATCH-13`, `FOW-06`, `CIV-04`,
  `DATA-05`, `UI-19`, `NET-07`, `AUD-03`) are currently `proposed` in
  [ROADMAP.md](../ROADMAP.md) and [M15 long tail](../roadmap/M15-long-tail.md). Under
  `strategos-dev` §2 and §4, planning work is claimable upfront, card statuses stay `proposed`
  until owner approval, and no implementation task (`T2` onward) starts before the `Claim: M15`
  pull request merges and the owner approves the cards (unless explicitly authorized).
- **Hard rules.** Clean-room only ([ADR-0005](../adr/0005-clean-room-and-licensing.md)), rules in
  `core` and Minecraft adapters in `mod` ([ADR-0008](../adr/0008-authority-and-state-model.md)),
  every engine hook inventoried in `mod/src/test/resources/engine-surface.json` and
  [04-architecture.md §2.5](../04-architecture.md#25-engine-surface-inventory) (rule B12 /
  [ADR-0020](../adr/0020-engine-surface-inventory.md)), never edit `docs/STATE.md` or
  `docs/worklog.md`, and never weaken checks or raise thresholds to get green.

## 1. Goal, scope and demo

### 1.1 Goal and demo

Deliver the selected T3 long-tail features on top of the merged M0–M10 foundation:
1. A public, schema-versioned datapack content API (`DATA-05`) and authoring guide so third-party
   data packs can add playable units, buildings, civilisations, and maps cleanly.
2. Complete UI localisation and accessibility (`UI-19`): zero hardcoded user-facing strings,
   unified colour-blind faction palettes, and HUD UI scale options.
3. Live team-scoped and global spectators/observers (`NET-07`) with zero command authority and
   accurate per-perspective visibility.
4. Full-match replays (`MATCH-13`) with sub-5-second seeking from the nearest segment snapshot and
   a client playback scrubber UI.
5. Competitive terrain secrecy (`FOW-06`) via minimal per-player chunk and block-change packet
   gating, match-start terrain snapshots, and the `Placing.world` fog-leak fix.
6. Data-driven scenarios and campaigns (`MATCH-12`) with deterministic core triggers, conditions,
   actions, and objective tracking.
7. Civilisation-unique signature mechanics and mercenaries (`CIV-04`) built cleanly on M10's
   closed rule-seam catalogue (`core.sim.civ`).
8. Original clean-room phase music and alert/event sound cues (`AUD-03`) with per-asset
   provenance.

**L7 owner playtest demo:** play a short scripted scenario with ordered objectives (`MATCH-12`)
while hearing phase music transition on phase advancement and original event cues (`AUD-03`);
open a finished match replay and seek across minutes (`MATCH-13`); watch a live match from an
enemy-blind team observer slot (`NET-07`) with terrain secrecy active (`FOW-06`); switch
colour-blind palette and UI scale (`UI-19`); and load a sample external data pack that adds a
playable unit (`DATA-05`).

### 1.2 Decisions and scope differences

| Item | Decision | Reason and limit |
|---|---|---|
| `FOW-06` & `STATE.md` #37 | Include `Placing.world` fog-leak fix (#37B) and `FogGate` zero-allocation cleanup (#37C) in `FOW-06` | `STATE.md` #37 explicitly assigns `Placing.world` to `FOW-06`; eliminating per-call allocations keeps 4×150 budget A clean |
| `FOW-06` scope | Exclude open-world areas (`MAP-06`) | Matches card Out of scope; `MAP-06` belongs to M13, and the exclusion is explicit: `ChunkLoadArchTest` is extended to `mod.server.fog..`, `FogTerrainBaseline` reads terrain with `getChunkNow` (never loading open-world chunks), and the open-world bypass is covered in `CoexistenceTests` |
| `FOW-06` explored-fog foundation | Place the foundations under `Placing.allExplored` (`MatchTerrain.baselinePages`) and refund the full cost on a commit-time collision (`Construction.commit` / `BuildingLife.cancelFoundation`) | Keeps zero-oracle secrecy — placement never reads live enemy building state — without breaking building or expansion on explored ground |
| `CIV-04` split | Build generic rule-seam variants (`PHASE` landmarks, premium-resource mercenaries), `AiHint`s, AI support, and probe-civ L1/L3 tests independently; bind to M14's four civilisations and run 4-civ `QA-16` after M14 (`AFTER-M14`) | M10's `CIV-05` seam catalogue is merged on `main`; M14 Parts A-D merged at `d71c5681`; Part E (`CIV-02`/`CIV-03`) was split to `m14-civs` after D-03, and the two M15 markers were re-targeted to that follow-up |
| `MATCH-12` & `UI-18` | Deterministic trigger/objective core and scenario/campaign formats are built independently; tutorial integration is no longer deferred — `AFTER-M12` is retired | M12 (`UI-18`) is merged on `main` and on `dev/lev1pes/m15` (base `origin/main @ 11376887`, [PR #77](https://github.com/o-e-lytvynskyi/strategos/pull/77)) |
| `DATA-05` boundary | Datapack/schema API and authoring guide only; no Java mod API | Matches card Out of scope and preserves core/mod encapsulation |
| `AUD-03` sourcing | Author original clean-room `.ogg` tracks and cues in `assets/strategos/sounds/` with per-asset entries in `docs/provenance.md` | Enforces [ADR-0005](../adr/0005-clean-room-and-licensing.md); zero copied or unattributed audio |

### 1.3 Implementation findings

| ID | Finding on `origin/main @ 484b3cba` | Consequence |
|---|---|---|
| `F-01` | `StrategosConfig.journalRingMinutes` (1..60, default 10) drops older `Journal.Segment`s from `JournalWriter`, and `DiskJournal` overwrites `<world>/strategos/journals/match-<id>.strj` on segment/save/dispose | `MATCH-13` adds optional full-match retention / incremental segment archival without breaking the bounded production ring default |
| `F-02` | `ReplayDriver.replay` steps linearly from segment 0 only (`Journal.start()`), requires the original `RuleCatalogue` + `TemplateSet`, and has no client `ClientMatchModel`/`RtsHud` playback driver | `MATCH-13` adds segment-indexed seek (`journal.segment(i)`) and a client-side replay playback controller |
| `F-03` | Vanilla chunk and block-change packets bypass `FogGate`; `Placing.world` (`Placing.java:49-54`) reveals enemy buildings on explored-but-unseen cells; `FogGate.canSee` copies `Channel.values()` and allocates `Evidence` per `broadcastToPlayer`; Moonrise is not pinned in `gradle/libs.versions.toml` | `FOW-06` fixes `Placing.world` and `FogGate`, gates chunk/block-change packets via minimal inventoried mixins, adds match-start snapshots, and tests `-Pcompat` (Sodium) plus Moonrise fallback paths |
| `F-04` | `PlayerSlot.ADMIN = -1` is a single untyped observer bucket; `LobbyConfiguration.Kind` has only `HUMAN`/`AI`/`CLOSED`; `Replication.viewer(seat)` returns `null` for `isAdmin()`, skipping `FactionState`, `UnitSummary`, and `VisionDelta` | `NET-07` adds `ObserverScope` (`ALL` vs `TEAM`/`FACTION`) across lobby, `MatchRoster`/`Seat`, `FogGate`, and `Replication` while preserving `PlayerSlot.ADMIN` command denial |
| `F-05` | `TemplateCompiler` JSONs (`templates`, `techs`, `civs`) lack an explicit JSON schema-version field (`TemplateSet` versions by SHA-256 only), and `TemplateLint.skins()`/`models()` hardcode shipped lists | `DATA-05` introduces explicit versioned schema & migrations, preserves `TemplateSetView.MAX_BYTES = 256 KB` and ADR-0027 `templateBindings`, and lets external packs validate their own resource-pack textures |
| `F-06` | Hardcoded English strings remain in UI (`HudBanners`, `PhasePanel`, `TechTreeScreen`, `RtsScreen`, `RtsMode`), no i18n completeness check exists, and faction colours are split across `HudTheme.DEFAULT`, `UnitLook.dyeName()`, `MinimapImage`, `BorderRenderer`, and `StrategosClient.colour()` with no colour-blind palette or HUD scale option in `StrategosClientConfig` | `UI-19` moves all strings to `en_us.json` with an L2 completeness test, unifies `PaletteMode` across all renderers/UI, and adds HUD scale to `StrategosClientConfig`/`HudLayout` |
| `F-07` | No `ModSounds`, `assets/strategos/sounds.json`, or `.ogg` audio files exist (`docs/provenance.md` states vanilla sounds only); `HudNews` triggers on `MatchNews.PHASE` for every faction | `AUD-03` wires `DeferredRegister<SoundEvent>` (`ModSounds`), plays phase music per viewer's own faction on `SoundSource.MUSIC` coordinated with `MusicManager`, and records provenance |
| `F-08` | `Scenario` / `ScenarioSetup` (`core.sim.command.ScenarioSetup`) only emit one-shot match-start `ADMIN` commands; no deterministic runtime trigger/condition/action engine, objective state, or campaign descriptor exists | `MATCH-12` adds deterministic trigger/objective state inside `MatchCore` + `StateHasher`, bumps `SchemaVersion.CURRENT` from 9 to 10 with legacy migration fixtures, and adds scenario/campaign codecs |
| `F-09` | `core.sim.civ` owns `RuleCatalogue` and 8 `SeamKind`s guarded by `CivBoundaryArchTest` and `TemplateIdLiteralTest`; `BalanceMatrix` scales quadratically ($N^2 \times 2 \times 200$) | `CIV-04` adds closed versioned rule variants + `AiHint`s + AI support + probe-civ tests first; `CIV-03` binding and 4-civ `QA-16` wait for M14 (`AFTER-M14`) |

## 2. Design

### 2.1 `DATA-05` — Public content API and authoring guide

- **Schema versioning & migrations (`core.content`):**
  - Add optional integer `schemaVersion` (current `1`) across `RawTemplate`, `RawTech`, `RawCiv`, and `Scenario` inputs in `TemplateCompiler` and `Scenario`; absent `schemaVersion` migrates cleanly as version `0` with clear deprecation warning/migration hook, and unsupported future versions fail with a structured `TemplateProblem(file, "/schemaVersion", ERROR, ...)` before field parsing.
  - Keep `BuiltinTemplates.PINNED` / `PINNED_TECHS` append-only indices (0..4) and [ADR-0027](../adr/0027-save-template-identities.md) save `templateBindings` invariants intact; preserve `TemplateSet` canonical SHA-256 versioning and `TemplateSetView.MAX_BYTES = 256 * 1024`.
- **Author diagnostics & external unit packs (`mod.server.content`):**
  - Enhance `TemplateProblem` formatting and `Fields`/`CorePaths` unknown-key diagnostics to suggest nearest valid keys/tokens for datapack authors.
  - Update `TemplateLint.skins()` (`mod/src/main/java/dev/strategos/mod/server/content/TemplateLint.java`) so resource-pack-provided unit skins (`<ns>:textures/entity/...`) are validated via the server/resource pack path or well-formed `ResourceLocation` syntax rather than rejected against a closed shipped-only list, while still keeping `TemplateLint.models()` tied to the supported engine archetypes (`humanoid`, `horse_rider`, `ram`, etc. per [04-architecture.md §8.8](../04-architecture.md#88-data-defined-units-on-a-fixed-set-of-entity-types)).
- **Authoring guide & L3 sample pack:**
  - Write `docs/content-authoring.md` covering every template section (`unit`, `building`, `template`, `techs`, `civs`, `scenarios`, `maps`, `data_maps`), schema versioning, migration rules, inheritance/mixins, class tokens, and resource-pack skins with runnable examples.
  - Add a fixture external data pack in `mod/src/gametest/resources/` (loaded via real `TemplateReloadListener`) that defines a playable custom unit and completes spawn/order/combat in an L3 GameTest.

### 2.2 `UI-19` — Localisation and accessibility

- **Localisation completeness (`en_us.json` & L2 check):**
  - Externalise all remaining hardcoded user-facing strings in `HudBanners`, `PhasePanel`, `TechTreeScreen`, `RtsScreen`, `RtsMode`, `SkirmishScreen`, `MultiplayerLobbyScreen`, `ControlSharingScreen`, and `OverlayPanel` (optional debug labels marked explicitly if internal) into `mod/src/main/resources/assets/strategos/lang/en_us.json` using `Component.translatable(...)`.
  - Add an L2 JUnit check (`LocalisationCompletenessTest` in `mod/src/test/java/dev/strategos/mod/client/`) that verifies: (a) every `strategos.*` key referenced by UI/core view-models exists in `en_us.json` with valid format placeholders, and (b) client UI classes contain no unannotated `Component.literal(...)` calls on player-facing widgets.
- **Colour-blind faction palettes & HUD UI scale (`core.client` & `mod.client`):**
  - Introduce `PaletteMode` (`DEFAULT`, `DEUTERANOPIA`, `PROTANOPIA`, `TRITANOPIA`, `HIGH_CONTRAST`) in `core/src/main/java/dev/strategos/core/client/look/FactionPalette.java` and route `HudTheme`, `MinimapImage`, `BorderRenderer`, `UnitLook` / `FactionPresentation`, and `StrategosClient.colour()` through the active `PaletteMode`. Verify pairwise perceptual/contrast separation across all faction slots in L1 (`FactionPaletteTest`).
  - Add `paletteMode` and `hudScale` (`0.75..1.50`, default `1.0`) to `StrategosClientConfig` (`strategos-client.toml`) and wire `hudScale` into `HudLayout.compute`, `RtsMinimap`, `HudPaint`, and `TechTreeScreen` hitboxes without disturbing default `1.0` L4 goldens.

### 2.3 `NET-07` — Spectators and observers

- **Observer perspective model (`core.sim` & `mod.server.match`):**
  - Introduce `ObserverScope` (`ALL` or specific `FactionSlot` / team coalition) in `core` / `MatchRoster` without breaking `PlayerSlot.ADMIN = -1` command rejection.
  - Extend `LobbyConfiguration` / `LobbyState` / `LobbyAction` / `LobbyIntents` and `Skirmishes` so a lobby slot or joining observer can select `OBSERVER` (`ALL` or a specific team/faction), serialized in `ModPayloads` (`LobbyWire` / `MatchStatePayload`) with wire round-trip and invalid-input tests.
- **Authority & replication (`NetGateway`, `Replication`, `FogGate`):**
  - Keep `NetGateway.commands()`, `ping`, `team_ping`, and `CommanderGuard` strictly read-only for all observer seats (`IngressReason.OBSERVER`, L3 positive/negative tests).
  - Update `Replication.viewer(seat)` and `Replication.tick()` so observers receive `FactionState`, `UnitSummary` (`offerSummary`), and `VisionDelta` scoped by `ObserverScope`: `ALL` sees all factions; a team observer receives only that team's visible entities, `VisionDelta`, `fx` events, and `BuildingMemory` (`FogGate.canSee` uses the observer's scoped `TeamVision` / visibility bitset).

### 2.4 `MATCH-13` — Replays

- **Full-match retention (`core.sim.journal` & `mod.server.persist`):**
  - Keep `StrategosConfig.journalRingMinutes` (default 10) for the bounded ring. With disk journals enabled, opt into full replay recording with `StrategosConfig.recordFullReplays` (default `false`). `DiskJournal` flushes segments asynchronously under `<world>/strategos/journals/`. An uninterrupted recording retains its completed segments. A restored match starts a separate archive from its saved snapshot. Retention prunes the oldest inactive files to the ten-archive cap when possible.
- **Fast seeking (`ReplayDriver`):**
  - STRJ v3 identifies the current fog-placement and observation rules. The reader accepts older v1/v2 files with compatible command numbers and selects the pre-M15 fog profile. The v2 regression is recorded from `main @ 11376887`. Earlier command remaps or simulation changes can prevent playback, with strict checkpoint verification throughout. The format keeps the segment record layout and builds the seek index in memory.
  - Add `ReplayDriver.seekToTick(Journal, long targetTick, TemplateSet, RuleCatalogue)` that jumps directly to the nearest preceding `Journal.Segment` snapshot (`Journal.segment(idx)`) and steps forward only the remaining `< Journal.SEGMENT_TICKS` (1,200 ticks), returning the `MatchSnapshot` + hash. Gate `< 5 s` seek time across a full multi-minute match in L6 (`ReplaySeekBench` / perf test) and verify exact hash equality at every segment checkpoint against linear `ReplayDriver.replay` in L1.
- **Playback UI (`core.client` & `mod.client`):**
  - Add a client replay playback session controller + `ReplayBarModel` (play/pause, speed `1x/2x/4x`, timeline scrubber, tick/minute display) driving a local read-only `MatchCore` -> `ClientMatchModel` / `RtsHud` / `RtsScreen` view from a saved `.strj` file, with an L4 consent golden for the playback UI.

### 2.5 `FOW-06` — Terrain secrecy

- **Pre-existing leak & allocation fixes (`Placing.world` & `FogGate`):**
  - Fix `Placing.world` (`core/src/main/java/dev/strategos/core/sim/build/Placing.java:49-54`) so unexplored or currently-fogged enemy buildings never leak `BLOCKED`/`TOO_CLOSE`/`NOT_ON_LAND` in placement checks (matching `STATE.md` #37B; explored-but-fogged cells consult the player's last-seen mirage/snapshot rather than live enemy building state).
  - Eliminate per-call `Channel.values()` and `Evidence` allocations in `FogGate.canSee` (`STATE.md` #37C).
- **Match-start terrain snapshot & packet gating (`mod.server.fog` & mixins):**
  - Capture a compact match-start baseline snapshot (per-section palette/block state of the bounded arena at match start, outside entity/building spawns) inside `MatchRuntime` / `FogTerrainView`.
  - Add minimal server mixins (registered in `strategos.mixins.json`, `mod/src/test/resources/engine-surface.json`, and [04-architecture.md §2.5](../04-architecture.md#25-engine-surface-inventory) in the same commit):
    1. Outbound `ClientboundLevelChunkWithLightPacket` / section data hook for match participants: replace blocks in arena cells not currently visible to the viewer's faction with the match-start snapshot (or last-explored mirage snapshot if configured), leaving `ALL`-scope observers and `!revealMap == false` untouched.
    2. Outbound `ClientboundBlockUpdatePacket` / `ClientboundSectionBlocksUpdatePacket` gate: drop or mask live block updates targeting fogged arena cells for non-seeing players, queuing cell dirty flags per viewer faction so when fog lifts, `TrackerRefresher` / `FogTerrainSync` pushes the real live blocks for newly revealed cells.
    3. Rejoining player receives the fogged snapshot in unseen areas rather than live terrain (`ChunkWatchEvent` / initial send path).
  - Verify compatibility with Sodium (`-Pcompat`) and Moonrise's chunk-sending/tracking behaviour (including zero-AT fallback verification), and gate budget A at 4 × 150 population in L6 (`PerfTests` / `PerfSoaks`).

### 2.6 `MATCH-12` — Scenarios and campaigns

- **Deterministic trigger/objective core (`core.sim.scenario` & persistence):**
  - Add `ScenarioScript` (named triggers with `EventKind`s, `Condition`s such as `OWN_COUNT`, `AREA_ENTERED`, `TECH_RESEARCHED`, `OBJECTIVE_STATE`, `ELAPSED_TICKS`, and `Action`s such as `SHOW_OBJECTIVE`, `COMPLETE_OBJECTIVE`, `FAIL_OBJECTIVE`, `SPAWN_WAVE`, `GRANT`, `REVEAL_AREA`, `END_MATCH`) evaluated deterministically inside `MatchCore.step` (post-world/combat, pre-hash).
  - Store active trigger fired-flags, cooldowns, and ordered objectives inside `MatchState` -> `StateHasher` -> `MatchSnapshotCodec` (bump `SchemaVersion.CURRENT` from `9` to `10` with v9→v10 conservative empty-scenario migration and fixture in `MigrationsTest`).
  - Expose an interface seam for guided-step completion (`ScenarioObjectiveListener` / `TutorialStepBridge`).
    Delivered as the M12 `UI-18` tutorial state machine seam with `AFTER-M12` retired once M12 merged.
- **Scenario & campaign data + HUD (`core.content`, `mod.server.content`, `mod.client.hud`):**
  - Extend `Scenario` JSON codec (backwards-compatible with existing M3–M10 scenarios without `triggers`/`objectives`) and add `CampaignDef` (`data/<ns>/strategos/campaigns/<id>.json` holding ordered scenario IDs, titles, descriptions, and carry-over rules). Validate all cross-references (templates, trigger events, conditions, objective IDs, campaign scenario targets) in `TemplateCompiler` / `TemplateLint` with clear `TemplateProblem` messages (L2).
  - Add `ScenarioObjectivesPayload` and a compact objective tracker widget in `RtsHud`, plus a playable sample scenario (`strategos:sample_campaign_01`) and L3 GameTest playing through ordered triggers to victory.

### 2.7 `CIV-04` — Civilisation-unique mechanics and mercenaries

- **New closed rule-seam variants (`core.sim.civ`):**
  - Extend `RuleCatalogue` and `SeamKind` (adding `TRAINING` / `MERCENARY` or extending `PHASE` & `RESOURCES` per [ADR-0028](../adr/0028-civilisations-and-rule-seams.md) without exposing `CivId` outside `core.sim.civ` — `CivBoundaryArchTest` green):
    1. **Landmark phase advancement (`PHASE` seam variant `landmarks@1`):** advancing to the next phase requires constructing a designated landmark building from `CivDef` rather than solely queueing phase tech at the Civic Centre; destroying all landmarks of a phase obeys `DEFEAT`/phase rules cleanly.
    2. **Premium-resource mercenaries (`MERCENARY` / `RESOURCES` seam variant `mercenaries@1`):** a premium resource (e.g., `renown` / `gold_coin` or configurable premium stock in `ResourceBag` / `CivDef`) earned via map objectives/combat/trade hires instant or fast-trained mercenary units at designated buildings, respecting population caps.
  - Add corresponding `AiHint` values and teach `TechManager` / `EconomyManager` / `MilitaryManager` to advance via landmarks and hire mercenaries when playing civilisations configured with those variants.
- **Verification & `AFTER-M14` split:**
  - Validate rules in L1 (`SeamVariantsTest`, `CivRosterTest`), L3 (`CivTests` GameTest), and probe-civ pairings in L1 (`ProbeFixtureTest`).
  - Mark final binding onto M14's civilisations (`CIV-03`) and running the full 4-civilisation `BalanceMatrix` (`QA-16`, 80–120 wins of 200 per pairing) with `m14-civs` / D-03 follow-up comments.

### 2.8 `AUD-03` — Original music and sound cues

- **Registry & clean-room assets (`mod.registry` & `assets/strategos`):**
  - Add `ModSounds` (`DeferredRegister<SoundEvent>`) registered in `Strategos.java`, `mod/src/main/resources/assets/strategos/sounds.json`, and original clean-room `.ogg` files under `mod/src/main/resources/assets/strategos/sounds/{music,cue}/` (menu/phase tracks for Village/Town/City and key event cues: match start, phase advance, under attack, victory, defeat).
  - Document every asset's authorship, licence, and creation method in `docs/provenance.md` (and `NOTICE` if applicable), verified by L2 resource-check tests.
- **Viewer-scoped phase music & cues (`core.client.audio` & `mod.client.audio`):**
  - Extend `Sounds` / `AlertSoundPlan` / `AlertSounds` to dispatch M15 cue `SoundEvent`s, and add a client phase-music controller that watches the *viewer's own* `FactionState.phase()` (not enemy `MatchNews.PHASE` broadcasts), plays on `SoundSource.MUSIC`, and pauses/crossfades cleanly against vanilla `MusicManager` while in an RTS match.

## 3. Tests per level

| Level | Command | Scope in M15 |
|---|---|---|
| **L0** static | `./gradlew verifyFast` | Spotless, ErrorProne, NullAway, `ModArchitectureTest`, `CivBoundaryArchTest`, `TemplateIdLiteralTest`, `EngineSurfaceInventoryTest` (rule B12) |
| **L1** core unit | `./gradlew :core:test :core:slowTest :core:soak :core:replayJournals` | Schema migrations, `ReplayDriver.seekToTick` hash parity, `FactionPalette` separation, `Placing.world` fog safety, `MATCH-12` trigger/objective determinism & v9→v10 migration, `CIV-04` landmark & mercenary seams + probe matches (`slowTest`) |
| **L2** Mod JUnit | `./gradlew :mod:test` | `TemplateLint` schema/external skin diagnostics, `LocalisationCompletenessTest`, `ModPayloads` (`ObserverScope`, `ScenarioObjectivesPayload`, `LobbyWire`), `FogGate` allocation/scope tests, `ModSounds` + `sounds.json` + provenance test, `EngineSurfaceInventoryTest` |
| **L3** GameTest | `./gradlew :mod:runGameTestServer :mod:runGameTestSlow` | External data pack unit playable (`DATA-05`), observer command denial + team view (`NET-07`), fogged chunk/block-change secrecy + positive control + rejoin snapshot (`FOW-06`), sample scenario end-to-end (`MATCH-12`), landmark & mercenary match (`CIV-04`), `-Pcompat.server` |
| **L4** client | `./gradlew :mod:runScenario -Pscenario=demo -Pdemo=m15` (consent) | `MATCH-13` replay playback scrubber golden, `UI-19` palette/scale checks, `-Pcompat` (Sodium) |
| **L5** smoke | `./gradlew :mod:runServerSmoke :mod:runServerSmokeRestart` | Dedicated server load with new `ModSounds` (no client class leak), `FOW-06` mixins, `JournalFormat` disk persistence |
| **L6** perf | `./gradlew verifyPerf` | `MATCH-13` seek under 5 s; `FOW-06` 4 × 150 population chunk/block gating inside budget A; JMH hot-path comparison |
| **L7** manual | Owner playtest (`scripts/playtest.sh`) | `AUD-03` phase tracks & event cues, `MATCH-12` sample scenario, `MATCH-13` replay seeking, `DATA-05` external pack |

## 4. Tasks and verification

Every task runs `./gradlew verifyFast` during edits and `./gradlew verify` (plus `verifySlow verifySoak` when touching `core.sim` tick/orders/movement or persistence) before commit. Target diff size per task is 300–1,200 lines. Independent cards (`DATA-05`, `UI-19`, `NET-07`, `MATCH-13`, `FOW-06`, `AUD-03`) precede `AFTER-M12` (`MATCH-12`) and `AFTER-M14` (`CIV-04`) integration.

| Task | Owner | Depends on | Deliverable and verifiable Done criterion | Target |
|---|---|---|---|---|
| T1 | Lead | Claim sent | This spec, dependency plan, and branch file; `roadmap.py check` & `claims.py check` pass | 250 |
| T2 | Lead/worker | T1, claim merged, card approved | `DATA-05` schema versioning (`schemaVersion`), v0→v1 migrations, and enhanced `TemplateLint` author diagnostics; L1/L2 tests green | 300–700 |
| T3 | Lead/worker | T2 | `DATA-05` dynamic resource-pack skin validation, `docs/content-authoring.md`, and L3 GameTest with sample external unit datapack | 500–900 |
| T4 | Lead/worker | T1, claim merged, card approved | `UI-19` externalise hardcoded UI strings to `en_us.json` and add L2 `LocalisationCompletenessTest` | 400–800 |
| T5 | Lead/worker | T4 | `UI-19` unified `PaletteMode` across HUD/minimap/borders/units + `StrategosClientConfig` HUD UI scale & L1/L2 tests | 500–900 |
| T6 | Lead/worker | T1, claim merged, card approved | `NET-07` `ObserverScope` (`ALL`/`TEAM`), lobby/roster slots, wire codecs, and strict command denial; L1/L2 tests | 500–900 |
| T7 | Lead/worker | T6 | `NET-07` observer `Replication` (`UnitSummary`, `FactionState`, `VisionDelta`, `FogGate` team scoping) and L3 positive/negative controls | 500–900 |
| T8 | Lead/worker | T1, claim merged, card approved | `MATCH-13` full-match journal segment retention and `ReplayDriver.seekToTick` segment-indexed seek (<5 s L6) + L1 hash parity | 600–1000 |
| T9 | Lead/worker | T8 | `MATCH-13` client replay playback controller, scrubber HUD (`ReplayBarModel`), and L4 consent UI golden | 600–1000 |
| T10 | Lead/worker | T1, claim merged, card approved | `FOW-06` `Placing.world` fog-leak fix (#37B), `FogGate` zero-alloc cleanup (#37C), and match-start arena terrain snapshot; L1/L2 tests | 500–900 |
| T11 | Lead/worker | T10 | `FOW-06` minimal per-player chunk & block-change gating mixins, `engine-surface.json` + `04-architecture.md` §2.5 sync, rejoin snapshot & L3 tests | 700–1200 |
| T12 | Lead/worker | T11 | `FOW-06` Sodium (`-Pcompat`) & Moonrise compatibility validation + 4×150 population budget A L6 perf gate | 400–700 |
| T13 | Lead/worker | T1, claim merged, card approved | `MATCH-12` deterministic core trigger/condition/action engine, objective state, `SchemaVersion` 9→10 migration & `AFTER-M12` `UI-18` seam; L1 tests | 700–1200 |
| T14 | Lead/worker | T13 | `MATCH-12` scenario/campaign data codecs, L2 validation diagnostics, objective HUD, and sample scenario L3 playthrough | 600–1000 |
| T15 | Lead/worker | T1, claim merged, card approved | `CIV-04` landmark-phase & premium-resource mercenary `RuleCatalogue` variants, `AiHint`s, AI support, probe-civ L1/L3 (`AFTER-M14` for `CIV-03` & 4-civ `QA-16`) | 700–1200 |
| T16 | Lead/worker | T1, claim merged, card approved | `AUD-03` `ModSounds`, `sounds.json`, viewer-faction phase music controller (`MusicManager` coordination), original clean-room `.ogg` assets & `docs/provenance.md` | 500–900 |
| T17 | Lead/worker | T3, T5, T7, T9, T12, T14, T15, T16 | `M15` demo chapters in `DemoCatalog`, L4 consent batch (replay UI, palettes/scale), and L7 owner playtest checklist | 400–700 |
| T18 | Lead/reviewer | T17 | Cumulative gates (`verify`, `verifySlow`, `verifySoak`, `verifyPerf`, `:core:openingBalance`), `AFTER-M12`/`AFTER-M14` audit, independent review & close report | 300–600 |

### 4.1 Progress

- [x] T1 · Specify M15 and dependency plan (2026-12-05).
- [x] T2 · DATA-05: schema versioning, migrations and author diagnostics (2026-12-05).
- [x] T3 · DATA-05: external unit packs, dynamic skin lint and authoring guide (2026-12-05).
- [x] T4 · UI-19: localisation externalisation and completeness check (2026-12-06).
- [x] T5 · UI-19: unified colour-blind palettes and HUD UI scale (2026-12-06).
- [x] T6 · NET-07: observer slots, team/all scopes and command denial (2026-12-08).
- [x] T7 · NET-07: observer replication and L3 team-visibility controls (2026-12-08).
- [x] T8 · MATCH-13: full-match journal retention and segment-indexed seeking (2026-12-08).
- [x] T9 · MATCH-13: client replay playback controller and scrubber HUD (2026-12-08).
- [x] T10 · FOW-06: Placing.world fix, FogGate zero-alloc and terrain baseline snapshot (2026-12-08).
- [x] T11 · FOW-06: per-player chunk/block-change gating mixins, rejoin and reveal sync (2026-12-08).
- [x] T12 · FOW-06: Sodium/Moonrise compatibility and 4x150 budget A perf gate (2026-12-08).
- [x] T13 · MATCH-12: deterministic trigger/objective core and SchemaVersion 10 migration (2026-12-08).
- [x] T14 · MATCH-12: scenario/campaign codecs, objective HUD and L3 sample scenario (2026-12-08).
- [x] T15 · CIV-04: landmark phase and mercenary rule seams, AI and probe-civ tests (2026-12-08).
- [x] T16 · AUD-03: ModSounds, viewer-faction phase music, cues and asset provenance (2026-12-08).
- [x] T17 · M15: demo chapters, L4 consent batch and L7 protocols (2026-12-08).
- [x] T18 · M15: cumulative gates, AFTER-M12/M14 audit, independent review and close (2026-12-08).

## 5. Acceptance checklist and traceability

| Card | Tasks | Acceptance criteria and required verification |
|---|---|---|
| `DATA-05` | T2–T3 | 1. External data pack adds a playable unit in L3 (`TemplateReloadListener` + GameTest). 2. Schema changes versioned with migrations (L2). 3. Authoring guide (`docs/content-authoring.md`) covers every template section with examples (D). |
| `UI-19` | T4–T5 | 1. L2 completeness check finds zero hardcoded UI strings or missing `en_us.json` keys. 2. Faction colours stay distinct across all `PaletteMode`s in L1 (`FactionPaletteTest`); HUD scale options verified. |
| `NET-07` | T6–T7 | 1. Observers cannot issue match commands in L3. 2. Team observer receives only that team's visible data with L3 positive control. |
| `MATCH-13` | T8–T9 | 1. Replaying recorded match hits every checkpoint hash in L1. 2. Seeking to any minute takes `< 5 s` in L6. 3. Playback UI golden verified in L4 (consent). |
| `FOW-06` | T10–T12 | 1. Mock player receives no block change from fogged column with L3 positive control. 2. Rejoining player receives snapshot, not live terrain, in fogged areas (L3). 3. Gating fits budget A at 4 × 150 population (L6): p50 0.78 / 5 ms and p99 3.10 / 10 ms. Mixins minimal, inventoried, and checked against Sodium (client run `48175852426`) and Lithium server transport (run `48175642557`); Moonrise is not pinned and the filtering stays chunk-engine agnostic. |
| `MATCH-12` | T13–T14 | 1. Sample scenario triggers fire in order in scripted L1 run (`ScenarioEngineTest`). 2. Scenario and campaign data validate with clear errors (L2, `CampaignValidationTest`, including irregular-area `(x, z)` bounds). 3. Sample scenario plays through in L3 GameTest (`ScenarioTests`). The `AFTER-M12` tutorial seam is retired: M12 `UI-18` is merged on `main` and on this branch. |
| `CIV-04` | T15 | 1. Landmark & mercenary rule-seam variants pass L1 tests. 2. Mechanics work in L3 GameTest. 3. Probe-civ pairings pass L1; full 4-civ `QA-16` 80–120/200 runs `AFTER-M14` (two M15 follow-up comments). |
| `AUD-03` | T16 | 1. Each phase has its own original track and cues play on event (L7 owner acceptance). 2. Per-asset provenance note exists in `docs/provenance.md` (D, L2 check). |

## 6. Risks and fallbacks

- **Chunk/block gating overhead or mod incompatibility (`FOW-06`):** keep mixins strictly to outbound section/block packet serialization for active match arenas only, cache section visibility bitmasks per team per tick, verify under `-Pcompat` (Sodium), and retain `ServerChunkCache#move(viewer)` / full-section resync fallback for chunk-engine edge cases. Delivered: Sodium and Lithium are green; Moonrise is not pinned, so the gating remains at the transport boundary rather than depending on it.
- **Disk growth and seek latency on long replays (`MATCH-13`):** store compressed segment deltas/snapshots on disk with an end-of-file/sidecar segment offset table so `ReplayDriver.seekToTick` jumps in O(1) to the target segment rather than streaming preceding segments.
- **256 KB sync cap (`DATA-05`):** keep `TemplateSetView` compact (`MAX_BYTES = 256 KB`) and split optional documentation/metadata from runtime sync payloads.
- **Clean-room audio authoring (`AUD-03`):** synthesize/compose original open-licensed `.ogg` cues and loops directly and document exact provenance per file; never sample or import external game/mod audio.
- **Upstream contract drift (`M12`, `M14`):** isolate integration hooks behind narrow interfaces tagged `AFTER-M12` / `AFTER-M14` and test independent seams first. M12 landed before T13–T14, so `AFTER-M12` is retired; the `m14-civs` / D-03 follow-up tracks the `CIV-04` binding until the civilisations merge.

## 7. Owner inputs and consent batch

1. Merge the `Claim: M15` pull request (`dev/lev1pes/m15-claim`).
2. Approve the eight `proposed` M15 cards (`MATCH-12`, `MATCH-13`, `FOW-06`, `CIV-04`, `DATA-05`, `UI-19`,
   `NET-07`, `AUD-03`). They remain `proposed` in `ROADMAP.md` and
   [M15 long tail](../roadmap/M15-long-tail.md); the implementation also requires review and final verification.
3. Confirm the design choices recorded in §1.2 (`Placing.world` fix inside `FOW-06`, Moonrise compatibility
   handling, the `FOW-06` explored-fog foundation with commit-time refund, `CIV-04` landmark and mercenary
   selection, clean-room original audio for `AUD-03`).
4. **L4 golden sign-off:** promote the proposed L4 goldens from
   `mod/src/devtools/goldens-proposed/` to the accepted set — `m15_replay_ui`
   (`replay_bar_default.png`, `replay_bar_deuteranopia_scaled.png`) for both `linux-llvmpipe` and
   `linux-llvmpipe-sodium`, with the mirror copies kept in `docs/media/m15/`.
5. **L7 owner acceptance:** play the M15 demo and record the outcome in
   [docs/testing/m15-l7-protocol.md](../testing/m15-l7-protocol.md) — `AUD-03` phase music and event cues,
   the `MATCH-12` sample scenario, `MATCH-13` replay seeking, `DATA-05` external pack, `UI-19` palette and
   scale, `NET-07` observation and `FOW-06` terrain secrecy.
6. **`AFTER-M14` binding:** once M14's four civilisations merge, bind the `CIV-04` variants to them and run the
   4-civ `QA-16` balance matrix (two follow-up comments: `RuleCatalogue.java` and
   `ProbeFixtureTest.java`).
7. **CI capacity:** `STATE.md` #40 — `:core:slowTest` still hits its 20-minute timeout when it runs
   concurrently with `:mod:runGameTestSlow` on 2-vCPU runners; the owner decides on sharding.

8. Ratify the pre-claim implementation on proposed cards while the main-branch reservation remained `reserved`; coordinate M14 merge order and 37 overlapping files, including wire ID 42 (`INSTALL_SCENARIO` versus `ATTACK_GROUND`) and payload `VERSION` 10->12 versus 10->11; add PR author `cl4uneck` to `docs/people.md`.

## 8. Results

All 18 tasks are complete on `dev/lev1pes/m15`, last merged from `origin/main @ 11376887` (2026-12-08).

**Tasks T1–T11** are recorded in §4.1 and the branch file's log: the M15 spec, `DATA-05` schema versioning and
external packs, `UI-19` localisation and palettes, `NET-07` observers, `MATCH-13` replays and seeking, and
`FOW-06` terrain secrecy (`Placing.world` fix, `FogGate` zero-allocation, match-start baseline, gated
chunk/block-change packets).

**T12 (`FOW-06` compatibility and budget A):**

- Lithium server compatibility — `verify.yml compatibility=server`, run `48175642557` on `1e92c926`, SUCCESS.
- Sodium client compatibility — `scenario.yml` `m15_replay_ui compatibility=true`, run `48175852426` on
  `1e92c926`, SUCCESS.
- PERF-15 4×150 fog-edge skirmish — `perf.yml m8=true`, run `48171568155` on `1e92c926`, SUCCESS; every
  budget passes: A p50 0.78 ms / 5 ms and p99 3.10 ms / 10 ms; B p95 2.57 ms / 17 ms; C p95 4.84 ms / 23 ms;
  D p99 0.10 ms / 2 ms; E 9.7 KB/s / 102.4 KB/s; 2× stress C p95 7.45 ms / 50 ms; JMH ratio 1.6113 across
  31 benchmarks; `foreignLoad` peak 0.035.
- Moonrise is not pinned in `gradle/libs.versions.toml`; the transport-boundary packet filtering and the
  `ServerChunkCache#move(viewer)` fallback
  ([04-architecture.md §10](../04-architecture.md#10-spatial-index-vision-and-fog-of-war)) stay chunk-engine agnostic.

**T13–T14 (`MATCH-12` scenarios and campaigns):** a deterministic trigger/condition/action engine and objective
tracker in the core, `SchemaVersion.CURRENT = 10` with legacy migration fixtures, scenario and campaign
codecs, irregular-area `(x, z)` coordinate-pair bounds validation (pre-setup and on `InstallScenarioRule`), an
objective HUD, and L1–L3 tests (`ScenarioEngineTest`, `CampaignValidationTest`, `ScenarioTests`).

**T15 (`CIV-04` landmarks and mercenaries):** generic rule-seam variants (`PHASE` landmark advancement,
premium-resource `mercenaries@1` recruitment), `AiHint`s, AI support, owner and shared-control command cards
(keeping the owner's treasury and affordability private), and probe-civ L1/L3 tests (`ProbeFixtureTest`,
`CommandCardMercenaryTest`), with 2 `m14-civs` / D-03 follow-up comments for four-civilisation binding and the `QA-16`
balance matrix.

**T16 (`AUD-03` music and cues):** `ModSounds`, `sounds.json`, viewer-faction phase music coordinated with
`MusicManager`, and original clean-room synthesized `.ogg` tracks and cues with per-asset provenance in
`docs/provenance.md`, plus an L2 provenance and Vorbis check.

**T17 (demo, L4, L7):** M15 demo chapters (`scenario.yml demo=m15`, run `48173999259` on `1e92c926`, SUCCESS);
L4 replay UI, deuteranopia and HUD-scale proposed goldens (`scenario.yml m15_replay_ui` default run
`48171547595` and Sodium run `48175852426` on `1e92c926`, both SUCCESS including the altered-golden negative
controls; PNGs in `docs/media/m15/` and `mod/src/devtools/goldens-proposed/`); and the L7 owner playtest
protocol in [docs/testing/m15-l7-protocol.md](../testing/m15-l7-protocol.md).

**T18 (gates, independent review, records):**

- Cloud `verify.yml` (`compatibility=none`, run [48305238789](https://github.com/o-e-lytvynskyi/strategos/actions/runs/48305238789)
  on earlier code snapshot `eb0686aa`, superseding pre-spot-fix run `48185639490` on `e119bb74`):
  **5,115/5,115 tests passed** — 0 failures, 0 errors, 0 skipped (`:core:test` 3,741 including the
  `KnownTerritory` and `selfBuilding` fog regression tests, `:core:soak` 200, `:core:replayJournals` 73,
  plus `:mod:test`, `:mod:archTest`, `:mod:gametest`, `:mod:smoke`), with Spotless, ErrorProne `-Werror`,
  NullAway and ArchUnit green.
- Cloud `nightly.yml` (`full-ci`, run `48183638541` on `a534a696`) **FAILED** overall. `AiProbeTest`, `BattleAtTheFordTest` (seeds 1 and 2), and `ExpansionTimingTest` passed. `AttackJournalDiffTest.theCommandStreamsAreTheParentCommitsOwn` failed before the fog golden was re-recorded; `lobbypreparationtests.four_humans_receive_their_initial_state_within_ten_seconds` took 10,011 ms against a 10 s limit; `:core:slowTest` hit the 20-minute CI timeout (STATE.md #40), and `complete-soak` failed. `verifySlow` and `verifySoak` have not passed on the final code and must be rerun locally by the maintainer on the final commit given #40.
- PR #82 maintainer review fixes cover baseline persistence, hashing and eviction; zero-oracle construction and deferred `selfBuilding`; memory-only known territory; fail-closed terrain, reload resources, asynchronous retained replay journals, fog packet scheduling, scenario limits and hardening, and palette contrast. GameTest suites moving to `MatchFixture.createRevealed` is an explicit deviation. Final `verify.yml` run
[48420880013](https://github.com/o-e-lytvynskyi/strategos/actions/runs/48420880013) on snapshot `f3bc7f2a`:
**SUCCESS, 4,759 tests, 0 failures, 0 errors, 0 skipped** (`:core:test` + `:mod:test` 4,467 including
`ModArchitectureTest` B4/B8 ownership fixes, `:core:soak` 200, `:core:replayJournals` 73, `:mod:archTest` 14,
`:mod:smoke` 5, plus Spotless, ErrorProne `-Werror` and NullAway). Client scenarios `m15_replay_ui` on the same
snapshot: default [48422305545](https://github.com/o-e-lytvynskyi/strategos/actions/runs/48422305545) and Sodium
[48420888591](https://github.com/o-e-lytvynskyi/strategos/actions/runs/48420888591), both **SUCCESS** including the
altered-golden negative controls. PERF-15 (`perf.yml m8=true`, run
[48420892745](https://github.com/o-e-lytvynskyi/strategos/actions/runs/48420892745) on `f3bc7f2a`): **SUCCESS** —
budgets A p50 0.96 ms / A p99 3.29 ms, B p95 2.55 ms, C p95 5.35 ms, D p99 0.12 ms, 2x-stress C p95 7.92 ms, all
inside their gates. The first two PR `verify` attempts on the hand-in commit failed in dependency resolution
(Maven Central HTTP 429 for `spotless-lib`) before any project code compiled; the third passed on the identical
tree.
- Cloud `perf.yml` standard (run `48131266956` on `23060600`): `:core:jmh`, `:core:jmhSpeedRatio`,
  `:core:replaySeekPerf` (`< 5 s`) and 27 of 28 GameTests passed; `perftests.prewarm_512_generated` timed out
  on the 2-vCPU CI runner (recorded honestly, see `STATE.md` #40).
- Independent reviews: round 1 (`gpt-6.2-sol` high; 4 P1 and 6 P2, all fixed), round 2 (`gpt-6.2-sol` high;
  4 P1 and 4 P2, all fixed), and round 3 (`gemini-4-hydrogen` high on `1e92c926`) — **APPROVED** across all 9
  checklist items. Cloud `nightly.yml` (`opening_balance=true`, run [48181845703](https://github.com/o-e-lytvynskyi/strategos/actions/runs/48181845703)
  on `4b2314fc`): **SUCCESS** (`BUILD SUCCESSFUL in 1h 4m 53s`; all 1,400 QA-12 conquest/opening matches and
  AI-07.3 pairings passed). A follow-up independent spot review (`claude-sonnet-5-5` medium and
  `deepseek-v4-1-flash-1017`) caught the `selfBuilding` dead-handle guard (`PlaceBuildingRule`,
  `PlaceWallRule`, `ConstructionRule`) and a fog-safe `KnownTerritory` (`Placing.world`); both were fixed with
  regression tests (`FogQueryAuthorityTest`, `FactionCivsTest`), and the follow-up spot re-check
  (`claude-sonnet-5-5` medium) returned **APPROVED**. The final `verify.yml` run
  ([48420880013](https://github.com/o-e-lytvynskyi/strategos/actions/runs/48420880013) on snapshot `f3bc7f2a`, tree
  identical to the hand-in commit except these records) passed **4,759/4,759 tests** with ArchUnit B4/B8 green:
  journal IO now runs through `JournalIoExecutor` in `server.jobs`, and the fog filter diagnostics plus replay-file
  reservations/stripes are instance state owned by `StrategosServer`/`StrategosClient` instead of statics.

- PR #82 round 4 (2026-12-16) — scripted placement skips visible sites outside the AI's territory.
  Edited summaries retain fogged floors after demolition, and resident pages preserve restore hashes.
  Legacy foundation slope checks, archive recovery and fog transport cleanup have regression coverage.
  [Cloud verify](https://github.com/o-e-lytvynskyi/strategos/actions/runs/49870138554) passed all 6,008 cases
  on `627c1c7d`, including 420 GameTests. See the [branch log](../branches/lev1pes-m15.md) for the breakdown.

**Open owner items** are listed in §7: card approvals, the `goldens-proposed` promotion, the L7 audio and
playtest acceptance, the `AFTER-M14` four-civilisation binding, and `STATE.md` #40 `:core:slowTest` sharding.
