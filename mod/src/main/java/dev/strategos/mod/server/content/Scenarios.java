package dev.strategos.mod.server.content;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import dev.strategos.core.content.ContentSchema;
import dev.strategos.core.content.Herd;
import dev.strategos.core.content.Scenario;
import dev.strategos.core.content.StartSlot;
import dev.strategos.core.content.TemplateProblem;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.Command;
import dev.strategos.core.shared.CivId;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.sim.MatchConfig;
import dev.strategos.core.sim.MatchCore;
import dev.strategos.core.sim.command.ScenarioSetup;
import dev.strategos.core.sim.scenario.ScenarioValidation;
import dev.strategos.mod.server.match.MatchRuntime;
import java.io.IOException;
import java.io.Reader;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.packs.resources.ResourceManager;
import org.jspecify.annotations.Nullable;

/**
 * The data packs' scenarios (MATCH-01): {@code data/<namespace>/strategos/scenarios/<path>.json}, read when one is
 * used. Applying one to a running match submits its commands as the admin, so the setup is journaled with the match.
 */
public final class Scenarios {
    public static final String DIR = "strategos/scenarios";

    private Scenarios() {}

    /** Every scenario id the data packs hold. */
    public static List<ResourceLocation> list(MinecraftServer server) {
        return list(server.getResourceManager());
    }

    public static List<ResourceLocation> list(ResourceManager resources) {
        TreeSet<ResourceLocation> ids = new TreeSet<>();
        resources
                .listResources(DIR, rl -> rl.getPath().endsWith(".json"))
                .keySet()
                .forEach(rl -> ids.add(ResourceLocation.fromNamespaceAndPath(
                        rl.getNamespace(),
                        rl.getPath().substring(DIR.length() + 1, rl.getPath().length() - ".json".length()))));
        return List.copyOf(ids);
    }

    /** Scenario {@code id}; a missing or malformed file throws {@link IllegalArgumentException}. */
    public static Scenario load(MinecraftServer server, ResourceLocation id) {
        return load(server.getResourceManager(), id);
    }

    public static Scenario load(ResourceManager resources, ResourceLocation id) {
        ResourceLocation file =
                ResourceLocation.fromNamespaceAndPath(id.getNamespace(), DIR + "/" + id.getPath() + ".json");
        var resource = resources.getResource(file).orElseThrow(() -> new IllegalArgumentException("no scenario " + id));
        try (Reader reader = resource.openAsReader()) {
            return parse(JsonParser.parseReader(reader), file.toString(), "scenario " + id);
        } catch (IOException e) {
            throw new IllegalArgumentException("scenario " + id + ": " + e.getMessage(), e);
        }
    }

    /** Parses and migrates a scenario JSON document, failing clearly on unsupported {@code schemaVersion}. */
    static Scenario parse(JsonElement element, String file, String label) {
        List<TemplateProblem> problems = new ArrayList<>();
        Scenario scenario = parse(element, file, problems);
        if (scenario == null || problems.stream().anyMatch(p -> p.severity() == TemplateProblem.Severity.ERROR)) {
            throw new IllegalArgumentException(label + ": " + problems);
        }
        return scenario;
    }

    static @Nullable Scenario parse(JsonElement element, String file, List<TemplateProblem> problems) {
        if (!element.isJsonObject()) {
            problems.add(TemplateProblem.error(file, "/", "expected a scenario object"));
            return null;
        }
        JsonObject migrated =
                ContentSchema.migrate(ContentSchema.Kind.SCENARIO, element.getAsJsonObject(), file, problems);
        if (migrated == null) return null;
        var parsed = Scenario.CODEC.parse(JsonOps.INSTANCE, migrated);
        parsed.error().ifPresent(error -> problems.add(TemplateProblem.error(file, "/", error.message())));
        return parsed.result().orElse(null);
    }

    /** The data packs' computer strategies: {@code data/<ns>/strategos/ai/<profile>.json}. */
    public static final String AI_DIR = "strategos/ai";

    /**
     * Strategy {@code profile}'s script, compact, so the command carrying it stays small; a profile without a namespace
     * is Strategos's. Null when no data pack has it. Its openings and personality are composed in ({@link
     * AiProfiles}).
     */
    public static @Nullable String script(MinecraftServer server, String profile) {
        return AiProfiles.script(server, profile);
    }

    /**
     * Sets {@code scenario} up in {@code rt}, slot k as faction k at {@code starts.get(k)}, its {@code ai:} slots
     * played by their strategies from the data packs; the commands it sent.
     */
    public static List<Command> apply(
            MinecraftServer server, MatchRuntime rt, Scenario scenario, List<StartSlot> starts, TemplateSet templates) {
        return apply(rt, scenario, starts, templates, profile -> script(server, profile));
    }

    /** As {@link #apply(MinecraftServer, MatchRuntime, Scenario, List, TemplateSet)}, the strategies {@code scripts} gives. */
    public static List<Command> apply(
            MatchRuntime rt,
            Scenario scenario,
            List<StartSlot> starts,
            TemplateSet templates,
            Function<String, @Nullable String> scripts) {
        return apply(rt, scenario, starts, templates, scripts, r -> r);
    }

    /**
     * As {@link #apply(MatchRuntime, Scenario, List, TemplateSet, Function)}, each faction's start kit that of the
     * civilisation the match gives it, and the slots' resources passed through {@code scale}.
     */
    public static List<Command> apply(
            MatchRuntime rt,
            Scenario scenario,
            List<StartSlot> starts,
            TemplateSet templates,
            Function<String, @Nullable String> scripts,
            UnaryOperator<Map<String, Long>> scale) {
        MatchCore core = rt.core();
        MatchConfig config = core == null ? null : core.queries().config();
        if (config != null) {
            validateScript(scenario, config, templates);
        }
        List<CivId> civs = config == null ? List.of() : config.civs();
        List<Command> commands = ScenarioSetup.commands(scenario, starts, templates, scripts, civs, scale);
        for (Command c : commands) {
            rt.submit(PlayerSlot.ADMIN, c);
        }
        return commands;
    }

    static void validateScript(Scenario scenario, MatchConfig config, TemplateSet templates) {
        ScenarioValidation.requireValid(
                scenario.script(), config.factions(), templates, config.rules().economy(), config.bounds());
    }

    /**
     * Spawns a map's wild {@code herds} (ECO-10) in {@code rt}, as Gaia's, after the scenario is set up; the commands it
     * sent.
     */
    public static List<Command> herds(MatchRuntime rt, Scenario scenario, List<Herd> herds, TemplateSet templates) {
        List<Command> commands = ScenarioSetup.herds(scenario, herds, templates);
        for (Command c : commands) {
            rt.submit(PlayerSlot.ADMIN, c);
        }
        return commands;
    }
}
