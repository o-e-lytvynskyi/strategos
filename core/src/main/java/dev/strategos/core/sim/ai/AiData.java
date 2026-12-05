package dev.strategos.core.sim.ai;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import com.mojang.serialization.JsonOps;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.shared.TechId;
import dev.strategos.core.shared.TemplateId;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;

/**
 * The computer player's openings and personalities as data (AI-14, M11 §2.7): a profile such as {@code ai/skirmish.json}
 * names its openings ({@code ai/openings/<id>.json}) and personalities ({@code ai/personalities/<id>.json}) by id, and
 * {@link #compose} reads them through the caller's file source into the one self-contained script {@code SetAi} carries,
 * so a journal replays it alone: the openings inline as {@link StrategyScript} reads them, and every listed
 * personality as a block, with the pinned one's id when the setup pins it (otherwise the core draws one a match, AI-14).
 * Pure and deterministic; reading files is the
 * mod's job.
 *
 * <p>Every check names the file and the field: {@code ai/personalities/aggressive.json: plans.raid.weight: 12 is
 * outside 0..10}. A failure is an {@link IllegalArgumentException}.
 */
@CoreApi
public final class AiData {
    /** Where the openings and personalities live under {@code data/<ns>/strategos/}. */
    public static final String OPENINGS_DIR = "ai/openings";

    public static final String PERSONALITIES_DIR = "ai/personalities";

    /** The personality a profile pins when it names no default. */
    public static final String BALANCED = "balanced";

    /** The attack plan types a personality weights and times ({@code allIn} is the all-in plan). */
    public static List<String> planTypes() {
        return List.of("rush", "raid", "attack", "allIn");
    }

    /** The treasury's categories a personality scales (the {@code Treasury} constants, by name). */
    public static List<String> categories() {
        return List.of(
                "dropsite",
                "step",
                "research",
                "phase",
                "tech",
                "worker",
                "house",
                "rebuild",
                "field",
                "centre",
                "healer",
                "ram",
                "soldier");
    }

    private static List<String> openingKeys() {
        return List.of("name", "weight", "build", "maxWorkers", "soldierQueue", "attack", "early");
    }

    private static List<String> attackKeys() {
        return List.of("first", "every", "min", "muster", "announce");
    }

    private static List<String> stepKeys() {
        return List.of("building", "population", "near", "research", "phase");
    }

    private static List<String> personalityKeys() {
        return List.of("name", "openings", "plans", "expand", "defence", "priorities", "counter");
    }

    /** A number's name and its closed range. */
    private record Range(String name, double lo, double hi) {}

    private AiData() {}

    /**
     * The script of {@code profile} (file name {@code profileFile}, JSON {@code profileJson}) with the personality
     * {@code personality} pinned ("" leaves the draw to the core): compact JSON, {@code openings} and {@code
     * personalities} inline, {@code personality} the pinned id. A profile that
     * names no openings or personalities (an inline script) passes through unchanged. {@code templates} is what a build
     * step's building and technology are checked against.
     */
    public static String compose(
            String profileFile,
            String profileJson,
            Function<String, @Nullable String> openingFiles,
            Function<String, @Nullable String> personalityFiles,
            TemplateSet templates,
            String personality) {
        JsonObject script = object(profileFile, profileJson);
        checkSteps(profileFile, "build", script.get("build"), templates);
        List<String> openingIds = ids(profileFile, "openings", script);
        List<String> personalityIds = ids(profileFile, "personalities", script);
        if (!openingIds.isEmpty()) {
            JsonArray inline = new JsonArray();
            for (String id : openingIds) {
                inline.add(opening(file(OPENINGS_DIR, id), id, openingFiles, templates));
            }
            script.add("openings", inline);
        }
        JsonArray blocks = new JsonArray();
        if (!personalityIds.isEmpty()) {
            String defaultId = defaultPersonality(profileFile, script);
            if (!personalityIds.contains(defaultId)) {
                throw problem(
                        profileFile, "defaultPersonality", "the profile does not list personality '" + defaultId + "'");
            }
            if (!personality.isEmpty() && !personalityIds.contains(personality)) {
                throw problem(
                        profileFile, "personalities", "the profile does not list personality '" + personality + "'");
            }
            for (String id : personalityIds) {
                blocks.add(personality(file(PERSONALITIES_DIR, id), id, personalityFiles, openingIds));
            }
        }
        script.remove("personalities");
        script.remove("defaultPersonality");
        if (blocks.size() > 0) {
            script.add("personalities", blocks);
            if (!personality.isEmpty()) {
                script.addProperty("personality", personality);
            }
        }
        return script.toString();
    }

