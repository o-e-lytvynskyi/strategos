package dev.strategos.gametest.suites;

import static dev.strategos.gametest.suites.Units.check;
import static dev.strategos.gametest.suites.Units.core;

import dev.strategos.core.client.tutorial.TutorialProgress;
import dev.strategos.core.client.tutorial.TutorialProgress.Observation;
import dev.strategos.core.client.tutorial.TutorialProgress.Step;
import dev.strategos.core.content.MapManifest;
import dev.strategos.core.content.StartSlot;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.Attack;
import dev.strategos.core.protocol.Command;
import dev.strategos.core.protocol.CommandOutcome;
import dev.strategos.core.protocol.Gather;
import dev.strategos.core.protocol.MatchResults;
import dev.strategos.core.protocol.NoticeKind;
import dev.strategos.core.protocol.PlaceBuilding;
import dev.strategos.core.protocol.QueueMode;
import dev.strategos.core.protocol.Train;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.shared.Victory;
import dev.strategos.core.sim.CommandResult;
import dev.strategos.core.sim.MatchLifecycle;
import dev.strategos.core.sim.MatchQueries;
import dev.strategos.core.sim.Notice;
import dev.strategos.core.sim.OutputEvent;
import dev.strategos.core.sim.PlayRules;
import dev.strategos.core.sim.UnitView;
import dev.strategos.core.sim.build.BuildingStore;
import dev.strategos.core.sim.build.BuildingView;
import dev.strategos.core.testkit.SimHarness;
import dev.strategos.gametest.MatchFixture;
import dev.strategos.gametest.StrategosTest;
import dev.strategos.gametest.net.MockViewer;
import dev.strategos.mod.StrategosServer;
import dev.strategos.mod.server.content.MapPackageLoader;
import dev.strategos.mod.server.match.MatchRefusedException;
import dev.strategos.mod.server.match.MatchRuntime;
import dev.strategos.mod.server.match.MatchSpace;
import dev.strategos.mod.server.match.TutorialScenarios;
import dev.strategos.mod.server.net.payload.MatchJoinPayload;
import dev.strategos.mod.server.net.payload.TutorialStartPayload;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SweetBerryBushBlock;
import org.jspecify.annotations.Nullable;

/** Headless L3 verification of the guided tutorial scenario, pause freeze, and step skipping (UI-18). */
public final class TutorialTests {
    private static final TemplateId CIVIC_CENTRE = new TemplateId("strategos:building/civic_centre");
    private static final TemplateId HOUSE = new TemplateId("strategos:building/house");
    private static final FactionSlot FACTION_0 = new FactionSlot(0);
    private static final FactionSlot FACTION_1 = new FactionSlot(1);
    private static final PlayerSlot PLAYER_0 = new PlayerSlot(0);
    private static final PlayRules TUTORIAL_PLAY = new PlayRules(Victory.NONE, true, false, false);

    private TutorialTests() {}

    private static List<StartSlot> arenaStarts() {
        return List.of(new StartSlot(14, 0, 14, 270f), new StartSlot(38, 0, 38, 90f));
    }

