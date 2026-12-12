package dev.strategos.core.client.hud;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.client.input.Action;
import dev.strategos.core.client.input.ActionContext;
import dev.strategos.core.client.input.Binding;
import dev.strategos.core.client.input.DefaultBindings;
import dev.strategos.core.client.input.Modifiers;
import dev.strategos.core.client.model.ClientMatchModel;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.Command;
import dev.strategos.core.protocol.RelicState;
import dev.strategos.core.protocol.WireCodec;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.junit.jupiter.api.Test;

/** MATCH-10: the card's pick-up button, offered to infantry in a match with relics, and its rebindable key. */
class PickUpCardTest {
    private static final TemplateSet SET = TemplateSet.builtin();
    private static final int INFANTRY =
            Objects.requireNonNull(SET.byId(TemplateSet.INFANTRY)).netIndex();
    private static final int WORKER =
            Objects.requireNonNull(SET.byId(TemplateSet.WORKER)).netIndex();

    private static CommandCard card(List<Integer> units, boolean relics) {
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
                        null,
                        Map.of(),
                        0,
                        relics),
                null);
    }

    private static List<CommandCard.Button> pick(List<Integer> units, boolean relics) {
        return card(units, relics).buttons().stream()
                .filter(b -> b.kind() == CommandCard.Kind.PICK_UP)
                .toList();
    }

    @Test
    void onlyInfantryInAMatchWithRelicsShowTheButtonInAFreeTopRowCell() {
        for (List<Integer> units : List.of(List.of(INFANTRY), List.of(INFANTRY, INFANTRY), List.of(WORKER, INFANTRY))) {
            assertThat(pick(units, true)).as("%s", units).singleElement().satisfies(b -> {
                assertThat(b.slot()).isBetween(0, CommandCard.COLUMNS - 1);
                assertThat(b.affordable()).isTrue();
            });
            assertThat(card(units, true).buttons())
                    .extracting(CommandCard.Button::slot)
                    .as("no two buttons in a cell")
                    .doesNotHaveDuplicates();
            assertThat(pick(units, false)).as("no relics: none").isEmpty();
        }
        assertThat(pick(List.of(WORKER), true)).isEmpty();
        assertThat(pick(List.of(), true)).isEmpty();
        assertThat(PickUpCard.canCarry(SET, INFANTRY)).isTrue();
        assertThat(PickUpCard.canCarry(SET, WORKER)).isFalse();
        assertThat(PickUpCard.canCarry(SET, -1)).isFalse();
    }

    @Test
    void aClickAsksTheScreenToPickUpAndSendsNothingItselfAndNeedsASelection() {
        CardController controller = new CardController();
        List<Command> sent = new ArrayList<>();
        CommandCard.Button button = pick(List.of(INFANTRY), true).get(0);
        assertThat(controller.click(button, List.of(5), null, SET, sent::add).effect())
                .isEqualTo(CardController.Effect.PICK_UP);
        assertThat(controller.click(button, List.of(), null, SET, sent::add).effect())
                .isEqualTo(CardController.Effect.NONE);
        assertThat(sent).isEmpty();
    }

    @Test
    void theKeyIsShiftPInRtsAndRebindable() {
        assertThat(DefaultBindings.all().stream().filter(b -> b.action() == Action.PICK_UP))
                .singleElement()
                .satisfies((Binding b) -> {
                    assertThat(b.context()).isEqualTo(ActionContext.RTS);
                    assertThat(b.rebindable()).isTrue();
                    assertThat(b.modifiers()).isEqualTo(Modifiers.SHIFT);
                });
    }

    @Test
    void theModelKeepsTheNewestRelicsOfTheJoinedMatchOnly() {
        ClientMatchModel model = new ClientMatchModel();
        RelicState first = new RelicState(7, 10, List.of(new RelicState.Entry(0, RelicState.GROUND, 0, 5, 2, 6)));
        RelicState later = new RelicState(7, 20, List.of(new RelicState.Entry(0, RelicState.CARRIED, 9, 6, 2, 6)));
        model.accept(WireCodec.decode(RelicState.WIRE, WireCodec.encode(RelicState.WIRE, later)), 7);
        model.accept(first, 7);
        assertThat(model.relics()).as("an older state is dropped").isEqualTo(later.relics());
        assertThat(model.relicOnGround())
                .as("the newest has none on the ground")
                .isFalse();
        model.accept(new RelicState(7, 25, first.relics()), 7);
        assertThat(model.relicOnGround()).isTrue();
        model.accept(new RelicState(7, 26, later.relics()), 7);
        assertThat(model.relicOnGround()).isFalse();
        model.accept(new RelicState(8, 30, List.of()), 7);
        assertThat(model.relics()).as("another match's is dropped").isEqualTo(later.relics());
        model.clear();
        assertThat(model.relics()).isEmpty();
        assertThat(model.relicOnGround()).isFalse();
    }

    @Test
    void onlyTheNearestFreeCarrierIsSentTheTieGoesToTheLowestHandleAndACarryingUnitIsPassedOver() {
        List<PickUpCard.Carrier> carriers = List.of(
                new PickUpCard.Carrier(9, 10, 10),
                new PickUpCard.Carrier(4, 10, 20),
                new PickUpCard.Carrier(7, 50, 50));
        List<RelicState.Entry> relics = List.of(
                new RelicState.Entry(0, RelicState.GROUND, 0, 10, 0, 14),
                new RelicState.Entry(1, RelicState.GROUND, 0, 60, 0, 60),
                new RelicState.Entry(2, RelicState.CARRIED, 7, 50, 0, 50));
        assertThat(PickUpCard.nearest(carriers, relics))
                .as("unit 9 is 4 from relic 0")
                .isEqualTo(new PickUpCard.Choice(9, 0));
        assertThat(PickUpCard.nearest(
                        List.of(new PickUpCard.Carrier(9, 10, 10), new PickUpCard.Carrier(4, 10, 18)), relics))
                .as("a tie of distance goes to the lowest handle")
                .isEqualTo(new PickUpCard.Choice(4, 0));
        assertThat(PickUpCard.nearest(List.of(new PickUpCard.Carrier(7, 50, 50)), relics))
                .as("unit 7 already carries a relic")
                .isNull();
        assertThat(PickUpCard.nearest(List.of(), relics)).isNull();
        assertThat(PickUpCard.nearest(carriers, List.of(relics.get(2))))
                .as("none on the ground")
                .isNull();
    }
}
