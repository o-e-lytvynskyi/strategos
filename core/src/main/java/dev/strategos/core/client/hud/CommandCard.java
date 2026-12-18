package dev.strategos.core.client.hud;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.strategos.core.content.AbilityDef;
import dev.strategos.core.content.CivDef;
import dev.strategos.core.content.CorePaths;
import dev.strategos.core.content.Requirements;
import dev.strategos.core.content.TechDef;
import dev.strategos.core.content.TechEffect;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.content.UnitTemplate;
import dev.strategos.core.content.ValuePath;
import dev.strategos.core.protocol.BuildingState;
import dev.strategos.core.protocol.FactionState;
import dev.strategos.core.protocol.UnitDetail;
import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.shared.QueueEntry;
import dev.strategos.core.shared.Stance;
import dev.strategos.core.shared.TechId;
import dev.strategos.core.shared.TemplateId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.IntFunction;
import java.util.function.IntPredicate;
import org.jspecify.annotations.Nullable;

/**
 * The command card's view-model (UI-06, 04 §13.5): up to {@value #SLOTS} buttons in a {@value #COLUMNS} ×
 * {@value #ROWS} grid of square cells inside the card's rectangle, from what is selected. An own finished building
 * shows a button for each unit its {@code Trainer/units} names, and a field reaped empty its reseed; units show the
 * build page, when a builder is among them, the five stances (CMB-05) and stop; the build page shows each building with a blueprint, and back.
 * Each button carries its template, its cost per resource of the match in thousandths and whether the faction's stock
 * covers it. A selected unit's abilities (UNIT-10) show as buttons from its template, one for each ability of the
 * selected units' templates in the set's order, in {@link #abilitySlot}; one still resting shows its ticks left.
 * Drawing and clicks use the same cells.
 */
@CoreApi
public record CommandCard(Page page, List<Button> buttons) {
    public static final int COLUMNS = 5;
    public static final int ROWS = 3;
    public static final int SLOTS = COLUMNS * ROWS;

    /** The smallest cell: an item icon's 16 pixels. */
    public static final int CELL_MIN = 16;

    /** The gap between cells, in GUI pixels. */
    public static final int GAP = 1;

    public static final CommandCard EMPTY = new CommandCard(Page.NONE, List.of());

    /** What the card shows. */
    public enum Page {
        NONE,
        UNITS,
        BUILD,
        BUILDING
    }

    /** What a button does. */
    public enum Kind {
        TRAIN,
        RESEED,
        BUILD_PAGE,
        BUILD,
        BACK,
        STOP,
        /** A farmstead's auto-reseed toggle (ECO-17): {@link Button#on} says how it stands. */
        AUTO_RESEED,
        /** Cancel an own foundation or site (BLD-09). */
        CANCEL_BUILDING,
        /** Demolish an own finished building (BLD-09): {@link Button#on} once a first click asked to confirm. */
        DEMOLISH,
        /** A stance of the selected units (CMB-05): {@link Button#stance} names it, {@link Button#on} that they share it. */
        STANCE,
        /** Ring the town bell of an own finished garrison holder (BLD-16): its workers go in. */
        RING_BELL,
        /** Sound the all clear at an own finished garrison holder (BLD-16): they come out and go back to work. */
        ALL_CLEAR,
        /** Research a tech at an own finished building (TECH-01, UI-13): {@link Button#template} is the tech's net index. */
        RESEARCH,
        /**
         * An ability of the selected units (UNIT-10): {@link Button#template} is its index in the template set's
         * abilities, {@link Button#cooldown} the ticks it still rests.
         */
        ABILITY,
        /** A formation march of the selection (ORD-06): {@link Button#template} is the shape's code; the next click aims it. */
        FORMATION,
        /** A patrol of the selection (ORD-07): the next ground clicks are its points. */
        PATROL,
        /** A guard of the selection (ORD-07): the next click on a friendly unit or building is the charge. */
        GUARD,
        /** A delegated controller may cancel the next item without seeing the private queue. */
        CANCEL_NEXT,
        /** Bombard a cell (CMB-15): the selection's siege engines; the next click picks the cell. */
        ATTACK_GROUND,
        /** Take the nearest relic on the ground with the selected infantry (MATCH-10). */
        PICK_UP,
        AUTO_RESEED_ENABLE,
        AUTO_RESEED_DISABLE,
        /** A market's sell pick (ECO-13): {@link Button#template} is the resource; {@link Button#on} that it is the one picked. */
        BARTER_SELL,
        /** A market's buy (ECO-13): {@link Button#template} is the resource, {@link Button#cost} the lot it is bought with. */
        BARTER_BUY,
        /**
         * The build page's cell before Back, when more buildings are offered than a page holds (BLD-14): the next page
         * ({@link Button#template} is its number), the last one's back to the first.
         */
        MORE,
        /** Unload the selected own transports that have cargo (UNIT-08): each at the landing nearest it. */
        UNLOAD
    }

