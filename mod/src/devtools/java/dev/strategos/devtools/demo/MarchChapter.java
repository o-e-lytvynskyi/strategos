package dev.strategos.devtools.demo;

import com.mojang.logging.LogUtils;
import dev.strategos.core.protocol.Move;
import dev.strategos.core.protocol.QueueMode;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.sim.MatchQueries;
import dev.strategos.mod.StrategosServer;
import dev.strategos.mod.server.body.BodyInvariant;
import dev.strategos.mod.server.world.OpenWorldPolicy;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import net.minecraft.server.level.DistanceManager;
import net.minecraft.server.level.Ticket;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameRules;
import org.slf4j.Logger;

/**
 * M13 (CORE-09): an army is sent to the far end of an area, the viewer leaves beyond view distance so the chunks the
 * army walks through unload, and comes back: the army stands where it should, one body to each unit.
 */
final class MarchChapter implements DemoChapter {
    private static final Logger LOG = LogUtils.getLogger();
    private static final String AREA = "demo_march";
    private static final int ARMY = 10;
    private static final double GOAL_X = 60;
    private static final double GOAL_Z = 0;
    /** Far past the view distance of 12 chunks the demo plays with. */
    private static final int AWAY = 700;

    @Override
    public String id() {
        return "march";
    }

    @Override
    public String title() {
        return "An army marches while nobody looks";
    }

    @Override
    public List<String> groups() {
        return List.of("m13", "open-world");
    }

    @Override
    public void script(DemoScript s) {
        int[][] army = new int[1][];
        s.run(st -> st.claimArea(AREA, OpenWorldChapter.CHUNKS))
                .untilShowing("the area READY", 120, st -> st.areaReady(AREA), st -> st.areaProgress(AREA))
                .run(st -> st.openSkirmish(AREA))
                .until("both sides on the area", 30, OpenWorldChapter::sides)
                .look(0, 0, 90)
                .run(st -> {
                    st.units(Ids.INFANTRY, 0, -20, 12, ARMY, 3);
                })
                .until("the army", 10, st -> st.handles(0, Ids.INFANTRY).length == ARMY)
                .say("The viewer flies away, past the view distance")
                .run(st -> {
                    army[0] = st.handles(0, Ids.INFANTRY);
                    DemoDirector.viewerAway(true);
                    StrategosServer.get().commanders().leave(st.server(), st.player());
                })
                // leaving puts the viewer back where it stood before it commanded, and the demo client leaves RTS
                // mode; the flight comes once both settled
                .pause(2)
                .run(st -> {
                    st.player()
                            .teleportTo(
                                    st.level(),
                                    st.centre().getX() + 0.5,
                                    st.floor() + 30,
                                    st.centre().getZ() + AWAY,
                                    0,
                                    50);
                })
                .pause(5)
                .run(st -> LOG.info(
                        "DEMO march away at {}: {} chunks of the area loaded; tickets near it {}",
                        st.player().blockPosition(),
                        loaded(st),
                        ticketsNear(st)))
                .until("the area's chunks unloaded", 60, st -> loosely(st) == 0)
                .run(st -> LOG.info(
                        "DEMO march while away: {} chunks of the area loaded, all held by the match's anchor or the"
                                + " world's spawn",
                        loaded(st)))
                .say("The chunks are unloaded")
                .say("The army is sent to the far end of the valley")
                .run(st -> st.order(0, new Move(UnitSet.of(army[0]), st.at(GOAL_X, GOAL_Z), QueueMode.REPLACE, 0)))
                .until("the army at the far end", 150, st -> st.near(army[0], GOAL_X, GOAL_Z, 12) == ARMY)
                .run(st -> LOG.info("DEMO march arrived; chunks of the area loaded: {}", loaded(st)))
                .say("The viewer comes back")
                .run(st -> {
                    st.player()
                            .teleportTo(
                                    st.level(),
                                    st.centre().getX() + 0.5,
                                    st.floor(),
                                    st.centre().getZ() + 0.5,
                                    0,
                                    50);
                    StrategosServer.get().commanders().enter(st.player(), st.rt());
                    DemoDirector.viewerAway(false);
                })
                .pause(5)
                .run(st -> {
                    BodyInvariant.onePerHandle(st.rt().id(), st.rt().bodies(), st.level());
                    MatchQueries q = st.q();
                    int alive = 0;
                    for (int h : army[0]) {
                        alive += q.unit(h) == null ? 0 : 1;
                    }
                    if (alive != ARMY) {
                        throw new IllegalStateException("the army lost units: " + alive + " of " + ARMY);
                    }
                    LOG.info("DEMO march ok: {} units at the far end, one body each", alive);
                })
                .say("Back: the army is there, one body per unit")
                .pause(4);
    }

