package dev.strategos.core.sim.victory;

import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.shared.Hasher;
import dev.strategos.core.sim.build.BuildingStore;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * Active victory countdowns (MATCH-10, M14 §2.6): at most one active countdown per {@code (condition, holder)} pair,
 * storing the condition code, holder faction, completion tick and optional anchor handle (e.g. the wonder building).
 * Empty while no countdown runs, so matches without active countdowns save and hash bit-identically.
 */
public final class VictoryState {
    private static final Comparator<Countdown> ORDER =
            Comparator.comparingInt(Countdown::condition).thenComparingInt(Countdown::holder);

    /** One active countdown: condition code, holder faction, tick at which it wins, and optional entity/building handle. */
    @CoreApi
    public record Countdown(int condition, int holder, long endTick, int target) {
        public Countdown {
            if (condition < 0 || condition > 255) {
                throw new IllegalArgumentException("countdown condition " + condition + " out of range");
            }
            if (holder < 0) {
                throw new IllegalArgumentException("countdown holder " + holder + " out of range");
            }
            if (endTick < 0) {
                throw new IllegalArgumentException("countdown endTick " + endTick + " out of range");
            }
        }
    }

    /** Snapshot row for one active countdown; {@code target} is {@link Handle#NONE} when unused. */
    @CoreApi
    public record Row(int condition, int holder, long endTick, int target) {}

    /** Saved countdown list; empty when no countdown is active. */
    @CoreApi
    public record Saved(List<Row> rows) {
        public static final Saved EMPTY = new Saved(List.of());

        public Saved {
            rows = List.copyOf(rows);
        }
    }

    private final List<Countdown> countdowns = new ArrayList<>();
    // Transient per-tick scan cache (not saved or hashed): avoids scanning buildings when nothing changed.
    private long scannedBuildingChanges = -1L;
    private int scannedVictoryMask = -1;
    private @Nullable TemplateSet scannedTemplates;

    public boolean empty() {
        return countdowns.isEmpty();
    }

    /** Number of active countdowns, for allocation-free iteration. */
    public int count() {
        return countdowns.size();
    }

    /** Active countdown at {@code index} in deterministic {@code (condition, holder)} order. */
    public Countdown at(int index) {
        return countdowns.get(index);
    }

    /** Cancels the countdown at {@code index}, preserving deterministic order. */
    public void cancelAt(int index) {
        countdowns.remove(index);
    }

    /** Whether the wonder-start building scan needs to run for this building state, victory mask, and content set. */
    public boolean needsWonderScan(long buildingChanges, int victoryMask, TemplateSet templates) {
        return scannedBuildingChanges != buildingChanges
                || scannedVictoryMask != victoryMask
                || scannedTemplates != templates;
    }

    /** Records that the wonder-start building scan completed for {@code (buildingChanges, victoryMask, templates)}. */
    public void markWonderScanned(long buildingChanges, int victoryMask, TemplateSet templates) {
        scannedBuildingChanges = buildingChanges;
        scannedVictoryMask = victoryMask;
        scannedTemplates = templates;
    }

    /** Active countdowns in deterministic {@code (condition, holder)} order. */
    public List<Countdown> countdowns() {
        return List.copyOf(countdowns);
    }

    public @Nullable Countdown get(int condition, int holder) {
        for (Countdown c : countdowns) {
            if (c.condition() == condition && c.holder() == holder) {
                return c;
            }
        }
        return null;
    }

    public boolean has(int condition, int holder) {
        return get(condition, holder) != null;
    }

    /** Starts or replaces the countdown for {@code (condition, holder)} with no target handle. */
    public void start(int condition, int holder, long endTick) {
        start(condition, holder, endTick, Handle.NONE);
    }

    /** Starts or replaces the countdown for {@code (condition, holder)} bound to {@code target}. */
    public void start(int condition, int holder, long endTick, int target) {
        cancel(condition, holder);
        countdowns.add(new Countdown(condition, holder, endTick, target));
        countdowns.sort(ORDER);
        scannedBuildingChanges = -1L;
        scannedVictoryMask = -1;
        scannedTemplates = null;
    }

    /** Cancels any active countdown for {@code (condition, holder)}; returns whether one existed. */
    public boolean cancel(int condition, int holder) {
        for (int i = 0; i < countdowns.size(); i++) {
            Countdown c = countdowns.get(i);
            if (c.condition() == condition && c.holder() == holder) {
                countdowns.remove(i);
                return true;
            }
        }
        return false;
    }

    /** Folds active countdowns into {@code h}; returns {@code h} untouched while {@link #empty()}. */
    public long mix(long h) {
        if (countdowns.isEmpty()) {
            return h;
        }
        h = Hasher.mix(h, 0x564943545354L);
        h = Hasher.mix(h, countdowns.size());
        for (Countdown c : countdowns) {
            h = Hasher.mix(h, c.condition());
            h = Hasher.mix(h, c.holder());
            h = Hasher.mix(h, c.endTick());
            if (c.target() != Handle.NONE) {
                h = Hasher.mix(h, c.target());
            }
        }
        return h;
    }

    /** Snapshot form: {@link Saved#EMPTY} while no countdown is active. */
    public Saved save() {
        if (countdowns.isEmpty()) {
            return Saved.EMPTY;
        }
        List<Row> rows = new ArrayList<>(countdowns.size());
        for (Countdown c : countdowns) {
            rows.add(new Row(c.condition(), c.holder(), c.endTick(), c.target()));
        }
        return new Saved(rows);
    }

    /** Restores active countdowns, validating holder range, duplicate keys and live target buildings. */
    public void restore(Saved saved, int factions, BuildingStore buildings) {
        countdowns.clear();
        for (Row row : saved.rows()) {
            if (row.holder() < 0 || row.holder() >= factions) {
                throw new IllegalArgumentException(
                        "victory countdown holder " + row.holder() + " out of range for " + factions + " factions");
            }
            if (has(row.condition(), row.holder())) {
                throw new IllegalArgumentException(
                        "duplicate victory countdown for condition " + row.condition() + " holder " + row.holder());
            }
            if (row.target() != Handle.NONE
                    && (!buildings.alive(row.target()) || buildings.faction(row.target()) != row.holder())) {
                throw new IllegalArgumentException("victory countdown target " + Handle.toString(row.target())
                        + " is not a live building of faction " + row.holder());
            }
            countdowns.add(new Countdown(row.condition(), row.holder(), row.endTick(), row.target()));
        }
        countdowns.sort(ORDER);
        scannedBuildingChanges = -1L;
        scannedVictoryMask = -1;
        scannedTemplates = null;
    }
}