    /** The cells ability buttons take, in order (see {@link #abilitySlot}): beside the build page's cell, then above stop (their keys follow the grid). */
    public static final int ABILITY_SLOT_COUNT = 8;

    /** The cell of the {@code k}th ability button, {@code k} below {@link #ABILITY_SLOT_COUNT}. */
    public static int abilitySlot(int k) {
        return k < 4 ? 1 + k : 6 + k; // 1..4, then 10..13
    }

    /** How many ability buttons show: the standing buttons and the ground button each leave their cells free of them. */
    static int abilityCap(boolean standing, boolean ground) {
        int cap = standing ? StandingCard.ABILITIES_BESIDE : ABILITY_SLOT_COUNT;
        return ground ? Math.min(cap, GroundFireCard.SLOT - 1) : cap;
    }

    /**
     * One button in cell {@code slot}; {@code template} is a net index, -1 for none; {@code affordable} whether it can
     * be used now, and when not, {@code reason} says why (UI-08): the missing amounts, housing, the limit, a full queue.
     */
    public record Button(
            Kind kind,
            int slot,
            int template,
            List<Long> cost,
            boolean affordable,
            boolean on,
            @Nullable String reason,
            @Nullable Stance stance,
            int cooldown) {
        public Button {
            cost = List.copyOf(cost);
        }

        /** A button of no ability, nothing resting. */
        public Button(
                Kind kind,
                int slot,
                int template,
                List<Long> cost,
                boolean affordable,
                boolean on,
                @Nullable String reason,
                @Nullable Stance stance) {
            this(kind, slot, template, cost, affordable, on, reason, stance, 0);
        }

        /** A button with a reason it cannot be used, or none. */
        public Button(
                Kind kind,
                int slot,
                int template,
                List<Long> cost,
                boolean affordable,
                boolean on,
                @Nullable String reason) {
            this(kind, slot, template, cost, affordable, on, reason, null);
        }

        /** A button with no state to show. */
        public Button(Kind kind, int slot, int template, List<Long> cost, boolean affordable) {
            this(kind, slot, template, cost, affordable, false, null, null);
        }

        /** A button with a state to show and nothing against it. */
        public Button(Kind kind, int slot, int template, List<Long> cost, boolean affordable, boolean on) {
            this(kind, slot, template, cost, affordable, on, null, null);
        }

        /** The stance button for {@code stance} in cell {@code slot}; {@code on} when the selection shares it. */
        static Button stance(int slot, Stance stance, boolean on) {
            return new Button(Kind.STANCE, slot, -1, List.of(), true, on, null, stance);
        }
    }

