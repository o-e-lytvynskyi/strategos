package dev.strategos.mod.server.fog;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.sim.MatchLifecycle;
import dev.strategos.core.sim.vision.VisionGrid;
import dev.strategos.core.sim.vision.VisionSystem;
import dev.strategos.mod.StrategosServer;
import dev.strategos.mod.mixin.SectionBlocksUpdateAccessor;
import dev.strategos.mod.server.match.MatchRegistry;
import dev.strategos.mod.server.match.MatchRuntime;
import dev.strategos.mod.server.match.MatchSpace;
import dev.strategos.mod.server.net.NetGateway;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Queue;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiFunction;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.LongPredicate;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundBundlePacket;
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket;
import net.minecraft.network.protocol.game.ClientboundLightUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundSectionBlocksUpdatePacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.neoforged.neoforge.network.payload.AuxiliaryLightDataPayload;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Viewer projections of vanilla arena terrain. Per-match, server-thread confined. */
public final class FogTerrainService {
    private static final Logger LOGGER = LoggerFactory.getLogger(FogTerrainService.class);
    private static final int RESEND_CHUNKS_PER_TICK = 8;
    private static final long OFF_THREAD_WARNING_INTERVAL = TimeUnit.MINUTES.toNanos(1);

    private final MatchSpace space;
    private final Map<UUID, ChunkResend> resends = new HashMap<>();
    private final LongOpenHashSet[] dirty;
    private final @Nullable VisionGrid[] lastCheckedSight;
    private final long[] lastCheckedVersion;
    private @Nullable FogTerrainBaseline baseline;

    public FogTerrainService(MatchSpace space, int factions, @Nullable FogTerrainBaseline baseline) {
        this.space = space;
        this.baseline = baseline;
        this.dirty = new LongOpenHashSet[factions + 1]; // last index is a seated client without a valid perspective
        for (int i = 0; i < dirty.length; i++) {
            dirty[i] = new LongOpenHashSet();
        }
        lastCheckedSight = new VisionGrid[factions];
        lastCheckedVersion = new long[factions];
    }

    public void baseline(FogTerrainBaseline value) {
        if (baseline != null) throw new IllegalStateException("fog terrain baseline was already captured");
        baseline = value;
    }

    /**
     * Continue the wrapped send on the same connection, preserving other wrappers and the listener's flush decision
     * without re-entering the outbound hook.
     */
    @SuppressWarnings("ReferenceEquality") // The pass-through marker is distinct from an empty filtered list.
    public static void send(
            Object listenerImpl,
            Connection connection,
            Packet<?> packet,
            @Nullable PacketSendListener listener,
            boolean flush,
            Operation<Void> send) {
        if (!(listenerImpl instanceof ServerGamePacketListenerImpl game)
                || (!terrainPacket(packet) && !(packet instanceof ClientboundBundlePacket))) {
            NetGateway.sendTransportPacket(connection, packet, listener, flush, send);
            return;
        }
        var server = StrategosServer.getOrNull();
        if (server == null) {
            NetGateway.sendTransportPacket(connection, packet, listener, flush, send);
            return;
        }
        boolean onServerThread = server.server().isSameThread();
        var filter = server.fogPacketFilter();
        List<? extends Packet<?>> replacements = filter.filterOrDrop(
                game.player.getUUID(),
                game,
                packet,
                onServerThread,
                (viewer, original) -> replacements(server, viewer, original),
                viewer -> {
                    Runnable disconnect = () -> viewer.disconnect(Component.literal("Could not filter arena terrain."));
                    if (!onServerThread) {
                        server.server().execute(disconnect);
                    } else {
                        disconnect.run();
                    }
                });
        if (replacements == null) return;
        if (replacements == filter.passThrough) {
            NetGateway.sendTransportPacket(connection, packet, listener, flush, send);
        } else if (replacements.isEmpty()) {
            if (listener != null) listener.onSuccess();
        } else {
            for (int i = 0; i < replacements.size(); i++) {
                boolean last = i == replacements.size() - 1;
                NetGateway.sendTransportPacket(
                        connection, replacements.get(i), last ? listener : null, last && flush, send);
            }
        }
    }

