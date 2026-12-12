package dev.strategos.core.sim.combat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.google.gson.JsonObject;
import com.mojang.serialization.Dynamic;
import com.mojang.serialization.JsonOps;
import dev.strategos.core.content.CorePaths;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.SpawnBuilding;
import dev.strategos.core.protocol.SpawnUnits;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.sim.CorePorts;
import dev.strategos.core.sim.DiplomacySetup;
import dev.strategos.core.sim.KernelAccess;
import dev.strategos.core.sim.MatchCore;
import dev.strategos.core.sim.MatchSnapshot;
import dev.strategos.core.sim.MatchState;
import dev.strategos.core.sim.UnitDied;
import dev.strategos.core.sim.UnitHurt;
import dev.strategos.core.sim.diplomacy.DiplomacyState;
import dev.strategos.core.sim.persist.MatchSnapshotCodec;
import dev.strategos.core.sim.persist.Migrations;
import dev.strategos.core.testkit.Seeds;
import dev.strategos.core.testkit.SimHarness;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** L1 tests for CMB-15 splash damage, falloff, friendly-fire rules, determinism and shot persistence/hashing. */
class SplashTest {
    private static final TemplateId HOUSE = new TemplateId("strategos:building/house");
    private static final TemplateId PIG = new TemplateId("strategos:unit/pig");

    @Test
    void corePathsDeclareSplashRadiusAndFriendlyFireBounds() {
        assertThat(CorePaths.RANGED_SPLASH_RADIUS).isEqualTo("Attack/Ranged/splash/radius");
        assertThat(CorePaths.RANGED_SPLASH_FRIENDLY_FIRE).isEqualTo("Attack/Ranged/splash/friendlyFire");
        assertThat(CorePaths.min(CorePaths.RANGED_SPLASH_RADIUS)).isZero();
        assertThat(CorePaths.max(CorePaths.RANGED_SPLASH_RADIUS)).isPositive();
        assertThat(CorePaths.min(CorePaths.RANGED_SPLASH_FRIENDLY_FIRE)).isZero();
        assertThat(CorePaths.max(CorePaths.RANGED_SPLASH_FRIENDLY_FIRE)).isEqualTo(1);
    }

    @Test
    void integerFalloffFollowsLinearFormulaAtKeyDistances() {
        int r = 3_000;
        assertThat(Splash.falloff(0, r)).isEqualTo(1_000);
        assertThat(Splash.falloff(r / 2, r)).isEqualTo(500);
        assertThat(Splash.falloff(r - 1, r)).isEqualTo(1);
        assertThat(Splash.falloff(r, r)).isZero();
        assertThat(Splash.falloff(r + 500, r)).isZero();
        assertThat(Splash.falloff(0, 0)).isZero();
    }

    @Test
    void unitSplashAppliesFalloffAtZeroHalfBeforeEdgeEdgeAndBeyondThroughCombatSystem() {
        SimHarness h = SimHarness.builder().size(64, 64).factions(2).build();
        int shooter = h.spawn(new FactionSlot(0), new Vec2d(5.5, 10.5), 1, 0)[0];
        int[] victims = h.spawn(new FactionSlot(1), new Vec2d(20.5, 20.5), 5, 0);
        MatchState s = KernelAccess.state(h.core());
        // Impact at (20.5, 20.5) with r = 3000 milliblocks (3.0 blocks):
        // d = 0, r/2 (1.5), r - epsilon (2.999), r (3.0), beyond (4.0)
        s.motion().set(Handle.index(victims[0]), 20.5, 1, 20.5, 0);
        s.motion().set(Handle.index(victims[1]), 22.0, 1, 20.5, 0);
        s.motion().set(Handle.index(victims[2]), 23.499, 1, 20.5, 0);
        s.motion().set(Handle.index(victims[3]), 23.5, 1, 20.5, 0);
        s.motion().set(Handle.index(victims[4]), 24.5, 1, 20.5, 0);
        s.spatial().rebuild(s);

        Damage base = Damage.of(victims[0], shooter, DamageType.CRUSH, 1_000f);
        ShotStore shots = new ShotStore();
        shots.restore(new ShotStore.Snapshot(
                2,
                List.of(new ShotStore.Shot(
                        1, shooter, victims[0], s.tick(), 20.5, 1.9, 20.5, base, null, 3_000, false))));
        new ShotSystem(shots).run(s);
        new CombatSystem().run(s);

        // victims[0] took direct hit (1000f), NOT hit twice by splash; infantry has 100 HP so victims[0] and [1] die
        assertThat(s.entities().isAlive(victims[0])).isFalse();
        assertThat(s.entities().isAlive(victims[1])).isFalse();
        assertThat(s.health().damage(Handle.index(victims[2]))).isEqualTo(1.0);
        assertThat(s.health().damage(Handle.index(victims[3]))).isZero();
        assertThat(s.health().damage(Handle.index(victims[4]))).isZero();

        List<UnitHurt> hurts = s.outputs().stream()
                .filter(UnitHurt.class::isInstance)
                .map(UnitHurt.class::cast)
                .toList();
        assertThat(hurts).extracting(UnitHurt::handle).containsExactly(victims[0], victims[1], victims[2]);
        assertThat(hurts.get(0).amount()).isEqualTo(1_000f);
        assertThat(hurts.get(1).amount()).isEqualTo(500f);
        assertThat(hurts.get(2).amount()).isEqualTo(1f);
    }

