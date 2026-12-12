package dev.strategos.core.protocol;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.Hasher;

/**
 * Tribute (MATCH-11, M14 T18): faction {@code from} gives faction {@code to} {@code amount} whole units of resource
 * {@code resource}, an index into the match's economy, at once and without a fee. Never to an enemy: the rule refuses
 * a pair at war.
 */
@CoreApi
public record Tribute(FactionSlot from, FactionSlot to, int resource, int amount) implements Command {
    /** The most units one command gives. */
    public static final int MAX_AMOUNT = 1_000_000;

    static final MapCodec<Tribute> CODEC = RecordCodecBuilder.mapCodec(i -> i.group(
                    FactionSlot.CODEC.fieldOf("from").forGetter(Tribute::from),
                    FactionSlot.CODEC.fieldOf("to").forGetter(Tribute::to),
                    Codec.INT.fieldOf("resource").forGetter(Tribute::resource),
                    Codec.INT.fieldOf("amount").forGetter(Tribute::amount))
            .apply(i, Tribute::new));

    /** The two factions, the resource and the units; wire id 49. */
    static final WireCodec<Tribute> WIRE = new WireCodec<>() {
        @Override
        public void write(WireWriter out, Tribute value) {
            WireCodecs.FACTION_SLOT.write(out, value.from());
            WireCodecs.FACTION_SLOT.write(out, value.to());
            out.writeVarInt(value.resource()).writeVarInt(value.amount());
        }

        @Override
        public Tribute read(WireReader in) {
            FactionSlot from = WireCodecs.FACTION_SLOT.read(in);
            FactionSlot to = WireCodecs.FACTION_SLOT.read(in);
            int resource = in.readVarInt(FactionState.MAX_RESOURCES);
            return new Tribute(from, to, resource, in.readVarInt(MAX_AMOUNT));
        }

        @Override
        public int maxSize() {
            return 2 * WireCodecs.FACTION_SLOT.maxSize() + 2 * 5;
        }
    };

    @Override
    public void hashInto(Hasher h) {
        h.putByte((byte) 49); // the command type: ... 47 Trade, 48 SetRelation, 49 Tribute
        h.putInt(from.value()).putInt(to.value()).putInt(resource).putInt(amount);
    }
}
