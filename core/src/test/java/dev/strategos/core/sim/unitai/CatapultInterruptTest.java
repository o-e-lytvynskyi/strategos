package dev.strategos.core.sim.unitai;

import static org.assertj.core.api.Assertions.assertThat;

import com.mojang.serialization.Dynamic;
import com.mojang.serialization.JsonOps;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.Attack;
import dev.strategos.core.protocol.AttackGround;
import dev.strategos.core.protocol.DeleteUnits;
import dev.strategos.core.protocol.Move;
import dev.strategos.core.protocol.QueueMode;
import dev.strategos.core.protocol.SpawnUnits;
import dev.strategos.core.protocol.Stop;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.shared.Victory;
import dev.strategos.core.sim.CorePorts;
import dev.strategos.core.sim.KernelAccess;
import dev.strategos.core.sim.MatchCore;
import dev.strategos.core.sim.MatchRules;
import dev.strategos.core.sim.MatchState;
import dev.strategos.core.sim.PlayRules;
import dev.strategos.core.sim.ShotLanded;
import dev.strategos.core.sim.ShotRequested;
import dev.strategos.core.sim.TickInputs;
import dev.strategos.core.sim.TickOutputs;
import dev.strategos.core.sim.UnitCreated;
import dev.strategos.core.sim.persist.MatchSnapshotCodec;
import dev.strategos.core.sim.persist.Migrations;
import dev.strategos.core.testkit.SimHarness;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** CMB-15: orders, stops, kills and auto-acquisition that interrupt a catapult mid pack or unpack. */
class CatapultInterruptTest {
    private static final TemplateId CATAPULT = new TemplateId("strategos:unit/catapult");
    private static final TemplateId INFANTRY = new TemplateId("strategos:unit/infantry");
    private static final FactionSlot F0 = new FactionSlot(0);
    private static final FactionSlot F1 = new FactionSlot(1);

    private static SimHarness harness() {
        MatchRules rules = MatchRules.DEFAULTS.withPlay(new PlayRules(Victory.NONE, true, true, false));
        return SimHarness.builder().size(128, 128).factions(2).rules(rules).build();
    }

    private static int spawnUnit(SimHarness h, TemplateId template, FactionSlot faction, double x, double z) {
        h.submit(PlayerSlot.ADMIN, new SpawnUnits(template, faction, new Vec2d(x, z), 1, 0));
        TickOutputs out = h.step();
        return out.events().stream()
                .filter(UnitCreated.class::isInstance)
                .mapToInt(e -> ((UnitCreated) e).handle())
                .findFirst()
                .orElseThrow();
    }

    private static MatchState state(MatchCore core) {
        return KernelAccess.state(core);
    }

    private static StateId leaf(SimHarness h, int handle) {
        return UnitAi.leaf(state(h.core()).ai().code(Handle.index(handle)));
    }

    private static List<ShotLanded> stepShots(SimHarness h, int ticks) {
        List<ShotLanded> landed = new java.util.ArrayList<>();
        for (int t = 0; t < ticks; t++) {
            TickOutputs out = h.step();
            out.events().stream()
                    .filter(ShotLanded.class::isInstance)
                    .map(ShotLanded.class::cast)
                    .forEach(landed::add);
        }
        return landed;
    }

