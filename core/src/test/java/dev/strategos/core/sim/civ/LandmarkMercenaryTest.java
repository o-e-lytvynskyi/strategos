package dev.strategos.core.sim.civ;

import dev.strategos.core.shared.Victory;
import static org.assertj.core.api.Assertions.assertThat;

import com.mojang.serialization.Dynamic;
import com.mojang.serialization.JsonOps;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.Attack;
import dev.strategos.core.protocol.CancelTrain;
import dev.strategos.core.protocol.Command;
import dev.strategos.core.protocol.Demolish;
import dev.strategos.core.protocol.Grant;
import dev.strategos.core.protocol.PlaceBuilding;
import dev.strategos.core.protocol.QueueMode;
import dev.strategos.core.protocol.RejectReason;
import dev.strategos.core.protocol.Research;
import dev.strategos.core.protocol.SetAi;
import dev.strategos.core.protocol.SpawnBuilding;
import dev.strategos.core.protocol.SpawnUnits;
import dev.strategos.core.protocol.Train;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.shared.CivId;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.TechId;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.sim.CommandResult;
import dev.strategos.core.sim.KernelAccess;
import dev.strategos.core.sim.MatchRules;
import dev.strategos.core.sim.PlayRules;
import dev.strategos.core.sim.TechResearched;
import dev.strategos.core.sim.UnitCreated;
import dev.strategos.core.sim.econ.EconomyRules;
import dev.strategos.core.sim.nav.PageCoord;
import dev.strategos.core.sim.persist.MatchSnapshotCodec;
import dev.strategos.core.sim.persist.Migrations;
import dev.strategos.core.testkit.ProbeCiv;
import dev.strategos.core.testkit.SimHarness;
import dev.strategos.core.testkit.VoxelFixtures;
import dev.strategos.core.testkit.VoxelWorld;
import java.util.List;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

class LandmarkMercenaryTest {
    private static final FactionSlot PROBE = new FactionSlot(0);
    private static final FactionSlot ENEMY = new FactionSlot(1);
    private static final PlayerSlot PLAYER = new PlayerSlot(0);
    private static final TemplateId BARRACKS = new TemplateId("strategos:building/probe_barracks");
    private static final TemplateId INFANTRY = new TemplateId("strategos:unit/probe_infantry");
    private static final TemplateId MERCENARY = new TemplateId("strategos:unit/horseman");
    private static final TechId TOWN = new TechId("strategos:phase_town");

    private final VoxelWorld world = VoxelFixtures.flat(64, 64, 32, 1);

    private SimHarness match(int populationMax) {
        EconomyRules resources = ProbeCiv.withPremium(EconomyRules.DEFAULTS);
        MatchRules rules = MatchRules.DEFAULTS
                .withPlay(new PlayRules(Victory.NONE, true, true, false))
                .withEconomy(new EconomyRules(resources.resources(), populationMax));
        SimHarness h = SimHarness.builder()
                .templates(ProbeCiv.signatureSet())
                .rules(rules)
                .civs(List.of(ProbeCiv.SIGNATURE, CivId.DEFAULT))
                .size(64, 64)
                .yBand(0, 31, 1)
                .factions(2)
                .build();
        h.publishAll(world);
        h.submit(PlayerSlot.ADMIN, new SpawnBuilding(CivScene.CENTRE, PROBE, 12, 12, 0));
        h.submit(PlayerSlot.ADMIN, new SpawnBuilding(CivScene.CENTRE, ENEMY, 48, 48, 0));
        for (String resource : List.of("food", "wood", "stone", "iron")) {
            h.submit(PlayerSlot.ADMIN, new Grant(PROBE, resource, 2_000));
        }
        h.step();
        return h;
    }

    @Test
    void landmarkCompletesPhaseOnceAndLosingItDoesNotRevokeProgress() {
        SimHarness h = match(60);
        int centre = CivScene.building(h, 0, CivScene.CENTRE, 12, 12);
        var before = h.queries().treasury(PROBE);
        assertThat(send(h, new Research(centre, TOWN)).firstReason()).isEqualTo(RejectReason.UNSUPPORTED);
        assertThat(h.queries().treasury(PROBE)).isEqualTo(before);
        assertThat(h.queries().phase(PROBE)).isZero();

        int landmark = buildLandmark(h, 23, 12);
        assertThat(h.events(TechResearched.class)).containsExactly(new TechResearched(PROBE, TOWN));
        var state = KernelAccess.state(h.core());
        long reached = state.matchStats().phaseTick(0, 1);
        assertThat(reached).isPositive();
        assertThat(new dev.strategos.core.sim.MatchFactionView(state, 0).reached("town"))
                .isTrue();
        assertThat(h.queries().phase(ENEMY)).isZero();
        assertThat(h.queries().researched(PROBE)).contains(TOWN);
        assertThat(send(h, new Demolish(landmark)).accepted()).isEqualTo(1);
        assertThat(h.queries().buildings()).noneMatch(building -> building.handle() == landmark);
        assertThat(h.queries().phase(PROBE)).isEqualTo(1);
        buildLandmark(h, 12, 23);
        assertThat(h.events(TechResearched.class)).hasSize(1);
        assertThat(state.matchStats().phaseTick(0, 1)).isEqualTo(reached);
        assertThat(restore(h).stateHash()).isEqualTo(h.stateHash());
        assertReplays(h);
    }

