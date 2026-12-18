# M17 · Playtest 1

Feature cards of milestone M17. [ROADMAP.md](../ROADMAP.md) holds the overview, the conventions
and the status of every card (the source of truth); the statuses below mirror it.

## Milestone

**Goal.** Fix what the owner's first playtest of the whole game found on 2026-12-18: the camera
and the minimap, the fog's rendering, construction that eats resources, melee on the move, carcasses
and health bars that lie, the end and lobby screens, and tooltips a player cannot read. The owner
asked for it the same day («прошел первый плейтест … было найдено кучу багов»). These are defects a
player sees; M16 Hardening keeps the developers' debt (CI, tests, perf evidence, class sizes), so the
two milestones run side by side and share no card.

**Where the list comes from.** The owner's fourteen playtest findings of 2026-12-18, each located in
the code on `main` at `78f021e4` (M16 proposed). The causes below are **hypotheses** from reading the
code, not reproductions: every card starts with a failing test that shows its defect (or, where the
hypothesis is wrong, finds the real cause first) and only then fixes it.

| # | The owner's finding | Card |
|---|---|---|
| 1 | The camera goes past the map's edge | CAM-09 |
| 2 | Three workers per vein: maybe five | ECO-19 |
| 3 | A rider catches a fleeing enemy but never seems to land a hit | CMB-18 |
| 4 | The end screen's "Title screen" button does nothing | UI-24 |
| 5 | The minimap's camera mark should be a trapezoid; it is inverted; unloaded chunks vanish | UI-23 |
| 6 | Lobby buttons flicker when pressed | UI-25 |
| 7 | No way to leave a match back to the lobby | MATCH-17 |
| 8 | Action tooltips run into one line, off the screen; missing requirements are not highlighted | UI-26 |
| 9 | Carcasses of hunted animals are not shown | ECO-18 |
| 10 | New units at full health do not always show a full bar | NET-11 |
| 11 | On the territory border a building was paid for and never built | BLD-19 |
| 12 | A wall's start point moves with the camera | BLD-20 |
| 13 | The fog: black stripes far off, broken near vision sources, grey walls in first person | FOW-09 |
| 14 | Occasional lag spikes on the playtest's server (an Oracle Cloud Always Free instance; two players with up to 65 units each, and bots) | PERF-21 |

**The owner plays.** Playtest 2: the same kind of skirmish as playtest 1, walking through the fourteen
findings above, on the same kind of server.

**Done gate** (automated; plus the cumulative rule): every acceptance criterion of the approved M17
cards passes, with the L4 criteria run in one consent batch at the end.

**Acceptance** (owner): playtest 2, with a verdict per finding.

**Rules for this milestone.** Each card's first commit is a test that fails on `main` for the reported
reason. A fix never hides a symptom (no clamp of a drawn value over a wrong model, no forced full-health
bar). Balance changes carry their provenance line and an AI-ladder run.

**Retires.** No risk from the register.

**Size and critical path.** 14 cards (5 S, 7 M, 2 L), at most 46 card-days. No card depends on
another, or on M16. BLD-19 goes first (a player loses resources), then PERF-21's measurement (its fixes
need its evidence), then FOW-09 (the largest).

---

## Cards

#### CAM-09 · The camera stays over the map
- **Value:** The camera never leaves the playing field (P3).
- **In scope:**
  - `CameraLimits` (`core/.../client/camera/CameraLimits.java:4-13`) clamps only the focus, to the space
    plus `MARGIN = 16`. `CameraRig` (`:45-46, 67-75, 135, 150-151`) never bounds the eye, which sits
    `height / tan(pitch)` behind the focus: about 91 blocks at `MAX_HEIGHT` 64 and `MIN_PITCH` 35, so
    the eye can be about 107 blocks outside the map while `CommanderGuard` (`CommanderGuard.java:37-60`)
    lets the body go only 32. Bound the eye as well as the focus, inside the server's reach.
  - `RtsMode.limits` (`RtsMode.java:948-960`) falls back to ±2048 around the player when no match is
    joined, and the rig is built once (`:605-616`): entering RTS mode before `MatchJoin` keeps the wide
    limits for the whole match. Rebuild the limits when the match is joined.
  - The replay camera (`:489-490`) uses `0..sizeX` with no origin offset.
- **Acceptance:**
  1. At every height and pitch the rig allows, with the focus driven to each edge and corner, the eye
     stays inside the space plus the server's reach (L1).
  2. Entering RTS mode before `MatchJoin` and joining afterwards leaves the camera bounded by the match
     (L3).
  3. The replay camera is bounded by the replayed space at a non-zero origin (L1).
