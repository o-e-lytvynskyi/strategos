package dev.strategos.gametest.suites;

import static dev.strategos.gametest.suites.Units.check;
import static dev.strategos.gametest.suites.Units.core;

import dev.strategos.core.content.MapManifest;
import dev.strategos.core.content.StartSlot;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.diag.SystemTimes;
import dev.strategos.core.protocol.AttackMove;
import dev.strategos.core.protocol.CommandOutcome;
import dev.strategos.core.protocol.Move;
import dev.strategos.core.protocol.NoticeKind;
import dev.strategos.core.protocol.PlaceBuilding;
import dev.strategos.core.protocol.SpawnUnits;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.sim.CommandResult;
import dev.strategos.core.sim.DiplomacySetup;
import dev.strategos.core.sim.ExternalDamage;
import dev.strategos.core.sim.MatchLifecycle;
import dev.strategos.core.sim.MatchQueries;
import dev.strategos.core.sim.MotionStore;
import dev.strategos.core.sim.Notice;
import dev.strategos.core.sim.OutputEvent;
import dev.strategos.core.sim.ShotFired;
import dev.strategos.core.sim.UnitDied;
import dev.strategos.core.sim.UnitHurt;
import dev.strategos.core.sim.UnitView;
import dev.strategos.core.sim.combat.CombatTimes;
import dev.strategos.core.sim.diplomacy.DiplomacyState;
import dev.strategos.core.sim.econ.EconomyTimes;
import dev.strategos.core.sim.journal.JournalExport;
import dev.strategos.core.testkit.AiGate;
import dev.strategos.core.testkit.BattleScene;
import dev.strategos.core.testkit.GeneratedMultiplayerScene;
import dev.strategos.core.testkit.JournalFiles;
import dev.strategos.core.testkit.M10Scene;
import dev.strategos.core.testkit.M11Scene;
import dev.strategos.core.testkit.M14Scene;
import dev.strategos.core.testkit.MultiplayerScene;
import dev.strategos.core.testkit.MvpScene;
import dev.strategos.core.testkit.ProvingGround;
import dev.strategos.core.testkit.Seeds;
import dev.strategos.core.testkit.SoakOrders;
import dev.strategos.core.testkit.SoakScene;
import dev.strategos.core.testkit.TerritoryScene;
import dev.strategos.gametest.TickPacer;
import dev.strategos.gametest.net.MockViewer;
import dev.strategos.mod.StrategosServer;
import dev.strategos.mod.server.match.MatchRuntime;
import dev.strategos.mod.server.persist.MatchData;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import org.jspecify.annotations.Nullable;

/**
 * PERF-05's crowd soak (M1 spec §8.5), driven by a GameTest's every tick on the imported proving ground: two factions of
 * {@code perFaction} units at the map's start slots take {@link SoakOrders}' orders for {@code ticks} ticks. It counts
 * the orders refused or given up by the stuck ladder, the nudges, and each unit's longest run of ticks without progress
 * for the stuck histogram, and it exports the match's journal. With budgets on, the arena first runs {@value #SETTLE}
 * ticks to settle and {@value #BASELINE} ticks without units, the "without" side of budget B, and {@code viewers} mock
 * players seated in the match stand at its centre; after {@value #WARM_UP} ticks of warm-up each soak tick samples A
 * (the core's step and appliers), the server's tick, our handlers' time before it (C), the main thread's path work (D)
 * and the viewers' bytes (E). The test that runs it judges the result.
 */
final class CrowdSoak {
    static final int WARM_UP = 200;
    static final int SETTLE = 100;
    static final int BASELINE = 600;
    static final int MOST_STUCK = 400;
    private static final int PER_SPAWN = 300;
    private static final double SPREAD = 14;
    /** Bodies wait for their chunks' entities to load, on the IO worker, so their deadline is wall time. */
    private static final long SPAWN_NANOS = 60_000_000_000L;

    /** The commands phase's place in the core's timers, where a placement is checked and paid. */
    private static final int COMMANDS = dev.strategos.core.sim.Phase.names().indexOf("COMMANDS");

    private static final int[] RUNG_TICKS = {0, 40, 100, 200, 400, 600};

    /**
     * One soak: its seed set line, units per faction, soak ticks, whether it measures budgets, how many viewers, its
     * lane, whether it is the melee soak's waves (CMB-02.6) rather than the crowd's seeded moves, the first loop's
     * scene (PERF-06) if it is that, and the tick rate it is paced at.
     */
    record Config(
            String name,
            int seedLine,
            int perFaction,
            int ticks,
            boolean budgets,
            int viewers,
            int lane,
            boolean melee,
            SoakScene.@Nullable Spec scene,
            double speed) {
        Config(String name, int seedLine, int perFaction, int ticks, boolean budgets, int viewers, int lane) {
            this(name, seedLine, perFaction, ticks, budgets, viewers, lane, false);
        }

        Config(
                String name,
                int seedLine,
                int perFaction,
                int ticks,
                boolean budgets,
                int viewers,
                int lane,
                boolean melee) {
            this(name, seedLine, perFaction, ticks, budgets, viewers, lane, melee, null, 1);
        }

        /** The first loop's soak of {@code scene}, two viewers, at {@code speed} times 20 ticks a second. */
        static Config firstLoop(String name, SoakScene.Spec scene, int ticks, int lane, double speed) {
            return new Config(name, 0, scene.units() / 2, ticks, true, 2, lane, false, scene, speed);
        }

        static Config multiplayer(String name, MultiplayerScene.Config scene, int measured, int lane) {
            return new Config(
                    name,
                    0,
                    scene.units() / MultiplayerScene.FACTIONS,
                    measured + WARM_UP,
                    true,
                    MultiplayerScene.FACTIONS,
                    lane,
                    false,
                    scene,
                    1);
        }

        int expectedUnits() {
            return scene == null ? 2 * perFaction : scene.units();
        }

        boolean firstLoop() {
            return scene != null;
        }
    }

