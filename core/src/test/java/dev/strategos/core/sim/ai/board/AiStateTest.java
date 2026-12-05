package dev.strategos.core.sim.ai.board;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

/** M11 T5 (AI-10): the planner's state is bounded, ordered, hashed field by field, and empty until written. */
class AiStateTest {
    private static final List<Integer> UNITS = List.of(4, 5, 6);

    static BaseRecord base(int id) {
        return new BaseRecord(id, 100 + id, 10, 20, 30);
    }

    static PlanRecord plan(int id) {
        return new PlanRecord(id, 1, 2, 3, 4, 5, 6, 7, 8, UNITS);
    }

    static ArmyRecord army(int id) {
        return new ArmyRecord(id, 1, 2, 3, UNITS);
    }

    static RequestRecord request(int requester) {
        return new RequestRecord(requester, 1, 2, "strategos:building/house", 3, 4, 5, 6);
    }

    static JobCursor job(int kind) {
        return new JobCursor(kind, 1, 2, 3);
    }

    /** One of everything. */
    static AiState filled() {
        AiState s = new AiState();
        s.putBase(base(1));
        s.putPlan(plan(1));
        s.putArmy(army(1));
        s.addRequest(request(1));
        s.putJob(job(1));
        return s;
    }

    @Test
    void aNewStateIsEmptyAndAnyWriteMakesItNot() {
        assertThat(new AiState().isEmpty()).isTrue();
        assertThat(new AiState().save()).isEqualTo(AiState.Saved.EMPTY);
        AiState s = new AiState();
        s.putBase(base(1));
        assertThat(s.isEmpty()).isFalse();
        assertThat(s.removeBase(1)).isTrue();
        assertThat(s.isEmpty()).isTrue();
        s.addRequest(request(1));
        assertThat(s.isEmpty()).isFalse();
        s.removeRequest(0);
        assertThat(s.isEmpty()).isTrue();
    }