    /**
     * UI-18 AC#1: the authored tutorial scenario completes all six objectives (camera, select, gather, build, train,
     * fight) headlessly against real match state and core commands.
     */
    @StrategosTest(batch = "tutorial_runtime", arena = "arena_flat_48", timeoutTicks = 2_400)
    public static void tutorialScenarioCompletesAllSixStepsHeadlessly(GameTestHelper h) {
        BlockPos bush = new BlockPos(18, 2, 21);
        h.setBlock(bush.below(), Blocks.DIRT);
        h.setBlock(bush, Blocks.SWEET_BERRY_BUSH.defaultBlockState().setValue(SweetBerryBushBlock.AGE, 3));
        MatchRuntime rt = MatchFixture.create(
                h, MatchFixture.options(SimHarness.DEFAULT_SEED, h).withPlay(TUTORIAL_PLAY));
        TutorialScenarios.applyToMatch(rt, h.getLevel().getServer(), arenaStarts());
        int bushY = h.absolutePos(bush).getY();
        RunState state = new RunState();
        rt.addListener(out -> {
            for (OutputEvent event : out.events()) {
                if (event instanceof Notice notice && notice.faction().equals(FACTION_0)) {
                    if (notice.kind() == NoticeKind.BUILT) {
                        state.builtNotices++;
                    } else if (notice.kind() == NoticeKind.TRAINED) {
                        state.trainedNotices++;
                    }
                }
            }
        });
        h.startSequence()
                .thenWaitUntil(() -> {
                    MatchQueries q = core(rt).queries();
                    Victory victory = q.config().rules().play().victory();
                    check(victory.equals(Victory.CONQUEST), "victory rule is " + victory);
                    check(!q.computerControlled(FACTION_1), "tutorial opponent must stay passive");
                    check(hasCompletedBuilding(q, 0, CIVIC_CENTRE), "civic centre not spawned yet");
                    check(q.unitHandlesOf(FACTION_0).length == 5, "faction 0 starting units not spawned yet");
                    check(q.unitHandlesOf(FACTION_1).length == 1, "faction 1 hostile unit not spawned yet");
                    check(EcoTests.nodeAt(rt, 18.5, 21.5) != null, "berry bush node not discovered yet");
                    check(hasQuarryDeposit(q), "tutorial quarry deposit not spawned yet");
                })
                .thenExecute(() -> {
                    MatchQueries q = core(rt).queries();
                    state.centreHandle = buildingHandle(q, 0, CIVIC_CENTRE);
                    check(state.centreHandle != 0, "missing faction 0 civic centre");
                    List<Integer> workers = new ArrayList<>();
                    List<Integer> fighters = new ArrayList<>();
                    for (int handle : q.unitHandlesOf(FACTION_0)) {
                        UnitView u = q.unit(handle);
                        if (u == null) {
                            continue;
                        }
                        if (u.template().equals(TemplateSet.WORKER)) {
                            workers.add(handle);
                        } else if (u.template().equals(TemplateSet.INFANTRY)) {
                            fighters.add(handle);
                        }
                    }
                    state.workerHandles =
                            workers.stream().mapToInt(Integer::intValue).toArray();
                    state.fighterHandles =
                            fighters.stream().mapToInt(Integer::intValue).toArray();
                    state.enemyHandle = q.unitHandlesOf(FACTION_1)[0];
                    check(state.workerHandles.length == 3, "expected 3 workers, got " + state.workerHandles.length);
                    check(state.fighterHandles.length == 2, "expected 2 infantry, got " + state.fighterHandles.length);

                    // Baseline observation, then step 1 (CAMERA) -> step 2 (SELECT) -> step 3 (GATHER)
                    state.progress = TutorialProgress.start(state.sample(rt));
                    check(state.progress.step() == Step.CAMERA, "expected CAMERA, got " + state.progress.step());

                    state.cameraActions++;
                    state.progress = state.progress.observe(state.sample(rt), false);
                    check(state.progress.step() == Step.SELECT, "expected SELECT, got " + state.progress.step());

                    UnitView worker = q.unit(state.workerHandles[0]);
                    check(worker != null && worker.faction().equals(FACTION_0), "selected worker missing");
                    state.ownSelections++;
                    state.progress = state.progress.observe(state.sample(rt), false);
                    check(state.progress.step() == Step.GATHER, "expected GATHER, got " + state.progress.step());

                    // Step 3 (GATHER): send worker 0 to the nearby berry bush
                    UnitSet gatherer = UnitSet.of(state.workerHandles[0]);
                    Command gather = Gather.replace(gatherer, bush.getX(), bushY, bush.getZ());
                    submitAccepted(rt, gather, r -> state.rejected = r);
                })
                .thenWaitUntil(() -> {
                    check(state.rejected == null, "gather refused: " + state.rejected);
                    long gathered =
                            totalGathered(core(rt).queries().treasury(FACTION_0).gathered());
                    check(gathered > 0, "worker has not delivered gathered resources yet");
                })
                .thenExecute(() -> {
                    TutorialProgress next = requireProgress(state.progress).observe(state.sample(rt), false);
                    state.progress = next;
                    check(next.step() == Step.BUILD, "expected BUILD, got " + next.step());

                    // Step 4 (BUILD): place and raise a house with all three workers
                    UnitSet builders = UnitSet.of(state.workerHandles);
                    Command build = new PlaceBuilding(HOUSE, 12, 27, 0, builders, QueueMode.REPLACE);
                    submitAccepted(rt, build, r -> state.rejected = r);
                })
                .thenWaitUntil(() -> {
                    check(state.rejected == null, "place building refused: " + state.rejected);
                    boolean houseComplete = hasCompletedBuilding(core(rt).queries(), 0, HOUSE);
                    check(houseComplete && state.builtNotices > 0, "house not completed yet");
                })
                .thenExecute(() -> {
                    TutorialProgress next = requireProgress(state.progress).observe(state.sample(rt), false);
                    state.progress = next;
                    check(next.step() == Step.TRAIN, "expected TRAIN, got " + next.step());

                    // Step 5 (TRAIN): train a worker at the civic centre
                    submitAccepted(rt, new Train(state.centreHandle, TemplateSet.WORKER), r -> state.rejected = r);
                })
                .thenWaitUntil(() -> {
                    check(state.rejected == null, "train refused: " + state.rejected);
                    int count = core(rt).queries().unitHandlesOf(FACTION_0).length;
                    check(state.trainedNotices > 0 && count >= 6, "trained worker has not emerged yet");
                })
                .thenExecute(() -> {
                    TutorialProgress next = requireProgress(state.progress).observe(state.sample(rt), false);
                    state.progress = next;
                    check(next.step() == Step.FIGHT, "expected FIGHT, got " + next.step());
                    MatchQueries q = core(rt).queries();
                    check(q.isAlive(state.enemyHandle), "hostile force fell before FIGHT step");
                    check(q.visibleUnit(FACTION_0.value(), state.enemyHandle), "hostile force hidden in tutorial");

                    // Step 6 (FIGHT): order both infantry to defeat the opposing unit
                    Command attack = Attack.replace(UnitSet.of(state.fighterHandles), state.enemyHandle);
                    submitAccepted(rt, attack, r -> state.rejected = r);
                })
                .thenWaitUntil(() -> {
                    check(state.rejected == null, "attack refused: " + state.rejected);
                    MatchQueries q = core(rt).queries();
                    check(!q.isAlive(state.enemyHandle), "hostile unit still alive");
                    check(q.factionDefeated(FACTION_1), "faction 1 not defeated yet");
                    MatchResults results = q.matchResults();
                    check(results != null && results.winners().contains(0), "conquest victory not recorded yet");
                })
                .thenExecute(() -> {
                    TutorialProgress done = requireProgress(state.progress).observe(state.sample(rt), false);
                    state.progress = done;
                    check(done.step() == Step.COMPLETE, "expected COMPLETE, got " + done.step());
                })
                .thenSucceed();
    }

