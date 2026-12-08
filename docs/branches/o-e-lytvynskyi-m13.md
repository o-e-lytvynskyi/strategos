# M13 on dev/o-e-lytvynskyi/m13

**Developer:** o-e-lytvynskyi (Claude Code, Opus) · **Branch:** dev/o-e-lytvynskyi/m13 · **Work:** M13 · **Base:** main @ 171e6114 · **Claimed:** 2026-12-04 · **Status:** merged 2026-12-08

**Note:** delivered by [PR #78](https://github.com/o-e-lytvynskyi/strategos/pull/78), merged by the owner 2026-12-08 (3b0afa71); records folded into worklog.md and STATE.md the same day. The owner's word in the developer session, 2026-12-04: «м15 на того, кто делает м12, м13 на того, кто делает м11». The claim covers the M13 spec and every M13 task (MAP-06, CORE-09, PATH-13, MATCH-09, AI-16, PERF-13). The six cards are `proposed`; the spec is written first, and the cards become `specified` once the owner approves them. M11 stays this developer's first work; M13 goes on beside it where it does not wait for M11.

## Now

- **Milestone:** M13 Open world, [spec](../milestones/M13-open-world.md); handed in 2026-12-08.
- **Cards:** MAP-06, CORE-09, PATH-13, MATCH-09, AI-16 `done`; PERF-13 `in_progress` (its follow-up: halo strips in
  page summaries, "For the owner" 7).
- **Gates:** `verify verifySlow`, `verifySoak` (3 h 9 min), `jmhCompare` and `m_13_open_world` green;
  `m_13_open_world_cap` red by 0.41 ms on A p99.
- **Next:** merged 2026-12-08 (PR #78); the follow-ups are in STATE "For the owner" 39–41 and "Known follow-ups".
- **Merged from main last:** 15d6787e (2026-12-07, M12 maps and game setup, PR #77).

## Depends on unfinished work

From the assessment before the claim (procedure §2a step 0). Every other dependency of the M13 cards
(CORE-01, CORE-06, MATCH-01, MAP-07, PATH-15, PATH-08, BLD-07, decision D-08) is `done`, `accepted`
or decided on `main`.

| Milestone | What this work needs from it | Plan: independent / against a contract / after | `AFTER-M<n>` markers |
|---|---|---|---|
| M11 | AI-16 builds on AI-11 and AI-10 | Resolved: M11 merged 2026-12-06 (PR #75) | none |
| M12 (`lev1pes`, in progress) | No card dependency; MAP-06's open-world areas sit beside M12's generated arena maps and setup screen | Independent; keep the map and setup seams M12 changes untouched, merge `origin/main` when M12 lands | none |

## Log

Newest first; one entry per session in the worklog's shape.

### 2026-12-08 — M13 hand-in

- **After the hand-in: the owner's answers and CI.** The owner took the recommended options ("For the owner", quoted
  there): AI-16 `done` under option (a); PERF-11 re-based (`AiGate` p95 2.5 ms, the slice reported only; the card
  closes on a fresh `m_11_ai` run); the camera-clamp goldens approved (ba25042b). PR #78's CI: `records` red on
  `lev1pes-m12.md` (item 8, a maintainer's), `verify` red on `:core:test`'s five minutes; fixed by two test JVMs and a
  cheaper oracle in `PacedGridTest` ("Decisions taken").

- **Milestone report:** the hand-in pull request's body (Built, Gates, Deviations, Decisions, For the owner, Links).
  Gates: `verify verifySlow` green at 5940021f (13 min 29 s), `verifySoak` green at f8a923ac (3 h 9 min),
  `jmhCompare` green, `m_13_open_world` green (A p99 6.93 ms), `m_13_open_world_cap` red (A p99 10.41 ms of 10).

### 2026-12-07 — M13 T6–T17

- **T16, second round (2026-12-08): the limit variant's peaks.** On the quiet Mac (8b93a706) `m_13_open_world`
  passed and `m_13_open_world_cap` failed: A p99 10.48 ms against 10. The JFR put INGEST in cluster settling, large
  publications and halo rebuilds. The fix:
  - The large-unit grid is paced like the infantry grid; both grids' queues are saved and hashed while non-empty.
  - One stage of one grid settles a tick (`MatchTerrain.settleOne`); a stale large grid never holds a backlog.
  - A large page reads one column past its edge, so a live graph next to an evicted page differed from a restore's
    (12 nodes against 10 a page). Eviction now settles its victims first and rebuilds a resident large neighbour
    when its edge cells change (`PageBuilder.haloChanges`); a randomized test compares live and restored graphs.
  - Short runs: A p99 10.09 → 8.5 with no halo rebuild (non-deterministic, rejected), 10.4 with the exact edge
    check. The quiet-Mac batch decides PERF-13.
- **The slow suite ran out of heap (2026-12-08), an M12 bug.** Heap histograms put about 45 M queued light tasks
  (about 5 GB of 6) in it, from the three 20-seed smoke batches. `MapImporter` ended an import once
  `hasLightWork()` was false, which does not see the light tasks still queued; `main` builds the same queue (13.5 M
  after the river batch, 12.6 M here). Waiting for the light inside the import broke 12 slow tests (a large map's
  real light takes tens of seconds, past M12's import and lobby limits), so the import keeps M12's end and the
  seed smoke batches wait on a `LightBarrier` after each seed: 16 s longer, under 1 M tasks, flat. KB entry in
  minecraft-mod.md.

- **Merge of `origin/main` (M12, PR #77)** — 20 files conflicted, every one resolved by keeping both sides' intent:
  - `MatchRecord` carries M12's `minimumSnapshotTick` and M13's `areaId`, both optional.
  - `MatchRegistry` takes M12's create paths (generated, configured, population checks) with M13's `SpacePolicy`.
    `MatchMaps` was replaced by M12's `loadMap`, and `ArenaMatches` keeps only the sized slot.
  - `BlockWriter` takes M12's treasure-marker guard on top of M13's chunk deferral. The guard reads the loaded
    chunk, not `Level.getBlockState`.
  - `WorldReconciler` clears spent-treasure markers through `getChunkNow`, in the full reconcile and per chunk on
    load.
  - `MapAuthoringValidator` (M12) refuses a check whose pages have chunks that are not loaded, since a capture never
    loads one.
  - In the perf filter, `m_12_` stays out of `perf` and `m_13_` stays in `perfLong`.
  - The demo catalog holds both groups' chapters, and `DemoStage.dispose(restorePlayer)` releases an area first.
- **JMH on the quiet Mac (2026-12-08)**:
  - `jmhCompare` failed only on `SpatialBench.rebuild1000`: 4.77 → 7.46 µs. All five forks agreed, so it was not
    noise.
  - Bisect: 4.78 at `af44b5f0^`, 7.62 at `af44b5f0` (T10). T10 had added a pass over abstract units to the unit
    grid's rebuild, and the plain rebuild slowed with it. Moving the pass into its own method did not help (7.58).
  - Fix: the plain rebuild is back to its pre-T10 body, and a separate `fillHiding` runs only while an abstract march
    is active. It measures 4.78 µs.
  - `MatchBusBench.publish1000` passed this time ("For the owner" item 3: the machine drift).
- **Two flaky march failures, fixed** (found by the gate after the merge; `dd9cc645` already failed 3 of 6 runs, so
  the earlier green was luck):
  - A route delivered over a page that was evicted while its job was in flight dropped the unit's order with
    `NO_PATH`. It now answers `BUSY` (spec §1.6 row 11).
  - A follow ticket whose chunk became FULL again without `ChunkEvent.Load` never got its capture. `FollowBook` now
    asks again each tick until the chunk is accessible, and re-captures a held page the core evicted (KB).

  `materialiseoncetests|openworldmarchtests` passed 30 of 30 runs in a row; the implementer was a native Sonnet
  agent. `verify verifySlow` is then green on the merge (19 min 5 s). The run before it died once in
  `runGameTestSlow` with `OutOfMemoryError`, during M12's `map_tutorial_launch` at `-Xmx6G`; it did not recur.
  Recorded, with no heap change.
- **M13 T16 · PERF-13 · The perf gate's two causes, fixed** — the batch on the quiet Mac was red: A p99 12.40 and
  12.95 ms; INGEST p99 10.27 ms; 140 and 25 chunk loads by Strategos outside the mask. Fixes (spec §1.6 row 15):
  - Block reads go through `getChunkNow`. `Level.getBlockState` loaded the chunk and drained walkers' loads inside
    our call (KB).
  - Unchanged pages are not re-ingested.
  - A masked space's grid is paced: FIFO queues with a drain that grows with the backlog, saved and hashed only
    while non-empty.
  - A search that fails during a backlog answers `BUSY`.
  - Properties-only effects wait for their chunk.

  Short functional runs under foreign load (ms):

  | Variant | INGEST p95 | INGEST p99 | Step p99 |
  |---|---|---|---|
  | Default | 6.14 → 0.80 | 8.34 → 2.15 | 10.08 → 3.91 |
  | Cap | 7.76 → 4.49 | 10.1 → 7.0 | 12.1 → 9.75 |

  Loads outside the mask are 0 in both variants. Tests: `PacedGridTest` (a seeded randomized run equal to a full
  rebuild, a bounded queue under sustained inflow), `PacedBacklogRestoreTest`, `PendingEndSearchTest`,
  `PacedStreakTest`, `MaskedRepublishTest`, `ChunkWriteQueueTest` additions; `ChunkLoadArchTest` covers `Level` and
  `BlockGetter` reads. The measurement on a quiet Mac waits for the owner's word.
- **M13 T17 · The windows, run** — the window batch on this Mac. The demo `-Pdemo=m13`: 3 chapters shown, 0 failed.
  The first run passed and still logged 100 of the area's chunks loaded while the viewer was away. Two causes: the
  demo client entered RTS mode again every tick, which pulled the viewer home; and the chapter claimed the unload
  without checking it. Now the client keeps out of RTS mode while the script has the viewer away
  (`DemoDirector.viewerAway`). The march is ordered only after every area chunk not held by the match's anchor or
  the world's spawn has unloaded, so 9 of 100 stay loaded during the march. The army arrives, with one body per
  unit. `open_world_camera_clamp`: three runs, exit 0, the four frames byte-identical across runs. They are proposed
  in `mod/src/devtools/goldens-proposed/macos/open_world_camera_clamp/` for the owner's approval; two smaller copies
  are in `docs/media/m13/`.
- **M13 T17 · The windows, code** — `scripts/playtest.sh --world flat|survival` (survival: `mod/run/server-survival`,
  a normal world of seed 20261022, run `serverSurvival`); demo chapters `open_world`, `march` and `visitor` (group
  `m13`, `-Pdemo=m13`) with `Stage` hooks to claim an area and start an open skirmish; the L4 scenario
  `open_world_camera_clamp` (the RTS camera pushed past each edge of an 8 × 8 chunk area stops at the box edge plus
  `CameraLimits.MARGIN`). The window runs follow in the consent batch.
- **M13 T16 · PERF-13 · The open-world scene, code** — `perftests.m_13_open_world` (a 512² area on the forest mosaic,
  imported a row of pages per tick and claimed; two AIs at Normal on `StartSites` starts; two survival walkers on
  loops across the area's edges; 15 minutes) and `m_13_open_world_cap` (5 minutes at 256 resident pages), both in
  `perfLong`. Gates A, B, C and G; D and E reported (the walkers' chunks are most of E's bytes). Chunk counters: the
  chunks holding a Strategos ticket each tick (≤ 1 + `followTickets` × 9), loads attributed to Strategos (a Strategos
  ticket at load, or a Strategos frame on the stack) and none outside the mask. A short functional run of both
  variants is green (9 follow tickets and 10 with the level-alive one at the cap). The measurement follows on a
  quiet Mac.

- **M13 T15 · AI-16 · Sites and placement on natural terrain** — `StartSites` (core, `sim.map`): an AI's start in an
  open-world match is the 48² window, on a stride-8 lattice, with at least 90 % land (tree columns are land; water,
  hazards and drops are not), wood (12 trees within 48) and stone (a node within 64) in reach, 160 blocks from every
  other start; qualified windows first, then the kit's roughness, wood, cost and id. `StartSites.scan` reads each page
  once (0.5 s for 1,024²). An area skirmish whose AI start is not qualified tells the commander and starts anyway. The
  civic centre and walls take a spread of 3 (the foundation fills to the highest floor; a wall's base is its highest
  column, so nothing is dug); a new footprint keeps a walkable ring to the civic centre's component (75 % open);
  the site search's first look may overrun its step allowance once, within the think cap (savanna sent nothing before).
  `NodeDiscovery` decodes each page once. `NaturalTerrainBaseTest` (seven terrains reach the working base by 15:00;
  plains, windswept hills and river are proven to have no qualified window), `StartSitesTest`, `StartSitesScaleTest`,
  `SiteRingTest`, `SkirmishStartsTest`, wall and parity tests, `AiFoundationTests` (taiga, jungle and forest, 192²
  crops, 20 foundations each, none refused or stalled by terrain). Spec §5.4.

- **M13 T12 · CORE-09 · The march in a real world** — `BodyInvariant.onePerHandle` (mod): at most one live body per
  handle, and every registry body is the level's body for its handle; checked at every materialisation when
  `strategos.bodyInvariant` is set (GameTests) and always in a restore. `OpenWorldMarchTests.armyCrossesUnloadedChunks`:
  20 walkers cross a 30-chunk area whose far chunks are asserted unloaded; 1,785 ticks with every page resident,
  1,822–1,825 at a cap of 64 pages (+2 %). `MaterialiseOnceTests`, both caps: chunks under the army loaded and unloaded
  every 100 ticks, and a save and restart at tick 600; never two bodies for one handle, unit count constant, the army
  arrives. ADR-0034 Accepted. T6's soak (`verifySoak` on e428c009, 3 h 30 min) passed.

- **M13 T11 · CORE-09 · Follow tickets** — `FollowRanking` (core, WORLD phase) ranks the groups whose stretch holds a
  summary page (a formation, an order's units, or a lone unit): blocked groups first (a unit waiting at its destination
  page or redirected), then attack orders, larger groups and the lower id; the first `followTickets` (a match rule,
  8, at least 1, refused on arenas) get `PageWanted(follow)` for their next non-resident page, and a page granted this
  tick is shared without a slot. Each unit's next page is cached until its stretch or its grid changes.
  `FollowTickets` (mod) puts nine `strategos:follow` region tickets at distance 0 (FULL, not ticking, lifespan 100)
  on a wanted page's 3 × 3 chunks, counted per chunk across overlapping pages, re-placed every 40 ticks, released at
  pause, end, fault and dispose; a page's first ticket captures an already-loaded centre chunk. Formations cross as a
  group at their speed from where their members stand; the first to land re-anchors. `FollowTicketCapTest` (30 groups,
  the order, blocked first, shared pages), `FormationCrossingTest` (a crossing within 3 % of the all-resident time, a
  landing while others cross, a death mid-crossing), `FollowBookTest`, GameTests `FollowTicketTests` (the live ticket
  count within the cap, none after the end; two adjacent pages keep their shared chunks).

- **M13 T10 · CORE-09 · Abstract travel** — a path result with a coarse stretch is delivered as a PARTIAL path (§1.6
  row 11's NO_PATH-and-want is gone). `AbstractTravelSystem` (UNIT_AI, before the unit machines) puts a unit on the
  stretch when its resident prefix is spent within 10 blocks of the entry (a lateral offset of at most 6 kept, so a
  group does not land on one point), moves it every 20 ticks at leg cost ÷ walk speed with Y from the portals' floors,
  and materialises it on the first resident page: the nearest standable surface of the leg's component, then a fresh
  path to its order's goal. A destination page not held makes it wait at the last portal and want the page every 40
  ticks (also after a restore); a new order, a stop or a moved place redirects it: it stops, wants the page it stands
  on and materialises there. An enemy in sight wants the abstract unit's page. Abstract units are out of the spatial
  index (no target, no obstacle), do not think, still stamp vision; `ActivityTier.ABSTRACT` (code 4, period 20). The
  stretch is saved and hashed only when present, so arena blobs and hashes are unchanged. `AbstractTravelTest` (8):
  20 units across 42 summary pages arrive in 2,844 ticks against 2,797 all-resident and 2,747 estimated (+1.7 %,
  +3.5 %); materialise, wait and want, sighting, stop and re-order mid-march, a restore while waiting, a stale stretch
  after slot reuse, a snapshot mid-march. Formations do not cross summary pages yet (T11).

- **M13 T14 · AI-16 · The AI on ten natural terrains, measured** — `NaturalTerrainMeasurementTest` (`slowTest`, 19 s)
  plays the shipped opening alone for 20 minutes on each of T8's fixtures and counts placement probes refused by
  rule, stalled foundations and the times of "a working base"; the table and findings are spec §5.3. No fixture
  reaches the base by 15:00 on every count; the dominant cause looks like wood within reach, not ground rules, and
  savanna sends no placement at all. A probe seam in `QueriesImpl` (null by default, no state) feeds the count.
- **M13 T13 · MATCH-09 · Coexistence** — `DamageFilter` (mod): a unit's body takes a blow from the world, from units,
  and from players seated in its match; a non-member's or a mob's blow, and their projectiles, are dropped (debug
  log). The same rule drops the building crush of an explosion lit by a non-member or a mob (`Protection#onDetonate`),
  so a creeper leaves a building's hit points alone. A filled bucket aimed into a protected block or a footprint is
  refused (`RightClickItem`: NeoForge 21.1.264 has no bucket event). Spawns, griefing and block protection already
  went by mask (`matches().at`). `CoexistenceTests` 1–3 (break, place, bucket, piston, TNT and flint by a survival
  `FakePlayer`; no hostile spawn in the mask, zombies hurt no unit or building and a unit walks round one, a mob's
  explosion crushes nothing; a survival and a commander `MockViewer` receive equal block states), `DamageFilterTest`.

- **M13 T9 slice b · MAP-06 · Matches on areas, release** — an area's `MatchSpace` carries its mask, so the core runs
  residency, clusters and the store for it. `OpenWorldPolicy`: no tickets of its own but one level-alive forced chunk
  at the area's first mask chunk (`TicketController`, owner `ArenaTickets.owner(id)`), removed on pause, end, restore and
  release; no gamerule is touched; the camera clamp is the existing one on the match's box. `MatchRegistry.create(area)`
  (READY → IN_MATCH, rolled back through `dispose` on a throw) prewarms from the area's store; pregeneration writes
  the pages there (`areas/<areaId>/`) and its saved cursor advances only over pages whose region write completed;
  READY waits for every write. AI starts take Y from the captured floor; manifest starts must lie in the mask, 64
  blocks apart. `/strategos skirmish <map> area=<name>` (level 2) and the tile-less `strategos:open_skirmish`, which
  arena lists and the importer refuse. Release disposes the match, then frees protection, the ticket, the region
  index entry and the store, and marks the record RELEASED. T7's follow-ups: `NoChunkLoadTests` runs on an area
  (counted from before the match's creation), and a chunk load reconciles through a per-chunk claim index rebuilt on
  claim changes. T4's leftovers: live captures in an area use the band rule; an edit to a page never captured waits
  for its capture; `DebugFrames` sends absolute floors. Core: node discovery waits for every mask page to be known
  (published or summary), not for every box page published (`MaskedDiscoveryAndEditTest`). Found by the restart
  GameTest: a persistent area match saved before its first publications deleted its region files; fixed. Tests:
  `AreaClaimTests` (MAP-06 1–3, a restart of an IN_MATCH area, a faulted restore releasing its ticket),
  `PregenerationCursorTest`, `SkirmishFloorsTest`, `WorldReconcilerClaimIndexTest` and codec tests. `verify verifySlow`
  green.
- **M13 T6 slice B · PATH-13 · Coarse stretches** — on a masked space's grids, levels 1 and 2 plan through SUMMARY
  pages from their frozen portal nodes, and the grid refines only the resident prefix. `PathResult.coarse`
  (`CoarseStretch`: the portal points of the first run of non-resident pages with their absolute floors, per-leg costs
  and the pages crossed) carries the rest to the first resident node beyond, or to a portal of a non-resident goal
  page whose component is reachable. Until T10 consumes it, delivery stays §1.6 row 11: `NO_PATH` and the stretch's first
  page wanted. Arena grids are unchanged. `CoarseStretchTest` (6). `verify verifySlow` green.

- **M13 T6 slice A · PATH-13 · The second HPA\* level** — `Clusters` (4 × 4 pages; entrances per border segment
  and pair of page-local components, about 16 a cluster; intra-cluster costs by Dijkstra over the level-1 graph;
  copy-on-write `update` that equals a fresh build whatever the publish order) exists only on a masked space's grids.
  `PathJob` picks the grid below 4 pages, level 1 below 16, level 2 from 16 (`CLUSTER_PAGES`). Level 2's chain gives
  a corridor widened by one ring. Level 1 runs inside it first, then leg by leg per cluster at its cap, then
  unrestricted, with every stage's expansions counted. Across a summary page, the result is as T5.1 left it (slice B
  adds the coarse stretch). `ClustersTest` (entrances, costs, `update` against `of` after local and far merges and
  splits, a hand-computed one-way drop, the three routes on 6 × 6 and 12 × 6 cluster maps). `ArenaEquivalenceTest`
  forces level 2 on the PATH-03 corpus and on synthetic and random maps: same arrival, cost within 1 %, every
  request. Arena grids build no clusters, and every arena pin is unchanged. §5.2 has the search times: on the 2,048²
  mosaic of T8's fixtures, level 2 completes 144 of 200 long requests (level 1 alone: 8), p50 3.3 ms off-thread.
  JMH ran on a quiet Mac on the owner's word: `jmhCompare` is red on `MatchBusBench.publish1000` alone, a drift `main`
  shows too ("For the owner" item 3). `verify verifySlow` green. The soak runs on the commit in
  `../strategos-wt/soak-t6`.

- **M13 T9 slice a · MAP-06 · The record, the commands, pregeneration** — new package `server.area`:
  `AreaRecord` (id, name, level, shape with its chunk mask, state, pregeneration cursor) in `AreaData` saved data
  through `AreaRegistry`; `AreaShapes` validates a claim (chunk alignment, 8 × 8 chunks to 2,048², the PNG mask under
  `config/strategos/masks/` one pixel per chunk, no path traversal, 2 chunks between masks, no overlap with an arena
  slot or a running match); `/strategos area claim|release|list|info` (level 2). `Pregeneration` keeps at most 128
  chunks in flight per area under `strategos:pregen` region tickets, polls `hasChunk` then `getChunkNow` (`hasChunk`
  turns true at ticket level 33 before generation ends, `ServerChunkCache.java:259`), captures each finished chunk's
  page (an area page is a chunk) with its band base, releases the ticket, persists the cursor, and yields at 10 ms a
  tick; the area becomes READY when the mask is done. `MatchRegionIndex` indexes areas by mask. Tests: `AreaShapesTest`,
  `AreaRecordTest`, `MatchRegionIndexTest`, and `AreaClaimTests` (L3: an L-shaped 8 × 8-chunk claim to READY in
  170–220 ms with no pregen ticket left; a reload mid-claim resumes from the cursor). `verify verifySlow` green.
  Slice b moves the captured pages from memory to the store (keyed by area) and adds matches on areas and release.

- **M13 T8 · AI-16 · Ten captured terrains** — the spike `terrain` (`./gradlew :mod:runSpike -Pspike=terrain`, S8's
  seed 20261022 and polling load) captures the 256² square around the nearest place of each of ten biomes (plains,
  forest, taiga, desert, savanna, swamp, jungle, windswept hills, badlands, river) in 35 s; DONE lists ten `found`.
  The class runs go to `core/src/testFixtures/resources/terrain/<biome>.bin.gz` (format `STTF` v1: per page the
  band base, per column the runs of block class and length; 1.67 MB for all ten, 103–293 KB each). `TerrainFixture`
  (core testkit) loads one, gives its slices, bounds, grid and default start slots, and tiles fixtures into a
  `mosaic`; `HeadlessMatch.Ground.of(fixture)` plays a headless match on one. `TerrainFixtureTest` pins each
  fixture's summary (standable columns 53,561–65,336 of 65,536; mean surfaces per column 0.90–1.17), the round trip,
  the mosaic and the 4 MB cap; a headless match runs 600 ticks on the forest. `verify` green.

- **M13 T7 · PATH-13 · Capture without loading** — the mod reads and writes only loaded chunks
  (`ServerChunkCache#getChunkNow`). `SliceCapture` returns no job when a chunk of the page is unloaded; `PageJobs`
  parks that page, dirty, until a `ChunkEvent.Load` of an overlapping chunk, so unloaded pages neither stall the
  4-a-tick budget nor retry every tick. `BlockWriter` defers a write for an unloaded chunk to `ChunkWriteQueue` (per
  chunk, a later write to a position replaces the earlier), and the chunk's load moves the queue into the budgeted
  path; the shape pass and BLD-07's restore skip unloaded chunks. On a load, a match without its own tickets
  reconciles that chunk (`WorldReconciler.reconcileChunk`) and re-captures its pages; arenas, which hold tickets, do
  nothing new. `ChunkLoadArchTest` (`CHUNK_LOADS_ONLY_THROUGH_TICKETS`) denies `Level#getChunk`, `getChunkAt`,
  `ServerChunkCache#getChunk` and `Level#setBlock` in `server.world`, `server.body` and `server.match`, except
  `BlockWriter`, `MapImporter` and the future `Pregeneration`. `NoChunkLoadTests` (L3): 200 path requests on a
  ticketless 32 × 480 match, 0 `ChunkEvent.Load` inside it, the far chunk still unloaded; a queued write applied and
  the page captured once its chunk loads. L2: `ChunkWriteQueueTest`, `PageJobsChunkLoadTest`.
  `verify verifySlow` green (16 min 25 s).
### 2026-12-06 to 2026-12-07 — M13 T5.1, T5.2

- **M13 T5.2 · PATH-13 · The store** — `AreaTerrainStore` (mod) keeps a masked match's slices and summaries in
  region files of 32 × 32 pages under `data/strategos/areas/<match id>/`. The files are canonical and carry a CRC32.
  At autosave, a region is dirty when a page's state or hashes changed, or when its last write failed. The server
  thread gathers the dirty regions, and `Util.ioPool()` encodes them and writes each with an atomic move. A dropped
  match awaits its writes, then deletes its store. The blob now keeps only the residency, the last-occupied ticks and
  the summary hashes. Restore installs a summary only when its hash matches; a missing one leaves its page to be
  captured again, with one warning. At 4,096 resident and 1,024 summary pages:
  - the server-thread part takes 2.52 ms, against G's 100 ms bound (0.35 ms when nothing changed);
  - encoding on the IO thread takes 9.49 ms;
  - the store is 5.2 MB on disk.
  `AreaTerrainStoreTest` has 6 tests. `verify verifySlow` is green (16 min), and `verify` again after the
  architect's retry fix.
- **M13 T5.1 · PATH-13 · Residency and summaries (core)** — PATH-13 in progress. An evicted page keeps its 60 edge
  columns, base, hash and frozen portal and component data (`PageSummary`). In memory that is 557 B for a flat page and
  1,997 B for a busy one; encoded, 1.4–1.8 KB. `SurfaceGrid.evict` and `install` keep `Portals` and `Components`
  exact. A border shared with an evicted page reads through `link`, so a neighbour's update equals never evicting
  (`PageEvictionTest`). `PageResidency` runs in WORLD, for a masked space only:
  - it evicts the least recently occupied published page, at most 16 a tick;
  - it skips pages with units, footprints, nodes, path requests, move targets, stored routes or pending rebuilds;
  - it emits `PageEvicted` and `PageWanted`;
  - a search into or across a summary page, or a delivered route through one, answers `NO_PATH` (spec §1.6 row 11);
  - the optional `residentPages` rule is refused off a mask.
  On the 144-page harness a resident page costs about 4.7 KB with its share of components and portals, and a summary
  0.56 KB. Until T5.2, the blob carries both grids' summaries (about 2.9 KB a page). Arena configs, blobs and hashes
  are unchanged: soak seed 10 ends on the same tick (36,333) as before. `PageResidencyTest` has 19 tests and
  `PageEvictionTest` 6. `verify verifySlow verifySoak` is green in 3 h 24 min.
  Reviewer (Antigravity Sonnet 5.5 high) found one blocker and two majors, all fixed before the commit:
  - a hierarchical chain through a summary page threw in the path job;
  - routes in flight could land on newly evicted pages;
  - two `MatchTerrain` changes reached arenas.
- **Next:** T6, after the owner's go for JMH.

### 2026-12-06 — M13 spec, T1–T4

- **M13 T4 · PATH-13 · A band per page** — slices and pages carry a base, and every floor compared or carried across
  columns is absolute: links, A*, string pulling, line of walk, group paths, portals, large navigation, movement,
  gathering, placing and resource discovery. `PageBandTest` (7 tests) covers a page edge 50 blocks up a ridge. Arena
  pins are unchanged, and `verify verifySlow verifySoak` is green.

- **M13 T3 · MAP-06 · `SpacePolicy`** — `ArenaPolicy` and `RegionPolicy` (M0's development match) behind one
  interface; `MatchRegistry` asks the match's policy for its tickets. The arena's slot creators moved to
  `ArenaMatches`, and map loading to `MatchMaps`: `MatchRegistry` 816 → 798 lines. No behaviour change; `verify
  verifySlow` green.

- **M13 T1 · PERF-11's follow-up** — the AI's reading cost cut with no change of decision. Headless AI phase p95
  358 → 245 µs and `BaseManager` 307 → 180 ms (`:core:aiLoadProfile`, new). Server `m_11_ai`: AI phase p95 2.43 →
  2.00 ms, longest slice 17 ms, so both bounds are still red ("For the owner" item 2). A p50 1.70 ms, C p95 9.16.
  `:core:openingBalance` is identical to M11's (62, 69, 63; 138, 155, 126, 158), and `verify` is green. `BaseManager`
  is back below 800 lines (799), and so is `QueriesImpl` (744).

- **M13 T2 · The shape** — MAP-06 in progress. `ChunkMask` (`sim.space`) and an optional mask on `MatchBounds`:
  `contains` and `clamp` follow the mask, and the hash and codec carry it only for an area, so arena hashes and configs
  are unchanged. `ChunkMaskTest` (5), `AreaOrdersTest` (2: a target outside the mask is `OUT_OF_BOUNDS`).
  `verify` green (3,450 core tests). Spec §1.6 row 9: the shape is `MatchBounds` + mask, not a new record, and no new
  refusal.

- **M13 · spec** — `docs/milestones/M13-open-world.md`: 18 tasks, ADR-0034 Proposed. The six cards are `specified` on the
  owner's word of 2026-12-06 («Разработку автономно веди, принимай все рекомендуемые решения»). Engine names
  checked against NeoForge 21.1.264 (spec §0.4). `verifyFast` green after merging `main` at 37d710fe.
- **Next:** T1, PERF-11's follow-up (M11 §10.4), then T2.

### 2026-12-04 — M13 claim

- **M13 · claim** — the owner's word above; only AI-16 waits for unfinished work (M11's AI-11, held by this developer).
- **Next:** the M13 spec once the claim merges, after or beside the M11 tasks.

## For the owner

> 2026-12-08, the owner's word in the developer session («по этим всем вопросам, можем принять рекомендуемые
> решения?»): the recommended options. 1: no veto. 2: (b), PERF-11's bound re-based on the tick budget. 3: (a), a
> re-baseline from `main` on a quiet Mac. 4: (a), AI-16 as built. 5: approved (ba25042b). 7: (a), halo strips in
> page summaries as PERF-13's follow-up. 9: a follow-up card for the import's lighting. 6 is the owner's own
> playtest, and 8 is a maintainer's record on `main`; neither is a decision this answer settles.

1. **Veto window on the M13 design** ([spec §1.6](../milestones/M13-open-world.md#16-differences-resolved),
   [ADR-0034](../adr/0034-open-world-areas-and-abstract-travel.md)). Above all:
   - row 1: units keep full simulation wherever the core holds the page, chunk loaded or not;
   - row 2: follow tickets only bring terrain back;
   - row 6: release keeps built blocks;
   - row 7: no gamemode changes, and D-08's observer rules for members.

   Work goes on as recommended. A veto there reshapes T10–T13.

2. **PERF-11's bound, after its follow-up (M13 T1)** ([spec §5.1](../milestones/M13-open-world.md#51-measured-t1-2026-12-06-the-ais-reading-cost)).
   The AI's reading cost is cut with no change of decision: headless −31 % at the AI phase's p95. On the server,
   `m_11_ai` reads p95 2.00 ms (from 2.43) and a 17 ms longest slice, so both bounds stay red. Budgets A–C pass with
   wide margins (A p50 1.70 of 5 ms, C p95 9.16 of 23). The server runs every phase 4–15 times slower than a hot
   headless loop, so the 1 ms bound measures the paced server's environment as much as the AI's work. Options:
   - (a) keep 1 ms and 5 ms, and fund a further task: spread a think over ticks as resumable jobs (M11 §2.4's slicing,
     redone so the board's hand-offs survive), estimated L;
   - (b) re-base the bound on the tick budget: AI phase p95 ≤ 2.5 ms (a quarter of A's p99 limit), and the longest
     slice judged by A p99 and C p95 rather than alone;
   - (c) close PERF-11 as reported, not bounded, as AI-11.1 was in M11.

   **Recommended: (b)**, because the AI's cost is what the player feels through budgets A–C, and those hold with three
   `very_hard` computers at full population. Raising a bound is the owner's decision, so nothing is changed until then.
   PERF-11 stays `in_progress`, and M13 does not wait for the answer.

3. **The JMH baseline has drifted, and `jmhCompare` is red on a kernel M13 does not touch** (T6, 2026-12-07, quiet Mac
   on the owner's word). Only `MatchBusBench.publish1000` fails: 12.54 → 14.70 µs, +17 % against the 15 % bound.
   `MatchBus` has not changed since M0. Run alone, the kernel reads 14.10 µs on this branch and 13.82 µs on `main`
   (6327a3e1), 2 % apart. Other kernels drift the same way without failing: `IdleBench.step300` +12.8 %,
   `TemplateCompileBench` +7.8 %, `CrossingBench.cross512` +7.7 %. The machine reads slower than when the baseline was
   approved; M13 did not regress. T6's new kernels: `OpenWorldPathBench.level1` p50 0.60 / p99 1.31 ms,
   `level2` p50 0.69 / p99 1.67 ms. Options:
   - (a) re-baseline `perf/baseline-m4pro.json` from a fresh full run on a quiet, cool Mac (the owner approves the
     file, as `jmhCompare` asks);
   - (b) keep the baseline and treat the gate as red until the machine reads as before.

   **Recommended: (a)**, with the run made on `main` so the baseline does not carry M13. The bound is not changed and
   nothing is re-baselined until the owner says so. M13 goes on.
   Update 2026-12-08: the final run at 5940021f is green (`publish1000` 14.07 µs, 2 % under the bound), so the
   hand-in is not blocked; the drift stays, and (a) is still recommended.

4. **AI-16's working base on wood-starved terrain** ([spec §5.4](../milestones/M13-open-world.md#54-measured-t15-2026-12-07-the-ai-on-the-same-terrains-with-start-sites)).
   Seven of the ten captured terrains reach the base by 15:00 and are asserted. Plains, windswept hills and river
   (3, 24 and 3 trees on the whole 256² square) cannot: no window has wood and stone in reach, and the test asserts
   that instead. An area skirmish without such a start warns the commander. Options:
   - (a) keep this reading of the card, as built;
   - (b) recapture those three biomes at squares with trees (S8's seed, other coordinates);
   - (c) make the AI build from other materials when wood is absent (new scope).

   **Recommended: (a)**: a vanilla plains square with three trees is a fair terrain, and the honest answer for it is
   the warning. M13 goes on.

5. **The camera-clamp goldens, for approval.** Four frames from three runs that were byte-identical:
   `mod/src/devtools/goldens-proposed/macos/open_world_camera_clamp/`. Two smaller copies are in `docs/media/m13/`.
   The south frame shows no wall; "Decisions taken" says why. On a yes: `git mv` the proposal into
   `goldens/macos/open_world_camera_clamp/`, as the devtools README says.

6. **The demo** (spec [§1.3](../milestones/M13-open-world.md#13-demo-script-l7-the-owner)):
   - the chapters: `./gradlew :mod:runScenario -Pscenario=demo -Pdemo=m13 -Pscenario.timeoutSeconds=900` (about
     3 minutes: open world, the march, the visitor);
   - the survival session: `scripts/playtest.sh --world survival`, then the steps of §1.3.

7. **PERF-13's cap variant is red by 0.41 ms; PERF-13 stays `in_progress`** (the quiet-Mac batch, 2026-12-08, at
   5940021f). `m_13_open_world` passes every gate (A p99 6.93 ms). `m_13_open_world_cap` (the five-minute variant at a 256-page residency cap)
   misses A p99: 10.41 ms against 10 (10.48 before the second round). C p95 11.71 ms passes, and 0 Strategos chunk
   loads fall outside the mask. Half of the peak is navigation: a large page reads its neighbours' edge columns, so a
   returning page rebuilds up to four neighbours, and that rebuild must stay for determinism (live and restored
   graphs equal). Vision is the other new cost: WORLD p50 0.6 ms in the cap scene against 0.03 ms in the default.
   Options:
   - **(a) Persist each page's halo strips in its summary (recommended).** An evicted neighbour then keeps its real
     edge, so no residency change rebuilds a neighbour. It is deterministic and cheaper at runtime, costs a few
     hundred bytes a summary, and fits a follow-up card in the next milestone.
   - (b) Spread the neighbour rebuilds over ticks through a saved queue, as the pages are paced now.
   - (c) Measure and trim the vision cost of the cap scene first.
   - (d) Set the cap variant's A bound at 11 ms. That bound is yours to set; I did not change it.
   As with PERF-11 in M11, the hand-in does not wait for it.

8. **`main`'s record of M12**: `docs/branches/lev1pes-m12.md` still says `ready for review` after PR #77 merged it.
   `python3 tools/claims.py check --base origin/main` fails on that alone. A maintainer sets `Status: merged
   2026-12-07` on `main`.
9. **M12's map import lights per block** (found 2026-12-08). Each light-relevant block write queues one light task:
   a map queues hundreds of thousands, and its light settles tens of seconds after the import says it is done.
   `main`'s slow suite builds the same 13 M-task queue per seed batch. This branch fixes the test side only (the
   seed batches wait per map). The production fix: write chunk sections directly and light each chunk once.
   Recommended as a follow-up card for M12's developer or the next milestone.

## Decisions taken

- **M13 is handed in with AI-16 `changed` and PERF-13 `in_progress`**, as M11 was with AI-11 and PERF-11: both
  wait on the owner's reading ("For the owner" 4 and 7), and every other gate is green. Undo: hold the hand-in
  until both are resolved.

- **`:core:test` runs in two test JVMs (`maxParallelForks = 2`)** (2026-12-08, after the hand-in). PR #78's `verify`
  passed the commit gate's five minutes on CI's two cores: `PacedGridTest` was still running when the timeout
  stopped it, about 110 quick classes after it never ran, and M11 to M13 had grown the gate from 61 s to 127 s
  locally (`main` alone: 99 s). No core test asserts a wall-clock time, and no class shares a file outside its
  temporary directory, so the split changes no verdict. Locally with two workers 129 s → 84 s. Undo: drop the line in
  `core/build.gradle`, and move tests to `slowTest` as core-test-budget did.

- **`PacedGridTest`'s random-publication test builds one oracle for both grids** (the same day). The paced and the
  unpaced grid hold the same pages, so one full rebuild serves both; the rebuild was most of the test's time (JFR:
  `Portals.of` over 80 % of its samples). The same seeds, checks and comparisons; 10.8 → 6.7 s. Undo: revert the
  helper.

- **The seed smoke batches wait for each map's light (`LightBarrier`)**; the import itself keeps M12's end, since
  waiting there broke M12's time limits. A test-side fix for a test-made load: production imports one map at a
  time. Undo: drop the two barrier steps in `MapSeedSmokeTests`.

- **A large page is rebuilt when a neighbour's edge cells change residency, even at a perf cost** (A p99 about
  +1.8 ms in short limit runs against skipping it), because a restored match must path like the live one.
  Undo: persist each page's halo strips in its summary, so evicted neighbours keep their real edge.
- **Pacing alternates one stage of one grid per tick**, the large grid's settled queue only drains when it is
  current. Undo: `MatchTerrain.settleOne` back to settling both grids each tick.
- **trial implementer (Claude, Sonnet, native agent, medium effort): pass with three rounds**: the T16 cap-variant
  fix. Round 1 met the perf aim but broke live-against-restore equality of the large graph (found by my review of
  its own test); round 2 made it exact but eager (A p99 10.9); round 3 the exact edge check (10.4).
- **trial reviewer (Claude, Sonnet, native agent, default effort): pass**: on T16c round 1, no blockers and two
  should-fix findings with scenarios: a stale large grid holding a backlog that a restore drains differently, and the
  cause of the live-against-restore halo divergence. Both were fixed in rounds 2–3.

- **A delivered route over a page evicted in flight answers `BUSY`**, not `NO_PATH` (row 11 amended), because
  eviction is no change of terrain. Undo: exclude in-flight route pages from eviction in `PageResidency` instead (a
  larger change).
- **`docs/branches/lev1pes-m12.md` stays `ready for review` on `main`**, although PR #77 merged it.
  `claims.py check` reports that, but the record belongs to `main`'s maintainer, so this branch leaves it alone. It is
  listed for the owner.

- **trial implementer (Claude, Sonnet, native agent, default effort): pass with two fix rounds**: the T16 perf fix.
  It found both causes, the chunk load through a JFR stack and the rebuilds, and fixed them. Round 1 was a restore
  that lost the backlog, which I caught from its own note. Round 2 came from the review: a pending search end
  ended the order, the backlog was unbounded, effects were dropped on unloaded chunks, and the restore test was
  thin. Round 3 came from my gate: two march GameTests failed because a flat fallback on a resident goal still
  answered `NO_PATH` while a page was pending. The implementer found it with prints and fixed it (`BUSY` whenever a
  backlog exists).
- **trial reviewer (Claude, Sonnet, native agent, default effort): pass**: 4 should-fix findings and 6 minor ones on
  the T16 fix, each real and each with its file and the failure.
- **T16: the pacing constants** are 8 portal pages and 1 cluster per tick, plus 1/8 of each queue, clusters after at
  most 3 busy ticks, and a bulk threshold of 64 pages. They are the implementer's values, measured in the short run.
  A steady inflow of r pages per tick holds a queue near 8 × (r − 8). Undo: `SurfaceGrid.Pacing` (null restores the
  immediate rebuild, as arenas have).
- **T16: a properties-only effect on an unloaded chunk waits for the chunk**, at most 4,096 per level, and the last
  one per block wins. A further block's effect is dropped. Undo: drop it at once (the crop shows a stale age until
  its next change).
- **T16: `PageJobs.PER_TICK` stays 4** (§1.6 row 3), although 2 would halve the cap variant's publishing peak. Undo:
  none; change it only with the spec.

- **T17: the march chapter counts only chunks no ticket of the level holds.** The match's level-alive anchor (a forced
  chunk) and the world's spawn chunks stay loaded by design; every other chunk of the area must unload before the
  army is ordered. Undo: count every chunk, with the plot moved off the anchor (impossible: the anchor is in the
  area).
- **T17: the camera-clamp frames are proposed, not approved.** The south frame shows no wall: the camera looks
  north, so the south edge lies below the frame, and only the minimap's box at the bottom marks it. The other three
  frames show the wall. Undo: none; the owner approves or rejects the proposal.

- **T9: AI starts in an area are the mask chunks farthest apart** (ties by index), at the captured floor; manifest starts
  must lie in the mask and 64 blocks apart (`MIN_START_DISTANCE`, the implementer's value). T15's `StartSites`
  replaced the first; the farthest chunks remain its fallback. Undo: none.
- **T9: `open_skirmish` keeps `iron_mine`, not first_skirmish's `iron_mine_large`**, which sits 148 blocks from slot 0
  and can fall outside a small mask. Undo: add it back to the scenario.
- **T9: the release test compares forced chunks with their value before the claim**, because the GameTest runner forces
  its own; the pregen check reads `DistanceManager.tickets` by reflection (`DistanceManager.java:43`), since the debug
  string shows only the first ticket. Undo: none needed; it is test-only.
- **T10: a unit waiting for a page it never gets re-wants it every 40 ticks indefinitely** (the follow-ticket
  interval); T11's cap decides which wants get tickets. Undo: a give-up after N windows.
- **T10: a landing with no standable surface of the leg's component retries, and after 3 tries wants the page and
  lands on the portal's own node** — never in another component. Undo: drop the fallback.
- **T10: `PageResidencyTest` and `CoarseStretchTest` assert the new delivery** (a march and a want per 40-tick window)
  instead of T5/T6's NO_PATH; a behaviour change by design, reviewed. Undo: none.
- **trial implementer (claude sonnet-5-5 medium): pass** — T10 (a reviewer found 2 majors: orders ignored mid-march,
  a want never repeated; both fixed with tests in one round).
- **trial reviewer (claude sonnet-5-5): pass** — T10: 7 findings, each with a scenario; arena identity verified.
- **T11: `FollowTicketCapTest` asserts distinct pages granted (≤ cap, and the cap full while groups wait), not groups**:
  groups wanting one page share it. The card's "at most `followTickets` ticketed" is what it measures. Undo: none.
- **T11: wants from sightings and landing failures get no ticket**; they are captured when a player or a follow ticket
  loads the page. T12's march tests show whether that suffices. Undo: route them through the ranking.
- **trial implementer (claude sonnet-5-5 medium): pass** — T11 (review: 2 majors, ticket sharing across overlapping
  pages and blocked groups starved; fixed with tests in one round).
- **T11's gate was red once on `AreaTerrainStoreTest.measureStoreAt4096ResidentAnd1024SummaryPages`** (198 ms against
  G's 100 ms) while two workers ran `openingBalance` and GameTests beside it; alone it passed. The threshold is
  unchanged; a wall-clock bound in the L2 suite is load-sensitive, and T16 measures G on a quiet Mac. Undo: none.
- **T12: `BodyInvariant` in production runs only in a restore**; per materialisation it runs behind the system
  property the GameTests set (the architecture test forbids a static switch). Undo: call it always.
- **trial implementer (claude sonnet-5-5 medium): pass** — T12, first round.
- **T15: "the AI places 40 foundations" is read as across the three terrains**: each places 20 (60 in all); taiga's
  reach holds 26–36 sites. Undo: a larger crop and 40 each.
- **T15: the working-base test exempts a terrain only when no window in it is qualified** (plains, windswept hills,
  river: 3, 24 and 3 trees). Recorded for the owner's veto in "For the owner". Undo: other fixtures for those biomes.
- **T15: `openingBalance` moved within noise** (1,400 matches: rush 33.0 → 34.2 %, boom 42.3 → 42.9 %, balanced
  41.3 → 41.1 %, every criterion holds); not bisected. Undo: bisect the ring, spread-3 and first-look rules.
- **T15: the AI command pin's battle line is re-recorded** (`ai/attack-commands-golden.txt`): the site search's
  first look (the savanna fix) lets the barracks' first walk start one think earlier (tick 6,080, not 6,100: the same
  site and command); the builders assigned then differ and the stream drifts (2,020 → 1,716 commands). Bisected: the
  other T15 rules leave the line unchanged; first_loop and skirmish lines are identical. Undo: revert the first look.
- **T15: the start scan stays on the server thread** (0.5 s at 1,024², 2.5 s at 2,048², once per skirmish start).
  Undo: a worker future if 2,048² areas become common.
- **trial implementer (claude sonnet-5-5 medium): pass after two rounds** — T15 (round 1 found savanna's stall and
  the wood-scarce fixtures; the review found 5 majors: tree columns counted as non-land, flat-over-wood ranking, an
  exemption without proof, a buried spread-3 wall, a doubled decode; all fixed with tests).
- **T13: the damage rule holds in every match, arenas too:** a player not seated in the match no longer hurts its
  units or crushes its buildings. `CombatTests` and `FidelityTests` now seat their `FakePlayer`. Undo: gate
  `DamageFilter` on `rt.space().mask() != null`.
- **T13: an explosion with no causing entity still crushes buildings** (a dispenser's TNT, as in BLD-07), like world
  damage to a unit. Undo: treat `NONE` as dropped in open-world matches.
- **T14: a test-only probe seam in `QueriesImpl`** (`watchPlacementProbes`, null by default, read by
  `KernelAccess`): without it only server refusals can be counted, and there are none. Undo: delete it with the test.
- **trial implementer (claude sonnet-5-5 medium): pass ×2** — T13 (found the bucket gap and saw both fixes fail
  first; left the explosion crush, fixed by the orchestrator with a control run), T14 (the table, and the finding that
  wood, not ground, drives the misses).
- **T9: GameTests that wait for pregeneration time out at `PREGEN_TIMEOUT_TICKS` (20,000)**, not 2,000–4,000: the
  GameTest server ticks without pauses while chunk generation runs in real time (kb/minecraft-mod-gametest.md), and
  the restart test ran out in the full suite beside the soak. No check changed; a real stall still fails. Undo: a
  wall-clock wait in the harness.
- **T9: a world export is always an arena package** (`MapPackageLoader.hasTiles`): only packaged resources can be
  open-world maps, so an export missing a tile keeps the loader's "cannot read tile" error (`LobbyMapHeaders`).
- **T9: slice b's review fixes were not re-reviewed.** The reviewer's eleven findings were fixed one by one, and the
  restart GameTest covers the largest. Undo: run a reviewer on T9's two commits.
- **Antigravity's quota ran out mid-session** (Claude models 13:54 UTC, then Gemini 13:18 UTC). T9b's review and its
  fixes went to the Claude roster (`reviewer`, `implementer` on Sonnet) with the same briefs, as t3-orchestrate §3 says.
- **trial reviewer (claude sonnet-5-5 high, after Hydrogen): pass** — T9b: eleven findings, five major, each with a
  failing scenario; arena identity and release order confirmed by reading.
- **trial implementer (claude sonnet-5-5): pass** — T9b review fixes, after a quota cut a Hydrogen run halfway: it
  reconciled the half-done tree, fixed all eleven, and found the store-deletion bug through its own restart test.
- **trial implementer (antigravity gemini-4-hydrogen high): pass ×3** — T6 slice B, T9 slice a, T9 slice b.
- **T6: the second level runs only in a masked space** (spec §1.6 row 12 (c)); the arena keeps one level. §0.2 wins
  over §2.4: a level-2 path of equal cost may take other points and move arena hashes. `ArenaEquivalenceTest` forces
  it on to prove the 1 % bound. Undo: build clusters for every grid, and re-pin the arena hashes.
- **T6: entrances by segment and page-local component, the widened corridor first, legs and unrestricted as
  fallbacks** (§1.6 row 12 (a), (b)). The 1 % bound was kept at every step; the design changed three times against
  it (all portals as entrances: slow; legs alone: up to +17 %). Undo: rewrite row 12 and `Clusters`.
- **T6: the corridor-first cost on long natural requests is left to T16** (§5.2). Undo: in T6, skip the corridor
  when the level-2 chain is long.
- **T6: committed on `verify verifySlow` and JMH, the soak run on the commit afterwards** in its own worktree, so
  T9 goes on meanwhile; arenas build no clusters, so the arena soak cannot see T6. A red soak is fixed before T6's
  slice B lands. Undo: wait for the soak before committing.
- **trial implementer (antigravity gemini-4-hydrogen high): pass ×4** — T6 slice A in four briefs (first design,
  fewer entrances, corridor exactness, review fixes): each brief followed, its measurements reported honestly
  (it flagged the 1 % failures itself instead of moving the bound), no git writes.
- **trial reviewer (antigravity claude-sonnet-5-5 high, after Hydrogen): pass** — T6 slice A: found the real major
  (entrances by global labels made clusters depend on publish order) and the tests that could not fail, and confirmed
  arena identity by reading.
- **T8: the ten L3 map packages are not committed.** The spike writes them too (640 structure files, 38 MB, through
  the unchanged `MapImporter` format), but the repository is 105 MB in all; the class-run fixtures (1.67 MB) are the
  committed source, and the spike regenerates the packages in 35 s. T16, the first L3 user (the forest area), takes
  its package from the spike's output by a build step. Undo: commit `mod/src/gametest/resources/data/strategos/` from
  a spike run.
- **trial implementer (antigravity gemini-4-hydrogen high): fail, then pass** — T8: the first run stopped before any
  edit because the spike dispatch (`SpikeDriver`) was not in Touch; the brief's fault. Since then briefs say "make the
  smallest change and name the file" instead of stopping. The second run passed: the spike ran, all pins, no git writes.
- **T7: a chunk load reconciles by scanning the match's world claims** (`reconcileChunk` filters every claim by
  chunk). It is O(claims) per load for matches without tickets; no such match exists in the mod before T9. Undo: T9
  indexes the claims by chunk when areas bring open-world matches, and T16's chunk counters measure it.
- **T7: `NoChunkLoadTests` uses a ticketless `RegionPolicy` match** (32 × 480) until T9 adds areas; T9 re-points it at
  an area. The reconcile-on-load trigger is "the match holds no tickets", which covers areas without naming them.
- **T7 ran in a T3 worktree beside T6 in the main checkout** (disjoint files), its gate in that worktree.
- **trial implementer (antigravity gemini-4-hydrogen high): fail, then pass** — T7: the first run stopped before any
  edit because `PageJobs` (which owns the capture schedule) was not in its Touch list, and asked; the brief was wrong,
  not the worker. The second run, with the answers, passed: 21 files, the engine names re-verified with file:line,
  no git writes.

- **T5.2: the store is keyed by match id** (`areas/<match id>/`) until T9 brings area ids. Undo: re-key in T9.
- **T5.2: a region whose write failed is rewritten at the next save,** even when unchanged. This is the
  architect's fix to the worker's version, which would have kept a failed region stale until it next changed.
  Undo: drop `failedWrites`.
- **T5.2: `AreaTerrainStore` takes a `Function<Runnable, CompletableFuture<Void>>`, not an executor,** because
  `ModArchitectureTest.THREADS_ONLY_IN_SERVER_JOBS` keeps executors out of `server.persist`. Undo: none needed.
- **trial implementer (antigravity gemini-4-hydrogen high): pass** — T5.2 (the store, about 1,100 lines with tests).
  It followed the design and wrote no git state. The architect added one fix (the failed-write retry).
- **T5.1: `NO_PATH`, not a new `UNREACHABLE`,** for searches that need a summary page's interior (spec §1.6 row 11 a).
  T6's coarse stretches replace it. Undo: add the status and map these cases to it.
- **T5.1: at most 16 evictions a tick (`EVICT_PER_TICK`), and only of pages published at least once** (row 11 b).
  Undo: the constant, and `UNPUBLISHED` in `PageResidency`.
- **T5.1: the summaries stay in the match blob until T5.2** (row 11 c). Undo: T5.2 removes them.
- **T5.1: a large page rebuilt beside a summary page wants that page** and is rebuilt when it returns, because the
  halo needs voxels (row 11 d). Undo: keep edge voxels in the summary.
- **T5.1: the review fixes were not re-reviewed.** The architect read the fix diff: the search guards,
  `SurfaceGrid.neighbour`, and `MatchTerrain`'s arena paths. Undo: a reviewer pass on 45c6b356..this commit.
- **trial implementer (antigravity gemini-4-hydrogen high): pass** — T5.1 slice B (residency, outputs, blob; about
  900 lines). It followed the brief and wrote no git state. The review found one blocker and two majors in it, and
  all were fixed.
- **trial implementer (antigravity gemini-4-hydrogen high): pass** — T5.1 review fixes (8 items, each with a test).
  It reported why `emptyWanted` is per instance: ArchUnit forbids static arrays.
- **trial reviewer (antigravity claude-sonnet-5-5 high, after Hydrogen): pass** — 11 findings on T5.1. The architect
  confirmed the blocker and the arena change in code, and every finding was actionable.
- **T5.1 slice A committed on `verify verifySlow` without `verifySoak`.** The soak (20 AI seeds, about 3 h) passed
  10 of 20 seeds on slice A before the run hit the session's 2-hour background limit and was stopped; slice A changes
  no arena (an arena never evicts; every pin unchanged). The full `verify verifySlow verifySoak` runs once on T5.1's
  last commit (A and B), detached so no limit cuts it. Undo: run the soak on the slice-A commit.
- **trial implementer (antigravity gemini-4-hydrogen high): pass** — T5.1 slice A (grid eviction, `PageSummary`,
  360 lines of production code, 2 test classes): followed the design, no git writes, no files outside the brief;
  summary 557 B (flat) to 1,997 B (busy) in memory.
- **T1: the AI's reading cuts are behaviour-neutral by construction**, each kept to the same answers (ordered
  collections, rule B4). The proof is unchanged hashes and opening balance. Undo: revert the T1 commit.
- **T1: `:core:aiLoadProfile`**, a headless profile of `m_11_ai`, in the core's tests (not a gate). Undo: delete the
  task and the class.
- **T5: split into T5.1 (core) and T5.2 (the store).** An evicted page keeps its edges, and `Portals` and
  `Components` are left frozen (spec §1.6 row 10, option A of the design study). The rejected options were a frozen
  copy without edges (unsound), an empty `SurfacePage` stand-in (larger, and it fails silently), and keeping whole
  pages (3–4 KB each, which defeats eviction). Undo: rewrite §1.6 row 10 and T5.1 before any code lands.
- **trial Plan: pass** — the eviction study read `Portals` and `Components` with exact line references, and it
  found the one interior read (Dijkstra in `Portals.node`).
- **T4: carried floors are absolute** (`base × 16 + floor`): a unit's floor and its waypoints compare across pages
  with no lookup. For an arena they equal today's. Undo: revert T4.
- **T4: one canonical encoding per slice** — a based header with base 0 is refused on decode.
- **trial implementer: pass** — T4 (27 files): followed the design, kept every pin, and flagged the two T9
  leftovers itself.
- **trial implementer: pass** — the headless profiler: moved `M11Scene` to the core testkit and wrote the task; it
  flagged my own uncommitted T2 files instead of touching them.

- **The six M13 cards approved as specified**: the owner's word, 2026-12-06 («принимай все рекомендуемые решения»),
  covering the recommended option as in M11. Undo: cards back to `proposed`, and the spec is reworked.
- **Spec §1.6 rows 1–8** (each row gives its reason). Undo: per row, as §1.6 says; rows 1 and 2 are ADR-0034's
  decisions 3–5.
- **PERF-11's follow-up becomes M13 T1** (the procedure's §7 step 2: a milestone's follow-ups open the next spec).
  Undo: move it out to its own claim.
- **trial api-lookup: pass** — nine engine questions in one request, every answer with file:line (spec §0.4).
- **trial Explore (built-in): pass** — a code survey of eight questions for the spec; every fact used was spot-checked.

## Pitfalls

- None yet.

## Review

- Not yet.
