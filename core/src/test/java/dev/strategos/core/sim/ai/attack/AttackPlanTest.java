package dev.strategos.core.sim.ai.attack;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.SpawnBuilding;
import dev.strategos.core.protocol.SpawnUnits;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.sim.MatchRules;
import dev.strategos.core.sim.ai.AiBudget;
import dev.strategos.core.sim.ai.AiMemory;
import dev.strategos.core.sim.ai.AiView;
import dev.strategos.core.sim.ai.HeadlessMatch;
import dev.strategos.core.sim.ai.Slots;
import dev.strategos.core.sim.ai.StrategyScript;
import dev.strategos.core.sim.ai.board.AiState;
import dev.strategos.core.sim.ai.board.Blackboard;
import dev.strategos.core.sim.ai.board.PlanRecord;
import dev.strategos.core.testkit.SimHarness;
import dev.strategos.core.testkit.VoxelFixtures;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * AI-12 (M11 T10): the wave is the attack plan, saved in the planner's table. A wave that musters is an announced plan
 * with its staging point and units; once it leaves it marches with its target and launch strength; when it is over the
 * record goes. The plan's state is the wave's slots seen as {@link PlanState}s, and a record round-trips.
 */
class AttackPlanTest {
    private static final TemplateId CENTRE = new TemplateId("strategos:building/civic_centre");

    /** A bot that only fights: a wave of at least four at 20 s, mustered 24 blocks out, 30 s of warning, tactics on. */
    private static final StrategyScript SCRIPT = StrategyScript.parse("{\"maxWorkers\":0,\"ratio\":{},\"build\":[],"
            + "\"housingMargin\":0,\"soldierQueue\":0,\"attack\":{\"first\":1,\"every\":600,\"min\":4,"
            + "\"muster\":24,\"announce\":30},\"sites\":[],\"battle\":{\"focus\":\"wounded\",\"behind\":4,"
            + "\"retreat\":0.6,\"replan\":1200,\"reach\":28,\"defence\":600,\"launch\":0}}");

    private final SimHarness h = SimHarness.builder()
            .size(160, 160)
            .yBand(0, 8, 1)
            .factions(2)
            .rules(MatchRules.DEFAULTS.withPlay(HeadlessMatch.EXPLORED))
            .build();

    private final AiMemory memory = new AiMemory();
    private final AiState state = new AiState();
    private final Blackboard board = new Blackboard(SCRIPT, memory, state);
    private final AttackManager manager = new AttackManager(SCRIPT, memory, board);

    private void think() {
        AiBudget budget = new AiBudget(AiBudget.CAP);
        AiView view = new AiView(h.core().queries(), 0, budget);
        board.begin(view);
        manager.think(view, budget, c -> {});
    }

    private int[] world(int soldiers) {
        h.publishAll(VoxelFixtures.flat(160, 160, 8, 1));
        h.step();
        h.submit(PlayerSlot.ADMIN, new SpawnBuilding(CENTRE, new FactionSlot(0), 20, 20, 0));
        h.step();
        h.submit(PlayerSlot.ADMIN, new SpawnBuilding(CENTRE, new FactionSlot(1), 120, 120, 0));
        h.step();
        h.submit(
                PlayerSlot.ADMIN,
                new SpawnUnits(TemplateSet.INFANTRY, new FactionSlot(0), new Vec2d(25.5, 25.5), soldiers, 3));
        List<Integer> out = new ArrayList<>();
        h.step().events().stream()
                .filter(dev.strategos.core.sim.UnitCreated.class::isInstance)
                .forEach(e -> out.add(((dev.strategos.core.sim.UnitCreated) e).handle()));
        return out.stream().mapToInt(Integer::intValue).toArray();
    }

