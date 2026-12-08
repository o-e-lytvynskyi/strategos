package dev.strategos.devtools.demo;

import com.mojang.logging.LogUtils;
import dev.strategos.core.sim.build.BuildingView;
import java.util.List;
import java.util.Locale;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import org.slf4j.Logger;

/**
 * M13 (MATCH-09): a survival player who is no member of the match walks onto its area and tries to break a building of
 * it: the block stays, and the units go about their work. The visitor's acts are a {@link FakePlayer}'s; an armor stand
 * named Dev2 stands for it on the screen.
 */
final class VisitorChapter implements DemoChapter {
    private static final Logger LOG = LogUtils.getLogger();
    private static final String AREA = "demo_visitor";
    private static final String TAG = "demo_visitor";

    @Override
    public String id() {
        return "visitor";
    }

    @Override
    public String title() {
        return "A visitor cannot break the town";
    }

    @Override
    public List<String> groups() {
        return List.of("m13", "open-world");
    }

    @Override
    public void script(DemoScript s) {
        BlockPos[] wall = new BlockPos[1];
        BlockState[] before = new BlockState[1];
        s.run(st -> st.claimArea(AREA, OpenWorldChapter.CHUNKS))
                .untilShowing("the area READY", 120, st -> st.areaReady(AREA), st -> st.areaProgress(AREA))
                .run(st -> st.openSkirmish(AREA))
                .until("both sides on the area", 30, OpenWorldChapter::sides)
                .look(0, 0, 90)
                .until(
                        "the civic centre",
                        10,
                        st -> !st.buildings(0, Ids.CIVIC_CENTRE).isEmpty())
                .say("A survival player, no member, walks in")
                .run(st -> {
                    st.command("kill @e[tag=" + TAG + "]");
                    st.command(String.format(
                            Locale.ROOT,
                            "summon armor_stand %d %d %d {CustomName:'{\"text\":\"Dev2\"},NoGravity:1b,ShowArms:1b,Tags:[\"%s\"]}",
                            st.centre().getX() - 90,
                            st.floor(),
                            st.centre().getZ() + 10,
                            TAG));
                })
                .pause(1);
        for (int k = 1; k <= 5; k++) {
            int x = -90 + k * 14;
            s.run(st -> visitorAt(st, x)).pause(1);
        }
        s.run(st -> {
                    wall[0] = wallBlock(st);
                    before[0] = st.level().getBlockState(wall[0]);
                    if (before[0].isAir()) {
                        throw new IllegalStateException("no block of the building at " + wall[0]);
                    }
                })
                .say("They try to break a wall of the town")
                .run(st -> {
                    FakePlayer visitor = FakePlayerFactory.getMinecraft(st.level());
                    visitor.setPos(wall[0].getX() + 1.5, wall[0].getY(), wall[0].getZ() + 0.5);
                    boolean broke = visitor.gameMode.destroyBlock(wall[0]);
                    if (broke || !st.level().getBlockState(wall[0]).equals(before[0])) {
                        throw new IllegalStateException("the visitor broke " + wall[0]);
                    }
                    LOG.info("DEMO visitor refused: {} stays", before[0]);
                })
                .pause(2)
                .say("Refused: the wall stands. The units ignore them")
                .pause(6)
                .run(st -> {
                    FakePlayer visitor = FakePlayerFactory.getMinecraft(st.level());
                    if (visitor.getHealth() < visitor.getMaxHealth()) {
                        throw new IllegalStateException("a unit hurt the visitor");
                    }
                    if (!st.level().getBlockState(wall[0]).equals(before[0])) {
                        throw new IllegalStateException("the wall changed at " + wall[0]);
                    }
                    st.command("kill @e[tag=" + TAG + "]");
                    LOG.info("DEMO visitor ok: no break, no blow");
                })
                .say("The visitor sees the same town; it is theirs to leave")
                .pause(3);
    }

    private static void visitorAt(Stage st, int dx) {
        st.command(String.format(
                Locale.ROOT,
                "tp @e[tag=%s] %d %d %d",
                TAG,
                st.centre().getX() + dx,
                st.floor(),
                st.centre().getZ() + 10));
    }

    /** The top block on the south edge of the first civic centre's footprint. */
    private static BlockPos wallBlock(Stage st) {
        BuildingView b = st.buildings(0, Ids.CIVIC_CENTRE).getFirst();
        int x = (int)
                st.rt().space().worldX(b.footprint().anchorX() + b.footprint().spanX() / 2);
        int z = (int) st.rt().space().worldZ(b.footprint().anchorZ());
        int y = st.level().getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z) - 1;
        return new BlockPos(x, y, z);
    }
}
