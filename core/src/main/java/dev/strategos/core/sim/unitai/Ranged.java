package dev.strategos.core.sim.unitai;

import dev.strategos.core.content.Footprint;
import dev.strategos.core.shared.DetMath;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.sim.MatchState;
import dev.strategos.core.sim.MotionStore;
import dev.strategos.core.sim.PlaceMoved;
import dev.strategos.core.sim.ShotRequested;
import dev.strategos.core.sim.build.BuildingStore;
import dev.strategos.core.sim.combat.Damage;
import dev.strategos.core.sim.combat.Engagement;
import dev.strategos.core.sim.combat.HighGround;
import dev.strategos.core.sim.order.OrderKind;
import dev.strategos.core.sim.order.OrderQueues;
import dev.strategos.core.sim.stats.StatService;
import dev.strategos.core.sim.unitai.Hfsm.Context;
import java.util.List;

/**
 * Ranged use of the existing COMBAT states: approach without a ring, fire an intent (at a unit, a building or a ground
 * cell), then chase if needed.
 */
final class Ranged {
    private static final double MARGIN = 0.5;
    private static final double REGOAL = 0.125;
    private static final double BACK_STEP = 0.5;
    private static final int BACK_STEPS = 24;

    /** The block column of a coordinate, kept inside the match. */
    private static int cell(double v, MatchState s, boolean x) {
        int max = (x ? s.config().bounds().sizeX() : s.config().bounds().sizeZ()) - 1;
        return Math.max(0, Math.min(max, (int) Math.floor(v)));
    }

    private Ranged() {}

    /** The range against {@code targetY}: the base range grown by the height over it (CMB-16). */
    private static double effectiveRangeY(MatchState s, int i, double targetY) {
        return s.stats().rangedRange(i) * HighGround.rangeFactor(s, i, HighGround.advantageY(s, i, targetY));
    }

    static void takePlace(Context<MatchState> ctx) {
        MatchState s = ctx.host();
        int i = ctx.unit();
        if (s.orders().kind(i) == OrderKind.ATTACK_GROUND) {
            close(ctx, false);
            return;
        }
        int target = s.orders().target(i);
        if (BuildingStore.isBuilding(target)) {
            if (!s.buildings().alive(target)) return;
            s.orders().retarget(i, target, -1);
            close(ctx, false);
            return;
        }
        if (Engagement.gone(s, target)) return;
        s.orders().retarget(i, target, -1);
        close(ctx, false);
    }

    static void close(Context<MatchState> ctx, boolean chasing) {
        MatchState s = ctx.host();
        int i = ctx.unit();
        OrderQueues orders = s.orders();
        int kind = orders.kind(i);
        if (kind == OrderKind.ATTACK_GROUND) {
            closeFixed(
                    ctx,
                    CatapultRules.groundX(s, i),
                    CatapultRules.groundZ(s, i),
                    orders.slot(i),
                    Engagement.cellGap(s, i, CatapultRules.groundX(s, i), CatapultRules.groundZ(s, i)),
                    0,
                    false);
            return;
        }
        int target = orders.target(i);
        if (BuildingStore.isBuilding(target)) {
            if (!s.buildings().alive(target)) {
                UnitAi.finishOrder(ctx, false);
                return;
            }
            Footprint at = s.footprintOf(target);
            double tx = at.anchorX() + at.spanX() / 2.0;
            double tz = at.anchorZ() + at.spanZ() / 2.0;
            closeFixed(ctx, tx, tz, s.buildings().baseY(target), Engagement.buildingGap(s, i, target), 0, true);
            return;
        }
        if (Engagement.gone(s, target)) {
            CombatActions.findNext(ctx);
            return;
        }
        int t = Handle.index(target);
        double gap = Engagement.gap(s, i, t);
        if (CombatActions.pursuitOver(ctx, t, chasing)) {
            UnitAi.finishOrder(ctx, false);
            return;
        }
        double minRange = s.stats().deploy().minRange(i);
        if (minRange > 0 && gap < minRange - 1e-9) {
            if (kind == OrderKind.ENGAGE) {
                CombatActions.findNext(ctx);
            } else {
                UnitAi.finishOrder(ctx, true);
            }
            return;
        }
        double range = effectiveRangeY(s, i, s.motion().y(t));
        if (gap <= Math.max(0, range - MARGIN) + 1e-9) {
            CatapultRules.enterFiring(ctx);
            return;
        }
        MotionStore motion = s.motion();
        double dx = motion.x(t) - motion.x(i);
        double dz = motion.z(t) - motion.z(i);
        double distance = DetMath.length(dx, dz);
        double desired = Engagement.radius(s, i) + Engagement.radius(s, t) + Math.max(0, range - MARGIN);
        double px = motion.x(t) - dx / distance * desired;
        double pz = motion.z(t) - dz / distance * desired;
        // QA-12: a place inside a building's footprint cannot be stood on: it moves back toward the archer, a half
        // block
        // at a time, to the first that is clear
        for (int k = 0; k < BACK_STEPS && s.footprintAt(cell(px, s, true), cell(pz, s, false)); k++) {
            px += dx / distance * BACK_STEP;
            pz += dz / distance * BACK_STEP;
        }
        double moved = DetMath.length(px - orders.targetX(i), pz - orders.targetZ(i));
        double away = DetMath.length(px - motion.x(i), pz - motion.z(i));
        // a place moved while a path is asked for supersedes it, and a target that shuffles would do so for good
        // (QA-12)
        if (s.paths().request(i) == 0 && moved > Math.max(REGOAL, away / 4)) {
            orders.setPlace(i, px, pz);
            s.bus().publish(new PlaceMoved(ctx.handle()));
        } else if (away <= REGOAL && gap <= range) {
            // QA-12: at its place, which the target's shuffle left a hair beyond the margin (a regoal's worth is more
            // than that): in range all the same, it fires; else it stood there WALKING for good
            CatapultRules.enterFiring(ctx);
        }
    }