    /**
     * UI-18: pausing the match freezes simulation ticks and prevents {@link TutorialProgress} from advancing, while
     * {@link TutorialProgress#skip(Observation)} still advances cleanly through all six steps to {@link Step#COMPLETE}.
     */
    @StrategosTest(batch = "tutorial_runtime", arena = "arena_flat_48", timeoutTicks = 400)
    public static void tutorialPauseFreezesProgressAndEveryStepIsSkippable(GameTestHelper h) {
        MatchRuntime rt = Units.match(h);
        TutorialScenarios.applyToMatch(rt, h.getLevel().getServer(), arenaStarts());
        var state = new Object() {
            @Nullable TutorialProgress progress;

            long pausedTick;
            long pausedCounter;
        };
        h.startSequence()
                .thenWaitUntil(() -> {
                    MatchQueries q = core(rt).queries();
                    boolean ready = q.unitHandlesOf(FACTION_0).length == 5
                            && q.unitHandlesOf(FACTION_1).length == 1
                            && !q.buildings().isEmpty();
                    check(ready, "tutorial scenario not spawned yet");
                })
                .thenExecute(() -> {
                    Observation baseline = new Observation(0, 0, 0, 0, 0, 0);
                    state.progress = TutorialProgress.start(baseline);
                    check(state.progress.step() == Step.CAMERA, "expected CAMERA at start");
                    StrategosServer.get().matches().pause(rt.id());
                    check(rt.lifecycle() == MatchLifecycle.PAUSED, "match is " + rt.lifecycle() + ", not PAUSED");
                    state.pausedTick = core(rt).queries().tick();
                    state.progress = state.progress.observe(baseline, true);
                    check(state.progress.step() == Step.CAMERA, "pause boundary advanced step");
                })
                .thenExecuteFor(10, () -> {
                    check(rt.lifecycle() == MatchLifecycle.PAUSED, "match left PAUSED");
                    check(core(rt).queries().tick() == state.pausedTick, "paused match stepped simulation tick");
                    long n = ++state.pausedCounter;
                    Observation growing = new Observation(n, n, n * 1_000L, n, n, n);
                    TutorialProgress updated = requireProgress(state.progress).observe(growing, true);
                    state.progress = updated;
                    check(updated.step() == Step.CAMERA, "tutorial advanced while paused to " + updated.step());
                })
                .thenExecute(() -> {
                    long n = state.pausedCounter;
                    Observation current = new Observation(n, n, n * 1_000L, n, n, n);
                    Step[] expected = {Step.SELECT, Step.GATHER, Step.BUILD, Step.TRAIN, Step.FIGHT, Step.COMPLETE};
                    TutorialProgress progress = requireProgress(state.progress);
                    for (Step want : expected) {
                        progress = progress.skip(current);
                        check(progress.step() == want, "skip expected " + want + ", got " + progress.step());
                    }
                    progress = progress.skip(current);
                    check(progress.step() == Step.COMPLETE, "skip after COMPLETE changed step to " + progress.step());
                    check(core(rt).queries().tick() == state.pausedTick, "match ticked during skip checks");
                    state.progress = progress;
                    StrategosServer.get().matches().resume(rt.id());
                })
                .thenExecuteAfter(3, () -> {
                    long resumed = core(rt).queries().tick();
                    check(resumed > state.pausedTick, "resumed match did not advance simulation tick");
                })
                .thenSucceed();
    }

