package dev.strategos.gametest.suites;

import static dev.strategos.gametest.suites.Units.check;
import static dev.strategos.gametest.suites.Units.core;

import dev.strategos.core.content.ScenarioScript.State;
import dev.strategos.core.content.StartSlot;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.ScenarioObjectivesView;
import dev.strategos.core.protocol.ScenarioObjectivesView.ObjectiveView;
import dev.strategos.core.protocol.Train;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.sim.MatchLifecycle;
import dev.strategos.gametest.MatchFixture;
import dev.strategos.gametest.StrategosTest;
import dev.strategos.gametest.net.MockViewer;
import dev.strategos.mod.StrategosServer;
import dev.strategos.mod.platform.Ids;
import dev.strategos.mod.server.content.Campaigns;
import dev.strategos.mod.server.content.Scenarios;
import dev.strategos.mod.server.match.MatchRuntime;
import dev.strategos.mod.server.net.payload.ScenarioObjectivesPayload;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.world.phys.Vec3;

public final class ScenarioTests {
    private ScenarioTests() {}

    @StrategosTest(batch = "scenario_campaign", arena = "arena_flat_48", timeoutTicks = 600)
    public static void sampleCampaignTrainsAWorkerToWin(GameTestHelper h) {
        var server = h.getLevel().getServer();
        var campaign = Campaigns.load(server, Ids.id("sample_campaign_01"));
        check(campaign.chapters().getFirst().scenarioId().equals("strategos:sample_campaign_01"), "wrong chapter");
        var scenario = Scenarios.load(server, Ids.id("sample_campaign_01"));
        MatchRuntime rt = MatchFixture.createRevealed(h);
        MockViewer owner = seat(h, rt, "scenario-owner", 0);
        Scenarios.apply(
                server,
                rt,
                scenario,
                List.of(new StartSlot(14, 0, 14, 270), new StartSlot(38, 0, 38, 90)),
                core(rt).queries().templates());
        AtomicReference<MockViewer> guest = new AtomicReference<>();
        h.startSequence()
                .thenWaitUntil(() -> check(
                        frames(owner).stream()
                                .anyMatch(view -> states(view).equals(List.of(State.COMPLETED, State.ACTIVE))),
                        "opening objective frame missing"))
                .thenExecute(() -> {
                    owner.capture().clear();
                    guest.set(seat(h, rt, "scenario-guest", 1));
                })
                .thenWaitUntil(() -> {
                    var seen = frames(Objects.requireNonNull(guest.get()));
                    check(
                            seen.size() == 1 && states(seen.getFirst()).equals(List.of(State.COMPLETED)),
                            "late join received " + seen);
                })
                .thenExecute(() -> {
                    check(frames(owner).isEmpty(), "an unchanged objective list was resent");
                    rt.submit(new PlayerSlot(0), new Train(ProdTests.centre(rt).handle(), TemplateSet.WORKER));
                })
                .thenWaitUntil(() -> check(rt.lifecycle() == MatchLifecycle.ENDED, "scenario did not end"))
                .thenWaitUntil(() -> check(
                        frames(owner).stream()
                                .anyMatch(view -> states(view).equals(List.of(State.COMPLETED, State.COMPLETED))),
                        "terminal objective frame missing"))
                .thenExecute(() -> {
                    check(core(rt).snapshot().play().outcome().get(3) == 0, "faction zero did not win");
                    check(
                            frames(Objects.requireNonNull(guest.get())).size() == 1,
                            "private objective completion was sent to faction one");
                    Objects.requireNonNull(guest.get()).close();
                    owner.close();
                })
                .thenSucceed();
    }

    private static List<State> states(ScenarioObjectivesView view) {
        return view.objectives().stream().map(ObjectiveView::state).toList();
    }

    private static MockViewer seat(GameTestHelper h, MatchRuntime rt, String name, int slot) {
        Vec3 at = h.absoluteVec(new Vec3(8.5, 20, 8.5));
        MockViewer viewer = MockViewer.join(h.getLevel(), name, at.x, at.y, at.z, 4);
        PlayerSlot player = new PlayerSlot(slot);
        StrategosServer.get().matches().join(rt, viewer.player().getUUID(), player);
        StrategosServer.get().net().joined(rt, viewer.player(), player);
        return viewer;
    }

    private static List<ScenarioObjectivesView> frames(MockViewer viewer) {
        viewer.poll();
        return viewer.capture().of(ClientboundCustomPayloadPacket.class).stream()
                .map(ClientboundCustomPayloadPacket::payload)
                .filter(ScenarioObjectivesPayload.class::isInstance)
                .map(ScenarioObjectivesPayload.class::cast)
                .map(ScenarioObjectivesPayload::view)
                .toList();
    }
}
