package dev.strategos.core.sim.build;

import dev.strategos.core.content.Blueprint;
import dev.strategos.core.content.CorePaths;
import dev.strategos.core.content.Footprint;
import dev.strategos.core.content.ScenarioScript.Event;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.sim.MatchState;
import dev.strategos.core.sim.WorldEffect;
import dev.strategos.core.sim.garrison.Garrisons;
import dev.strategos.core.sim.nav.BlockClass;
import dev.strategos.core.sim.prod.Production;
import dev.strategos.core.sim.trade.Markets;
import dev.strategos.core.sim.victory.Relics;
import dev.strategos.core.sim.world.WritePriority;
import org.jspecify.annotations.Nullable;

/**
 * A building's life in the core that touches the rest of the match: its hit points, its instant placement and its
 * fall. Split out of {@link MatchState} in M4 T1, which keeps the calls.
 */
public final class BuildingLife {
    private BuildingLife() {}

    /**
     * Building {@code handle}'s most hit points: {@code Health/max} through its faction's modifiers, rising with its
     * construction from a thousandth of it at the foundation (BLD-03).
     */
    public static double maxHp(MatchState s, int handle) {
        int path = s.stats().path(CorePaths.HEALTH);
        double v = path < 0
                ? Double.NaN
                : s.stats()
                        .blockValue(
                                s.buildings().template(handle), s.buildings().faction(handle), path);
        double full = Double.isFinite(v) && v > 0 ? v : CorePaths.DEFAULT_HEALTH;
        if (s.buildings().state(handle) == BuildingStore.COMPLETE) {
            return full;
        }
        return full * Math.max(1, s.buildings().progress(handle)) / BuildingStore.FULL;
    }

    /** Pays and places a foundation, or returns {@link Handle#NONE} if the faction cannot pay. */
    public static int placeFoundation(MatchState s, int template, int faction, Footprint at, int baseY, long[] cost) {
        boolean paid = s.treasury().pay(faction, cost);
        if (!paid && !s.legacyReplay()) return Handle.NONE;
        BuildingStore buildings = s.buildings();
        int handle = buildings.create(template, faction, at, baseY, BuildingStore.FOUNDATION, 0);
        if (!s.legacyReplay()) {
            buildings.recordFoundationCost(handle, cost);
        }
        Blueprint b = s.blueprintOf(handle);
        if (s.legacyReplay() || Placing.hasPlacementSight(s, faction, at, b)) {
            WallTops.checkFlat(s, handle, template, faction, b, at);
        }
        buildings.setSlots(handle, Placing.slots(s, at));
        s.civs().rules(faction).construction().onPlaced(s, handle);
        return handle;
    }

    /**
     * A finished building at once (BLD-01's instant placement, for scenarios and tests): its footprint's columns are
     * blocked for units, and the writer is asked to clear its volume and place its blocks in build order. Its handle.
     */
    public static int placeComplete(MatchState s, int template, int faction, Footprint at, int baseY) {
        int handle = s.buildings().create(template, faction, at, baseY, BuildingStore.COMPLETE, BuildingStore.FULL);
        s.matchStats().buildingBuilt(faction);
        Blueprint b = s.blueprintOf(handle);
        WallTops.checkFlat(s, handle, template, faction, b, at);
        if (Placing.obstructs(s, template, faction)) { // a field does not (ECO-09)
            for (int cell : at.columns(b)) {
                s.blockColumn(cell >>> 16, cell & 0xFFFF);
            }
        }
        writeBlueprint(s, Handle.index(handle), handle, b, at, baseY);
        s.scenario().signal(Event.BUILDING_COMPLETED);
        Production.finished(s, handle); // its housing counts (ECO-06)
        WallGates.finished(s, handle); // a palisade gate opens its way (BLD-13)
        WallTops.raise(s, handle, false); // a stone wall's top is walkable (BLD-14)
        return handle;
    }

