package dev.strategos.mod.server.area;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.strategos.core.shared.MatchId;
import dev.strategos.core.sim.space.ChunkMask;
import dev.strategos.mod.server.match.MatchRegionIndex;
import dev.strategos.mod.server.match.MatchSpace;
import dev.strategos.mod.server.world.ArenaPolicy;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.imageio.ImageIO;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** L2 tests for {@link AreaShapes} claim validation, PNG mask parsing, path safety and region overlap checks. */
class AreaShapesTest {
    private static final int WHITE = 0xFFFFFFFF;
    private static final int BLACK = 0xFF000000;

    @Test
    void widensBlockBoxToChunkAlignment() {
        AreaShapes.AlignedBox box = AreaShapes.alignBox(new BlockPos(-1, 64, -17), new BlockPos(127, 80, 111));
        assertThat(box.originChunkX()).isEqualTo(-1);
        assertThat(box.originChunkZ()).isEqualTo(-2);
        assertThat(box.chunksX()).isEqualTo(9); // -1..7
        assertThat(box.chunksZ()).isEqualTo(9); // -2..6

        AreaShapes.AlignedBox swapped = AreaShapes.alignBox(new BlockPos(127, 0, 127), new BlockPos(0, 0, 0));
        assertThat(swapped).isEqualTo(new AreaShapes.AlignedBox(0, 0, 8, 8));
    }

    @Test
    void enforcesMin8x8ChunksAndMax2048x2048Blocks() {
        assertThatThrownBy(() -> AreaShapes.alignBox(new BlockPos(0, 0, 0), new BlockPos(111, 0, 127)))
                .isInstanceOf(AreaShapes.Refusal.class)
                .hasMessageContaining("smaller than 8 x 8");

        assertThatThrownBy(() -> AreaShapes.alignBox(new BlockPos(0, 0, 0), new BlockPos(127, 0, 111)))
                .isInstanceOf(AreaShapes.Refusal.class)
                .hasMessageContaining("smaller than 8 x 8");

        AreaShapes.AlignedBox minBox = AreaShapes.alignBox(new BlockPos(0, 0, 0), new BlockPos(127, 0, 127));
        assertThat(minBox.chunksX()).isEqualTo(8);
        assertThat(minBox.chunksZ()).isEqualTo(8);

        AreaShapes.AlignedBox maxBox = AreaShapes.alignBox(new BlockPos(0, 0, 0), new BlockPos(2047, 0, 2047));
        assertThat(maxBox.chunksX()).isEqualTo(128);
        assertThat(maxBox.chunksZ()).isEqualTo(128);

        assertThatThrownBy(() -> AreaShapes.alignBox(new BlockPos(0, 0, 0), new BlockPos(2048, 0, 127)))
                .isInstanceOf(AreaShapes.Refusal.class)
                .hasMessageContaining("exceeds 2048 x 2048");
    }

    @Test
    void validatesAreaNames() {
        AreaShapes.validateName("valley");
        AreaShapes.validateName("a");
        AreaShapes.validateName("valley_01");
        AreaShapes.validateName("a".repeat(32));

        for (String bad : new String[] {"", "Valley", "valley-1", "has space", "a".repeat(33), "a.b"}) {
            assertThatThrownBy(() -> AreaShapes.validateName(bad))
                    .as("reject name '%s'", bad)
                    .isInstanceOf(AreaShapes.Refusal.class);
        }
    }

    @Test
    void loadsBlackAndWhitePngMaskByNameOrExtension(@TempDir Path dir) throws IOException {
        writePng(dir.resolve("lshape.png"), 8, 8, (x, z) -> x < 3 || z < 3);

        AreaShape shape = AreaShapes.parseShape(new BlockPos(16, 0, 32), new BlockPos(143, 0, 159), dir, "lshape");
        assertThat(shape.originChunkX()).isEqualTo(1);
        assertThat(shape.originChunkZ()).isEqualTo(2);
        assertThat(shape.chunksX()).isEqualTo(8);
        assertThat(shape.chunksZ()).isEqualTo(8);
        assertThat(shape.chunkCount()).isEqualTo(39); // 8*8 - 5*5
        assertThat(shape.containsChunk(1, 2)).isTrue();
        assertThat(shape.containsChunk(4, 5)).isFalse();

        AreaShape withExt =
                AreaShapes.parseShape(new BlockPos(16, 0, 32), new BlockPos(143, 0, 159), dir, "lshape.png");
        assertThat(withExt).isEqualTo(shape);
    }

