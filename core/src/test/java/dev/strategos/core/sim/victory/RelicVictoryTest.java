package dev.strategos.core.sim.victory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.google.gson.JsonObject;
import com.mojang.serialization.Dynamic;
import com.mojang.serialization.JsonOps;
import dev.strategos.core.content.MapObject;
import dev.strategos.core.content.MapPopulation;
import dev.strategos.core.content.StartSlot;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.CommandKinds;
import dev.strategos.core.protocol.DeleteUnits;
import dev.strategos.core.protocol.Garrison;
import dev.strategos.core.protocol.PickUp;
import dev.strategos.core.protocol.PlaceBuilding;
import dev.strategos.core.protocol.QueueMode;
import dev.strategos.core.protocol.RejectReason;
import dev.strategos.core.protocol.Resign;
import dev.strategos.core.protocol.RuleChange;
import dev.strategos.core.protocol.SpawnBuilding;
import dev.strategos.core.protocol.SpawnRelics;
import dev.strategos.core.protocol.SpawnUnits;
import dev.strategos.core.protocol.Ungarrison;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.protocol.WireCodec;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.shared.Victory;
import dev.strategos.core.shared.Victory.Flag;
import dev.strategos.core.sim.CountdownCancelled;
import dev.strategos.core.sim.CountdownStarted;
import dev.strategos.core.sim.KernelAccess;
import dev.strategos.core.sim.MatchEnded;
import dev.strategos.core.sim.MatchRules;
import dev.strategos.core.sim.MatchState;
import dev.strategos.core.sim.OrderFinished;
import dev.strategos.core.sim.PlayRules;
import dev.strategos.core.sim.Stuck;
import dev.strategos.core.sim.UnitCreated;
import dev.strategos.core.sim.build.BuildingLife;
import dev.strategos.core.sim.order.OrderKind;
import dev.strategos.core.sim.persist.MatchSnapshotCodec;
import dev.strategos.core.sim.persist.Migrations;
import dev.strategos.core.testkit.SimHarness;
import dev.strategos.core.testkit.VoxelFixtures;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * MATCH-10 relics (M14 T12): placement from a seed and from authored cells, the PICK_UP order (infantry only, one relic
 * to a unit), the relic's life with its carrier and its building (death, garrison, capture, destruction), the hold
 * countdown (start, cancel, win at its end tick) and save and restore in the middle of it all.
 */
class RelicVictoryTest {
    private static final TemplateId CENTRE = new TemplateId("strategos:building/civic_centre");
    private static final TemplateId WONDER = new TemplateId("strategos:building/wonder");
    private static final TemplateId HOUSE = new TemplateId("strategos:building/house");
    private static final long TINY_SEED = 5L;
    private static final long PLATEAU_SEED = 9L;
    private static final FactionSlot F0 = new FactionSlot(0);
    private static final FactionSlot F1 = new FactionSlot(1);
    private static final PlayerSlot P0 = new PlayerSlot(0);
    private static final VictoryRules SHORT_HOLD = new VictoryRules(30, 30, 5);

    private static SimHarness match(int factions, Victory victory, long seed, List<StartSlot> starts) {
        SimHarness h = SimHarness.builder()
                .size(128, 128)
                .yBand(0, 31, 1)
                .seed(seed)
                .starts(starts)
                .factions(factions)
                .rules(MatchRules.DEFAULTS.withPlay(
                        new PlayRules(victory, false, true, false, false, false, SHORT_HOLD)))
                .build();
        h.publishAll(VoxelFixtures.flat(128, 128, 32, 1));
        return h;
    }

    private static SimHarness match(Victory victory) {
        return match(2, victory, 7L, List.of());
    }

    private static MatchState state(SimHarness h) {
        return KernelAccess.state(h.core());
    }

    private static int building(SimHarness h, FactionSlot faction, int x, int z) {
        h.submit(PlayerSlot.ADMIN, new SpawnBuilding(CENTRE, faction, x, z, 0));
        h.step();
        int[] handles = state(h).buildings().handles();
        return handles[handles.length - 1];
    }

    private static int unit(SimHarness h, TemplateId template, FactionSlot faction, double x, double z) {
        h.submit(PlayerSlot.ADMIN, new SpawnUnits(template, faction, new Vec2d(x, z), 1, 0));
        return h.step().events().stream()
                .filter(UnitCreated.class::isInstance)
                .mapToInt(e -> ((UnitCreated) e).handle())
                .findFirst()
                .orElseThrow();
    }

    private static void relics(SimHarness h, int... cells) {
        List<SpawnRelics.Cell> list = new ArrayList<>();
        for (int k = 0; k < cells.length; k += 2) {
            list.add(new SpawnRelics.Cell(cells[k], cells[k + 1]));
        }
        h.submit(PlayerSlot.ADMIN, new SpawnRelics(list, 0));
        h.step();
    }

    private static RelicStore store(SimHarness h) {
        return state(h).play().relics();
    }

    private static RejectReason send(SimHarness h, PlayerSlot who, dev.strategos.core.protocol.Command command) {
        h.submit(who, command);
        h.step();
        return h.results().getLast().firstReason();
    }

