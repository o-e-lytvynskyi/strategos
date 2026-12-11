package dev.strategos.core.sim.econ;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.protocol.Command;
import dev.strategos.core.protocol.CommandOutcome;
import dev.strategos.core.protocol.Grant;
import dev.strategos.core.protocol.NoticeKind;
import dev.strategos.core.protocol.RejectReason;
import dev.strategos.core.protocol.SetRelation;
import dev.strategos.core.protocol.SpawnBuilding;
import dev.strategos.core.protocol.Tribute;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.shared.Hasher;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.shared.Victory;
import dev.strategos.core.sim.CommandResult;
import dev.strategos.core.sim.DiplomacySetup;
import dev.strategos.core.sim.KernelAccess;
import dev.strategos.core.sim.MatchEnded;
import dev.strategos.core.sim.MatchRules;
import dev.strategos.core.sim.MatchState;
import dev.strategos.core.sim.Notice;
import dev.strategos.core.sim.PlayRules;
import dev.strategos.core.sim.combat.Damage;
import dev.strategos.core.sim.diplomacy.DiplomacyState;
import dev.strategos.core.testkit.SimHarness;
import dev.strategos.core.testkit.VoxelFixtures;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * MATCH-11 tribute (M14 T18): units move exactly from one stock to another in every resource, the ledger balances,
 * and the command is refused to enemies, to oneself, to Gaia, to the defeated, without the stock, by a stranger and
 * once the match is over; it is allowed to a locked teammate and, in an open match, to an ally and a neutral.
 */
class TributeTest {
    private static final PlayerSlot P0 = new PlayerSlot(0);
    private static final PlayerSlot P1 = new PlayerSlot(1);
    private static final FactionSlot F0 = new FactionSlot(0);
    private static final FactionSlot F1 = new FactionSlot(1);
    private static final FactionSlot F2 = new FactionSlot(2);
    private static final TemplateId CENTRE = new TemplateId("strategos:building/civic_centre");
    private static final List<String> NAMES = List.of("food", "wood", "stone", "iron");

    private enum Mode {
        OPEN,
        LOCKED_TEAMS
    }

    /** Three factions on flat ground, each holding 1,000 of every resource; F0 and F1 are one team in a locked match. */
    private static SimHarness match(Mode mode, boolean conquest) {
        var builder = SimHarness.builder().size(96, 96).yBand(0, 31, 1).factions(3);
        if (conquest) {
            builder.rules(MatchRules.DEFAULTS.withPlay(new PlayRules(Victory.CONQUEST, false, false, false)));
        }
        SimHarness h = builder.build();
        h.publishAll(VoxelFixtures.flat(96, 96, 32, 1));
        DiplomacyState teams = DiplomacyState.identity(3);
        h.schedule(
                1,
                new DiplomacySetup((mode == Mode.OPEN
                                ? teams.openRelations()
                                : teams.withTeam(F1, 0).lockTeams())
                        .snapshot()));
        for (int f = 0; f < 3; f++) {
            for (String r : NAMES) {
                h.submit(PlayerSlot.ADMIN, new Grant(new FactionSlot(f), r, 1_000));
            }
        }
        h.step();
        assertThat(state(h).treasury().resources()).isGreaterThanOrEqualTo(NAMES.size());
        return h;
    }

    private static MatchState state(SimHarness h) {
        return KernelAccess.state(h.core());
    }

    private static CommandResult run(SimHarness h, PlayerSlot issuer, Command command) {
        h.submit(issuer, command);
        h.step();
        return h.results().getLast();
    }

    private static void refused(SimHarness h, PlayerSlot issuer, Tribute tribute, RejectReason why) {
        Treasury t = state(h).treasury();
        long[] before = t.save();
        CommandResult r = run(h, issuer, tribute);
        assertThat(r.outcome()).as(tribute.toString()).isEqualTo(CommandOutcome.REJECTED);
        assertThat(r.firstReason()).as(tribute.toString()).isEqualTo(why);
        assertThat(t.save()).as("a refusal changes nothing").isEqualTo(before);
    }