    @Test
    void refusesInvalidPngMasks(@TempDir Path dir) throws IOException {
        writePng(dir.resolve("wrong_size.png"), 8, 9, (x, z) -> true);
        assertThatThrownBy(() -> AreaShapes.loadMask(dir, "wrong_size", 8, 8))
                .isInstanceOf(AreaShapes.Refusal.class)
                .hasMessageContaining("8 x 9 px");

        writePng(dir.resolve("empty.png"), 8, 8, (x, z) -> false);
        assertThatThrownBy(() -> AreaShapes.loadMask(dir, "empty", 8, 8))
                .isInstanceOf(AreaShapes.Refusal.class)
                .hasMessageContaining("empty");

        BufferedImage grey = new BufferedImage(8, 8, BufferedImage.TYPE_INT_ARGB);
        for (int x = 0; x < 8; x++) {
            for (int z = 0; z < 8; z++) {
                grey.setRGB(x, z, WHITE);
            }
        }
        grey.setRGB(3, 4, 0xFF808080);
        ImageIO.write(grey, "png", dir.resolve("grey.png").toFile());
        assertThatThrownBy(() -> AreaShapes.loadMask(dir, "grey", 8, 8))
                .isInstanceOf(AreaShapes.Refusal.class)
                .hasMessageContaining("(3, 4)");

        BufferedImage translucent = new BufferedImage(8, 8, BufferedImage.TYPE_INT_ARGB);
        for (int x = 0; x < 8; x++) {
            for (int z = 0; z < 8; z++) {
                translucent.setRGB(x, z, WHITE);
            }
        }
        translucent.setRGB(0, 0, 0x80FFFFFF);
        ImageIO.write(translucent, "png", dir.resolve("alpha.png").toFile());
        assertThatThrownBy(() -> AreaShapes.loadMask(dir, "alpha", 8, 8))
                .isInstanceOf(AreaShapes.Refusal.class)
                .hasMessageContaining("(0, 0)");

        Files.writeString(dir.resolve("fake.png"), "not a png", StandardCharsets.UTF_8);
        assertThatThrownBy(() -> AreaShapes.loadMask(dir, "fake", 8, 8))
                .isInstanceOf(AreaShapes.Refusal.class)
                .hasMessageContaining("not a PNG");

        assertThatThrownBy(() -> AreaShapes.loadMask(dir, "missing", 8, 8))
                .isInstanceOf(AreaShapes.Refusal.class)
                .hasMessageContaining("not found");
    }

    @Test
    void refusesPathTraversalInMaskNames(@TempDir Path dir) throws IOException {
        Path parent = dir.getParent();
        if (parent != null) {
            writePng(parent.resolve("outside.png"), 8, 8, (x, z) -> true);
        }
        Path sub = dir.resolve("sub");
        Files.createDirectories(sub);
        writePng(sub.resolve("nested.png"), 8, 8, (x, z) -> true);

        for (String bad : new String[] {
            "",
            "   ",
            ".",
            "..",
            ".png",
            "../outside",
            "../outside.png",
            "sub/nested",
            "sub\\nested",
            "/etc/passwd",
            "C:mask"
        }) {
            assertThatThrownBy(() -> AreaShapes.loadMask(dir, bad, 8, 8))
                    .as("reject traversal '%s'", bad)
                    .isInstanceOf(AreaShapes.Refusal.class);
        }
    }

    @Test
    void enforcesTwoChunkMaskSpacingEvenInsideSharedBoundingBox() {
        MatchRegionIndex index = new MatchRegionIndex();
        // 16 x 16 box at (0, 0): area 1 uses west strip cx in 0..3.
        AreaShape west = new AreaShape(0, 0, ChunkMask.of(16, 16, (cx, cz) -> cx < 4));
        index.addArea(1, west);

        // Touching (cx >= 4, gap 0) and gap 1 (cx >= 5) are within 2 chunks -> refused.
        AreaShape touching = new AreaShape(0, 0, ChunkMask.of(16, 16, (cx, cz) -> cx >= 4));
        assertThatThrownBy(() -> AreaShapes.checkPlacement(touching, index))
                .isInstanceOf(AreaShapes.Refusal.class)
                .hasMessageContaining("within 2 chunks");

        AreaShape gapOne = new AreaShape(0, 0, ChunkMask.of(16, 16, (cx, cz) -> cx >= 5));
        assertThatThrownBy(() -> AreaShapes.checkPlacement(gapOne, index))
                .isInstanceOf(AreaShapes.Refusal.class)
                .hasMessageContaining("within 2 chunks");

        // Gap of 2 chunks (cx 4 and 5 empty; candidate starts at cx = 6) inside same bounding box -> allowed.
        AreaShape gapTwo = new AreaShape(0, 0, ChunkMask.of(16, 16, (cx, cz) -> cx >= 6));
        AreaShapes.checkPlacement(gapTwo, index);
        assertThat(west.orderedChunks()).doesNotContainAnyElementsOf(gapTwo.orderedChunks());
        assertThat(new ChunkPos(6, 0)).isIn(gapTwo.orderedChunks());
    }

    @Test
    void refusesOverlapWithArenaSlotOrMatchInIndex() {
        MatchRegionIndex index = new MatchRegionIndex();
        MatchSpace arenaSlot = ArenaPolicy.slotSpace(0, 128, 128);
        index.add(new MatchId(1), arenaSlot);

        AreaShape overlapping = new AreaShape(0, 0, ChunkMask.full(8, 8));
        assertThatThrownBy(() -> AreaShapes.checkPlacement(overlapping, index))
                .isInstanceOf(AreaShapes.Refusal.class)
                .hasMessageContaining("overlaps match");

        // A mask in the same 16x16 chunk box that stays strictly outside the 8x8 arena slot (cx >= 8) is accepted.
        AreaShape beside = new AreaShape(0, 0, ChunkMask.of(16, 16, (cx, cz) -> cx >= 8));
        AreaShapes.checkPlacement(beside, index);
    }

    @FunctionalInterface
    private interface PixelPredicate {
        boolean isWhite(int x, int z);
    }

    private static void writePng(Path file, int width, int height, PixelPredicate white) throws IOException {
        BufferedImage img = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        for (int x = 0; x < width; x++) {
            for (int z = 0; z < height; z++) {
                img.setRGB(x, z, white.isWhite(x, z) ? WHITE : BLACK);
            }
        }
        ImageIO.write(img, "png", file.toFile());
    }
}
