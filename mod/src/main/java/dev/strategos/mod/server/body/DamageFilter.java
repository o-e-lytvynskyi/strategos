package dev.strategos.mod.server.body;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import org.jspecify.annotations.Nullable;

/**
 * Whose damage a unit's body takes (MATCH-09, M13 §2.8): a match's own units and the world's damage with no causing
 * entity (a command, a fall out of the world, a dispenser) count; a player counts only as a member of the unit's
 * match; any other entity, a vanilla mob or a unit of nobody's match, does not. The causing entity is the source's
 * {@code getEntity()}, so a projectile or an explosion counts as whoever fired or lit it.
 */
public final class DamageFilter {
    private DamageFilter() {}

    /** What the cause of a blow is, as far as the rule cares. */
    public enum Cause {
        NONE,
        UNIT,
        PLAYER,
        OTHER
    }

    public static Cause causeOf(@Nullable Entity by, boolean isUnit) {
        if (by == null) {
            return Cause.NONE;
        }
        if (isUnit) {
            return Cause.UNIT;
        }
        return by instanceof Player ? Cause.PLAYER : Cause.OTHER;
    }

    /** Whether the body takes the blow: {@code member} says whether a {@link Cause#PLAYER} sits in the unit's match. */
    public static boolean accepts(Cause cause, boolean member) {
        return switch (cause) {
            case NONE, UNIT -> true;
            case PLAYER -> member;
            case OTHER -> false;
        };
    }
}
