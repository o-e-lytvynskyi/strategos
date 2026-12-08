# M13 — Open world: implementation spec

Cards: [roadmap/M13-open-world.md](../roadmap/M13-open-world.md#cards) (MAP-06, CORE-09, PATH-13, MATCH-09, AI-16,
PERF-13), claimed on the owner's word in the developer session, 2026-12-04 («м15 на того, кто делает м12, м13 на того,
кто делает м11»). Developer: `o-e-lytvynskyi` ([branch file](../branches/o-e-lytvynskyi-m13.md)). Base: `main` at
37d710fe (M11 merged; M12 claimed by `lev1pes`, in progress).

**The cards are approved.** The owner's word in the developer session, 2026-12-06: «Разработку автономно веди,
принимай все рекомендуемые решения». The recommended option is to approve the six cards as specified here, as M11
did. They are `specified`. Every deviation from the cards is in §1.6, where the owner can veto it.

## 0. Read this first

### 0.1 Authority

As M11 §0.1. The architecture and the ADRs decide *what*; this spec decides *how M13 builds it*. The cards define
the scope and the acceptance, ROADMAP.md holds the statuses, and a disagreement is a §1.6 row. M13 realises
architecture §5.7 "Staying open to an open world" and §18.2 "Open-world mode". It writes one ADR:
[ADR-0034](../adr/0034-open-world-areas-and-abstract-travel.md) (Proposed with this spec, Accepted at T12). The ADR amends
§3.2, §5.7, §6.4, §6.5 and §9.3.

**Nothing waits for an unfinished milestone.** Every dependency of the cards is on `main`: CORE-01, CORE-06,
MATCH-01, MAP-07, PATH-15, PATH-08 (HPA\* exists since M1: `HierarchicalSearch`, `Portals`), BLD-07, D-08 and AI-11.
**M12** (`lev1pes`, in progress) meets M13 at three files:
- `MatchRegistry`, which T3 slims by moving the arena branches into `ArenaPolicy`;
- `Skirmishes`;
- `LobbyPreparation`, where one call changes in T3.

M13 merges `origin/main` whenever M12 lands and keeps those edits small. It touches neither the map generator nor
the setup screen.

### 0.2 Working rules for every task

M11 §0.2 holds, with these changes:
- **Arenas stay bit-identical.** T2–T7 generalise the space, the policy and the grid. In an arena, every pinned state
  hash, journal, golden and `:core:openingBalance` result stays as it is. A changed arena hash is a bug, never a
  re-pin. An arena is the special case: a full chunk mask, one Y band for every page, and every page resident.
- **Navigation never loads a chunk** (PATH-13 1), from T7 on. Every engine call that can load a chunk is listed in
  the `ChunkLoadArchTest` deny list (T7): `Level#getChunk`, `getChunkAt`, `setBlock` without the loaded check, and
  `getBlockState` on unloaded positions. Only the claim's pregeneration (T9) and the follow tickets (T11) load chunks,
  each through its own ticket type.
- **Windows.** M13's only L4 checks are the demo chapters and the open-world camera clamp (T17). No restriction
  stands today.
- **Long runs** (the perf scene, `verifySlow`, `:core:openingBalance`) go to the background. A run that judges a
  commit runs in `../strategos-wt/soak-<name>`.

### 0.3 Code conventions

M11 §0.3 holds. Additions:

| Topic | Rule |
|---|---|
| Packages | Core: `sim.space` (`ChunkMask`, `PageResidency`); `sim.nav` gains `PageSummary`, `Clusters` (the second HPA\* level), `AbstractTravel`. Mod: `server.area` (`AreaRegistry`, `AreaRecord`, `Pregeneration`, `AreaCommands`, `AreaTerrainStore`); `server.world` gains `SpacePolicy`, `OpenWorldPolicy`, `FollowTickets`; `ArenaPolicy` becomes an instance implementing `SpacePolicy`. |
| Boundaries | `core` never sees chunks, tickets or loading. It sees pages (`PageCoord`), which in an open-world area are chunk-aligned. It sees pages arrive as journaled `TerrainPage` inputs, and it decides eviction itself, announcing it with the output `PageEvicted`, so eviction replays. It asks for pages through one output, `PageWanted`. ArchUnit `CHUNK_LOADS_ONLY_THROUGH_TICKETS` (mod): only `Pregeneration` and `FollowTickets` may call ticket APIs and `getChunkFuture`. |
| Coordinates | Match-local as today. An area's bounding box is at most 2,048 × 2,048 blocks (the packed-int limit, §3.1), chunk-aligned. Y is absolute. A page carries its own band base; `Surface`'s floor stays relative to that base (12 bits of 1/16). |
| Persistence | The match blob gains optional fields (`shape`, `residency`, `abstract`), written only for open-world matches. `SchemaVersion` stays 9, because optional fields need no migration. An area's pages and summaries live in `AreaTerrainStore`, never in the match blob (§2.5). |
| Hash | `SpaceShape`, residency and abstract travel are mixed into the state hash only when the shape is not a full box (the `PlayRules` pattern), so arena hashes hold. |
| Random | No new stream. Every choice of M13 (eviction, follow-ticket ranking, site scoring ties) is ordered by id. |
| Gamerules | `OpenWorldPolicy` never reads or writes a gamerule. ArchUnit `OPEN_WORLD_NEVER_TOUCHES_GAMERULES` (mod): nothing in `server.area`, and no `OpenWorldPolicy` class, references `GameRules`. |

### 0.4 Engine names (checked 2026-12-06 against NeoForge 21.1.264's sources; `api-lookup`)

| Name | Where | Use |
|---|---|---|
| `TicketType.create(String, Comparator<T>, int lifespan)` | TicketType.java:25; `PORTAL` has lifespan 300 (:17) | Ticket types `strategos:pregen` (no lifespan) and `strategos:follow` (lifespan 100) |
| `ServerChunkCache#addRegionTicket` / `removeRegionTicket(TicketType, ChunkPos, int, T)` | ServerChunkCache.java:445, :452; forced overloads :448, :455 | Pregeneration and follow tickets, never forced |
| `ServerChunkCache#getChunkNow(int, int)` | ServerChunkCache.java:173: null when absent, never loads | Capture, writes, reconciliation |
| `ServerChunkCache#hasChunk(int, int)` | :259 (FULL status) | Pregeneration polling, as S8 did |
| `ServerChunkCache#getChunkFuture(int, int, ChunkStatus, boolean)` | :211 | Not used: S8's polling is simpler and proven |
| `ServerLevel#isPositionEntityTicking(BlockPos)`, `#areEntitiesLoaded(long)` | ServerLevel.java:1710, :1702 | Bodies (unchanged) |
| `ChunkEvent.Load` (`isNewChunk()`), `ChunkEvent.Unload` | ChunkEvent.java:55, :87 | Page refresh, deferred writes, reconciliation |
| `ChunkTicketLevelUpdatedEvent` (`getChunkPos()` long, levels) | net.neoforged.neoforge.event.level, :31 | The ticket telemetry of PERF-13 2 |
| `ChunkAccess#getHeight(Heightmap.Types, int, int)`; `MOTION_BLOCKING_NO_LEAVES` | ChunkAccess.java:184; Heightmap.java:139–150 | A page's band base |
| `TicketController#forceChunk(ServerLevel, UUID, int, int, boolean, boolean)` | TicketController.java:47 (21.1.264 merged jar) | The level-alive ticket |
| `ServerLevel` empty rule: entity ticking stops after 300 ticks without players or forced chunks | ServerLevel.java:395 | Why the level-alive ticket exists |

No entity-ticking transition event exists. The adapter needs none: bodies already wait in `BodyRegistry.wanted` until
`isPositionEntityTicking` holds (§6.4).

## 1. Goal, demo and scope

### 1.1 Goal

Strategos in an ordinary survival world. An admin claims an area of any shape. The claim pregenerates the area and
builds its navigation, and a match runs inside it while survival players live around it and pass through it.
- **Space** (MAP-06): a `SpaceShape` chunk set behind a `SpacePolicy`. `ArenaPolicy` and `OpenWorldPolicy` are its
  two implementations. No gamerule changes. Several areas share a world, and releasing one restores normal play.
- **Terrain** (PATH-13): pages follow the terrain's own Y band. Resident pages are capped, and evicted pages leave
  persisted portal summaries. HPA\* gains its second level. Navigation never loads a chunk.
- **Units** (CORE-09): a unit simulates in full wherever the core holds its page, whether or not anyone watches. It
  travels abstractly along the coarse path only across pages the core does not hold. Follow tickets fetch the pages
  ahead of such groups, under a cap.
- **People** (MATCH-09): survival players and vanilla mobs inside an area follow written rules. Match buildings are
  protected, and every player sees the same blocks.
- **AI** (AI-16): it picks sites and places buildings on natural terrain, keeping paths open, without terraforming.
- **Cost** (PERF-13): one area and two survival players for 15 minutes, within A–C and the chunk policy.

### 1.2 Slices

