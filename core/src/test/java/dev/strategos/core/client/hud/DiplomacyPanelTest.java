package dev.strategos.core.client.hud;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.protocol.FactionPresentation;
import dev.strategos.core.protocol.FactionState;
import dev.strategos.core.protocol.MatchJoin;
import dev.strategos.core.protocol.MatchPresentation;
import dev.strategos.core.protocol.PlayerAuthority;
import dev.strategos.core.protocol.SetRelation;
import dev.strategos.core.protocol.Tribute;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.PlayerSlot;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** The diplomacy panel's model (MATCH-11, M14 T18): relations from the authority's masks, clicks as commands, read-only when locked. */
class DiplomacyPanelTest {
    private static final List<String> RESOURCES = List.of("food", "wood", "stone", "iron");
    private static final PlayerSlot P1 = new PlayerSlot(1);

    /** Faction 1 is the viewer in a four-faction match: 0 its ally, 2 neutral, 3 hostile. */
    private static MatchJoin joined() {
        var authority = new PlayerAuthority(7, P1, 10, 1, 0b0010, 0b0011, 0b0100, true, 0b0001, 0b1000);
        return new MatchJoin(7, 0, 0, 0, 48, 48, 0, 31, 4, P1, "{}", authority);
    }

    /** The same relations in a locked match: no matrix, so no stances of one's own. */
    private static MatchJoin locked() {
        var authority = new PlayerAuthority(7, P1, 10, 1, 0b0010, 0b0011, 0b0100);
        return new MatchJoin(7, 0, 0, 0, 48, 48, 0, 31, 4, P1, "{}", authority);
    }

    private static MatchPresentation view() {
        return new MatchPresentation(
                7,
                1,
                FactionPresentation.legacy(4),
                List.of(
                        new MatchPresentation.Participant(new PlayerSlot(0), 0, "Ann", true),
                        new MatchPresentation.Participant(P1, 1, "Me", true),
                        new MatchPresentation.Participant(new PlayerSlot(2), 2, "Cy", true)));
    }

    private static FactionState stock(long... thousandths) {
        var list = java.util.Arrays.stream(thousandths).boxed().toList();
        return new FactionState(7, 1, 10, list, list, list, 0, 0, 0, java.util.Collections.nCopies(list.size(), 0));
    }

    private static DiplomacyPanel.Button button(
            DiplomacyPanel panel, FactionState f, DiplomacyPanel.Kind kind, int row, int arg) {
        return panel.buttons(f).stream()
                .filter(b -> b.kind() == kind && b.row() == row && b.arg() == arg)
                .findFirst()
                .orElseThrow();
    }

    @Test
    void theRowsAreTheOtherFactionsWithTheirNamesAndRelationsFromTheMasks() {
        var panel = DiplomacyPanel.of(joined(), view(), RESOURCES, 0);
        assertThat(panel.own()).isEqualTo(1);
        assertThat(panel.rows()).extracting(DiplomacyPanel.Row::faction).containsExactly(0, 2, 3);
        assertThat(panel.rows()).extracting(DiplomacyPanel.Row::name).containsExactly("Ann", "Cy", "Faction 4");
        assertThat(panel.rows())
                .extracting(DiplomacyPanel.Row::relation)
                .containsExactly(
                        DiplomacyPanel.Relation.ALLY, DiplomacyPanel.Relation.NEUTRAL, DiplomacyPanel.Relation.ENEMY);
    }

