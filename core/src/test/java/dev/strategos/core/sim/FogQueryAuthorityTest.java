package dev.strategos.core.sim;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.mojang.serialization.Dynamic;
import com.mojang.serialization.JsonOps;
import dev.strategos.core.content.CorePaths;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.Attack;
import dev.strategos.core.protocol.AttackSpread;
import dev.strategos.core.protocol.Build;
import dev.strategos.core.protocol.CancelBuilding;
import dev.strategos.core.protocol.Capture;
import dev.strategos.core.protocol.CommandOutcome;
import dev.strategos.core.protocol.Garrison;
import dev.strategos.core.protocol.Grant;
import dev.strategos.core.protocol.Guard;
import dev.strategos.core.protocol.PlaceBuilding;
import dev.strategos.core.protocol.PlaceWall;
import dev.strategos.core.protocol.QueueMode;
import dev.strategos.core.protocol.RejectReason;
import dev.strategos.core.protocol.SpawnBuilding;
import dev.strategos.core.protocol.SpawnUnits;
import dev.strategos.core.protocol.Target;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.protocol.UseAbility;
import dev.strategos.core.shared.AbilityId;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.shared.Victory;
import dev.strategos.core.sim.ai.AiBudget;
import dev.strategos.core.sim.ai.AiView;
import dev.strategos.core.sim.ai.ScoutKnowledge;
import dev.strategos.core.sim.build.BuildingLife;
import dev.strategos.core.sim.build.BuildingStore;
import dev.strategos.core.sim.build.BuildingView;
import dev.strategos.core.sim.build.Construction;
import dev.strategos.core.sim.build.Placing;
import dev.strategos.core.sim.build.WallGates;
import dev.strategos.core.sim.diplomacy.DiplomacyState;
import dev.strategos.core.sim.econ.EconomyChecks;
import dev.strategos.core.sim.econ.NodeStore;
import dev.strategos.core.sim.nav.GateDoors;
import dev.strategos.core.sim.nav.GateOverlay;
import dev.strategos.core.sim.nav.MaterialKind;
import dev.strategos.core.sim.order.OrderQueues;
import dev.strategos.core.sim.persist.MatchSnapshotCodec;
import dev.strategos.core.sim.persist.Migrations;
import dev.strategos.core.sim.replicate.BuildingMemory;
import dev.strategos.core.sim.stats.Modifier;
import dev.strategos.core.sim.vision.VisionGrid;
import dev.strategos.core.testkit.SimHarness;
import dev.strategos.core.testkit.VoxelFixtures;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import org.junit.jupiter.api.Test;

/** Public faction queries are not an AI omniscience or implicit observer channel. */
class FogQueryAuthorityTest {
    private static SimHarness scene(boolean revealed) {
        var rules = MatchRules.DEFAULTS.withPlay(new PlayRules(Victory.NONE, revealed, false, true));
        var h = SimHarness.builder()
                .size(128, 128)
                .factions(2)
                .yBand(0, 31, 1)
                .rules(rules)
                .build();
        h.publishAll(VoxelFixtures.flat(128, 128, 32, 1));
        h.schedule(
                1,
                new DiplomacySetup(new DiplomacyState(2)
                        .bind(new PlayerSlot(0), new FactionSlot(0))
                        .bind(new PlayerSlot(1), new FactionSlot(1))
                        .lockTeams()
                        .snapshot()));
        h.submit(
                PlayerSlot.ADMIN,
                new SpawnBuilding(new TemplateId("strategos:building/civic_centre"), new FactionSlot(1), 96, 96, 0));
        h.spawn(new FactionSlot(0), new Vec2d(8.5, 8.5), 1, 0);
        h.runTicks(2);
        return h;
    }

    private static BuildingView enemyBuilding(SimHarness h) {
        return h.core().queries().buildings().stream()
                .filter(b -> b.faction() == 1)
                .findFirst()
                .orElseThrow();
    }

    @Test
    void aiVisionFlagDoesNotGrantHumansHiddenUnitOrBuildingSight() {
        var h = scene(false);
        int hidden = h.spawn(new FactionSlot(1), new Vec2d(100.5, 100.5), 1, 0)[0];
        assertThat(h.core().queries().visibleUnit(0, hidden)).isFalse();
        assertThat(h.core().queries().visibleBuilding(0, enemyBuilding(h))).isFalse();
        var ai = new AiView(
                h.core().queries(), 0, new AiBudget(AiBudget.CAP), (faction, wave) -> 0, BuildingMemory.empty(), true);
        assertThat(ai.enemyUnits()).extracting(ScoutKnowledge.Target::handle).contains(hidden);
        assertThat(ai.enemyBuildings())
                .extracting(BuildingView::handle)
                .contains(enemyBuilding(h).handle());
    }

    @Test
    void aiVisionFlagDoesNotBypassHumanBuildingTargetValidation() {
        var h = scene(false);
        int own = h.spawn(new FactionSlot(0), new Vec2d(10.5, 8.5), 1, 0)[0];
        h.submit(
                new PlayerSlot(0),
                Attack.replace(UnitSet.of(own), enemyBuilding(h).handle()));
        h.step();
        assertThat(h.results().getLast().firstReason()).isEqualTo(RejectReason.UNKNOWN_TARGET);

        h.submit(
                new PlayerSlot(0), new Capture(UnitSet.of(own), enemyBuilding(h).handle()));
        h.step();
        assertThat(h.results().getLast().firstReason()).isEqualTo(RejectReason.UNKNOWN_TARGET);
    }