    @Test
    void splashPassesThroughDamageFormulaResistancesAndBonuses() {
        SimHarness h = SimHarness.builder().size(64, 64).factions(2).build();
        int shooter = h.spawn(new FactionSlot(0), new Vec2d(5.5, 10.5), 1, 0)[0];
        // Archer has Resistance/crush = 1 (0.9^1 = 0.9) and class "Archer"
        h.submit(
                PlayerSlot.ADMIN,
                new SpawnUnits(
                        new TemplateId("strategos:unit/archer"), new FactionSlot(1), new Vec2d(22.0, 20.5), 1, 0));
        h.step();
        MatchState s = KernelAccess.state(h.core());
        int archer = -1;
        for (int i = 0; i < s.entities().highWater(); i++) {
            if (s.entities().aliveAt(i) && s.identity().faction(i) == 1) {
                archer = s.entities().handleAt(i);
                break;
            }
        }
        assertThat(archer).isNotEqualTo(-1);
        s.motion().set(Handle.index(archer), 22.0, 1, 20.5, 0);
        s.spatial().rebuild(s);

        // d = 1500 out of r = 3000 -> falloff = 500; 20 crush * 500/1000 * 0.9^1 * 1.5 bonus = 13.5
        Damage base = new Damage(archer, shooter, 0f, 0f, 20f, 0f, List.of(new Damage.Bonus("Archer", 1.5f)), false);
        ShotStore.Shot shot =
                new ShotStore.Shot(1, shooter, archer, s.tick(), 20.5, 1.9, 20.5, base, null, 3_000, false);
        Splash.apply(s, shot, Handle.NONE);
        new CombatSystem().run(s);

        assertThat(s.health().damage(Handle.index(archer))).isEqualTo(13.5);
    }

    @Test
    void splashHitsBuildingsAtTheirNearestFootprintCell() {
        SimHarness h = SimHarness.builder().size(64, 64).factions(2).build();
        int shooter = h.spawn(new FactionSlot(0), new Vec2d(5.5, 10.5), 1, 0)[0];
        // House is 5x5: anchor (20, 20) covers x in 20..24, z in 20..24; center is (22.5, 22.5)
        h.submit(PlayerSlot.ADMIN, new SpawnBuilding(HOUSE, new FactionSlot(1), 20, 20, 0));
        // Second house far away, outside splash radius
        h.submit(PlayerSlot.ADMIN, new SpawnBuilding(HOUSE, new FactionSlot(1), 40, 20, 0));
        h.step();

        MatchState s = KernelAccess.state(h.core());
        int[] buildings = s.buildings().handles();
        assertThat(buildings).hasSize(2);
        int near = s.buildings().anchorX(buildings[0]) == 20 ? buildings[0] : buildings[1];
        int far = near == buildings[0] ? buildings[1] : buildings[0];

        // Impact at (18.5, 22.5) with r = 4000 (4.0 blocks):
        // Nearest cell of near house is (20, 22) -> center (20.5, 22.5), distance = 2.0 -> falloff = 500
        // Building center (22.5, 22.5) is 4.0 away, so only nearest-cell distance produces damage
        Damage base = Damage.of(near, shooter, DamageType.CRUSH, 100f);
        ShotStore.Shot shot = new ShotStore.Shot(1, shooter, near, s.tick(), 18.5, 1.0, 22.5, base, null, 4_000, false);
        Splash.apply(s, shot, Handle.NONE);
        new CombatSystem().run(s);

        assertThat(s.buildings().damage(near)).isEqualTo(50.0);
        assertThat(s.buildings().damage(far)).isZero();
    }

