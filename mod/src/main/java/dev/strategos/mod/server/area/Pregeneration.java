package dev.strategos.mod.server.area;

import dev.strategos.core.port.JobExecutor;
import dev.strategos.core.port.JobHandle;
import dev.strategos.core.sim.TerrainPage;
import dev.strategos.core.sim.nav.PageBand;
import dev.strategos.core.sim.nav.PageCoord;
import dev.strategos.core.sim.nav.SurfacePage;
import dev.strategos.core.sim.nav.VoxelSlice;
import dev.strategos.mod.server.match.MatchSpace;
import dev.strategos.mod.server.world.BlockClassTable;
import dev.strategos.mod.server.world.MaterialTable;
import dev.strategos.mod.server.world.PageJob;
import dev.strategos.mod.server.world.SliceCapture;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import org.jspecify.annotations.Nullable;

/**
 * Pregenerates {@link AreaState#CLAIMING} areas using S8's chunk-polling method (MAP-06, M13 §2.7): keeps at most
 * {@value #MAX_IN_FLIGHT} chunks per area in flight under {@link #PREGEN_TICKET}, polls {@code hasChunk} and {@code
 * getChunkNow} each server tick, captures each completed chunk's page with {@link SliceCapture}, releases its ticket,
 * advances and persists the cursor, and stops the tick's step once {@value #STEP_BUDGET_NANOS} ns have elapsed.
 */
public final class Pregeneration {
    public static final TicketType<ChunkPos> PREGEN_TICKET =
            TicketType.create("strategos:pregen", Comparator.comparingLong(ChunkPos::toLong), 0);

    public static final int MAX_IN_FLIGHT = 128;
    public static final long STEP_BUDGET_NANOS = 10_000_000L;

    private final TreeMap<Integer, AreaJob> jobs = new TreeMap<>();

    private record PendingPage(int chunkIndex, int pageIndex, JobHandle<TerrainPage> handle) {}

    private static final class AreaJob {
        final AreaRecord initial;
        final ChunkPos[] chunks;
        final int[] pageIndices;
        final boolean[] completed;
        final List<Integer> inFlight = new ArrayList<>();
        final List<PendingPage> pendingPages = new ArrayList<>();
        /** Chunk indices staged in memory whose region write has not completed yet. */
        final List<Integer> undurable = new ArrayList<>();

        int nextToTicket;
        private @Nullable MatchSpace cachedSpace;
        private int cachedMinY;
        private int cachedMaxY;

        AreaJob(AreaRecord record) {
            this.initial = record;
            AreaShape shape = record.shape();
            List<ChunkPos> ordered = shape.orderedChunks();
            this.chunks = ordered.toArray(ChunkPos[]::new);
            this.pageIndices = new int[chunks.length];
            int chunksX = shape.chunksX();
            for (int i = 0; i < chunks.length; i++) {
                int px = chunks[i].x - shape.originChunkX();
                int pz = chunks[i].z - shape.originChunkZ();
                this.pageIndices[i] = pz * chunksX + px;
            }
            this.completed = new boolean[chunks.length];
            int cursor = Math.min(record.pregenCursor(), chunks.length);
            for (int i = 0; i < cursor; i++) {
                this.completed[i] = true;
            }
            this.nextToTicket = cursor;
        }

        MatchSpace space(int minY, int maxY) {
            MatchSpace s = cachedSpace;
            if (s == null || cachedMinY != minY || cachedMaxY != maxY) {
                s = initial.shape().toMatchSpace(initial.level(), minY, maxY);
                cachedSpace = s;
                cachedMinY = minY;
                cachedMaxY = maxY;
            }
            return s;
        }
    }

