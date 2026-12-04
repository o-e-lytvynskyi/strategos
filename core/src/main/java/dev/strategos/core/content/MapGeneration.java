package dev.strategos.core.content;

import com.google.gson.JsonPrimitive;
import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.Dynamic;
import com.mojang.serialization.JsonOps;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.shared.MapGeneratorVersion;
import java.math.BigDecimal;

/** Reproduction metadata for a seeded map. The remaining request fields come from the manifest dimensions and starts. */
@CoreApi
public record MapGeneration(String script, long seed, int version) {
    public static final int CURRENT_VERSION = MapGeneratorVersion.CURRENT;
    private static final Codec<Long> EXACT_LONG = Codec.PASSTHROUGH.comapFlatMap(
            value -> value.asNumber().flatMap(MapGeneration::readLong),
            value -> new Dynamic<>(JsonOps.INSTANCE, new JsonPrimitive(value)));

    public static final Codec<MapGeneration> CODEC =
            MapManifest.Decoding.checked(RecordCodecBuilder.create(i -> i.group(
                            Codec.STRING.fieldOf("script").forGetter(MapGeneration::script),
                            EXACT_LONG.fieldOf("seed").forGetter(MapGeneration::seed),
                            integer(1, Integer.MAX_VALUE).fieldOf("version").forGetter(MapGeneration::version))
                    .apply(i, MapGeneration::new)));

    public MapGeneration {
        if (!isSupportedScript(script)) {
            throw new IllegalArgumentException("unknown map generation script: " + script);
        }
        if (version != CURRENT_VERSION) {
            throw new IllegalArgumentException("unsupported map generator version: " + version);
        }
    }

    private static boolean isSupportedScript(String script) {
        return switch (script) {
            case "mainland", "river", "highlands", "forest" -> true;
            default -> false;
        };
    }

    static Codec<Integer> integer(int min, int max) {
        return EXACT_LONG.comapFlatMap(
                value -> value >= min && value <= max
                        ? DataResult.success(value.intValue())
                        : DataResult.error(() -> "integer outside " + min + ".." + max),
                Integer::longValue);
    }

    private static DataResult<Long> readLong(Number number) {
        try {
            return DataResult.success(new BigDecimal(number.toString()).longValueExact());
        } catch (IllegalArgumentException | ArithmeticException e) {
            return DataResult.error(() -> "expected an exact signed 64-bit integer");
        }
    }
}
