package dev.strategos.core.sim.nav;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.google.gson.JsonElement;
import com.mojang.serialization.Dynamic;
import com.mojang.serialization.JsonOps;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.SpawnUnits;
import dev.strategos.core.protocol.WireException;
import dev.strategos.core.protocol.WireReader;
import dev.strategos.core.protocol.WireWriter;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.sim.KernelAccess;
import dev.strategos.core.sim.MatchBounds;
import dev.strategos.core.sim.MatchQueries;
import dev.strategos.core.sim.MatchRules;
import dev.strategos.core.sim.MatchSnapshot;
import dev.strategos.core.sim.PageEvicted;
import dev.strategos.core.sim.SummarySource;
import dev.strategos.core.sim.TerrainPage;
import dev.strategos.core.sim.persist.MatchSnapshotCodec;
import dev.strategos.core.sim.persist.Migrations;
import dev.strategos.core.sim.space.ChunkMask;
import dev.strategos.core.testkit.SimHarness;
import dev.strategos.core.testkit.VoxelFixtures;
import dev.strategos.core.testkit.VoxelWorld;
import java.util.Arrays;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

/** M14 T2 (PERF-13): {@link HaloStrip} codec, eviction/return parity, and zero neighbour rebuilds. */
class HaloStripTest {
    private static final TemplateId HORSEMAN = new TemplateId("strategos:unit/horseman");
    private static final FactionSlot F0 = new FactionSlot(0);
    private static final int PAGES_X = 9;
    private static final int PAGES_Z = 8;

    private static final short SLAB = BlockClass.of(8, BlockClass.STANDABLE);
    private static final short FENCE = BlockClass.of(24, 0);
    private static final short HAZARD = BlockClass.of(0, BlockClass.PASSABLE | BlockClass.HAZARD);
    private static final short WATER = BlockClass.of(0, BlockClass.PASSABLE | BlockClass.WATER);
    private static final short DOOR = BlockClass.of(16, BlockClass.DOOR);

    @Test
    void supportingFloorMatchesPageBuilderAcrossSimpleAndComplexEdgeColumns() {
        VoxelWorld world = new VoxelWorld(16, 16, 16);
        world.fill(0, 0, 0, 15, 1, 15, VoxelFixtures.SOLID);
        // Column (0, 0): 1-block step up (y=2 solid)
        world.fill(0, 2, 0, 0, 2, 0, VoxelFixtures.SOLID);
        // Column (0, 2): slab at y=2
        world.fill(0, 2, 2, 0, 2, 2, SLAB);
        // Column (0, 4): fence at y=2
        world.fill(0, 2, 4, 0, 2, 4, FENCE);
        // Column (0, 6): hazard at y=3
        world.fill(0, 3, 6, 0, 3, 6, HAZARD);
        // Column (0, 8): overhang/bridge at y=5
        world.fill(0, 5, 8, 0, 5, 8, VoxelFixtures.SOLID);
        // Column (0, 10): water + door above ground
        world.fill(0, 2, 10, 0, 2, 10, WATER);
        world.fill(0, 3, 10, 0, 3, 10, DOOR);
        // Column (15, 15): all air
        world.fill(15, 0, 15, 15, 1, 15, VoxelFixtures.AIR);
        // Column (15, 0): solid to top
        world.fill(15, 0, 0, 15, 15, 0, VoxelFixtures.SOLID);

        VoxelSlice slice = world.slice(new PageCoord(0, 0));
        HaloStrip strip = HaloStrip.of(slice);

        int clearance = MobilityClass.LARGE.clearance();
        for (int ord = 0; ord < PageSummary.EDGE_COLUMNS; ord++) {
            int col = PageSummary.edgeColumn(ord);
            int x = col >> 4;
            int z = col & 15;
            for (int floor = 0; floor <= slice.height() * 16; floor++) {
                int expected = PageBuilder.supportingFloor(slice, x, z, floor, clearance);
                int actual = strip.supportingFloor(x, z, floor, clearance);
                assertThat(actual).as("col (%d, %d) floor=%d", x, z, floor).isEqualTo(expected);
            }
        }
    }

