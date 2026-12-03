package dev.strategos.devtools;

import dev.strategos.core.client.camera.CameraRig;
import dev.strategos.core.client.hud.CommandCard;
import dev.strategos.core.content.Blueprint;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.content.UnitTemplate;
import dev.strategos.core.port.MetricsSink;
import dev.strategos.core.protocol.BuildingState;
import dev.strategos.core.protocol.MatchJoin;
import dev.strategos.core.protocol.Move;
import dev.strategos.core.protocol.SpawnBuilding;
import dev.strategos.core.protocol.SpawnUnits;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.sim.DiplomacySetup;
import dev.strategos.core.sim.MatchQueries;
import dev.strategos.core.sim.PlayRules;
import dev.strategos.core.sim.UnitView;
import dev.strategos.core.sim.diplomacy.DiplomacyState;
import dev.strategos.mod.StrategosServer;
import dev.strategos.mod.client.StrategosClient;
import dev.strategos.mod.client.StrategosClientConfig;
import dev.strategos.mod.client.rts.RtsMode;
import dev.strategos.mod.entity.UnitEntity;
import dev.strategos.mod.server.command.StrategosCommands;
import dev.strategos.mod.server.match.MatchOptions;
import dev.strategos.mod.server.match.MatchRuntime;
import dev.strategos.mod.server.match.MatchSource;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.BiConsumer;
import java.util.function.Predicate;
import net.minecraft.client.Minecraft;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.levelgen.Heightmap;
import org.jspecify.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

/**
 * M8's goldens (T12, FOW-03.4): two static scenes under fog with locked 2v1 teams (faction 0 allied with faction 1
 * against faction 2). Scene one ({@code m8_shared_shroud}): the viewer sees both its own western base and its ally's
 * north-eastern base through shared team vision while the enemy's south-eastern base stays dark. Scene two
 * ({@code m8_minimap_ghosts}): the viewer's horseman scouts the enemy's south-eastern civic centre and barracks and
 * rides home; the last-seen building ghosts remain on the minimap under explored shroud. Each scene is shot twice, ten
 * ticks apart ({@code <name>_2}).
 */
final class M8GoldensScenario implements Scenario {
    static final int MINUTES = 3;

    private static final TemplateId CIVIC_CENTRE = new TemplateId("strategos:building/civic_centre");
    private static final TemplateId BARRACKS = new TemplateId("strategos:building/barracks");
    private static final TemplateId HORSEMAN = new TemplateId("strategos:unit/horseman");
    private static final FactionSlot OWN = new FactionSlot(0);
    private static final FactionSlot ALLY = new FactionSlot(1);
    private static final FactionSlot ENEMY = new FactionSlot(2);

    private static final int SIZE = 128;
    private static final double OWN_X = -34;
    private static final double OWN_Z = 0;
    private static final double HOME_X = -24;
    private static final double HOME_Z = 0;
    private static final double ALLY_X = 24;
    private static final double ALLY_Z = -32;
    private static final double ENEMY_X = 24;
    private static final double ENEMY_Z = 28;
    private static final double ENEMY_BARRACKS_X = 10;
    private static final double ENEMY_BARRACKS_Z = 28;
    private static final double SCOUT_TARGET_X = 14;
    private static final double SCOUT_TARGET_Z = 18;
    private static final double THERE = 5;

    private static final int SETTLE = 50;
    private static final int ARRIVE = 20;
    private static final int BETWEEN = 10;
    private static final int LIMIT = 600;
    private static final int SPRINT_LIMIT = 6_000;
    private static final int CALM_RENDER = 20;
    private static final int CALM_WORLD = 60;
    private static final int IDLE_STEPS = 8;

    @FunctionalInterface
    private interface Step {
        boolean run(Minecraft mc, ScenarioContext ctx);
    }

