package dev.strategos.devtools.demo;

import dev.strategos.core.shared.FactionSlot;
import java.util.List;

/**
 * M13: the owner's first minutes in a survival world, on a plot of the demo world. A small area is claimed, the screen
 * follows its pregeneration and page builds up to READY, an open skirmish with one computer player starts on it, and
 * the camera is sent past the area's edge, where the match's box stops it.
 */
final class OpenWorldChapter implements DemoChapter {
    /** Chunks a side: 10 x 10, inside the plot's 192 blocks. */
    static final int CHUNKS = 10;

    private static final String AREA = "demo_valley";

    @Override
    public String id() {
        return "open_world";
    }

    @Override
    public String title() {
        return "A match on a claimed valley";
    }

    @Override
    public List<String> groups() {
        return List.of("m13", "open-world");
    }

    @Override
    public void script(DemoScript s) {
        s.run(st -> st.claimArea(AREA, CHUNKS))
                .say("Claiming a valley of 10 x 10 chunks")
                .untilShowing("the area READY", 120, st -> st.areaReady(AREA), st -> st.areaProgress(AREA))
                .say("The area is READY: terrain captured, pages built")
                .run(st -> st.openSkirmish(AREA))
                .until("both sides on the area", 30, st -> sides(st))
                .look(0, 0, 90)
                .say("An open skirmish against one computer player")
                .pause(5)
                .say("The camera is sent past the area's edge")
                .look(400, 0, 90)
                .pause(4)
                .say("It stops at the edge of the match's box")
                .look(-400, 400, 90)
                .pause(4)
                .look(0, 0, 90)
                .say("Open world: the match runs on its area")
                .pause(3);
    }

    /** Both factions have their start: a civic centre and units. */
    static boolean sides(Stage st) {
        return st.q().unitHandlesOf(new FactionSlot(0)).length > 0
                && st.q().unitHandlesOf(new FactionSlot(1)).length > 0
                && !st.q().buildings().isEmpty();
    }
}