    private static int idOf(SimHarness h, int handle) {
        return store(h).carriedBy(handle);
    }

    /** Walks unit {@code handle} to relic {@code id} and takes it; the relic is carried when this returns. */
    private static void carry(SimHarness h, int handle, int id) {
        assertThat(send(h, P0, PickUp.replace(UnitSet.of(handle), id))).isNull();
        assertThat(h.runUntil(() -> idOf(h, handle) == id, 400)).as("picked up").isTrue();
    }

    @Test
    void seededPlacementIsDeterministicSpreadAwayFromStartsAndAuthoredCellsGoFirst() {
        List<StartSlot> starts = List.of(new StartSlot(12, 1, 12, 0f), new StartSlot(110, 1, 110, 0f));
        SimHarness a = match(2, Victory.RELICS, 42L, starts);
        SimHarness b = match(2, Victory.RELICS, 42L, starts);
        SimHarness other = match(2, Victory.RELICS, 43L, starts);
        for (SimHarness h : List.of(a, b, other)) {
            h.submit(PlayerSlot.ADMIN, new SpawnRelics(List.of(), 5));
            h.step();
        }
        assertThat(store(a).count()).isEqualTo(5);
        assertThat(store(a).save()).as("the same seed, the same relics").isEqualTo(store(b).save());
        assertThat(store(a).save()).as("another seed").isNotEqualTo(store(other).save());
        assertThat(a.stateHash()).isEqualTo(b.stateHash());
        for (int id = 0; id < 5; id++) {
            RelicStore r = store(a);
            assertThat(r.kind(id)).isEqualTo(RelicStore.GROUND);
            assertThat(r.a(id)).isBetween(RelicPlacement.MARGIN, 127 - RelicPlacement.MARGIN);
            assertThat(r.c(id)).isBetween(RelicPlacement.MARGIN, 127 - RelicPlacement.MARGIN);
            for (StartSlot s : starts) {
                assertThat(Math.max(Math.abs(s.x() - r.a(id)), Math.abs(s.z() - r.c(id))))
                        .as("relic %d from a start", id)
                        .isGreaterThanOrEqualTo(RelicPlacement.START_CLEAR);
            }
            for (int k = id + 1; k < 5; k++) {
                assertThat(Math.max(Math.abs(r.a(id) - r.a(k)), Math.abs(r.c(id) - r.c(k))))
                        .as("relics %d and %d", id, k)
                        .isGreaterThanOrEqualTo(RelicPlacement.SPREAD);
            }
        }

        SimHarness authored = match(Victory.RELICS);
        building(authored, F0, 60, 60);
        authored.submit(
                PlayerSlot.ADMIN,
                new SpawnRelics(
                        List.of(
                                new SpawnRelics.Cell(20, 20),
                                new SpawnRelics.Cell(61, 61),
                                new SpawnRelics.Cell(500, 500)),
                        1));
        authored.step();
        RelicStore r = store(authored);
        assertThat(r.count())
                .as("the one under the centre and the one off the map are skipped")
                .isEqualTo(2);
        assertThat(r.a(0)).isEqualTo(20);
        assertThat(r.c(0)).isEqualTo(20);

        assertThat(send(authored, PlayerSlot.ADMIN, new SpawnRelics(List.of(), 1)))
                .as("a start is done once")
                .isEqualTo(RejectReason.LIMIT);
        SimHarness plain = match(Victory.RELICS);
        assertThat(send(plain, P0, new SpawnRelics(List.of(), 1))).isEqualTo(RejectReason.NOT_PERMITTED);
        assertThat(send(plain, PlayerSlot.ADMIN, new SpawnRelics(List.of(), 0)))
                .isEqualTo(RejectReason.INVALID_ARGUMENT);
    }

    @Test
    void onlyInfantryPickUpARelicAndOnlyOneEach() {
        SimHarness h = match(Victory.RELICS);
        relics(h, 30, 30, 30, 40, 60, 60);
        int worker = unit(h, TemplateSet.WORKER, F0, 24.5, 30.5);
        int soldier = unit(h, TemplateSet.INFANTRY, F0, 24.5, 34.5);
        int enemy = unit(h, TemplateSet.INFANTRY, F1, 24.5, 38.5);

        assertThat(send(h, P0, PickUp.replace(UnitSet.of(worker), 0))).isEqualTo(RejectReason.UNSUPPORTED);
        assertThat(send(h, P0, PickUp.replace(UnitSet.of(enemy), 0))).isEqualTo(RejectReason.NOT_OWNER);
        assertThat(send(h, P0, PickUp.replace(UnitSet.of(soldier), 9))).isEqualTo(RejectReason.UNKNOWN_TARGET);
        assertThat(state(h).orders().size(Handle.index(worker))).isZero();

        carry(h, soldier, 0);
        assertThat(store(h).kind(0)).isEqualTo(RelicStore.CARRIED);
        assertThat(store(h).a(0)).isEqualTo(soldier);
        assertThat(send(h, P0, PickUp.replace(UnitSet.of(soldier), 1)))
                .as("it already carries one")
                .isEqualTo(RejectReason.INVALID_ARGUMENT);
        int second = unit(h, TemplateSet.INFANTRY, F0, 28.5, 34.5);
        assertThat(send(h, P0, PickUp.replace(UnitSet.of(second), 0)))
                .as("a carried relic is no target")
                .isEqualTo(RejectReason.UNKNOWN_TARGET);

        // Two units sent for the same relic: the nearer takes it, the other's order fails.
        int near = unit(h, TemplateSet.INFANTRY, F0, 56.5, 60.5);
        int far = unit(h, TemplateSet.INFANTRY, F0, 20.5, 90.5);
        List<OrderFinished> finished = new ArrayList<>();
        state(h).bus().subscribe(OrderFinished.class, finished::add);
        h.submit(P0, PickUp.replace(UnitSet.of(near, far), 2));
        h.step();
        assertThat(h.runUntil(() -> state(h).orders().size(Handle.index(far)) == 0, 600))
                .isTrue();
        assertThat(idOf(h, near)).isEqualTo(2);
        assertThat(idOf(h, far)).isEqualTo(-1);
        assertThat(finished.stream().filter(OrderFinished::failed).map(OrderFinished::handle))
                .containsExactly(far);
    }

