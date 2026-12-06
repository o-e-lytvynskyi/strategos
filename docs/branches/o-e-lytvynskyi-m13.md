# M13 on dev/o-e-lytvynskyi/m13

**Developer:** o-e-lytvynskyi (Claude Code, Opus) · **Branch:** dev/o-e-lytvynskyi/m13 · **Work:** M13 · **Base:** main @ 171e6114 · **Claimed:** 2026-12-04 · **Status:** in progress

**Note:** the owner's word in the developer session, 2026-12-04: «м15 на того, кто делает м12, м13 на того, кто делает м11». The claim covers the M13 spec and every M13 task (MAP-06, CORE-09, PATH-13, MATCH-09, AI-16, PERF-13). The six cards are `proposed`; the spec is written first, and the cards become `specified` once the owner approves them. M11 stays this developer's first work; M13 goes on beside it where it does not wait for M11.

## Now

- **Milestone:** M13 Open world, [spec](../milestones/M13-open-world.md) written 2026-12-06; six cards `specified`.
- **In progress:** M13 T1 since 2026-12-06.
- **Last finished task:** T2 (2026-12-06).
- **Next task:** T1 (in progress: PERF-11's follow-up), then T3 (`SpacePolicy`).
- **Merged from main last:** 37d710fe (2026-12-06, M11 merged).

## Depends on unfinished work

From the assessment before the claim (procedure §2a step 0). Every other dependency of the M13 cards
(CORE-01, CORE-06, MATCH-01, MAP-07, PATH-15, PATH-08, BLD-07, decision D-08) is `done`, `accepted`
or decided on `main`.

| Milestone | What this work needs from it | Plan: independent / against a contract / after | `AFTER-M<n>` markers |
|---|---|---|---|
| M11 | AI-16 builds on AI-11 and AI-10 | Resolved: M11 merged 2026-12-06 (PR #75) | none |
| M12 (`lev1pes`, in progress) | No card dependency; MAP-06's open-world areas sit beside M12's generated arena maps and setup screen | Independent; keep the map and setup seams M12 changes untouched, merge `origin/main` when M12 lands | none |

## Log

Newest first; one entry per session in the worklog's shape.

### 2026-12-06 — M13 spec, T2

- **M13 T2 · The shape** — MAP-06 in progress. `ChunkMask` (`sim.space`) and an optional mask on `MatchBounds`:
  `contains` and `clamp` follow the mask, and the hash and codec carry it only for an area, so arena hashes and configs
  are unchanged. `ChunkMaskTest` (5), `AreaOrdersTest` (2: a target outside the mask is `OUT_OF_BOUNDS`).
  `verify` green (3,450 core tests). Spec §1.6 row 9: the shape is `MatchBounds` + mask, not a new record, and no new
  refusal.

- **M13 · spec** — `docs/milestones/M13-open-world.md`: 18 tasks, ADR-0034 Proposed. The six cards are `specified` on the
  owner's word of 2026-12-06 («Разработку автономно веди, принимай все рекомендуемые решения»). Engine names
  checked against NeoForge 21.1.264 (spec §0.4). `verifyFast` green after merging `main` at 37d710fe.
- **Next:** T1, PERF-11's follow-up (M11 §10.4), then T2.

### 2026-12-04 — M13 claim

- **M13 · claim** — the owner's word above; only AI-16 waits for unfinished work (M11's AI-11, held by this developer).
- **Next:** the M13 spec once the claim merges, after or beside the M11 tasks.

## For the owner

1. **Veto window on the M13 design** ([spec §1.6](../milestones/M13-open-world.md#16-differences-resolved),
   [ADR-0034](../adr/0034-open-world-areas-and-abstract-travel.md)). Above all:
   - row 1: units keep full simulation wherever the core holds the page, chunk loaded or not;
   - row 2: follow tickets only bring terrain back;
   - row 6: release keeps built blocks;
   - row 7: no gamemode changes, and D-08's observer rules for members.

   Work goes on as recommended. A veto there reshapes T10–T13.

## Decisions taken

- **The six M13 cards approved as specified**: the owner's word, 2026-12-06 («принимай все рекомендуемые решения»),
  covering the recommended option as in M11. Undo: cards back to `proposed`, and the spec is reworked.
- **Spec §1.6 rows 1–8** (each row gives its reason). Undo: per row, as §1.6 says; rows 1 and 2 are ADR-0034's
  decisions 3–5.
- **PERF-11's follow-up becomes M13 T1** (the procedure's §7 step 2: a milestone's follow-ups open the next spec).
  Undo: move it out to its own claim.
- **trial api-lookup: pass** — nine engine questions in one request, every answer with file:line (spec §0.4).
- **trial Explore (built-in): pass** — a code survey of eight questions for the spec; every fact used was spot-checked.

## Pitfalls

- None yet.

## Review

- Not yet.
