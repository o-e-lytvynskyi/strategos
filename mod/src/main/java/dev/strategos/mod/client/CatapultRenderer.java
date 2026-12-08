package dev.strategos.mod.client;

import dev.strategos.mod.entity.UnitEntity;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.resources.ResourceLocation;

/**
 * The renderer of a catapult (CMB-15, ADR-0011): one entity drawn as a {@link CatapultModel}, no rider and no vanilla
 * entity behind it. The spruce plank texture is vanilla's, referenced at run time and never copied (ADR-0005). Drawn
 * through {@link LargeRenderer}, which picks it for a template whose {@code Body/model} is {@code catapult}.
 */
final class CatapultRenderer extends LivingEntityRenderer<UnitEntity, CatapultModel> {
    private static final ResourceLocation TEXTURE =
            ResourceLocation.withDefaultNamespace("textures/block/spruce_planks.png");

    CatapultRenderer(EntityRendererProvider.Context ctx) {
        super(ctx, new CatapultModel(ctx.bakeLayer(CatapultModel.LAYER)), 1.3F);
    }

    @Override
    public ResourceLocation getTextureLocation(UnitEntity entity) {
        return TEXTURE;
    }

    /** No name tag, as the ram's. */
    @Override
    protected boolean shouldShowName(UnitEntity entity) {
        return false;
    }
}
