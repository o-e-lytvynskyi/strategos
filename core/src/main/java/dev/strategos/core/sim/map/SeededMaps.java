package dev.strategos.core.sim.map;

import dev.strategos.core.content.MapGeneration;
import dev.strategos.core.content.MapManifest;
import dev.strategos.core.content.MapObject;
import dev.strategos.core.content.MapPopulation;
import dev.strategos.core.content.StartSlot;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.content.TerrainHash;
import dev.strategos.core.content.TerrainJob;
import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.sim.econ.EconomyRules;
import dev.strategos.core.sim.map.MapGenerationRequest.Script;
import dev.strategos.core.sim.nav.Material;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Pure seeded terrain scripts. No map is returned until it passes the production map checker. */
@CoreApi
public final class SeededMaps {
    private static final int HEIGHT = 32;
    private static final int GROUND = 12;
    private static final int MIN_Y = 48;
    private static final int TILE_SIZE = 32;
    private static final int STONE = 1;
    private static final int DIRT = 2;
    private static final int GRASS = 3;
    private static final int LOG = 4;
    private static final int LEAVES = 5;
    private static final int BERRIES = 6;
    private static final int WATER = 7;
    private static final int DEPOSIT_PAD = 4;

    private SeededMaps() {}

    /** The script's ordered palette, used to resolve its navigation classes and resource yields. */
    public static List<String> palette(MapGenerationRequest.Script script) {
        return switch (script) {
            case MAINLAND, HIGHLANDS, FOREST -> basePalette();
            case RIVER -> riverPalette();
        };
    }

    private static List<String> basePalette() {
        return List.of(
                "minecraft:air",
                "minecraft:stone",
                "minecraft:dirt",
                "minecraft:grass_block",
                "minecraft:oak_log",
                "minecraft:oak_leaves[persistent=true]",
                "minecraft:sweet_berry_bush[age=3]");
    }

    private static List<String> riverPalette() {
        return List.of(
                "minecraft:air",
                "minecraft:stone",
                "minecraft:dirt",
                "minecraft:grass_block",
                "minecraft:oak_log",
                "minecraft:oak_leaves[persistent=true]",
                "minecraft:sweet_berry_bush[age=3]",
                "minecraft:water");
    }

    /** Generate and validate using the match's pinned templates, resource yields and navigation classes. */
    public static GeneratedMap generate(
            MapGenerationRequest request,
            TemplateSet templates,
            Map<String, Material> blockYields,
            Map<String, Short> blockClasses,
            EconomyRules economy) {
        GeneratedMap map = raw(request);
        MapChecker.Report report = GeneratedMapChecker.check(map, templates, blockYields, blockClasses, economy);
        if (!report.ok()) {
            throw new IllegalArgumentException("invalid " + request.script().id() + " map for seed " + request.seed()
                    + ": "
                    + String.join("; ", report.problems().stream().limit(4).toList()));
        }
        return map;
    }

