package dev.strategos.core.sim.naval;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.Attack;
import dev.strategos.core.protocol.RejectReason;
import dev.strategos.core.protocol.SpawnBuilding;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.sim.BuildingHurt;
import dev.strategos.core.sim.ShotFired;
import dev.strategos.core.sim.UnitDied;
import dev.strategos.core.sim.UnitHurt;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * UNIT-08 in L1, what a warship and a hull in a fight do under CMB-04's rules, the archer's path and no other: a
 * warship fires on a land unit in range, each hit twice an archer's against the same armour (1); it cannot be ordered
 * against a building, as an archer cannot (2); it fires on an enemy ship (3); a hull at the shore is hurt by a blow
 * from land and by an archer's arrows (4); a melee land unit ordered against a hull in deep water never damages it
 * (5); a ship that has taken all its hit points sinks like any unit (6).
 */
class NavalCombatTest {
    private static final TemplateId ARCHER = new TemplateId("strategos:unit/archer");
    private static final TemplateId HOUSE = new TemplateId("strategos:building/house");
    private static final TemplateId INFANTRY = TemplateSet.INFANTRY;

    @Test
    void aWarshipFiresOnALandUnitInRangeAndEachHitIsTwoArchersAgainstTheSameArmour() {
        NavalScene n = new NavalScene();
        int ship = n.train(NavalScene.WARSHIP);
        int[] archers = n.units(ARCHER, 0, 20, 16, 1);
        int[] foes = n.units(INFANTRY, 1, 30, 14, 2); // 19 blocks from the ship, 10 from the archer
        n.h.submit(NavalScene.P0, Attack.replace(UnitSet.of(ship), foes[0]));
        n.h.submit(NavalScene.P0, Attack.replace(UnitSet.of(archers[0]), foes[1]));
        int before = n.h.events(ShotFired.class).size();
        n.h.runTicks(400);

        assertThat(n.h.events(ShotFired.class).size()).as("it shot").isGreaterThan(before);
        List<UnitHurt> hurt = n.h.events(UnitHurt.class);
        List<UnitHurt> byShip = hurt.stream().filter(e -> e.attacker() == ship).toList();
        List<UnitHurt> byArcher =
                hurt.stream().filter(e -> e.attacker() == archers[0]).toList();
        assertThat(byShip).as("the warship's arrows hit a land unit").isNotEmpty();
        assertThat(byArcher).isNotEmpty();
        assertThat(byShip.get(0).amount())
                .as("32 pierce against the archer's 16, the same armour")
                .isEqualTo(2 * byArcher.get(0).amount());
        assertThat(byShip).as("at the unit it was told to hit").anyMatch(e -> e.handle() == foes[0]);
        n.h.assertInvariants();
    }

    @Test
    void aShipIsHurtAsAnyUnitIsByWhateverReachesItAnArchersArrowsAndABlowAtTheShore() {
        NavalScene n = new NavalScene();
        int ship = n.train(NavalScene.TRANSPORT);
        int i = Handle.index(ship);
        n.s.motion().set(i, 28.5, n.s.motion().y(i), 20.5, 0f); // at the shore, its landing's water
        int[] foes = n.units(INFANTRY, 1, 28, 17, 1);
        int[] archers = n.units(ARCHER, 1, 20, 12, 1);
        n.h.runTicks(2);
        double hp = n.s.health().damage(i);
        n.h.submit(PlayerSlot.ADMIN, Attack.replace(UnitSet.of(foes[0]), ship));
        n.h.runTicks(200);
        double afterBlows = n.s.health().damage(i);
        assertThat(afterBlows)
                .as("a blow at the shore reaches a hull beside it")
                .isGreaterThan(hp);
        n.h.submit(PlayerSlot.ADMIN, Attack.replace(UnitSet.of(archers[0]), ship));
        n.h.runTicks(300);
        assertThat(n.s.health().damage(i)).as("an archer's arrows reach it too").isGreaterThan(afterBlows);
        assertThat(n.h.events(UnitHurt.class).stream()
                        .filter(e -> e.handle() == ship)
                        .map(UnitHurt::attacker))
                .contains(foes[0], archers[0]);
    }

