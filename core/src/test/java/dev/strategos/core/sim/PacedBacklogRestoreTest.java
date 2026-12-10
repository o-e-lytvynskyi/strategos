package dev.strategos.core.sim;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.gson.JsonElement;
import com.mojang.serialization.Dynamic;
import com.mojang.serialization.JsonOps;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.Move;
import dev.strategos.core.protocol.SpawnUnits;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.sim.nav.MobilityClass;
import dev.strategos.core.sim.nav.NavContent;
import dev.strategos.core.sim.nav.PageBuilder;
import dev.strategos.core.sim.nav.PageCoord;
import dev.strategos.core.sim.nav.PageSummary;
import dev.strategos.core.sim.nav.PathStore;
import dev.strategos.core.sim.nav.SurfaceGrid;
import dev.strategos.core.sim.persist.MatchSnapshotCodec;
import dev.strategos.core.sim.persist.Migrations;
import dev.strategos.core.sim.space.ChunkMask;
import dev.strategos.core.testkit.SimHarness;
import dev.strategos.core.testkit.VoxelFixtures;
import dev.strategos.core.testkit.VoxelWorld;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

/**
 * M13 T16b: a masked match saved while its graphs still catch up with published pages (pending portals, dirty
 * clusters, the busy-tick count) restores with the same backlog and continues bit-identically; one saved with none
 * saves, hashes and restores as before.
 */
final class PacedBacklogRestoreTest {
    private static final int PAGES_X = 16;
    private static final int PAGES_Z = 8;
    private static final FactionSlot F0 = new FactionSlot(0);
    private static final int[][] BURST = {{3, 2}, {6, 4}, {9, 2}, {12, 5}, {4, 6}};

    private static VoxelWorld world() {
        return world(PAGES_X, PAGES_Z);
    }

    private static VoxelWorld world(int pagesX, int pagesZ) {
        return VoxelFixtures.flat(pagesX * 16, pagesZ * 16, 16, 1);
    }

    private static SimHarness scene() {
        return scene(PAGES_X, PAGES_Z);
    }

    /** 64 pages are the resident cap: a scene of 8 x 8 never evicts, which keeps a skipped publication stale. */
    private static SimHarness scene(int pagesX, int pagesZ) {
        MatchBounds bounds = new MatchBounds(pagesX * 16, pagesZ * 16, 0, 16, 1.0, ChunkMask.full(pagesX, pagesZ));
        SimHarness h = SimHarness.builder()
                .bounds(bounds)
                .rules(MatchRules.DEFAULTS.withResidentPages(MatchRules.MIN_RESIDENT_PAGES))
                .build();
        h.publishAll(world(pagesX, pagesZ));
        h.runTicks(5);
        return h;
    }

    /** Walls across the burst's pages, published as a re-capture of those pages. */
    private static void publishWalls(SimHarness h) {
        publishWalls(h, BURST);
    }

    private static void publishWalls(SimHarness h, int[][] pages) {
        publishWalls(h, pages, world());
    }

    private static void publishWalls(SimHarness h, int[][] pages, VoxelWorld w) {
        PageBuilder builder = new PageBuilder(MobilityClass.INFANTRY);
        for (int[] page : pages) {
            w.fill(page[0] * 16 + 7, 1, page[1] * 16, page[0] * 16 + 7, 4, page[1] * 16 + 11, VoxelFixtures.SOLID);
            PageCoord c = new PageCoord(page[0], page[1]);
            h.publish(TerrainPage.build(c, w.slice(c), builder));
        }
    }

    private static MatchState state(SimHarness h) {
        return KernelAccess.state(h.core());
    }

