package dev.strategos.devtools.demo;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.sim.DeployPhase;
import java.util.List;
import java.util.Set;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * M14's demo chapters at L1 (T32): each runs to its end on {@link FakeStage}, the core's harness, and the state it ends
 * in is the mechanic it set out to show. A chapter that grants too little, orders the wrong target or waits on what
 * never happens fails here, not in the window.
 */
class M14ChaptersTest {
    @BeforeAll
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap(); // the lake chapter names water
    }

    @Test
    void theCatalogHoldsTheM14ChaptersInTheOrderOfTheDemoScript() {
        List<DemoChapter> m14 = DemoCatalog.pick(DemoCatalog.CHAPTERS, "m14", "", Set.of());
        assertThat(m14.stream().map(DemoChapter::id))
                .containsExactly("lakeside", "wonder", "market", "catapults", "walls", "hero", "sacred_site");
        for (DemoChapter c : m14) {
            assertThat(c.groups().getFirst()).isEqualTo("m14");
        }
    }

    @Test
    void theLakesideBoatFishesTheTransportLandsItsSquadAndTheWarshipsFight() {
        FakeStage st = FakeStage.run(new LakesideChapter());
        assertThat(st.gathered(0, "food")).as("the catch reached the dock").isPositive();
        assertThat(st.near(st.handles(0, Ids.INFANTRY), LakesideChapter.LANDING_DX, LakesideChapter.LANDING_DZ, 10))
                .as("the squad on the far shore")
                .isEqualTo(LakesideChapter.SQUAD);
        assertThat(st.q().garrisonOccupants(st.handles(0, LakesideChapter.TRANSPORT)[0]))
                .as("the hull is empty")
                .isEmpty();
        assertThat(Fights.hurt(st, 0, LakesideChapter.WARSHIP)
                        + Fights.hurt(st, 1, LakesideChapter.WARSHIP)
                        + 2
                        - Fights.alive(st, 0, LakesideChapter.WARSHIP)
                        - Fights.alive(st, 1, LakesideChapter.WARSHIP))
                .as("the duel drew blood")
                .isPositive();
    }

    @Test
    void theWonderChapterStartsTwoCountdownsAndCancelsOursWhenTheWonderFalls() {
        FakeStage st = FakeStage.run(new WonderChapter());
        assertThat(st.q().countdowns()).as("only the rival's runs").hasSize(1);
        assertThat(st.q().countdowns().getFirst().holder()).isEqualTo(1);
        assertThat(Chapters.finished(st, 0, WonderChapter.WONDER)).isNull();
    }

    @Test
    void theMarketChapterBanksTradersIronMovesThePriceAndTrainsASheep() {
        FakeStage st = FakeStage.run(new MarketChapter());
        var treasury = st.q().treasury(new FactionSlot(0));
        assertThat(treasury.traded().get(Chapters.index(st, "iron"))).isGreaterThanOrEqualTo(MarketChapter.TWO_TRIPS);
        assertThat(treasury.prices().get(Chapters.index(st, "wood"))).isLessThan(1000);
        assertThat(treasury.prices().get(Chapters.index(st, "iron"))).isGreaterThan(1000);
        assertThat(Fights.alive(st, Ids.GAIA, Ids.SHEEP)).isPositive();
    }

    @Test
    void theCatapultsChapterUnpacksToSplashTheClumpAndPacksAgain() {
        FakeStage st = FakeStage.run(new CatapultsChapter());
        assertThat(CatapultsChapter.splashed(st)).isGreaterThanOrEqualTo(CatapultsChapter.SPLASHED);
        assertThat(CatapultsChapter.phase(st, DeployPhase.PACKED)).isTrue();
    }

    @Test
    void theWallsChapterPutsSpearmenOnTheTopAndHurtsTheWallWithSiege() {
        FakeStage st = FakeStage.run(new WallsChapter());
        assertThat(WallsChapter.wallHurt(st)).isTrue();
        assertThat(st.q().gateDoors()).hasSize(1);
    }

    @Test
    void theHeroChapterEndsWithTheCryRunOutAndTheHeroAway() {
        FakeStage st = FakeStage.run(new HeroChapter());
        assertThat(st.handles(0, HeroChapter.HERO)).hasSize(1);
        assertThat(st.q().unit(st.handles(0, HeroChapter.HERO)[0]).x()).isGreaterThan(st.x(-20) + HeroChapter.RING);
    }

    @Test
    void theSacredSiteChapterEndsWithTheSiteOursAndPayingIron() {
        FakeStage st = FakeStage.run(new SacredSiteChapter());
        assertThat(SacredSiteChapter.ours(st)).isTrue();
        assertThat(st.q().siteCount()).isEqualTo(1);
    }
}
