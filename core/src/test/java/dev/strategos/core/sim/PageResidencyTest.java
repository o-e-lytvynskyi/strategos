package dev.strategos.core.sim;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.serialization.Dynamic;
import com.mojang.serialization.JsonOps;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.content.UnitTemplate;
import dev.strategos.core.diag.MatchLog;
import dev.strategos.core.protocol.CommandOutcome;
import dev.strategos.core.protocol.Move;
import dev.strategos.core.protocol.RejectReason;
import dev.strategos.core.protocol.RuleChange;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.MatchId;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.shared.Victory;
import dev.strategos.core.sim.econ.NodeStore;
import dev.strategos.core.sim.journal.ReplayResult;
import dev.strategos.core.sim.nav.MaterialKind;
import dev.strategos.core.sim.nav.MobilityClass;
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
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;

/**
 * M13 T5.1 (slice B): open-world {@link PageResidency}, eviction order and exclusions, re-residence, {@link
 * PageEvicted} / {@link PageWanted}, snapshot round-trip, replay parity, and arena equivalence.
 */
final class PageResidencyTest {
    private static final int CHUNKS = 12;
    private static final int SIZE = CHUNKS * ChunkMask.CHUNK; // 192
    private static final int CAP = 64;
    private static final FactionSlot F0 = new FactionSlot(0);
    private static final FactionSlot F1 = new FactionSlot(1);

    private static MatchRules openRules() {
        return MatchRules.DEFAULTS
                .withPlay(new PlayRules(Victory.NONE, false, true, false))
                .withResidentPages(CAP);
    }

    private static MatchBounds maskedBounds() {
        return new MatchBounds(SIZE, SIZE, 0, 16, 1.0, ChunkMask.full(CHUNKS, CHUNKS));
    }

    private static SimHarness openHarness() {
        return SimHarness.builder().bounds(maskedBounds()).rules(openRules()).build();
    }

    private static TerrainPage buildPage(VoxelWorld world, int px, int pz) {
        PageCoord coord = new PageCoord(px, pz);
        return TerrainPage.build(coord, world.slice(coord), new PageBuilder(MobilityClass.INFANTRY));
    }

    private static int pageIndex(int px, int pz) {
        return pz * CHUNKS + px;
    }

    private static PageResidency residency(SimHarness h) {
        PageResidency r = KernelAccess.state(h.core()).terrain().residency();
        assertThat(r).isNotNull();
        return r;
    }

    @Test
    void afterPublishingAllPagesResidentDropsToCapAndEvictsOldestThenLowestIndex() {
        VoxelWorld world = VoxelFixtures.flat(SIZE, SIZE, 16, 1);
        SimHarness h = openHarness();
        h.publishAll(world);
        h.step(); // tick 1: 144 published in INGEST, at most EVICT_PER_TICK (16) evicted in WORLD

        PageResidency r = residency(h);
        assertThat(r.residentCount()).isEqualTo(144 - PageResidency.EVICT_PER_TICK);
        assertThat(h.events(PageEvicted.class)).hasSize(PageResidency.EVICT_PER_TICK);

        h.runTicks(4); // ticks 2..5 finish evicting all 80 excess pages
        assertThat(r.residentCount()).isEqualTo(CAP);

        List<PageEvicted> first = h.events(PageEvicted.class);
        assertThat(first).hasSize(80);
        for (int k = 0; k < 80; k++) {
            assertThat(first.get(k)).isEqualTo(new PageEvicted(k % CHUNKS, k / CHUNKS));
        }

        // Pages 80..143 stay resident (all have lastOccupied = 0; lowest indices 0..79 went first).
        for (int p = 0; p < 80; p++) {
            assertThat(r.isSummary(p)).isTrue();
            assertThat(h.queries().surfaces().resident(p % CHUNKS, p / CHUNKS)).isFalse();
        }
        for (int p = 80; p < 144; p++) {
            assertThat(r.isResident(p)).isTrue();
            assertThat(h.queries().surfaces().resident(p % CHUNKS, p / CHUNKS)).isTrue();
        }

        // Touch page 80 with a unit at tick 6 -> lastOccupied[80] becomes 6.
        int[] unit = h.spawn(F0, new Vec2d((80 % CHUNKS) * 16 + 8.5, (80 / CHUNKS) * 16 + 8.5), 1, 0);
        assertThat(r.lastOccupied(80)).isEqualTo(6L);

        // Move unit off page 80 onto page 81 at tick 3 so page 80 is no longer excluded, just newer than 82..143.
        h.submit(
                PlayerSlot.ADMIN,
                Move.replace(UnitSet.of(unit), new Vec2d((81 % CHUNKS) * 16 + 8.5, (81 / CHUNKS) * 16 + 8.5)));
        h.runUntil(
                () -> KernelAccess.state(h.core()).motion().x(dev.strategos.core.shared.Handle.index(unit[0]))
                        >= (81 % CHUNKS) * 16 + 0.5,
                100);
        assertThat(r.lastOccupied(80)).isLessThan(h.tick());

        // Re-publish summary page 0 (lastOccupied becomes current tick): resident goes 65 -> 1 page must be evicted.
        // Page 82 (lastOccupied=0, lowest index among 82..143) is evicted; page 80 (lastOccupied >= 2) survives.
        int prevEvicted = h.events(PageEvicted.class).size();
        h.publish(buildPage(world, 0, 0));
        h.step();

        assertThat(r.residentCount()).isEqualTo(CAP);
        assertThat(r.isResident(0)).isTrue();
        assertThat(r.isResident(80)).isTrue();
        assertThat(r.isSummary(82)).isTrue();
        List<PageEvicted> allEvicted = h.events(PageEvicted.class);
        assertThat(allEvicted).hasSize(prevEvicted + 1);
        assertThat(allEvicted.getLast()).isEqualTo(new PageEvicted(82 % CHUNKS, 82 / CHUNKS));
    }

