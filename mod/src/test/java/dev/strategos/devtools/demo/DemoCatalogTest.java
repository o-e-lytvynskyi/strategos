package dev.strategos.devtools.demo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The demo's catalog: well-formed chapters, and the selection {@code -Pdemo} and {@code -Pdemo.skip} make. */
class DemoCatalogTest {
    private static final List<DemoChapter> ALL = DemoCatalog.CHAPTERS;

    @Test
    void everyChapterIsWellFormed() {
        Set<String> ids = new HashSet<>();
        for (DemoChapter c : ALL) {
            assertThat(c.id()).matches("[a-z][a-z0-9_-]*");
            assertThat(ids.add(c.id())).as("a second chapter %s", c.id()).isTrue();
            assertThat(c.version()).isPositive();
            assertThat(c.title()).isNotBlank().hasSizeLessThanOrEqualTo(40);
            assertThat(c.groups()).isNotEmpty();
            assertThat(c.groups().getFirst()).as("%s's milestone", c.id()).matches("m[0-9]+");
            DemoScript script = new DemoScript();
            c.script(script); // builds steps only: nothing runs before the director does
            assertThat(script.steps).as("%s's steps", c.id()).isNotEmpty();
        }
        for (DemoChapter c : ALL) {
            assertThat(c.groups()).as("%s's groups", c.id()).doesNotContainAnyElementsOf(ids);
        }
    }

    @Test
    void aSelectionTakesIdsAndGroupsInTheCatalogsOrder() {
        assertThat(DemoCatalog.pick(ALL, "all", "", Set.of())).isEqualTo(ALL);
        assertThat(ids(DemoCatalog.pick(ALL, "melee, crowd", "", Set.of()))).containsExactly("crowd", "melee");
        assertThat(DemoCatalog.pick(ALL, "m4", "", Set.of()))
                .isNotEmpty()
                .allMatch(c -> c.groups().contains("m4"));
        assertThat(ids(DemoCatalog.pick(ALL, "m3,crowd", "economy", Set.of()))).containsExactly("crowd");
    }

    @Test
    void m6IsSevenChaptersEachWithItsScriptAndAListedLine() {
        List<DemoChapter> m6 = DemoCatalog.pick(ALL, "m6", "", Set.of());
        assertThat(ids(m6)).containsExactly("research", "town", "fog", "raid", "siege", "tower", "notices");
        List<String> listed = DemoCatalog.describe(m6);
        assertThat(listed).hasSize(7);
        for (int k = 0; k < m6.size(); k++) {
            assertThat(listed.get(k)).contains(m6.get(k).id(), m6.get(k).title(), "m6");
        }
    }

    @Test
    void m9IsFiveChaptersInTheOrderOfTheSpecsScript() {
        List<DemoChapter> m9 = DemoCatalog.pick(ALL, "m9", "", Set.of());
        assertThat(ids(m9)).containsExactly("territory", "capture", "garrison_heal", "towers", "palisade");
        assertThat(m9).allMatch(c -> c.version() == 1 && c.groups().getFirst().equals("m9"));
    }

    @Test
    void m10IsNineChaptersInTheOrderOfTheSpecsScript() {
        List<DemoChapter> m10 = DemoCatalog.pick(ALL, "m10", "", Set.of());
        assertThat(ids(m10))
                .containsExactly(
                        "city", "tree", "healers", "veterans", "formations", "patrol", "hunt", "charge", "night");
        assertThat(m10).allMatch(c -> c.version() == 1 && c.groups().getFirst().equals("m10"));
        assertThat(m10).allMatch(c -> c.groups().size() >= 2);
        assertThat(ids(DemoCatalog.pick(ALL, "m10", "orders", Set.of()))).doesNotContain("formations", "patrol");
    }

    @Test
    void m11IsThreeChaptersTheComputersSecondBaseItsAttackPlanAndTheDefenceOfABase() {
        List<DemoChapter> m11 = DemoCatalog.pick(ALL, "m11", "", Set.of());
        assertThat(ids(m11)).containsExactly("expand", "plan", "defend");
        assertThat(m11).allMatch(c -> c.version() == 1 && c.groups().getFirst().equals("m11"));
        assertThat(m11).allMatch(c -> c.groups().contains("ai"));
        assertThat(DemoCatalog.describe(m11)).hasSize(3);
    }

