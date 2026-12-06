package dev.strategos.core.sim.ai.defence;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.protocol.AttackMove;
import dev.strategos.core.protocol.Command;
import dev.strategos.core.sim.ai.HeadlessMatch;
import dev.strategos.core.sim.ai.Slots;
import dev.strategos.core.sim.ai.board.ArmyRecord;
import dev.strategos.core.sim.ai.board.Threat;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * AI-13.1 (M11 T12): a threat is answered by an army of the soldiers nearest it, at the configured ratio of its strength
 * (2.0 in our own land, 1.4 in an ally's), within one unit; the scout, the wounded and the units of the attack plans are
 * not taken while others are free; at most four armies stand and one is disbanded 100 ticks after its threat is gone.
 */
class DefenceRatioTest {
    /** The threat's units of strength a unit of ours is worth: infantry all, at full health. */
    private static int committed(DefenceScene s, int army) {
        return s.army(army).members().size();
    }

    private static double strength(DefenceScene s, ArmyRecord a) {
        return s.strengthOf(a.members().stream().mapToInt(Integer::intValue).toArray());
    }

    @Test
    void aThreatInOurOwnLandIsAnsweredAtTwiceItsStrengthWithinOneUnit() {
        for (int foes : new int[] {1, 3, 4, 6}) {
            DefenceScene s = new DefenceScene();
            s.secondBase();
            int[] enemy = s.infantry(2, 20, 125, foes);
            s.infantry(0, 20, 92, 16);
            s.thinkDefence();

            assertThat(s.state.armies()).as("%d foes", foes).hasSize(1);
            Threat threat = s.board.threats().get(0);
            assertThat(threat.ally()).isFalse();
            assertThat(threat.members()).containsExactlyInAnyOrder(DefenceScene.boxed(enemy));
            double unit = s.strengthOf(s.state.armies().get(0).members().get(0));
            double want = 2.0 * threat.strength() / 1_000.0;
            assertThat(strength(s, s.army(1)))
                    .as("%d foes: at least twice their strength", foes)
                    .isGreaterThanOrEqualTo(want - 1e-6);
            assertThat(committed(s, 1))
                    .as("%d foes: within one unit of ceil(2 x strength / unit)", foes)
                    .isBetween((int) Math.ceil(want / unit) - 1, (int) Math.ceil(want / unit) + 1);
        }
    }

    @Test
    void theSoldiersNearestTheThreatAreTheOnesCommittedAndAreSentAtItsNearestSoldier() {
        DefenceScene s = new DefenceScene();
        s.secondBase();
        int[] enemy = s.infantry(2, 20, 125, 2);
        int[] near = s.infantry(0, 20, 110, 4); // 4 are what twice two soldiers asks
        s.infantry(0, 20, 88, 8);
        List<Command> sent = s.thinkDefence();

        assertThat(s.army(1).members()).containsExactlyInAnyOrder(DefenceScene.boxed(near));
        List<AttackMove> moves = sent.stream()
                .filter(AttackMove.class::isInstance)
                .map(AttackMove.class::cast)
                .toList();
        assertThat(moves).hasSize(1);
        assertThat(moves.get(0).units().size()).isPositive();
        for (int k = 0; k < moves.get(0).units().size(); k++) {
            assertThat(near).contains(moves.get(0).units().get(k));
        }
        assertThat(moves.get(0).target().x()).isBetween(17.0, 23.0);
        assertThat(enemy).hasSize(2);
    }

    @Test
    void aThreatInAnAllysLandIsAnsweredAtOnePointFour() {
        DefenceScene s = new DefenceScene();
        s.infantry(2, 128, 40, 5); // by the ally's centre at (120, 20)
        s.infantry(0, 30, 30, 16); // 100 blocks off: within the 128 a soldier may be sent
        s.thinkDefence();

        Threat threat = s.board.threats().get(0);
        assertThat(threat.ally()).as("in the ally's land and not at ours").isTrue();
        double unit = s.strengthOf(s.state.armies().get(0).members().get(0));
        double want = 1.4 * threat.strength() / 1_000.0;
        assertThat(strength(s, s.army(1))).isGreaterThanOrEqualTo(want - 1e-6);
        assertThat(committed(s, 1)).isBetween((int) Math.ceil(want / unit) - 1, (int) Math.ceil(want / unit) + 1);
        assertThat(committed(s, 1)).as("seven of the sixteen, not ten").isLessThan(10);
    }

    @Test
    void aThreatWithinSixtyFourBlocksOfTheHomeCentreIsTheHomeDefencesAndNoArmys() {
        DefenceScene s = new DefenceScene();
        s.infantry(2, 62, 12, 3); // in our land, 41 blocks from the centre: not at the door
        s.infantry(0, 10, 10, 12);
        List<Command> sent = s.thinkDefence();

        assertThat(s.board.threats()).hasSize(1);
        assertThat(s.state.armies()).as("no army answers it").isEmpty();
        assertThat(sent).isEmpty();

        DefenceScene near = new DefenceScene();
        near.infantry(2, 40, 40, 3); // 28 blocks: the home base's fight, met by every soldier within 64
        near.infantry(0, 10, 10, 12);
        assertThat(near.thinkDefence()).as("the old defence commits").isNotEmpty();
        assertThat(near.state.armies()).as("and no army is raised").isEmpty();
    }

    @Test
    void aThreatAtASecondCentreIsMetByItsSoldiers() {
        DefenceScene s = new DefenceScene();
        s.building(0, 20, 100); // a second base, far from the home centre's 32
        s.wait(80);
        s.infantry(2, 20, 125, 3); // 25 from it, 105 from the first
        s.infantry(0, 20, 90, 12);
        s.thinkDefence();

        assertThat(s.memory.get(Slots.THREAT))
                .as("the home base is not in a fight")
                .isZero();
        assertThat(committed(s, 1)).as("twice three soldiers").isEqualTo(6);
    }

    @Test
    void theRatioIsTheScriptsAndNotAConstant() {
        DefenceScene s = new DefenceScene("{\"ratio\":3.0,\"allyRatio\":1.0}", 0, HeadlessMatch.EXPLORED);
        s.secondBase();
        s.infantry(2, 20, 125, 2);
        s.infantry(0, 20, 92, 16);
        s.thinkDefence();
        assertThat(committed(s, 1)).as("three times two soldiers").isEqualTo(6);
    }

    @Test
    void theScoutTheWoundedAndTheUnitsOfAttackPlansAreNotTakenWhileOthersAreFree() {
        DefenceScene s = new DefenceScene();
        s.infantry(2, 128, 40, 3); // in the ally's land: asks for five, and only four are free
        int[] mine = s.infantry(0, 30, 30, 7);
        s.memory.set(Slots.SCOUT_UNIT, mine[0]);
        s.wound(mine[1], 0.8); // 20 per cent left: under the 30 that fights
        s.plan(1, 1, List.of(mine[2])); // a raid staging
        s.thinkDefence();

        assertThat(s.army(1).members())
                .as("the four free ones, though five are asked: none of the scout, the wounded or the plan's")
                .containsExactlyInAnyOrder(mine[3], mine[4], mine[5], mine[6]);
    }

    @Test
    void planUnitsAtHomeAreTakenOnlyWhenNoSoldierIsFreeAndTheBasesValueIsAtStake() {
        DefenceScene s = new DefenceScene();
        s.secondBase();
        s.infantry(2, 20, 125, 2); // asks for four, at the second base
        int[] mine = s.infantry(0, 20, 92, 6);
        s.plan(1, 1, List.of(mine[0], mine[1], mine[2], mine[3], mine[4], mine[5])); // staging: not left home
        s.thinkDefence();
        assertThat(s.army(1).members())
                .as("no soldier is free and the threat is at the centre: the four nearest the threat")
                .hasSize(4)
                .isSubsetOf(mine[0], mine[1], mine[2], mine[3], mine[4], mine[5]);

        DefenceScene out = new DefenceScene();
        out.secondBase();
        out.infantry(2, 20, 125, 2);
        int[] away = out.infantry(0, 20, 92, 6);
        out.plan(1, 3, List.of(away[0], away[1], away[2], away[3], away[4], away[5])); // marching
        out.thinkDefence();
        assertThat(out.army(1).members())
                .as("a plan that has left keeps its units")
                .isEmpty();

        DefenceScene far = new DefenceScene();
        far.infantry(2, 128, 40, 2); // in the ally's land: nothing of ours is at stake
        int[] staged = far.infantry(0, 30, 30, 6);
        far.plan(1, 1, List.of(staged[0], staged[1], staged[2], staged[3], staged[4], staged[5]));
        far.thinkDefence();
        assertThat(far.army(1).members())
                .as("far from every centre: the plan keeps them")
                .isEmpty();
    }

    @Test
    void aSoldierBeyondOneHundredAndTwentyEightBlocksIsNotSent() {
        DefenceScene s = new DefenceScene();
        s.infantry(2, 128, 40, 2);
        int[] near = s.infantry(0, 20, 20, 2); // 108 blocks
        s.infantry(0, 20, 150, 8); // 150 blocks
        s.thinkDefence();
        assertThat(s.army(1).members()).containsExactlyInAnyOrder(DefenceScene.boxed(near));
    }

    @Test
    void atMostFourArmiesStandAndAnArmyIsDisbandedOneHundredTicksAfterItsThreatIsGone() {
        DefenceScene s = new DefenceScene();
        s.secondBase();
        int[][] spots = {{20, 128}, {48, 108}, {48, 88}, {4, 120}, {4, 86}};
        List<Integer> enemy = new ArrayList<>();
        for (int[] at : spots) {
            for (int h : s.infantry(2, at[0], at[1], 1)) {
                enemy.add(h);
            }
        }
        s.infantry(0, 20, 100, 20);
        s.thinkDefence();
        assertThat(s.board.threats()).as("five threats").hasSize(5);
        assertThat(s.state.armies()).as("four armies").hasSize(4);
        long raised = s.h.tick();

        s.kill(enemy.stream().mapToInt(Integer::intValue).toArray());
        while (s.h.tick() < raised + 99) {
            s.h.step();
        }
        s.thinkDefence();
        assertThat(s.board.threats()).isEmpty();
        assertThat(s.state.armies()).as("99 ticks on: still standing").hasSize(4);
        s.h.step();
        s.thinkDefence();
        assertThat(s.state.armies()).as("100 ticks on: disbanded").isEmpty();
    }
}
