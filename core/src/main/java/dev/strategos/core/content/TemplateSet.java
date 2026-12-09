package dev.strategos.core.content;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.strategos.core.shared.CivId;
import dev.strategos.core.shared.Hex64;
import dev.strategos.core.shared.Stance;
import dev.strategos.core.shared.TechId;
import dev.strategos.core.shared.TemplateId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import org.jspecify.annotations.Nullable;

/**
 * An immutable set of unit templates in net-index order, with their flattened JSON (04 §8.3): its version is the
 * SHA-256 of the canonical JSON of every template keyed by id and, when the set has techs, of the techs under the key
 * {@code $techs} and, when they are not just the implied default, of the civilisations under {@code $civs}, so two servers with equal content have equal versions.
 * Net indices come from the session's {@link TemplateIdTable}, so a set after a reload may leave a retired one out.
 * {@link TemplateCompiler} builds sets from data; the constructor builds one from code, as tests and M0 did.
 */
public final class TemplateSet {
    public static final TemplateId DEBUG_WALKER = new TemplateId("strategos:unit/debug_walker");
    public static final TemplateId INFANTRY = new TemplateId("strategos:unit/infantry");
    public static final TemplateId WORKER = new TemplateId("strategos:unit/worker");

    private static final TemplateSet BUILTIN = BuiltinTemplates.compile();

    private final List<UnitTemplate> templates;
    private final java.util.Map<TemplateId, UnitTemplate> byId; // the first of each id, as the list's scan found it
    private final List<JsonObject> flattened;
    private final int[] position; // by net index: the template's place in the list, -1 for a retired index
    private final byte[] sha;
    private final ClassTokens tokens;
    private final ValuePaths valuePaths;
    private final ValuePaths tokenPaths;
    private final double[][] values; // by net index, then value path id; NaN where a template has no such number
    private final @Nullable String[][] texts; // by net index, then token path id
    private final @Nullable Blueprint[] blueprints; // by net index: a building's shape
    private final List<TechDef> techs; // ascending by net index
    private final int[] techPosition; // by tech net index: the tech's place in the list, -1 for a retired index
    private final List<CivDef> civs; // ascending by id; never empty
    private final boolean impliedCivs; // the built-in default, left out of the hash
    private final int[] noIndices = new int[0];

    private final List<AbilityDef> abilities; // every ability of the set by id, ascending (UNIT-10)
    private final List<List<AbilityDef>> abilitiesOf; // by net index: a template's own, ascending by id
    private final boolean autocasts; // whether any ability is used by itself
    private final List<AuraDef> auras; // every aura of the set by id, ascending (CMB-14)
    private final List<List<AuraDef>> aurasOf; // by net index: a template's own, ascending by id
    private final int[][] auraIndicesOf; // by net index: indices into auras()
    private final boolean hasAuras; // whether any template has auras
    private final List<UnitTemplate> heroes; // non-building templates carrying the Hero class (CMB-14)
    private final int[] heroSlot; // by net index: index in heroes(), -1 for non-heroes
    private final boolean[] wonderSlot; // by net index: true for building templates carrying Wonder (MATCH-10)
    private final boolean hasWonders; // whether any template carries Wonder
    private final @Nullable PromotionDef[] promotionByIndex; // by net index: a unit's ranks, null for most (CMB-11)
    private final long[][] promotionMilli; // by net index: the thresholds as primitives, null where no ranks
    private final boolean hasRanks; // whether any template has ranks

    /** A set from code: each template's JSON is {@link UnitTemplate#toJson()}. */
    public TemplateSet(List<UnitTemplate> templates) {
        this(templates, json(templates));
    }

    /** Templates ascending by {@code netIndex}, ids distinct; speeds and sizes positive. */
    TemplateSet(List<UnitTemplate> templates, List<JsonObject> flattened) {
        this(templates, flattened, List.of());
    }