    @Test
    void exclusionsProtectUnitsFootprintsNodesPendingGoalsLiveOrdersRebuildsAndRouteSegments() {
        VoxelWorld world = VoxelFixtures.flat(SIZE, SIZE, 16, 1);
        // Wall at x=88 (page 5, 0) so walker from (6, 0) to (4, 0) detours across (5, 0) and (4, 0).
        world.fill(88, 1, 0, 88, 4, 12, VoxelFixtures.SOLID);
        SimHarness h = openHarness();
        h.publishAll(world);
        h.runTicks(5); // ticks 1..5: 0..79 evicted, 80..143 resident (lastOccupied = 0)

        MatchState state = KernelAccess.state(h.core());
        PageResidency r = residency(h);

        // Step 1: Publish (0..6, 0), (1, 1)=13, (2, 1)=14 at tick 6 -> lastOccupied = 6 (9 pages -> 80..88 evicted).
        for (int px = 0; px <= 6; px++) {
            h.publish(buildPage(world, px, 0));
        }
        h.publish(buildPage(world, 1, 1));
        h.publish(buildPage(world, 2, 1));
        h.step(); // tick 6

        // Step 2: Place exclusions on distinct pages:
        // 0=(0,0): unit; 1=(1,0): footprint; 2=(2,0): node; 3=(3,0): pending goal ONLY;
        // 4=(4,0): live route segment; 13=(1,1): live order target without request; 14=(2,1): pending rebuild.
        h.spawn(F0, new Vec2d(8.5, 8.5), 1, 0); // tick 7: page 0 has unit
        state.blockColumn(20, 4); // page 1: footprint
        state.addNode(MaterialKind.LOG, 0, 0, 100, 100, 36.5, 8.5, 1, new long[] {NodeStore.pack(36, 1, 8)}, new int[] {
            NodeStore.cell(35, 8)
        }); // page 2: node
        int[] walker = h.spawn(F0, new Vec2d(104.5, 4.5), 1, 0); // tick 8
        int[] pendingUnit = h.spawn(F0, new Vec2d(100.5, 4.5), 1, 0); // tick 9
        int[] orderTargetUnit = h.spawn(F0, new Vec2d(102.5, 8.5), 1, 0); // tick 10
        int orderIdx = dev.strategos.core.shared.Handle.index(orderTargetUnit[0]);
        state.orders().replaceMove(orderIdx, 1 * 16 + 8.5, 1 * 16 + 8.5); // live order target on (1, 1)=13, request=0

        // Order walker on (6, 0) to (68.5, 4.5) on (4, 0) so its route crosses (5, 0) and (4, 0) (NOT page 3).
        h.submit(PlayerSlot.ADMIN, Move.replace(UnitSet.of(walker), new Vec2d(68.5, 4.5)));
        h.step(); // tick 11: request submitted
        h.step(); // tick 12: rebuildEdited runs; clears rebuild on 1
        h.step(); // tick 13: path delivered! walker has a stored UnitPath with cursor < count on (4, 0)

        int walkerIdx = dev.strategos.core.shared.Handle.index(walker[0]);
        PathStore.Waypoints wp = state.paths().path(walkerIdx);
        assertThat(wp.count()).isGreaterThan(0);
        assertThat(state.paths().cursor(walkerIdx)).isLessThan(wp.count());

        // Step 3: Bump lastOccupied of pages 5, 6, and 89..143 to tick 14 so 1..4, 13, 14 (lastOccupied = 6) are OLDER.
        int[] temps = new int[2 + (144 - 89)];
        int ti = 0;
        for (int p : new int[] {5, 6}) {
            temps[ti++] = state.spawnUnit(0, 0, (p % CHUNKS) * 16 + 8.5, 1.0, (p / CHUNKS) * 16 + 8.5, 0f);
        }
        for (int p = 89; p < 144; p++) {
            temps[ti++] = state.spawnUnit(0, 0, (p % CHUNKS) * 16 + 8.5, 1.0, (p / CHUNKS) * 16 + 8.5, 0f);
        }
        h.step(); // tick 14: pages 5..6 and 89..143 get lastOccupied = 14
        for (int handle : temps) {
            state.removeUnit(handle);
        }

        // Verify 1..4, 13, 14 are strictly older than 5..6 and 89..143.
        for (int p : new int[] {1, 2, 3, 4, 13, 14}) {
            assertThat(r.isResident(p)).isTrue();
            assertThat(r.lastOccupied(p)).isEqualTo(6L);
        }
        for (int p = 89; p < 144; p++) {
            assertThat(r.isResident(p)).isTrue();
            assertThat(r.lastOccupied(p)).isEqualTo(14L);
        }

        // Step 4: On tick 15 (15 % pageK != 0):
        // - order pendingUnit on (6, 0) to (54.5, 4.5) on (3, 0) (isolated pending goal)
        // - editVoxel on (2, 1)=14 so rebuild bit is pending in WORLD
        // - publish (8, 0) -> residentCount = 65 -> 1 page must be evicted: page 89 must be evicted!
        state.editVoxel(2 * 16 + 8, 2, 1 * 16 + 8, VoxelFixtures.SOLID);
        h.submit(PlayerSlot.ADMIN, Move.replace(UnitSet.of(pendingUnit), new Vec2d(54.5, 4.5)));
        h.publish(buildPage(world, 8, 0));
        h.step(); // tick 15

        assertThat(state.paths().pending()).isNotEmpty();
        assertThat(state.paths().request(orderIdx)).isZero();
        assertThat(r.residentCount()).isEqualTo(CAP);
        assertThat(r.isResident(0)).as("unit page").isTrue();
        assertThat(r.isResident(1)).as("footprint page").isTrue();
        assertThat(r.isResident(2)).as("node page").isTrue();
        assertThat(r.isResident(3)).as("isolated pending goal page").isTrue();
        assertThat(r.isResident(4)).as("live route segment page").isTrue();
        assertThat(r.isResident(13))
                .as("live order target page without request")
                .isTrue();
        assertThat(r.isResident(14)).as("pending rebuild page").isTrue();
        assertThat(r.isSummary(89))
                .as("oldest non-excluded page evicted instead")
                .isTrue();
    }

    @Test
    void republishingSummaryPageRestoresContentAndEvictsAnotherOverCap() {
        VoxelWorld world = VoxelFixtures.flat(SIZE, SIZE, 16, 1);
        // Put varied obstacles on page (1, 0) so it has rich portals and components.
        world.fill(20, 1, 4, 20, 4, 11, VoxelFixtures.SOLID);
        world.fill(24, 1, 0, 24, 4, 8, VoxelFixtures.SOLID);

        // Reference harness without eviction (cap = 4096) for exact comparison.
        SimHarness reference = SimHarness.builder()
                .bounds(maskedBounds())
                .rules(openRules().withResidentPages(4_096))
                .build();
        reference.publishAll(world);
        reference.step();

        SimHarness h = openHarness();
        h.publishAll(world);
        h.runTicks(5); // page (1, 0) = index 1 is evicted

        PageResidency r = residency(h);
        assertThat(r.isSummary(pageIndex(1, 0))).isTrue();
        SurfaceGrid evictedGrid = h.queries().surfaces();
        assertThat(evictedGrid.resident(1, 0)).isFalse();
        assertThat(evictedGrid.count(18, 4)).isZero();
        assertThatThrownBy(() -> evictedGrid.page(1, 0)).isInstanceOf(IllegalStateException.class);

        // Re-publish the exact same TerrainPage for (1, 0).
        int evictedBefore = h.events(PageEvicted.class).size();
        h.publish(buildPage(world, 1, 0));
        h.step();

        assertThat(r.isResident(pageIndex(1, 0))).isTrue();
        assertThat(r.residentCount()).isEqualTo(CAP);
        assertThat(h.events(PageEvicted.class)).hasSize(evictedBefore + 1);

        SurfaceGrid restoredGrid = h.queries().surfaces();
        SurfaceGrid expectedGrid = reference.queries().surfaces();
        assertThat(restoredGrid.resident(1, 0)).isTrue();
        assertThat(restoredGrid.page(1, 0).hash())
                .isEqualTo(expectedGrid.page(1, 0).hash());
        for (int z = 0; z < 16; z++) {
            for (int x = 16; x < 32; x++) {
                assertThat(restoredGrid.count(x, z)).isEqualTo(expectedGrid.count(x, z));
                for (int layer = 0; layer < expectedGrid.count(x, z); layer++) {
                    assertThat(restoredGrid.component(restoredGrid.node(x, z, layer)))
                            .isEqualTo(expectedGrid.component(expectedGrid.node(x, z, layer)));
                }
            }
        }
    }