    @Test
    void aCarriersDeathDropsTheRelicOnItsCell() {
        SimHarness h = match(Victory.RELICS);
        relics(h, 30, 30);
        int soldier = unit(h, TemplateSet.INFANTRY, F0, 24.5, 30.5);
        carry(h, soldier, 0);
        int i = Handle.index(soldier);
        int x = (int) Math.floor(state(h).motion().x(i));
        int z = (int) Math.floor(state(h).motion().z(i));

        h.submit(P0, new DeleteUnits(UnitSet.of(soldier)));
        h.step();
        assertThat(state(h).entities().isAlive(soldier)).isFalse();
        assertThat(store(h).kind(0)).isEqualTo(RelicStore.GROUND);
        assertThat(store(h).a(0)).isEqualTo(x);
        assertThat(store(h).c(0)).isEqualTo(z);
        h.assertInvariants();

        int next = unit(h, TemplateSet.INFANTRY, F0, x + 3.5, z + 0.5);
        carry(h, next, 0);
        assertThat(store(h).a(0)).as("it can be taken again").isEqualTo(next);
    }

    @Test
    void aCarrierEnteringAnOwnBuildingLeavesTheRelicAndUngarrisoningDoesNotTakeItOut() {
        SimHarness h = match(Victory.RELICS);
        int centre = building(h, F0, 60, 60);
        relics(h, 30, 30);
        int soldier = unit(h, TemplateSet.INFANTRY, F0, 24.5, 30.5);
        carry(h, soldier, 0);

        assertThat(send(h, P0, new Garrison(UnitSet.of(soldier), centre))).isNull();
        assertThat(h.runUntil(() -> state(h).garrison().inside(Handle.index(soldier)), 600))
                .isTrue();
        assertThat(store(h).kind(0)).isEqualTo(RelicStore.HELD);
        assertThat(store(h).a(0)).isEqualTo(centre);
        assertThat(store(h).carriedBy(soldier)).isEqualTo(-1);

        assertThat(send(h, P0, new Ungarrison(centre, UnitSet.of(soldier)))).isNull();
        assertThat(state(h).garrison().inside(Handle.index(soldier))).isFalse();
        assertThat(store(h).kind(0)).as("the relic stays").isEqualTo(RelicStore.HELD);
        assertThat(h.core().queries().relics())
                .singleElement()
                .satisfies(v -> assertThat(v.kind()).isEqualTo(RelicStore.HELD));
        h.assertInvariants();
    }

    @Test
    void aBuildingsCaptureMovesItsRelicsAndItsDestructionDropsThemOnItsFootprint() {
        SimHarness h = match(Victory.RELICS);
        int centre = building(h, F0, 60, 60);
        relics(h, 30, 30, 40, 40);
        store(h).deposit(0, centre);
        store(h).deposit(1, centre);

        BuildingLife.transfer(state(h), centre, 1);
        assertThat(store(h).holder(state(h).buildings()))
                .as("now the other faction's")
                .isEqualTo(1);
        assertThat(store(h).kind(0)).isEqualTo(RelicStore.HELD);

        state(h).destroyBuilding(centre);
        assertThat(store(h).kind(0)).isEqualTo(RelicStore.GROUND);
        assertThat(store(h).kind(1)).isEqualTo(RelicStore.GROUND);
        assertThat(store(h).a(0)).isBetween(60, 75);
        assertThat(store(h).c(0)).isBetween(60, 75);
        assertThat(store(h).holder(state(h).buildings())).isEqualTo(-1);
        h.assertInvariants();
    }

