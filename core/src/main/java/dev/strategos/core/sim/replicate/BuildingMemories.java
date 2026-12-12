package dev.strategos.core.sim.replicate;

import dev.strategos.core.content.Blueprint;
import dev.strategos.core.content.CorePaths;
import dev.strategos.core.protocol.UnitHud;
import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.shared.Hasher;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.sim.MatchBounds;
import dev.strategos.core.sim.MatchConfig;
import dev.strategos.core.sim.MatchState;
import dev.strategos.core.sim.MatchSystem;
import dev.strategos.core.sim.Phase;
import dev.strategos.core.sim.build.BuildingStore;
import dev.strategos.core.sim.stats.StatService;
import dev.strategos.core.sim.vision.SharedSight;
import dev.strategos.core.sim.vision.VisionGrid;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.TreeSet;

/** Samples enemy building observations for each faction after the WORLD vision and terrain updates. */
@CoreApi
public final class BuildingMemories implements MatchSystem {
    private static final BuildingMemory EMPTY = BuildingMemory.empty();

    private final MatchBounds bounds;
    private final BuildingMemory[] memories;
    private final boolean[] present;
    private final long[] digests;
    private final InfluenceCache[] influenceByOwner;

    // Derived from the current stat service. Cold caches after restore produce the same observations.
    private static final class InfluenceCache {
        private final StatService stats;
        private final long version;
        private final BuildingMemory.Influence[] byTemplate;

        private InfluenceCache(StatService stats, long version, int templates) {
            this.stats = stats;
            this.version = version;
            this.byTemplate = new BuildingMemory.Influence[templates];
        }
    }

    private int[] liveHandles = new int[0];

    public BuildingMemories(MatchConfig config) {
        bounds = config.bounds();
        memories = new BuildingMemory[config.factions()];
        present = new boolean[config.factions()];
        digests = new long[config.factions()];
        influenceByOwner = new InfluenceCache[config.factions()];
        Arrays.fill(memories, EMPTY);
    }

    @Override
    public Phase phase() {
        return Phase.WORLD;
    }

    public BuildingMemory get(FactionSlot viewer) {
        return viewer.value() < memories.length ? memories[viewer.value()] : EMPTY;
    }

    public boolean hasMemory(int faction) {
        return faction >= 0 && faction < present.length && present[faction];
    }

    public long digest(int faction) {
        return faction >= 0 && faction < digests.length ? digests[faction] : 0L;
    }

    /** A pristine match writes no section. Otherwise entries are in faction order. */
    public List<BuildingMemory> save() {
        for (BuildingMemory memory : memories) {
            if (!memory.equals(EMPTY)) return List.copyOf(Arrays.asList(memories));
        }
        return List.of();
    }

    /** Validate the full section before publishing any of it. */
    public void restore(List<BuildingMemory> saved, long tick) {
        if (tick < 0 || (!saved.isEmpty() && saved.size() != memories.length)) {
            throw new IllegalArgumentException("invalid building memory section");
        }
        for (BuildingMemory memory : saved) {
            if (memory.updatedAt() > tick) {
                throw new IllegalArgumentException("building memory after snapshot tick");
            }
            for (BuildingMemory.Seen seen : memory.buildings()) {
                if (!participant(seen.owner())) {
                    throw new IllegalArgumentException("remembered owner outside the match");
                }
                if (!inside(seen.x(), seen.y(), seen.z(), seen.spanX(), seen.spanZ())) {
                    throw new IllegalArgumentException("remembered footprint outside the match");
                }
            }
        }
        if (saved.isEmpty()) {
            Arrays.fill(memories, EMPTY);
            Arrays.fill(present, false);
            Arrays.fill(digests, 0L);
            return;
        }
        for (int f = 0; f < memories.length; f++) set(f, saved.get(f));
    }

    @Override
    public void run(MatchState state) {
        var vision = state.visionSystem();
        if (vision == null) return;
        BuildingStore store = state.buildings();
        if (store.empty() && !anyRememberedBuildings()) return;
        int liveCount = store.empty() ? 0 : collectLive(state, store);
        for (int f = 0; f < memories.length; f++) {
            BuildingMemory before = memories[f];
            if (liveCount == 0 && before.buildings().isEmpty()) continue;
            BuildingMemory next = observe(state, store, f, before, liveCount, vision.grid(f));
            if (!next.equals(before)) set(f, next);
        }
    }