    /**
     * What the card is built from: the templates, the match's resources in order, the faction's last state (null
     * before the first), the selected units' templates, whether the build page is open, and the stance the whole
     * selection shares as far as the client knows (null for none: a mixed selection), and the viewer's civilisation
     * (null: the roster is not narrowed), whose roster hides what its faction may not own (CIV-01).
     */
    public record Input(
            TemplateSet templates,
            List<String> resources,
            @Nullable FactionState faction,
            List<Integer> unitTemplates,
            boolean buildPage,
            List<BuildingState.Entry> buildings,
            boolean demolishAsked,
            @Nullable Stance stance,
            @Nullable CivDef civ,
            Map<Integer, Integer> cooldowns,
            int buildPageNo,
            boolean relics) {
        public Input {
            resources = List.copyOf(resources);
            unitTemplates = List.copyOf(unitTemplates);
            buildings = List.copyOf(buildings);
            cooldowns = Map.copyOf(cooldowns);
        }

        /** An input of a match with no relics. */
        public Input(
                TemplateSet templates,
                List<String> resources,
                @Nullable FactionState faction,
                List<Integer> unitTemplates,
                boolean buildPage,
                List<BuildingState.Entry> buildings,
                boolean demolishAsked,
                @Nullable Stance stance,
                @Nullable CivDef civ,
                Map<Integer, Integer> cooldowns,
                int buildPageNo) {
            this(
                    templates,
                    resources,
                    faction,
                    unitTemplates,
                    buildPage,
                    buildings,
                    demolishAsked,
                    stance,
                    civ,
                    cooldowns,
                    buildPageNo,
                    false);
        }

        /** An input on the build page's first page. */
        public Input(
                TemplateSet templates,
                List<String> resources,
                @Nullable FactionState faction,
                List<Integer> unitTemplates,
                boolean buildPage,
                List<BuildingState.Entry> buildings,
                boolean demolishAsked,
                @Nullable Stance stance,
                @Nullable CivDef civ,
                Map<Integer, Integer> cooldowns) {
            this(
                    templates,
                    resources,
                    faction,
                    unitTemplates,
                    buildPage,
                    buildings,
                    demolishAsked,
                    stance,
                    civ,
                    cooldowns,
                    0);
        }

        /** An input of a selection whose abilities are all ready. */
        public Input(
                TemplateSet templates,
                List<String> resources,
                @Nullable FactionState faction,
                List<Integer> unitTemplates,
                boolean buildPage,
                List<BuildingState.Entry> buildings,
                boolean demolishAsked,
                @Nullable Stance stance,
                @Nullable CivDef civ) {
            this(
                    templates,
                    resources,
                    faction,
                    unitTemplates,
                    buildPage,
                    buildings,
                    demolishAsked,
                    stance,
                    civ,
                    Map.of());
        }

        /** An input that knows no buildings and asked nothing: the card before UI-08's reasons. */
        public Input(
                TemplateSet templates,
                List<String> resources,
                @Nullable FactionState faction,
                List<Integer> unitTemplates,
                boolean buildPage) {
            this(templates, resources, faction, unitTemplates, buildPage, List.of(), false, null, null, Map.of());
        }

        /** An input of a viewer whose civilisation is not narrowed. */
        public Input(
                TemplateSet templates,
                List<String> resources,
                @Nullable FactionState faction,
                List<Integer> unitTemplates,
                boolean buildPage,
                List<BuildingState.Entry> buildings,
                boolean demolishAsked,
                @Nullable Stance stance) {
            this(
                    templates,
                    resources,
                    faction,
                    unitTemplates,
                    buildPage,
                    buildings,
                    demolishAsked,
                    stance,
                    null,
                    Map.of());
        }

        /** An input whose selection's shared stance is not known. */
        public Input(
                TemplateSet templates,
                List<String> resources,
                @Nullable FactionState faction,
                List<Integer> unitTemplates,
                boolean buildPage,
                List<BuildingState.Entry> buildings,
                boolean demolishAsked) {
            this(
                    templates,
                    resources,
                    faction,
                    unitTemplates,
                    buildPage,
                    buildings,
                    demolishAsked,
                    null,
                    null,
                    Map.of());
        }
    }

    /** The default key of cell {@code slot} (UI-08), pressed with Alt: the classics' grid in reading order. */
    public static char hotkey(int slot) {
        return dev.strategos.core.client.input.DefaultBindings.GRID.charAt(slot);
    }

    /** The building state code of a finished building (BuildingStore.COMPLETE). */
    public static final int COMPLETE = 2;

    /** Control grants permit orders, while owner-only queue, stock and research stay undisclosed. */
    public static CommandCard of(Input in, BuildingState.@Nullable Entry building, IntPredicate controls) {
        return of(in, building, controls, faction -> null);
    }

    /** Resolves the owner's synced civilisation for a building controlled through a grant. */
    public static CommandCard of(
            Input in,
            BuildingState.@Nullable Entry building,
            IntPredicate controls,
            IntFunction<@Nullable CivDef> civs) {
        if (building == null) return of(in, null);
        if (!controls.test(building.faction())) return EMPTY;
        if (!building.own()) {
            return new CommandCard(Page.BUILDING, sharedBuildingButtons(in, building, civs.apply(building.faction())));
        }
        return new CommandCard(Page.BUILDING, buildingButtons(in, building));
    }

