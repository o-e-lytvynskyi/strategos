# M13 on dev/o-e-lytvynskyi/m13

**Developer:** o-e-lytvynskyi (Claude Code, Opus) · **Branch:** dev/o-e-lytvynskyi/m13 · **Work:** M13 · **Base:** main @ 171e6114 · **Claimed:** 2026-12-04 · **Status:** in progress

**Note:** the owner's word in the developer session, 2026-12-04: «м15 на того, кто делает м12, м13 на того, кто делает м11». The claim covers the M13 spec and every M13 task (MAP-06, CORE-09, PATH-13, MATCH-09, AI-16, PERF-13). The six cards are `proposed`; the spec is written first, and the cards become `specified` once the owner approves them. M11 stays this developer's first work; M13 goes on beside it where it does not wait for M11.

## Now

- **Milestone:** M13 Open world, [spec](../milestones/M13-open-world.md) written 2026-12-06; six cards `specified`.
- **In progress:** M13 T5.1 since 2026-12-06 — slice A (the grid: `PageSummary`, `evict`, `install`) with a worker, then slice B (residency in WORLD, outputs, the blob).
- **Last finished task:** T4 (2026-12-06).
- **Next task:** T5.1 (residency and summaries, core), then T5.2, then T6. T6 needs `:core:jmh :core:jmhCompare`: stop and tell the owner first, and run them only on the owner's word that the Mac is free (the owner, 2026-12-06).
- **Merged from main last:** 6327a3e1 (2026-12-06, the T3 Code orchestration, PR #76; docs and tools only).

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

### 2026-12-06 — M13 spec, T1–T4

- **M13 T4 · PATH-13 · A band per page** — slices and pages carry a base, and every floor compared or carried across
  columns is absolute: links, A*, string pulling, line of walk, group paths, portals, large navigation, movement,
  gathering, placing and resource discovery. `PageBandTest` (7 tests) covers a page edge 50 blocks up a ridge. Arena
  pins are unchanged, and `verify verifySlow verifySoak` is green.

- **M13 T3 · MAP-06 · `SpacePolicy`** — `ArenaPolicy` and `RegionPolicy` (M0's development match) behind one
  interface; `MatchRegistry` asks the match's policy for its tickets. The arena's slot creators moved to
  `ArenaMatches`, and map loading to `MatchMaps`: `MatchRegistry` 816 → 798 lines. No behaviour change; `verify
  verifySlow` green.

- **M13 T1 · PERF-11's follow-up** — the AI's reading cost cut with no change of decision. Headless AI phase p95
  358 → 245 µs and `BaseManager` 307 → 180 ms (`:core:aiLoadProfile`, new). Server `m_11_ai`: AI phase p95 2.43 →
  2.00 ms, longest slice 17 ms, so both bounds are still red ("For the owner" item 2). A p50 1.70 ms, C p95 9.16.
  `:core:openingBalance` is identical to M11's (62, 69, 63; 138, 155, 126, 158), and `verify` is green. `BaseManager`
  is back below 800 lines (799), and so is `QueriesImpl` (744).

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

2. **PERF-11's bound, after its follow-up (M13 T1)** ([spec §5.1](../milestones/M13-open-world.md#51-measured-t1-2026-12-06-the-ais-reading-cost)).
   The AI's reading cost is cut with no change of decision: headless −31 % at the AI phase's p95. On the server,
   `m_11_ai` reads p95 2.00 ms (from 2.43) and a 17 ms longest slice, so both bounds stay red. Budgets A–C pass with
   wide margins (A p50 1.70 of 5 ms, C p95 9.16 of 23). The server runs every phase 4–15 times slower than a hot
   headless loop, so the 1 ms bound measures the paced server's environment as much as the AI's work. Options:
   - (a) keep 1 ms and 5 ms, and fund a further task: spread a think over ticks as resumable jobs (M11 §2.4's slicing,
     redone so the board's hand-offs survive), estimated L;
   - (b) re-base the bound on the tick budget: AI phase p95 ≤ 2.5 ms (a quarter of A's p99 limit), and the longest
     slice judged by A p99 and C p95 rather than alone;
   - (c) close PERF-11 as reported, not bounded, as AI-11.1 was in M11.

   **Recommended: (b)**, because the AI's cost is what the player feels through budgets A–C, and those hold with three
   `very_hard` computers at full population. Raising a bound is the owner's decision, so nothing is changed until then.
   PERF-11 stays `in_progress`, and M13 does not wait for the answer.

## Decisions taken

- **T5.1 slice A committed on `verify verifySlow` without `verifySoak`.** The soak (20 AI seeds, about 3 h) passed
  10 of 20 seeds on slice A before the run hit the session's 2-hour background limit and was stopped; slice A changes
  no arena (an arena never evicts; every pin unchanged). The full `verify verifySlow verifySoak` runs once on T5.1's
  last commit (A and B), detached so no limit cuts it. Undo: run the soak on the slice-A commit.
- **trial implementer (antigravity gemini-4-hydrogen high): pass** — T5.1 slice A (grid eviction, `PageSummary`,
  360 lines of production code, 2 test classes): followed the design, no git writes, no files outside the brief;
  summary 557 B (flat) to 1,997 B (busy) in memory.
- **T1: the AI's reading cuts are behaviour-neutral by construction**, each kept to the same answers (ordered
  collections, rule B4). The proof is unchanged hashes and opening balance. Undo: revert the T1 commit.
- **T1: `:core:aiLoadProfile`**, a headless profile of `m_11_ai`, in the core's tests (not a gate). Undo: delete the
  task and the class.
- **T5: split into T5.1 (core) and T5.2 (the store).** An evicted page keeps its edges, and `Portals` and
  `Components` are left frozen (spec §1.6 row 10, option A of the design study). The rejected options were a frozen
  copy without edges (unsound), an empty `SurfacePage` stand-in (larger, and it fails silently), and keeping whole
  pages (3–4 KB each, which defeats eviction). Undo: rewrite §1.6 row 10 and T5.1 before any code lands.
- **trial Plan: pass** — the eviction study read `Portals` and `Components` with exact line references, and it
  found the one interior read (Dijkstra in `Portals.node`).
- **T4: carried floors are absolute** (`base × 16 + floor`): a unit's floor and its waypoints compare across pages
  with no lookup. For an arena they equal today's. Undo: revert T4.
- **T4: one canonical encoding per slice** — a based header with base 0 is refused on decode.
- **trial implementer: pass** — T4 (27 files): followed the design, kept every pin, and flagged the two T9
  leftovers itself.
- **trial implementer: pass** — the headless profiler: moved `M11Scene` to the core testkit and wrote the task; it
  flagged my own uncommitted T2 files instead of touching them.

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
