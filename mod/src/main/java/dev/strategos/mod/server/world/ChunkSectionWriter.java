package dev.strategos.mod.server.world;

import dev.strategos.core.sim.world.WriteSite;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ThreadedLevelLightEngine;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.DataLayer;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.levelgen.Heightmap;
import org.jspecify.annotations.Nullable;

/**
 * Bulk chunk-section writer and chunk-level relight helper for map imports (MAP-08): writes blocks through {@link
 * BlockWriter#writeChunk} without per-block light checks, primes heightmaps and sky light sources, resets any
 * pre-existing non-zero light data, requests {@link ThreadedLevelLightEngine#lightChunk(ChunkAccess, boolean)} once per
 * chunk, and resends completed chunks to tracking players. Server thread only; touches only loaded chunks.
 */
public final class ChunkSectionWriter {
    /** Sees every light request queued for a chunk by this helper; for GameTests. */
    @FunctionalInterface
    public interface LightRequestObserver {
        void onLightRequest(ChunkPos chunk, String kind);
    }

    /** A chunk whose blocks were written and whose pre-existing light is resetting before {@link #requestLight}. */
    public static final class PreparedChunk {
        private final ChunkPos pos;
        private final WriteSite site;
        private final int written;
        private final int sectionWritten;
        private final boolean[] wasEmpty;
        private boolean lightPrepared;
        private boolean needsLightChunk;
        private @Nullable CompletableFuture<?> resetFuture;

        PreparedChunk(
                ChunkPos pos,
                WriteSite site,
                int written,
                int sectionWritten,
                boolean[] wasEmpty,
                boolean lightPrepared,
                boolean needsLightChunk,
                @Nullable CompletableFuture<?> resetFuture) {
            this.pos = pos;
            this.site = site;
            this.written = written;
            this.sectionWritten = sectionWritten;
            this.wasEmpty = wasEmpty;
            this.lightPrepared = lightPrepared;
            this.needsLightChunk = needsLightChunk;
            this.resetFuture = resetFuture;
        }

        public ChunkPos pos() {
            return pos;
        }

        public WriteSite site() {
            return site;
        }

        public int written() {
            return written;
        }

        public boolean lightPrepared() {
            return lightPrepared;
        }

        public boolean needsLightChunk() {
            return needsLightChunk;
        }

        public @Nullable CompletableFuture<?> resetFuture() {
            return resetFuture;
        }
    }

    /** A chunk whose single {@code lightChunk} future is in flight. */
    public record LitChunk(ChunkPos pos, CompletableFuture<ChunkAccess> future) {}

    private final Set<Heightmap.Types> heightmapTypes = EnumSet.of(
            Heightmap.Types.MOTION_BLOCKING,
            Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
            Heightmap.Types.OCEAN_FLOOR,
            Heightmap.Types.WORLD_SURFACE);

    private @Nullable LightRequestObserver lightObserver;
    private @Nullable Consumer<ChunkPos> sectionWriteObserver;

    public void observeLightRequests(@Nullable LightRequestObserver observer) {
        this.lightObserver = observer;
    }

    /** Runs right after a chunk's section writes and before any light reset or light request; for GameTests. */
    public void observeSectionWrites(@Nullable Consumer<ChunkPos> observer) {
        this.sectionWriteObserver = observer;
    }

    /**
     * Writes one loaded chunk's blocks via {@code writer}. When no per-block writes were queued, primes its heightmaps
     * and sky light sources, marks it unsaved, and resets stale pre-existing light layers before {@link #requestLight}.
     * When per-block writes (block entities or POIs) were queued, light preparation waits for {@link
     * #prepareLightAfterPerBlock} once {@code writer.pending(level, site) == 0}. Returns {@code null} when the chunk
     * is not loaded or nothing was written to it.
     */
    public @Nullable PreparedChunk writeChunk(
            ServerLevel level,
            BlockWriter writer,
            WriteSite site,
            ChunkPos chunkPos,
            Consumer<BlockWriter.ChunkTarget> blocks) {
        LevelChunk chunk = level.getChunkSource().getChunkNow(chunkPos.x, chunkPos.z);
        if (chunk == null) {
            return null;
        }
        LevelChunkSection[] sections = chunk.getSections();
        boolean[] wasEmpty = new boolean[sections.length];
        for (int i = 0; i < sections.length; i++) {
            wasEmpty[i] = sections[i].hasOnlyAir();
        }
        BlockWriter.ChunkWriteCounts counts = writer.writeChunk(level, site, chunk, blocks);
        if (counts.total() == 0) {
            return null;
        }
        if (counts.perBlockCells() > 0) {
            return new PreparedChunk(
                    chunkPos, site, counts.total(), counts.sectionCells(), wasEmpty, false, false, null);
        }
        Consumer<ChunkPos> sectionObserver = sectionWriteObserver;
        if (sectionObserver != null) {
            sectionObserver.accept(chunkPos);
        }
        Heightmap.primeHeightmaps(chunk, heightmapTypes);
        chunk.initializeLightSources();
        chunk.setUnsaved(true);
        CompletableFuture<?> resetFuture = resetLight(level, chunk, wasEmpty);
        return new PreparedChunk(
                chunkPos, site, counts.total(), counts.sectionCells(), wasEmpty, true, true, resetFuture);
    }

