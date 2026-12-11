package dev.strategos.core.sim.econ;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.google.gson.JsonObject;
import com.mojang.serialization.Dynamic;
import com.mojang.serialization.JsonOps;
import dev.strategos.core.content.MarketRules;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.Barter;
import dev.strategos.core.protocol.CommandOutcome;
import dev.strategos.core.protocol.Grant;
import dev.strategos.core.protocol.RejectReason;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.sim.build.BuildingLife;
import dev.strategos.core.sim.build.BuildingStore;
import dev.strategos.core.sim.persist.MatchSnapshotCodec;
import dev.strategos.core.sim.persist.Migrations;
import dev.strategos.core.sim.trade.MarketBook;
import dev.strategos.core.testkit.SimHarness;
import dev.strategos.core.testkit.VoxelFixtures;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * ECO-13 in L1 (M14 T16): a barter lot pays {@code floor(100 · sell / buy)} less a tenth, rounded down, and moves the
 * two prices by a step, lot by lot (1, 2); prices heal toward the base by a period's recovery and stop at it exactly
 * (3); a deal is refused for no market, an unfinished one, the same resource twice, a short stock, an unknown resource,
 * a stranger's faction and a silly lot count, changing nothing (4); the treasury's flows balance and the ledger holds
 * over a run of deals (5); and the book and the treasury's new blocks save, restore and hash only once used (6).
 */
class BarterTest {
    private static final TemplateId MARKET = new TemplateId("strategos:building/market");
    private static final FactionSlot F0 = new FactionSlot(0);
    private static final FactionSlot F1 = new FactionSlot(1);
    private static final PlayerSlot P1 = new PlayerSlot(1);
    private static final int FOOD = EconScene.FOOD;
    private static final int WOOD = EconScene.WOOD;
    private static final int STONE = 2;
    private static final int IRON = 3;

    /** Two factions with a civic centre each; faction 0 holds 1,000 of every resource and a finished market. */
    private static EconScene scene() {
        EconScene e = bare();
        e.building(MARKET, 0, 12, 12);
        return e;
    }

    private static EconScene bare() {
        EconScene e = EconScene.flat(64, 64).build();
        e.civicCentre(0, 40, 40);
        e.civicCentre(1, 40, 8);
        for (int f = 0; f < 2; f++) {
            for (String r : List.of("food", "wood", "stone", "iron")) {
                e.h.submit(PlayerSlot.ADMIN, new Grant(new FactionSlot(f), r, 1_000));
            }
        }
        e.h.step();
        return e;
    }

    private static int marketOf(EconScene e, int faction) {
        for (int handle : e.s.buildings().handles()) {
            if (e.s.buildings().faction(handle) == faction
                    && e.s.templates()
                            .byIndex(e.s.buildings().template(handle))
                            .id()
                            .equals(MARKET)) {
                return handle;
            }
        }
        throw new AssertionError("no market");
    }

    private static dev.strategos.core.sim.CommandResult barter(
            EconScene e, PlayerSlot who, FactionSlot f, int sell, int buy, int lots) {
        e.h.submit(who, new Barter(f, sell, buy, lots));
        e.h.step();
        return e.h.results().getLast();
    }

    private static void accepted(dev.strategos.core.sim.CommandResult r) {
        assertThat(r.outcome()).as("%s", r.firstReason()).isEqualTo(CommandOutcome.ACCEPTED);
    }

    /** The reference: one lot's payout in thousandths, written out apart from the code under test. */
    private static long lot(int sellPrice, int buyPrice) {
        long gross = 100_000L * sellPrice / buyPrice;
        long fee = gross * 100 / 1000;
        return gross - fee;
    }

