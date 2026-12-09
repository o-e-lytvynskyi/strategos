package dev.strategos.devtools;

import dev.strategos.core.client.camera.CameraRig;
import dev.strategos.core.client.hud.HudLayout;
import dev.strategos.core.client.hud.HudTheme;
import dev.strategos.core.client.tutorial.TutorialProgress.Step;
import dev.strategos.core.protocol.FullSetup;
import dev.strategos.core.protocol.MatchJoin;
import dev.strategos.core.protocol.MatchStateMsg;
import dev.strategos.core.protocol.SetAi;
import dev.strategos.core.protocol.SkirmishSetup;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.Victory;
import dev.strategos.core.sim.CommandEnvelope;
import dev.strategos.core.sim.MatchLifecycle;
import dev.strategos.core.sim.PlayRules;
import dev.strategos.core.sim.ai.StrategyScript;
import dev.strategos.mod.StrategosServer;
import dev.strategos.mod.client.StrategosClient;
import dev.strategos.mod.client.menu.ArenaWorldLauncher;
import dev.strategos.mod.client.menu.SkirmishScreen;
import dev.strategos.mod.client.rts.RtsScreen;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.util.Mth;
import net.minecraft.world.level.levelgen.Heightmap;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.jspecify.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

/** M12 L4 evidence through the production title menu, arena launch, RTS screen and match payloads. */
final class M12AcceptanceScenario implements Scenario {
    static final String FULL_SETUP = "m12_full_setup";
    static final String TUTORIAL = "m12_tutorial";
    private static final String SKIRMISH = "strategos.skirmish.";
    private static final String PRESET = "L4 mainland";
    private static final int SIZE = 256;
    private static final long SEED = 17L;
    /** Vanilla displays the last preparation action-bar message for 60 client GUI ticks. */
    private static final int PREPARATION_MESSAGE_TICKS = 60;

    private static final int TERRAIN_SETTLE_TICKS = 10;
    /** Two complete 256-square minimap sweeps and its throttled texture upload. */
    private static final int MINIMAP_SETTLE_TICKS = 160;

    private static final int ZOOM_SETTLE_TICKS = 32;
    private static final long EXPECTED_TUTORIAL_SEED = 42L;
    private static final long FIRST_CAPTURE_TICK = 80;
    private static final int TUTORIAL_PROBE_TICKS = 10;
    private static final long TUTORIAL_RESUMED_TICK = FIRST_CAPTURE_TICK + TUTORIAL_PROBE_TICKS;
    /** Three workers, two infantry, three sheep and one practice opponent. */
    private static final int TUTORIAL_BODIES = 9;

    private enum Menu {
        TITLE,
        MAP,
        RULES,
        SLOTS,
        PRESETS,
        RESTORE,
        START
    }

    private enum Guide {
        FIRST_HINT,
        FIRST_HINT_CAPTURED,
        PAUSING,
        ZOOMING,
        PAUSED_HINT,
        RESUMING,
        NEXT_HINT,
        DONE
    }

    private final boolean tutorial;
    private Menu menu = Menu.TITLE;
    private Guide guide = Guide.FIRST_HINT;
    private boolean inspecting;
    private boolean showingMatch;
    private volatile @Nullable String setupInspection;
    private int runningAt = -1;
    private int terrainReadyTicks;
    private int setupTrackingTicks;
    private int setupTrackedBodies;
    private long setupMinimapHash;
    private int setupMinimapTicks;
    private double initialHeight;
    private int zoomTick;
    private final Consumer<ServerTickEvent.Post> captureClock = this::tickCaptureClock;
    private volatile @Nullable String clockFailure;
    private volatile long frozenMatchTick = -1;
    private long captureSeed;
    private long frozenStateHash;
    private volatile boolean tutorialPauseChecked;
    private volatile long tutorialResumedTick = -1;
    private long tutorialResumedHash;
    private int tutorialPauseSteps = -1;
    private boolean tutorialResumeStarted;
    private int tutorialTrackingTicks;

    M12AcceptanceScenario(boolean tutorial) {
        this.tutorial = tutorial;
        if (!tutorial) {
            // The runner creates the scenario on its first client tick, before the shared panorama draws.
            Minecraft.getInstance().options.panoramaSpeed().set(0.0);
        }
    }

    @Override
    public String name() {
        return tutorial ? TUTORIAL : FULL_SETUP;
    }

