package dev.strategos.core.protocol;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.shared.Hasher;

/**
 * Bombards the ground cell at match-local ({@code x}, {@code y}, {@code z}) with ranged splash fire (CMB-15).
 */
@CoreApi
public record AttackGround(UnitSet units, int x, int y, int z, QueueMode mode) implements Command {
    static final MapCodec<AttackGround> CODEC = RecordCodecBuilder.mapCodec(i -> i.group(
                    UnitSet.CODEC.fieldOf("units").forGetter(AttackGround::units),
                    Codec.INT.fieldOf("x").forGetter(AttackGround::x),
                    Codec.INT.fieldOf("y").forGetter(AttackGround::y),
                    Codec.INT.fieldOf("z").forGetter(AttackGround::z),
                    QueueMode.CODEC.fieldOf("mode").forGetter(AttackGround::mode))
            .apply(i, AttackGround::new));

    /** Units, target cell, queue mode; wire id 42. */
    static final WireCodec<AttackGround> WIRE = new WireCodec<>() {
        @Override
        public void write(WireWriter out, AttackGround value) {
            WireCodecs.UNIT_SET.write(out, value.units());
            out.writeZigZag(value.x()).writeZigZag(value.y()).writeZigZag(value.z());
            WireCodecs.QUEUE_MODE.write(out, value.mode());
        }

        @Override
        public AttackGround read(WireReader in) {
            return new AttackGround(
                    WireCodecs.UNIT_SET.read(in),
                    in.readZigZagInt(),
                    in.readZigZagInt(),
                    in.readZigZagInt(),
                    WireCodecs.QUEUE_MODE.read(in));
        }

        @Override
        public int maxSize() {
            return WireCodecs.UNIT_SET.maxSize() + 15 + WireCodecs.QUEUE_MODE.maxSize();
        }
    };

    /** Replaces the units' orders. */
    public static AttackGround replace(UnitSet units, int x, int y, int z) {
        return new AttackGround(units, x, y, z, QueueMode.REPLACE);
    }

    @Override
    public void hashInto(Hasher h) {
        h.putByte((byte) 42);
        units.hashInto(h);
        h.putInt(x).putInt(y).putInt(z).putString(mode.id());
    }
}
