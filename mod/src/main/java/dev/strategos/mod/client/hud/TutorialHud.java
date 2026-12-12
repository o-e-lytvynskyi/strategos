package dev.strategos.mod.client.hud;

import dev.strategos.core.client.camera.CameraRig;
import dev.strategos.core.client.hud.HudLayout;
import dev.strategos.core.client.hud.HudRect;
import dev.strategos.core.client.model.ClientMatchModel;
import dev.strategos.core.client.tutorial.TutorialObjectiveAdapter;
import dev.strategos.core.client.tutorial.TutorialProgress;
import dev.strategos.core.client.tutorial.TutorialProgress.Observation;
import dev.strategos.core.client.tutorial.TutorialProgress.Step;
import dev.strategos.core.protocol.FactionState;
import dev.strategos.core.protocol.FeedbackMsg;
import dev.strategos.core.protocol.MatchJoin;
import dev.strategos.core.protocol.MatchNews;
import dev.strategos.core.protocol.MatchResults;
import dev.strategos.core.protocol.MatchStateMsg;
import dev.strategos.core.protocol.NoticeKind;
import dev.strategos.core.protocol.NoticeMsg;
import dev.strategos.core.protocol.UnitSummary;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.shared.MatchId;
import dev.strategos.mod.client.StrategosClient;
import dev.strategos.mod.client.rts.RtsMode;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import org.jspecify.annotations.Nullable;

/** The match-scoped UI-18 teaching panel. The normal profile hints have their own lifetime. */
final class TutorialHud {
    private static final int TOP = 28;
    private static final int PANEL_WIDTH = 342;
    private static final int MIN_TEXT_WIDTH = 80;
    private static final int PANEL_GAP = 8;
    private static final int MIN_END_GAP = 2;

    private final HudPaint paint;
    private @Nullable MatchId expected;
    private boolean usingConquestResult;
    private boolean joined;
    private long epoch;
    private @Nullable CameraRig camera;
    private @Nullable CameraPosition position;
    private Set<Integer> selected = Set.of();
    private long cameraActions;
    private long ownSelections;
    private long gathered;
    private long buildings;
    private long trainingBatches;
    private boolean combatWon;
    private boolean paused;
    private @Nullable TutorialProgress progress;

    TutorialHud(HudPaint paint) {
        this.paint = paint;
    }

    void begin(MatchId match, boolean useConquestResult) {
        reset();
        expected = match;
        usingConquestResult = useConquestResult;
    }

    void reset() {
        expected = null;
        joined = false;
        camera = null;
        position = null;
        selected = Set.of();
        cameraActions = 0;
        ownSelections = 0;
        gathered = 0;
        buildings = 0;
        trainingBatches = 0;
        combatWon = false;
        paused = false;
        progress = null;
    }

    @Nullable Step step() {
        TutorialProgress current = progress;
        return current == null ? null : current.step();
    }

    boolean paused() {
        return paused;
    }

    static boolean isMatchPaused(@Nullable MatchJoin match, @Nullable MatchStateMsg state) {
        return match != null
                && state != null
                && state.matchId() == match.matchId()
                && state.lifecycle() == MatchStateMsg.Lifecycle.PAUSED;
    }

    static boolean isPaused(@Nullable MatchJoin match, @Nullable MatchStateMsg state, boolean clientPaused) {
        return clientPaused || isMatchPaused(match, state);
    }

    private boolean identify(@Nullable MatchJoin match, long currentEpoch) {
        MatchId target = expected;
        if (target == null) return false;
        if (match == null || match.matchId() != target.value() || (joined && epoch != currentEpoch)) {
            if (joined) reset();
            return false;
        }
        joined = true;
        epoch = currentEpoch;
        return true;
    }

    void feedback(FeedbackMsg message) {
        feedback(StrategosClient.match(), StrategosClient.epoch(), message);
    }

    void feedback(@Nullable MatchJoin match, long currentEpoch, FeedbackMsg message) {
        if (!identify(match, currentEpoch) || !(message instanceof NoticeMsg notice)) return;
        if (notice.kind() == NoticeKind.BUILT) buildings++;
        if (notice.kind() == NoticeKind.TRAINED) trainingBatches++;
    }

    void combatWin(MatchId match) {
        combatWin(match, StrategosClient.match(), StrategosClient.epoch());
    }

    void combatWin(MatchId match, @Nullable MatchJoin current, long currentEpoch) {
        if (match.equals(expected) && identify(current, currentEpoch)) combatWon = true;
    }

