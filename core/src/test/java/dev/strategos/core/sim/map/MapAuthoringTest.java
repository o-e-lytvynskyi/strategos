package dev.strategos.core.sim.map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.strategos.core.content.StartSlot;
import dev.strategos.core.shared.TemplateId;
import org.junit.jupiter.api.Test;

final class MapAuthoringTest {
    private static MapAuthoring draft() {
        return MapAuthoring.begin(MapAuthoring.Bounds.between(-80, 10, 20, 47, 41, 147));
    }

    @Test
    void normalizesBoundsAndStoresImmutableMapLocalMarks() {
        MapAuthoring.Bounds box = MapAuthoring.Bounds.between(47, 41, 147, -80, 10, 20);
        assertThat(box.width()).isEqualTo(128);
        assertThat(box.depth()).isEqualTo(128);
        assertThat(box.height()).isEqualTo(32);
        MapAuthoring original = MapAuthoring.begin(box);
        MapAuthoring changed = original.markStart(-70, 18, 30, 90f)
                .markStart(37, 18, 137, 270f)
                .markResource(new TemplateId("strategos:building/quarry"), -60, 18, 30)
                .markTreasure(new TemplateId("strategos:treasure/iron_cache"), -50, 18, 35);
        assertThat(original.starts()).isEmpty();
        assertThat(original.population().nodes()).isEmpty();
        assertThat(original.population().treasures()).isEmpty();
        assertThat(changed.starts()).containsExactly(new StartSlot(10, 8, 10, 90f), new StartSlot(117, 8, 117, 270f));
        assertThat(changed.population().nodes().getFirst().x()).isEqualTo(20);
        assertThat(changed.population().nodes().getFirst().y()).isEqualTo(8);
        assertThat(changed.population().nodes().getFirst().z()).isEqualTo(10);
        assertThat(changed.population().treasures().getFirst().template())
                .isEqualTo(new TemplateId("strategos:treasure/iron_cache"));
        assertThat(changed.population().treasures().getFirst().x()).isEqualTo(30);
        assertThat(changed.population().treasures().getFirst().y()).isEqualTo(8);
        assertThat(changed.population().treasures().getFirst().z()).isEqualTo(15);
        assertThatThrownBy(() -> changed.starts().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> changed.population().nodes().clear())
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> changed.population().treasures().clear())
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void rejectsOversizedAndOverflowingRegionsBeforeCapture() {
        assertThatIllegalArgumentException().isThrownBy(() -> MapAuthoring.Bounds.between(0, 0, 0, 6, 20, 7));
        assertThatIllegalArgumentException().isThrownBy(() -> MapAuthoring.Bounds.between(0, 0, 0, 7, 20, 6));
        assertThat(MapAuthoring.Bounds.between(0, 0, 0, 7, 20, 7).width()).isEqualTo(8);
        assertThat(MapAuthoring.Bounds.between(0, 0, 0, 7, 20, 7).depth()).isEqualTo(8);
        assertThatIllegalArgumentException().isThrownBy(() -> MapAuthoring.Bounds.between(0, 0, 0, 512, 20, 63));
        assertThatIllegalArgumentException().isThrownBy(() -> MapAuthoring.Bounds.between(0, 0, 0, 63, 128, 63));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> MapAuthoring.Bounds.between(Integer.MIN_VALUE, 0, 0, Integer.MAX_VALUE, 20, 63));
        assertThat(MapAuthoring.Bounds.between(0, 0, 0, 511, 127, 511).width()).isEqualTo(512);
    }

    @Test
    void rejectsOutOfBoundsDuplicateAndExcessiveMarks() {
        MapAuthoring first = draft().markStart(-70, 18, 30, 0f);
        assertThatIllegalArgumentException().isThrownBy(() -> first.markStart(-81, 18, 30, 0f));
        assertThatIllegalArgumentException().isThrownBy(() -> first.markStart(-70, 42, 30, 0f));
        assertThatIllegalArgumentException().isThrownBy(() -> first.markStart(-70, 18, 30, 90f));
        assertThatIllegalArgumentException().isThrownBy(() -> first.markStart(-60, 18, 30, Float.NaN));
        MapAuthoring full =
                first.markStart(-50, 18, 30, 0f).markStart(-30, 18, 30, 0f).markStart(-10, 18, 30, 0f);
        assertThatIllegalArgumentException().isThrownBy(() -> full.markStart(10, 18, 30, 0f));
        TemplateId quarry = new TemplateId("strategos:building/quarry");
        MapAuthoring node = first.markResource(quarry, -60, 18, 30);
        assertThatIllegalArgumentException().isThrownBy(() -> node.markResource(quarry, -60, 18, 30));
        assertThatIllegalArgumentException().isThrownBy(() -> first.markResource(quarry, -70, 18, 30));
        assertThatIllegalArgumentException().isThrownBy(() -> first.markResource(quarry, 48, 18, 30));
        TemplateId cache = new TemplateId("strategos:treasure/iron_cache");
        MapAuthoring withTreasure = node.markTreasure(cache, -50, 18, 30);
        assertThatIllegalArgumentException().isThrownBy(() -> withTreasure.markTreasure(cache, -50, 18, 30));
        assertThatIllegalArgumentException().isThrownBy(() -> node.markTreasure(cache, -60, 18, 30));
        assertThatIllegalArgumentException().isThrownBy(() -> first.markTreasure(cache, -70, 18, 30));
        assertThatIllegalArgumentException().isThrownBy(() -> withTreasure.markResource(quarry, -50, 18, 30));
        assertThatIllegalArgumentException().isThrownBy(() -> first.markTreasure(cache, 48, 18, 30));
        assertThatIllegalArgumentException().isThrownBy(() -> first.markTreasure(cache, -50, 42, 30));
    }
}