    /** The name of file {@code id} in {@code dir}, as the errors give it. */
    public static String file(String dir, String id) {
        return dir + "/" + id + ".json";
    }

    private static String defaultPersonality(String profileFile, JsonObject script) {
        JsonElement d = script.get("defaultPersonality");
        if (d == null) {
            return BALANCED;
        }
        if (!(d instanceof JsonPrimitive p) || !p.isString()) {
            throw problem(profileFile, "defaultPersonality", "is not a string");
        }
        return p.getAsString();
    }

    private static JsonObject object(String file, String json) {
        try {
            JsonElement e = JsonParser.parseString(json);
            if (e instanceof JsonObject o) {
                return o;
            }
        } catch (JsonParseException e) {
            throw new IllegalArgumentException(file + ": not JSON: " + e.getMessage(), e);
        }
        throw new IllegalArgumentException(file + ": not a JSON object");
    }

    private static IllegalArgumentException problem(String file, String field, String what) {
        return new IllegalArgumentException(file + ": " + (field.isEmpty() ? "" : field + ": ") + what);
    }

    /** The profile's list of ids under {@code key}: empty when the key is absent or holds inline objects. */
    private static List<String> ids(String file, String key, JsonObject script) {
        JsonElement e = script.get(key);
        if (e == null) {
            return List.of();
        }
        if (!(e instanceof JsonArray list)) {
            throw problem(file, key, "is not an array");
        }
        List<String> out = new ArrayList<>();
        for (int k = 0; k < list.size(); k++) {
            if (list.get(k) instanceof JsonPrimitive p && p.isString()) {
                if (out.contains(p.getAsString())) {
                    throw problem(file, key + "[" + k + "]", "'" + p.getAsString() + "' is listed twice");
                }
                out.add(p.getAsString());
            } else if (list.get(k) instanceof JsonObject) {
                return List.of(); // an inline script: left as it is
            } else {
                throw problem(file, key + "[" + k + "]", "is not an id");
            }
        }
        if (out.isEmpty() && !key.equals("personalities")) {
            throw problem(file, key, "names no entry");
        }
        return List.copyOf(out);
    }

    // ---------------------------------------------------------------- openings

    private static JsonObject opening(
            String file, String id, Function<String, @Nullable String> files, TemplateSet templates) {
        String text = files.apply(id);
        if (text == null) {
            throw problem(file, "", "unknown opening '" + id + "': no such file");
        }
        JsonObject o = object(file, text);
        unknownKeys(file, "", o, openingKeys());
        string(file, "name", o, true).ifPresent(n -> {
            if (!n.equals(id)) {
                throw problem(file, "name", "'" + n + "' is not the file's id '" + id + "'");
            }
        });
        number(file, "weight", o, 1, 1_000);
        number(file, "maxWorkers", o, 0, 200);
        number(file, "soldierQueue", o, 0, 20);
        number(file, "early", o, 0, 100);
        if (o.has("attack")) {
            attack(file, "attack", o.get("attack"));
        }
        checkSteps(file, "build", o.get("build"), templates);
        StrategyScript.Opening.CODEC
                .parse(JsonOps.INSTANCE, o)
                .getOrThrow(m -> new IllegalArgumentException(file + ": " + m));
        return o;
    }

