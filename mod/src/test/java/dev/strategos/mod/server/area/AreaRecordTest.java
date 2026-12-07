package dev.strategos.mod.server.area;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.mojang.serialization.DataResult;
import dev.strategos.core.sim.space.ChunkMask;
import dev.strategos.mod.server.match.MatchRegionIndex;
import dev.strategos.mod.server.persist.NbtBridge;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

/** L2 tests for {@link AreaRecord}, {@link AreaData}, {@link AreaRegistry}, and cursor ordering. */
class AreaRecordTest {
    private static AreaShape lShape(int ox, int oz) {
        return new AreaShape(ox, oz, ChunkMask.of(8, 8, (cx, cz) -> cx < 2 || cz < 2));
    }

    @Test
    void recordCodecRoundTripsAndRejectsInvalidValues() {
        AreaShape shape = lShape(-3, 5);
        for (AreaState state : AreaState.values()) {
            int cursor = state == AreaState.CLAIMING ? 7 : shape.chunkCount();
            AreaRecord record = new AreaRecord(4, "valley_1", Level.OVERWORLD, shape, state, cursor);
            Tag tag = NbtBridge.encode(AreaRecord.CODEC, record);
            AreaRecord decoded = NbtBridge.decode(AreaRecord.CODEC, tag).getOrThrow();
            assertThat(decoded).isEqualTo(record);
        }

        CompoundTag badId = (CompoundTag) NbtBridge.encode(
                AreaRecord.CODEC, new AreaRecord(1, "valley", Level.OVERWORLD, shape, AreaState.CLAIMING, 0));
        badId.putInt("id", 0);
        DataResult<AreaRecord> badIdResult = NbtBridge.decode(AreaRecord.CODEC, badId);
        assertThat(badIdResult.error()).isPresent();

        CompoundTag badCursor = (CompoundTag) NbtBridge.encode(
                AreaRecord.CODEC, new AreaRecord(1, "valley", Level.OVERWORLD, shape, AreaState.CLAIMING, 0));
        badCursor.putInt("pregenCursor", shape.chunkCount() + 1);
        assertThat(NbtBridge.decode(AreaRecord.CODEC, badCursor).error()).isPresent();

        CompoundTag badName = (CompoundTag) NbtBridge.encode(
                AreaRecord.CODEC, new AreaRecord(1, "valley", Level.OVERWORLD, shape, AreaState.CLAIMING, 0));
        badName.putString("name", "Bad-Name");
        assertThat(NbtBridge.decode(AreaRecord.CODEC, badName).error()).isPresent();
    }

    @Test
    void areaDataRoundTripsRecordsIdsAndCursorAndQuarantinesCorruptTag() {
        AreaData data = new AreaData();
        int id1 = data.allocateId();
        int id2 = data.allocateId();
        AreaShape shape = lShape(10, 20);
        data.put(new AreaRecord(id1, "alpha", Level.OVERWORLD, shape, AreaState.CLAIMING, 11));
        data.put(new AreaRecord(id2, "beta", Level.NETHER, shape, AreaState.READY, shape.chunkCount()));

        CompoundTag saved = data.save(new CompoundTag(), RegistryAccess.EMPTY);
        AreaData loaded = AreaData.load(saved, RegistryAccess.EMPTY);

        assertThat(loaded.quarantineReason()).isNull();
        assertThat(loaded.records()).containsExactlyElementsOf(data.records());
        assertThat(loaded.record(id1).pregenCursor()).isEqualTo(11);
        assertThat(loaded.allocateId()).as("ids are never reused").isEqualTo(3);

        CompoundTag corrupt = data.save(new CompoundTag(), RegistryAccess.EMPTY);
        corrupt.put("records", StringTag.valueOf("not a list"));
        AreaData quarantined = AreaData.load(corrupt, RegistryAccess.EMPTY);
        assertThat(quarantined.quarantineReason()).contains("do not decode");
        assertThat(quarantined.save(new CompoundTag(), RegistryAccess.EMPTY)).isEqualTo(corrupt);
        quarantined.setDirty();
        assertThat(quarantined.isDirty()).isFalse();
        assertThatThrownBy(quarantined::allocateId).hasMessageContaining("quarantined");
    }

    @Test
    void cursorOrderVisitsMaskChunksInAscendingBitOrder() {
        AreaShape shape =
                new AreaShape(4, 8, ChunkMask.of(8, 8, (cx, cz) -> (cx == 0 && cz >= 5) || (cx == 3 && cz <= 1)));
        List<ChunkPos> ordered = shape.orderedChunks();

        assertThat(ordered)
                .containsExactly(
                        new ChunkPos(4, 13),
                        new ChunkPos(4, 14),
                        new ChunkPos(4, 15),
                        new ChunkPos(7, 8),
                        new ChunkPos(7, 9));
        assertThat(ordered).hasSize(shape.chunkCount());
    }

    @Test
    void registryClaimsReleasesKeepsHistoryAndFreesNameAndChunks() {
        Map<ResourceKey<Level>, MatchRegionIndex> indices = new HashMap<>();
        AreaRegistry registry = AreaRegistry.inMemory(l -> indices.computeIfAbsent(l, k -> new MatchRegionIndex()));
        AreaShape shape = new AreaShape(0, 0, ChunkMask.full(8, 8));

        AreaRecord claimed = registry.claim(Level.OVERWORLD, "valley", shape);
        assertThat(claimed.id()).isEqualTo(1);
        assertThat(claimed.state()).isEqualTo(AreaState.CLAIMING);
        assertThat(indices.get(Level.OVERWORLD).areaAt(0, 0)).isEqualTo(1);

        // Duplicate live name refused, different level same coords allowed if different name.
        assertThatThrownBy(() -> registry.claim(Level.OVERWORLD, "valley", new AreaShape(20, 0, ChunkMask.full(8, 8))))
                .isInstanceOf(AreaShapes.Refusal.class)
                .hasMessageContaining("already exists");
        AreaRecord nether = registry.claim(Level.NETHER, "nether_valley", shape);
        assertThat(nether.id()).isEqualTo(2);

        // Cannot release while CLAIMING.
        assertThatThrownBy(() -> registry.release("valley"))
                .isInstanceOf(AreaShapes.Refusal.class)
                .hasMessageContaining("CLAIMING");

        registry.updateCursor(1, 5);
        assertThat(registry.byId(1).pregenCursor()).isEqualTo(5);

        registry.markReady(1);
        assertThat(registry.byId(1).state()).isEqualTo(AreaState.READY);
        assertThat(registry.byId(1).pregenCursor()).isEqualTo(64);

        AreaRecord released = registry.release("valley");
        assertThat(released.state()).isEqualTo(AreaState.RELEASED);
        assertThat(registry.byName("valley")).isNull();
        assertThat(registry.all()).extracting(AreaRecord::id).containsExactly(1, 2);
        assertThat(indices.get(Level.OVERWORLD).areaAt(0, 0)).isNull();

        // Name and chunks are now free for a new claim.
        AreaRecord reclaimed = registry.claim(Level.OVERWORLD, "valley", shape);
        assertThat(reclaimed.id()).isEqualTo(3);
        assertThat(registry.all()).extracting(AreaRecord::id).containsExactly(1, 2, 3);
    }
}
