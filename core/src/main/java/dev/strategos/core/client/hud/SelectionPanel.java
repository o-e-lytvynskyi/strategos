package dev.strategos.core.client.hud;

import dev.strategos.core.content.PromotionDef;
import dev.strategos.core.protocol.BuildingState;
import dev.strategos.core.protocol.DepositState;
import dev.strategos.core.protocol.UnitDetail;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * The selection panel's view-model (UI-06): several units as an icon per type with its count, the largest group
 * first; one unit's details (template, faction, hit points and their most, state, and the load it carries) from
 * {@code unit_detail}; or one building's entry from {@code building_state}, its queue as a row of icons, the head's
 * progress over it, that a click cancels; or one deposit's amount left (ECO-08). Its layout puts a 16-pixel icon at the top left with two lines of text beside
 * it and the queue's row, or a third line, at the bottom; drawing and clicks use the same cells.
 */
public record SelectionPanel(
        Kind kind,
        SelectionSummary summary,
        @Nullable Unit unit,
        BuildingState.@Nullable Entry building,
        DepositState.@Nullable Entry deposit) {
    /** An item icon's side, in GUI pixels. */
    public static final int ICON = 16;

    /** The gap between icons. */
    public static final int GAP = 2;

    /** The rows of text beside the icon and below it, and the height of one. */
    public static final int LINE = 10;

    /** The capture bar's height, in GUI pixels. */
    public static final int CAPTURE_BAR = 4;

    public static final SelectionPanel EMPTY = new SelectionPanel(Kind.EMPTY, SelectionSummary.EMPTY, null, null, null);

    /** What the panel shows. */
    public enum Kind {
        EMPTY,
        TYPES,
        UNIT,
        BUILDING,
        DEPOSIT
    }

    /** One unit's details; {@code carried} is the resource's index, -1 for none, {@code load} in thousandths. */
    public record Unit(
            int handle,
            int template,
            int faction,
            float health,
            float maxHealth,
            int state,
            int carried,
            long load,
            boolean own,
            UnitDetail.Standing standing,
            int cargo) {
        /** A unit that is no transport, or whose cargo is not known. */
        public Unit(
                int handle,
                int template,
                int faction,
                float health,
                float maxHealth,
                int state,
                int carried,
                long load,
                boolean own,
                UnitDetail.Standing standing) {
            this(
                    handle,
                    template,
                    faction,
                    health,
                    maxHealth,
                    state,
                    carried,
                    load,
                    own,
                    standing,
                    UnitDetail.NO_CARGO);
        }

        /** An own unit's, from its {@code unit_detail}. */
        public static Unit of(UnitDetail.Unit d, int faction) {
            return new Unit(
                    d.handle(),
                    d.template(),
                    faction,
                    d.health(),
                    d.maxHealth(),
                    d.state(),
                    d.carried(),
                    d.load(),
                    true,
                    d.standing(),
                    d.cargo());
        }
    }

    /**
     * A unit's rank line (CMB-11): its rank and its experience toward the next, in whole points, or at its top rank the
     * experience alone; empty for a unit that has earned nothing.
     */
    public static String rankLine(UnitDetail.Standing s) {
        if (s.equals(UnitDetail.Standing.NONE)) {
            return "";
        }
        String earned =
                s.experience() / PromotionDef.SCALE + (s.next() > 0 ? " / " + s.next() / PromotionDef.SCALE : "");
        return "Rank " + s.rank() + " · " + earned + " XP";
    }

    /** From what is selected, no deposit among it. */
    public static SelectionPanel of(
            SelectionSummary summary, @Nullable Unit unit, BuildingState.@Nullable Entry building) {
        return of(summary, unit, building, null);
    }

    /**
     * From what is selected: a deposit or a building shown alone; else one unit's details when one is selected or
     * inspected and known; else the types.
     */
    public static SelectionPanel of(
            SelectionSummary summary,
            @Nullable Unit unit,
            BuildingState.@Nullable Entry building,
            DepositState.@Nullable Entry deposit) {
        if (deposit != null) {
            return new SelectionPanel(Kind.DEPOSIT, summary, null, null, deposit);
        }
        if (building != null) {
            return new SelectionPanel(Kind.BUILDING, summary, null, building, null);
        }
        if (unit != null && summary.total() <= 1) {
            return new SelectionPanel(Kind.UNIT, summary, unit, null, null);
        }
        if (summary.total() == 0) {
            return EMPTY;
        }
        return new SelectionPanel(Kind.TYPES, summary, null, null, null);
    }

    /** A deposit's amount line: what it has left of its most, or that it is empty. */
    public static String depositLine(DepositState.Entry d, String resource) {
        return d.left() == 0 ? "Exhausted" : d.left() + " / " + d.most() + " " + resource + " left";
    }

    /** The icon at the top left of panel {@code panel}. */
    public static HudRect icon(HudRect panel, int padding) {
        return new HudRect(panel.x() + padding, panel.y() + padding, ICON, ICON);
    }

    /** Where text line {@code n} starts, x then y: lines 0 and 1 beside the icon, line 2 on below it. */
    public static int[] line(HudRect panel, int padding, int n) {
        int x = n < 2 ? panel.x() + padding + ICON + 4 : panel.x() + padding;
        int y = panel.y() + padding + n * LINE + (n < 2 ? 0 : 1);
        return new int[] {x, y};
    }

    /** The capture bar (CMB-10): the panel's inner width, on text line 2's row, {@value #CAPTURE_BAR} pixels tall. */
    public static HudRect captureBar(HudRect panel, int padding) {
        return new HudRect(
                panel.x() + padding,
                panel.y() + padding + 2 * LINE + 1,
                Math.max(0, panel.width() - 2 * padding),
                CAPTURE_BAR);
    }

    /**
     * The slot of a share that is a faction's past the players': Gaia's, which the ground of a cut-off building pays
     * (TERR-04), drawn in a neutral grey rather than a player's colour ({@link #captureColour}).
     */
    public static final int GAIA_SLOT = -1;

    /**
     * The capture bar's segments, {faction, x, width} by faction index, tiling the bar: each faction's share of the
     * building's capture points. Empty for a building with no capture open.
     *
     * <p>{@code factions} is the match's count of player factions: a share in a later slot is Gaia's, and takes the
     * index {@link #GAIA_SLOT} rather than its slot, so a bar of three slots in a two-player match draws no third colour.
     */
    public static java.util.List<int[]> captureSegments(HudRect bar, BuildingState.Entry building) {
        return captureSegments(bar, building, Integer.MAX_VALUE);
    }

    /**
     * {@link #captureSegments(HudRect, BuildingState.Entry)} in a match of {@code players} player factions: a share in
     * a slot past theirs — Gaia's — is the segment {@link #GAIA_SLOT}, painted grey.
     */
    public static java.util.List<int[]> captureSegments(HudRect bar, BuildingState.Entry building, int players) {
        java.util.List<int[]> out = new java.util.ArrayList<>();
        int total =
                building.captureShares().stream().mapToInt(Integer::intValue).sum();
        if (total <= 0) {
            return out;
        }
        int sum = 0;
        int from = bar.x();
        for (int f = 0; f < building.captureShares().size(); f++) {
            int share = building.captureShares().get(f);
            if (share == 0) {
                continue;
            }
            sum += share;
            int to = bar.x() + (int) Math.round((double) bar.width() * sum / total);
            if (to > from) {
                out.add(new int[] {f < players ? f : GAIA_SLOT, from, to - from});
            }
            from = to;
        }
        return out;
    }

    /** The colour of a capture segment's faction index: a player's from {@code theme}, Gaia's its neutral grey. */
    public static int captureColour(HudTheme theme, int faction) {
        return faction == GAIA_SLOT ? theme.dimText() : theme.faction(faction);
    }

    /** Queue entry {@code k}'s cell, along the bottom. */
    public static HudRect queueCell(HudRect panel, int padding, int k) {
        return new HudRect(panel.x() + padding + k * (ICON + GAP), panel.bottom() - padding - ICON, ICON, ICON);
    }

    /** How many type icons fit the panel. */
    public static int typeCapacity(HudRect panel, int padding) {
        return columns(panel, padding) * Math.max(0, (panel.height() - 2 * padding + GAP) / (ICON + GAP));
    }

    /** Type {@code k}'s icon cell, in rows from the top left. */
    public static HudRect typeCell(HudRect panel, int padding, int k) {
        int columns = Math.max(1, columns(panel, padding));
        return new HudRect(
                panel.x() + padding + (k % columns) * (ICON + GAP),
                panel.y() + padding + (k / columns) * (ICON + GAP),
                ICON,
                ICON);
    }

    /** The queue entry under GUI point ({@code x}, {@code y}), or -1. */
    public int queueAt(HudRect panel, int padding, double x, double y) {
        BuildingState.Entry b = building;
        if (b == null) {
            return -1;
        }
        List<Integer> queue = b.queue();
        for (int k = 0; k < queue.size(); k++) {
            if (queueCell(panel, padding, k).contains(x, y)) {
                return k;
            }
        }
        return -1;
    }

    private static int columns(HudRect panel, int padding) {
        return Math.max(0, (panel.width() - 2 * padding + GAP) / (ICON + GAP));
    }
}