    @Test
    void pageSummaryWithHaloStripRoundTripsCountsBytesAndRejectsMalformedInput() {
        VoxelWorld flat = VoxelFixtures.flat(48, 48, 16, 1);
        SurfaceGrid flatGrid = flat.grid();
        int idx = 4; // page (1, 1)
        PageSummary withoutHalo = PageSummary.of(flatGrid, idx);
        HaloStrip simpleHalo = HaloStrip.of(flat.slice(new PageCoord(1, 1)));
        PageSummary withHalo = PageSummary.of(flatGrid, idx, simpleHalo);

        assertThat(simpleHalo.bytes()).isEqualTo(120);
        assertThat(withHalo.bytes()).isEqualTo(withoutHalo.bytes() + 120);

        byte[] encoded = withHalo.encode();
        PageSummary decoded = PageSummary.decode(encoded);
        assertThat(decoded).isEqualTo(withHalo);
        assertThat(decoded.hashCode()).isEqualTo(withHalo.hashCode());
        assertThat(decoded.halo()).isEqualTo(simpleHalo);

        // Embedded write/read leaves trailing data untouched.
        WireWriter embedded = new WireWriter();
        withHalo.write(embedded);
        embedded.writeInt(777);
        WireReader reader = new WireReader(embedded.toByteArray());
        assertThat(PageSummary.read(reader)).isEqualTo(withHalo);
        assertThat(reader.readInt()).isEqualTo(777);
        reader.expectEnd();

        // Truncated & trailing bytes rejected.
        assertThatThrownBy(() -> PageSummary.decode(Arrays.copyOf(encoded, encoded.length - 1)))
                .isInstanceOf(WireException.class);
        assertThatThrownBy(() -> PageSummary.decode(Arrays.copyOf(encoded, encoded.length + 1)))
                .isInstanceOf(WireException.class);

        // Out-of-range haloFloor (130) rejected.
        byte[] badFloor = encoded.clone();
        badFloor[withoutHalo.encode().length] = (byte) 130;
        assertThatThrownBy(() -> PageSummary.decode(badFloor)).isInstanceOf(WireException.class);

        // Inconsistent column height (haloClear changed by +1 on column 0) rejected.
        byte[] badClear = encoded.clone();
        int clearOffset = withoutHalo.encode().length + PageSummary.EDGE_COLUMNS;
        badClear[clearOffset] = (byte) (badClear[clearOffset] + 1);
        assertThatThrownBy(() -> PageSummary.decode(badClear)).isInstanceOf(WireException.class);

        // Complex strip with slab & overhang round-trips and rejects simple-encoded-as-complex.
        VoxelWorld complex = VoxelFixtures.flat(48, 48, 16, 1);
        complex.fill(16, 2, 16, 16, 2, 16, SLAB);
        complex.fill(16, 5, 18, 16, 5, 18, VoxelFixtures.SOLID);
        HaloStrip complexHalo = HaloStrip.of(complex.slice(new PageCoord(1, 1)));
        PageSummary complexSummary = PageSummary.of(flatGrid, idx, complexHalo);
        assertThat(PageSummary.decode(complexSummary.encode())).isEqualTo(complexSummary);

        // Encode a simple column with complex marker (255, index 0) -> rejected as non-canonical.
        WireWriter nonCanonical = new WireWriter();
        withoutHalo.write(nonCanonical);
        byte[] rawWithout = withoutHalo.encode();
        byte[] prefix = Arrays.copyOf(rawWithout, rawWithout.length - 1);
        WireWriter badComplex = new WireWriter();
        badComplex.writeRaw(prefix);
        badComplex.writeBoolean(true);
        badComplex.writeByte(255); // col 0 marked complex
        for (int i = 1; i < PageSummary.EDGE_COLUMNS; i++) {
            badComplex.writeByte(2);
        }
        badComplex.writeByte(0); // complex index 0
        for (int i = 1; i < PageSummary.EDGE_COLUMNS; i++) {
            badComplex.writeByte(14);
        }
        badComplex.writeVarInt(2); // 2 runs: SOLID(2) + CLEAR(14) -> simple!
        badComplex.writeByte(16 | (1 << 5));
        badComplex.writeVarInt(2);
        badComplex.writeByte(1 << 6);
        badComplex.writeVarInt(14);
        assertThatThrownBy(() -> PageSummary.decode(badComplex.toByteArray())).isInstanceOf(WireException.class);
    }

    @Test
    void evictingMiddleEastPageKeepsMiddlePageIdenticalAndRestoresIdenticallyWithoutRebuilds() {
        VoxelWorld world = threeByThreeWorld();
        SimHarness baseline = buildMatch(world, 100, false);
        SimHarness live = buildMatch(world, 64, true);

        // Baseline: (2, 1) resident; Live: only (2, 1) evicted to SUMMARY.
        assertThat(baseline.queries().pageState(pageIndex(2, 1))).isEqualTo(MatchQueries.PageState.RESIDENT);
        assertThat(live.queries().pageState(pageIndex(2, 1))).isEqualTo(MatchQueries.PageState.SUMMARY);
        assertThat(live.queries().pageState(pageIndex(1, 1))).isEqualTo(MatchQueries.PageState.RESIDENT);
        assertThat(live.queries()
                        .pageSummary(pageIndex(2, 1), MobilityClass.LARGE)
                        .halo())
                .isNotNull();

        SurfaceGrid baseLarge = KernelAccess.state(baseline.core()).surfaces(MobilityClass.LARGE);
        SurfaceGrid liveLarge = KernelAccess.state(live.core()).surfaces(MobilityClass.LARGE);
        assertPageIdentical(liveLarge, baseLarge, 1, 1);

        // Evict-then-restore: (1, 1) is rebuilt during restore while (2, 1) is SUMMARY (no slice).
        SimHarness restored = restoreOf(live);
        assertThat(restored.stateHash()).isEqualTo(live.stateHash());
        SurfaceGrid restoredLarge = KernelAccess.state(restored.core()).surfaces(MobilityClass.LARGE);
        assertThat(restored.queries().pageState(pageIndex(2, 1))).isEqualTo(MatchQueries.PageState.SUMMARY);
        assertPageIdentical(restoredLarge, baseLarge, 1, 1);
        assertThat(NavContent.digest(restoredLarge)).isEqualTo(NavContent.digest(liveLarge));

        // Returning (2, 1) unchanged rebuilds zero neighbours in BOTH live and restored.
        SurfacePage middleBeforeLive = liveLarge.page(1, 1);
        long versionBeforeLive = liveLarge.version();
        SurfacePage middleBeforeRestored = restoredLarge.page(1, 1);
        long versionBeforeRestored = restoredLarge.version();

        PageCoord eastCoord = new PageCoord(2, 1);
        TerrainPage sameEast =
                TerrainPage.build(eastCoord, world.slice(eastCoord), new PageBuilder(MobilityClass.INFANTRY));
        live.publish(sameEast);
        restored.publish(sameEast);
        live.step();
        restored.step();

        SurfaceGrid liveAfterReturn = KernelAccess.state(live.core()).surfaces(MobilityClass.LARGE);
        SurfaceGrid restoredAfterReturn = KernelAccess.state(restored.core()).surfaces(MobilityClass.LARGE);

        assertThat(liveAfterReturn.version())
                .as("only returning page published in live")
                .isEqualTo(versionBeforeLive + 1);
        assertThat(liveAfterReturn.page(1, 1)).isSameAs(middleBeforeLive);

        assertThat(restoredAfterReturn.version())
                .as("only returning page published in restored")
                .isEqualTo(versionBeforeRestored + 1);
        assertThat(restoredAfterReturn.page(1, 1)).isSameAs(middleBeforeRestored);
        assertThat(restored.stateHash()).isEqualTo(live.stateHash());
    }

