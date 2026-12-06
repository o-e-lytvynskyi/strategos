package dev.strategos.core.sim.ai;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.SetAi;
import dev.strategos.core.protocol.SpawnBuilding;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.sim.BellRung;
import dev.strategos.core.sim.ExternalDamage;
import dev.strategos.core.sim.UnitHurt;
import dev.strategos.core.sim.UnitState;
import dev.strategos.core.sim.UnitView;
import dev.strategos.core.sim.build.BuildingView;
import dev.strategos.core.testkit.SimHarness;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * AI-13.2 (M11 T12) in L1: a raid of four enemy soldiers entering a base other than the home one (the script's
 * {@code raidSoldiers}; the home base's defence is the old one and rings by hit workers) rings the
 * bell at that base's civic centre, once, without a worker having been hit, and its workers garrison; three do not; the
 * all clear sounds twenty seconds after the threat is gone, at the centre that was rung, whichever base it is.
 */
class RaidGarrisonTest {
    private static List<Integer> handles(SimHarness h, int faction, String id) {
        List<Integer> out = new ArrayList<>();
        for (int handle : h.core().queries().unitHandlesOf(new FactionSlot(faction))) {
            UnitView u = h.core().queries().unit(handle);
            if (u != null && u.template().value().equals(id)) {
                out.add(handle);
            }
        }
        return out;
    }

    private static long garrisoned(SimHarness h, List<Integer> units) {
        return units.stream()
                .filter(w -> {
                    UnitView u = h.core().queries().unit(w);
                    return u != null && u.state() == UnitState.GARRISONED;
                })
                .count();
    }

    /** What a scene saw: bells rung (by tick), workers hurt. */
    private static final class Watch {
        final List<BellRung> bells = new ArrayList<>();
        int workersHurt;
    }

    private static Watch run(SimHarness h, int ticks, List<Integer> workers) {
        Watch w = new Watch();
        for (int k = 0; k < ticks; k++) {
            for (var e : h.step().events()) {
                if (e instanceof BellRung b) {
                    w.bells.add(b);
                }
                if (e instanceof UnitHurt hurt && workers.contains(hurt.handle())) {
                    w.workersHurt++;
                }
            }
        }
        return w;
    }

    /** Our workers by the centre at (8, 8), raiders at (40, 40): at the home base, which the old defence answers. */
    private static SimHarness scene(int raiders) {
        SimHarness h = BattleBotTest.ground(TemplateSet.builtin());
        BattleBotTest.spawn(h, TemplateSet.WORKER, 0, 12, 14, 4);
        BattleBotTest.spawn(h, BattleBotTest.SPEAR, 1, 40, 40, raiders);
        h.submit(PlayerSlot.ADMIN, new SetAi(new FactionSlot(0), "defence", DefenceTest.QUIET));
        return h;
    }

    /** A second own centre at (100, 20), its workers by it and {@code raiders} at (100, 50), 30 from it and far from the home base. */
    private static BuildingView twoBases(SimHarness h, int raiders) {
        h.submit(PlayerSlot.ADMIN, new SpawnBuilding(BattleBotTest.CENTRE, new FactionSlot(0), 100, 20, 0));
        h.step();
        BuildingView second = null;
        for (BuildingView b : h.core().queries().buildings()) {
            if (b.faction() == 0 && b.footprint().anchorX() > 50) {
                second = b;
            }
        }
        assertThat(second).as("the second centre stands").isNotNull();
        BattleBotTest.spawn(h, TemplateSet.WORKER, 0, 12, 14, 4); // by the main centre
        BattleBotTest.spawn(h, TemplateSet.WORKER, 0, 96, 28, 4); // by the second
        BattleBotTest.spawn(h, BattleBotTest.SPEAR, 1, 100, 50, raiders);
        h.submit(PlayerSlot.ADMIN, new SetAi(new FactionSlot(0), "defence", DefenceTest.QUIET));
        return second;
    }

    @Test
    void aRaidOfFourRingsTheBellAtTheSecondCentreAndItsWorkersGoInWithoutOneHavingBeenHit() {
        SimHarness h = BattleBotTest.ground(TemplateSet.builtin());
        twoBases(h, 4);
        List<Integer> workers = handles(h, 0, TemplateSet.WORKER.value());

        Watch seen = run(h, 400, workers);

        assertThat(seen.workersHurt)
                .as("no worker was hit: the old rule did not ring it")
                .isZero();
        assertThat(seen.bells).as("the bell rang once").hasSize(1);
        assertThat(seen.bells.get(0).x()).as("at the second centre").isBetween(94, 108);
        assertThat(BattleBotTest.bot(h).memory().get(Slots.BELL)).isPositive();
    }

    @Test
    void threeSoldiersDoNotRingItByThisRule() {
        SimHarness h = BattleBotTest.ground(TemplateSet.builtin());
        twoBases(h, 3);
        List<Integer> workers = handles(h, 0, TemplateSet.WORKER.value());

        Watch seen = run(h, 400, workers);

        assertThat(seen.workersHurt).isZero();
        assertThat(seen.bells).as("three are no raid").isEmpty();
        assertThat(garrisoned(h, workers)).isZero();
    }

    @Test
    void aRaidAtTheHomeBaseIsTheOldDefencesAndRingsNoRaidBell() {
        SimHarness h = scene(4);
        List<Integer> workers = handles(h, 0, TemplateSet.WORKER.value());

        run(h, 400, workers);

        assertThat(BattleBotTest.bot(h).memory().get(Slots.BELL_CENTRE))
                .as("the raid rule rings no bell at the home centre")
                .isZero();
    }

    @Test
    void aSecondBaseRingsItsOwnBellAndTheAllClearGoesThere() {
        SimHarness h = BattleBotTest.ground(TemplateSet.builtin());
        BuildingView second = twoBases(h, 4);
        List<Integer> workers = handles(h, 0, TemplateSet.WORKER.value());
        List<Integer> bySecond = new ArrayList<>();
        List<Integer> byMain = new ArrayList<>();
        for (int w : workers) {
            (h.core().queries().unit(w).x() > 50 ? bySecond : byMain).add(w);
        }

        Watch seen = run(h, 400, workers);

        assertThat(seen.bells).hasSize(1);
        assertThat(seen.bells.get(0).x()).as("at the second centre").isBetween(94, 108);
        assertThat(BattleBotTest.bot(h).memory().get(Slots.BELL_CENTRE) - 1)
                .as("the bell of the second centre")
                .isEqualTo(second.handle());
        assertThat(garrisoned(h, bySecond)).as("its workers are in").isEqualTo(bySecond.size());
        assertThat(garrisoned(h, byMain))
                .as("the main base's, beyond the bell, are not")
                .isZero();

        for (int raider : handles(h, 1, BattleBotTest.SPEAR.value())) {
            h.damage(new ExternalDamage(raider, ExternalDamage.Kind.LETHAL, 0, ExternalDamage.SourceKind.NONE));
        }
        h.step();
        long gone = h.tick();
        long cleared = -1;
        while (h.tick() < gone + 600 && cleared < 0) {
            h.step();
            if (BattleBotTest.bot(h).memory().get(Slots.BELL) == 0) {
                cleared = h.tick();
            }
        }
        assertThat(cleared - gone).as("twenty seconds quiet").isBetween(380L, 460L);
        h.runTicks(40);
        assertThat(garrisoned(h, bySecond))
                .as("the all clear went to the second centre")
                .isZero();
    }
}
