package dev.strategos.devtools.demo;

import dev.strategos.core.protocol.Demolish;
import dev.strategos.core.protocol.RuleChange;
import dev.strategos.core.shared.TemplateId;
import java.util.List;
import java.util.Objects;

/**
 * M14 (MATCH-10, §1.3 item 2): the wonder victory's countdown. Each side raises a wonder; the banner at the top of the
 * screen counts down for each holder, and the rivals' count is red. A wonder pulled down cancels its countdown.
 */
final class WonderChapter implements DemoChapter {
    static final TemplateId WONDER = new TemplateId("strategos:building/wonder");
    static final int OWN_DX = -30;
    static final int RIVAL_DX = 30;
    static final int WONDER_DZ = 20;

    @Override
    public String id() {
        return "wonder";
    }

    @Override
    public String title() {
        return "The wonder countdown";
    }

    @Override
    public List<String> groups() {
        return List.of("m14", "victory");
    }

    @Override
    public void script(DemoScript s) {
        s.run(st -> {
                    st.match();
                })
                .until("the match", 5, st -> true)
                .run(st -> {
                    st.admin(new RuleChange("victory", "wonder"));
                    st.building(Ids.CIVIC_CENTRE, 0, OWN_DX, 0);
                    st.building(Ids.CIVIC_CENTRE, 1, RIVAL_DX, 0);
                })
                .look(0, 8, 95)
                .until(
                        "both centres",
                        10,
                        st -> Chapters.finished(st, 0, Ids.CIVIC_CENTRE) != null
                                && Chapters.finished(st, 1, Ids.CIVIC_CENTRE) != null)
                .say("Wonder victory: hold a finished wonder")
                .pause(6)
                .run(st -> st.building(WONDER, 0, OWN_DX, WONDER_DZ))
                .until("our wonder to stand", 10, st -> countdowns(st) == 1)
                .say("Our wonder is up: its countdown shows to all")
                .pause(12)
                .run(st -> st.building(WONDER, 1, RIVAL_DX, WONDER_DZ))
                .until("the rival's countdown", 10, st -> countdowns(st) == 2)
                .say("The rival's wonder starts its own, in red")
                .pause(12)
                .run(st -> st.order(
                        0,
                        new Demolish(Objects.requireNonNull(Chapters.finished(st, 0, WONDER))
                                .handle())))
                .until("our countdown to be cancelled", 10, st -> countdowns(st) == 1)
                .say("A wonder pulled down cancels its countdown")
                .pause(10);
    }

    private static int countdowns(Stage st) {
        return st.q().countdowns().size();
    }
}
