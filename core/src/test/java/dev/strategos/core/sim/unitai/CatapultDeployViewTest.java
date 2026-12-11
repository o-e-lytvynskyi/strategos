package dev.strategos.core.sim.unitai;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.protocol.Attack;
import dev.strategos.core.protocol.Move;
import dev.strategos.core.protocol.SpawnUnits;
import dev.strategos.core.protocol.Stop;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.shared.Victory;
import dev.strategos.core.sim.DeployPhase;
import dev.strategos.core.sim.DeployView;
import dev.strategos.core.sim.MatchRules;
import dev.strategos.core.sim.PlayRules;
import dev.strategos.core.sim.ShotFired;
import dev.strategos.core.sim.TickOutputs;
import dev.strategos.core.sim.UnitCreated;
import dev.strategos.core.sim.UnitDeployChanged;
import dev.strategos.core.testkit.SimHarness;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** CMB-15: the deploy arm a client shows, as the view and the change event carry it from the unit AI's states 34 to 36. */
class CatapultDeployViewTest {
    private static final TemplateId CATAPULT = new TemplateId("strategos:unit/catapult");
    private static final TemplateId INFANTRY = new TemplateId("strategos:unit/infantry");
    private static final FactionSlot F0 = new FactionSlot(0);
    private static final FactionSlot F1 = new FactionSlot(1);

    private final List<UnitDeployChanged> changes = new ArrayList<>();

    private static SimHarness harness() {
        MatchRules rules = MatchRules.DEFAULTS.withPlay(new PlayRules(Victory.NONE, true, true, false));
        return SimHarness.builder().size(128, 128).factions(2).rules(rules).build();
    }

    private int spawn(SimHarness h, TemplateId template, FactionSlot faction, double x, double z) {
        h.submit(PlayerSlot.ADMIN, new SpawnUnits(template, faction, new Vec2d(x, z), 1, 0));
        return step(h).events().stream()
                .filter(UnitCreated.class::isInstance)
                .mapToInt(e -> ((UnitCreated) e).handle())
                .findFirst()
                .orElseThrow();
    }

    private TickOutputs step(SimHarness h) {
        TickOutputs out = h.step();
        out.events().stream()
                .filter(UnitDeployChanged.class::isInstance)
                .map(UnitDeployChanged.class::cast)
                .forEach(changes::add);
        return out;
    }

    private static DeployView arm(SimHarness h, int handle) {
        return h.queries().unit(handle).deploy();
    }

    @Test
    void theArmGoesPackedThenUnpackingWithItsProgressThenUnpacked() {
        SimHarness h = harness();
        int cat = spawn(h, CATAPULT, F0, 20, 20);
        int foe = spawn(h, INFANTRY, F1, 40, 20);

        assertThat(arm(h, cat)).as("spawns packed").isEqualTo(new DeployView(DeployPhase.PACKED, 0, 0));
        assertThat(changes).as("a spawn is no change").isEmpty();

        h.submit(PlayerSlot.ADMIN, Attack.replace(UnitSet.of(cat), foe));
        step(h);
        DeployView start = arm(h, cat);
        assertThat(start.phase()).isEqualTo(DeployPhase.UNPACKING);
        assertThat(start.ticks()).as("the template's unpackTicks").isEqualTo(60);
        assertThat(start.raised()).isLessThan(50);
        assertThat(changes).extracting(UnitDeployChanged::deploy).first().isEqualTo(start.withRaised(0));

        for (int t = 0; t < 30; t++) {
            step(h);
        }
        assertThat(arm(h, cat).phase()).isEqualTo(DeployPhase.UNPACKING);
        assertThat(arm(h, cat).raised()).as("half way up").isBetween(450, 550);

        for (int t = 0; t < 40; t++) {
            step(h);
        }
        assertThat(arm(h, cat)).as("firing is unpacked").isEqualTo(new DeployView(DeployPhase.UNPACKED, 1000, 0));
        assertThat(changes)
                .extracting(c -> c.deploy().phase())
                .as("one event for each change of phase, none for the shots")
                .containsExactly(DeployPhase.UNPACKING, DeployPhase.UNPACKED);
    }

