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
 * Bounded map-local neutral resource nodes, treasures and relics (MATCH-10), in spawn order. A relic object marks the
 * column a relic starts on; only its position counts, its template is {@link #DEFAULT_RELIC}.
 */
@CoreApi
public record MapPopulation(List<MapObject> nodes, List<MapObject> treasures, List<MapObject> relics) {
    public static final int MAX_OBJECTS = 1_024;
    public static final MapPopulation EMPTY = new MapPopulation(List.of(), List.of(), List.of());
    public static final TemplateId DEFAULT_RELIC = new TemplateId("strategos:relic");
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
                                    .forGetter(MapPopulation::relics))
                    .apply(i, MapPopulation::new)));

    /** A population without relics. */
    public MapPopulation(List<MapObject> nodes, List<MapObject> treasures) {
        this(nodes, treasures, List.of());
    }

    public MapPopulation {
        if ((long) nodes.size() + treasures.size() + relics.size() > MAX_OBJECTS) {
            throw new IllegalArgumentException("map population exceeds " + MAX_OBJECTS + " objects");
        }
        nodes = List.copyOf(nodes);
        treasures = List.copyOf(treasures);
        relics = List.copyOf(relics);
        Set<Position> occupied = new LinkedHashSet<>();
        Stream.of(nodes, treasures, relics).flatMap(List::stream).forEach(object -> {
            if (!occupied.add(new Position(object.x(), object.y(), object.z()))) {
                throw new IllegalArgumentException("duplicate map object position: " + object);
            }
        });
    }

    record Position(int x, int y, int z) {}
}
