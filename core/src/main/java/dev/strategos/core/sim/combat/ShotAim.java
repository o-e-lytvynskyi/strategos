package dev.strategos.core.sim.combat;

import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.shared.DetMath;
import dev.strategos.core.shared.Rng;
import dev.strategos.core.sim.Streams;

/** Analytic horizontal lead and isotropic Gaussian spread, frozen at release (CMB-04). */
public final class ShotAim {
    private ShotAim() {}

    @CoreApi
    public record Aim(long flightTicks, long landTick, double landingX, double landingY, double landingZ) {}

    public static Aim aim(long seed, long tick, long id, ShotStore.Launch launch) {
        return aimAt(
                seed,
                tick,
                id,
                launch.fromX(),
                launch.fromZ(),
                launch.targetX(),
                launch.targetY(),
                launch.targetZ(),
                launch.targetVx(),
                launch.targetVz(),
                launch.speed(),
                launch.spread(),
                launch.damage().attacker());
    }

    /** Aims at the centre of ground cell ({@code cellX}, {@code cellY}, {@code cellZ}) with no lead (CMB-15). */
    public static Aim aimCell(
            long seed,
            long tick,
            long id,
            double fromX,
            double fromZ,
            int cellX,
            int cellY,
            int cellZ,
            double speed,
            double spread,
            int attacker) {
        if (!Double.isFinite(fromX)
                || !Double.isFinite(fromZ)
                || !Double.isFinite(speed)
                || !(speed > 0)
                || !Double.isFinite(spread)
                || spread < 0) {
            throw new IllegalArgumentException("invalid ground-cell shot aim arguments");
        }
        return aimAt(seed, tick, id, fromX, fromZ, cellX + 0.5, cellY, cellZ + 0.5, 0, 0, speed, spread, attacker);
    }

    private static Aim aimAt(
            long seed,
            long tick,
            long id,
            double fromX,
            double fromZ,
            double targetX,
            double targetY,
            double targetZ,
            double targetVx,
            double targetVz,
            double speed,
            double spread,
            int attacker) {
        if (tick < 0 || id <= 0 || id > (Long.MAX_VALUE - 1) / 2) {
            throw new IllegalArgumentException("invalid shot tick or random counter");
        }
        double d = DetMath.length(targetX - fromX, targetZ - fromZ);
        double flight = Math.ceil(d / speed);
        if (!Double.isFinite(flight) || flight >= 0x1.0p63) {
            throw new IllegalArgumentException("shot flight exceeds the tick range");
        }
        long ticks = (long) flight;
        long landTick;
        try {
            landTick = Math.addExact(tick, ticks);
        } catch (ArithmeticException overflow) {
            throw new IllegalArgumentException("shot landing tick overflow", overflow);
        }
        double x = targetX + targetVx * ticks;
        double z = targetZ + targetVz * ticks;
        if (spread != 0 && d != 0) {
            double sigma = spread * d / 100;
            double u1 = 1 - Rng.unit(seed, Streams.SHOT, tick, attacker, 2 * id);
            double u2 = Rng.unit(seed, Streams.SHOT, tick, attacker, 2 * id + 1);
            double radius = sigma * DetMath.sqrt(-2 * DetMath.log(u1));
            double angle = 2 * Math.PI * u2;
            x += radius * DetMath.cos(angle);
            z += radius * DetMath.sin(angle);
        }
        if (!Double.isFinite(x) || !Double.isFinite(z)) {
            throw new IllegalArgumentException("nonfinite shot landing point");
        }
        return new Aim(ticks, landTick, x, targetY, z);
    }
}
