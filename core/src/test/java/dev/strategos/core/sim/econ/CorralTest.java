package dev.strategos.core.sim.econ;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.gson.JsonObject;
import com.mojang.serialization.Dynamic;
import com.mojang.serialization.JsonOps;
import dev.strategos.core.protocol.Attack;
import dev.strategos.core.protocol.Gather;
import dev.strategos.core.protocol.Grant;
import dev.strategos.core.protocol.RejectReason;
import dev.strategos.core.protocol.SetRally;
import dev.strategos.core.protocol.SpawnBuilding;
import dev.strategos.core.protocol.Train;
import dev.strategos.core.protocol.TrainBatch;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.sim.KernelAccess;
import dev.strategos.core.sim.MatchBounds;
import dev.strategos.core.sim.MatchState;
import dev.strategos.core.sim.UnitCreated;
import dev.strategos.core.sim.nav.MaterialKind;
import dev.strategos.core.sim.order.OrderKind;
import dev.strategos.core.sim.persist.MatchSnapshotCodec;
import dev.strategos.core.sim.persist.Migrations;
import dev.strategos.core.sim.prod.Production;
import dev.strategos.core.sim.space.ChunkMask;
import dev.strategos.core.testkit.SimHarness;
import dev.strategos.core.testkit.VoxelFixtures;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * ECO-12 in L1: a corral trains sheep and pigs for the data's cost and time, as Gaia's animals with the template's
 * meat, in their trainer's herd and for no population (1); only the herd's owner slaughters and gathers a live one,
 * a horseman among them, and a carcass is open to all (2); a herd row goes with its animal, and the store saves,
 * restores and hashes only once it holds one (3); an animal steps out and is rallied inside the match (4).
 */
class CorralTest {
    private static final TemplateId CORRAL = new TemplateId("strategos:building/corral");
    private static final TemplateId SHEEP = new TemplateId("strategos:unit/sheep");
    private static final TemplateId PIG = new TemplateId("strategos:unit/pig");
    private static final TemplateId HORSEMAN = new TemplateId("strategos:unit/horseman");
    private static final PlayerSlot P1 = new PlayerSlot(1);

    private static EconScene scene() {
        EconScene e = EconScene.flat(64, 64).build();
        e.civicCentre(0, 30, 30);
        e.h.submit(PlayerSlot.ADMIN, new Grant(new FactionSlot(0), "food", 1_000));
        e.h.step();
        return e;
    }

    /** Steps up to {@code limit} ticks until a Gaia animal is created; its handle, or 0. */
    private static int stepToAnimal(EconScene e, int limit) {
        for (int t = 0; t < limit; t++) {
            for (var ev : e.h.step().events()) {
                if (ev instanceof UnitCreated c && c.faction().value() == e.s.gaia()) {
                    return c.handle();
                }
            }
        }
        return 0;
    }

    private int trained(EconScene e, TemplateId template, int corral) {
        e.h.submit(EconScene.P0, new Train(corral, template));
        e.h.step();
        return stepToAnimal(e, 400);
    }

    @Test
    void trainingAnAnimalFollowsTheDataAndNeedsNoPopulation() {
        EconScene e = scene();
        int corral = e.building(CORRAL, 0, 12, 12);
        // push the faction over its cap: a worker would wait, an animal takes no room
        e.s.population().add(0, 500);
        int used = e.s.population().used(0);
        long food = e.s.treasury().stock(0, EconScene.FOOD);

        e.h.submit(EconScene.P0, new Train(corral, SHEEP));
        e.h.step();
        assertThat(e.s.treasury().stock(0, EconScene.FOOD))
                .as("a sheep costs 50 food")
                .isEqualTo(food - Amount.of(50));
        int made = 0;
        int ticks = 0;
        while (made == 0 && ticks < 400) {
            made = stepToAnimal(e, 1);
            ticks++;
        }
        assertThat(made).as("a sheep stepped out").isNotZero();
        assertThat(ticks).as("in its 10 seconds").isBetween(195, 205);
        int i = Handle.index(made);
        assertThat(e.s.identity().faction(i)).as("Gaia's").isEqualTo(e.s.gaia());
        assertThat(e.s.play().herds().owner(made)).as("its herd").isEqualTo(0);
        int node = Livestock.nodeOf(e.s, made);
        assertThat(node).as("its meat").isNotZero();
        assertThat(e.s.nodes().kind(node)).isEqualTo(MaterialKind.CARCASS);
        assertThat(e.s.nodes().amount(node)).isEqualTo(Amount.of(100));
        assertThat(e.s.population().used(0)).as("no population").isEqualTo(used);

        food = e.s.treasury().stock(0, EconScene.FOOD);
        e.h.submit(EconScene.P0, new Train(corral, PIG));
        e.h.step();
        assertThat(e.s.treasury().stock(0, EconScene.FOOD))
                .as("a pig costs 75 food")
                .isEqualTo(food - Amount.of(75));
        int pig = stepToAnimal(e, 400);
        assertThat(pig).isNotZero();
        assertThat(e.s.nodes().amount(Livestock.nodeOf(e.s, pig))).isEqualTo(Amount.of(150));
        assertThat(e.s.play().herds().owner(pig)).isEqualTo(0);
        assertThat(e.s.play().herds().count()).isEqualTo(2);
    }