    /** As above, with the technologies (TECH-01) ascending by net index, ids distinct. */
    TemplateSet(List<UnitTemplate> templates, List<JsonObject> flattened, List<TechDef> techs) {
        this(templates, flattened, techs, List.of());
    }

    /**
     * As above, with the civilisations (CIV-01) distinct by id. No civilisations, or exactly the built-in default,
     * is the implied default: the set then has it and its canonical form no {@code $civs} entry, so every set made
     * before civilisations keeps its version.
     */
    TemplateSet(List<UnitTemplate> templates, List<JsonObject> flattened, List<TechDef> techs, List<CivDef> civs) {
        if (templates.size() != flattened.size()) {
            throw new IllegalArgumentException("one JSON per template");
        }
        Set<String> tokenNames = new LinkedHashSet<>();
        int indices = templates.stream().mapToInt(UnitTemplate::netIndex).max().orElse(-1) + 1;
        this.position = new int[Math.max(0, indices)];
        Arrays.fill(position, -1);
        for (int i = 0; i < templates.size(); i++) {
            UnitTemplate t = templates.get(i);
            if (t.netIndex() < 0
                    || (i > 0 && t.netIndex() <= templates.get(i - 1).netIndex())) {
                throw new IllegalArgumentException(t.id() + " has net index " + t.netIndex() + " at position " + i);
            }
            position[t.netIndex()] = i;
            if (!t.isBuilding()
                    && !(t.walkSpeed() > 0 && t.width() > 0 && t.height() > 0 && t.turnRate() > 0 && t.radius() > 0)) {
                throw new IllegalArgumentException(t.id() + " needs a positive speed, turn rate and size");
            }
            for (int j = 0; j < i; j++) {
                if (templates.get(j).id().equals(t.id())) {
                    throw new IllegalArgumentException(t.id() + " listed twice");
                }
            }
            tokenNames.addAll(t.classes());
        }
        this.templates = List.copyOf(templates);
        java.util.Map<TemplateId, UnitTemplate> ids =
                new java.util.TreeMap<>(java.util.Comparator.comparing(TemplateId::value));
        for (UnitTemplate t : this.templates) {
            ids.putIfAbsent(t.id(), t);
        }
        this.byId = ids; // M13 T1: the AI reads a template by id a unit and a building, and the scan was a cost
        List<JsonObject> copies = new ArrayList<>();
        JsonObject canonical = new JsonObject();
        List<String> paths = new ArrayList<>(CorePaths.all());
        List<String> lists = new ArrayList<>();
        for (int i = 0; i < flattened.size(); i++) {
            JsonObject json = flattened.get(i).deepCopy();
            stanceAsCode(json);
            copies.add(json);
            canonical.add(templates.get(i).id().value(), json.deepCopy());
            leafPaths(json, "", paths, lists);
        }
        this.flattened = List.copyOf(copies);
        int techIndices = techs.stream().mapToInt(TechDef::netIndex).max().orElse(-1) + 1;
        this.techPosition = new int[Math.max(0, techIndices)];
        Arrays.fill(techPosition, -1);
        JsonObject techJson = new JsonObject();
        for (int i = 0; i < techs.size(); i++) {
            TechDef d = techs.get(i);
            if (d.netIndex() < 0 || (i > 0 && d.netIndex() <= techs.get(i - 1).netIndex())) {
                throw new IllegalArgumentException(d.id() + " has net index " + d.netIndex() + " at position " + i);
            }
            techPosition[d.netIndex()] = i;
            for (int j = 0; j < i; j++) {
                if (techs.get(j).id().equals(d.id())) {
                    throw new IllegalArgumentException(d.id() + " listed twice");
                }
            }
            techJson.add(d.id().value(), d.toJson());
        }
        this.techs = List.copyOf(techs);
        if (!techs.isEmpty()) {
            canonical.add("$techs", techJson); // no template id can be '$techs': sets without techs keep their hash
        }
        List<CivDef> sortedCivs = new ArrayList<>(civs);
        sortedCivs.sort((a, b) -> a.id().value().compareTo(b.id().value()));
        JsonObject civJson = new JsonObject();
        for (int i = 0; i < sortedCivs.size(); i++) {
            CivDef c = sortedCivs.get(i);
            if (i > 0 && sortedCivs.get(i - 1).id().equals(c.id())) {
                throw new IllegalArgumentException(c.id() + " listed twice");
            }
            civJson.add(c.id().value(), c.toJson());
        }
        boolean implied =
                sortedCivs.isEmpty() || CanonicalJson.write(civJson).equals(BuiltinTemplates.DEFAULT_CIVS_CANONICAL);
        this.impliedCivs = implied;
        this.civs = implied ? List.of(BuiltinTemplates.DEFAULT_CIV) : List.copyOf(sortedCivs);
        if (!implied) {
            canonical.add("$civs", civJson); // likewise reserved: a set with only the default keeps its hash
        }
        Map<String, AbilityDef> byId = new TreeMap<>();
        List<List<AbilityDef>> own = new ArrayList<>();
        for (int k = 0; k < indices; k++) {
            own.add(List.of());
        }
        for (int i = 0; i < templates.size(); i++) {
            List<AbilityDef> mine = templates.get(i).isBuilding() ? List.of() : AbilityChecks.defs(copies.get(i));
            for (AbilityDef def : mine) {
                byId.putIfAbsent(def.id(), def);
            }
            own.set(templates.get(i).netIndex(), mine);
        }
        this.abilities = List.copyOf(byId.values());
        this.abilitiesOf = List.copyOf(own);
        this.autocasts = abilities.stream().anyMatch(AbilityDef::autocast);
        Map<String, AuraDef> auraById = new TreeMap<>();
        List<List<AuraDef>> ownAuras = new ArrayList<>();
        for (int k = 0; k < indices; k++) {
            ownAuras.add(List.of());
        }
        for (int i = 0; i < templates.size(); i++) {
            List<AuraDef> mine = templates.get(i).isBuilding() ? List.of() : AuraChecks.defs(copies.get(i));
            for (AuraDef def : mine) {
                auraById.putIfAbsent(def.id(), def);
            }
            ownAuras.set(templates.get(i).netIndex(), mine);
        }
        this.auras = List.copyOf(auraById.values());
        this.aurasOf = List.copyOf(ownAuras);
        this.auraIndicesOf = new int[indices][];
        for (int k = 0; k < indices; k++) {
            List<AuraDef> mine = ownAuras.get(k);
            if (mine.isEmpty()) {
                this.auraIndicesOf[k] = noIndices;
            } else {
                int[] idx = new int[mine.size()];
                for (int m = 0; m < mine.size(); m++) {
                    idx[m] = auraIndex(mine.get(m).id());
                }
                this.auraIndicesOf[k] = idx;
            }
        }
        this.hasAuras = !this.auras.isEmpty();
        int[] heroIndices = new int[indices];
        Arrays.fill(heroIndices, -1);
        boolean[] wonderIndices = new boolean[indices];
        boolean anyWonder = false;
        List<UnitTemplate> heroList = new ArrayList<>();
        for (UnitTemplate t : templates) {
            if (!t.isBuilding() && t.classes().contains("Hero")) {
                if (heroList.size() >= Long.SIZE) {
                    throw new IllegalArgumentException("at most " + Long.SIZE + " hero templates");
                }
                heroIndices[t.netIndex()] = heroList.size();
                heroList.add(t);
            } else if (t.isBuilding() && t.classes().contains("Wonder")) {
                wonderIndices[t.netIndex()] = true;
                anyWonder = true;
            }
        }
        this.heroes = List.copyOf(heroList);
        this.heroSlot = heroIndices;
        this.wonderSlot = wonderIndices;
        this.hasWonders = anyWonder;
        List<@Nullable PromotionDef> ranked = new ArrayList<>();
        for (int k = 0; k < indices; k++) {
            ranked.add(null);
        }
        for (int i = 0; i < templates.size(); i++) {
            if (!templates.get(i).isBuilding()) {
                ranked.set(templates.get(i).netIndex(), PromotionChecks.def(copies.get(i)));
            }
        }
        this.promotionByIndex = ranked.toArray(new PromotionDef[0]);
        this.promotionMilli = new long[indices][];
        boolean any = false;
        for (int k = 0; k < indices; k++) {
            PromotionDef def = promotionByIndex[k];
            if (def != null) {
                any = true;
                promotionMilli[k] =
                        def.thresholds().stream().mapToLong(Long::longValue).toArray();
            }
        }
        this.hasRanks = any;
        this.sha = CanonicalJson.sha256(CanonicalJson.write(canonical));
        this.tokens = new ClassTokens(tokenNames);
        this.valuePaths = new ValuePaths(paths);
        this.tokenPaths = new ValuePaths(lists);
        this.blueprints = new Blueprint[indices];
        for (int k = 0; k < templates.size(); k++) {
            JsonElement bp = copies.get(k).get("Blueprint");
            if (templates.get(k).isBuilding() && bp != null && bp.isJsonObject()) {
                List<TemplateProblem> problems = new ArrayList<>();
                blueprints[templates.get(k).netIndex()] = Blueprint.fromJson(
                        bp.getAsJsonObject(), templates.get(k).id().value(), problems);
            }
        }
        String[][] valueKeys = keys(valuePaths); // split once, not once a template
        String[][] tokenKeys = keys(tokenPaths);
        this.values = new double[indices][valuePaths.size()];
        this.texts = new String[indices][tokenPaths.size()];
        for (double[] row : values) {
            Arrays.fill(row, Double.NaN); // a retired index has no numbers
        }
        for (int k = 0; k < templates.size(); k++) {
            int i = templates.get(k).netIndex();
            JsonObject json = copies.get(k);
            for (ValuePath p : valuePaths.all()) {
                JsonElement leaf = leaf(json, valueKeys[p.id()]);
                values[i][p.id()] = leaf != null
                                && leaf.isJsonPrimitive()
                                && leaf.getAsJsonPrimitive().isNumber()
                        ? leaf.getAsDouble()
                        : typed(templates.get(k), p.path());
            }
            for (ValuePath p : tokenPaths.all()) {
                JsonElement leaf = leaf(json, tokenKeys[p.id()]);
                texts[i][p.id()] = leaf != null
                                && leaf.isJsonPrimitive()
                                && leaf.getAsJsonPrimitive().isString()
                        ? leaf.getAsString()
                        : null;
            }
        }
    }

