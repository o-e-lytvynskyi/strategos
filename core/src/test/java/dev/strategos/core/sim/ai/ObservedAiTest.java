package dev.strategos.core.sim.ai;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.content.StartSlot;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.Attack;
import dev.strategos.core.protocol.CommandOutcome;
import dev.strategos.core.protocol.RejectReason;
import dev.strategos.core.protocol.SetAi;
import dev.strategos.core.protocol.SpawnBuilding;
import dev.strategos.core.protocol.SpawnUnits;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.shared.Victory;
import dev.strategos.core.sim.CommandEnvelope;
import dev.strategos.core.sim.CommandResult;
import dev.strategos.core.sim.CorePorts;
import dev.strategos.core.sim.KernelAccess;
import dev.strategos.core.sim.MatchCore;
import dev.strategos.core.sim.MatchQueries;
import dev.strategos.core.sim.MatchRules;
import dev.strategos.core.sim.MatchState;
import dev.strategos.core.sim.PlayRules;
import dev.strategos.core.sim.UnitCreated;
import dev.strategos.core.sim.UnitView;
import dev.strategos.core.sim.ai.board.Scouting;
import dev.strategos.core.sim.build.BuildingStore;
import dev.strategos.core.sim.build.BuildingView;
import dev.strategos.core.sim.order.OrderKind;
import dev.strategos.core.sim.replicate.BuildingMemory;
import dev.strategos.core.testkit.SimHarness;
import dev.strategos.core.testkit.VoxelFixtures;
import java.lang.reflect.RecordComponent;
import java.util.List;
import java.util.Objects;
import org.junit.jupiter.api.Test;

/** AI-07: observed-only AI projection, top-level aiVision gating, remembered destinations and start scouting. */
class ObservedAiTest {
    private static final FactionSlot OWN = new FactionSlot(0);
    private static final FactionSlot OPPONENT = new FactionSlot(1);
    private static final TemplateId HORSEMAN = new TemplateId("strategos:unit/horseman");
    private static final long FIVE_MINUTES = 6_000;

    @Test
    void aiVisionOnlyAppliesToTheLabelledTop() {
        var h = match(true);
        h.spawn(OWN, new Vec2d(16, 16), 1, 0);
        int enemy = h.spawn(OPPONENT, new Vec2d(80, 80), 1, 0)[0];
        assertThat(view(h, false).enemyUnits()).isEmpty();
        assertThat(view(h, true).enemyUnits())
                .extracting(ScoutKnowledge.Target::handle)
                .containsExactly(enemy);
        String script = HeadlessMatch.read("ai/skirmish.json");
        assertThat(new ComputerPlayer(0, Levels.PROFILE, Levels.resolve(script, "easy")).topDifficulty())
                .isFalse();
        assertThat(new ComputerPlayer(0, Levels.PROFILE, Levels.resolve(script, "normal")).topDifficulty())
                .isFalse();
        assertThat(new ComputerPlayer(0, Levels.PROFILE, Levels.resolve(script, "hard")).topDifficulty())
                .as("Hard sees through fog no more: the labelled top is very_hard")
                .isFalse();
        assertThat(new ComputerPlayer(0, Levels.PROFILE, Levels.resolve(script, Levels.TOP)).topDifficulty())
                .isTrue();

        var fogged = match(false);
        fogged.spawn(OWN, new Vec2d(16, 16), 1, 0);
        fogged.spawn(OPPONENT, new Vec2d(80, 80), 1, 0);
        assertThat(view(fogged, true).enemyUnits()).isEmpty();
    }