    @Test
    void invalidFactionsAreNotImplicitObserversEvenOnRevealedMaps() {
        var h = scene(true);
        int unit = h.spawn(new FactionSlot(1), new Vec2d(100.5, 100.5), 1, 0)[0];
        for (int faction : new int[] {-1, 2, 16}) {
            assertThat(h.core().queries().visibleUnit(faction, unit)).isFalse();
            assertThat(h.core().queries().explored(faction, 8, 8)).isFalse();
            assertThat(h.core().queries().visibleBuilding(faction, enemyBuilding(h)))
                    .isFalse();
        }
        assertThat(h.core().queries().visibleUnit(0, unit)).isTrue();
        assertThat(h.core().queries().explored(0, Double.NaN, 8)).isFalse();
        assertThat(h.core().queries().explored(0, -1, 8)).isFalse();
        assertThat(h.core().queries().visibleBuilding(0, enemyBuilding(h))).isTrue();
    }

    @Test
    void hiddenTargetsUniformlyRejectWithUnknownTargetAcrossCommandsEvenWhenTeamsUnlocked() {
        assertHiddenTargetsUniformlyReject(false);
    }

    @Test
    void exploredUnrevealedUnlockedMatchStillEnforcesHiddenTargetVisibilityAcrossCommands() {
        assertHiddenTargetsUniformlyReject(true);
    }

    private static void assertHiddenTargetsUniformlyReject(boolean explored) {
        var rules = MatchRules.DEFAULTS.withPlay(new PlayRules(Victory.NONE, false, explored, false));
        var h = SimHarness.builder()
                .size(128, 128)
                .factions(2)
                .yBand(0, 31, 1)
                .rules(rules)
                .build();
        h.publishAll(VoxelFixtures.flat(128, 128, 32, 1));
        h.submit(
                PlayerSlot.ADMIN,
                new SpawnBuilding(new TemplateId("strategos:building/civic_centre"), new FactionSlot(1), 96, 96, 0));
        int own = h.spawn(new FactionSlot(0), new Vec2d(10.5, 8.5), 1, 0)[0];
        h.submit(
                PlayerSlot.ADMIN,
                new SpawnUnits(
                        new TemplateId("strategos:unit/healer"), new FactionSlot(0), new Vec2d(10.5, 10.5), 1, 0));
        int healer = h.step().events().stream()
                .filter(UnitCreated.class::isInstance)
                .mapToInt(e -> ((UnitCreated) e).handle())
                .findFirst()
                .orElseThrow();
        int hiddenUnit = h.spawn(new FactionSlot(1), new Vec2d(100.5, 100.5), 1, 0)[0];
        h.runTicks(2);
        int hiddenBuilding = enemyBuilding(h).handle();

        var p0 = new PlayerSlot(0);
        for (var cmd : java.util.List.<dev.strategos.core.protocol.Command>of(
                Attack.replace(UnitSet.of(own), hiddenUnit),
                Attack.replace(UnitSet.of(own), hiddenBuilding),
                new AttackSpread(UnitSet.of(own), hiddenUnit, QueueMode.REPLACE),
                new Capture(UnitSet.of(own), hiddenBuilding),
                Guard.replace(UnitSet.of(own), hiddenUnit),
                Guard.replace(UnitSet.of(own), hiddenBuilding),
                new Garrison(UnitSet.of(own), hiddenBuilding),
                UseAbility.replace(UnitSet.of(healer), new AbilityId("heal"), Target.unit(hiddenUnit)),
                new CancelBuilding(hiddenBuilding))) {
            h.submit(p0, cmd);
            h.step();
            assertThat(h.results().getLast().firstReason())
                    .as(
                            "command %s against hidden target (explored=%s)",
                            cmd.getClass().getSimpleName(), explored)
                    .isEqualTo(RejectReason.UNKNOWN_TARGET);
        }

        // Positive controls: once visible, Guard/Garrison/UseAbility reach their non-fog validation
        // branches.
        int visibleUnit = h.spawn(new FactionSlot(1), new Vec2d(14.5, 8.5), 1, 0)[0];
        h.submit(
                PlayerSlot.ADMIN,
                new SpawnBuilding(new TemplateId("strategos:building/house"), new FactionSlot(1), 16, 12, 0));
        h.runTicks(2);
        int visibleBuilding = h.core().queries().buildings().stream()
                .filter(b -> b.faction() == 1 && b.handle() != hiddenBuilding)
                .findFirst()
                .orElseThrow()
                .handle();

        h.submit(p0, Guard.replace(UnitSet.of(own), visibleUnit));
        h.step();
        assertThat(h.results().getLast().firstReason()).isEqualTo(RejectReason.INVALID_ARGUMENT);

        h.submit(p0, new Garrison(UnitSet.of(own), visibleBuilding));
        h.step();
        assertThat(h.results().getLast().firstReason()).isEqualTo(RejectReason.NOT_OWNER);

        h.submit(p0, UseAbility.replace(UnitSet.of(healer), new AbilityId("heal"), Target.unit(visibleUnit)));
        h.step();
        assertThat(h.results().getLast().firstReason()).isEqualTo(RejectReason.INVALID_ARGUMENT);
    }