    @Test
    void returningPageWithChangedEdgeRebuildsNeighbourInBothLiveAndRestored() {
        VoxelWorld world = threeByThreeWorld();
        SimHarness live = buildMatch(world, 64, true);
        SimHarness restored = restoreOf(live);

        SurfaceGrid liveBefore = KernelAccess.state(live.core()).surfaces(MobilityClass.LARGE);
        SurfaceGrid restoredBefore = KernelAccess.state(restored.core()).surfaces(MobilityClass.LARGE);
        long liveVersion = liveBefore.version();
        long restoredVersion = restoredBefore.version();
        long middleHashBefore = liveBefore.page(1, 1).hash();

        // Edit (2, 1)'s west border (x = 32, z = 18..23, away from corners): add a wall blocking (1, 1)'s east edge.
        world.fill(32, 2, 18, 32, 4, 23, VoxelFixtures.SOLID);
        PageCoord eastCoord = new PageCoord(2, 1);
        TerrainPage editedEast =
                TerrainPage.build(eastCoord, world.slice(eastCoord), new PageBuilder(MobilityClass.INFANTRY));
        live.publish(editedEast);
        restored.publish(editedEast);
        live.step();
        restored.step();

        SurfaceGrid liveAfter = KernelAccess.state(live.core()).surfaces(MobilityClass.LARGE);
        SurfaceGrid restoredAfter = KernelAccess.state(restored.core()).surfaces(MobilityClass.LARGE);

        // Both (2, 1) and rebuilt neighbour (1, 1) are published -> version + 2.
        assertThat(liveAfter.version()).isEqualTo(liveVersion + 2);
        assertThat(restoredAfter.version()).isEqualTo(restoredVersion + 2);
        assertThat(liveAfter.page(1, 1).hash()).isNotEqualTo(middleHashBefore);
        assertThat(restoredAfter.page(1, 1).hash())
                .isEqualTo(liveAfter.page(1, 1).hash());

        while (KernelAccess.state(live.core()).surfaces(MobilityClass.LARGE).backlog() > 0) {
            live.step();
        }
        while (KernelAccess.state(restored.core()).surfaces(MobilityClass.LARGE).backlog() > 0) {
            restored.step();
        }
        liveAfter = KernelAccess.state(live.core()).surfaces(MobilityClass.LARGE);
        restoredAfter = KernelAccess.state(restored.core()).surfaces(MobilityClass.LARGE);

        // Must match a fresh match built with the edited world.
        SimHarness freshEdited = buildMatch(world, 100, false);
        SurfaceGrid freshLarge = KernelAccess.state(freshEdited.core()).surfaces(MobilityClass.LARGE);
        assertPageIdentical(liveAfter, freshLarge, 1, 1);
        assertPageIdentical(restoredAfter, freshLarge, 1, 1);
        assertThat(restored.stateHash()).isEqualTo(live.stateHash());
    }

