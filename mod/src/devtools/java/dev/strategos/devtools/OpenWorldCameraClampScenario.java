package dev.strategos.devtools;

import dev.strategos.core.client.camera.CameraLimits;
import dev.strategos.core.client.camera.CameraRig;
import dev.strategos.core.protocol.MatchJoin;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.sim.space.ChunkMask;
import dev.strategos.mod.StrategosServer;
import dev.strategos.mod.client.StrategosClient;
import dev.strategos.mod.client.rts.RtsMode;
import dev.strategos.mod.server.area.AreaRecord;
import dev.strategos.mod.server.area.AreaShape;
import dev.strategos.mod.server.area.AreaState;
import dev.strategos.mod.server.match.MatchOptions;
import dev.strategos.mod.server.match.MatchRuntime;
import net.minecraft.client.Minecraft;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;
import org.lwjgl.glfw.GLFW;

/**
 * M13's camera clamp on an area match (T17, §2.1, MAP-06): an 8 x 8 chunk area at the flat world's origin is claimed,
 * a match is made on it with the player seated as its commander, and the RTS camera is sent past each edge of the
 * area's box in turn. The rig stops at the box grown by its margin ({@link CameraLimits#MARGIN}); each stop is checked
 * against the match's box the client was told, and shot: {@code edge_west}, {@code edge_east}, {@code edge_north},
 * {@code edge_south}. A ring of stone bricks on the box's outermost blocks marks the edge in the frames. The game is
 * frozen once the camera is placed, with the cursor mid-window.
 */
final class OpenWorldCameraClampScenario implements Scenario {
    private static final String AREA = "clamp_valley";
    private static final int CHUNKS = 8;
    private static final int SETTLE = 60;
    private static final int RENDER_DISTANCE = 12;
    private static final String[] EDGES = {"west", "east", "north", "south"};
    private static final double PUSH = 400;
    private static final double TOLERANCE = 1.5;

    private final StringBuilder failures = new StringBuilder();
    private volatile boolean ready;
    private volatile boolean matched;
    private boolean asked;
    private int edge = -1;
    private int inPhase;

    @Override
    public String name() {
        return "open_world_camera_clamp";
    }

