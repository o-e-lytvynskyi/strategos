package dev.strategos.core.sim.ai.attack;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.protocol.AnnounceWave;
import dev.strategos.core.protocol.Command;
import dev.strategos.core.sim.ai.HeadlessMatch;
import dev.strategos.core.sim.ai.Slots;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * AI-12 (M11 T11): one seeded scene per plan type. A rush, a raid, the wave (attack) and an all-in each trigger on their
 * own conditions and are saved as a plan of their type, announced with their own lead time; the planner holds one plan
 * of a type and at most two together.
 */
class PlanTypesTest {
    private static final int SECOND = 20;

    private static AnnounceWave announcement(List<Command> sent) {
        return sent.stream()
                .filter(AnnounceWave.class::isInstance)
                .map(AnnounceWave.class::cast)
                .findFirst()
                .orElseThrow(() -> new AssertionError("nothing was announced"));
    }

    @Test
    void aRushIsTheFirstWaveOfAnOpeningThatTrainsEarlyAndGoesAtTheEnemysEconomy() {
        PlanScene s = new PlanScene(1, 1, PlanScene.PLANS);
        s.building(PlanScene.STOREHOUSE, 1, 100, 110);
        int[] soldiers = s.infantry(0, 25.5, 25.5, 32);
        s.wait(30);

        List<Command> sent = s.think();

        AttackPlan rush = s.plan(PlanType.RUSH);
        assertThat(rush).as("the first wave is a rush").isNotNull();
        assertThat(rush.state()).isEqualTo(PlanState.ANNOUNCED);
        assertThat(rush.members())
                .as("the soldiers the wave takes")
                .containsExactlyInAnyOrder(PlanScene.boxed(soldiers));
        assertThat(rush.retreat()).as("its type's threshold, in the record").isEqualTo(500);
        assertThat(announcement(sent).ticks()).as("the wave's own lead time").isEqualTo(30 * SECOND);
        assertThat(s.plan(PlanType.ATTACK)).isNull();

        s.wait(30 * SECOND + 5);
        s.think();

        AttackPlan out = s.plan(PlanType.RUSH);
        assertThat(out.state()).isEqualTo(PlanState.MARCHING);
        assertThat(out.targetX()).as("the enemy's storehouse, not its centre").isBetween(98, 106);
        assertThat(out.targetZ()).isBetween(108, 116);
        assertThat(out.launchStrength()).isPositive();
    }

    @Test
    void onlyTheFirstWaveOfAnEarlyOpeningIsARush() {
        PlanScene later = new PlanScene(1, 1, PlanScene.PLANS);
        later.infantry(0, 25.5, 25.5, 32);
        later.memory.set(Slots.WAVE, 1); // a wave has left already, the next is not due for ten minutes
        later.wait(30);
        later.think();
        assertThat(later.plan(PlanType.RUSH)).as("a later wave is never a rush").isNull();

        PlanScene late = new PlanScene(0, 1, PlanScene.PLANS);
        late.infantry(0, 25.5, 25.5, 32);
        late.wait(30);
        late.think();
        assertThat(late.plan(PlanType.RUSH)).as("the opening trains none early").isNull();
        assertThat(late.plan(PlanType.ATTACK)).isNotNull();

        PlanScene off = new PlanScene(1, 1, "{}");
        off.infantry(0, 25.5, 25.5, 32);
        off.wait(30);
        off.think();
        assertThat(off.plan(PlanType.RUSH)).as("a script without the rush").isNull();
        assertThat(off.plan(PlanType.ATTACK)).isNotNull();
    }

    @Test
    void everyPlansTelegraphIsAtLeastTheLevelsWarning() {
        String warned = PlanScene.PLANS.substring(0, PlanScene.PLANS.length() - 1) + ",\"warn\":45}";
        PlanScene raid = new PlanScene(0, 72_000, warned);
        raid.building(PlanScene.STOREHOUSE, 1, 60, 125);
        raid.infantry(0, 25.5, 25.5, 5);
        raid.wait(10 * SECOND);
        assertThat(announcement(raid.think()).ticks()).as("a raid's 15 s").isEqualTo(45 * SECOND);
        raid.wait(45 * SECOND);
        raid.think();
        assertThat(raid.plan(PlanType.RAID).state())
                .as("it waits the longer telegraph")
                .isEqualTo(PlanState.MARCHING);

        PlanScene rush = new PlanScene(1, 1, warned);
        rush.infantry(0, 25.5, 25.5, 32);
        rush.wait(30);
        assertThat(announcement(rush.think()).ticks())
                .as("a rush's wave's 30 s")
                .isEqualTo(45 * SECOND);
    }

