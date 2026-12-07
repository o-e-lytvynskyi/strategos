package dev.strategos.core.sim.persist;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.sim.econ.TreasureStore;

/** Bounded ECO-11 records. Cross-record and match-space checks run after decoding the enclosing match. */
final class TreasureCodec {
    private static final Codec<TreasureStore.Pile> PILE = RecordCodecBuilder.create(i -> i.group(
                    Codec.intRange(1, TreasureStore.LIMIT).fieldOf("id").forGetter(TreasureStore.Pile::id),
                    TemplateId.CODEC.fieldOf("template").forGetter(TreasureStore.Pile::template),
                    Codec.INT.fieldOf("x").forGetter(TreasureStore.Pile::x),
                    Codec.INT.fieldOf("y").forGetter(TreasureStore.Pile::y),
                    Codec.INT.fieldOf("z").forGetter(TreasureStore.Pile::z),
                    Codec.INT.fieldOf("resource").forGetter(TreasureStore.Pile::resource),
                    Codec.LONG.fieldOf("amount").forGetter(TreasureStore.Pile::amount),
                    Codec.string(1, 256).fieldOf("block").forGetter(TreasureStore.Pile::block))
            .apply(i, TreasureStore.Pile::new));

    static final Codec<TreasureStore.Saved> SAVED = RecordCodecBuilder.create(i -> i.group(
                    Codec.intRange(1, TreasureStore.LIMIT + 1).fieldOf("nextId").forGetter(TreasureStore.Saved::nextId),
                    PILE.listOf(0, TreasureStore.LIMIT).fieldOf("active").forGetter(TreasureStore.Saved::active),
                    PILE.listOf(0, TreasureStore.LIMIT).fieldOf("spent").forGetter(TreasureStore.Saved::spent))
            .apply(i, TreasureStore.Saved::new));

    private TreasureCodec() {}
}
