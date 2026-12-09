package dev.strategos.core.sim;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.Attack;
import dev.strategos.core.protocol.AttackSpread;
import dev.strategos.core.protocol.CancelTrain;
import dev.strategos.core.protocol.Command;
import dev.strategos.core.protocol.CommandOutcome;
import dev.strategos.core.protocol.Grant;
import dev.strategos.core.protocol.Move;
import dev.strategos.core.protocol.PlaceBuilding;
import dev.strategos.core.protocol.QueueMode;
import dev.strategos.core.protocol.RejectReason;
import dev.strategos.core.protocol.SpawnBuilding;
import dev.strategos.core.protocol.SpawnUnits;
import dev.strategos.core.protocol.Train;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.shared.Victory;
import dev.strategos.core.sim.diplomacy.DiplomacyState;
import dev.strategos.core.testkit.SimHarness;
import dev.strategos.core.testkit.VoxelFixtures;
import java.util.List;
import java.util.Objects;
import org.junit.jupiter.api.Test;

/** T8.1: an issuer is a player, assets/costs/fog belong to factions, and grants are checked at application. */
class CoopCommandAuthorityTest {
    private static final PlayerSlot P0 = new PlayerSlot(0);
    private static final PlayerSlot P1 = new PlayerSlot(1);
    private static final PlayerSlot P2 = new PlayerSlot(2);
    private static final PlayerSlot P3 = new PlayerSlot(3);
    private static final FactionSlot F0 = new FactionSlot(0);
    private static final FactionSlot F1 = new FactionSlot(1);
    private static final FactionSlot F2 = new FactionSlot(2);
    private static final TemplateId CENTRE = new TemplateId("strategos:building/civic_centre");
    private static final TemplateId HOUSE = new TemplateId("strategos:building/house");

    private record Scene(SimHarness h, MatchState state, int own, int enemy, int centre) {
        CommandResult command(PlayerSlot issuer, Command command) {
            h.submit(issuer, command);
            h.step();
            return h.results().getLast();
        }
    }

    private static Scene scene(boolean grant, boolean reveal) {
        int size = reveal ? 96 : 256;
        int far = reveal ? 60 : 200;
        SimHarness h = SimHarness.builder()
                .size(size, size)
                .yBand(0, 31, 1)
                .factions(3)
                .rules(MatchRules.DEFAULTS.withPlay(new PlayRules(Victory.NONE, reveal, reveal, false)))
                .build();
        h.publishAll(VoxelFixtures.flat(size, size, 32, 1));
        DiplomacyState authority = DiplomacyState.identity(3)
                .withTeam(F1, 0)
                .bind(P1, F0)
                .bind(P2, F1)
                .bind(P3, F2)
                .lockTeams();
        if (grant) authority = authority.grant(P0, P2);
        h.schedule(1, new DiplomacySetup(authority.snapshot()));
        for (int f = 0; f < 3; f++) {
            FactionSlot faction = new FactionSlot(f);
            h.submit(PlayerSlot.ADMIN, new SpawnBuilding(CENTRE, faction, f == 0 ? 4 : far, f == 1 ? far : 4, 0));
            h.submit(PlayerSlot.ADMIN, new Grant(faction, "food", 1_000));
            h.submit(PlayerSlot.ADMIN, new Grant(faction, "wood", 1_000));
        }
        h.runTicks(2);
        int own = h.spawn(F0, new Vec2d(18.5, 8.5), 1, 0)[0];
        h.spawn(F1, new Vec2d(far + 18.5, far + 18.5), 1, 0);
        int enemy = h.spawn(F2, reveal ? new Vec2d(far + 18.5, 18.5) : new Vec2d(24.5, 8.5), 1, 0)[0];
        MatchState state = KernelAccess.state(h.core());
        int centre = -1;
        for (int building : state.buildings().handles())
            if (state.buildings().faction(building) == 0) centre = building;
        assertThat(centre).isNotEqualTo(-1);
        return new Scene(h, state, own, enemy, centre);
    }