    /** The melee soak's spawns: each faction on its bank of the river, half at each ford (Z 140–146 and 236–242). */
    static final double[] BANK_X = {ProvingGround.RIVER_X - 20.5, ProvingGround.RIVER_X + 20.5};

    static final double[] FORD_Z = {143.5, 239.5};
    /** A melee wave ends when a side is gone or after this many ticks; then both sides are filled up again. */
    static final int WAVE_TICKS = 600;

    private enum Phase {
        PREPARING,
        SETTLE,
        BASELINE,
        SPAWNING,
        SOAK,
        DONE
    }

    private final GameTestHelper h;
    private final Config config;
    private final long seed;
    private final MatchRuntime rt;
    private final @Nullable MapManifest manifest;
    private final @Nullable OpenWorldProbe probe;
    private final SoakOrders orders;
    private final Consumer<SoakResult> done;
    private final Runnable windowStarts;
    private final Runnable everySecond;
    private final List<MockViewer> viewers = new ArrayList<>();
    private final int samples;
    private final long[] core;
    private final long[] tick;
    private final long[] between;
    private final long[] paths;
    private final long[] baseline = new long[BASELINE];
    private final M12Workload.@Nullable BaselineReceipt generatedBaseline;
    private final GeneratedMultiplayerScene.PopulationRecovery @Nullable [] populationRecovery;
    private int[] unitPopByIndex = new int[0];
    private final int[] diedPopThisTick = new int[GeneratedMultiplayerScene.FACTIONS];
    private long generatedGroupOrders;
    private long generatedUnitOrders;
    private int recoveryTailTicks;
    private long @Nullable [] generatedViewerBytes;
    private int[] longest = new int[0];
    private Phase phase = Phase.PREPARING;
    private int phaseTicks;
    private int sampled;
    private long refused;
    private int mostStuck;
    private String worst = "";
    private @Nullable String refusedSpawn;
    private long spawnedAt;
    private long seenSum;
    private int seenSamples;
    private int seenMost;
    private int waveTicks;
    private int waves;
    private boolean sendWave;
    private long hits;
    private long deaths;
    private long shots;
    private final @Nullable SoakScene scene;
    private final boolean battle;
    private final boolean mvp;
    private final boolean multiplayer;
    private final boolean generated;
    private final boolean fogEdge;
    private boolean teamsLocked;
    private final SoakResult.@Nullable MultiplayerLoad multiplayerLoad;
    private long unitReplacementsBefore;
    private long buildingReplacementsBefore;
    private final long[] trackers;
    private long trackersBefore;
    private final long[] vision;
    private final long[] paired;
    private long visionBefore;
    private long pairedBefore;
    /** PERF-16: per sampled tick, the territory system's run, its join wait, the garrison's and the capture's time, and the grids delivered. */
    private final long[][] territory;
    /** PERF-17: per sampled tick, the formation system's run, the wild animals' thinking and the ability system's run. */
    private final long[][] depth;
    /** PERF-18: per sampled tick, the splash resolution, the naval grid's builds and updates and trade's work. */
    private final long[][] expansion;

    private SystemTimes.Stats systemsLast = new SystemTimes.Stats(0, 0, 0, 0, 0, 0, 0);
    private long recomputesLast;
    /** PERF-18: the naval grid's time before the window, the first build's (the first ship asks in the setup). */
    private long navalBeforeWindow;

    private final long[][] combat;
    private CombatTimes.Stats combatLast = new CombatTimes.Stats(0, 0, 0, 0, 0);
    private CombatTimes.Stats combatBefore = new CombatTimes.Stats(0, 0, 0, 0, 0);
    private long shotsBefore;
    private long hitsBefore;
    private long deathsBefore;
    private EconomyTimes.Stats economyBefore = new EconomyTimes.Stats(0, 0, 0, 0, 0, 0);
    private final long[] writer;
    private final long[] fx;
    private final long[] adapter;
    private final long[][] phases;
    private final List<Long> placement = new ArrayList<>();
    private long writerBefore;
    private long fxBefore;
    private boolean placing;
    private long saveNanos = -1;
    private long windowStartTick;

