package dev.strategos.core.client.hud;

import dev.strategos.core.protocol.Command;
import dev.strategos.core.protocol.FactionState;
import dev.strategos.core.protocol.MatchJoin;
import dev.strategos.core.protocol.MatchPresentation;
import dev.strategos.core.protocol.PlayerAuthority;
import dev.strategos.core.protocol.SetRelation;
import dev.strategos.core.protocol.Tribute;
import dev.strategos.core.shared.FactionSlot;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.IntPredicate;
import org.jspecify.annotations.Nullable;

/**
 * The diplomacy panel (MATCH-11, M14 T18): the other factions, each with the relation it stands in to the viewer (from
 * the authority's masks), the viewer's own stance toward it with buttons to set it (ally, neutral or enemy; only a
 * match with open relations, the authority's {@code open} flag, takes them, a locked match shows its teams read-only,
 * its stance the one its relation implies) and a tribute button that gives the resource picked
 * a hundred at a click, five hundred with Shift, as many whole units as the stock covers when fewer. The server sends
 * stance the viewer says as the effective relation: a one-sided declaration shows as the viewer's own stance beside a
 * relation of war; the model is pure
 * (the screen only draws {@link #buttons} where {@link #rect} puts them) and its clicks are the commands the server
 * takes ({@link #press}).
 */
