package dev.strategos.core.sim;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.protocol.AttackMove;
import dev.strategos.core.protocol.Move;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.shared.Victory;
import dev.strategos.core.sim.move.FollowRanking;
import dev.strategos.core.sim.nav.AbstractTravel;
import dev.strategos.core.sim.nav.MobilityClass;
import dev.strategos.core.sim.nav.PageBuilder;
import dev.strategos.core.sim.nav.PageCoord;
import dev.strategos.core.sim.space.ChunkMask;
import dev.strategos.core.testkit.SimHarness;
import dev.strategos.core.testkit.VoxelFixtures;
import dev.strategos.core.testkit.VoxelWorld;
import java.util.BitSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * M13 T11, CORE-09 3: moving groups across pages the core holds only as summaries get follow wants for at most {@code
 * followTickets} groups at any tick, ranked attack orders first, then the larger group, then the lower id; a group
 * whose page came back yields its slot to the next one; and a match with no stretch to follow ranks nothing.
 *
 * <p>The scene is T10's: a strip of 44 x 4 pages of flat ground, a resident cap of 64, a sentinel on the first and the
 * last page of row 0, and the 42 pages between them evicted.
 */
final class FollowTicketCapTest {
    private static final int PAGES_X = 44;
    private static final int PAGES_Z = 4;
    private static final int SIZE_X = PAGES_X * ChunkMask.CHUNK;
    private static final int SIZE_Z = PAGES_Z * ChunkMask.CHUNK;
    private static final FactionSlot F0 = new FactionSlot(0);
    private static final int GROUPS = 30;

    private static MatchRules rules(int followTickets) {
        return MatchRules.DEFAULTS
                .withPlay(new PlayRules(Victory.NONE, false, true, false))
                .withResidentPages(64)
                .withFollowTickets(followTickets);
    }

    private static VoxelWorld world() {
        return VoxelFixtures.flat(SIZE_X, SIZE_Z, 16, 1);
    }

    private static SimHarness scene(int followTickets) {
        MatchBounds bounds = new MatchBounds(SIZE_X, SIZE_Z, 0, 16, 1.0, ChunkMask.full(PAGES_X, PAGES_Z));
        SimHarness h =
                SimHarness.builder().bounds(bounds).rules(rules(followTickets)).build();
        h.publishAll(world());
        h.spawn(F0, new Vec2d(2.5, 14.5), 1, 0);
        h.spawn(F0, new Vec2d((PAGES_X - 1) * 16 + 14.5, 14.5), 1, 0);
        h.runTicks(10);
        return h;
    }

    private static MatchState state(SimHarness h) {
        return KernelAccess.state(h.core());
    }

    /** The follow wants a tick emitted, as page indices (row 0, so the page's x). */
    private static Set<Integer> followPages(List<PageWanted> wanted, int from) {
        Set<Integer> pages = new HashSet<>();
        for (PageWanted w : wanted.subList(from, wanted.size())) {
            if (w.follow()) {
                pages.add(w.pz() * PAGES_X + w.px());
            }
        }
        return pages;
    }

    /** Whether group {@code a} of {@code r} goes before {@code b} by the rule of the spec. */
    private static boolean before(FollowRanking r, int a, int b) {
        if (r.groupBlocked(a) != r.groupBlocked(b)) {
            return r.groupBlocked(a);
        }
        if (r.groupAttack(a) != r.groupAttack(b)) {
            return r.groupAttack(a);
        }
        if (r.groupSize(a) != r.groupSize(b)) {
            return r.groupSize(a) > r.groupSize(b);
        }
        return r.groupId(a) < r.groupId(b);
    }

