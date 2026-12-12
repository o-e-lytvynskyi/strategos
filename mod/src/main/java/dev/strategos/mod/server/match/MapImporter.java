package dev.strategos.mod.server.match;

import dev.strategos.core.content.MapManifest;
import dev.strategos.core.content.TerrainHash;
import dev.strategos.core.sim.MatchLifecycle;
import dev.strategos.core.sim.world.WriteSite;
import dev.strategos.mod.StrategosServer;
import dev.strategos.mod.server.content.MapPackage;
import dev.strategos.mod.server.content.MapTile;
import dev.strategos.mod.server.world.BlockWriter;
import dev.strategos.mod.server.world.ChunkSectionWriter;
import dev.strategos.mod.server.world.ChunkSectionWriter.LitChunk;
import dev.strategos.mod.server.world.ChunkSectionWriter.PreparedChunk;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import org.jspecify.annotations.Nullable;

/**
 * Places a map package into a level (04 §3.3, MAP-01, MAP-08) chunk by chunk directly into {@code LevelChunkSection}s
 * through {@link BlockWriter} and {@link ChunkSectionWriter} without per-block light checks, keeping {@code OwnWrite}
 * and {@code ProtectedBlockIndex} entries identical; cells whose old or new state has a block entity or POI type route
 * through {@link BlockWriter}'s per-block path. Work per tick is paced by {@link BlockWriter#importWorkBudget(boolean)}
 * (counting scanned plus written cells, at least one loaded chunk per tick), and unloaded chunks wait up to {@value
 * #MAX_UNLOADED_TICKS} ticks before failing loudly. Each modified chunk has its heightmaps and sky light sources
 * primed, is marked unsaved, is lit once via {@code ThreadedLevelLightEngine#lightChunk(ChunkAccess, boolean)}, and is
 * resent to tracking players after its light future completes.
 */
public final class MapImporter {
    /** Import sites start here, so they never meet a match's own sites. */
    public static final int SITE_BASE = 1 << 20;

    /** Maximum ticks to wait for an unloaded chunk before failing the import. */
    public static final int MAX_UNLOADED_TICKS = 200;

    private static final class PendingChunk {
        final int index;
        final ChunkPos pos;
        int waitTicks;

        PendingChunk(int index, ChunkPos pos) {
            this.index = index;
            this.pos = pos;
        }
    }

    private record ChunkWriteOutcome(@Nullable PreparedChunk prepared, int work) {}

    private final ServerLevel level;
    private final MapPackage pkg;
    private final BlockPos origin;
    private final int match;
    private final BlockWriter writer;
    private final ChunkSectionWriter sections;
    private final long startNanos = System.nanoTime();
    private final int minChunkX;
    private final int minChunkZ;
    private final int chunksX;
    private final int totalChunks;
    private final List<ChunkPos> allChunks;
    private final Deque<PendingChunk> pendingChunks = new ArrayDeque<>();
    private final int[] lowest = new int[256];
    private final IntArrayList solidCoords = new IntArrayList();
    private final List<BlockState> solidStates = new ArrayList<>();
    private final IntArrayList fluidCoords = new IntArrayList();
    private final List<BlockState> fluidStates = new ArrayList<>();
    private final List<PreparedChunk> preparedChunks = new ArrayList<>();
    private final List<LitChunk> lightingChunks = new ArrayList<>();
    private boolean lightRequested;
    private @Nullable String hash;
    private @Nullable RuntimeException failure;
    private long millis = -1;

    /** {@code origin} takes the map's corner and the bottom of its band; {@code match} is 0 for no match. */
    public MapImporter(ServerLevel level, MapPackage pkg, BlockPos origin, int match, BlockWriter writer) {
        this.level = level;
        this.pkg = pkg;
        this.origin = origin.immutable();
        this.match = match;
        this.writer = writer;
        this.sections = writer.sections();
        MapManifest m = pkg.manifest();
        if (m.sizeX() <= 0 || m.sizeZ() <= 0) {
            this.minChunkX = 0;
            this.minChunkZ = 0;
            this.chunksX = 0;
            this.totalChunks = 0;
            this.allChunks = List.of();
        } else {
            this.minChunkX = this.origin.getX() >> 4;
            this.minChunkZ = this.origin.getZ() >> 4;
            int maxChunkX = (this.origin.getX() + m.sizeX() - 1) >> 4;
            int maxChunkZ = (this.origin.getZ() + m.sizeZ() - 1) >> 4;
            this.chunksX = maxChunkX - this.minChunkX + 1;
            int chunksZ = maxChunkZ - this.minChunkZ + 1;
            this.totalChunks = this.chunksX * chunksZ;
            List<ChunkPos> list = new ArrayList<>(this.totalChunks);
            for (int index = 0; index < this.totalChunks; index++) {
                int cx = this.minChunkX + (index % this.chunksX);
                int cz = this.minChunkZ + (index / this.chunksX);
                ChunkPos pos = new ChunkPos(cx, cz);
                list.add(pos);
                this.pendingChunks.addLast(new PendingChunk(index, pos));
            }
            this.allChunks = List.copyOf(list);
        }
    }