    @Test
    void everyResourceMovesExactlyAndTheLedgerBalancesWithNoFee() {
        SimHarness h = match(Mode.LOCKED_TEAMS, false);
        Treasury t = state(h).treasury();
        for (int r = 0; r < NAMES.size(); r++) {
            long own = t.stock(0, r);
            long theirs = t.stock(1, r);
            long third = t.stock(2, r);
            CommandResult result = run(h, P0, new Tribute(F0, F1, r, 100 + r));
            assertThat(result.outcome()).isEqualTo(CommandOutcome.ACCEPTED);
            assertThat(t.stock(0, r)).isEqualTo(own - Amount.of(100 + r));
            assertThat(t.stock(1, r)).as("received in full, no fee").isEqualTo(theirs + Amount.of(100 + r));
            assertThat(t.stock(2, r)).isEqualTo(third);
            assertThat(t.tributeSent(0, r)).isEqualTo(Amount.of(100 + r));
            assertThat(t.tributeReceived(1, r)).isEqualTo(Amount.of(100 + r));
            assertThat(t.tributeSent(1, r)).isZero();
            assertThat(t.tributeReceived(0, r)).isZero();
        }
        assertThat(t.broken()).isNull();
        h.assertInvariants();
    }

    @Test
    void theWholeStockMayBeGivenAndTheFactionsTotalIsConservedOverARunOfGifts() {
        SimHarness h = match(Mode.LOCKED_TEAMS, false);
        Treasury t = state(h).treasury();
        long total = 0;
        for (int f = 0; f < 3; f++) total += t.stock(f, 1);
        assertThat(run(h, P0, new Tribute(F0, F1, 1, 1_000)).outcome()).isEqualTo(CommandOutcome.ACCEPTED);
        assertThat(t.stock(0, 1)).isZero();
        assertThat(t.stock(1, 1)).isEqualTo(Amount.of(2_000));
        assertThat(run(h, P1, new Tribute(F1, F0, 1, 700)).outcome()).isEqualTo(CommandOutcome.ACCEPTED);
        assertThat(run(h, P1, new Tribute(F1, F0, 1, 1)).outcome()).isEqualTo(CommandOutcome.ACCEPTED);
        long now = 0;
        for (int f = 0; f < 3; f++) now += t.stock(f, 1);
        assertThat(now).as("tribute only moves resources").isEqualTo(total);
        assertThat(t.broken()).isNull();
        assertThat(t.tributeSent(0, 1) - t.tributeReceived(0, 1)).isEqualTo(Amount.of(1_000 - 701));
        h.runTicks(40);
        h.assertInvariants();
    }

    @Test
    void aGiftTellsBothFactionsAndOnlyThem() {
        SimHarness h = match(Mode.LOCKED_TEAMS, false);
        h.submit(P0, new Tribute(F0, F1, 3, 250));
        List<Notice> notices = h.step().events().stream()
                .filter(Notice.class::isInstance)
                .map(Notice.class::cast)
                .filter(n -> n.kind() == NoticeKind.TRIBUTE)
                .toList();
        assertThat(notices).hasSize(2);
        assertThat(notices).extracting(n -> n.faction().value()).containsExactlyInAnyOrder(0, 1);
        assertThat(notices).extracting(Notice::detail).containsOnly("0:1:3:250");
    }

    @Test
    void itIsAllowedToALockedTeammateAndRefusedToTheOtherTeam() {
        SimHarness h = match(Mode.LOCKED_TEAMS, false);
        assertThat(run(h, P0, new Tribute(F0, F1, 0, 10)).outcome()).isEqualTo(CommandOutcome.ACCEPTED);
        refused(h, P0, new Tribute(F0, F2, 0, 10), RejectReason.NOT_PERMITTED);
        refused(h, new PlayerSlot(2), new Tribute(F2, F0, 0, 10), RejectReason.NOT_PERMITTED);
    }

