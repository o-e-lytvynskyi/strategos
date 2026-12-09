package dev.strategos.core.sim.aura;

import dev.strategos.core.content.AuraDef;
import dev.strategos.core.content.ClassFilter;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.content.UnitTemplate;
import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.shared.Hasher;
import dev.strategos.core.sim.Allies;
import dev.strategos.core.sim.EntityStore;
import dev.strategos.core.sim.IdentityStore;
import dev.strategos.core.sim.MatchState;
import dev.strategos.core.sim.spatial.UnitFilter;
import dev.strategos.core.sim.stats.Modifier;
import dev.strategos.core.sim.stats.StatService;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.function.IntConsumer;
import org.jspecify.annotations.Nullable;

/**
 * Aura state in one match (CMB-14, M14 §2.5): per (emitter handle, aura id) the sorted handles it currently covers,
 * and per (covered handle, aura id) the cover count, so overlapping emitters of the same aura never stack while
 * distinct auras do. Both tables stay canonically sorted, empty while no unit is covered (so matches without auras
 * hash and save bit-identically), and reuse primitive buffers for allocation-free steady-state ticks.
 */
public final class AuraStore {
    /** One emitter's covered handles for one aura, as a snapshot keeps it. */
    @CoreApi
    public record Row(int emitter, int aura, List<Integer> targets) {
        public Row {
            targets = List.copyOf(targets);
        }
    }

    /** What a save keeps: the aura id table and the non-empty emitter rows (empty while nothing is covered). */
    @CoreApi
    public record Saved(List<String> ids, List<Row> rows) {
        public static final Saved EMPTY = new Saved(List.of(), List.of());

        public Saved {
            ids = List.copyOf(ids);
            rows = List.copyOf(rows);
        }
    }

    private final int[] emptyInts = new int[0];

    private int[] emitterHandles = new int[4];
    private String[] emitterAuraIds = {"", "", "", ""};
    private int[][] emitterTargets = new int[4][];
    private int[] emitterTargetCounts = new int[4];
    private int emitterCount;

    private int[] coverHandles = new int[16];
    private String[] coverAuraIds = new String[16];
    private int[] coverCounts = new int[16];
    private int coverCount;
    // Derived count of living units whose template carries >= 1 aura; never saved or hashed.
    private int livingEmitterUnits;

    {
        Arrays.fill(emitterTargets, emptyInts);
        Arrays.fill(coverAuraIds, "");
    }

    private static final class Compiled {
        final boolean[] templateMatches;
        final List<Modifier> modifiers;
        final int source;

        Compiled(boolean[] templateMatches, List<Modifier> modifiers, int source) {
            this.templateMatches = templateMatches;
            this.modifiers = modifiers;
            this.source = source;
        }
    }

    private @Nullable TemplateSet cachedFor;
    private @Nullable Compiled[] compiled = new Compiled[0];
    private @Nullable UnitFilter[] ownFilters = new UnitFilter[0];
    private @Nullable UnitFilter[] alliedFilters = new UnitFilter[0];
    private final Collector collector = new Collector();

    private static final class Collector implements IntConsumer {
        private int[] handles = new int[64];
        private int count;
        private @Nullable MatchState state;
        private boolean @Nullable [] matches;

        void reset(MatchState state, boolean[] matches) {
            this.state = state;
            this.matches = matches;
            this.count = 0;
        }

        @Override
        public void accept(int unitSlot) {
            MatchState s = this.state;
            boolean[] m = this.matches;
            if (s != null
                    && m != null
                    && s.entities().aliveAt(unitSlot)
                    && !s.garrisoned(unitSlot)
                    && m[s.identity().templateIndex(unitSlot)]) {
                if (count == handles.length) {
                    handles = Arrays.copyOf(handles, handles.length * 2);
                }
                handles[count++] = s.entities().handleAt(unitSlot);
            }
        }
    }

    public boolean empty() {
        return emitterCount == 0 && coverCount == 0;
    }