- **Tests:** L1, L3 · **Depends on:** — · **Size:** M · **Tier:** —
- **Status:** proposed

#### UI-23 · The minimap shows the view and keeps the terrain
- **Value:** The minimap shows what the camera sees and keeps what was seen (P2, P3).
- **In scope:**
  - **The view as a trapezoid.** `Minimap.frame` (`core/.../client/hud/Minimap.java:93-108`) already
    projects the four ground corners; `RtsMinimap` (`:310-333`) reduces them to a min/max box and clamps
    each corner (`:320-321`). Draw the four corners as a quadrilateral, clipped to the map.
  - **The inverted mark.** `Minimap.toMap` (`:36-40`) and the terrain texture agree on the axes, so the
    flip is likely in the corners' order or the ray direction (`Picking.ray`, `View`), dependent on yaw.
    Find it with a test at the four cardinal yaws.
  - **Unloaded chunks vanish.** `RtsMinimap` (`:222-242`) samples an unloaded chunk as 0, which
    `MinimapImage.terrainPixel` (`core/.../hud/MinimapImage.java:213-217`) turns transparent, and the
    round-robin rebuild (`:147-152`) and every fog revision (`:105-107`) rewrite it. Keep the last known
    colour of a chunk that unloads.
- **Acceptance:**
  1. At yaws 0°, 90°, 180° and 270° and at two pitches, the drawn quadrilateral's corners equal the
     ground corners of the view, in order, with the near edge nearest the camera (L1).
  2. Moving the camera north moves the mark up the minimap at every yaw (L1).
  3. A chunk sampled while loaded keeps its colour after it unloads; a chunk never loaded stays empty
     (control) (L2).
  4. In a match, panning away until chunks unload leaves their terrain on the minimap (L4, with consent).
- **Tests:** L1, L2, L4 · **Depends on:** — · **Size:** M · **Tier:** —
- **Status:** proposed