    @Test
    void aSingleLotPaysNinetyForAHundredAtTheBasePrices() {
        EconScene e = scene();
        accepted(barter(e, EconScene.P0, F0, FOOD, WOOD, 1));
        assertThat(e.s.treasury().stock(0, FOOD)).isEqualTo(Amount.of(1_000 - 100));
        assertThat(e.s.treasury().stock(0, WOOD)).isEqualTo(Amount.of(1_000 + 90));
        assertThat(e.s.treasury().barteredOut(0, FOOD)).isEqualTo(Amount.of(100));
        assertThat(e.s.treasury().barteredIn(0, WOOD)).isEqualTo(Amount.of(90));
        assertThat(e.s.play().market().price(0, FOOD))
                .as("selling lowered it by a step")
                .isEqualTo(980);
        assertThat(e.s.play().market().price(0, WOOD))
                .as("buying raised it by a step")
                .isEqualTo(1_020);
        assertThat(e.s.play().market().price(0, STONE)).isEqualTo(1_000);
        assertThat(e.s.play().market().price(1, FOOD))
                .as("another faction's prices are its own")
                .isEqualTo(1_000);
        assertThat(e.s.treasury().broken()).isNull();
        assertThat(MarketRules.payout(1_000, 1_000, 100)).isEqualTo(90_000);
    }

    @Test
    void pricesMoveByAStepALotAndEachLotPaysAtThePricesAsTheyThenStand() {
        for (int lots : new int[] {1, 2, 10}) {
            EconScene e = scene();
            long food = e.s.treasury().stock(0, FOOD);
            long wood = e.s.treasury().stock(0, WOOD);
            long expected = 0;
            for (int k = 0; k < lots; k++) {
                expected += lot(1_000 - 20 * k, 1_000 + 20 * k);
            }
            accepted(barter(e, EconScene.P0, F0, FOOD, WOOD, lots));
            assertThat(e.s.treasury().stock(0, FOOD)).as("%d lots sold", lots).isEqualTo(food - lots * 100_000L);
            assertThat(e.s.treasury().stock(0, WOOD)).as("%d lots paid", lots).isEqualTo(wood + expected);
            assertThat(e.s.play().market().price(0, FOOD)).isEqualTo(1_000 - 20 * lots);
            assertThat(e.s.play().market().price(0, WOOD)).isEqualTo(1_000 + 20 * lots);
            if (lots > 1) {
                assertThat(expected).as("later lots pay less than the first").isLessThan(lots * lot(1_000, 1_000));
            }
        }
        // the same lots one command apiece end where one command for all of them does
        EconScene whole = scene();
        EconScene apart = scene();
        accepted(barter(whole, EconScene.P0, F0, FOOD, WOOD, 5));
        for (int k = 0; k < 5; k++) {
            accepted(barter(apart, EconScene.P0, F0, FOOD, WOOD, 1));
        }
        assertThat(apart.s.treasury().stock(0, WOOD))
                .isEqualTo(whole.s.treasury().stock(0, WOOD));
        assertThat(apart.s.play().market().price(0, WOOD))
                .isEqualTo(whole.s.play().market().price(0, WOOD));
    }

    @Test
    void sellingAndBuyingTheSameAmountBringsThePricesBackExactly() {
        EconScene e = scene();
        accepted(barter(e, EconScene.P0, F0, FOOD, WOOD, 3));
        accepted(barter(e, EconScene.P0, F0, WOOD, FOOD, 3));
        assertThat(e.s.play().market().price(0, FOOD)).isEqualTo(1_000);
        assertThat(e.s.play().market().price(0, WOOD)).isEqualTo(1_000);
        assertThat(e.s.treasury().stock(0, FOOD))
                .as("the house kept its tenths of both round trips")
                .isLessThan(Amount.of(1_000));
    }

