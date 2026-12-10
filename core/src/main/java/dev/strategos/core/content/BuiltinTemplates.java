package dev.strategos.core.content;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.strategos.core.shared.CivId;
import dev.strategos.core.shared.TechId;
import dev.strategos.core.shared.TemplateId;
import java.util.ArrayList;
import java.util.List;

/**
 * The set the core falls back to before data packs load, and the one L1 tests use: the bundled templates of the mod's
 * {@code data/strategos/strategos/templates/}, here as text, compiled by the same compiler. DATA-03's bundled-template
 * test keeps the two equal.
 */
final class BuiltinTemplates {

    /**
     * The indices the built-in set gave before, kept (ADR-0012's append-only table, across versions as within a
     * session): a template added later takes the next index, in id order, so a saved or hashed index never moves.
     */
    private static final TemplateIdTable PINNED = new TemplateIdTable(List.of(
            new TemplateId("strategos:unit/debug_walker"),
            new TemplateId("strategos:unit/infantry"),
            new TemplateId("strategos:unit/worker"),
            new TemplateId("strategos:building/barracks"), // M3
            new TemplateId("strategos:building/civic_centre"),
            new TemplateId("strategos:building/field"),
            new TemplateId("strategos:building/house"),
            new TemplateId("strategos:building/iron_mine"), // M4 T6
            new TemplateId("strategos:building/iron_mine_large"),
            new TemplateId("strategos:building/quarry"),
            new TemplateId("strategos:building/quarry_large"),
            new TemplateId("strategos:unit/chicken"), // M4 T7
            new TemplateId("strategos:unit/pig"),
            new TemplateId("strategos:unit/sheep"),
            new TemplateId("strategos:building/farmstead"), // M4, previously appended implicitly
            new TemplateId("strategos:building/storehouse"),
            new TemplateId("strategos:unit/archer"), // M5
            new TemplateId("strategos:unit/horseman"),
            new TemplateId("strategos:building/tower"), // M6 T20
            new TemplateId("strategos:building/arsenal"), // M6 T19
            new TemplateId("strategos:unit/ram"),
            new TemplateId("strategos:building/sentry_tower"), // M9 T11
            new TemplateId("strategos:building/palisade"), // M9 T13
            new TemplateId("strategos:building/palisade_gate"),
            new TemplateId("strategos:building/temple"), // M10 T13
            new TemplateId("strategos:unit/healer"),
            new TemplateId("strategos:unit/wild_boar"), // M10 T21
            new TemplateId("strategos:treasure/iron_cache"), // M12 T10
            new TemplateId("strategos:unit/catapult"), // M14 T4
            new TemplateId("strategos:building/stone_wall"), // M14 T6
            new TemplateId("strategos:building/stone_wall_gate"),
            new TemplateId("strategos:building/stone_tower"),
            new TemplateId("strategos:unit/hero_strategos"), // M14 T10
            new TemplateId("strategos:unit/hero_quartermaster"),
            new TemplateId("strategos:unit/hero_shieldbearer"),
            new TemplateId("strategos:building/wonder"), // M14 T11
            new TemplateId("strategos:building/corral"), // M14 T15
            new TemplateId("strategos:building/market"), // M14 T16
            new TemplateId("strategos:unit/trader"), // M14 T17
            new TemplateId("strategos:building/dock"), // M14 T22
            new TemplateId("strategos:unit/fishing_boat"),
            new TemplateId("strategos:unit/transport"), // M14 T23
            new TemplateId("strategos:unit/warship")));

