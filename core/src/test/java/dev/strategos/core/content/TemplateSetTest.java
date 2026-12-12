package dev.strategos.core.content;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.strategos.core.shared.TechId;
import dev.strategos.core.shared.TemplateId;
import java.util.List;
import org.junit.jupiter.api.Test;

class TemplateSetTest {

    @Test
    void builtinHoldsTheDebugWalkerTheInfantryAndTheWorker() {
        TemplateSet set = TemplateSet.builtin();
        UnitTemplate walker = set.byId(TemplateSet.DEBUG_WALKER);
        UnitTemplate infantry = set.byId(TemplateSet.INFANTRY);
        UnitTemplate worker = set.byId(TemplateSet.WORKER);

        assertThat(walker).isNotNull();
        assertThat(walker.netIndex()).as("ids sort debug_walker first").isZero();
        assertThat(walker.walkSpeed()).isEqualTo(0.25);
        assertThat(walker.bodyType()).isEqualTo("strategos:unit_humanoid");
        assertThat(walker.width()).isEqualTo(0.6f);
        assertThat(walker.height()).isEqualTo(1.8f);
        assertThat(walker.classes()).containsExactly("Unit");
        assertThat(infantry).isNotNull();
        assertThat(infantry.netIndex()).isEqualTo(1);
        assertThat(infantry.walkSpeed()).as("3/16, exact in binary").isEqualTo(0.1875);
        assertThat(infantry.classes()).containsExactly("Infantry", "Organic", "Spearman", "Unit");
        assertThat(set.byIndex(0)).isSameAs(walker);
        assertThat(worker).isNotNull();
        assertThat(worker.netIndex())
                .as("ids sort the worker after the infantry: M2's indices stay")
                .isEqualTo(2);
        assertThat(worker.classes()).containsExactly("Builder", "Gatherer", "Organic", "Unit", "Worker");
        assertThat(set.all()).hasSize(43);
        assertThat(set.all().subList(0, 3)).containsExactly(walker, infantry, worker);
        assertThat(set.all().subList(3, 7))
                .as("the buildings, appended after M2's pinned units, in id order")
                .extracting(t -> t.id().value())
                .containsExactly(
                        "strategos:building/barracks",
                        "strategos:building/civic_centre",
                        "strategos:building/field",
                        "strategos:building/house");
        assertThat(set.all().subList(3, 7)).allMatch(UnitTemplate::isBuilding);
        assertThat(set.blueprint(4)).isEqualTo(PlaceholderBlueprints.civicCentre());
        assertThat(set.blueprint(0)).isNull();
        assertThat(set.byId(new TemplateId("strategos:unit/nobody"))).isNull();
        assertThat(set.tokens().all())
                .contains("Builder", "Gatherer", "Infantry", "Organic", "Spearman", "Unit", "Worker")
                .contains("Barracks", "CivicCentre", "Field", "House", "Structure");
        assertThat(set.valuePaths().byPath("UnitMotion/walkSpeed")).isNotNull();
    }

    @Test
    void theVersionIsTheShaOfTheCanonicalJson() {
        TemplateSet set = TemplateSet.builtin();
        assertThat(set.version()).as("pins the canonical form").isEqualTo(BUILTIN_VERSION);
        assertThat(set.hash()).isEqualTo(Long.parseUnsignedLong(BUILTIN_VERSION.substring(0, 16), 16));
    }

    @Test
    void theBuiltinTemplatesWithoutTechsHaveTheVersionTheyHadBeforeTech01() {
        assertThat(BuiltinTemplates.compile(false).version())
                .as("no sample tech and no Researcher: the pin of 064ac8a^, no $techs key")
                .isEqualTo(BUILTIN_VERSION_BEFORE_TECH_01);
        assertThat(BuiltinTemplates.compile(false).techs()).isEmpty();
    }

