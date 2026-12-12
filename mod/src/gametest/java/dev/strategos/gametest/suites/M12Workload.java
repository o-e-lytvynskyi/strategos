package dev.strategos.gametest.suites;

import static dev.strategos.gametest.suites.Units.check;
import static dev.strategos.gametest.suites.Units.core;

import dev.strategos.core.content.MapManifest;
import dev.strategos.core.port.MetricsSink;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.Victory;
import dev.strategos.core.sim.MatchLifecycle;
import dev.strategos.core.sim.PageRef;
import dev.strategos.core.sim.PlayRules;
import dev.strategos.core.sim.map.MapGenerationRequest;
import dev.strategos.core.sim.map.MapGenerationRequest.Script;
import dev.strategos.core.sim.nav.VoxelSlice;
import dev.strategos.core.testkit.GeneratedMultiplayerScene;
import dev.strategos.gametest.TickPacer;
import dev.strategos.gametest.net.MockViewer;
import dev.strategos.mod.StrategosServer;
import dev.strategos.mod.server.content.GeneratedMapPackage;
import dev.strategos.mod.server.content.MapPackage;
import dev.strategos.mod.server.match.MapImporter;
import dev.strategos.mod.server.match.MatchOptions;
import dev.strategos.mod.server.match.MatchRuntime;
import dev.strategos.mod.server.match.MatchSource;
import dev.strategos.mod.server.match.MatchSpace;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import org.jspecify.annotations.Nullable;

/** Real imported package shared by PERF-12's measured scenes. */
final class M12Workload {
    static final long SEED = 17L;
    static final int SIZE = 512;

    record Arena(MatchRuntime runtime, MapManifest manifest) {}

    record BaselineReceipt(long[] serverTicks, long[] betweenTicks, int chunks, int viewers) {}

    private record Terrain(MapPackage map, MatchSpace space) {}

    private static @Nullable Baseline baseline;

    private M12Workload() {}

    static Arena create(GameTestHelper h, int lane, boolean revealed) {
        return create(h.getLevel(), prepare(h, lane), revealed);
    }

    private static Terrain prepare(GameTestHelper h, int lane) {
        var server = StrategosServer.get();
        int factions = GeneratedMultiplayerScene.FACTIONS;
        var map = GeneratedMapPackage.prepare(
                        new MapGenerationRequest(Script.MAINLAND, SIZE, SEED, factions),
                        server.templates().set(),
                        server.blockClasses(),
                        server.materials(),
                        server.economy())
                .build();
        var manifest = map.manifest();
        BlockPos origin = h.absolutePos(BlockPos.ZERO).offset(lane * 2_048, 0, 0);
        MatchSpace space = new MatchSpace(
                h.getLevel().dimension(), origin, SIZE, SIZE, origin.getY(), origin.getY() + manifest.height() - 1);
        return new Terrain(map, space);
    }

    private static Arena create(ServerLevel level, Terrain terrain, boolean revealed) {
        var manifest = terrain.map().manifest();
        var space = terrain.space();
        var options = new MatchOptions(
                SEED,
                GeneratedMultiplayerScene.FACTIONS,
                true,
                MatchSource.GAMETEST,
                null,
                MetricsSink.none(),
                space.minY() + manifest.startSlots().getFirst().y(),
                Objects.requireNonNull(ResourceLocation.tryParse(manifest.id())),
                new PlayRules(Victory.NONE, revealed, false, false));
        return new Arena(StrategosServer.get().matches().create(level, space, options, terrain.map()), manifest);
    }

    static Baseline startBaseline(GameTestHelper h, int lane) {
        check(baseline == null, "a PERF-12 baseline is already active");
        Baseline control = new Baseline(h.getLevel(), prepare(h, lane), lane);
        baseline = control;
        control.startImport();
        return control;
    }

    static void releaseBaselineChunks(ServerLevel level) {
        Baseline control = baseline;
        if (control != null && control.level == level) control.releaseChunks();
    }

    /** Same generated terrain and four vanilla viewers as the measured scenario, before a match exists. */
    static final class Baseline {
        // Match ArenaTickets' two-chunk border, including the neighbours required by entity ticking.
        private static final int BORDER = 2;

        private final ServerLevel level;
        private final Terrain terrain;
        private final int lane;
        private final List<ChunkPos> forced = new ArrayList<>();
        private final List<MockViewer> viewers = new ArrayList<>();
        private final long[] serverTicks = new long[CrowdSoak.BASELINE];
        private final long[] betweenTicks = new long[CrowdSoak.BASELINE];
        private @Nullable MapImporter importer;
        private int settledTicks;
        private int samples;
        private int chunks;