    void tick(RtsMode mode) {
        if (expected == null) return;
        MatchJoin match = StrategosClient.match();
        MatchStateMsg state = StrategosClient.state();
        boolean pausedNow = isPaused(match, state, Minecraft.getInstance().isPaused());
        advance(
                match,
                StrategosClient.epoch(),
                mode.rig(),
                mode.active() ? mode.selection().handles() : List.of(),
                StrategosClient.model(),
                pausedNow);
    }

    void advance(
            @Nullable MatchJoin match,
            long currentEpoch,
            @Nullable CameraRig rig,
            List<Integer> selection,
            ClientMatchModel model,
            boolean paused) {
        if (!identify(match, currentEpoch) || match == null) return;
        this.paused = paused;
        if (step() == Step.COMPLETE) return;
        TutorialProgress before = progress;
        boolean allowCurrentSelection = !paused && before != null && before.step() == Step.SELECT;
        Observation sample = sample(match, rig, selection, model, allowCurrentSelection);
        TutorialProgress current = before == null ? TutorialProgress.start(sample) : before;
        boolean completed =
                TutorialObjectiveAdapter.completed(model.scenarioObjectives(), match.matchId(), current.step());
        progress = current.observe(sample, paused, completed);
    }

    private Observation sample(
            MatchJoin match,
            @Nullable CameraRig rig,
            List<Integer> selection,
            ClientMatchModel model,
            boolean allowCurrentSelection) {
        CameraPosition current = rig == null ? null : CameraPosition.from(rig);
        if (rig == camera && current != null && position != null && !current.equals(position)) cameraActions++;
        camera = rig;
        position = current;

        Set<Integer> own = new HashSet<>();
        for (int handle : selection) {
            UnitSummary.Entry unit = model.unit(Handle.index(handle));
            if (unit != null && unit.faction() == match.primaryFaction()) own.add(handle);
        }
        if (!own.isEmpty() && (!selected.containsAll(own) || allowCurrentSelection)) ownSelections++;
        selected = own;

        FactionState faction = model.faction();
        if (faction != null && faction.matchId() == match.matchId() && faction.faction() == match.primaryFaction()) {
            gathered = Math.max(gathered, totalGathered(faction.gathered()));
        }
        MatchNews end = model.end();
        if (usingConquestResult
                && end != null
                && end.matchId() == match.matchId()
                && end.winners().contains(match.primaryFaction())) {
            combatWon = true;
        }
        return new Observation(cameraActions, ownSelections, gathered, buildings, trainingBatches, combatWon ? 1 : 0);
    }

    private static long totalGathered(List<Long> totals) {
        long total = 0;
        for (long amount : totals) {
            if (amount > Long.MAX_VALUE - total) return Long.MAX_VALUE;
            if (amount > 0) total += amount;
        }
        return total;
    }

    boolean click(double x, double y, int button, RtsMode mode) {
        TutorialProgress current = progress;
        if (current == null) return false;
        Layout layout = panel(current.step()).layout();
        if (!layout.bounds().contains(x, y)) return false;
        if (button == 0 && layout.button().contains(x, y)) {
            MatchJoin match = StrategosClient.match();
            if (current.step() == Step.COMPLETE) {
                reset();
            } else {
                skip(
                        match,
                        StrategosClient.epoch(),
                        mode.rig(),
                        mode.selection().handles(),
                        StrategosClient.model());
            }
        }
        return true;
    }

    void skip(
            @Nullable MatchJoin match,
            long currentEpoch,
            @Nullable CameraRig rig,
            List<Integer> selection,
            ClientMatchModel model) {
        TutorialProgress current = progress;
        if (current != null && current.step() != Step.COMPLETE && identify(match, currentEpoch) && match != null) {
            progress = current.skip(sample(match, rig, selection, model, false));
        }
    }

    void draw(GuiGraphics graphics) {
        Step step = step();
        if (step == null) return;
        Panel panel = panel(step);
        Layout layout = panel.layout();
        Font font = Minecraft.getInstance().font;
        int pad = paint.theme.padding();
        int x = layout.bounds().x() + pad;
        int width = layout.textWidth();
        paint.panel(graphics, layout.bounds());
        graphics.drawWordWrap(font, panel.goal(), x, layout.goalY(), width, paint.theme.accent());
        graphics.drawWordWrap(font, panel.hint(), x, layout.hintY(), width, paint.theme.text());
        paint.panel(graphics, layout.button());
        graphics.drawString(
                font, panel.label(), layout.button().x() + pad, layout.button().y() + pad, paint.theme.text(), false);
    }