    private static void attack(String file, String field, JsonElement e) {
        if (!(e instanceof JsonObject a)) {
            throw problem(file, field, "is not an object");
        }
        unknownKeys(file, field, a, attackKeys());
        for (String required : List.of("first", "every")) {
            if (!a.has(required)) {
                throw problem(file, field + "." + required, "is missing");
            }
        }
        number(file, field + ".first", a.get("first"), 0, 36_000);
        number(file, field + ".every", a.get("every"), 1, 36_000);
        number(file, field + ".min", a.get("min"), 1, 200);
        number(file, field + ".muster", a.get("muster"), 0, 500);
        number(file, field + ".announce", a.get("announce"), 30, 600);
    }

    /** Every step of {@code steps} (a build order) places a building or researches a tech {@code templates} knows. */
    private static void checkSteps(String file, String field, @Nullable JsonElement steps, TemplateSet templates) {
        if (steps == null) {
            return;
        }
        if (!(steps instanceof JsonArray list)) {
            throw problem(file, field, "is not an array");
        }
        for (int k = 0; k < list.size(); k++) {
            String at = field + "[" + k + "]";
            if (!(list.get(k) instanceof JsonObject step)) {
                throw problem(file, at, "is not an object");
            }
            unknownKeys(file, at, step, stepKeys());
            number(file, at + ".population", step.get("population"), 0, 1_000);
            int kinds = (step.has("building") ? 1 : 0) + (step.has("research") ? 1 : 0) + (step.has("phase") ? 1 : 0);
            if (kinds != 1) {
                throw problem(
                        file, at, "a step places a building or researches a tech: one of building, research, phase");
            }
            if (step.has("building")) {
                String building = text(file, at + ".building", step.get("building"));
                if (!knownTemplate(templates, building)) {
                    throw problem(file, at + ".building", "unknown building '" + building + "'");
                }
            }
            String tech = null;
            if (step.has("research")) {
                tech = text(file, at + ".research", step.get("research"));
            } else if (step.has("phase")) {
                tech = "strategos:phase_" + text(file, at + ".phase", step.get("phase"));
            }
            if (tech != null && !knownTech(templates, tech)) {
                throw problem(
                        file, at + (step.has("phase") ? ".phase" : ".research"), "unknown technology '" + tech + "'");
            }
        }
    }

