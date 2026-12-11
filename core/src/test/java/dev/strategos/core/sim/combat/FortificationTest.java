package dev.strategos.core.sim.combat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import com.mojang.serialization.Dynamic;
import com.mojang.serialization.JsonOps;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.content.UnitTemplate;
import dev.strategos.core.protocol.Attack;
import dev.strategos.core.protocol.SpawnBuilding;
import dev.strategos.core.protocol.SpawnUnits;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.shared.Victory;
import dev.strategos.core.sim.BuildingHurt;
import dev.strategos.core.sim.KernelAccess;
import dev.strategos.core.sim.MatchRules;
import dev.strategos.core.sim.MatchSnapshot;
import dev.strategos.core.sim.MatchState;
import dev.strategos.core.sim.PlayRules;
import dev.strategos.core.sim.UnitCreated;
import dev.strategos.core.sim.persist.MatchSnapshotCodec;
import dev.strategos.core.sim.persist.Migrations;
import dev.strategos.core.testkit.BalanceData;
import dev.strategos.core.testkit.SimHarness;
import dev.strategos.core.testkit.VoxelFixtures;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * BLD-14.1 in L1 (M14 spec §1.6 row 3), with the mod's own templates: a building of class {@code Fortification} takes
 * a hundredth of every blow after its resistances, whatever the damage type, except the crush of a {@code Siege} unit,
 * which it takes whole; a building without the class takes all of them.
 */
class FortificationTest {
    static final Path REPO = Path.of(System.getProperty("strategos.repoRoot", ".."));
    static final TemplateId WALL = new TemplateId("strategos:building/stone_wall");
    static final TemplateId GATE = new TemplateId("strategos:building/stone_wall_gate");
    static final TemplateId TOWER = new TemplateId("strategos:building/stone_tower");
    static final TemplateId CENTRE = new TemplateId("strategos:building/civic_centre");
    static final TemplateId ARCHER = new TemplateId("strategos:unit/archer");
    static final TemplateId RAM = new TemplateId("strategos:unit/ram");
    static final TemplateId CATAPULT = new TemplateId("strategos:unit/catapult");
    static final PlayerSlot P0 = new PlayerSlot(0);
    static final double[] NONE = {0, 0, 0, 0};
    static final List<String> FORTIFIED = List.of("Structure", "Wall", "Fortification");
    static final List<String> PLAIN = List.of("Structure", "Wall");

    final BalanceData data = BalanceData.read(REPO.resolve("mod/src/main/resources/data"));
    final TemplateSet set = data.compile().set();
    final SimHarness h;
    final MatchState s;

    FortificationTest() {
        h = SimHarness.builder()
                .size(96, 96)
                .yBand(0, 31, 1)
                .templates(set)
                .factions(2)
                .rules(MatchRules.DEFAULTS.withPlay(new PlayRules(Victory.NONE, true, true, false)))
                .build();
        h.publishAll(VoxelFixtures.flat(96, 96, 32, 1));
        h.step();
        s = KernelAccess.state(h.core());
    }

    static Damage packet(DamageType type, float amount) {
        return Damage.of(1, 2, type, amount);
    }

    @Test
    void theThreeStoneTemplatesAreFortifications() {
        for (TemplateId id : List.of(WALL, GATE, TOWER)) {
            UnitTemplate t = set.byId(id);
            assertThat(t).as(id.value()).isNotNull();
            assertThat(t.classes()).as(id.value()).contains("Fortification", "Wall");
        }
        assertThat(set.byId(CENTRE).classes()).doesNotContain("Fortification");
    }

    @Test
    void archerInfantryAndTorchDamageLandsAtAHundredth() {
        double archer = value(ARCHER, "Attack/Ranged/pierce");
        double spear = value(TemplateSet.INFANTRY, "Attack/Melee/hack");
        assertThat(archer).isPositive();
        assertThat(spear).isPositive();
        for (Damage d : List.of(
                packet(DamageType.PIERCE, (float) archer),
                packet(DamageType.HACK, (float) spear),
                packet(DamageType.FIRE, 5))) {
            double plain = DamageFormula.dealt(d, NONE, PLAIN, false);
            assertThat(DamageFormula.dealt(d, NONE, FORTIFIED, false)).isCloseTo(plain * 0.01, within(1e-12));
            assertThat(DamageFormula.dealt(d, NONE, FORTIFIED, true))
                    .as("a siege unit's hack, pierce and fire are no crush")
                    .isCloseTo(plain * 0.01, within(1e-12));
        }
    }