    @Test
    void hostileKillPaysOnceAndTheHiringContractSurvivesRestore() {
        SimHarness h = match(60);
        int barracks = buildLandmark(h, 23, 12);
        int centre = CivScene.building(h, 0, CivScene.CENTRE, 12, 12);
        assertThat(send(h, new Train(centre, MERCENARY)).firstReason()).isEqualTo(RejectReason.UNSUPPORTED);
        assertThat(send(h, new Train(barracks, MERCENARY)).firstReason()).isEqualTo(RejectReason.NOT_ENOUGH_RESOURCES);

        int[] attackers = spawn(h, INFANTRY, PROBE, new Vec2d(30, 20), 8);
        int victim = spawn(h, TemplateSet.WORKER, ENEMY, new Vec2d(34, 20), 1)[0];
        assertThat(send(h, new Attack(UnitSet.of(attackers), victim, QueueMode.REPLACE, false))
                        .accepted())
                .isPositive();
        assertThat(h.runUntil(() -> h.queries().unit(victim) == null, 1_000)).isTrue();
        h.runTicks(20);
        assertThat(stock(h)).isEqualTo(5_000);

        assertThat(send(h, new Train(barracks, MERCENARY)).accepted()).isEqualTo(1);
        assertThat(stock(h)).isZero();
        assertThat(send(h, new CancelTrain(barracks, 0)).accepted()).isEqualTo(1);
        assertThat(stock(h)).isEqualTo(5_000);
        assertThat(send(h, new Train(barracks, MERCENARY)).accepted()).isEqualTo(1);
        SimHarness restored = restore(h);
        assertThat(restored.stateHash()).isEqualTo(h.stateHash());

        h.runTicks(25);
        restored.runTicks(25);
        assertThat(hired(h)).isTrue();
        assertThat(restored.stateHash()).isEqualTo(h.stateHash());
        assertReplays(h);
    }

    @Test
    void popCapRefusalKeepsThePremiumStock() {
        SimHarness h = match(1);
        int barracks = buildLandmark(h, 23, 12);
        spawn(h, TemplateSet.WORKER, PROBE, new Vec2d(11, 24), 1);
        h.submit(PlayerSlot.ADMIN, new Grant(PROBE, ProbeCiv.PREMIUM, 5));
        h.step();
        assertThat(send(h, new Train(barracks, MERCENARY)).firstReason()).isEqualTo(RejectReason.UNIT_CAP);
        assertThat(stock(h)).isEqualTo(5_000);
    }

    @Test
    void aiPlacesItsLandmarkAndSpendsOnlyPremiumStockOnTheHire() {
        SimHarness h = match(60);
        spawn(h, TemplateSet.WORKER, PROBE, new Vec2d(12, 24), 3);
        h.submit(PlayerSlot.ADMIN, new Grant(PROBE, ProbeCiv.PREMIUM, 5));
        h.submit(PlayerSlot.ADMIN, new SetAi(PROBE, "signature", """
            {"maxWorkers":0,"ratio":{},"build":[{"phase":"town"}],"housingMargin":0,
             "soldierQueue":0,"attack":{"first":100000,"every":100000,"min":4,"muster":24,"announce":30}}
            """));
        assertThat(h.runUntil(() -> h.queries().phase(PROBE) >= 1 && hired(h), 2_400))
                .isTrue();
        assertThat(stock(h)).isZero();
        assertThat(h.events(TechResearched.class)).contains(new TechResearched(PROBE, TOWN));
        assertReplays(h);
    }

    private static int buildLandmark(SimHarness h, int x, int z) {
        var result = send(h, new PlaceBuilding(BARRACKS, x, z, 0, UnitSet.of(), QueueMode.REPLACE));
        assertThat(result.firstReason()).isNull();
        assertThat(h.runUntil(
                        () -> h.queries().buildings().stream()
                                .anyMatch(b -> b.faction() == 0
                                        && b.template().equals(BARRACKS)
                                        && b.state() == dev.strategos.core.sim.build.BuildingStore.COMPLETE),
                        1_400))
                .isTrue();
        assertThat(h.queries().phase(PROBE)).isEqualTo(1);
        return CivScene.building(h, 0, BARRACKS, x, z);
    }

    private static CommandResult send(SimHarness h, Command command) {
        h.submit(PLAYER, command);
        h.step();
        return h.results().getLast();
    }

    private static int[] spawn(SimHarness h, TemplateId template, FactionSlot owner, Vec2d at, int count) {
        h.submit(PlayerSlot.ADMIN, new SpawnUnits(template, owner, at, count, 1.5));
        return h.step().events().stream()
                .filter(UnitCreated.class::isInstance)
                .mapToInt(event -> ((UnitCreated) event).handle())
                .toArray();
    }

    private static long stock(SimHarness h) {
        int index = h.queries().config().rules().economy().indexOf(ProbeCiv.PREMIUM);
        return h.queries().treasury(PROBE).stock().get(index);
    }

    private static boolean hired(SimHarness h) {
        for (int handle : h.queries().unitHandlesOf(PROBE)) {
            var unit = h.queries().unit(handle);
            if (unit != null && unit.template().equals(MERCENARY)) {
                return true;
            }
        }
        return false;
    }

    private SimHarness restore(SimHarness h) {
        var snapshot = MatchSnapshotCodec.decode(
                        new Dynamic<>(
                                JsonOps.INSTANCE,
                                MatchSnapshotCodec.encode(
                                        JsonOps.INSTANCE, h.core().snapshot())),
                        Migrations.production())
                .getOrThrow();
        var slices = new TreeMap<Long, byte[]>();
        for (var page : snapshot.pages()) {
            slices.put(
                    page.slice(), world.slice(new PageCoord(page.x(), page.z())).encode());
        }
        return SimHarness.restore(snapshot, KernelAccess.state(h.core()).templates(), slices::get);
    }

    private static void assertReplays(SimHarness h) {
        var replay = h.replay();
        assertThat(replay.matches()).isTrue();
        assertThat(replay.finalHash()).isEqualTo(h.stateHash());
    }
}