    /** The indices the built-in techs were given, kept as {@link #PINNED} keeps the templates' (row 20). */
    private static final TechIdTable PINNED_TECHS = new TechIdTable(List.of(
            new TechId("strategos:gather_wood_1"),
            new TechId("strategos:phase_town"), // M6 T3
            new TechId("strategos:phase_village"),
            new TechId("strategos:carry_1"), // M6 T18
            new TechId("strategos:chainmail"),
            new TechId("strategos:gather_farm_1"),
            new TechId("strategos:gather_iron_1"),
            new TechId("strategos:gather_stone_1"),
            new TechId("strategos:iron_weapons"),
            new TechId("strategos:phase_city"), // M10 T15
            new TechId("strategos:gather_wood_2"),
            new TechId("strategos:gather_wood_3"),
            new TechId("strategos:gather_farm_2"),
            new TechId("strategos:gather_farm_3"),
            new TechId("strategos:gather_stone_2"),
            new TechId("strategos:gather_stone_3"),
            new TechId("strategos:gather_iron_2"),
            new TechId("strategos:gather_iron_3"),
            new TechId("strategos:carry_2"),
            new TechId("strategos:carry_3"),
            new TechId("strategos:diamond_weapons"),
            new TechId("strategos:netherite_weapons"),
            new TechId("strategos:iron_armour"),
            new TechId("strategos:diamond_armour"),
            new TechId("strategos:masonry_1"),
            new TechId("strategos:masonry_2"),
            new TechId("strategos:arrow_slits"),
            new TechId("strategos:carpentry"),
            new TechId("strategos:guild_lumber"),
            new TechId("strategos:guild_mining"),
            new TechId("strategos:phalanx"),
            new TechId("strategos:skirmish_drill"), // M10 T16
            new TechId("strategos:cartography"))); // M14 T19

    /**
     * The default civilisation (CIV-01, ADR-0028): today's content and behaviour. The mod ships the same definition as
     * {@code civs/default.json}; a set whose civilisations are exactly this one has no {@code $civs} in its hash.
     */
    static final String DEFAULT_CIV_JSON = """
        {
          "name": "strategos.civ.default",
          "phases": ["strategos.phase.0", "strategos.phase.1", "strategos.phase.2"],
          "roster": { "templates": "*", "techs": "*" },
          "centreClass": "CivicCentre",
          "roles": {
            "centre": "strategos:building/civic_centre",
            "house": "strategos:building/house",
            "worker": "strategos:unit/worker",
            "infantry": "strategos:unit/infantry",
            "ranged": "strategos:unit/archer",
            "cavalry": "strategos:unit/horseman",
            "siege": "strategos:unit/ram",
            "barracks": "strategos:building/barracks",
            "tower": "strategos:building/tower",
            "farmstead": "strategos:building/farmstead",
            "field": "strategos:building/field",
            "storehouse": "strategos:building/storehouse",
            "wall": "strategos:building/palisade",
            "gate": "strategos:building/palisade_gate",
            "temple": "strategos:building/temple",
            "healer": "strategos:unit/healer"
          },
          "start": {
            "resources": { "food": 300, "stone": 100, "iron": 100 },
            "entities": [
              { "role": "centre" },
              { "role": "worker", "dz": 9, "count": 5, "spread": 2 },
              { "role": "cavalry", "dx": -6, "dz": 10 },
              { "template": "strategos:unit/sheep", "dx": 9, "dz": 3, "count": 4, "spread": 2 },
              { "template": "strategos:unit/pig", "dx": -9, "dz": 3, "count": 2, "spread": 1.5 },
              { "template": "strategos:unit/chicken", "dx": 5, "dz": 11, "count": 3, "spread": 1.5 }
            ]
          },
          "bonuses": [],
          "rules": {},
          "ai": { "profile": "skirmish" },
          "art": { "palette": "strategos:roman" }
        }
        """;

    static final CivId DEFAULT_CIV_ID = new CivId("strategos:default");

    /** {@link #DEFAULT_CIV_JSON} decoded. */
    static final CivDef DEFAULT_CIV = defaultCiv();

    /** The canonical {@code $civs} of a set that has only the default: what a set's civilisations are compared to. */
    static final String DEFAULT_CIVS_CANONICAL = canonicalCivs(DEFAULT_CIV);

    private static CivDef defaultCiv() {
        List<TemplateProblem> problems = new ArrayList<>();
        CivDef civ = CivDef.fromJson(
                DEFAULT_CIV_ID,
                JsonParser.parseString(DEFAULT_CIV_JSON).getAsJsonObject(),
                "builtin/civs/default.json",
                problems);
        if (civ == null) {
            throw new IllegalStateException("the builtin civilisation does not decode: " + problems);
        }
        return civ;
    }

