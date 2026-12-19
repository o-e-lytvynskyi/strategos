package dev.strategos.mod.server.body;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.shared.Handle;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.mod.entity.UnitSpawnData;
import dev.strategos.mod.server.match.MatchSpace;
import dev.strategos.mod.server.match.OfflineMatchFixture;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class BodyEventsTest {
    private record Entry(String message, @Nullable RuntimeException cause) {}

    private final UnitSpawnData body = new UnitSpawnData(1, Handle.of(5, 1), 0, 1, UnitSpawnData.KINEMATIC);
    private final AtomicLong clock = new AtomicLong();
    private final ArrayList<Entry> entries = new ArrayList<>();
    private final BodyEvents.FogFailures failures =
            new BodyEvents.FogFailures(clock::get, (message, cause) -> entries.add(new Entry(message, cause)));

    @Test
    void aThrowingSeatLookupHidesAnOtherwiseVisibleBody(@TempDir Path dir) {
        var registry = OfflineMatchFixture.registry(dir);
        var match = OfflineMatchFixture.registerCreated(
                registry, new MatchSpace(Level.OVERWORLD, BlockPos.ZERO, 8, 8, 0, 9));
        OfflineMatchFixture.activate(match);
        var viewer = new UUID(0, 1);
        registry.join(match, viewer, PlayerSlot.ADMIN);

        assertThat(BodyEvents.canSee(body, () -> registry.seatOf(viewer), failures))
                .isTrue();
        var failure = new IllegalStateException("lookup");
        assertThat(BodyEvents.canSee(
                        body,
                        () -> {
                            throw failure;
                        },
                        failures))
                .isFalse();
        assertThat(entries).containsExactly(new Entry("[no match] fog gate failed closed for body #5.1", failure));
        assertThat(BodyEvents.canSee(body, () -> registry.seatOf(viewer), failures))
                .isTrue();
    }

    @Test
    void aPersistentFaultLogsOneStackThenCountsEachIntervalWithoutAnotherStack() {
        long interval = TimeUnit.MINUTES.toNanos(1);
        var first = new IllegalStateException("first");
        assertHidden(first);
        clock.set(interval - 1);
        for (int i = 0; i < 99; i++) assertHidden(new IllegalStateException("repeat"));
        assertThat(entries).hasSize(1);
        assertThat(entries.getFirst().cause()).isSameAs(first);

        clock.set(interval);
        assertHidden(new IllegalStateException("boundary"));
        clock.set(2 * interval);
        assertHidden(new IllegalStateException("next interval"));
        assertThat(entries.subList(1, entries.size()))
                .containsExactly(
                        new Entry("[no match] fog gate failed closed 100 more times", null),
                        new Entry("[no match] fog gate failed closed 1 more time", null));
    }

    private void assertHidden(RuntimeException failure) {
        assertThat(BodyEvents.canSee(
                        body,
                        () -> {
                            throw failure;
                        },
                        failures))
                .isFalse();
    }
}
