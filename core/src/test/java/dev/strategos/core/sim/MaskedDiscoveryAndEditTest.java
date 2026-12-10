package dev.strategos.core.sim;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.mojang.serialization.Dynamic;
import com.mojang.serialization.JsonOps;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.sim.nav.BlockClass;
import dev.strategos.core.sim.nav.Material;
import dev.strategos.core.sim.nav.MaterialKind;
import dev.strategos.core.sim.nav.MobilityClass;
import dev.strategos.core.sim.nav.PageBuilder;
import dev.strategos.core.sim.nav.PageCoord;
import dev.strategos.core.sim.nav.PageSummary;
import dev.strategos.core.sim.nav.SliceMaterials;
import dev.strategos.core.sim.nav.VoxelSlice;
import dev.strategos.core.sim.persist.MatchSnapshotCodec;
import dev.strategos.core.sim.persist.Migrations;
import dev.strategos.core.sim.space.ChunkMask;
import dev.strategos.core.testkit.SimHarness;
import dev.strategos.core.testkit.VoxelFixtures;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * L1 tests for M13 T9 review fixes in {@link MatchTerrain}: node discovery in masked spaces with eviction, outside
 * pages, and pre-discovery restore (item 3), and pending {@code editVoxel} before first page capture (item 6a).
 */
final class MaskedDiscoveryAndEditTest {
    private static VoxelSlice flatSlice(int height, int base, SliceMaterials materials) {
        short[] voxels = new short[VoxelSlice.SIDE * VoxelSlice.SIDE * height];
        Arrays.fill(voxels, BlockClass.AIR);
        for (int x = 0; x < VoxelSlice.SIDE; x++) {
            for (int z = 0; z < VoxelSlice.SIDE; z++) {
                voxels[VoxelSlice.index(x, 0, z, height)] = BlockClass.SOLID;
            }
        }
        return new VoxelSlice(height, base, voxels, materials);
    }

    private static TerrainPage buildPage(int px, int pz, VoxelSlice slice, long sampleTick) {
        return TerrainPage.build(new PageCoord(px, pz), slice, new PageBuilder(MobilityClass.INFANTRY), sampleTick);
    }

    private static final int BOX = 12;
    private static final int MASK_PAGES = 70;

    private static TerrainPage maskPage(int index, VoxelSlice slice) {
        return buildPage(index % BOX, index / BOX, slice, TerrainPage.UNKNOWN);
    }

