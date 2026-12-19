package dev.strategos.core.sim.replicate;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.sim.MatchBounds;
import dev.strategos.core.sim.build.BuildingStore;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * One viewer's immutable observed enemy buildings. The watermark rejects older events, and cleared handles prevent
 * observations from the current watermark tick from resurrecting sites; {@link BuildingMemories} maintains, hashes,
 * and persists these records per faction.
 */
@CoreApi
public record BuildingMemory(long updatedAt, List<Seen> buildings, List<Integer> cleared) {
    public static final int MAX_BUILDINGS = 4096;
    private static final Codec<Long> TICK = Codec.LONG.validate(
            tick -> tick >= 0 ? DataResult.success(tick) : DataResult.error(() -> "negative observation tick"));
    public static final Codec<BuildingMemory> CODEC = RecordCodecBuilder.<Saved>create(i -> i.group(
                            TICK.fieldOf("updatedAt").forGetter(Saved::updatedAt),
                            Seen.CODEC
                                    .listOf(0, MAX_BUILDINGS)
                                    .fieldOf("buildings")
                                    .forGetter(Saved::buildings),
                            Seen.BUILDING_HANDLE
                                    .listOf(0, MAX_BUILDINGS)
                                    .optionalFieldOf("cleared", List.of())
                                    .forGetter(Saved::cleared))
                    .apply(i, Saved::new))
            .comapFlatMap(
                    BuildingMemory::read,
                    memory -> new Saved(memory.updatedAt(), memory.buildings(), memory.cleared()));

    public BuildingMemory(long updatedAt, List<Seen> buildings) {
        this(updatedAt, buildings, List.of());
    }

    public BuildingMemory {
        if (updatedAt < 0 || buildings.size() > MAX_BUILDINGS || cleared.size() > MAX_BUILDINGS) {
            throw new IllegalArgumentException("invalid building memory watermark or size");
        }
        List<Integer> sortedCleared = new ArrayList<>(cleared);
        sortedCleared.sort(Integer::compareUnsigned);
        for (int i = 0; i < sortedCleared.size(); i++) {
            int handle = sortedCleared.get(i);
            if (!Seen.validHandle(handle) || (i > 0 && sortedCleared.get(i - 1) == handle)) {
                throw new IllegalArgumentException("invalid or duplicate cleared building handle");
            }
        }
        List<Seen> sorted = new ArrayList<>(buildings);
        sorted.sort((a, b) -> Integer.compareUnsigned(a.handle(), b.handle()));
        for (int i = 0; i < sorted.size(); i++) {
            if (sorted.get(i).tick() > updatedAt) {
                throw new IllegalArgumentException("building observation after snapshot watermark");
            }
            if (containsHandle(sortedCleared, sorted.get(i).handle())) {
                throw new IllegalArgumentException("remembered building handle was cleared at watermark");
            }
            if (i > 0 && sorted.get(i - 1).handle() == sorted.get(i).handle()) {
                throw new IllegalArgumentException("duplicate remembered building handle");
            }
        }
        buildings = List.copyOf(sorted);
        cleared = List.copyOf(sortedCleared);
    }

    public static BuildingMemory empty() {
        return new BuildingMemory(0, List.of());
    }

    /** Replace only with a fresh positive observation, never a read of the hidden world. */
    public BuildingMemory observe(Seen observed) {
        requireFresh(observed.tick());
        List<Integer> currentClears = observed.tick() == updatedAt ? cleared : List.of();
        if (containsHandle(currentClears, observed.handle())) {
            throw new IllegalArgumentException("building handle was cleared at observation tick");
        }
        List<Seen> out = new ArrayList<>();
        for (Seen old : buildings) {
            if (old.handle() != observed.handle()) {
                out.add(old);
            }
        }
        out.add(observed);
        return new BuildingMemory(observed.tick(), out, currentClears);
    }

    /** Positive empty-site observation; omission from the current live building list is not evidence. */
    public BuildingMemory scoutedEmpty(int handle, long tick) {
        if (!Seen.validHandle(handle)) {
            throw new IllegalArgumentException("invalid empty-site building handle");
        }
        requireFresh(tick);
        List<Integer> currentClears = tick == updatedAt ? cleared : List.of();
        if (containsHandle(currentClears, handle)) return this;
        List<Integer> nextClears = new ArrayList<>(currentClears);
        nextClears.add(handle);
        List<Seen> out = new ArrayList<>();
        for (Seen old : buildings) {
            if (old.handle() != handle) {
                out.add(old);
            }
        }
        return new BuildingMemory(tick, out, nextClears);
    }

    private static boolean containsHandle(List<Integer> handles, int handle) {
        return Collections.binarySearch(handles, handle, Integer::compareUnsigned) >= 0;
    }