    @Test
    void moveOrderToGoalOnSummaryPageMarchesAbstractlyAndWantsItOnce() {
        VoxelWorld world = VoxelFixtures.flat(SIZE, SIZE, 16, 1);
        SimHarness h = openHarness();
        h.publishAll(world);
        h.runTicks(5); // 0..79 evicted; (1, 0) and (2, 0) are SUMMARY, (8, 7) is RESIDENT

        int[] units = h.spawn(F0, new Vec2d(8 * 16 + 8.5, 7 * 16 + 8.5), 2, 2.0);
        int beforeEvents = h.events(PageWanted.class).size();
        MatchState state = KernelAccess.state(h.core());

        // Both units ordered to the same SUMMARY page (1, 0): the goal is searched (T10), the units cross the pages
        // between abstractly, and at the last portal the first of them to arrive wants the page, once.
        h.submit(PlayerSlot.ADMIN, Move.replace(UnitSet.of(units), new Vec2d(24.5, 8.5)));
        assertThat(h.runUntil(() -> waiting(state, units), 3_000)).isTrue();
        beforeEvents = h.events(PageWanted.class).size();
        h.runTicks(60);
        assertThat(h.queries().pathStats().noPath()).isZero();
        List<PageWanted> wanted = h.events(PageWanted.class);
        assertThat(wanted.subList(beforeEvents, wanted.size()))
                .as("the page, wanted every tick as one follow want for both units' group")
                .containsOnly(new PageWanted(1, 0, true))
                .hasSize(60);
        for (int u : units) {
            assertThat(h.queries().unit(u).state()).isEqualTo(UnitState.WALKING);
        }

        // A group (>= groupMin = 8) to SUMMARY page (2, 0): one group request, the members wait for the page, and it
        // is wanted once for all of them.
        int[] group = h.spawn(F0, new Vec2d(8 * 16 + 8.5, 7 * 16 + 8.5), MatchRules.DEFAULTS.groupMin(), 2.0);
        int beforeGroupWanted = h.events(PageWanted.class).size();
        h.submit(PlayerSlot.ADMIN, Move.replace(UnitSet.of(group), new Vec2d(2 * 16 + 8.5, 8.5)));
        assertThat(h.runUntil(() -> waiting(state, group), 3_000)).isTrue();
        beforeGroupWanted = h.events(PageWanted.class).size();
        h.runTicks(60);

        assertThat(h.queries().pathStats().groupRequests()).isEqualTo(1);
        List<PageWanted> afterGroup = h.events(PageWanted.class);
        assertThat(afterGroup.subList(beforeGroupWanted, afterGroup.size()))
                .as("the first units go on wanting theirs")
                .contains(new PageWanted(2, 0, true))
                .containsOnly(new PageWanted(1, 0, true), new PageWanted(2, 0, true));
    }

    private static boolean waiting(MatchState state, int[] units) {
        for (int u : units) {
            if (!state.abstractTravel().waiting(dev.strategos.core.shared.Handle.index(u))) {
                return false;
            }
        }
        return true;
    }

    @Test
    void saveRestoreAndReplayKeepEqualStateHashesAcrossEvictions() {
        VoxelWorld world = VoxelFixtures.flat(SIZE, SIZE, 16, 1);
        world.fill(140, 1, 120, 140, 4, 150, VoxelFixtures.SOLID); // obstacle on resident pages

        SimHarness live = openHarness();
        live.publishAll(world);
        live.runTicks(5); // ticks 1..5: 80 pages evicted

        // Spawn units of both factions on resident pages (rows 7..11).
        int[] f0 = live.spawn(F0, new Vec2d(136.5, 136.5), 3, 2.0);
        int[] f1 = live.spawn(F1, new Vec2d(168.5, 168.5), 3, 2.0);

        // Issue commands, trigger a PageWanted, and re-publish a summary page before saving at tick 50.
        live.submit(PlayerSlot.ADMIN, Move.replace(UnitSet.of(f0), new Vec2d(152.5, 136.5)));
        live.submit(PlayerSlot.ADMIN, Move.replace(UnitSet.of(f1), new Vec2d(152.5, 168.5)));
        live.runTicks(15);
        live.publish(buildPage(world, 2, 1)); // re-residence + another eviction
        live.runTicks(28);
        assertThat(live.tick()).isEqualTo(50);

        // Save at tick 50 via MatchSnapshotCodec (JSON round-trip).
        MatchSnapshot raw = live.core().snapshot();
        JsonElement json = MatchSnapshotCodec.encode(JsonOps.INSTANCE, raw);
        MatchSnapshot decoded = MatchSnapshotCodec.decode(
                        new Dynamic<>(JsonOps.INSTANCE, json), Migrations.production())
                .getOrThrow();
        assertThat(decoded).isEqualTo(raw);

        // Capture slices and summaries from MatchQueries (as AreaTerrainStore does) before restoring.
        Map<Long, byte[]> residentSlices = new TreeMap<>();
        Map<Integer, PageSummary> infSummaries = new TreeMap<>();
        Map<Integer, PageSummary> lrgSummaries = new TreeMap<>();
        Map<Integer, PageSummary> wtrSummaries = new TreeMap<>();
        MatchQueries liveQueries = live.queries();
        for (int p = 0; p < CHUNKS * CHUNKS; p++) {
            MatchQueries.PageState st = liveQueries.pageState(p);
            if (st == MatchQueries.PageState.RESIDENT) {
                byte[] slice = liveQueries.pageSlice(p);
                assertThat(slice).isNotNull();
                residentSlices.put(liveQueries.pageSliceHash(p), slice);
            } else if (st == MatchQueries.PageState.SUMMARY) {
                infSummaries.put(p, liveQueries.pageSummary(p, MobilityClass.INFANTRY));
                lrgSummaries.put(p, liveQueries.pageSummary(p, MobilityClass.LARGE));
                wtrSummaries.put(p, liveQueries.pageSummary(p, MobilityClass.NAVAL));
            }
        }
        SummarySource summarySource = (page, mobility) -> (mobility == MobilityClass.INFANTRY
                        ? infSummaries
                        : mobility == MobilityClass.NAVAL ? wtrSummaries : lrgSummaries)
                .get(page);

        SimHarness restored = SimHarness.restore(decoded, TemplateSet.builtin(), residentSlices::get, summarySource);
        assertThat(restored.stateHash()).isEqualTo(live.stateHash());

        // Step both runs to N + 200 with identical commands and re-publications; check hash every 50 ticks.
        for (int t = 1; t <= 200; t++) {
            switch (t) {
                case 30 -> {
                    Move m = Move.replace(UnitSet.of(f0), new Vec2d(136.5, 168.5));
                    live.submit(PlayerSlot.ADMIN, m);
                    restored.submit(PlayerSlot.ADMIN, m);
                }
                case 80 -> {
                    // Re-publish a SUMMARY page on both matches.
                    TerrainPage p = buildPage(world, 4, 2);
                    live.publish(p);
                    restored.publish(p);
                }
                case 120 -> {
                    // Order toward a SUMMARY page (yields NO_PATH + PageWanted).
                    Move m = Move.replace(UnitSet.of(f1), new Vec2d(24.5, 8.5));
                    live.submit(PlayerSlot.ADMIN, m);
                    restored.submit(PlayerSlot.ADMIN, m);
                }
                case 160 -> {
                    Move m = Move.replace(UnitSet.of(f0), new Vec2d(168.5, 136.5));
                    live.submit(PlayerSlot.ADMIN, m);
                    restored.submit(PlayerSlot.ADMIN, m);
                }
                default -> {}
            }
            live.step();
            restored.step();
            if (t % 50 == 0) {
                assertThat(restored.stateHash())
                        .as("restored hash at tick %d", live.tick())
                        .isEqualTo(live.stateHash());
            }
        }
        assertThat(restored.stateHash()).isEqualTo(live.stateHash());

        // Replaying from the start equals the uninterrupted run's hash too.
        ReplayResult replay = live.replay();
        assertThat(replay.matches()).isTrue();
        assertThat(replay.finalTick()).isEqualTo(live.tick());
        assertThat(replay.finalHash()).isEqualTo(live.stateHash());
    }