    private static void closeFixed(
            Context<MatchState> ctx,
            double tx,
            double tz,
            double targetY,
            double gap,
            double targetRadius,
            boolean building) {
        MatchState s = ctx.host();
        int i = ctx.unit();
        double minRange = s.stats().deploy().minRange(i);
        if (minRange > 0 && gap < minRange - 1e-9) {
            UnitAi.finishOrder(ctx, true);
            return;
        }
        double range = effectiveRangeY(s, i, targetY);
        if (gap <= Math.max(0, range - MARGIN) + 1e-9) {
            CatapultRules.enterFiring(ctx);
            return;
        }
        MotionStore motion = s.motion();
        double dx = tx - motion.x(i);
        double dz = tz - motion.z(i);
        double distance = DetMath.length(dx, dz);
        double px;
        double pz;
        if (building) {
            double advance = gap - Math.max(0, range - MARGIN);
            px = distance > 0 ? motion.x(i) + dx / distance * advance : motion.x(i);
            pz = distance > 0 ? motion.z(i) + dz / distance * advance : motion.z(i);
            for (int k = 0; k < BACK_STEPS && s.footprintAt(cell(px, s, true), cell(pz, s, false)); k++) {
                px -= dx / distance * BACK_STEP;
                pz -= dz / distance * BACK_STEP;
            }
        } else {
            double desired = Engagement.radius(s, i) + targetRadius + Math.max(0, range - MARGIN);
            px = distance > 0 ? tx - dx / distance * desired : motion.x(i);
            pz = distance > 0 ? tz - dz / distance * desired : motion.z(i);
            for (int k = 0; k < BACK_STEPS && s.footprintAt(cell(px, s, true), cell(pz, s, false)); k++) {
                px += dx / distance * BACK_STEP;
                pz += dz / distance * BACK_STEP;
            }
        }
        OrderQueues orders = s.orders();
        double moved = DetMath.length(px - orders.targetX(i), pz - orders.targetZ(i));
        double away = DetMath.length(px - motion.x(i), pz - motion.z(i));
        if (s.paths().request(i) == 0 && moved > Math.max(REGOAL, away / 4)) {
            orders.setPlace(i, px, pz);
            s.bus().publish(new PlaceMoved(ctx.handle()));
        } else if (away <= REGOAL && gap <= range) {
            CatapultRules.enterFiring(ctx);
        }
    }

    /** data1 bit set after the one volley of a ground order with orders queued behind it (bit 0 marks the ranged weapon). */
    static final int VOLLEY = 2;

    static void windUp(Context<MatchState> ctx) {
        MatchState s = ctx.host();
        int i = ctx.unit();
        ctx.setData((int) s.tick() + s.stats().rangedPrepare(i), 1);
        if (s.orders().kind(i) == OrderKind.ATTACK_GROUND) {
            Melee.facePoint(s, i, ctx.handle(), CatapultRules.groundX(s, i), CatapultRules.groundZ(s, i));
            return;
        }
        int target = s.orders().target(i);
        if (BuildingStore.isBuilding(target)) {
            if (s.buildings().alive(target)) {
                Footprint at = s.footprintOf(target);
                Melee.facePoint(s, i, ctx.handle(), at.anchorX() + at.spanX() / 2.0, at.anchorZ() + at.spanZ() / 2.0);
            }
        } else if (s.entities().isAlive(target)) {
            Melee.face(s, i, ctx.handle(), Handle.index(target));
        }
    }

