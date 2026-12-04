package dev.strategos.core.sim.replicate;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.protocol.UnitHud;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.sim.ExternalDamage;
import dev.strategos.core.testkit.SimHarness;
import dev.strategos.core.testkit.VoxelFixtures;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;

/** FOW-05: HudMemory hides unseen enemy HP and revokes cached HP when a unit leaves sight. */
class HudMemoryFogTest {
    private static final FactionSlot VIEWER = new FactionSlot(0);
    private static final FactionSlot ENEMY = new FactionSlot(1);

    @Test
    void hiddenUnitProducesNoUpdateAndCacheRevokesOnHide() {
        var h = SimHarness.builder().size(64, 64).yBand(0, 31, 1).build();
        h.publishAll(VoxelFixtures.flat(64, 64, 32, 1));
        int enemy = h.spawn(ENEMY, new Vec2d(32.5, 32.5), 1, 0)[0];
        h.schedule(
                h.tick() + 1, new ExternalDamage(enemy, ExternalDamage.Kind.HACK, 10, ExternalDamage.SourceKind.NONE));
        h.step();

        var seen = new AtomicBoolean(false);
        Visibility rule = (viewer, unit) -> seen.get();
        var hud = new HudMemory();

        // Hidden: damaged enemy must not emit a HUD entry.
        assertThat(hud.changes(h.core().queries(), 1, VIEWER, rule).units()).isEmpty();

        // Visible: damaged enemy emits its current HP fraction.
        seen.set(true);
        UnitHud first = hud.changes(h.core().queries(), 1, VIEWER, rule);
        assertThat(first.units()).hasSize(1);
        assertThat(first.units().getFirst().index()).isEqualTo(Handle.index(enemy));
        assertThat(first.units().getFirst().health()).isLessThan(UnitHud.WHOLE);

        // Unchanged while still visible: no duplicate entry.
        assertThat(hud.changes(h.core().queries(), 1, VIEWER, rule).units()).isEmpty();

        // Leaves sight: cached HP is revoked (nothing emitted while hidden).
        seen.set(false);
        assertThat(hud.changes(h.core().queries(), 1, VIEWER, rule).units()).isEmpty();

        // Re-enters sight at the same hurt HP: fresh update is emitted because cache was revoked on hide.
        seen.set(true);
        UnitHud resighted = hud.changes(h.core().queries(), 1, VIEWER, rule);
        assertThat(resighted.units()).hasSize(1);
        assertThat(resighted.units().getFirst().index()).isEqualTo(Handle.index(enemy));
        assertThat(resighted.units().getFirst().health())
                .isEqualTo(first.units().getFirst().health());
    }
}
