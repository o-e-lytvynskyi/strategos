package dev.strategos.core.client.hud;

import dev.strategos.core.client.order.AbilityIntents;
import dev.strategos.core.content.AbilityDef;
import dev.strategos.core.content.CorePaths;
import dev.strategos.core.content.TechDef;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.content.ValuePath;
import dev.strategos.core.protocol.AllClear;
import dev.strategos.core.protocol.Barter;
import dev.strategos.core.protocol.BuildingState;
import dev.strategos.core.protocol.CancelBuilding;
import dev.strategos.core.protocol.CancelTrain;
import dev.strategos.core.protocol.Command;
import dev.strategos.core.protocol.Demolish;
import dev.strategos.core.protocol.FactionState;
import dev.strategos.core.protocol.Research;
import dev.strategos.core.protocol.Reseed;
import dev.strategos.core.protocol.RingBell;
import dev.strategos.core.protocol.SetAutoReseed;
import dev.strategos.core.protocol.SetStance;
import dev.strategos.core.protocol.Stop;
import dev.strategos.core.protocol.Target;
import dev.strategos.core.protocol.Train;
import dev.strategos.core.protocol.TrainBatch;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.Stance;
import dev.strategos.core.shared.TemplateId;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.IntUnaryOperator;
import org.jspecify.annotations.Nullable;

/**
 * What a click on the command card or on the selection panel's queue does (UI-06): one click sends at most one
 * command through {@code send} (train, reseed, stop, or cancelling a queue entry), turns the card's page, or arms
 * placement with a building. It keeps whether the build page is open and whether a demolish waits for its
 * confirming second click (BLD-09); a new selection drops both. An ability button (UNIT-10) fires at once when its
 * ability takes no target, and otherwise asks the caller to arm targeting ({@link Effect#TARGET}), whose click sends
 * the command ({@link AbilityIntents}).
 */
public final class CardController {
    /** What a click did. */
    public enum Effect {
        NONE,
        SENT,
        PAGE,
        ARM,
        /** An ability that takes a target: {@link Click#template} is its index; the next click aims it. */
        TARGET,
        /** A formation march: {@link Click#template} is the shape's code; the next ground click sends it (ORD-06). */
        FORMATION,
        /** A patrol: the next ground clicks are its points, Shift-click keeping on, a right click or Enter sending (ORD-07). */
        PATROL,
        /** A guard: the next click on a friendly unit or building names the charge (ORD-07). */
        GUARD,
        /** An attack on the ground: the next click picks the cell the selection's siege engines bombard (CMB-15). */
        GROUND,
        /** Take the nearest relic on the ground with the selected infantry (MATCH-10); the screen sends it. */
        PICK_UP,
        /** Unload the selected transports that have cargo (UNIT-08); the screen sends it, for it knows where they float. */
        UNLOAD
    }

    /** A click's effect, and for {@link Effect#ARM} the building template to place. */
    public record Click(Effect effect, int template) {
        static final Click NONE = new Click(Effect.NONE, -1);
    }

    private boolean buildPage;
    private int buildPageNo;
    private List<Integer> lastUnits = List.of();
    private @Nullable Integer lastBuilding;
    private @Nullable Integer demolishAsked;
    private int barterSell;
    private @Nullable FactionState barterFaction;

    /** The resource a market's barter row sells, by index in the match's economy (ECO-13): the first until picked. */
    public int barterSell() {
        return barterSell;
    }

    /** The faction's latest state, which a Shift-click on a barter cell reads its stock from (ECO-13). */
    public void barterState(@Nullable FactionState faction) {
        barterFaction = faction;
    }

    /** Whether the build page is open. */
    public boolean buildPage() {
        return buildPage;
    }

    /** The build page's page shown: 0 the first (BLD-14). */
    public int buildPageNo() {
        return buildPageNo;
    }

    /** The selection now; the build page closes when it changed. */
    public void selected(List<Integer> units, @Nullable Integer building) {
        if (!units.equals(lastUnits) || !java.util.Objects.equals(building, lastBuilding)) {
            buildPage = false;
            buildPageNo = 0;
            demolishAsked = null;
            barterSell = 0;
            lastUnits = List.copyOf(units);
            lastBuilding = building;
        }
    }

