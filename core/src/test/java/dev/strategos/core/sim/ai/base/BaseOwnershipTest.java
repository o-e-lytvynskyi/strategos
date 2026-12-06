package dev.strategos.core.sim.ai.base;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.protocol.Command;
import dev.strategos.core.protocol.Gather;
import dev.strategos.core.protocol.Move;
import dev.strategos.core.protocol.SpawnDeposit;
import dev.strategos.core.shared.Hasher;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.sim.ai.AiMemory;
import dev.strategos.core.sim.ai.AiView;
import dev.strategos.core.sim.ai.DepthScene;
import dev.strategos.core.sim.ai.StrategyScript;
import dev.strategos.core.sim.ai.board.AiState;
import dev.strategos.core.sim.ai.board.BaseRecord;
import dev.strategos.core.sim.ai.board.Blackboard;
import dev.strategos.core.sim.ai.board.WorkerRecord;
import dev.strategos.core.sim.ai.hq.Headquarters;
import dev.strategos.core.sim.build.BuildingView;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * M11 T9 (AI-11, §2.5): worker ownership. A worker joins the base nearest it, a lost base's workers return to the
 * nearest base, Headquarters moves a bounded number from the base with most to spare to the starving one in a fixed
 * order, a base works only from its own reach, and a faction with one base stores and hashes nothing.
 */
final class BaseOwnershipTest {
    private static final TemplateId QUARRY = new TemplateId("strategos:building/quarry_large");
    private static final StrategyScript SCRIPT = StrategyScript.parse(
            "{ \"maxWorkers\": 8, \"ratio\": {\"stone\": 1}, \"build\": [], \"housingMargin\": 0, \"soldierQueue\": 0,"
                    + " \"attack\": { \"first\": 100000, \"every\": 600, \"min\": 1, \"muster\": 24, \"announce\": 30 },"
                    + " \"sites\": [] }");

    private final DepthScene s = new DepthScene();
    private final AiState state = new AiState();
    private final AiMemory memory = new AiMemory();

    private void deposit(int x, int z) {
        s.h.submit(PlayerSlot.ADMIN, new SpawnDeposit(QUARRY, x, z));
        s.h.step();
    }

    /** Rows for every own centre, in the order of their handles: base 0 is the first. */
    private void rows() {
        AiView v = new AiView(s.h.core().queries(), DepthScene.OWN.value(), new dev.strategos.core.sim.ai.AiBudget(1));
        int id = 0;
        for (BuildingView b : v.buildings()) {
            if (v.isCentre(b)) {
                state.putBase(new BaseRecord(
                        id++, b.handle(), b.footprint().anchorX(), b.footprint().anchorZ(), 0));
            }
        }
    }

    private List<Command> bases() {
        return s.think((v, b, sink) ->
                new BaseManager(SCRIPT, memory, Blackboard.of(SCRIPT, memory, v, state), 2).think(v, b, sink));
    }

    private List<Command> headquarters() {
        return s.think((v, b, sink) ->
                new Headquarters(SCRIPT, memory, Blackboard.of(SCRIPT, memory, v, state), 4).think(v, b, sink));
    }

    private int owner(int unit) {
        return state.workers().stream()
                .filter(w -> w.unit() == unit)
                .mapToInt(WorkerRecord::base)
                .findFirst()
                .orElse(-1);
    }

    @Test
    void aNewWorkerJoinsTheBaseNearestIt() {
        s.building(DepthScene.CENTRE, DepthScene.OWN, 140, 20);
        rows();
        int home = s.spawn(DepthScene.WORKER, DepthScene.OWN, 28, 28, 1)[0];
        int far = s.spawn(DepthScene.WORKER, DepthScene.OWN, 135, 30, 1)[0];
        bases();
        assertThat(owner(home)).isZero();
        assertThat(owner(far)).isEqualTo(1);
    }

    @Test
    void aSingleBaseStoresNothingAndTheStateStaysEmpty() {
        s.spawn(DepthScene.WORKER, DepthScene.OWN, 28, 28, 3);
        bases();
        assertThat(state.workers()).isEmpty();
        assertThat(state.isEmpty()).isTrue();
    }

    @Test
    void theOwnersAreHashedOnlyWhenThereAreSome() {
        AiState a = new AiState();
        a.putBase(new BaseRecord(0, 1, 2, 3, 4));
        long without = a.mix(Hasher.start(7));
        a.putWorker(new WorkerRecord(5, 0));
        assertThat(a.mix(Hasher.start(7))).isNotEqualTo(without);
        a.removeWorker(5);
        assertThat(a.mix(Hasher.start(7))).isEqualTo(without);
        assertThat(a.save().workers()).isEmpty();
    }