    /** {@link #DEBUG_WALKER} (net index 0, 0.25 blocks per tick) and {@link #INFANTRY}, as the bundled data defines them. */
    public static TemplateSet builtin() {
        return BUILTIN;
    }

    public @Nullable UnitTemplate byId(TemplateId id) {
        return byId.get(id);
    }

    public UnitTemplate byIndex(int netIndex) {
        if (!has(netIndex)) {
            throw new IllegalArgumentException("no template with net index " + netIndex);
        }
        return templates.get(position[netIndex]);
    }

    /** Building template {@code netIndex}'s blueprint (BLD-01), or null for a unit's or a building without one. */
    public @Nullable Blueprint blueprint(int netIndex) {
        return netIndex >= 0 && netIndex < blueprints.length ? blueprints[netIndex] : null;
    }

    /** Whether a template holds {@code netIndex}: false for a retired index or one past the set's. */
    public boolean has(int netIndex) {
        return netIndex >= 0 && netIndex < position.length && position[netIndex] >= 0;
    }

    /** One past the highest net index: the size of anything indexed by template. */
    public int indexCount() {
        return position.length;
    }

    /** In net-index order. */
    public List<UnitTemplate> all() {
        return templates;
    }

    /** The technologies (TECH-01) in net-index order. */
    public List<TechDef> techs() {
        return techs;
    }

