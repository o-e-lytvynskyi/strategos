package dev.strategos.core.protocol;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.strategos.core.shared.Hasher;

/**
 * Send {@code units}, own traders, on a trade route to {@code market} (ECO-13, M14 T17): a finished market of their
 * faction or an ally's at least 32 blocks from the nearest finished market of their own, which is their
 * home. Each walks to {@code market}, then back, for ever, earning at every arrival; replaces the units' orders
 * or joins them, as {@code mode} says.
 */
public record Trade(UnitSet units, int market, QueueMode mode) implements Command {
    static final MapCodec<Trade> CODEC = RecordCodecBuilder.mapCodec(i -> i.group(
                    UnitSet.CODEC.fieldOf("units").forGetter(Trade::units),
                    Codec.INT.fieldOf("market").forGetter(Trade::market),
                    QueueMode.CODEC.fieldOf("mode").forGetter(Trade::mode))
            .apply(i, Trade::new));

    /** Units, the far market's handle, queue mode; wire id 47. */
    static final WireCodec<Trade> WIRE = new WireCodec<>() {
        @Override
        public void write(WireWriter out, Trade value) {
            WireCodecs.UNIT_SET.write(out, value.units());
            out.writeVarInt(value.market());
            WireCodecs.QUEUE_MODE.write(out, value.mode());
        }

        @Override
        public Trade read(WireReader in) {
            return new Trade(WireCodecs.UNIT_SET.read(in), in.readVarInt(), WireCodecs.QUEUE_MODE.read(in));
        }

        @Override
        public int maxSize() {
            return WireCodecs.UNIT_SET.maxSize() + 5 + WireCodecs.QUEUE_MODE.maxSize();
        }
    };

    /** Replaces the units' orders. */
    public static Trade replace(UnitSet units, int market) {
        return new Trade(units, market, QueueMode.REPLACE);
    }

    @Override
    public void hashInto(Hasher h) {
        h.putByte((byte) 47); // the command type: ... 45 SpawnSites, 46 Barter, 47 Trade
        units.hashInto(h);
        h.putInt(market).putString(mode.id());
    }
}
