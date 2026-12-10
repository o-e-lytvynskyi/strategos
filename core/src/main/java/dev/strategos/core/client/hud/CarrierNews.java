package dev.strategos.core.client.hud;

import dev.strategos.core.protocol.RejectReason;
import java.util.Optional;

/**
 * The feed line of a refused {@code LOAD} or {@code UNLOAD} (UNIT-08, M14 T23). The reasons they answer with are shared
 * by every other command, whose own wording ({@link PlacementNews}, {@link DiplomacyNews}) must not change, so the
 * screen asks here only for a result whose command it knows was a transport's (it keeps the sequence number of each it
 * sends). Pure: the HUD offers the key this returns.
 */
public final class CarrierNews {
    private CarrierNews() {}

    /** Which transport command was refused. */
    public enum Which {
        LOAD,
        UNLOAD
    }

    /**
     * The command sent: {@code which}, and for a load whether the hull was known to be full when it was sent ({@code
     * full}: its cargo reached its capacity), which the server's single refusal for "no room" and "no landing" cannot
     * tell.
     */
    public record Sent(Which which, boolean full) {}

    /**
     * The lang key of the refusal {@code reason} of command {@code sent}, none for a reason a transport command does not
     * give. {@code accepted} is how many units of the load the server took: some taken and the rest refused as blocked
     * means the hull ran out of room.
     */
    public static Optional<String> refusal(Sent sent, RejectReason reason, int accepted) {
        return switch (reason) {
            case NOT_OWNER -> Optional.of("strategos.feed.carrier.not_yours");
            case NOT_PERMITTED -> Optional.of("strategos.feed.carrier.not_permitted");
            case UNSUPPORTED -> Optional.of("strategos.feed.carrier.not_transport");
            case INVALID_ARGUMENT ->
                Optional.of(
                        sent.which() == Which.LOAD
                                ? "strategos.feed.carrier.already_aboard"
                                : "strategos.feed.carrier.empty");
            case BLOCKED ->
                Optional.of(
                        sent.which() == Which.LOAD && (sent.full() || accepted > 0)
                                ? "strategos.feed.carrier.full"
                                : "strategos.feed.carrier.no_landing");
            default -> Optional.empty();
        };
    }
}
