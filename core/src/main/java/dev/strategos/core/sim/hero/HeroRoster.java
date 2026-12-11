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
 * Per-faction hero state (CMB-14, M14 §2.5; MATCH-10): the handle of the faction's currently living hero (or {@link
 * Handle#NONE}), a bitset of hero templates used (trained or spawned at least once) in this match indexed by {@link
 * TemplateSet#heroIndex(int)}, and the optional regicide hero handle (saved and hashed only when set). Empty while no
 * faction has ever trained or spawned a hero, so matches without heroes save and hash bit-identically.
 */
public final class HeroRoster {
    /** One faction's living hero handle, used hero template ids, optional regicide handle, and pending regicide defeat. */
    @CoreApi
    public record Row(int faction, int alive, List<String> used, int regicide, boolean regicideLost) {
        public Row(int faction, int alive, List<String> used) {
            this(faction, alive, used, Handle.NONE, false);
        }

        public Row(int faction, int alive, List<String> used, int regicide) {
            this(faction, alive, used, regicide, false);
        }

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
    private final int[] regicide;
    private final boolean[] regicideLost;

    public HeroRoster(int factions) {
        this.alive = new int[factions];
        this.used = new long[factions];
        this.regicide = new int[factions];
        this.regicideLost = new boolean[factions];
    }

    /** The handle of faction {@code faction}'s living hero, or {@link Handle#NONE} when none is alive. */
    public int alive(int faction) {
        return faction >= 0 && faction < alive.length ? alive[faction] : Handle.NONE;
    }

    /** Whether faction {@code faction} currently has a living hero. */
    public boolean hasAlive(int faction) {
        return alive(faction) != Handle.NONE;
    }

    /** The handle of faction {@code faction}'s regicide hero, or {@link Handle#NONE} when unset. */
    public int regicide(int faction) {
        return faction >= 0 && faction < regicide.length ? regicide[faction] : Handle.NONE;
    }

    /** Whether faction {@code faction} currently has a regicide hero handle recorded. */
    public boolean hasRegicide(int faction) {
        return regicide(faction) != Handle.NONE;
    }

    /** Whether {@code handle} is any faction's regicide hero. */
    public boolean isRegicide(int handle) {
        if (handle == Handle.NONE) {
            return false;
        }
        for (int reg : regicide) {
            if (reg == handle) {
                return true;
            }
        }
        return false;
    }

    /** Marks {@code handle} as faction {@code faction}'s regicide hero if none is set yet. */
    public void markRegicide(int faction, int handle) {
        if (faction >= 0 && faction < regicide.length && handle != Handle.NONE && regicide[faction] == Handle.NONE) {
            regicide[faction] = handle;
        }
    }

    /** Clears faction {@code faction}'s regicide handle. */
    public void clearRegicide(int faction) {
        if (faction >= 0 && faction < regicide.length) {
            regicide[faction] = Handle.NONE;
        }
    }

    /** Whether faction {@code faction}'s regicide hero died and awaits FINAL defeat resolution. */
    public boolean regicideLost(int faction) {
        return faction >= 0 && faction < regicideLost.length && regicideLost[faction];
    }

