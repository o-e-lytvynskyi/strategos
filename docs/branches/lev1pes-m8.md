# M8 runtime on dev/lev1pes/m8

**Developer:** lev1pes · **Branch:** dev/lev1pes/m8 · **Work:** M8 T7–T12 · **Base:** dev/lev1pes/m8-foundations @ 786caf8f + main @ c138b66e · **Claimed:** 2026-12-01 · **Status:** in progress

**Note:** the operator explicitly requested full M8 implementation on 2026-12-01 and instructed that the formal claim be submitted only after M8 is implemented. This overrides the normal pre-development claim wait for this work. No claim pull request has been submitted. M7 is delivered by PR #34; the tested T1–T6 foundations from PR #61 are included without changing that separate branch. Independent review and human merge remain required.

## Now

- In progress: T7 runtime integration, starting with authoritative team vision and the verified engine pairing seam. Baseline verifyFast is running on merge 5bdad5c9.
- Working scope: all remaining M8 tasks and their original acceptance criteria. Keep the accepted terrain/entity-ID exceptions explicit; never infer transport, AI balance, performance or owner playtest success from foundation tests.
- Formal claim and final hand-in are deferred until implementation as instructed by the operator. Keep this branch pushed at green checkpoints; do not write main's STATE/worklog or merge either PR.

## Depends on unfinished work

| Dependency | State and plan |
|---|---|
| M6 vision, AI observations, client shroud/minimap | Delivered on main; adapt the actual APIs rather than replacing them |
| M7 diplomacy, recipients, commander isolation, network budgets, PERF-10 | Delivered by PR #34 at c138b66e; included in this branch |
| M8 T1–T6 | Own tested foundations from 786caf8f / PR #61, included; preserve the separate foundation hand-in |
| Final human acceptance | Produce the complete automated/visual evidence and an honest two-client protocol; do not invent playtest observations |

## Verification sections

| Section | Type / complexity | Dependency | Acceptance |
|---|---|---|---|
| T7 team vision and tracking | Core + engine adapter, high | Delivered M6/M7 | Authoritative shared sight/exploration; hidden bodies never paired; reveal <=6 ticks / hide <=15; only flipped pairs refreshed; real chunk/standing-viewer/role controls |
| T8 memory/save/client ghosts | Persistence + presentation, high | T7 | Observed state only; same-tick clears, save/reload, minimap ghosts and inspected client frames |
| T9 every outbound channel | Security + transport, high | T7 | Exact sender inventory and per-channel hidden/visible real packet tests, with documented accepted leaks |
| T10 AI scouting | Simulation + balance, high | T8 | Observed-only orders, scouting all starts within five minutes, Normal wins >=124/200 against Easy |
| T11 performance | Measurement, high | T7–T10 | Full 20-minute 4x150 and 2x stress A–E; valid CPU/JMH evidence with unchanged budgets |
| T12 client/acceptance | Integration + visual, high | T8–T11 | Vanilla/Sodium/Iris/Moonrise coverage, inspected frames, honest two-client acceptance record and no open P0/P1 |

## Log

### 2026-12-01 — Full M8 authorized after M7 delivery

- Fetched main c138b66e and verified it is the merge of PR #34. Created a separate runtime branch from the tested foundations; merged main at 5bdad5c9. Resolved only the KB index conflict by retaining both sets of entries.
- The operator waived a preliminary claim and requested all M8 work; no new claim or unfinished hand-in PR is opened. Baseline fast checks, independent core/runtime mapping and actual engine API verification run before implementation.

## Decisions taken

- 2026-12-01 · Keep the completed foundations PR #61 stable and implement remaining M8 on dev/lev1pes/m8. Formal claim is deferred by direct operator instruction. Undo by stopping/releasing this runtime branch, never rewriting foundation or main history.
- 2026-12-01 · Reuse delivered M6 vision/exploration and M7 authority/recipient boundaries; do not create parallel fog state or give grants private sight. Record concrete T7–T12 subdivisions before code changes.

## For the owner

- Final public/release decisions, human acceptance and every merge remain separate from delegated working decisions. No main merge or external release is performed by this session.

## Review

Pending independent review of completed runtime slices.