    @Test
    void theHerdOwnersWorkersSlaughterAndGatherItToTheDataAndNoOtherDoes() {
        EconScene e = scene();
        int corral = e.building(CORRAL, 0, 12, 12);
        int sheep = trained(e, SHEEP, corral);
        int node = Livestock.nodeOf(e.s, sheep);
        int[] rivals = e.workers(1, new Vec2d(20.5, 20.5), 2, 1);
        e.h.submit(P1, Attack.replace(UnitSet.of(rivals), sheep));
        e.h.step();
        assertThat(e.h.results().getLast().firstReason())
                .as("another faction's workers cannot slaughter it")
                .isEqualTo(RejectReason.UNSUPPORTED);
        assertThat(e.s.orders().size(e.index(rivals[0]))).isZero();
        int x = (int) Math.floor(e.s.motion().x(Handle.index(sheep)));
        int z = (int) Math.floor(e.s.motion().z(Handle.index(sheep)));
        e.h.submit(P1, Gather.replace(UnitSet.of(rivals), x, e.s.nodes().baseY(node), z));
        e.h.step();
        assertThat(e.h.results().getLast().firstReason()).as("nor gather it").isEqualTo(RejectReason.UNSUPPORTED);
        assertThat(e.s.orders().size(e.index(rivals[0]))).isZero();

        int[] workers = e.workers(0, new Vec2d(20.5, 20.5), 2, 1);
        e.h.submit(EconScene.P0, Attack.replace(UnitSet.of(workers), sheep));
        e.h.step();
        assertThat(e.s.orders().kind(e.index(workers[0]))).isEqualTo(OrderKind.GATHER);
        for (int t = 0; t < 6_000 && !e.s.nodes().exhausted(node); t++) {
            e.h.step();
        }
        assertThat(e.s.entities().isAlive(sheep)).as("slaughtered").isFalse();
        assertThat(e.s.play().herds().owner(sheep)).as("its row went with it").isEqualTo(HerdStore.NONE);
        assertThat(e.s.play().herds().empty()).isTrue();
        assertThat(e.s.nodes().exhausted(node)).isTrue();
        for (int k = 0; k < 600; k++) {
            e.h.step();
        }
        long carried = 0;
        for (int w : workers) {
            carried += e.s.carry().resource(e.index(w)) == EconScene.FOOD
                    ? e.s.carry().amount(e.index(w))
                    : 0;
        }
        assertThat(e.gathered(0, EconScene.FOOD) + carried)
                .as("the template's meat")
                .isEqualTo(Amount.of(100));
    }