    @Test
    void inAnOpenMatchItGoesToAnAllyAndANeutralButNotToAnEnemy() {
        SimHarness h = match(Mode.OPEN, false);
        refused(h, P0, new Tribute(F0, F1, 0, 10), RejectReason.NOT_PERMITTED); // identity teams: everyone is an enemy
        assertThat(run(h, P0, new SetRelation(F0, F1, SetRelation.NEUTRAL)).outcome())
                .isEqualTo(CommandOutcome.ACCEPTED);
        assertThat(run(h, P1, new SetRelation(F1, F0, SetRelation.NEUTRAL)).outcome())
                .isEqualTo(CommandOutcome.ACCEPTED);
        assertThat(run(h, P0, new Tribute(F0, F1, 0, 10)).outcome())
                .as("to a neutral")
                .isEqualTo(CommandOutcome.ACCEPTED);
        run(h, P0, new SetRelation(F0, F1, SetRelation.ALLY));
        run(h, P1, new SetRelation(F1, F0, SetRelation.ALLY));
        assertThat(run(h, P1, new Tribute(F1, F0, 0, 10)).outcome())
                .as("to an ally")
                .isEqualTo(CommandOutcome.ACCEPTED);
        run(h, P0, new SetRelation(F0, F1, SetRelation.ENEMY)); // one side's word is war
        refused(h, P1, new Tribute(F1, F0, 0, 10), RejectReason.NOT_PERMITTED);
        refused(h, P0, new Tribute(F0, F1, 0, 10), RejectReason.NOT_PERMITTED);
        assertThat(state(h).treasury().broken()).isNull();
    }

    @Test
    void itIsRefusedToSelfGaiaAnAbsentFactionAndForBadResourcesAndAmounts() {
        SimHarness h = match(Mode.LOCKED_TEAMS, false);
        int resources = state(h).treasury().resources();
        FactionSlot gaia = new FactionSlot(state(h).gaia());
        refused(h, P0, new Tribute(F0, F0, 0, 10), RejectReason.INVALID_ARGUMENT);
        refused(h, P0, new Tribute(F0, gaia, 0, 10), RejectReason.INVALID_ARGUMENT);
        refused(h, P0, new Tribute(F0, new FactionSlot(9), 0, 10), RejectReason.INVALID_ARGUMENT);
        refused(h, PlayerSlot.ADMIN, new Tribute(gaia, F0, 0, 10), RejectReason.INVALID_ARGUMENT);
        refused(h, P0, new Tribute(F0, F1, resources, 10), RejectReason.INVALID_ARGUMENT);
        refused(h, P0, new Tribute(F0, F1, -1, 10), RejectReason.INVALID_ARGUMENT);
        refused(h, P0, new Tribute(F0, F1, 0, 0), RejectReason.INVALID_ARGUMENT);
        refused(h, P0, new Tribute(F0, F1, 0, -5), RejectReason.INVALID_ARGUMENT);
        refused(h, P0, new Tribute(F0, F1, 0, Tribute.MAX_AMOUNT + 1), RejectReason.INVALID_ARGUMENT);
    }

    @Test
    void itIsRefusedWhenShortOfStockNamingTheMissingAmountAndByAStranger() {
        SimHarness h = match(Mode.LOCKED_TEAMS, false);
        Treasury t = state(h).treasury();
        long[] before = t.save();
        CommandResult r = run(h, P0, new Tribute(F0, F1, 2, 1_001));
        assertThat(r.outcome()).isEqualTo(CommandOutcome.REJECTED);
        assertThat(r.firstReason()).isEqualTo(RejectReason.NOT_ENOUGH_RESOURCES);
        assertThat(r.missing().get(2)).isEqualTo(Amount.of(1));
        assertThat(t.save()).isEqualTo(before);
        refused(h, P1, new Tribute(F0, F1, 0, 10), RejectReason.NOT_OWNER);
        assertThat(run(h, PlayerSlot.ADMIN, new Tribute(F0, F1, 0, 10)).outcome())
                .as("an administrator may give on a faction's behalf")
                .isEqualTo(CommandOutcome.ACCEPTED);
    }