    @Test
    void placeBuildingOnUnexploredEnemyCivicCentreReturnsNotExploredNeverBlockedOrTooClose() {
        var h = scene(false);
        h.submit(PlayerSlot.ADMIN, new Grant(new FactionSlot(0), "wood", 1_000));
        h.submit(PlayerSlot.ADMIN, new Grant(new FactionSlot(0), "stone", 1_000));
        h.step();
        var p0 = new PlayerSlot(0);
        var centre = new TemplateId("strategos:building/civic_centre");
        var house = new TemplateId("strategos:building/house");

        h.submit(p0, new PlaceBuilding(centre, 96, 96, 0, UnitSet.of(), QueueMode.REPLACE));
        h.step();
        assertThat(h.results().getLast().firstReason())
                .as("overlapping unexplored enemy civic centre")
                .isEqualTo(RejectReason.NOT_EXPLORED);

        h.submit(p0, new PlaceBuilding(house, 96, 96, 0, UnitSet.of(), QueueMode.REPLACE));
        h.step();
        assertThat(h.results().getLast().firstReason())
                .as("house on unexplored enemy civic centre footprint")
                .isEqualTo(RejectReason.NOT_EXPLORED);

        h.submit(p0, new PlaceBuilding(centre, 84, 84, 0, UnitSet.of(), QueueMode.REPLACE));
        h.step();
        assertThat(h.results().getLast().firstReason())
                .as("civic centre near unexplored enemy civic centre")
                .isEqualTo(RejectReason.NOT_EXPLORED);

        // Once explored, physical occupancy still refuses overlapping foundations.
        h.spawn(new FactionSlot(0), new Vec2d(94.5, 94.5), 1, 0);
        h.runTicks(2);
        h.submit(p0, new PlaceBuilding(house, 96, 96, 0, UnitSet.of(), QueueMode.REPLACE));
        h.step();
        assertThat(h.results().getLast().firstReason())
                .as("explored enemy civic centre footprint blocks placement")
                .isEqualTo(RejectReason.BLOCKED);
    }

    @Test
    void commitDoesNotApplySpacingOrTerritoryFromAnEnemyCentreBeyondSight() {
        var h = scene(false);
        var state = KernelAccess.state(h.core());
        var grid = Objects.requireNonNull(state.visionSystem()).grid(0);
        var faction = new FactionSlot(0);
        for (String resource : List.of("food", "wood", "stone", "iron")) {
            h.submit(PlayerSlot.ADMIN, new Grant(faction, resource, 1_000));
        }
        assertThat(h.runUntil(() -> h.queries().territoryOwner(68, 96) == 1, 40))
                .isTrue();
        grid.exploreAll();
        h.submit(
                new PlayerSlot(0),
                new PlaceBuilding(
                        new TemplateId("strategos:building/civic_centre"), 68, 96, 0, UnitSet.of(), QueueMode.REPLACE));
        h.step();
        assertThat(h.results().getLast().outcome()).isEqualTo(CommandOutcome.ACCEPTED);
        int site = h.queries().buildings().stream()
                .filter(building -> building.faction() == faction.value())
                .findFirst()
                .orElseThrow()
                .handle();
        grid.stamp(VisionGrid.cellOf(72), VisionGrid.cellOf(100), 4);
        assertThat(h.queries().visibleBuilding(0, enemyBuilding(h))).isFalse();
        assertThat(Construction.commit(state, site)).isTrue();
        assertThat(state.buildings().state(site)).isEqualTo(BuildingStore.CONSTRUCTING);
    }

    @Test
    void exploredFogUsesObservedFootprintsAndCentresUntilScoutedAgain() {
        var h = scene(false);
        var state = KernelAccess.state(h.core());
        var grid = Objects.requireNonNull(state.visionSystem()).grid(0);
        grid.exploreAll();
        var enemy = enemyBuilding(h);
        var at = enemy.footprint();
        int x = at.anchorX();
        int z = at.anchorZ();
        int[] columns = at.columns(state.blueprintOf(enemy.handle()));
        int farX = columns[columns.length - 1] >>> 16;
        int farZ = columns[columns.length - 1] & 0xFFFF;
        assertThat(Placing.world(state, 0).explored(x, z)).isTrue();
        assertThat(Placing.world(state, 0).occupied(x, z)).isFalse();
        assertThat(Placing.world(state, 0).civicCentres()).isEmpty();
        assertThat(Placing.world(state, -1).occupied(x, z)).isTrue();

        grid.stamp(VisionGrid.cellOf(x), VisionGrid.cellOf(z), 0);
        state.buildingMemories().run(state);
        assertThat(Placing.world(state, 0).occupied(farX, farZ)).isTrue();
        grid.unstamp(VisionGrid.cellOf(x), VisionGrid.cellOf(z), 0);
        state.buildings().remove(enemy.handle());
        assertThat(Placing.world(state, 0).occupied(x, z)).isTrue();
        assertThat(Placing.world(state, 0).civicCentres()).hasSize(1);

        grid.stamp(VisionGrid.cellOf(x), VisionGrid.cellOf(z), 4);
        state.buildingMemories().run(state);
        assertThat(Placing.world(state, 0).occupied(x, z)).isFalse();
        assertThat(Placing.world(state, 0).civicCentres()).isEmpty();
    }

    @Test
    void rememberedTerritoryRemainsUntilTheEntireDestroyedCentreIsScouted() {
        var h = scene(false);
        var state = KernelAccess.state(h.core());
        var grid = Objects.requireNonNull(state.visionSystem()).grid(0);
        var viewer = new FactionSlot(0);
        int enemy = enemyBuilding(h).handle();
        int cx = VisionGrid.cellOf(98);
        int cz = VisionGrid.cellOf(98);
        assertThat(h.runUntil(() -> h.queries().territoryOwner(98, 98) == 1, 40))
                .isTrue();

        grid.stamp(cx, cz, 4);
        state.buildingMemories().run(state);
        assertThat(state.buildingMemories().get(viewer).buildings())
                .anyMatch(seen -> seen.handle() == enemy && seen.complete());
        grid.unstamp(cx, cz, 4);

        var footprint = state.footprintOf(enemy);
        int cornerX = footprint.anchorX();
        int cornerZ = footprint.anchorZ();
        int farX = cornerX + footprint.spanX() - 1;
        int farZ = cornerZ + footprint.spanZ() - 1;
        int cornerCellX = VisionGrid.cellOf(cornerX);
        int cornerCellZ = VisionGrid.cellOf(cornerZ);
        grid.stamp(cornerCellX, cornerCellZ, 0);
        assertThat(h.queries().visibleCell(0, cornerX, cornerZ)).isTrue();
        assertThat(h.queries().visibleCell(0, farX, farZ)).isFalse();
        int ownerWhileStanding = Placing.world(state, 0).territory(farX, farZ);
        assertThat(ownerWhileStanding).isEqualTo(1);
        grid.unstamp(cornerCellX, cornerCellZ, 0);

        BuildingLife.destroy(state, enemy);
        assertThat(h.runUntil(() -> h.queries().territoryOwner(98, 98) == -1, 40))
                .isTrue();
        assertThat(h.queries().visibleCell(0, 98, 98)).isFalse();
        assertThat(Placing.world(state, 0).territory(98, 98)).isEqualTo(1);

        grid.stamp(cornerCellX, cornerCellZ, 0);
        state.buildingMemories().run(state);
        assertThat(state.buildingMemories().get(viewer).buildings()).anyMatch(seen -> seen.handle() == enemy);
        assertThat(Placing.world(state, 0).territory(farX, farZ)).isEqualTo(ownerWhileStanding);
        grid.unstamp(cornerCellX, cornerCellZ, 0);

        grid.stamp(cx, cz, 4);
        state.buildingMemories().run(state);
        grid.unstamp(cx, cz, 4);
        assertThat(state.buildingMemories().get(viewer).buildings()).noneMatch(seen -> seen.handle() == enemy);
        assertThat(Placing.world(state, 0).territory(98, 98)).isEqualTo(-1);
    }

