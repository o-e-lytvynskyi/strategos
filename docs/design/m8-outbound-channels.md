# M8 outbound-channel audit

This inventory covers every registered S2C payload and vanilla/semantic outbound
channel on the merged M6/M7/M8/M9/M10 runtime (`dev/lev1pes/m8`). Every channel
is guarded at its sender/audience boundary and paired with automated L2/L3
positive and negative controls.

## Registered server-to-client payloads

Every registered S2C type must occur exactly once in this table. The L2 inventory
test (`FogChannelInventoryTest`) compares it to `ModPayloads.specs()`;
`PayloadAudienceTest` separately checks declared audiences and refusal of
unknown types. Adding a type requires an audit.

| Payload | Declared audience | Sender/verified guard | Automated proof (positive + negative) |
|---|---|---|---|
| `strategos:tutorial_start` | PLAYER | `Tutorials`: current commander only; fixed match ID after join | `TutorialTests.tutorialLaunchSeatsOnlyAfterSetup` |
| `strategos:match_join` | PLAYER | `NetGateway.joined`: connection's assigned match, slot, epoch and civ list | `NetTests.sameMatchPairedAndInformed`, `CoopReplicationTests`, `IngressIdentityTests` |
| `strategos:group_restore` | PLAYER | `NetGateway.restoreGroups`: player's own saved control groups filtered by live visibility | `ReconnectRestoreTests`, `CoopAuthorityTransportTests` |
| `strategos:player_authority` | PLAYER | `Replication.sendAuthorities`: primary faction, control/alliance masks and epoch; grants never widen sight | `CoopReplicationTests`, `CoopAuthorityTransportTests` |
| `strategos:match_presentation` | PLAYER | `Replication.sendPresentations`: public lobby/player names, colours and civ styles; no hidden positions | `LobbyPreparationTests`, `FogTests.outboundChannelsRespectFogWithPositiveAndNegativeControls` |
| `strategos:lobby_state` | PLAYER | `LobbyNetwork`: bounded public lobby roster/settings for the authenticated connection | `LobbyNetworkTests`, `LobbyAdmissionTests` |
| `strategos:lobby_reply` | PLAYER | `LobbyNetwork`: requester's own lobby action reply only | `LobbyNetworkTests`, `LobbyAdmissionTests` |
| `strategos:team_ping` | PLAYER | `NetGateway.ping`: current locked primary allies under recipient epoch; opponents and observers excluded | `TeamPingTests.teamPingsReachOnlyCurrentPrimaryAlliesAtTheExactCooldown` |
| `strategos:match_state` | MATCH | `NetGateway.flush`: public match lifecycle, clock and faction looks; match-isolated | `NetTests.otherMatchGetsNothing`, `NetTests.sameMatchPairedAndInformed` |
| `strategos:feedback` | PLAYER, FACTION | `NetGateway.feedback` / `OutputAppliers`: command result to origin recipient; uniform `UNKNOWN_TARGET` for hidden units/buildings (`Attack`, `AttackSpread`, `Capture`, `UseAbility`, `Guard`, `Garrison`, `Ownership`), and `NOT_EXPLORED` on unexplored enemy buildings in `PlaceBuildingRule` | `CoopReplicationTests`, `FogQueryAuthorityTest` |
| `strategos:template_set` | PLAYER | `TemplateSync`: public template catalogue sent before pairing and on reload | `NetTests.capturePerPlayerAndType`, `ContentTests` |
| `strategos:unit_summary` | FACTION | `Replication.tick` / `NetGateway.offerSummary`: authoritative `TeamVision` `VisibilityIndex` per viewing faction, or all units for an omniscient observer | `FogTests.noDotDataForFoggedUnits` |
| `strategos:vision_delta` | FACTION, PLAYER | `Replication.tick`: team vision and exploration shared by viewing perspective, or a full revealed bitmap for an omniscient observer | `TeamVisionRuntimeTest`, `CoopReplicationTests`, `FogTests.buildingMemoryAndSharedExplorationSurviveSaveAndLoad` |
| `strategos:territory` | MATCH, PLAYER | `Replication.sendTerritory` / `TerritoryFeed`: fog-masked per viewer; own/allied and explored tiles pass, unexplored enemy tiles masked to `NEUTRAL` (resolves M9 `AFTER-M8` row 9) | `TerritoryTests`, `FogTests.outboundChannelsRespectFogWithPositiveAndNegativeControls` |
| `strategos:relic_state` | PLAYER | `Replication`: public, no fog (relics are a shared goal, like territory); every 10 ticks, positions to a quarter block (M14 T12) | `RelicTests`, `RelicVictoryTest`, `WireCodecSizeTest` |
| `strategos:unit_hud` | PLAYER | `Replication.sendHuds` / `HudMemory`: changed HP through team visibility; cached HP revoked on hide | `HudMemoryFogTest`, `FogTests.outboundChannelsRespectFogWithPositiveAndNegativeControls` |
| `strategos:unit_detail` | PLAYER | `Replication.sendDetails` / `ReplicationService.detail`: own live units or explicit ADMIN observer only; hidden attack target stripped | `ReplicationTests`, `FogTests.outboundChannelsRespectFogWithPositiveAndNegativeControls` |
| `strategos:faction_state` | PLAYER | `Replication.sendFactions`: primary or observed faction treasury, population, workers and techs. Omniscient observers get each faction's state | `CoopReplicationTests`, `ReplicationTests` |
| `strategos:building_memory` | PLAYER | `Replication.sendBuildings` / `fogMemory`: immutable positive observations excluding all currently visible live buildings (even past live frame cap) | `BuildingMemoriesTest`, `LiveFogStateTest`, `FogTests.buildingMemoryAndSharedExplorationSurviveSaveAndLoad` |
| `strategos:scenario_objectives` | PLAYER | `Replication.sendObjectives`: public objectives and only the recipient's faction objectives, or every visible objective for omniscient observers | `ScenarioTests` |
| `strategos:building_state` | PLAYER | `Replication.sendBuildings` / `fogBuildings`: own + positively visible live buildings filtered before 512-entry cap; queue/rally owner-only | `LiveFogStateTest`, `BuildingTests`, `FogTests.buildingMemoryAndSharedExplorationSurviveSaveAndLoad` |
| `strategos:deposit_state` | PLAYER | `Replication.sendDeposits` / `fogDeposits`: positively visible deposits filtered before 64-entry cap | `LiveFogStateTest`, `ReplicationTests`, `FogTests.outboundChannelsRespectFogWithPositiveAndNegativeControls` |
| `strategos:fx` | TRACKERS_OF, SEES_CELL, SEES_EITHER, PLAYER | `FxSender` / `OutputAppliers` / `NetGateway.toVisibleEvents`: unit FX to authorized trackers; world/block-crack/`BlockFell` (`FxKind.BLOCK_BREAK`) FX per event cell (`Audience.SeesCell`); shots per either endpoint | `RecipientFxTests`, `FogTests.outboundChannelsRespectFogWithPositiveAndNegativeControls` |
| `strategos:match_event` | MATCH, VIEWING_FACTION, PLAYER | `OutputAppliers`: public defeat/end/phase/WAVE telegraph and victory countdowns to match; under-attack `ALERT` to the attacked faction and its authorized observers; `NetViews.joined` replays running countdowns to the joining player | `MatchTests`, `OutputAppliers` audience checks |
| `strategos:debug_feed` | PLAYER | `DebugFeed`: operator-permission-gated diagnostic subscription only; revoked on permission/role change | `DebugTests` |

