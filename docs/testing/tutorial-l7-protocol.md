# Guided Tutorial Playtest Protocol (L7 — UI-18)

How a novice player who has never played Strategos before runs the guided tutorial under real conditions, and how the
session is timed and recorded for milestone acceptance (UI-18 AC#2).

## Purpose & Acceptance Target

- **Requirement:** UI-18 AC#2 — one named novice player completes all six tutorial steps unaided in **under 20 minutes**
  (1,200 seconds) from match entry to the `Tutorial complete` banner.
- **Scenario:** `strategos:tutorial` on `strategos:proving_ground` (Conquest victory, passive opposing force so the
  novice can learn steps 1–5 at their own pace before defeating the opposing unit in step 6).
- **Objectives covered (in order):**
  1. **Camera** (`Move the camera`)
  2. **Select** (`Select one of your units`)
  3. **Gather** (`Gather resources`)
  4. **Build** (`Complete a building`)
  5. **Train** (`Train a unit`)
  6. **Fight** (`Defeat the opposing force`)

## Preparation

1. Start from a clean client profile (default key bindings, default audio sliders, no prior profile hints dismissed).
2. Close heavy background applications so frame rate stays smooth and does not distort control feedback.
3. Explain the ground rules before starting the timer:
   - The facilitator will **not** coach, explain controls, or point at the screen.
   - The novice should rely solely on the on-screen tutorial panel and in-game HUD tooltips/key-bindings overlay.
   - The facilitator may only ask neutral prompts such as *"What are you looking for?"* or *"What do you think will
     happen?"* to capture observations.

## Launching the Tutorial

### Singleplayer / Dev Client

1. Launch the dev client from the repository root (`./gradlew :mod:runClient`) and open or create an arena world.
2. Start a match on `strategos:proving_ground` and apply the tutorial scenario:
   - `/strategos match create map strategos:proving_ground`
   - Wait for map import to finish (`RUNNING`).
   - `/strategos match scenario strategos:tutorial`
   - `/strategos match join m<id> 0`
3. Enter commander RTS mode and confirm the tutorial panel appears showing `Tutorial 1/6 · Move the camera`.
4. Start the session stopwatch as soon as the novice takes control.

### Dedicated Server

1. Start the dev server and connect the novice client.
2. As an operator (`op <player>`), run the same `/strategos match create map`, `/strategos match scenario`, and
   `/strategos match join` commands above, seating the novice in slot `0`.
3. Start the stopwatch when the novice enters RTS mode with `Tutorial 1/6` visible.

## Six-Step Timing Checklist

Record wall-clock timestamps (`MM:SS` from stopwatch start) for each objective as it completes. Do not help the novice
unless they declare they are permanently stuck (mark that step as **Stalled**).

| # | Objective | On-Screen Goal | Expected Action | Start (`MM:SS`) | Finish (`MM:SS`) | Skipped? | Notes / Hesitations |
|---|---|---|---|---|---|---|---|
| 1 | Camera | Move the camera | Scroll to zoom or edge-pan / WASD pan | | | [ ] | |
| 2 | Select | Select one of your units | Left-click a worker/fighter or drag-box select | | | [ ] | |
| 3 | Gather | Gather resources | Select a worker, right-click the nearby quarry/forage/sheep, wait for drop-off | | | [ ] | |
| 4 | Build | Complete a building | Select a worker, choose a building (e.g. House) from the command card, place on clear ground, wait for completion | | | [ ] | |
| 5 | Train | Train a unit | Select the Civic Centre, queue a Worker from its command card, wait for it to emerge | | | [ ] | |
| 6 | Fight | Defeat the opposing force | Select starting infantry, locate and right-click the opposing unit until Conquest victory triggers | | | [ ] | |
| — | Complete | Tutorial complete | `Tutorial complete` panel visible; click `Done` or continue playing | — | | — | Total elapsed: |

## Pause & Skip Spot Checks (Post-Run)

After the novice finishes (or in a brief second check so it does not skew the timed run), verify:

- [ ] **Pause freeze:** Pausing the match (`Pause` / `/strategos match pause`) freezes simulation and prevents actions
      taken while paused from advancing the current tutorial step.
- [ ] **Skip step:** Clicking `Skip step` on the tutorial panel advances cleanly through every objective (`1/6` through
      `6/6` to `Tutorial complete`), including while paused.

## Pass / Fail Criteria

A session **PASSES** UI-18 AC#2 when **all** of the following hold:

1. **Time:** Total elapsed time from `Tutorial 1/6` appearance to `Tutorial complete` is **strictly less than 20:00**.
2. **Unaided completion:** All 6 objectives completed without facilitator coaching, pointing, or verbal hints, and
   without needing `Skip step` to bypass a broken or unclear objective.
3. **No blocking defects:** Zero P0/P1 bugs (no crash, soft-lock, unreachable deposit, stalled construction/training,
   or unfinishable combat).

A session **FAILS** if any of the following occur:

- Elapsed time reaches or exceeds **20:00**.
- The novice stalls for more than 3 minutes on any step or asks for help to progress past a mechanic the panel failed
  to communicate.
- Any objective fails to detect valid player completion or triggers out of order.

Every stall or confusion point is filed as a finding on the tutorial copy, scenario layout, or HUD clarity — never on
the novice player.

## Session Record (Owner Acceptance)

Fill in one block per playtest run and attach it to the M12 milestone acceptance record:

```text
Date:
Build / Commit:
Participant (named novice):
Prior RTS / Minecraft experience:
Launch mode: singleplayer | dedicated
Total elapsed time (MM:SS):
Steps completed unaided (0-6):
Steps skipped (list or "none"):
Stalls / questions noted (timestamp + step + what confused the player):
Pause & skip spot checks: pass | fail (<details>)
Bugs found (severity + summary):
Verdict (UI-18 AC#2): PASS | FAIL
Owner acceptance sign-off:
```
