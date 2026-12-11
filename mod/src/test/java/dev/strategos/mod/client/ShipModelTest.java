package dev.strategos.mod.client;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.mod.server.content.TemplateLint;
import java.util.List;
import org.junit.jupiter.api.Test;

/** UNIT-08: the ship renderer draws every model the lint lets a ship template name, and no layer is registered twice. */
class ShipModelTest {

    @Test
    void theHullsCoverEveryModelTheLintAllows() {
        List<String> drawn =
                ShipModel.hulls().stream().map(ShipModel.Hull::model).toList();

        assertThat(drawn).containsExactlyInAnyOrderElementsOf(TemplateLint.models("strategos:unit_ship"));
        assertThat(ShipModel.hulls().stream().map(ShipModel.Hull::layer).distinct())
                .hasSameSizeAs(ShipModel.hulls());
    }

    /** The extents of {@code hull}'s cubes in sixteenths: width (x), length (z), and the top over the waterline. */
    private static float[] extents(ShipModel.Hull hull) {
        float minX = Float.MAX_VALUE;
        float maxX = -Float.MAX_VALUE;
        float minZ = Float.MAX_VALUE;
        float maxZ = -Float.MAX_VALUE;
        float top = -Float.MAX_VALUE;
        for (ShipModel.Cube c : ShipModel.cubes(hull)) {
            minX = Math.min(minX, c.minX());
            maxX = Math.max(maxX, c.maxX());
            minZ = Math.min(minZ, c.minZ());
            maxZ = Math.max(maxZ, c.maxZ());
            top = Math.max(top, c.topAboveWater());
        }
        return new float[] {maxX - minX, maxZ - minZ, top};
    }

    @Test
    void everyHullsCubesFitTheThreeByOneAndAHalfBlockBody() {
        for (ShipModel.Hull hull : ShipModel.hulls()) {
            float[] e = extents(hull);
            assertThat(e[0]).as(hull.model() + " width, sixteenths").isLessThanOrEqualTo(48F);
            assertThat(e[1]).as(hull.model() + " length, sixteenths").isLessThanOrEqualTo(48F);
            // the 1.5-block body: 24 sixteenths over the waterline, the cap inclusive (the warship's mast reaches it)
            assertThat(e[2]).as(hull.model() + " height over the waterline").isLessThanOrEqualTo(24F);
            assertThat(e[2]).as(hull.model() + " stands over the water").isGreaterThan(8F);
            assertThat(ShipModel.layer(hull)).isNotNull();
        }
    }

    @Test
    void theTransportIsWiderAndFlatterThanTheWarshipAndTheWarshipLongerNarrowerAndTaller() {
        float[] transport = extents(ShipModel.TRANSPORT);
        float[] warship = extents(ShipModel.WARSHIP);
        assertThat(transport[0]).as("a wide hull").isGreaterThan(warship[0]);
        assertThat(warship[1]).as("a long one").isGreaterThanOrEqualTo(transport[1]);
        assertThat(warship[2]).as("with a mast over the transport's rail").isGreaterThan(transport[2]);
        assertThat(ShipModel.cubes(ShipModel.TRANSPORT)).isNotEqualTo(ShipModel.cubes(ShipModel.WARSHIP));
        assertThat(ShipModel.cubes(ShipModel.TRANSPORT))
                .extracting(ShipModel.Cube::part)
                .contains("rail", "posts");
        assertThat(ShipModel.cubes(ShipModel.WARSHIP))
                .extracting(ShipModel.Cube::part)
                .contains("mast", "platform");
    }
}