    private static String canonicalCivs(CivDef civ) {
        JsonObject o = new JsonObject();
        o.add(civ.id().value(), civ.toJson());
        return CanonicalJson.write(o);
    }

    private BuiltinTemplates() {}

    static TemplateSet compile() {
        return compile(true);
    }

    /**
     * The set with its techs (the wood tech and the phases Village and Town), the class {@code Village} and the
     * {@code Researcher} of the storehouse and the civic centre, or without all of them, as it was before TECH-01.
     */
    static TemplateSet compile(boolean withTechs) {
        List<RawTemplate> templates = new ArrayList<>(List.of(
                raw("strategos:template/unit_base", BuiltinUnits.UNIT_BASE, withTechs),
                raw("strategos:template/unit_soldier", BuiltinUnits.UNIT_SOLDIER, withTechs),
                raw("strategos:template/unit_infantry", BuiltinUnits.UNIT_INFANTRY, withTechs),
                raw("strategos:template/unit_fauna", BuiltinUnits.UNIT_FAUNA),
                raw("strategos:template/building_base", BuiltinBuildings.BUILDING_BASE, withTechs),
                raw("strategos:unit/debug_walker", BuiltinUnits.DEBUG_WALKER),
                raw("strategos:unit/infantry", BuiltinUnits.INFANTRY, withTechs),
                raw("strategos:unit/archer", BuiltinUnits.ARCHER, withTechs),
                raw("strategos:unit/horseman", BuiltinUnits.HORSEMAN, withTechs),
                raw("strategos:unit/worker", BuiltinUnits.WORKER, withTechs),
                raw("strategos:unit/sheep", BuiltinUnits.SHEEP, withTechs),
                raw("strategos:unit/pig", BuiltinUnits.PIG, withTechs),
                raw("strategos:unit/chicken", BuiltinUnits.CHICKEN),
                raw("strategos:building/civic_centre", BuiltinBuildings.CIVIC_CENTRE, withTechs),
                raw("strategos:building/field", BuiltinBuildings.FIELD, withTechs),
                raw("strategos:building/house", BuiltinBuildings.HOUSE, withTechs),
                raw("strategos:building/barracks", BuiltinBuildings.BARRACKS, withTechs),
                raw("strategos:building/storehouse", BuiltinBuildings.STOREHOUSE, withTechs),
                raw("strategos:building/farmstead", BuiltinBuildings.FARMSTEAD, withTechs),
                raw("strategos:building/quarry", BuiltinBuildings.QUARRY, withTechs),
                raw("strategos:building/quarry_large", BuiltinBuildings.QUARRY_LARGE),
                raw("strategos:building/iron_mine", BuiltinBuildings.IRON_MINE),
                raw("strategos:building/iron_mine_large", BuiltinBuildings.IRON_MINE_LARGE)));
        if (withTechs) {
            templates.add(
                    raw("strategos:building/tower", BuiltinBuildings.TOWER)); // on the build list Town adds (BLD-17)
            templates.add(raw("strategos:building/arsenal", BuiltinBuildings.ARSENAL)); // M6 T19
            templates.add(raw("strategos:unit/ram", BuiltinBuildings.RAM));
            templates.add(raw(
                    "strategos:building/sentry_tower",
                    BuiltinBuildings.SENTRY_TOWER)); // on the Village worker's list (BLD-12)
            templates.add(raw("strategos:building/palisade", BuiltinBuildings.PALISADE)); // BLD-13
            templates.add(raw("strategos:building/palisade_gate", BuiltinBuildings.PALISADE_GATE));
            templates.add(raw("strategos:building/temple", BuiltinBuildings.TEMPLE)); // CMB-12
            templates.add(raw("strategos:unit/healer", BuiltinBuildings.HEALER));
            templates.add(raw("strategos:unit/wild_boar", BuiltinUnits.WILD_BOAR)); // ECO-10
            templates.add(raw("strategos:treasure/iron_cache", TreasureContent.IRON_CACHE)); // ECO-11
            templates.add(raw("strategos:unit/catapult", BuiltinUnits.CATAPULT)); // CMB-15
            templates.add(raw("strategos:building/stone_wall", BuiltinBuildings.STONE_WALL)); // BLD-14
            templates.add(raw("strategos:building/stone_wall_gate", BuiltinBuildings.STONE_WALL_GATE));
            templates.add(raw("strategos:building/stone_tower", BuiltinBuildings.STONE_TOWER));
            templates.add(raw("strategos:unit/hero_strategos", BuiltinUnits.HERO_STRATEGOS)); // CMB-14
            templates.add(raw("strategos:unit/hero_quartermaster", BuiltinUnits.HERO_QUARTERMASTER));
            templates.add(raw("strategos:unit/hero_shieldbearer", BuiltinUnits.HERO_SHIELDBEARER));
            templates.add(raw("strategos:building/wonder", BuiltinBuildings.WONDER)); // MATCH-10
            templates.add(raw("strategos:building/corral", BuiltinBuildings.CORRAL)); // ECO-12
            templates.add(raw("strategos:building/market", BuiltinBuildings.MARKET)); // ECO-13
            templates.add(raw("strategos:unit/trader", BuiltinUnits.TRADER)); // ECO-13
            templates.add(raw("strategos:building/dock", BuiltinBuildings.DOCK)); // UNIT-08
            templates.add(raw("strategos:unit/fishing_boat", BuiltinUnits.FISHING_BOAT));
            templates.add(raw("strategos:unit/transport", BuiltinUnits.TRANSPORT)); // UNIT-08
            templates.add(raw("strategos:unit/warship", BuiltinUnits.WARSHIP));
        }
        TemplateCompiler.Result result = TemplateCompiler.compile(
                templates,
                withTechs
                        ? List.of(
                                tech("strategos:gather_wood_1", BuiltinTechs.GATHER_WOOD_1),
                                tech("strategos:gather_farm_1", BuiltinTechs.GATHER_FARM_1),
                                tech("strategos:gather_stone_1", BuiltinTechs.GATHER_STONE_1),
                                tech("strategos:gather_iron_1", BuiltinTechs.GATHER_IRON_1),
                                tech("strategos:carry_1", BuiltinTechs.CARRY_1),
                                tech("strategos:iron_weapons", BuiltinTechs.IRON_WEAPONS),
                                tech("strategos:chainmail", BuiltinTechs.CHAINMAIL),
                                tech("strategos:phase_town", BuiltinTechs.PHASE_TOWN),
                                tech("strategos:gather_wood_2", BuiltinTechs.GATHER_WOOD_2),
                                tech("strategos:gather_wood_3", BuiltinTechs.GATHER_WOOD_3),
                                tech("strategos:gather_farm_2", BuiltinTechs.GATHER_FARM_2),
                                tech("strategos:gather_farm_3", BuiltinTechs.GATHER_FARM_3),
                                tech("strategos:gather_stone_2", BuiltinTechs.GATHER_STONE_2),
                                tech("strategos:gather_stone_3", BuiltinTechs.GATHER_STONE_3),
                                tech("strategos:gather_iron_2", BuiltinTechs.GATHER_IRON_2),
                                tech("strategos:gather_iron_3", BuiltinTechs.GATHER_IRON_3),
                                tech("strategos:carry_2", BuiltinTechs.CARRY_2),
                                tech("strategos:carry_3", BuiltinTechs.CARRY_3),
                                tech("strategos:diamond_weapons", BuiltinTechs.DIAMOND_WEAPONS),
                                tech("strategos:netherite_weapons", BuiltinTechs.NETHERITE_WEAPONS),
                                tech("strategos:iron_armour", BuiltinTechs.IRON_ARMOUR),
                                tech("strategos:diamond_armour", BuiltinTechs.DIAMOND_ARMOUR),
                                tech("strategos:masonry_1", BuiltinTechs.MASONRY_1),
                                tech("strategos:masonry_2", BuiltinTechs.MASONRY_2),
                                tech("strategos:arrow_slits", BuiltinTechs.ARROW_SLITS),
                                tech("strategos:carpentry", BuiltinTechs.CARPENTRY),
                                tech("strategos:guild_lumber", BuiltinTechs.GUILD_LUMBER),
                                tech("strategos:guild_mining", BuiltinTechs.GUILD_MINING),
                                tech("strategos:phalanx", BuiltinTechs.PHALANX),
                                tech("strategos:skirmish_drill", BuiltinTechs.SKIRMISH_DRILL),
                                tech("strategos:cartography", BuiltinTechs.CARTOGRAPHY),
                                tech("strategos:phase_city", BuiltinTechs.PHASE_CITY),
                                tech("strategos:phase_village", BuiltinTechs.PHASE_VILLAGE))
                        : List.of(),
                withTechs ? List.of(defaultCivFile()) : List.of(),
                PINNED,
                PINNED_TECHS,
                PlaceholderBlueprints.byId());
        if (!result.ok()) {
            throw new IllegalStateException("the builtin templates do not compile: " + result.problems());
        }
        return result.set();
    }

