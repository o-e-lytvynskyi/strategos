package dev.strategos.gametest.suites;

import static dev.strategos.gametest.suites.Units.check;
import static dev.strategos.gametest.suites.Units.core;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.Move;
import dev.strategos.core.protocol.SpawnUnits;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.sim.MatchQueries;
import dev.strategos.core.sim.nav.PathStatus;
import dev.strategos.core.sim.nav.PathStore;
import dev.strategos.core.sim.nav.Surface;
import dev.strategos.core.sim.nav.SurfaceGrid;
import dev.strategos.core.testkit.Percentiles;
import dev.strategos.gametest.TickPacer;
import dev.strategos.gametest.net.MockViewer;
import dev.strategos.gametest.suites.PerfVerdicts.Window;
import dev.strategos.mod.StrategosServer;
import dev.strategos.mod.server.match.MatchRuntime;
import java.util.Arrays;
import java.util.HashSet;
import net.minecraft.gametest.framework.GameTestHelper;
import org.jspecify.annotations.Nullable;

/** Focused Budget D and E controls on the same real 512-square generated terrain as the main workload. */
final class M12WorkloadProbes {
    private static final int SCATTERED = 200;
    private static final int GROUP = 100;
    private static final int PATH_SAMPLES = 200;
    private static final long PATH_NANOS = 2_000_000;
    private static final long PATH_TICKS = 5;
    private static final int WIDTH = 25;
    private static final int DEPTH = 24;
    private static final int EXPOSURE = WIDTH * DEPTH;
    private static final int STRIDE = 12;
    private static final int CYCLE = 80;
    private static final int NETWORK_TICKS = 1_200;
    private static final long NETWORK_LIMIT = 100 * 1024;

    private M12WorkloadProbes() {}

    static void paths(GameTestHelper h) {
        var arena = M12Workload.create(h, 55, false);
        MatchRuntime runtime = arena.runtime();
        var starts = arena.manifest().startSlots();
        var west = starts.get(0);
        var east = starts.get(1);
        FactionSlot scattered = new FactionSlot(0);
        FactionSlot group = new FactionSlot(1);
        Window window = new Window();
        long[] work = new long[PATH_SAMPLES];
        boolean[] sampled = new boolean[PATH_SAMPLES];
        boolean[] routed = new boolean[GROUP];
        long[] latency = new long[GROUP];
        Arrays.fill(latency, Long.MAX_VALUE);
        h.startSequence()
                .thenWaitUntil(() -> check(M12Workload.ready(runtime, arena.manifest()), "generated path terrain"))
                .thenExecute(() -> {
                    TickPacer.pace(true);
                    spawn(runtime, scattered, west.x() + .5, west.z() + .5, SCATTERED, 6);
                    spawn(runtime, group, east.x() + .5, east.z() + .5, GROUP, 6);
                })
                .thenWaitUntil(
                        () -> check(core(runtime).queries().unitCount() == SCATTERED + GROUP, "path probe units"))
                .thenIdle(CrowdSoak.WARM_UP)
                .thenExecute(() -> {
                    window.start();
                    for (int handle : core(runtime).queries().unitHandlesOf(scattered)) {
                        Units.move(runtime, handle, east.x() + .5, east.z() + .5);
                    }
                })
                .thenWaitUntil(
                        () -> check(core(runtime).queries().pathStats().requests() >= SCATTERED, "queued path orders"))
                .thenExecute(() -> {
                    MatchQueries q = core(runtime).queries();
                    int queued = q.pathStats().waiting() + q.pathStats().inFlight();
                    check(queued >= SCATTERED, "D: fewer than 200 outstanding real terrain requests, got " + queued);
                    int[] ordered = q.unitHandlesOf(group);
                    runtime.submit(
                            PlayerSlot.ADMIN,
                            Move.replace(UnitSet.of(ordered), new Vec2d(west.x() + .5, west.z() + .5)));
                    long orderedAt = q.tick() + 1;
                    h.startSequence()
                            .thenWaitUntil(() -> {
                                long tick = q.tick() - orderedAt;
                                check(tick >= 0, "waiting for group order");
                                int index = Math.toIntExact(tick);
                                if (index < PATH_SAMPLES) {
                                    sampled[index] = true;
                                    work[index] = q.pathStats().lastWork();
                                }
                                for (int i = 0; i < ordered.length; i++) {
                                    var path = q.path(ordered[i]);
                                    if (latency[i] == Long.MAX_VALUE
                                            && path != null
                                            && path.request() == 0
                                            && path.lastRequest() != PathStore.NEVER
                                            && path.status() != PathStatus.BUSY) {
                                        latency[i] = tick;
                                        routed[i] =
                                                path.status() == PathStatus.OK || path.status() == PathStatus.PARTIAL;
                                    }
                                }
                                check(tick >= PATH_SAMPLES - 1, "sampling generated path work");
                            })
                            .thenExecute(() -> {
                                TickPacer.pace(false);
                                try {
                                    JsonObject extra = new JsonObject();
                                    long p95 = Percentiles.percentile(latency, .95);
                                    long answered = Arrays.stream(latency)
                                            .filter(value -> value != Long.MAX_VALUE)
                                            .count();
                                    extra.addProperty(
                                            "terrainHash", arena.manifest().terrainHash());
                                    extra.addProperty("requestsAhead", queued);
                                    extra.addProperty("groupResults", answered);
                                    extra.addProperty("groupP95Ticks", p95);
                                    extra.addProperty("groupLimitTicks", PATH_TICKS);
                                    long workP99 = Percentiles.percentile(work, .99);
                                    int samples = 0;
                                    int positive = 0;
                                    for (int i = 0; i < PATH_SAMPLES; i++) {
                                        if (sampled[i]) samples++;
                                        if (sampled[i] && work[i] > 0) positive++;
                                    }
                                    int routes = 0;
                                    for (boolean found : routed) if (found) routes++;
                                    extra.addProperty("test", "m12_path_latency");
                                    extra.addProperty("workP99Nanos", workP99);
                                    extra.addProperty("workLimitNanos", PATH_NANOS);
                                    extra.addProperty("workSamples", samples);
                                    extra.addProperty("positiveWorkSamples", positive);
                                    extra.addProperty("routesReturned", routes);
                                    window.addTo(extra);
                                    boolean pass = answered == GROUP
                                            && routes == GROUP
                                            && p95 <= PATH_TICKS
                                            && samples == PATH_SAMPLES
                                            && positive == PATH_SAMPLES
                                            && workP99 <= PATH_NANOS;
                                    boolean invalid = window.gateInvalid();
                                    extra.addProperty("verdict", invalid ? "invalid" : pass ? "pass" : "fail");
                                    PerfVerdicts.write("m12_path_latency", extra);
                                    if (!invalid) check(pass, "D: incomplete path samples or latency/work over budget");
                                } finally {
                                    StrategosServer.get().matches().dispose(runtime.id());
                                }
                            })
                            .thenSucceed();
                });
    }