    @Test
    void theCrushOfASiegeUnitIsTakenWholeAndAnyOtherCrushAtAHundredth() {
        Damage crush = packet(DamageType.CRUSH, 40);
        assertThat(DamageFormula.dealt(crush, NONE, FORTIFIED, true)).isEqualTo(40);
        assertThat(DamageFormula.dealt(crush, NONE, FORTIFIED, false)).isCloseTo(0.4, within(1e-12));
        assertThat(DamageFormula.dealt(crush, new double[] {0, 0, 2, 0}, FORTIFIED, true))
                .as("the resistances come first")
                .isCloseTo(40 * StrictMath.pow(0.9, 2), within(1e-12));
        Damage mixed = new Damage(1, 2, 10, 0, 40, 0, List.of(), false);
        assertThat(DamageFormula.dealt(mixed, NONE, FORTIFIED, true))
                .as("only its crush part is whole")
                .isCloseTo(40 + 0.1, within(1e-12));
    }

    @Test
    void aBuildingOfAnotherClassTakesEveryBlowWhole() {
        for (Damage d : List.of(
                packet(DamageType.HACK, 10),
                packet(DamageType.PIERCE, 10),
                packet(DamageType.CRUSH, 10),
                packet(DamageType.FIRE, 10))) {
            assertThat(DamageFormula.dealt(d, NONE, PLAIN, false)).isEqualTo(10);
            assertThat(DamageFormula.dealt(d, NONE, PLAIN, true)).isEqualTo(10);
        }
        assertThat(DamageFormula.dealt(packet(DamageType.HACK, 10), NONE, List.of("Structure")))
                .isEqualTo(10);
    }

    @Test
    void aRamStrikesAWallWholeWhileTorchBearersDoAHundredthOfWhatTheyDoToAStoneCentre() {
        int wall = spawn(WALL, 1, 20, 20);
        int centre = spawn(CENTRE, 1, 60, 60); // the same resistances as the wall: both take the base's
        int[] rams = units(RAM, new Vec2d(21, 30), 1);
        int[] bearersAtWall = units(TemplateSet.INFANTRY, new Vec2d(21, 30), 4);
        int[] bearersAtCentre = units(TemplateSet.INFANTRY, new Vec2d(66, 70), 4);
        h.submit(P0, Attack.replace(UnitSet.of(rams), wall));
        h.submit(P0, Attack.replace(UnitSet.of(bearersAtWall), wall));
        h.submit(P0, Attack.replace(UnitSet.of(bearersAtCentre), centre));
        double ram = 0;
        double torchesOnWall = 0;
        double torchesOnCentre = 0;
        for (int t = 0; t < 600; t++) {
            for (BuildingHurt e : h.step().events().stream()
                    .filter(BuildingHurt.class::isInstance)
                    .map(BuildingHurt.class::cast)
                    .toList()) {
                boolean fromRam = e.attacker() == rams[0];
                if (e.handle() == wall && fromRam) {
                    ram += e.amount();
                } else if (e.handle() == wall) {
                    torchesOnWall += e.amount();
                } else if (e.handle() == centre) {
                    torchesOnCentre += e.amount();
                }
            }
            for (int unit : bearersAtCentre) {
                s.health().setDamage(Handle.index(unit), 0); // the centre's arrows would only thin them out
            }
        }
        assertThat(ram).as("the ram's blows on the wall").isPositive();
        assertThat(ram % 40).as("whole blows of its forty crush").isCloseTo(0, within(1e-3));
        assertThat(torchesOnCentre).as("the torches burn a centre").isPositive();
        assertThat(torchesOnWall).as("and a wall a hundredth as fast").isCloseTo(torchesOnCentre * 0.01, within(0.5));
        assertThat(ram)
                .as("the ram does far more than a hundred times the torches")
                .isGreaterThan(100 * torchesOnWall);
    }

    @Test
    void aCatapultsBoulderIsASiegeUnitsCrushToo() {
        assertThat(set.byId(CATAPULT).classes()).contains("Siege");
        assertThat(set.byId(RAM).classes()).contains("Siege");
        assertThat(set.byId(TemplateSet.INFANTRY).classes()).doesNotContain("Siege");
    }

