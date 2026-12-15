package dev.strategos.mod.server.persist;

import dev.strategos.core.shared.MatchId;
import dev.strategos.mod.StrategosConfig;
import java.io.IOException;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;

public final class DiskJournalFixture {
    private DiskJournalFixture() {}

    public static DiskJournal failingClose(Path directory, MatchId id) {
        return (DiskJournal) DiskJournal.sink(
                StrategosConfig.Journal.DISK,
                new ReplayFiles(),
                directory,
                id,
                1,
                false,
                true,
                false,
                CompletableFuture.failedFuture(new IOException("previous archive failed")));
    }

    public static DiskJournal open(Path path) {
        return new DiskJournal(path, 1200, false, new ReplayFiles());
    }
}
