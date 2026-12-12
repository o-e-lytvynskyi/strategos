package dev.strategos.core.sim.journal;

import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.port.JobExecutor;
import dev.strategos.core.port.JournalSink;
import dev.strategos.core.port.MetricsSink;
import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.sim.ContentSwap;
import dev.strategos.core.sim.CorePorts;
import dev.strategos.core.sim.MatchCore;
import dev.strategos.core.sim.MatchSnapshot;
import dev.strategos.core.sim.TickInputs;
import dev.strategos.core.sim.civ.RuleCatalogue;
import java.util.List;

/**
 * Replays a journal in core {@code main}, so {@code /strategos debug replay} works in dev runs without shipping test
 * code: restores the start snapshot, steps every tick to the last one (empty inputs where nothing was recorded) and
 * compares every checkpoint.
 */
@CoreApi
public final class ReplayDriver {
    private ReplayDriver() {}

    public static SeekResult seekToTick(Journal journal, long targetTick, TemplateSet templates) {
        return seekToTick(journal, targetTick, templates, RuleCatalogue.DEFAULT);
    }

    /** Restores the closest snapshot and verifies the checkpoints at and after that snapshot through the target. */
    public static SeekResult seekToTick(
            Journal journal, long targetTick, TemplateSet templates, RuleCatalogue catalogue) {
        int index = journal.segmentIndexForTick(targetTick);
        Journal.Segment segment = journal.segments().get(index);
        MatchCore core = MatchCore.restoreReplay(
                segment.start(),
                templatesAtSegment(journal, index, templates),
                catalogue,
                new CorePorts(
                        MetricsSink.none(), () -> 0L, JobExecutor.inline(), JournalSink.ring(Journal.SEGMENT_TICKS)),
                segment::slice,
                journal.legacyReplay());
        List<TickInputs> inputs = segment.nonEmptyTicks();
        long[] checkpointTicks = segment.checkpointTicks();
        long[] checkpointHashes = segment.checkpointHashes();
        int nextInput = 0;
        int nextCheckpoint = 0;
        long firstDivergent = -1;
        long expected = 0;
        long actual = 0;
        if (index > 0) {
            Journal.Segment previous = journal.segments().get(index - 1);
            long[] previousTicks = previous.checkpointTicks();
            if (previousTicks.length > 0 && previousTicks[previousTicks.length - 1] == segment.startTick()) {
                long hash = core.stateHash();
                long checkpoint = previous.checkpointHashes()[previousTicks.length - 1];
                if (hash != checkpoint) {
                    firstDivergent = segment.startTick();
                    expected = checkpoint;
                    actual = hash;
                }
            }
        }
        while (nextCheckpoint < checkpointTicks.length && checkpointTicks[nextCheckpoint] < segment.startTick()) {
            nextCheckpoint++;
        }
        while (true) {
            long tick = core.queries().tick();
            while (nextCheckpoint < checkpointTicks.length && checkpointTicks[nextCheckpoint] == tick) {
                long hash = core.stateHash();
                if (firstDivergent < 0 && hash != checkpointHashes[nextCheckpoint]) {
                    firstDivergent = tick;
                    expected = checkpointHashes[nextCheckpoint];
                    actual = hash;
                }
                nextCheckpoint++;
            }
            if (tick == targetTick) break;
            long nextTick = tick + 1;
            core.step(
                    nextInput < inputs.size() && inputs.get(nextInput).tick() == nextTick
                            ? inputs.get(nextInput++)
                            : TickInputs.empty(nextTick));
        }
        return new SeekResult(
                core,
                core.snapshot(),
                targetTick,
                core.stateHash(),
                index,
                Math.toIntExact(targetTick - segment.startTick()),
                firstDivergent < 0,
                firstDivergent,
                expected,
                actual);
    }

