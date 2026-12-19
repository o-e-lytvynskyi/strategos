package dev.strategos.core.protocol;

import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.shared.TemplateId;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Full replacement of one viewer's last-observed building markers. Entries carry observed values only. */
@CoreApi
public record BuildingMemoryState(int matchId, long tick, List<Entry> entries) {
    public static final int MAX_ENTRIES = 4_096;
    private static final int MAP_SPAN = 2_048;
    private static final int BUILDING_INDEX_START = (Handle.MAX_INDEX + 1) / 2;

    /**
     * Footprint spans are already rotated and measured along world X/Z. The base height y is absolute.
     * {@code lastSeenTick} is the tick when the remembered building was first recorded or last changed.
     * Unchanged observations leave it untouched, so it cannot measure time since loss of sight.
     */
    public record Entry(
            int handle,
            TemplateId template,
            int owner,
            int x,
            int y,
            int z,
            int rotation,
            int spanX,
            int spanZ,
            int health,
            long lastSeenTick) {
        public Entry {
            Objects.requireNonNull(template);
            if (Handle.generation(handle) == 0
                    || Handle.index(handle) < BUILDING_INDEX_START
                    || template.value().length() > Limits.ID_BYTES
                    || owner < 0
                    || owner > FactionSlot.MAX
                    || rotation < 0
                    || rotation > 3
                    || health < 0
                    || health > 255
                    || lastSeenTick < 0
                    || !fits(x, spanX)
                    || !fits(z, spanZ)) {
                throw new IllegalArgumentException("invalid remembered building");
            }
        }

        private static boolean fits(int anchor, int span) {
            return anchor >= 0 && span > 0 && span <= MAP_SPAN && anchor <= MAP_SPAN - span;
        }
    }

    public BuildingMemoryState {
        if (matchId < 1 || tick < 0 || entries.size() > MAX_ENTRIES) {
            throw new IllegalArgumentException("invalid building memory frame");
        }
        var ordered = new ArrayList<>(entries);
        ordered.sort((a, b) -> Integer.compareUnsigned(a.handle(), b.handle()));
        for (int i = 0; i < ordered.size(); i++) {
            Entry entry = ordered.get(i);
            if (entry.lastSeenTick() > tick
                    || (i > 0 && entry.handle() == ordered.get(i - 1).handle())) {
                throw new IllegalArgumentException("future or duplicate remembered building");
            }
        }
        entries = List.copyOf(ordered);
    }

    public static final WireCodec<BuildingMemoryState> WIRE = new WireCodec<>() {
        @Override
        public void write(WireWriter out, BuildingMemoryState frame) {
            out.writeVarInt(frame.matchId).writeVarLong(frame.tick).writeVarInt(frame.entries.size());
            for (Entry entry : frame.entries) {
                out.writeInt(entry.handle);
                WireCodecs.TEMPLATE_ID.write(out, entry.template);
                out.writeByte(entry.owner)
                        .writeVarInt(entry.x)
                        .writeZigZag(entry.y)
                        .writeVarInt(entry.z)
                        .writeByte(entry.rotation)
                        .writeVarInt(entry.spanX)
                        .writeVarInt(entry.spanZ)
                        .writeByte(entry.health)
                        .writeVarLong(entry.lastSeenTick);
            }
        }

        @Override
        public BuildingMemoryState read(WireReader in) {
            int matchId = in.readVarInt();
            long tick = in.readVarLong();
            int count = in.readVarInt(MAX_ENTRIES);
            List<Entry> entries = new ArrayList<>(count);
            try {
                for (int i = 0; i < count; i++) {
                    entries.add(new Entry(
                            in.readInt(),
                            WireCodecs.TEMPLATE_ID.read(in),
                            in.readUnsignedByte(),
                            in.readVarInt(MAP_SPAN - 1),
                            in.readZigZagInt(),
                            in.readVarInt(MAP_SPAN - 1),
                            in.readUnsignedByte(),
                            in.readVarInt(MAP_SPAN),
                            in.readVarInt(MAP_SPAN),
                            in.readUnsignedByte(),
                            in.readVarLong()));
                }
                return new BuildingMemoryState(matchId, tick, entries);
            } catch (IllegalArgumentException e) {
                throw new WireException(String.valueOf(e.getMessage()));
            }
        }

        @Override
        public int maxSize() {
            // Header: match id, tick, count. Each entry: handle, id, three bytes, four bounded varints, y and tick.
            return 5 + 9 + 2 + MAX_ENTRIES * (4 + WireCodecs.TEMPLATE_ID.maxSize() + 3 + 4 * 2 + 5 + 9);
        }
    };
}