    @Test
    void itIsRefusedToADefeatedFactionAndOnceTheMatchHasEnded() {
        SimHarness h = SimHarness.builder()
                .size(96, 96)
                .yBand(0, 31, 1)
                .factions(3)
                .rules(MatchRules.DEFAULTS.withPlay(new PlayRules(Victory.CONQUEST, false, false, false)))
                .build();
        h.publishAll(VoxelFixtures.flat(96, 96, 32, 1));
        h.schedule(
                1, new DiplomacySetup(DiplomacyState.identity(3).openRelations().snapshot()));
        for (int f = 0; f < 3; f++) {
            h.submit(
                    PlayerSlot.ADMIN,
                    new SpawnBuilding(CENTRE, new FactionSlot(f), 4 + (f % 2) * 56, 4 + (f / 2) * 56, 0));
            h.submit(PlayerSlot.ADMIN, new Grant(new FactionSlot(f), "food", 1_000));
        }
        h.runTicks(20);
        for (int f = 0; f < 3; f++) {
            h.spawn(
                    new FactionSlot(f),
                    new dev.strategos.core.shared.Vec2d(18 + (f % 2) * 56, 18 + (f / 2) * 56),
                    1,
                    0);
        }
        h.runTicks(20);
        assertThat(h.events(MatchEnded.class)).isEmpty();
        run(h, P0, new SetRelation(F0, F1, SetRelation.NEUTRAL));
        run(h, P1, new SetRelation(F1, F0, SetRelation.NEUTRAL));
        eliminate(h, 2);
        assertThat(state(h).outcome().defeated(2)).isTrue();
        assertThat(state(h).outcome().ended()).isFalse();
        refused(h, P0, new Tribute(F0, F2, 0, 10), RejectReason.INVALID_ARGUMENT);
        refused(h, new PlayerSlot(2), new Tribute(F2, F0, 0, 10), RejectReason.INVALID_ARGUMENT);
        assertThat(run(h, P0, new Tribute(F0, F1, 0, 10)).outcome()).isEqualTo(CommandOutcome.ACCEPTED);
        eliminate(h, 1);
        assertThat(state(h).outcome().ended()).isTrue();
        refused(h, P0, new Tribute(F0, F1, 0, 10), RejectReason.NOT_PERMITTED);
    }

    private static void eliminate(SimHarness h, int faction) {
        MatchState s = state(h);
        for (int building : s.buildings().handles()) {
            if (s.buildings().faction(building) == faction) {
                s.queueDamage(Damage.lethal(building, Handle.NONE));
            }
        }
        for (int i = 0; i < s.entities().highWater(); i++) {
            if (s.entities().aliveAt(i) && s.identity().faction(i) == faction) {
                s.queueDamage(Damage.lethal(s.entities().handleAt(i), Handle.NONE));
            }
        }
        h.runTicks(20);
    }

