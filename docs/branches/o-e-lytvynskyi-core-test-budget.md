# fix-main on dev/o-e-lytvynskyi/fix-main

**Developer:** o-e-lytvynskyi (Claude Code, Opus) · **Branch:** dev/o-e-lytvynskyi/fix-main · **Work:** fix-main: `:core:test` within its 5-minute budget on CI · **Base:** main @ e1f09574 · **Claimed:** 2026-12-02 · **Status:** claimed

**Note:** the owner's word in the developer session, 2026-12-02: «давай тяжелые тесты вынесем с verify». Since M10, `:core:test` exceeds its 5-minute task timeout on CI's two cores (the verify run of PR #60 at f66de365 and at a47d2e7a), so `verify` is red on `main`. The work moves the heaviest core tests (whole headless matches and the like) from `:core:test` to `slowTest` (`verifySlow`), records the Done-gate change, and checks `verify` on CI.

## Now

- **Milestone:** fix-main, 0 of 1 tasks done.
- **In progress:** none.
- **Last finished task:** none.
- **Next task:** move the heaviest core tests to `slowTest`.
- **Merged from main last:** e1f09574 (2026-12-02).

## Depends on unfinished work

- None.

## Log

Newest first; one entry per session in the worklog's shape.

## For the owner

- None.

## Decisions taken

## Pitfalls

## Review