    @Test
    void enemyProjectionExcludesPrivateOrdersAndRawOrderHelpersRefuseEnemies() {
        var h = match(false);
        int ours = h.spawn(OWN, new Vec2d(16, 16), 1, 0)[0];
        int enemy = h.spawn(OPPONENT, new Vec2d(20, 16), 1, 0)[0];
        var state = KernelAccess.state(h.core());
        state.orders().replace(Handle.index(enemy), OrderKind.ATTACK, 16, 16, 0, 0, ours);
        var raw = Objects.requireNonNull(h.core().queries().unit(enemy));
        AiView view = view(h, false);
        assertThat(view.attackTarget(raw)).isZero();
        assertThat(view.building(raw)).isFalse();
        assertThat(view.buildingSite(raw)).isZero();
        assertThat(view.gathering(raw)).isNull();
        assertThat(view.garrisoning(raw)).isFalse();
        assertThat(view.idle(raw)).isFalse();
        var target = view.enemyUnits().getFirst();
        assertThat(target)
                .isEqualTo(new ScoutKnowledge.Target(enemy, OPPONENT, raw.template(), new Vec2d(raw.x(), raw.z())));
        assertThat(ScoutKnowledge.Target.class.getRecordComponents())
                .extracting(RecordComponent::getName)
                .containsExactly("handle", "faction", "template", "position");
    }

    @Test
    void rememberedBuildingSuppliesACoordinateWithoutAnAttackHandle() {
        var h = match(false);
        h.publishAll(VoxelFixtures.flat(96, 96, 32, 1));
        h.submit(PlayerSlot.ADMIN, new SpawnBuilding(FairAiTest.CENTRE, OWN, 8, 8, 0));
        h.runTicks(2);
        var memory = BuildingMemory.empty()
                .observe(new BuildingMemory.Seen(
                        Handle.of(BuildingStore.BASE + 10, 1),
                        FairAiTest.CENTRE,
                        OPPONENT.value(),
                        76,
                        1,
                        73,
                        0,
                        255,
                        h.tick(),
                        4,
                        6));
        var knowledge =
                new AiView(h.core().queries(), 0, new AiBudget(AiBudget.CAP), (f, wave) -> 0, memory, false, 0L);
        Base base = Objects.requireNonNull(Base.of(knowledge));
        assertThat(base.enemy()).isNull();
        assertThat(new Vec2d(base.aimX(), base.aimZ())).isEqualTo(new Vec2d(78, 76));
        assertThat(knowledge.enemyBuildings()).isEmpty();
    }

    @Test
    void hardAiWithAiVisionMayAttackHiddenTargetsWhileNormalAiIsRejected() {
        verifyHiddenAttackUnderAiVision("", true, false);
        verifyHiddenAttackUnderAiVision("normal", true, false);
        verifyHiddenAttackUnderAiVision("hard", true, false);
        verifyHiddenAttackUnderAiVision(Levels.TOP, false, false);
        verifyHiddenAttackUnderAiVision(Levels.TOP, true, true);
    }

    private static void verifyHiddenAttackUnderAiVision(String level, boolean aiVision, boolean expectAccepted) {
        var h = match(aiVision);
        h.publishAll(VoxelFixtures.flat(96, 96, 32, 1));
        h.submit(PlayerSlot.ADMIN, new SpawnBuilding(FairAiTest.CENTRE, OPPONENT, 76, 76, 0));
        h.submit(PlayerSlot.ADMIN, new SpawnUnits(TemplateSet.INFANTRY, OWN, new Vec2d(12.5, 12.5), 1, 0));
        int own = h.step().events().stream()
                .filter(UnitCreated.class::isInstance)
                .mapToInt(e -> ((UnitCreated) e).handle())
                .findFirst()
                .orElseThrow();
        int enemyUnit = h.spawn(OPPONENT, new Vec2d(70.5, 80.5), 1, 0)[0];
        h.runTicks(2);
        int enemyBuilding = h.core().queries().buildings().stream()
                .filter(b -> b.faction() == OPPONENT.value())
                .findFirst()
                .orElseThrow()
                .handle();
        assertThat(h.core().queries().visibleUnit(OWN.value(), enemyUnit)).isFalse();
        assertThat(buildingVisible(h.core().queries(), OWN.value(), enemyBuilding))
                .isFalse();

        if (!level.isEmpty()) {
            String resolved = Levels.resolve(HeadlessMatch.read("ai/skirmish.json"), level);
            h.submit(PlayerSlot.ADMIN, new SetAi(OWN, Levels.PROFILE, resolved));
            h.step();
        }

        PlayerSlot p0 = new PlayerSlot(OWN.value());
        for (int target : new int[] {enemyUnit, enemyBuilding}) {
            int seq = h.submit(p0, Attack.replace(UnitSet.of(own), target));
            h.step();
            CommandResult result = h.results().stream()
                    .filter(r -> r.clientSeq() == seq)
                    .findFirst()
                    .orElseThrow();
            if (expectAccepted) {
                assertThat(result.outcome())
                        .as("level %s (aiVision=%s) attacking hidden target %d", level, aiVision, target)
                        .isEqualTo(CommandOutcome.ACCEPTED);
            } else {
                assertThat(result.outcome())
                        .as("level %s (aiVision=%s) attacking hidden target %d", level, aiVision, target)
                        .isEqualTo(CommandOutcome.REJECTED);
                assertThat(result.firstReason()).isEqualTo(RejectReason.UNKNOWN_TARGET);
            }
        }
    }

