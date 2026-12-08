package dev.strategos.core.sim.combat;

import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.Handle;
import java.util.List;

/**
 * One damage packet for the COMBAT phase (CMB-01): hack, pierce, crush and fire (CMB-03) amounts from {@code attacker} ({@link
 * Handle#NONE} for a vanilla source) to {@code target}, the attacker's bonus multipliers against classes, or lethal,
 * which takes all that is left. Packets of a tick apply in the order they were queued.
 */
@CoreApi
public record Damage(
        int target,
        int attacker,
        float hack,
        float pierce,
        float crush,
        float fire,
        List<Bonus> bonuses,
        boolean lethal,
        int sourceFaction,
        boolean siege) {
    public static final int UNATTRIBUTED = -1;

    /** A packet whose source is not known to be a {@code Siege} unit: the legacy shape, saved and hashed as before. */
    public Damage(
            int target,
            int attacker,
            float hack,
            float pierce,
            float crush,
            float fire,
            List<Bonus> bonuses,
            boolean lethal,
            int sourceFaction) {
        this(target, attacker, hack, pierce, crush, fire, bonuses, lethal, sourceFaction, false);
    }

    /** Compatibility/world or trusted structural damage; hostile producers capture the actual source owner. */
    public Damage(
            int target,
            int attacker,
            float hack,
            float pierce,
            float crush,
            float fire,
            List<Bonus> bonuses,
            boolean lethal) {
        this(target, attacker, hack, pierce, crush, fire, bonuses, lethal, UNATTRIBUTED);
    }
    /** {@code multiplier} on the whole packet when the target has class {@code token}. */
    @CoreApi
    public record Bonus(String token, float multiplier) {
        public Bonus {
            if (!(multiplier >= 0) || Float.isInfinite(multiplier)) {
                throw new IllegalArgumentException("bonus " + multiplier + " against " + token + " is not finite");
            }
        }
    }

    public Damage {
        if (sourceFaction < UNATTRIBUTED || sourceFaction > FactionSlot.MAX + 1) {
            throw new IllegalArgumentException("source faction outside the supported range");
        }
        for (float a : new float[] {hack, pierce, crush, fire}) {
            if (!(a >= 0) || Float.isInfinite(a)) {
                throw new IllegalArgumentException("damage " + a + " is not a finite amount");
            }
        }
        bonuses = List.copyOf(bonuses);
    }

    public Damage withSourceFaction(int faction) {
        return faction == sourceFaction
                ? this
                : new Damage(target, attacker, hack, pierce, crush, fire, bonuses, lethal, faction, siege);
    }

    /**
     * The packet with its frozen siege bit (BLD-14): set at a shot's release when the shooter is a {@code Siege} unit,
     * so a boulder from a catapult that died in flight still deals its full crush to a fortification.
     */
    public Damage withSiege(boolean value) {
        return value == siege
                ? this
                : new Damage(target, attacker, hack, pierce, crush, fire, bonuses, lethal, sourceFaction, value);
    }

    /** A packet of one type, with no bonuses. */
    public static Damage of(int target, int attacker, DamageType type, float amount) {
        return new Damage(
                target,
                attacker,
                type == DamageType.HACK ? amount : 0,
                type == DamageType.PIERCE ? amount : 0,
                type == DamageType.CRUSH ? amount : 0,
                type == DamageType.FIRE ? amount : 0,
                List.of(),
                false);
    }

    /** What is left of the target, whatever its resistances. */
    public static Damage lethal(int target, int attacker) {
        return new Damage(target, attacker, 0, 0, 0, 0, List.of(), true);
    }

    public float amount(DamageType type) {
        return switch (type) {
            case HACK -> hack;
            case PIERCE -> pierce;
            case CRUSH -> crush;
            case FIRE -> fire;
        };
    }
}
