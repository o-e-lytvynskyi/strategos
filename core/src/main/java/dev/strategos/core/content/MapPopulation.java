package dev.strategos.core.content;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.shared.TemplateId;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Stream;

/**
 * Bounded map-local neutral resource nodes, treasures, relics (MATCH-10) and sacred sites (MATCH-15), in spawn order. A
 * relic object marks the column a relic starts on, a site object the column of a site's beacon; only the position
 * counts, the template is {@link #DEFAULT_RELIC} or {@link #DEFAULT_SITE}.
 */
@CoreApi
public record MapPopulation(
        List<MapObject> nodes,
        List<MapObject> treasures,
        List<MapObject> relics,
        List<MapObject> sites,
        List<MapWaypoint> shoals) {
    /** The prefix of a map's fish shoals among its waypoints: {@code shoal_0}, {@code shoal_1}, ... (UNIT-08). */
    public static final String SHOAL_PREFIX = "shoal_";

    /** Most shoals a map names. */
    public static final int MAX_SHOALS = 64;

    /** Most sacred sites a map names, as many as a match holds. */
    public static final int MAX_SITES = 16;

    public static final int MAX_OBJECTS = 1_024;
    public static final MapPopulation EMPTY = new MapPopulation(List.of(), List.of(), List.of(), List.of());
    public static final TemplateId DEFAULT_RELIC = new TemplateId("strategos:relic");
    public static final TemplateId DEFAULT_SITE = new TemplateId("strategos:sacred_site");
    public static final TemplateId DEFAULT_QUARRY = new TemplateId("strategos:building/quarry");
    public static final TemplateId DEFAULT_IRON_MINE = new TemplateId("strategos:building/iron_mine");

    public static final Codec<MapPopulation> CODEC =
            MapManifest.Decoding.checked(RecordCodecBuilder.create(i -> i.group(
                            MapObject.CODEC
                                    .listOf(0, MAX_OBJECTS)
                                    .optionalFieldOf("nodes", List.of())
                                    .forGetter(MapPopulation::nodes),
                            MapObject.CODEC
                                    .listOf(0, MAX_OBJECTS)
                                    .optionalFieldOf("treasures", List.of())
                                    .forGetter(MapPopulation::treasures),
                            MapObject.CODEC
                                    .listOf(0, 64)
                                    .optionalFieldOf("relics", List.of())
                                    .forGetter(MapPopulation::relics),
                            MapObject.CODEC
                                    .listOf(0, MAX_SITES)
                                    .optionalFieldOf("sites", List.of())
                                    .forGetter(MapPopulation::sites))
                    .apply(i, MapPopulation::new)));

    /** A population without fish shoals: the manifest derives them from its waypoints. */
    public MapPopulation(
            List<MapObject> nodes, List<MapObject> treasures, List<MapObject> relics, List<MapObject> sites) {
        this(nodes, treasures, relics, sites, List.of());
    }

    /** A population without relics or sites. */
    public MapPopulation(List<MapObject> nodes, List<MapObject> treasures) {
        this(nodes, treasures, List.of(), List.of());
    }

    /** A population without sacred sites. */
    public MapPopulation(List<MapObject> nodes, List<MapObject> treasures, List<MapObject> relics) {
        this(nodes, treasures, relics, List.of());
    }

    public MapPopulation {
        if ((long) nodes.size() + treasures.size() + relics.size() + sites.size() > MAX_OBJECTS) {
            throw new IllegalArgumentException("map population exceeds " + MAX_OBJECTS + " objects");
        }
        nodes = List.copyOf(nodes);
        treasures = List.copyOf(treasures);
        relics = List.copyOf(relics);
        sites = List.copyOf(sites);
        shoals = List.copyOf(shoals);
        Set<Position> occupied = new LinkedHashSet<>();
        Stream.of(nodes, treasures, relics, sites).flatMap(List::stream).forEach(object -> {
            if (!occupied.add(new Position(object.x(), object.y(), object.z()))) {
                throw new IllegalArgumentException("duplicate map object position: " + object);
            }
        });
    }

    /** This population with {@code shoals}, the map's fish shoals ({@link #shoalSites}). */
    public MapPopulation withShoals(List<MapWaypoint> shoals) {
        return new MapPopulation(nodes, treasures, relics, sites, shoals);
    }

    /**
     * A map's fish shoals, its well-formed {@code shoal_<n>} waypoints in the order of {@code n}, at most {@value
     * #MAX_SHOALS}; a name with no digits-only number after the prefix is no shoal (and a number given twice by its
     * first name, as docks do).
     */
    public static List<MapWaypoint> shoalSites(Map<String, MapWaypoint> waypoints) {
        TreeMap<Integer, MapWaypoint> sorted = new TreeMap<>();
        new TreeMap<>(waypoints).forEach((name, at) -> {
            if (!name.startsWith(SHOAL_PREFIX)) {
                return;
            }
            String suffix = name.substring(SHOAL_PREFIX.length());
            if (!suffix.isEmpty() && suffix.length() <= 6 && suffix.chars().allMatch(c -> c >= '0' && c <= '9')) {
                sorted.putIfAbsent(Integer.parseInt(suffix), at);
            }
        });
        return List.copyOf(sorted.values()).subList(0, Math.min(MAX_SHOALS, sorted.size()));
    }

    record Position(int x, int y, int z) {}
}