    private static RawCiv defaultCivFile() {
        return new RawCiv(
                DEFAULT_CIV_ID,
                "builtin/civs/default.json",
                JsonParser.parseString(DEFAULT_CIV_JSON).getAsJsonObject());
    }

    private static RawTech tech(String id, String json) {
        return new RawTech(
                new TechId(id),
                "builtin/techs/" + id.substring(id.indexOf(':') + 1) + ".json",
                JsonParser.parseString(json).getAsJsonObject());
    }

    /**
     * A template as the set had it before TECH-01 without {@code withTechs}: no {@code Researcher}, no {@code Look}
     * (TECH-03), and none of the class {@code Village} (TECH-02), so that set keeps its version.
     */
    private static RawTemplate raw(String id, String json, boolean withTechs) {
        JsonObject object = JsonParser.parseString(json).getAsJsonObject();
        if (!withTechs) {
            object.remove("Researcher");
            object.remove("Look"); // TECH-03's tiers, which only the techs raise
            object.remove("Abilities"); // UNIT-10's, long after that pin
            object.remove("Promotion"); // CMB-11's ranks and values, likewise
            object.remove("Loot"); // CMB-13's, too
            if (object.has("Vision")) { // MATCH-16's night factor and light radii
                JsonObject vision = object.getAsJsonObject("Vision");
                vision.remove("night");
                vision.remove("light");
                if (vision.size() == 0) {
                    object.remove("Vision");
                }
            }
            if (id.equals("strategos:unit/sheep") || id.equals("strategos:unit/pig")) {
                object.remove("Cost"); // ECO-12's: an animal is bought at a corral, which the techs' set has
            }
            if (id.equals("strategos:building/quarry")) { // AI-09's deeper small quarry: the pin keeps its 1000
                object.getAsJsonObject("Deposit").addProperty("amount", 1000);
            }
            if (object.has("Builder")) {
                object.getAsJsonObject("Builder").remove("buildings"); // the build list the phases add to (BLD-17)
            }
            JsonObject identity = object.getAsJsonObject("Identity");
            if (identity != null && identity.has("classes")) { // the soldier base (CMB-11) names no classes
                identity.addProperty(
                        "classes",
                        identity.get("classes")
                                .getAsString()
                                .replace(" +Village", "")
                                .replace(" +Town", "")
                                .replace(" +Hunter", "")); // ECO-10's
            }
            if (object.has("ResourceGatherer")) { // ECO-10's hunt rate, and the cavalry's whole gatherer block
                JsonObject gatherer = object.getAsJsonObject("ResourceGatherer");
                JsonObject food = gatherer.getAsJsonObject("rates").getAsJsonObject("food");
                food.remove("hunt");
                if (id.equals("strategos:unit/horseman")) {
                    food.remove("meat"); // ECO-12's rate for a rider's own herd
                }
                if (food.size() == 0) {
                    object.remove("ResourceGatherer");
                }
            }
        }
        String path = id.substring(id.indexOf(':') + 1);
        return new RawTemplate(new TemplateId(id), "builtin/" + path + ".json", object);
    }

    private static RawTemplate raw(String id, String json) {
        JsonObject object = JsonParser.parseString(json).getAsJsonObject();
        String path = id.substring(id.indexOf(':') + 1);
        return new RawTemplate(new TemplateId(id), "builtin/" + path + ".json", object);
    }
}
