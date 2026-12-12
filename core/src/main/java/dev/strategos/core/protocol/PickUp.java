package dev.strategos.core.protocol;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.shared.Hasher;

/**
 * Sends own infantry {@code units} to take relic {@code relic} (MATCH-10, T12) off the ground: each walks to its cell
 * and takes it, one relic to a unit. A relic that is carried or held, a unit that cannot carry one or already does,
 * are refused.
 */
@CoreApi
public record PickUp(UnitSet units, int relic, QueueMode mode) implements Command {
    static final MapCodec<PickUp> CODEC = RecordCodecBuilder.mapCodec(i -> i.group(
                    UnitSet.CODEC.fieldOf("units").forGetter(PickUp::units),
                    Codec.INT.fieldOf("relic").forGetter(PickUp::relic),
                    QueueMode.CODEC.fieldOf("mode").forGetter(PickUp::mode))
            .apply(i, PickUp::new));

    /** Units, the relic's id, queue mode; wire id 43. */
    static final WireCodec<PickUp> WIRE = new WireCodec<>() {
        @Override
        public void write(WireWriter out, PickUp value) {
            WireCodecs.UNIT_SET.write(out, value.units());
            out.writeVarInt(value.relic());
            WireCodecs.QUEUE_MODE.write(out, value.mode());
        }

        @Override
        public PickUp read(WireReader in) {
            return new PickUp(WireCodecs.UNIT_SET.read(in), in.readVarInt(), WireCodecs.QUEUE_MODE.read(in));
        }

        @Override
        public int maxSize() {
            return WireCodecs.UNIT_SET.maxSize() + 5 + WireCodecs.QUEUE_MODE.maxSize();
        }
    };

    /** Replaces the units' orders. */
    public static PickUp replace(UnitSet units, int relic) {
        return new PickUp(units, relic, QueueMode.REPLACE);
    }

    @Override
    public void hashInto(Hasher h) {
        h.putByte((byte) 43);
        units.hashInto(h);
        h.putInt(relic).putString(mode.id());
    }
}
