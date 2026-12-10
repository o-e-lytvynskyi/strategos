package dev.strategos.core.protocol;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.Hasher;

/**
 * Barter at a market (ECO-13, M14 T16): faction {@code faction} sells {@code lots} lots of resource {@code sell}, a
 * hundred each, for resource {@code buy}, at the faction's own prices, the lots struck one by one. The resources are
 * indices into the match's economy; the faction must own a finished market.
 */
@CoreApi
public record Barter(FactionSlot faction, int sell, int buy, int lots) implements Command {
    /** The most lots one command sells. */
    public static final int MAX_LOTS = 100;

    static final MapCodec<Barter> CODEC = RecordCodecBuilder.mapCodec(i -> i.group(
                    FactionSlot.CODEC.fieldOf("faction").forGetter(Barter::faction),
                    Codec.INT.fieldOf("sell").forGetter(Barter::sell),
                    Codec.INT.fieldOf("buy").forGetter(Barter::buy),
                    Codec.INT.fieldOf("lots").forGetter(Barter::lots))
            .apply(i, Barter::new));

    /** The faction, the resource sold, the resource bought and the lots; wire id 46. */
    static final WireCodec<Barter> WIRE = new WireCodec<>() {
        @Override
        public void write(WireWriter out, Barter value) {
            WireCodecs.FACTION_SLOT.write(out, value.faction());
            out.writeVarInt(value.sell()).writeVarInt(value.buy()).writeVarInt(value.lots());
        }

        @Override
        public Barter read(WireReader in) {
            FactionSlot faction = WireCodecs.FACTION_SLOT.read(in);
            int sell = in.readVarInt(FactionState.MAX_RESOURCES);
            int buy = in.readVarInt(FactionState.MAX_RESOURCES);
            return new Barter(faction, sell, buy, in.readVarInt(MAX_LOTS));
        }

        @Override
        public int maxSize() {
            return WireCodecs.FACTION_SLOT.maxSize() + 3 * 5;
        }
    };

    @Override
    public void hashInto(Hasher h) {
        h.putByte((byte) 46); // the command type: ... 45 SpawnSites, 46 Barter
        h.putInt(faction.value()).putInt(sell).putInt(buy).putInt(lots);
    }
}
