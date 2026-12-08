package dev.strategos.gametest.spike;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.datafixers.util.Pair;
import com.mojang.serialization.JsonOps;
import dev.strategos.core.content.MapManifest;
import dev.strategos.core.content.TerrainHash;
import dev.strategos.core.sim.nav.Material;
import dev.strategos.core.sim.nav.PageBand;
import dev.strategos.core.sim.nav.SliceMaterials;
import dev.strategos.core.sim.nav.SurfacePage;
import dev.strategos.core.sim.nav.VoxelSlice;
import dev.strategos.core.testkit.TerrainFixture;
import dev.strategos.mod.StrategosServer;
import dev.strategos.mod.platform.Ids;
import dev.strategos.mod.server.content.MapTile;
import dev.strategos.mod.server.world.BlockClassTable;
import dev.strategos.mod.server.world.MaterialTable;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.NbtIo;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.levelgen.Heightmap;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Spike {@code terrain} (M13 T8, AI-16): captures S8's ten biome squares at {@code strategos.terrain.size} (default
 * 256²) using S8's seed, biome search and chunk-polling method, writing:
 * <ul>
 *   <li>L1 class-run fixtures under {@code out/terrain/fixtures/<biome>.bin.gz} ({@link TerrainFixture});
 *   <li>L3 map packages under {@code out/terrain/maps/data/strategos/...} for {@code MapImporter};
 *   <li>{@code summary.csv} and {@code DONE} (one line per square: {@code biome,status,x,z,bytes}).
 * </ul>
 */
final class TerrainSpike implements Spike {
    private static final Logger LOG = LoggerFactory.getLogger(TerrainSpike.class);
    private static final TicketType<ChunkPos> TICKET =
            TicketType.create("strategos_terrain", Comparator.comparingLong(ChunkPos::toLong));
    private static final int DEFAULT_SIZE = 256;
    private static final int TILE_SIZE = 32;
    private static final int IN_FLIGHT = 128;
    private static final long STALL_NANOS = 120_000_000_000L;

    private final ServerLevel level;
    private final int sizeBlocks;
    private final int regionChunks;
    private final int totalChunks;
    private final int fromX;
    private final int fromZ;
    private final Path outDir;
    private final List<String> doneLines = new ArrayList<>();
    private final List<String> summaryLines = new ArrayList<>();
    private final long spikeStartNanos = System.nanoTime();
    private int biomeIndex;
    private @Nullable Region region;
    private boolean allSucceeded = true;

    private static final class Region {
        final String name;
        final String biomeId;
        final BlockPos found;
        final int cx0;
        final int cz0;
        final boolean[] loaded;
        final long startNanos = System.nanoTime();
        long lastProgress = startNanos;
        int requested;
        int done;

        Region(String name, String biomeId, BlockPos found, int regionChunks) {
            this.name = name;
            this.biomeId = biomeId;
            this.found = found;
            this.cx0 = (found.getX() >> 4) - regionChunks / 2;
            this.cz0 = (found.getZ() >> 4) - regionChunks / 2;
            this.loaded = new boolean[regionChunks * regionChunks];
        }

        ChunkPos pos(int i, int regionChunks) {
            return new ChunkPos(cx0 + i % regionChunks, cz0 + i / regionChunks);
        }
    }

    TerrainSpike(MinecraftServer server) {
        this.level = server.overworld();
        int size = Integer.getInteger("strategos.terrain.size", DEFAULT_SIZE);
        if (size < VoxelSlice.SIDE || size % TILE_SIZE != 0) {
            throw new IllegalArgumentException("strategos.terrain.size must be a positive multiple of 32, got " + size);
        }
        this.sizeBlocks = size;
        this.regionChunks = size / VoxelSlice.SIDE;
        this.totalChunks = regionChunks * regionChunks;
        JsonObject plan = readPlan();
        long seed = plan.get("seed").getAsLong();
        this.fromX = plan.getAsJsonArray("searchFrom").get(0).getAsInt();
        this.fromZ = plan.getAsJsonArray("searchFrom").get(1).getAsInt();
        long worldSeed = server.getWorldData().worldGenOptions().seed();
        if (worldSeed != seed) {
            throw new IllegalStateException("terrain spike seed is " + seed + ", world's " + worldSeed);
        }
        this.outDir = SpikeReport.dirFor("terrain");
    }