    @Test
    void aRaidGoesAtAnExposedDropsiteWithAShortTelegraph() {
        PlanScene s = new PlanScene(0, 72_000, PlanScene.PLANS);
        s.building(PlanScene.STOREHOUSE, 1, 60, 125); // 60 blocks from the enemy's centre: out of its arrows
        int[] soldiers = s.infantry(0, 25.5, 25.5, 5);
        s.wait(10 * SECOND);

        List<Command> sent = s.think();

        AttackPlan raid = s.plan(PlanType.RAID);
        assertThat(raid).as("a raid is planned").isNotNull();
        assertThat(raid.state()).isEqualTo(PlanState.STAGING);
        assertThat(raid.members()).containsExactlyInAnyOrder(PlanScene.boxed(soldiers));
        assertThat(raid.targetX()).isBetween(58, 66);
        assertThat(raid.retreat()).as("an early retreat").isEqualTo(800);
        assertThat(announcement(sent).ticks()).as("15 seconds of telegraph").isEqualTo(15 * SECOND);
        assertThat(s.plan(PlanType.RUSH)).isNull();
    }

    @Test
    void noRaidAtADropsiteInsideTheEnemysArrowsOrBeforeItsWaitHasRun() {
        PlanScene s = new PlanScene(0, 72_000, PlanScene.PLANS);
        s.building(PlanScene.STOREHOUSE, 1, 105, 110); // 20 blocks from its centre
        s.infantry(0, 25.5, 25.5, 5);
        s.wait(10 * SECOND);
        s.think();
        assertThat(s.plan(PlanType.RAID))
                .as("a dropsite under the centre's arrows is no raid")
                .isNull();

        PlanScene soon = new PlanScene(0, 72_000, PlanScene.PLANS);
        soon.building(PlanScene.STOREHOUSE, 1, 60, 125);
        soon.infantry(0, 25.5, 25.5, 5);
        soon.wait(3 * SECOND);
        soon.think();
        assertThat(soon.plan(PlanType.RAID)).as("one every ten seconds at most").isNull();
    }

    @Test
    void theWaveIsTheAttackPlanOnItsSchedule() {
        PlanScene s = new PlanScene(0, 1, "{}");
        int[] soldiers = s.infantry(0, 25.5, 25.5, 32);
        s.wait(30);

        List<Command> sent = s.think();

        AttackPlan wave = s.plan(PlanType.ATTACK);
        assertThat(wave).isNotNull();
        assertThat(wave.state()).isEqualTo(PlanState.ANNOUNCED);
        assertThat(wave.members()).containsExactlyInAnyOrder(PlanScene.boxed(soldiers));
        assertThat(wave.retreat()).as("the script's battle retreat").isEqualTo(600);
        assertThat(announcement(sent).ticks()).as("the script's lead time").isEqualTo(30 * SECOND);
    }

    @Test
    void anAllInGoesWhenClearlyAheadAndLeavesItsHomeGuard() {
        PlanScene s = new PlanScene(0, 72_000, PlanScene.PLANS);
        int[] soldiers = s.infantry(0, 25.5, 25.5, 14);
        s.wait(5);
        s.memory.set(Slots.SEEN, 2); // two enemy soldiers were the most seen at once, a moment ago
        s.memory.set(Slots.SEEN_AT, s.h.tick() + 1);

        List<Command> sent = s.think();

        AttackPlan allIn = s.plan(PlanType.ALL_IN);
        assertThat(allIn).as("fourteen against two: clearly ahead").isNotNull();
        assertThat(allIn.state()).isEqualTo(PlanState.ANNOUNCED);
        assertThat(allIn.members())
                .as("everything but the four lowest handles, the home guard")
                .hasSize(10)
                .isSubsetOf(PlanScene.boxed(soldiers))
                .doesNotContain(soldiers[0], soldiers[1], soldiers[2], soldiers[3]);
        assertThat(allIn.retreat()).isEqualTo(300);
        assertThat(s.plan(PlanType.ATTACK))
                .as("the all-in is the wave that left")
                .isNull();
        assertThat(announcement(sent).ticks()).isEqualTo(30 * SECOND);
    }

    @Test
    void aRushThatIsDueAsAnAllInGoesAsAnAllInFromItsFirstThink() {
        AnnounceWave plain = allInAhead(0);
        AnnounceWave fromRush = allInAhead(1);
        assertThat(fromRush.x())
                .as("aimed and camped as the all-in, not at the enemy's economy")
                .isEqualTo(plain.x());
        assertThat(fromRush.z()).isEqualTo(plain.z());
    }

