package dev.strategos.core.client.order;

import dev.strategos.core.client.hud.CommandCard;
import dev.strategos.core.content.MarketRules;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.BuildingState;
import dev.strategos.core.protocol.QueueMode;
import dev.strategos.core.protocol.Trade;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.protocol.UnitSummary;
import dev.strategos.core.shared.Handle;
import java.util.ArrayList;
import java.util.List;
import java.util.function.IntFunction;
import org.jspecify.annotations.Nullable;

/**
 * The right click on a market with traders selected (ECO-13, M14 T17): the traders of the selection run a route to it.
 * The server checks every rule again (its home, the distance, the owner); this only chooses whether the click is a
 * trade and which of the selected units are sent.
 */
public final class TradeOrders {
    /** The class token of a trader, as the data gives it. */
    private static final String TRADER = "Trader";

    private TradeOrders() {}

    /** Whether {@code building} is a finished market, whoever's: the target a trade click may land on. */
    public static boolean isFinishedMarket(TemplateSet templates, BuildingState.Entry building) {
        return building.state() == CommandCard.COMPLETE && MarketRules.isMarket(templates, building.template());
    }

    /**
     * The trade the click on {@code market} makes: the selected traders to it, when {@code friendly} (the market is
     * the viewer's own or an ally's) and it is a finished market; null otherwise, and when no trader is selected, so the
     * click is an ordinary one. {@code shift} queues the trade behind the traders' orders. {@code unitOf} gives a unit's
     * summary entry by its index, null for one the summary lacks.
     */
    public static @Nullable Trade at(
            TemplateSet templates,
            List<Integer> selected,
            IntFunction<UnitSummary.@Nullable Entry> unitOf,
            BuildingState.Entry market,
            boolean friendly,
            boolean shift) {
        if (!friendly || !isFinishedMarket(templates, market)) {
            return null;
        }
        int[] traders = traders(templates, selected, unitOf).stream()
                .mapToInt(Integer::intValue)
                .toArray();
        return traders.length == 0
                ? null
                : new Trade(UnitSet.of(traders), market.handle(), shift ? QueueMode.QUEUE : QueueMode.REPLACE);
    }

    /** The traders among {@code selected}, in their order. */
    public static List<Integer> traders(
            TemplateSet templates, List<Integer> selected, IntFunction<UnitSummary.@Nullable Entry> unitOf) {
        List<Integer> out = new ArrayList<>();
        for (int handle : selected) {
            UnitSummary.Entry e = unitOf.apply(Handle.index(handle));
            if (e != null
                    && templates.has(e.template())
                    && templates.byIndex(e.template()).classes().contains(TRADER)) {
                out.add(handle);
            }
        }
        return out;
    }

    /** The units of {@code selected} the trade {@code trade} does not send: they take the click's ordinary order. */
    public static List<Integer> others(List<Integer> selected, Trade trade) {
        List<Integer> out = new ArrayList<>(selected.size());
        for (int handle : selected) {
            if (!trade.units().contains(handle)) {
                out.add(handle);
            }
        }
        return out;
    }
}
