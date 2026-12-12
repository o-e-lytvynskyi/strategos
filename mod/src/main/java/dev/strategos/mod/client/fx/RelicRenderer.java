package dev.strategos.mod.client.fx;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dev.strategos.core.protocol.MatchJoin;
import dev.strategos.core.protocol.RelicState;
import dev.strategos.mod.client.StrategosClient;
import dev.strategos.mod.entity.UnitEntity;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

/**
 * Draws the match's relics (MATCH-10): a gilded blackstone block, floating and slowly turning, over the cell it lies
 * on, over the unit that carries it, or on top of the building that holds it. No server entity exists for a relic:
 * {@code relic_state} says where each is, and a carried one follows its carrier's body when the client has it (its
 * smooth position), else the last place the server sent. Relics are public, so fog does not hide them.
 */
public final class RelicRenderer {
    private static final float SCALE = 0.55F;
    private static final float FLOAT = 0.35F;
    private static final float BOB = 0.12F;
    private static final float TURN_DEGREES_PER_TICK = 2.0F;
    private static final double OVER_HEAD = 0.5;

    private RelicRenderer() {}

    public static void render(RenderLevelStageEvent event) {
        if (!event.getStage().equals(RenderLevelStageEvent.Stage.AFTER_ENTITIES)) {
            return;
        }
        ClientLevel level = Minecraft.getInstance().level;
        MatchJoin join = StrategosClient.match();
        if (level == null || join == null) {
            return;
        }
        var relics = StrategosClient.model().relics();
        if (relics.isEmpty()) {
            return;
        }
        float partial = event.getPartialTick().getGameTimeDeltaPartialTick(false);
        double time = level.getGameTime() + partial;
        Vec3 camera = event.getCamera().getPosition();
        MultiBufferSource.BufferSource buffers =
                Minecraft.getInstance().renderBuffers().bufferSource();
        Map<Integer, UnitEntity> carriers = carriers(level, join, relics);
        for (RelicState.Entry relic : relics) {
            Vec3 at = place(carriers, join, relic, partial);
            PoseStack pose = event.getPoseStack();
            pose.pushPose();
            double bob = Math.sin((time + relic.id() * 7) * 0.1) * BOB;
            pose.translate(at.x - camera.x, at.y - camera.y + FLOAT + bob, at.z - camera.z);
            pose.mulPose(Axis.YP.rotationDegrees((float) (time * TURN_DEGREES_PER_TICK + relic.id() * 40)));
            pose.scale(SCALE, SCALE, SCALE);
            pose.translate(-0.5, 0, -0.5);
            Minecraft.getInstance()
                    .getBlockRenderer()
                    .renderSingleBlock(
                            Blocks.GILDED_BLACKSTONE.defaultBlockState(),
                            pose,
                            buffers,
                            LightTexture.FULL_BRIGHT,
                            OverlayTexture.NO_OVERLAY);
            pose.popPose();
        }
        buffers.endBatch();
    }

    /** The bodies of the units that carry a relic, found in one pass over the level's entities; none when nothing is carried. */
    private static Map<Integer, UnitEntity> carriers(ClientLevel level, MatchJoin join, List<RelicState.Entry> relics) {
        Set<Integer> wanted = new HashSet<>();
        for (RelicState.Entry relic : relics) {
            if (relic.kind() == RelicState.CARRIED) {
                wanted.add(relic.holder());
            }
        }
        if (wanted.isEmpty()) {
            return Map.of();
        }
        Map<Integer, UnitEntity> found = new HashMap<>();
        for (Entity e : level.entitiesForRendering()) {
            if (e instanceof UnitEntity body
                    && body.spawnData() != null
                    && body.spawnData().matchId() == join.matchId()
                    && wanted.contains(body.spawnData().handle())) {
                found.put(body.spawnData().handle(), body);
            }
        }
        return found;
    }

    /** The world position under a relic's block: the server's, or for a carried one its carrier's smooth position. */
    private static Vec3 place(
            Map<Integer, UnitEntity> carriers, MatchJoin join, RelicState.Entry relic, float partial) {
        if (relic.kind() == RelicState.CARRIED) {
            UnitEntity body = carriers.get(relic.holder());
            if (body != null) {
                return body.getPosition(partial).add(0, body.getBbHeight() + OVER_HEAD - FLOAT, 0);
            }
        }
        return new Vec3(join.originX() + relic.x(), relic.y(), join.originZ() + relic.z());
    }
}
