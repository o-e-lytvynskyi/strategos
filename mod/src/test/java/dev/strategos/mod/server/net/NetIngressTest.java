package dev.strategos.mod.server.net;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class NetIngressTest {
    private static final UUID PLAYER = new UUID(0, 1);
    private static final UUID PEER = new UUID(0, 2);

    private final NetCounters counters = new NetCounters();
    // The epoch decision runs after authentication and only needs the connection identity and tick.
    private final NetIngress ingress = new NetIngress(null, () -> null, null, counters);

    @Test
    void fortyStalePacketsPerSecondDisconnectAfterFiveSecondsEvenAcrossTickRollover() {
        int start = Integer.MAX_VALUE - 50;
        for (int tick = 0; tick < 100; tick++) {
            for (int i = 0; i < 2; i++) {
                assertThat(ingress.staleEpoch(PLAYER, "sender", start + tick, 7 + i))
                        .isFalse();
            }
        }
        assertThat(counters.violations("sender")).isZero();
        assertThat(ingress.staleEpoch(PLAYER, "sender", start + 100, 7)).isTrue();
        assertThat(counters.violations("sender")).isOne();
    }

    @Test
    void reconnectAndQuietPeriodsStartFreshWithoutForgivingAnotherConnection() {
        for (int tick = 0; tick < 100; tick++) {
            assertThat(ingress.staleEpoch(PLAYER, "sender", tick, 1)).isFalse();
            assertThat(ingress.staleEpoch(PEER, "peer", tick, 1)).isFalse();
        }
        ingress.forget(PLAYER);
        assertThat(ingress.staleEpoch(PLAYER, "sender", 100, 1)).isFalse();
        assertThat(ingress.staleEpoch(PEER, "peer", 100, 1)).isTrue();
        for (int tick = 200; tick <= 1000; tick += 100) {
            assertThat(ingress.staleEpoch(PLAYER, "sender", tick, 2)).isFalse();
        }
        assertThat(counters.violations("sender")).isZero();
    }

    @Test
    void onlyFortyTokensRefillInOneSecondAndReconnectRestoresTheBurst() {
        for (int i = 0; i < 80; i++) {
            assertThat(ingress.staleEpoch(PLAYER, "sender", 0, 1)).isFalse();
        }
        for (int i = 0; i < 40; i++) {
            assertThat(ingress.staleEpoch(PLAYER, "sender", 20, 1)).isFalse();
        }
        assertThat(counters.violations("sender")).isZero();
        assertThat(ingress.staleEpoch(PLAYER, "sender", 20, 1)).isFalse();
        assertThat(counters.violations("sender")).isOne();
        ingress.forget(PLAYER);
        for (int i = 0; i < 80; i++) {
            assertThat(ingress.staleEpoch(PLAYER, "sender", 20, 1)).isFalse();
        }
        assertThat(counters.violations("sender")).isOne();
    }

    @Test
    void burstOverflowAndInvalidEpochsStillSpendTheSameViolationBudget() {
        for (int i = 0; i < 80; i++) {
            assertThat(ingress.staleEpoch(PLAYER, "sender", 0, 1)).isFalse();
        }
        assertThat(counters.violations("sender")).isZero();
        assertThat(ingress.staleEpoch(PLAYER, "sender", 0, 1)).isFalse();
        assertThat(counters.violations("sender")).isOne();
        for (int i = 0; i < 99; i++) {
            assertThat(ingress.staleEpoch(PLAYER, "sender", 0, 0)).isFalse();
        }
        assertThat(ingress.staleEpoch(PLAYER, "sender", 0, -1)).isTrue();
        assertThat(counters.violations("sender")).isEqualTo(101);
    }
}