    private CrowdSoak(
            GameTestHelper h,
            Config config,
            Consumer<SoakResult> done,
            Runnable windowStarts,
            Runnable everySecond,
            M12Workload.@Nullable Arena arena,
            M12Workload.@Nullable BaselineReceipt generatedBaseline) {
        this.h = h;
        this.config = config;
        this.generatedBaseline = generatedBaseline;
        this.generated = arena != null;
        this.seed = generated
                ? M12Workload.SEED
                : Seeds.set("soak").skip(config.seedLine()).findFirst().orElseThrow();
        boolean territoryScene = config.scene() instanceof TerritoryScene.Config;
        boolean m10Scene = config.scene() instanceof M10Scene.Config;
        // PERF-09, PERF-16 and PERF-17 play MAP-02, not the proving ground
        boolean m11Scene = config.scene() instanceof M11Scene.Config;
        boolean m14Scene = config.scene() instanceof M14Scene.Config; // PERF-18 plays the lake map
        boolean skirmish = territoryScene || m10Scene || m11Scene || config.scene() instanceof MvpScene.Config;
        this.multiplayer = generated || config.scene() instanceof MultiplayerScene.Config;
        this.fogEdge = config.scene() instanceof MultiplayerScene.Config mc && mc.fogEdge();
        this.multiplayerLoad = multiplayer ? new SoakResult.MultiplayerLoad() : null;
        OpenWorldScene.Config openWorld = config.scene() instanceof OpenWorldScene.Config ow ? ow : null;
        this.probe = openWorld == null ? null : openWorld.probe();
        this.rt = openWorld != null
                ? openWorld.startMatch(h)
                : arena != null
                        ? arena.runtime()
                        : multiplayer
                                ? MapTests.multiplayerPerfGround(h, config.lane(), MultiplayerScene.FACTIONS)
                                : m14Scene
                                        ? MapTests.lakeside(h, config.lane(), true)
                                        : m11Scene
                                                ? MapTests.teamSkirmish(h, config.lane(), true)
                                                : skirmish
                                                        ? MapTests.firstSkirmish(
                                                                h,
                                                                config.lane(),
                                                                true,
                                                                territoryScene || m10Scene
                                                                        ? TerritoryScene.FACTIONS
                                                                        : 2)
                                                        : MapTests.provingGround(
                                                                h, config.lane(), 0, config.firstLoop());
        if (this.fogEdge) {
            this.rt.initializeDiplomacy(new DiplomacySetup(DiplomacyState.identity(MultiplayerScene.FACTIONS)
                    .withTeam(new FactionSlot(1), 0)
                    .withTeam(new FactionSlot(3), 2)
                    .lockTeams()
                    .snapshot()));
        }
        this.manifest = openWorld != null
                ? null
                : arena != null
                        ? arena.manifest()
                        : m14Scene
                                ? MapTests.lakesideManifest(h)
                                : m11Scene
                                        ? MapTests.teamSkirmishManifest(h)
                                        : skirmish ? MapTests.firstSkirmishManifest(h) : MapTests.manifest(h);
        this.orders = new SoakOrders(seed, ProvingGround.generate());
        this.done = done;
        this.windowStarts = windowStarts;
        this.everySecond = everySecond;
        this.samples = config.ticks() - WARM_UP;
        this.core = new long[samples];
        this.tick = new long[samples];
        this.between = new long[samples];
        this.paths = new long[samples];
        SoakScene.Spec sc = config.scene();
        this.scene = sc == null ? null : sc.create(manifest == null ? List.of() : manifest.startSlots());
        if (sc instanceof GeneratedMultiplayerScene.Config gen) {
            populationRecovery = new GeneratedMultiplayerScene.PopulationRecovery[GeneratedMultiplayerScene.FACTIONS];
            Arrays.setAll(
                    populationRecovery,
                    unused -> new GeneratedMultiplayerScene.PopulationRecovery(
                            gen.scale().population()));
        } else {
            populationRecovery = null;
        }
        this.battle = scene instanceof BattleScene;
        this.mvp = scene instanceof MvpScene
                || scene instanceof TerritoryScene
                || scene instanceof M10Scene
                || scene instanceof M11Scene
                || scene instanceof M14Scene
                || scene instanceof OpenWorldScene
                || multiplayer; // the computer's matches
        this.trackers = new long[mvp ? samples : 0];
        this.vision = new long[multiplayer ? samples : 0];
        this.paired = new long[multiplayer ? samples : 0];
        this.territory = new long[territoryScene ? 5 : 0][territoryScene ? samples : 0];
        this.depth = new long[m10Scene ? 3 : 0][m10Scene ? samples : 0];
        this.expansion = new long[m14Scene ? 3 : 0][m14Scene ? samples : 0];
        this.combat = new long[4][battle ? samples : 0];
        this.writer = new long[sc == null ? 0 : samples];
        this.fx = new long[sc == null ? 0 : samples];
        this.adapter = new long[sc == null ? 0 : samples];
        this.phases = new long[sc == null ? 0 : samples][];
    }

    /**
     * Runs {@code config} as the GameTest {@code h}'s every tick; {@code done} gets the result, and {@code windowStarts}
     * and {@code everySecond} mark the sampled window for the caller's foreign-load samples.
     */
    static void start(
            GameTestHelper h, Config config, Consumer<SoakResult> done, Runnable windowStarts, Runnable everySecond) {
        CrowdSoak soak = new CrowdSoak(h, config, done, windowStarts, everySecond, null, null);
        soak.watchCombat();
        h.onEachTick(soak::tick);
    }

    static void startGenerated(
            GameTestHelper h, Config config, Consumer<SoakResult> done, Runnable windowStarts, Runnable everySecond) {
        M12Workload.Baseline control = M12Workload.startBaseline(h, config.lane());
        class Run {
            private @Nullable CrowdSoak soak;

            void tick() {
                CrowdSoak current = soak;
                if (current != null) {
                    current.tick();
                } else if (control.tick()) {
                    var arena = control.createMatch();
                    current = new CrowdSoak(
                            h,
                            config,
                            result -> {
                                try {
                                    done.accept(result);
                                } finally {
                                    StrategosServer.get()
                                            .matches()
                                            .dispose(arena.runtime().id());
                                }
                            },
                            windowStarts,
                            everySecond,
                            arena,
                            control.receipt());
                    current.viewers.addAll(control.viewers());
                    current.watchCombat();
                    soak = current;
                }
            }
        }
        h.onEachTick(new Run()::tick);
    }