    @Test
    void theHoldCountdownStartsWhenAFactionHoldsEveryRelicCancelsWhenOneLeavesAndWinsAtItsEndTick() {
        SimHarness h = match(Victory.RELICS);
        int mine = building(h, F0, 12, 12);
        int theirs = building(h, F1, 90, 90);
        relics(h, 30, 30, 32, 40, 34, 50, 36, 60, 38, 70);
        for (int id = 0; id < 4; id++) {
            store(h).deposit(id, mine);
        }
        h.runTicks(5);
        assertThat(h.core().queries().countdowns()).as("one relic is still out").isEmpty();

        store(h).deposit(4, mine);
        h.step();
        long end = h.tick() + 30;
        assertThat(h.events(CountdownStarted.class)).containsExactly(new CountdownStarted(Flag.RELICS.code(), F0, end));
        assertThat(h.core().queries().countdowns())
                .containsExactly(new VictoryState.Countdown(Flag.RELICS.code(), 0, end, Handle.NONE));

        // One relic leaves the holder's buildings: lost to the other side's building.
        store(h).deposit(4, theirs);
        h.step();
        assertThat(h.events(CountdownCancelled.class)).containsExactly(new CountdownCancelled(Flag.RELICS.code(), F0));
        assertThat(h.core().queries().countdowns()).isEmpty();
        assertThat(state(h).outcome().ended()).isFalse();

        // It comes back: a new countdown, which wins at exactly its end tick.
        store(h).deposit(4, mine);
        h.step();
        long end2 = h.tick() + 30;
        assertThat(h.events(CountdownStarted.class))
                .last()
                .isEqualTo(new CountdownStarted(Flag.RELICS.code(), F0, end2));
        while (h.tick() < end2 - 1) {
            h.step();
        }
        assertThat(state(h).outcome().ended()).as("a tick before").isFalse();
        h.step();
        assertThat(h.tick()).isEqualTo(end2);
        assertThat(state(h).outcome().ended()).isTrue();
        assertThat(h.events(MatchEnded.class)).singleElement().satisfies(e -> {
            assertThat(e.winners()).containsExactly(0);
            assertThat(e.ticks()).isEqualTo(end2);
        });
    }

    @Test
    void aHoldersCaptureLossCancelsAndTheCapturerStartsItsOwn() {
        SimHarness h = match(Victory.RELICS);
        int mine = building(h, F0, 12, 12);
        building(h, F1, 90, 90);
        relics(h, 30, 30);
        store(h).deposit(0, mine);
        h.step();
        assertThat(h.core().queries().countdowns()).hasSize(1);

        BuildingLife.transfer(state(h), mine, 1);
        h.step();
        assertThat(h.events(CountdownCancelled.class)).hasSize(1);
        assertThat(h.core().queries().countdowns())
                .singleElement()
                .satisfies(c -> assertThat(c.holder()).isEqualTo(1));
    }

    @Test
    void aRuleChangeThatDropsRelicsCancelsTheCountdown() {
        SimHarness h = match(Victory.of(Flag.CONQUEST, Flag.RELICS));
        int mine = building(h, F0, 12, 12);
        building(h, F1, 90, 90);
        relics(h, 30, 30);
        store(h).deposit(0, mine);
        h.step();
        assertThat(h.core().queries().countdowns()).hasSize(1);
        h.submit(PlayerSlot.ADMIN, new RuleChange("victory", "conquest"));
        h.step();
        assertThat(h.core().queries().countdowns()).isEmpty();
        assertThat(h.events(CountdownCancelled.class)).hasSize(1);
        assertThat(send(h, PlayerSlot.ADMIN, new RuleChange("victory", "conquest+relics")))
                .as("the match holds relics, so the rule may come back")
                .isNull();
        assertThat(send(h, PlayerSlot.ADMIN, new RuleChange("victory", "relics")))
                .isNull();
    }

    @Test
    void aRuleChangeThatTurnsRelicsOnIsRefusedUntilTheMatchHoldsSome() {
        SimHarness h = match(Victory.CONQUEST);
        h.step(); // a command received before the first tick is a startup command, which the start's relics follow
        assertThat(send(h, PlayerSlot.ADMIN, new RuleChange("victory", "conquest+relics")))
                .isEqualTo(RejectReason.UNSUPPORTED);
        assertThat(send(h, PlayerSlot.ADMIN, new RuleChange("victory", "relics")))
                .isEqualTo(RejectReason.UNSUPPORTED);
        assertThat(state(h).config().rules().play().victory()).isEqualTo(Victory.CONQUEST);
        assertThat(send(h, PlayerSlot.ADMIN, new RuleChange("victory", "wonder")))
                .as("other modes are not asked for relics")
                .isNull();
        relics(h, 30, 30);
        assertThat(send(h, PlayerSlot.ADMIN, new RuleChange("victory", "relics")))
                .isNull();
        assertThat(state(h).config().rules().play().victory()).isEqualTo(Victory.RELICS);
    }

    @Test
    void aHolderWhoResignsCancelsTheCountdownAndTheRestoredMatchAgrees() {
        SimHarness h = match(Victory.of(Flag.CONQUEST, Flag.RELICS));
        int mine = building(h, F0, 12, 12);
        building(h, F1, 90, 90);
        relics(h, 30, 30);
        store(h).deposit(0, mine);
        h.step();
        assertThat(h.core().queries().countdowns()).hasSize(1);

        assertThat(send(h, P0, new Resign(F0))).isNull();
        assertThat(h.events(CountdownCancelled.class)).hasSize(1);
        assertThat(h.core().queries().countdowns()).isEmpty();
        assertThat(state(h).outcome().defeated(0)).isTrue();
        assertThat(store(h).kind(0)).as("the relic stays where it is").isEqualTo(RelicStore.HELD);
        assertThat(restored(h).stateHash()).isEqualTo(h.stateHash());
        h.assertInvariants();
    }

