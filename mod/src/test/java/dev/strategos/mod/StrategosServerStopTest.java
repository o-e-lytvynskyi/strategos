package dev.strategos.mod;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class StrategosServerStopTest {
    @Test
    void cleanupFailureDoesNotPreventSavingOrEscapeTheListener() {
        var attempted = new ArrayList<String>();

        StrategosServer.prepareStop(
                () -> {
                    attempted.add("cleanup");
                    throw new IllegalStateException("cleanup");
                },
                () -> attempted.add("save"));

        assertThat(attempted).isEqualTo(List.of("cleanup", "save"));
    }

    @Test
    void aSaveFailureEscapesWithTheCleanupFailureAttached() {
        var cleanupFailure = new IllegalStateException("cleanup");
        var saveFailure = new IllegalStateException("save");

        var failure = catchThrowable(() -> StrategosServer.prepareStop(
                () -> {
                    throw cleanupFailure;
                },
                () -> {
                    throw saveFailure;
                }));

        assertThat(failure).isSameAs(saveFailure);
        assertThat(saveFailure.getSuppressed()).containsExactly(cleanupFailure);
    }
}
