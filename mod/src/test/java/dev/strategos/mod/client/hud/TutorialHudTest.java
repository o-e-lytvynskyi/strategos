package dev.strategos.mod.client.hud;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.client.camera.CameraLimits;
import dev.strategos.core.client.camera.CameraRig;
import dev.strategos.core.client.hud.HudRect;
import dev.strategos.core.client.model.ClientMatchModel;
import dev.strategos.core.client.tutorial.TutorialProgress.Step;
import dev.strategos.core.protocol.FactionState;
import dev.strategos.core.protocol.MatchJoin;
import dev.strategos.core.protocol.MatchNews;
import dev.strategos.core.protocol.MatchStateMsg;
import dev.strategos.core.protocol.NoticeKind;
import dev.strategos.core.protocol.NoticeMsg;
import dev.strategos.core.protocol.UnitSummary;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.shared.MatchId;
import dev.strategos.core.shared.PlayerSlot;
import java.util.List;
import org.junit.jupiter.api.Test;

class TutorialHudTest {
    private static final int MATCH = 7;
    private static final long EPOCH = 2;
    private static final MatchId ID = new MatchId(MATCH);
    private static final int OWN = Handle.of(1, 1);
    private static final int ENEMY = Handle.of(2, 1);

    private final MatchJoin join = join(MATCH);
    private final ClientMatchModel model = new ClientMatchModel();
    private final TutorialHud hud = new TutorialHud(new HudPaint());
    private final CameraRig rig = new CameraRig(new CameraLimits(0, 0, 32, 32, 0), 2, 2, 0, 0);

    @Test
    void normalMatchesAndReusedIdsNeverStartTutorials() {
        advance(List.of(), false);
        assertThat(hud.step()).isNull();
        hud.begin(ID, true);
        hud.advance(join(MATCH + 1), EPOCH, rig, List.of(), model, false);
        assertThat(hud.step()).isNull();
        advance(List.of(), false);
        assertThat(hud.step()).isEqualTo(Step.CAMERA);
        hud.advance(join, EPOCH + 1, rig, List.of(), model, false);
        assertThat(hud.step()).isNull();
        hud.advance(join, EPOCH + 1, rig, List.of(), model, false);
        assertThat(hud.step()).isNull();
    }

    @Test
    void usesEffectiveCameraMovementOwnSelectionAndGatheredResources() {
        hud.begin(ID, false);
        model.accept(new UnitSummary(MATCH, 1, List.of(unit(OWN, 0), unit(ENEMY, 1))), MATCH);
        model.accept(faction(1, 10, 4), MATCH);
        advance(List.of(), false);
        advance(List.of(), false);
        assertThat(hud.step()).isEqualTo(Step.CAMERA);
        rig.jumpTo(10, 10, 0);
        advance(List.of(), false);
        assertThat(hud.step()).isEqualTo(Step.SELECT);
        advance(List.of(ENEMY), false);
        assertThat(hud.step()).isEqualTo(Step.SELECT);
        advance(List.of(OWN), false);
        assertThat(hud.step()).isEqualTo(Step.GATHER);
        model.accept(faction(2, 500, 4), MATCH);
        advance(List.of(OWN), false);
        assertThat(hud.step()).isEqualTo(Step.GATHER);
        model.accept(faction(3, 505, 9), MATCH);
        advance(List.of(OWN), false);
        assertThat(hud.step()).isEqualTo(Step.BUILD);
    }

    @Test
    void countsOnlyAuthoritativeConstructionAndTrainingNotices() {
        startAt(Step.BUILD, false);
        notice(NoticeKind.ORDER_FAILED);
        advance(List.of(), false);
        assertThat(hud.step()).isEqualTo(Step.BUILD);
        notice(NoticeKind.BUILT);
        advance(List.of(), false);
        assertThat(hud.step()).isEqualTo(Step.TRAIN);

        model.accept(new UnitSummary(MATCH, 1, List.of(unit(OWN, 0))), MATCH);
        advance(List.of(), false);
        assertThat(hud.step()).isEqualTo(Step.TRAIN);
        notice(NoticeKind.TRAINED);
        advance(List.of(), false);
        assertThat(hud.step()).isEqualTo(Step.FIGHT);
    }

