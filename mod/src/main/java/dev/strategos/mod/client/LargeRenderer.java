package dev.strategos.mod.client;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.content.ValuePath;
import dev.strategos.mod.entity.UnitEntity;
import dev.strategos.mod.entity.UnitSpawnData;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.resources.ResourceLocation;
import org.jspecify.annotations.Nullable;

/**
 * The siege bodies' renderer (CMB-09, CMB-15): one per {@code strategos:unit_large} body, drawing each with the model
 * its template's {@code Body/model} names, as {@link FaunaRenderer} does for the animals: the ram, or the catapult.
 */
public final class LargeRenderer extends EntityRenderer<UnitEntity> {
    private final RamRenderer ram;
    private final CatapultRenderer catapult;

    public LargeRenderer(EntityRendererProvider.Context ctx) {
        super(ctx);
        ram = new RamRenderer(ctx);
        catapult = new CatapultRenderer(ctx);
    }

    @Override
    public void render(
            UnitEntity entity, float yaw, float partialTicks, PoseStack pose, MultiBufferSource buffers, int light) {
        if (isCatapult(entity)) {
            catapult.render(entity, yaw, partialTicks, pose, buffers, light);
        } else {
            ram.render(entity, yaw, partialTicks, pose, buffers, light);
        }
    }

    @Override
    public ResourceLocation getTextureLocation(UnitEntity entity) {
        return isCatapult(entity) ? catapult.getTextureLocation(entity) : ram.getTextureLocation(entity);
    }

    /** The last spawn data asked about and its answer: a frame asks for the model of the same body more than once. */
    private @Nullable UnitSpawnData lastData;

    private boolean lastCatapult;

    private boolean isCatapult(UnitEntity entity) {
        UnitSpawnData data = entity.spawnData();
        if (data == null || !data.equals(lastData)) {
            lastCatapult = "catapult".equals(model(data));
            lastData = data;
        }
        return lastCatapult;
    }

    /** The {@code Body/model} of the template {@code data} names, or null for a body not bound yet. */
    public static @Nullable String model(@Nullable UnitSpawnData data) {
        TemplateSet templates = StrategosClient.templates();
        ValuePath path = templates.tokenPaths().byPath("Body/model");
        return data == null || path == null || !templates.has(data.templateIndex())
                ? null
                : templates.text(data.templateIndex(), path.id());
    }
}
