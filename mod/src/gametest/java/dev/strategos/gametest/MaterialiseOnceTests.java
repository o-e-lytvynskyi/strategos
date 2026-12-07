package dev.strategos.gametest;

import dev.strategos.core.sim.UnitView;
import dev.strategos.mod.StrategosServer;
import dev.strategos.mod.server.area.AreaRecord;
import dev.strategos.mod.server.body.BodyInvariant;
import dev.strategos.mod.server.match.MatchRecord;
import dev.strategos.mod.server.persist.MatchData;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;

/**
 * M13 T12 (CORE-09, §2.6): a unit is one record whatever its state, so a march never gives it two bodies. The army of
 * {@link OpenWorldMarchTests} marches under both caps (the default and 64 pages; the second leaves the row as summaries,
 * so the units travel abstractly and materialise where a follow ticket brings a page back) with a ticking forced chunk
 * under every unit, which is what gives a unit a body without a player.
 *
 * <ul>
 *   <li>{@link #unloadAndReloadDuringTheMarchNeverDoublesABody}: the forced chunks are released for 100 ticks of every
 *       200, so the bodies' chunks unload and come back while the army walks;
 *   <li>{@link #aSaveAndRestartMidMarchNeverDoublesABody}: the match is saved, unloaded and restored from its blob half
 *       way, as the restart test of the areas does, then resumed.
 * </ul>
 *
 * Both check, every 20 ticks and at the end, {@link BodyInvariant#onePerHandle} and the unit count; the army arrives.
 */
public final class MaterialiseOnceTests {
    private static final String AREA_RELOAD = "materialise_reload_valley";
    private static final String AREA_RESTART = "materialise_restart_valley";
    private static final int CYCLE = 200;
    private static final int MID_MARCH_TICKS = 600;

    private MaterialiseOnceTests() {}

    /** Batch cleanup of the reload test. */
    public static void cleanupReload(ServerLevel level) {
        OpenWorldMarchTests.cleanup(level, AREA_RELOAD);
    }

    /** Batch cleanup of the restart test. */
    public static void cleanupRestart(ServerLevel level) {
        OpenWorldMarchTests.cleanup(level, AREA_RESTART);
    }

    /**
     * The chunks under the army are forced to tick for 100 ticks, released for 100, and so on until it arrives: its
     * bodies are made, lose their chunks and are made again. At least one body exists at some tick; none ever doubles.
     */
    @StrategosTest(batch = "materialise_reload", solo = true, timeoutTicks = 2 * AreaClaimTests.PREGEN_TIMEOUT_TICKS)
    public static void unloadAndReloadDuringTheMarchNeverDoublesABody(GameTestHelper h) {
        StrategosServer server = StrategosServer.get();
        ServerLevel level = h.getLevel();
        BodyInvariant.enableChecks(true);
        AreaRecord claimed = OpenWorldMarchTests.claim(server, level, AREA_RELOAD, 900, 704);
        var seq = h.startSequence().thenWaitUntil(() -> OpenWorldMarchTests.areaReady(server, claimed));
        for (int cap : new int[] {0, OpenWorldMarchTests.CAP}) {
            var m = new OpenWorldMarchTests.March();
            var sawUnload = new boolean[1];
            seq = seq.thenExecute(() -> OpenWorldMarchTests.startMatch(server, level, claimed, m, cap, false))
                    .thenWaitUntil(() -> OpenWorldMarchTests.armyAndPagesSettled(m, cap, level, claimed))
                    .thenExecute(() -> OpenWorldMarchTests.order(m))
                    .thenWaitUntil(() -> {
                        long tick =
                                Objects.requireNonNull(m.rt).core().queries().tick() - m.orderedAt;
                        boolean forced = tick % CYCLE < CYCLE / 2;
                        underTheArmy(m, level, forced);
                        if (!forced && m.maxBodies > 0 && m.rt.bodies().count() == 0) {
                            sawUnload[0] = true;
                        }
                        boolean arrived = OpenWorldMarchTests.watch(m, level);
                        OpenWorldMarchTests.check(arrived, "the army has not arrived, tick " + tick);
                    })
                    .thenExecute(() -> {
                        OpenWorldMarchTests.invariants(m, level);
                        OpenWorldMarchTests.check(m.maxBodies > 0, "cap " + cap + ": no body was ever made");
                        OpenWorldMarchTests.check(sawUnload[0], "cap " + cap + ": no body was ever unloaded");
                        GameTestTickets.releaseAll(level);
                        server.matches().dispose(Objects.requireNonNull(m.rt).id());
                    });
        }
        seq.thenSucceed();
    }

