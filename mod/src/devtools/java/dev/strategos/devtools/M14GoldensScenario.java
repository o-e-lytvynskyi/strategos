package dev.strategos.devtools;

import dev.strategos.core.client.camera.CameraRig;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.port.MetricsSink;
import dev.strategos.core.protocol.RuleChange;
import dev.strategos.core.protocol.SpawnBuilding;
import dev.strategos.core.protocol.SpawnSites;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.shared.Victory;
import dev.strategos.core.sim.PlayRules;
import dev.strategos.core.sim.TickOutputs;
import dev.strategos.core.sim.WorldEffect;
import dev.strategos.core.sim.victory.SiteRules;
import dev.strategos.core.sim.victory.VictoryRules;
import dev.strategos.mod.StrategosServer;
import dev.strategos.mod.client.StrategosClient;
import dev.strategos.mod.client.rts.RtsMode;
import dev.strategos.mod.server.command.StrategosCommands;
import dev.strategos.mod.server.match.MatchOptions;
import dev.strategos.mod.server.match.MatchRuntime;
import dev.strategos.mod.server.match.MatchSource;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.levelgen.Heightmap;
import org.jspecify.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

/**
 * M14's goldens (T32, the consent batch): two scenes on a flat world, each frozen at a fixed match tick so every run
 * draws the same frame (the tick, not the wall clock, decides what a banner counts). Scene one ({@code m14_sacred_site},
 * MATCH-15): faction 0's spearmen stand beside the first of two sacred sites until it is theirs; the glass over its
 * beacon takes faction 0's colour and the beam with it. Scene two ({@code m14_countdown}, MATCH-10): the match's victory
 * turns to wonder and both factions raise one; the RTS screen shows both countdown banners, ours and the rival's, as
 * every player's client does. Each scene is shot twice, ten ticks apart, the second as {@code <name>_2}. About
 * {@value #MINUTES} minute.
 */
final class M14GoldensScenario implements Scenario {
    static final int MINUTES = 1;

    static final TemplateId CIVIC_CENTRE = new TemplateId("strategos:building/civic_centre");
    static final TemplateId WONDER = new TemplateId("strategos:building/wonder");
    private static final FactionSlot OWN = new FactionSlot(0);
    private static final FactionSlot RIVAL = new FactionSlot(1);

    static final int SIZE = 128;
    /** World X and Z of the two sites, the spearmen's place, and the wonders and centres of scene two. */
    static final int[][] SITES = {{-30, -20}, {30, -20}};

    private static final int SITE_HEIGHT = 32;
    static final int[][] CENTRES = {{-24, 6}, {24, 6}};
    static final int[][] WONDERS = {{-24, 34}, {24, 34}};
    private static final int WONDER_HEIGHT = 55;

    /** Match ticks: scene one freezes at {@value #FREEZE_SITE}, scene two starts 5 later and freezes after {@value #RUN}. */
    static final long FREEZE_SITE = 300;

    static final long START_WONDERS = FREEZE_SITE + 5;
    static final long FREEZE_WONDERS = START_WONDERS + 80;

    /** One second of spearmen beside a site takes it; the rest as the shipped rules. */
    static final VictoryRules QUICK = new VictoryRules(12_000, 12_000, 5, 6_000, 3, new SiteRules(6, 40, 40, 1, 40, 1));

    private static final int LIMIT = 600;
    private static final int SETTLE = 60;
    private static final int CALM_RENDER = 20;
    private static final int ARRIVE = 20;
    private static final int BETWEEN = 10;

    private final StringBuilder failures = new StringBuilder();
    /** Set by the server thread as each scene freezes. */
    private volatile boolean siteFrozen;

    private volatile boolean wondersFrozen;
    /** Set by the client when scene one is shot: the server goes on to scene two. */
    private volatile boolean toWonders;

    private boolean wondersStarted;
    private volatile long glass = Long.MIN_VALUE;

    private int step;
    private int inStep;
    private int calm;
    private boolean abort;

    @Override
    public String name() {
        return "m14_goldens";
    }