    public @Nullable TechDef tech(TechId id) {
        for (TechDef t : techs) {
            if (t.id().equals(id)) {
                return t;
            }
        }
        return null;
    }

    /** The tech holding {@code netIndex}, or null for a retired or unknown index. */
    public @Nullable TechDef techByIndex(int netIndex) {
        return netIndex >= 0 && netIndex < techPosition.length && techPosition[netIndex] >= 0
                ? techs.get(techPosition[netIndex])
                : null;
    }

    /** The civilisations (CIV-01) ascending by id; a set with none declared has the built-in default alone. */
    public List<CivDef> civs() {
        return civs;
    }

    /** Whether the civilisations are the implied default: the canonical form has no {@code $civs}. */
    public boolean hasImpliedCivs() {
        return impliedCivs;
    }

    public @Nullable CivDef civ(CivId id) {
        for (CivDef c : civs) {
            if (c.id().equals(id)) {
                return c;
            }
        }
        return null;
    }

    /** A copy of a template's flattened JSON, or null for an unknown id. */
    public @Nullable JsonObject flattened(TemplateId id) {
        UnitTemplate t = byId(id);
        return t == null ? null : flattened.get(position[t.netIndex()]).deepCopy();
    }

    /** The SHA-256 of the canonical JSON of every template. */
    public byte[] sha() {
        return sha.clone();
    }

