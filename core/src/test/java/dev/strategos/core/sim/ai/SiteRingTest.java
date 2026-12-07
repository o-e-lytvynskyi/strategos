package dev.strategos.core.sim.ai;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.protocol.SpawnBuilding;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.sim.MatchRules;
import dev.strategos.core.testkit.SimHarness;
import dev.strategos.core.testkit.VoxelFixtures;
import dev.strategos.core.testkit.VoxelWorld;
import org.junit.jupiter.api.Test;

/** AI-16 (M13 T15): a new footprint keeps an open one-block ring, standable and reached from the centre. */
final class SiteRingTest {
    /** The lake's edge: columns from here east are water. */
    private static final int SHORE = 50;

    /** A house site wanted at (wantX, wantZ) on {@code w}, the centre at (20, 20). */
    private static int[] houseSite(VoxelWorld w, double wantX, double wantZ) {
        SimHarness h = SimHarness.builder()
                .size(160, 160)
                .yBand(0, 8, 1)
                .factions(2)
                .rules(MatchRules.DEFAULTS.withPlay(HeadlessMatch.EXPLORED))
                .build();
        h.publishAll(w);
        h.step();
        h.submit(PlayerSlot.ADMIN, new SpawnBuilding(DepthScene.CENTRE, DepthScene.OWN, 20, 20, 0));
        h.step();
        AiBudget whole = new AiBudget(Integer.MAX_VALUE / 2);
        AiView view = new AiView(h.core().queries(), DepthScene.OWN.value(), whole);
        Base base = Base.of(view);
        return SiteJob.site(SiteJob.KIND_HOUSE, base, DepthScene.HOUSE, wantX, wantZ, -1, false)
                .complete(view, whole);
    }

    @Test
    void aSiteHuggingTheShoreIsPassedOverForOneWithAnOpenRing() {
        VoxelWorld w = VoxelFixtures.flat(160, 160, 8, 1);
        for (int x = SHORE; x < 160; x++) {
            for (int z = 0; z < 160; z++) {
                w.set(x, 0, z, VoxelFixtures.WATER);
            }
        }
        // wanted in the lake, so that the nearest sites are the shore's
        int[] site = houseSite(w, 60, 25);
        assertThat(site).isNotNull();
        // the footprint is 5 wide: a corner at SHORE - 5 has water in a quarter of its ring and is refused
        assertThat(site[0] + 5).as("its ring is land").isLessThan(SHORE);
    }

    @Test
    void theRingRuleIsAShareOfTheRingNotAllOfIt() {
        // one wet column in a dry field: a ring with a cell of water is still open enough, so the site is taken
        // beside it, not pushed out of its way
        VoxelWorld w = VoxelFixtures.flat(160, 160, 8, 1);
        w.set(48, 0, 24, VoxelFixtures.WATER);
        int[] site = houseSite(w, 48, 24);
        assertThat(site).isNotNull();
        assertThat(Math.hypot(site[0] + 2 - 48, site[1] + 2 - 24))
                .as("beside the pond")
                .isLessThanOrEqualTo(5);
        boolean touchesPond = site[0] - 1 <= 48 && 48 <= site[0] + 5 && site[1] - 1 <= 24 && 24 <= site[1] + 5;
        assertThat(touchesPond).as("its ring takes in the one wet column").isTrue();
    }
}