    @Override
    public String worldName() {
        return ArenaWorldLauncher.WORLD;
    }

    @Override
    public boolean prepareTitle(Minecraft mc, ScenarioContext ctx) {
        try {
            if (menu == Menu.TITLE) {
                if (!(mc.screen instanceof TitleScreen title)) {
                    throw new IllegalStateException("the title screen is missing");
                }
                if (tutorial) {
                    require(button(title, "strategos.tutorial.button").active, "Tutorial is disabled");
                    return true;
                }
                GLFW.glfwSetCursorPos(mc.getWindow().getWindow(), 2, 2);
                press(title, SKIRMISH + "button");
                menu = Menu.MAP;
                return false;
            }
            if (ctx.captureName != null) {
                return false;
            }
            if (!(mc.screen instanceof SkirmishScreen setup)) {
                throw new IllegalStateException("Skirmish did not open the setup screen");
            }
            return prepareSetup(setup, ctx);
        } catch (IllegalStateException failure) {
            return fail(ctx, "title: " + failure.getMessage());
        }
    }

    private boolean prepareSetup(SkirmishScreen setup, ScenarioContext ctx) {
        switch (menu) {
            case MAP -> {
                click(setup, cycle(setup, "map"));
                expectChoice(setup, "map", FullSetup.MapKind.MAINLAND);
                click(setup, cycle(setup, "size"));
                click(setup, cycle(setup, "size"));
                expectChoice(setup, "size", SIZE);
                click(setup, cycle(setup, "victory"));
                expectChoice(setup, "victory", Victory.CIVIC_CENTRE);
                var victory = cycle(setup, "victory");
                require(
                        Minecraft.getInstance().font.width(victory.getMessage()) <= victory.getWidth() - 8,
                        "the victory label is clipped");
                replaceText(setup, "seed", "bad");
                require(!button(setup, SKIRMISH + "start").active, "Start accepted an invalid seed");
                replaceText(setup, "seed", Long.toString(SEED));
                require(button(setup, SKIRMISH + "start").active, "Start rejected the valid generated setup");
                captureSetup(setup, ctx, "m12_setup_map");
                menu = Menu.RULES;
            }
            case RULES -> {
                press(setup, SKIRMISH + "page.rules");
                click(setup, cycle(setup, "visibility"));
                click(setup, cycle(setup, "daynight"));
                expectRules(setup);
                captureSetup(setup, ctx, "m12_setup_rules");
                menu = Menu.SLOTS;
            }
            case SLOTS -> {
                press(setup, SKIRMISH + "page.slots");
                click(setup, cycle(setup, "slot"));
                expectChoice(setup, "slot", 1);
                click(setup, cycle(setup, "level"));
                expectChoice(setup, "level", SkirmishSetup.Level.HARD);
                expectChoice(setup, "personality", "random");
                require(cycle(setup, "personality").active, "the personality selector is disabled");
                click(setup, cycle(setup, "personality"));
                click(setup, cycle(setup, "personality"));
                expectChoice(setup, "personality", "aggressive");
                require(button(setup, SKIRMISH + "start").active, "Start rejected a pinned personality");
                captureSetup(setup, ctx, "m12_setup_slots");
                menu = Menu.PRESETS;
            }
            case PRESETS -> {
                press(setup, SKIRMISH + "page.presets");
                replaceText(setup, "preset_name", PRESET);
                press(setup, SKIRMISH + "save_preset");
                expectChoice(setup, "preset", PRESET);
                captureSetup(setup, ctx, "m12_setup_presets");
                menu = Menu.RESTORE;
            }
            case RESTORE -> {
                press(setup, SKIRMISH + "page.map");
                expectMap(setup);
                replaceText(setup, "seed", "1");
                press(setup, SKIRMISH + "page.rules");
                expectRules(setup);
                press(setup, SKIRMISH + "page.slots");
                expectChoice(setup, "level", SkirmishSetup.Level.HARD);
                expectChoice(setup, "personality", "aggressive");
                click(setup, cycle(setup, "personality"));
                press(setup, SKIRMISH + "page.presets");
                expectChoice(setup, "preset", PRESET);
                press(setup, SKIRMISH + "load_preset");
                expectMap(setup);
                press(setup, SKIRMISH + "page.slots");
                click(setup, cycle(setup, "slot"));
                expectChoice(setup, "level", SkirmishSetup.Level.HARD);
                expectChoice(setup, "personality", "aggressive");
                menu = Menu.START;
            }
            case START -> {
                require(button(setup, SKIRMISH + "start").active, "Start is disabled after loading the preset");
                return true;
            }
            case TITLE -> throw new IllegalStateException("the setup screen was reached before the title");
        }
        return false;
    }

