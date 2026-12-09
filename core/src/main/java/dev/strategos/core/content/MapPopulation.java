package dev.strategos.core.content;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.shared.TemplateId;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Bounded map-local neutral resource nodes, treasures, relics (MATCH-10) and sacred sites (MATCH-15), in spawn order. A
 * relic object marks the column a relic starts on, a site object the column of a site's beacon; only the position
 * counts, the template is {@link #DEFAULT_RELIC} or {@link #DEFAULT_SITE}.
 */
@CoreApi
public record MapPopulation(
        List<MapObject> nodes, List<MapObject> treasures, List<MapObject> relics, List<MapObject> sites) {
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
        Set<Position> occupied = new LinkedHashSet<>();
        Stream.of(nodes, treasures, relics, sites).flatMap(List::stream).forEach(object -> {
            if (!occupied.add(new Position(object.x(), object.y(), object.z()))) {
                throw new IllegalArgumentException("duplicate map object position: " + object);
            }
        });
    }

    record Position(int x, int y, int z) {}
}