    @Test
    void victoryRequiresTheOptedInConquestResultOrExplicitCombatSignal() {
        startAt(Step.FIGHT, true);
        model.accept(new UnitSummary(MATCH, 1, List.of(unit(ENEMY, 1))), MATCH);
        advance(List.of(), false);
        model.accept(new UnitSummary(MATCH, 2, List.of()), MATCH);
        advance(List.of(), false);
        assertThat(hud.step()).isEqualTo(Step.FIGHT);
        model.accept(new MatchNews(MATCH, 3, MatchNews.ENDED, 1, 3), MATCH);
        advance(List.of(), false);
        assertThat(hud.step()).isEqualTo(Step.FIGHT);
        model.accept(new MatchNews(MATCH, 4, MatchNews.ENDED, 0, 4), MATCH);
        advance(List.of(), false);
        assertThat(hud.step()).isEqualTo(Step.COMPLETE);

        model.clear();
        startAt(Step.FIGHT, false);
        model.accept(new MatchNews(MATCH, 4, MatchNews.ENDED, 0, 4), MATCH);
        advance(List.of(), false);
        assertThat(hud.step()).isEqualTo(Step.FIGHT);
        hud.combatWin(new MatchId(MATCH + 1), join, EPOCH);
        advance(List.of(), false);
        assertThat(hud.step()).isEqualTo(Step.FIGHT);
        hud.combatWin(ID, join, EPOCH);
        advance(List.of(), false);
        assertThat(hud.step()).isEqualTo(Step.COMPLETE);
    }

    @Test
    void pauseRejectsOutcomesButAllowsEachObjectiveToBeSkipped() {
        startAt(Step.BUILD, false);
        advance(List.of(), true);
        notice(NoticeKind.BUILT);
        advance(List.of(), true);
        assertThat(hud.step()).isEqualTo(Step.BUILD);
        skip();
        assertThat(hud.step()).isEqualTo(Step.TRAIN);
        notice(NoticeKind.TRAINED);
        advance(List.of(), false);
        assertThat(hud.step()).isEqualTo(Step.TRAIN);
        skip();
        skip();
        skip();
        assertThat(hud.step()).isEqualTo(Step.COMPLETE);
        hud.reset();
        assertThat(hud.step()).isNull();
    }

    @Test
    void pausedLayoutShiftsBelowPauseBanner() {
        HudRect pauseBanner = new HudRect(240, 20, 160, 24);
        TutorialHud.Layout normal = TutorialHud.layout(640, 360, 9, 3, 9, 18, 56, false, null);
        TutorialHud.Layout paused = TutorialHud.layout(640, 360, 9, 3, 9, 18, 56, true, null);

        assertThat(normal.bounds().y()).isEqualTo(28);
        assertThat(paused.bounds().y()).isGreaterThan(pauseBanner.bottom());
        assertThat(paused.bounds().overlaps(pauseBanner)).isFalse();
    }

    @Test
    void dynamicHeightAndClampedWidthPreventOverlapOnWrappedHintsAndNarrowScreens() {
        TutorialHud.Layout shortHint = TutorialHud.layout(640, 360, 9, 3, 9, 18, 60, false, null);
        TutorialHud.Layout longHint = TutorialHud.layout(640, 360, 9, 3, 18, 63, 60, false, null);
        TutorialHud.Layout narrow = TutorialHud.layout(60, 360, 9, 3, 18, 54, 64, false, null);

        assertThat(longHint.bounds().height()).isGreaterThan(shortHint.bounds().height());
        assertThat(longHint.hintY()).isGreaterThanOrEqualTo(longHint.goalY() + 18);
        assertThat(longHint.button().y()).isGreaterThanOrEqualTo(longHint.hintY() + 63);
        assertThat(longHint.button().inside(longHint.bounds())).isTrue();

        assertThat(narrow.bounds().width()).isGreaterThanOrEqualTo(64 + 6);
        assertThat(narrow.textWidth()).isGreaterThan(0);
        assertThat(narrow.button().inside(narrow.bounds())).isTrue();
        assertThat(narrow.button().y()).isGreaterThanOrEqualTo(narrow.hintY() + 54);
    }