    /** Clears faction {@code faction}'s pending regicide defeat flag. */
    public void clearRegicideLost(int faction) {
        if (faction >= 0 && faction < regicideLost.length) {
            regicideLost[faction] = false;
        }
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

    /** Whether no faction has a living hero, regicide hero, pending regicide defeat, or has ever used one. */
    public boolean empty() {
        for (int f = 0; f < alive.length; f++) {
            if (alive[f] != Handle.NONE || used[f] != 0L || regicide[f] != Handle.NONE || regicideLost[f]) {
                return false;
            }
        }
        return true;
    }

    /** Records a newly spawned hero for {@code faction} at {@code handle} with hero bit {@code heroIndex}. */
    public void onSpawn(int faction, int handle, int heroIndex) {
        onSpawn(faction, handle, heroIndex, false);
    }

    /**
     * Records a newly spawned hero for {@code faction} at {@code handle} with hero bit {@code heroIndex}, marking it
     * regicide if {@code regicide} is true and no regicide hero is recorded for {@code faction} yet.
     */
    public void onSpawn(int faction, int handle, int heroIndex, boolean regicide) {
        if (faction < 0 || faction >= alive.length || heroIndex < 0 || heroIndex >= Long.SIZE) {
            return;
        }
        alive[faction] = handle;
        used[faction] |= 1L << heroIndex;
        if (regicide && this.regicide[faction] == Handle.NONE && !this.regicideLost[faction]) {
            this.regicide[faction] = handle;
        }
    }

    /** Clears {@code faction}'s living and regicide handles without flagging a pending regicide defeat. */
    public void onDeath(int faction, int handle) {
        onDeath(faction, handle, false);
    }

    /**
     * Clears {@code faction}'s living hero when {@code handle} dies or is removed, keeps its used bit set, always clears
     * {@code regicide[faction]} so no dead handle is ever retained, and records a pending regicide defeat when
     * {@code regicideActive} is true.
     */
    public void onDeath(int faction, int handle, boolean regicideActive) {
        if (faction < 0 || faction >= alive.length) {
            return;
        }
        if (alive[faction] == handle) {
            alive[faction] = Handle.NONE;
        }
        if (regicide[faction] == handle) {
            regicide[faction] = Handle.NONE;
            if (regicideActive) {
                regicideLost[faction] = true;
            }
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
            if (alive[f] == Handle.NONE && used[f] == 0L && regicide[f] == Handle.NONE && !regicideLost[f]) {
                continue;
            }
            h = Hasher.mix(h, f);
            h = Hasher.mix(h, alive[f]);
            h = Hasher.mix(h, used[f]);
            if (regicide[f] != Handle.NONE) {
                h = Hasher.mix(h, 0x52454749L);
                h = Hasher.mix(h, regicide[f]);
            }
            if (regicideLost[f]) {
                h = Hasher.mix(h, 0x5245474C4F5354L);
            }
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
            if (alive[f] == Handle.NONE && used[f] == 0L && regicide[f] == Handle.NONE && !regicideLost[f]) {
                continue;
            }
            List<String> usedIds = new ArrayList<>();
            long mask = used[f];
            for (int bit = 0; bit < heroes.size(); bit++) {
                if ((mask & (1L << bit)) != 0) {
                    usedIds.add(heroes.get(bit).id().value());
                }
            }
            rows.add(new Row(f, alive[f], usedIds, regicide[f], regicideLost[f]));
        }
        return new Saved(rows);
    }

    /**
     * Restores exact living handles, regicide handles, pending regicide defeats, and used-hero bitsets from
     * {@code saved}; unknown or non-hero template ids in {@code used} are dropped, matching {@link #remap}.
     */
    public void restore(Saved saved, TemplateSet templates, EntityStore entities, IdentityStore identity) {
        Arrays.fill(alive, Handle.NONE);
        Arrays.fill(used, 0L);
        Arrays.fill(regicide, Handle.NONE);
        Arrays.fill(regicideLost, false);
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
                validateHeroHandle(handle, f, mask, templates, entities, identity, "alive");
            }
            int regHandle = row.regicide();
            if (regHandle != Handle.NONE) {
                validateHeroHandle(regHandle, f, mask, templates, entities, identity, "regicide");
            }
            alive[f] = handle;
            used[f] = mask;
            regicide[f] = regHandle;
            regicideLost[f] = row.regicideLost();
        }
    }

    private static void validateHeroHandle(
            int handle,
            int faction,
            long usedMask,
            TemplateSet templates,
            EntityStore entities,
            IdentityStore identity,
            String role) {
        if (!entities.isAlive(handle)) {
            throw new IllegalArgumentException(
                    "hero roster: " + role + " " + Handle.toString(handle) + " is no live unit");
        }
        int unitIndex = Handle.index(handle);
        if (identity.faction(unitIndex) != faction) {
            throw new IllegalArgumentException("hero roster: " + role + " " + Handle.toString(handle)
                    + " belongs to faction " + identity.faction(unitIndex) + ", not " + faction);
        }
        int templateIndex = identity.templateIndex(unitIndex);
        if (!templates.isHero(templateIndex)) {
            throw new IllegalArgumentException(
                    "hero roster: " + role + " " + Handle.toString(handle) + " is not a hero");
        }
        if ((usedMask & (1L << templates.heroIndex(templateIndex))) == 0L) {
            throw new IllegalArgumentException(
                    "hero roster: " + role + " " + Handle.toString(handle) + " is missing from used");
        }
    }
}
