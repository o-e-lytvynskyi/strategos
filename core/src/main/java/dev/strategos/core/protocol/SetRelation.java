package dev.strategos.core.protocol;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.Hasher;

/**
 * Faction {@code from}'s stance toward faction {@code to} (MATCH-11, M14 T18): {@link #ALLY}, {@link #NEUTRAL} or
 * {@link #ENEMY}. A pair fights when either side's stance is ENEMY and is allied only when both say ALLY. Only an open
 * match (the setup's {@code diplomacy} option) takes it; it takes effect at once.
 */
@CoreApi
public record SetRelation(FactionSlot from, FactionSlot to, int stance) implements Command {
    public static final int ALLY = 0;
    public static final int NEUTRAL = 1;
    public static final int ENEMY = 2;

    static final MapCodec<SetRelation> CODEC = RecordCodecBuilder.mapCodec(i -> i.group(
                    FactionSlot.CODEC.fieldOf("from").forGetter(SetRelation::from),
                    FactionSlot.CODEC.fieldOf("to").forGetter(SetRelation::to),
                    Codec.intRange(ALLY, ENEMY).fieldOf("stance").forGetter(SetRelation::stance))
            .apply(i, SetRelation::new));

    public SetRelation {
        if (stance < ALLY || stance > ENEMY) {
            throw new IllegalArgumentException("stance " + stance + " is none of ALLY, NEUTRAL, ENEMY");
        }
    }

    /** The two factions and the stance; wire id 48. */
    static final WireCodec<SetRelation> WIRE = new WireCodec<>() {
        @Override
        public void write(WireWriter out, SetRelation value) {
            WireCodecs.FACTION_SLOT.write(out, value.from());
            WireCodecs.FACTION_SLOT.write(out, value.to());
            out.writeByte(value.stance());
        }

        @Override
        public SetRelation read(WireReader in) {
            FactionSlot from = WireCodecs.FACTION_SLOT.read(in);
            FactionSlot to = WireCodecs.FACTION_SLOT.read(in);
            try {
                return new SetRelation(from, to, in.readUnsignedByte());
            } catch (IllegalArgumentException e) {
                throw new WireException(String.valueOf(e.getMessage()));
            }
        }

        @Override
        public int maxSize() {
            return 2 * WireCodecs.FACTION_SLOT.maxSize() + 1;
        }
    };

    @Override
    public void hashInto(Hasher h) {
        h.putByte((byte) 48); // the command type: ... 46 Barter, 47 Trade, 48 SetRelation
        h.putInt(from.value()).putInt(to.value()).putInt(stance);
    }
}
