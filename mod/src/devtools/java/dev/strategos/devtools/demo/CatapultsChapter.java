package dev.strategos.devtools.demo;

import dev.strategos.core.protocol.AttackGround;
import dev.strategos.core.protocol.Move;
import dev.strategos.core.protocol.SetStance;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.shared.Stance;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.sim.DeployPhase;
import java.util.List;

/**
 * M14 (CMB-15, §1.3 item 4): three catapults travel packed, unpack to fire a volley into a clump of sixteen spearmen
 * (the splash hurts many at once), and pack again when told to move.
 */
final class CatapultsChapter implements DemoChapter {
    static final TemplateId CATAPULT = new TemplateId("strategos:unit/catapult");
    static final int CATAPULTS = 3;
    static final int CLUMP = 16;
    static final int HOME_DX = -40;
    static final int CLUMP_DX = 14;
    /** Hurt or dead spearmen that prove the splash: one shot never hurts this many, a volley does. */
    static final int SPLASHED = 4;

    @Override
    public String id() {
        return "catapults";
    }

    @Override
    public String title() {
        return "Catapults and splash";
    }

    @Override
    public List<String> groups() {
        return List.of("m14", "sieges");
    }

    @Override
    public void script(DemoScript s) {
        s.run(st -> st.match())
                .until("the match", 5, st -> true)
                .run(st -> {
                    st.units(CATAPULT, 0, HOME_DX, 0, CATAPULTS, 4);
                    st.units(Ids.INFANTRY, 1, CLUMP_DX, 0, CLUMP, 2.5);
                })
                .look(-14, 0, 90)
                .until(
                        "the catapults and the clump",
                        10,
                        st -> Fights.alive(st, 0, CATAPULT) == CATAPULTS && Fights.alive(st, 1, Ids.INFANTRY) == CLUMP)
                .run(st -> st.admin(new SetStance(UnitSet.of(st.handles(1, Ids.INFANTRY)), Stance.STAND_GROUND)))
                .say("Catapults travel packed, arms folded")
                .run(st -> Chapters.require(phase(st, DeployPhase.PACKED), "the catapults do not start packed"))
                .pause(6)
                .say("Ordered to fire, they come in range and unpack")
                .run(st -> st.admin(AttackGround.replace(
                        UnitSet.of(st.handles(0, CATAPULT)),
                        (int) Math.floor(st.x(CLUMP_DX)),
                        (int) Math.floor(st.q().unit(st.handles(0, CATAPULT)[0]).y()),
                        (int) Math.floor(st.z(0)))))
                .until("the arms up", 60, st -> phase(st, DeployPhase.UNPACKED))
                .say("The volley falls into the clump")
                .fast("the splash on the clump", 40, st -> splashed(st) >= SPLASHED)
                .say("One boulder hurts many: damage falls with range")
                .pause(10)
                .say("Told to move, they pack again first")
                .run(st -> st.admin(Move.replace(UnitSet.of(st.handles(0, CATAPULT)), st.at(HOME_DX, 0))))
                .until("the arms folded", 60, st -> phase(st, DeployPhase.PACKED))
                .say("Packed, they travel; unpacked, they only aim")
                .pause(6);
    }

    /** Whether every catapult of faction 0 is in {@code phase}. */
    static boolean phase(Stage st, DeployPhase phase) {
        int[] catapults = st.handles(0, CATAPULT);
        for (int h : catapults) {
            if (st.q().unit(h).deploy().phase() != phase) {
                return false;
            }
        }
        return catapults.length == CATAPULTS;
    }

    /** The spearmen hurt or dead. */
    static int splashed(Stage st) {
        return Fights.hurt(st, 1, Ids.INFANTRY) + CLUMP - Fights.alive(st, 1, Ids.INFANTRY);
    }
}
