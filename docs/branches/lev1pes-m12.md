# M12 on dev/lev1pes/m12

**Developer:** lev1pes (Codex, GPT-6 family) · **Branch:** dev/lev1pes/m12 · **Work:** M12 · **Base:** main @ 56840b46 · **Claimed:** 2026-12-04 · **Status:** in progress

**Note:** The user in this session authorized M12 start, sending the claim, development before claim merge, and future pushes to `dev/lev1pes/m12` after green checks on 2026-12-04; [claim PR #71](https://github.com/o-e-lytvynskyi/strategos/pull/71) contains only the branch file and used frozen head `dev/lev1pes/m12-claim`, so development on `dev/lev1pes/m12` did not add code to the claim PR. This authorization does not include merging into main.

## Now

- **Milestone:** M12, 5 of 16 tasks evidenced complete: T1–T4 and T6; all other work remains WIP.
- **In progress:** startup/authoring corrections, full setup route and tutorial route integrated locally; no combined green verdict or final independent review.
- **Last verified revision:** `455c794873dc8dfd313b486c728708c0a650f872`, cloud run [47375502160](https://github.com/o-e-lytvynskyi/strategos/actions/runs/47375502160): 4397 tests, zero failures/errors/skips. Applies to committed generation only.
- **Next:** preserve all WIP; format in cloud and verify the exact integrated snapshot. First reproduce startup regressions on a compilation-clean pre-fix snapshot; complete T7/T12/T14/T15/T16 and cumulative gates. Never merge main.
- **Merged from main last:** `484b3cba` via `9452a852`. M11 remains unmerged; retain `AFTER-M11`.

## Depends on unfinished work

| Milestone | What this work needs from it | Plan: independent / against a contract / after | `AFTER-M<n>` markers |
|---|---|---|---|
| M11 | AI-14 personalities and AI-15 levels for MATCH-08 | Against the existing setup/Levels contract; add marker at integration | `AFTER-M11` at integration |

## Log

### 2026-12-04 — Continuation checkpoint; quota stop

- Integrated the authoring fixes, multi-tick startup and persisted minimum snapshot tick, pinned terrain tables, configured launch APIs, asynchronous full setup and tutorial request/admission/HUD routes. Preserve older root startup regressions alongside the new tests.
- Moved profile presets into `core.client.setup` to remove the content/protocol cycle. Applied cloud-generated balance and formatting artifacts from run [47394708534](https://github.com/o-e-lytvynskyi/strategos/actions/runs/47394708534); its producer succeeded, its original candidate verify failed formatting. This is not an integrated green verdict.
- Authoring RED [47395808811](https://github.com/o-e-lytvynskyi/strategos/actions/runs/47395808811) reproduced two exact-height/clearance assertion failures. Startup RED [47396770456](https://github.com/o-e-lytvynskyi/strategos/actions/runs/47396770456) stopped at ErrorProne NonApiType in MapPackageLoader before executing regressions. Changed the helper parameter from TreeSet to Set locally; not cloud-verified.
- No local Gradle/build/tests. No new task-branch commit/push, hand-in PR or main merge. All combined source changes remain uncommitted and unverified; final independent review not run.
- Stopped at 92% of the five-hour quota as required. T15 contains an unintegrated startup-performance draft only; full A–G/stress evidence, real-client checks and L7 remain pending.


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

- `verify` completed in 6m33s, above the 5-minute target; no thresholds or checks were changed. Recommendation: accept this measured duration on this machine. A full baseline control was not run, so no runtime performance regression is inferred.
- Worktree leftovers observed: `build/m7*`, `build/m8*`, `build/main-audit*`, `build/pr32-conflicts`; not created in this session and left untouched.

## Decisions taken

- 2026-12-04 · Continue M12 through completion and push to `dev/lev1pes/m12` after green checks — user-authorized for this branch; does not authorize merging into main — reversible by stopping branch work and informing the user.
- 2026-12-04 · Use the recommended design: the generator produces deterministic seeded output through the existing package importer — keeps generation reproducible and uses the established import path — reversible by changing the generator output contract and importer integration.
- 2026-12-04 · Trial the recorder role — pass: scoped record updates and both checks completed as assigned; reversible by reassigning record upkeep.
- 2026-12-04 · Recorder follow-up trial — fail: a record update replaced completed baseline evidence with inaccurate current-run status; corrected before commit. Reversible by reassigning record upkeep.
- 2026-12-04 · Trial the runner role for baseline metadata — fail: the initial run did not capture the shell exit code. Final focused, full and post-merge runs captured exact exit metadata; future runs retain both wrapper status and an exit sentinel.
- 2026-12-04 · Trial the reviewer role for independent implementation review — pass; the implementation review approved after findings were addressed. Reversible by reassigning review.
- 2026-12-04 · Trial the runner role for full verification — pass: wrapper and sentinel captured exit 0 and the Gradle success marker. Reversible by using another bounded runner workflow.

## Pitfalls

- None.

## Review

Pending.
