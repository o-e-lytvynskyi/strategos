package dev.strategos.devtools.demo;

import dev.strategos.core.protocol.Research;
import dev.strategos.core.protocol.SetAi;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.sim.UnitView;
import dev.strategos.core.sim.build.BuildingStore;
import dev.strategos.core.sim.build.BuildingView;
import java.util.List;
import java.util.Objects;

/**
 * M11 (AI-11): a computer whose wood runs short at home founds a second civic centre by a far forest, and its base
 * manager sends workers there and builds a dropsite beside it. The minutes of a real match that lead up to it are
 * staged: the first base stands finished with a dozen workers and three trees, the expansion time is zero.
 */
final class ExpandChapter implements DemoChapter {
    static final int HOME_DX = -72;
    static final int FOREST_DX = 34;
    static final int WORKERS = 14;
    static final String PERSONALITY = "economic";

    @Override
    public String id() {
        return "expand";
    }

    @Override
    public String title() {
        return "The computer founds a second base";
    }

    @Override
    public List<String> groups() {
        return List.of("m11", "ai");
    }

    @Override
    public void script(DemoScript s) {
        s.run(st -> {
                    for (int k = 0; k < 3; k++) { // the home grove: too small for a dozen woodcutters
                        st.oak(HOME_DX + 18 + 3 * k, 22, 5);
                    }
                    for (int k = 0; k < 40; k++) { // a forest a hundred blocks east
                        st.oak(FOREST_DX + (k % 8) * 3, -8 + (k / 8) * 3, 5);
                    }
                })
                .run(st -> st.match(DemoStage.PLOT))
                .run(st -> {
                    Chapters.village(st, 1, HOME_DX, 0);
                    st.units(Ids.WORKER, 1, HOME_DX, 12, WORKERS, 2);
                    Chapters.grantAll(st, 1);
                })
                .run(st -> st.admin(new SetAi(
                        new FactionSlot(1), "skirmish", AiScripts.normal(st, PERSONALITY, "boom", script -> {
                            script.addProperty("expandFrom", 0);
                            script.remove("plans"); // no sorties: this scene is about the economy
                            AiScripts.attack(script, 1_000_000, 1_000);
                        }))))
                .look(HOME_DX + 20, 10, 110)
                .until("the computer's village", 10, st -> Chapters.finished(st, 1, Ids.CIVIC_CENTRE) != null)
                // Town raises the centre limit (TERR-02): the minutes the computer spent getting there are staged
                .run(st -> st.order(
                        1,
                        new Research(
                                Objects.requireNonNull(Chapters.finished(st, 1, Ids.CIVIC_CENTRE))
                                        .handle(),
                                Ids.PHASE_TOWN)))
                .fast("Town reached", 150, st -> st.q().phase(new FactionSlot(1)) >= 1)
                .run(st -> Chapters.grantAll(
                        st, 1)) // what the village earned meanwhile, so the centre is not short of wood
                .say("The computer's base: a dozen workers, few trees")
                .pause(5)
                .say("Personality: economic. Wood runs short at home")
                .pause(7)
                .look(-20, 0, 170)
                .fast(
                        "a second civic centre placed",
                        900,
                        st -> st.buildings(1, Ids.CIVIC_CENTRE).size() >= 2)
                .say("It chose a site by the far forest, on its own")
                .pause(6)
                .fast("the second centre standing", 300, ExpandChapter::secondStands)
                .look(10, 0, 110)
                .say("The base manager sends workers over")
                .until("workers at the new base", 120, st -> workersAtSecond(st) >= 4)
                .pause(6)
                .say("And builds a dropsite by the far forest")
                .fast("a storehouse at the new base", 400, ExpandChapter::dropsiteAtSecond)
                .pause(10);
    }

    private static boolean secondStands(Stage st) {
        return st.buildings(1, Ids.CIVIC_CENTRE).stream()
                        .filter(b -> b.state() == BuildingStore.COMPLETE)
                        .count()
                >= 2;
    }

    /** The middle of the new centre: the one farthest from the home village's. */
    static double[] second(Stage st) {
        double[] best = {Double.NaN, Double.NaN};
        double far = -1;
        for (BuildingView b : st.buildings(1, Ids.CIVIC_CENTRE)) {
            double x = b.footprint().anchorX() + b.footprint().spanX() / 2.0;
            double z = b.footprint().anchorZ() + b.footprint().spanZ() / 2.0;
            double d = Math.hypot(x - st.x(HOME_DX), z - st.z(0));
            if (d > far) {
                far = d;
                best = new double[] {x, z};
            }
        }
        return best;
    }

    private static int workersAtSecond(Stage st) {
        double[] c = second(st);
        int n = 0;
        for (int w : st.handles(1, Ids.WORKER)) {
            UnitView u = st.q().unit(w);
            if (u != null && Math.hypot(u.x() - c[0], u.z() - c[1]) < 30) {
                n++;
            }
        }
        return n;
    }

    /** A finished storehouse by the new base's forest, not the home village's. */
    private static boolean dropsiteAtSecond(Stage st) {
        return st.buildings(1, Ids.STOREHOUSE).stream()
                .anyMatch(b ->
                        b.state() == BuildingStore.COMPLETE && b.footprint().anchorX() > st.x(FOREST_DX - 30));
    }
}
