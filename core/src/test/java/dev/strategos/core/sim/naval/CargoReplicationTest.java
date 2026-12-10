package dev.strategos.core.sim.naval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.Load;
import dev.strategos.core.protocol.UnitDetail;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.protocol.WireCodec;
import dev.strategos.core.protocol.WireException;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.sim.replicate.ReplicationService;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * UNIT-08 (M14 T23): a transport's cargo rides {@code unit_detail} to its owner as a fifth trailer, 0 for an empty hull,
 * absent for every other unit; a frame without a transport is byte-for-byte what it was.
 */
class CargoReplicationTest {
    private static final int MATCH = 1;

    private static UnitDetail.Unit plain(int handle) {
        return hull(handle, UnitDetail.NO_CARGO);
    }

    private static UnitDetail.Unit hull(int handle, int cargo) {
        return new UnitDetail.Unit(
                handle,
                0,
                2,
                100f,
                100f,
                0.2f,
                List.of(),
                -1,
                0,
                UnitDetail.NO_TARGET,
                UnitDetail.NO_STANCE,
                List.of(),
                UnitDetail.Standing.NONE,
                cargo);
    }

    @Test
    void theDetailNamesTheNumberAboardOfATransportAndNothingForOtherUnits() {
        NavalScene n = new NavalScene();
        int transport = n.train(NavalScene.TRANSPORT);
        int[] soldiers = n.units(TemplateSet.INFANTRY, 0, 28, 12, 3);
        FactionSlot owner = new FactionSlot(0);

        List<UnitDetail.Unit> empty = ReplicationService.detail(
                        n.h.queries(), MATCH, owner, List.of(transport, soldiers[0]))
                .units();
        assertThat(empty.get(0).cargo()).as("an empty hull").isZero();
        assertThat(empty.get(1).cargo()).as("a soldier is no hull").isEqualTo(UnitDetail.NO_CARGO);

        n.h.submit(NavalScene.P0, new Load(UnitSet.of(soldiers), transport));
        n.h.step();
        assertThat(n.h.runUntil(() -> n.s.garrison().count(transport) == 3, 3_000))
                .isTrue();
        UnitDetail loaded = ReplicationService.detail(n.h.queries(), MATCH, owner, List.of(transport, soldiers[0]));
        assertThat(loaded.units().get(0).cargo()).isEqualTo(3);
        assertThat(WireCodec.decode(UnitDetail.WIRE, WireCodec.encode(UnitDetail.WIRE, loaded)))
                .as("the trailer survives the wire")
                .isEqualTo(loaded);
    }

    @Test
    void theTrailerRoundTripsAfterEmptyEarlierOnesAndAFrameWithoutOneIsUnchanged() {
        byte[] legacy = WireCodec.encode(UnitDetail.WIRE, new UnitDetail(MATCH, 9, List.of(plain(5), plain(6))));
        assertThat(WireCodec.encode(
                        UnitDetail.WIRE,
                        new UnitDetail(
                                MATCH,
                                9,
                                List.of(
                                        new UnitDetail.Unit(5, 0, 2, 100f, 100f, 0.2f, List.of(), -1, 0),
                                        new UnitDetail.Unit(6, 0, 2, 100f, 100f, 0.2f, List.of(), -1, 0)))))
                .as("no transport, no extra byte")
                .isEqualTo(legacy);

        UnitDetail with = new UnitDetail(MATCH, 9, List.of(plain(5), hull(6, 7)));
        byte[] bytes = WireCodec.encode(UnitDetail.WIRE, with);
        assertThat(bytes.length).isGreaterThan(legacy.length);
        UnitDetail back = WireCodec.decode(UnitDetail.WIRE, bytes);
        assertThat(back).isEqualTo(with);
        assertThat(back.units().get(0).cargo()).isEqualTo(UnitDetail.NO_CARGO);
        assertThat(back.units().get(1).cargo()).isEqualTo(7);
    }

    @Test
    void aHostileFifthTrailerIsRefusedForAnOutOfRangeCountOrIndex() {
        byte[] base = WireCodec.encode(UnitDetail.WIRE, new UnitDetail(MATCH, 9, List.of(hull(5, 3))));
        // the frame ends with the trailer: count 1, index 0, cargo 3; each tampering rewrites its tail
        byte[] head = java.util.Arrays.copyOf(base, base.length - 3);
        assertThatThrownBy(() -> WireCodec.decode(UnitDetail.WIRE, tail(head, 1, 0, UnitDetail.MAX_CARGO + 1)))
                .as("a cargo above the cap")
                .isInstanceOf(WireException.class);
        assertThatThrownBy(() -> WireCodec.decode(UnitDetail.WIRE, tail(head, 1, 1, 3)))
                .as("an index past the one unit")
                .isInstanceOf(WireException.class);
        assertThatThrownBy(() -> WireCodec.decode(UnitDetail.WIRE, tail(head, 2, 0, 3)))
                .as("more entries than units")
                .isInstanceOf(WireException.class);
        assertThat(WireCodec.decode(UnitDetail.WIRE, tail(head, 1, 0, UnitDetail.MAX_CARGO))
                        .units()
                        .get(0)
                        .cargo())
                .as("the cap itself is fine")
                .isEqualTo(UnitDetail.MAX_CARGO);
        assertThatThrownBy(() -> hull(5, UnitDetail.MAX_CARGO + 1)).isInstanceOf(IllegalArgumentException.class);
    }

    private static byte[] tail(byte[] head, int count, int index, int cargo) {
        return new dev.strategos.core.protocol.WireWriter()
                .writeRaw(head)
                .writeVarInt(count)
                .writeVarInt(index)
                .writeVarInt(cargo)
                .toByteArray();
    }
}