    @Test
    void nodeDiscoveryWaitsForAllMaskPagesAcrossOutsidePagesEvictionAndRestoreThenRunsOnce() {
        // A 12 x 12 page box whose mask holds the first 70 pages in row order; the rest of the box is outside.
        ChunkMask mask = ChunkMask.of(BOX, BOX, (cx, cz) -> cz * BOX + cx < MASK_PAGES);
        MatchBounds bounds = new MatchBounds(BOX * 16, BOX * 16, 0, 16, 1.0, mask);
        SimHarness h = SimHarness.builder()
                .bounds(bounds)
                .rules(MatchRules.DEFAULTS.withResidentPages(MatchRules.MIN_RESIDENT_PAGES))
                .build();

        VoxelSlice plain = flatSlice(16, 0, SliceMaterials.none());
        TerrainPage outside = buildPage(BOX - 1, BOX - 1, plain, TerrainPage.UNKNOWN);

        // Batch one: a page outside the mask and the first 40 mask pages. Batch two: 25 more, one over the cap, so
        // the quietest resident page is evicted to its summary between the batches and the restore.
        h.publish(outside);
        for (int p = 0; p < 40; p++) {
            h.publish(maskPage(p, plain));
        }
        h.step();
        for (int p = 40; p < 65; p++) {
            h.publish(maskPage(p, plain));
        }
        h.step();
        MatchState state = KernelAccess.state(h.core());
        int evicted = -1;
        for (int p = 0; p < MASK_PAGES; p++) {
            if (state.terrain().residency().isSummary(p)) {
                evicted = p;
            }
        }
        assertThat(evicted).as("one page evicted to its summary").isGreaterThanOrEqualTo(0);
        assertThat(state.nodes().discovered())
                .as("5 mask pages are still unpublished")
                .isFalse();

        // Snapshot before discovery and restore with the resident slices and the evicted page's summaries.
        MatchSnapshot snap = h.core().snapshot();
        MatchSnapshot decoded = MatchSnapshotCodec.decode(
                        new Dynamic<>(JsonOps.INSTANCE, MatchSnapshotCodec.encode(JsonOps.INSTANCE, snap)),
                        Migrations.production())
                .getOrThrow();
        Map<Long, byte[]> slices =
                Map.of(maskPage(0, plain).sliceHash(), maskPage(0, plain).slice());
        int summaryPage = evicted;
        PageSummary inf = h.queries().pageSummary(summaryPage, MobilityClass.INFANTRY);
        PageSummary lrg = h.queries().pageSummary(summaryPage, MobilityClass.LARGE);
        PageSummary wtr = h.queries().pageSummary(summaryPage, MobilityClass.NAVAL);
        SummarySource summaries = (page, mob) -> page == summaryPage
                ? (mob == MobilityClass.INFANTRY ? inf : mob == MobilityClass.NAVAL ? wtr : lrg)
                : null;
        SimHarness restored = SimHarness.restore(decoded, TemplateSet.builtin(), slices::get, summaries);
        MatchState restoredState = KernelAccess.state(restored.core());
        assertThat(restoredState.terrain().residency().isSummary(summaryPage)).isTrue();
        assertThat(restoredState.nodes().discovered())
                .as("restored with 5 mask pages still unpublished")
                .isFalse();

        // The last five mask pages, one with a log: discovery fires now, once, though the evicted page was never
        // re-published and an outside page was.
        int height = 16;
        short[] logVoxels = new short[VoxelSlice.SIDE * VoxelSlice.SIDE * height];
        Arrays.fill(logVoxels, BlockClass.AIR);
        for (int x = 0; x < VoxelSlice.SIDE; x++) {
            for (int z = 0; z < VoxelSlice.SIDE; z++) {
                logVoxels[VoxelSlice.index(x, 0, z, height)] = BlockClass.SOLID;
            }
        }
        int logCell = VoxelSlice.index(4, 1, 4, height);
        logVoxels[logCell] = BlockClass.SOLID;
        SliceMaterials wood = new SliceMaterials(
                List.of(new Material(MaterialKind.LOG, "wood", "tree", 20_000)), new int[] {logCell}, new int[] {0});
        for (int p = 65; p < MASK_PAGES - 1; p++) {
            restored.publish(maskPage(p, plain));
        }
        restored.step();
        assertThat(restoredState.nodes().discovered())
                .as("one mask page is still missing")
                .isFalse();
        restored.publish(maskPage(MASK_PAGES - 1, new VoxelSlice(height, 0, logVoxels, wood)));
        restored.step();

        assertThat(restoredState.nodes().discovered()).isTrue();
        assertThat(restoredState.nodes().count()).isEqualTo(1);
        long found = restoredState.ledger().found(restoredState.nodes().resource(1));
        assertThat(found).isEqualTo(20_000);

        restored.publish(maskPage(3, plain));
        restored.step();
        assertThat(restoredState.nodes().count()).as("discovery ran once").isEqualTo(1);
        assertThat(restoredState.ledger().found(restoredState.nodes().resource(1)))
                .isEqualTo(found);
    }

    @Test
    void arenaDiscoveryStillRequiresEveryPageInBox() {
        var world = VoxelFixtures.flat(32, 32, 16, 1);
        SimHarness h = SimHarness.builder().size(32, 32).yBand(0, 15, 1).build();
        for (int px = 0; px < 2; px++) {
            for (int pz = 0; pz < 2; pz++) {
                if (px == 1 && pz == 1) {
                    continue;
                }
                PageCoord c = new PageCoord(px, pz);
                h.publish(TerrainPage.build(c, world.slice(c), new PageBuilder(MobilityClass.INFANTRY)));
            }
        }
        h.step();
        assertThat(KernelAccess.state(h.core()).nodes().discovered()).isFalse();

        PageCoord last = new PageCoord(1, 1);
        h.publish(TerrainPage.build(last, world.slice(last), new PageBuilder(MobilityClass.INFANTRY)));
        h.step();
        assertThat(KernelAccess.state(h.core()).nodes().discovered()).isTrue();
    }

