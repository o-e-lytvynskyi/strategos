package dev.strategos.mod.server.fog;

import dev.strategos.core.sim.MatchCore;
import dev.strategos.mod.server.commander.CommanderGuard;
import dev.strategos.mod.server.match.MatchRegistry;
import dev.strategos.mod.server.match.MatchRuntime;
import it.unimi.dsi.fastutil.ints.IntRBTreeSet;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import net.minecraft.network.Connection;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import org.jspecify.annotations.Nullable;

/** Repairs individual vanilla tracker pairs when effective fog, recipient view or a sent chunk changes. */
public final class TrackerRefresher {
    static final int EVERY = 5;
    static final int OFFSET = 1;

    private final int[] noHandles = new int[0];
    private final MinecraftServer server;
    private final Supplier<MatchRegistry> matches;
    private final InterestSets interest;
    private final boolean moveFallback;
    private final Map<UUID, View> priorViews = new HashMap<>();
    private final Map<UUID, SentChunks> sentChunks = new HashMap<>();
    private final Map<ProjectionKey, Projection> projections = new HashMap<>();
    private Set<UUID> priorGuarded = Set.of();
    private long nanos;
    private long targetedPairs;

    private record ProjectionKey(MatchRuntime match, int faction) {}

    private static final class Projection {
        private final int version;
        private final int[] live;
        private final int[] visible;

        private Projection(int version, int[] live, int[] visible) {
            this.version = version;
            this.live = live;
            this.visible = visible;
        }

        int version() {
            return version;
        }

        int[] live() {
            return live;
        }

        int[] visible() {
            return visible;
        }
    }

    private record Context(
            ServerPlayer player,
            Connection connection,
            ServerLevel level,
            @Nullable MatchRuntime match,
            long generation,
            int primary,
            boolean observer) {
        boolean sameAs(Context other) {
            return samePlayer(player, other.player)
                    && sameConnection(connection, other.connection)
                    && sameLevel(level, other.level)
                    && sameMatch(match, other.match)
                    && generation == other.generation
                    && primary == other.primary
                    && observer == other.observer;
        }
    }

    private static final class View {
        private final Context context;
        private final int[] visible;
        private final Set<UUID> deniedPlayers;

        private View(Context context, int[] visible, Set<UUID> deniedPlayers) {
            this.context = context;
            this.visible = visible;
            this.deniedPlayers = deniedPlayers;
        }

        Context context() {
            return context;
        }

        int[] visible() {
            return visible;
        }

        Set<UUID> deniedPlayers() {
            return deniedPlayers;
        }
    }

    private record SentChunks(ServerPlayer player, Connection connection, ServerLevel level, Set<Long> chunks) {}

    public TrackerRefresher(MinecraftServer server, Supplier<MatchRegistry> matches, InterestSets interest) {
        this(server, matches, interest, Boolean.getBoolean("strategos.fog.useMoveFallback"));
    }

    TrackerRefresher(
            MinecraftServer server, Supplier<MatchRegistry> matches, InterestSets interest, boolean moveFallback) {
        this.server = server;
        this.matches = matches;
        this.interest = interest;
        this.moveFallback = moveFallback;
    }

    static boolean due(int tick) {
        return tick % EVERY == OFFSET;
    }

    /** Called by the chunk-send event; defer until the entire vanilla batch has been sent. */
    public void chunkSent(ServerPlayer player, ServerLevel level, ChunkPos position) {
        MatchRegistry registry = matches.get();
        UUID viewer = player.getUUID();
        if ((registry.all().isEmpty() && priorViews.isEmpty())
                || (registry.seatOf(viewer) == null && !priorViews.containsKey(viewer))) {
            return;
        }
        Connection connection = player.connection.getConnection();
        SentChunks before = sentChunks.get(viewer);
        if (before == null
                || !samePlayer(before.player(), player)
                || !sameLevel(before.level(), level)
                || !sameConnection(before.connection(), connection)) {
            before = new SentChunks(player, connection, level, new HashSet<>());
            sentChunks.put(viewer, before);
        }
        before.chunks().add(position.toLong());
    }

    /** The time the refreshes have taken since the server began, for the perf soaks. */
    public long nanos() {
        return nanos;
    }

    /** Number of actual calls to vanilla's pair updater. */
    public long targetedPairs() {
        return targetedPairs;
    }

    /** Number of players currently holding Strategos tracking view state, for diagnostics and tests. */
    public int trackedViews() {
        return priorViews.size();
    }

    /** Number of players with deferred chunk-send repairs queued for the next tick, for diagnostics and tests. */
    public int pendingChunks() {
        return sentChunks.size();
    }

    public void tick() {
        boolean periodic = due(server.getTickCount());
        if (!periodic && sentChunks.isEmpty()) return;
        long start = System.nanoTime();
        try {
            refresh(periodic);
        } finally {
            nanos += System.nanoTime() - start;
        }
    }

