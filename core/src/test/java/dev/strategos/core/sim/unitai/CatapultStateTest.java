package dev.strategos.core.sim.unitai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.google.gson.JsonParser;
import com.mojang.serialization.Dynamic;
import com.mojang.serialization.JsonOps;
import dev.strategos.core.content.CorePaths;
import dev.strategos.core.content.RawTemplate;
import dev.strategos.core.content.TemplateCompiler;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.content.UnitTemplate;
import dev.strategos.core.protocol.Attack;
import dev.strategos.core.protocol.AttackGround;
import dev.strategos.core.protocol.AttackMove;
import dev.strategos.core.protocol.CommandOutcome;
import dev.strategos.core.protocol.Move;
import dev.strategos.core.protocol.QueueMode;
import dev.strategos.core.protocol.RejectReason;
import dev.strategos.core.protocol.SpawnBuilding;
import dev.strategos.core.protocol.SpawnUnits;
import dev.strategos.core.protocol.Stop;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.shared.Victory;
import dev.strategos.core.sim.CommandResult;
import dev.strategos.core.sim.CorePorts;
import dev.strategos.core.sim.KernelAccess;
import dev.strategos.core.sim.MatchCore;
import dev.strategos.core.sim.MatchRules;
import dev.strategos.core.sim.MatchState;
import dev.strategos.core.sim.PlayRules;
import dev.strategos.core.sim.ShotLanded;
import dev.strategos.core.sim.ShotRequested;
import dev.strategos.core.sim.TickInputs;
import dev.strategos.core.sim.TickOutputs;
import dev.strategos.core.sim.UnitCreated;
import dev.strategos.core.sim.build.BuildingView;
import dev.strategos.core.sim.combat.ShotAim;
import dev.strategos.core.sim.order.OrderKind;
import dev.strategos.core.sim.persist.MatchSnapshotCodec;
import dev.strategos.core.sim.persist.Migrations;
import dev.strategos.core.testkit.SimHarness;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.junit.jupiter.api.Test;

/** CMB-15: catapult deploy states, ground/building targeting, minRange enforcement, and compiler validation. */
class CatapultStateTest {
    private static final TemplateId CATAPULT = new TemplateId("strategos:unit/catapult");
    private static final TemplateId RAM = new TemplateId("strategos:unit/ram");
    private static final TemplateId ARCHER = new TemplateId("strategos:unit/archer");
    private static final TemplateId INFANTRY = new TemplateId("strategos:unit/infantry");
    private static final TemplateId HOUSE = new TemplateId("strategos:building/house");
    private static final TemplateId ARSENAL = new TemplateId("strategos:building/arsenal");
    private static final FactionSlot F0 = new FactionSlot(0);
    private static final FactionSlot F1 = new FactionSlot(1);

    private static SimHarness harness() {
        MatchRules rules = MatchRules.DEFAULTS.withPlay(new PlayRules(Victory.NONE, true, true, false));
        return SimHarness.builder().size(128, 128).factions(2).rules(rules).build();
    }

    private static int spawnUnit(SimHarness h, TemplateId template, FactionSlot faction, double x, double z) {
        h.submit(PlayerSlot.ADMIN, new SpawnUnits(template, faction, new Vec2d(x, z), 1, 0));
        TickOutputs out = h.step();
        return out.events().stream()
                .filter(UnitCreated.class::isInstance)
                .mapToInt(e -> ((UnitCreated) e).handle())
                .findFirst()
                .orElseThrow();
    }

    private static BuildingView spawnBuilding(SimHarness h, TemplateId template, FactionSlot faction, int x, int z) {
        h.submit(PlayerSlot.ADMIN, new SpawnBuilding(template, faction, x, z, 0));
        h.step();
        return h.queries().buildings().stream()
                .filter(b -> b.faction() == faction.value()
                        && b.template().equals(template)
                        && b.footprint().anchorX() == x
                        && b.footprint().anchorZ() == z)
                .findFirst()
                .orElseThrow();
    }

