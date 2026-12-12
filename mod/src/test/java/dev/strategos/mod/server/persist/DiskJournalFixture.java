package dev.strategos.mod.server.persist;

import java.nio.file.Path;

public final class DiskJournalFixture {
    private DiskJournalFixture() {}

    public static DiskJournal open(Path path) {
        return new DiskJournal(path, 1200, false, new ReplayFiles());
    }
}