    private static SimHarness restoreOf(SimHarness live) {
        MatchSnapshot raw = live.core().snapshot();
        JsonElement json = MatchSnapshotCodec.encode(JsonOps.INSTANCE, raw);
        MatchSnapshot decoded = MatchSnapshotCodec.decode(
                        new Dynamic<>(JsonOps.INSTANCE, json), Migrations.production())
                .getOrThrow();
        assertThat(decoded).isEqualTo(raw);
        Map<Long, byte[]> slices = new TreeMap<>();
        Map<Integer, PageSummary> infantry = new TreeMap<>();
        Map<Integer, PageSummary> large = new TreeMap<>();
        Map<Integer, PageSummary> water = new TreeMap<>();
        MatchQueries q = live.queries();
        int total = (state(live).config().bounds().sizeX() / 16)
                * (state(live).config().bounds().sizeZ() / 16);
        for (int p = 0; p < total; p++) {
            MatchQueries.PageState st = q.pageState(p);
            if (st == MatchQueries.PageState.RESIDENT) {
                slices.put(q.pageSliceHash(p), q.pageSlice(p));
            } else if (st == MatchQueries.PageState.SUMMARY) {
                infantry.put(p, q.pageSummary(p, MobilityClass.INFANTRY));
                large.put(p, q.pageSummary(p, MobilityClass.LARGE));
                water.put(p, q.pageSummary(p, MobilityClass.NAVAL));
            }
        }
        SummarySource source = (page, mobility) -> (mobility == MobilityClass.INFANTRY
                        ? infantry
                        : mobility == MobilityClass.NAVAL ? water : large)
                .get(page);
        return SimHarness.restore(decoded, TemplateSet.builtin(), slices::get, source);
    }

    /** The queues and every page and cluster a search may use are the same in both grids. */
    private static void assertSameGraphs(SimHarness live, SimHarness restored, String when) {
        assertThat(NavContent.digest(restored.queries().surfaces()))
                .as("portals and clusters at %s", when)
                .isEqualTo(NavContent.digest(live.queries().surfaces()));
    }

    private static void assertSamePaths(SimHarness live, SimHarness restored, int[] unit, String when) {
        int i = Handle.index(unit[0]);
        PathStore a = state(live).paths();
        PathStore b = state(restored).paths();
        assertThat(b.status(i)).as("path status at %s", when).isEqualTo(a.status(i));
        assertThat(b.path(i).count())
                .as("waypoints at %s", when)
                .isEqualTo(a.path(i).count());
        for (int w = 0; w < a.path(i).count(); w++) {
            assertThat(b.path(i).x(w))
                    .as("waypoint %d x at %s", w, when)
                    .isEqualTo(a.path(i).x(w));
            assertThat(b.path(i).z(w))
                    .as("waypoint %d z at %s", w, when)
                    .isEqualTo(a.path(i).z(w));
        }
    }

    private static void assertSameFor(SimHarness live, SimHarness restored, int[] unit, int ticks) {
        for (int t = 0; t < ticks; t += 10) {
            live.runTicks(10);
            restored.runTicks(10);
            assertThat(restored.stateHash()).as("tick %d", live.tick()).isEqualTo(live.stateHash());
            assertThat(restored.queries().surfaces().backlog())
                    .as("backlog at tick %d", live.tick())
                    .isEqualTo(live.queries().surfaces().backlog());
            assertSameGraphs(live, restored, "tick " + live.tick());
        }
        assertSamePaths(live, restored, unit, "the end");
        int i = Handle.index(unit[0]);
        assertThat(state(restored).motion().x(i)).isEqualTo(state(live).motion().x(i));
        assertThat(state(restored).motion().z(i)).isEqualTo(state(live).motion().z(i));
    }

    @Test
    void aMatchSavedMidBacklogRestoresWithItAndContinuesIdentically() {
        SimHarness live = scene();
        int[] unit = live.spawn(F0, new Vec2d(8.5, 8.5), 1, 0);
        live.submit(PlayerSlot.ADMIN, Move.replace(UnitSet.of(unit), new Vec2d(PAGES_X * 16 - 8.5, 100.5)));
        int[] onWall = live.spawn(F0, new Vec2d(BURST[0][0] * 16 + 8.5, BURST[0][1] * 16 + 8.5), 1, 0);
        live.runTicks(3);
        publishWalls(live);
        live.submit(PlayerSlot.ADMIN, Move.replace(UnitSet.of(onWall), new Vec2d(PAGES_X * 16 - 8.5, 100.5)));
        live.runTicks(1);
        assertThat(live.queries().surfaces().backlog()).as("a backlog to save").isPositive();
        long before = live.stateHash();

        SimHarness restored = restoreOf(live);
        assertThat(restored.stateHash()).isEqualTo(before);
        assertThat(restored.queries().surfaces().backlog())
                .isEqualTo(live.queries().surfaces().backlog());
        assertSameGraphs(live, restored, "the restore");
        assertSamePaths(live, restored, onWall, "the restore (a path from a pending page)");
        assertSameFor(live, restored, unit, 600);
        assertSamePaths(live, restored, onWall, "the end (a path from a pending page)");
        assertThat(live.queries().surfaces().backlog()).as("settled in the end").isZero();
    }