    @Test
    void theTreasurysTributeBlocksBalanceSaveAndHashOnlyOnceTheyHaveBeenUsed() {
        Treasury plain = new Treasury(2, 4);
        plain.grant(0, 3, 5_000);
        long before = plain.mix(77L);
        assertThat(plain.save()).hasSize(2 * 4 * 5);

        Treasury t = new Treasury(2, 4);
        t.grant(0, 3, 5_000);
        assertThat(t.tribute(0, 1, 3, 1_500)).isTrue();
        assertThat(t.stock(0, 3)).isEqualTo(3_500);
        assertThat(t.stock(1, 3)).isEqualTo(1_500);
        assertThat(t.tributeSent(0, 3)).isEqualTo(1_500);
        assertThat(t.tributeReceived(1, 3)).isEqualTo(1_500);
        assertThat(t.broken()).isNull();
        assertThat(t.empty()).isFalse();
        assertThat(t.mix(77L)).isNotEqualTo(before);
        assertThat(t.save()).as("every block before it comes with it").hasSize(2 * 4 * 12);
        Treasury back = new Treasury(2, 4);
        back.restore(t.save());
        assertThat(back.tributeSent(0, 3)).isEqualTo(1_500);
        assertThat(back.tributeReceived(1, 3)).isEqualTo(1_500);
        assertThat(back.mix(77L)).isEqualTo(t.mix(77L));
        assertThat(back.save()).isEqualTo(t.save());
        assertThat(back.view(1).tributeReceived().get(3)).isEqualTo(1_500);
        assertThat(back.view(0).tributeSent().get(3)).isEqualTo(1_500);

        assertThat(t.tribute(0, 1, 3, 3_501)).as("short of stock").isFalse();
        assertThat(t.tribute(0, 0, 3, 1)).as("to oneself").isFalse();
        assertThat(t.stock(0, 3)).isEqualTo(3_500);

        Treasury zero = new Treasury(1, 1);
        zero.grant(0, 0, 0);
        assertThat(zero.save()).hasSize(5);
    }

    @Test
    void aTreasuryWithoutTributeKeepsItsLegacyHashAndForm() {
        Treasury t = new Treasury(2, 3);
        t.grant(0, 0, 9_000);
        t.grant(1, 2, 4_000);
        t.gather(0, 1, 700);
        assertThat(t.barter(0, 0, 3_000, 2, 2_700)).isTrue();
        assertThat(t.save()).as("no tribute block").hasSize(2 * 3 * 10);
        long expected = 123L;
        long[] saved = t.save();
        int cells = 6;
        for (int k = 0; k < cells; k++) { // the five basic counters, cell by cell, as before M14 T18
            for (int c = 0; c < 5; c++) expected = Hasher.mix(expected, saved[k * 5 + c]);
        }
        // looted, sited and traded were never used: not hashed
        for (int k = 0; k < cells; k++) {
            expected = Hasher.mix(expected, saved[cells * 8 + k]);
            expected = Hasher.mix(expected, saved[cells * 9 + k]);
        }
        assertThat(t.mix(123L)).isEqualTo(expected);
        Treasury back = new Treasury(2, 3);
        back.restore(saved);
        assertThat(back.save()).isEqualTo(saved);
        assertThat(back.mix(123L)).isEqualTo(expected);
    }

    @Test
    void aBrokenTreasuryNamesTheTributeTermsOnlyWhenTheyAreNotZero() {
        Treasury t = new Treasury(1, 1);
        long[] saved = new long[12];
        saved[0] = 9; // stock with nothing behind it, and a tribute sent of 4
        saved[10] = 4;
        t.restore(saved);
        assertThat(t.broken())
                .isEqualTo(
                        "faction 0 resource 0: granted 0 + gathered 0 + refunded 0 + looted 0 + sited 0 != stock 9 + spent 0 + tribute sent 4");
        saved[10] = 0;
        saved[11] = 3;
        t.restore(saved);
        assertThat(t.broken())
                .isEqualTo(
                        "faction 0 resource 0: granted 0 + gathered 0 + refunded 0 + looted 0 + sited 0 + tribute received 3 != stock 9 + spent 0");
    }

    @Test
    void aSavedTreasuryOfTwelveBlocksIsAKnownFormAndElevenIsNot() {
        Treasury t = new Treasury(2, 2);
        t.restore(new long[4 * 12]);
        assertThat(Treasury.savedBlocks(4 * 12, 4)).isEqualTo(12);
        assertThat(Treasury.savedBlocks(4 * 11, 4)).isEqualTo(-1);
        assertThat(Treasury.savedBlocks(4 * 13, 4)).isEqualTo(-1);
    }
}
