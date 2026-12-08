package dev.strategos.mod.server.area;

import dev.strategos.core.shared.MatchId;
import dev.strategos.core.sim.space.ChunkMask;
import dev.strategos.mod.server.match.MatchRegionIndex;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import javax.imageio.ImageIO;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import org.jspecify.annotations.Nullable;

/**
 * Pure claim validation and PNG mask loading for open-world areas (MAP-06, M13 §2.7). Testable in plain JUnit without
 * a running server.
 */
public final class AreaShapes {
    /** Minimum chunk gap kept between any two live areas' masks on the same level. */
    public static final int SPACING_CHUNKS = 2;

    private static final int WHITE_ARGB = 0xFFFFFFFF;
    private static final int BLACK_ARGB = 0xFF000000;

    private AreaShapes() {}

    /** A claim/area refusal that carries both an English message (for tests/logs) and a translatable component. */
    public static final class Refusal extends IllegalStateException {
        private final String translationKey;
        private final Object[] args;

        public Refusal(String englishMessage, String translationKey, Object... args) {
            super(englishMessage);
            this.translationKey = translationKey;
            this.args = args.clone();
        }

        public String translationKey() {
            return translationKey;
        }

        public Component toComponent() {
            return Component.translatable(translationKey, args);
        }
    }

    /** Chunk-aligned bounding box widened from {@code from} and {@code to}. */
    public record AlignedBox(int originChunkX, int originChunkZ, int chunksX, int chunksZ) {}

    /** Returns the server's {@code config/strategos/masks} folder. */
    public static Path masksDirectory(MinecraftServer server) {
        return server.getServerDirectory()
                .resolve("config")
                .resolve("strategos")
                .resolve("masks");
    }

    /** Validates an area name against {@link AreaRecord#NAME_PATTERN}. */
    public static void validateName(String name) {
        if (!AreaRecord.NAME_PATTERN.matcher(name).matches()) {
            throw new Refusal(
                    "area name '" + name + "' must be 1..32 characters of a-z, 0-9 and _",
                    "strategos.area.error.invalid_name",
                    name);
        }
    }

    /** Widens {@code from..to} block positions to chunk alignment and enforces the 8×8 chunk .. 2,048×2,048 block limits. */
    public static AlignedBox alignBox(BlockPos from, BlockPos to) {
        int minBlockX = Math.min(from.getX(), to.getX());
        int maxBlockX = Math.max(from.getX(), to.getX());
        int minBlockZ = Math.min(from.getZ(), to.getZ());
        int maxBlockZ = Math.max(from.getZ(), to.getZ());
        int minChunkX = minBlockX >> 4;
        int maxChunkX = maxBlockX >> 4;
        int minChunkZ = minBlockZ >> 4;
        int maxChunkZ = maxBlockZ >> 4;
        int chunksX = maxChunkX - minChunkX + 1;
        int chunksZ = maxChunkZ - minChunkZ + 1;
        if (chunksX < AreaShape.MIN_CHUNKS || chunksZ < AreaShape.MIN_CHUNKS) {
            throw new Refusal(
                    "area size " + chunksX + " x " + chunksZ + " chunks is smaller than " + AreaShape.MIN_CHUNKS + " x "
                            + AreaShape.MIN_CHUNKS + " chunks",
                    "strategos.area.error.too_small",
                    chunksX,
                    chunksZ,
                    AreaShape.MIN_CHUNKS);
        }
        if (chunksX > AreaShape.MAX_CHUNKS || chunksZ > AreaShape.MAX_CHUNKS) {
            throw new Refusal(
                    "area size " + (chunksX << 4) + " x " + (chunksZ << 4) + " blocks exceeds "
                            + (AreaShape.MAX_CHUNKS << 4) + " x " + (AreaShape.MAX_CHUNKS << 4) + " blocks",
                    "strategos.area.error.too_large",
                    chunksX << 4,
                    chunksZ << 4,
                    AreaShape.MAX_CHUNKS << 4);
        }
        return new AlignedBox(minChunkX, minChunkZ, chunksX, chunksZ);
    }

    /**
     * Parses a claim's {@link AreaShape} from {@code from}, {@code to}, and an optional mask file name under {@code
     * masksDir}. When {@code maskFile} is null, the full box mask is used.
     */
    public static AreaShape parseShape(BlockPos from, BlockPos to, @Nullable Path masksDir, @Nullable String maskFile) {
        AlignedBox box = alignBox(from, to);
        ChunkMask mask;
        if (maskFile == null) {
            mask = ChunkMask.full(box.chunksX(), box.chunksZ());
        } else {
            if (masksDir == null) {
                throw new IllegalArgumentException("masksDir required when maskFile is specified");
            }
            mask = loadMask(masksDir, maskFile, box.chunksX(), box.chunksZ());
        }
        return new AreaShape(box.originChunkX(), box.originChunkZ(), mask);
    }