    public ServerLevel level() {
        return level;
    }

    /** The chunks covered by this import's bounding box, in index order. */
    public List<ChunkPos> chunks() {
        return allChunks;
    }

    /** One tick of writing chunk sections and driving chunk-level lighting; true once all light futures complete. */
    public boolean step() {
        if (failure != null) {
            throw failure;
        }
        if (hash != null) {
            return true;
        }
        try {
            return stepOnce();
        } catch (RuntimeException e) {
            failure = e;
            throw e;
        }
    }

    private boolean stepOnce() {
        if (!pendingChunks.isEmpty()) {
            boolean matchRunning = isMatchRunning();
            int allowed = writer.importWorkBudget(matchRunning);
            int workThisTick = 0;
            int attempted = 0;
            int initialPending = pendingChunks.size();
            int inspected = 0;
            while (!pendingChunks.isEmpty()
                    && inspected < initialPending
                    && (workThisTick < allowed || attempted == 0)) {
                PendingChunk pc = pendingChunks.removeFirst();
                inspected++;
                if (level.getChunkSource().getChunkNow(pc.pos.x, pc.pos.z) == null) {
                    // Counts per-chunk inspections (at most once per tick via inspected < initialPending), not strictly
                    // elapsed ticks.
                    pc.waitTicks++;
                    if (pc.waitTicks >= MAX_UNLOADED_TICKS) {
                        throw new IllegalStateException("map import chunk " + pc.pos + " still not loaded after "
                                + MAX_UNLOADED_TICKS + " ticks");
                    }
                    pendingChunks.addLast(pc);
                    continue;
                }
                attempted++;
                ChunkWriteOutcome outcome = writeChunk(pc.index, pc.pos);
                workThisTick += outcome.work();
                if (outcome.prepared() != null) {
                    preparedChunks.add(outcome.prepared());
                }
            }
            writer.spendImportWork(workThisTick, matchRunning);
            if (!pendingChunks.isEmpty()) {
                return false;
            }
        }
        if (!lightRequested) {
            for (PreparedChunk p : preparedChunks) {
                if (!p.lightPrepared()) {
                    if (writer.pending(level, p.site()) > 0) {
                        return false;
                    }
                    sections.prepareLightAfterPerBlock(level, p);
                }
            }
            for (PreparedChunk p : preparedChunks) {
                CompletableFuture<?> resetFuture = p.resetFuture();
                if (resetFuture != null && !resetFuture.isDone()) {
                    if (level.getChunkSource().getChunkNow(p.pos().x, p.pos().z) == null) {
                        throw new IllegalStateException("map import chunk " + p.pos() + " unloaded during light reset");
                    }
                    level.getChunkSource().getLightEngine().tryScheduleUpdate();
                    return false;
                }
            }
            for (PreparedChunk p : preparedChunks) {
                LitChunk lit = sections.requestLight(level, p);
                if (lit != null) {
                    lightingChunks.add(lit);
                } else if (p.needsLightChunk()) {
                    throw new IllegalStateException("map import chunk " + p.pos() + " unloaded before light request");
                }
            }
            preparedChunks.clear();
            lightRequested = true;
            if (!lightingChunks.isEmpty()) {
                level.getChunkSource().getLightEngine().tryScheduleUpdate();
                return false;
            }
        }
        for (LitChunk lc : lightingChunks) {
            if (!lc.future().isDone()) {
                if (level.getChunkSource().getChunkNow(lc.pos().x, lc.pos().z) == null) {
                    throw new IllegalStateException("map import chunk " + lc.pos() + " unloaded during lighting");
                }
                level.getChunkSource().getLightEngine().tryScheduleUpdate();
                return false;
            }
        }
        for (LitChunk lc : lightingChunks) {
            LevelChunk chunk = level.getChunkSource().getChunkNow(lc.pos().x, lc.pos().z);
            if (chunk != null) {
                ChunkSectionWriter.resendToViewers(level, chunk);
            }
        }
        lightingChunks.clear();
        hash = terrainHash();
        millis = (System.nanoTime() - startNanos) / 1_000_000;
        return true;
    }

    /** How far the import is, 0 to 1: chunk writes, then light reset and per-chunk lighting. */
    public double progress() {
        if (hash != null) {
            return 1;
        }
        if (totalChunks == 0) {
            return 0.9;
        }
        if (!pendingChunks.isEmpty()) {
            return 0.8 * (totalChunks - pendingChunks.size()) / totalChunks;
        }
        if (!lightRequested) {
            return 0.85;
        }
        int done = 0;
        for (LitChunk lc : lightingChunks) {
            if (lc.future().isDone()) {
                done++;
            }
        }
        return 0.9 + 0.1 * done / Math.max(1, lightingChunks.size());
    }

    /** The terrain hash of the placed map, once {@link #step()} returned true. */
    public @Nullable String hash() {
        return hash;
    }

