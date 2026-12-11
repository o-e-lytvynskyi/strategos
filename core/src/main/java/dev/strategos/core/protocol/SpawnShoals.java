package dev.strategos.core.protocol;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.shared.Hasher;
import java.util.ArrayList;
import java.util.List;

/**
 * Admin start of a match's fish shoals (UNIT-08, M14 T22): one shoal of {@code amount} whole food on each of {@code
 * cells}, the map's own {@code shoal_<n>} sites (match-local columns, {@code y} relative to the band).
 */
@CoreApi
public record SpawnShoals(List<Cell> cells, int amount) implements Command {
    /** Most cells one command names. */
    public static final int MAX_CELLS = 64;

    /** The most food one shoal holds, in whole units. */
    public static final int MAX_AMOUNT = 100_000;

    /** A shoal's site: a match-local column and the height of the water's surface above the band's bottom. */
    @CoreApi
    public record Cell(int x, int y, int z) {
        static final Codec<Cell> CODEC = RecordCodecBuilder.create(i -> i.group(
                        Codec.INT.fieldOf("x").forGetter(Cell::x),
                        Codec.INT.fieldOf("y").forGetter(Cell::y),
                        Codec.INT.fieldOf("z").forGetter(Cell::z))
                .apply(i, Cell::new));
    }

    static final MapCodec<SpawnShoals> CODEC = RecordCodecBuilder.mapCodec(i -> i.group(
                    Cell.CODEC.listOf().fieldOf("cells").forGetter(SpawnShoals::cells),
                    Codec.INT.fieldOf("amount").forGetter(SpawnShoals::amount))
            .apply(i, SpawnShoals::new));

    /** The cells (count, then each site) and the amount, wire id 50. */
    static final WireCodec<SpawnShoals> WIRE = new WireCodec<>() {
        @Override
        public void write(WireWriter out, SpawnShoals value) {
            out.writeVarInt(value.cells().size());
            for (Cell c : value.cells()) {
                out.writeZigZag(c.x()).writeZigZag(c.y()).writeZigZag(c.z());
            }
            out.writeVarInt(value.amount());
        }

        @Override
        public SpawnShoals read(WireReader in) {
            int n = in.readVarInt(MAX_CELLS);
            List<Cell> cells = new ArrayList<>(n);
            for (int k = 0; k < n; k++) {
                cells.add(new Cell(in.readZigZagInt(), in.readZigZagInt(), in.readZigZagInt()));
            }
            return new SpawnShoals(cells, in.readVarInt(MAX_AMOUNT));
        }

        @Override
        public int maxSize() {
            return 5 + MAX_CELLS * 15 + 5;
        }
    };

    public SpawnShoals {
        cells = List.copyOf(cells);
    }

    @Override
    public void hashInto(Hasher h) {
        h.putByte((byte) 50); // the command type: ... 48 SetRelation, 49 Tribute, 50 SpawnShoals
        h.putInt(cells.size());
        for (Cell c : cells) {
            h.putInt(c.x()).putInt(c.y()).putInt(c.z());
        }
        h.putInt(amount);
    }
}