    private static List<Button> sharedBuildingButtons(
            Input in, BuildingState.Entry building, @Nullable CivDef ownerCiv) {
        List<Button> out = new ArrayList<>();
        int template = building.template();
        if (!in.templates().has(template)) return out;
        if (building.state() != COMPLETE) {
            out.add(new Button(Kind.CANCEL_BUILDING, SLOTS - 1, template, List.of(), true));
            return out;
        }
        ValuePath reseeder = in.templates().valuePaths().byPath("Reseeder/reach");
        boolean auto = reseeder != null && in.templates().value(template, reseeder.id()) > 0;
        int limit = SLOTS - 4 - (auto ? 2 : 0);
        int slot = 0;
        var templates = in.templates();
        var host = templates.byIndex(template).id();
        var mercenaries = Mercenaries.of(ownerCiv);
        var training = new LinkedHashSet<>(trains(templates, template));
        mercenaries.addTraining(templates, host, training);
        training.removeIf(unit -> CardGate.outside(ownerCiv, templates, unit)
                || !mercenaries.trainsAt(host, templates.byIndex(unit).id()));
        List<TechDef> research = researches(templates, template);
        for (int unit : training) {
            if (slot >= limit) break;
            out.add(new Button(Kind.TRAIN, slot++, unit, List.of(), true));
        }
        for (TechDef tech : research) {
            if (slot >= limit) break;
            out.add(new Button(Kind.RESEARCH, slot++, tech.netIndex(), List.of(), true));
        }
        ValuePath field = in.templates().valuePaths().byPath("Field/amount");
        if (slot < limit && field != null && in.templates().value(template, field.id()) > 0) {
            out.add(new Button(Kind.RESEED, slot++, template, List.of(), true));
        }
        if (auto) {
            out.add(new Button(Kind.AUTO_RESEED_ENABLE, slot++, template, List.of(), true));
            out.add(new Button(Kind.AUTO_RESEED_DISABLE, slot, template, List.of(), true));
        }
        if (!training.isEmpty() || !research.isEmpty()) {
            out.add(new Button(Kind.CANCEL_NEXT, SLOTS - 4, template, List.of(), true));
        }
        ValuePath holder = in.templates().valuePaths().byPath(CorePaths.GARRISON_CAPACITY);
        if (holder != null && in.templates().value(template, holder.id()) > 0) {
            out.add(new Button(Kind.RING_BELL, SLOTS - 3, template, List.of(), true));
            out.add(new Button(Kind.ALL_CLEAR, SLOTS - 2, template, List.of(), true));
        }
        out.add(new Button(Kind.DEMOLISH, SLOTS - 1, template, List.of(), true, in.demolishAsked()));
        return out;
    }

    /** The card for {@code in}, or for own building {@code b} when one is selected. */
    public static CommandCard of(Input in, BuildingState.@Nullable Entry b) {
        if (b != null) {
            return new CommandCard(Page.BUILDING, buildingButtons(in, b));
        }
        if (in.unitTemplates().isEmpty()) {
            return EMPTY;
        }
        boolean builders = in.unitTemplates().stream()
                .anyMatch(t -> in.templates().has(t)
                        && in.templates().byIndex(t).classes().contains("Builder"));
        List<Button> out = new ArrayList<>();
        if (builders && in.buildPage()) {
            List<Integer> offered = new ArrayList<>();
            for (int t : buildings(in.templates())) {
                if (!CardGate.HIDDEN.equals(
                        CardGate.gate(in.templates(), in.faction(), in.civ(), in.unitTemplates(), t))) {
                    offered.add(t); // not hidden: on no list a research adds to
                }
            }
            boolean paged = offered.size() > SLOTS - 1; // more than a page holds: the cell before Back turns the page
            int perPage = paged ? SLOTS - 2 : SLOTS - 1;
            int pages = (offered.size() + perPage - 1) / perPage;
            int page = paged ? Math.max(0, Math.min(in.buildPageNo(), pages - 1)) : 0;
            int slot = 0;
            for (int k = page * perPage; k < Math.min(offered.size(), (page + 1) * perPage); k++) {
                int t = offered.get(k);
                String gate = CardGate.gate(in.templates(), in.faction(), in.civ(), in.unitTemplates(), t);
                Button build = button(in, Kind.BUILD, slot++, t, cost(in, t, "Cost/resources/"));
                out.add(
                        CardGate.atLimit(in, t)
                                ? disabled(build, "Limit reached")
                                : gate != null ? disabled(build, gate) : build);
            }
            if (paged) {
                out.add(new Button(Kind.MORE, SLOTS - 2, (page + 1) % pages, List.of(), true));
            }
            out.add(new Button(Kind.BACK, SLOTS - 1, -1, List.of(), true));
            return new CommandCard(Page.BUILD, out);
        }
        if (builders) {
            out.add(new Button(Kind.BUILD_PAGE, 0, -1, List.of(), true));
        }
        boolean standing = StandingCard.offered(in.templates(), in.unitTemplates());
        boolean ground = GroundFireCard.offered(in.templates(), in.unitTemplates());
        abilityButtons(in, out, abilityCap(standing, ground));
        if (standing) {
            StandingCard.buttons(out);
        }
        if (ground) {
            out.add(GroundFireCard.button());
        }
        if (FormationCard.offered(in.templates(), in.unitTemplates())) {
            FormationCard.buttons(out);
        }
        if (PickUpCard.offered(in.templates(), in.unitTemplates(), in.relics())) {
            PickUpCard.button(out);
        }
        List<Stance> stances = stances();
        for (int k = 0; k < stances.size(); k++) {
            out.add(Button.stance(STANCE_ROW + k, stances.get(k), stances.get(k) == in.stance()));
        }
        out.add(new Button(Kind.STOP, SLOTS - 1, -1, List.of(), true));
        return new CommandCard(Page.UNITS, out);
    }

