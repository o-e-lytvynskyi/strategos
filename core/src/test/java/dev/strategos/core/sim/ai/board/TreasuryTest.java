package dev.strategos.core.sim.ai.board;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

/** M11 T6 (AI-10): the treasury's rules over synthetic queues: priority, reservation, ledger, expiry, patience, dedupe. */
class TreasuryTest {
    private static final int BUILD = 4;
    private static final int PRODUCTION = 3;
    private static final int TECH = 5;
    private static final int PERIOD = 20;

    /** A market of two resources whose tick and stock the test moves. */
    private static final class Shop implements TreasuryMarket {
        long tick;
        long[] stock = {0, 0};
        final java.util.Map<String, long[]> prices = new java.util.HashMap<>();

        @Override
        public long tick() {
            return tick;
        }

        @Override
        public List<String> resources() {
            return List.of("food", "wood");
        }

        @Override
        public long stock(int r) {
            return stock[r];
        }

        @Override
        public long[] cost(int category, String item) {
            return prices.getOrDefault(item, new long[2]);
        }
    }

    private final Shop shop = new Shop();
    private final AiState state = new AiState();
    private final Treasury treasury = new Treasury(state, TreasuryTerms.DEFAULT, PERIOD);

    private Request want(int requester, int category, String item, long food, long wood) {
        shop.prices.put(item, new long[] {food, wood});
        return treasury.request(requester, category, item, new long[] {food, wood});
    }

    private void think(long tick, long food, long wood) {
        shop.tick = tick;
        shop.stock = new long[] {food, wood};
        treasury.begin(shop);
    }

    private static final TreasuryMode WHOLE = TreasuryMode.WHOLE;
    private static final TreasuryMode LACKING = TreasuryMode.LACKING;
    private static final TreasuryMode STRICT = TreasuryMode.STRICT;

    @Test
    void aGrantAddsItsCostToTheLedgerSoTheNextAskSeesLess() {
        think(0, 100, 100);
        assertThat(treasury.ask(want(PRODUCTION, Treasury.SOLDIER, "spear", 60, 40)))
                .isTrue();
        Request second = want(PRODUCTION, Treasury.SOLDIER, "archer", 60, 40);
        assertThat(treasury.affords(second))
                .as("together they exceed the stock")
                .isFalse();
        assertThat(treasury.ask(second)).as("so only the first is granted").isFalse();
        assertThat(treasury.granted()).containsExactly(60, 40);
        assertThat(treasury.grants()).isOne();
        assertThat(treasury.ledgerRefusals())
                .as("the second would have been paid by the first stock")
                .isOne();
    }

    @Test
    void aDropsiteLeavesTheQueueWhenGrantedAndAnotherCategoryOfTheSameItemIsAnotherRequest() {
        think(0, 300, 100);
        treasury.stand(want(BUILD, Treasury.STEP, "storehouse", 200, 100));
        treasury.stand(want(BUILD, Treasury.DROPSITE, "storehouse", 200, 100));
        assertThat(state.requests()).as("keyed by requester, category and item").hasSize(2);
        assertThat(treasury.ask(want(BUILD, Treasury.DROPSITE, "storehouse", 200, 100)))
                .isTrue();
        assertThat(state.requests()).extracting(RequestRecord::category).containsExactly(Treasury.STEP);
    }

    @Test
    void theDueItemIsTheDropsiteThenTheStepThenTheTree() {
        think(0, 0, 0);
        treasury.stand(want(TECH, Treasury.TECH, "tech", 1, 1));
        assertThat(treasury.due()).containsExactly(1, 1);
        treasury.stand(want(BUILD, Treasury.STEP, "barracks", 2, 2));
        assertThat(treasury.due()).as("a step outranks the tree").containsExactly(2, 2);
        treasury.stand(want(BUILD, Treasury.DROPSITE, "storehouse", 3, 3));
        assertThat(treasury.due()).as("a far dropsite outranks the step").containsExactly(3, 3);
        assertThat(treasury.step()).containsExactly(2, 2);
        treasury.stand(want(TECH, Treasury.PHASE, "city", 4, 4));
        assertThat(treasury.phase()).containsExactly(4, 4);
    }

    @Test
    void aScriptWithoutReserveKeepsNothing() {
        Treasury off = new Treasury(new AiState(), TreasuryTerms.of(0, 0, 0, false), PERIOD);
        shop.tick = 0;
        off.begin(shop);
        off.stand(off.request(BUILD, Treasury.STEP, "barracks", new long[] {5, 5}));
        assertThat(off.due()).isNull();
        assertThat(off.step()).isNull();
        assertThat(off.holds(Treasury.STEP)).as("the request still stands").isTrue();
    }