    private static MatchState state(MatchCore core) {
        return KernelAccess.state(core);
    }

    private static StateId leaf(SimHarness h, int handle) {
        return UnitAi.leaf(state(h.core()).ai().code(Handle.index(handle)));
    }

    private static List<ShotLanded> stepShots(SimHarness h, int ticks) {
        List<ShotLanded> landed = new java.util.ArrayList<>();
        for (int t = 0; t < ticks; t++) {
            TickOutputs out = h.step();
            out.events().stream()
                    .filter(ShotLanded.class::isInstance)
                    .map(ShotLanded.class::cast)
                    .forEach(landed::add);
        }
        return landed;
    }

    @Test
    void catapultSpawnsPackedAndUnpacksForFullCountdownBeforeFiring() {
        SimHarness h = harness();
        int cat = spawnUnit(h, CATAPULT, F0, 20, 20);
        int dummy = spawnUnit(h, INFANTRY, F1, 40, 20);

        assertThat(leaf(h, cat)).isEqualTo(UnitAi.IDLE);
        assertThat(state(h.core()).stats().deploy().has(Handle.index(cat))).isTrue();

        List<ShotRequested> requested = new ArrayList<>();
        state(h.core()).bus().subscribe(ShotRequested.class, requested::add);

        h.submit(PlayerSlot.ADMIN, Attack.replace(UnitSet.of(cat), dummy));
        h.step();
        assertThat(leaf(h, cat)).isEqualTo(UnitAi.UNPACKING);

        // Must stay UNPACKING for the full 60-tick unpackTicks countdown before entering ATTACKING.
        for (int t = 0; t < 59; t++) {
            h.step();
            assertThat(leaf(h, cat)).isEqualTo(UnitAi.UNPACKING);
            assertThat(requested).isEmpty();
        }

        h.step();
        assertThat(leaf(h, cat)).isEqualTo(UnitAi.ATTACKING);

        List<ShotLanded> shots = stepShots(h, 40);
        assertThat(shots).isNotEmpty();
        assertThat(h.queries().hitPoints(dummy)).isLessThan(h.queries().maxHitPoints(dummy));
    }

    @Test
    void unpackedCatapultPacksBeforeMovingAndReturnsToPackedIdleOnArrival() {
        SimHarness h = harness();
        int cat = spawnUnit(h, CATAPULT, F0, 20, 20);

        h.submit(PlayerSlot.ADMIN, AttackGround.replace(UnitSet.of(cat), 45, 0, 20));
        for (int t = 0; t < 61; t++) {
            h.step();
        }
        assertThat(leaf(h, cat)).isEqualTo(UnitAi.ATTACKING);

        // Stop moves to UNPACKED (deployed rest state).
        h.submit(PlayerSlot.ADMIN, new Stop(UnitSet.of(cat)));
        h.step();
        assertThat(leaf(h, cat)).isEqualTo(UnitAi.UNPACKED);

        double startX = h.queries().unit(cat).x();
        h.submit(PlayerSlot.ADMIN, Move.replace(UnitSet.of(cat), new Vec2d(32, 20)));
        h.step();
        assertThat(leaf(h, cat)).isEqualTo(UnitAi.PACKING);

        for (int t = 0; t < 59; t++) {
            h.step();
            assertThat(leaf(h, cat)).isEqualTo(UnitAi.PACKING);
            assertThat(h.queries().unit(cat).x()).isEqualTo(startX);
        }

        h.step();
        assertThat(leaf(h, cat)).isEqualTo(UnitAi.WALKING);

        for (int t = 0; t < 300 && leaf(h, cat).equals(UnitAi.WALKING); t++) {
            h.step();
        }
        assertThat(leaf(h, cat)).isEqualTo(UnitAi.IDLE);
        assertThat(h.queries().unit(cat).x()).isGreaterThan(startX + 5);
    }

