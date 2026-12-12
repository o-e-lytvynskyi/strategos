package dev.strategos.gametest.suites;

import static dev.strategos.gametest.suites.Units.check;
import static dev.strategos.gametest.suites.Units.core;
import static dev.strategos.gametest.suites.Units.handles;
import static dev.strategos.gametest.suites.Units.unit;

import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.Attack;
import dev.strategos.core.protocol.Grant;
import dev.strategos.core.protocol.SpawnBuilding;
import dev.strategos.core.protocol.SpawnUnits;
import dev.strategos.core.protocol.Train;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.sim.UnitView;
import dev.strategos.core.sim.build.BuildingStore;
import dev.strategos.core.sim.build.BuildingView;
import dev.strategos.core.sim.econ.FactionTreasury;
import dev.strategos.core.testkit.SimHarness;
import dev.strategos.gametest.MatchFixture;
import dev.strategos.gametest.StrategosTest;
import dev.strategos.mod.server.match.MatchRuntime;
import net.minecraft.gametest.framework.GameTestHelper;

/**
 * ECO-12 in L3 (M14 spec §2.9): a corral by the edge of a real server match trains a sheep, which stands inside the
 * match's bounds on every tick of its life, and which the owner's workers slaughter and carry home into the treasury.
 */
public final class CorralTests {
    private static final TemplateId CENTRE = new TemplateId("strategos:building/civic_centre");
    private static final TemplateId CORRAL = new TemplateId("strategos:building/corral");
    private static final TemplateId SHEEP = new TemplateId("strategos:unit/sheep");
    private static final FactionSlot F0 = new FactionSlot(0);

    /** The match: 24 by 32 blocks, a corner of the 32-block arena; the corral's fence runs to its east and south edge. */
    private static final int SIZE_X = 24;

    private static final int SIZE_Z = 32;

    /** Food in the treasury from the sheep's meat before the test is satisfied: one worker's load, 10 food. */
    private static final long LOAD = 10_000;

    private CorralTests() {}

    /**
     * ECO-12.2: the corral (7 by 7, its far corner on the match's) trains a sheep for 50 food in its 10 seconds; the
     * sheep is Gaia's and its position is inside {@link MatchBounds} on every tick from its first until the load is
     * home; two workers of faction 0 slaughter it and the treasury gets its meat.
     */
    @StrategosTest(timeoutTicks = 1_400)
    public static void animalsStayInArea(GameTestHelper h) {
        MatchRuntime rt =
                MatchFixture.create(h, 0, 0, SIZE_X, SIZE_Z, MatchFixture.options(SimHarness.DEFAULT_SEED, h));
        rt.submit(PlayerSlot.ADMIN, new SpawnBuilding(CENTRE, F0, 2, 2, 0));
        rt.submit(PlayerSlot.ADMIN, new SpawnBuilding(CORRAL, F0, SIZE_X - 7, SIZE_Z - 7, 0));
        rt.submit(PlayerSlot.ADMIN, new Grant(F0, "food", 200));
        rt.submit(PlayerSlot.ADMIN, new SpawnUnits(TemplateSet.WORKER, F0, new Vec2d(8, 16), 2, 1.5));
        var state = new Object() {
            int corral = 0;
            int sheep = 0;
            int sampled = 0;
        };
        h.onEachTick(() -> {
            UnitView v = state.sheep == 0 ? null : core(rt).queries().unit(state.sheep);
            if (v == null) {
                return; // not yet trained, or slaughtered
            }
            if (!core(rt).queries().config().bounds().contains(v.x(), v.z())) {
                h.fail("the sheep stands at (" + v.x() + ", " + v.z() + "), outside the match"); // final, not "not yet"
            }
            state.sampled++;
        });
        h.startSequence()
                .thenWaitUntil(() -> {
                    for (BuildingView b : core(rt).queries().buildings()) {
                        if (b.template().equals(CORRAL) && b.state() == BuildingStore.COMPLETE) {
                            state.corral = b.handle();
                        }
                    }
                    check(state.corral != 0 && handles(rt).length == 2, "the corral and the workers are not up yet");
                })
                .thenExecute(() -> rt.submit(PlayerSlot.ADMIN, new Train(state.corral, SHEEP)))
                .thenWaitUntil(() -> {
                    for (int handle : handles(rt)) {
                        UnitView v = unit(rt, handle);
                        if (v.faction().value() == core(rt).queries().config().factions()) {
                            state.sheep = handle;
                        }
                    }
                    check(state.sheep != 0, "no sheep yet");
                })
                .thenExecute(() -> {
                    int[] mine = core(rt).queries().unitHandlesOf(F0);
                    rt.submit(PlayerSlot.ADMIN, Attack.replace(UnitSet.of(mine), state.sheep));
                })
                .thenWaitUntil(() -> {
                    FactionTreasury t = core(rt).queries().treasury(F0);
                    check(t.gathered().get(0) >= LOAD, "no meat home yet: " + t);
                })
                .thenExecute(() -> check(state.sampled >= 100, "only " + state.sampled + " ticks of the sheep watched"))
                .thenSucceed();
    }
}