    @Test
    void hiddenTerrainChangesCannotAlterThePlacementFloorBeforeScouting() {
        var h = scene(false);
        var state = KernelAccess.state(h.core());
        var grid = Objects.requireNonNull(state.visionSystem()).grid(0);
        grid.exploreAll();
        assertThat(Placing.world(state, 0).floor(112, 112)).isEqualTo(1);
        var changed = VoxelFixtures.flat(128, 128, 32, 1);
        changed.set(112, 0, 112, VoxelFixtures.WATER);
        h.publishAll(changed);
        h.step();
        assertThat(Placing.world(state, 0).floor(112, 112)).isEqualTo(1);
        assertThat(Placing.world(state, -1).floor(112, 112)).isNaN();
        grid.stamp(VisionGrid.cellOf(112), VisionGrid.cellOf(112), 0);
        assertThat(Placing.world(state, 0).floor(112, 112)).isNaN();
    }

    @Test
    void blindBuildingAndWallCommandsGiveTheSameResultWithOrWithoutAnEnemy() {
        var faction = new FactionSlot(0);
        var seat = new PlayerSlot(0);
        var centre = new TemplateId("strategos:building/civic_centre");
        var house = new TemplateId("strategos:building/house");
        var palisade = new TemplateId("strategos:building/palisade");
        for (boolean present : new boolean[] {false, true}) {
            var h = scene(false);
            var state = KernelAccess.state(h.core());
            h.submit(PlayerSlot.ADMIN, new Grant(faction, "wood", 1_000));
            h.submit(PlayerSlot.ADMIN, new Grant(faction, "stone", 1_000));
            h.submit(PlayerSlot.ADMIN, new SpawnBuilding(centre, faction, 8, 8, 0));
            assertThat(h.runUntil(() -> h.core().queries().territoryOwner(42, 46) == 0, 40))
                    .isTrue();
            if (present) {
                h.submit(PlayerSlot.ADMIN, new SpawnBuilding(house, new FactionSlot(1), 36, 36, 0));
                h.submit(PlayerSlot.ADMIN, new SpawnBuilding(house, new FactionSlot(1), 36, 46, 0));
                h.step();
            }
            h.submit(PlayerSlot.ADMIN, new SpawnUnits(TemplateSet.WORKER, faction, new Vec2d(10.5, 10.5), 1, 0));
            int worker = h.step().events().stream()
                    .filter(UnitCreated.class::isInstance)
                    .mapToInt(e -> ((UnitCreated) e).handle())
                    .findFirst()
                    .orElseThrow();
            Objects.requireNonNull(state.visionSystem()).grid(0).exploreAll();
            assertThat(h.core().queries().visibleCell(0, 36, 36)).isFalse();
            assertThat(h.core().queries().visibleCell(0, 36, 46)).isFalse();

            int wood = state.config().rules().economy().indexOf("wood");
            h.submit(seat, new PlaceWall(palisade, 36, 46, 42, 46, List.of(), UnitSet.of()));
            h.step();
            assertThat(h.results().getLast().outcome())
                    .as("PlaceWall outcome (present=%s)", present)
                    .isEqualTo(CommandOutcome.ACCEPTED);

            long stockBeforeHouse = state.treasury().stock(0, wood);
            h.submit(seat, new PlaceBuilding(house, 36, 36, 0, UnitSet.of(worker), QueueMode.REPLACE));
            h.step();
            assertThat(h.results().getLast().outcome())
                    .as("PlaceBuilding outcome (present=%s)", present)
                    .isEqualTo(CommandOutcome.ACCEPTED);
            assertThat(state.treasury().stock(0, wood)).isLessThan(stockBeforeHouse);

            int placedHouse = Arrays.stream(state.buildings().handles())
                    .filter(handle -> state.buildings().faction(handle) == 0
                            && state.templates()
                                    .byIndex(state.buildings().template(handle))
                                    .id()
                                    .equals(house))
                    .findFirst()
                    .orElseThrow();
            if (present) {
                assertThat(h.runUntil(() -> !state.buildings().alive(placedHouse), 1_200))
                        .as("foundation overlapping hidden enemy building cancels on builder arrival")
                        .isTrue();
                assertThat(state.treasury().stock(0, wood))
                        .as("full cost refunded on commit-time collision")
                        .isEqualTo(stockBeforeHouse);
                assertThat(EconomyChecks.broken(state)).isNull();
                long enemyHouses = Arrays.stream(state.buildings().handles())
                        .filter(handle -> state.buildings().faction(handle) == 1
                                && state.templates()
                                        .byIndex(state.buildings().template(handle))
                                        .id()
                                        .equals(house))
                        .count();
                assertThat(enemyHouses).isEqualTo(2);
            } else {
                assertThat(h.runUntil(() -> state.buildings().state(placedHouse) != BuildingStore.FOUNDATION, 1_200))
                        .as("foundation without enemy commits on builder arrival")
                        .isTrue();
            }
        }
    }