    private static void captureSetup(SkirmishScreen screen, ScenarioContext ctx, String name) {
        screen.setFocused(null); // omit the blinking edit cursor from the evidence
        ctx.capture(name);
    }

    @Override
    public boolean openWorld(Minecraft mc) {
        Screen screen = mc.screen;
        if (screen == null) {
            throw new IllegalStateException("the launch screen disappeared");
        }
        GLFW.glfwSetCursorPos(
                mc.getWindow().getWindow(),
                mc.getWindow().getScreenWidth() / 2.0,
                mc.getWindow().getScreenHeight() / 2.0);
        NeoForge.EVENT_BUS.addListener(ServerTickEvent.Post.class, captureClock);
        try {
            press(screen, tutorial ? "strategos.tutorial.button" : SKIRMISH + "start");
        } catch (RuntimeException error) {
            NeoForge.EVENT_BUS.unregister(captureClock);
            throw error;
        }
        return true;
    }

    @Override
    public boolean tick(Minecraft mc, ScenarioContext ctx, int tick) {
        String failure = clockFailure;
        if (failure != null) {
            NeoForge.EVENT_BUS.unregister(captureClock);
            return fail(ctx, "capture clock: " + failure);
        }
        if (ctx.captureName != null) {
            return false;
        }
        MatchJoin join = StrategosClient.match();
        MatchStateMsg state = StrategosClient.state();
        var rts = StrategosClient.rts();
        CameraRig rig = rts.rig();
        if (join == null
                || state == null
                || state.matchId() != join.matchId()
                || !(mc.screen instanceof RtsScreen screen)
                || !rts.active()
                || rig == null
                || rts.view() == null) {
            terrainReadyTicks = 0;
            setupTrackingTicks = 0;
            return false;
        }
        if (runningAt < 0 && state.lifecycle() == MatchStateMsg.Lifecycle.RUNNING) {
            runningAt = tick;
        }
        terrainReadyTicks = terrainRendered(mc, join, rig) ? terrainReadyTicks + 1 : 0;
        boolean captureReady = runningAt >= 0
                && tick - runningAt >= PREPARATION_MESSAGE_TICKS
                && terrainReadyTicks >= TERRAIN_SETTLE_TICKS;
        try {
            if (tutorial) {
                return tutorialTick(mc, ctx, screen, state.lifecycle(), rig, tick, captureReady);
            }
            if (state.lifecycle() != MatchStateMsg.Lifecycle.RUNNING || frozenMatchTick < 0) {
                return false;
            }
            require(
                    join.slot().value() == 0 && join.factions() == 2 && join.sizeX() == SIZE && join.sizeZ() == SIZE,
                    "the client joined with the wrong seat, factions or dimensions");
            if (!inspecting) {
                IntegratedServer server = mc.getSingleplayerServer();
                if (server == null) {
                    throw new IllegalStateException("the integrated server is missing");
                }
                inspecting = true;
                server.execute(() -> inspect(server, join.matchId()));
            }
            String evidence = setupInspection;
            if (evidence == null) {
                return false;
            }
            require(evidence.isEmpty(), evidence);
            if (!showingMatch) {
                int bodies = RtsGoldensScenario.bodies(mc);
                boolean trackingReady = clientFrozen(mc) && bodies > 0 && bodies == setupTrackedBodies;
                setupTrackedBodies = bodies;
                setupTrackingTicks = trackingReady ? setupTrackingTicks + 1 : 0;
                if (!captureReady || setupTrackingTicks < TERRAIN_SETTLE_TICKS || !setupMinimapReady()) {
                    return false;
                }
                RtsGoldensScenario.pinBodies(mc);
                showingMatch = true;
                ctx.capture("m12_setup_running");
                return false;
            }
            NeoForge.EVENT_BUS.unregister(captureClock);
            ctx.result.addProperty("map", "strategos:generated/mainland");
            ctx.result.addProperty("seed", captureSeed);
            ctx.result.addProperty("size", SIZE);
            ctx.result.addProperty("frozenAtMatchTick", frozenMatchTick);
            ctx.result.addProperty("frozenStateHash", Long.toUnsignedString(frozenStateHash, 16));
            ctx.result.addProperty("minimapHash", Long.toUnsignedString(setupMinimapHash, 16));
            ctx.result.addProperty("minimapStableTicks", setupMinimapTicks);
            return true;
        } catch (IllegalStateException error) {
            NeoForge.EVENT_BUS.unregister(captureClock);
            return fail(ctx, "match: " + error.getMessage());
        }
    }

