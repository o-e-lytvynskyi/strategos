package dev.strategos.core.client.hud;

import dev.strategos.core.protocol.NoticeKind;
import dev.strategos.core.protocol.NoticeMsg;
import dev.strategos.core.protocol.RejectReason;
import dev.strategos.core.protocol.SetRelation;
import java.util.List;
import java.util.Optional;
import java.util.function.IntFunction;

/**
 * The feed lines of MATCH-11 (M14 T18): a stance change and a tribute, worded from the viewer's side, and the refusal
 * of an attack on a faction one is not at war with. Pure: the HUD offers what {@link #of} and {@link #refusal} return.
 */
public final class DiplomacyNews {
    private DiplomacyNews() {}

    /** A feed line: its kind, lang key, arguments and the key its rate limit counts by. */
    public record Line(NotificationFeed.Kind kind, String key, List<String> args, String limitKey) {}

    /**
     * The line of {@code notice} for the viewer of faction {@code viewer}, or none for another notice kind, a detail
     * that does not parse or a notice that is not about the viewer. A relation reads "You now treat X as an ally" when
     * the viewer set it and "X now treats you as an ally" when X did; a tribute "You gave 100 iron to X" or "X gave you
     * 100 iron".
     */
    public static Optional<Line> of(NoticeMsg notice, int viewer, List<String> resources, IntFunction<String> names) {
        String[] part = notice.detail().split(":", -1);
        try {
            if (notice.kind() == NoticeKind.RELATION && part.length == 3) {
                int from = Integer.parseInt(part[0]);
                int to = Integer.parseInt(part[1]);
                String stance = switch (Integer.parseInt(part[2])) {
                    case SetRelation.ALLY -> "ally";
                    case SetRelation.NEUTRAL -> "neutral";
                    case SetRelation.ENEMY -> "enemy";
                    default -> null;
                };
                if (stance == null || (viewer != from && viewer != to)) return Optional.empty();
                boolean own = viewer == from;
                return Optional.of(new Line(
                        NotificationFeed.Kind.DIPLOMACY,
                        "strategos.feed.relation." + (own ? "own." : "other.") + stance,
                        List.of(names.apply(own ? to : from)),
                        "relation:" + notice.detail()));
            }
            if (notice.kind() == NoticeKind.TRIBUTE && part.length == 4) {
                int from = Integer.parseInt(part[0]);
                int to = Integer.parseInt(part[1]);
                int resource = Integer.parseInt(part[2]);
                int units = Integer.parseInt(part[3]);
                if (viewer != from && viewer != to) return Optional.empty();
                boolean sent = viewer == from;
                String name = resource >= 0 && resource < resources.size() ? resources.get(resource) : "?";
                return Optional.of(new Line(
                        NotificationFeed.Kind.DIPLOMACY,
                        sent ? "strategos.feed.tribute.sent" : "strategos.feed.tribute.received",
                        List.of(Integer.toString(units), name, names.apply(sent ? to : from)),
                        "tribute:" + notice.detail()));
            }
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
        return Optional.empty();
    }

    /**
     * The refusal key of a rejected command: war must be declared first ({@code NOT_HOSTILE}), or, while a tribute is
     * awaiting its answer ({@code tributePending}), why that tribute was refused ({@code INVALID_ARGUMENT}: the faction
     * or amount is not one it can take; {@code NOT_PERMITTED}: an enemy, or the match is over). None for any other
     * reason, so a refused tribute click is never silent but other commands' refusals are not mistaken for it.
     */
    public static Optional<String> refusal(RejectReason reason, boolean tributePending) {
        return switch (reason) {
            case NOT_HOSTILE -> Optional.of("strategos.feed.not_hostile");
            case INVALID_ARGUMENT -> tributePending ? Optional.of("strategos.feed.tribute.invalid") : Optional.empty();
            case NOT_PERMITTED -> tributePending ? Optional.of("strategos.feed.tribute.refused") : Optional.empty();
            default -> Optional.empty();
        };
    }
}
