package dev.strategos.core.sim;

import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import dev.strategos.core.content.Scenario;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.Command;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.Victory;
import dev.strategos.core.sim.ai.AiBudget;
import dev.strategos.core.sim.ai.AiView;
import dev.strategos.core.sim.ai.ComputerPlayer;
import dev.strategos.core.sim.ai.Levels;
import dev.strategos.core.sim.ai.board.AiState;
import dev.strategos.core.sim.command.ScenarioSetup;
import dev.strategos.core.testkit.FirstSkirmish;
import dev.strategos.core.testkit.SimHarness;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Level;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;

/**
 * PERF-11 (M11 T7): one think of a computer player on a fixed mid-match state: a seeded fogged Normal mirror on the
 * first skirmish map, played to minute 15 (seed 7). Each invocation restores the player's memory and planner state
 * from what they were at that tick, so every think starts from the same place, and builds the view as the AI system
 * does; the commands go nowhere. The match itself is never stepped in the timed part.
 */
@Fork(2)
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
public class AiThinkBench {
    private static final Path DATA = Path.of("../mod/src/main/resources/data/strategos/strategos");
    private static final long SEED = 7;
    private static final long MINUTE_15 = 15 * 1_200;

    private MatchState state;
    private MatchQueries queries;
    private ComputerPlayer player;
    private List<Long> memory;
    private AiState.Saved planner;
    private int commands;

    @Setup(Level.Trial)
    public void setUp() {
        String script = Levels.resolve(read("ai/skirmish.json"), "normal", "");
        Scenario scenario = Scenario.CODEC
                .parse(JsonOps.INSTANCE, JsonParser.parseString(read("scenarios/first_skirmish.json")))
                .getOrThrow();
        FirstSkirmish ground = FirstSkirmish.generate();
        SimHarness h = SimHarness.builder()
                .templates(TemplateSet.builtin())
                .size(FirstSkirmish.SIZE, FirstSkirmish.SIZE)
                .yBand(0, FirstSkirmish.HEIGHT, 16)
                .seed(SEED)
                .rules(MatchRules.DEFAULTS.withPlay(new PlayRules(Victory.CONQUEST, false, false, false)))
                .starts(ground.startSlots())
                .build();
        h.publishAll(ground.voxels());
        h.step();
        List<Scenario.Slot> computers = new ArrayList<>();
        for (Scenario.Slot slot : scenario.slots()) {
            computers.add(new Scenario.Slot(ScenarioSetup.AI + "first_loop", slot.resources(), slot.entities()));
        }
        Scenario played = new Scenario(scenario.map(), scenario.victory(), computers);
        for (Command c : ScenarioSetup.commands(
                played, ground.startSlots(), TemplateSet.builtin(), p -> script, List.of(), r -> r)) {
            h.submit(PlayerSlot.ADMIN, c);
        }
        while (h.tick() < MINUTE_15) {
            h.step();
        }
        state = ((MatchCoreImpl) h.core()).state();
        queries = h.core().queries();
        player = state.aiSlots().get(0);
        if (player == null || state.outcome().ended()) {
            throw new IllegalStateException("no computer player to think at minute 15");
        }
        memory = player.memory().save();
        planner = player.state().save();
    }

    private static String read(String file) {
        if (file.equals("ai/skirmish.json")) {
            return dev.strategos.core.testkit.AiProfileFiles.script(DATA, "skirmish");
        }
        try {
            return Files.readString(DATA.resolve(file));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** One think of faction 0 at its own state: the commands it sends, so none of it is dead code. */
    @Benchmark
    public int think() {
        player.memory().restore(memory);
        player.state().restore(planner);
        AiBudget budget = new AiBudget(AiBudget.CAP);
        commands = 0;
        player.think(
                new AiView(
                        queries,
                        0,
                        budget,
                        (ally, wave) -> 0,
                        state.buildingMemories().get(new FactionSlot(0)),
                        player.topDifficulty(),
                        player.scoutedStartsMask()),
                budget,
                command -> commands++);
        return commands + budget.spent();
    }
}
