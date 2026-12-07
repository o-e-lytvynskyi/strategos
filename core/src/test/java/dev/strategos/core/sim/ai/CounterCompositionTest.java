package dev.strategos.core.sim.ai;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.SpawnBuilding;
import dev.strategos.core.protocol.SpawnUnits;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.sim.MatchRules;
import dev.strategos.core.testkit.SimHarness;
import dev.strategos.core.testkit.VoxelFixtures;
import org.junit.jupiter.api.Test;

/**
 * AI-12 (M11 T11): the soldiers a computer trains move toward the counter of the enemy's scouted majority class by the
 * {@code counter} weight, from what it saw (fog-fair: nothing it could not see counts) and still remembers. Easy, below
 * Normal, does not counter at all.
 */
class CounterCompositionTest {
    private static final TemplateId CENTRE = new TemplateId("strategos:building/civic_centre");
    private static final TemplateId ARCHER = new TemplateId("strategos:unit/archer");
    private static final TemplateId HORSEMAN = new TemplateId("strategos:unit/horseman");
    private static final int LINE = 400;

    private static int[] mix(int spear, int archer, int horse) {
        return new int[] {0, spear, archer, horse};
    }

    @Test
    void aMajorityClassGetsItsCountersShareAndTheLineStaysSpearmen() {
        // spearmen are countered by archers, archers by horsemen, horsemen by spearmen
        assertThat(Composition.shares(mix(6, 2, 1), LINE, 1.0))
                .as("a spearmen majority: the share outside the line goes to archers")
                .containsExactly(400, 600, 0);
        assertThat(Composition.shares(mix(1, 6, 2), LINE, 1.0))
                .as("an archer majority: horsemen")
                .containsExactly(400, 0, 600);
        assertThat(Composition.shares(mix(1, 2, 6), LINE, 1.0))
                .as("a horsemen majority: spearmen, line and counter together")
                .containsExactly(1000, 0, 0);
    }

    @Test
    void theWeightMovesTheSharesFromTheProportionalMixTowardTheMajorityCounter() {
        long[] none = Composition.shares(mix(6, 2, 1), LINE, 0);
        long[] half = Composition.shares(mix(6, 2, 1), LINE, 0.5);
        long[] full = Composition.shares(mix(6, 2, 1), LINE, 1.0);
        assertThat(none)
                .as("weight 0 is AI-03's mix: each class countered in its proportion")
                .containsExactly(467, 400, 133);
        assertThat(half[1]).isBetween(none[1] + 1, full[1] - 1);
        assertThat(half[0] + half[1] + half[2]).isEqualTo(1000);
        assertThat(Composition.shares(mix(0, 0, 0), LINE, 1.0))
                .as("none seen: spearmen")
                .containsExactly(1000, 0, 0);
        assertThat(Composition.shares(mix(3, 3, 0), LINE, 1.0))
                .as("a tie goes to the lowest role")
                .containsExactly(400, 600, 0);
    }

    private SimHarness harness(boolean explored) {
        SimHarness h = SimHarness.builder()
                .size(200, 200)
                .yBand(0, 8, 1)
                .factions(2)
                .rules(explored ? MatchRules.DEFAULTS.withPlay(HeadlessMatch.EXPLORED) : MatchRules.DEFAULTS)
                .build();
        h.publishAll(VoxelFixtures.flat(200, 200, 8, 1));
        h.step();
        h.submit(PlayerSlot.ADMIN, new SpawnBuilding(CENTRE, new FactionSlot(0), 20, 20, 0));
        h.step();
        h.submit(PlayerSlot.ADMIN, new SpawnBuilding(CENTRE, new FactionSlot(1), 170, 170, 0));
        h.step();
        return h;
    }

    private static void spawn(SimHarness h, TemplateId t, double x, double z, int n) {
        h.submit(PlayerSlot.ADMIN, new SpawnUnits(t, new FactionSlot(1), new Vec2d(x, z), n, 3));
        h.step();
    }

    private static final StrategyScript BATTLE = StrategyScript.parse("{\"maxWorkers\":0,\"ratio\":{},\"build\":[],"
            + "\"attack\":{\"first\":600,\"every\":600},\"battle\":{\"replan\":1200,\"line\":" + LINE + "}}");

    private static long[] wanted(AiMemory m) {
        return new long[] {
            Composition.want(m, AiView.ROLE_SPEAR),
            Composition.want(m, AiView.ROLE_ARCHER),
            Composition.want(m, AiView.ROLE_HORSE)
        };
    }

    @Test
    void aSeenMajorityShapesWhatIsTrainedAndIsRememberedOutOfSight() {
        SimHarness h = harness(true);
        spawn(h, TemplateSet.INFANTRY, 100, 100, 2);
        spawn(h, ARCHER, 100, 100, 7);
        AiMemory m = new AiMemory();
        AiView view = new AiView(h.core().queries(), 0, new AiBudget(AiBudget.CAP));
        Composition.observe(view, m);
        Composition.replan(view, BATTLE.battle(), 1.0, m);
        assertThat(wanted(m))
                .as("archers are the majority: horsemen, over the spearmen's line")
                .containsExactly(400, 0, 600);

        // nothing is in sight a re-plan later (the same memory, a view of a world where the enemy is not seen): the
        // sighting stands
        AiMemory remembering = new AiMemory();
        remembering.set(Slots.SEEN_MIX, m.get(Slots.SEEN_MIX));
        SimHarness fogged = harness(false);
        AiView blind = new AiView(fogged.core().queries(), 0, new AiBudget(AiBudget.CAP));
        Composition.observe(blind, remembering);
        Composition.replan(blind, BATTLE.battle(), 1.0, remembering);
        assertThat(wanted(remembering)).as("remembered, not forgotten").containsExactly(400, 0, 600);
    }

    @Test
    void whatIsNotSeenIsNotCountered() {
        SimHarness h = harness(false); // the enemy stands 100+ blocks away under fog
        spawn(h, HORSEMAN, 170, 150, 9);
        AiMemory m = new AiMemory();
        AiView view = new AiView(h.core().queries(), 0, new AiBudget(AiBudget.CAP));
        Composition.observe(view, m);
        Composition.replan(view, BATTLE.battle(), 1.0, m);
        assertThat(m.get(Slots.SEEN_MIX))
                .as("nothing of the enemy's was in sight")
                .isZero();
        assertThat(wanted(m)).as("so spearmen alone").containsExactly(1000, 0, 0);
    }

    @Test
    void theLevelsSetTheWeightAndEasyDoesNotCounter() {
        String skirmish = HeadlessMatch.read("ai/skirmish.json");
        StrategyScript easy = StrategyScript.parse(Levels.resolve(skirmish, "easy"));
        assertThat(easy.plans().counter()).as("below Normal: none").isZero();
        assertThat(easy.battle().replan())
                .as("T17: Easy plays Normal's fight to finish, so it re-plans what it trains as Normal does (was 0)")
                .isEqualTo(StrategyScript.parse(Levels.resolve(skirmish, "normal"))
                        .battle()
                        .replan());
        assertThat(StrategyScript.parse(Levels.resolve(skirmish, "normal"))
                        .plans()
                        .counter())
                .as("Normal counters at half weight (M11 §2.8)")
                .isEqualTo(0.5);
        assertThat(StrategyScript.parse(Levels.resolve(skirmish, "hard"))
                        .plans()
                        .counter())
                .isEqualTo(1.0);
    }
}
