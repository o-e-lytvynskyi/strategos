# M16 · Hardening

## 1. Goal, scope and demo

The [17 cards](../roadmap/M16-hardening.md#cards) close defects and evidence gaps left by M0–M15.
The owner assigned the whole milestone on 2026-12-19. The baseline is main at `6d16574c`.
Repeat the M15 demo with `scripts/playtest.sh`. Order an enemy army through a defended wall with
a tower, then check passage with a friendly unit. Press V on the hero, move the hero and return to
the command view. Review the previous failures against the evidence in §5. M17 and the proposals
below the cards remain separate.

| Clarification | Reason and effect |
|---|---|
| QA-20 measures the level as well as the seed | The single-seed job currently uses local index zero every time. Match the unsharded run for all twenty games. |
| QA-20 and the milestone exit count runs of `nightly.yml` | The workflow is named `full-ci` and contains the `nightly` job. Require both green in each of three consecutive full runs on main. Preserve the maintainer trigger. |
| QA-24 separates triage from merge | Document each proposed disposition and its evidence. The owner merges or closes the bump PRs. |

## 2. Design, task dependencies and traceability

Each row is a task. The last column gives the additional checks from §3 and the estimated size
(S up to 400 changed lines, M up to 900, L up to 1,500). Keep pure moves separate from fixes.
Use the [architecture boundaries](../04-architecture.md#24-boundaries-and-how-they-are-enforced),
including core authority, ordered tick work and bounded jobs. Changes to the engine surface need
verified sources and an inventory test. Every “verify first” item gets a reproducer or counterevidence
before a fix. The [card criteria](../roadmap/M16-hardening.md#cards) apply in full.

| Task | Card | After | Change and decisive test | Checks · size |
|---|---|---|---|---|
| T1 | QA-20 | — | Match AiSoakSeeds and ai_soak_reports to real XML and level rotation. Reject stale cases, wrong mirrors and unused Python tools. Exercise the T7 manifest in verify. | P, J · S |
| T2 | QA-20 | T1 | Assign slow classes to six disjoint Gradle filters by measured cost. Check JUnit discovery, exact XML coverage and commit before starting AI jobs in nightly.yml. Keep the local full suite. | P, C, S, D · M |
| T3 | QA-20 | T1 | Separate prewarm and split perfLong across hosted runners in perf.yml. Check complete scene coverage, time and memory, preserve calibration. | P, F, D · M |
| T4 | QA-21 | T2, T3 | Sample DecayTests after replication, count ticks in LobbyPreparationTests and CameraTests, interleave mounted_cost and reproduce the smoke latch under load. | S, F, D · M |
| T5 | QA-22 | T1 | L1 compares fresh VisionSystem projections, fogged guard/build refusals, slice-free ReplaySeek, resting on/off, grid edits and slot reuse. Assert settlement in IdleBench. | C, F · M |
| T6 | QA-22 | T1 | L2 covers BodyEvents failure, TrackerRefresher applied, C2sHandlers errors and NetGateway reset. L3 drives BlockFell and both FogTests phases. Correct the outbound audit. | J, G · M |
| T7 | FOW-08 | T5, T6 | Bound canSee logging, contain tracker faults, remove the packet monitor, wrap the send operation. Check 32 senders, replay visibility, faction exemption, memory semantics and TeamVision parity. | C, J, G · L |
| T8 | NET-10 | T6 | Log damage refusals once per MatchRuntime and test sustained stale epochs against reconnect controls in NetIngress. | J · S |
| T9 | MAP-09 | T1 | Run authored parsing through server.jobs. Give FullSkirmishes a deadline, cancellation and stale-result guard. Exercise failure, disconnect, shutdown and template changes. | J, G · M |
| T10 | MAP-09 | T9 | Enforce map command ownership, permissions, cooldown and MapDrafts logout. Stage and sync MapExporter packages, inject failure before atomic publication. | J, G · M |
| T11 | MAP-09 | T9 | Move generated helpers to fixtures. Cover arena creation, personality validation, skipped preset round trips in FullSetupEditor, population and treasure reconciliation. | C, J, G · M |
| T12 | PERF-19 | T2, T3 | Count observed boundary transitions in PerfVerdicts. Reconcile VisionBench with the suite and validate M12 reports and D rows. Collect client and quiet-main evidence. | P, F, W · L |
| T13 | PERF-20 | T12 | Bound AiView visits, spatially prefilter TreasureStore.collect and compare static terrain page contents. Measure visits and scene costs against control worlds. | C, F, S · L |
| T14a | CORE-13 | T2, T3, T13 | Extract focused collaborators in MatchTerrain and MatchState. Compare restore and journal hashes. | C, S · L |
| T14b | CORE-13 | T14a | Split StrategyScript, QueriesImpl, AiView, Placing and Portals along existing method groups. Preserve deterministic iteration. | C, S · L |
| T14c | CORE-13 | T2, T3, T22 | Extract RtsMode, CommandCard, RtsHud and PlaySnapshot helpers. Compare client goldens. | C, G, W · L |
| T14d | CORE-13 | T4, T12, T14b, T14c | Separate PerfTests and PerfVerdicts helpers. Inventory all harness and production classes and enforce 800 lines in verify. | P, G, F · L |
| T15 | CORE-14 | T5 | Compare BuildingLife floor edits before and after restore, resolve civ-less palettes consistently, report kept GIVE_UP outcomes separately in the crowd soak. | C, S · M |
| T16 | BLD-18 | T1 | Share a faction doorway predicate between path expansion and motion. Exercise alliance changes and cached routes in WallTops tests and a hostile army in game. | C, G, S, F · L |
| T17 | ORD-09 | T1 | Exempt the issuing faction from AttackRule's locked-ally veto only for forced orders. Compare ally, self-target and normal orders. | C, S · S |
| T18 | UI-22 | T1 | Store validated catalogue data with replays and cover legacy defaults and custom rules in L2. | C, J · M |
| T19 | UI-22 | T18 | Decode outside the render loop. RtsMode owns progress, cancellation and discarding late results. | J, G, W · M |
| T20 | DATA-06 | T1 | Report unknown keys with paths, audit aliases, pin campaign carry-over semantics with tests, surface rejected arena bounds to the player. | C, J · M |
| T21 | CAM-08 | T1 | Bind CommanderService to an authorized live hero as observer. Test entry, movement, removal, disconnect and exit without changing authority. | J, G · M |
| T22 | CAM-08 | T19, T21 | Follow the body in first person and restore previous camera state, with L4 framing and exit checks. | G, W · M |
| T23 | QA-23 | T1 | Fix ADR numbering, links and statuses, M10 notes and PERF-11 evidence. Check index consistency and list leftover branches and worktrees. | P · S |
| T24 | QA-24 | T1 | Reconcile the current alert list with game pins and bump PRs. Feed reasoned exceptions to dependency-review and check every disposition. | P, D · M |

## 3. Verification

Run `./gradlew verifyFast` between edits and `./gradlew verify` before each implementation commit.
The [Done rules](../05-testing.md#definition-of-done) and cumulative gates apply throughout.

| Code | Command or evidence |
|---|---|
| P | L0 — `python3 tools/verify_tools.py`, `python3 tools/roadmap.py check` and `python3 tools/claims.py check --base origin/main` |
| C | L1 — `./gradlew :core:test` and a negative control for each guard |
| J | L2 — `./gradlew :mod:test` |
| G | L3 — `./gradlew :mod:runGameTestServer` and the relevant slow suite |
| S | `./gradlew verify verifySlow verifySoak`, including motion, order and tick changes. T4 also requires 20 full slow batches on CI and under local load. |
| W | L4 — bounded scenarios with `./gradlew :mod:runScenario -Pscenario.timeoutSeconds=600`, one at a time, inspect every changed PNG |
| F | L6 — `./gradlew verifyPerf`, `:core:jmh :core:jmhCompare` for hot paths, `:core:openingBalance` for outcome changes, ADR-0026 validity recorded |
| D | Direct links to passing hosted runs and artifact inventories at the tested revision |

### 4 Progress

- [x] T1 (2026-12-19)
- [ ] T2 — local 6/6 shards and 96/96 cases on 2026-12-19, hosted full-ci evidence pending.
- [ ] T3 — local prewarm 1,277 ms and 2,224,400 bytes on 2026-12-19, hosted perf evidence pending.
- [ ] T4
- [ ] T5 — L1 and jmhClasses pass. IdleBench timing remains part of the L6 run.
- [x] T6 (2026-12-19) — BodyEvents, TrackerRefresher, C2sHandlers and group restore at L2, BlockFell and periodic refresh at L3.
- [x] T7 (2026-12-19) — 32 senders, wrap inventory, AI and memory controls, terrain GameTests.
- [x] T8 (2026-12-19) — Damage log and stale epoch controls pass at L2.
- [ ] T9
- [ ] T10
- [ ] T11
- [ ] T12 — L0 checks eight M12 reports, suite coverage and the VisionBench gate. The measured fog edge, client and quiet-main runs remain open.
- [ ] T13
- [ ] T14a
- [ ] T14b
- [ ] T14c
- [ ] T14d
- [ ] T15
- [ ] T16
- [ ] T17
- [ ] T18
- [ ] T19
- [x] T20 (2026-12-19) — ScenarioKeys, ScenarioValidation and campaign diagnostics passed L1/L2, including malformed packs and bounds before queueing.
- [x] T21 (2026-12-19) — Six server GameTests cover the authorized camera, re-pairing, movement, exit, foreign heroes, removed bodies, faction change, logout and game mode change.
- [ ] T22
- [x] T23 (2026-12-19)
- [ ] T24 — inventory checked against GitHub on 2026-12-19. Owner disposition of #48–#52 and post-update gates remain open.

## 5. Acceptance, risks and owner inputs

- [ ] All 17 cards have evidence for every criterion, including negative controls for QA-22.
- [ ] The cumulative local suites and CI verify, verifySlow and verifySoak pass. Preserve three
  consecutive green full runs on main, including nightly, plus the hosted perf result.
- [ ] The owner reviews the defect list and checks BLD-18 and CAM-08 in the demo.

A missing artifact invalidates a run. If a runner remains too slow, partition work further and keep
the same limits and total workload. Preserve the previous package on export failure. Reject an
unreadable replay with a diagnostic. Keep the last working camera when a binding fails.
Batch T19, T22 and T14c client checks separately from performance runs. The owner controls quiet
Mac availability, remote branch retirement, merges, hosted gate triggers and final acceptance.

## 6. Results

Record actual timings, deviations and remaining evidence here at hand-in.