    @Test
    void arenaMatchHasNoResidencyAndOmitsResidencyFromBlob() {
        VoxelWorld world = VoxelFixtures.flat(64, 64, 16, 1);
        SimHarness h = SimHarness.builder().size(64, 64).build();
        h.publishAll(world);
        int[] units = h.spawn(F0, new Vec2d(8.5, 8.5), 2, 2.0);
        h.submit(PlayerSlot.ADMIN, Move.replace(UnitSet.of(units), new Vec2d(48.5, 48.5)));
        h.runTicks(100);

        assertThat(KernelAccess.state(h.core()).terrain().residency()).isNull();
        assertThat(h.events(PageEvicted.class)).isEmpty();
        assertThat(h.events(PageWanted.class)).isEmpty();

        MatchSnapshot snapshot = h.core().snapshot();
        assertThat(snapshot.residency()).isNull();
        JsonObject encoded =
                MatchSnapshotCodec.encode(JsonOps.INSTANCE, snapshot).getAsJsonObject();
        assertThat(encoded.has("residency")).isFalse();
        assertThat(encoded.getAsJsonObject("config").getAsJsonObject("rules").has("residentPages"))
                .isFalse();
    }

    @Test
    void ruleChangeCanAdjustResidentPagesWithinMinimum() {
        SimHarness h = openHarness();
        h.submit(PlayerSlot.ADMIN, new RuleChange("residentPages", "128"));
        h.step();
        assertThat(h.queries().config().rules().residentPages()).isEqualTo(128);

        h.submit(PlayerSlot.ADMIN, new RuleChange("residentPages", "32")); // below minimum 64 -> rejected
        h.step();
        assertThat(h.queries().config().rules().residentPages()).isEqualTo(128);
    }

    @Test
    void outsidePagesInPartialMaskDoNotCountAgainstCapAndEditsWaitUntilReResidence() {
        // 12 x 12 box where row z=0..1 (24 pages) is OUTSIDE, leaving 120 pages inside mask, cap = 64.
        ChunkMask mask = ChunkMask.of(CHUNKS, CHUNKS, (cx, cz) -> cz >= 2);
        MatchBounds bounds = new MatchBounds(SIZE, SIZE, 0, 16, 1.0, mask);
        VoxelWorld world = VoxelFixtures.flat(SIZE, SIZE, 16, 1);
        SimHarness h = SimHarness.builder().bounds(bounds).rules(openRules()).build();
        h.publishAll(world);
        h.runTicks(4); // 120 in-mask pages -> 56 excess -> 4 ticks at EVICT_PER_TICK=16; 24 OUTSIDE untouched.

        PageResidency r = residency(h);
        assertThat(r.residentCount()).isEqualTo(CAP);
        for (int pz = 0; pz < 2; pz++) {
            for (int px = 0; px < CHUNKS; px++) {
                assertThat(r.isOutside(pageIndex(px, pz))).isTrue();
            }
        }
        // Page (0, 2) = index 24 is SUMMARY. Edit a voxel inside (0, 2) while it is SUMMARY.
        int summaryIdx = pageIndex(0, 2);
        assertThat(r.isSummary(summaryIdx)).isTrue();
        MatchState state = KernelAccess.state(h.core());
        state.editVoxel(8, 2, 36, VoxelFixtures.SOLID); // wall block at (8, 2, 36) inside SUMMARY page (0, 2)

        // Advance past pageK=4 ticks: rebuildEdited must skip SUMMARY page (0, 2) and keep edit pending.
        h.runTicks(4);
        assertThat(r.isSummary(summaryIdx)).isTrue();
        assertThat(h.queries().surfaces().resident(0, 2)).isFalse();
        assertThat(state.terrainEdits().count(summaryIdx)).isPositive();

        // Re-publish (0, 2): pending edit applies during publication!
        h.publish(buildPage(world, 0, 2));
        h.step();
        assertThat(r.isResident(summaryIdx)).isTrue();
        assertThat(h.queries().surfaces().resident(0, 2)).isTrue();
        assertThat(h.queries().surfaces().count(8, 36)).isPositive();
    }

    @Test
    void codecRejectsMalformedResidencyAsError() {
        VoxelWorld world = VoxelFixtures.flat(SIZE, SIZE, 16, 1);
        SimHarness h = openHarness();
        h.publishAll(world);
        h.runTicks(5);
        JsonObject good =
                MatchSnapshotCodec.encode(JsonOps.INSTANCE, h.core().snapshot()).getAsJsonObject();

        // Corrupt summaryBits length.
        JsonObject badBits = good.deepCopy();
        badBits.getAsJsonObject("residency").getAsJsonArray("summaryBits").remove(0);
        assertThat(MatchSnapshotCodec.decode(new Dynamic<>(JsonOps.INSTANCE, badBits), Migrations.production())
                        .error())
                .isPresent();

        // Corrupt infantryHashes count.
        JsonObject badCount = good.deepCopy();
        badCount.getAsJsonObject("residency").getAsJsonArray("infantryHashes").remove(0);
        assertThat(MatchSnapshotCodec.decode(new Dynamic<>(JsonOps.INSTANCE, badCount), Migrations.production())
                        .error())
                .isPresent();

        // Corrupt lastOccupied on an OUTSIDE page in a partial-mask match.
        ChunkMask partialMask = ChunkMask.of(CHUNKS, CHUNKS, (cx, cz) -> cz >= 2);
        SimHarness partial = SimHarness.builder()
                .bounds(new MatchBounds(SIZE, SIZE, 0, 16, 1.0, partialMask))
                .rules(openRules())
                .build();
        partial.publishAll(world);
        partial.runTicks(4);
        JsonObject badOutsideTick = MatchSnapshotCodec.encode(
                        JsonOps.INSTANCE, partial.core().snapshot())
                .getAsJsonObject();
        badOutsideTick
                .getAsJsonObject("residency")
                .getAsJsonArray("lastOccupied")
                .set(0, new com.google.gson.JsonPrimitive(1L));
        assertThat(MatchSnapshotCodec.decode(new Dynamic<>(JsonOps.INSTANCE, badOutsideTick), Migrations.production())
                        .error())
                .isPresent();
    }

