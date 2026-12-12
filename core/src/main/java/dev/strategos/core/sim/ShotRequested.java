package dev.strategos.core.sim;

import dev.strategos.core.shared.Handle;
import dev.strategos.core.sim.combat.Damage;
import java.util.Objects;

/**
 * UNIT_AI's firing intent; COMBAT freezes the trajectory after MOVEMENT. Handles include their generations;
 * {@code ground} targets a match-local cell with {@code target == Handle.NONE}.
 */
public record ShotRequested(
        int shooter,
        int target,
        Damage damage,
        double range,
        double speed,
        double spread,
        boolean ground,
        int cellX,
        int cellY,
        int cellZ)
        implements BusMessage {
    public ShotRequested {
        Objects.requireNonNull(damage);
        if (ground) {
            if (target != Handle.NONE || damage.attacker() != shooter || damage.target() != Handle.NONE) {
                throw new IllegalArgumentException("ground shot intent handles differ from its packet");
            }
        } else if (damage.attacker() != shooter || damage.target() != target) {
            throw new IllegalArgumentException("shot intent handles differ from its packet");
        }
        if (!Double.isFinite(range)
                || !(range > 0)
                || !Double.isFinite(speed)
                || !(speed > 0)
                || !Double.isFinite(spread)
                || spread < 0) {
            throw new IllegalArgumentException("invalid shot intent range, speed or spread");
        }
    }

    public ShotRequested(int shooter, int target, Damage damage, double range, double speed, double spread) {
        this(shooter, target, damage, range, speed, spread, false, 0, 0, 0);
    }

    /** A firing intent aimed at match-local cell ({@code cellX}, {@code cellY}, {@code cellZ}). */
    public static ShotRequested ground(
            int shooter, int cellX, int cellY, int cellZ, Damage damage, double range, double speed, double spread) {
        return new ShotRequested(shooter, Handle.NONE, damage, range, speed, spread, true, cellX, cellY, cellZ);
    }
}