    @Test
    void newOrderDuringUnpackingRedirectsOrAbortsWithoutStranding() {
        // MOVE during UNPACKING aborts the unpack immediately and walks.
        SimHarness hMove = harness();
        int catMove = spawnUnit(hMove, CATAPULT, F0, 20, 20);
        int foeMove = spawnUnit(hMove, INFANTRY, F1, 40, 20);
        List<ShotRequested> moveShots = new ArrayList<>();
        state(hMove.core()).bus().subscribe(ShotRequested.class, moveShots::add);

        hMove.submit(PlayerSlot.ADMIN, Attack.replace(UnitSet.of(catMove), foeMove));
        for (int t = 0; t < 15; t++) {
            hMove.step();
        }
        assertThat(leaf(hMove, catMove)).isEqualTo(UnitAi.UNPACKING);

        hMove.submit(PlayerSlot.ADMIN, Move.replace(UnitSet.of(catMove), new Vec2d(10, 20)));
        hMove.step();
        assertThat(leaf(hMove, catMove)).isEqualTo(UnitAi.WALKING);
        for (int t = 0; t < 200 && leaf(hMove, catMove).equals(UnitAi.WALKING); t++) {
            hMove.step();
        }
        assertThat(leaf(hMove, catMove)).isEqualTo(UnitAi.IDLE);
        assertThat(moveShots).isEmpty();

        // Out-of-range ATTACK during UNPACKING aborts unpack and approaches.
        SimHarness hFar = harness();
        int catFar = spawnUnit(hFar, CATAPULT, F0, 20, 20);
        int nearFoe = spawnUnit(hFar, INFANTRY, F1, 40, 20);
        int farFoe = spawnUnit(hFar, INFANTRY, F1, 70, 20);
        hFar.submit(PlayerSlot.ADMIN, Attack.replace(UnitSet.of(catFar), nearFoe));
        for (int t = 0; t < 15; t++) {
            hFar.step();
        }
        assertThat(leaf(hFar, catFar)).isEqualTo(UnitAi.UNPACKING);

        hFar.submit(PlayerSlot.ADMIN, Attack.replace(UnitSet.of(catFar), farFoe));
        hFar.step();
        assertThat(leaf(hFar, catFar)).isEqualTo(UnitAi.APPROACHING);
    }

    @Test
    void newOrderDuringPackingEitherReUnpacksOrFinishesPackingFirst() {
        // In-range ATTACK during PACKING switches back to UNPACKING and fires.
        SimHarness hInRange = harness();
        int cat = spawnUnit(hInRange, CATAPULT, F0, 20, 20);
        int foe = spawnUnit(hInRange, INFANTRY, F1, 40, 20);

        hInRange.submit(PlayerSlot.ADMIN, AttackGround.replace(UnitSet.of(cat), 45, 0, 20));
        for (int t = 0; t < 61; t++) {
            hInRange.step();
        }
        hInRange.submit(PlayerSlot.ADMIN, Move.replace(UnitSet.of(cat), new Vec2d(10, 20)));
        for (int t = 0; t < 15; t++) {
            hInRange.step();
        }
        assertThat(leaf(hInRange, cat)).isEqualTo(UnitAi.PACKING);

        hInRange.submit(PlayerSlot.ADMIN, Attack.replace(UnitSet.of(cat), foe));
        hInRange.step();
        assertThat(leaf(hInRange, cat)).isEqualTo(UnitAi.UNPACKING);
        for (int t = 0; t < 65; t++) {
            hInRange.step();
        }
        assertThat(leaf(hInRange, cat)).isEqualTo(UnitAi.ATTACKING);

        // New MOVE during PACKING finishes packing first, then walks to the new destination.
        SimHarness hMove = harness();
        int cat2 = spawnUnit(hMove, CATAPULT, F0, 20, 20);
        hMove.submit(PlayerSlot.ADMIN, AttackGround.replace(UnitSet.of(cat2), 45, 0, 20));
        for (int t = 0; t < 61; t++) {
            hMove.step();
        }
        hMove.submit(PlayerSlot.ADMIN, Move.replace(UnitSet.of(cat2), new Vec2d(30, 20)));
        for (int t = 0; t < 20; t++) {
            hMove.step();
        }
        assertThat(leaf(hMove, cat2)).isEqualTo(UnitAi.PACKING);
        hMove.submit(PlayerSlot.ADMIN, Move.replace(UnitSet.of(cat2), new Vec2d(10, 20)));
        hMove.step();
        assertThat(leaf(hMove, cat2)).isEqualTo(UnitAi.PACKING);
        for (int t = 0; t < 300 && !leaf(hMove, cat2).equals(UnitAi.IDLE); t++) {
            hMove.step();
        }
        assertThat(leaf(hMove, cat2)).isEqualTo(UnitAi.IDLE);
        assertThat(hMove.queries().unit(cat2).x()).isLessThan(12.0);
    }