    /** Number of emitters currently covering at least one target. */
    public int emitterEntryCount() {
        return emitterCount;
    }

    /** Derived count of living units whose template carries at least one aura. */
    public int livingEmitterUnits() {
        return livingEmitterUnits;
    }

    /** Updates the derived emitter count when {@code UnitLifecycle} spawns a unit. */
    public void onUnitSpawned(TemplateSet templates, int templateIndex) {
        if (templates.auraIndicesOf(templateIndex).length > 0) {
            livingEmitterUnits++;
        }
    }

    /** Cover count of unit {@code handle} under aura {@code auraId}, or 0 when not covered. */
    public int coverCount(int handle, String auraId) {
        int at = findCover(handle, auraId);
        return at >= 0 ? coverCounts[at] : 0;
    }

    /** Sorted copy of handles currently covered by {@code emitterHandle} for {@code auraId}. */
    public List<Integer> targetsOf(int emitterHandle, String auraId) {
        int row = findEmitter(emitterHandle, auraId);
        if (row < 0) {
            return List.of();
        }
        int n = emitterTargetCounts[row];
        int[] targets = emitterTargets[row];
        List<Integer> out = new ArrayList<>(n);
        for (int k = 0; k < n; k++) {
            out.add(targets[k]);
        }
        return out;
    }

    /** Evaluates one aura of one living emitter, diffing against its previous covered set. */
    void evaluate(MatchState s, int emitterHandle, int emitterSlot, AuraDef def, int auraIndex) {
        Compiled c = compiled(s.templates(), def, auraIndex);
        int newCount;
        if (s.garrisoned(emitterSlot)) {
            newCount = 0;
        } else {
            int faction = s.identity().faction(emitterSlot);
            UnitFilter filter = def.affects() == AuraDef.Affects.OWN
                    ? ownFilter(faction)
                    : alliedFilter(faction, s.config().factions(), s.allies());
            collector.reset(s, c.templateMatches);
            s.spatial()
                    .forEachInRadiusAnyOrder(
                            s.motion().x(emitterSlot), s.motion().z(emitterSlot), def.radius(), filter, collector);
            newCount = collector.count;
            if (newCount > 1) {
                sortHandles(collector.handles, newCount);
            }
        }
        int[] newHandles = collector.handles;
        int row = findEmitter(emitterHandle, def.id());
        if (row < 0 && newCount == 0) {
            return;
        }
        int oldCount = row >= 0 ? emitterTargetCounts[row] : 0;
        int[] oldHandles = row >= 0 ? emitterTargets[row] : emptyInts;
        int o = 0;
        int n = 0;
        while (o < oldCount && n < newCount) {
            int oh = oldHandles[o];
            int nh = newHandles[n];
            if (oh == nh) {
                o++;
                n++;
            } else if (oh < nh) {
                removeCover(s, oh, def.id(), c.source);
                o++;
            } else {
                addCover(s, nh, def.id(), c.modifiers);
                n++;
            }
        }
        while (o < oldCount) {
            removeCover(s, oldHandles[o++], def.id(), c.source);
        }
        while (n < newCount) {
            addCover(s, newHandles[n++], def.id(), c.modifiers);
        }
        if (newCount == 0) {
            removeEmitterRow(row);
        } else if (row < 0) {
            insertEmitterRow(-row - 1, emitterHandle, def.id(), newHandles, newCount);
        } else {
            copyIntoEmitterRow(row, newHandles, newCount);
        }
    }

