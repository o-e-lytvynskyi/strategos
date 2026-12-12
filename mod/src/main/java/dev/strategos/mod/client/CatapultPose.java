package dev.strategos.mod.client;

/**
 * The arm of a catapult (CMB-15) as a number, no Minecraft types: an angle about the pivot's X axis, positive lowering
 * the throwing end (the bucket, at the front). Folded, the bucket rests over the frame's front beam; unpacked, the arm
 * stands up. A shot kicks it once, the strike animation's fraction through a swing. Pure, so L1 pins it.
 */
final class CatapultPose {
    /** The arm folded for the march: the bucket just above the front beam. */
    static final float FOLDED = 0.45F;

    /** The arm raised, unpacked and ready. */
    static final float RAISED = -0.8F;

    /** How far a shot pulls the arm back down at the middle of its swing. */
    static final float KICK = 0.5F;

    private CatapultPose() {}

    /**
     * The arm's angle at {@code deploy} (0 folded to 1 raised, eased by the entity) and {@code swing} (the strike
     * animation's fraction, 0 when none); a folded arm never kicks, since a packed catapult cannot fire.
     */
    static float arm(float deploy, float swing) {
        float d = Math.max(0F, Math.min(1F, deploy));
        float angle = FOLDED + (RAISED - FOLDED) * d;
        if (swing > 0F && d >= 1F) {
            angle += KICK * (float) Math.sin(swing * Math.PI);
        }
        return angle;
    }
}
