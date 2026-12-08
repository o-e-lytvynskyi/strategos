package dev.strategos.mod.server.area;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import java.util.Locale;

/** Lifecycle state of a claimed open-world area (MAP-06, M13 §2.7). */
public enum AreaState {
    CLAIMING,
    READY,
    IN_MATCH,
    RELEASED;

    /** Encoded by lowercase name, never ordinal, so enum reordering never breaks saves. */
    public static final Codec<AreaState> CODEC = Codec.STRING.comapFlatMap(
            name -> {
                for (AreaState value : values()) {
                    if (value.name().toLowerCase(Locale.ROOT).equals(name)) {
                        return DataResult.success(value);
                    }
                }
                return DataResult.error(() -> "unknown area state '" + name + "'");
            },
            value -> value.name().toLowerCase(Locale.ROOT));
}
