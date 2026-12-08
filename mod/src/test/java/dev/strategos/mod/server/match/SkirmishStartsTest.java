package dev.strategos.mod.server.match;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.content.StartSlot;
import dev.strategos.core.sim.map.StartSites;
import dev.strategos.core.sim.space.ChunkMask;
import dev.strategos.mod.server.area.AreaShape;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalInt;
import org.junit.jupiter.api.Test;

/**
 * AI-16 (M13 T15): an area skirmish's AI starts come from {@link StartSites}, and the slots it cannot give wood and stone
 * to are reported, so the commander is told. No level is needed: the area is a mask and a flat ground.
 */
class SkirmishStartsTest {
    static final int CHUNKS = 32; // 512 blocks
    static final AreaShape SHAPE = new AreaShape(0, 0, ChunkMask.full(CHUNKS, CHUNKS));
    static final Skirmishes.Floors FLOORS = (x, z, ref) -> OptionalInt.of(64);

    /** A flat ground over the whole shape at Y 64. */
    static StartSites.Ground flat(AreaShape shape) {
        int size = shape.mask().chunksX() * ChunkMask.CHUNK;
        int sizeZ = shape.mask().chunksZ() * ChunkMask.CHUNK;
        return new StartSites.Ground() {
            @Override
            public int sizeX() {
                return size;
            }

            @Override
            public int sizeZ() {
                return sizeZ;
            }

            @Override
            public boolean inside(int x, int z) {
                return shape.mask().containsBlock(x, z);
            }

            @Override
            public int floor(int x, int z) {
                return 64;
            }
        };
    }

    static List<StartSites.Resource> wooded(int x, int z) {
        List<StartSites.Resource> out = new ArrayList<>();
        for (int k = 0; k < 20; k++) {
            out.add(new StartSites.Resource("wood", x + (k % 5) * 4, z + (k / 5) * 4));
        }
        out.add(new StartSites.Resource("stone", x + 10, z + 10));
        return out;
    }

    static Skirmishes.AreaStarts starts(
            AreaShape shape, List<StartSlot> manifest, StartSites.Ground ground, List<StartSites.Resource> resources) {
        return Skirmishes.areaStartsChecked(shape, manifest, 2, 12.5, 64.0, 12.5, -64, 319, FLOORS, ground, resources);
    }

    @Test
    void anAiStartWithWoodAndStoneInReachIsNotReported() {
        // the commander stands in the north-west corner; the trees and the rock are in the south-east
        Skirmishes.AreaStarts result = starts(SHAPE, List.of(), flat(SHAPE), wooded(400, 400));
        assertThat(result.starts()).hasSize(2);
        assertThat(result.unqualified()).isEmpty();
        StartSlot ai = result.starts().get(1);
        assertThat(Math.hypot(ai.x() - 420, ai.z() - 420)).isLessThan(StartSites.WOOD_REACH + StartSites.WINDOW);
    }

    @Test
    void anAreaWithNoWoodAndStoneReportsTheAiSlotAndStillStarts() {
        Skirmishes.AreaStarts result = starts(SHAPE, List.of(), flat(SHAPE), List.of());
        assertThat(result.starts()).hasSize(2);
        assertThat(result.starts().get(1).y()).isEqualTo(64);
        assertThat(result.unqualified()).containsExactly(1);
    }

    @Test
    void aStartThatStoneAloneServesIsReported() {
        Skirmishes.AreaStarts result =
                starts(SHAPE, List.of(), flat(SHAPE), List.of(new StartSites.Resource("stone", 300, 300)));
        assertThat(result.unqualified()).containsExactly(1);
    }

    @Test
    void anAreaTooSmallForAWindowFallsBackToTheFarthestChunkAndReportsIt() {
        AreaShape tiny = new AreaShape(0, 0, ChunkMask.full(8, 8)); // 128 blocks: no 48-block window 160 blocks away
        Skirmishes.AreaStarts result = starts(tiny, List.of(), flat(tiny), wooded(60, 60));
        assertThat(result.starts()).hasSize(2);
        assertThat(tiny.mask()
                        .containsBlock(
                                result.starts().get(1).x(),
                                result.starts().get(1).z()))
                .isTrue();
        assertThat(result.unqualified()).containsExactly(1);
    }

    @Test
    void aManifestStartIsTrustedAndNeverReported() {
        List<StartSlot> manifest = List.of(new StartSlot(0, 64, 0, 0f), new StartSlot(300, 64, 300, 90f));
        Skirmishes.AreaStarts result = starts(SHAPE, manifest, flat(SHAPE), List.of());
        assertThat(result.starts().get(1).x()).isEqualTo(300);
        assertThat(result.unqualified()).isEmpty();
    }

    @Test
    void withoutAGroundNothingIsCheckedAndTheFarthestChunkIsUsed() {
        Skirmishes.AreaStarts result = starts(SHAPE, List.of(), null, List.of());
        assertThat(result.starts()).hasSize(2);
        assertThat(result.unqualified()).isEmpty();
    }

    @Test
    void aSparseManifestStillKeepsTheSpacingAndFillsTheRightSlots() {
        // 4 slots: slot 1 and slot 3 are the manifest's; slot 2's is too close to the commander and dropped
        List<StartSlot> manifest = List.of(
                new StartSlot(0, 64, 0, 0f),
                new StartSlot(480, 64, 40, 90f),
                new StartSlot(20, 64, 20, 90f),
                new StartSlot(300, 64, 330, 90f));
        List<StartSites.Resource> nodes = wooded(300, 300);
        Skirmishes.AreaStarts result = Skirmishes.areaStartsChecked(
                SHAPE, manifest, 4, 12.5, 64.0, 12.5, -64, 319, FLOORS, flat(SHAPE), nodes);
        List<StartSlot> starts = result.starts();
        assertThat(starts).hasSize(4);
        assertThat(starts.get(1).x()).as("slot 1 is the manifest's").isEqualTo(480);
        assertThat(starts.get(3).x()).as("slot 3 is the manifest's").isEqualTo(300);
        for (int i = 0; i < starts.size(); i++) {
            for (int j = i + 1; j < starts.size(); j++) {
                assertThat(Math.hypot(
                                starts.get(i).x() - starts.get(j).x(),
                                starts.get(i).z() - starts.get(j).z()))
                        .as("slots %d and %d", i, j)
                        .isGreaterThanOrEqualTo(StartSites.MIN_DISTANCE);
            }
        }
        assertThat(result.unqualified())
                .as("slot 2 was sited where the trees and the rock are or not")
                .isNotNull();
    }
}
