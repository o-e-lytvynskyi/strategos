package dev.strategos.core.sim.ai.hq;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.strategos.core.protocol.Command;
import dev.strategos.core.protocol.Demolish;
import dev.strategos.core.protocol.PlaceBuilding;
import dev.strategos.core.protocol.SpawnDeposit;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.TechId;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.sim.KernelAccess;
import dev.strategos.core.sim.ai.AiBudget;
import dev.strategos.core.sim.ai.AiJob;
import dev.strategos.core.sim.ai.AiMemory;
import dev.strategos.core.sim.ai.AiView;
import dev.strategos.core.sim.ai.DepthScene;
import dev.strategos.core.sim.ai.Slots;
import dev.strategos.core.sim.ai.StrategyScript;
import dev.strategos.core.sim.ai.board.AiState;
import dev.strategos.core.sim.ai.board.Blackboard;
import dev.strategos.core.sim.ai.board.JobCursor;
import dev.strategos.core.sim.ai.board.Treasury;
import dev.strategos.core.sim.ai.board.TreasuryTerms;
import dev.strategos.core.sim.prod.Techs;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * M11 T8 (AI-11.1): the expansion decision, condition by condition, and the bases table it keeps. Each condition is
 * the one that is false while the rest hold.
 */
final class HeadquartersTest {
    private static final TemplateId QUARRY = new TemplateId("strategos:building/quarry_large");

    private static StrategyScript script(int expandFrom) {
        return StrategyScript.parse(
                "{ \"maxWorkers\": 0, \"ratio\": {\"stone\": 1}, \"build\": [], \"soldierQueue\": 0,"
                        + " \"attack\": { \"first\": 100000, \"every\": 600, \"min\": 1, \"muster\": 24, \"announce\": 30 },"
                        + " \"sites\": [], \"expandFrom\": " + expandFrom + " }");
    }

    private static Headquarters hq(StrategyScript script, AiState state) {
        AiMemory memory = new AiMemory();
        return new Headquarters(script, memory, new Blackboard(script, memory, state), 4);
    }

    private static List<Command> think(DepthScene s, StrategyScript script, AiMemory memory, AiState state) {
        return s.think((v, b, sink) ->
                new Headquarters(script, memory, Blackboard.of(script, memory, v, state), 4).think(v, b, sink));
    }

    private static DepthScene town() {
        DepthScene s = new DepthScene();
        var state = KernelAccess.state(s.h.core());
        state.progress().complete(0, new TechId("strategos:phase_town"));
        Techs.reapply(state, null);
        s.h.step();
        return s;
    }

    private static AiView view(DepthScene s) {
        return new AiView(s.h.core().queries(), DepthScene.OWN.value(), new dev.strategos.core.sim.ai.AiBudget(16_000));
    }

    @Test
    void theExpansionTimeIsAScriptFieldInGameMinutes() {
        assertThat(script(8).expandFrom()).isEqualTo(8);
        assertThat(StrategyScript.parse("{\"ratio\": {}, \"build\": [], \"attack\": {\"first\": 1, \"every\": 1}}")
                        .expandFrom())
                .as("absent: as soon as the rules and the economy ask")
                .isZero();
        assertThatThrownBy(() -> script(-1)).hasMessageContaining("expandFrom");
        assertThatThrownBy(() -> script(241)).hasMessageContaining("expandFrom");
    }

    @Test
    void workersWithNoSlotToGoToStrainTheBases() {
        DepthScene s = town();
        s.spawn(DepthScene.WORKER, DepthScene.OWN, 24, 24, 3); // idle: no node in reach holds a slot for them
        assertThat(hq(script(0), new AiState()).strained(view(s))).isTrue();
    }

    @Test
    void freeSlotsOverTheGatherersMeanNoStrain() {
        DepthScene s = town();
        s.h.submit(PlayerSlot.ADMIN, new SpawnDeposit(QUARRY, 40, 40));
        s.h.step();
        assertThat(hq(script(0), new AiState()).strained(view(s))).isFalse();
    }

