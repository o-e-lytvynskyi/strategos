package dev.strategos.mod.server.match;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.sim.map.MapAuthoring;
import java.util.UUID;
import org.junit.jupiter.api.Test;

final class MapDraftsTest {
    private static final UUID OWNER = new UUID(0, 1);
    private static final String WORLD = "minecraft:overworld";
    private static final MapAuthoring.Bounds BOUNDS = MapAuthoring.Bounds.between(0, 0, 0, 63, 31, 63);
    private static final TemplateId QUARRY = new TemplateId("strategos:building/quarry");
    private static final TemplateId IRON_CACHE = new TemplateId("strategos:treasure/iron_cache");

    @Test
    void draftsBelongToOnePlayerAndDimensionAndInvalidEditsKeepThePreviousDraft() {
        MapDrafts drafts = new MapDrafts();
        drafts.begin(OWNER, WORLD, BOUNDS);
        drafts.begin(OWNER, "minecraft:the_nether", BOUNDS);
        UUID other = new UUID(0, 2);
        drafts.begin(other, WORLD, BOUNDS);
        drafts.markStart(OWNER, WORLD, 8, 9, 8, 90f);
        drafts.markResource(OWNER, WORLD, QUARRY, 16, 9, 16);
        drafts.markTreasure(OWNER, WORLD, IRON_CACHE, 24, 9, 24);
        assertThat(drafts.require(OWNER, WORLD).starts()).hasSize(1);
        assertThat(drafts.require(OWNER, WORLD).population().nodes()).hasSize(1);
        assertThat(drafts.require(OWNER, WORLD).population().treasures()).hasSize(1);
        assertThat(drafts.require(OWNER, "minecraft:the_nether").starts()).isEmpty();
        assertThat(drafts.require(OWNER, "minecraft:the_nether").population().treasures())
                .isEmpty();
        assertThat(drafts.require(other, WORLD).starts()).isEmpty();
        assertThat(drafts.require(other, WORLD).population().treasures()).isEmpty();
        MapAuthoring before = drafts.require(OWNER, WORLD);
        assertThatThrownBy(() -> drafts.markStart(OWNER, WORLD, 64, 9, 8, 0f))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> drafts.markTreasure(OWNER, WORLD, IRON_CACHE, 64, 9, 8))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> drafts.markTreasure(OWNER, WORLD, IRON_CACHE, 24, 12, 24))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(drafts.require(OWNER, WORLD)).isSameAs(before);
        assertThat(drafts.clear(OWNER, WORLD)).isTrue();
        assertThat(drafts.clear(OWNER, WORLD)).isFalse();
        assertThatThrownBy(() -> drafts.require(OWNER, WORLD)).isInstanceOf(MatchRefusedException.class);
        assertThat(drafts.require(other, WORLD).starts()).isEmpty();
    }

    @Test
    void capacityIsBoundedWithoutEvictingAnotherAuthorAndExistingDraftCanBeReset() {
        MapDrafts drafts = new MapDrafts();
        for (int i = 0; i < MapDrafts.MAX_DRAFTS; i++) drafts.begin(new UUID(0, i), WORLD, BOUNDS);
        assertThatThrownBy(() -> drafts.begin(new UUID(1, 0), WORLD, BOUNDS)).isInstanceOf(MatchRefusedException.class);
        drafts.markStart(OWNER, WORLD, 8, 9, 8, 0f);
        drafts.begin(OWNER, WORLD, BOUNDS);
        assertThat(drafts.require(OWNER, WORLD).starts()).isEmpty();
        assertThat(drafts.require(new UUID(0, 0), WORLD)).isNotNull();
    }
}
