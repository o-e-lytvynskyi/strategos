# Save/reload identities and terminal lifecycle

## A content hash does not identify a session table

`TemplateSet` hashes flattened content by stable id; `TemplateIdTable` assigns network indices
append-only within a session. Fresh sessions can give the same custom id different indices
when another id is inserted earlier. A persisted building or production queue must carry
stable identity alongside numeric indices and resolve before footprint/stat/production reads.
A content-hash match is insufficient evidence for recovering a missing old table.

The built-in table is seeded before custom ids, but grows across releases. Early M3 assigned
index 5 to the house (47d7cbf, 1a2f675); adding the field shifted that identity. M4/M5 then
appended builtins where older custom ids could reside. Never resolve legacy indices through
`TemplateSet.builtin()` or accept a content-hash match as proof of index assignment.

[ADR-0027](../adr/0027-save-template-identities.md) limits schema-1/2 migration to the common
reserved prefix 0..4 (debug walker, infantry, worker, barracks, civic centre). Later live
building/queue references fail explicitly, even if they could have been builtins. This loses
some legacy compatibility deliberately; recovery requires the original session table and an
explicit conversion. The fault/quarantine path preserves the original blob. Migration supplies
fixed bindings so re-saving cannot bypass the guard. Do not extend that historical table when
adding new builtins. Schema 3 requires bindings for live buildings; no empty-list legacy fallback.
Older readers refuse schema 3. Released fixtures and existing schema-3 bindings remain unchanged.

## Validate every reference before publishing a reload

Checking only live units misses buildings, queued products that have not spawned, and resource
nodes whose stats still use templates. Use the same guard on the server before publishing the
new set/table and in core INGEST before swapping stats. Keep ids, indices and kinds intact for
all in-use references, including paused matches. A refusal must leave queries usable.
ENDED/FAULTED/DISPOSED matches retain their original set; exclude them from publication guards
and queued swaps. Revalidate queued swaps at the adapter tick boundary: if new references make
the published set invalid, throw into the match fault barrier before advancing simulation,
rather than leaving a running match silently diverged from the server.

## A completed match is terminal after load too

Restoring every healthy blob as PAUSED revives ENDED matches. Preserve an ENDED record and a
terminal saved victory outcome even when the registry is older. Such a match must neither
resume nor accept commands; active matches still restore PAUSED. FAULTED and quarantined saves
retain their existing fault paths.

## "Not saved, changes nothing else" is a replay divergence

Any field a system reads on the next step belongs in the snapshot and the state hash, even a
cooldown whose loss "only costs one retry". A journal is a ring: a long match replays from a
snapshot taken mid-match, so the replay restores and the live run does not, and the retry it
allows moves units by a fraction of a block. M9's `BreachLog` (wall-breach cooldowns) was left
out; it turned up while chasing the AI soak's seed 13, whose replay diverged 20 ticks after its
journal start at tick 31200. Short L1 replays start at tick 0 and never see such a store. For a new per-unit store, add an L1 test that saves
mid-behaviour, round-trips through the codec, restores and steps both runs to the same hash
(`GateMovementTest.aBreachCooldownSurvivesASave…`). To find such a divergence, record each
snapshot component's `toString` at the live checkpoints and compare them in a stepped replay:
the first differing component names the store.

The same holds for a derived cache built at a fixed point of the tick. The unit grid is rebuilt
where MOVEMENT ends; a system that sets a unit down afterwards (a put-out from a gate, a garrison
exit) leaves the live grid behind the poses until the next tick's rebuild, while a restore builds
it from the poses. Seed 13's real divergence was this one, on the first tick after the journal
start. A cache a restore rebuilds must also be rebuilt at the point a restore resumes from: the
core now rebuilds the grid before each tick's first phase (`MidTickMoveRestoreTest`).

A per-tick flag that a later phase sets for the next tick's pass is the same case. `PathStore`'s
`wanted` ("ask for a path in the request pass") is set in MOVEMENT and in the combat phases,
after that tick's pass, so it lives into the next tick; it was not saved. Seed 15 diverged on the
first tick after its journal start: the live archer asked for a path to its new place, the
restored one found its path spent and gave the attack up. For every "this tick" flag, check who
sets it and in which phase: one set after its reader runs crosses a tick boundary and must be
saved (`MidTickMoveRestoreTest.aPathAskedForAfterTheRequestPass…`). A per-tick `parts` dump only
finds the tick; a stack trace at the diverging decision (`finishOrder`, guarded by the unit and
tick) names the code path in one more run.

## Validate persisted membership before publishing its index

