package dev.strategos.core.protocol;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.shared.Hasher;

/**
 * Send own land {@code units} aboard own {@code transport} (UNIT-08): the ship sails to the landing nearest the units
 * and each unit walks to the land cell beside it and boards while there is room, else its order fails. Replaces the
 * units' orders, as a garrison does.
 */
@CoreApi
public record Load(UnitSet units, int transport) implements Command {
    static final MapCodec<Load> CODEC = RecordCodecBuilder.mapCodec(i -> i.group(
                    UnitSet.CODEC.fieldOf("units").forGetter(Load::units),
                    Codec.INT.fieldOf("transport").forGetter(Load::transport))
            .apply(i, Load::new));

    /** Units, the transport's handle; wire id 51. */
    static final WireCodec<Load> WIRE = new WireCodec<>() {
        @Override
        public void write(WireWriter out, Load value) {
            WireCodecs.UNIT_SET.write(out, value.units());
            out.writeVarInt(value.transport());
        }

        @Override
        public Load read(WireReader in) {
            return new Load(WireCodecs.UNIT_SET.read(in), in.readVarInt());
        }

        @Override
        public int maxSize() {
            return WireCodecs.UNIT_SET.maxSize() + 5;
        }
    };

    @Override
    public void hashInto(Hasher h) {
        h.putByte((byte) 51); // the command type: ... 49 Tribute, 50 SpawnShoals, 51 Load, 52 Unload
        units.hashInto(h);
        h.putInt(transport);
    }
}
