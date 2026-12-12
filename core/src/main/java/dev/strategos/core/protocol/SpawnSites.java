package dev.strategos.core.protocol;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.shared.Hasher;
import java.util.ArrayList;
import java.util.List;

/**
 * Admin start of a match's sacred sites (MATCH-15, T13): one on each of {@code cells} (the map's own, match-local
 * columns, the beacon's) where a 3 by 3 pad fits, and {@code seeded} more at places the match's seed picks.
 */
@CoreApi
public record SpawnSites(List<Cell> cells, int seeded) implements Command {
    /** Most cells one command names, as many sites as a match holds. */
    public static final int MAX_CELLS = 16;

    /** A match-local column. */
    @CoreApi
    public record Cell(int x, int z) {
        static final Codec<Cell> CODEC = RecordCodecBuilder.create(i -> i.group(
                        Codec.INT.fieldOf("x").forGetter(Cell::x),
                        Codec.INT.fieldOf("z").forGetter(Cell::z))
                .apply(i, Cell::new));
    }

    static final MapCodec<SpawnSites> CODEC = RecordCodecBuilder.mapCodec(i -> i.group(
                    Cell.CODEC.listOf().optionalFieldOf("cells", List.of()).forGetter(SpawnSites::cells),
                    Codec.INT.optionalFieldOf("seeded", 0).forGetter(SpawnSites::seeded))
            .apply(i, SpawnSites::new));

    /** The cells (count, then each column) and the seeded count, wire id 45. */
    static final WireCodec<SpawnSites> WIRE = new WireCodec<>() {
        @Override
        public void write(WireWriter out, SpawnSites value) {
            out.writeVarInt(value.cells().size());
            for (Cell c : value.cells()) {
                out.writeZigZag(c.x()).writeZigZag(c.z());
            }
            out.writeVarInt(value.seeded());
        }

        @Override
        public SpawnSites read(WireReader in) {
            int n = in.readVarInt(MAX_CELLS);
            List<Cell> cells = new ArrayList<>(n);
            for (int k = 0; k < n; k++) {
                cells.add(new Cell(in.readZigZagInt(), in.readZigZagInt()));
            }
            return new SpawnSites(cells, in.readVarInt());
        }

        @Override
        public int maxSize() {
            return 5 + MAX_CELLS * 10 + 5;
        }
    };

    public SpawnSites {
        cells = List.copyOf(cells);
    }

    @Override
    public void hashInto(Hasher h) {
        h.putByte((byte) 45);
        h.putInt(cells.size());
        for (Cell c : cells) {
            h.putInt(c.x()).putInt(c.z());
        }
        h.putInt(seeded);
    }
}
