package dev.strategos.mod.server.match;

import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.port.JobExecutor;
import dev.strategos.core.shared.MatchId;
import dev.strategos.core.sim.CorePorts;
import dev.strategos.core.sim.MatchConfig;
import dev.strategos.core.sim.MatchCore;
import dev.strategos.core.sim.MatchLifecycle;
import dev.strategos.core.sim.MatchRules;
import dev.strategos.core.sim.econ.EconomyRules;
import dev.strategos.core.sim.territory.TerritoryRules;
import dev.strategos.core.sim.victory.VictoryRules;
import dev.strategos.mod.StrategosConfig;
import dev.strategos.mod.StrategosSettings;
import dev.strategos.mod.server.body.SpawnBudget;
import dev.strategos.mod.server.persist.MatchData;
import dev.strategos.mod.server.persist.RegistryData;
import dev.strategos.mod.server.persist.ReplayFiles;
import dev.strategos.mod.server.world.BlockWriter;
import java.nio.file.Path;
import org.jspecify.annotations.Nullable;

/** The registry's server-thread state without Minecraft world access. */
public final class OfflineMatchFixture {
    private OfflineMatchFixture() {}

    @SuppressWarnings("NullAway") // These tests supply world effects separately and never call server().
    public static MatchRegistry registry(Path path) {
        return new MatchRegistry(
                null,
                new StrategosSettings(
                        false,
                        StrategosSettings.SPAWNS_PER_TICK,
                        path.resolve("strategos").resolve("faults"),
                        false,
                        64,
                        8_192,
                        StrategosConfig.Journal.MEMORY,
                        -1,
                        10,
                        false,
                        ReconnectSettings.DEFAULTS),
                new SpawnBudget(),
                new BlockWriter(16, 16),
                () -> {
                    throw new AssertionError("no block classes in the offline fixture");
                },
                () -> {
                    throw new AssertionError("no materials in the offline fixture");
                },
                JobExecutor.inline(),
                new ReplayFiles(),
                TemplateSet::builtin,
                () -> EconomyRules.DEFAULTS,
                () -> VictoryRules.DEFAULTS,
                () -> TerritoryRules.DEFAULTS);
    }

    static MatchRuntime runtime(MatchRegistry registry, MatchSpace space, @Nullable RegistryData saved) {
        var id = new MatchId(1);
        var config = new MatchConfig(id, 1, space.toBounds(space.minY() + 1), 2, MatchRules.DEFAULTS);
        var core = MatchCore.create(config, TemplateSet.builtin(), CorePorts.of(() -> 0L));
        long reclaim = registry.settings().reconnect().timeoutNanos();
        MatchData data = saved == null ? null : MatchData.live(id, core::snapshot, saved::epoch, reclaim);
        return new MatchRuntime(
                id,
                space,
                MatchSource.GENERATED,
                FaultPolicy.CONTAIN,
                saved != null,
                core,
                data,
                registry.spawnBudget(),
                null,
                null,
                true,
                reclaim);
    }

    public static MatchRuntime registerCreated(MatchRegistry registry, MatchSpace space) {
        MatchRuntime rt = runtime(registry, space, null);
        rt.onLifecycleChange(() -> registry.lifecycleChanged(rt));
        registry.register(rt);
        return rt;
    }

    public static void activate(MatchRuntime rt) {
        rt.transition(MatchLifecycle.PREPARING);
        rt.transition(MatchLifecycle.READY);
        rt.transition(MatchLifecycle.RUNNING);
    }
}
