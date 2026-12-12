# RTS simulation in Java: avoidance, crowd arrival, formations

Facts from this repository: the deterministic core `core/sim`, M1 T20–T23. Minecraft has nothing
to do with it here. This is about ORCA, unit crowds and formations; measuring the core (JMH,
allocations) is in [rts-sim-perf.md](rts-sim-perf.md). The mod toolchain is in
[minecraft-mod.md](minecraft-mod.md).

## ORCA: a pair exactly head-on slows down to zero

- Two agents on one line toward each other do not part under pure ORCA (RVO2). The "cutting
  circle" line is then perpendicular to their path and limits only the longitudinal speed. Both
  slow down and stop at a distance equal to the sum of the radii.
- The RVO2 examples break the symmetry with random noise in the preferred velocity. A
  deterministic simulation cannot do that.
- The fix: if some line constrained the result (it is ≠ the preferred velocity), solve again with
  the preferred velocity rotated by 0.001 rad, to the same side for everyone. Pairs part in ideal
  time, asymmetric cases do not change. A rotation of 0.05 rad or more already sends units
  sideways for no reason.
- A pure solver test catches it: two agents from (0, 0) and (10, 0) toward each other, each
  steering to its own goal point. Both must arrive.

## Avoidance and arrival at one point

- With avoidance toward a common point, one unit stops and the others push in WALKING forever. In
  Strategos this broke 52 GameTests: patrols and "five units to a point".
- What worked while there are no group slots. A unit that has not progressed for 10 ticks arrives
  where it stands, if:
  - the point is taken by a standing unit or a stuck one with the same goal, and the point is no
    more than 1.5 blocks away;
  - it touches an already arrived unit with the same goal, so the crowd settles in layers
    outward.
- What broke:
  - the tolerance "arrived within 0.5 of the goal if avoidance pushed it off" seats units beside
    the slot and in a tight formation locks in those who go deeper;
  - "a stuck walker takes the point" without the condition "same goal": in a formation a foreign
    walker "takes" a slot, and the owner sits beside it.
- A formation test: the slot step is ≥ two radii plus a passage (here 1.5 at radius 0.35; with
  step 1 the gap is 0.3 and the first arrivals wall in the rest). The goals are a shift of the
  formation, not a mirror: the first arrivals take the far places.
- A path from one point (the goal is visible in a straight line): avoidance pushes the unit out of
  the passage, the straight line hits the wall, and the unit presses into it. A path re-request is
  needed: here every 20 ticks without progress the visibility of the point the unit steers to is
  checked.

## Standing units in ORCA: who yields to whom

- Standing units plan less often than walkers (here once per 4 ticks). A walker that counts on
  their "half of the maneuver" gets stuck in a standing crowd: a walker against a standing unit
  takes the whole maneuver.
- A standing unit that sees only the walker's *velocity* does not yield to one stuck in front of
  it: the velocity is zero, a deadlock. A standing unit must avoid the walker's *intention*, its
  preferred step in this tick. For that, first compute the steps of all walkers, then plan all
  units, in the same tick, with no memory between ticks (otherwise a restore from a snapshot
  diverges from the original run).
- Two standing units that settled slightly closer than the sum of the radii push each other
  forever, and the group "trembles". Standing units get their own smaller gap among themselves
  (here 0.6 for a sum of 0.7).

## Group formation: places and fill order

- A place step of "2 radii + 0.1" leaves 0.1 between standing units: a unit whose place is
  surrounded by earlier arrivals cannot get to it. A passage is needed: 4 radii plus a gap.
- Fill front to back: the front units go to the far places, by columns across the path. Swapping
  places for non-crossing paths (as in the matching problem) and filling by rows break this order
  and lock someone in again. Check on a dozen different starting layouts.
- Places beyond the map edge (a match without terrain, a goal at the edge) are pulled inward.
- The check "everyone within N blocks of the goal" for a group with places is flaky: the far place
  of a 3×3 formation is 2.12 from the goal, a group member stops 1.5 from its place, and the latch
  holds it within 1.0. Measure the distance to its own place (≤ 2.5). A random match seed in the
  smoke test gave about 1 failure in 40.