    @Test
    void aCarcassIsOpenToEveryFactionOnceTheAnimalIsDead() {
        EconScene e = scene();
        int corral = e.building(CORRAL, 0, 12, 12);
        int sheep = trained(e, SHEEP, corral);
        int node = Livestock.nodeOf(e.s, sheep);
        int[] soldier = e.units(dev.strategos.core.content.TemplateSet.INFANTRY, 1, new Vec2d(16.5, 16.5), 1, 0);
        e.h.submit(P1, Attack.replace(UnitSet.of(soldier), sheep));
        e.h.step();
        assertThat(e.s.orders().kind(e.index(soldier[0])))
                .as("an enemy soldier may still attack a live animal")
                .isEqualTo(OrderKind.ATTACK);
        for (int t = 0; t < 600 && e.s.entities().isAlive(sheep); t++) {
            e.h.step();
        }
        assertThat(e.s.entities().isAlive(sheep)).isFalse();
        int[] rivals = e.workers(1, new Vec2d(16.5, 18.5), 1, 0);
        int x = (int) Math.floor(e.s.nodes().anchorX(node));
        int z = (int) Math.floor(e.s.nodes().anchorZ(node));
        e.h.submit(P1, Gather.replace(UnitSet.of(rivals), x, e.s.nodes().baseY(node), z));
        e.h.step();
        assertThat(e.h.results().getLast().firstReason())
                .as("a carcass is anyone's")
                .isNull();
        assertThat(e.s.orders().kind(e.index(rivals[0]))).isEqualTo(OrderKind.GATHER);
    }

    @Test
    void aHorsemanOfTheHerdOwnerSlaughtersAndGathersItAnotherFactionsOnlyAttacks() {
        EconScene e = scene();
        int corral = e.building(CORRAL, 0, 12, 12);
        int sheep = trained(e, SHEEP, corral);
        int node = Livestock.nodeOf(e.s, sheep);
        int[] enemy = e.units(HORSEMAN, 1, new Vec2d(18.5, 18.5), 1, 0);
        e.h.submit(P1, Attack.replace(UnitSet.of(enemy), sheep));
        e.h.step();
        assertThat(e.s.orders().kind(e.index(enemy[0])))
                .as("the enemy's rider attacks it as any animal")
                .isEqualTo(OrderKind.ATTACK);
        e.h.submit(P1, new dev.strategos.core.protocol.Stop(UnitSet.of(enemy)));
        e.h.step();

        int[] rider = e.units(HORSEMAN, 0, new Vec2d(20.5, 20.5), 1, 0);
        e.h.submit(EconScene.P0, Attack.replace(UnitSet.of(rider), sheep));
        e.h.step();
        assertThat(e.s.orders().kind(e.index(rider[0])))
                .as("its own rider gathers it: slaughter first")
                .isEqualTo(OrderKind.GATHER);
        for (int t = 0; t < 6_000 && !e.s.nodes().exhausted(node); t++) {
            e.h.step();
        }
        assertThat(e.s.entities().isAlive(sheep)).isFalse();
        assertThat(e.s.play().herds().empty()).isTrue();
        assertThat(e.s.nodes().exhausted(node)).as("gathered to the last").isTrue();
        for (int k = 0; k < 600; k++) {
            e.h.step();
        }
        long carried = e.s.carry().resource(e.index(rider[0])) == EconScene.FOOD
                ? e.s.carry().amount(e.index(rider[0]))
                : 0;
        assertThat(e.gathered(0, EconScene.FOOD) + carried).isEqualTo(Amount.of(100));
    }

    @Test
    void aCorralWhoseDoorLiesOutsideTheMatchAreaSpawnsItsAnimalsInsideIt() {
        // an open-world area of 4 x 4 chunks without chunk (1, 0): the corral stands in chunks (0, 1) and (1, 1), its
        // door cell
        // in the missing one, where the ground is published all the same
        MatchBounds bounds = new MatchBounds(64, 64, 0, 16, 1.0, ChunkMask.of(4, 4, (cx, cz) -> !(cx == 1 && cz == 0)));
        SimHarness h = SimHarness.builder().bounds(bounds).build();
        h.publishAll(VoxelFixtures.flat(64, 64, 16, 1));
        h.step();
        MatchState s = KernelAccess.state(h.core());
        h.submit(PlayerSlot.ADMIN, new SpawnBuilding(CORRAL, new FactionSlot(0), 13, 16, 0));
        h.submit(PlayerSlot.ADMIN, new Grant(new FactionSlot(0), "food", 500));
        h.step();
        int corral = s.buildings().handles()[0];
        int[] door = Production.door(s, corral);
        assertThat(door).as("a door cell").isNotNull();
        assertThat(bounds.contains(door[0] + 0.5, door[1] + 0.5))
                .as("the door cell (%d, %d) lies outside the area", door[0], door[1])
                .isFalse();
        h.submit(EconScene.P0, new Train(corral, SHEEP));
        int sheep = 0;
        for (int t = 0; t < 400 && sheep == 0; t++) {
            for (var ev : h.step().events()) {
                if (ev instanceof UnitCreated c && c.faction().value() == s.gaia()) {
                    sheep = c.handle();
                }
            }
        }
        assertThat(sheep).as("a sheep stepped out").isNotZero();
        int i = Handle.index(sheep);
        assertThat(bounds.contains(s.motion().x(i), s.motion().z(i)))
                .as(
                        "clamped inside the area: (%s, %s)",
                        s.motion().x(i), s.motion().z(i))
                .isTrue();
    }

