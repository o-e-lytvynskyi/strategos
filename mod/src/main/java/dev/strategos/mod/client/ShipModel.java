package dev.strategos.mod.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.strategos.mod.entity.UnitEntity;
import dev.strategos.mod.platform.Ids;
import net.minecraft.client.model.EntityModel;
import net.minecraft.client.model.geom.ModelLayerLocation;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.geom.builders.MeshDefinition;
import net.minecraft.client.model.geom.builders.PartDefinition;
import net.minecraft.util.Mth;

/**
 * A ship's hull and rigging (UNIT-08), cubes of our own as the ram's: a floor, four low walls, a mast and a sail, all
 * under one {@code boat} part that rolls and bobs gently with the entity's age (client only; the core's pose is the
 * water's surface and never moves for it). One 16 x 16 texture serves every cube, so the model needs no art of its
 * own; sizes are in sixteenths of a block, the bow is -Z. Each {@link Hull} is one {@code Body/model}: T23's transport
 * and warship add entries, not code paths.
 */
final class ShipModel extends EntityModel<UnitEntity> {
    /** One ship model: the {@code Body/model} naming it, and the outline of its hull in sixteenths (half beam, half length). */
    record Hull(String model, int halfBeam, int halfLength) {
        ModelLayerLocation layer() {
            return new ModelLayerLocation(Ids.id("unit_ship"), model);
        }
    }

    /** The models the ship renderer draws; {@code TemplateLint} lists the same names. */
    static final Hull FISHING_BOAT = new Hull("fishing_boat", 10, 15);

    static final Hull TRANSPORT = new Hull("transport", 14, 22);
    static final Hull WARSHIP = new Hull("warship", 12, 24);

    static java.util.List<Hull> hulls() {
        return java.util.List.of(FISHING_BOAT, TRANSPORT, WARSHIP);
    }

    private final ModelPart boat;

    ShipModel(ModelPart root) {
        super(net.minecraft.client.renderer.RenderType::entityCutoutNoCull);
        boat = root.getChild("boat");
    }

    static LayerDefinition layer(Hull hull) {
        MeshDefinition mesh = new MeshDefinition();
        PartDefinition boat = mesh.getRoot().addOrReplaceChild("boat", CubeListBuilder.create(), PartPose.ZERO);
        int b = hull.halfBeam();
        int l = hull.halfLength();
        // the waterline is 24 (the entity's feet): the floor sits just under it, the walls stand over it
        boat.addOrReplaceChild(
                "floor",
                CubeListBuilder.create().addBox(-b + 1F, 0F, -l + 1F, 2 * b - 2F, 2F, 2 * l - 2F),
                PartPose.offset(0F, 22F, 0F));
        boat.addOrReplaceChild(
                "walls",
                CubeListBuilder.create()
                        .addBox(-b, -6F, -l + 2F, 2F, 8F, 2 * l - 4F) // port
                        .addBox(b - 2F, -6F, -l + 2F, 2F, 8F, 2 * l - 4F) // starboard
                        .addBox(-b + 2F, -6F, -l, 2 * b - 4F, 8F, 2F) // bow
                        .addBox(-b + 2F, -6F, l - 2F, 2 * b - 4F, 8F, 2F), // stern
                PartPose.offset(0F, 22F, 0F));
        boat.addOrReplaceChild(
                "mast", CubeListBuilder.create().addBox(-1F, -20F, -1F, 2F, 22F, 2F), PartPose.offset(0F, 22F, -4F));
        boat.addOrReplaceChild(
                "sail", CubeListBuilder.create().addBox(-0.5F, -18F, 1F, 1F, 14F, 10F), PartPose.offset(0F, 22F, -4F));
        return LayerDefinition.create(mesh, 16, 16);
    }

    @Override
    public void setupAnim(
            UnitEntity entity,
            float limbSwing,
            float limbSwingAmount,
            float ageInTicks,
            float netHeadYaw,
            float headPitch) {
        boat.y = Mth.sin(ageInTicks * 0.1F + entity.getId()) * 0.4F;
        boat.zRot = Mth.sin(ageInTicks * 0.07F + entity.getId()) * 0.03F;
    }

    @Override
    public void renderToBuffer(PoseStack pose, VertexConsumer buffer, int light, int overlay, int color) {
        boat.render(pose, buffer, light, overlay, color);
    }
}
