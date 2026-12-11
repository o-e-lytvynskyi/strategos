package dev.strategos.core.content;

import dev.strategos.core.shared.Rng;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * M3's placeholder buildings (BLD-01, ART-01), generated in code so construction never waits for art: a civic centre,
 * a house and a barracks of non-flammable blocks, each a floor, walls with a doorway on its north side (z = 0) and a
 * roof. The mod's {@code .nbt} structures are written from these and read back equal (BLD-01.1); owner-built
 * blueprints may replace them later. Build order and damage ranks follow {@link #build}.
 */
public final class PlaceholderBlueprints {
    public static final String CIVIC_CENTRE = "strategos:civic_centre";
    public static final String HOUSE = "strategos:house";
    public static final String BARRACKS = "strategos:barracks";
    public static final String FIELD = "strategos:field";
    public static final String STOREHOUSE = "strategos:storehouse";
    public static final String FARMSTEAD = "strategos:farmstead";
    public static final String TOWER = "strategos:tower";
    public static final String SENTRY_TOWER = "strategos:sentry_tower";
    public static final String ARSENAL = "strategos:arsenal";
    public static final String TEMPLE = "strategos:temple";
    public static final String WONDER = "strategos:wonder";
    public static final String CORRAL = "strategos:corral";
    public static final String MARKET = "strategos:market";
    public static final String DOCK = "strategos:dock";
    public static final String PALISADE = "strategos:palisade";
    public static final String PALISADE_GATE = "strategos:palisade_gate";
    public static final String STONE_WALL = "strategos:stone_wall";
    public static final String STONE_WALL_GATE = "strategos:stone_wall_gate";
    public static final String STONE_TOWER = "strategos:stone_tower";
    public static final String QUARRY = "strategos:quarry";
    public static final String QUARRY_LARGE = "strategos:quarry_large";
    public static final String IRON_MINE = "strategos:iron_mine";
    public static final String IRON_MINE_LARGE = "strategos:iron_mine_large";

    private PlaceholderBlueprints() {}

    /** Every placeholder. */
    public static List<Blueprint> all() {
        return List.of(
                civicCentre(),
                house(),
                barracks(),
                field(),
                storehouse(),
                farmstead(),
                tower(),
                sentryTower(),
                palisade(),
                palisadeGate(),
                stoneWall(),
                stoneWallGate(),
                stoneTower(),
                arsenal(),
                temple(),
                wonder(),
                corral(),
                market(),
                dock(),
                deposit(QUARRY, 3, "minecraft:stone", "minecraft:andesite"),
                deposit(QUARRY_LARGE, 5, "minecraft:stone", "minecraft:andesite"),
                deposit(IRON_MINE, 3, "minecraft:iron_ore", "minecraft:deepslate_iron_ore"),
                deposit(IRON_MINE_LARGE, 5, "minecraft:iron_ore", "minecraft:deepslate_iron_ore"));
    }

    /** Every placeholder, by id, in id order. */
    public static Map<String, Blueprint> byId() {
        Map<String, Blueprint> out = new TreeMap<>();
        for (Blueprint b : all()) {
            out.put(b.id(), b);
        }
        return out;
    }

    /** Where the civic centre's town bell stands, in blueprint coordinates: on the floor just inside the doorway (BLD-16). */
    public static final int CENTRE_BELL_X = 5;

    public static final int CENTRE_BELL_Y = 1;

    public static final int CENTRE_BELL_Z = 2;

    /** The bell block's state in the civic centre's palette. */
    public static final String BELL_BLOCK = "minecraft:bell[attachment=floor,facing=north,powered=false]";

    /**
     * 11 x 7 x 11: stone-brick walls with a three-wide doorway, a flat roof and a smaller cap, and the town bell
     * ({@link #CENTRE_BELL_X} and so on) on the floor inside the doorway (BLD-16).
     */
    public static Blueprint civicCentre() {
        Grid g = new Grid(
                11,
                7,
                11,
                List.of(
                        "minecraft:stone_bricks",
                        "minecraft:cobblestone",
                        "minecraft:polished_andesite",
                        "minecraft:chiseled_stone_bricks",
                        BELL_BLOCK));
        g.fill(0, 0, 0, 10, 0, 10, 1);
        for (int y = 1; y <= 4; y++) {
            g.ring(0, y, 0, 10, 10, y == 4 ? 3 : 0);
        }
        g.clear(4, 1, 0, 6, 3, 0); // the doorway
        g.fill(0, 5, 0, 10, 5, 10, 0);
        g.fill(2, 6, 2, 8, 6, 8, 2);
        g.set(CENTRE_BELL_X, CENTRE_BELL_Y, CENTRE_BELL_Z, 4);
        return g.blueprint(CIVIC_CENTRE, 5, 1, 0);
    }

    /**
     * 13 x 12 x 13 (MATCH-10): a stepped monument rising above every other building, with a three-wide doorway on the
     * north side and a central spire; non-flammable blocks only.
     */
    public static Blueprint wonder() {
        Grid g = new Grid(
                13,
                12,
                13,
                List.of(
                        "minecraft:stone_bricks",
                        "minecraft:cobblestone",
                        "minecraft:polished_andesite",
                        "minecraft:chiseled_stone_bricks",
                        "minecraft:smooth_stone",
                        "minecraft:terracotta"));
        g.fill(0, 0, 0, 12, 0, 12, 1);
        for (int y = 1; y <= 3; y++) {
            g.ring(0, y, 0, 12, 12, y == 3 ? 3 : 0);
            g.set(0, y, 0, 3);
            g.set(12, y, 0, 3);
            g.set(0, y, 12, 3);
            g.set(12, y, 12, 3);
        }
        g.clear(5, 1, 0, 7, 3, 0); // wide north doorway
        g.fill(1, 4, 1, 11, 4, 11, 4);
        for (int y = 4; y <= 5; y++) {
            g.set(1, y, 1, 2);
            g.set(11, y, 1, 2);
            g.set(1, y, 11, 2);
            g.set(11, y, 11, 2);
        }
        for (int y = 4; y <= 7; y++) {
            g.ring(2, y, 2, 10, 10, y == 7 ? 3 : 0);
        }
        g.fill(2, 7, 2, 10, 7, 10, 4);
        g.ring(4, 8, 4, 8, 8, 5);
        g.set(4, 8, 4, 3);
        g.set(8, 8, 4, 3);
        g.set(4, 8, 8, 3);
        g.set(8, 8, 8, 3);
        g.fill(4, 9, 4, 8, 9, 8, 4);
        g.fill(5, 10, 5, 7, 10, 7, 3);
        g.set(6, 11, 6, 5);
        return g.blueprint(WONDER, 6, 1, 0);
    }

    /**
     * 7 x 3 x 7 (ECO-12): a pen of packed mud inside a crimson fence two blocks high, its gate a gap in the north
     * fence, where the animals step out.
     */
    public static Blueprint corral() {
        Grid g = new Grid(
                7,
                3,
                7,
                List.of(
                        "minecraft:packed_mud",
                        "minecraft:crimson_fence[east=false,north=false,south=false,waterlogged=false,west=false]"));
        g.fill(0, 0, 0, 6, 0, 6, 0);
        for (int y = 1; y <= 2; y++) {
            g.ring(0, y, 0, 6, 6, 1);
        }
        g.clear(3, 1, 0, 3, 2, 0); // the gate
        return g.blueprint(CORRAL, 3, 1, 0);
    }

    /**
     * 5 x 4 x 8 (UNIT-08): a timber jetty of crimson wood, which never burns: a deck of planks over the water on piles
     * with a rail either side, its door, the berth ships leave from, at the water end of the middle, and a cobblestone
     * landing under a plank roof on four posts at the land end.
     */
    public static Blueprint dock() {
        Grid g = new Grid(
                5,
                4,
                8,
                List.of(
                        "minecraft:crimson_planks",
                        "minecraft:stripped_crimson_stem[axis=y]",
                        "minecraft:cobblestone"));
        g.fill(0, 0, 0, 4, 0, 5, 0); // the deck
        g.fill(0, 0, 6, 4, 0, 7, 2); // the landing
        for (int y = 1; y <= 2; y++) { // a pile at each corner of the water end's deck, and a post at the landing's
            g.set(0, y, 0, 1);
            g.set(4, y, 0, 1);
            g.set(0, y, 3, 1);
            g.set(4, y, 3, 1);
            g.set(0, y, 6, 1);
            g.set(4, y, 6, 1);
            g.set(0, y, 7, 1);
            g.set(4, y, 7, 1);
        }
        for (int z : new int[] {1, 2, 4, 5}) { // the rails
            g.set(0, 1, z, 0);
            g.set(4, 1, z, 0);
        }
        g.fill(0, 3, 6, 4, 3, 7, 0); // the landing's roof
        return g.blueprint(DOCK, 2, 1, 0);
    }

    /**
     * 7 x 5 x 7 (ECO-13): an open market hall: a polished floor, a stone-brick post at each corner, a terracotta roof
     * and four smooth-stone stalls under it; the sides are open, the door the middle of the north edge.
     */
    public static Blueprint market() {
        Grid g = new Grid(
                7,
                5,
                7,
                List.of(
                        "minecraft:polished_andesite",
                        "minecraft:stone_bricks",
                        "minecraft:terracotta",
                        "minecraft:smooth_stone"));
        g.fill(0, 0, 0, 6, 0, 6, 0);
        for (int y = 1; y <= 3; y++) { // a post at each corner
            g.set(0, y, 0, 1);
            g.set(6, y, 0, 1);
            g.set(0, y, 6, 1);
            g.set(6, y, 6, 1);
        }
        g.fill(0, 4, 0, 6, 4, 6, 2);
        g.set(2, 1, 2, 3); // the stalls
        g.set(4, 1, 2, 3);
        g.set(2, 1, 4, 3);
        g.set(4, 1, 4, 3);
        return g.blueprint(MARKET, 3, 1, 0);
    }

    /** 5 x 2 x 5: farmland, moist, under young wheat (ECO-09); its door the south edge's middle, for the lint. */
    public static Blueprint field() {
        Grid g = new Grid(5, 2, 5, List.of("minecraft:farmland[moisture=7]", "minecraft:wheat[age=0]"));
        g.fill(0, 0, 0, 4, 0, 4, 0);
        g.fill(0, 1, 0, 4, 1, 4, 1);
        return g.blueprint(FIELD, 2, 0, 0); // markers inside its two layers
    }

    /**
     * A deposit (ECO-08): a {@code side} × {@code side} mound, two layers of {@code main} with {@code vein} in a
     * checker and a smaller cap of {@code main}; its door marker on the south edge's middle, for the lint, though
     * nobody enters it.
     */
    public static Blueprint deposit(String id, int side, String main, String vein) {
        int sy = side == 3 ? 2 : 3;
        Grid g = new Grid(side, sy, side, List.of(main, vein));
        for (int x = 0; x < side; x++) {
            for (int z = 0; z < side; z++) {
                g.set(x, 0, z, (x + z) % 2 == 0 ? 0 : 1);
                g.set(x, 1, z, (x + z) % 2 == 0 ? 1 : 0);
            }
        }
        if (sy == 3) {
            g.fill(1, 2, 1, side - 2, 2, side - 2, 0);
        }
        return g.blueprint(id, side / 2, 0, 0);
    }

    /** 5 x 5 x 5: packed-mud walls on a cobblestone floor, crimson-plank corner posts and roof (crimson wood never burns). */
    public static Blueprint house() {
        Grid g = new Grid(
                5,
                5,
                5,
                List.of(
                        "minecraft:cobblestone",
                        "minecraft:packed_mud",
                        "minecraft:crimson_planks",
                        "minecraft:mud_bricks"));
        g.fill(0, 0, 0, 4, 0, 4, 0);
        for (int y = 1; y <= 3; y++) {
            g.ring(0, y, 0, 4, 4, 1);
            g.set(0, y, 0, 2);
            g.set(4, y, 0, 2);
            g.set(0, y, 4, 2);
            g.set(4, y, 4, 2);
        }
        g.clear(2, 1, 0, 2, 2, 0); // the doorway
        g.fill(0, 4, 0, 4, 4, 4, 2);
        return g.blueprint(HOUSE, 2, 1, 0);
    }

    /** 6 x 5 x 6 (BLD-08): a storehouse of stone bricks on cobblestone, wide doors, under a smooth-stone roof. */
    public static Blueprint storehouse() {
        Grid g = new Grid(
                6,
                5,
                6,
                List.of(
                        "minecraft:cobblestone",
                        "minecraft:stone_bricks",
                        "minecraft:smooth_stone",
                        "minecraft:polished_andesite"));
        g.fill(0, 0, 0, 5, 0, 5, 0);
        for (int y = 1; y <= 3; y++) {
            g.ring(0, y, 0, 5, 5, y == 3 ? 3 : 1);
        }
        g.clear(2, 1, 0, 3, 2, 0); // the doors, two wide for the carts
        g.fill(0, 4, 0, 5, 4, 5, 2);
        return g.blueprint(STOREHOUSE, 2, 1, 0);
    }

    /** 6 x 4 x 5 (BLD-08): a farmstead of packed mud and bricks, an open front, under a brick roof. */
    public static Blueprint farmstead() {
        Grid g = new Grid(
                6,
                4,
                5,
                List.of("minecraft:packed_mud", "minecraft:mud_bricks", "minecraft:bricks", "minecraft:terracotta"));
        g.fill(0, 0, 0, 5, 0, 4, 0);
        for (int y = 1; y <= 2; y++) {
            g.ring(0, y, 0, 5, 4, 1);
            g.set(0, y, 0, 3);
            g.set(5, y, 0, 3);
        }
        g.clear(1, 1, 0, 4, 2, 0); // the open front
        g.fill(0, 3, 0, 5, 3, 4, 2);
        return g.blueprint(FARMSTEAD, 2, 1, 0);
    }

    /**
     * 5 x 9 x 5 (BLD-17): a stone-brick shaft on a cobblestone base, a doorway on the north side, a polished-andesite
     * platform and a crenellated parapet above it, where the arrows leave from.
     */
    public static Blueprint tower() {
        Grid g = new Grid(
                5, 9, 5, List.of("minecraft:stone_bricks", "minecraft:cobblestone", "minecraft:polished_andesite"));
        g.fill(0, 0, 0, 4, 0, 4, 1);
        for (int y = 1; y <= 6; y++) {
            g.ring(0, y, 0, 4, 4, y <= 1 ? 1 : 0);
        }
        g.clear(2, 1, 0, 2, 2, 0); // the doorway
        g.fill(0, 7, 0, 4, 7, 4, 2);
        for (int i = 0; i <= 4; i += 2) { // the merlons: every other block of the parapet ring
            g.set(i, 8, 0, 0);
            g.set(i, 8, 4, 0);
            g.set(0, 8, i, 0);
            g.set(4, 8, i, 0);
        }
        return g.blueprint(TOWER, 2, 1, 0);
    }

    /**
     * 5 x 7 x 5 (BLD-12): a wooden lookout on a cobblestone footing, crimson-plank walls with a doorway on the north
     * side, a plank platform and a railing between four stem posts (crimson wood never burns). Lower than the defence
     * tower, on the same footprint, so an upgrade rewrites it in place.
     */
    public static Blueprint sentryTower() {
        Grid g = new Grid(
                5,
                7,
                5,
                List.of(
                        "minecraft:crimson_planks",
                        "minecraft:stripped_crimson_stem[axis=y]",
                        "minecraft:cobblestone"));
        g.fill(0, 0, 0, 4, 0, 4, 2);
        for (int y = 1; y <= 3; y++) {
            g.ring(0, y, 0, 4, 4, 0);
        }
        g.clear(2, 1, 0, 2, 2, 0); // the doorway
        g.fill(0, 4, 0, 4, 4, 4, 0);
        g.ring(0, 5, 0, 4, 4, 0);
        for (int y = 1; y <= 6; y++) { // the corner posts
            g.set(0, y, 0, 1);
            g.set(4, y, 0, 1);
            g.set(0, y, 4, 1);
            g.set(4, y, 4, 1);
        }
        return g.blueprint(SENTRY_TOWER, 2, 1, 0);
    }

    /** The palette of the walls (BLD-13): crimson wood never burns, so posts and rails are crimson stem and fence. */
    private static List<String> wallPalette() {
        return List.of(
                "minecraft:stripped_crimson_stem[axis=y]",
                "minecraft:crimson_fence[east=false,north=false,south=false,waterlogged=false,west=false]",
                "minecraft:crimson_fence_gate[facing=north,in_wall=false,open=false,powered=false]");
    }

    /**
     * 4 x 3 x 1 (BLD-13): a palisade segment along X, a stem post at each end and fence between, three high. A segment
     * is turned a quarter to run along Z; its blocks are not, and fences join their neighbours by themselves. Its door
     * marker is a formality (nobody enters a wall).
     */
    public static Blueprint palisade() {
        Grid g = new Grid(4, 3, 1, wallPalette());
        g.fill(0, 0, 0, 3, 2, 0, 1);
        g.fill(0, 0, 0, 0, 2, 0, 0);
        g.fill(3, 0, 0, 3, 2, 0, 0);
        return g.blueprint(PALISADE, 1, 0, 0);
    }

    /**
     * 4 x 4 x 1 (BLD-13): a palisade segment a block taller, its middle two columns fence gates two high under a
     * two-high fence lintel; the core opens and shuts them (the mod sets their {@code open} state), and units pass the
     * two columns as a gate.
     */
    public static Blueprint palisadeGate() {
        Grid g = new Grid(4, 4, 1, wallPalette());
        g.fill(0, 0, 0, 3, 3, 0, 1);
        g.fill(0, 0, 0, 0, 3, 0, 0);
        g.fill(3, 0, 0, 3, 3, 0, 0);
        g.fill(1, 0, 0, 2, 1, 0, 2);
        return g.blueprint(PALISADE_GATE, 1, 0, 0);
    }

    /** The palette of the stone walls (BLD-14): a cobblestone foot, stone-brick body, polished cap, and the gate's bars. */
    private static List<String> stoneWallPalette() {
        return List.of(
                "minecraft:stone_bricks",
                "minecraft:cobblestone",
                "minecraft:polished_andesite",
                "minecraft:iron_bars[east=false,north=false,south=false,waterlogged=false,west=false]");
    }

    /**
     * 4 x 4 x 2 (BLD-14): a stone wall segment along X, two blocks thick and four high (M14 spec §1.6 row 4): a
     * cobblestone foot, two layers of stone brick and a polished cap whose top is the walkable one a later task marks.
     */
    public static Blueprint stoneWall() {
        Grid g = new Grid(4, 4, 2, stoneWallPalette());
        g.fill(0, 0, 0, 3, 0, 1, 1);
        g.fill(0, 1, 0, 3, 2, 1, 0);
        g.fill(0, 3, 0, 3, 3, 1, 2);
        return g.blueprint(STONE_WALL, 1, 0, 0);
    }

    /**
     * 4 x 4 x 2 (BLD-14): a stone wall segment with its middle two columns, across both rows, iron bars three high
     * under the polished cap at layer y = 3; the core opens and shuts them (the mod takes the bars away while the door
     * is open), leaving the cap as the wall walk's lintel over the gate.
     */
    public static Blueprint stoneWallGate() {
        Grid g = new Grid(4, 4, 2, stoneWallPalette());
        g.fill(0, 0, 0, 3, 0, 1, 1);
        g.fill(0, 1, 0, 3, 2, 1, 0);
        g.fill(0, 3, 0, 3, 3, 1, 2);
        g.fill(1, 0, 0, 2, 2, 1, 3);
        return g.blueprint(STONE_WALL_GATE, 1, 0, 0);
    }

    /**
     * 4 x 8 x 4 (BLD-14): a tower of a stone wall, four blocks along the run and across it (so two wider than the wall,
     * which stands centred on it), double the wall's height. Behind a doorway on the north side (x 1..2, y 1..2, z 0),
     * a 2 x 2 shaft holds the stair in its north row — steps at (1, 1, 1) and (2, 1..2, 1) with stairwell headroom up
     * to the platform — and the wall walk's polished-andesite floor at (1..2, 3, 2) through the south row, with
     * openings at y 4..5 in the west and east rings (x 0 and 3, z 1..2) above the walk's y 3 floor; a hatch at
     * (1, 6, 1) opens onto the crenellated platform.
     */
    public static Blueprint stoneTower() {
        Grid g = new Grid(4, 8, 4, stoneWallPalette());
        g.fill(0, 0, 0, 3, 0, 3, 1);
        for (int y = 1; y <= 5; y++) {
            g.ring(0, y, 0, 3, 3, y == 1 ? 1 : 0);
        }
        g.clear(1, 1, 0, 2, 2, 0); // the doorway
        g.clear(0, 4, 1, 0, 5, 2); // west opening for the wall walk
        g.clear(3, 4, 1, 3, 5, 2); // east opening for the wall walk
        g.set(1, 1, 1, 2); // stair step 1 (stand at base+2)
        g.set(2, 1, 1, 0);
        g.set(2, 2, 1, 2); // stair step 2 (stand at base+3)
        g.fill(1, 3, 2, 2, 3, 2, 2); // the walk's floor through the shaft (stand at base+4)
        g.fill(0, 6, 0, 3, 6, 3, 2);
        g.clear(1, 6, 1, 1, 6, 1); // the shaft's way out onto the platform
        for (int x = 0; x <= 3; x++) { // the merlons: every other block of the platform's ring
            for (int z = 0; z <= 3; z++) {
                if ((x == 0 || z == 0 || x == 3 || z == 3) && (x + z) % 2 == 0) {
                    g.set(x, 7, z, 0);
                }
            }
        }
        return g.blueprint(STONE_TOWER, 1, 1, 0);
    }

    /**
     * 11 x 7 x 9 (CMB-09): stone-brick walls on a cobblestone base, a crimson-plank roof and a ridge, and a doorway three
     * wide and three high on the north side, wide enough for a ram to roll out of.
     */
    public static Blueprint arsenal() {
        Grid g = new Grid(
                11,
                7,
                9,
                List.of(
                        "minecraft:cobblestone",
                        "minecraft:stone_bricks",
                        "minecraft:crimson_planks",
                        "minecraft:polished_andesite"));
        g.fill(0, 0, 0, 10, 0, 8, 0);
        for (int y = 1; y <= 4; y++) {
            g.ring(0, y, 0, 10, 8, y == 1 ? 0 : 1);
        }
        g.clear(4, 1, 0, 6, 3, 0); // the doorway
        g.fill(0, 5, 0, 10, 5, 8, 2);
        g.fill(1, 6, 1, 9, 6, 7, 2);
        for (int x = 0; x <= 10; x += 5) { // polished stone at the lintel and the corners
            g.set(x, 4, 0, 3);
        }
        return g.blueprint(ARSENAL, 5, 1, 0);
    }

    /**
     * 9 x 7 x 9 (CMB-12): quartz-brick walls on a polished base, a white-terracotta roof with a ridge, chiseled
     * pillars at the corners and a doorway three wide and three high on the north side.
     */
    public static Blueprint temple() {
        Grid g = new Grid(
                9,
                7,
                9,
                List.of(
                        "minecraft:polished_andesite",
                        "minecraft:quartz_bricks",
                        "minecraft:white_terracotta",
                        "minecraft:chiseled_quartz_block"));
        g.fill(0, 0, 0, 8, 0, 8, 0);
        for (int y = 1; y <= 4; y++) {
            g.ring(0, y, 0, 8, 8, 1);
        }
        for (int y = 1; y <= 4; y++) { // a pillar at each corner
            g.set(0, y, 0, 3);
            g.set(8, y, 0, 3);
            g.set(0, y, 8, 3);
            g.set(8, y, 8, 3);
        }
        g.clear(3, 1, 0, 5, 3, 0); // the doorway
        g.fill(0, 5, 0, 8, 5, 8, 2);
        g.fill(1, 6, 1, 7, 6, 7, 2);
        return g.blueprint(TEMPLE, 4, 1, 0);
    }

    /** 9 x 6 x 7: mud-brick walls on cobblestone, a crimson-plank roof and a ridge. */
    public static Blueprint barracks() {
        Grid g = new Grid(
                9,
                6,
                7,
                List.of(
                        "minecraft:cobblestone",
                        "minecraft:mud_bricks",
                        "minecraft:crimson_planks",
                        "minecraft:stone_bricks"));
        g.fill(0, 0, 0, 8, 0, 6, 0);
        for (int y = 1; y <= 3; y++) {
            g.ring(0, y, 0, 8, 6, y == 3 ? 3 : 1);
        }
        g.clear(4, 1, 0, 4, 2, 0); // the doorway
        g.fill(0, 4, 0, 8, 4, 6, 2);
        g.fill(0, 5, 3, 8, 5, 3, 2);
        return g.blueprint(BARRACKS, 4, 1, 0);
    }

    /**
     * A blueprint of {@code cells} (by x, then y, then z, each a palette index or -1 for none) in build order: Y up,
     * then X, then Z. Ranks: -1 for the two lowest layers of the outer ring, which damage never removes (04 §11.8:
     * no passages); every other block a hash of the id and its index, raised above the block under it, so damage
     * takes a block only after what it holds up. The mod's loader builds a blueprint read from a structure the same
     * way, so order and ranks never depend on how a file lists its blocks.
     */
    public static Blueprint build(
            String id, int sx, int sy, int sz, List<String> palette, int[] cells, List<Blueprint.Marker> markers) {
        List<int[]> blocks = new ArrayList<>();
        int[] rankAt = new int[sx * sy * sz];
        java.util.Arrays.fill(rankAt, -2); // no block
        List<Integer> ranks = new ArrayList<>();
        for (int y = 0; y < sy; y++) {
            for (int x = 0; x < sx; x++) {
                for (int z = 0; z < sz; z++) {
                    int c = cells[(x * sy + y) * sz + z];
                    if (c < 0) {
                        continue;
                    }
                    int index = blocks.size();
                    blocks.add(new int[] {x, y, z, c});
                    boolean ring = x == 0 || z == 0 || x == sx - 1 || z == sz - 1;
                    int rank;
                    if (ring && y <= 1) {
                        rank = -1;
                    } else {
                        rank = (int) (Rng.mix64(id.hashCode() * 31L + index) & 0x3FF);
                        int below = y > 0 ? rankAt[(x * sy + y - 1) * sz + z] : -2;
                        if (below >= rank) {
                            rank = below + 1;
                        }
                    }
                    rankAt[(x * sy + y) * sz + z] = rank;
                    ranks.add(rank);
                }
            }
        }
        int[] flat = new int[blocks.size() * 4];
        for (int i = 0; i < blocks.size(); i++) {
            System.arraycopy(blocks.get(i), 0, flat, i * 4, 4);
        }
        return new Blueprint(
                id,
                sx,
                sy,
                sz,
                palette,
                flat,
                ranks.stream().mapToInt(Integer::intValue).toArray(),
                markers);
    }

    /** The problems of a blueprint's own rules (04 §11.7–11.8): its door, its ranks; flammable blocks are the mod's. */
    public static List<String> problems(Blueprint b) {
        List<String> out = new ArrayList<>();
        if (b.marker("door") == null) {
            out.add(b.id() + " has no door marker");
        }
        for (Blueprint.Marker m : b.markers()) {
            if (!Blueprint.markerKind(m.kind())) {
                out.add(b.id() + " has a marker of unknown kind '" + m.kind() + "'");
            }
        }
        int[] rankAt = new int[b.sizeX() * b.sizeY() * b.sizeZ()];
        java.util.Arrays.fill(rankAt, -2);
        for (int k = 0; k < b.count(); k++) {
            if (b.x(k) < 0
                    || b.y(k) < 0
                    || b.z(k) < 0
                    || b.x(k) >= b.sizeX()
                    || b.y(k) >= b.sizeY()
                    || b.z(k) >= b.sizeZ()) {
                out.add(b.id() + " block " + k + " outside its size");
                return out;
            }
            rankAt[(b.x(k) * b.sizeY() + b.y(k)) * b.sizeZ() + b.z(k)] = b.rank(k);
        }
        for (int k = 0; k < b.count(); k++) {
            int x = b.x(k);
            int y = b.y(k);
            int z = b.z(k);
            boolean ring = x == 0 || z == 0 || x == b.sizeX() - 1 || z == b.sizeZ() - 1;
            if (ring && y <= 1 && b.rank(k) != -1) {
                out.add(b.id() + " block " + k + " at (" + x + ", " + y + ", " + z
                        + ") is in the two lowest layers of the outer ring and ranked " + b.rank(k));
            }
            if (b.rank(k) >= 0 && y > 0) {
                int below = rankAt[(x * b.sizeY() + y - 1) * b.sizeZ() + z];
                if (below >= b.rank(k)) {
                    out.add(b.id() + " block " + k + " at (" + x + ", " + y + ", " + z + ") ranks " + b.rank(k)
                            + ", not above the block holding it up (" + below + ")");
                }
            }
        }
        return out;
    }

    /** A box of cells to draw a blueprint into. */
    static final class Grid {
        final int sx;
        final int sy;
        final int sz;
        final List<String> palette;
        final int[] cells;

        Grid(int sx, int sy, int sz, List<String> palette) {
            this.sx = sx;
            this.sy = sy;
            this.sz = sz;
            this.palette = palette;
            this.cells = new int[sx * sy * sz];
            java.util.Arrays.fill(cells, -1);
        }

        void set(int x, int y, int z, int state) {
            cells[(x * sy + y) * sz + z] = state;
        }

        void fill(int x0, int y0, int z0, int x1, int y1, int z1, int state) {
            for (int x = x0; x <= x1; x++) {
                for (int y = y0; y <= y1; y++) {
                    for (int z = z0; z <= z1; z++) {
                        set(x, y, z, state);
                    }
                }
            }
        }

        void clear(int x0, int y0, int z0, int x1, int y1, int z1) {
            fill(x0, y0, z0, x1, y1, z1, -1);
        }

        /** The ring of the rectangle (x0, z0)–(x1, z1) at height y. */
        void ring(int x0, int y, int z0, int x1, int z1, int state) {
            for (int x = x0; x <= x1; x++) {
                set(x, y, z0, state);
                set(x, y, z1, state);
            }
            for (int z = z0; z <= z1; z++) {
                set(x0, y, z, state);
                set(x1, y, z, state);
            }
        }

        /** The blueprint, its door marker in the doorway's lower cell and its spawn marker above it. */
        Blueprint blueprint(String id, int dx, int dy, int dz) {
            return build(
                    id,
                    sx,
                    sy,
                    sz,
                    palette,
                    cells,
                    List.of(new Blueprint.Marker("door", dx, dy, dz), new Blueprint.Marker("spawn", dx, dy + 1, dz)));
        }
    }
}
