package dev.strategos.mod.server.match;

import dev.strategos.core.content.Scenario;
import dev.strategos.core.content.StartSlot;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.Command;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.sim.DiplomacySetup;
import dev.strategos.core.sim.MatchCore;
import dev.strategos.core.sim.command.ScenarioSetup;
import dev.strategos.core.sim.diplomacy.DiplomacyState;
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

    /** Queues authoritative setup as part of the import transaction, before any player can be seated. */
    static void prepare(MatchRuntime rt, Scenario scenario, StartSlot opening, StartSlot practice) {
        MatchCore core = rt.core();
        if (core == null || scenario.slots().size() != 2 || !scenario.victory().equals("conquest")) {
            throw new MatchRefusedException("the tutorial requires two slots and conquest rules");
        }
        List<Command> commands = ScenarioSetup.commands(
                scenario, List.of(opening, practice), core.queries().templates());
        rt.initializeDiplomacy(
                new DiplomacySetup(DiplomacyState.identity(2).lockTeams().snapshot()));
        for (Command command : commands) {
            rt.submit(PlayerSlot.ADMIN, command);
        }
    }

    /** Submits the tutorial's admin setup commands into a running headless test match. */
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
