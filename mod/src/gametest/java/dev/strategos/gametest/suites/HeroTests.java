package dev.strategos.gametest.suites;

import static dev.strategos.gametest.suites.Units.check;
import static dev.strategos.gametest.suites.Units.core;

import dev.strategos.core.content.CorePaths;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.Move;
import dev.strategos.core.protocol.SetStance;
import dev.strategos.core.protocol.SpawnUnits;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.Stance;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.sim.UnitView;
import dev.strategos.core.sim.stats.StatBreakdown;
import dev.strategos.gametest.StrategosTest;
import dev.strategos.mod.server.match.MatchRuntime;
import java.util.Objects;
import net.minecraft.gametest.framework.GameTestHelper;

/**
 * CMB-14 on real bodies (M14 §2.5): a hero's aura buffs a soldier within range on the evaluation tick, leaves a soldier
 * outside range unbuffed, and expires one period after the hero moves out of range.
 */
public final class HeroTests {
    private static final TemplateId HERO_STRATEGOS = new TemplateId("strategos:unit/hero_strategos");
    private static final FactionSlot F0 = new FactionSlot(0);
    private static final PlayerSlot P0 = new PlayerSlot(0);

    private HeroTests() {}

    /**
     * CMB-14.2: spawns {@code hero_strategos} and two infantrymen in {@code arena_flat_48}, one within range 12 and one
     * outside it; verifies the attack bonus applies only to the soldier in range, then walks the hero away past range
     * 12 and checks the bonus expires within one 20-tick period.
     */
    @StrategosTest(arena = "arena_flat_48", timeoutTicks = 600)
    public static void auraInGame(GameTestHelper h) {
        MatchRuntime rt = Units.match(h);
        rt.submit(PlayerSlot.ADMIN, new SpawnUnits(HERO_STRATEGOS, F0, new Vec2d(10.5, 24.5), 1, 0));
        rt.submit(PlayerSlot.ADMIN, new SpawnUnits(TemplateSet.INFANTRY, F0, new Vec2d(14.5, 24.5), 1, 0));
        rt.submit(PlayerSlot.ADMIN, new SpawnUnits(TemplateSet.INFANTRY, F0, new Vec2d(32.5, 24.5), 1, 0));

        var state = new Object() {
            int hero = -1;
            int near = -1;
            int far = -1;
            double baseHack;
            boolean movedAway;
            long movedAtTick = -1;
        };

        h.startSequence()
                .thenWaitUntil(() -> {
                    for (int handle : core(rt).queries().unitHandlesOf(F0)) {
                        UnitView u = core(rt).queries().unit(handle);
                        if (u == null) continue;
                        if (u.template().equals(HERO_STRATEGOS)) {
                            state.hero = handle;
                        } else if (u.x() < 20) {
                            state.near = handle;
                        } else {
                            state.far = handle;
                        }
                    }
                    check(state.hero > 0 && state.near > 0 && state.far > 0, "hero and soldiers not spawned yet");
                })
                .thenExecute(() -> {
                    rt.submit(P0, new SetStance(UnitSet.of(state.hero, state.near, state.far), Stance.PASSIVE));
                    StatBreakdown farStats =
                            Objects.requireNonNull(core(rt).queries().stats(state.far, CorePaths.MELEE_HACK));
                    state.baseHack = farStats.base();
                })
                .thenWaitUntil(() -> {
                    double nearHack = Objects.requireNonNull(core(rt).queries().stats(state.near, CorePaths.MELEE_HACK))
                            .result();
                    double farHack = Objects.requireNonNull(core(rt).queries().stats(state.far, CorePaths.MELEE_HACK))
                            .result();
                    check(
                            Math.abs(nearHack - state.baseHack * 1.15) < 1e-4,
                            "near soldier has not received +15% attack aura yet: " + nearHack);
                    check(
                            Math.abs(farHack - state.baseHack) < 1e-4,
                            "far soldier outside radius received aura unexpectedly: " + farHack);
                })
                .thenExecute(() -> {
                    rt.submit(P0, Move.replace(UnitSet.of(state.hero), new Vec2d(4.5, 4.5)));
                    state.movedAway = true;
                })
                .thenWaitUntil(() -> {
                    UnitView heroView = Units.unit(rt, state.hero);
                    UnitView nearView = Units.unit(rt, state.near);
                    double dist = Math.hypot(heroView.x() - nearView.x(), heroView.z() - nearView.z());
                    check(dist > 13.0, "hero has not walked out of radius 12 yet: " + dist);
                    if (state.movedAtTick < 0) {
                        state.movedAtTick = core(rt).queries().tick();
                    }
                    double nearHack = Objects.requireNonNull(core(rt).queries().stats(state.near, CorePaths.MELEE_HACK))
                            .result();
                    check(
                            Math.abs(nearHack - state.baseHack) < 1e-4,
                            "near soldier still has aura after leaving radius: " + nearHack);
                    long elapsed = core(rt).queries().tick() - state.movedAtTick;
                    if (elapsed > 25) {
                        h.fail("aura did not expire within one 20-tick period after leaving: elapsed " + elapsed);
                    }
                })
                .thenSucceed();
    }
}
