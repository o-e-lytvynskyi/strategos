package dev.strategos.mod.server.content;

import dev.strategos.core.content.MapManifest;
import dev.strategos.core.content.TemplateSet;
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
            MapGenerationRequest request, TemplateSet templates, BlockClassTable classes, MaterialTable materials,
            EconomyRules economy) {
        Map<String, Short> navigation = new HashMap<>();
        Map<String, Material> yields = new HashMap<>();
        for (String text : SeededMaps.palette(request.script())) {
            BlockState state =
                    MapPackageLoader.parse("generated " + request.script().id(), text);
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
        return SeededMaps.generate(request, templates, yields, navigation, economy);
    }

    public static MapPackage create(GeneratedMap generated) {
        MapManifest manifest = generated.manifest();
        List<BlockState> palette = manifest.palette().stream()
                .map(text -> MapPackageLoader.parse(manifest.id(), text))
                .toList();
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
                        int lowest = manifest.height();
                        int highest = -1;
                        for (int y = 0; y < manifest.height(); y++) {
                            int index = generated.indexAt(worldX, y, worldZ);
                            if (index != air) {
                                highest = y;
                                if (index != base && lowest == manifest.height()) lowest = y;
                            }
                        }
                        // A base-only column still needs an anchor for the importer's fill below it.
                        if (lowest == manifest.height()) lowest = highest;
                        for (int y = Math.max(0, lowest); y <= highest; y++) {
                            int index = generated.indexAt(worldX, y, worldZ);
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
