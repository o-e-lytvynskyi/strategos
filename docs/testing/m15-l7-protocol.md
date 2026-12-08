# M15 Owner Playtest Protocol (L7)

**PENDING — owner playtest required.** This protocol records human acceptance; automated scenarios do not replace it.

## Purpose and acceptance targets

On the candidate build, play the sample scripted scenario to victory, hear the original phase music and event cues,
inspect a recorded match, and exercise an external unit pack. Check accessibility, team observation and terrain
secrecy in a live match. Record the build, actions, timings, evidence and defects below; do not infer a pass from an
unobserved event.

## Preparation and launch

1. Record the commit, platform, audio device and client settings. Use audible vanilla music and sound volumes, and
   note their initial values. Prepare a second client for the observer and secrecy checks.
2. Prepare an external data pack containing a playable unit using [the content authoring guide](../content-authoring.md),
   and enable it for the test world. Record its identifier and reload or restart as required by that guide.
3. Retain a completed match recording with multiple segments as a `.strj` file for the replay test. Record its location
   and length; use the replay browser to open it.
4. A person may launch the dev client and use the singleplayer setup. For a dedicated test, `scripts/playtest.sh`
   builds launch scripts and starts a server with two Quick Play clients; its server console accepts `op Dev1` and
   `stop`. See [the existing playtest protocol](playtest.md) for the server route. The sample scenario requires its
   matching map, `strategos:first_skirmish`; select `strategos:sample_campaign_01` using the available scenario flow.
   If that flow is unavailable, record the launch as blocked rather than substituting another scenario.

## Checklist

Record actual observations and evidence, including timestamps or screenshots where helpful. A blank entry is untested.

| Step | Action | Expected | Observed / evidence |
|---|---|---|---|
| 1 | Start `strategos:sample_campaign_01` on its matching map; follow its objective panel. | Settlement is active first; completing a civic centre completes it and reveals Reinforcement. | |
| 2 | Train a second worker after Reinforcement becomes active. | Reinforcement completes in order and the match ends in victory for faction 0. | |
| 3 | Listen throughout Village, Town and City phases, advancing phases in a suitable match if needed. | Each phase has its original track and the transition follows the viewer's phase without overlapping vanilla music. | |
| 4 | Change the music volume slider, then leave the match. | Strategos music responds to volume; vanilla music resumes normally after exit. | |
| 5 | Trigger and listen for `match_start`, `phase_advance`, `under_attack`, `victory` and `defeat` (use another match for the opposite outcome). | Each appropriate original event cue is audible at its event. Record each cue separately. | |
| 6 | Open the recorded `.strj` in `ReplayBrowserScreen`; play, pause and cycle 1x, 2x and 4x. | The replay opens, pauses and resumes, and each speed is shown and behaves as selected. | |
| 7 | Scrub across multiple segments, including a distant point; time each seek with a stopwatch. | Each seek completes in strictly less than 5 seconds and shows the requested position. Record distances and times. | |
| 8 | During replay, select units and attempt movement, production and other commands. | Playback remains read-only; no command changes match state or reaches a live match. | |
| 9 | Load the external pack and produce or place its unit in a playable match. | The authored unit loads and is playable with the intended appearance and behavior. | |
| 10 | Switch through default, deuteranopia and high-contrast palettes; adjust HUD scale. | Faction markers remain distinguishable and HUD controls remain legible and usable. Restore the original settings. | |
| 11 | Join as a team-scoped observer in a live match; try issuing commands. | The observer sees the selected team's perspective and commands are denied. | |
| 12 | Explore and then lose sight of terrain; compare the observer and opposing player views, including unseen changes. | Unexplored terrain and unseen changes stay secret; explored terrain transitions to fog without leaking current enemy state. | |

## Pass / fail

Pass only when every checklist item has been observed with its expected result, every timed seek is under five seconds,
and no blocking defect remains. Fail if any expected behavior is violated or a seek takes five seconds or longer.
Mark the session pending if a prerequisite, route or observation is unavailable; list the blocked checks and evidence.
Record defects with severity and reproduction steps, including settings and recording or pack identifiers.

## Session record

```text
Status: PENDING — owner playtest required
Date and time:
Owner / participants:
Build / commit and platform:
Launch route and client settings:
Scenario and objective observations:
Audio tracks, each cue, slider and restoration:
Replay file, length, segments, seek distances and times:
Replay controls and command lockout:
External pack / unit identifier and result:
Palette and HUD scale observations:
Observer scope, command denial and terrain secrecy observations:
Evidence links:
Defects / blocked checks:
Verdict: PENDING | PASS | FAIL
Owner sign-off:
```