    @Test
    void civicCentreScoutingCannotReadAFarCornerBeforeSeeingIt() {
        var empty = civicCentreTrial(false);
        var blocked = civicCentreTrial(true);
        for (int tick = 0; tick <= 720; tick++) {
            boolean visible = empty.h().queries().visibleCell(0, 77, 77);
            assertThat(blocked.h().queries().visibleCell(0, 77, 77))
                    .as("sight at tick %s", tick)
                    .isEqualTo(visible);
            if (visible) {
                assertThat(tick).isPositive();
                break;
            }
            assertThat(blocked.position())
                    .as("builder position at tick %s", tick)
                    .isEqualTo(empty.position());
            assertThat(blocked.order()).as("builder order at tick %s", tick).isEqualTo(empty.order());
            assertThat(blocked.state().ai().state(blocked.unit()))
                    .isEqualTo(empty.state().ai().state(empty.unit()));
            empty.assertPending();
            blocked.assertPending();
            assertThat(blocked.state().treasury().save())
                    .as("treasury at tick %s", tick)
                    .containsExactly(empty.state().treasury().save());
            empty.h().step();
            blocked.h().step();
        }
        assertThat(empty.h().queries().visibleCell(0, 77, 77)).isTrue();
        assertThat(blocked.h().queries().visibleCell(0, 77, 77)).isTrue();
        assertThat(empty.h()
                        .runUntil(
                                () -> empty.state().buildings().state(empty.site()) == BuildingStore.CONSTRUCTING, 40))
                .isTrue();
        assertThat(empty.h().runUntil(() -> empty.state().buildings().work(empty.site()) > 0, 20))
                .isTrue();
        assertThat(empty.state().treasury().stock(0, empty.wood())).isEqualTo(empty.paid());
        assertThat(blocked.h().runUntil(() -> !blocked.state().buildings().alive(blocked.site()), 40))
                .isTrue();
        assertThat(blocked.state().treasury().stock(0, blocked.wood())).isEqualTo(blocked.before());
        assertThat(enemyBuilding(blocked.h()).template()).isEqualTo(new TemplateId("strategos:building/house"));
        assertThat(EconomyChecks.broken(empty.state())).isNull();
        assertThat(EconomyChecks.broken(blocked.state())).isNull();
    }

    @Test
    void civicCentreScoutingStopsAfterFourPointsIfTheBuilderCannotSeeTheWholeSite() {
        var trial = civicCentreTrial(false);
        var state = trial.state();
        int unit = trial.unit();
        state.stats().addPersonal(state.entities().handleAt(unit), Modifier.replace(CorePaths.VISION, 0, 1));
        int steps = 0;
        for (int tick = 0; tick < 720 && state.orders().size(unit) > 0; tick++) {
            trial.h().step();
            steps = Math.max(steps, state.orders().anchorCount(unit));
            trial.assertPending();
        }
        assertThat(steps).isEqualTo(4);
        assertThat(state.orders().size(unit)).isZero();
    }

    @Test
    void fourthScoutingArrivalWaitsForVisionBeforeEndingOrder() {
        var trial = civicCentreTrial(false);
        var state = trial.state();
        int unit = trial.unit();
        int handle = state.entities().handleAt(unit);
        state.stats().addPersonal(handle, Modifier.replace(CorePaths.VISION, 0, 1));
        boolean reachedFourth = trial.h()
                .runUntil(
                        () -> state.orders().size(unit) > 0
                                && state.orders().anchorCount(unit) == 4
                                && state.motion().latched(unit),
                        720);
        assertThat(reachedFourth).isTrue();
        assertThat(state.orders().size(unit)).isEqualTo(1);
        trial.assertPending();

        // Even a saturated stall counter must not cancel the latched builder before keepApproaching runs.
        state.motion()
                .setNet(
                        unit,
                        state.motion().x(unit),
                        state.motion().z(unit),
                        1_000,
                        state.motion().netOrder(unit));
        state.motion()
                .setNetBest(
                        unit, 0, state.orders().targetX(unit), state.orders().targetZ(unit));

        // Next tick's WORLD phase refreshes sight from the fourth scouting point before keepApproaching decides.
        state.stats().removePersonal(handle, 1);
        assertThat(trial.h().runUntil(() -> state.buildings().state(trial.site()) == BuildingStore.CONSTRUCTING, 40))
                .isTrue();
        assertThat(trial.h().runUntil(() -> state.buildings().work(trial.site()) > 0, 40))
                .isTrue();
    }

    private record BuildTrial(SimHarness h, MatchState state, int unit, int site, int wood, long before, long paid) {
        Vec2d position() {
            return new Vec2d(state.motion().x(unit), state.motion().z(unit));
        }

        OrderQueues.Order order() {
            assertThat(state.orders().size(unit)).isEqualTo(1);
            var order = state.orders().order(unit, 0);
            assertThat(order.target()).isEqualTo(site);
            // Entity handles are allocated independently in the two worlds.
            return new OrderQueues.Order(
                    order.kind(), order.x(), order.z(), order.group(), order.slot(), 0, order.anchors());
        }

        void assertPending() {
            assertThat(state.buildings().alive(site)).isTrue();
            assertThat(state.buildings().state(site)).isEqualTo(BuildingStore.FOUNDATION);
            assertThat(state.buildings().work(site)).isZero();
            assertThat(state.treasury().stock(0, wood)).isEqualTo(paid);
        }
    }