    /** {@link #sha()} in hex. */
    public String version() {
        StringBuilder sb = new StringBuilder();
        for (byte b : sha) {
            sb.append(Character.forDigit((b >> 4) & 0xF, 16)).append(Character.forDigit(b & 0xF, 16));
        }
        return sb.toString();
    }

    /** The version's first 8 bytes: part of a match's identity in journals and saves. */
    public long hash() {
        long h = 0;
        for (int i = 0; i < 8; i++) {
            h = (h << 8) | (sha[i] & 0xFF);
        }
        return h;
    }

    public ClassTokens tokens() {
        return tokens;
    }

    /** The numbers templates carry, and the core's own paths ({@link CorePaths}) even where none does. */
    public ValuePaths valuePaths() {
        return valuePaths;
    }

    /** The token lists templates carry: string leaves of space-separated tokens, such as {@code Identity/classes}. */
    public ValuePaths tokenPaths() {
        return tokenPaths;
    }

    /** Every ability of the set, ascending by id: an ability's index here is its net index (UNIT-10). */
    public List<AbilityDef> abilities() {
        return abilities;
    }

    /** The ability {@code id}, or null. */
    public @Nullable AbilityDef ability(String id) {
        int at = abilityIndex(id);
        return at < 0 ? null : abilities.get(at);
    }

