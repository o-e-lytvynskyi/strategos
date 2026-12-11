package dev.strategos.core.sim.capture;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.Garrison;
import dev.strategos.core.protocol.Grant;
import dev.strategos.core.protocol.SpawnBuilding;
import dev.strategos.core.protocol.SpawnUnits;
import dev.strategos.core.protocol.Train;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.MatchId;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.shared.Victory;
import dev.strategos.core.sim.CorePorts;
import dev.strategos.core.sim.KernelAccess;
import dev.strategos.core.sim.MatchBounds;
import dev.strategos.core.sim.MatchConfig;
import dev.strategos.core.sim.MatchCore;
import dev.strategos.core.sim.MatchRules;
import dev.strategos.core.sim.MatchState;
import dev.strategos.core.sim.PlayRules;
import dev.strategos.core.sim.SliceSource;
import dev.strategos.core.sim.UnitCreated;
import dev.strategos.core.sim.build.BuildingLife;
import dev.strategos.core.sim.build.BuildingStore;
import dev.strategos.core.sim.prod.Production;
import dev.strategos.core.testkit.SimHarness;
import dev.strategos.core.testkit.VoxelFixtures;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * TERR-04 (M14 spec §2.8): a building decayed to Gaia — its garrison out, its queue gone with the population it held
 * back, its old owner housed no more, and the points a decay passes it ending in a hand-over to Gaia.
 *
 * <p>The matches are built the way {@code SimHarness} builds a test's: two players, whose Gaia is the faction after them
 * ({@link MatchState#gaia()}); {@link #match()} makes them through a restore, so the state starts with every table that
 * is sized by the faction count as a loaded match's is.
 */
class TransferToGaiaTest {
    static final TemplateId CENTRE = new TemplateId("strategos:building/civic_centre");
    static final int FOOD = 0;

    private static SimHarness match() {
        MatchConfig small = new MatchConfig(
                new MatchId(5_000), // its own match, apart from the default ones a restore may reuse
                SimHarness.DEFAULT_SEED,
                new MatchBounds(128, 128, 0, 31, 1.0, null),
                2, // two players: Gaia is the seat after them
                MatchRules.DEFAULTS.withPlay(new PlayRules(Victory.NONE, false, true, false)),
                List.of(),
                List.of());
        SimHarness h = SimHarness.restore(
                MatchCore.create(small, TemplateSet.builtin(), CorePorts.of(() -> 0L))
                        .snapshot(),
                TemplateSet.builtin(),
                SliceSource.NONE);
        h.publishAll(VoxelFixtures.flat(128, 128, 32, 1));
        return h;
    }

    @Test
    void aCentreTurnedGaiaEjectsItsGarrisonAndKeepsNoPopulationBack() {
        SimHarness h = match();
        h.submit(PlayerSlot.ADMIN, new SpawnBuilding(CENTRE, new FactionSlot(0), 40, 40, 0));
        h.submit(PlayerSlot.ADMIN, new Grant(new FactionSlot(0), "food", 1_000));
        h.step();
        MatchState s = KernelAccess.state(h.core());
        int centre = s.buildings().handles()[0];
        int gaia = s.gaia();
        assertThat(gaia).as("the seat after the players'").isEqualTo(2);
        assertThat(s.play().capture().gaia())
                .as("its slot in the capture store")
                .isEqualTo(gaia);
        assertThat(s.play().capture().factions()).as("the players only").isEqualTo(2);
        h.submit(PlayerSlot.ADMIN, new SpawnUnits(TemplateSet.WORKER, new FactionSlot(0), new Vec2d(56, 56), 2, 1));
        int[] workers = h.step().events().stream()
                .filter(UnitCreated.class::isInstance)
                .mapToInt(e -> ((UnitCreated) e).handle())
                .toArray();
        h.submit(new PlayerSlot(0), new Garrison(UnitSet.of(workers), centre));
        h.runTicks(200);
        assertThat(s.garrison().count(centre)).as("both inside").isEqualTo(2);
        h.submit(new PlayerSlot(0), new Train(centre, TemplateSet.WORKER));
        h.step();
        assertThat(s.buildings().queues().queueSize(centre)).isEqualTo(1);
        int used0 = s.population().used(0);
        int housed0 = s.population().housing(0);

        BuildingLife.transfer(s, centre, gaia);

        assertThat(s.buildings().faction(centre)).as("Gaia's").isEqualTo(gaia);
        assertThat(s.garrison().count(centre)).as("ejected").isZero();
        assertThat(s.buildings().queues().queueSize(centre)).as("no queue").isZero();
        assertThat(s.population().used(0)).as("its reservation back").isLessThan(used0);
        assertThat(s.population().housing(0)).as("housed no more").isLessThan(housed0);
        assertThat(s.population().housing(1)).as("and nobody else houses it").isEqualTo(0);
        assertThat(s.buildings().queues().rallyKind(centre))
                .as("no rally point")
                .isEqualTo(BuildingStore.RALLY_NONE);
    }

    @Test
    void aDecayLosingPartOfAFullyHeldCentreLeavesItItsOwners() {
        SimHarness h = match();
        h.submit(PlayerSlot.ADMIN, new SpawnBuilding(CENTRE, new FactionSlot(0), 40, 40, 0));
        h.step();
        MatchState s = KernelAccess.state(h.core());
        int centre = s.buildings().handles()[0];
        CaptureStore store = s.play().capture();
        h.runTicks(2); // the instant placement lands and the centre stands complete
        long total = CaptureSystem.total(s, centre);
        assertThat(total).as("capturable").isPositive();

        // a decay hands Gaia part of every point; nothing captures the centre, so its owner recovers them
        store.addPoints(centre, store.gaia(), total / 4, 0, total);
        assertThat(store.points(centre))
                .as("an entry opened with its owner holding all, less Gaia's share")
                .containsExactly(total - total / 4, 0, total / 4);
        int owns = 0;
        for (int t = 0; t < CaptureSystem.SECOND * 4; t++) { // its own seconds pass
            h.step();
            owns += s.buildings().faction(centre) == 0 ? 1 : 0;
        }

        assertThat(owns).as("every tick of the four seconds").isEqualTo(CaptureSystem.SECOND * 4);
        long[] after = store.points(centre);
        long gaiaLeft = after == null || after.length <= store.gaia() ? 0 : after[store.gaia()];
        assertThat(gaiaLeft)
                .as("Gaia's points flow back to the owner as any holder's do")
                .isLessThan(total / 4);
    }

    @Test
    void pointsDecayedToGaiaHandTheBuildingOver() {
        SimHarness h = match();
        h.submit(PlayerSlot.ADMIN, new SpawnBuilding(CENTRE, new FactionSlot(0), 40, 40, 0));
        h.step();
        MatchState s = KernelAccess.state(h.core());
        int centre = s.buildings().handles()[0];
        CaptureStore store = s.play().capture();
        h.runTicks(2); // the instant placement lands and the centre stands complete
        long total = CaptureSystem.total(s, centre);
        assertThat(total).as("capturable").isPositive();

        // a decay hands the centre's every point to Gaia; nothing captures it, so the owner recovers none
        store.addPoints(centre, store.gaia(), total, 0, total);
        h.runUntil(() -> s.buildings().faction(centre) == s.gaia(), CaptureSystem.SECOND); // its own seconds, to zero

        assertThat(s.buildings().faction(centre)).as("Gaia's own").isEqualTo(s.gaia());
        assertThat(store.points(centre)).as("the new owner holds every point").isNull();
    }

    @Test
    void aRestoreCountsNoHousingForAGaiaCentre() {
        SimHarness h = match();
        h.submit(PlayerSlot.ADMIN, new SpawnBuilding(CENTRE, new FactionSlot(0), 40, 40, 0));
        h.step();
        MatchState s = KernelAccess.state(h.core());
        int centre = s.buildings().handles()[0];
        h.runTicks(3);
        int housed0 = s.population().housing(0);
        BuildingLife.transfer(s, centre, s.gaia());
        assertThat(s.population().housing(0)).as("the old owner housed no more").isZero();

        Production.recount(s); // the count a restore makes, on the state itself

        assertThat(housed0).as("the centre did house its owner").isPositive();
        for (int f = 0; f < s.gaia(); f++) {
            assertThat(s.population().housing(f))
                    .as("player %d's housing, Gaia's centre counted for none", f)
                    .isZero();
        }
    }

    @Test
    void aSnapshotWithAGaiaCentreRestoresAndKeepsThePlayersPopulation() {
        SimHarness h = match();
        h.submit(PlayerSlot.ADMIN, new SpawnBuilding(CENTRE, new FactionSlot(0), 40, 40, 0));
        h.submit(PlayerSlot.ADMIN, new SpawnBuilding(CENTRE, new FactionSlot(1), 80, 80, 0));
        h.step();
        MatchState s = KernelAccess.state(h.core());
        int theirs = s.buildings().handles()[1];
        h.runTicks(3); // both stand complete
        int housed0 = s.population().housing(0);
        BuildingLife.transfer(s, theirs, s.gaia()); // the second is Gaia's now
        MatchState back = KernelAccess.state(
                MatchCore.restore(h.core().snapshot(), TemplateSet.builtin(), CorePorts.of(() -> 0L)));

        assertThat(back.buildings().faction(theirs)).as("still Gaia's").isEqualTo(back.gaia());
        assertThat(back.population().housing(0))
                .as("the other still houses its owner")
                .isEqualTo(housed0);
        assertThat(back.population().housing(1))
                .as("the old owner's, its Gaia centre none of it")
                .isZero();
    }

    @Test
    void aGaiaCentreWithAQueueLosesItWhenItTurnsGaia() {
        SimHarness h = match();
        h.submit(PlayerSlot.ADMIN, new SpawnBuilding(CENTRE, new FactionSlot(0), 40, 40, 0));
        h.submit(PlayerSlot.ADMIN, new Grant(new FactionSlot(0), "food", 1_000));
        h.step();
        MatchState s = KernelAccess.state(h.core());
        int centre = s.buildings().handles()[0];
        h.runTicks(3);
        h.submit(new PlayerSlot(0), new Train(centre, TemplateSet.WORKER));
        h.step();
        assertThat(s.buildings().queues().queueSize(centre)).isEqualTo(1);
        int used0 = s.population().used(0);
        assertThat(Production.housing(s, centre)).as("it has its housing value").isPositive();

        BuildingLife.transfer(s, centre, s.gaia());

        assertThat(s.buildings().queues().queueSize(centre))
                .as("its queue gone")
                .isZero();
        assertThat(s.population().used(0)).as("and its reservation with it").isLessThan(used0);
        assertThat(s.population().housing(s.gaia() - 1))
                .as("a player's, not Gaia's")
                .isZero();
    }
}