    /**
     * Releases any covers emitted by {@code handle} immediately (same tick) and drops any cover entries held by
     * {@code handle} without touching {@code handle}'s stats after death.
     */
    public void onUnitRemoved(MatchState s, int handle) {
        if (s.templates().auraIndicesOf(s.identity().templateIndex(Handle.index(handle))).length > 0
                && livingEmitterUnits > 0) {
            livingEmitterUnits--;
        }
        if (empty()) {
            return;
        }
        int lo = lowerBoundEmitter(handle);
        int hi = lo;
        while (hi < emitterCount && emitterHandles[hi] == handle) {
            hi++;
        }
        for (int r = hi - 1; r >= lo; r--) {
            String auraId = emitterAuraIds[r];
            int auraIdx = s.templates().auraIndex(auraId);
            int source = auraIdx >= 0 ? AuraDef.source(auraIdx) : 0;
            int n = emitterTargetCounts[r];
            int[] targets = emitterTargets[r];
            for (int j = 0; j < n; j++) {
                removeCover(s, targets[j], auraId, source);
            }
            removeEmitterRow(r);
        }

        int clo = lowerBoundCover(handle);
        int chi = clo;
        while (chi < coverCount && coverHandles[chi] == handle) {
            chi++;
        }
        if (clo < chi) {
            removeCoverRange(clo, chi);
            for (int r = emitterCount - 1; r >= 0; r--) {
                int n = emitterTargetCounts[r];
                int[] targets = emitterTargets[r];
                int pos = Arrays.binarySearch(targets, 0, n, handle);
                if (pos >= 0) {
                    if (n == 1) {
                        removeEmitterRow(r);
                    } else {
                        System.arraycopy(targets, pos + 1, targets, pos, n - pos - 1);
                        emitterTargetCounts[r] = n - 1;
                    }
                }
            }
        }
    }

    /** Re-applies active aura personal modifiers after a template swap (DATA-03). */
    public void reapply(MatchState s, TemplateSet old) {
        livingEmitterUnits = recountEmitters(s.templates(), s.entities(), s.identity());
        if (empty()) {
            cachedFor = null;
            return;
        }
        EntityStore alive = s.entities();
        for (int k = 0; k < coverCount; k++) {
            int oldIdx = old.auraIndex(coverAuraIds[k]);
            if (oldIdx >= 0 && alive.isAlive(coverHandles[k])) {
                s.stats().removePersonal(coverHandles[k], AuraDef.source(oldIdx));
            }
        }
        cachedFor = null;
        TemplateSet next = s.templates();
        for (int r = emitterCount - 1; r >= 0; r--) {
            int emitter = emitterHandles[r];
            String auraId = emitterAuraIds[r];
            int newIdx = next.auraIndex(auraId);
            if (newIdx < 0
                    || !alive.isAlive(emitter)
                    || !containsIndex(next.auraIndicesOf(s.identity().templateIndex(Handle.index(emitter))), newIdx)) {
                int n = emitterTargetCounts[r];
                int[] targets = emitterTargets[r];
                for (int j = 0; j < n; j++) {
                    decrementCoverCount(targets[j], auraId);
                }
                removeEmitterRow(r);
            }
        }
        int kept = 0;
        for (int k = 0; k < coverCount; k++) {
            String auraId = coverAuraIds[k];
            int newIdx = next.auraIndex(auraId);
            if (newIdx >= 0 && alive.isAlive(coverHandles[k])) {
                if (kept != k) {
                    coverHandles[kept] = coverHandles[k];
                    coverAuraIds[kept] = auraId;
                    coverCounts[kept] = coverCounts[k];
                }
                AuraDef def = next.auras().get(newIdx);
                List<Modifier> mods = compiled(next, def, newIdx).modifiers;
                for (int m = 0; m < mods.size(); m++) {
                    s.stats().addPersonal(coverHandles[kept], mods.get(m));
                }
                kept++;
            }
        }
        Arrays.fill(coverAuraIds, kept, coverCount, "");
        coverCount = kept;
    }

