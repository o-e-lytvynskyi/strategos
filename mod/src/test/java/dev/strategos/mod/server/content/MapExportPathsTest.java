package dev.strategos.mod.server.content;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

final class MapExportPathsTest {
    @Test
    void nestedIdsShareTheManifestAndTileParent(@TempDir Path world) throws IOException {
        MapExportPaths paths = new MapExportPaths(world);
        ResourceLocation id = ResourceLocation.fromNamespaceAndPath("test", "biome/arena");
        Path expected = world.toRealPath().resolve(Path.of("strategos", "maps", "test", "biome"));

        assertThat(paths.manifest(id)).isEqualTo(expected.resolve("arena.json"));
        assertThat(paths.tile(id, 0, 0)).isEqualTo(expected.resolve(Path.of("arena", "x0_z0.nbt")));
        assertThat(paths.report(id)).isEqualTo(expected.resolve(Path.of("arena", "@validation.json")));
    }

    @Test
    void rejectsAmbiguousIdentifiersOnEveryPlatform(@TempDir Path world) throws IOException {
        MapExportPaths paths = new MapExportPaths(world);
        for (String path : List.of("", "/arena", "arena/", "a//b", "a/./b", "../arena", "arena.", "a/nul.map")) {
            ResourceLocation id = ResourceLocation.fromNamespaceAndPath("test", path);
            assertThatThrownBy(() -> paths.manifest(id))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("unsafe map path");
        }
        ResourceLocation id = ResourceLocation.fromNamespaceAndPath("..", "arena");
        assertThatThrownBy(() -> paths.tile(id, 0, 0)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @EnabledOnOs({OS.LINUX, OS.MAC})
    void rejectsAliasesForManifestTilesReportAndMapRoot(@TempDir Path parent) throws IOException {
        Path world = Files.createDirectory(parent.resolve("world"));
        Path outside = Files.createDirectory(parent.resolve("outside"));
        Path outsideFile = Files.writeString(outside.resolve("target"), "outside");
        MapExportPaths paths = new MapExportPaths(world);
        ResourceLocation id = ResourceLocation.fromNamespaceAndPath("test", "nested/arena");
        Path manifest = paths.manifest(id);
        Path tile = paths.tile(id, 0, 0);
        Files.createDirectories(Objects.requireNonNull(tile.getParent()));
        Files.createSymbolicLink(manifest, outsideFile);
        Files.createSymbolicLink(tile, outsideFile);
        Files.createSymbolicLink(paths.report(id), outside.resolve("missing"));

        assertThatThrownBy(() -> paths.manifest(id))
                .isInstanceOf(IOException.class)
                .hasMessageContaining("alias");
        assertThatThrownBy(() -> paths.tile(id, 0, 0))
                .isInstanceOf(IOException.class)
                .hasMessageContaining("alias");
        assertThatThrownBy(() -> paths.report(id))
                .isInstanceOf(IOException.class)
                .hasMessageContaining("alias");

        ResourceLocation aliased = ResourceLocation.fromNamespaceAndPath("test", "linked/arena");
        Files.createSymbolicLink(paths.root().resolve(Path.of("test", "linked")), outside);
        assertThatThrownBy(() -> paths.tile(aliased, 0, 0))
                .isInstanceOf(IOException.class)
                .hasMessageContaining("alias");

        Path otherWorld = Files.createDirectory(parent.resolve("other-world"));
        Files.createSymbolicLink(otherWorld.resolve("strategos"), outside);
        assertThatThrownBy(() -> new MapExportPaths(otherWorld))
                .isInstanceOf(IOException.class)
                .hasMessageContaining("alias");
    }
}
