package dev.strategos.devtools.demo;

import dev.strategos.core.protocol.RuleChange;
import dev.strategos.core.protocol.SpawnSites;
import java.util.List;

/**
 * M14 (MATCH-15, §1.3 item 6): a sacred site, a beacon on an iron pad, neutral at first. Three spearmen stand beside it
 * until it is theirs: the glass over the beacon takes their colour and the site pays iron.
 */
final class SacredSiteChapter implements DemoChapter {
    static final int SPEARMEN = 3;

    @Override
    public String id() {
        return "sacred_site";
    }

    @Override
    public String title() {
        return "A sacred site taken";
    }

    @Override
    public List<String> groups() {
        return List.of("m14", "victory");
    }

    @Override
    public void script(DemoScript s) {
        s.run(st -> st.match())
                .until("the match", 5, st -> true)
                .run(st -> {
                    st.admin(new RuleChange("victory", "sites"));
                    st.admin(new SpawnSites(
                            List.of(new SpawnSites.Cell((int) Math.floor(st.x(0)), (int) Math.floor(st.z(0)))), 0));
                })
                .look(0, 0, 40)
                .until("the site to stand", 10, st -> st.q().siteCount() == 1)
                .say("A sacred site: a beacon on an iron pad")
                .pause(10)
                .run(st -> st.units(Ids.INFANTRY, 0, 0, 5, SPEARMEN, 1.5))
                .say("Our spearmen stand beside it")
                .fast("the site to turn ours", 60, SacredSiteChapter::ours)
                .say("The glass over the beacon takes our colour")
                .pause(16)
                .fast(
                        "the first iron paid",
                        60,
                        st -> st.q()
                                        .treasury(new dev.strategos.core.shared.FactionSlot(0))
                                        .sited()
                                        .get(Chapters.index(st, "iron"))
                                > 0)
                .say("An owned site pays iron every two seconds")
                .pause(8);
    }

    /** Whether a stained glass block is claimed over a beacon: the site has an owner. */
    static boolean ours(Stage st) {
        return st.q().worldClaims().stream().anyMatch(e -> e.state().endsWith("_stained_glass"));
    }
}
