# M11 · Adaptive AI

Feature cards of milestone M11. [ROADMAP.md](../ROADMAP.md) holds the overview, the conventions
and the status of every card (the source of truth); the statuses below mirror it. Cards after the
MVP are coarser by design and are refined at the review that opens their milestone.

## Milestone

**Goal.** An AI that plans instead of following a script: managers that share one budget,
expansion, attack plans, defence, personalities and a five-level ladder, fair up to its labelled
top level. The structure is inspired by 0 A.D.'s Petra, as design notes only, and avoids its known
weakness of separate budgets per queue.

**The owner plays.** AI-versus-AI matches on random seeds, opened as an observer, show different
openings and expansions; an attack plan gathers, telegraphs, strikes and retreats when it is
losing; the owner plays the top level and loses.

**Done gate** (automated and consent-batch items; plus the cumulative rule):
1. Every acceptance criterion of the M11 cards passes.
2. L1, 200 fixed seeds: no AI stall and no exception; each difficulty level beats the one below in
   at least 124 of 200 (QA-16).
3. L6 (PERF-11): AI time within its share of budget A with three AIs at full population.
4. Consent batch: the setup golden.

**Acceptance** (owner): the owner plays two levels and files a playtest report.

**Retires.** F-R6 in full.

**Size and critical path.** 7 cards (1 S, 3 M, 3 L), at most 40 card-days. Critical path: AI-10 →
AI-11 → AI-14 → AI-15 (26 card-days).

---

## Cards

#### AI-10 · AI architecture: managers and one budget
- **Value:** An AI that weighs economy, army and defence against each other instead of running a
  fixed script (P5).
- **In scope:** managers (headquarters, economy and bases, military, defence) implementing
  `AiModule.think(AiView, AiBudget, CommandSink)` and sharing one central budget and priority
  queue; a blackboard for perception; offsets per player; work counted in evaluation units; heavy
  searches as pure jobs.
- **Out of scope:** the individual managers' logic (AI-11 to AI-13).
- **Acceptance:**
  1. The budget never overspends or deadlocks over seeded runs (L1).
  2. Managers talk only through the blackboard and commands (L0, ArchUnit).
  3. Seeded matches run on the new architecture within the AI's evaluation cap (L1).
  4. An L3 sample reaches the hash of its L1 run (L3).
- **Tests:** L0, L1, L3 · **Depends on:** AI-09 · **Size:** L · **Tier:** T2
- **Status:** done
- **Done:** 2026-12-04 — M11 T4–T7: 1 `TreasuryInvariantTest` (seeded matches, no overspend or deadlock) and `AiWorkCapTest` (no refused spend over 40 matches); 2 `AiBoardArchTest` (`MANAGERS_TALK_THROUGH_THE_BOARD`, `MANAGERS_ARE_NOT_CALLED_BACK`); 3 `AiWorkCapTest` (cap 16,000 units, spec §5.2); 4 the L3 `ai_sample` journal replays to its live hash (`AiSoak`, `GameTestJournalReplayTest`), `verifySoak` green at 82314de3

#### AI-11 · Expansion and multi-base economy
- **Value:** The AI grows like a player: new bases, new fields, new dropsites (P5).
- **In scope:** choosing new civic-centre sites by resources and territory; a base manager per
  civic centre; field and dropsite management.
- **Out of scope:** naval expansion.
- **Acceptance:**
  1. On a 384² map the AI decides to expand and founds a second base when its economy affords it, in seeded runs;
     the founding time is reported, not bounded, until M12's maps and economy tuning (L1). *(Changed 2026-12-06 on
     the owner's word, option (a) of M11 spec row 29; it read "by the documented time".)*
  2. No base starves of workers (L1).
- **Tests:** L0, L1 · **Depends on:** AI-10, TERR-02 · **Size:** L · **Tier:** T2
- **Status:** done
- **Done:** 2026-12-06 — M11 T8, T9, T20: 1 `ExpansionTimingTest` (the decision fires for 20 of 20 computers at
  Normal and Hard at about 12:00, no search runs out of age, a centre placed within 30 minutes; the founding time printed),
  `ExpansionJobTest`; 2 `BaseStarvationTest`; spec §1.6 rows 7, 13, 29.

#### AI-12 · Attack planning
- **Value:** Attacks that adapt to what the AI has seen of you, and that it still announces (P5).
- **In scope:** plan types (rush, raid, attack, all-in); composition against the scouted enemy; a
  staging point; telegraphing through AI-04's raid bar; retreat thresholds; fog-fair knowledge only.
- **Out of scope:** naval and amphibious attacks.
- **Acceptance:**
  1. Each plan type triggers in a seeded scenario (L1).
  2. The composition counters the enemy's scouted majority class (L1).
  3. An attack retreats when its strength ratio drops below the threshold (L1).
- **Tests:** L0, L1 · **Depends on:** AI-10, AI-07 · **Size:** L · **Tier:** T2
- **Status:** done
- **Done:** 2026-12-06 — M11 T10, T11, T13: 1 `PlanTypesTest` (rush, raid, attack, all-in each in a seeded scenario); 2 `CounterCompositionTest`; 3 `PlanRetreatTest`; `AttackPlanTest`, `CounterAttackTest`; `verify verifySlow verifySoak` green at 206f62a4, `:core:openingBalance` green at bd738f0b