    /** Steps all {@link AreaState#CLAIMING} areas for one server tick within the 10 ms time budget. */
    public void tick(
            MinecraftServer server,
            AreaRegistry registry,
            BlockClassTable blockClasses,
            MaterialTable materials,
            JobExecutor jobExecutor) {
        syncJobs(server, registry);
        if (jobs.isEmpty()) {
            return;
        }
        long deadline = System.nanoTime() + STEP_BUDGET_NANOS;
        Iterator<Map.Entry<Integer, AreaJob>> it = jobs.entrySet().iterator();
        while (it.hasNext()) {
            AreaJob job = it.next().getValue();
            ServerLevel level = server.getLevel(job.initial.level());
            if (level == null) {
                continue;
            }
            if (stepArea(level, job, registry, blockClasses, materials, jobExecutor, deadline)) {
                it.remove();
            }
            if (System.nanoTime() >= deadline) {
                break;
            }
        }
    }

    private void syncJobs(MinecraftServer server, AreaRegistry registry) {
        Iterator<Map.Entry<Integer, AreaJob>> existing = jobs.entrySet().iterator();
        while (existing.hasNext()) {
            AreaJob job = existing.next().getValue();
            AreaRecord current = registry.byId(job.initial.id());
            if (current == null || current.state() != AreaState.CLAIMING) {
                releaseTickets(server.getLevel(job.initial.level()), job);
                existing.remove();
            }
        }
        for (AreaRecord record : registry.claiming()) {
            jobs.computeIfAbsent(record.id(), id -> new AreaJob(record));
        }
    }

    private boolean stepArea(
            ServerLevel level,
            AreaJob job,
            AreaRegistry registry,
            BlockClassTable blockClasses,
            MaterialTable materials,
            JobExecutor jobExecutor,
            long deadline) {
        ServerChunkCache cache = level.getChunkSource();
        drainFinishedPages(job, registry, jobExecutor, deadline);

        int minY = level.getMinBuildHeight();
        int maxY = level.getMaxBuildHeight() - 1;
        int sliceHeight = Math.min(VoxelSlice.MAX_HEIGHT, maxY - minY + 1);
        int chunksX = job.initial.shape().chunksX();
        int[] heights = new int[SurfacePage.COLUMNS];
        MatchSpace space = job.space(minY, maxY);

        Iterator<Integer> flightIt = job.inFlight.iterator();
        while (flightIt.hasNext()) {
            if (System.nanoTime() >= deadline) {
                break;
            }
            int idx = flightIt.next();
            ChunkPos pos = job.chunks[idx];
            if (!cache.hasChunk(pos.x, pos.z)) {
                continue;
            }
            LevelChunk chunk = cache.getChunkNow(pos.x, pos.z);
            if (chunk == null) {
                continue;
            }
            for (int x = 0; x < VoxelSlice.SIDE; x++) {
                for (int z = 0; z < VoxelSlice.SIDE; z++) {
                    heights[SurfacePage.column(x, z)] =
                            chunk.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
                }
            }
            int base = PageBand.base(heights, minY, maxY, sliceHeight);
            int pageIndex = job.pageIndices[idx];
            PageCoord coord = new PageCoord(pageIndex % chunksX, pageIndex / chunksX);
            PageJob pageJob = SliceCapture.capture(
                    level, space, coord, blockClasses, materials, Map.of(), TerrainPage.UNKNOWN, base);
            if (pageJob == null) {
                continue;
            }
            job.pendingPages.add(new PendingPage(idx, pageIndex, jobExecutor.submit(pageJob)));
            cache.removeRegionTicket(PREGEN_TICKET, pos, 0, pos);
            flightIt.remove();
        }

        while (job.nextToTicket < job.chunks.length
                && job.inFlight.size() < MAX_IN_FLIGHT
                && System.nanoTime() < deadline) {
            int idx = job.nextToTicket++;
            if (job.completed[idx]) {
                continue;
            }
            ChunkPos pos = job.chunks[idx];
            cache.addRegionTicket(PREGEN_TICKET, pos, 0, pos);
            job.inFlight.add(idx);
        }

        drainFinishedPages(job, registry, jobExecutor, deadline);

        AreaRecord rec = registry.byId(job.initial.id());
        if (rec == null || rec.state() != AreaState.CLAIMING) {
            releaseTickets(level, job);
            return true;
        }
        // The persisted cursor moves only over pages whose region write has completed; staged-but-unwritten pages
        // are flushed (and failed writes retried) every tick until they are durable.
        job.undurable.removeIf(idx -> registry.isPageDurable(job.initial.id(), job.pageIndices[idx]));
        if (!job.undurable.isEmpty()) {
            registry.flushCapturedIfIdle(job.initial.id());
            job.undurable.removeIf(idx -> registry.isPageDurable(job.initial.id(), job.pageIndices[idx]));
        }
        int cursor = durableCursor(rec.pregenCursor(), job.completed, job.undurable);
        if (cursor != rec.pregenCursor()) {
            registry.updateCursor(job.initial.id(), cursor);
        }

        if (cursor == job.chunks.length
                && job.inFlight.isEmpty()
                && job.pendingPages.isEmpty()
                && job.undurable.isEmpty()) {
            // markReady refuses (returns false) while any region write failed; the next tick retries.
            return registry.markReady(job.initial.id());
        }
        return false;
    }