    @Test
    void aResourceUnderAQuarterOfItsStartIsDepleting() {
        assertThat(Headquarters.depleted(249, 1_000)).isTrue();
        assertThat(Headquarters.depleted(250, 1_000)).isFalse();
        assertThat(Headquarters.depleted(0, 0)).as("nothing to deplete").isFalse();
    }

    @Test
    void theCentreLimitHoldsTheDecisionBackBeforeTown() {
        DepthScene s = new DepthScene();
        s.spawn(DepthScene.WORKER, DepthScene.OWN, 24, 24, 3);
        assertThat(hq(script(0), new AiState()).wantsAnother(view(s), DepthScene.CENTRE))
                .as("one centre is the limit before Town")
                .isFalse();
    }

    @Test
    void theExpansionTimeHoldsTheDecisionBack() {
        DepthScene s = town();
        s.spawn(DepthScene.WORKER, DepthScene.OWN, 24, 24, 3);
        Headquarters late = hq(script(5), new AiState());
        assertThat(late.wantsAnother(view(s), DepthScene.CENTRE))
                .as("before minute 5")
                .isFalse();
        assertThat(hq(script(0), new AiState()).wantsAnother(view(s), DepthScene.CENTRE))
                .as("with no time asked for")
                .isTrue();
    }

    @Test
    void aSeatThatIsNeverStrainedWantsAnotherCentreSixMinutesAfterTheExpansionTime() {
        DepthScene s = town();
        s.h.submit(PlayerSlot.ADMIN, new SpawnDeposit(QUARRY, 40, 40));
        s.h.step();
        Headquarters hq = hq(script(0), new AiState());
        assertThat(hq.strained(view(s))).isFalse();
        assertThat(hq.wantsAnother(view(s), DepthScene.CENTRE))
                .as("not strained, not overdue")
                .isFalse();
        while (s.h.core().queries().tick() < 1_200L * Headquarters.OVERDUE_MINUTES) {
            s.h.step();
        }
        assertThat(hq.strained(view(s))).isFalse();
        assertThat(hq.wantsAnother(view(s), DepthScene.CENTRE)).as("overdue").isTrue();
    }

    @Test
    void anUnfinishedCentreHoldsTheDecisionBack() {
        DepthScene s = town();
        s.spawn(DepthScene.WORKER, DepthScene.OWN, 24, 24, 3);
        // a foundation of a second centre, placed by the admin's hand: still being built
        s.h.submit(
                PlayerSlot.ADMIN,
                new dev.strategos.core.protocol.SpawnBuilding(DepthScene.CENTRE, DepthScene.OWN, 100, 20, 0));
        s.h.step();
        assertThat(hq(script(0), new AiState()).wantsAnother(view(s), DepthScene.CENTRE))
                .as("two stand: the limit is reached")
                .isFalse();
    }

    @Test
    void theBasesTableStaysEmptyWithOneCentreAndHoldsEachCentreFromTheSecond() {
        DepthScene s = town();
        s.spawn(DepthScene.WORKER, DepthScene.OWN, 24, 24, 3);
        AiState state = new AiState();
        StrategyScript script = script(0);
        AiMemory memory = new AiMemory();
        think(s, script, memory, state);
        assertThat(state.bases()).as("one centre: nothing kept").isEmpty();
        assertThat(state.save().bases())
                .as("nothing of bases is saved or hashed")
                .isEmpty();
        s.building(DepthScene.CENTRE, DepthScene.OWN, 100, 20);
        think(s, script, memory, state);
        assertThat(state.bases()).hasSize(2);
        assertThat(state.bases().get(0).id()).as("base 0 is the home").isZero();
        assertThat(state.bases().get(0).anchorX()).isEqualTo(25);
        assertThat(state.bases().get(1).id()).isEqualTo(1);
        assertThat(state.bases().get(1).anchorX()).isEqualTo(105);
        assertThat(state.bases().get(1).founded()).isPositive();
    }

