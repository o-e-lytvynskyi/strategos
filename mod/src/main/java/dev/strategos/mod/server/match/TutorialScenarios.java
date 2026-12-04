package dev.strategos.mod.server.match;

import dev.strategos.core.content.Scenario;
import dev.strategos.core.content.StartSlot;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.Command;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.sim.MatchCore;
import dev.strategos.core.sim.command.ScenarioSetup;
import dev.strategos.mod.platform.Ids;
import dev.strategos.mod.server.content.Scenarios;
import java.util.List;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;

/**
 * Guided tutorial scenario loader and match setup adapter (UI-18). The opposing slot is kept passive (no AI script)
 * so a novice can complete camera, selection, gathering, construction and training at their own pace before defeating
 * the hostile force in the final step.
 */
public final class TutorialScenarios {
    public static final ResourceLocation SCENARIO_ID = Ids.id("tutorial");

    private TutorialScenarios() {}

    /** Loads the authored tutorial scenario from the server's data packs. */
    public static Scenario load(MinecraftServer server) {
        return Scenarios.load(server, SCENARIO_ID);
    }

    /**
     * Builds the tutorial's admin setup commands for {@code starts}, omitting any AI scripts so the opposing force
     * stays passive while the player works through the tutorial steps.
     */
    public static List<Command> setupCommands(MinecraftServer server, List<StartSlot> starts, TemplateSet templates) {
        return ScenarioSetup.commands(load(server), starts, templates, profile -> null);
    }

    /** Submits the tutorial's admin setup commands into a running match. */
    public static void applyToMatch(MatchRuntime rt, MinecraftServer server, List<StartSlot> starts) {
        MatchCore core = rt.core();
        if (core == null) {
            throw new MatchRefusedException(rt.id() + " has no core yet");
        }
        for (Command command : setupCommands(server, starts, core.queries().templates())) {
            rt.submit(PlayerSlot.ADMIN, command);
        }
    }
}
