package dev.strategos.mod.server.persist;

import dev.strategos.core.port.JournalSink;
import dev.strategos.core.protocol.WireException;
import dev.strategos.core.shared.MatchId;
import dev.strategos.core.sim.journal.Journal;
import dev.strategos.core.sim.journal.JournalFormat;
import dev.strategos.mod.StrategosConfig;
import dev.strategos.mod.server.jobs.JournalIoExecutor;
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
import java.nio.file.attribute.FileTime;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Atomically saves rolling journals. Full archives keep a fixed prefix and rewrite only the open segment. */
public final class DiskJournal implements JournalSink, AutoCloseable {
    public static final int MAX_REPLAY_BYTES = 128 << 20;
    private static final Logger LOG = LoggerFactory.getLogger(DiskJournal.class);

    static final int MAX_ARCHIVES = 10;
    private static final int MAX_PENDING = 8;

    private final Path directory;
    private final @Nullable MatchId matchId;
    private final boolean persistent;
    private final boolean restoring;
    private final int maxArchives;
    private final ArrayDeque<Write> pending = new ArrayDeque<>();
    private final JournalIoExecutor io;
    private final ReplayFiles files;
    private final CompletableFuture<Void> predecessor;

    private CompletableFuture<Void> drained = CompletableFuture.completedFuture(null);
    private @Nullable CompletableFuture<Void> closing;
    private @Nullable RuntimeException publicationFailure;
    private volatile Path file;
    // The worker alone changes reservations and replay prefix state.
    private boolean reserved;
    private final int keepTicks;
    private final boolean full;
    private boolean initialized;
    private final int maxReplayBytes;
    private volatile boolean incomplete;
    private @Nullable Tail recoveryTail;
    private long prefixBytes;
    private long nextStart;

    DiskJournal(Path file, int keepTicks, boolean full, ReplayFiles files) {
        this(file, keepTicks, full, MAX_REPLAY_BYTES, MAX_ARCHIVES, new JournalIoExecutor(), files);
    }

    DiskJournal(Path file, int keepTicks, boolean full, int maxReplayBytes, ReplayFiles files) {
        this(file, keepTicks, full, maxReplayBytes, MAX_ARCHIVES, new JournalIoExecutor(), files);
    }

    DiskJournal(Path file, int keepTicks, boolean full, int maxReplayBytes, int maxArchives, ReplayFiles files) {
        this(file, keepTicks, full, maxReplayBytes, maxArchives, new JournalIoExecutor(), files);
    }

    DiskJournal(
            Path file,
            int keepTicks,
            boolean full,
            int maxReplayBytes,
            int maxArchives,
            JournalIoExecutor io,
            ReplayFiles files) {
        this(
                file,
                null,
                false,
                false,
                keepTicks,
                full,
                maxReplayBytes,
                maxArchives,
                io,
                files,
                CompletableFuture.completedFuture(null));
    }

    private DiskJournal(
            Path path,
            @Nullable MatchId matchId,
            boolean persistent,
            boolean restoring,
            int keepTicks,
            boolean full,
            int maxReplayBytes,
            int maxArchives,
            JournalIoExecutor io,
            ReplayFiles files,
            CompletableFuture<Void> predecessor) {
        this.io = io;
        this.files = files;
        this.predecessor = predecessor;
        Path normalized = path.toAbsolutePath().normalize();
        this.directory = matchId == null ? Objects.requireNonNull(normalized.getParent()) : normalized;
        this.file = matchId == null ? normalized : ReplayFiles.canonicalFile(directory, matchId);
        this.matchId = matchId;
        this.persistent = persistent;
        this.restoring = restoring;
        this.maxArchives = maxArchives;
        this.keepTicks = keepTicks;
        this.full = full;
        this.maxReplayBytes = maxReplayBytes;
    }

    /** True once the sink has lost continuity and the archive can no longer follow the live match. */
    public boolean isIncomplete() {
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
            StrategosConfig.Journal mode,
            MinecraftServer server,
            ReplayFiles files,
            MatchId id,
            int ringMinutes,
            boolean full,
            boolean persistent,
            boolean restoring,
            CompletableFuture<Void> predecessor) {
        return sink(mode, files, directory(server), id, ringMinutes, full, persistent, restoring, predecessor);
    }

    static JournalSink sink(
            StrategosConfig.Journal mode,
            ReplayFiles files,
            Path directory,
            MatchId id,
            int ringMinutes,
            boolean full,
            boolean persistent,
            boolean restoring,
            CompletableFuture<Void> predecessor) {
        int keep = Math.max(1, ringMinutes) * Journal.SEGMENT_TICKS;
        if (mode == StrategosConfig.Journal.OFF) return JournalSink.ring(Journal.SEGMENT_TICKS);
        if (mode == StrategosConfig.Journal.MEMORY && !full) return JournalSink.ring(keep);
        return new DiskJournal(
                directory,
                id,
                persistent,
                restoring,
                keep,
                full,
                MAX_REPLAY_BYTES,
                MAX_ARCHIVES,
                new JournalIoExecutor(),
                files,
                predecessor);
    }