    /** The production transaction publishes the tutorial after the map and scenario are ready. */
    @StrategosTest(batch = "map_tutorial_launch", solo = true, timeoutTicks = 40_000)
    public static void tutorialLaunchSeatsOnlyAfterSetup(GameTestHelper h) {
        BlockPos origin = h.absolutePos(BlockPos.ZERO).offset(32_768, 0, 0);
        MockViewer viewer =
                MockViewer.join(h.getLevel(), "m12-tutorial", origin.getX(), origin.getY() + 16, origin.getZ(), 2);
        StrategosServer server = StrategosServer.get();
        MatchRuntime rt = server.tutorials().start(server, viewer.player(), (map, options) -> {
            check(TUTORIAL_PLAY.equals(options.play()), "headless tutorial rules differ from production");
            check(Long.valueOf(42L).equals(options.seed()), "tutorial must use its authored seed");
            MapManifest m = MapPackageLoader.manifest(server.server(), map);
            MatchSpace space = new MatchSpace(
                    h.getLevel().dimension(),
                    origin,
                    m.sizeX(),
                    m.sizeZ(),
                    origin.getY(),
                    origin.getY() + m.height() - 1);
            return MatchFixture.create(
                    h,
                    space,
                    MatchFixture.options(Objects.requireNonNull(options.seed()), h)
                            .withMap(
                                    map,
                                    origin.getY() + m.startSlots().getFirst().y())
                            .withPlay(options.play()));
        });
        check(rt.lifecycle() == MatchLifecycle.PREPARING, "tutorial did not import a map");
        check(server.matches().seatOf(viewer.player().getUUID()) == null, "seated before setup");
        try {
            server.tutorials().start(server, viewer.player(), (map, options) -> {
                throw new AssertionError("duplicate tutorial allocated a second match");
            });
            throw new AssertionError("duplicate tutorial was allowed");
        } catch (MatchRefusedException expected) {
            check(server.tutorials().pending(viewer.player().getUUID()), "first tutorial lost its reservation");
        }
        h.startSequence()
                .thenWaitUntil(() -> {
                    var seat = server.matches().seatOf(viewer.player().getUUID());
                    check(seat != null && seat.match() == rt && seat.slot().equals(PLAYER_0), "tutorial seat pending");
                    check(rt.lifecycle() == MatchLifecycle.RUNNING, "tutorial is " + rt.lifecycle());
                    MatchQueries q = core(rt).queries();
                    check(q.config().seed() == 42L, "authored tutorial seed was not installed");
                    check(hasCompletedBuilding(q, 0, CIVIC_CENTRE), "commander seated before civic centre");
                    check(q.unitHandlesOf(FACTION_0).length == 5, "missing starting units");
                    check(q.unitHandlesOf(FACTION_1).length == 1, "missing tutorial opponent");
                    check(!q.computerControlled(FACTION_1), "tutorial opponent is running AI");
                    check(!server.tutorials().pending(viewer.player().getUUID()), "launch still pending after seat");
                    viewer.poll();
                    boolean joined = false;
                    for (var packet : viewer.capture().of(ClientboundCustomPayloadPacket.class)) {
                        if (packet.payload() instanceof MatchJoinPayload join
                                && join.join().matchId() == rt.id().value()) {
                            joined = true;
                        }
                        if (packet.payload() instanceof TutorialStartPayload start
                                && start.match().equals(rt.id())) {
                            check(joined, "tutorial HUD announced before the match join");
                            return;
                        }
                    }
                    check(false, "tutorial HUD announcement pending");
                })
                .thenExecute(viewer::close)
                .thenWaitUntil(() -> check(server.matches().get(rt.id()) == null, "disconnected tutorial not disposed"))
                .thenSucceed();
    }

