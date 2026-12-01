# Allied damage needs frozen source provenance

Source audit for future M7 T7: Damage stores an attacker handle, and ShotStore preserves that
frozen packet until impact. It does not yet store the launch faction. M5 deliberately permits
a shot to land after its shooter dies. Entity handles include a generation; freed indices are
reused. Snapshots retain live unit rows, not every dead shooter's old faction.

Do not add a friendly-fire filter that merely looks up the live shooter at impact: ignoring
the generation attributes damage to a new occupant, while requiring a live shooter cancels
an otherwise valid frozen shot. Before installing final allied filtering, design explicit
source provenance and its save/hash/legacy migration policy. Do not silently drop legacy
shots, guess their faction or overwrite released fixtures to make that policy pass.

The final application path must cover units and buildings, delayed/collateral damage and
dead/reused shooters, rather than only AI targeting. Control grants are not team relations.
This note records the unresolved integration finding; it does not implement or accept T7.

## T7.1 implementation boundary

ADR-0030 records the implementation policy: capture source ownership at queued hostile
hits/projectile release, carry it through retargeting, and filter at final application.
Current locked-team snapshots require explicit provenance; legacy locked shots recover it
only from a full matching saved live handle/generation. Unrecoverable provenance is a load
error. Released unlocked collateral behavior and hashes remain unchanged. Trusted structural
lethal consequences stay distinct from hostile attacks. Attributed external inputs append
journal tag 10; legacy tag 6 is unchanged. Functional/replay/performance acceptance remains
in the T7 branch record; this note alone is not passing evidence.

## A migration must read its input schema

The 4-to-5 source-provenance migration originally decoded its input with the current
MatchSnapshotCodec. Adding presentation in schema 7 made that decode require a field
which the later 6-to-7 migration had not supplied yet. Released schema-3 combat saves
therefore failed before reaching their own presentation upgrade. Empty-shot canaries
and tests that only lowered the version of a current snapshot missed the regression.

Read the old shot rows, live unit handles and live building generations from Dynamic,
then change only the damage source field. Preserve row order and the other frozen shot
fields. Use the separate released-shape match_v3_active_shot.json fixture and verify
payload, continuation events and hashes against an independently populated reference.
Do not edit the original released canaries or depend on fields from later migrations.

Even an empty Map.of() is forbidden in the deterministic core. Use the permitted ordered
map representation; cold migration code is still subject to the collection rule.
