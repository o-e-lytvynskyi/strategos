package dev.strategos.devtools.demo;

import com.mojang.logging.LogUtils;
import dev.strategos.core.protocol.Move;
import dev.strategos.core.protocol.QueueMode;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.sim.MatchQueries;
import dev.strategos.mod.StrategosServer;
import dev.strategos.mod.server.body.BodyInvariant;
import java.util.List;
import net.minecraft.world.level.ChunkPos;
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
                .say("The army is sent to the far end of the valley")
                .run(st -> {
                    army[0] = st.handles(0, Ids.INFANTRY);
                    st.order(0, new Move(UnitSet.of(army[0]), st.at(GOAL_X, GOAL_Z), QueueMode.REPLACE, 0));
                })
                .pause(3)
                .say("The viewer flies away, past the view distance")
                .run(st -> {
                    StrategosServer.get().commanders().leave(st.server(), st.player());
                    st.player()
                            .teleportTo(
                                    st.level(),
                                    st.centre().getX() + 0.5,
                                    st.floor() + 30,
                                    st.centre().getZ() + AWAY,
                                    0,
                                    50);
                })
                .pause(15)
                .run(st -> LOG.info("DEMO march chunks of the area still loaded while away: {}", loaded(st)))
                .say("The chunks are unloaded; the army keeps marching")
                .until("the army at the far end", 150, st -> st.near(army[0], GOAL_X, GOAL_Z, 12) == ARMY)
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
}
