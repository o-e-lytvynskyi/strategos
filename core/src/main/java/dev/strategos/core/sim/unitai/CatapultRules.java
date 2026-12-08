package dev.strategos.core.sim.unitai;

import dev.strategos.core.shared.Handle;
import dev.strategos.core.sim.MatchState;
import dev.strategos.core.sim.OrderFinished;
import dev.strategos.core.sim.OrderReceived;
import dev.strategos.core.sim.PlaceMoved;
import dev.strategos.core.sim.StopOrdered;
import dev.strategos.core.sim.build.BuildingStore;
import dev.strategos.core.sim.combat.Engagement;
import dev.strategos.core.sim.combat.HighGround;
import dev.strategos.core.sim.order.OrderKind;
import dev.strategos.core.sim.unitai.Hfsm.Context;

/**
 * Deploy-state transitions and countdowns for catapults and other {@code Deploy} units (CMB-15): packed is the
 * default ({@link UnitAi#IDLE}), firing requires unpacking ({@link UnitAi#UNPACKING} → {@link UnitAi#UNPACKED} /
 * {@link UnitAi#ATTACKING}), and moving while unpacked packs first ({@link UnitAi#PACKING}). Non-Deploy units are
 * unaffected and never enter these states. A MOVE (or any other order that is not an attack in range) given while
 * UNPACKING aborts the unpack and walks: the arm is not up yet, so there is nothing to pack.
 */
final class CatapultRules {
    private CatapultRules() {}

    /** The X of the ground cell an ATTACK_GROUND order bombards: the order's place is the approach point, so the cell is its anchor. */
    static double groundX(MatchState s, int unit) {
        return s.orders().anchor(unit, 0).x();
    }

    /** The Z of the ground cell an ATTACK_GROUND order bombards. */
    static double groundZ(MatchState s, int unit) {
        return s.orders().anchor(unit, 0).z();
    }

    static boolean hasDeploy(MatchState s, int unit) {
        return s.stats().deploy().has(unit);
    }

    static boolean isDeployed(Context<MatchState> ctx) {
        return ctx.in(UnitAi.UNPACKED) || (hasDeploy(ctx.host(), ctx.unit()) && ctx.in(UnitAi.ATTACKING));
    }

    static StateId restState(Context<MatchState> ctx) {
        return isDeployed(ctx) ? UnitAi.UNPACKED : UnitAi.IDLE;
    }

    static void enterFiring(Context<MatchState> ctx) {
        ctx.go(hasDeploy(ctx.host(), ctx.unit()) ? UnitAi.UNPACKING : UnitAi.ATTACKING);
    }

    static boolean onStartOrder(Context<MatchState> ctx) {
        if (!hasDeploy(ctx.host(), ctx.unit()) || !isDeployed(ctx)) {
            return false;
        }
        onOrderWhileDeployed(ctx);
        return true;
    }

    static void onOrderWhileAttacking(Context<MatchState> ctx, OrderReceived m) {
        if (!onStartOrder(ctx)) {
            UnitAi.startOrder(ctx);
        }
    }

    static void onOrderWhileDeployed(Context<MatchState> ctx, OrderReceived m) {
        onOrderWhileDeployed(ctx);
    }

    static void onOrderWhileDeployed(Context<MatchState> ctx) {
        MatchState s = ctx.host();
        int i = ctx.unit();
        if (!hasDeploy(s, i)) {
            UnitAi.startOrder(ctx);
            return;
        }
        int kind = s.orders().kind(i);
        if (kind == OrderKind.NONE) {
            return;
        }
        if (isAttackOrder(kind)) {
            if (targetInRange(s, i)) {
                if (kind != OrderKind.ATTACK_GROUND) {
                    s.orders().retarget(i, s.orders().target(i), -1);
                }
                enterAttacking(ctx);
                return;
            }
            if (targetTooClose(s, i)) {
                s.orders().pop(i);
                s.bus().publish(new OrderFinished(ctx.handle(), true));
                if (s.orders().size(i) > 0) {
                    onOrderWhileDeployed(ctx);
                } else {
                    ctx.go(restState(ctx)); // nothing left: never linger in a state the last order put it in
                }
                return;
            }
        }
        ctx.go(UnitAi.PACKING);
    }