    static void strike(Context<MatchState> ctx) {
        MatchState s = ctx.host();
        int i = ctx.unit();
        OrderQueues orders = s.orders();
        int kind = orders.kind(i);
        boolean ground = kind == OrderKind.ATTACK_GROUND;
        if (ground && (ctx.data1() & VOLLEY) != 0) {
            if ((int) s.tick() - ctx.data0() >= 0) UnitAi.finishOrder(ctx, false); // the repeat has elapsed: next order
            return;
        }
        int target = ground ? Handle.NONE : orders.target(i);
        boolean building = !ground && BuildingStore.isBuilding(target);
        if (!ground) {
            if (building) {
                if (!s.buildings().alive(target)) {
                    UnitAi.finishOrder(ctx, false);
                    return;
                }
            } else if (Engagement.gone(s, target)) {
                CombatActions.findNext(ctx);
                return;
            }
        }
        StatService stats = s.stats();
        double gap;
        double targetY;
        double faceX;
        double faceZ;
        if (ground) {
            faceX = CatapultRules.groundX(s, i);
            faceZ = CatapultRules.groundZ(s, i);
            targetY = orders.slot(i);
            gap = Engagement.cellGap(s, i, faceX, faceZ);
        } else if (building) {
            Footprint at = s.footprintOf(target);
            faceX = at.anchorX() + at.spanX() / 2.0;
            faceZ = at.anchorZ() + at.spanZ() / 2.0;
            targetY = s.buildings().baseY(target);
            gap = Engagement.buildingGap(s, i, target);
        } else {
            int t = Handle.index(target);
            if (CombatActions.pursuitOver(ctx, t, false)) {
                UnitAi.finishOrder(ctx, false);
                return;
            }
            faceX = s.motion().x(t);
            faceZ = s.motion().z(t);
            targetY = s.motion().y(t);
            gap = Engagement.gap(s, i, t);
        }
        double blocks = HighGround.advantageY(s, i, targetY);
        double range = stats.rangedRange(i) * HighGround.rangeFactor(s, i, blocks);
        if (gap > range) {
            if (CombatActions.holding(ctx)) {
                UnitAi.finishOrder(ctx, false); // standing its ground, it lets the target go
            } else if (CatapultRules.isDeployed(ctx)) {
                ctx.go(UnitAi.PACKING);
            } else {
                ctx.go(UnitAi.CHASING);
            }
            return;
        }
        double minRange = stats.deploy().minRange(i);
        if (minRange > 0 && gap < minRange - 1e-9) {
            if (kind == OrderKind.ENGAGE) {
                CombatActions.findNext(ctx);
            } else {
                UnitAi.finishOrder(ctx, true);
            }
            return;
        }
        int tick = (int) s.tick();
        if (tick - ctx.data0() < 0) return; // modular int ticks keep cadence across the wrap
        Melee.facePoint(s, i, ctx.handle(), faceX, faceZ);
        double boost = HighGround.damageFactor(s, i, blocks);
        Damage damage = new Damage(
                target,
                ctx.handle(),
                (float) (stats.rangedDamage(i, 0) * boost),
                (float) (stats.rangedDamage(i, 1) * boost),
                (float) (stats.rangedDamage(i, 2) * boost),
                (float) (stats.rangedDamage(i, 3) * boost),
                List.of(),
                false);
        if (ground) {
            s.bus()
                    .publish(ShotRequested.ground(
                            ctx.handle(),
                            (int) Math.floor(faceX),
                            orders.slot(i),
                            (int) Math.floor(faceZ),
                            damage,
                            range,
                            stats.rangedSpeed(i),
                            stats.rangedSpread(i)));
        } else {
            s.bus()
                    .publish(new ShotRequested(
                            ctx.handle(), target, damage, range, stats.rangedSpeed(i), stats.rangedSpread(i)));
        }
        ctx.setData(tick + stats.rangedRepeat(i), 1);
        if (ground && orders.size(i) > 1) {
            // Ground fire with an order queued behind it is one volley; the order ends once the repeat has elapsed, so
            // chained orders never fire faster than rangedRepeat (CatapultRules keeps the cadence across the switch).
            ctx.setData(tick + stats.rangedRepeat(i), 1 | VOLLEY);
        }
    }
}