    /**
     * The outbound filter's instance state: its diagnostics, the realms whose fogged terrain it guards, and one guard
     * per connection so a viewer failed closed is never dropped or kicked twice.
     *
     * <p>It is written on the server thread and read by whichever thread reaches the transport hook, so only
     * concurrent collections and immutable snapshots cross between them.
     */
    public static final class PacketFilter {
        /** One player on one connection; {@code transport} is null until a player is attached to the connection. */
        record Guard(UUID player, @Nullable Object transport) {
            static Guard of(UUID player, @Nullable Object transport) {
                return new Guard(player, transport);
            }
        }

        private final AtomicLong offThreadDrops = new AtomicLong();
        private final AtomicLong offThreadPasses = new AtomicLong();
        private final AtomicLong filterFailures = new AtomicLong();
        private final AtomicLong disconnectedViewers = new AtomicLong();
        private final AtomicLong lastOffThreadWarning = new AtomicLong();

        private record FogSnapshot(Set<Object> dimensions, Map<Guard, Boolean> viewers) {}

        // Authenticated login/logout and snapshot publication are server-thread only.
        private final Map<UUID, Object> connections = new HashMap<>();
        private volatile FogSnapshot fog = new FogSnapshot(Set.of(), Map.of());
        private final Set<Guard> disconnecting = ConcurrentHashMap.newKeySet();
        // Late packets keep their transport reachable. The filter must not keep it alive after they drain.
        private final Map<Object, UUID> closed = Collections.synchronizedMap(new WeakHashMap<>());
        // The realm a listener sends from; a seam for offline tests, read-only everywhere else.
        private volatile RealmResolver realms = PacketFilter::listenerRealm;
        // Use a unique empty list to distinguish pass-through from a filtered packet with no
        // replacements.
        final List<Packet<?>> passThrough = Collections.unmodifiableList(new ArrayList<>());

        <T> @Nullable List<? extends Packet<?>> filterOrDrop(
                UUID viewerId,
                T viewer,
                Packet<?> packet,
                boolean onServerThread,
                BiFunction<T, Packet<?>, @Nullable List<? extends Packet<?>>> filter,
                Consumer<T> disconnect) {
            Guard guard = Guard.of(viewerId, transportOf(viewer));
            try {
                // Ordinary bundles must never contend on the weak logout map. Keep inspection inside fail-closed.
                if (!containsTerrain(packet)) return passThrough;
                if (isClosed(guard)) return null;
                // Only the server thread can tell a reconnected player from the one a guard belongs to.
                if (onServerThread) forgetStaleGuards(viewerId, guard.transport());
                // A kicked viewer's remaining packets leave silently: no second drop, no second kick.
                if (disconnecting.contains(guard)) return null;
                if (onServerThread) {
                    var filtered = filter.apply(viewer, packet);
                    return filtered == null ? passThrough : filtered;
                }
                FogSnapshot snapshot = fog;
                if (snapshot.dimensions().isEmpty() || mayPass(snapshot, guard, realms.realmOf(viewer))) {
                    offThreadPasses.incrementAndGet();
                    return passThrough;
                }
                recordOffThreadDrop(viewerId, packet);
            } catch (Throwable failure) {
                filterFailures.incrementAndGet();
                logFailure(viewerId, packet, failure);
            }
            if (!disconnecting.add(guard)) {
                LOGGER.debug("Viewer {} was already dropped and kicked; staying silent", viewerId);
                return null;
            }
            // Logout may have retired this transport while the packet was being filtered.
            if (isClosed(guard)) {
                disconnecting.remove(guard);
                return null;
            }
            disconnectedViewers.incrementAndGet();
            try {
                disconnect.accept(viewer);
            } catch (Throwable disconnectFailure) {
                logDisconnectFailure(viewerId, disconnectFailure);
            }
            return null;
        }