    @Test
    void stopDuringPackingAndUnpackingEndsInIdleWithoutStranding() {
        // Stop during PACKING finishes packing and goes IDLE.
        SimHarness hPack = harness();
        int catPack = spawnUnit(hPack, CATAPULT, F0, 20, 20);
        hPack.submit(PlayerSlot.ADMIN, AttackGround.replace(UnitSet.of(catPack), 45, 0, 20));
        for (int t = 0; t < 61; t++) {
            hPack.step();
        }
        hPack.submit(PlayerSlot.ADMIN, Move.replace(UnitSet.of(catPack), new Vec2d(32, 20)));
        for (int t = 0; t < 20; t++) {
            hPack.step();
        }
        assertThat(leaf(hPack, catPack)).isEqualTo(UnitAi.PACKING);
        hPack.submit(PlayerSlot.ADMIN, new Stop(UnitSet.of(catPack)));
        hPack.step();
        assertThat(leaf(hPack, catPack)).isEqualTo(UnitAi.PACKING);
        for (int t = 0; t < 50; t++) {
            hPack.step();
        }
        assertThat(leaf(hPack, catPack)).isEqualTo(UnitAi.IDLE);

        // Stop during UNPACKING aborts immediately to IDLE without requesting a shot.
        SimHarness hUnpack = harness();
        int catUnpack = spawnUnit(hUnpack, CATAPULT, F0, 20, 20);
        int foe = spawnUnit(hUnpack, INFANTRY, F1, 40, 20);
        List<ShotRequested> shots = new ArrayList<>();
        state(hUnpack.core()).bus().subscribe(ShotRequested.class, shots::add);

        hUnpack.submit(PlayerSlot.ADMIN, Attack.replace(UnitSet.of(catUnpack), foe));
        for (int t = 0; t < 20; t++) {
            hUnpack.step();
        }
        assertThat(leaf(hUnpack, catUnpack)).isEqualTo(UnitAi.UNPACKING);
        hUnpack.submit(PlayerSlot.ADMIN, new Stop(UnitSet.of(catUnpack)));
        hUnpack.step();
        assertThat(leaf(hUnpack, catUnpack)).isEqualTo(UnitAi.IDLE);
        assertThat(state(hUnpack.core()).orders().size(Handle.index(catUnpack))).isZero();
        assertThat(shots).isEmpty();
    }

    @Test
    void targetDiesDuringUnpackingTransitionsToUnpackedOrRunsQueuedOrder() {
        // Without a queued order, finishes unpacking into UNPACKED with no shot requested.
        SimHarness hSolo = harness();
        int cat = spawnUnit(hSolo, CATAPULT, F0, 20, 20);
        int foe = spawnUnit(hSolo, INFANTRY, F1, 40, 20);
        List<ShotRequested> shots = new ArrayList<>();
        state(hSolo.core()).bus().subscribe(ShotRequested.class, shots::add);

        hSolo.submit(PlayerSlot.ADMIN, Attack.replace(UnitSet.of(cat), foe));
        for (int t = 0; t < 20; t++) {
            hSolo.step();
        }
        assertThat(leaf(hSolo, cat)).isEqualTo(UnitAi.UNPACKING);
        hSolo.submit(PlayerSlot.ADMIN, new DeleteUnits(UnitSet.of(foe)));
        for (int t = 0; t < 45; t++) {
            hSolo.step();
        }
        assertThat(leaf(hSolo, cat)).isEqualTo(UnitAi.UNPACKED);
        assertThat(shots).isEmpty();

        // With a queued MOVE behind the dead target, finishes unpacking, packs, and walks.
        SimHarness hQueued = harness();
        int catQ = spawnUnit(hQueued, CATAPULT, F0, 20, 20);
        int foeQ = spawnUnit(hQueued, INFANTRY, F1, 40, 20);
        hQueued.submit(PlayerSlot.ADMIN, Attack.replace(UnitSet.of(catQ), foeQ));
        hQueued.submit(PlayerSlot.ADMIN, new Move(UnitSet.of(catQ), new Vec2d(10, 20), QueueMode.QUEUE, 0));
        for (int t = 0; t < 20; t++) {
            hQueued.step();
        }
        hQueued.submit(PlayerSlot.ADMIN, new DeleteUnits(UnitSet.of(foeQ)));
        for (int t = 0; t < 350 && !leaf(hQueued, catQ).equals(UnitAi.IDLE); t++) {
            hQueued.step();
        }
        assertThat(leaf(hQueued, catQ)).isEqualTo(UnitAi.IDLE);
        assertThat(hQueued.queries().unit(catQ).x()).isLessThan(12.0);
    }

