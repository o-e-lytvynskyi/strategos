package dev.strategos.core.content;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.jspecify.annotations.Nullable;

/**
 * An aura as a unit template declares it under {@code Auras/<id>} (CMB-14, M14 §2.5): its radius in blocks, its
 * evaluation cadence in ticks (default {@value #DEFAULT_PERIOD}), the target class filter, whether it reaches only the
 * emitter's own faction or also allies, and the stat modifiers it applies while covered.
 */
public record AuraDef(String id, double radius, int period, String classes, Affects affects, List<Mod> modifiers) {
    /** Whom an aura reaches by diplomacy. */
    public enum Affects {
        OWN,
        ALLIED;

        public String id() {
            return name().toLowerCase(Locale.ROOT);
        }

        static @Nullable Affects of(String id) {
            for (Affects a : values()) {
                if (a.id().equals(id)) {
                    return a;
                }
            }
            return null;
        }
    }

    /** One stat modifier an aura grants: {@code op} is one of {@link AbilityKinds#modifierOps()}. */
    public record Mod(String path, String op, double value) {}

    /**
     * Radius cap in blocks: 128 matches {@link AbilityDef#MAX_RANGE} and {@link CorePaths#RANGED_RANGE} (half a
     * standard 256-block arena), bounding per-evaluation spatial grid scans.
     */
    public static final double MAX_RADIUS = 128;

    /** Default evaluation period in ticks (1 s at 20 TPS, M14 spec §1.6 row 6). */
    public static final int DEFAULT_PERIOD = 20;

    /** Maximum evaluation period in ticks (1 hour, matching {@link AbilityDef#MAX_COOLDOWN}). */
    public static final int MAX_PERIOD = 72_000;

    /**
     * Base personal-modifier source id for auras: {@code Integer.MIN_VALUE + 4096}. Disjoint from
     * {@code Ranks.SOURCE} ({@code MIN_VALUE}), {@code TokenLists.CIV_SOURCE} ({@code MIN_VALUE + 1}),
     * {@code NightFactor.SOURCE} ({@code MIN_VALUE + 2}), and abilities' {@code MIN_VALUE + 1 + abilityIndex} for up
     * to {@value #MAX_ABILITIES_BEFORE_AURAS} abilities ({@link AbilityChecks} reports larger ability counts), and well
     * below technologies ({@code -1 - netIndex}).
     */
    public static final int SOURCE_BASE = Integer.MIN_VALUE + 4096;

    /** Maximum number of distinct abilities a {@link TemplateSet} may hold without colliding with {@link #SOURCE_BASE}. */
    public static final int MAX_ABILITIES_BEFORE_AURAS = 4095;

    public AuraDef {
        modifiers = List.copyOf(modifiers);
    }

    /** Personal-modifier source id for aura {@code auraIndex} in {@link TemplateSet#auras()}. */
    public static int source(int auraIndex) {
        return SOURCE_BASE + auraIndex;
    }

    /** The language key of the aura's name. */
    public String nameKey() {
        return "strategos.aura." + id;
    }

    /** The language key of the aura's one-line description. */
    public String descriptionKey() {
        return "strategos.aura." + id + ".desc";
    }

    /**
     * The aura {@code id} from {@code json}, the object under {@code Auras/<id>} of {@code file}; null after recording
     * at {@code pointer}'s children what is wrong.
     */
    static @Nullable AuraDef parse(String id, JsonObject json, String pointer, Fields f) {
        List<TemplateProblem> problems = f.problems();
        int before = problems.size();
        f.known(json, pointer, "radius", "period", "classes", "affects", "modifiers");

        AbilityKinds.number(json, pointer, "radius", 0, MAX_RADIUS, false, f);
        double radius = readNumber(json, "radius");

        int period = DEFAULT_PERIOD;
        if (json.has("period")) {
            AbilityKinds.integer(json, pointer, "period", 1, MAX_PERIOD, f);
            JsonElement pe = json.get("period");
            if (pe instanceof JsonPrimitive p && p.isNumber()) {
                period = (int) p.getAsDouble();
            }
        }

        String classes = "";
        if (json.has("classes")) {
            JsonElement ce = json.get("classes");
            if (ce instanceof JsonPrimitive p && p.isString()) {
                classes = p.getAsString();
                if (!StatSyntax.validFilter(classes)) {
                    problems.add(TemplateProblem.error(
                            f.file(), pointer + "/classes", "malformed class filter '" + classes + "'"));
                }
            } else {
                problems.add(TemplateProblem.error(
                        f.file(), pointer + "/classes", "expected a class filter string, got " + ce));
            }
        }

        Affects affects = Affects.OWN;
        if (json.has("affects")) {
            AbilityKinds.oneOf(json, pointer, "affects", List.of("own", "allied"), f);
            JsonElement ae = json.get("affects");
            if (ae instanceof JsonPrimitive p && p.isString()) {
                Affects parsed = Affects.of(p.getAsString());
                if (parsed != null) {
                    affects = parsed;
                }
            }
        }

        AbilityKinds.modifierList(json.get("modifiers"), pointer + "/modifiers", f);
        if (problems.size() > before) {
            return null;
        }

        List<Mod> mods = new ArrayList<>();
        for (JsonElement e : json.getAsJsonArray("modifiers")) {
            JsonObject mod = e.getAsJsonObject();
            mods.add(new Mod(
                    mod.get("path").getAsString(),
                    mod.get("op").getAsString(),
                    mod.get("value").getAsDouble()));
        }
        return new AuraDef(id, radius, period, classes, affects, mods);
    }

    private static double readNumber(JsonObject json, String key) {
        JsonElement e = json.get(key);
        return e instanceof JsonPrimitive p && p.isNumber() && Double.isFinite(p.getAsDouble()) ? p.getAsDouble() : 0;
    }
}