    /**
     * The cursor to persist: {@code cursor} advanced over the chunks that are captured ({@code completed}) and whose
     * region write has completed (not in {@code undurable}), so a crash never resumes past a page that was never written.
     */
    static int durableCursor(int cursor, boolean[] completed, List<Integer> undurable) {
        int next = cursor;
        while (next < completed.length && completed[next] && !undurable.contains(next)) {
            next++;
        }
        return next;
    }

    private static void drainFinishedPages(AreaJob job, AreaRegistry registry, JobExecutor jobExecutor, long deadline) {
        boolean inline = jobExecutor.threads() == 0;
        int drained = 0;
        Iterator<PendingPage> it = job.pendingPages.iterator();
        while (it.hasNext()) {
            PendingPage pending = it.next();
            if (!inline && !pending.handle().isDone()) {
                continue;
            }
            if (System.nanoTime() >= deadline) {
                break;
            }
            TerrainPage page = pending.handle().join();
            registry.putCapturedPage(job.initial.id(), pending.pageIndex(), page);
            job.completed[pending.chunkIndex()] = true;
            job.undurable.add(pending.chunkIndex());
            drained++;
            it.remove();
        }
        if (drained > 0) {
            registry.flushCapturedIfIdle(job.initial.id());
        }
    }

    /** Releases all held {@link #PREGEN_TICKET}s for {@code server} and clears active pregeneration state. */
    public void cancelAll(MinecraftServer server) {
        for (AreaJob job : jobs.values()) {
            releaseTickets(server.getLevel(job.initial.level()), job);
        }
        jobs.clear();
    }

    public void shutdown() {
        jobs.clear();
    }

    /** Number of chunks currently holding a {@link #PREGEN_TICKET} for {@code areaId}. */
    public int inFlightCount(int areaId) {
        AreaJob job = jobs.get(areaId);
        return job == null ? 0 : job.inFlight.size();
    }

    /** Total chunks currently holding a {@link #PREGEN_TICKET} across all claiming areas. */
    public int totalInFlight() {
        int sum = 0;
        for (AreaJob job : jobs.values()) {
            sum += job.inFlight.size();
        }
        return sum;
    }

    /** Number of captured pages whose build job is still waiting to join for {@code areaId}. */
    public int pendingPageCount(int areaId) {
        AreaJob job = jobs.get(areaId);
        return job == null ? 0 : job.pendingPages.size();
    }

    private static void releaseTickets(@Nullable ServerLevel level, AreaJob job) {
        if (level == null) {
            job.inFlight.clear();
            return;
        }
        ServerChunkCache cache = level.getChunkSource();
        for (int idx : job.inFlight) {
            ChunkPos pos = job.chunks[idx];
            cache.removeRegionTicket(PREGEN_TICKET, pos, 0, pos);
        }
        job.inFlight.clear();
    }
}