    @Test
    void measureResidentAndSummaryBytesAndEncodedResidencyBlobAt80Summaries() {
        VoxelWorld world = VoxelFixtures.flat(SIZE, SIZE, 16, 1);
        // Ensure a live large unit so large navigation is active and non-stale alongside infantry.
        TemplateSet templates = new TemplateSet(List.of(
                new UnitTemplate(TemplateSet.DEBUG_WALKER, 0, "strategos:unit_humanoid", 0.1875, 0.6f, 1.8f),
                new UnitTemplate(
                        new TemplateId("strategos:unit/large_test"),
                        1,
                        "Large test",
                        List.of("Cavalry"),
                        0.1875,
                        45,
                        "large",
                        "strategos:unit_mount",
                        "horse",
                        "",
                        1.4f,
                        2f,
                        0.7)));
        int largeIdx = 1;

        // Baseline: all 144 pages resident.
        SimHarness full = SimHarness.builder()
                .bounds(maskedBounds())
                .rules(openRules().withResidentPages(4_096))
                .templates(templates)
                .build();
        full.publishAll(world);
        KernelAccess.state(full.core()).spawnUnit(largeIdx, 0, 168.5, 1.0, 168.5, 0f);
        full.step();
        MatchState fullState = KernelAccess.state(full.core());
        long fullInfBytes = fullState.surfaces(MobilityClass.INFANTRY).bytes();
        long fullLargeBytes = fullState.surfaces(MobilityClass.LARGE).bytes();

        // Evicted: 64 resident + 80 summaries.
        SimHarness evicted = SimHarness.builder()
                .bounds(maskedBounds())
                .rules(openRules())
                .templates(templates)
                .build();
        evicted.publishAll(world);
        KernelAccess.state(evicted.core()).spawnUnit(largeIdx, 0, 168.5, 1.0, 168.5, 0f);
        evicted.runTicks(5);
        MatchState evictedState = KernelAccess.state(evicted.core());
        assertThat(residency(evicted).residentCount()).isEqualTo(CAP);
        for (int p = 0; p < CHUNKS * CHUNKS; p++) {
            int px = p % CHUNKS;
            int pz = p / CHUNKS;
            assertThat(evictedState.surfaces(MobilityClass.LARGE).resident(px, pz))
                    .as("large grid residency matches infantry at (%d, %d)", px, pz)
                    .isEqualTo(evictedState.surfaces(MobilityClass.INFANTRY).resident(px, pz));
        }

        long evInfBytes = evictedState.surfaces(MobilityClass.INFANTRY).bytes();
        long evLargeBytes = evictedState.surfaces(MobilityClass.LARGE).bytes();
        PageSummary sampleInf = residency(evicted).infantrySummary(0);
        PageSummary sampleLarge = residency(evicted).largeSummary(0);
        assertThat(sampleInf).isNotNull();
        assertThat(sampleLarge).isNotNull();

        MatchSnapshot snapshot = evicted.core().snapshot();
        JsonObject encoded =
                MatchSnapshotCodec.encode(JsonOps.INSTANCE, snapshot).getAsJsonObject();
        JsonElement residencyJson = encoded.get("residency");
        assertThat(residencyJson).isNotNull();
        int residencyJsonBytes = residencyJson.toString().getBytes(StandardCharsets.UTF_8).length;
        int rawSummaryBytes = 0;
        PageResidency evResidency = residency(evicted);
        for (int p = 0; p < evResidency.totalPages(); p++) {
            if (evResidency.isSummary(p)) {
                rawSummaryBytes += evResidency.infantrySummary(p).encode().length;
                rawSummaryBytes += evResidency.largeSummary(p).encode().length;
            }
        }

        double infPerResident = (double) fullInfBytes / 144.0;
        double largePerResident = (double) fullLargeBytes / 144.0;
        double infSummaryDelta = (evInfBytes - CAP * infPerResident) / 80.0;
        double largeSummaryDelta = (evLargeBytes - CAP * largePerResident) / 80.0;

        System.out.printf(
                "MEASUREMENT: 144-page harness (64 resident, 80 summaries)%n"
                        + "  infantry: allResident=%.1f B/page (total %d B), with80Summaries total=%d B, "
                        + "summary.bytes()=%d B (net delta/summary=%.1f B)%n"
                        + "  large:    allResident=%.1f B/page (total %d B), with80Summaries total=%d B, "
                        + "summary.bytes()=%d B (net delta/summary=%.1f B)%n"
                        + "  residency blob at 80 summaries: rawSummaries=%d B (+bitset/ticks=%d B), json=%d B%n",
                infPerResident,
                fullInfBytes,
                evInfBytes,
                sampleInf.bytes(),
                infSummaryDelta,
                largePerResident,
                fullLargeBytes,
                evLargeBytes,
                sampleLarge.bytes(),
                largeSummaryDelta,
                rawSummaryBytes,
                snapshot.residency().summaryBits().size() * Long.BYTES
                        + snapshot.residency().lastOccupied().size() * Long.BYTES,
                residencyJsonBytes);
    }

    @Test
    void unpublishedPagesAreNotCountedOrEvictedAndEmitNothing() {
        VoxelWorld world = VoxelFixtures.flat(SIZE, SIZE, 16, 1);
        SimHarness h = openHarness(); // 12x12 masked space, cap = 64
        PageResidency r = residency(h);
        assertThat(r.residentCount()).isZero();

        // Publish only 20 pages (< CAP).
        for (int p = 0; p < 20; p++) {
            h.publish(buildPage(world, p % CHUNKS, p / CHUNKS));
        }
        h.step();

        assertThat(r.residentCount()).isEqualTo(20);
        assertThat(h.events(PageEvicted.class)).isEmpty();
        assertThat(h.events(PageWanted.class)).isEmpty();

        // Publish 50 more pages -> 70 resident (> 64): only 6 of the 70 published pages are evicted.
        for (int p = 20; p < 70; p++) {
            h.publish(buildPage(world, p % CHUNKS, p / CHUNKS));
        }
        h.step();

        assertThat(r.residentCount()).isEqualTo(CAP);
        assertThat(h.events(PageEvicted.class)).hasSize(6);
        for (int p = 70; p < 144; p++) {
            assertThat(r.isResident(p)).isFalse();
            assertThat(r.isSummary(p)).isFalse();
        }
    }

    @Test
    void partialPublishedOpenWorldSaveRestoreKeepsUnpublishedPages() {
        VoxelWorld world = VoxelFixtures.flat(SIZE, SIZE, 16, 1);
        SimHarness live = openHarness();
        for (int p = 0; p < 20; p++) {
            live.publish(buildPage(world, p % CHUNKS, p / CHUNKS));
        }
        live.runTicks(3);
        assertThat(residency(live).residentCount()).isEqualTo(20);

        MatchSnapshot raw = live.core().snapshot();
        Map<Long, byte[]> residentSlices = new TreeMap<>();
        for (PageRef ref : raw.pages()) {
            if (!ref.pending()) {
                residentSlices.put(
                        ref.slice(),
                        world.slice(new PageCoord(ref.x(), ref.z())).encode());
            }
        }
        SimHarness restored = SimHarness.restore(raw, TemplateSet.builtin(), residentSlices::get);
        assertThat(residency(restored).residentCount()).isEqualTo(20);
        assertThat(restored.stateHash()).isEqualTo(live.stateHash());

        live.step();
        restored.step();
        assertThat(restored.stateHash()).isEqualTo(live.stateHash());
    }

    @Test
    void unmaskedMatchRefusesNonDefaultResidentPagesAndRuleChange() {
        MatchBounds arenaBounds = new MatchBounds(64, 64, 0, 16, 1.0);
        assertThatThrownBy(() ->
                        new MatchConfig(new MatchId(1), 42L, arenaBounds, 2, MatchRules.DEFAULTS.withResidentPages(64)))
                .isInstanceOf(IllegalArgumentException.class);

        SimHarness arena = SimHarness.builder().size(64, 64).build();
        arena.submit(PlayerSlot.ADMIN, new RuleChange("residentPages", "128"));
        arena.step();
        assertThat(arena.queries().config().rules().residentPages()).isEqualTo(MatchRules.DEFAULT_RESIDENT_PAGES);
        assertThat(arena.results()).anySatisfy(cr -> {
            assertThat(cr.outcome()).isEqualTo(CommandOutcome.REJECTED);
            assertThat(cr.firstReason()).isEqualTo(RejectReason.UNSUPPORTED);
        });
    }