    @Test
    void aRelicHolderAndAWonderHolderFinishingTogetherDrawAndTheRelicsAreUntouched() {
        SimHarness h = match(Victory.of(Flag.CONQUEST, Flag.WONDER, Flag.RELICS));
        int mine = building(h, F0, 12, 12);
        building(h, F1, 90, 90);
        relics(h, 30, 30);
        h.submit(PlayerSlot.ADMIN, new SpawnBuilding(WONDER, F1, 70, 90, 0));
        store(h).deposit(0, mine);
        h.step();
        assertThat(h.core().queries().countdowns()).hasSize(2);
        assertThat(h.runUntil(() -> state(h).outcome().ended(), 60)).isTrue();
        assertThat(state(h).outcome().winners()).as("a draw").isEmpty();
        assertThat(store(h).kind(0)).isEqualTo(RelicStore.HELD);
        assertThat(store(h).a(0)).isEqualTo(mine);
        assertThat(restored(h).stateHash()).isEqualTo(h.stateHash());
        h.assertInvariants();
    }

    @Test
    void aPickUpStuckInACrowdWithinReachTakesTheRelicAndOneOutOfReachFails() {
        SimHarness h = match(Victory.RELICS);
        relics(h, 30, 30);
        int near = unit(h, TemplateSet.INFANTRY, F0, 20.5, 30.5);
        int far = unit(h, TemplateSet.INFANTRY, F0, 20.5, 80.5);
        List<OrderFinished> finished = new ArrayList<>();
        state(h).bus().subscribe(OrderFinished.class, finished::add);
        assertThat(send(h, P0, PickUp.replace(UnitSet.of(far), 0))).isNull();
        h.runTicks(3);
        // The walk ends where the crowd holds it, one block from the relic.
        state(h).motion().set(Handle.index(far), 31.5, state(h).motion().y(Handle.index(far)), 31.5, 0f);
        state(h).motion().set(Handle.index(near), 20.5, state(h).motion().y(Handle.index(near)), 60.5, 0f);
        assertThat(send(h, P0, PickUp.replace(UnitSet.of(near), 0))).isNull();
        h.runTicks(2);
        state(h).bus().publish(new Stuck(far, Stuck.GIVE_UP));
        state(h).bus().publish(new Stuck(near, Stuck.GIVE_UP));
        h.step();
        assertThat(idOf(h, far)).as("it was within reach, so it took it").isEqualTo(0);
        assertThat(idOf(h, near)).isEqualTo(-1);
        assertThat(finished.stream().filter(OrderFinished::failed).map(OrderFinished::handle))
                .as("only the one out of reach gave up")
                .containsExactly(near);
    }

    @Test
    void aCarrierKilledInCombatDropsTheRelicOnItsCellAndLeavesNoStaleHandle() {
        SimHarness h = match(Victory.RELICS);
        relics(h, 30, 30);
        int soldier = unit(h, TemplateSet.INFANTRY, F0, 24.5, 30.5);
        carry(h, soldier, 0);
        for (int k = 0; k < 6; k++) {
            unit(h, TemplateSet.INFANTRY, F1, 30.5 + k % 3, k < 3 ? 34.5 : 35.5);
        }
        int i = Handle.index(soldier);
        int[] last = {
            (int) Math.floor(state(h).motion().x(i)),
            (int) Math.floor(state(h).motion().z(i))
        };
        assertThat(h.runUntil(
                        () -> {
                            if (state(h).entities().isAlive(soldier)) {
                                last[0] = (int) Math.floor(state(h).motion().x(i));
                                last[1] = (int) Math.floor(state(h).motion().z(i));
                                return false;
                            }
                            return true;
                        },
                        1_200))
                .as("the carrier falls in the fight")
                .isTrue();
        assertThat(store(h).kind(0)).isEqualTo(RelicStore.GROUND);
        assertThat(store(h).a(0)).isEqualTo(last[0]);
        assertThat(store(h).c(0)).isEqualTo(last[1]);
        assertThat(store(h).carriedBy(soldier)).isEqualTo(-1);
        SimHarness back = restored(h); // a stale handle would be refused by the strict restore
        assertThat(back.stateHash()).isEqualTo(h.stateHash());
        assertThat(store(back).save()).isEqualTo(store(h).save());
        h.assertInvariants();
    }

