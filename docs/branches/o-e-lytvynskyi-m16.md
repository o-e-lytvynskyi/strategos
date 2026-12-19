# M16 on dev/o-e-lytvynskyi/m16

**Developer:** o-e-lytvynskyi · **Branch:** dev/o-e-lytvynskyi/m16 · **Work:** M16 · **Base:** main @ 6d16574c · **Claimed:** 2026-12-19 · **Status:** in progress

**Note:** On 2026-12-19 the owner assigned M16, including the spec and all 17 [Hardening cards](../roadmap/M16-hardening.md#cards), requested a claim pull request and authorized immediate work before its merge, taking the recommended decisions. [Claim #86](https://github.com/o-e-lytvynskyi/strategos/pull/86) is open. The claim head is frozen at `dev/o-e-lytvynskyi/m16-claim`. Merges and final acceptance remain with the owner.

## Now

- **Milestone:** M16 Hardening, 0 of 27 tasks done, [spec](../milestones/M16-hardening.md).
- **In progress:** M16 T1 (QA-20) since 2026-12-19.
- **Last finished task:** none.
- **Next task:** T1 · Repair AI soak and Python evidence.
- **Merged from main last:** 6d16574c (2026-12-19).

## Depends on unfinished work

- None. M0–M15 have landed for the affected code. M14 Part E and M17 are independent.
  QA-21, PERF-19 and CORE-13 follow QA-20, and PERF-20 follows PERF-19 within M16.

## Log

### 2026-12-19 — M16 claim

- No competing claim or reservation. Roadmap check passed for 278 cards.
- **Spec** — 17 cards, 27 tasks. Baseline verifyFast passed in 91 s. The existing slow XML has 45 classes and 96 tests in 1,041 s, with one class taking 261 s.
- **Next:** T1, then T2 and T3 in parallel.

## For the owner

- Final CI evidence includes three consecutive green nightly and full-ci runs on main.
  A quiet Mac run on main and decisions on merging dependency updates remain with the owner.

## Decisions taken

- 2026-12-19 · Apply the owner's instruction to take M16 and the recommended decisions to the complete 17-card scope (STATE item 43). Revisit individual tasks if the owner narrows that scope.
- 2026-12-19 · Trial runner and two research briefs (Codex GPT-6.3 Astra high) passed. Baseline, class costs and the hosted perf inventory supplied independent checks for T1–T3.

- 2026-12-19 · Keep the claim on a separate head so implementation pushes leave its diff unchanged.
  Retire the claim head after merge.

## Pitfalls

- None.
