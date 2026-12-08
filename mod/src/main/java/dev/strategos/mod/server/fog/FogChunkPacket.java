package dev.strategos.mod.server.fog;

import dev.strategos.mod.server.match.MatchSpace;
import io.netty.buffer.Unpooled;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.protocol.game.ClientboundLevelChunkPacketData;
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket;
import net.minecraft.network.protocol.game.ClientboundLightUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundLightUpdatePacketData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;
import org.jspecify.annotations.Nullable;

/** Re-encodes detached sections and metadata using the vanilla 1.21.1 wire format. */
final class FogChunkPacket {
    private FogChunkPacket() {}

    static ClientboundLevelChunkWithLightPacket mask(
            ServerLevel level,
            ClientboundLevelChunkWithLightPacket original,
            boolean[] masked,
            MatchSpace space,
            @Nullable FogTerrainBaseline baseline,
            LongSet dirty) {
        int cx = original.getX();
        int cz = original.getZ();
        ClientboundLevelChunkPacketData data = original.getChunkData();
        LevelChunk detached = new LevelChunk(level, new ChunkPos(cx, cz));
        FriendlyByteBuf source = data.getReadBuffer();
        try {
            LevelChunkSection[] sections = detached.getSections();
            for (int i = 0; i < sections.length; i++) {
                LevelChunkSection section = sections[i];
                section.read(source);
                int y = level.getSectionYFromSectionIndex(i) << 4;
                if (y <= space.maxY() && y + 15 >= space.minY()) {
                    sections[i] = maskSection(section, cx << 4, y, cz << 4, masked, space, baseline, dirty);
                }
            }
        } finally {
            source.release();
        }
        Heightmap.primeHeightmaps(detached, ChunkStatus.FULL.heightmapsAfter());

        var sections = new FriendlyByteBuf(Unpooled.buffer());
        var wire = new RegistryFriendlyByteBuf(Unpooled.buffer(), level.registryAccess());
        try {
            wire.writeInt(cx);
            wire.writeInt(cz);
            var heights = new CompoundTag();
            for (var entry : detached.getHeightmaps()) {
                if (entry.getKey().sendToClient()) {
                    heights.putLongArray(
                            entry.getKey().getSerializationKey(),
                            entry.getValue().getRawData());
                }
            }
            wire.writeNbt(heights);
            ClientboundLevelChunkPacketData.extractChunkData(sections, detached);
            wire.writeVarInt(sections.readableBytes());
            wire.writeBytes(sections);
            writeEntities(data, cx, cz, wire, masked, space, dirty);
            writeLight(wire, original.getLightData(), level, space, masked);
            return ClientboundLevelChunkWithLightPacket.STREAM_CODEC.decode(wire);
        } finally {
            sections.release();
            wire.release();
        }
    }

    private static LevelChunkSection maskSection(
            LevelChunkSection section,
            int minX,
            int minY,
            int minZ,
            boolean[] masked,
            MatchSpace space,
            @Nullable FogTerrainBaseline baseline,
            LongSet dirty) {
        // Replacing entries in a decoded palette leaves its unreferenced states on the wire.
        BlockState first = masked[0] && minY >= space.minY()
                ? baselineState(baseline, minX, minY, minZ)
                : section.getBlockState(0, 0, 0);
        var states =
                new PalettedContainer<>(Block.BLOCK_STATE_REGISTRY, first, PalettedContainer.Strategy.SECTION_STATES);
        for (int y = 0; y < 16; y++) {
            int worldY = minY + y;
            boolean inArenaY = worldY >= space.minY() && worldY <= space.maxY();
            for (int z = 0; z < 16; z++) {
                for (int x = 0; x < 16; x++) {
                    BlockState live = section.getBlockState(x, y, z);
                    BlockState projected = inArenaY && masked[(z << 4) | x]
                            ? baselineState(baseline, minX + x, worldY, minZ + z)
                            : live;
                    if (!projected.equals(live)) dirty.add(BlockPos.asLong(minX + x, worldY, minZ + z));
                    states.getAndSetUnchecked(x, y, z, projected);
                }
            }
        }
        return new LevelChunkSection(states, section.getBiomes());
    }

    private static BlockState baselineState(@Nullable FogTerrainBaseline baseline, int x, int y, int z) {
        return baseline == null ? Blocks.AIR.defaultBlockState() : baseline.state(x, y, z);
    }