    @Test
    void anOpenMatchHighlightsTheViewersOwnStanceWhileTheRelationIsShownSeparately() {
        // faction 0 declared war on the viewer, who still says ALLY to it: the relation is war, the stance ally
        var authority = new PlayerAuthority(7, P1, 10, 1, 0b0010, 0b0010, 0, true, 0b0001, 0b1000);
        var join = new MatchJoin(7, 0, 0, 0, 48, 48, 0, 31, 4, P1, "{}", authority);
        var panel = DiplomacyPanel.of(join, view(), RESOURCES, 0);
        assertThat(panel.open()).isTrue();
        var first = panel.rows().get(0);
        assertThat(first.relation()).isEqualTo(DiplomacyPanel.Relation.ENEMY);
        assertThat(first.stance()).isEqualTo(DiplomacyPanel.Relation.ALLY);
        FactionState f = stock(1_000, 0, 0, 0);
        assertThat(button(panel, f, DiplomacyPanel.Kind.RELATE, 0, SetRelation.ALLY)
                        .on())
                .isTrue();
        assertThat(button(panel, f, DiplomacyPanel.Kind.RELATE, 0, SetRelation.ENEMY)
                        .on())
                .isFalse();
        var second = panel.rows().get(1); // faction 2: not named in either stance mask: the viewer says NEUTRAL
        assertThat(second.stance()).isEqualTo(DiplomacyPanel.Relation.NEUTRAL);
        assertThat(button(panel, f, DiplomacyPanel.Kind.RELATE, 1, SetRelation.NEUTRAL)
                        .on())
                .isTrue();
        assertThat(panel.rows().get(2).stance()).isEqualTo(DiplomacyPanel.Relation.ENEMY);
    }

    @Test
    void aLockedMatchShowsTheImpliedStanceReadOnly() {
        var panel = DiplomacyPanel.of(locked(), view(), RESOURCES, 0);
        assertThat(panel.open()).isFalse();
        assertThat(panel.rows())
                .extracting(DiplomacyPanel.Row::stance)
                .containsExactly(
                        DiplomacyPanel.Relation.ALLY, DiplomacyPanel.Relation.NEUTRAL, DiplomacyPanel.Relation.ENEMY);
        FactionState f = stock(1_000, 0, 0, 0);
        assertThat(button(panel, f, DiplomacyPanel.Kind.RELATE, 0, SetRelation.ALLY)
                        .on())
                .isTrue();
    }

    @Test
    void aDefeatedFactionTakesNeitherTributeNorStances() {
        var panel = DiplomacyPanel.of(joined(), view(), RESOURCES, 0, 0, 10, f -> f == 0);
        FactionState rich = stock(9_000_000, 0, 0, 0);
        assertThat(panel.rows().get(0).defeated()).isTrue();
        assertThat(button(panel, rich, DiplomacyPanel.Kind.TRIBUTE, 0, 0).enabled())
                .isFalse();
        assertThat(button(panel, rich, DiplomacyPanel.Kind.RELATE, 0, SetRelation.ENEMY)
                        .enabled())
                .isFalse();
        assertThat(button(panel, rich, DiplomacyPanel.Kind.TRIBUTE, 1, 0).enabled())
                .isTrue();
        assertThat(panel.press(button(panel, rich, DiplomacyPanel.Kind.TRIBUTE, 0, 0), rich, false))
                .isEmpty();
    }

