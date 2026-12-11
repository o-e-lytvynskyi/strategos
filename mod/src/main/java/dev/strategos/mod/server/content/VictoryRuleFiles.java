package dev.strategos.mod.server.content;

import com.google.gson.JsonElement;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import dev.strategos.core.sim.victory.VictoryRules;
import java.io.IOException;
import java.io.Reader;
import java.util.List;
import java.util.Optional;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;

/**
 * Victory durations and counts from the loaded data packs (MATCH-10): {@code data/strategos/strategos/rules/victory.json}.
 * A match copies them into its rules at creation; on a missing or invalid file, {@code problems} records the error
 * and {@link VictoryRules#DEFAULTS} is used.
 */
public final class VictoryRuleFiles {
    public static final ResourceLocation LOCATION =
            ResourceLocation.fromNamespaceAndPath("strategos", "strategos/rules/victory.json");

    private VictoryRuleFiles() {}

    /** Reads and validates {@code rules/victory.json} from {@code resources}; falls back to defaults on error. */
    public static VictoryRules read(ResourceManager resources, List<String> problems) {
        Optional<Resource> resource = resources.getResource(LOCATION);
        if (resource.isEmpty()) {
            return VictoryRules.DEFAULTS;
        }
        try (Reader reader = resource.get().openAsReader()) {
            JsonElement parsed = JsonParser.parseReader(reader);
            if (!parsed.isJsonObject()) {
                problems.add("data/strategos/" + LOCATION.getPath() + ": expected a JSON object");
                return VictoryRules.DEFAULTS;
            }
            return VictoryRules.fromJson(parsed.getAsJsonObject());
        } catch (IOException | JsonParseException | IllegalArgumentException | IllegalStateException ex) {
            problems.add("data/strategos/" + LOCATION.getPath() + ": " + ex.getMessage());
            return VictoryRules.DEFAULTS;
        }
    }
}