    @Test
    void footprintBlockAndReleaseOnEvictedPageEdgeRebuildsNeighbourIdenticallyLiveAndRestored() {
        VoxelWorld world = threeByThreeWorld();
        SimHarness baseline = buildMatch(world, 100, false);
        SimHarness live = buildMatch(world, 64, true);
        // Keep (1, 0) occupied so it stays resident when (2, 1) returns at the end under cap=64.
        baseline.submit(PlayerSlot.ADMIN, new SpawnUnits(HORSEMAN, F0, new Vec2d(20.5, 4.5), 1, 0));
        live.submit(PlayerSlot.ADMIN, new SpawnUnits(HORSEMAN, F0, new Vec2d(20.5, 4.5), 1, 0));
        baseline.step();
        live.step();

        assertThat(live.queries().pageState(pageIndex(2, 1))).isEqualTo(MatchQueries.PageState.SUMMARY);
        SurfaceGrid baseLarge = KernelAccess.state(baseline.core()).surfaces(MobilityClass.LARGE);
        long middleHashBefore = KernelAccess.state(live.core())
                .surfaces(MobilityClass.LARGE)
                .page(1, 1)
                .hash();
        long diagHashBefore = KernelAccess.state(live.core())
                .surfaces(MobilityClass.LARGE)
                .page(1, 0)
                .hash();

        // Place footprints on evicted (2, 1)'s west edge (32, 18) and NW corner (32, 16).
        dev.strategos.core.sim.MatchState liveState = KernelAccess.state(live.core());
        int gate = liveState.play().addGate(0, new int[] {(32 << 16) | 18, (32 << 16) | 16});
        int pageK = liveState.config().rules().pageK();
        do {
            live.step();
        } while (live.tick() % pageK != 0);
        settleLarge(live);

        SurfaceGrid liveAfterBlock = KernelAccess.state(live.core()).surfaces(MobilityClass.LARGE);
        assertThat(liveAfterBlock.page(1, 1).hash()).isNotEqualTo(middleHashBefore);
        assertThat(liveAfterBlock.page(1, 0).hash()).isNotEqualTo(diagHashBefore);

        SimHarness restoredAfterBlock = restoreOf(live);
        assertThat(restoredAfterBlock.stateHash()).isEqualTo(live.stateHash());
        SurfaceGrid restoredBlockLarge =
                KernelAccess.state(restoredAfterBlock.core()).surfaces(MobilityClass.LARGE);
        assertPageIdentical(liveAfterBlock, restoredBlockLarge, 1, 1);
        assertPageIdentical(liveAfterBlock, restoredBlockLarge, 1, 0);
        assertThat(NavContent.digest(restoredBlockLarge)).isEqualTo(NavContent.digest(liveAfterBlock));

        // Must also match a fresh match built with the same footprints from the start.
        SimHarness freshBlocked = buildMatch(world, 100, false);
        dev.strategos.core.sim.MatchState freshState = KernelAccess.state(freshBlocked.core());
        freshState.play().addGate(0, new int[] {(32 << 16) | 18, (32 << 16) | 16});
        do {
            freshBlocked.step();
        } while (freshBlocked.tick() % pageK != 0);
        settleLarge(freshBlocked);
        SurfaceGrid freshBlockedLarge = KernelAccess.state(freshBlocked.core()).surfaces(MobilityClass.LARGE);
        assertPageIdentical(liveAfterBlock, freshBlockedLarge, 1, 1);
        assertPageIdentical(liveAfterBlock, freshBlockedLarge, 1, 0);

        // Release both footprints while (2, 1) is still evicted -> neighbours return to baseline.
        liveState.play().removeGate(gate);
        do {
            live.step();
        } while (live.tick() % pageK != 0);
        settleLarge(live);

        SurfaceGrid liveAfterRelease = KernelAccess.state(live.core()).surfaces(MobilityClass.LARGE);
        assertPageIdentical(liveAfterRelease, baseLarge, 1, 1);
        assertPageIdentical(liveAfterRelease, baseLarge, 1, 0);

        SimHarness restoredAfterRelease = restoreOf(live);
        assertThat(restoredAfterRelease.stateHash()).isEqualTo(live.stateHash());
        SurfaceGrid restoredReleaseLarge =
                KernelAccess.state(restoredAfterRelease.core()).surfaces(MobilityClass.LARGE);
        assertPageIdentical(liveAfterRelease, restoredReleaseLarge, 1, 1);
        assertPageIdentical(liveAfterRelease, restoredReleaseLarge, 1, 0);
        assertThat(NavContent.digest(restoredReleaseLarge)).isEqualTo(NavContent.digest(liveAfterRelease));

        // Returning (2, 1) unchanged after the release rebuilds zero neighbours in both live and restored.
        long liveVersion = liveAfterRelease.version();
        long restoredVersion = restoredReleaseLarge.version();
        SurfacePage middleBefore = liveAfterRelease.page(1, 1);
        SurfacePage diagBefore = liveAfterRelease.page(1, 0);
        PageCoord eastCoord = new PageCoord(2, 1);
        TerrainPage sameEast =
                TerrainPage.build(eastCoord, world.slice(eastCoord), new PageBuilder(MobilityClass.INFANTRY));
        live.publish(sameEast);
        restoredAfterRelease.publish(sameEast);
        live.step();
        restoredAfterRelease.step();
        assertThat(KernelAccess.state(live.core()).surfaces(MobilityClass.LARGE).version())
                .isEqualTo(liveVersion + 1);
        assertThat(KernelAccess.state(live.core()).surfaces(MobilityClass.LARGE).page(1, 1))
                .isSameAs(middleBefore);
        assertThat(KernelAccess.state(live.core()).surfaces(MobilityClass.LARGE).page(1, 0))
                .isSameAs(diagBefore);
        assertThat(KernelAccess.state(restoredAfterRelease.core())
                        .surfaces(MobilityClass.LARGE)
                        .version())
                .isEqualTo(restoredVersion + 1);
        assertThat(restoredAfterRelease.stateHash()).isEqualTo(live.stateHash());
    }

