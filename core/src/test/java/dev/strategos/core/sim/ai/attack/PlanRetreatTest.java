package dev.strategos.core.sim.ai.attack;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.protocol.Command;
import dev.strategos.core.protocol.Move;
import dev.strategos.core.sim.ai.Slots;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * AI-12 (M11 T11): a plan whose strength falls below its type's threshold of the enemy's seen near it falls back within
 * one think, through {@code Tactics.retreat}. Each type has its own threshold, in its record, and a retreated plan
 * hands its units back.
 */
class PlanRetreatTest {
    /** A raid out at (60, 60): {@code own} of ours there, the target far on, {@code enemy} enemy soldiers beside them. */
    private static PlanScene raidOut(int own, int enemy, int retreatPermille) {
        PlanScene s = new PlanScene(0, 72_000, PlanScene.PLANS);
        int[] ours = s.infantry(0, 60.5, 60.5, own);
        s.infantry(1, 66.5, 60.5, enemy);
        s.state.putPlan(new AttackPlan(
                        PlanType.RAID,
                        PlanState.MARCHING,
                        100,
                        110,
                        30,
                        30,
                        1,
                        1_000,
                        AttackPlan.members(ours),
                        retreatPermille)
                .record());
        s.memory.set(Slots.LAST_SORTIE, 1);
        return s;
    }

    private static boolean orderedHome(List<Command> sent, int member) {
        return sent.stream().anyMatch(c -> c instanceof Move m && m.units().contains(member));
    }

    @Test
    void aRaidBelowItsThresholdFallsBackWithinOneThink() {
        PlanScene s = raidOut(5, 7, 800); // 5 against 7: 0.71, under the raid's 0.8
        int member = s.plan(PlanType.RAID).members().get(0);

        List<Command> sent = s.think();

        AttackPlan raid = s.plan(PlanType.RAID);
        assertThat(raid).isNotNull();
        assertThat(raid.state())
                .as("it retreats in the think that saw the ratio")
                .isEqualTo(PlanState.RETREATING);
        assertThat(orderedHome(sent, member))
                .as("and its units are ordered home")
                .isTrue();
        assertThat(s.memory.get(Slots.RETREATS)).isEqualTo(1);
    }

    @Test
    void aRaidAboveItsThresholdFightsOn() {
        PlanScene s = raidOut(5, 6, 800); // 5 against 6: 0.83

        List<Command> sent = s.think();

        assertThat(s.plan(PlanType.RAID).state()).isEqualTo(PlanState.ENGAGED);
        assertThat(sent).as("no one is ordered home").noneMatch(c -> c instanceof Move);
    }

    @Test
    void theThresholdIsTheTypesOwn() {
        // the same 5 against 7 is a retreat at 0.8 and not at 0.5 (a rush's)
        PlanScene rush = raidOut(5, 7, 500);
        rush.think();
        assertThat(rush.plan(PlanType.RAID).state()).isEqualTo(PlanState.ENGAGED);
    }

    @Test
    void aWaveRetreatsByItsTypesThresholdAndAnAllInFightsOnAtTheSameRatio() {
        // 6 of ours against 10 of theirs, 60 blocks out: 0.6 x 10 = 6 is not above the attack's 0.6; 0.3 is the
        // all-in's
        for (PlanType type : new PlanType[] {PlanType.ATTACK, PlanType.ALL_IN}) {
            PlanScene s = new PlanScene(0, 72_000, PlanScene.PLANS);
            int[] ours = s.infantry(0, 60.5, 60.5, 16);
            s.infantry(1, 66.5, 60.5, 32);
            s.state.putPlan(new AttackPlan(
                            type,
                            PlanState.MARCHING,
                            120,
                            120,
                            30,
                            30,
                            1,
                            5_000,
                            AttackPlan.members(ours),
                            type == PlanType.ATTACK ? 600 : 300)
                    .record());
            s.memory.set(Slots.WAVE, 1);
            s.memory.set(Slots.FIGHT, 1);

            s.think();

            assertThat(s.plan(type)).as(type.name()).isNotNull();
            assertThat(s.plan(type).state())
                    .as("16 against 32 is 0.5: below the attack's 0.6, above the all-in's 0.3")
                    .isEqualTo(type == PlanType.ATTACK ? PlanState.RETREATING : PlanState.MARCHING);
        }
    }

    @Test
    void aRetreatedPlanReturnsItsUnitsAndGoesOnceTheyAreHome() {
        PlanScene s = new PlanScene(0, 72_000, PlanScene.PLANS);
        int[] ours = s.infantry(0, 24.5, 24.5, 4); // already home
        s.state.putPlan(new AttackPlan(
                        PlanType.RAID, PlanState.RETREATING, 100, 110, 30, 30, 1, 1_000, AttackPlan.members(ours), 800)
                .record());
        s.memory.set(Slots.LAST_SORTIE, 1);

        s.think();

        assertThat(s.plan(PlanType.RAID)).as("home: the plan is over").isNull();
        assertThat(s.memory.get(Slots.LAST_SORTIE)).as("its wait starts").isGreaterThan(1);
    }

    @Test
    void aRetreatThatCannotGetHomeEndsAfterItsTime() {
        PlanScene fresh = retreatingFar(0);
        fresh.think();
        assertThat(fresh.plan(PlanType.RAID))
                .as("just fell back, still far: the plan holds")
                .isNotNull();

        PlanScene stuck = retreatingFar(Sorties.RETREAT_FOR + 1);
        stuck.think();
        assertThat(stuck.plan(PlanType.RAID))
                .as("falling back longer than its time: over, its units free")
                .isNull();
    }

    /** A raid retreating for {@code ago} ticks with its four units still 80 blocks from home. */
    private static PlanScene retreatingFar(long ago) {
        PlanScene s = new PlanScene(0, 72_000, PlanScene.PLANS);
        s.wait((int) Sorties.RETREAT_FOR + 2);
        int[] ours = s.infantry(0, 100.5, 60.5, 4);
        s.state.putPlan(new AttackPlan(
                        PlanType.RAID,
                        PlanState.RETREATING,
                        100,
                        110,
                        30,
                        30,
                        s.h.tick() - ago,
                        1_000,
                        AttackPlan.members(ours),
                        800)
                .record());
        s.memory.set(Slots.LAST_SORTIE, 1);
        return s;
    }

    @Test
    void aPlanWhoseUnitsAreAllDeadIsOver() {
        PlanScene s = new PlanScene(0, 72_000, PlanScene.PLANS);
        s.state.putPlan(new AttackPlan(
                        PlanType.RAID, PlanState.MARCHING, 100, 110, 30, 30, 1, 1_000, List.of(9_990, 9_991), 500)
                .record());
        s.memory.set(Slots.LAST_SORTIE, 1);

        s.think();

        assertThat(s.plan(PlanType.RAID)).isNull();
    }
}
