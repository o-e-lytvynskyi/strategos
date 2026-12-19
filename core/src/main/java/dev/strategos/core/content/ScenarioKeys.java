package dev.strategos.core.content;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.mojang.serialization.JsonOps;
import com.mojang.serialization.MapCodec;
import dev.strategos.core.content.ScenarioScript.Action.ActionKind;
import dev.strategos.core.content.ScenarioScript.Condition.ConditionKind;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.BiConsumer;

/** Checks the closed records that DFU would otherwise decode ignoring extra keys. Resource maps stay open. */
record ScenarioKeys(String file, List<TemplateProblem> problems) {
    void scenario(JsonObject raw) {
        check(raw, "", Scenario.FIELDS);
        each(raw, "", "slots", (slot, path) -> {
            check(slot, path, Scenario.Slot.FIELDS);
            each(slot, path, "entities", (entity, at) -> check(entity, at, Scenario.Entity.FIELDS));
        });
        each(raw, "", "objectives", (objective, path) -> check(objective, path, ScenarioScript.ObjectiveDef.FIELDS));
        each(raw, "", "triggers", (trigger, path) -> {
            check(trigger, path, ScenarioScript.TriggerDef.FIELDS);
            each(trigger, path, "conditions", (condition, at) -> {
                if (condition.get("type") instanceof JsonPrimitive type) {
                    ScenarioScript.named(ConditionKind.class)
                            .parse(JsonOps.INSTANCE, type)
                            .result()
                            .ifPresent(kind -> check(condition, at, kind.codec(), "type"));
                }
            });
            each(trigger, path, "actions", (action, at) -> {
                if (action.get("type") instanceof JsonPrimitive type) {
                    ScenarioScript.named(ActionKind.class)
                            .parse(JsonOps.INSTANCE, type)
                            .result()
                            .ifPresent(kind -> check(action, at, kind.codec(), "type"));
                }
            });
        });
    }

    void campaign(JsonObject raw) {
        check(raw, "", CampaignDef.FIELDS);
        if (!(raw.get("chapters") instanceof JsonArray chapters)) return;
        for (int index = 0; index < chapters.size(); index++) {
            if (!(chapters.get(index) instanceof JsonObject chapter)) continue;
            String path = "/chapters/" + index;
            check(chapter, path, CampaignDef.Chapter.FIELDS);
            if (!(chapter.get("carryOver") instanceof JsonObject carry)) continue;
            String at = path + "/carryOver";
            boolean enabled = false;
            for (String key : check(carry, at, CampaignDef.CarryOver.FIELDS)) {
                JsonElement value = carry.get(key);
                if (value == null) continue;
                if (value instanceof JsonPrimitive flag && flag.isBoolean()) {
                    enabled |= flag.getAsBoolean();
                } else {
                    problems.add(TemplateProblem.error(file, at + "/" + key, "expected a boolean"));
                }
            }
            if (index == 0 && enabled) {
                problems.add(TemplateProblem.error(
                        file, at, "the first chapter has no previous chapter to carry over from"));
            }
        }
    }

    private Set<String> check(JsonObject object, String path, MapCodec<?> codec, String... extra) {
        var known = new TreeSet<>(List.of(extra));
        codec.keys(JsonOps.INSTANCE).map(JsonElement::getAsString).forEach(known::add);
        for (String key : new TreeSet<>(object.keySet())) {
            if (!known.contains(key)) {
                String pointer = path + "/" + key.replace("~", "~0").replace("/", "~1");
                problems.add(TemplateProblem.error(
                        file, pointer, ContentSchema.unknownKeyMessage(key, known, known.toString())));
            }
        }
        return known;
    }

    private static void each(JsonObject parent, String path, String key, BiConsumer<JsonObject, String> visit) {
        if (!(parent.get(key) instanceof JsonArray array)) return;
        for (int index = 0; index < array.size(); index++) {
            if (array.get(index) instanceof JsonObject object) visit.accept(object, path + "/" + key + "/" + index);
        }
    }
}