    /**
     * Button {@code button} clicked with {@code units} selected, or own building {@code building}: the command it
     * sends, if any, goes to {@code send}.
     */
    public Click click(
            CommandCard.@Nullable Button button,
            List<Integer> units,
            BuildingState.@Nullable Entry building,
            TemplateSet templates,
            Consumer<Command> send) {
        return click(button, units, building, templates, send, false);
    }

    /** As {@link #click}; with Shift held ({@code batch}), a train button queues a batch of five (PROD-02). */
    public Click click(
            CommandCard.@Nullable Button button,
            List<Integer> units,
            BuildingState.@Nullable Entry building,
            TemplateSet templates,
            Consumer<Command> send,
            boolean batch) {
        return click(button, units, h -> -1, building, templates, send, batch);
    }

    /**
     * As {@link #click(CommandCard.Button, List, BuildingState.Entry, TemplateSet, Consumer, boolean)}, knowing each
     * selected unit's template ({@code templateOf}: its index, -1 for none), which an ability button needs to name its
     * users.
     */
    public Click click(
            CommandCard.@Nullable Button button,
            List<Integer> units,
            IntUnaryOperator templateOf,
            BuildingState.@Nullable Entry building,
            TemplateSet templates,
            Consumer<Command> send,
            boolean batch) {
        if (button == null) {
            return Click.NONE;
        }
        return switch (button.kind()) {
            case TRAIN -> {
                if (building == null || !templates.has(button.template())) {
                    yield Click.NONE;
                }
                TemplateId id = templates.byIndex(button.template()).id();
                send.accept(
                        batch
                                ? new TrainBatch(building.handle(), id, TrainBatch.MOST)
                                : new Train(building.handle(), id));
                yield new Click(Effect.SENT, button.template());
            }
            case RESEED -> {
                if (building == null) {
                    yield Click.NONE;
                }
                send.accept(new Reseed(building.handle()));
                yield new Click(Effect.SENT, button.template());
            }
            case RESEARCH -> {
                TechDef tech = templates.techByIndex(button.template());
                if (building == null || tech == null) {
                    yield Click.NONE;
                }
                send.accept(new Research(building.handle(), tech.id()));
                yield new Click(Effect.SENT, -1);
            }
            case CANCEL_NEXT -> {
                if (building == null) yield Click.NONE;
                send.accept(new CancelTrain(building.handle(), 0));
                yield new Click(Effect.SENT, -1);
            }
            case AUTO_RESEED_ENABLE, AUTO_RESEED_DISABLE -> {
                if (building == null) yield Click.NONE;
                send.accept(new SetAutoReseed(building.handle(), button.kind() == CommandCard.Kind.AUTO_RESEED_ENABLE));
                yield new Click(Effect.SENT, button.template());
            }
            case AUTO_RESEED -> {
                if (building == null) {
                    yield Click.NONE;
                }
                send.accept(new SetAutoReseed(building.handle(), !building.autoReseed()));
                yield new Click(Effect.SENT, button.template());
            }
            case CANCEL_BUILDING -> {
                if (building == null) {
                    yield Click.NONE;
                }
                send.accept(new CancelBuilding(building.handle()));
                yield new Click(Effect.SENT, button.template());
            }
            case DEMOLISH -> {
                if (building == null) {
                    yield Click.NONE;
                }
                if (!Integer.valueOf(building.handle()).equals(demolishAsked)) {
                    demolishAsked = building.handle(); // the first click asks; the second confirms
                    yield new Click(Effect.PAGE, button.template());
                }
                demolishAsked = null;
                send.accept(new Demolish(building.handle()));
                yield new Click(Effect.SENT, button.template());
            }
            case STOP -> {
                if (units.isEmpty()) {
                    yield Click.NONE;
                }
                send.accept(new Stop(
                        UnitSet.of(units.stream().mapToInt(Integer::intValue).toArray())));
                yield new Click(Effect.SENT, -1);
            }
            case RING_BELL -> {
                if (building == null) {
                    yield Click.NONE;
                }
                send.accept(new RingBell(building.handle()));
                yield new Click(Effect.SENT, button.template());
            }
            case ALL_CLEAR -> {
                if (building == null) {
                    yield Click.NONE;
                }
                send.accept(new AllClear(building.handle()));
                yield new Click(Effect.SENT, button.template());
            }
            case STANCE -> {
                Stance stance = button.stance();
                if (units.isEmpty() || stance == null) {
                    yield Click.NONE;
                }
                send.accept(new SetStance(
                        UnitSet.of(units.stream().mapToInt(Integer::intValue).toArray()), stance));
                yield new Click(Effect.SENT, -1);
            }
            case ABILITY -> {
                AbilityDef def = button.template() >= 0
                                && button.template() < templates.abilities().size()
                        ? templates.abilities().get(button.template())
                        : null;
                int[] owners = def == null ? new int[0] : AbilityIntents.owners(templates, units, templateOf, def);
                if (def == null || owners.length == 0) {
                    yield Click.NONE;
                }
                if (def.aim() != AbilityDef.Aim.NONE) {
                    yield new Click(Effect.TARGET, button.template());
                }
                send.accept(java.util.Objects.requireNonNull(AbilityIntents.use(owners, def, Target.none(), batch)));
                yield new Click(Effect.SENT, -1);
            }
            case FORMATION -> units.size() < 2 ? Click.NONE : new Click(Effect.FORMATION, button.template());
            case PATROL -> units.isEmpty() ? Click.NONE : new Click(Effect.PATROL, -1);
            case GUARD -> units.isEmpty() ? Click.NONE : new Click(Effect.GUARD, -1);
            case ATTACK_GROUND -> units.isEmpty() ? Click.NONE : new Click(Effect.GROUND, -1);
            case PICK_UP -> units.isEmpty() ? Click.NONE : new Click(Effect.PICK_UP, -1);
            case UNLOAD -> units.isEmpty() ? Click.NONE : new Click(Effect.UNLOAD, -1);
            case BARTER_SELL -> {
                barterSell = Math.max(0, button.template());
                yield new Click(Effect.PAGE, -1);
            }
            case BARTER_BUY -> {
                int sell = BarterCard.sellOf(button);
                if (building == null || sell < 0 || sell == button.template()) {
                    yield Click.NONE;
                }
                send.accept(new Barter(
                        new FactionSlot(building.faction()),
                        sell,
                        button.template(),
                        batch ? BarterCard.shiftLots(barterFaction, sell) : 1));
                yield new Click(Effect.SENT, -1);
            }
            case BUILD_PAGE -> {
                buildPage = true;
                buildPageNo = 0;
                yield new Click(Effect.PAGE, -1);
            }
            case MORE -> {
                buildPageNo = Math.max(0, button.template());
                yield new Click(Effect.PAGE, -1);
            }
            case BACK -> {
                buildPage = false;
                buildPageNo = 0;
                yield new Click(Effect.PAGE, -1);
            }
            case BUILD -> {
                buildPage = false;
                buildPageNo = 0;
                yield new Click(Effect.ARM, button.template());
            }
        };
    }

