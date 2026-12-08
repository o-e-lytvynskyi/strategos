package dev.strategos.core.sim.build;

import dev.strategos.core.content.Blueprint;
import dev.strategos.core.content.Footprint;
import dev.strategos.core.content.ScenarioScript.Event;
import dev.strategos.core.protocol.NoticeKind;
import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.shared.DetMath;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.sim.EntityStore;
import dev.strategos.core.sim.MatchBounds;
import dev.strategos.core.sim.MatchState;
import dev.strategos.core.sim.MotionStore;
import dev.strategos.core.sim.Notice;
import dev.strategos.core.sim.WorldEffect;
import dev.strategos.core.sim.prod.Production;
import dev.strategos.core.sim.prod.Techs;
import dev.strategos.core.sim.world.WritePriority;
import org.jspecify.annotations.Nullable;

/**
 * Raising a building (BLD-03, 04 §11.7): the first builder's arrival commits its foundation, so its columns block units
 * in the core's overlay, the units standing there are moved off, and the writer clears the blueprint's volume and fills
 * each column down to the ground. Then each tick its builders' work adds up, {@code r × n^0.7} for n builders of mean
 * rate r, in whole millionths of a tick, so n builders throughout finish in {@code ceil(T ÷ n^0.7)} ticks, T its
 * {@code Cost/time} in ticks; its progress, its hit points and the blocks the writer is asked for, in build order,
 * follow the work.
 */
@CoreApi
public final class Construction {
    /** Work in millionths of a tick at one builder's rate. */
    public static final long MICRO = 1_000_000;

    /** The exponent of the builders' diminishing returns (BLD-03). */
    public static final double EXPONENT = 0.7;

    /** The block the writer fills a column with, down from a floor layer to the ground under it. */
    public static final String FILL = "minecraft:dirt";

    /** The path of a builder's rate. */
    public static final String RATE = "Builder/rate";

    /** The path of a building's build time, in seconds for one builder. */
    public static final String TIME = "Cost/time";

    private Construction() {}

    /** The work building {@code handle} needs: its {@code Cost/time} in seconds as ticks, in millionths. */
    public static long needed(MatchState s, int handle) {
        BuildingStore b = s.buildings();
        int path = s.stats().path(TIME);
        double seconds = path < 0 ? Double.NaN : s.stats().blockValue(b.template(handle), b.faction(handle), path);
        double ticks = Double.isFinite(seconds) && seconds > 0 ? seconds * 20 : 1;
        return Math.max(1, Math.round(ticks * MICRO));
    }

    /** The work a tick adds with {@code builders} at work, their rates summing to {@code rates}. */
    public static long work(int builders, double rates) {
        if (builders <= 0 || rates <= 0) {
            return 0;
        }
        double mean = rates / builders;
        return Math.round(MICRO * mean * DetMath.pow(builders, EXPONENT));
    }

    /**
     * The foundation becomes a site (the first builder arrived): its columns block units, the units standing on them
     * are moved to the nearest free ground outside, and the writer clears its volume and fills its columns down to the
     * ground.
     */
    public static void commit(MatchState s, int handle) {
        BuildingStore buildings = s.buildings();
        if (buildings.state(handle) != BuildingStore.FOUNDATION) {
            return;
        }
        Blueprint b = s.blueprintOf(handle);
        Footprint at = s.footprintOf(handle);
        int baseY = buildings.baseY(handle);
        int site = Handle.index(handle);
        MatchBounds bounds = s.config().bounds();
        boolean obstructs = Placing.obstructs(s, buildings.template(handle), buildings.faction(handle));
        for (int cell : at.columns(b)) {
            int x = cell >>> 16;
            int z = cell & 0xFFFF;
            if (obstructs) {
                s.blockColumn(x, z); // a field's are walked on (ECO-09)
            }
            double ground = Placing.floor(s.surfaces(), bounds, x, z);
            int top = Double.isNaN(ground) ? baseY : (int) Math.round(ground) - 1; // the ground's top block
            for (int y = top + 1; y < baseY; y++) {
                s.outputs().add(new WorldEffect(site, WritePriority.CONSTRUCTION, x, y, z, FILL, handle));
            }
        }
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
        if (obstructs) {
            evict(s, at);
        }
        buildings.setState(handle, BuildingStore.CONSTRUCTING, buildings.progress(handle));
    }

