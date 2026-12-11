package dev.strategos.core.client.hud;

import dev.strategos.core.client.order.CarrierOrders;
import dev.strategos.core.content.TemplateSet;
import java.util.ArrayList;
import java.util.List;
import java.util.function.IntUnaryOperator;

/**
 * The command card's unload button (UNIT-08, M14 T23): for a selection with an own transport that has someone aboard.
 * A click asks the screen to unload each such hull at the landing nearest it; the card needs no button to board (the
 * right click on a transport does that). It takes the first top-row cell no other button has, as the pick-up button does.
 */
public final class CarrierCard {
    private CarrierCard() {}

    /**
     * {@code card} with the unload button when a selected unit is a transport with cargo; {@code templateOf} gives a
     * unit's template (-1 for none), {@code cargoOf} the number aboard a unit the last details named (-1 for none).
     * A card on a building or the build page is left as it is.
     */
    public static CommandCard with(
            CommandCard card,
            TemplateSet templates,
            List<Integer> selected,
            IntUnaryOperator templateOf,
            IntUnaryOperator cargoOf) {
        if (card.page() != CommandCard.Page.UNITS || !loaded(templates, selected, templateOf, cargoOf)) {
            return card;
        }
        List<CommandCard.Button> out = new ArrayList<>(card.buttons());
        for (int slot : new int[] {3, 2, 1, 4, 0}) { // the top-row cells it may take, in the order of preference
            boolean free = true;
            for (CommandCard.Button b : out) {
                free &= b.slot() != slot;
            }
            if (free) {
                out.add(new CommandCard.Button(CommandCard.Kind.UNLOAD, slot, -1, List.of(), true));
                return new CommandCard(card.page(), out);
            }
        }
        return card;
    }

    private static boolean loaded(
            TemplateSet templates, List<Integer> selected, IntUnaryOperator templateOf, IntUnaryOperator cargoOf) {
        for (int handle : selected) {
            if (CarrierOrders.isTransport(templates, templateOf.applyAsInt(handle)) && cargoOf.applyAsInt(handle) > 0) {
                return true;
            }
        }
        return false;
    }
}