    private void watchCombat() {
        if (scene instanceof M14Scene m14) { // PERF-18: who gives up an order, and what it was doing
            rt.addListener(out -> {
                for (OutputEvent e : out.events()) {
                    if (e instanceof Notice n && n.kind() == NoticeKind.STUCK) {
                        UnitView u = core(rt).queries().unit(n.handle());
                        m14.gaveUp(u == null ? "gone" : u.template().value() + " " + u.state());
                    }
                }
            });
        }
        if (config.melee() || battle || fogEdge || generated) {
            rt.addListener(out -> {
                for (OutputEvent e : out.events()) {
                    if (e instanceof ShotFired) {
                        shots++;
                    } else if (e instanceof UnitHurt) {
                        hits++;
                    } else if (e instanceof UnitDied died) {
                        deaths++;
                        if (generated) {
                            int idx = Handle.index(died.handle());
                            int pop = idx >= 0 && idx < unitPopByIndex.length && unitPopByIndex[idx] > 0
                                    ? unitPopByIndex[idx]
                                    : 1;
                            if (idx >= 0 && idx < unitPopByIndex.length) {
                                unitPopByIndex[idx] = 0;
                            }
                            int faction = died.faction().value();
                            if (faction >= 0 && faction < diedPopThisTick.length) {
                                diedPopThisTick[faction] += pop;
                            }
                        }
                    } else if (generated && e instanceof CommandResult result) {
                        int accepted = GeneratedMultiplayerScene.acceptedTravelOrders(result);
                        if (accepted > 0) {
                            generatedGroupOrders++;
                            generatedUnitOrders += accepted;
                        }
                    }
                }
            });
        }
    }

    /** The melee soak's waves sent, hits and deaths; for PERF-15 fog-edge runs, teamsLocked and window combat counts. */
    long[] fights() {
        if (fogEdge) {
            return new long[] {teamsLocked ? 1L : 0L, hits - hitsBefore, deaths - deathsBefore};
        }
        return new long[] {waves, hits, deaths};
    }

    private void tick() {
        if (probe == null) { // PERF-13's walkers move themselves, every tick
            pollViewers(viewers, phaseTicks);
        } else {
            viewers.forEach(MockViewer::poll);
        }
        if (phase == Phase.PREPARING) {
            if (generated) phaseTicks++;
            if (rt.lifecycle() == MatchLifecycle.PREPARING) {
                return;
            }
            check(
                    rt.lifecycle() == MatchLifecycle.RUNNING,
                    "the match is " + rt.lifecycle() + ": " + rt.faultMessage());
            if (config.scene() instanceof MultiplayerScene.Config mc
                    && mc.fogEdge()
                    && core(rt).queries().tick() < 1) {
                return; // wait one tick for initial locked-team diplomacy authority to settle before joining viewers
            }
            if (generated) {
                if (!M12Workload.ready(rt, manifest)) return;
                for (int k = 0; k < viewers.size(); k++) seat(viewers.get(k), k);
                spawn();
            } else if (config.budgets()) {
                seatViewers();
                TickPacer.pace(true, config.speed());
                next(Phase.SETTLE);
            } else {
                spawn();
            }
            return;
        }
        phaseTicks++;
        switch (phase) {
            case SETTLE -> {
                if (phaseTicks >= SETTLE) {
                    next(Phase.BASELINE);
                }
            }
            case BASELINE -> {
                baseline[phaseTicks - 1] = lastServerTick(h.getLevel().getServer());
                if (phaseTicks >= BASELINE) {
                    spawn();
                }
            }
            case SPAWNING -> {
                OpenWorldProbe walkers = probe;
                if (walkers != null) { // the computers grow by themselves, in a world whose bodies come and go
                    check(refusedSpawn == null, "a setup command was refused: " + refusedSpawn);
                    if (phaseTicks >= 2) {
                        longest = new int[maxIndex() + 1];
                        walkers.begin(rt);
                        next(Phase.SOAK);
                    }
                    return;
                }
                SoakScene.Spec sc = config.scene();
                int units =
                        sc == null ? 2 * config.perFaction() : sc.unitsAtStart(); // its soldiers come with its waves
                check(refusedSpawn == null, "a spawn was refused: " + refusedSpawn);
                check(
                        System.nanoTime() - spawnedAt < SPAWN_NANOS,
                        core(rt).queries().unitCount() + " units and "
                                + rt.bodies().count() + " bodies of " + units + " after a minute; without a body: "
                                + unbodied());
                int alive = core(rt).queries().unitCount();
                // the computer is already playing: the MVP scene's units may be one more by the time the bodies are in
                if (mvp
                        ? alive >= units && rt.bodies().count() == alive
                        : alive == units && rt.bodies().count() == units) {
                    validateMultiplayerStart();
                    longest = new int[maxIndex() + 1];
                    next(Phase.SOAK);
                }
            }
            case SOAK -> {
                if (probe != null) {
                    probe.step(phaseTicks - 1);
                }
                soak();
            }
            case DONE -> {}
            default -> throw new IllegalStateException("phase " + phase);
        }
    }

    private void validateMultiplayerStart() {
        if (config.scene() instanceof GeneratedMultiplayerScene.Config gen) {
            M12Workload.checkStart(rt, manifest, gen);
            recordUnitPopulations(core(rt).queries());
            return;
        }
        if (!(config.scene() instanceof MultiplayerScene.Config sceneConfig)) return;
        MatchQueries queries = core(rt).queries();
        for (int faction = 0; faction < MultiplayerScene.FACTIONS; faction++) {
            int f = faction;
            long buildings =
                    queries.buildings().stream().filter(b -> b.faction() == f).count();
            check(buildings == sceneConfig.scale().buildings(), "PERF-10 faction " + f + " buildings: " + buildings);
            int population = queries.populationUsed(new FactionSlot(f));
            check(
                    population == sceneConfig.scale().population(),
                    "PERF-10 faction " + f + " population: " + population);
        }
    }