    static GeneratedMap raw(MapGenerationRequest request) {
        List<String> palette = palette(request.script());
        int size = request.size();
        int[] tops = new int[size * size];
        Arrays.fill(tops, GROUND);
        PlayerLayouts.Pattern layout = switch (request.script()) {
            case MAINLAND, HIGHLANDS -> PlayerLayouts.Pattern.CIRCLE;
            case RIVER -> PlayerLayouts.Pattern.RIVER;
            case FOREST -> PlayerLayouts.Pattern.LINES;
        };
        List<StartSlot> starts = PlayerLayouts.create(request, layout, new HeightField(size, size, HEIGHT, tops));
        List<Site> sites = sites(request, starts);
        List<Pad> pads = new ArrayList<>();
        for (StartSlot start : starts) {
            pads.add(new Pad(new Point(start.x(), start.z()), PlayerLayouts.CLEARANCE_RADIUS));
        }
        for (Site site : sites) {
            pads.add(new Pad(site.quarry(), DEPOSIT_PAD));
            pads.add(new Pad(site.mine(), DEPOSIT_PAD));
        }
        List<TerrainJob> jobs = new ArrayList<>();
        byte[] voxels = new byte[size * size * HEIGHT];
        switch (request.script()) {
            case MAINLAND -> mainland(request, tops, starts.getFirst(), pads, jobs);
            case RIVER -> river(request, tops, jobs);
            case HIGHLANDS -> highlands(request, tops, starts.getFirst(), pads, jobs);
            case FOREST -> forest(request, voxels, jobs);
        }
        for (int x = 0; x < size; x++) {
            for (int z = 0; z < size; z++) {
                int top = tops[z * size + x];
                int offset = GeneratedMap.offset(x, 0, z, size, HEIGHT);
                boolean rock = top < GROUND || (request.script() == Script.HIGHLANDS && top >= GROUND + 4);
                if (rock) {
                    Arrays.fill(voxels, offset, offset + top + 1, (byte) STONE);
                } else {
                    Arrays.fill(voxels, offset, offset + top - 2, (byte) STONE);
                    Arrays.fill(voxels, offset + top - 2, offset + top, (byte) DIRT);
                    voxels[offset + top] = GRASS;
                }
                if (top < GROUND) {
                    Arrays.fill(voxels, offset + top + 1, offset + GROUND, (byte) WATER);
                }
            }
        }
        HeightField field = new HeightField(size, size, HEIGHT, tops);
        List<MapObject> nodes = new ArrayList<>();
        for (Site site : sites) {
            populate(site, size, field, voxels);
            if (request.script() != Script.FOREST) {
                openingGroves(site.origin(), request.seed(), size, field, voxels);
            }
            nodes.add(object(MapPopulation.DEFAULT_QUARRY, site.quarry(), field));
            nodes.add(object(MapPopulation.DEFAULT_IRON_MINE, site.mine(), field));
        }
        for (StartSlot start : starts) {
            int radius = PlayerLayouts.CLEARANCE_RADIUS;
            jobs.add(TerrainJob.room(
                    start.x() - radius, start.z() - radius, start.x() + radius, start.z() + radius, 1, radius * 2 + 1));
        }
        String terrainHash = TerrainHash.of(
                size,
                size,
                HEIGHT,
                (x, y, z) -> Byte.toUnsignedInt(voxels[GeneratedMap.offset(x, y, z, size, HEIGHT)]));
        MapManifest manifest = new MapManifest(
                "strategos:generated/" + request.script().id(),
                size,
                size,
                MIN_Y,
                HEIGHT,
                palette.get(STONE),
                TILE_SIZE,
                palette,
                starts,
                Collections.emptyMap(),
                1,
                terrainHash,
                jobs,
                List.of(),
                new MapPopulation(nodes, List.of()),
                Optional.of(new MapGeneration(request.script().id(), request.seed(), request.version())));
        return new GeneratedMap(manifest, field, voxels);
    }

    private static void mainland(
            MapGenerationRequest request, int[] tops, StartSlot west, List<Pad> pads, List<TerrainJob> jobs) {
        int size = request.size();
        List<Hill> hills = hills(request);
        Point highest = new Point(0, 0);
        int highestRise = 0;
        for (int x = 0; x < size; x++) {
            for (int z = 0; z < size; z++) {
                int rise = rise(x, z, hills, pads);
                tops[z * size + x] += rise;
                if (rise > highestRise) {
                    highest = new Point(x, z);
                    highestRise = rise;
                }
            }
        }
        jobs.add(TerrainJob.hill(highest.x(), highest.z(), west.x(), west.z(), 3));
    }

    /** A meandering channel with two dry causeways. Mirrored banks give opposite starts the same approaches. */
    private static void river(MapGenerationRequest request, int[] tops, List<TerrainJob> jobs) {
        int size = request.size();
        int halfWidth = size / 40 + sample(request.seed(), 10, 3);
        int ford = size / 3 + sample(request.seed(), 11, 15) - 7;
        int fordRadius = 4 + sample(request.seed(), 12, 3);
        int phase = sample(request.seed(), 13, 32);
        for (int z = 0; z < size; z++) {
            int row = Math.min(z, size - 1 - z);
            if (Math.abs(row - ford) <= fordRadius) {
                continue;
            }
            // Bias a triangular wave to zero at mid-map so the two halves meet along the bank.
            int wave = Math.abs((row + phase) % 32 - 16) - 8;
            int bend = Math.min(Math.abs(wave), size / 2 - 1 - row) * Integer.signum(wave);
            int middle = size / 2 + (z < size / 2 ? bend : -bend);
            Arrays.fill(tops, z * size + middle - halfWidth, z * size + middle + halfWidth, GROUND - 3);
        }
        int edge = halfWidth + 8;
        jobs.add(TerrainJob.crossings(
                TerrainJob.RIVER, size / 2 - edge, 0, size / 2 + edge - 1, size - 1, 2, fordRadius * 2 + 1));
    }