    @Test
    void baseShiftBetweenEvictedAndResidentNeighboursMatchesBaselineAndRebuildsOnBaseChange() {
        SimHarness baseline = buildBaseShiftMatch(100, false, 5);
        SimHarness live = buildBaseShiftMatch(64, true, 5);

        assertThat(live.queries().pageState(pageIndex(2, 1))).isEqualTo(MatchQueries.PageState.SUMMARY);
        SurfaceGrid baseLarge = KernelAccess.state(baseline.core()).surfaces(MobilityClass.LARGE);
        SurfaceGrid liveLarge = KernelAccess.state(live.core()).surfaces(MobilityClass.LARGE);
        assertPageIdentical(liveLarge, baseLarge, 1, 1);

        SimHarness restored = restoreOf(live);
        assertThat(restored.stateHash()).isEqualTo(live.stateHash());
        SurfaceGrid restoredLarge = KernelAccess.state(restored.core()).surfaces(MobilityClass.LARGE);
        assertPageIdentical(restoredLarge, baseLarge, 1, 1);

        // Returning (2, 1) at the same base (5) rebuilds zero neighbours in live and restored.
        PageCoord eastCoord = new PageCoord(2, 1);
        TerrainPage sameBaseEast =
                TerrainPage.build(eastCoord, eastBaseShiftSlice(5), new PageBuilder(MobilityClass.INFANTRY));
        SurfacePage middleBeforeLive = liveLarge.page(1, 1);
        SurfacePage middleBeforeRestored = restoredLarge.page(1, 1);
        long liveVersion = liveLarge.version();
        long restoredVersion = restoredLarge.version();
        live.publish(sameBaseEast);
        restored.publish(sameBaseEast);
        live.step();
        restored.step();
        assertThat(KernelAccess.state(live.core()).surfaces(MobilityClass.LARGE).version())
                .isEqualTo(liveVersion + 1);
        assertThat(KernelAccess.state(live.core()).surfaces(MobilityClass.LARGE).page(1, 1))
                .isSameAs(middleBeforeLive);
        assertThat(KernelAccess.state(restored.core())
                        .surfaces(MobilityClass.LARGE)
                        .version())
                .isEqualTo(restoredVersion + 1);
        assertThat(KernelAccess.state(restored.core())
                        .surfaces(MobilityClass.LARGE)
                        .page(1, 1))
                .isSameAs(middleBeforeRestored);

        // Re-evict or test a fresh pair where (2, 1) returns with a shifted base (6 -> ground rises +1 block).
        SimHarness live2 = buildBaseShiftMatch(64, true, 5);
        SimHarness restored2 = restoreOf(live2);
        TerrainPage shiftedEast =
                TerrainPage.build(eastCoord, eastBaseShiftSlice(6), new PageBuilder(MobilityClass.INFANTRY));
        live2.publish(shiftedEast);
        restored2.publish(shiftedEast);
        live2.step();
        restored2.step();
        settleLarge(live2);
        settleLarge(restored2);

        SimHarness freshShifted = buildBaseShiftMatch(100, false, 6);
        SurfaceGrid freshShiftedLarge = KernelAccess.state(freshShifted.core()).surfaces(MobilityClass.LARGE);
        SurfaceGrid live2Large = KernelAccess.state(live2.core()).surfaces(MobilityClass.LARGE);
        SurfaceGrid restored2Large = KernelAccess.state(restored2.core()).surfaces(MobilityClass.LARGE);
        assertPageIdentical(live2Large, freshShiftedLarge, 1, 1);
        assertPageIdentical(restored2Large, freshShiftedLarge, 1, 1);
        assertThat(restored2.stateHash()).isEqualTo(live2.stateHash());
    }

    @Test
    void diagonalNeighbourMatchesBaselineAndRebuildsOnCornerEdit() {
        VoxelWorld world = threeByThreeWorld();
        // Put a 1-block step (y=1 over ground y=0) on (2, 1)'s NW corner (32, 16), diagonal to (1, 0)'s SE corner
        // (31, 15).
        world.fill(32, 1, 16, 32, 1, 16, VoxelFixtures.SOLID);

        SimHarness baseline = buildMatch(world, 100, false);
        SimHarness live = buildMatch(world, 64, true);
        // Keep (1, 0) occupied so it is not chosen as the eviction victim when (2, 1) returns under cap=64.
        baseline.submit(PlayerSlot.ADMIN, new SpawnUnits(HORSEMAN, F0, new Vec2d(20.5, 4.5), 1, 0));
        live.submit(PlayerSlot.ADMIN, new SpawnUnits(HORSEMAN, F0, new Vec2d(20.5, 4.5), 1, 0));
        baseline.step();
        live.step();
        SimHarness restored = restoreOf(live);

        SurfaceGrid baseLarge = KernelAccess.state(baseline.core()).surfaces(MobilityClass.LARGE);
        SurfaceGrid liveLarge = KernelAccess.state(live.core()).surfaces(MobilityClass.LARGE);
        SurfaceGrid restoredLarge = KernelAccess.state(restored.core()).surfaces(MobilityClass.LARGE);
        assertPageIdentical(liveLarge, baseLarge, 1, 0);
        assertPageIdentical(restoredLarge, baseLarge, 1, 0);

        long diagHashBefore = liveLarge.page(1, 0).hash();
        long liveVersion = liveLarge.version();
        long restoredVersion = restoredLarge.version();

        // Edit ONLY the NW corner (32, 16) to a wall when (2, 1) returns.
        world.fill(32, 1, 16, 32, 3, 16, VoxelFixtures.SOLID);
        PageCoord eastCoord = new PageCoord(2, 1);
        TerrainPage editedEast =
                TerrainPage.build(eastCoord, world.slice(eastCoord), new PageBuilder(MobilityClass.INFANTRY));
        live.publish(editedEast);
        restored.publish(editedEast);
        live.step();
        restored.step();
        settleLarge(live);
        settleLarge(restored);

        SurfaceGrid liveAfter = KernelAccess.state(live.core()).surfaces(MobilityClass.LARGE);
        SurfaceGrid restoredAfter = KernelAccess.state(restored.core()).surfaces(MobilityClass.LARGE);
        // (2, 1) plus its three neighbours sharing corner (32, 16): (1, 0), (2, 0), (1, 1).
        assertThat(liveAfter.version()).isEqualTo(liveVersion + 4);
        assertThat(restoredAfter.version()).isEqualTo(restoredVersion + 4);
        assertThat(liveAfter.page(1, 0).hash()).isNotEqualTo(diagHashBefore);

        SimHarness freshEdited = buildMatch(world, 100, false);
        SurfaceGrid freshLarge = KernelAccess.state(freshEdited.core()).surfaces(MobilityClass.LARGE);
        assertPageIdentical(liveAfter, freshLarge, 1, 0);
        assertPageIdentical(restoredAfter, freshLarge, 1, 0);
        assertThat(restored.stateHash()).isEqualTo(live.stateHash());
    }

