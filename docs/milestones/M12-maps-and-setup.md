# M12 — Maps and game setup: implementation spec

Cards: [M12](../roadmap/M12-maps-and-setup.md#cards). Developer: `lev1pes`
([branch file](../branches/lev1pes-m12.md)). Base: `main @ 56840b46`.

## 0. Authority and working rules

The user requested M12 development on 2026-12-04 and explicitly authorized sending the claim
without waiting for its merge. [Claim #71](https://github.com/o-e-lytvynskyi/strategos/pull/71)
contains only the branch file; its frozen head is `dev/lev1pes/m12-claim`. Implementation stays
on `dev/lev1pes/m12`. This does not grant a merge, waive tests, or authorize unrelated scope.
Architecture, ADRs and the cards remain authoritative. No changes to STATE or the worklog.

M8, M9, M10 and M11 are merged. MATCH-08 integrates AI-14 personalities and AI-15 levels through the existing setup and levels seam.

## 1. Goal, scope and demo

A player generates a reproducible bounded arena, chooses the match rules, and plays it through
the existing package importer. Authors can mark starts and resource nodes and export their
creative world. A novice can learn camera, selection, economy, building, training and combat
in a pause-friendly, skippable tutorial. The demo includes a seeded four-player River map.

### 1.1 Decisions and scope differences

| Item | Decision | Reason and limit |
|---|---|---|
| D-06 | Take the recommended own seeded generator | Pure deterministic generation; output is a package, not vanilla world generation. Recorded as a developer decision for review. |
| MAP-04 | Four scripts: Mainland, River, Highlands, Forest | Within the card's four-or-five range; no ships or water-only routes. |
| MATCH-08 | Integrate final AI levels/personalities after M11 | Integrated and verified against M11 AI personalities and levels. |
| Hashes | Keep terrain hash unchanged; add a package identity | Terrain hash alone cannot identify starts, resources or generation settings. |

No card acceptance is removed. A named novice's L7 run and the client performance gate are
reported separately from automated Done evidence.

### 1.2 Design

**Generation is pure core code**, outside the tick. `sim.map` owns a validated generation
request (script, version, size, seed, players), immutable height-field/layout output and the
generator. Supported sizes are 256, 384 and 512; players are two or four. Reject invalid
requests before allocation. Use a pinned integer mixing algorithm and explicit iteration
order, never shared mutable random state or wall-clock budgets. A version change identifies
an intentional change of generated terrain.

The initial foundation separates the height field and deterministic player placement from
terrain scripts and resource population. Every height is within the map's vertical band;
starts have a buildable, level clearance area. Later scripts fill terrain and map-local
resource placements. Symmetric starting resource templates give equal amounts; symmetry is
not a substitute for the reachability and AI bias tests.

The T2 files are `sim/map/MapGenerationRequest.java`, `HeightField.java` and
`PlayerLayouts.java`, with focused tests in the matching test package. The request rejects
unsupported sizes/player counts and has explicit script IDs, never persisted enum ordinals.
`HeightField` defensively copies its bounded column array, rejects invalid heights and checks
coordinates. Its vertical band obeys `VoxelSlice.MAX_HEIGHT` (128), with three air blocks above
each ground top. The request carries its generator version and rejects unsupported saved
versions before terrain allocation. `PlayerLayouts` returns immutable `StartSlot` lists for circle, river-bank and
opposing-line patterns; it checks the height field's dimensions and level clearance around
each start. A start's Y is the ground top plus one, relative to the manifest's Y band.

`content.MapManifest`, `StartSlot`, `TerrainJob` and `TerrainHash` remain the package contract.
Generation output supplies palette indices through `TerrainHash.Voxels`; an adapter in
`mod.server.content` converts it to the normal `MapPackage` tiles. Keep the existing package
loader/importer and its per-tick placement budget. A canonical identity covers the request,
terrain hash and semantic metadata in a specified order. Exclude timestamps and paths.

Persist map-local neutral entities in an optional `population` object in `MapManifest`
(default empty for old packages). Its resource-node and treasure entries name the existing
`TemplateId` and map-local position; yields remain in the content templates, not in a second
resource schema. Validate templates and coordinates at load. Include this object in the
semantic package hash; resolve yields against the match's pinned template set. The match
setup spawns these entries once, through the existing scenario/entity setup seam. Import
only places terrain; save restoration restores entity state and never reruns population.
Export, loader and generated-package adapter preserve the same object. T5/T9/T10 verify
export → reload → match parity for coordinates, resolved yields and exactly-one spawning,
including after save/reload and repeated import of terrain.

**Validation** reuses `MapChecker` (resources within 5%, start reachability, terrain jobs), with
a production adapter over generated or authored columns and navigation surfaces. Generation
fails with the seed and a bounded diagnostic when validation fails; no retry-until-valid loop.
Each script documents its terrain jobs. Fixed seed sets are versioned in tests.
The existing checker tests only start 0 → other starts. T4 strengthens it to mutual
reachability for every start and every mobility class: navigation links can be one-way.
An L1 asymmetric-ledge fixture must fail when a start is reachable only downhill.

**Authoring** extends `MapCommands` and `MapExporter`; preserve the old export overload.
Maintain per-author, per-world bounded draft metadata for bounds, starts and resource nodes.
Require creative/operator authority; validate loaded bounds and coordinates before capture.
Export includes authored metadata and its validation report, with no silent successful export
of an invalid arena. Reuse scenario/resource definitions rather than a second economy schema.

**Treasures** live in core match state with data-defined yields and stable IDs. Only a worker
contact in the authoritative economy phase can consume one; remove/mark consumed before
crediting resources. Save, hash and replay the state. Simultaneous contacts award exactly once.

**Setup** extends the current `SkirmishSetup` view-model and screen. One validated immutable
configuration reaches `MatchRules`, generated map request, team slots, civilisation choices
and AI configuration. Store versioned presets per profile with validation on load. Server
validates all client-supplied choices. Visibility retains M8's server authority.

**Tutorial** is a core step machine driven by observed actions/state, not UI timing. Hints
use `HintBook`/`HudOverlays`; every step can be skipped and pausing freezes simulation progress.
The mod adapter starts the authored tutorial scenario and renders the active objective.

### 1.3 Implementation findings

| ID | Finding | Consequence |
|---|---|---|
| F-01 | `MapExporter` already exports terrain but creates empty starts/waypoints | Extend it instead of building another exporter. |
| F-02 | `TerrainHash` covers voxel palette indices only | Preserve compatibility and introduce a separate semantic package identity. |
| F-03 | Existing architecture calls a captured world region `generated` | Seeded arenas still use the `package` import route; distinguish these sources in APIs. |
| F-04 | Navigation links are directed, while the existing checker starts only from slot 0 | T4 checks mutual start reachability, including a one-way ledge regression. |
| F-05 | Current packages have no resource-node/treasure population metadata | Add optional backwards-compatible population metadata and prove semantic export/reload/start parity. |
| F-06 | The manifest codec allows height 384, but navigation and match arenas cap it at 128 | Generation obeys the navigation cap and tests its accepted/rejected boundary. |

### 1.6 Differences resolved in M16

| ID | PERF-12 decision | Reason and check |
|---|---|---|
| D-07 | At 600 units the normal-speed workload gates A at p50 ≤ 5 ms and p99 ≤ 10 ms. The 2× stress run gates C at p95 ≤ 50 ms. | The M5 per-unit comparison is diagnostic. Section 17.3 applies normalization below 600 units. The M12 report validator checks the measured budgets for each workload. |
| D-08 | Each faction starts at target population and cap. Every measured tick checks living and used population, cap, overshoot and refill deadlines. | Combat losses can lower population until the next five-tick refill and its application tick. A fresh loss at the deadline may reopen it. Up to five unmeasured ticks outside budget E close the remaining deadlines. Any missed deadline or pending refill fails the run. |

## 2. Tasks and verification

Every task runs `verifyFast` after edits and `verify` before its green commit. Movement,
orders or tick changes also run `verifySlow verifySoak`; codecs/hot paths run the relevant
JMH comparisons. No tests are removed or thresholds raised. Sizes below are target lines.

| Task | Owner | Depends on | Deliverable and verifiable Done criterion | Target |
|---|---|---|---|---|
| T1 | Lead | Claim sent | This spec, traceability and dependency plan; `roadmap.py check` | 200 |
| T2 | Lead | T1, green baseline | Validated generation request, immutable height field and deterministic start layouts; focused L1 tests and `verify` | 300–600 |
| T3 | Lead/worker | T2 | Mainland generator, palette, resources, canonical package identity; same seed gives identical package hash in L1 | 600–1000 |
| T4 | Lead/worker | T3 | Production `MapChecker` adapter and reject-on-invalid generation; 100 Mainland seeds pass L1 fairness and reachability | 500–900 |
| T5 | Lead/worker | T4 | Generated package adapter and bounded match launch; L2 round trip and L3 generated arena | 500–900 |
| T6 | Lead/worker | T4 | River, Highlands, Forest and documented terrain jobs; 100 seeds/script pass L1 | 800–1400 |
| T7 | Lead/worker | T5, T6 | Fixed 200-seed AI-v-AI matrix/script and 20-seed L3 smoke/script; neither start wins >=121 | 500–900 |
| T8 | Lead/worker | T1 | Authored bounds, start/resource marking and export metadata; L1 validation and invalid-input tests | 600–1000 |
| T9 | Lead/worker | T8, T4 | Real-world validation and creative export/import parity; L3 valid/invalid authored maps | 500–900 |
| T10 | Lead/worker | T5 | Treasure data and authoritative once-only collection, save/hash/replay; L1 and worker-contact L3 | 600–1000 |
| T11 | Lead/worker | T5 | Full validated setup configuration and profile presets; every option round-trips to rules in L1 | 600–1000 |
| T12 | Lead/worker | T11, M11 contract | Setup screen/server integration including final AI personalities/levels; L3 all options and inspected L4 goldens | 600–1000 |
| T13 | Lead/worker | T9 | Tutorial state machine and hints for all six topics; L1 completion, pause and skip | 600–1000 |
| T14 | Lead/worker | T13 | Tutorial scenario and adapter; L3 completes every step, L7 novice protocol ready | 600–1000 |
| T15 | Runner/lead | T7, T10, T12, T14 | 384 generation and 512 four-player A–G/stress/performance evidence; no budget regression | 300–600 |
| T16 | Lead/reviewer | T15 | Demo chapters, cumulative gates, report and independent review; all findings addressed | 300–700 |

T12 also requires L2 round trips of every added `SkirmishSetup.WIRE` field through the real
codec, payload size caps, declared audiences and rejection of invalid values, followed by
L3 mock-player/server validation and L5. Client goldens and PERF-14/F each receive their own
measured verdict or explicit pending-consent entry; a pending client criterion does not
block headless task completion or the automated Done report. It remains visible in the
card's acceptance evidence and blocks Accepted as defined in ROADMAP's general rules.

The T16 cumulative ledger records command, revision, exit code, time and report for:
`gradlew verify verifySlow verifySoak` (including golden-journal replay),
`gradlew verifyPerf` (JMH comparison and headless perf scenes),
`gradlew :core:openingBalance :core:balanceMatrix :core:balanceSheet`, all additional
standalone automated gates listed in M0–M10 results, and M11's final gate inventory once
integrated. Before closure, compare that ledger against each earlier milestone spec's Done
gate; missing standalone runs are a failure, not an assumed pass from an aggregate task.
Run performance measurements alone. List client-only and manual criteria separately.

Implementation owners are assigned at execution. Workers own disjoint files and never commit
or update records. Runner is read-only tier C/low; implementation tier B/medium; independent
review tier B/high. The lead owns design, integration and each final verification verdict.

### 2.1 Progress

- [x] T1 · Specify M12 and dependency plan (2026-12-04).
- [x] T2 · Generation request, height field and player layouts (2026-12-04).
- [x] T3 · Mainland generator and package identity (2026-12-05).
- [x] T4 · Fairness and reachability adapter (2026-12-05).
- [x] T5 · Generated package import and match launch (2026-12-06).
- [x] T6 · River, Highlands and Forest scripts (2026-12-05).
- [x] T7 · Seed matrix, AI bias and L3 smoke (2026-12-06).
- [x] T8 · Authoring metadata and commands (2026-12-06).
- [x] T9 · Authored validation and export/import parity (2026-12-06).
- [x] T10 · Treasures (2026-12-06).
- [x] T11 · Setup model and profile presets (2026-12-06).
- [x] T12 · Full screen and M11 integration (2026-12-07; UI/server/L3/L4 verified).
- [x] T13 · Tutorial state machine (2026-12-06).
- [x] T14 · Tutorial runtime and headless completion (2026-12-06).
- [x] T15 · Generation and large-map performance gates (2026-12-06).
- [x] T16 · Demo, cumulative verification, review and report (2026-12-07; automated gates and review complete; external L7 novice and Mac budget F remain open).

## 3. Acceptance and traceability

| Card | Tasks | Evidence required |
|---|---|---|
| MAP-03 | T2–T5, T15 | Same package hash, <=5% resources, all starts reachable, 384² generation <60 seconds |
| MAP-04 | T6–T7 | Four scripts × three sizes; 100 fairness seeds/script; 200 AI games/script with neither start >=121 wins; 20 L3 seeds/script |
| MAP-05 | T8–T9 | Creative export/import identical; unreachable starts and imbalance reported |
| ECO-11 | T10 | Data yields; exactly-once collection; worker contact in L3 |
| MATCH-08 | T11–T12 | All options applied; per-profile presets; headless all-option run; inspected goldens |
| UI-18 | T13–T14 | Every step completes headlessly; named new player finishes in <20 minutes |
| PERF-12 | T15 | 512², 4×150 population; A–E/G and 2× stress C p95 <=50ms; prewarm <60 seconds; PERF-14 client budget F |

## 4. Risks and external acceptance

- Terrain symmetry can conceal path or tactical bias: independently run `MapChecker` and the
  fixed AI matrix. Fix generation instead of replacing failing seeds.
- Large output allocations: use one bounded height field and budgeted tile conversion; measure
  512² generation and prewarm separately from the running match.
- M11 AI personalities and levels are integrated and verified; external acceptance remains open.
- Client runs are announced, sequential and bounded; inspect every changed PNG. A missing
  display uses the documented CI route, never repeated blind runs.
- L7 needs a named novice and a timed playtest. Automated evidence cannot claim that result.
- The claim PR merge is not a prerequisite in this session; a hand-in PR and any merge still
  need the user's authorization under the current working preferences.

## 5. Results

`GeneratedMultiplayerScene` records `populationEveryTick` evidence for the sustained load; normal-speed budget A gates its median and p99, while the 2× stress run reports A and gates C. PR #77 review fixes cover preset recovery, arena allocation, treasure protection and tie-breaking, setup error handling, map diagnostics, the setup disclosure, and the decision and verification records; deferred follow-ups and owner acceptance are listed in the branch record.

The [M12 cumulative gate ledger](../testing/m12-cumulative-ledger.md) holds the complete table of verified cloud runs, artifact IDs, metrics, and external acceptance boundaries.

- **Pre-M11 integrated verification (`c88e15e3`, run [47709530494](https://github.com/o-e-lytvynskyi/strategos/actions/runs/47709530494)):** PASSED Spotless, ErrorProne, NullAway, ArchUnit, Python guards, and 4,536 JUnit tests across 575 XML suites (0 failures, 0 errors, 0 skips), including review-fix tests for arena slot preservation (`MatchRegistry.createGeneratedInArena`), multi-team victory validation (`FullSetupPlan` / `SkirmishScreen`), and overhanging voxel preservation (`GeneratedMapPackage`).
- **Slow, soak, and scale perf (`47700354166`, `47664454648`, `47583715686`):** `verifySlow` PASSED (`:core:slowTest` 61/61 tests + `:mod:runGameTestSlow` 46/46 tests including all 80 L3 seed imports across Mainland/River/Highlands/Forest with `-Xmx6G`); `verifySoak` PASSED (`:core:soak` 200/200 seeds + sharded `AiSoak` seeds 1–20 with 100% journal replay); M1–M10 `:mod:runGameTestPerf` PASSED (34/34 scenes in 3h12m); `PERF-12` PASSED all A–E/G, 2× stress (`1,199` units, C p95 `9.24 ms <= 50 ms`), `384^2` generation (`0.954 s < 60 s`), and `512^2` prewarm (`<= 2.74 s < 60 s`), with `coreStateMemory` at `16.38 MB` (`<= 67.1 MB`) and paired JMH vs `484b3cba` max `cand/ctrl = 1.022x <= 1.15x` (`47695470002`).
- **Map bias (`47572923928`):** Generator v2 passed all 22 strict matrix shards (800 AI matches across 4 scripts × 200 seeds: Mainland maxSideWins 24, River 23, Highlands 29, Forest 107 — all `<= 120`, 0 errors) plus 80 L3 physical seeds.
- **L4 visual scenarios:** `m12_tutorial` passed strictly (`47583719432`, normal NMSE `<= 2.56e-9 <= 1e-5`, all 3 altered rejected); `m12_full_setup` passed four strict Linux llvmpipe comparisons (`47583717507`, `47584434079`, `47585023782`, and post-review `47708190294`: all 5 frames `NMSE = 0.0`, all 5 altered rejected) against `mod/src/devtools/goldens/linux-llvmpipe/m12_full_setup/`, awaiting owner approval at PR hand-in.
- **Post-M11 verification (2026-12-07):** Full verify `47725091011` passed 4,439 tests; slow tests passed 74/74 core and 46/46 GameTests; paired JMH passed 32/32; balance, opening balance, 800+80 map bias, PERF-12 and strict L4 scenarios passed. Independent review approved after fixes. See the ledger for exact runs and artifacts. M11 PERF-11 remains open for its AI slice.
- **Card status:** `MAP-03`, `MAP-04`, `MAP-05`, `ECO-11`, and `MATCH-08` are `done`; `UI-18` (L7 named novice `< 20 min` playtest) and `PERF-12` (Mac client budget F) remain `in_progress`.
