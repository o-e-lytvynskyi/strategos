# Analytic combat state

## Used-empty allocators are still state

A shot store may have no active rows while its next ID has advanced. Persist and hash the
allocator in that case: the next shot's ID and stateless RNG coordinates depend on it.
Only a pristine store may be omitted for compatibility with older saves and journals.
Snapshot rows and damage bonuses must be immutable; retain complete generation handles,
and do not discard an in-flight packet just because its shooter has died.

## Align release positions with the movement phase

UNIT_AI runs before MOVEMENT; COMBAT runs afterwards. If a launcher reads the old target
position in UNIT_AI but schedules impact at current tick plus flight ticks in COMBAT,
the target receives an extra movement step relative to that lead. For T3b, queue firing
intent during UNIT_AI and construct the frozen launch from current positions/velocity in
COMBAT after MOVEMENT. Keep the approved ceil(distance/speed) and velocity-times-flight
formula; verify a constant-velocity positive control before testing direction changes.

Flat matches retain only poses in MotionStore; their vx/vz are not a current velocity.
Capture the target position with the transient firing intent and derive displacement after
MOVEMENT there. Do not populate persisted terrain motion fields just for flat shots: that
changes released movement hashes and snapshot bytes. The pending intent is drained in
COMBAT and adds no state at the FINAL snapshot boundary.

## Resolve a point against the current body

A circular radius test avoids treating the corners of a body's bounding square as hits.
Also test the current body-height interval so units below a bridge cannot receive an impact
aimed at its upper layer. Prefer the original complete live target handle, then use stable
spatial candidate order for collateral; a recycled index is not the old target.

## Validate values before freezing a float damage packet

Ranged templates use doubles, but Damage stores finite nonnegative floats. Reject a raw
ranged amount above Float.MAX_VALUE at load time and clamp modifier growth to that bound.
Finite modifiers can still overflow and then multiply by zero within one stage, producing
NaN. Typed ranged accessors fail closed for that result: zero damage/range/spread, minimum
positive projectile speed, and bounded integral timers. Accepted content must not crash
COMBAT when its packet or firing intent is constructed.

## A self-transition restarts the wind-up (M14 T4)

`Hfsm` leaves and re-enters a state on a transition to the state the unit is already in, and
every transition clears the leaf's two data words. A ranged unit that goes `ATTACKING` →
`ATTACKING` on an order change therefore restarts its wind-up at `tick + prepare`, dropping the
`tick + repeat` its last shot set. With a short prepare (catapult 20, repeat 60) a queue of
in-range ground orders fired three times as fast. Catapults now stay in `ATTACKING` on an order
change (`CatapultRules.enterAttacking`) and wait out the repeat before finishing a one-volley
order; any new state that must keep a cadence across orders has to do the same, not `go` to
itself.

## A query radius taken over every template grows with the content

`ShotSystem` takes its candidate radius as the largest body over all unit templates. M14's transport and warship
(radius 1.5, four times an infantryman's) widened every arrow's query in matches with no ship at all:
`ShotBench.volley60` miss went from 1.12 to 2.31 µs, and only `jmhCompare` caught it, at the close. A radius, cell
span or reach taken as the maximum over templates must count only the classes alive in the match
(`hasLiveLargeUnits`, `hasLiveNavalUnits`). The hit stays the same, because a candidate is hit only within its own
radius. When a new template is bigger than every existing one, grep for loops over `templates().all()`.
