package dev.strategos.gametest.suites;

import static dev.strategos.gametest.suites.PerfVerdicts.judgeSoak;

import com.google.gson.JsonObject;
import dev.strategos.core.content.MapWaypoint;
import dev.strategos.core.content.Scenario;
import dev.strategos.core.sim.map.MapChecker;
import dev.strategos.core.testkit.M14Scene;
import dev.strategos.gametest.suites.PerfVerdicts.Window;
import dev.strategos.mod.platform.Ids;
import dev.strategos.mod.server.content.Scenarios;
import java.util.List;
import net.minecraft.gametest.framework.GameTestHelper;

/**
 * PERF-18's driver (M14 spec §2.14): the expansion scene ({@link M14Scene}) on {@code strategos:lakeside}, four factions
 * at 150 units each for 15 game minutes, and its stress pass at 300 for five, played through {@link CrowdSoak} and
 * judged by {@link PerfVerdicts#judgeSoak} (budgets A, C, D and E gate under the default gates, B and G are reported; the stress pass gates budget C's
 * p95 at 50 ms). The report adds {@code systems}: the splash, naval grid and trade timers and the scene's account.
 */
final class M14Perf {
    /** {@code -Pm14.ticks} and {@code -Pm14.stressTicks} shorten a trial run. */
    private static final int TICKS = Integer.getInteger("strategos.m14.ticks", M14Scene.SOAK_TICKS);

    private static final int STRESS_TICKS = Integer.getInteger("strategos.m14.stressTicks", M14Scene.STRESS_TICKS);

    private static final int POPULATION = 150;
    private static final int STRESS_POPULATION = 300;
    private static final int LANE = 90;
    private static final int STRESS_LANE = 91;

    private M14Perf() {}

    /** {@code perftests.m_14_expansion}: four factions at 150 for {@code -Pm14.ticks}. */
    static void expansion(GameTestHelper h) {
        start(h, "m_14_expansion", POPULATION, TICKS, LANE, false);
    }

    /** {@code perftests.m_14_expansion_stress}: four factions at 300 for {@code -Pm14.stressTicks}. */
    static void stress(GameTestHelper h) {
        start(h, "m_14_expansion_stress", STRESS_POPULATION, STRESS_TICKS, STRESS_LANE, true);
    }

    private static void start(GameTestHelper h, String name, int population, int ticks, int lane, boolean stress) {
        Window window = new Window();
        CrowdSoak.start(
                h,
                CrowdSoak.Config.firstLoop(name, scene(h, population), ticks, lane, 1),
                r -> judgeSoak(h, r, window, stress),
                window::start,
                window::sampleForeignLoad);
    }

    /** The shipped lake scenario with its slots' computers taken out (the scene plays) and the map's four docks. */
    private static M14Scene.Config scene(GameTestHelper h, int population) {
        Scenario shipped = Scenarios.load(h.getLevel().getServer(), Ids.id("lakeside"));
        List<MapWaypoint> docks = MapChecker.docks(MapTests.lakesideManifest(h).waypoints());
        return new M14Scene.Config(new Scenario(shipped.map(), "none", shipped.slots()), docks, population);
    }

    /** The report's {@code systems}: the three timers' spreads, the naval first build and the scene's account. */
    static JsonObject systems(SoakCosts.Expansion e) {
        JsonObject systems = new JsonObject();
        systems.add("splash", PerfVerdicts.spread(e.splash()));
        systems.add("naval", PerfVerdicts.spread(e.naval()));
        systems.add("trade", PerfVerdicts.spread(e.trade()));
        int at = 0;
        long most = 0;
        long total = 0;
        for (int i = 0; i < e.naval().length; i++) {
            total += e.naval()[i];
            if (e.naval()[i] > most) {
                most = e.naval()[i];
                at = i;
            }
        }
        JsonObject build = new JsonObject();
        build.addProperty("largestNanos", most);
        build.addProperty("atSampledTick", at);
        build.addProperty("totalNanos", total);
        build.addProperty("beforeWindowNanos", e.navalBeforeWindow()); // the first build, made at the match's start
        systems.add("navalLargest", build);
        JsonObject scene = new JsonObject();
        scene.addProperty("crossings", e.crossings());
        scene.addProperty("wavesAfterTheFirst", e.waves());
        scene.addProperty("unitsSpawnedAgain", e.replacements());
        JsonObject given = new JsonObject();
        e.givenUp().forEach(given::addProperty);
        scene.add("ordersGivenUp", given);
        systems.add("scene", scene);
        systems.addProperty(
                "note",
                "splash is the splash resolution of the shots that land, naval the water grid's builds, updates and"
                        + " evictions (its first build is the largest sample if it falls in the window; the grid is"
                        + " built when the first ship asks), trade the traders' banking and gain at each arrival and the market's healing (not the walk's path request); each"
                        + " is nanoseconds a tick inside the core's phases. Ships' path searches count in budget D.");
        return systems;
    }
}
