package dev.strategos.mod.server.match;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.strategos.core.port.JournalSink;
import dev.strategos.core.sim.MatchLifecycle;
import dev.strategos.core.sim.space.ChunkMask;
import dev.strategos.mod.server.area.AreaRecord;
import dev.strategos.mod.server.area.AreaRegistry;
import dev.strategos.mod.server.area.AreaShape;
import dev.strategos.mod.server.area.AreaState;
import dev.strategos.mod.server.persist.DiskJournalFixture;
import dev.strategos.mod.server.persist.MatchData;
import dev.strategos.mod.server.persist.RegistryData;
import dev.strategos.mod.server.world.BlockWriterFixture;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.core.BlockPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.util.datafix.DataFixers;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.DimensionDataStorage;
import net.neoforged.neoforge.common.IOUtilities;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MatchCreationRollbackTest {
    @Test
    void prepareFailureUndoesRegistrationSavedDataTicketsAndJournal(@TempDir Path dir) throws Exception {
        MatchRegistry registry = OfflineMatchFixture.registry(dir);
        var space = new MatchSpace(Level.OVERWORLD, new BlockPos(0, 4, 0), 16, 16, 4, 15);
        var saved = new RegistryData();
        MatchRuntime rt = OfflineMatchFixture.runtime(registry, space, saved);
        var id = rt.id();
        var data = Objects.requireNonNull(rt.data());
        var storage = new DimensionDataStorage(dir.toFile(), DataFixers.getDataFixer(), RegistryAccess.EMPTY);
        Path blob = dir.resolve(MatchData.name(id) + ".dat");
        var record = new MatchRecord(
                id, space, 1L, MatchLifecycle.CREATED, rt.source(), saved.epoch(), Optional.empty(), Optional.empty());
        var target = new MatchCreation.SaveTarget(saved, storage, blob, record);
        var tickets = new HashSet<>();
        var fogSyncs = new AtomicInteger();
        registry.onFogStateChanged(fogSyncs::incrementAndGet);
        var protectedBlocks = BlockWriterFixture.protectedBlocks(registry.writer(), space.level());
        var failure = new IllegalStateException("ticket acquisition stopped partway");
        Path archive = dir.resolve("failed.strj");

        try (var journal = DiskJournalFixture.open(archive)) {
            registry.persistence().trackJournal(id, journal);
            assertThatThrownBy(() -> MatchCreation.install(
                            registry,
                            rt,
                            target,
                            () -> {
                                tickets.add(id);
                                protectedBlocks.protect(space.origin(), id.value(), 1);
                                assertThat(protectedBlocks.size()).isOne();
                                storage.save();
                                IOUtilities.waitUntilIOWorkerComplete();
                                assertThat(blob).exists();
                                assertThat(registry.get(id)).isSameAs(rt);
                                assertThat(saved.record(id)).isNotNull();
                                assertThat(registry.persistence().hasOpenJournal(id))
                                        .isTrue();
                                throw failure;
                            },
                            () -> tickets.remove(id),
                            () -> {
                                throw new AssertionError("finish ran after failed prepare");
                            }))
                    .isSameAs(failure);

            assertThat(registry.get(id)).isNull();
            assertThat(registry.regionsOf(space.level()).at(space.origin())).isNull();
            assertThat(saved.record(id)).isNull();
            assertThat(storage.get(MatchData.factory(id), MatchData.name(id))).isNull();
            assertThat(protectedBlocks.size()).isZero();
            assertThat(data.state()).isEqualTo(MatchData.State.DISPOSED);
            storage.save();
            IOUtilities.waitUntilIOWorkerComplete();
            assertThat(Files.exists(blob)).isFalse();
            assertThat(tickets).isEmpty();
            assertThat(registry.persistence().hasOpenJournal(id)).isFalse();
            // A closed journal rejects publications before evaluating their encoders.
            var encoderCalls = new AtomicInteger();
            journal.publish(new JournalSink.Publication(0, 0, 0, 0, false, () -> new byte[0], () -> new byte[0], () -> {
                encoderCalls.incrementAndGet();
                return new byte[0];
            }));
            assertThat(encoderCalls.get()).isZero();
            assertThat(fogSyncs.get()).isEqualTo(3);
        }
    }

    @Test
    void areaCreationRollsBackAPartialPrepareFailure(@TempDir Path dir) throws Exception {
        assertAreaRollback(dir, new IllegalStateException("area prepare stopped partway"));
    }

    @Test
    void areaCreationRollsBackAPrepareErrorToo(@TempDir Path dir) throws Exception {
        assertAreaRollback(dir, new AssertionError("area prepare died with an Error"));
    }

    @Test
    void areaCreationRollsBackACheckedPrepareFailureToo(@TempDir Path dir) throws Exception {
        assertAreaRollback(dir, new java.io.IOException("area prepare threw a checked exception"));
    }

    @Test
    void areaCreationFailingBeforeInstallRethrowsTheOriginalAndLeavesNothingRegistered(@TempDir Path dir) {
        MatchRegistry registry = OfflineMatchFixture.registry(dir);
        AreaRegistry areas = AreaRegistry.inMemory(registry::regionsOf);
        registry.areas(areas);
        AreaRecord area = readyArea(areas, "pre_install");
        var failure = new IllegalStateException("failed before install");
        var id = new dev.strategos.core.shared.MatchId(9);
        assertThatThrownBy(() -> MatchCreation.guardedAreaCreate(registry, id, area.id(), () -> {
                    assertThat(Objects.requireNonNull(areas.byId(area.id())).state())
                            .isEqualTo(AreaState.IN_MATCH);
                    throw failure;
                }))
                .isSameAs(failure);
        assertThat(Objects.requireNonNull(areas.byId(area.id())).state()).isEqualTo(AreaState.READY);
        assertThat(registry.matchesMap()).isEmpty();
        assertThat(registry.terrainStores()).isEmpty();
    }

    @Test
    void areaCreationRefusingAnAlreadyInMatchAreaPreservesItsExistingClaim(@TempDir Path dir) {
        MatchRegistry registry = OfflineMatchFixture.registry(dir);
        AreaRegistry areas = AreaRegistry.inMemory(registry::regionsOf);
        registry.areas(areas);
        AreaRecord area = readyArea(areas, "already_claimed");
        areas.markInMatch(area.id());
        var id = new dev.strategos.core.shared.MatchId(10);
        assertThatThrownBy(() -> MatchCreation.guardedAreaCreate(registry, id, area.id(), () -> {
                    throw new AssertionError("creation ran for an already IN_MATCH area");
                }))
                .isInstanceOf(MatchRefusedException.class);
        assertThat(Objects.requireNonNull(areas.byId(area.id())).state()).isEqualTo(AreaState.IN_MATCH);
    }

    @Test
    void rejectedJoinNeverRevokesAnExistingViewer(@TempDir Path dir) {
        MatchRegistry registry = OfflineMatchFixture.registry(dir);
        var space = new MatchSpace(Level.OVERWORLD, new BlockPos(0, 4, 0), 16, 16, 4, 15);
        MatchRuntime rt = OfflineMatchFixture.registerCreated(registry, space);
        var revocations = new AtomicInteger();
        registry.onSeatingRevocation((player, target) -> revocations.incrementAndGet());
        var first = java.util.UUID.randomUUID();
        var second = java.util.UUID.randomUUID();
        var slot = new dev.strategos.core.shared.PlayerSlot(0);

        registry.join(rt, first, slot);
        assertThat(revocations.get()).isEqualTo(1);

        assertThatThrownBy(() -> registry.join(rt, second, slot)).isInstanceOf(MatchRefusedException.class);

        assertThat(revocations.get()).isEqualTo(1);
        assertThat(rt.roster().slotOf(second)).isNull();
        assertThat(rt.roster().slotOf(first)).isEqualTo(slot);
    }

    /** The area path runs through the same install and rollback as an arena, whatever the Throwable. */
    private static void assertAreaRollback(Path dir, Throwable failure) throws Exception {
        MatchRegistry registry = OfflineMatchFixture.registry(dir);
        AreaRegistry areas = AreaRegistry.inMemory(registry::regionsOf);
        registry.areas(areas);
        AreaRecord area = readyArea(areas, "rollback");
        var space = new MatchSpace(Level.OVERWORLD, new BlockPos(0, 4, 0), 16, 16, 4, 15);
        var saved = new RegistryData();
        MatchRuntime rt = OfflineMatchFixture.runtime(registry, space, saved);
        var id = rt.id();
        var data = Objects.requireNonNull(rt.data());
        var storage = new DimensionDataStorage(dir.toFile(), DataFixers.getDataFixer(), RegistryAccess.EMPTY);
        Path blob = dir.resolve(MatchData.name(id) + ".dat");
        var record = new MatchRecord(
                id,
                space,
                1L,
                MatchLifecycle.CREATED,
                rt.source(),
                saved.epoch(),
                Optional.empty(),
                Optional.empty(),
                Optional.of(area.id()));
        var target = new MatchCreation.SaveTarget(saved, storage, blob, record);
        var tickets = new HashSet<>();

        try (var journal = DiskJournalFixture.open(dir.resolve("area.strj"))) {
            registry.persistence().trackJournal(id, journal);
            assertThatThrownBy(() -> MatchCreation.guardedAreaCreate(registry, id, area.id(), () -> {
                        assertThat(Objects.requireNonNull(areas.byId(area.id())).state())
                                .isEqualTo(AreaState.IN_MATCH);
                        return MatchCreation.install(
                                registry,
                                rt,
                                target,
                                () -> {
                                    tickets.add(id);
                                    assertThat(registry.get(id)).isSameAs(rt);
                                    sneakyThrow(failure);
                                },
                                () -> tickets.remove(id),
                                () -> {
                                    throw new AssertionError("finish ran after failed prepare");
                                });
                    }))
                    .isSameAs(failure);

            assertThat(Objects.requireNonNull(areas.byId(area.id())).state()).isEqualTo(AreaState.READY);
            assertThat(registry.get(id)).isNull();
            assertThat(registry.matchesMap()).isEmpty();
            assertThat(registry.terrainStores()).isEmpty();
            assertThat(registry.regionsOf(space.level()).at(space.origin())).isNull();
            assertThat(saved.record(id)).isNull();
            assertThat(storage.get(MatchData.factory(id), MatchData.name(id))).isNull();
            assertThat(data.state()).isEqualTo(MatchData.State.DISPOSED);
            assertThat(tickets).isEmpty();
            assertThat(registry.persistence().hasOpenJournal(id)).isFalse();
        }
    }

    private static AreaRecord readyArea(AreaRegistry areas, String name) {
        AreaRecord claimed = areas.claim(Level.OVERWORLD, name, new AreaShape(0, 0, ChunkMask.full(8, 8)));
        assertThat(areas.markReady(claimed.id())).isTrue();
        return Objects.requireNonNull(areas.byId(claimed.id()));
    }

    @SuppressWarnings("unchecked")
    private static <T extends Throwable> void sneakyThrow(Throwable failure) throws T {
        throw (T) failure;
    }
}
