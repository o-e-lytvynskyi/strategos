package dev.strategos.mod.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.strategos.mod.entity.UnitEntity;
import dev.strategos.mod.platform.Ids;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
 * A ship's hull and rigging (UNIT-08), cubes of our own as the ram's: a floor, four low walls and the {@link Rig}'s own
 * cubes, all under one {@code boat} part that rolls and bobs gently with the entity's age (client only; the core's pose
 * is the water's surface and never moves for it). One 16 x 16 texture serves every cube, so the model needs no art of
 * its own; sizes are in sixteenths of a block, the bow is -Z, the waterline 24 (the entity's feet), nothing stands more
 * than 24 over it (the 1.5-block body). Each {@link Hull} is one {@code Body/model}: a ship adds an entry, not a code
 * path.
 */
final class ShipModel extends EntityModel<UnitEntity> {
    /** What stands on a hull: a fishing boat's mast and sail, a transport's deck rail, a warship's mast and fore platform. */
    enum Rig {
        SAIL,
        RAIL,
        WAR
    }

    /**
     * One ship model: the {@code Body/model} naming it, the outline of its hull in sixteenths (half beam, half length)
     * and its rig.
     */
    record Hull(String model, int halfBeam, int halfLength, Rig rig) {
        ModelLayerLocation layer() {
            return new ModelLayerLocation(Ids.id("unit_ship"), model);
        }
    }

    /** The models the ship renderer draws; {@code TemplateLint} lists the same names. */
    static final Hull FISHING_BOAT = new Hull("fishing_boat", 10, 15, Rig.SAIL);

    /** A wide, flat hull with a rail round its deck: it fills the 3-block body. */
    static final Hull TRANSPORT = new Hull("transport", 22, 23, Rig.RAIL);

    /** A long, narrower hull with a mast and a platform forward. */
    static final Hull WARSHIP = new Hull("warship", 14, 24, Rig.WAR);

    static java.util.List<Hull> hulls() {
        return java.util.List.of(FISHING_BOAT, TRANSPORT, WARSHIP);
    }

    private final ModelPart boat;

    ShipModel(ModelPart root) {
        super(net.minecraft.client.renderer.RenderType::entityCutoutNoCull);
        boat = root.getChild("boat");
    }

    /**
     * One cube of a hull, in sixteenths: its part, the part's offset from the model's origin (the waterline is y 24, y
     * grows downward), and the cube's corner and size inside the part.
     */
    record Cube(String part, float offY, float offZ, float x, float y, float z, float w, float h, float d) {
        /** The cube's extent along x, y (up from the waterline) and z, to read the hull's size from. */
        float minX() {
            return x;
        }

        float maxX() {
            return x + w;
        }

        float minZ() {
            return offZ + z;
        }

        float maxZ() {
            return offZ + z + d;
        }

        /** Height of the cube's top over the waterline (model y 24), in sixteenths. */
        float topAboveWater() {
            return 24F - (offY + y);
        }
    }

    /** The cubes of {@code hull}: its floor and walls, then its rig's. Pure data, so a test can measure them. */
    static List<Cube> cubes(Hull hull) {
        List<Cube> out = new ArrayList<>();
        float b = hull.halfBeam();
        float l = hull.halfLength();
        // the waterline is 24 (the entity's feet): the floor sits just under it, the walls stand over it
        out.add(new Cube("floor", 22F, 0F, -b + 1F, 0F, -l + 1F, 2 * b - 2F, 2F, 2 * l - 2F));
        out.add(new Cube("walls", 22F, 0F, -b, -6F, -l + 2F, 2F, 8F, 2 * l - 4F)); // port
        out.add(new Cube("walls", 22F, 0F, b - 2F, -6F, -l + 2F, 2F, 8F, 2 * l - 4F)); // starboard
        out.add(new Cube("walls", 22F, 0F, -b + 2F, -6F, -l, 2 * b - 4F, 8F, 2F)); // bow
        out.add(new Cube("walls", 22F, 0F, -b + 2F, -6F, l - 2F, 2 * b - 4F, 8F, 2F)); // stern
        switch (hull.rig()) {
            case SAIL -> {
                out.add(new Cube("mast", 22F, -4F, -1F, -20F, -1F, 2F, 22F, 2F));
                out.add(new Cube("sail", 22F, -4F, -0.5F, -18F, 1F, 1F, 14F, 10F));
            }
            case RAIL -> {
                // a rail on posts round the deck: four corner posts and a thin rail along each side
                out.add(new Cube("posts", 22F, 0F, -b, -14F, -l, 2F, 8F, 2F));
                out.add(new Cube("posts", 22F, 0F, b - 2F, -14F, -l, 2F, 8F, 2F));
                out.add(new Cube("posts", 22F, 0F, -b, -14F, l - 2F, 2F, 8F, 2F));
                out.add(new Cube("posts", 22F, 0F, b - 2F, -14F, l - 2F, 2F, 8F, 2F));
                out.add(new Cube("rail", 22F, 0F, -b, -16F, -l + 2F, 1F, 2F, 2 * l - 4F));
                out.add(new Cube("rail", 22F, 0F, b - 1F, -16F, -l + 2F, 1F, 2F, 2 * l - 4F));
                out.add(new Cube("rail", 22F, 0F, -b + 2F, -16F, -l, 2 * b - 4F, 2F, 1F));
                out.add(new Cube("rail", 22F, 0F, -b + 2F, -16F, l - 1F, 2 * b - 4F, 2F, 1F));
            }
            case WAR -> {
                out.add(new Cube("mast", 22F, 2F, -1F, -22F, -1F, 2F, 24F, 2F));
                out.add(new Cube("mast", 22F, 2F, -9F, -20F, -0.5F, 18F, 2F, 1F)); // the yard
                out.add(new Cube("platform", 22F, 0F, -b + 3F, -10F, -l + 2F, 2 * b - 6F, 2F, 12F));
                out.add(new Cube("platform_legs", 22F, 0F, -b + 3F, -8F, -l + 2F, 2F, 8F, 2F));
                out.add(new Cube("platform_legs", 22F, 0F, b - 5F, -8F, -l + 2F, 2F, 8F, 2F));
            }
        }
        return out;
    }

    static LayerDefinition layer(Hull hull) {
        MeshDefinition mesh = new MeshDefinition();
        PartDefinition boat = mesh.getRoot().addOrReplaceChild("boat", CubeListBuilder.create(), PartPose.ZERO);
        Map<String, CubeListBuilder> parts = new LinkedHashMap<>();
        Map<String, Cube> first = new LinkedHashMap<>();
        for (Cube c : cubes(hull)) {
            parts.computeIfAbsent(c.part(), k -> CubeListBuilder.create())
                    .addBox(c.x(), c.y(), c.z(), c.w(), c.h(), c.d());
            first.putIfAbsent(c.part(), c);
        }
        for (Map.Entry<String, CubeListBuilder> part : parts.entrySet()) {
            Cube c = java.util.Objects.requireNonNull(first.get(part.getKey()));
            boat.addOrReplaceChild(part.getKey(), part.getValue(), PartPose.offset(0F, c.offY(), c.offZ()));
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
        boat.y = Mth.sin(ageInTicks * 0.1F + entity.getId()) * 0.4F;
        boat.zRot = Mth.sin(ageInTicks * 0.07F + entity.getId()) * 0.03F;
    }

    @Override
    public void renderToBuffer(PoseStack pose, VertexConsumer buffer, int light, int overlay, int color) {
        boat.render(pose, buffer, light, overlay, color);
    }
}