    @Test
    void m13IsThreeChaptersTheOpenWorldTheMarchAndTheVisitor() {
        List<DemoChapter> m13 = DemoCatalog.pick(ALL, "m13", "", Set.of());
        assertThat(ids(m13)).containsExactly("open_world", "march", "visitor");
        assertThat(m13).allMatch(c -> c.version() == 1 && c.groups().getFirst().equals("m13"));
        assertThat(m13).allMatch(c -> c.groups().contains("open-world") && !c.fogged());
        assertThat(DemoCatalog.describe(m13)).hasSize(3);
        assertThat(ids(DemoCatalog.pick(ALL, "open-world", "march", Set.of())))
                .containsExactly("open_world", "visitor");
    }

    @Test
    void m8IsOneChapterInTheOrderOfTheSpecsScript() {
        List<DemoChapter> m8 = DemoCatalog.pick(ALL, "m8", "", Set.of());
        assertThat(ids(m8)).containsExactly("team_fog");
        assertThat(m8).allMatch(c -> c.version() == 1 && c.groups().getFirst().equals("m8"));
    }

    @Test
    void riverIsSelectableByIdAndEachM12Group() {
        for (String selection : List.of("river", "m12", "maps", "setup")) {
            assertThat(ids(DemoCatalog.pick(ALL, selection, "", Set.of()))).containsExactly("river");
        }
        assertThat(DemoCatalog.pick(ALL, "m12", "river", Set.of())).isEmpty();
    }

    @Test
    void m15IsThreeChaptersInTheOrderOfTheSpecsScript() {
        List<DemoChapter> m15 = DemoCatalog.pick(ALL, "m15", "", Set.of());
        assertThat(ids(m15)).containsExactly("m15_scenario", "m15_observer_fog", "m15_accessibility");
        assertThat(m15).allMatch(c -> c.version() == 1 && c.groups().getFirst().equals("m15"));
    }

    @Test
    void everyChapterRunsRevealedExceptFog() {
        assertThat(DemoStage.rules(false).revealMap()).isTrue();
        assertThat(DemoStage.rules(true).revealMap()).isFalse();
        assertThat(ALL.stream().filter(DemoChapter::fogged).map(DemoChapter::id))
                .containsExactly("fog", "night", "team_fog", "m15_observer_fog");
    }

    @Test
    void newLeavesOutWhatWasSeenAtItsVersion() {
        DemoChapter crowd = ALL.getFirst();
        Set<String> seen = Set.of(
                DemoCatalog.key(crowd), ALL.get(1).id() + " " + (ALL.get(1).version() - 1));
        List<DemoChapter> fresh = DemoCatalog.pick(ALL, "new", "", seen);
        assertThat(fresh).doesNotContain(crowd).contains(ALL.get(1)).hasSize(ALL.size() - 1);
    }

    @Test
    void anUnknownNameIsRefused() {
        assertThatThrownBy(() -> DemoCatalog.pick(ALL, "crowds", "", Set.of()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("crowds");
        assertThatThrownBy(() -> DemoCatalog.pick(ALL, "all", "nothing", Set.of()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void theSeenFileKeepsEachChapterOnce(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("sub").resolve("seen");
        DemoCatalog.markSeen(file, ALL.getFirst());
        DemoCatalog.markSeen(file, ALL.getFirst());
        DemoCatalog.markSeen(file, ALL.get(1));
        assertThat(Files.readAllLines(file))
                .containsExactly(DemoCatalog.key(ALL.getFirst()), DemoCatalog.key(ALL.get(1)));
        assertThat(DemoCatalog.seen(file)).hasSize(2);
    }

    private static List<String> ids(List<DemoChapter> chapters) {
        return chapters.stream().map(DemoChapter::id).toList();
    }
}