    @Test
    void terrainEditWhileEvictedRebuildsNeighbourOnReturnInLiveAndRestored() {
        VoxelWorld world = threeByThreeWorld();
        SimHarness baseline = buildMatch(world, 100, false);
        SimHarness live = buildMatch(world, 64, true);

        // Apply a core terrain edit on evicted (2, 1)'s west edge while it is SUMMARY.
        dev.strategos.core.sim.MatchState liveState = KernelAccess.state(live.core());
        for (int z = 18; z <= 22; z++) {
            for (int y = 1; y <= 3; y++) {
                liveState.editVoxel(32, y, z, VoxelFixtures.SOLID);
            }
        }
        int pageK = liveState.config().rules().pageK();
        do {
            live.step();
        } while (live.tick() % pageK != 0);
        settleLarge(live);

        // While (2, 1) stays evicted, (1, 1) still matches the pre-edit baseline (HaloStrip holds pre-edit edge).
        SurfaceGrid baseLarge = KernelAccess.state(baseline.core()).surfaces(MobilityClass.LARGE);
        assertThat(live.queries().pageState(pageIndex(2, 1))).isEqualTo(MatchQueries.PageState.SUMMARY);
        assertPageIdentical(KernelAccess.state(live.core()).surfaces(MobilityClass.LARGE), baseLarge, 1, 1);

        SimHarness restored = restoreOf(live);
        assertThat(restored.stateHash()).isEqualTo(live.stateHash());

        // Returning (2, 1) with its unedited captured slice applies terrainEdits and rebuilds (1, 1) in both.
        SurfaceGrid liveBeforeReturn = KernelAccess.state(live.core()).surfaces(MobilityClass.LARGE);
        SurfaceGrid restoredBeforeReturn = KernelAccess.state(restored.core()).surfaces(MobilityClass.LARGE);
        long liveVersion = liveBeforeReturn.version();
        long restoredVersion = restoredBeforeReturn.version();
        long middleHashBefore = liveBeforeReturn.page(1, 1).hash();

        PageCoord eastCoord = new PageCoord(2, 1);
        TerrainPage returningEast =
                TerrainPage.build(eastCoord, world.slice(eastCoord), new PageBuilder(MobilityClass.INFANTRY));
        live.publish(returningEast);
        restored.publish(returningEast);
        live.step();
        restored.step();
        settleLarge(live);
        settleLarge(restored);

        SurfaceGrid liveAfter = KernelAccess.state(live.core()).surfaces(MobilityClass.LARGE);
        SurfaceGrid restoredAfter = KernelAccess.state(restored.core()).surfaces(MobilityClass.LARGE);
        assertThat(liveAfter.version()).isEqualTo(liveVersion + 2);
        assertThat(restoredAfter.version()).isEqualTo(restoredVersion + 2);
        assertThat(liveAfter.page(1, 1).hash()).isNotEqualTo(middleHashBefore);

        world.fill(32, 1, 18, 32, 3, 22, VoxelFixtures.SOLID);
        SimHarness freshEdited = buildMatch(world, 100, false);
        SurfaceGrid freshLarge = KernelAccess.state(freshEdited.core()).surfaces(MobilityClass.LARGE);
        assertPageIdentical(liveAfter, freshLarge, 1, 1);
        assertPageIdentical(restoredAfter, freshLarge, 1, 1);
        assertThat(restored.stateHash()).isEqualTo(live.stateHash());
    }

    private static void settleLarge(SimHarness h) {
        while (KernelAccess.state(h.core()).surfaces(MobilityClass.LARGE).backlog() > 0) {
            h.step();
        }
    }