    private record Patch(int x, int z, int floor) {}

    static void network(GameTestHelper h) {
        var probe = new NetworkProbe(h, M12Workload.create(h, 56, true));
        h.onEachTick(probe::tick);
    }

    private static final class NetworkProbe {
        private final GameTestHelper h;
        private final M12Workload.Arena arena;
        private final Window window = new Window();
        private final long[] exposureBytes = new long[NETWORK_TICKS / 20];
        private final double[] previousX = new double[EXPOSURE];
        private @Nullable MockViewer viewer;
        private @Nullable Patch patch;
        private int ticks;
        private int exposureSeconds;
        private int mostMoving;
        private int fullyExposedTicks;
        private long previousBytes;

        NetworkProbe(GameTestHelper h, M12Workload.Arena arena) {
            this.h = h;
            this.arena = arena;
        }

        void tick() {
            MatchRuntime runtime = arena.runtime();
            Patch ground = patch;
            if (ground == null && !M12Workload.ready(runtime, arena.manifest())) return;
            MatchQueries q = core(runtime).queries();
            if (ground == null) {
                ground = exposurePatch(q.surfaces());
                patch = ground;
                TickPacer.pace(true);
                return;
            }
            MockViewer client = viewer;
            if (client == null) {
                client = MockViewer.join(
                        h.getLevel(),
                        "m12-network",
                        runtime.space().worldX(ground.x() + (WIDTH + STRIDE) / 2.0),
                        runtime.space().minY() + ground.floor() / 16.0 + 22,
                        runtime.space().worldZ(ground.z() + DEPTH / 2.0),
                        12);
                viewer = client;
                client.capture().keep(false);
                StrategosServer.get().matches().join(runtime, client.player().getUUID(), new PlayerSlot(0));
                StrategosServer.get().net().joined(runtime, client.player(), new PlayerSlot(0));
            }
            client.poll();
            if (ticks % 20 == 0) client.moved();
            if (ticks < 3) {
                for (int i = ticks * 200; i < (ticks + 1) * 200; i++) {
                    spawn(runtime, new FactionSlot(0), ground.x() + i % WIDTH + .5, ground.z() + i / WIDTH + .5, 1, 0);
                }
            } else if (q.unitCount() != EXPOSURE || runtime.bodies().count() != EXPOSURE) {
                return;
            }
            if (ticks >= 3 && ticks % CYCLE >= 3 && ticks % CYCLE < 6) {
                int[] handles = q.unitHandles();
                int section = ticks % CYCLE - 3;
                int shift = (ticks / CYCLE % 2 == 0) ? STRIDE : 0;
                for (int i = section * 200; i < (section + 1) * 200; i++) {
                    Units.move(runtime, handles[i], ground.x() + i % WIDTH + shift + .5, ground.z() + i / WIDTH + .5);
                }
            }
            if (ticks == CrowdSoak.WARM_UP) {
                window.start();
                client.bytes().clear();
                int[] handles = q.unitHandles();
                for (int i = 0; i < EXPOSURE; i++) previousX[i] = position(q, handles[i]);
            } else if (ticks > CrowdSoak.WARM_UP) {
                measureExposure(runtime, q, client);
            }
            if (ticks++ == CrowdSoak.WARM_UP + NETWORK_TICKS) finish(runtime, client);
        }