    @Test
    void loweringResidentPagesEvictsAtMostEvictPerTick() {
        VoxelWorld world = VoxelFixtures.flat(SIZE, SIZE, 16, 1);
        SimHarness h = SimHarness.builder()
                .bounds(maskedBounds())
                .rules(openRules().withResidentPages(128))
                .build();
        h.publishAll(world);
        h.step(); // 144 -> 128 in 1 tick (16 excess)
        PageResidency r = residency(h);
        assertThat(r.residentCount()).isEqualTo(128);

        h.submit(PlayerSlot.ADMIN, new RuleChange("residentPages", "64"));
        for (int k = 1; k <= 4; k++) {
            int before = h.events(PageEvicted.class).size();
            h.step();
            assertThat(h.events(PageEvicted.class)).hasSize(before + PageResidency.EVICT_PER_TICK);
            assertThat(r.residentCount()).isEqualTo(128 - k * PageResidency.EVICT_PER_TICK);
        }
        assertThat(r.residentCount()).isEqualTo(64);
    }

    @Test
    void liveUnitStandingOnSummaryPageWantsPageEveryTick() {
        VoxelWorld world = VoxelFixtures.flat(SIZE, SIZE, 16, 1);
        SimHarness h = openHarness();
        h.publishAll(world);
        h.runTicks(5); // page (0, 0) is SUMMARY

        PageResidency r = residency(h);
        assertThat(r.isSummary(0)).isTrue();
        KernelAccess.state(h.core()).spawnUnit(0, 0, 8.5, 1.0, 8.5, 0f);

        for (int t = 0; t < 3; t++) {
            int before = h.events(PageWanted.class).size();
            h.step();
            List<PageWanted> wanted = h.events(PageWanted.class);
            assertThat(wanted.subList(before, wanted.size())).containsExactly(new PageWanted(0, 0));
        }

        // Republishing (0, 0) stops the per-tick PageWanted for (0, 0).
        h.publish(buildPage(world, 0, 0));
        int before = h.events(PageWanted.class).size();
        h.step();
        assertThat(r.isResident(0)).isTrue();
        List<PageWanted> afterRepublish = h.events(PageWanted.class);
        assertThat(afterRepublish.subList(before, afterRepublish.size())).doesNotContain(new PageWanted(0, 0));
        int steadyBefore = afterRepublish.size();
        h.step();
        assertThat(h.events(PageWanted.class)).hasSize(steadyBefore);
    }

    @Test
    void pathDeliveryAcrossNewlyEvictedPageKeepsTheOrderAsksAgainAndWantsPage() {
        VoxelWorld world = VoxelFixtures.flat(SIZE, SIZE, 16, 1);
        SimHarness h = openHarness();
        h.publishAll(world);
        h.runTicks(5); // 0..79 SUMMARY, 80..143 RESIDENT (lastOccupied = 0)

        // Publish (0..3, 0) at tick 6 -> lastOccupied = 6; bump (0,0), (3,0), and 84..143 so (1,0) and (2,0) are
        // oldest.
        for (int px = 0; px <= 3; px++) {
            h.publish(buildPage(world, px, 0));
        }
        h.step(); // tick 6: 80..83 evicted, 84..143 and 0..3 resident

        MatchState state = KernelAccess.state(h.core());
        int[] temps = new int[2 + (144 - 84)];
        int ti = 0;
        temps[ti++] = state.spawnUnit(0, 0, 8.5, 1.0, 8.5, 0f);
        temps[ti++] = state.spawnUnit(0, 0, 3 * 16 + 8.5, 1.0, 8.5, 0f);
        for (int p = 84; p < 144; p++) {
            temps[ti++] = state.spawnUnit(0, 0, (p % CHUNKS) * 16 + 8.5, 1.0, (p / CHUNKS) * 16 + 8.5, 0f);
        }
        h.step(); // tick 7: lastOccupied = 7 for (0,0), (3,0), 84..143; (1,0) and (2,0) remain at 6
        for (int handle : temps) {
            state.removeUnit(handle);
        }

        int[] unit = h.spawn(F0, new Vec2d(8.5, 8.5), 1, 0); // tick 8 on (0, 0)
        // Request path from (0, 0) to (3, 0) across (1, 0) and (2, 0) (distance 48 > shortMove 24, due tick 9 + pathK =
        // 11).
        h.submit(PlayerSlot.ADMIN, Move.replace(UnitSet.of(unit), new Vec2d(3 * 16 + 8.5, 8.5)));
        h.step(); // tick 9: admitted, PathJob in flight

        // While job is in flight (tick 10), publish (0, 1) -> residentCount=65 -> oldest non-excluded page (1, 0)
        // evicted!
        h.publish(buildPage(world, 0, 1));
        h.step(); // tick 10: page (1, 0) evicted to SUMMARY in WORLD
        assertThat(residency(h).isSummary(pageIndex(1, 0))).isTrue();

        int wantedBefore = h.events(PageWanted.class).size();
        h.step(); // tick 11: PathJob delivered in INGEST -> crosses SUMMARY page (1, 0) -> BUSY + PageWanted(1, 0)
        // an eviction in flight is no answer to the order (an army marching across a capped open world met it by
        // chance): the unit keeps it, the route is dropped, and the unit asks again once the wanted page is back
        int unitIdx = dev.strategos.core.shared.Handle.index(unit[0]);
        assertThat(state.paths().status(unitIdx)).isEqualTo(dev.strategos.core.sim.nav.PathStatus.BUSY);
        assertThat(h.queries().pathStats().noPath()).isZero();
        assertThat(h.queries().unit(unit[0]).state()).isEqualTo(UnitState.WALKING);
        List<PageWanted> wanted = h.events(PageWanted.class);
        assertThat(wanted.subList(wantedBefore, wanted.size())).contains(new PageWanted(1, 0));
    }

