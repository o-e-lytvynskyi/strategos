package dev.strategos.mod.server.fog;

import dev.strategos.core.sim.replicate.FogAudience;
import dev.strategos.core.sim.vision.VisibilityIndex;
import java.util.UUID;
import java.util.function.ToIntFunction;
import org.jspecify.annotations.Nullable;

/**
 * The fog gate (NET-01, ADR-0016, FOW-07): whether vanilla's tracking may pair a player with a match's unit body, asked
 * through {@code UnitEntity#broadcastToPlayer} (Entity.java:3021). A member of another match never sees the body; a
 * member of the same match still needs a valid perspective and sight. Any failure hides the body: the gate fails closed.
 */
public final class FogGate {
    private FogGate() {}

    /** Over match ids, 0 for a player in no match (spec §1.6 row 8). */
    public static boolean decide(int bodyMatch, int viewerMatch) {
        return bodyMatch > 0 && viewerMatch == bodyMatch;
    }

    /** {@code matchOf} finds the match a player sits in, 0 for none; if it throws, the body stays hidden. */
    public static boolean canSee(int bodyMatch, UUID viewer, ToIntFunction<UUID> matchOf) {
        try {
            return decide(bodyMatch, matchOf.applyAsInt(viewer));
        } catch (RuntimeException e) {
            return false;
        }
    }

    /**
     * The viewer can see its own faction. Omniscient observers see every faction, and other viewers see enemies
     * while the viewing faction's visibility index includes them.
     */
    public static boolean canSee(
            int bodyMatch,
            int bodyHandle,
            int bodyFaction,
            int viewerMatch,
            int viewerFaction,
            int factions,
            boolean omniscient,
            @Nullable VisibilityIndex viewerVisibility) {
        return canSee(
                bodyMatch,
                bodyHandle,
                bodyFaction,
                viewerMatch,
                viewerFaction,
                factions,
                omniscient,
                false,
                viewerVisibility);
    }

    /**
     * With fog: own faction true; an omniscient observer true; a revealed map exposes bodies to seated match
     * participants; otherwise an enemy only while the viewer faction's visibility holds it. Routed through
     * {@link FogAudience}.
     */
    public static boolean canSee(
            int bodyMatch,
            int bodyHandle,
            int bodyFaction,
            int viewerMatch,
            int viewerFaction,
            int factions,
            boolean omniscient,
            boolean revealMap,
            @Nullable VisibilityIndex viewerVisibility) {
        boolean member = decide(bodyMatch, viewerMatch);
        boolean validFaction = viewerFaction >= 0 && viewerFaction < factions;
        boolean own = validFaction && viewerFaction == bodyFaction;
        boolean sourceVisible =
                validFaction && (revealMap || (viewerVisibility != null && viewerVisibility.isVisible(bodyHandle)));
        return FogAudience.allows(
                FogAudience.Channel.BODY.name(),
                new FogAudience.Evidence(member, omniscient, own, false, sourceVisible, false, false));
    }
}
