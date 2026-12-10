package dev.strategos.core.content;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Objects;
import org.junit.jupiter.api.Test;

/**
 * ART-01.2: every building with a blueprint keeps the style guide's ranges for its class ({@code docs/art/style-guide.md}
 * §4): the footprint's longer side, the height and the block count, and the rate it rises at with one builder, so it
 * reads at camera heights of 24–64 blocks and grows visibly. A class the guide does not name fails.
 */
class StyleGuideRangesTest {
    /** One class's ranges: footprint side, height, blocks, and blocks a second with one builder. */
    record Range(String token, int sideMin, int sideMax, int heightMin, int heightMax, int blocksMin, int blocksMax) {}

    static final List<Range> RANGES = List.of(
            new Range("Field", 4, 8, 1, 2, 16, 128),
            new Range("House", 4, 7, 4, 7, 60, 200),
            new Range("Barracks", 7, 11, 5, 9, 150, 400),
            new Range("Storehouse", 5, 8, 4, 6, 80, 200),
            new Range("Farmstead", 5, 8, 3, 6, 60, 160),
            new Range("CivicCentre", 9, 15, 6, 10, 300, 800),
            new Range("Tower", 5, 7, 7, 12, 100, 260),
            new Range("Arsenal", 9, 13, 6, 9, 250, 500),
            new Range("Temple", 9, 13, 6, 9, 250, 500), // M10 T13 (CMB-12)
            new Range("Deposit", 3, 6, 2, 4, 18, 90),
            new Range("Fortification", 4, 4, 4, 8, 32, 100), // M14 T6: a stone wall segment, its gate and its tower
            new Range("Wall", 4, 4, 3, 4, 12, 16), // M9 T13: a palisade segment and its gate (BLD-13)
            new Range("Wonder", 11, 15, 9, 14, 500, 1000), // M14 T11: monumental Roman wonder (MATCH-10)
            new Range("Corral", 5, 8, 2, 4, 45, 180), // M14 T15: a fenced pen (ECO-12)
            new Range("Market", 5, 9, 4, 6, 90, 250), // M14 T16: an open hall of stalls (ECO-13)
            new Range("Dock", 5, 8, 3, 5, 60, 140)); // M14 T22: a timber jetty with a landing (UNIT-08)

    static final double RISE_MIN = 1.5;
    static final double RISE_MAX = 6;

    @Test
    void placeholderBlueprintsKeepTheirClassRanges() {
        TemplateSet t = TemplateSet.builtin();
        ValuePath time = Objects.requireNonNull(t.valuePaths().byPath("Cost/time"));
        int checked = 0;
        for (UnitTemplate u : t.all()) {
            Blueprint b = t.blueprint(u.netIndex());
            if (b == null) {
                continue;
            }
            Range r = RANGES.stream()
                    .filter(x -> u.classes().contains(x.token()))
                    .findFirst()
                    .orElse(null);
            assertThat(r)
                    .as("%s has a class the style guide names", u.id().value())
                    .isNotNull();
            int side = Math.max(b.sizeX(), b.sizeZ());
            String what = u.id().value() + " " + b.sizeX() + " x " + b.sizeY() + " x " + b.sizeZ() + ", " + b.count();
            assertThat(side).as(what).isBetween(r.sideMin(), r.sideMax());
            assertThat(b.sizeY()).as(what).isBetween(r.heightMin(), r.heightMax());
            assertThat(b.count()).as(what).isBetween(r.blocksMin(), r.blocksMax());
            if (!u.classes().contains("Deposit")) { // a deposit is spawned, never built
                double rise = b.count() / t.value(u.netIndex(), time.id());
                assertThat(rise).as(what + " blocks a second").isBetween(RISE_MIN, RISE_MAX);
            }
            checked++;
        }
        assertThat(checked).isEqualTo(23);
    }
}