    /**
     * Resolves {@code fileArg} safely inside {@code masksDir} (refusing path traversal), decodes the PNG, verifies its
     * dimensions equal {@code chunksX x chunksZ}, requires every pixel to be opaque black or opaque white (white =
     * inside), and refuses empty masks.
     */
    public static ChunkMask loadMask(Path masksDir, String fileArg, int chunksX, int chunksZ) {
        Path resolved = resolveMaskPath(masksDir, fileArg);
        byte[] bytes;
        try {
            bytes = Files.readAllBytes(resolved);
        } catch (IOException e) {
            throw new Refusal(
                    "cannot read mask '" + fileArg + "': " + e.getMessage(),
                    "strategos.area.error.mask_unreadable",
                    fileArg);
        }
        if (!hasPngMagic(bytes)) {
            throw new Refusal("mask '" + fileArg + "' is not a PNG file", "strategos.area.error.mask_not_png", fileArg);
        }
        BufferedImage image;
        try {
            image = ImageIO.read(new ByteArrayInputStream(bytes));
        } catch (IOException e) {
            throw new Refusal(
                    "cannot decode mask PNG '" + fileArg + "': " + e.getMessage(),
                    "strategos.area.error.mask_not_png",
                    fileArg);
        }
        if (image == null) {
            throw new Refusal(
                    "mask '" + fileArg + "' could not be decoded as PNG", "strategos.area.error.mask_not_png", fileArg);
        }
        if (image.getWidth() != chunksX || image.getHeight() != chunksZ) {
            throw new Refusal(
                    "mask '" + fileArg + "' is " + image.getWidth() + " x " + image.getHeight() + " px, expected "
                            + chunksX + " x " + chunksZ + " chunks",
                    "strategos.area.error.mask_size",
                    fileArg,
                    image.getWidth(),
                    image.getHeight(),
                    chunksX,
                    chunksZ);
        }
        boolean[][] inside = new boolean[chunksX][chunksZ];
        int count = 0;
        for (int cx = 0; cx < chunksX; cx++) {
            for (int cz = 0; cz < chunksZ; cz++) {
                int argb = image.getRGB(cx, cz);
                if (argb == WHITE_ARGB) {
                    inside[cx][cz] = true;
                    count++;
                } else if (argb != BLACK_ARGB) {
                    throw new Refusal(
                            String.format(
                                    Locale.ROOT,
                                    "mask '%s' pixel (%d, %d) is #0x%08X, expected opaque black or white",
                                    fileArg,
                                    cx,
                                    cz,
                                    argb),
                            "strategos.area.error.mask_pixel",
                            fileArg,
                            cx,
                            cz,
                            String.format(Locale.ROOT, "#%08X", argb));
                }
            }
        }
        if (count == 0) {
            throw new Refusal(
                    "mask '" + fileArg + "' is empty (all black)", "strategos.area.error.mask_empty", fileArg);
        }
        return ChunkMask.of(chunksX, chunksZ, (cx, cz) -> inside[cx][cz]);
    }

    /** Refuses {@code candidate} if its mask comes within 2 chunks of another live area or overlaps an indexed match. */
    public static void checkPlacement(AreaShape candidate, MatchRegionIndex index) {
        Integer nearbyArea = index.overlappingArea(candidate, SPACING_CHUNKS);
        if (nearbyArea != null) {
            throw new Refusal(
                    "area mask comes within " + SPACING_CHUNKS + " chunks of area #" + nearbyArea,
                    "strategos.area.error.overlaps_area",
                    SPACING_CHUNKS,
                    nearbyArea);
        }
        MatchId match = index.overlappingMatch(candidate);
        if (match != null) {
            throw new Refusal(
                    "area mask overlaps match " + match, "strategos.area.error.overlaps_match", match.toString());
        }
    }

    static Path resolveMaskPath(Path masksDir, String fileArg) {
        if (fileArg.isBlank()
                || fileArg.indexOf('\0') >= 0
                || fileArg.indexOf('/') >= 0
                || fileArg.indexOf('\\') >= 0
                || fileArg.indexOf(':') >= 0
                || fileArg.contains("..")) {
            throw new Refusal("invalid mask file name '" + fileArg + "'", "strategos.area.error.mask_path", fileArg);
        }
        String trimmed = fileArg.trim();
        String lower = trimmed.toLowerCase(Locale.ROOT);
        String stem = lower.endsWith(".png") ? trimmed.substring(0, trimmed.length() - 4) : trimmed;
        if (stem.isEmpty() || ".".equals(stem)) {
            throw new Refusal("invalid mask file name '" + fileArg + "'", "strategos.area.error.mask_path", fileArg);
        }
        String fileName = lower.endsWith(".png") ? trimmed : trimmed + ".png";
        Path baseDir = masksDir.toAbsolutePath().normalize();
        Path resolved = baseDir.resolve(fileName).normalize();
        if (!baseDir.equals(resolved.getParent())) {
            throw new Refusal(
                    "mask path escapes masks directory: '" + fileArg + "'", "strategos.area.error.mask_path", fileArg);
        }
        if (Files.isSymbolicLink(resolved) || !Files.isRegularFile(resolved)) {
            throw new Refusal("mask file not found: '" + fileName + "'", "strategos.area.error.mask_missing", fileName);
        }
        return resolved;
    }

    private static boolean hasPngMagic(byte[] b) {
        return b.length >= 8
                && b[0] == (byte) 0x89
                && b[1] == 0x50
                && b[2] == 0x4E
                && b[3] == 0x47
                && b[4] == 0x0D
                && b[5] == 0x0A
                && b[6] == 0x1A
                && b[7] == 0x0A;
    }
}
