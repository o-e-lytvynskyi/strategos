# State

The project-wide picture, kept by the maintainer and updated at merges. Who works on what is in the branch files, one per claim ([branches/](branches/README.md))
(`python3 tools/claims.py list`); live progress is in each developer's branch file ([branches/](branches/)). The session
log is in [worklog.md](worklog.md); the work procedure is the `strategos-dev` skill (`.claude/skills/strategos-dev/SKILL.md`).

**Last update:** 2026-12-18 · **Owner last seen:** 2026-12-18 · **Milestones done:** M0–M15 (M0 accepted; M14 without Part E) · **Open for claims:** none (M16 and M17 proposed, items 43 and 45)

## For the owner

Answer in chat or here; the next session applies the answers.

1. **For your information: the licence is decided (D-07, 2026-10-25).** PolyForm Noncommercial 1.0.0
   ([LICENSE](../LICENSE)): all rights stay yours; personal and other non-commercial use is allowed; contributions are
   voluntary and licensed to you under [CONTRIBUTING.md](../CONTRIBUTING.md) so the terms can change at the full
   release. "Strategos" stays the working title (D-21 open).
2. **The M0 demo, whenever you want it.** You accepted M0 on 2026-10-22 without playing it, so nothing is waiting. The
   demo stays ready: `scripts/playtest.sh`, then the steps in [testing/playtest.md](testing/playtest.md). Its first
   use confirms ADR-0022, the one thing your acceptance left open.
