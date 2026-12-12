package dev.strategos.core.sim;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.content.Footprint;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.shared.Victory;
import dev.strategos.core.sim.build.BuildingStore;
import dev.strategos.core.sim.diplomacy.DiplomacyState;
import dev.strategos.core.sim.replicate.BuildingMemories;
import dev.strategos.core.sim.replicate.BuildingMemory;
import dev.strategos.core.sim.vision.SharedSight;
import dev.strategos.core.testkit.SimHarness;
import java.util.Objects;
import org.junit.jupiter.api.Test;

/**
 * MATCH-11: before cartography an ally's building is remembered like any seen one; once it is shared live, the memory
 * goes. Vision is the real {@link dev.strategos.core.sim.vision.VisionSystem}, run by the harness's steps.
 */
class TechVisionMemoryTest {
    private static final FactionSlot A = new FactionSlot(0);
    private static final FactionSlot B = new FactionSlot(1);
    private static final TemplateId FARMSTEAD = new TemplateId("strategos:building/farmstead");
    private static final int X = 64;
    private static final int Z = 64;

    /** A match whose allied factions 0 and 1 have a scout of A's beside a farmstead of B's. */
    private record Scene(SimHarness h, MatchState state, BuildingMemories memory, int farmstead) {
        static Scene of(boolean techVision) {
            PlayRules play = new PlayRules(Victory.NONE, false, false, false).withTechVision(techVision);
            SimHarness h = SimHarness.builder()
                    .size(256, 256)
                    .factions(2)
                    .rules(MatchRules.DEFAULTS.withPlay(play))
                    .build();
            MatchState state = KernelAccess.state(h.core());
            MatchStateIo.restoreDiplomacy(
                    state, DiplomacyState.identity(2).withTeam(B, 0).lockTeams());
            int farmstead = state.buildings()
                    .create(
                            Objects.requireNonNull(state.templates().byId(FARMSTEAD))
                                    .netIndex(),
                            B.value(),
                            new Footprint(X, Z, 1, 6, 5),
                            0,
                            BuildingStore.COMPLETE,
                            1000);
            h.spawn(A, new Vec2d(X + 3, Z + 2), 1, 0);
            h.step();
            return new Scene(h, state, new BuildingMemories(state.config()), farmstead);
        }

        void remember() {
            h.step();
            memory.run(state);
        }
    }

    @Test
    void anAlliesBuildingIsRememberedBeforeTheTechnologyAndNotAfter() {
        Scene before = Scene.of(true);
        before.remember();
        assertThat(before.memory().get(A).buildings())
                .extracting(BuildingMemory.Seen::handle)
                .containsExactly(before.farmstead());

        Scene after = Scene.of(true);
        after.state().progress().complete(B.value(), SharedSight.CARTOGRAPHY);
        after.remember();
        assertThat(after.memory().get(A).buildings()).isEmpty();
    }

    @Test
    void aHeldMemoryGoesOnceTheTechnologySharesTheBuildingLive() {
        Scene scene = Scene.of(true);
        scene.remember();
        assertThat(scene.memory().get(A).buildings()).hasSize(1);
        scene.state().progress().complete(A.value(), SharedSight.CARTOGRAPHY);
        scene.remember();
        scene.remember();
        assertThat(scene.memory().get(A).buildings()).isEmpty();
    }

    @Test
    void aStartMatchNeverRemembersAnAlly() {
        Scene scene = Scene.of(false);
        scene.remember();
        assertThat(scene.memory().get(A).buildings()).isEmpty();
    }
}