Ten registered C2S payloads are not outbound channels: `commands`, `ui_query`,
`tutorial_request`, `full_setup`, `template_ack`, `camera_jump`, `mode_switch`, `match_control`, `skirmish`,
`lobby_action`, `ping` and `debug_subscribe`. Their connection identity, rate
limits, epoch checks and target visibility validation remain independent gates.

## Vanilla and semantic channels

| Channel | Verified source and guard | Automated proof (positive + negative) |
|---|---|---|
| Unit body pairing | `UnitEntity.broadcastToPlayer` -> `BodyEvents` -> `FogGate` (fail-closed; explicit ADMIN observer only) + `TrackerRefresher` targeted `TrackedEntity.updatePlayer` every 5 ticks and on chunk arrival; no `updatePlayer` cancellation mixin | `FogTests.aHiddenEnemyIsNeverPaired`, `FogTests.pairsWithin6UnpairsWithin15`, `FogTests.alliedVisionPairsEnemyForStationaryViewerAndUnpairsOnRetreat`, `EngineSurfaceInventoryTest.inventoryHasNoUpdatePlayerCancellationHook` |
| Unit equipment | `NetGateway.equipment` broadcasts `ClientboundSetEquipmentPacket` strictly to the body's authorized vanilla trackers | `FogTests.equipmentUpdatesFollowAuthorizedPairingOnly` |
| Sounds | `UnitEntity` suppresses server positional `playSound`; `BodyEvents.onUnitSound` cancels server `PlayLevelSoundEvent.AtEntity` for `UnitEntity`; `FxSender` plays scoped unit audio client-side | `FogTests.entitySoundIsSuppressedAndPathParticlesStayWithTheOperator` |
| Particles | `FxSender` filters world/attached FX per event cell; `InspectCommands` sends debug path particles only to the invoking `ServerPlayer` (console gets text only) | `RecipientFxTests`, `FogTests.entitySoundIsSuppressedAndPathParticlesStayWithTheOperator` |
| Projectile FX | `ShotFx` -> `FxSender` -> `Audience.SeesEither` -> `NetGateway.toVisibleEvents` filters each shot by source OR destination cell sight | `RecipientFxTests.worldAndShotBatchesContainOnlyEventsVisibleToTheirRecipient` |
| Health bars | `unit_hud` via `HudMemory` with cache revocation on hide; no HP mirrored in vanilla synced entity data | `HudMemoryFogTest`, `FogTests.outboundChannelsRespectFogWithPositiveAndNegativeControls` |
| Selection details | `unit_detail` requires owner primary faction or explicit ADMIN observer; visible enemy summary never grants detail | `FogTests.outboundChannelsRespectFogWithPositiveAndNegativeControls`, `ReplicationTests` |
| Map summaries | `unit_summary`, `building_state`, `building_memory`, `deposit_state` filtered per viewer before frame caps | `FogTests.noDotDataForFoggedUnits`, `FogTests.buildingMemoryAndSharedExplorationSurviveSaveAndLoad`, `LiveFogStateTest` |
| Pings | `NetGateway.ping` sends `team_ping` strictly to current locked primary allies with cooldown and recipient epoch | `TeamPingTests.teamPingsReachOnlyCurrentPrimaryAlliesAtTheExactCooldown` |
| Block-break progress | `BlockCracked` -> `FxSender` -> `Audience.SeesCell` -> `NetGateway.toVisibleEvents` per event cell | `FogTests.outboundChannelsRespectFogWithPositiveAndNegativeControls` |
| Falling blocks (`BlockFell`) | `OutputAppliers` routes `BlockFell` -> `FxKind.BLOCK_BREAK` / `Audience.SeesCell` -> `NetGateway.toVisibleEvents` per event cell, closing the unfiltered `level.levelEvent` broadcast leak | `FogTests.outboundChannelsRespectFogWithPositiveAndNegativeControls` |
| Placement occupancy (`PlaceBuildingRule` / `PlaceWallRule` / `Placing.world` / `QueriesImpl` / `Construction.commit`) | Exploration checked (`Placing.allExplored`) before live occupancy or node checks so unexplored ground returns `NOT_EXPLORED`; explored-fog placement reads `BuildingMemory`, own/allied territory, and baseline terrain only, while `Construction.commit` cancels and refunds 100% on live collision so hidden enemy buildings, unseen node changes, hidden terrain edits, and hidden enemy gates never alter viewer placement outcomes or gate allowance | `FogQueryAuthorityTest`, `PlacementWorldCacheTest` |
| Scoreboard teams | `PlayerNameTeams` builds a recipient-local `Scoreboard` with connected human player names only; never mutates the server scoreboard and never adds `UnitEntity` members | `LobbyPreparationTests`, `FogTests.outboundChannelsRespectFogWithPositiveAndNegativeControls` |
| Enemy commanders | `CommanderGuard` + `ServerPlayerMixin#broadcastToPlayer` hide cross-faction RTS spectators even on lit cells; co-op same-faction commanders and explicit observers remain visible (NET-09) | `CommanderPairingTests.visibleEnemyBodyIsRemovedWhenItEntersCommanderModeButCoopCommanderRemains` |
| First-person bodies | `CommanderGuard` + `TrackerRefresher` gate cross-faction first-person bodies by current team cell sight, updating stationary viewers on fog transitions | `CommanderPairingTests.stationaryBodyFollowsCurrentFogEvenWhenTheUnitVisibilityVersionDoesNotChange` |
| Mirages/minimap ghosts | `BuildingMemories` / `building_memory` carry immutable last-seen records only, cleared only on positive full-footprint observation | `BuildingMemoriesTest`, `ClientBuildingMemoryTest`, `FogTests.buildingMemoryAndSharedExplorationSurviveSaveAndLoad` |
| Territory borders | `Replication.sendTerritory` masks unexplored enemy tiles to `NEUTRAL`; own/allied and explored tiles stream via `TerritoryFeed` | `TerritoryTests`, `FogTests.outboundChannelsRespectFogWithPositiveAndNegativeControls` |
| Terrain/block states | **Arena matches gated (FOW-06):** `FogTerrainService` + `FogChunkPacket` + `ChunkMapFogMixin` / `ServerGamePacketListenerFogMixin` mask arena chunk/section/block/light packets per viewer from the start-of-match baseline + last-seen cell memory (`FogTerrainMemory`); open-world areas are explicitly excluded per M15 spec §1.2 | `FogTests`, `CoexistenceTests`, `FogTerrainMemoryTest`, `FogChunkPacketTest` |
| Entity-ID counter | **Accepted side channel (ADR-0016):** vanilla entity ID allocation sequence is not obfuscated | Documented per FOW-05 / ADR-0016 |

