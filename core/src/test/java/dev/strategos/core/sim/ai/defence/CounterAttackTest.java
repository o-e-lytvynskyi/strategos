package dev.strategos.core.sim.ai.defence;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.protocol.AnnounceWave;
import dev.strategos.core.protocol.AttackMove;
import dev.strategos.core.protocol.Command;
import dev.strategos.core.sim.ai.HeadlessMatch;
import dev.strategos.core.sim.ai.attack.PlanState;
import dev.strategos.core.sim.ai.attack.PlanType;
import dev.strategos.core.sim.ai.board.ArmyRecord;
import dev.strategos.core.sim.ai.board.PlanRecord;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

/**
 * AI-13 (M11 T12): an army that beat its threat off and stands at least {@code counter} times the strength of what is
 * left of it is offered to the attack manager, which makes it a raid at the nearest enemy building known, telegraphed as
 * any raid (the level's warning holds); {@code counter} 0, a small army, no building known or a raid already out
 * make no raid.
 */
class CounterAttackTest {
    private static @Nullable PlanRecord raid(DefenceScene s) {
        for (PlanRecord r : s.state.plans()) {
            if (r.type() == PlanType.RAID.code()) {
                return r;
            }
        }
        return null;
    }

    /** Three raiders at (20, {@code x}), at the door of the second base, beaten off by an army of six; the think that disbands the army. */
    private static List<Command> beatenOff(DefenceScene s, double x) {
        s.secondBase();
        int[] enemy = s.infantry(2, 20, x, 3);
        s.infantry(0, 20, 92, 10);
        s.thinkDefence();
        assertThat(s.army(1).members()).as("six answer three").hasSize(6);
        long seen = s.h.tick();
        s.kill(enemy);
        while (s.h.tick() < seen + 100) {
            s.h.step();
        }
        return s.think();
    }

    @Test
    void aBeatenThreatsArmyBecomesARaidAnnouncedBeforeItMarches() {
        DefenceScene s = new DefenceScene();
        s.secondBase();
        s.infantry(2, 20, 125, 3);
        s.infantry(0, 20, 92, 10);
        s.thinkDefence();
        ArmyRecord army = s.army(1);
        long seen = s.h.tick();
        s.kill(s.board.threats().get(0).members().stream()
                .mapToInt(Integer::intValue)
                .toArray());
        while (s.h.tick() < seen + 99) {
            s.h.step();
        }
        s.think();
        assertThat(raid(s)).as("99 ticks on the threat is still not given up").isNull();
        s.h.step();

        List<Command> sent = s.think();

        assertThat(s.state.armies()).as("the army is disbanded").isEmpty();
        PlanRecord plan = raid(s);
        assertThat(plan).as("the army is a raid").isNotNull();
        assertThat(plan.state()).as("announced before it marches").isEqualTo(PlanState.STAGING.code());
        assertThat(plan.members()).containsExactlyInAnyOrderElementsOf(army.members());
        assertThat(plan.targetX())
                .as("the enemy's centre, the nearest building known")
                .isBetween(115, 125);
        assertThat(plan.targetZ()).isBetween(115, 125);
        assertThat(sent.stream()
                        .filter(AnnounceWave.class::isInstance)
                        .map(AnnounceWave.class::cast)
                        .findFirst()
                        .orElseThrow()
                        .ticks())
                .as("the level's warning of 30 seconds holds")
                .isEqualTo(30 * 20);

        s.wait(30 * 20 - 2);
        s.think();
        assertThat(raid(s).state()).as("still waiting out the telegraph").isEqualTo(PlanState.STAGING.code());
        s.wait(2);
        List<Command> marching = s.think();
        assertThat(raid(s).state()).isEqualTo(PlanState.MARCHING.code());
        assertThat(marching).anyMatch(AttackMove.class::isInstance);
    }

    @Test
    void aCounterOfZeroTurnsItOff() {
        DefenceScene s = new DefenceScene("{\"counter\":0}", 0, HeadlessMatch.EXPLORED);
        beatenOff(s, 125);
        assertThat(s.state.armies()).isEmpty();
        assertThat(raid(s)).isNull();
    }

    @Test
    void anArmySmallerThanARaidMakesNone() {
        DefenceScene s = new DefenceScene();
        s.secondBase();
        int[] enemy = s.infantry(2, 20, 125, 1);
        s.infantry(0, 20, 92, 10);
        s.thinkDefence();
        assertThat(s.army(1).members()).as("two answer one").hasSize(2);
        long seen = s.h.tick();
        s.kill(enemy);
        while (s.h.tick() < seen + 100) {
            s.h.step();
        }
        s.think();
        assertThat(s.state.armies()).isEmpty();
        assertThat(raid(s)).as("under the raid's four").isNull();
    }

    @Test
    void noRaidWhenNoEnemyBuildingIsKnown() {
        DefenceScene s = new DefenceScene("", DefenceScene.PLANS, 0, HeadlessMatch.FOGGED);
        beatenOff(s, 106); // in our sight
        assertThat(s.state.armies()).isEmpty();
        assertThat(raid(s)).as("the enemy's centre was never seen").isNull();
    }

    @Test
    void aRaidAlreadyOutTakesTheOfferInstead() {
        DefenceScene s = new DefenceScene();
        int[] out = s.infantry(0, 8, 8, 1);
        s.plan(PlanType.RAID.code(), PlanState.STAGING.code(), List.of(out[0]));
        beatenOff(s, 125);
        assertThat(s.state.armies()).isEmpty();
        assertThat(raid(s).members()).as("the raid out is the one planned").containsExactly(out[0]);
        assertThat(s.board.counterOffer()).as("offered, and lapsed").isNotNull();
    }
}
