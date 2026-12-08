# M12 on dev/lev1pes/m12

**Developer:** lev1pes (Codex, GPT-6 family) · **Branch:** dev/lev1pes/m12 · **Work:** M12 · **Base:** main @ 56840b46 · **Claimed:** 2026-12-04 · **Status:** merged 2026-12-07

**Note:** The user in this session authorized M12 start, sending the claim, development before claim merge, and future pushes to `dev/lev1pes/m12` after green checks on 2026-12-04; [claim PR #71](https://github.com/o-e-lytvynskyi/strategos/pull/71) contains only the branch file and used frozen head `dev/lev1pes/m12-claim`, so development on `dev/lev1pes/m12` did not add code to the claim PR. This authorization does not include merging into main. Delivered by [PR #77](https://github.com/o-e-lytvynskyi/strategos/pull/77), merged by the owner on 2026-12-07 (15d6787e); this status set on the owner's word on 2026-12-08.

## Now

- M12 incorporates `origin/main @ 6327a3e1`, including M11 PR #75 (`37d710fe`). AI-14 personalities and AI-15 levels are integrated; MATCH-08 is done.
- All post-M11 automated gates passed and independent review approved after remediation. The milestone is ready for a hand-in PR; see `docs/testing/m12-cumulative-ledger.md` for exact evidence and the still-open M11 PERF-11 AI slice.
- `UI-18` remains in progress for the external novice L7 playtest; `PERF-12` remains in progress for Mac budget F. Owner visual sign-off and Mac golden refresh remain open.

## Depends on unfinished work

| Milestone | What this work needs from it | Resolution |
|---|---|---|
| M11 | AI-14 personalities and AI-15 levels for MATCH-08 | Integrated and verified after merge of `origin/main @ 6327a3e1`. |

## Log

### 2026-12-07 — Post-M11 merge, MATCH-08 integration, cloud verification and review

- Merged `origin/main @ 6327a3e1` including M11 `37d710fe`; integrated AI personalities and difficulty levels and completed MATCH-08.
- Full verify `47725091011` passed 4,439 tests; post-M11 slow tests passed 74/74 core and 46/46 GameTests, JMH passed 32/32, and balance, opening balance, map-bias 800+80, PERF-12 and L4 scenarios passed. The ledger records runs, metrics, artifacts and the separately open PERF-11 AI slice.
- Independent review findings were fixed and follow-up spot-check approved, including the minimum GUI scale regression. External owner acceptance remains listed below.
- **Task delivery:** T1: `0938686b` (spec) and `6a8df42b` (claim PR #71); T2: `c0493974`; T3–T4 and T6: `ce145cee` and `455c7948`, finalized in `6576a1c3`; T5, T7–T11 and T13–T15: `6576a1c3`; T12 (M11 integration / `MATCH-08`): `459d5b77`, after `origin/main` merge `6ea7b672`; T16 (post-M11 verification and records): `34e2921d`, followed by PR #77 maintainer review fixes (cloud verify `47910486382`, aligned `m12_full_setup` strict repeats `47911538243` & `47912451264`, `m11_goldens` `47910506469`).

### 2026-12-06 — Automated pre-M11 closure and independent review

- **Cloud verification matrix:** Completed and archived evidence for map bias 800+80 (`47572923928`, 22/22 jobs pass), M7 perf (`47573453163`), M8 perf (`47573455429`), S11 (`47573457587`), `PERF-12` (`47583715686`, after fixing four workload/soak harness timing bugs in `GeneratedMultiplayerScene`, `CrowdSoak`, and `GeneratedMultiplayerSceneTest`), cumulative gates (`47585570973`: `coreStateMemory`, `openingBalance`, `balanceSheet`, `headlessMatches`, `-Pcompat` client), sharded `verifySoak` + 34/34 `runGameTestPerf` + `client-jar-smoke` + `qa19` (`47664454648`), paired JMH vs `484b3cba` (`47695470002`, max `1.022x <= 1.15x`), `balanceMatrix` baseline parity on `484b3cba` (`47695470002`, bit-for-bit identical `default-default-hard` counts, zero M12 regression), `verifySlow` (`47700354166`, 61/61 core + 46/46 GameTest slow after fixing lane collisions `34..44`, 30m task timeout, and `-Xmx6G`), `m12_full_setup` strict repeats (`47583717507`, `47584434079`, `47585023782`, and post-review `47708190294`, `NMSE = 0.0`), `m12_tutorial` (`47583719432`), and final full `verify` (`47709530494`, 4,536 tests green).
- **Independent review fixes:** Addressed all actionable findings from the full M12 review: deferred `allocateArenaSlot()` past bounds/fit validation in `MatchRegistry.createGeneratedInArena`; required at least two distinct teams in both `SkirmishScreen` and `FullSetupPlan` when `victory != NONE`; anchored bottom contiguous `baseRun` in `GeneratedMapPackage` so overhangs over air preserve gaps; documented §17.3 Budget A handling in `PerfVerdicts`; and renormalized CRLF line endings to LF. Follow-up review approved after cloud re-verification.

### 2026-12-04 — Continuation checkpoint; quota stop

- Integrated the authoring fixes, multi-tick startup and persisted minimum snapshot tick, pinned terrain tables, configured launch APIs, asynchronous full setup and tutorial request/admission/HUD routes. Preserve older root startup regressions alongside the new tests.
- Moved profile presets into `core.client.setup` to remove the content/protocol cycle. Applied cloud-generated balance and formatting artifacts from run [47394708534](https://github.com/o-e-lytvynskyi/strategos/actions/runs/47394708534); its producer succeeded, its original candidate verify failed formatting. This is not an integrated green verdict.
- Authoring RED [47395808811](https://github.com/o-e-lytvynskyi/strategos/actions/runs/47395808811) reproduced two exact-height/clearance assertion failures. Startup RED [47396770456](https://github.com/o-e-lytvynskyi/strategos/actions/runs/47396770456) stopped at ErrorProne NonApiType in MapPackageLoader before executing regressions. Changed the helper parameter from TreeSet to Set locally; not cloud-verified.
- No local Gradle/build/tests. No new task-branch commit/push, hand-in PR or main merge. All combined source changes remain uncommitted and unverified; final independent review not run.
- Stopped at 92% of the five-hour quota as required. T15 contains an unintegrated startup-performance draft only; full A–G/stress evidence, real-client checks and L7 remain pending.

### 2026-12-05 — M12 verification checkpoint

- **Verification:** CI run [47437921460](https://github.com/o-e-lytvynskyi/strategos/actions/runs/47437921460) succeeded at `18a7f887a7c061575f51ced988a0d5f993afec9b`. Independently retrieved XML reports 4,504 passed, 0 failed/errors/skipped across 572 suites, including 360 GameTests. This run verifies the integrated code frozen in that snapshot, including startup, authoring, setup and tutorial changes; it does not cover later edits or complete the remaining gates. The task-branch head is unchanged.
- **Startup regressions:** strict startup RED [47425450146](https://github.com/o-e-lytvynskyi/strategos/actions/runs/47425450146) exposed four expected failures against the old registry/runtime; GREEN startup runs [47426704674](https://github.com/o-e-lytvynskyi/strategos/actions/runs/47426704674) and [47430116358](https://github.com/o-e-lytvynskyi/strategos/actions/runs/47430116358) passed all four using the same production startup source. No repeat reproduction was needed.
- **Invocation strategy:** first standalone core invocation completed successfully in 5m27s including build; the second `:mod:test verify` invocation completed in 7m15s with core UP-TO-DATE. The lead adopted two sequential invocations in the root workflow; no caps or gates were weakened. This records the chosen workflow, not a causal performance claim.
- **Fast verification and remaining checks:** run [47434462607](https://github.com/o-e-lytvynskyi/strategos/actions/runs/47434462607) found three fixture issues; these were fixed (creative actual mode, exact 36-corpus counts, and revealed tutorial rules). L3 matrix run [47524741970](https://github.com/o-e-lytvynskyi/strategos/actions/runs/47524741970) at `032777` (source identical to `18a7f887`) passed four selected tests, 1/1 each, covering 80 seeds (0–19 per script): mainland 52.171s, river 94.178s, highlands 100.523s, forest 94.933s. The 800 AI-bias cases remain unrun; control run [47527460948](https://github.com/o-e-lytvynskyi/strategos/actions/runs/47527460948) was canceled after a control-plan misreading and supplied no counted results. Latest verified task-branch revision remains `455c794873dc8dfd313b486c728708c0a650f872`; task branch head is unchanged and WIP remains uncommitted. M12 remains 5/16 evidenced complete. Final review and cumulative gates remain pending. T15 startup performance compiled but is unmeasured; the full workload draft is unintegrated with four review fixes in progress, and its performance tests remain unmeasured. Source `3b39` compile-only run [47526692926](https://github.com/o-e-lytvynskyi/strategos/actions/runs/47526692926) passed both GameTest and Devtools Java compilation, but ran no tests. Full verify at `f9b8a367`, run [47527360883](https://github.com/o-e-lytvynskyi/strategos/actions/runs/47527360883), remains in progress; L4 full setup run [47527117983](https://github.com/o-e-lytvynskyi/strategos/actions/runs/47527117983) at `3b39` also remains in progress, and no PNGs were viewed. New test-only core state-memory agent at `own` compiled but remains unmeasured; no task completion is claimed. AI-bias run [47527635724](https://github.com/o-e-lytvynskyi/strategos/actions/runs/47527635724) at `cf5c8e03` started at 13:55:35Z and remains in progress.


### 2026-12-04 — M12 resumed

- **State:** merged `origin/main @ 484b3cba` into the working branch; latest prior own pushed commit is `71f00d3c`. The upstream update changed process rules and claim records only.
- **Progress:** T1/T2 remain complete (2/16). Generation/authoring 20/20, package adapter 1/1 and latest setup model 13/13 passed focused checks, all exit 0; current combined WIP still needs full verification.
- **Parallel work:** scripts and tutorial have isolated worktrees and verified test-first RED runs; no additional task is marked complete. Current state: `build/m12-state.md`.
- **Next:** verify and review the current combined phase, continue all remaining M12 tasks, commit/push green work; never merge into main.

### 2026-12-04 — User-requested pause

- **Saved state:** last fully verified and pushed commit `71f00d3c`; current source edits remain uncommitted. Backup: `build/m12-pause-2026-12-04.zip` (18 main-worktree files and 5 setup files; unrelated `outputs/` excluded).
- **Verified:** T3/T4/T8 focused core run passed 20/20, exit 0, 1m09s; independent core review approved. This does not complete the tasks' full gates.
- **Pending:** the new T5 package adapter has not been compiled or reviewed; the latest setup review fixes have not been retested. No new task is marked complete.
- **Retained worktree:** `../strategos-wt/m12-setup`, branch `dev/lev1pes/m12-setup`, contains five uncommitted setup files; keep it until integration. This work spans sessions.
- **Next:** follow the handoff, finish review and verification before committing or pushing. The user's green-push authorization persists; never merge into main.

Newest first; one entry per session in the worklog's shape.

### 2026-12-04 — M12 T2 complete

- **Baseline** — `verifyFast` printed `BUILD SUCCESSFUL` after 5m45s; 36 actionable tasks (24 executed, 7 from cache, 5 up-to-date); 3,218 tests, 0 failures, 0 errors, 0 skipped. Shell exit code was not captured.
- **T2 · Generation request, height field and player layouts** — local commit `c0493974`, 357 lines across 6 files, 9 new tests. Focused final run: 9 tests, 0 failures, 0 errors, 0 skipped (exit 0, 14 s); formatting passed (exit 0, 3 s).
- **Verification** — `verifyFast` printed `BUILD SUCCESSFUL` after 2m54s; 3,227 tests, 0 failures, 0 errors, 0 skipped (459 XML reports; exact shell exit unavailable). Full `verify` passed with wrapper and `build/m12-t2-verify.exit` exit 0; `BUILD SUCCESSFUL` after 6m33s, 90 tasks (57 executed, 33 up-to-date).
- **Post-merge verification** — `verifyFast` passed with shell and sentinel exit 0; `BUILD SUCCESSFUL` after 2s, 29 tasks (3 executed, 26 up-to-date). Checked aggregate result: 3,227 tests, 0 failures, 0 errors, 0 skipped; test results were up-to-date/reused, not rerun in this invocation.
- **Reviews** — independent spec review approved after five findings were fixed; independent code review approved after two findings were fixed (128 cap and version handling).
- **Next:** Continue T3 · Mainland generator and canonical package identity.

### 2026-12-04 — M12 T3 start

- **Authorization** — The user authorized future pushes to `dev/lev1pes/m12` after green checks and continued M12 through completion; main merges remain unauthorized.
- **Pushed commits** — The three completed commits were pushed; branch head `71f00d3c`.
- **T3–T4 · Generation and validation** — worker implementation ready; verification not yet complete.
- **T8 · Map authoring** — lead added `MapAuthoringTest` test-first; build is next.
- **T11 · Setup model** — worker implementation in worktree `../strategos-wt/m12-setup`, branch `dev/lev1pes/m12-setup`; no commits yet.
- **Next:** Continue T3–T4, T8 and T11; no newly completed tasks recorded.

### 2026-12-04 — M12 T1

- **T1 · Specify M12 and dependency plan** — spec completed; `python tools/roadmap.py check` passed (246 cards, 0 problems, exit 0); `PYTHONUTF8=1 python tools/claims.py check --base origin/main` passed (21 claims, 0 problems, exit 0).
- **Claim** — Commit `6a8df42b`; claim PR #71 contains only the branch file, merged to main at `171e6114` on 2026-12-04 00:47:42 UTC.
- **Next:** T2 · Generation request, height field and player layouts.

## For the owner

- **CI capacity:** After M11 expanded `:core:slowTest` to 37 classes, the single task hits its 20-minute Gradle timeout on 2-vCPU GitHub runners (`47725099485`, `47805128885`). Should a follow-up PR commit a checked shard selector and completeness aggregator in `nightly.yml`, or raise the task timeout?
- **PR #77 follow-up claims:** async authored map loading, a global `pending()` deadline and failure-path tests (`FullSkirmishes`, Minors #4/#9); per-player namespace, cooldown, logout eviction and permission tests for `/strategos map` (`MapCommands`/`MapDrafts`, Minor #5); atomic temp-directory swap in `MapExporter` (Minor #7); move test-only synchronous `createGenerated*` helpers and add an L3 test for `createConfiguredInArena` (`MatchRegistry`, remaining Minor #8); eager personality validation in `FullSetupPlan.create` (Minor #11); `tools/m12_perf_reports.py` validator and `PerfVerdicts` §1.6 D rows for `GeneratedMultiplayerScene` (remaining Minor #14); export-to-restore coverage with population and a `WorldReconciler` spent-treasure test.
- Sign off Linux `m12_full_setup` goldens under `mod/src/devtools/goldens/linux-llvmpipe/m12_full_setup/`, including the updated `m12_setup_slots.png`, and `m12_tutorial` goldens.
- Refresh `mod/src/devtools/goldens/macos/m11_goldens/` on Mac for the unified tabbed setup screen and sign off the result.
- Measure Mac `PERF-14` client budget F for `PERF-12`.
- Run the timed `< 20 min` novice L7 playtest for `UI-18`, following `docs/testing/tutorial-l7-protocol.md`.
- Main's `perf/jmh-suite.json` omits `BorderBench.extractSection`; the official comparison used all 32 archived benchmarks directly. M11 `PERF-11` remains open: `m_11_ai` AI slice max 13.08 ms > 5 ms.

## Decisions taken

- **2026-12-07 — Refresh setup slots golden:** Adopt the personally inspected Linux `m12_setup_slots.png` showing the active Aggressive personality and always-visible disclosure; two strict repeats passed. Owner sign-off remains pending; undo by restoring the previous golden with matching UI behavior.
- **2026-12-07 — One-off core slow-test cloud evidence:** Runs `47810696690`, `47815183817` and `47819141884` sharded verification only on the private cloud-check branch, covering all 37/37 unique `@Tag("slow")` classes and 74/74 tests with no duplicates or drops. This was one-off evidence, not a committed repository change: `:core:slowTest` in `core/build.gradle` remains a single task with a 20-minute timeout, and `.github/workflows/nightly.yml` remains unchanged.
- **2026-12-07 — GameTest slow batch capacity:** Against pre-M12 control `484b3cba`, before M12's 80 L3 map-seed imports, M12 added `MapSeedSmokeTests` (4 scripts × 20 physical 256²–384² imports), `MapAuthoringTests`, `SkirmishTests`, and `TutorialTests`, raising `:mod:runGameTestSlow` to 46 tests. Sequential map imports require over 4 GiB peak heap; the batch takes about 8.8–10.3 minutes on 2-vCPU CI runners (617.8 s pre-M11 in `47700354166`, 529.1 s post-M11 in `47805128885`), exceeding the original 10-minute guard and default JVM heap. Set the task timeout to 30 minutes and heap to `-Xmx6G`. Undo by reverting `mod/build.gradle`'s `runGameTestSlow` timeout to 10 minutes and heap to default once `MapSeedSmokeTests` (80 L3 seeds) is sharded into a separate slow batch.

- **2026-12-06 — Stage normalized `m12_full_setup` goldens for owner sign-off:** Adopted five normalized 640×360 Linux llvmpipe frames under `mod/src/devtools/goldens/linux-llvmpipe/m12_full_setup/` after fixing the setup screen's clock/capture stability and passing four strict normal+altered runs (`47583717507`, `47584434079`, `47585023782`, `47708190294`; all normal frames `NMSE = 0.0`, all altered rejected). Remains flagged for explicit owner approval at PR review.
- **2026-12-06 — Document `qa19` client llvmpipe 1-tick race transparently:** `cumulative-qa19` (`47664454648`) passed the authoritative server byte check (`0.54% <= 5%`, `ScenarioBot` clean disconnect) while the client scenario stopped at `ticksConnected=1599` (1 tick short of 1600 due to pre-existing M2 `ScenarioRunner.hasRenderedAllSections()` reset latency under software llvmpipe); left M2 devtools untouched and recorded both facts verbatim.
- **2026-12-06 — Pin pre-M11 control `484b3cba` for M12 parity checks:** Following M11 PR #75 merge into remote `main` (`37d710fe`), ran paired JMH and `balanceMatrix` controls against `484b3cba` (`47695470002`), proving zero perf or balance regression attributable to M12 before M11 integration.
- **2026-12-05 — Adopt Linux tutorial goldens under delegated "Decide and record":** accepted three personally viewed `m12_tutorial` frames after baseline [47559467557](https://github.com/o-e-lytvynskyi/strategos/actions/runs/47559467557) and strict repeats [47560527378](https://github.com/o-e-lytvynskyi/strategos/actions/runs/47560527378), [47561146521](https://github.com/o-e-lytvynskyi/strategos/actions/runs/47561146521). All raw PNGs are byte-identical; all six normal comparisons have NMSE 0 at the unchanged 1e-5 limit, and all six altered frames fail. No masks. Seed42 and state hashes at80/90 match. Undo by moving the three PNGs back to `goldens-proposed`; the owner retains the review veto. This is L4 image evidence, not novice L7 acceptance.

- **2026-12-05 — Reproducible authored tutorial:** use explicit seed 42 for the scripted lesson so starting positions and coaching instructions repeat; ordinary skirmishes retain their existing seed behavior. UI-18 specifies an authored lesson and does not require random starts. Assert the launch option and admitted core seed, and record state hashes at fixed capture ticks 80/90. Tutorial seed/camera GameTests passed at [47559456218](https://github.com/o-e-lytvynskyi/strategos/actions/runs/47559456218) (2/2 XML). Undo by reverting the seed and associated lesson-contract assertions together.

- **2026-12-05 — Setup acceptance clock:** run the deterministic setup acceptance scenario at exactly 80 core ticks so the active-world frame can be compared at a fixed simulation state; this scope applies to the scenario and does not change production clock behavior. Undo by reverting the scenario's fixed-clock setting and its assertion together. Strict visual baseline and repeat comparisons remain pending.

- **2026-12-05 — Native opening supply and generator v2:** add 48 physical trees per non-Forest start after the exact reachable-wood RED (400 versus 2,790). Forest geometry is preserved. Bump generation requests/presets to v2; embedded v1/v2 map provenance remains readable. This prevents silently reproducing an old seed with new terrain. Undo by reverting the groves and shared version together; retain old stored provenance. Replace frozen v1 generation hashes with reviewed cloud-produced v2 hashes, preserving exact terrain/package regression assertions.
- **2026-12-05 — Fixed-seed matrix shards:** split each unchanged 0..199 seed set into four ranges of 50 because Highlands hit the 90-minute job boundary. Aggregate exactly 800 unique same-SHA/version outcomes with the unchanged 120-win ceiling and zero errors; retain actual MatchEnded evidence for early mutual elimination. Undo by restoring the monolithic invocation, with no change to seeds or verdict.
- **2026-12-05 — Fixed-tick devtools harness:** use pause/resume only in the deterministic devtools harness to pin tick budget at 80/90 while retaining real tutorial F9, scroll, Skip and resume controls; cloud result adds 10 engine steps during pause and score 80. Undo by removing the devtools harness integration; production controls remain as before.

- 2026-12-04 · Continue M12 through completion and push to `dev/lev1pes/m12` after green checks — user-authorized for this branch; does not authorize merging into main — reversible by stopping branch work and informing the user.
- 2026-12-04 · Use the recommended design: the generator produces deterministic seeded output through the existing package importer — keeps generation reproducible and uses the established import path — reversible by changing the generator output contract and importer integration.
- 2026-12-04 · Trial the recorder role — pass: scoped record updates and both checks completed as assigned; reversible by reassigning record upkeep.
- 2026-12-04 · Recorder follow-up trial — fail: a record update replaced completed baseline evidence with inaccurate current-run status; corrected before commit. Reversible by reassigning record upkeep.
- 2026-12-04 · Trial the runner role for baseline metadata — fail: the initial run did not capture the shell exit code. Final focused, full and post-merge runs captured exact exit metadata; future runs retain both wrapper status and an exit sentinel.
- 2026-12-04 · Trial the reviewer role for independent implementation review — pass; the implementation review approved after findings were addressed. Reversible by reassigning review.
- 2026-12-04 · Trial the runner role for full verification — pass: wrapper and sentinel captured exit 0 and the Gradle success marker. Reversible by using another bounded runner workflow.
- 2026-12-05 · Use two sequential verification invocations in the root workflow — first standalone core completed in 5m27s including build; second `:mod:test verify` completed in 7m15s with core UP-TO-DATE. Adopted as the workflow; no caps or gates weakened, and no causal performance claim is made. Reversible by returning to one combined invocation if later evidence supports it.
- 2026-12-05 · Add a test-only core state-memory guard with a 64 MiB cap, using the existing binary-byte convention and measuring distinct `MatchCoreImpl` retained state (scheduler, scratch state and journal included; exact global `MatchLog.log` excluded). Fail closed on inaccessible host references or cap overflow; controls cover cycles, shared references and collection capacity, with a 64 MiB + 1 negative case. The change is test-only and remains unmeasured; reverse by removing its test, JAR and workflow integration if later evidence shows the guard is not useful.

## Pitfalls

- None.

## Review

PR #77 maintainer findings fixed in this PR: all three Majors (the 30-minute/`-Xmx6G` decision with attribution and undo; core sharding identified as one-off evidence and CI capacity raised above; `SetupPresets.load` per-entry resilience and stale generated preset tests); stale post-M12 marker removed from `AiDisclosure.java`; task-to-commit mapping above; `m12_setup_slots.png` disclosure aligned inside the button column below Personality; `BlockWriter`/`Protection` negative owner namespace for treasure markers and explosion GameTest (Minor #6); `MatchRegistry` deferred arena slot allocation (Minor #8); `C2sHandlers.fullSetup` `RuntimeException` catch (Minor #10); `MapChecker` expected Y in the missing-surface diagnostic (Minor #12); `TreasureStore` distance and faction-neutral tie-breaking with a two-faction test (Minor #15); `.claude/skills/strategos-dev/SKILL.md` restored to `origin/main` and unused `tools/validation-runtime-cache.init.gradle` dropped (Minor #16); and the `PERF-12` dispatch-only and `MAP-04` draw-rate documentation notes (Minors #13–#14). Remaining follow-up claims are listed under For the owner.

Post-M11 independent review found missing JSON and levels type guards, AI disclosures, hidden slot team/civilisation preservation, and dot-segment path rejection. All four were fixed. Follow-up verified three and identified the 320x174 minimum GUI fallback; that fix passed `SkirmishDisclosureTest` and final spot-check review approved.

Approved after remediation: full M12 diff review against `M12-maps-and-setup.md`, `04-architecture.md`, and ADRs raised no critical blockers; actionable findings (`MatchRegistry.createGeneratedInArena` slot leak, single-team victory setup validation in `FullSetupPlan`/`SkirmishScreen`, `GeneratedMapPackage` overhang column-fill anchor, `PerfVerdicts` §17.3 comment, CRLF cleanup) were fixed, re-verified in cloud (`47708190294`, `47709530494`), and approved on follow-up review. Note for owner: normalized Linux `m12_full_setup` goldens await formal sign-off during PR review.