    private final StringBuilder failures = new StringBuilder();
    private volatile @Nullable MatchRuntime match;
    private volatile int scout = -1;
    /** 0 idle, 1 riding out to enemy base, 2 riding home, 3 home and frozen. */
    private volatile int ride;

    private volatile boolean freezeOnIdle;
    private volatile boolean frozenIdle;
    private int idleSteps;

    private boolean abort;
    private List<Step> steps = List.of();
    private int at;
    private int inStep;
    private int calm;
    private int lastHash;

    @Override
    public String name() {
        return "m8_goldens";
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
        MatchRuntime rt = StrategosServer.get()
                .matches()
                .create(
                        level,
                        StrategosCommands.spaceAround(level, new BlockPos(0, y, 0), SIZE, SIZE),
                        new MatchOptions(
                                8L,
                                3,
                                false,
                                MatchSource.GAMETEST,
                                null,
                                MetricsSink.none(),
                                y,
                                null,
                                PlayRules.DEFAULTS));
        rt.initializeDiplomacy(new DiplomacySetup(
                DiplomacyState.identity(3).withTeam(ALLY, 0).lockTeams().snapshot()));
        var space = rt.space();
        ScenarioWorld.run(
                server,
                "forceload add " + space.origin().getX() + " " + space.origin().getZ()
                        + " " + (space.origin().getX() + space.sizeX() - 1) + " "
                        + (space.origin().getZ() + space.sizeZ() - 1));
        match = rt;
        rt.addListener(out -> {
            if (out.tick() == 1) {
                StrategosServer.get().matches().join(rt, player.getUUID(), new PlayerSlot(0));
                StrategosServer.get().commanders().enter(player, rt);
                StrategosServer.get().net().joined(rt, player, new PlayerSlot(0));
            }
            onStep(server, rt);
        });
        double back = CameraRig.DEFAULT_HEIGHT / Math.tan(Math.toRadians(CameraRig.DEFAULT_PITCH));
        player.connection.teleport(0.5, y + CameraRig.DEFAULT_HEIGHT, -back, 0, 55);
    }

    private void onStep(IntegratedServer server, MatchRuntime rt) {
        if (ride == 1 || ride == 2) {
            var core = rt.core();
            UnitView u = core == null || scout < 0 ? null : core.queries().unit(scout);
            if (u != null) {
                Vec2d goal = ride == 1 ? local(rt, SCOUT_TARGET_X, SCOUT_TARGET_Z) : local(rt, HOME_X, HOME_Z);
                if (Math.hypot(u.x() - goal.x(), u.z() - goal.z()) <= THERE) {
                    if (ride == 1
                            && core.buildingMemory(OWN).buildings().stream()
                                            .filter(b -> b.owner() == ENEMY.value())
                                            .count()
                                    >= 2) {
                        ride = 2;
                        rt.submit(PlayerSlot.ADMIN, Move.replace(UnitSet.of(scout), local(rt, HOME_X, HOME_Z)));
                    } else if (ride == 2) {
                        ride = 3;
                        ScenarioWorld.run(server, "tick sprint stop");
                        ScenarioWorld.run(server, "tick freeze");
                    }
                }
            }
        }
        if (freezeOnIdle) {
            idleSteps = StrategosServer.get().writer().pending(server.overworld()) == 0 ? idleSteps + 1 : 0;
            if (idleSteps >= IDLE_STEPS) {
                freezeOnIdle = false;
                ScenarioWorld.run(server, "tick freeze");
                frozenIdle = true;
            }
        }
    }

    private static void spawnInitial(MatchRuntime rt) {
        place(rt, CIVIC_CENTRE, OWN, OWN_X, OWN_Z);
        place(rt, CIVIC_CENTRE, ALLY, ALLY_X, ALLY_Z);
        place(rt, CIVIC_CENTRE, ENEMY, ENEMY_X, ENEMY_Z);
        place(rt, BARRACKS, ENEMY, ENEMY_BARRACKS_X, ENEMY_BARRACKS_Z);
        rt.submit(PlayerSlot.ADMIN, new SpawnUnits(HORSEMAN, OWN, local(rt, HOME_X, HOME_Z), 1, 0));
    }

