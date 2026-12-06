package dev.strategos.core.sim.ai;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.sim.KernelAccess;
import dev.strategos.core.sim.ai.base.BaseRoster;
import dev.strategos.core.sim.ai.board.Treasury;
import dev.strategos.core.sim.ai.board.TreasuryTerms;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * AI-14 in L1 (M11 §2.7, T15): a personality is drawn once a match unless the setup pins it, kept in the player's
 * memory, and scales the numbers the script plays: the neutral one changes none.
 */
class PersonalityTest {
    private static final String SKIRMISH = HeadlessMatch.read("ai/skirmish.json");

    private static StrategyScript played(String level, String opening, String personality) {
        StrategyScript script = StrategyScript.parse(Levels.resolve(SKIRMISH, level, opening, personality));
        return script.opened(script.pinned()).personified(script.active());
    }

    private static StrategyScript opened(String personality) {
        return played("normal", "balanced", personality);
    }

    @Test
    void theBalancedPersonalityPlaysTheScriptAsItIs() {
        StrategyScript base = StrategyScript.parse(Levels.resolve(SKIRMISH, "normal", "balanced", "balanced"));
        StrategyScript scripted = base.opened(base.pinned());
        StrategyScript balanced = scripted.personified(base.active());
        assertThat(balanced.attack()).isEqualTo(scripted.attack());
        assertThat(balanced.plans()).isEqualTo(scripted.plans());
        assertThat(balanced.defence()).isEqualTo(scripted.defence());
        assertThat(balanced.expandFrom()).isEqualTo(scripted.expandFrom());
        assertThat(balanced.personality()).isEqualTo("balanced");
    }

    @Test
    void aggressiveStartsEarlierAndDefensiveAndEconomicLater() {
        StrategyScript balanced = opened("balanced");
        StrategyScript aggressive = opened("aggressive");
        StrategyScript defensive = opened("defensive");
        StrategyScript economic = opened("economic");

        assertThat(aggressive.attack().first()).isLessThan(balanced.attack().first());
        assertThat(aggressive.attack().min())
                .as("a smaller wave is enough")
                .isLessThan(balanced.attack().min());
        assertThat(defensive.attack().first()).isGreaterThan(balanced.attack().first());
        assertThat(economic.attack().first()).isGreaterThan(defensive.attack().first());
        assertThat(aggressive.plans().raid().every())
                .isLessThan(balanced.plans().raid().every());
        assertThat(economic.plans().allIn().stall())
                .isGreaterThan(balanced.plans().allIn().stall());
        assertThat(economic.expandFrom()).as("expands earlier").isLessThan(balanced.expandFrom());
        assertThat(defensive.defence().ratio()).isGreaterThan(balanced.defence().ratio());
        assertThat(defensive.defence().allyRatio())
                .isGreaterThan(balanced.defence().allyRatio());
        assertThat(defensive.plans().counter())
                .as("the counter weight of the composition")
                .isLessThan(1.0);
    }

    @Test
    void theRushIsPlayedOnlyByThoseWhoWeighItAboveOneAndOnlyWhereThereAreSorties() {
        // no shipped personality weighs the rush above 1: an aggressive seat's rush lands before its mirror opponent's
        // Town and keeps it from the phase (DifficultyTest, AiProbeTest), so the aggressive one attacks through a
        // smaller wave and its raids; the rule itself is the lines below and Easy's
        assertThat(opened("aggressive").plans().rush().on()).isFalse();
        assertThat(opened("balanced").plans().rush().on()).isFalse();
        assertThat(opened("defensive").plans().rush().on()).isFalse();
        StrategyScript easy = played("easy", "balanced", "aggressive");
        assertThat(easy.plans().rush().on()).as("Easy has no sorties").isFalse();
    }

    @Test
    void anExpandShareScalesTheWorkersANewBaseIsOwed() {
        BaseRoster.Reach reach = new BaseRoster.Reach(50, 50);
        assertThat(BaseRoster.floor(reach, 20, 2, 1.0)).isEqualTo(BaseRoster.floor(reach, 20, 2));
        assertThat(BaseRoster.floor(reach, 20, 2, 0.9)).isEqualTo(9);
        // a share above 1 would owe the bases more workers than there are (two bases at 1.3 of the even split of 20:
        // 13 + 13), a perpetual starvation (and one below 1 the starvation test, which reads the even split, would
        // flag): the data refuses the first, and every file plays 1.0
        for (String name : List.of("balanced", "aggressive", "economic", "defensive")) {
            assertThat(opened(name).active().expand().share()).as(name).isLessThanOrEqualTo(1.0);
        }
    }

