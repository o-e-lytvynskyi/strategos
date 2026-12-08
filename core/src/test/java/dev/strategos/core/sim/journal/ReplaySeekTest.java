package dev.strategos.core.sim.journal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeout;

import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.port.JournalSink;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.MatchId;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.sim.CorePorts;
import dev.strategos.core.sim.MatchBounds;
import dev.strategos.core.sim.MatchConfig;
import dev.strategos.core.sim.MatchCore;
import dev.strategos.core.sim.MatchRules;
import dev.strategos.core.sim.TickInputs;
import dev.strategos.core.testkit.SimHarness;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

class ReplaySeekTest {
    @Test
    void checkpointsAndImplicitTicksMatchLinearReplayIncludingEmptyTail() {
        var templates = TemplateSet.builtin();
        var config = new MatchConfig(new MatchId(1), 9, new MatchBounds(32, 32, 0, 16, 1), 2, MatchRules.DEFAULTS);
        var core = MatchCore.create(config, templates, CorePorts.of(() -> 0L));
        var journalWriter = new JournalWriter(core.snapshot(), 10, 600, 60);
        List<Long> hashes = new ArrayList<>();
        hashes.add(core.stateHash());
        for (int tick = 1; tick <= 180; tick++) {
            TickInputs inputs = TickInputs.empty(tick);
            core.step(inputs);
            journalWriter.record(inputs);
            long hash = core.stateHash();
            hashes.add(hash);
            if (tick % 10 == 0) journalWriter.checkpoint(tick, hash);
            if (journalWriter.segmentDue()) journalWriter.startSegment(core.snapshot());
        }
        Journal journal = journalWriter.view();
        assertThat(journal.segments().getLast().startTick()).isEqualTo(journal.lastTick());
        assertThat(ReplayDriver.replay(journal, templates).matches()).isTrue();
        for (int tick = 0; tick <= 180; tick++) {
            SeekResult seek = ReplayDriver.seekToTick(journal, tick, templates);
            assertThat(seek.checkpointsMatched()).as("tick %s", tick).isTrue();
            assertThat(seek.stateHash()).as("tick %s", tick).isEqualTo(hashes.get(tick));
            assertThat(seek.tick()).isEqualTo(tick);
            assertThat(seek.snapshot().tick()).isEqualTo(tick);
            assertThat(seek.segmentIndex()).isEqualTo(tick / 60);
            assertThat(seek.stepsReplayed()).isEqualTo(tick % 60);
        }
    }

    @Test
    void refusesTicksOutsideTheRingAndReportsDivergenceIncludingAtBoundary() {
        var templates = TemplateSet.builtin();
        var h = SimHarness.builder()
                .journal(JournalSink.ring(2 * Journal.SEGMENT_TICKS))
                .build();
        h.runTicks(3 * Journal.SEGMENT_TICKS + 41);
        Journal ring = h.core().journal();
        assertThat(ring.startTick()).isPositive();
        assertThatThrownBy(() -> ReplayDriver.seekToTick(ring, ring.startTick() - 1, templates))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ReplayDriver.seekToTick(ring, ring.lastTick() + 1, templates))
                .isInstanceOf(IllegalArgumentException.class);

        List<Journal.Segment> segments = new ArrayList<>(ring.segments());
        Journal.Segment first = segments.getFirst();
        long corruptTick = first.lastTick();
        long[] hashes = first.checkpointHashes();
        long expected = hashes[hashes.length - 1] ^ 1;
        hashes[hashes.length - 1] = expected;
        segments.set(
                0,
                new Journal.Segment(
                        first.start(), first.lastTick(), first.nonEmptyTicks(), first.checkpointTicks(), hashes));
        SeekResult seek =
                ReplayDriver.seekToTick(new Journal(ring.checkpointEvery(), segments), corruptTick, templates);
        assertThat(seek.stepsReplayed()).isZero();
        assertThat(seek.checkpointsMatched()).isFalse();
        assertThat(seek.firstDivergentCheckpoint()).isEqualTo(corruptTick);
        assertThat(seek.expectedHash()).isEqualTo(expected);
        assertThat(seek.actualHash()).isEqualTo(expected ^ 1);

        Journal.Segment last = segments.getLast();
        long checkpoint = last.checkpointTicks()[0];
        long[] lastHashes = last.checkpointHashes();
        lastHashes[0] ^= 1;
        Journal corrupt = new Journal(
                ring.checkpointEvery(),
                List.of(new Journal.Segment(
                        last.start(), last.lastTick(), last.nonEmptyTicks(), last.checkpointTicks(), lastHashes)));
        assertThat(ReplayDriver.seekToTick(corrupt, checkpoint - 1, templates).checkpointsMatched())
                .isTrue();
        assertThat(ReplayDriver.seekToTick(corrupt, checkpoint, templates).firstDivergentCheckpoint())
                .isEqualTo(checkpoint);
    }

    @Test
    @Tag("replaySeekPerf")
    void seeksNearTheEndOfARecordedFiveMinuteMatchInUnderFiveSeconds() {
        var h = SimHarness.builder().size(64, 64).build();
        h.spawn(new FactionSlot(0), new Vec2d(8, 8), 8, 2);
        h.spawn(new FactionSlot(1), new Vec2d(50, 50), 8, 2);
        h.runTicks(6 * Journal.SEGMENT_TICKS - 3);
        Journal journal = h.core().journal();
        assertThat(journal.segments()).hasSize(6);
        var templates = TemplateSet.builtin();
        SeekResult seek = assertTimeout(
                Duration.ofSeconds(5), () -> ReplayDriver.seekToTick(journal, journal.lastTick(), templates));
        assertThat(seek.checkpointsMatched()).isTrue();
        assertThat(seek.stateHash()).isEqualTo(h.stateHash());
        assertThat(seek.stepsReplayed()).isLessThan(Journal.SEGMENT_TICKS);
        assertThat(ReplayDriver.replay(journal, templates).finalHash()).isEqualTo(seek.stateHash());
    }
}