    private static void place(MatchRuntime rt, TemplateId template, FactionSlot faction, double x, double z) {
        TemplateSet templates = StrategosServer.get().templates().set();
        UnitTemplate t = Objects.requireNonNull(templates.byId(template), template.value());
        Blueprint bp = Objects.requireNonNull(templates.blueprint(t.netIndex()), template.value());
        int cornerX = (int) Math.floor(rt.space().localX(x)) - bp.sizeX() / 2;
        int cornerZ = (int) Math.floor(rt.space().localZ(z)) - bp.sizeZ() / 2;
        rt.submit(PlayerSlot.ADMIN, new SpawnBuilding(template, faction, cornerX, cornerZ, 0));
    }

    private static Vec2d local(MatchRuntime rt, double worldX, double worldZ) {
        return new Vec2d(rt.space().localX(worldX), rt.space().localZ(worldZ));
    }

    private static int scoutOf(MatchQueries q) {
        for (int handle : q.unitHandlesOf(OWN)) {
            UnitView u = q.unit(handle);
            if (u != null && u.template().equals(HORSEMAN)) {
                return handle;
            }
        }
        return -1;
    }

    @Override
    public boolean tick(Minecraft mc, ScenarioContext ctx, int tick) {
        RtsMode rts = StrategosClient.rts();
        GLFW.glfwSetCursorPos(
                mc.getWindow().getWindow(),
                mc.getWindow().getScreenWidth() / 2.0,
                mc.getWindow().getScreenHeight() / 2.0);
        if (tick == 1) {
            ScenarioWorld.renderDistance(mc, 12);
            StrategosClientConfig.INSTANCE.seenHints.set(List.of("first_order", "idle_worker", "build_house"));
            steps = scenes();
            at = 0;
            inStep = 0;
        }
        if (tick >= 20 && tick % 20 == 0 && !rts.active() && StrategosClient.match() != null) {
            rts.enter();
        }
        if (ctx.captureName != null) {
            return false;
        }
        if (abort || tick > 30_000) {
            return fail(ctx, "stuck at step " + at);
        }
        if (at >= steps.size()) {
            return done(ctx);
        }
        inStep++;
        if (steps.get(at).run(mc, ctx)) {
            at++;
            inStep = 0;
        }
        return false;
    }

