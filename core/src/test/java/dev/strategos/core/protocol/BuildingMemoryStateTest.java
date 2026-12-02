package dev.strategos.core.protocol;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.strategos.core.shared.Handle;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.sim.build.BuildingStore;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class BuildingMemoryStateTest {
    private static final TemplateId TEMPLE = new TemplateId("custom:lost_temple");

    @Test
    void signedHandleAndObservedGeometryRoundTripInCanonicalOrder() {
        var signed = row(Handle.of(BuildingStore.BASE, 2048));
        var lower = row(Handle.of(BuildingStore.BASE + 1, 1));
        var input = new ArrayList<>(List.of(signed, lower));
        var frame = new BuildingMemoryState(7, 20, input);
        input.clear();

        assertThat(signed.handle()).isNegative();
        assertThat(frame.entries()).containsExactly(lower, signed);
        byte[] raw = WireCodec.encode(BuildingMemoryState.WIRE, frame);
        assertThat(WireCodec.decode(BuildingMemoryState.WIRE, raw)).isEqualTo(frame);
        assertThatThrownBy(() -> frame.entries().clear()).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void rejectsInvalidObservationsAndExcessWireCount() {
        int building = Handle.of(BuildingStore.BASE, 1);
        assertThatThrownBy(() -> row(Handle.of(0, 1))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> row(BuildingStore.BASE)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new BuildingMemoryState.Entry(building, TEMPLE, 1, 2047, 0, 0, 0, 2, 1, 5, 0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new BuildingMemoryState(0, 20, List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new BuildingMemoryState(7, -1, List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new BuildingMemoryState(7, 20, List.of(row(building), row(building))))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new BuildingMemoryState(7, 5, List.of(row(building))))
                .isInstanceOf(IllegalArgumentException.class);

        byte[] futureOnWire =
                WireCodec.encode(BuildingMemoryState.WIRE, new BuildingMemoryState(7, 20, List.of(row(building))));
        futureOnWire[1] = 5; // One-byte match id and tick precede the frame's observations.
        assertThatThrownBy(() -> WireCodec.decode(BuildingMemoryState.WIRE, futureOnWire))
                .isInstanceOf(WireException.class);

        var tooMany = new WireWriter(16);
        tooMany.writeVarInt(7).writeVarLong(20).writeVarInt(BuildingMemoryState.MAX_ENTRIES + 1);
        assertThatThrownBy(() -> WireCodec.decode(BuildingMemoryState.WIRE, tooMany.toByteArray()))
                .isInstanceOf(WireException.class);
    }

    @Test
    void worstCaseFrameFitsTheDeclaredWireLimit() {
        var template = new TemplateId("a:" + "x".repeat(Limits.ID_BYTES - 2));
        List<BuildingMemoryState.Entry> rows = new ArrayList<>();
        for (int i = 0; i < BuildingMemoryState.MAX_ENTRIES; i++) {
            rows.add(new BuildingMemoryState.Entry(
                    Handle.of(BuildingStore.BASE + i, 2048),
                    template,
                    15,
                    1024,
                    Integer.MIN_VALUE,
                    1024,
                    3,
                    1024,
                    1024,
                    255,
                    Long.MAX_VALUE));
        }
        var frame = new BuildingMemoryState(Integer.MAX_VALUE, Long.MAX_VALUE, rows);
        byte[] raw = WireCodec.encode(BuildingMemoryState.WIRE, frame);
        assertThat(raw).hasSize(BuildingMemoryState.WIRE.maxSize());
        assertThat(WireCodec.decode(BuildingMemoryState.WIRE, raw)).isEqualTo(frame);
        rows.add(row(Handle.of(BuildingStore.BASE, 1)));
        assertThatThrownBy(() -> new BuildingMemoryState(7, Long.MAX_VALUE, rows))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static BuildingMemoryState.Entry row(int handle) {
        return new BuildingMemoryState.Entry(handle, TEMPLE, 1, 8, -24, 12, 3, 4, 6, 125, 17);
    }
}
