package dev.strategos.mod.server.net;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.protocol.BuildingState;
import dev.strategos.core.protocol.DepositState;
import dev.strategos.core.protocol.SpawnBuilding;
import dev.strategos.core.protocol.SpawnDeposit;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.shared.Victory;
import dev.strategos.core.sim.MatchRules;
import dev.strategos.core.sim.PlayRules;
import dev.strategos.core.sim.replicate.ReplicationService;
import dev.strategos.core.testkit.SimHarness;
import dev.strategos.core.testkit.VoxelFixtures;
import org.junit.jupiter.api.Test;

class LiveFogStateTest {
    private static final FactionSlot VIEWER = new FactionSlot(0);
    private static final FactionSlot ENEMY = new FactionSlot(1);
    private static final TemplateId CENTRE = new TemplateId("strategos:building/civic_centre");
    private static final TemplateId HOUSE = new TemplateId("strategos:building/house");
    private static final TemplateId IRON_MINE = new TemplateId("strategos:building/iron_mine");

    private static SimHarness scene(boolean explored) {
        var h = SimHarness.builder()
                .size(128, 128)
                .yBand(0, 31, 1)
                .rules(MatchRules.DEFAULTS.withPlay(new PlayRules(Victory.NONE, false, explored, false)))
                .build();
        h.publishAll(VoxelFixtures.flat(128, 128, 32, 1));
        h.submit(PlayerSlot.ADMIN, new SpawnBuilding(CENTRE, ENEMY, 96, 96, 0));
        h.runTicks(2);
        return h;
    }

    @Test
    void neitherPristineNorExploredTerrainExposesLiveBuildings() {
        for (boolean explored : new boolean[] {false, true}) {
            var h = scene(explored);
            assertThat(Replication.fogBuildings(h.core(), 1, VIEWER).buildings())
                    .isEmpty();
            assertThat(Replication.fogBuildings(h.core(), 1, null).buildings()).hasSize(1);
            h.spawn(VIEWER, new Vec2d(94.5, 96.5), 1, 0);
            assertThat(Replication.fogBuildings(h.core(), 1, VIEWER).buildings())
                    .hasSize(1);
        }
    }

    @Test
    void exploredDepositAmountsRemainHiddenUntilPositiveSight() {
        var h = scene(true);
        h.submit(PlayerSlot.ADMIN, new SpawnDeposit(IRON_MINE, 8, 8));
        h.submit(PlayerSlot.ADMIN, new SpawnDeposit(IRON_MINE, 80, 20));
        h.runTicks(2);
        assertThat(Replication.fogDeposits(h.core(), 1, VIEWER).deposits()).isEmpty();
        assertThat(Replication.fogDeposits(h.core(), 1, null).deposits()).hasSize(2);
        h.spawn(VIEWER, new Vec2d(8.5, 8.5), 1, 0);
        assertThat(Replication.fogDeposits(h.core(), 1, VIEWER).deposits())
                .hasSize(1)
                .allSatisfy(d -> assertThat(d.x()).isEqualTo(8));
    }

    @Test
    void hiddenLowIdDepositsDoNotCrowdOutVisibleHighIdDeposit() {
        var h = SimHarness.builder()
                .size(256, 256)
                .yBand(0, 31, 1)
                .rules(MatchRules.DEFAULTS.withPlay(new PlayRules(Victory.NONE, false, false, false)))
                .build();
        h.publishAll(VoxelFixtures.flat(256, 256, 32, 1));
        for (int i = 0; i < DepositState.MAX_DEPOSITS; i++) {
            int x = 8 + (i % 16) * 8;
            int z = 8 + (i / 16) * 8;
            h.submit(PlayerSlot.ADMIN, new SpawnDeposit(IRON_MINE, x, z));
        }
        h.submit(PlayerSlot.ADMIN, new SpawnDeposit(IRON_MINE, 220, 220));
        h.runTicks(2);
        h.spawn(VIEWER, new Vec2d(220.5, 220.5), 1, 0);

        DepositState unfiltered = ReplicationService.depositState(h.core().queries(), 1);
        assertThat(unfiltered.deposits()).hasSize(DepositState.MAX_DEPOSITS);
        assertThat(unfiltered.deposits()).noneMatch(d -> d.x() == 220 && d.z() == 220);

        DepositState filtered = Replication.fogDeposits(h.core(), 1, VIEWER);
        assertThat(filtered.deposits()).hasSize(1);
        assertThat(filtered.deposits().getFirst().x()).isEqualTo(220);
        assertThat(filtered.deposits().getFirst().z()).isEqualTo(220);
    }

    @Test
    void hiddenLowIdBuildingsDoNotCrowdOutVisibleHighIdBuildingAndCappedVisibleStayOutOfMemory() {
        var h = SimHarness.builder()
                .size(256, 256)
                .yBand(0, 31, 1)
                .rules(MatchRules.DEFAULTS.withPlay(new PlayRules(Victory.NONE, false, false, false)))
                .build();
        h.publishAll(VoxelFixtures.flat(256, 256, 32, 1));
        for (int i = 0; i < BuildingState.MAX_BUILDINGS; i++) {
            int x = 4 + (i % 24) * 8;
            int z = 4 + (i / 24) * 8;
            h.submit(PlayerSlot.ADMIN, new SpawnBuilding(HOUSE, ENEMY, x, z, 0));
        }
        h.submit(PlayerSlot.ADMIN, new SpawnBuilding(HOUSE, ENEMY, 220, 220, 0));
        h.runTicks(2);

        // 512 hidden low-ID buildings + 1 visible high-ID building: frame succeeds and delivers the visible building.
        h.spawn(VIEWER, new Vec2d(220.5, 220.5), 1, 0);
        BuildingState filtered = Replication.fogBuildings(h.core(), 1, VIEWER);
        assertThat(filtered.buildings()).hasSize(1);
        assertThat(filtered.buildings().getFirst().x()).isEqualTo(220);
        assertThat(filtered.buildings().getFirst().z()).isEqualTo(220);

        // Reveal every building simultaneously: live frame caps at 512, yet memory must exclude all 513 visible sites.
        for (int z = 8; z <= 200; z += 16) {
            for (int x = 8; x <= 200; x += 16) {
                h.spawn(VIEWER, new Vec2d(x, z), 1, 0);
            }
        }
        h.runTicks(2);
        BuildingState capped = Replication.fogBuildings(h.core(), 1, VIEWER);
        assertThat(capped.buildings()).hasSize(BuildingState.MAX_BUILDINGS);
        assertThat(h.core().buildingMemory(VIEWER).buildings()).hasSize(BuildingState.MAX_BUILDINGS + 1);
        assertThat(Replication.fogMemory(h.core(), 1, VIEWER).entries()).isEmpty();
    }
}
