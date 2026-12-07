package dev.strategos.mod.server.world;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.gson.JsonParser;
import dev.strategos.core.content.RawTemplate;
import dev.strategos.core.content.TemplateProblem;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.sim.world.WritePriority;
import dev.strategos.core.sim.world.WriteScheduler;
import dev.strategos.core.sim.world.WriteSite;
import dev.strategos.mod.server.content.ServerTemplates;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.Blocks;
import org.assertj.core.groups.Tuple;
import org.junit.jupiter.api.Test;

/** The scheduler may interleave a building's burst between a marker's placement and removal. */
class TreasureWriteGuardTest {
    private static final RegistryAccess REGISTRIES =
            RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);

    @Test
    void aConstructionBurstKeepsItsBlockAndProtectionWhenOldMarkerOperationsDrain() {
        var queue = new WriteScheduler<Runnable>();
        var marker = new WriteSite(1, -1);
        var builder = new WriteSite(1, 5);
        var owner = new AtomicInteger();
        var active = new AtomicInteger(7);
        int markerOwner = TreasureWriteGuard.ownerFor(7);
        Runnable spawn = () -> {
            if (TreasureWriteGuard.place(active.get() == 7, owner.get(), true, true)) owner.set(markerOwner);
        };
        Runnable pickup = () -> {
            if (TreasureWriteGuard.remove(1, markerOwner, 1, owner.get(), true)) owner.set(0);
        };
        queue.enqueue(marker, WritePriority.COSMETIC, spawn);
        queue.drain(0, 1, (site, write) -> write.run());
        assertThat(owner).hasValue(markerOwner);
        active.set(0);
        queue.enqueue(marker, WritePriority.COSMETIC, pickup);
        queue.enqueue(marker, WritePriority.COSMETIC, spawn);
        queue.enqueue(builder, WritePriority.CONSTRUCTION, () -> owner.set(5000));
        for (int t = 1; t < 14; t++) queue.drain(t, 1, (site, write) -> write.run());
        assertThat(queue.pending()).isZero();
        assertThat(owner).hasValue(5000);
    }

    @Test
    void bothTheMatchingOwnerAndMarkerBlockAreRequiredForRemoval() {
        assertThat(TreasureWriteGuard.remove(1, -7, 1, -7, true)).isTrue();
        assertThat(TreasureWriteGuard.remove(1, -7, 2, -7, true)).isFalse();
        assertThat(TreasureWriteGuard.remove(1, -7, 1, -7, false)).isFalse();
        assertThat(TreasureWriteGuard.remove(1, -7, 1, 7, true)).isFalse();
        assertThat(TreasureWriteGuard.place(false, 0, true, true)).isFalse();
        assertThat(TreasureWriteGuard.place(true, 0, true, false)).isFalse();
        assertThat(TreasureWriteGuard.place(true, 0, false, true)).isFalse();
    }

    @Test
    void tryStateParsesRegisteredBlocksAndSkipsUnknownOnes() {
        BlockWriter writer = new BlockWriter(64, 64);
        assertThat(writer.tryState("minecraft:heavy_weighted_pressure_plate"))
                .isEqualTo(Blocks.HEAVY_WEIGHTED_PRESSURE_PLATE.defaultBlockState());
        assertThat(writer.tryState("minecraft:no_such_treasure_block")).isNull();
        assertThat(writer.tryState("minecraft:no_such_treasure_block")).isNull();
        assertThat(writer.tryState("not a valid block[")).isNull();
    }

    @Test
    void serverTemplatesValidatesTreasureBlockAgainstBlockRegistry() {
        ServerTemplates server = new ServerTemplates();
        var unknown = treasureRaw("t:treasure/unknown", "treasure/unknown.json", "minecraft:no_such_treasure_block");
        ServerTemplates.Outcome rejected =
                server.load(List.of(unknown), List.of(), List.of(), REGISTRIES, List.of(), Map.of());
        assertThat(rejected.accepted()).isFalse();
        assertThat(rejected.problems())
                .extracting(TemplateProblem::file, TemplateProblem::pointer)
                .containsExactly(Tuple.tuple("treasure/unknown.json", "/Treasure/block"));

        var caveAir = treasureRaw("t:treasure/air", "treasure/air.json", "minecraft:cave_air");
        ServerTemplates.Outcome airRejected =
                server.load(List.of(caveAir), List.of(), List.of(), REGISTRIES, List.of(), Map.of());
        assertThat(airRejected.accepted()).isFalse();
        assertThat(airRejected.problems())
                .extracting(TemplateProblem::file, TemplateProblem::pointer)
                .containsExactly(Tuple.tuple("treasure/air.json", "/Treasure/block"));

        var valid = treasureRaw("t:treasure/valid", "treasure/valid.json", "minecraft:heavy_weighted_pressure_plate");
        ServerTemplates.Outcome accepted =
                server.load(List.of(valid), List.of(), List.of(), REGISTRIES, List.of(), Map.of());
        assertThat(accepted.accepted()).isTrue();
        assertThat(accepted.problems()).isEmpty();
    }

    private static RawTemplate treasureRaw(String id, String file, String block) {
        String json = """
                {
                  "Identity": { "name": "test.treasure", "icon": "minecraft:iron_ingot", "classes": "Treasure" },
                  "Treasure": { "resource": "iron", "amount": 50, "block": "%s" }
                }
                """.formatted(block);
        return new RawTemplate(
                new TemplateId(id), file, JsonParser.parseString(json).getAsJsonObject());
    }
}
