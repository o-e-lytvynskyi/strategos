package dev.strategos.core.sim;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.shared.Victory;
import dev.strategos.core.sim.diplomacy.DiplomacyState;
import dev.strategos.core.sim.vision.VisionGrid;
import dev.strategos.core.sim.vision.VisionSystem;
import dev.strategos.core.testkit.SimHarness;
import java.util.List;
import java.util.Objects;
import org.junit.jupiter.api.Test;

class TeamVisionRuntimeTest {
    private static final FactionSlot A = new FactionSlot(0);
    private static final FactionSlot B = new FactionSlot(1);
    private static final FactionSlot C = new FactionSlot(2);

    private final SimHarness h = SimHarness.builder()
            .size(384, 384)
            .factions(3)
            .rules(MatchRules.DEFAULTS.withPlay(new PlayRules(Victory.NONE, false, false, false)))
            .build();
    private final MatchState state = KernelAccess.state(h.core());
    private final VisionSystem vision = Objects.requireNonNull(state.visionSystem());

    @Test
    void alliedViewsUseSoloHysteresisOnlyOnce() {
        h.schedule(
                1,
                new DiplomacySetup(
                        DiplomacyState.identity(3).withTeam(B, 0).lockTeams().snapshot()));
        h.spawn(A, new Vec2d(36, 36), 1, 0);
        int ally = h.spawn(B, new Vec2d(120, 120), 1, 0)[0];
        int enemy = h.spawn(C, new Vec2d(124, 120), 1, 0)[0];
        int cell = VisionGrid.cellOf(120);
        assertThat(vision.grid(0).count(cell, cell)).isPositive();
        assertThat(vision.visibility(0).isVisible(ally)).isTrue();
        assertThat(vision.visibility(0).isVisible(enemy)).isTrue();
        place(enemy, 240, 240);
        h.runTicks(10);
        assertThat(vision.visibility(0).isVisible(enemy)).isTrue();
        h.step();
        assertThat(vision.visibility(0).isVisible(enemy)).isFalse();
    }

    @Test
    void cachedProjectionTracksAllyMovementAndTeamChanges() {
        var unlocked = DiplomacyState.identity(3).withTeam(B, 0);
        int own = h.spawn(A, new Vec2d(36, 36), 1, 0)[0];
        int ally = h.spawn(B, new Vec2d(120, 120), 1, 0)[0];
        int enemy = h.spawn(C, new Vec2d(244, 240), 1, 0)[0];
        int oldCell = VisionGrid.cellOf(120);
        int newCell = VisionGrid.cellOf(240);
        assertThat(vision.grid(0).count(oldCell, oldCell)).isZero();

        MatchStateIo.restoreDiplomacy(state, unlocked.lockTeams());
        stepAndCompareFresh(h, own, ally, enemy);
        assertThat(vision.grid(0).count(oldCell, oldCell)).isOne();
        assertThat(vision.visibility(0).isVisible(enemy)).isFalse();
        long version = vision.grid(0).changeVersion();
        stepAndCompareFresh(h, own, ally, enemy);
        assertThat(vision.grid(0).changeVersion())
                .as("unchanged projection reused")
                .isEqualTo(version);

        place(ally, 240, 240);
        stepAndCompareFresh(h, own, ally, enemy);
        assertThat(vision.grid(0).count(oldCell, oldCell)).isZero();
        assertThat(vision.grid(0).count(newCell, newCell)).isOne();
        assertThat(vision.visibility(0).isVisible(enemy)).isTrue();

        MatchStateIo.restoreDiplomacy(state, unlocked);
        stepAndCompareFresh(h, own, ally, enemy);
        assertThat(vision.grid(0).count(newCell, newCell)).isZero();
        assertThat(vision.grid(0).isExplored(newCell, newCell)).isTrue();
        assertThat(vision.visibility(0).isVisible(enemy)).isFalse();
        MatchStateIo.restoreDiplomacy(state, unlocked.lockTeams());
        stepAndCompareFresh(h, own, ally, enemy);
        assertThat(vision.grid(0).count(newCell, newCell)).isOne();
    }

