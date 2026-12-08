# ADR-0034: Open-world areas, resident pages and abstract travel

Date: 2026-12-06

## Status

Accepted (2026-12-07, M13 T12: `OpenWorldMarchTests` and `MaterialiseOnceTests` pass at the default cap and at a
cap of 64 pages). Proposed 2026-12-06 with the M13 spec.

## Context

M13 puts matches into ordinary survival worlds
([M13 spec](../milestones/M13-open-world.md), architecture §5.7 and §18.2). Three things change compared with the
arena:
- chunks load and unload as players move;
- the area can be larger than the memory budget for navigation (G);
- the world's rules belong to its players.

Architecture §6.5 says a unit's simulation tier depends on what it does, never on who watches it. CORE-09's wording
("units outside entity-ticking chunks continue as records along coarse paths") would make the tier depend on chunk
loading, and chunk loading follows players.

## Decision

1. **The space is a `SpaceShape`.** A chunk mask inside a chunk-aligned box of at most 2,048². An arena is the
   full-mask case. One `SpacePolicy` per match holds the policy's assumptions. `ArenaPolicy` keeps today's.
   `OpenWorldPolicy` never touches gamerules, pregenerates at the claim and holds one level-alive ticket.
2. **Pages follow the terrain.** Each page has its own 128-block band from its lowest terrain − 16. Comparisons
   across pages use absolute floors.
3. **Residency is a core state, decided by memory, not by loading.** Every page in the mask is built at the claim and
   keeps a persisted `PageSummary` (portals, intra-page costs, components, hash). At most `residentPages` (4,096) pages
   are resident. Eviction is a deterministic core decision that never takes an occupied page. Chunk loads re-capture
   pages as journaled `TerrainPage` inputs.
4. **Units simulate in full wherever their page is resident,** whether or not its chunk is loaded. Bodies still exist
   only in entity-ticking chunks. A unit on a non-resident page travels abstractly along the coarse path of HPA\*'s
   summaries at its template speed, and resumes on the grid when it reaches a resident page.
5. **Follow tickets bring terrain back.** A capped number of groups (8 per match) whose path crosses non-resident
   pages get a FULL-level region ticket with a lifespan on the next such page, so it becomes resident before they
   arrive.
6. **Navigation never loads a chunk.** Captures, writes and reconciliation use `getChunkNow`. Writes to unloaded
   chunks wait in a per-chunk queue. Only pregeneration and follow tickets load chunks, each under its own ticket type.

## Consequences

- An area that fits the cap (up to about 1,024²) plays exactly as an arena does. Battles never depend on where a
  survival player stands.
- Abstract travel is the exception for large areas. It is tested against the full simulation's arrival time (within
  10 %).
- Blocks catch up with the core when their chunk loads. A player arriving at a far base can see construction appear
  over a few ticks.
- Two files are new on disk per area: the area record in `strategos_registry`, and the terrain store's region files.

## Alternatives

| Alternative | Why not |
|---|---|
| Tier by chunk loading (the card's literal wording) | Outcomes would depend on players' positions, against §6.5. It saves CPU the arena budget already covers |
| Force-load the whole area (the arena's way) | A survival server would carry every chunk of a valley at all times, and a 1,024² area holds 4,096 chunks |
| Keep every page resident at any size | Nav memory grows with the area: a 2,048² area needs about 40 MB, beyond G |
