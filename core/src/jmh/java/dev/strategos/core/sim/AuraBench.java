package dev.strategos.core.sim;

import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.Command;
import dev.strategos.core.protocol.SetStance;
import dev.strategos.core.protocol.SpawnUnits;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.shared.MatchId;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.Stance;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.sim.aura.AuraSystem;
import dev.strategos.core.testkit.Seeds;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Level;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;

/**
 * CMB-14 steady-state aura evaluation over 121 targets across multiple spatial grid cells and cheap early-skip when a
 * match uses aura-capable templates with no living emitter ({@code @HotPath}: no allocation once warm).
 */
@Fork(2)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
public class AuraBench {
    private static final TemplateId HERO_STRATEGOS = new TemplateId("strategos:unit/hero_strategos");

    @State(Scope.Thread)
    public static class SteadyState {
        MatchState state;
        AuraSystem system;

        @Setup(Level.Trial)
        public void setUp() {
            MatchCore core = match();
            step(
                    core,
                    PlayerSlot.ADMIN,
                    new SpawnUnits(TemplateSet.INFANTRY, new FactionSlot(0), new Vec2d(24.5, 24.5), 121, 1.0));
            int[] targets = core.queries().unitHandlesOf(new FactionSlot(0));
            if (targets.length != 121) {
                throw new IllegalStateException("expected 121 infantry targets, got " + targets.length);
            }
            step(core, new PlayerSlot(0), new SetStance(UnitSet.of(targets), Stance.PASSIVE));
            step(
                    core,
                    PlayerSlot.ADMIN,
                    new SpawnUnits(HERO_STRATEGOS, new FactionSlot(0), new Vec2d(24.5, 24.5), 1, 0));
            int emitter = -1;
            for (int handle : core.queries().unitHandlesOf(new FactionSlot(0))) {
                UnitView view = core.queries().unit(handle);
                if (view != null && view.template().equals(HERO_STRATEGOS)) {
                    emitter = handle;
                    break;
                }
            }
            if (emitter <= 0) {
                throw new IllegalStateException("hero_strategos emitter missing");
            }
            step(core, new PlayerSlot(0), new SetStance(UnitSet.of(emitter), Stance.PASSIVE));

            state = ((MatchCoreImpl) core).state();
            // Spread the 121 targets across a 3x3 block of 8-block spatial cells while keeping all within radius 12.
            for (int k = 0; k < 121; k++) {
                int idx = Handle.index(targets[k]);
                int col = k % 11;
                int row = k / 11;
                double x = 17.0 + 1.5 * col;
                double z = 17.0 + 1.5 * row;
                state.motion().set(idx, x, 1, z, 0);
            }
            state.motion().set(Handle.index(emitter), 24.5, 1, 24.5, 0);
            state.spatial().rebuild(state);
            state.setTick(Handle.index(emitter));

            system = new AuraSystem();
            system.run(state);
            if (state.play().auras().livingEmitterUnits() != 1) {
                throw new IllegalStateException(
                        "expected 1 living emitter, got " + state.play().auras().livingEmitterUnits());
            }
            // the 121 soldiers and the hero itself, an Infantry unit its own aura covers
            if (state.play().auras().targetsOf(emitter, "battle_cry").size() != 122) {
                throw new IllegalStateException("expected 122 covered targets, got "
                        + state.play().auras().targetsOf(emitter, "battle_cry").size());
            }
            if (!state.spatial().gridMatches(state.motion())) {
                throw new IllegalStateException("spatial grid out of sync after steady-state warm-up");
            }
        }
    }

    @State(Scope.Thread)
    public static class NoLiveEmitters {
        MatchState state;
        AuraSystem system;

        @Setup(Level.Trial)
        public void setUp() {
            MatchCore core = match();
            step(
                    core,
                    PlayerSlot.ADMIN,
                    new SpawnUnits(TemplateSet.INFANTRY, new FactionSlot(0), new Vec2d(24.5, 24.5), 300, 6));
            step(
                    core,
                    PlayerSlot.ADMIN,
                    new SpawnUnits(TemplateSet.INFANTRY, new FactionSlot(1), new Vec2d(64.5, 64.5), 300, 6));
            state = ((MatchCoreImpl) core).state();
            system = new AuraSystem();
            if (!state.templates().hasAuras()) {
                throw new IllegalStateException("builtin template set must declare auras");
            }
            if (state.entities().aliveCount() != 600) {
                throw new IllegalStateException(
                        "expected 600 living units, got " + state.entities().aliveCount());
            }
            if (state.play().auras().livingEmitterUnits() != 0) {
                throw new IllegalStateException("expected 0 living emitters, got "
                        + state.play().auras().livingEmitterUnits());
            }
        }
    }

    @Benchmark
    public int steadyState121(SteadyState fixture) {
        fixture.system.run(fixture.state);
        return fixture.state.play().auras().emitterEntryCount();
    }

    @Benchmark
    public int noLiveEmitters(NoLiveEmitters fixture) {
        fixture.system.run(fixture.state);
        return fixture.state.play().auras().livingEmitterUnits();
    }

    private static MatchCore match() {
        return MatchCore.create(
                new MatchConfig(
                        new MatchId(1),
                        Seeds.first("canary"),
                        new MatchBounds(96, 96, 0, 32, 1),
                        2,
                        MatchRules.DEFAULTS),
                TemplateSet.builtin(),
                CorePorts.of(System::nanoTime));
    }

    private static void step(MatchCore core, PlayerSlot issuer, Command command) {
        long tick = core.queries().tick() + 1;
        core.step(new TickInputs(tick, List.of(new CommandEnvelope(issuer, (int) tick * 1000, tick - 1, command))));
    }
}