    @Test
    void friendlyFireFlagAndLockedTeamRulesControlOwnAlliedEnemyAndGaiaTargets() {
        // Unlocked teams: friendlyFire=false skips own & ally, hits enemy & gaia; friendlyFire=true hits all
        checkFriendlyFire(false, false, false, false, true, true);
        checkFriendlyFire(false, true, true, true, true, true);
        // Locked teams: friendlyFire=true still obeys DamageOrigins (blocks own & ally, hits enemy & gaia)
        checkFriendlyFire(true, false, false, false, true, true);
        checkFriendlyFire(true, true, false, false, true, true);
    }

    private static void checkFriendlyFire(
            boolean locked,
            boolean friendlyFire,
            boolean expectOwn,
            boolean expectAlly,
            boolean expectEnemy,
            boolean expectGaia) {
        SimHarness h = SimHarness.builder().size(64, 64).factions(3).build();
        if (locked) {
            DiplomacyState diplomacy =
                    DiplomacyState.identity(3).withTeam(new FactionSlot(1), 0).lockTeams();
            h.schedule(1, new DiplomacySetup(diplomacy.snapshot()));
        } else {
            JsonObject snapJson = MatchSnapshotCodec.encode(
                            JsonOps.INSTANCE, h.core().snapshot())
                    .getAsJsonObject();
            JsonObject diplomacyJson = snapJson.getAsJsonObject("play").getAsJsonObject("diplomacy");
            var teams = diplomacyJson.getAsJsonArray("teams");
            teams.set(1, new com.google.gson.JsonPrimitive(0));
            MatchSnapshot unlockedAllies = MatchSnapshotCodec.decode(
                            new Dynamic<>(JsonOps.INSTANCE, snapJson), Migrations.production())
                    .getOrThrow();
            h = SimHarness.restore(unlockedAllies, TemplateSet.builtin());
        }
        int shooter = h.spawn(new FactionSlot(0), new Vec2d(5.5, 5.5), 1, 0)[0];
        int own = h.spawn(new FactionSlot(0), new Vec2d(20.5, 20.5), 1, 0)[0];
        int ally = h.spawn(new FactionSlot(1), new Vec2d(20.5, 20.5), 1, 0)[0];
        int enemy = h.spawn(new FactionSlot(2), new Vec2d(20.5, 20.5), 1, 0)[0];
        h.submit(PlayerSlot.ADMIN, new SpawnUnits(PIG, new FactionSlot(3), new Vec2d(20.5, 20.5), 1, 0));
        h.step();

        MatchState s = KernelAccess.state(h.core());
        int gaia = -1;
        for (int i = 0; i < s.entities().highWater(); i++) {
            if (s.entities().aliveAt(i) && s.identity().faction(i) == s.gaia()) {
                gaia = s.entities().handleAt(i);
                break;
            }
        }
        assertThat(gaia).isNotEqualTo(-1);
        for (int unit : new int[] {own, ally, enemy, gaia}) {
            s.motion().set(Handle.index(unit), 20.5, 1, 20.5, 0);
        }
        s.spatial().rebuild(s);

        Damage base = DamageOrigins.captureAttack(s, Damage.of(enemy, shooter, DamageType.CRUSH, 5f));
        ShotStore.Shot shot =
                new ShotStore.Shot(1, shooter, enemy, s.tick(), 20.5, 1.9, 20.5, base, null, 2_000, friendlyFire);
        Splash.apply(s, shot, Handle.NONE);
        new CombatSystem().run(s);

        assertThat(s.health().damage(Handle.index(own)) > 0).as("own").isEqualTo(expectOwn);
        assertThat(s.health().damage(Handle.index(ally)) > 0).as("ally").isEqualTo(expectAlly);
        assertThat(s.health().damage(Handle.index(enemy)) > 0).as("enemy").isEqualTo(expectEnemy);
        assertThat(s.health().damage(Handle.index(gaia)) > 0).as("gaia").isEqualTo(expectGaia);
    }