    /**
     * 600 ticks into the march the match is saved, unloaded and restored from its blob as a server restart does, and
     * resumed: the unit count holds, each handle has one body, and the army arrives.
     */
    @StrategosTest(batch = "materialise_restart", solo = true, timeoutTicks = 2 * AreaClaimTests.PREGEN_TIMEOUT_TICKS)
    public static void aSaveAndRestartMidMarchNeverDoublesABody(GameTestHelper h) {
        StrategosServer server = StrategosServer.get();
        ServerLevel level = h.getLevel();
        BodyInvariant.enableChecks(true);
        AreaRecord claimed = OpenWorldMarchTests.claim(server, level, AREA_RESTART, 900, 768);
        var seq = h.startSequence().thenWaitUntil(() -> OpenWorldMarchTests.areaReady(server, claimed));
        for (int cap : new int[] {0, OpenWorldMarchTests.CAP}) {
            var m = new OpenWorldMarchTests.March();
            seq = seq.thenExecute(() -> OpenWorldMarchTests.startMatch(server, level, claimed, m, cap, true))
                    .thenWaitUntil(() -> OpenWorldMarchTests.armyAndPagesSettled(m, cap, level, claimed))
                    .thenExecute(() -> OpenWorldMarchTests.order(m))
                    .thenWaitUntil(() -> {
                        long tick =
                                Objects.requireNonNull(m.rt).core().queries().tick() - m.orderedAt;
                        underTheArmy(m, level, true);
                        OpenWorldMarchTests.watch(m, level);
                        OpenWorldMarchTests.check(tick >= MID_MARCH_TICKS, "waiting for the middle of the march");
                    })
                    .thenExecute(() -> {
                        var rt = Objects.requireNonNull(m.rt);
                        OpenWorldMarchTests.check(m.arrivedAt < 0, "the army arrived before the restart");
                        MatchData data = Objects.requireNonNull(rt.data());
                        MatchRecord record =
                                Objects.requireNonNull(server.matches().record(rt.id()));
                        CompoundTag tag = data.save(new CompoundTag(), level.registryAccess());
                        server.matches().unload(rt.id());
                        m.rt = server.matches().restore(level, record, MatchData.load(rt.id(), tag));
                        OpenWorldMarchTests.check(
                                m.rt.core() != null, "no core after the restore: " + m.rt.faultMessage());
                        OpenWorldMarchTests.invariants(m, level);
                        server.matches().resume(m.rt.id());
                    })
                    .thenWaitUntil(() -> {
                        underTheArmy(m, level, true);
                        boolean arrived = OpenWorldMarchTests.watch(m, level);
                        OpenWorldMarchTests.check(arrived, "the army has not arrived after the restart");
                    })
                    .thenExecute(() -> {
                        OpenWorldMarchTests.invariants(m, level);
                        OpenWorldMarchTests.check(m.maxBodies > 0, "cap " + cap + ": no body was ever made");
                        GameTestTickets.releaseAll(level);
                        server.matches().dispose(Objects.requireNonNull(m.rt).id());
                    });
        }
        seq.thenSucceed();
    }

    /**
     * Forces the chunks under the army to tick (entities tick under either forced ticket) or releases them; the ones
     * it left are released either way.
     */
    private static void underTheArmy(OpenWorldMarchTests.March m, ServerLevel level, boolean forced) {
        var rt = Objects.requireNonNull(m.rt);
        AreaRecord area =
                Objects.requireNonNull(StrategosServer.get().areas().byId(Objects.requireNonNull(rt.areaId())));
        Set<ChunkPos> under = new HashSet<>();
        for (int handle : rt.core().queries().unitHandles()) {
            UnitView v = Objects.requireNonNull(rt.core().queries().unit(handle));
            under.add(new ChunkPos(
                    area.shape().originChunkX() + (int) Math.floor(v.x() / 16),
                    area.shape().originChunkZ() + (int) Math.floor(v.z() / 16)));
        }
        List<ChunkPos> held = GameTestTickets.held(level);
        for (ChunkPos chunk : held) {
            if (!forced || !under.contains(chunk)) {
                GameTestTickets.release(level, chunk);
            }
        }
        if (forced) {
            for (ChunkPos chunk : under) {
                if (!held.contains(chunk)) {
                    GameTestTickets.forceTicking(level, chunk);
                }
            }
        }
    }
}