    private static boolean knownTemplate(TemplateSet templates, String id) {
        try {
            return templates.byId(new TemplateId(id)) != null;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static boolean knownTech(TemplateSet templates, String id) {
        try {
            return templates.tech(new TechId(id)) != null;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    // ---------------------------------------------------------------- personalities

    private static JsonObject personality(
            String file, String id, Function<String, @Nullable String> files, List<String> openingIds) {
        String text = files.apply(id);
        if (text == null) {
            throw problem(file, "", "unknown personality '" + id + "': no such file");
        }
        JsonObject p = object(file, text);
        unknownKeys(file, "", p, personalityKeys());
        string(file, "name", p, true).ifPresent(n -> {
            if (!n.equals(id)) {
                throw problem(file, "name", "'" + n + "' is not the file's id '" + id + "'");
            }
        });
        weights(file, p, openingIds);
        JsonElement plans = p.get("plans");
        if (plans != null) {
            if (!(plans instanceof JsonObject byType)) {
                throw problem(file, "plans", "is not an object");
            }
            for (var e : byType.entrySet()) {
                String at = "plans." + e.getKey();
                if (!planTypes().contains(e.getKey())) {
                    throw problem(file, at, "unknown plan type; one of " + planTypes());
                }
                block(file, at, e.getValue(), List.of(new Range("weight", 0, 10), new Range("time", 0.1, 10)));
            }
        }
        block(p, file, "expand", List.of(new Range("time", 0.1, 10), new Range("share", 0.1, 1)));
        block(
                p,
                file,
                "defence",
                List.of(new Range("ratio", 0.1, 10), new Range("allyRatio", 0.1, 10), new Range("counter", 0, 10)));
        JsonElement priorities = p.get("priorities");
        if (priorities != null) {
            if (!(priorities instanceof JsonObject map)) {
                throw problem(file, "priorities", "is not an object");
            }
            for (var e : map.entrySet()) {
                if (!categories().contains(e.getKey())) {
                    throw problem(file, "priorities." + e.getKey(), "unknown category; one of " + categories());
                }
                number(file, "priorities." + e.getKey(), e.getValue(), 0.1, 10);
            }
        }
        number(file, "counter", p, 0, 1);
        return p;
    }

    /** The personality's opening weights by id, each a listed opening, at least one above zero. */
    private static void weights(String file, JsonObject p, List<String> openingIds) {
        if (!(p.get("openings") instanceof JsonObject map) || map.size() == 0) {
            throw problem(file, "openings", "needs at least one opening weight");
        }
        double total = 0;
        for (var e : map.entrySet()) {
            if (!openingIds.isEmpty() && !openingIds.contains(e.getKey())) {
                throw problem(
                        file,
                        "openings." + e.getKey(),
                        "unknown opening '" + e.getKey() + "'; the profile lists " + openingIds);
            }
            total += number(file, "openings." + e.getKey(), e.getValue(), 0, 1_000);
        }
        if (total <= 0) {
            throw problem(file, "openings", "every weight is zero");
        }
    }

    private static void block(JsonObject p, String file, String key, List<Range> ranges) {
        if (p.has(key)) {
            block(file, key, p.get(key), ranges);
        }
    }

    /** {@code e} is an object of numbers, each one {@code ranges} names, within its range. */
    private static void block(String file, String at, JsonElement e, List<Range> ranges) {
        if (!(e instanceof JsonObject o)) {
            throw problem(file, at, "is not an object");
        }
        unknownKeys(file, at, o, ranges.stream().map(Range::name).toList());
        for (Range range : ranges) {
            number(file, at + "." + range.name(), o.get(range.name()), range.lo(), range.hi());
        }
    }

    // ---------------------------------------------------------------- fields

    private static void unknownKeys(String file, String at, JsonObject o, List<String> allowed) {
        for (String key : o.keySet()) {
            if (!allowed.contains(key)) {
                throw problem(file, at.isEmpty() ? key : at + "." + key, "unknown field; one of " + allowed);
            }
        }
    }

    private static java.util.Optional<String> string(String file, String field, JsonObject o, boolean required) {
        JsonElement e = o.get(field);
        if (e == null) {
            if (required) {
                throw problem(file, field, "is missing");
            }
            return java.util.Optional.empty();
        }
        return java.util.Optional.of(text(file, field, e));
    }

    private static String text(String file, String field, @Nullable JsonElement e) {
        if (e instanceof JsonPrimitive p && p.isString()) {
            return p.getAsString();
        }
        throw problem(file, field, "is not a string");
    }

    /** Field {@code field} of {@code o}, a number within {@code lo..hi} when present. */
    private static void number(String file, String field, JsonObject o, double lo, double hi) {
        if (o.has(field)) {
            number(file, field, o.get(field), lo, hi);
        }
    }

    /** {@code e} as a number within {@code lo..hi}; a null {@code e} is an absent optional field and passes. */
    private static double number(String file, String field, @Nullable JsonElement e, double lo, double hi) {
        if (e == null) {
            return 0;
        }
        if (!(e instanceof JsonPrimitive p) || !p.isNumber()) {
            throw problem(file, field, "is not a number");
        }
        double v = p.getAsDouble();
        if (!(v >= lo && v <= hi)) {
            throw problem(file, field, p.getAsString() + " is outside " + trim(lo) + ".." + trim(hi));
        }
        return v;
    }

    private static String trim(double v) {
        return v == Math.rint(v) ? Long.toString((long) v) : Double.toString(v);
    }
}