    @Test
    void aMatchSavedWithNoBacklogSavesWithoutPacingStateAndContinuesIdentically() {
        SimHarness live = scene();
        int[] unit = live.spawn(F0, new Vec2d(8.5, 8.5), 1, 0);
        live.submit(PlayerSlot.ADMIN, Move.replace(UnitSet.of(unit), new Vec2d(PAGES_X * 16 - 8.5, 100.5)));
        live.runTicks(40);
        assertThat(live.queries().surfaces().backlog()).isZero();
        MatchSnapshot raw = live.core().snapshot();
        assertThat(raw.residency()).isNotNull();
        assertThat(raw.residency().nav()).as("nothing waits: nothing saved").isNull();

        SimHarness restored = restoreOf(live);
        assertThat(restored.stateHash()).isEqualTo(live.stateHash());
        assertSameFor(live, restored, unit, 300);
    }

    private static final TemplateId HORSEMAN = new TemplateId("strategos:unit/horseman");

    /** The large grid's queues, in order, and every page and cluster a large search may use, are the same. */
    private static void assertSameLargeQueues(SimHarness live, SimHarness restored, String when) {
        SurfaceGrid.PaceState a = state(live).surfaces(MobilityClass.LARGE).pace();
        SurfaceGrid.PaceState b = state(restored).surfaces(MobilityClass.LARGE).pace();
        assertThat(b != null).as("a large backlog at %s", when).isEqualTo(a != null);
        if (a != null && b != null) {
            assertThat(b.pending().toIntArray())
                    .as("large pending pages at %s", when)
                    .isEqualTo(a.pending().toIntArray());
            assertThat(b.fresh()).as("large changed pages at %s", when).isEqualTo(a.fresh());
            assertThat(b.dirty().toIntArray())
                    .as("large dirty clusters at %s", when)
                    .isEqualTo(a.dirty().toIntArray());
        }
        assertThat(NavContent.digest(state(restored).surfaces(MobilityClass.LARGE)))
                .as("large portals and clusters at %s", when)
                .isEqualTo(NavContent.digest(state(live).surfaces(MobilityClass.LARGE)));
    }

    @Test
    void aMatchSavedWithTheLargeGridsBacklogRestoresWithItAndContinuesIdentically() {
        SimHarness live = scene();
        live.submit(PlayerSlot.ADMIN, new SpawnUnits(HORSEMAN, F0, new Vec2d(8.5, 8.5), 1, 0));
        int[] horseman = {
            live.step().events().stream()
                    .filter(UnitCreated.class::isInstance)
                    .map(UnitCreated.class::cast)
                    .findFirst()
                    .orElseThrow()
                    .handle()
        };
        live.runTicks(3);
        assertThat(state(live).hasLiveLargeUnits()).isTrue();
        publishWalls(live);
        live.submit(PlayerSlot.ADMIN, Move.replace(UnitSet.of(horseman), new Vec2d(PAGES_X * 16 - 8.5, 100.5)));
        live.runTicks(1);
        assertThat(state(live).surfaces(MobilityClass.LARGE).backlog())
                .as("a large backlog to save")
                .isPositive();
        PageResidency.Nav nav = live.core().snapshot().residency().nav();
        assertThat(nav).isNotNull();
        assertThat(nav.largePending().size() + nav.largeDirty().size()).isPositive();
        long before = live.stateHash();

        SimHarness restored = restoreOf(live);
        assertThat(restored.stateHash()).isEqualTo(before);
        assertThat(state(restored).surfaces(MobilityClass.LARGE).backlog())
                .isEqualTo(state(live).surfaces(MobilityClass.LARGE).backlog());
        assertSameLargeQueues(live, restored, "the restore");
        for (int t = 0; t < 400; t += 10) {
            live.runTicks(10);
            restored.runTicks(10);
            assertThat(restored.stateHash()).as("tick %d", live.tick()).isEqualTo(live.stateHash());
            assertThat(state(restored).surfaces(MobilityClass.LARGE).backlog())
                    .as("large backlog at tick %d", live.tick())
                    .isEqualTo(state(live).surfaces(MobilityClass.LARGE).backlog());
            assertSameLargeQueues(live, restored, "tick " + live.tick());
        }
        assertThat(state(live).surfaces(MobilityClass.LARGE).backlog())
                .as("settled in the end")
                .isZero();
        assertThat(live.core().snapshot().residency().nav())
                .as("nothing waits: nothing saved")
                .isNull();
    }

