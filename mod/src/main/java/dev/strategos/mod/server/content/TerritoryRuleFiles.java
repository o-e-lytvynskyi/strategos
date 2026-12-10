package dev.strategos.mod.server.content;

import com.google.gson.JsonElement;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import dev.strategos.core.sim.territory.TerritoryRules;
import java.io.IOException;
import java.io.Reader;
import java.util.List;
import java.util.Optional;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;

/**
 * Territory decay rates from the loaded data packs (TERR-04): {@code data/strategos/strategos/rules/territory.json}. A
 * match copies them into its rules at creation; on a missing or invalid file, {@code problems} records the error and
 * {@link TerritoryRules#DEFAULTS} is used.
 */
public final class TerritoryRuleFiles {
    public static final ResourceLocation LOCATION =
            ResourceLocation.fromNamespaceAndPath("strategos", "strategos/rules/territory.json");

    private TerritoryRuleFiles() {}

    /** Reads and validates {@code rules/territory.json} from {@code resources}; falls back to defaults on error. */
    public static TerritoryRules read(ResourceManager resources, List<String> problems) {
        Optional<Resource> resource = resources.getResource(LOCATION);
        if (resource.isEmpty()) {
            return TerritoryRules.DEFAULTS;
        }
        try (Reader reader = resource.get().openAsReader()) {
            JsonElement parsed = JsonParser.parseReader(reader);
            if (!parsed.isJsonObject()) {
                problems.add("data/strategos/" + LOCATION.getPath() + ": expected a JSON object");
                return TerritoryRules.DEFAULTS;
            }
            return TerritoryRules.fromJson(parsed.getAsJsonObject());
        } catch (IOException | JsonParseException | IllegalArgumentException | IllegalStateException ex) {
            problems.add("data/strategos/" + LOCATION.getPath() + ": " + ex.getMessage());
            return TerritoryRules.DEFAULTS;
        }
    }
}
