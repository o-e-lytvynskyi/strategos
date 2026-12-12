package dev.strategos.core.sim.journal;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.port.JournalSink;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.testkit.SimHarness;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class JournalArchiveTest {
    @Test
    void streamsClosedSegmentsAndCurrentTailWhileTheCoreDropsOldSnapshots() {
        var archive = new ByteArrayOutputStream();
        List<Long> closedStarts = new ArrayList<>();
        JournalSink sink = new JournalSink() {
            @Override
            public int keepTicks() {
                return Journal.SEGMENT_TICKS;
            }

            @Override
            public boolean writes() {
                return true;
            }

            @Override
            public void publish(Publication publication) {
                if (archive.size() == 0) archive.writeBytes(JournalFormat.header(publication.checkpointEvery()));
                archive.writeBytes(publication.records().get());
                if (publication.closed()) {
                    closedStarts.add(publication.startTick());
                } else {
                    archive.writeBytes(JournalFormat.end(publication.lastTick(), publication.stateHash()));
                }
            }
        };
        var h = SimHarness.builder().journal(sink).build();
        h.spawn(new FactionSlot(0), new Vec2d(6, 6), 5, 2);
        h.runTicks(3 * Journal.SEGMENT_TICKS + 8);
        h.core().flushJournal();
        assertThat(h.core().journal().startTick()).isEqualTo(3 * Journal.SEGMENT_TICKS);
        assertThat(closedStarts).containsExactly(0L, 1200L, 2400L);

        JournalExport export = JournalFormat.decode(archive.toByteArray());
        assertThat(export.journal().segments()).hasSize(4);
        assertThat(export.liveHash()).isEqualTo(h.stateHash());
        assertThat(ReplayDriver.replay(export.journal(), TemplateSet.builtin()).matches())
                .isTrue();
        for (Journal.Segment segment : export.journal().segments()) {
            assertThat(ReplayDriver.seekToTick(export.journal(), segment.lastTick(), TemplateSet.builtin())
                            .checkpointsMatched())
                    .isTrue();
        }
    }
}
