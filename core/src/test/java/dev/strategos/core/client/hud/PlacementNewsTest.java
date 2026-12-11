package dev.strategos.core.client.hud;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.protocol.RejectReason;
import org.junit.jupiter.api.Test;

/** A refused placement is never silent on the client (BLD-02, UNIT-08): each reason it gives has a feed line. */
class PlacementNewsTest {
    @Test
    void everyReasonAPlacementGivesHasALine() {
        assertThat(PlacementNews.refusal(RejectReason.NOT_ON_LAND)).contains("strategos.feed.not_on_land");
        assertThat(PlacementNews.refusal(RejectReason.NOT_FLAT)).contains("strategos.feed.not_flat");
        assertThat(PlacementNews.refusal(RejectReason.OUTSIDE_TERRITORY)).contains("strategos.feed.outside_territory");
        assertThat(PlacementNews.refusal(RejectReason.BLOCKED)).contains("strategos.feed.blocked");
        assertThat(PlacementNews.refusal(RejectReason.NOT_EXPLORED)).contains("strategos.feed.not_explored");
        assertThat(PlacementNews.refusal(RejectReason.TOO_CLOSE)).contains("strategos.feed.too_close");
        assertThat(PlacementNews.refusal(RejectReason.LIMIT)).contains("strategos.feed.limit");
        assertThat(PlacementNews.refusal(RejectReason.REQUIREMENTS)).contains("strategos.feed.requirements");
    }

    @Test
    void otherReasonsGiveNone() {
        assertThat(PlacementNews.refusal(RejectReason.NOT_ENOUGH_RESOURCES)).isEmpty();
        assertThat(PlacementNews.refusal(RejectReason.QUEUE_FULL)).isEmpty();
        assertThat(PlacementNews.refusal(RejectReason.UNIT_CAP)).isEmpty();
    }
}