    @Test
    @Tag("slow")
    void thirtyMovingGroupsNeverHoldMoreFollowWantsThanTheCapAndRankByTheRule() {
        int cap = MatchRules.DEFAULT_FOLLOW_TICKETS;
        SimHarness h = scene(cap);
        MatchState s = state(h);
        for (int g = 0; g < GROUPS; g++) {
            int size = 2 + g % 5;
            int[] units = h.spawn(F0, new Vec2d(3.5 + g % 6 * 2, 3.5 + g / 6 * 2), size, 1.0);
            Vec2d goal = new Vec2d((25 + g % 18) * 16 + 6.5, 6.5);
            h.submit(
                    PlayerSlot.ADMIN,
                    g % 5 == 0 ? AttackMove.replace(UnitSet.of(units), goal) : Move.replace(UnitSet.of(units), goal));
        }
        FollowRanking probe = new FollowRanking(); // the same ranking on the same state, to read its order
        BitSet drained = new BitSet();
        int maxGroups = 0;
        int maxGranted = 0;
        boolean attackGranted = false;
        for (int t = 0; t < 1_800; t++) {
            int before = h.events(PageWanted.class).size();
            h.step();
            assertThat(followPages(h.events(PageWanted.class), before).size())
                    .as("follow pages wanted at tick %d", h.tick())
                    .isLessThanOrEqualTo(cap);
            probe.rank(s);
            s.terrain().drainFollowPages(drained);
            drained.clear();
            Set<Integer> pages = new HashSet<>();
            boolean ungranted = false;
            for (int g = 0; g < probe.groups(); g++) {
                if (!probe.granted(g)) {
                    ungranted = true;
                    continue;
                }
                pages.add(probe.groupPage(g));
                attackGranted |= probe.groupAttack(g);
                for (int o = 0; o < probe.groups(); o++) {
                    if (!probe.granted(o)) {
                        assertThat(before(probe, o, g))
                                .as("tick %d: ungranted group %d goes before granted group %d", h.tick(), o, g)
                                .isFalse();
                    }
                }
            }
            int granted = pages.size();
            assertThat(granted).isLessThanOrEqualTo(cap);
            if (ungranted) {
                assertThat(granted).as("the cap is filled while groups wait").isEqualTo(cap);
            }
            maxGroups = Math.max(maxGroups, probe.groups());
            maxGranted = Math.max(maxGranted, granted);
        }
        assertThat(maxGroups).as("groups ranked at once").isGreaterThan(cap + 10);
        assertThat(maxGranted)
                .as("pages granted at once; groups on one corridor share")
                .isBetween(3, cap);
        assertThat(attackGranted).as("an attack order won a slot").isTrue();
    }

    @Test
    @Tag("slow")
    void aGroupWhosePageCameBackYieldsItsSlotToTheNextOne() {
        SimHarness h = scene(2);
        MatchState s = state(h);
        AbstractTravel travel = s.abstractTravel();
        int[][] groups = new int[3][];
        for (int g = 0; g < 3; g++) { // three groups of 3, 2 and 1 units, each to a page of its own
            groups[g] = h.spawn(F0, new Vec2d(4.5 + g * 3, 8.5), 3 - g, 1.0);
            h.submit(PlayerSlot.ADMIN, Move.replace(UnitSet.of(groups[g]), new Vec2d((30 + g) * 16 + 8.5, 8.5)));
        }
        assertThat(h.runUntil(
                        () -> {
                            for (int[] group : groups) {
                                for (int u : group) {
                                    if (!travel.waiting(Handle.index(u))) {
                                        return false;
                                    }
                                }
                            }
                            return true;
                        },
                        20_000))
                .as("every group waits at its last portal")
                .isTrue();
        int before = h.events(PageWanted.class).size();
        h.runTicks(5);
        assertThat(followPages(h.events(PageWanted.class), before))
                .as("the two larger groups hold the two slots")
                .containsExactlyInAnyOrder(30, 31);

        PageBuilder builder = new PageBuilder(MobilityClass.INFANTRY);
        h.publish(TerrainPage.build(new PageCoord(30, 0), world().slice(new PageCoord(30, 0)), builder));
        h.runTicks(2);
        before = h.events(PageWanted.class).size();
        h.runTicks(5);
        assertThat(followPages(h.events(PageWanted.class), before))
                .as("page 30 is back; the third group takes the slot")
                .containsExactlyInAnyOrder(31, 32);
    }