    private static Move move(int handle, double x) {
        return Move.replace(UnitSet.of(handle), new Vec2d(x, 18.5));
    }

    @Test
    void bothCoopAndASeatBeyondFactionCountCommandTheirPrimaryUnits() {
        Scene s = scene(false, true);
        assertThat(s.command(P0, move(s.own(), 28.5)).outcome()).isEqualTo(CommandOutcome.ACCEPTED);
        assertThat(s.command(P1, move(s.own(), 30.5)).outcome()).isEqualTo(CommandOutcome.ACCEPTED);
        assertThat(s.command(P3, move(s.enemy(), 72.5)).outcome()).isEqualTo(CommandOutcome.ACCEPTED);
        assertThat(s.state().identity().faction(Handle.index(s.own()))).isZero();
    }

    @Test
    void aGrantedAllyCanCommandButAnotherVisibleFactionCannot() {
        Scene s = scene(true, true);
        assertThat(s.command(P2, move(s.own(), 30.5)).outcome()).isEqualTo(CommandOutcome.ACCEPTED);
        assertThat(s.command(P3, move(s.own(), 32.5)).firstReason()).isEqualTo(RejectReason.NOT_OWNER);
    }

    @Test
    void queuedCommandCannotRetainAuthorityRevokedBeforeApplication() {
        Scene s = scene(true, true);
        assertThat(s.command(P2, move(s.own(), 28.5)).outcome()).isEqualTo(CommandOutcome.ACCEPTED);
        s.h().submit(P2, move(s.own(), 40.5));
        MatchStateIo.restoreDiplomacy(s.state(), s.state().diplomacy().revoke(P0, P2));
        s.h().step();
        assertThat(s.h().results().getLast().firstReason()).isEqualTo(RejectReason.NOT_OWNER);
    }

    @Test
    void alliedSightIsIndependentOfGrantsAndHiddenEnemiesMatchMissing() {
        Scene s = scene(true, false);
        var vision = Objects.requireNonNull(s.state().visionSystem());
        assertThat(vision.visibility(1).isVisible(s.own())).isTrue();
        MatchStateIo.restoreDiplomacy(s.state(), s.state().diplomacy().revoke(P0, P2));
        s.h().step();
        assertThat(vision.visibility(1).isVisible(s.own())).isTrue();
        assertThat(s.command(P2, move(s.own(), 30.5)).firstReason()).isEqualTo(RejectReason.NOT_OWNER);
        int hiddenEnemy = s.h().spawn(F2, new Vec2d(80.5, 180.5), 1, 0)[0];
        assertThat(vision.visibility(1).isVisible(hiddenEnemy)).isFalse();
        RejectReason hidden = s.command(P2, move(hiddenEnemy, 30.5)).firstReason();
        RejectReason missing = s.command(P2, move(Handle.of(1_000, 1), 30.5)).firstReason();
        assertThat(hidden).isEqualTo(RejectReason.UNKNOWN_TARGET).isEqualTo(missing);
    }

    @Test
    void twoControllersPayTheAssetOwnerExactlyOncePerTrainingCommand() {
        Scene s = scene(false, true);
        long food = s.state().treasury().stock(0, 0);
        long other = s.state().treasury().stock(1, 0);
        s.h().submit(P0, new Train(s.centre(), TemplateSet.WORKER));
        s.h().submit(P1, new Train(s.centre(), TemplateSet.WORKER));
        var commands = s.h().step().events().stream()
                .filter(CommandResult.class::isInstance)
                .map(CommandResult.class::cast)
                .toList();
        assertThat(commands).hasSize(2).allSatisfy(c -> assertThat(c.outcome()).isEqualTo(CommandOutcome.ACCEPTED));
        assertThat(s.state().buildings().queues().queueSize(s.centre())).isEqualTo(2);
        assertThat(s.state().treasury().stock(0, 0)).isEqualTo(food - 120_000);
        assertThat(s.state().treasury().stock(1, 0)).isEqualTo(other);
    }