    @Override
    public void preTick() {}

    @Override
    public boolean postTick() {
        List<String> biomes = TerrainFixture.BIOMES;
        if (biomeIndex >= biomes.size()) {
            return true;
        }
        Region r = region;
        if (r == null) {
            String name = biomes.get(biomeIndex);
            String biomeId = "minecraft:" + name;
            ResourceKey<Biome> key = ResourceKey.create(Registries.BIOME, Ids.parse(biomeId));
            Pair<BlockPos, Holder<Biome>> found =
                    level.findClosestBiome3d(h -> h.is(key), new BlockPos(fromX, 64, fromZ), 6_400, 32, 64);
            if (found == null) {
                LOG.warn("terrain spike: {} not found", biomeId);
                doneLines.add(biomeId + ",not_found,0,0,0");
                summaryLines.add(biomeId + ",not_found,0,0,0,0,0,0,0.0,0,0,none,false,0");
                allSucceeded = false;
                biomeIndex++;
                return false;
            }
            region = new Region(name, biomeId, found.getFirst(), regionChunks);
            LOG.info("terrain spike: {} ({}) centred at {}", name, biomeId, found.getFirst());
            return false;
        }
        ServerChunkCache cache = level.getChunkSource();
        for (int i = 0; i < r.requested; i++) {
            if (!r.loaded[i]) {
                ChunkPos pos = r.pos(i, regionChunks);
                if (cache.getChunkNow(pos.x, pos.z) != null) {
                    r.loaded[i] = true;
                    r.done++;
                    r.lastProgress = System.nanoTime();
                }
            }
        }
        while (r.requested < totalChunks && r.requested - r.done < IN_FLIGHT) {
            ChunkPos pos = r.pos(r.requested++, regionChunks);
            cache.addRegionTicket(TICKET, pos, 0, pos);
        }
        if (r.done == totalChunks) {
            capture(r);
            release(r);
        } else if (System.nanoTime() - r.lastProgress > STALL_NANOS) {
            LOG.warn("terrain spike: {} stalled at {} of {} chunks", r.biomeId, r.done, totalChunks);
            doneLines.add(r.biomeId + ",stalled," + r.found.getX() + "," + r.found.getZ() + ",0");
            summaryLines.add(
                    r.biomeId + ",stalled," + r.found.getX() + "," + r.found.getZ() + ",0,0,0,0,0.0,0,0,none,false,0");
            allSucceeded = false;
            release(r);
        }
        return false;
    }

    private void release(Region r) {
        for (int i = 0; i < r.requested; i++) {
            ChunkPos pos = r.pos(i, regionChunks);
            level.getChunkSource().removeRegionTicket(TICKET, pos, 0, pos);
        }
        region = null;
        biomeIndex++;
    }