    /** Spawns {@code count} units at ({@code x}, {@code z}), orders them to the page {@code px} of row {@code row}. */
    private static int[] send(SimHarness h, double x, double z, int count, int px, int row) {
        int[] units = h.spawn(F0, new Vec2d(x, z), count, 1.0);
        h.submit(PlayerSlot.ADMIN, Move.replace(UnitSet.of(units), new Vec2d(px * 16 + 6.5, row * 16 + 6.5)));
        return units;
    }

    @Test
    @Tag("slow")
    void aBlockedUnitIsGrantedAheadOfBiggerGroupsThatOnlyPrefetch() {
        SimHarness h = scene(2);
        MatchState s = state(h);
        AbstractTravel travel = s.abstractTravel();
        int[] lone = send(h, 4.5, 8.5, 1, 8, 0); // a short march to a page not held: it waits at its last portal
        assertThat(h.runUntil(() -> travel.waiting(Handle.index(lone[0])), 20_000))
                .isTrue();
        int[] bigA = send(h, 4.5, 4.5, 4, 35, 0); // two big groups march across the pages, the second later
        assertThat(h.runUntil(() -> travel.active(Handle.index(bigA[3])), 2_000))
                .isTrue();
        h.runTicks(300);
        int[] bigB = send(h, 4.5, 12.5, 4, 36, 0);
        assertThat(h.runUntil(() -> travel.active(Handle.index(bigB[3])), 2_000))
                .as("both big groups travel abstractly")
                .isTrue();
        int before = h.events(PageWanted.class).size();
        h.runTicks(5);
        assertThat(followPages(h.events(PageWanted.class), before))
                .as("the blocked lone unit's page is granted, one big group's next page beside it, the other waits")
                .contains(8)
                .hasSize(2);
        FollowRanking probe = new FollowRanking();
        probe.rank(s);
        s.terrain().drainFollowPages(new BitSet());
        assertThat(probe.groups()).isEqualTo(3);
        int blocked = 0;
        for (int g = 0; g < probe.groups(); g++) {
            if (probe.groupBlocked(g)) {
                blocked++;
                assertThat(probe.groupPage(g)).isEqualTo(8);
                assertThat(probe.granted(g)).isTrue();
            }
        }
        assertThat(blocked).isEqualTo(1);
    }

    @Test
    @Tag("slow")
    void groupsWantingTheSamePageShareOneSlot() {
        SimHarness h = scene(8);
        MatchState s = state(h);
        AbstractTravel travel = s.abstractTravel();
        int[][] corridor = new int[8][];
        for (int g = 0; g < 8; g++) { // eight groups of two, all to page 30
            corridor[g] = send(h, 4.5 + g, 4.5, 2, 30, 0);
        }
        int[] ninth = send(h, 4.5, 12.5, 1, 31, 0); // and a ninth to another page
        assertThat(h.runUntil(
                        () -> {
                            for (int[] group : corridor) {
                                for (int u : group) {
                                    if (!travel.waiting(Handle.index(u))) {
                                        return false;
                                    }
                                }
                            }
                            return travel.waiting(Handle.index(ninth[0]));
                        },
                        20_000))
                .as("all of them wait at their last portal")
                .isTrue();
        int before = h.events(PageWanted.class).size();
        h.runTicks(5);
        assertThat(followPages(h.events(PageWanted.class), before))
                .as("eight groups on one page cost one slot; the ninth gets its own")
                .containsExactlyInAnyOrder(30, 31);
    }

    @Test
    void anArenaRanksNothingAndWantsNothing() {
        SimHarness h = SimHarness.builder().size(64, 64).build();
        h.publishAll(VoxelFixtures.flat(64, 64, 16, 1));
        int[] units = h.spawn(F0, new Vec2d(8.5, 8.5), 4, 2.0);
        h.submit(PlayerSlot.ADMIN, Move.replace(UnitSet.of(units), new Vec2d(48.5, 48.5)));
        h.runTicks(300);
        assertThat(h.events(PageWanted.class)).isEmpty();
        assertThat(state(h).abstractTravel().empty()).isTrue();
    }
}