    @Test
    void grantedTrainingAndCoopCancellationChargeAndRefundTheOwnerNotTheIssuer() {
        Scene s = scene(true, true);
        long food = s.state().treasury().stock(0, 0);
        long other = s.state().treasury().stock(1, 0);
        assertThat(s.command(P2, new Train(s.centre(), TemplateSet.WORKER)).outcome())
                .isEqualTo(CommandOutcome.ACCEPTED);
        assertThat(s.state().treasury().stock(0, 0)).isEqualTo(food - 60_000);
        assertThat(s.state().treasury().stock(1, 0)).isEqualTo(other);
        assertThat(s.command(P1, new CancelTrain(s.centre(), 0)).outcome()).isEqualTo(CommandOutcome.ACCEPTED);
        assertThat(s.state().treasury().stock(0, 0)).isEqualTo(food);
        assertThat(s.state().treasury().stock(1, 0)).isEqualTo(other);
    }

    @Test
    void placementCreatesAndChargesThePrimaryFactionOfAHighNumberedSeat() {
        Scene s = scene(false, true);
        long wood0 = s.state().treasury().stock(0, 1);
        long wood1 = s.state().treasury().stock(1, 1);
        long wood2 = s.state().treasury().stock(2, 1);
        // in faction 2's own land, nearer its centre than faction 1's (TERR-02)
        assertThat(s.command(P3, new PlaceBuilding(HOUSE, 60, 24, 0, UnitSet.of(), QueueMode.REPLACE))
                        .outcome())
                .isEqualTo(CommandOutcome.ACCEPTED);
        int houses = 0;
        for (int building : s.state().buildings().handles()) {
            if (s.state()
                    .templates()
                    .byIndex(s.state().buildings().template(building))
                    .id()
                    .equals(HOUSE)) {
                assertThat(s.state().buildings().faction(building)).isEqualTo(2);
                houses++;
            }
        }
        assertThat(houses).isEqualTo(1);
        assertThat(s.state().treasury().stock(2, 1)).isLessThan(wood2);
        assertThat(s.state().treasury().stock(0, 1)).isEqualTo(wood0);
        assertThat(s.state().treasury().stock(1, 1)).isEqualTo(wood1);
    }

    @Test
    void computerCommandsUseTheBoundControllerInsteadOfTheFactionNumber() throws Exception {
        Scene s = scene(false, true);
        long humanFood = s.state().treasury().stock(0, 0);
        long computerFood = s.state().treasury().stock(1, 0);
        int mark = s.h().results().size();
        String script = java.nio.file.Files.readString(
                java.nio.file.Path.of("../mod/src/main/resources/data/strategos/strategos/ai/first_loop.json"));
        s.h().submit(PlayerSlot.ADMIN, new dev.strategos.core.protocol.SetAi(F1, "first_loop", script));
        s.h().runTicks(40);
        var commands = s.h().results().subList(mark, s.h().results().size()).stream()
                .filter(c -> !c.issuer().isAdmin())
                .toList();
        assertThat(commands).isNotEmpty().allSatisfy(c -> {
            assertThat(c.issuer()).isEqualTo(P2);
            assertThat(c.outcome()).isEqualTo(CommandOutcome.ACCEPTED);
        });
        assertThat(s.state().treasury().stock(1, 0)).isLessThan(computerFood);
        assertThat(s.state().treasury().stock(0, 0)).isEqualTo(humanFood);
    }

    @Test
    void visibleAlliedBuildingRequiresGrantWhileMissingBuildingStaysUnknown() {
        Scene s = scene(true, false);
        assertThat(s.command(P2, new Train(s.centre(), TemplateSet.WORKER)).outcome())
                .isEqualTo(CommandOutcome.ACCEPTED);
        MatchStateIo.restoreDiplomacy(s.state(), s.state().diplomacy().revoke(P0, P2));
        assertThat(s.command(P2, new Train(s.centre(), TemplateSet.WORKER)).firstReason())
                .isEqualTo(RejectReason.NOT_OWNER);
        assertThat(s.command(P2, new Train(Integer.MAX_VALUE, TemplateSet.WORKER))
                        .firstReason())
                .isEqualTo(RejectReason.UNKNOWN_TARGET);
        assertThat(s.command(P1, new Train(s.centre(), TemplateSet.WORKER)).outcome())
                .isEqualTo(CommandOutcome.ACCEPTED);
    }