    private void capture(Region r) {
        LevelChunk[] chunks = new LevelChunk[totalChunks];
        for (int i = 0; i < totalChunks; i++) {
            ChunkPos pos = r.pos(i, regionChunks);
            LevelChunk chunk = level.getChunkSource().getChunkNow(pos.x, pos.z);
            if (chunk == null) {
                throw new IllegalStateException("chunk " + pos + " unloaded before capture");
            }
            chunks[i] = chunk;
        }

        int minY = level.getMinBuildHeight();
        int maxY = level.getMaxBuildHeight() - 1;
        int sliceHeight = VoxelSlice.MAX_HEIGHT;
        BlockClassTable table = StrategosServer.get().blockClasses();
        MaterialTable materials = StrategosServer.get().materials();
        BlockPos.MutableBlockPos mutablePos = new BlockPos.MutableBlockPos();

        List<VoxelSlice> slices = new ArrayList<>(totalChunks);
        int[] pageBandMinY = new int[totalChunks];
        int squareMinBandY = Integer.MAX_VALUE;
        int[] heights = new int[SurfacePage.COLUMNS];
        for (int pz = 0; pz < regionChunks; pz++) {
            for (int px = 0; px < regionChunks; px++) {
                int pageIdx = pz * regionChunks + px;
                LevelChunk chunk = chunks[pageIdx];
                for (int x = 0; x < VoxelSlice.SIDE; x++) {
                    for (int z = 0; z < VoxelSlice.SIDE; z++) {
                        heights[SurfacePage.column(x, z)] =
                                chunk.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
                    }
                }
                int base = PageBand.base(heights, minY, maxY, sliceHeight);
                int bandMinY = minY + base;
                pageBandMinY[pageIdx] = bandMinY;
                squareMinBandY = Math.min(squareMinBandY, bandMinY);
                short[] voxels = new short[VoxelSlice.SIDE * VoxelSlice.SIDE * sliceHeight];
                @Nullable Material[] found = new Material[voxels.length];
                int chunkMinX = chunk.getPos().getMinBlockX();
                int chunkMinZ = chunk.getPos().getMinBlockZ();
                for (int x = 0; x < VoxelSlice.SIDE; x++) {
                    for (int z = 0; z < VoxelSlice.SIDE; z++) {
                        for (int y = 0; y < sliceHeight; y++) {
                            int worldY = bandMinY + y;
                            BlockState state = blockState(chunk, x, worldY, z);
                            int index = VoxelSlice.index(x, y, z, sliceHeight);
                            short cls = table.classOf(state);
                            if (BlockClassTable.needsPosition(cls)) {
                                cls = table.classAt(state, level, mutablePos.set(chunkMinX + x, worldY, chunkMinZ + z));
                            }
                            voxels[index] = cls;
                            found[index] = materials.of(state);
                        }
                    }
                }
                slices.add(new VoxelSlice(sliceHeight, base, voxels, sliceMaterials(found)));
            }
        }

        TerrainFixture fixture = TerrainFixture.of(regionChunks, regionChunks, minY, maxY, sliceHeight, slices);
        byte[] fixtureBytes = fixture.encode();
        TerrainFixture.Summary summary = fixture.summarize();
        try {
            Path fixtureFile = outDir.resolve("fixtures").resolve(r.name + ".bin.gz");
            Files.createDirectories(fixtureFile.getParent());
            Files.write(fixtureFile, fixtureBytes);
        } catch (IOException e) {
            throw new UncheckedIOException("failed to write fixture " + r.name, e);
        }

        MapPackageStats mapStats = writeMapPackage(r, chunks, pageBandMinY, squareMinBandY, maxY);
        long elapsedMs = (System.nanoTime() - r.startNanos) / 1_000_000;
        doneLines.add(String.format(
                Locale.ROOT, "%s,found,%d,%d,%d", r.biomeId, r.found.getX(), r.found.getZ(), fixtureBytes.length));
        summaryLines.add(String.format(
                Locale.ROOT,
                "%s,found,%d,%d,%d,%d,%d,%d,%.4f,%d,%d,%s,%b,%d",
                r.biomeId,
                r.found.getX(),
                r.found.getZ(),
                fixtureBytes.length,
                summary.pages(),
                summary.standableColumns(),
                summary.totalSurfaces(),
                summary.meanSurfacesPerColumn(),
                mapStats.bytes(),
                mapStats.height(),
                mapStats.baseBlock(),
                mapStats.airAtBottom(),
                elapsedMs));
        LOG.info(
                "terrain spike: {} fixture={} B (pages={}, standable={}, mean={}), map={} B (h={}, base={}) in {} ms",
                r.name,
                fixtureBytes.length,
                summary.pages(),
                summary.standableColumns(),
                String.format(Locale.ROOT, "%.4f", summary.meanSurfacesPerColumn()),
                mapStats.bytes(),
                mapStats.height(),
                mapStats.baseBlock(),
                elapsedMs);
    }

    private record MapPackageStats(long bytes, int height, String baseBlock, boolean airAtBottom) {}