    @Test
    void primaryTargetIsNotHitTwiceEvenWhenInsideSplashRadius() {
        SimHarness h = SimHarness.builder().size(64, 64).factions(2).build();
        int shooter = h.spawn(new FactionSlot(0), new Vec2d(5.5, 20.5), 1, 0)[0];
        int primary = h.spawn(new FactionSlot(1), new Vec2d(20.5, 20.5), 1, 0)[0];
        int bystander = h.spawn(new FactionSlot(1), new Vec2d(21.5, 20.5), 1, 0)[0];
        MatchState s = KernelAccess.state(h.core());
        s.motion().set(Handle.index(primary), 20.5, 1, 20.5, 0);
        s.motion().set(Handle.index(bystander), 21.5, 1, 20.5, 0);
        s.spatial().rebuild(s);

        Damage base = Damage.of(primary, shooter, DamageType.CRUSH, 20f);
        ShotStore shots = new ShotStore();
        shots.restore(new ShotStore.Snapshot(
                2,
                List.of(new ShotStore.Shot(1, shooter, primary, s.tick(), 20.5, 1.9, 20.5, base, null, 2_000, false))));
        new ShotSystem(shots).run(s);
        new CombatSystem().run(s);

        assertThat(s.health().damage(Handle.index(primary))).isEqualTo(20.0);
        assertThat(s.health().damage(Handle.index(bystander))).isEqualTo(10.0);
        assertThat(s.outputs().stream().filter(UnitHurt.class::isInstance)).hasSize(2);
    }

    @Test
    void splashOrderAndOutcomeAreDeterministicWhenGridCellOrderIsShuffled() {
        // Place units across different UnitGrid cells (CELL=8) so scanning cells visits higher handle before lower;
        // then swap positions to reverse the scan order: damage/death order must stay sorted by handle.
        List<Integer> firstHurtOrder = runAcrossCellBoundary(false);
        List<Integer> secondHurtOrder = runAcrossCellBoundary(true);
        assertThat(firstHurtOrder).isEqualTo(secondHurtOrder);
    }

    private static List<Integer> runAcrossCellBoundary(boolean swapPositions) {
        SimHarness h = SimHarness.builder().size(64, 64).factions(2).build();
        int shooter = h.spawn(new FactionSlot(0), new Vec2d(2.5, 2.5), 1, 0)[0];
        int[] victims = h.spawn(new FactionSlot(1), new Vec2d(10.5, 10.5), 3, 0);
        h.submit(PlayerSlot.ADMIN, new SpawnBuilding(HOUSE, new FactionSlot(1), 10, 10, 0));
        h.step();

        MatchState s = KernelAccess.state(h.core());
        int house = s.buildings().handles()[0];
        // Cell boundary at x = 8.0 and x = 16.0: impact at (9.0, 10.5) with r = 4.0
        double[] xs = swapPositions ? new double[] {7.5, 8.5, 10.5} : new double[] {10.5, 8.5, 7.5};
        for (int k = 0; k < 3; k++) {
            s.motion().set(Handle.index(victims[k]), xs[k], 1, 10.5, 0);
        }
        s.spatial().rebuild(s);

        Damage base = Damage.of(victims[0], shooter, DamageType.CRUSH, 500f);
        ShotStore.Shot shot =
                new ShotStore.Shot(1, shooter, victims[0], s.tick(), 9.0, 1.9, 10.5, base, null, 4_000, false);
        Splash.apply(s, shot, Handle.NONE);

        List<Damage> queued = s.takeDamage();
        List<Integer> targets = queued.stream().map(Damage::target).toList();
        assertThat(targets).containsExactly(victims[0], victims[1], victims[2], house);

        queued.forEach(s::queueDamage);
        new CombatSystem().run(s);
        List<Integer> died = s.outputs().stream()
                .filter(UnitDied.class::isInstance)
                .map(e -> ((UnitDied) e).handle())
                .toList();
        assertThat(died).containsExactly(victims[0], victims[1], victims[2]);
        return new ArrayList<>(targets);
    }

