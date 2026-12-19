package dev.strategos.core.sim.move;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.sim.KernelAccess;
import dev.strategos.core.sim.MatchState;
import dev.strategos.core.testkit.SimHarness;
import dev.strategos.core.testkit.VoxelFixtures;
import dev.strategos.core.testkit.VoxelWorld;
import org.junit.jupiter.api.Test;

/** QA-22: a cached centre and a cached footprint must still describe the current terrain and occupant. */
class RestingGroundTest {
    private static final FactionSlot F0 = new FactionSlot(0);

    @Test
    void replacingTheCentreAndThenTheFootprintInvalidatesBothFloors() {
        VoxelWorld world = VoxelFixtures.flat(16, 16, 16, 1);
        SimHarness h = harness(world);
        int i = Handle.index(h.spawn(F0, new Vec2d(4.75, 8.5), 1, 0)[0]);
        h.runTicks(8);
        MatchState s = KernelAccess.state(h.core());
        long initial = s.surfaces().version();
        assertThat(s.motion().floor(i)).isEqualTo(16);

        world.set(4, 1, 8, VoxelFixtures.SOLID);
        h.publishAll(world);
        h.step();
        assertThat(s.surfaces().version()).isGreaterThan(initial);
        assertThat(s.motion().floor(i)).isEqualTo(32);
        h.step();
        assertThat(s.motion().y(i)).isEqualTo(2);
        long raised = s.surfaces().version();

        // Only the footprint changes. A centre lookup alone would keep the old height.
        world.fill(5, 1, 8, 5, 2, 8, VoxelFixtures.SOLID);
        h.publishAll(world);
        h.step();
        assertThat(s.surfaces().version()).isGreaterThan(raised);
        assertThat(s.motion().floor(i)).isEqualTo(32);
        assertThat(s.motion().y(i)).isEqualTo(2.5);
        h.step();
        assertThat(s.motion().y(i)).isEqualTo(3);
    }

    @Test
    void aReusedSlotInTheSameColumnHasANewFootprint() {
        VoxelWorld world = VoxelFixtures.flat(16, 16, 16, 1);
        world.set(5, 1, 8, VoxelFixtures.SOLID);
        SimHarness h = harness(world);
        int first = h.spawn(F0, new Vec2d(4.5, 8.5), 1, 0)[0];
        h.runTicks(8);
        MatchState s = KernelAccess.state(h.core());
        long version = s.surfaces().version();
        int i = Handle.index(first);
        assertThat(s.motion().y(i)).isEqualTo(1);

        s.removeUnit(first);
        int next = h.spawn(F0, new Vec2d(4.75, 8.5), 1, 0)[0];
        assertThat(next).isNotEqualTo(first);
        assertThat(Handle.index(next)).isEqualTo(i);
        assertThat(s.surfaces().version()).isEqualTo(version);
        assertThat(s.motion().floor(i)).isEqualTo(16);
        assertThat(s.motion().y(i)).isEqualTo(1.5);
        h.step();
        assertThat(s.motion().y(i)).isEqualTo(2);
    }

    private static SimHarness harness(VoxelWorld world) {
        SimHarness h = SimHarness.builder().size(16, 16).build();
        h.publishAll(world);
        return h;
    }
}