    /** The index of ability {@code id} in {@link #abilities()}, or -1. */
    public int abilityIndex(String id) {
        int lo = 0;
        int hi = abilities.size() - 1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            int c = abilities.get(mid).id().compareTo(id);
            if (c == 0) {
                return mid;
            }
            if (c < 0) {
                lo = mid + 1;
            } else {
                hi = mid - 1;
            }
        }
        return -1;
    }

    /** Whether template {@code netIndex} is a hero unit (carries the {@code Hero} class token). */
    public boolean isHero(int netIndex) {
        return has(netIndex) && heroSlot[netIndex] >= 0;
    }

    /** Zero-based hero bit index for template {@code netIndex} in {@link #heroes()}, or -1 if not a hero. */
    public int heroIndex(int netIndex) {
        return has(netIndex) ? heroSlot[netIndex] : -1;
    }

    /** Every hero template of this set, in net-index order. */
    public List<UnitTemplate> heroes() {
        return heroes;
    }

    /** Whether template {@code netIndex} is a building carrying the {@code Wonder} class token. */
    public boolean isWonder(int netIndex) {
        return has(netIndex) && wonderSlot[netIndex];
    }

    /** Whether any template of this set carries the {@code Wonder} class token. */
    public boolean hasWonders() {
        return hasWonders;
    }

    /** Template {@code netIndex}'s abilities, ascending by id; none for a building or a retired index. */
    public List<AbilityDef> abilitiesOf(int netIndex) {
        return netIndex >= 0 && netIndex < abilitiesOf.size() ? abilitiesOf.get(netIndex) : List.of();
    }

    /** Every aura of the set, ascending by id: an aura's index here is its net index (CMB-14). */
    public List<AuraDef> auras() {
        return auras;
    }

    /** The aura {@code id}, or null. */
    public @Nullable AuraDef aura(String id) {
        int at = auraIndex(id);
        return at < 0 ? null : auras.get(at);
    }

    /** The index of aura {@code id} in {@link #auras()}, or -1. */
    public int auraIndex(String id) {
        int lo = 0;
        int hi = auras.size() - 1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            int c = auras.get(mid).id().compareTo(id);
            if (c == 0) {
                return mid;
            }
            if (c < 0) {
                lo = mid + 1;
            } else {
                hi = mid - 1;
            }
        }
        return -1;
    }

    /** Template {@code netIndex}'s auras, ascending by id; none for a building or a retired index. */
    public List<AuraDef> aurasOf(int netIndex) {
        return netIndex >= 0 && netIndex < aurasOf.size() ? aurasOf.get(netIndex) : List.of();
    }

    /** Template {@code netIndex}'s aura indices into {@link #auras()}; empty for a building or a template without auras. */
    public int[] auraIndicesOf(int netIndex) {
        return netIndex >= 0 && netIndex < auraIndicesOf.length ? auraIndicesOf[netIndex] : noIndices;
    }

    /** Whether any template of the set declares an aura. */
    public boolean hasAuras() {
        return hasAuras;
    }

    /** Template {@code netIndex}'s ranks (CMB-11), or null for a template that has none: most, and every building. */
    public @Nullable PromotionDef promotion(int netIndex) {
        return netIndex >= 0 && netIndex < promotionByIndex.length ? promotionByIndex[netIndex] : null;
    }

    /** Whether any template of the set has ranks; false makes experience crediting a no-op. */
    public boolean hasPromotions() {
        return hasRanks;
    }

    /** Template {@code netIndex}'s rank thresholds in milli-experience as primitives; null without ranks. */
    public long @Nullable [] promotionThresholds(int netIndex) {
        return netIndex >= 0 && netIndex < promotionMilli.length ? promotionMilli[netIndex] : null;
    }

    /** Whether some ability of the set is used by its idle owners by themselves. */
    public boolean hasAutocast() {
        return autocasts;
    }

    /** Template {@code netIndex}'s number at value path {@code path}, the typed default for a core path, else NaN. */
    public double value(int netIndex, int path) {
        return values[netIndex][path];
    }

    /** Template {@code netIndex}'s token list at token path {@code path}, or null when it has none. */
    public @Nullable String text(int netIndex, int path) {
        return texts[netIndex][path];
    }

    @Override
    public String toString() {
        return "TemplateSet[" + templates.size() + " templates, " + Hex64.format(hash()) + "]";
    }

    private static List<JsonObject> json(List<UnitTemplate> templates) {
        List<JsonObject> list = new ArrayList<>();
        for (UnitTemplate t : templates) {
            list.add(t.toJson());
        }
        return list;
    }

    /** Every numeric leaf's path, such as {@code UnitMotion/walkSpeed}, and every string leaf's. */
    static void leafPaths(JsonObject json, String prefix, List<String> numbers, List<String> strings) {
        Map<String, JsonElement> sorted = new TreeMap<>(json.asMap());
        for (Map.Entry<String, JsonElement> e : sorted.entrySet()) {
            String path = prefix.isEmpty() ? e.getKey() : prefix + "/" + e.getKey();
            if (e.getValue().isJsonObject()) {
                leafPaths(e.getValue().getAsJsonObject(), path, numbers, strings);
            } else if (e.getValue().isJsonPrimitive()
                    && e.getValue().getAsJsonPrimitive().isNumber()) {
                numbers.add(path);
            } else if (e.getValue().isJsonPrimitive()
                    && e.getValue().getAsJsonPrimitive().isString()) {
                strings.add(path);
            }
        }
    }

    /** A stance written by name ({@code Behaviour/stance}) becomes its code, the number the path carries. */
    private static void stanceAsCode(JsonObject json) {
        JsonElement behaviour = json.get("Behaviour");
        if (behaviour == null || !behaviour.isJsonObject()) {
            return;
        }
        JsonElement stance = behaviour.getAsJsonObject().get("stance");
        if (stance != null
                && stance.isJsonPrimitive()
                && stance.getAsJsonPrimitive().isString()) {
            Stance named = Stance.byId(stance.getAsString());
            if (named != null) {
                behaviour.getAsJsonObject().addProperty("stance", named.code());
            }
        }
    }

    private static String[][] keys(ValuePaths paths) {
        String[][] keys = new String[paths.size()][];
        for (ValuePath p : paths.all()) {
            keys[p.id()] = p.path().split("/", -1);
        }
        return keys;
    }

    private static @Nullable JsonElement leaf(JsonObject json, String[] path) {
        JsonElement at = json;
        for (String key : path) {
            if (!at.isJsonObject()) {
                return null;
            }
            at = at.getAsJsonObject().get(key);
            if (at == null) {
                return null;
            }
        }
        return at;
    }

    /** A core path a template's JSON leaves out has the typed template's default. */
    private static double typed(UnitTemplate t, String path) {
        return switch (path) {
            case CorePaths.WALK_SPEED -> t.walkSpeed();
            case CorePaths.TURN_RATE -> t.turnRate();
            case CorePaths.HEALTH -> CorePaths.DEFAULT_HEALTH;
            case CorePaths.RESIST_HACK,
                    CorePaths.RESIST_PIERCE,
                    CorePaths.RESIST_CRUSH,
                    CorePaths.MELEE_HACK,
                    CorePaths.MELEE_PIERCE,
                    CorePaths.MELEE_CRUSH,
                    CorePaths.RANGED_HACK,
                    CorePaths.RANGED_PIERCE,
                    CorePaths.RANGED_CRUSH,
                    CorePaths.RANGED_FIRE,
                    CorePaths.RANGED_RANGE,
                    CorePaths.FLEE -> 0;
            case CorePaths.STANCE -> CorePaths.DEFAULT_STANCE;
            case CorePaths.MELEE_REACH -> CorePaths.DEFAULT_REACH;
            case CorePaths.MELEE_PREPARE -> CorePaths.DEFAULT_PREPARE;
            case CorePaths.MELEE_REPEAT -> CorePaths.DEFAULT_REPEAT;
            case CorePaths.RANGED_PREPARE -> CorePaths.DEFAULT_RANGED_PREPARE;
            case CorePaths.RANGED_REPEAT -> CorePaths.DEFAULT_RANGED_REPEAT;
            case CorePaths.RANGED_SPEED -> CorePaths.DEFAULT_RANGED_SPEED;
            case CorePaths.RANGED_SPREAD -> CorePaths.DEFAULT_RANGED_SPREAD;
            case CorePaths.HIGH_RANGE -> CorePaths.DEFAULT_HIGH_RANGE;
            case CorePaths.HIGH_DAMAGE -> CorePaths.DEFAULT_HIGH_DAMAGE;
            case CorePaths.HIGH_MAX -> CorePaths.DEFAULT_HIGH_MAX;
            case CorePaths.VISION -> CorePaths.DEFAULT_VISION;
            default -> Double.NaN;
        };
    }
}
