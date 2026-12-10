package dev.strategos.core.sim.econ;

import dev.strategos.core.shared.CoreApi;
import java.util.List;

/** A copy of one faction's treasury (ECO-01, looted CMB-13, sited MATCH-15, traded and bartered ECO-13), per resource in the match's order and in thousandths. */
@CoreApi
public record FactionTreasury(
        List<Long> stock,
        List<Long> granted,
        List<Long> gathered,
        List<Long> spent,
        List<Long> refunded,
        List<Long> looted,
        List<Long> sited,
        List<Long> traded,
        List<Long> barteredIn,
        List<Long> barteredOut,
        List<Integer> prices) {
    public FactionTreasury {
        stock = List.copyOf(stock);
        granted = List.copyOf(granted);
        gathered = List.copyOf(gathered);
        spent = List.copyOf(spent);
        refunded = List.copyOf(refunded);
        looted = List.copyOf(looted);
        sited = List.copyOf(sited);
        traded = List.copyOf(traded);
        barteredIn = List.copyOf(barteredIn);
        barteredOut = List.copyOf(barteredOut);
        prices = List.copyOf(prices);
    }

    /** A treasury without market prices: none known, which a reader takes as every price at the base. */
    public FactionTreasury(
            List<Long> stock,
            List<Long> granted,
            List<Long> gathered,
            List<Long> spent,
            List<Long> refunded,
            List<Long> looted,
            List<Long> sited,
            List<Long> traded,
            List<Long> barteredIn,
            List<Long> barteredOut) {
        this(stock, granted, gathered, spent, refunded, looted, sited, traded, barteredIn, barteredOut, List.of());
    }

    /** The same treasury with the faction's barter prices per resource, in thousandths (ECO-13). */
    public FactionTreasury withPrices(List<Integer> prices) {
        return new FactionTreasury(
                stock, granted, gathered, spent, refunded, looted, sited, traded, barteredIn, barteredOut, prices);
    }
}
