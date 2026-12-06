package dev.strategos.mod.client.rts;

import dev.strategos.core.client.pick.Picking;
import dev.strategos.core.client.pick.View;
import dev.strategos.core.client.select.Seen;
import dev.strategos.core.protocol.BuildingState;
import dev.strategos.core.protocol.DepositState;
import dev.strategos.core.protocol.MatchJoin;
import dev.strategos.core.protocol.UnitSummary;
import dev.strategos.core.shared.Handle;
import dev.strategos.mod.client.StrategosClient;
import dev.strategos.mod.client.rts.RtsMode.Pick;
import dev.strategos.mod.entity.UnitEntity;
import dev.strategos.mod.entity.UnitSpawnData;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import org.jspecify.annotations.Nullable;

/** What a pick or the camera's view stands on: the building, the deposit, the unit bodies seen. Split out of {@link RtsMode} in M11 T2. */
final class RtsPicks {
    private RtsPicks() {}

    /**
     * The building the pick at window points stands in, by its blueprint's columns, or null: a picked unit, the sky or
     * open ground pick none (UI-06).
     */
    static BuildingState.@Nullable Entry buildingAt(@Nullable Pick pick) {
        MatchJoin join = StrategosClient.match();
        if (pick == null || pick.entityId() >= 0 || join == null) {
            return null;
        }
        return StrategosClient.model()
                .buildingAt(
                        StrategosClient.templates(),
                        (int) Math.floor(pick.x()) - join.originX(),
                        (int) Math.floor(pick.z()) - join.originZ());
    }

    /** The deposit the pick at window points stands in, by its blueprint's columns, or null (ECO-08). */
    static DepositState.@Nullable Entry depositAt(@Nullable Pick pick) {
        MatchJoin join = StrategosClient.match();
        if (pick == null || pick.entityId() >= 0 || join == null) {
            return null;
        }
        return StrategosClient.model()
                .depositAt(
                        StrategosClient.templates(),
                        (int) Math.floor(pick.x()) - join.originX(),
                        (int) Math.floor(pick.z()) - join.originZ());
    }

    /** The unit bodies near the camera with their feet and heads projected in window points, for selection. */
    static List<Seen> seen(@Nullable View v) {
        Minecraft mc = Minecraft.getInstance();
        List<Seen> out = new ArrayList<>();
        if (v == null || mc.level == null) {
            return out;
        }
        MatchJoin join = StrategosClient.match();
        for (Entity e : mc.level.entitiesForRendering()) {
            if (!(e instanceof UnitEntity body) || body.spawnData() == null) {
                continue;
            }
            UnitSpawnData data = body.spawnData();
            if ((join != null && data.matchId() != join.matchId())
                    || e.distanceToSqr(v.camX(), v.camY(), v.camZ())
                            > RtsMode.TRACKING_REACH * RtsMode.TRACKING_REACH) {
                continue;
            }
            double[] feet = Picking.project(v, e.getX(), e.getY(), e.getZ());
            double[] head = Picking.project(v, e.getX(), e.getBoundingBox().maxY, e.getZ());
            out.add(new Seen(
                    data.handle(),
                    data.faction(),
                    data.templateIndex(),
                    feet == null ? Double.NaN : feet[0],
                    feet == null ? Double.NaN : feet[1],
                    head == null ? Double.NaN : head[0],
                    head == null ? Double.NaN : head[1],
                    formationOf(data)));
        }
        return out;
    }

    /** The seen unit whose body {@code pick} hit, or null. */
    static @Nullable Seen seenAt(@Nullable Pick pick) {
        Minecraft mc = Minecraft.getInstance();
        if (pick == null || pick.entityId() < 0 || mc.level == null) {
            return null;
        }
        Entity e = mc.level.getEntity(pick.entityId());
        if (!(e instanceof UnitEntity body) || body.spawnData() == null) {
            return null;
        }
        UnitSpawnData d = body.spawnData();
        return new Seen(d.handle(), d.faction(), d.templateIndex(), 0, 0, 0, 0, formationOf(d));
    }

    /** The formation the unit keeps a place in (ORD-06), from the summary; 0 for none or for another faction's. */
    private static int formationOf(UnitSpawnData d) {
        UnitSummary.Entry e = StrategosClient.model().unit(Handle.index(d.handle()));
        return e == null ? 0 : e.formation();
    }
}