    private MapPackageStats writeMapPackage(
            Region r, LevelChunk[] chunks, int[] pageBandMinY, int squareMinY, int worldMaxY) {
        int squareMaxY = squareMinY;
        boolean airAtBottom = false;
        for (int x = 0; x < sizeBlocks; x++) {
            int cx = x >> 4;
            int lx = x & 15;
            for (int z = 0; z < sizeBlocks; z++) {
                int cz = z >> 4;
                int lz = z & 15;
                int pageIdx = cz * regionChunks + cx;
                LevelChunk chunk = chunks[pageIdx];
                int colMinY = pageBandMinY[pageIdx];
                int topNonAir = -1;
                for (int worldY = worldMaxY; worldY >= colMinY; worldY--) {
                    if (!blockState(chunk, lx, worldY, lz).isAir()) {
                        topNonAir = worldY;
                        break;
                    }
                }
                if (topNonAir >= colMinY) {
                    squareMaxY = Math.max(squareMaxY, topNonAir);
                    if (colMinY > squareMinY
                            || blockState(chunk, lx, colMinY, lz).isAir()) {
                        airAtBottom = true;
                    }
                }
            }
        }
        int height = squareMaxY - squareMinY + 1;
        // If any column has air at squareMinY under higher blocks, MapImporter's stone fill would plug it.
        String baseBlockName = airAtBottom ? "minecraft:air" : "minecraft:stone";
        BlockState baseState = airAtBottom ? Blocks.AIR.defaultBlockState() : Blocks.STONE.defaultBlockState();

        Map<BlockState, Integer> indices = new HashMap<>();
        List<String> palette = new ArrayList<>();
        BlockState airState = Blocks.AIR.defaultBlockState();
        indices.put(airState, 0);
        palette.add("minecraft:air");

        String hash = TerrainHash.of(sizeBlocks, sizeBlocks, height, (x, y, z) -> {
            int pageIdx = (z >> 4) * regionChunks + (x >> 4);
            int worldY = squareMinY + y;
            if (worldY < pageBandMinY[pageIdx]) {
                return 0;
            }
            LevelChunk chunk = chunks[pageIdx];
            BlockState raw = blockState(chunk, x & 15, worldY, z & 15);
            BlockState state = raw.isAir() ? airState : raw;
            return indices.computeIfAbsent(state, s -> {
                palette.add(BlockStateParser.serialize(s));
                return palette.size() - 1;
            });
        });

        String mapName = "terrain_" + r.name;
        MapManifest manifest = new MapManifest(
                "strategos:" + mapName,
                sizeBlocks,
                sizeBlocks,
                squareMinY,
                height,
                baseBlockName,
                TILE_SIZE,
                palette,
                List.of(),
                Map.of(),
                1,
                hash);

        Path mapsRoot = outDir.resolve("maps/data/strategos");
        Path manifestsDir = mapsRoot.resolve("strategos/maps");
        Path tilesDir = mapsRoot.resolve("structure/strategos/maps").resolve(mapName);
        long totalMapBytes = 0;
        try {
            Files.createDirectories(manifestsDir);
            Files.createDirectories(tilesDir);
            JsonElement json =
                    MapManifest.CODEC.encodeStart(JsonOps.INSTANCE, manifest).getOrThrow();
            Path manifestFile = manifestsDir.resolve(mapName + ".json");
            Files.writeString(
                    manifestFile,
                    new GsonBuilder().setPrettyPrinting().create().toJson(json) + "\n",
                    StandardCharsets.UTF_8);
            totalMapBytes += Files.size(manifestFile);

            for (int tj = 0; tj < manifest.tilesZ(); tj++) {
                for (int ti = 0; ti < manifest.tilesX(); ti++) {
                    List<MapTile.Placed> placed =
                            collectTile(chunks, pageBandMinY, ti, tj, squareMinY, height, baseState);
                    Path tileFile = tilesDir.resolve(MapManifest.tileName(ti, tj) + ".nbt");
                    NbtIo.writeCompressed(MapTile.write(TILE_SIZE, height, TILE_SIZE, placed), tileFile);
                    totalMapBytes += Files.size(tileFile);
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException("failed to write map package " + mapName, e);
        }
        return new MapPackageStats(totalMapBytes, height, baseBlockName, airAtBottom);
    }

    private List<MapTile.Placed> collectTile(
            LevelChunk[] chunks, int[] pageBandMinY, int ti, int tj, int squareMinY, int height, BlockState baseState) {
        List<MapTile.Placed> placed = new ArrayList<>();
        boolean stripBase = !baseState.isAir();
        for (int lx = 0; lx < TILE_SIZE; lx++) {
            int x = ti * TILE_SIZE + lx;
            int cx = x >> 4;
            int bx = x & 15;
            for (int lz = 0; lz < TILE_SIZE; lz++) {
                int z = tj * TILE_SIZE + lz;
                int cz = z >> 4;
                int bz = z & 15;
                int pageIdx = cz * regionChunks + cx;
                LevelChunk chunk = chunks[pageIdx];
                int minLocalY = pageBandMinY[pageIdx] - squareMinY;
                int topNonAir = -1;
                for (int y = height - 1; y >= minLocalY; y--) {
                    if (!blockState(chunk, bx, squareMinY + y, bz).isAir()) {
                        topNonAir = y;
                        break;
                    }
                }
                if (topNonAir < minLocalY) {
                    continue;
                }
                int lowest = minLocalY;
                if (stripBase) {
                    int k = minLocalY;
                    while (k <= topNonAir
                            && blockState(chunk, bx, squareMinY + k, bz).equals(baseState)) {
                        k++;
                    }
                    if (k > topNonAir) {
                        lowest = topNonAir;
                    } else if (blockState(chunk, bx, squareMinY + k, bz).isAir()) {
                        lowest = Math.max(minLocalY, k - 1);
                    } else {
                        lowest = k;
                    }
                }
                for (int y = lowest; y <= topNonAir; y++) {
                    BlockState state = blockState(chunk, bx, squareMinY + y, bz);
                    if (!state.isAir()) {
                        placed.add(new MapTile.Placed(lx, y, lz, state));
                    }
                }
            }
        }
        return placed;
    }

    private static BlockState blockState(LevelChunk chunk, int x, int worldY, int z) {
        int sectionIndex = chunk.getSectionIndex(worldY);
        if (sectionIndex < 0 || sectionIndex >= chunk.getSectionsCount()) {
            return Blocks.AIR.defaultBlockState();
        }
        LevelChunkSection section = chunk.getSection(sectionIndex);
        return section.hasOnlyAir() ? Blocks.AIR.defaultBlockState() : section.getBlockState(x, worldY & 15, z);
    }

    private static SliceMaterials sliceMaterials(@Nullable Material[] found) {
        List<Material> legend = new ArrayList<>();
        int count = 0;
        for (Material m : found) {
            if (m != null) {
                count++;
            }
        }
        int[] voxels = new int[count];
        int[] entries = new int[count];
        int k = 0;
        for (int i = 0; i < found.length; i++) {
            Material m = found[i];
            if (m == null) {
                continue;
            }
            int entry = legend.indexOf(m);
            if (entry < 0) {
                entry = legend.size();
                legend.add(m);
            }
            voxels[k] = i;
            entries[k] = entry;
            k++;
        }
        return new SliceMaterials(legend, voxels, entries);
    }

    @Override
    public void finish(boolean complete) {
        long elapsedMs = (System.nanoTime() - spikeStartNanos) / 1_000_000;
        try {
            Files.createDirectories(outDir);
            Files.writeString(
                    outDir.resolve("summary.csv"),
                    "biome,status,x,z,fixture_bytes,pages,standable_columns,total_surfaces,mean_surfaces,"
                            + "map_bytes,map_height,base_block,has_air_bottom,elapsed_ms\n"
                            + String.join("\n", summaryLines) + "\n",
                    StandardCharsets.UTF_8);
            LOG.info(
                    "terrain spike finished in {} ms (complete={}, allSucceeded={})",
                    elapsedMs,
                    complete,
                    allSucceeded);
            if (complete && allSucceeded) {
                Files.writeString(outDir.resolve("DONE"), String.join("\n", doneLines) + "\n", StandardCharsets.UTF_8);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static JsonObject readPlan() {
        try (InputStream in = TerrainSpike.class.getResourceAsStream("/census/s8-regions.json")) {
            if (in == null) {
                throw new IllegalStateException("no census/s8-regions.json on the classpath");
            }
            return JsonParser.parseString(new String(in.readAllBytes(), StandardCharsets.UTF_8))
                    .getAsJsonObject();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
