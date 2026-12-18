package dev.strategos.core.content;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import dev.strategos.core.shared.CoreApi;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.TreeSet;
import org.jspecify.annotations.Nullable;

/**
 * Schema versioning, v0→v1 migrations, and author diagnostics for public datapack content (DATA-05).
 *
 * <p>Files without {@code schemaVersion} are treated as {@link #LEGACY} (0) and migrated cleanly without warnings
 * unless deprecated v0 aliases are rewritten. {@link #migrate} strips {@code schemaVersion} from the returned copy so
 * compiled canonical JSON hashes stay identical between clean v0 and v1 definitions.
 */
@CoreApi
public final class ContentSchema {
    public static final String FIELD = "schemaVersion";
    public static final int LEGACY = 0;
    public static final int CURRENT = 1;

    private static final int MAX_SUGGEST_DISTANCE = 2;

    /** Content file categories that accept {@code schemaVersion}. */
    @CoreApi
    public enum Kind {
        TEMPLATE,
        TECH,
        CIV,
        SCENARIO,
        CAMPAIGN
    }

    private ContentSchema() {}

    /**
     * Validates and migrates {@code raw} to {@link #CURRENT}, returning a defensive copy without {@link #FIELD}, or
     * {@code null} after recording an error if {@code schemaVersion} is invalid or unsupported.
     */
    public static @Nullable JsonObject migrate(Kind kind, JsonObject raw, String file, List<TemplateProblem> problems) {
        JsonObject copy = raw.deepCopy();
        JsonElement v = copy.remove(FIELD);
        int version;
        if (v == null) {
            version = LEGACY;
        } else if (v instanceof JsonPrimitive p
                && p.isNumber()
                && Double.isFinite(p.getAsDouble())
                && p.getAsDouble() == Math.rint(p.getAsDouble())) {
            long lv = (long) p.getAsDouble();
            if (lv < LEGACY) {
                problems.add(TemplateProblem.error(file, "/" + FIELD, "schemaVersion must be 0 or higher, got " + v));
                return null;
            }
            if (lv > CURRENT) {
                problems.add(TemplateProblem.error(
                        file, "/" + FIELD, "unsupported schemaVersion " + lv + "; maximum supported is " + CURRENT));
                return null;
            }
            version = (int) lv;
        } else {
            problems.add(TemplateProblem.error(file, "/" + FIELD, "expected a whole schemaVersion number, got " + v));
            return null;
        }
        if (version == LEGACY) {
            migrateLegacy(kind, copy, file, problems);
        }
        return copy;
    }

    private static void migrateLegacy(Kind kind, JsonObject copy, String file, List<TemplateProblem> problems) {
        switch (kind) {
            case TEMPLATE -> renameAlias(copy, "extends", "parent", file, problems);
            case TECH -> renameAlias(copy, "researchTime", "time", file, problems);
            case CIV -> migrateLegacyCiv(copy, file, problems);
            case SCENARIO -> renameAlias(copy, "victoryRule", "victory", file, problems);
            case CAMPAIGN -> {}
        }
    }

    private static void renameAlias(
            JsonObject copy, String legacyKey, String currentKey, String file, List<TemplateProblem> problems) {
        if (copy.has(legacyKey) && !copy.has(currentKey)) {
            JsonElement value = copy.remove(legacyKey);
            copy.add(currentKey, value);
            problems.add(TemplateProblem.warning(
                    file,
                    "/" + legacyKey,
                    "migrated deprecated schemaVersion 0 key '" + legacyKey + "' to '" + currentKey
                            + "'; set schemaVersion: " + CURRENT));
        }
    }

    private static void migrateLegacyCiv(JsonObject copy, String file, List<TemplateProblem> problems) {
        if (copy.get("aiProfile") instanceof JsonPrimitive ap && ap.isString() && !copy.has("ai")) {
            copy.remove("aiProfile");
            JsonObject ai = new JsonObject();
            ai.addProperty("profile", ap.getAsString());
            copy.add("ai", ai);
            problems.add(TemplateProblem.warning(
                    file,
                    "/aiProfile",
                    "migrated deprecated schemaVersion 0 key 'aiProfile' to 'ai/profile'; set schemaVersion: "
                            + CURRENT));
        }
    }

    /** Formats an unknown-key error message with an optional deterministic typo suggestion. */
    static String unknownKeyMessage(String key, Collection<String> known, String knownDisplay) {
        String hint = closest(key, known);
        String suggestion = hint != null ? " (did you mean '" + hint + "'?)" : "";
        return "unknown key '" + key + "'" + suggestion + "; known here: " + knownDisplay;
    }

    /**
     * Returns the closest candidate in {@code candidates} within edit distance {@value #MAX_SUGGEST_DISTANCE} and
     * strictly shorter distance than {@code unknown.length()}, or {@code null} when none is close.
     */
    static @Nullable String closest(String unknown, Collection<String> candidates) {
        if (unknown.isEmpty() || candidates.isEmpty()) {
            return null;
        }
        String needle = unknown.toLowerCase(Locale.ROOT);
        @Nullable String best = null;
        int bestDist = Integer.MAX_VALUE;
        for (String candidate : new TreeSet<>(candidates)) {
            int d = levenshtein(needle, candidate.toLowerCase(Locale.ROOT));
            if (d <= MAX_SUGGEST_DISTANCE && d < unknown.length() && d < bestDist) {
                bestDist = d;
                best = candidate;
            }
        }
        return best;
    }

    private static int levenshtein(String a, String b) {
        int m = a.length();
        int n = b.length();
        int[] prev = new int[n + 1];
        int[] curr = new int[n + 1];
        for (int j = 0; j <= n; j++) {
            prev[j] = j;
        }
        for (int i = 1; i <= m; i++) {
            curr[0] = i;
            char ca = a.charAt(i - 1);
            for (int j = 1; j <= n; j++) {
                int cost = ca == b.charAt(j - 1) ? 0 : 1;
                curr[j] = Math.min(Math.min(curr[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost);
            }
            int[] tmp = prev;
            prev = curr;
            curr = tmp;
        }
        return prev[n];
    }
}