    private static final class RunState {
        @Nullable TutorialProgress progress;

        @Nullable CommandResult rejected;

        long cameraActions;
        long ownSelections;
        long builtNotices;
        long trainedNotices;
        int centreHandle;
        int enemyHandle;
        int[] workerHandles = new int[0];
        int[] fighterHandles = new int[0];

        Observation sample(MatchRuntime rt) {
            MatchQueries q = core(rt).queries();
            long gathered = totalGathered(q.treasury(FACTION_0).gathered());
            MatchResults results = q.matchResults();
            boolean won = q.factionDefeated(FACTION_1)
                    && results != null
                    && results.winners().contains(0);
            long wins = won ? 1L : 0L;
            return new Observation(cameraActions, ownSelections, gathered, builtNotices, trainedNotices, wins);
        }
    }

    private static boolean hasCompletedBuilding(MatchQueries q, int faction, TemplateId template) {
        for (BuildingView b : q.buildings()) {
            if (b.faction() == faction && b.template().equals(template) && b.state() == BuildingStore.COMPLETE) {
                return true;
            }
        }
        return false;
    }

    private static int buildingHandle(MatchQueries q, int faction, TemplateId template) {
        for (BuildingView b : q.buildings()) {
            if (b.faction() == faction && b.template().equals(template)) {
                return b.handle();
            }
        }
        return 0;
    }

    private static boolean hasQuarryDeposit(MatchQueries q) {
        return q.nodes().stream().anyMatch(n -> n.resource().equals("stone") && n.template() >= 0);
    }

    private static void submitAccepted(MatchRuntime rt, Command command, Consumer<CommandResult> onRejected) {
        rt.submit(PLAYER_0, command, result -> {
            if (result.outcome() != CommandOutcome.ACCEPTED) {
                onRejected.accept(result);
            }
        });
    }

    private static TutorialProgress requireProgress(@Nullable TutorialProgress progress) {
        check(progress != null, "tutorial progress not started");
        return Objects.requireNonNull(progress);
    }

    private static long totalGathered(List<Long> totals) {
        long total = 0;
        for (long amount : totals) {
            if (amount > Long.MAX_VALUE - total) {
                return Long.MAX_VALUE;
            }
            if (amount > 0) {
                total += amount;
            }
        }
        return total;
    }
}
