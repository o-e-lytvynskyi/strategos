package dev.strategos.core.content;

import java.util.List;

/**
 * The art palettes a civilisation's {@link CivDef.Art} may name (T26): the material palette of the built-in blueprints
 * and the unit look a palette brings. The default civilisation's palette is {@link #ROMAN}.
 */
public final class CivilisationArt {
    public static final String PLACEHOLDER = "strategos:placeholder";
    public static final String ROMAN = "strategos:roman";

    /** The palettes the engine knows; a civilisation file naming any other is refused. */
    public static List<String> palettes() {
        return List.of(PLACEHOLDER, ROMAN);
    }

    /** The unit skins M1 ships: what a civilisation's art offers its templates unless the file says otherwise. */
    public static List<String> defaultSkins() {
        return List.of("strategos:units/debug_walker", "strategos:units/infantry", "strategos:units/worker");
    }

    private CivilisationArt() {}

    public static boolean isKnown(String palette) {
        return palettes().contains(palette);
    }

    /** Whether palette {@code palette} dresses units in the Roman look (tunic texture and tier flag). */
    public static boolean romanLook(String palette) {
        return ROMAN.equals(palette);
    }

    /** {@link #material(String, String, String)} for a civilisation's own art. */
    public static String material(CivDef.Art art, String blueprint, String state) {
        return material(art.palette(), blueprint, state);
    }

    /**
     * Maps only full, solid building blocks. Footprints, door and spawn markers, and crop states are shared; so are the
     * palisade and its gate (BLD-13), wooden for every civilisation; the stone walls (BLD-14) are masonry.
     */
    public static String material(String civilisation, String blueprint, String state) {
        if (!ROMAN.equals(civilisation)) {
            return state;
        }
        return switch (blueprint) {
            case PlaceholderBlueprints.CIVIC_CENTRE,
                    PlaceholderBlueprints.HOUSE,
                    PlaceholderBlueprints.BARRACKS,
                    PlaceholderBlueprints.STOREHOUSE,
                    PlaceholderBlueprints.FARMSTEAD,
                    PlaceholderBlueprints.TOWER,
                    PlaceholderBlueprints.SENTRY_TOWER,
                    PlaceholderBlueprints.TEMPLE,
                    PlaceholderBlueprints.STONE_WALL,
                    PlaceholderBlueprints.STONE_WALL_GATE,
                    PlaceholderBlueprints.STONE_TOWER,
                    PlaceholderBlueprints.ARSENAL,
                    PlaceholderBlueprints.WONDER,
                    PlaceholderBlueprints.CORRAL,
                    PlaceholderBlueprints.MARKET,
                    PlaceholderBlueprints.DOCK -> romanMasonry(state);
            default -> state;
        };
    }

    private static String romanMasonry(String state) {
        return switch (state) {
            case "minecraft:cobblestone", "minecraft:packed_mud" -> "minecraft:smooth_sandstone";
            case "minecraft:stone_bricks", "minecraft:mud_bricks" -> "minecraft:cut_sandstone";
            case "minecraft:smooth_stone", "minecraft:polished_andesite" -> "minecraft:smooth_quartz";
            case "minecraft:chiseled_stone_bricks" -> "minecraft:quartz_pillar";
            case "minecraft:crimson_planks", "minecraft:terracotta" -> "minecraft:red_terracotta";
            default -> state;
        };
    }
}
