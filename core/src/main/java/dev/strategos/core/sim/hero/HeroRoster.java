package dev.strategos.core.sim.hero;

import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.content.UnitTemplate;
import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.shared.Hasher;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.sim.EntityStore;
import dev.strategos.core.sim.IdentityStore;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Per-faction hero state (CMB-14, M14 §2.5): the handle of the faction's currently living hero (or {@link Handle#NONE})
 * and a bitset of hero templates used (trained or spawned at least once) in this match, indexed by {@link
 * TemplateSet#heroIndex(int)}. Empty while no faction has ever trained or spawned a hero, so matches without heroes save
 * and hash bit-identically.
 */
public final class HeroRoster {
    /** One faction's living hero handle and used hero template ids, as a snapshot keeps it. */
    @CoreApi
    public record Row(int faction, int alive, List<String> used) {
        public Row {
            used = List.copyOf(used);
        }
    }

    /** Saved hero roster across factions (empty while no hero was ever trained or spawned). */
    @CoreApi
    public record Saved(List<Row> rows) {
        public static final Saved EMPTY = new Saved(List.of());

        public Saved {
            rows = List.copyOf(rows);
        }
    }

    private final int[] alive;
    private final long[] used;

    public HeroRoster(int factions) {
        this.alive = new int[factions];
        this.used = new long[factions];
    }

    /** The handle of faction {@code faction}'s living hero, or {@link Handle#NONE} when none is alive. */
    public int alive(int faction) {
        return faction >= 0 && faction < alive.length ? alive[faction] : Handle.NONE;
    }

    /** Whether faction {@code faction} currently has a living hero. */
    public boolean hasAlive(int faction) {
        return alive(faction) != Handle.NONE;
    }

    /** Whether faction {@code faction} has already trained or spawned hero bit {@code heroIndex} in this match. */
    public boolean isUsed(int faction, int heroIndex) {
        return faction >= 0
                && faction < used.length
                && heroIndex >= 0
                && heroIndex < Long.SIZE
                && (used[faction] & (1L << heroIndex)) != 0;
    }

    /** Raw bitset of used hero indices for {@code faction}. */
    public long usedMask(int faction) {
        return faction >= 0 && faction < used.length ? used[faction] : 0L;
    }

    /** Whether no faction has a living hero or has ever used one. */
    public boolean empty() {
        for (int f = 0; f < alive.length; f++) {
            if (alive[f] != Handle.NONE || used[f] != 0L) {
                return false;
            }
        }
        return true;
    }

    /** Records a newly spawned hero for {@code faction} at {@code handle} with hero bit {@code heroIndex}. */
    public void onSpawn(int faction, int handle, int heroIndex) {
        if (faction < 0 || faction >= alive.length || heroIndex < 0 || heroIndex >= Long.SIZE) {
            return;
        }
        alive[faction] = handle;
        used[faction] |= 1L << heroIndex;
    }

    /** Clears {@code faction}'s living hero when {@code handle} dies or is removed; keeps its used bit set. */
    public void onDeath(int faction, int handle) {
        if (faction < 0 || faction >= alive.length) {
            return;
        }
        if (alive[faction] == handle) {
            alive[faction] = Handle.NONE;
        }
    }

    /** Remaps the used bitset across a template swap by template id. */
    public void remap(TemplateSet previous, TemplateSet next) {
        List<UnitTemplate> oldHeroes = previous.heroes();
        for (int f = 0; f < used.length; f++) {
            long oldMask = used[f];
            if (oldMask == 0L) {
                continue;
            }
            long nextMask = 0L;
            for (int bit = 0; bit < oldHeroes.size(); bit++) {
                if ((oldMask & (1L << bit)) == 0) {
                    continue;
                }
                UnitTemplate replacement = next.byId(oldHeroes.get(bit).id());
                if (replacement != null && next.isHero(replacement.netIndex())) {
                    nextMask |= 1L << next.heroIndex(replacement.netIndex());
                }
            }
            used[f] = nextMask;
        }
    }

    /** Folds the roster into {@code h}; returns {@code h} untouched while {@link #empty()}. */
    public long mix(long h) {
        if (empty()) {
            return h;
        }
        h = Hasher.mix(h, 0x4845524F4553L);
        for (int f = 0; f < alive.length; f++) {
            if (alive[f] == Handle.NONE && used[f] == 0L) {
                continue;
            }
            h = Hasher.mix(h, f);
            h = Hasher.mix(h, alive[f]);
            h = Hasher.mix(h, used[f]);
        }
        return h;
    }

    /** Snapshot form: {@link Saved#EMPTY} while no hero was ever used or alive. */
    public Saved save(TemplateSet templates) {
        if (empty()) {
            return Saved.EMPTY;
        }
        List<UnitTemplate> heroes = templates.heroes();
        List<Row> rows = new ArrayList<>();
        for (int f = 0; f < alive.length; f++) {
            if (alive[f] == Handle.NONE && used[f] == 0L) {
                continue;
            }
            List<String> usedIds = new ArrayList<>();
            long mask = used[f];
            for (int bit = 0; bit < heroes.size(); bit++) {
                if ((mask & (1L << bit)) != 0) {
                    usedIds.add(heroes.get(bit).id().value());
                }
            }
            rows.add(new Row(f, alive[f], usedIds));
        }
        return new Saved(rows);
    }

    /**
     * Restores exact living handles and used-hero bitsets from {@code saved}; unknown or non-hero template ids in
     * {@code used} are dropped, matching {@link #remap}.
     */
    public void restore(Saved saved, TemplateSet templates, EntityStore entities, IdentityStore identity) {
        Arrays.fill(alive, Handle.NONE);
        Arrays.fill(used, 0L);
        boolean[] seen = new boolean[alive.length];
        for (Row row : saved.rows()) {
            int f = row.faction();
            if (f < 0 || f >= alive.length) {
                throw new IllegalArgumentException("hero roster faction " + f + " out of range");
            }
            if (seen[f]) {
                throw new IllegalArgumentException("hero roster duplicate row for faction " + f);
            }
            seen[f] = true;
            long mask = 0L;
            for (String id : row.used()) {
                UnitTemplate t = templates.byId(new TemplateId(id));
                if (t != null && templates.isHero(t.netIndex())) {
                    mask |= 1L << templates.heroIndex(t.netIndex());
                }
            }
            int handle = row.alive();
            if (handle != Handle.NONE) {
                if (!entities.isAlive(handle)) {
                    throw new IllegalArgumentException(
                            "hero roster: alive " + Handle.toString(handle) + " is no live unit");
                }
                int unitIndex = Handle.index(handle);
                if (identity.faction(unitIndex) != f) {
                    throw new IllegalArgumentException("hero roster: alive " + Handle.toString(handle)
                            + " belongs to faction " + identity.faction(unitIndex) + ", not " + f);
                }
                int templateIndex = identity.templateIndex(unitIndex);
                if (!templates.isHero(templateIndex)) {
                    throw new IllegalArgumentException(
                            "hero roster: alive " + Handle.toString(handle) + " is not a hero");
                }
                if ((mask & (1L << templates.heroIndex(templateIndex))) == 0L) {
                    throw new IllegalArgumentException(
                            "hero roster: alive " + Handle.toString(handle) + " is missing from used");
                }
            }
            alive[f] = handle;
            used[f] = mask;
        }
    }
}