    /**
     * Already firing: stay in ATTACKING so the countdown to the next shot survives an order change (re-entering would
     * restart the wind-up and let chained orders fire every rangedPrepare); the volley mark belongs to the old order.
     */
    private static void enterAttacking(Context<MatchState> ctx) {
        if (ctx.in(UnitAi.ATTACKING)) {
            ctx.setData(ctx.data0(), 1);
        } else {
            ctx.go(UnitAi.ATTACKING);
        }
    }

    static void onStopWhileAttacking(Context<MatchState> ctx, StopOrdered m) {
        ctx.go(hasDeploy(ctx.host(), ctx.unit()) ? UnitAi.UNPACKED : UnitAi.IDLE);
    }

    static void afterRetarget(Context<MatchState> ctx) {
        if (!isDeployed(ctx)) {
            ctx.go(UnitAi.APPROACHING);
        } else if (targetInRange(ctx.host(), ctx.unit())) {
            ctx.go(UnitAi.ATTACKING);
        } else {
            ctx.go(UnitAi.PACKING);
        }
    }

    static void beginPacking(Context<MatchState> ctx) {
        int ticks = ctx.host().stats().deploy().packTicks(ctx.unit());
        if (ticks <= 0) {
            donePacking(ctx);
        } else {
            ctx.setData((int) ctx.host().tick() + ticks, 0);
        }
    }

    static void tickPacking(Context<MatchState> ctx) {
        if ((int) ctx.host().tick() - ctx.data0() < 0) {
            return;
        }
        donePacking(ctx);
    }

    private static void donePacking(Context<MatchState> ctx) {
        MatchState s = ctx.host();
        int i = ctx.unit();
        if (s.orders().kind(i) == OrderKind.NONE) {
            ctx.go(UnitAi.IDLE);
            return;
        }
        UnitAi.startOrder(ctx);
        s.bus().publish(new PlaceMoved(ctx.handle()));
    }

    static void onOrderWhilePacking(Context<MatchState> ctx, OrderReceived m) {
        MatchState s = ctx.host();
        int i = ctx.unit();
        int kind = s.orders().kind(i);
        if (isAttackOrder(kind) && targetInRange(s, i)) {
            ctx.go(UnitAi.UNPACKING);
        } else if (isAttackOrder(kind) && targetTooClose(s, i)) {
            s.orders().pop(i);
            s.bus().publish(new OrderFinished(ctx.handle(), true));
        }
    }

    static void beginUnpacking(Context<MatchState> ctx) {
        int ticks = ctx.host().stats().deploy().unpackTicks(ctx.unit());
        if (ticks <= 0) {
            doneUnpacking(ctx);
        } else {
            ctx.setData((int) ctx.host().tick() + ticks, 0);
        }
    }

    static void tickUnpacking(Context<MatchState> ctx) {
        if ((int) ctx.host().tick() - ctx.data0() < 0) {
            return;
        }
        doneUnpacking(ctx);
    }

