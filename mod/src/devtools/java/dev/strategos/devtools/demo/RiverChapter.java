package dev.strategos.devtools.demo;

import dev.strategos.core.content.MapGeneration;
import dev.strategos.core.content.StartSlot;
import dev.strategos.core.protocol.FullSetup;
import dev.strategos.core.protocol.Move;
import dev.strategos.core.protocol.SkirmishSetup;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.shared.Victory;
import dev.strategos.core.sim.build.BuildingStore;
import java.util.List;
import java.util.Optional;

/** M12: four towns on both banks of an imported seeded River map. */
final class RiverChapter implements DemoChapter {
    private static final int SIZE = 256;
    private static final long SEED = 17;
    private static final int PREPARE_TICKS = 60 * 20;
    private static final int SCOUT_DX = 10;
    private static final int SCOUT_DZ = 8;

    @Override
    public String id() {
        return "river";
    }

    @Override
    public String title() {
        return "A seeded River map";
    }

    @Override
    public List<String> groups() {
        return List.of("m12", "maps", "setup");
    }

    @Override
    public void script(DemoScript s) {
        s.run(st -> st.startGeneratedMatch(setup()));
        s.steps.add((st, tick) -> {
            if (st.generatedMatchReady()) {
                return true;
            }
            if (tick >= PREPARE_TICKS) {
                throw new IllegalStateException("River did not finish generation and import within 60 s");
            }
            return false;
        });
        s.look(0, 0, 100)
                .until("four towns and a scout", 8, RiverChapter::townsReady)
                .say("Seed " + SEED + ": four starts across two riverbanks")
                .pause(6);
        town(s, 2, "The second town on the western bank");
        town(s, 1, "Across the river, the southern town");
        town(s, 3, "The eastern bank has a northern town too");
        town(s, 0, "Back to our town on the western bank");
        s.say("Our scout rides out from town")
                .run(st -> {
                    StartSlot start = start(st, 0);
                    st.order(
                            0,
                            Move.replace(
                                    UnitSet.of(st.handles(0, Ids.HORSEMAN)),
                                    st.at(offsetX(st, start) + SCOUT_DX, offsetZ(st, start) + SCOUT_DZ)));
                })
                .until("scout at the edge of town", 12, RiverChapter::scoutArrived)
                .pause(4);
    }

    private static FullSetup setup() {
        var level = SkirmishSetup.Level.NORMAL;
        var base = new SkirmishSetup(
                SkirmishSetup.TEAM_SKIRMISH,
                level,
                SkirmishSetup.StartResources.MAP,
                SkirmishSetup.DEFAULT_POPULATION,
                SkirmishSetup.Visibility.REVEALED);
        var computer = new FullSetup.AiChoice(level, Optional.empty());
        return new FullSetup(
                base,
                FullSetup.MapKind.RIVER,
                SIZE,
                SEED,
                MapGeneration.CURRENT_VERSION,
                4,
                Victory.NONE,
                List.of(0, 1, 2, 3),
                List.of(computer, computer, computer));
    }

    private static boolean townsReady(Stage st) {
        for (int faction = 0; faction < 4; faction++) {
            if (st.buildings(faction, Ids.CIVIC_CENTRE).stream().noneMatch(b -> b.state() == BuildingStore.COMPLETE)) {
                return false;
            }
        }
        return st.handles(0, Ids.HORSEMAN).length > 0;
    }

    private static void town(DemoScript s, int faction, String narration) {
        s.run(st -> {
                    StartSlot start = start(st, faction);
                    DemoDirector.look(new DemoScript.Look(
                            st.centre().getX() + offsetX(st, start), st.centre().getZ() + offsetZ(st, start), 51));
                })
                .say(narration)
                .pause(5);
    }

    private static StartSlot start(Stage st, int faction) {
        return st.q().config().starts().get(faction);
    }

    private static double offsetX(Stage st, StartSlot start) {
        return start.x() + 0.5 - st.x(0);
    }

    private static double offsetZ(Stage st, StartSlot start) {
        return start.z() + 0.5 - st.z(0);
    }

    static boolean scoutArrived(Stage st) {
        StartSlot start = start(st, 0);
        return st.near(st.handles(0, Ids.HORSEMAN), offsetX(st, start) + SCOUT_DX, offsetZ(st, start) + SCOUT_DZ, 3)
                > 0;
    }
}