    private Panel panel(Step step) {
        Minecraft mc = Minecraft.getInstance();
        Font font = mc.font;
        int pad = paint.theme.padding();
        int screenWidth = mc.getWindow().getGuiScaledWidth();
        int screenHeight = mc.getWindow().getGuiScaledHeight();
        boolean complete = step == Step.COMPLETE;
        Component label = Component.translatable(complete ? "strategos.tutorial.done" : "strategos.tutorial.skip");
        Component goal = Component.translatable(step.goalKey());
        if (!complete) {
            goal = Component.translatable(
                    "strategos.tutorial.objective", step.objectiveNumber(), Step.OBJECTIVE_COUNT, goal);
        }
        Component hint = Component.translatable(step.hintKey());
        int buttonWidth = font.width(label) + 2 * pad;
        int textWidth = panelWidth(screenWidth, pad, buttonWidth) - 2 * pad;
        int goalHeight = font.wordWrapHeight(goal, textWidth);
        int hintHeight = font.wordWrapHeight(hint, textWidth);
        MatchJoin match = StrategosClient.match();
        MatchStateMsg state = StrategosClient.state();
        boolean endShown = match != null && StrategosClient.model().end() != null;
        MatchResults results = state == null ? null : state.results();
        int factions = results == null ? 0 : results.factions().size();
        HudRect endBand = endShown ? endBannerBand(screenWidth, screenHeight, font.lineHeight, factions) : null;
        boolean pauseOffset = !endShown && (paused || isMatchPaused(match, state));
        Layout layout = layout(
                screenWidth,
                screenHeight,
                font.lineHeight,
                pad,
                goalHeight,
                hintHeight,
                buttonWidth,
                pauseOffset,
                endBand);
        return new Panel(layout, goal, hint, label);
    }

    static int panelWidth(int screenWidth, int pad, int buttonWidth) {
        int minWidth = Math.max(MIN_TEXT_WIDTH, buttonWidth) + 2 * pad;
        return Math.max(minWidth, Math.min(PANEL_WIDTH, screenWidth - 2 * pad));
    }

    static int pausedTop(int lineHeight) {
        int pauseBannerBottom = HudLayout.MARGIN + HudLayout.BAR_HEIGHT + 10 + 2 * lineHeight;
        return Math.max(TOP, pauseBannerBottom + PANEL_GAP);
    }

    static HudRect endBannerBand(int screenWidth, int screenHeight, int lineHeight, int factions) {
        int headerH = 3 * lineHeight + 24;
        int statsH = factions > 0 ? (5 * (lineHeight + 2)) + lineHeight + 6 : 0;
        int buttonH = lineHeight + 12;
        int height = headerH + statsH + buttonH + 8;
        int y = (screenHeight - height) / 3;
        return new HudRect(0, y, screenWidth, height);
    }

    static Layout layout(
            int screenWidth,
            int screenHeight,
            int lineHeight,
            int pad,
            int goalHeight,
            int hintHeight,
            int buttonWidth,
            boolean paused,
            @Nullable HudRect endBand) {
        int width = panelWidth(screenWidth, pad, buttonWidth);
        int effectiveGoal = Math.max(lineHeight, goalHeight);
        int effectiveHint = Math.max(lineHeight, hintHeight);
        int buttonHeight = lineHeight + 2 * pad;
        int height = effectiveGoal + effectiveHint + buttonHeight + 4 * pad;
        int top = endBand == null && paused ? pausedTop(lineHeight) : TOP;
        if (endBand != null && top + height + PANEL_GAP > endBand.y()) {
            int below = endBand.bottom() + PANEL_GAP;
            int maxTop = screenHeight - pad - height;
            top = below <= maxTop ? below : Math.max(endBand.bottom() + MIN_END_GAP, maxTop);
        }
        int x = Math.max(0, (screenWidth - width) / 2);
        HudRect bounds = new HudRect(x, top, width, height);
        int goalY = top + pad;
        int hintY = goalY + effectiveGoal + pad;
        HudRect button = new HudRect(
                bounds.right() - pad - buttonWidth, bounds.bottom() - pad - buttonHeight, buttonWidth, buttonHeight);
        return new Layout(bounds, button, goalY, hintY, width - 2 * pad);
    }

    record Layout(HudRect bounds, HudRect button, int goalY, int hintY, int textWidth) {}

    private record Panel(Layout layout, Component goal, Component hint, Component label) {}

    private record CameraPosition(double x, double z, double height, double yaw) {
        static CameraPosition from(CameraRig rig) {
            return new CameraPosition(rig.focusX(), rig.focusZ(), rig.height(), rig.yaw());
        }
    }
}