        private static boolean mayPass(FogSnapshot snapshot, Guard guard, @Nullable Object realm) {
            if (realm == null || guard.transport() == null) return false;
            Boolean omniscient = snapshot.viewers().get(guard);
            return omniscient != null && (omniscient || !snapshot.dimensions().contains(realm));
        }

        public void loggedIn(ServerPlayer player) {
            var connection = player.connection.getConnection();
            if (connection != null) rememberConnection(player.getUUID(), connection);
        }

        public void loggedOut(ServerPlayer player) {
            loggedOut(player.getUUID(), player.connection.getConnection());
        }

        private boolean isClosed(Guard guard) {
            Object transport = guard.transport();
            return transport != null && guard.player().equals(closed.get(transport));
        }

        void loggedOut(UUID player, Object transport) {
            // Publish the weak guard before dropping the strong one, including on a late logout after re-login.
            closed.put(transport, player);
            connections.remove(player, transport);
            disconnecting.remove(Guard.of(player, transport));
        }

        void rememberConnection(UUID player, Object transport) {
            connections.put(player, transport);
        }

        /** Publish the server-thread fog and authenticated connection state together for the transport hook. */
        public void sync(MatchRegistry matches) {
            Set<Object> dimensions = new HashSet<>();
            for (MatchRuntime match : matches.all()) {
                var core = match.core();
                if (match.fogTerrain() != null
                        && active(match)
                        && core != null
                        && !core.queries().config().rules().play().revealMap()) {
                    dimensions.add(match.space().level());
                }
            }
            Map<PacketFilter.Guard, Boolean> viewers = new HashMap<>();
            connections.forEach((player, transport) -> {
                var seat = matches.seatOf(player);
                viewers.put(
                        Guard.of(player, transport),
                        seat != null
                                && seat.omniscient()
                                && seat.match().roster().isConnected(player));
            });
            updateActiveFog(dimensions, viewers);
        }

        void updateActiveFog(Set<? extends Object> dimensions, Map<Guard, Boolean> viewers) {
            fog = new FogSnapshot(Set.copyOf(dimensions), Map.copyOf(viewers));
        }

        /**
         * Publishes a tighter snapshot BEFORE a seat changes, so an off-thread send never sees the old omniscient
         * exemption of {@code player} while the seat is being replaced: the player's exemptions are withdrawn, and
         * the dimension of {@code target} is guarded first when its fog is active. Server thread only; the final
         * {@link #sync} follows the change and may restore what is still due.
         */
        public void revokeBeforeSeating(UUID player, @Nullable MatchRuntime target) {
            FogSnapshot current = fog;
            Set<Object> dimensions = new HashSet<>(current.dimensions());
            if (target != null) {
                var core = target.core();
                if (target.fogTerrain() != null
                        && active(target)
                        && core != null
                        && !core.queries().config().rules().play().revealMap()) {
                    dimensions.add(target.space().level());
                }
            }
            Map<Guard, Boolean> viewers = new HashMap<>(current.viewers());
            viewers.replaceAll((guard, omniscient) -> guard.player().equals(player) ? Boolean.FALSE : omniscient);
            updateActiveFog(dimensions, viewers);
        }

        /** Whether this connection was already dropped and kicked as {@code viewerId}. */
        boolean isDisconnecting(UUID viewerId, Object viewer) {
            return disconnecting.contains(Guard.of(viewerId, transportOf(viewer)));
        }

        /** A player that joins again on a new connection is not the viewer that was kicked: its guard goes with it. */
        boolean forgetStaleGuards(UUID viewerId, @Nullable Object transport) {
            return disconnecting.removeIf(
                    guard -> guard.player().equals(viewerId) && !Objects.equals(guard.transport(), transport));
        }

        long filterFailures() {
            return filterFailures.get();
        }