    @Test
    void nonDeployUnitsNeverEnterDeployStates() {
        SimHarness h = harness();
        int archer = spawnUnit(h, ARCHER, F0, 20, 20);
        int foe = spawnUnit(h, INFANTRY, F1, 32, 20);

        h.submit(PlayerSlot.ADMIN, Attack.replace(UnitSet.of(archer), foe));
        h.step();
        assertThat(leaf(h, archer)).isEqualTo(UnitAi.ATTACKING);
        stepShots(h, 40);
        h.submit(PlayerSlot.ADMIN, new Stop(UnitSet.of(archer)));
        h.step();
        assertThat(leaf(h, archer)).isEqualTo(UnitAi.IDLE);
        h.submit(PlayerSlot.ADMIN, Move.replace(UnitSet.of(archer), new Vec2d(26, 20)));
        h.step();
        assertThat(leaf(h, archer)).isEqualTo(UnitAi.WALKING);
    }

    @Test
    void packingCountdownSurvivesSnapshotRoundTripAndHashesEqually() {
        SimHarness h = harness();
        int cat = spawnUnit(h, CATAPULT, F0, 20, 20);

        h.submit(PlayerSlot.ADMIN, AttackGround.replace(UnitSet.of(cat), 45, 0, 20));
        for (int t = 0; t < 61; t++) {
            h.step();
        }
        h.submit(PlayerSlot.ADMIN, Move.replace(UnitSet.of(cat), new Vec2d(32, 20)));
        for (int t = 0; t < 25; t++) {
            h.step();
        }
        assertThat(leaf(h, cat)).isEqualTo(UnitAi.PACKING);

        var json = MatchSnapshotCodec.encode(JsonOps.INSTANCE, h.core().snapshot());
        var decoded = MatchSnapshotCodec.decode(new Dynamic<>(JsonOps.INSTANCE, json), Migrations.production())
                .getOrThrow();
        MatchCore restored = MatchCore.restore(decoded, TemplateSet.builtin(), CorePorts.of(() -> 0L));

        assertThat(restored.stateHash()).isEqualTo(h.core().stateHash());
        assertThat(UnitAi.leaf(state(restored).ai().code(Handle.index(cat)))).isEqualTo(UnitAi.PACKING);

        // Advance both to finish the remaining 36 packing ticks.
        for (int t = 0; t < 36; t++) {
            h.step();
            restored.step(TickInputs.empty(restored.queries().tick() + 1));
        }
        assertThat(leaf(h, cat)).isEqualTo(UnitAi.WALKING);
        assertThat(UnitAi.leaf(state(restored).ai().code(Handle.index(cat)))).isEqualTo(UnitAi.WALKING);
        assertThat(restored.stateHash()).isEqualTo(h.core().stateHash());
    }