    @Test
    void aPriceStaysWithinTheDatasBoundsWhateverIsSoldOrBought() {
        EconScene e = scene();
        for (int k = 0; k < 3; k++) {
            e.h.submit(PlayerSlot.ADMIN, new Grant(F0, "food", 10_000));
            accepted(barter(e, EconScene.P0, F0, FOOD, WOOD, 100));
        }
        assertThat(e.s.play().market().price(0, FOOD)).as("the floor").isEqualTo(250);
        assertThat(e.s.play().market().price(0, WOOD)).as("the ceiling").isEqualTo(4_000);
        assertThat(e.s.treasury().stock(0, WOOD)).isPositive();
        assertThat(e.s.treasury().broken()).isNull();
    }

    @Test
    void everyPriceMovesTowardTheBaseByARecoveryAPeriodAndStopsOnIt() {
        EconScene e = scene();
        accepted(barter(e, EconScene.P0, F0, FOOD, WOOD, 10)); // food 800, wood 1200
        MarketBook book = e.s.play().market();
        assertThat(book.active()).isTrue();
        int steps = 0;
        while (book.price(0, FOOD) == 800 && steps++ < 400) {
            e.h.step();
        }
        assertThat(book.price(0, FOOD))
                .as("a period's recovery, within 200 ticks")
                .isEqualTo(810);
        assertThat(book.price(0, WOOD)).isEqualTo(1_190);
        assertThat(book.price(0, STONE)).as("an untouched price stays").isEqualTo(1_000);
        for (int tick = 0; tick < 199; tick++) {
            e.h.step();
            assertThat(book.price(0, FOOD)).as("nothing moves between periods").isEqualTo(810);
        }
        e.h.step();
        assertThat(book.price(0, FOOD)).as("the next period, 200 ticks on").isEqualTo(820);
        e.h.runTicks(200 * 18);
        assertThat(book.price(0, FOOD))
                .as("twenty periods bring the distance of 200 home")
                .isEqualTo(1_000);
        assertThat(book.price(0, WOOD)).isEqualTo(1_000);
        assertThat(book.active()).as("recovery has nothing left to do").isFalse();
        e.h.runTicks(400);
        assertThat(book.price(0, FOOD)).as("and never goes past the base").isEqualTo(1_000);
        assertThat(book.empty())
                .as("a deal was struck: the book stays part of the state")
                .isFalse();
    }

    @Test
    void aRecoveryNeverOvershootsTheBase() {
        MarketBook book = new MarketBook(1, 2);
        MarketRules rules = new MarketRules(0, 100, 20, 10, 200, 250, 4_000, 5, 250);
        book.moved(0, 0, 1, rules); // 980, 1020
        book.moved(0, 0, 1, rules); // 960, 1040
        book.recover(30);
        assertThat(book.price(0, 0)).isEqualTo(990);
        assertThat(book.price(0, 1)).isEqualTo(1_010);
        book.recover(30);
        assertThat(book.price(0, 0)).as("the last ten, not thirty").isEqualTo(1_000);
        assertThat(book.price(0, 1)).isEqualTo(1_000);
        assertThat(book.active()).isFalse();
        book.recover(30);
        assertThat(book.price(0, 0)).isEqualTo(1_000);
    }

