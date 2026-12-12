package dev.strategos.mod.server.fog;

import com.mojang.serialization.Codec;
import dev.strategos.mod.server.match.MatchSpace;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.core.SectionPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainer;

/** Match-start blocks in independent palettes. The palettes never escape or change after construction. */
public final class FogTerrainBaseline {
    private static final BlockState AIR = Blocks.AIR.defaultBlockState();
    private static final Codec<PalettedContainer<BlockState>> PALETTE = PalettedContainer.codecRW(
            Block.BLOCK_STATE_REGISTRY, BlockState.CODEC, PalettedContainer.Strategy.SECTION_STATES, AIR);

    private final Long2ObjectOpenHashMap<PalettedContainer<BlockState>> sections;

    private FogTerrainBaseline(Long2ObjectOpenHashMap<PalettedContainer<BlockState>> sections) {
        this.sections = sections;
    }

    public static FogTerrainBaseline capture(ServerLevel level, MatchSpace space) {
        var sections = new Long2ObjectOpenHashMap<PalettedContainer<BlockState>>();
        int minX = space.origin().getX();
        int minZ = space.origin().getZ();
        int maxX = minX + space.sizeX() - 1;
        int maxZ = minZ + space.sizeZ() - 1;
        int minY = Math.max(space.minY(), level.getMinBuildHeight());
        int maxY = Math.min(space.maxY(), level.getMaxBuildHeight() - 1);
        for (int cz = minZ >> 4; cz <= maxZ >> 4; cz++) {
            for (int cx = minX >> 4; cx <= maxX >> 4; cx++) {
                LevelChunk chunk = level.getChunkSource().getChunkNow(cx, cz);
                // Missing sections use the air baseline. Never sample live terrain after match start.
                if (chunk == null) continue;
                for (int cy = minY >> 4; cy <= maxY >> 4; cy++) {
                    LevelChunkSection section = chunk.getSection(level.getSectionIndexFromSectionY(cy));
                    if (!section.getStates().maybeHas(state -> !state.equals(AIR))) continue;
                    var palette = new PalettedContainer<>(
                            Block.BLOCK_STATE_REGISTRY, AIR, PalettedContainer.Strategy.SECTION_STATES);
                    for (int y = Math.max(minY, cy << 4); y <= Math.min(maxY, (cy << 4) + 15); y++) {
                        for (int z = Math.max(minZ, cz << 4); z <= Math.min(maxZ, (cz << 4) + 15); z++) {
                            for (int x = Math.max(minX, cx << 4); x <= Math.min(maxX, (cx << 4) + 15); x++) {
                                BlockState state = section.getBlockState(x & 15, y & 15, z & 15);
                                if (!state.equals(AIR)) palette.getAndSetUnchecked(x & 15, y & 15, z & 15, state);
                            }
                        }
                    }
                    sections.put(SectionPos.asLong(cx, cy, cz), palette);
                }
            }
        }
        return new FogTerrainBaseline(sections);
    }

    public BlockState state(int x, int y, int z) {
        var palette = sections.get(SectionPos.asLong(x >> 4, y >> 4, z >> 4));
        return palette == null ? AIR : palette.get(x & 15, y & 15, z & 15);
    }

    public ListTag save() {
        ListTag result = new ListTag();
        for (var entry : sections.long2ObjectEntrySet()) {
            var tag = new CompoundTag();
            tag.putLong("section", entry.getLongKey());
            tag.put(
                    "states",
                    PALETTE.encodeStart(NbtOps.INSTANCE, entry.getValue()).getOrThrow());
            result.add(tag);
        }
        return result;
    }

    public static FogTerrainBaseline load(ListTag tags) {
        var sections = new Long2ObjectOpenHashMap<PalettedContainer<BlockState>>();
        for (int i = 0; i < tags.size(); i++) {
            CompoundTag entry = tags.getCompound(i);
            if (!entry.contains("section", Tag.TAG_LONG) || !entry.contains("states", Tag.TAG_COMPOUND)) {
                throw new IllegalArgumentException("invalid fog terrain section");
            }
            long section = entry.getLong("section");
            var states =
                    PALETTE.parse(NbtOps.INSTANCE, entry.getCompound("states")).getOrThrow();
            if (sections.putIfAbsent(section, states) != null) {
                throw new IllegalArgumentException("duplicate fog terrain section");
            }
        }
        return new FogTerrainBaseline(sections);
    }
}
