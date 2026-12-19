# M16 on dev/o-e-lytvynskyi/m16

**Developer:** o-e-lytvynskyi · **Branch:** dev/o-e-lytvynskyi/m16 · **Work:** M16 · **Base:** main @ 6d16574c · **Claimed:** 2026-12-19 · **Status:** in progress

**Note:** On 2026-12-19 the owner assigned M16, including the spec and all 17 [Hardening cards](../roadmap/M16-hardening.md#cards), requested a claim pull request and authorized immediate work before its merge, taking the recommended decisions. [Claim #86](https://github.com/o-e-lytvynskyi/strategos/pull/86) merged on 2026-12-19 at `6f0c2a96`. The claim head is frozen at `dev/o-e-lytvynskyi/m16-claim`. Merges and final acceptance remain with the owner.

## Now

- **Milestone:** M16 Hardening, 7 of 27 tasks done, [spec](../milestones/M16-hardening.md).
- **In progress:** M16 integration since 2026-12-19. T4–T5 and T9–T22 are under integration and verification. T2–T3 and T24 still need hosted or owner evidence.
- **Last finished task:** T21 (2026-12-19).
- **Next task:** T22 · Client crosshair, view restoration and scenario checks.
- **Merged from main last:** 6f0c2a96 (2026-12-19).

## Depends on unfinished work

- None. M0–M15 have landed for the affected code. M14 Part E and M17 are independent.
  QA-21, PERF-19 and CORE-13 follow QA-20, and PERF-20 follows PERF-19 within M16.

## Log

### 2026-12-19 — Integration

- **T21 · CAM-08 server** — The architecture rule caught a camera packet outside NetGateway. Routing it through the gateway and adding a real unpair and re-pair in FirstPersonTests passed all 16 architecture checks, 859 L2 and 434 required GameTests. Client framing remains in T22.

- **T12 · PERF-19 report contracts** — The factor-one M12 dispatch now validates the eight reports together, including recovery deadlines, terrain identity, exposure, load validity and the heap negative control. The benchmark inventory test ties VisionBench to the suite and baseline. The combined run passed 141 Python checks and verify. Real dispatch results remain open.

- **T20 · DATA-06** — The 12 supplied scenario and campaign files use canonical names. The schema and command tests cover misspellings, invalid chapter transitions and coordinates outside the playable area. The combined verifyFast and verify run took 123 s with 4,526 L1, 859 L2, 16 architecture checks and 434 required GameTests. The first overlapping build lost test fixture resources and binary results when another build rewrote them. Serial verification passed.

- **T8 · NET-10** — Damage logs once per runtime even across lifecycle changes.
  A 40/s stale stream disconnects at 100 ticks. Controls include reconnect, tick rollover,
  quiet periods, peer isolation and the unchanged burst budget. Six parallel implementation
  trials across T6–T8 and an independent review used Codex GPT-6.3 Astra high.

- **T7 · FOW-08** — The lock contention test holds the logout monitor while 32 senders
  deliver ordinary packets and bundles. The nested bundle control passes because NeoForge
  flattens BundlePacket on construction. A review found that a failed repair lost pending
  arrivals. Repairs now finish per viewer before the failure reaches the server boundary.
  The working tree passed verifyFast and verify with 421 server cases.

- **T6 · QA-22** — With the real guards temporarily removed, both BodyEvents tests,
  stale pairing, recipient replacement and the BlockFell GameTest failed as expected. The C2S
  handler and group-restore tests also caught a propagated throw and missing authority reset.
  The suspected FogTests misalignment did not reproduce. Both phases now prove a periodic
  registry read. The outbound audit names the test that actually applies BlockFell.

- **T5 · QA-22** — The L1 projection and command tests caught disabled team/source
  invalidation, restore accumulation and fog/ownership checks. The ORCA comparison, grid
  version and slot tests failed with the corresponding guard removed. The replay case
  detected missing pre-edit floor history. Three independent implementation trials
  (Codex GPT-6.3 Astra high). Integrated verify and jmhClasses passed in 104 s.

### 2026-12-19 — M16 claim and CI checks

- No competing claim or reservation. Roadmap check passed for 278 cards.
- **T3 · QA-20, local** — The hosted perf matrix covers 28 regular, one prewarm and 6 + 5 long
  scenes. The local prewarm reproduced zero pages in 353 ms and still zero after 113 s with
  pacing. Explicit generation inside the measured interval passed at 1,277 ms, 2,224,400 nav
  bytes, all 1,024 pages. The XML and JSON checker passed. Final verifyFast + verify passed
  in 88 s, 122 Python tests and 420 GameTests (65.67 s). Hosted perf still required.
- **T2 · QA-20, local** — All six slowTest partitions executed with `--rerun`. Times by shard were
  271, 165, 158, 152, 171 and 157 seconds. Exact XML aggregation matched 45 classes and 96 cases.
  Dry selection rejected shard 7. The local results exercised the working tree and do not count
  toward hosted evidence. The 20-minute timeout is unchanged.
- **T24 · QA-24, partial** — 36 open alerts reconciled with 38 version/advisory rows. Checked all five open bump PRs. No alert or PR state changed. Integrated verifyFast and verify passed in 91 s, including 122 Python checks and 420 GameTests in 67.47 s.
- **T23 · QA-23** — 9 roadmap tests. Confirmed and corrected all three ADR mismatches, resolved four stale night-vision references and closed PERF-11 on M14's recorded result. No branches removed. Integrated verify passed in 102 s.
- **T1 · QA-20** — The stale XML name, old log format and wrong single-seed difficulty now fail their regression controls. All 96 T1 Python tests pass. The integrated verifyFast passed in 88 s and verify in 102 s (4,482 core, 815 mod, 420 server and 200 soak cases including concurrent M16 checks).
- **Spec** — 17 cards, 27 tasks. Baseline verifyFast passed in 91 s. The existing slow XML has 45 classes and 96 tests in 1,041 s, with one class taking 261 s.
- **Next:** T5–T6 (QA-22) can proceed independently. For T4, sample the first matching
  building frame before switching to the 20-tick cadence. Lobby and camera checks need
  tick-based guards. Run full slow batches under load and on CI separately from the L1 shards.

## For the owner

- QA-24, 2026-12-19. All five bump PRs were 738 commits behind main at review. Close #48
  (fastutil) and #51 (SLF4J) to keep the compile-only versions equal to Minecraft's. Close
  #49 (JUnit 6) until FML supports it. Refresh #50 and #52 together against the current
  workflow inventory, review the action pins and run the checks before merge. None of these
  bumps fixes the critical Netty alert. Revisit the platform before release. The GitHub
  comparison is disabled for this private repository, so no hosted pass is claimed.

- Final CI evidence includes three consecutive green nightly and full-ci runs on main.
  A quiet Mac run on main and decisions on merging dependency updates remain with the owner.

- QA-23 inventory, 2026-12-19. The remote still lists `dev/lev1pes/` branches
  `m12-cloud-check`, `m12-red-check`, `m12-startup-red-check`, `m12-startup-regression`,
  `m15-claim`, `m15-cloud-check` and `dev/o-e-lytvynskyi/long-runs`. Check with their
  holders before retiring them. Nine pre-existing T3 worktrees outside the standard folder
  remain untouched. Their branches under `t3/` are `m14-map-import-light`,
  `map-import-review-fixes`, `implementer-brief-t9b`, `m14-t1-split-matchregistry-netgateway`,
  `m13-t8-implementation`, `m13-t9a-implementation`, `m13-t7-implementer-task`,
  `m13-t8-terrain-spike` and `m13-t7-implementer-brief`.

## Decisions taken

- 2026-12-19 · Use the spectator camera with a transient binding to the original login and hero. Reissue the view upon re-pairing because a camera packet arriving before a spawn has no effect. Disable commanderHero to use the existing drop point.

- 2026-12-19 · Record the existing 600-unit absolute A and double-load C gates and the population refill contract in M12 §1.6. The earlier spec had no §1.6. Changing these rules requires matching changes to both the workload and its independent report validator.

- 2026-12-19 · Retire extends, researchTime, aiProfile and victoryRule. No shipped content uses these aliases. Restore explicit migration only for a documented file format. Carry-over describes entry into the current chapter, each flag defaults to false and the first chapter cannot inherit. Live transfers need a separate campaign player.

- 2026-12-19 · Allow stale frames for five seconds. More than 20 quiet ticks or a new login ends the
  run. Retain the existing limiter independently. Remove the duration guard only with a
  bounded alternative.

- 2026-12-19 · Keep AI sight keyed by primary faction, including a human co-controller of a very_hard AI
  only with aiVision enabled. Changing that needs per-command controller origin. Preserve
  legacy journal placement without the new sight check. Remove unused TeamVision in favour
  of checking VisionSystem against a fresh projection. Memory ticks date the last change.
  Replace the redirect with a composable wrap, retaining the logout guard only for terrain.
  Restore the previous hook and inventory together if the engine no longer supports the wrap.

- 2026-12-19 · Keep the GameTest callback order. The engine executes adjacent successful sequence steps
  on the same tick. Retain the explicit registry-read controls until a stronger probe exists.

- 2026-12-19 · The old IdleBench cluster still moved after 1,000 ticks. Use a regular 300-unit grid
  in the same arena and assert idle state and four stationary turns. The timing series
  changes workload. Keep the existing limits and restore the cluster only with a proven
  settling procedure.

- 2026-12-19 · The owner requested continuous delivery through M16. Use the passing local T2/T3 implementation as the prerequisite for development, while retaining all hosted requirements for acceptance. Exercise independent slices in parallel and run the cumulative gates on the integrated tree before committing.

- 2026-12-19 · Load the remote fixture footprint synchronously in the measured GameTest.
  The region has no tickets or player. Production capture remains non-loading. Remove the
  fixture step only if the test owns another source of chunk residency inside the same budget.

- 2026-12-19 · Keep the existing game/build advisory decisions version-specific. An offline record check runs on private pull requests, with a separate authenticated read-only comparison to open alerts. Update the record and independent checksum on platform changes. No global advisory exclusions.
- 2026-12-19 · Runner, two research trials and one independent review (Codex GPT-6.3 Astra high) passed. The runner confirmed seed 7 was easy over 54,000 ticks with replay equality. Research identified the decay sampling phase and toolchain pins. Review added a negative control for dropping a version when the same alert is still recorded elsewhere.

- 2026-12-19 · Keep ADR-0028 for civilisation rules given its many source references. Move the diplomacy record and current links to 0036. The index maps older references back to the same decision. Reverse the move and retarget links together if reassigned.
- 2026-12-19 · Partition L1 by whole class using descending historical times and assign each to the least loaded runner. The largest class is indivisible. Rebalance in the manifest after measurements. Keep a single local task without a selector.
- 2026-12-19 · Isolate prewarm and split the eleven long perf scenes between two runners under the existing 180-minute job limit. Recombine only with hosted timing evidence.
- 2026-12-19 · Three implementation trials and one review (Codex GPT-6.3 Astra high) passed. The review added exact case inventory, fresh execution and per-shard perf XML checks.


- 2026-12-19 · Keep the historical T7 validator, pin its 21+3 manifest in tests and run both Python test trees from verify. Removing the tool would lose the interrupted-run check. Revert this wiring only with a replacement check.
- 2026-12-19 · Compute mirror difficulty from the full seed position. Each one-seed CI job used to restart at very_easy. Preserve the unsharded order and change both producer and validator together if Levels changes.
- 2026-12-19 · Two implementation trials and one independent review (Codex GPT-6.3 Astra high) passed. The review led to rejecting mixed-format logs, checking nested tools, documenting the safe tar extraction API and checking the historical T7 scene names.

- 2026-12-19 · Apply the owner's instruction to take M16 and the recommended decisions to the complete 17-card scope (STATE item 43). Revisit individual tasks if the owner narrows that scope.
- 2026-12-19 · Trial runner and two research briefs (Codex GPT-6.3 Astra high) passed. Baseline, class costs and the hosted perf inventory supplied independent checks for T1–T3.

- 2026-12-19 · Keep the claim on a separate head so implementation pushes leave its diff unchanged.
  Retire the claim head after merge.

## Pitfalls

- [Remote GameTest regions](../kb/minecraft-mod-gametest.md#a-remote-gametest-region-needs-its-own-chunk-loads).
- [Dry-run cardinality](../kb/minecraft-mod-build.md#junit-dry-runs-and-parameterized-tests) and [global seed positions](../kb/minecraft-mod-gametest.md#a-sharded-gametest-keeps-its-full-run-position).
