package dev.strategos.core.client.hud;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.Command;
import dev.strategos.core.protocol.RejectReason;
import dev.strategos.core.protocol.UnitDetail;
import dev.strategos.core.shared.TemplateId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.junit.jupiter.api.Test;

/** UNIT-08 (M14 T23): the unload button of a loaded transport, its click, and the panel's cargo and refusals. */
class CarrierCardTest {
    private static final TemplateSet SET = TemplateSet.builtin();
    private static final int INFANTRY =
            Objects.requireNonNull(SET.byId(TemplateSet.INFANTRY)).netIndex();
    private static final int TRANSPORT = Objects.requireNonNull(SET.byId(new TemplateId("strategos:unit/transport")))
            .netIndex();

    private static CommandCard card(List<Integer> templates) {
        return CommandCard.of(
                new CommandCard.Input(
                        SET,
                        CommandCardTest.RESOURCES,
                        CommandCardResearchTest.faction(0, 0, List.of()),
                        templates,
                        false,
                        List.of(),
                        false,
                        null,
                        null,
                        Map.of(),
                        0),
                null);
    }

    private static CommandCard with(
            List<Integer> handles, Map<Integer, Integer> templates, Map<Integer, Integer> cargo) {
        return CarrierCard.with(
                card(handles.stream().map(templates::get).toList()),
                SET,
                handles,
                h -> templates.getOrDefault(h, -1),
                h -> cargo.getOrDefault(h, -1));
    }

    private static long unloads(CommandCard c) {
        return c.buttons().stream()
                .filter(b -> b.kind() == CommandCard.Kind.UNLOAD)
                .count();
    }

    @Test
    void onlyALoadedTransportInTheSelectionOffersTheButtonInAFreeTopRowCell() {
        Map<Integer, Integer> templates = Map.of(1, INFANTRY, 10, TRANSPORT);
        CommandCard loaded = with(List.of(1, 10), templates, Map.of(10, 3));
        assertThat(unloads(loaded)).isEqualTo(1);
        assertThat(loaded.buttons())
                .extracting(CommandCard.Button::slot)
                .as("no two buttons in a cell")
                .doesNotHaveDuplicates();
        assertThat(loaded.buttons().stream()
                        .filter(b -> b.kind() == CommandCard.Kind.UNLOAD)
                        .findFirst()
                        .orElseThrow()
                        .slot())
                .isBetween(0, CommandCard.COLUMNS - 1);
        assertThat(unloads(with(List.of(10), templates, Map.of(10, 0))))
                .as("an empty hull")
                .isZero();
        assertThat(unloads(with(List.of(10), templates, Map.of())))
                .as("cargo unknown")
                .isZero();
        assertThat(unloads(with(List.of(1), templates, Map.of(1, 5))))
                .as("a soldier is no hull")
                .isZero();
        assertThat(with(List.of(1), templates, Map.of()))
                .as("land units get no new entry: the right click boards")
                .isEqualTo(card(List.of(INFANTRY)));
    }

    @Test
    void aClickAsksTheScreenToUnloadAndSendsNothingItself() {
        Map<Integer, Integer> templates = Map.of(10, TRANSPORT);
        CommandCard.Button button = with(List.of(10), templates, Map.of(10, 2)).buttons().stream()
                .filter(b -> b.kind() == CommandCard.Kind.UNLOAD)
                .findFirst()
                .orElseThrow();
        CardController controller = new CardController();
        List<Command> sent = new ArrayList<>();
        assertThat(controller.click(button, List.of(10), null, SET, sent::add).effect())
                .isEqualTo(CardController.Effect.UNLOAD);
        assertThat(controller.click(button, List.of(), null, SET, sent::add).effect())
                .isEqualTo(CardController.Effect.NONE);
        assertThat(sent).isEmpty();
    }

    @Test
    void thePanelReadsTheCargoOfATransportFromItsDetail() {
        UnitDetail.Unit d = new UnitDetail.Unit(
                10,
                TRANSPORT,
                0,
                400f,
                400f,
                0.25f,
                List.of(),
                -1,
                0,
                UnitDetail.NO_TARGET,
                UnitDetail.NO_STANCE,
                List.of(),
                UnitDetail.Standing.NONE,
                4);
        assertThat(SelectionPanel.Unit.of(d, 0).cargo()).isEqualTo(4);
        assertThat(SelectionPanel.Unit.of(new UnitDetail.Unit(1, INFANTRY, 0, 100f, 100f, 0.2f, List.of(), -1, 0), 0)
                        .cargo())
                .isEqualTo(UnitDetail.NO_CARGO);
    }

    @Test
    void aTransportCommandsRefusalHasTransportWordsAndEveryOtherCommandKeepsItsOwn() {
        CarrierNews.Sent load = new CarrierNews.Sent(CarrierNews.Which.LOAD, false);
        CarrierNews.Sent unload = new CarrierNews.Sent(CarrierNews.Which.UNLOAD, false);
        assertThat(CarrierNews.refusal(load, RejectReason.NOT_OWNER, 0)).contains("strategos.feed.carrier.not_yours");
        assertThat(CarrierNews.refusal(load, RejectReason.NOT_PERMITTED, 0))
                .contains("strategos.feed.carrier.not_permitted");
        assertThat(CarrierNews.refusal(load, RejectReason.UNSUPPORTED, 0))
                .contains("strategos.feed.carrier.not_transport");
        assertThat(CarrierNews.refusal(load, RejectReason.INVALID_ARGUMENT, 0))
                .contains("strategos.feed.carrier.already_aboard");
        assertThat(CarrierNews.refusal(unload, RejectReason.INVALID_ARGUMENT, 0))
                .contains("strategos.feed.carrier.empty");
        assertThat(CarrierNews.refusal(unload, RejectReason.BLOCKED, 0))
                .as("an unload has no room to run out of")
                .contains("strategos.feed.carrier.no_landing");
        assertThat(CarrierNews.refusal(load, RejectReason.NOT_ENOUGH_RESOURCES, 0))
                .isEmpty();
        // the placement news is not widened: a garrison, a follow or a trade refused for these reasons stays as it was
        assertThat(PlacementNews.refusal(RejectReason.NOT_OWNER)).isEmpty();
        assertThat(PlacementNews.refusal(RejectReason.NOT_PERMITTED)).isEmpty();
        assertThat(PlacementNews.refusal(RejectReason.BLOCKED)).contains("strategos.feed.blocked");
    }

    @Test
    void aFullTransportSaysSoWhetherTheHullWasKnownFullOrTheLoadRanOutOfRoom() {
        CarrierNews.Sent known = new CarrierNews.Sent(CarrierNews.Which.LOAD, true);
        CarrierNews.Sent unknown = new CarrierNews.Sent(CarrierNews.Which.LOAD, false);
        assertThat(CarrierNews.refusal(known, RejectReason.BLOCKED, 0)).contains("strategos.feed.carrier.full");
        assertThat(CarrierNews.refusal(unknown, RejectReason.BLOCKED, 7))
                .as("some boarded, the rest did not fit")
                .contains("strategos.feed.carrier.full");
        assertThat(CarrierNews.refusal(unknown, RejectReason.BLOCKED, 0))
                .as("nobody boarded and the hull had room: no landing")
                .contains("strategos.feed.carrier.no_landing");
    }
}
