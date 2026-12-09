package dev.strategos.mod.server.persist;

import dev.strategos.core.port.JournalSink;
import dev.strategos.core.protocol.WireException;
import dev.strategos.core.shared.MatchId;
import dev.strategos.core.sim.journal.Journal;
import dev.strategos.core.sim.journal.JournalFormat;
import dev.strategos.mod.StrategosConfig;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Atomically saves rolling journals. Full archives keep a fixed prefix and rewrite only the open segment. */
public final class DiskJournal implements JournalSink {
    public static final int MAX_REPLAY_BYTES = 128 << 20;
    private static final Logger LOG = LoggerFactory.getLogger(DiskJournal.class);

    private final Path file;
    private final int keepTicks;
    private final boolean full;
    private boolean initialized;
    private final int maxReplayBytes;
    private boolean incomplete;
    private @Nullable Tail recoveryTail;
    private long prefixBytes;
    private long nextStart;

    DiskJournal(Path file, int keepTicks, boolean full) {
        this(file, keepTicks, full, MAX_REPLAY_BYTES);
    }

    DiskJournal(Path file, int keepTicks, boolean full, int maxReplayBytes) {
        this.file = file;
        this.keepTicks = keepTicks;
        this.full = full;
        this.maxReplayBytes = maxReplayBytes;
    }

    /** True once the sink has lost continuity and the archive can no longer follow the live match. */
    public synchronized boolean isIncomplete() {
        return incomplete;
    }

    private static final class Tail {
        private final byte[] records;
        private final byte[] nextSnapshot;
        private final byte[] end;

        private Tail(byte[] records, byte[] nextSnapshot, byte[] end) {
            this.records = records;
            this.nextSnapshot = nextSnapshot;
            this.end = end;
        }

        byte[] records() {
            return records;
        }

        byte[] nextSnapshot() {
            return nextSnapshot;
        }

        byte[] end() {
            return end;
        }

        long size() {
            return (long) records.length + nextSnapshot.length + end.length;
        }

        void write(OutputStream out) throws IOException {
            out.write(records);
            out.write(nextSnapshot);
            out.write(end);
        }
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
        synchronized (DiskJournal.class) {
            publishFull(publication, start, tick);
        }
    }

    private void publishFull(Publication publication, long start, long tick) {
        if (incomplete || (initialized && start < nextStart)) return;
        Path pending = pendingFile(file);
        try {
            if (initialized && start != nextStart) {
                throw new IOException("missing replay segment starting at " + nextStart);
            }
            byte[] end = JournalFormat.end(tick, publication.stateHash());
            var tail = new Tail(
                    publication.records().get(),
                    publication.closed() ? publication.nextSnapshot().get() : new byte[0],
                    end);
            long prefix;
            if (initialized) {
                prefix = prefixBytes;
                checkSize(prefix + tail.size(), maxReplayBytes);
                // The recovery boundary is durable before any byte at or after the prefix is overwritten.
                Files.createFile(pending);
                overwriteTail(file, prefix, tail);
            } else {
                repairInterruptedWrite(pending);
                prefix = initialize(publication, tail);
            }
            if (publication.closed()) {
                // The last complete segment can be terminated without its successor's snapshot.
                var recovery = new Tail(new byte[0], new byte[0], end);
                long closedPrefix = prefix + tail.records().length;
                persistRecovery(closedPrefix, recovery);
                prefixBytes = closedPrefix;
                nextStart = tick;
                recoveryTail = recovery;
            } else {
                Tail recovery = recoveryTail;
                if (recovery == null) {
                    persistRecovery(prefix, tail);
                    recoveryTail = tail;
                }
                prefixBytes = prefix;
                nextStart = start;
            }
            initialized = true;
            Files.deleteIfExists(pending);
        } catch (IOException | RuntimeException e) {
            incomplete = true;
            Tail recovery = recoveryTail;
            if (initialized && recovery != null) {
                try {
                    overwriteTail(file, prefixBytes, recovery);
                    Files.deleteIfExists(pending);
                } catch (IOException rollback) {
                    e.addSuppressed(rollback);
                }
            }
            LOG.warn("Replay archive {} is incomplete at tick {}", file, tick, e);
        }
    }

    private long initialize(Publication publication, Tail tail) throws IOException {
        Path temp = temporary();
        try {
            Files.createDirectories(file.toAbsolutePath().getParent());
            long prefix;
            try (var channel = FileChannel.open(
                    temp, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)) {
                OutputStream out = Channels.newOutputStream(channel);
                prefix = startPrefix(out, publication.startTick(), publication.checkpointEvery());
                checkSize(prefix + tail.size(), maxReplayBytes);
                tail.write(out);
                channel.force(true);
            }
            replace(temp);
            return prefix;
        } catch (IOException | RuntimeException e) {
            cleanTemporary(temp, e);
            throw e;
        }
    }

