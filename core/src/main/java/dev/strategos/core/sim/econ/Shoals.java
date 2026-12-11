package dev.strategos.core.sim.econ;

import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.sim.MatchBounds;
import dev.strategos.core.sim.MatchState;
import dev.strategos.core.sim.WorldEffect;
import dev.strategos.core.sim.nav.MaterialKind;
import dev.strategos.core.sim.nav.MobilityClass;
import dev.strategos.core.sim.world.WritePriority;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import org.jspecify.annotations.Nullable;

/**
 * Fish shoals (UNIT-08, §1.6 row 17): a shoal is a {@link MaterialKind#FISH} node of food's {@code fish} at a water
 * column a map names ({@code shoal_<n>}), with no blocks and four work slots on the water beside it, the cells west,
 * north, south and east of its column, in that order. Only ships gather it, and no ship gathers anything else
 * ({@link #mayWork}); an emptied shoal stays empty. A shoal has no template: its size is the command's.
 */
@CoreApi
public final class Shoals {
    /** The subtype of food a ship gathers at a shoal. */
    public static final String FISH = "fish";

    /** The food a map's shoal holds when nothing says otherwise, in whole units: two boat loads of twenty, ten times over. */
    public static final int DEFAULT_AMOUNT = 400;

    /** What a shoal shows on its bed (waterlogged, so the column stays water for ships) and what replaces it. */
    private static final String MARKER = "minecraft:sea_pickle[pickles=4,waterlogged=true]";

    private static final String WATER = "minecraft:water";

    private Shoals() {}

    /**
     * Spawns a shoal of {@code amount} whole food at column ({@code x}, {@code z}), its surface at world height {@code
     * y}; its node's id, or 0 when the column lies outside the match or the economy has no {@code food/fish}.
     */
    public static int spawn(MatchState s, int x, int y, int z, int amount) {
        MatchBounds bounds = s.config().bounds();
        EconomyRules economy = s.config().rules().economy();
        int food = economy.indexOf("food");
        int fish = food < 0 ? -1 : economy.resources().get(food).subtypes().indexOf(FISH);
        if (fish < 0 || amount <= 0 || x < 0 || z < 0 || x >= bounds.sizeX() || z >= bounds.sizeZ()) {
            return 0;
        }
        int[] around = new int[4];
        int n = 0;
        for (int k = 0; k < 4; k++) {
            int cx = x + (k == 0 ? -1 : k == 3 ? 1 : 0);
            int cz = z + (k == 1 ? -1 : k == 2 ? 1 : 0);
            if (cx >= 0 && cz >= 0 && cx < bounds.sizeX() && cz < bounds.sizeZ()) {
                around[n++] = NodeStore.cell(cx, cz);
            }
        }
        long total = Amount.of(amount);
        int id = s.addNode(
                MaterialKind.FISH,
                food,
                fish,
                0,
                total,
                x + 0.5,
                z + 0.5,
                y,
                new long[0],
                java.util.Arrays.copyOf(around, n));
        s.ledger().found(food, total);
        int bed = s.waterBedAt(x, y, z);
        if (bed
                != Integer
                        .MIN_VALUE) { // the picture: a sea pickle waterlogged on the bed, which keeps the column water
            s.outputs().add(new WorldEffect(id, WritePriority.COSMETIC, x, bed, z, MARKER, 0));
        }
        return id;
    }

    /** Takes up to {@code want} thousandths from shoal {@code node}; what it gave. */
    public static long take(MatchState s, int node, long want) {
        NodeStore nodes = s.nodes();
        long taken = nodes.take(node, want);
        if (taken > 0 && nodes.exhausted(node)) { // the fish are gone: the bed's water comes back
            show(s, node, true);
        }
        return taken;
    }

    /**
     * What shoal {@code node} shows on its bed now, or null while it cannot be told (its page is not resident, or the
     * bed is not found, {@link MatchState#waterBedAt}): a sea pickle while it has food, the bed's water once it has
     * none. The picture is the claim {@link dev.strategos.core.sim.WorldClaims} makes and the effect {@link #settle} and the shoal's own
     * changes write.
     */
    public static @Nullable WorldEffect picture(MatchState s, int node) {
        NodeStore nodes = s.nodes();
        int x = (int) Math.floor(nodes.anchorX(node));
        int z = (int) Math.floor(nodes.anchorZ(node));
        int bed = s.waterBedAt(x, nodes.baseY(node), z);
        if (bed == Integer.MIN_VALUE) {
            return null;
        }
        return new WorldEffect(node, WritePriority.COSMETIC, x, bed, z, nodes.exhausted(node) ? WATER : MARKER, 0);
    }

    private static int code(WorldEffect e) {
        return e.y() * 2 + (e.state().equals(MARKER) ? 1 : 0);
    }

    /** Writes shoal {@code node}'s picture when it is known and differs from what was last written (or {@code force}). */
    private static void show(MatchState s, int node, boolean force) {
        WorldEffect picture = picture(s, node);
        if (picture == null) {
            return;
        }
        Int2IntOpenHashMap shown = s.scratch().shoalsShown();
        int code = code(picture);
        if (force || !shown.containsKey(node) || shown.get(node) != code) {
            shown.put(node, code);
            s.outputs().add(picture);
        }
    }

    /**
     * Once a second: every shoal whose picture was never written, or changed since, is written: one on a page that was
     * not resident when it spawned or was emptied, or in a match restored from a save (the record of what was written
     * is not kept).
     */
    public static void settle(MatchState s) {
        if (s.tick() % 20 != 0) {
            return;
        }
        NodeStore nodes = s.nodes();
        for (int id = 1; id <= nodes.count(); id++) {
            if (nodes.kind(id) == MaterialKind.FISH) {
                show(s, id, false);
            }
        }
    }

    /** The pictures of every shoal whose page is resident, as the world must stand (MATCH-04's reconciler). */
    public static void claims(MatchState s, java.util.List<WorldEffect> out) {
        NodeStore nodes = s.nodes();
        for (int id = 1; id <= nodes.count(); id++) {
            if (nodes.kind(id) == MaterialKind.FISH) {
                WorldEffect picture = picture(s, id);
                if (picture != null) {
                    out.add(picture);
                }
            }
        }
    }

    /**
     * Whether unit {@code unit} (an entity index) may work node {@code node}: a shoal only by a ship, any other node
     * only by a unit that is not one.
     */
    public static boolean mayWork(MatchState s, int unit, int node) {
        return (s.nodes().kind(node) == MaterialKind.FISH) == (s.mobility(unit) == MobilityClass.NAVAL);
    }
}