    @Test
    void fifteenRivalsFitA320By240ScreenAndEveryRowIsReachableByScrolling() {
        PlayerSlot me = new PlayerSlot(0);
        var authority = new PlayerAuthority(7, me, 10, 0, 0b1, 0xFFFF, 0, true, 0xFFFE, 0);
        var join = new MatchJoin(7, 0, 0, 0, 48, 48, 0, 31, 16, me, "{}", authority);
        var many = List.of("food", "wood", "stone", "iron", "gold", "a", "b", "c", "d", "e");
        FactionState rich = stock(9_000_000, 9_000_000, 9_000_000, 9_000_000, 1, 1, 1, 1, 1, 1);
        int screenW = 320;
        int screenH = 240;
        int top = 40;
        int page = DiplomacyPanel.fit(screenH, top);
        var first = DiplomacyPanel.of(join, view(), many, 0, 0, page, f -> false);
        assertThat(first.rows()).hasSize(15);
        assertThat(page).as("a page of rows").isBetween(5, 14);
        java.util.Set<Integer> reached = new java.util.TreeSet<>();
        for (int scroll = 0; scroll <= first.maxScroll(); scroll++) {
            var panel = first.withScroll(scroll);
            assertThat(panel.scroll()).isEqualTo(scroll);
            int left = panel.left(screenW);
            assertThat(left).isGreaterThanOrEqualTo(0);
            assertThat(left + panel.width()).isLessThanOrEqualTo(screenW);
            assertThat(top + panel.height()).isLessThanOrEqualTo(screenH);
            for (var b : panel.buttons(rich)) {
                HudRect r = panel.rect(b, left, top);
                assertThat(r.x()).as(b.toString()).isGreaterThanOrEqualTo(0);
                assertThat(r.y()).isGreaterThanOrEqualTo(0);
                assertThat(r.right()).isLessThanOrEqualTo(screenW);
                assertThat(r.bottom()).isLessThanOrEqualTo(screenH);
                assertThat(panel.buttonAt(rich, left, top, r.x() + 1, r.y() + 1))
                        .contains(b);
                if (b.kind() == DiplomacyPanel.Kind.TRIBUTE) {
                    reached.add(panel.rows().get(b.row()).faction());
                    assertThat(panel.press(b, rich, false)).isPresent();
                }
            }
        }
        assertThat(reached)
                .as("every rival's tribute button is reachable")
                .hasSize(15)
                .doesNotContain(0);
        assertThat(first.withScroll(999).scroll()).isEqualTo(first.maxScroll());
        assertThat(first.withScroll(-4).scroll()).isZero();
    }

    @Test
    void anObserverHasNoRowsAndNoButtons() {
        var observer = new MatchJoin(
                7,
                0,
                0,
                0,
                48,
                48,
                0,
                31,
                4,
                PlayerSlot.ADMIN,
                "{}",
                new PlayerAuthority(7, PlayerSlot.ADMIN, 1, -1, 0, 0));
        var panel = DiplomacyPanel.of(observer, view(), RESOURCES, 0);
        assertThat(panel.rows()).isEmpty();
        assertThat(panel.buttons(stock(5_000, 5_000, 5_000, 5_000))).isEmpty();
        assertThat(DiplomacyPanel.of(null, null, RESOURCES, 0).rows()).isEmpty();
    }

    @Test
    void anOpenMatchSendsTheStanceItsButtonNamesTowardTheRowsFaction() {
        var panel = DiplomacyPanel.of(joined(), view(), RESOURCES, 0);
        FactionState f = stock(1_000, 0, 0, 0);
        assertThat(button(panel, f, DiplomacyPanel.Kind.RELATE, 0, SetRelation.ALLY)
                        .on())
                .as("the ally's own stance is the one in force")
                .isTrue();
        assertThat(button(panel, f, DiplomacyPanel.Kind.RELATE, 0, SetRelation.ENEMY)
                        .on())
                .isFalse();
        for (int row = 0; row < 3; row++) {
            for (int stance : new int[] {SetRelation.ALLY, SetRelation.NEUTRAL, SetRelation.ENEMY}) {
                var b = button(panel, f, DiplomacyPanel.Kind.RELATE, row, stance);
                assertThat(b.enabled()).isTrue();
                int faction = panel.rows().get(row).faction();
                assertThat(panel.press(b, f, false))
                        .contains(new SetRelation(new FactionSlot(1), new FactionSlot(faction), stance));
            }
        }
    }

    @Test
    void aLockedMatchIsReadOnlyForStancesButTributeToTeammatesStillWorks() {
        var panel = DiplomacyPanel.of(locked(), view(), RESOURCES, 0);
        FactionState f = stock(500_000, 0, 0, 0);
        for (var b : panel.buttons(f)) {
            if (b.kind() == DiplomacyPanel.Kind.RELATE) {
                assertThat(b.enabled()).isFalse();
                assertThat(panel.press(b, f, false)).isEmpty();
            }
        }
        assertThat(panel.press(button(panel, f, DiplomacyPanel.Kind.TRIBUTE, 0, 0), f, false))
                .contains(new Tribute(new FactionSlot(1), new FactionSlot(0), 0, 100));
    }

