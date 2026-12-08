package dev.strategos.core.sim;

import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.sim.nav.AbstractTravel;
import dev.strategos.core.sim.nav.PathStore;
import dev.strategos.core.sim.order.OrderQueues;
import org.jspecify.annotations.Nullable;

/**
 * One unit in a snapshot; its template by string id, never by net index, so a changed set still loads. {@code ai} is
 * the unit's machine: its leaf and data words, the words 0 in every M0 save. {@code path} is {@link
 * PathStore.UnitPath#NONE} for a unit that never asked for one, and {@code motion} {@link MotionStore.Extra#NONE} for
 * one that never touched terrain: so is every unit of an M0 save. {@code target} is the current order's, and {@code
 * orders} the rest of the queue (ORD-02): the current order's group and slot and the orders after it, {@link
 * OrderQueues.Saved#NONE} for M0's single order. {@code damage} is what it has taken (CMB-01), 0 for a unit never hurt,
 * so every older save. {@code travel} is its abstract march (CORE-09), null for a unit on none.
 */
@CoreApi
public record UnitRecord(
        int handle,
        TemplateId template,
        FactionSlot faction,
        double x,
        double y,
        double z,
        float yaw,
        AiStateStore.Saved ai,
        @Nullable Vec2d target,
        PathStore.UnitPath path,
        MotionStore.Extra motion,
        OrderQueues.Saved orders,
        double damage,
        AbstractTravel.@Nullable Saved travel) {
    /** A unit that is on no abstract march (CORE-09), as every unit of an arena. */
    public UnitRecord(
            int handle,
            TemplateId template,
            FactionSlot faction,
            double x,
            double y,
            double z,
            float yaw,
            AiStateStore.Saved ai,
            @Nullable Vec2d target,
            PathStore.UnitPath path,
            MotionStore.Extra motion,
            OrderQueues.Saved orders,
            double damage) {
        this(handle, template, faction, x, y, z, yaw, ai, target, path, motion, orders, damage, null);
    }

    /** A unit never hurt. */
    public UnitRecord(
            int handle,
            TemplateId template,
            FactionSlot faction,
            double x,
            double y,
            double z,
            float yaw,
            AiStateStore.Saved ai,
            @Nullable Vec2d target,
            PathStore.UnitPath path,
            MotionStore.Extra motion,
            OrderQueues.Saved orders) {
        this(handle, template, faction, x, y, z, yaw, ai, target, path, motion, orders, 0);
    }

    /** A unit with M0's single order. */
    public UnitRecord(
            int handle,
            TemplateId template,
            FactionSlot faction,
            double x,
            double y,
            double z,
            float yaw,
            AiStateStore.Saved ai,
            @Nullable Vec2d target,
            PathStore.UnitPath path,
            MotionStore.Extra motion) {
        this(handle, template, faction, x, y, z, yaw, ai, target, path, motion, OrderQueues.Saved.NONE);
    }

    /** A unit that never touched terrain. */
    public UnitRecord(
            int handle,
            TemplateId template,
            FactionSlot faction,
            double x,
            double y,
            double z,
            float yaw,
            AiStateStore.Saved ai,
            @Nullable Vec2d target,
            PathStore.UnitPath path) {
        this(handle, template, faction, x, y, z, yaw, ai, target, path, MotionStore.Extra.NONE);
    }

    /** A unit without a path. */
    public UnitRecord(
            int handle,
            TemplateId template,
            FactionSlot faction,
            double x,
            double y,
            double z,
            float yaw,
            AiStateStore.Saved ai,
            @Nullable Vec2d target) {
        this(handle, template, faction, x, y, z, yaw, ai, target, PathStore.UnitPath.NONE);
    }
}