public record DiplomacyPanel(
        int own, boolean open, List<Row> rows, List<String> resources, int picked, int scroll, int visible) {
    /** The units a tribute click gives. */
    public static final int STEP = 100;

    /** The units a Shift-click gives. */
    public static final int SHIFT_STEP = 500;

    /** Pixels: a row's height, the resource pickers' and the buttons' width and height, and the gap between buttons. */
    public static final int ROW = 18;

    public static final int BUTTON_W = 42;

    /** A resource picker's width, and the tribute button's. */
    public static final int PICK_W = 36;

    public static final int TRIBUTE_W = 62;
    public static final int BUTTON_H = 14;
    public static final int GAP = 3;

    /** The most resources the pickers offer. */
    public static final int MAX_PICK = 8;

    /** Where a row's name ends and its buttons begin, from the panel's left. */
    public static final int NAME_W = 80;

    /** How a faction stands to the viewer: allied, neither, or at war. */
    public enum Relation {
        ALLY(SetRelation.ALLY),
        NEUTRAL(SetRelation.NEUTRAL),
        ENEMY(SetRelation.ENEMY);

        private final int stance;

        Relation(int stance) {
            this.stance = stance;
        }

        /** The {@link SetRelation} stance that matches it. */
        public int stance() {
            return stance;
        }
    }

    /** One other faction: its slot, the name it goes by, its effective relation to the viewer and the viewer's own stance toward it. */
    public record Row(int faction, String name, Relation relation, Relation stance, boolean defeated) {}

    /** What a button does. */
    public enum Kind {
        /** Picks the resource a tribute gives; {@code arg} is the resource. */
        PICK,
        /** Sets the viewer's stance toward the row's faction; {@code arg} is the {@link SetRelation} stance. */
        RELATE,
        /** Gives the picked resource to the row's faction. */
        TRIBUTE
    }

    /** A button: its kind, its row (-1 for a picker), its argument, whether it works and whether it is the one in force. */
    public record Button(Kind kind, int row, int arg, boolean enabled, boolean on) {}

    public DiplomacyPanel {
        rows = List.copyOf(rows);
        resources = List.copyOf(resources);
        picked = resources.isEmpty() ? 0 : Math.max(0, Math.min(picked, resources.size() - 1));
        visible = Math.max(1, visible);
        scroll = Math.max(0, Math.min(scroll, Math.max(0, rows.size() - visible)));
    }

    /** How many rows fit under a panel whose content starts at {@code top} on a screen {@code screenHeight} high. */
    public static int fit(int screenHeight, int top) {
        return Math.max(1, (screenHeight - top - ROW - GAP) / ROW);
    }

    /** The panel's left edge on a screen {@code screenWidth} wide: centred, never off the screen's left. */
    public int left(int screenWidth) {
        return Math.max(0, (screenWidth - width()) / 2);
    }

    /** The first row scrolled to, at most {@link #maxScroll}. */
    public DiplomacyPanel withScroll(int first) {
        return new DiplomacyPanel(own, open, rows, resources, picked, first, visible);
    }

    /** The largest scroll: the rows beyond the last page. */
    public int maxScroll() {
        return Math.max(0, rows.size() - visible);
    }

    /** The rows on show: from {@link #scroll}, at most {@link #visible}. */
    public int shown() {
        return Math.min(visible, rows.size() - scroll);
    }

    /**
     * The panel of the viewer {@code join} in a match with {@code view}'s public names; its stances can be set when the
     * authority says the match is open. An observer, or none, sees no rows: nobody's faction to speak for.
     */
    public static DiplomacyPanel of(
            @Nullable MatchJoin join, @Nullable MatchPresentation view, List<String> resources, int picked) {
        return of(join, view, resources, picked, 0, Integer.MAX_VALUE, f -> false);
    }

    /** The same, scrolled to row {@code scroll} with {@code visible} rows to a page, and {@code defeated} factions marked. */
    public static DiplomacyPanel of(
            @Nullable MatchJoin join,
            @Nullable MatchPresentation view,
            List<String> resources,
            int picked,
            int scroll,
            int visible,
            IntPredicate defeated) {
        if (join == null || join.slot().isAdmin()) {
            return new DiplomacyPanel(-1, false, List.of(), resources, picked, 0, visible);
        }
        PlayerAuthority authority = join.authority();
        boolean open = authority.open();
        List<Row> rows = new ArrayList<>();
        for (int f = 0; f < join.factions(); f++) {
            if (join.controlsFaction(f)) continue; // one's own factions and a shared one need no diplomacy
            Relation relation =
                    join.alliedFaction(f) ? Relation.ALLY : join.neutralFaction(f) ? Relation.NEUTRAL : Relation.ENEMY;
            Relation stance = !open
                    ? relation
                    : (authority.allyStanceMask() & (1 << f)) != 0
                            ? Relation.ALLY
                            : (authority.enemyStanceMask() & (1 << f)) != 0 ? Relation.ENEMY : Relation.NEUTRAL;
            rows.add(new Row(f, nameOf(view, f), relation, stance, defeated.test(f)));
        }
        return new DiplomacyPanel(join.primaryFaction(), open, rows, resources, picked, scroll, visible);
    }

    /** The name faction {@code faction} goes by: its participant's, or its number. */
    public static String nameOf(@Nullable MatchPresentation view, int faction) {
        if (view != null) {
            for (MatchPresentation.Participant p : view.participants()) {
                if (p.faction() == faction) return p.name();
            }
        }
        return "Faction " + (faction + 1);
    }

    /** The same panel with resource {@code resource} picked. */
    public DiplomacyPanel withPicked(int resource) {
        return new DiplomacyPanel(own, open, rows, resources, resource, scroll, visible);
    }

    /** Every button: the resource pickers, then each row's three stances and its tribute. */
    public List<Button> buttons(@Nullable FactionState faction) {
        List<Button> out = new ArrayList<>();
        if (rows.isEmpty()) return out;
        for (int r = 0; r < Math.min(resources.size(), MAX_PICK); r++) {
            out.add(new Button(Kind.PICK, -1, r, true, r == picked));
        }
        for (int i = scroll; i < scroll + shown(); i++) {
            Relation now = rows.get(i).relation();
            Relation mine = rows.get(i).stance();
            boolean alive = !rows.get(i).defeated();
            for (Relation stance : Relation.values()) {
                out.add(new Button(Kind.RELATE, i, stance.stance(), open && alive, stance == mine));
            }
            out.add(new Button(
                    Kind.TRIBUTE, i, picked, alive && now != Relation.ENEMY && units(faction, picked) >= 1, false));
        }
        return out;
    }

    /** Whole units of {@code resource} in stock: what the HUD shows. */
    static long units(@Nullable FactionState faction, int resource) {
        if (faction == null || resource < 0 || resource >= faction.stock().size()) return 0;
        return Math.floorDiv(faction.stock().get(resource), 1_000L);
    }

    /** The units a tribute click gives: {@link #STEP}, {@link #SHIFT_STEP} with Shift, or what the stock covers when fewer. */
    public static int give(@Nullable FactionState faction, int resource, boolean shift) {
        return (int) Math.max(0, Math.min(shift ? SHIFT_STEP : STEP, units(faction, resource)));
    }

    /**
     * The command a press of {@code button} sends, if it sends one: a stance button the match takes, or a tribute
     * button that can give at least a unit. A disabled button, a picker and a button of no row send nothing.
     */
    public Optional<Command> press(Button button, @Nullable FactionState faction, boolean shift) {
        if (!button.enabled() || button.kind() == Kind.PICK || button.row() < 0 || button.row() >= rows.size()) {
            return Optional.empty();
        }
        FactionSlot to = new FactionSlot(rows.get(button.row()).faction());
        FactionSlot from = new FactionSlot(own);
        return switch (button.kind()) {
            case RELATE -> Optional.of(new SetRelation(from, to, button.arg()));
            case TRIBUTE -> {
                int units = give(faction, button.arg(), shift);
                yield units < 1 ? Optional.empty() : Optional.of(new Tribute(from, to, button.arg(), units));
            }
            case PICK -> Optional.empty();
        };
    }

    /** Where {@code button} is, in a panel whose content starts at ({@code left}, {@code top}); the header is the pickers' row. */
    public HudRect rect(Button button, int left, int top) {
        return switch (button.kind()) {
            case PICK -> new HudRect(left + button.arg() * (PICK_W + GAP), top, PICK_W, BUTTON_H);
            case RELATE ->
                new HudRect(
                        left + NAME_W + stanceIndex(button.arg()) * (BUTTON_W + GAP),
                        rowTop(button.row(), top),
                        BUTTON_W,
                        BUTTON_H);
            case TRIBUTE ->
                new HudRect(left + NAME_W + 3 * (BUTTON_W + GAP) + GAP, rowTop(button.row(), top), TRIBUTE_W, BUTTON_H);
        };
    }

    /** The top of row {@code row}'s line: one line below the pickers' row for each row on show before it. */
    public int rowTop(int row, int top) {
        return top + ROW + (row - scroll) * ROW;
    }

    /** The panel's width and height for its rows. */
    public int width() {
        int stances = NAME_W + 3 * (BUTTON_W + GAP) + GAP + TRIBUTE_W;
        return Math.max(stances, Math.min(resources.size(), MAX_PICK) * (PICK_W + GAP));
    }

    public int height() {
        return ROW * (1 + shown());
    }

    private static int stanceIndex(int stance) {
        return stance; // ALLY, NEUTRAL and ENEMY are 0, 1 and 2: left to right
    }

    /** The button under ({@code x}, {@code y}) in a panel at ({@code left}, {@code top}), if any. */
    public Optional<Button> buttonAt(@Nullable FactionState faction, int left, int top, double x, double y) {
        for (Button b : buttons(faction)) {
            if (rect(b, left, top).contains(x, y)) return Optional.of(b);
        }
        return Optional.empty();
    }
}
