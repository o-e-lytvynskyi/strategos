package dev.strategos.mod.server.fog;

import dev.strategos.core.sim.vision.VisionGrid;
import dev.strategos.mod.server.match.MatchSpace;
import io.netty.buffer.Unpooled;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collections;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.protocol.game.ClientboundLevelChunkPacketData;
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.DataLayer;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.LightChunkGetter;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.ticks.ProtoChunkTicks;
import org.jspecify.annotations.Nullable;

/** Re-encodes detached sections and metadata using the vanilla 1.21.1 wire format. */
final class FogChunkPacket {
    private FogChunkPacket() {}

    static ClientboundLevelChunkWithLightPacket mask(
            ServerLevel level,
            ClientboundLevelChunkWithLightPacket original,
            FogTerrainService terrain,
            @Nullable VisionGrid sight,
            MatchSpace space,
            @Nullable FogTerrainBaseline baseline,
            LongSet dirty) {
        int cx = original.getX();
        int cz = original.getZ();
        boolean @Nullable [] masked = terrain.columns(sight, cx, cz);
        ClientboundLevelChunkPacketData data = original.getChunkData();
        LevelChunk detached = new LevelChunk(level, new ChunkPos(cx, cz));
        FriendlyByteBuf source = data.getReadBuffer();
        try {
            LevelChunkSection[] sections = detached.getSections();
            for (int i = 0; i < sections.length; i++) {
                LevelChunkSection section = sections[i];
                section.read(source);
                int y = level.getSectionYFromSectionIndex(i) << 4;
                if (masked != null && y <= space.maxY() && y + 15 >= space.minY()) {
                    sections[i] = maskSection(section, cx << 4, y, cz << 4, masked, space, baseline, dirty);
                }
            }
        } finally {
            source.release();
        }
        if (masked != null) Heightmap.primeHeightmaps(detached, ChunkStatus.FULL.heightmapsAfter());

        var sections = new FriendlyByteBuf(Unpooled.buffer());
        var wire = new RegistryFriendlyByteBuf(Unpooled.buffer(), level.registryAccess());
        try {
            wire.writeInt(cx);
            wire.writeInt(cz);
            if (masked == null) {
                data.write(wire);
            } else {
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
            }
            writeLight(wire, level, detached, terrain, sight, space, baseline);
            return ClientboundLevelChunkWithLightPacket.STREAM_CODEC.decode(wire);
        } finally {
            sections.release();
            wire.release();
        }
    }

    /** Returns the input packet only if the center and its light halo are fully visible. */
    static @Nullable ClientboundLevelChunkWithLightPacket unmaskedPacket(
            ClientboundLevelChunkWithLightPacket original, FogTerrainService terrain, @Nullable VisionGrid sight) {
        return terrain.hasMaskedLightColumns(sight, original.getX(), original.getZ()) ? null : original;
    }

    private static LevelChunkSection maskSection(
            LevelChunkSection section,
            int minX,
            int minY,
            int minZ,
            boolean[] masked,
            MatchSpace space,
            @Nullable FogTerrainBaseline baseline,
            @Nullable LongSet dirty) {
        // Replacing entries in a decoded palette leaves its unreferenced states on the wire.
        BlockState first = masked[0] && minY >= space.minY() && minY <= space.maxY()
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
                    if (dirty != null && !projected.equals(live))
                        dirty.add(BlockPos.asLong(minX + x, worldY, minZ + z));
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

    /** Lights the projected chunk and its one-chunk halo without consulting the live light engine. */
    private static void writeLight(
            FriendlyByteBuf wire,
            ServerLevel level,
            LevelChunk center,
            FogTerrainService terrain,
            @Nullable VisionGrid sight,
            MatchSpace space,
            @Nullable FogTerrainBaseline baseline) {
        var projected = new LightView(center);
        ChunkPos pos = center.getPos();
        var biomes = level.registryAccess().registryOrThrow(Registries.BIOME);
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                if (dx == 0 && dz == 0) continue;
                int cx = pos.x + dx;
                int cz = pos.z + dz;
                var live = level.getChunkSource().getChunkNow(cx, cz);
                if (live == null) continue;
                // ProtoChunk copies the array. Unmasked sections are read-only on the server thread.
                var detached = new ProtoChunk(
                        live.getPos(),
                        UpgradeData.EMPTY,
                        live.getSections(),
                        new ProtoChunkTicks<>(),
                        new ProtoChunkTicks<>(),
                        projected,
                        biomes,
                        null);
                boolean @Nullable [] mask = terrain.columns(sight, cx, cz);
                if (mask != null) {
                    int first = detached.getSectionIndex(space.minY());
                    int last = detached.getSectionIndex(space.maxY());
                    for (int i = Math.max(0, first); i <= Math.min(last, detached.getSectionsCount() - 1); i++) {
                        int y = detached.getSectionYFromSectionIndex(i) << 4;
                        detached.getSections()[i] =
                                maskSection(live.getSection(i), cx << 4, y, cz << 4, mask, space, baseline, null);
                    }
                }
                projected.chunks[(dz + 1) * 3 + dx + 1] = detached;
            }
        }
        boolean hasSky = level.dimensionType().hasSkyLight();
        var engine = new LevelLightEngine(projected, true, hasSky);
        for (var chunk : projected.chunks) {
            if (chunk == null) continue;
            engine.setLightEnabled(chunk.getPos(), true);
            if (hasSky) chunk.initializeLightSources();
        }
        for (var chunk : projected.chunks) {
            if (chunk == null) continue;
            for (int i = 0; i < chunk.getSectionsCount(); i++) {
                if (!chunk.getSection(i).hasOnlyAir()) {
                    engine.updateSectionStatus(
                            SectionPos.of(chunk.getPos(), chunk.getSectionYFromSectionIndex(i)), false);
                }
            }
        }
        for (var chunk : projected.chunks) {
            if (chunk != null) engine.propagateLightSources(chunk.getPos());
        }
        engine.runLightUpdates();

