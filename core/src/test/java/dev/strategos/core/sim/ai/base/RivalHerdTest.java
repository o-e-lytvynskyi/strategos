package dev.strategos.core.sim.ai.base;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.protocol.Command;
import dev.strategos.core.protocol.Gather;
import dev.strategos.core.protocol.Grant;
import dev.strategos.core.protocol.Train;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.sim.KernelAccess;
import dev.strategos.core.sim.UnitCreated;
import dev.strategos.core.sim.ai.AiMemory;
import dev.strategos.core.sim.ai.DepthScene;
import dev.strategos.core.sim.ai.StrategyScript;
import dev.strategos.core.sim.ai.board.Blackboard;
import dev.strategos.core.sim.econ.HerdStore;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * ECO-12: a computer player with the {@code livestock} script on gathers the animals of the map, but never a live
 * animal of a rival's herd, which the gather rule would refuse: a sheep from a rival's corral stands in its reach and
 * no worker is sent to it.
 */
class RivalHerdTest {
    private static final TemplateId CORRAL = new TemplateId("strategos:building/corral");
    private static final TemplateId SHEEP = new TemplateId("strategos:unit/sheep");

    private final DepthScene s = new DepthScene();
    private final StrategyScript script = StrategyScript.parse(
            "{ \"maxWorkers\": 8, \"ratio\": {\"food\": 1}, \"livestock\": true, \"build\": [], \"housingMargin\": 0,"
                    + " \"soldierQueue\": 0,"
                    + " \"attack\": { \"first\": 100000, \"every\": 600, \"min\": 1, \"muster\": 24, \"announce\": 30 },"
                    + " \"sites\": [] }");

    private List<Command> economy() {
        AiMemory memory = new AiMemory();
        return s.think(
                (v, b, sink) -> new BaseManager(script, memory, Blackboard.of(script, memory, v), 2).think(v, b, sink));
    }

    /** A sheep trained at faction 1's corral, 20 blocks from the computer player's centre; its handle. */
    private int rivalSheep() {
        s.building(CORRAL, DepthScene.ENEMY, 40, 14);
        s.h.submit(PlayerSlot.ADMIN, new Grant(DepthScene.ENEMY, "food", 500));
        s.h.step();
        int corral = KernelAccess.state(s.h.core()).buildings().handles()[2];
        s.h.submit(PlayerSlot.ADMIN, new Train(corral, SHEEP));
        for (int t = 0; t < 400; t++) {
            for (var e : s.h.step().events()) {
                if (e instanceof UnitCreated c) {
                    return c.handle();
                }
            }
        }
        throw new AssertionError("the rival's corral trained no sheep");
    }

    private int sheepOf(int owner) {
        s.spawn(DepthScene.WORKER, DepthScene.OWN, 24, 24, 1);
        int sheep = rivalSheep();
        HerdStore herds = KernelAccess.state(s.h.core()).play().herds();
        assertThat(herds.owner(sheep)).as("trained at the rival's corral").isEqualTo(1);
        herds.set(sheep, owner);
        return sheep;
    }

    @Test
    void anAiGathersACorralSheepOfItsOwnHerd() {
        sheepOf(0);
        assertThat(economy()).anyMatch(Gather.class::isInstance);
    }

    @Test
    void anAiGathersACorralSheepWithNoHerdRow() {
        int sheep = sheepOf(0);
        KernelAccess.state(s.h.core()).play().herds().remove(sheep);
        assertThat(economy()).anyMatch(Gather.class::isInstance);
    }

    @Test
    void anAiNeverSendsAWorkerToARivalsLiveHerd() {
        sheepOf(1);
        assertThat(economy()).noneMatch(Gather.class::isInstance);
    }
}