    private void refresh(boolean periodic) {
        MatchRegistry registry = matches.get();
        if (registry.all().isEmpty() && priorViews.isEmpty() && sentChunks.isEmpty()) {
            priorGuarded = Set.of();
            projections.clear();
            return;
        }
        Map<MatchRuntime, int[]> handles = new HashMap<>();
        List<ServerPlayer> players = server.getPlayerList().getPlayers().stream()
                .filter(player -> !player.hasDisconnected())
                .sorted(Comparator.comparing(ServerPlayer::getUUID))
                .toList();
        Set<UUID> currentGuarded = new HashSet<>();
        for (ServerPlayer player : players) {
            if (registry.seatOf(player.getUUID()) != null) currentGuarded.add(player.getUUID());
        }
        Set<UUID> subjects = new HashSet<>(priorGuarded);
        subjects.addAll(currentGuarded);
        // Chunk-only work can visit only a subset of viewers. Retain removals until every view is refreshed.
        priorGuarded = Set.copyOf(subjects);
        if (subjects.isEmpty() && registry.all().isEmpty()) {
            priorViews.clear();
            sentChunks.clear();
            projections.clear();
            return;
        }
        List<ServerPlayer> guarded = players.stream()
                .filter(player -> subjects.contains(player.getUUID()))
                .toList();
        Set<UUID> online = new HashSet<>();
        projections.keySet().removeIf(key -> !sameMatch(registry.get(key.match().id()), key.match()));

        RuntimeException failure = null;
        for (ServerPlayer player : players) {
            UUID viewer = player.getUUID();
            online.add(viewer);
            if (!periodic && !sentChunks.containsKey(viewer)) continue;
            failure = repair(sentChunks, viewer, failure, () -> {
                Context context = context(registry, player);
                View before = priorViews.get(viewer);
                Set<UUID> denied = Set.of();
                for (ServerPlayer subject : guarded) {
                    if (!samePlayer(subject, player)
                            && sameLevel(subject.serverLevel(), context.level())
                            && !CommanderGuard.allowsBody(subject, player)) {
                        if (denied.isEmpty()) denied = new HashSet<>();
                        denied.add(subject.getUUID());
                    }
                }
                if (context.match() == null && before == null && denied.isEmpty()) {
                    return;
                }
                int[] visible = visibleHandles(context, handles);
                View now = new View(context, visible, denied);
                var pairs = new IntRBTreeSet();
                Set<Long> arrivals = arrivals(context);
                planUnits(before, now, arrivals, pairs);
                planPlayers(guarded, before, now, arrivals, pairs);
                applyAndCommit(
                        priorViews,
                        viewer,
                        context.match() == null && denied.isEmpty() ? null : now,
                        !pairs.isEmpty(),
                        () -> context.sameAs(context(registry, player))
                                && samePlayer(server.getPlayerList().getPlayer(viewer), player),
                        () -> updatePairs(context, pairs));
            });
        }
        priorViews.keySet().retainAll(online);
        sentChunks.keySet().retainAll(online);
        if (failure != null) throw failure;
        if (periodic) priorGuarded = Set.copyOf(currentGuarded);
    }

    /** Retire a viewer's chunk repair only after its pairing updates completed. Report once after the pass. */
    static @Nullable RuntimeException repair(
            Map<UUID, ?> pending, UUID viewer, @Nullable RuntimeException first, Runnable action) {
        try {
            action.run();
            pending.remove(viewer);
        } catch (RuntimeException failure) {
            if (first == null) return failure;
        }
        return first;
    }

    /** A stale plan or a failed vanilla update must leave the last applied view as the next diff's base. */
    static <V> void applyAndCommit(
            Map<UUID, V> views,
            UUID viewer,
            @Nullable V next,
            boolean hasPairs,
            BooleanSupplier current,
            Runnable apply) {
        if (hasPairs) {
            if (!current.getAsBoolean()) return;
            apply.run();
        }
        if (next == null) {
            views.remove(viewer);
        } else {
            views.put(viewer, next);
        }
    }

    private void updatePairs(Context context, IntRBTreeSet pairs) {
        ServerPlayer player = context.player();
        if (moveFallback) {
            context.level().getChunkSource().move(player);
        } else {
            var tracked = context.level().getChunkSource().chunkMap.entityMap;
            pairs.forEach((int id) -> {
                var entry = tracked.get(id);
                if (entry != null) {
                    targetedPairs++;
                    entry.updatePlayer(player);
                }
            });
        }
    }

    private Context context(MatchRegistry registry, ServerPlayer player) {
        MatchRegistry.Seat seat = registry.seatOf(player.getUUID());
        MatchRuntime match = seat == null ? null : seat.match();
        return new Context(
                player,
                player.connection.getConnection(),
                player.serverLevel(),
                match,
                match == null ? 0 : match.roster().generationOf(player.getUUID()),
                seat == null
                        ? -1
                        : seat.viewingFaction().map(faction -> faction.value()).orElse(-1),
                seat != null && seat.omniscient());
    }