    @Test
    void aLostBasesWorkersReturnToTheNearestBase() {
        s.building(DepthScene.CENTRE, DepthScene.OWN, 140, 20);
        s.building(DepthScene.CENTRE, DepthScene.OWN, 20, 140);
        rows();
        int w = s.spawn(DepthScene.WORKER, DepthScene.OWN, 30, 120, 1)[0]; // by the third base
        bases();
        assertThat(owner(w)).isEqualTo(2);
        state.removeBase(2); // its centre is lost: its row goes
        bases();
        assertThat(owner(w)).as("nearest of the two that stand").isZero();
    }

    @Test
    void aWorkerIsSentToANodeOfItsOwnBaseNotToAnotherBasesCloserOne() {
        s.building(DepthScene.CENTRE, DepthScene.OWN, 140, 20);
        rows();
        deposit(20, 100); // 75 from home, 144 from the second centre: only home reaches it
        deposit(150, 40); // by the second centre
        int w = s.spawn(DepthScene.WORKER, DepthScene.OWN, 30, 90, 1)[0]; // standing nearer the first deposit
        bases(); // joins home (the nearest base)
        assertThat(owner(w)).isZero();
        state.putWorker(new WorkerRecord(w, 1)); // now the second base's
        assertThat(bases().stream().filter(Gather.class::isInstance).map(c -> (Gather) c))
                .as("it works from its own base's node")
                .allMatch(g -> g.x() > 100);
    }

    @Test
    void headquartersMovesTheFewestOfTheNearestWorkersToTheStarvingBase() {
        s.building(DepthScene.CENTRE, DepthScene.OWN, 140, 20);
        rows();
        deposit(150, 40); // by the second base only, with slots to fill
        int[] ws = new int[10];
        for (int i = 0; i < 10; i++) {
            ws[i] = s.spawn(DepthScene.WORKER, DepthScene.OWN, 30 + 8 * i, 30, 1)[0]; // all at home, the last nearest
        }
        bases(); // stamps them all: the farthest east may be nearer base 1
        for (int w : ws) {
            state.putWorker(new WorkerRecord(w, 0)); // they all work for home
        }
        List<Command> sent = headquarters();
        List<Move> moves =
                sent.stream().filter(Move.class::isInstance).map(c -> (Move) c).toList();
        assertThat(moves).hasSize(1);
        List<Integer> moved = java.util.stream.IntStream.of(moves.get(0).units().toArray())
                .boxed()
                .toList();
        assertThat(moved.size()).as("bounded").isBetween(1, TRANSFER);
        List<Integer> nearest = new ArrayList<>();
        for (int i = 9; nearest.size() < moved.size(); i--) {
            nearest.add(ws[i]);
        }
        assertThat(moved).as("the nearest to the receiving centre first").containsExactlyInAnyOrderElementsOf(nearest);
        for (int w : moved) {
            assertThat(owner(w)).isEqualTo(1);
        }
    }

    private static final int TRANSFER = 4;

    @Test
    void theFloorIsTheSlotsCappedByTheEvenSplitAndNeverOverBooksTheWorkers() {
        assertThat(BaseRoster.floor(new BaseRoster.Reach(3, 3), 10, 2)).isEqualTo(3);
        assertThat(BaseRoster.floor(new BaseRoster.Reach(50, 50), 10, 2)).isEqualTo(5);
        assertThat(3 * BaseRoster.floor(new BaseRoster.Reach(50, 50), 10, 3)).isLessThanOrEqualTo(10);
        assertThat(BaseRoster.starving(new BaseRoster.Reach(5, 0), 1, 5))
                .as("no free slot")
                .isFalse();
        assertThat(BaseRoster.starving(new BaseRoster.Reach(5, 2), 1, 5)).isTrue();
        assertThat(BaseRoster.starving(new BaseRoster.Reach(5, 2), 5, 5)).isFalse();
    }

    private int centreAt(int x, int z) {
        AiView v = new AiView(s.h.core().queries(), DepthScene.OWN.value(), new dev.strategos.core.sim.ai.AiBudget(1));
        return v.buildings().stream()
                .filter(b -> b.template().equals(DepthScene.CENTRE)
                        && b.footprint().anchorX() == x
                        && b.footprint().anchorZ() == z)
                .findFirst()
                .orElseThrow()
                .handle();
    }

    private long owned(int base) {
        return state.workers().stream().filter(w -> w.base() == base).count();
    }

    @Test
    void anIdleWorkerWithNothingInItsBasesReachIsAdoptedByABaseThatHasWork() {
        s.building(DepthScene.CENTRE, DepthScene.OWN, 140, 20);
        rows();
        deposit(150, 40); // by the second base only: home has no node at all in its reach
        int[] ws = s.spawn(DepthScene.WORKER, DepthScene.OWN, 28, 28, 3);
        for (int w : ws) {
            state.putWorker(new WorkerRecord(w, 0));
        }
        List<Command> sent = bases();
        assertThat(sent.stream().filter(Gather.class::isInstance))
                .as("they are put to work")
                .isNotEmpty();
        assertThat(owned(1)).as("and their owner is the base that has work").isPositive();
    }