    private static BuildTrial civicCentreTrial(boolean blocked) {
        var faction = new FactionSlot(0);
        var seat = new PlayerSlot(0);
        var centre = new TemplateId("strategos:building/civic_centre");
        var h = SimHarness.builder()
                .size(128, 128)
                .factions(2)
                .yBand(0, 31, 1)
                .rules(MatchRules.DEFAULTS.withPlay(new PlayRules(Victory.NONE, false, true, false)))
                .build();
        h.publishAll(VoxelFixtures.flat(128, 128, 32, 1));
        var state = KernelAccess.state(h.core());
        var buildings = state.buildings();
        var stock = state.treasury();
        int wood = state.config().rules().economy().indexOf("wood");
        for (String resource : List.of("wood", "stone", "iron")) {
            h.submit(PlayerSlot.ADMIN, new Grant(faction, resource, 1_000));
        }
        if (blocked) {
            h.submit(
                    PlayerSlot.ADMIN,
                    new SpawnBuilding(new TemplateId("strategos:building/house"), new FactionSlot(1), 77, 77, 0));
        }
        h.submit(PlayerSlot.ADMIN, new SpawnUnits(TemplateSet.WORKER, faction, new Vec2d(40.5, 40.5), 1, 0));
        int worker = h.step().events().stream()
                .filter(UnitCreated.class::isInstance)
                .mapToInt(e -> ((UnitCreated) e).handle())
                .findFirst()
                .orElseThrow();
        assertThat(h.queries().explored(0, 67, 67)).isTrue();
        assertThat(h.queries().visibleCell(0, 67, 67)).isFalse();
        if (blocked) {
            assertThat(h.queries().visibleBuilding(0, enemyBuilding(h))).isFalse();
        }
        long before = stock.stock(0, wood);
        h.submit(seat, new PlaceBuilding(centre, 67, 67, 0, UnitSet.of(), QueueMode.REPLACE));
        h.step();
        assertThat(h.results().getLast().outcome()).isEqualTo(CommandOutcome.ACCEPTED);
        int site = h.queries().buildings().stream()
                .filter(b -> b.faction() == 0)
                .findFirst()
                .orElseThrow()
                .handle();
        var bp = state.blueprintOf(site);
        assertThat(new int[] {bp.sizeX(), bp.sizeY(), bp.sizeZ()}).containsExactly(11, 7, 11);
        assertThat(Construction.commit(state, site)).isTrue();
        h.runTicks(20);
        assertThat(buildings.state(site)).isEqualTo(BuildingStore.FOUNDATION);
        assertThat(buildings.work(site)).isZero();
        long paid = stock.stock(0, wood);
        long[] cost = state.costs().of(state.stats(), buildings.template(site), buildings.faction(site));
        assertThat(paid).isEqualTo(before - cost[wood]);

        h.submit(seat, Build.replace(UnitSet.of(worker), site));
        h.step();
        assertThat(h.results().getLast().outcome()).isEqualTo(CommandOutcome.ACCEPTED);
        assertThat(buildings.state(site)).isEqualTo(BuildingStore.FOUNDATION);
        assertThat(stock.stock(0, wood)).isEqualTo(paid);
        return new BuildTrial(h, state, Handle.index(worker), site, wood, before, paid);
    }

    @Test
    void dockPlacementCannotReadAnEditAtTheFoggedEndOfItsWaterChannel() {
        var faction = new FactionSlot(0);
        var dock = new TemplateId("strategos:building/dock");
        for (boolean filled : List.of(false, true)) {
            var h = SimHarness.builder()
                    .size(96, 96)
                    .yBand(0, 15, 4)
                    .rules(MatchRules.DEFAULTS.withPlay(new PlayRules(Victory.NONE, false, true, false)))
                    .build();
            var world = VoxelFixtures.flat(96, 96, 16, 4);
            // Exactly 16 connected water cells. Only the last one is changed, beyond the dock's footprint.
            world.fill(32, 2, 31, 47, 3, 31, VoxelFixtures.WATER);
            h.publishAll(world);
            h.submit(PlayerSlot.ADMIN, new Grant(faction, "wood", 1_000));
            h.submit(
                    PlayerSlot.ADMIN,
                    new SpawnBuilding(new TemplateId("strategos:building/civic_centre"), faction, 12, 35, 0));
            assertThat(h.runUntil(() -> h.queries().territoryOwner(36, 38) == 0, 40))
                    .isTrue();

            if (filled) {
                world.fill(47, 2, 31, 47, 3, 31, VoxelFixtures.SOLID);
                h.publishAll(world);
                h.step();
            }
            var state = KernelAccess.state(h.core());
            int template = Objects.requireNonNull(state.templates().byId(dock)).netIndex();
            assertThat(h.queries().visibleCell(0, 47, 31)).isFalse();
            assertThat(Placing.world(state, -1).roomyWater(37, 31)).isEqualTo(!filled);
            assertThat(h.queries().placementRefusal(template, 32, 31, 0)).isNull();

            h.submit(PlayerSlot.ADMIN, new SpawnUnits(TemplateSet.WORKER, faction, new Vec2d(46.5, 32.5), 1, 0));
            assertThat(h.runUntil(() -> h.queries().visibleCell(0, 47, 31), 20)).isTrue();
            assertThat(h.queries().placementRefusal(template, 32, 31, 0)).isEqualTo(filled ? "LAND" : null);
        }
    }

