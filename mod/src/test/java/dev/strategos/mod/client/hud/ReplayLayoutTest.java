package dev.strategos.mod.client.hud;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.client.hud.HudLayout;
import java.util.List;
import org.junit.jupiter.api.Test;

class ReplayLayoutTest {
    @Test
    void hudScaleEnlargesPanelAndEveryButton() {
        var original = HudLayout.compute(1920, 1080, 2, 1.0).replayBar();
        var enlarged = HudLayout.compute(1920, 1080, 2, 1.25).replayBar();
        assertThat(original.play().width()).isEqualTo(40);
        assertThat(original.play().height()).isEqualTo(16);
        assertThat(enlarged.panel().width()).isGreaterThan(original.panel().width());
        assertThat(enlarged.panel().height()).isGreaterThan(original.panel().height());
        assertThat(enlarged.play().width()).isEqualTo(50);
        assertThat(enlarged.play().height()).isEqualTo(20);
        assertThat(enlarged.speed().width()).isEqualTo(enlarged.play().width());
        assertThat(enlarged.exit().height()).isEqualTo(enlarged.play().height());
    }

    @Test
    void controlsStillGrowWhenThePanelIsLimitedByWindowWidth() {
        var original = HudLayout.compute(1280, 720, 4, 1.0).replayBar();
        var enlarged = HudLayout.compute(1280, 720, 4, 1.25).replayBar();
        assertThat(enlarged.panel().width()).isEqualTo(original.panel().width());
        assertThat(enlarged.play().width()).isGreaterThan(original.play().width());
        assertThat(enlarged.play().height()).isGreaterThan(original.play().height());
        assertThat(enlarged.timeline().width()).isGreaterThan(1);
    }

    @Test
    void sharedControlsStayApartAndOutsideTheNormalHud() {
        for (int scale = 1; scale <= 4; scale++) {
            for (double hudScale : new double[] {0.75, 1.0, 1.50}) {
                var hud = HudLayout.compute(1280, 720, scale, hudScale);
                var bar = hud.replayBar();
                assertThat(bar.panel().inside(hud.safe())).isTrue();
                assertThat(hud.parts()).hasSize(6).noneMatch(bar.panel()::overlaps);
                var controls = List.of(bar.play(), bar.speed(), bar.timeline(), bar.time(), bar.exit());
                for (int i = 0; i < controls.size(); i++) {
                    assertThat(controls.get(i).inside(bar.panel())).isTrue();
                    for (int j = i + 1; j < controls.size(); j++) {
                        assertThat(controls.get(i).overlaps(controls.get(j))).isFalse();
                    }
                }
                assertThat(bar.fractionAt(bar.timeline().x() - 1)).isZero();
                assertThat(bar.fractionAt(bar.timeline().right() - 1)).isEqualTo(1);
            }
        }
    }
}