    @Test
    void queuedOrderAfterKillPacksAndWalks() {
        SimHarness h = harness();
        int cat = spawnUnit(h, CATAPULT, F0, 20, 20);
        int foe = spawnUnit(h, INFANTRY, F1, 40, 20);

        h.submit(PlayerSlot.ADMIN, Attack.replace(UnitSet.of(cat), foe));
        h.submit(PlayerSlot.ADMIN, new Move(UnitSet.of(cat), new Vec2d(10, 20), QueueMode.QUEUE, 0));

        boolean sawPacking = false;
        for (int t = 0; t < 500; t++) {
            h.step();
            if (leaf(h, cat).equals(UnitAi.PACKING)) {
                sawPacking = true;
            }
            if (!h.queries().isAlive(foe) && leaf(h, cat).equals(UnitAi.IDLE)) {
                break;
            }
        }
        assertThat(h.queries().isAlive(foe)).isFalse();
        assertThat(sawPacking).isTrue();
        assertThat(leaf(h, cat)).isEqualTo(UnitAi.IDLE);
        assertThat(h.queries().unit(cat).x()).isLessThan(12.0);
    }

    @Test
    void findNextAndAutoAcquireWhileDeployedStayDeployedForInRangeTargets() {
        // findNext while deployed: foe1 dies while foe2 is in range -> stays deployed and hits foe2.
        SimHarness hFind = harness();
        int cat = spawnUnit(hFind, CATAPULT, F0, 20, 20);
        int foe1 = spawnUnit(hFind, INFANTRY, F1, 40, 20);
        int foe2 = spawnUnit(hFind, INFANTRY, F1, 45, 25);

        hFind.submit(PlayerSlot.ADMIN, Attack.replace(UnitSet.of(cat), foe1));
        for (int t = 0; t < 61; t++) {
            hFind.step();
        }
        assertThat(leaf(hFind, cat)).isEqualTo(UnitAi.ATTACKING);

        // Remove foe1 so ATTACKING triggers findNext onto foe2.
        hFind.submit(PlayerSlot.ADMIN, new DeleteUnits(UnitSet.of(foe1)));
        for (int t = 0; t < 60; t++) {
            hFind.step();
            assertThat(leaf(hFind, cat)).isNotEqualTo(UnitAi.PACKING);
            assertThat(leaf(hFind, cat)).isNotEqualTo(UnitAi.UNPACKING);
        }
        assertThat(hFind.queries().hitPoints(foe2)).isLessThan(hFind.queries().maxHitPoints(foe2));

        // Auto-acquire while UNPACKED: acquires in-range enemy directly into ATTACKING without UNPACKING.
        SimHarness hAuto = harness();
        int catAuto = spawnUnit(hAuto, CATAPULT, F0, 20, 20);
        hAuto.submit(PlayerSlot.ADMIN, AttackGround.replace(UnitSet.of(catAuto), 45, 0, 20));
        for (int t = 0; t < 61; t++) {
            hAuto.step();
        }
        hAuto.submit(PlayerSlot.ADMIN, new Stop(UnitSet.of(catAuto)));
        hAuto.step();
        assertThat(leaf(hAuto, catAuto)).isEqualTo(UnitAi.UNPACKED);

        int foeAuto = spawnUnit(hAuto, INFANTRY, F1, 40, 20);
        boolean enteredUnpacking = false;
        for (int t = 0; t < 80; t++) {
            hAuto.step();
            if (leaf(hAuto, catAuto).equals(UnitAi.UNPACKING)) {
                enteredUnpacking = true;
            }
        }
        assertThat(enteredUnpacking).isFalse();
        assertThat(hAuto.queries().hitPoints(foeAuto))
                .isLessThan(hAuto.queries().maxHitPoints(foeAuto));
    }