#### FOW-09 · The fog drawn on the ground, near and far
- **Value:** The fog reads as fog from the RTS camera and from first person (P2).
- **In scope:** `ShroudRenderer` (`mod/.../client/fog/ShroudRenderer.java`) draws black translucent quads,
  one per 4×4 cell (`ShroudExtract.java:159-189`), lifted 0.08 over one `MOTION_BLOCKING` sample per corner
  (`bakeHeights`, `:102-121`). Likely causes, each to be confirmed:
  - **Black stripes far off.** Heights are re-baked only when a page's fog fingerprint changes (`:63-65,
    94`), never on a chunk load; a page baked before its chunks loaded stays flat at `originY` and cuts
    through or hangs under the terrain. The 0.08 lift also z-fights at range.
  - **Artefacts near vision sources.** One sample per 4-block corner slopes quads across cliffs, steps and
    trees (`MOTION_BLOCKING` counts leaves), so the soft edge (`:228-242`) lands at the wrong height.
  - **Grey walls in first person.** `onStage` draws the same mesh in first person; translucent quads that
    write depth read as dark walls at eye level.
  - Decide and record how first person shows the fog (the same layer, a lighter one, or none beyond the
    terrain secrecy of FOW-06).
- **Out of scope:** the server's fog rules (M16 FOW-08); new fog channels.
- **Acceptance:**
  1. A page baked before its chunks load is re-baked when they load, and its heights then match the
     terrain (L2).
  2. On a cliff and under trees, every cell corner lies within one block of the ground it covers (L2).
  3. The shroud writes no depth, or the decision taken is recorded and its golden checked (L2).
  4. Goldens from the RTS camera at the default height and at maximum distance, and from first person at
     a fog edge, show no stripes or walls (L4, with consent; the owner signs the goldens).
  5. The frame budget of the fog pass is unchanged or better (L6, the M8 fog scene).
- **Tests:** L2, L4, L6 · **Depends on:** — · **Size:** L · **Tier:** —
- **Status:** proposed

#### BLD-19 · A paid foundation is built or refunded
- **Value:** Resources spent on a building are never lost to an order that silently ends (P4).
- **In scope:** `PlaceBuildingRule` (`command/PlaceBuildingRule.java:67-84`) checks territory, and
  `BuildingLife.placeFoundation` (`build/BuildingLife.java:44-45`) pays at once. Construction waits for the
  whole footprint in sight (`Construction.java:77-95`, `Placing.hasPlacementSight` `:416`), using known
  territory for explored but unseen cells (`Placing.java:131-135, 267-278`). When the builder's scouting
  gives up (`unitai/Constructing.java:115-136`: `MAX_SCOUT_STEPS`, or `nextScoutPoint` null), the order
  ends and the paid foundation is left uncommitted for good, refunded only by a manual cancel
  (`CancelBuildingRule.java:39`). Footprints on the territory border are the likely victims. Fix the root
  (why the footprint never comes into sight there), and make a foundation that cannot be committed refund
  itself, with a notice to its owner.
- **Acceptance:**
  1. A foundation placed on the border of known territory, with a builder ordered to it, is built (L1).
  2. A foundation whose commit can never succeed is cancelled and refunded in full within a bounded number
     of ticks, and the player is told; a foundation still being scouted is not (control) (L1).
  3. In game, the playtest's case (a building on the border) is built or refunded, never left paid and
     unbuilt (L3).
- **Tests:** L1, L3 · **Depends on:** — · **Size:** M · **Tier:** —
- **Status:** proposed

#### BLD-20 · A wall's start stays where it was pressed
- **Value:** Walls go where the player drew them (P3).
- **In scope:** `RtsPlacement.wallTick` (`mod/.../client/rts/RtsPlacement.java:183-198`) re-casts the press
  point every tick from `InputState.dragFrom()`, which is in screen pixels (`InputState.java:166`), and the
  release (`RtsScreen.java:280`, `RtsPlacement.java:263`) re-picks with the current camera. Pick the start
  once, at the press, and keep it as a world position. Check other drag gestures (box select, line
  formations) for the same anchor.
- **Acceptance:**
  1. Press, pan the camera, release: the wall's start is the world block under the cursor at the press
     (L2).
  2. Without camera movement the wall is unchanged from today (control) (L2).
- **Tests:** L2 · **Depends on:** — · **Size:** S · **Tier:** —
- **Status:** proposed

#### CMB-18 · Melee lands on the move
- **Value:** A charging rider hits what it catches; fleeing is not a free escape (P4).
- **In scope:** `Melee.windUp` (`core/.../sim/unitai/Melee.java:103`) schedules the first hit `meleePrepare`
  ticks ahead, and an ATTACKING unit stands still (`UnitAi.java:101`, `move/MotionSystem.java:175` moves only
  WALKING units). A horseman (reach 1.5, prepare 8, repeat 18) loses a target moving faster than about 0.06
  blocks a tick before the wind-up ends; `strike` (`:113-146`) goes back to CHASING past reach + `LEAVE`, which
  thinks every 5 ticks (`UnitAi.java:201-205`), and the wind-up starts over. Let a unit keep moving after its
  target during the wind-up, and land the hit if the target is in reach when it ends. The rule is about
  melee only; ranged units keep standing to shoot.
- **Acceptance:**
  1. A horseman chasing a worker that keeps running at full speed kills it in a bounded time (L1).
  2. A target faster than the attacker still escapes (control) (L1).
  3. The M5 counter gates (at least 170 of 200) and the pairings (80–120 of 200) still pass, or the
     balance change is recorded with the new numbers (L1).
- **Tests:** L1 · **Depends on:** — · **Size:** M · **Tier:** —
- **Status:** proposed

#### ECO-18 · Carcasses stay visible
- **Value:** A hunt shows its carcass until it is eaten (P1, P2).
- **In scope:** `Livestock.died` emits `CarcassLeft` (`core/.../econ/Livestock.java:133-145`), the body is
  kept with a DYING pose (`server/body/BodyRegistry.java:193-203`) and drawn on its side
  (`client/FaunaRenderer.java:108`). Likely cause: `UnitEntity.broadcastToPlayer` (`:298`) asks
  `BodyEvents.canSee` → `FogGate` (`server/fog/FogGate.java:74`) whether the animal's handle is visible; the
  handle is dead and belongs to no faction, so the carcass is no longer sent. Also, a parked or unspawned
  body returns null from `bodies.remove`, and no carcass is kept.
- **Acceptance:**
  1. A carcass in a player's sight is sent to that player and stays until its food is gathered (L3, mock
     players).
  2. A carcass out of every player's sight is not sent (control) (L3).
  3. A carcass whose body was parked when the animal died is shown when its chunk comes into sight (L3).
- **Tests:** L3 · **Depends on:** — · **Size:** M · **Tier:** —
- **Status:** proposed

#### ECO-19 · Five gatherers on a vein
- **Value:** Mining is not throttled to a trickle (P1, P4).
- **In scope:** `Deposit.slots` is data: 3 in `templates/building/iron_mine.json` and `quarry.json`, 6 in the
  `_large` variants, with provenance at `provenance.json:547, 554, 564, 571`; `Deposits` caps it at the cells
  around the footprint (`core/.../sim/econ/Deposits.java:25, 56-60`). Recommended: 5 for the small deposits
  and 10 for the large ones, and a ring large enough to stand them. The AI reads the slots through
  `NodeViews` (`:71-119`) and `Headquarters` (`:268-289`). Fauna (`Fauna.slots`) and fields are unchanged.
- **Decision for the owner** (approving the card approves the values): 5 and 10, as recommended; or 4 and 8;
  or keep 3 and 6.
- **Acceptance:**
  1. A small deposit takes 5 gatherers, all standable, and a large one 10 (L1).
  2. The opening timing targets of the balance sheet hold, or their new values are recorded in
     `provenance.json` (L1).
  3. The AI ladder's pairings stay inside 80–120 of 200 (L1).
- **Tests:** L1 · **Depends on:** — · **Size:** S · **Tier:** —
- **Status:** proposed

#### NET-11 · Health bars start full
- **Value:** A unit's bar shows its real health from its first frame (P2).
- **In scope:** `HudMemory` (`core/.../sim/replicate/HudMemory.java:25-55`) sends changes only, by unit index,
  and resets its sent value to WHOLE when a unit dies or leaves sight (`:49-53`) without telling the client.
  `ClientMatchModel` (`core/.../client/model/ClientMatchModel.java:60, 109, 381`) keeps the old fraction for
  that index (it is cleared only by `clear()`, `:509`). A new unit that reuses the index, or a unit back in
  sight at full health, matches the server's WHOLE, so nothing is sent and the bar stays stale. Clear the
  client's value when the server forgets it.
- **Acceptance:**
  1. A unit trained into the index of a dead unit shows a full bar on the client (L1).
  2. A wounded unit that leaves sight, heals to full and returns shows a full bar (L1).
  3. A unit that returns still wounded shows its real fraction (control) (L1).
- **Tests:** L1 · **Depends on:** — · **Size:** S · **Tier:** —
- **Status:** proposed

#### UI-24 · The end screen's buttons work
- **Value:** A finished match can be left with one click (P3).
- **In scope:** `HudBanners.end` (`mod/.../client/hud/HudBanners.java:222, 348-353`) draws a "Title screen"
  button and stores no rectangle, and `RtsHud.click` (`RtsHud.java:210-270`) never checks the end panel: the
  button has been a drawing since M6 T4. Give it a hit area and an action that disconnects the way
  `ArenaWorldLauncher.refuse` does (`client/menu/ArenaWorldLauncher.java:128-132`). Add "Back to lobby" beside
  it once MATCH-17 lands.
- **Acceptance:**
  1. A click inside the button's rectangle runs its action; a click outside goes on to RTS input
     (control) (L2).
  2. In a single-player skirmish the button returns to the title screen (L4, with consent).
- **Tests:** L2, L4 · **Depends on:** — · **Size:** S · **Tier:** —
- **Status:** proposed

#### UI-25 · Lobby buttons that do not flicker
- **Value:** The lobby feels steady (P3).
- **In scope:** `MultiplayerLobbyScreen.tick` (`mod/.../client/menu/MultiplayerLobbyScreen.java:398-403`)
  rebuilds every widget when the model, the error or `waiting` changes, and `init` (`:62-111`) greys every
  button while `waiting`. One press sets `waiting` (`ClientLobby.request`, `ClientLobby.java:37-41`) and the reply
  clears it (`LobbyClientSession.accept`, `LobbyClientSession.java:26-37`), so each press rebuilds the whole screen twice; any state frame (its `revision` changes)
  rebuilds it again. `SkirmishScreen` rebuilds on every cycle-button change (`:130, 145, 175, 183, 341,
  414, 447, 458`). Update the widgets in place and rebuild only when the layout changes.
- **Acceptance:**
  1. A press and its reply keep the same widget objects; only their state and labels change (L2).
  2. A change that adds or removes a row rebuilds the layout (control) (L2).
- **Tests:** L2 · **Depends on:** — · **Size:** S · **Tier:** —
- **Status:** proposed

#### MATCH-17 · Leave a match for the lobby
- **Value:** A player can quit a match and start the next one without leaving the server (P3).
- **In scope:** today Escape opens the vanilla pause menu (`RtsScreen.java:118-123`), which inside a match
  shows only "Control sharing" (`client/menu/LobbyEntry.java:14-42`); resigning is a server command only
  (`MatchRuntime.java:621`, `MatchCommands.java:124`), and a started lobby is never reopened
  (`LobbyService.java` ~306; `leave` at `:245`). Add a "Leave match" action (pause menu and end panel) that
  resigns a player still in a running match, detaches them, and returns them to the lobby; when the match
  has ended and everyone has left, dispose of it (`MatchLifecycleOps.end` `:168`, `dispose` `:192`) and move
  the lobby from `STARTED` back to `EDITING`, sending `LobbyState` and reopening `MultiplayerLobbyScreen`
  through `ClientLobby.open`.
- **Acceptance:**
  1. Leaving a running match resigns the player, and the victory rule decides the rest as for a resign
     (L1).
  2. After the last player leaves an ended match, the match is disposed and the lobby is `EDITING` again
     with its configuration (L2).
  3. With mock players, one leaves a running two-player match and lands in the lobby; the other plays on
     (L3).
  4. A player who did not leave stays in the match (control) (L3).
- **Tests:** L1, L2, L3 · **Depends on:** — · **Size:** M · **Tier:** —
- **Status:** proposed

#### UI-26 · Tooltips that say what is missing
- **Value:** A player sees at a glance why an action is not available (P3).
- **In scope:** `HudCardPresentation.describe` (`mod/.../client/hud/HudCardPresentation.java:51-111`) joins the
  action, the costs, the breakdown, research time, effects and the reason into one string, and `HudTooltips`
  (`:43-51`) draws it in one `drawString` without wrapping (`HudLayout.java:124-135` caps only the panel). The
  whole line turns red when the action is not affordable. Lay the tooltip out as lines (title, costs, time,
  effects, requirements), wrapped to the safe area, and colour each unmet requirement (a missing resource,
  housing, a prerequisite, a full queue) apart from the met ones. The reasons are hard-coded English
  (`core/.../client/hud/CommandCard.java:598-621, 869-882`, `CardGate.java:91-93`): give them lang keys, as M15's
  localisation (UI-19) did for the rest of the HUD.
- **Acceptance:**
  1. The tooltip is a list of lines with a colour per requirement: a missing one and a met one differ (L1).
  2. At the smallest supported GUI scale, the longest tooltip of the default civilisation fits the safe
     area (L2).
  3. Every reason has a lang key in every shipped language (L0).
  4. A golden of a tooltip with two missing requirements (L4, with consent; the owner signs it).
- **Tests:** L0, L1, L2, L4 · **Depends on:** — · **Size:** M · **Tier:** —
- **Status:** proposed

#### PERF-21 · No lag spikes on a small dedicated server
- **Value:** A match on a cheap rented server plays smoothly (P3; F-R1).
- **The finding.** Playtest 1 ran on an Oracle Cloud Always Free instance: two players with up to 65 units each,
  bots with fewer, and occasional lag spikes. Every perf gate so far measures the Mac or the 2-vCPU CI runner;
  none measures a small cloud instance, and the mod logs no tick timings, so the spikes cannot be told apart
  yet: a long server tick (simulation, pathing, AI, fog, replication, chunk I/O, a GC pause), the network, or the
  client's frame.
- **In scope:**
  - **Measure.** Server-side tick telemetry, off by default: per-system time per tick, and a spike log for every
    tick over 50 ms with its breakdown and the GC pauses inside it, readable by a command and written to a file.
    The client logs its frame-time spikes and the server's tick and ping as it sees them.
  - **Reproduce.** A dedicated-server perf scenario of the playtest's shape (two mock players with 65 units each
    and two bots, a full match on the playtest's map size), run under a CPU and memory limit matching the
    instance (recorded from the owner; Always Free is an Ampere A1 ARM shape of up to 4 OCPUs and 24 GB, or a
    1/8-OCPU micro). On CI, or on the self-hosted runner with the owner's word.
  - **Fix** the spike sources the evidence names, coordinated with M16's PERF-20 (hot-path costs) so the two
    do not fix the same spot twice. Record the instance's limits in `docs/` (the units and players it carries).
- **Out of scope:** a new average tick budget; raising any existing threshold.
- **Acceptance:**
  1. A tick over 50 ms writes one spike record with the per-system breakdown and the GC pause; a tick under it
     writes none (control) (L2).
  2. The playtest-shaped scenario runs a full match under the instance's limits with no tick over 100 ms and
     the 99th percentile under 50 ms, or the gap is recorded with its causes as a card for the owner (L6).
  3. The earlier perf gates still pass (the cumulative rule) (L6).
  4. Playtest 2 on the same server: the telemetry's spike log is attached to the verdict (L7).
- **Tests:** L2, L6, L7 · **Depends on:** — · **Size:** L · **Tier:** —
- **Status:** proposed
