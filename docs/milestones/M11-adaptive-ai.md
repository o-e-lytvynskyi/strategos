# M11 — Adaptive AI: implementation spec

Cards: [roadmap/M11-adaptive-ai.md](../roadmap/M11-adaptive-ai.md#cards) (AI-10 to AI-15, PERF-11), claimed on the
owner's word in the developer session, 2026-12-04 («берем в работу м11, сделай мр»). Developer: `o-e-lytvynskyi`
([branch file](../branches/o-e-lytvynskyi-m11.md)). Base: `main` at 171e6114 (M7–M10 merged; M12 claimed by `lev1pes`).

**The cards are approved.** The owner approved the seven cards as specified here, in the developer session on
2026-12-04 (the recommended option), and they are `specified`.

## 0. Read this first

### 0.1 Authority

As M10 §0.1: the architecture and the ADRs decide *what*, this spec decides *how M11 builds it*. The cards define the
scope and the acceptance, ROADMAP.md holds the statuses, and a disagreement is a §1.6 row. The planner's structure is
[ADR-0033](../adr/0033-ai-planner-blackboard-and-treasury.md) (Proposed at T4, Accepted at T7). It amends architecture
§14 "Growing into a planner". Petra is a reference for design notes only
([mechanics §1.24, §2.9](../research/mechanics.md)). Its code is never opened (clean-room, ADR-0005).

**Nothing waits for an unfinished milestone.** Every dependency of the cards is on `main`: AI-07, AI-09, BLD-10, QA-07,
QA-16 and TERR-02. **M12** (`lev1pes`, in progress) meets M11 at one point: MATCH-08's full setup screen shows AI
levels and personalities. M11 delivers both on today's setup screen. They go through one core description,
`AiDisclosure` (§2.8), which M12's screen reads. M12's branch file already plans an `AFTER-M11` marker for it. M11
leaves `MatchRegistry` and `NetGateway` unsplit (§7.2 T1) so it does not collide with M12's lobby and setup work.

### 0.2 Working rules for every task

M10 §0.2 holds, with these changes:
- **The refactor is invisible.** T4 and T5 move code behind the blackboard and the new state without changing a
  single decision. Every pinned state hash, `:core:openingBalance`'s results and the AI soak's journals stay as they
  are. A changed hash in T4–T5 is a bug, never a re-pin. Behaviour changes from T6 on, and each change re-runs the
  gates of §4.
- **The match gates.** Every task from T6 on that can move a match's outcome runs `:core:openingBalance` (about 10
  minutes, alone). This is the procedure's §3.5 rule, made strict by M10's experience. The task's results line
  records the numbers.
- **Windows.** Every L4 check of M11 runs in the consent batch (T19). No restriction stands today. The batch is
  still kept to one sitting.
- **Long runs** go off the working copy, in a worktree `../strategos-wt/soak-<name>` at the commit they judge.

### 0.3 Code conventions

M10 §0.3 holds. Additions:

| Topic | Rule |
|---|---|
| Packages | `sim.ai` keeps the ports (`AiModule`, `AiView`, `AiBudget`, `CommandSink`, `ComputerPlayer`) and the shared helpers. New packages: `sim.ai.board` (`Blackboard`, `Perception`, `Treasury`, `Request`, `AiState` and its records); `sim.ai.hq` (`Headquarters`, `ExpansionJob`); `sim.ai.base` (`BaseManager`, `BaseRoster`); `sim.ai.attack` (`AttackManager`, `AttackPlan`, `PlanType`); `sim.ai.defence` (`DefenceManager`, `ThreatMap`, `DefenceArmy`). The other managers move to `sim.ai.manager`. |
| Boundaries | A manager (a class implementing `AiModule`) never depends on another manager class: ArchUnit `MANAGERS_TALK_THROUGH_THE_BOARD` (AI-10.2), checked per class so it holds whatever package a manager sits in. Shared pure computations live in `sim.ai.board`; shared helpers that send commands stay in `sim.ai`. `AI_NEVER_WRITES_STATE` and `CivBoundaryArchTest` hold unchanged. |
| Persistence | `AiState` holds the records the planner keeps between thinks: bases, plans, armies, the request queue and job cursors. It is saved beside `AiMemory` in `AiSlots.Saved` as an optional `plans` field, written only when non-empty. `SchemaVersion` stays 9 (optional fields need no migration). `AiMemory` keeps its 39 slots; new scalar facts take slots from 39 on (`SIZE` grows, and `restore` already tolerates shorter lists). |
| Hash | `AiSlots.mix` mixes `AiState` only when it is non-empty (the `PlayRules` pattern), so T4–T5 keep every hash. |
| Work units | Every `AiView` list, placement probe and job step is charged as today (§2.1). A job is charged per step it takes, and its cursor survives the think. The cap per think (`AiBudget.CAP`, 5,000) is re-derived from T3's measurement (§5). |
| Commands | One think emits at most 127 commands (`ComputerPlayer`'s sink stops there; the envelope id is `(tick << 7) \| k`). This fixes today's possible collision above 128 at `Level.NONE` (§1.6 row 1). |
| Data | Openings: `data/<ns>/strategos/ai/openings/<id>.json`. Personalities: `data/<ns>/strategos/ai/personalities/<id>.json`. A profile (`ai/<profile>.json`) names them by id. The mod's `AiProfiles` composes one self-contained script, so a journal still carries everything it replays. `SetAi.SCRIPT_BYTES` grows from 3,000 to 12,000, pinned in `WireCodecSizeTest` (§2.7). |
| Levels | `SkirmishSetup.Level` gains `VERY_EASY` and `VERY_HARD` with new wire codes. Today's codes keep their names. `Levels.TOP` becomes `very_hard` (§2.8). |
| Random | New `Streams` ids: `PERSONALITY`, `PLAN`, `SITE` (a tie-break between equal sites). Every draw is `Rng.below(seed, stream, tick, faction, salt, n)`. |
| Relations | As M9: every friend-or-foe question goes through `Allies` (through `AiView`'s team mask). |

### 0.4 Engine names to check (`api-lookup`)

M11 is core work. The only Minecraft-facing parts are the setup screen's list (T16) and the perf scene (T18). Both use
classes already verified and in use (`SkirmishSetupScreen`'s widgets, the perf harness), so there is nothing new to
look up. If T16 adds a widget class, its constructor is checked first.

## 1. Goal, demo and scope

### 1.1 Goal

An AI that plans instead of following one script, without losing what M3–M10 built.
- **Architecture.** Managers share one blackboard and one central treasury with a priority queue, which avoids
  Petra's per-queue accounts.
- **Expansion.** A base manager runs each civic centre.
- **Attack plans.** Rush, raid, attack and all-in plans are staged, telegraphed and retreated by plan.
- **Defence.** Defence armies are sized by a ratio to the threat.
- **Variety.** Personalities and openings come from data.
- **Difficulty.** A five-level ladder is honest below its labelled top.
- **Performance.** The AI's cost per tick is measured and held under PERF-11's bound.

M10's `depth` block goes on in the shipped skirmish script, with QA-12.1 as its gate. Easy learns to finish a won
match, so QA-16's matrix takes the easy mirror back.

### 1.2 Slices

1. **Health** (T1–T2): M10's follow-ups 1 and 4.
2. **Measure** (T3): where the AI's time goes, per module, before anything is built on it.
3. **Architecture** (T4–T7, AI-10): the board, the state, the treasury, then slices and jobs.
4. **Growth** (T8–T9, AI-11): expansion and the base managers.
5. **War** (T10–T13, AI-12, AI-13): attack plans and their types, defence armies, and the depth block shipped.
6. **Character** (T14–T17, AI-14, AI-15): data, personalities, the ladder, the tuning.
7. **Gates** (T18–T20): PERF-11, the consent batch, the close.

### 1.3 Demo script (L7, the owner)

1. `scripts/playtest.sh`, then `/strategos skirmish strategos:first_skirmish ai=skirmish` with two computers at Normal
   and the owner as an observer. Two seeds show different personalities and openings. The personality and opening
   are named in the server log's line for each computer's seat (T15).
2. Around minute 15–20 a computer founds a second civic centre. Its base manager sends workers and builds a dropsite
   there.
3. An attack plan gathers at its staging point, the raid bar telegraphs it, the plan strikes, and it retreats when its
   strength ratio drops.
4. A raid reaches a base: workers garrison, the bell rings, and defenders twice the raid's strength meet it.
5. The owner plays `very_hard` (the labelled top level, its bonus listed in setup) and loses. The owner then plays a
   second level and files a playtest report (Acceptance).
6. The demo chapters: `-Pdemo=m11` (§7.2 T19).

### 1.4 Cards, tasks and checks (traceability)

| Card | Tasks | Acceptance → check |
|---|---|---|
| AI-10 | T4–T7 | 1 `TreasuryTest` (synthetic queues), `TreasuryInvariantTest` (200 seeded matches: grants never exceed stock, no deadlock); 2 `AiBoardArchTest` (`MANAGERS_TALK_THROUGH_THE_BOARD`); 3 `AiWorkCapTest` (seeded matches: no think above the cap, every slice under its share); 4 `aisoak` sample hash (`ai_sample`, L3) |
| AI-11 | T8, T9 | 1 `ExpansionTimingTest` (first skirmish 384², 10 seeds a level from Normal up: a second centre founded by 20:00 in at least 9); 2 `BaseStarvationTest` (no finished base with nodes in reach stays below its worker floor for more than 60 s) |
| AI-12 | T10, T11, T13 | 1 `PlanTypesTest` (one seeded scenario per type: rush, raid, attack, all-in); 2 `CounterCompositionTest` (a scouted majority class gets its counter's share); 3 `PlanRetreatTest` (the ratio below the plan's threshold → the plan retreats within one think) |
| AI-13 | T12 | 1 `DefenceRatioTest` (defenders committed at the configured ratio to the threat's strength, ±1 unit); 2 `RaidGarrisonTest` (workers in a raided base garrison) |
| AI-14 | T14, T15 | 1 `PersonalityTimingTest` (40 seeds per personality: the first attack's or the second centre's median differs by at least 2 minutes between every pair); 2 `AiDataLoadTest` (L2: shipped openings and personalities through the real loader; each invalid fixture fails with its file and field) |
| AI-15 | T16, T17, T19 | 1 `:core:openingBalance` ladder pairings (each level beats the one below in at least 124 of 200); 2 `LadderDisclosureTest` (every handicap and bonus of every level appears in `AiDisclosure` and in the setup payload); 3 the setup golden (L4, consent) |
| PERF-11 | T18 | 1 `perftests.m_11_ai` (three AIs at full population, 15 minutes): AI phase p95 ≤ 1 ms a tick; 2 the same scene's max AI slice ≤ 5 ms |

M11's Done-gate item 2 (QA-16, 200 seeds, no stall and no exception) is `:core:balanceMatrix` with the easy mirror
back and the five levels (T13, T17).

### 1.5 Moved out of M11, with the reason

- **Splitting `MatchRegistry` (829 lines) and `NetGateway` (885).** M12 (`lev1pes`) works in the lobby and setup
  paths beside them now, and a move-only split would cost both branches a merge conflict. They go to the first
  milestone after M12 merges, as a Known follow-up.
- **Learning between matches, dynamic difficulty, naval plans.** Out of scope by the cards.

### 1.6 Differences resolved

| # | Topic | Resolution |
|---|---|---|
| 1 | Command ids in one think | `ComputerPlayer` numbers its commands `(tick << 7) \| k` with `k` unbounded. `Level.NONE` sets no command limit, so a think above 128 commands would reuse an id. The sink stops at 127 (T7). A test fills one think. |
| 2 | "One central budget" | AI-10 means one *resource* budget for all managers (Petra's accounts are the cautionary example). The *work* budget (`AiBudget`, evaluation units) is already one per think. M11 keeps both: `Treasury` for resources (§2.3), `AiBudget` for work (§2.4). |
| 3 | "Managers talk only through the blackboard" | Today they share `AiMemory` slots and call each other statically (`DefenceManager.defending`, `HealerManager.resting`, `ProductionManager.spendable`, `TechManager.savingPhase`, `ScoutManager.scoutHandle`, `BuildManager.due`). T4 turns each such call into a board function evaluated when read, so every value stays the same (§2.2). |
| 4 | "Heavy searches as pure jobs" | Site searches (`SiteFinder`, up to 400 looks for a second centre) and threat clustering run as `AiJob`s. A job is a pure function of the view plus a saved cursor, advanced a bounded number of steps a think, with its result delivered on the think it completes (§2.4). |
| 5 | PERF-11 and today's cost | PERF-09's archived run (`perf/mvp-m4pro.json`, two AIs) has the AI phase at p95 1.41 ms, p99 2.15 ms and max 16.2 ms. That is already above PERF-11's 1 ms p95 and 5 ms per think, before M11 adds anything. T3 measures per module, and T7 slices the think (§2.4). If slicing cannot meet the bound, the fallback is §6 R1. |
| 6 | "Telegraphing through AI-04's raid bar" for every plan type | Every plan announces (`AnnounceWave`). The lead time is per type in data: a raid's is short (the default is 15 s), an attack's is today's `announce`. The raid bar's audience rules (AI-04) are unchanged. |
| 7 | AI-11 "by the documented time" | Documented here as 20:00 on `first_skirmish` from Normal up, in at least 9 of 10 seeds. Very Easy never expands (as Petra's Sandbox, a design note) and Easy may. T9 checks the bound against the first measurement. Moving it is a refinement recorded in roadmap-changes §8. |
| 8 | Easy finishing a won match | Today `Levels.resolve` strips `battle` and `depth` when `tactics` is off, and with them the finish (`battle.finish`, the mop-up). M11 separates finishing from tactics: every level mops up, and `tactics` only toggles focus, `behind` and retreat (T11). The easy mirror rejoins `:core:balanceMatrix` at T17, not T13 (row 23). |
| 9 | Hard's bonus | Today `hard` is the labelled top, with gather ×3.0 and train ×0.35. On the ladder, `very_hard` becomes the labelled top and keeps the bonus, and `hard` becomes honest with no bonus. Saved setups that chose `hard` get the honest level. A journal replays the script it carries, so its play is unchanged. This is a "Decisions taken" line, undone by mapping `HARD` back to the top knobs. |
| 10 | Script size | The shipped `skirmish.json` is 3,230 bytes on disk and travels compact, under `SetAi.SCRIPT_BYTES` = 3,000 characters. Openings and personalities do not fit. The cap goes to 12,000 for an admin-only, once-a-match command (§2.7). |
| 11 | The treasury's first form (T6) | The first build of §2.3 had new semantics: per-resource reservations, a patience model, workers and houses above the build step, a bounded ram hold. It broke QA-12 at once: Normal beat Easy 83 of 200 (was 176), Hard beat Normal 90 (was 129), 561 of 1,000 matches ended by conquest, median 41:51. Town came at the same time, so the opening was intact and the late game stalled. T6 is split. T6a makes the treasury the single money gate with M10's rules exactly: one reservation (the old due item) at its whole price, the same per-site checks, holds and scopes, plus only the in-think ledger and the persisted queue. Any further change to the semantics (per-resource reservations, patience, data priorities) is a separate step, measured on `:core:openingBalance` alone. |
| 12 | Slices (T7) | T3 measured a think at p50 88 µs and p95 600 µs headless. The tail is `BuildManager`'s placement searches, priced at one unit a probe but costing about 13 µs each. Pricing probes at their measured ratio, deriving the cap from it, and running site searches as jobs bounds a think at about 2 ms of work. Slicing a think over ticks would move every AI hash and change command timing for a gain the measurement does not need. T7 therefore builds jobs and the calibrated cap and leaves slices out. They are R1's first fallback, if PERF-11's server scene (T18) is red. |
| 13 | The centre's funding (T8) | The second centre is a treasury request at priority 850. It is not a due category, so soldiers keep M10's rules. Build-order steps and dropsites are paid only from what the centre leaves. Its patience is 3 minutes, then a 2-minute cooldown, after which strain is checked again. Two other forms were measured on 40 seeds and rejected. A due centre with unbounded patience founded on time (20 of 20 Normal computers by 20:00), but it starved the armies: QA-12 failed, with 556 of 1,000 matches won by conquest. A due centre below the steps left 16 of 40 matches unfinished. |
| 14 | The auto-reseed race (T8) | The sim's automatic reseed pays 40 wood in the think's tick, after the think. The ledger had granted that wood to trains, so a granted command could be refused (`TreasuryInvariantTest`, seed 19). `TreasuryMarket` now reserves `RESEED_WOOD` for each own field that may reseed before the commands apply (`ReseedReserveTest`). The race predates M11. |
| 15 | The documented expansion time after T8 | With row 13's form, a second centre stands by 20:00 for 0 of 20 Normal computers and 1 of 20 Hard. The decision stands from 12:00 for all 40, but wood rarely covers the centre: the build order's step 11, the second barracks, already stalls on wood, and that stall predates M11. T9 owns row 7's bound: per-base economy and worker transfer are its levers. If T9 cannot reach it without breaking QA-12, the bound is refined in roadmap-changes §8. |
| 16 | Finishing a faction (T8) | `MopUp` also sweeps unexplored 32-block cells when no enemy building or unit is known. The cells come nearest the enemy start first, ties by (x, z), at most 40, read through the view's own exploration only. The measured cause of longer matches was the centre's cost to the armies (row 13), not finding the last buildings. |
| 17 | Expansion as built (T8) | Five deviations from §2.5:<br>1. The threat is the enemy units visible now plus the known enemy buildings, not "recent fights".<br>2. Ties go to the lower corner, x then z: no `SITE` stream exists.<br>3. A place's worth is summed over 16-block cells, so a search costs the same at any node density (at most 15 thinks).<br>4. Once asked, the request stands until placed or lapsed, with no re-check of strain each think.<br>5. Only nodes the AI has explored count (AI-18).<br>`EconomyManager` has no faction-wide part to move: it is all per base, so it waits for T9. |
| 18 | Base managers as built (T9, first part) | `BaseManager` (`sim.ai.base`) replaces `EconomyManager` in the same place in the order. With one finished base it runs the old path unchanged: the opening balance was identical. Worker ownership (`WorkerRecord`, at most 256) is saved only with two or more finished bases. The floor is min(free slots in reach, `SHARE` × workers / bases), with `SHARE` 1.0 until T15. Headquarters derives starvation from the shared roster, so no fact is stored. It moves at most 4 workers a think, idle ones first, then those nearest the receiving centre. A base's own dropsite and fields come in T9's second part. |
| 19 | Base managers as built (T9, second part) | A finished non-home base builds its own dropsite. The site is the heaviest 16-block cell of explored ratio nodes within 120 blocks that no own dropsite covers within 24 (`SiteJob` kind 7). Where food is in the ratio, it also builds a farmstead and two fields (kind 8), all through the treasury.<br>An idle worker with nothing workable in its own base's reach is adopted by the nearest base with a free node, so no worker is stranded.<br>`BaseRoster.workable` is the one test of a slot. Units commanded this think are marked on the board, and the transfer never takes them. The per-base loop starts at a base that rotates with the think.<br>A third funding form for the centre (V3: ahead of houses and workers, not soldiers) founded no earlier than row 13's and was dropped.<br>Row 7's time is refined: roadmap-changes §8, 2026-12-04. |
| 20 | Attack plans as built (T10) | `MilitaryManager` was the wave throughout, so it moved whole into `sim.ai.attack.AttackManager`, keeping its place in the order (the treasury ids are unchanged).<br>The wave's working state stays in `AiMemory`'s slots, because `Tactics`, `ScoutManager` and about ten tests read them. The saved `AttackPlan` (`PlanRecord`) is a view published each think: type, state, since, staging, target, launch strength and members. Between waves it is absent.<br>The `attack` type passes through announced, marching, retreating and done (`AttackManager.stateOf`). Forming, staging and engaged are T11's.<br>The per-type thresholds go into the record in T11.<br>`AttackJournalDiffTest` pins every AI command and its tick in five seeded matches against the parent commit's run, and reproduced it exactly. T11 re-records the golden on purpose. |
| 21 | Plan types as built (T11) | `Sorties` runs rush and raid from the saved record, at most one sortie at a time. Rush, attack and all-in share the wave's machinery, one after another.<br>**Raid:** 4–8 idle home soldiers, horsemen first, at the nearest scouted dropsite or field more than 40 blocks from the enemy centre, at most one every 150 s, retreating at 0.8.<br>**All-in:** at least 16 soldiers beyond a home guard of 4, launched when "ahead" (2.5 times the most enemy soldiers seen, and own worth × health 2.5 times what is in sight plus the centre's defence) or "stalled" (at the population cap with no wave for 600 s). It retreats at 0.3 and finishes with `MopUp`.<br>**Composition:** want = (1 − c)·proportional + c·majority counter, from the last sighting (`SEEN_MIX`); `counter` is 1.0 at Normal and Hard and 0 below.<br>**Telegraph:** a sortie's telegraph is max(its type's, the level's `warn`), with `warn` 30 s on Easy and Normal (AI-04) and the raid's 15 s from Hard up. `AnnounceWave.LEAST` is 15 s.<br>**Row 8 done:** without tactics a level keeps `battle.finish`.<br>**The shipped rush is off.** A rush formed from the opening's early soldiers fired in 57 of 80 sides, but rush beat boom only 55 of 200. The opening's first wave sent as a rush gave 31 of 200 and 619 of 1,000 by conquest. The type stays in code; the shipped `skirmish.json` has no `rush` block, which turns it off, and T15's personalities bring it back.<br>`AiMemory` grows to 41 slots, so every AI hash moves. |
| 22 | Defence as built (T12) | The defence is its own package, `sim.ai.defence` (`manager` keeps six modules).<br>**The home base's defence is unchanged.** In a home fight (a blow, or an enemy soldier within 32 blocks of the home centre) every soldier within 64 blocks of the home centre is committed, as since M3, and the bell rings when two workers are hit. Two ratio-first versions were measured and rejected. The first committed by ratio at home and met every threat in its own land: two first-loop bots stalled (`HeadlessMatchesTest`, seeds 3 and 7). The second left fighting soldiers alone: five slow tests went red, and QA-12 rush-boom fell to 59 of 200.<br>**Threats:** `ThreatJob` clusters the seen enemy units (16-block single linkage on a grid) every think, priced per unit and with no saved cursor, because a threat must be current. A cluster in own land or within 32 blocks of an own building is a threat; one in an ally's land is an ally threat.<br>**Armies** (§2.6's ratio commit) answer only what the home defence never did: a threat more than 64 blocks from the home centre that is in an ally's land (1.4) or whose soldiers stand within 32 blocks of another own centre (2.0). Each is one `ArmyRecord`, at most 4, matched within 48 blocks and disbanded 100 ticks after the threat is gone. The record also keeps `since`, `seen` and `foes`, the threat's members, for the counter-attack. The nearest free soldiers are committed; one already fighting is left to its fight, and only those newly committed are ordered. Plans not yet out give units only when the centre is at stake.<br>**Raid bell (AI-13.2):** a threat of at least 4 soldiers (`raidSoldiers`) at a centre other than the home one rings the bell there, one bell at a time (`Slots.BELL_CENTRE`). At home the two-hit-workers bell answers a raid. `AiMemory` grows to 42 slots.<br>**Counter-attack:** the defence offers one when an army disbands with 1.5 times the strength of what it still sees of its threat. `AttackManager` takes it, because it owns the plans (§2.6 says Headquarters), as a raid of raid size, telegraphed with the level's warning.<br>No hash pin moved and the attack journal golden is unchanged. QA-12 at T12: conquest 77.3 %, median 35:54; pairings 65, 77, 72; hard-normal 145; normal-easy 152 (T11: 77.9 %, 35:57; 66, 77, 72; 146; 155). |
| 23 | The depth block stays off (T13) | QA-12.1 stayed red after three attempts, so §2.9's stop rule holds: the shipped `skirmish.json` keeps `depth` off, and `AiCityTest` keeps the block in its test resource.<br>**The easy mirror stays out of `:core:balanceMatrix`, moved to T17.** Brought back, it left 183 of 200 matches unfinished at 90:00. Easy's waves are 0.6 of the size and it has no sorties, so no all-in breaks a stall; finishing a won match (T11) does not help when neither side wins. That is the ladder's tuning.<br>**Attempt 1, the whole block:** 788 of 1,000 matches unfinished at 45:00.<br>**Diagnosis** (40 seeds of rush-boom and boom-balanced, one part of the block at a time; 20 of 80 unfinished without the block): the technology tree alone leaves 79 of 80 unfinished. The holds are not the cause (with `phaseHold` and `hold` at 0 about half still stall). City research is: the economy techs alone leave 30, City with the military techs 79. The tree's head holds the stock, M10's due rule, so the soldiers wait for City's price. The formation march with the charge adds about 9 unfinished matches, and the extra workers and the veterans 3 to 4 each.<br>**Attempt 2,** the whole tree with the tree not due for soldiers, no holds, fewer workers, no veterans, march or charge: conquest 68.4 %, median 38:27, normal-easy 120.<br>**Attempt 3,** economy techs, healers and the extra workers: with the tree not due it passed QA-12 (81 %, 36:23), but `AiCityTest` reached City in no seed and `TreasuryInvariantTest` failed. On M10's rule it gave conquest 79.3 % and median 36:28, but the rush opening fell to 58 and 57 of 200 (QA-12.2: 60): a longer economy favours boom.<br>For the owner, item 7. |
| 24 | Personalities as built (T15) | The personality is drawn once a match from `Streams.PERSONALITY` (uniformly, or pinned), then the opening by its weights; both are kept in `AiMemory` (slot 42, `SIZE` 43). A pinned opening draws its personality by how likely each is to draw that opening itself (a pinned rush is played by those that rush). **QA-12's opening pairings play the balanced personality** (`OpeningBalance.personality`): they measure the openings, as before AI-14, and the level pairings draw as the game does. Four attempts to keep the opening pairings green with drawn personalities failed on rush–boom (51, 46, 44 of 200 once two personality bugs were fixed; 71 only while economic's bases starved): a boom played by economic beats any rush. The personalities' balance against each other is T17's. Each number of the personality file is a scale on today's (1.0 neutral): attack, raid, all-in and rush timings and sizes, `expandFrom` and the new base's workers, the defence ratios and the counter margin, the treasury priorities (clamped, the due categories keeping M10's order) and `Composition`'s counter weight. Two rules beyond the scales were needed for the timings to differ at all: an attack time above 1 stops the early "outnumbers" launch before the wave's hour, and a soldier priority above the due item's trains past the reserve (only aggressive reaches it), but only below its first wave's size and never while a phase is due: unbounded, aggressive seats never saved for Town (`verifySlow`). `expand.share` is at most 1: above it two bases' floors exceed the workers and a base always starves. The aggressive personality turns no rush on (rush weight 1.0; a rushing seat beat the L1 probe before its Town) and plays a first wave of 5 (attack weight 3.0). `PersonalityTimingTest` (40 seeds, Normal mirror): median first attack aggressive 12:36, balanced 15:08, defensive 18:37, economic 21:16; no second centre by 24:00 in any. |
| 25 | Five levels as built (T16) | `SkirmishSetup.Level` codes: very_easy 3, easy 0, normal 1, hard 2, very_hard 4 (old codes keep their meaning). New level knobs `allIn`, `expansion`, `expand`, `defenceRatio`, applied in `Levels.resolve` before the personality's scales. **Hard carries no bonus** (§2.8, D-19: bonuses only at the labelled top): its 3.0/0.35 move to very_hard, and `topDifficulty` (fog-free sight where the rules allow) moves with them. Hard then beat Normal in 84 of 200 (QA-12.3 needs 124): the ladder is T17's. `AiDisclosure` records carry a PERSONALITY kind besides HANDICAP, BONUS and FOG; they ride `LobbyState` (server to client) and the single-player screen computes its own. The skirmish never turns `aiVision` on, so very_hard shows no fog line in play, and the multiplayer lobby screen does not list the lines yet (`AFTER-M12`: MATCH-08). |
| 26 | The ladder as tuned (T17) | Economy handicaps and planning knobs barely move a pairing; the fight decides. A level `battle` block (merged over the script's when `tactics` is on) grades it, and `AiDisclosure` lists it as the open penalty `weaker_battle`; `LevelsTest` checks no field is better than the template's. very_easy {focus off, reach 10, defence 0, retreat 0, line 760}, easy {focus off, reach 14, defence 0, retreat 0.3, line 620}, normal {focus off, reach 14, retreat 0.3, line 525}; hard and very_hard fight as the template, and only very_hard has a bonus (D-19). Easy and very_easy play with `tactics` on, which ends the easy mirror's stall (183 of 200 unfinished at T13, 6 now). **Expansion when overdue:** `Headquarters.wantsAnother` also holds 6 minutes after `expandFrom` for a seat that is never strained (§2.5 asked for strain only): without Hard's old gather bonus one Normal and one Hard seat never decided (`ExpansionTimingTest`, red since T16). QA-12: rush–boom 62, rush–balanced 69, boom–balanced 63, easy–very_easy 138, normal–easy 156, hard–normal 127, very_hard–hard 158 (80-seed screens spread ± 12). The personalities are not balanced against each other at Normal: economic > defensive > balanced > aggressive, five of six pairs outside 60–140 of 200, because the plan timings `PersonalityTimingTest` asks for are what decide them (For the owner). |
| 27 | R1 tried; PERF-11 still red (T18.2) | Per-module cost (3 `very_hard` at 200 population, 15 min): bases 2,592 ms, attack 901, defence 802, headquarters 616, building 585, production 413; at 200 units the cost is mostly the reading of the match (`AiView.nodes()`'s slot ground checks about 45 % of bases; the candidate sort 13 % and the placement world 14 % of AI time). Four behaviour-neutral fixes (cached standable slot marks, a counting sort of the site candidates, `Footprint.columns` linear) halved bases with no re-pin. The scene at full length on that build: AI phase p95 2.33 ms (bound 1 ms), think p50 1.79 ms, p95 5.65, max 12.5 (bound 5 ms); the maxima are single spikes that work units do not price (7.4 ms in attack for 535 units, 3.5 ms in headquarters for 0). **Slicing (§2.4) is built but ships dormant** (`slices` 1 in the data, the knob 1–4): sliced 4 ways, p95 was 1.45 ms with one view carried across slices (which broke restore equivalence, so removed) and 1.7–2.1 ms stateless, still red; and a contiguous split loses what the board hands between modules within one think (the defence's counter offer to the attack, a house's claim on the build order), so a sliced think is not a whole one. Modules are split by cost, not "headquarters and defence first". The lower cap and the longer period were not taken: with three computers thinking every 20 ticks, 15 % of ticks carry a think, so the p95 tick stays a think tick unless the top level thinks about three times less often. PERF-11 goes to the owner (branch file, item 10). **The owner, 2026-12-06:** the recommended option — a follow-up task cuts the reading cost and settles the max bound's treatment of single spikes; PERF-11 stays `in_progress` and M11 merges with it open. |
| 28 | The consent batch as built (T19) | **Setup golden:** `m11_goldens` opens `SkirmishScreen` over the flat world and presses the level's own cycle button until each of the five levels shows, each frame taken twice: `setup_very_easy` … `setup_very_hard`, every pair byte-identical (macOS; the linux-llvmpipe set comes from CI). very_easy lists nine handicaps, very_hard two bonuses (gather × 3, train in × 0.35 the time). The population slider draws highlighted in every frame although no widget is focused, the same in both takes. The frames wait in `goldens-proposed` for the owner (approved 2026-12-06, now in `goldens/`). **Demo:** `-Pdemo=m11` is three chapters (`expand`, `plan`, `defend`, groups `m11` and `ai`), about 2 minutes, not §1.7's 6: the `fast` waits sprint through the staged minutes. They are the first chapters whose L1 tests run the real computer player on the fake stage (`FakeStage` now plants real oaks and composes the shipped skirmish script). Attack-moving raiders chase a fleeing worker across the map, so the `defend` raiders walk by Move orders. **Profile:** §10.2. |
| 29 | AI-11.1's time, never set (T20) | T17 was to set the documented time (roadmap-changes §8) and did not. At the close, on `first_skirmish` (10 seeds, the Normal and Hard mirrors): the decision stands at about 12:00 for 20 of 20 computers, but a centre is placed in 1 of 10 seeds a level within 30 minutes. The cause: the search waits for the stock to cover the whole price (wood 300, stone 200, iron 100), and iron sits at 70–90 because archers, rams, horsemen and barracks spend it the moment it reaches 100 (the centre request is not one of the treasury's due items, and rams read only `due`); gatherers are not steered to iron for it. Funding it (the centre's price kept from soldiers and rams while the request stands, the build step strict, gatherers steered to what it lacks) founds it at about 14:30: 10 of 10 seeds a level, 18 and 19 of 20 computers standing by 20:00. But QA-12 breaks: at 40 seeds normal–easy 37 → 24 and hard–normal 26 → 5, the losses unfinished at 45:00; three gentler variants (soldiers below half or a whole wave exempt, no steering) kept neither. A second centre costs the army about 10 soldiers and gives the enemy one more building to raze within 45 minutes, so the 20:00 bound and the 75 % conquest floor do not hold together: AI-11 is `changed`, for the owner (branch file item 12). Kept from the attempt: a centre request lapsing mid-search orphaned its cursor, so the request now stands afresh when its search starts (`Headquarters.expandCentre`). QA-12 with it: 62, 69, 63; 138, 155, 126, 158; 1,093 of 1,400 by conquest (78 %), median 36:02. **The owner, 2026-12-06:** option (a) — AI-11.1 reads "founds a second base when its economy affords it; the founding time is reported, not bounded, until M12"; AI-11 `done`. |
| 30 | `:core:test` over its CI budget (the hand-in) | The hand-in's CI `verify` stopped `:core:test` at its 5-minute timeout on the two-core runner: M11 added about 27 s of core tests locally, more than twice that on CI. On the owner's word of 2026-12-06 four whole-match tests run in `verifySlow`, as core-test-budget did on 2026-12-02: `PersonalityTest.aPinnedOpeningIsPlayedByThePersonalitiesThatWouldDrawIt` (16.5 s locally), `AiSlicesTest.theTwoComputersSlicesNeverShareATick`, `AiCostReportTest.aTickingClockChangesNoStateHash`, `LevelsTest.aVeryHardAgainstVeryEasyMatchCanBeSetUpAndTheEasyOneFinishes`. The timeout stays. |

### 1.7 Consent plan

One batch, T19, announced in chat. It contains:
- the setup golden (AI-15.3): the setup screen with each level selected, the handicap list visible (five frames, each
  taken twice);
- the client-tick profile of M10 follow-up 2 (`-Pscenario.jfr=profile` on the battle scene, about 3 minutes);
- the demo chapters `-Pdemo=m11` (about 6 minutes).

About 15 minutes of windows in all.

## 2. Design

### 2.1 The think, today and after

Today a think builds one `AiView` and one `AiBudget(CAP)`, then runs nine modules in a fixed order. The modules share
`AiMemory` and call each other statically (§1.6 row 3).

After M11, one think has four steps:
1. **Perceive.** The `Blackboard` is built with a lazy `Perception` (§2.2) over the `AiView`.
2. **Plan.** `Headquarters` runs first. It reads the perception, advances the jobs, and decides the strategic facts:
   phase, expansion, war posture and the treasury's priorities.
3. **Act.** The managers run in a fixed order. Each reads the board, asks the treasury before spending, and sends
   commands.
4. **Persist.** Facts that must outlive the think go to `AiState` or `AiMemory`.

The manager order is `Headquarters`, `DefenceManager`, `ScoutManager`, `BaseManager` (each base in id order),
`ProductionManager`, `TechManager`, `AttackManager`, `HealerManager`, `RebuildManager`. A module still implements
`AiModule.think(AiView, AiBudget, CommandSink)`. Its board comes from its constructor, so the core API is unchanged
(architecture §14).

### 2.2 The blackboard (AI-10)

- **`Perception`** holds lazily computed, read-once facts of the think: the own bases (§2.5), the army and its
  strength, the threats (§2.6), the scouted enemy composition (from `ScoutKnowledge`, fog-fair), the stock and its
  income over the last minute, and the phase.
- **Facts** are the values a manager publishes for the others. Each one replaces a static call: `defending`
  (Defence), `resting` (Healer), `spendable` (Treasury), `savingPhase` and `due` (Tech), `scoutHandle` (Scout),
  `due` and `stepDue` (the build order), `crew`, `nominalMuster`.
  - Several of these read `AiMemory`, which earlier managers change during the same think. For example,
    `BuildManager.due` is read by the economy before the build manager advances its step, and by technology after.
  - A fact is therefore a board function evaluated when read, never a value cached at the start of the think. The
    pure computations move out of the manager classes into board helpers (`BuildOrder`, `TechOrder`, `Spending`,
    `Alerts`, `Veterans`, `Scouting`, `Crews`, `Waves`).
  - `DefenceManager.assistAlly`, which the military calls and which sends commands, becomes a shared helper in
    `sim.ai` (`AllyAssist`), called from the same place.
- **Rule.** A manager reads other managers only through the board. ArchUnit enforces it per class (§0.3).
- **T4 is a pure refactor.** Each fact has exactly the old value, so the soak's hashes and `:core:openingBalance`'s
  results stay identical.

### 2.3 The treasury: one budget and one priority queue (AI-10)

- **Requests.** A manager that wants to spend asks the treasury with a `Request`: requester, category, priority, item,
  cost and an optional base. Standing requests are saved in `AiState`, keyed by requester, category and item, with at
  most 32 entries.
- **The ledger.** The treasury reads the stock once at the start of a think. A grant adds its cost to the think's
  ledger, so a later ask in the same think sees the stock less what was granted. Commands apply only on the next tick,
  so today two managers can spend the same stock in one think, and the later command is refused.
- **The rules (T6a).** M10's money rules, unchanged:
  - one reservation, the old due item (a far dropsite, else the build order's due step, else the tree's first
    technology), held at its whole price for the old hold times (1,200 ticks for a building step, 6,000 for research,
    the depth block's holds as scoped in M10);
  - each spending site keeps its old check: strict (`keeps`), the lacking rule, or none (workers, houses, rebuilds,
    reseeding, the guard soldier, rams).
- **Expiry.** A standing request that its owner does not repeat within two thinks expires.
- **Invariants** (AI-10.1), tested over 200 seeded matches (`TreasuryInvariantTest`):
  - the costs granted in one think never exceed the stock at its start;
  - no command the treasury granted is refused for resources;
  - while some request is affordable, a grant follows within its hold plus two thinks.
- **Later, measured one at a time** (§1.6 row 11): per-resource reservations, a patience model and priorities as
  data. Each one goes in only if `:core:openingBalance` holds, which is the job of AI-12's plans and the depth block
  (T11, T13).

### 2.4 Work, jobs and slices (AI-10, PERF-11)

- **Work units.** `AiBudget` keeps its meaning. T3 measures the time a unit costs per kind of work: list reads,
  placement probes, job steps. T7 sets the cap so that the worst think stays under its time share (§5).
- **Jobs.** An `AiJob` (`ExpansionJob`, `SiteJob`, `ThreatJob`) is a pure function of the view and its cursor in
  `AiState`. It advances at most its step allowance each think. It delivers its result on the think it ends, so its
  timing is a deterministic count of thinks. A search that used to cost 400 looks in one think spreads over several.
- **Slices.** A think runs over `slices` consecutive ticks, two by default and four at most, in profile data.
  - Each slice runs a fixed, contiguous run of modules: Headquarters and Defence first, the rest split by T3's
    measured cost.
  - The faction offsets (`7 × ((faction + seed) mod factions)` within the period) keep three or four computers'
    slices on distinct ticks while `slices × factions ≤ period`. This is checked at match start, and slices drop to
    fit otherwise.
  - Slicing changes when a command is sent, so it changes the hashes. It lands in T7 with the gates re-run.
- **Measuring.** The core never reads time to decide (architecture §4.6). `AiTimers` in `core.diag` read the `Clock`
  port around each module and slice, for the perf report and T3 only. They are off in L1 matches.

### 2.5 Expansion and bases (AI-11)

- **`Base`** becomes a saved record in `AiState`: an id, its civic centre, its anchor, and its nodes in reach (the
  economy's reach, `EconomyManager.FAR_NODE`, 128 blocks). `Base.homeCentre`'s rule, that the home stays at the start,
  becomes "base 0 is the home".
- **The decision.** `Headquarters` expands when:
  - the centre limit allows another centre and the phase allows one (TERR-02: from Town on);
  - no centre is unfinished;
  - the existing bases are saturated or depleting, meaning gatherers over the free slots in reach, or nodes in reach
    below a quarter of their start;
  - the personality's expansion time has passed (§2.7).
- **The site.** `ExpansionJob` scores candidate sites in neutral territory (`SiteFinder.neutral`'s sampling, 64–120
  blocks from an own centre). The score is the resources within reach, weighted by the current shortage, minus the
  distance home, minus the threat (known enemy buildings and recent fights near the site). Ties break on `SITE`. The
  centre is a priority request to the treasury.
- **`BaseManager`**, one per finished base:
  - owns its workers, by an assignment kept in `AiState`, and sends idle ones toward the ratio from its own nodes;
  - builds its dropsite near its largest node cluster;
  - sows and re-sows its fields;
  - asks Headquarters for workers when it is below its floor. The floor is the free slots in reach, capped by the
    personality's share.
  - Headquarters moves workers from the most saturated base to the starving one.
- **No base starves** (AI-11.2): a finished base with nodes in reach is below its floor for at most 60 s.
- **`EconomyManager` and `BuildManager`** split by these responsibilities:
  - the per-base parts (gatherers, dropsites, fields) go to `BaseManager`;
  - the faction parts (houses, the build order, the second centre) go to `Headquarters`;
  - `BuildManager` keeps placement (`SiteFinder`) and the build order's steps.
- **Rebuilds** stay with `RebuildManager`. A lost centre removes its base, and its workers return to the nearest base.

### 2.6 Attack plans and defence (AI-12, AI-13)

- **`AttackPlan`** is a saved record: type, state, target, staging point, member units, the launch strength, and its
  thresholds.
  - The states are forming → staging → announced → marching → engaged → retreating → done.
  - `AttackManager` keeps at most one plan of each type, and at most two at once.
  - Today's wave cycle (`MilitaryManager`) becomes the `attack` type with unchanged numbers, so T10 keeps the hashes.
    `Tactics`, `March`, `Charge`, `MopUp` and `Seize` serve every plan.
- **Plan types**, with the triggers in data:
  - **rush:** early, small, at the enemy's economy (gatherers, dropsites); an opening's `early` block feeds it.
  - **raid:** at any time, a fast group of four to eight at an exposed dropsite or field (scouted), with a short
    telegraph (15 s) and an early retreat (0.8).
  - **attack:** today's wave, at the enemy's nearest centre or building known through fog.
  - **all-in:** everything except a home guard (four), when the AI is clearly ahead or at the population cap with a
    stalled game. It finishes with `MopUp`, which is how Easy ends a won match.
- **Composition.** `Composition.replan` takes the scouted enemy majority class from `Perception` (fog-fair:
  `ScoutKnowledge` plus remembered sightings). It moves the soldier shares toward that class's counter (UNIT-07's
  table) by the personality's `counter` weight. Levels below Normal do not counter (§2.8).
- **Retreat.** A plan retreats when its strength ratio (own worth × health against seen enemy) drops below its type's
  threshold. Retreat follows `Tactics.retreat`, veterans first. A retreated plan returns its units to the pool.
- **Threats** (`ThreatJob`) are clusters of seen enemy units in own or allied territory or within 32 blocks of an own
  building. A threat's strength is the worth × health of its members.
- **`DefenceArmy`** is a saved record, one per threat. Defenders are committed from the nearest idle or home-guard
  soldiers until their strength reaches `ratio × threat`. The default ratios are 2.0 in own territory and 1.4 for an
  ally (Petra's ratios as starting values, mechanics §1.24). Attack plans release units only when no soldier is free
  and the base's value is at stake.
- **Garrisons and the bell.** Today's rule stays (two workers hit within 100 ticks rings the bell). A raid-sized threat
  in a base also garrisons its workers (AI-13.2). The all-clear comes 400 quiet ticks after the threat ends.
- **Counter-attack.** When a threat's army retreats or dies and the defence army is above `1.5 ×` the enemy's seen
  remainder, Headquarters may promote it to a `raid` at the retreating force's base. The personality weights this
  (§2.7).

### 2.7 Openings and personalities in data (AI-14)

- **Openings** (`ai/openings/<id>.json`): `name`, `build` (as today's steps), `maxWorkers`, `soldierQueue`, `attack`,
  `early`, `weight`. Today's `rush`, `boom` and `balanced` move out of `skirmish.json` unchanged.
- **Personalities** (`ai/personalities/<id>.json`), each with a few numbers:
  - `name`;
  - `openings` (weights by opening id);
  - `plans` (a weight and a time scale per plan type);
  - `expand` (a time scale and a base share);
  - `defence` (ratio scales and a counter-attack weight);
  - `priorities` (treasury scales by category);
  - `counter` (0–1).
  - Four ship: `balanced`, `aggressive`, `defensive` and `economic`.
- **The profile** (`skirmish.json`) names its openings and personalities by id. The mod's `AiProfiles` reads the
  files through the data pack and composes them into one compact script, which `SetAi` carries. Validation names the
  file and the field:
  - unknown ids;
  - numbers out of range;
  - a build step whose building or technology the template set does not know;
  - an empty weight set.
  - This is `AiDataLoadTest`, L2, with invalid fixtures under test resources.
- **The draw.** The personality is drawn once a match (`Streams.PERSONALITY`) unless the setup pins it. The opening is
  drawn by the personality's weights (`Streams.OPENING`, as today). Both are saved in `AiMemory` slots.
- **Measurably different** (AI-14.1) means, over 40 seeds per personality in mirror matches at Normal: the median
  first-attack launch time or the median second-centre time differs by at least 2 minutes between every pair of
  personalities. The test also reports the plan mix.

### 2.8 The ladder (AI-15, D-19)

| Level | Code | think (ticks) | reaction (ticks) | commands | planning | handicap / bonus |
|---|---|---|---|---|---|---|
| very_easy | new | 60 | 160 | 6 | attack only, no expansion, no counter, finishes | gather ×0.70, train ×1.30 (penalties) |
| easy | `EASY` | 40 | 100 | 8 | attack and all-in, expansion late (×1.5), no counter | gather ×0.85, train ×1.15 (penalties) |
| normal | `NORMAL` | 20 | 60 | 16 | every plan type, counter 0.5 | none |
| hard | `HARD` | 20 | 20 | 32 | every plan type, counter 1.0, earlier expansion (×0.85), defence ratio ×1.2 | none |
| very_hard | new | 20 | 10 | 48 | as hard, plus fog-free sight when the rules allow (`aiVision`) | the labelled top: gather and train bonuses (start from today's hard, tuned in T17) |

- The numbers are the starting points. T17 tunes them until each level beats the one below in at least 124 of 200.
  Handicaps are open at every level, and bonuses only at the top (D-19).
- **`AiDisclosure`** (core) lists, for a level and a personality, every handicap, every bonus and the fog rule as
  plain records. The setup payload carries them, and today's setup screen lists them under the level selector (T16).
  M12's MATCH-08 screen reads the same records (`AFTER-M11` on M12's side).

### 2.9 The depth block shipped (AI-09.1, M10 follow-up 3)

- The shipped `skirmish.json` gains the `depth` block that `AiCityTest` uses today: tree, City, healers, veterans,
  `charge`, marches, workers by phase. The treasury replaces its holds (§2.3).
- **The gate** is QA-12.1: at least 75 % of `:core:openingBalance` matches end by conquest within 45 minutes, with
  their median in 20–38 minutes. M10 found that the stall comes from unspent stock and soldiers held back. The
  treasury's reservations and the all-in plan answer both.
- If the gate stays red after T13's three honest attempts, the stop rule of the procedure's §8 holds. The block stays
  off in the shipped script, and a "For the owner" item carries the diagnosis.

### 2.10 The perf gate (PERF-11)

- **`perftests.m_11_ai`:** three computers at `very_hard` on `team_skirmish`, at full population (the D-01 cap), for
  15 minutes, with a fourth faction idle.
- **Report:** the AI phase per tick (p50, p95, p99, max), the slice maximum, and work units per think. The verdict is
  AI p95 ≤ 1 ms and max slice ≤ 5 ms. Budget A's other bounds hold too.
- **The batch split** (M10 follow-up 5): the scene joins the perf batch only with the batch split in two (`perf` and
  `perfLong`), each under 120 minutes, not with a higher watchdog.
- **`walk_600`'s window** (M10 follow-up 4) is lengthened to at least 3 s in T2, so the foreign-load sampler sees it.
- **The L5 bench.** `AiThinkBench` (JMH, `:core:jmh`) times one think on a fixed mid-match snapshot and joins
  `jmhCompare`'s baseline in T7.

## 3. Build changes

- `core/build.gradle`: `openingBalance` takes the ladder pairings (T17). `balanceMatrix` gains the level dimension and
  the easy mirror (T17; row 23); the personalities' balance against each other, the rush against an economic boom
  above all (row 24).
- `mod`: the perf batch splits into `perf` and `perfLong` (T18). CI's `perf` workflow runs both on the label.
- No new dependency.

## 4. Tests per level

| Level | M11 adds |
|---|---|
| L0 | treasury priorities, expiry and patience; plan state machine; threat clustering; site scoring; disclosure records; ArchUnit `MANAGERS_TALK_THROUGH_THE_BOARD` |
| L1 | `TreasuryInvariantTest`, `AiWorkCapTest`, `ExpansionTimingTest`, `BaseStarvationTest`, `PlanTypesTest`, `CounterCompositionTest`, `PlanRetreatTest`, `DefenceRatioTest`, `RaidGarrisonTest`, `PersonalityTimingTest`, `LadderDisclosureTest`; the slow runners `:core:openingBalance` (ladder) and `:core:balanceMatrix` (levels, the easy mirror) |
| L2 | `AiDataLoadTest` (shipped files through the real loader, invalid fixtures) |
| L3 | `ai_sample` reaches its L1 hash on the new architecture; `aisoak` rotates the five levels and the personalities |
| L4 | the setup golden (consent, T19) |
| L5 | `AiThinkBench` in `jmhCompare` |
| L6 | `perftests.m_11_ai` |

The gates are cumulative, so every earlier milestone's automated gate still passes at the close.

## 5. Measurements before building on them

T3 runs before the architecture changes, on 20 seeded Normal and Hard mirrors on `first_skirmish` and on PERF-09's
scene. It reports:
- time per think and per module (p50, p95, max);
- work units per think and per module, and nanoseconds per unit by kind;
- the five most expensive thinks, with their module breakdown.

The results go to §10.2 and set three things: the slice split (§2.4), the cap and each job's step allowance. If one
module dominates (likely `BuildManager`'s placements or `EconomyManager`'s node scans), T7 makes it a job first.

### 5.1 Measured (T3, 2026-12-04)

`:core:aiCostReport`, M4 Pro, a quiet machine, after a 10-minute warm-up match. It played 10 Normal and 10 Hard
mirrors on `first_skirmish` (45 minutes each) and pooled 73,855 thinks, skipping each match's first two minutes. The
code was T4's, which plays identically to T3's (its opening balance is identical).

| Module | Units mean / max | ns p50 | ns p95 | ns max | ns per unit |
|---|---|---|---|---|---|
| DefenceManager | 95 / 195 | 12,333 | 18,250 | 2,535,375 | 132 |
| EconomyManager | 332 / 434 | 36,916 | 44,750 | 2,658,292 | 118 |
| ProductionManager | 0.5 / 30 | 7,916 | 17,583 | 2,386,667 | 20,341 |
| BuildManager | 13 / 328 | 27,042 | 527,333 | 3,097,375 | 3,962 |
| MilitaryManager | 10 / 214 | 2,542 | 18,250 | 1,881,042 | 482 |
| Scout, Tech, Healer, Rebuild | ≈ 0 | ≤ 1,000 | ≤ 1,500 | ≤ 2,082,166 | — |

Per think: p50 88 µs, p95 600 µs, max 3.18 ms; units p50 441, p95 656, max 895.

- **The worst thinks are placement searches.** Four of the five most expensive thinks are `BuildManager`, at 2.7–3.1 ms
  for about 240 units: about 13 µs a unit. A list read costs 118–132 ns a unit. A placement probe is charged 1 unit
  but costs about 100 times a list entry, so the work cap does not bound time where it matters. At the cap (5,000
  units of probes) a think could take about 65 ms.
- **The other maxima** (about 1.3–2.7 ms in modules that usually take microseconds) come one per module. They fall
  on unrelated ticks, and their p95 is low, so they are GC or JIT pauses inside the measured window, not work.
- **What headless L1 shows against the server.** PERF-09's server run had the AI phase at p95 1.41 ms and max
  16.2 ms. The server adds its own pauses. PERF-11's scene (T18) is the judge.
- **Decisions for T7:**
  1. A placement probe is charged at its measured cost ratio, rounded to 100 units, and so is a step of a
     placement or site job.
  2. `SiteFinder`'s searches become `SiteJob`s with a step allowance per think.
  3. (Withdrawn: no slices in T7, §1.6 row 12.)
  4. The cap is re-derived so that a think at the cap costs about 2 ms of list-read-priced work.

### 5.2 Measured (T7, 2026-12-04)

The prices come from timing each step of a search, using `System.nanoTime` in a scratch build. The runs were Normal
mirrors on `first_skirmish`, seeds 1–3, timed from minute 5, and a micro-run on a minute-15 view (M4 Pro). One unit is
one list read, about 100–125 ns. T3's "13 µs a unit" was mostly the candidate listing and walks that were not charged,
not the probes.

| Step | Measured | Charged (was) |
|---|---|---|
| Placement probe | 2.2–3.3 µs a refusal, 18 µs free, 32 µs accepted (9–11 µs in a far grove's remote search) | `PROBE` 30 (1) |
| Floor walk (the 113 × 113 reach) | 100 µs warm, 144 µs in a match | `WALK` 1,400 (10, its reads free) |
| Screening a candidate | 75 ns | `SCREEN` 1 (free) |
| Listing and sorting the candidates | about 14 ns a candidate (5,089 in 70 µs) | 1 unit per 8 (free) |

- **The cap** is 16,000 units: 2 ms at 125 ns a unit. A job advances at most `STEP_ALLOWANCE` = 5,000 units a think,
  which covers a search's listing plus two walks.
- **`:core:aiCostReport`** (the same 20 mirrors as §5.1, 73,156 thinks):
  - per think: p50 92 µs, p95 496 µs, max 2.84 ms (T3: 88 µs, 600 µs, 3.18 ms);
  - units: p50 446, p95 3,549, max 10,394;
  - `BuildManager`: p95 422 µs, max 2.73 ms, 192 ns a unit;
  - the other modules' maxima, 1.8–2.3 ms, are pauses, as in §5.1.
- **`AiWorkCapTest`** (20 seeds × 20 minutes, Normal and Hard mirrors): no think had a refused spend, the most a
  think spent was 10,394 units, and the longest a job cursor was held was 619 ticks.
- **Searches rarely span thinks:** twice in six matches, one think each. The job and its cursor exist to bound the worst
  case, not to change ordinary play.
- **`AiThinkBench`:** 90.6 µs/op ± 2.4, 261 KB/op (seed 7, a fogged Normal mirror at minute 15).
- **Opening balance after T7:**

  | Pairing | After T6 | After T7 |
  |---|---|---|
  | rush-boom | 76 | 67 |
  | rush-balanced | 82 | 77 |
  | boom-balanced | 81 | 83 |
  | hard-normal | 135 | 147 |
  | normal-easy | 174 | 177 |

  Every criterion holds.

## 6. Risks and fallbacks

| # | Risk | Fallback |
|---|---|---|
| R1 | Jobs and the calibrated cap do not bring the AI phase under 1 ms p95 | Slice the think over two ticks (§2.4), then lower the cap and lengthen the period at the top levels. The work still counts units, not time. If that also fails, PERF-11 goes to "For the owner" with the measured split, and the stop rule for budgets (procedure §8) holds for new features. |
| R2 | An honest `hard` cannot beat `normal` in 124 of 200 | Penalties at Normal and below are allowed at every level (D-19). Widen the reaction and counter gap first, then add an open Normal penalty, recorded in "Decisions taken". Never a hidden bonus. |
| R3 | The depth block keeps late games undecided (QA-12.1 red) | §2.9: three attempts, then keep it off and report. |
| R4 | The treasury changes the economy's pace too much, and the openings' balance (60–140) breaks | The priorities are data. Tune them, and run `:core:openingBalance` per change (§0.2). |
| R5 | `AiState` grows the snapshot and the hash cost | The records are bounded: 8 bases, 2 plans, 4 armies, 32 requests, 8 job cursors (4 until T7, which gave each search caller its own slot). `AiStateCodec` caps them on decode (an oversized list fails, never truncates), and `AiStateTest` pins the caps. |
| R6 | M12 changes the setup screen while T16 adds the disclosure list | The list lives in one widget fed by `AiDisclosure`. M12 is told in its branch file's dependency row, which already exists. |

## 7. Task breakdown

### 7.1 Order

T1 ∥ T2 → T3 → T4 → T5 → T6 → T7 → (T8 → T9) ∥ (T10 → T11) → T12 → T13 → T14 → T15 → T16 → T17 → T18 → T19 → T20.

T12 follows T11
because defence armies borrow units from plans.

### 7.2 Tasks

#### T1 · Health: core splits (M10 follow-up 1)
Move-only splits under 800 lines:
- `BuiltinTemplates` (1,298) by family: units, buildings, technologies, phases;
- `QueriesImpl` (855);
- `MatchState` (877);
- `MatchSnapshot` (928), its play sections into a nested-records file.

Verify: `verify verifySlow`, the soak seeds' hashes and the template set's pinned SHA unchanged. Size: 900 (moves).

#### T2 · Health: client splits and `walk_600`
Move-only splits of `RtsHud` (885), `RtsMode` (850) and `CommandCard` (827). Lengthen `walk_600`'s window (M10
follow-up 4). Verify: `verify`, `runClientSmokeJar`, the perf scene `walk_600` alone. Size: 700.

#### T3 · Measure the AI's time
`AiTimers` in `core.diag` (Clock port, off by default), and the per-module report of §5 as a slow L1 runner
(`AiCostReport`, tag `slow`). Write the numbers into §10.2 and decide the slice split. Verify: `verify`, the report.
Size: 400.

#### T4 · AI-10 · The blackboard
Packages (§0.3), `Blackboard`, `Perception`, the facts that replace the static calls (§1.6 row 3), and `AiBoardArchTest`.
ADR-0033 Proposed. Verify: `verify verifySlow verifySoak`, every hash and `:core:openingBalance` unchanged.
Size: 1,200.

#### T5 · AI-10 · The state
`AiState` and its bounded records, the `plans` field in `AiSlots.Saved` and the codec, and the hash guard. The records
are empty in play until the task that uses them writes them (bases from T9, plans from T10, armies from T12, requests
from T6, job cursors from T7), so T5 changes no hash. Verify: `verify verifySlow`, a restore mid-match on every seeded AI scene equals
the uninterrupted run, hashes unchanged. Size: 700.

#### T6 · AI-10 · The treasury
`Treasury`, `Request`, priorities in data. Replace `spendable`, `reserve`, `savingPhase` and the depth holds.
`TreasuryTest`, `TreasuryInvariantTest`. Verify: `verify verifySlow`, `:core:openingBalance` (every QA-12 criterion
holds; new numbers recorded). Size: 900.

#### T7 · AI-10, PERF-11 · Jobs and the work cap
`AiJob` with `SiteJob` (placement searches) and the cursor in `AiState`; placement probes priced at their measured
ratio and the cap derived from it (§5.1); slices only as R1's fallback (§1.6 row 12). The command cap
of 127 (row 1). The work cap from T3. `AiWorkCapTest`, `AiThinkBench` and its baseline, and `ai_sample` re-pinned on
the new architecture (AI-10.4). ADR-0033 Accepted. Verify: `verify verifySlow verifySoak`, `:core:jmh :core:jmhCompare`,
`:core:openingBalance`. Size: 900.

#### T8 · AI-11 · Headquarters and expansion
`Headquarters` takes the faction-wide parts of `BuildManager` and `EconomyManager`. `ExpansionJob` and the expansion
decision (§2.5). Verify: `verify verifySlow`, `ExpansionTimingTest` (first reading), `:core:openingBalance`. Size: 900.

#### T9 · AI-11 · Base managers
`BaseManager`, worker ownership and transfer, a dropsite and fields per base, rebuild on a lost centre.
`BaseStarvationTest`, and `ExpansionTimingTest` against row 7's bound. Verify: as T8. Size: 1,000.

#### T10 · AI-12 · Attack plans
`AttackPlan`, `AttackManager`, the state machine. Today's wave becomes the `attack` type with unchanged numbers. Hashes
change only where the plan record's save adds bytes; the decisions are identical, which a journal diff test checks.
Verify: `verify verifySlow verifySoak`, `:core:openingBalance` unchanged. Size: 900.

#### T11 · AI-12 · Plan types and counters
Rush, raid and all-in. Composition against the scouted majority. Retreat thresholds per type. Finishing separated
from `tactics` (row 8). `PlanTypesTest`, `CounterCompositionTest`, `PlanRetreatTest`. Verify: `verify verifySlow`,
`:core:openingBalance`. Size: 1,000.

#### T12 · AI-13 · Defence armies
`ThreatJob`, `DefenceArmy`, the ratios, garrisons in raids, the counter-attack. `DefenceRatioTest`, `RaidGarrisonTest`,
and today's `DefenceTest` kept green. Verify: `verify verifySlow`, `:core:openingBalance`. Size: 800.

#### T13 · AI-09.1, QA-16 · The depth block shipped
`depth` in the shipped `skirmish.json`. QA-12.1 as the gate (§2.9). The easy mirror back in `:core:balanceMatrix`.
Verify: `verify verifySlow verifySoak`, `:core:openingBalance`, `:core:balanceMatrix`. Size: 300 (data and tuning).

#### T14 · AI-14 · Openings and personalities as data
The files, `AiProfiles` (mod), validation, the `SetAi` cap and `WireCodecSizeTest`. Today's openings move out
unchanged, so the hashes hold with the personality pinned to `balanced`. `AiDataLoadTest` (L2). Verify: `verify`,
`:mod:test`. Size: 800.

#### T15 · AI-14 · Personalities in play
The draw, the scales in the treasury, the plans, expansion and defence; the seat's log line names the personality and opening. `PersonalityTimingTest`. Verify: `verify
verifySlow`, `:core:openingBalance` (the opening pairings stay in 60–140). Size: 600.

#### T16 · AI-15 · Five levels and the disclosure
`SkirmishSetup.Level` codes, `Levels` knobs (§2.8), `AiDisclosure`, the setup payload and the screen's list.
`LadderDisclosureTest`, `LevelsTest`, and the payload round trip. Verify: `verify`, `:mod:test`. Size: 700.

#### T17 · AI-15 · The ladder tuned
`:core:openingBalance` ladder pairings: very_easy–easy, easy–normal, normal–hard, hard–very_hard, each at least 124
of 200. `:core:balanceMatrix` over the five mirrors. Tune within D-19 (R2). Verify: both runners, `verifySlow`.
Size: 400 (mostly data).

#### T18 · PERF-11 · The AI CPU gate
Split at T18 (procedure §3.7): the first 90 s of the scene already showed the gate red, so R1 is a task of its own.

- **T18.1** — `perftests.m_11_ai`, the report's AI fields (`AiGate`, `PerfVerdicts.aiGate`), and the batch split
  (§2.10): `perf` and `perfLong` (`runGameTestPerf`, `runGameTestPerfLong`), the watchdog unchanged. Verify: the scene
  runs, `verify`, `:mod:test`. Size: 500.
- **T18.2** — R1: slice the think over ticks, then a lower cap and a longer period at the top levels, until the scene's
  AI p95 ≤ 1 ms and slice max ≤ 5 ms; else "For the owner" with the measured split. Verify: the scene, both perf
  batches, `verifySlow`, `:core:openingBalance` (slices move AI hashes and command timing). Size: 600.

#### T19 · The consent batch
The setup golden, the client-tick profile (M10 follow-up 2) and the demo chapters (§1.7, the procedure's §7a). Verify:
the goldens looked at, the profile summarised in §10.2. Size: 400.

#### T20 · Close
The health check, §10 Results, the cards to `done`, the branch file, and the hand-in. Verify: `verify verifySlow
verifySoak`, `:core:jmhCompare`, every earlier automated gate. Size: 200.

### 7.3 Progress

- [x] T1 (2026-12-04)
- [x] T2 (2026-12-04)
- [x] T3 (2026-12-04)
- [x] T4 (2026-12-04; verifySoak green at 26c93d87, 3 h 39 min)
- [x] T5 (2026-12-04)
- [x] T6 (2026-12-04, as T6a: §1.6 row 11)
- [x] T7 (2026-12-04; jmhCompare green, verifySoak green at 82314de3 in 3 h 55 min)
- [x] T8 (2026-12-04)
- [x] T9 (2026-12-04; row 7 refined to T17)
- [x] T10 (2026-12-04)
- [x] T11 (2026-12-04; review fixes 2026-12-05)
- [x] T12 (2026-12-05)
- [x] T13 (2026-12-05; the depth block stays off after three attempts and the easy mirror moves to T17, row 23)
- [x] T14 (2026-12-05)
- [x] T15 (2026-12-05)
- [x] T16 (2026-12-05; hard–normal 84 of 200 until T17, row 25)
- [x] T17 (2026-12-05; row 26)
- [x] T18.1 (2026-12-05)
- [x] T18.2 (2026-12-05; R1 tried, PERF-11 red: for the owner, row 27)
- [x] T19 (2026-12-05)
- [x] T20 (2026-12-06; the gates green but `m_11_ai`, AI-11 and PERF-11 `changed` for the owner, rows 27 and 29)

## 8. Acceptance checklist (M11 exit)

- [ ] Every acceptance criterion of the seven cards passes at its level (§1.4): six cards do (AI-11.1 as the owner changed it, row 29); PERF-11 does not and stays open for a follow-up task (row 27).
- [x] L1, 200 fixed seeds: no AI stall and no exception; each level beats the one below in at least 124 of 200 (QA-16; `openingBalance` at bd738f0b: 126 to 158).
- [ ] L6: `perftests.m_11_ai`: AI p95 ≤ 1 ms a tick, no slice above 5 ms — red, p95 2.43 ms, max 12.24 (PERF-11 `changed`, row 27).
- [x] Consent: the setup golden (T19; the owner approved the frames 2026-12-06).
- [x] The cumulative gates: `verify verifySlow verifySoak`, `jmhCompare`, the earlier perf scenes (§10.2).
- [ ] Acceptance (owner): two levels played, a playtest report filed.

## 9. Owner inputs

1. ~~Approve the seven cards~~ — approved 2026-12-04.
2. **The demo and the playtest** (Acceptance) at the close.

No other decision is open. Rows 7, 9 and 10 of §1.6 and R2 are taken as recommended and listed in the branch file's
"Decisions taken" for the owner's veto.

## 10. Implementation results

Written at the close (T20), 2026-12-06, on `dev/o-e-lytvynskyi/m11`.

### 10.1 What was built

The computer player as a planner: ten modules over one blackboard and one treasury (AI-10, ADR-0033), a headquarters
that decides phase, expansion and priorities, a base manager per civic centre (AI-11), attack plans of four types with
staging, telegraph, counters and retreat (AI-12), a defence of ratio armies, the raid bell and the counter-attack
(AI-13), openings and personalities as validated data drawn once a match (AI-14), and five levels whose penalties are
open at every level and whose only bonus is the labelled top's, listed on both setup screens (AI-15). PERF-11's scene
and gate are in the perf batch, which is split in two.

Cards: AI-10, AI-11, AI-12, AI-13, AI-14 and AI-15 are `done`; PERF-11 is `in_progress`. AI-11.1's founding time
could not hold together with QA-12 (row 29): on the owner's word of 2026-12-06 it is reported, not bounded, until M12.
Three very_hard computers at 200 population cost the AI more than PERF-11's bound (row 27): the scene, `AiGate` and the
report's AI block are built, and a follow-up task (§10.4) cuts the cost; M11 merges with the card open.

### 10.2 Numbers

M4 Pro, unless noted.

| What | Result | Bound |
|---|---|---|
| `:core:openingBalance` at bd738f0b (1,400 matches) | openings 62, 69, 63 of 200; easy–very_easy 138, normal–easy 155, hard–normal 126, very_hard–hard 158; 78 % by conquest, median 36:02 | 60–140; ≥ 124; ≥ 75 %; 20–38 |
| `:core:balanceMatrix` (T17, five mirrors, very_easy to very_hard) | green; unfinished 16, 6, 7, 8, 15 of 200 | either start 80–120 of 200 |
| `perftests.m_11_ai` (three very_hard at 200, 18,000 ticks; T18.2) | AI phase p95 2.33 ms, p99 5.0; think p50 1.79 ms, max 12.5 | p95 ≤ 1 ms, max ≤ 5 ms: **red** |
| `perftests.m_11_ai` at 9841d013 (T20, in `runGameTestPerfLong`) | AI phase p95 2.43 ms, slice max 12.24 ms; A p50 1.59 ms, A p99 9.29, C p95 9.07, D p99 0.20; foreign load 1.4 % | p95 ≤ 1 ms, max ≤ 5 ms: **red** (PERF-11 `changed`, row 27) |
| `perftests.m_10_soak` at 9841d013 | A p50 1.96 ms, A p99 8.74, B p95 5.46, C p95 9.72, D p99 0.22, E 4.5 KB/s (M10: 1.58, 8.58, 5.02, 9.05, 0.24, 4.3): the Hard seats' M11 modules | 5, 10, 23 ms; 100 KB/s |
| `perftests.m_10_stress` | C p95 12.12 ms (M10: 12.09) | 50 ms |
| The rest of `runGameTestPerfLong` (`mvp`, `territory`, soak and stress) | pass: `mvp_soak` A 0.67 ms, C 7.49; `territory_soak` A 1.14, C 8.82; foreign load at most 1.6 % | every earlier budget |
| The cumulative `runGameTestPerf`, 28 scenes | all 28 pass (2 h 08 min); `economy_stress` was invalid on foreign load (12.4 % against 7.5 %) and passed alone on a quiet machine (C p95 8.82 ms, load 1.3 %). `battle_soak` A 1.30 ms, C 5.79; `crowd_soak_600` A 2.00, C 8.54; `m8_fog` A 1.63, C 8.87 | every earlier budget |
| `jmhCompare` | green on the second run (the first was invalid on foreign load for four benches, no regression); `AiThinkBench.think` 89.2 µs/op (the proposed row, branch item 4), `MovementBench.step600` 37.9, `ShotBench.volley60{preferred}` 6.85 | the approved baseline |
| Founding the second centre (`ExpansionTimingTest`, 10 seeds, Normal and Hard) | decision 20 of 20 at about 12:00; placed in 1 of 10 seeds within 30 min | 20:00 in 9 of 10: **unmet**; reported, not bounded, on the owner's word (row 29) |
| `verify verifySlow verifySoak` | green at 206f62a4 (3 h 25 min); `verify verifySlow` green at bd738f0b (17 min 32 s); `verifySoak` green at 9841d013 (3 h 15 min) | — |

**The client-tick profile (T19, M10 follow-up 2).** `rts_frame_veterans` under JFR's `profile` settings, 57 s. The
run fails its own gate under the profiler (client tick p50 1.18 ms against 1 ms, the battle window 2.63 ms p50 and
3.34 p99, the base window 1.06 and 1.69; frame p50 5.52 ms, p99 10.43; units 3.94 ms, ours 0.146), which is taken as
the profiler's overhead: M10's three runs without it read 0.97–1.00. The client thread's 770 samples: 79 % in
`GameRenderer.render`, 5.6 % (43 samples, so about 2.3 % a sample) in `Minecraft.tick`. Within the tick:
`ClientLevel.animateTick` 44 % (its leaf `LevelReader.getNoiseBiome`, the ambient-particle biome scan, 37 % of the
tick), NeoForge's client-tick-post event 37 % (most of it the scenario harness's own hook), `tickEntities` 19 %. Ours:
`UnitEntity.tick` 11.6 % and the minimap's rebuild through `RtsHud.build` 7 %, under 20 % of the tick together. The
tick is vanilla's; nothing of M11 runs on the client thread. The render's leaves are vanilla too
(`BufferBuilder.beginVertex` 22 %, the translucent sort's `IntArrays.mergeSort` 21 %).

### 10.3 Deviations

Findings rows 1–29 (§1.6). The ones a reviewer should read first:

- **Row 29, the second centre.** Funding it ahead of the army founds it by 20:00 and breaks QA-12; not funding it
  leaves it unfounded within 30 minutes. AI-11 is `changed` (branch file item 12).
- **Rows 12 and 27, the AI's CPU.** At 200 units the cost is the reading of the match, not the decisions. Four
  behaviour-neutral fixes halved the bases module; slicing is built and ships dormant because a sliced think loses the
  board's hand-offs. PERF-11 is `changed` (item 10).
- **Row 23, the depth block stays off.** QA-12.1 stayed red after three attempts; M10's follow-up 3 is not closed.
- **Rows 24–26, the ladder.** Opening pairings play the balanced personality; the personalities are not balanced
  against each other (item 8). Below Hard the levels fight worse, an open penalty (`weaker_battle`, item 9); only
  very_hard has a bonus.
- **Row 20, attack plans.** `MilitaryManager` moved whole into `AttackManager`; the wave state stays in `AiMemory`.

### 10.4 Follow-ups

1. PERF-11's follow-up task (the owner's word, 2026-12-06): cut the reading cost (item 2), re-measure `m_11_ai`, and settle
   the 5 ms bound's treatment of single spikes (a p99.9 bound, or GC pauses left out of the AI timers).
2. The AI's reading cost: `AiView.units()` allocates a view a unit, `nodes()` builds every node's list a view, and walk
   and probe prices are 2–3 times below their measured cost (row 27).
3. The personalities' balance (item 8) and the depth block (row 23).
4. The multiplayer lobby screen does not list the levels' disclosures (`AFTER-M12`); `aiVision` is never set in a
   skirmish.
5. `Sorties` keeps parameters nothing reads.

### 10.5 Planned against actual

21 tasks (T18 split in two) in three days, 2026-12-04 to 2026-12-06, against at most 40 card-days; about 20,700 lines
of Java added and 4,200 removed. The ladder (T15–T17) took the most rounds: the economy knobs moved nothing, and the
fight decided. One gate was missed (T16's `verifySlow`) and one obligation (T17's founding time); both were found
later and recorded.