    @Test
    void severalThinksConvergeWithoutOscillation() {
        s.building(DepthScene.CENTRE, DepthScene.OWN, 140, 20);
        rows();
        deposit(150, 40);
        int[] ws = s.spawn(DepthScene.WORKER, DepthScene.OWN, 28, 28, 10);
        for (int w : ws) {
            state.putWorker(new WorkerRecord(w, 0));
        }
        List<Long> second = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            bases();
            headquarters();
            second.add(owned(1));
        }
        for (int i = 1; i < second.size(); i++) {
            assertThat(second.get(i)).as("think %d: never gives back", i).isGreaterThanOrEqualTo(second.get(i - 1));
        }
        assertThat(second.get(second.size() - 1)).isEqualTo(second.get(second.size() - 2));
        assertThat(owned(0) + owned(1)).isEqualTo(10);
    }

    @Test
    void threeBasesEachGetTheirShareAndNoWorkerKeepsAMissingOwner() {
        s.building(DepthScene.CENTRE, DepthScene.OWN, 140, 20);
        s.building(DepthScene.CENTRE, DepthScene.OWN, 20, 140);
        rows();
        deposit(150, 40);
        deposit(80, 148); // by the third base only
        int[] ws = s.spawn(DepthScene.WORKER, DepthScene.OWN, 28, 28, 12);
        for (int w : ws) {
            state.putWorker(new WorkerRecord(w, 0));
        }
        for (int i = 0; i < 6; i++) {
            bases();
            headquarters();
        }
        assertThat(owned(1)).isPositive();
        assertThat(owned(2)).isPositive();
        assertThat(state.workers()).allMatch(w -> w.base() >= 0 && w.base() <= 2);
    }

    @Test
    void aDeadWorkersOwnerIsForgotten() {
        s.building(DepthScene.CENTRE, DepthScene.OWN, 140, 20);
        rows();
        state.putWorker(new WorkerRecord(987_654, 1)); // no such unit
        s.spawn(DepthScene.WORKER, DepthScene.OWN, 28, 28, 1);
        bases();
        assertThat(owner(987_654)).isEqualTo(-1);
        assertThat(state.workers()).hasSize(1);
    }

    @Test
    void aWorkerSentToABaseThatIsThenLostReturnsToTheNearestBase() {
        s.building(DepthScene.CENTRE, DepthScene.OWN, 140, 20);
        s.building(DepthScene.CENTRE, DepthScene.OWN, 20, 140);
        rows();
        int w = s.spawn(DepthScene.WORKER, DepthScene.OWN, 30, 60, 1)[0]; // nearest home
        bases();
        state.putWorker(new WorkerRecord(w, 2)); // sent to the third base
        s.h.submit(new PlayerSlot(DepthScene.OWN.value()), new dev.strategos.core.protocol.Demolish(centreAt(20, 140)));
        s.ticks(100);
        headquarters(); // its row goes with the centre, as it would in play
        bases();
        assertThat(state.bases()).extracting(BaseRecord::id).doesNotContain(2);
        assertThat(owner(w)).as("the base nearest it that stands").isNotEqualTo(2);
    }

    @Test
    void theTableStopsAtItsCapAndTheRestFallBackToTheNearestBase() {
        s.building(DepthScene.CENTRE, DepthScene.OWN, 140, 20);
        rows();
        s.spawn(DepthScene.WORKER, DepthScene.OWN, 28, 28, 130);
        s.spawn(DepthScene.WORKER, DepthScene.OWN, 135, 30, 130);
        bases();
        assertThat(state.workers()).hasSize(AiState.MAX_WORKERS);
    }

    @Test
    void aMoveTheSinkDropsLeavesTheWorkerTheNewBasesToSendWhenItIsIdle() {
        s.building(DepthScene.CENTRE, DepthScene.OWN, 140, 20);
        rows();
        deposit(150, 40);
        int[] ws = s.spawn(DepthScene.WORKER, DepthScene.OWN, 28, 28, 6);
        for (int w : ws) {
            state.putWorker(new WorkerRecord(w, 0));
        }
        List<Command> kept =
                s.think((v, b, sink) -> new Headquarters(SCRIPT, memory, Blackboard.of(SCRIPT, memory, v, state), 4)
                        .think(v, b, c -> {
                            if (!(c instanceof Move)) {
                                sink.send(c); // the Move is dropped
                            }
                        }));
        assertThat(kept).noneMatch(Move.class::isInstance);
        assertThat(owned(1)).as("the owner changed with the order").isPositive();
        List<Command> next = bases(); // the workers are idle at home still
        assertThat(next.stream().filter(Gather.class::isInstance).map(c -> (Gather) c))
                .as("the new base sends them to its own nodes")
                .anyMatch(g -> g.x() > 100);
    }
}