        long offThreadDrops() {
            return offThreadDrops.get();
        }

        /** Off-thread terrain packets let through because no fogged terrain was at stake. */
        long offThreadPasses() {
            return offThreadPasses.get();
        }

        long disconnectedViewers() {
            return disconnectedViewers.get();
        }

        /** The transport a viewer's packets leave on: a listener's connection, or the viewer itself in a test. */
        private static @Nullable Object transportOf(Object viewer) {
            return viewer instanceof ServerGamePacketListenerImpl listener ? listener.getConnection() : viewer;
        }

        /** The realm reported by a live listener, or null before a player joins. */
        private static @Nullable Object listenerRealm(Object viewer) {
            if (!(viewer instanceof ServerGamePacketListenerImpl listener)) return null;
            ServerPlayer player = listener.player;
            if (player == null) return null;
            Level level = player.level();
            return level == null ? null : level.dimension();
        }

        @FunctionalInterface
        interface RealmResolver {
            @Nullable Object realmOf(Object viewer);
        }

        /** Redirects the realm resolver; offline tests use a stand-in for a listener's level. */
        void realms(RealmResolver resolver) {
            realms = resolver;
        }

        private static void logFailure(UUID viewerId, Packet<?> packet, Throwable failure) {
            LOGGER.error(
                    "Dropping fog terrain packet {} for viewer {}",
                    packet.getClass().getSimpleName(),
                    viewerId,
                    failure);
        }

        private static void logDisconnectFailure(UUID viewerId, Throwable failure) {
            LOGGER.error("Could not disconnect viewer {} after dropping a fog terrain packet", viewerId, failure);
        }

        private void recordOffThreadDrop(UUID viewer, Packet<?> packet) {
            long count = offThreadDrops.incrementAndGet();
            long last = lastOffThreadWarning.get();
            long now = System.nanoTime();
            if ((last == 0 || now - last >= OFF_THREAD_WARNING_INTERVAL)
                    && lastOffThreadWarning.compareAndSet(last, now)) {
                LOGGER.error(
                        "Dropping off-thread fog terrain packet {} for viewer {} ({} total off-thread packets)",
                        packet.getClass().getSimpleName(),
                        viewer,
                        count);
            }
        }
    }

    private static @Nullable List<? extends Packet<?>> replacements(
            StrategosServer server, ServerGamePacketListenerImpl game, Packet<?> packet) {
        ServerPlayer player = game.player;
        ServerLevel level = player.serverLevel();
        if (!server.server().equals(level.getServer())) return null;
        var seat = server.matches().seatOf(player.getUUID());
        if (seat == null || seat.omniscient()) return null;
        MatchRuntime match = seat.match();
        FogTerrainService terrain = match.fogTerrain();
        var core = match.core();
        if (terrain == null
                || core == null
                || core.queries().config().rules().play().revealMap()
                || !active(match)
                || !terrain.space.level().equals(level.dimension())) {
            return null;
        }
        var faction = seat.viewingFaction().orElse(null);
        int viewer = faction == null ? terrain.dirty.length - 1 : faction.value();
        VisionSystem vision = core.vision();
        VisionGrid sight = faction == null || vision == null ? null : vision.grid(viewer);
        if (packet instanceof ClientboundBundlePacket bundle) {
            return terrain.filterBundle(level, sight, viewer, bundle);
        }
        return terrain.filter(level, sight, viewer, packet);
    }

    private static boolean containsTerrain(Packet<?> packet) {
        if (packet instanceof ClientboundBundlePacket bundle) {
            for (var part : bundle.subPackets()) {
                if (terrainPacket(part)) return true;
            }
            return false;
        }
        return terrainPacket(packet);
    }

    private static boolean active(MatchRuntime match) {
        return match.lifecycle() == MatchLifecycle.RUNNING
                || match.lifecycle() == MatchLifecycle.PAUSED
                || match.lifecycle() == MatchLifecycle.PREPARING
                || match.lifecycle() == MatchLifecycle.READY;
    }