    /** Units whose clearance overlaps a footprint go to the nearest free ground, nearest first, the lower cell first. */
    private static void evict(MatchState s, Footprint at) {
        EntityStore entities = s.entities();
        MotionStore motion = s.motion();
        for (int i = 0; i < entities.highWater(); i++) {
            if (!entities.aliveAt(i) || s.garrisoned(i)) {
                continue;
            }
            int cx = (int) Math.floor(motion.x(i));
            int cz = (int) Math.floor(motion.z(i));
            if (inside(at, cx, cz)
                    || (s.mobility(i) == dev.strategos.core.sim.nav.MobilityClass.LARGE
                            && !largeFootprintFits(s, cx, cz))) {
                putOut(s, i, nearestFree(s, at, cx, cz, s.mobility(i)));
            }
        }
    }

    /**
     * WORLD, every tick: a unit whose clearance overlaps a footprint, one that walked in between a commit and its page's
     * rebuild ({@code pageK} ticks at most), goes to the nearest free ground. Inside a footprint it stands on no
     * surface, so no path could take it out.
     */
    public static void evictBlocked(MatchState s) {
        if (!s.hasFootprints() && !s.hasLiveLargeUnits()) return;
        EntityStore entities = s.entities();
        MotionStore motion = s.motion();
        for (int i = 0; i < entities.highWater(); i++) {
            if (!entities.aliveAt(i) || s.garrisoned(i)) {
                continue;
            }
            int cx = (int) Math.floor(motion.x(i));
            int cz = (int) Math.floor(motion.z(i));
            if ((s.footprintAt(cx, cz) && !passingGate(s, i, cx, cz))
                    || (s.mobility(i) == dev.strategos.core.sim.nav.MobilityClass.LARGE
                            && !largeFootprintFits(s, cx, cz))) {
                putOut(s, i, nearestFree(s, new Footprint(cx, cz, 0, 1, 1), cx, cz, s.mobility(i)));
            }
        }
    }

    /** Whether column (cx, cz) is one of a gate that unit {@code i} may walk through (PATH-12): it is no obstruction. */
    private static boolean passingGate(MatchState s, int i, int cx, int cz) {
        if (s.play().gates().empty()) {
            return false;
        }
        dev.strategos.core.sim.nav.GateLinks.Pass pass =
                s.play().gates().passFor(s.surfacesFor(i), s.identity().faction(i), s.allies());
        return pass != null && pass.gate(cx, cz);
    }

    private static void putOut(MatchState s, int i, int @Nullable [] cell) {
        if (cell == null) {
            return;
        }
        MotionStore motion = s.motion();
        double x = cell[0] + 0.5;
        double z = cell[1] + 0.5;
        double floor = Placing.standFloor(s.surfacesFor(i), s.config().bounds(), cell[0], cell[1]);
        double y = Double.isNaN(floor) ? motion.y(i) : floor;
        motion.set(i, x, y, z, motion.yaw(i));
        s.frame().add(s.entities().handleAt(i), x, y, z, motion.yaw(i), (byte) 0);
        s.paths().setRepath(i, true);
    }

    /**
     * The free cell outside footprint {@code at} nearest (cx, cz), ring by ring, the lower distance first: ground a unit
     * can stand on with no footprint on it. Null when none lies within the footprint's size and 8 more.
     */
    public static int @Nullable [] nearestFree(MatchState s, Footprint at, int cx, int cz) {
        return nearestFree(s, at, cx, cz, dev.strategos.core.sim.nav.MobilityClass.INFANTRY);
    }

    public static int @Nullable [] nearestFree(
            MatchState s, Footprint at, int cx, int cz, dev.strategos.core.sim.nav.MobilityClass mobility) {
        for (int r = 1; r <= Math.max(at.spanX(), at.spanZ()) + 8; r++) {
            int[] best = null;
            double bestD = Double.POSITIVE_INFINITY;
            for (int x = cx - r; x <= cx + r; x++) {
                for (int z = cz - r; z <= cz + r; z++) {
                    if (Math.max(Math.abs(x - cx), Math.abs(z - cz)) != r || !free(s, at, x, z, mobility)) {
                        continue;
                    }
                    double d = (x - cx) * (double) (x - cx) + (z - cz) * (double) (z - cz);
                    if (d < bestD) {
                        bestD = d;
                        best = new int[] {x, z};
                    }
                }
            }
            if (best != null) {
                return best;
            }
        }
        return null;
    }

    /** Whether cell (x, z) lies outside footprint {@code at} on ground a unit of {@code mobility} can stand on. */
    public static boolean free(
            MatchState s, Footprint at, int x, int z, dev.strategos.core.sim.nav.MobilityClass mobility) {
        MatchBounds bounds = s.config().bounds();
        return x >= 0
                && z >= 0
                && x < bounds.sizeX()
                && z < bounds.sizeZ()
                && !inside(at, x, z)
                && !s.footprintAt(x, z)
                && !(mobility == dev.strategos.core.sim.nav.MobilityClass.LARGE && !largeFootprintFits(s, x, z))
                && !Double.isNaN(Placing.standFloor(s.surfaces(mobility), bounds, x, z));
    }

