package dev.strategos.core.sim.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.strategos.core.protocol.SkirmishSetup;
import dev.strategos.core.protocol.WireCodec;
import dev.strategos.core.protocol.WireException;
import dev.strategos.core.shared.Victory;
import dev.strategos.core.sim.PlayRules;
import dev.strategos.core.sim.ai.AiDisclosure.Entry;
import dev.strategos.core.sim.ai.AiDisclosure.Kind;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * AI-15 in L1 (M11 §2.8, D-19): for every level {@link AiDisclosure} lists exactly its handicaps and bonuses, from the
 * level's own knobs; bonuses appear at the top level only; the fog line follows the rules; the list round-trips on the
 * wire within its bound.
 */
class LadderDisclosureTest {
    private static final String SKIRMISH = HeadlessMatch.read("ai/skirmish.json");
    private static final PlayRules FOG_RULES = new PlayRules(Victory.CONQUEST, false, false, false);
    private static final PlayRules VISION_RULES = new PlayRules(Victory.CONQUEST, false, false, true);

    private static List<Entry> of(String level, PlayRules rules) {
        return AiDisclosure.of(level, Levels.knobs(SKIRMISH, level), "", rules);
    }

    private static List<String> keys(List<Entry> list, Kind kind) {
        return list.stream().filter(e -> e.kind() == kind).map(Entry::what).toList();
    }

    @Test
    void theEnumIsTheLaddersFiveLevels() {
        assertThat(SkirmishSetup.Level.values())
                .extracting(SkirmishSetup.Level::id)
                .containsExactlyElementsOf(Levels.names());
    }

    @Test
    void eachLevelListsExactlyItsHandicapsAndBonuses() {
        assertThat(keys(of("very_easy", FOG_RULES), Kind.HANDICAP))
                .containsExactlyInAnyOrder(
                        "think",
                        "reaction",
                        "commands",
                        "no_expansion",
                        "weaker_battle",
                        "no_counter",
                        "no_all_in",
                        "gather",
                        "train");
        assertThat(keys(of("easy", FOG_RULES), Kind.HANDICAP))
                .containsExactlyInAnyOrder(
                        "think",
                        "reaction",
                        "commands",
                        "late_expansion",
                        "weaker_battle",
                        "no_counter",
                        "gather",
                        "train");
        assertThat(of("normal", FOG_RULES))
                .as("Normal's open grading of the fight is its one line")
                .containsExactly(new Entry(Kind.HANDICAP, "weaker_battle", 0));
        assertThat(of("hard", FOG_RULES))
                .as("Hard has no handicap and no bonus")
                .isEmpty();
        assertThat(of("very_hard", FOG_RULES))
                .containsExactlyInAnyOrder(new Entry(Kind.BONUS, "gather", 3.0), new Entry(Kind.BONUS, "train", 0.35));
        assertThat(of("very_easy", FOG_RULES))
                .contains(new Entry(Kind.HANDICAP, "gather", 0.7), new Entry(Kind.HANDICAP, "train", 1.3));
        assertThat(of("easy", FOG_RULES))
                .contains(
                        new Entry(Kind.HANDICAP, "gather", 0.85),
                        new Entry(Kind.HANDICAP, "train", 1.15),
                        new Entry(Kind.HANDICAP, "late_expansion", 1.5));
    }

    @Test
    void bonusesAppearAtTheTopLevelOnlyAndEveryNumberIsTheScriptsOwn() {
        for (String level : Levels.names()) {
            List<Entry> list = of(level, VISION_RULES);
            assertThat(keys(list, Kind.BONUS).isEmpty())
                    .as(level + " has a bonus line only if it is the top level")
                    .isEqualTo(!level.equals(Levels.TOP));
            StrategyScript.Handicap h = StrategyScript.parse(Levels.resolve(SKIRMISH, level))
                    .level()
                    .handicap();
            assertThat(list.stream()
                            .filter(e -> e.what().equals("gather"))
                            .map(Entry::value)
                            .toList())
                    .as(level + " lists the gathering the script applies")
                    .isEqualTo(h.gather() == 1 ? List.of() : List.of(h.gather()));
            assertThat(list.stream()
                            .filter(e -> e.what().equals("train"))
                            .map(Entry::value)
                            .toList())
                    .as(level + " lists the training the script applies")
                    .isEqualTo(h.train() == 1 ? List.of() : List.of(h.train()));
        }
    }

    @Test
    void theFogLineFollowsTheLevelAndTheRules() {
        for (String level : Levels.names()) {
            assertThat(keys(of(level, FOG_RULES), Kind.FOG))
                    .as(level + " under fog rules")
                    .isEmpty();
            assertThat(keys(of(level, VISION_RULES), Kind.FOG))
                    .as(level + " when the rules allow AI vision")
                    .isEqualTo(level.equals("very_hard") ? List.of("sees_through_fog") : List.of());
        }
    }

    @Test
    void thePersonalityIsNamed() {
        List<Entry> list = AiDisclosure.of("normal", Levels.knobs(SKIRMISH, "normal"), "turtle", FOG_RULES);
        assertThat(list)
                .containsExactly(
                        new Entry(Kind.HANDICAP, "weaker_battle", 0), new Entry(Kind.PERSONALITY, "turtle", 0));
    }

    @Test
    void aListRoundTripsOnTheWireAndAMalformedOneIsAWireException() {
        for (String level : Levels.names()) {
            List<Entry> list = AiDisclosure.of(level, Levels.knobs(SKIRMISH, level), "balanced", VISION_RULES);
            byte[] bytes = WireCodec.encode(AiDisclosure.WIRE, list);
            assertThat(bytes.length).isLessThanOrEqualTo(AiDisclosure.WIRE.maxSize());
            assertThat(WireCodec.decode(AiDisclosure.WIRE, bytes)).isEqualTo(list);
        }
        assertThatThrownBy(() -> WireCodec.decode(AiDisclosure.WIRE, new byte[] {1, 9, 1, 'x', 0, 0, 0, 0, 0, 0, 0, 0}))
                .as("an unknown kind")
                .isInstanceOf(WireException.class);
        assertThatThrownBy(() -> WireCodec.decode(AiDisclosure.WIRE, new byte[] {(byte) 200}))
                .as("too many entries")
                .isInstanceOf(WireException.class);
    }
}
