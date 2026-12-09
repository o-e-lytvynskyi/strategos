package dev.strategos.core.sim;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import dev.strategos.core.protocol.FormationMove;
import dev.strategos.core.protocol.FormationShape;
import dev.strategos.core.protocol.QueueMode;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.shared.Victory;
import dev.strategos.core.sim.formation.FormationController;
import dev.strategos.core.sim.nav.AbstractTravel;
import dev.strategos.core.sim.nav.MobilityClass;
import dev.strategos.core.sim.nav.PageBuilder;
import dev.strategos.core.sim.nav.PageCoord;
import dev.strategos.core.sim.space.ChunkMask;
import dev.strategos.core.testkit.SimHarness;
import dev.strategos.core.testkit.VoxelFixtures;
import dev.strategos.core.testkit.VoxelWorld;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * M13 T11, CORE-09: a formation ordered across pages the core holds only as summaries marches to the edge of them,
 * its members cross together at the formation's speed, and the first to land moves its anchor on: it arrives within
 * 10 % of the time the same march takes over resident pages, and holds its shape.
 */
final class FormationCrossingTest {
    private static final int PAGES_X = 44;
    private static final int PAGES_Z = 4;
    private static final int SIZE_X = PAGES_X * ChunkMask.CHUNK;
    private static final int SIZE_Z = PAGES_Z * ChunkMask.CHUNK;
    private static final FactionSlot F0 = new FactionSlot(0);
    private static final Vec2d START = new Vec2d(8.5, 8.5);
    private static final Vec2d GOAL = new Vec2d((PAGES_X - 1) * 16 + 6.5, 6.5);
    private static final int MEMBERS = 12;

    private static SimHarness scene(int cap) {
        MatchBounds bounds = new MatchBounds(SIZE_X, SIZE_Z, 0, 16, 1.0, ChunkMask.full(PAGES_X, PAGES_Z));
        MatchRules rules = MatchRules.DEFAULTS
                .withPlay(new PlayRules(Victory.NONE, false, true, false))
                .withResidentPages(cap);
        SimHarness h = SimHarness.builder().bounds(bounds).rules(rules).build();
        h.publishAll(world());
        h.spawn(F0, new Vec2d(2.5, 14.5), 1, 0);
        h.spawn(F0, new Vec2d((PAGES_X - 1) * 16 + 14.5, 14.5), 1, 0);
        h.runTicks(10);
        return h;
    }

    private static VoxelWorld world() {
        return VoxelFixtures.flat(SIZE_X, SIZE_Z, 16, 1);
    }

    /**
     * The adapter serves the follow tickets of the pages around the arrival: the page's chunk and the one each side (a
     * ticket's 3 x 3 chunks), where the places of the arrived formation lie. Those of the pages across which it travels
     * abstractly wait.
     */
    private static void serveArrival(SimHarness h, int[] seen, Set<Integer> served) {
        List<PageWanted> wanted = h.events(PageWanted.class);
        for (PageWanted w : wanted.subList(seen[0], wanted.size())) {
            if (w.follow() && w.px() >= PAGES_X - 8) {
                for (int px = w.px() - 1; px <= w.px() + 1; px++) {
                    if (px < PAGES_X && served.add(px)) {
                        PageBuilder builder = new PageBuilder(MobilityClass.INFANTRY);
                        PageCoord page = new PageCoord(px, 0);
                        h.publish(TerrainPage.build(page, world().slice(page), builder));
                    }
                }
            }
        }
        seen[0] = wanted.size();
    }

    private static boolean allIdle(SimHarness h, int[] units) {
        for (int u : units) {
            if (h.queries().unit(u).state() != UnitState.IDLE) {
                return false;
            }
        }
        return true;
    }

    /** Ticks from the order until every member stands idle, or -1. */
    private static long march(SimHarness h, int[] units, int max) {
        long from = h.tick();
        h.submit(PlayerSlot.ADMIN, new FormationMove(UnitSet.of(units), GOAL, FormationShape.BOX, QueueMode.REPLACE));
        return h.runUntil(() -> allIdle(h, units) && h.tick() > from + 10, max) ? h.tick() - from : -1;
    }

