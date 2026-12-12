package dev.strategos.gametest.suites;

import static dev.strategos.gametest.suites.Units.check;
import static dev.strategos.gametest.suites.Units.core;

import dev.strategos.core.client.model.ClientMatchModel;
import dev.strategos.core.protocol.Demolish;
import dev.strategos.core.protocol.MatchNews;
import dev.strategos.core.protocol.SpawnBuilding;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.shared.Victory;
import dev.strategos.core.shared.Victory.Flag;
import dev.strategos.core.sim.PlayRules;
import dev.strategos.core.sim.victory.VictoryRules;
import dev.strategos.core.testkit.SimHarness;
import dev.strategos.gametest.MatchFixture;
import dev.strategos.gametest.StrategosTest;
import dev.strategos.gametest.net.MockViewer;
import dev.strategos.mod.StrategosServer;
import dev.strategos.mod.server.match.MatchRuntime;
import dev.strategos.mod.server.net.payload.MatchEventPayload;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.world.phys.Vec3;

/**
 * MATCH-10 in a real server match (M14 §2.6): when a wonder completes and is later destroyed, both countdown start and
 * cancel {@link MatchNews} reach every seated player's client view.
 */
public final class CountdownTests {
    private static final TemplateId CENTRE = new TemplateId("strategos:building/civic_centre");
    private static final TemplateId WONDER = new TemplateId("strategos:building/wonder");
    private static final PlayerSlot P0 = new PlayerSlot(0);

    private CountdownTests() {}

