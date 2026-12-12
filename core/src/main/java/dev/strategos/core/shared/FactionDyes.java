package dev.strategos.core.shared;

/**
 * The vanilla dye a faction shows (M7 presentation): a chosen palette colour {@code 0..15} names its dye, and a faction
 * with none ({@code -1}, the legacy matches) gets the dye its number has always had. The client paints with the RGB
 * and the banners, shields and sacred sites' stained glass (MATCH-15) use the name, so one table serves them all. The
 * ids, names and RGB values are Minecraft 1.21.1's {@code DyeColor}, checked against the cached engine sources.
 */
@CoreApi
public final class FactionDyes {
    /** How many palette colours there are. */
    public static final int COUNT = 16;

    private enum Dye {
        WHITE(0xF9FFFE, "white"),
        ORANGE(0xF9801D, "orange"),
        MAGENTA(0xC74EBD, "magenta"),
        LIGHT_BLUE(0x3AB3DA, "light_blue"),
        YELLOW(0xFED83D, "yellow"),
        LIME(0x80C71F, "lime"),
        PINK(0xF38BAA, "pink"),
        GRAY(0x474F52, "gray"),
        LIGHT_GRAY(0x9D9D97, "light_gray"),
        CYAN(0x169C9C, "cyan"),
        PURPLE(0x8932B8, "purple"),
        BLUE(0x3C44AA, "blue"),
        BROWN(0x835432, "brown"),
        GREEN(0x5E7C16, "green"),
        RED(0xB02E26, "red"),
        BLACK(0x1D1D21, "black");

        private final int rgb;
        private final String id;

        Dye(int rgb, String id) {
            this.rgb = rgb;
            this.id = id;
        }

        /** The dye of palette colour {@code colour}: Minecraft's {@code DyeColor} ids are these in order. */
        static Dye of(int colour) {
            if (colour < 0 || colour >= COUNT) {
                throw new IllegalArgumentException("colour outside palette");
            }
            return values()[colour];
        }
    }

    private FactionDyes() {}

    /** The RGB of palette colour {@code colour} ({@code 0..15}), without alpha. */
    public static int rgb(int colour) {
        return Dye.of(colour).rgb;
    }

    /** The vanilla name of palette colour {@code colour} ({@code 0..15}): {@code "red"}, {@code "light_blue"}. */
    public static String name(int colour) {
        return Dye.of(colour).id;
    }

    /** The dye of faction {@code faction} whose chosen colour is {@code colour}; {@code -1} (none chosen) gives the legacy dye. */
    public static String name(int colour, int faction) {
        return colour >= 0 ? name(colour) : legacyName(faction);
    }

    /** The vanilla dye nearest faction {@code faction}'s legacy colour, by name: the banner's base on its shields. */
    public static String legacyName(int faction) {
        return switch (faction) {
            case 0 -> "blue";
            case 1 -> "red";
            case 2 -> "lime";
            case 3 -> "yellow";
            case 4 -> "purple";
            case 5 -> "orange";
            case 6 -> "cyan";
            default -> "white";
        };
    }
}