    @Test
    void theStarvingDecisionPlacesTheCentreOnNeutralLand() {
        DepthScene s = town();
        s.spawn(DepthScene.WORKER, DepthScene.OWN, 24, 24, 3);
        s.grant(5_000, 5_000, 5_000, 5_000);
        StrategyScript script = script(0);
        AiMemory memory = new AiMemory();
        AiState state = new AiState();
        List<Command> placed = List.of();
        for (int thinks = 0; thinks < 30 && placed.isEmpty(); thinks++) { // the search goes on over thinks
            placed = think(s, script, memory, state).stream()
                    .filter(PlaceBuilding.class::isInstance)
                    .toList();
        }
        assertThat(placed).hasSize(1);
        assertThat(state.jobs()).as("the search is over").isEmpty();
    }

    private static List<Command> run(AiView v, AiBudget b, StrategyScript script, AiMemory memory, AiState state) {
        List<Command> sent = new ArrayList<>();
        new Headquarters(script, memory, Blackboard.of(script, memory, v, state), 4).think(v, b, sent::add);
        return sent;
    }

    private static List<Command> thinkOnce(DepthScene s, StrategyScript script, AiMemory memory, AiState state) {
        AiBudget b = new AiBudget(AiBudget.CAP);
        return run(Fog.view(s, b, x -> true, false), b, script, memory, state);
    }

    private static boolean has(AiState state, int category) {
        return state.requests().stream().anyMatch(r -> r.category() == category);
    }

    private static int centre(DepthScene s, int atX) {
        return view(s).buildings().stream()
                .filter(b ->
                        b.template().equals(DepthScene.CENTRE) && b.footprint().anchorX() == atX)
                .findFirst()
                .orElseThrow()
                .handle();
    }

    @Test
    void aStrainedFactionWithADepositOnlyInTheFogStillStrains() {
        DepthScene s = town();
        s.spawn(DepthScene.WORKER, DepthScene.OWN, 24, 24, 3);
        s.h.submit(PlayerSlot.ADMIN, new SpawnDeposit(QUARRY, 40, 40));
        s.h.step();
        AiBudget b = new AiBudget(AiBudget.CAP);
        assertThat(hq(script(0), new AiState()).strained(Fog.view(s, b, x -> true, false)))
                .as("seen, the slots are enough")
                .isFalse();
        assertThat(hq(script(0), new AiState()).strained(Fog.view(s, b, x -> x < 35, false)))
                .as("in the fog it is not known, and does not count")
                .isTrue();
    }

    @Test
    void theCentreRequestLapsesIntoACooldownWhichEndsAndTheDecisionIsTakenAfresh() {
        DepthScene s = town();
        s.spawn(DepthScene.WORKER, DepthScene.OWN, 24, 24, 3); // idle: strained, and the stock is nothing
        StrategyScript script = script(0);
        AiMemory memory = new AiMemory();
        AiState state = new AiState();
        thinkOnce(s, script, memory, state);
        assertThat(has(state, Treasury.CENTRE))
                .as("the decision stands: asked for")
                .isTrue();
        assertThat(has(state, Treasury.COOLDOWN)).isFalse();
        for (long tick = 0; tick < TreasuryTerms.CENTRE_PATIENCE + 100; tick += 20) {
            s.ticks(20);
            thinkOnce(s, script, memory, state);
        }
        assertThat(has(state, Treasury.CENTRE)).as("past its patience: dropped").isFalse();
        assertThat(has(state, Treasury.COOLDOWN)).as("and the cooldown stands").isTrue();
        for (long tick = 0; tick < TreasuryTerms.CENTRE_COOLDOWN; tick += 20) {
            s.ticks(20);
            thinkOnce(s, script, memory, state);
        }
        assertThat(has(state, Treasury.COOLDOWN)).as("the cooldown ended").isFalse();
        thinkOnce(s, script, memory, state);
        assertThat(has(state, Treasury.CENTRE))
                .as("strain re-checked: still strained, asked for again")
                .isTrue();
    }

