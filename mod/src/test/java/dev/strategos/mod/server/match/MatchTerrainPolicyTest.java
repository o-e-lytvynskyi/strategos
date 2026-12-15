package dev.strategos.mod.server.match;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.sim.MatchLifecycle;
import dev.strategos.core.sim.space.ChunkMask;
import dev.strategos.mod.server.persist.RegistryData;
import dev.strategos.mod.server.world.ArenaPolicy;
import dev.strategos.mod.server.world.OpenWorldPolicy;
import dev.strategos.mod.server.world.RegionPolicy;
import java.nio.file.Path;
import java.util.Objects;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class MatchTerrainPolicyTest {
    @Test
    void onlyArenasAndGameTestRegionsMaskTerrain() {
        assertThat(MatchRegistry.masksTerrain(RegionPolicy.INSTANCE, MatchSource.GENERATED))
                .isFalse();
        assertThat(MatchRegistry.masksTerrain(ArenaPolicy.INSTANCE, MatchSource.GENERATED))
                .isTrue();
        assertThat(MatchRegistry.masksTerrain(RegionPolicy.INSTANCE, MatchSource.GAMETEST))
                .isTrue();
        assertThat(MatchRegistry.masksTerrain(OpenWorldPolicy.INSTANCE, MatchSource.GENERATED))
                .isFalse();
        assertThat(MatchRegistry.masksTerrain(OpenWorldPolicy.INSTANCE, MatchSource.GAMETEST))
                .isFalse();
    }

    @ParameterizedTest
    @CsvSource({
        "GENERATED,false,false,false,false",
        "GENERATED,true,false,false,true",
        "GAMETEST,false,false,false,true",
        "GENERATED,true,true,true,false",
        "GAMETEST,true,true,true,false",
        "GENERATED,true,true,false,false",
        "GENERATED,true,false,true,false"
    })
    void creationAndRestoreUseTheSamePolicy(
            MatchSource source, boolean onMap, boolean area, boolean hasMask, boolean masked, @TempDir Path dir) {
        var registry = OfflineMatchFixture.registry(dir);
        // A generated region outside the overworld never needs the server's arena world settings.
        var space = new MatchSpace(
                Level.NETHER, new BlockPos(0, 4, 0), 16, 16, 4, 15, hasMask ? ChunkMask.full(1, 1) : null);
        Integer areaId = area ? 1 : null;
        var fixture = OfflineMatchFixture.runtime(registry, space, new RegistryData());
        var id = fixture.id();
        var core = Objects.requireNonNull(fixture.core());
        var data = Objects.requireNonNull(fixture.data());
        var map = onMap ? ResourceLocation.parse("strategos:test") : null;
        var created = registry.runtime(id, space, source, FaultPolicy.CONTAIN, true, core, data, map, areaId);
        var record = new MatchRecord(
                id,
                space,
                1L,
                MatchLifecycle.RUNNING,
                source,
                1L,
                Optional.empty(),
                Optional.ofNullable(map).map(ResourceLocation::toString),
                Optional.ofNullable(areaId));
        var restored = registry.persistence().restoredRuntime(registry, record, core, data);
        assertThat(created.fogTerrain() != null).isEqualTo(masked);
        assertThat(restored.fogTerrain() != null).isEqualTo(masked);
        assertThat(registry.persistence()
                        .restoredRuntime(registry, record, null, null)
                        .fogTerrain())
                .isNull();
    }
}