    @Test
    void aClickGivesAHundredShiftFiveHundredCappedToTheStockAndNeverToAnEnemy() {
        var panel = DiplomacyPanel.of(joined(), view(), RESOURCES, 3);
        FactionState rich = stock(0, 0, 0, 1_200_000);
        var ally = button(panel, rich, DiplomacyPanel.Kind.TRIBUTE, 0, 3);
        var neutral = button(panel, rich, DiplomacyPanel.Kind.TRIBUTE, 1, 3);
        var enemy = button(panel, rich, DiplomacyPanel.Kind.TRIBUTE, 2, 3);
        assertThat(panel.press(ally, rich, false))
                .contains(new Tribute(new FactionSlot(1), new FactionSlot(0), 3, 100));
        assertThat(panel.press(neutral, rich, true))
                .contains(new Tribute(new FactionSlot(1), new FactionSlot(2), 3, 500));
        assertThat(enemy.enabled()).as("tribute is refused to an enemy").isFalse();
        assertThat(panel.press(enemy, rich, false)).isEmpty();

        FactionState poor = stock(0, 0, 0, 230_999); // 230 whole units
        assertThat(DiplomacyPanel.give(poor, 3, false)).isEqualTo(100);
        assertThat(DiplomacyPanel.give(poor, 3, true)).as("capped to the stock").isEqualTo(230);
        assertThat(panel.press(ally, poor, true)).contains(new Tribute(new FactionSlot(1), new FactionSlot(0), 3, 230));
        FactionState crumbs = stock(0, 0, 0, 999);
        assertThat(button(panel, crumbs, DiplomacyPanel.Kind.TRIBUTE, 0, 3).enabled())
                .as("less than a unit")
                .isFalse();
        assertThat(panel.press(ally, crumbs, false)).isEmpty();
        assertThat(DiplomacyPanel.give(null, 3, false)).isZero();
    }

    @Test
    void thePickersChooseTheResourceTheTributeGives() {
        var panel = DiplomacyPanel.of(joined(), view(), RESOURCES, 0);
        FactionState f = stock(9_000_000, 9_000_000, 9_000_000, 9_000_000);
        var pick = button(panel, f, DiplomacyPanel.Kind.PICK, -1, 2);
        assertThat(pick.on()).isFalse();
        assertThat(panel.press(pick, f, false)).isEmpty();
        var wood = panel.withPicked(2);
        assertThat(button(wood, f, DiplomacyPanel.Kind.PICK, -1, 2).on()).isTrue();
        assertThat(wood.press(button(wood, f, DiplomacyPanel.Kind.TRIBUTE, 0, 2), f, false))
                .contains(new Tribute(new FactionSlot(1), new FactionSlot(0), 2, 100));
        assertThat(panel.withPicked(99).picked()).isEqualTo(3);
    }

    @Test
    void aClickAtAButtonsRectangleFindsThatButtonAndNoOtherPoint() {
        var panel = DiplomacyPanel.of(joined(), view(), RESOURCES, 0);
        FactionState f = stock(1_000_000, 0, 0, 0);
        int left = 40;
        int top = 30;
        for (var b : panel.buttons(f)) {
            HudRect r = panel.rect(b, left, top);
            assertThat(panel.buttonAt(f, left, top, r.x() + r.width() / 2.0, r.y() + r.height() / 2.0))
                    .as(b.toString())
                    .contains(b);
        }
        assertThat(panel.buttonAt(f, left, top, left - 1, top - 1)).isEqualTo(Optional.empty());
        var rects = panel.buttons(f).stream().map(b -> panel.rect(b, left, top)).toList();
        for (int i = 0; i < rects.size(); i++) {
            for (int j = i + 1; j < rects.size(); j++) {
                assertThat(rects.get(i).overlaps(rects.get(j)))
                        .as("%d and %d", i, j)
                        .isFalse();
            }
            assertThat(rects.get(i).right()).isLessThanOrEqualTo(left + panel.width());
            assertThat(rects.get(i).bottom()).isLessThanOrEqualTo(top + panel.height());
        }
    }
}