    @Test
    @Tag("slow")
    void aFormationAcrossFortyNonResidentPagesArrivesWhenTheMarchOverResidentPagesWouldAndReforms() {
        SimHarness crossing = scene(64);
        MatchState s = KernelAccess.state(crossing.core());
        AbstractTravel travel = s.abstractTravel();
        int[] units = crossing.spawn(F0, START, MEMBERS, 2.0);
        boolean[] abstractSeen = new boolean[1];
        boolean[] partial = new boolean[1];
        int[] seen = {crossing.events(PageWanted.class).size()};
        Set<Integer> served = new HashSet<>();
        long from = crossing.tick();
        crossing.submit(
                PlayerSlot.ADMIN, new FormationMove(UnitSet.of(units), GOAL, FormationShape.BOX, QueueMode.REPLACE));
        boolean arrived = crossing.runUntil(
                () -> {
                    for (int u : units) {
                        abstractSeen[0] |= travel.active(Handle.index(u));
                    }
                    serveArrival(crossing, seen, served);
                    int abstractNow = 0;
                    int landed = 0;
                    for (int u : units) {
                        if (travel.active(Handle.index(u))) {
                            abstractNow++;
                        } else if (abstractSeen[0]) {
                            landed++;
                        }
                    }
                    partial[0] |= abstractNow > 0 && landed > 0;
                    return abstractSeen[0] && allIdle(crossing, units) && crossing.tick() > from + 10;
                },
                20_000);
        long crossingTicks = crossing.tick() - from;
        assertThat(arrived).as("the formation arrived").isTrue();
        assertThat(abstractSeen[0]).as("its members travelled abstractly").isTrue();
        assertThat(partial[0])
                .as("some members landed while others still crossed")
                .isTrue();
        FormationController c = s.play().formations().at(0);
        assertThat(c.holding()).as("it holds its shape").isTrue();
        for (int k = 0; k < c.size(); k++) {
            UnitView v = crossing.queries().unit(c.member(k));
            assertThat(Math.hypot(v.x() - c.slotX(k), v.z() - c.slotZ(k)))
                    .as("member %d stands at its place", k)
                    .isLessThan(2.5);
        }
        assertThat(Math.hypot(c.anchorX() - GOAL.x(), c.anchorZ() - GOAL.z()))
                .as("the anchor stands near the goal")
                .isLessThan(8);

        SimHarness resident = scene(4096);
        int[] units2 = resident.spawn(F0, START, MEMBERS, 2.0);
        long residentTicks = march(resident, units2, 20_000);
        assertThat(residentTicks).as("the all-resident march arrives").isPositive();
        System.out.printf(
                "T11 MEASUREMENT: formation crossing %d ticks, all-resident %d ticks%n", crossingTicks, residentTicks);
        assertThat((double) crossingTicks).isCloseTo((double) residentTicks, within(residentTicks * 0.10));
    }

    @Test
    @Tag("slow")
    void aMemberDyingMidCrossingLeavesTheRestToArriveAndHold() {
        SimHarness h = scene(64);
        MatchState s = KernelAccess.state(h.core());
        AbstractTravel travel = s.abstractTravel();
        int[] units = h.spawn(F0, START, MEMBERS, 2.0);
        int[] seen = {h.events(PageWanted.class).size()};
        Set<Integer> served = new HashSet<>();
        h.submit(PlayerSlot.ADMIN, new FormationMove(UnitSet.of(units), GOAL, FormationShape.BOX, QueueMode.REPLACE));
        assertThat(h.runUntil(() -> travel.active(Handle.index(units[0])), 2_000))
                .isTrue();
        h.runTicks(400);
        assertThat(travel.active(Handle.index(units[5]))).as("still crossing").isTrue();
        h.damage(new ExternalDamage(units[5], ExternalDamage.Kind.LETHAL, 0, ExternalDamage.SourceKind.NONE));
        h.runTicks(25);
        assertThat(h.queries().unit(units[5])).as("the member is dead").isNull();
        assertThat(travel.has(Handle.index(units[5])))
                .as("and holds no stretch")
                .isFalse();
        int[] rest = new int[MEMBERS - 1];
        for (int k = 0, n = 0; k < MEMBERS; k++) {
            if (k != 5) {
                rest[n++] = units[k];
            }
        }
        boolean arrived = h.runUntil(
                () -> {
                    serveArrival(h, seen, served);
                    return allIdle(h, rest);
                },
                20_000);
        assertThat(arrived).as("the others arrive").isTrue();
        FormationController c = s.play().formations().at(0);
        assertThat(c.size()).isEqualTo(MEMBERS - 1);
        assertThat(c.holding()).isTrue();
        for (int k = 0; k < c.size(); k++) {
            UnitView v = h.queries().unit(c.member(k));
            assertThat(Math.hypot(v.x() - c.slotX(k), v.z() - c.slotZ(k))).isLessThan(2.5);
        }
    }
}
