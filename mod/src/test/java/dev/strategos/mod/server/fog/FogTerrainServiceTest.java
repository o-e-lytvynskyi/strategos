package dev.strategos.mod.server.fog;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.sim.vision.VisionGrid;
import dev.strategos.mod.server.match.MatchSpace;
import io.netty.buffer.Unpooled;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.core.BlockPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.protocol.game.ClientboundBundlePacket;
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class FogTerrainServiceTest {
    private final MatchSpace space = new MatchSpace(Level.OVERWORLD, new BlockPos(-3, 4, 14), 8, 6, 4, 9);
    private final FogTerrainService terrain = new FogTerrainService(space, 2, null);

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
        long failures = FogTerrainService.filterFailures();

        var result = FogTerrainService.filterOrDrop(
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
        assertThat(FogTerrainService.filterFailures()).isEqualTo(failures + 1);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void offThreadTerrainDropsAndDisconnectsWithoutRunningTheFilter(boolean bundled) {
        var chunk = chunkPacket(0, 0);
        var packet = bundled ? new ClientboundBundlePacket(List.of(chunk)) : chunk;
        var disconnects = new AtomicInteger();
        var filterCalls = new AtomicInteger();
        long bypasses = FogTerrainService.offThreadBypasses();

        var result = FogTerrainService.filterOrDrop(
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
        assertThat(FogTerrainService.offThreadBypasses()).isEqualTo(bypasses + 1);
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