    private static Path directory(MinecraftServer server) {
        return server.getWorldPath(LevelResource.ROOT).resolve("strategos").resolve("journals");
    }

    /** The selected archive path, or the canonical path before the worker has selected one. */
    public Path archivePath() {
        return file;
    }

    private void reserveFile() throws IOException {
        synchronized (files.lock()) {
            MatchId id = matchId;
            if (id != null) {
                Path canonical = ReplayFiles.canonicalFile(directory, id);
                Path saved = directory.resolve("match-" + id.value() + "-saved.strj");
                // The save identifies the match, but carries no archive path. The same numeric ID can
                // occur in older archives, so resume into an unused file from the restored snapshot.
                if (!restoring && persistent && files.occupied(canonical) && !files.occupied(saved)) {
                    file = saved;
                } else {
                    file = files.allocateFile(directory, id);
                }
            }
            if (!files.tryReserve(file)) throw new IOException("replay is already open: " + file);
            reserved = true;
        }
    }

    @Override
    public int keepTicks() {
        return keepTicks;
    }

    @Override
    public boolean writes() {
        return true;
    }

    private static final class Write {
        final long start;
        final long tick;
        final int checkpointEvery;
        final boolean closed;
        final byte[] bytes;
        final @Nullable Tail tail;

        Write(long start, long tick, int checkpointEvery, boolean closed, byte[] bytes, @Nullable Tail tail) {
            this.start = start;
            this.tick = tick;
            this.checkpointEvery = checkpointEvery;
            this.closed = closed;
            this.bytes = bytes;
            this.tail = tail;
        }
    }

    @Override
    public synchronized void publish(Publication publication) {
        if (closing != null || (full && incomplete) || publicationFailure != null) return;
        try {
            if (!full) {
                write(publication.lastTick(), publication.ring().get());
                return;
            }
            var tail = new Tail(
                    publication.records().get(),
                    publication.closed() ? publication.nextSnapshot().get() : new byte[0],
                    JournalFormat.end(publication.lastTick(), publication.stateHash()));
            enqueue(new Write(
                    publication.startTick(),
                    publication.lastTick(),
                    publication.checkpointEvery(),
                    publication.closed(),
                    new byte[0],
                    tail));
        } catch (RuntimeException e) {
            publicationFailure = e;
            scheduleDrain();
        }
    }

    @Override
    public synchronized void write(long tick, byte[] journal) {
        if (closing == null && (!full || !incomplete) && publicationFailure == null) {
            enqueue(new Write(0, tick, 0, false, journal.clone(), null));
        }
    }

    // An open segment can be replaced by its newer version. Completed segments must stay in order.
    private void enqueue(Write write) {
        Write last = pending.peekLast();
        if (last != null && !last.closed && last.start == write.start && (last.tail == null) == (write.tail == null)) {
            pending.removeLast();
        }
        if (pending.size() == MAX_PENDING) {
            publicationFailure = new IllegalStateException("replay writer fell behind completed segments");
        } else {
            pending.addLast(write);
        }
        scheduleDrain();
    }

    private void scheduleDrain() {
        if (drained.isDone()) {
            drained = new CompletableFuture<>();
            CompletableFuture<Void> completion = drained;
            io.execute(() -> drain(completion));
        }
    }

    private void drain(CompletableFuture<Void> completion) {
        try {
            while (true) {
                @Nullable Write write;
                @Nullable RuntimeException failure;
                synchronized (this) {
                    write = pending.pollFirst();
                    failure = publicationFailure;
                    if (write == null && failure == null) {
                        // Publish the idle state before a caller can enqueue another write.
                        completion.complete(null);
                        return;
                    }
                }
                if (write != null && !reserved) {
                    predecessor.join();
                    reserveFile();
                }
                synchronized (files.stripeFor(file)) {
                    if (write != null) {
                        Tail tail = write.tail;
                        if (tail == null) {
                            try {
                                writeRing(write.bytes);
                                // Each successful replacement publishes the entire current ring.
                                incomplete = false;
                            } catch (IOException failureWritingRing) {
                                if (full) throw failureWritingRing;
                                markIncomplete(failureWritingRing);
                            }
                        } else {
                            publishFull(write, tail);
                        }
                    } else if (failure != null) {
                        markIncomplete(failure);
                        return;
                    }
                }
                if (reserved) prune();
            }
        } catch (Throwable failure) {
            synchronized (files.stripeFor(file)) {
                markIncomplete(failure);
            }
            if (failure instanceof VirtualMachineError fatal) throw fatal;
        } finally {
            synchronized (this) {
                if (!completion.isDone()) {
                    pending.clear();
                    completion.complete(null);
                }
            }
        }
    }

    /** Waits for the current batch of publications to reach disk. */
    public void flush() {
        CompletableFuture<Void> completion;
        synchronized (this) {
            completion = drained;
        }
        completion.join();
    }

