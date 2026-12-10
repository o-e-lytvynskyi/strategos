package dev.strategos.core.content;

import com.mojang.datafixers.util.Pair;
import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.DynamicOps;
import com.mojang.serialization.JsonOps;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.strategos.core.shared.CoreApi;
import java.util.Collections;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Stream;

/**
 * A map package's manifest (04 §3.3, MAP-01): {@code sizeX} x {@code sizeZ} blocks over a band of {@code height}
 * blocks, which an arena slot places from Y {@code minY}; tiles of {@code tileSize} x height x {@code tileSize} blocks
 * in the vanilla structure format, each column storing its blocks from its lowest one that is not {@code baseBlock},
 * the importer filling base blocks below; the start slots and waypoints; the terrain hash: hex SHA-256 over the
 * {@code palette} index of every voxel ({@link TerrainHash}); and the terrain's jobs, which the map checker verifies
 * (MAP-02; none before it), and the wild herds spawned at match start (ECO-10; none before it). The palette lists block states as Minecraft writes them, air included.
 */
@CoreApi
public record MapManifest(
        String id,
        int sizeX,
        int sizeZ,
        int minY,
        int height,
        String baseBlock,
        int tileSize,
        List<String> palette,
        List<StartSlot> startSlots,
        Map<String, MapWaypoint> waypoints,
        int version,
        String terrainHash,
        List<TerrainJob> terrainJobs,
        List<Herd> herds,
        MapPopulation population,
        Optional<MapGeneration> generation) {
    public static final Codec<MapManifest> CODEC = Decoding.checked(RecordCodecBuilder.<MapManifest>create(i -> i.group(
                            Codec.STRING.fieldOf("id").forGetter(MapManifest::id),
                            Codec.intRange(1, 4_096).fieldOf("sizeX").forGetter(MapManifest::sizeX),
                            Codec.intRange(1, 4_096).fieldOf("sizeZ").forGetter(MapManifest::sizeZ),
                            Codec.INT.fieldOf("minY").forGetter(MapManifest::minY),
                            Codec.intRange(1, 384).fieldOf("height").forGetter(MapManifest::height),
                            Codec.STRING.fieldOf("baseBlock").forGetter(MapManifest::baseBlock),
                            Codec.intRange(1, 48).fieldOf("tileSize").forGetter(MapManifest::tileSize),
                            Codec.STRING.listOf().fieldOf("palette").forGetter(MapManifest::palette),
                            StartSlot.CODEC.listOf().fieldOf("startSlots").forGetter(MapManifest::startSlots),
                            Codec.unboundedMap(Codec.STRING, MapWaypoint.CODEC)
                                    .fieldOf("waypoints")
                                    .forGetter(MapManifest::waypoints),
                            Codec.intRange(1, Integer.MAX_VALUE)
                                    .fieldOf("version")
                                    .forGetter(MapManifest::version),
                            Codec.STRING.fieldOf("terrainHash").forGetter(MapManifest::terrainHash),
                            TerrainJob.CODEC
                                    .listOf()
                                    .optionalFieldOf("terrainJobs", List.of())
                                    .forGetter(MapManifest::terrainJobs),
                            Herd.CODEC
                                    .listOf()
                                    .optionalFieldOf("herds", List.of())
                                    .forGetter(MapManifest::herds),
                            MapPopulation.CODEC
                                    .optionalFieldOf("population", MapPopulation.EMPTY)
                                    .forGetter(MapManifest::population),
                            MapGeneration.CODEC.optionalFieldOf("generation").forGetter(MapManifest::generation))
                    .apply(i, MapManifest::new))
            .validate(MapManifest::check));

    public MapManifest {
        palette = List.copyOf(palette);
        startSlots = List.copyOf(startSlots);
        waypoints = Collections.unmodifiableMap(new TreeMap<>(waypoints));
        terrainJobs = List.copyOf(terrainJobs);
        herds = List.copyOf(herds);
        population = population.withShoals(MapPopulation.shoalSites(waypoints)); // UNIT-08: the map's shoal_<n> sites
        if (sizeX < 1
                || sizeX > 4_096
                || sizeZ < 1
                || sizeZ > 4_096
                || height < 1
                || height > 384
                || (long) minY + height - 1 > Integer.MAX_VALUE) {
            throw new IllegalArgumentException(id + ": terrain band outside package bounds");
        }
        Set<MapPopulation.Position> occupied = new LinkedHashSet<>();
        for (StartSlot s : startSlots) {
            if (!inside(s.x(), s.y(), s.z(), sizeX, height, sizeZ) || !Float.isFinite(s.yaw())) {
                throw new IllegalArgumentException(id + ": invalid start slot " + s);
            }
            if (!occupied.add(new MapPopulation.Position(s.x(), s.y(), s.z()))) {
                throw new IllegalArgumentException(id + ": duplicate start position " + s);
            }
        }
        for (MapObject object : Stream.of(
                        population.nodes(), population.treasures(), population.relics(), population.sites())
                .flatMap(List::stream)
                .toList()) {
            if (!inside(object.x(), object.y(), object.z(), sizeX, height, sizeZ)) {
                throw new IllegalArgumentException(id + ": map object lies outside the map: " + object);
            }
            if (!occupied.add(new MapPopulation.Position(object.x(), object.y(), object.z()))) {
                throw new IllegalArgumentException(id + ": map object overlaps a start: " + object);
            }
        }
        if (generation.isPresent()) {
            if (sizeX != sizeZ
                    || height > 128
                    || (sizeX != 256 && sizeX != 384 && sizeX != 512)
                    || (startSlots.size() != 2 && startSlots.size() != 4)) {
                throw new IllegalArgumentException(id + ": invalid generated map dimensions");
            }
        }
    }

    /** A manifest without M12 population or generation metadata. */
    public MapManifest(
            String id,
            int sizeX,
            int sizeZ,
            int minY,
            int height,
            String baseBlock,
            int tileSize,
            List<String> palette,
            List<StartSlot> startSlots,
            Map<String, MapWaypoint> waypoints,
            int version,
            String terrainHash,
            List<TerrainJob> terrainJobs,
            List<Herd> herds) {
        this(
                id,
                sizeX,
                sizeZ,
                minY,
                height,
                baseBlock,
                tileSize,
                palette,
                startSlots,
                waypoints,
                version,
                terrainHash,
                terrainJobs,
                herds,
                MapPopulation.EMPTY,
                Optional.empty());
    }

    /** A manifest without wild herds, as every map before ECO-10's has. */
    public MapManifest(
            String id,
            int sizeX,
            int sizeZ,
            int minY,
            int height,
            String baseBlock,
            int tileSize,
            List<String> palette,
            List<StartSlot> startSlots,
            Map<String, MapWaypoint> waypoints,
            int version,
            String terrainHash,
            List<TerrainJob> terrainJobs) {
        this(
                id,
                sizeX,
                sizeZ,
                minY,
                height,
                baseBlock,
                tileSize,
                palette,
                startSlots,
                waypoints,
                version,
                terrainHash,
                terrainJobs,
                List.of());
    }

    /** A manifest without terrain jobs, as every map before MAP-02's has. */
    public MapManifest(
            String id,
            int sizeX,
            int sizeZ,
            int minY,
            int height,
            String baseBlock,
            int tileSize,
            List<String> palette,
            List<StartSlot> startSlots,
            Map<String, MapWaypoint> waypoints,
            int version,
            String terrainHash) {
        this(
                id,
                sizeX,
                sizeZ,
                minY,
                height,
                baseBlock,
                tileSize,
                palette,
                startSlots,
                waypoints,
                version,
                terrainHash,
                List.of(),
                List.of());
    }

    /** Tiles along X. */
    public int tilesX() {
        return (sizeX + tileSize - 1) / tileSize;
    }

    /** Tiles along Z. */
    public int tilesZ() {
        return (sizeZ + tileSize - 1) / tileSize;
    }

    /** The tile file of tile ({@code i}, {@code j}): {@code x<i>_z<j>}. */
    public static String tileName(int i, int j) {
        return "x" + i + "_z" + j;
    }

    /** Canonical SHA-256 identity of the terrain hash, palette and all other manifest data. */
    public String packageHash() {
        return HexFormat.of()
                .formatHex(CanonicalJson.sha256(CanonicalJson.write(
                        CODEC.encodeStart(JsonOps.INSTANCE, this).getOrThrow())));
    }

    private static DataResult<MapManifest> check(MapManifest m) {
        if (!m.palette.contains("minecraft:air")) {
            return DataResult.error(() -> m.id + ": the palette has no minecraft:air");
        }
        if (m.palette.size() > 65_536) {
            return DataResult.error(() -> m.id + ": " + m.palette.size() + " palette entries, more than 65,536");
        }
        if (!m.terrainHash.matches("[0-9a-f]{64}")) {
            return DataResult.error(() -> m.id + ": the terrain hash is not 64 hex digits");
        }
        for (Map.Entry<String, MapWaypoint> e : m.waypoints.entrySet()) {
            if (!m.inside(e.getValue().x(), e.getValue().y(), e.getValue().z())) {
                return DataResult.error(() -> m.id + ": waypoint " + e.getKey() + " lies outside the map");
            }
        }
        for (Herd h : m.herds) {
            if (!m.inside((int) Math.floor(h.x()), 0, (int) Math.floor(h.z()))) {
                return DataResult.error(() -> m.id + ": a herd of " + h.template() + " lies outside the map");
            }
        }
        return DataResult.success(m);
    }

    private boolean inside(int x, int y, int z) {
        return inside(x, y, z, sizeX, height, sizeZ);
    }

    private static boolean inside(int x, int y, int z, int sizeX, int height, int sizeZ) {
        return x >= 0 && z >= 0 && y >= 0 && x < sizeX && z < sizeZ && y < height;
    }

    /** Convert validated constructors' input errors to codec errors for untrusted manifests. */
    static final class Decoding {
        private Decoding() {}

        static <A> Codec<A> checked(Codec<A> codec) {
            return new Codec<>() {
                @Override
                public <T> DataResult<Pair<A, T>> decode(DynamicOps<T> ops, T input) {
                    try {
                        return codec.decode(ops, input);
                    } catch (IllegalArgumentException e) {
                        return DataResult.error(e::getMessage);
                    }
                }

                @Override
                public <T> DataResult<T> encode(A input, DynamicOps<T> ops, T prefix) {
                    return codec.encode(input, ops, prefix);
                }
            };
        }
    }
}