    @Test
    void aDealIsRefusedForTheseReasonsAndChangesNothing() {
        EconScene none = bare();
        assertThat(barter(none, EconScene.P0, F0, FOOD, WOOD, 1).firstReason())
                .as("no market")
                .isEqualTo(RejectReason.REQUIREMENTS);
        assertThat(none.s.play().market().empty()).isTrue();

        EconScene e = scene();
        int market = marketOf(e, 0);
        e.s.buildings().setState(market, BuildingStore.CONSTRUCTING, 0);
        assertThat(barter(e, EconScene.P0, F0, FOOD, WOOD, 1).firstReason())
                .as("an unfinished market")
                .isEqualTo(RejectReason.REQUIREMENTS);
        e.s.buildings().setState(market, BuildingStore.COMPLETE, 0);

        long[] saved = e.s.treasury().save();
        assertThat(barter(e, EconScene.P0, F0, FOOD, FOOD, 1).firstReason())
                .as("sell = buy")
                .isEqualTo(RejectReason.INVALID_ARGUMENT);
        assertThat(barter(e, EconScene.P0, F0, FOOD, 4, 1).firstReason())
                .as("an unknown resource")
                .isEqualTo(RejectReason.INVALID_ARGUMENT);
        assertThat(barter(e, EconScene.P0, F0, 9, WOOD, 1).firstReason()).isEqualTo(RejectReason.INVALID_ARGUMENT);
        assertThat(barter(e, EconScene.P0, F0, -1, WOOD, 1).firstReason()).isEqualTo(RejectReason.INVALID_ARGUMENT);
        assertThat(barter(e, EconScene.P0, F0, FOOD, WOOD, 0).firstReason())
                .as("no lots")
                .isEqualTo(RejectReason.INVALID_ARGUMENT);
        assertThat(barter(e, EconScene.P0, F0, FOOD, WOOD, Barter.MAX_LOTS + 1).firstReason())
                .isEqualTo(RejectReason.INVALID_ARGUMENT);
        assertThat(barter(e, EconScene.P0, new FactionSlot(5), FOOD, WOOD, 1).firstReason())
                .as("a faction the match lacks")
                .isEqualTo(RejectReason.INVALID_ARGUMENT);
        assertThat(barter(e, P1, F0, FOOD, WOOD, 1).firstReason())
                .as("a stranger's faction")
                .isEqualTo(RejectReason.NOT_OWNER);
        dev.strategos.core.sim.CommandResult poor = barter(e, EconScene.P0, F0, FOOD, WOOD, 11);
        assertThat(poor.firstReason()).as("1,100 of 1,000").isEqualTo(RejectReason.NOT_ENOUGH_RESOURCES);
        assertThat(poor.missing().get(FOOD)).as("short by 100").isEqualTo(Amount.of(100));
        assertThat(barter(e, P1, F1, FOOD, WOOD, 1).firstReason())
                .as("the other faction owns no market of its own")
                .isEqualTo(RejectReason.REQUIREMENTS);

        assertThat(e.s.treasury().save()).as("not a thousandth moved").isEqualTo(saved);
        assertThat(e.s.play().market().empty()).as("no price touched").isTrue();
        assertThat(e.s.treasury().barteredOut(0, FOOD)).isZero();
    }

    @Test
    void theAdministratorMayBarterForAFaction() {
        EconScene e = scene();
        accepted(barter(e, PlayerSlot.ADMIN, F0, STONE, IRON, 2));
        assertThat(e.s.treasury().stock(0, IRON)).isGreaterThan(Amount.of(1_000));
    }

    @Test
    void theTreasuryAndTheLedgerBalanceOverARunOfDealsInBothDirectionsForBothFactions() {
        EconScene e = scene();
        e.building(MARKET, 1, 12, 40);
        for (int f = 0; f < 2; f++) {
            for (String r : List.of("food", "wood", "stone", "iron")) {
                e.h.submit(PlayerSlot.ADMIN, new Grant(new FactionSlot(f), r, 5_000));
            }
        }
        e.h.step();
        int[][] deals = {
            {0, FOOD, WOOD, 3},
            {1, WOOD, STONE, 7},
            {0, STONE, IRON, 1},
            {1, IRON, FOOD, 10},
            {0, WOOD, FOOD, 4},
            {1, FOOD, IRON, 2},
            {0, IRON, WOOD, 12},
            {1, STONE, WOOD, 5},
        };
        for (int round = 0; round < 6; round++) {
            for (int[] d : deals) {
                accepted(barter(e, new PlayerSlot(d[0]), new FactionSlot(d[0]), d[1], d[2], d[3]));
                assertThat(e.s.treasury().broken()).isNull();
            }
            e.h.runTicks(100);
        }
        e.h.assertInvariants(); // the ledger's balances and every treasury's, at the harness's own check
        for (int f = 0; f < 2; f++) {
            long in = 0;
            long out = 0;
            for (int r = 0; r < 4; r++) {
                in += e.s.treasury().barteredIn(f, r);
                out += e.s.treasury().barteredOut(f, r);
            }
            assertThat(in).as("faction %d took in", f).isPositive();
            assertThat(out).as("faction %d gave out", f).isPositive();
        }
    }

