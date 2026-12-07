package dev.strategos.core.sim.map;

import java.lang.instrument.Instrumentation;
import org.jspecify.annotations.Nullable;

/** The test JVM's source of shallow object sizes. Loaded by the dedicated premain JAR. */
public final class CoreStateSizeAgent {
    private static volatile @Nullable Instrumentation sizing;

    private CoreStateSizeAgent() {}

    public static void premain(String arguments, Instrumentation instrumentation) {
        sizing = instrumentation;
    }

    static Instrumentation instrumentation() {
        Instrumentation installed = sizing;
        if (installed == null) {
            throw new IllegalStateException("Run :core:coreStateMemory with the sizing agent");
        }
        return installed;
    }
}
