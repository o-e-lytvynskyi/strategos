package dev.strategos.core.protocol;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.google.gson.JsonElement;
import com.mojang.serialization.JsonOps;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.PlayerSlot;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

/** MATCH-11 on the wire (M14 T18): SET_RELATION's id, size and codecs, the new reject code and notice kind, and the client's view. */
class SetRelationWireTest {
    private static final WireCodec<Command> COMMANDS = CommandKinds.DEFAULT.wireCodec();

    @Test
    void setRelationIsWireId48AndAnOrdinaryPlayersCommandThatRoundTripsInBothCodecs() {
        var relation = new SetRelation(new FactionSlot(3), new FactionSlot(1), SetRelation.ENEMY);
        assertThat(CommandKinds.DEFAULT.of(relation).wireId()).isEqualTo(48);
        assertThat(CommandKinds.DEFAULT.of(relation).id()).isEqualTo("strategos:set_relation");
        assertThat(CommandKinds.DEFAULT.of(relation).adminOnly()).isFalse();
        assertThat(CommandKinds.DEFAULT.byWireId(48)).isSameAs(CommandKinds.SET_RELATION);
        assertThat(CommandKinds.DEFAULT.byWireId(54)).isNull();
        byte[] body = WireCodec.encode(SetRelation.WIRE, relation);
        assertThat(body).hasSize(3).hasSizeLessThanOrEqualTo(SetRelation.WIRE.maxSize());
        assertThat(SetRelation.WIRE.maxSize()).isEqualTo(3);
        byte[] bytes = WireCodec.encode(COMMANDS, relation);
        assertThat(WireCodec.decode(COMMANDS, bytes)).isEqualTo(relation);
        assertThatThrownBy(() -> WireCodec.decode(COMMANDS, Arrays.copyOf(bytes, bytes.length - 1)))
                .isInstanceOf(WireException.class);
        for (int stance : new int[] {SetRelation.ALLY, SetRelation.NEUTRAL, SetRelation.ENEMY}) {
            var each = new SetRelation(new FactionSlot(0), new FactionSlot(15), stance);
            assertThat(WireCodec.decode(COMMANDS, WireCodec.encode(COMMANDS, each)))
                    .isEqualTo(each);
            JsonElement json = CommandKinds.DEFAULT
                    .codec()
                    .encodeStart(JsonOps.INSTANCE, each)
                    .getOrThrow();
            assertThat(CommandKinds.DEFAULT
                            .codec()
                            .parse(JsonOps.INSTANCE, json)
                            .getOrThrow())
                    .isEqualTo(each);
        }
    }

    @Test
    void aStanceOutsideTheThreeIsRefusedByTheRecordAndOnTheWire() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new SetRelation(new FactionSlot(0), new FactionSlot(1), 3));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new SetRelation(new FactionSlot(0), new FactionSlot(1), -1));
        byte[] good = WireCodec.encode(SetRelation.WIRE, new SetRelation(new FactionSlot(0), new FactionSlot(1), 1));
        good[good.length - 1] = 3;
        assertThatThrownBy(() -> WireCodec.decode(SetRelation.WIRE, good)).isInstanceOf(WireException.class);
    }

    @Test
    void theNewRejectCodeAndNoticeKindAreAppendedAtTheEndOfTheirWires() {
        RejectReason[] reasons = RejectReason.values();
        assertThat(reasons[reasons.length - 1]).isEqualTo(RejectReason.NOT_HOSTILE);
        WireWriter w = new WireWriter();
        WireCodecs.writeReason(w, RejectReason.NOT_HOSTILE);
        assertThat(w.toByteArray()).containsExactly(25);
        assertThat(WireCodecs.readReason(new WireReader(w.toByteArray()))).isEqualTo(RejectReason.NOT_HOSTILE);
        NoticeKind[] kinds = NoticeKind.values();
        assertThat(kinds[kinds.length - 2]).isEqualTo(NoticeKind.RELATION); // TRIBUTE follows
        assertThat(WireCodec.encode(WireCodecs.NOTICE_KIND, NoticeKind.RELATION))
                .containsExactly(9);
        assertThat(WireCodec.decode(WireCodecs.NOTICE_KIND, new byte[] {9})).isEqualTo(NoticeKind.RELATION);
    }

    @Test
    void theClientLearnsWhoIsAlliedNeutralAndHostileAndWhenItChanges() {
        PlayerSlot p1 = new PlayerSlot(1);
        // faction 1 is the viewer; 0 its ally, 2 neutral, 3 and everything else hostile
        var first = new PlayerAuthority(7, p1, 10, 1, 0b0010, 0b0011, 0b0100);
        MatchJoin joined = new MatchJoin(7, 0, 0, 0, 48, 48, 0, 31, 4, p1, "{}", first);
        assertThat(joined.alliedFaction(0)).isTrue();
        assertThat(joined.neutralFaction(2)).isTrue();
        assertThat(joined.hostileFaction(3)).isTrue();
        assertThat(joined.hostileFaction(0)).isFalse();
        assertThat(joined.hostileFaction(2)).isFalse();
        assertThat(joined.hostileFaction(1)).as("never hostile to itself").isFalse();
        assertThat(WireCodec.decode(MatchJoin.WIRE, WireCodec.encode(MatchJoin.WIRE, joined)))
                .isEqualTo(joined);

        // war declared on the neutral, the ally made neutral: the server sends the new masks
        var next = new PlayerAuthority(7, p1, 11, 1, 0b0010, 0b0010, 0b0001);
        assertThat(first.sameAuthority(next)).isFalse();
        MatchJoin updated = joined.withAuthority(next);
        assertThat(updated.hostileFaction(2)).isTrue();
        assertThat(updated.neutralFaction(0)).isTrue();
        assertThat(updated.alliedFaction(0)).isFalse();
        assertThat(WireCodec.decode(PlayerAuthority.WIRE, WireCodec.encode(PlayerAuthority.WIRE, next)))
                .isEqualTo(next);
        assertThat(new PlayerAuthority(7, p1, 12, 1, 0b0010, 0b0011).neutralMask())
                .as("a six-argument authority has no neutrals")
                .isZero();
        assertThatIllegalArgumentException()
                .as("neutral and allied masks never overlap")
                .isThrownBy(() -> new PlayerAuthority(7, p1, 12, 1, 0b0010, 0b0011, 0b0001));
        assertThatIllegalArgumentException()
                .as("an observer has no relations")
                .isThrownBy(() -> new PlayerAuthority(7, PlayerSlot.ADMIN, 12, -1, 0, 0, 1));
    }
}
