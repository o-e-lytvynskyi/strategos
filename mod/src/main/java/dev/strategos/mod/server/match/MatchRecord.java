package dev.strategos.mod.server.match;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.strategos.core.shared.Hex64;
import dev.strategos.core.shared.MatchId;
import dev.strategos.core.sim.MatchLifecycle;
import java.util.Locale;
import java.util.Optional;

/**
 * What the match registry blob keeps of a saved match: where it lives, its seed, its lifecycle, who made it, the save
 * epoch of its last blob, why it faulted if it did, the map package it was made on (M1, optional), the earliest tick a
 * snapshot may restore (M12), and the open-world area id it runs on (M13 T9, optional). The match itself is in its own blob.
 */
public record MatchRecord(
        MatchId id,
        MatchSpace space,
        long seed,
        MatchLifecycle lifecycle,
        MatchSource source,
        long lastEpoch,
        Optional<String> faultMessage,
        Optional<String> map,
        long minimumSnapshotTick,
        Optional<Integer> areaId) {
    private static final Codec<MatchLifecycle> LIFECYCLE = byName(MatchLifecycle.values());
    private static final Codec<MatchSource> SOURCE = byName(MatchSource.values());

    public static final Codec<MatchRecord> CODEC = RecordCodecBuilder.create(i -> i.group(
                    MatchId.CODEC.fieldOf("id").forGetter(MatchRecord::id),
                    MatchSpace.CODEC.fieldOf("space").forGetter(MatchRecord::space),
                    Hex64.CODEC.fieldOf("seed").forGetter(MatchRecord::seed),
                    LIFECYCLE.fieldOf("lifecycle").forGetter(MatchRecord::lifecycle),
                    SOURCE.fieldOf("source").forGetter(MatchRecord::source),
                    Codec.LONG.fieldOf("lastEpoch").forGetter(MatchRecord::lastEpoch),
                    Codec.STRING.optionalFieldOf("faultMessage").forGetter(MatchRecord::faultMessage),
                    Codec.STRING.optionalFieldOf("map").forGetter(MatchRecord::map),
                    Codec.LONG.optionalFieldOf("minimumSnapshotTick", 0L).forGetter(MatchRecord::minimumSnapshotTick),
                    Codec.INT.optionalFieldOf("areaId").forGetter(MatchRecord::areaId))
            .apply(i, MatchRecord::new));

    public MatchRecord {
        if (minimumSnapshotTick < 0) {
            throw new IllegalArgumentException("minimum snapshot tick is negative");
        }
    }

    /** A record of a match made without an open-world area. */
    public MatchRecord(
            MatchId id,
            MatchSpace space,
            long seed,
            MatchLifecycle lifecycle,
            MatchSource source,
            long lastEpoch,
            Optional<String> faultMessage,
            Optional<String> map,
            long minimumSnapshotTick) {
        this(id, space, seed, lifecycle, source, lastEpoch, faultMessage, map, minimumSnapshotTick, Optional.empty());
    }

    /** A record of a match on an open-world area, or not, with no persisted startup floor. */
    public MatchRecord(
            MatchId id,
            MatchSpace space,
            long seed,
            MatchLifecycle lifecycle,
            MatchSource source,
            long lastEpoch,
            Optional<String> faultMessage,
            Optional<String> map,
            Optional<Integer> areaId) {
        this(id, space, seed, lifecycle, source, lastEpoch, faultMessage, map, 0L, areaId);
    }

    /** A record whose match has no persisted startup floor and no open-world area. */
    public MatchRecord(
            MatchId id,
            MatchSpace space,
            long seed,
            MatchLifecycle lifecycle,
            MatchSource source,
            long lastEpoch,
            Optional<String> faultMessage,
            Optional<String> map) {
        this(id, space, seed, lifecycle, source, lastEpoch, faultMessage, map, 0L, Optional.empty());
    }

    /** A record of a match made without a map. */
    public MatchRecord(
            MatchId id,
            MatchSpace space,
            long seed,
            MatchLifecycle lifecycle,
            MatchSource source,
            long lastEpoch,
            Optional<String> faultMessage) {
        this(id, space, seed, lifecycle, source, lastEpoch, faultMessage, Optional.empty(), 0L, Optional.empty());
    }

    public MatchRecord withLifecycle(MatchLifecycle lifecycle, Optional<String> faultMessage) {
        return new MatchRecord(
                id, space, seed, lifecycle, source, lastEpoch, faultMessage, map, minimumSnapshotTick, areaId);
    }

    public MatchRecord withLastEpoch(long lastEpoch) {
        return new MatchRecord(
                id, space, seed, lifecycle, source, lastEpoch, faultMessage, map, minimumSnapshotTick, areaId);
    }

    MatchRecord withMinimumSnapshotTick(long tick) {
        return new MatchRecord(id, space, seed, lifecycle, source, lastEpoch, faultMessage, map, tick, areaId);
    }

    /** An enum by its lower-case name, never its ordinal, so reordering constants cannot change a save. */
    private static <E extends Enum<E>> Codec<E> byName(E[] values) {
        return Codec.STRING.comapFlatMap(
                name -> {
                    for (E value : values) {
                        if (value.name().toLowerCase(Locale.ROOT).equals(name)) {
                            return DataResult.success(value);
                        }
                    }
                    return DataResult.error(() -> "unknown value '" + name + "'");
                },
                value -> value.name().toLowerCase(Locale.ROOT));
    }
}