    /**
     * The abilities of the selected units' templates (UNIT-10), by index in the template set, ascending: the order of
     * their ids, so a button keeps its cell whatever else is selected.
     */
    public static List<Integer> abilitiesOf(TemplateSet templates, List<Integer> unitTemplates) {
        java.util.SortedSet<Integer> out = new java.util.TreeSet<>();
        for (int t : unitTemplates) {
            for (AbilityDef def : templates.abilitiesOf(t)) {
                out.add(templates.abilityIndex(def.id()));
            }
        }
        return List.copyOf(out);
    }

    /**
     * The ticks each ability of the selection rests (UNIT-10), by ability index; an ability some unit that has it can
     * use now is not listed. {@code resting} holds, for each of {@code unitTemplates} in step, what the server sent
     * for that unit (empty for none).
     */
    public static Map<Integer, Integer> cooldowns(
            TemplateSet templates, List<Integer> unitTemplates, List<List<UnitDetail.Cooldown>> resting) {
        Map<Integer, Integer> least = new TreeMap<>();
        for (int k = 0; k < unitTemplates.size(); k++) {
            for (AbilityDef def : templates.abilitiesOf(unitTemplates.get(k))) {
                int index = templates.abilityIndex(def.id());
                int left = 0;
                for (UnitDetail.Cooldown c : k < resting.size() ? resting.get(k) : List.<UnitDetail.Cooldown>of()) {
                    if (c.ability() == index) {
                        left = c.ticks();
                    }
                }
                least.merge(index, left, Math::min);
            }
        }
        least.values().removeIf(left -> left <= 0);
        return least;
    }

    private static void abilityButtons(Input in, List<Button> out, int most) {
        List<Integer> abilities = abilitiesOf(in.templates(), in.unitTemplates());
        for (int k = 0; k < abilities.size() && k < most; k++) {
            int index = abilities.get(k);
            AbilityDef def = in.templates().abilities().get(index);
            List<Long> cost = new ArrayList<>(in.resources().size());
            for (String r : in.resources()) {
                double v = def.cost().getOrDefault(r, 0.0);
                cost.add(v > 0 ? Math.round(v * 1000) : 0L);
            }
            Button paid = button(in, Kind.ABILITY, abilitySlot(k), index, cost);
            int left = in.cooldowns().getOrDefault(index, 0);
            String reason = left > 0 ? "Ready in " + (left + 19) / 20 + " s" : paid.reason();
            out.add(new Button(Kind.ABILITY, abilitySlot(k), index, cost, reason == null, false, reason, null, left));
        }
    }

    /** The stance buttons' order (CMB-05, M5 §2.4's table), and the first slot of their row. */
    public static List<Stance> stances() {
        return List.of(Stance.VIOLENT, Stance.AGGRESSIVE, Stance.DEFENSIVE, Stance.STAND_GROUND, Stance.PASSIVE);
    }

    private static final int STANCE_ROW = COLUMNS;

    /** The language key of {@code stance}'s label. */
    public static String stanceKey(Stance stance) {
        return "strategos.stance." + stance.id();
    }