    /** MATCH-10: two players in different factions each receive countdown start and cancel news for a wonder. */
    @StrategosTest(arena = "arena_flat_48", timeoutTicks = 400)
    public static void everyPlayerSees(GameTestHelper h) {
        PlayRules rules = new PlayRules(Victory.of(Flag.CONQUEST, Flag.WONDER), false, true, false);
        MatchRuntime rt = MatchFixture.create(
                h, MatchFixture.options(SimHarness.DEFAULT_SEED, h).withPlay(rules));
        int matchId = rt.id().value();
        rt.submit(PlayerSlot.ADMIN, new SpawnBuilding(CENTRE, new FactionSlot(0), 2, 2, 0));
        rt.submit(PlayerSlot.ADMIN, new SpawnBuilding(CENTRE, new FactionSlot(1), 34, 34, 0));
        // Seat both viewers before the wonder is spawned so they receive live OutputAppliers broadcasts.
        MockViewer a = BuildingTests.seated(h, rt, "strat-cd-a", 0);
        MockViewer b = BuildingTests.seated(h, rt, "strat-cd-b", 1);
        ClientMatchModel modelA = new ClientMatchModel();
        ClientMatchModel modelB = new ClientMatchModel();
        List<MatchNews> seenA = new ArrayList<>();
        List<MatchNews> seenB = new ArrayList<>();
        List<MockViewer> lateHolder = new ArrayList<>();
        ClientMatchModel modelC = new ClientMatchModel();
        List<MatchNews> seenC = new ArrayList<>();
        int[] wonderHandle = {-1};
        long[] expectedEnd = {-1};

        h.startSequence()
                .thenExecute(() -> {
                    drainNews(a, modelA, matchId, seenA);
                    drainNews(b, modelB, matchId, seenB);
                    check(seenA.isEmpty() && seenB.isEmpty(), "expected no countdown news before wonder spawns");
                    rt.submit(PlayerSlot.ADMIN, new SpawnBuilding(WONDER, new FactionSlot(0), 2, 20, 0));
                })
                .thenWaitUntil(() -> {
                    drainNews(a, modelA, matchId, seenA);
                    drainNews(b, modelB, matchId, seenB);
                    var wonder = core(rt).queries().buildings().stream()
                            .filter(v -> v.template().equals(WONDER) && v.faction() == 0)
                            .findFirst()
                            .orElse(null);
                    check(wonder != null, "wonder has not spawned yet");
                    wonderHandle[0] = wonder.handle();
                    var active = core(rt).queries().countdowns();
                    check(active.size() == 1, "countdown has not started yet");
                    expectedEnd[0] = active.getFirst().endTick();
                    check(
                            active.getFirst().endTick() - core(rt).queries().tick()
                                    <= VictoryRules.DEFAULT_WONDER_HOLD_TICKS,
                            "unexpected countdown duration");
                    check(
                            modelA.countdowns().size() == 1
                                    && modelB.countdowns().size() == 1,
                            "both players did not see live countdown start yet: A="
                                    + modelA.countdowns()
                                    + " B="
                                    + modelB.countdowns());
                    check(
                            hasKind(seenA, MatchNews.COUNTDOWN_START) && hasKind(seenB, MatchNews.COUNTDOWN_START),
                            "missing live countdown start news");
                    check(
                            modelA.countdowns().getFirst().endTick() == expectedEnd[0]
                                    && modelB.countdowns().getFirst().endTick() == expectedEnd[0],
                            "countdown endTick mismatch across players");
                })
                .thenExecute(() -> {
                    // Verify NetViews join replay for a viewer joining mid-countdown.
                    Vec3 at = h.absoluteVec(new Vec3(8.5, 20, 8.5));
                    MockViewer c = MockViewer.join(h.getLevel(), "strat-cd-c", at.x, at.y, at.z, 4);
                    StrategosServer.get().matches().join(rt, c.player().getUUID(), PlayerSlot.ADMIN);
                    StrategosServer.get().net().joined(rt, c.player(), PlayerSlot.ADMIN);
                    lateHolder.add(c);
                })
                .thenWaitUntil(() -> {
                    MockViewer c = lateHolder.getFirst();
                    drainNews(c, modelC, matchId, seenC);
                    check(
                            hasKind(seenC, MatchNews.COUNTDOWN_START)
                                    && modelC.countdowns().size() == 1
                                    && modelC.countdowns().getFirst().endTick() == expectedEnd[0],
                            "late joiner did not receive countdown start replay: " + seenC);
                })
                .thenExecute(() -> rt.submit(P0, new Demolish(wonderHandle[0])))
                .thenWaitUntil(() -> {
                    MockViewer c = lateHolder.getFirst();
                    drainNews(a, modelA, matchId, seenA);
                    drainNews(b, modelB, matchId, seenB);
                    drainNews(c, modelC, matchId, seenC);
                    check(
                            core(rt).queries().countdowns().isEmpty(),
                            "server countdown was not cancelled after wonder destruction");
                    check(
                            modelA.countdowns().isEmpty()
                                    && modelB.countdowns().isEmpty()
                                    && modelC.countdowns().isEmpty(),
                            "players did not see countdown cancel yet: A="
                                    + modelA.countdowns()
                                    + " B="
                                    + modelB.countdowns()
                                    + " C="
                                    + modelC.countdowns());
                    check(
                            hasKind(seenA, MatchNews.COUNTDOWN_CANCEL)
                                    && hasKind(seenB, MatchNews.COUNTDOWN_CANCEL)
                                    && hasKind(seenC, MatchNews.COUNTDOWN_CANCEL),
                            "missing live countdown cancel news: A=" + seenA + " B=" + seenB + " C=" + seenC);
                })
                .thenExecute(() -> {
                    a.close();
                    b.close();
                    lateHolder.getFirst().close();
                })
                .thenSucceed();
    }

    private static void drainNews(MockViewer viewer, ClientMatchModel model, int matchId, List<MatchNews> seen) {
        viewer.poll();
        for (ClientboundCustomPayloadPacket p : viewer.capture().of(ClientboundCustomPayloadPacket.class)) {
            if (p.payload() instanceof MatchEventPayload m && m.news().matchId() == matchId) {
                model.accept(m.news(), matchId);
                seen.add(m.news());
            }
        }
    }

    private static boolean hasKind(List<MatchNews> list, int kind) {
        for (MatchNews n : list) {
            if (n.kind() == kind) {
                return true;
            }
        }
        return false;
    }
}
