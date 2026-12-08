package dev.strategos.mod.server.area;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.regex.Pattern;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import org.jspecify.annotations.Nullable;

/**
 * Saved record of one claimed open-world area (MAP-06, M13 §2.7). {@code id} is monotonically allocated and never
 * reused; {@code name} matches {@link #NAME_PATTERN} and is unique among non-{@link AreaState#RELEASED} areas;
 * {@code pregenCursor} is the index of the next chunk to pregenerate in {@link AreaShape#orderedChunks()}.
 */
public record AreaRecord(
        int id, String name, ResourceKey<Level> level, AreaShape shape, AreaState state, int pregenCursor) {
    public static final Pattern NAME_PATTERN = Pattern.compile("[a-z0-9_]{1,32}");

    public static final Codec<AreaRecord> CODEC = RecordCodecBuilder.<Raw>create(i -> i.group(
                            Codec.INT.fieldOf("id").forGetter(Raw::id),
                            Codec.STRING.fieldOf("name").forGetter(Raw::name),
                            ResourceKey.codec(Registries.DIMENSION)
                                    .fieldOf("level")
                                    .forGetter(Raw::level),
                            AreaShape.CODEC.fieldOf("shape").forGetter(Raw::shape),
                            AreaState.CODEC.fieldOf("state").forGetter(Raw::state),
                            Codec.INT.fieldOf("pregenCursor").forGetter(Raw::pregenCursor))
                    .apply(i, Raw::new))
            .flatXmap(Raw::toRecord, r -> DataResult.success(Raw.of(r)));

    public AreaRecord {
        String problem = problem(id, name, shape, pregenCursor);
        if (problem != null) {
            throw new IllegalArgumentException(problem);
        }
    }

    public boolean isLive() {
        return state != AreaState.RELEASED;
    }

    public AreaRecord withState(AreaState newState) {
        return new AreaRecord(id, name, level, shape, newState, pregenCursor);
    }

    public AreaRecord withPregenCursor(int newCursor) {
        return new AreaRecord(id, name, level, shape, state, newCursor);
    }

    public AreaRecord withStateAndCursor(AreaState newState, int newCursor) {
        return new AreaRecord(id, name, level, shape, newState, newCursor);
    }

    private static @Nullable String problem(int id, String name, AreaShape shape, int pregenCursor) {
        if (id < 1) {
            return "area id " + id + " must be >= 1";
        }
        if (!NAME_PATTERN.matcher(name).matches()) {
            return "area name '" + name + "' must match [a-z0-9_]{1,32}";
        }
        int total = shape.chunkCount();
        if (pregenCursor < 0 || pregenCursor > total) {
            return "pregenCursor " + pregenCursor + " outside 0.." + total;
        }
        return null;
    }

    private record Raw(
            int id, String name, ResourceKey<Level> level, AreaShape shape, AreaState state, int pregenCursor) {
        static Raw of(AreaRecord r) {
            return new Raw(r.id(), r.name(), r.level(), r.shape(), r.state(), r.pregenCursor());
        }

        DataResult<AreaRecord> toRecord() {
            String problem = problem(id, name, shape, pregenCursor);
            return problem == null
                    ? DataResult.success(new AreaRecord(id, name, level, shape, state, pregenCursor))
                    : DataResult.error(() -> problem);
        }
    }
}
