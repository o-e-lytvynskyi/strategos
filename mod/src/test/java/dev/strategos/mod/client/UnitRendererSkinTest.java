package dev.strategos.mod.client;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

class UnitRendererSkinTest {
    private static final ResourceLocation STEVE =
            ResourceLocation.withDefaultNamespace("textures/entity/player/wide/steve.png");
    private static final ResourceLocation ROMAN =
            ResourceLocation.fromNamespaceAndPath("strategos", "textures/entity/roman.png");

    @Test
    void selectsTheShippedSkins() {
        assertThat(UnitRenderer.resolveSkin("steve", ignored -> false)).contains(STEVE);
        assertThat(UnitRenderer.resolveSkin("roman", Set.of(ROMAN)::contains)).contains(ROMAN);
        assertThat(UnitRenderer.resolveSkin("strategos:units/worker", ignored -> false)
                        .orElse(ROMAN))
                .isEqualTo(ROMAN);
    }

    @Test
    void resolvesDocumentedPathsAndExactTextureLocations() {
        var entity = ResourceLocation.fromNamespaceAndPath("example_pack", "textures/entity/units/vanguard.png");
        var exact = ResourceLocation.fromNamespaceAndPath("example_pack", "textures/custom/vanguard.png");
        var resources = Set.of(entity, exact);
        assertThat(UnitRenderer.resolveSkin("example_pack:units/vanguard", resources::contains))
                .contains(entity);
        assertThat(UnitRenderer.resolveSkin(entity.toString(), resources::contains))
                .contains(entity);
        assertThat(UnitRenderer.resolveSkin(exact.toString(), resources::contains))
                .contains(exact);
    }

    @Test
    void fallsBackForInvalidOrMissingResources() {
        assertThat(UnitRenderer.resolveSkin("example_pack:../vanguard", ignored -> true))
                .isEmpty();
        assertThat(UnitRenderer.resolveSkin("Invalid pack:unit", ignored -> true))
                .isEmpty();
        assertThat(UnitRenderer.resolveSkin("example_pack:missing", ignored -> false)
                        .orElse(STEVE))
                .isEqualTo(STEVE);
    }
}