    @Test
    void hiddenEditOffChannelPreservesDockWaterBelowADryTerrace() {
        var faction = new FactionSlot(0);
        var dock = new TemplateId("strategos:building/dock");
        for (boolean edited : List.of(false, true)) {
            var h = SimHarness.builder()
                    .size(96, 96)
                    .yBand(0, 15, 4)
                    .rules(MatchRules.DEFAULTS.withPlay(new PlayRules(Victory.NONE, false, true, false)))
                    .build();
            var world = VoxelFixtures.flat(96, 96, 16, 4);
            world.fill(32, 2, 31, 47, 3, 31, VoxelFixtures.WATER);
            world.fill(45, 7, 31, 45, 7, 31, VoxelFixtures.SOLID);
            h.publishAll(world);
            h.submit(PlayerSlot.ADMIN, new Grant(faction, "wood", 1_000));
            h.submit(
                    PlayerSlot.ADMIN,
                    new SpawnBuilding(new TemplateId("strategos:building/civic_centre"), faction, 12, 35, 0));
            assertThat(h.runUntil(() -> h.queries().territoryOwner(36, 38) == 0, 40))
                    .isTrue();
            if (edited) {
                // Same page as the terrace and channel, outside the channel.
                world.fill(45, 4, 28, 45, 4, 28, VoxelFixtures.SOLID);
                h.publishAll(world);
                h.step();
            }
            var state = KernelAccess.state(h.core());
            int template = Objects.requireNonNull(state.templates().byId(dock)).netIndex();
            assertThat(h.queries().visibleCell(0, 45, 28)).isFalse();
            assertThat(h.queries().visibleCell(0, 45, 31)).isFalse();
            assertThat(state.baselineFloor(45, 31)).isEqualTo(8);
            assertThat(state.baselineWaterFloor(45, 31)).isEqualTo(4);
            assertThat(Placing.world(state, 0).roomyWater(37, 31)).isTrue();
            assertThat(h.queries().placementRefusal(template, 32, 31, 0)).isNull();
            var snapshot = h.core().snapshot();
            int terracePage = 96 / 16 + 45 / 16;
            assertThat(snapshot.baselinePages())
                    .filteredOn(page -> page.index() == terracePage)
                    .hasSize(edited ? 1 : 0);
            if (edited) {
                var json = MatchSnapshotCodec.encode(JsonOps.INSTANCE, snapshot);
                var decoded = MatchSnapshotCodec.decode(new Dynamic<>(JsonOps.INSTANCE, json), Migrations.production())
                        .getOrThrow();
                assertThat(decoded.baselinePages()).isEqualTo(snapshot.baselinePages());
                var segment = h.core().journal().segments().getLast();
                var restored = SimHarness.restore(decoded, state.templates(), segment::slice);
                var restoredState = KernelAccess.state(restored.core());
                assertThat(restoredState.baselineFloor(45, 31)).isEqualTo(8);
                assertThat(restoredState.baselineWaterFloor(45, 31)).isEqualTo(4);
                assertThat(Placing.world(restoredState, 0).roomyWater(37, 31)).isTrue();
                assertThat(restored.queries().placementRefusal(template, 32, 31, 0))
                        .isNull();
                assertThat(restored.stateHash()).isEqualTo(h.stateHash());
            }
        }
    }

    @Test
    void exploredFogHidesNodeDepletionFromBuildingAndWallPlacement() {
        var faction = new FactionSlot(0);
        var seat = new PlayerSlot(0);
        var centre = new TemplateId("strategos:building/civic_centre");
        var house = new TemplateId("strategos:building/house");
        var palisade = new TemplateId("strategos:building/palisade");
        int x = 36;
        int z = 36;
        for (boolean depleted : List.of(false, true)) {
            var h = scene(false);
            var state = KernelAccess.state(h.core());
            h.submit(PlayerSlot.ADMIN, new Grant(faction, "wood", 1_000));
            h.submit(PlayerSlot.ADMIN, new Grant(faction, "stone", 1_000));
            h.submit(PlayerSlot.ADMIN, new SpawnBuilding(centre, faction, 8, 8, 0));
            assertThat(h.runUntil(() -> h.core().queries().territoryOwner(42, 36) == 0, 40))
                    .isTrue();
            h.submit(PlayerSlot.ADMIN, new SpawnUnits(TemplateSet.WORKER, faction, new Vec2d(10.5, 10.5), 1, 0));
            int worker = h.step().events().stream()
                    .filter(UnitCreated.class::isInstance)
                    .mapToInt(e -> ((UnitCreated) e).handle())
                    .findFirst()
                    .orElseThrow();
            Objects.requireNonNull(state.visionSystem()).grid(0).exploreAll();
            int wood = state.config().rules().economy().indexOf("wood");
            int node = state.nodes()
                    .add(
                            MaterialKind.LOG,
                            wood,
                            0,
                            1_000,
                            1_000,
                            x + 0.5,
                            z + 0.5,
                            1,
                            new long[] {NodeStore.pack(x, 1, z)},
                            new int[0]);
            if (depleted) {
                state.nodes().take(node, 1_000);
                state.nodes().removeTop(node);
            }
            assertThat(Placing.world(state, -1).occupied(x, z)).isEqualTo(!depleted);
            assertThat(Placing.world(state, 0).occupied(x, z)).isFalse();

            h.submit(seat, new PlaceWall(palisade, x, z, x + 6, z, List.of(), UnitSet.of()));
            h.step();
            assertThat(h.results().getLast().outcome()).isEqualTo(CommandOutcome.ACCEPTED);
            for (int handle : state.buildings().handles()) {
                if (state.buildings().faction(handle) == 0
                        && state.buildings().state(handle) == BuildingStore.FOUNDATION) {
                    BuildingLife.cancelFoundation(state, handle);
                }
            }

            long stockBeforeHouse = state.treasury().stock(0, wood);
            h.submit(seat, new PlaceBuilding(house, x, z, 0, UnitSet.of(worker), QueueMode.REPLACE));
            h.step();
            assertThat(h.results().getLast().outcome()).isEqualTo(CommandOutcome.ACCEPTED);
            int placedHouse = Arrays.stream(state.buildings().handles())
                    .filter(handle -> state.buildings().faction(handle) == 0
                            && state.templates()
                                    .byIndex(state.buildings().template(handle))
                                    .id()
                                    .equals(house))
                    .findFirst()
                    .orElseThrow();
            if (!depleted) {
                assertThat(h.runUntil(() -> !state.buildings().alive(placedHouse), 1_200))
                        .as("foundation overlapping live fogged node cancels on builder arrival")
                        .isTrue();
                assertThat(state.treasury().stock(0, wood)).isEqualTo(stockBeforeHouse);
                assertThat(EconomyChecks.broken(state)).isNull();
            } else {
                assertThat(h.runUntil(() -> state.buildings().state(placedHouse) != BuildingStore.FOUNDATION, 1_200))
                        .as("foundation on depleted node commits on builder arrival")
                        .isTrue();
            }
        }
    }

