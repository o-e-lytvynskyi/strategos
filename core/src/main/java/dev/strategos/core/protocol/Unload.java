package dev.strategos.core.protocol;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.shared.Hasher;

/**
 * Sail own {@code transport} to the landing nearest the land cell match-local ({@code x}, {@code z}) and put everyone
 * aboard ashore there (UNIT-08), each unit walking on toward the cell.
 */
@CoreApi
public record Unload(int transport, int x, int z) implements Command {
    static final MapCodec<Unload> CODEC = RecordCodecBuilder.mapCodec(i -> i.group(
                    Codec.INT.fieldOf("transport").forGetter(Unload::transport),
                    Codec.INT.fieldOf("x").forGetter(Unload::x),
                    Codec.INT.fieldOf("z").forGetter(Unload::z))
            .apply(i, Unload::new));

    /** The transport's handle, then the goal cell; wire id 52. */
    static final WireCodec<Unload> WIRE = new WireCodec<>() {
        @Override
        public void write(WireWriter out, Unload value) {
            out.writeVarInt(value.transport());
            out.writeZigZag(value.x()).writeZigZag(value.z());
        }

        @Override
        public Unload read(WireReader in) {
            return new Unload(in.readVarInt(), in.readZigZagInt(), in.readZigZagInt());
        }

        @Override
        public int maxSize() {
            return 15;
        }
    };

    @Override
    public void hashInto(Hasher h) {
        h.putByte((byte) 52); // the command type: ... 50 SpawnShoals, 51 Load, 52 Unload
        h.putInt(transport).putInt(x).putInt(z);
    }
}
