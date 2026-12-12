package dev.strategos.devtools;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.RuleChange;
import dev.strategos.core.protocol.SpawnSites;
import dev.strategos.core.protocol.SpawnUnits;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.shared.Victory;
import dev.strategos.core.sim.MatchRules;
import dev.strategos.core.sim.PlayRules;
import dev.strategos.core.testkit.SimHarness;
import dev.strategos.core.testkit.VoxelFixtures;
import org.junit.jupiter.api.Test;

/**
 * The pure parts of M14's goldens scenario at L1 (T32): the scenes' timeline and what the core does with them. The same
 * commands the scenario sends, on the core's harness, leave an owned site's glass claimed by the first freeze and both
 * wonders' countdowns running by the second, so a frame is shot of the state it is named for.
 */
class M14GoldensScenarioTest {
    private static SimHarness match() {
        PlayRules play = new PlayRules(Victory.SITES, true, false, false, false, false, M14GoldensScenario.QUICK);
        SimHarness h = SimHarness.builder()
                .size(M14GoldensScenario.SIZE, M14GoldensScenario.SIZE)
                .yBand(0, 31, 1)
                .factions(2)
                .templates(TemplateSet.builtin())
                .rules(MatchRules.DEFAULTS.withPlay(play))
                .build();
        h.publishAll(VoxelFixtures.flat(M14GoldensScenario.SIZE, M14GoldensScenario.SIZE, 32, 1));
        return h;
    }

    private static int local(int world) {
        return M14GoldensScenario.SIZE / 2 + world;
    }

    @Test
    void theScenesFollowOneAnotherOnTheMatchsClock() {
        assertThat(M14GoldensScenario.FREEZE_SITE).isPositive();
        assertThat(M14GoldensScenario.START_WONDERS).isGreaterThan(M14GoldensScenario.FREEZE_SITE);
        assertThat(M14GoldensScenario.FREEZE_WONDERS).isGreaterThan(M14GoldensScenario.START_WONDERS);
    }

    @Test
    void everyPlacedThingStandsInsideTheMatchAndTheScenesDoNotShareGround() {
        int half = M14GoldensScenario.SIZE / 2;
        for (int[][] group :
                new int[][][] {M14GoldensScenario.SITES, M14GoldensScenario.CENTRES, M14GoldensScenario.WONDERS}) {
            for (int[] at : group) {
                assertThat(Math.abs(at[0])).isLessThan(half - 12);
                assertThat(Math.abs(at[1])).isLessThan(half - 12);
            }
        }
        for (int[] site : M14GoldensScenario.SITES) {
            for (int[] wonder : M14GoldensScenario.WONDERS) {
                assertThat(Math.hypot(site[0] - wonder[0], site[1] - wonder[1]))
                        .as("the second frame holds no site")
                        .isGreaterThan(40);
            }
        }
    }

    @Test
    void theSiteIsOwnedByTheFirstFreezeAndBothCountdownsRunByTheSecond() {
        SimHarness h = match();
        int[][] sites = M14GoldensScenario.SITES;
        h.submit(
                PlayerSlot.ADMIN,
                new SpawnSites(
                        java.util.List.of(
                                new SpawnSites.Cell(local(sites[0][0]), local(sites[0][1])),
                                new SpawnSites.Cell(local(sites[1][0]), local(sites[1][1]))),
                        0));
        for (int k = 0; k < 3; k++) {
            h.submit(
                    PlayerSlot.ADMIN,
                    new SpawnUnits(
                            TemplateSet.INFANTRY,
                            new FactionSlot(0),
                            new Vec2d(local(sites[0][0]) + 0.5 + 2 * (k - 1), local(sites[0][1]) + 4.5),
                            1,
                            0));
        }
        for (long t = 0; t < M14GoldensScenario.FREEZE_SITE; t++) {
            h.step();
        }
        assertThat(h.queries().siteCount()).isEqualTo(2);
        assertThat(h.queries().worldClaims())
                .as("one site owned, one still neutral")
                .filteredOn(e -> e.state().endsWith("_stained_glass"))
                .hasSize(1);
        assertThat(h.queries().countdowns())
                .as("one owned site of two holds nothing")
                .isEmpty();

        h.submit(PlayerSlot.ADMIN, new RuleChange("victory", "wonder"));
        for (int k = 0; k < 2; k++) {
            FactionSlot f = new FactionSlot(k);
            h.submit(
                    PlayerSlot.ADMIN,
                    M14GoldensScenario.building(
                            TemplateSet.builtin(),
                            M14GoldensScenario.CIVIC_CENTRE,
                            f,
                            local(M14GoldensScenario.CENTRES[k][0]),
                            local(M14GoldensScenario.CENTRES[k][1])));
            h.submit(
                    PlayerSlot.ADMIN,
                    M14GoldensScenario.building(
                            TemplateSet.builtin(),
                            M14GoldensScenario.WONDER,
                            f,
                            local(M14GoldensScenario.WONDERS[k][0]),
                            local(M14GoldensScenario.WONDERS[k][1])));
        }
        for (long t = M14GoldensScenario.FREEZE_SITE; t < M14GoldensScenario.FREEZE_WONDERS; t++) {
            h.step();
        }
        assertThat(h.queries().countdowns()).extracting(c -> c.holder()).containsExactlyInAnyOrder(0, 1);
    }
}