    private boolean anyRememberedBuildings() {
        for (BuildingMemory memory : memories) {
            if (!memory.buildings().isEmpty()) return true;
        }
        return false;
    }

    private void set(int faction, BuildingMemory memory) {
        if (memory.equals(EMPTY)) {
            memories[faction] = EMPTY;
            present[faction] = false;
            digests[faction] = 0L;
            return;
        }
        memories[faction] = memory;
        present[faction] = true;
        digests[faction] = computeDigest(faction, memory);
    }

    private static long computeDigest(int faction, BuildingMemory memory) {
        long h = Hasher.mix(0x564945574552L, faction); // VIEWER
        h = Hasher.mix(h, memory.updatedAt());
        var entries = memory.buildings();
        h = Hasher.mix(h, entries.size());
        for (int i = 0; i < entries.size(); i++) {
            var seen = entries.get(i);
            h = Hasher.mix(h, seen.handle());
            String id = seen.template().value();
            h = Hasher.mix(h, id.length());
            for (int c = 0; c < id.length(); c++) h = Hasher.mix(h, id.charAt(c));
            h = Hasher.mix(h, seen.owner());
            h = Hasher.mix(h, seen.x());
            h = Hasher.mix(h, seen.y());
            h = Hasher.mix(h, seen.z());
            h = Hasher.mix(h, seen.rotation());
            h = Hasher.mix(h, seen.spanX());
            h = Hasher.mix(h, seen.spanZ());
            h = Hasher.mix(h, seen.health());
            h = Hasher.mix(h, seen.tick());
            if (seen.complete()) {
                h = Hasher.mix(h, 0xC04);
                h = Hasher.mix(h, seen.influence().radius());
                h = Hasher.mix(h, seen.influence().weight());
            }
        }
        var cleared = memory.cleared();
        h = Hasher.mix(h, cleared.size());
        for (int i = 0; i < cleared.size(); i++) h = Hasher.mix(h, cleared.get(i));
        return h;
    }

    private int collectLive(MatchState state, BuildingStore store) {
        int cap = store.capacity();
        if (liveHandles.length < cap) liveHandles = new int[cap];
        int count = 0;
        for (int k = 0; k < cap; k++) {
            int handle = store.handleAt(k);
            if (handle == Handle.NONE) continue;
            int owner = store.faction(handle);
            if (!participant(owner)) continue;
            int rot = store.rotation(handle);
            Blueprint bp = state.blueprintOf(handle);
            int spanX = rot % 2 == 0 ? bp.sizeX() : bp.sizeZ();
            int spanZ = rot % 2 == 0 ? bp.sizeZ() : bp.sizeX();
            if (inside(store.anchorX(handle), store.baseY(handle), store.anchorZ(handle), spanX, spanZ)) {
                liveHandles[count++] = handle;
            }
        }
        boolean sorted = true;
        for (int i = 1; i < count; i++) {
            if (Integer.compareUnsigned(liveHandles[i - 1], liveHandles[i]) > 0) {
                sorted = false;
                break;
            }
        }
        if (!sorted) {
            for (int i = 0; i < count; i++) liveHandles[i] ^= Integer.MIN_VALUE;
            Arrays.sort(liveHandles, 0, count);
            for (int i = 0; i < count; i++) liveHandles[i] ^= Integer.MIN_VALUE;
        }
        return count;
    }

