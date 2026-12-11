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
import dev.strategos.core.shared.Victory;
import dev.strategos.core.sim.nav.MobilityClass;
import dev.strategos.core.sim.nav.PageSummary;
import dev.strategos.core.sim.nav.SurfaceGrid;
import dev.strategos.core.sim.persist.MatchSnapshotCodec;
import dev.strategos.core.sim.persist.Migrations;
import dev.strategos.core.sim.space.ChunkMask;
import dev.strategos.core.testkit.SimHarness;
import dev.strategos.core.testkit.VoxelFixtures;
import dev.strategos.core.testkit.VoxelWorld;
import java.util.Map;
import java.util.TreeMap;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

/**
 * PATH-14 (T20 slice B): an open-world area keeps a third summary per evicted page, the water grid's, so a ship's coarse
 * search crosses evicted water as a land unit's does, and a reload brings the same summaries back.
 *
 * <p>The scene: a strip of 44 x 4 pages with a channel along pages row 1 and 2, a ship on each end page (they keep those
 * two pages resident) and a resident cap of 64, so the 42 pages between are evicted.
 */
final class WaterSummariesTest {
    private static final int PAGES_X = 44;
    private static final int PAGES_Z = 4;
    private static final int SIZE_X = PAGES_X * ChunkMask.CHUNK;
    private static final int SIZE_Z = PAGES_Z * ChunkMask.CHUNK;
    private static final FactionSlot F0 = new FactionSlot(0);
    private static final Vec2d START = new Vec2d(12.5, 30.5);
    private static final Vec2d GOAL = new Vec2d(SIZE_X - 12.5, 30.5);

    /** The state hash of the scene without naval content (pinned: nothing of the water grid reaches it). */
    private static final long BASELINE = -4687658147547851666L;