    private static final int[][] SMALL_BURST = {{3, 2}, {6, 4}, {1, 5}};
    private static final int[][] SECOND_BURST = {{2, 1}, {5, 6}, {6, 2}};

    private static int largeQueued(SimHarness h) {
        PageResidency.Nav nav = h.core().snapshot().residency().nav();
        return nav == null ? 0 : nav.largePending().size() + nav.largeDirty().size();
    }

    private static int[] spawnHorseman(SimHarness h) {
        h.submit(PlayerSlot.ADMIN, new SpawnUnits(HORSEMAN, F0, new Vec2d(8.5, 8.5), 1, 0));
        return new int[] {
            h.step().events().stream()
                    .filter(UnitCreated.class::isInstance)
                    .map(UnitCreated.class::cast)
                    .findFirst()
                    .orElseThrow()
                    .handle()
        };
    }

    private static void assertSameLargeFor(SimHarness live, SimHarness restored, int ticks) {
        for (int t = 0; t < ticks; t += 10) {
            live.runTicks(10);
            restored.runTicks(10);
            assertThat(restored.stateHash()).as("tick %d", live.tick()).isEqualTo(live.stateHash());
            assertSameLargeQueues(live, restored, "tick " + live.tick());
        }
    }

    /**
     * The last large unit dies while the large grid still catches up: the grid keeps taking publications and settling
     * on the pace, never going stale with a backlog; a restore, which rebuilds a stale grid at once, ends where the
     * live match does, at every tick.
     */
    @Test
    void aMatchWhoseLastLargeUnitDiesMidBacklogRestoresAndDrainsIdentically() {
        SimHarness live = scene(8, 8);
        int[] horseman = spawnHorseman(live);
        live.runTicks(3);
        publishWalls(live, SMALL_BURST, world(8, 8));
        live.runTicks(1);
        assertThat(largeQueued(live)).as("a large backlog when the unit dies").isPositive();
        state(live).removeUnit(horseman[0]);
        assertThat(state(live).hasLiveLargeUnits()).isFalse();
        int before1 = largeQueued(live);
        publishWalls(live, SECOND_BURST, world(8, 8)); // no large unit lives, a backlog waits: kept, not skipped
        live.runTicks(1);
        // (reading the large grid itself would refresh a stale one: the saved queues tell instead)
        assertThat(largeQueued(live))
                .as("the kept publication joined the queue")
                .isGreaterThan(0);
        assertThat(before1).isPositive();
        long before = live.stateHash();

        SimHarness restored = restoreOf(live);
        assertThat(restored.stateHash()).isEqualTo(before);
        assertSameLargeQueues(live, restored, "the restore");
        assertSameLargeFor(live, restored, 400);
        assertThat(state(live).surfaces(MobilityClass.LARGE).backlog()).isZero();
    }

    /** With the backlog settled and no large unit, publications are skipped (the grid is stale) and the restore agrees. */
    @Test
    void aStaleLargeGridRestoresAndRefreshesIdentically() {
        SimHarness live = scene(8, 8);
        int[] horseman = spawnHorseman(live);
        live.runTicks(3);
        publishWalls(live, SMALL_BURST, world(8, 8));
        state(live).removeUnit(horseman[0]);
        live.runTicks(300);
        assertThat(state(live).surfaces(MobilityClass.LARGE).backlog()).isZero();
        publishWalls(live, SECOND_BURST, world(8, 8)); // skipped: nothing waits, no unit lives
        live.runTicks(2);
        SimHarness restored = restoreOf(live);
        assertThat(restored.stateHash()).isEqualTo(live.stateHash());
        assertSameLargeFor(live, restored, 100);
        // a large unit appears again: both refresh the stale grid and agree
        int[] again = spawnHorseman(live);
        int[] alsoAgain = spawnHorseman(restored);
        assertThat(alsoAgain).isEqualTo(again);
        assertSameLargeFor(live, restored, 50);
    }

