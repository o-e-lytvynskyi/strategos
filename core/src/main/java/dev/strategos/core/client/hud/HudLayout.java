package dev.strategos.core.client.hud;

import java.util.List;
import java.util.Optional;

/**
 * Where the HUD's parts go (UI-02, 04 §13.5), in GUI pixels for a window of {@code screenWidth} × {@code screenHeight}
 * framebuffer pixels at GUI scale {@code guiScale}, the GUI size rounded up as Minecraft's window rounds it. Everything
 * lies inside the safe area, a margin in from the window's edges, and no two parts overlap. The bottom row holds the
 * minimap on the left, the command card on the right and the selection panel between them, centred and capped in width,
 * with the control-group bar above it; the top row holds the resource bar on the left (the safe width less 100, or 45 %
 * of it where that is more, at most 300) and notices on the right. Drawing and hit-testing use the same rectangles.
 */
public record HudLayout(
        int guiWidth,
        int guiHeight,
        HudRect safe,
        HudRect resourceBar,
        HudRect notices,
        HudRect minimap,
        HudRect groupBar,
        HudRect selectionPanel,
        HudRect commandCard,
        double hudScale) {
    public static final int MARGIN = 4;
    public static final int GAP = 4;
    public static final int BAR_HEIGHT = 12;
    public static final double MIN_HUD_SCALE = 0.75;
    public static final double MAX_HUD_SCALE = 1.50;
    static final int ROW_MIN = 48;
    static final int ROW_MAX = 120;
    static final int SELECTION_MAX = 360;
    static final int RESOURCES_MAX = 300;

    public static HudLayout compute(int screenWidth, int screenHeight, int guiScale) {
        return compute(screenWidth, screenHeight, guiScale, 1.0);
    }

    /** Compute the HUD layout at window size {@code screenWidth} x {@code screenHeight}, GUI scale and HUD scale. */
    public static HudLayout compute(int screenWidth, int screenHeight, int guiScale, double hudScale) {
        if (screenWidth <= 0 || screenHeight <= 0 || guiScale <= 0 || !Double.isFinite(hudScale) || hudScale <= 0) {
            throw new IllegalArgumentException(
                    screenWidth + " x " + screenHeight + " at scale " + guiScale + " (hud " + hudScale + ")");
        }
        double scale = Math.max(MIN_HUD_SCALE, Math.min(MAX_HUD_SCALE, hudScale));
        int w = ceilDiv(screenWidth, guiScale);
        int h = ceilDiv(screenHeight, guiScale);
        HudRect safe = new HudRect(MARGIN, MARGIN, w - 2 * MARGIN, h - 2 * MARGIN);
        int barHeight = scale == 1.0 ? BAR_HEIGHT : clamp((int) Math.round(BAR_HEIGHT * scale), 9, 18);
        int rowMin = scale == 1.0 ? ROW_MIN : (int) Math.round(ROW_MIN * scale);
        int rowMax = scale == 1.0 ? ROW_MAX : (int) Math.round(ROW_MAX * scale);
        int selectionMax = scale == 1.0 ? SELECTION_MAX : (int) Math.round(SELECTION_MAX * scale);
        int resourcesMax = scale == 1.0 ? RESOURCES_MAX : (int) Math.round(RESOURCES_MAX * scale);
        int row = clamp((int) Math.round(h * 0.24 * scale), rowMin, rowMax);
        int bottom = safe.bottom() - row;
        HudRect minimap = new HudRect(safe.x(), bottom, row, row);
        int cardWidth = Math.round(row * 1.6f);
        HudRect card = new HudRect(safe.right() - cardWidth, bottom, cardWidth, row);
        int between = card.x() - GAP - (minimap.right() + GAP);
        int selectionWidth = Math.min(between, selectionMax);
        int selectionHeight = row - barHeight - GAP;
        int selectionX = minimap.right() + GAP + (between - selectionWidth) / 2;
        HudRect selection = new HudRect(selectionX, safe.bottom() - selectionHeight, selectionWidth, selectionHeight);
        HudRect groups = new HudRect(selectionX, selection.y() - GAP - barHeight, selectionWidth, barHeight);
        int resourceWidth = Math.min(resourcesMax, Math.max(Math.round(safe.width() * 0.45f), safe.width() - 100));
        HudRect resources = new HudRect(safe.x(), safe.y(), resourceWidth, barHeight);
        HudRect notices =
                new HudRect(resources.right() + GAP, safe.y(), safe.right() - resources.right() - GAP, barHeight);
        return new HudLayout(w, h, safe, resources, notices, minimap, groups, selection, card, scale);
    }

    /** Top-left objective panel, within the gap between the resource bar and the bottom row. */
    public Optional<HudRect> scenarioObjectives(int requestedLines) {
        int y = resourceBar.bottom() + GAP;
        int bottom = Math.min(minimap.y(), groupBar.y()) - GAP;
        int lines = Math.min(requestedLines, (bottom - y - 6) / 10);
        int width = Math.min(240, safe.width());
        if (lines < 2 || width < 80) return Optional.empty();
        return Optional.of(new HudRect(safe.x(), y, width, 6 + lines * 10));
    }

    /** Optional replay controls, immediately above the normal bottom row. */
    public ReplayBarLayout replayBar() {
        int width = Math.min(scaled(480), safe.width());
        int x = safe.x() + (safe.width() - width) / 2;
        int y = Math.max(resourceBar.bottom() + GAP, Math.min(minimap.y(), groupBar.y()) - scaled(24));
        int buttonHeight = scaled(16);
        int time = Math.min(scaled(96), width / 4);
        int inset = scaled(2);
        // Leave room for the timeline even when the panel is already as wide as the screen allows.
        int buttonBudget = Math.max(1, (width - time - 7 * inset - 2) / 3);
        int buttonWidth = Math.min(scaled(Math.min(40, width / 8)), buttonBudget);
        int left = x + 2 * buttonWidth + 4 * inset;
        HudRect panel = new HudRect(x, y, width, buttonHeight + 2 * inset);
        int timeX = panel.right() - buttonWidth - time - 2 * inset;
        return new ReplayBarLayout(
                panel,
                new HudRect(x + inset, y + inset, buttonWidth, buttonHeight),
                new HudRect(x + buttonWidth + 2 * inset, y + inset, buttonWidth, buttonHeight),
                new HudRect(left, y + inset, Math.max(1, timeX - left - inset), buttonHeight),
                new HudRect(timeX, y + inset, time, buttonHeight),
                new HudRect(panel.right() - buttonWidth - inset, y + inset, buttonWidth, buttonHeight));
    }

    private int scaled(int pixels) {
        return (int) Math.round(pixels * hudScale);
    }

    public record ReplayBarLayout(
            HudRect panel, HudRect play, HudRect speed, HudRect timeline, HudRect time, HudRect exit) {
        public float fractionAt(double x) {
            return (float) Math.clamp((x - timeline.x()) / Math.max(1, timeline.width() - 1), 0, 1);
        }
    }

    /** The parts, for checks that go over all of them. */
    public List<HudRect> parts() {
        return List.of(resourceBar, notices, minimap, groupBar, selectionPanel, commandCard);
    }

    /**
     * A tooltip of {@code width} × {@code height} beside the cursor at ({@code cursorX}, {@code cursorY}): below and to
     * the right, flipped to the other side where it would leave the safe area, and clamped inside it.
     */
    public HudRect tooltip(int width, int height, double cursorX, double cursorY) {
        int x = (int) Math.round(cursorX) + 8;
        int y = (int) Math.round(cursorY) + 8;
        if (x + width > safe.right()) {
            x = (int) Math.round(cursorX) - 8 - width;
        }
        if (y + height > safe.bottom()) {
            y = (int) Math.round(cursorY) - 8 - height;
        }
        x = clamp(x, safe.x(), Math.max(safe.x(), safe.right() - width));
        y = clamp(y, safe.y(), Math.max(safe.y(), safe.bottom() - height));
        return new HudRect(x, y, Math.min(width, safe.width()), Math.min(height, safe.height()));
    }

    private static int ceilDiv(int a, int b) {
        return (a + b - 1) / b;
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}