    @Test
    void aRelicOnAHighFloorIsNotTakenFromBelowAndSpawnRelicsNeverRefusesForPlacement() {
        SimHarness h = match(Victory.RELICS);
        relics(h, 30, 30);
        int soldier = unit(h, TemplateSet.INFANTRY, F0, 30.5, 31.5);
        int floor = store(h).b(0);
        store(h).drop(0, 30, floor + 6, 30); // on a wall's top, six blocks up
        assertThat(Relics.pickUp(state(h), soldier, 0))
                .as("from below, in reach across the ground")
                .isFalse();
        store(h).drop(0, 30, floor, 30);
        assertThat(Relics.pickUp(state(h), soldier, 0)).isTrue();

        // A map too narrow for the margin still gets its relics.
        SimHarness tiny = SimHarness.builder()
                .size(12, 12)
                .yBand(0, 31, 1)
                .seed(TINY_SEED)
                .factions(2)
                .rules(MatchRules.DEFAULTS.withPlay(
                        new PlayRules(Victory.RELICS, false, true, false, false, false, SHORT_HOLD)))
                .build();
        tiny.publishAll(VoxelFixtures.flat(12, 12, 32, 1));
        assertThat(send(tiny, PlayerSlot.ADMIN, new SpawnRelics(List.of(), 3))).isNull();
        assertThat(store(tiny).count()).isEqualTo(3);
        for (int id = 0; id < 3; id++) {
            assertThat(store(tiny).a(id)).isBetween(0, 11);
            assertThat(store(tiny).c(id)).isBetween(0, 11);
        }

        // No cell fit for the authored one: accepted all the same, with none placed.
        SimHarness none = match(Victory.RELICS);
        building(none, F0, 60, 60);
        assertThat(send(none, PlayerSlot.ADMIN, new SpawnRelics(List.of(new SpawnRelics.Cell(61, 61)), 0)))
                .isNull();
        assertThat(store(none).empty()).isTrue();
        assertThat(send(none, PlayerSlot.ADMIN, new SpawnRelics(List.of(new SpawnRelics.Cell(500, 500)), 0)))
                .as("the store is empty, so a start may be tried again")
                .isNull();
    }

    @Test
    void relicsAreNotPlacedWhereNoStartReachesAndNoBuildingGoesOverOneOnTheGround() {
        // A plateau four blocks up, whose drop is one way: the starts below never reach it.
        var world = VoxelFixtures.flat(128, 128, 32, 1);
        world.fill(60, 1, 60, 70, 4, 70, VoxelFixtures.SOLID);
        SimHarness h = SimHarness.builder()
                .size(128, 128)
                .yBand(0, 31, 1)
                .seed(PLATEAU_SEED)
                .factions(2)
                .starts(List.of(new StartSlot(12, 1, 12, 0f), new StartSlot(110, 1, 110, 0f)))
                .rules(MatchRules.DEFAULTS.withPlay(
                        new PlayRules(Victory.RELICS, false, true, false, false, false, SHORT_HOLD)))
                .build();
        h.publishAll(world);
        h.submit(
                PlayerSlot.ADMIN,
                new SpawnRelics(List.of(new SpawnRelics.Cell(65, 65), new SpawnRelics.Cell(40, 40)), 0));
        h.step();
        assertThat(store(h).count()).as("the plateau's cell is passed over").isEqualTo(1);
        assertThat(store(h).a(0)).isEqualTo(40);

        // A foundation over a relic on the ground is refused as not free.
        assertThat(send(h, P0, new PlaceBuilding(HOUSE, 39, 39, 0, UnitSet.of(), QueueMode.REPLACE)))
                .as("the footprint covers the relic's column")
                .isEqualTo(RejectReason.BLOCKED);
        assertThat(send(h, P0, new PlaceBuilding(HOUSE, 45, 45, 0, UnitSet.of(), QueueMode.REPLACE)))
                .as("beside it the same place is not refused as not free")
                .isNotEqualTo(RejectReason.BLOCKED);
    }

    @Test
    void saveAndRestoreMidCarryAndMidCountdownKeepTheHash() {
        SimHarness h = match(Victory.RELICS);
        int centre = building(h, F0, 12, 12);
        building(h, F1, 90, 90);
        relics(h, 30, 30, 32, 40);
        int soldier = unit(h, TemplateSet.INFANTRY, F0, 24.5, 30.5);
        carry(h, soldier, 0);
        store(h).deposit(1, centre);
        h.runTicks(3);

        SimHarness midCarry = restored(h);
        assertThat(midCarry.stateHash()).isEqualTo(h.stateHash());
        assertThat(store(midCarry).save()).isEqualTo(store(h).save());

        // Mid-countdown: both relics held.
        store(h).deposit(0, centre);
        h.runTicks(10);
        assertThat(h.core().queries().countdowns()).hasSize(1);
        SimHarness midCount = restored(h);
        assertThat(midCount.stateHash()).isEqualTo(h.stateHash());
        while (!state(h).outcome().ended()) {
            h.step();
            midCount.step();
            assertThat(midCount.stateHash()).isEqualTo(h.stateHash());
        }
        assertThat(state(midCount).outcome().winners()).containsExactly(0);
    }

