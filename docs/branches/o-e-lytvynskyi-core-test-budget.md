# core-test-budget on dev/o-e-lytvynskyi/core-test-budget

**Developer:** o-e-lytvynskyi (Claude Code, Opus) · **Branch:** dev/o-e-lytvynskyi/core-test-budget · **Work:** core-test-budget (a fix of main): `:core:test` within its 5-minute budget on CI · **Base:** main @ e1f09574 · **Claimed:** 2026-12-02 · **Status:** merged 2026-12-02

**Note:** delivered by [PR #64](https://github.com/o-e-lytvynskyi/strategos/pull/64), merged by the owner 2026-12-02. the owner's word in the developer session, 2026-12-02: «давай тяжелые тесты вынесем с verify». Since M10, `:core:test` exceeds its 5-minute task timeout on CI's two cores (the verify run of PR #60 at f66de365 and at a47d2e7a), so `verify` is red on `main`. The work moves the heaviest core tests (whole headless matches and the like) from `:core:test` to `slowTest` (`verifySlow`), records the Done-gate change, and checks `verify` on CI.

## Now

- **Milestone:** core-test-budget, 1 of 1 tasks done.
- **In progress:** none.
- **Last finished task:** T1 (2026-12-02).
- **Next task:** none: the hand-in; CI's `verify` on the pull request is the check.
- **Merged from main last:** e1f09574 (2026-12-02).

## Depends on unfinished work

- None.

## Log

Newest first; one entry per session in the worklog's shape.

### 2026-12-02 — core-test-budget T1

- **T1 · the heavy core tests to `slowTest`** — `:core:test` took 162 s locally (456 classes, one fork) and passed its 5-minute timeout on CI's two cores since M10 (PR #60's `verify`). Thirteen classes playing whole headless matches or perf scenes (AI-04, AI-08, AI-09, AI-18, CIV-05, MATCH-04, QA-11, QA-12, PERF-06, -09, -16, -17), 107 s of the 160, are tagged `slow` at class level: `:core:test` 61 s, `:core:slowTest` 402 s (20-minute timeout); `slowTest` now gets `strategos.repoRoot`, which three of the scenes read. Gates: `verify` green but for the moved scenes' missing property, fixed and `slowTest` rerun green; 348 + 1 GameTests. The Done gate changes: those tests run in `verifySlow`, not `verify` (docs/05-testing.md).
- **Next:** hand in; CI's `verify` on the pull request.

## For the owner

- None.

## Decisions taken

- 2026-12-02 · The thirteen whole-match and scene classes run in `verifySlow` (the owner's word: «давай тяжелые тесты вынесем с verify»), `OpeningBalanceTest` stays (synthetic rows) — keeps `verify` within its budget on CI. Undo: remove their class-level `@Tag("slow")`.

## Pitfalls

## Review
