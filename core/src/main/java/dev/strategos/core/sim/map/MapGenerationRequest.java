package dev.strategos.core.sim.map;

import dev.strategos.core.content.MapGeneration;
import dev.strategos.core.shared.CoreApi;
import java.util.Objects;

/** Validated, bounded inputs to M12's pure seeded generator. Validate before allocating terrain. */
@CoreApi
public record MapGenerationRequest(Script script, int size, long seed, int players, int version) {
    /** Bump when generation changes intentionally; seeds are reproducible within this version. */
    public static final int GENERATOR_VERSION = MapGeneration.CURRENT_VERSION;

    public MapGenerationRequest(Script script, int size, long seed, int players) {
        this(script, size, seed, players, GENERATOR_VERSION);
    }

    public MapGenerationRequest {
        Objects.requireNonNull(script);
        if (version != GENERATOR_VERSION) {
            throw new IllegalArgumentException("unsupported map generator version: " + version);
        }
        if (size != 256 && size != 384 && size != 512) {
            throw new IllegalArgumentException("unsupported generated map size: " + size);
        }
        if (players != 2 && players != 4) {
            throw new IllegalArgumentException("generated maps require two or four players: " + players);
        }
    }

    /** Stable script names for packages and presets; enum ordinals are never part of identity. */
    public enum Script {
        MAINLAND("mainland"),
        RIVER("river"),
        HIGHLANDS("highlands"),
        FOREST("forest");

        private final String id;

        Script(String id) {
            this.id = id;
        }

        public String id() {
            return id;
        }
    }
}
