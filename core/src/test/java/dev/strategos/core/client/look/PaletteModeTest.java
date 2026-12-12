package dev.strategos.core.client.look;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.strategos.core.client.hud.HudTheme;
import dev.strategos.core.client.territory.BorderGeometry;
import dev.strategos.core.protocol.FactionPresentation;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** UI-19: verifies colour-vision palette separation, default parity and explicit-colour overrides. */
class PaletteModeTest {
    private static final double[][] NO_SIMULATION = new double[0][];
    private static final double[][] DEUT_MATRIX = {
        {0.367322, 0.860646, -0.227968},
        {0.280085, 0.672501, 0.047413},
        {-0.011820, 0.042940, 0.968881}
    };
    private static final double[][] PROT_MATRIX = {
        {0.152286, 1.052583, -0.204868},
        {0.114503, 0.786281, 0.099216},
        {-0.003882, -0.048116, 1.051998}
    };
    private static final double[][] TRIT_MATRIX = {
        {1.255528, -0.076749, -0.178779},
        {-0.078411, 0.930809, 0.147602},
        {0.004733, 0.691367, 0.303900}
    };

    private static double toLinear(double channel) {
        double v = channel / 255.0;
        return v <= 0.04045 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4);
    }

    private static double toSrgb(double linear) {
        double clamped = Math.max(0.0, Math.min(1.0, linear));
        double encoded = clamped <= 0.0031308 ? 12.92 * clamped : 1.055 * Math.pow(clamped, 1.0 / 2.4) - 0.055;
        return encoded * 255.0;
    }

    private static double[] simulate(int argb, double[][] matrix) {
        if (matrix.length == 0) {
            return new double[] {(argb >> 16) & 0xFF, (argb >> 8) & 0xFF, argb & 0xFF};
        }
        double r = toLinear((argb >> 16) & 0xFF);
        double g = toLinear((argb >> 8) & 0xFF);
        double b = toLinear(argb & 0xFF);
        return new double[] {
            toSrgb(matrix[0][0] * r + matrix[0][1] * g + matrix[0][2] * b),
            toSrgb(matrix[1][0] * r + matrix[1][1] * g + matrix[1][2] * b),
            toSrgb(matrix[2][0] * r + matrix[2][1] * g + matrix[2][2] * b)
        };
    }

    private static double minDistance(PaletteMode mode, double[][] matrix) {
        double best = Double.POSITIVE_INFINITY;
        for (int i = 0; i < 8; i++) {
            double[] a = simulate(mode.faction(i), matrix);
            for (int j = i + 1; j < 8; j++) {
                double[] b = simulate(mode.faction(j), matrix);
                double d = Math.hypot(a[0] - b[0], Math.hypot(a[1] - b[1], a[2] - b[2]));
                best = Math.min(best, d);
            }
        }
        return best;
    }

    @Test
    void defaultModeMatchesHudThemeAndUnitLookBitForBit() {
        for (int f = -1; f <= 10; f++) {
            assertThat(PaletteMode.DEFAULT.faction(f)).isEqualTo(HudTheme.DEFAULT.faction(f));
            assertThat(PaletteMode.DEFAULT.dyeName(f)).isEqualTo(UnitLook.dyeName(f));
        }
    }

    private static double[] lab(double[] rgb) {
        double r = toLinear((int) Math.round(rgb[0]));
        double g = toLinear((int) Math.round(rgb[1]));
        double b = toLinear((int) Math.round(rgb[2]));
        double x = labComponent((0.4124564 * r + 0.3575761 * g + 0.1804375 * b) / 0.95047);
        double y = labComponent(0.2126729 * r + 0.7151522 * g + 0.0721750 * b);
        double z = labComponent((0.0193339 * r + 0.1191920 * g + 0.9503041 * b) / 1.08883);
        return new double[] {116 * y - 16, 500 * (x - y), 200 * (y - z)};
    }

    private static double labComponent(double value) {
        return value > 0.008856 ? Math.cbrt(value) : 7.787 * value + 16.0 / 116;
    }

    private static double deltaE(int first, int second, double[][] matrix) {
        double[] a = lab(simulate(first, matrix));
        double[] b = lab(simulate(second, matrix));
        return Math.hypot(a[0] - b[0], Math.hypot(a[1] - b[1], a[2] - b[2]));
    }

    private static void assertPerceptuallyDistinct(int[] colours, double[][] matrix) {
        for (int i = 0; i < colours.length; i++) {
            for (int j = i + 1; j < colours.length; j++) {
                assertThat(deltaE(colours[i], colours[j], matrix))
                        .as("colours %s and %s", i, j)
                        .isGreaterThanOrEqualTo(15.0);
            }
        }
    }

    private static double[][] simulation(PaletteMode mode) {
        return switch (mode) {
            case DEUTERANOPIA -> DEUT_MATRIX;
            case PROTANOPIA -> PROT_MATRIX;
            case TRITANOPIA -> TRIT_MATRIX;
            case DEFAULT, HIGH_CONTRAST -> NO_SIMULATION;
        };
    }

    @Test
    void factionsAndRelationsHavePerceptualSeparation() {
        for (PaletteMode mode : PaletteMode.values()) {
            int[] factions = new int[8];
            for (int i = 0; i < factions.length; i++) factions[i] = mode.faction(i);
            int[] relations = {mode.ownBorder(), mode.allyBorder(), mode.enemyBorder()};
            assertPerceptuallyDistinct(factions, NO_SIMULATION);
            assertPerceptuallyDistinct(relations, NO_SIMULATION);
            assertPerceptuallyDistinct(factions, simulation(mode));
            assertPerceptuallyDistinct(relations, simulation(mode));
        }
    }

    @Test
    void accessibilityBordersUsePaletteSpecificColoursAndKeepAlliesAndEnemiesDistinctFromFactions() {
        Set<List<Integer>> triples = new HashSet<>();
        for (PaletteMode mode : PaletteMode.values()) {
            if (mode == PaletteMode.DEFAULT) continue;
            triples.add(List.of(mode.ownBorder(), mode.allyBorder(), mode.enemyBorder()));
            for (int border : new int[] {mode.allyBorder(), mode.enemyBorder()}) {
                for (int faction = 0; faction <= 7; faction++) {
                    for (double[][] matrix : List.of(NO_SIMULATION, simulation(mode))) {
                        assertThat(deltaE(border, mode.faction(faction), matrix))
                                .as("%s border %08X vs faction %s", mode, border, faction)
                                .isGreaterThanOrEqualTo(15.0);
                    }
                }
            }
        }
        assertThat(triples).hasSizeGreaterThan(1);
    }

    @Test
    void compositedBordersContrastAndStayDistinctOnDarkTerrain() {
        for (PaletteMode mode : PaletteMode.values()) {
            int[] borders = {mode.ownBorder(), mode.allyBorder(), mode.enemyBorder()};
            for (int background : new int[] {0x2A3B24, 0x333333}) {
                int[] blended = new int[borders.length];
                for (int i = 0; i < borders.length; i++) {
                    assertThat(contrast(borders[i], background))
                            .as("%s border %08X on %06X", mode, borders[i], background)
                            .isGreaterThanOrEqualTo(3.0);
                    blended[i] = compositeRgb(borders[i], background);
                }
                assertPerceptuallyDistinct(blended, NO_SIMULATION);
                assertPerceptuallyDistinct(blended, simulation(mode));
            }
        }
        assertThat(contrast(BorderGeometry.EDGE, 0xD8D8D8)).isGreaterThanOrEqualTo(3.0);
    }

    private static int compositeRgb(int foreground, int background) {
        double alpha = (foreground >>> 24) / 255.0;
        int r = (int) Math.round(composite(foreground >> 16, background >> 16, alpha));
        int g = (int) Math.round(composite(foreground >> 8, background >> 8, alpha));
        int b = (int) Math.round(composite(foreground, background, alpha));
        return (r << 16) | (g << 8) | b;
    }

    /** WCAG contrast after compositing the border over the opaque terrain. */
    private static double contrast(int foreground, int background) {
        double alpha = (foreground >>> 24) / 255.0;
        double a = luminance(
                composite(foreground >> 16, background >> 16, alpha),
                composite(foreground >> 8, background >> 8, alpha),
                composite(foreground, background, alpha));
        double b = luminance((background >> 16) & 0xFF, (background >> 8) & 0xFF, background & 0xFF);
        return (Math.max(a, b) + 0.05) / (Math.min(a, b) + 0.05);
    }

    private static double composite(int foreground, int background, double alpha) {
        return alpha * (foreground & 0xFF) + (1 - alpha) * (background & 0xFF);
    }

    private static double luminance(double r, double g, double b) {
        return 0.2126 * toLinear(r) + 0.7152 * toLinear(g) + 0.0722 * toLinear(b);
    }

    @Test
    void factionDyesAreDistinctVanillaNames() {
        Set<String> valid = Set.of(
                "white",
                "orange",
                "magenta",
                "light_blue",
                "yellow",
                "lime",
                "pink",
                "gray",
                "light_gray",
                "cyan",
                "purple",
                "blue",
                "brown",
                "green",
                "red",
                "black");
        for (PaletteMode mode : PaletteMode.values()) {
            Set<String> dyes = new HashSet<>();
            for (int faction = 0; faction < 8; faction++) {
                assertThat(valid).contains(mode.dyeName(faction));
                assertThat(dyes.add(mode.dyeName(faction))).isTrue();
            }
        }
    }

    @Test
    void simulatedCvdPairsStayDistinct() {
        assertThat(minDistance(PaletteMode.DEUTERANOPIA, DEUT_MATRIX)).isGreaterThanOrEqualTo(40.0);
        assertThat(minDistance(PaletteMode.PROTANOPIA, PROT_MATRIX)).isGreaterThanOrEqualTo(40.0);
        assertThat(minDistance(PaletteMode.TRITANOPIA, TRIT_MATRIX)).isGreaterThanOrEqualTo(40.0);
        assertThat(minDistance(PaletteMode.HIGH_CONTRAST, NO_SIMULATION)).isGreaterThanOrEqualTo(40.0);
    }

    @Test
    void factionPaletteDelegatesDefaultAndOverridesForAccessibility() {
        var palette = new FactionPalette(
                new FactionPresentation(List.of(new FactionPresentation.Style("strategos:placeholder", 14))));
        assertThat(palette.colour(0, PaletteMode.DEFAULT)).isEqualTo(palette.colour(0));
        assertThat(palette.dyeName(0, PaletteMode.DEFAULT)).isEqualTo(palette.dyeName(0));
        assertThat(palette.colour(0, PaletteMode.DEUTERANOPIA)).isEqualTo(PaletteMode.DEUTERANOPIA.faction(0));
        assertThat(palette.dyeName(0, PaletteMode.HIGH_CONTRAST)).isEqualTo(PaletteMode.HIGH_CONTRAST.dyeName(0));
    }

    @Test
    void byIdResolvesAndRejectsUnknown() {
        assertThat(PaletteMode.byId("DEUTERANOPIA")).isEqualTo(PaletteMode.DEUTERANOPIA);
        assertThat(PaletteMode.byId("high_contrast")).isEqualTo(PaletteMode.HIGH_CONTRAST);
        assertThatThrownBy(() -> PaletteMode.byId("unknown")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void borderColoursPreserveDefaultAndStayDistinctPerMode() {
        assertThat(PaletteMode.DEFAULT.ownBorder()).isEqualTo(BorderGeometry.OWN);
        assertThat(PaletteMode.DEFAULT.allyBorder()).isEqualTo(BorderGeometry.ALLY);
        assertThat(PaletteMode.DEFAULT.enemyBorder()).isEqualTo(BorderGeometry.ENEMY);
        for (PaletteMode mode : PaletteMode.values()) {
            assertThat(mode.ownBorder() >>> 24).isEqualTo(0xD0);
            assertThat(mode.allyBorder() >>> 24).isEqualTo(0xD0);
            assertThat(mode.enemyBorder() >>> 24).isEqualTo(0xD0);
            assertThat(List.of(mode.ownBorder(), mode.allyBorder(), mode.enemyBorder()))
                    .doesNotHaveDuplicates();
        }
    }
}