    @Test
    void aCarrierKilledOnAWallTopLeavesARelicThatComesDownWhenTheWallFalls() {
        SimHarness h = match(Victory.RELICS);
        int wall = building(h, F0, 60, 60);
        int baseY = state(h).buildings().baseY(wall);
        var at = state(h).footprintOf(wall);
        int x = at.anchorX();
        int z = at.anchorZ();
        relics(h, 30, 30);
        int soldier = unit(h, TemplateSet.INFANTRY, F0, 24.5, 30.5);
        carry(h, soldier, 0);
        state(h).blockColumn(30, 30); // a wall column: no ground, a top four blocks up
        state(h).raiseTop(30, 30, baseY + 4, false);
        h.step();
        int i = Handle.index(soldier);
        state(h).motion().set(i, 30.5, baseY + 4, 30.5, 0f);
        h.submit(PlayerSlot.ADMIN, new DeleteUnits(UnitSet.of(soldier)));
        h.step();
        assertThat(store(h).kind(0)).isEqualTo(RelicStore.GROUND);
        assertThat(store(h).b(0))
                .as("on the top's floor, where the carrier fell")
                .isEqualTo(baseY + 4);

        // The wall falls with the relic on it: it comes down to the floor its foundation leaves, and is taken.
        store(h).drop(0, x, baseY + 4, z);
        h.step();
        SimHarness midway = restored(h);
        assertThat(midway.stateHash()).isEqualTo(h.stateHash());
        state(h).destroyBuilding(wall);
        state(midway).destroyBuilding(wall);
        assertThat(store(h).kind(0)).isEqualTo(RelicStore.GROUND);
        assertThat(store(h).b(0)).isEqualTo(baseY + 1);
        assertThat(store(h).a(0)).isEqualTo(x);
        assertThat(store(h).c(0)).isEqualTo(z);
        assertThat(store(midway).save()).isEqualTo(store(h).save());
        assertThat(midway.stateHash()).isEqualTo(h.stateHash());
        int taker = unit(h, TemplateSet.INFANTRY, F1, x + 0.5, z + 1.5);
        assertThat(Relics.pickUp(state(h), taker, 0)).isTrue();
    }

    @Test
    void theGroundColumnIndexFollowsEveryChangeAndIsRebuiltByARestore() {
        SimHarness h = match(Victory.RELICS);
        relics(h, 30, 30, 40, 41);
        assertThat(store(h).groundAt(30, 30)).isTrue();
        assertThat(store(h).groundAt(40, 41)).isTrue();
        assertThat(store(h).groundAt(41, 40)).isFalse();
        int soldier = unit(h, TemplateSet.INFANTRY, F0, 30.5, 31.5);
        assertThat(Relics.pickUp(state(h), soldier, 0)).isTrue();
        assertThat(store(h).groundAt(30, 30)).as("carried, not on the ground").isFalse();
        assertThat(store(restored(h)).groundAt(40, 41)).isTrue();
        assertThat(store(restored(h)).groundAt(30, 30)).isFalse();
        store(h).drop(0, 7, 1, 9);
        assertThat(store(h).groundAt(7, 9)).isTrue();
        assertThat(new RelicStore().groundAt(0, 0)).isFalse();
    }

    @Test
    void noRelicIsPlacedOnATreasuresColumn() {
        SimHarness h = match(Victory.RELICS);
        h.submit(
                PlayerSlot.ADMIN,
                new dev.strategos.core.protocol.SpawnTreasure(
                        new TemplateId("strategos:treasure/iron_cache"), 30, 1, 30));
        h.step();
        assumeTreasure(h);
        h.submit(
                PlayerSlot.ADMIN,
                new SpawnRelics(List.of(new SpawnRelics.Cell(30, 30), new SpawnRelics.Cell(31, 31)), 0));
        h.step();
        assertThat(store(h).count()).isEqualTo(1);
        assertThat(store(h).groundAt(30, 30)).isFalse();
        assertThat(store(h).groundAt(31, 31)).isTrue();
    }

    private static void assumeTreasure(SimHarness h) {
        assertThat(state(h).play().treasures().occupied(30, 30))
                .as("the treasure stands")
                .isTrue();
    }

    private static SimHarness restored(SimHarness live) {
        var encoded = MatchSnapshotCodec.encode(JsonOps.INSTANCE, live.core().snapshot());
        var decoded = MatchSnapshotCodec.decode(new Dynamic<>(JsonOps.INSTANCE, encoded), Migrations.production())
                .getOrThrow();
        SimHarness back = SimHarness.restore(decoded, state(live).templates());
        back.publishAll(VoxelFixtures.flat(128, 128, 32, 1)); // the terrain the live match stands on
        return back;
    }