    @Test
    void hiddenEnemyGatesDoNotSpendTheViewersPlacementAllowance() {
        var h = scene(false);
        var state = KernelAccess.state(h.core());
        var faction = new FactionSlot(0);
        var seat = new PlayerSlot(0);
        h.submit(PlayerSlot.ADMIN, new Grant(faction, "wood", 10_000));
        h.submit(
                PlayerSlot.ADMIN,
                new SpawnBuilding(new TemplateId("strategos:building/civic_centre"), faction, 8, 8, 0));
        assertThat(h.runUntil(() -> h.core().queries().territoryOwner(20, 10) == 0, 40))
                .isTrue();

        int enemyQuota = GateOverlay.MAX_GATES;
        for (int i = 0; i < enemyQuota; i++) {
            state.play().addGate(1, new int[] {NodeStore.cell(100 + i / 32, 64 + i % 32)});
        }
        assertThatThrownBy(() -> state.play().addGate(1, new int[] {NodeStore.cell(104, 64)}))
                .isInstanceOf(IllegalArgumentException.class);
        h.submit(PlayerSlot.ADMIN, new SpawnUnits(TemplateSet.WORKER, faction, new Vec2d(18, 12), 3, 1));
        int[] workers = h.step().events().stream()
                .filter(UnitCreated.class::isInstance)
                .mapToInt(e -> ((UnitCreated) e).handle())
                .toArray();
        var palisade = new TemplateId("strategos:building/palisade");
        var gate = new PlaceWall(palisade, 20, 10, 23, 10, List.of(0), UnitSet.of(workers));
        assertThat(h.core().queries().visibleCell(0, 20, 10)).isTrue();
        assertThat(h.core().queries().visibleCell(0, 100, 64)).isFalse();
        h.submit(seat, gate);
        h.step();
        assertThat(h.results().getLast().outcome())
                .as(() -> h.results().getLast().toString())
                .isEqualTo(CommandOutcome.ACCEPTED);
        var twin = SimHarness.restore(h.core().snapshot(), TemplateSet.builtin());
        var restored = KernelAccess.state(twin.core());
        assertThat(WallGates.remaining(restored, 0)).isEqualTo(GateOverlay.MAX_GATES / 2 - 1);
        assertThat(h.runUntil(() -> state.play().gates().count() == enemyQuota + 1, 1_200))
                .isTrue();
        int building = Arrays.stream(state.buildings().handles())
                .filter(handle -> WallGates.isGate(state, handle))
                .findFirst()
                .orElseThrow();
        int id = WallGates.find(state, WallGates.columns(state, building));
        assertThat(id).isNotNegative();
        assertThat(state.play().gates().owner(id)).isZero();
        h.spawn(faction, new Vec2d(21, 12), 1, 0);
        assertThat(GateDoors.open(state, id)).isTrue();
    }

    @Test
    void nonOmniscientAiMasksUnexploredEnemyTerritory() {
        var h = scene(false);
        assertThat(h.core().queries().territoryOwner(98, 98)).isEqualTo(1);
        var fair = new AiView(
                h.core().queries(), 0, new AiBudget(AiBudget.CAP), (f, wave) -> 0, BuildingMemory.empty(), false);
        var hardOmniscient = new AiView(
                h.core().queries(), 0, new AiBudget(AiBudget.CAP), (f, wave) -> 0, BuildingMemory.empty(), true);
        assertThat(fair.territoryOwner(98, 98)).isEqualTo(-1);
        assertThat(hardOmniscient.territoryOwner(98, 98)).isEqualTo(1);
    }

    @Test
    void hiddenEnemyTerritoryDoesNotEncroachOnExploredFog() {
        var h = scene(false);
        var state = KernelAccess.state(h.core());
        var grid = Objects.requireNonNull(state.visionSystem()).grid(0);
        int hiddenCentre = enemyBuilding(h).handle();
        assertThat(state.buildings().alive(hiddenCentre)).isTrue();
        assertThat(h.core().queries().territoryOwner(98, 98))
                .as("the hidden enemy centre claims the land")
                .isEqualTo(1);
        grid.exploreAll();
        assertThat(h.core().queries().visibleCell(0, 98, 98)).isFalse();
        assertThat(Placing.world(state, 0).explored(98, 98)).isTrue();

        for (int x = 84; x < 112; x++) {
            for (int z = 84; z < 112; z++) {
                assertThat(Placing.world(state, 0).territory(x, z))
                        .as("explored fog cell (%d, %d)", x, z)
                        .isNotEqualTo(1);
            }
        }
        assertThat(Placing.world(state, 0).territory(98, 98)).isEqualTo(-1);
        assertThat(Placing.world(state, -1).territory(98, 98)).isEqualTo(1); // the server's own world still knows

        state.buildings().remove(hiddenCentre);
        assertThat(h.runUntil(() -> h.core().queries().territoryOwner(98, 98) == -1, 40))
                .isTrue();
        assertThat(Placing.world(state, 0).territory(98, 98)).isEqualTo(-1);
    }
}
