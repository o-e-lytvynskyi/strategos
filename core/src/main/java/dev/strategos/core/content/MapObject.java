package dev.strategos.core.content;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.shared.TemplateId;
import java.util.Objects;

/** A map-local neutral object. X/Z are its center column and Y is its standing block relative to the band. */
@CoreApi
public record MapObject(TemplateId template, int x, int y, int z) {
    private static final Codec<Integer> HORIZONTAL = MapGeneration.integer(0, 4_095);
    private static final Codec<Integer> VERTICAL = MapGeneration.integer(0, 383);

    public static final Codec<MapObject> CODEC = RecordCodecBuilder.create(i -> i.group(
                    TemplateId.CODEC.fieldOf("template").forGetter(MapObject::template),
                    HORIZONTAL.fieldOf("x").forGetter(MapObject::x),
                    VERTICAL.fieldOf("y").forGetter(MapObject::y),
                    HORIZONTAL.fieldOf("z").forGetter(MapObject::z))
            .apply(i, MapObject::new));

    public MapObject {
        Objects.requireNonNull(template);
        if (x < 0 || x >= 4_096 || z < 0 || z >= 4_096 || y < 0 || y >= 384) {
            throw new IllegalArgumentException("map object coordinates outside package bounds");
        }
    }
}