    private BuildingMemory observe(
            MatchState state, BuildingStore store, int viewer, BuildingMemory before, int liveCount, VisionGrid grid) {
        List<BuildingMemory.Seen> prior = before.buildings();
        if (liveCount == 0 && prior.isEmpty()) return before;
        long tick = state.tick();
        List<Integer> sameTickCleared = before.updatedAt() == tick ? before.cleared() : List.of();
        List<BuildingMemory.Seen> out = null;
        TreeSet<Integer> cleared = null;
        int surviving = prior.size();

        for (int i = 0; i < prior.size(); i++) {
            BuildingMemory.Seen seen = prior.get(i);
            int handle = seen.handle();
            if (isLiveValid(state, store, handle)) {
                int owner = store.faction(handle);
                if (!friendly(state, viewer, owner)) {
                    int ax = store.anchorX(handle);
                    int az = store.anchorZ(handle);
                    int y = store.baseY(handle);
                    int rot = store.rotation(handle);
                    Blueprint bp = state.blueprintOf(handle);
                    int spanX = rot % 2 == 0 ? bp.sizeX() : bp.sizeZ();
                    int spanZ = rot % 2 == 0 ? bp.sizeZ() : bp.sizeX();
                    if (!containsCleared(sameTickCleared, handle)
                            && footprintSight(grid, ax, az, spanX, spanZ, false)) {
                        TemplateId template = state.templates()
                                .byIndex(store.template(handle))
                                .id();
                        double maxHp = state.buildingMaxHp(handle);
                        int health = UnitHud.Entry.health(maxHp - store.damage(handle), maxHp);
                        boolean complete = !state.legacyReplay() && store.state(handle) == BuildingStore.COMPLETE;
                        var influence = influence(state, store.template(handle), owner, complete);
                        if (!sameObservation(
                                seen, template, owner, ax, y, az, rot, health, spanX, spanZ, complete, influence)) {
                            if (out == null) out = new ArrayList<>(prior.subList(0, i));
                            out.add(new BuildingMemory.Seen(
                                    handle, template, owner, ax, y, az, rot, health, tick, spanX, spanZ, complete,
                                    influence));
                        } else if (out != null) {
                            out.add(seen);
                        }
                        continue;
                    }
                    if ((ax != seen.x() || az != seen.z() || y != seen.y()) && fullyVisible(grid, seen)) {
                        if (out == null) out = new ArrayList<>(prior.subList(0, i));
                        if (cleared == null) {
                            cleared = new TreeSet<>(Integer::compareUnsigned);
                            cleared.addAll(sameTickCleared);
                        }
                        cleared.add(handle);
                        surviving--;
                        continue;
                    }
                    if (out != null) out.add(seen);
                    continue;
                }
            }
            if (fullyVisible(grid, seen)) {
                if (out == null) out = new ArrayList<>(prior.subList(0, i));
                if (cleared == null) {
                    cleared = new TreeSet<>(Integer::compareUnsigned);
                    cleared.addAll(sameTickCleared);
                }
                cleared.add(handle);
                surviving--;
            } else if (out != null) {
                out.add(seen);
            }
        }

        // Keep existing ghosts at capacity; only a positive site observation can clear one.
        int remaining = BuildingMemory.MAX_BUILDINGS - surviving;
        for (int k = 0; k < liveCount && remaining > 0; k++) {
            int handle = liveHandles[k];
            int owner = store.faction(handle);
            if (friendly(state, viewer, owner)) continue;
            if (findSeen(prior, handle) >= 0 || containsCleared(sameTickCleared, handle)) continue;
            int ax = store.anchorX(handle);
            int az = store.anchorZ(handle);
            int rot = store.rotation(handle);
            Blueprint bp = state.blueprintOf(handle);
            int spanX = rot % 2 == 0 ? bp.sizeX() : bp.sizeZ();
            int spanZ = rot % 2 == 0 ? bp.sizeZ() : bp.sizeX();
            if (!footprintSight(grid, ax, az, spanX, spanZ, false)) continue;
            if (out == null) out = new ArrayList<>(prior);
            TemplateId template =
                    state.templates().byIndex(store.template(handle)).id();
            double maxHp = state.buildingMaxHp(handle);
            int health = UnitHud.Entry.health(maxHp - store.damage(handle), maxHp);
            boolean complete = !state.legacyReplay() && store.state(handle) == BuildingStore.COMPLETE;
            var influence = influence(state, store.template(handle), owner, complete);
            out.add(new BuildingMemory.Seen(
                    handle,
                    template,
                    owner,
                    ax,
                    store.baseY(handle),
                    az,
                    rot,
                    health,
                    tick,
                    spanX,
                    spanZ,
                    complete,
                    influence));
            remaining--;
        }

        if (out == null) return before;
        return new BuildingMemory(tick, out, cleared == null ? sameTickCleared : List.copyOf(cleared));
    }

    private boolean isLiveValid(MatchState state, BuildingStore store, int handle) {
        if (!store.alive(handle)) return false;
        int owner = store.faction(handle);
        if (!participant(owner)) return false;
        int rot = store.rotation(handle);
        Blueprint bp = state.blueprintOf(handle);
        int spanX = rot % 2 == 0 ? bp.sizeX() : bp.sizeZ();
        int spanZ = rot % 2 == 0 ? bp.sizeZ() : bp.sizeX();
        return inside(store.anchorX(handle), store.baseY(handle), store.anchorZ(handle), spanX, spanZ);
    }

