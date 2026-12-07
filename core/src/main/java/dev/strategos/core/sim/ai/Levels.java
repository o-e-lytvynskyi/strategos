package dev.strategos.core.sim.ai;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.Dynamic;
import com.mojang.serialization.JsonOps;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.strategos.core.shared.CoreApi;
import java.util.List;

/**
 * The difficulty levels of the skirmish script (AI-05, D-19, M6 §2.20): {@code ai/skirmish.json} is a strategy script
 * with a {@code levels} object, each level's knobs by its lower-case name. {@link #resolve} turns the script and a level
 * into the plain script {@code SetAi} carries, so a journal replays it: the level's pace goes into the script's
 * {@code level} field (think period, reaction, commands per think, the open handicap), the wave size multiplies each
 * attack's {@code min}, and the tactics (counters, focus, retreat: the {@code battle} block, and the {@code depth} block of the late game) are dropped when the level
 * has them off, the battle block's {@code finish} excepted (every level mops up). A level's {@code counter} weight goes into the
 * {@code plans} block, a level with no {@code sorties} loses its rush and raid, with no {@code allIn} its all-in, and its
 * {@code warn} is the fewest seconds of telegraph any plan gives. A level's {@code battle} block (only with {@code tactics}) overrides any of the script's {@code battle} fields, a grading of the fight a lower level is listed for (AiDisclosure). {@code expand} scales the minute of the second centre
 * ({@code expansion} false: never), {@code defenceRatio} the soldiers kept against what is seen (M11 §2.8). Only the top level, {@link #TOP}, may carry a bonus (R6), shown in setup (AiDisclosure); the lower ones only a handicap.
 */
@CoreApi
public final class Levels {
    /** The profile of the skirmish script: {@code ai:skirmish}. */
    public static final String PROFILE = "skirmish";

    /** The labelled top level (D-19, M6 spec R6, M11 §2.8): the only one that may take an open bonus. */
    public static final String TOP = "very_hard";

    /** The most ticks a think is sliced over (AI-10, M11 §2.4). */
    public static final int MAX_SLICES = 4;

    /** The slices a level has when its knobs name none: its think runs whole in one tick. */
    public static final int DEFAULT_SLICES = 1;

    /** The levels' names, in order of strength. */
    public static List<String> names() {
        return List.of("very_easy", "easy", "normal", "hard", "very_hard");
    }

    /** One level's knobs as the script file gives them. */
    public record Knobs(
            int think,
            int reaction,
            int commands,
            double wave,
            boolean tactics,
            StrategyScript.Handicap handicap,
            double counter,
            boolean sorties,
            int warn,
            boolean allIn,
            boolean expansion,
            double expand,
            double defenceRatio,
            JsonObject battle,
            int slices) {
        private static final Codec<JsonObject> BATTLE = Codec.PASSTHROUGH.flatXmap(
                d -> d.convert(JsonOps.INSTANCE).getValue() instanceof JsonObject o
                        ? DataResult.success(o)
                        : DataResult.error(() -> "battle must be an object"),
                o -> DataResult.success(new Dynamic<>(JsonOps.INSTANCE, o)));

        static final Codec<Knobs> CODEC = RecordCodecBuilder.create(i -> i.group(
                        Codec.intRange(1, 1_200).fieldOf("think").forGetter(Knobs::think),
                        Codec.intRange(0, 1_200).fieldOf("reaction").forGetter(Knobs::reaction),
                        Codec.intRange(1, 1_000).fieldOf("commands").forGetter(Knobs::commands),
                        Codec.doubleRange(0.1, 1.4).fieldOf("wave").forGetter(Knobs::wave),
                        Codec.BOOL.fieldOf("tactics").forGetter(Knobs::tactics),
                        StrategyScript.Handicap.CODEC
                                .optionalFieldOf("handicap", StrategyScript.Handicap.NONE)
                                .forGetter(Knobs::handicap),
                        Codec.doubleRange(0, 1).optionalFieldOf("counter", 0.0).forGetter(Knobs::counter),
                        Codec.BOOL.optionalFieldOf("sorties", true).forGetter(Knobs::sorties),
                        Codec.intRange(0, 600).optionalFieldOf("warn", 0).forGetter(Knobs::warn),
                        Codec.BOOL.optionalFieldOf("allIn", true).forGetter(Knobs::allIn),
                        Codec.BOOL.optionalFieldOf("expansion", true).forGetter(Knobs::expansion),
                        Codec.doubleRange(0.25, 4)
                                .optionalFieldOf("expand", 1.0)
                                .forGetter(Knobs::expand),
                        Codec.doubleRange(0.25, 4)
                                .optionalFieldOf("defenceRatio", 1.0)
                                .forGetter(Knobs::defenceRatio),
                        BATTLE.optionalFieldOf("battle", new JsonObject()).forGetter(Knobs::battle),
                        Codec.intRange(1, MAX_SLICES)
                                .optionalFieldOf("slices", DEFAULT_SLICES)
                                .forGetter(Knobs::slices))
                .apply(i, Knobs::new));
    }

    /** The latest minute a script may name for its second centre: a level with no expansion waits for it. */
    private static final int MAX_EXPAND_MINUTES = 240;

    private Levels() {}

    /** Level {@code level}'s knobs in {@code skirmishJson}; a missing level or a malformed one throws. */
    public static Knobs knobs(String skirmishJson, String level) {
        return knobs(scriptObject(skirmishJson), level);
    }

