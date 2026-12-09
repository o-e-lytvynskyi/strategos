package dev.strategos.mod.server.persist;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.port.JobExecutor;
import dev.strategos.core.port.JournalSink;
import dev.strategos.core.port.MetricsSink;
import dev.strategos.core.protocol.WireException;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.sim.CorePorts;
import dev.strategos.core.sim.MatchCore;
import dev.strategos.core.sim.TickInputs;
import dev.strategos.core.sim.journal.Journal;
import dev.strategos.core.sim.journal.JournalFormat;
import dev.strategos.core.sim.journal.ReplayDriver;
import dev.strategos.core.testkit.SimHarness;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DiskJournalArchiveTest {
    @TempDir
    Path directory;

    @Test
    void savesKeepTheWholeMatchAndReplaceTheOpenSegmentAcrossFlushesAndRestart() throws IOException {
        Path file = directory.resolve("match-1.strj");
        int minute = Journal.SEGMENT_TICKS;
        var h = SimHarness.builder()
                .journal(new DiskJournal(file, minute, true))
                .build();
        h.spawn(new FactionSlot(0), new Vec2d(8, 8), 2, 2);
        h.runTicks(minute - 1);
        Journal atBoundary = read(file);
        assertThat(atBoundary.lastTick()).isEqualTo(minute);
        assertThat(atBoundary.segmentIndexForTick(minute)).isEqualTo(1);
        Path sameArchive = Files.createLink(directory.resolve("same-archive.strj"), file);
        h.runTicks(2 * minute + 45);
        assertThat(Files.isSameFile(file, sameArchive)).isTrue();
        assertThat(read(sameArchive).lastTick()).isEqualTo(3L * minute);
        assertThat(h.core().journal().startTick()).isEqualTo(3 * minute);

        h.core().flushJournal();
        byte[] once = Files.readAllBytes(file);
        h.core().flushJournal();
        assertThat(Files.readAllBytes(file)).isEqualTo(once);

        var templates = TemplateSet.builtin();
        var saved = ReplayDriver.seekToTick(read(file), h.tick() - 20, templates);
        var resumed = MatchCore.restore(
                saved.snapshot(),
                templates,
                new CorePorts(MetricsSink.none(), () -> 0L, JobExecutor.inline(), new DiskJournal(file, minute, true)));
        for (int i = 0; i < 40; i++) {
            resumed.step(TickInputs.empty(resumed.queries().tick() + 1));
        }
        resumed.flushJournal();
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
        var h = SimHarness.builder()
                .journal(new DiskJournal(file, minute, true))
                .build();
        h.runTicks(2 * minute);
        long durableHash = h.stateHash();
        var archive = read(file);
        long prefix = JournalFormat.header(archive.checkpointEvery()).length;
        for (int i = 0; i < 2; i++) {
            prefix += JournalFormat.segmentRecords(archive.segments().get(i)).length;
        }
        h.runTicks(10);
        h.core().flushJournal();

        Path pending = Files.createFile(directory.resolve("torn.strj.pending"));
        // Even a syntactically valid tail is uncommitted while the overwrite is in progress.
        assertThat(JournalFormat.decode(DiskJournal.readReplay(file)).liveHash())
                .isEqualTo(durableHash);
        try (var channel = FileChannel.open(file, StandardOpenOption.WRITE)) {
            channel.position(prefix);
            channel.write(ByteBuffer.wrap(new byte[] {'S', (byte) 0x80}));
            channel.truncate(channel.position());
            channel.force(true);
        }
        assertThatThrownBy(() -> JournalFormat.decode(Files.readAllBytes(file))).isInstanceOf(WireException.class);
        var recovered = JournalFormat.decode(DiskJournal.readReplay(file));
        assertThat(recovered.journal().segments()).hasSize(2);
        assertThat(recovered.journal().lastTick()).isEqualTo(2L * minute);
        assertThat(recovered.liveHash()).isEqualTo(durableHash);
        var templates = TemplateSet.builtin();
        assertThat(ReplayDriver.replay(recovered.journal(), templates).finalHash())
                .isEqualTo(durableHash);
        var saved = ReplayDriver.seekToTick(recovered.journal(), 2L * minute, templates);
        var reopened = new DiskJournal(file, minute, true);
        var resumed = MatchCore.restore(
                saved.snapshot(),
                templates,
                new CorePorts(MetricsSink.none(), () -> 0L, JobExecutor.inline(), reopened));
        resumed.step(TickInputs.empty(2L * minute + 1));
        resumed.flushJournal();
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
        assertThatThrownBy(() -> DiskJournal.readReplay(file)).isInstanceOf(WireException.class);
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
        var sink = new DiskJournal(file, minute, true, limit);
        var h = SimHarness.builder().journal(sink).build();
        h.runTicks(minute);
        long boundaryHash = h.stateHash();
        assertThat(sink.isIncomplete()).isFalse();
        h.runTicks(10);
        h.core().flushJournal();
        assertThat(read(file).lastTick()).isEqualTo(h.tick());

        sink.publish(new JournalSink.Publication(
                minute, 2L * minute, 1, h.stateHash(), true, records, () -> new byte[0], () -> new byte[0]));
        assertThat(sink.isIncomplete()).isTrue();
        var archive = read(file);
        assertThat(archive.lastTick()).isEqualTo(minute);
        assertThat(archive.segments()).hasSize(1);
        assertThat(ReplayDriver.replay(archive, TemplateSet.builtin()).finalHash())
                .isEqualTo(boundaryHash);
        byte[] truncated = Files.readAllBytes(file);
        h.runTicks(2 * minute);
        h.core().flushJournal();
        assertThat(Files.readAllBytes(file)).isEqualTo(truncated);
    }

    @Test
    void diskRingWithoutFullRetentionStillWritesOnlyTheKeptJournal() throws IOException {
        Path file = directory.resolve("ring.strj");
        var h = SimHarness.builder()
                .journal(new DiskJournal(file, Journal.SEGMENT_TICKS, false))
                .build();
        h.runTicks(2 * Journal.SEGMENT_TICKS + 1);
        h.core().flushJournal();
        assertThat(read(file).startTick())
                .isEqualTo(h.core().journal().startTick())
                .isPositive();
    }

    private static Journal read(Path file) throws IOException {
        return JournalFormat.decode(Files.readAllBytes(file)).journal();
    }
}