    @Test
    void aMusteringWaveIsAnAnnouncedPlanThatLeavesAsAMarchingOne() {
        int[] soldiers = world(6);
        assertThat(state.plans()).as("nothing is planned before a wave is due").isEmpty();
        for (int i = 0; i < 25; i++) {
            h.step();
        }

        think();

        assertThat(memory.get(Slots.MUSTER)).as("the wave musters").isNotZero();
        assertThat(state.plans()).hasSize(1);
        AttackPlan announced = AttackPlan.of(state.plans().get(0));
        assertThat(announced).isNotNull();
        assertThat(announced.type()).isEqualTo(PlanType.ATTACK);
        assertThat(state.plans().get(0).id()).isEqualTo(PlanType.ATTACK.id());
        assertThat(announced.state()).isEqualTo(PlanState.ANNOUNCED);
        assertThat(announced.since()).isEqualTo(h.tick());
        assertThat(announced.stagingX() + announced.stagingZ())
                .as("a staging point")
                .isPositive();
        assertThat(announced.members()).containsExactlyInAnyOrder(boxed(soldiers));
        assertThat(announced.launchStrength()).isZero();

        for (int i = 0; i < 20 * SCRIPT.attack().announce() + 5; i++) {
            h.step();
        }
        think();

        AttackPlan out = AttackPlan.of(state.plans().get(0));
        assertThat(state.plans()).hasSize(1);
        assertThat(out).isNotNull();
        assertThat(out.state()).isEqualTo(PlanState.MARCHING);
        assertThat(out.since()).isEqualTo(h.tick());
        assertThat(out.stagingX()).as("the staging point is kept").isEqualTo(announced.stagingX());
        assertThat(out.targetX()).as("the target is the enemy's centre").isBetween(120, 130);
        assertThat(out.targetZ()).isBetween(120, 130);
        assertThat(out.launchStrength()).as("the strength it left with").isPositive();
        assertThat(out.members()).containsExactlyInAnyOrder(boxed(soldiers));
    }

    @Test
    void aWaveThatIsOverLeavesNoPlan() {
        world(6);
        state.putPlan(new AttackPlan(PlanType.ATTACK, PlanState.MARCHING, 1, 2, 3, 4, 5, 6, List.of(7), 0).record());
        memory.set(Slots.WAVE, 1);
        memory.set(Slots.FIGHT, 0); // Tactics ended the fight: no one of the wave is away from home

        think();

        assertThat(state.plans()).isEmpty();
    }

    @Test
    void theWaveCyclesSlotsAreTheStatesOfAPlan() {
        assertThat(AttackManager.stateOf(5, 0, false)).as("mustering").isEqualTo(PlanState.ANNOUNCED);
        assertThat(AttackManager.stateOf(5, 1, false))
                .as("a muster before the last fight ended")
                .isEqualTo(PlanState.ANNOUNCED);
        assertThat(AttackManager.stateOf(0, 1, false)).as("out").isEqualTo(PlanState.MARCHING);
        assertThat(AttackManager.stateOf(0, 2, false)).as("falling back").isEqualTo(PlanState.RETREATING);
        assertThat(AttackManager.stateOf(0, 0, true))
                .as("pushing without tactics")
                .isEqualTo(PlanState.MARCHING);
        assertThat(AttackManager.stateOf(0, 0, false)).as("over").isNull();
    }

    @Test
    void aPlanRoundTripsItsRecordAndAnUnknownOneIsNone() {
        AttackPlan plan =
                new AttackPlan(PlanType.ATTACK, PlanState.RETREATING, 1, 2, 3, 4, 5, 6_000, List.of(7, 8), 600);
        PlanRecord record = plan.record();
        assertThat(record.id()).isEqualTo(3);
        assertThat(AttackPlan.of(record)).isEqualTo(plan);
        assertThat(AttackPlan.of(new PlanRecord(9, 99, 0, 0, 0, 0, 0, 0, 0, List.of())))
                .isNull();
        assertThat(AttackPlan.of(new PlanRecord(9, 0, 99, 0, 0, 0, 0, 0, 0, List.of())))
                .isNull();
    }

    @Test
    void eachTypeHasItsOwnIdSoAPlanIsOnePerType() {
        assertThat(PlanType.values()).extracting(PlanType::id).doesNotHaveDuplicates();
        assertThat(AttackPlan.MOST_AT_ONCE).isEqualTo(2);
    }

    private static Integer[] boxed(int[] a) {
        Integer[] out = new Integer[a.length];
        for (int i = 0; i < a.length; i++) {
            out[i] = a[i];
        }
        return out;
    }
}