    private void soak() {
        MatchQueries q = core(rt).queries();
        int t = phaseTicks - 1;
        if (t >= config.ticks()) {
            if (generated && t == config.ticks()) {
                // The last measured tick's packets have been polled. Recovery ticks belong outside Budget E.
                generatedViewerBytes =
                        viewers.stream().mapToLong(v -> v.bytes().bytes()).toArray();
            }
            if (populationRecovery != null && t < config.ticks() + GeneratedMultiplayerScene.REFILL_TICKS) {
                // Close the recovery deadlines of losses on the last measured ticks without sampling another budget
                // tick.
                recoveryTailTicks++;
                observePopulation(q, false);
                if (Arrays.stream(populationRecovery).anyMatch(GeneratedMultiplayerScene.PopulationRecovery::pending)) {
                    issueScene(q);
                    return;
                }
            }
            next(Phase.DONE);
            TickPacer.pace(false);
            finish(q);
            return;
        }
        if (t == WARM_UP) {
            viewers.forEach(v -> v.bytes().clear());
            economyBefore = q.economyTimes();
            combatBefore = q.combatTimes();
            combatLast = combatBefore;
            systemsLast = q.systemTimes();
            navalBeforeWindow = systemsLast.navalNanos();
            recomputesLast = q.territoryRecomputes();
            if (scene instanceof M10Scene m10) {
                m10.startWindow();
            }
            windowStartTick = q.tick();
            shotsBefore = shots;
            hitsBefore = hits;
            deathsBefore = deaths;
            if (scene instanceof MultiplayerScene loadScene) {
                unitReplacementsBefore = loadScene.unitReplacements();
                buildingReplacementsBefore = loadScene.buildingReplacements();
            }
            if (scene instanceof GeneratedMultiplayerScene genScene) {
                unitReplacementsBefore = genScene.unitReplacements();
                buildingReplacementsBefore = genScene.buildingReplacements();
            }
            windowStarts.run();
        }
        if (t >= WARM_UP) {
            int i = t - WARM_UP;
            core[i] = core(rt).timers().lastTotalNanos();
            tick[i] = lastServerTick(h.getLevel().getServer());
            between[i] = StrategosServer.get().betweenTicks().last();
            paths[i] = q.pathStats().lastWork();
            if (scene != null) {
                long w = StrategosServer.get().writer().writeNanos();
                writer[i] = w - writerBefore;
                fx[i] = rt.fxNanos() - fxBefore;
                adapter[i] = core(rt).timers().lastAdapterNanos();
                phases[i] = core(rt).timers().lastPhaseNanos().clone();
                if (battle) {
                    CombatTimes.Stats now = q.combatTimes(); // this tick's share of the running totals
                    combat[0][i] = now.targetingNanos() - combatLast.targetingNanos();
                    combat[1][i] = now.volleyNanos() - combatLast.volleyNanos();
                    combat[2][i] = now.shotNanos() - combatLast.shotNanos();
                    combat[3][i] = now.damageNanos() - combatLast.damageNanos();
                    combatLast = now;
                }
                if (territory.length > 0) {
                    SystemTimes.Stats now = q.systemTimes();
                    territory[0][i] = now.territoryNanos() - systemsLast.territoryNanos();
                    territory[1][i] = now.joinNanos() - systemsLast.joinNanos();
                    territory[2][i] = now.garrisonNanos() - systemsLast.garrisonNanos();
                    territory[3][i] = now.captureNanos() - systemsLast.captureNanos();
                    territory[4][i] = q.territoryRecomputes() - recomputesLast;
                    systemsLast = now;
                    recomputesLast = q.territoryRecomputes();
                }
                if (depth.length > 0) {
                    SystemTimes.Stats now = q.systemTimes();
                    depth[0][i] = now.formationNanos() - systemsLast.formationNanos();
                    depth[1][i] = now.faunaNanos() - systemsLast.faunaNanos();
                    depth[2][i] = now.abilityNanos() - systemsLast.abilityNanos();
                    systemsLast = now;
                }
                if (expansion.length > 0) {
                    SystemTimes.Stats now = q.systemTimes();
                    expansion[0][i] = now.splashNanos() - systemsLast.splashNanos();
                    expansion[1][i] = now.navalNanos() - systemsLast.navalNanos();
                    expansion[2][i] = now.tradeNanos() - systemsLast.tradeNanos();
                    systemsLast = now;
                }
                if (mvp) {
                    long now = StrategosServer.get().trackerRefresher().nanos();
                    trackers[i] = now - trackersBefore; // the refresh runs one tick in five
                }
                if (multiplayer) {
                    long nowVision = q.systemTimes().visionNanos();
                    vision[i] = nowVision - visionBefore;
                    long nowPaired = StrategosServer.get().trackerRefresher().targetedPairs();
                    paired[i] = nowPaired - pairedBefore;
                }
                if (placing) {
                    placement.add(core(rt).timers().lastPhaseNanos()[COMMANDS]);
                }
                if (i == samples / 2) {
                    save();
                }
            }
            observePopulation(q, true);
            sampled++;
            if (sampled % 20 == 0) {
                if (multiplayerLoad != null) multiplayerLoad.sample(q);
                if (scene instanceof GeneratedMultiplayerScene gen) gen.sample(q);
                everySecond.run();
                for (MockViewer viewer : viewers) {
                    int seen = StrategosServer.get()
                            .interest()
                            .handles(viewer.player().getUUID(), rt.id().value())
                            .size();
                    seenSum += seen;
                    seenSamples++;
                    seenMost = Math.max(seenMost, seen);
                }
            }
        }
        for (int handle : q.unitHandles()) {
            MotionStore.Extra motion = q.motion(handle);
            int index = Handle.index(handle);
            if (index >= longest.length) { // a unit come since the soak began: the first loop's waves, its new workers
                longest = Arrays.copyOf(longest, Math.max(index + 1, longest.length * 2));
            }
            if (generated) {
                if (index >= unitPopByIndex.length) {
                    unitPopByIndex = Arrays.copyOf(unitPopByIndex, Math.max(index + 1, unitPopByIndex.length * 2));
                }
                if (unitPopByIndex[index] == 0) {
                    UnitView view = q.unit(handle);
                    if (view != null) {
                        unitPopByIndex[index] =
                                Math.max(1, GeneratedMultiplayerScene.unitPopulation(q, view.template()));
                    }
                }
            }
            if (motion != null && motion.stuck() > longest[index]) {
                longest[index] = motion.stuck();
                if (motion.stuck() > mostStuck) {
                    mostStuck = motion.stuck();
                    UnitView unit = q.unit(handle);
                    worst = Handle.toString(handle)
                            + (unit == null
                                    ? ""
                                    : " at " + unit.x() + ", " + unit.z() + " toward " + unit.target() + " on tick "
                                            + q.tick());
                }
            }
        }
        if (scene != null) {
            writerBefore = StrategosServer.get().writer().writeNanos();
            fxBefore = rt.fxNanos();
            trackersBefore = StrategosServer.get().trackerRefresher().nanos();
            visionBefore = q.systemTimes().visionNanos();
            pairedBefore = StrategosServer.get().trackerRefresher().targetedPairs();
            placing = false;
            issueScene(q);
            for (ExternalDamage d : scene.damage(q)) { // a repair's blow (PERF-07)
                rt.damage(d);
            }
            return;
        }
        if (config.melee()) {
            wave(q);
            return;
        }
        Move move = orders.next(q.tick() + 1, q);
        if (move != null) {
            rt.submit(PlayerSlot.ADMIN, move, result -> {
                if (result.outcome() != CommandOutcome.ACCEPTED) {
                    refused++;
                }
            });
        }
    }

