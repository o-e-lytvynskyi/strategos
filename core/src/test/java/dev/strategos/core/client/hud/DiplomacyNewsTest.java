package dev.strategos.core.client.hud;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.protocol.NoticeKind;
import dev.strategos.core.protocol.NoticeMsg;
import dev.strategos.core.protocol.RejectReason;
import dev.strategos.core.protocol.SetRelation;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The feed lines of relations and tribute (MATCH-11, M14 T18), worded from the viewer's side. */
class DiplomacyNewsTest {
    private static final List<String> RESOURCES = List.of("food", "wood", "stone", "iron");

    private static String name(int faction) {
        return "Faction " + (faction + 1);
    }

    private static NoticeMsg notice(NoticeKind kind, String detail) {
        return new NoticeMsg(kind, 0, detail);
    }

    @Test
    void aRelationReadsFromTheViewersSide() {
        var mine = DiplomacyNews.of(
                notice(NoticeKind.RELATION, "1:2:" + SetRelation.ENEMY), 1, RESOURCES, DiplomacyNewsTest::name);
        assertThat(mine).isPresent();
        assertThat(mine.get().kind()).isEqualTo(NotificationFeed.Kind.DIPLOMACY);
        assertThat(mine.get().key()).isEqualTo("strategos.feed.relation.own.enemy");
        assertThat(mine.get().args()).containsExactly("Faction 3");
        var theirs = DiplomacyNews.of(
                notice(NoticeKind.RELATION, "1:2:" + SetRelation.ALLY), 2, RESOURCES, DiplomacyNewsTest::name);
        assertThat(theirs.get().key()).isEqualTo("strategos.feed.relation.other.ally");
        assertThat(theirs.get().args()).containsExactly("Faction 2");
        var neutral = DiplomacyNews.of(
                notice(NoticeKind.RELATION, "0:1:" + SetRelation.NEUTRAL), 0, RESOURCES, DiplomacyNewsTest::name);
        assertThat(neutral.get().key()).isEqualTo("strategos.feed.relation.own.neutral");
    }

    @Test
    void aTributeReadsAsSentOrReceived() {
        var sent = DiplomacyNews.of(notice(NoticeKind.TRIBUTE, "0:1:3:250"), 0, RESOURCES, DiplomacyNewsTest::name);
        assertThat(sent.get().key()).isEqualTo("strategos.feed.tribute.sent");
        assertThat(sent.get().args()).containsExactly("250", "iron", "Faction 2");
        var received = DiplomacyNews.of(notice(NoticeKind.TRIBUTE, "0:1:0:100"), 1, RESOURCES, DiplomacyNewsTest::name);
        assertThat(received.get().key()).isEqualTo("strategos.feed.tribute.received");
        assertThat(received.get().args()).containsExactly("100", "food", "Faction 1");
        assertThat(received.get().limitKey()).isNotEqualTo(sent.get().limitKey());
    }

    @Test
    void otherNoticesStrangersAndBrokenDetailsMakeNoLine() {
        assertThat(DiplomacyNews.of(notice(NoticeKind.BUILT, "x"), 0, RESOURCES, DiplomacyNewsTest::name))
                .isEmpty();
        assertThat(DiplomacyNews.of(notice(NoticeKind.TRIBUTE, "0:1:3:250"), 2, RESOURCES, DiplomacyNewsTest::name))
                .isEmpty();
        assertThat(DiplomacyNews.of(notice(NoticeKind.RELATION, "0:1:9"), 0, RESOURCES, DiplomacyNewsTest::name))
                .isEmpty();
        assertThat(DiplomacyNews.of(notice(NoticeKind.RELATION, "a:b:c"), 0, RESOURCES, DiplomacyNewsTest::name))
                .isEmpty();
        assertThat(DiplomacyNews.of(notice(NoticeKind.TRIBUTE, "0:1"), 0, RESOURCES, DiplomacyNewsTest::name))
                .isEmpty();
        var unknown = DiplomacyNews.of(notice(NoticeKind.TRIBUTE, "0:1:9:5"), 0, RESOURCES, DiplomacyNewsTest::name);
        assertThat(unknown.get().args()).containsExactly("5", "?", "Faction 2");
    }

    @Test
    void theNotHostileRefusalHasItsOwnLineAndNoOtherReasonDoes() {
        for (boolean pending : new boolean[] {false, true}) {
            assertThat(DiplomacyNews.refusal(RejectReason.NOT_HOSTILE, pending)).contains("strategos.feed.not_hostile");
            for (RejectReason reason : RejectReason.values()) {
                if (reason == RejectReason.NOT_HOSTILE
                        || reason == RejectReason.INVALID_ARGUMENT
                        || reason == RejectReason.NOT_PERMITTED) continue;
                assertThat(DiplomacyNews.refusal(reason, pending)).isEmpty();
            }
        }
    }

    @Test
    void aRefusedTributeIsNeverSilentButOtherCommandsRefusalsAreNotMistakenForOne() {
        assertThat(DiplomacyNews.refusal(RejectReason.INVALID_ARGUMENT, true))
                .contains("strategos.feed.tribute.invalid");
        assertThat(DiplomacyNews.refusal(RejectReason.NOT_PERMITTED, true)).contains("strategos.feed.tribute.refused");
        assertThat(DiplomacyNews.refusal(RejectReason.INVALID_ARGUMENT, false)).isEmpty();
        assertThat(DiplomacyNews.refusal(RejectReason.NOT_PERMITTED, false)).isEmpty();
    }
}