    @Test
    void everyListRefusesAnAddPastItsCap() {
        AiState s = new AiState();
        for (int k = 0; k < AiState.MAX_BASES; k++) {
            s.putBase(base(k));
        }
        for (int k = 0; k < AiState.MAX_PLANS; k++) {
            s.putPlan(plan(k));
        }
        for (int k = 0; k < AiState.MAX_ARMIES; k++) {
            s.putArmy(army(k));
        }
        for (int k = 0; k < AiState.MAX_REQUESTS; k++) {
            s.addRequest(request(k));
        }
        for (int k = 0; k < AiState.MAX_JOBS; k++) {
            s.putJob(job(k));
        }
        assertThatThrownBy(() -> s.putBase(base(99))).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> s.putPlan(plan(99))).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> s.putArmy(army(99))).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> s.addRequest(request(99))).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> s.putJob(job(99))).isInstanceOf(IllegalStateException.class);
        s.putBase(new BaseRecord(3, 1, 1, 1, 1)); // a replace at the cap is not an add
        assertThat(s.bases()).hasSize(AiState.MAX_BASES);
        assertThat(s.bases().get(3).centre()).isEqualTo(1);
    }

    @Test
    void basesPlansArmiesAndJobsStayInIdOrderAndRequestsInTheOrderQueued() {
        AiState s = new AiState();
        s.putBase(base(5));
        s.putBase(base(2));
        s.putBase(base(7));
        assertThat(s.bases()).extracting(BaseRecord::id).containsExactly(2, 5, 7);
        s.putJob(job(3));
        s.putJob(job(1));
        assertThat(s.jobs()).extracting(JobCursor::kind).containsExactly(1, 3);
        s.addRequest(request(9));
        s.addRequest(request(2));
        assertThat(s.requests()).extracting(RequestRecord::requester).containsExactly(9, 2);
        s.setRequest(0, new RequestRecord(9, 1, 2, "x", 3, 4, 5, 99));
        assertThat(s.requests().get(0).lastAsked()).isEqualTo(99);
        assertThat(s.removeBase(5)).isTrue();
        assertThat(s.removeBase(5)).isFalse();
        assertThat(s.bases()).extracting(BaseRecord::id).containsExactly(2, 7);
    }

    @Test
    void recordsValidateTheirOwnBounds() {
        List<Integer> many = new ArrayList<>();
        for (int k = 0; k <= PlanRecord.MEMBERS; k++) {
            many.add(k);
        }
        assertThatThrownBy(() -> new PlanRecord(1, 1, 1, 1, 1, 1, 1, 1, 1, many))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new PlanRecord(1, 1, 1, 1, 1, 1, 1, 1, 1, UNITS, 1_001))
                .as("a threshold is thousandths of a ratio")
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new PlanRecord(1, 1, 1, 1, 1, 1, 1, 1, 1, UNITS, -1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ArmyRecord(1, 1, 1, 1, many)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RequestRecord(1, 1, 1, "x".repeat(RequestRecord.ITEM + 1), 1, 1, 1, 1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(new PlanRecord(1, 1, 1, 1, 1, 1, 1, 1, 1, many.subList(0, PlanRecord.MEMBERS)))
                .isNotNull();
    }

    @Test
    void saveAndRestoreGiveTheSameStateAndHash() {
        AiState s = filled();
        AiState back = new AiState();
        back.restore(s.save());
        assertThat(back.save()).isEqualTo(s.save());
        assertThat(back.mix(7)).isEqualTo(s.mix(7));
    }

    @Test
    void restoreRefusesListsPastTheirCapsOrOutOfOrder() {
        List<BaseRecord> nine = new ArrayList<>();
        for (int k = 0; k <= AiState.MAX_BASES; k++) {
            nine.add(base(k));
        }
        AiState.Saved tooMany = new AiState.Saved(nine, List.of(), List.of(), List.of(), List.of());
        assertThat(tooMany.problem()).contains("bases").contains("capped at 8");
        assertThatThrownBy(() -> new AiState().restore(tooMany)).isInstanceOf(IllegalArgumentException.class);
        AiState.Saved unordered =
                new AiState.Saved(List.of(base(2), base(1)), List.of(), List.of(), List.of(), List.of());
        assertThat(unordered.problem()).contains("ascending id order");
        AiState.Saved repeated = new AiState.Saved(List.of(), List.of(), List.of(), List.of(), List.of(job(1), job(1)));
        assertThat(repeated.problem()).contains("jobs");
    }

    /** M11 T12: an army with no age and no foes hashes as it did before they were kept. */
    @Test
    void anArmyWithoutAgeOrFoesHashesAsItAlwaysDid() {
        long old = 1;
        for (long v : new long[] {1, 1, 2, 3, UNITS.size(), 4, 5, 6}) {
            old = dev.strategos.core.shared.Hasher.mix(old, v);
        }
        assertThat(army(1).mix(1)).isEqualTo(old);
        assertThat(new ArmyRecord(1, 2, 3, 4, UNITS, 5, 6, List.of(7)).mix(1))
                .isNotEqualTo(new ArmyRecord(1, 2, 3, 4, UNITS).mix(1));
    }

    @Test
    void anArmyKeepsAtMostThreeHundredFoes() {
        List<Integer> many = new ArrayList<>();
        for (int k = 0; k <= ArmyRecord.MEMBERS; k++) {
            many.add(k);
        }
        assertThatThrownBy(() -> new ArmyRecord(1, 1, 1, 1, UNITS, 1, 1, many))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void theHashChangesWithEveryField() {
        long base = filled().mix(1);
        List<Consumer<AiState>> edits = List.of(
                s -> s.putBase(new BaseRecord(1, 101 + 1, 10, 20, 30)),
                s -> s.putBase(new BaseRecord(1, 101, 11, 20, 30)),
                s -> s.putBase(new BaseRecord(1, 101, 10, 21, 30)),
                s -> s.putBase(new BaseRecord(1, 101, 10, 20, 31)),
                s -> s.putBase(new BaseRecord(2, 101, 10, 20, 30)),
                s -> s.putPlan(new PlanRecord(2, 1, 2, 3, 4, 5, 6, 7, 8, UNITS)),
                s -> s.putPlan(new PlanRecord(1, 9, 2, 3, 4, 5, 6, 7, 8, UNITS)),
                s -> s.putPlan(new PlanRecord(1, 1, 9, 3, 4, 5, 6, 7, 8, UNITS)),
                s -> s.putPlan(new PlanRecord(1, 1, 2, 9, 4, 5, 6, 7, 8, UNITS)),
                s -> s.putPlan(new PlanRecord(1, 1, 2, 3, 9, 5, 6, 7, 8, UNITS)),
                s -> s.putPlan(new PlanRecord(1, 1, 2, 3, 4, 9, 6, 7, 8, UNITS)),
                s -> s.putPlan(new PlanRecord(1, 1, 2, 3, 4, 5, 9, 7, 8, UNITS)),
                s -> s.putPlan(new PlanRecord(1, 1, 2, 3, 4, 5, 6, 9, 8, UNITS)),
                s -> s.putPlan(new PlanRecord(1, 1, 2, 3, 4, 5, 6, 7, 9, UNITS)),
                s -> s.putPlan(new PlanRecord(1, 1, 2, 3, 4, 5, 6, 7, 8, UNITS, 600)),
                s -> s.putPlan(new PlanRecord(1, 1, 2, 3, 4, 5, 6, 7, 8, List.of(4, 5))),
                s -> s.putPlan(new PlanRecord(1, 1, 2, 3, 4, 5, 6, 7, 8, List.of(4, 5, 7))),
                s -> s.putArmy(new ArmyRecord(2, 1, 2, 3, UNITS)),
                s -> s.putArmy(new ArmyRecord(1, 9, 2, 3, UNITS)),
                s -> s.putArmy(new ArmyRecord(1, 1, 9, 3, UNITS)),
                s -> s.putArmy(new ArmyRecord(1, 1, 2, 9, UNITS)),
                s -> s.putArmy(new ArmyRecord(1, 1, 2, 3, List.of(4, 5, 7))),
                s -> s.putArmy(new ArmyRecord(1, 1, 2, 3, UNITS, 9, 0, List.of())),
                s -> s.putArmy(new ArmyRecord(1, 1, 2, 3, UNITS, 0, 9, List.of())),
                s -> s.putArmy(new ArmyRecord(1, 1, 2, 3, UNITS, 0, 0, List.of(8))),
                s -> s.setRequest(0, new RequestRecord(9, 1, 2, "strategos:building/house", 3, 4, 5, 6)),
                s -> s.setRequest(0, new RequestRecord(1, 9, 2, "strategos:building/house", 3, 4, 5, 6)),
                s -> s.setRequest(0, new RequestRecord(1, 1, 9, "strategos:building/house", 3, 4, 5, 6)),
                s -> s.setRequest(0, new RequestRecord(1, 1, 2, "strategos:building/barracks", 3, 4, 5, 6)),
                s -> s.setRequest(0, new RequestRecord(1, 1, 2, "strategos:building/house", 9, 4, 5, 6)),
                s -> s.setRequest(0, new RequestRecord(1, 1, 2, "strategos:building/house", 3, 9, 5, 6)),
                s -> s.setRequest(0, new RequestRecord(1, 1, 2, "strategos:building/house", 3, 4, 9, 6)),
                s -> s.setRequest(0, new RequestRecord(1, 1, 2, "strategos:building/house", 3, 4, 5, 9)),
                s -> s.putJob(new JobCursor(2, 1, 2, 3)),
                s -> s.putJob(new JobCursor(1, 9, 2, 3)),
                s -> s.putJob(new JobCursor(1, 1, 9, 3)),
                s -> s.putJob(new JobCursor(1, 1, 2, 9)),
                s -> s.removeBase(1),
                s -> s.removeJob(1));
        for (int k = 0; k < edits.size(); k++) {
            AiState s = filled();
            edits.get(k).accept(s);
            assertThat(s.mix(1)).as("edit %d changes the hash", k).isNotEqualTo(base);
        }
    }
}