    private void recordUnitPopulations(MatchQueries q) {
        for (int handle : q.unitHandles()) {
            int index = Handle.index(handle);
            if (index >= unitPopByIndex.length) {
                unitPopByIndex = Arrays.copyOf(unitPopByIndex, Math.max(index + 1, unitPopByIndex.length * 2));
            }
            UnitView view = q.unit(handle);
            if (view != null) {
                unitPopByIndex[index] = Math.max(1, GeneratedMultiplayerScene.unitPopulation(q, view.template()));
            }
        }
    }

    private void observePopulation(MatchQueries q, boolean measured) {
        if (populationRecovery == null) return;
        for (int f = 0; f < populationRecovery.length; f++) {
            FactionSlot faction = new FactionSlot(f);
            populationRecovery[f].observe(
                    q.tick(),
                    GeneratedMultiplayerScene.livingPopulation(q, faction),
                    q.populationUsed(faction),
                    q.populationCap(faction),
                    diedPopThisTick[f],
                    measured);
            diedPopThisTick[f] = 0;
        }
    }

    private void issueScene(MatchQueries q) {
        SoakScene current = Objects.requireNonNull(scene);
        for (SoakScene.Issue issue : current.next(q)) {
            boolean place = issue.command() instanceof PlaceBuilding;
            placing |= place;
            rt.submit(issue.issuer(), issue.command(), result -> {
                if (place) {
                    current.placementResult(result.outcome() == CommandOutcome.ACCEPTED);
                } else if (result.outcome() != CommandOutcome.ACCEPTED) {
                    refused++;
                }
            });
        }
    }

    private void finish(MatchQueries q) {
        int[] histogram = new int[RUNG_TICKS.length];
        for (int handle : q.unitHandles()) {
            int stuck = longest[Handle.index(handle)];
            int rung = 0;
            while (rung + 1 < RUNG_TICKS.length && stuck >= RUNG_TICKS[rung + 1]) {
                rung++;
            }
            histogram[rung]++;
        }
        long[] bytes = generated
                ? Objects.requireNonNull(generatedViewerBytes)
                : viewers.stream()
                        .mapToLong(v -> v.bytes().bytes() - (multiplayer ? S11Bandwidth.terrainBytes(v.bytes()) : 0))
                        .toArray();
        if (multiplayer) viewers.forEach(v -> check(v.bytes().failures().isEmpty(), "PERF-10 unencodable packet"));
        if (probe != null) {
            probe.end(); // the walkers leave, the counters stop
        }
        viewers.forEach(MockViewer::close);
        if (multiplayerLoad != null && scene instanceof MultiplayerScene loadScene) {
            multiplayerLoad.replacements(
                    loadScene.unitReplacements() - unitReplacementsBefore,
                    loadScene.buildingReplacements() - buildingReplacementsBefore);
        }
        if (multiplayerLoad != null && scene instanceof GeneratedMultiplayerScene gen) {
            multiplayerLoad.replacements(
                    gen.unitReplacements() - unitReplacementsBefore,
                    gen.buildingReplacements() - buildingReplacementsBefore);
            multiplayerLoad.generated(
                    manifest.terrainHash(),
                    gen.carrySamples(),
                    gen.completedConstruction(q),
                    hits - hitsBefore,
                    deaths - deathsBefore,
                    Objects.requireNonNull(generatedBaseline),
                    Objects.requireNonNull(populationRecovery),
                    recoveryTailTicks);
        }
        if (fogEdge) {
            teamsLocked = q.diplomacy().teamsLocked();
        }
        done.accept(new SoakResult(
                config,
                seed,
                core,
                tick,
                between,
                paths,
                generatedBaseline != null ? generatedBaseline.serverTicks() : config.budgets() ? baseline : new long[0],
                bytes,
                seenSamples == 0 ? 0 : (double) seenSum / seenSamples,
                seenMost,
                generated ? generatedGroupOrders : orders.groups(),
                generated ? generatedUnitOrders : orders.unitOrders(),
                refused,
                q.ladderRungs(),
                histogram,
                mostStuck,
                worst,
                q.navigationBytes(),
                q.unitCount(),
                exportJournal(),
                fights(),
                costs(q),
                multiplayerLoad));
    }