    /** The render queue can be empty while the arena chunks are still in transit to the client. */
    private static boolean terrainRendered(Minecraft mc, MatchJoin join, CameraRig rig) {
        var level = mc.level;
        int x = Mth.floor(rig.focusX());
        int z = Mth.floor(rig.focusZ());
        if (level == null
                || x < join.originX()
                || x >= join.originX() + join.sizeX()
                || z < join.originZ()
                || z >= join.originZ() + join.sizeZ()
                || !level.hasChunk(x >> 4, z >> 4)
                || StrategosClient.model().visionCellsX() == 0) {
            return false;
        }
        int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z) - 1;
        BlockPos surface = new BlockPos(x, y, z);
        return y >= join.minY()
                && y <= join.maxY()
                && !level.getBlockState(surface).isAir()
                && mc.levelRenderer.isSectionCompiled(surface)
                && mc.levelRenderer.hasRenderedAllSections()
                && mc.levelRenderer.countRenderedSections() > 0;
    }

    /** Read the authoritative state on the integrated server thread, for the same match the client joined. */
    private void inspect(IntegratedServer server, int joinedMatch) {
        try {
            var seat = StrategosServer.get()
                    .matches()
                    .seatOf(ScenarioWorld.player(server).getUUID());
            if (seat == null) {
                throw new IllegalStateException("the server did not seat the player");
            }
            var match = seat.match();
            require(
                    seat.slot().value() == 0
                            && match.id().value() == joinedMatch
                            && match.lifecycle() == MatchLifecycle.RUNNING,
                    "the server seat or match lifecycle is wrong");
            var map = match.map();
            require(
                    map != null && map.toString().equals("strategos:generated/mainland"),
                    "the server did not launch generated Mainland");
            var core = match.core();
            if (core == null) {
                throw new IllegalStateException("the server match has no simulation");
            }
            var q = core.queries();
            var cfg = q.config();
            require(
                    cfg.seed() == SEED
                            && cfg.factions() == 2
                            && match.space().sizeX() == SIZE
                            && match.space().sizeZ() == SIZE,
                    "the server seed, faction count or dimensions are wrong");
            PlayRules rules = cfg.rules().play();
            require(
                    rules.victory().equals(Victory.CIVIC_CENTRE)
                            && rules.explored()
                            && !rules.revealMap()
                            && rules.dayNight(),
                    "the server rules are " + rules);
            require(
                    q.diplomacy().teamsLocked()
                            && q.diplomacy().teamOf(new FactionSlot(0)) == 0
                            && q.diplomacy().teamOf(new FactionSlot(1)) == 1,
                    "the server teams are wrong");
            var computers = core.journal().nonEmptyTicks().stream()
                    .flatMap(inputs -> inputs.events().stream())
                    .filter(event -> event instanceof CommandEnvelope command && command.command() instanceof SetAi)
                    .map(event -> (SetAi) ((CommandEnvelope) event).command())
                    .toList();
            FactionSlot opponent = new FactionSlot(1);
            require(
                    computers.size() == 1 && computers.getFirst().faction().equals(opponent),
                    "the server did not journal one strategy for the opponent");
            var saved = core.snapshot().play().ai();
            require(
                    saved.size() == 1
                            && saved.getFirst()
                                    .script()
                                    .equals(computers.getFirst().script()),
                    "the active AI script differs from the journal");
            var script = StrategyScript.parse(saved.getFirst().script());
            require(
                    script.level().name().equals("hard") && script.personality().equals("aggressive"),
                    "the journaled strategy did not retain Hard and Aggressive");
            require(
                    q.computerStyle(opponent).personality().equals("aggressive"),
                    "the opponent did not play the pinned personality");
            require(
                    match.tick() == FIRST_CAPTURE_TICK
                            && server.tickRateManager().isFrozen(),
                    "the integrated server did not hold the setup match at the capture tick");
            setupInspection = "";
        } catch (RuntimeException failure) {
            setupInspection = failure.toString();
        }
    }

    /** Freeze the first running frame at an exact core tick, independently of client startup. */
    private void tickCaptureClock(ServerTickEvent.Post event) {
        if (clockFailure != null
                || (!tutorial && frozenMatchTick >= 0)
                || tutorialResumedTick >= 0
                || !(event.getServer() instanceof IntegratedServer server)) {
            return;
        }
        var strategos = StrategosServer.getOrNull();
        if (strategos == null || server.getPlayerList().getPlayers().isEmpty()) {
            return;
        }
        var seat = strategos.matches().seatOf(ScenarioWorld.player(server).getUUID());
        if (seat == null) {
            return;
        }
        var match = seat.match();
        var core = match.core();
        if (core == null) {
            return;
        }
        var rate = server.tickRateManager();
        long tick = match.tick();
        try {
            if (frozenMatchTick < 0) {
                require(tick <= FIRST_CAPTURE_TICK, "missed the first capture tick: " + tick);
                if (tick == FIRST_CAPTURE_TICK) {
                    require(match.lifecycle() == MatchLifecycle.RUNNING, "the match was not running at capture");
                    captureSeed = core.queries().config().seed();
                    long expectedSeed = tutorial ? EXPECTED_TUTORIAL_SEED : SEED;
                    require(captureSeed == expectedSeed, "the match used seed " + captureSeed);
                    frozenStateHash = core.stateHash();
                    rate.setFrozen(true);
                    frozenMatchTick = tick;
                }
            } else if (match.lifecycle() == MatchLifecycle.PAUSED) {
                require(tick == frozenMatchTick, "the tutorial advanced while paused: " + tick);
                if (tutorialPauseSteps < 0) {
                    require(rate.stepGameIfPaused(TUTORIAL_PROBE_TICKS), "the paused engine could not step");
                    tutorialPauseSteps = 0;
                } else if (!tutorialPauseChecked
                        && rate.runsNormally()
                        && ++tutorialPauseSteps == TUTORIAL_PROBE_TICKS) {
                    tutorialPauseChecked = true;
                }
            } else if (tutorialPauseChecked && match.lifecycle() == MatchLifecycle.RUNNING) {
                require(tick <= TUTORIAL_RESUMED_TICK, "missed the resumed capture tick: " + tick);
                if (!tutorialResumeStarted) {
                    require(tick == frozenMatchTick, "the tutorial advanced before the resume probe: " + tick);
                    require(rate.stepGameIfPaused(TUTORIAL_PROBE_TICKS), "the resumed engine could not step");
                    tutorialResumeStarted = true;
                } else if (tick == TUTORIAL_RESUMED_TICK) {
                    require(rate.isFrozen(), "the engine did not remain frozen after the resume probe");
                    tutorialResumedHash = core.stateHash();
                    tutorialResumedTick = tick;
                } else {
                    require(rate.runsNormally(), "the resume probe stopped at match tick " + tick);
                }
            }
        } catch (IllegalStateException failure) {
            clockFailure = failure.toString();
        }
    }

    private boolean setupMinimapReady() {
        long hash = 1;
        var hud = StrategosClient.hud();
        boolean populated = false;
        for (int z = 0; z < SIZE; z++) {
            for (int x = 0; x < SIZE; x++) {
                int pixel = hud.minimapPixel(x, z);
                populated |= pixel != 0;
                hash = 31 * hash + pixel;
            }
        }
        setupMinimapTicks = populated && hash == setupMinimapHash ? setupMinimapTicks + 1 : 0;
        setupMinimapHash = hash;
        return setupMinimapTicks >= MINIMAP_SETTLE_TICKS;
    }

    private static boolean clientFrozen(Minecraft mc) {
        var level = mc.level;
        return level != null
                && level.tickRateManager().isFrozen()
                && !level.tickRateManager().runsNormally();
    }

    private boolean tutorialTick(
            Minecraft mc,
            ScenarioContext ctx,
            RtsScreen screen,
            MatchStateMsg.Lifecycle lifecycle,
            CameraRig rig,
            int tick,
            boolean captureReady) {
        @Nullable Step step = StrategosClient.hud().tutorialStep();
        boolean trackingReady =
                frozenMatchTick >= 0 && clientFrozen(mc) && RtsGoldensScenario.bodies(mc) == TUTORIAL_BODIES;
        tutorialTrackingTicks = trackingReady ? tutorialTrackingTicks + 1 : 0;
        boolean ready = captureReady && tutorialTrackingTicks >= TERRAIN_SETTLE_TICKS;
        switch (guide) {
            case FIRST_HINT -> {
                if (!ready || step == null || lifecycle != MatchStateMsg.Lifecycle.RUNNING) {
                    return false;
                }
                require(step == Step.CAMERA, "the first tutorial objective is " + step);
                RtsGoldensScenario.pinBodies(mc);
                ctx.capture("m12_tutorial_first_hint");
                guide = Guide.FIRST_HINT_CAPTURED;
            }
            case FIRST_HINT_CAPTURED -> {
                require(
                        lifecycle == MatchStateMsg.Lifecycle.RUNNING && step == Step.CAMERA,
                        "the initial tutorial objective changed before F9");
                pauseKey(screen);
                guide = Guide.PAUSING;
            }
            case PAUSING -> {
                if (lifecycle != MatchStateMsg.Lifecycle.PAUSED) {
                    return false;
                }
                require(step == Step.CAMERA, "the camera objective changed on pause");
                initialHeight = rig.height();
                screen.mouseScrolled(0, 0, 0, -1);
                zoomTick = tick;
                guide = Guide.ZOOMING;
            }
            case ZOOMING -> {
                require(
                        lifecycle == MatchStateMsg.Lifecycle.PAUSED && step == Step.CAMERA,
                        "the camera objective advanced while paused");
                if (!ready || !tutorialPauseChecked || tick - zoomTick < ZOOM_SETTLE_TICKS) {
                    return false;
                }
                require(rig.height() > initialHeight, "the paused scroll did not move the camera");
                RtsGoldensScenario.pinBodies(mc);
                ctx.capture("m12_tutorial_paused_hint");
                guide = Guide.PAUSED_HINT;
            }
            case PAUSED_HINT -> {
                require(
                        lifecycle == MatchStateMsg.Lifecycle.PAUSED && step == Step.CAMERA,
                        "the camera objective changed before Skip step");
                skipPausedHint(mc, screen);
                require(StrategosClient.hud().tutorialStep() == Step.SELECT, "Skip step did not open Select");
                pauseKey(screen);
                guide = Guide.RESUMING;
            }
            case RESUMING -> {
                if (lifecycle != MatchStateMsg.Lifecycle.RUNNING) {
                    return false;
                }
                require(step == Step.SELECT, "resuming changed the selection objective");
                if (tutorialResumedTick < 0) {
                    return false;
                }
                tutorialTrackingTicks = 0;
                guide = Guide.NEXT_HINT;
            }
            case NEXT_HINT -> {
                require(step == Step.SELECT, "the selection objective was not stable after resuming");
                if (!ready) {
                    return false;
                }
                RtsGoldensScenario.pinBodies(mc);
                ctx.capture("m12_tutorial_next_hint");
                guide = Guide.DONE;
            }
            case DONE -> {
                NeoForge.EVENT_BUS.unregister(captureClock);
                ctx.result.addProperty("objective", Step.SELECT.name());
                ctx.result.addProperty("pausedCameraMovementKeptObjective", true);
                ctx.result.addProperty("frozenAtMatchTick", frozenMatchTick);
                ctx.result.addProperty("pausedMatchTickStayedFixed", tutorialPauseChecked);
                ctx.result.addProperty("resumedAtMatchTick", tutorialResumedTick);
                ctx.result.addProperty("tutorialSeed", captureSeed);
                ctx.result.addProperty("frozenStateHash", Long.toUnsignedString(frozenStateHash, 16));
                ctx.result.addProperty("resumedStateHash", Long.toUnsignedString(tutorialResumedHash, 16));
                return true;
            }
        }
        return false;
    }

    private static void pauseKey(RtsScreen screen) {
        screen.keyPressed(GLFW.GLFW_KEY_F9, 0, 0);
        screen.keyReleased(GLFW.GLFW_KEY_F9, 0, 0);
    }

    /** The screen renders this custom HUD button without a Minecraft widget. Click the centre of its paused layout. */
    private static void skipPausedHint(Minecraft mc, RtsScreen screen) {
        int pad = HudTheme.DEFAULT.padding();
        int line = mc.font.lineHeight;
        int screenWidth = mc.getWindow().getGuiScaledWidth();
        int buttonWidth = mc.font.width(Component.translatable("strategos.tutorial.skip")) + 2 * pad;
        int width = Math.max(Math.max(80, buttonWidth) + 2 * pad, Math.min(342, screenWidth - 2 * pad));
        int textWidth = width - 2 * pad;
        Component goal = Component.translatable(
                "strategos.tutorial.objective",
                Step.CAMERA.objectiveNumber(),
                Step.OBJECTIVE_COUNT,
                Component.translatable(Step.CAMERA.goalKey()));
        Component hint = Component.translatable(Step.CAMERA.hintKey());
        int top = Math.max(28, HudLayout.MARGIN + HudLayout.BAR_HEIGHT + 10 + 2 * line + 8);
        double x = (screenWidth - width) / 2 + width - pad - buttonWidth / 2.0;
        double y = top
                + 3 * pad
                + Math.max(line, mc.font.wordWrapHeight(goal, textWidth))
                + Math.max(line, mc.font.wordWrapHeight(hint, textWidth))
                + (line + 2 * pad) / 2.0;
        click(screen, x, y);
    }

    private static void expectMap(SkirmishScreen screen) {
        expectChoice(screen, "map", FullSetup.MapKind.MAINLAND);
        expectChoice(screen, "size", SIZE);
        expectChoice(screen, "victory", Victory.CIVIC_CENTRE);
        require(field(screen, "seed").getValue().equals(Long.toString(SEED)), "the seed was not retained");
    }

    private static void expectRules(SkirmishScreen screen) {
        expectChoice(screen, "visibility", SkirmishSetup.Visibility.EXPLORED);
        expectChoice(screen, "daynight", true);
    }

    private static void expectChoice(Screen screen, String key, Object value) {
        Object actual = cycle(screen, key).getValue();
        require(value.equals(actual), key + " is " + actual + ", expected " + value);
    }

    private static CycleButton<?> cycle(Screen screen, String key) {
        Component label = Component.translatable(SKIRMISH + key);
        for (var child : screen.children()) {
            if (child instanceof CycleButton<?> choice
                    && choice.getMessage().getContents() instanceof TranslatableContents text
                    && text.getArgs().length > 0
                    && label.equals(text.getArgs()[0])) {
                return choice;
            }
        }
        throw new IllegalStateException("no cycle control " + key);
    }

    private static Button button(Screen screen, String key) {
        Component label = Component.translatable(key);
        for (var child : screen.children()) {
            if (child instanceof Button button && button.getMessage().equals(label)) {
                return button;
            }
        }
        throw new IllegalStateException("no button " + key);
    }

    private static EditBox field(Screen screen, String key) {
        Component label = Component.translatable(SKIRMISH + key);
        for (var child : screen.children()) {
            if (child instanceof EditBox box && box.getMessage().equals(label)) {
                return box;
            }
        }
        throw new IllegalStateException("no text field " + key);
    }

    private static void replaceText(Screen screen, String key, String text) {
        EditBox box = field(screen, key);
        click(screen, box);
        screen.keyPressed(GLFW.GLFW_KEY_END, 0, 0);
        int previousLength = box.getValue().length();
        for (int i = 0; i < previousLength; i++) {
            screen.keyPressed(GLFW.GLFW_KEY_BACKSPACE, 0, 0);
        }
        for (int i = 0; i < text.length(); i++) {
            screen.charTyped(text.charAt(i), 0);
        }
        require(box.getValue().equals(text), "the " + key + " field did not accept " + text);
    }

    private static void press(Screen screen, String key) {
        click(screen, button(screen, key));
    }

    private static void click(Screen screen, AbstractWidget widget) {
        require(widget.active, "the control is disabled: " + widget.getMessage().getString());
        click(screen, widget.getX() + widget.getWidth() / 2.0, widget.getY() + widget.getHeight() / 2.0);
    }

    private static void click(Screen screen, double x, double y) {
        require(screen.mouseClicked(x, y, GLFW.GLFW_MOUSE_BUTTON_LEFT), "the screen rejected a click");
        screen.mouseReleased(x, y, GLFW.GLFW_MOUSE_BUTTON_LEFT);
    }

    private static void require(boolean condition, String reason) {
        if (!condition) {
            throw new IllegalStateException(reason);
        }
    }

    private static boolean fail(ScenarioContext ctx, String reason) {
        ctx.result.addProperty("ok", false);
        ctx.result.addProperty("reason", reason);
        return true;
    }
}