    @Test
    void endBannerLayoutNeverOverlapsMatchEndPanel() {
        for (int screenHeight : new int[] {240, 270, 360, 540}) {
            for (int factions : new int[] {0, 2}) {
                HudRect endBand = TutorialHud.endBannerBand(640, screenHeight, 9, factions);
                TutorialHud.Layout layout = TutorialHud.layout(640, screenHeight, 9, 3, 9, 18, 40, false, endBand);
                assertThat(layout.bounds().overlaps(endBand)).isFalse();
                assertThat(layout.button().inside(layout.bounds())).isTrue();
            }
        }
    }

    @Test
    void preSelectedOwnUnitCompletesSelectWithoutDeselectingFirst() {
        hud.begin(ID, false);
        model.accept(new UnitSummary(MATCH, 1, List.of(unit(OWN, 0), unit(ENEMY, 1))), MATCH);
        advance(List.of(OWN), false);
        assertThat(hud.step()).isEqualTo(Step.CAMERA);

        rig.jumpTo(10, 10, 0);
        advance(List.of(OWN), false);
        assertThat(hud.step()).isEqualTo(Step.SELECT);

        advance(List.of(OWN), true);
        assertThat(hud.step()).isEqualTo(Step.SELECT);
        advance(List.of(OWN), false);
        assertThat(hud.step()).isEqualTo(Step.SELECT);
        advance(List.of(OWN), false);
        assertThat(hud.step()).isEqualTo(Step.GATHER);
        advance(List.of(OWN), false);
        assertThat(hud.step()).isEqualTo(Step.GATHER);

        hud.begin(ID, false);
        advance(List.of(ENEMY), false);
        rig.jumpTo(20, 20, 0);
        advance(List.of(ENEMY), false);
        assertThat(hud.step()).isEqualTo(Step.SELECT);
        advance(List.of(ENEMY), false);
        assertThat(hud.step()).isEqualTo(Step.SELECT);
    }

    @Test
    void singleplayerClientPausePausesTutorialEvenWhileMatchLifecycleIsRunning() {
        MatchStateMsg running = new MatchStateMsg(MATCH, MatchStateMsg.Lifecycle.RUNNING, 10);
        MatchStateMsg pausedSame = new MatchStateMsg(MATCH, MatchStateMsg.Lifecycle.PAUSED, 10);
        MatchStateMsg pausedOther = new MatchStateMsg(MATCH + 1, MatchStateMsg.Lifecycle.PAUSED, 10);

        assertThat(TutorialHud.isPaused(join, running, false)).isFalse();
        assertThat(TutorialHud.isPaused(join, running, true)).isTrue();
        assertThat(TutorialHud.isPaused(join, null, true)).isTrue();
        assertThat(TutorialHud.isPaused(join, pausedSame, false)).isTrue();
        assertThat(TutorialHud.isPaused(join, pausedOther, false)).isFalse();

        startAt(Step.BUILD, false);
        boolean singleplayerPaused = TutorialHud.isPaused(join, running, true);
        advance(List.of(), singleplayerPaused);
        assertThat(hud.paused()).isTrue();
        notice(NoticeKind.BUILT);
        advance(List.of(), singleplayerPaused);
        assertThat(hud.step()).isEqualTo(Step.BUILD);
        advance(List.of(), TutorialHud.isPaused(join, running, false));
        assertThat(hud.paused()).isFalse();
    }

    private void startAt(Step step, boolean conquestResult) {
        hud.begin(ID, conquestResult);
        advance(List.of(), false);
        for (int i = 1; i < step.objectiveNumber(); i++) skip();
    }

    private void skip() {
        hud.skip(join, EPOCH, rig, List.of(), model);
    }

    private void advance(List<Integer> selection, boolean paused) {
        hud.advance(join, EPOCH, rig, selection, model, paused);
    }

    private void notice(NoticeKind kind) {
        hud.feedback(join, EPOCH, new NoticeMsg(kind, OWN, "test"));
    }

    private static MatchJoin join(int id) {
        return new MatchJoin(id, 0, 0, 0, 32, 32, 0, 32, 2, new PlayerSlot(0), "");
    }

    private static UnitSummary.Entry unit(int handle, int faction) {
        return new UnitSummary.Entry(Handle.index(handle), faction, 0, 0, 0, 0);
    }

    private static FactionState faction(long tick, long stock, long gathered) {
        return new FactionState(MATCH, 0, tick, List.of(stock), List.of(gathered), List.of(0L), 0, 0, 0, List.of(0));
    }
}