    @Test
    void aWarshipCannotBeOrderedAgainstABuildingAsAnArcherCannotBecauseOnlySiegeStrikesStone() {
        NavalScene n = new NavalScene();
        int ship = n.train(NavalScene.WARSHIP);
        int[] archers = n.units(ARCHER, 0, 20, 12, 1);
        n.h.submit(PlayerSlot.ADMIN, new SpawnBuilding(HOUSE, new FactionSlot(1), 24, 8, 0));
        n.h.step();
        int[] handles = n.s.buildings().handles();
        int target = handles[handles.length - 1];

        n.h.submit(NavalScene.P0, Attack.replace(UnitSet.of(ship), target));
        n.h.step();
        var byShip = n.h.results().get(n.h.results().size() - 1);
        n.h.submit(NavalScene.P0, Attack.replace(UnitSet.of(archers[0]), target));
        n.h.step();
        var byArcher = n.h.results().get(n.h.results().size() - 1);

        assertThat(byShip.firstReason()).as("the archer's rule, no other").isEqualTo(RejectReason.UNSUPPORTED);
        assertThat(byArcher.firstReason()).isEqualTo(RejectReason.UNSUPPORTED);
        n.h.runTicks(100);
        assertThat(n.h.events(BuildingHurt.class)).isEmpty();
    }

    @Test
    void aWarshipFiresOnAnEnemyShip() {
        NavalScene n = new NavalScene();
        int ship = n.train(NavalScene.WARSHIP);
        int[] foes = n.units(NavalScene.WARSHIP, 1, 24, 30, 1);
        n.h.submit(NavalScene.P0, Attack.replace(UnitSet.of(ship), foes[0]));
        n.h.runTicks(400);

        assertThat(n.h.events(UnitHurt.class))
                .as("a ship is hurt by a ship's arrows")
                .anyMatch(e -> e.handle() == foes[0] && e.attacker() == ship);
    }

    @Test
    void aMeleeLandUnitOrderedAgainstAHullInDeepWaterNeverDamagesIt() {
        NavalScene n = new NavalScene();
        int ship = n.train(NavalScene.TRANSPORT);
        int i = Handle.index(ship);
        n.s.motion().set(i, 28.5, n.s.motion().y(i), 44.5, 0f); // deep: four blocks, nowhere to stand or wade
        int[] foes = n.units(INFANTRY, 1, 28, 17, 1);
        n.h.runTicks(2);
        double before = n.s.health().damage(i);
        n.h.submit(PlayerSlot.ADMIN, Attack.replace(UnitSet.of(foes[0]), ship));
        n.h.runTicks(600);

        assertThat(n.s.health().damage(i)).as("out of a spear's reach").isEqualTo(before);
        assertThat(n.h.events(UnitHurt.class)).noneMatch(e -> e.handle() == ship);
        n.h.assertInvariants();
    }

    @Test
    void aWarshipThatHasTakenAllItsHitPointsSinksAndDiesLikeAnyUnit() {
        NavalScene n = new NavalScene();
        int ship = n.train(NavalScene.WARSHIP);
        int i = Handle.index(ship);
        n.s.health().setDamage(i, n.s.stats().maxHealth(i) - 1);
        int[] archers = n.units(ARCHER, 1, 14, 18, 1);
        n.h.submit(PlayerSlot.ADMIN, Attack.replace(UnitSet.of(archers[0]), ship));
        assertThat(n.h.runUntil(() -> !n.s.entities().isAlive(ship), 600)).isTrue();
        assertThat(n.h.events(UnitDied.class)).anyMatch(e -> e.handle() == ship);
        n.h.assertInvariants();
    }
}
