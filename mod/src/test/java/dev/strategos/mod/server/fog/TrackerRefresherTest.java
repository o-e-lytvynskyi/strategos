package dev.strategos.mod.server.fog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.HashMap;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class TrackerRefresherTest {
    private final UUID viewer = new UUID(0, 1);
    private final HashMap<UUID, String> views = new HashMap<>();
    private final AtomicInteger updates = new AtomicInteger();

    @Test
    void aFailedViewerKeepsItsChunkRepairWhileOtherViewersFinish() {
        var other = new UUID(0, 2);
        var pending = new HashMap<UUID, String>();
        pending.put(viewer, "first");
        pending.put(other, "second");
        var failure = new IllegalStateException("updatePlayer");
        var failed = TrackerRefresher.repair(pending, viewer, null, () -> {
            throw failure;
        });
        assertThat(TrackerRefresher.repair(pending, other, failed, updates::incrementAndGet))
                .isSameAs(failure);
        assertThat(pending).containsOnlyKeys(viewer);
        assertThat(updates.get()).isOne();
        assertThat(TrackerRefresher.repair(pending, viewer, null, updates::incrementAndGet))
                .isNull();
        assertThat(pending).isEmpty();
        assertThat(updates.get()).isEqualTo(2);
    }

    @Test
    void staleContextCannotReplaceOrRemoveThePriorView() {
        views.put(viewer, "before");
        TrackerRefresher.applyAndCommit(views, viewer, "after", true, () -> false, updates::incrementAndGet);
        assertThat(views).containsEntry(viewer, "before");
        TrackerRefresher.applyAndCommit(views, viewer, null, true, () -> false, updates::incrementAndGet);
        assertThat(views).containsEntry(viewer, "before");
        assertThat(updates.get()).isZero();

        TrackerRefresher.applyAndCommit(views, viewer, "after", true, () -> true, updates::incrementAndGet);
        assertThat(updates.get()).isOne();
        assertThat(views).containsEntry(viewer, "after");
    }

    @Test
    void aThrowingPairUpdateLeavesThePriorViewForTheNextRefresh() {
        views.put(viewer, "before");
        var failure = new IllegalStateException("updatePlayer");
        assertThatThrownBy(() -> TrackerRefresher.applyAndCommit(views, viewer, "after", true, () -> true, () -> {
                    updates.incrementAndGet();
                    throw failure;
                }))
                .isSameAs(failure);
        assertThat(updates.get()).isOne();
        assertThat(views).containsEntry(viewer, "before");

        TrackerRefresher.applyAndCommit(views, viewer, null, true, () -> true, updates::incrementAndGet);
        assertThat(updates.get()).isEqualTo(2);
        assertThat(views).doesNotContainKey(viewer);
    }

    @Test
    void noPairsNeedNoUpdateToCommit() {
        TrackerRefresher.applyAndCommit(views, viewer, "after", false, () -> false, updates::incrementAndGet);
        assertThat(updates.get()).isZero();
        assertThat(views).containsEntry(viewer, "after");
    }
}
