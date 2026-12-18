# M14 on dev/o-e-lytvynskyi/m14

**Developer:** o-e-lytvynskyi (Claude Code, Opus) · **Branch:** dev/o-e-lytvynskyi/m14 · **Work:** M14 · **Base:** main @ 3b0afa71 · **Claimed:** 2026-12-08 · **Status:** merged 2026-12-11

**Note:** delivered by [PR #83](https://github.com/o-e-lytvynskyi/strategos/pull/83), merged by the owner 2026-12-11 (d71c5681); records folded into worklog.md and STATE.md on 2026-12-18. The owner's word in the developer session, 2026-12-08: «м13 влита, приведи в порядок репо и проект, готовимся брать м14». The claim covers the M14 spec and every M14 task: the 15 cards of [roadmap/M14-expansion.md](../roadmap/M14-expansion.md#cards) (ECO-12, ECO-13, CMB-14, CMB-15, BLD-14, TERR-04, MATCH-10, MATCH-11, MATCH-15, ORD-08, PATH-14, UNIT-08, CIV-03, ART-05, PERF-18) and CIV-02 and ART-04, deferred from M10 to M14. The cards are `proposed`; the spec is written first and proposes their order (and a split, at 106 card-days); the cards become `specified` once the owner approves them. M13's follow-ups the owner accepted on 2026-12-08 (PERF-13's halo strips, the M12 import's per-chunk lighting) are proposed as cards in the spec.

## Now

- **Milestone:** M14 Expansion, handed in 2026-12-11: 28 of 33 tasks (T27–T31 to `m14-civs`, after D-03); spec
  [M14-expansion.md](../milestones/M14-expansion.md), Results §10.
- **In progress:** none — the hand-in pull request waits for review.
- **Last finished task:** T33 · Close (2026-12-11).
- **Next task:** merged 2026-12-11 (PR #83); `m14-civs` once D-03 is answered ("For the owner" 1, 13); the open follow-ups are cards of [M16](../roadmap/M16-hardening.md).
- **Merged from main last:** 11376887 (2026-12-08, the claim PR #81 and the records PR #80); `main` unmoved since.

## Depends on unfinished work

From the assessment before the claim (procedure §2a step 0). Every card's "Depends on" (ECO-16, BLD-08, ECO-05,
MATCH-06, PATH-09, DATA-02, CMB-11, UNIT-10, CMB-04, CMB-09, BLD-13, TERR-01, CMB-10, MATCH-03, FOW-02, ORD-06,
PATH-11, CIV-01, PERF-17) is `done` or `accepted` on `main`; M8 and M10, the milestones M14 follows, are merged.

| Milestone | What this work needs from it | Plan: independent / against a contract / after | `AFTER-M<n>` markers |
|---|---|---|---|
| M15 (`lev1pes`, reserved) | Nothing: M15 follows M14 | Independent; M14 keeps to its cards | none |
| — (owner decision D-03) | CIV-02's theme for the second civilisation, and with it ART-04 | The spec asks it; the other cards go first | none |

## Log

Newest first; one entry per session in the worklog's shape.

### 2026-12-08 — M14 T1 (moves), T2 and T3 started

- **M14 T1 · The big-class splits** — three slices, pure moves; every class under 800 lines: `MatchRegistry` 1,461 →
  561 (+ `MatchCreation` 680, `MatchLifecycleOps` 243, `MatchPersistence` 363), `NetGateway` 887 → 387 (+ `NetIngress`
  384, `NetViews` 334), `MatchState` 876 → 689 (+ four helpers), `MatchSnapshotCodec` 850 → 218 (+ three sections),
  `PathService` 961 → 488 (+ `PathRequests` 508), `HierarchicalSearch` 877 → 670 (+ `CorridorSearch` 334),
  `Clusters` 840 → 377 (+ `ClusterEntrances` 470). `verify` green on each slice (1 min 33 s – 2 min 7 s); hashes,
  journals and goldens unchanged. Two reviews found no behavioural change. Open: `jmhCompare` on a quiet Mac (the
  owner's go). Commits 9d041429, bfec37f5.
- **M14 T2 · PERF-13 · Halo strips** — an evicted page's LARGE summary keeps its own edge as a `HaloStrip` (+120 B a
  flat page, run-length for complex columns); neighbours read it instead of walls, so an eviction rebuilds none. Review
  (Claude Sonnet): no blocker, one major — a footprint changed on an evicted page's edge rebuilt no neighbour, so live
  and restored graphs could diverge; fixed (`summaryFootprintDirs` → neighbours dirty), with `wanted` only for pages
  without a strip, the strip folded into the residency's saved large hashes, and nine new tests. `verify` 2 min 20 s,
  `verifySlow` 17 min 38 s; `RegionFile` format 2. Open: `m_13_open_world_cap` on the quiet Mac.
- **M14 T3 · MAP-08 · Import lit per chunk** — `ChunkSectionWriter` writes whole sections without per-block light
  checks, resets stale light and requests one `lightChunk` a chunk; block-entity and POI cells still go block by block.
  `MapImporter` paces by chunks under the shared writer budget and reports done only when its light work is done;
  `MapImports` holds ref-counted `strategos:map_import` region tickets, and a failing import is logged, reported to
  its command source and dropped without stopping the server tick. `LightBarrier` (the M12 test crutch) is gone.
  Three review rounds (Claude Sonnet): four majors fixed (an exception swallowed in a test observer, tickets, the
  missing `@AfterBatch`, the rethrow from `tick`); criterion 2's bound refined to `2 × sections + 3` (roadmap-changes
  §8). Seven GameTests in `MapImportLightTests` (batch `import_light_writes`); `verify` 1 min 32 s, `verifySlow`
  3 min 20 s.
- **M14 T4 slice b · CMB-15 catapult rules** — `catapult.json` (City, from the arsenal), `CatapultRules` with PACKING
  34, UNPACKED 35, UNPACKING 36 (the countdown in the data words, saved as before), `ATTACK_GROUND` (wire 42, order
  kind 16; the cell is the order's anchor), siege ranged fire on buildings, `TOO_CLOSE`, `DeployStats`. Worker Gemini
  Hydrogen, then Claude Sonnet when Antigravity's quota ran out (marked until 17:12 UTC). Reviews (Claude Sonnet):
  round 1 a blocker (an out-of-range ground cell overwritten by the approach point) and three majors (ground fire never
  ended, tests that could not catch it, no interruption tests); round 2 a major (chained ground orders fired every 20
  ticks, not 60 — kb `rts-sim-combat.md`). All fixed; `CatapultStateTest`, `CatapultInterruptTest`; `verify` 1 min
  39 s. Open: `jmhCompare` on the quiet Mac.
- **M14 T4 slice a · CMB-15 splash** — `Splash` (linear falloff in thousandths, units by `UnitGrid`, buildings by
  footprint, sorted by handle), shot fields saved and hashed only when non-zero; `SplashTest`; `verify` 1 min 46 s.
  Commit 554ae8b9.
- **M14 T5 · CMB-15 · Catapults in game** — `LargeRenderer` picks the ram or the new `CatapultModel` (our own
  cuboids, vanilla textures at run time) by `Body/model`; the arm follows the real deploy state (core `DeployView` on
  `UnitView`, a synched int on the body, 0 for every other body) through the 60-tick pack and unpack; boulder shots
  and impact dust from the splash radius the launch fx now carries; `ATTACK_GROUND` is a core card kind with a
  rebindable key (apostrophe), targeting in `RtsOrders`; a minimum-range refusal is its own reason
  (`BELOW_MIN_RANGE`, wire 21) shown as a `REFUSAL` notice. `ModPayloads.VERSION` 10 → 11. `CatapultTests.volley`
  (approach, unpack phases, splash on enemies, none on its own side), `CatapultDeployViewTest`, `GroundFireCardTest`,
  `CatapultPoseTest`, wire tests. Three rounds (Claude Sonnet): round 1 was confined to mod files by the brief and
  faked the card and the deploy state; round 2 moved both into core; the review found the shared `TOO_CLOSE` reason
  (major) and six minors, all fixed. `verify` 2 min 15 s. Not yet seen in a window: model proportions, the arm, the
  boulder (T32's batch).
- **M14 T6 · BLD-14 · Stone walls** — `stone_wall`, `stone_wall_gate`, `stone_tower` (Town, `Fortification`),
  blueprints and the Roman remap; `WallLine` puts towers at the ends and every 12 blocks from the wall's data
  (`Wall/tower`, `Wall/towerTemplate`; palisades none), reading each piece's base over its whole footprint; the
  Fortification rule (×0.01 after resistances, but siege crush) with the siege bit frozen at release; stone gates of
  iron bars four high, restored from the world alone; the build page pages. Three rounds (Claude Sonnet); the review
  found two majors (bars lost with a runtime or an unloaded chunk; no proof units pass a 2-thick gate) and five
  minors, all fixed. `FortificationTest`, `StoneWallTest`, `StoneGateMovementTest`, `WallLineTest` (lengths 1–120),
  GameTests `StoneWallTests` (terrain, bars, reload, walking through); `verify` 2 min 11 s.
- **M14 T7 · BLD-14 · Wall tops** — a stone piece's `Wall/top` (4) gives infantry a walk over its blocked columns
  (`NavOverlay` tops, `PageBuilder` emits them for infantry only, `MAX_LAYERS` 4 holds); a tower (`Wall/stair`) has a
  real stair, doorway +1 and steps +2 and +3 in its shaft, joined both ways; a stone gate's bars are now 3 layers
  under the cap, so the walk crosses it; pieces on a slope keep no top (`sloped`, saved and hashed only when set);
  eviction spares units on a top; ground code in a gate column never takes the walk over its head (`startNode` with
  the match, `MotionMoves.ground`). Three rounds (Antigravity Hydrogen, after a Claude worker cut off by its quota);
  my own read found the blocks not matching the surfaces (units in the tower's walls, over open gates); the review
  (Claude Sonnet) found one major (the other `startNode` callers resolved a unit in a gate onto the walk) and four
  minors, fixed but the damage-stage gap (a recorded limit). `WallTopPageTest`, `WallTopMovementTest` (a voxel audit
  of all three pieces, the stair both ways, group moves and the stuck ladder in a gate, a sloped round trip),
  `StoneWallTests.unitsWalkOnTop`; `verify` 2 min 26 s, `verifySlow` 17 min, `verifySoak` 1 h 16 min. `jmhCompare`
  waits for the quiet Mac.
- **M14 T8 · ORD-08 · Staggered and flank** — `FormationShape` STAGGERED (2) and FLANK (3), codes explicit, BOX and
  LINE byte-identical; STAGGERED two ranks offset half a slot and re-centred; FLANK LINE's three ranks with the outer
  quarter refused at 45°, its crossing margin a slot wider; the two buttons in the card's top row where free, keys
  Shift+M and Shift+U. One round (Antigravity Hydrogen); my read moved the buttons off ability cells (abilities first);
  the review (Claude Sonnet) found no blocker, four minors (an O(n²) gap on every member loss, an off-centre stagger,
  the √2 rank depth unrecorded, the redundant margin), the first two fixed, the rest recorded. `FormationSlotTest`
  (three-class mixes, the centring), `FormationTests.staggered`, `.flank`; `verify` 2 min 21 s, `verifySlow` 18 min. ORD-08 done.
- **M14 T9 · CMB-14 · Auras** — `content.AuraDef` (a template's `Auras`: radius, period 20, classes, own or allied,
  modifiers; linted), `sim.aura.AuraSystem` in UNIT_AI evaluating each emitter on its own tick of the period, the
  sorted set in range diffed against the last one, personal modifiers added and removed only for the changes; a
  source per aura so it never stacks with itself, a cover count per (unit, aura); an emitter's death releases at once;
  garrisoned units neither emit nor are covered; `AuraStore` saved and hashed only when non-empty; no allocation in
  steady state. Two rounds (Antigravity Hydrogen); the review (Claude Sonnet) found one major (`Arrays.sort`
  allocating past 44 targets) and four minors, all fixed. `AuraTest` (13, an allocation pin of 121 targets at 0 B),
  `AuraLintTest` (31); `verify` 1 min 56 s. `jmhCompare` waits for the quiet Mac.
- **M14 T10 · CMB-14 · Heroes** — `sim.hero.HeroRoster` (the living hero and those used, saved and hashed only when
  non-empty, validated at restore); `TrainRules` refuses `HERO_ALIVE`, `HERO_USED`, `HERO_QUEUED`; three City-gated
  heroes at the civic centre with their auras and abilities, a golden trim; the `commanderHero` option starts each
  faction with its first hero (its `V` view deferred, §1.6 row 22); aura work skipped while no emitter lives.
  Two rounds (Antigravity Hydrogen); the review (Claude Sonnet) found no rule bug, three majors (a flaky L1
  allocation check, records, a perf scene that could pass with no aura) and six minors, all fixed: the allocation
  check moved to `AuraBench` under `jmhCompare`'s allocation gate, and the JMH inventory caught up (34 methods: M13's
  `BorderBench`, `OpenWorldPathBench` were missing). `HeroRosterTest`, `HeroTests.auraInGame`, `AuraTest`;
  `verify` 2 min 7 s, `:core:openingBalance` 1,400 matches. `perftests.m_14_auras` written, runs on the quiet Mac.
- **Quiet-Mac batch** (the owner's go, 2026-12-09) — `main` 11376887 and this branch, back to back with nothing else
  running. JMH: `main` 34 rows, the branch 36; `jmhCompare` clean (no regression over 15 %, no hot-path allocation)
  once `AuraBench.steadyState121`'s set-up check counted the hero itself (122 covered, a bench bug, re-run alone).
  `m_13_open_world` A p99 6.41 ms, C p95 8.57; `m_13_open_world_cap` A p99 8.65 ms (10.41 in M13), C p95 11.14;
  `m_14_auras` A p99 5.66 ms; foreign load 3.3–3.8 % of 7.5 %. `m_11_ai` on `main`: the first run INVALID (preflight
  foreign load 18 %), the second valid (2.1 %) and passing — AI phase p95 1.94 ms of 2.5, A p50 1.65 / p99 8.97 ms,
  C p95 9.11 ms. The JMH baseline re-taken ("Decisions taken"). T1, T2, T4, T7, T9, T10 done; CMB-14, CMB-15, BLD-14,
  PERF-13 `done`.
- **M14 T11 · MATCH-10 · Victory modes, wonder and regicide** — `shared.Victory`, one value over a 5-bit mask for
  `PlayRules` and `FullSetup` (legacy single values byte-identical; combinations `+`-joined in saves and journals,
  `0x80 | mask` on the setup wire); `rules/victory.json` (wonder and relic hold 12,000 ticks, 5 relics);
  `sim.victory.VictoryState` countdowns, saved and hashed only when present, `match_event` start and cancel, a join
  replay, `HudBanners` with mm:ss; the City wonder (13 × 12 × 13, 629 blocks); regicide on the T10 hero spawn, the
  hero undeletable. Three rounds (Antigravity Hydrogen: a cut-off first worker, then two); two reviews (Claude Sonnet):
  a major (a dead regicide hero's handle broke the next restore) and eleven minors, then nine minors, of which the
  orchestrator fixed six itself (a CIVIC_CENTRE+REGICIDE early defeat, a wonder-only scan never stopping after a
  resignation, a scenario's unknown victory id now refused at load, a duplicated GameTest set-up, four untested
  branches in the new `VictoryEdgesTest`). `QueriesImpl` 817 → 781 lines (`PlacementQueries`, a pure move).
  `VictoryModesTest` (12), `VictoryEdgesTest` (4), `CountdownTests.everyPlayerSees`; `verify` 2 min 5 s, `verifySlow`
  16 min 51 s.
- **Routing:** Antigravity's quota ran out on 2026-12-09 (reset in about 100 hours, `t3_limits.py exhausted
  antigravity --hours 100`, until 2026-12-13); workers go to the Claude roster until then.
- **Routing, a temporary rule for this session** (the owner, 2026-12-09): implementers go to DeepSeek V4.1 Flash on
  Packet.ai (T3 provider `pi_packet`, model `packet/deepseek-ai-deepseek-v4-1-flash-1017`), a demo trial over 5–10
  real tasks starting with T13 round 3 (`pi_packet` answered 502 three times; the same model runs through the
  `opencode` provider, variant high, which the trial uses from T14 slice A on); if it passes it stays the implementer to the end of M14, else back to Claude
  Sonnet. DeepSeek gets small, short tasks only (a review round's fixes, one finding, missing tests, a slice of a few
  files); a whole task of 900–1,200 lines is split into such slices, or goes to Claude Sonnet when it cannot be
  split. Reviewers stay Claude Sonnet, for an independent read. The trial lines are in "Decisions taken".
- **M14 T12 · MATCH-10 · Relics** — `RelicStore` (ground, carried, held; saved and hashed only once a relic exists),
  `Relics` (pick-up within 2.5 columns and 1.5 blocks, drop on the column's floor, deposit into an own building, kept
  through capture, dropped and lowered when a building falls), `RelicPlacement` (authored `relic` objects or seeded
  draws on reachable land, never faulting the start), the `PICK_UP` order (kind 17, wire 43, Shift+P, the nearest
  infantry), `SpawnRelics` (wire 44, the last start command), the relic countdown, `relic_state` to every player and
  `RelicRenderer`. Four rounds by Claude Sonnet (Antigravity's quota out until 2026-12-13), three reviews: round 1's
  ten findings (a mid-walk restore left unasserted, a start fault on small maps, the real start untested, records),
  round 2's five (a relic left floating when its wall fell, a client import of `sim`, a scan per placement cell, a
  scenario's relics silently off, treasure columns), round 3's re-sequencing that broke lobby replies (undone: the
  refusal lets a start `RuleChange` through). Gates: `verify` green 1 min 24 s, `verifySlow` green 16 min 57 s.
- **M14 T13 · MATCH-15 · Sacred sites** — `sacred_site` map objects and seeded sites (with the new SITES victory),
  built at the start by the admin `SpawnSites` (wire 45) through the block writer: a 3 × 3 iron pad, a beacon and the
  claimed cell above it, protected (no block above, no beacon menu); `SiteStore` (saved and hashed only once a site
  exists); presence capture in `CaptureSystem` (6 blocks, allies one side, 2 points a second to 40); 1 iron per 40
  ticks through Treasury's `sited` flow; hold-to-win 6,000 ticks; the owner's stained glass by a COSMETIC
  `WorldEffect` (`core.shared.FactionDyes`); `proving_ground_sites` (four sites); `StartupPopulation` takes the start's
  population out of `MatchRuntime` (852 → 698 lines). Three rounds by Claude Sonnet (DeepSeek's two tries on round 3
  hit Packet.ai's 502), two reviews (round 1: no major; round 2: the protection untested, a world-claims rebuild every
  second in matches without sites). One run of `nettests.acknowledging_viewer_tracks_view` timed out at 600 ticks in
  round 1 and passed on the rerun (no match, no site code on its path); it is watched. Gates: `verify` green 1 min 22 s, `verifySlow` green 16 min 35 s.
- **M14 T14 slice A · TERR-04 · Gaia's capture slot** — `CaptureStore` gains Gaia's slot (index `factions`): a row
  widens to it only while Gaia holds points and narrows back, so a capture without Gaia saves and hashes as before
  (pinned by a literal save list and HEAD's hash); `addPoints` moves points from the owner (at most what it holds) to
  a player or to Gaia, opening an entry with the owner at the total; `BuildingLife.transfer` and `Production` accept a
  Gaia owner (no housing, no queue, the queue's population given back). DeepSeek V4.1 Flash (via OpenCode) in two
  rounds, two Claude reviews; the orchestrator fixed the last four findings (points created on a player's gain,
  Gaia credited more than the owner lost, a vacuous assertion, a decay test that proved nothing). Gates: `verify`
  green 2 min 11 s; `verifySlow` green 17 min 18 s before those four fixes (tests and `addPoints` only). Commit
  6ab481e4.
- **M14 T14 slice B · TERR-04 · Territory decay** — `sim.territory.Decay` after `TerritorySystem`, once a second in
  handle order: a complete capturable building off its side's connected land (its anchor tile; an ally's connected
  land counts) moves its rate (`rules/territory.json`: 1 %, 50 % slower per garrisoned unit to 90 %; a template's
  `Capturable/decayRate` or `garrisonSlow` replaces it) of points to the tile's owner, or to Gaia, and its owner's
  regeneration waits while the ground takes points; at zero it changes hands; back on connected land it heals. A
  per-pass cache of each side's rooted land; a Gaia building takes no capture, fires no arrows. Nothing new saved.
  DeepSeek V4.1 Flash (via OpenCode) in three rounds, three Claude reviews; the orchestrator made the last fixes (the
  capture second's land check scanned the grid each time, a static test counter, two wrong numbers). Gates:
  `:core:openingBalance` every criterion holds (12 min 28 s), `verifySlow` green 16 min 38 s on round 3, `verify`
  green 2 min 6 s on the final tree.
- **M14 T14 slice C · TERR-04 · Decay in game** — `DecayTests.inGame` (slow batch: about 2,000 ticks at the data's
  1 %): a barracks off its side's connected land decays to Gaia in a real match, its share growing each second and
  the hand-over within a second of the data's time; Gaia's share of the capture bar is grey (`HudTheme.dimText`).
  DeepSeek did the bar and left the game test red; Claude Sonnet wrote the game test. `MatchCreation` no longer
  overwrites the options' territory rules with the data pack's (as victory rules). TERR-04 `done`. Gates: `verify`
  green 1 min 26 s, `verifySlow` green 16 min 39 s (49 slow game tests, `decaytests` among them).
- **Routing:** the DeepSeek trial ended after three tasks (see "Decisions taken"); implementers are Claude Sonnet
  again from T15 on.
- **M14 T15 · ECO-12 · Corrals** — `corral` (Village, on the worker's list, a 7×3×7 fenced pen) trains sheep and
  pigs at population 0; a trained animal steps out as Gaia's, clamped to `MatchBounds`, with its meat node, and
  `HerdStore` (saved and hashed only once a herd exists) records its herd owner. Only the owner's units slaughter or
  gather a live herd animal — `GatherRule`, `AttackRule`'s slaughter branch, `Gathering.usable`, a node rally, and the
  AI through a `NodeView.herd` column — its carcass is anyone's; horsemen gather `food/meat` at 3. Animals ignore
  rallies (their meat node does not move). `NodeStore.setUnit` touches the node's stamp, so the AI's cached view
  follows the animal (a restored run saw a fresher view than a continuous one). `BaseManager` 801 → 779 lines
  (`NodeEligibility`, a pure move). Claude Sonnet in three rounds, one Claude review (the stale view, the line limit,
  the node rally, the rallied animal leaving its node, weak test controls). `CorralTest` (L1), `RivalHerdTest` (L1),
  `CorralTests.animalsStayInArea` (L3). Gates: `verify` green 1 min 52 s, `verifySlow` green 17 min 9 s (49 slow game
  tests), `:core:openingBalance` every criterion holds (12 min 43 s).
- **M14 T16 · ECO-13 · Markets and barter** — `market` (Town) with its `Market` data; `MarketBook` (each faction's
  prices, saved and hashed only after a first deal); `BARTER` (wire 46) paying `floor(100 · sell / buy)` less 10 % per
  lot and moving the prices ±20, recovering 10 per 200 ticks; `Treasury` `traded` and `bartered` in/out blocks; prices
  to the client in `FactionState`; a market card with sell and buy rows. Hostile market data is clamped (a fee over
  1,000 would have made a payout negative and failed the tick). Claude Sonnet in two rounds, one Claude review (the
  data clamp, a wire test passing on zero bytes, the lost market, Shift with under 500 in stock, a duplicated
  formula). `BarterTest`, `BarterCardTest`, `BarterWireTest`. Gate: `verify` green 2 min 11 s. ECO-13 `in_progress`.
- **M14 T17 · ECO-13 · Traders** — `trader` trained at the market; `TRADE` (wire 47, with a queue mode) sends it
  between its home and a far own or allied market at least 32 blocks off; `Trading` (unit state 37) banks
  `round(g · d² / 1000)` iron per arrival (+25 % allied) into `traded`, cargo kept only in `TradeRoutes` (saved and
  hashed only while a route exists); a destroyed market ends its routes at once; a hit trader flees and starts again
  empty. A right-click on a friendly market trades for the traders and gives the rest their usual order. Claude Sonnet
  in two rounds, one Claude review (an unloadable save a few ticks after a market's death, `PlaySnapshot` 814 lines,
  a mixed selection losing its repair order, weak L3 asserts). `TradeGainTest`, `TradeWireTest`, `TradeOrdersTest`,
  `TradeTests.tradersRunUnattended` (default batch). ECO-13 `done`. Gates: `verify` green 2 min 15 s, `verifySlow`
  green 16 min 39 s (49 slow game tests).
- **M14 T18 slice A · MATCH-11 · Relations** — open diplomacy: the `diplomacy` setup option, the stance matrix
  (saved and hashed only in open matches), `hostile` in every caller that meant it (about twenty), `SET_RELATION`
  (wire 48), `NOT_HOSTILE`, the client's `neutralMask`. Claude Sonnet in two rounds, one Claude review (a save that
  could not load after an alliance ended with units garrisoned across it, coalition wins among factions at war with
  each other, stray damage to neutrals, queued attacks surviving a ceasefire, the AI's teams-only hostility, a hidden
  setup toggle on short screens, sites and decay with neutrals). Gate: `verify` green 1 min 26 s; `verifySlow` and
  `:core:openingBalance` run at T18's close.
- **M14 T18 slice B · MATCH-11 · Tribute and the diplomacy panel** — `TRIBUTE` (wire 49) moving whole units with
  no fee, `Treasury`'s tribute blocks, `PlayerAuthority`'s open flag and own stances (locked bytes unchanged), the
  diplomacy panel on Shift+T, news lines for relations, tributes and refusals. Claude Sonnet in three rounds (the
  client could not tell a locked match; then the review's minors: the widest locked authority's pin, a panel off a
  320×240 screen, a silent refused tribute, an unbounded varint read), one Claude review. Gates: `verifySlow` green
  16 min 50 s (49 slow game tests) and `:core:openingBalance` every criterion holds (12 min 55 s) on round 2's tree;
  `verify` green on the final tree (round 3 touched only the client panel, the news feed, a wire read and tests).
- **M14 T19 · MATCH-11 · Shared vision by technology** — the `sharedVision` setup option (`techVision` in
  `PlayRules`, hashed only when on), `cartography` at the market, `SharedSight` gating the team projection, building
  memories and the client's territory on the pair's research. Claude Sonnet in two rounds, one Claude review (an
  unhashed-option gap in the tests, no save/replay test, hand-stamped vision in the memory test, an ally's territory
  unmasked before the tech). `SharedVisionTest`, `TechVisionMemoryTest`, `TechVisionSetupTest`,
  `AlliedTerritoryFogTest`, `SharedVisionTests.onlyAfterTechnology` (L3). MATCH-11 `done`. Gates: `verify` green,
  `verifySlow` green 17 min (49 slow game tests).
- **M14 T20 slice A · PATH-14 · The water grid** — `MobilityClass.NAVAL`, `WaterCells`, `PageBuilder`'s water mode,
  `WaterNavigation` (lazy, skipping while no ship lives, evicting with open-world pages), `Surface.SHORE` 6. Claude
  Sonnet in two rounds, one Claude review (evicted pages kept in the water grid, SHORE sharing DOOR's value and cost,
  every page edge marked SHORE outside the navigation, republishing with no ship, untested request routing). Gate:
  `verify` green 2 min 9 s.
- **M14 T20 slice B · PATH-14 · Water summaries** — an open-world match whose content has a naval template keeps an
  evicted page's water grid as a NAVAL summary (about 20 µs a page), `AreaTerrainStore` format 3 only for regions
  holding one (format 2 byte for byte otherwise), the snapshot's optional `waterHashes` so a missing or stale slot is
  regenerated on restore. Claude Sonnet in three rounds (no summary for pages evicted before the first ship; then the
  review's restore hole, a vacuous cost bound, a tautological identity test, no independent format-2 pin), one Claude
  review. `AreaTerrainStoreTest.measureStoreAt4096ResidentAnd1024SummaryPages` (a timing check on dry content) failed
  once in a worker's `verify` and passed on the next: watched, not marked flaky. Gates: `verify` green 2 min 1 s,
  `verifySlow` green 16 min 53 s (49 slow game tests), `verifySoak` green 1 h 11 min; `jmhCompare` waits for the
  owner's quiet-Mac go ("For the owner" 6).
- **M14 T21 · PATH-14 · Landings and the lake map** — `Landings.nearest`, `Placement/shore`, the dock checks in
  `MapChecker` and `GeneratedMapChecker`, `strategos:lakeside` generated by mapgen and shipped (`mod/build.gradle`'s
  map lists gained it, by the orchestrator), the map chosen in the setup screen and by `observe`. Claude Sonnet in
  three rounds (the build file's map lists, the demo's command and the setup screen; then the review's minors and one
  regression: the setup screen had lost typed map ids), one Claude review. PATH-14 `done`. Gates: `verify` green
  1 min 26 s; `NavalPathTests` run alone in the slow batch (498 ticks); the full `verifySlow` at T23.
- **M14 T22 · UNIT-08 · Ships, docks and fishing** — slice A (core): the dock, `fishing_boat`, FISH shoals from
  `shoal_<n>` through `SPAWN_SHOALS` (wire 50), boats spawning at the dock's water door and returning by water, the
  soft migration of open-world saves without water summaries, and the pre-existing paced-rebuild restore hole fixed
  (`pendingRebuild`); slice B (mod): `unit_ship` (one type, 3 × 1.5), `ShipRenderer`, shoal pickles as world claims
  repaired by `WorldReconciler`, `ClientPlacement`'s shore rule on the same `WaterCells` code as the server, feed
  lines for placement refusals. Claude Sonnet, slice A in two rounds and slice B in three, two Claude reviews (slice
  A: old saves re-capturing every page, the restore hole, an unbounded dock search; slice B: shoals outside the world
  claims, a pickle floating past the band floor, a parity test of a copy, an uncached water scan). Gates: `verify`
  green 1 min 26 s; the naval and fishing game tests through the slow filter (4 passed); the full `verifySlow` at
  T23.
- **M14 · the restore holes of pending footprints and terrain edits** (before T23) — a footprint change (block,
  release, raised or lowered top) or a voxel edit made between two paced rebuilds is in the overlay or `TerrainEdits`
  at once but in its page's surfaces only at the next rebuild; a restore built the pages with it, so a path planned in
  between differed (a straight line live, a detour after a reload). The snapshot now keeps them (`pendingFootprints`,
  `pendingEdits`, optional, written only when non-empty), and a restore builds the pages without them, publishes, and
  makes them again; the saved lists are range-checked. Claude Sonnet in three rounds, one Claude review (an
  unconditional release log, tests not proving the window existed, an evicted top on a full column, unchecked lists,
  a blanket NullAway suppression, large units and ships, a page not rebuilt saving all its edits as pending the
  second time). `PendingRebuildRestoreTest` covers gaps 0–6, snapshot offsets 0–5, three tops on one column, a house
  on a page edge with a horseman and a fishing boat alive, and save → restore → save with a page's slice missing,
  the hash compared every tick; the house and edit tests fail with the fix disabled. Gate: `verify` green 1 min 53 s.
- **M14 T23 · UNIT-08 · Warships and transports** — slice A (core): `warship` and `transport` at the dock, cargo as
  garrison rows keyed by the hull (no `CarrierStore` class), `LOAD` (wire 51) and `UNLOAD` (wire 52), a sunk transport
  killing its cargo; slice B (client and mod): load and unload by right-click and the card's button, `n / 10 aboard`
  from a fifth `unit_detail` trailer sent only for hulls, refusal lines for the carrier commands only, the transport
  and warship hulls, `TransportTests.tenAcross` (L3), ADR-0035 Accepted. Claude Sonnet, each slice in two rounds, two
  Claude reviews (slice A: units waiting forever for a re-ordered hull, a deletion counted as losses and a hero lost
  aboard, a silent failed unload, boarding through a wall, unchecked hull rows on restore; slice B: refusal lines
  about transports on every command, catapults sent to board, lava taken for land, an unbounded cargo varint,
  `QueriesImpl` at 799 lines, tautological L3 checks). UNIT-08 `done`. Gates: `verify` green; `verify verifySlow` on
  slice B before its review fixes: 411 game tests and all 54 slow tests passed (T21–T23's included); after them the
  transport, fishing and naval suites through the slow filter (5 passed).
- **M14 T24 · PERF-18 · Dry run and fixes** — T25's scene built here so T25 is only the measurement: `M14Scene`
  (catapult splash into waves, two fishing boats, two transports shuttling, two warships duelling, six traders, the
  hero in a fight, a pier built and demolished so the water grid works inside the window), `M14Perf` with
  `m_14_expansion` (A, C, D, E) and `_stress` (C p95 ≤ 50 ms), `splash`/`naval`/`trade` timers, given-up orders
  counted per template. The dry run found one scene bug (the hero and guards standing among oaks gave up about 200
  orders; moved); the 34–49 left are crowded melee at the batteries, and `noElementGivesUpItsOrders` guards every
  other element. Dry runs unjudged on a loaded Mac: C p95 8.1 ms (stress 10.2 ms), D p99 0.17 ms, naval max 2.8 ms.
  Claude Sonnet in two rounds, one Claude review (D not gated for ship pathing, a naval row always zero, undiagnosed
  give-ups, weak scene tests). Gates: `verify` green; `M14SceneTest` (11, slow tag) green.
- **M14 T26 · The lobby's civilisation** — the lobby picks M10's `CivId` per seat (on the existing
  `SkirmishSetup.civs`, no wire change), `CivDef.art` (palette, skins, banner; the default civilisation Roman) read by
  the renderer, the material lookup, the lint and the launch plan; M7's seat look kept for the default civilisation
  until T27. Claude Sonnet in one round; read by the orchestrator (no wire, hash or golden change; the review
  checkpoint is Part E's). Gates: `verify` green 1 min 44 s; the lobby goldens in T32.
- **M14 T32 · The windows** — `m14_goldens` (`m14_countdown`, `m14_sacred_site`, each with a `_2` frame) and the
  seven `m14` demo chapters (lakeside boats, transport and warships; the wonder countdown; markets, traders, barter
  and a corral; catapults and splash; walls with a gate and units on the top; the hero's aura; a sacred site), each
  with its own check, `M14ChaptersTest` and `M14GoldensScenarioTest` at L1. Claude Sonnet in one round, the windows
  run by the orchestrator in one batch: the goldens three times — the countdown frames agree within the threshold
  (24 quiet pixels), the sacred site's frames differ only in the beacon beam's column (animated), masked in
  `goldens.json`; the frames looked at and proposed under `goldens-proposed/macos/m14_goldens/` for the owner; the
  demo `m14` passed, 7 shown, 0 failed, in about 5 minutes. Seen in its log: 65 `STUCK` notices of five squad units
  while boarding in the lakeside chapter (the chapter's landing check still passed) — left for the Part D review.
  Gates: `verify` green. ART-04/05's goldens follow with Part E.
- **M14 · the part checkpoints (spec §1.2), Parts 0–D** — three Claude reviews over the parts' commit ranges
  (0 + A: 19184243..9654ace7; B + C: 9654ace7..4b7d0db6; D: 4b7d0db6..b3079066). Verdicts: Part 0 pass; Parts A, B,
  C and D pass with fixes. Fixed in code: a `STUCK` notice and a GIVE_UP count were sent before the unit's own handler
  decided, so units waiting for a sailing hull were told their order failed (the 65 notices of T32's demo) — now
  only an order finished as failed tells; a transport's unload note outliving its cargo; released cargo dropping
  the orders queued behind its boarding order; a javadoc's reject code. Fixed in the records: the victory mask's
  width, §1.6 row 10 as built, the ORD-08 test names, an "As built (T1)" line, the plan text of T23's transport, the
  gate's three layers of bars, four kb entries (T14, T15, T17, T18), the pitfalls list. Recorded, not fixed: an
  enemy can climb a wall through a tower's open doorway ("For the owner" 11); `FormationLayout`'s flank clearance is
  quadratic per rank (harmless for squads); `StrategyScript` stays over 800 lines (M15 health). New tests:
  `CarrierPartFixTest` (5, each failing on the old behaviour). Gates: `verify verifySlow` green in 16 min 59 s —
  411 game tests and all 54 slow tests passed (the retry self-test fails its first attempt by design).
- **M14 T33 · Close** — §8's checklist, Results §10 (what was built, numbers, deviations, follow-ups, planned
  against actual), §5's measurements, the health check (the `AFTER-M6` marker resolved; the classes over or near
  800 lines for M15's first task), "For the owner" with the demo. Gates at 99c00060: `verify` green, `verifySlow
  verifySoak` green in 1 h 15 min (all 54 slow game tests, the soak). Handed in.
- **M14 T25 · PERF-18 · The expansion perf gate** (the owner's quiet-Mac go, 2026-12-11) — 26a8d18e alone in
  `:mod:runGameTestPerfLong` (24 min 43 s): `m_14_expansion` (406 units, 18,000 ticks) A p50 0.90 / p99 2.40 ms,
  C p95 7.38 ms, D p99 0.10 ms, E 2.7 kB/s, splash p99 18 µs, naval max 2.47 ms, trade p99 27 µs, foreign load 3.9 %;
  the stress pass (990 units) C p95 9.45 ms of 50. PERF-18 `done`. The batch's `jmhCompare` (T20's) failed
  `ShotBench.volley60` (miss 1.12 → 2.31 µs, collateral 7.97 → 9.53): the shot's candidate query took its radius
  from every unit template, so the hulls' 1.5 (T23) widened every arrow's query with no ship alive; now a naval
  template counts only while a ship lives, as the large class did (the hit chosen is the same). The re-run's `jmhCompare`
  is green: 36 rows, the worst `SpatialBench.rebuild1000` +11.6 %, `ShotBench.volley60` miss +3.9 %, collateral
  +2.9 %. T20's open `jmhCompare` is closed with it.
- **M14 · the post-D checkpoint** (T26, T32, the checkpoint fixes; b3079066..26a8d18e) — one Claude review: pass
  with five minors. Fixed: `Carriers.reseed` missed a hull at its shore with cargo still aboard (a restore then told
  no `stranded` notice where the live match did; `CarrierPartFixTest` +1), `Stuck.giveUp` refuses to run inside a
  bus dispatch (its notice would be lost). Recorded ("Decisions taken"): kept give-ups not counted, a pack's
  `default.json` without `art`, a scenario slot's civilisation. Also: §2.15's text on which code reads the art, the
  `AFTER-M6` marker in `MatchLobby` (resolved), a stray blank line.

### 2026-12-08 — M14 spec

- **The spec** ([M14-expansion.md](../milestones/M14-expansion.md)): 33 tasks in five parts (health, siege, heroes
  and victories, economy and politics, naval with the perf gate, civilisations) and a close; 20 rows of §1.6;
  [ADR-0035](../adr/0035-naval-mobility-and-ship-bodies.md) Proposed (naval mobility, ship bodies, carriers). Thirteen
  cards and the new MAP-08 `specified`; the civilisation cards wait for "For the owner" 1. Code seams mapped by three
  research workers and the engine names by `api-lookup` (trials in "Decisions taken").
- **Next:** T1.

### 2026-12-08 — M14 claim

- **Claim** on the owner's word; base `main` @ 3b0afa71 (M13 merged).
- **Next:** the claim's merge, then the spec.

## For the owner

1. **D-03 and civilisations 3 and 4 (Part E, T27–T31).** AGENTS.md keeps this for you; nothing else waits for it.
   Recommended, in D-03's own line («antiquity, Romans and Gauls»):
   - civilisation 2: **Gauls** — cheap, fast-building infantry, a strong early raid, weaker walls;
   - civilisation 3: **Carthaginians** — trade and ships (M14's markets and docks), mercenaries;
   - civilisation 4: **Hellenes** — a phalanx (heavy infantry in formation), heroes and stone walls.

   Each gets its distinct rules through `RuleCatalogue` (M10's foundation). No answer came by the end of Part D, so
   M14 is handed in without Part E, which becomes the claim `m14-civs` (item 13, "Decisions taken").
2. **Veto window on the M14 design** ([spec §1.6](../milestones/M14-expansion.md#16-differences-resolved)). Above all
   rows 6–14: the rules of heroes (one alive, each once), the victory modes and their timers, decay to gaia on neutral
   tiles, the trade formula and barter prices, neutral relations requiring a declaration of war, shared vision kept at
   the start by default. Work goes on as recommended.
3. **Proposal: an M15 card for the AI playing M14's mechanics** (catapults, walls, trade, corrals, ships, heroes,
   relics, sites). No M14 card asks for it (spec §1.5); without it the computer will not use them.
4. **Quiet-Mac runs.** The batch of 2026-12-09 is done (log): T1, T2, T4, T7, T9, T10 closed, PERF-13 `done`, the JMH
   baseline re-taken from `main`. For `main`'s records (STATE item 41): a fresh `m_11_ai` on `main` 11376887 passes
   the re-based PERF-11 bound — AI phase p95 1.94 ms of 2.5, A p99 8.97 of 10 ms, C p95 9.11 of 23 ms, foreign load
   2.1 % — so PERF-11 can be closed there (the card is not M14's). T25's scene ran in the second batch (item 7).
5. **Veto: the commander-hero option ships without its `V` view** (spec §1.6 row 22): the start with a hero works;
   binding the first-person view to a unit's body is a mechanism of its own, proposed for after M14.
6. **Done: T20's `jmhCompare`** — in the quiet-Mac batch of 2026-12-11 (item 7).
7. **Done: the quiet-Mac batch of 2026-12-11** (your go). PERF-18 `done`: `m_14_expansion` A p99 2.40 ms, C p95
   7.38 ms, D p99 0.10 ms; the stress pass C p95 9.45 ms of 50. `jmhCompare` first failed `ShotBench` (ship
   templates widened every arrow's query, fixed in 99c00060), then passed on a re-run (worst +11.6 %).
8. **CI time.** The two M14 scenes add about 23–24 minutes to `perf.yml`'s perfLong half (a 180-minute job); the
   workflow is unchanged (not a developer's file to tune). Shorten them there with `-Pm14.ticks`/`-Pm14.stressTicks`
   if the job runs out.
9. **Dependabot.** GitHub reports 36 vulnerable dependencies on `main` (1 critical, 16 high); not looked at in this
   session — a dependency decision.
10. **Goldens to approve: `m14_goldens` on macOS** (`mod/src/devtools/goldens-proposed/macos/m14_goldens/`): the
   wonder countdown banner seen by both players, and a captured sacred site (glass in the capturer's colour; the
   beam's column is masked because it animates). On a yes they move to `goldens/` (devtools README).
11. **Veto or M15 card: wall towers let enemies onto the wall.** A tower's stair is open to every faction, so an
   enemy can enter an open doorway, climb to the walk and drop inside (BLD-14 asks walls to resist all but siege).
   Gates are closed per faction; a tower doorway needs the same per-faction check through path search and motion.
   Recommended: an M15 card for it; until then a wall's towers are its weak points.
12. **The demo** (spec [§1.3](../milestones/M14-expansion.md#13-demo-script-l7-the-owner)):
   - the chapters: `./gradlew :mod:runScenario -Pscenario=demo -Pdemo=m14 -Pscenario.timeoutSeconds=1200` (about
     5 minutes: lakeside boats, a transport and warships; the wonder countdown; markets, traders, barter and a
     corral; catapults and splash; a wall with a gate and units on its top; the hero's aura; a sacred site);
   - by hand: `scripts/playtest.sh`, then `/strategos skirmish strategos:lakeside observe seed=14` (two computers on
     the lake), and a skirmish from the menu with the victory set to Wonder, then the steps of §1.3.
13. **`m14-civs`** (Part E: CIV-02, ART-04, CIV-03, ART-05, QA-16's matrix) is ready to claim once you answer item 1
   (D-03); the recommendation stands there.

## Decisions taken

- 2026-12-11 · Part E: D-03 has no answer at the end of Part D, so M14 is handed in without T27–T31 and their cards
  (CIV-02, ART-04, CIV-03, ART-05 and QA-16's four-civilisation matrix), which become the claim `m14-civs` once D-03
  is answered (spec §1.2). T26 stays in M14. Undo: build T27–T31 on this branch before the hand-in.
- 2026-12-11 · the post-D checkpoint (T26, T32, the checkpoint fixes): `ladderRungs()[GIVE_UP]` counts orders failed
  by the ladder, not deliveries a handler kept its order through, so the crowd soak's zero-give-up check covers move
  orders, not followers, guards or patrol legs (kb `rts-sim-ladder.md`). Undo: a second counter for kept deliveries.
- 2026-12-11 · the post-D checkpoint: a pack that overrides `default.json` without `art` decodes as plain art, no
  longer equals the implied default civilisation, and so sends `$civs` and changes its set hash; the shipped jar is
  unchanged. Accepted: a pack overriding the default civilisation already changes it. Undo: compare the implied
  civilisation ignoring `art`.
- 2026-12-11 · the post-D checkpoint: a scenario slot with a non-default civilisation and a lobby with no `civs`
  draws that civilisation's palette while the lobby button shows the default; no shipped scenario sets one, so it is
  a follow-up (spec §10.4), not fixed. Undo: n/a.
- 2026-12-10 · part checkpoints: a stuck give-up tells the player (`STUCK` notice, GIVE_UP count) only when the
  order really finishes as failed; a handler that keeps the order (a unit waiting for its hull, a patrol skipping a
  leg, a follow, a guard halting, a breach) sends neither. Undo: `Stuck.giveUp` publishing the notice directly.
- 2026-12-10 · part checkpoints: the wall tower's stair stays open to every faction — closing it to non-allies needs
  a per-faction passability check through the whole path and motion stack, a mechanism of its own; recorded as a
  deviation of BLD-14 and proposed for M15 ("For the owner" 11). Undo: none needed.
- 2026-12-10 · T26: spec row 20 in part — the default civilisation keeps M7's seat look (plain or Roman) instead of
  its `art`, so default lobby matches and their goldens stay as they are; other civilisations wear their `art`. M7's
  pick goes when the second civilisation lands (T27). Undo: `LobbyLaunchPlan.art` returns `civ.art().palette()`
  always, and `LobbyCivChoices.of` drops the plain entry.
- 2026-12-10 · T24: the water grid's first build stays one synchronous build, now at the first dock's placement
  (`Placing` asks for the grid); about 35–95 ms cold on 384² once a match. A paced build has no earlier trigger short
  of building the grid in every match with ship content (every builtin match). Undo: a match-start paced build for
  maps with water, if the owner prefers the memory to the hitch.
- 2026-12-10 · T24: budget D gates the M14 scene (ship pathing), unlike the M10–M11 scenes where it only reports.
- 2026-12-10 · T23: the cargo count reaches the client as a fifth `unit_detail` trailer sent only when a queried unit
  is a hull (frames without one byte-identical); it reads the template's base `GarrisonHolder/capacity`, so a
  technology that would add capacity to a ship is not shown (none exists). The server answers BLOCKED for both a full
  transport and no landing; the client tells them apart by what it knew at send time. Undo: a distinct reject code.
- 2026-12-10 · T23: a right-click of a transport on land unloads when its cargo is unknown (no `unit_detail` yet) and
  lets the server decide; moving a loaded transport is a click on water. Undo: `CarrierOrders.unload`.
- 2026-12-10 · T23: no `CarrierStore` class — a transport's cargo is garrison rows keyed by the hull's unit handle
  (`GarrisonStore.carriers()`; `holders()` stays buildings only), saved and hashed with the garrison, so a match
  without a transport is byte-identical and the snapshot schema is unchanged; the rules are `sim.naval.Carriers`.
  Undo: split the rows into their own store.
- 2026-12-10 · T23: only the transport's own faction boards it (no ally cargo), so an alliance's end needs no
  release rule; organic non-siege units only; a unit boards within 4 blocks of the landing's land cell once the hull
  is at that landing. Undo: widen `Carriers.admits`.
- 2026-12-10 · T23: an unload voyage is a MOVE order with the reserved slot `0x554E4C` and two anchors (goal,
  landing), saved with the order queue; an unload that ends without a release (stopped short, replaced) leaves the
  cargo aboard and sends one `ORDER_FAILED` notice ("unload"). Undo: a dedicated order kind.
- 2026-12-10 · T23: a sunk transport kills its cargo with losses and notices; a deleted one kills it as a deletion
  does (no losses, no notices), and a delete of a transport carrying a regicide hero is refused (UNSUPPORTED).
- 2026-12-10 · T23: a warship cannot attack buildings — CMB-04's `Siege.canStrike` refuses ranged units against
  buildings, as for an archer; it fires at units and ships. Carried units see from the hull's position, as garrisoned
  units from their holder. Undo: a `Siege` exception for warships (a balance change for the owner).
- 2026-12-10 · before T23: footprint changes and terrain edits waiting for their page's paced rebuild are saved as
  `pendingFootprints` ({kind, x, z, y}, in order) and `pendingEdits` ({page, count}) and held back on restore until
  the pages are published; a raise that evicts the lowest top of a full column is kept as that lowering then the
  raise, and a release of a column no footprint held is no change. Saves without them are unchanged (both optional).
  Undo: drop the two fields and `PendingFootprints`; the holes come back.
- 2026-12-10 · T22: with `fishing_boat` in the builtin set every builtin match "has naval content", so every
  open-world match keeps water summaries (about 21 µs an evicted page; the memory waits for T24's measure); a save
  from before them restores its land summaries and gains water ones at the next eviction, instead of re-capturing
  every page. Undo: narrow `MatchState.hasNavalContent`.
- 2026-12-10 · T22: shoals are 400 food with four water slots from `shoal_<n>` waypoints (seeded maps get none yet);
  `SPAWN_SHOALS` (wire 50) skips land and duplicate columns instead of refusing; the cosmetic is a waterlogged sea
  pickle bed (kelp would not keep the column naval); a boat returns to the nearest dock by water; the dock's ghost follows
  the server's shore rule from the client's loaded blocks, and the server's verdict stands where they differ. Undo: `Shoals`, `Docks`,
  `ClientPlacement`.
- 2026-12-10 · T22: a pre-existing determinism hole fixed on the way: the paced rebuild set is now saved
  (`pendingRebuild`), so a save 1–3 ticks after a footprint commit restores the same `paths.lastPageChange`
  (kb save-reload-identities). A second one found, still open: a Move submitted within about 4 ticks before a
  footprint commit restores with its walker one tick behind; it gets its own fix before T23.
- 2026-12-10 · T21: a map declares water by its `dock_<n>` waypoints, and `shoal_<n>` waypoints mark T22's shoals; a
  landing is the SHORE cell of the ship's water whose land neighbour (in the goal's land component, within a rise of
  1) is nearest the goal in a straight line, found ring by ring up to a cap — so the nearest landing may lie past an
  island by water; a shore building needs a land column, a SHORE column and a usable water side. `lakeside`'s
  terrain is quarter-turn symmetric and its two islands half-turn. Until T22's `unit_ship`, the game tests' naval probe
  uses the `unit_large` body; `ClientPlacement` learns the shore rule in T22. Undo: `Landings`, `PlacementRules`.
- 2026-12-10 · T21: `observe` on an authored map plays only as many scenario slots as the watched match has seats
  (two), so `team_skirmish` and `lakeside` give a two-AI match; at HEAD the extra slots' commands went to absent
  factions. Undo: `Skirmishes.fitted`.
- 2026-12-10 · T20: SHORE is surface kind 6, not the spec's 3 (DOOR's, priced 1.5 by `GridAStar`); the water grid is
  built by the first ship's request rather than by the content's naval templates or docks (cheaper, and exact: no
  ship, no grid); open water is GROUND, since DEEP_WATER is impassable by `Surface.passable`. Undo: `Surface.SHORE`,
  `MatchTerrain.water()`.
- 2026-12-10 · T20, to check at T22: a water grid built or refreshed mid-tick may see core edits the WORLD phase has
  not yet laid over the infantry grid (`LargeNavigation` guards this with synced copies); harmless while no ship
  exists, but with ships a live and a restored match must give the same ship paths — T22 tests that and adds the
  guard if they differ.
- 2026-12-10 · T20: T20's `jmhCompare` waits for the owner's quiet-Mac go (with T25's scene); T20 lands on `verify
  verifySlow verifySoak`. Undo: none needed.
- 2026-12-10 · T19: in a `technology` match one side's `cartography` shares sight both ways (as AoE's), for locked
  teammates and open-match mutual allies alike; the option rides in `PlayRules` (`techVision`, hashed only when on)
  rather than a journal tag; building memories and the territory sent to the client follow the same rule; a viewer
  inherits its ally's explored ground when sharing starts. `cartography` costs food 100, wood 100, iron 50, 40 s,
  Town. Undo: `SharedSight`.
- 2026-12-10 · T19: `coexistencetests.mobs_follow_match_rules` ("the unit walked through the zombie") failed once in
  a worker's `runGameTestServer` and passed on the next run with no change; not marked flaky, watched: a second
  failure gets a look of its own.
- 2026-12-10 · T18: a tribute takes no fee and answers a hostile pair or an ended match with `NOT_PERMITTED`
  (`NOT_HOSTILE` stays the attack's); the diplomacy panel opens on Shift+T (T alone is the all clear), and a refused
  tribute within 2 s of its click gets its own news line, since its reply codes are shared with other commands. Undo:
  `TributeRule`, `DefaultBindings`, `HudNews`.
- 2026-12-10 · T18: relations live only in an **open** match, a new setup option `diplomacy` (`locked`, the default and
  today's; `open`): a lobby launch locks teams as before unless it is `open`, which starts a stance matrix from the
  lobby teams (same team ALLY, else ENEMY). Without it no lobby match could ever change relations, since every launch
  locks teams. Locked and legacy matches keep their behaviour, saves, hashes, journal tags and wire. Undo: drop the
  option.
- 2026-12-10 · T18: stances are per ordered pair: hostile if either side says ENEMY (war is one side's word), allied
  only if both say ALLY, otherwise neutral; a neutral is never targeted automatically, an explicit or forced attack,
  attack-spread or capture on it answers `NOT_HOSTILE` (reply code 25), and no attributed damage reaches it; coalition
  victories need a pairwise-allied set. Undo: `DiplomacyState`, `Allies.hostile`.
- 2026-12-10 · T18: `SET_RELATION` takes wire 48 and `TRIBUTE` 49 (the spec's 46 and 47 went to T16 and T17); the
  journal's open setup is tag 13; `PlayerAuthority` gains a `neutralMask` byte with no `ModPayloads.VERSION` bump (11
  covers M14, as decided at T5). Undo: none needed.
- 2026-12-10 · T18: an alliance's end releases each side's units from the other's buildings and ends the control
  grants between them (a grant does not come back with the alliance); a ceasefire clears hostile orders from whole
  queues; no stance changes after the match ends. Undo: `SetRelationRule`.
- 2026-12-10 · T18: accepted gaps — the multiplayer lobby has no open-diplomacy toggle (as `dayNight` and
  `commanderHero`); survivors who are all neutral never end the match (they may resign); neutrals do not pass each
  other's gates; whoever controls a faction by a grant may set its stances. Undo: none needed.
- 2026-12-10 · T17: `TRADE` takes wire 47 (the spec's "kind 45" was taken); order kind 18 and unit state 37 are
  appended. Undo: none needed.
- 2026-12-10 · T17: a trader loads at a market and banks at the other, so the first leg out banks nothing (the spec:
  "carry the gain from the first market"); its home is the nearest own finished market at least 32 blocks from the
  target, so a trader standing at the far market still has one; the gain is iron, as sacred sites pay; `g` is the set's
  first market's. Undo: `Trading`, `TradeRule`, `Markets.paysIn`.
- 2026-12-10 · T17: no `lost` counter (the spec names one): cargo is never stock, only a number in the route row,
  so a killed trader's cargo leaves no hole in the Treasury invariant. Undo: none needed.
- 2026-12-10 · T17: a hit trader flees and then starts its route again empty on the outward leg; a destroyed market
  ends its routes at once (no save may name a dead market), one captured by a non-ally at the trader's next think. Undo: `Trading`.
- 2026-12-10 · T16: `BARTER` takes wire id 46, not the spec's 44 (43–45 went to T12–T13's commands); T17's `TRADE`
  takes the next free one. Undo: none needed.
- 2026-12-10 · T16: barter prices are each faction's own (as 0 A.D.), so no player moves another's; the step is
  additive (±20 per lot, symmetric and integer-exact), recovery 10 a period toward 1,000, clamped, with bounds
  250–4,000 from the data; the market rules come from the first market template of the set. Undo: `MarketBook`,
  `MarketRules`.
- 2026-12-10 · T16: `FactionState` gains a trailing `prices` list (empty until a first deal) with no
  `ModPayloads.VERSION` bump: T5's 11 covers M14's new payload shapes, as decided for T5. Undo: bump the version.
- 2026-12-10 · T16: every economy resource is barterable; a lost or captured market stops its old owner's barter at
  once (the rule reads ownership live). Undo: `BarterRule`.
- 2026-12-10 · DeepSeek trial ended after three tasks (T14 slices A, B, C): none passed without the orchestrator's
  fixes, each took two or three rounds, two reports claimed work that was not there, one round broke legacy bytes
  behind a test saying they were kept. On the owner's word («ок, продолжай» to the proposal) implementers go back to
  Claude Sonnet from T15 on. Undo: route implementers to `opencode` / `packet/deepseek-ai-deepseek-v4-1-flash-1017`.
- 2026-12-10 · T15: a trained animal is Gaia's with a herd owner (`HerdStore`), as the spec says; only its owner's
  units slaughter or gather it while it lives (a refused order answers `UNSUPPORTED`, no new reply code); its carcass
  is open to anyone and an enemy may kill it, so a herd can be denied but not stolen. Undo: `Livestock.mayWork`.
- 2026-12-10 · T15: the spec's "ECO-16 already wanders them" is not so: no wandering exists, and an animal's meat
  node stays where it was made, so a trained animal ignores its corral's rally and stays by the door (a rallied one
  would leave its node behind); the L3 test samples a standing sheep until it is gathered. Wandering is not added.
  Undo: `Production.spawnAnimal`.
- 2026-12-10 · T15: a horseman's `food/meat` rate lets it slaughter and gather any animal it may work, the map's
  livestock too, not only its own herd. Undo: drop the rate and give the slaughter order to herds only.
- 2026-12-10 · T15: values — corral wood 100, 30 s, 500 health, capture and territory as the farmstead's; sheep food
  50, 10 s (100 meat); pig food 75, 15 s (150 meat); a horseman gathers `food/meat` at 3 (below its hunt 5). Recorded
  in `balance/provenance.json`. Undo: the templates.
- 2026-12-08 · The thirteen non-civilisation M14 cards approved as the spec specifies them and `specified`, on the
  owner's word «все автономно, решения принимай сам рекомендуемые» (as M11 and M13). Undo: set them back to `proposed`
  in ROADMAP.md and the card file.
- 2026-12-08 · MAP-08 added to M14 (the import-lighting follow-up the owner accepted on 2026-12-08). Undo: remove the
  card and T3.
- 2026-12-08 · M14 built in five parts with a reviewer checkpoint per part and one hand-in; Part E moves to its own
  claim if D-03 is not answered by Part D's end (spec §1.2). Undo: hand in per part.
- 2026-12-08 · The §1.6 rows 1–20 of the spec, each the recommended option. Undo: per row.
- 2026-12-08 · trial research worker ×3 (antigravity gemini-4-hydrogen high): pass — three code-seam maps (economy,
  combat, naval and civilisations), each with path:line, usable as written; spot-checked four references.
- 2026-12-08 · T1: `MatchLifecycleOps`, not `MatchLifecycle` (the core has `sim.MatchLifecycle`); `MatchSnapshotCodec.fromTail`
  keeps a constructor overload for an absent residency (NullAway's incremental blind spot, kb/minecraft-mod-build.md).
  `HierarchicalSearch` and `CorridorSearch` share the A* scratch through ten package-private hooks: a mechanical cut;
  later nav tasks add no further hooks. Undo: merge the classes back.
- 2026-12-08 · trial implementer ×3 (antigravity gemini-4-hydrogen high): pass — T1 slices a, b, c, green first time,
  no fence breach (git status, log, reflog, remote checked).
- 2026-12-08 · trial reviewer (antigravity claude-sonnet-5-5 high): pass — T1 a+c, no behavioural change, four minors.
  Antigravity's Claude quota then ran out (resets 2026-12-13 21:23 UTC, marked `exhausted`); reviews route to Claude.
- 2026-12-08 · trial reviewer (claude sonnet, native): pass — T1 b, no behavioural change, three minors.
- 2026-12-08 · T2: the strip is the evicted page's own edge (spec §1.6 row 19, found building it); `RegionFile`
  format 1 regions are discarded at load and rebuilt (they are caches), so a match saved before T2 restores its
  neighbours reading walls once, as before T2. Undo: revert T2.
- 2026-12-08 · trial implementer (antigravity gemini-4-hydrogen high): pass — T2, then its review fixes, green first time.
- 2026-12-08 · trial reviewer (claude sonnet, native): pass — T2, found the footprint divergence (major) and five minors.
- 2026-12-08 · trial api-lookup (antigravity gemini-4-hydrogen low): pass — 15 engine names with file:line in one
  return.

- 2026-12-08 · T4: the catapult is City-gated by a `phase_city` effect adding it to the arsenal's `Trainer/units`
  (the arsenal itself opens in Town, with the ram); numbers and provenance: 300 hp, 0.08 walk, 60 crush every
  3 s from 8–40 blocks, splash 3, 200 wood + 120 iron, 3 population — 20 crush a second, a ram's rate, from beyond a
  tower's range. Starting values, tuned against QA-16. Undo: edit `catapult.json` and the provenance.
- 2026-12-08 · T4: `ATTACK_GROUND` fires until Stop or a new order when it is the unit's last order; with an order
  queued behind it, it ends after one volley and the queue advances (AoE-style bombardment without stranding a
  queue). Undo: make it end after one volley always.
- 2026-12-08 · T4: an idle catapult acquires only targets within its range and beyond its minimum, unpacking in place;
  it never walks after one it merely sees (vision 44 > range 40). A move during unpacking aborts it and walks. Undo:
  `CatapultRules`.
- 2026-12-09 · T11: one victory type, `shared.Victory` (a record over the mask), replaces the two nested `Victory`
  classes the spec named (`PlayRules.Victory`, `FullSetup.Victory`); ids and wire codes unchanged for single values,
  combinations `+`-joined (saves, journals, `RuleChange`) and `0x80 | mask` (`FullSetup`). Undo: nested aliases.
- 2026-12-09 · T11: `RuleChange` strings may be 64 bytes (32 before), for the longest joined victory id (44); length-
  prefixed, so every earlier command encodes the same; no `ModPayloads.VERSION` bump (11 covers M14). Undo: encode
  victory codes instead of ids.
- 2026-12-09 · T11: RELICS (code 5) is defined but refused by `FullSetupPlan` and `RuleChange` and absent from the setup
  screen until T12 implements it. Undo: T12 lifts it.
- 2026-12-09 · T11: a faction's wonder countdown follows its first completed wonder still standing; losing that one
  cancels it and, if another completed wonder stands, starts a fresh full countdown the same tick (no carry-over: AoE's
  rule that the timer belongs to the building). Undo: `VictoryCountdownCheck.holdsCondition`.
- 2026-12-09 · T11: the tick's defeats of every rule resolve once; countdowns of non-allied holders ending on the same
  tick draw (locked allies win together), as a mutual elimination does. Undo: lowest slot wins.
- 2026-12-09 · T11: under regicide every faction gets a hero: its civilisation's, or the roster's first when the
  civilisation has none; a civilisation with no hero in any roster is immune to regicide (none exists in the built-in
  content; a data pack that does that is judged by its other rules). Without the centre rule every undefeated faction
  stays in play once another is defeated, so the last one wins; with it, who is in play stays the centre rule's.
  Undo: `ScenarioSetup.commanderHeroes`, `VictoryResolution`.
- 2026-12-09 · T11: `match_event` may go to one player (`Audience.Kind.PLAYER`), to replay running countdowns on join.
  Undo: a dedicated replay packet.
- 2026-12-09 · T11: wonder values — 800 wood, 1,000 stone, 600 iron, 240 s, 5,000 hp, capture 2,000 points, territory
  weight 800 radius 32, light 16, loot a fifth of its cost; our own starting values against QA-16 (provenance); the
  style guide gains a Wonder row (11–15 wide, 9–14 high, 500–1,000 blocks). Undo: `wonder.json`, the provenance, the row.
- 2026-12-09 · T11: a scenario's `victory` id must name a known rule set; a data pack's typo fails at load (before:
  refused by `RuleChange` at match start, after this change it threw on the regicide check). Undo: `Scenario.CODEC`.
- 2026-12-09 · T11: `VictoryModesTest` (802 lines) and `FullSetupPlanTest` (810) stay over 800 lines, as other test
  classes do; the 800-line rule is held for main code, the new branches went to `VictoryEdgesTest`. Undo: split them.
- 2026-12-09 · T11: the setup editor can still load a saved preset with `relics` and send it; the server refuses it with
  "setup invalid". Left for T12, which makes relics valid. Undo: refuse in `FullSetupEditor.build`.
- 2026-12-09 · `perf/baseline-m4pro.json` re-taken on the quiet Mac from `main` 11376887 (34 rows, the full suite of
  `main`) plus T10's two `AuraBench` rows from this branch: the owner's (a) of 2026-12-08 (M13 "For the owner"),
  the drift is the machine's (`MatchBusBench.publish1000` +12 %, `IdleBench.step300` +16 % with their code unchanged;
  `TerrainEditBench.rebuildOnePage` −35 % and `NodeDiscoveryBench.provingGround` −94 % are M12–M13's own gains). The
  home path in the `jvm` field is written as `~`. `perf/baseline-m4pro.proposed.json` (M9–M10's proposed rows, STATE
  item 29) is removed: every row of it is in the new baseline. Undo: restore both files from 62b7cd80.
- 2026-12-09 · The quiet-Mac batch closes T1, T2, T4, T7, T9 and T10: this branch's full JMH run against `main`'s, the
  same session, shows no regression over 15 % and no hot-path allocation (`AuraBench.steadyState121` re-run alone
  after its set-up check was fixed: the hero is Infantry and its own aura covers it, 122 targets, not 121). CMB-14,
  CMB-15, BLD-14 and PERF-13 are `done` with their evidence. Undo: set them back to `in_progress`.
- 2026-12-09 · T10: heroes are templates with the `Hero` class token (≤ 64, a lint error past it); `HERO_ALIVE` 22,
  `HERO_USED` 23, `HERO_QUEUED` 24 (one queued anywhere blocks another; a hero batch of more than one is `LIMIT`).
  Admin `SpawnUnits` may still make a second living hero (the roster keeps the newest); player rules hold. Undo:
  `TemplateSet.heroes`, `TrainRules`.
- 2026-12-09 · T10: hero values, all starting values against QA-16 (provenance): strategos 500 hp, 200 food + 100
  wood + 100 iron, aura ×1.15 melee and ranged attack to `Infantry Cavalry` within 12, ability `war_cry`;
  quartermaster 420 hp, 150/120/80, aura ×1.2 on the seven gather rates to `Worker` within 16, ability
  `field_rations` (heal 50 around); shieldbearer 650 hp, 180/80/160, aura +2 hack and pierce resistance to `Infantry
  Cavalry` within 10, ability `shield_slam` (40 crush around); each pop 2, 40–45 s. A golden helmet and sword mark a
  hero (`UnitLook`). Undo: the templates.
- 2026-12-09 · T10: `commanderHero` rides bit 1 of the setup flags byte (old values decode the same; 2 and 3, refused
  before, now mean the option), so no payload version bump. Its `V` view is deferred (spec §1.6 row 22,
  roadmap-changes §8). Undo: a separate byte and a version bump.
- 2026-12-09 · T10: the zero-allocation check of aura evaluation is a JMH bench under `jmhCompare`'s allocation gate,
  not an L1 assertion: the L1 `ThreadMXBean` window read 296, 56 and 0 bytes on reruns of the same code (a review
  traced no allocation site; JVM noise), and a gate that flakes is no gate. The L1 test now pins the steady state's
  correctness. Undo: restore the L1 assertion with a long warm-up.
- 2026-12-09 · T9: an aura's personal-modifier source is per aura definition (`Integer.MIN_VALUE + 4096 + aura
  index`), not per hero slot as §2.5 wrote: the source is what makes "never stacks with itself" hold, with a cover
  count per (unit, aura). Emitters stagger by `Handle.index % period`; any unit template may carry `Auras`. Abilities
  are capped below 4096 (a lint error) so the ranges stay disjoint. Undo: `AuraDef.SOURCE_BASE`, `AuraStore`.
- 2026-12-09 · T9: aura limits from abilities' own: radius ≤ 128 (`AbilityDef.MAX_RANGE`), period ≤ 72,000 ticks;
  `affects` defaults to own, `period` to 20 (§1.6 row 6). An emitter covers itself when its classes match; garrisoned
  units neither emit nor are covered. Capture and alliance changes apply on the emitter's next evaluation. Undo:
  `AuraDef.parse`, `AuraStore.evaluate`.
- 2026-12-09 · T8: staggered and flank take the card's top-row cells 2 and 3 (above box and line) only when no ability
  button took them, since the spec's row (patrol, guard, box, line, stop) is full; both always have keys (Shift+M,
  Shift+U). Abilities keep precedence so a mixed selection never loses one. Undo: `FormationCard.addIfFree`.
- 2026-12-09 · T8: STAGGERED is two ranks (half the members a rank) re-centred across the facing; FLANK keeps LINE's
  three ranks, wings of `size / 4` on ranks of four or more, ranks `spacing · √2` apart next to a winged rank, plus a
  clearance push. Undo: `FormationLayout.assignRows` / `assignFlank`.
- 2026-12-09 · T8: the GameTests `staggered` and `flank` sit in the existing `FormationTests` suite (the spec named a
  `FormationMarchTests`). No `ModPayloads.VERSION` bump: T5's 11 covers the new shape codes.
- 2026-12-09 · T8: `key.strategos.attack_ground` (T5's omission), `formation_staggered` and `formation_flank` are added
  to the engine-surface list and architecture §2.5.
- 2026-12-08 · T7: a stone wall's top is laid only when the piece stands on flat ground (± 0 rise over its
  footprint, the spec's risk row); the `sloped` flag is taken at placement, before the footprint hides the ground, and
  saved and hashed only when set. Undo: `WallTops.checkFlat` and `BuildingStore.sloped`.
- 2026-12-08 · T7: the tower's stair is real blocks: doorway +1, two steps (+2, +3) in the shaft's doorway row, the walk
  through the tower on its far row and through openings in its side walls; one surface a column, so the stair works
  both ways. Units on a wall may still drop 3 blocks off its edge (`INFANTRY.drop()` 48). Undo: `stoneTower()` and
  `WallTops.each`.
- 2026-12-08 · T7: a stone gate's bars are 3 layers under the wall's cap (T6 had 4), so the walk crosses an open gate
  on real blocks; a shut gate still leaves nothing to climb. Undo: `stoneWallGate()`, `Wall/gateLayers` 4.
- 2026-12-08 · T7: a damaged stone piece keeps its walk while its damage stages take blocks away (85/65/35 %), so
  units may stand over a missing cap block until the piece falls; the core is the authority and the gap is cosmetic.
  Left as a known limit for the art pass (T32's window batch shows it). Undo: lower the fallen cells' tops per stage.
- 2026-12-08 · T7: ground code in a gate column checks the unit's own height before taking a surface over its head
  (`MotionMoves.ground`, `PathRequests.submit`), since a stone gate carries the walk. Undo: those two guards.
- 2026-12-08 · T6: stone pieces — wall 2,400 hp for 40 stone, gate 3,000 for 50 stone + 10 iron, tower 3,600 for
  120 stone + 20 wood; all `+Wall +Decoration +Fortification`, opened in Town; starting values against QA-16. The tower
  is 4 × 4, centred on the 2-thick wall (its corner set back one block); a stone gate opens 4 columns (both rows).
  Undo: the templates and `WallLine`.
- 2026-12-08 · T6: the siege bit is frozen on the damage at release (shots, splash, ram blows), saved and hashed only
  when set, so a boulder from a catapult that died in flight still breaks walls. Undo: read the live attacker.
- 2026-12-08 · T6: the build page pages when more than 14 buildings are offered (13, More, Back; More on the last page
  wraps); every faction now offers 17, so the page always pages from Town. Undo: `CommandCard`'s build page.
- 2026-12-08 · T6: the style guide gains a `Fortification` row (4 wide, 4–8 high, 32–100 blocks).
- 2026-12-08 · T5: `ModPayloads.VERSION` 10 → 11 at T5, not at the first new payload (spec §0.3): the launch fx's
  format and the body's synched data changed, and an old client would misread both. T22's naval payloads ride the
  same bump. Undo: none needed; a later bump is a new number.
- 2026-12-08 · T5: the built-in template set's content hash changed twice in T4–T5 (the catapult, then its
  `Body/model`); saves and journals made between those commits on this branch refuse to load, as any content change
  does; `main` never had them. Undo: none.
- 2026-12-08 · T5: the attack-ground key is the apostrophe: every free letter is vanilla's or ours, and Alt + grid
  keys are card cells; rebindable. Undo: `DefaultBindings`.
- 2026-12-08 · T3: a failed import's queued block-entity and POI writes keep flushing after the failure is reported
  (`BlockWriter.forget` is per match; imports write as match 0); the same as before T3, and rare (the importer only
  fails on a broken map file). Left as a known limit; a per-site discard belongs to the next task touching
  `BlockWriter`. Undo: add `BlockWriter.forgetSite` and call it from `MapImports`' failure and `cancel` paths.
- 2026-12-08 · T3: a running import keeps its `CommandSourceStack` (a disconnected player stays referenced until the
  import ends, seconds to minutes); accepted.
- 2026-12-08 · trial implementer (antigravity gemini-4-hydrogen high): pass with rework — T3 took three review rounds;
  no fence breach in any.
- 2026-12-08 · trial reviewer (claude sonnet, native): pass — T3 rounds 1–3, each round's findings real.
- 2026-12-08 · trial implementer (antigravity gemini-4-hydrogen high): partial — T4 slice b first pass (left the
  balance sheet, provenance and City gating out of scope, as briefed); its round-1 run hit the quota mid-task.
- 2026-12-08 · trial implementer (claude sonnet, native): pass — T4 slice b rounds 1–2, finished the interrupted edits.
- 2026-12-08 · trial reviewer (claude sonnet, native): pass — T4 slice b rounds 1–2, found the blocker and the cadence
  exploit.
- 2026-12-08 · trial implementer (claude sonnet, native): pass — T5 rounds 1–3; round 1's shortcuts were the brief's
  file limit, not the worker's.
- 2026-12-08 · trial reviewer (claude sonnet, native): pass — T5, found the shared refusal reason.
- 2026-12-08 · trial implementer (claude sonnet, native): pass — T6 rounds 1–3 (round 1 stopped short of `CommandCard`
  thinking it out of the brief; asked, not guessed).
- 2026-12-08 · trial reviewer (claude sonnet, native): pass — T6, found the lost-bars and gate-passage gaps.
- 2026-12-08 · trial implementer (antigravity gemini-4-hydrogen high): pass with rework — T7 rounds 1–3 (finished a
  cut-off Claude worker's edits; the blocks-versus-surfaces gap was the brief's, not named in it); no fence breach.
- 2026-12-08 · trial reviewer (claude sonnet, native): pass — T7, found the `startNode` gate major and a voxel audit gap.
- 2026-12-09 · trial implementer (antigravity gemini-4-hydrogen high): pass — T8 in one round; it flagged the card
  conflict itself as an open question. No fence breach.
- 2026-12-09 · trial reviewer (claude sonnet, native): pass — T8, four real minors and the test gaps.
- 2026-12-09 · trial implementer (antigravity gemini-4-hydrogen high): pass with rework — T9 rounds 1–2; round 1 had
  fewer tests than briefed (cases folded into seven). No fence breach.
- 2026-12-09 · trial reviewer (claude sonnet, native): pass — T9, found the sorting allocation from the kb.
- 2026-12-09 · trial implementer (antigravity gemini-4-hydrogen high): pass with rework — T10 rounds 1–2; it left the
  commander view as AFTER-M14 as briefed and named the files it could not reach. No fence breach.
- 2026-12-09 · trial reviewer (claude sonnet, native): pass — T10, traced the flaky allocation to noise and checked
  the stat paths against the armour techs.
- 2026-12-09 · trial implementer (antigravity gemini-4-hydrogen high): pass with rework — T11; the first worker was cut
  off, the second finished from its edits, the third fixed eleven of twelve review items in one round (it had to touch
  devtools and testFixtures outside its paths to keep the build compiling, and said so).
- 2026-12-09 · trial reviewer (claude sonnet, native): pass — T11 twice; found the stale regicide handle and the
  per-rule resolution, then six real edge cases.
- 2026-12-09 · trial implementer (claude sonnet, native): pass with rework — T12 in four rounds; round 1 left a
  restore unasserted on a wrong claim, round 3 renumbered submitted envelopes and broke lobby replies; each round
  closed its brief and stayed in its paths (one hook file outside them, said so). No fence breach.
- 2026-12-09 · trial reviewer (claude sonnet, native): pass — T12 three times; found the floating relic, the scenario
  relics silently off and the lost lobby replies, each with a concrete failure.
- 2026-12-09 · trial implementer (packet.ai deepseek v4.1 flash, `pi_packet`): no result — T13 round 3, two runs
  ended at the start on api.packet.ai's 502 (Cloudflare, origin), before any edit; the round went to Claude Sonnet.
  The trial goes on with the next small task.
- 2026-12-09 · trial implementer (claude sonnet, native): pass with rework — T13 in three rounds; round 1 rerun a
  timed-out test without saying so up front (it did report it), later rounds ran one build at a time as briefed.
- 2026-12-09 · trial reviewer (claude sonnet, native): pass — T13 twice; found the unclaimed air over a neutral
  beacon, `MatchRuntime` over 800 lines and the untested protection.
- 2026-12-09 · trial implementer (packet.ai deepseek v4.1 flash via `opencode`, variant high): fail, round 1 — T14
  slice A; gates green, fence kept, but every opened capture row grew a Gaia slot (all M9 capture saves and hashes
  changed), the "legacy" test pinned the new bytes, two existing tests were edited on a wrong premise (reverted by
  the orchestrator) and claims in its report were false. Given one round on the review's findings.
- 2026-12-09 · trial implementer (packet.ai deepseek v4.1 flash via `opencode`, variant high): pass with fixes, round
  2 — T14 slice A; closed all ten findings and pinned legacy bytes for real; four small findings left (fixed by the
  orchestrator). Two `runServerSmoke` reds during its edits, none on the final tree (`verify`, `verifySlow` green).
- 2026-12-10 · trial implementer (packet.ai deepseek v4.1 flash via `opencode`, variant high): fail, round 1 — T14
  slice B; gates green and the plumbing, cadence and guards sound, but its decay state was neither saved nor hashed,
  a capture wiped it, it never healed, and two of its tests could not pass as written while it reported 13 passing.
  Given one round on an orchestrator-decided model.
- 2026-12-10 · trial implementer (packet.ai deepseek v4.1 flash via `opencode`, variant high): pass with fixes, round
  2 — T14 slice B; the decided model is right and deterministic, but its report claimed a per-faction cache and a
  garrison test that were not there (a write-only cache, a test garrisoning nobody). Given round 3.
- 2026-12-10 · trial implementer (packet.ai deepseek v4.1 flash via `opencode`, variant high): pass with fixes, round
  3 — T14 slice B; closed seven of eight for real, found and fixed a tile-coordinate bug, but skipped
  `:core:openingBalance` after it (the orchestrator ran it: green) and left the capture path's land check uncached.
- 2026-12-10 · trial implementer (packet.ai deepseek v4.1 flash via `opencode`, variant high): partial — T14 slice C;
  the capture bar's grey Gaia share and its test done, the game test left red with debug prints and a reflection
  hack on the false belief that game tests cannot advance a match (the existing suites do); the game test went to
  Claude Sonnet. Tally after three tasks: none passed without the orchestrator's fixes, two reports claimed work that
  was not there, every task needed two or three rounds.
- 2026-12-09 · T12: the pick-up key is Shift+P (`key.strategos.pick_up`); a plain letter collides with vanilla keys
  (kb). Undo: `DefaultBindings`.
- 2026-12-09 · T12: relics are public, like territory: `relic_state` goes to every player of the match whatever the
  fog, at the summaries' pace (every 10 ticks), positions rounded to a quarter block and sent only when changed. Undo:
  fog-filter it in `ReplicationService.relics`.
- 2026-12-09 · T12: a relic goes into a building only with a carrier garrisoning a building of its own faction, and
  nothing takes it out: a building keeps its relics through capture (they become the new owner's) and drops them on its
  footprint's middle cell when it falls. Undo: `Relics.onGarrisoned`, an unload path.
- 2026-12-09 · T12: the mod draws a relic as a gilded blackstone block over its holder in an `AFTER_ENTITIES` pass
  (`RelicRenderer`), not as a block-display entity as the spec said: no server entity to keep in step with the store.
  Undo: a display entity per relic.
- 2026-12-09 · T12: `SpawnRelics` never refuses: placement drops the edge margin on a map too narrow for it, skips an
  authored cell that is not land, places as many as fit (even none) and logs the shortfall once, so no map faults the
  start; seeded relics go only on land a start slot reaches (`SurfaceGrid.reachableFrom`). Undo: `SpawnRelicsRule`,
  `RelicPlacement`.
- 2026-12-09 · T12: a relic is taken within 2.5 columns and 1.5 blocks up or down (`Relics.REACH_Y`), so one on a wall
  top is not taken from below; a `PICK_UP` that gives up within reach still tries. Undo: `Relics`, `UnitAi.giveUp`.
- 2026-12-09 · T12: a ground relic makes its column occupied for building placement (`PlaceBuilding` refused
  `BLOCKED`); turning relics on mid-match is refused `UNSUPPORTED` while the match holds none (a scenario's start
  `RuleChange` still passes: the match is made with its rules). Undo: `Placing`, `MatchRulesRules`.
- 2026-12-09 · T12: the pick-up key sends the order to the nearest selected infantry only (a tie to the lowest id),
  the rest keep theirs; the skirmish tooltip reads the relic count and minutes from the shipped `VictoryRules.DEFAULTS`
  (no match yet when the screen opens; a data pack's override shows the defaults). Undo: `RtsOrders.pickUp`,
  `SkirmishScreen`.
- 2026-12-09 · T12: a scenario whose victory has relics (its match built as CONQUEST) turns them on with its start
  `RuleChange`, which the empty-store refusal lets through during the start; `SpawnRelics` stays the last startup
  command, after the scenario's buildings and deposits, and the startup's sequence numbers are unchanged (round 3's
  renumbering broke the lobby's replies, keyed by envelope). Undo: `MatchRulesRules`, `MatchRuntime.relicsWanted`.
- 2026-12-09 · T12: the sim has no start phase, so the refusal tells a start command by `receivedTick == 0` (no new
  saved state); a mid-match change sent before the first tick is let through, and the refusal's test steps once
  before sending. Undo: a start flag in the state.
- 2026-12-09 · T13: sacred sites are a victory flag of their own, SITES (code 6, id `sites`; the mask's
  `ALL_MASK` 63 still fits `0x80 | mask`, the longest joined id is 50 bytes of `RuleChange`'s 64), combinable in the
  setup; hold 6,000 ticks (5 min, §1.6 row 9). Undo: the flag.
- 2026-12-09 · T13: capture values — radius 6 blocks (a cylinder), 2 points a second while uncontested (no unit of
  another side; allies are one side), 40 points to own, a claim decays 1 a second with nobody near, the owner gets 1
  iron every 40 ticks through a seventh Treasury flow `sited` (saved and hashed only once something was paid, older
  saves read). The radius and income are the spec's; the points are ours (20 s to take a neutral site alone) against
  QA-16. Undo: `rules/victory.json` `sites`.
- 2026-12-09 · T13: a map's own `sacred_site` objects are always built (sites as an income mode, without the hold);
  seeded maps place `siteCount` (3) only when the victory has SITES, by SplitMix64 on a stream apart from the relics'
  (margin 12, 20 columns from starts), never faulting the start; `SpawnSites` (admin, wire 45) is queued before
  `SpawnRelics`, relics avoid the pads, buildings cannot cover a site. Undo: `SitePlacement`, `MatchRuntime`.
- 2026-12-09 · T13: hold-to-win needs one faction to own every site (as relics), though allies capture as one side.
  Undo: a team holder in `SiteStore.holder`.
- 2026-12-09 · T13: the dye table moved from `client.look.FactionPalette` to `core.shared.FactionDyes` so the core
  names the owner's `<dye>_stained_glass`; the client delegates to it. Undo: move it back.
- 2026-12-09 · T13: a site's protection covers players: placing on the claimed air above a beacon and opening a
  site beacon's menu are cancelled. A dispenser, fluids that spread in, falling blocks, tree growth and `/setblock`
  are not stopped there; what gets in is removed when `WorldReconciler` next runs for that chunk, as for the other
  claimed air. Undo: drop the claim above the beacon.
- 2026-12-09 · T13: the mod finds site beacons from the core's world claims (`SiteBeacons`), read only while the match
  holds sites and no beacon is cached, at most every 20 ticks; `MatchQueries.siteCount()` is new (`QueriesImpl` 792
  lines, close to the limit: the next query goes elsewhere). The skirmish toggles show only their label when the font
  says "Label: OFF" plus 8 px does not fit. Undo: `SiteBeacons`, `SkirmishScreen.fullToggleFits`.
- 2026-12-09 · T14: Gaia's capture points ride in the same rows: a row carrying Gaia's slot saves as kind 2 (points)
  with `factions + 1` values, rows without it keep kinds 0 and 1 and `factions` values, so older saves and every
  capture without Gaia are bit-identical. Undo: a separate Gaia map in `CaptureStore`.
- 2026-12-10 · T14: decay as the spec words it — a building off its owner's connected land moves its rate of points a
  second to the tile's owner or to Gaia — made to work by suspending the owner's regeneration there: with the shipped
  values regeneration (barracks 10 a second, centre 30) outruns 1 % of the points (8, 20), so the literal model never
  fired. Back on connected land regeneration heals the building; an ally's connected land counts as connected (no
  decay), as in 0 A.D.; `decayRate` 0 disables it. Round 1's "points lost for good" (a new unsaved total) was rejected:
  it never healed and lost its progress on a restore or a capture. Undo: `Decay`, the regeneration guard.
- 2026-12-10 · T14: a Gaia-owned building cannot be captured (`CaptureRule` refuses it, `UNSUPPORTED`), fires no town
  arrows and takes no orders; once decayed to Gaia it is lost for good in this milestone. Undo: open Gaia buildings to
  capture in `CaptureSystem`.
- 2026-12-10 · T14: a building on its own side's land that is not connected (the owner's or an ally's) loses its
  points to Gaia, since a side cannot take from itself (the spec names only enemy and neutral tiles); a side with no
  connected land at all (no root standing: a scenario without a centre) never decays, so such maps keep their
  buildings. Undo: `Decay`'s target and its rooted check.
- 2026-12-10 · T14: a building is judged by its footprint's anchor tile (the corner), where the territory seeds its
  source at the centre: a building whose corner tile falls to a stronger neighbour is judged cut off. Rare, and one
  tile is cheap to read. Undo: read the centre tile in `Decay.off`.
- 2026-12-10 · T14: the legacy check compares nothing across rates by hash (the rules hash once they leave the
  defaults); it asserts that a match cutting nothing off opens no capture row, saves none and hashes as before.
- 2026-12-10 · T14: a match's options keep their own territory rules; the data pack's `rules/territory.json` fills
  them only when the options leave them at the defaults, as victory rules already did. Undo: `MatchCreation.serverRules`.
- 2026-12-09 · T12: a dropped relic lies on its column's floor nearest the carrier, and a fallen building lowers the
  relics on its footprint to its base floor; seeded and authored relics skip treasure columns; the carrier class token
  lives in `content.RelicRules` so the client never reads `sim`. Undo: `Relics`, `RelicPlacement`, `RelicRules`.

## Pitfalls

New pitfalls go straight into `docs/kb/` on the branch; list here which entries were added.

- `rts-sim-combat.md` — a self-transition restarts the wind-up (T4).
- `minecraft-mod-build.md` — NullAway's incremental false positive (T1).
- `rts-sim.md` — an invented surface must match the blocks; a gate column with a top above it (T7); angled ranks
  need √2 depth or a clearance check (T8).
- `minecraft-mod-data.md` — `MergeOps` rewrites every `.../classes` key as a token list (T9).
- `rts-sim-perf.md` — an L1 allocation window flakes; allocation gates belong to JMH (T10).
- `rts-sim.md` — a handle kept for a later check outlives its unit; one victory resolution per tick (T11).
- `rts-sim.md` — a dropped object keeps its carrier's height; startup commands apply in canonical order (T12).
- `minecraft-mod-client.md` — no plain-letter RTS key (T12).
- `rts-sim.md` — a spec's rate model checked against the data (T14); a stamp touched at every mutation (T15);
  references dropped where an object dies (T17); neutral is neither allied nor hostile (T18).
- `save-reload-identities.md` — the paced rebuild set (T22); pending footprint changes and terrain edits (before T23).

## Review

Written by the validation (`strategos-maintain` §3): gate results, findings, recommendation.