    private List<Step> scenes() {
        List<Step> s = new ArrayList<>();
        s.add(until("RTS mode in the M8 fog world", LIMIT, mc -> {
            RtsMode rts = StrategosClient.rts();
            return rts.active()
                    && rts.view() != null
                    && rts.rig() != null
                    && StrategosClient.model().visionCellsX() > 0
                    && rendered(mc);
        }));
        s.add(act((mc, ctx) -> frame(0, 0, CameraRig.DEFAULT_HEIGHT)));
        s.add(until("camera at fixed origin", LIMIT, mc -> cameraAt(mc, 0, 0)));
        s.add(act((mc, ctx) -> onServer(mc, (server, rt) -> spawnInitial(rt))));
        s.add(until(
                "own and allied centres and scout",
                LIMIT,
                mc -> StrategosClient.model().buildings().size() >= 2 && bodies(mc, HOME_X, HOME_Z) >= 1));
        s.add(act((mc, ctx) -> onServer(mc, (server, rt) -> {
            var core = rt.core();
            scout = core == null ? -1 : scoutOf(core.queries());
        })));
        s.add(until("complete minimap terrain chunks", LIMIT, M8GoldensScenario::mapChunksReady));
        freeze(s);
        // Scene 1: shared team vision + shroud over unexplored enemy corner.
        s.add(act((mc, ctx) -> frame(0, -6, CameraRig.MAX_HEIGHT)));
        s.add(wait(SETTLE));
        s.add(act((mc, ctx) -> {
            var model = StrategosClient.model();
            int explored = cells(model.exploredBits());
            int visible = cells(model.visibleBits());
            int total = model.visionCellsX() * model.visionCellsZ();
            ctx.result.addProperty("sharedExploredCells", explored);
            ctx.result.addProperty("sharedVisibleCells", visible);
            ctx.result.addProperty("totalCells", total);
            check(
                    visible > 0 && explored >= visible && explored < total,
                    "shared vision invalid: " + explored + " explored, " + visible + " visible of " + total);
            check(
                    model.buildingMemory().isEmpty(),
                    "unexpected enemy ghost before scouting: "
                            + model.buildingMemory().size());
        }));
        shoot(s, "m8_shared_shroud");

        // Scene 2: scout spots enemy buildings and returns home -> minimap ghosts remain under explored shroud.
        s.add(act((mc, ctx) -> onServer(mc, (server, rt) -> {
            if (scout < 0) {
                failures.append("no scout handle; ");
                abort = true;
                return;
            }
            ride = 1;
            rt.submit(PlayerSlot.ADMIN, Move.replace(UnitSet.of(scout), local(rt, SCOUT_TARGET_X, SCOUT_TARGET_Z)));
            ScenarioWorld.run(server, "tick unfreeze");
            ScenarioWorld.run(server, "tick sprint 1000000");
        })));
        s.add(until("the scout's round trip to enemy base", SPRINT_LIMIT, mc -> ride == 3));
        settle(s);
        s.add(act((mc, ctx) -> frame(HOME_X, HOME_Z, 24)));
        s.add(wait(SETTLE));
        s.add(until("minimap ready with building ghosts", LIMIT, mc -> {
            var model = StrategosClient.model();
            return StrategosClient.hud().minimapPixel(SIZE / 2, SIZE / 2) != 0
                    && !model.buildingMemory().isEmpty();
        }));
        s.add(act((mc, ctx) -> {
            var model = StrategosClient.model();
            int ghosts = model.buildingMemory().size();
            int explored = cells(model.exploredBits());
            int visible = cells(model.visibleBits());
            ctx.result.addProperty("ghostCount", ghosts);
            ctx.result.addProperty("trailExploredCells", explored);
            ctx.result.addProperty("trailVisibleCells", visible);
            check(ghosts >= 2, "expected >= 2 enemy building ghosts on minimap, got " + ghosts);
            check(explored > visible, "expected explored shroud after scout return");
        }));
        shoot(s, "m8_minimap_ghosts");
        return s;
    }

    private Step wait(int ticks) {
        return (mc, ctx) -> inStep >= ticks;
    }

    private static Step act(BiConsumer<Minecraft, ScenarioContext> action) {
        return (mc, ctx) -> {
            action.accept(mc, ctx);
            return true;
        };
    }

    private Step until(String what, int limit, Predicate<Minecraft> done) {
        return (mc, ctx) -> {
            if (done.test(mc)) {
                return true;
            }
            if (inStep > limit) {
                failures.append("no ")
                        .append(what)
                        .append(" within ")
                        .append(limit)
                        .append(" ticks; ");
                abort = true;
            }
            return false;
        };
    }

    private void shoot(List<Step> s, String name) {
        s.add(act((mc, ctx) -> calm = 0));
        s.add(until("the level renderer to be done for " + name, LIMIT, mc -> {
            calm = mc.levelRenderer.hasRenderedAllSections() ? calm + 1 : 0;
            return calm >= CALM_RENDER;
        }));
        s.add(act((mc, ctx) -> {
            RtsGoldensScenario.pinBodies(mc);
            ctx.capture(name);
        }));
        s.add(wait(BETWEEN));
        s.add(act((mc, ctx) -> {
            RtsGoldensScenario.pinBodies(mc);
            ctx.capture(name + "_2");
        }));
    }

