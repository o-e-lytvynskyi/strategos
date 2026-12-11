# M14 — Expansion: implementation spec

Cards: [roadmap/M14-expansion.md](../roadmap/M14-expansion.md#cards) (ECO-12, ECO-13, CMB-14, CMB-15, BLD-14,
TERR-04, MATCH-10, MATCH-11, MATCH-15, ORD-08, PATH-14, UNIT-08, CIV-03, ART-05, PERF-18), CIV-02 and ART-04
(deferred from M10, [roadmap/M10-second-civilisation.md](../roadmap/M10-second-civilisation.md#cards)), MAP-08 (new,
M13's import-lighting follow-up), and PERF-13's open criterion (M13's halo strips). Claimed on the owner's word in the
developer session, 2026-12-08 («готовимся брать м14»). Developer: `o-e-lytvynskyi`
([branch file](../branches/o-e-lytvynskyi-m14.md)). Base: `main` at 11376887 (M13 merged).

**The cards are approved, except the civilisations.** The owner's word in the developer session, 2026-12-08: «все
автономно, решения принимай сам рекомендуемые». The recommended option is to approve the M14 cards as specified here,
as M11 and M13 did. Fifteen cards are `specified`: the thirteen non-civilisation cards of M14, MAP-08, and PERF-13
(`in_progress`, unchanged). CIV-02, ART-04, CIV-03 and ART-05 wait for open decision D-03 and the choice of
civilisations 3 and 4, which AGENTS.md keeps for the owner ("For the owner" 1). They stay `deferred` / `proposed` and
Part E (§1.2) waits for them. Every deviation from the cards is in §1.6, where the owner can veto it.

## 0. Read this first

### 0.1 Authority

As M13 §0.1. The architecture and the ADRs decide *what*; this spec decides *how M14 builds it*. The cards define the
scope and the acceptance, ROADMAP.md holds the statuses, and a disagreement is a §1.6 row. M14 writes one ADR,
[ADR-0035](../adr/0035-naval-mobility-and-ship-bodies.md) (water mobility, ship bodies and carriers; Proposed with
this spec, Accepted at T23), and adds a dated note to
[ADR-0028](../adr/0028-diplomacy-authority-persistence.md) for neutral relations (T18).

**Nothing waits for an unfinished milestone.** Every card dependency is `done` or `accepted` on `main` (the claim's
assessment, branch file). M15 (`lev1pes`, reserved) follows M14 and touches nothing here yet.

### 0.2 Working rules for every task

M13 §0.2 holds, with these changes:
- **Old matches stay bit-identical.** A match that uses none of M14's content — no new building, unit, victory,
  relation, aura or water class — keeps every pinned state hash, journal, golden and `:core:openingBalance` result.
  Every new store is skipped in the hash and the blob while empty (the `CaptureStore.empty()` pattern). A changed
  legacy hash is a bug, never a re-pin.
- **The health task splits move code, never behaviour** (T1). Hashes, journals and goldens are unchanged by T1;
  `jmhCompare` is green after it.
- **New content does not move the default civilisation's balance.** Every M14 building and unit is gated behind its
  phase (Town or City) or a setup option, so `:core:openingBalance` (78 % by conquest, median 36:02 at M11's close)
  stays in its band. A move is recorded the same day (strategos-dev §3.5).
- **`:core:test`'s CI budget.** M13 ended at 127 s on two CI workers (5-minute limit). Every task that adds core tests
  checks the suite's local time against M13's 84 s on two workers; whole-match tests go to `verifySlow` from the
  start (`@Tag("slow")`), not after CI turns red.
- **Quiet-Mac runs** (perf batches, `jmhCompare`, PERF-13's and PERF-18's scenes) wait for the owner's go: the
  session says when one is needed and goes on with other work meanwhile.
- **Windows.** M14's L4 checks are batched in T32. No restriction stands today.

### 0.3 Code conventions

M13 §0.3 holds. Additions:

| Topic | Rule |
|---|---|
| Packages | Core: `sim.aura` (`AuraStore`, `AuraSystem`), `sim.hero` (`HeroRoster`), `sim.victory` (`VictoryState`, `WonderClock`, `RelicStore`, `SiteStore`), `sim.trade` (`MarketBook`, `TradeRoutes`), `sim.naval` (`CarrierStore`, `Shoals`); `sim.combat` gains `Splash`; `sim.formation` gains the new shapes; `sim.nav` gains the water grid (`WaterNavigation`). Mod: `server.naval` (ship bodies), `client` gains `ShipRenderer`. |
| Big classes | No class over 800 lines grows (T1's list). New behaviour lives in new classes registered from `MatchCoreImpl`. |
| Persistence | `SchemaVersion` 9 → 10 at the first new field that is not optional (T16 or later); optional fields (written only when non-empty) need no bump, as in M13. Each bump adds its `Migrations` step and a released-shape fixture. |
| Hash | New stores mix into `StateHasher` only when non-empty or non-default. `PlayRules.Victory` gains values with fixed codes; the default stays unhashed. |
| Wire ids | `CommandKinds` from 42, `InputCodec` from 13, `FormationShape` codes from 2, `MaterialKind` FISH = 9, `MobilityClass` NAVAL = 2, `Surface` kind SHORE = 3. Ids are never reused or renumbered. `ModPayloads.VERSION` 10 → 11 at the first new payload. |
| Random | No new stream. Every M14 choice (splash victims, relic drops, trade partner, shoal pick) is ordered by handle or id. |
| Integers | Splash falloff, trade gain, barter prices and aura ranges are integer (thousandths, `DetMath`), never `double` in the core. |

### 0.4 Engine names

Checked 2026-12-08 against NeoForge 21.1.264's sources (`api-lookup`); every later engine name is checked in the task
that uses it (strategos-dev §3.3).

| Name | Where | Use |
|---|---|---|
| `StainedGlassBlock extends TransparentBlock implements BeaconBeamBlock`; `BeaconBeamBlock#getColor()` → `DyeColor` | StainedGlassBlock.java:9; BeaconBeamBlock.java:5 | MATCH-15's beam colour |
| `BeaconBlockEntity.tick(Level, BlockPos, BlockState, BeaconBlockEntity)`: colour from `getBeaconColorMultiplier` (:158), averaged (:168); the beam stops at a block with `getLightBlock ≥ 15` other than bedrock (:174); pyramid levels `updateBase` (:220, private) | BeaconBlockEntity.java:138 | MATCH-15: nothing opaque above the site; a 3 × 3 iron base gives level 1 |
| `LevelChunk#setBlockState(BlockPos, BlockState, boolean)` calls `LightEngine#checkBlock` per block whose light properties differ | LevelChunk.java:239, :263–268 | Why MAP-08 writes sections directly |
| `LevelChunkSection#setBlockState(int, int, int, BlockState, boolean)` | LevelChunkSection.java:58 | MAP-08's section writes |
| `ThreadedLevelLightEngine#lightChunk(ChunkAccess, boolean)` → `CompletableFuture<ChunkAccess>`; `#tryScheduleUpdate()` | ThreadedLevelLightEngine.java:171, :185 | MAP-08: light each chunk once |
| `Heightmap.primeHeightmaps(ChunkAccess, Set<Heightmap.Types>)` | Heightmap.java:38 | MAP-08 after section writes |
| `ClientboundLevelChunkWithLightPacket(LevelChunk, LevelLightEngine, BitSet, BitSet)`; `ChunkHolder#broadcast` is private | ClientboundLevelChunkWithLightPacket.java:22; ChunkHolder.java:232 | MAP-08 resends the chunk to its viewers itself (as `PlayerChunkSender.java:78`) |
| `Blocks.KELP`, `Blocks.SEA_PICKLE` (`SeaPickleBlock.PICKLES`, `WATERLOGGED`), `Blocks.BEACON`, `Blocks.IRON_BLOCK` | Blocks.java:5361, :5883, :2903, :1270; SeaPickleBlock.java:30–31 | Shoal markers; sites |
| `FluidState#isSource()`, `FluidTags.WATER` | FluidState.java:37; FluidTags.java:8 | The water grid's capture |
| `EntityDimensions.scalable(float, float)`; vanilla `Boat` (not used) | EntityDimensions.java:37; Boat.java:55 | Ship bodies (ADR-0035) |

## 1. Goal, demo and scope

### 1.1 Goal

The deeper feature set of the catalog's T2, each card on its own: catapults that break stone walls; heroes whose auras
turn a fight; wonder, regicide, relic and sacred-site victories; territory decay; corrals, trade and barter; neutral
diplomacy with tribute and shared vision; two new formations; naval play on a lake map; and, after the owner's choice,
three more civilisations with their art. The Done gate (roadmap card file):
1. every acceptance criterion of the approved M14 cards passes;
2. QA-16 with four civilisations: every pairing within 80–120 of 200 fixed seeds (Part E);
3. PERF-18: catapult splash, ships and traders within A–E; the 2× stress pass holds.

### 1.2 Parts

The milestone is the largest so far (about 120 card-days). It is built in five parts, each closed by a review
checkpoint on the branch (a `reviewer` over the part's commit range, recorded in the branch file) so the hand-in's
review can read it part by part.

| Part | Tasks | Cards |
|---|---|---|
| 0 Health and follow-ups | T1–T3 | M13 §10.4: the big-class splits, PERF-13 (halo strips), MAP-08 |
| A Siege and fortification | T4–T8 | CMB-15, BLD-14, ORD-08 |
| B Heroes and victories | T9–T14 | CMB-14, MATCH-10, MATCH-15, TERR-04 |
| C Economy and politics | T15–T19 | ECO-12, ECO-13, MATCH-11 |
| D Naval and the perf gate | T20–T25 | PATH-14, UNIT-08, PERF-18 |
| E Civilisations | T26–T31 | the lobby's civilisation (STATE item 36), CIV-02, ART-04, CIV-03, ART-05, QA-16 |
| Close | T32–T33 | windows, close |

T26 needs no owner decision and is built with Part D. T27–T31 start when the owner has answered "For the owner" 1. If
they have not by the end of Part D, M14 is handed in without T27–T31 and the four civilisation cards, and those become
a claim of their own (`m14-civs`) — "Decisions taken".

### 1.3 Demo script (L7, the owner)

1. `scripts/playtest.sh`, then `/strategos skirmish strategos:lakeside observe seed=14` (two computers on the lake map,
   T21): fishing boats work the shoals, a transport lands troops across the lake, warships duel.
2. A skirmish against the computer on `strategos:proving_ground` with `victory=wonder`: reach City, build the wonder,
   watch the countdown reach every player (MATCH-10).
3. In the same match: a market, two traders between own markets, a barter that moves the price (ECO-13); a corral that
   trains sheep (ECO-12).
4. Catapults packed and unpacked, a volley into a clump (splash) and into a stone wall with a gate; units walking on the
   wall top (CMB-15, BLD-14).
5. A hero with its aura: the stat panel of a unit inside the ring and outside it (CMB-14).
6. A map with sacred sites (`strategos:proving_ground_sites`, T13): capture one and watch the beam take your colour
   (MATCH-15).
7. The demo chapters: `./gradlew :mod:runScenario -Pscenario=demo -Pdemo=m14 -Pscenario.timeoutSeconds=1200` (T32).

### 1.4 Cards, tasks and checks (traceability)

| Card | Tasks | Acceptance → check |
|---|---|---|
| PERF-13 (open criterion) | T2 | `perftests.m_13_open_world_cap` A p99 ≤ 10 ms (quiet Mac); `HaloStripTest` (L1: a page whose neighbour is evicted keeps the same surfaces and portals as with the neighbour resident) |
| MAP-08 | T3 | 1 `MapImportLightTests.importEndsLit` (L3: after `MapImporter` reports done, no light work is pending and sampled light equals a vanilla relight of the same chunks); 2 `MapImportLightTests.writesPerChunk` (L3: light tasks queued per imported chunk ≤ 1 + its sections) |
| CMB-15 | T4, T5 | 1 `SplashTest` (L1: damage at 0, r/2, r and beyond follows the falloff); 2 `CatapultStateTest` (L1: a packed catapult refuses to fire, an unpacked one refuses to move, packing takes its time); 3 `CatapultTests.volley` (L3) |
| BLD-14 | T6, T7 | 1 `FortificationTest` (L1: non-siege damage on a stone wall ≤ 1 % of siege damage per second at equal attack); 2 `StoneWallTests.followsTerrain` (L3: a drawn wall over a slope is one continuous chain with its gate); 3 `StoneWallTests.unitsWalkOnTop` (L3) |
| ORD-08 | T8 | 1 `FormationSlotTest` extended (L1: STAGGERED and FLANK, slot error < 1 block on flat ground); 2 `FormationTests.staggered`, `.flank` (L3) |
| CMB-14 | T9, T10 | 1 `AuraTest` (L1: in range on the evaluation tick, out of range one period after leaving, never stacking with itself); 2 `HeroTests.auraInGame` (L3); 3 `perftests.m_14_auras` (L6: three heroes per faction at full population within A) |
| MATCH-10 | T11, T12 | 1 `VictoryModesTest` (L1: wonder, regicide, relics each end the match exactly as specified, and cancel when broken); 2 `CountdownTests.everyPlayerSees` (L3); 3 golden `m14_countdown` (L4, consent, T32) |
| MATCH-15 | T13 | 1 `SacredSiteTest` (L1: capture and income follow the data); 2 `SacredSiteTest.holdToWin` (L1); 3 `SacredSiteTests.glassFollowsOwner` (L3); 4 golden `m14_sacred_site` (L4, consent, T32) |
| TERR-04 | T14 | 1 `DecayTest` (L1: rates per tile kind follow the data; a garrison slows them); 2 `DecayTest.cutOffChangesHands` (L1: within ± 1 s of the computed time); 3 `DecayTests.inGame` (L3) |
| ECO-12 | T15 | 1 `CorralTest` (L1: training time, cost and yield follow the data; conservation); 2 `CorralTests.animalsStayInArea` (L3) |
| ECO-13 | T16, T17 | 1 `TradeGainTest` (L1: gain per trip over 8 test distances follows the formula); 2 `BarterTest` (L1: prices move per deal and recover per period; conservation with trade and barter); 3 `TradeTests.tradersRunUnattended` (L3) |
| MATCH-11 | T18, T19 | 1 `TributeTest` (L1: exact transfer, conservation); 2 `SharedVisionTests.onlyAfterTechnology` (L3) |
| PATH-14 | T20, T21 | 1 `WaterReachTest` (L1: water reachability equals a flood fill on 20 generated lakes); 2 `NavalPathTests.aroundIslands` (L3) |
| UNIT-08 | T22, T23 | 1 `NavalCombatTest` (L1: warships use CMB-04's rules); 2 `FishingTest` (L1: yields follow the data; boats return to the nearest dock); 3 `TransportTests.tenAcross` (L3) |
| PERF-18 | T25 | 1 `perftests.m_14_expansion` (L6: A–E for 15 minutes); 2 `perftests.m_14_expansion_stress` (L6: C p95 ≤ 50 ms); 3 the report's splash, naval and trade rows (R) |
| CIV-02, ART-04, CIV-03, ART-05 | T27–T30 | as their cards (L3 template GameTests, balance sheet, lint, goldens, the owner's look); after "For the owner" 1 |
| QA-16 (four civilisations) | T31 | `BalanceMatrixTest` over the 16 ordered pairs (L1, `verifySlow`) |

### 1.5 Moved out of M14, with the reason

- **The AI playing M14's mechanics** (catapults, walls, trade, corrals, ships, heroes, relics, sites). No M14 card asks
  for it; the AI must only not break on the new content and keep its balance. It ignores the new units and buildings
  except where its scripts already pick by class. Proposed as an M15 card in "For the owner" 3.
- **Naval trade and naval artillery.** Out of scope by ECO-13, CMB-15 and UNIT-08.
- **Walls in open-world areas.** Out of scope by BLD-14; `OpenWorldPolicy` refuses the stone wall template.
- **Splitting `PerfTests` and `PerfVerdicts`.** T25 adds M14's scene as its own class instead of growing them; the
  split itself stays a Known follow-up.

### 1.6 Differences resolved

| # | Card or document | Says | M14 does | Why |
|---|---|---|---|---|
| 1 | CMB-15 | Splash with falloff and a friendly-fire flag | Linear falloff in thousandths: full damage at the impact cell, `1000 − 1000·d/r` at distance `d < r`, zero at `r`. `friendlyFire=false` excludes the attacker's own faction and its allies; `true` also hits them, but locked-team `DamageOrigins` rules still hold | The simplest falloff that L1 can pin; AoE-style |
| 2 | CMB-15 | Catapults target units and buildings | A catapult fires at a unit, a building or a ground cell (a new attack-ground order). Its shot lands where the target was at release (no tracking), so a moving unit can dodge it | Splash on a cell needs a cell target; dodging is the counterplay |
| 3 | BLD-14 | Resistant to everything but siege | A new armour class `Fortification`: non-siege damage (anything but CRUSH from a `Siege` class unit) is multiplied by 0.01 | `MAX_RESISTANCE` 20 leaks about 12 %; a class rule is explicit and testable |
| 4 | BLD-14 | Units can stand on walls | Stone walls are 2 blocks thick and 4 high. Their tops are a second surface layer of `PageBuilder` (it already keeps up to 4 layers a column); towers at the ends and every 12 blocks carry the stair link from the ground to the top. Only infantry walk on tops | Two thick so a unit fits; towers as the only access keep gates the ground's |
| 5 | ORD-08 | Further formations, e.g. staggered and flank | Two: STAGGERED (two ranks, the second offset by half a slot) and FLANK (a line whose last quarter on each side is refused back at 45°) | The card's examples; still movement-only |
| 6 | CMB-14 | One hero alive at a time, each once per match; auras on a slower cadence | Heroes train at the civic centre in City. A faction may have one living hero; a hero that died can never be trained again. Auras are evaluated every 20 ticks (1 s), staggered by hero id, and applied as personal modifiers with a source range disjoint from abilities'. The default civilisation gets three heroes, each with one aura | 0 A.D.'s rule, AoE's cadence; three heroes cover attack, armour and gathering |
| 7 | CMB-14, D-08 | The commander-hero option | A setup option `commanderHero`: each faction starts with its first hero, and the commander's first-person view (`V`) on it is the observer of D-08 with the hero's body. Off by default | D-08 chose the observer; the option adds no new avatar rules |
| 8 | MATCH-10 | Wonder, regicide, relics, chosen in setup | `PlayRules.Victory` gains WONDER, REGICIDE, RELICS (codes 3–5), each combinable with CONQUEST as a flag set. Wonder: a City building held complete for 10 minutes. Regicide: each faction starts with a hero (as row 7); its death defeats the faction. Relics: 5 relics on the map, carried by infantry (one each), held in any own building with garrison room for 10 minutes | Defaults from AoE; data-driven in `rules/victory.json` |
| 9 | MATCH-15 | Sacred sites on map-placed beacon bases | Sites are a map object (`sacred_site`) placed by the map (authored or seeded). A site is captured by presence: points flow toward the faction with the most units within 6 blocks, uncontested. It yields 1 iron per 2 s to its owner. Hold-to-win: owning every site for 5 minutes, if the setup option is on. The beacon (on a 3 × 3 iron base) gets the owner's stained glass above it; a neutral site has none | AoE IV's rules at our scale; iron is our scarcest resource (D-10) |
| 10 | TERR-04 | Buildings cut off lose capture points to their neighbours | A capturable building on a tile that is not its owner's connected territory loses 1 % of its points per second (data), slowed by 50 % per garrisoned unit (at most 90 %). On an enemy tile the points go to that tile's owner; on a neutral tile to gaia, and at zero the building turns gaia (`CaptureStore` gains a gaia slot) | 0 A.D.'s behaviour; gaia keeps neutral tiles meaningful As built (T14): the owner's regeneration waits while the ground takes points, and an ally's connected land counts as the owner's, because the literal 1 % never outran regeneration |
| 11 | ECO-13 | Gain faster than linear with distance; an international bonus | `gain = round(g · d² / 1000)` per trip, `d` the straight-line distance between the markets in blocks, `g` from the market's data; +25 % between allied markets. Traders carry the gain from the first market and deposit it at the second, both ways | Quadratic as AoE; one formula, eight test distances |
| 12 | ECO-13 | Barter prices move with each deal and recover | Each resource has a price in thousandths around 1,000. Selling 100 lowers it by 2 %, buying 100 raises it by 2 %; prices recover toward 1,000 by 1 % every 10 s. A deal pays `100 · sell / buy` minus a 10 % fee | AoE's market at our resource counts |
| 13 | MATCH-11 | Neutral relations | A third relation, NEUTRAL, between factions not on a locked team: no automatic targeting either way; an explicit attack on a neutral is refused (`NOT_HOSTILE`) until the attacker declares war. Locked teams keep today's relations, and their hashes | Explicit war keeps accidents out of team games; ADR-0028 note |
| 14 | MATCH-11 | Shared vision for allies through a technology | A setup option `sharedVision`: `start` (today's behaviour, the default) or `technology` (allies see each other's sight only after one of them researches `cartography` at the market) | Changing M8's default would break its hashes and its team play; the card's test runs with `technology` |
| 15 | PATH-14 | A water mobility class | `MobilityClass.NAVAL` (code 2) with its own surface grid, built only in matches whose map has water units or docks (as `MobilityCache.hasLiveLarge`). A water cell is a surface whose water is at least 2 deep with 2 clear above; SHORE (kind 3) is a water cell next to standable land within a rise of 1 | Arenas without water keep their memory and hashes; budget G holds |
| 16 | UNIT-08 | Ship bodies, whose body mode or entity type an ADR decides | ADR-0035: ships are a new entity type `strategos:unit_ship` with a kinematic body on the water grid; transports carry units as records in a `CarrierStore` (garrison generalised to unit holders), unloaded at a landing point | One body path as for every unit; carried units need no entities |
| 17 | UNIT-08 | Fish deposits | Shoals are resource nodes (`MaterialKind.FISH`) on water cells, placed by the map; shown by sea pickles and kelp written through the block writer | No fish entities to tick; the block writer already owns cosmetics |
| 18 | MAP-08 (new) | — | M12's map import writes chunk sections directly and lights each chunk once; `MapImporter` reports done only when its light work is done. Criterion 2's bound is `2 × sections + 3` requests a chunk (stale block and sky light reset per written section; disable, wait and one `lightChunk` per chunk), refinement in roadmap-changes §8 | The owner's answer to M13's "For the owner" 9 (2026-12-08); the bound from T3's tests |
| 19 | Architecture, PERF-13 | A page's neighbours' edges are read live | An evicted page's LARGE summary keeps its own 60 edge columns as a halo strip (2 bytes a column, an exact run-length form for slabs, fences, hazards and overhangs), and its resident neighbours read the strip instead of walls, so an eviction rebuilds no neighbour. Infantry summaries carry none. Found building it (T2): storing the evicted page's own edge, not the neighbour's outer columns, works for restored matches too, where the resident neighbour has no summary | The owner's answer to M13's "For the owner" 7 (option a) |
| 20 | STATE item 36 | Two meanings of "civilisation" | The multiplayer lobby picks M10's `CivId`, and the art follows the civilisation's record (`CivDef.art`); M7's art pick goes | The recommendation of item 36, needed before a second civilisation |
| 21 | BLD-14 (T7) | Tops on any wall; the stair a link only | A piece's top is laid only when it stands on flat ground (± 0 rise over its footprint, taken at placement and saved as `sloped` only when set); the tower's stair is real blocks (doorway +1, steps +2 and +3 in the shaft, the walk through its far row and side openings), one surface a column so it works both ways; a stone gate's bars are 3 layers under the cap | Surfaces the core invents must stand on the blueprint's blocks: units are drawn where the core puts them, and the first cut had them float in the shaft and over open gates |
| 22 | CMB-14 (T10) | `commanderHero` puts the commander's first-person view on the hero | The option ships its start (each faction's first hero beside its civic centre); the `V` view on the hero's body is deferred (`AFTER-M14` in `CommanderService`) | D-08's observer has no way to bind to a unit's body yet; a camera-binding mechanism is its own design, and the option is useful without it |
| 23 | BLD-14 | — | A wall tower's stair is open to every faction: an enemy can climb to the walk through an open doorway and drop inside. Closing it needs a per-faction passability check in path search and motion (as gates have); found at the part checkpoint, proposed for M15 | Recorded, not built in M14 |

### 1.7 Consent plan

No restriction stands. The windows of T32, back to back: the demo chapters `m14` (about 12 minutes); the goldens
`m14_countdown` and `m14_sacred_site`, 3 runs of about 1 minute each. ART-04 and ART-05's goldens follow with Part E.

## 2. Design

### 2.1 Health (T1–T3)

**T1 splits** (M13 §10.4 item 1, and `NetGateway` now that M12 has merged):
- `MatchState` (876): the play accessors move to `PlayState`'s own facade, the snapshot plumbing to `MatchStateIo`.
- `MatchSnapshotCodec` (850): one codec class per section (`UnitsSection`, `BuildingsSection`, `PlaySection`), the
  codec keeping only the order and the version.
- `PathService` (961), `HierarchicalSearch` (877), `Clusters` (840): request bookkeeping out of `PathService`
  (`PathRequests`), level-2 corridor search out of `HierarchicalSearch` (`CorridorSearch`), cluster entrances out of
  `Clusters` (`ClusterEntrances`). `@HotPath` stays on the moved kernels; `jmhCompare` judges the move.
- `MatchRegistry` (1,461) and `NetGateway` (887): match lifecycle (`MatchLifecycle`), lobby glue (`LobbyBridge`), and
  the payload handlers by area (`MatchHandlers`, `LobbyHandlers`, `MapHandlers`).

Each class ends under 800 lines. T1 is three commits (core, nav, mod), each green on its own.

As built (T1): the lifecycle class is `MatchLifecycleOps` (the core has `sim.MatchLifecycle`), with `MatchCreation`
beside it; the payload handlers went to `NetIngress` and `NetViews`, and the play accessors to `MatchPlay`.
`ai/StrategyScript` (866) was outside T1's list and stays over 800 lines (a health item for M15).

**T2 halo strips** (PERF-13; §1.6 row 19): an evicted page's LARGE `PageSummary` gains its own edge columns as a
`HaloStrip` (`haloFloor`, `haloClear`, 2 bytes a column, about 120 bytes a page; run-length for complex columns).
`LargeNavigation.columns` reads an evicted neighbour's strip instead of treating it as wall; `rebuildHalos` runs only
for victims without a strip; a returning page rebuilds its neighbours only when its edge differs from its strip. A
footprint change on an evicted page marks its neighbours dirty as a resident page's would. `RegionFile.FORMAT_VERSION` 1 → 2 (old regions are rebuilt
at load; they are caches). Then `m_13_open_world_cap` is re-measured on a quiet Mac.

**T3 import light** (MAP-08): `MapImporter` writes each chunk's blocks into its `LevelChunkSection`s directly (no
per-block light task), primes the heightmaps, asks the light engine to light the chunk once, and resends the chunk to
its viewers. `step()` reports done only when every imported chunk's light future has completed. `BlockWriter`'s
ownership and `ProtectedBlockIndex` are written for the same cells as today. `TerrainHash` ignores light, so pinned map
hashes hold. The test-side `LightBarrier` goes.

### 2.2 Catapults and splash (CMB-15; T4, T5)

- **Data.** `templates/unit/catapult.json`: `Siege` class, mobility `large` (as the ram), `Ranged` with `minRange` 8,
  `range` 40, `Splash/radius` 3, `Splash/friendlyFire` false, damage CRUSH; `Deploy/packTicks` 60,
  `Deploy/unpackTicks` 60. Trained at the arsenal in City.
- **States.** `UnitAi` gains `PACKING`, `UNPACKED`, `UNPACKING` (state ids 34–36). Move orders on an unpacked catapult
  queue a pack first; fire orders on a packed one queue an unpack. `CatapultRules` holds the transitions;
  `UnitAi.java` gains only the dispatch lines.
- **Targets.** `Ranged` and `ShotSystem.release` accept a building handle or a ground cell (`ShotAim` gains a cell
  target). `AttackRule` routes a catapult's attack on a building to ranged fire, not `BURN`. A new command `ATTACK_GROUND`
  (kind 42) targets a cell. Within `minRange` the catapult refuses (`TOO_CLOSE`) and an attack-move does not pick that
  target.
- **Splash.** `sim.combat.Splash`: at impact, units in the `UnitGrid` within `r` and buildings whose footprint is
  within `r`, sorted by handle, take `damage · falloff(d) / 1000` (§1.6 row 1). `ShotStore.Shot` gains the splash
  radius and the friendly-fire bit, written only when non-zero (legacy hashes hold).
- **Mod.** The catapult body uses `unit_large`'s 2 × 2 kinematic path with a new model; the shot is the existing
  projectile renderer with a boulder item; impact particles at the cell.

### 2.3 Stone walls (BLD-14; T6, T7)

- **Data.** `stone_wall`, `stone_wall_gate`, `stone_tower` templates in Town, `Fortification` armour class (§1.6 row
  3), blueprints in `PlaceholderBlueprints` (stone bricks; the Roman remap in `CivilisationArt`). `WallLine` places
  towers at the ends and every 12 blocks (§1.6 row 4); `PlaceWallRule` and `ClientWall` accept a template's tower
  spacing from data, so palisades keep theirs (none).
- **Damage.** `DamageFormula` applies the `Fortification` rule after resistances; `Siege` units' CRUSH bypasses it.
- **Gates.** `GateDoorBlocks` takes the gate's door block and layer count from the template (palisades: fence gates, 2
  layers; stone: iron bars, 3 layers under the wall's cap, so the walk crosses an open gate on blocks — T7, §1.6 row 21). `GateOverlay.MAX_GATES` 64 → 128 (a cap only: nothing is sized by it, and the overlay saves and
  hashes only the gates that exist).
- **Tops** (T7). `FootprintOverlay` marks a wall cell `blocked` for the ground layer and `walkable top at +4` for a
  second layer. `PageBuilder` emits the top as an extra surface (`MAX_LAYERS` 4 holds), and towers carry a stair link
  between the ground layer and the top layer. `TerrainSystem`'s eviction spares units on a top layer. Infantry only:
  `LARGE` and `NAVAL` grids ignore tops.

### 2.4 Formations (ORD-08; T8)

`FormationShape` gains STAGGERED (2) and FLANK (3). `FormationLayout.assign` gains their slot geometry; the controller,
reach and crossing margins are reused (FLANK's refused wings widen the margin by one slot). The formation card gains
two buttons in slots 12–13's row, moved one column right of the existing pair. As built (T8): that row is full (patrol, guard, box, line, stop), so staggered and flank take the top row's cells 2
and 3 above box and line, only where no ability button took them (abilities keep their cells), and always have keys
(Shift+M, Shift+U). STAGGERED is two ranks re-centred across the facing; FLANK's ranks step back `spacing · √2` where a
rank has wings (the 45° arms of two ranks one slot apart would come within `0.77 · spacing`), and a clearance push
keeps any shorter rank under a wider rank's wings a slot away.

### 2.5 Heroes and auras (CMB-14; T9, T10)

- **Auras** (T9). `content.AuraDef` (radius, period, target classes, own/allied, modifiers). `sim.aura.AuraSystem` runs
  in `UNIT_AI` every tick and evaluates the heroes whose `id % period == tick % period`: the units in range (via
  `SpatialQueries`) form a sorted handle set; the system diffs it against the last set and calls
  `StatService.addPersonal`/`removePersonal` only for the changes. Sources: `Integer.MIN_VALUE + 4096 + hero slot`.
  `AuraStore` (last sets) is saved and hashed only when non-empty.
  As built (T9): any unit template may carry `Auras` (heroes are T10's use of it), evaluated by its handle's slot
  index (`Handle.index % period`); the source is per aura definition, `Integer.MIN_VALUE + 4096 + aura index`, so one
  aura never stacks with itself, with a cover count per (unit, aura) so a unit keeps it while any emitter covers it;
  an emitter's death releases its covers the same tick; garrisoned units neither emit nor are covered; abilities are
  capped below 4096 so the ranges stay disjoint.
- **Heroes** (T10). `sim.hero.HeroRoster` per faction: the living hero handle and a bitset of the heroes used.
  `TrainRules` refuses a second living hero (`HERO_ALIVE`) and a used one (`HERO_USED`). The default civilisation's
  three heroes: `hero_strategos` (+15 % attack to soldiers within 12), `hero_quartermaster` (+20 % gather rate to
  workers within 16), `hero_shieldbearer` (+2 armour levels to soldiers within 10). Each has one ability (UNIT-10).
  The `commanderHero` option (§1.6 row 7) spawns the first hero at start.
  As built (T10): a hero is a template with the `Hero` class token (at most 64); `HeroRoster` keeps the living hero and
  a bitset of those used, saved and hashed only when non-empty; `TrainRules` also refuses a hero while one is queued
  anywhere (`HERO_QUEUED`) and a batch of more than one (`LIMIT`); "soldiers" are `Infantry Cavalry` (archers
  included), as the armour techs filter; abilities: strategos `war_cry` (a timed attack and speed boost around him),
  quartermaster `field_rations` (an area heal), shieldbearer `shield_slam` (area crush). `commanderHero` rides bit 1
  of the setup flags byte. The commander's `V` view on the hero's body is deferred (§1.6 row 22).

### 2.6 Victories (MATCH-10; T11, T12)

- `PlayRules.Victory` becomes a flag set with fixed codes (CONQUEST and CIVIC_CENTRE keep theirs); `FullSetup.Victory`,
  `FullSetupPlan`, `SetupPresets` and the setup screen gain the toggles. `rules/victory.json` holds the durations.
- `sim.victory.VictoryState`: one countdown per active condition (holder faction, end tick), checked in `FinalSystem`
  after conquest. Broken conditions cancel their countdown. The countdown reaches every client as a `MatchNews`
  entry (start, cancel) and is drawn by `HudBanners` with the remaining time.
- **Wonder** (T11): `templates/building/wonder.json` in City; the countdown starts when it completes and cancels when it
  is destroyed or captured. **Regicide** (T11): the setup's hero (§1.6 row 7) is marked regicide; its death defeats the
  faction through `VictoryResolution`.

  As built (T11): the victory rules are one value, `shared.Victory` (a record over a 6-bit mask since T13 added SITES 6, 5 bits at T11: CONQUEST 0,
  CIVIC_CENTRE 1, WONDER 3, REGICIDE 4, RELICS 5; NONE is the empty set, code 2), used by both `PlayRules` and
  `FullSetup`. A single flag keeps its id and wire code; a combination is the ids joined by `+` in saves, journals and
  `RuleChange` (whose strings may now be 64 bytes, from 32) and `0x80 | mask` in `FullSetup`'s byte. RELICS is defined
  but refused by `FullSetupPlan` and `RuleChange` until T12. A faction's wonder countdown follows its first completed
  wonder still standing; when that one is destroyed or captured the countdown is cancelled and, if another completed
  wonder of the faction stands, a new one starts the same tick. The holder being defeated by any rule cancels it too.
  Every check's defeats of a tick are collected and resolved once, so a mutual elimination (conquest on one side,
  regicide on the other) is a draw, and so are countdowns of non-allied holders that end on the same tick (locked
  allies win together). Regicide gives each faction its civilisation's hero, or the first hero of the roster when the
  civilisation has none, and the same spawn serves `commanderHero` (one hero, never two); the hero cannot be deleted
  by its owner; under regicide without the centre rule every undefeated faction stays in play, so the last one
  standing wins. A hero that dies leaves no handle behind: the loss is kept as its own flag until the same tick's
  check reads it. Countdowns go out on `match_event` (two new kinds), and a joining player gets the running ones.
- **Relics** (T12): `sim.victory.RelicStore` (relic id, carrier or holder building or ground cell). Infantry pick up a
  relic with a new `PICK_UP` order (kind 43); death drops it on the cell; entering a building with garrison room puts it
  there; a building's capture or destruction moves or drops it. 5 relics are placed by `SeededMaps` (or the authored
  map) as `relic` map objects. The mod shows a relic as a floating item entity-free display (a block display of a
  gilded blackstone) over its holder.

  As built (T12): the order is `OrderKind.PICK_UP` (17), sent as the `PickUp` command (wire 43); the start places the
  relics with an admin `SpawnRelics` (wire 44) in `MatchRuntime.beginStartup`, from the map's `relic` objects
  (`MapPopulation.relics`, checked against the bounds at load) or, without them, `rules/victory.json`'s count by
  `RelicPlacement`: SplitMix64 draws over the match seed, on land a start slot reaches, not under a building, a
  deposit or a treasure, 8 columns from the edge (dropped on a map too narrow for it), 24 from every start slot and 20
  from the relics before it, the two distances halved up to three times and then dropped. `SpawnRelics` never refuses:
  it places as many as fit and logs a shortfall once, so no map faults the start. A scenario whose victory has relics
  turns them on with its start `RuleChange` (accepted during the start even with no relic yet), and `SpawnRelics`, the
  last startup command, places them after the scenario's buildings and deposits. A relic is taken within 2.5 columns
  and 1.5 blocks up or down (a unit stuck in a crowd within reach still takes it when it gives up); death drops it on
  the carrier's cell, on the floor of that column nearest the carrier, and a fallen building lowers the relics on its
  footprint to the ground; a carrier garrisoning its own faction's building leaves it there, and nothing takes it out;
  the building keeps it through capture and drops it on its footprint's middle cell when it falls. No building is
  placed over a relic on the ground. One faction holding every relic in its completed buildings (carried ones do not
  count) starts the relic countdown (`relicHoldTicks`, 12,000); turning relics on mid-match is refused (`UNSUPPORTED`)
  while the match holds none. `RelicStore` is saved and hashed only once a relic exists. Relics are public:
  `relic_state` goes to every player of the match at the summaries' pace with positions to a quarter block, and the
  mod draws each as a gilded blackstone block in an `AFTER_ENTITIES` pass (`RelicRenderer`), not a block display. The
  relic tests are `RelicVictoryTest` (L1) and `RelicTests` (game tests, the real start).

### 2.7 Sacred sites (MATCH-15; T13)

`sacred_site` map objects (§1.6 row 9) are built at match start by `MatchRuntime.beginStartup`: a 3 × 3 iron base and a
beacon, through the block writer, protected. `sim.victory.SiteStore` keeps owner and points per site; presence capture
runs in `CaptureSystem` as a separate pass (sites are not buildings). Income goes through a new `Treasury` flow
(`granted` from `site`). On an owner change the core emits a `WorldEffect` at `COSMETIC` priority that sets the block
above the beacon to the owner's `<dye>_stained_glass` (or air when neutral); the faction's dye comes from
`PresentationSetup` (moved from `client.look.FactionPalette` into `core.shared` so the core can read it). A map
`strategos:proving_ground_sites` with four sites is added for tests and the demo.

  As built (T13): `sacred_site` map objects (checked against the bounds at load) are always built; a seeded map places
  `siteCount` (3) only when the victory has the new flag SITES (code 6, id `sites`), by SplitMix64 draws on a stream
  apart from the relics', on reachable land where a 3 × 3 pad fits, 12 columns from the edge and 20 from every start,
  relaxed as relics are, never faulting the start. The admin `SpawnSites` (wire 45) is queued before `SpawnRelics`;
  the startup's population commands are built by `StartupPopulation` (moved out of `MatchRuntime`). `SiteStore` keeps
  each site's cell, owner and claim, saved and hashed only once a site exists. Capture is a pass of `CaptureSystem`: a
  side's units (allies are one side; garrisoned, dead and defeated units do not count) within a 6-block cylinder, with
  no other side among them, add 2 points a second to its claim, 40 points own the site, a claim decays 1 a second with
  nobody near; ties go to the lowest faction. An owner gets 1 iron every 40 ticks through Treasury's seventh flow
  `sited`, saved and hashed only once paid. Hold-to-win needs one faction to own every site for `siteHoldTicks`
  (6,000) through the T11 countdowns; turning sites on mid-match with none is refused as relics are. The pad, the
  beacon and the cell above it are world claims, protected, rebuilt on chunk load: the cell above is the owner's
  `<dye>_stained_glass` (`core.shared.FactionDyes`, moved from `client.look.FactionPalette`) or claimed air when
  neutral, so no player block hides the beam there; right-clicking a site beacon is cancelled (no beacon menu). The
  column higher up is not cleared, so a tree or overhang can still block a beam. The tests are `SacredSiteTest` (L1,
  `holdToWin` among them, a legacy hash pinned) and `SacredSiteTests` (game tests: the glass follows the owner, the
  real start, a scenario turning sites on).

### 2.8 Territory decay (TERR-04; T14)

`sim.territory.Decay` runs after `TerritorySystem` (only once it has recomputed at least once), over complete
capturable buildings, sorted by handle, every 20 ticks (§1.6 row 10). `CaptureStore` gains a gaia slot (index
`factions`), saved and hashed only when non-zero. `BuildingLife.transfer` accepts gaia. Rates in
`Capturable/decayRate` (template) with a default in `rules/territory.json`; fields and walls are not capturable and
never decay.

As built (T14): `CaptureStore` keeps Gaia's share in the capture rows (a row widens to Gaia's slot only while Gaia
holds points, saved as kind 2; rows without it save and hash as before). `Decay` runs once a second after
`TerritorySystem`: a complete capturable building whose anchor tile is not its side's connected land (an ally's
connected land counts as its own) moves its rate of its points — 1 % (`rules/territory.json` `decayRate` 10 ‰), 50 %
slower per garrisoned unit to at most 90 % (`garrisonSlow`, `maxSlow`), a template's `Capturable/decayRate` or
`garrisonSlow` replacing them, 0 turning it off — to the tile's owner, or to Gaia on a tile that is nobody's or its
own side's unconnected land. The spec's literal model never fired (regeneration, 10 a second for a barracks, outran 1
% of 800), so the owner's regeneration waits while the ground takes points, and resumes back on connected land, where
the building heals. A side with no connected land anywhere has nothing to be cut off from and never decays. At zero
the building goes to the row's highest holder; a Gaia building cannot be captured, fires no arrows and takes no
orders, and its share of the capture bar is grey. A relic held in a building that decays to Gaia stays inside it
until the building is destroyed (attacking a Gaia building is allowed), so the relic victory slows but never
locks. Nothing new is saved. The tests are `DecayTest` (L1) and `DecayTests.inGame` (L3).

### 2.9 Corrals (ECO-12; T15)

`templates/building/corral.json` (Village, `Trainer/units`: sheep, pig). `Production` gains a `Domestic` hook: a
trained animal is spawned through `Livestock.spawn` as gaia fauna owned by the faction for gathering (a new `herdOwner`
on the fauna row), zero population. Workers slaughter it with today's gather route; horsemen gain `food/meat` and
`AttackRule` lets them slaughter their own domestic animals. Animals are clamped to `MatchBounds` on spawn and on every
move order (§2 of ECO-16 already wanders them inside it).

As built (T15): `corral` (Village, on the worker's list, wood 100, 30 s, a 7×3×7 fenced pen) trains sheep (food 50,
10 s) and pigs (food 75, 15 s), population 0. A trained animal steps out as Gaia's, clamped to `MatchBounds`, with
its meat node, and `HerdStore` records its trainer's faction as its herd owner (saved and hashed only once a herd
exists; a match without one saves and hashes as before). While it lives only its owner's workers and horsemen
(`food/meat` 3) slaughter or gather it, the AI's pickers included; its carcass is anyone's; an enemy may still kill it.
ECO-16 has no wandering and a meat node does not move, so a trained animal ignores its corral's rally and stays by
the door, moved only by the crowd as map animals are. The tests are
`CorralTest` (L1) and `CorralTests.animalsStayInArea` (L3).

### 2.10 Trade and barter (ECO-13; T16, T17)

- **Market** (T16): `templates/building/market.json` (Town), `sim.trade.MarketBook` (prices per resource, §1.6 row
  12), `BARTER` command (kind 44). `Treasury` gains `traded` and `bartered` flows (in and out), optional in the save and
  the hash, and `Treasury.broken()` includes them.
- **Traders** (T17): `templates/unit/trader.json` (trained at the market). `TRADE` order (kind 45): a home market and a
  far market (own or allied, at least 32 blocks apart). `sim.trade.TradeRoutes` holds each trader's route and cargo;
  `UnitAi` gains a `TRADING` state that walks, arrives, banks the gain (`traded` in), loads the return trip. A trader's
  death loses its cargo (a `lost` counter keeps conservation); a market's loss stops its traders.

As built (T16): `market` (Town, after the temple on the worker's list, wood 300, 50 s, a 7×5×7 hall) carries a
`Market` component (`content.MarketRules`: fee 100 ‰, step 20 per lot, recovery 10 per 200 ticks, prices 250–4,000,
and T17's `tradeGain` and `alliedBonus`). `sim.trade.MarketBook` keeps each faction's own price per resource in
thousandths from 1,000; a `BARTER` (wire 46, not 44: 43–45 went to T12–T13) of 1–100 lots of 100 needs a complete
market of the issuer's, pays `floor(100 · sell / buy)` less 10 % per lot at the lot's prices, then moves the sold
price down and the bought price up by 20 (additive, clamped to the bounds); `MarketSystem` moves every off price
10 toward 1,000 each 200 ticks, never past it. The book is saved and hashed only after a first deal. `Treasury` gains
`traded` (for T17) and `bartered` in and out as optional blocks after `sited` (the invariant and `broken()` include
them); the ledger needs nothing, as barter moves only stock. Prices reach the client in `FactionState`; a selected
market's card has a sell row and a buy row (Shift: up to five lots). The tests are `BarterTest`, `BarterCardTest` and
`BarterWireTest`.

As built (T17): `trader` (a civilian, food 100 iron 80, population 1) is trained at the market. `TRADE` (wire 47; order
kind 18, unit state `TRADING` 37) names a far market, own or allied, finished; the home is the nearest own finished
market at least 32 blocks from it. The trader walks out, and on each arrival banks its cargo as iron into its owner's
`traded` flow and loads the next leg's: `round(g · d² / 1000)` (half up, integer on doubled centres; `g` the market
data's `tradeGain` 5, +25 % between different allied owners), so the first leg out banks nothing. Cargo lives only in
`sim.trade.TradeRoutes` (saved and hashed only while a route exists), never in stock, so a killed trader's cargo
needs no `lost` counter. A route ends on another order, death, its market's destruction (at once, so no save names a
dead market) or its capture by a non-ally (at the trader's next think); a hit trader flees and starts again empty on the outward leg. A
right-click on a friendly market sends TRADE for the selected traders, the others keeping their usual order. The tests
are `TradeGainTest`, `TradeWireTest`, `TradeOrdersTest` and `TradeTests.tradersRunUnattended`.

### 2.11 Diplomacy, tribute and shared vision (MATCH-11; T18, T19)

- **Relations** (T18): `DiplomacyState` gains a relation matrix when teams are not locked (absent otherwise, so locked
  hashes hold). Callers of "not allied" that mean "hostile" (research A's list: `CombatActions`, `TownArrows`,
  `DamageOrigins`, `AttackRule`, `AttackSpreadRule`, `CaptureRule`, `CaptureMaths`, `GarrisonRules`, `Breaching`,
  `GateDoors`, `Placing`, `VictoryResolution`) read `DiplomacyView.hostile(a, b)`. `SET_RELATION` command (kind 46),
  refused while teams are locked. ADR-0028 gets a dated note.
- **Tribute** (T18): `TRIBUTE` command (kind 47): an amount of one resource to another faction, refused to enemies;
  `Treasury` gains `tributeSent`/`tributeReceived`, optional.
- **Shared vision** (T19): the `sharedVision` option (§1.6 row 14) and the `cartography` technology at the market;
  `VisionSystem.projectTeams` adds an ally's sight only when the mode is `start` or the pair has the technology.
  `saveReceived` keeps explored bits per viewer as today.

As built (T18 slice A): relations live in an **open** match only (setup option `diplomacy`: `locked`, the default,
or `open`); a lobby launch still locks teams otherwise, and locked and legacy matches are unchanged. The stance matrix
(per ordered pair ALLY / NEUTRAL / ENEMY from the lobby teams) makes a pair hostile if either says ENEMY and allied if
both say ALLY; `DiplomacyView.hostile` replaced "not allied" in every caller meaning hostile, the AI's view included.
A neutral is never targeted automatically, takes no attributed damage, and an explicit attack, attack-spread or
capture on it answers `NOT_HOSTILE` (code 25). `SET_RELATION` is wire 48 (not 46: T16–T17 took 46–47), refused while
locked or after the match ends; an alliance's end releases cross garrisons and grants, a ceasefire clears hostile
orders from whole queues. Coalitions are pairwise. Sites in open matches are contested by any hostile pair present and
taken only by the owner or its enemies; decay on a neutral's tile pays Gaia. ADR-0028 has a dated note. The tests are
`RelationTest`, `DiplomacyRelationTest`, `OpenSiteTest`, `OpenDecayTest`, `SetRelationWireTest` and the open-setup
codec tests.

As built (T18 slice B): `TRIBUTE` (wire 49, not 47) gives whole units of one resource to another faction, no fee:
refused to a hostile pair, self, Gaia, an absent or defeated faction, short of stock, after the end or by a
non-controlling issuer; allowed to a locked teammate and to an open match's ally or neutral. `Treasury` gains
`tributeSent` and `tributeReceived` as the last optional blocks (5, 6, 7, 8, 10 or 12 counters a cell; the invariant
and `broken()` include them). `PlayerAuthority` tells the client whether the match is open and the viewer's own
stances (no bytes added for locked matches). The diplomacy panel (Shift+T) lists the other factions with the
relation, the viewer's stance (buttons in open matches, read-only when locked) and a tribute row (100 a click, Shift
500, capped to stock); the news feed words relation changes, tributes and refusals from the viewer's side. The tests
are `TributeTest`, `TributeWireTest`, `OpenAuthorityWireTest`, `DiplomacyPanelTest` and `DiplomacyNewsTest`.

As built (T19): the setup option `sharedVision` (`start`, the default and today's; `technology`) rides in `PlayRules`
as an optional `techVision` (a setup flag bit, a preset key, hashed only when on), so no journal tag was needed. In a
`technology` match an ally's sight (a locked teammate, or a mutual ally in an open match) is projected only once
either of the pair has researched `cartography` at the market (food 100, wood 100, iron 50, 40 s, Town): one side's
research shares both ways. Building memories and the territory sent to the client follow the same rule; explored
ground seen before is kept, and a viewer inherits its ally's explored ground when sharing starts. The tests are
`SharedVisionTest`, `TechVisionMemoryTest`, `TechVisionSetupTest` and `SharedVisionTests.onlyAfterTechnology` (L3).

### 2.12 Water navigation (PATH-14; T20, T21)

- `MobilityClass.NAVAL` (code 2); `MobilityClass.code()` stops assuming two values. `sim.nav.WaterNavigation` mirrors
  `LargeNavigation`: its own `SurfaceGrid`, portals and components, built only when the match has a naval template in
  play or a dock (§1.6 row 15). `PageBuilder` gains a water mode: the floor at the water surface, DEEP only, and SHORE
  where a land cell within a rise of 1 is adjacent.
- `Placing.floor` accepts SHORE for templates with `Placement/shore` (the dock). Landing points: a SHORE cell and its
  land neighbour, found by `Landings.nearest(water cell, land goal)`.
- `MapChecker` checks naval reachability between docks' sites on maps that declare water.
- **The lake map** (T21): `strategos:lakeside`, 384², a central lake with two islands, authored with M12's tools and
  checked by `MapChecker`; two to four starts on its shores.
- Open-world areas: the water grid is a third summary slot in `AreaTerrainStore` (format 3, after T2's 2).

As built (T20 slice A): `MobilityClass.NAVAL` (code 2; `MobilityClass.land()` for the land-only loops). A naval cell
is a water run at least 2 deep with 2 passable, dry, harmless voxels above; its floor is the water's surface; naval
links need equal floors. Open water is GROUND and SHORE is surface kind **6**, not 3 (3 was already DOOR, which costs
1.5); it costs ships nothing extra. `sim.WaterNavigation` mirrors `LargeNavigation` on the shared `SurfaceGrid`
machinery, built lazily by the first naval request (a ship's) or, in an open-world match whose content has a naval template, by
the first eviction (slice B); while no ship lives it only remembers publications and rebuilds them at the next read;
evicted open-world pages leave it. A match whose content has no naval template allocates nothing and hashes and saves
as before. The first build of a 384² terrain took 34–40 ms in a test (T24
looks at it). The tests are `WaterReachTest` (20 seeded lakes against an independent flood fill), `WaterNavigationTest`
and `NavalMobilityTest`.

As built (T20 slice B): in an open-world match whose content has a naval template, an evicted page's water grid is
kept as a NAVAL `PageSummary` (taken from its slice before the slice goes, about 20 µs a page, median of a test; the
first eviction builds the water grid, unpaced, in one tick), so coarse ship search crosses evicted water as land search does.
`AreaTerrainStore` writes a region file as format 3 (a `FLAG_WATER` slot) only when one of its pages has a water
summary, and as format 2, byte for byte as before, otherwise; both read. A naval-content match's snapshot carries the
water summaries' hashes (an optional `waterHashes`), so a missing or stale slot is regenerated on restore. The tests are `WaterSummariesTest` and
`AreaTerrainStoreWaterTest`.

As built (T21): `Landings.nearest` gives the SHORE cell of the ship's water whose land neighbour (the goal's land
component, a rise of at most 1) is nearest the goal in a straight line, scanned ring by ring to 64 cells. A template
with `Placement/shore` stands on at least one land column and one SHORE column with at least 16 water cells beside it
(the first such placement builds the water grid). A map declares water by `dock_<n>` waypoints; `MapChecker` and
`GeneratedMapChecker` check naval reachability between them and report bad dock names. `strategos:lakeside` (384²,
four shore starts by quarter turns, two islands reachable only by water, `dock_<n>` and `shoal_<n>` waypoints) is
generated by `-Pmapgen=lakeside`, shipped in the jar, chosen in the setup screen (which still takes any typed map id)
and playable by `/strategos skirmish strategos:lakeside observe`, which, like every authored map, plays as many
scenario slots as the match has seats. The tests are `LandingsTest`, `ShorePlacementTest`, `ShoreWorldTest`,
`MapCheckerDocksTest`, `LakesideTest` and `NavalPathTests.aroundIslands` (L3, slow batch `map_lakeside`, 498 ticks).

### 2.13 Ships, docks and fishing (UNIT-08; T22, T23) — ADR-0035

- **Bodies.** `strategos:unit_ship` (`ModEntityTypes`), kinematic, `EntityDimensions` 2 × 1 for the fishing boat,
  3 × 1.5 for the transport and the warship; models in `ShipRenderer`; `TemplateLint` accepts the type and models.
- **Dock** (T22): `templates/building/dock.json` (Village, `Placement/shore`, `Dropsite/resources: [food]`,
  `Trainer/units`: fishing_boat, transport, warship). `Dropsites.dropPoint` gains a water variant (the dock's water-side
  cell). Ships spawn at the dock's water door.
- **Fishing** (T22): `MaterialKind.FISH`, shoals as nodes (§1.6 row 17), `fishing_boat` gathers `food/fish` and returns
  to the nearest dock by water path.
- **Combat** (T23): `warship` uses `Ranged` with CMB-04's rules; ships take damage as units.
- **Transport** (T23; as built below: no `CarrierStore` class, `LOAD`/`UNLOAD` are wire 51/52): `sim.naval.CarrierStore` (the garrison store generalised: a holder is a building or a unit;
  `Garrisons` keeps its API). `LOAD` (kind 48) walks units to the transport's landing point and stores them as records;
  `UNLOAD` (kind 49) at a landing point releases them onto the land cells. Capacity 10. A sunk transport kills its
  cargo.

As built (T22): `dock` (Village, `Placement/shore`, food dropsite, wood 150, 40 s) trains `fishing_boat` (naval,
`unit_ship` body 2 × 1, gathers `food/fish`, carries 20). A boat steps out at the dock's water door (it waits while the
door is taken), and returns to the nearest dock **by water** (an A* over the naval grid bounded by the best so far).
`MaterialKind.FISH` shoals of 400 food with four water slots come from a map's `shoal_<n>` waypoints through the
startup command `SPAWN_SHOALS` (wire 50, admin-only, skipping land and duplicate columns rather than refusing); only
naval gatherers work them and the AI ignores them; a sea pickle bed (waterlogged, so the column stays naval) is
kept as a world claim (as T13's site glass) while a shoal has food, water after. `strategos:unit_ship` is kinematic like every unit body, its hull
chosen from `Body/model` by `ShipRenderer`. `ClientPlacement` knows the shore rule (both sides count a 1-deep shallow
as neither land nor water; the server's verdict stands where the client's view differs). With a naval template in the builtin set, every open-world match keeps
water summaries; a save from before them restores its land summaries and gains water ones at the next eviction.
Snapshots also keep the pending paced-rebuild set (a determinism hole that predated M14). The tests are `FishingTest`,
`WaterSummariesTest`'s migration case, `PendingRebuildRestoreTest`, `ShoalBlocksTest`, `ClientShoreParityTest`,
`UnitShipTypeTest`, `ShoreViewTest` and `FishingTests` (L3: a boat works a shoal; map shoals show and are repaired;
a second match imports over the first's pickles). One `unit_ship` type serves every hull, sized for the largest
(3 × 1.5). Placement refusals now reach the news feed as text.

As built (T23): `warship` (wood 200 iron 80, 45 s, population 2, Health 600) fires with CMB-04's ranged rules at units
and ships; like an archer it cannot attack buildings (`Siege.canStrike`). `transport` (wood 150, 35 s, population 1,
Health 400) carries ten. There is no `CarrierStore` class: cargo is garrison rows keyed by the hull's unit handle
(`GarrisonStore.carriers()`, `holders()` stays buildings only), saved and hashed with the garrison, so a match without
a transport is byte-identical; the rules are `sim.naval.Carriers`. `LOAD` is wire 51 and `UNLOAD` wire 52 (not 48 and
49: T18 took them). Only the own faction's organic non-siege units board, within 4 blocks of the landing's land cell
once the hull is there; an unload voyage is a MOVE with a reserved slot and two anchors, and one that ends without a
release leaves the cargo aboard with an `ORDER_FAILED` notice. A sunk transport kills its cargo as losses; a deleted
one as a deletion, refused while it carries a regicide hero. Carried units see from the hull. The client loads by a
right-click of land units on an own transport, unloads by a right-click of a loaded transport on land or the card's
unload button (the nearest land within 24 blocks), and shows `n / 10 aboard` from a fifth `unit_detail` trailer sent
only for hulls. The tests are `NavalCombatTest`, `TransportTest`, `GarrisonCarrierRowsTest`, `CarrierOrdersTest`,
`CarrierCardTest`, `CargoReplicationTest`, `ShipModelTest` and `TransportTests.tenAcross` (L3 on lakeside).

### 2.14 The perf gate (PERF-18; T24, T25)

- **T24** fixes what T25's dry run shows, if anything, before the gated run — a placeholder task, removed if empty.
- **T25.** `core/src/testFixtures/.../M14Scene.java` on `strategos:lakeside`: four factions at 150 population, each with
  8 catapults firing splash into massed units, 6 ships (2 fishing, 2 transports shuttling, 2 warships duelling), 6
  traders, 1 hero with its aura; 18,000 ticks. `perftests.m_14_expansion` gates A–E; `perftests.m_14_expansion_stress`
  at 4 × 300 for 6,000 ticks gates C p95 ≤ 50 ms. `SoakCosts` gains `splash`, `naval`, `trade` timers for the report.
  The scene and its verdicts live in `M14Perf` (mod gametest), not in `PerfTests`/`PerfVerdicts`.

As built (T24): T24 builds T25's scene, so T25 is the measurement alone. `M14Scene` (testFixtures, played by admin
commands, refilling what dies): catapult batteries firing splash into waves of 16 spearmen every 200 ticks, two
fishing boats on shoals by the docks, two transports shuttling a squad by `LOAD`/`UNLOAD`, two warships duelling in
the north of the lake, six traders over eight markets, faction 0's hero in a fight, and a pier (a second dock) built
and demolished every 600 ticks so the water grid is updated inside the window. `perftests.m_14_expansion` gates A, C,
D and E as the default gates list does (D also for this scene, unlike the M10–M11 scenes: it holds ship pathing);
the stress pass gates C p95 ≤ 50 ms. `SystemTimes` gains `splash`, `naval` (the water grid's build, update and
eviction) and `trade` (banking and the market's healing). The report counts given-up orders per template and state.
The dry runs, unjudged on a loaded Mac: `m_14_expansion` at 3,600 ticks C p95 8.1 ms, D p99 0.17 ms, naval max 2.8 ms,
splash p99 38 µs, trade p99 40 µs; the stress pass at 1,200 ticks C p95 10.2 ms. The water grid's first build (about
35–95 ms cold on 384², 576 pages) stays one synchronous build at the first dock's placement: `Placing` asks for the
grid then, and no earlier signal exists short of building it in every match with ship content.

#As built (T25): the owner's quiet-Mac go (2026-12-11), 26a8d18e on the M4 Pro, both passes alone in
`:mod:runGameTestPerfLong`. `m_14_expansion` (406 units, 18,000 ticks) passes A–E: A p50 0.90 / p99 2.40 ms, C p95
7.38 ms, D p99 0.10 ms, E 2.7 kB/s a player; splash p99 18 µs, naval max 2.47 ms (the water grid's first build),
trade p99 27 µs; 125 orders given up over 15 minutes (101 infantry and 15 horsemen idle, 5 infantry walking, 1
archer, 3 already dead), the waves' crowded melee the dry run showed (`M14SceneTest.noElementGivesUpItsOrders` guards the rest). The stress pass (990 units, 6,000 ticks) holds C p95 9.45 ms ≤ 50. Foreign load 3.9 % (mean) of 7.5 %.
The batch's `jmhCompare` found `ShotBench.volley60` slower since T23 (miss 1.12 → 2.31 µs, collateral 7.97 → 9.53):
the shot's candidate query took its radius from every unit template, so the hulls' 1.5 widened every arrow's
query in matches with no ship. The query now counts a naval template only while a ship lives, as the large class
already did; the hit chosen is the same (a candidate is hit only within its own radius).

## 2.15 Civilisations (Part E; T26–T31)

- **T26** (no owner decision): the lobby picks M10's `CivId` (`MatchLobby`, `LobbyLaunchPlan`, `FactionPresentation`
  derived from it); `CivDef` gains `art` (skins, banner pattern, blueprint palette), and `UnitRenderer.isRoman`,
  `CivilisationArt.material` and `TemplateLint.skins()` read it. The default civilisation's art is `roman`, so every
  golden holds.
- **T27–T31** (after "For the owner" 1): CIV-02's second civilisation (two unique units, two or three bonuses, a house
  variant, phase names, balance-sheet section), ART-04's art, CIV-03's civilisations 3 and 4 in data, ART-05's art,
  and QA-16's matrix over the 16 ordered pairs (in `verifySlow`; its run time is measured and, if over an hour,
  sharded as M10's soak was). Each civilisation's distinct rules use `RuleCatalogue` entries; new entries get new ids.

As built (T26): the lobby's civilisation button picks M10's `CivId` per seat through the existing `SkirmishSetup.civs`
(CIV-01 already carried it on the wire, empty when all default), so no wire field or pin changed. `CivDef` gains an
optional `art` (palette, skins, banner; written only when not plain, so set hashes hold), the default civilisation
declaring `strategos:roman`; `UnitRenderer`, `CivilisationArt.material` and `LobbyLaunchPlan` read its palette and
`TemplateLint` its skins; the banner is parsed and kept for ART-04, read by nothing yet.
Row 20 holds in part: a non-default civilisation's art follows its record, while the default civilisation keeps M7's
seat look (plain or Roman), so default lobbies and every golden are unchanged; M7's pick goes with the second
civilisation (T27). Tests: `CivArtTest`, `LobbyCivChainTest`, `LobbyCivChoicesTest`, `LobbyCivWireTest`,
`CivArtLintTest`.

## 3. Build changes

None expected. A new runtime library is a "Decisions taken" line with its licence (MIT/Apache-2.0 compatible only).

## 4. Tests per level

| Level | M14 adds |
|---|---|
| L0 | Template lint for every new template; `RuleCatalogueTest` pins any new rule ids |
| L1 | §1.4's L1 tests; conservation (`TreasuryInvariantTest`) with trade, barter, tribute, site income; legacy-hash tests: a pre-M14 journal replays to the same hashes after every task |
| L2 | `ShipRenderer` and the countdown banner in the client unit tests |
| L3 | §1.4's GameTests, in the suites they belong to (`CombatTests`, `BuildTests`, `EcoTests`, new `NavalTests`, `VictoryTests`) |
| L4 | `m14_countdown`, `m14_sacred_site` goldens; the `m14` demo chapters (T32) |
| L6 | `m_13_open_world_cap` re-measured (T2), `m_14_auras` (T10), `m_14_expansion` and its stress pass (T25); `jmhCompare` after T1, T4, T9, T20 |
| L7 | The owner's demo (§1.3) |

## 5. Measurements before building on them

Taken on the M4 Pro, on the owner's quiet-Mac go (2026-12-09 and 2026-12-11).

| What | Result | Bound |
|---|---|---|
| T2: `m_13_open_world_cap` with halo strips | A p99 8.65 ms (10.41 in M13), C p95 11.14 ms | A p99 10 ms: **green**, PERF-13 `done` |
| T10: `m_14_auras` | A p99 5.66 ms | A p99 10 ms |
| T10: `AuraBench.steadyState121` | 0 B allocated a tick in steady state (122 units covered) | `jmhCompare`'s allocation gate |
| T20: the water grid | not measured on its own; `m_14_expansion`'s navigation memory is 7.76 MB for all classes on `strategos:lakeside` (384², 576 pages, about 13.5 kB a page); an evicted page's NAVAL summary takes about 20 µs | budget G |
| T24: the water grid's first build | about 35–95 ms cold on 384² (one synchronous build when the first dock is placed) | — |
| T25: `m_14_expansion`, `_stress` | §2.14 "As built (T25)": A p99 2.40 ms, C p95 7.38 ms, D p99 0.10 ms; stress C p95 9.45 ms | A–E; stress C p95 ≤ 50 ms |

## 6. Risks and fallbacks

| Risk | Fallback |
|---|---|
| Wall tops on a second surface layer break `PageBuilder`'s layer budget or HPA\* portals on slopes | Tops only on flat runs (± 0 rise along 4 blocks); slopes keep walls without walkable tops (§1.6 row 21) |
| The water grid costs too much memory in open-world areas (budget G) | Build it only for pages within 2 of water cells; arenas keep the full grid |
| Aura evaluation at full population misses budget A | Raise the period to 40 ticks (data), then cap the units per evaluation |
| `:core:test` over CI's budget again | New whole-match tests in `verifySlow` from the start (§0.2) |
| QA-16's 16,000 matches take hours | Shard as M10's soak (two or four shards), in `verifySoak` |
| The owner's civilisation decision does not come | M14 is handed in without Part E's four cards (§1.2) |

## 7. Task breakdown

### 7.1 Order

Part 0 first: T1 (splits) before anything that touches those classes; T2 and T3 any time after T1. Part A: T4 → T5;
T6 → T7 (T6 needs T4's siege class); T8 any time. Part B: T9 → T10 → T11 → T12; T13 after T11; T14 any time. Part C:
T15 any time; T16 → T17; T18 → T19 (T19 needs T16's market for `cartography`). Part D: T20 → T21 → T22 → T23 → T24 →
T25; T26 any time in Part D. Part E: T27 → T28 → T29 → T30 → T31, after "For the owner" 1. Then T32, T33.

### 7.2 Tasks

#### T1 · Health: the big-class splits (M13 §10.4 item 1)
§2.1. Three commits (core, nav, mod). Verify: `verify verifySlow`, `jmhCompare` (quiet Mac), hashes unchanged. Size: 2,500 (moves).

#### T2 · PERF-13 · Halo strips
§2.1. `HaloStripTest`, `RegionFile` format 2. Verify: `verify verifySlow`, `perftests.m_13_open_world_cap` and `m_13_open_world` (quiet Mac). Size: 600.

#### T3 · MAP-08 · Import lit per chunk
§2.1. `MapImportLightTests`. Verify: `verify verifySlow` (the slow map batches lose their wait). Size: 500.

#### T4 · CMB-15 · Catapult rules
§2.2 core: data, states, targets, splash, `ATTACK_GROUND`. `SplashTest`, `CatapultStateTest`. Verify: `verify`, `jmhCompare`. Size: 1,200.

#### T5 · CMB-15 · Catapults in game
§2.2 mod: body, shot, particles, the command card. `CatapultTests.volley`. Verify: `verify`. Size: 600.

#### T6 · BLD-14 · Stone walls
§2.3 data, damage, towers, gates. `FortificationTest`, `StoneWallTests.followsTerrain`. Verify: `verify`, blueprints update. Size: 1,000.

#### T7 · BLD-14 · Wall tops
§2.3 tops. `StoneWallTests.unitsWalkOnTop`, a `PageBuilder` L1 test of the top layer. Verify: `verify verifySlow verifySoak` (pathing), `jmhCompare`. Size: 900.

#### T8 · ORD-08 · Staggered and flank
§2.4. Verify: `verify verifySlow`. Size: 500.

#### T9 · CMB-14 · Auras
§2.5. `AuraTest`. Verify: `verify`, `jmhCompare`. Size: 800.

#### T10 · CMB-14 · Heroes
§2.5. `HeroTests.auraInGame`, `perftests.m_14_auras` (quiet Mac). Verify: `verify`, `:core:openingBalance`. Size: 900.

#### T11 · MATCH-10 · Victory modes, wonder and regicide
§2.6. `VictoryModesTest` (wonder, regicide), `CountdownTests.everyPlayerSees`. Verify: `verify`. Size: 1,200.

#### T12 · MATCH-10 · Relics
§2.6. `VictoryModesTest` (relics), `RelicTests`. Verify: `verify`. Size: 900.

#### T13 · MATCH-15 · Sacred sites
§2.7. Verify: `verify`. Size: 1,000.

#### T14 · TERR-04 · Territory decay
§2.8. Verify: `verify`, `:core:openingBalance`. Size: 600.

#### T15 · ECO-12 · Corrals
§2.9. Verify: `verify`. Size: 700.

#### T16 · ECO-13 · Markets and barter
§2.10. `BarterTest`. Verify: `verify`. Size: 800.

#### T17 · ECO-13 · Traders
§2.10. `TradeGainTest`, `TradeTests.tradersRunUnattended`. Verify: `verify verifySlow`. Size: 1,000.

#### T18 · MATCH-11 · Relations and tribute
§2.11. `TributeTest`, `RelationTest`, legacy-hash replay. Verify: `verify verifySlow`. Size: 1,100.

#### T19 · MATCH-11 · Shared vision by technology
§2.11. `SharedVisionTests.onlyAfterTechnology`. Verify: `verify`. Size: 500.

#### T20 · PATH-14 · The water grid
§2.12 and ADR-0035 (Proposed). `WaterReachTest`. Verify: `verify verifySlow verifySoak`, `jmhCompare`. Size: 1,400.

#### T21 · PATH-14 · Landings and the lake map
§2.12. `NavalPathTests.aroundIslands`, `strategos:lakeside` checked. Verify: `verify`. Size: 800.

#### T22 · UNIT-08 · Ships, docks and fishing
§2.13. `FishingTest`. Verify: `verify`. Size: 1,300.

#### T23 · UNIT-08 · Warships and transports
§2.13. `NavalCombatTest`, `TransportTests.tenAcross`; ADR-0035 Accepted. Verify: `verify verifySlow`. Size: 1,100.

#### T24 · PERF-18 · Dry run and fixes
§2.14. Verify: the scene once, unjudged. Size: 0–800.

#### T25 · PERF-18 · The expansion perf gate
§2.14. Verify: `perftests.m_14_expansion`, `..._stress` (quiet Mac). Size: 700.

#### T26 · The lobby's civilisation
§2.15. Verify: `verify`, the multiplayer lobby GameTests and goldens unchanged. Size: 700.

#### T27 · CIV-02 · Civilisation 2 (after "For the owner" 1)
Verify: `verify`, `:core:balanceSheet`, `:core:openingBalance`. Size: 1,200.

#### T28 · ART-04 · Civilisation 2 art
Verify: `verify`, blueprint lint; goldens in T32. Size: 800 plus assets.

#### T29 · CIV-03 · Civilisations 3 and 4
Verify: as T27. Size: 1,800.

#### T30 · ART-05 · Civilisations 3 and 4 art
Verify: as T28. Size: 1,200 plus assets.

#### T31 · QA-16 · Four civilisations
Verify: `BalanceMatrixTest` (`verifySlow` or sharded `verifySoak`). Size: 300.

#### T32 · The windows
§1.7. Verify: the goldens three times byte-identical; the demo chapters pass. Size: 600.

#### T33 · Close
strategos-dev §7: §8 checklist, Results (§10), the health check, the hand-in. Size: docs.

### 7.3 Progress

- [x] T1
- [x] T2
- [x] T3
- [x] T4
- [x] T5
- [x] T6
- [x] T7
- [x] T8
- [x] T9
- [x] T10
- [x] T11
- [x] T12
- [x] T13
- [x] T14
- [x] T15
- [x] T16
- [x] T17
- [x] T18
- [x] T19
- [x] T20
- [x] T21
- [x] T22
- [x] T23
- [x] T24
- [x] T25
- [x] T26
- [ ] T27
- [ ] T28
- [ ] T29
- [ ] T30
- [ ] T31
- [x] T32
- [x] T33

## 8. Acceptance checklist (M14 exit)

- [x] Every acceptance criterion of the specified cards passes at its level (§1.4), but MATCH-10's and MATCH-15's
  goldens, which wait for the owner's approval (a consent item).
- [x] Done gate 2: Part E moved to `m14-civs` (§1.2), D-03 unanswered.
- [x] Done gate 3: `m_14_expansion` within A–E and its stress pass (T25).
- [x] Legacy hashes, goldens and `:core:openingBalance` unchanged where §0.2 says they must be.
- [x] Earlier gates: `verify verifySlow verifySoak` green at 99c00060; `jmhCompare` green (2026-12-11).
- [ ] Acceptance (owner): a playtest per approved feature (§1.3).

## 9. Owner inputs

- "For the owner" 1: D-03 and the choice of civilisations 3 and 4 (Part E).
- The veto over §1.6, rows 6–14 above all (the rules of heroes, victories, decay, trade and diplomacy).
- The quiet-Mac runs: T1's `jmhCompare`, T2's cap scene, T10's aura scene, T25's expansion scene.
- The demo session (§1.3), after the hand-in.

## 10. Implementation results

Written at the close (T33), 2026-12-11, on `dev/o-e-lytvynskyi/m14`, after the owner's second quiet-Mac batch (the
go: 2026-12-11). Part E's T27–T31 were not built: D-03 had no answer by the end of Part D, so they go to the claim
`m14-civs` (§1.2).

### 10.1 What was built

A match now has sieges, heroes, more ways to win, an economy between players, diplomacy and a navy.

- **Health** (Part 0): the seven classes over 800 lines after M13 split by pure moves (T1); an evicted page keeps its
  edge as a halo strip, so no eviction rebuilds a neighbour (PERF-13, T2); a map import writes whole sections and
  lights each chunk once (MAP-08, T3).
- **Siege and fortification** (Part A): catapults that pack, unpack, fire on the ground and splash with falloff
  (CMB-15); stone walls, gates and towers that only siege harms, with a walk on top reached by a tower stair
  (BLD-14); staggered and flank formations (ORD-08).
- **Heroes and victories** (Part B): heroes with auras, one alive and each once (CMB-14); wonder, regicide and relic
  victories with countdowns (MATCH-10); sacred sites captured by presence and paying iron (MATCH-15); buildings cut
  off from their side's land decay to their neighbours or to Gaia (TERR-04).
- **Economy and politics** (Part C): corrals raising herds (ECO-12); markets, barter with moving prices, and traders
  paid by distance (ECO-13); open diplomacy with neutral relations, tribute and shared vision by technology
  (MATCH-11).
- **Naval** (Part D): a water mobility class with its own grid and summaries, landings and the `strategos:lakeside`
  map (PATH-14); docks, fishing boats on shoals, warships and transports carrying ten units (UNIT-08, ADR-0035); the
  expansion perf gate (PERF-18).
- **The lobby's civilisation** (T26): a seat picks its `CivId`, and `CivDef.art` carries a palette, skins and a
  banner.
- **Windows** (T32): `m14_goldens` (the wonder countdown, a captured sacred site) proposed for macOS, and seven `m14`
  demo chapters.

Cards `done`: CMB-15, BLD-14, ORD-08, CMB-14, TERR-04, ECO-12, ECO-13, MATCH-11, PATH-14, UNIT-08, PERF-18, PERF-13,
MAP-08. MATCH-10 and MATCH-15 stay `in_progress` until the owner approves `m14_goldens` (their L4 criterion, a
consent item). CIV-02, ART-04, CIV-03, ART-05 and QA-16's four-civilisation matrix go with Part E.

### 10.2 Numbers

M4 Pro, unless noted.

| What | Result | Bound |
|---|---|---|
| `m_14_expansion` (T25, 406 units, 18,000 ticks) | A p50 0.90 / p99 2.40 ms, C p95 7.38 ms, D p99 0.10 ms, E 2.7 kB/s; splash p99 18 µs, naval max 2.47 ms, trade p99 27 µs | A–E: **green** |
| `m_14_expansion_stress` (990 units, 6,000 ticks) | C p95 9.45 ms | C p95 ≤ 50 ms: **green** |
| `m_13_open_world_cap` (T2) | A p99 8.65 ms (10.41 in M13), C p95 11.14 ms | A p99 10 ms: **green** |
| `m_14_auras` (T10) | A p99 5.66 ms | A p99 10 ms |
| `m_11_ai` on `main` 11376887 (for PERF-11) | AI phase p95 1.94 ms, A p99 8.97 ms, C p95 9.11 ms | AI p95 2.5 ms |
| `jmhCompare`, 2026-12-09 (T1, T4, T9, T10) | clean against the re-taken baseline (34 rows on `main`, 36 on the branch) | the approved baseline |
| `jmhCompare`, 2026-12-11 (T20, the close) | first run red: `ShotBench.volley60` miss +106 %, collateral +20 % (the hulls' radius in every shot's query, fixed); re-run green, 36 rows, the worst `SpatialBench.rebuild1000` +11.6 %, `ShotBench.volley60` miss +3.9 % | the approved baseline |
| `:core:openingBalance` (T10, T14, T15, T18) | every criterion holds (1,400 matches, 12–13 min) | M11's bounds |
| `verify` | 1 min 22 s – 2 min 26 s over the milestone | — |
| `verifySlow` | green, 16 min 35 s – 18 min over the milestone; at the close (99c00060) 411 game tests in `verify` and all 54 slow game tests | — |
| `verifySoak` | green at T7 (1 h 16 min), T20 (1 h 11 min) and the close (99c00060; `verifySlow verifySoak` 1 h 15 min) | — |

### 10.3 Deviations

Rows 1–23 of §1.6. Read these first:

- **Row 20, the lobby's civilisation, in part.** A non-default civilisation's art follows its record; the default
  keeps M7's seat look (plain or Roman) until the second civilisation exists, so every golden holds.
- **Row 22, the commander hero without its `V` view.** The start with a hero works; binding a first-person view to a
  unit's body is a mechanism of its own (`AFTER-M14` in `CommanderService`).
- **Row 23, the wall tower's stair is open to every faction.** An enemy can climb through a tower's open doorway to
  the walk and drop inside; gates are per faction, doorways are not ("For the owner" 11).
- **Transports** (§2.13 "As built (T23)"): cargo is garrison rows keyed by the hull (no `CarrierStore`), only the
  hull's own faction boards, and a warship cannot attack buildings.
- **Stuck give-ups** (the part checkpoints): the `STUCK` notice and the GIVE_UP count fire only when an order really
  fails; units waiting for a hull, followers, guards and patrol legs tell nothing.
- **The water grid's first build** stays one synchronous build of about 35–95 ms when the first dock is placed: no
  earlier signal exists short of building it in every match with ship content.
- **The restore holes of pending footprints and terrain edits** (found before T23, pre-existing since M13's paced
  rebuilds): the snapshot keeps them, saved only when non-empty.

### 10.4 Follow-ups

1. **The health check** (2026-12-11, `main` 11376887). Over 800 lines: `ai/StrategyScript` 866 (untouched by M14);
   `nav/Portals` is at 800; nine more are at 784–796 (`QueriesImpl` 796, `MatchTerrain` 791, `StatService` 790,
   `BalanceSheet` 790, `MatchState` and `AuraStore` 789, `PlaySnapshot` 788, `RtsHud` 784). Splitting them is the
   next spec's first task. No TODO or FIXME in main code; the pre-M14 `AFTER-M6` marker in `MatchLobby` is resolved
   (`LobbyService.start` freezes and validates); `AFTER-M14` in `CommanderService` stays (row 22). No ArchUnit rule
   was loosened. `verify` held at about two minutes.
2. **Part E** (`m14-civs`): T27–T31 after D-03, with the default civilisation's M7 seat look retired by T27.
3. **The wall tower's stair** (row 23): a per-faction doorway through path search and motion, proposed for M15.
4. **The AI playing M14's mechanics** (catapults, walls, trade, corrals, ships, heroes, relics, sites): no M14 card
   asks for it; proposed for M15 ("For the owner" 3).
5. **The commander hero's `V` view** (row 22).
6. **A scenario slot's civilisation** with no lobby `civs` draws its palette while the lobby shows the default; no
   shipped scenario sets one. Resolve the empty case on the client, or reject it in the lint.
7. **Kept give-ups are not counted.** `ladderRungs()[GIVE_UP]` counts failed orders only, so the crowd soak cannot see
   a follower or a guard stalling; a second counter would.
8. **CI time.** The two M14 scenes add about 23–24 minutes to `perf.yml`'s perfLong half.

### 10.5 Planned against actual

Planned 33 tasks; built 28 (T1–T26, T32, T33), whose §7.2 sizes come to about 23,900 lines. Built in 40 commits on
top of the claim: production code +28,230 / −5,118 lines (core 20,919 / 3,174, mod 7,311 / 1,944), tests and fixtures
+31,849, docs +3,103, and the re-taken JMH baseline. Over plan: T4 and T5 (the
catapult's rules and deploy view moved into core in a second round), T7 (the wall tops' blocks and surfaces agreeing),
T12 (relics, four rounds), T14 (three slices), T20 (water summaries and their restore), T22 and T23 (two slices each),
and the unplanned restore fix of pending footprints. On plan: T1–T3, T6, T8–T11, T13, T15–T19, T21, T24–T26, T32.