    /** The boulder's frozen siege bit decides, not whoever stands at its shooter's handle when it lands. */
    @Test
    void aBoulderFromACatapultThatDiedInFlightStillDealsFullCrush() {
        int wall = spawn(WALL, 1, 20, 20);
        int[] catapult = units(CATAPULT, new Vec2d(21, 50), 1);
        int[] spearman = units(TemplateSet.INFANTRY, new Vec2d(30, 50), 1);
        double crush = value(CATAPULT, "Attack/Ranged/crush");
        int gone = Handle.of(900, 1); // a shooter that is no longer there
        double centreY = s.buildings().baseY(wall) + 1;
        assertThat(s.entities().isAlive(gone)).isFalse();
        double before = s.buildings().damage(wall);
        land(wall, gone, crush, true, centreY);
        double full = s.buildings().damage(wall) - before;
        assertThat(full).as("a frozen siege shot lands whole").isCloseTo(crush, within(1e-3));
        before = s.buildings().damage(wall);
        land(wall, gone, crush, false, centreY);
        assertThat(s.buildings().damage(wall) - before)
                .as("the same shot without the bit, from a shooter nobody can find")
                .isCloseTo(crush * 0.01, within(1e-3));
        before = s.buildings().damage(wall);
        land(wall, spearman[0], crush, false, centreY);
        assertThat(s.buildings().damage(wall) - before)
                .as("a live non-siege shooter")
                .isCloseTo(crush * 0.01, within(1e-3));
        assertThat(catapult).hasSize(1);
    }

    @Test
    void theSiegeBitIsSavedAndHashedOnlyWhenSet() {
        int[] units = units(TemplateSet.INFANTRY, new Vec2d(10.5, 10.5), 2);
        Damage plain = Damage.of(units[1], units[0], DamageType.CRUSH, 5f);
        ShotStore.Shot legacy = new ShotStore.Shot(1, units[0], units[1], 50, 10.5, 1.9, 10.5, plain);
        s.shots().restore(new ShotStore.Snapshot(2, List.of(legacy)));
        long legacyHash = h.stateHash();
        var legacyRow = row();
        assertThat(legacyRow.getAsJsonObject("damage").has("siege")).isFalse();
        ShotStore.Shot frozen = new ShotStore.Shot(1, units[0], units[1], 50, 10.5, 1.9, 10.5, plain.withSiege(true));
        s.shots().restore(new ShotStore.Snapshot(2, List.of(frozen)));
        assertThat(h.stateHash()).as("a siege shot hashes its bit").isNotEqualTo(legacyHash);
        var json = MatchSnapshotCodec.encode(JsonOps.INSTANCE, h.core().snapshot());
        assertThat(row().getAsJsonObject("damage").get("siege").getAsBoolean()).isTrue();
        MatchSnapshot decoded = MatchSnapshotCodec.decode(
                        new Dynamic<>(JsonOps.INSTANCE, json), Migrations.production())
                .getOrThrow();
        assertThat(decoded.play().shots().rows().get(0).damage().siege()).isTrue();
        s.shots().restore(new ShotStore.Snapshot(2, List.of(legacy)));
        assertThat(h.stateHash()).as("and a legacy one is as it was").isEqualTo(legacyHash);
    }

    private com.google.gson.JsonObject row() {
        return MatchSnapshotCodec.encode(JsonOps.INSTANCE, h.core().snapshot())
                .getAsJsonObject()
                .getAsJsonObject("play")
                .getAsJsonObject("shots")
                .getAsJsonArray("rows")
                .get(0)
                .getAsJsonObject();
    }

    /** A boulder of {@code crush} due now on {@code wall}, from {@code shooter}, with or without the siege bit. */
    private void land(int wall, int shooter, double crush, boolean siege, double y) {
        Damage d = Damage.of(wall, shooter, DamageType.CRUSH, (float) crush).withSiege(siege);
        var at = s.footprintOf(wall);
        ShotStore shots = new ShotStore();
        shots.restore(new ShotStore.Snapshot(
                2,
                List.of(new ShotStore.Shot(1, shooter, wall, s.tick(), at.anchorX() + 1.0, y, at.anchorZ() + 1.0, d))));
        new ShotSystem(shots).run(s);
        new CombatSystem().run(s);
    }

    double value(TemplateId id, String path) {
        UnitTemplate t = set.byId(id);
        return set.value(t.netIndex(), set.valuePaths().byPath(path).id());
    }

    int spawn(TemplateId template, int faction, int x, int z) {
        h.submit(PlayerSlot.ADMIN, new SpawnBuilding(template, new FactionSlot(faction), x, z, 0));
        h.step();
        int[] handles = s.buildings().handles();
        return handles[handles.length - 1];
    }

    int[] units(TemplateId template, Vec2d at, int count) {
        h.submit(PlayerSlot.ADMIN, new SpawnUnits(template, new FactionSlot(0), at, count, 1.5));
        return h.step().events().stream()
                .filter(UnitCreated.class::isInstance)
                .mapToInt(e -> ((UnitCreated) e).handle())
                .toArray();
    }
}
