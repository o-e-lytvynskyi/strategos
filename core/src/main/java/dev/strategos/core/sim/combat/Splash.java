package dev.strategos.core.sim.combat;

import dev.strategos.core.content.Blueprint;
import dev.strategos.core.content.Footprint;
import dev.strategos.core.shared.DetMath;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.sim.MatchState;
import dev.strategos.core.sim.build.BuildingStore;
import dev.strategos.core.sim.spatial.UnitFilter;
import java.util.Arrays;
import java.util.Objects;
import java.util.function.IntConsumer;
import org.jspecify.annotations.Nullable;

/**
 * Splash damage at a ranged shot's impact point (CMB-15): units within {@code r} and buildings with a footprint cell
 * within {@code r}, ordered by handle, take {@code damage * falloff(d) / 1000} with linear integer falloff in
 * thousandths of a block.
 */
public final class Splash {
    private static final int FULL_SCALE = 1_000;

    private final IntConsumer unitCandidate = this::onUnit;
    private @Nullable MatchState queryState;
    private int queryPrimary;
    private int queryRadius;
    private boolean queryFriendlyFire;
    private int queryAttackerFaction;
    private double queryX;
    private double queryZ;
    private long[] victims = new long[16];
    private int victimCount;

    /** Linear falloff in thousandths (0..1000), using integer math in fixed-point thousandths of a block. */
    public static int falloff(int distanceMilli, int radiusMilli) {
        if (radiusMilli <= 0 || distanceMilli >= radiusMilli) {
            return 0;
        }
        if (distanceMilli <= 0) {
            return FULL_SCALE;
        }
        return (int) (FULL_SCALE - ((long) FULL_SCALE * distanceMilli) / radiusMilli);
    }

    /**
     * Applies splash damage from {@code shot} at its landing point, skipping {@code primaryTarget} so a direct-hit
     * victim is never struck twice.
     */
    public static void apply(MatchState state, ShotStore.Shot shot, int primaryTarget) {
        new Splash().applySplash(state, shot, primaryTarget);
    }

    void applySplash(MatchState state, ShotStore.Shot shot, int primaryTarget) {
        int r = shot.splashRadius();
        if (r <= 0) {
            return;
        }
        Damage base = shot.damage();
        boolean friendlyFire = shot.splashFriendlyFire();
        int attackerFaction = attackerFaction(state, base);
        double ix = shot.landingX();
        double iz = shot.landingZ();
        double rBlocks = r / 1_000.0;

        queryState = state;
        queryPrimary = primaryTarget;
        queryRadius = r;
        queryFriendlyFire = friendlyFire;
        queryAttackerFaction = attackerFaction;
        queryX = ix;
        queryZ = iz;
        victimCount = 0;

        try {
            state.spatial().forEachInRadiusAnyOrder(ix, iz, rBlocks, UnitFilter.ANY, unitCandidate);
        } finally {
            queryState = null;
        }

        BuildingStore buildings = state.buildings();
        if (!buildings.empty()) {
            int cap = buildings.capacity();
            for (int k = 0; k < cap; k++) {
                int handle = buildings.handleAt(k);
                if (handle == Handle.NONE || handle == primaryTarget) {
                    continue;
                }
                if (!friendlyFire && isFriendly(state, attackerFaction, buildings.faction(handle))) {
                    continue;
                }
                Footprint at = state.footprintOf(handle);
                if (ix < at.anchorX() - rBlocks - 1
                        || ix > at.anchorX() + at.spanX() + rBlocks + 1
                        || iz < at.anchorZ() - rBlocks - 1
                        || iz > at.anchorZ() + at.spanZ() + rBlocks + 1) {
                    continue;
                }
                Blueprint blueprint = state.blueprintOf(handle);
                int[] columns = at.columns(blueprint);
                double minDist = Double.POSITIVE_INFINITY;
                for (int cell : columns) {
                    int cx = cell >>> 16;
                    int cz = cell & 0xFFFF;
                    double dist = DetMath.length((cx + 0.5) - ix, (cz + 0.5) - iz);
                    if (dist < minDist) {
                        minDist = dist;
                    }
                }
                if (!Double.isFinite(minDist)) {
                    continue;
                }
                long d = Math.round(minDist * 1_000.0);
                if (d >= r) {
                    continue;
                }
                int f = falloff((int) Math.max(0L, d), r);
                if (f > 0) {
                    addVictim(handle, f);
                }
            }
        }

        if (victimCount == 0) {
            return;
        }
        Arrays.sort(victims, 0, victimCount);
        for (int k = 0; k < victimCount; k++) {
            int handle = (int) (victims[k] >>> 32);
            int f = (int) victims[k];
            Damage packet = scaledDamage(base, handle, f);
            if (packet != null) {
                state.queueDamage(packet);
            }
        }
    }

