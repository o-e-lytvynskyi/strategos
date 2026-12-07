package dev.strategos.core.sim;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.gson.JsonElement;
import com.mojang.serialization.Dynamic;
import com.mojang.serialization.JsonOps;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.Move;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.sim.nav.MobilityClass;
import dev.strategos.core.sim.nav.NavContent;
import dev.strategos.core.sim.nav.PageBuilder;
import dev.strategos.core.sim.nav.PageCoord;
import dev.strategos.core.sim.nav.PageSummary;
import dev.strategos.core.sim.nav.PathStore;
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
        return VoxelFixtures.flat(PAGES_X * 16, PAGES_Z * 16, 16, 1);
    }

    private static SimHarness scene() {
        MatchBounds bounds = new MatchBounds(PAGES_X * 16, PAGES_Z * 16, 0, 16, 1.0, ChunkMask.full(PAGES_X, PAGES_Z));
        SimHarness h = SimHarness.builder()
                .bounds(bounds)
                .rules(MatchRules.DEFAULTS.withResidentPages(MatchRules.MIN_RESIDENT_PAGES))
                .build();
        h.publishAll(world());
        h.runTicks(5);
        return h;
    }

    /** Walls across the burst's pages, published as a re-capture of those pages. */
    private static void publishWalls(SimHarness h) {
        VoxelWorld w = world();
        PageBuilder builder = new PageBuilder(MobilityClass.INFANTRY);
        for (int[] page : BURST) {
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
        MatchQueries q = live.queries();
        for (int p = 0; p < PAGES_X * PAGES_Z; p++) {
            MatchQueries.PageState st = q.pageState(p);
            if (st == MatchQueries.PageState.RESIDENT) {
                slices.put(q.pageSliceHash(p), q.pageSlice(p));
            } else if (st == MatchQueries.PageState.SUMMARY) {
                infantry.put(p, q.pageSummary(p, MobilityClass.INFANTRY));
                large.put(p, q.pageSummary(p, MobilityClass.LARGE));
            }
        }
        SummarySource source = (page, mobility) -> (mobility == MobilityClass.INFANTRY ? infantry : large).get(page);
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
}