    @Test
    void coopAttackUsesPrimaryFogForBothUnitAndBuildingTargets() {
        Scene s = scene(false, false);
        int hiddenUnit = s.h().spawn(F2, new Vec2d(80.5, 180.5), 1, 0)[0];
        assertThat(Objects.requireNonNull(s.state().visionSystem())
                        .visibility(0)
                        .isVisible(hiddenUnit))
                .isFalse();
        assertThat(s.command(P1, dev.strategos.core.protocol.Attack.replace(UnitSet.of(s.own()), hiddenUnit))
                        .firstReason())
                .isEqualTo(RejectReason.UNKNOWN_TARGET);
        int hiddenBuilding = -1;
        for (int building : s.state().buildings().handles()) {
            if (s.state().buildings().faction(building) == 2) hiddenBuilding = building;
        }
        assertThat(s.command(P1, dev.strategos.core.protocol.Attack.replace(UnitSet.of(s.own()), hiddenBuilding))
                        .firstReason())
                .isEqualTo(RejectReason.UNKNOWN_TARGET);
        assertThat(s.command(P1, dev.strategos.core.protocol.Attack.replace(UnitSet.of(s.own()), Handle.of(1000, 1)))
                        .firstReason())
                .isEqualTo(RejectReason.UNKNOWN_TARGET);
    }

    @Test
    void attackSpreadRejectsHiddenEnemiesLikeMissingButVisibleAlliesAsInvalid() {
        Scene s = scene(false, false);
        int hiddenEnemy = s.h().spawn(F2, new Vec2d(80.5, 180.5), 1, 0)[0];
        int visibleAlly = s.h().spawn(F1, new Vec2d(190.5, 190.5), 1, 0)[0];
        UnitSet attackers = UnitSet.of(s.own());
        var visibility = Objects.requireNonNull(s.state().visionSystem()).visibility(0);
        assertThat(visibility.isVisible(hiddenEnemy)).isFalse();
        assertThat(visibility.isVisible(visibleAlly)).isTrue();
        assertThat(s.command(P1, new AttackSpread(attackers, visibleAlly, QueueMode.REPLACE))
                        .firstReason())
                .isEqualTo(RejectReason.INVALID_ARGUMENT);
        for (int target : new int[] {hiddenEnemy, Handle.of(1000, 1)}) {
            CommandResult rejected = s.command(P1, new AttackSpread(attackers, target, QueueMode.REPLACE));
            assertThat(rejected.outcome()).isEqualTo(CommandOutcome.REJECTED);
            assertThat(rejected.firstReason()).isEqualTo(RejectReason.UNKNOWN_TARGET);
        }
    }

    @Test
    void spreadAssignsBothAttackersToTheVisibleTargetWhenItsNeighborIsHidden() {
        Scene s = scene(false, false);
        s.h().submit(PlayerSlot.ADMIN, new SpawnUnits(TemplateSet.INFANTRY, F0, new Vec2d(15.5, 12.5), 2, 2));
        int[] attackers = s.h().step().events().stream()
                .filter(UnitCreated.class::isInstance)
                .map(UnitCreated.class::cast)
                .mapToInt(UnitCreated::handle)
                .toArray();
        assertThat(attackers).hasSize(2);
        for (int attacker : attackers) {
            assertThat(s.state().stats().canAttack(Handle.index(attacker))).isTrue();
        }
        int hiddenNeighbor = s.h().spawn(F2, new Vec2d(28.5, 8.5), 1, 0)[0];
        int target = s.enemy();
        int targetIndex = Handle.index(target);
        int neighborIndex = Handle.index(hiddenNeighbor);
        double separation = Math.hypot(
                s.state().motion().x(targetIndex) - s.state().motion().x(neighborIndex),
                s.state().motion().z(targetIndex) - s.state().motion().z(neighborIndex));
        assertThat(separation).isLessThan(s.state().stats().vision(targetIndex));
        var visibility = Objects.requireNonNull(s.state().visionSystem()).visibility(0);
        // Fix the command-phase view independently of the flat test map's sight radius.
        visibility.restoreHysteresis(List.of((long) Handle.index(target), s.h().tick()));
        assertThat(visibility.isVisible(target)).isTrue();
        assertThat(visibility.isVisible(hiddenNeighbor)).isFalse();
        CommandResult result = s.command(P1, new AttackSpread(UnitSet.of(attackers), target, QueueMode.REPLACE));
        assertThat(result.outcome())
                .as("first refusal: %s", result.firstReason())
                .isEqualTo(CommandOutcome.ACCEPTED);
        for (int attacker : attackers) {
            assertThat(s.state().orders().target(Handle.index(attacker))).isEqualTo(target);
        }
    }

