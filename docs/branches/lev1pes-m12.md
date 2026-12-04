# M12 on dev/lev1pes/m12

**Developer:** lev1pes (Codex, GPT-6 family) · **Branch:** dev/lev1pes/m12 · **Work:** M12 · **Base:** main @ 56840b46 · **Claimed:** 2026-12-04 · **Status:** claimed

**Note:** The user in this session authorized M12 start, sending the claim, and development before claim merge on 2026-12-04; the claim PR uses frozen head `dev/lev1pes/m12-claim`, so continuing development on `dev/lev1pes/m12` does not add code to the claim PR. This exception does not authorize merging into main or skipping checks.

## Now

- **Milestone:** M12, 0 of 0 tasks done; spec [M12 maps and setup](../milestones/M12-maps-and-setup.md).
- **In progress:** none.
- **Last finished task:** none.
- **Next task:** T1 · Specify M12 and map generator contract.
- **Merged from main last:** 56840b46 (2026-12-04).

## Depends on unfinished work

| Milestone | What this work needs from it | Plan: independent / against a contract / after | `AFTER-M<n>` markers |
|---|---|---|---|
| M11 | AI-14 personalities and AI-15 levels for MATCH-08 | Against the existing setup/Levels contract; add marker at integration | `AFTER-M11` at integration |

## Log

Newest first; one entry per session in the worklog's shape.

### 2026-12-04 — M12 start

- **Orientation** — Current main; M12 has no active claim or PR (verified via GitHub).
- **Next:** T1 · Specify M12 and map generator contract.

## For the owner

- None.

## Decisions taken

- 2026-12-04 · Use the recommended design: the generator produces deterministic seeded output through the existing package importer — keeps generation reproducible and uses the established import path — reversible by changing the generator output contract and importer integration.

## Pitfalls

- None.

## Review

Pending.