    private static TemplateSet templatesAtSegment(Journal journal, int index, TemplateSet opening) {
        MatchSnapshot snapshot = journal.segments().get(index).start();
        if (matchesTemplates(snapshot, opening)) return opening;
        // INGEST journals attempted swaps as well as accepted ones. The boundary snapshot identifies the set
        // that actually survived validation, including when several swaps happened on the same tick.
        for (int i = index - 1; i >= 0; i--) {
            for (TickInputs tick : journal.segments().get(i).nonEmptyTicks().reversed()) {
                for (var event : tick.events().reversed()) {
                    if (event instanceof ContentSwap swap && matchesTemplates(snapshot, swap.set())) {
                        return swap.set();
                    }
                }
            }
        }
        // Legacy journals may precede built-in content additions. If their recorded indices are intact,
        // let the existing checkpoint comparisons decide whether the supplied set can reproduce the match.
        if (journal.legacyReplay() && legacyBindingsMatch(journal, snapshot, opening)) return opening;
        throw new IllegalArgumentException("Replay segment at tick " + snapshot.tick() + " requires template set "
                + Long.toUnsignedString(snapshot.templateSetHash(), 16));
    }

    static boolean matchesTemplates(MatchSnapshot snapshot, TemplateSet templates) {
        return templates.hash() == snapshot.templateSetHash() && matchesBindings(snapshot, templates);
    }

    private static boolean legacyBindingsMatch(Journal journal, MatchSnapshot snapshot, TemplateSet templates) {
        if (!snapshot.templateBindings().isEmpty()) return matchesBindings(snapshot, templates);
        // The tick-zero snapshot can precede the first saved index table.
        return journal.segments().stream()
                .map(Journal.Segment::start)
                .filter(start -> start.templateSetHash() == snapshot.templateSetHash())
                .filter(start -> !start.templateBindings().isEmpty())
                .findFirst()
                .filter(start -> matchesBindings(start, templates))
                .isPresent();
    }

    private static boolean matchesBindings(MatchSnapshot snapshot, TemplateSet templates) {
        return snapshot.templateBindings().stream()
                .allMatch(binding -> templates.has(binding.index())
                        && templates.byIndex(binding.index()).id().equals(binding.id()));
    }

    public static ReplayResult replay(Journal journal, TemplateSet templates) {
        return replay(journal, templates, JobExecutor.inline());
    }

    /** As {@link #replay(Journal, TemplateSet)}, its path and page jobs run by {@code jobs}: never another result. */
    public static ReplayResult replay(Journal journal, TemplateSet templates, JobExecutor jobs) {
        return replay(journal, templates, RuleCatalogue.DEFAULT, jobs);
    }

    /** As above, the civilisations' rules drawn from {@code catalogue}: the one the journal's match was played with. */
    public static ReplayResult replay(
            Journal journal, TemplateSet templates, RuleCatalogue catalogue, JobExecutor jobs) {
        MatchCore core = MatchCore.restoreReplay(
                journal.start(),
                templates,
                catalogue,
                new CorePorts(MetricsSink.none(), () -> 0L, jobs, JournalSink.MEMORY),
                journal.segments().get(0)::slice,
                journal.legacyReplay());
        List<TickInputs> recorded = journal.nonEmptyTicks();
        long[] checkpointTicks = journal.checkpointTicks();
        long[] checkpointHashes = journal.checkpointHashes();
        int nextInput = 0;
        int nextCheckpoint = 0;
        long firstDivergent = -1;
        long expected = 0;
        long actual = 0;
        while (nextCheckpoint < checkpointTicks.length && checkpointTicks[nextCheckpoint] <= journal.startTick()) {
            nextCheckpoint++; // taken before the start snapshot: nothing to compare
        }
        for (long tick = journal.startTick() + 1; tick <= journal.lastTick(); tick++) {
            TickInputs inputs = TickInputs.empty(tick);
            if (nextInput < recorded.size() && recorded.get(nextInput).tick() == tick) {
                inputs = recorded.get(nextInput++);
            }
            core.step(inputs);
            while (nextCheckpoint < checkpointTicks.length && checkpointTicks[nextCheckpoint] == tick) {
                long hash = core.stateHash();
                if (firstDivergent < 0 && hash != checkpointHashes[nextCheckpoint]) {
                    firstDivergent = tick;
                    expected = checkpointHashes[nextCheckpoint];
                    actual = hash;
                }
                nextCheckpoint++;
            }
        }
        return new ReplayResult(
                core.queries().tick(), core.stateHash(), firstDivergent < 0, firstDivergent, expected, actual);
    }
}
