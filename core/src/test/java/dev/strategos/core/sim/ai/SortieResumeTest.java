package dev.strategos.core.sim.ai;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.SetAi;
import dev.strategos.core.protocol.SpawnBuilding;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.sim.MatchSnapshot;
import dev.strategos.core.sim.ai.attack.PlanState;
import dev.strategos.core.sim.ai.attack.PlanType;
import dev.strategos.core.sim.ai.board.PlanRecord;
import dev.strategos.core.testkit.SimHarness;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * AI-12 (M11 T11): a sortie is only its saved record, so a match saved while a raid marches and restored into a new
 * one plays the raid on exactly as the uninterrupted match does: the same state hash every tick, and the same plan
 * records until the raid is over.
 */
class SortieResumeTest {
    private static final String PLANS = "{\"raid\":{\"min\":4,\"max\":6,\"announce\":15,\"every\":10,\"retreat\":0.8}}";

    private static List<PlanRecord> plans(SimHarness h) {
        return List.copyOf(BattleBotTest.bot(h).state().plans());
    }

    @Test
    void aRaidSavedWhileMarchingPlaysOnAsTheUninterruptedOne() {
        SimHarness h = BattleBotTest.ground(TemplateSet.builtin());
        h.submit(
                PlayerSlot.ADMIN,
                new SpawnBuilding(new TemplateId("strategos:building/storehouse"), new FactionSlot(1), 60, 100, 0));
        h.step();
        BattleBotTest.spawn(h, BattleBotTest.SPEAR, 0, 20, 20, 8);
        String script = BattleBotTest.script(1_000, 0, "{}");
        h.submit(
                PlayerSlot.ADMIN,
                new SetAi(
                        new FactionSlot(0),
                        "raid",
                        script.substring(0, script.length() - 1) + ",\"plans\":" + PLANS + "}"));
        h.step(); // the script is set
        while (h.tick() < 4_000
                && plans(h).stream()
                        .noneMatch(r -> r.type() == PlanType.RAID.code() && r.state() == PlanState.MARCHING.code())) {
            h.step();
        }
        assertThat(plans(h)).as("a raid is marching").hasSize(1);
        MatchSnapshot saved = h.core().snapshot();
        SimHarness back = SimHarness.restore(
                saved, TemplateSet.builtin(), h.core().journal().segments().get(0)::slice);
        assertThat(back.stateHash()).as("the restore is the saved match").isEqualTo(h.stateHash());
        assertThat(plans(back)).as("with its plan").isEqualTo(plans(h));

        List<Integer> states = new ArrayList<>();
        for (int i = 0; i < 1_500; i++) {
            h.step();
            back.step();
            assertThat(back.stateHash()).as("tick %d", h.tick()).isEqualTo(h.stateHash());
            assertThat(plans(back)).as("tick %d", h.tick()).isEqualTo(plans(h));
            int now = plans(h).isEmpty() ? -1 : plans(h).get(0).state();
            if (states.isEmpty() || states.get(states.size() - 1) != now) {
                states.add(now);
            }
        }
        assertThat(states)
                .as("the raid went on after the restore: it changed state or ended")
                .hasSizeGreaterThan(1);
    }
}
