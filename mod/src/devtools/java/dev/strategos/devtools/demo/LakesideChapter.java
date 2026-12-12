package dev.strategos.devtools.demo;

import dev.strategos.core.protocol.AttackMove;
import dev.strategos.core.protocol.Gather;
import dev.strategos.core.protocol.Load;
import dev.strategos.core.protocol.SpawnBuilding;
import dev.strategos.core.protocol.SpawnShoals;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.protocol.Unload;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.sim.build.BuildingStore;
import java.util.List;
import net.minecraft.world.level.block.Blocks;

/**
 * M14 (UNIT-08, §1.3 item 1): a pond dug in the plot, a dock on its north shore. A fishing boat works a shoal and
 * brings the catch to the dock, a transport takes a squad across to the south shore, and two warships, one of each
 * side, duel in the pond's east. The §1.3 script plays the real lake map; the chapter's own pond stands in for it
 * because a demo plot is flat ground.
 */
final class LakesideChapter implements DemoChapter {
    static final TemplateId DOCK = new TemplateId("strategos:building/dock");
    static final TemplateId BOAT = new TemplateId("strategos:unit/fishing_boat");
    static final TemplateId TRANSPORT = new TemplateId("strategos:unit/transport");
    static final TemplateId WARSHIP = new TemplateId("strategos:unit/warship");

    /** The pond: plot X from {@value #WEST} to {@value #EAST}, Z from {@value #NORTH} to {@value #SOUTH}. */
    static final int WEST = -40;

    static final int EAST = 40;
    static final int NORTH = 8;
    static final int SOUTH = 36;
    /** The dock's corner on the north shore, its water side turned south. */
    static final int DOCK_DX = -24;

    static final int DOCK_DZ = 4;
    static final int DOCK_TURN = 2;
    /** The shoal and the south shore's landing, plot coordinates. */
    static final int SHOAL_DX = -6;

    static final int SHOAL_DZ = 20;
    static final int LANDING_DX = -22;
    static final int LANDING_DZ = 42;

    static final int SQUAD = 6;
    static final int FISH_DOCK_SECONDS = 150;

    @Override
    public String id() {
        return "lakeside";
    }

    @Override
    public String title() {
        return "Fishing, transports and warships";
    }

    @Override
    public List<String> groups() {
        return List.of("m14", "naval");
    }

    @Override
    public void script(DemoScript s) {
        s.run(st -> {
                    st.fill(WEST, -2, NORTH, EAST, -1, SOUTH, Blocks.WATER.defaultBlockState());
                    st.match();
                })
                .until("the match", 5, st -> true)
                .run(LakesideChapter::stage)
                .look(0, 22, 105)
                .until(
                        "the dock, the boat, the transport and the squad",
                        12,
                        st -> dockFinished(st)
                                && Fights.alive(st, 0, BOAT) == 1
                                && Fights.alive(st, 0, TRANSPORT) == 1
                                && Fights.alive(st, 0, Ids.INFANTRY) == SQUAD)
                .say("A lake with a dock on its north shore")
                .pause(8)
                .say("The fishing boat works the shoal for the dock")
                .run(st -> st.admin(
                        Gather.replace(UnitSet.of(st.handles(0, BOAT)), shoalX(st), surfaceY(st) - 1, shoalZ(st))))
                .fast("a catch brought to the dock", FISH_DOCK_SECONDS, st -> st.gathered(0, "food") > 0)
                .say("Fish: food from water, carried home by boat")
                .pause(8)
                .say("A transport takes the squad across the lake")
                .run(st -> st.admin(new Load(UnitSet.of(st.handles(0, Ids.INFANTRY)), st.handles(0, TRANSPORT)[0])))
                .until(
                        "the squad aboard",
                        60,
                        st -> st.q().garrisonOccupants(st.handles(0, TRANSPORT)[0]).length == SQUAD)
                .say("Ten fit aboard; the hull sails with them")
                .run(st -> st.admin(new Unload(st.handles(0, TRANSPORT)[0], (int) Math.floor(st.x(LANDING_DX)), (int)
                        Math.floor(st.z(LANDING_DZ)))))
                .until(
                        "the squad on the south shore",
                        90,
                        st -> st.near(st.handles(0, Ids.INFANTRY), LANDING_DX, LANDING_DZ, 10) >= SQUAD
                                && st.q().garrisonOccupants(st.handles(0, TRANSPORT)[0]).length == 0)
                .say("The squad lands on the far shore")
                .pause(8)
                .run(st -> {
                    st.units(WARSHIP, 0, 14, 24, 1, 0);
                    st.units(WARSHIP, 1, 36, 24, 1, 0);
                })
                .look(26, 24, 70)
                .until(
                        "the two warships",
                        10,
                        st -> Fights.alive(st, 0, WARSHIP) == 1 && Fights.alive(st, 1, WARSHIP) == 1)
                .say("Two warships, one of each side, meet")
                .run(st -> {
                    st.admin(AttackMove.replace(UnitSet.of(st.handles(0, WARSHIP)), st.at(36, 24)));
                    st.admin(AttackMove.replace(UnitSet.of(st.handles(1, WARSHIP)), st.at(14, 24)));
                })
                .fast(
                        "the duel's first blood",
                        60,
                        st -> Fights.hurt(st, 0, WARSHIP) + Fights.hurt(st, 1, WARSHIP) > 0
                                || Fights.alive(st, 0, WARSHIP) + Fights.alive(st, 1, WARSHIP) < 2)
                .say("They fire at range, as archers do")
                .pause(12);
    }

    /** The dock, a shoal in the pond's middle, the boat, the transport, the squad on the shore. */
    private static void stage(Stage st) {
        Chapters.grantAll(st, 0);
        st.admin(new SpawnBuilding(
                DOCK, new FactionSlot(0), (int) Math.floor(st.x(DOCK_DX)), (int) Math.floor(st.z(DOCK_DZ)), DOCK_TURN));
        st.admin(new SpawnShoals(
                List.of(new SpawnShoals.Cell(
                        shoalX(st), (int) (st.q().config().bounds().flatFloorY() - minY(st)), shoalZ(st))),
                SpawnShoals.MAX_AMOUNT));
        st.units(BOAT, 0, DOCK_DX + 6, NORTH + 3, 1, 0);
        st.units(TRANSPORT, 0, DOCK_DX + 12, NORTH + 3, 1, 0);
        st.units(Ids.INFANTRY, 0, DOCK_DX - 4, NORTH - 6, SQUAD, 2);
    }

    private static boolean dockFinished(Stage st) {
        return st.buildings(0, DOCK).stream().anyMatch(b -> b.state() == BuildingStore.COMPLETE);
    }

    private static int minY(Stage st) {
        return st.q().config().bounds().minY();
    }

    /** The height of the water's surface in the match's own frame. */
    private static int surfaceY(Stage st) {
        return (int) st.q().config().bounds().flatFloorY();
    }

    private static int shoalX(Stage st) {
        return (int) Math.floor(st.x(SHOAL_DX));
    }

    private static int shoalZ(Stage st) {
        return (int) Math.floor(st.z(SHOAL_DZ));
    }
}