    private static SimHarness buildBaseShiftMatch(int residentCap, boolean evictMiddleEast, int eastBase) {
        ChunkMask mask = ChunkMask.of(PAGES_X, PAGES_Z, (cx, cz) -> cx < 8 || cz == 0);
        MatchBounds bounds = new MatchBounds(PAGES_X * 16, PAGES_Z * 16, 0, 64, 10.0, mask);
        SimHarness h = SimHarness.builder()
                .bounds(bounds)
                .rules(MatchRules.DEFAULTS.withResidentPages(residentCap))
                .build();
        h.submit(PlayerSlot.ADMIN, new SpawnUnits(HORSEMAN, F0, new Vec2d(8.5, 8.5), 1, 0));
        PageBuilder infBuilder = new PageBuilder(MobilityClass.INFANTRY);
        VoxelSlice flatBase8 = baseSlice(8, 2); // ground at y=0..1 -> abs y=10
        VoxelSlice eastSlice = eastBaseShiftSlice(eastBase);
        if (evictMiddleEast) {
            PageCoord victim = new PageCoord(2, 1);
            h.publish(TerrainPage.build(victim, eastSlice, infBuilder));
            h.step();
            for (int pz = 0; pz < PAGES_Z; pz++) {
                for (int px = 0; px < PAGES_X; px++) {
                    if (!mask.contains(px, pz) || (px == 2 && pz == 1)) {
                        continue;
                    }
                    PageCoord c = new PageCoord(px, pz);
                    h.publish(TerrainPage.build(c, flatBase8, infBuilder));
                }
            }
            h.step();
            assertThat(h.events(PageEvicted.class)).containsExactly(new PageEvicted(2, 1));
        } else {
            for (int pz = 0; pz < PAGES_Z; pz++) {
                for (int px = 0; px < PAGES_X; px++) {
                    if (mask.contains(px, pz)) {
                        PageCoord c = new PageCoord(px, pz);
                        VoxelSlice s = (px == 2 && pz == 1) ? eastSlice : flatBase8;
                        h.publish(TerrainPage.build(c, s, infBuilder));
                    }
                }
            }
            h.step();
        }
        settleLarge(h);
        return h;
    }

    private static VoxelSlice baseSlice(int base, int groundLevels) {
        int height = 16;
        short[] voxels = new short[256 * height];
        for (int col = 0; col < 256; col++) {
            for (int y = 0; y < groundLevels; y++) {
                voxels[col * height + y] = VoxelFixtures.SOLID;
            }
        }
        return new VoxelSlice(height, base, voxels, SliceMaterials.none());
    }

    private static VoxelSlice eastBaseShiftSlice(int base) {
        int height = 16;
        int groundLevels = 5; // when base == 5, abs ground == 10 (matches base 8 + 2 levels)
        short[] voxels = new short[256 * height];
        for (int col = 0; col < 256; col++) {
            for (int y = 0; y < groundLevels; y++) {
                voxels[col * height + y] = VoxelFixtures.SOLID;
            }
        }
        // West edge (x = 0): step at z = 4..5, wall at z = 8..10, slab at z = 12, overhang at z = 14.
        for (int z = 4; z <= 5; z++) {
            voxels[z * height + groundLevels] = VoxelFixtures.SOLID;
        }
        for (int z = 8; z <= 10; z++) {
            for (int y = groundLevels; y <= groundLevels + 2; y++) {
                voxels[z * height + y] = VoxelFixtures.SOLID;
            }
        }
        voxels[12 * height + groundLevels] = SLAB;
        voxels[14 * height + groundLevels + 3] = VoxelFixtures.SOLID;
        return new VoxelSlice(height, base, voxels, SliceMaterials.none());
    }

    private static VoxelWorld threeByThreeWorld() {
        VoxelWorld world = VoxelFixtures.flat(PAGES_X * 16, PAGES_Z * 16, 16, 1);
        // On (2, 1)'s west border (x = 32):
        // - z = 20..21: 1-block step up (large unit on x=31 can step/fit across it)
        world.fill(32, 2, 20, 32, 2, 21, VoxelFixtures.SOLID);
        // - z = 24..26: wall blocking (1, 1)'s x=31 large surfaces adjacent to it
        world.fill(32, 2, 24, 32, 4, 26, VoxelFixtures.SOLID);
        // - z = 28: slab on (2, 1)'s edge
        world.fill(32, 2, 28, 32, 2, 28, SLAB);
        // - z = 30: overhang above ground
        world.fill(32, 5, 30, 32, 5, 30, VoxelFixtures.SOLID);
        return world;
    }

