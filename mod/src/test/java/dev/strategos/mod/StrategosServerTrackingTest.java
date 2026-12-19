package dev.strategos.mod;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class StrategosServerTrackingTest {
    @Test
    void aTrackerFailureDoesNotAbortTheTickOrDisableTheNextRefresh() {
        var attempts = new AtomicInteger();
        StrategosServer.refreshTracking(() -> {
            attempts.incrementAndGet();
            throw new IllegalStateException("tracker");
        });
        assertThat(attempts.get()).isOne();
        StrategosServer.refreshTracking(attempts::incrementAndGet);
        assertThat(attempts.get()).isEqualTo(2);
    }

    @Test
    void aFatalErrorStillEscapes() {
        var fatal = new InternalError("fatal");
        assertThatThrownBy(() -> StrategosServer.refreshTracking(() -> {
                    throw fatal;
                }))
                .isSameAs(fatal);
    }
}
