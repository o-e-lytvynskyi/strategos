package dev.strategos.mod.server.persist;

import dev.strategos.core.shared.MatchId;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * One server's replay-archive state: the paths its writers have reserved, the locks that guard allocation and
 * pruning, and the stripe locks that keep a reader from racing a writer on the same file. An instance, owned by
 * {@code StrategosServer} (rule B8), so an integrated server restart in the same JVM starts from an empty registry
 * instead of inheriting the previous world's reservations.
 */
public final class ReplayFiles {
    private static final Pattern ARCHIVE_NAME = Pattern.compile("match-[0-9]+(-[0-9]+)?(-saved)?\\.strj");
    private static final int STRIPES = 32;

    private final Object lock = new Object();
    private final Object pruningLock = new Object();
    private final Set<Path> active = new HashSet<>();
    private final Object[] stripes = new Object[STRIPES];

    public ReplayFiles() {
        Arrays.setAll(stripes, index -> new Object());
    }

    /** Recognizes a file name reserved for automatic recording. */
    public static boolean isArchiveName(String name) {
        return ARCHIVE_NAME.matcher(name).matches();
    }

    /** Guards reservation and allocation as one step; held across {@link #allocateFile} by the reserving writer. */
    Object lock() {
        return lock;
    }

    /** Serializes archive pruning across this server's writers. */
    Object pruningLock() {
        return pruningLock;
    }

    /** The stripe a reader or writer of {@code file} synchronizes on. */
    Object stripeFor(Path file) {
        Path normalized = file.toAbsolutePath().normalize();
        return stripes[Math.floorMod(normalized.hashCode(), stripes.length)];
    }

    boolean isActive(Path file) {
        synchronized (lock) {
            return active.contains(file);
        }
    }

    /** Reserves {@code file} for a writer; false when another writer of this server already holds it. */
    boolean tryReserve(Path file) {
        synchronized (lock) {
            return active.add(file);
        }
    }

    void release(Path file) {
        synchronized (lock) {
            active.remove(file);
        }
    }

    Set<Path> activeSnapshot() {
        synchronized (lock) {
            return Set.copyOf(active);
        }
    }

    boolean occupied(Path path) {
        return Files.exists(path)
                || Files.exists(DiskJournal.pendingFile(path))
                || Files.exists(DiskJournal.recoveryFile(path))
                || isActive(path.toAbsolutePath().normalize());
    }

    /** Selects an unused path for a fresh match. The writer reserves its actual path on the worker. */
    Path allocateFile(Path dir, MatchId id) {
        synchronized (lock) {
            Path candidate = canonicalFile(dir, id);
            for (int sequence = 1; occupied(candidate); sequence++) {
                candidate = dir.resolve("match-" + id.value() + "-" + sequence + ".strj");
            }
            return candidate;
        }
    }

    static Path canonicalFile(Path dir, MatchId id) {
        return dir.resolve("match-" + id.value() + ".strj");
    }
}
