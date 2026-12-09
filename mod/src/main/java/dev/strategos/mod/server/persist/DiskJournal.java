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
import java.nio.file.attribute.FileTime;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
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
    private static final Object ARCHIVES = new Object();
    private static final Object PRUNING = new Object();
    private static final Set<Path> ACTIVE_FILES = new HashSet<>();
    private static final Object[] FILE_LOCKS = new Object[32];

    static {
        Arrays.setAll(FILE_LOCKS, index -> new Object());
    }

    private final Path directory;
    private final @Nullable MatchId matchId;
    private final boolean persistent;
    private final boolean restoring;
    private final int maxArchives;
    private final ArrayDeque<Write> pending = new ArrayDeque<>();
    private final ExecutorService io;
    private final CompletableFuture<Void> predecessor;

    private CompletableFuture<Void> drained = CompletableFuture.completedFuture(null);
    private @Nullable CompletableFuture<Void> closing;
    private @Nullable RuntimeException publicationFailure;
    // The worker alone accesses the selected path and replay prefix state.
    private Path file;
    private boolean reserved;
    private final int keepTicks;
    private final boolean full;
    private boolean initialized;
    private final int maxReplayBytes;
    private volatile boolean incomplete;
    private @Nullable Tail recoveryTail;
    private long prefixBytes;
    private long nextStart;

    DiskJournal(Path file, int keepTicks, boolean full) {
        this(file, keepTicks, full, MAX_REPLAY_BYTES);
    }

    DiskJournal(Path file, int keepTicks, boolean full, int maxReplayBytes) {
        this(file, keepTicks, full, maxReplayBytes, MAX_ARCHIVES);
    }

    DiskJournal(Path file, int keepTicks, boolean full, int maxReplayBytes, int maxArchives) {
        this(file, keepTicks, full, maxReplayBytes, maxArchives, journalWorker());
    }

    DiskJournal(Path file, int keepTicks, boolean full, int maxReplayBytes, int maxArchives, ExecutorService io) {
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
            ExecutorService io,
            CompletableFuture<Void> predecessor) {
        this.io = io;
        this.predecessor = predecessor;
        this.file = path.toAbsolutePath().normalize();
        this.directory = matchId == null ? Objects.requireNonNull(file.getParent()) : file;
        this.matchId = matchId;
        this.persistent = persistent;
        this.restoring = restoring;
        this.maxArchives = maxArchives;
        this.keepTicks = keepTicks;
        this.full = full;
        this.maxReplayBytes = maxReplayBytes;
    }

    private static ExecutorService journalWorker() {
        return Executors.newSingleThreadExecutor(task -> {
            Thread thread = new Thread(task, "strategos-journal");
            thread.setDaemon(true);
            return thread;
        });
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
            MatchId id,
            int ringMinutes,
            boolean full,
            boolean persistent,
            boolean restoring,
            CompletableFuture<Void> predecessor) {
        return sink(mode, directory(server), id, ringMinutes, full, persistent, restoring, predecessor);
    }

    static JournalSink sink(
            StrategosConfig.Journal mode,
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
                journalWorker(),
                predecessor);
    }

    private static Path directory(MinecraftServer server) {
        return server.getWorldPath(LevelResource.ROOT).resolve("strategos").resolve("journals");
    }

    /** Selects an unused path for a fresh match. The writer reserves its actual path on the worker. */
    public static Path file(MinecraftServer server, MatchId id) {
        return allocateFile(directory(server), id);
    }

    static Path allocateFile(Path dir, MatchId id) {
        synchronized (ARCHIVES) {
            Path candidate = canonicalFile(dir, id);
            for (int sequence = 1; occupied(candidate); sequence++) {
                candidate = dir.resolve("match-" + id.value() + "-" + sequence + ".strj");
            }
            return candidate;
        }
    }

    private static Path canonicalFile(Path dir, MatchId id) {
        return dir.resolve("match-" + id.value() + ".strj");
    }

    private static boolean occupied(Path path) {
        return Files.exists(path)
                || Files.exists(pendingFile(path))
                || Files.exists(recoveryFile(path))
                || ACTIVE_FILES.contains(path.toAbsolutePath().normalize());
    }

    private void reserveFile() throws IOException {
        synchronized (ARCHIVES) {
            MatchId id = matchId;
            if (id != null) {
                Path canonical = canonicalFile(directory, id);
                Path saved = directory.resolve("match-" + id.value() + "-saved.strj");
                // The save identifies the match, but carries no archive path. The same numeric ID can
                // occur in older archives, so resume into an unused file from the restored snapshot.
                if (!restoring && persistent && occupied(canonical) && !occupied(saved)) {
                    file = saved;
                } else {
                    file = allocateFile(directory, id);
                }
            }
            if (!ACTIVE_FILES.add(file)) throw new IOException("replay is already open: " + file);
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
        if (closing != null || incomplete || publicationFailure != null) return;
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
        if (closing == null && !incomplete && publicationFailure == null) {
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
        while (true) {
            @Nullable Write write;
            @Nullable RuntimeException failure;
            synchronized (this) {
                write = pending.pollFirst();
                failure = publicationFailure;
                if (write == null && (failure == null || incomplete)) {
                    completion.complete(null);
                    return;
                }
            }
            if (incomplete) continue;
            try {
                if (write != null && !reserved) {
                    predecessor.join();
                    reserveFile();
                }
                synchronized (fileLock(file)) {
                    if (write == null) {
                        markIncomplete(failure);
                    } else {
                        Tail tail = write.tail;
                        if (tail == null) {
                            writeRing(write.tick, write.bytes);
                        } else {
                            publishFull(write, tail);
                        }
                    }
                }
                if (reserved) prune();
            } catch (IOException | RuntimeException e) {
                LOG.warn("Cannot write replay {}", file, e);
                incomplete = true;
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
            completion = CompletableFuture.runAsync(
                    () -> {
                        predecessor.join();
                        if (reserved) {
                            synchronized (ARCHIVES) {
                                ACTIVE_FILES.remove(file);
                            }
                            prune();
                        }
                    },
                    io);
            closing = completion;
            io.shutdown();
        }
        return completion;
    }

    @Override
    public void close() {
        closeAsync().join();
    }

    private void publishFull(Write write, Tail tail) {
        long start = write.start;
        long tick = write.tick;
        if (initialized && start < nextStart) return;
        Path marker = pendingFile(file);
        try {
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
        } catch (IOException | RuntimeException e) {
            markIncomplete(e);
        }
    }

    private void markIncomplete(@Nullable Exception failure) {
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

        Journal previous = JournalFormat.decode(readReplay(file)).journal();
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
    public static byte[] readReplay(Path file) throws IOException {
        synchronized (fileLock(file)) {
            return readReplayLocked(file);
        }
    }

    private static Object fileLock(Path file) {
        return FILE_LOCKS[Math.floorMod(file.toAbsolutePath().normalize().hashCode(), FILE_LOCKS.length)];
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

    private void writeRing(long tick, byte[] journal) {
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
            LOG.warn("Cannot write replay {} at tick {}", file, tick, e);
        }
    }

    private record Archive(Path path, FileTime modified) {}

    // Active archives may temporarily extend retention until their writers close.
    private void prune() {
        synchronized (PRUNING) {
            Set<Path> active;
            synchronized (ARCHIVES) {
                active = Set.copyOf(ACTIVE_FILES);
            }
            try (var files = Files.list(directory)) {
                var archives = new ArrayList<Archive>();
                for (Path path : files.filter(p -> p.getFileName().toString().endsWith(".strj"))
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
                    synchronized (ARCHIVES) {
                        if (!ACTIVE_FILES.add(path)) continue;
                    }
                    try {
                        synchronized (fileLock(path)) {
                            if (Files.deleteIfExists(path)) {
                                excess--;
                                Files.deleteIfExists(pendingFile(path));
                                Files.deleteIfExists(recoveryFile(path));
                            }
                        }
                    } finally {
                        synchronized (ARCHIVES) {
                            ACTIVE_FILES.remove(path);
                        }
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