    /** Mixes non-empty aura state into {@code h} in canonical sorted order. */
    public long mix(long h, EntityStore alive) {
        h = Hasher.mix(h, 0x41555241L);
        for (int k = 0; k < emitterCount; k++) {
            int emitter = emitterHandles[k];
            if (!alive.isAlive(emitter)) {
                continue;
            }
            h = Hasher.mix(h, emitter);
            h = mixString(h, emitterAuraIds[k]);
            int n = emitterTargetCounts[k];
            int[] targets = emitterTargets[k];
            for (int j = 0; j < n; j++) {
                if (alive.isAlive(targets[j])) {
                    h = Hasher.mix(h, targets[j]);
                }
            }
            h = Hasher.mix(h, -1L);
        }
        for (int k = 0; k < coverCount; k++) {
            int handle = coverHandles[k];
            if (!alive.isAlive(handle)) {
                continue;
            }
            h = Hasher.mix(h, handle);
            h = mixString(h, coverAuraIds[k]);
            h = Hasher.mix(h, coverCounts[k]);
        }
        return h;
    }

    /** Saves active emitter cover rows; returns {@link Saved#EMPTY} when nothing is covered. */
    public Saved save(MatchState s) {
        if (empty()) {
            return Saved.EMPTY;
        }
        EntityStore alive = s.entities();
        List<String> ids = new ArrayList<>();
        for (AuraDef def : s.templates().auras()) {
            ids.add(def.id());
        }
        List<Row> rows = new ArrayList<>();
        for (int k = 0; k < emitterCount; k++) {
            int emitter = emitterHandles[k];
            if (!alive.isAlive(emitter)) {
                continue;
            }
            int auraIdx = Collections.binarySearch(ids, emitterAuraIds[k]);
            if (auraIdx < 0) {
                continue;
            }
            int n = emitterTargetCounts[k];
            int[] arr = emitterTargets[k];
            List<Integer> targets = new ArrayList<>(n);
            for (int j = 0; j < n; j++) {
                if (alive.isAlive(arr[j])) {
                    targets.add(arr[j]);
                }
            }
            if (!targets.isEmpty()) {
                rows.add(new Row(emitter, auraIdx, targets));
            }
        }
        return rows.isEmpty() ? Saved.EMPTY : new Saved(ids, rows);
    }

    /**
     * Replaces the state with a saved one, rebuilding cover counts and re-applying personal modifiers from
     * {@code templates} to live units; rows for an aura the set lacks are dropped. Called on fresh stats.
     */
    public void restore(
            Saved saved, TemplateSet templates, StatService stats, EntityStore alive, IdentityStore identity) {
        clear();
        for (Row row : saved.rows()) {
            int auraIdx = row.aura();
            if (auraIdx < 0 || auraIdx >= saved.ids().size()) {
                throw new IllegalArgumentException("auras: no id at " + auraIdx);
            }
            String auraId = saved.ids().get(auraIdx);
            int emitter = row.emitter();
            if (!alive.isAlive(emitter)) {
                throw new IllegalArgumentException("auras: row for " + emitter + ", which is no live unit");
            }
            List<Integer> targets = row.targets();
            if (targets.isEmpty()) {
                continue;
            }
            for (int j = 0; j < targets.size(); j++) {
                int target = targets.get(j);
                if (!alive.isAlive(target)) {
                    throw new IllegalArgumentException("auras: target " + target + " is no live unit");
                }
                if (j > 0 && Integer.compare(target, targets.get(j - 1)) <= 0) {
                    throw new IllegalArgumentException("auras: targets must be strictly ascending");
                }
            }
            if (templates.aura(auraId) == null) {
                continue;
            }
            int pos = findEmitter(emitter, auraId);
            if (pos >= 0) {
                throw new IllegalArgumentException("auras: duplicate row for (" + emitter + ", " + auraId + ")");
            }
            int[] arr = new int[targets.size()];
            for (int j = 0; j < targets.size(); j++) {
                int target = targets.get(j);
                arr[j] = target;
                int cat = findCover(target, auraId);
                if (cat >= 0) {
                    coverCounts[cat]++;
                } else {
                    insertCover(-cat - 1, target, auraId, 1);
                }
            }
            insertEmitterRow(-pos - 1, emitter, auraId, arr, arr.length);
        }
        for (int k = 0; k < coverCount; k++) {
            String auraId = coverAuraIds[k];
            int idx = templates.auraIndex(auraId);
            AuraDef def = templates.auras().get(idx);
            List<Modifier> mods = compiled(templates, def, idx).modifiers;
            int handle = coverHandles[k];
            for (int m = 0; m < mods.size(); m++) {
                stats.addPersonal(handle, mods.get(m));
            }
        }
        livingEmitterUnits = recountEmitters(templates, alive, identity);
    }