    /** Stops accepting publications and lets the worker finish without waiting on the server thread. */
    public synchronized CompletableFuture<Void> closeAsync() {
        CompletableFuture<Void> completion = closing;
        if (completion == null) {
            completion = io.runAsync(() -> {
                try {
                    predecessor.join();
                } finally {
                    if (reserved) {
                        files.release(file);
                        prune();
                    }
                }
            });
            closing = completion;
            io.close();
        }
        return completion;
    }

    @Override
    public void close() {
        closeAsync().join();
    }

    private void publishFull(Write write, Tail tail) throws IOException {
        long start = write.start;
        long tick = write.tick;
        if (initialized && start < nextStart) return;
        Path marker = pendingFile(file);
        if (initialized && start != nextStart) {
            throw new IOException("missing replay segment starting at " + nextStart);
        }
        long prefix;
        if (initialized) {
            prefix = prefixBytes;
            checkSize(prefix + tail.size(), maxReplayBytes);
            // The recovery boundary is durable before any byte at or after the prefix is overwritten.
            Files.createFile(marker);
            overwriteTail(file, prefix, tail);
        } else {
            repairInterruptedWrite(marker);
            prefix = initialize(write, tail);
        }
        if (write.closed) {
            // The last complete segment can be terminated without its successor's snapshot.
            var recovery = new Tail(new byte[0], new byte[0], tail.end());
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
        Files.deleteIfExists(marker);
    }

    private void markIncomplete(Throwable failure) {
        incomplete = true;
        Tail recovery = recoveryTail;
        if (initialized && recovery != null) {
            try {
                overwriteTail(file, prefixBytes, recovery);
                Files.deleteIfExists(pendingFile(file));
            } catch (IOException rollback) {
                LOG.warn("Cannot restore durable replay boundary for {}", file, rollback);
            }
        }
        LOG.warn("Replay archive {} is incomplete", file, failure);
    }

    private long initialize(Write write, Tail tail) throws IOException {
        Path temp = temporary();
        try {
            Files.createDirectories(file.toAbsolutePath().getParent());
            long prefix;
            try (var channel = FileChannel.open(
                    temp, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)) {
                OutputStream out = Channels.newOutputStream(channel);
                prefix = startPrefix(out, write.start, write.checkpointEvery);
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

        // Production writers reserve unused paths. An explicit path may resume an existing archive.
        Journal previous = JournalFormat.decode(readReplay(files, file)).journal();
        if (previous.legacyReplay()) {
            throw new IOException("a legacy replay requires a new archive for continued recording");
        }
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

    static Path recoveryFile(Path file) {
        return file.resolveSibling(file.getFileName() + ".recover");
    }

    static Path pendingFile(Path file) {
        return file.resolveSibling(file.getFileName() + ".pending");
    }

    private void repairInterruptedWrite(Path pending) throws IOException {
        if (Files.notExists(pending)) return;
        byte[] bytes = readReplay(files, file);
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
    public static byte[] readReplay(ReplayFiles files, Path file) throws IOException {
        synchronized (files.stripeFor(file)) {
            return readReplayLocked(file);
        }
    }

    private static byte[] readReplayLocked(Path file) throws IOException {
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

    private void writeRing(byte[] journal) throws IOException {
        Path temp = temporary();
        try {
            Files.createDirectories(directory);
            checkSize(journal.length, maxReplayBytes);
            try (FileChannel channel = FileChannel.open(
                    temp, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)) {
                writeFully(channel, journal);
                channel.force(true);
            }
            replace(temp);
        } catch (IOException e) {
            cleanTemporary(temp, e);
            throw e;
        }
    }

    private record Archive(Path path, FileTime modified) {}

    // Active archives may temporarily extend retention until their writers close.
    private void prune() {
        synchronized (files.pruningLock()) {
            Set<Path> active = files.activeSnapshot();
            try (var entries = Files.list(directory)) {
                var archives = new ArrayList<Archive>();
                for (Path path : entries.filter(
                                p -> ReplayFiles.isArchiveName(p.getFileName().toString()))
                        .toList()) {
                    if (Files.isRegularFile(path)) {
                        archives.add(new Archive(path, Files.getLastModifiedTime(path)));
                    }
                }
                archives.sort(Comparator.comparing(Archive::modified).thenComparing(Archive::path));
                int excess = archives.size() - maxArchives;
                for (Archive archive : archives) {
                    if (excess <= 0) break;
                    Path path = archive.path();
                    if (active.contains(path)) continue;
                    // Recheck reservations made since the snapshot and claim the path during deletion.
                    if (!files.tryReserve(path)) continue;
                    try {
                        synchronized (files.stripeFor(path)) {
                            if (Files.deleteIfExists(path)) {
                                excess--;
                                Files.deleteIfExists(pendingFile(path));
                                Files.deleteIfExists(recoveryFile(path));
                            }
                        }
                    } finally {
                        files.release(path);
                    }
                }
            } catch (IOException | RuntimeException e) {
                LOG.warn("Cannot prune replay archives in {}", directory, e);
            }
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