    @Test
    void aMoveFromUnpackedPacksWithTheArmFallingThenIsPacked() {
        SimHarness h = harness();
        int cat = spawn(h, CATAPULT, F0, 20, 20);
        int foe = spawn(h, INFANTRY, F1, 40, 20);
        h.submit(PlayerSlot.ADMIN, Attack.replace(UnitSet.of(cat), foe));
        for (int t = 0; t < 61; t++) {
            step(h);
        }
        h.submit(PlayerSlot.ADMIN, new Stop(UnitSet.of(cat)));
        step(h);
        changes.clear();

        h.submit(PlayerSlot.ADMIN, Move.replace(UnitSet.of(cat), new Vec2d(32, 20)));
        step(h);
        assertThat(arm(h, cat).phase()).isEqualTo(DeployPhase.PACKING);
        assertThat(arm(h, cat).ticks()).isEqualTo(60);
        assertThat(arm(h, cat).raised()).as("starts folding from up").isGreaterThan(950);
        for (int t = 0; t < 30; t++) {
            step(h);
        }
        assertThat(arm(h, cat).raised()).as("half way down").isBetween(450, 550);
        for (int t = 0; t < 40; t++) {
            step(h);
        }
        assertThat(arm(h, cat)).as("walking is packed").isEqualTo(new DeployView(DeployPhase.PACKED, 0, 0));
        assertThat(changes)
                .extracting(c -> c.deploy().phase())
                .containsExactly(DeployPhase.PACKING, DeployPhase.PACKED);
    }

    @Test
    void aBoulderLaunchCarriesTheCatapultsSplashRadiusAndAnArrowNone() {
        SimHarness h = harness();
        int cat = spawn(h, CATAPULT, F0, 20, 20);
        int archer = spawn(h, new TemplateId("strategos:unit/archer"), F0, 20, 30);
        int foe = spawn(h, INFANTRY, F1, 40, 20);
        int foe2 = spawn(h, INFANTRY, F1, 30, 30);
        h.submit(PlayerSlot.ADMIN, Attack.replace(UnitSet.of(cat), foe));
        h.submit(PlayerSlot.ADMIN, Attack.replace(UnitSet.of(archer), foe2));
        List<ShotFired> launches = new ArrayList<>();
        for (int t = 0; t < 140; t++) {
            step(h).events().stream()
                    .filter(ShotFired.class::isInstance)
                    .map(ShotFired.class::cast)
                    .forEach(launches::add);
        }
        assertThat(launches).anyMatch(f -> f.shooter() == cat && f.splashMilli() == 3_000);
        assertThat(launches).filteredOn(f -> f.shooter() == archer).isNotEmpty().allMatch(f -> f.splashMilli() == 0);
    }

    @Test
    void aUnitWithNoDeployHasNoArmAndRaisesNoEvent() {
        SimHarness h = harness();
        int soldier = spawn(h, INFANTRY, F0, 20, 20);
        h.submit(PlayerSlot.ADMIN, Move.replace(UnitSet.of(soldier), new Vec2d(30, 20)));
        for (int t = 0; t < 20; t++) {
            step(h);
        }
        assertThat(arm(h, soldier)).isEqualTo(DeployView.NONE);
        assertThat(changes).isEmpty();
    }

    @Test
    void thePackedFormRoundTripsAndKeepsNoneAsZero() {
        assertThat(DeployView.NONE.pack())
                .as("a unit with no arm costs no synched data")
                .isZero();
        for (DeployPhase phase : DeployPhase.values()) {
            DeployView v = new DeployView(phase, 737, 1_200);
            assertThat(DeployView.unpack(v.pack())).isEqualTo(v);
        }
        assertThat(DeployView.unpack(new DeployView(DeployPhase.UNPACKING, 1000, 2047).pack()))
                .isEqualTo(new DeployView(DeployPhase.UNPACKING, 1000, 2047));
        assertThat(DeployView.unpack(7).phase()).as("an unknown code is no arm").isEqualTo(DeployPhase.NONE);
        assertThat(DeployPhase.UNPACKING.raising()).isTrue();
        assertThat(DeployPhase.PACKING.raising()).isFalse();
    }
}