        Baseline(ServerLevel level, Terrain terrain, int lane) {
            this.level = level;
            this.terrain = terrain;
            this.lane = lane;
        }

        private void startImport() {
            ChunkPos min = terrain.space().minChunk();
            ChunkPos max = terrain.space().maxChunk();
            for (int x = min.x - BORDER; x <= max.x + BORDER; x++) {
                for (int z = min.z - BORDER; z <= max.z + BORDER; z++) {
                    if (level.setChunkForced(x, z, true)) forced.add(new ChunkPos(x, z));
                    chunks++;
                }
            }
            var server = StrategosServer.get();
            importer = server.mapImports()
                    .start(new MapImporter(level, terrain.map(), terrain.space().origin(), 0, server.writer()));
        }

        boolean tick() {
            var server = StrategosServer.get();
            check(server.matches().all().isEmpty(), "PERF-12 no-match baseline has a registered match");
            MapImporter imported = Objects.requireNonNull(importer);
            String hash = imported.hash();
            if (hash == null) return false;
            if (viewers.isEmpty()) {
                check(terrain.map().manifest().terrainHash().equals(hash), "standalone baseline terrain hash changed");
                var space = terrain.space();
                for (var start : terrain.map().manifest().startSlots()) {
                    double x = space.worldX(start.x() + .5);
                    double y = space.minY() + start.y() + 22;
                    double z = space.worldZ(start.z() + .5);
                    MockViewer viewer = MockViewer.join(level, "m12-perf-" + lane + "-" + viewers.size(), x, y, z, 12);
                    check(viewer.player().serverLevel() == level, "PERF-12 viewer joined a different level");
                    viewer.player().moveTo(x, y, z, 0, 0); // loaded player data may contain an old position
                    viewer.player().setGameMode(GameType.SPECTATOR);
                    viewer.capture().keep(false);
                    viewers.add(viewer);
                }
                TickPacer.pace(true);
                return false;
            }
            CrowdSoak.pollViewers(viewers, settledTicks + samples);
            if (settledTicks < CrowdSoak.SETTLE) {
                settledTicks++;
                return false;
            }
            serverTicks[samples] = CrowdSoak.lastServerTick(level.getServer());
            betweenTicks[samples] = server.betweenTicks().last();
            return ++samples == CrowdSoak.BASELINE;
        }

        BaselineReceipt receipt() {
            check(samples == CrowdSoak.BASELINE, "incomplete PERF-12 no-match baseline");
            return new BaselineReceipt(serverTicks, betweenTicks, chunks, viewers.size());
        }

        List<MockViewer> viewers() {
            return viewers;
        }

        Arena createMatch() {
            try {
                // The match takes over the same chunk extent before the native test tickets are released.
                return create(level, terrain, false);
            } finally {
                releaseChunks();
            }
        }

        private void releaseChunks() {
            for (ChunkPos pos : forced) level.setChunkForced(pos.x, pos.z, false);
            forced.clear();
            baseline = null;
        }
    }

    static boolean ready(MatchRuntime runtime, MapManifest manifest) {
        check(runtime.lifecycle() != MatchLifecycle.FAULTED, "generated arena faulted: " + runtime.faultMessage());
        if (runtime.lifecycle() != MatchLifecycle.RUNNING) return false;
        var qs = core(runtime).queries();
        int pages = SIZE / VoxelSlice.SIDE;
        var refs = qs.pageRefs();
        if (refs.size() != pages * pages || refs.stream().anyMatch(PageRef::pending)) return false;
        check(manifest.terrainHash().equals(runtime.importedHash()), "generated map hash changed on import");
        check(manifest.startSlots().equals(qs.config().starts()), "generated map starts changed on import");
        return true;
    }

    static void checkStart(MatchRuntime runtime, MapManifest manifest, GeneratedMultiplayerScene.Config config) {
        var q = core(runtime).queries();
        check(ready(runtime, manifest), "the workload is missing published navigation");
        check(runtime.data() != null, "PERF-12 workload requires a persistent match");
        for (int i = 0; i < GeneratedMultiplayerScene.FACTIONS; i++) {
            FactionSlot slot = new FactionSlot(i);
            int scale = config.scale().population();
            check(q.populationCap(slot) == scale, "PERF-12 faction " + i + " needs full housing and cap " + scale);
            check(
                    q.populationUsed(slot) == scale && q.unitHandlesOf(slot).length == scale,
                    "PERF-12 faction " + i + " does not have " + scale + " units and population");
        }
    }
}