## Contract mapping and integration boundaries

`FogAudience.Channel` names entity-information policies, not payload IDs. A known
payload may carry different event classes (notably `fx` and `match_event`), so
declaring its `Audience.Kind` is necessary but insufficient. Unknown semantic IDs
deny, even for an observer/owner; outside-match evidence always denies. Only
explicitly classified observers and owners bypass ordinary entity sight. Direct
sharing authorizes allied body/commander/first-person channels. Only owners and
explicit observers can receive detail; visual contact alone can authorize
summary. The decision switch is exhaustive: a new semantic channel must acquire
an explicit policy to compile.

Projectile destination sight authorizes only `PROJECTILE`; remembered information
authorizes only `MIRAGE`. `SCOREBOARD_TEAM` always denies unit membership. Public
catalogue/lifecycle, public player-name team colours and the intentional `WAVE`
telegraph are classified separately from hidden entity channels; owner-only
faction state is not made public by sight.

[BodyEvents]: ../../mod/src/main/java/dev/strategos/mod/server/body/BodyEvents.java
[FogGate]: ../../mod/src/main/java/dev/strategos/mod/server/fog/FogGate.java
[NetGateway]: ../../mod/src/main/java/dev/strategos/mod/server/net/NetGateway.java
[Replication]: ../../mod/src/main/java/dev/strategos/mod/server/net/Replication.java
[ReplicationService]: ../../core/src/main/java/dev/strategos/core/sim/replicate/ReplicationService.java
