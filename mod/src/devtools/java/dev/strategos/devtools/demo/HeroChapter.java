package dev.strategos.devtools.demo;

import dev.strategos.core.content.CorePaths;
import dev.strategos.core.protocol.Move;
import dev.strategos.core.protocol.SetStance;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.shared.Stance;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.sim.stats.StatBreakdown;
import java.util.List;
import java.util.Objects;

/**
 * M14 (CMB-14, §1.3 item 5): a hero's battle cry raises the attack of the own spearmen within twelve blocks and leaves
 * the one beyond it alone; when the hero walks off, the cry runs out. The stat panel's number is read from the core.
 */
final class HeroChapter implements DemoChapter {
    static final TemplateId HERO = new TemplateId("strategos:unit/hero_strategos");
    static final double RING = 12;
    static final double BONUS = 1.15;

    @Override
    public String id() {
        return "hero";
    }

    @Override
    public String title() {
        return "A hero and its aura";
    }

    @Override
    public List<String> groups() {
        return List.of("m14", "heroes");
    }

    @Override
    public void script(DemoScript s) {
        double[] base = new double[1];
        s.run(st -> st.match())
                .until("the match", 5, st -> true)
                .run(st -> {
                    st.units(HERO, 0, -20, 0, 1, 0);
                    st.units(Ids.INFANTRY, 0, -14, 0, 1, 0); // 6 blocks from the hero
                    st.units(Ids.INFANTRY, 0, 12, 0, 1, 0); // 32 blocks from it
                })
                .look(-4, 0, 75)
                .until("the hero and two spearmen", 10, st -> everyone(st) == 3)
                .run(st -> {
                    st.admin(new SetStance(UnitSet.of(everybody(st)), Stance.PASSIVE));
                    base[0] = Objects.requireNonNull(stats(st, far(st))).base();
                })
                .say("The hero's battle cry reaches twelve blocks")
                .until(
                        "the near spearman's attack raised",
                        10,
                        st -> Math.abs(attack(st, near(st)) - base[0] * BONUS) < 1e-4)
                .run(st -> Chapters.require(
                        Math.abs(attack(st, far(st)) - base[0]) < 1e-4, "the spearman beyond the ring got the bonus"))
                .say("Inside the ring: attack +15 %; outside: none")
                .pause(12)
                .say("The hero marches off, and the cry runs out")
                .run(st -> st.admin(Move.replace(UnitSet.of(st.handles(0, HERO)), st.at(30, 20))))
                .until("the near spearman's bonus gone", 20, st -> Math.abs(attack(st, near(st)) - base[0]) < 1e-4)
                .pause(8);
    }

    private static int everyone(Stage st) {
        return st.handles(0, HERO).length + st.handles(0, Ids.INFANTRY).length;
    }

    private static int[] everybody(Stage st) {
        int[] infantry = st.handles(0, Ids.INFANTRY);
        return new int[] {st.handles(0, HERO)[0], infantry[0], infantry[1]};
    }

    /** The spearman standing near the hero's first place, and the one far from it. */
    private static int near(Stage st) {
        return nearer(st, true);
    }

    private static int far(Stage st) {
        return nearer(st, false);
    }

    private static int nearer(Stage st, boolean west) {
        int[] infantry = st.handles(0, Ids.INFANTRY);
        double a = st.q().unit(infantry[0]).x();
        double b = st.q().unit(infantry[1]).x();
        return (a < b) == west ? infantry[0] : infantry[1];
    }

    private static StatBreakdown stats(Stage st, int handle) {
        return Objects.requireNonNull(st.q().stats(handle, CorePaths.MELEE_HACK));
    }

    private static double attack(Stage st, int handle) {
        return stats(st, handle).result();
    }
}