    /** Four raised stone strongpoints. The cliffs can be climbed only along the graded axial approaches. */
    private static void highlands(
            MapGenerationRequest request, int[] tops, StartSlot west, List<Pad> pads, List<TerrainJob> jobs) {
        int size = request.size();
        int near = size / 3 + sample(request.seed(), 14, 7) - 3;
        int radius = size / 12 + sample(request.seed(), 15, 4);
        int peak = 9 + sample(request.seed(), 16, 4);
        int rampRadius = 3 + sample(request.seed(), 17, 3);
        Point first = new Point(near, near);
        for (int quarter = 0; quarter < 4; quarter++) {
            Point center = first.rotate(size, quarter);
            for (int x = center.x() - radius; x <= center.x() + radius; x++) {
                for (int z = center.z() - radius; z <= center.z() + radius; z++) {
                    int dx = Math.abs(x - center.x());
                    int dz = Math.abs(z - center.z());
                    int depth = radius - Math.max(dx, dz);
                    int elevation = Math.min(dx, dz) <= rampRadius ? Math.min(peak, depth + 1) : peak;
                    tops[z * size + x] = GROUND + protectPads(x, z, elevation, pads);
                }
            }
            jobs.add(TerrainJob.hill(center.x(), center.z(), west.x(), west.z(), peak));
        }
    }

    /** A broad oak belt with three military passages, low undergrowth and four outlying gathering sites. */
    private static void forest(MapGenerationRequest request, byte[] voxels, List<TerrainJob> jobs) {
        int size = request.size();
        int middle = size / 2;
        int halfWidth = size / 24;
        int sidePass = size / 4 + sample(request.seed(), 18, 15) - 7;
        int passRadius = 5 + sample(request.seed(), 19, 3);
        for (int x = 0; x < middle; x++) {
            if (Math.abs(x - sidePass) <= passRadius || x >= middle - passRadius) {
                continue;
            }
            // Continuous, scalloped low foliage closes the gaps between trunks outside the three paths.
            int undergrowth = 2 + sample(request.seed(), 20 + x / 3, 3);
            for (int z = middle - undergrowth; z < middle + undergrowth; z++) {
                put(voxels, size, x, GROUND + 1, z, LEAVES);
                put(voxels, size, size - 1 - x, GROUND + 1, z, LEAVES);
            }
        }
        for (int x = 2; x < middle - passRadius - 1; x += 5) {
            for (int z = middle - halfWidth + 1; z < middle; z += 4) {
                int index = 256 + x * size + z;
                int tx = x + sample(request.seed(), index, 3) - 1;
                if (Math.abs(tx - sidePass) <= passRadius + 1 || tx >= middle - passRadius - 1) {
                    continue;
                }
                int tz = z + sample(request.seed(), index + size * size, 2);
                for (int xx : new int[] {tx, size - 1 - tx}) {
                    for (int zz : new int[] {tz, size - 1 - tz}) {
                        tree(voxels, size, xx, GROUND, zz);
                    }
                }
            }
        }
        int groveX = size / 14 + sample(request.seed(), 21, size / 64);
        int groveZ = size / 14 + sample(request.seed(), 22, size / 64);
        for (int quarter = 0; quarter < 4; quarter++) {
            for (int offset = -5; offset <= 5; offset += 5) {
                Point trunk = new Point(groveX + offset, groveZ + Math.abs(offset)).rotate(size, quarter);
                tree(voxels, size, trunk.x(), GROUND, trunk.z());
                Point food = new Point(groveX + offset, groveZ - 4).rotate(size, quarter);
                put(voxels, size, food.x(), GROUND + 1, food.z(), BERRIES);
            }
        }
        jobs.add(TerrainJob.crossings(
                TerrainJob.FOREST_LINE, 0, middle - halfWidth - 1, size - 1, middle + halfWidth, 3, passRadius * 2));
    }

    private static List<Hill> hills(MapGenerationRequest request) {
        int size = request.size();
        List<Hill> hills = new ArrayList<>();
        for (int k = 0; k < 3; k++) {
            Point center = new Point(
                    size / 9 + sample(request.seed(), k * 3, size / 4),
                    size / 9 + sample(request.seed(), k * 3 + 1, size / 4));
            int peak = 3 + sample(request.seed(), k * 3 + 2, 6);
            for (int quarter = 0; quarter < 4; quarter++) {
                hills.add(new Hill(center.rotate(size, quarter), peak));
            }
        }
        return hills;
    }

    private static int rise(int x, int z, List<Hill> hills, List<Pad> pads) {
        int rise = 0;
        for (Hill hill : hills) {
            rise = Math.max(rise, hill.peak() - hill.center().distance(x, z) / 8);
        }
        return protectPads(x, z, rise, pads);
    }

    private static int protectPads(int x, int z, int rise, List<Pad> pads) {
        for (Pad pad : pads) {
            rise = Math.min(rise, Math.max(0, pad.center().distance(x, z) - pad.radius()));
        }
        return rise;
    }

