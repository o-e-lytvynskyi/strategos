package dev.strategos.mod.server.content;

import dev.strategos.core.content.MapManifest;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.content.TerrainHash;
import dev.strategos.core.sim.econ.EconomyRules;
import dev.strategos.core.sim.map.GeneratedMap;
import dev.strategos.core.sim.map.MapGenerationRequest;
import dev.strategos.core.sim.map.SeededMaps;
import dev.strategos.core.sim.nav.Material;
import dev.strategos.mod.server.world.BlockClassTable;
import dev.strategos.mod.server.world.MaterialTable;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.world.level.block.state.BlockState;
import org.jspecify.annotations.Nullable;

/** Adapts a validated generated arena to the normal budgeted package importer. */
public final class GeneratedMapPackage {
    private GeneratedMapPackage() {}

    /** Resolve the exact data-pack classes and yields used by this match before generation. */
    public static GeneratedMap generate(
            MapGenerationRequest request,
            TemplateSet templates,
            BlockClassTable classes,
            MaterialTable materials,
            EconomyRules economy) {
        return prepare(request, templates, classes, materials, economy).generate();
    }

    /** Captures palette states and immutable content on the server thread, before any background computation. */
    public static Preparation prepare(
            MapGenerationRequest request,
            TemplateSet templates,
            BlockClassTable classes,
            MaterialTable materials,
            EconomyRules economy) {
        Map<String, Short> navigation = new HashMap<>();
        Map<String, Material> yields = new HashMap<>();
        List<BlockState> palette = new ArrayList<>();
        for (String text : SeededMaps.palette(request.script())) {
            BlockState state =
                    MapPackageLoader.parse("generated " + request.script().id(), text);
            palette.add(state);
            short classification = classes.classOf(state);
            if (BlockClassTable.needsPosition(classification)) {
                throw new IllegalArgumentException("generated palette requires positional classification: " + text);
            }
            String block = text.split("\\[", 2)[0];
            Short previous = navigation.putIfAbsent(block, classification);
            if (previous != null && previous.shortValue() != classification) {
                throw new IllegalArgumentException("generated palette has conflicting navigation states: " + block);
            }
            @Nullable Material material = materials.of(state);
            if (material != null) {
                Material previousYield = yields.putIfAbsent(block, material);
                if (previousYield != null && !previousYield.equals(material)) {
                    throw new IllegalArgumentException("generated palette has conflicting material states: " + block);
                }
            }
        }
        return new Preparation(
                request, templates, Map.copyOf(yields), Map.copyOf(navigation), economy, List.copyOf(palette));
    }

    /** No world, registry lookup or mutable server supplier is accessed while this captured job runs. */
    public record Preparation(
            MapGenerationRequest request,
            TemplateSet templates,
            Map<String, Material> yields,
            Map<String, Short> navigation,
            EconomyRules economy,
            List<BlockState> palette) {
        public Preparation {
            yields = Map.copyOf(yields);
            navigation = Map.copyOf(navigation);
            palette = List.copyOf(palette);
        }

        public GeneratedMap generate() {
            return SeededMaps.generate(request, templates, yields, navigation, economy);
        }

        public MapPackage build() {
            return create(generate(), palette);
        }
    }

    public static MapPackage create(GeneratedMap generated) {
        MapManifest manifest = generated.manifest();
        List<BlockState> palette = manifest.palette().stream()
                .map(text -> MapPackageLoader.parse(manifest.id(), text))
                .toList();
        return create(generated, palette);
    }

    private static MapPackage create(GeneratedMap generated, List<BlockState> palette) {
        return create(generated.manifest(), palette, generated);
    }

    static MapPackage create(MapManifest manifest, List<BlockState> palette, TerrainHash.Voxels voxels) {
        if (palette.size() != manifest.palette().size()) {
            throw new IllegalArgumentException("captured palette differs from the generated map");
        }
        int base = manifest.palette().indexOf(manifest.baseBlock());
        int air = manifest.palette().indexOf("minecraft:air");
        if (base < 0 || air < 0) throw new IllegalArgumentException("generated palette lacks its base or air");
        List<List<MapTile.Placed>> tiles = new ArrayList<>();
        for (int j = 0; j < manifest.tilesZ(); j++) {
            for (int i = 0; i < manifest.tilesX(); i++) {
                List<MapTile.Placed> blocks = new ArrayList<>();
                int width = Math.min(manifest.tileSize(), manifest.sizeX() - i * manifest.tileSize());
                int depth = Math.min(manifest.tileSize(), manifest.sizeZ() - j * manifest.tileSize());
                for (int x = 0; x < width; x++) {
                    for (int z = 0; z < depth; z++) {
                        int worldX = i * manifest.tileSize() + x;
                        int worldZ = j * manifest.tileSize() + z;
                        int baseRun = 0;
                        while (baseRun < manifest.height() && voxels.indexAt(worldX, baseRun, worldZ) == base) {
                            baseRun++;
                        }
                        int highest = -1;
                        for (int y = manifest.height() - 1; y >= 0; y--) {
                            if (voxels.indexAt(worldX, y, worldZ) != air) {
                                highest = y;
                                break;
                            }
                        }
                        if (highest < 0) continue;
                        // MapImporter fills 0 .. lowestPlaced - 1 with base; anchor baseRun - 1 when air sits above it.
                        int startY = baseRun == 0
                                ? 0
                                : (baseRun <= highest && voxels.indexAt(worldX, baseRun, worldZ) != air
                                        ? baseRun
                                        : baseRun - 1);
                        for (int y = startY; y <= highest; y++) {
                            int index = voxels.indexAt(worldX, y, worldZ);
                            if (index != air) blocks.add(new MapTile.Placed(x, y, z, palette.get(index)));
                        }
                    }
                }
                tiles.add(List.copyOf(blocks));
            }
        }
        return new MapPackage(manifest, List.copyOf(tiles), palette.get(base), palette);
    }
}