    @Test
    void theThreeRulesOfM10() {
        think(0, 1_000, 100);
        long[] held = {600, 700, 350, 250};
        assertThat(treasury.fits(new long[] {60, 40}, WHOLE, new long[] {600, 700}))
                .as("100 wood does not pay 40 and 700")
                .isFalse();
        think(0, 1_000, 740);
        assertThat(treasury.fits(new long[] {60, 40}, WHOLE, new long[] {600, 700}))
                .isTrue();
        assertThat(treasury.fits(new long[] {60, 41}, WHOLE, new long[] {600, 700}))
                .isFalse();
        assertThat(treasury.fits(new long[] {60, 0}, WHOLE, new long[] {600, 700}))
                .as("whole: a resource the spend does not cost is looked at too")
                .isTrue();
        think(0, 1_000, 100);
        assertThat(treasury.fits(new long[] {60, 40}, LACKING, new long[] {600, 700}))
                .as("wood lacks 700: not spent at all")
                .isFalse();
        assertThat(treasury.fits(new long[] {60, 0}, LACKING, new long[] {600, 700}))
                .as("food is covered: free")
                .isTrue();
        think(0, 750, 1_000);
        assertThat(treasury.fits(new long[] {40, 0}, STRICT, new long[] {700, 0}))
                .as("750 less 40 is 710, above 700")
                .isTrue();
        think(0, 720, 1_000);
        assertThat(treasury.fits(new long[] {40, 0}, STRICT, new long[] {700, 0}))
                .as("720 less 40 is 680: under the price")
                .isFalse();
        assertThat(treasury.fits(new long[] {0, 50}, STRICT, new long[] {700, 0}))
                .as("a resource outside the spend is not looked at")
                .isTrue();
        assertThat(held).hasSize(4);
        assertThat(treasury.fits(new long[] {999, 999}, WHOLE, null))
                .as("nothing kept")
                .isTrue();
    }

    @Test
    void aModuleThatDidNotRunKeepsItsRequestsAliveAndOneThatRanAndDidNotAskDoesNot() {
        think(0, 0, 0);
        treasury.stand(want(BUILD, Treasury.STEP, "barracks", 10, 10));
        treasury.stand(want(TECH, Treasury.TECH, "tech", 10, 10));
        for (long t = PERIOD; t <= 10L * PERIOD; t += PERIOD) {
            think(t, 0, 0);
            treasury.keepAlive(BUILD); // its module was left out of the think
        }
        assertThat(state.requests()).extracting(RequestRecord::item).containsExactly("barracks");
        assertThat(state.requests().get(0).since()).isZero();
    }

    @Test
    void askingAgainKeepsARequestAliveAndItsFirstTick() {
        think(0, 0, 0);
        Request r = want(BUILD, Treasury.STEP, "barracks", 10, 10);
        treasury.stand(r);
        for (long t = PERIOD; t <= 10L * PERIOD; t += PERIOD) {
            think(t, 0, 0);
            treasury.stand(r);
        }
        assertThat(state.requests()).hasSize(1);
        assertThat(state.requests().get(0).since()).isZero();
        assertThat(state.requests().get(0).lastAsked()).isEqualTo(10L * PERIOD);
    }

    @Test
    void aRequestsAskedTwiceInOneThinkOrByTwoThinksIsOneEntry() {
        think(0, 0, 0);
        treasury.stand(want(BUILD, Treasury.STEP, "barracks", 10, 10));
        treasury.stand(want(BUILD, Treasury.STEP, "barracks", 10, 10));
        treasury.stand(want(PRODUCTION, Treasury.STEP, "barracks", 10, 10));
        assertThat(state.requests())
                .as("one per requester and item")
                .extracting(RequestRecord::requester)
                .containsExactly(BUILD, PRODUCTION);
    }

    @Test
    void aRequestPastItsPatienceStopsBeingKeptFor() {
        think(0, 100, 100);
        Request step = want(BUILD, Treasury.STEP, "barracks", 500, 500);
        for (long t = 0; t <= BuildOrder.RESERVE_TICKS; t += PERIOD) {
            think(t, 100, 100);
            treasury.stand(step);
        }
        assertThat(treasury.due()).as("a minute of waiting: still kept for").containsExactly(500, 500);
        think(BuildOrder.RESERVE_TICKS + PERIOD, 100, 100);
        treasury.stand(step);
        assertThat(treasury.holds(Treasury.STEP)).isFalse();
        assertThat(treasury.due()).as("past a minute it is kept for no longer").isNull();
    }

