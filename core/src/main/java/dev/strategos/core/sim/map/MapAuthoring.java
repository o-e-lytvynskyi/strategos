package dev.strategos.core.sim.map;

import dev.strategos.core.content.MapObject;
import dev.strategos.core.content.MapPopulation;
import dev.strategos.core.content.StartSlot;
import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.shared.TemplateId;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Immutable authoring draft. Marks are map-local; resource X/Z identify their template's center column. */
@CoreApi
public record MapAuthoring(Bounds bounds, List<StartSlot> starts, MapPopulation population) {
    public MapAuthoring {
        if (starts.size() > 4) throw new IllegalArgumentException("at most four starts are supported");
        starts = List.copyOf(starts);
        Set<Long> occupied = new LinkedHashSet<>();
        for (StartSlot start : starts) {
            checkLocal(bounds, start.x(), start.y(), start.z());
            if (!Float.isFinite(start.yaw()) || !occupied.add(key(start.x(), start.z()))) {
                throw new IllegalArgumentException("invalid or duplicate start");
            }
        }
        for (MapObject node : population.nodes()) {
            checkLocal(bounds, node.x(), node.y(), node.z());
            if (!occupied.add(key(node.x(), node.z()))) {
                throw new IllegalArgumentException("resource overlaps another mark");
            }
        }
        for (MapObject treasure : population.treasures()) {
            checkLocal(bounds, treasure.x(), treasure.y(), treasure.z());
            if (!occupied.add(key(treasure.x(), treasure.z()))) {
                throw new IllegalArgumentException("treasure overlaps another mark");
            }
        }
    }

    public static MapAuthoring begin(Bounds bounds) {
        return new MapAuthoring(bounds, List.of(), MapPopulation.EMPTY);
    }

    public MapAuthoring markStart(int worldX, int worldY, int worldZ, float yaw) {
        int x = local(worldX, bounds.minX(), bounds.width());
        int y = local(worldY, bounds.minY(), bounds.height());
        int z = local(worldZ, bounds.minZ(), bounds.depth());
        List<StartSlot> changed = new ArrayList<>(starts);
        changed.add(new StartSlot(x, y, z, yaw));
        return new MapAuthoring(bounds, changed, population);
    }

    public MapAuthoring markResource(TemplateId template, int worldX, int worldY, int worldZ) {
        int x = local(worldX, bounds.minX(), bounds.width());
        int y = local(worldY, bounds.minY(), bounds.height());
        int z = local(worldZ, bounds.minZ(), bounds.depth());
        List<MapObject> changed = new ArrayList<>(population.nodes());
        changed.add(new MapObject(template, x, y, z));
        return new MapAuthoring(
                bounds,
                starts,
                new MapPopulation(changed, population.treasures(), population.relics(), population.sites()));
    }

    public MapAuthoring markTreasure(TemplateId template, int worldX, int worldY, int worldZ) {
        int x = local(worldX, bounds.minX(), bounds.width());
        int y = local(worldY, bounds.minY(), bounds.height());
        int z = local(worldZ, bounds.minZ(), bounds.depth());
        List<MapObject> changed = new ArrayList<>(population.treasures());
        changed.add(new MapObject(template, x, y, z));
        return new MapAuthoring(
                bounds,
                starts,
                new MapPopulation(population.nodes(), changed, population.relics(), population.sites()));
    }

    private static void checkLocal(Bounds bounds, int x, int y, int z) {
        if (x < 0 || x >= bounds.width() || z < 0 || z >= bounds.depth() || y < 0 || y >= bounds.height()) {
            throw new IllegalArgumentException("mark lies outside the selected bounds");
        }
    }

    private static int local(int world, int min, int size) {
        long value = (long) world - min;
        if (value < 0 || value >= size) throw new IllegalArgumentException("mark lies outside the selected bounds");
        return (int) value;
    }

    private static long key(int x, int z) {
        return ((long) x << 32) | (z & 0xffff_ffffL);
    }

    /** Both world-space corners included. Long arithmetic rejects overflow before any terrain is captured. */
    public record Bounds(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        public Bounds {
            long width = (long) maxX - minX + 1;
            long depth = (long) maxZ - minZ + 1;
            long height = (long) maxY - minY + 1;
            if (width < 8 || width > 512 || depth < 8 || depth > 512 || height < 1 || height > 128) {
                throw new IllegalArgumentException("authoring bounds exceed 512 x 128 x 512");
            }
        }

        public static Bounds between(int x0, int y0, int z0, int x1, int y1, int z1) {
            return new Bounds(
                    Math.min(x0, x1),
                    Math.min(y0, y1),
                    Math.min(z0, z1),
                    Math.max(x0, x1),
                    Math.max(y0, y1),
                    Math.max(z0, z1));
        }

        public int width() {
            return maxX - minX + 1;
        }

        public int depth() {
            return maxZ - minZ + 1;
        }

        public int height() {
            return maxY - minY + 1;
        }
    }
}