    @Test
    void attackGroundValidatesCapabilitiesBoundsMinRangeAndDealsSplash() {
        SimHarness h = harness();
        int cat = spawnUnit(h, CATAPULT, F0, 20, 20);
        int inf = spawnUnit(h, INFANTRY, F0, 22, 20);
        int allyNear = spawnUnit(h, INFANTRY, F0, 41, 20);
        BuildingView enemyHouse = spawnBuilding(h, HOUSE, F1, 38, 22);

        // Non-ranged unit refused with UNSUPPORTED.
        h.submit(PlayerSlot.ADMIN, AttackGround.replace(UnitSet.of(inf), 40, 0, 20));
        CommandResult unsupported = h.step().events().stream()
                .filter(CommandResult.class::isInstance)
                .map(CommandResult.class::cast)
                .findFirst()
                .orElseThrow();
        assertThat(unsupported.outcome()).isEqualTo(CommandOutcome.REJECTED);
        assertThat(unsupported.firstReason()).isEqualTo(RejectReason.UNSUPPORTED);

        // Out-of-bounds cell refused with OUT_OF_BOUNDS.
        h.submit(PlayerSlot.ADMIN, AttackGround.replace(UnitSet.of(cat), 200, 0, 20));
        CommandResult oob = h.step().events().stream()
                .filter(CommandResult.class::isInstance)
                .map(CommandResult.class::cast)
                .findFirst()
                .orElseThrow();
        assertThat(oob.outcome()).isEqualTo(CommandOutcome.REJECTED);
        assertThat(oob.firstReason()).isEqualTo(RejectReason.OUT_OF_BOUNDS);

        // Cell within minRange (8) refused with BELOW_MIN_RANGE.
        h.submit(PlayerSlot.ADMIN, AttackGround.replace(UnitSet.of(cat), 24, 0, 20));
        CommandResult tooClose = h.step().events().stream()
                .filter(CommandResult.class::isInstance)
                .map(CommandResult.class::cast)
                .findFirst()
                .orElseThrow();
        assertThat(tooClose.outcome()).isEqualTo(CommandOutcome.REJECTED);
        assertThat(tooClose.firstReason()).isEqualTo(RejectReason.BELOW_MIN_RANGE);

        // Valid AttackGround lands and splashes enemy building, sparing ally unit (friendlyFire = 0).
        h.submit(PlayerSlot.ADMIN, AttackGround.replace(UnitSet.of(cat), 40, 0, 20));
        List<ShotLanded> landed = stepShots(h, 120);
        assertThat(landed).isNotEmpty();
        assertThat(h.queries().hitPoints(allyNear)).isEqualTo(h.queries().maxHitPoints(allyNear));
        BuildingView afterHouse = h.queries().buildings().stream()
                .filter(b -> b.handle() == enemyHouse.handle())
                .findFirst()
                .orElseThrow();
        assertThat(afterHouse.hitPoints()).isLessThan(enemyHouse.maxHitPoints());

        // Now place an enemy unit at another cell within range and verify splash hits it too.
        int foeNear = spawnUnit(h, INFANTRY, F1, 39, 45);
        h.submit(PlayerSlot.ADMIN, AttackGround.replace(UnitSet.of(cat), 39, 0, 44));
        stepShots(h, 120);
        assertThat(h.queries().hitPoints(foeNear)).isLessThan(h.queries().maxHitPoints(foeNear));
    }

    @Test
    void siegeRangedAttacksBuildingWithRangedFireWhileRamStillBurnsAndTooCloseRefuses() {
        SimHarness h = harness();
        int cat = spawnUnit(h, CATAPULT, F0, 20, 20);
        int ram = spawnUnit(h, RAM, F0, 20, 26);
        BuildingView house = spawnBuilding(h, HOUSE, F1, 44, 20);
        BuildingView nearHouse = spawnBuilding(h, HOUSE, F1, 24, 16);

        // Near building (< minRange 8) refused with BELOW_MIN_RANGE for catapult.
        h.submit(PlayerSlot.ADMIN, Attack.replace(UnitSet.of(cat), nearHouse.handle()));
        CommandResult nearRejected = h.step().events().stream()
                .filter(CommandResult.class::isInstance)
                .map(CommandResult.class::cast)
                .findFirst()
                .orElseThrow();
        assertThat(nearRejected.outcome()).isEqualTo(CommandOutcome.REJECTED);
        assertThat(nearRejected.firstReason()).isEqualTo(RejectReason.BELOW_MIN_RANGE);

        // Far building: catapult gets OrderKind.ATTACK and fires shots; ram keeps OrderKind.BURN.
        h.submit(PlayerSlot.ADMIN, Attack.replace(UnitSet.of(cat), house.handle()));
        h.submit(PlayerSlot.ADMIN, Attack.replace(UnitSet.of(ram), house.handle()));
        h.step();

        assertThat(state(h.core()).orders().kind(Handle.index(cat))).isEqualTo(OrderKind.ATTACK);
        assertThat(state(h.core()).orders().kind(Handle.index(ram))).isEqualTo(OrderKind.BURN);

        List<ShotLanded> shots = stepShots(h, 120);
        assertThat(shots).anySatisfy(s -> assertThat(s.shooter()).isEqualTo(cat));
        BuildingView after = h.queries().buildings().stream()
                .filter(b -> b.handle() == house.handle())
                .findFirst()
                .orElseThrow();
        assertThat(after.hitPoints()).isLessThan(house.maxHitPoints());
    }

