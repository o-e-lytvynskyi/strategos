package dev.strategos.mod.server.match;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.sim.WorldEffect;
import dev.strategos.core.sim.world.WritePriority;
import java.util.List;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

class SiteBeaconsTest {
    private static final BlockPos ORIGIN = new BlockPos(1000, 0, 2000);
    private static final BlockPos BEACON = new BlockPos(1024, 5, 2030);

    /** A scripted match: a site count, the claims it holds, a clock, and how often the claims were built. */
    private static final class Fake implements SiteBeacons.Source {
        int sites;
        List<WorldEffect> claims = List.of();
        long tick;
        int builds;

        @Override
        public int siteCount() {
            return sites;
        }

        @Override
        public List<WorldEffect> claims() {
            builds++;
            return claims;
        }

        @Override
        public long tick() {
            return tick;
        }
    }

    private static WorldEffect effect(String state, int x, int y, int z) {
        return new WorldEffect(0, WritePriority.COSMETIC, x, y, z, state, 1);
    }

    @Test
    void aMatchWithoutSitesNeverBuildsTheClaims() {
        Fake match = new Fake();
        SiteBeacons beacons = new SiteBeacons();
        for (int t = 0; t < 100; t++) {
            match.tick = t;
            assertThat(beacons.isBeacon(match, ORIGIN, BEACON)).isFalse();
        }
        assertThat(match.builds).isZero();
    }

    @Test
    void foundBeaconsAreKeptAndNeverReadAgain() {
        Fake match = new Fake();
        match.sites = 1;
        match.claims = List.of(effect("minecraft:beacon", 24, 5, 30), effect("minecraft:iron_block", 24, 4, 30));
        SiteBeacons beacons = new SiteBeacons();
        assertThat(beacons.isBeacon(match, ORIGIN, BEACON)).isTrue();
        assertThat(beacons.isBeacon(match, ORIGIN, BEACON.below())).isFalse();
        match.tick = 500;
        assertThat(beacons.isBeacon(match, ORIGIN, BEACON)).isTrue();
        assertThat(match.builds).isEqualTo(1);
    }

    @Test
    void sitesWithoutABeaconYetAreReadAgainOnlyAfterTwentyTicks() {
        Fake match = new Fake();
        match.sites = 1;
        SiteBeacons beacons = new SiteBeacons();
        assertThat(beacons.isBeacon(match, ORIGIN, BEACON)).isFalse();
        match.tick = SiteBeacons.RETRY_TICKS - 1;
        assertThat(beacons.isBeacon(match, ORIGIN, BEACON)).isFalse();
        assertThat(match.builds).isEqualTo(1);
        match.claims = List.of(effect("minecraft:beacon", 24, 5, 30));
        match.tick = SiteBeacons.RETRY_TICKS;
        assertThat(beacons.isBeacon(match, ORIGIN, BEACON)).isTrue();
        assertThat(match.builds).isEqualTo(2);
    }
}