    private static List<Button> buildingButtons(Input in, BuildingState.Entry b) {
        List<Button> out = new ArrayList<>();
        if (!b.own() || !in.templates().has(b.template())) {
            return out;
        }
        if (b.state() != COMPLETE) {
            out.add(new Button(Kind.CANCEL_BUILDING, SLOTS - 1, b.template(), List.of(), true));
            return out;
        }
        int slot = 0;
        ClientFactionView view = new ClientFactionView(in.templates(), in.faction(), in.buildings(), in.civ());
        var host = in.templates().byIndex(b.template()).id();
        Mercenaries mercenaries = Mercenaries.of(in.civ());
        int premium = mercenaries.resource().isEmpty() ? -1 : in.resources().indexOf(mercenaries.resource());
        var training = new LinkedHashSet<>(CardLists.trains(in.templates(), view, b.template()));
        if (premium >= 0) {
            mercenaries.addTraining(in.templates(), host, training);
        }
        for (int t : training) {
            if (slot == SLOTS - 1) {
                break;
            }
            if (CardGate.outside(in.civ(), in.templates(), t)) {
                continue; // not in the viewer's civilisation's roster (CIV-01)
            }
            var hire = mercenaries.hire(in.templates().byIndex(t).id());
            if (hire != null && (premium < 0 || !hire.building().equals(host))) {
                continue;
            }
            List<Long> price;
            if (hire == null) {
                price = cost(in, t, "Cost/resources/");
            } else {
                price = new ArrayList<>(Collections.nCopies(in.resources().size(), 0L));
                price.set(premium, hire.cost());
            }
            Button train = button(in, Kind.TRAIN, slot++, t, price);
            if (train.reason() == null && b.queue().size() >= QUEUE_MAX) {
                train = disabled(train, "Queue full");
            } else if (train.reason() == null && !CardGate.houses(in, t)) {
                train = disabled(train, "Needs housing");
            }
            out.add(train);
        }
        for (TechDef tech : CardLists.researches(in.templates(), view, b.template())) {
            if (slot >= SLOTS - 3) { // the bell, the all clear and demolish keep their cells
                break;
            }
            if (view.researched(tech.id())
                    || (in.civ() != null && !in.civ().roster().hasTech(tech.id()))) {
                continue; // done, or outside the viewer's civilisation's roster (CIV-01)
            }
            Button research = button(in, Kind.RESEARCH, slot++, tech.netIndex(), techCost(in, tech));
            if (b.queue().contains(QueueEntry.techEntry(tech.netIndex()))) {
                research = disabled(research, "Queued");
            } else if (research.reason() == null && b.queue().size() >= QUEUE_MAX) {
                research = disabled(research, "Queue full");
            } else if (!Requirements.evaluate(tech.requires(), view)) {
                research = disabled(research, "Needs " + unmet(Requirements.checklist(tech.requires(), view)));
            } else if (lockedBy(in.templates(), view, b.queue(), tech) != null) {
                research = disabled(research, "Locked by " + lockedBy(in.templates(), view, b.queue(), tech));
            }
            out.add(research);
        }
        if (b.fieldLeft() == 0 && b.fieldRipening() == 0) {
            out.add(button(
                    in, Kind.RESEED, Math.min(slot, SLOTS - 1), b.template(), cost(in, b.template(), "Field/reseed/")));
        }
        ValuePath reach = in.templates().valuePaths().byPath("Reseeder/reach");
        if (reach != null && in.templates().value(b.template(), reach.id()) > 0) {
            out.add(new Button(
                    Kind.AUTO_RESEED, Math.min(slot, SLOTS - 2), b.template(), List.of(), true, b.autoReseed()));
        }
        ValuePath capacity = in.templates().valuePaths().byPath(CorePaths.GARRISON_CAPACITY);
        if (capacity != null && in.templates().value(b.template(), capacity.id()) > 0) {
            out.add(new Button(Kind.RING_BELL, SLOTS - 3, b.template(), List.of(), true));
            out.add(new Button(Kind.ALL_CLEAR, SLOTS - 2, b.template(), List.of(), true));
        }
        out.add(new Button(Kind.DEMOLISH, SLOTS - 1, b.template(), List.of(), true, in.demolishAsked()));
        return out;
    }

    private record MercenaryHire(TemplateId building, TemplateId unit, long cost) {}

    private record Mercenaries(String resource, List<MercenaryHire> hires) {
        private static final Mercenaries EMPTY = new Mercenaries("", List.of());

        private static Mercenaries of(@Nullable CivDef civ) {
            if (civ == null) {
                return EMPTY;
            }
            CivDef.Rule rule = civ.rules().get("mercenary");
            if (rule == null || !"mercenaries@1".equals(rule.id())) {
                return EMPTY;
            }
            try {
                return parse(rule.params());
            } catch (IllegalArgumentException | IllegalStateException | UnsupportedOperationException e) {
                return EMPTY;
            }
        }

        private static Mercenaries parse(JsonObject params) {
            JsonElement res = params.get("resource");
            String resource = res != null
                            && res.isJsonPrimitive()
                            && res.getAsJsonPrimitive().isString()
                    ? res.getAsString()
                    : "";
            JsonElement rawHires = params.get("hires");
            if (resource.isEmpty() || rawHires == null || !rawHires.isJsonArray()) {
                return EMPTY;
            }
            List<MercenaryHire> hires = new ArrayList<>();
            for (JsonElement element : rawHires.getAsJsonArray()) {
                if (!element.isJsonObject()) {
                    continue;
                }
                JsonObject entry = element.getAsJsonObject();
                JsonElement b = entry.get("building");
                JsonElement u = entry.get("unit");
                JsonElement c = entry.get("cost");
                if (b == null
                        || u == null
                        || c == null
                        || !b.isJsonPrimitive()
                        || !b.getAsJsonPrimitive().isString()
                        || !u.isJsonPrimitive()
                        || !u.getAsJsonPrimitive().isString()
                        || !c.isJsonPrimitive()
                        || !c.getAsJsonPrimitive().isNumber()
                        || !Double.isFinite(c.getAsDouble())) {
                    continue;
                }
                long cost = Math.round(c.getAsDouble() * 1_000L);
                if (cost <= 0) {
                    continue;
                }
                hires.add(new MercenaryHire(new TemplateId(b.getAsString()), new TemplateId(u.getAsString()), cost));
            }
            return new Mercenaries(resource, List.copyOf(hires));
        }

