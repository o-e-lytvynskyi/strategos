package dev.strategos.gametest.suites;

import static dev.strategos.gametest.suites.PerfVerdicts.judgeSoak;
import static dev.strategos.gametest.suites.Units.check;

import dev.strategos.core.content.Scenario;
import dev.strategos.core.content.StartSlot;
import dev.strategos.core.sim.ai.Levels;
import dev.strategos.core.sim.command.ScenarioSetup;
import dev.strategos.core.sim.map.StartSites;
import dev.strategos.core.sim.nav.PageCoord;
import dev.strategos.core.sim.space.ChunkMask;
import dev.strategos.core.testkit.TerrainFixture;
import dev.strategos.gametest.AiFoundationTests;
import dev.strategos.gametest.MatchFixture;
import dev.strategos.gametest.suites.PerfVerdicts.Window;
import dev.strategos.mod.StrategosServer;
import dev.strategos.mod.platform.Ids;
import dev.strategos.mod.server.area.AreaRecord;
import dev.strategos.mod.server.area.AreaShape;
import dev.strategos.mod.server.area.AreaState;
import dev.strategos.mod.server.content.Scenarios;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import org.jspecify.annotations.Nullable;

/**
 * PERF-13's driver (M13 §2.10): a 512 x 512 area on the forest fixture, imported into the level beside the GameTest
 * structures one row of pages a tick (a tick's work stays under the watchdog), claimed as an area and pregenerated,
 * then played by two computers at Normal for 15 game minutes under two survival walkers ({@link OpenWorldScene},
 * {@link OpenWorldProbe}); and the cap variant, five minutes at 256 resident pages.
 */
public final class OpenWorldPerf {
    /** {@code -Pm13.ticks} and {@code -Pm13.capTicks} shorten a trial run. */
    private static final int TICKS = Integer.getInteger("strategos.m13.ticks", OpenWorldScene.SOAK_TICKS);

    private static final int CAP_TICKS = Integer.getInteger("strategos.m13.capTicks", OpenWorldScene.CAP_TICKS);

    /** The area's side in chunks: 512 blocks, the forest fixture's 256 x 256 tiled twice each way. */
    private static final int SIDE = 32;

    /** Where the area is, in chunks: far from the GameTest structures and from the other tests' areas. */
    private static final int ORIGIN = 1_200;

    private static final String AREA = "perf_open_world";
    private static final String LEVEL = "normal";

    private OpenWorldPerf() {}

    /** Batch cleanup: the probe's listeners and walkers, the area and its match. */
    public static void cleanup(ServerLevel level) {
        OpenWorldProbe.cleanup();
        StrategosServer server = StrategosServer.getOrNull();
        if (server == null) {
            return;
        }
        server.pregeneration().cancelAll(server.server());
        for (AreaRecord r : List.copyOf(server.areas().all())) {
            if (AREA.equals(r.name())) {
                server.matches().disposeAreaMatch(r.id());
                server.areas().removeForTest(r.id());
            }
        }
        MatchFixture.disposeAll(level);
    }

    /** The scene {@code name}: {@code cap} resident pages (0 keeps the default), {@code ticks} long. */
    static void start(GameTestHelper h, String name, int cap, boolean capVariant) {
        ServerLevel level = h.getLevel();
        StrategosServer server = StrategosServer.get();
        int ticks = capVariant ? CAP_TICKS : TICKS;
        TerrainFixture fixture = TerrainFixture.mosaic(List.of("forest"), SIDE, SIDE);
        AreaShape shape = new AreaShape(ORIGIN, ORIGIN, ChunkMask.full(SIDE, SIDE));
        BlockPos origin = new BlockPos(shape.minBlockX(), fixture.minY(), shape.minBlockZ());
        Window window = new Window();
        var state = new Object() {
            int row;

            @Nullable AreaRecord claimed;
        };
        h.startSequence()
                .thenWaitUntil(() -> {
                    if (state.row < SIDE) { // a row of pages a tick
                        for (int px = 0; px < SIDE; px++) {
                            AiFoundationTests.write(
                                    level,
                                    origin,
                                    px,
                                    state.row,
                                    fixture.slice(new PageCoord(px, state.row)),
                                    fixture.minY());
                        }
                        state.row++;
                    }
                    check(state.row >= SIDE, "importing the terrain, row " + state.row + " of " + SIDE);
                })
                .thenExecute(() -> state.claimed = server.areas().claim(level.dimension(), AREA, shape))
                .thenWaitUntil(() -> {
                    AreaRecord claimed = Objects.requireNonNull(state.claimed);
                    AreaRecord rec = server.areas().byId(claimed.id());
                    check(rec != null && rec.state() == AreaState.READY, "waiting for the area to be READY");
                })
                .thenExecute(() -> {
                    AreaRecord claimed = Objects.requireNonNull(state.claimed);
                    OpenWorldScene.Config scene = scene(h, name, claimed, shape, cap);
                    CrowdSoak.start(
                            h,
                            CrowdSoak.Config.firstLoop(name, scene, ticks, 0, 1),
                            r -> judgeSoak(h, r, window, false),
                            window::start,
                            window::sampleForeignLoad);
                });
    }

    /** The two computers' start, read from the area's captured pages as a skirmish's start is (AI-16). */
    private static OpenWorldScene.Config scene(
            GameTestHelper h, String name, AreaRecord area, AreaShape shape, int cap) {
        StrategosServer server = StrategosServer.get();
        ServerLevel level = h.getLevel();
        StartSites.Scanned scanned = StartSites.scan(
                shape.chunksX(),
                shape.chunksZ(),
                level.getMinBuildHeight(),
                i -> server.areas().capturedSlice(area.id(), i));
        List<StartSlot> starts = StartSites.pick(
                scanned.ground((x, z) -> true),
                scanned.resources(),
                List.of(),
                OpenWorldScene.FACTIONS,
                ScenarioSetup.KIT_YAW);
        check(starts.size() >= OpenWorldScene.FACTIONS, "StartSites found " + starts.size() + " starts in the area");
        var net = h.getLevel().getServer();
        Scenario shipped = Scenarios.load(net, Ids.id("first_skirmish"));
        List<Scenario.Slot> slots = new ArrayList<>();
        for (int k = 0; k < OpenWorldScene.FACTIONS; k++) {
            Scenario.Slot slot = shipped.slots().get(k);
            slots.add(slot.with(ScenarioSetup.AI + Levels.PROFILE, slot.resources()));
        }
        String script = Levels.resolve(
                Objects.requireNonNull(Scenarios.script(net, Levels.PROFILE), "the shipped ai/skirmish.json"), LEVEL);
        // no victory rule: a match that ends would stop the window
        return new OpenWorldScene.Config(
                name,
                area.id(),
                cap,
                new Scenario(shipped.map(), "none", slots),
                script,
                starts,
                new OpenWorldProbe(level, shape));
    }
}
