package dev.strategos.core.client.hud;

import dev.strategos.core.content.RelicRules;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.RelicState;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * The command card's pick-up button (MATCH-10): for a selection with infantry, in a match that has relics. A click
 * orders the one selected infantry unit nearest a relic lying on the ground to take it; the others keep their orders.
 * It takes the first top-row cell no other button has.
 */
public final class PickUpCard {
    private PickUpCard() {}

    /** Whether units of template {@code netIndex} may carry a relic. */
    public static boolean canCarry(TemplateSet templates, int netIndex) {
        return templates.has(netIndex) && templates.byIndex(netIndex).classes().contains(RelicRules.CARRIER_CLASS);
    }

    /** A selected unit that may carry a relic: its handle and where it stands, in match-local blocks. */
    public record Carrier(int handle, double x, double z) {}

    /** The unit to send and the relic it takes. */
    public record Choice(int unit, int relic) {}

    /**
     * The nearest pair of a selected carrier that carries no relic and a relic on the ground; a tie goes to the lowest
     * unit handle, then the lowest relic id. Null when there is no such pair.
     */
    public static @Nullable Choice nearest(List<Carrier> carriers, List<RelicState.Entry> relics) {
        Choice best = null;
        double bestDistance = Double.MAX_VALUE;
        for (Carrier c : carriers) {
            if (carrying(relics, c.handle())) {
                continue;
            }
            for (RelicState.Entry r : relics) {
                if (r.kind() != RelicState.GROUND) {
                    continue;
                }
                double d = (r.x() - c.x()) * (r.x() - c.x()) + (r.z() - c.z()) * (r.z() - c.z());
                boolean better = best == null
                        || d < bestDistance
                        || (d == bestDistance
                                && (c.handle() < best.unit() || (c.handle() == best.unit() && r.id() < best.relic())));
                if (better) {
                    best = new Choice(c.handle(), r.id());
                    bestDistance = d;
                }
            }
        }
        return best;
    }

    private static boolean carrying(List<RelicState.Entry> relics, int handle) {
        for (RelicState.Entry r : relics) {
            if (r.kind() == RelicState.CARRIED && r.holder() == handle) {
                return true;
            }
        }
        return false;
    }

    /** Whether the card offers the button: the match has relics and a selected unit may carry one. */
    static boolean offered(TemplateSet templates, List<Integer> unitTemplates, boolean relics) {
        if (!relics) {
            return false;
        }
        for (int t : unitTemplates) {
            if (canCarry(templates, t)) {
                return true;
            }
        }
        return false;
    }

    /** Adds the button in the first free cell of the top row, or none when they are all taken. */
    static void button(List<CommandCard.Button> out) {
        for (int slot : new int[] {3, 2, 1, 4, 0}) { // the top-row cells it may take, in the order of preference
            boolean free = true;
            for (CommandCard.Button b : out) {
                free &= b.slot() != slot;
            }
            if (free) {
                out.add(new CommandCard.Button(CommandCard.Kind.PICK_UP, slot, -1, List.of(), true));
                return;
            }
        }
    }
}