    @Test
    void aRequestStandsAsOfTheTickItsOwnerFirstWantedIt() {
        think(5_000, 0, 0);
        treasury.stand(want(BUILD, Treasury.STEP, "barracks", 1, 1), 3_000);
        assertThat(state.requests().get(0).since()).isEqualTo(3_000);
        assertThat(treasury.holds(Treasury.STEP))
                .as("2,000 ticks in: past a minute")
                .isFalse();
    }

    @Test
    void patienceIsInTicksSoALongerThinkPeriodDoesNotChangeIt() {
        AiState slow = new AiState();
        Treasury t = new Treasury(slow, TreasuryTerms.DEFAULT, 100);
        shop.stock = new long[] {10, 10};
        shop.prices.put("town", new long[] {500, 500});
        for (shop.tick = 0; shop.tick <= BuildOrder.RESEARCH_RESERVE_TICKS; shop.tick += 100) {
            t.begin(shop);
            t.stand(t.request(BUILD, Treasury.RESEARCH, "town", new long[] {500, 500}));
        }
        assertThat(t.holds(Treasury.RESEARCH))
                .as("five minutes in, still within")
                .isTrue();
        t.begin(shop);
        t.stand(t.request(BUILD, Treasury.RESEARCH, "town", new long[] {500, 500}));
        assertThat(t.holds(Treasury.RESEARCH)).as("past it").isFalse();
    }

    @Test
    void aFarDropsiteKeepsItsStockUntilItIsPlaced() {
        think(0, 10, 10);
        Request site = want(BUILD, Treasury.DROPSITE, "storehouse", 0, 100);
        treasury.stand(site);
        for (long t = PERIOD; t <= 100_000; t += 1_000) {
            think(t, 10, 10);
            treasury.stand(site);
        }
        assertThat(treasury.holds(Treasury.DROPSITE)).isTrue();
        assertThat(treasury.due()).isNotNull();
    }

    @Test
    void aFullQueueDropsItsLowestForAHigherOneAndRefusesALowerOne() {
        think(0, 0, 0);
        for (int k = 0; k < AiState.MAX_REQUESTS; k++) {
            treasury.stand(want(PRODUCTION, Treasury.SOLDIER, "unit" + k, 1, 1));
        }
        treasury.stand(want(PRODUCTION, Treasury.TECH, "same-or-lower-never", 1, 1));
        assertThat(state.requests()).hasSize(AiState.MAX_REQUESTS);
        treasury.stand(want(BUILD, Treasury.STEP, "barracks", 1, 1));
        assertThat(state.requests()).hasSize(AiState.MAX_REQUESTS);
        assertThat(state.requests()).extracting(RequestRecord::item).contains("barracks");
    }

    @Test
    void aStandingQueueSurvivesASaveAndBehavesTheSame() {
        think(100, 100, 100);
        treasury.stand(want(BUILD, Treasury.STEP, "barracks", 500, 500));
        treasury.stand(want(TECH, Treasury.TECH, "tech", 50, 50));

        AiState restored = new AiState();
        restored.restore(state.save());
        assertThat(restored.mix(1)).as("it hashes as the live one").isEqualTo(state.mix(1));

        Treasury again = new Treasury(restored, TreasuryTerms.DEFAULT, PERIOD);
        shop.tick = 120;
        again.begin(shop);
        assertThat(again.holds(Treasury.STEP)).isTrue();
        assertThat(again.due()).isEqualTo(treasury.due());
        assertThat(again.standing()).isEqualTo(state.requests());
    }

    @Test
    void theDefaultPrecedenceIsM10s() {
        TreasuryTerms def = TreasuryTerms.DEFAULT;
        int[] p = def.priority();
        assertThat(p[Treasury.DROPSITE]).isGreaterThan(p[Treasury.STEP]);
        assertThat(p[Treasury.STEP]).isEqualTo(p[Treasury.STEP_HELD]).isEqualTo(p[Treasury.RESEARCH]);
        assertThat(p[Treasury.RESEARCH]).isGreaterThan(p[Treasury.PHASE]);
        assertThat(p[Treasury.PHASE]).isGreaterThan(p[Treasury.TECH]);
        assertThat(p[Treasury.TECH]).isGreaterThan(p[Treasury.SOLDIER]);
    }