    @Override
    public void setup(IntegratedServer server, ScenarioContext ctx) {
        ServerLevel level = server.overworld();
        ScenarioWorld.run(server, "gamerule sendCommandFeedback false");
        ScenarioWorld.run(server, "gamerule doDaylightCycle false");
        ScenarioWorld.run(server, "gamerule doWeatherCycle false");
        ScenarioWorld.run(server, "time set 6000");
        ScenarioWorld.run(server, "weather clear");
        int floor = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, 0, 0);
        int half = CHUNKS * 8; // the box is [-64, 64) on both axes
        for (int k = -half; k < half; k++) {
            for (int[] p : new int[][] {{k, -half}, {k, half - 1}, {-half, k}, {half - 1, k}}) {
                level.setBlockAndUpdate(new BlockPos(p[0], floor, p[1]), Blocks.STONE_BRICKS.defaultBlockState());
            }
        }
        StrategosServer.get()
                .areas()
                .claim(
                        level.dimension(),
                        AREA,
                        new AreaShape(-CHUNKS / 2, -CHUNKS / 2, ChunkMask.of(CHUNKS, CHUNKS, (x, z) -> true)));
    }

    @Override
    public boolean tick(Minecraft mc, ScenarioContext ctx, int tick) {
        GLFW.glfwSetCursorPos(
                mc.getWindow().getWindow(),
                mc.getWindow().getScreenWidth() / 2.0,
                mc.getWindow().getScreenHeight() / 2.0);
        if (tick == 1) {
            ScenarioWorld.renderDistance(mc, RENDER_DISTANCE);
        }
        IntegratedServer server = mc.getSingleplayerServer();
        if (ctx.captureName != null) {
            return false; // a slow renderer takes the shot frames later; nothing moves until it is taken
        }
        if (tick > 3000) {
            return fail(ctx, "stuck at edge " + edge + ", match " + matched + ", ready " + ready);
        }
        if (server == null) {
            return fail(ctx, "no integrated server");
        }
        if (!matched) {
            if (!ready && tick % 10 == 0) {
                server.execute(() -> ready = areaReady());
            }
            if (ready && !asked) {
                asked = true;
                server.execute(() -> {
                    seat(server);
                    matched = true;
                });
            }
            return false;
        }
        RtsMode rts = StrategosClient.rts();
        MatchJoin join = StrategosClient.match();
        if (join == null) {
            return false;
        }
        if (!rts.active()) {
            rts.enter();
            return false;
        }
        CameraRig rig = rts.rig();
        if (rig == null) {
            return false;
        }
        inPhase++;
        if (edge < 0) {
            if (inPhase >= SETTLE && mc.levelRenderer.hasRenderedAllSections()) {
                server.execute(() -> ScenarioWorld.run(server, "tick freeze"));
                next();
            }
            return false;
        }
        if (edge >= EDGES.length) {
            server.execute(() -> ScenarioWorld.run(server, "tick unfreeze"));
            ctx.result.addProperty("edges", EDGES.length);
            return done(ctx);
        }
        if (inPhase == 1) {
            double cx = join.originX() + join.sizeX() / 2.0;
            double cz = join.originZ() + join.sizeZ() / 2.0;
            rig.panTo(
                    switch (edge) {
                        case 0 -> cx - PUSH;
                        case 1 -> cx + PUSH;
                        default -> cx;
                    },
                    switch (edge) {
                        case 2 -> cz - PUSH;
                        case 3 -> cz + PUSH;
                        default -> cz;
                    });
        } else if (inPhase == SETTLE) {
            check(stopped(rig, join), EDGES[edge] + ": the camera is at (" + rig.focusX() + ", " + rig.focusZ() + ")");
            ctx.result.addProperty(EDGES[edge] + "Focus", rig.focusX() + "," + rig.focusZ());
            ctx.capture("edge_" + EDGES[edge]);
            next();
        }
        return false;
    }

    /** The focus is on the box's edge grown by the margin on the pushed side, and inside the box on the other axis. */
    private boolean stopped(CameraRig rig, MatchJoin join) {
        double minX = join.originX() - CameraLimits.MARGIN;
        double maxX = join.originX() + join.sizeX() + CameraLimits.MARGIN;
        double minZ = join.originZ() - CameraLimits.MARGIN;
        double maxZ = join.originZ() + join.sizeZ() + CameraLimits.MARGIN;
        double x = rig.focusX();
        double z = rig.focusZ();
        return switch (edge) {
            case 0 -> Math.abs(x - minX) <= TOLERANCE && z >= minZ && z <= maxZ;
            case 1 -> Math.abs(x - maxX) <= TOLERANCE && z >= minZ && z <= maxZ;
            case 2 -> Math.abs(z - minZ) <= TOLERANCE && x >= minX && x <= maxX;
            default -> Math.abs(z - maxZ) <= TOLERANCE && x >= minX && x <= maxX;
        };
    }

    private void next() {
        edge++;
        inPhase = 0;
    }

    private static boolean areaReady() {
        AreaRecord r = StrategosServer.get().areas().byName(AREA);
        return r != null && r.state() == AreaState.READY;
    }

    /** The match on the READY area, the player its commander in slot 0, as the demo's and goldens' scenes do. */
    private static void seat(IntegratedServer server) {
        ServerLevel level = server.overworld();
        ServerPlayer player = ScenarioWorld.player(server);
        int floor = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, 0, 0);
        AreaRecord area = StrategosServer.get().areas().byName(AREA);
        if (area == null) {
            throw new IllegalStateException("no area " + AREA);
        }
        MatchRuntime rt = StrategosServer.get().matches().create(level, area, MatchOptions.gameTest(42L, floor));
        StrategosServer.get().matches().join(rt, player.getUUID(), new PlayerSlot(0));
        StrategosServer.get().commanders().enter(player, rt);
        StrategosServer.get().net().joined(rt, player, new PlayerSlot(0));
        double back = CameraRig.DEFAULT_HEIGHT / Math.tan(Math.toRadians(CameraRig.DEFAULT_PITCH));
        player.connection.teleport(0.5, floor + 24, -back, 0, 55);
    }

    private void check(boolean ok, String what) {
        if (!ok) {
            failures.append(what).append("; ");
        }
    }

    private boolean fail(ScenarioContext ctx, String why) {
        failures.append(why);
        return done(ctx);
    }

    private boolean done(ScenarioContext ctx) {
        String f = failures.toString();
        if (!f.isEmpty()) {
            ctx.result.addProperty("failures", f);
        }
        ctx.result.addProperty("ok", f.isEmpty());
        return true;
    }
}