    @Test
    void theTreasurysTradedAndBarteredFlowsBalanceSaveAndHashOnlyOnceTheyHaveBeenUsed() {
        Treasury plain = new Treasury(2, 4);
        plain.grant(0, 3, 5_000);
        long before = plain.mix(77L);
        assertThat(plain.save()).hasSize(2 * 4 * 5);

        Treasury t = new Treasury(2, 4);
        t.grant(0, 3, 5_000);
        t.trade(1, 2, 7_000);
        assertThat(t.traded(1, 2)).isEqualTo(7_000);
        assertThat(t.stock(1, 2)).isEqualTo(7_000);
        assertThat(t.broken()).isNull();
        assertThat(t.mix(77L)).isNotEqualTo(before);
        assertThat(t.save()).as("the looted and sited blocks come with it").hasSize(2 * 4 * 8);
        Treasury back = new Treasury(2, 4);
        back.restore(t.save());
        assertThat(back.traded(1, 2)).isEqualTo(7_000);
        assertThat(back.mix(77L)).isEqualTo(t.mix(77L));
        assertThat(back.save()).isEqualTo(t.save());

        assertThat(t.barter(1, 2, 3_000, 0, 2_700)).isTrue();
        assertThat(t.stock(1, 2)).isEqualTo(4_000);
        assertThat(t.stock(1, 0)).isEqualTo(2_700);
        assertThat(t.barteredOut(1, 2)).isEqualTo(3_000);
        assertThat(t.barteredIn(1, 0)).isEqualTo(2_700);
        assertThat(t.broken()).isNull();
        assertThat(t.save()).hasSize(2 * 4 * 10);
        Treasury both = new Treasury(2, 4);
        both.restore(t.save());
        assertThat(both.mix(5L)).isEqualTo(t.mix(5L));
        assertThat(both.view(1).barteredIn().get(0)).isEqualTo(2_700);
        assertThat(both.view(1).barteredOut().get(2)).isEqualTo(3_000);
        assertThat(both.view(1).traded().get(2)).isEqualTo(7_000);
        assertThat(both.save()).isEqualTo(t.save());

        assertThat(t.barter(1, 2, 5_000, 0, 1)).as("short of stock").isFalse();
        assertThat(t.stock(1, 2)).isEqualTo(4_000);

        Treasury onlyBarter = new Treasury(1, 2);
        onlyBarter.grant(0, 0, 500);
        assertThat(onlyBarter.barter(0, 0, 200, 1, 150)).isTrue();
        assertThat(onlyBarter.save())
                .as("a deal writes the traded block too, zeros")
                .hasSize(2 * 10);
        Treasury onlyBarterBack = new Treasury(1, 2);
        onlyBarterBack.restore(onlyBarter.save());
        assertThat(onlyBarterBack.mix(1L)).isEqualTo(onlyBarter.mix(1L));

        Treasury zero = new Treasury(1, 1);
        zero.trade(0, 0, 0);
        assertThat(zero.save()).as("a trip of nothing is no trip").hasSize(5);
        assertThat(zero.empty()).isTrue();
        assertThat(new Treasury(1, 2).empty()).isTrue();
        assertThat(onlyBarter.empty()).isFalse();
    }