3. **Open decisions,** none urgent:
   - D-03 civilisation themes: the first civilisation is Roman antiquity (the owner, 2026-11-22, in the M7 session); M10 moved the second civilisation and the remaining themes to M14;
   - D-20 (hosting): decided — a dedicated server plus LAN, one active match (the owner's word in the M7 session, 2026-10-30; confirmed 2026-12-01).
   - D-21 public release and name (first public release);
   - D-06 map generation (M12).
4. **The M2 demo, when you have an hour (T22's last part, L7):** [milestones/M2-command.md §1.3](milestones/M2-command.md):
   `scripts/playtest.sh`, `/strategos match create map strategos:proving_ground`, `/strategos match join 1 0`,
   `/strategos spawn strategos:unit/infantry 30 0` and `... 30 1`, then box-select, Ctrl+1, attack-move with Z and a
   right click, V into first person, R (follow), G on an enemy, V back; the questionnaire in
   `docs/testing/playtest.md`.
5. **The M1 demo, whenever you like (L7):** [milestones/M1-movement.md §1.3](milestones/M1-movement.md): an Arena
   world, `/strategos match create map=strategos:proving_ground`, `/strategos spawn strategos:unit/infantry 200`,
   F8 for the movement overlay, `/strategos order move @units waypoint=far_side`, then the questionnaire. (The
   infantry are spearmen since M2; 200 of one faction do not fight.) That session confirms ADR-0022.
6. **Optional reviews:**
   - the card refinements made after the approval
     ([design/roadmap-changes.md §8](design/roadmap-changes.md));
   - the promo draft ([promo/roadmap-announcement.md](promo/roadmap-announcement.md)).
7. **The M3 demo, when you have half an hour (decision gate 3, L7):** [milestones/M3-first-loop.md §1.3](milestones/M3-first-loop.md):
   `scripts/playtest.sh`, then `/strategos skirmish strategos:proving_ground observe seed=3` to watch two bots,
   or `/strategos match create map strategos:proving_ground`, `/strategos match join 1 0` and
   `/strategos match scenario strategos:first_loop` to play slot 0 against the bot (its slot is `ai:first_loop`);
   then the questionnaire in `docs/testing/playtest.md` with **"would I play another?" and its reason**. A "no",
   or any score of 2 or less, sends pacing and readability back for tuning. M3 is Done; only this makes it Accepted.
8. **Needs your word: the per-unit perf base** (M4 T21–T22). With the workers gathering and on map v3, the first loop
   costs 11,648 ns a unit at budget A's p95, twice M1's crowd soak of 600 walkers that PERF-06.2 compared it with; a
   replay of the same match in L1 has the core's step at 0.37 ms at p95, so the server's figure is mostly its
   surroundings. I made the first loop's own run both soaks' base, and M4's economy soak (316 units, five
   constructions, two repairs) reads 0.59 of it, every other budget held ([perf/economy-m4pro.json](../perf/economy-m4pro.json),
   [perf/first-loop-m4pro.json](../perf/first-loop-m4pro.json)). That changes a gate's base, which the work rules
   leave to you: say «оставь» to keep it, or «верни M1» to compare with M1 again, which leaves PERF-06.2 red until
   the first loop is made cheaper on the server.
9. **The M4 demo, when you have forty minutes (L7):** [milestones/M4-economy-and-construction.md §1.3](milestones/M4-economy-and-construction.md).
   `scripts/playtest.sh`, then `/strategos skirmish strategos:proving_ground observe seed=3` to watch two economy
   bots lay out their towns (the skirmish now plays `economy_loop`), or `/strategos match create map strategos:proving_ground`,
   `/strategos match join 1 0` and `/strategos match scenario strategos:economy_loop` to play slot 0 against it. Then:
   two workers to the iron mine (its look changes at 75 %) and two to the quarry; slaughter a sheep and gather it;
   build a farmstead and toggle its auto-reseed; a barracks on the slope by the river; three houses Shift-placed for
   the same builders, the third cancelled half built (its refund); a batch of five spearmen (Shift on the button);
   when the bot's wave burns a house, right-click it with workers to repair it; `/summon tnt` beside the town and a
   piston against a wall (nothing changes); save and quit mid-match and reload (it resumes paused, as it was); then
   the questionnaire in `docs/testing/playtest.md`. The map has no rock outcrop: outcrops are tested on their own
   (ECO-07). M4 is Done; only this makes it Accepted.
10. **A watched demo of every mechanic, whenever you like (no setup):** ask «покажи демо» (or «покажи новое», or
   name the mechanics) and the session opens the game window and narrates in the chat. Or run it yourself:
   `./gradlew :mod:runScenario -Pscenario=demo -Pdemo=all -Pscenario.timeoutSeconds=3600`. Twelve chapters, about
   six minutes in all: crowd round a wall, attack-move and melee, wood and berries, livestock, mines and quarries,
   fields and reseeding, one builder against five, a barracks on a slope, damage and repair, TNT and a piston, a
   batch to a rally point, the computer building its base. `-Pdemo=new` shows only what you have not seen at its
   current version (kept in `~/.strategos/demo-seen`); `-Pdemo=m4` or `-Pdemo=crowd,melee` picks, `-Pdemo.skip=`
   leaves out; `-Pdemo=list` lists them. It does not replace the L7 demos above, which are play, not watching.
Items 11–22 come from the M5 branch file's "For the owner" 3–14; references inside M5 text use the branch's numbers (branch n = item n + 8).

11. **M5 (dev/o-e-lytvynskyi/m5):** Commit 287bf54 on this branch contains the home-directory JVM path in one re-taken perf/baseline-m4pro.json row; cc04642 removes it. The history is pushed and is not rewritten (AGENTS.md); the repository is private. Nothing needed unless the history should be scrubbed before any visibility change.
12. **M5 (dev/o-e-lytvynskyi/m5):** Obsolete: `dev/o-e-lytvynskyi/fix-main` (one docs commit 526dc72 proposing a release of lev1pes's fix-main, made moot by PR #21) and the local worktrees `strategos-fix-main`, `strategos-m5-content` (its T3b.2 draft is now in 95484c3) and `strategos-m5-control`. Recommend deleting them; left in place until you say so.
13. **M5 (dev/o-e-lytvynskyi/m5):** Done 2026-10-28 (b): `SpatialBench.rebuild1000` is bimodal across JMH forks on this Mac: twice today one fork read 7.4–7.7 us while the other read 4.8 (baseline 4.79), failing the 15 % gate on the average; each single rerun passed with both forks at 4.7–4.9. No code touched the spatial index. Options: (a) leave it — a red run is rerun once by the rule (current); (b) give that benchmark more forks so one outlier fork cannot carry the average (a measurement change, your call); (c) investigate the bimodality (memory layout of the grid arrays). Recommend (b) with 5 forks for this benchmark only.
14. **M5 (dev/o-e-lytvynskyi/m5):** Done 2026-10-28: replicate each unit's stance to its owner so the card's active stance is always right (now it shows the stance the player's own card last sent, else the template's). A small protocol addition; not in the approved cards' wording, so it waits for you.
15. **M5 (dev/o-e-lytvynskyi/m5):** Done 2026-10-28 (ring spacing by body width; stand-still 84 → 46 ticks): in duels a horseman sometimes stands ~80 ticks beside the back-rank archer it is focused on before striking. Probably a melee chase/ring-slot detail for the large class; to look at with T13's battle AI unless you want it earlier.
16. **M5 (dev/o-e-lytvynskyi/m5):** Done 2026-10-28 in part (gatherer ratio 7 : 11; trees on the proving ground still run out): from T9, the battle bot (T13) now weighs strength against defence and pulls back a doomed wave; the economy bot's wood-starved late economy (24 workers, other stocks in the thousands) remains — a candidate for AI-02's next tuning, not M5 scope.
17. **M5 (dev/o-e-lytvynskyi/m5):** Horsemen cannot damage buildings (no `Attack/Structure` torch; only spearmen burn buildings, CMB-03). Recommend keeping it: the horseman is the raider of workers and archers, the spearman takes buildings. Say if cavalry should carry torches too.
18. **M5 (dev/o-e-lytvynskyi/m5):** Performance watch for M6: the battle soak's per-unit A is 1.139 × M4's (gate 1.15) and its cost is movement and unit AI, not combat; 300 units crowding a ford in one burst can stall one large unit past the stuck invariant. Both are inputs for M6's spec health check, not M5 blockers.
19. **M5 (dev/o-e-lytvynskyi/m5):** Done 2026-10-28 (b): the battle bot could not finish a match against itself: after the first waves annihilate each other only archers remain, which cannot burn a centre, and the bot's wood no longer buys spearmen. Options: (a) leave it (the scenario is player against bot, which ends); (b) keep a spearman reserve for buildings and train spearmen late (a small T13-scope change). Recommend (b) in M6's first tasks, together with item 8's wood starvation.
20. **M5 (dev/o-e-lytvynskyi/m5):** Done 2026-10-28 (b, interleaved; 0.294–0.297 of 0.30): `perftests.idle_300_costs_a_third` fails on main itself on this Mac whenever other apps load the CPU (0.31–0.35 at foreign CPU 0.11–0.13; 0.155 at 0.004), though its foreign-CPU guard only invalidates above 0.25. Options: (a) run perf only on a quiet machine (as now); (b) lower the guard's invalid line for this ratio test, or measure idle and walking interleaved in one run so both halves see the same load (a measurement change: yours). Recommend (b), interleaved.
    2026-10-30: [ADR-0026](adr/0026-perf-measurement-validity.md) ([PR #41](https://github.com/o-e-lytvynskyi/strategos/pull/41), [PR #45](https://github.com/o-e-lytvynskyi/strategos/pull/45)) now attributes such runs: on this Mac a run above 7.5 % foreign load (0.11–0.13 is 11–13 %) is `invalid environment`, not a failure; nothing further is needed unless you want more than (b).
21. **M5 (dev/o-e-lytvynskyi/m5):** `perftests.first_loop_soak`'s per-unit A gate (base 11,648 + 15 %) lies inside this Mac's run-to-run spread on unchanged code (11,123–13,399 ns, foreign CPU 0.10–0.14), so it will fail now and then without a code change. Options: (a) keep it and rerun once on a red as the rule allows; (b) re-measure the base as the median of several runs on a quiet machine (a baseline decision: yours). Recommend (b) before M6's first perf gate.
    2026-10-30: under [ADR-0026](adr/0026-perf-measurement-validity.md) ([PR #41](https://github.com/o-e-lytvynskyi/strategos/pull/41), [PR #45](https://github.com/o-e-lytvynskyi/strategos/pull/45)) the runs quoted here (foreign load 10–14 %) would be `invalid environment`, above this Mac's 7.5 % limit; whether the spread stays inside the gate on valid runs is not yet measured. The base decision (b) is still yours.
22. **M5 (dev/o-e-lytvynskyi/m5):** Demo for your playtest: `scripts/playtest.sh`, then `/strategos match create map strategos:proving_ground`, `/strategos match join 1 0`, `/strategos match scenario strategos:battle_at_the_ford` (spec §1.3); the M5 chapters alone: `./gradlew :mod:runScenario -Pscenario=demo -Pdemo=m5 -Pscenario.timeoutSeconds=1200`. Your verdict (win once, lose once, the questionnaire, the silhouettes at 60 blocks for UNIT-07 check 4) goes into the spec's Acceptance.
Items 23–25 come from the branch files of perf-validity, perf-validity-b and netty-advisories, merged without their records; folded on 2026-10-30. Item 26 comes from M6's branch file, folded on 2026-12-01.

23. **perf-validity (#41):** `CameraTests` (an L3 GameTest in `verify`) asserts that coverage after a camera jump takes at most 3,000 ms of wall time — generous, but wall time without a load guard; the same check in ticks would be load-proof. Not changed (it is a card criterion); say if it should move to ticks.
24. **perf-validity-b (#45), for your veto only:** the perf validity limit is `min(10 %, 0.9 / N)` of the machine's CPU, 7.5 % on this Mac ([ADR-0026](adr/0026-perf-measurement-validity.md) round 5): a simulated typical desktop (browser with video, chat, messenger, two editors) reads 4–6.5 %, one busy CPU at least 9.10 %. It replaces QA-07's 25 %. Nothing needed unless you veto.
25. **netty-advisories (#43), for your information:** the 38 known advisories in libraries pinned by Minecraft 1.21.1 and NeoForge's build (Netty, LZ4 Java, Commons Compress, Log4j, Guava and others) are not fixed, only no longer reported on every pull request; they are judged again when Minecraft or NeoForge moves ([security.md](security.md)).
26. **M6 (dev/o-e-lytvynskyi/m6-t2-t17): your part of the MVP gate** (QA-13.7): the playtest protocol in docs/testing/playtest.md — one match per AI level (Easy, Normal, Hard) and one on a dedicated server (`scripts/playtest.sh`); M6 is Accepted after it.
27. **The M7 demo (L7), when you have an hour:** [milestones/M7-multiplayer.md §1.3](milestones/M7-multiplayer.md) — a team skirmish with two clients; M7 is Accepted after it.
28. **M9 and M10: the demo and the playtest** (their L7). `scripts/playtest.sh` for a free game, or the chapters in a
    window: `./gradlew :mod:runScenario -Pscenario=demo -Pdemo=m9,m10 -Pscenario.timeoutSeconds=3600` (or ask «покажи
    демо»). Then the questionnaire in `docs/testing/playtest.md`; both milestones are Done, only this makes them Accepted.
29. **M9, M10 (dev/o-e-lytvynskyi/m9, m10): JMH.** `perf/baseline-m4pro.proposed.json` adds `BorderBench.extractSection`
    (M9): recommended, rename it over the baseline. Three benchmarks had no verdict after M10 T32 (foreign load 11–12 %
    with the screen on): `./gradlew :core:jmh :core:jmhCompare` with the screen asleep. Nothing is blocked.
30. **M9 (dev/o-e-lytvynskyi/m9): long runs, [PR #57](https://github.com/o-e-lytvynskyi/strategos/pull/57).** The
    unsharded AI soak no longer fits its 4-hour task limit (20 seeds at 12–15 min); the sharded soak is in that pull
    request: finish it or close it. Update 2026-12-08: PR #57 was closed unmerged on 2026-12-04; the branch
    `dev/o-e-lytvynskyi/long-runs` stays on `origin` (self-hosted runner trial) until you decide.
31. **M9 (dev/o-e-lytvynskyi/m9): proposal, an owner banner on buildings.** A captured building shows its owner only on
    the minimap and the capture bar; a banner would add scope (a card).
32. **M10 (dev/o-e-lytvynskyi/m10): PERF-14's M10 results** in `perf/client/m4pro.json` wait for your approval as
    baselines (PERF-14.2); every budget holds.
33. **M10: the default civilisation's name** in game, "Settlers" (one lang key): veto or rename at any time.
34. ~~**M10: M11's seven cards are `proposed`.**~~ Done: approved 2026-12-04; M11 merged 2026-12-06.
35. **M10: Dependabot** reports 36 alerts on `main`'s dependencies (1 critical, 16 high); five bump pull requests
    (#48–#52) are open.
36. **M10: two meanings of "civilisation".** M7's lobby picks an art style per seat; M10's civilisation is the
    gameplay record. They do not collide now; when M14 adds the second civilisation (CIV-02) the lobby should pick
    M10's and its art follow. Recommendation: a card for M14.
37. **M8 Fog of war: merged 2026-12-04** ([PR #66](https://github.com/o-e-lytvynskyi/strategos/pull/66), with PR #61's
    T1–T6). The 2026-12-03 review sent it back; the re-review of 2026-12-04 found majors 1–6 fixed and nothing new that
    blocks; the owner merged it. Still yours:
    - **L7 two-client 2v2 playtest** (spec §6) and the **GPU consent batch**: `m8_goldens` promotion and budget F on a
      real GPU (frame p50 ≤ 16.7 ms, client tick ≤ 1 ms, "ours" ≤ 3 ms; llvmpipe gave 1.77 / 1.50 ms). FOW-03 and
      PERF-15 stay `in_progress` until then; Accepted waits for both.
    - **Minors A–J of the re-review** (an untested `BlockFell` route, `FogGate` allocating per `broadcastToPlayer`, stack
      traces logged per failed call, no tests of the fail-closed paths or of the projection cache, `lastSeenTick`
      semantics, test-only `TeamVision`, PERF-15 counter names, a few nits): recommendation, one `fix-m8-followups`
      claim, open to anyone.
    - **For your veto:** command target visibility is enforced whenever `!revealMap`; a Hard AI with `aiVision` is
      exempt, keyed by faction (a human in such a faction is exempt too). `Placing.world` still answers for enemy
      buildings on explored ground, which the review files under FOW-06 (M15): that card should name `Placing.world`.
    - Moonrise is not pinned in the compat catalog; the ADR-0016 move fallback is implemented and tested (FOW-02).
    - A quiet-machine `jmhCompare` on `main` is still to run: the local re-review run was invalid (foreign CPU load),
      though `VisionBench.moveAndRestamp` was back at 1.05× the baseline.
38. **fix-main, claimable by anyone:** `tools/ai_soak_reports.py` (and its test) still expect
    `twenty_seeds_of_normal_against_normal`, which M10 renamed to `twentySeedsOfTheMirrorsAcrossTheLevels`, so
    full-ci's AI-soak evidence step is red on every branch although the shards pass (runs 47002322694 and
    47196520439, "expected exactly one AI soak case").

39. **M11 Adaptive AI: merged 2026-12-06** ([PR #75](https://github.com/o-e-lytvynskyi/strategos/pull/75); records
    folded 2026-12-08). Six of seven cards `done`. Still yours or for your information (numbers from its
    [branch file](branches/o-e-lytvynskyi-m11.md) "For the owner"):
    - **PERF-11** stays `in_progress`: re-based on your word of 2026-12-08 (AI phase p95 ≤ 2.5 ms, the longest slice
      reported only); it closes on a fresh `m_11_ai` run on `main` (item 41).
    - For information: the AI expands late (5); AI-13 at home is M3's defence (6); the depth block stays off in the
      shipped script (7); the personalities are not balanced against each other (8); `weaker_battle` stays open (9).
    - Known follow-up for after M12: split `MatchRegistry` and `NetGateway` (3) — M12 has merged, so it is claimable.
    - The M11 demo and playtest (L7), with item 28.
40. **M12 Maps and game setup (`lev1pes`): merged 2026-12-07** ([PR #77](https://github.com/o-e-lytvynskyi/strategos/pull/77)).
    MAP-03–05, ECO-11, MATCH-08 `done`; UI-18 and PERF-12 `in_progress`. Its developer asks (from its
    [branch file](branches/lev1pes-m12.md) "For the owner"):
    - **CI capacity:** `:core:slowTest` (37 classes since M11) hits its 20-minute timeout on 2-vCPU runners: a checked
      shard selector in `nightly.yml`, or a raised timeout? Recommendation: shards (no weakened check).
    - **PR #77's minors as follow-up claims** (async map loading and a `pending()` deadline, `/strategos map`
      permissions and eviction, an atomic `MapExporter` swap, test-only `createGenerated*` helpers, eager personality
      validation): open to anyone as one `fix-m12-followups` claim.
    - **Goldens:** sign off Linux `m12_full_setup` (with the new `m12_setup_slots.png`) and `m12_tutorial`; refresh and
      sign off the Mac `m11_goldens` for the tabbed setup screen.
    - **PERF-12:** Mac client budget F (PERF-14's harness). **UI-18:** the timed novice L7 playtest
      (`docs/testing/tutorial-l7-protocol.md`).
    - `perf/jmh-suite.json` omits `BorderBench.extractSection` (item 29).
41. **M13 Open world: merged 2026-12-08** ([PR #78](https://github.com/o-e-lytvynskyi/strategos/pull/78)). MAP-06,
    CORE-09, PATH-13, MATCH-09, AI-16 `done`; PERF-13 `in_progress`. Your answers of 2026-12-08 are applied (its
    [branch file](branches/o-e-lytvynskyi-m13.md) "For the owner"). What they leave to do:
    - **A quiet-Mac batch on `main`, on your go:** the JMH re-baseline of `perf/baseline-m4pro.json` (your (a): the
      drift is the machine's, `publish1000` +17 % with `MatchBus` unchanged since M0), and the fresh `m_11_ai` run
      that closes PERF-11. Both need the Mac quiet for about an hour.
    - **PERF-13's cap variant** (`m_13_open_world_cap` A p99 10.41 of 10 ms): your (a), halo strips persisted in page
      summaries, as a follow-up card — proposed for M14's spec.
    - **M12's map import lights per block** (light settles tens of seconds after the import): a follow-up card, on
      your word — proposed for M14's spec, or for M12's developer.
    - **The M13 demo:** `./gradlew :mod:runScenario -Pscenario=demo -Pdemo=m13 -Pscenario.timeoutSeconds=900`
      (about 3 minutes), and the survival session of [spec §1.3](milestones/M13-open-world.md#13-demo-script-l7-the-owner).
42. **M14 Expansion: merged 2026-12-11** ([PR #83](https://github.com/o-e-lytvynskyi/strategos/pull/83), d71c5681;
    records folded 2026-12-18). Parts A–D, 28 of 33 tasks: ECO-12, ECO-13, CMB-14, CMB-15, BLD-14, TERR-04, MATCH-11,
    ORD-08, PATH-14, UNIT-08, PERF-18 `done`; MATCH-10 and MATCH-15 `in_progress` (goldens). Part E (T27–T31: CIV-02,
    ART-04, CIV-03, ART-05, QA-16's matrix) is the claim `m14-civs`. Gates at the hand-in: `verify verifySlow verifySoak`
    green at 99c00060; PERF-18 `m_14_expansion` A p99 2.40 ms, C p95 7.38 ms; `jmhCompare` green. Yours (numbers from
    its [branch file](branches/o-e-lytvynskyi-m14.md) "For the owner"):
    - **D-03, the themes of civilisations 2–4** (1, 13): recommended Gauls, Carthaginians, Hellenes; `m14-civs` waits
      for it.
    - **Veto window on the M14 design** (2): spec §1.6 rows 6–14 (heroes, victory timers, decay to Gaia, trade
      formula, neutral relations, shared vision).
    - **Goldens:** approve `m14_goldens` on macOS (10).
    - **The demo** (12): `./gradlew :mod:runScenario -Pscenario=demo -Pdemo=m14 -Pscenario.timeoutSeconds=1200`.
    - Its proposals (the AI playing M14's mechanics; open wall-tower stairs; the commander's `V` view; Dependabot;
      PERF-11 closable; perf CI time) are in M16 (item 43) or its "Not in this milestone".
43. **M16 Hardening: proposed on your word of 2026-12-18** («запиши все находки по всем проблемам … как что-то типа
    майлстоун с решением всех проблем»). Every problem found while M0–M15 were built and reviewed and still open on
    `main` at `2d47bd8e`, checked against the code, is in [roadmap/M16-hardening.md](roadmap/M16-hardening.md): 17 cards,
    66 card-days at most (CI gates green on CI, flaky and wall-clock tests, the reviews' test gaps, fog and net
    cleanups, M12 map minors, honest perf evidence, class sizes, wall-tower stairs, the commander's `V` view). Its last
    section lists what is product scope instead (the AI using M14's mechanics, personality balance, the `depth`
    block, Part E after D-03, QA-14). Your word: approve the cards (all, or some), and open M16 for claims.
    Recommendation: approve all; QA-20 first. "Known follow-ups" below is kept for history; its open items are in M16.
44. **M15 Long tail (`lev1pes`): merged 2026-12-18** ([PR #82](https://github.com/o-e-lytvynskyi/strategos/pull/82),
    2d47bd8e; records folded the same day). 18 of 18 tasks: scenarios and campaigns, full-match replays with seeking,
    terrain secrecy (FOW-06), landmarks and mercenaries, a versioned content API, localisation and accessibility,
    spectators, music. Five maintainer review rounds (2026-12-09 to 2026-12-17); the last, at 697a8c15, found no
    blocker or major. Gates on 697a8c15: `verify` green on CI; locally `:core:slowTest` 96/96, `:mod:runGameTestSlow`
    54/54 in 4 of 5 runs (the fifth is M14's `decaytests` race, M16 QA-21), `:core:soak` 200/200,
    `:mod:runGameTestSoak` 1/1 (72 min); `jmhCompare` not run before the merge (M16 PERF-19). Yours (numbers from its
    [branch file](branches/lev1pes-m15.md) "For the owner"):
    - **Approve the eight cards** (1): MATCH-12, MATCH-13, FOW-06, CIV-04, DATA-05, UI-19, NET-07, AUD-03 stay
      `proposed` until you do; and ratify the build made before the claim was merged.
    - **`cl4uneck`** (a PR author on the branch) is not in `docs/people.md`: add, or say who it is.
    - **Goldens:** promote `m15_replay_ui` for `linux-llvmpipe` and `-sodium` (2).
    - **L7:** the audio and playtest protocol `docs/testing/m15-l7-protocol.md` (3).
    - `m14-civs` binding of CIV-04 after D-03 (4), and `:core:slowTest` sharding (5, item 40) are in M16 or wait for
      D-03.

45. **M17 Playtest 1: proposed on your word of 2026-12-18** (the first playtest's findings, «реши, добавить это в 16ый
    малстоун или следующий отдельный» → a milestone of their own). Fourteen findings, each located in the code on
    `main` at `78f021e4`, are 14 cards in [roadmap/M17-playtest-1.md](roadmap/M17-playtest-1.md), 46 card-days at most:
    the camera's bounds, the minimap (trapezoid, inversion, unloaded chunks), the fog's rendering, a paid foundation
    left unbuilt on the border, the wall's start anchor, melee on the move, carcasses, health bars, the end screen's
    button, lobby flicker, leaving a match for the lobby, tooltips, and lag spikes on the playtest's Oracle Always
    Free server (PERF-21: tick telemetry first, then a playtest-shaped perf scenario, then the fixes). Not in M16: M16 holds the developers' debt and
    gates on CI; M17 is what a player sees and closes with playtest 2; no card of one depends on the other, so they
    run side by side. Your word: approve the cards (ECO-19's values with them: 5 and 10 gatherers recommended), and
    open M17 for claims. Recommendation: approve all; BLD-19 first (a player loses resources), FOW-09 the largest.

## Since the owner's last visit

Nothing yet: the owner was here on 2026-12-18.

## Milestones

| Milestone | Status | Held by | Spec | Notes |
|---|---|---|---|---|
| M0 Foundation | Accepted 2026-10-22 | the owner's sessions (`o-e-lytvynskyi`) | [M0](milestones/M0-foundation.md) | Started 2026-10-21; tripwire met on day 2; 25 of 26 cards accepted, UNIT-01 closes with NET-01 (M1); the L7 demo waived by the owner (item 2) |
| M1 Movement | Done 2026-10-23 | the owner's sessions (`o-e-lytvynskyi`) | [M1](milestones/M1-movement.md) | Started 2026-10-22 on the owner's go-ahead; 29 tasks (T28, PATH-08, joined by its R3 trigger in T8; T29 by the owner's word); Accepted waits for the L7 demo (item 5) |
| M2 Command | Done 2026-10-23 | the owner's sessions (`o-e-lytvynskyi`) | [M2](milestones/M2-command.md) | Started 2026-10-23 at the owner's word; 23 tasks; `pose_high` settled in M3 T30; Accepted waits for the L7 demo (item 4) |
| M3 First loop | Done 2026-10-24 | the owner's sessions (`o-e-lytvynskyi`) | [M3](milestones/M3-first-loop.md) | Started 2026-10-23 at the owner's word; 31 tasks; Accepted waits for the L7 demo (item 7) |
| M4 Economy and construction | Done 2026-10-24 | the owner's sessions (`o-e-lytvynskyi`) | [M4](milestones/M4-economy-and-construction.md) | Started 2026-10-24 as M3 closed; 24 tasks, closed by T28 (2026-10-24: Results written, [§8.1](milestones/M4-economy-and-construction.md); the health check's follow-ups are M5's first tasks); Accepted waits for the L7 demo (item 9); item 8 asks your word on the perf base; save/reload repairs by `lev1pes` merged 2026-10-30 (PR #30) |
| M5 Combat | Done 2026-10-28 | the owner's sessions (`o-e-lytvynskyi`) | [M5](milestones/M5-combat.md) | 24 tasks; merged by [PR #33](https://github.com/o-e-lytvynskyi/strategos/pull/33) without a separate maintainer review; the owner closed it 2026-10-29; Accepted waits for the L7 playtest (item 22) |
| M6 First skirmish (MVP) | Done 2026-11-15 | the owner's sessions (`o-e-lytvynskyi`), taken over from `dyadik` | [M6](milestones/M6-first-skirmish.md) | 28 tasks; delivered by [PR #55](https://github.com/o-e-lytvynskyi/strategos/pull/55), merged by the owner 2026-11-15; the owner's word on the hand-in 2026-11-15: goldens and the JMH baseline approved, nine cards done, buildings above the shroud left for M8; merge records folded 2026-12-01; Accepted waits for the QA-13 playtest (the last "For the owner" item) |
| M7 Multiplayer | Done 2026-12-01 | `lev1pes` | [M7](milestones/M7-multiplayer.md) | Scope and assignment approved by the owner on 2026-12-01, after the work (the claim was never merged on main); delivered by [PR #34](https://github.com/o-e-lytvynskyi/strategos/pull/34) after the review of 2026-11-26 and the re-review of 2026-12-01; 27 of 28 tasks (T24, QA-14, on its own schedule); Accepted waits for the L7 demo (the last "For the owner" item) |
| M8 Fog of war | Done 2026-12-04 | `lev1pes` | [M8](milestones/M8-fog-of-war.md) | 12 tasks; T1–T6 assigned in [PR #31](https://github.com/o-e-lytvynskyi/strategos/pull/31) (hand-in [PR #61](https://github.com/o-e-lytvynskyi/strategos/pull/61), contained in #66); the whole milestone approved by the owner on 2026-12-03, after the work (as for M7); delivered by [PR #66](https://github.com/o-e-lytvynskyi/strategos/pull/66) after the review of 2026-12-03 and the re-review of 2026-12-04, merged by the owner 2026-12-04; FOW-02, FOW-05 and AI-07 done, FOW-03 and PERF-15 wait for the GPU consent batch; Accepted waits for the L7 playtest (item 37) |
| M9 Territory, capture and defence | Done 2026-12-01 | the owner's sessions (`o-e-lytvynskyi`) | [M9](milestones/M9-territory-capture-and-defence.md) | 21 tasks, ten cards done; claim [PR #56](https://github.com/o-e-lytvynskyi/strategos/pull/56); delivered by [PR #58](https://github.com/o-e-lytvynskyi/strategos/pull/58), merged by the owner 2026-12-02 without a separate maintainer review; T21 after M7; Accepted waits for the playtest (item 28) |
| M10 Civilisations and depth | Done 2026-12-01 | the owner's sessions (`o-e-lytvynskyi`) | [M10](milestones/M10-civilisations-and-depth.md) | 34 tasks; claim [PR #59](https://github.com/o-e-lytvynskyi/strategos/pull/59), reshaped on the owner's word (one default civilisation and a civilisation foundation; CIV-02 and ART-04 to M14); delivered by [PR #60](https://github.com/o-e-lytvynskyi/strategos/pull/60), merged by the owner 2026-12-02 without a separate maintainer review; T32 after M7; Accepted waits for the playtest (item 28) |
| M11 Adaptive AI | Done 2026-12-06 | the owner's sessions (`o-e-lytvynskyi`) | [M11](milestones/M11-adaptive-ai.md) | 21 tasks; delivered by [PR #75](https://github.com/o-e-lytvynskyi/strategos/pull/75), merged by the owner 2026-12-06; records folded 2026-12-08; PERF-11 `in_progress` (item 39); Accepted waits for the playtest |
| M12 Maps and game setup | Done 2026-12-07 | `lev1pes` | [M12](milestones/M12-maps-and-setup.md) | Claim [PR #71](https://github.com/o-e-lytvynskyi/strategos/pull/71); delivered by [PR #77](https://github.com/o-e-lytvynskyi/strategos/pull/77), merged by the owner 2026-12-07; UI-18 and PERF-12 `in_progress` (item 40) |
| M13 Open world | Done 2026-12-08 | the owner's sessions (`o-e-lytvynskyi`) | [M13](milestones/M13-open-world.md) | Delivered by [PR #78](https://github.com/o-e-lytvynskyi/strategos/pull/78), merged by the owner 2026-12-08; PERF-13 `in_progress` (item 41); Accepted waits for the demo |
| M14 Expansion | Done 2026-12-11 (Parts A–D) | the owner's sessions (`o-e-lytvynskyi`) | [M14](milestones/M14-expansion.md) | Delivered by [PR #83](https://github.com/o-e-lytvynskyi/strategos/pull/83), merged by the owner 2026-12-11; Part E is `m14-civs` after D-03; MATCH-10, MATCH-15 `in_progress` (goldens, item 42); Accepted waits for the demo |
| M15 Long tail | Done 2026-12-18 | `lev1pes` | [M15](milestones/M15-long-tail.md) | Delivered by [PR #82](https://github.com/o-e-lytvynskyi/strategos/pull/82) after five review rounds, merged by the owner 2026-12-18; its eight cards stay `proposed` until approved (item 44); Accepted waits for the L7 protocol |
| M16 Hardening | Proposed 2026-12-18 | — | — | 17 cards `proposed` on the owner's word (item 43); not open for claims |
| M17 Playtest 1 | Proposed 2026-12-18 | — | — | 14 cards `proposed` on the owner's word (item 45): the first playtest's findings; beside M16, not after it; not open for claims |

Overview of the roadmap: `python3 tools/roadmap.py summary`.

## Open for claims

Milestones whose tasks any developer may claim (AGENTS.md "Developers and claims"), opened on the owner's word.
Planning work (the next milestone's spec) is always claimable.

- None open.
- Assigned on the owner's word: M8 (`lev1pes`: T1–T6 in [PR #31](https://github.com/o-e-lytvynskyi/strategos/pull/31); T7–T12 approved on 2026-12-03 after the work, delivered in [PR #66](https://github.com/o-e-lytvynskyi/strategos/pull/66)), M9 and M10 (`o-e-lytvynskyi`). M6 T2–T17 (`dyadik`) was released on the owner's word in [PR #54](https://github.com/o-e-lytvynskyi/strategos/pull/54) and delivered with M6 in #55. M7 (`lev1pes`) was approved on 2026-12-01 and delivered in [PR #34](https://github.com/o-e-lytvynskyi/strategos/pull/34).

## Standing restrictions

None. The defaults of AGENTS.md "Autonomy by default" apply: everything a developer session needs is allowed —
client windows, the recommended decisions, subagents, any test, no pauses for reports. A restriction the owner gives («без окон», «без субагентов»)
goes here with its date and its end («до вечера», «до конца M5»), and is deleted when it ends.

## Decisions taken

Decisions taken on a recommendation and merged into `main` (from the branch files at each merge, marked with the
branch), and the maintainer's own: what, why, how to undo. The owner vetoes by answering here; a veto becomes a
`fix-…` claim. The list is cleared once the owner has seen it.

- (dev/o-e-lytvynskyi/t3-orchestration) 2026-12-06 · In T3 Code, workers spend Antigravity's quota first, then the Claude subscription; Hydrogen works at `high`, reviews at `xhigh`; a reviewer of another family than the implementer's; `implementer`, `reviewer`, `runner` stable. Undo: `tools/t3_routing.json`, docs/agents.md "Role status" (the branch file lists each).

- (dev/o-e-lytvynskyi/perf-validity-b) 2026-10-30 · The mean limit is `0.9 / N`, not round 4's `0.75 / N`: with `0.75 / N` a simulated desktop failed one JMH benchmark of 27 (6.44 %); `0.9 / N` stays 1.6 points under the lowest busy-CPU reading. Undo: `ForeignLoad.meanLimit`.
- (dev/o-e-lytvynskyi/perf-validity-b) 2026-10-30 · The JMH profiler reads the JDK's `OperatingSystemMXBean.getCpuLoad()` instead of the GameTest sampler's Mach/`/proc` counters, so core's JMH needs no JNA. Undo: share `CpuCounters` with core.
- (dev/o-e-lytvynskyi/perf-validity-b) 2026-10-30 · An unavailable preflight does not gate a run (the window's own load still does). Undo: `ForeignLoad.assess`.
- (dev/o-e-lytvynskyi/netty-advisories) 2026-10-29 · A dependency graph for `main` instead of an allow-list or excluded configurations: the review checks exactly what a pull request adds or changes; it adds a ~4-minute job on each push to `main`, an exception to "CI on pull requests only" that runs no tests. Undo: delete `.github/workflows/dependency-graph.yml`.
- (dev/o-e-lytvynskyi/perf-validity) 2026-10-29 · The flaky `ProtectedBlockIndexTest` timing (the owner's «взять в свою работу или завести отдельный fix-…») is taken into this claim, and the moved ratio check is enforced in the perf batch when the window is valid, as the L1 test enforced it (not a new gate). Undo: move its two commits to a `fix-…` claim; make the check report-only.
- (dev/o-e-lytvynskyi/perf-validity) 2026-10-29 · Unavailable counters make a run `invalid` (before: read as 0 on macOS and Linux). Undo: `fixed(0)` instead of `unavailable` in `PerfVerdicts.Window.measure`.
- (dev/o-e-lytvynskyi/perf-validity) 2026-10-29 · The preflight is the sampler's readings from the batch's registration to the first window, not a separate 60 s wait. Undo: a wait before the first window.
- (dev/o-e-lytvynskyi/claims-in-branch-files) 2026-10-29 · The claim is its branch file (statuses `claimed` … `merged <date>`); docs/claims.md is gone; the folder keeps the name docs/branches/. Undo: revert #39.
- (dev/o-e-lytvynskyi/claims-check) 2026-10-29 · The records check is offline, from the files on the branch; a stray `ready for review` file fails every later pull request to `main`. Undo: drop `record_problems` from `check`, or make it a warning.
- (dev/lev1pes/m7-spec) 2026-10-28 · Planning claimed and delivered in one pull request on the owner's session instruction; cards stay `proposed`. Undo: return it to assignment-only.
- (dev/lev1pes/main-save-reload) 2026-10-27 · Saves are written as schema 3 so older builds cannot misread new saves; versions 1 and 2 migrate without invented identities; released fixtures unchanged. Undo by reverting the bindings; that loses safe custom-save identity.
- (dev/lev1pes/main-save-reload) 2026-10-29 · Legacy migration binds only the historical built-in prefix 0..4; any other legacy index is refused as ambiguous (ADR-0027). The owner accepted it 2026-10-30. Undo by reverting the migration; that reopens silent identity corruption.
- (dev/lev1pes/main-save-reload) 2026-10-29 · Terminal matches keep their original set and do not block reloads; a published swap invalidated before delivery faults its match. Undo by reverting the adapter/server guards.
- (dev/o-e-lytvynskyi/m5) 2026-10-28 · The large-class grid is built lazily (see the log); behaviour-neutral by test against an eager grid. Undo by publishing eagerly in MatchTerrain.publishAll.
- (dev/o-e-lytvynskyi/m5) 2026-10-28 · JMH forks per benchmark class (owner's choice, For the owner 5 (b)). Undo by restoring `-f 2` in build-logic's jmh task.
- (dev/o-e-lytvynskyi/m5) 2026-10-28 · Golden images taken after looking at each frame (AGENTS.md "a golden image you checked"): `m5_goldens` (macos, macos-sodium) and `art_look`'s `look_m5_24`/`look_m5_64`, with masks on `rider_high`'s two horizon corners and one spot of `volley_impact`, and a 0.01 threshold on `ford_battle` (a live bot battle). Undo by deleting mod/src/devtools/goldens/*/m5_goldens and the two look_m5 frames, or tightening goldens.json.
- (dev/o-e-lytvynskyi/m5) 2026-10-28 · PERF-14's "ours" in the observer battle scene is bars p50 plus HUD p50 (nothing is selected, so the rts-minus-moving split has no counterpart). Undo by adding a selection step to the scene.
- (dev/o-e-lytvynskyi/m5) 2026-10-28 · trial implementer: pass — the L4 scenes written without a window, every risk named in advance (the arrow jitter among them); two framing rounds after the orchestrator's runs.
- (dev/o-e-lytvynskyi/m5) 2026-10-28 · The battle scenario's L1 winner check plays the player's side with a small scripted general (attack-move, then spearmen at the centre) against the shipped bot; a bot-only match stalls (For the owner 11). The skirmish seats `ai:battle` in human slots of scenarios that use it. Undo in BattleAtTheFordTest / Skirmishes.
- (dev/o-e-lytvynskyi/m5) 2026-10-28 · trial implementer: pass — T15 and the bot fix; it kept the scripted side honestly when bot v bot would not end, and reported it.
- (dev/o-e-lytvynskyi/m5) 2026-10-28 · trial implementer: pass — T14 measured everything asked and named its thin margins; it skipped the slow gates after touching core, which the orchestrator ran.
- (dev/o-e-lytvynskyi/m5) 2026-10-28 · The barracks trains the whole roster (the cards made archer and horseman templates but named no trainer; 0 A.D.'s barracks trains infantry and cavalry). Undo in barracks.json.
- (dev/o-e-lytvynskyi/m5) 2026-10-28 · Battle-bot details: strength = Σ template cost × HP fraction; defence 600 and launch 0.6 untuned starting values; new soldiers do not join a wave already out; difficulty levels are separate script files (only battle.json ships). Undo in battle.json / Tactics.
- (dev/o-e-lytvynskyi/m5) 2026-10-28 · trial implementer: pass — T13, with the barracks gap raised as a question rather than worked around in shipped data.
- (dev/o-e-lytvynskyi/m5) 2026-10-27 · Spec finding 13 (the flash derived from received health, the target trailer); the first profile of `AttackLinesBench.extract300` added to perf/baseline-m4pro.json (home path rewritten). Undo by removing that row.
- (dev/o-e-lytvynskyi/m5) 2026-10-27 · trial implementer: pass — T12; it found and removed a boxing allocation the 0 B/op gate would have caught, and added the kernel to the gate's list.
- (dev/o-e-lytvynskyi/m5) 2026-10-27 · trial implementer: pass — T11 measured the raid sizes in L1 before choosing the L3 one, and reported the horsemen's zero building damage instead of tuning it.
- (dev/o-e-lytvynskyi/m5) 2026-10-27 · The bell: AllClear is faction-wide (it ends every bell order of the faction and releases every unit any bell called in); a ring with no worker in reach is accepted and still sounds; the first-person ring cancels vanilla's bell and the `BELL` fx sounds it; `TemplateLint` admits the bell's block entity (still refuses others); "no body" lives in BodyRegistry since `BodyMode` was only a design name. Undo per point in Bell / TownBell / TemplateLint.
- (dev/o-e-lytvynskyi/m5) 2026-10-27 · trial implementer: pass with a note — T10b complete, but it handed back before its own long gate run finished; the orchestrator awaited it and ran JMH.
- (dev/o-e-lytvynskyi/m5) 2026-10-27 · Garrison details §2.9 leaves open: any of the holder's classes admits (archers and spearmen as Infantry, horsemen refused); a full building fails the order on the way, not at command time; Garrison replaces orders, those queued behind it stay and run on release; orders given to a unit inside wait until release (attacks on an inside unit are refused); walking in ignores blows; non-lethal damage to an inside unit is ignored, lethal still kills; an empty Ungarrison counts as 20 at the rate limiter. Undo per rule in GarrisonRules / Garrisoning.
- (dev/o-e-lytvynskyi/m5) 2026-10-27 · trial reviewer: pass — two major and five minor findings on T10a, each with a scenario; one (the latch) turned out covered already, which the implementer showed with a test.
- (dev/o-e-lytvynskyi/m5) 2026-10-27 · trial implementer: pass — T10a and its review round, with a self-found JMH regression fixed before reporting.
- (dev/o-e-lytvynskyi/m5) 2026-10-27 · The economy bot's minimum wave raised to 14 spearmen (data only) so it overcomes the centre's arrows; neither the arrows nor the test moved. Undo in ai/economy.json.
- (dev/o-e-lytvynskyi/m5) 2026-10-27 · A town volley's range is checked at selection, not again at release (a target a block past the edge still takes the arrow). Undo by a release-time check for building shooters.
- (dev/o-e-lytvynskyi/m5) 2026-10-27 · trial implementer: pass — T9, and it reported the bot regression with its cause instead of relaxing the test.
- (dev/o-e-lytvynskyi/m5) 2026-10-27 · A spread attacker re-picks among the current targets of its spread's other attackers (the order's group id), not a saved original set, so nothing new is persisted; with none left it falls back to its stance's nearest enemy. A grouped ATTACK may now finish by the crowd-arrival rule when stuck, as grouped moves do. Undo with a persisted spread set.
- (dev/o-e-lytvynskyi/m5) 2026-10-27 · trial implementer: pass — T8 complete with a backward-compatible force flag; it flagged the limiter's default branch instead of editing an unnamed file.
- (dev/o-e-lytvynskyi/m5) 2026-10-27 · Tuned the §2.7 roster (above) to satisfy the 170-of-200 counters at equal cost; cost counted as food + wood + iron. Undo by reverting the provenance rows and rerunning DuelTest.
- (dev/o-e-lytvynskyi/m5) 2026-10-27 · Melee bonuses as numeric template leaves `Attack/Melee/bonus/<Class>` (the spec named "a template bonus" with no mechanism). Undo with the leaf.
- (dev/o-e-lytvynskyi/m5) 2026-10-27 · trial implementer: pass — T7, and on review it traced the L1/L3 gap to its own harness and fixed the harness rather than the threshold.
- (dev/o-e-lytvynskyi/m5) 2026-10-27 · The mounted rider is the unit renderer's own humanoid in a forced seated pose (armour, items, faction colours and LOD carry over); seat height 0.62 and the untinted horse wait for T17's images. The card's "inventory entry" is the engine-surface entity list: units have no spawn egg (noSummon). Undo in MountRenderer.
- (dev/o-e-lytvynskyi/m5) 2026-10-27 · PATH-11 check 3 reads "no ladder rung above repath" as rungs 2–5 at zero plus the existing stuck-under-100-ticks measure. Undo by a stricter reading in MapTests.
- (dev/o-e-lytvynskyi/m5) 2026-10-27 · trial implementer: pass — T6 with two follow-up rounds; it found the body-budget race when asked to fix rather than rename.
- (dev/o-e-lytvynskyi/m5) 2026-10-27 · A flight's point and its end are measured from the attacker (§2.4: "back to the order when it is 12 blocks off"), not from where the unit stood; StanceTest's passive case and WorkerModelTest now assert that. Undo by planning from the unit.
- (dev/o-e-lytvynskyi/m5) 2026-10-27 · The card's active stance is what the client knows (the stance its card last sent, else the template's); stances are not replicated. Proposal in For the owner 6. Undo n/a.
- (dev/o-e-lytvynskyi/m5) 2026-10-27 · trial implementer: pass — T5b in one round, reported the gate's one red row honestly instead of retrying.
- (dev/o-e-lytvynskyi/m5) 2026-10-27 · Spec finding 12 (stance details the table leaves open) and the template SHA re-pinned for the worker's passive stance (8bb9790c…); RangedOrdersTest's receding dummy moved inside sight (22 → 11 blocks) because the out-of-vision rule now ends that chase as specified. Undo with finding 12.
- (dev/o-e-lytvynskyi/m5) 2026-10-27 · trial reviewer: pass — found a real livelock and three determinism/cost defects in T5a, each with a scenario; read-only, no Gradle while JMH ran.
- (dev/o-e-lytvynskyi/m5) 2026-10-27 · trial implementer: pass — T5a plus its review round; it found the compiler's repeated path split behind the JMH regression instead of proposing a baseline.
- (dev/o-e-lytvynskyi/m5) 2026-10-27 · High ground uses the units' motion Y (the floor on terrain) and applies only to ranged attacks, as §2.3 states; the card's breakdown is the template tooltip (per-template knobs), the situational bonus is shown there as rates. Undo with the card's data knobs.
- (dev/o-e-lytvynskyi/m5) 2026-10-27 · Fix the reconciler GameTest's race (wait for the match's queued writes) rather than retry or mark it flaky. Undo is not recommended.
- (dev/o-e-lytvynskyi/m5) 2026-10-27 · trial implementer: pass — T4 met the brief, found the floor-Y convention and reported a GameTest failure it could not pin; the orchestrator traced it to a pre-existing race.
- (dev/o-e-lytvynskyi/m5) 2026-10-27 · Shot arcs render at AFTER_ENTITIES (the entity cutout render type fits there) and in any camera mode; size and orientation are checked in T17's images. Undo by moving the stage.
- (dev/o-e-lytvynskyi/m5) 2026-10-27 · trial implementer: pass — T3c.2 verified every engine name in the sources with file:line, reported the coordinate convention it found, and stayed inside its files.
- (dev/o-e-lytvynskyi/m5) 2026-10-27 · Re-take only the `ShotBench.volley60{mode=miss}` row of perf/baseline-m4pro.json (0.827 → 1.085 us/op): the growth is the 60 `ShotLanded` records the spec requires for misses, confirmed in two runs; limits unchanged. Undo by restoring the row from 95484c3.
- (dev/o-e-lytvynskyi/m5) 2026-10-27 · Fix `jmhCompare` to report missing benchmarks (it never did); a stricter gate, not a weaker one. Undo is not recommended.
- (dev/o-e-lytvynskyi/m5) 2026-10-27 · trial implementer: pass — T3c.1 matched the brief with no deviations, kept old constructors and bytes, named its one test-assertion change; the orchestrator read the core diff.
- (dev/o-e-lytvynskyi/m5) 2026-10-27 · Spec traceability for CMB-04 check 4 names the existing GameTest `combattests.archer_volley_replays_as_the_core_predicts` (M2's "as the core predicts" convention: the headless replay is the L1 prediction) instead of the planned `a_volley_damages_as_l1_predicts`. Undo by renaming the test and the row.
- (dev/o-e-lytvynskyi/m5) 2026-10-27 · Re-pin the builtin template set's SHA (e4624330…) and size 17 for the archer; the canonical form changed only by the appended template. Undo with the archer.
- (dev/o-e-lytvynskyi/m5) 2026-10-27 · trial runner: pass — three bounded gate/JMH runs with exact failing tests, pinned values and per-fork evidence; no retries or edits.
- (dev/o-e-lytvynskyi/m5) 2026-10-27 · Persist optional shot release origin/tick for future impact feedback across death/restore; preserve old snapshot and FX bytes when the extension is absent. Deliver once to viewers of either endpoint and clear client arcs on match changes; no past-launch resync is added. Undo through a reviewed feedback contract change.
- (dev/o-e-lytvynskyi/m5) 2026-10-27 · Derive flat-world target velocity from transient pre-/post-MOVEMENT positions at release. Preserve the existing pose-only flat snapshot/hash contract; terrain still uses MotionStore velocity. Undo by a reviewed motion-state version change. Bound ranged damage to finite float-safe values so accepted templates and modifiers cannot fail when converted to a damage packet.
- (dev/o-e-lytvynskyi/m5) 2026-10-26 · Establish first Mac profiles for active-shot hashing and preferred/collateral/miss volley60 cases from the full measured run. All existing profile scores and limits remain unchanged; remove only these four rows to undo. Keep T2's proposed baseline as its historical decision artifact.
- (dev/o-e-lytvynskyi/m5) 2026-10-26 · Use available standard worker gpt-6-sol for the unchanged tier-B contract after the earlier model's usage limit; runner and independent reviewer remained available. Trial implementer/reviewer/runner pass: scoped integration, actual continuation tests, representative combat fixture, bounded summaries and unchanged gates verified by the orchestrator.
- (dev/o-e-lytvynskyi/m5) 2026-10-26 · Accept the shot golden only after an independent SplitMix64/Box-Muller calculation matched 126/500 hits, first 32 outcomes and exact damage 126/256. The nearest circle-boundary margin is 0.000171829 in squared distance, well above floating-point rounding differences. Undo by replacing the test golden through a reviewed behavior change; statistical bounds and seed stay fixed.
- (dev/o-e-lytvynskyi/m5) 2026-10-26 · Use circular body-radius footprints with a body-height check and frozen aim Y to avoid cross-layer hits; preferred full target handle precedes ascending any-faction collateral. This refines the approved landing-point model. Undo by revising the collision policy and its explicit circle/bridge/friendly-collateral tests.
- (dev/o-e-lytvynskyi/m5) 2026-10-26 · Continue ready M5 tasks once this branch's full functional and performance gates are green, including both historical failure counterexamples. Keep the separate Linux main investigation assigned and unresolved; its release proposal is optional coordination, not a reason to idle validated M5 work. Undo by pausing features until that separate claim is delivered.
- (dev/o-e-lytvynskyi/m5) 2026-10-26 · trial implementer: pass — integration and performance briefs stayed within named source/test files, preserved old query/reload behavior, demonstrated meaningful regression cases and differential terrain checks, and returned focused/full-fast evidence without commits or records edits.
- (dev/o-e-lytvynskyi/m5) 2026-10-26 · trial reviewer: pass — found and then verified fixes for eviction, mixed slots and quadratic page access; final cache/signature review has no findings, with the orchestrator reading source/test diffs.
- (dev/o-e-lytvynskyi/m5) 2026-10-26 · trial runner: pass — final full gates, isolated controls/diagnostics, targeted perf and full JMH ran serially with bounded summaries; no unrequested retries or baseline edits. Corrected corpus counts distinguish 1,939 functional tests from two extra perf tests.
- (dev/o-e-lytvynskyi/m5) 2026-10-26 · Establish TerrainEditBench's two-grid Mac profile at 481.023 us/op after reducing the initial recovery cost from 1027.918, confirming a 290.034 us/op same-host T1 control and passing absolute D (0.427499 ms p99 / 2 ms) and idle ratio (0.218951 / 0.30). This is the new class's measured cost within the planned roughly twofold rebuild; owner delegated recommended baseline decisions under AGENTS.md. Keep the 15% limit and every other existing score/budget unchanged. ADR-0019 and a retained proposal record it; undo by restoring only this benchmark's prior row from 5437a1f. Final full comparison is still required.
- (dev/o-e-lytvynskyi/m5) 2026-10-26 · Split mobility recovery and measured performance work; keep acceptance and code delivery atomic so no red intermediate implementation is committed. Undo by collapsing the two progress entries; the gates and feature scope remain unchanged.
- (dev/o-e-lytvynskyi/m5) 2026-10-26 · Recover reviewed T1 source and tests selectively; keep historical Windows artifacts in the preserved branch and require fresh current-host evidence. Undo by reverting this recovery commit; no pushed history is rewritten.
- (dev/o-e-lytvynskyi/m5) 2026-10-26 · trial runner: pass — baseline, deliberate red tests and final gates ran sequentially with compact verdicts, timings and no unrequested retries; the negative checks failed before the fixes and passed afterwards.
- (dev/o-e-lytvynskyi/m5) 2026-10-26 · trial reviewer: pass — reviewed immutable T1 source without edits/builds, verified semantic preservation and scene guard behavior; T2 findings are being validated separately.
- (dev/o-e-lytvynskyi/m5) 2026-10-26 · Follow the owner's explicit takeover authorization through a release PR followed by an assignment PR; retain all historical branches and evidence. Undo by rejecting the release or assigning M5 back by PR.
- (dev/o-e-lytvynskyi/m5) 2026-10-26 · Prefer selective reuse of legacy T1-T2 over reimplementation, subject to review and current verification. Keep Windows evidence labeled and sanitize personal paths without changing numbers; discard the import if validation reveals an unsuitable design.
- (dev/o-e-lytvynskyi/m6-t2-t17) 2026-11-15 · The owner on PR #55's items: «3 - c, остальное прими решениея самые подходящие и если все готово, дай ссылку, я смержаю». So: item 5 (buildings above the shroud) is (c), left until M8's leak audit (FOW-05); item 1, the minimap's changed chunks stay as built; items 2–3, `perf/baseline-m4pro.proposed.json` becomes `perf/baseline-m4pro.json` (ADR-0019 "M6 baseline"); item 4, the proposed goldens move into `goldens/macos/` (m3, m4, m5, m6, rts_goldens, art_look) and `goldens/macos-sodium/m4_goldens`; nine cards whose last check was a golden become `done`; FOW-07 stays `in_progress` (its Sodium and Iris-with-a-pack goldens). Undo: revert the commit «M6: the owner's word on the hand-in».
- (dev/o-e-lytvynskyi/m6-t2-t17) 2026-11-14 · The claim covers all of M6, not only T2–T17, and M6 counts as opened for this branch — the owner's word «продолжай … до того момента как закончишь полностью веху»; the maintainer records the opening in STATE at the merge — undo: narrow `Work` back to `M6 T2–T17` and release T1, T18–T28.
- (dev/o-e-lytvynskyi/m6-t2-t17) 2026-11-14 · The claim and the delivery go in one pull request (#55, a draft until the hand-in), and development starts before a separate claim merge — the owner's word «продолжай автономную разработку, принимай все рекомендуемые решения» after merging the release #54; the precedent is #39 and #43 — undo: split out a claim-only pull request of this file.
- (dev/o-e-lytvynskyi/m6-t2-t17) 2026-11-14 · trial implementer ×4 (T13; T14 with T17; T15; T16): pass — each built its tests, found real bugs (wire fault, double start, J's target, the T16 extraction), and reported its gaps; the orchestrator found two more in review (the feed across matches, tiles of new and destroyed buildings). The isolated worktrees the Agent tool creates start from `main`, not the branch: the workers were given detached worktrees at the branch head instead.
- (dev/o-e-lytvynskyi/m6-t2-t17) 2026-11-14 · Trace-table test names replaced by the tests' real names (spec §1.4 rows for MATCH-02, UI-20, UI-21, UI-14) — the planned names were intents, one check became several tests — undo: rename the tests.
- (dev/o-e-lytvynskyi/m6-t2-t17) 2026-11-14 · MATCH-02 check 2 is split between a GameTest and the arena smoke (row 47) — a GameTest world has no arena slots — undo: an arena GameTest harness.
- (dev/o-e-lytvynskyi/m6-t2-t17) 2026-11-14 · The released `dyadik-m6-t2-t17.md` keeps dyadik's log from 7f08f40 with `main`'s released header and note (the merge's resolution) — undo: take `main`'s version of that file.
- (dev/o-e-lytvynskyi/m6-t2-t17) 2026-11-14 · Town's wood cost 500 → 600 (spec row 63): with storehouses and Town's price reserved, Normal reached Town near 10:00, below the 12:00 target; 600 puts it at 10:00–12:06 inside DifficultyTest's unchanged window. Undo: `phase_town.json`, `BuiltinTemplates`, its provenance row.
- (dev/o-e-lytvynskyi/m6-t2-t17) 2026-11-14 · A net-progress backstop beside the stuck ladder (spec row 61), saved and hashed; five goldens re-recorded (walking_skeleton and canary keep every checkpoint hash), one line in REBASELINE.md. Undo: revert the T23 round-6 commit.
- (dev/o-e-lytvynskyi/m6-t2-t17) 2026-11-14 · QA-12.1 amended on the owner's word in this session («да, согласен, давай так, чтобы закончить это дело не сильно затягивая»): ≥ 75% of matches by conquest within 45 minutes instead of every match (first 90%); no exception and no stall in any match; 200 seeds per pairing kept (spec row 65). Then, at 74.5% after four rounds, the owner chose 75% (AskUserQuestion, «Lower the bar to 75%»). Undo: restore "every match" in QA-12.1, the done gate and spec §2.21/§8.
- (dev/o-e-lytvynskyi/m6-t2-t17) 2026-11-14 · R6 taken (spec rows 9, 68): Hard is the labelled top level with an open bonus, gather ×3.0 and train ×0.35 (row 70; 2.6/0.4 first, 130 of 200, until Town was put back on time), listed in its setup text; 142 of 200 against Normal. Undo: drop `handicap` from Hard in `skirmish.json` and `Levels.TOP`.
- (dev/o-e-lytvynskyi/m6-t2-t17) 2026-11-15 · Early soldiers only from the surplus (spec row 70): a skirmish AI trains a soldier while a build step is due only if the stock pays both; `early` is an opening knob (base 0, rush 1) for soldiers that pass the reserve; the second barracks follows Town (population 23). Keeps AI-05's Town at 12:00 ± 2. Undo: `early` in `skirmish.json`'s openings and script, the barracks step back to 21.
- (dev/o-e-lytvynskyi/m6-t2-t17) 2026-11-15 · The AI's start positions are part of the match (spec row 69): `MatchConfig.starts`, filled from the map manifest; `setStartPositions` removed. Undo: none sensible — without it the AI never attacks under fog.
- (dev/o-e-lytvynskyi/m6-t2-t17) 2026-11-15 · The pre-M6 L4 scenarios build their matches with `ScenarioWorld.REVEALED`, the rules their goldens were made under (M6 made fog the default); `rts_frame` stays PERF-14's revealed baseline and `rts_frame_shroud` adds the shroud. Undo: `PlayRules.DEFAULTS` in those scenarios.
- (dev/o-e-lytvynskyi/m6-t2-t17) 2026-11-15 · m6's `setup_screen` golden takes a 1e-4 threshold (the blurred world behind the screen varies 1–2e-5 run to run), and m5's `volley_impact` mask follows the arrows to their new place (spec row 72). Undo: `goldens.json` in the proposals.
- (dev/o-e-lytvynskyi/m6-t2-t17) 2026-11-15 · PERF-09's per-unit check (§2.22) holds A's p95 per unit without the AI's phase to M5's battle soak (1.139 × M4's base, M5 spec §11; no `perf/battle-m4pro.json` was archived), within 15 %; the AI is M6's own new cost and the report gives A with it beside (12.2 µs a unit with, about 7.4 without, against 7.8). Resolves the AFTER-M5 marker. Undo: `PerfVerdicts.mvp`, A with the AI.
- (dev/o-e-lytvynskyi/m6-t2-t17) 2026-11-15 · R8 left open (spec row 71): the MVP soak's costs are not compared with a grown match's, because the headless matches keep no per-system times; the scene is placed, as §6 says. Undo: a real clock under a flag in `HeadlessMatch`, summing the phase timers at about 150 population.
- (dev/o-e-lytvynskyi/m6-t2-t17) 2026-11-15 · The stress pass runs 6,000 ticks (PERF-09.3 names no length; M5's ran the short first-loop length). Undo: `strategos.mvpStress.ticks`.
- (dev/o-e-lytvynskyi/m6-t2-t17) 2026-11-15 · `runGameTestPerf`'s wall-clock bound 110 → 150 min: the MVP soak is 36,000 ticks paced at 50 ms (30 min) and its stress pass six, and the whole perf batch ran out of time in `mvp_soak` at tick 19,058 (2026-11-15), as M1, M3 and M4 raised it for their soaks; it bounds the run, not a budget. Undo: `mod/build.gradle`'s timeout, with the MVP soak in its own task.
- (dev/o-e-lytvynskyi/m6-t2-t17) 2026-11-15 · The net-progress count belongs to an order (spec row 68's exceptions): a new order starts it again; a path delivered after its start column was built over stands as found. Undo: `StuckLadder.orderKey`, `PathService.startFrom`'s guard.
- (maintainer) 2026-12-01 · M6's merge records were folded on main 16 days after the merge, because #55 was merged on GitHub without them. Undo: none needed.
- (dev/lev1pes/m7) 2026-12-01 · Eliminate cross-run arbitrary Gradle module-cache import rather than pin an unaudited archive. Resolve normally and keep only the bounded same-run AI cache and checksum-pinned formatter coordinate. Undo only with independently reviewed content verification; workflow provenance alone is insufficient.
- (dev/lev1pes/m7) 2026-12-01 · Limit each paused command/damage queue to 4,096 entries; reject a complete over-capacity wire batch with QUEUE_FULL and consume its sequence range. Preserve bounded rare-stale tolerance with a separate 80-burst/40-per-second stale bucket, charging excess to the existing violation policy. Undo by replacing these with another tested finite bound, never restoring unbounded accumulation.
- (dev/lev1pes/m7) 2026-12-01 · Keep ended result views until actual transfer while releasing start eligibility; FAULTED still requires operator cleanup. Record open-to-connected-player lobby admission and manual dedicated-server restore/resume in the playtest protocol; invites/kick are outside approved M7 scope.
- (dev/lev1pes/m7) 2026-12-01 · trial implementer/reviewer: static review found and corrected shutdown exception propagation, missing solo-batch cleanup and feedback target counting; cloud verdict pending. Extend the existing developer skill with a cloud-only test-first review-correction route, validated against authorized corrections and a read-only counterexample.
- (dev/lev1pes/m7) **2026-11-26, T25 hand-in.** Use the recorded native observations and automated team victory, ping, control and reconnect evidence as accepted by the owner. A full native replay of the protocol would supersede this decision if the owner requests one.
- (dev/lev1pes/m7) **2026-11-26, compact Team Skirmish.** Remove unused northern and southern terrain to reduce import work and retain the original ten-second admission budget. The four starts keep their relative positions. Revert the generator and matching 96-tile package together to restore the previous extent.
- (dev/lev1pes/m7) **2026-11-25, shipped 2v2.** The owner delegated the decision to complete the allied match. Ship Team Skirmish as a separate four-start map with a dedicated lobby preset. The original solo map and two-player preset retain their existing files and configuration. The team map was generated by [45642135184](https://github.com/o-e-lytvynskyi/strategos/actions/runs/45642135184). To revert, remove the team preset and package together.
- (dev/lev1pes/m7) **2026-11-25, lobby entry golden.** Adopt the inspected Linux/llvmpipe entry frame from [45643900024](https://github.com/o-e-lytvynskyi/strategos/actions/runs/45643900024). The new button is the only changed frame. The other six frames matched exactly, including the existing two-player flow. Undo by reverting the entry golden with the button. Keep the existing threshold and altered-image guard.
- (dev/lev1pes/m7) **2026-11-25, PERF-10 reference.** The owner accepted run 45088024574 on the hosted AMD EPYC 7763. Archive its A–E, stress and path reports with unchanged thresholds. To supersede this reference, approve and archive a complete measurement on the replacement host.
- (dev/lev1pes/m7) 2026-11-23 · The sustained-load diagnostic 45068257346 held at least 137 live units per normal faction and 276 per stress faction. The lowest population means were 149.985 and 299.747, so the exact load gate rejected them. Keep the gate and give each active bot one reserve worker after the exact initial census. This measures a slightly more demanding workload and covers casualties between replenishment ticks. Undo by removing the one-worker reserve and retaining the same workload guard.
- (dev/lev1pes/m7) 2026-11-22 · Do not use the first PERF-10 diagnostic (45064656511) as a reference. Its numeric budgets passed at 24,000 and 6,000 measured ticks, but standard play fell from 560 to 58 live units. Keep all existing budgets and add fixture replenishment plus second-by-second census validation. This changes only the test workload and its evidence, preserving production rules. Undo together with the sustained-load requirement if the owner formally revises it.
- (dev/lev1pes/m7) 2026-11-22 · T21 updates the four inspected editing-state lobby images only where the civilisation control is now enabled. The exact changed bounds are x=356–413 and y=119–202 at 640×360. The three other lobby images are identical. The scenario also selects Roman in the actual lobby and checks its loaded public style. Undo the fixture images with the UI control change if the selection design is reverted.
- (dev/lev1pes/m7) 2026-11-22 · Roman art uses the existing faction style and keeps original building footprints, collision classes and damage ranks. The palette is shared by construction, repair and restore. Existing saves and neutral fixtures keep their original appearance; new lobby matches can select Roman per faction. To undo, remove the selectable style and retain its material mapping for saves that already chose it.
- (dev/lev1pes/m7) 2026-11-22 · Keep the full validated S11 mock reports as losslessly compressed files beside the summary. T18 can still compare against the same sample after the temporary cloud artifact expires. Remove this archive only with a replacement accepted mock baseline.
- (dev/lev1pes/m7) 2026-11-22 · T16 uses separate 512-byte-per-tick allowances per recipient for summary records and queued FX. Capacity allows one wire-cap-sized frame, and summary retries keep at most one live offer for 100 ticks. The next full snapshot carries removals, and vision deltas keep their existing ordered delivery. FX under pressure expire with separate counts. These allowances can be tuned with S11 evidence without changing the E threshold. Revert the two lanes independently to restore the previous eager delivery.
- (dev/lev1pes/m7) 2026-11-22 · T15 assistance requires an idle army, a visible allied civic centre and a visible hostile soldier near it. Own defence and active waves have priority. Wave coordination reads only peer bots' forecast departure times for the same wave ordinal, with a 1,200-tick limit on delaying nominal muster. The existing warning durations, faction ordering and opportunistic early attacks retain their timing. Revert the allied forecast and assistance hooks independently to restore the previous schedule.
- (dev/lev1pes/m7) 2026-11-22 · T14 uses a middle click on the RTS minimap, a 40-server-tick cooldown per match seat that survives reconnect, and one visible marker per sender for 100 client ticks. Middle click preserves camera and order controls. Reuse the existing bounded public roster, with one team byte per human and protocol 8 for its changed layout. Private perspective still comes from the authenticated primary. Reverting these changes restores the previous roster layout and protocol 7.
- (dev/lev1pes/m7) 2026-11-21 · Adopt the three inspected 640 x 360 llvmpipe m7-reconnect frames from 44918194693 as automated behavior goldens: a preserved 1:1 group and exact camera after actual reopen, reset selection/private details, then an empty group/default camera in another world with colliding identities. The forced fixture viewport has no missing chunks. Keep the existing global image threshold and require normal plus inverted-copy rejection before accepting the visual gate. Human/native multiplayer and art acceptance stay separate. Undo by replacing/removing only this scene goldens and evidence; rerun the same image gates.
- (dev/lev1pes/m7) 2026-11-20 · Bound well-formed auxiliary C2S intents with a separate per-connection 80-burst/40-per-20-tick budget, retaining tighter existing per-type rates. Preserve the command/handle budget independently and malformed-frame violation semantics. This bounds auxiliary processing without reducing the published command allowance. Revert the auxiliary bucket and handler admission calls together.
- (dev/lev1pes/m7) 2026-11-20 · Enforce finite camera/mode request fields and finite match-control speed in typed-record constructors; SPEED accepts only its already offered values. Preserve raw IEEE primitive reading and finite unused PAUSE/RESUME speed values. Decode constructor failures as WireException, retaining protocol 6 layout and save schema. Revert the three message-domain guards together if the approved contract changes.
- (dev/lev1pes/m7) 2026-11-20 · Use one RtsMode-owned command sequence across orders and placements, and one bounded non-overlapping range cursor per live recipient view on the server. Permit gaps, reject overlap/overflow before submission, and prune stale contexts. Bump the payload protocol to 6 because older clients use independent placement counters; retain the binary layout and saved schema. Undo by reverting this paired client/server/protocol change together.
- (dev/lev1pes/m7) 2026-11-20 · Apply the existing M6 primary-faction visibility floor to individual world/shot FX before encoding; 16-block pages batch data but confer no visibility. Keep the existing either-shot-end, revealed-map and explicit observer policies. No shared ally vision or grant-derived vision; revert the bounded gateway projection if a later approved visibility policy replaces it.
- (dev/lev1pes/m7) 2026-11-20: full joins renew one live recipient generation without reseating, persisting a transport token or extending a reservation. Context changes reset only that recipient's private memories and prime its primary full-vision snapshot. Undo requires an equivalent origin boundary and initial-snapshot protocol; retaining old private caches is not a valid replacement.
- (dev/lev1pes/m7) 2026-11-20: retain exact ServerPlayer object identity in recipient contexts, with a method-local documented ReferenceEquality exclusion because verified Entity.equals compares reusable numeric entity ids. All global lint gates stay enabled; undo by an equivalently identity-safe origin representation, never by value equality.
- (dev/lev1pes/m7) 2026-11-18 · Version only the adapter match blob to 2, requiring explicit remaining-duration rows and the launch transaction flag, while retaining core schema 4 and registry schema 1. Keep the five-minute default and bound stored durations to 24 hours for safe monotonic arithmetic; future runtime policy can be narrower. Restore all sessions disconnected and refuse interrupted launches. ADR-0029 records alternatives; changing the bound requires boundary tests, and reverting the format requires a compatible migration.
- (dev/lev1pes/m7) 2026-11-18 · Accept the seven personally inspected Linux/Mesa lobby presentation frames from scenario 44201293302 as the initial visual baseline. The real transport path still needs its corrected final assertion and strict cloud rerun; no gate is waived. Undo by replacing the frames only after inspecting an intended UI change.
- (dev/lev1pes/m7) 2026-11-15 · Execute all 20 M6 AI seeds on isolated cloud runners and require an exact same-commit evidence set before the full gate can pass. The unchanged local aggregate remains available. The existing 25-minute slow/core job remains bounded; each new AI job is bounded at 90 minutes, separate from the unchanged 45-game-minute match limit and 240-minute local task bound. Undo by restoring one sequential cloud job only when its runner can execute the complete workload. This applies the operator's explicit continuation/cloud-tests instruction; no further approval pause is needed for branch implementation.
- (dev/lev1pes/m7) 2026-10-30 · Split T3a immutable lobby contract from T3b authenticated production service — configuration/readiness transitions can be proved independently while M6/start and D-20 remain open — recombine the task records after both parts pass; no NET-02 runtime criterion is removed or declared complete by T3a.
- (dev/lev1pes/m7) 2026-10-30 · Undo diagnostic slow-gate scheduling after true process isolation still failed — overlap was not sufficient to explain the timeout — investigate a matched server control before changing execution policy again; retain telemetry and all unsuccessful evidence.
- (dev/lev1pes/m7) 2026-10-30 · Serialize full-ci test projects and retain vmstat — the failed run overlapped core soak with a server on two cores — restore parallel scheduling only after evidence establishes safe coexistence within unchanged timeouts.
- (dev/lev1pes/m7) 2026-10-29 · Keep immutable authority directly in Play and validate one value at decode — avoids repeated per-seat reconstruction while retaining detached snapshots — change only the internal representation behind the codec/value boundary if measurements justify it.
- (dev/lev1pes/m7) 2026-10-29 · Use schema 4 with explicit legacy identity migration and required current authority — old readers must reject rather than ignore rights — any future format interpretation requires a new migration/version.
- (dev/lev1pes/m7) 2026-10-29 · Give the standard perf Actions job 90 minutes after the observed 55-minute cancellation at 16/22 cases — allows completion of the same measurements without changing their acceptance criteria — restore the old resource limit if a reviewed execution layout fits the full suite within it.
- (dev/lev1pes/m7) 2026-10-29 · Share the final full L6 acceptance across composition and authority installation — dependency code already passes verify/slow/soak; the remaining issue is a runner deadline, not an accepted performance result — require separate complete runs if review needs independent predecessor L6 evidence.
- (dev/lev1pes/m7) 2026-10-29 · Explicitly stack our corrected PR #30 as a prerequisite — its persistence contract is needed to avoid competing schema changes; combined gates must pass and its own review/delivery remains separate — base M7 on the delivered equivalent when that PR merges.
- (dev/lev1pes/m7) 2026-10-29 · Renumber the imported save-identity ADR to 0027 — main already owns 0026 for performance validity — reconcile the number with the eventual dependency delivery without changing either policy.
- (dev/lev1pes/m7) 2026-10-29 · Make the standalone diplomacy state immutable and use it as the read view — old query/snapshot references cannot observe later mutation; canonical snapshots and a hash contribution are tested separately from match-schema integration — replace the representation behind DiplomacyView if measured setup costs justify it.
- (dev/lev1pes/m7) 2026-10-29 · Grants are faction-owned, primary-only and non-transitive; rebind/team changes revoke stale authority — prevents a reused seat or alliance change from retaining old control — change the explicit policy and regression tests together if the product model changes. Disconnect does not unbind.
- (dev/lev1pes/m7) 2026-10-29 · Keep whole-milestone ownership as requested, with per-task readiness gates — prevents competing claims without pretending missing dependencies are delivered — release or narrow the assignment through the normal registry PR if ownership changes.
- (dev/lev1pes/m7) 2026-10-29 · Start with independent core identity/diplomacy/grant foundations after readiness reconciliation — they can be tested without unmerged M6 runtime code — revisit the order when prerequisites merge.
- (dev/lev1pes/m7) 2026-11-19 · Preserve selected civilisation/colour in a separate immutable public core registry, with first-tick journal tag 11 and schema 7 legacy migration (ADR-0032, proposed pending cloud gates). This avoids interpreting player slots as colours or losing lobby choices on restore; released default appearance and hashes remain unchanged. Undo by removing the new setup/registry and refusing schema-7 saves rather than downgrading their meaning.
- (dev/lev1pes/m7) 2026-11-19 · Public name/style frames use an adapter revision independent of simulation ticks, so paused connection changes remain ordered. Human-name teams use an isolated scoreboard and recipient-only packets; vanilla supports sixteen text colours, so choose the closest text RGB to the selected dye. This preserves server teams and limits match metadata to admitted viewers. Undo by disabling this public publisher/name-colour presentation; never move unit identities into a global team.
- (dev/lev1pes/m7) 2026-11-20 · Close ingress diagnostics over an explicit IngressReason catalog. Preserve existing violation totals and kick rules; add a separate aggregate rejections view including normal skirmish/camera/mode/query refusals without spending the protocol violation budget. Replace dynamic debug/config and lifecycle text with stable codes, retaining human refusal messages. Revert the catalog/audit adapter to undo; no wire or save format changes.
- (dev/lev1pes/m7) 2026-11-20 · Enforce the existing singleplayer-only match-control contract as owner + unpublished integrated world + RUNNING/PAUSED runtime. Pinned Minecraft sources confirm isSingleplayer() remains true after LAN publication; isPublished() must be checked separately. Prevent guests and inactive runtimes from changing server-wide tick rate. Keep unavailable controls non-punitive and auditable. Nine L2 policy contracts precede implementation; extend the real dedicated-server refusal fixture with all three control actions and actual owner/peer movement. Revert MatchControlPolicy/gate to undo; no multiplayer pause feature is introduced.
- (dev/lev1pes/m7) 2026-11-20 · Split T12 readiness explicitly: decoder-only T12.1 depends on already accepted T11.2 and can be built while T11's final per-type subscription fixture verifies. State/handler T12.2 still depends on completed T11. No rate, protocol or completion gate is relaxed; undo by restoring the whole-parent dependency. Keep the nine existing decoder fixtures unchanged when sharing their catalog.
- (dev/lev1pes/m7) 2026-11-20 · Prepared reclaim admission decision (implementation held for its primitive counterexample): linearize at the reserved seat's monotonic remaining-duration check: strictly positive accepts the same UUID/slot; zero denies without rotating generation or restarting its timer. Current connected lifecycle notifications remain idempotent for preassigned online seats and existing engine fixtures. Propagate the denial before commander entry/private handshake through ReconnectService; expired login is a semantic audit/message, never a protocol kick. Existing core orders, bindings/grants and save schema stay intact. Revert the connect/result/service adapter to undo; configured expiry actions and lifecycle identity guards remain separate T10 work.
- (dev/lev1pes/m7) 2026-11-21 · Faction expiry requires every primary human reservation of that faction to be expired. A connected co-op owner or any positive remaining co-op duration retains it; observers and grants to another primary faction do not become ownership. Emit one ordered faction decision for simultaneous expiry. This preserves shared ownership and prevents delegated control from renewing an absent owner's UUID lease. Undo by changing the pure eligibility projection/plan; no core action is applied by this selector.
- (maintainer) 2026-12-01 · The owner's word accepted every recommendation pending on M7: the cloud verify duration (7 m 20 s against the 5-minute target) is kept; the measured Linux JMH-profiler repair is delivered with M7; the lobby admits any connected player to a vacant seat (trusted, private servers; no kick or invite); the strategos-dev skill's cloud-only and read-only-review rules are accepted. Undo: a fix-… claim for each.
- (maintainer) 2026-12-01 · In locked-team matches a forced Attack on one's own units or buildings is refused (AttackRule), a deviation from ORD-05 ("own ones included"), consistent with DamageOrigins dropping own-faction damage. Undo: exempt the same faction when forced, AttackRule.java:113-117.
- (maintainer) 2026-12-01 · M6's missed merge records ride on M7's branch (commit 58f9d9ad), because a direct records commit to main was not permitted from the maintainer session. Undo: none needed.
- (m9) 2026-11-24…12-01 · 26 decisions of M9, in its [branch file](branches/o-e-lytvynskyi-m9.md) "Decisions taken"; new since the owner last saw them: wire ids 33–35 after M7's; the palisade keeps its wood under the Roman art; the soak's seeds 17–20 covered by M10's sharded soak.
- (m10) 2026-11-25…12-01 · 111 decisions of M10, in its [branch file](branches/o-e-lytvynskyi-m10.md) "Decisions taken"; new: wire ids 36–40; the play codec in two groups (saved JSON unchanged); the lobby's skirmish setup length-prefixed; the AI soak in two shards of ten seeds.
- (m11) 2026-12-04…12-06 · 69 decisions of M11, in its [branch file](branches/o-e-lytvynskyi-m11.md) "Decisions taken"; the owner accepted items 3–12 as recommended (2026-12-06); four whole-match tests moved to `verifySlow`.
- (dev/lev1pes/m12) 2026-12-04…12-07 · 21 decisions of M12, in its [branch file](branches/lev1pes-m12.md) "Decisions taken".
- (m13) 2026-12-04…12-08 · 87 decisions of M13, in its [branch file](branches/o-e-lytvynskyi-m13.md) "Decisions taken"; new: `:core:test` runs in two test JVMs, and `PacedGridTest`'s two grids share one oracle, so CI's two cores keep it inside five minutes.
- (m14) 2026-12-08…12-11 · 154 decisions of M14, in its [branch file](branches/o-e-lytvynskyi-m14.md) "Decisions taken"; among them: Part E split to `m14-civs` without an answer on D-03, the commander hero shipped without its `V` view, wall-tower stairs left open (now M16 BLD-18 and CAM-08).
- (dev/lev1pes/m15) 2026-12-04…12-16 · 13 decisions of M15, in its [branch file](branches/lev1pes-m15.md) "Decisions taken"; among them: bounded and hashed `evictedFloors` (the non-legacy `SacredSiteTest` hash re-pinned, the M14 value still proven), FOW-06 placement on explored ground with a refund on collision, the `skirmish-fog/2/24000` attack golden re-recorded for FOW-06, weak keys for closed transports in the fog filter.
- (core-test-budget) 2026-12-02 · Thirteen whole-match and scene core tests run in `verifySlow`, not `verify`; `OpeningBalanceTest` stays. Undo: remove their class-level `@Tag("slow")`.
- (dev/lev1pes/m8-foundations) 2026-10-28 · Scope the assignment to the specification and contract-tested foundations (T1–T6); test vision, building memory and audiences over explicit inputs, never rebuilding M6/M7 internals; keep the five cards specified, never `done` from isolated contracts.
- (dev/lev1pes/m8-foundations) 2026-12-01 · `ScoutKnowledge.capture` freezes start-observation evidence (no live read-time predicate); `BuildingMemory` persists up to 4,096 same-watermark clear handles; DETAIL follows M6's owner/explicit-observer gate (a visible opponent gets SUMMARY, never DETAIL).
- (dev/lev1pes/m8) 2026-12-01 · Keep PR #61 stable and build the rest of M8 on `dev/lev1pes/m8`, the claim deferred until the work was done (approved by the owner 2026-12-03); reuse M6 vision and exploration and M7 authority and recipients, no parallel fog state.
- (dev/lev1pes/m8) 2026-12-03 · Unexplored enemy territory is masked to NEUTRAL per viewer (lazy `TerritoryFeed.offer`); explored-but-unseen tiles stream live owners (within FOW-05's "unexplored"). Undo in `Replication.fogTerritory`.
- (dev/lev1pes/m8) 2026-12-03 · Command target visibility is enforced whenever `!revealMap`, with a Hard-only `aiVision` exemption (`Ownership.aiOmniscient`, keyed by faction). Undo in `Ownership.java`.
- (dev/lev1pes/m8) 2026-12-03 · `ScoutManager` dispatches only in the first 5 minutes, before waves, not defending, with a worker fallback. Undo in `ScoutManager.java`.
- (dev/lev1pes/m8) 2026-12-03 · Agent-roster trials recorded for `implementer`, `reviewer` and `runner` (pass), toward docs/agents.md's role status.

## Blocked

Nothing.

## CI and budgets

- **CI policy (2026-10-25):** CI runs on pull requests to `main` only, never on pushes or drafts: `verify` on every
  hand-in, `records` on record changes, `full-ci` (`verifySlow`, `verifySoak`, `:core:slowTest`) and `perf` only when a
  maintainer adds their label. Tests during a milestone are local ([05-testing.md](05-testing.md)). Minutes: about
  1,575 of 2,000 used as of 2026-10-24 while private; a public repository's standard runners cost nothing (the
  repository reads public on 2026-10-30).
- **Dependency graph (2026-10-29, [PR #43](https://github.com/o-e-lytvynskyi/strategos/pull/43)):** `.github/workflows/dependency-graph.yml` submits `main`'s Gradle
  dependency graph on each push to `main` (and by hand), so `dependency-review` judges only a pull request's own
  dependency changes; before it, every dependency counted as added and every pull request touching `*.gradle` or a
  workflow failed on advisories in game-pinned libraries (item 26). The one CI job that runs on pushes; it runs no tests.
- **Perf validity (2026-10-29/30, [PR #41](https://github.com/o-e-lytvynskyi/strategos/pull/41), [PR #45](https://github.com/o-e-lytvynskyi/strategos/pull/45), issue #22, [ADR-0026](adr/0026-perf-measurement-validity.md)
  Accepted):** a perf run is `invalid environment` when the mean foreign CPU load over at least the window's last 60 s
  exceeds `min(10 %, 0.9 / N)` of the machine (N logical CPUs; 7.5 % on the 12-CPU Mac), replacing QA-07's 25 %; a
  preflight above the limit, unavailable counters or a sleep in the window invalidate it too; p95 and peak are
  reported, not gated. JMH records the same telemetry per benchmark and `jmhCompare` reports a benchmark above its limit
  as an invalid environment, not a pass or a regression. A red budget is attributed before it is optimised. The L1
  `ProtectedBlockIndexTest` timing moved to the L6 perf batch (`perf_protected`, ratio limit 3, asserted on valid
  windows). Calibrated on the Mac in five rounds (quiet, one busy CPU, a simulated desktop, `tools/desktop_load.py`).
- Performance baselines are the owner's Mac (Apple M4 Pro, 24 GB, macOS 26) only; other machines and Windows are
  untested (README "Platforms").

## History

- **2026-10-20:**
  - research: two fact-checked passes;
  - toolchain check;
  - the owner's base decisions.
- **2026-10-21:**
  - design:
    - architecture and 23 ADRs;
    - feasibility, tooling, process and testing documents;
    - a roadmap of 243 cards, reviewed;
    - the M0 spec;
    - the promo draft;
  - the owner approved M0–M6 and the decisions needed by M6;
  - the private GitHub repository;
  - the autonomy kit.
- **2026-10-21 to 2026-10-22:** M0 built, all 25 tasks: the build and its gates, every test
  harness, the deterministic kernel with persistence, quarantine and fault containment, the
  walking skeleton, the performance harness and spikes S1 to S6; accepted by the owner on
  2026-10-22.
- **2026-10-27 to 2026-10-30** (folded into the records on 2026-10-30):
  - the M7 planning spec by `lev1pes`, [PR #32](https://github.com/o-e-lytvynskyi/strategos/pull/32), merged 2026-10-28: 25 tasks, multiplayer contracts and a
    verification plan; no implementation claim, M7 not opened;
  - M8 T1–T6 assigned to `lev1pes`, [PR #31](https://github.com/o-e-lytvynskyi/strategos/pull/31) (2026-10-27), and a claims reconciliation, [PR #29](https://github.com/o-e-lytvynskyi/strategos/pull/29);
  - claims-check (issue #28), [PR #36](https://github.com/o-e-lytvynskyi/strategos/pull/36), 2026-10-29: the records check fails a delivery left `assigned` or `ready for
    review` on `main`;
  - claims in branch files, [PR #39](https://github.com/o-e-lytvynskyi/strategos/pull/39), 2026-10-29: docs/claims.md is gone, the branch file alone is the claim;
  - perf validity part A (issue #22), [PR #41](https://github.com/o-e-lytvynskyi/strategos/pull/41), 2026-10-29: per-second foreign-load telemetry on macOS, Linux and
    Windows, a preflight, the `invalid environment` verdict, sleep detection, ADR-0026 (proposed); the L1
    `ProtectedBlockIndexTest` timing moved to the L6 perf batch;
  - dependency review judges only a pull request's own changes, [PR #43](https://github.com/o-e-lytvynskyi/strategos/pull/43), 2026-10-29 (`dependency-graph.yml`);
  - perf validity part B, [PR #45](https://github.com/o-e-lytvynskyi/strategos/pull/45), 2026-10-30: the limit `min(10 %, 0.9 / N)` over at least 60 s in the GameTest
    perf gate and in JMH (`jmhCompare`), ADR-0026 Accepted after calibration round 5;
  - save/reload repairs (#23, #24, #25) by `lev1pes`, 2026-10-30, merged by [PR #30](https://github.com/o-e-lytvynskyi/strategos/pull/30): schema-3 saves bind template identities ([ADR-0027](adr/0027-save-template-identities.md)), reloads are validated against every live match, a swap invalidated after publication faults its match; legacy saves with built-ins past index 4 refuse to load (accepted by the owner, no further migrations).
- **Settled items moved out of "For the owner" (2026-10-25):**
  - 2026-10-22, consent for M1's tests: every kind of test, client windows included; with the lid closed a Mac window
    may not render, so client scenarios run on the Linux route on CI first and a Mac run is used only where a
    measurement needs this Mac. 2026-10-23: «мак до вечера в твоем распоряжении, можешь делать все, что посчитаешь
    нужным, чтобы ускорить разработку, кроме субагентов» (this Mac, windows included, no subagents); from that
    evening «пока без окон», lifted by the word of 2026-10-24 below;
  - 2026-10-23, go-ahead for M2: «когда закончишь М1 - приступай сразу к М2»; the M2 spec was written once T27 closed
    M1 and M1's acceptance items did not hold M2 up;
  - 2026-10-23 (evening), decisions taken on recommendation («Давай примем все решения что ты рекомендуешь и начнем м3
    пока без окон…; по поводу решений с байтами, держим в голове, что можно это оптимизировать»): the block writer's
    limits gate (1.15 ms a tick at p99, a tenth at the median) under gate `c`; PERF-14's baselines are this Mac's
    ([perf/client/m4pro.json](../perf/client/m4pro.json)), card PERF-14 done; goldens approved but `pose_high`; the JMH
    baseline is the full run of 2026-10-23 (18 benchmarks, [perf/baseline-m4pro.json](../perf/baseline-m4pro.json));
    QA-07.4 allows a kernel's events their messages (`OrcaBench` may spend 16 B a step on the stuck ladder's; an
    allocation-free bus stays a known follow-up); gates `c` and `e` join `a`, `d` and `g`; S10's footprint rule joins M1
    as T29; the five far-off decisions (D-03, D-06, D-07, D-20, D-21) stayed open (D-07 since decided, see item 1);
  - 2026-10-24, word «можешь любые тесты проводить и как закончишь м3 - начинай м4, все решения принимай сам, которые
    рекомендуешь»: any test, windows included; M4 started when M3 was done; recommended decisions taken and recorded;
    M3's window tests run together in its consent batch, T30. The earlier guess about `pose_high` (the scene's own
    ground still generating) was wrong: the edge was the server sending 5 chunks, settled in M3 T30 (scenes set their
    render distance without telling the server); the camera stays as it is;
  - the long-route planner (card PATH-08, HPA*) left the reserve and was built: T8 measured one unit's path across the
    384² proving ground at about 30,000 search steps, over the 20,000 cap, and 4.5 ms of server time, over the 2 ms a
    tick the budget allows all pathfinding; T28 added it, the same crossing now takes about 2,800 steps and a fraction
    of a millisecond, within 1 % of the best route ([M1 spec §1.6 D rows 42 and 47–53](milestones/M1-movement.md));
  - `jmhCompare` red since M3 T4, mostly from this Mac's state: three benchmarks read 16–26 % over the morning's
    baseline; `MatchBusBench`, whose code no M3 task touched, reads 14.4 µs at the commit before M3's code against
    12.0; the one real growth is M3 T2's relationships in template compilation, 6.36 ms against 5.86 (+8.6 %). At T9
    the gate named only `MatchBusBench` (14.3 µs), the rest within 15 %. Settled at M3's close: the full run of
    2026-10-24 read it at 14.1 µs again, so its entry was re-taken (14.1 µs; M1's and M2's tree read the same, so the
    Mac moved), the rest of the baseline kept, M3's new `TerrainEditBench` added;
  - the bot against itself always lets the west start win: ten seeded bot-versus-bot matches on the proving ground
    (M3 T28) all end with a winner at 15:19–15:34, all ten to faction 0, whose wave reaches the enemy centre about 22 s
    sooner and burns it first while faction 1's wave dies on the way; the first bot defends nothing (AI-05, M6), so
    M6's defence or evener start positions settle it ([M3 spec §1.8](milestones/M3-first-loop.md)); to watch one:
    `/strategos skirmish strategos:proving_ground observe seed=3`;
  - taken under the word of 2026-10-24, M3's per-unit perf baseline: the first-loop soak's figures
    ([perf/first-loop-m4pro.json](../perf/first-loop-m4pro.json)) are what M4's perf gate compares with, as M1's crowd
    soak was for M3; well inside every budget, the tick's own work (C) 4.2 ms at p95 of 23 (item 8 revisits the base);
  - taken under the same word, each can be undone: the M3 goldens (nine frames of `m3_goldens`, `art_look` with and
    without Sodium, `rts_goldens` and `overlay_goldens` re-recorded for M3's HUD, M2's `pose_high`; in
    `mod/src/devtools/goldens/`); PERF-14's results again with M3's HUD and the 16 chunks really sent
    ([perf/client/m4pro.json](../perf/client/m4pro.json)); ART-01.5: armoured crowds hold with Sodium, on vanilla 100
    selected armoured spearmen drew at about 21 fps, so M4 T3 gave vanilla a level of detail (an outline is the body
    alone; past 50 bodies a frame or 128 blocks the armour and items are left out), now 4.9 ms, two `m3_goldens` frames
    re-recorded (the selected worker's item is no longer outlined);
  - taken under the same word, the proving ground's version 3 (M4 T22): version 2 ran short of wood for M4's economy
    (each start had its grove of 1,080, the only other wood a forest 180 blocks off, outside any territory and nearer
    the east start), so after minute 8 the economy AI starved and over 30 minutes the east won every decided match;
    version 3 adds a wood of thirty oaks north of each start, all ten 30-minute matches are decided, 3 to the west and
    7 to the east; it changes the map's hash, so the frames that show the proving ground came up again in T27's
    consent batch;
  - the arena's computer players gathered nothing (found in M4 T21, fixed): the arena lies below height 0, and the
    economy AI, like the soaks' scenes, took a node's negative height for "nothing left to gather"; M3's perf base had
    been measured that way, with every worker idle;
  - taken under the word of 2026-10-24, M4's consent batch (M4 T27): new goldens `m4_goldens` on macOS and with Sodium
    in `mod/src/devtools/goldens/` (every resource node at its stages from 60 blocks, a selected deposit with its ring,
    the civic centre's and barracks' cards, the build page, foundations placed in order, a house past its damage
    stages, the animals); `m3_goldens`, `overlay_goldens` and `rts_goldens` re-recorded for M4's HUD (`rts_goldens`'
    "empty" click had fallen under the selection panel since M3); PERF-14 again, every budget held; each can be undone;
  - the new way of working (word of 2026-10-25): rules are tool-neutral in [AGENTS.md](../AGENTS.md) (CLAUDE.md imports
    it; Codex reads it as is) and bind every developer equally, every developer is external, the owner's own sessions
    too, joining is in [onboarding.md](onboarding.md); assignment first, by pull request: a claim pull request adds the
    developer's row to claims.md and their branch file (replaced 2026-10-29: the branch file alone is the claim) and is merged before any development
    (`tools/claims.py check` refuses overlaps and takeovers without the holder's approval), work is built on
    `dev/<developer>/<work>` and handed in as a pull request with the milestone report, reviewed by another session
    with delegated workers (`strategos-maintain` §4) and merged on the owner's «влей»; claim and release pull requests
    are records a maintainer session checks («прими клеймы»; since 2026-10-26 a human still approves each merge); the main session
    orchestrates on Opus and delegates to Sonnet and Haiku workers, a **demo** roster ([agents.md](agents.md)), roles
    change by pull request and leave demo on trial evidence; windows, recommended decisions, subagents, any test and no
    pauses are allowed by default, with reports after every milestone; context economy is a rule; the Minecraft and
    RTS knowledge base is here now: [kb/](kb/README.md).

Details are in [worklog.md](worklog.md).

## Known follow-ups (not blocking)

- **2026-12-18: the open items below, and every other open finding of M0–M15, are now cards of
  [M16 Hardening](roadmap/M16-hardening.md) (item 43).** This list is kept for history.
- M13's spec §10.4 follow-ups (2026-12-08): halo strips in page summaries (PERF-13), the M12 import's per-chunk
  lighting, a JMH re-baseline from `main`, a fresh `m_11_ai` run (PERF-11), `:core:test`'s CI budget watched as the
  suite grows (items 39–41).
- M12's PR #77 minors and the `:core:slowTest` CI timeout (item 40).
- fix-main review (2026-10-27, minor): a differential test of the rest shortcut (state hashes with it on and off in a
  dense settled scene); `RestingGround`'s reliance on `SurfaceGrid.version()` rising with every change, unstated and
  untested, and its slot reuse after a unit's removal; `IdleBench` does not assert its units settled; UNIT-05 and the
  idle300 javadoc should name the pacing and the preconditioning; the `ProtectedBlockIndexTest` ratio before and
  after its probe change is not recorded (the timing itself moved to the L6 perf batch in [PR #41](https://github.com/o-e-lytvynskyi/strategos/pull/41)).
- `mounted_cost` (perf batch) measures its foot and mounted phases one after the other, so a load that changes the
  CPU's speed between them skews the ratio (1.77 under the simulated desktop): interleave them, as `idle_300` does since
  M5 T18 (perf-validity-b's branch file).
- [01-feasibility.md](01-feasibility.md) §3 predates the architecture in places; its precedence
  note says the architecture and the ADRs win. §6.5 was re-estimated after M0 (2026-10-22).
- ADRs owed by future cards:
  - ECO-03's leaf rule, which amends ADR-0021 (ECO-16's amendment of ADR-0011 is written, M4 T7).
- Faction 0 wins all ten headless seeds of M3's bot, before M4 T6 as after it: the second slot's start, or its
  mirror, is worse for it. With AI-02's economy script on map v3 the split is 3 to the west, 7 to the east (M4 T22):
  no longer all one way, still the east's lean; AI-05's defence (M6) is where it gets looked at.
- T27's consent batch: the `livestock` goldens (ECO-16.5), and `m3_goldens` frames that show a start now show its
  animals and may need re-recording. A carcass's body is not kept across a save: after a restore its meat is still
  gathered, with no body.
- ADR-0022 waits for its confirmation at the first L7 session the owner plays.
- Budget F is measured for bare humanoids only; ART-01 (M3) runs the armoured pass.
- Modifiers are not yet saved or hashed: the first real source (TECH-01's research or an AI
  handicap) brings their input, snapshot field and hashing ([M1 spec §1.6 D row 66](milestones/M1-movement.md)).
- The server smoke failed once on CI (run 40037838166, M3 T17's commit): a debug walker of the group-move phase
  stood idle 3.1 blocks from its place (the check allows 1.5 plus the latch). The same code passed locally and on
  CI at T20's commit, so it is a rare flake of the arrival latch with eight walkers; watch for a second one before
  changing the reach.
- ECO-03's leaf rule amended ADR-0021 through ADR-0024 (M3 T8); the line above about it is kept for history.
- M7 re-review 2026-12-01 (minor): no test makes a C2S handler throw (C2sHandlers.java:58); MatchRuntime.damage()'s refusal is ignored by BodyEvents.java:85 and Protection.java:139 (log once per runtime); tools/t7_perf_completion.py and its test are run by no workflow (delete, or add to verify); the stale-epoch bucket tolerates 40 stale packets a second indefinitely; no test of the group-restore drop-then-reset path. QA-14 (M7 T24, the floating-platform gate) proceeds on its own claim, due at the formal MVP exit or 2027-Q2.
- M8 re-review 2026-12-04 (minor; the full text is in [PR #66's review](https://github.com/o-e-lytvynskyi/strategos/pull/66)); proposed as one `fix-m8-followups` claim (For the owner 37):
  - A. The `BlockFell` → `FxKind.BLOCK_BREAK` / `Audience.SeesCell` route has no test (`OutputAppliers.java:99-115`, `:255-265`). The audit row (`design/m8-outbound-channels.md:59`) cites a test that does not drive it. An L3 case is needed: one viewer who sees the cell, one who does not.
  - B. `Placing.world` answers BLOCKED / TOO_CLOSE / NOT_ON_LAND for enemy buildings on explored-but-unseen ground, and on every cell when `explored=true` (`Placing.java:49-54`). This belongs to FOW-06 (M15), and its card should name `Placing.world`.
  - C. `FogGate.canSee` → `FogAudience.allows(String, …)` copies `Channel.values()` and allocates an `Evidence` on every `broadcastToPlayer` (`FogGate.java:76-78`). Expose `allows(Channel, Evidence)`.
  - D. `BodyEvents.canSee` logs a full stack trace on every failed call (`BodyEvents.java:140-147`). Log the first, then rate-limit.
  - E. No test covers the fail-closed path of `BodyEvents.canSee` or the `applied` guard of `TrackerRefresher` (`:232-259`): an exception in `updatePlayer`, or a context change between plan and apply.
  - F. No direct test of `VisionSystem`'s team-projection cache: an ally moves, a team is locked or unlocked, a save is restored, then the result is compared with a fresh reprojection.
  - G. `Seen.tick` and `BuildingMemoryState.Entry.lastSeenTick` now mean "last changed", not "last observed". Rename the field or document it before a "seen N ago" display uses it.
  - H. The `aiOmniscient` exemption is keyed by faction, not by controller (`Ownership.java:35-39`), so a human slot in a Hard + `aiVision` faction is exempt too.
  - I. `TeamVision` is referenced only by its test, yet `kb/fog-contracts.md:3-7` lists it as integrated. Delete it, or test it against `VisionSystem.projectTeams`.
  - J. PERF-15: `crossBoundaryHits/Deaths` count every hit and death in the window (`CrowdSoak.java:300-306`), and `fogEdge` is asserted from the scene config (`PerfVerdicts.java:210`).
  - Nits:
    - `AiView.units()` (`:248-264`) no longer bounds the scan by `budget.spend`.
    - `perf.yml` prints `VisionBench.moveAndRestamp` without a limit.
    - `StrategosServer.java:423` calls `trackerRefresher.tick()` without a catch.
    - `FogTests.java:222-248`: the tick-alignment wait and the check run on different steps.
    - `GuardTest.anEnemyChargeAnUnknownOneAndOneselfAreRefused` and `BuildCommandTest`'s NOT_OWNER case now run only under reveal.
    - The `AFTER-M8` mentions at `milestones/M10-civilisations-and-depth.md` lines 22, 170, 395 and 564 are stale.
