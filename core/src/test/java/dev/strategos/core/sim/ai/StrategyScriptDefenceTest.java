package dev.strategos.core.sim.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

/** M11 T12 (AI-13): the script's {@code defence} block: defaults when absent, parsed when given, refused when it makes no sense. */
class StrategyScriptDefenceTest {
    private static String script(String defence) {
        return "{\"maxWorkers\":0,\"ratio\":{},\"build\":[],\"soldierQueue\":0,\"attack\":{\"first\":1,\"every\":1,"
                + "\"min\":1,\"muster\":24,\"announce\":30},\"sites\":[]" + defence + "}";
    }

    @Test
    void withoutTheBlockTheDefaultsPlay() {
        StrategyScript.Defence d = StrategyScript.parse(script("")).defence();
        assertThat(d).isEqualTo(StrategyScript.Defence.DEFAULT);
        assertThat(d.ratio()).isEqualTo(2.0);
        assertThat(d.allyRatio()).isEqualTo(1.4);
        assertThat(d.raidSoldiers()).isEqualTo(4);
        assertThat(d.counter()).isEqualTo(1.5);
    }

    @Test
    void theBlockIsReadFieldByFieldAndTheRestKeepTheirDefaults() {
        StrategyScript.Defence d = StrategyScript.parse(script(",\"defence\":{\"ratio\":3,\"raidSoldiers\":6}"))
                .defence();
        assertThat(d).isEqualTo(new StrategyScript.Defence(3.0, 1.4, 6, 1.5));
        assertThat(StrategyScript.parse(script(",\"defence\":{\"counter\":0,\"raidSoldiers\":0}"))
                        .defence())
                .as("zero turns the counter-attack and the raid bell off")
                .isEqualTo(new StrategyScript.Defence(2.0, 1.4, 0, 0.0));
    }

    @Test
    void nonsenseIsRefusedWithAClearMessage() {
        for (String bad : new String[] {
            "\"ratio\":0",
            "\"ratio\":-1",
            "\"allyRatio\":0",
            "\"allyRatio\":-0.5",
            "\"raidSoldiers\":-1",
            "\"counter\":-1"
        }) {
            String field = bad.substring(1, bad.indexOf('"', 1));
            assertThatThrownBy(() -> StrategyScript.parse(script(",\"defence\":{" + bad + "}")))
                    .as(bad)
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("defence." + field);
        }
    }

    @Test
    void theOpenedScriptKeepsTheBlock() {
        StrategyScript s = StrategyScript.parse(script(",\"defence\":{\"ratio\":2.5}"));
        assertThat(s.opened(-1).defence().ratio()).isEqualTo(2.5);
    }

    @Test
    void theShippedSkirmishScriptCarriesTheDefaults() throws Exception {
        String json = HeadlessMatch.read("ai/skirmish.json");
        assertThat(com.google.gson.JsonParser.parseString(json)
                        .getAsJsonObject()
                        .has("defence"))
                .isTrue();
        assertThat(StrategyScript.parse(Levels.resolve(json, "normal")).defence())
                .isEqualTo(StrategyScript.Defence.DEFAULT);
    }
}
