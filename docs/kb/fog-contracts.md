# Fog contracts and runtime integration

The core contracts are `VisionSystem`, `BuildingMemory`, `FogAudience` and
`ScoutKnowledge`. After their T1–T6 foundation phase on the delivered M6 base, M8
T7–T12 integrated them into the multiplayer runtime (`VisionSystem`,
`BuildingMemories`, `FogGate`/`FogAudience`, and `AiView`/`ScoutKnowledge`), wired
outbound guards and mock-player controls, and replaced placeholder `AFTER-M7` notes.

## Handles are signed bit patterns

`Handle` packs 20 index bits and 12 generation bits. Generation 2048 sets the
sign bit; a negative int can be a valid handle. Generation zero is invalid.
Buildings use indices at/above `BuildingStore.BASE`, units below it. Validate the
domain and preserve the full handle, not `handle > 0` or only its slot index.
Memory pins a signed-handle round trip and keeps different generations distinct.
Generation wrapping still needs the live adapter's identity/lifetime policy.

## A union is not persistent exploration

`VisionSystem.projectTeams` combines only the viewer and directly authorized vision sources, in the
source-to-viewer direction. It does not transitively grant an ally's allies and
does not add a second hysteresis layer over M6's VisibilityIndex. Keep received exploration in the
viewer's saved history across team changes. `TeamVisionRuntimeTest` compares the
cached projection to a fresh system after motion, changes of allies and restore.

`BuildingMemory.Seen.tick` and `BuildingMemoryState.Entry.lastSeenTick` record
the last observable change. A stationary, unchanged building retains its timestamp
even while visible. Neither field gives a time since sight was lost.

The opt-in `aiVision` exemption follows the primary faction of the controller.
A second human controller of a `very_hard` AI faction shares the exemption.
It grants no extra ownership. Lower levels and matches without the option still
require ordinary visibility. Legacy replay AI keeps its original placement rules.

## Absence and old events are not observations

A hidden building disappearing from the live list must not clear a mirage or
update its health/owner. Only an authorized positive observation updates memory;
only a positively observed empty remembered footprint clears it. Store template
identity as TemplateId, never as a session-local numeric template index.

An empty-site event must also advance the saved watermark. Otherwise an old
queued observation can resurrect a cleared record after save/load. BuildingMemory
enforces monotonic event times and a bounded, canonically ordered snapshot. A global
watermark alone cannot distinguish a clear and a delayed observation of the same
handle in the same tick. Preserve bounded clear markers at the current watermark,
including across codec round trips; discard the markers when advancing to a newer
tick. Other handles may still be observed in the current tick. Its
standalone codec does not change MatchSnapshot, the gameplay hash or live saves.

## Fogged foundations are replay inputs

Placement on explored terrain in fog reads the retained baseline floor and last
observed territory influence. Save and hash the baseline across eviction, restore,
and replay seeking. Capture a building's influence with the observation so changes
out of sight cannot change a placement result. Retain the observation until the
remembered footprint can be inspected.

Once the faction can see the entire footprint, construction compares the live
floor with the foundation's saved base height. A uniform terrain rise can satisfy
the slope limit while making that old height unusable. Treat a failed physical
check or a changed base height as a cancellation and refund after scouting.

STRJ v3 identifies these simulation rules. For v1/v2 journals with the same
command numbers, playback selects the pre-M15 fog profile and verifies every
checkpoint. Earlier simulation changes can still produce a divergence. A live
save uses current rules.

## Visibility does not expose enemy intentions

UnitView contains a target position from its order. Even a currently visible unit
must not grant a fog-fair AI that private destination. ScoutKnowledge copies only
an explicit public target projection (handle, faction, template, current position),
not UnitView, MatchQueries or private orders. It separates remembered buildings
from current unit targets and expires those targets at the next think tick.
Actual commands must still go through normal authoritative target validation.

Capture evidence for visited public starts once, together with observed targets.
A live predicate supplied to a read method makes an allegedly immutable knowledge
snapshot depend on later world mutation. Store the resulting map-ordered destinations;
only a new capture may reflect new observations. The delivered M6 AiView is input,
not permission to copy private enemy order fields or bypass later M7 hostility rules.

## Transport audiences do not filter fields

PayloadSpec/Audience.Kind declarations constrain the transport; they do not prove
that an fx frame, building snapshot or diagnostic contains only allowed fields.
FxSender groups world events by 16-block pages, while M6 vision uses 4-block cells.
Seeing one cell/page corner cannot authorize every event in that page: filter
events before batching. Operator command permission also does not authorize a
server particle broadcast to nearby ordinary players.

The outbound audit lists the current S2C types and vanilla routes. Its L2 inventory
test fails if the registry changes without an audit entry. T9 must still exercise
real packets for every channel, with hidden negatives and visible positives.
The public WAVE telegraph is intentional (M6 spec §1.6 row 17); it is not permission
to broadcast arbitrary hidden state. Terrain/block states and the entity-ID
counter remain the documented ADR-0016 side channels, not secrecy guarantees.

## Runtime integration notes (T7–T12)

- **`initializeDiplomacy` tick-1 join ordering:** Calling `MatchRuntime.initializeDiplomacy(...)` marks a match as `"initializing its authority"` until tick 1 completes. Scenarios (`M8GoldensScenario`) and soak harnesses (`CrowdSoak`) must join viewers on `tick >= 1` rather than tick 0.
- **Lazy territory fog masking without version side channels:** `Replication.sendTerritory` passes a lazy `Supplier<TerritoryGrid>` to `TerritoryFeed.offer`, avoiding per-tick `TerritoryGrid` allocations when `version` is unchanged and `checkDiff` is false. Viewer packet version numbers increment (`s.sentVersion + 1`) only when the viewer's fog-masked grid actually changes, preventing unseen enemy construction from leaking global recompute counts.
- **Zero-allocation ErrorProne-clean reference identity:** In `TrackerRefresher`, avoid `new WeakReference<>(first).refersTo(second)` (per-call GC reference churn on a tick hot path) and avoid raw `==` on `Object` (ErrorProne `ReferenceEquality`); use typed `==` helpers (`samePlayer`, `sameConnection`, `sameLevel`, `sameMatch`) with narrow `@SuppressWarnings("ReferenceEquality")` matching `RecipientContext`, avoiding `Entity#equals` ID equality and zero-allocating on hot paths.
- **Modrinth Maven `exclusiveContent`:** `mod/build.gradle` scopes the Modrinth repository with `exclusiveContent { filter { includeGroup 'maven.modrinth' } }` so `-Pcompat` builds never query Maven Central for `maven.modrinth:*` artifacts and trigger HTTP 429 rate limits in cloud CI.
