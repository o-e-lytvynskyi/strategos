package dev.strategos.mod.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.strategos.mod.entity.UnitEntity;
import dev.strategos.mod.platform.Ids;
import java.util.List;
import net.minecraft.client.model.EntityModel;
import net.minecraft.client.model.geom.ModelLayerLocation;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.geom.builders.MeshDefinition;
import net.minecraft.client.model.geom.builders.PartDefinition;

/**
 * A catapult (CMB-15), cubes of our own and nothing of vanilla's: a frame of two side beams and two cross beams on four
 * wheels, two uprights carrying an axle, and a throwing arm across it with a counterweight behind and a bucket at the
 * front. The arm is folded over the frame while the catapult marches and stands up once it is unpacked, easing between
 * the two as the entity's deploy progress moves; a shot kicks it (see {@link CatapultPose}). One 16 x 16 texture serves
 * every cube, as the ram's does; sizes are in sixteenths of a block, the front is -Z.
 */
final class CatapultModel extends EntityModel<UnitEntity> {
    static final ModelLayerLocation LAYER = new ModelLayerLocation(Ids.id("unit_large"), "catapult");

    /** The axle's height and its place along Z, in sixteenths: where the arm turns. */
    private static final float PIVOT_Y = 6F;

    private static final float PIVOT_Z = 2F;

    private final ModelPart arm;
    private final List<ModelPart> wheels;
    private final List<ModelPart> drawn;

    CatapultModel(ModelPart root) {
        super(net.minecraft.client.renderer.RenderType::entityCutoutNoCull);
        arm = root.getChild("arm");
        wheels = List.of(
                root.getChild("wheel_front_left"),
                root.getChild("wheel_front_right"),
                root.getChild("wheel_back_left"),
                root.getChild("wheel_back_right"));
        drawn = List.of(
                root.getChild("frame"),
                root.getChild("uprights"),
                root.getChild("axle"),
                arm,
                wheels.get(0),
                wheels.get(1),
                wheels.get(2),
                wheels.get(3));
    }

    static LayerDefinition layer() {
        MeshDefinition mesh = new MeshDefinition();
        PartDefinition root = mesh.getRoot();
        root.addOrReplaceChild(
                "frame",
                CubeListBuilder.create()
                        .addBox(-12F, 0F, -14F, 4F, 3F, 28F) // the side beams
                        .addBox(8F, 0F, -14F, 4F, 3F, 28F)
                        .addBox(-8F, 0F, -14F, 16F, 3F, 3F) // the cross beams
                        .addBox(-8F, 0F, 11F, 16F, 3F, 3F),
                PartPose.offset(0F, 16F, 0F));
        root.addOrReplaceChild(
                "uprights",
                CubeListBuilder.create().addBox(-10F, -12F, -2F, 3F, 12F, 4F).addBox(7F, -12F, -2F, 3F, 12F, 4F),
                PartPose.offset(0F, 16F, PIVOT_Z));
        root.addOrReplaceChild(
                "axle",
                CubeListBuilder.create().addBox(-11F, -1.5F, -1.5F, 22F, 3F, 3F),
                PartPose.offset(0F, PIVOT_Y, PIVOT_Z));
        root.addOrReplaceChild(
                "arm",
                CubeListBuilder.create()
                        .addBox(-1.5F, -1.5F, -22F, 3F, 3F, 28F) // the shaft, the front longer than the back
                        .addBox(-3F, -3F, 4F, 6F, 6F, 5F) // the counterweight
                        .addBox(-4F, 0F, -29F, 8F, 1F, 8F) // the bucket's floor
                        .addBox(-4F, -3F, -29F, 1F, 3F, 8F) // its sides
                        .addBox(3F, -3F, -29F, 1F, 3F, 8F)
                        .addBox(-3F, -3F, -29F, 6F, 3F, 1F), // and its lip
                PartPose.offset(0F, PIVOT_Y, PIVOT_Z));
        float[][] wheels = {{-14F, -9F}, {13F, -9F}, {-14F, 9F}, {13F, 9F}}; // x, z of each wheel's centre
        String[] names = {"wheel_front_left", "wheel_front_right", "wheel_back_left", "wheel_back_right"};
        for (int k = 0; k < names.length; k++) {
            root.addOrReplaceChild(
                    names[k],
                    CubeListBuilder.create().addBox(0F, -4F, -4F, 2F, 8F, 8F),
                    PartPose.offset(wheels[k][0], 20F, wheels[k][1]));
        }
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
        float turn = limbSwing * 0.8F;
        for (ModelPart wheel : wheels) {
            wheel.xRot = turn;
        }
        arm.xRot = CatapultPose.arm(entity.deployProgress(), attackTime);
    }

    @Override
    public void renderToBuffer(PoseStack pose, VertexConsumer buffer, int light, int overlay, int color) {
        for (ModelPart part : drawn) {
            part.render(pose, buffer, light, overlay, color);
        }
    }
}