    @Test
    void attackMoveSkipsTargetsCloserThanMinRangeAndEngagesFarTarget() {
        SimHarness h = harness();
        int cat = spawnUnit(h, CATAPULT, F0, 20, 20);
        int tooNearFoe = spawnUnit(h, INFANTRY, F1, 23, 20);
        int validFoe = spawnUnit(h, INFANTRY, F1, 38, 20);

        h.submit(PlayerSlot.ADMIN, AttackMove.replace(UnitSet.of(cat), new Vec2d(50, 20)));
        List<ShotLanded> shots = stepShots(h, 120);
        assertThat(shots).isNotEmpty();
        assertThat(shots).anySatisfy(s -> assertThat(s.target()).isEqualTo(validFoe));
        assertThat(h.queries().hitPoints(tooNearFoe)).isEqualTo(h.queries().maxHitPoints(tooNearFoe));
        assertThat(h.queries().hitPoints(validFoe)).isLessThan(h.queries().maxHitPoints(validFoe));
    }

    @Test
    void attackRuleRefusesUnitCloserThanMinRangeWithTooClose() {
        SimHarness h = harness();
        int cat = spawnUnit(h, CATAPULT, F0, 20, 20);
        int closeFoe = spawnUnit(h, INFANTRY, F1, 24, 20);

        h.submit(PlayerSlot.ADMIN, Attack.replace(UnitSet.of(cat), closeFoe));
        CommandResult res = h.step().events().stream()
                .filter(CommandResult.class::isInstance)
                .map(CommandResult.class::cast)
                .findFirst()
                .orElseThrow();
        assertThat(res.outcome()).isEqualTo(CommandOutcome.REJECTED);
        assertThat(res.firstReason()).isEqualTo(RejectReason.BELOW_MIN_RANGE);
    }