    @Test
    void aPriorityScaleMovesTheNumberAndNeverThePrecedenceOfTheDueItems() {
        int[] base = TreasuryTerms.of(opened("balanced")).priority();
        int[] scaled = TreasuryTerms.of(opened("economic")).priority();
        assertThat(scaled[Treasury.WORKER]).isGreaterThan(base[Treasury.WORKER]);
        assertThat(scaled[Treasury.SOLDIER]).isLessThan(base[Treasury.SOLDIER]);
        assertThat(scaled[Treasury.CENTRE])
                .as("still below the cooldown marker")
                .isLessThan(1_000);
        for (String name : List.of("aggressive", "defensive", "economic")) {
            int[] p = TreasuryTerms.of(opened(name)).priority();
            for (int a = Treasury.DROPSITE; a <= Treasury.TECH; a++) {
                for (int b = Treasury.DROPSITE; b <= Treasury.TECH; b++) {
                    assertThat(Integer.compare(p[a], p[b]))
                            .as(name + ": due categories " + a + " and " + b)
                            .isEqualTo(Integer.compare(base[a], base[b]));
                }
            }
            assertThat(p[Treasury.COOLDOWN]).isEqualTo(1_000);
        }
    }

    @Test
    void aNeutralScriptWithoutPersonalitiesChangesNoPriority() {
        StrategyScript plain = StrategyScript.parse(HeadlessMatch.read("ai/first_loop.json"));
        assertThat(TreasuryTerms.of(plain).priority()).isEqualTo(TreasuryTerms.DEFAULT.priority());
    }

    @Tag("slow") // short matches: verifySlow
    @Test
    void theDrawIsOncePerMatchUnlessPinnedAndKeptInMemory() {
        Set<String> seen = new TreeSet<>();
        for (long seed = 1; seed <= 10; seed++) {
            List<String> drawn = drawnBy(seed, "");
            assertThat(drawn).as("seed " + seed).hasSize(2).doesNotContain("");
            assertThat(drawnBy(seed, "")).as("seed " + seed + " again").isEqualTo(drawn);
            seen.addAll(drawn);
        }
        assertThat(seen).as("ten seeds draw most of the four").hasSizeGreaterThanOrEqualTo(3);
        for (String pinned : List.of("aggressive", "economic")) {
            assertThat(drawnBy(3, pinned)).containsExactly(pinned, pinned);
        }
    }

    @Tag("slow")
    @Test
    void aRestoredPlayerKeepsItsPersonalityAndOpening() {
        List<ComputerPlayer> players = new ArrayList<>();
        HeadlessMatch.run(
                5,
                200,
                Levels.resolve(SKIRMISH, "normal"),
                (h, out) -> {
                    if (h.tick() == 199) {
                        players.add(KernelAccess.state(h.core()).aiSlots().get(0));
                    }
                },
                false);
        ComputerPlayer live = players.get(0);
        assertThat(live.memory().get(Slots.PERSONALITY)).isPositive();
        ComputerPlayer restored = new ComputerPlayer(0, live.profile(), live.script());
        restored.memory().restore(live.memory().save());
        assertThat(restored.personalityName()).isEqualTo(live.personalityName()).isNotEmpty();
        assertThat(restored.opening()).isEqualTo(live.opening());
    }

    @Tag("slow") // a whole match: verifySlow (core-test-budget, the owner 2026-12-06)
    @Test
    void aPinnedOpeningIsPlayedByThePersonalitiesThatWouldDrawIt() {
        for (var expected : List.of(List.of("rush", "aggressive"), List.of("boom", "economic"))) {
            java.util.Map<String, Integer> counts = new java.util.TreeMap<>();
            for (long seed = 1; seed <= 12; seed++) {
                for (String name : drawnBy(seed, expected.get(0), "")) {
                    counts.merge(name, 1, Integer::sum);
                }
            }
            String most = counts.entrySet().stream()
                    .max(java.util.Map.Entry.comparingByValue())
                    .orElseThrow()
                    .getKey();
            assertThat(most)
                    .as("a pinned %s, drawn %s", expected.get(0), counts)
                    .isEqualTo(expected.get(1));
        }
    }

    private static List<String> drawnBy(long seed, String pinned) {
        return drawnBy(seed, "", pinned);
    }

    private static List<String> drawnBy(long seed, String opening, String pinned) {
        List<String> names = new ArrayList<>();
        String script = Levels.resolve(SKIRMISH, "normal", opening, pinned);
        HeadlessMatch.run(
                seed,
                200,
                script,
                (h, out) -> {
                    if (h.tick() == 199) {
                        for (int f = 0; f < 2; f++) {
                            names.add(KernelAccess.state(h.core())
                                    .aiSlots()
                                    .get(f)
                                    .personalityName());
                        }
                    }
                },
                false);
        return names;
    }
}
