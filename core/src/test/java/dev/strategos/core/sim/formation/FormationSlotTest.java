package dev.strategos.core.sim.formation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.FormationShape;
import dev.strategos.core.shared.DetMath;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.shared.SlotLayout;
import dev.strategos.core.sim.order.OrderKind;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * ORD-06.1 (M10 spec §2.13, §5): a formation of forty keeps every member within a block of its place while it marches
 * on flat ground, with terrain (paths, avoidance) and without (M0's walk); and the places themselves: by class, one
 * each, the same from the same start, chosen once for the same members.
 */
class FormationSlotTest {
    /** The march of forty, from a loose block, to a target 60 blocks off: the slot errors of every marching tick. */
    private record Errors(double max, double mean, int ticks, int assembledAt, int arrivedAt) {}

    private static Errors march(boolean terrain, FormationShape shape) {
        FormationFixtures f = FormationFixtures.flat(terrain);
        int[] units = f.block(TemplateSet.INFANTRY, 40, 8, 1.5, 20, 50);
        FormationController c = f.march(units, 90, 56, shape);
        double max = 0;
        double sum = 0;
        long samples = 0;
        int ticks = 0;
        int assembledAt = -1;
        for (int t = 1; t <= 1200 && !c.holding(); t++) {
            double before = c.along();
            f.h.step();
            if (c.along() > before) { // the formation walked this tick
                if (assembledAt < 0) {
                    assembledAt = t;
                }
                ticks++;
                for (int k = 0; k < c.size(); k++) {
                    double e = f.error(c, k);
                    max = Math.max(max, e);
                    sum += e;
                    samples++;
                }
            }
        }
        assertThat(c.holding()).as("the formation arrived").isTrue();
        return new Errors(max, sum / samples, ticks, assembledAt, (int) f.h.tick());
    }

    @ParameterizedTest(name = "terrain {0}")
    @ValueSource(booleans = {false, true})
    void fortyKeepSlotErrorUnderABlockWhileMoving(boolean terrain) {
        for (FormationShape shape : FormationShape.values()) {
            Errors e = march(terrain, shape);
            System.out.printf(
                    "FORMATION-SLOT-ERROR terrain=%s shape=%s max=%.3f mean=%.3f marching-ticks=%d first-step=%d arrived-at=%d%n",
                    terrain, shape, e.max(), e.mean(), e.ticks(), e.assembledAt(), e.arrivedAt());
            assertThat(e.max())
                    .as("the largest slot error, %s on terrain %s", shape, terrain)
                    .isLessThan(1.0);
        }
    }

    @Test
    void classesTakeRowsMeleeInFrontRangedBehindTheRestBetween() {
        FormationFixtures f = FormationFixtures.flat(false);
        int[] spears = f.block(TemplateSet.INFANTRY, 12, 6, 1.5, 20, 40);
        int[] workers = f.block(TemplateSet.WORKER, 6, 6, 1.5, 20, 46);
        int[] archers = f.block(FormationFixtures.ARCHER, 12, 6, 1.5, 20, 52);
        FormationController c = f.march(
                FormationFixtures.both(FormationFixtures.both(archers, workers), spears), 100, 46, FormationShape.BOX);

        assertThat(c.size()).isEqualTo(30);
        double frontOfSpears = Double.MAX_VALUE;
        double backOfSpears = -Double.MAX_VALUE;
        double frontOfWorkers = Double.MAX_VALUE;
        double backOfWorkers = -Double.MAX_VALUE;
        double frontOfArchers = Double.MAX_VALUE;
        double backOfArchers = -Double.MAX_VALUE;
        for (int k = 0; k < c.size(); k++) {
            int handle = c.member(k);
            double ahead = c.forward(k);
            if (contains(spears, handle)) {
                frontOfSpears = Math.min(frontOfSpears, ahead);
                backOfSpears = Math.max(backOfSpears, ahead);
            } else if (contains(workers, handle)) {
                frontOfWorkers = Math.min(frontOfWorkers, ahead);
                backOfWorkers = Math.max(backOfWorkers, ahead);
            } else {
                frontOfArchers = Math.min(frontOfArchers, ahead);
                backOfArchers = Math.max(backOfArchers, ahead);
            }
        }
        assertThat(frontOfSpears)
                .as("the spears' rearmost row is ahead of the workers' front")
                .isGreaterThan(backOfWorkers);
        assertThat(frontOfWorkers)
                .as("the workers' rearmost row is ahead of the archers' front")
                .isGreaterThan(backOfArchers);
        assertThat(backOfSpears).isGreaterThan(frontOfSpears - 1e-9);
    }

    @Test
    void everyMemberHasOnePlaceAndItsOrderNamesIt() {
        FormationFixtures f = FormationFixtures.flat(false);
        int[] units = f.block(TemplateSet.INFANTRY, 23, 6, 1.5, 20, 40);
        FormationController c = f.march(units, 100, 46, FormationShape.BOX);

        Set<Integer> seen = new HashSet<>();
        for (int k = 0; k < c.size(); k++) {
            int handle = c.member(k);
            assertThat(seen.add(handle))
                    .as("unit %s has one place", Handle.toString(handle))
                    .isTrue();
            int i = Handle.index(handle);
            assertThat(f.s.orders().kind(i)).isEqualTo(OrderKind.FORMATION);
            assertThat(f.s.orders().target(i)).isEqualTo(c.id());
            assertThat(f.s.orders().slot(i)).isEqualTo(k);
        }
        assertThat(seen).containsExactlyInAnyOrderElementsOf(boxed(units));
    }

    @Test
    void aFormationFromTheSameStartHasTheSamePlaces() {
        List<Integer> first = places();
        assertThat(places()).isEqualTo(first);
    }

    @Test
    void placesAreChosenOnceForTheSameMembers() {
        FormationFixtures f = FormationFixtures.flat(true);
        int[] units = f.block(TemplateSet.INFANTRY, 30, 6, 1.5, 20, 50);
        FormationController c = f.march(units, 90, 56, FormationShape.BOX);
        List<Integer> chosen = FormationFixtures.members(c);
        double[] lateral = lateral(c);

        f.h.runTicks(200);

        assertThat(FormationFixtures.members(c)).isEqualTo(chosen);
        assertThat(lateral(c)).isEqualTo(lateral);
    }

    @Test
    void aLineIsThreeRanksWide() {
        FormationFixtures f = FormationFixtures.flat(false);
        int[] units = f.block(TemplateSet.INFANTRY, 30, 6, 1.5, 20, 40);
        FormationController c = f.march(units, 100, 46, FormationShape.LINE);

        Set<Double> ranks = new HashSet<>();
        for (int k = 0; k < c.size(); k++) {
            ranks.add(c.forward(k));
        }
        assertThat(ranks).as("a line of thirty spearmen: three ranks of ten").hasSize(3);
        double widest = 0;
        for (int k = 0; k < c.size(); k++) {
            widest = Math.max(widest, Math.abs(c.lateral(k)));
        }
        assertThat(widest).as("half the line's width, ten places wide").isGreaterThan(4);
    }

    @Test
    void staggeredAndFlankKeepMinimumSlotSpacingAcrossCounts() {
        double spacing = SlotLayout.spacing(0.35);
        for (FormationShape shape : List.of(FormationShape.STAGGERED, FormationShape.FLANK)) {
            for (int count : List.of(1, 3, 4, 8, 12, 25)) {
                FormationController a = placeUniform(count, shape);
                FormationController b = placeUniform(count, shape);
                assertThat(a.size()).isEqualTo(count);
                assertThat(FormationFixtures.members(a)).isEqualTo(FormationFixtures.members(b));
                assertThat(lateral(a)).isEqualTo(lateral(b));
                assertThat(forward(a)).isEqualTo(forward(b));
                assertNoCollision(a, spacing, shape + " count=" + count);
            }
            for (int count : List.of(12, 25)) {
                FormationFixtures f = FormationFixtures.flat(false);
                int meleeCount = count / 2;
                int rangedCount = count - meleeCount;
                int[] melee = f.block(TemplateSet.INFANTRY, meleeCount, 6, 1.5, 20, 40);
                int[] ranged = f.block(FormationFixtures.ARCHER, rangedCount, 6, 1.5, 20, 46);
                FormationController mixed = f.march(FormationFixtures.both(melee, ranged), 100, 46, shape);
                assertNoCollision(mixed, spacing, shape + " mixed count=" + count);
            }
            for (int count : List.of(7, 11, 13)) { // three classes, rows of unequal sizes (5, 1, 5 and the like)
                FormationFixtures f = FormationFixtures.flat(false);
                int[] melee = f.block(TemplateSet.INFANTRY, count / 2, 6, 1.5, 20, 40);
                int[] workers = f.block(TemplateSet.WORKER, 1, 6, 1.5, 20, 43);
                int[] ranged = f.block(FormationFixtures.ARCHER, count - count / 2 - 1, 6, 1.5, 20, 46);
                FormationController mixed =
                        f.march(FormationFixtures.both(FormationFixtures.both(melee, workers), ranged), 100, 46, shape);
                assertNoCollision(mixed, spacing, shape + " three classes count=" + count);
                assertThat(mixed.slotSpacing()).as(shape + " slot spacing").isCloseTo(spacing, within(1e-9));
                double minLat = Double.MAX_VALUE;
                double maxLat = -Double.MAX_VALUE;
                for (int k = 0; k < mixed.size(); k++) {
                    minLat = Math.min(minLat, mixed.lateral(k));
                    maxLat = Math.max(maxLat, mixed.lateral(k));
                }
                assertThat(minLat + maxLat)
                        .as(shape + " centred across the facing")
                        .isCloseTo(0, within(1e-9));
            }
        }
    }

    @Test
    void staggeredHasTwoRanksAndHalfSlotLateralOffset() {
        double spacing = SlotLayout.spacing(0.35);
        for (int count : List.of(3, 4, 8, 12, 25)) {
            FormationController c = placeUniform(count, FormationShape.STAGGERED);
            Map<Long, List<Double>> byRank = new TreeMap<>(Comparator.reverseOrder());
            for (int k = 0; k < c.size(); k++) {
                long key = Math.round(c.forward(k) * 1_000_000.0);
                byRank.computeIfAbsent(key, ignored -> new ArrayList<>()).add(c.lateral(k));
            }
            assertThat(byRank).as("staggered count=" + count + " has two ranks").hasSize(2);
            List<List<Double>> ranks = List.copyOf(byRank.values());
            List<Double> front = ranks.get(0);
            List<Double> back = ranks.get(1);
            assertThat(front).hasSize((count + 1) / 2);
            assertThat(back).hasSize(count / 2);
            for (double backLat : back) {
                double nearest = Double.MAX_VALUE;
                for (double frontLat : front) {
                    nearest = Math.min(nearest, Math.abs(backLat - frontLat));
                }
                assertThat(nearest)
                        .as("half-slot lateral offset for count=" + count)
                        .isCloseTo(0.5 * spacing, org.assertj.core.data.Offset.offset(1e-9));
            }
        }
    }

    @Test
    void flankRefusesOuterQuarterAtFortyFiveDegrees() {
        double spacing = SlotLayout.spacing(0.35);
        double armStep = spacing / Math.sqrt(2.0);
        for (int count : List.of(1, 3, 4, 8)) {
            FormationController c = placeUniform(count, FormationShape.FLANK);
            int width = Math.max(1, (count + 2) / 3);
            int slot = 0;
            while (slot < count) {
                int size = Math.min(width, count - slot);
                double baseFwd = c.forward(slot);
                for (int col = 0; col < size; col++) {
                    assertThat(c.forward(slot + col))
                            .as("no wings below 4 slots per rank, count=" + count)
                            .isCloseTo(baseFwd, org.assertj.core.data.Offset.offset(1e-9));
                }
                slot += size;
            }
        }
        for (int count : List.of(12, 25)) {
            FormationController c = placeUniform(count, FormationShape.FLANK);
            int width = Math.max(1, (count + 2) / 3);
            int slot = 0;
            while (slot < count) {
                int size = Math.min(width, count - slot);
                int wing = size / 4;
                assertThat(wing).isGreaterThanOrEqualTo(1);
                double baseFwd = c.forward(slot + wing);
                for (int col = wing; col <= size - 1 - wing; col++) {
                    assertThat(c.forward(slot + col))
                            .as("center line flat, count=" + count)
                            .isCloseTo(baseFwd, org.assertj.core.data.Offset.offset(1e-9));
                }
                for (int col = wing - 1; col >= 0; col--) {
                    int d = wing - col;
                    assertThat(c.lateral(slot + col) - c.lateral(slot + wing))
                            .isCloseTo(d * armStep, org.assertj.core.data.Offset.offset(1e-9));
                    assertThat(c.forward(slot + wing) - c.forward(slot + col))
                            .isCloseTo(d * armStep, org.assertj.core.data.Offset.offset(1e-9));
                    assertThat(DetMath.length(
                                    c.lateral(slot + col) - c.lateral(slot + col + 1),
                                    c.forward(slot + col) - c.forward(slot + col + 1)))
                            .isCloseTo(spacing, org.assertj.core.data.Offset.offset(1e-9));
                }
                int rightEnd = size - 1 - wing;
                for (int col = rightEnd + 1; col < size; col++) {
                    int d = col - rightEnd;
                    assertThat(c.lateral(slot + rightEnd) - c.lateral(slot + col))
                            .isCloseTo(d * armStep, org.assertj.core.data.Offset.offset(1e-9));
                    assertThat(c.forward(slot + rightEnd) - c.forward(slot + col))
                            .isCloseTo(d * armStep, org.assertj.core.data.Offset.offset(1e-9));
                    assertThat(DetMath.length(
                                    c.lateral(slot + col) - c.lateral(slot + col - 1),
                                    c.forward(slot + col) - c.forward(slot + col - 1)))
                            .isCloseTo(spacing, org.assertj.core.data.Offset.offset(1e-9));
                }
                slot += size;
            }
        }
    }

    @Test
    void staggeredAndFlankArriveWithinOneBlockOfTheirSlotsOnFlatGround() {
        for (FormationShape shape : List.of(FormationShape.STAGGERED, FormationShape.FLANK)) {
            for (int count : List.of(12, 25)) {
                FormationFixtures f = FormationFixtures.flat(true);
                int[] units = f.block(TemplateSet.INFANTRY, count, 6, 1.5, 20, 50);
                FormationController c = f.march(units, 90, 56, shape);
                for (int t = 1; t <= 1200 && !c.holding(); t++) {
                    f.h.step();
                }
                assertThat(c.holding())
                        .as(shape + " count=" + count + " arrived")
                        .isTrue();
                for (int k = 0; k < c.size(); k++) {
                    assertThat(f.error(c, k))
                            .as("final slot error for " + shape + " count=" + count + " slot=" + k)
                            .isLessThan(1.0);
                }
            }
        }
    }

    @Test
    void flankWidensCrossingMarginByOneSlot() {
        FormationController line = placeUniform(12, FormationShape.LINE);
        FormationController flank = placeUniform(12, FormationShape.FLANK);
        assertThat(Formations.crossingMargin(line))
                .isCloseTo(line.reach() + FormationController.LOOK + 2, org.assertj.core.data.Offset.offset(1e-9));
        assertThat(Formations.crossingMargin(flank))
                .isCloseTo(
                        flank.reach() + FormationController.LOOK + 2 + SlotLayout.spacing(0.35),
                        org.assertj.core.data.Offset.offset(1e-9));
    }

    private static FormationController placeUniform(int count, FormationShape shape) {
        FormationFixtures f = FormationFixtures.flat(false);
        int[] units = f.block(TemplateSet.INFANTRY, count, 6, 1.5, 20, 40);
        if (count < 2) {
            FormationController c = Formations.form(f.s, shape, units, 100, 46);
            assertThat(c).isNotNull();
            return c;
        }
        return f.march(units, 100, 46, shape);
    }

    private static void assertNoCollision(FormationController c, double spacing, String label) {
        for (int a = 0; a < c.size(); a++) {
            for (int b = a + 1; b < c.size(); b++) {
                double dist = DetMath.length(c.lateral(a) - c.lateral(b), c.forward(a) - c.forward(b));
                assertThat(dist).as(label + " pair (" + a + "," + b + ")").isGreaterThanOrEqualTo(spacing - 1e-9);
            }
        }
    }

    private static double[] forward(FormationController c) {
        double[] out = new double[c.size()];
        for (int k = 0; k < out.length; k++) {
            out[k] = c.forward(k);
        }
        return out;
    }

    private static List<Integer> places() {
        FormationFixtures f = FormationFixtures.flat(false);
        int[] units = f.block(TemplateSet.INFANTRY, 30, 6, 1.5, 20, 50);
        return FormationFixtures.members(f.march(units, 90, 56, FormationShape.BOX));
    }

    private static double[] lateral(FormationController c) {
        double[] out = new double[c.size()];
        for (int k = 0; k < out.length; k++) {
            out[k] = c.lateral(k);
        }
        return out;
    }

    private static boolean contains(int[] units, int handle) {
        for (int u : units) {
            if (u == handle) {
                return true;
            }
        }
        return false;
    }

    private static List<Integer> boxed(int[] units) {
        return java.util.Arrays.stream(units).boxed().toList();
    }
}