    @Test
    void restoredProjectionAccumulatesNewAllyExplorationOnTheFirstLiveTick() {
        int own = h.spawn(A, new Vec2d(36, 36), 1, 0)[0];
        int ally = h.spawn(B, new Vec2d(120, 120), 1, 0)[0];
        int formerAlly = h.spawn(C, new Vec2d(240, 240), 1, 0)[0];
        MatchStateIo.restoreDiplomacy(
                state, DiplomacyState.identity(3).withTeam(C, 0).lockTeams());
        h.step();
        int cell = VisionGrid.cellOf(120);
        assertThat(vision.grid(0).isExplored(cell, cell)).isFalse();
        assertThat(vision.saveReceived()).isNotEmpty();
        // Lock between vision samples. Rebuild must share sight without yet recording received history.
        MatchStateIo.restoreDiplomacy(
                state, DiplomacyState.identity(3).withTeam(B, 0).lockTeams());
        VisionSystem fresh = new VisionSystem(state.config());
        fresh.restore(vision.save());
        fresh.restoreReceived(vision.saveReceived());
        fresh.rebuild(state);
        var restored = SimHarness.restore(h.core().snapshot(), h.queries().templates());
        var back = KernelAccess.state(restored.core());
        var cached = Objects.requireNonNull(back.visionSystem());
        assertProjection(cached, fresh, own, ally, formerAlly);
        assertThat(cached.grid(0).count(cell, cell)).isOne();
        assertThat(cached.saveReceived()).isEqualTo(vision.saveReceived());

        stepAndCompareFresh(restored, own, ally, formerAlly);
        assertThat(cached.saveReceived()).isNotEqualTo(vision.saveReceived());
        MatchStateIo.restoreDiplomacy(back, DiplomacyState.identity(3));
        stepAndCompareFresh(restored, own, ally, formerAlly);
        assertThat(cached.grid(0).count(cell, cell)).isZero();
        assertThat(cached.grid(0).isExplored(cell, cell)).isTrue();
    }

    private static void stepAndCompareFresh(SimHarness harness, int... units) {
        var state = KernelAccess.state(harness.core());
        var cached = Objects.requireNonNull(state.visionSystem());
        // Start with the preceding tick's history, never the cached projection or its new received bits.
        var fresh = new VisionSystem(state.config());
        fresh.restoreReceived(cached.saveReceived());
        fresh.restore(cached.save());
        harness.step();
        fresh.run(state);
        assertProjection(cached, fresh, units);
    }

    private static void assertProjection(VisionSystem cached, VisionSystem fresh, int... units) {
        for (int viewer = 0; viewer < 3; viewer++) {
            var actual = cached.grid(viewer);
            var expected = fresh.grid(viewer);
            for (int z = 0; z < expected.cellsZ(); z++) {
                for (int x = 0; x < expected.cellsX(); x++) {
                    assertThat(actual.count(x, z))
                            .as("viewer %d cell (%d,%d)", viewer, x, z)
                            .isEqualTo(expected.count(x, z));
                }
            }
            for (int unit : units) {
                assertThat(cached.visibility(viewer).isVisible(unit))
                        .isEqualTo(fresh.visibility(viewer).isVisible(unit));
            }
            assertThat(actual.saveExplored())
                    .as("viewer %d exploration", viewer)
                    .isEqualTo(expected.saveExplored());
        }
        assertThat(cached.saveReceived()).as("received exploration").isEqualTo(fresh.saveReceived());
    }

