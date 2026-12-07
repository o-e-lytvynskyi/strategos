package dev.strategos.gametest.suites;

import dev.strategos.core.content.Scenario;
import dev.strategos.core.content.StartSlot;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.Command;
import dev.strategos.core.protocol.RuleChange;
import dev.strategos.core.protocol.SpawnUnits;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.sim.MatchQueries;
import dev.strategos.core.sim.command.ScenarioSetup;
import dev.strategos.core.testkit.BattleScene;
import dev.strategos.core.testkit.SoakScene;
import java.util.ArrayList;
import java.util.List;

/**
 * PERF-11's scene (M11 §2.10) on MAP-03: the shipped team skirmish's four slots, the first left to the player's seat
 * and idle, the other three handed to the computer at {@code very_hard}. Each computer faction is brought to the
 * population cap {@code population} (D-01's 200 at most) at the start by admin spawns round its start, as the MVP
 * scene fills its factions, since a 15-minute match may never reach the cap by itself; the computer plays from there
 * and the scene sends nothing after the first tick.
 */
final class M11Scene implements SoakScene {
    /** The soak's length: 15 game minutes at 20 ticks a second. */
    static final int SOAK_TICKS = 18_000;

    /** The seats: the idle one and the three computers. */
    static final int FACTIONS = 4;

    /** The first computer seat. */
    static final int FIRST_COMPUTER = 1;

    /** How far from its start the fill is spawned along z, in blocks, away from the kit's units. */
    private static final int YARD = 16;

    private static final double SPREAD = 10;

    /** {@code scenario} with its computer slots on {@code ai:skirmish}, {@code script} their strategy. */
    record Config(Scenario scenario, String script, int population) implements SoakScene.Spec {
        Config {
            if (scenario.slots().size() != FACTIONS) {
                throw new IllegalArgumentException(
                        "the scene needs four slots, not " + scenario.slots().size());
            }
        }

        @Override
        public int units() {
            return (FACTIONS - FIRST_COMPUTER) * population;
        }

        @Override
        public int unitsAtStart() {
            return units();
        }

        @Override
        public SoakScene create(List<StartSlot> starts) {
            return new M11Scene(this, starts);
        }
    }

    private final Config config;
    private final List<StartSlot> starts;

    private M11Scene(Config config, List<StartSlot> starts) {
        this.config = config;
        this.starts = starts;
    }

    @Override
    public List<Issue> setup(TemplateSet templates) {
        List<Command> commands = ScenarioSetup.commands(
                config.scenario(), starts, templates, profile -> config.script(), List.of(), r -> r);
        List<Issue> out = new ArrayList<>();
        out.add(admin(new RuleChange("populationMax", String.valueOf(config.population()))));
        for (Command c : commands) {
            out.add(admin(c));
        }
        for (int f = FIRST_COMPUTER; f < FACTIONS; f++) {
            fill(out, commands, f);
        }
        return out;
    }

    /** Spawns faction {@code f}'s units up to the cap: workers two fifths, the rest spearmen, archers and horsemen. */
    private void fill(List<Issue> out, List<Command> commands, int f) {
        FactionSlot faction = new FactionSlot(f);
        int kit = 0;
        for (Command c : commands) {
            if (c instanceof SpawnUnits s && s.faction().equals(faction)) {
                kit += s.count();
            }
        }
        int missing = config.population() - kit;
        StartSlot at = starts.get(f);
        Vec2d yard = new Vec2d(at.x() + 0.5, at.z() + (f % 2 == 0 ? YARD : -YARD) + 0.5);
        int workers = missing * 2 / 5;
        int spearmen = missing * 6 / 25;
        int archers = missing * 4 / 25;
        int horsemen = missing - workers - spearmen - archers;
        spawn(out, TemplateSet.WORKER, faction, yard, workers);
        spawn(out, TemplateSet.INFANTRY, faction, yard, spearmen);
        spawn(out, BattleScene.ARCHER, faction, yard, archers);
        spawn(out, BattleScene.HORSEMAN, faction, yard, horsemen);
    }

    private static void spawn(
            List<Issue> out, dev.strategos.core.shared.TemplateId template, FactionSlot faction, Vec2d at, int count) {
        for (int left = count; left > 0; left -= 300) { // a spawn takes at most 300
            out.add(admin(new SpawnUnits(template, faction, at, Math.min(left, 300), SPREAD)));
        }
    }

    @Override
    public List<Issue> next(MatchQueries q) {
        return List.of(); // everything is placed at the start; the computers play on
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
