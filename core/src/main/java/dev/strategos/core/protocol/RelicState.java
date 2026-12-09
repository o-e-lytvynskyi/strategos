package dev.strategos.core.protocol;

import dev.strategos.core.shared.CoreApi;
import java.util.ArrayList;
import java.util.List;

/**
 * The {@code relic_state} payload (MATCH-10, T12): every relic of match {@code matchId}, each with its id, where it is
 * ({@link #GROUND}, {@link #CARRIED} by the unit {@code holder}, {@link #HELD} in the building {@code holder}) and the
 * world position to draw it at, in match-local blocks rounded to a quarter. Relics are public, like territory: they
 * are objects of the map, and what a faction holds decides the match, so every player gets the same list, whatever
 * the fog. Sent to each player when it changes.
 */
@CoreApi
public record RelicState(int matchId, long tick, List<Entry> relics) {
    public static final int GROUND = 0;
    public static final int CARRIED = 1;
    public static final int HELD = 2;

    /** One relic. */
    @CoreApi
    public record Entry(int id, int kind, int holder, float x, float y, float z) {
        public Entry {
            if (id < 0 || kind < GROUND || kind > HELD) {
                throw new IllegalArgumentException("a relic entry out of range: " + id + " kind " + kind);
            }
        }
    }

    public RelicState {
        relics = List.copyOf(relics);
        if (relics.size() > 64) {
            throw new IllegalArgumentException(relics.size() + " relics, more than 64");
        }
    }

    /** The same state but for its tick. */
    public boolean sameAs(RelicState other) {
        return matchId == other.matchId && relics.equals(other.relics);
    }

    public static final WireCodec<RelicState> WIRE = new WireCodec<>() {
        @Override
        public void write(WireWriter out, RelicState s) {
            out.writeVarInt(s.matchId())
                    .writeVarLong(s.tick())
                    .writeVarInt(s.relics().size());
            for (Entry e : s.relics()) {
                out.writeVarInt(e.id())
                        .writeByte(e.kind())
                        .writeVarInt(e.holder())
                        .writeFloat(e.x())
                        .writeFloat(e.y())
                        .writeFloat(e.z());
            }
        }

        @Override
        public RelicState read(WireReader in) {
            int matchId = in.readVarInt();
            long tick = in.readVarLong();
            int n = in.readVarInt(64);
            List<Entry> out = new ArrayList<>(n);
            for (int k = 0; k < n; k++) {
                out.add(new Entry(
                        in.readVarInt(),
                        in.readUnsignedByte(),
                        in.readVarInt(),
                        in.readFloat(),
                        in.readFloat(),
                        in.readFloat()));
            }
            return new RelicState(matchId, tick, out);
        }

        @Override
        public int maxSize() {
            return 5 + 10 + 1 + 64 * (5 + 1 + 5 + 12);
        }
    };
}