    @Test
    void receivedExplorationPersistsButIsNeverRetransmitted() {
        h.schedule(
                1,
                new DiplomacySetup(
                        DiplomacyState.identity(3).withTeam(B, 0).lockTeams().snapshot()));
        h.spawn(A, new Vec2d(36, 36), 1, 0);
        h.spawn(B, new Vec2d(120, 120), 1, 0);
        h.spawn(C, new Vec2d(240, 240), 1, 0);
        int a = VisionGrid.cellOf(36);
        int b = VisionGrid.cellOf(120);
        assertThat(vision.grid(1).isExplored(a, a)).isTrue();
        assertThat(vision.grid(0).isExplored(b, b)).isTrue();

        MatchStateIo.restoreDiplomacy(
                state, DiplomacyState.identity(3).withTeam(C, 1).lockTeams());
        h.step();
        assertThat(vision.grid(0).count(b, b)).isZero();
        assertThat(vision.grid(0).isExplored(b, b)).isTrue();
        assertThat(vision.grid(1).isExplored(a, a)).isTrue();
        assertThat(vision.grid(2).isExplored(b, b)).isTrue();
        assertThat(vision.grid(2).isExplored(a, a)).isFalse();

        VisionSystem restored = new VisionSystem(state.config());
        restored.restore(vision.save());
        restored.restoreReceived(vision.saveReceived());
        restored.rebuild(state);
        assertThat(restored.grid(0).count(b, b)).isZero();
        assertThat(restored.grid(0).isExplored(b, b)).isTrue();
        assertThat(restored.grid(2).isExplored(a, a)).isFalse();
        assertThat(restored.save()).isEqualTo(vision.save());
        assertThat(restored.saveReceived()).isEqualTo(vision.saveReceived());
        assertThat(restored.mixReceived(0)).isEqualTo(vision.mixReceived(0));
    }

    @Test
    void invalidReceivedWordCountAndPaddingAreRejected() {
        var small = SimHarness.builder().size(32, 16).factions(2).build();
        var projection = new VisionSystem(small.core().queries().config());
        assertThat(projection.saveReceived()).isEmpty();
        assertThat(projection.mixReceived(123)).isEqualTo(123);
        assertThatThrownBy(() -> projection.restoreReceived(List.of(1L))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> projection.restoreReceived(List.of(1L << 32, 0L)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(projection.saveReceived()).isEmpty();
    }

    @Test
    void unlockedIdentityDoesNotShareVisionAndAlliedControlRevocationDoesNotRemoveVision() {
        h.spawn(A, new Vec2d(36, 36), 1, 0);
        int b = h.spawn(B, new Vec2d(120, 120), 1, 0)[0];
        assertThat(vision.visibility(0).isVisible(b)).isFalse();
        int cell = VisionGrid.cellOf(120);
        assertThat(vision.grid(0).isExplored(cell, cell)).isFalse();

        PlayerSlot first = new PlayerSlot(0);
        PlayerSlot second = new PlayerSlot(1);
        var teams = DiplomacyState.identity(3).withTeam(B, 0).lockTeams().grant(second, first);
        MatchStateIo.restoreDiplomacy(state, teams);
        h.step();
        assertThat(vision.visibility(0).isVisible(b)).isTrue();
        MatchStateIo.restoreDiplomacy(state, teams.revoke(second, first));
        h.step();
        assertThat(vision.visibility(0).isVisible(b)).isTrue();
    }

    @Test
    void slotReuseCannotInheritVisibilityBeforeOrAfterTheNextSample() {
        h.spawn(A, new Vec2d(36, 36), 1, 0);
        int old = h.spawn(B, new Vec2d(40, 36), 1, 0)[0];
        assertThat(vision.visibility(0).isVisible(old)).isTrue();
        state.removeUnit(old);
        int replacement = state.spawnUnit(0, B.value(), 240, 1, 240, 0);
        assertThat(Handle.index(replacement)).isEqualTo(Handle.index(old));
        assertThat(vision.visibility(0).isVisible(replacement)).isFalse();
        h.step();
        assertThat(vision.visibility(0).isVisible(replacement)).isFalse();
        assertThat(vision.visibility(0).isVisible(old)).isFalse();
    }

    private void place(int handle, double x, double z) {
        int i = Handle.index(handle);
        state.motion().set(i, x, state.motion().y(i), z, 0);
    }
}
