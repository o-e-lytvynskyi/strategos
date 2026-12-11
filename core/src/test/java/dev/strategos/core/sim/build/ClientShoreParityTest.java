package dev.strategos.core.sim.build;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.gson.JsonParser;
import dev.strategos.core.client.build.ClientPlacement;
import dev.strategos.core.content.Blueprint;
import dev.strategos.core.content.Footprint;
import dev.strategos.core.content.PlacementRule;
import dev.strategos.core.content.PlacementRules;
import dev.strategos.core.content.RawTemplate;
import dev.strategos.core.content.TemplateCompiler;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.BuildingState;
import dev.strategos.core.protocol.SpawnBuilding;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.sim.KernelAccess;
import dev.strategos.core.sim.MatchState;
import dev.strategos.core.sim.nav.WaterCells;
import dev.strategos.core.sim.replicate.ReplicationService;
import dev.strategos.core.testkit.Lakeside;
import dev.strategos.core.testkit.SimHarness;
import dev.strategos.core.testkit.VoxelFixtures;
import dev.strategos.core.testkit.VoxelWorld;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * UNIT-08 / PATH-14 on the client: a shore building's ghost gets the server's verdict from the client's own blocks (no
 * water grid), the naval cell and the land beside it read by the server's own {@code WaterCells} functions over block
 * classes. Over every footprint of a 64 x 64 match with a lake and a puddle (and a building the client knows), and over
 * windows of {@code strategos:lakeside}'s own terrain: its docks' banks, its wading fringes and its islands.
 */
class ClientShoreParityTest {
    private static final TemplateId DOCK = new TemplateId("strategos:building/test_dock");
    private static final TemplateId HOUSE = new TemplateId("strategos:building/test_house");

    private static RawTemplate template(TemplateId id, String placement) {
        return new RawTemplate(
                id,
                id.value() + ".json",
                JsonParser.parseString("{\"Identity\":{\"classes\":\"Structure\"},"
                                + "\"Building\":{\"blueprint\":\"strategos:house\"},\"Placement\":" + placement + "}")
                        .getAsJsonObject());
    }

    private static TemplateSet templates() {
        return TemplateCompiler.compile(
                        List.of(template(DOCK, "{\"shore\":1,\"territory\":0}"), template(HOUSE, "{\"territory\":0}")))
                .set();
    }

    /** What a client reads of {@code w}: its blocks' classes, and the land floors the match's own surfaces give. */
    private static ClientPlacement.Columns columns(VoxelWorld w, MatchState s) {
        return new ClientPlacement.Columns() {
            @Override
            public double floor(int x, int z) {
                return Placing.floor(s.surfaces(), s.config().bounds(), x, z);
            }

            @Override
            public boolean node(int x, int z) {
                return false;
            }

            @Override
            public int navalTop(int x, int z) {
                return WaterCells.navalTop(voxels(w), x, z);
            }

            @Override
            public int landFloor(int x, int z, int waterFloor) {
                return WaterCells.landFloor(voxels(w), x, z, waterFloor);
            }

            @Override
            public int minY() {
                return s.config().bounds().minY();
            }
        };
    }

    private static WaterCells.Voxels voxels(VoxelWorld w) {
        return new WaterCells.Voxels() {
            @Override
            public int height() {
                return w.height();
            }

            @Override
            public short get(int x, int y, int z) {
                return w.get(x, y, z);
            }
        };
    }

    private record Tally(int compared, int accepted) {}

    /** Every footprint of the dock with its anchor in {@code [x0, x1) x [z0, z1)} stepped by {@code step}, every turn. */
    private static Tally compare(
            SimHarness h, MatchState s, VoxelWorld w, int size, int x0, int x1, int z0, int z1, int step) {
        int index = s.templates().byId(DOCK).netIndex();
        Blueprint b = s.templates().blueprint(index);
        PlacementRules.Params serverParams = Placing.params(s, index, 0);
        PlacementRules.Params clientParams =
                ClientPlacement.params(s.templates(), index, List.of(), null, "CivicCentre");
        assertThat(clientParams).isEqualTo(serverParams);
        assertThat(clientParams.shore()).isTrue();
        BuildingState known = ReplicationService.buildingState(h.queries(), 1, new FactionSlot(0));
        PlacementRules.World client =
                ClientPlacement.world(s.templates(), known.buildings(), size, size, columns(w, s), f -> "CivicCentre");
        PlacementRules.World server = Placing.world(s, 0);
        int compared = 0;
        int accepted = 0;
        for (int rotation = 0; rotation < 4; rotation++) {
            for (int x = x0; x < x1; x += step) {
                for (int z = z0; z < z1; z += step) {
                    Footprint at = Footprint.of(b, x, z, rotation);
                    PlacementRules.Verdict expected =
                            PlacementRules.check(PlacementRule.DEFAULT, server, b, at, 0, serverParams);
                    PlacementRules.Verdict got =
                            PlacementRules.check(PlacementRule.DEFAULT, client, b, at, 0, clientParams);
                    assertThat(got)
                            .as("dock at %d, %d turned %d", x, z, rotation)
                            .isEqualTo(expected);
                    compared++;
                    accepted += expected.ok() ? 1 : 0;
                }
            }
        }
        return new Tally(compared, accepted);
    }

