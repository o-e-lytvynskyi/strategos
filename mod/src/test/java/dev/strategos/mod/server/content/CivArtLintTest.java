package dev.strategos.mod.server.content;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.gson.JsonParser;
import dev.strategos.core.content.CivDef;
import dev.strategos.core.content.PlaceholderBlueprints;
import dev.strategos.core.content.RawCiv;
import dev.strategos.core.content.TemplateCompiler;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.content.UnitTemplate;
import dev.strategos.core.shared.CivId;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** T26: the lint reads each civilisation's art: the skins its templates may use and the palette it remaps. */
class CivArtLintTest {
    private static TemplateSet withTribe() {
        TemplateSet builtin = TemplateSet.builtin();
        List<TemplateCompiler.Flat> flats = new ArrayList<>();
        for (UnitTemplate t : builtin.all()) {
            flats.add(new TemplateCompiler.Flat(t.id(), t.netIndex(), builtin.flattened(t.id())));
        }
        List<TemplateCompiler.TechFlat> techs =
                builtin.techs().stream().map(TemplateCompiler.TechFlat::of).toList();
        RawCiv tribe = new RawCiv(
                new CivId("t:tribe"),
                "data/t/strategos/civs/tribe.json",
                JsonParser.parseString("{\"roles\":{\"house\":\"strategos:building/house\"},"
                                + "\"art\":{\"skins\":[\"t:units/tribe\"]}}")
                        .getAsJsonObject());
        RawCiv base = new RawCiv(
                CivId.DEFAULT,
                "data/strategos/strategos/civs/default.json",
                JsonParser.parseString("{\"roles\":{\"house\":\"strategos:building/house\"},"
                                + "\"art\":{\"palette\":\"strategos:roman\"}}")
                        .getAsJsonObject());
        var result = TemplateCompiler.fromFlattened(flats, techs, List.of(base, tribe));
        assertThat(result.problems()).isEmpty();
        return result.set();
    }

    @Test
    void theSkinsAreTheCivilisationsArtsAndNone() {
        assertThat(TemplateLint.skins())
                .containsExactly(
                        "", "strategos:units/debug_walker", "strategos:units/infantry", "strategos:units/worker");
        assertThat(TemplateLint.skins(TemplateSet.builtin())).isEqualTo(TemplateLint.skins());
        assertThat(TemplateLint.skins(withTribe())).contains("", "t:units/tribe", "strategos:units/worker");
    }

    @Test
    void theBuiltInBlueprintsStayCleanUnderEveryCivilisationsPalette() {
        for (var bp : PlaceholderBlueprints.all()) {
            assertThat(TemplateLint.palette(bp, "bp.json", List.of(CivDef.Art.ROMAN, CivDef.Art.PLAIN)))
                    .as(bp.id())
                    .isEqualTo(TemplateLint.palette(bp, "bp.json"));
        }
    }
}