#### AI-13 · Defence manager
- **Value:** An AI base that defends itself sensibly (P5).
- **In scope:** threat assessment; defenders committed by a ratio to the threat; garrisons and the
  bell; counter-attacks.
- **Out of scope:** wall and tower placement beyond the build order.
- **Acceptance:**
  1. Defenders are committed by the configured ratio (L1).
  2. Workers garrison during raids (L1).
- **Tests:** L0, L1 · **Depends on:** AI-10, BLD-10 · **Size:** M · **Tier:** T2
- **Status:** done
- **Done:** 2026-12-05 — M11 T12: `DefenceRatioTest` (ratio armies at another centre's door and in ally land), `RaidGarrisonTest` (the raid bell at non-home centres), `CounterAttackTest`, `ThreatJobTest`, `DefenceScene`; `verifySoak` green at de65c671 (3 h 15 min).

#### AI-14 · Personalities and openings
- **Value:** Every AI match feels different (P5).
- **In scope:** personalities (balanced, aggressive, defensive, economic) and openings in data; a
  choice per match seed.
- **Out of scope:** learning from past matches.
- **Acceptance:**
  1. Each personality produces measurably different timings across seeds (L1).
  2. Openings load from data, and invalid ones fail with clear errors (L2).
- **Tests:** L0, L1, L2 · **Depends on:** AI-11, AI-12 · **Size:** M · **Tier:** T2
- **Status:** done
- **Done:** 2026-12-05 — M11 T14 (`AiDataTest`, `AiDataLoadTest` with invalid fixtures) and T15 (`PersonalityTimingTest`: median first attack 12:36 / 15:08 / 18:37 / 21:16 (aggressive, balanced, defensive, economic), every pair ≥ 2:32 apart; `PersonalityTest`); `:core:openingBalance` green (opening pairings as the balanced personality, spec row 24).

#### AI-15 · Difficulty ladder
- **Value:** A level for every player, from first-timer to veteran, all honest below the top (P5).
- **In scope:** five levels by reaction time, planning depth and timings; open handicaps at every
  level; bonuses only at the labelled top level, shown in setup (D-19).
- **Out of scope:** dynamic difficulty.
- **Acceptance:**
  1. Each level beats the one below in at least 124 of 200 seeded matches (L1).
  2. Every handicap and bonus is listed in setup (L1).
  3. A setup golden shows them (L4, consent).
- **Tests:** L0, L1, L4 (consent) · **Depends on:** AI-14, QA-16 · **Size:** M · **Tier:** T2
- **Status:** done
- **Done:** 2026-12-05 — M11 T16–T19: 1 `:core:openingBalance` ladder pairings (easy–very_easy 138, normal–easy 156, hard–normal 127, very_hard–hard 158 of 200 at T17); 2 `LadderDisclosureTest`, `LevelsTest`; 3 the setup golden `m11_goldens` (five levels, each pair of takes identical; approved by the owner 2026-12-06)

#### PERF-11 · AI CPU budget gate
- **Value:** A smarter AI never costs tick rate.
- **In scope:** the M11 row of the budget matrix: three AI players at full population for 15
  minutes; percentiles of AI time per tick.
- **Out of scope:** AI quality.
- **Acceptance:**
  1. Total AI time stays ≤ 2.5 ms p95 per tick, a quarter of budget A's p99 limit (L6). *(Changed 2026-12-08 on the
     owner's word, option (b) of the M13 branch file's "For the owner" 2; it read ≤ 1 ms.)*
  2. The longest AI slice is reported and judged through budgets A p99 and C p95 of the same scene, not bounded alone
     (L6). *(Changed 2026-12-08, the same word; it read "no single AI think exceeds 5 ms".)*
- **Tests:** L6 · **Depends on:** AI-10, QA-07 · **Size:** S · **Tier:** T2
- **Status:** done
- **Done:** 2026-12-19 — M16 T23 verified the [M14 quiet Mac result](../branches/o-e-lytvynskyi-m14.md#for-the-owner)
  on main at `11376887`. The valid `m_11_ai` run had 2.1% foreign load, AI phase p95 1.94 ms
  (limit 2.5), A p99 8.97 ms (10) and C p95 9.11 ms (23). The earlier 18% preflight was invalid.
- **Note:** 2026-12-06 — the scene `m_11_ai`, `AiGate` and the report's AI block are built; the gate is red (p95 2.43 ms,
  worst slice 12.24 ms at 9841d013). The owner took the recommended option: a follow-up task cuts the reading cost
  (`AiView.units()`, `nodes()`, the walk and probe prices) and settles the 5 ms bound's treatment of single spikes; M11
  merges with this card open (spec §1.6 row 27, §10.4).
- **Note:** 2026-12-08 — M13 T1 cut the reading cost (`m_11_ai` AI p95 2.43 → 2.00 ms, longest slice 16.96 ms; A p99
  8.84, C p95 9.16 ms; M13 spec §5.1), and the owner re-based the bound (criteria above; `AiGate` at 2.5 ms, the slice
  reported only). T1's run passes the new gate; the card closes on a fresh `m_11_ai` run on the quiet Mac.
