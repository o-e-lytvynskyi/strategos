package dev.strategos.core.sim.econ;

import dev.strategos.core.content.MapPopulation;
import dev.strategos.core.content.TreasureContent;
import dev.strategos.core.protocol.SpawnTreasure;
import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.shared.Hasher;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.sim.MatchBounds;
import dev.strategos.core.sim.MatchState;
import dev.strategos.core.sim.WorldEffect;
import dev.strategos.core.sim.world.WritePriority;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Stable, bounded map-pile identities. The live column index is derived from the saved records. */
public final class TreasureStore {
    public static final int LIMIT = MapPopulation.MAX_OBJECTS;
    private static final int SITE = -1; // one FIFO for marker placement, pickup and replacement
    private static final double CONTACT = 0.85; // half a cell plus the standard worker's avoidance radius
    private static final double Y_TOLERANCE = 0.25; // allows the thin marker underfoot, excludes another floor
    private int nextId = 1;
    private boolean dirty;
    private long digest;
    private final Int2ObjectOpenHashMap<Pile> columns = new Int2ObjectOpenHashMap<>();
    private final List<Pile> spent = new ArrayList<>();

    @CoreApi
    public record Pile(int id, TemplateId template, int x, int y, int z, int resource, long amount, String block) {
        /** A positive generation-zero owner protects the marker and cannot name a live unit or building. */
        public WorldEffect marker() {
            return new WorldEffect(SITE, WritePriority.COSMETIC, x, y, z, block, id, new WorldEffect.Marker(id, block));
        }

        WorldEffect removal() {
            return new WorldEffect(
                    SITE, WritePriority.COSMETIC, x, y, z, WorldEffect.AIR, 0, new WorldEffect.Marker(id, block));
        }

        void hash(Hasher h) {
            h.putInt(id)
                    .putString(template.value())
                    .putInt(x)
                    .putInt(y)
                    .putInt(z)
                    .putInt(resource)
                    .putLong(amount)
                    .putString(block);
        }
    }

    @CoreApi
    public record Saved(int nextId, List<Pile> active, List<Pile> spent) {
        public static final Saved EMPTY = new Saved(1, List.of(), List.of());

        public Saved {
            active = List.copyOf(active);
            spent = List.copyOf(spent);
        }

        /** Checks decoded data before any index is built, including global uniqueness of IDs and live columns. */
        public boolean valid(MatchBounds bounds, int resources) {
            if (nextId < 1 || nextId > LIMIT + 1 || active.size() + spent.size() != nextId - 1) return false;
            var ids = new java.util.BitSet(nextId);
            var occupied = new it.unimi.dsi.fastutil.ints.IntOpenHashSet();
            for (Pile p : active) {
                if (!occupied.add(key(p.x(), p.z()))) return false;
            }
            for (var group : List.of(active, spent)) {
                int previous = 0;
                for (Pile p : group) {
                    if (p.id() <= previous
                            || p.id() >= nextId
                            || ids.get(p.id())
                            || !bounds.contains(p.x(), p.z())
                            || p.y() < bounds.minY()
                            || p.y() > bounds.maxY()
                            || p.resource() < 0
                            || p.resource() >= resources
                            || p.amount() <= 0
                            || p.amount() > TreasureContent.MAX_UNITS * Amount.UNIT
                            || !TreasureContent.validBlock(p.block())) return false;
                    ids.set(p.id());
                    previous = p.id();
                }
            }
            return true;
        }
    }

    private static int key(int x, int z) {
        return (x << 16) | (z & 0xffff);
    }

    public boolean full() {
        return nextId > LIMIT;
    }

    public boolean occupied(int x, int z) {
        return columns.containsKey(key(x, z));
    }

    public int activeId(int x, int z) {
        Pile pile = columns.get(key(x, z));
        return pile == null ? 0 : pile.id();
    }

    public boolean active() {
        return !columns.isEmpty();
    }

    public Pile spawn(SpawnTreasure at, TreasureTemplate.Definition yield) {
        if (full() || occupied(at.x(), at.z())) throw new IllegalStateException("treasure column or ID unavailable");
        Pile p = new Pile(
                nextId++, at.template(), at.x(), at.y(), at.z(), yield.resource(), yield.amount(), yield.block());
        columns.put(key(at.x(), at.z()), p);
        dirty = true;
        return p;
    }

    /** Detached, sorted projections. Nobody can collect through these views. */
    public List<Pile> piles() {
        return columns.values().stream()
                .sorted(Comparator.comparingInt(Pile::id))
                .toList();
    }

    public List<Pile> spent() {
        return spent.stream().sorted(Comparator.comparingInt(Pile::id)).toList();
    }

    public Saved save() {
        return nextId == 1 ? Saved.EMPTY : new Saved(nextId, piles(), spent());
    }

    public void restore(Saved saved, MatchBounds bounds, int resources) {
        if (!saved.valid(bounds, resources)) throw new IllegalArgumentException("invalid saved treasure records");
        nextId = saved.nextId();
        columns.clear();
        for (Pile p : saved.active()) columns.put(key(p.x(), p.z()), p);
        spent.clear();
        spent.addAll(saved.spent());
        dirty = true;
    }

    public long mix(long previous) {
        if (nextId == 1) return previous;
        if (dirty) {
            Hasher h = new Hasher(0x5452454153555245L).putInt(nextId).putInt(columns.size());
            for (Pile p : piles()) p.hash(h);
            for (Pile p : spent()) p.hash(h);
            digest = h.finish();
            dirty = false;
        }
        return Hasher.mix(previous, digest);
    }

    /** Lower live entity index wins simultaneous contact. Each body can touch at most nine neighbouring columns. */
    public void collect(MatchState s) {
        for (int i = 0; i < s.entities().highWater() && active(); i++) {
            if (!s.entities().aliveAt(i) || s.garrisoned(i)) continue;
            int faction = s.identity().faction(i);
            if (faction < 0
                    || faction >= s.config().factions()
                    || s.outcome().defeated(faction)
                    || !s.stats().canGather(i)
                    || !s.stats().classes(i).contains("Worker")) continue;
            double x = s.motion().x(i);
            double y = s.motion().y(i);
            double z = s.motion().z(i);
            int cx = (int) Math.floor(x);
            int cz = (int) Math.floor(z);
            for (int px = cx - 1; px <= cx + 1; px++) {
                for (int pz = cz - 1; pz <= cz + 1; pz++) {
                    Pile p = columns.get(key(px, pz));
                    if (p == null || Math.abs(y - p.y()) > Y_TOLERANCE) continue;
                    double dx = x - (p.x() + 0.5);
                    double dz = z - (p.z() + 0.5);
                    if (dx * dx + dz * dz > CONTACT * CONTACT) continue;
                    int r = p.resource();
                    long room = Long.MAX_VALUE - p.amount();
                    if (s.treasury().stock(faction, r) > room || s.treasury().looted(faction, r) > room) continue;
                    columns.remove(key(px, pz));
                    spent.add(p);
                    dirty = true;
                    s.treasury().loot(faction, r, p.amount());
                    s.outputs().add(p.removal());
                }
            }
        }
    }
}
