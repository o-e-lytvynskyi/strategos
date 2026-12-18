package dev.strategos.mod.client.rts;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.strategos.core.client.model.ClientMatchModel;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.sim.journal.JournalPlayback;
import dev.strategos.core.testkit.SimHarness;
import java.util.concurrent.atomic.AtomicReference;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class RtsModeReplayTest {
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void failedScreenOpenRestoresMenuAndControlsAndPreservesOriginalError(boolean restoreFails) throws Exception {
        var harness = SimHarness.builder().build();
        harness.runTicks(2);
        var source = JournalPlayback.open(harness.core().journal(), TemplateSet.builtin());
        var mode = new RtsMode();
        mode.zoom(3.5);
        var originalInput = mode.input();
        Screen previous = new Screen(Component.empty()) {};
        var current = new AtomicReference<@Nullable Screen>(previous);
        var failure = new IllegalStateException("cannot open replay");
        var cleanup = new IllegalStateException("menu restore failed");

        assertThatThrownBy(() -> mode.openReplay(source, new ClientMatchModel(), current::get, screen -> {
                    current.set(screen);
                    if (screen instanceof RtsScreen) {
                        assertThat(mode.replay()).isNotNull();
                        assertThat(mode.input()).isNotNull().isNotSameAs(originalInput);
                        assertThat(mode.pendingZoom()).isZero();
                        throw failure;
                    }
                    if (restoreFails) throw cleanup;
                }))
                .isSameAs(failure);

        assertThat(mode.replay()).isNull();
        assertThat(mode.input()).isSameAs(originalInput);
        assertThat(mode.pendingZoom()).isEqualTo(3.5);
        assertThat(current.get()).isSameAs(previous);
        if (restoreFails) {
            assertThat(failure.getSuppressed()).containsExactly(cleanup);
        } else {
            assertThat(failure.getSuppressed()).isEmpty();
        }
    }
}
