package dev.strategos.core.content;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import dev.strategos.core.shared.AbilityId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * The lint of {@code Auras} (CMB-14): each template's own shape and limits, then across the set: an id is one aura
 * wherever it appears (so two templates declaring it differently are an error), every class token in {@code classes}
 * exists in the set, and every modifier {@code path} is a number path some template or the core carries.
 */
final class AuraChecks {
    private AuraChecks() {}

    /** One template's auras, recording at {@code /Auras/<id>} what is wrong; empty for a template with none. */
    static List<AuraDef> template(JsonObject json, String file, boolean building, List<TemplateProblem> problems) {
        JsonElement e = json.get("Auras");
        if (e == null) {
            return List.of();
        }
        if (building) {
            problems.add(TemplateProblem.error(file, "/Auras", "a building has no auras: they are for units"));
            return List.of();
        }
        if (!e.isJsonObject()) {
            problems.add(TemplateProblem.error(file, "/Auras", "expected an object of auras by id"));
            return List.of();
        }
        Fields f = new Fields(file, problems);
        List<AuraDef> out = new ArrayList<>();
        for (Map.Entry<String, JsonElement> entry :
                new TreeMap<>(e.getAsJsonObject().asMap()).entrySet()) {
            String at = "/Auras/" + entry.getKey();
            if (!AbilityId.valid(entry.getKey())) {
                problems.add(TemplateProblem.error(file, at, "not an aura id (lower-case letters, digits, _ . -)"));
            } else if (!entry.getValue().isJsonObject()) {
                problems.add(TemplateProblem.error(file, at, "expected an object"));
            } else {
                AuraDef def = AuraDef.parse(entry.getKey(), entry.getValue().getAsJsonObject(), at, f);
                if (def != null) {
                    out.add(def);
                }
            }
        }
        return out;
    }

    /** The well-formed auras {@code json} declares, as a set built from checked data holds them. */
    static List<AuraDef> defs(JsonObject json) {
        return template(json, "", false, new ArrayList<>());
    }

    /**
     * Cross-template checks: one definition per aura id, every class token in {@code classes} present on some template,
     * and every modifier path a number path of the set or core.
     */
    static void cross(List<AbilityChecks.Source> sources, List<TemplateProblem> problems) {
        Set<String> knownClasses = null;
        Set<String> paths = null;
        Map<String, AbilityChecks.Source> first = new TreeMap<>();
        Map<String, JsonObject> firstJson = new TreeMap<>();
        for (AbilityChecks.Source s : sources) {
            JsonElement e = s.json().get("Auras");
            if (s.building() || e == null || !e.isJsonObject()) {
                continue;
            }
            for (Map.Entry<String, JsonElement> entry :
                    new TreeMap<>(e.getAsJsonObject().asMap()).entrySet()) {
                if (!AbilityId.valid(entry.getKey()) || !entry.getValue().isJsonObject()) {
                    continue;
                }
                String id = entry.getKey();
                JsonObject body = entry.getValue().getAsJsonObject();
                JsonObject seen = firstJson.putIfAbsent(id, body);
                if (seen == null) {
                    first.put(id, s);
                    knownClasses = knownClasses == null ? classTokens(sources) : knownClasses;
                    paths = paths == null ? AbilityChecks.numberPaths(sources) : paths;
                    checkClasses(s.file(), id, body, knownClasses, problems);
                    checkPaths(s.file(), id, body, paths, problems);
                } else if (!seen.equals(body)) {
                    problems.add(TemplateProblem.error(
                            s.file(),
                            "/Auras/" + id,
                            "aura '" + id + "' differs from its definition in "
                                    + Objects.requireNonNull(first.get(id)).file()
                                    + ": an id is one aura, so every template that has it declares it alike"));
                }
            }
        }
    }

    private static Set<String> classTokens(List<AbilityChecks.Source> sources) {
        Set<String> tokens = new TreeSet<>();
        for (AbilityChecks.Source s : sources) {
            if (s.json().get("Identity") instanceof JsonObject identity
                    && identity.get("classes") instanceof JsonPrimitive p
                    && p.isString()) {
                tokens.addAll(MergeOps.tokens(p.getAsString()));
            }
        }
        return tokens;
    }

    private static void checkClasses(
            String file, String id, JsonObject body, Set<String> knownClasses, List<TemplateProblem> problems) {
        JsonElement e = body.get("classes");
        if (!(e instanceof JsonPrimitive p) || !p.isString()) {
            return;
        }
        String filter = p.getAsString();
        if (filter.isBlank() || !StatSyntax.validFilter(filter)) {
            return;
        }
        for (String clause : filter.trim().split("\\s+", -1)) {
            for (String term : clause.split("\\+", -1)) {
                String token = term.startsWith("!") ? term.substring(1) : term;
                if (!knownClasses.contains(token)) {
                    problems.add(
                            TemplateProblem.error(file, "/Auras/" + id + "/classes", "unknown class '" + token + "'"));
                }
            }
        }
    }

    private static void checkPaths(
            String file, String id, JsonObject body, Set<String> paths, List<TemplateProblem> problems) {
        if (!(body.get("modifiers") instanceof JsonArray mods)) {
            return;
        }
        for (int m = 0; m < mods.size(); m++) {
            if (mods.get(m) instanceof JsonObject mod
                    && mod.get("path") instanceof JsonPrimitive path
                    && path.isString()
                    && !paths.contains(path.getAsString())) {
                problems.add(TemplateProblem.error(
                        file,
                        "/Auras/" + id + "/modifiers/" + m + "/path",
                        "no template has a number at '" + path.getAsString() + "'"));
            }
        }
    }
}
