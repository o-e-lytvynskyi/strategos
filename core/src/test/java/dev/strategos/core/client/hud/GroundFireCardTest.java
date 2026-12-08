package dev.strategos.core.client.hud;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.client.input.Action;
import dev.strategos.core.client.input.ActionContext;
import dev.strategos.core.client.input.Binding;
import dev.strategos.core.client.input.DefaultBindings;
import dev.strategos.core.client.input.KeyCode;
import dev.strategos.core.client.input.Modifiers;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.Command;
import dev.strategos.core.shared.TemplateId;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.junit.jupiter.api.Test;

/** CMB-15: the card's attack-ground button, for a selection with a siege engine, and its rebindable key. */
class GroundFireCardTest {
    private static final TemplateSet SET = TemplateSet.builtin();
    private static final int CATAPULT = Objects.requireNonNull(SET.byId(new TemplateId("strategos:unit/catapult")))
            .netIndex();
    private static final int ARCHER = Objects.requireNonNull(SET.byId(new TemplateId("strategos:unit/archer")))
            .netIndex();
    private static final int RAM = Objects.requireNonNull(SET.byId(new TemplateId("strategos:unit/ram")))
            .netIndex();
    private static final int INFANTRY =
            Objects.requireNonNull(SET.byId(TemplateSet.INFANTRY)).netIndex();
    private static final int WORKER =
            Objects.requireNonNull(SET.byId(TemplateSet.WORKER)).netIndex();

    private static CommandCard card(List<Integer> units) {
        return CommandCard.of(
                new CommandCard.Input(
                        SET,
                        CommandCardTest.RESOURCES,
                        CommandCardResearchTest.faction(0, 0, List.of()),
                        units,
                        false,
                        List.of(),
                        false,
                        null,
                        null),
                null);
    }

    private static List<CommandCard.Button> ground(List<Integer> units) {
        return card(units).buttons().stream()
                .filter(b -> b.kind() == CommandCard.Kind.ATTACK_GROUND)
                .toList();
    }

    @Test
    void aCatapultAloneOrInAMixedSelectionShowsTheButtonInItsCell() {
        for (List<Integer> units :
                List.of(List.of(CATAPULT), List.of(CATAPULT, CATAPULT), List.of(INFANTRY, CATAPULT))) {
            assertThat(ground(units)).singleElement().satisfies(b -> {
                assertThat(b.slot()).isEqualTo(GroundFireCard.SLOT);
                assertThat(b.affordable()).isTrue();
            });
            assertThat(card(units).buttons())
                    .extracting(CommandCard.Button::slot)
                    .as("no two buttons in a cell")
                    .doesNotHaveDuplicates();
        }
    }

    @Test
    void theAbilityCapNeverReachesTheGroundCellWithOrWithoutTheStandingButtons() {
        for (boolean standing : new boolean[] {true, false}) {
            int cap = CommandCard.abilityCap(standing, true);
            for (int k = 0; k < cap; k++) {
                assertThat(CommandCard.abilitySlot(k))
                        .as("standing " + standing + ", ability " + k)
                        .isNotEqualTo(GroundFireCard.SLOT);
            }
        }
        assertThat(CommandCard.abilityCap(false, false)).isEqualTo(CommandCard.ABILITY_SLOT_COUNT);
    }

    @Test
    void unitsWithoutBothARangedAttackAndADeployShowNone() {
        for (int t : List.of(ARCHER, RAM, INFANTRY, WORKER)) {
            assertThat(ground(List.of(t))).as("template " + t).isEmpty();
        }
        assertThat(ground(List.of())).isEmpty();
        assertThat(GroundFireCard.canFire(SET, CATAPULT)).isTrue();
        assertThat(GroundFireCard.canFire(SET, ARCHER)).as("ranged, no deploy").isFalse();
        assertThat(GroundFireCard.canFire(SET, RAM)).isFalse();
        assertThat(GroundFireCard.canFire(SET, -1)).isFalse();
    }

    @Test
    void aClickArmsTheTargetingAndSendsNothingYetAndNeedsASelection() {
        CardController controller = new CardController();
        List<Command> sent = new ArrayList<>();
        CommandCard.Button button = ground(List.of(CATAPULT)).get(0);

        assertThat(controller.click(button, List.of(5), null, SET, sent::add).effect())
                .isEqualTo(CardController.Effect.GROUND);
        assertThat(controller.click(button, List.of(), null, SET, sent::add).effect())
                .isEqualTo(CardController.Effect.NONE);
        assertThat(sent).isEmpty();
    }

    @Test
    void theKeyIsBoundInRtsRebindableAndFreeOfEveryOther() {
        List<Binding> all = DefaultBindings.all();
        assertThat(all.stream().filter(b -> b.action() == Action.ATTACK_GROUND))
                .singleElement()
                .satisfies(b -> {
                    assertThat(b.context()).isEqualTo(ActionContext.RTS);
                    assertThat(b.rebindable()).isTrue();
                    assertThat(b.modifiers()).isEqualTo(Modifiers.NONE);
                    assertThat(b.key()).isEqualTo(KeyCode.key(KeyCode.APOSTROPHE));
                });
        assertThat(all.stream()
                        .filter(b -> b.key().equals(KeyCode.key(KeyCode.APOSTROPHE)) && b.modifiers() == 0)
                        .map(Binding::action))
                .containsExactly(Action.ATTACK_GROUND);
    }
}
