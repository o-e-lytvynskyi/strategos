package dev.strategos.devtools.demo;

import dev.strategos.core.protocol.SetAi;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.sim.UnitView;
import java.util.List;

/**
 * M11 (AI-12): a computer's attack plan, start to end: its soldiers gather at the staging point while the raid bar
 * warns, the horn sends them, they meet the defenders, and the plan falls back when its strength against what it sees
 * drops under the plan's ratio. The soldiers stand ready and the first wave is due at once; the rest is the core's.
 */
final class PlanChapter implements DemoChapter {
    static final String PERSONALITY = "aggressive";
    static final String OPENING = "rush";
    static final int RAIDERS = 8;
    static final int DEFENDERS = 12;
    /** Plot X of the computer's village and of the defenders' camp. */
    static final int HOME_DX = 70;

    static final int CAMP_DX = -22;
    /** How far (blocks) a retreating wave must have turned back from its furthest point to count as falling back. */
    static final double TURNED = 12;

    @Override
    public String id() {
        return "plan";
    }

    @Override
    public String title() {
        return "An attack plan, start to end";
    }

    @Override
    public List<String> groups() {
        return List.of("m11", "ai", "combat");
    }

    /** The wave's front over the scene: the soldiers' mean plot X, and the furthest (lowest) it got. */
    private static final class Front {
        double furthest = Double.MAX_VALUE;

        double now(Stage st) {
            double sum = 0;
            int[] soldiers = st.handles(1, Ids.INFANTRY);
            for (int h : soldiers) {
                UnitView u = st.q().unit(h);
                sum += u == null ? 0 : u.x();
            }
            double x = soldiers.length == 0 ? Double.NaN : sum / soldiers.length - st.x(0);
            furthest = Math.min(furthest, x);
            return x;
        }
    }

    @Override
    public void script(DemoScript s) {
        Watch watch = new Watch();
        Front front = new Front();
        s.run(st -> {
                    st.match(DemoStage.PLOT);
                    watch.attach(st);
                })
                .run(st -> {
                    Chapters.village(st, 1, HOME_DX, 0);
                    st.units(Ids.INFANTRY, 1, HOME_DX - 10, 0, RAIDERS, 3);
                    Chapters.grantAll(st, 1);
                    Chapters.village(st, 0, -70, 0);
                    st.building(Ids.STOREHOUSE, 0, CAMP_DX + 2, 30);
                    st.units(Ids.WORKER, 0, CAMP_DX + 2, 38, 4, 2);
                    st.units(Ids.INFANTRY, 0, CAMP_DX, 26, DEFENDERS, 3);
                })
                .run(st -> st.admin(new SetAi(
                        new FactionSlot(1),
                        "skirmish",
                        AiScripts.normal(st, PERSONALITY, OPENING, script -> AiScripts.attack(script, 100, 6)))))
                .look(30, 10, 120)
                .until("the computer's village", 10, st -> Chapters.finished(st, 1, Ids.CIVIC_CENTRE) != null)
                .say("Personality: aggressive. Opening: rush")
                .pause(3)
                .say("Its soldiers gather at a staging point")
                .pause(4)
                .fast("the wave announced", 200, st -> watch.waveLeaves() > 0)
                .say("The raid bar fills: the defender is warned")
                .pause(9)
                .fast("the wave leaves", 60, st -> st.q().tick() >= watch.waveLeaves())
                .say("The horn: the wave marches on the storehouse")
                .look(10, 15, 110)
                .fast("the wave near the defenders", 120, st -> front.now(st) < CAMP_DX + 40)
                .say("It sees twelve defenders against its eight")
                .pause(6)
                .fast("the wave falling back", 120, st -> front.now(st) > front.furthest + TURNED)
                .say("Its strength is too low: the plan falls back")
                .pause(10);
    }
}
