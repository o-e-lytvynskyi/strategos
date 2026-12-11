package dev.strategos.mod.server.match;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Map imports that belong to no match ({@code /strategos map import}, tests), stepped once a server tick until each is
 * done. Holds region tickets over each running import's chunks for its duration and releases them on completion or
 * failure. Server thread only.
 */
public final class MapImports {
    private static final Logger LOG = LoggerFactory.getLogger(MapImports.class);

    public static final TicketType<ChunkPos> TICKET =
            TicketType.create("strategos:map_import", Comparator.comparingLong(ChunkPos::toLong));

    private record Entry(
            MapImporter importer,
            ServerLevel level,
            List<ChunkPos> chunks,
            @Nullable CommandSourceStack source) {}

    private final List<Entry> running = new ArrayList<>();
    private final Map<ResourceKey<Level>, Map<ChunkPos, Integer>> refCounts = new HashMap<>();

    public MapImporter start(MapImporter importer) {
        return start(importer, null);
    }

    public MapImporter start(MapImporter importer, @Nullable CommandSourceStack source) {
        ServerLevel level = importer.level();
        List<ChunkPos> chunks = importer.chunks();
        acquireTickets(level, chunks);
        running.add(new Entry(importer, level, chunks, source));
        return importer;
    }

    /**
     * Steps every import; a finished or failed one leaves the list and releases its region tickets. Failures are logged
     * and reported to any originating command source without interrupting other imports or the server tick.
     */
    public void tick() {
        Iterator<Entry> it = running.iterator();
        while (it.hasNext()) {
            Entry entry = it.next();
            boolean done;
            try {
                done = entry.importer.step();
            } catch (RuntimeException failure) {
                it.remove();
                releaseTickets(entry.level, entry.chunks);
                String mapId = entry.importer.map().manifest().id();
                LOG.error("Map import {} failed", mapId, failure);
                if (entry.source != null) {
                    String detail = failure.getMessage() != null
                            ? failure.getMessage()
                            : failure.getClass().getSimpleName();
                    try {
                        entry.source.sendFailure(Component.literal("map import " + mapId + " failed: " + detail));
                    } catch (RuntimeException reportFailure) {
                        // A stale command source must not stop the other imports' step this tick.
                        LOG.warn("Could not report map import {} failure", mapId, reportFailure);
                    }
                }
                continue;
            }
            if (done) {
                it.remove();
                releaseTickets(entry.level, entry.chunks);
            }
        }
    }

    /** Drops {@code importer} if still running and releases its region tickets. */
    public void cancel(@Nullable MapImporter importer) {
        if (importer == null) {
            return;
        }
        Iterator<Entry> it = running.iterator();
        while (it.hasNext()) {
            Entry entry = it.next();
            if (entry.importer == importer) {
                it.remove();
                releaseTickets(entry.level, entry.chunks);
                return;
            }
        }
    }

    /** Drops any active imports in {@code level} and releases their region tickets (for test cleanup). */
    public void cancelAll(ServerLevel level) {
        Iterator<Entry> it = running.iterator();
        while (it.hasNext()) {
            Entry entry = it.next();
            if (entry.level.equals(level)) {
                it.remove();
                releaseTickets(entry.level, entry.chunks);
            }
        }
    }

    public List<MapImporter> running() {
        List<MapImporter> out = new ArrayList<>(running.size());
        for (Entry entry : running) {
            out.add(entry.importer);
        }
        return List.copyOf(out);
    }

    private void acquireTickets(ServerLevel level, List<ChunkPos> chunks) {
        Map<ChunkPos, Integer> counts = refCounts.computeIfAbsent(level.dimension(), k -> new HashMap<>());
        for (ChunkPos pos : chunks) {
            int next = counts.getOrDefault(pos, 0) + 1;
            counts.put(pos, next);
            if (next == 1) {
                level.getChunkSource().addRegionTicket(TICKET, pos, 0, pos);
            }
        }
    }

    private void releaseTickets(ServerLevel level, List<ChunkPos> chunks) {
        Map<ChunkPos, Integer> counts = refCounts.get(level.dimension());
        if (counts == null) {
            return;
        }
        for (ChunkPos pos : chunks) {
            int prev = counts.getOrDefault(pos, 0);
            if (prev <= 1) {
                counts.remove(pos);
                if (prev == 1) {
                    level.getChunkSource().removeRegionTicket(TICKET, pos, 0, pos);
                }
            } else {
                counts.put(pos, prev - 1);
            }
        }
    }
}