    /** The announcement of an all-in that is clearly ahead, in a scene with an exposed storehouse; {@code early} 1: the rush is on. */
    private static AnnounceWave allInAhead(int early) {
        PlanScene s = new PlanScene(early, 72_000, PlanScene.PLANS);
        s.building(PlanScene.STOREHOUSE, 1, 100, 30); // the enemy's economy, far off the line to its centre
        int[] soldiers = s.infantry(0, 25.5, 25.5, 14);
        s.wait(5);
        s.memory.set(Slots.SEEN, 2);
        s.memory.set(Slots.SEEN_AT, s.h.tick() + 1);
        List<Command> sent = s.think();
        AttackPlan allIn = s.plan(PlanType.ALL_IN);
        assertThat(allIn).as("fourteen against two: an all-in, rush or not").isNotNull();
        assertThat(allIn.members())
                .as("its home guard stays, once")
                .hasSize(10)
                .doesNotContain(soldiers[0], soldiers[1], soldiers[2], soldiers[3]);
        assertThat(s.plan(PlanType.RUSH)).isNull();
        return announcement(sent);
    }

    @Test
    void anAllInWaitsWhenTheEnemyIsNotClearlyBehind() {
        PlanScene s = new PlanScene(0, 72_000, PlanScene.PLANS);
        s.infantry(0, 25.5, 25.5, 14);
        s.wait(5);
        s.memory.set(Slots.SEEN, 8); // eight seen at once: 10 is not twice that
        s.memory.set(Slots.SEEN_AT, s.h.tick() + 1);
        s.think();
        assertThat(s.plan(PlanType.ALL_IN)).as("not ahead by the multiple").isNull();

        PlanScene blind = new PlanScene(0, 72_000, PlanScene.PLANS);
        blind.infantry(0, 25.5, 25.5, 14);
        blind.wait(5);
        blind.think();
        assertThat(blind.plan(PlanType.ALL_IN))
                .as("nothing of the enemy's army was ever seen")
                .isNull();

        PlanScene small = new PlanScene(0, 72_000, PlanScene.PLANS);
        small.infantry(0, 25.5, 25.5, 9); // fewer than the minimum once the guard stays
        small.wait(5);
        small.memory.set(Slots.SEEN, 1);
        small.memory.set(Slots.SEEN_AT, small.h.tick() + 1);
        small.think();
        assertThat(small.plan(PlanType.ALL_IN)).as("too few to go").isNull();
    }

    @Test
    void aRaidAndAnAllInUseOnlyWhatTheComputerHasSeen() {
        PlanScene raid = new PlanScene(0, 72_000, PlanScene.PLANS, HeadlessMatch.FOGGED);
        raid.building(PlanScene.STOREHOUSE, 1, 60, 125); // exposed, as in the raid's scene, but out of sight
        raid.infantry(0, 25.5, 25.5, 5);
        raid.wait(10 * SECOND);
        raid.think();
        assertThat(raid.plan(PlanType.RAID))
                .as("no raid at a dropsite the computer never saw")
                .isNull();

        PlanScene seen = new PlanScene(0, 72_000, PlanScene.PLANS);
        seen.infantry(0, 25.5, 25.5, 14);
        seen.infantry(1, 118.5, 118.5, 2);
        seen.wait(5);
        seen.think();
        assertThat(seen.plan(PlanType.ALL_IN))
                .as("fourteen against two in sight: clearly ahead")
                .isNotNull();

        PlanScene fogged = new PlanScene(0, 72_000, PlanScene.PLANS, HeadlessMatch.FOGGED);
        fogged.infantry(0, 25.5, 25.5, 14);
        fogged.infantry(1, 118.5, 118.5, 2); // the same army, out of sight
        fogged.wait(5);
        fogged.think();
        assertThat(fogged.plan(PlanType.ALL_IN))
                .as("an army never seen is no reason to go all in")
                .isNull();
    }

    @Test
    void aRaidAndTheWaveAreTheTwoAtOnceAndNeverTwoOfATypeAreHeld() {
        PlanScene s = new PlanScene(0, 1, PlanScene.PLANS);
        s.building(PlanScene.STOREHOUSE, 1, 60, 125);
        s.infantry(0, 25.5, 25.5, 5);
        s.wait(10 * SECOND);

        s.think(); // the raid takes the five; the wave (30 needed) has too few
        assertThat(s.state.plans()).hasSize(1);
        s.infantry(0, 25.5, 25.5, 32);
        s.wait(20);
        s.think(); // the wave musters beside the raid

        assertThat(s.state.plans()).as("a raid and a wave").hasSize(AttackPlan.MOST_AT_ONCE);
        assertThat(s.plan(PlanType.RAID)).isNotNull();
        assertThat(s.plan(PlanType.ATTACK)).isNotNull();
        assertThat(s.plan(PlanType.ATTACK).members())
                .as("the wave does not take the raid's units")
                .doesNotContainAnyElementsOf(s.plan(PlanType.RAID).members());
        s.wait(20 * 20);
        s.think();
        assertThat(s.state.plans()).extracting(r -> r.type()).doesNotHaveDuplicates();
    }
}
