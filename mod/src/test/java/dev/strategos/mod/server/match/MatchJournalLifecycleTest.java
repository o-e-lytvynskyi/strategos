package dev.strategos.mod.server.match;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.port.JournalSink;
import dev.strategos.core.shared.MatchId;
import dev.strategos.core.sim.MatchLifecycle;
import dev.strategos.mod.server.persist.DiskJournal;
import dev.strategos.mod.server.persist.DiskJournalFixture;
import dev.strategos.mod.server.persist.RegistryData;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MatchJournalLifecycleTest {
    private final MatchSpace space = new MatchSpace(Level.OVERWORLD, new BlockPos(0, 4, 0), 16, 16, 4, 15);

    @Test
    void faultClosesTheJournalBeforeDisposal(@TempDir Path dir) {
        var registry = OfflineMatchFixture.registry(dir);
        var match = OfflineMatchFixture.registerCreated(registry, space);
        OfflineMatchFixture.activate(match);
        try (var journal = DiskJournalFixture.open(dir.resolve("fault.strj"))) {
            registry.persistence().trackJournal(match.id(), journal);
            match.fault(new IllegalStateException("failed step"), "tick");
            assertThat(match.lifecycle()).isEqualTo(MatchLifecycle.FAULTED);
            assertClosed(journal);
        }
    }

    @Test
    void shutdownIsolatesExceptionalCloseAndClearsSavedAndLiveMatches(@TempDir Path dir) {
        var registry = OfflineMatchFixture.registry(dir);
        var saved = new RegistryData();
        registry.persistence().loadPersisted(registry, saved);
        var match = OfflineMatchFixture.registerCreated(registry, space);
        var other = new MatchId(2);
        var failed = DiskJournalFixture.failingClose(dir, match.id());
        try (var healthy = DiskJournalFixture.open(dir.resolve("healthy.strj"))) {
            registry.persistence().trackJournal(match.id(), failed);
            registry.persistence().trackJournal(other, healthy);
            assertThat(registry.persisted()).isSameAs(saved);
            assertThat(registry.all()).containsExactly(match);

            registry.shutdown();

            assertClosed(failed);
            assertClosed(healthy);
            assertThat(failed.closeAsync().isCompletedExceptionally()).isTrue();
            assertThat(healthy.closeAsync()).isCompleted();
            assertThat(registry.all()).isEmpty();
            assertThat(registry.persisted()).isNull();
            assertThat(registry.persistence().hasOpenJournal(match.id())).isFalse();
            assertThat(registry.persistence().hasOpenJournal(other)).isFalse();
        } finally {
            failed.closeAsync().exceptionally(error -> null).join();
        }
    }

    private static void assertClosed(DiskJournal journal) {
        var calls = new AtomicInteger();
        journal.publish(new JournalSink.Publication(0, 0, 0, 0, false, () -> new byte[0], () -> new byte[0], () -> {
            calls.incrementAndGet();
            return new byte[0];
        }));
        assertThat(calls.get()).isZero();
    }
}