    private static boolean terrainPacket(Packet<?> packet) {
        return packet instanceof ClientboundBlockUpdatePacket
                || packet instanceof ClientboundSectionBlocksUpdatePacket
                || packet instanceof ClientboundLevelChunkWithLightPacket
                || packet instanceof ClientboundBlockEntityDataPacket
                || packet instanceof ClientboundLightUpdatePacket
                || (packet instanceof ClientboundCustomPayloadPacket custom
                        && custom.payload() instanceof AuxiliaryLightDataPayload);
    }

    private @Nullable List<Packet<? super ClientGamePacketListener>> filterBundle(
            ServerLevel level, @Nullable VisionGrid sight, int viewer, ClientboundBundlePacket bundle) {
        List<Packet<? super ClientGamePacketListener>> rebuilt = null;
        int prefix = 0;
        for (Packet<? super ClientGamePacketListener> part : bundle.subPackets()) {
            var replacements = filter(level, sight, viewer, part);
            if (replacements != null) {
                if (rebuilt == null) {
                    rebuilt = new ArrayList<>();
                    for (var original : bundle.subPackets()) {
                        if (prefix-- == 0) break;
                        rebuilt.add(original);
                    }
                }
                rebuilt.addAll(replacements);
            } else if (rebuilt != null) {
                rebuilt.add(part);
            } else {
                prefix++;
            }
        }
        if (rebuilt == null) return null;
        return rebuilt.isEmpty() ? List.of() : List.of(new ClientboundBundlePacket(rebuilt));
    }

    private @Nullable List<Packet<? super ClientGamePacketListener>> filter(
            ServerLevel level, @Nullable VisionGrid sight, int viewer, Packet<?> packet) {
        if (packet instanceof ClientboundBlockUpdatePacket update) {
            return suppress(sight, viewer, update.getPos()) ? List.of() : null;
        }
        if (packet instanceof ClientboundBlockEntityDataPacket entity) {
            return suppress(sight, viewer, entity.getPos()) ? List.of() : null;
        }
        if (packet instanceof ClientboundSectionBlocksUpdatePacket section) {
            return filterSection(sight, viewer, section);
        }
        if (packet instanceof ClientboundLevelChunkWithLightPacket chunk && affectedLight(chunk.getX(), chunk.getZ())) {
            if (FogChunkPacket.unmaskedPacket(chunk, this, sight) != null) return null;
            return List.of(FogChunkPacket.mask(level, chunk, this, sight, space, baseline, dirty[viewer]));
        }
        // Block updates already undergo fog filtering. The client can update its light from the
        // projected blocks;
        // forwarding engine updates here would also disclose when an unseen block changed the light.
        if (packet instanceof ClientboundLightUpdatePacket light && affectedLight(light.getX(), light.getZ())) {
            return List.of();
        }
        if (packet instanceof ClientboundCustomPayloadPacket custom
                && custom.payload() instanceof AuxiliaryLightDataPayload lights
                && affectedLight(lights.pos().x, lights.pos().z)) {
            return List.of();
        }
        return null;
    }

    private @Nullable List<Packet<? super ClientGamePacketListener>> filterSection(
            @Nullable VisionGrid sight, int viewer, ClientboundSectionBlocksUpdatePacket packet) {
        SectionPos section = ((SectionBlocksUpdateAccessor) packet).strategos$sectionPos();
        if (!intersects(section.x(), section.z())
                || section.minBlockY() > space.maxY()
                || section.minBlockY() + 15 < space.minY()) {
            return null;
        }
        int[] counts = new int[2];
        packet.runUpdates((pos, state) -> counts[suppress(sight, viewer, pos) ? 0 : 1]++);
        if (counts[0] == 0) return null;
        if (counts[1] == 0) return List.of();
        List<Packet<? super ClientGamePacketListener>> visible = new ArrayList<>(counts[1]);
        packet.runUpdates((pos, state) -> {
            if (!hidden(sight, pos)) visible.add(new ClientboundBlockUpdatePacket(pos.immutable(), state));
        });
        return visible;
    }