    /** How long the import took, from the start to the hash, or -1 while it runs. */
    public long millis() {
        return millis;
    }

    public MapPackage map() {
        return pkg;
    }

    public BlockPos origin() {
        return origin;
    }

    /** The terrain hash of the map's box in the level now. */
    public String terrainHash() {
        MapManifest m = pkg.manifest();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        var cache = new Object() {
            long key = Long.MIN_VALUE;

            @Nullable LevelChunk chunk;
        };
        return TerrainHash.of(m.sizeX(), m.sizeZ(), m.height(), (x, y, z) -> {
            pos.set(origin.getX() + x, origin.getY() + y, origin.getZ() + z);
            long key = ((long) (pos.getX() >> 4) << 32) | ((pos.getZ() >> 4) & 0xFFFF_FFFFL);
            LevelChunk chunk = cache.chunk;
            if (chunk == null || key != cache.key) {
                // M13 T7: arena maps run under their own chunk tickets, so synchronous getChunk is safe here.
                chunk = level.getChunk(pos.getX() >> 4, pos.getZ() >> 4);
                cache.chunk = chunk;
                cache.key = key;
            }
            return pkg.paletteIndex(chunk.getBlockState(pos));
        });
    }

    private boolean isMatchRunning() {
        StrategosServer server = StrategosServer.getOrNull();
        if (server == null) {
            return false;
        }
        for (MatchRuntime rt : server.matches().activeIn(level)) {
            if (rt.lifecycle() == MatchLifecycle.RUNNING) {
                return true;
            }
        }
        return false;
    }

    private ChunkWriteOutcome writeChunk(int chunkIndex, ChunkPos chunkPos) {
        int cx = chunkPos.x;
        int cz = chunkPos.z;
        MapManifest m = pkg.manifest();
        int ox = origin.getX();
        int oy = origin.getY();
        int oz = origin.getZ();
        int mapMinX = Math.max(0, (cx << 4) - ox);
        int mapMaxX = Math.min(m.sizeX() - 1, (cx << 4) + 15 - ox);
        int mapMinZ = Math.max(0, (cz << 4) - oz);
        int mapMaxZ = Math.min(m.sizeZ() - 1, (cz << 4) + 15 - oz);
        int tileSize = m.tileSize();
        int i0 = mapMinX / tileSize;
        int i1 = mapMaxX / tileSize;
        int j0 = mapMinZ / tileSize;
        int j1 = mapMaxZ / tileSize;

        Arrays.fill(lowest, Integer.MAX_VALUE);
        solidCoords.clear();
        solidStates.clear();
        fluidCoords.clear();
        fluidStates.clear();
        int scanned = 0;
        for (int j = j0; j <= j1; j++) {
            int tileBaseZ = j * tileSize;
            for (int i = i0; i <= i1; i++) {
                int tileBaseX = i * tileSize;
                for (MapTile.Placed b : pkg.tile(i, j)) {
                    scanned++;
                    int mx = tileBaseX + b.x();
                    int mz = tileBaseZ + b.z();
                    if (mx < mapMinX || mx > mapMaxX || mz < mapMinZ || mz > mapMaxZ) {
                        continue;
                    }
                    int lx = (ox + mx) & 15;
                    int lz = (oz + mz) & 15;
                    int col = (lx << 4) | lz;
                    lowest[col] = Math.min(lowest[col], b.y());
                    int packed = (b.y() << 8) | col;
                    if (b.state().getFluidState().isEmpty()) {
                        solidCoords.add(packed);
                        solidStates.add(b.state());
                    } else {
                        fluidCoords.add(packed);
                        fluidStates.add(b.state());
                    }
                }
            }
        }
        if (solidStates.isEmpty() && fluidStates.isEmpty()) {
            return new ChunkWriteOutcome(null, scanned);
        }

        BlockState base = pkg.base();
        boolean fillBase = !base.isAir();
        WriteSite site = new WriteSite(match, SITE_BASE + chunkIndex);
        PreparedChunk prepared = sections.writeChunk(level, writer, site, chunkPos, target -> {
            if (fillBase) {
                for (int lx = 0; lx < 16; lx++) {
                    for (int lz = 0; lz < 16; lz++) {
                        int floor = lowest[(lx << 4) | lz];
                        if (floor != Integer.MAX_VALUE) {
                            for (int y = 0; y < floor; y++) {
                                target.set(lx, oy + y, lz, base);
                            }
                        }
                    }
                }
            }
            for (int k = 0; k < solidStates.size(); k++) {
                int packed = solidCoords.getInt(k);
                target.set((packed >> 4) & 15, oy + (packed >>> 8), packed & 15, solidStates.get(k));
            }
            for (int k = 0; k < fluidStates.size(); k++) {
                int packed = fluidCoords.getInt(k);
                target.set((packed >> 4) & 15, oy + (packed >>> 8), packed & 15, fluidStates.get(k));
            }
        });
        int written = prepared != null ? prepared.written() : 0;
        return new ChunkWriteOutcome(prepared, scanned + written);
    }
}
