package dev.strategos.mod.server.persist;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.port.JobExecutor;
import dev.strategos.core.port.JournalSink;
import dev.strategos.core.port.MetricsSink;
import dev.strategos.core.protocol.WireException;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.MatchId;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.sim.CorePorts;
import dev.strategos.core.sim.MatchCore;
import dev.strategos.core.sim.TickInputs;
import dev.strategos.core.sim.journal.Journal;
import dev.strategos.core.sim.journal.JournalExport;
import dev.strategos.core.sim.journal.JournalFormat;
import dev.strategos.core.sim.journal.ReplayDriver;
import dev.strategos.core.testkit.SimHarness;
import dev.strategos.mod.StrategosConfig;
import dev.strategos.mod.server.jobs.JournalIoExecutor;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DiskJournalArchiveTest {
    @TempDir
    Path directory;

    private final List<DiskJournal> sinks = new ArrayList<>();
    private final ReplayFiles replayFiles = new ReplayFiles();

    @AfterEach
    void closeSinks() {
        sinks.forEach(DiskJournal::close);
    }

    private DiskJournal track(DiskJournal sink) {
        sinks.add(sink);
        return sink;
    }

    @Test
    void savesKeepTheWholeMatchAndReplaceTheOpenSegmentAcrossFlushesAndRestart() throws IOException {
        Path file = directory.resolve("match-1.strj");
        int minute = Journal.SEGMENT_TICKS;
        var sink = track(new DiskJournal(file, minute, true, replayFiles));
        var h = SimHarness.builder().journal(sink).build();
        h.spawn(new FactionSlot(0), new Vec2d(8, 8), 2, 2);
        h.runTicks(minute - 1);
        sink.flush();
        Journal atBoundary = read(file);
        assertThat(atBoundary.lastTick()).isEqualTo(minute);
        assertThat(atBoundary.segmentIndexForTick(minute)).isEqualTo(1);
        Path sameArchive = Files.createLink(directory.resolve("same-archive.strj"), file);
        h.runTicks(2 * minute + 45);
        sink.flush();
        assertThat(Files.isSameFile(file, sameArchive)).isTrue();
        assertThat(read(sameArchive).lastTick()).isEqualTo(3L * minute);
        assertThat(h.core().journal().startTick()).isEqualTo(3 * minute);

        h.core().flushJournal();
        sink.flush();
        byte[] once = Files.readAllBytes(file);
        h.core().flushJournal();
        sink.close();
        assertThat(Files.readAllBytes(file)).isEqualTo(once);

        var templates = TemplateSet.builtin();
        var saved = ReplayDriver.seekToTick(read(file), h.tick() - 20, templates);
        var resumedSink = track(new DiskJournal(file, minute, true, replayFiles));
        var resumed = MatchCore.restore(
                saved.snapshot(),
                templates,
                new CorePorts(MetricsSink.none(), () -> 0L, JobExecutor.inline(), resumedSink));
        for (int i = 0; i < 40; i++) {
            resumed.step(TickInputs.empty(resumed.queries().tick() + 1));
        }
        resumed.flushJournal();
        resumedSink.close();
        Journal archive = read(file);
        assertThat(archive.startTick()).isZero();
        assertThat(archive.lastTick()).isEqualTo(resumed.queries().tick());
        assertThat(archive.segments()).hasSize(5);
        for (int i = 0; i < archive.segments().size(); i++) {
            var segment = archive.segments().get(i);
            var seek = ReplayDriver.seekToTick(archive, segment.startTick(), templates);
            assertThat(seek.segmentIndex()).isEqualTo(i);
            assertThat(seek.stepsReplayed()).isZero();
            assertThat(seek.checkpointsMatched()).isTrue();
            assertThat(ReplayDriver.seekToTick(archive, segment.lastTick(), templates)
                            .checkpointsMatched())
                    .isTrue();
        }
        assertThat(ReplayDriver.replay(archive, templates).finalHash()).isEqualTo(resumed.stateHash());
        assertThat(file.resolveSibling(file.getFileName() + ".tmp")).doesNotExist();
    }

    @Test
    void recoversTheClosedSegmentsAfterAnInterruptedTailWrite() throws IOException {
        Path file = directory.resolve("torn.strj");
        int minute = Journal.SEGMENT_TICKS;
        var sink = track(new DiskJournal(file, minute, true, replayFiles));
        var h = SimHarness.builder().journal(sink).build();
        h.runTicks(2 * minute);
        long durableHash = h.stateHash();
        sink.flush();
        var archive = read(file);
        long prefix = JournalFormat.header(archive.checkpointEvery()).length;
        for (int i = 0; i < 2; i++) {
            prefix += JournalFormat.segmentRecords(archive.segments().get(i)).length;
        }
        h.runTicks(10);
        h.core().flushJournal();

        sink.close();
        Path pending = Files.createFile(directory.resolve("torn.strj.pending"));
        // Even a syntactically valid tail is uncommitted while the overwrite is in progress.
        assertThat(JournalFormat.decode(DiskJournal.readReplay(replayFiles, file))
                        .liveHash())
                .isEqualTo(durableHash);
        try (var channel = FileChannel.open(file, StandardOpenOption.WRITE)) {
            channel.position(prefix);
            channel.write(ByteBuffer.wrap(new byte[] {'S', (byte) 0x80}));
            channel.truncate(channel.position());
            channel.force(true);
        }
        assertThatThrownBy(() -> JournalFormat.decode(Files.readAllBytes(file))).isInstanceOf(WireException.class);
        var recovered = JournalFormat.decode(DiskJournal.readReplay(replayFiles, file));
        assertThat(recovered.journal().segments()).hasSize(2);
        assertThat(recovered.journal().lastTick()).isEqualTo(2L * minute);
        assertThat(recovered.liveHash()).isEqualTo(durableHash);
        var templates = TemplateSet.builtin();
        assertThat(ReplayDriver.replay(recovered.journal(), templates).finalHash())
                .isEqualTo(durableHash);
        var saved = ReplayDriver.seekToTick(recovered.journal(), 2L * minute, templates);
        var reopened = track(new DiskJournal(file, minute, true, replayFiles));
        var resumed = MatchCore.restore(
                saved.snapshot(),
                templates,
                new CorePorts(MetricsSink.none(), () -> 0L, JobExecutor.inline(), reopened));
        resumed.step(TickInputs.empty(2L * minute + 1));
        resumed.flushJournal();
        reopened.close();
        assertThat(reopened.isIncomplete()).isFalse();
        assertThat(pending).doesNotExist();
        var continued = read(file);
        assertThat(continued.startTick()).isZero();
        assertThat(continued.lastTick()).isEqualTo(2L * minute + 1);
        assertThat(ReplayDriver.replay(continued, templates).finalHash()).isEqualTo(resumed.stateHash());
    }

    @Test
    void rejectsATornArchiveWithoutADurableBoundary() throws IOException {
        Path file = directory.resolve("no-boundary.strj");
        Files.write(file, JournalFormat.header(1));
        assertThatThrownBy(() -> DiskJournal.readReplay(replayFiles, file)).isInstanceOf(WireException.class);
    }

    @Test
    void anOversizeSegmentMarksTheArchiveIncompleteAndKeepsTheLastClosedSegment() throws IOException {
        int limit = 1 << 20;
        assertIncompleteAfterFailure("limited.strj", limit, () -> new byte[limit]);
    }

    @Test
    void aPublicationErrorMarksTheArchiveIncompleteAndKeepsTheLastClosedSegment() throws IOException {
        assertIncompleteAfterFailure("failed.strj", DiskJournal.MAX_REPLAY_BYTES, () -> {
            throw new UncheckedIOException(new IOException("test publication failure"));
        });
    }

    private void assertIncompleteAfterFailure(String name, int limit, Supplier<byte[]> records) throws IOException {
        Path file = directory.resolve(name);
        int minute = Journal.SEGMENT_TICKS;
        var sink = track(new DiskJournal(file, minute, true, limit, replayFiles));
        var h = SimHarness.builder().journal(sink).build();
        h.runTicks(minute);
        long boundaryHash = h.stateHash();
        sink.flush();
        assertThat(sink.isIncomplete()).isFalse();
        h.runTicks(10);
        h.core().flushJournal();
        sink.flush();
        assertThat(read(file).lastTick()).isEqualTo(h.tick());

        sink.publish(new JournalSink.Publication(
                minute, 2L * minute, 1, h.stateHash(), true, records, () -> new byte[0], () -> new byte[0]));
        sink.flush();
        assertThat(sink.isIncomplete()).isTrue();
        var archive = read(file);
        assertThat(archive.lastTick()).isEqualTo(minute);
        assertThat(archive.segments()).hasSize(1);
        assertThat(ReplayDriver.replay(archive, TemplateSet.builtin()).finalHash())
                .isEqualTo(boundaryHash);
        byte[] truncated = Files.readAllBytes(file);
        h.runTicks(2 * minute);
        h.core().flushJournal();
        sink.close();
        assertThat(Files.readAllBytes(file)).isEqualTo(truncated);
    }

    @Test
    void diskRingWithoutFullRetentionStillWritesOnlyTheKeptJournal() throws IOException {
        Path file = directory.resolve("ring.strj");
        var sink = track(new DiskJournal(file, Journal.SEGMENT_TICKS, false, replayFiles));
        var h = SimHarness.builder().journal(sink).build();
        h.runTicks(2 * Journal.SEGMENT_TICKS + 1);
        h.core().flushJournal();
        sink.close();
        assertThat(read(file).startTick())
                .isEqualTo(h.core().journal().startTick())
                .isPositive();
    }

    @Test
    void publishesOffTheCallingThreadAndFlushesTheLatestArchive() throws IOException {
        Path file = directory.resolve("async.strj");
        var worker = new JournalIoExecutor();
        var release = new CompletableFuture<Void>();
        worker.execute(() -> release.join());
        var sink = track(new DiskJournal(
                file, Journal.SEGMENT_TICKS, true, DiskJournal.MAX_REPLAY_BYTES, 10, worker, replayFiles));
        SimHarness h;
        try {
            h = SimHarness.builder().journal(sink).build();
            for (int i = 0; i < 20; i++) {
                h.step();
                h.core().flushJournal();
            }
            assertThat(file).doesNotExist();
        } finally {
            release.complete(null);
        }
        sink.flush();
        byte[] flushed = DiskJournal.readReplay(replayFiles, file);
        byte[] expected = JournalFormat.encode(new JournalExport(h.core().journal(), h.tick(), h.stateHash()));
        assertThat(flushed).isEqualTo(expected);
        h.core().flushJournal();
        sink.close();
        assertThat(DiskJournal.readReplay(replayFiles, file)).isEqualTo(flushed);
    }

    @Test
    void aWorkerErrorCompletesFlushAndClose() throws Exception {
        var predecessor = new CompletableFuture<Void>() {
            private boolean first = true;

            @Override
            public Void join() {
                if (first) {
                    first = false;
                    throw new AssertionError("test replay worker failure");
                }
                return super.join();
            }
        };
        predecessor.complete(null);
        var sink = (DiskJournal) DiskJournal.sink(
                StrategosConfig.Journal.DISK,
                replayFiles,
                directory,
                new MatchId(1),
                1,
                false,
                false,
                false,
                predecessor);
        try {
            sink.write(1, new byte[] {1});
            CompletableFuture.runAsync(sink::flush).get(10, TimeUnit.SECONDS);
            assertThat(sink.isIncomplete()).isTrue();
        } finally {
            sink.closeAsync().get(10, TimeUnit.SECONDS);
        }
    }

    @Test
    void aTransientRingFailureRemainsVisibleButTheNextPublicationReplacesTheArchive() throws IOException {
        Path file = directory.resolve("match-1.strj");
        Path temp = Files.createDirectory(directory.resolve("match-1.strj.tmp"));
        Files.createFile(temp.resolve("blocks-the-write"));
        var sink = track(new DiskJournal(file, Journal.SEGMENT_TICKS, false, replayFiles));
        var h = SimHarness.builder().journal(sink).build();
        h.runTicks(1);
        h.core().flushJournal();
        sink.flush();
        assertThat(sink.isIncomplete()).isTrue();
        assertThat(file).doesNotExist();

        Files.delete(temp.resolve("blocks-the-write"));
        Files.delete(temp);
        h.runTicks(1);
        h.core().flushJournal();
        sink.flush();
        assertThat(read(file).lastTick()).isEqualTo(2);
        assertThat(sink.isIncomplete()).isTrue();
    }

    @Test
    void prunesRecorderArchivesToTheCapAndPreservesManualExports() throws IOException {
        Path owner = Files.writeString(directory.resolve("owner-export.strj"), "owner replay");
        Path tournament = Files.writeString(directory.resolve("tourney_final.strj"), "tournament replay");
        Files.setLastModifiedTime(owner, FileTime.fromMillis(1_000));
        Files.setLastModifiedTime(tournament, FileTime.fromMillis(2_000));
        var archives = new ArrayList<Path>();
        for (int i = 1; i <= DiskJournal.MAX_ARCHIVES + 2; i++) {
            Path file = directory.resolve("match-" + i + ".strj");
            archive(file, i, DiskJournal.MAX_ARCHIVES);
            Files.setLastModifiedTime(file, FileTime.fromMillis(3_000L + i * 1_000L));
            archives.add(file);
        }

        var expected = new ArrayList<>(archives.subList(2, archives.size()));
        expected.add(owner);
        expected.add(tournament);
        try (var entries = Files.list(directory)) {
            assertThat(entries.filter(path -> path.getFileName().toString().endsWith(".strj"))
                            .toList())
                    .containsExactlyInAnyOrderElementsOf(expected);
        }
        assertThat(Files.readString(owner)).isEqualTo("owner replay");
        assertThat(Files.readString(tournament)).isEqualTo("tournament replay");
    }

    @Test
    void recognizesOnlyRecorderArchiveNames() {
        assertThat(List.of("match-1.strj", "match-1-2.strj", "match-1-saved.strj", "match-1-2-saved.strj"))
                .allMatch(ReplayFiles::isArchiveName);
        assertThat(List.of(
                        "owner-export.strj",
                        "tourney_final.strj",
                        "match-1",
                        "match-1.strj.recover",
                        "match-1-2-3.strj",
                        "match-final.strj",
                        "match-1-saved-2.strj",
                        "match-1Xstrj"))
                .noneMatch(ReplayFiles::isArchiveName);
    }

    @Test
    void keepsOnlyTheNewestArchivesAndRemovesTheirOldRecoveryFiles() throws IOException {
        Path oldest = directory.resolve("match-1.strj");
        Path middle = directory.resolve("match-2.strj");
        Path newest = directory.resolve("match-3.strj");
        archive(oldest, 1, 2);
        Files.setLastModifiedTime(oldest, FileTime.fromMillis(1_000));
        archive(middle, 2, 2);
        Files.setLastModifiedTime(middle, FileTime.fromMillis(2_000));
        archive(newest, 3, 2);

        assertThat(oldest).doesNotExist();
        assertThat(directory.resolve("match-1.strj.recover")).doesNotExist();
        assertThat(JournalFormat.decode(DiskJournal.readReplay(replayFiles, middle))
                        .journal()
                        .lastTick())
                .isEqualTo(2);
        assertThat(JournalFormat.decode(DiskJournal.readReplay(replayFiles, newest))
                        .journal()
                        .lastTick())
                .isEqualTo(3);
    }

    @Test
    void prunesTheOldestInactiveArchiveWhenTheOldestArchiveIsStillOpen() throws IOException {
        Path active = directory.resolve("match-1.strj");
        Path middle = directory.resolve("match-2.strj");
        Path newest = directory.resolve("match-3.strj");
        var sink = track(
                new DiskJournal(active, Journal.SEGMENT_TICKS, true, DiskJournal.MAX_REPLAY_BYTES, 2, replayFiles));
        var h = SimHarness.builder().journal(sink).build();
        h.step();
        h.core().flushJournal();
        sink.flush();
        Files.setLastModifiedTime(active, FileTime.fromMillis(1_000));
        archive(middle, 2, 2);
        Files.setLastModifiedTime(middle, FileTime.fromMillis(2_000));

        archive(newest, 3, 2);

        assertThat(active).exists();
        assertThat(middle).doesNotExist();
        assertThat(directory.resolve("match-2.strj.recover")).doesNotExist();
        assertThat(newest).exists();
    }

    @Test
    void restoringANumberedPersistentMatchLeavesAllPreviousArchivesIntact() throws IOException {
        var id = new MatchId(1);
        Path canonical = directory.resolve("match-1.strj");
        Path saved = directory.resolve("match-1-saved.strj");
        Path numbered = directory.resolve("match-1-1.strj");
        archive(canonical, 1, DiskJournal.MAX_ARCHIVES);
        archive(saved, 2, DiskJournal.MAX_ARCHIVES);

        var initial = track((DiskJournal) DiskJournal.sink(
                StrategosConfig.Journal.DISK,
                replayFiles,
                directory,
                id,
                1,
                false,
                true,
                false,
                CompletableFuture.completedFuture(null)));
        var h = SimHarness.builder().journal(initial).build();
        h.runTicks(3);
        h.core().flushJournal();
        initial.close();
        byte[] canonicalBefore = Files.readAllBytes(canonical);
        byte[] savedBefore = Files.readAllBytes(saved);
        byte[] numberedBefore = Files.readAllBytes(numbered);

        var resumedSink = track((DiskJournal) DiskJournal.sink(
                StrategosConfig.Journal.DISK,
                replayFiles,
                directory,
                id,
                1,
                false,
                true,
                true,
                CompletableFuture.completedFuture(null)));
        var resumed = MatchCore.restore(
                h.core().snapshot(),
                TemplateSet.builtin(),
                new CorePorts(MetricsSink.none(), () -> 0L, JobExecutor.inline(), resumedSink));
        resumed.step(TickInputs.empty(4));
        resumed.flushJournal();
        resumedSink.close();

        assertThat(Files.readAllBytes(canonical)).isEqualTo(canonicalBefore);
        assertThat(Files.readAllBytes(saved)).isEqualTo(savedBefore);
        assertThat(Files.readAllBytes(numbered)).isEqualTo(numberedBefore);
        var restored = read(directory.resolve("match-1-2.strj"));
        assertThat(restored.startTick()).isEqualTo(3);
        assertThat(restored.lastTick()).isEqualTo(4);
    }

    @Test
    void preservesTheLegacyArchiveWhenAskedToAppendCurrentRecords() throws IOException {
        Path file = directory.resolve("legacy.strj");
        var h = SimHarness.builder().build();
        h.runTicks(3);
        byte[] legacy = JournalFormat.encode(new JournalExport(h.core().journal(), h.tick(), h.stateHash()));
        ByteBuffer.wrap(legacy).putShort(Integer.BYTES, (short) 2);
        Files.write(file, legacy);

        var sink = track(new DiskJournal(file, Journal.SEGMENT_TICKS, true, replayFiles));
        var resumed = MatchCore.restore(
                h.core().snapshot(),
                TemplateSet.builtin(),
                new CorePorts(MetricsSink.none(), () -> 0L, JobExecutor.inline(), sink));
        resumed.step(TickInputs.empty(4));
        resumed.flushJournal();
        sink.close();

        assertThat(sink.isIncomplete()).isTrue();
        assertThat(Files.readAllBytes(file)).isEqualTo(legacy);
    }

    @Test
    void allocatingMatchOneAgainPreservesBothArchives() throws IOException {
        var id = new MatchId(1);
        Path first = replayFiles.allocateFile(directory, id);
        assertThat(first.getFileName().toString()).isEqualTo("match-1.strj");
        archive(first, 1, DiskJournal.MAX_ARCHIVES);
        byte[] original = DiskJournal.readReplay(replayFiles, first);

        Path second = replayFiles.allocateFile(directory, id);
        assertThat(second).isNotEqualTo(first);
        archive(second, 2, DiskJournal.MAX_ARCHIVES);

        assertThat(DiskJournal.readReplay(replayFiles, first)).isEqualTo(original);
        assertThat(JournalFormat.decode(original).journal().lastTick()).isEqualTo(1);
        assertThat(JournalFormat.decode(DiskJournal.readReplay(replayFiles, second))
                        .journal()
                        .lastTick())
                .isEqualTo(2);
    }

    private void archive(Path file, int ticks, int limit) {
        try (var sink =
                new DiskJournal(file, Journal.SEGMENT_TICKS, true, DiskJournal.MAX_REPLAY_BYTES, limit, replayFiles)) {
            var h = SimHarness.builder().journal(sink).build();
            h.runTicks(ticks);
            h.core().flushJournal();
        }
    }

    private static Journal read(Path file) throws IOException {
        return JournalFormat.decode(Files.readAllBytes(file)).journal();
    }
}