    boolean suppress(@Nullable VisionGrid sight, int viewer, BlockPos pos) {
        if (!hidden(sight, pos)) return false;
        if (viewer < dirty.length - 1) dirty[viewer].add(pos.asLong());
        return true;
    }

    boolean hidden(@Nullable VisionGrid sight, BlockPos pos) {
        return space.contains(pos) && !visible(sight, pos.getX(), pos.getZ());
    }

    private boolean visible(@Nullable VisionGrid sight, int x, int z) {
        return sight != null && sight.count(VisionGrid.cellOf(space.localX(x)), VisionGrid.cellOf(space.localZ(z))) > 0;
    }

    private boolean intersects(int chunkX, int chunkZ) {
        int x = chunkX << 4;
        int z = chunkZ << 4;
        int originX = space.origin().getX();
        int originZ = space.origin().getZ();
        return x + 15 >= originX && x < originX + space.sizeX() && z + 15 >= originZ && z < originZ + space.sizeZ();
    }

    /** Null for an unaffected chunk. Build a mask only if at least one column needs one. */
    boolean @Nullable [] columns(@Nullable VisionGrid sight, int chunkX, int chunkZ) {
        if (!intersects(chunkX, chunkZ)) return null;
        int chunkMinX = chunkX << 4;
        int chunkMinZ = chunkZ << 4;
        int originX = space.origin().getX();
        int originZ = space.origin().getZ();
        int minX = Math.max(chunkMinX, originX);
        int minZ = Math.max(chunkMinZ, originZ);
        int maxX = Math.min(chunkMinX + 16, originX + space.sizeX());
        int maxZ = Math.min(chunkMinZ + 16, originZ + space.sizeZ());
        boolean[] masked = null;
        for (int z = minZ; z < maxZ; z++) {
            for (int x = minX; x < maxX; x++) {
                if (!visible(sight, x, z)) {
                    if (masked == null) masked = new boolean[256];
                    masked[((z & 15) << 4) | (x & 15)] = true;
                }
            }
        }
        return masked;
    }

    /** Tests only the vision cells that overlap the arena and the chunk's one-chunk light halo. */
    boolean hasMaskedLightColumns(@Nullable VisionGrid sight, int chunkX, int chunkZ) {
        int x = (chunkX << 4) - space.origin().getX();
        int z = (chunkZ << 4) - space.origin().getZ();
        int minX = Math.max(0, x - 16);
        int minZ = Math.max(0, z - 16);
        int maxX = Math.min(space.sizeX() - 1, x + 31);
        int maxZ = Math.min(space.sizeZ() - 1, z + 31);
        if (minX > maxX || minZ > maxZ) return false;
        if (sight == null) return true;
        int firstX = VisionGrid.cellOf(minX);
        int lastX = VisionGrid.cellOf(maxX);
        int lastZ = VisionGrid.cellOf(maxZ);
        for (int cz = VisionGrid.cellOf(minZ); cz <= lastZ; cz++) {
            for (int cx = firstX; cx <= lastX; cx++) {
                if (sight.count(cx, cz) <= 0) return true;
            }
        }
        return false;
    }

    /** Include the halo a source or occluder can affect through vanilla's sideways light propagation. */
    private boolean affectedLight(int chunkX, int chunkZ) {
        int minX = chunkX << 4;
        int minZ = chunkZ << 4;
        int originX = space.origin().getX();
        int originZ = space.origin().getZ();
        int radius = 15;
        return minX + 15 + radius >= originX
                && minX < originX + space.sizeX() + radius
                && minZ + 15 + radius >= originZ
                && minZ < originZ + space.sizeZ() + radius;
    }

