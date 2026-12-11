package dev.strategos.core.client.hud;

import dev.strategos.core.protocol.RejectReason;
import java.util.Optional;

/**
 * The feed line of a refused placement (BLD-02, UNIT-08): the ghost predicts the server's verdict, but a refusal that
 * still arrives (a view a tick behind, a building the client could not see, a dock's shore) must not be silent. Pure:
 * the HUD offers the key {@link #refusal} returns.
 *
 * <p>These are the reasons {@code PlaceBuilding} answers with; each is worded to hold for the other commands that
 * share it (a blocked garrison, a too-close trade, an unexplored gather, a limit on training). Left without a line:
 * the reasons no placement gives ({@code UNIT_CAP}, {@code QUEUE_FULL}, {@code ON_COOLDOWN} and the like), and {@code
 * NOT_ENOUGH_RESOURCES}, which the economy notices word with the missing amounts.
 */
public final class PlacementNews {
    private PlacementNews() {}

    /** The lang key of the refusal {@code reason} gives, or none for a reason placement never gives. */
    public static Optional<String> refusal(RejectReason reason) {
        return switch (reason) {
            case NOT_ON_LAND -> Optional.of("strategos.feed.not_on_land");
            case NOT_FLAT -> Optional.of("strategos.feed.not_flat");
            case OUTSIDE_TERRITORY -> Optional.of("strategos.feed.outside_territory");
            case BLOCKED -> Optional.of("strategos.feed.blocked");
            case NOT_EXPLORED -> Optional.of("strategos.feed.not_explored");
            case TOO_CLOSE -> Optional.of("strategos.feed.too_close");
            case LIMIT -> Optional.of("strategos.feed.limit");
            case REQUIREMENTS -> Optional.of("strategos.feed.requirements");
            default -> Optional.empty();
        };
    }
}