    @Test
    void aStepStandsAfterItsGrantUntilItsOwnerClearsItAndATechLeavesAtOnce() {
        think(0, 500, 500);
        Request step = want(BUILD, Treasury.STEP, "barracks", 100, 100);
        treasury.stand(step);
        assertThat(treasury.ask(step)).isTrue();
        assertThat(treasury.step())
                .as("M10 kept the step due until it advanced")
                .containsExactly(100, 100);
        treasury.cancel(BUILD, Treasury.STEP);
        assertThat(treasury.step()).isNull();
        Request tech = want(TECH, Treasury.TECH, "armor", 10, 10);
        treasury.stand(tech);
        assertThat(treasury.ask(tech)).isTrue();
        assertThat(treasury.holds(Treasury.TECH)).isFalse();
    }

    @Test
    void theKeptRulesReadTheGrossStockAndTheLedgerOnlyGatesTheSpend() {
        think(0, 100, 100);
        assertThat(treasury.ask(want(PRODUCTION, Treasury.SOLDIER, "spear", 60, 0)))
                .isTrue();
        assertThat(treasury.fits(new long[] {30, 0}, WHOLE, new long[] {60, 0}))
                .as("100 gross pays 30 and 60, as M10's view stock did")
                .isTrue();
        assertThat(treasury.affordable(new long[] {50, 0}))
                .as("40 left after the grant")
                .isFalse();
    }

    @Test
    void aSpendTheLedgerRefusesIsCountedOncePerThink() {
        think(0, 100, 0);
        treasury.ask(want(PRODUCTION, Treasury.SOLDIER, "spear", 60, 0));
        Request again = want(PRODUCTION, Treasury.SOLDIER, "archer", 60, 0);
        assertThat(treasury.affords(again)).isFalse();
        assertThat(treasury.affords(again)).isFalse();
        assertThat(treasury.ledgerRefusals()).isOne();
        assertThat(treasury.affords(want(PRODUCTION, Treasury.SOLDIER, "huge", 500, 0)))
                .as("what the first stock never paid is not the ledger's refusal")
                .isFalse();
        assertThat(treasury.ledgerRefusals()).isOne();
    }

    @Test
    void anItemIdTooLongForTheSavedRecordIsSkippedNotThrown() {
        think(0, 0, 0);
        treasury.stand(want(BUILD, Treasury.STEP, "x".repeat(RequestRecord.ITEM + 1), 1, 1));
        assertThat(state.requests()).isEmpty();
        assertThat(treasury.skipped()).isOne();
    }

    private static final int HQ = 4;

    @Test
    void theCentreIsSavedForWithinItsPatienceAndSoldiersIgnoreIt() {
        think(0, 0, 0);
        treasury.stand(want(HQ, Treasury.CENTRE, "centre", 0, 300));
        assertThat(treasury.centre())
                .as("the build order's step goes beside it")
                .containsExactly(0, 300);
        assertThat(treasury.due())
                .as("a soldier's rule is M10's: the centre is no due item")
                .isNull();
        for (long tick = PERIOD; tick <= TreasuryTerms.CENTRE_PATIENCE + PERIOD; tick += PERIOD) {
            think(tick, 0, 0);
            treasury.keepAlive(HQ); // its owner thinks and does not withdraw it: the lapse is its owner's to see
        }
        assertThat(treasury.stands(Treasury.CENTRE)).as("still standing").isTrue();
        assertThat(treasury.holds(Treasury.CENTRE)).as("but not kept for").isFalse();
        assertThat(treasury.centre()).isNull();
    }

    @Test
    void aStepIsBlockedOnlyOnAResourceTheCentreStillLacks() {
        think(0, 200, 50);
        treasury.stand(want(HQ, Treasury.CENTRE, "centre", 100, 300)); // food covered, wood short by 250
        assertThat(treasury.fits(new long[] {80, 0}, LACKING, treasury.centre()))
                .as("a step in food, which the centre has in full")
                .isTrue();
        assertThat(treasury.fits(new long[] {0, 20}, LACKING, treasury.centre()))
                .as("a step in the wood the centre lacks")
                .isFalse();
        assertThat(treasury.fits(new long[] {80, 20}, WHOLE, treasury.centre()))
                .as("the whole-price rule would block both")
                .isFalse();
    }

    @Test
    void theCooldownMarkerTakesAPlaceInAFullQueue() {
        think(0, 0, 0);
        for (int i = 0; i < AiState.MAX_REQUESTS; i++) {
            treasury.stand(want(PRODUCTION, Treasury.SOLDIER, "unit" + i, 1, 0));
        }
        assertThat(state.requests()).hasSize(AiState.MAX_REQUESTS);
        treasury.stand(treasury.request(HQ, Treasury.COOLDOWN, "strategos:cooldown", new long[2]));
        assertThat(treasury.stands(Treasury.COOLDOWN))
                .as("a place was made for the marker")
                .isTrue();
        assertThat(state.requests()).hasSize(AiState.MAX_REQUESTS);
    }
}
