package dev.strategos.core.content;

/** Material palette for the original Roman art on the built-in blueprints. */
public final class CivilisationArt {
    public static final String PLACEHOLDER = "strategos:placeholder";
    public static final String ROMAN = "strategos:roman";

    private CivilisationArt() {}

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