    @Test
    void theBuiltinSetCarriesTheSampleTechAndTheStorehouseResearchesIt() {
        TemplateSet set = TemplateSet.builtin();
        TechDef tech = set.tech(new TechId("strategos:gather_wood_1"));

        assertThat(tech).isNotNull();
        assertThat(set.techs())
                .extracting(t -> t.id().value())
                .containsExactly(
                        "strategos:gather_wood_1",
                        "strategos:phase_town",
                        "strategos:phase_village",
                        "strategos:carry_1", // M6 T18's, appended to the pinned indices
                        "strategos:chainmail",
                        "strategos:gather_farm_1",
                        "strategos:gather_iron_1",
                        "strategos:gather_stone_1",
                        "strategos:iron_weapons",
                        "strategos:phase_city", // M10 T15's, appended
                        "strategos:gather_wood_2",
                        "strategos:gather_wood_3",
                        "strategos:gather_farm_2",
                        "strategos:gather_farm_3",
                        "strategos:gather_stone_2",
                        "strategos:gather_stone_3",
                        "strategos:gather_iron_2",
                        "strategos:gather_iron_3",
                        "strategos:carry_2",
                        "strategos:carry_3",
                        "strategos:diamond_weapons",
                        "strategos:netherite_weapons",
                        "strategos:iron_armour",
                        "strategos:diamond_armour",
                        "strategos:masonry_1",
                        "strategos:masonry_2",
                        "strategos:arrow_slits",
                        "strategos:carpentry",
                        "strategos:guild_lumber",
                        "strategos:guild_mining",
                        "strategos:phalanx",
                        "strategos:skirmish_drill", // M10 T16's, appended
                        "strategos:cartography"); // M14 T19's, appended
        assertThat(set.techByIndex(0)).isSameAs(tech);
        assertThat(tech.cost()).isEqualTo(java.util.Map.of("food", 100.0, "wood", 50.0));
        assertThat(tech.ticks()).isEqualTo(600);
        JsonObject storehouse = set.flattened(new TemplateId("strategos:building/storehouse"));
        assertThat(storehouse.getAsJsonObject("Researcher").get("techs").getAsString())
                .isEqualTo("strategos:gather_wood_1 strategos:gather_stone_1 strategos:gather_iron_1 strategos:carry_1"
                        + " strategos:guild_lumber strategos:guild_mining");
        double rate = set.value(
                set.byId(TemplateSet.WORKER).netIndex(),
                set.valuePaths().byPath("ResourceGatherer/rates/wood/tree").id());
        assertThat(rate).as("the path the tech's effect names exists").isEqualTo(0.6);
    }

    @Test
    void techsChangeTheShaOnlyWhenThereAreAny() {
        UnitTemplate walker = TemplateSet.builtin().byIndex(0);
        TemplateSet plain = new TemplateSet(List.of(walker));
        assertThat(TemplateCompiler.compile(List.of()).set().version())
                .as("no techs, no $techs key: the same version as a set from code with no templates")
                .isEqualTo(new TemplateSet(List.of()).version());
        assertThat(plain.techs()).isEmpty();
        TemplateSet one = oneTech("{\"icon\":\"i\",\"time\":5}");
        TemplateSet other = oneTech("{\"icon\":\"i\",\"time\":6}");
        assertThat(one.version()).isNotEqualTo(TemplateSet.builtin().version());
        assertThat(one.version()).isNotEqualTo(other.version());
        assertThat(oneTech("{\"icon\":\"i\",\"time\":5}").version()).isEqualTo(one.version());
        assertThat(TemplateSet.builtin().version())
                .as("the builtin set has the sample tech")
                .isNotEqualTo(BUILTIN_VERSION_BEFORE_TECH_01);
    }

    private static TemplateSet oneTech(String json) {
        TemplateSet builtin = TemplateSet.builtin();
        List<TemplateCompiler.Flat> flats = new java.util.ArrayList<>();
        for (UnitTemplate t : builtin.all()) {
            flats.add(new TemplateCompiler.Flat(t.id(), t.netIndex(), builtin.flattened(t.id())));
        }
        return TemplateCompiler.fromFlattened(
                        flats,
                        List.of(new TemplateCompiler.TechFlat(
                                new TechId("t:axes"),
                                0,
                                JsonParser.parseString(json).getAsJsonObject())))
                .set();
    }

    @Test
    void everyFieldChangesTheHash() {
        long base = set(new UnitTemplate(TemplateSet.DEBUG_WALKER, 0, "strategos:unit_humanoid", 0.25, 0.6f, 1.8f))
                .hash();
        assertThat(set(new UnitTemplate(TemplateSet.DEBUG_WALKER, 0, "strategos:unit_humanoid", 0.25, 0.6f, 1.8f))
                        .hash())
                .as("equal content, equal hash")
                .isEqualTo(base);
        assertThat(set(new UnitTemplate(
                                new TemplateId("strategos:unit/other"), 0, "strategos:unit_humanoid", 0.25, 0.6f, 1.8f))
                        .hash())
                .isNotEqualTo(base);
        assertThat(set(new UnitTemplate(TemplateSet.DEBUG_WALKER, 0, "strategos:unit_mount", 0.25, 0.6f, 1.8f))
                        .hash())
                .isNotEqualTo(base);
        assertThat(set(new UnitTemplate(TemplateSet.DEBUG_WALKER, 0, "strategos:unit_humanoid", 0.3, 0.6f, 1.8f))
                        .hash())
                .isNotEqualTo(base);
        assertThat(set(new UnitTemplate(TemplateSet.DEBUG_WALKER, 0, "strategos:unit_humanoid", 0.25, 0.7f, 1.8f))
                        .hash())
                .isNotEqualTo(base);
        assertThat(set(new UnitTemplate(TemplateSet.DEBUG_WALKER, 0, "strategos:unit_humanoid", 0.25, 0.6f, 1.9f))
                        .hash())
                .isNotEqualTo(base);
    }

