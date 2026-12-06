package dev.strategos.core.sim.ai;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.diag.AiTimers;
import dev.strategos.core.sim.KernelAccess;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * M11 §2.4 (AI-10, PERF-11): a think runs over {@code slices} consecutive ticks, each a fixed contiguous run of the
 * modules, and the computers' slices keep to ticks of their own. Read from the AI timers of two seeded matches on the
 * first skirmish map: before the first blow, so no player is woken early.
 */
final class AiSlicesTest {
    private static final long TICKS = 260;
    private static final String SKIRMISH = HeadlessMatch.read("ai/skirmish.json");

    private static List<AiTimers.Think> thinks(String script, long seed) {
        List<AiTimers.Think> out = new ArrayList<>();
        HeadlessMatch.run(
                HeadlessMatch.Ground.firstSkirmish(),
                DifficultyTest.firstSkirmish(),
                seed,
                TICKS,
                List.of(script, script),
                (h, tick) -> {
                    if (tick.tick() == TICKS) {
                        out.addAll(KernelAccess.state(h.core())
                                .scratch()
                                .aiTimers()
                                .stats()
                                .recent());
                    }
                },
                false,
                HeadlessMatch.FOGGED);
        return out;
    }

    private static String withSlices(int slices) {
        com.google.gson.JsonObject root =
                com.google.gson.JsonParser.parseString(SKIRMISH).getAsJsonObject();
        root.getAsJsonObject("levels").getAsJsonObject("normal").addProperty("slices", slices);
        return Levels.resolve(root.toString(), "normal");
    }

    private static List<String> modules(AiTimers.Think t) {
        return t.modules().stream().map(AiTimers.ModuleRun::module).toList();
    }

    @Test
    void aTwoSliceThinkRunsTheFirstThreeModulesThenTheRestOnTheNextTick() {
        List<AiTimers.Think> thinks = thinks(withSlices(2), 3);
        Map<Integer, Map<Long, List<String>>> byFaction = new TreeMap<>();
        for (AiTimers.Think t : thinks) {
            byFaction.computeIfAbsent(t.faction(), f -> new TreeMap<>()).put(t.tick(), modules(t));
        }
        assertThat(byFaction).hasSize(2);
        byFaction.forEach((faction, byTick) -> {
            assertThat(byTick).as("faction " + faction + " thought").isNotEmpty();
            long tick = byTick.keySet().iterator().next();
            assertThat(byTick.get(tick))
                    .as("the first slice: defence, scout, bases")
                    .containsExactly("DefenceManager", "ScoutManager", "BaseManager");
            assertThat(byTick.get(tick + 1))
                    .as("the second slice, the next tick")
                    .startsWith("ProductionManager")
                    .endsWith("RebuildManager");
            assertThat(byTick.get(tick + 2)).as("and no third").isNull();
            assertThat(byTick.get(tick + 20)).as("the next think, a period on").isNotNull();
        });
    }

    @Tag("slow") // a whole match: verifySlow (core-test-budget, the owner 2026-12-06)
    @Test
    void theTwoComputersSlicesNeverShareATick() {
        for (int slices = 1; slices <= Levels.MAX_SLICES; slices++) {
            List<AiTimers.Think> thinks = thinks(withSlices(slices), 5);
            Map<Long, Integer> factionAt = new TreeMap<>();
            for (AiTimers.Think t : thinks) {
                Integer other = factionAt.put(t.tick(), t.faction());
                assertThat(other).as(slices + " slices, tick " + t.tick()).isIn((Integer) null, t.faction());
            }
            long perPlayer = thinks.stream()
                    .filter(t -> t.faction() == thinks.get(0).faction())
                    .count();
            assertThat(perPlayer)
                    .as(slices + " slices: a slice a tick of its turn, 13 periods in " + TICKS + " ticks")
                    .isBetween(12L * slices, 14L * slices);
        }
    }

    @Test
    void aSliceSpendsAShareOfTheCapNotTheWholeOfIt() {
        for (AiTimers.Think t : thinks(withSlices(4), 7)) {
            assertThat(t.units()).isLessThanOrEqualTo(AiBudget.CAP / 4);
        }
    }

    @Test
    void periodsTooShortForTheFactionsDropTheSlicesToFit() {
        ComputerPlayer p = new ComputerPlayer(0, "t", withSlices(4));
        assertThat(p.slices(2)).isEqualTo(4);
        assertThat(p.slices(5)).as("20 ticks over 5 factions").isEqualTo(4);
        assertThat(p.slices(8)).as("20 ticks over 8 factions").isEqualTo(2);
        assertThat(p.slices(32)).isEqualTo(1);
    }
}