    @Override
    public void setup(IntegratedServer server, ScenarioContext ctx) {
        ServerLevel level = server.overworld();
        ServerPlayer player = ScenarioWorld.player(server);
        ScenarioWorld.run(server, "gamerule sendCommandFeedback false");
        ScenarioWorld.run(server, "gamerule doDaylightCycle false");
        ScenarioWorld.run(server, "gamerule doWeatherCycle false");
        ScenarioWorld.run(server, "time set 6000");
        ScenarioWorld.run(server, "weather clear");
        int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, 0, 0);
        // revealed, so no shroud; sites on, so the sites count and capture; wonder comes with scene two's rule change
        PlayRules play = new PlayRules(Victory.SITES, true, false, false, false, false, QUICK);
        MatchRuntime rt = StrategosServer.get()
                .matches()
                .create(
                        level,
                        StrategosCommands.spaceAround(level, new BlockPos(0, y, 0), SIZE, SIZE),
                        new MatchOptions(14L, 2, false, MatchSource.GAMETEST, null, MetricsSink.none(), y, null, play));
        rt.addListener(out -> onStep(server, rt, out));
        StrategosServer.get().matches().join(rt, player.getUUID(), new PlayerSlot(0));
        StrategosServer.get().commanders().enter(player, rt);
        StrategosServer.get().net().joined(rt, player, new PlayerSlot(0));
        // two sites; faction 0's spearmen stand beside the first, and a lone rival spearman beside the second
        rt.submit(
                PlayerSlot.ADMIN,
                new SpawnSites(
                        List.of(
                                new SpawnSites.Cell(local(rt, SITES[0][0], true), local(rt, SITES[0][1], false)),
                                new SpawnSites.Cell(local(rt, SITES[1][0], true), local(rt, SITES[1][1], false))),
                        0));
        ScenarioWorld.spawnSpaced(rt, TemplateSet.INFANTRY, OWN, at(rt, SITES[0][0], SITES[0][1] + 4), 3, 3, 2);
        double back = CameraRig.DEFAULT_HEIGHT / Math.tan(Math.toRadians(CameraRig.DEFAULT_PITCH));
        player.connection.teleport(0.5, y + CameraRig.DEFAULT_HEIGHT, -back, 0, 55);
    }

    private static int local(MatchRuntime rt, int world, boolean x) {
        return (int) Math.floor(x ? rt.space().localX(world) : rt.space().localZ(world));
    }

    private static Vec2d at(MatchRuntime rt, int x, int z) {
        return new Vec2d(rt.space().localX(x + 0.5), rt.space().localZ(z + 0.5));
    }

    // ---- the server's side: the scenes follow the match's own tick ----

    /** On the server thread after each step: freeze at the scene's tick, start scene two's wonders at theirs. */
    private void onStep(IntegratedServer server, MatchRuntime rt, TickOutputs out) {
        long tick = out.tick();
        if (!siteFrozen && tick >= FREEZE_SITE) {
            glass = glassAbove(rt);
            siteFrozen = true;
            ScenarioWorld.run(server, "tick freeze");
        }
        if (toWonders && !wondersStarted && tick >= START_WONDERS) {
            wondersStarted = true;
            rt.submit(PlayerSlot.ADMIN, new RuleChange("victory", "wonder"));
            for (int k = 0; k < 2; k++) {
                FactionSlot f = new FactionSlot(k);
                rt.submit(PlayerSlot.ADMIN, spawn(rt, CIVIC_CENTRE, f, CENTRES[k]));
                rt.submit(PlayerSlot.ADMIN, spawn(rt, WONDER, f, WONDERS[k]));
            }
        }
        if (wondersStarted && !wondersFrozen && tick >= FREEZE_WONDERS) {
            wondersFrozen = true;
            ScenarioWorld.run(server, "tick freeze");
        }
    }

    private static SpawnBuilding spawn(MatchRuntime rt, TemplateId template, FactionSlot faction, int[] at) {
        return building(
                StrategosServer.get().templates().set(),
                template,
                faction,
                local(rt, at[0], true),
                local(rt, at[1], false));
    }

    /** A finished {@code template} of {@code faction} with its middle at match column ({@code x}, {@code z}). */
    static SpawnBuilding building(TemplateSet templates, TemplateId template, FactionSlot faction, int x, int z) {
        var t = java.util.Objects.requireNonNull(templates.byId(template), template.value());
        var bp = java.util.Objects.requireNonNull(templates.blueprint(t.netIndex()), template.value());
        return new SpawnBuilding(template, faction, x - bp.sizeX() / 2, z - bp.sizeZ() / 2, 0);
    }

    /** The world position of the stained glass a site's owner has over its beacon, packed; none until a site is owned. */
    private static long glassAbove(MatchRuntime rt) {
        var core = rt.core();
        if (core == null) {
            return Long.MIN_VALUE;
        }
        BlockPos origin = rt.space().origin();
        for (WorldEffect e : core.queries().worldClaims()) {
            if (e.state().endsWith("_stained_glass")) {
                return new BlockPos(origin.getX() + e.x(), e.y(), origin.getZ() + e.z()).asLong();
            }
        }
        return Long.MIN_VALUE;
    }

    // ---- the client's side ----

    @Override
    public boolean tick(Minecraft mc, ScenarioContext ctx, int tick) {
        GLFW.glfwSetCursorPos(
                mc.getWindow().getWindow(),
                mc.getWindow().getScreenWidth() / 2.0,
                mc.getWindow().getScreenHeight() / 2.0);
        if (tick == 1) {
            ScenarioWorld.renderDistance(mc, 12);
        }
        RtsMode rts = StrategosClient.rts();
        if (tick >= 20 && tick % 20 == 0 && !rts.active() && StrategosClient.match() != null) {
            rts.enter();
        }
        if (ctx.captureName != null) {
            return false; // the shot comes first
        }
        if (abort || tick > 20 * LIMIT) {
            return fail(ctx, "stuck at step " + step);
        }
        inStep++;
        boolean over = switch (step) {
            case 0 -> ready(mc, rts);
            case 1 -> frame(rts, SITES[0][0], SITES[0][1], SITE_HEIGHT);
            case 2 -> until(siteFrozen, "the site scene to freeze");
            case 3 -> settled(mc, SETTLE);
            case 4 -> shoot(ctx, "m14_sacred_site", this::siteProblem);
            case 5 -> {
                toWonders = true;
                IntegratedServer server = mc.getSingleplayerServer();
                if (server != null) {
                    server.execute(() -> ScenarioWorld.run(server, "tick unfreeze"));
                }
                yield frame(rts, 0, WONDERS[0][1] - 10, WONDER_HEIGHT);
            }
            case 6 -> until(wondersFrozen, "the wonder scene to freeze");
            case 7 -> settled(mc, SETTLE);
            case 8 -> shoot(ctx, "m14_countdown", this::countdownProblem);
            default -> true;
        };
        if (over) {
            step++;
            inStep = 0;
            calm = 0;
            shot = 0;
        }
        return step > 8 && done(ctx);
    }

    private int shot;

    private boolean ready(Minecraft mc, RtsMode rts) {
        boolean ok = StrategosClient.match() != null
                && rts.active()
                && rts.rig() != null
                && mc.levelRenderer.hasRenderedAllSections();
        return limit(ok, "the world and RTS mode");
    }

    private boolean frame(RtsMode rts, double x, double z, double height) {
        var rig = rts.rig();
        if (rig == null) {
            return false;
        }
        rts.centreOn(x + 0.5, z + 0.5);
        rig.zoomTo(height);
        return true;
    }

    private boolean until(boolean condition, String what) {
        return limit(condition, what);
    }

    private boolean limit(boolean ok, String what) {
        if (!ok && inStep > LIMIT * 8) {
            failures.append("no ").append(what).append(" in time; ");
            abort = true;
        }
        return ok;
    }

    /** The level rendered whole for {@code ticks} ticks running, and the camera's ease done. */
    private boolean settled(Minecraft mc, int ticks) {
        calm = mc.levelRenderer.hasRenderedAllSections() ? calm + 1 : 0;
        return calm >= Math.max(ticks, CALM_RENDER) && inStep >= ARRIVE;
    }

    /** A shot of the scene as it stands, and a second {@value #BETWEEN} ticks later as {@code <name>_2}. */
    private boolean shoot(ScenarioContext ctx, String name, java.util.function.Supplier<String> problem) {
        if (shot == 0) {
            String p = problem.get();
            if (p != null) {
                failures.append(name).append(": ").append(p).append("; ");
            }
            ctx.capture(name);
            shot = 1;
            inStep = 0;
            return false;
        }
        if (shot == 1 && inStep >= BETWEEN) {
            ctx.capture(name + "_2");
            shot = 2;
            return false;
        }
        return shot == 2;
    }

    /** The glass over the beacon is a stained glass: the site is owned, the beam has its colour. */
    private @Nullable String siteProblem() {
        Minecraft mc = Minecraft.getInstance();
        long packed = glass;
        if (packed == Long.MIN_VALUE || mc.level == null) {
            return "no site owned at the freeze: no stained glass claimed over a beacon";
        }
        var block = mc.level.getBlockState(BlockPos.of(packed)).getBlock();
        String id = BuiltInRegistries.BLOCK.getKey(block).getPath();
        return id.endsWith("_stained_glass") ? null : "the block over the beacon is " + id + ", not stained glass";
    }

    /** Both countdowns are on the client: ours (we are the holder) and the rival's. */
    private @Nullable String countdownProblem() {
        var banners = StrategosClient.model().countdowns();
        if (banners.size() != 2) {
            return "the client shows " + banners.size() + " countdowns, not 2";
        }
        boolean ours = banners.stream().anyMatch(c -> c.holder() == OWN.value());
        boolean theirs = banners.stream().anyMatch(c -> c.holder() == RIVAL.value());
        return ours && theirs ? null : "the banners are not one for each faction: " + banners;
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