    @Test
    void aTrainedAnimalIgnoresEveryRallyAndStaysAtItsMeatNode() {
        EconScene e = scene();
        int corral = e.building(CORRAL, 0, 12, 12);
        e.h.submit(EconScene.P0, new SetRally(UnitSet.of(corral), 50, 1, 50));
        e.h.step();
        int sheep = trained(e, SHEEP, corral);
        int i = Handle.index(sheep);
        assertThat(e.s.orders().size(i)).as("no order").isZero();
        double x = e.s.motion().x(i);
        double z = e.s.motion().z(i);
        for (int t = 0; t < 100; t++) {
            e.h.step();
        }
        assertThat(e.s.motion().x(i)).isEqualTo(x);
        assertThat(e.s.motion().z(i)).isEqualTo(z);
    }

    @Test
    void aBatchOfTwoSheepMakesTwoAnimalsTwoHerdRowsAndTwoNodes() {
        EconScene e = scene();
        int corral = e.building(CORRAL, 0, 12, 12);
        int nodes = e.s.nodes().count();
        e.h.submit(EconScene.P0, new TrainBatch(corral, SHEEP, 2));
        e.h.step();
        List<Integer> made = new ArrayList<>();
        for (int t = 0; t < 600; t++) {
            for (var ev : e.h.step().events()) {
                if (ev instanceof UnitCreated c && c.faction().value() == e.s.gaia()) {
                    made.add(c.handle());
                }
            }
        }
        assertThat(made).hasSize(2);
        assertThat(e.s.play().herds().count()).isEqualTo(2);
        assertThat(e.s.nodes().count()).isEqualTo(nodes + 2);
        for (int sheep : made) {
            assertThat(e.s.play().herds().owner(sheep)).isEqualTo(0);
            assertThat(Livestock.nodeOf(e.s, sheep)).isNotZero();
        }
    }

    private static SimHarness restoredOf(EconScene e) {
        JsonObject snap = MatchSnapshotCodec.encode(JsonOps.INSTANCE, e.h.core().snapshot())
                .getAsJsonObject();
        var decoded = MatchSnapshotCodec.decode(new Dynamic<>(JsonOps.INSTANCE, snap), Migrations.production())
                .getOrThrow();
        SimHarness back = SimHarness.restore(decoded, e.s.templates());
        back.publishAll(VoxelFixtures.flat(64, 64, 32, 1));
        return back;
    }

    @Test
    void theAisViewOfAHerdedAnimalsNodeAfterItDiesIsTheSameContinuousAndRestored() {
        EconScene e = scene();
        int corral = e.building(CORRAL, 0, 12, 12);
        int sheep = trained(e, SHEEP, corral);
        int node = Livestock.nodeOf(e.s, sheep);
        assertThat(e.h.core().queries().nodes().get(node - 1).herd())
                .as("viewed while alive")
                .isEqualTo(0);
        e.h.damage(new dev.strategos.core.sim.ExternalDamage(
                sheep,
                dev.strategos.core.sim.ExternalDamage.Kind.LETHAL,
                0,
                dev.strategos.core.sim.ExternalDamage.SourceKind.NONE));
        e.h.step();
        e.h.step();
        assertThat(e.s.entities().isAlive(sheep)).isFalse();
        SimHarness back = restoredOf(e);
        back.step();
        e.h.step();
        assertThat(e.h.core().queries().nodes().get(node - 1).herd())
                .as("the carcass is open to all, as viewed in a continuous run")
                .isEqualTo(HerdStore.NONE);
        assertThat(back.core().queries().nodes().get(node - 1).herd())
                .as("and as viewed after a restore")
                .isEqualTo(HerdStore.NONE);
    }

