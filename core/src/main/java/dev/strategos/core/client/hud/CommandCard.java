package dev.strategos.core.client.hud;

import dev.strategos.core.content.AbilityDef;
import dev.strategos.core.content.CivDef;
import dev.strategos.core.content.CorePaths;
import dev.strategos.core.content.Requirements;
import dev.strategos.core.content.TechDef;
import dev.strategos.core.content.TechEffect;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.content.TokenLists;
import dev.strategos.core.content.UnitTemplate;
import dev.strategos.core.content.ValuePath;
import dev.strategos.core.protocol.BuildingState;
import dev.strategos.core.protocol.FactionState;
import dev.strategos.core.protocol.UnitDetail;
import dev.strategos.core.shared.QueueEntry;
import dev.strategos.core.shared.Stance;
import dev.strategos.core.shared.TechId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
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
        AUTO_RESEED_ENABLE,
        AUTO_RESEED_DISABLE
    }

    /** The cells ability buttons take, in order (see {@link #abilitySlot}): beside the build page's cell, then above stop (their keys follow the grid). */
    public static final int ABILITY_SLOT_COUNT = 8;

    /** The cell of the {@code k}th ability button, {@code k} below {@link #ABILITY_SLOT_COUNT}. */
    public static int abilitySlot(int k) {
        return k < 4 ? 1 + k : 6 + k; // 1..4, then 10..13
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
            Map<Integer, Integer> cooldowns) {
        public Input {
            resources = List.copyOf(resources);
            unitTemplates = List.copyOf(unitTemplates);
            buildings = List.copyOf(buildings);
            cooldowns = Map.copyOf(cooldowns);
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
        if (building == null) return of(in, null);
        if (!controls.test(building.faction())) return EMPTY;
        return building.own() ? of(in, building) : new CommandCard(Page.BUILDING, sharedBuildingButtons(in, building));
    }

    private static List<Button> sharedBuildingButtons(Input in, BuildingState.Entry building) {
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
        List<Integer> training = trains(in.templates(), template);
        List<TechDef> research = researches(in.templates(), template);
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
            int slot = 0;
            for (int t : buildings(in.templates())) {
                if (slot == SLOTS - 1) {
                    break;
                }
                String gate = gate(in.templates(), in.faction(), in.civ(), in.unitTemplates(), t);
                if (HIDDEN.equals(gate)) {
                    continue; // on no list a research adds to
                }
                Button build = button(in, Kind.BUILD, slot++, t, cost(in, t, "Cost/resources/"));
                out.add(
                        atLimit(in, t)
                                ? disabled(build, "Limit reached")
                                : gate != null ? disabled(build, gate) : build);
            }
            out.add(new Button(Kind.BACK, SLOTS - 1, -1, List.of(), true));
            return new CommandCard(Page.BUILD, out);
        }
        if (builders) {
            out.add(new Button(Kind.BUILD_PAGE, 0, -1, List.of(), true));
        }
        boolean standing = StandingCard.offered(in.templates(), in.unitTemplates());
        abilityButtons(in, out, standing ? StandingCard.ABILITIES_BESIDE : ABILITY_SLOT_COUNT);
        if (standing) {
            StandingCard.buttons(out);
        }
        if (FormationCard.offered(in.templates(), in.unitTemplates())) {
            FormationCard.buttons(out);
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
        for (int t : CardLists.trains(in.templates(), view, b.template())) {
            if (slot == SLOTS - 1) {
                break;
            }
            if (outside(in.civ(), in.templates(), t)) {
                continue; // not in the viewer's civilisation's roster (CIV-01)
            }
            Button train = button(in, Kind.TRAIN, slot++, t, cost(in, t, "Cost/resources/"));
            if (train.reason() == null && b.queue().size() >= QUEUE_MAX) {
                train = disabled(train, "Queue full");
            } else if (train.reason() == null && !houses(in, t)) {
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

    /** The most entries a queue holds (BuildingStore.QUEUE_MAX). */
    public static final int QUEUE_MAX = 8;

    /** {@code b} unusable for {@code reason}. */
    private static Button disabled(Button b, String reason) {
        return new Button(b.kind(), b.slot(), b.template(), b.cost(), false, b.on(), reason);
    }

    /** Whether the faction's free population holds a unit of {@code template}: its {@code Cost/population}. */
    private static boolean houses(Input in, int template) {
        FactionState f = in.faction();
        ValuePath path = in.templates().valuePaths().byPath("Cost/population");
        double need = path == null ? Double.NaN : in.templates().value(template, path.id());
        return f == null || !(need > 0) || f.populationUsed() + need <= f.populationCap();
    }

    /** Whether the faction has as many buildings of {@code template} as its {@code Limit/count} allows (BLD-08). */
    private static boolean atLimit(Input in, int template) {
        ValuePath path = in.templates().valuePaths().byPath("Limit/count");
        double limit = path == null ? Double.NaN : in.templates().value(template, path.id());
        if (!(limit > 0)) {
            return false;
        }
        int own = 0;
        for (BuildingState.Entry e : in.buildings()) {
            own += e.own() && e.template() == template ? 1 : 0;
        }
        return own >= limit;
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
            if (gate(templates, faction, civ, builders, t) == null) {
                out.add(t);
            }
        }
        return out;
    }

    /** Whether {@code civ}'s roster lacks template {@code template}; a null civilisation lacks nothing. */
    private static boolean outside(@Nullable CivDef civ, TemplateSet templates, int template) {
        return civ != null
                && !civ.roster().hasTemplate(templates.byIndex(template).id());
    }

    /** What {@link #gate} returns for a building no list the faction can reach names. */
    private static final String HIDDEN = "";

    /**
     * Why the faction's workers cannot place {@code template} yet (BLD-17, CMB-09): null when a selected builder's
     * {@code Builder/buildings} names it, or a tech the faction has researched added it; "Needs the Town phase" when a
     * phase not yet reached would add it; {@link #HIDDEN} when nothing does. A set with no build list gates nothing.
     */
    private static @Nullable String gate(
            TemplateSet templates,
            @Nullable FactionState f,
            @Nullable CivDef civ,
            List<Integer> unitTemplates,
            int template) {
        if (outside(civ, templates, template)) {
            return HIDDEN; // the civilisation's roster lacks it (CIV-01)
        }
        ValuePath path = templates.tokenPaths().byPath("Builder/buildings");
        if (path == null) {
            return null;
        }
        String id = templates.byIndex(template).id().value();
        for (int t : unitTemplates) {
            if (templates.has(t) && templates.byIndex(t).classes().contains("Builder")) {
                List<Integer> researched = f == null ? List.of() : f.researched();
                if (TokenLists.effective(templates, t, "Builder/buildings", civ, researched)
                        .contains(id)) {
                    return null; // the base list, as the civilisation's bonuses and researched techs leave it
                }
            }
        }
        String reason = HIDDEN;
        for (TechDef tech : templates.techs()) {
            for (TechEffect e : tech.effects()) {
                if (e.op() != TechEffect.Op.TOKENS
                        || !path.path().equals(e.path())
                        || e.tokens() == null
                        || !List.of(e.tokens().trim().split("\\s+")).contains("+" + id)) {
                    continue;
                }
                if (f != null && f.researched().contains(tech.netIndex())) {
                    return null;
                }
                if (tech.isPhase()) {
                    String name = tech.id().value().substring(tech.id().value().indexOf('_') + 1);
                    reason = "Needs the " + Character.toUpperCase(name.charAt(0)) + name.substring(1) + " phase";
                } else if (HIDDEN.equals(reason)) {
                    reason = "Needs research";
                }
            }
        }
        return reason;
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
            String filter = e.filter().isBlank() ? "" : " for " + e.filter();
            String value = e.tokens() != null ? e.tokens() : plain(e.value());
            out.add(e.path() + " " + e.op().name().toLowerCase(java.util.Locale.ROOT) + " " + value + filter);
        }
        return out;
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

    /** One line of a template's breakdown (DATA-02): its label, the value path read, the value in the set. */
    public record Line(String label, String path, double value) {}

    /**
     * Template {@code template}'s breakdown for a tooltip (UI-08, DATA-02): the values a player weighs, read from the
     * set as the server's {@code StatService} reads a faction's template with no modifier: hit points, the melee blow by
     * damage type, the armour, the walk speed in blocks a second, the build or training time, population and housing.
     * Values the template has not are left out.
     */
    public static List<Line> breakdown(TemplateSet templates, int template) {
        List<Line> out = new ArrayList<>();
        line(out, templates, template, "Health", "Health/max", 1);
        line(out, templates, template, "Hack", "Attack/Melee/hack", 1);
        line(out, templates, template, "Pierce", "Attack/Melee/pierce", 1);
        line(out, templates, template, "Crush", "Attack/Melee/crush", 1);
        if (hasRanged(templates, template)) {
            line(out, templates, template, "Hack, ranged", CorePaths.RANGED_HACK, 1);
            line(out, templates, template, "Pierce, ranged", CorePaths.RANGED_PIERCE, 1);
            line(out, templates, template, "Crush, ranged", CorePaths.RANGED_CRUSH, 1);
            line(out, templates, template, "Fire, ranged", CorePaths.RANGED_FIRE, 1);
            line(out, templates, template, "Range, blocks", CorePaths.RANGED_RANGE, 1);
            line(out, templates, template, "High ground, % range a block", CorePaths.HIGH_RANGE, 100);
            line(out, templates, template, "High ground, % damage a block", CorePaths.HIGH_DAMAGE, 100);
            line(out, templates, template, "High ground, up to blocks", CorePaths.HIGH_MAX, 1);
        }
        line(out, templates, template, "Armour, hack", "Resistance/hack", 1);
        line(out, templates, template, "Armour, pierce", "Resistance/pierce", 1);
        line(out, templates, template, "Armour, crush", "Resistance/crush", 1);
        line(out, templates, template, "Speed, blocks a second", "UnitMotion/walkSpeed", 20);
        line(out, templates, template, "Time, seconds", "Cost/time", 1);
        line(out, templates, template, "Population", "Cost/population", 1);
        line(out, templates, template, "Houses", "Housing/capacity", 1);
        return out;
    }

    /** Whether the template has a ranged weapon: a positive range and some ranged damage. */
    private static boolean hasRanged(TemplateSet templates, int template) {
        if (!(value(templates, template, CorePaths.RANGED_RANGE) > 0)) return false;
        return value(templates, template, CorePaths.RANGED_HACK) > 0
                || value(templates, template, CorePaths.RANGED_PIERCE) > 0
                || value(templates, template, CorePaths.RANGED_CRUSH) > 0
                || value(templates, template, CorePaths.RANGED_FIRE) > 0;
    }

    private static double value(TemplateSet templates, int template, String path) {
        ValuePath p = templates.valuePaths().byPath(path);
        return p == null || !templates.has(template) ? Double.NaN : templates.value(template, p.id());
    }

    private static void line(
            List<Line> out, TemplateSet templates, int template, String label, String path, double unit) {
        ValuePath p = templates.valuePaths().byPath(path);
        double v = p == null || !templates.has(template) ? Double.NaN : templates.value(template, p.id());
        if (Double.isFinite(v) && v != 0) {
            out.add(new Line(label, path, v * unit));
        }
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
