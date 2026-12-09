package dev.strategos.gametest.suites;

import dev.strategos.core.content.Scenario;
import dev.strategos.core.content.StartSlot;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.Command;
import dev.strategos.core.protocol.RuleChange;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.Victory;
import dev.strategos.core.sim.MatchQueries;
import dev.strategos.core.sim.PlayRules;
import dev.strategos.core.sim.command.ScenarioSetup;
import dev.strategos.core.testkit.Seeds;
import dev.strategos.core.testkit.SoakScene;
import dev.strategos.mod.StrategosServer;
import dev.strategos.mod.server.area.AreaRecord;
import dev.strategos.mod.server.match.MatchOptions;
import dev.strategos.mod.server.match.MatchRuntime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import net.minecraft.gametest.framework.GameTestHelper;

/**
 * PERF-13's scene (M13 §2.10): two computers at {@code normal} on a claimed 512 x 512 area of natural terrain, no human
 * commander, the scene sending nothing after the first tick. Its two survival walkers and the chunk counters are the
 * {@link OpenWorldProbe}'s.
 */
final class OpenWorldScene implements SoakScene {
    /** The soak's length: 15 game minutes at 20 ticks a second. */
    static final int SOAK_TICKS = 18_000;

    /** The cap variant's length: five game minutes. */
    static final int CAP_TICKS = 6_000;

    /** The cap variant's {@code residentPages}. */
    static final int CAP = 256;

    /** The two computer seats. */
    static final int FACTIONS = 2;

    /**
     * What the computers hold at their fullest, for the per-unit figures (reported, not gated): they grow by
     * themselves from the start kit, so this is an estimate of a 15-minute Normal game.
     */
    private static final int UNITS_ESTIMATE = 100;

    /** The AI plays on the explored map, as T15's foundation test does: its fog is not what this scene measures. */
    private static final PlayRules PLAY = new PlayRules(Victory.NONE, true, true, false);

    /**
     * {@code scenario} with both slots on {@code ai:skirmish}, {@code script} the strategy at {@code normal}, the slots'
     * {@code starts} on the area, a {@code cap} of resident pages (0 keeps the default) and the {@code probe}.
     */
    record Config(
            String name,
            int areaId,
            int cap,
            Scenario scenario,
            String script,
            List<StartSlot> starts,
            OpenWorldProbe probe)
            implements SoakScene.Spec {
        Config {
            if (scenario.slots().size() != FACTIONS || starts.size() < FACTIONS) {
                throw new IllegalArgumentException("the scene needs " + FACTIONS + " slots and starts");
            }
            starts = List.copyOf(starts);
        }

        @Override
        public int units() {
            return UNITS_ESTIMATE;
        }

        @Override
        public int unitsAtStart() {
            return 0;
        }

        @Override
        public SoakScene create(List<StartSlot> unused) {
            return new OpenWorldScene(this);
        }

        /** The match on the area: persistent, so the window's save is the real blob and the store's write. */
        MatchRuntime startMatch(GameTestHelper h) {
            StrategosServer server = StrategosServer.get();
            AreaRecord ready = Objects.requireNonNull(server.areas().byId(areaId), "the claimed area");
            long seed = Seeds.set("skeleton-20").skip(7).findFirst().orElseThrow();
            return server.matches()
                    .create(
                            h.getLevel(),
                            ready,
                            MatchOptions.gameTest(seed, 64).withPersistent(true).withPlay(PLAY));
        }
    }

    private final Config config;

    private OpenWorldScene(Config config) {
        this.config = config;
    }

    @Override
    public List<Issue> setup(TemplateSet templates) {
        List<Issue> out = new ArrayList<>();
        if (config.cap() > 0) {
            out.add(admin(new RuleChange("residentPages", String.valueOf(config.cap()))));
        }
        for (Command c :
                ScenarioSetup.commands(config.scenario(), config.starts(), templates, profile -> config.script())) {
            out.add(admin(c));
        }
        return out;
    }

    @Override
    public List<Issue> next(MatchQueries q) {
        return List.of(); // the computers play on
    }

    @Override
    public void placementResult(boolean accepted) {}

    @Override
    public long placed() {
        return 0;
    }

    @Override
    public long refusedPlacements() {
        return 0;
    }

    @Override
    public int waves() {
        return 0;
    }

    private static Issue admin(Command c) {
        return new Issue(PlayerSlot.ADMIN, c);
    }
}