    private @Nullable SoakCosts costs(MatchQueries q) {
        SoakScene sc = scene;
        if (sc == null) {
            return null;
        }
        EconomyTimes.Stats now = q.economyTimes();
        return new SoakCosts(
                writer,
                fx,
                adapter,
                phases,
                core(rt).timers().phaseNames(),
                placement.stream().mapToLong(Long::longValue).toArray(),
                sc.placed(),
                sc.refusedPlacements(),
                sc.waves(),
                q.buildings().size(),
                saveNanos,
                new EconomyTimes.Stats(
                        now.searches() - economyBefore.searches(),
                        now.searchNanos() - economyBefore.searchNanos(),
                        now.builds() - economyBefore.builds(),
                        now.buildNanos() - economyBefore.buildNanos(),
                        now.dropsites() - economyBefore.dropsites(),
                        now.dropsiteNanos() - economyBefore.dropsiteNanos()),
                battle
                        ? new SoakCosts.Combat(
                                combat[0],
                                combat[1],
                                combat[2],
                                combat[3],
                                q.combatTimes().targetings() - combatBefore.targetings(),
                                shots - shotsBefore,
                                hits - hitsBefore,
                                deaths - deathsBefore)
                        : null,
                trackers,
                territory.length == 0
                        ? null
                        : new SoakCosts.Territory(territory[0], territory[1], territory[2], territory[3], territory[4]),
                depth.length == 0 || !(sc instanceof M10Scene m10)
                        ? null
                        : new SoakCosts.Depth(
                                depth[0],
                                depth[1],
                                depth[2],
                                m10.formedFraction(),
                                m10.marches(),
                                m10.charges(),
                                m10.researches(),
                                m10.phaseNames(q)),
                multiplayer ? new SoakCosts.Fog(vision, trackers, paired) : null,
                sc instanceof M11Scene ? AiGate.window(q.aiTimes().recent(), windowStartTick) : null,
                sc instanceof M14Scene m14
                        ? new SoakCosts.Expansion(
                                expansion[0],
                                expansion[1],
                                expansion[2],
                                navalBeforeWindow,
                                m14.crossings(),
                                m14.waves(),
                                m14.replacements(),
                                m14.givenUp())
                        : null);
    }

    /** Budget G in the window: one save of the match's blob, as an autosave would make it. */
    private void save() {
        MatchData data = rt.data();
        if (data == null) {
            return;
        }
        long start = System.nanoTime();
        CompoundTag tag = data.save(new CompoundTag(), h.getLevel().registryAccess());
        saveNanos = System.nanoTime() - start;
        check(tag.contains("snapshot"), "the blob saved no snapshot");
    }