    @Test
    void attacksOnVisibleAlliedUnitsAndBuildingsAreRejectedBeforeWeaponChecks() {
        Scene s = scene(false, true);
        int ally = s.h().spawn(F1, new Vec2d(40.5, 40.5), 1, 0)[0];
        int building = -1;
        for (int handle : s.state().buildings().handles()) {
            if (s.state().buildings().faction(handle) == F1.value()) building = handle;
        }
        assertThat(building).isNotEqualTo(-1);
        for (int target : new int[] {ally, building}) {
            assertThat(s.command(P1, Attack.replace(UnitSet.of(s.own()), target))
                            .firstReason())
                    .isEqualTo(RejectReason.INVALID_ARGUMENT);
        }
    }

    @Test
    void unboundSeatsHaveNoNumericFallbackOrPlacementAuthority() {
        Scene s = scene(false, true);
        PlayerSlot absent = new PlayerSlot(4);
        assertThat(s.command(absent, move(s.own(), 30.5)).firstReason()).isEqualTo(RejectReason.UNKNOWN_TARGET);
        assertThat(s.command(absent, new PlaceBuilding(HOUSE, 60, 40, 0, UnitSet.of(), QueueMode.REPLACE))
                        .firstReason())
                .isEqualTo(RejectReason.NOT_PERMITTED);
    }

    @Test
    void aGrantCannotResignItsOwnerButACoopPrimaryPassesTheAuthorityGate() {
        Scene s = scene(true, true);
        assertThat(s.command(P2, new dev.strategos.core.protocol.Resign(F0)).firstReason())
                .isEqualTo(RejectReason.NOT_PERMITTED);
        assertThat(s.command(P1, new dev.strategos.core.protocol.Resign(F0)).firstReason())
                .isEqualTo(RejectReason.UNSUPPORTED); // this scene disables victory, after authority is checked
    }

    @Test
    void foreignControlRefusalCannotExposeTheOwnersTreasuryThroughMissingAmounts() {
        Scene s = scene(true, true);
        long[] drain = new long[s.state().treasury().resources()];
        drain[0] = s.state().treasury().stock(0, 0);
        s.state().treasury().pay(0, drain);
        long ally = s.state().treasury().stock(1, 0);
        var foreign = s.command(P2, new Train(s.centre(), TemplateSet.WORKER));
        assertThat(foreign.firstReason()).isEqualTo(RejectReason.NOT_ENOUGH_RESOURCES);
        assertThat(foreign.missing()).isEmpty();
        var primary = s.command(P1, new Train(s.centre(), TemplateSet.WORKER));
        assertThat(primary.firstReason()).isEqualTo(RejectReason.NOT_ENOUGH_RESOURCES);
        assertThat(primary.missing()).isNotEmpty();
        assertThat(primary.missing().getFirst()).isEqualTo(60_000);
        assertThat(s.state().treasury().stock(0, 0)).isZero();
        assertThat(s.state().treasury().stock(1, 0)).isEqualTo(ally);
        assertThat(s.state().buildings().queues().queueSize(s.centre())).isZero();
    }
}