    @Test
    void aLostHomeWithdrawsTheCentreRequest() {
        DepthScene s = town();
        s.spawn(DepthScene.WORKER, DepthScene.OWN, 24, 24, 3);
        StrategyScript script = script(0);
        AiMemory memory = new AiMemory();
        AiState state = new AiState();
        thinkOnce(s, script, memory, state);
        assertThat(has(state, Treasury.CENTRE)).isTrue();
        s.h.submit(new PlayerSlot(DepthScene.OWN.value()), new Demolish(centre(s, 20)));
        s.h.step();
        thinkOnce(s, script, memory, state);
        assertThat(has(state, Treasury.CENTRE))
                .as("no centre to found another from")
                .isFalse();
    }

    @Test
    void aSearchThatFindsNoSiteWithdrawsTheRequestAtOnceAndStandsTheCooldown() {
        DepthScene s = town();
        s.spawn(DepthScene.WORKER, DepthScene.OWN, 24, 24, 3);
        s.grant(5_000, 5_000, 5_000, 5_000);
        StrategyScript script = script(0);
        AiMemory memory = new AiMemory();
        AiState state = new AiState();
        List<Command> sent = new ArrayList<>();
        for (int thinks = 0; thinks < 40 && !has(state, Treasury.COOLDOWN); thinks++) {
            AiBudget b = new AiBudget(AiBudget.CAP);
            sent.addAll(run(Fog.view(s, b, x -> true, true), b, script, memory, state)); // no place takes a centre
            s.ticks(20);
        }
        assertThat(has(state, Treasury.COOLDOWN))
                .as("no site: the cooldown stands")
                .isTrue();
        assertThat(has(state, Treasury.CENTRE))
                .as("and nothing is kept for the centre")
                .isFalse();
        assertThat(sent).noneMatch(PlaceBuilding.class::isInstance);
        assertThat(memory.get(Slots.PLACED))
                .as("the other placements' retry clock is not set")
                .isZero();
    }

    @Test
    void aSearchBegunIsTakenUpWhateverTheStockDoes() {
        DepthScene s = town();
        s.spawn(DepthScene.WORKER, DepthScene.OWN, 24, 24, 3); // strained; nothing in the stock
        StrategyScript script = script(0);
        AiMemory memory = new AiMemory();
        AiState state = new AiState();
        AiBudget small = new AiBudget(AiBudget.CAP);
        AiView v = Fog.view(s, small, x -> true, false);
        ExpansionJob job = ExpansionJob.of(v, DepthScene.CENTRE, script.ratio());
        AiJob.Step first = job.advance(v, small, 0, 700);
        assertThat(first.done()).isFalse();
        state.putJob(new JobCursor(ExpansionJob.KIND, first.cursor(), v.tick(), job.key()));
        thinkOnce(s, script, memory, state);
        assertThat(state.jobs())
                .as("the cursor moved on, or the search ended, though the stock covers nothing")
                .noneMatch(c -> c.cursor() == first.cursor());
    }

    @Test
    void aLostCentresRowGoesAndATableOfOneIsEmptyAgain() {
        DepthScene s = town();
        s.spawn(DepthScene.WORKER, DepthScene.OWN, 24, 24, 3);
        s.building(DepthScene.CENTRE, DepthScene.OWN, 100, 20);
        StrategyScript script = script(0);
        AiMemory memory = new AiMemory();
        AiState state = new AiState();
        thinkOnce(s, script, memory, state);
        assertThat(state.bases()).hasSize(2);
        s.h.submit(new PlayerSlot(DepthScene.OWN.value()), new Demolish(centre(s, 100)));
        s.h.step();
        thinkOnce(s, script, memory, state);
        assertThat(state.bases())
                .as("the second is lost: one centre, nothing kept")
                .isEmpty();
        s.building(DepthScene.CENTRE, DepthScene.OWN, 100, 20);
        thinkOnce(s, script, memory, state);
        assertThat(state.bases()).hasSize(2);
        s.h.submit(new PlayerSlot(DepthScene.OWN.value()), new Demolish(centre(s, 20))); // the home is lost
        s.h.step();
        thinkOnce(s, script, memory, state);
        assertThat(state.bases()).as("the survivor alone: nothing kept").isEmpty();
    }
}