    /**
     * Both grids of a masked match under a constant inflow of changed pages: each backlog (pages and clusters) stays
     * under 48 while it lasts (measured: 41 infantry, 40 large, at 3 changed pages a tick over 64 pages), and both drain
     * within 24 ticks once it stops (measured: 11).
     */
    @Test
    void bothGridsUnderConstantInflowStayBoundedAndDrainWhenItStops() {
        SimHarness h = scene(8, 8);
        spawnHorseman(h);
        h.runTicks(3);
        VoxelWorld w = world(8, 8);
        PageBuilder builder = new PageBuilder(MobilityClass.INFANTRY);
        int inflow = 3;
        int mostInfantry = 0;
        int mostLarge = 0;
        for (int tick = 0; tick < 200; tick++) {
            for (int k = 0; k < inflow; k++) {
                int n = tick * inflow + k;
                int page = n % 64;
                int visit = n / 64;
                int px = page % 8;
                int pz = page / 8;
                w.fill(
                        px * 16 + 1 + visit % 12,
                        1,
                        pz * 16 + 2,
                        px * 16 + 1 + visit % 12,
                        4,
                        pz * 16 + 6,
                        VoxelFixtures.SOLID);
                PageCoord c = new PageCoord(px, pz);
                h.publish(TerrainPage.build(c, w.slice(c), builder));
            }
            h.runTicks(1);
            mostInfantry = Math.max(
                    mostInfantry, state(h).surfaces(MobilityClass.INFANTRY).backlog());
            mostLarge =
                    Math.max(mostLarge, state(h).surfaces(MobilityClass.LARGE).backlog());
        }
        assertThat(mostInfantry).as("infantry backlog under inflow").isLessThanOrEqualTo(48);
        assertThat(mostLarge).as("large backlog under inflow").isLessThanOrEqualTo(48);
        int drain = 0;
        while (state(h).surfaces(MobilityClass.INFANTRY).backlog()
                        + state(h).surfaces(MobilityClass.LARGE).backlog()
                > 0) {
            h.runTicks(1);
            drain++;
            assertThat(drain).as("ticks to drain after the inflow stops").isLessThanOrEqualTo(24);
        }
    }

    /**
     * Eviction-heavy: the resident cap is half the map, random pages are re-captured with random walls every tick, and
     * a restore taken every 20 ticks has the same hash, queues and settled large graphs as the live match (the
     * restore builds every page from the slices, so this is the equal-to-a-full-rebuild check for halos).
     */
    @Test
    void randomRecapturesAndEvictionsKeepTheLargeGraphEqualToARestoreOfIt() {
        for (long seed = 1; seed <= 3; seed++) {
            java.util.Random random = new java.util.Random(seed);
            SimHarness live = scene();
            spawnHorseman(live);
            live.runTicks(3);
            VoxelWorld w = world();
            PageBuilder builder = new PageBuilder(MobilityClass.INFANTRY);
            for (int tick = 0; tick < 160; tick++) {
                for (int k = random.nextInt(4); k > 0; k--) {
                    int px = random.nextInt(PAGES_X);
                    int pz = random.nextInt(PAGES_Z);
                    int x0 = px * 16 + (random.nextBoolean() ? random.nextInt(2) : 14 + random.nextInt(2));
                    int z0 = pz * 16 + random.nextInt(10);
                    w.fill(x0, 1, z0, x0, 1 + random.nextInt(4), z0 + random.nextInt(6), VoxelFixtures.SOLID);
                    PageCoord c = new PageCoord(px, pz);
                    live.publish(TerrainPage.build(c, w.slice(c), builder));
                }
                live.runTicks(1);
                if (tick % 20 == 19) {
                    SimHarness restored = restoreOf(live);
                    assertThat(restored.stateHash())
                            .as("seed %d tick %d", seed, tick)
                            .isEqualTo(live.stateHash());
                    assertSameLargeQueues(live, restored, "seed " + seed + " tick " + tick);
                }
            }
        }
    }
}
