package dev.strategos.mod.server.match;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.diag.MatchLog;
import dev.strategos.core.sim.ExternalDamage;
import dev.strategos.core.sim.MatchLifecycle;
import dev.strategos.gametest.LogCapture;
import java.nio.file.Path;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MatchRuntimeDamageTest {
    private static final ExternalDamage HIT =
            new ExternalDamage(1, ExternalDamage.Kind.HACK, 1, ExternalDamage.SourceKind.PLAYER);

    @Test
    void acceptedDamageIsSilentAndOnlyTheFirstRefusalIsLoggedAcrossTransitions(@TempDir Path dir) {
        var rt = running(OfflineMatchFixture.registry(dir));
        try (var log = LogCapture.of(rt.id())) {
            assertThat(rt.damage(HIT)).isTrue();
            rt.transition(MatchLifecycle.PAUSED);
            for (int i = 1; i < MatchRuntime.PAUSED_INPUT_LIMIT; i++) {
                assertThat(rt.damage(HIT)).isTrue();
            }
            assertThat(log.lines()).isEmpty();
            assertThat(rt.damage(HIT)).isFalse();
            String warning = MatchLog.prefix(rt.id(), rt.tick()) + "external damage refused (paused queue full)";
            assertThat(log.lines()).containsExactly(warning);
            assertThat(rt.damage(HIT)).isFalse();
            rt.transition(MatchLifecycle.RUNNING);
            assertThat(rt.damage(HIT)).isTrue();
            rt.transition(MatchLifecycle.ENDED);
            assertThat(rt.damage(HIT)).isFalse();
            assertThat(log.lines()).containsExactly(warning);
        }
    }

    @Test
    void eachRuntimeLogsItsOwnFirstTerminalRefusalEvenWithTheSameMatchId(@TempDir Path dir) {
        var registry = OfflineMatchFixture.registry(dir);
        for (var state : List.of(MatchLifecycle.ENDED, MatchLifecycle.FAULTED, MatchLifecycle.DISPOSED)) {
            var rt = running(registry);
            if (state == MatchLifecycle.DISPOSED) rt.transition(MatchLifecycle.ENDED);
            rt.transition(state);
            try (var log = LogCapture.of(rt.id())) {
                assertThat(rt.damage(HIT)).isFalse();
                assertThat(rt.damage(HIT)).isFalse();
                assertThat(log.lines())
                        .containsExactly(
                                MatchLog.prefix(rt.id(), rt.tick()) + "external damage refused (" + state + ")");
            }
        }
    }

    private static MatchRuntime running(MatchRegistry registry) {
        var space = new MatchSpace(Level.OVERWORLD, new BlockPos(0, 4, 0), 16, 16, 4, 15);
        var rt = OfflineMatchFixture.runtime(registry, space, null);
        OfflineMatchFixture.activate(rt);
        return rt;
    }
}
