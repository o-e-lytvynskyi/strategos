package dev.strategos.core.sim.ai.base;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.protocol.Command;
import dev.strategos.core.protocol.PlaceBuilding;
import dev.strategos.core.protocol.SpawnDeposit;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.sim.ai.AiMemory;
import dev.strategos.core.sim.ai.AiView;
import dev.strategos.core.sim.ai.DepthScene;
import dev.strategos.core.sim.ai.StrategyScript;
import dev.strategos.core.sim.ai.board.AiState;
import dev.strategos.core.sim.ai.board.BaseRecord;
import dev.strategos.core.sim.ai.board.Blackboard;
import dev.strategos.core.sim.build.BuildingView;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * M11 T9 (§2.5): a finished base other than the home builds its own dropsite by its largest explored cluster of nodes
 * that its dropsites do not cover, and, where food is asked for, its farmstead and then its fields, through the
 * treasury; the home's are the build manager's, and a single base builds nothing here.
 */
final class BaseDevelopmentTest {
    private static final TemplateId QUARRY = new TemplateId("strategos:building/quarry_large");
    private static final TemplateId STOREHOUSE = DepthScene.STOREHOUSE;
    private static final TemplateId FARMSTEAD = new TemplateId("strategos:building/farmstead");
    private static final TemplateId FIELD = new TemplateId("strategos:building/field");

    private static final StrategyScript SCRIPT =
            StrategyScript.parse("{ \"maxWorkers\": 8, \"ratio\": {\"stone\": 1, \"food\": 1}, \"balance\": true,"
                    + " \"dropsite\": \"strategos:building/storehouse\", \"build\": ["
                    + " {\"building\": \"strategos:building/farmstead\", \"population\": 0},"
                    + " {\"building\": \"strategos:building/field\", \"population\": 0}],"
                    + " \"housingMargin\": 0, \"soldierQueue\": 0,"
                    + " \"attack\": { \"first\": 100000, \"every\": 600, \"min\": 1, \"muster\": 24, \"announce\": 30 },"
                    + " \"sites\": [] }");

    private final DepthScene s = new DepthScene();
    private final AiState state = new AiState();
    private final AiMemory memory = new AiMemory();

    private void deposit(int x, int z) {
        s.h.submit(PlayerSlot.ADMIN, new SpawnDeposit(QUARRY, x, z));
        s.h.step();
    }

    private void rows() {
        AiView v = new AiView(s.h.core().queries(), DepthScene.OWN.value(), new dev.strategos.core.sim.ai.AiBudget(1));
        int id = 0;
        for (BuildingView b : v.buildings()) {
            if (v.isCentre(b)) {
                state.putBase(new BaseRecord(
                        id++, b.handle(), b.footprint().anchorX(), b.footprint().anchorZ(), 0));
            }
        }
    }

    /** The placements of up to 30 thinks (a site search goes on over thinks); the first think that places stops it. */
    private List<PlaceBuilding> placed() {
        for (int k = 0; k < 30; k++) {
            List<Command> sent = s.think((v, b, sink) ->
                    new BaseManager(SCRIPT, memory, Blackboard.of(SCRIPT, memory, v, state), 2).think(v, b, sink));
            List<PlaceBuilding> out = sent.stream()
                    .filter(PlaceBuilding.class::isInstance)
                    .map(c -> (PlaceBuilding) c)
                    .toList();
            if (!out.isEmpty()) {
                return out;
            }
        }
        return List.of();
    }

    private void twoBases() {
        s.building(DepthScene.CENTRE, DepthScene.OWN, 140, 20);
        s.building(STOREHOUSE, DepthScene.OWN, 45, 45); // the home's, finished: it takes stone
        s.spawn(DepthScene.WORKER, DepthScene.OWN, 135, 30, 2);
        s.grant(1_000, 1_000, 1_000, 1_000);
        s.ticks(100); // the second centre's territory spreads
        rows();
    }

    @Test
    void aBaseRaisesADropsiteByItsLargestClusterNoDropsiteCovers() {
        twoBases();
        deposit(150, 70);
        deposit(155, 72);
        deposit(150, 76); // a cluster 50 blocks from the second centre: the centre is no dropsite for it within 24
        List<PlaceBuilding> out = placed();
        assertThat(out).extracting(PlaceBuilding::template).contains(STOREHOUSE);
        PlaceBuilding p = out.stream()
                .filter(c -> c.template().equals(STOREHOUSE))
                .findFirst()
                .orElseThrow();
        assertThat(Math.hypot(p.x() - 152, p.z() - 74)).as("by the cluster").isLessThan(30);
    }

    @Test
    void aClusterTheCentreAlreadyCoversGetsNoDropsite() {
        twoBases();
        deposit(150, 36); // within the second centre's own dropsite reach
        assertThat(placed()).extracting(PlaceBuilding::template).doesNotContain(STOREHOUSE);
    }

    @Test
    void aBaseWithoutAFarmsteadPlacesOneThenItsFields() {
        twoBases();
        assertThat(placed()).extracting(PlaceBuilding::template).contains(FARMSTEAD);
        s.building(FARMSTEAD, DepthScene.OWN, 128, 30);
        memory.set(dev.strategos.core.sim.ai.Slots.PLACED, 0);
        assertThat(placed()).extracting(PlaceBuilding::template).contains(FIELD);
    }

    @Test
    void aSingleBaseBuildsNoneOfThis() {
        s.building(STOREHOUSE, DepthScene.OWN, 45, 45);
        s.spawn(DepthScene.WORKER, DepthScene.OWN, 28, 28, 2);
        s.grant(1_000, 1_000, 1_000, 1_000);
        deposit(30, 100);
        assertThat(placed()).isEmpty();
    }
}