    // The closed prefix is never read or rewritten during a publication.
    private static void overwriteTail(Path file, long prefix, Tail tail) throws IOException {
        try (FileChannel channel = FileChannel.open(file, StandardOpenOption.WRITE)) {
            if (channel.size() < prefix) throw new IOException("archived replay prefix is truncated");
            channel.position(prefix);
            writeFully(channel, tail.records());
            writeFully(channel, tail.nextSnapshot());
            writeFully(channel, tail.end());
            channel.truncate(channel.position());
            channel.force(true);
        }
    }

    private static void writeFully(FileChannel channel, byte[] bytes) throws IOException {
        ByteBuffer input = ByteBuffer.wrap(bytes);
        while (input.hasRemaining()) channel.write(input);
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
            checkSize(size, maxReplayBytes);
            out.write(records);
        }
        return size;
    }

    /**
     * A durable copy of the terminator at the immutable prefix boundary. Before the first closed segment, this
     * holds the initial publication. Each update copies at most one segment and replaces the previous record.
     */
    private void persistRecovery(long prefix, Tail tail) throws IOException {
        Path recovery = recoveryFile(file);
        Path temp = recovery.resolveSibling(recovery.getFileName() + ".tmp");
        try {
            try (var channel = FileChannel.open(
                    temp, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)) {
                writeFully(
                        channel, ByteBuffer.allocate(Long.BYTES).putLong(prefix).array());
                tail.write(Channels.newOutputStream(channel));
                channel.force(true);
            }
            Files.move(temp, recovery, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException | RuntimeException e) {
            cleanTemporary(temp, e);
            throw e;
        }
    }

    private static Path recoveryFile(Path file) {
        return file.resolveSibling(file.getFileName() + ".recover");
    }

    private static Path pendingFile(Path file) {
        return file.resolveSibling(file.getFileName() + ".pending");
    }

    private void repairInterruptedWrite(Path pending) throws IOException {
        if (Files.notExists(pending)) return;
        byte[] bytes = readReplay(file);
        Path temp = temporary();
        try {
            try (var channel = FileChannel.open(
                    temp, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)) {
                writeFully(channel, bytes);
                channel.force(true);
            }
            replace(temp);
            Files.delete(pending);
        } catch (IOException | RuntimeException e) {
            cleanTemporary(temp, e);
            throw e;
        }
    }

    /** Reads a bounded archive, falling back to the durable boundary if the last tail write was interrupted. */
    public static synchronized byte[] readReplay(Path file) throws IOException {
        byte[] bytes = readBounded(file, MAX_REPLAY_BYTES);
        if (Files.exists(pendingFile(file))) return recover(file, bytes);
        try {
            JournalFormat.decode(bytes);
            return bytes;
        } catch (WireException | IllegalArgumentException brokenTail) {
            if (Files.notExists(recoveryFile(file))) throw brokenTail;
            return recover(file, bytes);
        }
    }

    private static byte[] recover(Path file, byte[] bytes) throws IOException {
        byte[] saved = readBounded(recoveryFile(file), MAX_REPLAY_BYTES + Long.BYTES);
        if (saved.length <= Long.BYTES) throw new WireException("missing replay recovery boundary");
        long prefix = ByteBuffer.wrap(saved).getLong();
        if (prefix < 0 || prefix > bytes.length) throw new WireException("truncated replay recovery prefix");
        long length = prefix + saved.length - Long.BYTES;
        checkSize(length, MAX_REPLAY_BYTES);
        byte[] restored = Arrays.copyOf(bytes, (int) length);
        System.arraycopy(saved, Long.BYTES, restored, (int) prefix, saved.length - Long.BYTES);
        JournalFormat.decode(restored);
        return restored;
    }

    private static byte[] readBounded(Path file, int limit) throws IOException {
        checkSize(Files.size(file), limit);
        try (InputStream in = Files.newInputStream(file)) {
            byte[] bytes = in.readNBytes(limit + 1);
            checkSize(bytes.length, limit);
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
            cleanTemporary(temp, e);
            LOG.warn("Cannot write replay {} at tick {}", file, tick, e);
        }
    }

    private Path temporary() {
        return file.resolveSibling(file.getFileName() + ".tmp");
    }

    private void replace(Path temp) throws IOException {
        Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    private static void checkSize(long bytes, int limit) throws IOException {
        if (bytes > limit) throw new IOException("replay exceeds " + limit + " bytes");
    }

    private static void cleanTemporary(Path temp, Exception error) {
        try {
            Files.deleteIfExists(temp);
        } catch (IOException cleanup) {
            error.addSuppressed(cleanup);
        }
    }
}