    @Test
    void aBrokenTreasuryNamesTheTradedAndBarteredTermsOnlyWhenTheyAreNotZero() {
        Treasury t = new Treasury(1, 1);
        long[] saved = new long[10];
        saved[0] = 9; // stock with nothing behind it, and a bartered-out of 4
        saved[9] = 4;
        t.restore(saved);
        assertThat(t.broken())
                .isEqualTo(
                        "faction 0 resource 0: granted 0 + gathered 0 + refunded 0 + looted 0 + sited 0 != stock 9 + spent 0 + bartered out 4");
        saved[9] = 0;
        saved[8] = 3;
        saved[7] = 1;
        t.restore(saved);
        assertThat(t.broken())
                .isEqualTo(
                        "faction 0 resource 0: granted 0 + gathered 0 + refunded 0 + looted 0 + sited 0 + traded 1 + bartered in 3 != stock 9 + spent 0");
    }

    @Test
    void aSavedTreasuryOfAnyOtherSizeThanTheFiveFormsIsRefused() {
        Treasury t = new Treasury(2, 2);
        for (int blocks : new int[] {5, 6, 7, 8, 10}) {
            t.restore(new long[4 * blocks]);
            assertThat(Treasury.savedBlocks(4 * blocks, 4)).isEqualTo(blocks);
        }
        for (int bad : new int[] {0, 4, 9, 21, 36, 44, 4 * 9, 4 * 11}) {
            assertThatThrownBy(() -> t.restore(new long[bad])).isInstanceOf(IllegalArgumentException.class);
            assertThat(Treasury.savedBlocks(bad, 4)).isEqualTo(-1);
        }
    }