    private static boolean friendly(MatchState state, int viewer, int owner) {
        if (owner == viewer) return true;
        var diplomacy = state.diplomacy();
        return diplomacy.teamPlay()
                && diplomacy.alliedFactions(viewer, owner)
                && SharedSight.shares(state, viewer, owner); // before cartography an ally's building is seen like any
    }

    private BuildingMemory.Influence influence(MatchState state, int template, int owner, boolean complete) {
        if (!complete) return BuildingMemory.Influence.NONE;
        StatService stats = state.stats();
        long version = stats.version(owner);
        InfluenceCache cache = influenceByOwner[owner];
        if (cache == null || cache.stats != stats || cache.version != version) {
            cache = new InfluenceCache(stats, version, state.templates().indexCount());
            influenceByOwner[owner] = cache;
        }
        BuildingMemory.Influence value = cache.byTemplate[template];
        if (value == null) {
            value = readInfluence(stats, template, owner);
            cache.byTemplate[template] = value;
        }
        return value;
    }

    private static BuildingMemory.Influence readInfluence(StatService stats, int template, int owner) {
        int radiusPath = stats.path(CorePaths.TERRITORY_RADIUS);
        if (radiusPath < 0) return BuildingMemory.Influence.NONE;
        double radius = stats.blockValue(template, owner, radiusPath);
        if (Double.isNaN(radius) || radius < 1) return BuildingMemory.Influence.NONE;
        int weightPath = stats.path(CorePaths.TERRITORY_WEIGHT);
        double weight = weightPath < 0 ? Double.NaN : stats.blockValue(template, owner, weightPath);
        return new BuildingMemory.Influence(
                (int) Math.round(radius), Double.isNaN(weight) ? 1 : (int) Math.round(weight));
    }

    private static boolean sameObservation(
            BuildingMemory.Seen seen,
            TemplateId template,
            int owner,
            int x,
            int y,
            int z,
            int rotation,
            int health,
            int spanX,
            int spanZ,
            boolean complete,
            BuildingMemory.Influence influence) {
        return seen.owner() == owner
                && seen.x() == x
                && seen.y() == y
                && seen.z() == z
                && seen.rotation() == rotation
                && seen.health() == health
                && seen.spanX() == spanX
                && seen.spanZ() == spanZ
                && seen.complete() == complete
                && seen.influence().equals(influence)
                && seen.template().equals(template);
    }

    private static int findSeen(List<BuildingMemory.Seen> list, int handle) {
        int lo = 0;
        int hi = list.size() - 1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            int cmp = Integer.compareUnsigned(list.get(mid).handle(), handle);
            if (cmp < 0) lo = mid + 1;
            else if (cmp > 0) hi = mid - 1;
            else return mid;
        }
        return -1;
    }

    private static boolean containsCleared(List<Integer> cleared, int handle) {
        int lo = 0;
        int hi = cleared.size() - 1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            int cmp = Integer.compareUnsigned(cleared.get(mid), handle);
            if (cmp < 0) lo = mid + 1;
            else if (cmp > 0) hi = mid - 1;
            else return true;
        }
        return false;
    }

    private boolean participant(int faction) {
        return faction >= 0 && faction < memories.length;
    }

    private boolean inside(int x, int y, int z, int spanX, int spanZ) {
        return x >= 0
                && z >= 0
                && y >= bounds.minY()
                && y <= bounds.maxY()
                && spanX > 0
                && spanZ > 0
                && spanX <= bounds.sizeX()
                && spanZ <= bounds.sizeZ()
                && x <= bounds.sizeX() - spanX
                && z <= bounds.sizeZ() - spanZ;
    }

    /** Whether the entire remembered footprint is currently in sight. */
    public static boolean fullyVisible(VisionGrid grid, BuildingMemory.Seen seen) {
        return footprintSight(grid, seen.x(), seen.z(), seen.spanX(), seen.spanZ(), true);
    }

    private static boolean footprintSight(VisionGrid grid, int x, int z, int spanX, int spanZ, boolean all) {
        int lastX = VisionGrid.cellOf((double) x + spanX - 1);
        int lastZ = VisionGrid.cellOf((double) z + spanZ - 1);
        for (int cz = VisionGrid.cellOf(z); cz <= lastZ; cz++) {
            for (int cx = VisionGrid.cellOf(x); cx <= lastX; cx++) {
                if ((grid.count(cx, cz) > 0) != all) return !all;
            }
        }
        return all;
    }
}