    /** Schedules a fresh projection of every touched chunk this session already got, nearest first. */
    public void resendTrackedChunks(ServerPlayer player) {
        UUID viewer = player.getUUID();
        if (!space.level().equals(player.serverLevel().dimension())) {
            resends.remove(viewer);
            return;
        }
        resendTrackedChunks(
                viewer,
                resendTarget(player),
                player.chunkPosition(),
                player.getChunkTrackingView()::forEach,
                pos -> player.connection.chunkSender.isPending(pos.toLong()));
    }

    void resendTrackedChunks(
            UUID viewer,
            ResendTarget target,
            ChunkPos center,
            Consumer<Consumer<ChunkPos>> tracked,
            Predicate<ChunkPos> pending) {
        List<ChunkPos> chunks = new ArrayList<>();
        tracked.accept(pos -> {
            if (affectedLight(pos.x, pos.z) && !pending.test(pos)) chunks.add(pos);
        });
        if (chunks.isEmpty()) {
            resends.remove(viewer);
            return;
        }
        chunks.sort(Comparator.comparingInt(pos -> centerDistanceSquared(pos, center)));
        resends.put(viewer, new ChunkResend(target.connection(), new ArrayDeque<>(chunks)));
    }

    record ResendTarget(
            Object connection, Predicate<ChunkPos> tracks, Consumer<ChunkPos> send, BooleanSupplier accepting) {}

    private void drainResends(MinecraftServer server, MatchRegistry registry, MatchRuntime match) {
        drainResends(viewer -> {
            var player = server.getPlayerList().getPlayer(viewer);
            if (player == null
                    || !seatStillIn(registry.seatOf(viewer), match)
                    || !space.level().equals(player.serverLevel().dimension())) {
                return null;
            }
            return resendTarget(player);
        });
    }

    private static ResendTarget resendTarget(ServerPlayer player) {
        return new ResendTarget(
                player.connection,
                pos -> tracks(player, pos.x, pos.z, pos.toLong()),
                pos -> resend(player, pos),
                player.connection::isAcceptingMessages);
    }

    private static void resend(ServerPlayer player, ChunkPos pos) {
        ServerLevel level = player.serverLevel();
        LevelChunk chunk = level.getChunkSource().getChunkNow(pos.x, pos.z);
        if (chunk == null) return;
        var packet = new ClientboundLevelChunkWithLightPacket(chunk, level.getLightEngine(), null, null);
        NetGateway.sendRawPacket(player, chunk.getAuxLightManager(pos).sendLightDataTo(packet));
    }

    /** Recheck the viewer and tracking on every tick. Even skipped chunks consume the work budget. */
    @SuppressWarnings("ReferenceEquality") // A reconnect must discard work queued for its previous connection.
    void drainResends(Function<UUID, @Nullable ResendTarget> lookup) {
        for (var it = resends.entrySet().iterator(); it.hasNext(); ) {
            var entry = it.next();
            var target = lookup.apply(entry.getKey());
            if (target == null || target.connection() != entry.getValue().connection()) {
                it.remove();
                continue;
            }
            Queue<ChunkPos> chunks = entry.getValue().chunks();
            for (int i = 0; i < RESEND_CHUNKS_PER_TICK && !chunks.isEmpty(); i++) {
                if (!target.accepting().getAsBoolean()) break;
                ChunkPos pos = chunks.remove();
                if (target.tracks().test(pos)) target.send().accept(pos);
            }
            if (chunks.isEmpty() || !target.accepting().getAsBoolean()) it.remove();
        }
    }

    @SuppressWarnings("ReferenceEquality") // Match ownership is tied to the runtime instance.
    private static boolean seatStillIn(MatchRegistry.@Nullable Seat seat, MatchRuntime match) {
        return seat != null && seat.match() == match;
    }

    private record ChunkResend(Object connection, Queue<ChunkPos> chunks) {}