    private record EntityTag(
            int packedXZ,
            int y,
            BlockEntityType<?> type,
            @Nullable CompoundTag tag) {}

    private static void writeEntities(
            ClientboundLevelChunkPacketData data,
            int cx,
            int cz,
            RegistryFriendlyByteBuf wire,
            boolean[] masked,
            MatchSpace space,
            LongSet dirty) {
        List<EntityTag> entities = new ArrayList<>();
        data.getBlockEntitiesTagsConsumer(cx, cz).accept((pos, type, tag) -> {
            int x = pos.getX() & 15;
            int y = pos.getY();
            int z = pos.getZ() & 15;
            if (y >= space.minY() && y <= space.maxY() && masked[(z << 4) | x]) {
                dirty.add(pos.asLong());
            } else {
                entities.add(new EntityTag((x << 4) | z, y, type, tag));
            }
        });
        wire.writeVarInt(entities.size());
        for (EntityTag entity : entities) {
            wire.writeByte(entity.packedXZ());
            wire.writeShort(entity.y());
            ByteBufCodecs.registry(Registries.BLOCK_ENTITY_TYPE).encode(wire, entity.type());
            wire.writeNbt(entity.tag());
        }
    }

    static ClientboundLightUpdatePacket maskLight(
            ServerLevel level, MatchSpace space, ClientboundLightUpdatePacket original, boolean[] masked) {
        var wire = new FriendlyByteBuf(Unpooled.buffer());
        try {
            wire.writeVarInt(original.getX());
            wire.writeVarInt(original.getZ());
            writeLight(wire, original.getLightData(), level, space, masked);
            return ClientboundLightUpdatePacket.STREAM_CODEC.decode(wire);
        } finally {
            wire.release();
        }
    }

    private static void writeLight(
            FriendlyByteBuf wire,
            ClientboundLightUpdatePacketData source,
            ServerLevel level,
            MatchSpace space,
            boolean[] masked) {
        int minSection = level.getLightEngine().getMinLightSection();
        LightLayers sky = projectLayers(
                source.getSkyYMask(), source.getEmptySkyYMask(), source.getSkyUpdates(), minSection, space, masked);
        LightLayers block = projectLayers(
                source.getBlockYMask(),
                source.getEmptyBlockYMask(),
                source.getBlockUpdates(),
                minSection,
                space,
                masked);
        wire.writeBitSet(sky.present());
        wire.writeBitSet(block.present());
        wire.writeBitSet(sky.empty());
        wire.writeBitSet(block.empty());
        writeLayers(wire, sky.updates());
        writeLayers(wire, block.updates());
    }

    private record LightLayers(BitSet present, BitSet empty, List<byte[]> updates) {}

    private static LightLayers projectLayers(
            BitSet sections,
            BitSet emptySections,
            List<byte[]> layers,
            int minSection,
            MatchSpace space,
            boolean[] masked) {
        BitSet present = new BitSet();
        BitSet empty = (BitSet) emptySections.clone();
        List<byte[]> updates = new ArrayList<>(layers.size());
        int layer = 0;
        for (int i = sections.nextSetBit(0); i >= 0; i = sections.nextSetBit(i + 1)) {
            byte[] data = layers.get(layer++);
            int minY = (minSection + i) << 4;
            if (minY <= space.maxY() && minY + 15 >= space.minY()) {
                data = data.clone();
                for (int y = Math.max(minY, space.minY()); y <= Math.min(minY + 15, space.maxY()); y++) {
                    int offset = (y - minY) << 8;
                    for (int column = 0; column < masked.length; column++) {
                        if (!masked[column]) continue;
                        int nibble = offset + column;
                        data[nibble >> 1] &= (byte) ((nibble & 1) == 0 ? 0xF0 : 0x0F);
                    }
                }
                if (allZero(data)) {
                    empty.set(i);
                    continue;
                }
            }
            present.set(i);
            updates.add(data);
        }
        return new LightLayers(present, empty, updates);
    }

    private static boolean allZero(byte[] data) {
        for (byte value : data) {
            if (value != 0) return false;
        }
        return true;
    }

    private static void writeLayers(FriendlyByteBuf wire, List<byte[]> layers) {
        wire.writeVarInt(layers.size());
        for (byte[] data : layers) wire.writeByteArray(data);
    }
}