    /**
     * Builds a 65-page masked world (pages (0..7, 0..7) plus (8, 0)) with a live horseman on (0, 0). When {@code
     * evictMiddleEast} is true and {@code residentCap == 64}, (2, 1) is published first so it is the sole victim evicted
     * while all other 8 pages of the 3x3 block (0..2, 0..2) stay resident.
     */
    private static SimHarness buildMatch(VoxelWorld world, int residentCap, boolean evictMiddleEast) {
        ChunkMask mask = ChunkMask.of(PAGES_X, PAGES_Z, (cx, cz) -> cx < 8 || cz == 0);
        MatchBounds bounds = new MatchBounds(PAGES_X * 16, PAGES_Z * 16, 0, 16, 1.0, mask);
        SimHarness h = SimHarness.builder()
                .bounds(bounds)
                .rules(MatchRules.DEFAULTS.withResidentPages(residentCap))
                .build();
        h.submit(PlayerSlot.ADMIN, new SpawnUnits(HORSEMAN, F0, new Vec2d(8.5, 8.5), 1, 0));
        PageBuilder infBuilder = new PageBuilder(MobilityClass.INFANTRY);
        if (evictMiddleEast) {
            PageCoord victim = new PageCoord(2, 1);
            h.publish(TerrainPage.build(victim, world.slice(victim), infBuilder));
            h.step(); // tick 1: (2, 1) has lastOccupied = 1
            for (int pz = 0; pz < PAGES_Z; pz++) {
                for (int px = 0; px < PAGES_X; px++) {
                    if (!mask.contains(px, pz) || (px == 2 && pz == 1)) {
                        continue;
                    }
                    PageCoord c = new PageCoord(px, pz);
                    h.publish(TerrainPage.build(c, world.slice(c), infBuilder));
                }
            }
            h.step(); // tick 2: other 64 pages have lastOccupied = 2 -> (2, 1) is sole victim
            assertThat(h.events(PageEvicted.class)).containsExactly(new PageEvicted(2, 1));
        } else {
            for (int pz = 0; pz < PAGES_Z; pz++) {
                for (int px = 0; px < PAGES_X; px++) {
                    if (mask.contains(px, pz)) {
                        PageCoord c = new PageCoord(px, pz);
                        h.publish(TerrainPage.build(c, world.slice(c), infBuilder));
                    }
                }
            }
            h.step();
        }
        // Settle paced portals/clusters so portals & components are current before assertions.
        while (KernelAccess.state(h.core()).surfaces(MobilityClass.LARGE).backlog() > 0) {
            h.step();
        }
        return h;
    }

    private static SimHarness restoreOf(SimHarness live) {
        MatchSnapshot raw = live.core().snapshot();
        JsonElement json = MatchSnapshotCodec.encode(JsonOps.INSTANCE, raw);
        MatchSnapshot decoded = MatchSnapshotCodec.decode(
                        new Dynamic<>(JsonOps.INSTANCE, json), Migrations.production())
                .getOrThrow();
        assertThat(decoded).isEqualTo(raw);

        Map<Long, byte[]> slices = new TreeMap<>();
        Map<Integer, PageSummary> inf = new TreeMap<>();
        Map<Integer, PageSummary> lrg = new TreeMap<>();
        Map<Integer, PageSummary> water = new TreeMap<>();
        MatchQueries q = live.queries();
        for (int p = 0; p < PAGES_X * PAGES_Z; p++) {
            MatchQueries.PageState st = q.pageState(p);
            if (st == MatchQueries.PageState.RESIDENT) {
                slices.put(q.pageSliceHash(p), q.pageSlice(p));
            } else if (st == MatchQueries.PageState.SUMMARY) {
                inf.put(p, q.pageSummary(p, MobilityClass.INFANTRY));
                lrg.put(p, q.pageSummary(p, MobilityClass.LARGE));
                water.put(p, q.pageSummary(p, MobilityClass.NAVAL));
            }
        }
        SummarySource source = (page, mobility) ->
                (mobility == MobilityClass.INFANTRY ? inf : mobility == MobilityClass.NAVAL ? water : lrg).get(page);
        return SimHarness.restore(decoded, TemplateSet.builtin(), slices::get, source);
    }

    private static void assertPageIdentical(SurfaceGrid actual, SurfaceGrid expected, int px, int pz) {
        int pageIdx = pageIndex(px, pz);
        SurfacePage ap = actual.page(px, pz);
        SurfacePage ep = expected.page(px, pz);
        assertThat(ap.hash()).as("page (%d,%d) hash", px, pz).isEqualTo(ep.hash());
        for (int x = 0; x < VoxelSlice.SIDE; x++) {
            for (int z = 0; z < VoxelSlice.SIDE; z++) {
                int lx = px * VoxelSlice.SIDE + x;
                int lz = pz * VoxelSlice.SIDE + z;
                int count = ep.count(SurfacePage.column(x, z));
                assertThat(ap.count(SurfacePage.column(x, z))).isEqualTo(count);
                for (int layer = 0; layer < count; layer++) {
                    assertThat(ap.surface(SurfacePage.column(x, z), layer))
                            .isEqualTo(ep.surface(SurfacePage.column(x, z), layer));
                    int actualNode = actual.node(lx, lz, layer);
                    int expectedNode = expected.node(lx, lz, layer);
                    assertThat(actual.component(actualNode))
                            .as("component (%d,%d,%d)", lx, lz, layer)
                            .isEqualTo(expected.component(expectedNode));
                    assertThat(actual.reachableFrom(actualNode))
                            .as("reachable (%d,%d,%d)", lx, lz, layer)
                            .isEqualTo(expected.reachableFrom(expectedNode));
                }
            }
        }
        Portals.Node an = actual.portals().page(pageIdx);
        Portals.Node en = expected.portals().page(pageIdx);
        assertThat(an.nodes).isEqualTo(en.nodes);
        assertThat(an.cost).isEqualTo(en.cost);
        assertThat(an.crossStart).isEqualTo(en.crossStart);
        assertThat(an.crossNode).isEqualTo(en.crossNode);
        assertThat(an.crossCost).isEqualTo(en.crossCost);
    }

    private static int pageIndex(int px, int pz) {
        return pz * PAGES_X + px;
    }
}
