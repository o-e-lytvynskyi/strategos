package dev.strategos.core.port;

import dev.strategos.core.shared.CoreApi;
import java.util.function.Supplier;

/** Sets live retention and publishes completed segments or save points to an optional disk sink. */
@CoreApi
public interface JournalSink {
    /** An hour of ticks: what the core keeps in memory by default. */
    int HOUR = 72_000;

    /** Memory only, the last hour ({@code journal = memory}, and every test). */
    JournalSink MEMORY = new JournalSink() {};

    /** Memory only, the last {@code ticks} (MATCH-04's ring, {@code journalRingMinutes}); whole segments of 1,200. */
    static JournalSink ring(int ticks) {
        return new JournalSink() {
            @Override
            public int keepTicks() {
                return ticks;
            }
        };
    }

    /** Ticks of journal the core keeps; whole segments of 1,200 ticks. */
    default int keepTicks() {
        return HOUR;
    }

    /** Whether {@link #write} wants the journal; the core encodes nothing for a sink that does not. */
    default boolean writes() {
        return false;
    }

    /** Encoders are evaluated synchronously, and only for the representation the sink needs. */
    record Publication(
            long startTick,
            long lastTick,
            int checkpointEvery,
            long stateHash,
            boolean closed,
            Supplier<byte[]> records,
            Supplier<byte[]> nextSnapshot,
            Supplier<byte[]> ring) {}

    default void publish(Publication publication) {
        if (writes()) {
            write(publication.lastTick(), publication.ring().get());
        }
    }

    /** The kept journal at {@code tick}, the end of a segment, in the binary journal format. */
    default void write(long tick, byte[] journal) {}
}