        private void addTraining(TemplateSet templates, TemplateId host, LinkedHashSet<Integer> training) {
            for (var hire : hires) {
                UnitTemplate unit = templates.byId(hire.unit());
                if (unit != null && hire.building().equals(host)) {
                    training.add(unit.netIndex());
                }
            }
        }

        private boolean trainsAt(TemplateId host, TemplateId unit) {
            MercenaryHire hire = hire(unit);
            return hire == null || hire.building().equals(host);
        }

        private @Nullable MercenaryHire hire(TemplateId unit) {
            for (MercenaryHire hire : hires) {
                if (hire.unit().equals(unit)) {
                    return hire;
                }
            }
            return null;
        }
    }

    /** The most entries a queue holds (BuildingStore.QUEUE_MAX). */
    public static final int QUEUE_MAX = 8;

    /** {@code b} unusable for {@code reason}. */
    private static Button disabled(Button b, String reason) {
        return new Button(b.kind(), b.slot(), b.template(), b.cost(), false, b.on(), reason);
    }

    /**
     * The building templates the faction's workers may place now, by net index (the B key's cycle): those of
     * {@link #buildings} that some builder template's build list, or a tech the faction researched, names.
     */
    public static List<Integer> placeable(TemplateSet templates, @Nullable FactionState faction) {
        return placeable(templates, faction, null);
    }

    /** As {@link #placeable(TemplateSet, FactionState)}, without what {@code civ}'s roster lacks. */
    public static List<Integer> placeable(TemplateSet templates, @Nullable FactionState faction, @Nullable CivDef civ) {
        List<Integer> builders = new ArrayList<>();
        for (UnitTemplate t : templates.all()) {
            if (!t.isBuilding() && t.classes().contains("Builder")) {
                builders.add(t.netIndex());
            }
        }
        List<Integer> out = new ArrayList<>();
        for (int t : buildings(templates)) {
            if (CardGate.gate(templates, faction, civ, builders, t) == null) {
                out.add(t);
            }
        }
        return out;
    }

    /** The templates building template {@code building} trains, by its {@code Trainer/units}, in their order there. */
    public static List<Integer> trains(TemplateSet templates, int building) {
        ValuePath path = templates.tokenPaths().byPath("Trainer/units");
        String units = path == null ? null : templates.text(building, path.id());
        return CardLists.unitsNamed(
                templates,
                units == null || units.isBlank()
                        ? List.of()
                        : List.of(units.trim().split("\\s+", -1)));
    }

    /**
     * The name of the tech {@code tech} excludes (TECH-05, a pair) that the faction has researched or this building
     * queues, null for none: the card shows the locked half of a pair with that name.
     */
    static @Nullable String lockedBy(TemplateSet templates, ClientFactionView view, List<Integer> queue, TechDef tech) {
        for (TechId other : tech.excludes()) {
            TechDef def = templates.tech(other);
            if (view.researched(other) || (def != null && queue.contains(QueueEntry.techEntry(def.netIndex())))) {
                return other.value().substring(other.value().indexOf(':') + 1);
            }
        }
        return null;
    }

    /** The techs building template {@code building} researches, by its {@code Researcher/techs}, in their order there. */
    public static List<TechDef> researches(TemplateSet templates, int building) {
        ValuePath path = templates.tokenPaths().byPath("Researcher/techs");
        String techs = path == null || !templates.has(building) ? null : templates.text(building, path.id());
        return CardLists.techsNamed(
                templates,
                techs == null || techs.isBlank()
                        ? List.of()
                        : List.of(techs.trim().split("\\s+", -1)));
    }

    /** A tech's cost per resource of the match, in thousandths. */
    static List<Long> techCost(Input in, TechDef tech) {
        List<Long> out = new ArrayList<>(in.resources().size());
        for (String r : in.resources()) {
            double v = tech.cost().getOrDefault(r, 0.0);
            out.add(v > 0 ? Math.round(v * 1000) : 0L);
        }
        return out;
    }