    /**
     * Completes heightmap/light preparation for a chunk whose per-block writes have now finished draining through {@link
     * BlockWriter}. Throws if the chunk unloaded before preparation.
     */
    public void prepareLightAfterPerBlock(ServerLevel level, PreparedChunk prepared) {
        if (prepared.lightPrepared) {
            return;
        }
        ChunkPos pos = prepared.pos;
        LevelChunk chunk = level.getChunkSource().getChunkNow(pos.x, pos.z);
        if (chunk == null) {
            throw new IllegalStateException("map import chunk " + pos + " unloaded before light preparation");
        }
        if (prepared.sectionWritten > 0) {
            Consumer<ChunkPos> sectionObserver = sectionWriteObserver;
            if (sectionObserver != null) {
                sectionObserver.accept(pos);
            }
            Heightmap.primeHeightmaps(chunk, heightmapTypes);
            chunk.initializeLightSources();
            chunk.setUnsaved(true);
            prepared.resetFuture = resetLight(level, chunk, prepared.wasEmpty);
            prepared.needsLightChunk = true;
        } else {
            ThreadedLevelLightEngine light = level.getChunkSource().getLightEngine();
            prepared.resetFuture = light.waitForPendingTasks(pos.x, pos.z);
            light.tryScheduleUpdate();
            prepared.needsLightChunk = false;
        }
        prepared.lightPrepared = true;
    }

    /**
     * Updates section emptiness status where it changed and requests {@code lightChunk(chunk, false)} once for {@code
     * prepared}; call only after {@link PreparedChunk#resetFuture()} has completed so cleared sections and disabled
     * light columns are visible to {@code propagateLightSources}. Returns {@code null} if the chunk unloaded or needed
     * only per-block vanilla lighting.
     */
    public @Nullable LitChunk requestLight(ServerLevel level, PreparedChunk prepared) {
        if (!prepared.needsLightChunk) {
            return null;
        }
        ChunkPos pos = prepared.pos();
        LevelChunk chunk = level.getChunkSource().getChunkNow(pos.x, pos.z);
        if (chunk == null) {
            return null;
        }
        ThreadedLevelLightEngine light = level.getChunkSource().getLightEngine();
        LevelChunkSection[] sections = chunk.getSections();
        boolean[] wasEmpty = prepared.wasEmpty;
        for (int i = 0; i < sections.length; i++) {
            boolean nowEmpty = sections[i].hasOnlyAir();
            if (wasEmpty[i] != nowEmpty) {
                int sectionY = chunk.getSectionYFromSectionIndex(i);
                light.updateSectionStatus(SectionPos.of(pos, sectionY), nowEmpty);
                recordLightRequest(pos, "updateSectionStatus");
            }
        }
        CompletableFuture<ChunkAccess> future = light.lightChunk(chunk, false);
        recordLightRequest(pos, "lightChunk");
        light.tryScheduleUpdate();
        return new LitChunk(pos, future);
    }

    /** Marks {@code chunk} pending to send for every player currently tracking it (via {@code PlayerChunkSender}). */
    public static void resendToViewers(ServerLevel level, LevelChunk chunk) {
        List<ServerPlayer> viewers = level.getChunkSource().chunkMap.getPlayers(chunk.getPos(), false);
        for (ServerPlayer player : viewers) {
            player.connection.chunkSender.markChunkPendingToSend(chunk);
        }
    }

    private CompletableFuture<?> resetLight(ServerLevel level, LevelChunk chunk, boolean[] wasEmpty) {
        ThreadedLevelLightEngine light = level.getChunkSource().getLightEngine();
        ChunkPos pos = chunk.getPos();
        var skyListener = light.getLayerListener(LightLayer.SKY);
        var blockListener = light.getLayerListener(LightLayer.BLOCK);
        boolean resetAny = false;
        int minLightSection = light.getMinLightSection();
        int maxLightSection = light.getMaxLightSection();
        for (int sy = minLightSection; sy < maxLightSection; sy++) {
            SectionPos sec = SectionPos.of(pos, sy);
            DataLayer sky = skyListener.getDataLayerData(sec);
            if (sky != null && hasNonZero(sky)) {
                light.queueSectionData(LightLayer.SKY, sec, new DataLayer());
                recordLightRequest(pos, "queueSkyReset");
                resetAny = true;
            }
            DataLayer block = blockListener.getDataLayerData(sec);
            if (block != null && hasNonZero(block)) {
                light.queueSectionData(LightLayer.BLOCK, sec, new DataLayer());
                recordLightRequest(pos, "queueBlockReset");
                resetAny = true;
            }
        }
        boolean anyBecameNonEmpty = false;
        LevelChunkSection[] sections = chunk.getSections();
        for (int i = 0; i < sections.length; i++) {
            if (wasEmpty[i] && !sections[i].hasOnlyAir()) {
                anyBecameNonEmpty = true;
                break;
            }
        }
        if (anyBecameNonEmpty) {
            light.setLightEnabled(pos, false);
            recordLightRequest(pos, "disableLight");
        }
        if (resetAny || anyBecameNonEmpty) {
            CompletableFuture<?> future = light.waitForPendingTasks(pos.x, pos.z);
            recordLightRequest(pos, "waitReset");
            light.tryScheduleUpdate();
            return future;
        }
        return CompletableFuture.completedFuture(null);
    }

    private void recordLightRequest(ChunkPos pos, String kind) {
        LightRequestObserver observer = lightObserver;
        if (observer != null) {
            observer.onLightRequest(pos, kind);
        }
    }

    private static boolean hasNonZero(DataLayer layer) {
        if (layer.isEmpty()) {
            return false;
        }
        if (layer.isDefinitelyHomogenous()) {
            return true;
        }
        for (byte b : layer.getData()) {
            if (b != 0) {
                return true;
            }
        }
        return false;
    }
}