    /** A transfer to another capacity pool must leave its existing foundations' slots reserved. */
    public static boolean canTransfer(MatchState s, int handle, int to) {
        if (s.legacyReplay() || to == s.gaia()) return true;
        if (!Placing.isGate(s, s.buildings().template(handle), to)) return true;
        if (s.config().rules().play().revealMap() && WallGates.isGate(s, handle)) {
            return WallGates.completionSlots(s, to) > 0;
        }
        return WallGates.remaining(s, to) > 0;
    }

    /**
     * Building {@code handle} changes owner to faction {@code to} (CMB-10, M9 spec §2.5), the one way a building does:
     * the units inside come out; the old owner loses its housing and gets its queue refunded; the rally point is
     * cleared; then the new owner holds it and its housing. Vision, territory and stats follow the faction on their
     * own (they read it each tick). Gates require a slot in the new owner's capacity pool.
     *
     * <p>{@code to} is a player faction or Gaia (TERR-04, M14 spec §2.8): a building decaying away from its owner turns
     * Gaia. Its queue is refunded to the old owner and its garrison comes out as for any new owner; from then on
     * nobody trains in it and nobody gives it orders. It holds no player's population (the old owner loses its housing,
     * Gaia has none) and no rally point; it is coloured as the ground it stands on, which the writer reads from the
     * faction. Its blocks stay as they are, and stats answer for Gaia's slot, so it trains nothing for anyone.
     */
    public static void transfer(MatchState s, int handle, int to) {
        BuildingStore b = s.buildings();
        if (b.faction(handle) == to || !canTransfer(s, handle, to)) {
            return;
        }
        if (!s.garrison().empty()) {
            Garrisons.ejectAll(s, handle);
        }
        Production.lost(s, handle);
        WallGates.lost(s, handle);
        b.queues().setRally(handle, BuildingStore.RALLY_NONE, 0, 0, 0);
        b.setFaction(handle, to);
        if (b.state(handle) == BuildingStore.COMPLETE && to < s.gaia()) { // Gaia houses nobody (TERR-04)
            s.population().house(to, Production.housing(s, handle));
            WallGates.finished(s, handle); // a gate is its new owner's
        }
    }

    /**
     * Cancels an uncommitted foundation without touching world blocks or footprint columns, and refunds its full cost.
     */
    public static void cancelFoundation(MatchState s, int handle) {
        BuildingStore buildings = s.buildings();
        int faction = buildings.faction(handle);
        s.treasury().refund(faction, cancellationRefund(s, handle));
        Production.lost(s, handle);
        WallGates.lost(s, handle);
        buildings.remove(handle);
    }

    /** Calculates an uncommitted foundation's refund from its paid price. Older saves and active sites use today's price. */
    public static long[] cancellationRefund(MatchState s, int handle) {
        BuildingStore buildings = s.buildings();
        long @Nullable [] paid = buildings.foundationCost(handle);
        if (paid != null) {
            return paid.clone();
        }
        long[] cost = s.costs().of(s.stats(), buildings.template(handle), buildings.faction(handle));
        return refund(cost, buildings.progress(handle));
    }