    @Test
    void largeRebuildNextToSummaryNeighbourWantsSummaryPage() {
        VoxelWorld world = VoxelFixtures.flat(SIZE, SIZE, 16, 1);
        TemplateSet templates = new TemplateSet(List.of(
                new UnitTemplate(TemplateSet.DEBUG_WALKER, 0, "strategos:unit_humanoid", 0.1875, 0.6f, 1.8f),
                new UnitTemplate(
                        new TemplateId("strategos:unit/large_test"),
                        1,
                        "Large test",
                        List.of("Cavalry"),
                        0.1875,
                        45,
                        "large",
                        "strategos:unit_mount",
                        "horse",
                        "",
                        1.4f,
                        2f,
                        0.7)));
        SimHarness h = SimHarness.builder()
                .bounds(maskedBounds())
                .rules(openRules())
                .templates(templates)
                .build();
        h.publishAll(world);
        KernelAccess.state(h.core()).spawnUnit(1, 0, 168.5, 1.0, 168.5, 0f); // live large unit
        h.runTicks(5); // 0..79 SUMMARY, 80..143 RESIDENT

        // Publish (2, 0) -> (1, 0), (3, 0) and (2, 1) are SUMMARY neighbours of (2, 0).
        // Snapshot before publishing (2, 0) so we can verify restored strip and no-strip cases on the same state.
        MatchSnapshot snap = h.core().snapshot();
        MatchQueries q = h.queries();
        Map<Long, byte[]> slices = new TreeMap<>();
        Map<Integer, PageSummary> inf = new TreeMap<>();
        Map<Integer, PageSummary> lrg = new TreeMap<>();
        Map<Integer, PageSummary> wtr = new TreeMap<>();
        for (int p = 0; p < CHUNKS * CHUNKS; p++) {
            if (q.pageState(p) == MatchQueries.PageState.RESIDENT) {
                slices.put(q.pageSliceHash(p), q.pageSlice(p));
            } else if (q.pageState(p) == MatchQueries.PageState.SUMMARY) {
                inf.put(p, q.pageSummary(p, MobilityClass.INFANTRY));
                lrg.put(p, q.pageSummary(p, MobilityClass.LARGE));
                wtr.put(p, q.pageSummary(p, MobilityClass.NAVAL));
            }
        }
        SummarySource stripSource =
                (p, m) -> (m == MobilityClass.INFANTRY ? inf : m == MobilityClass.NAVAL ? wtr : lrg).get(p);
        SimHarness stripRestored = SimHarness.restore(snap, templates, slices::get, stripSource);

        // No-strip case: simulate a pre-strip summary for (1, 0) (halo == null, saved hash matches halo-less summary).
        int p10 = pageIndex(1, 0);
        SimHarness full = SimHarness.builder()
                .bounds(maskedBounds())
                .rules(openRules().withResidentPages(200))
                .templates(templates)
                .build();
        full.publishAll(world);
        full.step();
        PageSummary noStrip10 = PageSummary.of(KernelAccess.state(full.core()).surfaces(MobilityClass.LARGE), p10);
        assertThat(noStrip10.halo()).isNull();
        PageResidency.Saved origRes = snap.residency();
        assertThat(origRes).isNotNull();
        List<Long> patchedLargeHashes = new ArrayList<>(origRes.largeHashes());
        int p10Ordinal = 0;
        for (int p = 0; p < p10; p++) {
            if ((origRes.summaryBits().get(p >>> 6) & (1L << (p & 63))) != 0) {
                p10Ordinal++;
            }
        }
        patchedLargeHashes.set(p10Ordinal, noStrip10.hash());
        PageResidency.Saved noStripRes = new PageResidency.Saved(
                origRes.summaryBits(),
                origRes.lastOccupied(),
                origRes.infantryHashes(),
                patchedLargeHashes,
                origRes.nav());
        MatchSnapshot noStripSnap = new MatchSnapshot(
                snap.config(),
                snap.tick(),
                snap.templateSetHash(),
                snap.slots(),
                snap.units(),
                snap.pendingCommands(),
                snap.pages(),
                snap.paths(),
                snap.nextGroup(),
                snap.treasury(),
                snap.terrainEdits(),
                snap.nodes(),
                snap.buildings(),
                snap.ledger(),
                snap.carried(),
                snap.play(),
                snap.templateBindings(),
                noStripRes);
        SummarySource noStripSource =
                (p, m) -> (p == p10 && m == MobilityClass.LARGE) ? noStrip10 : stripSource.summary(p, m);
        SimHarness noStripRestored = SimHarness.restore(noStripSnap, templates, slices::get, noStripSource);

        // Strip-backed neighbours are NOT wanted in either live or restored.
        int beforeWanted = h.events(PageWanted.class).size();
        h.publish(buildPage(world, 2, 0));
        h.step();
        List<PageWanted> wanted = h.events(PageWanted.class);
        assertThat(wanted.subList(beforeWanted, wanted.size()))
                .doesNotContain(new PageWanted(1, 0), new PageWanted(3, 0), new PageWanted(2, 1));

        int beforeRestoredWanted = stripRestored.events(PageWanted.class).size();
        stripRestored.publish(buildPage(world, 2, 0));
        stripRestored.step();
        List<PageWanted> restoredWanted = stripRestored.events(PageWanted.class);
        assertThat(restoredWanted.subList(beforeRestoredWanted, restoredWanted.size()))
                .doesNotContain(new PageWanted(1, 0), new PageWanted(3, 0), new PageWanted(2, 1));

        // No-strip summary neighbour (1, 0) IS still wanted, while strip-backed (3, 0) is not.
        int beforeNoStripWanted = noStripRestored.events(PageWanted.class).size();
        noStripRestored.publish(buildPage(world, 2, 0));
        noStripRestored.step();
        List<PageWanted> noStripWanted = noStripRestored.events(PageWanted.class);
        assertThat(noStripWanted.subList(beforeNoStripWanted, noStripWanted.size()))
                .contains(new PageWanted(1, 0))
                .doesNotContain(new PageWanted(3, 0));
    }

    @Test
    void arenaFootprintReleaseOnSameTickPublicationStillFiresPageChangedAndClearsRebuild() {
        VoxelWorld world = VoxelFixtures.flat(64, 64, 16, 1);
        SimHarness h = SimHarness.builder().size(64, 64).build();
        h.publishAll(world);
        h.step(); // tick 1
        MatchState state = KernelAccess.state(h.core());
        int pageK = state.config().rules().pageK();

        state.blockColumn(8, 8);
        h.runTicks(pageK); // passes next pageK boundary so footprint is rebuilt onto page (0, 0)
        while (h.tick() % pageK != 1) {
            h.step();
        }

        long beforeChange = state.paths().lastPageChange();
        // Same tick (not a pageK multiple): release footprint AND republish page (0, 0) with the same slice.
        state.releaseColumn(8, 8);
        h.publish(buildPage(world, 0, 0));
        h.step();
        assertThat(state.paths().lastPageChange()).isEqualTo(beforeChange);
        assertThat(state.terrain().hasPendingRebuilds()).isTrue();

        // Also edit a never-captured page (out of bounds for 64x64? No, use a fresh harness where page (1,0) isn't
        // captured):
        // First verify page (0, 0)'s release fires pageChanged and clears rebuild at the pageK boundary.
        while (h.tick() % pageK != 0) {
            h.step();
        }
        assertThat(state.paths().lastPageChange()).isEqualTo(h.tick());
        assertThat(state.terrain().hasPendingRebuilds()).isFalse();

        // Arena edit on a never-captured page is cleared at rebuildEdited without keeping rebuild set.
        SimHarness partialArena = SimHarness.builder().size(64, 64).build();
        MatchState pState = KernelAccess.state(partialArena.core());
        pState.editVoxel(8, 2, 8, VoxelFixtures.SOLID);
        assertThat(pState.terrain().hasPendingRebuilds()).isTrue();
        partialArena.runTicks(pageK);
        assertThat(pState.terrain().hasPendingRebuilds()).isFalse();
    }

