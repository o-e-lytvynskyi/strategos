package dev.strategos.mod.server.persist;

import dev.strategos.core.port.JournalSink;
import dev.strategos.core.shared.MatchId;
import dev.strategos.core.sim.journal.Journal;
import dev.strategos.core.sim.journal.JournalFormat;
import dev.strategos.mod.StrategosConfig;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Writes a rolling journal or a full replay through an atomic replacement at each segment close or save. */
public final class DiskJournal implements JournalSink {
    public static final int MAX_REPLAY_BYTES = 128 << 20;
    private static final Logger LOG = LoggerFactory.getLogger(DiskJournal.class);

    private final Path file;
    private final int keepTicks;
    private final boolean full;
    private boolean initialized;
    private boolean stopped;
    private long prefixBytes;
    private long nextStart;

    DiskJournal(Path file, int keepTicks, boolean full) {
        this.file = file;
        this.keepTicks = keepTicks;
        this.full = full;
    }

    public static JournalSink sink(
            StrategosConfig.Journal mode, MinecraftServer server, MatchId id, int ringMinutes, boolean full) {
        int keep = Math.max(1, ringMinutes) * Journal.SEGMENT_TICKS;
        return switch (mode) {
            case OFF -> JournalSink.ring(Journal.SEGMENT_TICKS);
            case MEMORY -> full ? new DiskJournal(file(server, id), keep, true) : JournalSink.ring(keep);
            case DISK -> new DiskJournal(file(server, id), keep, full);
        };
    }

    public static Path file(MinecraftServer server, MatchId id) {
        return server.getWorldPath(LevelResource.ROOT)
                .resolve("strategos")
                .resolve("journals")
                .resolve("match-" + id.value() + ".strj");
    }

    @Override
    public int keepTicks() {
        return keepTicks;
    }

    @Override
    public boolean writes() {
        return true;
    }

    @Override
    public synchronized void publish(Publication publication) {
        long start = publication.startTick();
        long tick = publication.lastTick();
        if (!full) {
            write(tick, publication.ring().get());
            return;
        }
        if (stopped || (initialized && start < nextStart)) return;
        Path temp = temporary();
        try {
            if (initialized && start != nextStart) {
                throw new IOException("missing replay segment starting at " + nextStart);
            }
            byte[] records = publication.records().get();
            byte[] tail = publication.closed() ? publication.nextSnapshot().get() : new byte[0];
            byte[] end = JournalFormat.end(tick, publication.stateHash());
            Files.createDirectories(file.getParent());
            long prefix;
            try (OutputStream out = Files.newOutputStream(temp)) {
                prefix = initialized ? copyPrefix(out) : startPrefix(out, start, publication.checkpointEvery());
                checkSize(prefix + records.length + tail.length + end.length);
                out.write(records);
                out.write(tail);
                out.write(end);
            }
            replace(temp);
            prefixBytes = publication.closed() ? prefix + records.length : prefix;
            nextStart = publication.closed() ? tick : start;
            initialized = true;
        } catch (IOException | RuntimeException e) {
            // A missed closed segment cannot be recovered from a one-segment live ring.
            stopped = publication.closed();
            failed(temp, tick, e);
        }
    }

    private long startPrefix(OutputStream out, long from, int checkpointEvery) throws IOException {
        byte[] header = JournalFormat.header(checkpointEvery);
        out.write(header);
        long size = header.length;
        if (from == 0 || Files.notExists(file)) return size;

        Journal previous = JournalFormat.decode(readReplay(file)).journal();
        if (previous.lastTick() < from) {
            throw new IOException("existing replay ends at " + previous.lastTick() + " before saved tick " + from);
        }
        for (Journal.Segment segment : previous.segments()) {
            if (segment.startTick() >= from) break;
            byte[] records = JournalFormat.segmentRecords(segment, Math.min(from, segment.lastTick()));
            size += records.length;
            checkSize(size);
            out.write(records);
        }
        return size;
    }

    private long copyPrefix(OutputStream out) throws IOException {
        try (InputStream in = Files.newInputStream(file)) {
            byte[] bytes = new byte[8192];
            long remaining = prefixBytes;
            while (remaining > 0) {
                int count = in.read(bytes, 0, (int) Math.min(remaining, bytes.length));
                if (count < 0) throw new IOException("archived replay prefix is truncated");
                out.write(bytes, 0, count);
                remaining -= count;
            }
        }
        return prefixBytes;
    }

    /** Reads a bounded file even if the file changes after it is opened. */
    public static byte[] readReplay(Path file) throws IOException {
        checkSize(Files.size(file));
        try (InputStream in = Files.newInputStream(file)) {
            byte[] bytes = in.readNBytes(MAX_REPLAY_BYTES + 1);
            checkSize(bytes.length);
            return bytes;
        }
    }

    @Override
    public synchronized void write(long tick, byte[] journal) {
        Path temp = temporary();
        try {
            Files.createDirectories(file.getParent());
            Files.write(temp, journal);
            replace(temp);
        } catch (IOException e) {
            failed(temp, tick, e);
        }
    }

    private Path temporary() {
        return file.resolveSibling(file.getFileName() + ".tmp");
    }

    private void replace(Path temp) throws IOException {
        Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    private static void checkSize(long bytes) throws IOException {
        if (bytes > MAX_REPLAY_BYTES) throw new IOException("replay exceeds " + MAX_REPLAY_BYTES + " bytes");
    }

    private void failed(Path temp, long tick, Exception error) {
        try {
            Files.deleteIfExists(temp);
        } catch (IOException cleanup) {
            error.addSuppressed(cleanup);
        }
        LOG.warn("Cannot write replay {} at tick {}", file, tick, error);
    }
}