    /** The checklist's leaves not met, named as the panel names them. */
    static String unmet(List<Requirements.Leaf> leaves) {
        StringBuilder out = new StringBuilder();
        for (Requirements.Leaf leaf : leaves) {
            if (!leaf.met()) {
                out.append(out.isEmpty() ? "" : ", ").append(PhasePanel.label(leaf));
            }
        }
        return out.toString();
    }

    /** A tech's effects for its tooltip (UI-13): each modifier's path, op and value, and its class filter. */
    public static List<String> techEffects(TechDef tech) {
        List<String> out = new ArrayList<>();
        for (TechEffect e : tech.effects()) {
            String filter = e.filter().isBlank() ? "" : " (" + e.filter() + ")";
            out.add(e.path() + " " + e.op().name().toLowerCase(java.util.Locale.ROOT) + " " + effectValue(e) + filter);
        }
        return out;
    }

    /** The value argument of an effect description, whether numeric or a token expression. */
    public static String effectValue(TechEffect effect) {
        return effect.tokens() != null ? effect.tokens() : plain(effect.value());
    }

    private static String plain(double v) {
        return v == Math.rint(v) ? Long.toString((long) v) : Double.toString(v);
    }

    /** Template {@code template}'s icon, the item its {@code Identity/icon} names, or null for none. */
    public static @Nullable String icon(TemplateSet templates, int template) {
        ValuePath path = templates.tokenPaths().byPath("Identity/icon");
        String icon = path == null || !templates.has(template) ? null : templates.text(template, path.id());
        return icon == null || icon.isBlank() ? null : icon.trim();
    }

    /** The building templates with a blueprint a worker can place, by net index: deposits are spawned, not built. */
    public static List<Integer> buildings(TemplateSet templates) {
        List<Integer> out = new ArrayList<>();
        for (UnitTemplate t : templates.all()) {
            if (t.isBuilding()
                    && templates.blueprint(t.netIndex()) != null
                    && !t.classes().contains("Deposit")) {
                out.add(t.netIndex());
            }
        }
        out.sort(Comparator.naturalOrder());
        return out;
    }

    /** Template {@code template}'s amounts under {@code prefix} per resource of the match, in thousandths. */
    static List<Long> cost(Input in, int template, String prefix) {
        List<Long> out = new ArrayList<>(in.resources().size());
        for (String r : in.resources()) {
            ValuePath path = in.templates().valuePaths().byPath(prefix + r);
            double v = path == null ? Double.NaN : in.templates().value(template, path.id());
            out.add(Double.isFinite(v) && v > 0 ? Math.round(v * 1000) : 0L);
        }
        return out;
    }

    private static Button button(Input in, Kind kind, int slot, int template, List<Long> cost) {
        FactionState f = in.faction();
        StringBuilder missing = new StringBuilder();
        for (int r = 0; r < cost.size(); r++) {
            long have = f == null || r >= f.stock().size() ? 0 : f.stock().get(r);
            if (cost.get(r) > have) {
                missing.append(missing.isEmpty() ? "Needs " : ", ")
                        .append((cost.get(r) - have + 999) / 1000)
                        .append(' ')
                        .append(r < in.resources().size() ? in.resources().get(r) : "?");
            }
        }
        String reason = missing.isEmpty() ? null : missing.toString();
        return new Button(kind, slot, template, cost, reason == null, false, reason);
    }

    /** The side of a square cell in card {@code card}: as large as the grid allows, at least {@value #CELL_MIN}. */
    public static int cellSize(HudRect card, int padding) {
        int byWidth = (card.width() - 2 * padding - (COLUMNS - 1) * GAP) / COLUMNS;
        int byHeight = (card.height() - 2 * padding - (ROWS - 1) * GAP) / ROWS;
        return Math.max(CELL_MIN, Math.min(byWidth, byHeight));
    }

    /** Cell {@code slot}'s rectangle in card {@code card}: the grid centred in it. */
    public static HudRect cell(HudRect card, int padding, int slot) {
        int size = cellSize(card, padding);
        int gridW = COLUMNS * size + (COLUMNS - 1) * GAP;
        int gridH = ROWS * size + (ROWS - 1) * GAP;
        int x0 = card.x() + (card.width() - gridW) / 2;
        int y0 = card.y() + (card.height() - gridH) / 2;
        int col = slot % COLUMNS;
        int row = slot / COLUMNS;
        return new HudRect(x0 + col * (size + GAP), y0 + row * (size + GAP), size, size);
    }

    /** The button under GUI point ({@code x}, {@code y}) in card {@code card}, or null. */
    public @Nullable Button at(HudRect card, int padding, double x, double y) {
        for (Button b : buttons) {
            if (cell(card, padding, b.slot()).contains(x, y)) {
                return b;
            }
        }
        return null;
    }
}