        private void measureExposure(MatchRuntime runtime, MatchQueries q, MockViewer client) {
            int[] handles = q.unitHandles();
            var paired = new HashSet<>(StrategosServer.get()
                    .interest()
                    .handles(client.player().getUUID(), runtime.id().value()));
            int moving = 0;
            for (int i = 0; i < EXPOSURE; i++) {
                double x = position(q, handles[i]);
                if (Math.abs(x - previousX[i]) > .001 && paired.contains(handles[i])) moving++;
                previousX[i] = x;
            }
            mostMoving = Math.max(mostMoving, moving);
            if (moving == EXPOSURE) fullyExposedTicks++;
            if (ticks % 20 == 0) {
                long bytes = client.bytes().bytes();
                if (fullyExposedTicks == 20) exposureBytes[exposureSeconds++] = bytes - previousBytes;
                previousBytes = bytes;
                fullyExposedTicks = 0;
            }
        }

        private void finish(MatchRuntime runtime, MockViewer client) {
            TickPacer.pace(false);
            try {
                JsonObject report = new JsonObject();
                report.addProperty("test", "m12_network_600");
                report.addProperty("terrainHash", arena.manifest().terrainHash());
                report.addProperty("samples", NETWORK_TICKS);
                report.addProperty("mostVisibleMoving", mostMoving);
                report.addProperty("secondsWith600SimultaneouslyVisibleMoving", exposureSeconds);
                report.addProperty("limitBytesPerSecond", NETWORK_LIMIT);
                JsonArray measured = new JsonArray();
                long maximum = 0;
                for (int i = 0; i < exposureSeconds; i++) {
                    measured.add(exposureBytes[i]);
                    maximum = Math.max(maximum, exposureBytes[i]);
                }
                report.add("qualifyingBytesPerSecond", measured);
                report.addProperty("allEncodedBytes", client.bytes().bytes());
                report.addProperty(
                        "unencodablePackets", client.bytes().failures().size());
                window.addTo(report);
                boolean pass = exposureSeconds >= 5
                        && maximum > 0
                        && maximum <= NETWORK_LIMIT
                        && client.bytes().failures().isEmpty();
                boolean invalid = window.gateInvalid();
                report.addProperty("verdict", invalid ? "invalid" : pass ? "pass" : "fail");
                PerfVerdicts.write("m12_network_600", report);
                if (!invalid) check(pass, "E: incomplete 600-moving exposure or bytes above 102,400/s");
                h.succeed();
            } finally {
                client.close();
                StrategosServer.get().matches().dispose(runtime.id());
            }
        }
    }

    private static Patch exposurePatch(SurfaceGrid grid) {
        for (int z = 64; z < M12Workload.SIZE - 64; z += 8) {
            for (int x = 64; x < M12Workload.SIZE - 64; x += 8) {
                int floor = ground(grid, x, z);
                if (floor < 0) continue;
                boolean level = true;
                for (int dz = 0; level && dz < DEPTH; dz++) {
                    for (int dx = 0; level && dx < WIDTH + STRIDE; dx++) {
                        level = ground(grid, x + dx, z + dz) == floor;
                    }
                }
                if (level) return new Patch(x, z, floor);
            }
        }
        throw new IllegalStateException("no clear lane for 600 moving units on the generated map");
    }

    private static int ground(SurfaceGrid grid, int x, int z) {
        if (grid.count(x, z) != 1) return -1;
        int surface = grid.surface(x, z, 0);
        return Surface.kind(surface) == Surface.GROUND ? Surface.floor(surface) : -1;
    }

    private static double position(MatchQueries q, int handle) {
        return java.util.Objects.requireNonNull(q.unit(handle)).x();
    }

    private static void spawn(MatchRuntime runtime, FactionSlot slot, double x, double z, int count, int spread) {
        runtime.submit(
                PlayerSlot.ADMIN, new SpawnUnits(TemplateSet.DEBUG_WALKER, slot, new Vec2d(x, z), count, spread));
    }
}