    @Test
    void restoreWithMissingOrMismatchedSummaryMakesPageUnpublishedWithOneWarning() {
        VoxelWorld world = VoxelFixtures.flat(SIZE, SIZE, 16, 1);
        SimHarness live = openHarness();
        live.publishAll(world);
        live.runTicks(5);

        MatchSnapshot snapshot = live.core().snapshot();
        MatchQueries q = live.queries();
        Map<Long, byte[]> slices = new TreeMap<>();
        Map<Integer, PageSummary> inf = new TreeMap<>();
        Map<Integer, PageSummary> lrg = new TreeMap<>();
        Map<Integer, PageSummary> wtr = new TreeMap<>();
        int targetSummary = -1;
        int otherSummary = -1;
        int sampleResident = -1;
        for (int p = 0; p < CHUNKS * CHUNKS; p++) {
            switch (q.pageState(p)) {
                case RESIDENT -> {
                    if (sampleResident < 0) sampleResident = p;
                    byte[] raw = q.pageSlice(p);
                    assertThat(raw).isNotNull();
                    slices.put(q.pageSliceHash(p), raw);
                }
                case SUMMARY -> {
                    if (targetSummary < 0) targetSummary = p;
                    else if (otherSummary < 0) otherSummary = p;
                    inf.put(p, q.pageSummary(p, MobilityClass.INFANTRY));
                    lrg.put(p, q.pageSummary(p, MobilityClass.LARGE));
                    wtr.put(p, q.pageSummary(p, MobilityClass.NAVAL));
                }
                default -> {}
            }
        }
        assertThat(targetSummary).isNotNegative();
        assertThat(otherSummary).isNotNegative();
        assertThat(sampleResident).isNotNegative();

        // pageSlice returns a defensive copy: mutating it does not change core state.
        byte[] firstCopy = q.pageSlice(sampleResident);
        byte[] secondCopy = q.pageSlice(sampleResident);
        firstCopy[0] ^= 0x55;
        assertThat(q.pageSlice(sampleResident)).isEqualTo(secondCopy);

        // Missing summary -> that page becomes UNPUBLISHED, one warning, no throw.
        int missingPage = targetSummary;
        List<String> missingWarnings = new ArrayList<>();
        MatchState missingState = Snapshots.restore(
                snapshot,
                TemplateSet.builtin(),
                new MatchLog(recordingLogger(missingWarnings), snapshot.config().id()),
                slices::get,
                (p, m) -> p == missingPage
                        ? null
                        : (m == MobilityClass.INFANTRY
                                ? inf.get(p)
                                : m == MobilityClass.NAVAL ? wtr.get(p) : lrg.get(p)));
        assertThat(missingWarnings).hasSize(1);
        assertThat(missingState.terrain().pageState(missingPage)).isEqualTo(MatchQueries.PageState.UNPUBLISHED);
        assertThat(missingState.terrain().residency().isSummary(missingPage)).isFalse();
        assertThat(missingState
                        .surfaces()
                        .page(missingPage % CHUNKS, missingPage / CHUNKS)
                        .count(0))
                .isZero();
        assertThat(missingState.terrain().pageState(otherSummary)).isEqualTo(MatchQueries.PageState.SUMMARY);

        // Re-capturing the unpublished page restores residency.
        SimHarness reCaptured = SimHarness.restore(
                snapshot,
                TemplateSet.builtin(),
                slices::get,
                (p, m) -> p == missingPage
                        ? null
                        : (m == MobilityClass.INFANTRY
                                ? inf.get(p)
                                : m == MobilityClass.NAVAL ? wtr.get(p) : lrg.get(p)));
        assertThat(reCaptured.queries().pageState(missingPage)).isEqualTo(MatchQueries.PageState.UNPUBLISHED);
        reCaptured.publish(buildPage(world, missingPage % CHUNKS, missingPage / CHUNKS));
        reCaptured.step();
        assertThat(reCaptured.queries().pageState(missingPage)).isEqualTo(MatchQueries.PageState.RESIDENT);

        // Mismatched summary (wrong page summary / wrong hash) -> UNPUBLISHED, one warning, no throw.
        int mismatchedPage = targetSummary;
        int wrongPage = otherSummary;
        List<String> mismatchWarnings = new ArrayList<>();
        MatchState mismatchState = Snapshots.restore(
                snapshot,
                TemplateSet.builtin(),
                new MatchLog(
                        recordingLogger(mismatchWarnings), snapshot.config().id()),
                slices::get,
                (p, m) -> {
                    int lookup = p == mismatchedPage ? wrongPage : p;
                    return m == MobilityClass.INFANTRY
                            ? inf.get(lookup)
                            : m == MobilityClass.NAVAL ? wtr.get(lookup) : lrg.get(lookup);
                });
        assertThat(mismatchWarnings).hasSize(1);
        assertThat(mismatchState.terrain().pageState(mismatchedPage)).isEqualTo(MatchQueries.PageState.UNPUBLISHED);
    }

    @Test
    void restoreWithHaloLessCopyOfStripSummaryRejectsItAsMissing() {
        VoxelWorld world = VoxelFixtures.flat(SIZE, SIZE, 16, 1);
        SimHarness live = openHarness();
        live.publishAll(world);
        live.runTicks(5);

        MatchSnapshot snapshot = live.core().snapshot();
        MatchQueries q = live.queries();
        Map<Long, byte[]> slices = new TreeMap<>();
        Map<Integer, PageSummary> inf = new TreeMap<>();
        Map<Integer, PageSummary> lrg = new TreeMap<>();
        Map<Integer, PageSummary> wtr = new TreeMap<>();
        int targetSummary = -1;
        int otherSummary = -1;
        for (int p = 0; p < CHUNKS * CHUNKS; p++) {
            switch (q.pageState(p)) {
                case RESIDENT -> slices.put(q.pageSliceHash(p), q.pageSlice(p));
                case SUMMARY -> {
                    if (targetSummary < 0) targetSummary = p;
                    else if (otherSummary < 0) otherSummary = p;
                    inf.put(p, q.pageSummary(p, MobilityClass.INFANTRY));
                    lrg.put(p, q.pageSummary(p, MobilityClass.LARGE));
                    wtr.put(p, q.pageSummary(p, MobilityClass.NAVAL));
                }
                default -> {}
            }
        }
        assertThat(targetSummary).isNotNegative();
        assertThat(otherSummary).isNotNegative();
        assertThat(lrg.get(targetSummary).halo()).isNotNull();

        SimHarness full = SimHarness.builder()
                .bounds(maskedBounds())
                .rules(openRules().withResidentPages(200))
                .build();
        full.publishAll(world);
        full.step();
        PageSummary haloLessCopy =
                PageSummary.of(KernelAccess.state(full.core()).surfaces(MobilityClass.LARGE), targetSummary);
        assertThat(haloLessCopy.halo()).isNull();
        assertThat(haloLessCopy.hash()).isEqualTo(lrg.get(targetSummary).hash());

        int target = targetSummary;
        List<String> warnings = new ArrayList<>();
        MatchState restoredState = Snapshots.restore(
                snapshot,
                TemplateSet.builtin(),
                new MatchLog(recordingLogger(warnings), snapshot.config().id()),
                slices::get,
                (p, m) -> {
                    if (p == target && m == MobilityClass.LARGE) {
                        return haloLessCopy;
                    }
                    return m == MobilityClass.INFANTRY
                            ? inf.get(p)
                            : m == MobilityClass.NAVAL ? wtr.get(p) : lrg.get(p);
                });
        assertThat(warnings).hasSize(1);
        assertThat(restoredState.terrain().pageState(targetSummary)).isEqualTo(MatchQueries.PageState.UNPUBLISHED);
        assertThat(restoredState.terrain().residency().isSummary(targetSummary)).isFalse();
        assertThat(restoredState.terrain().pageState(otherSummary)).isEqualTo(MatchQueries.PageState.SUMMARY);
    }

    private static Logger recordingLogger(List<String> warnings) {
        return (Logger) Proxy.newProxyInstance(
                Logger.class.getClassLoader(), new Class<?>[] {Logger.class}, (proxy, method, args) -> {
                    String name = method.getName();
                    if (name.equals("isWarnEnabled")) {
                        return true;
                    }
                    if (name.equals("warn") && args != null && args.length > 0) {
                        warnings.add(String.valueOf(args[0]));
                    }
                    return name.startsWith("is") ? false : null;
                });
    }
}