    @Test
    void rejectsAnInconsistentSet() {
        UnitTemplate walker = TemplateSet.builtin().byIndex(0);
        UnitTemplate infantry = TemplateSet.builtin().byIndex(1);
        assertThatThrownBy(() -> new TemplateSet(List.of(infantry, walker)))
                .as("net indices out of order")
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> set(new UnitTemplate(walker.id(), -1, walker.bodyType(), 0.25, 0.6f, 1.8f)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(
                        () -> new TemplateSet(List.of(walker, new UnitTemplate(walker.id(), 1, "b", 0.25, 0.6f, 1.8f))))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> set(new UnitTemplate(walker.id(), 0, walker.bodyType(), 0, 0.6f, 1.8f)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> TemplateSet.builtin().byIndex(43)).isInstanceOf(IllegalArgumentException.class);
    }

    // M5 combat content (horseman, barracks roster, town bell) without $techs / Researcher - pin after M5+M6 merge;
    // M9 T2: the buildings' TerritoryInfluence (TERR-01); M9 T5: Placement/territory (TERR-02); M9 T10: the garrison's
    // heal and ejectBelow, the houses' and the tower's holders (BLD-10); M9 T7: Capturable and Capture (CMB-10).
    // M9 T11, T13: unchanged (the sentry tower, the palisade and its gate are in the tech set only, BLD-12, BLD-13).
    // UNIT-08 T23: the transport and the warship appended, trained at the dock.
    private static final String BUILTIN_VERSION_BEFORE_TECH_01 =
            "426ba9a4b4049c6504b4f0d3de7770ecbfb5734b6b4b26faa976cc70eaf1b8b7";

    // M4: the farmstead's reach (ECO-17); M5: the town bell block in the civic centre's blueprint (BLD-16), on the
    // horseman's set (UNIT-06, UNIT-07); the barracks trains the roster, spearman, archer and horseman (AI-03); M6
    // T2.1: the storehouse's Researcher and the tech gather_wood_1 (TECH-01); M6 T3: the phases, the class Village, the
    // civic centre's Researcher; M6 T20: the defence tower (BLD-17) and its blueprint; M6
    // T19: the worker's build list, Town's additions to it, the arsenal and the ram (CMB-09); M6 T23: Town costs 600
    // wood, not 500 (QA-12's tuning); M9 T2: the buildings' TerritoryInfluence (TERR-01); M9 T5: Placement/territory
    // and Town's second centre (TERR-02); M9 T10: the garrison's heal and ejectBelow, the houses' and the tower's
    // holders (BLD-10); M9 T7: Capturable and Capture, Town's garrison regeneration (CMB-10); M9 T11: the sentry tower,
    // its blueprint, its place on the Village worker's list and its Upgrade (BLD-12); M9 T13: the palisade and its
    // gate, the worker's list (BLD-13). Rebaselined after merging M5 combat content into BuiltinTemplates.
    // CMB-15 T5: the catapult's Body/model is "catapult" (its own renderer), not the ram's.
    // BLD-14 T6: the stone wall, its gate and its tower appended (Wall/tower, Wall/towerTemplate, Wall/gateLayers,
    // Wall/gateBlock), the three on Town's builder list.
    // ECO-11 appends the iron cache; excluding that one template reproduces the previous 27-template SHA.
    // BLD-14 T7 review fix: stone_wall_gate Wall/gateLayers 4 -> 3 (lintel over the gate).
    // MATCH-10 T11: the wonder appended and added to City's builder list.
    // ECO-12 T15: the corral appended and on the Village worker's list, sheep and pig priced, the rider's meat rate.
    // ECO-13 T16: the market appended, in the Town phase's build list after the temple.
    // ECO-13 T17: the trader appended, trained at the market.
    // MATCH-11 T19: the cartography tech appended, researched at the market.
    // UNIT-08 T22: the dock and the fishing boat appended, the dock on the Village worker's list after the corral.
    private static final String BUILTIN_VERSION = "43f88b67c6f86f0dc261adc02057fe6f9a3a0434b0465754ab980de13a09237d";

    private static TemplateSet set(UnitTemplate template) {
        return new TemplateSet(List.of(template));
    }
}