    /** How many of the area's chunks the level holds now. */
    private static int loaded(Stage st) {
        int n = 0;
        int half = OpenWorldChapter.CHUNKS / 2;
        for (int cx = -half; cx < half; cx++) {
            for (int cz = -half; cz < half; cz++) {
                ChunkPos p = new ChunkPos(
                        (st.centre().getX() >> 4) + cx, (st.centre().getZ() >> 4) + cz);
                if (st.level().getChunkSource().getChunkNow(p.x, p.z) != null) {
                    n++;
                }
            }
        }
        return n;
    }

    /**
     * How many of the area's chunks the level holds although no ticket of its own reaches them: everything but the
     * match's level-alive anchor (a forced chunk, FULL within 2 chunks: ForcedChunkManager.java:113-119) and the
     * world's spawn chunks (FULL within the spawn radius plus 1: ServerLevel.java:1402-1404). Zero once the viewer's
     * chunks unloaded.
     */
    private static int loosely(Stage st) {
        ChunkPos anchor = OpenWorldPolicy.anchorChunk(st.rt().space());
        ChunkPos spawn = new ChunkPos(st.level().getSharedSpawnPos());
        int spawnReach = st.level().getGameRules().getInt(GameRules.RULE_SPAWN_CHUNK_RADIUS) + 1;
        int n = 0;
        int half = OpenWorldChapter.CHUNKS / 2;
        for (int cx = -half; cx < half; cx++) {
            for (int cz = -half; cz < half; cz++) {
                ChunkPos p = new ChunkPos(
                        (st.centre().getX() >> 4) + cx, (st.centre().getZ() >> 4) + cz);
                boolean held = p.getChessboardDistance(anchor) <= 2
                        || (spawnReach > 1 && p.getChessboardDistance(spawn) <= spawnReach);
                if (!held && st.level().getChunkSource().getChunkNow(p.x, p.z) != null) {
                    n++;
                }
            }
        }
        return n;
    }

    /** The ticket types the distance manager holds within 16 chunks of the area's centre, with their counts. */
    private static Map<String, Integer> ticketsNear(Stage st) {
        Map<String, Integer> out = new TreeMap<>();
        try {
            DistanceManager manager = st.level().getChunkSource().chunkMap.getDistanceManager();
            java.lang.reflect.Field field = DistanceManager.class.getDeclaredField("tickets");
            field.setAccessible(true);
            ChunkPos c = new ChunkPos(st.centre());
            for (Map.Entry<?, ?> e : ((Map<?, ?>) field.get(manager)).entrySet()) {
                ChunkPos p = new ChunkPos((Long) e.getKey());
                if (Math.abs(p.x - c.x) > 16 || Math.abs(p.z - c.z) > 16) {
                    continue;
                }
                for (Object ticket : (Iterable<?>) e.getValue()) {
                    out.merge(((Ticket<?>) ticket).getType().toString(), 1, Integer::sum);
                }
            }
        } catch (ReflectiveOperationException e) {
            out.put("unreadable: " + e, 0);
        }
        return out;
    }
}