    private void onUnit(int index) {
        MatchState state = Objects.requireNonNull(queryState);
        if (!state.entities().aliveAt(index) || state.garrisoned(index)) {
            return;
        }
        int handle = state.entities().handleAt(index);
        if (handle == queryPrimary) {
            return;
        }
        if (!queryFriendlyFire
                && isFriendly(state, queryAttackerFaction, state.identity().faction(index))) {
            return;
        }
        double dist =
                DetMath.length(state.motion().x(index) - queryX, state.motion().z(index) - queryZ);
        if (!Double.isFinite(dist)) {
            return;
        }
        long d = Math.round(dist * 1_000.0);
        if (d >= queryRadius) {
            return;
        }
        int f = falloff((int) Math.max(0L, d), queryRadius);
        if (f > 0) {
            addVictim(handle, f);
        }
    }

    private void addVictim(int handle, int falloff) {
        if (victimCount == victims.length) {
            victims = Arrays.copyOf(victims, victims.length * 2);
        }
        victims[victimCount++] = ((long) handle << 32) | (falloff & 0xFFFFFFFFL);
    }

    private static int attackerFaction(MatchState state, Damage base) {
        if (base.sourceFaction() != Damage.UNATTRIBUTED) {
            return base.sourceFaction();
        }
        int attacker = base.attacker();
        if (attacker == Handle.NONE) {
            return Damage.UNATTRIBUTED;
        }
        if (BuildingStore.isBuilding(attacker)) {
            return state.buildings().alive(attacker) ? state.buildings().faction(attacker) : Damage.UNATTRIBUTED;
        }
        return state.entities().isAlive(attacker)
                ? state.identity().faction(Handle.index(attacker))
                : Damage.UNATTRIBUTED;
    }

    private static boolean isFriendly(MatchState state, int attackerFaction, int targetFaction) {
        if (attackerFaction == Damage.UNATTRIBUTED) {
            return false;
        }
        return attackerFaction == targetFaction
                || state.diplomacy().alliedFactions(attackerFaction, targetFaction)
                || state.diplomacy().neutral(attackerFaction, targetFaction); // never fired on without war
    }

    private static @Nullable Damage scaledDamage(Damage d, int target, int falloff) {
        if (falloff == FULL_SCALE) {
            return new Damage(
                    target,
                    d.attacker(),
                    d.hack(),
                    d.pierce(),
                    d.crush(),
                    d.fire(),
                    d.bonuses(),
                    d.lethal(),
                    d.sourceFaction(),
                    d.siege());
        }
        float hack = scale(d.hack(), falloff);
        float pierce = scale(d.pierce(), falloff);
        float crush = scale(d.crush(), falloff);
        float fire = scale(d.fire(), falloff);
        if (hack == 0f && pierce == 0f && crush == 0f && fire == 0f) {
            return null;
        }
        return new Damage(
                target, d.attacker(), hack, pierce, crush, fire, d.bonuses(), false, d.sourceFaction(), d.siege());
    }

    private static float scale(float amount, int falloff) {
        return amount == 0f ? 0f : (float) ((double) amount * falloff / FULL_SCALE);
    }
}