    private int[] visibleHandles(Context context, Map<MatchRuntime, int[]> handles) {
        MatchRuntime match = context.match();
        if (match == null
                || !match.space().level().equals(context.level().dimension())
                || context.generation() == 0
                || !match.roster().isConnected(context.player().getUUID())) return noHandles;
        MatchCore core = match.core();
        if (core == null || (!context.observer() && context.primary() < 0)) return noHandles;
        int[] live = handles.computeIfAbsent(match, ignored -> core.queries().unitHandles());
        int primary = context.primary();
        if (context.observer() || core.queries().config().rules().play().revealMap()) return live;
        var vision = core.vision();
        if (vision == null || primary >= core.queries().config().factions()) return noHandles;
        var index = vision.visibility(primary);
        var key = new ProjectionKey(match, primary);
        Projection old = projections.get(key);
        if (old != null && old.version() == index.version() && Arrays.equals(old.live(), live)) return old.visible();
        int[] visible = Arrays.stream(live).filter(index::isVisible).toArray();
        projections.put(key, new Projection(index.version(), live, visible));
        return visible;
    }

    private Set<Long> arrivals(Context context) {
        SentChunks sent = sentChunks.get(context.player().getUUID());
        if (sent == null
                || !samePlayer(sent.player(), context.player())
                || !sameLevel(sent.level(), context.level())
                || !sameConnection(sent.connection(), context.connection())) return Set.of();
        return sent.chunks();
    }

    private void planUnits(@Nullable View before, View now, Set<Long> sent, IntRBTreeSet pairs) {
        MatchRuntime current = now.context().match();
        MatchRuntime previous = before == null ? null : before.context().match();
        if (sameMatch(previous, current)) {
            boolean full = before == null || !before.context().sameAs(now.context());
            int[] oldHandles = before == null ? noHandles : before.visible();
            addUnits(
                    current,
                    now.context().level(),
                    TrackingPairs.changed(oldHandles, now.visible(), full),
                    Set.of(),
                    pairs);
            if (full) addExistingPairs(current, now, pairs);
        } else {
            if (before != null) addExistingPairs(previous, now, pairs);
            addUnits(current, now.context().level(), now.visible(), Set.of(), pairs);
            addExistingPairs(current, now, pairs);
        }
        // One current-match scan per viewer with arrivals, regardless of the number of chunks in the batch.
        // The fog soak measures this against repeated camera jumps and initial chunk arrivals.
        if (!sent.isEmpty()) addUnits(current, now.context().level(), now.visible(), sent, pairs);
    }

    private void addExistingPairs(@Nullable MatchRuntime match, View now, IntRBTreeSet pairs) {
        if (match == null) return;
        int[] paired = interest
                .handles(now.context().player().getUUID(), match.id().value())
                .stream()
                .mapToInt(Integer::intValue)
                .toArray();
        addUnits(match, now.context().level(), paired, Set.of(), pairs);
    }

    private static void addUnits(
            @Nullable MatchRuntime match, ServerLevel level, int[] handles, Set<Long> chunks, IntRBTreeSet pairs) {
        if (match == null || !match.space().level().equals(level.dimension())) return;
        for (int handle : handles) {
            var body = match.bodies().get(handle);
            if (body != null
                    && sameLevel(body.level(), level)
                    && (chunks.isEmpty() || chunks.contains(body.chunkPosition().toLong()))) pairs.add(body.getId());
        }
    }

    private static void planPlayers(
            List<ServerPlayer> players, @Nullable View before, View now, Set<Long> chunks, IntRBTreeSet pairs) {
        Context context = now.context();
        boolean full = before == null || !before.context().sameAs(context);
        Set<UUID> oldDenied = before == null ? Set.of() : before.deniedPlayers();
        for (ServerPlayer subject : players) {
            if (samePlayer(subject, context.player()) || !sameLevel(subject.serverLevel(), context.level())) continue;
            UUID id = subject.getUUID();
            if (full
                    || oldDenied.contains(id) != now.deniedPlayers().contains(id)
                    || chunks.contains(subject.chunkPosition().toLong())) pairs.add(subject.getId());
        }
    }

    @SuppressWarnings("ReferenceEquality") // exact live Connection identity, matching RecipientContext
    private static boolean sameConnection(@Nullable Connection first, @Nullable Connection second) {
        return first == second;
    }

    @SuppressWarnings("ReferenceEquality") // exact live Level identity
    private static boolean sameLevel(@Nullable Level first, @Nullable Level second) {
        return first == second;
    }

    @SuppressWarnings("ReferenceEquality") // exact live MatchRuntime identity
    private static boolean sameMatch(@Nullable MatchRuntime first, @Nullable MatchRuntime second) {
        return first == second;
    }

    @SuppressWarnings("ReferenceEquality") // exact live ServerPlayer identity, not Entity#equals id equality
    private static boolean samePlayer(@Nullable ServerPlayer first, @Nullable ServerPlayer second) {
        return first == second;
    }
}