    @Test
    void shotAimCellAimsAtCellCenterAndRejectsInvalidArguments() {
        ShotAim.Aim exact = ShotAim.aimCell(1L, 10L, 5L, 10.5, 20.5, 30, 2, 20, 2.0, 0.0, 1);
        assertThat(exact.landingX()).isEqualTo(30.5);
        assertThat(exact.landingY()).isEqualTo(2.0);
        assertThat(exact.landingZ()).isEqualTo(20.5);
        assertThat(exact.flightTicks()).isEqualTo(10L);

        assertThatThrownBy(() -> ShotAim.aimCell(1L, 10L, 5L, 10.5, 20.5, 30, 2, 20, 0.0, 0.0, 1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ShotAim.aimCell(1L, 10L, 5L, 10.5, 20.5, 30, 2, 20, 2.0, -0.1, 1))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void templateCompilerAcceptsSplashAndDeployAndRejectsBadKeysOrBounds() {
        String validJson = """
                {
                  "Identity": { "name": "test.cat", "icon": "minecraft:stone", "classes": "Unit Siege" },
                  "Health": { "max": 200 },
                  "UnitMotion": { "walkSpeed": 0.1, "mobility": "large" },
                  "Body": { "entityType": "strategos:unit_large", "model": "ram", "width": 2.0, "height": 2.0, "radius": 1.0 },
                  "Attack": {
                    "Ranged": {
                      "crush": 40, "minRange": 8, "range": 35, "prepare": 20, "repeat": 60, "speed": 1.5, "spread": 2.0,
                      "splash": { "radius": 3.0, "friendlyFire": 0 }
                    }
                  },
                  "Deploy": { "packTicks": 60, "unpackTicks": 120 }
                }""";
        TemplateCompiler.Result ok = TemplateCompiler.compile(List.of(new RawTemplate(
                new TemplateId("test:cat"),
                "cat.json",
                JsonParser.parseString(validJson).getAsJsonObject())));
        assertThat(ok.problems()).isEmpty();
        assertThat(ok.set()
                        .value(
                                0,
                                Objects.requireNonNull(ok.set().valuePaths().byPath(CorePaths.RANGED_MIN_RANGE))
                                        .id()))
                .isEqualTo(8.0);
        assertThat(ok.set()
                        .value(
                                0,
                                Objects.requireNonNull(ok.set().valuePaths().byPath(CorePaths.RANGED_SPLASH_RADIUS))
                                        .id()))
                .isEqualTo(3.0);
        assertThat(ok.set()
                        .value(
                                0,
                                Objects.requireNonNull(ok.set().valuePaths().byPath(CorePaths.DEPLOY_PACK_TICKS))
                                        .id()))
                .isEqualTo(60.0);
        assertThat(ok.set()
                        .value(
                                0,
                                Objects.requireNonNull(ok.set().valuePaths().byPath(CorePaths.DEPLOY_UNPACK_TICKS))
                                        .id()))
                .isEqualTo(120.0);

        String badKeyJson = """
                {
                  "Identity": { "name": "test.bad", "icon": "minecraft:stone", "classes": "Unit" },
                  "Health": { "max": 100 },
                  "UnitMotion": { "walkSpeed": 0.2 },
                  "Body": { "entityType": "strategos:unit_human", "model": "worker", "width": 0.6, "height": 1.8, "radius": 0.3 },
                  "Deploy": { "packTicks": 10, "bogus": 1 }
                }""";
        assertThat(TemplateCompiler.compile(List.of(new RawTemplate(
                                new TemplateId("test:bad"),
                                "bad.json",
                                JsonParser.parseString(badKeyJson).getAsJsonObject())))
                        .problems())
                .anyMatch(p -> p.toString().contains("bogus"));

        String badBoundsJson = """
                {
                  "Identity": { "name": "test.bounds", "icon": "minecraft:stone", "classes": "Unit" },
                  "Health": { "max": 100 },
                  "UnitMotion": { "walkSpeed": 0.2 },
                  "Body": { "entityType": "strategos:unit_human", "model": "worker", "width": 0.6, "height": 1.8, "radius": 0.3 },
                  "Deploy": { "packTicks": 1201, "unpackTicks": 10 }
                }""";
        assertThat(TemplateCompiler.compile(List.of(new RawTemplate(
                                new TemplateId("test:bounds"),
                                "bounds.json",
                                JsonParser.parseString(badBoundsJson).getAsJsonObject())))
                        .problems())
                .anyMatch(p -> p.toString().contains("packTicks"));

        TemplateSet builtin = TemplateSet.builtin();
        UnitTemplate catTemplate = Objects.requireNonNull(builtin.byId(CATAPULT));
        assertThat(catTemplate.classes()).contains("Siege", "Catapult");
        UnitTemplate arsenalTemplate = Objects.requireNonNull(builtin.byId(ARSENAL));
        String trainerUnits = builtin.text(
                arsenalTemplate.netIndex(),
                Objects.requireNonNull(builtin.tokenPaths().byPath("Trainer/units"))
                        .id());
        // City-gated: the arsenal's own list holds the ram; phase_city adds the catapult (CityPhaseTest).
        assertThat(trainerUnits).contains("strategos:unit/ram").doesNotContain("strategos:unit/catapult");
    }

    @Test
    void attackGroundBeyondRangeApproachesUnpacksAndFiresAtOrderedCellWithoutOverwritingIt() {
        SimHarness h = harness();
        int cat = spawnUnit(h, CATAPULT, F0, 20, 20);
        int idx = Handle.index(cat);
        List<ShotRequested> requested = new ArrayList<>();
        state(h.core()).bus().subscribe(ShotRequested.class, requested::add);

        // Cell (75, 0, 20) is 55.5 blocks away (> range 40).
        h.submit(PlayerSlot.ADMIN, AttackGround.replace(UnitSet.of(cat), 75, 0, 20));
        h.step();

        List<ShotLanded> landed = new ArrayList<>();
        for (int t = 0; t < 400 && landed.isEmpty(); t++) {
            assertThat(state(h.core()).orders().anchorCount(idx)).isEqualTo(1);
            assertThat(state(h.core()).orders().anchor(idx, 0)).isEqualTo(new Vec2d(75.5, 20.5));
            TickOutputs out = h.step();
            out.events().stream()
                    .filter(ShotLanded.class::isInstance)
                    .map(ShotLanded.class::cast)
                    .forEach(landed::add);
        }

        assertThat(requested).isNotEmpty();
        assertThat(requested.get(0).ground()).isTrue();
        assertThat(requested.get(0).cellX()).isEqualTo(75);
        assertThat(requested.get(0).cellY()).isEqualTo(0);
        assertThat(requested.get(0).cellZ()).isEqualTo(20);
        assertThat(landed).isNotEmpty();
        assertThat(landed.get(0).toY()).isEqualTo(0.0);
        assertThat(Math.hypot(landed.get(0).toX() - 75.5, landed.get(0).toZ() - 20.5))
                .isLessThan(6.0);
        assertThat(state(h.core()).orders().anchor(idx, 0)).isEqualTo(new Vec2d(75.5, 20.5));
    }

    @Test
    void attackGroundContinuesUntilStoppedWhenLastAndCompletesAfterOneVolleyWhenQueued() {
        // Without a queued order behind it, ground fire continues past several repeat cycles.
        SimHarness hLoop = harness();
        int catLoop = spawnUnit(hLoop, CATAPULT, F0, 20, 20);
        List<ShotRequested> loopShots = new ArrayList<>();
        state(hLoop.core()).bus().subscribe(ShotRequested.class, loopShots::add);

        hLoop.submit(PlayerSlot.ADMIN, AttackGround.replace(UnitSet.of(catLoop), 45, 0, 20));
        for (int t = 0; t < 240; t++) {
            hLoop.step();
        }
        assertThat(loopShots.size()).isGreaterThanOrEqualTo(3);
        assertThat(leaf(hLoop, catLoop)).isEqualTo(UnitAi.ATTACKING);

        // With a MOVE queued behind ground fire, one volley releases, then the catapult packs and moves.
        SimHarness hQueued = harness();
        int catQ = spawnUnit(hQueued, CATAPULT, F0, 20, 20);
        List<ShotRequested> queuedShots = new ArrayList<>();
        state(hQueued.core()).bus().subscribe(ShotRequested.class, queuedShots::add);

        hQueued.submit(PlayerSlot.ADMIN, AttackGround.replace(UnitSet.of(catQ), 45, 0, 20));
        hQueued.submit(PlayerSlot.ADMIN, new Move(UnitSet.of(catQ), new Vec2d(10, 20), QueueMode.QUEUE, 0));
        boolean sawPacking = false;
        for (int t = 0; t < 350; t++) {
            hQueued.step();
            if (leaf(hQueued, catQ).equals(UnitAi.PACKING)) {
                sawPacking = true;
            }
            if (leaf(hQueued, catQ).equals(UnitAi.IDLE)) {
                break;
            }
        }
        assertThat(queuedShots).hasSize(1);
        assertThat(sawPacking).isTrue();
        assertThat(leaf(hQueued, catQ)).isEqualTo(UnitAi.IDLE);
        assertThat(hQueued.queries().unit(catQ).x()).isLessThan(12.0);
    }
}
