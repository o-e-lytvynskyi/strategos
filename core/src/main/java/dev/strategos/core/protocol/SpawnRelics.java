package dev.strategos.core.protocol;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.shared.Hasher;
import java.util.ArrayList;
import java.util.List;

/**
 * Admin start of a match's relics (MATCH-10, T12): one on each of {@code cells} (the map's own, match-local columns)
 * that is land, and {@code seeded} more at places the match's seed picks.
 */
@CoreApi
public record SpawnRelics(List<Cell> cells, int seeded) implements Command {
    /** Most cells one command names, as many relics as a match holds. */
    public static final int MAX_CELLS = 64;

    /** A match-local column. */
    @CoreApi
    public record Cell(int x, int z) {
        static final Codec<Cell> CODEC = RecordCodecBuilder.create(i -> i.group(
                        Codec.INT.fieldOf("x").forGetter(Cell::x),
                        Codec.INT.fieldOf("z").forGetter(Cell::z))
                .apply(i, Cell::new));
    }

    static final MapCodec<SpawnRelics> CODEC = RecordCodecBuilder.mapCodec(i -> i.group(
                    Cell.CODEC.listOf().optionalFieldOf("cells", List.of()).forGetter(SpawnRelics::cells),
                    Codec.INT.optionalFieldOf("seeded", 0).forGetter(SpawnRelics::seeded))
            .apply(i, SpawnRelics::new));

    /** The cells (count, then each column) and the seeded count, wire id 44. */
    static final WireCodec<SpawnRelics> WIRE = new WireCodec<>() {
        @Override
        public void write(WireWriter out, SpawnRelics value) {
            out.writeVarInt(value.cells().size());
            for (Cell c : value.cells()) {
                out.writeZigZag(c.x()).writeZigZag(c.z());
            }
            out.writeVarInt(value.seeded());
        }

        @Override
        public SpawnRelics read(WireReader in) {
            int n = in.readVarInt(MAX_CELLS);
            List<Cell> cells = new ArrayList<>(n);
            for (int k = 0; k < n; k++) {
                cells.add(new Cell(in.readZigZagInt(), in.readZigZagInt()));
            }
            return new SpawnRelics(cells, in.readVarInt());
        }

        @Override
        public int maxSize() {
            return 5 + MAX_CELLS * 10 + 5;
        }
    };

    public SpawnRelics {
        cells = List.copyOf(cells);
    }

    @Override
    public void hashInto(Hasher h) {
        h.putByte((byte) 44);
        h.putInt(cells.size());
        for (Cell c : cells) {
            h.putInt(c.x()).putInt(c.z());
        }
        h.putInt(seeded);
    }
}