    private static void doneUnpacking(Context<MatchState> ctx) {
        MatchState s = ctx.host();
        int i = ctx.unit();
        int kind = s.orders().kind(i);
        if (kind == OrderKind.NONE) {
            ctx.go(UnitAi.UNPACKED);
            return;
        }
        if (!isAttackOrder(kind)) {
            ctx.go(UnitAi.PACKING);
            return;
        }
        if (targetGone(s, i) || targetTooClose(s, i)) {
            boolean failed = !targetGone(s, i);
            s.orders().pop(i);
            s.bus().publish(new OrderFinished(ctx.handle(), failed));
            if (s.orders().size(i) == 0) {
                ctx.go(UnitAi.UNPACKED);
            } else {
                onOrderWhileDeployed(ctx);
            }
            return;
        }
        if (targetInRange(s, i)) {
            if (kind != OrderKind.ATTACK_GROUND) {
                s.orders().retarget(i, s.orders().target(i), -1);
            }
            ctx.go(UnitAi.ATTACKING);
            return;
        }
        if (CombatActions.holding(ctx)) {
            s.orders().pop(i);
            s.bus().publish(new OrderFinished(ctx.handle(), false));
            ctx.go(UnitAi.UNPACKED);
            return;
        }
        ctx.go(UnitAi.PACKING);
    }

    static void onOrderWhileUnpacking(Context<MatchState> ctx, OrderReceived m) {
        MatchState s = ctx.host();
        int i = ctx.unit();
        int kind = s.orders().kind(i);
        if (isAttackOrder(kind) && targetInRange(s, i)) {
            return;
        }
        if (isAttackOrder(kind) && targetTooClose(s, i)) {
            s.orders().pop(i);
            s.bus().publish(new OrderFinished(ctx.handle(), true));
            if (s.orders().size(i) == 0) {
                ctx.go(UnitAi.IDLE);
            } else {
                UnitAi.startOrder(ctx);
            }
            return;
        }
        UnitAi.startOrder(ctx);
    }

    private static boolean isAttackOrder(int kind) {
        return kind == OrderKind.ATTACK || kind == OrderKind.ENGAGE || kind == OrderKind.ATTACK_GROUND;
    }

    static boolean targetGone(MatchState s, int i) {
        int kind = s.orders().kind(i);
        if (kind == OrderKind.ATTACK_GROUND) {
            return false;
        }
        int target = s.orders().target(i);
        return BuildingStore.isBuilding(target) ? !s.buildings().alive(target) : Engagement.gone(s, target);
    }

    static boolean targetTooClose(MatchState s, int i) {
        double minRange = s.stats().deploy().minRange(i);
        if (!(minRange > 0)) {
            return false;
        }
        double gap = gapToCurrentTarget(s, i);
        return Double.isFinite(gap) && gap < minRange - 1e-9;
    }

    static boolean targetInRange(MatchState s, int i) {
        int kind = s.orders().kind(i);
        if (!isAttackOrder(kind) || targetGone(s, i)) {
            return false;
        }
        double gap = gapToCurrentTarget(s, i);
        if (!Double.isFinite(gap)) {
            return false;
        }
        double minRange = s.stats().deploy().minRange(i);
        if (minRange > 0 && gap < minRange - 1e-9) {
            return false;
        }
        double targetY = targetY(s, i);
        double range = s.stats().rangedRange(i) * HighGround.rangeFactor(s, i, HighGround.advantageY(s, i, targetY));
        return gap <= range + 1e-9;
    }

    private static double gapToCurrentTarget(MatchState s, int i) {
        int kind = s.orders().kind(i);
        if (kind == OrderKind.ATTACK_GROUND) {
            return Engagement.cellGap(s, i, groundX(s, i), groundZ(s, i));
        }
        int target = s.orders().target(i);
        if (BuildingStore.isBuilding(target)) {
            return s.buildings().alive(target) ? Engagement.buildingGap(s, i, target) : Double.NaN;
        }
        return Engagement.gone(s, target) ? Double.NaN : Engagement.gap(s, i, Handle.index(target));
    }

    private static double targetY(MatchState s, int i) {
        int kind = s.orders().kind(i);
        if (kind == OrderKind.ATTACK_GROUND) {
            return s.orders().slot(i);
        }
        int target = s.orders().target(i);
        if (BuildingStore.isBuilding(target)) {
            return s.buildings().baseY(target);
        }
        return s.motion().y(Handle.index(target));
    }
}
