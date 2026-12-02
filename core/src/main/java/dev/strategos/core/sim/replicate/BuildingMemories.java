package dev.strategos.core.sim.replicate;

import dev.strategos.core.content.Footprint;
import dev.strategos.core.protocol.UnitHud;
import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.Hasher;
import dev.strategos.core.sim.MatchBounds;
import dev.strategos.core.sim.MatchConfig;
import dev.strategos.core.sim.MatchState;
import dev.strategos.core.sim.MatchSystem;
import dev.strategos.core.sim.Phase;
import dev.strategos.core.sim.build.BuildingStore;
import dev.strategos.core.sim.vision.VisionGrid;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

/** Samples building observations for each faction after the WORLD vision and terrain updates. */
@CoreApi
public final class BuildingMemories implements MatchSystem {
    private static final BuildingMemory EMPTY = BuildingMemory.empty();

    private final MatchBounds bounds;
    private final BuildingMemory[] memories;
    private final boolean[] present;
    private final long[] digests;

    private record Live(Footprint footprint, int owner, int y) {
        boolean at(BuildingMemory.Seen seen) {
            return footprint.anchorX() == seen.x() && footprint.anchorZ() == seen.z() && y == seen.y();
        }
    }

    public BuildingMemories(MatchConfig config) {
        bounds = config.bounds();
        memories = new BuildingMemory[config.factions()];
        present = new boolean[config.factions()];
        digests = new long[config.factions()];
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
        Map<Integer, Live> live = liveBuildings(state);
        for (int f = 0; f < memories.length; f++) {
            BuildingMemory before = memories[f];
            BuildingMemory next = observe(state, before, live, vision.grid(f));
            if (!next.equals(before)) set(f, next);
        }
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
        }
        var cleared = memory.cleared();
        h = Hasher.mix(h, cleared.size());
        for (int i = 0; i < cleared.size(); i++) h = Hasher.mix(h, cleared.get(i));
        return h;
    }

    private Map<Integer, Live> liveBuildings(MatchState state) {
        BuildingStore store = state.buildings();
        Map<Integer, Live> live = new TreeMap<>(Integer::compareUnsigned);
        for (int handle : store.handles()) {
            int owner = store.faction(handle);
            if (!participant(owner)) continue;
            int y = store.baseY(handle);
            Footprint fp = state.footprintOf(handle);
            if (inside(fp.anchorX(), y, fp.anchorZ(), fp.spanX(), fp.spanZ())) {
                live.put(handle, new Live(fp, owner, y));
            }
        }
        return live;
    }

    private static BuildingMemory observe(
            MatchState state, BuildingMemory before, Map<Integer, Live> live, VisionGrid grid) {
        if (live.isEmpty() && before.buildings().isEmpty()) return before;
        long tick = state.tick();
        var cleared = new TreeSet<Integer>(Integer::compareUnsigned);
        if (before.updatedAt() == tick) cleared.addAll(before.cleared());
        Map<Integer, BuildingMemory.Seen> visible = new LinkedHashMap<>();
        for (Map.Entry<Integer, Live> entry : live.entrySet()) {
            int handle = entry.getKey();
            Live building = entry.getValue();
            Footprint fp = building.footprint();
            if (!cleared.contains(handle)
                    && footprintSight(grid, fp.anchorX(), fp.anchorZ(), fp.spanX(), fp.spanZ(), false)) {
                double maxHp = state.buildingMaxHp(handle);
                int health = UnitHud.Entry.health(maxHp - state.buildings().damage(handle), maxHp);
                visible.put(
                        handle,
                        new BuildingMemory.Seen(
                                handle,
                                state.templates()
                                        .byIndex(state.buildings().template(handle))
                                        .id(),
                                building.owner(),
                                fp.anchorX(),
                                building.y(),
                                fp.anchorZ(),
                                fp.rotation(),
                                health,
                                tick,
                                fp.spanX(),
                                fp.spanZ()));
            }
        }
        boolean changed = !visible.isEmpty();
        List<BuildingMemory.Seen> out = new ArrayList<>();
        for (BuildingMemory.Seen seen : before.buildings()) {
            var current = visible.remove(seen.handle());
            if (current != null) {
                out.add(current);
                continue;
            }
            var atSite = live.get(seen.handle());
            if ((atSite == null || !atSite.at(seen))
                    && footprintSight(grid, seen.x(), seen.z(), seen.spanX(), seen.spanZ(), true)) {
                cleared.add(seen.handle());
                changed = true;
            } else {
                out.add(seen);
            }
        }
        if (!changed) return before;
        // Keep existing ghosts at capacity; only a positive site observation can clear one.
        for (var seen : visible.values()) {
            if (out.size() == BuildingMemory.MAX_BUILDINGS) break;
            out.add(seen);
        }
        return new BuildingMemory(tick, out, List.copyOf(cleared));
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