    private void requireFresh(long tick) {
        if (tick < updatedAt) {
            throw new IllegalArgumentException("observation predates memory watermark");
        }
    }

    private static DataResult<BuildingMemory> read(Saved saved) {
        try {
            return DataResult.success(new BuildingMemory(saved.updatedAt(), saved.buildings(), saved.cleared()));
        } catch (IllegalArgumentException e) {
            return DataResult.error(() -> "invalid building memory: " + e.getMessage());
        }
    }

    private record Saved(long updatedAt, List<Seen> buildings, List<Integer> cleared) {}

    /** The claiming radius in blocks and weight at the time the building was seen. */
    public record Influence(int radius, int weight) {
        static final Influence NONE = new Influence(0, 0);

        private static final Codec<Influence> CODEC = RecordCodecBuilder.create(i -> i.group(
                        Codec.intRange(0, 256).fieldOf("radius").forGetter(Influence::radius),
                        Codec.INT.fieldOf("weight").forGetter(Influence::weight))
                .apply(i, Influence::new));
    }

    /**
     * Last observed building identity, placement, health in 255ths, and territory influence.
     * {@code tick} records when the viewer first learned or last observed a change to these values.
     * Continued sight of an unchanged building leaves it untouched.
     */
    public record Seen(
            int handle,
            TemplateId template,
            int owner,
            int x,
            int y,
            int z,
            int rotation,
            int health,
            long tick,
            int spanX,
            int spanZ,
            boolean complete,
            Influence influence) {
        private static final Codec<Integer> BUILDING_HANDLE = Codec.INT.validate(handle ->
                validHandle(handle) ? DataResult.success(handle) : DataResult.error(() -> "invalid building handle"));
        private static final Codec<Long> OBSERVED_TICK = Codec.LONG.validate(
                value -> value >= 0 ? DataResult.success(value) : DataResult.error(() -> "negative observation tick"));
        private static final Codec<Integer> SPAN = Codec.intRange(1, MatchBounds.MAX_SIZE);
        public static final Codec<Seen> CODEC = RecordCodecBuilder.create(i -> i.group(
                        BUILDING_HANDLE.fieldOf("handle").forGetter(Seen::handle),
                        TemplateId.CODEC.fieldOf("template").forGetter(Seen::template),
                        Codec.intRange(0, FactionSlot.MAX).fieldOf("owner").forGetter(Seen::owner),
                        Codec.INT.fieldOf("x").forGetter(Seen::x),
                        Codec.INT.fieldOf("y").forGetter(Seen::y),
                        Codec.INT.fieldOf("z").forGetter(Seen::z),
                        Codec.intRange(0, 3).fieldOf("rotation").forGetter(Seen::rotation),
                        Codec.intRange(0, 255).fieldOf("health").forGetter(Seen::health),
                        OBSERVED_TICK.fieldOf("tick").forGetter(Seen::tick),
                        SPAN.optionalFieldOf("spanX", 1).forGetter(Seen::spanX),
                        SPAN.optionalFieldOf("spanZ", 1).forGetter(Seen::spanZ),
                        Codec.BOOL.optionalFieldOf("complete", false).forGetter(Seen::complete),
                        Influence.CODEC
                                .optionalFieldOf("influence", Influence.NONE)
                                .forGetter(Seen::influence))
                .apply(i, Seen::new));

        private static boolean validHandle(int handle) {
            return Handle.generation(handle) > 0 && Handle.index(handle) >= BuildingStore.BASE;
        }

        /** Legacy observations recorded the anchor alone. */
        public Seen(
                int handle, TemplateId template, int owner, int x, int y, int z, int rotation, int health, long tick) {
            this(handle, template, owner, x, y, z, rotation, health, tick, 1, 1);
        }

        /** Legacy observations with a footprint but no completion state. */
        public Seen(
                int handle,
                TemplateId template,
                int owner,
                int x,
                int y,
                int z,
                int rotation,
                int health,
                long tick,
                int spanX,
                int spanZ) {
            this(handle, template, owner, x, y, z, rotation, health, tick, spanX, spanZ, false, Influence.NONE);
        }

        public Seen {
            if (!validHandle(handle)
                    || owner < 0
                    || owner > FactionSlot.MAX
                    || rotation < 0
                    || rotation > 3
                    || health < 0
                    || health > 255
                    || tick < 0
                    || spanX < 1
                    || spanX > MatchBounds.MAX_SIZE
                    || spanZ < 1
                    || spanZ > MatchBounds.MAX_SIZE) {
                throw new IllegalArgumentException("invalid observed building");
            }
        }
    }
}