- How to tell an old flake from a new regression: run the same scenario in the core on hundreds of
  seeds, on the current code and on HEAD (`git worktree add --detach ../strategos-wt/base-<commit>`, removed after). The same seeds with the
  same coordinates mean the flake is old.

- Angled ranks (M14 T8, FLANK's 45° wings): two ranks one slot apart in depth put their parallel 45° arms only
  `spacing / √2` (0.77 slot) apart, and a rank one member shorter moves where its wings start by half a slot. Rank
  depth one slot is safe only for straight ranks; angled ones need `√2 · spacing` or a clearance check against every
  earlier place. A half-slot stagger also shifts the block's centre: re-centre across the facing after laying it.

## A large formation (200): swapping places and passing points in a crowd

- 200 units into a 15×14 formation at once: the crowd pushes a unit past its place and it cannot
  fight back, 130+ ticks without progress. The fix: a participant stuck for ≥ 10 ticks takes the
  place of a still-walking comrade within 1.5 blocks of it and sits down. The comrade gets its
  place and a new path. The formation does not care whose place is whose. Result: 57 ticks at most.
- Pitfalls of the swap: (1) the seated unit's "goal" in the movement state is still the old place.
  A partner that touches it triggers the rule "touches an arrived unit with the same goal" and
  sits 2 blocks from its place. Rewrite the seated unit's goal. (2) With two-pass movement the
  partner's step for this tick is already planned to the given-away place, so do not step it in
  this tick. (3) Tests that compare against the original place must track swaps by the change of
  orders.
- An intermediate path point in a crowd: count it as reached within 2 blocks (not 0.5) after 10
  ticks without progress, if the next one is visible in a straight line. Repeat requests for 200
  units dropped by half.
- Lanes of a shared path collapse at walls (a shift into the wall is impossible). Try half and a
  quarter of the offset before standing on the path axis.
- Standing units approach their gap asymptotically: check the gap after ~60 ticks of rest and with
  a tolerance of 1e-3, or the test catches 0.5999999.

## The stuck ladder

What counts as progress for the ladder and its backstop, and stepping past corners:
[rts-sim-ladder.md](rts-sim-ladder.md).

## Vision: COMMANDS phase runs before WORLD

- `VisionSystem` runs in `Phase.WORLD`; command resolution is in `Phase.COMMANDS`, which runs
  first. On any tick, commands see the **previous** tick's vision data. On the very first tick,
  no vision data exists — all enemies are invisible to every issuer.
- Tests that resolve a cross-faction command must step the match at least once before submitting
  the command, so `VisionSystem` has stamped the grids and updated visibility. An instance
  initializer `{ h.step(); }` after the spawn fields is the lightest fix. The twin match (for
  hash equality) needs the same number of ticks.
- A faction with no units has an empty grid: every enemy is invisible to it. Tests where a
  faction without units issues a command on another faction's unit will get `UNKNOWN_TARGET`, not
  `NOT_OWNER`. Spawn an observer unit for that faction to give it vision.

## A wall of trees: one node, and slots behind it

Logs that touch form one tree node, whose work slots ring the whole mass. M6 T12.2: a forest
line built as a solid wall of logs gave a worker a slot on the far face, and it walked round
through a gap, about 110 blocks; oaks spaced on both faces did the same, because the computer
picks the tree nearest in a straight line, not along a path. `SimHarness`'s invariant ("WALKING
without progress toward … for 641 ticks") caught both in a headless match. A line that units must
go round keeps its fellable trees on one side only, the side its users come from, and blocks the
rest with leaves (an obstacle, never a floor).

## A walkable surface the voxels do not hold: the column's blocks must match it

M14 T7 (wall tops): a footprint column's terrain surfaces are removed and the core lays its own
(`NavOverlay` tops, `PageBuilder` emits them with a fixed headroom whatever the voxels hold). Every
test passed, L3 included, because the core moves units and never collides with blocks; yet the
first version had units walk through a tower's side walls and stand on air in its shaft and over
an open gate. A surface the core invents is checked against the blueprint's blocks by hand, cell by
cell: a solid block under each floor, air for the headroom. Two surfaces in one column (a stair
step under the walk) also made the stair one-way: a neighbour's link picks the surface nearest its
own height, so a unit came down by dropping off the wall's edge instead.

## A gate column with a walkable top above it

A palisade gate's columns had no surface at all, so ground code could assume "in a gate column =
passing through at ground level". A stone gate carries the wall walk at +4: `MotionMoves.ground`
searched the column for any passable surface and lifted a passing unit onto the roof, and
`PathRequests.submit` started its path from the roof's node. Both now check the unit's own height
against the gate (`gates.gate(cx, cz)` and the floor near `motion.y`) before taking a surface over
its head.

## A handle kept for a later check outlives its unit

Regicide first kept the dead hero's handle in `HeroRoster` for `RegicideCheck` to read in FINAL.
The check returns early once the match has ended or when regicide is off, so on those paths the
handle stayed; restore validates every saved handle against a live unit, and the next snapshot no
longer loaded (a later toggle back on also defeated the faction at once). Clear a handle on the
death itself and keep what a later check needs as plain state (here a `regicideLost` flag), and
make every early return of that check either read or clear it (M14 T11).

## One resolution per tick for every victory rule

Each victory check called `VictoryResolution.finish` with only its own defeats, so with two rules
on, the one that ran first named a winner even when the other rule defeated that winner in the
same tick (conquest on one side, a hero's death on the other: a draw, not a win). Collect the
tick's defeats from every rule, then resolve once (M14 T11).

## A dropped object keeps the height of what carried it

A relic dropped where its carrier died took the carrier's raw height. A carrier killed on a wall
top left it there, and when the wall fell the relic floated: out of reach (`REACH_Y`) and blocking
building placement on its column, so the relic victory could never be won. Put a dropped object on
the floor of its column nearest the carrier, and lower what lies on a building's footprint when the
building falls (the surface grid is rebuilt later in the WORLD phase, so the fall uses the
building's base floor) (M14 T12).

## Startup commands apply in canonical order, not inbox order

`MatchRuntime.beginStartup` gathers the population commands and the setup commands in one inbox,
but the tick applies them sorted by `CommandEnvelope.CANONICAL` (tick, issuer, sequence). Putting a
command first in the list changes nothing; when one must apply before another, give it the lower
sequence number. Do not renumber envelopes already submitted: `CommandReplies` keys a reply by
the envelope's identity, so a new envelope loses it and a lobby launch waiting for every reply
fails (M14 T12, round 3; the fix let the rule accept the change during the start instead).

## A cache keyed on a stamp needs the stamp touched at every mutation

`NodeView`'s cache was keyed on the node store's stamp, but `NodeStore.setUnit` (an animal dying on its
node) changed the store without touching it, so the AI's view kept a dead animal while a restored
match, building its view fresh, did not: the two runs diverged. Every write to a store whose readers
cache by stamp bumps the stamp, the rare writes included (M14 T15).

## Drop references to a dead object at the source

A save taken a few ticks after a market died still named it in a trader's route, and the strict
restore check refused the save. Clearing references lazily (a trader noticing on its next leg)
leaves a window in which the snapshot holds a dangling handle. Drop them where the object dies
(`Markets.lost` from `BuildingLife.destroy`), so every snapshot is consistent (M14 T17).

## Neutral is neither allied nor hostile

With open diplomacy a third relation exists, and the old two-way test (`!allied` meaning enemy)
turns neutrals into enemies. Each caller chooses: targeting, damage, captures and area effects use
`hostile()`; sharing, healing and garrisons use `allied()`. An alliance's end must also release what
it allowed (units garrisoned across it), or a save holds a garrison its owner may no longer use and
fails to restore (M14 T18).

## Check a spec's rate model against the shipped data

TERR-04's literal model (1 % of capture points a second) never fired in a match, because the
buildings' own regeneration outran it. Before building on a rate a spec gives, compute it against
the data that ships (regeneration, garrison slowing, the other rates acting on the same value); a
model that cannot move the value is a design problem for the spec, not a tuning detail (M14 T14).

