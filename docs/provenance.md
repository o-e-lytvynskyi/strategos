# Provenance notes (QA-13, ADR-0005 §4)

Where each subsystem's behaviour, numbers and art come from. The rule behind it
([ADR-0005](adr/0005-clean-room-and-licensing.md)): no GPL or all-rights-reserved source is opened; the
behavioural notes in [research/](research/README.md) are the only input from 0 A.D. and the other RTS
references; every number is re-derived at Minecraft scale and carries its reason in the balance data; no asset or
data file is copied. The only adapted third-party code is **RVO2 2.0.3** (Apache-2.0), named in
[NOTICE](../NOTICE). Design decisions: [04-architecture.md](04-architecture.md) and [adr/](adr/README.md).

The balance numbers of every template and technology live with their reasons in
`mod/src/main/resources/data/strategos/strategos/balance/provenance.json` (one line per value; the generated
[balance/sheet.md](balance/sheet.md) shows them beside the numbers, and `BalanceSheetTest` fails while it is stale).
Below, "the balance data" means that file.

| Subsystem | Behaviour | Numbers | Art, sounds, text |
|---|---|---|---|
| **Pathing** | Layered 2.5D surface grid, staged search, deterministic job delivery: [ADR-0015](adr/0015-pathfinding-approach.md); the 0 A.D. pathfinder as a behavioural note in [mechanics.md](research/mechanics.md) §2.8; Minecraft's own pathing and its cost in [engine.md](research/engine.md) §2. Measured in spikes S7, S8 ([spikes/](spikes/)) | Grid, search and job budgets from [ADR-0019](adr/0019-performance-budgets.md) and the spikes' measurements | None |
| **Movement and avoidance (ORCA)** | `core/.../sim/move/Orca.java` is a port of RVO2 2.0.3's velocity solver (Apache-2.0, notice in [NOTICE](../NOTICE), file header lists the changes); the rest (steering, arrival, stuck handling) is Strategos's own, per ADR-0015 | Neighbour limit, horizon and radii in ADR-0015 §ORCA; unit speeds in the balance data (`UnitMotion/*`); kinematic fidelity: [S10](spikes/S10-kinematic-fidelity.md) | None |
| **Combat** | Three damage types, resistances, the spear bonus and counters, attack timing, projectiles, stances: behavioural notes in [mechanics.md](research/mechanics.md) §1.8–1.10; the rules are Strategos's own in `core` ([rts-sim-combat kb](kb/rts-sim-combat.md)) | Hit points, damage, reach, repeat, armour per template: the balance data (`Health/*`, `Attack/*`, `Resistance/*`), "re-derived at Minecraft scale"; the counters tuned to 170 of 200 at equal cost (`DuelTest`) | Hit and death sounds are vanilla's, played by id (AUD-01) |
| **Economy** | Hybrid world economy: real-block nodes, finite deposits and fields, abstract building: [ADR-0021](adr/0021-economy-and-construction-model.md); resources, gathering, dropsites, population after [mechanics.md](research/mechanics.md) §1.1–1.4 | Gather rates, carry capacities, yields, costs, house population: the balance data (`resource_yield`, `ResourceGatherer/*`, `Deposit/*`, `Cost/*`, `Housing/*`); timing targets in [balance/sheet.md](balance/sheet.md) (D-11) | Item icons are vanilla's items |
| **Construction and damage stages** | Foundations, builders, repair, blocks that fall at damage thresholds and return on repair: ADR-0021, [mechanics.md](research/mechanics.md) §1.6; blueprints are Strategos's own structure files | Build times, `DamageStages/*`, repair rates: the balance data | Block palettes are vanilla's blocks; the look rules are [art/style-guide.md](art/style-guide.md) |
| **Technologies and phases** | Phases and a tech tree after [mechanics.md](research/mechanics.md) §1.7; effects through the modifier pipeline ([ADR-0013](adr/0013-modifier-pipeline.md)) | Costs, times, effects of the nine techs, `phase_village` (never researched, 1 s by the compiler's rule) and `phase_town`: the balance data (`strategos:phase_town` and the others) | Icons are vanilla items |
| **Fog of war and vision** | One fog-aware sender, vanilla tracking behind a gate: [ADR-0016](adr/0016-networking-and-fog-of-war.md), [ADR-0025](adr/0025-commands-into-unexplored-cells.md); concept from [mechanics.md](research/mechanics.md) §1.18 | Vision radii per template: the balance data (`Vision/*` (three values)) | The shroud is drawn with vanilla's render types ([style guide](art/style-guide.md) §1) |
| **AI** | A scripted bot with announced waves, then openings, phases, difficulty levels and the fogged view (AI-01, AI-04, AI-05, AI-17, AI-18): the structure of a manager-based RTS bot is a behavioural note on Petra in [mechanics.md](research/mechanics.md) §1.24; no code or data of it is used. Cards in [roadmap/](roadmap/) | Openings, timings and level strengths are tuned against the 200-seed pairing gate of QA-12 (`:core:openingBalance`); timing targets in [balance/sheet.md](balance/sheet.md) | The wave horn and bell are vanilla sounds |
| **Match flow and victory** | Match model and lifecycle: [ADR-0010](adr/0010-match-model-and-lifecycle.md); conquest from [mechanics.md](research/mechanics.md) §1.22 | Match length targets (median 20 to 35 minutes, none over 45): D-11, [feasibility §6.3](01-feasibility.md) | None |
| **Interface and HUD** | RTS camera and input: [ADR-0017](adr/0017-camera-and-input.md); command card, selection panel, minimap, notification feed: cards UI-xx in [roadmap/](roadmap/), controls after [mechanics.md](research/mechanics.md) §1.26 | Layout sizes are Strategos's own (`CommandCard` cell and grid constants) | Vanilla GUI quads and fonts only; item icons from vanilla's registry (`CommandCardIconsTest`) |
| **Art and look** | Vanilla-faithful with custom models only where vanilla has nothing that reads (owner's decision D-04, 2026-10-21): [art/style-guide.md](art/style-guide.md) | Seven faction colours, 16 by 16 texels | Every asset is original or vanilla's own, referenced at run time; nothing is copied from another game or mod |
| **Audio** | Viewer faction phase music and match cues (AUD-03) with vanilla order, unit and other feed sounds (UI-21, AUD-01) | Volumes and limits per alert follow [M6](milestones/M6-first-skirmish.md) | Eight original Ogg Vorbis tracks and cues, documented below |
| **Maps** | Map packages, importer and arena world: cards MAP-01 and MAP-07 in [roadmap/](roadmap/); the first skirmish map (MAP-02) is generated by the project's own `mapgen` run and hand-finished | Map sizes, start positions and resource placement are Strategos's own; the shipped map's terrain hash is in its manifest | Blocks are vanilla's; the structure files are drawn for the mod |
| **Networking** | Server authority with a client that only sends commands and reads state: [ADR-0008](adr/0008-authority-and-state-model.md), [ADR-0016](adr/0016-networking-and-fog-of-war.md); 0 A.D.'s lockstep model was weighed and rejected ([mechanics.md](research/mechanics.md) §2.7) | Payload size caps in `CodecSizesTest` and the payload tests | None |
| **Persistence and replay** | One versioned `SavedData` blob per match, codecs in `core`, quarantine on failure: [ADR-0018](adr/0018-persistence-and-versioning.md), [ADR-0027](adr/0027-save-template-identities.md), [save-reload kb](kb/save-reload-identities.md) | Schema versions and fixtures in `core` test fixtures | None |
| **Tick, determinism and fault containment** | Fixed-rate turns and update phases after [mechanics.md](research/mechanics.md) §2.6; the Strategos pipeline in [ADR-0009](adr/0009-tick-pipeline-determinism-and-fault-containment.md) | Budgets A to G: [ADR-0019](adr/0019-performance-budgets.md) and the perf spikes | None |
| **Content pipeline and modifiers** | Inheritable templates and a modifier pipeline are the 0 A.D. component idea as a behavioural note ([mechanics.md](research/mechanics.md) §2.1, §2.3); Strategos's loader and compiler: [ADR-0012](adr/0012-template-and-content-pipeline.md), [ADR-0013](adr/0013-modifier-pipeline.md) | Defaults in `core` data (`core` section of the balance data) | None |

## Original audio (AUD-03)

Strategos authored the scores and synthesized every sample in this table from mathematical oscillators.
The source material consists of the MIDI note numbers, partials and envelopes below. The assets use
the repository's [PolyForm Noncommercial License 1.0.0](../LICENSE). Python and NumPy generated PCM at
44,100 Hz. python-soundfile 0.13.1 with libsndfile 1.2.2 encoded it as Ogg Vorbis.

| Asset | Author | Licence | Original synthesis |
|---|---|---|---|
| `mod/src/main/resources/assets/strategos/sounds/music/village.ogg` | Strategos | PolyForm Noncommercial 1.0.0 | 12 s stereo loop. Pad chords [50,57,62,64,65], [46,53,57,60,62], [53,57,60,64,67], [48,55,58,62,64]. Plucked melody 69,72,76,74 / 65,69,72,74 / 72,77,76,69 / 67,70,74,72. |
| `mod/src/main/resources/assets/strategos/sounds/music/town.ogg` | Strategos | PolyForm Noncommercial 1.0.0 | 12 s stereo loop. Pad chords [55,62,67,69,70], [51,58,62,65,67], [58,65,69,72,74], [53,60,63,67,69]. Bell melody 74,79,77,82 / 79,77,74,70 / 72,77,81,84 / 81,79,75,72 and a bass pulse. |
| `mod/src/main/resources/assets/strategos/sounds/music/city.ogg` | Strategos | PolyForm Noncommercial 1.0.0 | 12 s stereo loop. Pad chords [45,52,57,60,71], [41,48,53,57,64], [48,55,60,64,74], [43,50,55,59,69]. Reed melody 72,76,83,81 / 77,81,84,76 / 79,84,86,88 / 86,83,81,79 and a bass pulse. |
| `mod/src/main/resources/assets/strategos/sounds/cue/match_start.ogg` | Strategos | PolyForm Noncommercial 1.0.0 | 1.23 s mono bell call. Pitches and times (0,62), (0.14,69), (0.31,74), (0.47,76). |
| `mod/src/main/resources/assets/strategos/sounds/cue/phase_advance.ogg` | Strategos | PolyForm Noncommercial 1.0.0 | 1.20 s mono plucked chime. (0,67), (0.11,72), (0.22,76), (0.35,79), (0.35,84). |
| `mod/src/main/resources/assets/strategos/sounds/cue/under_attack.ogg` | Strategos | PolyForm Noncommercial 1.0.0 | 0.89 s mono reed alarm. (0,58), (0.17,61), (0.34,58). |
| `mod/src/main/resources/assets/strategos/sounds/cue/victory.ogg` | Strategos | PolyForm Noncommercial 1.0.0 | 1.47 s mono reed fanfare. (0,65), (0.13,69), (0.26,72), (0.44,77), (0.44,69), (0.44,84). |
| `mod/src/main/resources/assets/strategos/sounds/cue/defeat.ogg` | Strategos | PolyForm Noncommercial 1.0.0 | 1.36 s mono pad cadence. (0,70), (0.22,66), (0.44,62), (0.44,49). |

Each MIDI note `n` uses the fundamental `440 * 2^((n - 69)/12)` Hz. The waveforms sum sine
partials with these (frequency ratio, gain) pairs:

- Pad (1, 1), (2, 0.23), (3, 0.09), (1.003, 0.13).
- Pluck (1, 1), (2, 0.25), (3, 0.12), (4.01, 0.07).
- Reed (1, 1), (2, 0.42), (3, 0.17), (4, 0.09).
- Bell (1, 1), (2.01, 0.27), (3.99, 0.12), (5.37, 0.075).

Each note's envelope uses a squared-sine attack and release with its exponential decay. Music has
four three-second bars. Each pad chord enters 0.24 s before the bar, lasts 3.52 s and has a 0.48 s
attack and a 0.56 s release. Its five voices use gains [0.085, 0.045, 0.045, 0.045, 0.045] and
equal-power pans [0, -0.45, 0.36, -0.24, 0.51]. Melody notes start 0.75 s apart and use a 0.014 s
attack, a 0.27 s release, a 0.91 s duration and decay 3.1. City substitutes a 0.075 s attack,
1.02 s duration and decay 1.8. The four melody positions use gains [0.15, 0.095, 0.12, 0.085] and
pans [-0.27, 0.37, -0.39, 0.24]. Town and City add a centred reed one octave below the pad root
at 0, 1.50, and 2.25 s in each bar. The reed uses gain 0.09, duration 0.61 s, attack 0.018 s,
release 0.25 s and decay 4. Note tails wrap into the next cycle. Stereo delay taps wrap across the
same boundary at 0.129 s (channels swapped, gain 0.17) and 0.263 s (gain 0.08). The mix uses gain
0.62 before Vorbis encoding at libsndfile compression level 0.29.

Cues use per-note gain 0.16, a 0.027 s attack, a 0.23 s release, decay 2 and a 0.075 s echo at
gain 0.13. Nominal note length is 0.89 s, or 0.36 s for the attack cue, capped to leave room for
the echo. Vorbis compression level is 0.30.

## What is not here

No row above uses code, data, textures, sounds or names from 0 A.D., Age of Empires or any GPL or
all-rights-reserved mod. A claim to the contrary is a clean-room breach to be reported
([ADR-0005](adr/0005-clean-room-and-licensing.md), [security](security.md)). The names of those games appear only as
inspiration credit in the README and in these notes; `checkNaming` keeps them out of the mod id, display name,
`neoforge.mods.toml`, README title and logo file names.
