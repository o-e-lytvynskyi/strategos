package dev.strategos.core.sim;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.protocol.Move;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.sim.nav.MobilityClass;
import dev.strategos.core.sim.nav.PageBuilder;
import dev.strategos.core.sim.nav.PageCoord;
import dev.strategos.core.sim.space.ChunkMask;
import dev.strategos.core.testkit.SimHarness;
import dev.strategos.core.testkit.VoxelFixtures;
import dev.strategos.core.testkit.VoxelWorld;
import org.junit.jupiter.api.Test;

/**
 * M13 T16b: a path request that finds its start page still pending on a paced grid is answered "ask again", never "no
 * path" (which ends the order): a unit ordered to a far, non-resident goal in the tick its own page is re-published
 * still goes on.
 */
final class PendingEndSearchTest {
    private static final int PAGES_X = 44;
    private static final int PAGES_Z = 4;
    private static final int SIZE_X = PAGES_X * ChunkMask.CHUNK;
    private static final int SIZE_Z = PAGES_Z * ChunkMask.CHUNK;
    private static final FactionSlot F0 = new FactionSlot(0);
    private static final int GOAL_PAGE = 20;
    private static final Vec2d GOAL = new Vec2d(GOAL_PAGE * 16 + 6.5, 6.5);

    private static VoxelWorld world() {
        return VoxelFixtures.flat(SIZE_X, SIZE_Z, 16, 1);
    }

    @Test
    void aPendingStartPageDelaysAFarOrderInsteadOfEndingIt() {
        MatchBounds bounds = new MatchBounds(SIZE_X, SIZE_Z, 0, 16, 1.0, ChunkMask.full(PAGES_X, PAGES_Z));
        SimHarness h = SimHarness.builder()
                .bounds(bounds)
                .rules(MatchRules.DEFAULTS.withResidentPages(64))
                .build();
        h.publishAll(world());
        h.spawn(F0, new Vec2d(2.5, 14.5), 1, 0);
        h.spawn(F0, new Vec2d((PAGES_X - 1) * 16 + 14.5, 14.5), 1, 0);
        int[] walker = h.spawn(F0, new Vec2d(8.5, 8.5), 1, 0);
        h.runTicks(10); // the pages between the sentinels are evicted: the goal's page is a summary
        assertThat(h.queries().pageState(GOAL_PAGE)).isEqualTo(MatchQueries.PageState.SUMMARY);

        VoxelWorld w = world();
        w.fill(12, 1, 3, 12, 3, 3, VoxelFixtures.SOLID); // a post on the walker's own page: it changes the page
        PageCoord start = new PageCoord(0, 0);
        h.publish(TerrainPage.build(start, w.slice(start), new PageBuilder(MobilityClass.INFANTRY)));
        h.submit(PlayerSlot.ADMIN, Move.replace(UnitSet.of(walker), GOAL));
        h.runTicks(1);
        assertThat(h.queries().surfaces().backlog()).as("the start page waits").isPositive();

        // the goal's page is a summary: the unit walks the coarse stretch up to it and waits for the page there
        boolean arrived = h.runUntil(() -> h.queries().unit(walker[0]).x() >= GOAL_PAGE * 16 - 1, 6000);
        assertThat(arrived).as("the unit went on towards the goal").isTrue();
    }

    /**
     * The same with every page resident (the default cap): the second level cannot answer from a pending page, the
     * flat search that stands in gives up at its cap, and that must not end the order either.
     */
    @Test
    void aPendingStartPageDelaysAFarOrderOverResidentPagesToo() {
        MatchBounds bounds = new MatchBounds(SIZE_X, SIZE_Z, 0, 16, 1.0, ChunkMask.full(PAGES_X, PAGES_Z));
        SimHarness h = SimHarness.builder().bounds(bounds).build();
        h.publishAll(world());
        int[] walker = h.spawn(F0, new Vec2d(8.5, 8.5), 1, 0);
        h.runTicks(10);
        VoxelWorld w = world();
        w.fill(12, 1, 3, 12, 3, 3, VoxelFixtures.SOLID);
        PageCoord start = new PageCoord(0, 0);
        h.publish(TerrainPage.build(start, w.slice(start), new PageBuilder(MobilityClass.INFANTRY)));
        Vec2d goal = new Vec2d((PAGES_X - 2) * 16 + 6.5, 6.5);
        h.submit(PlayerSlot.ADMIN, Move.replace(UnitSet.of(walker), goal));
        h.runTicks(1);
        assertThat(h.queries().surfaces().backlog()).as("the start page waits").isPositive();

        boolean arrived = h.runUntil(() -> Math.abs(h.queries().unit(walker[0]).x() - goal.x()) < 3, 12000);
        assertThat(arrived).as("the unit still arrives").isTrue();
    }
}