    @Test
    void maskedEditVoxelOnUncapturedPageWaitsForFirstCaptureAndUsesItsBandBase() {
        // Open-world bounds: minY = -64, maxY = 319 (384 tall).
        ChunkMask mask = ChunkMask.full(2, 1);
        MatchBounds bounds = new MatchBounds(32, 16, -64, 319, 64.0, mask);
        SimHarness h = SimHarness.builder().bounds(bounds).build();
        MatchState state = KernelAccess.state(h.core());

        // Edit page (0, 0) at absolute y = 70 BEFORE first capture:
        // y - minY = 70 - (-64) = 134 >= 128, which previously threw when assuming base = 0.
        state.editVoxel(5, 70, 5, BlockClass.AIR);
        // Edit page (1, 0) at absolute y = 70 at tick 0, and capture page (1, 0) with sampleTick = 0 (already in
        // world).
        state.editVoxel(21, 70, 5, BlockClass.AIR);

        // Out-of-bounds Y still throws.
        assertThatThrownBy(() -> state.editVoxel(5, -65, 5, BlockClass.AIR))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> state.editVoxel(5, 320, 5, BlockClass.AIR))
                .isInstanceOf(IllegalArgumentException.class);

        h.step(); // tick 1

        // Build slice for (0, 0) with base = 120 (band covers y = -64 + 120 = 56 .. 183).
        // Put solid ground up to band 13 (y = 69) and a pillar block at band 14 (y = 70) at (5, 5).
        int height = 128;
        int base = 120;
        short[] voxels = new short[VoxelSlice.SIDE * VoxelSlice.SIDE * height];
        Arrays.fill(voxels, BlockClass.AIR);
        for (int x = 0; x < VoxelSlice.SIDE; x++) {
            for (int z = 0; z < VoxelSlice.SIDE; z++) {
                for (int y = 0; y <= 13; y++) {
                    voxels[VoxelSlice.index(x, y, z, height)] = BlockClass.SOLID;
                }
            }
        }
        voxels[VoxelSlice.index(5, 14, 5, height)] = BlockClass.SOLID;

        TerrainPage p0 =
                buildPage(0, 0, new VoxelSlice(height, base, voxels, SliceMaterials.none()), TerrainPage.UNKNOWN);
        TerrainPage p1 = buildPage(1, 0, new VoxelSlice(height, base, voxels, SliceMaterials.none()), 0L);
        h.publish(p0);
        h.publish(p1);
        h.step();

        // Page (0, 0) applied the pending edit at band 14 (y=70 -> AIR), leaving floor at band 14 (y=70 top of band
        // 13).
        assertThat(h.queries().surfaces().absFloor(5, 5, 0)).isEqualTo((base + 14) * 16);
        assertThat(state.terrainEdits().count(0)).isEqualTo(1);
        // Page (1, 0) had sampleTick=0 >= editTick=0, so the pending edit was dropped as already in the capture.
        assertThat(h.queries().surfaces().absFloor(21, 5, 0)).isEqualTo((base + 15) * 16);
        assertThat(state.terrainEdits().count(1)).isZero();
    }

    @Test
    void arenaEditVoxelRemainsUnchangedAndRejectsAboveBand128() {
        SimHarness arena = SimHarness.builder().size(32, 32).yBand(0, 15, 1).build();
        MatchState state = KernelAccess.state(arena.core());
        assertThatThrownBy(() -> state.editVoxel(5, 130, 5, BlockClass.AIR))
                .isInstanceOf(IllegalArgumentException.class);
        // Edit within 0..127 before capture still queues into terrainEdits immediately with base 0.
        state.editVoxel(5, 2, 5, BlockClass.AIR);
        assertThat(state.terrainEdits().count(0)).isEqualTo(1);
    }
}