    private static int recountEmitters(TemplateSet templates, EntityStore alive, IdentityStore identity) {
        if (!templates.hasAuras()) {
            return 0;
        }
        int count = 0;
        int highWater = alive.highWater();
        for (int i = 0; i < highWater; i++) {
            if (alive.aliveAt(i) && templates.auraIndicesOf(identity.templateIndex(i)).length > 0) {
                count++;
            }
        }
        return count;
    }

    private void clear() {
        Arrays.fill(emitterAuraIds, 0, emitterCount, "");
        Arrays.fill(emitterTargetCounts, 0, emitterCount, 0);
        emitterCount = 0;
        Arrays.fill(coverAuraIds, 0, coverCount, "");
        coverCount = 0;
        livingEmitterUnits = 0;
    }

    private void addCover(MatchState s, int targetHandle, String auraId, List<Modifier> modifiers) {
        int at = findCover(targetHandle, auraId);
        if (at >= 0) {
            coverCounts[at]++;
            return;
        }
        insertCover(-at - 1, targetHandle, auraId, 1);
        for (int k = 0; k < modifiers.size(); k++) {
            s.stats().addPersonal(targetHandle, modifiers.get(k));
        }
    }

    private void removeCover(MatchState s, int targetHandle, String auraId, int source) {
        int at = findCover(targetHandle, auraId);
        if (at < 0) {
            return;
        }
        if (coverCounts[at] > 1) {
            coverCounts[at]--;
            return;
        }
        removeCoverRange(at, at + 1);
        if (s.entities().isAlive(targetHandle)) {
            s.stats().removePersonal(targetHandle, source);
        }
    }

    @SuppressWarnings("ReferenceEquality") // a swapped-in set is another object, whatever it equals
    private Compiled compiled(TemplateSet templates, AuraDef def, int auraIndex) {
        if (cachedFor != templates) {
            cachedFor = templates;
            compiled = new Compiled[templates.auras().size()];
        }
        Compiled made = compiled[auraIndex];
        if (made == null) {
            ClassFilter filter = ClassFilter.compile(def.classes(), templates.tokens());
            boolean[] matches = new boolean[templates.indexCount()];
            for (UnitTemplate t : templates.all()) {
                matches[t.netIndex()] = filter.matches(templates.tokens().bits(t.classes()));
            }
            int source = AuraDef.source(auraIndex);
            List<Modifier> mods = new ArrayList<>(def.modifiers().size());
            for (AuraDef.Mod m : def.modifiers()) {
                mods.add(
                        switch (m.op()) {
                            case "mul" -> Modifier.mul(m.path(), m.value(), source);
                            case "replace" -> Modifier.replace(m.path(), m.value(), source);
                            default -> Modifier.add(m.path(), m.value(), source);
                        });
            }
            made = new Compiled(matches, List.copyOf(mods), source);
            compiled[auraIndex] = made;
        }
        return made;
    }

    private UnitFilter ownFilter(int faction) {
        int mask = 1 << faction;
        if (faction >= ownFilters.length) {
            ownFilters = Arrays.copyOf(ownFilters, faction + 1);
        }
        UnitFilter filter = ownFilters[faction];
        if (filter == null || filter.factions() != mask) {
            filter = new UnitFilter(mask, 0);
            ownFilters[faction] = filter;
        }
        return filter;
    }

