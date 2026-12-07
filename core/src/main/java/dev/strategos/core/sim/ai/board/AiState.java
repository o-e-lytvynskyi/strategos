package dev.strategos.core.sim.ai.board;

import dev.strategos.core.shared.Hasher;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.ToIntFunction;
import org.jspecify.annotations.Nullable;

/**
 * What the planner keeps between thinks (M11 AI-10, ADR-0033): bases, attack plans, defence armies, the treasury's
 * requests and long searches' cursors, each a bounded list of immutable records. The caps are the planner's contract:
 * adding beyond one throws, so a manager checks the room first. Bases, plans and armies stay in ascending id order,
 * cursors in ascending kind, requests in the order they were queued; a save keeps that order and a restore requires it,
 * so a restored player hashes as the live one. Saved beside {@code AiMemory} and hashed only when non-empty.
 */
public final class AiState {
    public static final int MAX_BASES = 8;
    public static final int MAX_PLANS = 2;
    public static final int MAX_ARMIES = 4;
    public static final int MAX_REQUESTS = 32;
    public static final int MAX_JOBS = 8;

    /** The most workers whose owner is kept: one a unit of the population cap; a worker past it is nearest-owned. */
    public static final int MAX_WORKERS = 256;

    /** The six lists as saved. */
    public record Saved(
            List<BaseRecord> bases,
            List<PlanRecord> plans,
            List<ArmyRecord> armies,
            List<RequestRecord> requests,
            List<JobCursor> jobs,
            List<WorkerRecord> workers) {
        public static final Saved EMPTY = new Saved(List.of(), List.of(), List.of(), List.of(), List.of());

        public Saved {
            bases = List.copyOf(bases);
            plans = List.copyOf(plans);
            armies = List.copyOf(armies);
            requests = List.copyOf(requests);
            jobs = List.copyOf(jobs);
            workers = List.copyOf(workers);
        }

        /** The lists before worker ownership: no worker has an owner. */
        public Saved(
                List<BaseRecord> bases,
                List<PlanRecord> plans,
                List<ArmyRecord> armies,
                List<RequestRecord> requests,
                List<JobCursor> jobs) {
            this(bases, plans, armies, requests, jobs, List.of());
        }

        /** What is wrong with these lists (a cap broken, an id out of order or repeated), or null when nothing. */
        public @Nullable String problem() {
            String p = check("bases", bases, MAX_BASES, BaseRecord::id, true);
            p = p != null ? p : check("plans", plans, MAX_PLANS, PlanRecord::id, true);
            p = p != null ? p : check("armies", armies, MAX_ARMIES, ArmyRecord::id, true);
            p = p != null ? p : check("requests", requests, MAX_REQUESTS, RequestRecord::requester, false);
            p = p != null ? p : check("jobs", jobs, MAX_JOBS, JobCursor::kind, true);
            return p != null ? p : check("workers", workers, MAX_WORKERS, WorkerRecord::unit, true);
        }

        private static <T> @Nullable String check(
                String name, List<T> list, int cap, ToIntFunction<T> key, boolean ascending) {
            if (list.size() > cap) {
                return "the planner's " + name + " are capped at " + cap + ", not " + list.size();
            }
            for (int k = 1; ascending && k < list.size(); k++) {
                if (key.applyAsInt(list.get(k - 1)) >= key.applyAsInt(list.get(k))) {
                    return "the planner's " + name + " are not in ascending id order";
                }
            }
            return null;
        }
    }

    /** A bounded list kept in key order ({@code ordered}) or in the order added. */
    private static final class Table<T> {
        private final String name;
        private final int cap;
        private final @Nullable ToIntFunction<T> key;
        private final List<T> rows = new ArrayList<>();

        Table(String name, int cap, @Nullable ToIntFunction<T> key) {
            this.name = name;
            this.cap = cap;
            this.key = key;
        }

        private int find(int k) {
            ToIntFunction<T> f = key;
            for (int i = 0; f != null && i < rows.size(); i++) {
                if (f.applyAsInt(rows.get(i)) == k) {
                    return i;
                }
            }
            return -1;
        }

        /** Adds {@code r}, or replaces the row of its key. */
        void put(T r) {
            ToIntFunction<T> f = key;
            if (f == null) {
                throw new UnsupportedOperationException(name + " are an ordered queue");
            }
            int at = find(f.applyAsInt(r));
            if (at >= 0) {
                rows.set(at, r);
                return;
            }
            append(r);
            rows.sort((a, b) -> Integer.compare(f.applyAsInt(a), f.applyAsInt(b)));
        }

        void append(T r) {
            if (rows.size() >= cap) {
                throw new IllegalStateException("the planner's " + name + " are full at " + cap);
            }
            rows.add(r);
        }

        boolean remove(int k) {
            int at = find(k);
            if (at < 0) {
                return false;
            }
            rows.remove(at);
            return true;
        }

        void load(List<T> saved) {
            rows.clear();
            rows.addAll(saved);
        }
    }