    /** A newly committed footprint is authoritative even before its page's WORLD rebuild. */
    private static boolean largeFootprintFits(MatchState s, int x, int z) {
        if (x == 0
                || z == 0
                || x + 1 >= s.config().bounds().sizeX()
                || z + 1 >= s.config().bounds().sizeZ()) return false;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) if (s.footprintAt(x + dx, z + dz)) return false;
        }
        return true;
    }

    private static boolean inside(Footprint at, int x, int z) {
        return x >= at.anchorX() && x < at.anchorX() + at.spanX() && z >= at.anchorZ() && z < at.anchorZ() + at.spanZ();
    }

    /**
     * One tick of repairing finished building {@code handle} (BLD-06, D-15): free, at half the build speed under the
     * builder rule, its hit points rising {@code max × work ÷ (2 × T)} a tick, never past the most; its damage stages
     * come back as they pass their thresholds.
     */
    public static void repair(MatchState s, int handle) {
        BuildingStore buildings = s.buildings();
        long add = work(buildings.tickBuilders(handle), buildings.tickRates(handle));
        buildings.clearTick(handle);
        if (add == 0) {
            return;
        }
        double max = s.buildingMaxHp(handle);
        double gain = max * add / (2.0 * needed(s, handle));
        buildings.setDamage(handle, Math.max(0, buildings.damage(handle) - gain));
        DamageStages.update(s, handle);
    }

    /**
     * One tick of building {@code handle}: this tick's builders' work is added, the writer is asked for the blocks the
     * work now covers, in build order, and a site whose work is done stands finished.
     */
    public static void step(MatchState s, int handle) {
        BuildingStore buildings = s.buildings();
        if (buildings.state(handle) != BuildingStore.CONSTRUCTING) {
            buildings.clearTick(handle);
            return;
        }
        long add = s.civs().rules(buildings.faction(handle)).construction().progress(s, handle);
        buildings.clearTick(handle);
        if (add == 0) {
            return;
        }
        long need = needed(s, handle);
        long done = Math.min(need, buildings.work(handle) + add);
        buildings.setWork(handle, done);
        Blueprint b = s.blueprintOf(handle);
        Footprint at = s.footprintOf(handle);
        int baseY = buildings.baseY(handle);
        int site = Handle.index(handle);
        int target = (int) Math.min(b.count(), done * b.count() / need);
        for (int k = buildings.placed(handle); k < target; k++) {
            s.outputs()
                    .add(new WorldEffect(
                            site,
                            WritePriority.CONSTRUCTION,
                            at.worldX(b.x(k), b.z(k)),
                            baseY + b.y(k),
                            at.worldZ(b.x(k), b.z(k)),
                            s.buildingMaterial(handle, b, k),
                            handle));
        }
        buildings.setPlaced(handle, Math.max(buildings.placed(handle), target));
        long progress = Math.min(BuildingStore.FULL, done * BuildingStore.FULL / need);
        boolean finished = done >= need && buildings.state(handle) != BuildingStore.COMPLETE;
        buildings.setState(
                handle,
                done >= need ? BuildingStore.COMPLETE : BuildingStore.CONSTRUCTING,
                done >= need ? BuildingStore.FULL : progress);
        if (finished) {
            s.matchStats().buildingBuilt(s.buildings().faction(handle));
            s.scenario().signal(Event.BUILDING_COMPLETED);
            Production.finished(s, handle); // its housing counts and a field ripens, as an instant building's do
            int faction = buildings.faction(handle);
            var landmark = s.civs().rules(faction).phase().nextLandmark(s, faction);
            if (landmark != null
                    && landmark.building()
                            .equals(s.templates()
                                    .byIndex(buildings.template(handle))
                                    .id())) {
                Techs.complete(
                        s,
                        faction,
                        java.util.Objects.requireNonNull(s.templates().tech(landmark.tech())));
            }
            WallGates.finished(s, handle); // a palisade gate opens its way (BLD-13)
            s.outputs()
                    .add(new Notice(
                            new FactionSlot(s.buildings().faction(handle)),
                            NoticeKind.BUILT,
                            handle,
                            s.templates()
                                    .byIndex(s.buildings().template(handle))
                                    .id()
                                    .value()));
        }
    }
}
