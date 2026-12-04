package dev.strategos.core.sim.ai.board;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.protocol.SetAutoReseed;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.sim.MatchQueries;
import dev.strategos.core.sim.UnitState;
import dev.strategos.core.sim.UnitView;
import dev.strategos.core.sim.ai.AiBudget;
import dev.strategos.core.sim.ai.AiView;
import dev.strategos.core.sim.ai.DepthScene;
import dev.strategos.core.sim.build.BuildingView;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * M11 T8: the sim sows an empty field again by itself, paying wood the ledger does not know (TreasuryInvariantTest, seed
 * 19: three trains granted to the last wood, one refused). The treasury's stock leaves that wood out.
 */
final class ReseedReserveTest {
    private static final TemplateId FARMSTEAD = new TemplateId("strategos:building/farmstead");
    private static final TemplateId FIELD = new TemplateId("strategos:building/field");
    private static final int FAKE = 0x7FFF0001;

    private static AiView view(DepthScene s) {
        return new AiView(s.h.core().queries(), DepthScene.OWN.value(), new AiBudget(AiBudget.CAP));
    }

    /** The view with every field reaped empty: the scene cannot reap one, a spawned field is sown and ripening. */
    private static AiView reaped(DepthScene s, long amount) {
        return reaped(s, amount, false);
    }

    /** As above, with an own gatherer at work on each field when {@code worked}. */
    private static AiView reaped(DepthScene s, long amount, boolean worked) {
        MatchQueries real = s.h.core().queries();
        MatchQueries q = (MatchQueries) Proxy.newProxyInstance(
                MatchQueries.class.getClassLoader(), new Class<?>[] {MatchQueries.class}, (proxy, m, args) -> {
                    Object out = m.invoke(real, args);
                    if (worked && m.getName().equals("unitHandles")) {
                        int[] handles = java.util.Arrays.copyOf((int[]) out, ((int[]) out).length + 1);
                        handles[handles.length - 1] = FAKE;
                        return handles;
                    }
                    if (worked && m.getName().equals("unit") && (int) args[0] == FAKE) {
                        for (BuildingView b : real.buildings()) {
                            if (b.template().equals(FIELD)) {
                                return new UnitView(
                                        FAKE,
                                        dev.strategos.core.content.TemplateSet.WORKER,
                                        0,
                                        DepthScene.OWN,
                                        b.footprint().anchorX() + 2,
                                        0,
                                        b.footprint().anchorZ() + 2,
                                        0,
                                        UnitState.GATHERING,
                                        null);
                            }
                        }
                    }
                    if (!m.getName().equals("buildings")) {
                        return out;
                    }
                    List<BuildingView> emptied = new ArrayList<>();
                    for (BuildingView b : real.buildings()) {
                        emptied.add(b.template().equals(FIELD) ? withCrop(b, amount) : b);
                    }
                    return emptied;
                });
        return new AiView(q, DepthScene.OWN.value(), new AiBudget(AiBudget.CAP));
    }

    private static BuildingView withCrop(BuildingView b, long amount) {
        return new BuildingView(
                b.handle(),
                b.template(),
                b.faction(),
                b.footprint(),
                b.baseY(),
                b.state(),
                b.progress(),
                b.hitPoints(),
                b.maxHitPoints(),
                b.dropsite(),
                b.housing(),
                b.queue(),
                b.trained(),
                b.rallyKind(),
                b.rallyX(),
                b.rallyZ(),
                amount,
                0,
                b.autoReseed(),
                b.batches(),
                b.captureShares());
    }

    private static long wood(AiView v) {
        Treasury t = new Treasury(new AiState(), TreasuryTerms.DEFAULT, 20);
        t.begin(TreasuryMarket.of(v));
        long[] cost = new long[v.resources().size()];
        cost[v.resources().indexOf("wood")] = 1;
        long granted = 0;
        while (t.affordable(cost) && granted < 1_000_000) {
            t.ask(t.request(0, Treasury.WORKER, "x", cost));
            granted++;
        }
        return granted;
    }

    @Test
    void anEmptyFieldUnderAnAutoReseedingFarmsteadIsLeftItsWood() {
        DepthScene s = new DepthScene();
        s.grant(0, 500, 0, 0);
        s.building(FARMSTEAD, DepthScene.OWN, 40, 20);
        s.building(FIELD, DepthScene.OWN, 40, 36);
        int farmstead = view(s).buildings().stream()
                .filter(b -> b.template().equals(FARMSTEAD))
                .findFirst()
                .orElseThrow()
                .handle();
        s.h.submit(new PlayerSlot(DepthScene.OWN.value()), new SetAutoReseed(farmstead, true));
        s.h.step();
        long before = wood(reaped(s, 0));
        assertThat(wood(view(s))).as("a sown field costs the ledger nothing").isEqualTo(view(s).stock("wood"));
        assertThat(before)
                .as("the ledger can grant the stock less one reseed")
                .isEqualTo(view(s).stock("wood") - 40_000);
    }

    @Test
    void aFieldOnItsLastHarvestIsLeftItsWoodWhenAGathererWorksIt() { // the sim reaps and sows it within the tick
        DepthScene s = new DepthScene();
        s.grant(0, 500, 0, 0);
        s.building(FARMSTEAD, DepthScene.OWN, 40, 20);
        s.building(FIELD, DepthScene.OWN, 40, 36);
        enable(s);
        assertThat(wood(reaped(s, 700, true))).isEqualTo(view(s).stock("wood") - 40_000);
        assertThat(wood(reaped(s, 300_000, true)))
                .as("a field with a crop left needs none")
                .isEqualTo(view(s).stock("wood"));
    }

    @Test
    void anIdleNearEmptyFieldHoldsNoWood() { // nobody reaps it: it is not sown this tick
        DepthScene s = new DepthScene();
        s.grant(0, 500, 0, 0);
        s.building(FARMSTEAD, DepthScene.OWN, 40, 20);
        s.building(FIELD, DepthScene.OWN, 40, 36);
        enable(s);
        assertThat(wood(reaped(s, 700, false))).isEqualTo(view(s).stock("wood"));
    }

    @Test
    void aFarmsteadWithTheToggleOffOrOutOfReachSowsNothing() {
        DepthScene s = new DepthScene();
        s.grant(0, 500, 0, 0);
        s.building(FARMSTEAD, DepthScene.OWN, 40, 20);
        s.building(FIELD, DepthScene.OWN, 40, 36);
        enable(s, false);
        assertThat(wood(reaped(s, 0))).as("toggle off").isEqualTo(view(s).stock("wood"));
        DepthScene far = new DepthScene();
        far.grant(0, 500, 0, 0);
        far.building(FARMSTEAD, DepthScene.OWN, 40, 20);
        far.building(FIELD, DepthScene.OWN, 40, 120);
        enable(far);
        assertThat(wood(reaped(far, 0)))
                .as("field out of reach")
                .isEqualTo(view(far).stock("wood"));
    }

    private static void enable(DepthScene s) {
        enable(s, true);
    }

    private static void enable(DepthScene s, boolean on) {
        int farmstead = view(s).buildings().stream()
                .filter(b -> b.template().equals(FARMSTEAD))
                .findFirst()
                .orElseThrow()
                .handle();
        s.h.submit(new PlayerSlot(DepthScene.OWN.value()), new SetAutoReseed(farmstead, on));
        s.h.step();
    }

    @Test
    void withNoEmptyFieldTheWholeStockIsGrantable() {
        DepthScene s = new DepthScene();
        s.grant(0, 500, 0, 0);
        assertThat(wood(view(s))).isEqualTo(view(s).stock("wood"));
    }
}
