package dev.strategos.core.sim.build;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.gson.JsonParser;
import dev.strategos.core.content.Blueprint;
import dev.strategos.core.content.Footprint;
import dev.strategos.core.content.PlacementRules;
import dev.strategos.core.content.RawTemplate;
import dev.strategos.core.content.TemplateCompiler;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.sim.KernelAccess;
import dev.strategos.core.sim.MatchState;
import dev.strategos.core.sim.nav.MobilityClass;
import dev.strategos.core.sim.nav.Surface;
import dev.strategos.core.sim.nav.SurfaceGrid;
import dev.strategos.core.testkit.SimHarness;
import dev.strategos.core.testkit.VoxelFixtures;
import dev.strategos.core.testkit.VoxelWorld;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * PATH-14 at the match: the {@code Placement/shore} read and {@link Placing#shoreFloor} over the water grid, which a
 * match builds when a shore template is placed and not before. A 64 x 64 land at 4 with a lake of 21 x 21 at x, z
 * 20..40, two deep.
 */
class ShoreWorldTest {
    private static final TemplateId DOCK = new TemplateId("strategos:building/test_dock");
    private static final TemplateId HOUSE = new TemplateId("strategos:building/test_house");

    private static RawTemplate building(TemplateId id, String placement) {
        return new RawTemplate(
                id,
                id.value() + ".json",
                JsonParser.parseString("{\"Identity\":{\"classes\":\"Structure\"},"
                                + "\"Building\":{\"blueprint\":\"strategos:house\"},\"Placement\":" + placement + "}")
                        .getAsJsonObject());
    }

    private static MatchState lakeMatch() {
        TemplateCompiler.Result compiled = TemplateCompiler.compile(
                List.of(building(DOCK, "{\"shore\":1,\"territory\":0}"), building(HOUSE, "{\"territory\":0}")));
        assertThat(compiled.problems()).isEmpty();
        TemplateSet templates = compiled.set();
        VoxelWorld world = VoxelFixtures.flat(64, 64, 12, 4);
        for (int x = 20; x <= 40; x++) {
            for (int z = 20; z <= 40; z++) {
                world.fill(x, 2, z, x, 3, z, VoxelFixtures.WATER);
            }
        }
        SimHarness h = SimHarness.builder()
                .size(64, 64)
                .yBand(0, 12, 1)
                .templates(templates)
                .build();
        h.publishAll(world);
        h.step();
        return KernelAccess.state(h.core());
    }

    private static PlacementRules.Verdict place(MatchState s, TemplateId template, int x, int z) {
        int index = s.templates().byId(template).netIndex();
        Blueprint b = s.templates().blueprint(index);
        return PlacementRules.standard(
                Placing.world(s, 0), b, Footprint.of(b, x, z, 0), 0, Placing.params(s, index, 0));
    }

    @Test
    void theWaterGridIsBuiltByTheFirstShorePlacementOnlyAndTheShoreIsRead() {
        MatchState s = lakeMatch();
        long before = s.navigationBytes();
        int dock = s.templates().byId(DOCK).netIndex();
        int house = s.templates().byId(HOUSE).netIndex();
        assertThat(Placing.params(s, dock, 0).shore())
                .as("Placement/shore read")
                .isTrue();
        assertThat(Placing.params(s, house, 0).shore()).isFalse();

        assertThat(place(s, HOUSE, 5, 5).ok()).isTrue();
        assertThat(place(s, HOUSE, 18, 28).failed())
                .as("a house in the water's edge is on water")
                .isNotNull();
        assertThat(s.navigationBytes())
                .as("a placement that is not a shore building's leaves the water grid unbuilt")
                .isEqualTo(before);

        long start = System.nanoTime();
        PlacementRules.Verdict verdict = place(s, DOCK, 16, 28); // x 16..20: land to 19, the shore column at 20
        long micros = (System.nanoTime() - start) / 1_000;
        System.out.println("shore placement: the first query, building the water grid, took " + micros + " us");
        assertThat(verdict.ok()).as("land at 16..19 and shore water at 20").isTrue();
        assertThat(s.navigationBytes()).as("the shore placement built it").isGreaterThan(before);

        SurfaceGrid water = s.surfaces(MobilityClass.NAVAL);
        assertThat(Surface.kind(water.surface(20, 30, 0))).isEqualTo(Surface.SHORE);
        double floor = Placing.shoreFloor(water, s.config().bounds(), 20, 30);
        assertThat(floor).isEqualTo(s.config().bounds().minY() + 4.0);
        assertThat(Placing.shoreFloor(water, s.config().bounds(), 30, 30))
                .as("open water is no shore")
                .isNaN();
        assertThat(Placing.shoreFloor(water, s.config().bounds(), 5, 5))
                .as("land is none")
                .isNaN();

        assertThat(place(s, DOCK, 5, 5).failed()).as("inland").isEqualTo(PlacementRules.Rule.LAND);
        assertThat(place(s, DOCK, 28, 28).failed()).as("in open water").isEqualTo(PlacementRules.Rule.LAND);
    }

    @Test
    void anIsolatedPuddleIsNoBerth() {
        VoxelWorld world = VoxelFixtures.flat(64, 64, 12, 4);
        for (int x = 20; x <= 22; x++) { // a 3 x 3 pool, two deep: nine cells, under the room a ship needs
            for (int z = 20; z <= 22; z++) {
                world.fill(x, 2, z, x, 3, z, VoxelFixtures.WATER);
            }
        }
        TemplateSet templates = TemplateCompiler.compile(List.of(building(DOCK, "{\"shore\":1,\"territory\":0}")))
                .set();
        SimHarness h = SimHarness.builder()
                .size(64, 64)
                .yBand(0, 12, 1)
                .templates(templates)
                .build();
        h.publishAll(world);
        h.step();
        MatchState s = KernelAccess.state(h.core());
        // x 17..21 x z 20..24 stands on land and on the pool's west column, and the pool has no more room
        assertThat(place(s, DOCK, 17, 20).failed()).isEqualTo(PlacementRules.Rule.LAND);
    }
}
