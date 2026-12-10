package dev.strategos.core.sim.econ;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.protocol.SpawnShoals;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.sim.KernelAccess;
import dev.strategos.core.sim.MatchState;
import dev.strategos.core.sim.WorldEffect;
import dev.strategos.core.sim.world.WritePriority;
import dev.strategos.core.testkit.SimHarness;
import dev.strategos.core.testkit.VoxelFixtures;
import dev.strategos.core.testkit.VoxelWorld;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * UNIT-08 cosmetics: a shoal shows a waterlogged sea pickle on the bed of its column at COSMETIC priority when it
 * spawns, and the bed's water comes back when the last of its fish is taken; no picture for a column that is no water.
 */
class ShoalBlocksTest {
    private static final int FLOOR = 4;

    private static SimHarness lake(int cx, int cz) {
        VoxelWorld w = VoxelFixtures.flat(48, 48, 12, FLOOR);
        w.fill(8, 2, 8, 40, 3, 40, VoxelFixtures.WATER);
        SimHarness h = SimHarness.builder().size(48, 48).yBand(0, 12, 1).build();
        h.publishAll(w);
        h.step();
        h.submit(PlayerSlot.ADMIN, new SpawnShoals(List.of(new SpawnShoals.Cell(cx, FLOOR, cz)), 30));
        return h;
    }

    @Test
    void aShoalWritesASeaPickleOnTheBedAndTheWaterReturnsWhenItIsEmpty() {
        SimHarness h = lake(20, 20);
        h.step();
        List<WorldEffect> effects = h.events(WorldEffect.class);
        assertThat(effects).hasSize(1);
        WorldEffect pickle = effects.get(0);
        assertThat(pickle.priority()).isEqualTo(WritePriority.COSMETIC);
        assertThat(pickle.state()).isEqualTo("minecraft:sea_pickle[pickles=4,waterlogged=true]");
        assertThat(pickle.x()).isEqualTo(20);
        assertThat(pickle.z()).isEqualTo(20);
        assertThat(pickle.y()).as("the lowest water voxel").isEqualTo(2);
        assertThat(pickle.owner()).isZero();

        MatchState s = KernelAccess.state(h.core());
        int node = s.nodes().count();
        s.outputs().clear();
        Shoals.take(s, node, Amount.of(10));
        assertThat(s.outputs()).as("food is left").isEmpty();
        Shoals.take(s, node, Amount.of(100));
        assertThat(s.outputs()).hasSize(1);
        WorldEffect water = (WorldEffect) s.outputs().get(0);
        assertThat(water.state()).isEqualTo("minecraft:water");
        assertThat(water.priority()).isEqualTo(WritePriority.COSMETIC);
        assertThat(water.site()).isEqualTo(pickle.site());
        assertThat(water.y()).isEqualTo(pickle.y());
    }

    @Test
    void aColumnOfLandIsSkippedAndShowsNothing() {
        SimHarness h = lake(3, 3);
        h.step();
        assertThat(h.events(WorldEffect.class)).isEmpty();
    }

    @Test
    void theWorldClaimsHoldAPickleWhileTheShoalHasFoodAndWaterOnceItIsExhausted() {
        SimHarness h = lake(20, 20);
        h.step();
        MatchState s = KernelAccess.state(h.core());
        int node = s.nodes().count();
        List<WorldEffect> before = h.queries().worldClaims().stream()
                .filter(e -> e.x() == 20 && e.z() == 20)
                .toList();
        assertThat(before).hasSize(1);
        assertThat(before.get(0).state()).isEqualTo("minecraft:sea_pickle[pickles=4,waterlogged=true]");
        assertThat(before.get(0).y()).isEqualTo(2);

        Shoals.take(s, node, Amount.of(100));
        List<WorldEffect> after = h.queries().worldClaims().stream()
                .filter(e -> e.x() == 20 && e.z() == 20)
                .toList();
        assertThat(after).hasSize(1);
        assertThat(after.get(0).state())
                .as("a restored or reloaded chunk gets water")
                .isEqualTo("minecraft:water");
        assertThat(after.get(0).y()).isEqualTo(2);
    }

    @Test
    void aShoalWhosePictureWasNeverWrittenIsWrittenWithinASecondAndOnlyOnce() {
        SimHarness h = lake(20, 20);
        h.step();
        MatchState s = KernelAccess.state(h.core());
        s.scratch().shoalsShown().clear(); // as in a match restored from a save, or one whose page came late
        h.runTicks(40);
        assertThat(h.events(WorldEffect.class)).hasSize(2); // the spawn's, and the settled one
        assertThat(h.events(WorldEffect.class).get(1).state()).contains("sea_pickle");
        h.runTicks(60);
        assertThat(h.events(WorldEffect.class))
                .as("written once, not every second")
                .hasSize(2);
    }

    @Test
    void aWaterRunThatReachesTheBandFloorHasNoBedAndShowsNothing() {
        VoxelWorld w = VoxelFixtures.flat(48, 48, 12, FLOOR);
        w.fill(8, 0, 8, 40, 3, 40, VoxelFixtures.WATER); // water down to the band's floor
        SimHarness h = SimHarness.builder().size(48, 48).yBand(0, 12, 1).build();
        h.publishAll(w);
        h.step();
        h.submit(PlayerSlot.ADMIN, new SpawnShoals(List.of(new SpawnShoals.Cell(20, FLOOR, 20)), 30));
        h.runTicks(40);
        assertThat(h.events(WorldEffect.class)).isEmpty();
        assertThat(h.queries().worldClaims().stream().filter(e -> e.x() == 20)).isEmpty();
    }
}
