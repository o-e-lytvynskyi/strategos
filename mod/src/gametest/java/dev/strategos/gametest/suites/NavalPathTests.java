package dev.strategos.gametest.suites;

import static dev.strategos.gametest.suites.Units.check;
import static dev.strategos.gametest.suites.Units.handles;
import static dev.strategos.gametest.suites.Units.move;
import static dev.strategos.gametest.suites.Units.unit;
import static java.nio.charset.StandardCharsets.UTF_8;

import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import dev.strategos.core.content.MapManifest;
import dev.strategos.core.content.MapWaypoint;
import dev.strategos.core.content.RawTemplate;
import dev.strategos.core.content.TemplateProblem;
import dev.strategos.core.protocol.SpawnUnits;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.sim.MatchLifecycle;
import dev.strategos.core.sim.UnitState;
import dev.strategos.core.sim.UnitView;
import dev.strategos.core.sim.map.MapChecker;
import dev.strategos.core.testkit.Lakeside;
import dev.strategos.gametest.StrategosTest;
import dev.strategos.mod.StrategosServer;
import dev.strategos.mod.platform.Ids;
import dev.strategos.mod.server.content.MapPackageLoader;
import dev.strategos.mod.server.content.ServerTemplates;
import dev.strategos.mod.server.content.TemplateFiles;
import dev.strategos.mod.server.match.MatchRuntime;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;

/**
 * PATH-14 in a real level (M14 T21): ships on {@code strategos:lakeside}. The ship is a probe template of the naval
 * mobility on the large body (T22's {@code unit_ship} replaces it); it lives in the GameTest resources and is loaded the
 * way the civilisation probe is, and the pack's own set is reloaded after the batch.
 */
public final class NavalPathTests {
    static final ResourceLocation LAKESIDE = Ids.id("lakeside");
    static final TemplateId SHIP = new TemplateId("strategos:unit/naval_probe");
    private static final int LAKE_LANE = 74;

    private NavalPathTests() {}

    private static String text(String file) {
        try (InputStream in = NavalPathTests.class.getClassLoader().getResourceAsStream("probe/" + file)) {
            return new String(
                    Objects.requireNonNull(in, "no GameTest resource probe/" + file)
                            .readAllBytes(),
                    UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** The pack's templates, techs and civilisations and the naval probe, loaded as a reload loads them. */
    private static void loadShip() {
        StrategosServer server = StrategosServer.get();
        List<TemplateProblem> problems = new ArrayList<>();
        TemplateFiles.Read read = TemplateFiles.read(server.server().getResourceManager());
        problems.addAll(read.problems());
        List<RawTemplate> raws = new ArrayList<>(TemplateFiles.raws(read, JsonOps.INSTANCE, problems));
        raws.add(new RawTemplate(
                SHIP,
                "probe/templates/unit/naval_probe.json",
                JsonParser.parseString(text("templates/unit/naval_probe.json")).getAsJsonObject()));
        check(problems.isEmpty(), "the pack has problems: " + problems);
        ServerTemplates.Outcome outcome = server.loadTemplates(
                raws,
                TemplateFiles.rawTechs(read, JsonOps.INSTANCE, problems),
                TemplateFiles.rawCivs(read, JsonOps.INSTANCE, problems),
                problems,
                TemplateFiles.blueprints(read, problems));
        check(outcome.accepted(), "the naval probe was refused: " + outcome.message());
    }

    /** The pack's own set again, after the batch whose match has been disposed. */
    public static void unloadShip() {
        check(StrategosServer.get().reloadTemplates().accepted(), "the pack's templates did not reload");
    }

    /**
     * PATH-14.1: on the lake map a ship at the first dock, ordered to the second, the far shore behind the islands,
     * arrives; on every tick it floats over naval columns (two deep, never an island's land nor a wading fringe), and
     * its way is longer than the straight line, which both islands cross.
     */
    @StrategosTest(batch = "map_lakeside", solo = true, timeoutTicks = 1_500)
    public static void aroundIslands(GameTestHelper h) {
        loadShip();
        Lakeside lake = Lakeside.generate();
        MapManifest manifest =
                MapPackageLoader.load(h.getLevel().getServer(), LAKESIDE).manifest();
        List<MapWaypoint> docks = MapChecker.docks(manifest.waypoints());
        MapWaypoint from = docks.get(0);
        MapWaypoint to = docks.get(1);
        double straight = Math.hypot(to.x() - from.x(), to.z() - from.z());
        for (int[] island : List.of(
                new int[] {Lakeside.ISLAND_X, Lakeside.ISLAND_Z},
                new int[] {Lakeside.mirror(Lakeside.ISLAND_X), Lakeside.mirror(Lakeside.ISLAND_Z)})) {
            double across = Math.abs(
                            (to.x() - from.x()) * (from.z() - island[1]) - (from.x() - island[0]) * (to.z() - from.z()))
                    / straight; // the straight line's distance from the island's centre
            check(
                    across < Lakeside.ISLAND_RADIUS,
                    "the straight line misses the island at " + island[0] + ", " + island[1]);
        }
        MatchRuntime rt = MapTests.provingGround(h, LAKE_LANE, 0, false, LAKESIDE);
        var state = new Object() {
            boolean spawned;
            boolean ordered;
            double x;
            double z;
            double travelled;
            int ticks;
        };
        h.onEachTick(() -> {
            if (rt.lifecycle() == MatchLifecycle.PREPARING) {
                return;
            }
            check(
                    rt.lifecycle() == MatchLifecycle.RUNNING,
                    "the match is " + rt.lifecycle() + ": " + rt.faultMessage());
            if (!state.spawned) {
                state.spawned = true;
                rt.submit(
                        PlayerSlot.ADMIN,
                        new SpawnUnits(SHIP, Units.FACTION, new Vec2d(from.x() + 0.5, from.z() + 0.5), 1, 0));
                return;
            }
            int[] all = handles(rt);
            if (all.length != 1) {
                return;
            }
            UnitView ship = unit(rt, all[0]);
            if (!state.ordered) {
                state.ordered = true;
                state.x = ship.x();
                state.z = ship.z();
                move(rt, all[0], to.x() + 0.5, to.z() + 0.5);
                return;
            }
            state.ticks++;
            state.travelled += Math.hypot(ship.x() - state.x, ship.z() - state.z);
            state.x = ship.x();
            state.z = ship.z();
            int cx = (int) Math.floor(ship.x());
            int cz = (int) Math.floor(ship.z());
            check(
                    lake.wet(cx, cz) && lake.groundTop(cx, cz) == Lakeside.DEEP_BED,
                    "the ship is over (" + cx + ", " + cz + "), not deep water, after " + state.ticks + " ticks");
            if (ship.state() == UnitState.IDLE && state.travelled > 10) {
                double left = Math.hypot(ship.x() - (to.x() + 0.5), ship.z() - (to.z() + 0.5));
                check(left <= 3, "the ship stopped " + left + " blocks short of the far dock");
                check(
                        state.travelled > straight * 1.05,
                        "the ship went " + state.travelled + " blocks, the straight line is " + straight);
                System.out.println("naval path: around the islands took " + state.ticks + " ticks, " + state.travelled
                        + " blocks of " + straight + " straight");
                h.succeed();
            }
        });
    }
}