    private static List<Site> sites(MapGenerationRequest request, List<StartSlot> starts) {
        int jitter = sample(request.seed(), 9, 5) - 2;
        List<Site> sites = new ArrayList<>();
        for (StartSlot start : starts) {
            // Local +X faces the arena, +Z faces right. Yaw zero points south in Minecraft.
            int quarter = ((int) start.yaw() / 90 + 1) % 4;
            OrientedStart origin = new OrientedStart(new Point(start.x(), start.z()), quarter);
            sites.add(new Site(origin, origin.at(-2, -26 + jitter), origin.at(-2, 26 + jitter), jitter));
        }
        // Preserve the original clockwise Mainland package ordering, including its neutral object IDs.
        sites.sort(Comparator.comparingInt(site -> site.origin().quarter()));
        return sites;
    }

    private static void populate(Site site, int size, HeightField field, byte[] voxels) {
        for (int dz = -12; dz <= 12; dz += 6) {
            Point at = site.origin().at(-24 + site.jitter(), dz);
            tree(voxels, size, at.x(), field.groundTop(at.x(), at.z()), at.z());
        }
        for (int dz = -5; dz <= 5; dz += 2) {
            Point bush = site.origin().at(19, dz + site.jitter());
            put(voxels, size, bush.x(), field.groundTop(bush.x(), bush.z()) + 1, bush.z(), BERRIES);
        }
    }

    /** Four walkable groves behind each start, rotated with its existing resource package. */
    private static void openingGroves(OrientedStart origin, long seed, int size, HeightField field, byte[] voxels) {
        // The rear strip lies beyond the original trunks and outside the Highlands strongpoints and River channel.
        // The strip is at most 42 blocks back and 19 to either side, clear of the neighbouring River starts.
        for (int grove = 0; grove < 4; grove++) {
            int side = grove < 2 ? -1 : 1;
            int firstRight = grove % 2 == 0 ? 3 : 13;
            int firstRear = 31 + sample(seed, 23 + grove, 3);
            for (int row = 0; row < 3; row++) {
                int right = side * (firstRight + row * 3);
                for (int column = 0; column < 4; column++) {
                    Point at = origin.at(-firstRear - column * 3 + row % 2, right);
                    tree(voxels, size, at.x(), field.groundTop(at.x(), at.z()), at.z());
                }
            }
        }
    }

    private static void tree(byte[] voxels, int size, int x, int top, int z) {
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                put(voxels, size, x + dx, top + 4, z + dz, LEAVES);
            }
        }
        put(voxels, size, x, top + 5, z, LEAVES);
        for (int dy = 1; dy <= 4; dy++) {
            put(voxels, size, x, top + dy, z, LOG);
        }
    }

    private static void put(byte[] voxels, int size, int x, int y, int z, int index) {
        voxels[GeneratedMap.offset(x, y, z, size, HEIGHT)] = (byte) index;
    }

    private static MapObject object(TemplateId template, Point at, HeightField field) {
        return new MapObject(template, at.x(), field.groundTop(at.x(), at.z()) + 1, at.z());
    }

    /** SplitMix64 finalizer over the seed and a separate position in its Weyl sequence. */
    private static int sample(long seed, int index, int bound) {
        long mixed = seed + (index + 1L) * 0x9e3779b97f4a7c15L;
        mixed = (mixed ^ (mixed >>> 30)) * 0xbf58476d1ce4e5b9L;
        mixed = (mixed ^ (mixed >>> 27)) * 0x94d049bb133111ebL;
        return (int) Long.remainderUnsigned(mixed ^ (mixed >>> 31), bound);
    }

    private record Pad(Point center, int radius) {}

    private record Hill(Point center, int peak) {}

    private record Site(OrientedStart origin, Point quarry, Point mine, int jitter) {}

    private record OrientedStart(Point point, int quarter) {
        Point at(int forward, int right) {
            return switch (quarter) {
                case 0 -> new Point(point.x() + forward, point.z() + right);
                case 1 -> new Point(point.x() - right, point.z() + forward);
                case 2 -> new Point(point.x() - forward, point.z() - right);
                case 3 -> new Point(point.x() + right, point.z() - forward);
                default -> throw new IllegalArgumentException("rotation outside 0..3");
            };
        }
    }

    private record Point(int x, int z) {
        int distance(int otherX, int otherZ) {
            return Math.max(Math.abs(x - otherX), Math.abs(z - otherZ));
        }

        Point rotate(int size, int quarter) {
            return switch (quarter) {
                case 0 -> this;
                case 1 -> new Point(size - 1 - z, x);
                case 2 -> new Point(size - 1 - x, size - 1 - z);
                case 3 -> new Point(z, size - 1 - x);
                default -> throw new IllegalArgumentException("rotation outside 0..3");
            };
        }
    }
}
