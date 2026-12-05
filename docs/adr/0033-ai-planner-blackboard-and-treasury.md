# ADR-0033: The AI planner — a blackboard, one treasury, jobs and think slices

Date: 2026-12-04

## Status

Accepted (2026-12-04, M11 T7: `verify`, `verifySlow`, `verifySoak`, `jmhCompare` and the opening balance green). Proposed at M11 T4.

## Context

Since M3 the computer player has run nine managers in a fixed order. They share `AiMemory`'s long slots and call each
other statically (`DefenceManager.defending`, `HealerManager.resting`, `ProductionManager.spendable`,
`TechManager.savingPhase`). Several of them hold resources back in their own ways: the economy's `reserve`,
technology's `TECH_DUE` and the depth block's holds.

M10 found these local holds stalling late games: unspent stock while soldiers waited
([M10 spec §1.6 row 29](../milestones/M10-civilisations-and-depth.md)). Petra's per-queue accounts have the same
weakness, by its own authors' comments ([mechanics §2.9](../research/mechanics.md)). M11 adds bases, attack plans
and defence armies, which must outlive a think.

PERF-09's archived run already puts the AI phase above PERF-11's bound: p95 1.41 ms and max 16.2 ms with two
computers, against ≤ 1 ms p95 and ≤ 5 ms per think.

## Decision

- **A blackboard.** Each think builds a `Blackboard`:
  - a lazy `Perception` (bases, army, threats, the scouted enemy composition, stock and income);
  - the facts managers publish for one another.
  - A manager package depends only on `sim.ai`, `sim.ai.board` and the core's read-only types, never on another
    manager package. This is ArchUnit `MANAGERS_TALK_THROUGH_THE_BOARD`. `AiModule.think(AiView, AiBudget,
    CommandSink)` is unchanged; the board comes through the constructor.
- **One treasury.** Every spend asks the `Treasury` with a `Request`: requester, category, priority, item, cost and
  an optional base.
  - It reads the stock once a think and keeps a ledger of what it granted, so two managers never spend the same
    stock in one think.
  - Wants that are not granted stand in a saved queue, keyed by requester, category and item. A want not repeated
    within two thinks expires.
  - The rules on what may be spent are M10's (one reservation, the due item at its whole price, the old holds),
    gathered in one place.
  - The first build with new semantics (per-resource reservations, patience, new precedence) broke QA-12 at once
    (M11 §1.6 row 11). Any change to the rules is a separate decision, measured on the opening balance.
- **Planner state.** `AiState` holds the bounded records that outlive a think: at most 8 bases, 2 attack plans,
  4 defence armies, 32 requests and 8 job cursors (one per search caller; M11 T7).
  - It is saved beside `AiMemory` as an optional field of the AI slot, so no schema migration is needed.
  - It is hashed only when non-empty, so earlier matches keep their hashes.
- **Jobs.** Heavy searches (sites, expansion scoring, threat clustering) are `AiJob`s.
  - A job is a pure function of the view and a saved cursor.
  - It advances a bounded number of steps a think, charged in work units.
  - It delivers its result on the think it completes, so the timing is a count of thinks, never of time.
  - A search whose answer must be current every think runs whole and priced, with no cursor. Threat clustering is
    one (M11 T12, spec §1.6 row 22): a threat found over several thinks would be stale when the defence meets it.
- **The work cap is priced by measurement.** M11 T3 measured each kind of work: a list entry costs about 120 ns, and a
  placement probe about 13 µs. Each kind is charged in proportion, and the cap is derived so that a think at the cap
  costs about 2 ms. Work is still counted in units, never in time (architecture §4.6). `AiTimers` measure
  milliseconds through the `Clock` port, for reports only.
- **Slices, held in reserve.** Running one think over two to four consecutive ticks is the fallback if PERF-11's
  server scene is red. It is not built in M11 T7: it would move every AI hash for a gain the measurement does not
  need (M11 §1.6 row 12).
- **Data.** Openings and personalities are data files that the mod composes into the one self-contained script
  `SetAi` carries. Its cap grows to 12,000 characters, so a journal still replays alone.

## Consequences

- Managers can be replaced one at a time (architecture §14's planner path). A new manager is a package and a set of
  facts.
- Spending is visible in one place: tests can assert the treasury's invariants over seeded matches (AI-10.1).
- The treasury and the priced searches change when commands are sent, so the AI matches' hashes move at T6 and T7. The
  pinned AI hashes are re-pinned there, with the gates re-run. T4 and T5 change no hash.
- The snapshot grows by the bounded records. Their codec caps them, and `WireCodecSizeTest` pins the cap.

## Alternatives

- **Per-manager accounts** (Petra's queues): rejected; they overshoot and hold stock, which is the weakness above.
- **A behaviour-tree or utility-AI rewrite:** rejected for M11. It would rewrite managers that work and are tested;
  the blackboard lets planners replace them one at a time.
- **Time-boxed thinking** (stop after N ms): rejected. It is non-deterministic, and outcomes would depend on the host
  (§4.6).
