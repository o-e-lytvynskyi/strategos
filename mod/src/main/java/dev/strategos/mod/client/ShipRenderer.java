package dev.strategos.mod.client;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.strategos.mod.entity.UnitEntity;
import dev.strategos.mod.entity.UnitSpawnData;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.resources.ResourceLocation;
import org.jspecify.annotations.Nullable;

/**
 * The ships' renderer (UNIT-08): one per {@code strategos:unit_ship} body, drawing each with the {@link ShipModel.Hull}
 * its template's {@code Body/model} names (the fishing boat when the body is not bound yet). A hull is data in {@link
 * ShipModel#hulls()}: T23's ships add one, not a branch here.
 */
public final class ShipRenderer extends EntityRenderer<UnitEntity> {
    private final Map<String, HullRenderer> hulls = new HashMap<>();

    /** The last spawn data asked about and its answer: a frame asks for the model of the same body more than once. */
    private @Nullable UnitSpawnData lastData;

    private final HullRenderer fallback;
    private HullRenderer last;

    public ShipRenderer(EntityRendererProvider.Context ctx) {
        super(ctx);
        for (ShipModel.Hull hull : ShipModel.hulls()) {
            hulls.put(hull.model(), new HullRenderer(ctx, hull)); // each hull is baked once, here
        }
        fallback = Objects.requireNonNull(hulls.get(ShipModel.FISHING_BOAT.model()));
        last = fallback;
    }

    @Override
    public void render(
            UnitEntity entity, float yaw, float partialTicks, PoseStack pose, MultiBufferSource buffers, int light) {
        hullOf(entity).render(entity, yaw, partialTicks, pose, buffers, light);
    }

    @Override
    public ResourceLocation getTextureLocation(UnitEntity entity) {
        return hullOf(entity).getTextureLocation(entity);
    }

    private HullRenderer hullOf(UnitEntity entity) {
        UnitSpawnData data = entity.spawnData();
        if (data == null || !data.equals(lastData)) {
            HullRenderer found = hulls.get(LargeRenderer.model(data));
            last = found != null ? found : fallback;
            lastData = data;
        }
        return last;
    }

    /** One hull's renderer: a {@link ShipModel} of the hull, plank-textured with vanilla's own texture, never copied (ADR-0005). */
    private static final class HullRenderer extends LivingEntityRenderer<UnitEntity, ShipModel> {
        private static final ResourceLocation TEXTURE =
                ResourceLocation.withDefaultNamespace("textures/block/spruce_planks.png");

        HullRenderer(EntityRendererProvider.Context ctx, ShipModel.Hull hull) {
            super(ctx, new ShipModel(ctx.bakeLayer(hull.layer())), 1.0F);
        }

        @Override
        public ResourceLocation getTextureLocation(UnitEntity entity) {
            return TEXTURE;
        }

        /** No name tag, as the other bodies'. */
        @Override
        protected boolean shouldShowName(UnitEntity entity) {
            return false;
        }
    }
}