    @Test
    void idleCatapultAutoEngagesOnlyWithinRangeAndMinRangeAndUnpacksInPlace() {
        // Packed idle catapult ignores enemy beyond range 40 (even within vision 44) and enemy inside minRange 8.
        SimHarness hPackedIgnore = harness();
        int catPacked = spawnUnit(hPackedIgnore, CATAPULT, F0, 20, 20);
        spawnUnit(hPackedIgnore, INFANTRY, F1, 62, 20); // gap ~40.7 > 40, < vision 44
        spawnUnit(hPackedIgnore, INFANTRY, F1, 25, 20); // gap ~3.7 < minRange 8
        List<ShotRequested> packedShots = new ArrayList<>();
        state(hPackedIgnore.core()).bus().subscribe(ShotRequested.class, packedShots::add);

        for (int t = 0; t < 30; t++) {
            hPackedIgnore.step();
            assertThat(leaf(hPackedIgnore, catPacked)).isEqualTo(UnitAi.IDLE);
        }
        // the enemy beside it may nudge it apart (separation), but it never walks to a target
        assertThat(hPackedIgnore.queries().unit(catPacked).x()).isBetween(19.0, 21.0);
        assertThat(packedShots).isEmpty();

        // Unpacked idle catapult likewise ignores out-of-range (42) and too-close (5) enemies.
        SimHarness hUnpackedIgnore = harness();
        int catUnpacked = spawnUnit(hUnpackedIgnore, CATAPULT, F0, 20, 20);
        hUnpackedIgnore.submit(PlayerSlot.ADMIN, AttackGround.replace(UnitSet.of(catUnpacked), 45, 0, 20));
        for (int t = 0; t < 61; t++) {
            hUnpackedIgnore.step();
        }
        hUnpackedIgnore.submit(PlayerSlot.ADMIN, new Stop(UnitSet.of(catUnpacked)));
        hUnpackedIgnore.step();
        assertThat(leaf(hUnpackedIgnore, catUnpacked)).isEqualTo(UnitAi.UNPACKED);

        spawnUnit(hUnpackedIgnore, INFANTRY, F1, 62, 20);
        spawnUnit(hUnpackedIgnore, INFANTRY, F1, 25, 20);
        List<ShotRequested> unpackedShots = new ArrayList<>();
        state(hUnpackedIgnore.core()).bus().subscribe(ShotRequested.class, unpackedShots::add);
        for (int t = 0; t < 30; t++) {
            hUnpackedIgnore.step();
            assertThat(leaf(hUnpackedIgnore, catUnpacked)).isEqualTo(UnitAi.UNPACKED);
        }
        assertThat(unpackedShots).isEmpty();

        // Packed idle catapult with enemy in [minRange, range] unpacks in place and fires.
        SimHarness hAcquire = harness();
        int catAcquire = spawnUnit(hAcquire, CATAPULT, F0, 20, 20);
        int validFoe = spawnUnit(hAcquire, INFANTRY, F1, 55, 20); // gap ~33.7: inside [minRange, range - margin]
        for (int t = 0; t < 15; t++) {
            hAcquire.step();
            if (leaf(hAcquire, catAcquire).equals(UnitAi.UNPACKING)) {
                break;
            }
        }
        assertThat(leaf(hAcquire, catAcquire)).isEqualTo(UnitAi.UNPACKING);
        assertThat(hAcquire.queries().unit(catAcquire).x()).isEqualTo(20.0);
        assertThat(hAcquire.queries().unit(catAcquire).z()).isEqualTo(20.0);

        List<ShotRequested> acquired = new ArrayList<>();
        state(hAcquire.core()).bus().subscribe(ShotRequested.class, acquired::add);
        stepShots(hAcquire, 100);
        assertThat(acquired).isNotEmpty(); // the foe walks on, so a hit is not certain; the fire is
        assertThat(acquired.get(0).target()).isEqualTo(validFoe);
    }

    private static List<int[]> recordShots(SimHarness h) {
        List<int[]> shots = new ArrayList<>(); // {tick, cellX}
        state(h.core())
                .bus()
                .subscribe(
                        ShotRequested.class,
                        m -> shots.add(new int[] {(int) state(h.core()).tick(), m.cellX()}));
        return shots;
    }