    @Test
    void fogFairAiFallsBackToWorkerScoutWhenNoCavalryOrSoldiersExist() {
        List<StartSlot> starts = List.of(new StartSlot(16, 1, 16, 0f), new StartSlot(200, 1, 200, 0f));
        var h = SimHarness.builder()
                .size(256, 256)
                .factions(2)
                .yBand(0, 8, 1)
                .starts(starts)
                .rules(MatchRules.DEFAULTS.withPlay(HeadlessMatch.FOGGED))
                .build();
        h.publishAll(VoxelFixtures.flat(256, 256, 8, 1));
        h.submit(PlayerSlot.ADMIN, new SpawnBuilding(FairAiTest.CENTRE, OWN, 16, 16, 0));
        h.submit(PlayerSlot.ADMIN, new SpawnBuilding(FairAiTest.CENTRE, OPPONENT, 200, 200, 0));
        h.submit(PlayerSlot.ADMIN, new SpawnUnits(TemplateSet.WORKER, OWN, new Vec2d(28, 28), 6, 2));
        String normal = Levels.resolve(HeadlessMatch.read("ai/skirmish.json"), "normal");
        h.submit(PlayerSlot.ADMIN, new SetAi(OWN, Levels.PROFILE, normal));

        long allMask = (1L << starts.size()) - 1L;
        boolean workerScoutDispatched = false;
        long finishedAt = -1;
        for (int tick = 1; tick <= FIVE_MINUTES; tick++) {
            h.step();
            assertPendingAttacksVisible(h);
            ComputerPlayer bot = Objects.requireNonNull(
                    KernelAccess.state(h.core()).aiSlots().get(0));
            int scout = Scouting.scoutHandle(bot.memory());
            if (scout != 0) {
                UnitView unit = h.core().queries().unit(scout);
                if (unit != null && unit.template().equals(TemplateSet.WORKER)) {
                    workerScoutDispatched = true;
                }
            }
            if ((bot.scoutedStartsMask() & allMask) == allMask) {
                finishedAt = h.tick();
                break;
            }
        }
        assertThat(workerScoutDispatched).as("a worker was dispatched as scout").isTrue();
        assertThat(finishedAt)
                .as("enemy start scouted by worker fallback within 5 minutes")
                .isBetween(1L, FIVE_MINUTES);
    }

    @Test
    void fogFairAiScoutsEveryStartWithinFiveMinutesAndPersistsVisitedStarts() {
        verifyScoutingAllStarts(HeadlessMatch.FOGGED);
        verifyScoutingAllStarts(new PlayRules(Victory.CONQUEST, false, true, false));
    }