    @Test
    void legacyShotWithoutSplashRoundTripsToIdenticalBytesAndHashAndSplashShotHashesAndRoundTrips() {
        SimHarness h = SimHarness.builder().seed(Seeds.first("canary")).build();
        int[] units = h.spawn(new FactionSlot(0), new Vec2d(10.5, 10.5), 2, 0);
        MatchState state = KernelAccess.state(h.core());
        Damage d = Damage.of(units[1], units[0], DamageType.PIERCE, 5f);

        // Pre-change shot (no splash) via legacy constructor and via explicit (0, false)
        ShotStore.Shot legacy = new ShotStore.Shot(1, units[0], units[1], 12, 10.5, 1.9, 10.5, d);
        ShotStore.Shot zeroSplash = new ShotStore.Shot(1, units[0], units[1], 12, 10.5, 1.9, 10.5, d, null, 0, true);
        assertThat(zeroSplash).isEqualTo(legacy);

        state.shots().restore(new ShotStore.Snapshot(2, List.of(legacy)));
        long legacyHash = h.stateHash();
        JsonObject legacyJson =
                MatchSnapshotCodec.encode(JsonOps.INSTANCE, h.core().snapshot()).getAsJsonObject();
        JsonObject legacyRow = legacyJson
                .getAsJsonObject("play")
                .getAsJsonObject("shots")
                .getAsJsonArray("rows")
                .get(0)
                .getAsJsonObject();
        assertThat(legacyRow.has("splashRadius")).isFalse();
        assertThat(legacyRow.has("splashFriendlyFire")).isFalse();

        MatchSnapshot decodedLegacy = MatchSnapshotCodec.decode(
                        new Dynamic<>(JsonOps.INSTANCE, legacyJson), Migrations.production())
                .getOrThrow();
        assertThat(MatchSnapshotCodec.encode(JsonOps.INSTANCE, decodedLegacy).getAsJsonObject())
                .isEqualTo(legacyJson);
        assertThat(MatchCore.restore(decodedLegacy, TemplateSet.builtin(), CorePorts.of(() -> 0L))
                        .stateHash())
                .isEqualTo(legacyHash);

        // Splash shot (r > 0) writes both fields, changes hash, and round-trips identically
        ShotStore.Shot splashOff =
                new ShotStore.Shot(1, units[0], units[1], 12, 10.5, 1.9, 10.5, d, null, 3_000, false);
        state.shots().restore(new ShotStore.Snapshot(2, List.of(splashOff)));
        long splashOffHash = h.stateHash();
        assertThat(splashOffHash).isNotEqualTo(legacyHash);
        JsonObject splashOffJson =
                MatchSnapshotCodec.encode(JsonOps.INSTANCE, h.core().snapshot()).getAsJsonObject();
        JsonObject splashOffRow = splashOffJson
                .getAsJsonObject("play")
                .getAsJsonObject("shots")
                .getAsJsonArray("rows")
                .get(0)
                .getAsJsonObject();
        assertThat(splashOffRow.get("splashRadius").getAsInt()).isEqualTo(3_000);
        assertThat(splashOffRow.get("splashFriendlyFire").getAsBoolean()).isFalse();

        ShotStore.Shot splashOn = new ShotStore.Shot(1, units[0], units[1], 12, 10.5, 1.9, 10.5, d, null, 3_000, true);
        state.shots().restore(new ShotStore.Snapshot(2, List.of(splashOn)));
        long splashOnHash = h.stateHash();
        assertThat(splashOnHash).isNotEqualTo(splashOffHash).isNotEqualTo(legacyHash);

        MatchSnapshot roundTripped = MatchSnapshotCodec.decode(
                        new Dynamic<>(
                                JsonOps.INSTANCE,
                                MatchSnapshotCodec.encode(
                                        JsonOps.INSTANCE, h.core().snapshot())),
                        Migrations.production())
                .getOrThrow();
        assertThat(roundTripped.play().shots().rows().get(0)).isEqualTo(splashOn);
        assertThat(MatchCore.restore(roundTripped, TemplateSet.builtin(), CorePorts.of(() -> 0L))
                        .stateHash())
                .isEqualTo(splashOnHash);

        // Launch propagates splash fields into Shot
        ShotStore store = new ShotStore();
        ShotStore.Shot launched = store.launch(
                Seeds.first("canary"), 5, new ShotStore.Launch(1, 2, 3, 10, 1, 10, 0, 0, 1, 0, d, 3_000, true));
        assertThat(launched.splashRadius()).isEqualTo(3_000);
        assertThat(launched.splashFriendlyFire()).isTrue();
        assertThatThrownBy(() -> new ShotStore.Launch(1, 2, 3, 10, 1, 10, 0, 0, 1, 0, d, -1, false))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ShotStore.Shot(1, units[0], units[1], 5, 10, 1, 10, d, null, -1, false))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