A UUID occurs once in a saved roster, even if duplicate entries name the same seat. Do
not use normal live reseating to decode duplicates: it silently replaces the first row.
Distinguish an absent legacy roster from a present value with the wrong NBT type;
`getList(key, TAG_COMPOUND)` can turn an incompatible list into an empty one. Validate
the original tag and element type before decoding. Each non-administrator player seat
must have a primary binding in the decoded snapshot authority; a numeric slot alone
does not establish one. Invalid blobs retain the ordinary raw-preserving quarantine.

Check cross-match UUID conflicts before restoring the core or reconciling world state.
Retain a refused restore as a faulted diagnostic runtime, but never publish its roster
into the server membership index. Otherwise even the fault path can replace another
match's valid UUID mapping. An unrelated saved roster must still restore normally.

## Save remaining time, and keep incomplete launches distinguishable

Store a disconnected reservation's remaining monotonic duration, not `nanoTime()`'s
process-local origin or a wall-clock timestamp. On load, anchor that duration to the new
clock and keep the connection disconnected. Subtract elapsed time so counter wrap is
handled correctly; repeated disconnect notifications must not refill the budget. Login
and logout must mark a paused blob dirty too. Connection metadata does not replace
authenticated rejoin, session invalidation or the once-only expiry action.

A core snapshot at tick zero does not contain its adapter's queued diplomacy setup.
Persist a launch-pending marker before queuing setup and keep it until complete admission
and the initial replication period. Refuse an interrupted saved launch without rewriting
its raw tag; never infer completed identity authority merely because the snapshot itself
decodes. Normal shutdown cancellation and crash-time detection cover different cases.

## Compare completed ticks, and preserve the full terminal coalition

A snapshot represents a completed simulation tick. A test that removes an entity directly
between ticks can leave vision/hysteresis derived from the previous tick; comparing that
mutated live state's hash with a restored snapshot tests an invalid boundary. Queue the
intended death through ExternalDamage and step normally before snapshotting. Keep the exact
hash comparison and compare identical continuation inputs; do not drop the assertion.

Terminal results are also state. Persist the full ordered surviving winner set, not only
its first faction. Validate the mask against held/defeated factions, match bounds and locked
allied relations. A newer terminal blob must override an older paused registry record and
refuse resume. Rejoining clients reconstruct the banner from terminal state instead of
requiring an old one-time end notification. See ADR-0031.

## Preserve a restored terrain baseline while its geometry is pending

A restored match can know a page's old slice hash before its geometry is
recaptured. That baseline prevents an unchanged first capture from being treated
as a terrain edit. Saving only published pages drops this information: a journal
replay then advances paths.lastPageChange and can request a different path even
though the same TerrainPage inputs were recorded. Exact final hashes catch it
before the first periodic checkpoint; ReplayResult.matches alone does not.

Schema 8 PageRef.pending records geometry absence explicitly. Preserve it through
a paused re-save and journal segment boundaries; even an available shared slice
must not publish a pending page early. Published references still require their
actual journal slice. Schema 7 references migrate as published, regardless of an
unknown extra pending field. Test both unchanged and genuinely changed captures.

## Save the paced rebuild set with the snapshot

A footprint committed between two paced rebuild ticks (`rebuildEdited` runs every `pageK` ticks) leaves its page in
the pending `rebuild` set. A snapshot that dropped the set restored without the `pageChanged(t)` the live match made a
few ticks later, so `paths.lastPageChange` (hashed, and the trigger of `PathInvalidated`) diverged: a path in flight
was invalidated live and not after a reload. The set is now the snapshot's optional `pendingRebuild` field, written only
when non-empty, so snapshots taken outside that window keep their bytes. Test a save 1–3 ticks after a commit, with
the hash compared on every tick, never position-only. (M14 T22, 2026-12-10.)

The same window holds two more changes a live page does not yet show: footprint overlay changes (a block, a release,
a raised or lowered top) and core voxel edits (a log felled, a quarry cell cleared). Both are in the overlay or
`TerrainEdits` at once, but in the page's surfaces only at the next paced rebuild. A restore must build such a page
without them, publish it, then make them again with the page marked for rebuild, or a path planned in between differs
(a straight line live, a detour after a reload). The snapshot keeps them as `pendingFootprints` (the changes, in
order, each logged only when it really changed the column, an evicted top included) and `pendingEdits` (per page,
how many trailing edits are not yet applied). Both fields are written only when non-empty. Test every gap between an
order and the change, and every snapshot offset inside the window, with the hash compared each tick. (M14, before
T23, 2026-12-10.)

Three traps in that log. A release of a column no footprint held, and a raise that changes nothing, are not changes
to keep: undone, they invent a state the live match never had. A raise that evicts the lowest top of a full column
is kept as that lowering and then the raise, or the undo cannot give the evicted top back. And a restore must mark
every restored edit as applied before it holds the pending ones back; otherwise a page that is not rebuilt (its
slice missing) saves all of its edits as pending the second time. The saved lists are untrusted input and are
range-checked on restore.