    @Test
    void restoreRefusesADeadCarrierADeadBuildingTwoRelicsOnOneUnitAndAStrangeKind() {
        SimHarness h = match(Victory.RELICS);
        int centre = building(h, F0, 12, 12);
        int soldier = unit(h, TemplateSet.INFANTRY, F0, 24.5, 30.5);
        MatchState s = state(h);
        RelicStore ok = new RelicStore();
        ok.restore(
                new RelicStore.Saved(List.of(
                        new RelicStore.Row(RelicStore.CARRIED, soldier, 0, 0),
                        new RelicStore.Row(RelicStore.HELD, centre, 0, 0),
                        new RelicStore.Row(RelicStore.GROUND, 5, 1, 5))),
                s.entities(),
                s.buildings(),
                s.config().bounds());
        assertThat(ok.count()).isEqualTo(3);

        int dead = unit(h, TemplateSet.INFANTRY, F0, 30.5, 30.5);
        s.removeUnit(dead);
        for (List<RelicStore.Row> bad : List.of(
                List.of(new RelicStore.Row(RelicStore.CARRIED, dead, 0, 0)),
                List.of(new RelicStore.Row(RelicStore.HELD, 0x80000 + 77, 0, 0)),
                List.of(
                        new RelicStore.Row(RelicStore.CARRIED, soldier, 0, 0),
                        new RelicStore.Row(RelicStore.CARRIED, soldier, 0, 0)),
                List.of(new RelicStore.Row(RelicStore.GROUND, 500, 1, 5)),
                List.of(new RelicStore.Row(9, 1, 1, 1)))) {
            assertThatThrownBy(() -> new RelicStore()
                            .restore(
                                    new RelicStore.Saved(bad),
                                    s.entities(),
                                    s.buildings(),
                                    s.config().bounds()))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void aMatchWithoutRelicsSavesHashesAndCountsAsBefore() {
        SimHarness h = match(Victory.CONQUEST);
        building(h, F0, 12, 12);
        building(h, F1, 90, 90);
        h.runTicks(5);
        JsonObject snap =
                MatchSnapshotCodec.encode(JsonOps.INSTANCE, h.core().snapshot()).getAsJsonObject();
        assertThat(snap.getAsJsonObject("play").has("relics")).isFalse();
        assertThat(new RelicStore().mix(1234L))
                .as("an empty store leaves the hash alone")
                .isEqualTo(1234L);
        assertThat(h.core().queries().relics()).isEmpty();
        assertThat(restored(h).stateHash()).isEqualTo(h.stateHash());

        SimHarness withRelics = match(Victory.CONQUEST);
        building(withRelics, F0, 12, 12);
        building(withRelics, F1, 90, 90);
        withRelics.runTicks(4);
        relics(withRelics, 30, 30);
        assertThat(withRelics.stateHash()).as("a relic is part of the state").isNotEqualTo(h.stateHash());
        JsonObject saved = MatchSnapshotCodec.encode(
                        JsonOps.INSTANCE, withRelics.core().snapshot())
                .getAsJsonObject();
        assertThat(saved.getAsJsonObject("play").has("relics")).isTrue();
    }

    @Test
    void relicsAreAcceptedByTheSetupRuleChangeAndTheWireAndTheMapCodec() {
        SimHarness h = match(Victory.CONQUEST);
        relics(h, 30, 30);
        assertThat(send(h, PlayerSlot.ADMIN, new RuleChange("victory", "conquest+relics")))
                .isNull();
        assertThat(state(h).config().rules().play().victory().hasRelics()).isTrue();

        for (var cmd : List.of(
                PickUp.replace(UnitSet.of(1, 2), 3),
                new PickUp(UnitSet.of(4), 0, QueueMode.QUEUE),
                new SpawnRelics(List.of(new SpawnRelics.Cell(-3, 40), new SpawnRelics.Cell(9, 9)), 3))) {
            byte[] wire = WireCodec.encode(CommandKinds.DEFAULT.wireCodec(), cmd);
            assertThat(WireCodec.decode(CommandKinds.DEFAULT.wireCodec(), wire)).isEqualTo(cmd);
        }

        MapPopulation population =
                new MapPopulation(List.of(), List.of(), List.of(new MapObject(MapPopulation.DEFAULT_RELIC, 10, 4, 12)));
        var json = MapPopulation.CODEC.encodeStart(JsonOps.INSTANCE, population).getOrThrow();
        assertThat(MapPopulation.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow())
                .isEqualTo(population);
        assertThat(MapPopulation.CODEC
                        .encodeStart(JsonOps.INSTANCE, MapPopulation.EMPTY)
                        .getOrThrow()
                        .getAsJsonObject()
                        .has("relics"))
                .as("a map without relics keeps its JSON")
                .isFalse();
    }

    @Test
    void aPickUpOrderIsSavedByItsNameAndKeepsItsRelicAcrossARestore() {
        SimHarness h = match(Victory.RELICS);
        relics(h, 60, 60);
        int soldier = unit(h, TemplateSet.INFANTRY, F0, 20.5, 20.5);
        assertThat(send(h, P0, PickUp.replace(UnitSet.of(soldier), 0))).isNull();
        h.runTicks(3);
        assertThat(state(h).orders().kind(Handle.index(soldier))).isEqualTo(OrderKind.PICK_UP);
        SimHarness back = restored(h);
        assertThat(back.stateHash()).isEqualTo(h.stateHash());
        // The terrain is back, so the walk, the pick-up and what follows step alike in both.
        for (int t = 0; t < 600 && store(h).carriedBy(soldier) != 0; t++) {
            h.step();
            back.step();
            assertThat(back.stateHash()).as("tick %d after the restore", t + 1).isEqualTo(h.stateHash());
        }
        assertThat(store(h).carriedBy(soldier)).isZero();
        for (int t = 0; t < 20; t++) {
            h.step();
            back.step();
            assertThat(back.stateHash()).isEqualTo(h.stateHash());
        }
        assertThat(store(back).carriedBy(soldier)).isZero();
        assertThat(state(back).orders().size(Handle.index(soldier))).isZero();
    }
}