    private final Table<BaseRecord> bases = new Table<>("bases", MAX_BASES, BaseRecord::id);
    private final Table<PlanRecord> plans = new Table<>("plans", MAX_PLANS, PlanRecord::id);
    private final Table<ArmyRecord> armies = new Table<>("armies", MAX_ARMIES, ArmyRecord::id);
    private final Table<RequestRecord> requests = new Table<>("requests", MAX_REQUESTS, null);
    private final Table<JobCursor> jobs = new Table<>("job cursors", MAX_JOBS, JobCursor::kind);
    private final Table<WorkerRecord> workers = new Table<>("workers", MAX_WORKERS, WorkerRecord::unit);

    public List<BaseRecord> bases() {
        return Collections.unmodifiableList(bases.rows);
    }

    public List<PlanRecord> plans() {
        return Collections.unmodifiableList(plans.rows);
    }

    public List<ArmyRecord> armies() {
        return Collections.unmodifiableList(armies.rows);
    }

    /** The requests, oldest first. */
    public List<RequestRecord> requests() {
        return Collections.unmodifiableList(requests.rows);
    }

    public List<JobCursor> jobs() {
        return Collections.unmodifiableList(jobs.rows);
    }

    /** Who owns which worker, by unit handle ascending: empty while the faction holds one base. */
    public List<WorkerRecord> workers() {
        return Collections.unmodifiableList(workers.rows);
    }

    /** Sets a worker's owner; throws {@link IllegalStateException} past {@value #MAX_WORKERS} workers. */
    public void putWorker(WorkerRecord r) {
        workers.put(r);
    }

    public boolean removeWorker(int unit) {
        return workers.remove(unit);
    }

    /** Forgets every worker's owner. */
    public void clearWorkers() {
        workers.rows.clear();
    }

    /** Adds the base or replaces the one of its id; throws {@link IllegalStateException} past {@value #MAX_BASES}. */
    public void putBase(BaseRecord r) {
        bases.put(r);
    }

    public boolean removeBase(int id) {
        return bases.remove(id);
    }

    /** Adds the plan or replaces the one of its id; throws {@link IllegalStateException} past {@value #MAX_PLANS}. */
    public void putPlan(PlanRecord r) {
        plans.put(r);
    }

    public boolean removePlan(int id) {
        return plans.remove(id);
    }

    /** Adds the army or replaces the one of its id; throws {@link IllegalStateException} past {@value #MAX_ARMIES}. */
    public void putArmy(ArmyRecord r) {
        armies.put(r);
    }

    public boolean removeArmy(int id) {
        return armies.remove(id);
    }

    /** Queues a request; throws {@link IllegalStateException} past {@value #MAX_REQUESTS}. */
    public void addRequest(RequestRecord r) {
        requests.append(r);
    }

    /** Replaces the request at {@code index}, keeping its place in the queue. */
    public void setRequest(int index, RequestRecord r) {
        requests.rows.set(index, r);
    }

    public void removeRequest(int index) {
        requests.rows.remove(index);
    }

    /** Adds the cursor or replaces the one of its kind; throws {@link IllegalStateException} past {@value #MAX_JOBS}. */
    public void putJob(JobCursor r) {
        jobs.put(r);
    }

    public boolean removeJob(int kind) {
        return jobs.remove(kind);
    }

    /** Whether every list is empty: then nothing is saved and nothing is hashed. */
    public boolean isEmpty() {
        return bases.rows.isEmpty()
                && plans.rows.isEmpty()
                && armies.rows.isEmpty()
                && requests.rows.isEmpty()
                && jobs.rows.isEmpty()
                && workers.rows.isEmpty();
    }

    public Saved save() {
        return new Saved(bases.rows, plans.rows, armies.rows, requests.rows, jobs.rows, workers.rows);
    }

    /** Replaces everything with {@code saved}; throws {@link IllegalArgumentException} if its lists break a cap or the order. */
    public void restore(Saved saved) {
        String problem = saved.problem();
        if (problem != null) {
            throw new IllegalArgumentException(problem);
        }
        bases.load(saved.bases());
        plans.load(saved.plans());
        armies.load(saved.armies());
        requests.load(saved.requests());
        jobs.load(saved.jobs());
        workers.load(saved.workers());
    }

    /** Folds every field of every record, list by list in order, into {@code h}. */
    public long mix(long h) {
        h = Hasher.mix(h, bases.rows.size());
        for (BaseRecord r : bases.rows) {
            h = r.mix(h);
        }
        h = Hasher.mix(h, plans.rows.size());
        for (PlanRecord r : plans.rows) {
            h = r.mix(h);
        }
        h = Hasher.mix(h, armies.rows.size());
        for (ArmyRecord r : armies.rows) {
            h = r.mix(h);
        }
        h = Hasher.mix(h, requests.rows.size());
        for (RequestRecord r : requests.rows) {
            h = r.mix(h);
        }
        h = Hasher.mix(h, jobs.rows.size());
        for (JobCursor r : jobs.rows) {
            h = r.mix(h);
        }
        if (!workers.rows.isEmpty()) { // folded only when there are owners: a single base hashes as it always did
            h = Hasher.mix(h, workers.rows.size());
            for (WorkerRecord r : workers.rows) {
                h = r.mix(h);
            }
        }
        return h;
    }
}
