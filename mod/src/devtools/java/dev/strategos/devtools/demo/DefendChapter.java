package dev.strategos.devtools.demo;

import dev.strategos.core.protocol.Move;
import dev.strategos.core.protocol.SetAi;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.shared.FactionSlot;
import java.util.List;

/**
 * M11 (AI-13): a raid reaches a computer's second base. Its workers there garrison before one is hit, the bell rings,
 * and the soldiers of the main base march out in twice the raid's strength. The raiders are the watcher's five spearmen,
 * sent from the far side; the computer's two bases stand finished.
 */
final class DefendChapter implements DemoChapter {
    static final String PERSONALITY = "defensive";
    static final int RAIDERS = 5;
    static final int DEFENDERS = 14;
    static final int MAIN_DX = -70;
    static final int SECOND_DX = 36;

    @Override
    public String id() {
        return "defend";
    }

    @Override
    public String title() {
        return "A raid at the second base";
    }

    @Override
    public List<String> groups() {
        return List.of("m11", "ai", "combat");
    }

    @Override
    public void script(DemoScript s) {
        Watch watch = new Watch();
        s.run(st -> {
                    st.match(DemoStage.PLOT);
                    watch.attach(st);
                })
                .run(st -> {
                    Chapters.village(st, 1, MAIN_DX, 0);
                    st.building(Ids.CIVIC_CENTRE, 1, SECOND_DX, 0);
                    st.building(Ids.STOREHOUSE, 1, SECOND_DX, -22);
                    st.units(Ids.WORKER, 1, MAIN_DX, 12, 6, 2);
                    st.units(Ids.WORKER, 1, SECOND_DX, 12, 6, 2);
                    st.units(Ids.INFANTRY, 1, MAIN_DX + 20, 14, DEFENDERS, 3);
                    Chapters.grantAll(st, 1);
                    st.building(Ids.CIVIC_CENTRE, 0, 80, 80); // the watcher's, far off
                })
                .run(st -> st.admin(new SetAi(
                        new FactionSlot(1), "skirmish", AiScripts.normal(st, PERSONALITY, "balanced", script -> {
                            script.addProperty("expandFrom", 240);
                            script.remove("plans");
                            AiScripts.attack(script, 1_000_000, 1_000);
                        }))))
                .look(-17, 5, 190)
                .until(
                        "the computer's two bases",
                        10,
                        st -> Chapters.finished(st, 1, Ids.CIVIC_CENTRE) != null
                                && st.buildings(1, Ids.CIVIC_CENTRE).size() >= 2)
                .say("Personality: defensive. Two bases, one army")
                .pause(4)
                .run(st -> st.units(Ids.INFANTRY, 0, SECOND_DX + 10, 62, RAIDERS, 2))
                .until("the raiders", 5, st -> st.handles(0, Ids.INFANTRY).length >= RAIDERS)
                .run(st -> st.admin(Move.replace(UnitSet.of(st.handles(0, Ids.INFANTRY)), st.at(SECOND_DX + 4, 8))))
                .look(SECOND_DX - 10, 25, 90)
                .say("Five raiders reach the second base")
                .pause(4)
                .until("the bell", 60, st -> watch.bells() > 0)
                .say("The bell rings: its workers garrison")
                .pause(8)
                .look(-17, 5, 190)
                .say("Defenders march out, twice the raid's strength")
                .pause(4)
                .fast("the defenders at the second base", 90, st -> atSecond(st) >= 2 * RAIDERS)
                .look(SECOND_DX - 10, 10, 90)
                .say("They meet the raid; the raiders press on")
                .run(st -> st.admin(Move.replace(UnitSet.of(st.handles(0, Ids.INFANTRY)), defendersAt(st))))
                .fast("the raid beaten", 120, st -> Fights.alive(st, 0, Ids.INFANTRY) == 0)
                .look(SECOND_DX - 10, 10, 90)
                .say("The raid is beaten and the all clear sounds")
                .pause(5)
                .fast("the workers back out", 90, st -> Chapters.garrisoned(st, 1) == 0)
                .pause(3);
    }

    /** The computer's soldiers within 40 blocks of the second centre. */
    private static int atSecond(Stage st) {
        return near(st).length;
    }

    private static int[] near(Stage st) {
        return java.util.Arrays.stream(st.handles(1, Ids.INFANTRY))
                .filter(h -> Math.abs(st.q().unit(h).x() - st.x(SECOND_DX)) < 40)
                .toArray();
    }

    /** The middle of those soldiers. */
    private static dev.strategos.core.shared.Vec2d defendersAt(Stage st) {
        int[] d = near(st);
        double x = 0;
        double z = 0;
        for (int h : d) {
            x += st.q().unit(h).x();
            z += st.q().unit(h).z();
        }
        return new dev.strategos.core.shared.Vec2d(x / d.length, z / d.length);
    }
}