    private static @Nullable WaterNavigation waterGrid(MatchState s) {
        try {
            java.lang.reflect.Field field = MatchTerrain.class.getDeclaredField("water");
            field.setAccessible(true);
            return (WaterNavigation) field.get(s.terrain());
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static VoxelWorld lake() {
        VoxelWorld w = VoxelFixtures.flat(SIZE_X, SIZE_Z, 16, 4);
        for (int x = 4; x < SIZE_X - 4; x++) {
            for (int z = 20; z < 44; z++) {
                WaterReachTest.deep(w, x, z, 3);
            }
        }
        return w;
    }

    private static SimHarness scene(int cap, boolean ships) {
        return scene(cap, true, ships);
    }

    /**
     * The strip with a ship on each end when {@code ships}, the water grid built before any page is evicted; {@code
     * naval} says whether the template set has a naval template at all (without, the sentinels are plain units).
     */
    private static SimHarness scene(int cap, boolean naval, boolean ships) {
        return scene(cap, naval, ships, lake());
    }

    private static SimHarness scene(int cap, boolean naval, boolean ships, VoxelWorld world) {
        MatchBounds bounds = new MatchBounds(SIZE_X, SIZE_Z, 0, 16, 1.0, ChunkMask.full(PAGES_X, PAGES_Z));
        MatchRules rules = MatchRules.DEFAULTS
                .withPlay(new PlayRules(Victory.NONE, false, true, false))
                .withResidentPages(cap);
        SimHarness.Builder builder = SimHarness.builder().bounds(bounds).rules(rules);
        SimHarness h = builder.templates(naval ? NavalMobilityTest.ships() : landOnly())
                .build();
        h.publishAll(world);
        h.step();
        if (!naval) {
            h.spawn(F0, new Vec2d(6.5, 30.5), 1, 0);
            h.spawn(F0, new Vec2d(SIZE_X - 6.5, 30.5), 1, 0);
        } else if (ships) {
            h.spawn(F0, new Vec2d(6.5, 30.5), 1, 0);
            h.spawn(F0, new Vec2d(SIZE_X - 6.5, 30.5), 1, 0);
            KernelAccess.state(h.core()).surfaces(MobilityClass.NAVAL); // the first request builds the grid
        }
        h.runTicks(10);
        return h;
    }

    /** The built-in set without its naval templates: a match that can never put a ship on the water. */
    private static TemplateSet landOnly() {
        return new TemplateSet(TemplateSet.builtin().all().stream()
                .filter(u -> !"naval".equals(u.mobility()))
                .toList());
    }

    private static MatchState state(SimHarness h) {
        return KernelAccess.state(h.core());
    }

    private static boolean joined(SurfaceGrid g) {
        return g.component(g.node((int) START.x(), (int) START.z(), 0))
                == g.component(g.node((int) GOAL.x(), (int) GOAL.z(), 0));
    }

    private static int channelSummaries(SimHarness h) {
        int n = 0;
        for (int pz = 1; pz <= 2; pz++) {
            for (int px = 0; px < PAGES_X; px++) {
                n += h.queries().pageSummary(pz * PAGES_X + px, MobilityClass.NAVAL) != null ? 1 : 0;
            }
        }
        return n;
    }

    @Test
    void aShipCrossesEvictedWaterAsItDoesWithEveryPageResident() {
        SimHarness resident = scene(PAGES_X * PAGES_Z, true);
        SimHarness evicted = scene(64, true);
        MatchState s = state(evicted);
        assertThat(s.terrain().residency().residentCount()).isEqualTo(64);
        assertThat(channelSummaries(evicted))
                .as("a summary for each evicted channel page")
                .isGreaterThan(30);
        assertThat(evicted.queries().pageSummary(PAGES_X + 20, MobilityClass.NAVAL))
                .isNotNull();
        assertThat(evicted.queries().pageSummary(PAGES_X + 20, MobilityClass.INFANTRY))
                .isNotNull();
        assertThat(joined(s.surfaces(MobilityClass.NAVAL)))
                .as("the two ends are one body of water over the summaries")
                .isEqualTo(joined(state(resident).surfaces(MobilityClass.NAVAL)))
                .isTrue();

        int[] runner = evicted.spawn(F0, START, 1, 0);
        evicted.submit(PlayerSlot.ADMIN, Move.replace(UnitSet.of(runner), GOAL));
        int i = Handle.index(runner[0]);
        assertThat(evicted.runUntil(() -> s.abstractTravel().active(i), 2_000))
                .as("a coarse stretch over the summaries")
                .isTrue();

        int[] control = resident.spawn(F0, START, 1, 0);
        resident.submit(PlayerSlot.ADMIN, Move.replace(UnitSet.of(control), GOAL));
        assertThat(resident.runUntil(
                        () -> resident.queries().path(control[0]) != null
                                && resident.queries()
                                                .path(control[0])
                                                .waypoints()
                                                .count()
                                        > 0,
                        200))
                .isTrue();
    }

    @Test
    void aMatchOnTheBuiltInSetWithNoShipNoDockAndNoShoalHashesAsOneOnItsLandOnlyUnits() {
        SimHarness[] both = new SimHarness[2];
        TemplateSet[] sets = {TemplateSet.builtin(), landOnly()};
        for (int k = 0; k < 2; k++) {
            MatchBounds bounds = new MatchBounds(SIZE_X, SIZE_Z, 0, 16, 1.0, ChunkMask.full(PAGES_X, PAGES_Z));
            MatchRules rules = MatchRules.DEFAULTS
                    .withPlay(new PlayRules(Victory.NONE, false, true, false))
                    .withResidentPages(64);
            both[k] = SimHarness.builder()
                    .bounds(bounds)
                    .rules(rules)
                    .templates(sets[k])
                    .build();
            both[k].publishAll(lake());
            both[k].spawn(F0, new Vec2d(6.5, 30.5), 3, 1);
        }
        assertThat(sets[0].all().size()).isGreaterThan(sets[1].all().size());
        for (int t = 0; t < 40; t++) {
            both[0].step();
            both[1].step();
            assertThat(both[0].stateHash()).as("hash at %d", t).isEqualTo(both[1].stateHash());
        }
        assertThat(channelSummaries(both[0]))
                .as("the one with naval content kept water summaries all the same")
                .isGreaterThan(30);
    }

    @Test
    void aMatchWithoutNavalContentKeepsNoWaterSummary() {
        SimHarness h = scene(64, false, false);
        assertThat(h.queries().pageState(PAGES_X + 20)).isEqualTo(MatchQueries.PageState.SUMMARY);
        assertThat(channelSummaries(h)).isZero();
        assertThat(h.queries().pageSummary(PAGES_X + 20, MobilityClass.INFANTRY))
                .isNotNull();
        assertThat(waterGrid(state(h))).as("the water grid was never built").isNull();
        assertThat(h.stateHash())
                .as("pinned: a match without naval content hashes as before")
                .isEqualTo(BASELINE);
    }

    @Test
    void aShipThatComesAfterTheEvictionPathsAcrossTheEvictedPagesLikeTheControl() {
        SimHarness late = scene(64, true, false); // naval content, no ship: the channel is evicted unseen
        assertThat(state(late).hasLiveNavalUnits()).isFalse();
        assertThat(late.queries().pageState(PAGES_X + 20)).isEqualTo(MatchQueries.PageState.SUMMARY);
        assertThat(channelSummaries(late))
                .as("summaries taken with no ship alive")
                .isGreaterThan(30);
        for (int px : new int[] {0, PAGES_X - 1}) { // the two end pages come back for the ships to stand on
            var coord = new dev.strategos.core.sim.nav.PageCoord(px, 1);
            late.publish(TerrainPage.build(
                    coord, lake().slice(coord), new dev.strategos.core.sim.nav.PageBuilder(MobilityClass.INFANTRY)));
        }
        late.runTicks(3);
        int[] ship = late.spawn(F0, START, 1, 0);
        late.submit(PlayerSlot.ADMIN, Move.replace(UnitSet.of(ship), GOAL));
        int i = Handle.index(ship[0]);
        assertThat(late.runUntil(() -> state(late).abstractTravel().active(i), 2_000))
                .as("a coarse stretch over the summaries taken before the ship lived")
                .isTrue();
        assertThat(joined(state(late).surfaces(MobilityClass.NAVAL))).isTrue();

        SimHarness resident = scene(PAGES_X * PAGES_Z, true, false);
        int[] control = resident.spawn(F0, START, 1, 0);
        resident.submit(PlayerSlot.ADMIN, Move.replace(UnitSet.of(control), GOAL));
        assertThat(resident.runUntil(
                        () -> resident.queries().path(control[0]) != null
                                && resident.queries()
                                                .path(control[0])
                                                .waypoints()
                                                .count()
                                        > 0,
                        200))
                .isTrue();
        assertThat(joined(state(resident).surfaces(MobilityClass.NAVAL))).isTrue();
    }

    @Test
    void theWaterSummaryCostOfAnEvictionIsMeasuredAndBounded() {
        int runs = 7;
        long[] perPage = new long[runs];
        int evicted = PAGES_X * PAGES_Z - 64;
        for (int r = -2; r < runs; r++) { // two warm-up rounds
            long dry = evictionNanos(false);
            long wet = evictionNanos(true);
            if (r >= 0) {
                perPage[r] = (wet - dry) / evicted;
            }
        }
        java.util.Arrays.sort(perPage);
        long median = perPage[runs / 2];
        System.out.printf(
                "PATH-14 T20b water summary at eviction, grid already built: median %.1f us per evicted page%n",
                median / 1_000.0);
        assertThat(median)
                .as("nanoseconds per evicted page, the one-off grid build excluded")
                .isLessThan(2_000_000L);
    }

    /** The ticks that evict the strip's middle pages, in nanoseconds; with {@code naval} the water grid is built first. */
    private static long evictionNanos(boolean naval) {
        MatchBounds bounds = new MatchBounds(SIZE_X, SIZE_Z, 0, 16, 1.0, ChunkMask.full(PAGES_X, PAGES_Z));
        MatchRules rules = MatchRules.DEFAULTS
                .withPlay(new PlayRules(Victory.NONE, false, true, false))
                .withResidentPages(64);
        SimHarness.Builder builder = SimHarness.builder().bounds(bounds).rules(rules);
        SimHarness h = builder.templates(naval ? NavalMobilityTest.ships() : landOnly())
                .build();
        h.publishAll(lake());
        h.spawn(F0, new Vec2d(6.5, 30.5), 1, 0);
        if (naval) {
            state(h).surfaces(MobilityClass.NAVAL); // built outside the timed ticks
        }
        long start = System.nanoTime();
        h.runTicks(10); // 16 pages a tick: 176 - 64 evicted
        long took = System.nanoTime() - start;
        if (naval) {
            assertThat(channelSummaries(h))
                    .as("the timed ticks took the summaries")
                    .isGreaterThan(30);
        }
        return took;
    }

    @Test
    void aReloadBringsTheSameSummariesBackAndTheWaterGridJoinsOverThem() {
        SimHarness live = scene(64, true);
        SimHarness restored = restoreOf(live);
        assertThat(restored.stateHash()).isEqualTo(live.stateHash());
        for (int p = 0; p < PAGES_X * PAGES_Z; p++) {
            assertThat(restored.queries().pageSummary(p, MobilityClass.NAVAL))
                    .as("page %d", p)
                    .isEqualTo(live.queries().pageSummary(p, MobilityClass.NAVAL));
        }
        restored.runTicks(3);
        assertThat(joined(state(restored).surfaces(MobilityClass.NAVAL))).isTrue();
    }

    @Test
    void aPageThatComesBackReplacesItsSummary() {
        SimHarness h = scene(64, true);
        int page = PAGES_X + 20;
        assertThat(h.queries().pageSummary(page, MobilityClass.NAVAL)).isNotNull();
        var coord = new dev.strategos.core.sim.nav.PageCoord(20, 1);
        h.publish(TerrainPage.build(
                coord, lake().slice(coord), new dev.strategos.core.sim.nav.PageBuilder(MobilityClass.INFANTRY)));
        h.runTicks(3);
        assertThat(h.queries().pageState(page)).isEqualTo(MatchQueries.PageState.RESIDENT);
        assertThat(h.queries().pageSummary(page, MobilityClass.NAVAL)).isNull();
        assertThat(joined(state(h).surfaces(MobilityClass.NAVAL))).isTrue();
    }

    @Test
    void aRestoreWithoutWaterSummariesRegeneratesThosePagesAndPlansTheSameCoarsePath() {
        SimHarness live = scene(64, true, true);
        SimHarness restored = restoreOf(live, Map.of());
        int missing = 0;
        for (int p = 0; p < PAGES_X * PAGES_Z; p++) {
            if (live.queries().pageSummary(p, MobilityClass.NAVAL) != null) {
                missing++;
                assertThat(restored.queries().pageState(p))
                        .as("page %d had a water summary the store does not", p)
                        .isEqualTo(MatchQueries.PageState.UNPUBLISHED);
            } else {
                assertThat(restored.queries().pageState(p))
                        .isEqualTo(live.queries().pageState(p));
            }
        }
        assertThat(missing).isGreaterThan(30);
        assertCoarseNavalPathAfterRegenerating(restored);
    }

    @Test
    void aRestoreWithAStaleWaterSlotRegeneratesThatPageOnly() {
        SimHarness live = scene(64, true, true);
        VoxelWorld changed = lake();
        for (int x = 20 * 16 + 4; x < 20 * 16 + 12; x++) { // an island the saved match had not yet
            for (int z = 24; z < 28; z++) {
                WaterReachTest.land(changed, x, z, 3);
            }
        }
        SimHarness older = scene(64, true, true, changed);
        int page = PAGES_X + 20;
        PageSummary stale = older.queries().pageSummary(page, MobilityClass.NAVAL);
        assertThat(stale).isNotNull();
        assertThat(stale.hash())
                .isNotEqualTo(
                        live.queries().pageSummary(page, MobilityClass.NAVAL).hash());
        Map<Integer, PageSummary> water = new TreeMap<>();
        for (int p = 0; p < PAGES_X * PAGES_Z; p++) {
            PageSummary summary = live.queries().pageSummary(p, MobilityClass.NAVAL);
            if (summary != null) {
                water.put(p, p == page ? stale : summary);
            }
        }
        SimHarness restored = restoreOf(live, water);
        assertThat(restored.queries().pageState(page)).isEqualTo(MatchQueries.PageState.UNPUBLISHED);
        assertThat(restored.queries().pageState(page + 1)).isEqualTo(MatchQueries.PageState.SUMMARY);
        assertThat(restored.queries().pageSummary(page + 1, MobilityClass.NAVAL))
                .isEqualTo(live.queries().pageSummary(page + 1, MobilityClass.NAVAL));
        assertCoarseNavalPathAfterRegenerating(restored);
    }

    @Test
    void aSaveFromBeforeWaterSummariesRestoresItsLandSummariesAndGainsWaterOnTheNextEviction() {
        SimHarness live = scene(64, true, true);
        SimHarness restored = restoreOf(live, Map.of(), true);
        int summaries = 0;
        for (int p = 0; p < PAGES_X * PAGES_Z; p++) {
            assertThat(restored.queries().pageState(p))
                    .as("page %d: nothing goes unpublished for want of water", p)
                    .isEqualTo(live.queries().pageState(p));
            if (live.queries().pageState(p) == MatchQueries.PageState.SUMMARY) {
                summaries++;
                assertThat(restored.queries().pageSummary(p, MobilityClass.INFANTRY))
                        .isEqualTo(live.queries().pageSummary(p, MobilityClass.INFANTRY));
                assertThat(restored.queries().pageSummary(p, MobilityClass.NAVAL))
                        .as("page %d has no water summary yet", p)
                        .isNull();
            }
        }
        assertThat(summaries).isGreaterThan(30);
        int page = PAGES_X + 20;
        var coord = new dev.strategos.core.sim.nav.PageCoord(20, 1);
        restored.publish(TerrainPage.build(
                coord, lake().slice(coord), new dev.strategos.core.sim.nav.PageBuilder(MobilityClass.INFANTRY)));
        restored.runTicks(3);
        assertThat(restored.queries().pageState(page)).isEqualTo(MatchQueries.PageState.RESIDENT);
        for (int p = 0;
                p < PAGES_X * PAGES_Z && restored.queries().pageSummary(page, MobilityClass.NAVAL) == null;
                p++) {
            if (p != page && restored.queries().pageState(p) == MatchQueries.PageState.SUMMARY) {
                var c = new dev.strategos.core.sim.nav.PageCoord(p % PAGES_X, p / PAGES_X);
                restored.publish(TerrainPage.build(
                        c, lake().slice(c), new dev.strategos.core.sim.nav.PageBuilder(MobilityClass.INFANTRY)));
                restored.runTicks(30);
            }
        }
        assertThat(channelSummaries(restored))
                .as("a page evicted after the restore gains its water summary")
                .isGreaterThan(0);
    }

    /** The adapter publishes the pages the restore lost; a ship then plans over the summaries as the live one does. */
    private static void assertCoarseNavalPathAfterRegenerating(SimHarness restored) {
        for (int p = 0; p < PAGES_X * PAGES_Z; p++) {
            if (restored.queries().pageState(p) == MatchQueries.PageState.UNPUBLISHED) {
                var coord = new dev.strategos.core.sim.nav.PageCoord(p % PAGES_X, p / PAGES_X);
                restored.publish(TerrainPage.build(
                        coord,
                        lake().slice(coord),
                        new dev.strategos.core.sim.nav.PageBuilder(MobilityClass.INFANTRY)));
            }
        }
        restored.runTicks(15);
        int[] runner = restored.spawn(F0, START, 1, 0);
        restored.submit(PlayerSlot.ADMIN, Move.replace(UnitSet.of(runner), GOAL));
        int i = Handle.index(runner[0]);
        assertThat(restored.runUntil(() -> state(restored).abstractTravel().active(i), 2_000))
                .isTrue();
        assertThat(joined(state(restored).surfaces(MobilityClass.NAVAL))).isTrue();
    }

    private static SimHarness restoreOf(SimHarness live) {
        return restoreOf(live, null);
    }

    /** As the adapter would restore {@code live}, with {@code water} for the NAVAL summaries when given. */
    private static SimHarness restoreOf(SimHarness live, @Nullable Map<Integer, PageSummary> water) {
        return restoreOf(live, water, false);
    }

    /** As above; with {@code legacy} the snapshot is as a save from before water summaries wrote it. */
    private static SimHarness restoreOf(SimHarness live, @Nullable Map<Integer, PageSummary> water, boolean legacy) {
        MatchSnapshot raw = live.core().snapshot();
        JsonElement json = MatchSnapshotCodec.encode(JsonOps.INSTANCE, raw);
        if (legacy) {
            dropKey(json, "waterHashes");
        }
        MatchSnapshot decoded = MatchSnapshotCodec.decode(
                        new Dynamic<>(JsonOps.INSTANCE, json), Migrations.production())
                .getOrThrow();
        Map<Long, byte[]> slices = new TreeMap<>();
        Map<MobilityClass, Map<Integer, PageSummary>> summaries = new TreeMap<>();
        for (MobilityClass m : MobilityClass.values()) {
            summaries.put(m, new TreeMap<>());
        }
        MatchQueries q = live.queries();
        for (int p = 0; p < PAGES_X * PAGES_Z; p++) {
            MatchQueries.PageState st = q.pageState(p);
            if (st == MatchQueries.PageState.RESIDENT) {
                slices.put(q.pageSliceHash(p), q.pageSlice(p));
            } else if (st == MatchQueries.PageState.SUMMARY) {
                for (MobilityClass m : MobilityClass.values()) {
                    PageSummary summary = q.pageSummary(p, m);
                    if (summary != null) {
                        summaries.get(m).put(p, summary);
                    }
                }
            }
        }
        if (water != null) {
            summaries.put(MobilityClass.NAVAL, water);
        }
        SummarySource source = (page, mobility) -> summaries.get(mobility).get(page);
        return SimHarness.restore(decoded, NavalMobilityTest.ships(), slices::get, source);
    }

    private static void dropKey(JsonElement json, String key) {
        if (json.isJsonObject()) {
            json.getAsJsonObject().remove(key);
            json.getAsJsonObject().asMap().values().forEach(v -> dropKey(v, key));
        } else if (json.isJsonArray()) {
            json.getAsJsonArray().forEach(v -> dropKey(v, key));
        }
    }
}