    private static PlacementRules.Verdict place(
            PlacementRules.World world, Blueprint b, int x, int z, PlacementRules.Params params) {
        return PlacementRules.check(PlacementRule.DEFAULT, world, b, Footprint.of(b, x, z, 0), 0, params);
    }

    @Test
    void theClientGivesTheServersVerdictForAShoreBuildingAmongAKnownBuilding() {
        VoxelWorld w = VoxelFixtures.flat(64, 64, 12, 4);
        for (int x = 20; x <= 40; x++) {
            for (int z = 20; z <= 40; z++) {
                w.fill(x, 2, z, x, 3, z, VoxelFixtures.WATER); // a lake, two deep
            }
        }
        for (int x = 50; x <= 52; x++) {
            for (int z = 50; z <= 52; z++) {
                w.fill(x, 2, z, x, 3, z, VoxelFixtures.WATER); // a puddle of nine cells
            }
        }
        for (int x = 10; x <= 14; x++) {
            w.fill(x, 3, 30, x, 3, 30, VoxelFixtures.WATER); // a one-deep channel to the west: shallow, no naval cell
        }
        SimHarness h = SimHarness.builder()
                .size(64, 64)
                .yBand(0, 12, 1)
                .templates(templates())
                .build();
        h.publishAll(w);
        h.step();
        h.submit(PlayerSlot.ADMIN, new SpawnBuilding(HOUSE, new FactionSlot(0), 17, 36, 0)); // on the lake's west bank
        h.step();
        MatchState s = KernelAccess.state(h.core());
        assertThat(s.buildings().handles()).hasSize(1);

        Tally tally = compare(h, s, w, 64, -3, 64, -3, 64, 1);
        assertThat(tally.compared()).isGreaterThan(10_000);
        assertThat(tally.accepted())
                .as("shore berths on the lake's edge are accepted")
                .isPositive();
        assertThat(tally.compared() - tally.accepted()).isGreaterThan(5_000);

        int index = s.templates().byId(DOCK).netIndex();
        Blueprint b = s.templates().blueprint(index);
        PlacementRules.Params params = Placing.params(s, index, 0);
        BuildingState known = ReplicationService.buildingState(h.queries(), 1, new FactionSlot(0));
        PlacementRules.World client =
                ClientPlacement.world(s.templates(), known.buildings(), 64, 64, columns(w, s), f -> "CivicCentre");
        assertThat(place(client, b, 16, 28, params).ok())
                .as("shore ok: land to 19, water from 20")
                .isTrue();
        assertThat(place(client, b, 5, 5, params).failed()).as("inland").isEqualTo(PlacementRules.Rule.LAND);
        assertThat(place(client, b, 28, 28, params).failed()).as("open water").isEqualTo(PlacementRules.Rule.LAND);
        assertThat(place(client, b, 47, 50, params).failed())
                .as("a puddle's shore has no room")
                .isEqualTo(PlacementRules.Rule.LAND);
        assertThat(place(client, b, 8, 28, params).failed())
                .as("a one-deep shallow is no berth, on the server's word and the client's")
                .isEqualTo(PlacementRules.Rule.LAND);
    }

    @Test
    void theClientGivesTheServersVerdictOnLakesidesOwnTerrain() {
        Lakeside lake = Lakeside.generate();
        VoxelWorld w = lake.voxels();
        SimHarness h = SimHarness.builder()
                .size(Lakeside.SIZE, Lakeside.SIZE)
                .yBand(0, Lakeside.HEIGHT, 1)
                .templates(templates())
                .build();
        h.publishAll(w);
        h.step();
        MatchState s = KernelAccess.state(h.core());
        int compared = 0;
        int accepted = 0;
        // each start's bank where a dock goes, a wading fringe on a diagonal, and an island's shore
        int[][] windows = {
            {80, 130, 170, 230},
            {Lakeside.mirror(130), Lakeside.mirror(80), Lakeside.mirror(230), Lakeside.mirror(170)},
            {120, 170, 120, 170},
            {Lakeside.ISLAND_X - 30, Lakeside.ISLAND_X + 30, Lakeside.ISLAND_Z - 30, Lakeside.ISLAND_Z + 30}
        };
        for (int[] win : windows) {
            Tally tally = compare(h, s, w, Lakeside.SIZE, win[0], win[1], win[2], win[3], 1);
            compared += tally.compared();
            accepted += tally.accepted();
        }
        assertThat(compared).isGreaterThan(20_000);
        assertThat(accepted).as("the banks and the islands have berths").isPositive();
    }
}