    private void freeze(List<Step> s) {
        s.add(act((mc, ctx) -> {
            idleSteps = 0;
            frozenIdle = false;
            freezeOnIdle = true;
        }));
        s.add(until("the writer idle and the server frozen", 2 * LIMIT, mc -> frozenIdle));
        settle(s);
    }

    private void settle(List<Step> s) {
        s.add(act((mc, ctx) -> {
            calm = 0;
            lastHash = 0;
        }));
        s.add(until("the client to settle", 2 * LIMIT, mc -> {
            int hash = minimapHash();
            boolean still = hash == lastHash
                    && mc.levelRenderer.hasRenderedAllSections()
                    && allBuilt()
                    && StrategosClient.hud().minimapPixel(1, 1) != 0;
            lastHash = hash;
            calm = still ? calm + 1 : 0;
            return calm >= CALM_WORLD;
        }));
        s.add(wait(ARRIVE));
    }

    private static boolean cameraAt(Minecraft mc, double x, double z) {
        var rig = StrategosClient.rts().rig();
        var player = mc.player;
        if (rig == null || player == null) return false;
        return Math.hypot(rig.focusX() - x, rig.focusZ() - z) < 0.5
                && Math.hypot(
                                player.getX() - rig.pose().x(),
                                player.getZ() - rig.pose().z())
                        < 0.5;
    }

    private static boolean mapChunksReady(Minecraft mc) {
        var join = StrategosClient.match();
        var level = mc.level;
        if (join == null || level == null) return false;
        for (int x = join.originX() >> 4; x <= (join.originX() + join.sizeX() - 1) >> 4; x++) {
            for (int z = join.originZ() >> 4; z <= (join.originZ() + join.sizeZ() - 1) >> 4; z++) {
                if (!level.getChunkSource().hasChunk(x, z)) return false;
            }
        }
        return true;
    }

    private static boolean allBuilt() {
        for (BuildingState.Entry e : StrategosClient.model().buildings()) {
            if (e.state() != CommandCard.COMPLETE) {
                return false;
            }
        }
        return true;
    }

    private static int minimapHash() {
        MatchJoin join = StrategosClient.match();
        int h = 1;
        if (join != null) {
            for (int z = 0; z < join.sizeZ(); z += 4) {
                for (int x = 0; x < join.sizeX(); x += 4) {
                    h = 31 * h + StrategosClient.hud().minimapPixel(x, z);
                }
            }
        }
        return h;
    }

    private void onServer(Minecraft mc, BiConsumer<IntegratedServer, MatchRuntime> work) {
        IntegratedServer server = mc.getSingleplayerServer();
        MatchRuntime rt = match;
        if (server == null || rt == null) {
            failures.append("no server or match to work on; ");
            abort = true;
            return;
        }
        server.execute(() -> work.accept(server, rt));
    }

    private static boolean rendered(Minecraft mc) {
        return mc.level != null && mc.levelRenderer.hasRenderedAllSections();
    }

    private static void frame(double x, double z, double height) {
        RtsMode rts = StrategosClient.rts();
        var rig = Objects.requireNonNull(rts.rig());
        rts.centreOn(x, z);
        rig.zoomTo(height);
    }

    private static int cells(long[] bits) {
        int n = 0;
        for (long word : bits) {
            n += Long.bitCount(word);
        }
        return n;
    }

    private static int bodies(Minecraft mc, double x, double z) {
        int n = 0;
        if (mc.level != null) {
            for (Entity e : mc.level.entitiesForRendering()) {
                if (e instanceof UnitEntity && Math.abs(e.getX() - x) < 12 && Math.abs(e.getZ() - z) < 12) {
                    n++;
                }
            }
        }
        return n;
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
        ctx.result.addProperty("step", at);
        ctx.result.addProperty("ok", f.isEmpty());
        return true;
    }
}
