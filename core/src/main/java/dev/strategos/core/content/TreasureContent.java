package dev.strategos.core.content;

import com.google.gson.JsonObject;
import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.shared.TemplateId;
import java.util.List;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/** A stationary map template: no unit body, construction blueprint or production role. */
@CoreApi
public final class TreasureContent {
    /** Largest single reward, in whole units, matching the economy's grant bound. */
    public static final long MAX_UNITS = 1_000_000_000L;

    private static final Pattern BLOCK = Pattern.compile("[a-z0-9_.-]+:[a-z0-9_./-]+");

    public static boolean validBlock(String block) {
        return block.length() <= 256 && BLOCK.matcher(block).matches() && !block.equals("minecraft:air");
    }

    static final String IRON_CACHE = """
            {
              "Identity": { "name": "strategos.treasure.iron_cache", "icon": "minecraft:iron_ingot", "classes": "Treasure" },
              "Treasure": { "resource": "iron", "amount": 50, "block": "minecraft:heavy_weighted_pressure_plate" }
            }
            """;

    private TreasureContent() {}

    static @Nullable UnitTemplate decode(
            TemplateId id, int index, JsonObject json, String file, List<TemplateProblem> problems) {
        int before = problems.size();
        Fields f = new Fields(file, problems);
        f.known(json, "", "Identity", "Treasure");
        var identity = f.object(json, "", "Identity", true);
        var reward = f.object(json, "", "Treasure", true);
        if (identity == null || reward == null) return null;
        f.known(identity, "/Identity", "name", "icon", "classes");
        f.known(reward, "/Treasure", "resource", "amount", "block");
        String name = f.string(identity, "/Identity", "name", id.value());
        String classes = f.string(identity, "/Identity", "classes", "");
        String resource = f.string(reward, "/Treasure", "resource", null);
        if (!resource.matches("[a-z0-9_]+")) {
            problems.add(TemplateProblem.error(file, "/Treasure/resource", "invalid resource id"));
        }
        double units = f.positive(reward, "/Treasure", "amount", null);
        if (units < 0.0005 || units > MAX_UNITS) {
            problems.add(TemplateProblem.error(file, "/Treasure/amount", "yield outside the supported range"));
        }
        if (!validBlock(f.string(reward, "/Treasure", "block", null))) {
            problems.add(TemplateProblem.error(file, "/Treasure/block", "invalid marker block id"));
        }
        return before == problems.size() ? UnitTemplate.building(id, index, name, MergeOps.tokens(classes)) : null;
    }
}
