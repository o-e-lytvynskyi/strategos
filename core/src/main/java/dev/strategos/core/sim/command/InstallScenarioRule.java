package dev.strategos.core.sim.command;

import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import dev.strategos.core.content.ScenarioScript;
import dev.strategos.core.protocol.CommandKind;
import dev.strategos.core.protocol.CommandKinds;
import dev.strategos.core.protocol.InstallScenario;
import dev.strategos.core.protocol.RejectReason;
import dev.strategos.core.sim.CommandEnvelope;
import dev.strategos.core.sim.CommandResult;
import dev.strategos.core.sim.MatchState;
import dev.strategos.core.sim.scenario.ScenarioValidation;
import java.nio.charset.StandardCharsets;

final class InstallScenarioRule implements CommandRule<InstallScenario> {
    @Override
    public CommandKind<InstallScenario> kind() {
        return CommandKinds.INSTALL_SCENARIO;
    }

    @Override
    public CommandResult apply(CommandEnvelope envelope, InstallScenario command, MatchState state) {
        if (!envelope.issuer().isAdmin()) {
            return Tally.rejectAll(envelope, kind(), 0, RejectReason.NOT_PERMITTED);
        }
        if (!state.scenario().empty()
                || state.outcome().ended()
                || command.script().getBytes(StandardCharsets.UTF_8).length > InstallScenario.SCRIPT_BYTES) {
            return Tally.rejectAll(envelope, kind(), 0, RejectReason.INVALID_ARGUMENT);
        }
        try {
            var script = ScenarioScript.CODEC
                    .parse(JsonOps.INSTANCE, JsonParser.parseString(command.script()))
                    .result();
            if (script.isPresent()
                    && !script.get().empty()
                    && ScenarioValidation.problems(
                                    script.get(),
                                    "scenario",
                                    state.config().factions(),
                                    state.templates(),
                                    state.config().rules().economy(),
                                    state.config().bounds())
                            .isEmpty()) {
                state.scenario().install(script.get());
                return Tally.acceptAll(envelope, kind(), 0);
            }
        } catch (JsonParseException e) {
            return Tally.rejectAll(envelope, kind(), 0, RejectReason.INVALID_ARGUMENT);
        }
        return Tally.rejectAll(envelope, kind(), 0, RejectReason.INVALID_ARGUMENT);
    }
}
