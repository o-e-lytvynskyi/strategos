package dev.strategos.core.content;

import static dev.strategos.core.content.CivTestSupport.MINIMAL;
import static dev.strategos.core.content.CivTestSupport.civ;
import static dev.strategos.core.content.CivTestSupport.compile;
import static dev.strategos.core.content.CivTestSupport.obj;
import static dev.strategos.core.content.CivTestSupport.problems;
import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.shared.CivId;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** T26: a civilisation's {@code art} (palette, skins, banner) decodes with defaults, refuses unknown ids and is read. */
class CivArtTest {
    private static final CivId ID = new CivId("t:tribe");

    private static CivDef decode(String json, List<TemplateProblem> problems) {
        return CivDef.fromJson(ID, obj(json), "data/t/strategos/civs/tribe.json", problems);
    }

    @Test
    void aFileWithoutArtGetsThePlainDefault() {
        List<TemplateProblem> problems = new ArrayList<>();
        CivDef def = decode(MINIMAL, problems);

        assertThat(problems).isEmpty();
        assertThat(def.art()).isEqualTo(CivDef.Art.PLAIN);
        assertThat(def.art().palette()).isEqualTo(CivilisationArt.PLACEHOLDER);
        assertThat(def.art().skins()).isEqualTo(CivilisationArt.defaultSkins());
        assertThat(def.art().banner()).isEmpty();
        assertThat(def.toJson().has("art"))
                .as("the plain default is not written: older sets keep their hash")
                .isFalse();
    }

    @Test
    void anArtDecodesEveryKeyAndKeepsTheOthersDefault() {
        List<TemplateProblem> problems = new ArrayList<>();
        CivDef def = decode("""
                {"roles":{"house":"strategos:building/house"},
                 "art":{"palette":"strategos:roman","skins":["t:units/tribe"],"banner":"t:stripes"}}
                """, problems);

        assertThat(problems).isEmpty();
        assertThat(def.art()).isEqualTo(new CivDef.Art(CivilisationArt.ROMAN, List.of("t:units/tribe"), "t:stripes"));

        CivDef onlyPalette = decode("""
                {"roles":{"house":"strategos:building/house"},"art":{"palette":"strategos:roman"}}
                """, problems);
        assertThat(onlyPalette.art()).isEqualTo(CivDef.Art.ROMAN);
        assertThat(problems).isEmpty();
    }

    @Test
    void anArtRoundTripsThroughItsCanonicalJson() {
        CivDef def = decode("""
                {"roles":{"house":"strategos:building/house"},"art":{"palette":"strategos:roman","banner":"t:stripes"}}
                """, new ArrayList<>());

        List<TemplateProblem> problems = new ArrayList<>();
        CivDef again = CivDef.fromJson(ID, def.toJson(), "again.json", problems);

        assertThat(problems).isEmpty();
        assertThat(again).isEqualTo(def);
        assertThat(again.toJson()).isEqualTo(def.toJson());
    }

    @Test
    void unknownArtIdsAndMalformedKeysAreRefused() {
        assertThat(problems("{\"roles\":{\"house\":\"strategos:building/house\"},\"art\":{\"palette\":\"t:gothic\"}}"))
                .anySatisfy(p -> {
                    assertThat(p.pointer()).isEqualTo("/art/palette");
                    assertThat(p.message()).contains("unknown art").contains("strategos:roman");
                });
        assertThat(problems("{\"roles\":{\"house\":\"strategos:building/house\"},\"art\":{\"colour\":\"red\"}}"))
                .anySatisfy(p -> assertThat(p.pointer()).startsWith("/art"));
        assertThat(problems("{\"roles\":{\"house\":\"strategos:building/house\"},\"art\":\"strategos:roman\"}"))
                .anySatisfy(p -> assertThat(p.pointer()).isEqualTo("/art"));
        assertThat(problems("{\"roles\":{\"house\":\"strategos:building/house\"},\"art\":{\"skins\":[\"Bad Skin\"]}}"))
                .anySatisfy(p -> assertThat(p.pointer()).isEqualTo("/art/skins/0"));
        assertThat(problems("{\"roles\":{\"house\":\"strategos:building/house\"},\"art\":{\"banner\":3}}"))
                .anySatisfy(p -> assertThat(p.pointer()).isEqualTo("/art/banner"));
    }

    @Test
    void theDefaultCivilisationIsRomanAndTheSetKeepsItsHash() {
        TemplateSet builtin = TemplateSet.builtin();

        assertThat(builtin.civ(CivId.DEFAULT).art()).isEqualTo(CivDef.Art.ROMAN);
        assertThat(builtin.civs()).hasSize(1);
        assertThat(builtin.version()).as("the implied default adds no $civs").doesNotContain("civs");
    }

    @Test
    void aCompiledCivilisationCarriesItsArt() {
        var result = compile(civ(
                "t:tribe",
                "{\"roles\":{\"house\":\"strategos:building/house\"}," + "\"art\":{\"palette\":\"strategos:roman\"}}"));

        assertThat(result.problems()).isEmpty();
        assertThat(result.set().civ(ID).art().palette()).isEqualTo(CivilisationArt.ROMAN);
    }

    @Test
    void theMaterialAndTheUnitLookFollowTheArt() {
        assertThat(CivilisationArt.material(CivDef.Art.ROMAN, PlaceholderBlueprints.TOWER, "minecraft:stone_bricks"))
                .isEqualTo("minecraft:cut_sandstone");
        assertThat(CivilisationArt.material(CivDef.Art.PLAIN, PlaceholderBlueprints.TOWER, "minecraft:stone_bricks"))
                .isEqualTo("minecraft:stone_bricks");
        assertThat(CivilisationArt.romanLook(CivDef.Art.ROMAN.palette())).isTrue();
        assertThat(CivilisationArt.romanLook(CivDef.Art.PLAIN.palette())).isFalse();
        assertThat(CivilisationArt.isKnown("t:gothic")).isFalse();
        assertThat(CivilisationArt.palettes()).containsExactly(CivilisationArt.PLACEHOLDER, CivilisationArt.ROMAN);
    }
}
