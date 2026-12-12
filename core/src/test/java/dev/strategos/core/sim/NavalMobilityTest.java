package dev.strategos.core.sim;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.content.UnitTemplate;
import dev.strategos.core.protocol.SpawnUnits;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.sim.nav.MobilityClass;
import dev.strategos.core.testkit.SimHarness;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** PATH-14: the third mobility class is named, coded and counted like the other two. */
class NavalMobilityTest {
    private static final TemplateId SHIP = new TemplateId("strategos:unit/naval_test");

    @Test
    void theThreeClassesHaveDistinctStableCodes() {
        assertThat(MobilityClass.of("naval")).isEqualTo(MobilityClass.NAVAL);
        assertThat(MobilityClass.INFANTRY.code()).isZero();
        assertThat(MobilityClass.LARGE.code()).isEqualTo(1);
        assertThat(MobilityClass.NAVAL.code()).isEqualTo(2);
        Set<Integer> codes = List.of(MobilityClass.values()).stream()
                .map(MobilityClass::code)
                .collect(Collectors.toSet());
        assertThat(codes).hasSize(MobilityClass.values().length);
        assertThat(MobilityClass.land()).containsExactly(MobilityClass.INFANTRY, MobilityClass.LARGE);
    }

    @Test
    void aNavalTemplateIsCountedAndTheWaterGridIsBuiltOnlyWhenAShipAsksForIt() {
        SimHarness h = SimHarness.builder().templates(ships()).build();
        MatchState s = KernelAccess.state(h.core());
        assertThat(s.hasLiveNavalUnits()).isFalse();
        long before = s.navigationBytes();

        h.submit(PlayerSlot.ADMIN, new SpawnUnits(SHIP, new FactionSlot(0), new Vec2d(10.5, 10.5), 1, 0));
        int ship = Handle.index(h.step().events().stream()
                .filter(UnitCreated.class::isInstance)
                .map(UnitCreated.class::cast)
                .findFirst()
                .orElseThrow()
                .handle());

        assertThat(s.hasLiveNavalUnits()).isTrue();
        assertThat(s.hasLiveLargeUnits()).isFalse();
        assertThat(s.mobility(ship)).isEqualTo(MobilityClass.NAVAL);
        assertThat(s.navigationBytes())
                .as("a ship's presence alone builds nothing")
                .isEqualTo(before);
        s.surfacesFor(ship);
        assertThat(s.navigationBytes())
                .as("its first path request builds the water grid")
                .isGreaterThan(before);
    }

    @Test
    void aMatchWithoutANavalTemplateKnowsNone() {
        SimHarness h = SimHarness.builder().build();
        MatchState s = KernelAccess.state(h.core());
        assertThat(s.hasLiveNavalUnits()).isFalse();
    }

    static TemplateSet ships() {
        return new TemplateSet(List.of(new UnitTemplate(
                SHIP,
                0,
                "Ship",
                List.of(),
                0.1875,
                45,
                "naval",
                "strategos:unit_humanoid",
                "humanoid",
                "",
                0.6f,
                1.8f,
                0.4)));
    }
}
