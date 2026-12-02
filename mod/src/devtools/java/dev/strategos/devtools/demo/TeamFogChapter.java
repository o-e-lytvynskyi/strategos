package dev.strategos.devtools.demo;

import dev.strategos.core.protocol.Move;
import dev.strategos.core.protocol.UnitSet;
import java.util.List;

/** M8: scouting reveals enemy buildings; retreating leaves last-seen ghosts on the minimap under fog. */
final class TeamFogChapter implements DemoChapter {
    @Override
    public String id() {
        return "team_fog";
    }

    @Override
    public String title() {
        return "Multiplayer fog and building ghosts";
    }

    @Override
    public List<String> groups() {
        return List.of("m8", "vision", "ui");
    }

    @Override
    public boolean fogged() {
        return true;
    }

    @Override
    public void script(DemoScript s) {
        s.run(Stage::fogMatch)
                .run(st -> {
                    st.building(Ids.CIVIC_CENTRE, 0, -34, 0);
                    st.units(Ids.HORSEMAN, 0, -24, 0, 1, 0);
                    st.building(Ids.CIVIC_CENTRE, 1, 34, 0);
                    st.building(Ids.BARRACKS, 1, 20, 8);
                })
                .look(0, 0, 80)
                .until("both bases and the scout", 10, st -> st.handles(0, Ids.HORSEMAN).length == 1)
                .say("Unscouted enemy structures are absent from the minimap and entity tracker")
                .pause(4)
                .run(st -> ride(st, 16, 4))
                .until("scout spots the enemy base", 50, st -> scoutNear(st, 16, 4, 5))
                .say("Scouting records the enemy civic centre and barracks into building memory")
                .pause(4)
                .run(st -> ride(st, -24, 0))
                .until("scout returns home", 60, st -> scoutNear(st, -24, 0, 5))
                .say("After retreating into fog, last-seen building ghosts remain on the minimap until re-scouted")
                .pause(4);
    }

    private static void ride(Stage st, double dx, double dz) {
        st.admin(Move.replace(UnitSet.of(st.handles(0, Ids.HORSEMAN)), st.at(dx, dz)));
    }

    private static boolean scoutNear(Stage st, double dx, double dz, double radius) {
        return st.near(st.handles(0, Ids.HORSEMAN), dx, dz, radius) == 1;
    }
}
