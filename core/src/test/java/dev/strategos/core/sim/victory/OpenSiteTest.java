package dev.strategos.core.sim.victory;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.SpawnSites;
import dev.strategos.core.protocol.SpawnUnits;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.shared.Victory;
import dev.strategos.core.sim.DiplomacySetup;
import dev.strategos.core.sim.KernelAccess;
import dev.strategos.core.sim.MatchRules;
import dev.strategos.core.sim.MatchState;
import dev.strategos.core.sim.PlayRules;
import dev.strategos.core.sim.diplomacy.DiplomacyState;
import dev.strategos.core.testkit.SimHarness;
import dev.strategos.core.testkit.VoxelFixtures;
import java.util.List;
import org.junit.jupiter.api.Test;

/** MATCH-11 and MATCH-15 (M14 T18): who contests and who may take a sacred site in an open match. */
class OpenSiteTest {
    private static final SiteRules TUNED = new SiteRules(6, 4, 20, 2, 40, 3);
    private static final VictoryRules RULES = new VictoryRules(30, 30, 5, 30, 3, TUNED);

    /** Three factions, open, each pair at the stance {@code stance} (both ways), one unowned site at (40, 50). */
    private static SimHarness match(int stance) {
        SimHarness h = SimHarness.builder()
                .size(128, 128)
                .yBand(0, 31, 1)
                .factions(3)
                .rules(MatchRules.DEFAULTS.withPlay(
                        new PlayRules(Victory.SITES, false, true, false, false, false, RULES)))
                .build();
        h.publishAll(VoxelFixtures.flat(128, 128, 32, 1));
        DiplomacyState d = DiplomacyState.identity(3).openRelations();
        for (int a = 0; a < 3; a++) {
            for (int b = 0; b < 3; b++) {
                if (a != b) d = d.withStance(a, b, stance);
            }
        }
        h.schedule(1, new DiplomacySetup(d.snapshot()));
        h.step();
        h.submit(PlayerSlot.ADMIN, new SpawnSites(List.of(new SpawnSites.Cell(40, 50)), 0));
        h.step();
        return h;
    }

    private static SiteStore store(SimHarness h) {
        return KernelAccess.state(h.core()).play().sites();
    }

    private static void units(SimHarness h, int faction, int count) {
        h.submit(
                PlayerSlot.ADMIN,
                new SpawnUnits(TemplateSet.INFANTRY, new FactionSlot(faction), new Vec2d(40.5, 52.5), count, 1));
        h.step();
    }

    @Test
    void hostileFactionsPresentTogetherContestTheSiteSoNothingChanges() {
        SimHarness h = match(DiplomacyState.ENEMY);
        units(h, 0, 2);
        units(h, 1, 1);
        h.runTicks(100);
        assertThat(store(h).points(0)).isZero();
        assertThat(store(h).owner(0)).isEqualTo(SiteStore.NEUTRAL);
    }

    @Test
    void neutralFactionsAreNoContestAndTheLargerPresenceClaimsAnUnownedSite() {
        SimHarness h = match(DiplomacyState.NEUTRAL);
        units(h, 0, 1);
        units(h, 1, 2);
        assertThat(h.runUntil(() -> store(h).points(0) > 0, 60)).isTrue();
        assertThat(store(h).claimant(0)).as("the larger of the two").isEqualTo(1);
    }

    @Test
    void aNeutralNeverTakesAnOwnedSiteWithoutWarAndTheOwnersPresenceCounts() {
        SimHarness h = match(DiplomacyState.NEUTRAL);
        store(h).setOwner(0, 0);
        units(h, 1, 3);
        h.runTicks(100);
        assertThat(store(h).points(0))
                .as("a neutral takes nothing of the owner's")
                .isZero();
        assertThat(store(h).owner(0)).isEqualTo(0);
        units(h, 0, 1); // the owner, outnumbered, is present too: still no claim by the neutral
        h.runTicks(100);
        assertThat(store(h).points(0)).isZero();
        assertThat(store(h).owner(0)).isEqualTo(0);
    }

    @Test
    void aFactionAtWarWithTheOwnerTakesItAlone() {
        SimHarness h = match(DiplomacyState.ENEMY);
        store(h).setOwner(0, 0);
        units(h, 1, 1);
        assertThat(h.runUntil(() -> store(h).owner(0) == 1, 300)).isTrue();
        MatchState s = KernelAccess.state(h.core());
        assertThat(s.diplomacy().hostile(0, 1)).isTrue();
    }
}
