package dev.strategos.core.sim.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

/**
 * AI-12 (M11 T11), L0: the script's {@code plans} block is data with defaults and range errors that name the field, and
 * the levels resolve it: every level finishes a won match, only Normal and up counter, and Easy plays no rush or raid.
 */
class StrategyScriptPlansTest {
    private static final String SKIRMISH = HeadlessMatch.read("ai/skirmish.json");

    private static String script(String plans) {
        return "{\"maxWorkers\":0,\"ratio\":{},\"build\":[],\"attack\":{\"first\":1,\"every\":1},\"plans\":" + plans
                + "}";
    }

    @Test
    void aScriptWithNoBlockPlaysTheWaveAlone() {
        StrategyScript s = StrategyScript.parse(script("{}"));
        assertThat(s.plans()).isEqualTo(StrategyScript.Plans.NONE);
        assertThat(s.plans().raids()).isFalse();
        assertThat(s.plans().rush().on()).isFalse();
        assertThat(s.plans().allIn().ahead()).isZero();
        assertThat(s.plans().counter()).isZero();
    }

    @Test
    void theNumbersAreTheScriptsAndTheDefaultsAreTheDocumentedOnes() {
        StrategyScript.Plans p = StrategyScript.parse(script("{\"rush\":{},\"raid\":{},\"allIn\":{\"ahead\":2}}"))
                .plans();
        assertThat(p.rush().on()).isTrue();
        assertThat(p.rush().retreat()).isEqualTo(0.5);
        assertThat(p.raids()).isTrue();
        assertThat(p.raid().announce()).as("a raid's 15 s telegraph").isEqualTo(15);
        assertThat(p.raid().retreat()).as("its early retreat").isEqualTo(0.8);
        assertThat(p.raid().min()).isEqualTo(4);
        assertThat(p.raid().max()).isEqualTo(8);
        assertThat(p.allIn().guard()).as("a home guard of four").isEqualTo(4);
    }

    @Test
    void aNumberOutOfRangeIsRefusedWithItsFieldNamed() {
        for (String[] bad : new String[][] {
            {"{\"raid\":{\"max\":99}}", "raid.max is 0 to 32, not 99"},
            {"{\"raid\":{\"announce\":5}}", "raid.announce is 15 to 600, not 5"},
            {"{\"raid\":{\"retreat\":1.5}}", "raid.retreat is 0 to 1"},
            {"{\"rush\":{\"retreat\":-1}}", "rush.retreat is 0 to 1"},
            {"{\"warn\":700}", "warn is 0 to 600, not 700"},
            {"{\"raid\":{\"min\":9,\"max\":3}}", "raid.min 9 is above raid.max 3"},
            {"{\"allIn\":{\"ahead\":0.5}}", "allIn.ahead is 0 (off) or 1 to 10"},
            {"{\"allIn\":{\"ahead\":2,\"guard\":99}}", "allIn.guard is 0 to 32"},
            {"{\"counter\":2}", "counter is 0 to 1"}
        }) {
            assertThatThrownBy(() -> StrategyScript.parse(script(bad[0])))
                    .as(bad[0])
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining(bad[1]);
        }
    }

    @Test
    void everyLevelFinishesAndOnlyEasyLosesTheRushAndTheRaid() {
        com.google.gson.JsonObject file =
                com.google.gson.JsonParser.parseString(SKIRMISH).getAsJsonObject();
        file.getAsJsonObject("levels").getAsJsonObject("easy").addProperty("tactics", false); // T17 turned it on
        StrategyScript easy = StrategyScript.parse(Levels.resolve(file.toString(), "easy"));
        assertThat(easy.battle().finish())
                .as("row 8: tactics off still mops up")
                .isTrue();
        assertThat(easy.battle().fights()).as("but no focus, stance or retreat").isFalse();
        assertThat(easy.battle().replan()).isZero();
        assertThat(easy.depth().techs().order()).as("the late game is tactics").isEmpty();
        assertThat(easy.plans().rush().on()).isFalse();
        assertThat(easy.plans().raids()).isFalse();
        assertThat(easy.plans().allIn().ahead()).as("easy plays the all-in").isPositive();
        for (String level : new String[] {"normal", "hard"}) {
            StrategyScript s = StrategyScript.parse(Levels.resolve(SKIRMISH, level));
            assertThat(s.battle().finish()).as(level).isTrue();
            assertThat(s.battle().fights()).as(level).isTrue();
            assertThat(s.plans().rush().on())
                    .as(
                            level
                                    + ": the rush is off in the shipped script (R0); an opening or personality may switch it on")
                    .isFalse();
            assertThat(s.plans().warn())
                    .as(level + " tells a raid 30 s ahead only from Hard up")
                    .isEqualTo(level.equals("hard") ? 0 : 30);
            assertThat(s.plans().raids()).as(level).isTrue();
            assertThat(s.plans().allIn().ahead()).as(level).isPositive();
        }
    }
}
