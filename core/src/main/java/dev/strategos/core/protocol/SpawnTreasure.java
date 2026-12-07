package dev.strategos.core.protocol;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.shared.Hasher;
import dev.strategos.core.shared.TemplateId;

/** Admin map population (ECO-11): a local column and the absolute Y at which the worker stands. */
@CoreApi
public record SpawnTreasure(TemplateId template, int x, int y, int z) implements Command {
    static final MapCodec<SpawnTreasure> CODEC = RecordCodecBuilder.mapCodec(i -> i.group(
                    TemplateId.CODEC.fieldOf("template").forGetter(SpawnTreasure::template),
                    Codec.INT.fieldOf("x").forGetter(SpawnTreasure::x),
                    Codec.INT.fieldOf("y").forGetter(SpawnTreasure::y),
                    Codec.INT.fieldOf("z").forGetter(SpawnTreasure::z))
            .apply(i, SpawnTreasure::new));

    /** The template and its cell, wire ID 41. */
    static final WireCodec<SpawnTreasure> WIRE = new WireCodec<>() {
        @Override
        public void write(WireWriter out, SpawnTreasure value) {
            WireCodecs.TEMPLATE_ID.write(out, value.template());
            out.writeZigZag(value.x()).writeZigZag(value.y()).writeZigZag(value.z());
        }

        @Override
        public SpawnTreasure read(WireReader in) {
            return new SpawnTreasure(
                    WireCodecs.TEMPLATE_ID.read(in), in.readZigZagInt(), in.readZigZagInt(), in.readZigZagInt());
        }

        @Override
        public int maxSize() {
            return WireCodecs.TEMPLATE_ID.maxSize() + 15;
        }
    };

    @Override
    public void hashInto(Hasher h) {
        h.putByte((byte) 41);
        h.putString(template.value()).putInt(x).putInt(y).putInt(z);
    }
}