    /**
     * Building {@code handle} falls (BLD-01: 0 hit points): its blocks above its floor layer go, the floor stays as a
     * foundation; its columns are released, and the core's terrain gets the air the writer will leave.
     */
    public static void destroy(MatchState s, int handle) {
        if (!s.play().relics().empty()) {
            Relics.onBuildingDestroyed(s, handle); // what it held lies on its floor (MATCH-10)
        }
        if (!s.garrison().empty()) {
            Garrisons.ejectAll(s, handle); // the units inside come out alive at the door (BLD-16)
        }
        Markets.lost(s, handle); // the trade routes that name it end (ECO-13)
        Production.lost(s, handle); // its housing and its queue (ECO-06, PROD-01)
        WallGates.lost(s, handle); // its gate is gone (BLD-13)
        if (s.legacyReplay() || s.buildings().state(handle) != BuildingStore.FOUNDATION) {
            WallTops.lower(s, handle); // so is its top (BLD-14)
            Blueprint b = s.blueprintOf(handle);
            Footprint at = s.footprintOf(handle);
            int baseY = s.buildings().baseY(handle);
            int site = Handle.index(handle);
            for (int k = b.count() - 1; k >= 0; k--) { // top-down, the reverse of the build order
                if (b.y(k) == 0) {
                    continue;
                }
                int x = at.worldX(b.x(k), b.z(k));
                int z = at.worldZ(b.x(k), b.z(k));
                s.outputs()
                        .add(new WorldEffect(
                                site, WritePriority.DAMAGE_STAGE, x, baseY + b.y(k), z, WorldEffect.AIR, 0));
                s.editVoxel(x, baseY + b.y(k), z, BlockClass.AIR);
            }
            if (!s.play().relics().empty()) {
                Relics.onBuildingFallen(s, at, b, baseY + 1); // a relic lying on its wall top comes down (MATCH-10)
            }
            if (Placing.obstructs(
                    s, s.buildings().template(handle), s.buildings().faction(handle))) {
                for (int cell : at.columns(b)) {
                    s.releaseColumn(cell >>> 16, cell & 0xFFFF);
                }
            }
        }
        s.buildings().remove(handle);
    }

    /**
     * What a building {@code progress} thousandths built gives back of its {@code cost} when cancelled (BLD-09): {@code
     * cost × (1000 − progress) ÷ 1000} per resource, rounded down to the thousandth (the balance sheet's rule).
     */
    public static long[] refund(long[] cost, long progress) {
        long left = BuildingStore.FULL - Math.max(0, Math.min(BuildingStore.FULL, progress));
        long[] out = new long[cost.length];
        for (int r = 0; r < cost.length; r++) {
            // Scale the quotient and remainder separately so the intermediate product fits in a long.
            long whole = cost[r] / BuildingStore.FULL;
            long remainder = cost[r] % BuildingStore.FULL;
            out[r] = whole * left + remainder * left / BuildingStore.FULL;
        }
        return out;
    }

    /**
     * Asks the writer for a finished blueprint at {@code at}, its lowest layer at {@code baseY}: the box's empty cells
     * cleared, then its blocks in build order, under write site {@code site}, owned by {@code owner} (a building's
     * handle, or 0 for none).
     */
    public static void writeBlueprint(MatchState s, int site, int owner, Blueprint b, Footprint at, int baseY) {
        boolean[] filled = new boolean[b.sizeX() * b.sizeY() * b.sizeZ()];
        for (int k = 0; k < b.count(); k++) {
            filled[(b.x(k) * b.sizeY() + b.y(k)) * b.sizeZ() + b.z(k)] = true;
        }
        for (int x = 0; x < b.sizeX(); x++) {
            for (int z = 0; z < b.sizeZ(); z++) {
                if (!b.covers(x, z)) {
                    continue;
                }
                for (int y = 0; y < b.sizeY(); y++) {
                    if (!filled[(x * b.sizeY() + y) * b.sizeZ() + z]) {
                        s.outputs()
                                .add(new WorldEffect(
                                        site,
                                        WritePriority.CONSTRUCTION,
                                        at.worldX(x, z),
                                        baseY + y,
                                        at.worldZ(x, z),
                                        WorldEffect.AIR,
                                        0));
                    }
                }
            }
        }
        for (int k = 0; k < b.count(); k++) {
            s.outputs()
                    .add(new WorldEffect(
                            site,
                            WritePriority.CONSTRUCTION,
                            at.worldX(b.x(k), b.z(k)),
                            baseY + b.y(k),
                            at.worldZ(b.x(k), b.z(k)),
                            s.buildingMaterial(owner, b, k),
                            owner));
        }
    }
}
