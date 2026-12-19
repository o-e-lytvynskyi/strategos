package dev.strategos.mod.server.fog;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.ObserverScope;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.sim.vision.VisionGrid;
import dev.strategos.mod.server.fog.FogTerrainService.PacketFilter.Guard;
import dev.strategos.mod.server.match.MatchRegistry;
import dev.strategos.mod.server.match.MatchSpace;
import dev.strategos.mod.server.match.OfflineMatchFixture;
import io.netty.buffer.Unpooled;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.core.BlockPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBundlePacket;
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket;
import net.minecraft.network.protocol.game.ClientboundSetTimePacket;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class FogTerrainServiceTest {
    private final MatchSpace space = new MatchSpace(Level.OVERWORLD, new BlockPos(-3, 4, 14), 8, 6, 4, 9);
    private final FogTerrainService terrain = new FogTerrainService(space, 2, null);
    private final FogTerrainService.PacketFilter packetFilter = new FogTerrainService.PacketFilter();

    @Test
    void masksOnlyTheIntersectingArenaColumnsThatTheFactionCannotSee() {
        var sight = new VisionGrid(8, 6);
        sight.stamp(0, 0, 0);
        sight.stamp(0, 1, 0);
        assertThat(terrain.columns(sight, -2, 0)).isNull();
        assertThat(terrain.columns(sight, -1, 0)).isNull();
        boolean[] mask = terrain.columns(sight, 0, 0);
        assertThat(mask).isNotNull();
        assertThat(mask[14 * 16]).isFalse(); // local x 3 is visible
        assertThat(mask[14 * 16 + 1]).isTrue(); // local x 4 is fogged
        assertThat(mask[14 * 16 + 5]).isFalse(); // outside the arena
        assertThat(mask[13 * 16 + 1]).isFalse(); // outside the arena
        assertThat(terrain.hidden(null, new BlockPos(1, 4, 14))).isTrue();
        assertThat(terrain.hidden(null, new BlockPos(1, 9, 14))).isTrue();
        assertThat(terrain.hidden(null, new BlockPos(1, 10, 14))).isFalse();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void maskingFailureDropsThePacketAndAttemptsToDisconnectTheViewer(boolean disconnectThrows) {
        var packet = chunkPacket(0, 0);
        var disconnects = new AtomicInteger();

        var result = packetFilter.filterOrDrop(
                new UUID(0, 1),
                disconnects,
                packet,
                true,
                (viewer, original) -> {
                    throw new IllegalStateException("masking failed");
                },
                viewer -> {
                    viewer.incrementAndGet();
                    if (disconnectThrows) throw new IllegalStateException("disconnect failed");
                });

        assertThat(result).isNull();
        assertThat(disconnects.get()).isEqualTo(1);
        assertThat(packetFilter.filterFailures()).isOne();
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 2})
    void offThreadTerrainDropsAndDisconnectsWithoutRunningTheFilter(int bundleDepth) {
        packetFilter.updateActiveFog(Set.of(Level.OVERWORLD), Map.of());
        Packet<ClientGamePacketListener> packet = chunkPacket(0, 0);
        for (int i = 0; i < bundleDepth; i++) {
            packet = new ClientboundBundlePacket(List.of(new ClientboundSetTimePacket(1, 2, true), packet));
        }
        var disconnects = new AtomicInteger();
        var filterCalls = new AtomicInteger();

        var result = packetFilter.filterOrDrop(
                new UUID(0, 1),
                disconnects,
                packet,
                false,
                (viewer, original) -> {
                    filterCalls.incrementAndGet();
                    return null;
                },
                AtomicInteger::incrementAndGet);

        assertThat(result).isNull();
        assertThat(filterCalls.get()).isZero();
        assertThat(disconnects.get()).isEqualTo(1);
        assertThat(packetFilter.offThreadDrops()).isOne();
    }

    @Test
    void fastPathPreservesPacketIdentityOnlyWhenItsWholeLightHaloIsVisible() {
        var packet = chunkPacket(-1, 0);
        var sight = new VisionGrid(8, 6);
        sight.stamp(0, 0, 0);
        sight.stamp(0, 1, 0);
        assertThat(terrain.columns(sight, packet.getX(), packet.getZ())).isNull();
        assertThat(FogChunkPacket.unmaskedPacket(packet, terrain, sight)).isNull();

        sight.stamp(1, 0, 0);
        sight.stamp(1, 1, 0);
        assertThat(FogChunkPacket.unmaskedPacket(packet, terrain, sight)).isSameAs(packet);
    }

    @Test
    void aViewerIsDroppedAndKickedOnceEvenWhenTheSameBatchFailsAgain() {
        var viewer = new Object();
        var packet = chunkPacket(0, 0);
        var disconnects = new AtomicInteger();

        var first = packetFilter.filterOrDrop(
                new UUID(0, 7),
                viewer,
                packet,
                true,
                (target, original) -> {
                    throw new IllegalStateException("masking failed");
                },
                target -> disconnects.incrementAndGet());
        var second = packetFilter.filterOrDrop(
                new UUID(0, 7),
                viewer,
                chunkPacket(1, 0),
                true,
                (target, original) -> {
                    throw new IllegalStateException("masking failed again");
                },
                target -> disconnects.incrementAndGet());

        assertThat(first).isNull();
        assertThat(second).isNull();
        assertThat(disconnects.get()).isEqualTo(1);
        assertThat(packetFilter.disconnectedViewers()).isOne();
        assertThat(packetFilter.filterFailures()).isOne(); // guarded packets are dropped silently
        assertThat(packetFilter.isDisconnecting(new UUID(0, 7), viewer)).isTrue();
    }

    @Test
    void aReconnectedPlayerOnANewConnectionIsGuardedAgain() {
        var oldConnection = new Object();
        var newConnection = new Object();
        var uuid = new UUID(0, 9);

        assertThat(packetFilter.filterOrDrop(
                        uuid,
                        oldConnection,
                        chunkPacket(0, 0),
                        true,
                        (target, original) -> {
                            throw new IllegalStateException("masking failed");
                        },
                        target -> {}))
                .isNull();
        assertThat(packetFilter.isDisconnecting(uuid, oldConnection)).isTrue();

        // The server thread sees the fresh connection: the stale guard is forgotten and filtering
        // resumes.
        var filtered = packetFilter.filterOrDrop(
                uuid, newConnection, chunkPacket(0, 0), true, (target, original) -> List.of(), target -> {});

        assertThat(filtered).isEmpty();
        assertThat(packetFilter.isDisconnecting(uuid, oldConnection)).isFalse();
        assertThat(packetFilter.disconnectedViewers()).isOne();
    }

    @Test
    void offThreadTerrainOutsideEveryFoggedRealmIsPassedThrough() {
        var viewer = new UUID(0, 3);
        var connection = new Object();
        packetFilter.updateActiveFog(Set.of(Level.OVERWORLD), Map.of(new Guard(viewer, connection), false));
        var packet = chunkPacket(0, 0);
        var disconnects = new AtomicInteger();
        var filterCalls = new AtomicInteger();
        packetFilter.realms(ignored -> Level.NETHER);

        var result = packetFilter.filterOrDrop(
                viewer,
                connection,
                packet,
                false,
                (target, original) -> {
                    filterCalls.incrementAndGet();
                    return null;
                },
                target -> disconnects.incrementAndGet());

        assertThat(result).isSameAs(packetFilter.passThrough);
        assertThat(filterCalls.get()).isZero();
        assertThat(disconnects.get()).isZero();
        assertThat(packetFilter.offThreadPasses()).isOne();
        assertThat(packetFilter.offThreadDrops()).isZero();
    }

    @Test
    void offThreadTerrainInAFoggedRealmStillFailsClosed() {
        packetFilter.updateActiveFog(Set.of(Level.OVERWORLD), Map.of());
        var packet = chunkPacket(0, 0);
        var disconnects = new AtomicInteger();
        packetFilter.realms(viewer -> Level.OVERWORLD);

        var result = packetFilter.filterOrDrop(
                new UUID(0, 4),
                new Object(),
                packet,
                false,
                (viewer, original) -> null,
                target -> disconnects.incrementAndGet());

        assertThat(result).isNull();
        assertThat(disconnects.get()).isEqualTo(1);
        assertThat(packetFilter.offThreadDrops()).isOne();
        assertThat(packetFilter.offThreadPasses()).isZero();
    }

    @Test
    void offThreadTerrainWithNoKnownRealmFailsClosed() {
        packetFilter.updateActiveFog(Set.of(Level.OVERWORLD), Map.of());
        var packet = chunkPacket(0, 0);
        var disconnects = new AtomicInteger();

        var result = packetFilter.filterOrDrop(
                new UUID(0, 5),
                new Object(),
                packet,
                false,
                (viewer, original) -> null,
                target -> disconnects.incrementAndGet());

        assertThat(result).isNull();
        assertThat(disconnects.get()).isEqualTo(1);
        assertThat(packetFilter.offThreadDrops()).isOne();
    }

    @Test
    void passThroughInvokesTheWrappedTransportOnceWithTheOriginalArguments() {
        var connection = new Connection(PacketFlow.SERVERBOUND);
        var packet = new ClientboundSetTimePacket(1, 2, true);
        var listener = PacketSendListener.thenRun(() -> {});
        var sends = new ArrayList<Object[]>();

        FogTerrainService.send(new Object(), connection, packet, listener, false, args -> {
            sends.add(args);
            return null;
        });

        assertThat(sends).hasSize(1);
        assertThat(sends.getFirst()).containsExactly(connection, packet, listener, false);
    }

    @Test
    void ordinaryPacketsAndBundlesPassWhileTheLogoutMonitorIsHeld() throws Exception {
        int senderCount = 32;
        var start = new CyclicBarrier(senderCount);
        var packet = new ClientboundSetTimePacket(1, 2, true);
        var bundle = new ClientboundBundlePacket(List.of(packet));
        packetFilter.updateActiveFog(Set.of(Level.OVERWORLD), Map.of());
        var tasks = new ArrayList<Callable<Void>>();
        for (int i = 0; i < senderCount; i++) {
            var viewer = new UUID(0, i);
            var connection = new Object();
            tasks.add(() -> {
                start.await();
                for (var ordinary : List.of(packet, bundle)) {
                    var result =
                            packetFilter.filterOrDrop(viewer, connection, ordinary, false, (v, p) -> null, v -> {});
                    assertThat(result).isSameAs(packetFilter.passThrough);
                }
                return null;
            });
        }

        // Hold the actual synchronized map throughout the sends. Even one lookup would block until timeout.
        var closed = FogTerrainService.PacketFilter.class.getDeclaredField("closed");
        closed.setAccessible(true);
        try (var senders = Executors.newFixedThreadPool(senderCount)) {
            synchronized (closed.get(packetFilter)) {
                for (var result : senders.invokeAll(tasks, 10, TimeUnit.SECONDS)) {
                    assertThat(result.isCancelled())
                            .as("sender blocked on logout")
                            .isFalse();
                    result.get();
                }
            }
        }
    }

    @Test
    void offThreadNonTerrainPacketsAreNeverInspected() {
        var disconnects = new AtomicInteger();
        var filterCalls = new AtomicInteger();
        packetFilter.realms(viewer -> Level.OVERWORLD);

        var result = packetFilter.filterOrDrop(
                new UUID(0, 6),
                new Object(),
                new ClientboundBundlePacket(List.of()),
                false,
                (viewer, original) -> {
                    filterCalls.incrementAndGet();
                    return null;
                },
                target -> disconnects.incrementAndGet());

        assertThat(result).isSameAs(packetFilter.passThrough);
        assertThat(filterCalls.get()).isZero();
        assertThat(disconnects.get()).isZero();
    }

    @Test
    void inactiveFogAndOmniscientViewersPassAndSnapshotsAreCopied() {
        var viewer = new UUID(0, 10);
        var connection = new Object();
        var packet = chunkPacket(0, 0);
        var dimensions = new java.util.HashSet<Object>();
        dimensions.add(Level.OVERWORLD);
        var viewers = new java.util.HashMap<Guard, Boolean>();
        viewers.put(new Guard(viewer, connection), true);
        packetFilter.updateActiveFog(dimensions, viewers);
        dimensions.clear();
        viewers.clear();
        packetFilter.realms(ignored -> Level.OVERWORLD);
        assertThat(packetFilter.filterOrDrop(viewer, connection, packet, false, (v, p) -> null, v -> {}))
                .isSameAs(packetFilter.passThrough);
        assertThat(packetFilter.filterOrDrop(new UUID(0, 11), new Object(), packet, false, (v, p) -> null, v -> {}))
                .isNull();
        packetFilter.updateActiveFog(Set.of(), Map.of());
        assertThat(packetFilter.filterOrDrop(new UUID(0, 12), new Object(), packet, false, (v, p) -> null, v -> {}))
                .isSameAs(packetFilter.passThrough);
    }

    @Test
    void narrowingAnObserversScopeRevokesOffThreadPassThroughImmediately(@TempDir Path dir) {
        var viewer = new UUID(0, 14);
        var connection = new Object();
        MatchRegistry registry = fixture(dir, viewer, connection);
        var match = OfflineMatchFixture.registerCreated(registry, space);
        OfflineMatchFixture.activate(match);
        registry.join(match, viewer, PlayerSlot.ADMIN);
        assertThat(offThreadTerrain(viewer, connection)).isSameAs(packetFilter.passThrough);

        registry.join(match, viewer, PlayerSlot.ADMIN, ObserverScope.ofFaction(new FactionSlot(0)));

        assertThat(offThreadTerrain(viewer, connection)).isNull();
        assertThat(packetFilter.disconnectedViewers()).isOne();
    }

    @Test
    void activatingAMatchImmediatelyGuardsItsRealm(@TempDir Path dir) {
        var viewer = new UUID(0, 15);
        var connection = new Object();
        MatchRegistry registry = fixture(dir, viewer, connection);
        var match = OfflineMatchFixture.registerCreated(registry, space);
        assertThat(offThreadTerrain(viewer, connection)).isSameAs(packetFilter.passThrough);

        OfflineMatchFixture.activate(match);

        assertThat(offThreadTerrain(viewer, connection)).isNull();
        assertThat(packetFilter.disconnectedViewers()).isOne();
    }

    @Test
    void aNewConnectionCannotInheritAnOmniscientExemption(@TempDir Path dir) {
        var viewer = new UUID(0, 16);
        var original = new Object();
        MatchRegistry registry = fixture(dir, viewer, original);
        var match = OfflineMatchFixture.registerCreated(registry, space);
        OfflineMatchFixture.activate(match);
        registry.join(match, viewer, PlayerSlot.ADMIN);
        assertThat(offThreadTerrain(viewer, original)).isSameAs(packetFilter.passThrough);

        // Even a connection reporting a realm outside fog must be known.
        packetFilter.realms(ignored -> Level.NETHER);
        assertThat(offThreadTerrain(viewer, new Object())).isNull();
        assertThat(packetFilter.disconnectedViewers()).isOne();
        assertThat(offThreadTerrain(viewer, original)).isSameAs(packetFilter.passThrough);
    }

    @Test
    void anOmniscientConnectionWithAnUnknownRealmFailsClosed() {
        var viewer = new UUID(0, 17);
        var connection = new Object();
        packetFilter.updateActiveFog(Set.of(Level.OVERWORLD), Map.of(new Guard(viewer, connection), true));

        assertThat(offThreadTerrain(viewer, connection)).isNull();
        assertThat(packetFilter.disconnectedViewers()).isOne();
    }

    private MatchRegistry fixture(Path dir, UUID viewer, Object connection) {
        var registry = OfflineMatchFixture.registry(dir);
        packetFilter.rememberConnection(viewer, connection);
        packetFilter.realms(ignored -> Level.OVERWORLD);
        registry.onFogStateChanged(() -> packetFilter.sync(registry));
        return registry;
    }

    private @Nullable List<?> offThreadTerrain(UUID viewer, Object connection) {
        return packetFilter.filterOrDrop(
                viewer,
                connection,
                chunkPacket(0, 0),
                false,
                (v, p) -> {
                    throw new AssertionError("off-thread traffic ran the server-thread filter");
                },
                v -> {});
    }

    @Test
    void linkageErrorFailsClosed() {
        var disconnects = new AtomicInteger();
        packetFilter.updateActiveFog(Set.of(Level.OVERWORLD), Map.of());
        packetFilter.realms(viewer -> {
            throw new LinkageError("broken resolver");
        });
        assertThat(packetFilter.filterOrDrop(
                        new UUID(0, 13),
                        disconnects,
                        chunkPacket(0, 0),
                        false,
                        (v, p) -> null,
                        AtomicInteger::incrementAndGet))
                .isNull();
        assertThat(disconnects.get()).isOne();
        assertThat(packetFilter.filterFailures()).isOne();
    }

    @Test
    void resendsWaitForTicksAndRecheckTrackingAndConnection() {
        var service = new FogTerrainService(new MatchSpace(Level.OVERWORLD, BlockPos.ZERO, 320, 16, 0, 15), 2, null);
        var viewer = new UUID(0, 25);
        var chunks = new ArrayList<ChunkPos>();
        for (int x = 19; x >= 0; x--) chunks.add(new ChunkPos(x, 0));
        var sent = new ArrayList<Integer>();
        var target = new FogTerrainService.ResendTarget(
                new Object(), pos -> pos.x != 10, pos -> sent.add(pos.x), () -> true);
        var center = new ChunkPos(0, 0);
        service.resendTrackedChunks(viewer, target, center, chunks::forEach, pos -> false);
        assertThat(sent).isEmpty();

        service.drainResends(id -> target);
        assertThat(sent).containsExactly(0, 1, 2, 3, 4, 5, 6, 7);
        service.drainResends(id -> target);
        assertThat(sent).containsExactly(0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 11, 12, 13, 14, 15);
        service.drainResends(id -> target);
        assertThat(sent).containsExactly(0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 11, 12, 13, 14, 15, 16, 17, 18, 19);
        service.drainResends(id -> {
            throw new AssertionError("drained queue retained");
        });

        var stale =
                new FogTerrainService.ResendTarget(new Object(), target.tracks(), target.send(), target.accepting());
        service.resendTrackedChunks(viewer, stale, center, chunks::forEach, pos -> false);
        service.drainResends(id -> target);
        assertThat(sent).hasSize(19);
        service.drainResends(id -> {
            throw new AssertionError("stale queue retained");
        });
    }

    @Test
    void resendSkipsChunksTheVanillaChunkSenderStillOwes() {
        var service = new FogTerrainService(new MatchSpace(Level.OVERWORLD, BlockPos.ZERO, 320, 16, 0, 15), 2, null);
        var viewer = new UUID(0, 26);
        var chunks = new ArrayList<ChunkPos>();
        for (int x = 0; x < 20; x++) chunks.add(new ChunkPos(x, 0));
        var sent = new ArrayList<Integer>();
        var target = new FogTerrainService.ResendTarget(new Object(), pos -> true, pos -> sent.add(pos.x), () -> true);
        var center = new ChunkPos(0, 0);
        // The vanilla chunk sender still owes chunks 5..9: they are skipped and reach the queue later.
        service.resendTrackedChunks(viewer, target, center, chunks::forEach, pos -> pos.x >= 5 && pos.x < 10);
        assertThat(sent).isEmpty();
        service.drainResends(id -> target);
        assertThat(sent).containsExactly(0, 1, 2, 3, 4, 10, 11, 12);
        service.drainResends(id -> target);
        assertThat(sent).containsExactly(0, 1, 2, 3, 4, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19);
        service.drainResends(id -> {
            throw new AssertionError("drained queue retained");
        });

        // Once the vanilla sender has caught up, a fresh resend schedules the previously pending chunks.
        sent.clear();
        service.resendTrackedChunks(viewer, target, center, chunks::forEach, pos -> false);
        service.drainResends(id -> target);
        service.drainResends(id -> target);
        service.drainResends(id -> target);
        assertThat(sent).containsExactly(0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19);
        service.drainResends(id -> {
            throw new AssertionError("drained queue retained");
        });
    }

    @Test
    void resendStopsAndDropsTheQueueWhenTheConnectionStopsAccepting() {
        var service = new FogTerrainService(new MatchSpace(Level.OVERWORLD, BlockPos.ZERO, 320, 16, 0, 15), 2, null);
        var viewer = new UUID(0, 27);
        var chunks = new ArrayList<ChunkPos>();
        for (int x = 0; x < 20; x++) chunks.add(new ChunkPos(x, 0));
        var sent = new ArrayList<Integer>();
        var accepts = new AtomicInteger();
        var target = new FogTerrainService.ResendTarget(
                new Object(), pos -> true, pos -> sent.add(pos.x), () -> accepts.getAndIncrement() < 3);
        var center = new ChunkPos(0, 0);
        service.resendTrackedChunks(viewer, target, center, chunks::forEach, pos -> false);
        assertThat(sent).isEmpty();

        // The connection stops accepting mid-burst: the remaining chunks are dropped, not retried.
        service.drainResends(id -> target);
        assertThat(sent).containsExactly(0, 1, 2);
        service.drainResends(id -> {
            throw new AssertionError("queue retained after the connection stopped accepting");
        });
    }

    private @Nullable Object offThreadSend(UUID viewer, Object connection) {
        return packetFilter.filterOrDrop(
                viewer, connection, chunkPacket(0, 0), false, (target, original) -> null, target -> {});
    }

    @Test
    void offThreadTerrainFailsClosedAfterPreRevocationBeforeTheFinalSync() {
        var viewer = new UUID(0, 20);
        var connection = new Object();
        packetFilter.realms(ignored -> Level.OVERWORLD);
        packetFilter.updateActiveFog(Set.of(Level.OVERWORLD), Map.of(new Guard(viewer, connection), true));
        assertThat(offThreadSend(viewer, connection)).isSameAs(packetFilter.passThrough); // the old omniscient seat

        // join() withdraws the exemption before the seat is replaced: the window before the final sync is closed.
        packetFilter.revokeBeforeSeating(viewer, null);

        assertThat(offThreadSend(viewer, connection)).isNull();
        assertThat(packetFilter.offThreadDrops()).isOne();
        assertThat(packetFilter.isDisconnecting(viewer, connection)).isTrue();
    }

    @Test
    void preRevocationOfOneViewerKeepsAnotherOmniscientViewerExempt() {
        var demoted = new UUID(0, 21);
        var other = new UUID(0, 22);
        var demotedConnection = new Object();
        var otherConnection = new Object();
        packetFilter.realms(ignored -> Level.OVERWORLD);
        packetFilter.updateActiveFog(
                Set.of(Level.OVERWORLD),
                Map.of(new Guard(demoted, demotedConnection), true, new Guard(other, otherConnection), true));

        packetFilter.revokeBeforeSeating(demoted, null);

        assertThat(offThreadSend(other, otherConnection)).isSameAs(packetFilter.passThrough);
        assertThat(offThreadSend(demoted, demotedConnection)).isNull();
    }

    @Test
    void ruleChangesPublishBothRevealTransitionsBeforeRefresh(@TempDir Path dir) {
        var viewer = new UUID(0, 23);
        var connection = new Object();
        var registry = fixture(dir, viewer, connection);
        var match = OfflineMatchFixture.registerCreated(registry, space);
        OfflineMatchFixture.activate(match);

        OfflineMatchFixture.stepReveal(match, true);
        assertThat(offThreadTerrain(viewer, connection)).isSameAs(packetFilter.passThrough);
        OfflineMatchFixture.stepReveal(match, false);
        assertThat(offThreadTerrain(viewer, connection)).isNull();
        assertThat(packetFilter.offThreadDrops()).isOne();
    }

    @Test
    void logoutReleasesOnlyTheDepartingTransportAndSilencesItsLatePackets() {
        var viewer = new UUID(0, 24);
        var old = new Object();
        var current = new Object();
        packetFilter.realms(ignored -> Level.OVERWORLD);
        packetFilter.updateActiveFog(Set.of(Level.OVERWORLD), Map.of());
        assertThat(offThreadSend(viewer, old)).isNull();
        assertThat(offThreadSend(viewer, current)).isNull();
        assertThat(packetFilter.isDisconnecting(viewer, old)).isTrue();
        assertThat(packetFilter.isDisconnecting(viewer, current)).isTrue();
        assertThat(packetFilter.disconnectedViewers()).isEqualTo(2);

        packetFilter.loggedOut(viewer, old);

        assertThat(packetFilter.isDisconnecting(viewer, old)).isFalse();
        assertThat(offThreadSend(viewer, old)).isNull();
        assertThat(packetFilter.disconnectedViewers()).isEqualTo(2);
        assertThat(packetFilter.isDisconnecting(viewer, current)).isTrue();
    }

    @Test
    void latePacketsStaySilentAfterTheViewerReconnects() {
        var viewer = new UUID(0, 24);
        var old = new Object();
        var fresh = new Object();
        packetFilter.realms(ignored -> Level.OVERWORLD);
        packetFilter.updateActiveFog(Set.of(Level.OVERWORLD), Map.of());
        assertThat(offThreadSend(viewer, old)).isNull();
        packetFilter.loggedOut(viewer, old);
        assertThat(packetFilter.filterOrDrop(
                        viewer, fresh, chunkPacket(0, 0), true, (target, original) -> List.of(), target -> {}))
                .isEmpty();
        assertThat(packetFilter.isDisconnecting(viewer, old)).isFalse();
        assertThat(packetFilter.isDisconnecting(viewer, fresh)).isFalse();
        assertThat(offThreadSend(viewer, old)).isNull();
        assertThat(packetFilter.offThreadDrops()).isOne();
        assertThat(packetFilter.disconnectedViewers()).isOne();
    }

    @Test
    void logoutDuringFilteringDoesNotReinstallTheDisconnectGuard() {
        var viewer = new UUID(0, 27);
        var connection = new Object();
        assertThat(packetFilter.filterOrDrop(
                        viewer,
                        connection,
                        chunkPacket(0, 0),
                        true,
                        (target, original) -> {
                            packetFilter.loggedOut(viewer, target);
                            throw new IllegalStateException("closed during filtering");
                        },
                        target -> {
                            throw new AssertionError("already logged out");
                        }))
                .isNull();
        assertThat(packetFilter.isDisconnecting(viewer, connection)).isFalse();
        assertThat(packetFilter.disconnectedViewers()).isZero();
    }

    private static ClientboundLevelChunkWithLightPacket chunkPacket(int x, int z) {
        var wire = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
        try {
            wire.writeInt(x);
            wire.writeInt(z);
            wire.writeNbt(new CompoundTag());
            wire.writeVarInt(0); // section bytes
            wire.writeVarInt(0); // block entities
            for (int i = 0; i < 4; i++) wire.writeVarInt(0); // light masks
            wire.writeVarInt(0); // sky light arrays
            wire.writeVarInt(0); // block light arrays
            return ClientboundLevelChunkWithLightPacket.STREAM_CODEC.decode(wire);
        } finally {
            wire.release();
        }
    }

    @Test
    void suppressedEditsAreDeduplicatedPerFactionAndRetriedOnlyAfterScouting() {
        var sight = new VisionGrid(8, 6);
        var pos = new BlockPos(1, 4, 14);
        var delivered = new LongArrayList();

        assertThat(terrain.suppress(sight, 0, pos)).isTrue();
        assertThat(terrain.suppress(sight, 0, pos)).isTrue();
        assertThat(terrain.suppress(sight, 1, pos)).isTrue();
        assertThat(terrain.suppress(sight, 0, new BlockPos(1, 10, 14))).isFalse();
        assertThat(terrain.drainRevealed(0, sight, delivered::add)).isTrue();
        assertThat(delivered.toLongArray()).isEmpty();

        sight.stamp(1, 0, 0);
        assertThat(terrain.suppress(sight, 0, pos)).isFalse();
        assertThat(terrain.drainRevealed(0, sight, missingChunk -> false)).isFalse();
        assertThat(terrain.drainRevealed(0, sight, delivered::add)).isTrue();
        assertThat(terrain.drainRevealed(0, sight, delivered::add)).isTrue();
        assertThat(delivered.toLongArray()).containsExactly(pos.asLong());
        assertThat(terrain.drainRevealed(1, sight, delivered::add)).isTrue();
        assertThat(delivered.toLongArray()).containsExactly(pos.asLong(), pos.asLong());
    }
}