        var sky = hasSky ? new LightLayers(engine, pos, LightLayer.SKY) : new LightLayers();
        var block = new LightLayers(engine, pos, LightLayer.BLOCK);
        wire.writeBitSet(sky.present);
        wire.writeBitSet(block.present);
        wire.writeBitSet(sky.empty);
        wire.writeBitSet(block.empty);
        wire.writeCollection(sky.updates, (buf, data) -> buf.writeByteArray(data));
        wire.writeCollection(block.updates, (buf, data) -> buf.writeByteArray(data));
    }

    private static final class LightLayers {
        private final BitSet present = new BitSet();
        private final BitSet empty = new BitSet();
        private final List<byte[]> updates = new ArrayList<>();

        private LightLayers() {}

        private LightLayers(LevelLightEngine engine, ChunkPos pos, LightLayer kind) {
            var listener = engine.getLayerListener(kind);
            // A missing sky section repeats the bottom layer of the closest stored section above it.
            DataLayer implicitSky = new DataLayer(15);
            boolean needsSkyRepeat = false;
            for (int i = engine.getLightSectionCount() - 1; i >= 0; i--) {
                var section = SectionPos.of(pos, engine.getMinLightSection() + i);
                var layer = listener.getDataLayerData(section);
                if (kind == LightLayer.SKY) {
                    if (layer != null) {
                        implicitSky = layer;
                        needsSkyRepeat = true;
                    } else {
                        if (needsSkyRepeat) implicitSky = repeatBottom(implicitSky);
                        needsSkyRepeat = false;
                        layer = implicitSky;
                    }
                }
                if (layer == null || layer.isEmpty()) {
                    empty.set(i);
                } else {
                    present.set(i);
                    updates.add(layer.getData());
                }
            }
            Collections.reverse(updates); // Masks index the wire layers in ascending section order.
        }

        private static DataLayer repeatBottom(DataLayer source) {
            if (source.isDefinitelyHomogenous()) return source;
            var layer = new DataLayer();
            for (int z = 0; z < 16; z++) {
                for (int x = 0; x < 16; x++) {
                    int light = source.get(x, 0, z);
                    if (light > 0) {
                        for (int y = 0; y < 16; y++) layer.set(x, y, z, light);
                    }
                }
            }
            return layer;
        }
    }

    /** Detached block queries used for NeoForge's position-sensitive light and occlusion hooks. */
    private static final class LightView implements LightChunkGetter, BlockGetter {
        private final LevelChunk center;
        private final @Nullable ChunkAccess[] chunks = new ChunkAccess[9];

        private LightView(LevelChunk center) {
            this.center = center;
            chunks[4] = center;
        }

        @Override
        public @Nullable ChunkAccess getChunkForLighting(int x, int z) {
            int dx = x - center.getPos().x;
            int dz = z - center.getPos().z;
            return Math.abs(dx) <= 1 && Math.abs(dz) <= 1 ? chunks[(dz + 1) * 3 + dx + 1] : null;
        }

        @Override
        public BlockGetter getLevel() {
            return this;
        }

        @Override
        public int getHeight() {
            return center.getHeight();
        }

        @Override
        public int getMinBuildHeight() {
            return center.getMinBuildHeight();
        }

        @Override
        public BlockState getBlockState(BlockPos pos) {
            var chunk = getChunkForLighting(pos.getX() >> 4, pos.getZ() >> 4);
            return chunk == null ? Blocks.BEDROCK.defaultBlockState() : chunk.getBlockState(pos);
        }

        @Override
        public FluidState getFluidState(BlockPos pos) {
            return getBlockState(pos).getFluidState();
        }

        @Override
        public @Nullable BlockEntity getBlockEntity(BlockPos pos) {
            return null;
        }
    }
}