    private static MatchCore roundTrip(SimHarness h) {
        var json = MatchSnapshotCodec.encode(JsonOps.INSTANCE, h.core().snapshot());
        var decoded = MatchSnapshotCodec.decode(new Dynamic<>(JsonOps.INSTANCE, json), Migrations.production())
                .getOrThrow();
        return MatchCore.restore(decoded, TemplateSet.builtin(), CorePorts.of(() -> 0L));
    }

    @Test
    void chainedGroundOrdersNeverFireFasterThanTheRepeat() {
        SimHarness h = harness();
        int cat = spawnUnit(h, CATAPULT, F0, 20, 20);
        List<int[]> shots = recordShots(h);
        h.submit(PlayerSlot.ADMIN, AttackGround.replace(UnitSet.of(cat), 45, 0, 20));
        h.submit(PlayerSlot.ADMIN, new AttackGround(UnitSet.of(cat), 46, 0, 20, QueueMode.QUEUE));
        h.submit(PlayerSlot.ADMIN, new AttackGround(UnitSet.of(cat), 47, 0, 20, QueueMode.QUEUE));
        h.submit(PlayerSlot.ADMIN, new AttackGround(UnitSet.of(cat), 48, 0, 20, QueueMode.QUEUE));
        for (int t = 0; t < 400; t++) {
            h.step();
        }
        assertThat(shots.stream().limit(4).map(s -> s[1]).toList()).containsExactly(45, 46, 47, 48);
        for (int k = 1; k < shots.size(); k++) {
            assertThat(shots.get(k)[0] - shots.get(k - 1)[0]).isGreaterThanOrEqualTo(60);
        }
    }

    @Test
    void groundOrderPushedInFrontIsOneVolleyThenTheOldCellResumes() {
        SimHarness h = harness();
        int cat = spawnUnit(h, CATAPULT, F0, 20, 20);
        List<int[]> shots = recordShots(h);
        h.submit(PlayerSlot.ADMIN, AttackGround.replace(UnitSet.of(cat), 45, 0, 20));
        for (int t = 0; t < 130; t++) {
            h.step();
        }
        int before = shots.size();
        assertThat(before).isGreaterThanOrEqualTo(1);
        h.submit(PlayerSlot.ADMIN, new AttackGround(UnitSet.of(cat), 47, 0, 20, QueueMode.PUSH_FRONT));
        for (int t = 0; t < 250; t++) {
            h.step();
        }
        List<int[]> after = shots.subList(before, shots.size());
        assertThat(after).hasSizeGreaterThanOrEqualTo(3);
        assertThat(after.get(0)[1]).isEqualTo(47);
        assertThat(after.get(1)[1]).isEqualTo(45);
        assertThat(after.get(2)[1]).isEqualTo(45);
        for (int k = 1; k < shots.size(); k++) {
            assertThat(shots.get(k)[0] - shots.get(k - 1)[0]).isGreaterThanOrEqualTo(60);
        }
    }

    @Test
    void groundCellSurvivesSnapshotWhileApproachingAndWhileFiring() {
        for (int[] setup : new int[][] {{90, 5}, {45, 150}}) { // out of range (walking) / in range (firing)
            SimHarness h = harness();
            int cat = spawnUnit(h, CATAPULT, F0, 20, 20);
            h.submit(PlayerSlot.ADMIN, AttackGround.replace(UnitSet.of(cat), setup[0], 0, 20));
            h.submit(PlayerSlot.ADMIN, new AttackGround(UnitSet.of(cat), 46, 0, 20, QueueMode.QUEUE));
            for (int t = 0; t < setup[1]; t++) {
                h.step();
            }
            MatchCore restored = roundTrip(h);
            assertThat(restored.stateHash()).isEqualTo(h.core().stateHash());
            var anchor = state(restored).orders().anchor(Handle.index(cat), 0);
            assertThat((int) Math.floor(anchor.x())).isGreaterThanOrEqualTo(40);
            for (int t = 0; t < 200; t++) {
                h.step();
                restored.step(TickInputs.empty(restored.queries().tick() + 1));
                assertThat(restored.stateHash()).isEqualTo(h.core().stateHash());
            }
        }
    }
}
