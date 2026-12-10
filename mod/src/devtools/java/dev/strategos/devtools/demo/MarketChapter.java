package dev.strategos.devtools.demo;

import dev.strategos.core.protocol.Barter;
import dev.strategos.core.protocol.Trade;
import dev.strategos.core.protocol.Train;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.sim.econ.FactionTreasury;
import java.util.List;
import java.util.Objects;

/**
 * M14 (ECO-13, ECO-12, §1.3 item 3): two own markets, two traders walking between them and banking iron; a barter at
 * the market moves its price, so a second deal pays less than the first; a corral trains a sheep.
 */
final class MarketChapter implements DemoChapter {
    static final TemplateId MARKET = new TemplateId("strategos:building/market");
    static final TemplateId TRADER = new TemplateId("strategos:unit/trader");
    static final TemplateId CORRAL = new TemplateId("strategos:building/corral");
    static final int WEST_DX = -30;
    static final int EAST_DX = 30;
    static final int MARKET_DZ = -14;
    static final int TRADERS = 2;
    static final int LOTS = 10;
    /** Two trips of about 18 iron each, in thousandths: the first leg out banks nothing. */
    static final long TWO_TRIPS = 30_000;

    @Override
    public String id() {
        return "market";
    }

    @Override
    public String title() {
        return "Markets, traders and a corral";
    }

    @Override
    public List<String> groups() {
        return List.of("m14", "economy");
    }

    @Override
    public void script(DemoScript s) {
        long[] base = new long[2]; // the bartered-in iron when each deal began
        long[] paid = new long[2]; // what each deal paid in iron, thousandths
        s.run(st -> st.match())
                .until("the match", 5, st -> true)
                .run(st -> {
                    Chapters.grantAll(st, 0);
                    st.building(MARKET, 0, WEST_DX, MARKET_DZ);
                    st.building(MARKET, 0, EAST_DX, MARKET_DZ);
                    st.building(CORRAL, 0, 0, 20);
                    st.units(TRADER, 0, WEST_DX, MARKET_DZ + 8, TRADERS, 1);
                })
                .look(0, 0, 105)
                .until(
                        "two markets, a corral and two traders",
                        15,
                        st -> markets(st) == 2
                                && Chapters.finished(st, 0, CORRAL) != null
                                && Fights.alive(st, 0, TRADER) == TRADERS)
                .say("Two markets, and traders to walk between them")
                .run(st -> st.order(0, Trade.replace(UnitSet.of(st.handles(0, TRADER)), eastMarket(st))))
                .until("a trader's first arrival", 90, st -> traded(st) > 0)
                .say("Each trip banks iron, the farther the more")
                .fast("two trips' gains", 150, st -> traded(st) >= TWO_TRIPS)
                .say("Barter at the market: wood for iron")
                .look(WEST_DX, MARKET_DZ, 60)
                .run(st -> deal(st, base, 0))
                .until("the first deal", 5, st -> landed(st, base, paid, 0))
                .run(st -> deal(st, base, 1))
                .until("the second deal", 5, st -> landed(st, base, paid, 1))
                .run(st -> {
                    long first = paid[0];
                    long second = paid[1];
                    Chapters.require(
                            second < first,
                            "the second deal paid " + second + " after " + first + ": the price did not move");
                    FactionTreasury t = st.q().treasury(new FactionSlot(0));
                    Chapters.require(
                            t.prices().get(Chapters.index(st, "wood")) < 1000
                                    && t.prices().get(Chapters.index(st, "iron")) > 1000,
                            "the sold price did not fall and the bought price did not rise: " + t.prices());
                })
                .say("Selling lowers wood's price and raises iron's")
                .pause(10)
                .say("A corral trains sheep for the food")
                .look(0, 20, 50)
                .run(st -> st.order(
                        0,
                        new Train(
                                Objects.requireNonNull(Chapters.finished(st, 0, CORRAL))
                                        .handle(),
                                Ids.SHEEP)))
                .until("a sheep in the pen", 40, st -> Fights.alive(st, Ids.GAIA, Ids.SHEEP) > 0)
                .say("The sheep waits in the pen to be slaughtered")
                .pause(10);
    }

    private static int markets(Stage st) {
        return (int) st.buildings(0, MARKET).stream()
                .filter(b -> b.state() == dev.strategos.core.sim.build.BuildingStore.COMPLETE)
                .count();
    }

    private static int eastMarket(Stage st) {
        return st.buildings(0, MARKET).stream()
                .max(java.util.Comparator.comparingInt(b -> b.footprint().anchorX()))
                .orElseThrow()
                .handle();
    }

    /** Iron banked by the traders so far, in thousandths. */
    private static long traded(Stage st) {
        return st.q().treasury(new FactionSlot(0)).traded().get(Chapters.index(st, "iron"));
    }

    private static void deal(Stage st, long[] base, int k) {
        base[k] = bartered(st);
        st.order(0, new Barter(new FactionSlot(0), Chapters.index(st, "wood"), Chapters.index(st, "iron"), LOTS));
    }

    private static long bartered(Stage st) {
        return st.q().treasury(new FactionSlot(0)).barteredIn().get(Chapters.index(st, "iron"));
    }

    /** Whether deal {@code k} has paid, and what: the flow's growth since it began. */
    private static boolean landed(Stage st, long[] base, long[] paid, int k) {
        paid[k] = bartered(st) - base[k];
        return paid[k] > 0;
    }
}