    public static void refresh(StrategosServer server) {
        server.fogPacketFilter().sync(server.matches());
        var players = server.server().getPlayerList().getPlayers();
        for (MatchRuntime match : server.matches().all()) {
            var service = match.fogTerrain();
            if (service == null) continue;
            var core = match.core();
            if (players.isEmpty() || core == null || !active(match)) {
                service.resends.clear();
                continue;
            }
            service.drainResends(server.server(), server.matches(), match);
            var vision = core.vision();
            if (vision != null) service.reveal(server.matches(), match, vision, players);
        }
    }

    private void reveal(MatchRegistry registry, MatchRuntime match, VisionSystem vision, List<ServerPlayer> players) {
        for (int faction = 0; faction < dirty.length - 1; faction++) {
            if (dirty[faction].isEmpty()) continue;
            VisionGrid sight = vision.grid(faction);
            long version = sight.changeVersion();
            if (lastCheckedSight[faction] == sight && lastCheckedVersion[faction] == version) continue;
            List<ServerPlayer> recipients = recipients(registry, match, players, faction);
            if (recipients.isEmpty()) continue;
            var level = recipients.getFirst().serverLevel();
            boolean delivered = drainRevealed(faction, sight, key -> {
                int cx = BlockPos.getX(key) >> 4;
                int cz = BlockPos.getZ(key) >> 4;
                LevelChunk chunk = level.getChunkSource().getChunkNow(cx, cz);
                if (chunk == null) return false;
                sendRevealed(recipients, chunk, BlockPos.of(key), cx, cz);
                return true;
            });
            if (delivered) {
                lastCheckedSight[faction] = sight;
                lastCheckedVersion[faction] = version;
            }
        }
    }

    /** Retains positions in fog or awaiting a loaded chunk. Advances only after a successful delivery. */
    boolean drainRevealed(int faction, VisionGrid sight, LongPredicate deliver) {
        boolean complete = true;
        for (var it = dirty[faction].iterator(); it.hasNext(); ) {
            long key = it.nextLong();
            if (!visible(sight, BlockPos.getX(key), BlockPos.getZ(key))) continue;
            if (deliver.test(key)) it.remove();
            else complete = false;
        }
        return complete;
    }

    private List<ServerPlayer> recipients(
            MatchRegistry registry, MatchRuntime match, List<ServerPlayer> players, int faction) {
        List<ServerPlayer> result = new ArrayList<>();
        for (ServerPlayer player : players) {
            if (!player.connection.isAcceptingMessages()
                    || !space.level().equals(player.serverLevel().dimension())) {
                continue;
            }
            var seat = registry.seatOf(player.getUUID());
            if (seat != null
                    && seat.match() == match
                    && seat.viewingFaction().map(FactionSlot::value).orElse(-1) == faction) result.add(player);
        }
        return result;
    }

    private static void sendRevealed(List<ServerPlayer> recipients, LevelChunk chunk, BlockPos pos, int cx, int cz) {
        BlockState state = chunk.getBlockState(pos);
        var update = new ClientboundBlockUpdatePacket(pos, state);
        var entity = state.hasBlockEntity() ? chunk.getBlockEntity(pos) : null;
        var entityUpdate = entity == null ? null : entity.getUpdatePacket();
        long chunkKey = ChunkPos.asLong(cx, cz);
        for (ServerPlayer recipient : recipients) {
            if (!tracks(recipient, cx, cz, chunkKey)) continue;
            NetGateway.sendRawPacket(recipient, update);
            if (entityUpdate != null) NetGateway.sendRawPacket(recipient, entityUpdate);
        }
    }

    private static boolean tracks(ServerPlayer recipient, int cx, int cz, long key) {
        return recipient.getChunkTrackingView().contains(cx, cz) && !recipient.connection.chunkSender.isPending(key);
    }

    private static int centerDistanceSquared(ChunkPos pos, ChunkPos center) {
        int dx = pos.x - center.x;
        int dz = pos.z - center.z;
        return dx * dx + dz * dz;
    }
}