    @Test
    void theBookSavesRestoresAndHashesOnlyOnceADealWasStruck() {
        MarketBook fresh = new MarketBook(2, 4);
        assertThat(fresh.empty()).isTrue();
        assertThat(fresh.active()).isFalse();
        assertThat(fresh.mix(1234L)).as("an empty book leaves the hash alone").isEqualTo(1234L);
        assertThat(fresh.save()).isEqualTo(MarketBook.Saved.EMPTY);
        assertThat(fresh.prices(0)).as("no prices on the wire before a deal").isEmpty();
        assertThat(fresh.price(1, 3)).isEqualTo(1_000);

        MarketRules rules = new MarketRules(0, 100, 20, 10, 200, 250, 4_000, 5, 250);
        MarketBook book = new MarketBook(2, 4);
        book.moved(1, 2, 3, rules);
        assertThat(book.empty()).isFalse();
        assertThat(book.mix(1234L)).isNotEqualTo(1234L);
        assertThat(book.prices(1)).containsExactly(1_000, 1_000, 980, 1_020);
        assertThat(book.prices(0)).containsExactly(1_000, 1_000, 1_000, 1_000);
        MarketBook.Saved saved = book.save();
        assertThat(saved.prices()).hasSize(8);

        MarketBook back = new MarketBook(2, 4);
        back.restore(saved);
        assertThat(back.price(1, 2)).isEqualTo(980);
        assertThat(back.active()).isTrue();
        assertThat(back.mix(1234L)).isEqualTo(book.mix(1234L));
        assertThat(back.save()).isEqualTo(saved);
        back.restore(MarketBook.Saved.EMPTY);
        assertThat(back.empty()).as("restoring none clears it").isTrue();
        assertThat(back.price(1, 2)).isEqualTo(1_000);

        assertThatThrownBy(() -> new MarketBook(2, 4).restore(new MarketBook.Saved(List.of(1_000, 1_000))))
                .as("a size other than faction by resource")
                .isInstanceOf(IllegalArgumentException.class);
        List<Integer> zero = new ArrayList<>(saved.prices());
        zero.set(3, 0);
        assertThatThrownBy(() -> new MarketBook(2, 4).restore(new MarketBook.Saved(zero)))
                .as("a price of 0")
                .isInstanceOf(IllegalArgumentException.class);
        List<Integer> huge = new ArrayList<>(saved.prices());
        huge.set(3, 2_000_000);
        assertThatThrownBy(() -> new MarketBook(2, 4).restore(new MarketBook.Saved(huge)))
                .isInstanceOf(IllegalArgumentException.class);
        List<Integer> negative = new ArrayList<>(saved.prices());
        negative.set(5, -20);
        assertThatThrownBy(() -> new MarketBook(2, 4).restore(new MarketBook.Saved(negative)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aMatchThatNeverBarteredSavesAndHashesAsBeforeAndOneThatDidKeepsItsPricesThroughASave() {
        EconScene e = scene();
        e.h.runTicks(5);
        JsonObject without = snapshot(e);
        assertThat(without.getAsJsonObject("play").has("market"))
                .as("no deal, no market block")
                .isFalse();
        assertThat(e.s.treasury().save()).as("no bartered blocks").hasSize(2 * 4 * 5);
        assertThat(restoredOf(e).stateHash()).isEqualTo(e.h.stateHash());

        long before = e.h.stateHash();
        accepted(barter(e, EconScene.P0, F0, FOOD, WOOD, 4));
        e.h.runTicks(260); // a period passes: the prices have started home
        assertThat(e.h.stateHash()).isNotEqualTo(before);
        JsonObject with = snapshot(e);
        assertThat(with.getAsJsonObject("play").has("market")).isTrue();
        assertThat(e.s.treasury().save()).hasSize(2 * 4 * 10);
        SimHarness back = restoredOf(e);
        assertThat(back.stateHash()).as("restored, the same state").isEqualTo(e.h.stateHash());
        e.h.runTicks(400);
        back.runTicks(400);
        assertThat(back.stateHash())
                .as("and the same state four hundred ticks on")
                .isEqualTo(e.h.stateHash());
    }

    private static JsonObject snapshot(EconScene e) {
        return MatchSnapshotCodec.encode(JsonOps.INSTANCE, e.h.core().snapshot())
                .getAsJsonObject();
    }

    private static SimHarness restoredOf(EconScene e) {
        var decoded = MatchSnapshotCodec.decode(new Dynamic<>(JsonOps.INSTANCE, snapshot(e)), Migrations.production())
                .getOrThrow();
        SimHarness back = SimHarness.restore(decoded, e.s.templates());
        back.publishAll(VoxelFixtures.flat(64, 64, 32, 1));
        return back;
    }

    private static int[] pricesOf(EconScene e, int faction) {
        int[] out = new int[4];
        for (int r = 0; r < 4; r++) {
            out[r] = e.s.play().market().price(faction, r);
        }
        return out;
    }

    private static void assertWithinARecoveryStep(int[] before, int[] after) {
        for (int r = 0; r < 4; r++) {
            assertThat(Math.abs(after[r] - before[r])).as("price %d", r).isLessThanOrEqualTo(10);
        }
    }

    @Test
    void aDestroyedMarketEndsTheOwnersBarterAndLeavesItsTreasuryAndPricesAlone() {
        EconScene e = scene();
        accepted(barter(e, EconScene.P0, F0, FOOD, WOOD, 2));
        long[] treasury = e.s.treasury().save();
        int[] prices = pricesOf(e, 0);
        BuildingLife.destroy(e.s, marketOf(e, 0));
        dev.strategos.core.sim.CommandResult refused = barter(e, EconScene.P0, F0, FOOD, WOOD, 1);
        assertThat(refused.firstReason()).isEqualTo(RejectReason.REQUIREMENTS);
        assertThat(e.s.treasury().save()).as("not a thousandth moved").isEqualTo(treasury);
        assertWithinARecoveryStep(prices, pricesOf(e, 0)); // only the healing of the clock may move a price
        assertThat(barter(e, P1, F1, FOOD, WOOD, 1).firstReason()).isEqualTo(RejectReason.REQUIREMENTS);
    }

    @Test
    void aCapturedMarketIsTheCapturersWholeAndTheOldOwnersPricesStayItsOwn() {
        EconScene e = scene();
        accepted(barter(e, EconScene.P0, F0, FOOD, WOOD, 2)); // faction 0's food 960, wood 1040
        long[] old = e.s.treasury().save();
        assertThat(barter(e, P1, F1, FOOD, WOOD, 1).firstReason())
                .as("the capturer owns no market yet")
                .isEqualTo(RejectReason.REQUIREMENTS);
        BuildingLife.transfer(e.s, marketOf(e, 0), 1); // the capture hands the finished building over, as it is
        assertThat(barter(e, EconScene.P0, F0, FOOD, WOOD, 1).firstReason())
                .as("the old owner has none")
                .isEqualTo(RejectReason.REQUIREMENTS);
        accepted(barter(e, P1, F1, FOOD, WOOD, 1));
        assertThat(e.s.play().market().price(1, FOOD))
                .as("the capturer's prices are its own, from the base")
                .isBetween(980, 990);
        assertThat(e.s.play().market().price(0, FOOD))
                .as("the old owner's are untouched")
                .isBetween(960, 970);
        assertThat(e.s.treasury().stock(0, FOOD)).isEqualTo(old[FOOD * 5]);
        assertThat(e.s.treasury().broken()).isNull();
    }

    @Test
    void hostileMarketDataIsClampedSoNoPayoutIsNegativeAndNoTickFails() {
        TemplateSet hostile = EconScene.edited((id, json) -> {
            if (id.equals(MARKET)) {
                JsonObject m = json.getAsJsonObject("Market");
                m.addProperty("barterFee", 5_000);
                m.addProperty("priceMin", 0);
                m.addProperty("priceMax", 10);
                m.addProperty("barterStep", 3_000_000_000.0);
                m.addProperty("barterRecover", 3_000_000_000.0);
                m.addProperty("barterRecoverTicks", 0);
            }
        });
        MarketRules rules = MarketRules.of(hostile);
        assertThat(rules).isNotNull();
        assertThat(rules.fee()).isEqualTo(999);
        assertThat(rules.priceMin()).isEqualTo(1);
        assertThat(rules.priceMax()).as("never below the base").isGreaterThanOrEqualTo(1_000);
        assertThat(rules.step()).isLessThanOrEqualTo(1_000_000);
        assertThat(rules.recover()).isLessThanOrEqualTo(1_000_000);
        assertThat(rules.recoverTicks()).isEqualTo(1);

        TemplateSet inverted = EconScene.edited((id, json) -> {
            if (id.equals(MARKET)) {
                JsonObject m = json.getAsJsonObject("Market");
                m.addProperty("barterFee", -50);
                m.addProperty("priceMin", 9_000);
                m.addProperty("priceMax", 2_000);
            }
        });
        MarketRules odd = MarketRules.of(inverted);
        assertThat(odd).isNotNull();
        assertThat(odd.fee()).isGreaterThanOrEqualTo(0).isLessThanOrEqualTo(999);
        assertThat(odd.priceMin()).isBetween(1, 1_000);
        assertThat(odd.priceMax()).isGreaterThanOrEqualTo(Math.max(1_000, odd.priceMin()));

        EconScene e = EconScene.flat(64, 64).build(hostile, SimHarness.DEFAULT_SEED);
        e.civicCentre(0, 40, 40);
        e.building(MARKET, 0, 12, 12);
        for (String r : List.of("food", "wood")) {
            e.h.submit(PlayerSlot.ADMIN, new Grant(F0, r, 1_000));
        }
        e.h.step();
        long before = e.s.treasury().stock(0, WOOD);
        accepted(barter(e, EconScene.P0, F0, FOOD, WOOD, 10));
        assertThat(e.s.treasury().stock(0, WOOD))
                .as("a payout is never negative")
                .isGreaterThanOrEqualTo(before);
        assertThat(e.s.treasury().broken()).isNull();
        for (int r = 0; r < 2; r++) {
            assertThat(e.s.play().market().price(0, r)).isBetween(rules.priceMin(), rules.priceMax());
        }
        e.h.runTicks(600);
        e.h.assertInvariants();
    }
}