    private static void verifyScoutingAllStarts(PlayRules play) {
        List<StartSlot> starts = List.of(
                new StartSlot(16, 1, 16, 0f),
                new StartSlot(232, 1, 16, 0f),
                new StartSlot(16, 1, 232, 0f),
                new StartSlot(232, 1, 232, 0f));
        var h = SimHarness.builder()
                .size(256, 256)
                .factions(4)
                .yBand(0, 8, 1)
                .starts(starts)
                .rules(MatchRules.DEFAULTS.withPlay(play))
                .build();
        h.publishAll(VoxelFixtures.flat(256, 256, 8, 1));
        h.submit(PlayerSlot.ADMIN, new SpawnBuilding(FairAiTest.CENTRE, OWN, 16, 16, 0));
        h.submit(PlayerSlot.ADMIN, new SpawnBuilding(FairAiTest.CENTRE, OPPONENT, 232, 232, 0));
        h.submit(PlayerSlot.ADMIN, new SpawnUnits(TemplateSet.WORKER, OWN, new Vec2d(28, 28), 5, 2));
        h.submit(PlayerSlot.ADMIN, new SpawnUnits(HORSEMAN, OWN, new Vec2d(28, 18), 1, 0));
        h.submit(PlayerSlot.ADMIN, new SpawnUnits(TemplateSet.INFANTRY, OPPONENT, new Vec2d(220, 220), 1, 0));
        String normal = Levels.resolve(HeadlessMatch.read("ai/skirmish.json"), "normal");
        h.submit(PlayerSlot.ADMIN, new SetAi(OWN, Levels.PROFILE, normal));

        long allMask = (1L << starts.size()) - 1L;
        long finishedAt = -1;
        for (int tick = 1; tick <= FIVE_MINUTES; tick++) {
            h.step();
            assertPendingAttacksVisible(h);
            ComputerPlayer bot = Objects.requireNonNull(
                    KernelAccess.state(h.core()).aiSlots().get(0));
            if ((bot.scoutedStartsMask() & allMask) == allMask) {
                finishedAt = h.tick();
                break;
            }
        }
        assertThat(finishedAt)
                .as("every start scouted within 5 minutes under %s", play)
                .isBetween(1L, FIVE_MINUTES);

        var restored = MatchCore.restore(h.core().snapshot(), h.core().queries().templates(), CorePorts.of(() -> 0L));
        ComputerPlayer restoredBot =
                Objects.requireNonNull(KernelAccess.state(restored).aiSlots().get(0));
        assertThat(restoredBot.scoutedStartsMask() & allMask).isEqualTo(allMask);
        var restoredView = new AiView(
                restored.queries(),
                0,
                new AiBudget(AiBudget.CAP),
                (f, wave) -> 0,
                restored.buildingMemory(OWN),
                restoredBot.topDifficulty(),
                restoredBot.scoutedStartsMask());
        assertThat(restoredView.scoutKnowledge().unscoutedStarts()).isEmpty();
    }

    private static void assertPendingAttacksVisible(SimHarness h) {
        MatchState s = KernelAccess.state(h.core());
        MatchQueries q = h.core().queries();
        for (CommandEnvelope e : s.pendingCommands()) {
            if (e.issuer().isAdmin() || !(e.command() instanceof Attack attack)) continue;
            int faction = e.issuer().value();
            int target = attack.target();
            boolean visible = BuildingStore.isBuilding(target)
                    ? buildingVisible(q, faction, target)
                    : q.visibleUnit(faction, target);
            assertThat(visible)
                    .as("tick %d faction %d attacked unseen target %d", h.tick(), faction, target)
                    .isTrue();
        }
    }

    private static boolean buildingVisible(MatchQueries q, int faction, int handle) {
        for (BuildingView b : q.buildings()) {
            if (b.handle() == handle) return q.visibleBuilding(faction, b);
        }
        return false;
    }

    private static SimHarness match(boolean aiVision) {
        return SimHarness.builder()
                .size(96, 96)
                .factions(2)
                .yBand(0, 31, 1)
                .rules(MatchRules.DEFAULTS.withPlay(new PlayRules(Victory.NONE, false, false, aiVision)))
                .build();
    }

    private static AiView view(SimHarness h, boolean topDifficulty) {
        return new AiView(
                h.core().queries(),
                0,
                new AiBudget(AiBudget.CAP),
                (f, wave) -> 0,
                BuildingMemory.empty(),
                topDifficulty,
                0L);
    }
}