    @Test
    void theHerdStoreKeepsHandleOrderAndSavesRestoresAndHashesOnlyOnceItHoldsAnAnimal() {
        HerdStore store = new HerdStore();
        assertThat(store.mix(1234L)).as("an empty store leaves the hash alone").isEqualTo(1234L);
        assertThat(store.save()).isEqualTo(HerdStore.Saved.EMPTY);
        store.set(30, 1);
        store.set(10, 0);
        store.set(20, 1);
        assertThat(store.save().rows())
                .containsExactly(new HerdStore.Row(10, 0), new HerdStore.Row(20, 1), new HerdStore.Row(30, 1));
        assertThat(store.mix(1234L)).isNotEqualTo(1234L);
        store.remove(20);
        store.remove(99);
        assertThat(store.owner(20)).isEqualTo(HerdStore.NONE);
        assertThat(store.count()).isEqualTo(2);

        EconScene plain = scene();
        plain.h.runTicks(5);
        JsonObject withoutHerd = MatchSnapshotCodec.encode(
                        JsonOps.INSTANCE, plain.h.core().snapshot())
                .getAsJsonObject();
        assertThat(withoutHerd.getAsJsonObject("play").has("herds"))
                .as("saved only with a herd")
                .isFalse();

        EconScene e = scene();
        int corral = e.building(CORRAL, 0, 12, 12);
        long before = e.h.stateHash();
        int sheep = trained(e, SHEEP, corral);
        assertThat(e.h.stateHash()).isNotEqualTo(before);
        JsonObject snap = MatchSnapshotCodec.encode(JsonOps.INSTANCE, e.h.core().snapshot())
                .getAsJsonObject();
        assertThat(snap.getAsJsonObject("play").has("herds")).isTrue();
        var decoded = MatchSnapshotCodec.decode(new Dynamic<>(JsonOps.INSTANCE, snap), Migrations.production())
                .getOrThrow();
        SimHarness back = SimHarness.restore(decoded, e.s.templates());
        back.publishAll(VoxelFixtures.flat(64, 64, 32, 1));
        assertThat(back.stateHash()).as("restored, the same state").isEqualTo(e.h.stateHash());
        assertThat(dev.strategos.core.sim.KernelAccess.state(back.core())
                        .play()
                        .herds()
                        .owner(sheep))
                .isEqualTo(0);
    }

    @Test
    void restoreRefusesAnUnsortedRowADeadHandleANonGaiaUnitAndAnOwnerOutOfRange() {
        EconScene e = scene();
        int corral = e.building(CORRAL, 0, 12, 12);
        int a = trained(e, SHEEP, corral);
        int b = trained(e, SHEEP, corral);
        int worker = e.workers(0, new Vec2d(30.5, 40.5), 1, 0)[0];
        int first = Math.min(a, b);
        int second = Math.max(a, b);
        int factions = e.s.config().factions();
        HerdStore ok = new HerdStore();
        ok.restore(
                new HerdStore.Saved(List.of(new HerdStore.Row(first, 0), new HerdStore.Row(second, 1))),
                e.s.entities(),
                e.s.identity(),
                factions);
        assertThat(ok.count()).isEqualTo(2);
        assertRefused(e, List.of(new HerdStore.Row(second, 0), new HerdStore.Row(first, 0)), "order");
        assertRefused(e, List.of(new HerdStore.Row(first, 0), new HerdStore.Row(first, 0)), "order");
        assertRefused(e, List.of(new HerdStore.Row(12345, 0)), "alive");
        assertRefused(e, List.of(new HerdStore.Row(worker, 0)), "Gaia");
        assertRefused(e, List.of(new HerdStore.Row(first, e.s.gaia())), "faction");
        assertRefused(e, List.of(new HerdStore.Row(first, -1)), "faction");
        assertRefused(e, List.of(new HerdStore.Row(first, 99)), "faction");
    }

    private static void assertRefused(EconScene e, List<HerdStore.Row> rows, String why) {
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> new HerdStore()
                        .restore(
                                new HerdStore.Saved(rows),
                                e.s.entities(),
                                e.s.identity(),
                                e.s.config().factions()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining(why);
    }
}