1. **Health** (T1): PERF-11's follow-up, M11 §10.4 items 1, 2 and 5.
2. **Space** (T2–T3, MAP-06's seams): the shape, the policy, the ADR.
3. **Terrain** (T4–T7, PATH-13): bands per page, residency and summaries, the second level, no loads.
4. **Fixtures** (T8): ten captured vanilla terrains, for L1 and L3.
5. **Areas** (T9, MAP-06): claim, pregenerate, run, release.
6. **Units** (T10–T12, CORE-09): abstract travel, materialisation, follow tickets.
7. **People** (T13, MATCH-09).
8. **AI** (T14–T15, AI-16).
9. **Gates** (T16–T18): PERF-13, the windows, the close.

### 1.3 Demo script (L7, the owner)

1. `scripts/playtest.sh --world survival` (the option is added in T17) starts the server in its own folder,
   `mod/run/server-survival`, on a normal world with seed 20261022, S8's seed. Two clients join as Dev1 and Dev2, as
   today. The owner (Dev1) flies to a valley.
2. `/strategos area claim valley ~-192 ~-192 ~192 ~192`. A progress bar shows pregeneration and page builds. Done in
   under a minute for 24 × 24 chunks.
3. `/strategos skirmish strategos:open_skirmish area=valley ai=skirmish`. The owner's start site is where they stand,
   and the AI picks its own across the valley (AI-16). The owner commands from the RTS camera, clamped to the area.
4. The owner sends an army to the far end of the valley and flies away beyond view distance. The army's chunks
   unload, and the army keeps marching. Flying back, the owner finds it where it should be, with no duplicate.
5. Dev2, a survival player and not a member of the match, walks in. They cannot break a match building, the units
   ignore them, and they see the same town.
6. `/strategos area release valley` after the match. Protection ends and spawning resumes. `/gamerule` lists the
   world's rules, which were never touched.
7. The demo chapters: `-Pdemo=m13` (§7.2 T17).

### 1.4 Cards, tasks and checks (traceability)

| Card | Tasks | Acceptance → check |
|---|---|---|
| MAP-06 | T2, T3, T9 | 1 `AreaClaimTests.claimPregeneratesAndPrewarms` (L3: every chunk of the mask generated, every page built, the area READY); 2 `AreaClaimTests.twoAreasRunIndependently` (L3: two areas with a match each, 600 ticks; each match's hash equals its solo run's); 3 `AreaClaimTests.releaseRestoresNormalPlay` (L3: tickets 0, protection off, spawning back, `GameRules` serialised byte-equal before claim and after release) |
| CORE-09 | T10, T11, T12 | 1 `AbstractTravelTest` (L1: a 20-unit group across 40 non-resident pages arrives within 10 % of its coarse-path time, and within 10 % of the same march with every page resident) and `OpenWorldMarchTests.armyCrossesUnloadedChunks` (L3); 2 `MaterialiseOnceTests` (L3: unload and reload during the march, a save and restart mid-march: never two bodies for one handle, unit count constant); 3 `FollowTicketCapTest` (L1: 30 moving groups, at most `followTickets` ticketed at any tick) |
| PATH-13 | T4–T7 | 1 `NoChunkLoadTests` (L3: 200 path requests over an unloaded area; `ChunkEvent.Load` count attributable to the match = 0) and `ChunkLoadArchTest`; 2 `ArenaEquivalenceTest` (L1: inside resident pages, every path of the PATH-03 corpus equals today's, both one level and two); 3 `perftests.m_13_open_world` nav memory within G (L6) |
| MATCH-09 | T13 | 1 `CoexistenceTests.survivalPlayerCannotAlterBuildings` (L3: break, place, bucket, piston, TNT, flint by a survival `FakePlayer`); 2 `CoexistenceTests.mobsFollowMatchRules` (L3: no natural hostile spawn in the area, a zombie damages no unit and no building, units walk around it); 3 `CoexistenceTests.sameBuildingStates` (L3: a survival `MockViewer` and a commander `MockViewer` hold equal block states over every footprint after construction and after damage) |
| AI-16 | T14, T15 | 1 `NaturalTerrainBaseTest` (L1: one AI on each of the 10 captured terrains reaches a working base by 15:00: civic centre, 2 houses, 1 dropsite and 1 farm finished, 8 workers gathering); 2 `AiFoundationTests.noBlockedFoundation` (L3: 3 captured terrains imported, the AI places 40 foundations; none refused or stalled by terrain) |
| PERF-13 | T16 | 1 `perftests.m_13_open_world` (L6: a 512² area on a captured terrain, two AIs, two survival `MockViewer`s on scripted walks, 15 minutes): A, B and C within ADR-0019; 2 the same scene's chunk counters: Strategos tickets ≤ 1 level-alive + `followTickets` × 9 chunks, and no chunk outside the area loaded by Strategos |

Done-gate item 2 ("armies crossing unloaded chunks arrive on time with no duplicates") is
`OpenWorldMarchTests.armyCrossesUnloadedChunks` together with `MaterialiseOnceTests`, both run with the default cap
(full simulation) and with a cap of 64 pages (abstract travel).

### 1.5 Moved out of M13, with the reason

- **Splitting `NetGateway` (885 lines).** It is still M12's ground, as in M11 §1.5. It stays a Known follow-up.
  `MatchRegistry` (829) slims in T3, because M13 must change it anyway.
- **Several areas in one match, areas across levels, and an area that grows after the claim.** Out of scope by the
  cards (PERF-13 excludes several areas at once). An area's shape is fixed at the claim.
- **Terrain secrecy in the fog** (§18.2's last row). Not in any M13 card.
- **A world reset after release.** Releasing keeps what was built as ordinary blocks (§1.6 row 6).

### 1.6 Differences resolved

| # | Card or document | Says | M13 does | Why |
|---|---|---|---|---|
| 1 | CORE-09, architecture §6.5 | Units outside entity-ticking chunks continue as records along coarse paths | A unit simulates in full wherever the core holds its page, loaded chunk or not. It travels on the coarse path only across pages the core does not hold. Bodies still exist only in entity-ticking chunks (`BodyMode.NONE` elsewhere) | §6.5's rule: "the simulation tier depends on what a unit is doing, never on who watches it". Chunk loading follows players. If loading chose the tier, a battle would depend on where a survival player stands. Full simulation without a body costs what arenas already pay (budget A at 600 units). The coarse path covers what memory cannot hold. The card's acceptance is unchanged, and is tested both ways (§1.4) |
| 2 | CORE-09 | Capped follow tickets per active army | Follow tickets go to groups whose path enters non-resident pages. A ticket covers the 3 × 3 chunks of the next non-resident page on the path, at FULL level, not ticking. It has a lifespan of 100 ticks and is re-placed every 40 while the group moves. The cap `followTickets` = 8 per match is a match rule | With row 1, a ticket's job is to bring terrain back, and nothing else needs one. FULL level costs no entity or block ticking |
| 3 | PATH-13 | Pages built on chunk load under a count budget | Every page of the area is built at the claim (MAP-06 1). Later chunk loads re-capture under the existing budget (4 pages a tick), and publish only when the page's hash changed. Resident pages are capped by `residentPages` = 4,096 (a 1,024² area). Eviction takes the least recently occupied page with no unit, footprint or node | Claim-time prewarm is MAP-06's own criterion. The cap keeps budget G at any area size |
| 4 | MAP-06 | A `SpaceShape` chunk set | A chunk set inside a chunk-aligned bounding box of at most 2,048² (16,384 chunks), and at least 8 × 8 chunks. The arena box is the full-mask case | 2,048 is the packed-coordinate limit of §3.1 |
| 5 | PATH-13 | A Y band per page | Band base = the page's lowest `MOTION_BLOCKING_NO_LEAVES` height − 16, clamped to the level's floor; height 128. An arena page's base is the space's `minY`, as today | S8's per-page rule: ≥ 99.977 % of columns in every biome |
| 6 | MAP-06 | Releasing an area restores normal play | Release ends and disposes the area's match, removes tickets, protection and spawn rules, and deletes the area's store. Built blocks stay as ordinary blocks | A rollback needs the reset journal, deferred since M0 (§3.1). The owner may ask for it as a proposal |
| 7 | MATCH-09, D-08 | Survival rules for survival players | Gamemodes are never changed in an open-world area: commanders keep theirs, and the observer rules of D-08 (no vision, units pass through) still hold for members in first person. Non-members are survival players: units never target them and ignore their damage; their damage to buildings is blocked by BLD-07's protection | D-08 chose the observer. "Survival rules (open world only)" was the alternative the owner did not take. Not switching gamemodes keeps the world's rules untouched |
| 8 | AI-16 | 10 captured vanilla terrains | Ten 256² squares from S8's seed and biomes (plains, forest, taiga, desert, savanna, swamp, jungle, windswept hills, badlands, river), captured by a spike task (T8). They are stored as class runs for L1 and as map packages for L3 | S8's squares are documented and reproducible. Beaches are left out: a 256² beach is mostly sea |
| 9 | This spec, §2.1 (T2) | A `SpaceShape` record and a new `OUTSIDE_AREA` refusal | `MatchBounds` gains an optional `ChunkMask`, and the existing `OUT_OF_BOUNDS` covers targets outside the mask | Every caller already holds a `MatchBounds`, and its `contains` is the one check. The refusal already means "outside the match's space" on the wire and in the UI |
| 10 | PATH-13, §2.3 (T5) | A summary of about 200 bytes holds an evicted page | An evicted page keeps its 60 edge columns (count, surfaces, link layers, local components), its base and hash. `Portals`' node and costs and `Components`' local labels stay frozen in place, because eviction is no change of content: an update of a resident neighbour recomputes the shared edge exactly, and an arena never evicts, so it is bit-identical. In memory that is 0.5–2 KB a page; the ~200 bytes hold for the store's format. T5.1 measures both | Edges are what a neighbour's update reads (`Portals.update`, `Components.update`); without them a frozen edge could name surfaces that no longer exist |
| 11 | This spec, T5.1 (found building it) | A search into an evicted page returns `UNREACHABLE`; eviction runs while `RESIDENT` exceeds the cap; the blob keeps only the residency and hashes | (a) The status is the existing `NO_PATH`: a goal on a non-resident page, a hierarchical chain that would cross one, and a delivered route with a waypoint or segment on one all answer `NO_PATH` and want the first such page. T6's coarse stretches replace it. Since the M12 merge, a delivered route over a page evicted while its job was in flight answers `BUSY`, not `NO_PATH`: the order stays, the page is wanted, and the unit asks again (a flaky march: the order was dropped mid-way) (b) Only pages published at least once count as `RESIDENT` or can be evicted, at most 16 a tick (`EVICT_PER_TICK`). Eviction also skips a page with a pending rebuild or a live move target. A unit standing on a summary page wants it. (c) Until T5.2, the blob carries both grids' summaries: about 1.4 KB a page, encoded, for each grid. T5.2 moves them to the store, and the blob keeps the residency, the last-occupied ticks and the hashes, as §2.3 says. (d) A large page rebuilt beside a summary page reads the missing slice as a wall and wants that page. It is rebuilt when the page returns. (e) `residentPages` is refused for an unmasked space | (a) A new status would touch every reader of `PathStatus` for a state that T6 removes. (b) The first claim-time capture would otherwise evict thousands of empty placeholders in one tick. (c) The store is T5.2's scope. (d) The halo needs voxels, and a summary holds none. (e) The rule has no effect there |
| 12 | This spec, §2.4 (T6, found building it) | Clusters' entrances are the level-1 portals on cluster borders; level 2 gives a corridor and level 1 runs inside it; level 2 above 16 pages | (a) Each border segment between two pages of adjacent clusters keeps one crossing per pair of page-local components, the one nearest the segment's middle: about 16 entrances a cluster instead of about 60. Page-local labels change only with the page itself, so an `update` equals a fresh build whatever the publish history. (b) The corridor is the chain's clusters widened by one ring. Level 1 runs inside it with its 4,000 cap. If it hits the cap, the chain is refined leg by leg inside each cluster, and if that fails, level 1 runs unrestricted. Every stage's expansions count. (c) Clusters exist only for a masked space. An arena never builds them and never runs level 2 | (a) All level-1 portals as entrances made level 2 hit its own cap on half the long requests (p50 3.5 ms, 28 MB on 2,048²). Global component labels would make clusters depend on publish order. (b) Legs alone forced paths through the kept entrances: up to +17 % cost, against §2.4's 1 % bound. The widened corridor keeps the bound, and the legs keep long requests complete. (c) §0.2: a level-2 path of equal cost may take other points, and arena hashes must not move |
| 13 | This spec, §2.6 (T10, found building it) | An abstract unit moves along its stretch; on a resident page it materialises; a destination page not held makes it wait at the last portal and want the page | (a) A stretch is delivered as a `PARTIAL` path, so motion does not "arrive" at the entry; a unit enters the stretch when its prefix is spent within 10 blocks of the entry and keeps a lateral offset of at most 6. (b) An abstract unit no longer wants the page under it each tick (row 11 b); a waiting unit's page is wanted through the follow ranking (row 14). (c) A new order, a stop or a moved place redirects an abstract unit: it stops, wants the page it stands on, materialises there and takes its current order. (d) Abstract units leave the spatial index: they are neither targets nor obstacles. (e) `ActivityTier.ABSTRACT` has code 4 and period 20. (f) Formations cross as a group (row 14) | (a) A spent `OK` path would end the order at the entry. (b) A want once is lost across a restart or an unserved ticket. (c) Otherwise a stop is ignored for the whole stretch, thousands of ticks. (d) §2.6: no fight between abstract units, and nothing walks round a unit that is not there. (e) Existing codes stay. (f) Size |
| 14 | This spec, §2.6 (T11, found building it) | Groups whose stretch holds a summary page are ranked (attack, size, id); the first `followTickets` get a want for their next non-resident page; the adapter re-places the ticket every 40 ticks | (a) Blocked groups (a unit waiting at its destination page, or redirected) rank first, then attack, size and id; a page already granted this tick is shared without a slot. (b) Follow wants are emitted every tick as `PageWanted(follow)`; wants from sightings and landing failures stay plain and get no ticket. (c) A page's ticket is nine `strategos:follow` region tickets at distance 0 (level 33, FULL, not ticking), one per chunk of the 3 × 3, reference-counted per chunk across overlapping pages; released at pause, end, fault and dispose. (d) `followTickets` ≥ 1, refused on an arena. (e) A formation's route stops short of the stretch entry and its members cross together at its speed from where they stand; the first to land re-anchors it | (a) A blocked unit needs its page now; a prefetching group can wait. (b) The ranking decides each tick. (c) One radius-1 ticket would make the centre chunk block-ticking (level 32; DistanceManager.java:197–202); the engine stores one ticket per key, so overlapping pages would strip each other's chunks. (d) Zero would strand every crossing. (e) Members spilling onto summary pages would start separate stretches |
| 15 | This spec, §2.10 (T16, found measuring it) | Publishing a page rebuilds its portals and clusters at once; the perf scene's INGEST p99 of 10.27 ms and A p99 of 12.40 ms came from that and from chunk loads inside Strategos calls | (a) A masked space does not re-ingest a page whose hash is unchanged; about 86 % of re-captures in the scene are unchanged. (b) A masked space's grid is paced (`SurfaceGrid.Pacing`): changed pages' portals and the clusters they touch wait in first-in-first-out queues. One stage (portal nodes or clusters) of one grid settles each tick, alternating by tick, at `8 + pending/8` pages or `1 + rebuildable/8` clusters. Nothing settles on a publishing tick until 3 busy ticks in a row. A publication over 64 pages (the prewarm, a restore) is built at once. The large-unit grid is paced the same way (round 2): its returning page rebuilds a neighbour only when that neighbour's edge cells change, and an evicted page's resident neighbours are rebuilt with walls at once when their edge cells change, so a live grid equals one a restore builds. (c) Searches treat a pending page or a dirty cluster as absent. A failed far search while a backlog exists answers `BUSY`, not `NO_PATH`. (d) Both grids' queues, their order and the busy count are saved (`PageResidency.Saved.nav`) and hashed only while non-empty; a stale large grid never holds a backlog. A restore rebuilds the grid, then re-applies them, so a match saved mid-backlog runs on identically. (e) The adapter reads block state only through `getChunkNow` (`BlockWriter.loadedState`). A properties-only effect on an unloaded chunk is kept, at most 4,096 a level, and applied when the chunk loads | (a) §1.6 row 3: publish only on change. (b) The JFR put 61 % of INGEST samples in cluster and portal rebuilds. A queue drained in a growing amount stays bounded: under 3 changed pages a tick for 200 ticks, at most 41 (infantry) and 40 (large) pages and clusters wait, drained 11 ticks after the inflow stops. A large page reads its neighbours' edge columns (the 3 × 3 footprint), so before round 2 a live grid next to an evicted page kept the real columns while a restore read walls there: a restored match could path large units differently. (c) The answer of a search must not depend on work not yet done; `BUSY` retries, as for a full queue. (d) Otherwise a restored match takes other paths than the one that ran on. (e) `Level.getBlockState` loads the chunk and runs other chunks' loads inside the call: the scene's 140 loads outside the mask were walkers' chunks loaded inside `OutputAppliers` (docs/kb/minecraft-mod.md) |

### 1.7 Consent plan

No restriction stands. The windows of T17, run back to back:
1. the demo chapters `m13`, about 6 minutes;
2. the open-world camera clamp golden (`open_world_camera_clamp`), 3 runs of about 1 minute.

## 2. Design

### 2.1 Space and policy (MAP-06; T2, T3)

- **The shape** is `MatchBounds` with an optional `ChunkMask` (core, `sim.space`): a `long[]` bitset over the
  bounding box's chunks. The box must be chunk-aligned when a mask is set. An arena has no mask, so its config encodes,
  and its state hashes, as before. "`SpaceShape`" in this spec and in ADR-0034 means exactly this pair (§1.6 row 9).
  - `contains(x, z)` tests the box, then the mask, and `clamp` moves a point into the nearest chunk inside.
  - Every core caller of `MatchBounds#contains` therefore refuses targets outside the mask with the existing
    `OUT_OF_BOUNDS`. No new wire code is needed.
- **`SpacePolicy`** (mod, `server.world`) is an interface with one instance per match. It takes the arena-only
  statics of `ArenaPolicy`, `ArenaTickets`, `MatchRegistry.holdsTickets` and `createInArena`.
  - `prepare(level, space)`: tickets and prewarm.
  - `release(level, space)`.
  - `bodiesEverywhere()`.
  - `firstPersonMode(player)`.
  - `clampCamera(pos)`.
  - `governsGamerules()`.
  - `pageWanted(PageCoord)`: no-op in arenas.

  `ArenaPolicy` keeps today's behaviour, one-to-one. `OpenWorldPolicy` implements §18.2's column. `MatchRegistry` asks
  its match's policy instead of `ArenaWorld.isArena`. Its arena creation moves to `ArenaPolicy`, which takes it below
  800 lines.
- **`MatchRegionIndex`** indexes by mask instead of by box. Two areas may share a bounding box as long as their masks
  stay 2 chunks apart. The 512 limit and the 128 band hold for arenas only.

### 2.2 Bands per page (PATH-13; T4)

- `TerrainPage` and `SurfacePage` gain `baseY`. `VoxelSlice` stays 16 × 16 × 128 above that base.
- Capture reads `MOTION_BLOCKING_NO_LEAVES` over the page's 256 columns and takes the base per §1.6 row 5. Arena
  capture passes the space's `minY`.
- Every comparison across a page edge compares absolute floors, `baseY × 16 + floor`. This covers `Portals`'
  entrances, `Components`' union across edges, `GridAStar`'s neighbour step, string pulling and `LargeNavigation`.
  `SurfacePage.absFloor(s)` is the only way to read one across pages. An arena has equal bases, so every result is
  unchanged.
- `PageBuilder` keeps building one page from its slice. Its edge links still need the neighbour's surfaces and are
  computed at publication, as today.

### 2.3 Residency and summaries (PATH-13; T5)

- **`PageResidency`** (core) holds a state per page of the bounding box: `OUTSIDE` (not in the mask), `RESIDENT` (a
  `SurfacePage` in the grid), or `SUMMARY` (evicted: only its `PageSummary`).
  - `SurfaceGrid` stays a copy-on-write array of page references. A null reference is `OUTSIDE` or `SUMMARY`, and the
    array holds 16,384 references at most.
- **`PageSummary`** is what HPA\* needs of a page it cannot see.
  - It holds the page's entrances per mobility class (as `Portals` computes them), the intra-page costs between them
    (Dijkstra at publication), the page's component ids per class, and the page hash.
  - About 200 bytes a page. Every page in the mask has one from the claim on.
- **Eviction** runs in the core's WORLD phase (the terrain's) while `RESIDENT` exceeds `residentPages`. It takes the page with the
  lowest last-occupied tick (a unit stood on it), then the lowest id. Pages with a unit, a footprint, a node or an
  outstanding path job are never evicted. The output `PageEvicted(page)` tells the adapter to drop the page's capture
  caches. Eviction is a core decision, so it replays.
- **Re-residence** has two triggers. A chunk load captures the page, and its `TerrainPage` input makes the page
  resident again. A unit's need asks for it through `PageWanted(page)`, which the policy turns into a follow ticket
  (§2.6).
- **The store.** `AreaTerrainStore` (mod) persists slices and summaries for every page in the mask, in region files of
  32 × 32 pages under `data/strategos/areas/<id>/`.
  - Dirty regions are written on the IO worker at autosave. Pages are immutable, so a region is dirty only when one of
    its pages was republished.
  - Restore reads the summaries, and the slices of the pages that were resident at save time. The restored residency
    therefore equals the saved one, and a restart changes no outcome.
  - The match blob keeps only the residency bitset and page hashes.
  - T5 measures the blob and the store against G's 100 ms serialisation bound at 4,096 resident pages.

### 2.4 The second HPA\* level (PATH-13; T6)

- **`Clusters`** groups 4 × 4 pages. Its entrances are the level-1 portals on cluster borders, and its intra-cluster
  costs come from Dijkstra over the level-1 graph inside the cluster, recomputed when a member page's summary changes.
- `PathJob` picks the level by distance:
  - grid A\* below 4 pages, as today;
  - level 1 below 16 pages;
  - level 2 above.

  Level 2 gives a cluster corridor. Level 1 runs inside the corridor, then the grid inside resident pages.
- **Across `SUMMARY` pages**, levels 1 and 2 still plan from the summaries, but the grid cannot refine there. The
  result is a `PathResult` with a `COARSE` stretch: the portal points through the non-resident pages, with their
  summed costs. The unit's travel through that stretch is abstract (§2.6).
- **Caps** stay as they are. The abstract graph has 4,000 expansions per level. Admission adds level 2 at the same
  weight.
- **Equivalence.** Inside resident pages, a one-level arena search gives today's paths. `ArenaEquivalenceTest` pins
  the PATH-03 corpus with the second level forced on: the same arrival, and a path cost within 1 %. HPA\* at level 2
  may choose another equal-cost corridor, which is why the bound is on cost, not points.

### 2.5 Capture without loading (PATH-13; T7)

- `SliceCapture` reads `getChunkNow`. A null chunk skips the page and leaves it dirty until its `ChunkEvent.Load`.
  The same goes for `MapImporter` (arena maps keep their tickets) and `WorldReconciler`.
- **`BlockWriter`** writes only to loaded chunks. A job for an unloaded chunk waits in a per-chunk queue, where a
  later write to the same position replaces an earlier one. The queue is applied on `ChunkEvent.Load` under the
  writer's budget. The core's state never waits for it: construction and damage are core facts, and the blocks catch
  up when someone can see them.
- **On `ChunkEvent.Load`** inside an area, the chunk is reconciled. The match's footprints are compared with the
  blocks, and differences are queued as writes; this is §5.6's `WorldReconciler`, per chunk. Then its page is
  re-captured.
- **`ChunkLoadArchTest`** denies `Level#getChunk(int, int)`, `getChunkAt`, `ServerChunkCache#getChunk(…, true)` and
  `Level#setBlock` outside `BlockWriter`'s loaded path, in `server.world`, `server.body` and `server.match`. The
  exceptions are `Pregeneration` and the arena's `MapImporter`, which always runs under its own tickets.

### 2.6 Abstract travel, materialisation and follow tickets (CORE-09; T10–T12)

- **Abstract state.** A unit whose current position lies in a `SUMMARY` page is `ABSTRACT`.
  - It holds its coarse stretch (portal points), an index into it, and the tick it entered.
  - It moves along the stretch at its template walk speed, scaled by the summed cost: the time per portal leg is the
    leg's cost ÷ speed, the same cost units that grid A\* uses.
  - Its position is interpolated along the leg, with Y from the portals' absolute floors. It runs on the ABSTRACT
    tier's period of 20 ticks (§6.5): no avoidance, no target scan, no gathering.
  - It still stamps vision at its position, so fog never depends on residency.
- **Leaving abstraction ("materialise").** On reaching a `RESIDENT` page, the unit snaps to the nearest standable
  surface in its component within that page, and its normal path resumes from there.
  - If the next page on its stretch is the destination and is not resident, the unit waits at the last portal and the
    core emits `PageWanted`.
  - An enemy unit within vision range of an abstract one also makes the core want that page, so a fight never happens
    between abstract units (out of scope by the card).
- **No duplicates.** A unit is one record whatever its state. The adapter's `BodyRegistry` already creates at most one
  body per handle. M13 adds the invariant check `BodyInvariant.onePerHandle` at every materialisation in GameTests and
  in `Quarantine`'s restore.
- **Follow tickets** (`FollowTickets`, mod).
  - **Which groups.** Each tick the core ranks the groups (formations, or units sharing an order envelope) whose
    stretch contains a `SUMMARY` page. Attack orders come first, then larger groups, then the lower group id.
  - **The cap.** The first `followTickets` (8) get a `PageWanted` for the next non-resident page on their stretch,
    one at a time. The rest travel abstractly.
  - **The ticket.** The adapter places a `strategos:follow` region ticket on that page's chunk: lifespan 100 ticks,
    radius such that only the 3 × 3 chunks reach FULL. It re-places the ticket every 40 ticks while the want stands.
  - The capture then makes the page resident.
  - `FollowTicketCapTest` (L1) asserts the cap on the core's wants. A GameTest asserts the adapter's live ticket count.
- **The level-alive ticket.** One `TicketController` forced chunk at the area's anchor, so a world with no player
  online keeps ticking entities (ServerLevel.java:395) while a match runs. Removed at pause and release.

### 2.7 Areas: claim, pregeneration, release (MAP-06; T9)

- **`AreaRecord`** in `RegistryData`: `id`, `name`, `level`, `shape` (origin, size, mask), `state` (`CLAIMING`,
  `READY`, `IN_MATCH`, `RELEASED`) and a pregeneration cursor. Names are unique per world.
- **`/strategos area claim <name> <from> <to> [mask <png>]`, `release <name>`, `list`, `info <name>`** (permission
  level 2). `<from> <to>` give a box. The optional mask is a black-and-white PNG under `config/strategos/masks/`, one
  pixel per chunk, for valleys of any shape. T9 includes the parser and its validation.
- **Pregeneration** (`Pregeneration`) runs S8's method. At most 128 chunks are in flight under `strategos:pregen`
  region tickets, polled with `hasChunk` each tick. Each generated chunk is captured into its page, and its ticket is
  released. The step yields when the tick's time is over 10 ms. The cursor survives a restart. A claim refuses
  overlap with another area or with an arena slot.
- **A match on an area.** `MatchRegistry.create` with an `AreaRecord` makes an `OpenWorldPolicy` match. Its space is
  the area's shape, and its pages come from the store. There is no import. Start sites come from the setup (the
  commander's position) or from the AI's site finder (§2.9). `/strategos skirmish <map> area=<name>` uses a map
  package's rules and roster without its terrain. `strategos:open_skirmish` is a manifest with no tiles.
- **Release** ends and disposes the match if one runs. It then removes the level-alive and follow tickets, the region
  index entry, protection, spawn rules and the store, and marks the record `RELEASED`.

### 2.8 Coexistence (MATCH-09; T13)

| Who | In or near an area | Rule |
|---|---|---|
| A non-member survival player | Anywhere | Vanilla survival. Cannot break, place into, bucket into, push or explode match blocks (BLD-07's handlers, already player-agnostic). Units never target them. Their attacks on units do nothing (`UnitEntity#hurt` drops damage from non-members; the attempt is logged at debug). They are agents for avoidance (PATH-06) |
| A member (commander) | First person | Their gamemode as it is. D-08's observer rules for the core: no vision, units pass through. Blocks are protected from them as from anyone |
| Vanilla hostile mobs | Inside the mask | No natural or spawner spawns inside the mask (`MatchSpawns`, now by mask). Mobs that walk in are agents. Their damage to units and match blocks is dropped, and griefing is blocked (`onMobGriefing`). Units ignore them |
| Passive mobs | Inside the mask | Vanilla. Agents for avoidance |
| Block states | – | Vanilla replication, so every viewer sees the same blocks. The fog hides entities, not blocks (§18.2, the last row) |

### 2.9 AI on natural terrain (AI-16; T14, T15)

- **T14 measures before building.** One AI runs on each of the ten fixtures for 20 minutes, headless. Every refused
  or stalled placement is logged by rule (`PlacementRules.Rule`) and by building, and §5 records the table.
- **What T15 is expected to change** (T14 confirms or corrects this):
  - **Start sites.** In an open-world match without a manifest, `StartSites` picks each AI's start from the site
    finder: the flattest reachable 48² within the area, with wood and stone in reach, at least 160 blocks from every
    other start, ties broken by id.
  - **Placement candidates.** `SiteJob` samples around the base in a widening spiral, as today. The flatness test
    becomes per footprint: the spread of floors under the footprint ≤ 2 blocks for houses and fields, ≤ 3 for the
    civic centre and walls, where the foundation fills to the highest floor. The fill reuses the construction's base
    layer (BLD's foundation stage). No terraforming: nothing is ever dug.
  - **Paths stay open.** The existing "walls nothing off" flood runs on the real surfaces. Every new footprint keeps
    a 1-block walkable ring that connects to the civic centre's component.
  - **Water and slopes.** Nodes across deep water or behind steep slopes are priced at their walking distance.
    `Placing` already reads surfaces, so this costs nothing new.
- **"A working base"** means, by 15:00: a civic centre, 2 houses, 1 dropsite and 1 farm finished, and 8 workers
  gathering. That is the shipped opening's first 15 minutes, which reaches it by about 9:00 on the first skirmish.

### 2.10 The perf gate (PERF-13; T16)

`perftests.m_13_open_world`:
- **The scene.** A 512² area on the forest fixture (T8), imported beside the GameTest structures and claimed as an
  area. Two AIs at Normal play; the scene has no human commander. Two survival `MockViewer`s walk scripted loops in
  and out of the area for 15 minutes, so chunks load and unload all the time.
- **The cap.** It runs with the default `residentPages`, plus a five-minute variant at a cap of 256 pages, so eviction,
  summaries and follow tickets work.
- **Verdicts.** A, B and C by ADR-0019, through `PerfVerdicts` as for every scene. Chunk counters from
  `ChunkTicketLevelUpdatedEvent` and `ChunkEvent.Load`:
  - Strategos ticket holders ≤ 1 + `followTickets`;
  - no Strategos-caused load outside the mask;
  - nav memory and the store's write time within G.

## 3. Build changes

None to dependencies. One new run property is added: `-Pspike=terrain` for T8's capture, on the existing `runSpike`.
The perf batch gains `m13`.

## 4. Tests per level

| Level | M13 adds |
|---|---|
| L0 | ArchUnit `CHUNK_LOADS_ONLY_THROUGH_TICKETS`, `OPEN_WORLD_NEVER_TOUCHES_GAMERULES`, `ChunkLoadArchTest` |
| L1 | `SpaceShapeTest`, `PageBandTest`, `PageResidencyTest`, `PageSummaryTest`, `ClustersTest`, `ArenaEquivalenceTest`, `AbstractTravelTest`, `MaterialiseRulesTest`, `FollowTicketCapTest`, `NaturalTerrainBaseTest`, `StartSitesTest`; the arena hash pins unchanged |
| L2 | `AreaMaskLoadTest` (the PNG mask parser), `AreaRecordCodecTest`, the store's region codec |
| L3 | `AreaClaimTests`, `NoChunkLoadTests`, `OpenWorldMarchTests`, `MaterialiseOnceTests`, `CoexistenceTests`, `AiFoundationTests` |
| L4 | `open_world_camera_clamp`; the demo chapters |
| L6 | `perftests.m_13_open_world` |

## 5. Measurements before building on them

- T5: the blob and the store at 4,096 resident pages (serialisation ms, bytes); `PageSummary` bytes.
- T6: search times with level 2 on a 2,048² fixture mosaic (the ten fixtures tiled), against budget D.
- T14: the AI's placement failures per terrain, by rule.

### 5.1 Measured (T1, 2026-12-06): the AI's reading cost

`:core:aiLoadProfile` is new. It is a headless copy of `m_11_ai` (three `very_hard` computers filled to 200 on the
team skirmish, 18,000 ticks after a 6,000-tick warm-up, the real clock). It reads the AI phase per tick as PERF-11's
gate does, and every phase besides. `M11Scene` moved to the core's testkit so both runs share it.

| Where (M4 Pro) | Before T1 | After T1 |
|---|---|---|
| Headless, AI phase p95 / p99 over all ticks | 358 / 759 µs | 241–249 / 570 µs |
| Headless, `BaseManager` total and p95 | 307 ms, 510 µs | 180 ms, 146 µs |
| Headless, all modules' total | about 760 ms | 583 ms |
| Server `m_11_ai`, AI phase p95 | 2.43 ms (M11 T20) | 2.00 ms (bound 1 ms: red) |
| Server `m_11_ai`, longest slice | 12.24 ms | 16.96 ms (bound 5 ms: red) |
| Server budgets A p50 / A p99 / C p95 | 1.59 / 9.29 / 9.07 ms | 1.70 / 8.84 / 9.16 ms (all pass) |

**The cuts** change no decision: `verify`'s pinned hashes and `:core:openingBalance` are unchanged.
- `BaseManager.nearest` keeps each think's node candidates per resource, base and centres.
- `adopt` keeps each base's gatherers until a worker changes owner. Before, it rebuilt them per stranded worker and
  base, and scanned every node for each pair.
- `NodeViews` rebuilds only the node views whose node changed (`NodeStore.stamp`) or whose standing marks were dropped.
  It also takes `QueriesImpl` further below 800 lines.
- `AiView.gathering` reads its node by id, `MopUp` keeps a set of handles, and `TemplateSet.byId` uses a map.

**What the server adds.** Every phase runs 4–15 times slower in the paced server than in the headless loop at a
similar population: UNIT_AI p50 243 against 20 µs, MOVEMENT 642 against 148, ECONOMY 33 against 2.2, a think 1.63 ms
against 0.2. The gap is the environment's and the AI's alike. The headless figures rank the costs; only the server
judges the bound.

**The spikes.** The five longest slices were 17.0, 12.6, 9.0, 8.8 and 8.3 ms. The run's G1 pauses reached 95 ms, and
deoptimisations numbered 2,402. No single statistic (p99.9 is about the third worst) brings the 5 ms bound green, so
T1 does not choose one. The bound stays the owner's (branch file "For the owner" item 2).

### 5.2 Measured (T6, 2026-12-07): search times with the second level

Requests 16–120 pages apart (200, seeded), one thread, `OpenWorldSearchMeasurementTest` (`slowTest`).

| 2,048² mosaic | Entrances per cluster (mean / max) | Clusters | Level 1: OK / PARTIAL, p50 / p99 ms | Level 2: OK / PARTIAL, p50 / p99 ms | Level 2 routes: corridor / legs / unrestricted |
|---|---|---|---|---|---|
| T8's ten fixtures, tiled | 17.0 / 70 | 3.56 MB, built in 318 ms | 8 / 192, 1.79 / 4.68 | 144 / 56, 3.34 / 8.48 | 9 / 135 / 56 |
| Synthetic, lakes and ridges | 14.4 / 24 | 2.05 MB, built in 136 ms | 45 / 155, 1.36 / 1.73 | 198 / 2, 1.92 / 3.49 | 50 / 148 / 2 |

Level 1 alone ends most long requests at its cap (PARTIAL); level 2 completes 72–99 % of them, at about twice the
time. Searches run off the main thread, so budget D (main-thread path work ≤ 2 ms p99) is not spent by them. Per
request, 200 queued long requests at 3.3 ms on four worker threads take about 165 ms, about 3 ticks, inside D's
5-tick p95 for a 100-unit order. On the natural mosaic the corridor rarely holds the level-1 search under its cap, so
most requests pay the corridor's 4,000 expansions before the legs. Skipping the corridor for long chains is left to
T16, which measures the open-world scene. JMH (`OpenWorldPathBench`, 1,024² synthetic, 50 requests): level 1 p50
0.60 / p99 1.31 ms, level 2 p50 0.69 / p99 1.67 ms.

### 5.3 Measured (T14, 2026-12-07): the AI on ten natural terrains

One AI (the shipped skirmish opening, normal) alone with an inert slot 1, 20 minutes (24,000 ticks) headless on each
of T8's fixtures, `NaturalTerrainMeasurementTest` (`slowTest`, 19 s for eleven runs; plains is run twice for
determinism). The AI starts at the centre of the flattest 48² window (an 8-block lattice scan, a 32-block margin; the
span is that window's floor spread). The civic centre is handed over at the start. "Stalled" means a foundation
without progress for 1,200 ticks. Times are m:ss; `-` is not reached in 20 minutes.

| Fixture | Span | 2 houses | Dropsite | Farm | 8 gathering | Stalled | Alive at end | Finished |
|---|---|---|---|---|---|---|---|---|
| plains | 14 | - | 2:37 | - | - | farmstead, field, house | 11 | 2 |
| forest | 44 | 12:17 | 3:27 | 5:10 | 1:06 | storehouse | 36 | 13 |
| taiga | 22 | 6:42 | 1:38 | 2:52 | 0:55 | none | 42 | 20 |
| desert | 16 | 7:36 | 2:23 | 4:12 | 0:57 | none | 47 | 15 |
| savanna | 30 | - | - | - | - | none | 11 | 1 |
| swamp | 10 | - | 2:50 | 4:30 | 1:06 | none | 25 | 6 |
| jungle | 7 | 5:45 | 2:25 | 4:38 | 0:51 | none | 41 | 14 |
| windswept hills | 4 | - | 2:02 | 3:44 | 1:55 | none | 25 | 10 |
| badlands | 16 | 7:38 | 2:23 | 4:12 | 0:57 | none | 35 | 14 |
| river | 12 | - | 4:34 | 15:21 | - | field ×2, house, storehouse | 25 | 6 |

Placement probes refused, by the first failing rule (repeats included, since a search resumes across ticks):

| Fixture | FREE | LAND | FLAT | TERRITORY | Probes taken / sent |
|---|---|---|---|---|---|
| plains | 44 | – | 6 | – | 5 / 4 |
| forest | 30 | – | 455 | – | 15 / 13 |
| taiga | 123 | 656 | 74 | – | 62 / 18 |
| desert | 61 | 24 | 50 | – | 22 / 15 |
| savanna | 1,213 | – | 997 | – | 827 / 0 |
| swamp | 5 | 174 | 71 | – | 6 / 5 |
| jungle | 143 | 241 | 25 | – | 25 / 14 |
| windswept hills | 49 | – | 9 | – | 9 / 9 |
| badlands | 123 | 153 | 20 | 2,310 | 18 / 13 |
| river | 5 | 13 | 13 | – | 6 / 6 |

Findings for T15:

- The server refused no `PlaceBuilding` on any terrain: the AI screens sites with the placement rules first, so terrain
  shows up as probes refused and as buildings never placed, not as refusals.
- No fixture reaches "a working base" (two houses, a dropsite, a farm and 8 gathering) by 15:00 on all counts; five
  reach every item but at 5:45–12:17 for the houses. The arena opening reaches it by about 9:00.
- The dominant cause looks like resources, not placement: within 60 blocks of the start, savanna has 2 wood nodes,
  river 1 and plains 0, and every house and farm then stalls on wood. T15 first checks whether the fixtures' trees
  become wood nodes (`LOG`) at all, then the site finder's "wood and stone in reach" (§2.9) is the fix.
- Savanna passed 827 probes and sent nothing: the reason is unknown and is T15's first item.
- FLAT (spread above 2) is the main ground rule on forest and savanna, FREE (trees, grass and node blocks occupy
  columns) on savanna, LAND (no standing floor: water) on taiga, swamp and jungle. Badlands' 2,310 TERRITORY probes
  are a remote dropsite searched outside the civic centre's land.

### 5.4 Measured (T15, 2026-12-07): the AI on the same terrains with start sites

After T15 (`StartSites`, spread 3 for the civic centre and walls, the open ring, the site search's first look),
`NaturalTerrainBaseTest`; start x,z, then 2 houses / dropsite / farm / 8 gathering (m:ss):

| Fixture | Start | 2 houses | Dropsite | Farm | 8 gathering | Trees in the fixture |
|---|---|---|---|---|---|---|
| plains | 72,216 | - | 1:32 | - | - | 3 |
| forest | 152,88 | 9:35 | 1:41 | 3:06 | 1:00 | 764 |
| taiga | 48,120 | 4:50 | 1:36 | 3:08 | 0:50 | – |
| desert | 160,32 | 7:04 | 1:33 | 3:11 | 0:49 | – |
| savanna | 208,32 | 4:48 | 1:32 | 3:12 | 0:50 | – |
| swamp | 208,128 | 7:27 | 1:33 | 3:29 | 0:49 | 117 |
| jungle | 192,48 | 7:48 | 1:35 | 2:44 | 0:51 | 760 |
| windswept hills | 80,88 | - | 1:30 | 3:28 | 0:54 | 24 |
| badlands | 128,40 | 6:38 | 1:29 | 3:06 | 0:49 | – |
| river | 224,32 | - | - | - | 0:49 | 3 |

Seven terrains reach the working base by 15:00 and the test asserts it. Plains, windswept hills and river miss: no 48²
window anywhere in them has 12 trees within 48 blocks and a stone node within 64, and the test asserts that too, so a
miss is the terrain's. Savanna's T14 stall was the site search's step allowance (a first look asked 2,800 of 2,780
units left); swamp and savanna were hidden by ranking flat ground above wood. The start scan costs 0.12–0.28 s for a
512² area, 0.5 s for 1,024² and 2.5 s for 2,048², once, on the server thread. `:core:openingBalance` (1,400
matches) moved within noise: rush 33.0 → 34.2 % wins, boom 42.3 → 42.9 %, balanced 41.3 → 41.1 %; every criterion
holds.

## 6. Risks and fallbacks

| Risk | Fallback |
|---|---|
| Level-2 HPA\* changes arena paths beyond 1 % | Level 2 only when the shape is not a full box, which keeps arenas on one level |
| The store's writes exceed G's 100 ms | Spread regions over several autosaves (dirty-first), or write on every 600 ticks a slice |
| Deferred writes grow without bound when nobody visits a busy base | Coalesce per position (bounded by footprint blocks); measure in T16; a hard cap then drops the oldest stage writes, which reconciliation redoes on load |
| Natural terrain defeats the AI's placement beyond the spread rule | A foundation fill of up to 4 blocks for the civic centre, recorded as a §1.6 row; never terraforming |
| Pregeneration stalls a live server | The 10 ms yield; 128 in flight measured by S8; a `pause` subcommand |
| M12 conflicts in `MatchRegistry` | T3 first, small; merge `origin/main` on every M12 landing |

## 7. Task breakdown

### 7.1 Order

T1 first (health). T2 → T3 → T4 → T5 → T6 → T7 is the terrain spine. T8 can go any time after T4. T9 needs T3, T5
and T7. T10–T12 need T6 and T9. T13 needs T9. T14 needs T8. T15 needs T14 and T9. T16 needs T12, T13 and T15. Then
T17 and T18.

### 7.2 Tasks

#### T1 · Health: PERF-11's follow-up (M11 §10.4 items 1, 2, 5)
`AiView.units()` stops allocating a view per unit, and `nodes()` stops building every node's list per view. Walk and
probe prices are set to their measured cost. `Sorties`' unread parameters are removed. `m_11_ai` is re-measured, and
the 5 ms bound's treatment of single spikes is settled (a p99.9 bound, or GC pauses left out of the AI timers): the
measured option goes to "Decisions taken". Verify: `verify`, `:core:openingBalance`, `perftests.m_11_ai`. Size: 600.

#### T2 · MAP-06 · The shape
`sim.space.ChunkMask` and `MatchBounds.mask()`, with `contains` and `clamp` by mask, the hash and the codec. Tests:
`ChunkMaskTest` and `AreaOrdersTest`. Arena hashes are unchanged. Verify: `verify`. Size: 400.

#### T3 · MAP-06 · `SpacePolicy`
The interface, with `ArenaPolicy` and `RegionPolicy` (M0's development match in any world) as its instances, one-to-one
with today's ticket rule. `MatchRegistry` asks the match's policy. The arena's slot creators move to `ArenaMatches`,
and map loading to `MatchMaps`, which takes `MatchRegistry` below 800 lines. `MatchCommands` and `MatchSky` keep asking
which world they are in until T9 gives the open world its own answers. Behaviour is unchanged. Verify: `verify
verifySlow`. Size: 300.

#### T4 · PATH-13 · A band per page
`baseY` on pages and slices. Capture's band rule. Absolute floors across edges. `PageBandTest` (a synthetic ridge of
200 blocks' relief), with arena pins unchanged. Verify: `verify verifySlow verifySoak` (pathing). Size: 800.
As built:
- The base is counted in whole blocks above `MatchBounds.minY()`, so it is 0 on every arena page.
- A slice with a base encodes `height | 0x100` and then the base. Base 0 encodes exactly as before, so arena hashes,
  journals and goldens are unchanged.
- A unit's carried floor (`MotionStore`) and its waypoints' floors are absolute, so they compare across pages.
- `PageBand.base` is the rule, and `SliceCapture.capture(…, base)` takes its result. T9 wires both for the open
  world.
- T9 also takes over two leftovers:
  - an edit to a page that has not been captured yet assumes base 0 (`MatchTerrain.editVoxel`);
  - the debug overlay (`DebugFrames`) sends floors relative to their page.

#### T5 · PATH-13 · Residency, summaries and the store
Split in two (2026-12-06), with the design of §1.6 row 10.

**T5.1 · Residency and summaries (core).**
- `PageSummary` holds an evicted page's edges and hash.
- `SurfaceGrid.evict` leaves `Portals` and `Components` as they are. Grid links into an evicted page refuse; the
  frozen data's edge links are kept.
- `PageResidency` and its eviction run in WORLD, only for a masked space. They never take a page that holds a
  unit, a footprint, a node, a path job or a live stored route. The infantry and large grids are evicted together.
- `PageEvicted` and `PageWanted` go out. A search that needs an evicted page's interior returns `NO_PATH` (§1.6 row 11) until
  T6's coarse stretches, and it wants the page.
- Re-residence republishes the page and marks large navigation's halo dirty.
- The blob keeps the residency bitset and the summaries.
- Test: eviction then a neighbour's publication equals never evicting. Measure the memory a page.

Design detail (from the T5 design study, 2026-12-06):
- **Edge data** covers the 60 edge columns: count, packed surfaces, link layers and local components, about 240
  surfaces at most. The frozen `Portals` basis (node list and cost matrix) is kept too, so a later remap copies exact
  costs.
- **Links:** `SurfaceGrid` splits `neighbour` into a package-private `link` (today's body, reading edges from the
  summary) and the public `neighbour`, which returns -1 into a non-resident page. `Portals.border`/`joined` and
  `Components.border`/`localOf` use `link`. The public `count` is 0 on a non-resident page.
- **A changed node set:** when `Portals.node()` meets a summary page whose node set has changed, it copies the
  basis's costs for the pairs it holds, gives new nodes no in-page edges, and wants the page. It never runs Dijkstra
  there.
- **The cap** is an optional `MatchRules.residentPages` (default 4,096, minimum 64), written and hashed only off its
  default. `LargeNavigation` reads `pageHash(i)`.
- **Persistence:** the blob carries residency, last-occupied ticks and summaries only for a masked space, so arena
  blobs and hashes are byte-identical.
- **Tests:** `PageEvictionTest` checks that eviction followed by a neighbour's publication equals never evicting, and
  that republishing restores equality. `PageResidencyTest` uses a masked `SimHarness` with a cap of 64: the order of
  choice, the exclusions, `PageEvicted`, and that save, restore and replay keep the hash.

Verify: `verify verifySlow`. Size: 900.

**T5.2 · The store (mod).** `AreaTerrainStore`: region files of 32 × 32 pages, written by the IO worker at
autosave, and a restore that equals the saved residency. The summaries move from the match blob into the store
(§1.6 row 11 c); the blob keeps the residency, the last-occupied ticks and the hashes. Includes §5's measurement against G's 100 ms. Verify:
`verify verifySlow`. Size: 500.

#### T6 · PATH-13 · The second level and coarse stretches
`Clusters`, level choice in `PathJob`, `COARSE` stretches, `ArenaEquivalenceTest`, and §5's search times. Verify:
`verify verifySlow verifySoak`, `:core:jmh :core:jmhCompare`. Size: 900.

#### T7 · PATH-13 · Capture without loading
`getChunkNow` everywhere. The per-chunk write queue. Reconciliation on load. `ChunkLoadArchTest`, and
`NoChunkLoadTests` on a ticketless region. Verify: `verify verifySlow`. Size: 700.

#### T8 · AI-16 · Ten captured terrains
`-Pspike=terrain` captures S8's squares at 256² (§1.6 row 8) and writes:
- class-run fixtures to `core/src/testFixtures/resources/terrain/`, at most 4 MB in all;
- map packages to the gametest resources.

`TerrainFixture` becomes a testkit ground for `HeadlessMatch`. Verify: `verify`, and the spike's `DONE`. Size: 600.

#### T9 · MAP-06 · Areas
`AreaRecord`, the commands, the mask parser, `Pregeneration`, `OpenWorldPolicy` (camera clamp, level-alive ticket, no
gamerules), matches on areas, `open_skirmish`, and release. `AreaClaimTests` 1–3. Verify: `verify verifySlow`. Size:
1,000.

#### T10 · CORE-09 · Abstract travel
The `ABSTRACT` state, movement along coarse stretches, vision stamping, persistence of the abstract fields, and
`AbstractTravelTest`. Verify: `verify verifySlow verifySoak`, `:core:openingBalance`. Size: 900.

#### T11 · CORE-09 · Materialisation and follow tickets
The leaving rules, `PageWanted` ranking and the cap, `FollowTickets` in the mod, the level-alive ticket's pause and
release, and `FollowTicketCapTest`. Verify: `verify verifySlow verifySoak`. Size: 800.

#### T12 · CORE-09 · The march in a real world
`OpenWorldMarchTests` and `MaterialiseOnceTests` with both caps, and `BodyInvariant`. ADR-0034 becomes Accepted.
Verify: `verify verifySlow verifySoak`. Size: 600.

#### T13 · MATCH-09 · Coexistence
The rules of §2.8: damage filters, spawn and griefing by mask, and `CoexistenceTests` 1–3 with a survival
`MockViewer`. Verify: `verify verifySlow`. Size: 700.

#### T14 · AI-16 · Measure the AI on natural terrain
Ten headless runs and the failure table in §5. Verify: the test report. Size: 300.

#### T15 · AI-16 · Sites and placement on natural terrain
`StartSites`, per-footprint spread with foundation fill, the open ring, `NaturalTerrainBaseTest` and
`AiFoundationTests`. Verify: `verify verifySlow`, `:core:openingBalance` (the arena results must not move beyond
noise; a move is analysed). Size: 800.

#### T16 · PERF-13 · The open-world perf gate
The `m_13_open_world` scene and its two variants, plus the chunk counters. Verify: the perf batch `m13`, alone on a
quiet Mac. Size: 600.

#### T17 · The windows
`scripts/playtest.sh --world survival`, the demo chapters `m13` (open world, the march, the visitor) and the camera
clamp golden. Verify: the scenario runs.
Size: 400.

#### T18 · Close
The health check, §10 Results, the cards to `done`, the branch file, and the hand-in. Verify: `verify verifySlow
verifySoak`, `:core:jmhCompare`. Size: 200.

### 7.3 Progress

- [x] T1 (2026-12-06)
- [x] T2 (2026-12-06)
- [x] T3 (2026-12-06)
- [x] T4 (2026-12-06)
- [x] T5.1 (2026-12-07)
- [x] T5.2 (2026-12-07)
- [x] T6 (2026-12-07)
- [x] T7 (2026-12-07)
- [x] T8 (2026-12-07)
- [x] T9 (2026-12-07)
- [x] T10 (2026-12-07)
- [x] T11 (2026-12-07)
- [x] T12 (2026-12-07)
- [x] T13 (2026-12-07)
- [x] T14 (2026-12-07)
- [x] T15 (2026-12-07)
- [x] T16 (2026-12-08; the cap variant misses A p99 by 0.41 ms, "For the owner" 7)
- [x] T17 (2026-12-07)
- [x] T18 (2026-12-08)

## 8. Acceptance checklist (M13 exit)

- [ ] Every acceptance criterion of the six cards passes at its level (§1.4). Four cards pass; AI-16 criterion 1 holds on 7 of 10 terrains and PERF-13's cap variant misses A p99, both with the owner ("For the owner" 4 and 7).
- [x] Done gate 2: the march tests, at both caps.
- [x] Done gate 3: `m_13_open_world` within A–C and the chunk policy (5940021f).
- [x] Arena hashes, goldens and `:core:openingBalance` are unchanged where §0.2 says they must be.
- [x] Earlier gates: `verify verifySlow verifySoak`, `jmhCompare` (5940021f–f8a923ac).
- [ ] Acceptance (owner): a session in a survival world (§1.3).

## 9. Owner inputs

- The veto over §1.6, rows 1, 2, 6 and 7 above all.
- The demo session (§1.3), after the hand-in.

## 10. Implementation results

Written at the close (T18), 2026-12-07, and completed 2026-12-08 on `dev/o-e-lytvynskyi/m13`, after the owner's
quiet-Mac batch (the go: 2026-12-08).

### 10.1 What was built

A match can run on a claimed area of a normal survival world.

- **Areas** (MAP-06): a chunk mask with a `SpacePolicy`. An area is claimed, pregenerated without ticking, and
  released with its built blocks kept.
- **Pages** (PATH-13): the terrain is held as pages with a band per page. Pages beyond a residency cap become
  ~200-byte summaries, and the core rebuilds no more than a paced budget allows. A second HPA\* level of clusters
  serves long searches. Terrain is captured from loaded chunks only, so Strategos never loads a chunk.
- **Unloaded chunks** (CORE-09): units keep full simulation wherever the core holds the page, whether its chunk is
  loaded or not. Over summary pages they travel abstractly and materialise once, one body per unit. Follow tickets
  bring a ranked few groups' next pages back.
- **Coexistence** (MATCH-09): players, mobs and explosions that are not members do not touch the match. The match
  does not touch them.
- **The AI on natural terrain** (AI-16): start sites with wood and stone in reach, placement on uneven ground, and a
  commander's warning when no site qualifies.
- **The perf gate** (PERF-13): an open-world scene in the perf batch, with chunk counters.
- **Windows**: `scripts/playtest.sh --world survival`, the demo chapters `m13`, and the camera-clamp golden.

Cards: MAP-06, CORE-09, PATH-13, MATCH-09 and AI-16 are done at their levels. PERF-13 stays `in_progress`: the
default scene passes every gate, and the residency-cap variant misses A p99 by 0.41 ms ("For the owner" item 7).

### 10.2 Numbers

M4 Pro, unless noted.

| What | Result | Bound |
|---|---|---|
| Search with the second level (T6, §5.2), 2,048² natural mosaic | level 2 completes 144 of 200 long requests (level 1: 8), p50 3.34 / p99 8.48 ms off the main thread | D: main-thread path work ≤ 2 ms p99 |
| `OpenWorldPathBench` (JMH, 1,024²) | level 1 p50 0.60 / p99 1.31 ms; level 2 p50 0.69 / p99 1.67 ms | — |
| Abstract travel (T10, L1) | 20 units over 42 summary pages: 2,844 ticks against 2,797 all-resident (+1.7 %) | +10 % |
| The march in a real world (T12, L3) | 1,785 ticks all-resident; 1,822–1,825 at a 64-page cap before T16's pacing, 1,875 after (+5 %) | +10 % |
| AI-16 on ten captured terrains (T14 → T15, §5.3–5.4) | a working base by 15:00 on 7 of 10; the other 3 have no qualified window and warn | the card's reading, "For the owner" item 4 |
| `:core:openingBalance` (T15) | rush 34.2 %, boom 42.9 %, balanced 41.1 %; every criterion holds | M11's bounds |
| `m_13_open_world`, first quiet-Mac batch (T16, before the fix) | A p99 12.40 ms, INGEST p99 10.27 ms, 140 Strategos loads outside the mask | A p99 10 ms; 0 loads: **red** |
| `m_13_open_world_cap`, same batch | A p99 12.95 ms, 25 loads outside the mask | **red** |
| Short functional runs after the fix (foreign load, not a verdict) | default INGEST p99 8.34 → 2.15 ms, step p99 10.08 → 3.91; cap INGEST p99 10.1 → 7.0, step p99 12.1 → 9.75; 0 loads outside the mask | — |
| `m_13_open_world`, second quiet-Mac batch (8b93a706, first fix round) | A p99 6.60 ms, C p95 8.98 ms, INGEST p99 3.59 ms, 0 loads outside the mask | **green** |
| `m_13_open_world_cap`, same batch | A p99 10.48 ms, C p95 11.79 ms, INGEST p99 7.87 ms, 0 Strategos loads outside the mask, at most 10 tickets | **red** (A) |
| `m_13_open_world`, final (5940021f, both grids paced) | A p99 6.93 ms, C p95 8.83 ms, INGEST p99 3.44 ms; 4,020 pages published, 51 changed; 0 Strategos loads outside the mask; foreign load 2.1 % | **green** |
| `m_13_open_world_cap`, final | A p99 10.41 ms (p50 1.65), C p95 11.71 ms, step p99 10.33 ms, INGEST p99 6.13 ms, WORLD (vision) p99 4.05 ms; 2,284 pages published, 303 changed; 0 Strategos loads outside the mask; at most 10 tickets | **red** (A by 0.41 ms) |
| `jmhCompare` (5940021f) | green; `SpatialBench.rebuild1000` 4.77 µs (7.46 at 8b93a706, fixed in 50d025c7), `MatchBusBench.publish1000` 14.07 µs | the approved baseline |
| `verify verifySlow` | green at 5940021f (13 min 29 s; T15: 17–19 min) | — |
| `verifySoak` | green at e428c009 (T6, 3 h 30 min) and at f8a923ac (3 h 9 min, 20 AI seeds) | — |

### 10.3 Deviations

Findings rows 9–15 (§1.6). Read these first:

- **Row 15, paced navigation.** In an open world, a changed page's portals and clusters are rebuilt over the
  following ticks, not at once. Searches meanwhile treat them as absent and answer `BUSY` rather than `NO_PATH`. The
  queues are saved and hashed only while non-empty, so arenas are bit-identical and a restore runs on identically.
- **Row 13, abstract travel.** A stretch is a `PARTIAL` path; a new order redirects an abstract unit by
  materialising it where it stands.
- **Row 14, follow tickets.** Blocked groups rank first. A page takes nine distance-0 tickets, counted by reference
  per chunk, because one radius-1 ticket would make its centre chunk tick.
- **AI-16 on wood-starved terrain** ("For the owner" item 4): asserted as a warning, not a base.
- **The seed smoke batches wait for each map's light** (`LightBarrier`, found 2026-12-08). M12's import leaves its
  light tasks queued; sixty imports back to back held about 45 M of them and ran the slow suite out of a 6 GB heap.
  `main` builds the same queue ("For the owner" item 9).

### 10.4 Follow-ups

1. **The health check.** These production classes are over 800 lines, base → now: `MatchRegistry` 1,164 (`main`
   after M12) → 1,461, `PathService` 778 → 961, `HierarchicalSearch` 361 → 877, `MatchState` 796 → 876,
   `MatchSnapshotCodec` 764 → 850.
   Splitting them is the next spec's first task. There are no new TODOs, every new `@SuppressWarnings` states its
   reason, and no ArchUnit rule was loosened.
2. **Unexplained hash changes.** 303 of 2,254 pages change their hash in a static world under the perf scene. They
   are ingested correctly but were not explained.
3. **The publishing peak.** In the cap variant, each publishing tick costs about 4 ms (`Components.update`, page
   borders). `PageJobs.PER_TICK` 4 → 2 would halve it, but it is a spec constant.
4. **`BUSY` routes.** Group paths and formations with an empty `BUSY` route are covered by the march GameTests only,
   not at L1.
5. **The south clamp frame** shows the minimap's box but not the wall, because the camera looks north. A tilted shot
   could show it.
6. **PERF-11's bound and the JMH baseline** ("For the owner" items 2 and 3, answered 2026-12-08: options (b) and
   (a)). `AiGate` now bounds the AI phase's p95 at 2.5 ms and reports the slice only. Still to do, each on a quiet
   Mac with the owner's go: a fresh `perftests.m_11_ai` run, after which PERF-11 can be `done`; and
   `perf/baseline-m4pro.json` re-measured from a full `:core:jmh` on `main`, the file approved by the owner.
7. **PERF-13's cap variant** ("For the owner" item 7, answered 2026-12-08: option (a)): A p99 10.41 ms against 10. A
   large page reads its neighbours' edge columns, so a page's return can rebuild up to four neighbours; vision costs
   0.6 ms a tick at p50 in that scene against 0.03 ms in the default one. **Next:** persist each page's halo strips in
   its summary, so that no residency change rebuilds a neighbour, then re-measure `m_13_open_world_cap`. This is the
   first task of the next spec that takes it, and PERF-13 stays `in_progress` until then.
8. **Import lighting** ("For the owner" item 9, answered 2026-12-08: a follow-up card). A map import lights block by
   block: hundreds of thousands of queued light tasks a map, settling tens of seconds after the import ends.
   **Next:** a card for M12's area or the next milestone. Write chunk sections directly and light each chunk once,
   then drop the test-side `LightBarrier` wait if the import ends with its light.
9. **`:core:test`'s budget** (2026-12-08). PR #78's CI timed out at five minutes on two cores. The fix: two test JVMs
   and a cheaper `PacedGridTest` oracle, now 84 s locally on two workers. The gate grew from 61 s to 127 s between
   core-test-budget and M13 (M11 and M12 included). The next spec should check its own growth against CI, not only
   against the Mac.

### 10.5 Planned against actual

Planned 18 tasks of about 11,000 lines (the sizes in §7.2); T5 was split in two. Built in 30 commits, 262 files, +30,987 / −712 lines
including tests, fixtures and docs. Over plan: T5 (residency, split into T5.1 and T5.2), T6 (the second level: the
entrance rule and the corridor were found by measuring, rows 11–12), and T16 (the perf gate needed two more
rounds: the paced rebuilds and the chunk-load fix, then the large grid's pacing and its determinism, six review rounds
in all). Unplanned: the merge of M12 and its slow-suite heap fix. Under or on plan: T2–T4, T7–T9,
T12–T14, T17.
