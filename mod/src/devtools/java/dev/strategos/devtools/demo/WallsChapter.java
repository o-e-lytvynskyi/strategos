package dev.strategos.devtools.demo;

import dev.strategos.core.protocol.AttackGround;
import dev.strategos.core.protocol.Move;
import dev.strategos.core.protocol.SpawnBuilding;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.sim.build.BuildingView;
import java.util.List;

/**
 * M14 (BLD-14, CMB-15, §1.3 item 4): a stone wall between two towers, with a gate in it. Own spearmen climb the tower's
 * stairs and walk on the wall's top; the enemy's catapults then put a volley into the wall's far end, which only
 * siege damages.
 */
final class WallsChapter implements DemoChapter {
    static final TemplateId TOWER = new TemplateId("strategos:building/stone_tower");
    static final TemplateId WALL = new TemplateId("strategos:building/stone_wall");
    static final TemplateId GATE = new TemplateId("strategos:building/stone_wall_gate");
    static final int WALKERS = 3;
    static final int CATAPULTS = 2;
    /** The pieces' corners, plot coordinates: tower, two walls, the gate, a wall, tower; each four blocks wide. */
    static final int FIRST_DX = -24;

    static final int WALL_DZ = -2;
    static final int TOWER_DZ = -3;
    /** The wall's top cells the spearmen walk to, and the far end the volley falls on. */
    static final double[][] TOPS = {{-17.5, -1.5}, {-13.5, -1.5}, {-12.5, -0.5}};

    static final double[] FAR_END = {0.5, -1.5};

    @Override
    public String id() {
        return "walls";
    }

    @Override
    public String title() {
        return "A stone wall, a gate, the wall top";
    }

    @Override
    public List<String> groups() {
        return List.of("m14", "sieges", "buildings");
    }

    @Override
    public void script(DemoScript s) {
        double[] groundY = new double[1]; // a spearman on the ground, the height the top is measured from
        s.run(st -> st.match())
                .until("the match", 5, st -> true)
                .run(st -> {
                    TemplateId[] pieces = {TOWER, WALL, WALL, GATE, WALL, TOWER};
                    for (int k = 0; k < pieces.length; k++) {
                        boolean tower = pieces[k].equals(TOWER);
                        st.admin(new SpawnBuilding(
                                pieces[k],
                                new FactionSlot(0),
                                (int) Math.floor(st.x(FIRST_DX + 4 * k)),
                                (int) Math.floor(st.z(tower ? TOWER_DZ : WALL_DZ)),
                                0));
                    }
                    st.units(Ids.INFANTRY, 0, FIRST_DX + 1.5, -12, WALKERS, 2);
                })
                .look(-8, -4, 60)
                .until(
                        "the wall and its walkers",
                        10,
                        st -> st.buildings(0, WALL).size() == 3
                                && st.buildings(0, TOWER).size() == 2
                                && st.buildings(0, GATE).size() == 1
                                && Fights.alive(st, 0, Ids.INFANTRY) == WALKERS)
                .run(st -> {
                    Chapters.require(!st.q().gateDoors().isEmpty(), "the gate is not registered with the core");
                    groundY[0] = st.q().unit(st.handles(0, Ids.INFANTRY)[0]).y();
                })
                .say("A stone wall between two towers, a gate in it")
                .pause(8)
                .say("The towers' stairs lead up onto the wall")
                .run(st -> {
                    int[] walkers = st.handles(0, Ids.INFANTRY);
                    for (int k = 0; k < WALKERS; k++) {
                        st.admin(Move.replace(UnitSet.of(walkers[k]), st.at(TOPS[k][0], TOPS[k][1])));
                    }
                })
                .until("the spearmen on the wall top", 60, st -> onTop(st, groundY[0]) == WALKERS)
                .say("Own units patrol on the top, above the foe")
                .pause(10)
                .run(st -> {
                    st.units(CatapultsChapter.CATAPULT, 1, 0, -44, CATAPULTS, 4);
                    st.admin(new dev.strategos.core.protocol.SetStance(
                            UnitSet.of(st.handles(0, Ids.INFANTRY)), dev.strategos.core.shared.Stance.PASSIVE));
                })
                .until("the enemy's catapults", 10, st -> Fights.alive(st, 1, CatapultsChapter.CATAPULT) == CATAPULTS)
                .say("The enemy's catapults aim at the wall's far end")
                .run(st -> st.admin(AttackGround.replace(
                        UnitSet.of(st.handles(1, CatapultsChapter.CATAPULT)),
                        (int) Math.floor(st.x(FAR_END[0])),
                        (int) Math.floor(st.q()
                                .unit(st.handles(1, CatapultsChapter.CATAPULT)[0])
                                .y()),
                        (int) Math.floor(st.z(FAR_END[1])))))
                .fast("the wall hurt by the volley", 90, WallsChapter::wallHurt)
                .say("Only siege hurts stone: arrows barely scratch it")
                .pause(12);
    }

    /** How many walkers stand on the wall's top: at least three blocks above the spearman left on the ground. */
    static int onTop(Stage st, double groundY) {
        int n = 0;
        for (int h : st.handles(0, Ids.INFANTRY)) {
            if (st.q().unit(h).y() - groundY >= 3) {
                n++;
            }
        }
        return n;
    }

    /** Whether any piece of the wall is hurt or gone. */
    static boolean wallHurt(Stage st) {
        int whole = 0;
        for (TemplateId t : List.of(WALL, GATE, TOWER)) {
            for (BuildingView b : st.buildings(0, t)) {
                if (b.hitPoints() < b.maxHitPoints()) {
                    return true;
                }
                whole++;
            }
        }
        return whole < 6;
    }
}
