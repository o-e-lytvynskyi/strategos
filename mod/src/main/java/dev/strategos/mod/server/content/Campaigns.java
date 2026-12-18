package dev.strategos.mod.server.content;

import com.google.gson.JsonElement;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import dev.strategos.core.content.CampaignDef;
import dev.strategos.core.content.ContentSchema;
import dev.strategos.core.content.TemplateProblem;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.sim.econ.EconomyRules;
import dev.strategos.core.sim.scenario.ScenarioValidation;
import java.io.IOException;
import java.io.Reader;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.packs.resources.ResourceManager;
import org.jspecify.annotations.Nullable;

/** The scenario catalogue and its ordered campaign descriptors in the active data packs. */
public final class Campaigns {
    public static final String DIR = "strategos/campaigns";

    private Campaigns() {}

    public static CampaignDef load(MinecraftServer server, ResourceLocation id) {
        ResourceLocation file =
                ResourceLocation.fromNamespaceAndPath(id.getNamespace(), DIR + "/" + id.getPath() + ".json");
        var resource = server.getResourceManager()
                .getResource(file)
                .orElseThrow(() -> new IllegalArgumentException("no campaign " + id));
        List<TemplateProblem> problems = new ArrayList<>();
        try (Reader reader = resource.openAsReader()) {
            CampaignDef campaign = parse(JsonParser.parseReader(reader), file.toString(), problems);
            if (campaign != null) {
                validate(campaign, id.toString(), file.toString(), Set.copyOf(Scenarios.list(server)), problems);
                if (problems.stream().noneMatch(p -> p.severity() == TemplateProblem.Severity.ERROR)) return campaign;
            }
        } catch (IOException | JsonParseException e) {
            throw new IllegalArgumentException("campaign " + id + ": " + e.getMessage(), e);
        }
        throw new IllegalArgumentException("campaign " + id + ": " + problems);
    }

    static @Nullable CampaignDef parse(JsonElement json, String file, List<TemplateProblem> problems) {
        if (!json.isJsonObject()) {
            problems.add(TemplateProblem.error(file, "/", "expected a campaign object"));
            return null;
        }
        var normalized = ContentSchema.migrate(ContentSchema.Kind.CAMPAIGN, json.getAsJsonObject(), file, problems);
        if (normalized == null) return null;
        var parsed = CampaignDef.CODEC.parse(JsonOps.INSTANCE, normalized);
        parsed.error().ifPresent(error -> problems.add(TemplateProblem.error(file, "/", error.message())));
        return parsed.result().orElse(null);
    }

    static void validate(
            CampaignDef campaign,
            String id,
            String file,
            Set<ResourceLocation> scenarios,
            List<TemplateProblem> problems) {
        if (!campaign.id().equals(id)) {
            problems.add(TemplateProblem.error(file, "/id", "campaign ID must match file ID " + id));
        }
        Set<ResourceLocation> seen = new HashSet<>();
        for (int i = 0; i < campaign.chapters().size(); i++) {
            String path = "/chapters/" + i + "/scenarioId";
            String reference = campaign.chapters().get(i).scenarioId();
            ResourceLocation target = ResourceLocation.tryParse(reference);
            if (!reference.contains(":") || target == null || !scenarios.contains(target)) {
                problems.add(TemplateProblem.error(file, path, "unknown scenario " + reference));
            }
            if (target != null && !seen.add(target)) {
                problems.add(TemplateProblem.error(file, path, "duplicate scenario ID " + reference));
            }
        }
    }

    /** Lint against the candidate template set before it becomes active. */
    public static List<TemplateProblem> lint(ResourceManager resources, TemplateSet templates, EconomyRules economy) {
        List<TemplateProblem> problems = new ArrayList<>();
        Set<ResourceLocation> scenarios = new TreeSet<>();
        var scenarioFiles =
                resources.listResources(Scenarios.DIR, rl -> rl.getPath().endsWith(".json"));
        for (var entry : new TreeMap<>(scenarioFiles).entrySet()) {
            ResourceLocation file = entry.getKey();
            try (Reader reader = entry.getValue().openAsReader()) {
                var scenario = Scenarios.parse(JsonParser.parseReader(reader), file.toString(), problems);
                if (scenario != null) {
                    var references = ScenarioValidation.problems(
                            scenario.script(), file.toString(), scenario.slots().size(), templates, economy);
                    problems.addAll(references);
                    if (references.isEmpty()) scenarios.add(id(file, Scenarios.DIR));
                }
            } catch (IOException | JsonParseException e) {
                problems.add(TemplateProblem.error(file.toString(), "/", String.valueOf(e.getMessage())));
            }
        }
        var campaignFiles = resources.listResources(DIR, rl -> rl.getPath().endsWith(".json"));
        for (var entry : new TreeMap<>(campaignFiles).entrySet()) {
            ResourceLocation file = entry.getKey();
            try (Reader reader = entry.getValue().openAsReader()) {
                CampaignDef campaign = parse(JsonParser.parseReader(reader), file.toString(), problems);
                if (campaign != null)
                    validate(campaign, id(file, DIR).toString(), file.toString(), scenarios, problems);
            } catch (IOException | JsonParseException e) {
                problems.add(TemplateProblem.error(file.toString(), "/", String.valueOf(e.getMessage())));
            }
        }
        return List.copyOf(problems);
    }

    private static ResourceLocation id(ResourceLocation file, String directory) {
        String path = file.getPath();
        return ResourceLocation.fromNamespaceAndPath(
                file.getNamespace(), path.substring(directory.length() + 1, path.length() - ".json".length()));
    }
}