    /**
     * The stance a unit of template {@code template} has: the one the server sent for it ({@code received}, a unit the
     * viewer gave one), else its template's ({@code Behaviour/stance}), else aggressive.
     */
    public static Stance stanceOf(TemplateSet templates, int template, @Nullable Stance received) {
        if (received != null) {
            return received;
        }
        ValuePath path = templates.valuePaths().byPath(CorePaths.STANCE);
        double code = path == null || !templates.has(template) ? Double.NaN : templates.value(template, path.id());
        Stance own = Double.isFinite(code) ? Stance.of((int) code) : null;
        return own != null ? own : Stance.AGGRESSIVE;
    }

    /** The stance all of {@code stances} are, or null for none or a mix. */
    public static @Nullable Stance shared(List<Stance> stances) {
        Stance first = stances.isEmpty() ? null : stances.get(0);
        for (Stance s : stances) {
            if (s != first) {
                return null;
            }
        }
        return first;
    }

    /** Whether a demolish of building {@code handle} waits for its confirming click. */
    public boolean demolishAsked(int handle) {
        return Integer.valueOf(handle).equals(demolishAsked);
    }

    /** Queue entry {@code index} of own building {@code building} clicked: it is cancelled. */
    public Click cancel(BuildingState.Entry building, int index, Consumer<Command> send) {
        if (!building.own() || index < 0 || index >= building.queue().size()) {
            return Click.NONE;
        }
        send.accept(new CancelTrain(building.handle(), index));
        return new Click(Effect.SENT, building.queue().get(index));
    }
}
