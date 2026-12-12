package dev.strategos.devtools;

import net.minecraft.client.Minecraft;
import net.minecraft.client.server.IntegratedServer;
import org.jspecify.annotations.Nullable;

/** One L4 client scenario (spec 7.7), driven by {@link ScenarioRunner}. */
interface Scenario {
    String name();

    /** The first world's name and seed; a scenario may ask for more worlds through the context. */
    default String worldName() {
        return "strategos-" + name();
    }

    default long seed() {
        return 42;
    }

    /**
     * On the client thread before each world, starting at the title screen. Return true when ready for the runner
     * to open a world. Return false to keep working next tick, including on a menu opened from the title screen.
     */
    default boolean prepareTitle(Minecraft mc, ScenarioContext ctx) {
        return true;
    }

    /** Runs the tick and frame hooks directly after title preparation, without opening a world. */
    default boolean runsWithoutWorld() {
        return false;
    }

    /** Releases client-side state before the runner finishes. */
    default void cleanup() {}

    /**
     * After title preparation, before each world: true when the scenario opened a world itself (the runner then waits for
     * it to load); false for the runner's flat creative world named {@link #worldName()}.
     */
    default boolean openWorld(Minecraft mc) {
        return false;
    }

    /** A dedicated server's address to join instead of creating a world, or null for a world of its own. */
    default @Nullable String server() {
        return null;
    }

    /** On the client thread, once the client has joined {@link #server()} and rendered the world. */
    default void joined(Minecraft mc, ScenarioContext ctx) {}

    /** On the integrated server's thread, once a world is loaded and rendered; called again for each new world. */
    default void setup(IntegratedServer server, ScenarioContext ctx) {}

    /** On the client thread, every tick after a setup; true when the scenario has finished. */
    boolean tick(Minecraft mc, ScenarioContext ctx, int tick);

    /** Frame and client-tick boundaries, for the timing scenarios. */
    default void frameStart() {}

    default void frameEnd() {}

    default void clientTickStart() {}

    default void clientTickEnd() {}
}