    private UnitFilter alliedFilter(int faction, int players, Allies allies) {
        int mask = 1 << faction;
        for (int f = 0; f < players; f++) {
            if (allies.allied(faction, f)) {
                mask |= 1 << f;
            }
        }
        if (faction >= alliedFilters.length) {
            alliedFilters = Arrays.copyOf(alliedFilters, faction + 1);
        }
        UnitFilter filter = alliedFilters[faction];
        if (filter == null || filter.factions() != mask) {
            filter = new UnitFilter(mask, 0);
            alliedFilters[faction] = filter;
        }
        return filter;
    }

    private int findEmitter(int handle, String auraId) {
        int lo = 0;
        int hi = emitterCount - 1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            int c = Integer.compare(emitterHandles[mid], handle);
            if (c == 0) {
                c = emitterAuraIds[mid].compareTo(auraId);
            }
            if (c == 0) {
                return mid;
            }
            if (c < 0) {
                lo = mid + 1;
            } else {
                hi = mid - 1;
            }
        }
        return -(lo + 1);
    }

    private int lowerBoundEmitter(int handle) {
        int lo = 0;
        int hi = emitterCount;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (Integer.compare(emitterHandles[mid], handle) < 0) {
                lo = mid + 1;
            } else {
                hi = mid;
            }
        }
        return lo;
    }

    private void insertEmitterRow(int at, int handle, String auraId, int[] src, int len) {
        if (emitterCount == emitterHandles.length) {
            int oldLen = emitterHandles.length;
            int size = oldLen * 2;
            emitterHandles = Arrays.copyOf(emitterHandles, size);
            emitterAuraIds = Arrays.copyOf(emitterAuraIds, size);
            emitterTargets = Arrays.copyOf(emitterTargets, size);
            emitterTargetCounts = Arrays.copyOf(emitterTargetCounts, size);
            Arrays.fill(emitterAuraIds, oldLen, size, "");
            Arrays.fill(emitterTargets, oldLen, size, emptyInts);
        }
        int[] recycled = emitterTargets[emitterCount];
        System.arraycopy(emitterHandles, at, emitterHandles, at + 1, emitterCount - at);
        System.arraycopy(emitterAuraIds, at, emitterAuraIds, at + 1, emitterCount - at);
        System.arraycopy(emitterTargets, at, emitterTargets, at + 1, emitterCount - at);
        System.arraycopy(emitterTargetCounts, at, emitterTargetCounts, at + 1, emitterCount - at);
        emitterHandles[at] = handle;
        emitterAuraIds[at] = auraId;
        if (recycled.length < len) {
            recycled = new int[Math.max(16, len)];
        }
        System.arraycopy(src, 0, recycled, 0, len);
        emitterTargets[at] = recycled;
        emitterTargetCounts[at] = len;
        emitterCount++;
    }

    private void copyIntoEmitterRow(int row, int[] src, int len) {
        int[] dst = emitterTargets[row];
        if (dst.length < len) {
            dst = new int[Math.max(len, dst.length * 2)];
            emitterTargets[row] = dst;
        }
        System.arraycopy(src, 0, dst, 0, len);
        emitterTargetCounts[row] = len;
    }

    private void removeEmitterRow(int at) {
        int[] freed = emitterTargets[at];
        int tail = emitterCount - at - 1;
        if (tail > 0) {
            System.arraycopy(emitterHandles, at + 1, emitterHandles, at, tail);
            System.arraycopy(emitterAuraIds, at + 1, emitterAuraIds, at, tail);
            System.arraycopy(emitterTargets, at + 1, emitterTargets, at, tail);
            System.arraycopy(emitterTargetCounts, at + 1, emitterTargetCounts, at, tail);
        }
        emitterCount--;
        emitterAuraIds[emitterCount] = "";
        emitterTargets[emitterCount] = freed;
        emitterTargetCounts[emitterCount] = 0;
    }

    private int findCover(int handle, String auraId) {
        int lo = 0;
        int hi = coverCount - 1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            int c = Integer.compare(coverHandles[mid], handle);
            if (c == 0) {
                c = coverAuraIds[mid].compareTo(auraId);
            }
            if (c == 0) {
                return mid;
            }
            if (c < 0) {
                lo = mid + 1;
            } else {
                hi = mid - 1;
            }
        }
        return -(lo + 1);
    }

    private int lowerBoundCover(int handle) {
        int lo = 0;
        int hi = coverCount;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (Integer.compare(coverHandles[mid], handle) < 0) {
                lo = mid + 1;
            } else {
                hi = mid;
            }
        }
        return lo;
    }

    private void insertCover(int at, int handle, String auraId, int initialCount) {
        if (coverCount == coverHandles.length) {
            int oldLen = coverHandles.length;
            int size = oldLen * 2;
            coverHandles = Arrays.copyOf(coverHandles, size);
            coverAuraIds = Arrays.copyOf(coverAuraIds, size);
            coverCounts = Arrays.copyOf(coverCounts, size);
            Arrays.fill(coverAuraIds, oldLen, size, "");
        }
        System.arraycopy(coverHandles, at, coverHandles, at + 1, coverCount - at);
        System.arraycopy(coverAuraIds, at, coverAuraIds, at + 1, coverCount - at);
        System.arraycopy(coverCounts, at, coverCounts, at + 1, coverCount - at);
        coverHandles[at] = handle;
        coverAuraIds[at] = auraId;
        coverCounts[at] = initialCount;
        coverCount++;
    }

    private void removeCoverRange(int from, int to) {
        int removed = to - from;
        int tail = coverCount - to;
        if (tail > 0) {
            System.arraycopy(coverHandles, to, coverHandles, from, tail);
            System.arraycopy(coverAuraIds, to, coverAuraIds, from, tail);
            System.arraycopy(coverCounts, to, coverCounts, from, tail);
        }
        Arrays.fill(coverAuraIds, coverCount - removed, coverCount, "");
        coverCount -= removed;
    }

    private void decrementCoverCount(int targetHandle, String auraId) {
        int at = findCover(targetHandle, auraId);
        if (at < 0) {
            return;
        }
        if (coverCounts[at] > 1) {
            coverCounts[at]--;
        } else {
            removeCoverRange(at, at + 1);
        }
    }

    private static boolean containsIndex(int[] indices, int target) {
        for (int idx : indices) {
            if (idx == target) {
                return true;
            }
        }
        return false;
    }

    /**
     * Deterministic, zero-allocation in-place sort on {@code a[0..n)}: {@link Arrays#sort(int[], int, int)} allocates
     * a merge buffer inside {@code DualPivotQuicksort.tryMergeRuns} once {@code n >= 44} on multi-run grid outputs.
     */
    private static void sortHandles(int[] a, int n) {
        if (n <= 32) {
            for (int i = 1; i < n; i++) {
                int v = a[i];
                int j = i - 1;
                while (j >= 0 && a[j] > v) {
                    a[j + 1] = a[j];
                    j--;
                }
                a[j + 1] = v;
            }
            return;
        }
        for (int i = (n >>> 1) - 1; i >= 0; i--) {
            siftDown(a, i, n);
        }
        for (int end = n - 1; end > 0; end--) {
            int max = a[0];
            a[0] = a[end];
            a[end] = max;
            siftDown(a, 0, end);
        }
    }

    private static void siftDown(int[] a, int i, int n) {
        int v = a[i];
        int half = n >>> 1;
        while (i < half) {
            int child = (i << 1) + 1;
            int c = a[child];
            int right = child + 1;
            if (right < n && a[right] > c) {
                child = right;
                c = a[right];
            }
            if (v >= c) {
                break;
            }
            a[i] = c;
            i = child;
        }
        a[i] = v;
    }

    private static long mixString(long h, String s) {
        h = Hasher.mix(h, s.length());
        for (int c = 0; c < s.length(); c++) {
            h = Hasher.mix(h, s.charAt(c));
        }
        return h;
    }
}
