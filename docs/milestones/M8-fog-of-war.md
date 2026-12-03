# M8 · Fog of war

Status: full runtime implementation authorized by the operator on 2026-12-01, with
the formal claim explicitly deferred until implementation is complete. The T1–T6
foundation claim was merged in PR #31 and is handed in as PR #61. M6 and M7 are
delivered; the runtime branch includes main c138b66e. Completion still requires all
original engineering gates and an honest final acceptance record.

## 1. Goal, demo and scope

Fair multiplayer fog: team vision, targeted tracking, last-seen building mirages,
guarded outbound channels and observed-only AI knowledge. Final demonstration:
two clients in a 2 v 2; allies share vision, enemies disappear from the entity
list, destroyed unseen buildings remain ghosts until scouted, and AI scouts starts.

### 1.1 Authority and prerequisites

The five cards in [M8](../roadmap/M8-fog-of-war.md), ADR-0016 and the cumulative
Definition of Done remain authoritative. The 2026-12-01 refresh includes main
`e18bcddb` and delivered M6 (PR #55), including `sim.vision.VisionGrid`,
`VisibilityIndex` and observed `AiView`. Consume these implementations; do not
duplicate them. M7 supplies diplomacy, recipient roles, commander gates and PERF-10.
The operator now authorizes T7–T12 on dev/lev1pes/m8 before submitting the claim.
This direct instruction overrides the normal pre-development claim wait, not the
acceptance criteria or the independent review/human merge boundary.

### 1.2 Traceability and acceptance matrix

| Card | Foundation | Final acceptance and integration tasks |
|---|---|---|
| FOW-02 | T2: direct shared vision/explored union and existing replication seam | T7: hidden enemy never paired, visible positive control, reveal ≤6 ticks, hide ≤15 ticks, allied vision, inventory without updatePlayer cancellation; T11: 4×150 budget A |
| FOW-03 | T3: immutable last-seen buildings and standalone stable-ID snapshot | T8: destruction unseen preserves memory; only observation changes it; real match save/load of memory and shared explored state; T12: minimap ghost golden |
| FOW-05 | T4: channel inventory and fail-closed decision contract | T9: one mock-player negative/positive pair per channel; existing L2 payload audience declaration check and explicit undeclared-type rejection; documented terrain/entity-ID leaks |
| AI-07 | T5: knowledge input with visible targets, remembered buildings and known starts | T10: never target unseen enemy; scout every start within 5 minutes; Normal beats Easy ≥124/200 seeded matches; L3 adapter checks |
| PERF-15 | T6: handoff and unchanged budget plan | T11: 20 minutes of 4×150 fog-edge combat within A–E, 2× stress C p95 ≤50ms, report vision/tracking/pairing costs; T12: PERF-14 fog scene |

### 1.3 Differences and implementation findings

| Item | Decision and reason | Final obligation |
|---|---|---|
| Partial opening | Owner authorized independent foundations before M6/M7 runtime | Full cards remain in_progress until integration acceptance passes |
| Solo fog | M6 is now delivered on the refreshed base | Consume its grid/hysteresis at T7 after the M7 recipient/diplomacy prerequisite lands |
| Memory persistence | Standalone codec over immutable observed records only, not MatchSnapshot edits | T8 wires save/hash/schema migration against actual merged persistence version |
| Audience guards | Pure decisions are not installed in the gateway yet | T9 wires every sender and proves real packets with mock players |
| Building handles | Handle uses generation bits; valid signed-negative building handles must round-trip. Reject generation zero/unit indices, not the sign bit | T3 pins signed handles and full generations; T8 integrates actual saved identity |
| Memory event order | Persist a global observation watermark and bounded clear markers at that watermark; clear wins over an observation of the same handle in the same tick | T3 older/same-tick regressions, independent same-tick handles and snapshot round-trip |
| Audit test input | Track the Markdown inventory as a Gradle test input so doc-only changes invalidate L2 results | Existing L4 smoke also validates the supporting build metadata; no golden promotion |
| AI public projection | UnitView includes a private order target even for a visible enemy; copy only whitelisted public target fields and expire targets by tick | T5 noninterference/stale-target regressions; actual AI-18 routing remains T10 |
| AI | Knowledge input remains a separate captured value; delivered AiView exposes observed enemy units but its UnitView includes private order fields | T10 projects public fields and applies M7 hostility/recipient policy; no scouting/balance claim from a contract |

No card criterion, timing target, threshold or baseline is removed or weakened.
PERF-15 stays specified while runtime cards may be in_progress for foundations.

## 2. Design and contracts

### 2.1 Team vision (T2)

`sim.replicate.TeamVision` implements existing `Visibility`. Constructor inputs:
participant count (1–16), the solo `Visibility` query, visible/explored cell queries,
and a directional `shares(source, viewer)` query. Queries must be immutable for
the tick. Self always contributes; only directly authorized sources contribute;
sharing is not transitive. Invalid/non-participant slots fail closed. An observer
is a separate recipient role, never an extra source. Owner/allied bodies whose
faction directly contributes vision are visible. Enemy visibility unions the
authorized solo views. Cell visibility/exploration uses OR, not addition.

This contract neither owns a grid nor runs the 10-tick hysteresis again. It reads
M6's already filtered unit visibility. At T7, freeze diplomacy for each tick and
compute changed viewer/unit pairs when either vision or sharing changes. Removing
sharing removes access immediately to that source's current query; permanent
exploration received earlier must be materialized into each recipient's saved M6
explored state before diplomacy changes. The contract itself is a stateless query.

### 2.2 Building memory (T3)

`sim.replicate.BuildingMemory` is an immutable, deterministically handle-sorted
snapshot with a persisted monotonic event watermark (including empty-site events). Nested `Seen` stores only handle, stable `TemplateId`, observed owner,
anchor/baseY/rotation, health fraction and observation tick. No queue, live
BuildingView, current enemy statistics or hidden state reference is retained.
Explicit `observe` replaces a record, while `scoutedEmpty` removes it only after
the adapter positively observes that remembered site empty. Missing from a live
building list is not evidence of an empty site. Hidden damage, capture, template
changes and destruction do not create observations. No last-seen units.

At one watermark tick, persist up to 4,096 sorted cleared handles separately from
remembered rows. Repeated clears are idempotent, and a clear rejects any later
same-tick observation of that handle, including after a snapshot round trip.
Independent handles can still update at that tick. Advancing the watermark drops
the prior tick's clear markers because older observations are already rejected.
The standalone codec's optional cleared field preserves older foundation records;
it does not change live MatchSnapshot or its schema.

The standalone codec round-trips the observed records with stable template IDs,
not session-local net indices. Reject negative ticks, invalid building handles, invalid owner,
rotation/health, duplicates and oversized collections. Capture snapshots by value.
T8 must scope memory by match and viewer, validate site emptiness against the
remembered footprint, handle replacement/generation identity, materialize shared
exploration, migrate saves and include gameplay-relevant memory in the state hash.
Rendering resolves the MIRAGE kind from stable identity; it never queries the
hidden live building to refresh remembered health/owner.

### 2.3 Channel guard contract (T4)

`sim.replicate.FogAudience` declares semantic channels and explicit recipient
evidence: member of this match, observer, owner, direct sharing, source/destination sight and remembered state.
Unknown channel IDs deny. Nonmembers deny even if other flags are true. Observers
are authorized only through explicit recipient classification. Hidden commanders
deny for enemies even when visible. Projectiles require either end visible.
Remembered building data uses its own last-seen channel and evidence; current
selection/HP channels cannot use that evidence. Known terrain/entity-ID side
channels are documented, not misrepresented as protected payloads.

The [outbound inventory](../design/m8-outbound-channels.md) lists every registered S2C type and vanilla route.
L2 compares the table to ModPayloads; its Markdown file is an explicit Gradle test input.
An exhaustive semantic-policy switch forces any new channel to acquire a decision.
Existing `PayloadAudienceTest` remains the L2 declaration gate. A pure channel
test proves decisions only; it cannot prove packet emission or vanilla backstops.

### 2.4 AI knowledge input (T5)

`sim.ai.ScoutKnowledge` accepts visible enemy observations, immutable building
memory and public map start positions. It exposes attack candidates only from
currently visible units through a public Target projection (handle, faction,
stable template and position); UnitView.target/private enemy orders are excluded.
Targets are available only for the captured tick; future thinks must recapture.
A remembered building is a scouting destination, never
an attackable handle. No MatchQueries/BuildingView/world reference is accepted.
Visited starts are derived from observations at the start during capture, not the enemy's
current position or a predicate invoked by later reads. The start-evidence predicate is
evaluated once at capture; unscoutedStarts() returns that immutable tick's result.
Deterministic map ordering and immutable copies prevent hidden mutation.
This is input preparation, not a second AI controller. It cannot grant a
reveal-map exception; the labelled top-level exception remains the existing D-19
rule for T10. Project genuinely observed-only inputs from delivered AI-18 at T10,
after the M7 hostility and recipient contracts are available.

### 2.5 Runtime integration (T7–T12)

T7 targets only flipped owned-body/viewer pairs every 5 ticks via ADR-0016's two
access transformers; never cancel updatePlayer. Verify the actual engine APIs in
the 1.21.1 sources, register inventory entries and keep the public move(viewer)
fallback. Re-pair chunk arrivals, stationary viewers and alliance changes. Run
compat including Moonrise. T8 publishes per-viewer memory/exploration deltas and
minimap ghosts. T9 audits every vanilla and custom path, including debug/operator
policy; one network gateway and no fog-bypassing sounds/particles/scoreboard data.
T10 routes ordinary AI commands through observed data and the normal validators.

## 3. Verification, risks and consent batch

Foundations: failing L1 tests first; `verifyFast` after edit batches, `verify` before
task commits. Codec behavior gets JSON round-trip and malformed-input L1 tests;
live NBT/save integration is T8 L2/L3. No new engine surface, hot kernel, tick,
order, movement or existing persistence codec edit. One existing bounded L4 smoke
validates T4's supporting Gradle test-input metadata; no visual features or goldens change.
If scope touches one, add its slow/soak/JMH gates before committing. Existing
L0–L5 in verify still run; never infer success from a zero exit without reports.

Final levels: FOW-02 L0/L2/L3/L5/L6, FOW-03 L0/L1/L3/L4,
FOW-05 L0/L2/L3/docs, AI-07 L0/L1/L3, PERF-15 L6/report. Integration runs must
exercise mock players with both positive and negative controls. L4: two static
scenes each, vanilla/Sodium/Iris, mirages and shared explored shroud, PERF-14 fog
scene. Batch bounded client windows under AGENTS.md; inspect every changed PNG.
L7: two-client 2v2 questionnaire and no open P0/P1 before final acceptance.

Risks: directional alliance semantics, stale observation reuse, entity generation
reuse, omission of a vanilla channel, unbounded save data and changing M6 contracts.
Default to deny on unknown recipients/channels; keep historical memory immutable;
resolve adapters against merged code rather than copying unfinished branches.
Owner decisions: any roadmap expansion, public release/name, final acceptance,
baseline promotion or merge. No such decision is needed for the assigned contracts.

## 4. Task breakdown

| Task | Depends | Size | Delivery and verification |
|---|---|---|---|
| T1 | assignment merge | ~220 lines | This full plan, cards and branch record; roadmap/claims checks, verifyFast, verify |
| T2 | T1 | ~300 lines | TeamVision and fake-input/real ReplicationService L1 tests; verifyFast, verify |
| T3 | T1 | ~350 lines | BuildingMemory stable-ID codec, hidden-change/re-scout/copy/invalid-data tests; verifyFast, verify |
| T4 | T1 | ~350 lines | FogAudience, exhaustive decision tests and outbound inventory; verifyFast, existing L2 audience gate, verify |
| T5 | T2, T3 | ~300 lines | ScoutKnowledge, immutable observed input and known-start tests; verifyFast, verify |
| T6 | T2–T5 | ~180 lines | Review, KB, AFTER inventory, results and partial hand-in; roadmap/claims/diff checks, verify |
| T7a | T6, merged M6/M7 | ~600 lines | Materialized team cells/unit sight from solo sources, received exploration provenance and generation-safe indices; L1 red/green, verify |
| T7b | T7a | ~400 lines | Human/AI query and command visibility contracts, explicit reveal/observer boundaries; L1/L2/L3, verify |
| T7c | T7a, verified engine API | ~900 lines | Two access transformers, exact flipped-pair and chunk-sent re-tracking with bounded fallback; L2/L3/L5, compatibility, verifySlow/Soak, JMH and L6 A |
| T8 | T7, current persistence schema | ~900 lines | Live memory/explored save/hash, migration and ghosts; L1/L2/L3, persistence fixtures, verify |
| T9 | T7, merged M5/M7 | ~1100 lines | Every channel adapter/backstop and packet controls; L2/L3/L5, verify |
| T10 | T8, AI-18 | ~900 lines | Integrated scouting/memory/difficulties; L1/L3, 200 seeded matches, verifySlow/Soak |
| T11 | T7–T10, PERF-10 | ~450 lines | 20-minute 4×150 + 2× stress; verifyPerf, JMH, costs report, unchanged A–E |
| T12 | T8–T11 | ~450 lines | L4 compatibility/goldens/PERF-14 fog scene, L7 questionnaire and final report |

Reassess each remaining task against the delivered APIs and split before implementation
if it exceeds 1,500 lines. Runtime implementation is authorized by the operator's
2026-12-01 instruction; the formal claim is intentionally deferred until completion.

### 4.1 Progress

- [x] T1 Specification and scope matrix
- [x] T2 Shared visibility policy
- [x] T3 Last-seen building memory
- [x] T4 Channel inventory and audience decisions
- [x] T5 Observed AI/scouting knowledge
- [x] T6 Foundation verification and handoff
- [x] T7 Team fog and targeted tracking integration (2026-12-02)
  - [x] T7a Materialized authoritative team vision (2026-12-02)
  - [x] T7b Query and command visibility boundaries (2026-12-02)
  - [x] T7c Targeted engine re-tracking and compatibility (2026-12-02)
- [x] T8 Live memory, persistence and minimap integration (2026-12-02)
- [x] T9 All-channel guards and mock-player integration (2026-12-03)
- [x] T10 Integrated AI scouting and balance (2026-12-03)
- [x] T11 Multiplayer fog performance (2026-12-03)
- [x] T12 Client compatibility and owner acceptance preparation (2026-12-03)

## 5. Results

T1 completed on 2026-10-28: full plan, all five cards mapped to final acceptance,
assigned T1–T6 and future unassigned T7–T12 separated, and all five card statuses
set to specified. No production or test source changed in T1. Owner requested stopping
after T1 and resuming with T2 the next day; this is not a foundation hand-in.

Validation: verifyFast 2m 49s; roadmap 245 cards/0 problems; claims 7/0 problems;
full serial verify 6m 8s, 1,310 core + 95 mod + 212 GameTests, zero failures,
errors or skips; smoke, restart and both arena markers all ok. The initial default
parallel verify failed the existing ProtectedBlockIndexTest timing ratio (4.977
against <3). Its report was preserved; one isolated diagnostic passed in 18s,
and full serial verification passed with unchanged tests and thresholds. This
shows measurement variability, not a proven root cause or a repaired test.

The serial verify exceeds the documented five-minute target; the branch file
records this for owner review. No check was moved, skipped or weakened. T1–T6
completion will mean foundations delivered only. Full M8 cards cannot be done
until their remaining criteria above pass. Record APIs and every AFTER marker
at the future hand-in.

T2 completed: direct directional TeamVision with four L1 tests, including real
ReplicationService filtering. verifyFast 2m 5s; serial verify 7m 37s. No runtime
wiring, tracking loop, grid or existing codec changed. AFTER-M6/M7 stay explicit.

T3 completed: immutable last-seen records, stable-ID bounded standalone codec and
persisted event watermark. Six L1 tests include stale events, signed generations,
malformed data, defensive copies and deterministic snapshots. verifyFast 2m 26s;
serial verify 8m 58s. Live match save/hash/minimap integration still waits.

T4 completed: exhaustive entity-channel decisions, 13-type S2C/vanilla audit and
L2 registry-to-audit coverage. verifyFast + targeted L2 3m 8s; full serial verify
7m 1s. Existing L4 smoke 49s, three frames inspected; Windows/NVIDIA has no
approved goldens, so only candidates were produced. No runtime senders changed.

T5 implementation passes verifyFast (1m 47s), including all four new AI cases.
Full verify failed at the unchanged ProtectedBlockIndexTest timing limit: ratio
3.219218, required <3. One isolated diagnostic passed, establishing variability
but no root cause or repair. Original reports are preserved in the branch log.
This is historical failed-run evidence. The delivered main base subsequently replaced
that timing assertion with structural coverage; this branch did not weaken the check.

T5/T6 completed 2026-12-01 on delivered M6. Independent review corrected mutable
start-evidence queries, same-tick cleared-memory resurrection and visible-enemy DETAIL
access, and refreshed the exhaustive audit to 14 S2C and eight C2S registrations.
The local red run reproduced the three regressions; targeted green passes 23 core and
one mod case. Unfiltered verifyFast passes in 3m18s (1,921 core cases), and full verify
passes in 5m50s (2,194 core plus 405 mod canonical cases), all zero failures/errors/skips.
Replay, harness, GameTests and all server smoke/restart/arena/jar guards pass.

Existing bounded L4 smoke passes in 37s. All three raw and normalized frames were
inspected, with five rendered units and a valid focused framebuffer. The [three
normalized candidates and result](../media/m8/foundations-2026-12-01/) are evidence,
not approved goldens: this Windows/NVIDIA platform has no smoke reference images.
No thresholds, baselines, runtime senders, live save schemas or state hashes changed.
The T1–T6 claim is ready for independent review. Full runtime cards remain in_progress,
PERF-15 remains specified, and unassigned T7–T12 await merged M7 and a future claim.

Completed hand-in [PR #61](https://github.com/o-e-lytvynskyi/strategos/pull/61), source
`6699c80b`, also passes automatic Verify
[46602925798](https://github.com/o-e-lytvynskyi/strategos/actions/runs/46602925798):
2,599 canonical cases, zero failures/errors/skips. Main's inherited M6 delivery-status
record remains the only known records-check problem; no other claim's record was edited.

### 5.1 Runtime implementation (T7–T12, 2026-12-02 to 2026-12-03)

- **T7–T8 (team vision, targeted AT re-tracking, building memory, schema 9 persistence):** Implemented materialized team sight/exploration projections (`VisionSystem`, `VisionGrid`, `VisibilityIndex`, `TrackerRefresher`, `FogGate`), live `BuildingMemories`, schema 9 `FogSnapshot` persistence and migration (`Migrations.LegacyFog`), pre-cap fog projection in `ReplicationService`/`Replication`, minimap ghost icons (`ClientMatchModel`, `RtsMinimap`), and L3 controls (`FogTests`). Merged `origin/main` (`7cd8bcd9` and `718ed2e1`, zero conflicts).
- **T9 (`FOW-05`):** Wired all-channel fog guards and backstops (`BodyEvents.onUnitSound` `PlayLevelSoundEvent.AtEntity`, operator-only `InspectCommands.showPath`, `HudMemory` sight-loss revocation, `CaptureRule` fog check, M9 `AFTER-M8` item #9 `strategos:territory` fog masking via `Replication.fogTerritory` + `TerritoryFeed`), completed the 22-S2C / vanilla audit in `docs/design/m8-outbound-channels.md`, and verified L2 `PayloadAudienceTest`/`FogChannelInventoryTest` plus L3 mock-player positive/negative controls (`verify.yml` run `46919976010`, 4,350/4,350 passed in 7m 34s; updated through `7da5fe10` with `UseAbilityRule`/`PlaceBuildingRule`/`BlockFell` guards in `verify.yml` `47196526812`, 4,367/4,367 passed in 9m 32s).
- **T10 (`AI-07`):** Implemented observed-only AI target projection (`ScoutKnowledge.Target`, excluding garrisoned units and private order targets), D-19 Hard-only `aiVision` gating (`ComputerPlayer.topDifficulty()`, explicit `Ownership.aiOmniscient` validator exemption alongside unconditional `!play.revealMap()` enforcement), building-memory destination aim (`Base.of` / `AiView.rememberedDestination`), early start scouting (`ScoutManager`, `AiMemory.SIZE = 39`, persisted `STARTS_SCOUTED`), and `ObservedAiTest` (4-start scouting <= 5 minutes under both `FOGGED` and `EXPLORED` + save/restore).
  - Cloud `:core:openingBalance` (1,000 seeded matches, fog on, conquest, 45:00 limit):
    - Initial run `46989555745` (`4de053b1`): `normal-easy` **179/200**, `hard-normal` **134/200**, openings `67 / 71 / 80`, starts `444 / 374`, conquest **81.8%**, median **35:22**.
    - Post-review run `47001195931` (`3a9de31e`, bounded `ScoutManager`): `normal-easy` **176/200** (target >= 124), `hard-normal` **129/200** (target >= 124), `rush-boom` **66/200**, `rush-balanced` **78/200**, `boom-balanced` **72/200**, starts **443 / 383** (max pairing start 97 < 121), conquest **82.6%**, median **35:09**, 0 failures.
- **T11 (`PERF-15`, automated L6 gate on `7da5fe10`):** Cloud `perf.yml(m8=true)` run `47196514618` (`7da5fe10`, `ubuntu-24.04`, `shell: bash`, AMD EPYC 7763 4 vCPU, `ciFactor=1`, unchanged budgets A–E, strict `tools/m8_perf_reports.py`):
  - **20-minute 4x150 fog-edge skirmish (`m8_fog`, `fogEdge=true`, `teamsLocked=true`, 24,000 samples, 1,361 unit replacements, 188 buildings at end, 14,982 cross-boundary hits, 1,406 cross-boundary deaths):**
    - Budget A: p50 **0.95 ms** (<= 5 ms), p99 **3.19 ms** (<= 10 ms), `aGrowth` **0.32x** vs M5 base.
    - Budget B: p95 **2.58 ms** (<= 17 ms).
    - Budget C: p95 **5.30 ms** (<= 23 ms).
    - Budget D: p99 **0.121 ms** (`m8_fog`) / **0.640 ms** (`path_budget_d`, foreign CPU 2.37%, <= 2 ms), order latency p95 **3 ticks**.
    - Budget E: **[9,508 / 9,004 / 6,977 / 7,489] B/s** across the 4 mock clients (<= 102,400 B/s).
    - Fog cost breakdown: vision (`VisionSystem.run`) p50 **91.0 us**, p95 **127.9 us**, mean **92.9 us/tick**; targeted re-tracking (`TrackerRefresher`) mean **49.1 us/tick**, active p95 **388.0 us** across **4,828 active refreshes**; pairing **26,766 targeted pairs** (**5.54 pairs/active refresh**, max **118/tick**).
    - Foreign CPU: **2.22%** mean (valid < 10%); save time **16.2 ms**.
  - **2x stress (`m8_fog_stress`, `fogEdge=true`, `teamsLocked=true`, 4x300 = 1,124 units, 6,000 samples, 1,200 cross-boundary hits, 29 deaths):** Budget C p95 **7.57 ms** (<= 50 ms); vision mean **106.8 us/tick** (p50 99.6 / p95 148.0 us); re-tracking mean **53.1 us/tick** (active p95 627.3 us across 1,200 active refreshes); **3,368 targeted pairs** (max 38/tick).
  - **JMH:** `:core:jmh :core:jmhSpeedRatio` PASS, speed ratio **1.623x** across **30 benchmarks**; **`VisionBench.moveAndRestamp` = 20.156 +/- 0.063 us/op** (down -61.3% from 52.063 us/op at `ee0566b7`; **1.138x** relative to M4 Pro baseline `10.911 us/op` normalized by the 1.623x host speed ratio).
- **T12 (Compatibility, L4 visual evidence, full-ci, demo chapter, independent & maintainer review fixes):**
  - **Server compatibility (`verify.yml`, `compatibility: server` — Lithium + ModernFix + FerriteCore):** run `46995115200` (`ee0566b7`) PASS in 8m 18s (**4,355/4,355** tests, 0 skipped, 0 failed). Moonrise is not pinned in `mod/build.gradle`'s compatibility catalog; the ADR-0016 `-Dstrategos.fog.useMoveFallback=true` fallback (`ServerChunkCache#move`) remains implemented and covered by tests.
  - **L4 `m8_goldens` (`m8_shared_shroud`, `m8_minimap_ghosts`, + `_2` frames):** Vanilla (`46995089140`, `linux-llvmpipe`) and Sodium + Iris (`46996611983`, `linux-llvmpipe-sodium`, `-Pcompat`, `93ffa636`) both PASS (`ok: true`, `sharedVisibleCells: 82`, `ghostCount: 2`, `trailExploredCells: 141`, `trailVisibleCells: 85`); all 8 captured PNGs were visually inspected (crisp shared team discs, dark enemy corner with zero territory leak, two dimmed enemy building ghosts under explored shroud, identical under Sodium+Iris). Golden promotion into `mod/src/devtools/goldens/` awaits owner approval (`FOW-03` remains `in_progress`).
  - **L4 `rts_frame_shroud` (PERF-14 fog scene):** Vanilla (`46993239968`) and Sodium + Iris (`46996622499`) completed all 5 windows (`onScreen: 200, selected: 100, barsDrawn: 100`, `hudDrawP50 1.71 ms / 1.18 ms`, `barsP50 0.22 ms / 0.16 ms`, `clientTickP50 1.77 ms / 1.50 ms`) with zero crashes. Because GitHub Actions renders on software `llvmpipe` (`frameP50 55.2 ms / 72.3 ms`, `clientTickP50 1.77 ms / 1.50 ms`), real-GPU verification is pending for ALL of budget F: frame p50 <= 16.7 ms, client-tick <= 1 ms, and "ours <= 3 ms" (`PERF-15` remains `in_progress`).
  - **`full-ci` (`nightly.yml`):** On `f6e9b249` (`47002322694`), `nightly` passed 290/290 (13m 3s) and soak 20/20 passed step 7 with deterministic hash replay (1,080,000 ticks), while the evidence step (`tools/ai_soak_reports.py`) is red, inherited from `main`'s M10 rename (`twenty_seeds_of_the_mirrors_across_the_levels`). On `7da5fe10` (`47196520439`), `validate-harness` PASS, `nightly` (`verifySlow` + `:core:soak` + `map_soak`) PASS (**290/290** in 13m 35s, L3 wall time 345.6 s), and soak 20/20 shards pass step 7 and fail step 8 on the same inherited `main` `tools/ai_soak_reports.py` mismatch.
  - **Demo chapter:** Added `TeamFogChapter` (`team_fog`, group `m8`, `fogged() = true`) to `DemoCatalog`.
  - **Independent review (`786caf8f..93ffa636`):** Identified 3 P1 and 4 P2 issues (fog command-validation oracles in `GuardRule`/`GarrisonRule` and unlocked fogged matches, fail-open `fogTerritory` on pristine grids, `WeakReference` hot-path allocation in `TrackerRefresher`, eager `fogTerritory` + global version leak in `TerritoryFeed`, unmasked `AiView.territoryOwner`, and enemy-count predicate in `M8GoldensScenario`), resolved in `3a9de31e`, `f6e9b249` and `cbb07a3b` alongside M10's `AFTER-M8` marker in `NightFactor.java` (zero `AFTER-M8` markers remain in code).
  - **2026-12-03 maintainer review fixes (`7da5fe10`, PR #66):** Added `UseAbilityRule` unit-target visibility guard; enforced `!play.revealMap()` unconditionally in `Ownership.enforcesTargetVisibility` with explicit Hard `aiVision` exemption (`Ownership.aiOmniscient`); masked unexplored enemy buildings in `Placing.world` (`PlaceBuildingRule`); routed `BlockFell` via `OutputAppliers` -> `FxKind.BLOCK_BREAK` / `Audience.SeesCell` -> `NetGateway.toVisibleEvents`; made `BodyEvents.canSee` fail-closed via `FogGate`/`FogAudience` and gated `TrackerRefresher` on idle-server allocation, post-apply view commits, and typed `==` helpers; filtered `BuildingMemories` to enemy buildings only and added incremental `VisionSystem`/`VisionGrid` projection; hardened `perf.yml` (`shell: bash`) and `tools/m8_perf_reports.py` assertions; kept `FOW-03`/`PERF-15` `in_progress`; and aligned `FogChannelInventoryTest` and docs. Cloud `verify.yml` `47196526812` (`7da5fe10`) PASS: **4,367/4,367** tests in 9m 32s (0 skipped, 0 failed; L3 wall time **149.766 s** <= 180 s budget).

## 6. Owner acceptance protocol (L7 two-client 2v2 questionnaire)

Human playtest acceptance has NOT been performed by the agent. To accept M8, run a 2v2 match on a dedicated server with two human clients on Team 1 (allied) versus two AI opponents on Team 2 under default Fog visibility, plus the GPU consent batch:

1. **Shared team vision (`FOW-02`):** Confirm Client A sees terrain, buildings and enemy units illuminated by Client B's units (and vice versa), both in the 3D world and on the minimap.
2. **Enemy entity removal (`FOW-02`):** Have an enemy army retreat into fog beyond both allies' vision. Confirm enemies vanish within ~1 second (<= 15 ticks) and do not appear in client entity lists/debug overlays (F3 / hitboxes) while fogged; confirm they reappear promptly (<= 6 ticks) upon re-entering sight.
3. **Last-seen building ghosts (`FOW-03`):** Scout an enemy barracks/house, pull back into fog, and destroy or damage it out of sight (or let an opponent demolish/change it). Confirm the minimap keeps the last-seen ghost icon until an allied unit re-scouts the full footprint, at which point the ghost clears. Save and reload the server mid-match and confirm shared explored terrain and building ghosts survive reload.
4. **Channel leak sanity (`FOW-05`):** While enemies move, fight or build in unexplored fog, confirm no enemy unit sounds, combat/ability particles, floating health bars, selection details or unexplored enemy territory borders leak through.
5. **Fog-fair AI scouting (`AI-07`):** Observe early-game AI opponents in the first 5 minutes; confirm they scout start slots with fast/early units rather than blindly targeting hidden armies, and play competitively at Normal vs Easy.
6. **GPU consent batch (`FOW-03.4`, `PERF-15`):** On a real GPU host (Vanilla and Sodium+Iris), run `m8_goldens` to approve golden promotion into `mod/src/devtools/goldens/` and run `rts_frame_shroud` to verify all of budget F on hardware rather than software `llvmpipe`: frame p50 <= 16.7 ms, client-tick <= 1 ms, and "ours <= 3 ms" (`llvmpipe` measured `frameP50 55.2 / 72.3 ms` and `clientTickP50 1.77 / 1.50 ms`). Both `FOW-03` and `PERF-15` stay `in_progress` until this consent batch and L7 acceptance complete.
7. **Defect gate:** Confirm zero open P0 or P1 bugs before marking M8 accepted.