    private static JsonObject scriptObject(String skirmishJson) {
        JsonElement root = JsonParser.parseString(skirmishJson);
        if (!(root instanceof JsonObject script)) {
            throw new IllegalArgumentException("the skirmish script must be an object");
        }
        return script;
    }

    private static Knobs knobs(JsonObject script, String level) {
        JsonElement table = script.get("levels");
        if (table != null && !table.isJsonObject()) {
            throw new IllegalArgumentException("the skirmish script's levels must be an object");
        }
        if (!(table instanceof JsonObject levels) || !levels.has(level)) {
            throw new IllegalArgumentException("the skirmish script has no level '" + level + "'");
        }
        Knobs k = Knobs.CODEC
                .parse(JsonOps.INSTANCE, levels.get(level))
                .getOrThrow(m -> new IllegalArgumentException("skirmish level " + level + ": " + m));
        if (!level.equals(TOP) && (k.handicap().gather() > 1 || k.handicap().train() < 1)) {
            throw new IllegalArgumentException("skirmish level " + level + ": a bonus belongs to the top level only");
        }
        return k;
    }

    /** The script {@code SetAi} carries for {@code level} (lower case): compact JSON, without the level table. */
    public static String resolve(String skirmishJson, String level) {
        return resolve(skirmishJson, level, "");
    }

    /** As {@link #resolve(String, String)}, with the opening {@code opening} pinned ("" draws by weight, as in play). */
    public static String resolve(String skirmishJson, String level, String opening) {
        return resolve(skirmishJson, level, opening, "");
    }

    /** As above, with the personality {@code personality} pinned too ("" draws it, as in play). */
    public static String resolve(String skirmishJson, String level, String opening, String personality) {
        JsonObject script = scriptObject(skirmishJson);
        Knobs k = knobs(script, level);
        script.remove("levels");
        JsonObject pace = new JsonObject();
        pace.addProperty("name", level);
        pace.addProperty("think", k.think());
        pace.addProperty("reaction", k.reaction());
        pace.addProperty("commands", k.commands());
        if (k.slices() > 1) { // the default is left out: a script of a level that does not slice stays what it was
            pace.addProperty("slices", k.slices());
        }
        if (k.handicap().any()) {
            JsonObject h = new JsonObject();
            h.addProperty("gather", k.handicap().gather());
            h.addProperty("train", k.handicap().train());
            pace.add("handicap", h);
        }
        script.add("level", pace);
        if (!opening.isEmpty()) {
            script.addProperty("opening", opening);
        }
        if (!personality.isEmpty()) {
            script.addProperty("personality", personality);
        }
        if (!k.tactics()) {
            // the tree, the healers, charges, marches and spared veterans are tactics (AI-09), and so are focus, the
            // archers' stance and the retreat; the finish (the mop-up, AI-12) is not: every level finishes a won match
            JsonElement battle = script.remove("battle");
            script.remove("depth");
            if (battle instanceof JsonObject b && b.has("finish")) {
                JsonObject finish = new JsonObject();
                finish.add("finish", b.get("finish"));
                script.add("battle", finish);
            }
        }
        if (k.tactics() && !k.battle().isEmpty()) {
            JsonObject battle = script.has("battle") ? script.getAsJsonObject("battle") : new JsonObject();
            k.battle().asMap().forEach(battle::add); // the level's grading of the fight, over the script's
            script.add("battle", battle);
        }
        plans(script, k);
        pace(script, k);
        scale(script.get("attack"), k.wave());
        JsonElement openings = script.get("openings");
        if (openings instanceof JsonArray list) {
            for (JsonElement o : list) {
                scale(o.getAsJsonObject().get("attack"), k.wave());
            }
        }
        String json = script.toString();
        StrategyScript.parse(json); // a script that does not parse fails here, not at SetAi
        return json;
    }

    /** The level's plans: the counter weight, and no rush or raid where the level has no sorties (§2.8). */
    private static void plans(JsonObject script, Knobs k) {
        JsonObject plans = script.has("plans") ? script.getAsJsonObject("plans") : new JsonObject();
        if (!k.sorties()) {
            plans.remove("rush");
            plans.remove("raid");
        }
        if (!k.allIn()) {
            plans.remove("allIn");
        }
        if (k.counter() > 0) {
            plans.addProperty("counter", k.counter());
        } else {
            plans.remove("counter");
        }
        if (k.warn() > 0) {
            plans.addProperty("warn", k.warn());
        }
        if (plans.size() > 0) {
            script.add("plans", plans);
        }
    }

    /** The second centre's minute and the defence ratio, scaled by the level (§2.8). */
    private static void pace(JsonObject script, Knobs k) {
        if (script.has("expandFrom")) {
            int minutes = k.expansion()
                    ? (int) Math.round(script.get("expandFrom").getAsInt() * k.expand())
                    : MAX_EXPAND_MINUTES;
            script.addProperty("expandFrom", Math.min(MAX_EXPAND_MINUTES, minutes));
        } else if (!k.expansion()) {
            script.addProperty("expandFrom", MAX_EXPAND_MINUTES);
        }
        if (k.defenceRatio() != 1 && script.get("defence") instanceof JsonObject defence && defence.has("ratio")) {
            defence.addProperty("ratio", Math.min(20, defence.get("ratio").getAsDouble() * k.defenceRatio()));
        }
    }

    /** Multiplies an attack's {@code min} by {@code wave}, at least 1. */
    private static void scale(@org.jspecify.annotations.Nullable JsonElement attack, double wave) {
        if (attack instanceof JsonObject a && a.has("min")) {
            a.addProperty("min", Math.max(1, (int) Math.round(a.get("min").getAsInt() * wave)));
        }
    }
}
