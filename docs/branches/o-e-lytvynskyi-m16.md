# M16 on dev/o-e-lytvynskyi/m16

**Developer:** o-e-lytvynskyi · **Branch:** dev/o-e-lytvynskyi/m16 · **Work:** M16 · **Base:** main @ 6d16574c · **Claimed:** 2026-12-19 · **Status:** in progress

**Note:** On 2026-12-19 the owner assigned M16, including the spec and all 17 [Hardening cards](../roadmap/M16-hardening.md#cards), requested a claim pull request and authorized immediate work before its merge, taking the recommended decisions. [Claim #86](https://github.com/o-e-lytvynskyi/strategos/pull/86) merged on 2026-12-19 at `6f0c2a96`. The claim head is frozen at `dev/o-e-lytvynskyi/m16-claim`. Merges and final acceptance remain with the owner.

## Now

- **Milestone:** M16 Hardening, 1 of 27 tasks done, [spec](../milestones/M16-hardening.md).
- **In progress:** M16 T2–T3 (QA-20) and T23 (QA-23) since 2026-12-19.
- **Last finished task:** T1 (2026-12-19).
- **Next task:** T2 · Run slow classes in measured partitions.
- **Merged from main last:** 6f0c2a96 (2026-12-19).

## Depends on unfinished work

- None. M0–M15 have landed for the affected code. M14 Part E and M17 are independent.
  QA-21, PERF-19 and CORE-13 follow QA-20, and PERF-20 follows PERF-19 within M16.

## Log

### 2026-12-19 — M16 claim and CI checks

- No competing claim or reservation. Roadmap check passed for 278 cards.
- **T1 · QA-20** — The stale XML name, old log format and wrong single-seed difficulty now fail their regression controls. All 96 T1 Python tests pass. The integrated verifyFast passed in 88 s and verify in 102 s (4,482 core, 815 mod, 420 server and 200 soak cases including concurrent M16 checks).
- **Spec** — 17 cards, 27 tasks. Baseline verifyFast passed in 91 s. The existing slow XML has 45 classes and 96 tests in 1,041 s, with one class taking 261 s.
- **Next:** T2 and T3, alongside the ADR inventory.

## For the owner

- Final CI evidence includes three consecutive green nightly and full-ci runs on main.
  A quiet Mac run on main and decisions on merging dependency updates remain with the owner.

## Decisions taken

- 2026-12-19 · Keep the historical T7 validator, pin its 21+3 manifest in tests and run both Python test trees from verify. Removing the tool would lose the interrupted-run check. Revert this wiring only with a replacement check.
- 2026-12-19 · Compute mirror difficulty from the full seed position. Each one-seed CI job used to restart at very_easy. Preserve the unsharded order and change both producer and validator together if Levels changes.
- 2026-12-19 · Two implementation trials and one independent review (Codex GPT-6.3 Astra high) passed. The review led to rejecting mixed-format logs, checking nested tools, documenting the safe tar extraction API and checking the historical T7 scene names.

- 2026-12-19 · Apply the owner's instruction to take M16 and the recommended decisions to the complete 17-card scope (STATE item 43). Revisit individual tasks if the owner narrows that scope.
- 2026-12-19 · Trial runner and two research briefs (Codex GPT-6.3 Astra high) passed. Baseline, class costs and the hosted perf inventory supplied independent checks for T1–T3.

- 2026-12-19 · Keep the claim on a separate head so implementation pushes leave its diff unchanged.
  Retire the claim head after merge.

## Pitfalls

- [Global seed positions](../kb/minecraft-mod-gametest.md#a-sharded-gametest-keeps-its-full-run-position).
