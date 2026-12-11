package dev.strategos.gametest.suites;

import static dev.strategos.gametest.suites.Units.check;
import static dev.strategos.gametest.suites.Units.core;

import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.AttackGround;
import dev.strategos.core.protocol.CommandOutcome;
import dev.strategos.core.protocol.SpawnBuilding;
import dev.strategos.core.protocol.SpawnUnits;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.sim.CommandResult;
import dev.strategos.core.sim.DeployPhase;
import dev.strategos.core.sim.UnitView;
import dev.strategos.core.sim.build.BuildingStore;
import dev.strategos.core.sim.build.BuildingView;
import dev.strategos.gametest.StrategosTest;
import dev.strategos.mod.entity.UnitEntity;
import dev.strategos.mod.server.match.MatchRuntime;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.gametest.framework.GameTestHelper;

/**
 * CMB-15 on real bodies (M14 §2.2): a catapult ordered to bombard a cell out of its range walks up, unpacks and fires;
 * the units and the building round the cell take the core's splash, a unit of its own side there takes none.
 */
public final class CatapultTests {
    private static final TemplateId CATAPULT = new TemplateId("strategos:unit/catapult");
    private static final TemplateId HOUSE = new TemplateId("strategos:building/house");
    private static final FactionSlot F0 = new FactionSlot(0);
    private static final FactionSlot F1 = new FactionSlot(1);
    private static final PlayerSlot P0 = new PlayerSlot(0);
    private static final double RANGE = 40;
    private static final int CELL_X = 45;
    private static final int CELL_Z = 24;

    private CatapultTests() {}

    /** The faction's unit of {@code template} that lives, or -1 while there is none. */
    private static int unitOf(MatchRuntime rt, FactionSlot faction, TemplateId template) {
        for (int handle : core(rt).queries().unitHandlesOf(faction)) {
            UnitView unit = core(rt).queries().unit(handle);
            if (unit != null && unit.template().equals(template)) {
                return handle;
            }
        }
        return -1;
    }

    /** Whether the unit is dead or has taken damage. */
    private static boolean hurt(MatchRuntime rt, int handle) {
        double hp = core(rt).queries().hitPoints(handle);
        return Double.isNaN(hp) || hp < core(rt).queries().maxHitPoints(handle);
    }

    private static BuildingView house(MatchRuntime rt) {
        for (BuildingView b : core(rt).queries().buildings()) {
            if (b.template().equals(HOUSE)) {
                return b;
            }
        }
        throw new net.minecraft.gametest.framework.GameTestAssertException("no house yet");
    }

    /**
     * CMB-15.3: a catapult at x 3.5 is ordered to bombard cell (45, 24), 41.5 blocks away and past its range of 40. It
     * walks up, unpacks and fires; two enemy walkers and an enemy house round the cell take splash damage, and an own
     * walker 2 blocks from the cell, inside the radius of 3, takes none (friendly fire is off). Its body's arm is up.
     */
    @StrategosTest(arena = "arena_flat_48", timeoutTicks = 2_400)
    public static void volley(GameTestHelper h) {
        MatchRuntime rt = Units.match(h);
        rt.submit(PlayerSlot.ADMIN, new SpawnUnits(CATAPULT, F0, new Vec2d(3.5, 24.5), 1, 0));
        rt.submit(PlayerSlot.ADMIN, new SpawnUnits(TemplateSet.DEBUG_WALKER, F0, new Vec2d(46.5, 22.5), 1, 0));
        rt.submit(PlayerSlot.ADMIN, new SpawnUnits(TemplateSet.DEBUG_WALKER, F1, new Vec2d(45.5, 23.5), 1, 0));
        rt.submit(PlayerSlot.ADMIN, new SpawnUnits(TemplateSet.DEBUG_WALKER, F1, new Vec2d(44.5, 25.5), 1, 0));
        rt.submit(PlayerSlot.ADMIN, new SpawnBuilding(HOUSE, F1, 43, 27, 0));
        var state = new Object() {
            CommandResult order;
            int catapult;
            int own;
            int[] enemies = new int[0];
            final List<DeployPhase> phases = new ArrayList<>(); // the body's arm as it was seen, a change at a time
        };
        h.onEachTick(() -> {
            UnitEntity body = state.catapult > 0 ? rt.bodies().get(state.catapult) : null;
            if (body != null
                    && (state.phases.isEmpty()
                            || state.phases.getLast() != body.deploy().phase())) {
                state.phases.add(body.deploy().phase());
            }
        });
        h.startSequence()
                .thenWaitUntil(() -> {
                    state.catapult = unitOf(rt, F0, CATAPULT);
                    state.own = unitOf(rt, F0, TemplateSet.DEBUG_WALKER);
                    state.enemies = core(rt).queries().unitHandlesOf(F1);
                    check(state.catapult >= 0 && state.own >= 0 && state.enemies.length == 2, "units not there yet");
                    check(house(rt).state() == BuildingStore.COMPLETE, "the house is not finished");
                    Units.body(rt, state.catapult); // the siege body exists
                })
                .thenExecute(() -> {
                    UnitView catapult = Units.unit(rt, state.catapult);
                    double gap = Math.hypot(CELL_X + 0.5 - catapult.x(), CELL_Z + 0.5 - catapult.z());
                    check(gap > RANGE, "the cell is within range from the start: " + gap);
                    check(
                            Units.body(rt, state.catapult).deploy().phase() == DeployPhase.PACKED,
                            "the catapult does not start packed: "
                                    + Units.body(rt, state.catapult).deploy());
                    rt.submit(
                            P0,
                            AttackGround.replace(
                                    UnitSet.of(state.catapult), CELL_X, (int) Math.floor(catapult.y()), CELL_Z),
                            r -> state.order = r);
                })
                .thenWaitUntil(() -> check(state.order != null, "no reply to the order yet"))
                .thenExecute(() ->
                        check(state.order.outcome() == CommandOutcome.ACCEPTED, "the ground order: " + state.order))
                .thenWaitUntil(() -> {
                    double own = core(rt).queries().hitPoints(state.own);
                    if (Double.isNaN(own) || own < core(rt).queries().maxHitPoints(state.own)) {
                        h.fail("CMB-15: the own walker inside the splash was hurt: " + own);
                    }
                    check(hurt(rt, state.enemies[0]) || hurt(rt, state.enemies[1]), "no enemy walker hurt yet");
                    BuildingView house = house(rt);
                    check(house.hitPoints() < house.maxHitPoints(), "the house has taken no splash yet");
                })
                .thenWaitUntil(() -> check(
                        Units.body(rt, state.catapult).deploy().phase() == DeployPhase.UNPACKED,
                        "the body's arm is not up"))
                .thenExecute(() -> {
                    check(
                            state.phases.size() >= 3
                                    && state.phases
                                            .subList(0, 3)
                                            .equals(List.of(
                                                    DeployPhase.PACKED, DeployPhase.UNPACKING, DeployPhase.UNPACKED)),
                            "the body's arm did not pass packed, unpacking, unpacked: " + state.phases);
                    check(
                            core(rt).queries().hitPoints(state.own)
                                    == core(rt).queries().maxHitPoints(state.own),
                            "the own walker took splash");
                    check(Units.unit(rt, state.catapult).x() > 3.5, "the catapult never walked up");
                })
                .thenSucceed();
    }
}
