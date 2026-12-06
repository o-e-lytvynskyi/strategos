package dev.strategos.core.sim.ai;

import dev.strategos.core.content.Footprint;
import dev.strategos.core.content.StartSlot;
import dev.strategos.core.shared.DetMath;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.sim.UnitView;
import dev.strategos.core.sim.build.BuildingView;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * Where a computer player's base is in a think: the middle of its finished civic centre nearest its own start (its
 * first one when the start is unknown), the nearest enemy civic centre (or the enemy start when none is visible,
 * AI-18), and which way its sites mirror (the second start slot of a point-mirrored map turns them round).
 */
public record Base(
        BuildingView centre,
        double x,
        double z,
        @Nullable BuildingView enemy,
        int mirror,
        double aimX,
        double aimZ,
        boolean fallen) {
    /** The economy's reach from a centre, blocks: farther than this no node is gathered at (QA-12), and no base's resources lie. */
    public static final double REACH = 128;

    /** The base in {@code view}, or null while the player holds no finished centre. */
    public static @Nullable Base of(AiView view) {
        BuildingView own = homeCentre(view);
        if (own == null) {
            return null;
        }
        Footprint f = own.footprint();
        double x = f.anchorX() + f.spanX() / 2.0;
        double z = f.anchorZ() + f.spanZ() / 2.0;
        BuildingView enemy = null;
        double best = Double.POSITIVE_INFINITY;
        for (BuildingView b : view.enemyBuildings()) {
            if (view.isCentre(b)) {
                Footprint e = b.footprint();
                double d = DetMath.length(e.anchorX() + e.spanX() / 2.0 - x, e.anchorZ() + e.spanZ() / 2.0 - z);
                if (d < best) {
                    best = d;
                    enemy = b;
                }
            }
        }
        StartSlot home = enemy == null ? enemyStart(view, x, z) : null;
        boolean fallen = home != null && standingAt(view, home.x() + 0.5, home.z() + 0.5);
        if (fallen) {
            // QA-12: one of our soldiers stands at the enemy's start and sees no centre: it is down. What else of the
            // enemy's stands in sight is the target, the nearest first, so conquest can finish; fields and
            // decorations do not count to it
            for (BuildingView b : view.enemyBuildings()) {
                if (b.state() != 2 || view.is(b.template(), "Field") || view.is(b.template(), "Decoration")) {
                    continue;
                }
                Footprint e = b.footprint();
                double d = DetMath.length(e.anchorX() + e.spanX() / 2.0 - x, e.anchorZ() + e.spanZ() / 2.0 - z);
                if (d < best) {
                    best = d;
                    enemy = b;
                }
            }
        }
        double aimX;
        double aimZ;
        if (enemy != null) {
            Footprint e = enemy.footprint();
            aimX = e.anchorX() + e.spanX() / 2.0;
            aimZ = e.anchorZ() + e.spanZ() / 2.0;
        } else {
            Vec2d remembered = view.rememberedDestination(x, z);
            if (remembered != null) {
                aimX = remembered.x();
                aimZ = remembered.z();
            } else if (home != null) {
                aimX = home.x() + 0.5;
                aimZ = home.z() + 0.5;
            } else {
                aimX = x;
                aimZ = z;
            }
        }
        int mirror = x < view.bounds().sizeX() / 2.0 ? 1 : -1;
        return new Base(own, x, z, enemy, mirror, aimX, aimZ, fallen);
    }

    /**
     * The player's finished civic centre nearest its own start slot (slots indexed by faction), else its first. A player
     * that took the fallen enemy's start with a second centre keeps its base at home: the first centre found would put
     * the base, and the front a wave marches to, on that building's footprint.
     */
    private static @Nullable BuildingView homeCentre(AiView view) {
        List<StartSlot> starts = view.startPositions();
        int faction = view.faction();
        StartSlot home = faction >= 0 && faction < starts.size() && starts.size() > 1 ? starts.get(faction) : null;
        BuildingView best = null;
        double bestD = Double.POSITIVE_INFINITY;
        for (BuildingView b : view.buildings()) {
            if (b.state() != 2 || !view.isCentre(b)) {
                continue;
            }
            if (home == null) {
                return b;
            }
            Footprint f = b.footprint();
            double d = DetMath.length(
                    f.anchorX() + f.spanX() / 2.0 - home.x() - 0.5, f.anchorZ() + f.spanZ() / 2.0 - home.z() - 0.5);
            if (d < bestD) {
                bestD = d;
                best = b;
            }
        }
        return best;
    }

    /** How near the enemy's start a soldier of ours stands to see its centre, if one stands there: blocks. */
    static final double SIGHT = 12;

    private static boolean standingAt(AiView view, double x, double z) {
        for (UnitView u : view.units()) {
            if (view.role(u) != AiView.ROLE_NONE && DetMath.length(u.x() - x, u.z() - z) <= SIGHT) {
                return true;
            }
        }
        return false;
    }

    /**
     * The opposing start to approach when no enemy building is visible (AI-06, AI-18). A scenario without indexed
     * starts keeps the legacy distant fallback only where there are no allied factions.
     */
    public static @Nullable StartSlot enemyStart(AiView view, double x, double z) {
        List<StartSlot> starts = view.startPositions();
        if (starts.isEmpty()) {
            return null;
        }
        int faction = view.faction();
        if (faction >= 0 && faction < starts.size() && starts.size() > 1) {
            StartSlot best = null;
            double bestD = Double.POSITIVE_INFINITY;
            for (int i = 0; i < starts.size(); i++) {
                if (!view.hostileFaction(i)) {
                    continue;
                }
                StartSlot s = starts.get(i);
                double d = DetMath.length(s.x() + 0.5 - x, s.z() + 0.5 - z);
                if (d < bestD) {
                    bestD = d;
                    best = s;
                }
            }
            return best;
        }
        if (view.hasAlliedFaction()) return null;
        StartSlot best = null;
        double bestD = -1;
        for (StartSlot s : starts) {
            double d = DetMath.length(s.x() + 0.5 - x, s.z() + 0.5 - z);
            if (d > bestD) {
                bestD = d;
                best = s;
            }
        }
        return best;
    }

    /**
     * This base aimed at ({@code x}, {@code z}) in place of the enemy's centre: no enemy building to burn, the front
     * short of the point. A rush goes at the enemy's economy this way (M11 AI-12).
     */
    public Base aimedAt(double x, double z) {
        return new Base(centre, this.x, this.z, null, mirror, x, z, false);
    }

    /** How near the enemy's centre a node is its, not to be gathered or built by (AI-02). */
    static final double ENEMY_HOME = 64;

    /** Whether (x, z) lies within {@value #ENEMY_HOME} blocks of the enemy's centre. */
    public boolean enemyHome(double x, double z) {
        return enemy != null && DetMath.length(x - enemyX(), z - enemyZ()) < ENEMY_HOME;
    }

    public double enemyX() {
        return aimX;
    }

    public double enemyZ() {
        return aimZ;
    }
}