    /** {@code <out>/<name>.strj} for a replay, when the run names an output directory. */
    private @Nullable Path exportJournal() {
        String dir = System.getProperty("strategos.perf.out", System.getProperty("strategos.soak.out", ""));
        if (dir.isBlank()) {
            return null;
        }
        try {
            Files.createDirectories(Path.of(dir));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        Path file = Path.of(dir, config.name() + JournalFiles.EXTENSION);
        JournalFiles.write(
                file, new JournalExport(core(rt).journal(), core(rt).queries().tick(), core(rt).stateHash()));
        return file;
    }

    private void seatViewers() {
        OpenWorldProbe walkers = probe;
        if (walkers != null) { // survival players, members of nothing, who walk
            viewers.addAll(walkers.seat());
            return;
        }
        MapManifest manifest = Objects.requireNonNull(this.manifest);
        double cx = manifest.sizeX() / 2.0;
        double cz = manifest.sizeZ() / 2.0;
        StartSlot west = manifest.startSlots().get(0);
        var at = rt.space().origin().getCenter().add(cx, west.y() + 2, cz);
        for (int k = 0; k < config.viewers(); k++) {
            if (multiplayer) {
                var own = MultiplayerScene.viewer(k);
                at = rt.space().origin().getCenter().add(own.x(), west.y() + 22, own.z());
            } else if (mvp) { // under fog a viewer sees what its faction does: it stands at its own start
                StartSlot own = manifest.startSlots().get(k);
                at = rt.space().origin().getCenter().add(own.x(), own.y() + 2, own.z());
            }
            MockViewer viewer = MockViewer.join(h.getLevel(), "strategos-soak" + k, at.x, at.y, at.z, 12);
            viewer.capture().keep(false);
            seat(viewer, k);
            viewers.add(viewer);
        }
    }

    private void seat(MockViewer viewer, int slot) {
        PlayerSlot playerSlot = new PlayerSlot(slot);
        StrategosServer.get().matches().join(rt, viewer.player().getUUID(), playerSlot);
        StrategosServer.get().net().joined(rt, viewer.player(), playerSlot);
    }

    static void pollViewers(List<MockViewer> viewers, int tick) {
        if (tick % 20 == 0) {
            viewers.forEach(MockViewer::moved); // a client's position packet, at least once a second
        }
        viewers.forEach(MockViewer::poll);
    }

    /**
     * The melee soak's waves (CMB-02.6): each side attack-moves through its fords to the other's bank; a wave ends when a
     * side is gone or after {@value #WAVE_TICKS} ticks, and both sides are filled up to {@code perFaction} at their
     * fords and sent again.
     */
    private void wave(MatchQueries q) {
        int[] west = q.unitHandlesOf(new FactionSlot(0));
        int[] east = q.unitHandlesOf(new FactionSlot(1));
        if (sendWave) {
            sendWave = false;
            waves++;
            waveTicks = 0;
            for (int f = 0; f < 2; f++) {
                int[] side = f == 0 ? west : east;
                for (int k = 0; k < 2; k++) { // each through the ford nearer it, to the other bank
                    List<Integer> here = new ArrayList<>();
                    for (int unit : side) {
                        UnitView view = q.unit(unit);
                        if (view != null && (view.z() < 191.5) == (k == 0)) {
                            here.add(unit);
                        }
                    }
                    if (!here.isEmpty()) {
                        rt.submit(
                                PlayerSlot.ADMIN,
                                AttackMove.replace(
                                        UnitSet.of(here.stream()
                                                .mapToInt(Integer::intValue)
                                                .toArray()),
                                        new Vec2d(BANK_X[1 - f], FORD_Z[k])));
                    }
                }
            }
            return;
        }
        if (++waveTicks < WAVE_TICKS && west.length > 0 && east.length > 0 && waves > 0) {
            return;
        }
        meleeSpawn(0, config.perFaction() - west.length);
        meleeSpawn(1, config.perFaction() - east.length);
        sendWave = true; // the tick after, when the new units are in the match
    }

    /** {@code count} spearmen of faction {@code f} on its bank, split between the fords. */
    private void meleeSpawn(int f, int count) {
        for (int k = 0; k < 2 && count > 0; k++) {
            int here = k == 0 ? (count + 1) / 2 : count / 2;
            if (here > 0) {
                rt.submit(
                        PlayerSlot.ADMIN,
                        new SpawnUnits(
                                TemplateSet.INFANTRY, new FactionSlot(f), new Vec2d(BANK_X[f], FORD_Z[k]), here, 5),
                        result -> {
                            if (result.outcome() != CommandOutcome.ACCEPTED) {
                                refused++;
                            }
                        });
            }
        }
    }

    /** Each faction's units round its start slot, in spawns of at most {@value #PER_SPAWN} a block of rows apart. */
    private void spawn() {
        if (scene != null) {
            MatchQueries queries = core(rt).queries();
            List<SoakScene.Issue> setup = scene instanceof GeneratedMultiplayerScene gen
                    ? gen.setup(queries)
                    : scene.setup(queries.templates());
            for (SoakScene.Issue issue : setup) {
                rt.submit(issue.issuer(), issue.command(), result -> {
                    if (result.outcome() != CommandOutcome.ACCEPTED) {
                        refusedSpawn = String.valueOf(result);
                    }
                });
            }
            spawnedAt = System.nanoTime();
            next(Phase.SPAWNING);
            return;
        }
        if (config.melee()) {
            meleeSpawn(0, config.perFaction());
            meleeSpawn(1, config.perFaction());
            spawnedAt = System.nanoTime();
            next(Phase.SPAWNING);
            return;
        }
        MapManifest manifest = Objects.requireNonNull(this.manifest);
        for (int f = 0; f < 2; f++) {
            StartSlot slot = manifest.startSlots().get(f);
            int left = config.perFaction();
            for (int k = 0; left > 0; k++) {
                int count = Math.min(PER_SPAWN, left);
                left -= count;
                double dz = (k % 2 == 0 ? 1 : -1) * ((k + 1) / 2) * 2 * SPREAD;
                rt.submit(
                        PlayerSlot.ADMIN,
                        new SpawnUnits(
                                TemplateSet.DEBUG_WALKER,
                                new FactionSlot(f),
                                new Vec2d(slot.x() + 0.5, slot.z() + 0.5 + dz),
                                count,
                                SPREAD),
                        result -> {
                            if (result.outcome() != CommandOutcome.ACCEPTED) {
                                refusedSpawn = String.valueOf(result);
                            }
                        });
            }
        }
        spawnedAt = System.nanoTime();
        next(Phase.SPAWNING);
    }

    /** The first few units without a body, where they stand and whether their chunk ticks entities. */
    private String unbodied() {
        StringBuilder out = new StringBuilder();
        int listed = 0;
        for (int handle : core(rt).queries().unitHandles()) {
            UnitView unit = core(rt).queries().unit(handle);
            if (unit == null || rt.bodies().get(handle) != null || listed++ >= 3) {
                continue;
            }
            BlockPos at = BlockPos.containing(
                    rt.space().worldX(unit.x()), unit.y(), rt.space().worldZ(unit.z()));
            out.append(Handle.toString(handle))
                    .append(" at ")
                    .append(at.toShortString())
                    .append(" entity ticking ")
                    .append(h.getLevel().isPositionEntityTicking(at))
                    .append("; ");
        }
        return out.toString();
    }

    private int maxIndex() {
        return Arrays.stream(core(rt).queries().unitHandles())
                .map(Handle::index)
                .max()
                .orElse(0);
    }

    private void next(Phase phase) {
        this.phase = phase;
        this.phaseTicks = 0;
    }

    /** The server's last finished tick, in nanoseconds, as {@code MinecraftServer#tickServer} stored it. */
    static long lastServerTick(MinecraftServer server) {
        return server.getTickTimesNanos()[(server.getTickCount() - 1) % 100];
    }
}
