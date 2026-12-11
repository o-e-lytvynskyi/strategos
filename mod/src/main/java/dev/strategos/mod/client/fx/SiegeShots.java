package dev.strategos.mod.client.fx;

import dev.strategos.core.protocol.Fx;
import dev.strategos.core.protocol.MatchJoin;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.util.RandomSource;

/**
 * What a catapult's shot shows on a client (CMB-15), from the {@code fx} events: a {@code SHOT_LAUNCH} carries the
 * shot's splash radius, so a shot with one is drawn as a boulder and its impact raises dust at the landing cell,
 * forced since the RTS camera is far past vanilla's particle range.
 * No explosion, no damage and no block is touched: the core's splash is the only thing that hurts.
 */
public final class SiegeShots {
    private SiegeShots() {}

    /** A boulder landed at the {@code to} end of {@code impact} with splash {@code radius} blocks: dust and a flash. */
    public static void landed(ClientLevel level, MatchJoin join, Fx.Event impact, int radius) {
        double x = join.originX() + impact.toX8() / 8.0;
        double y = join.originY() + impact.toY8() / 8.0;
        double z = join.originZ() + impact.toZ8() / 8.0;
        RandomSource rng = level.getRandom();
        level.addParticle(ParticleTypes.EXPLOSION, true, x, y + 0.3, z, 0, 0, 0);
        int puffs = 8 + 6 * Math.min(radius, 8); // a wide splash spreads the same puffs thinner
        for (int k = 0; k < puffs; k++) {
            double angle = rng.nextDouble() * Math.TAU;
            double reach = Math.sqrt(rng.nextDouble()) * radius; // an even spread over the splash's disc
            level.addParticle(
                    ParticleTypes.POOF,
                    true,
                    x + Math.cos(angle) * reach,
                    y + 0.2,
                    z + Math.sin(angle) * reach,
                    Math.cos(angle) * 0.05,
                    0.04 + rng.nextDouble() * 0.05,
                    Math.sin(angle) * 0.05);
        }
    }
}
