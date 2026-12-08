package dev.strategos.mod.server.fog;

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
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.LongPredicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundBundlePacket;
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket;
import net.minecraft.network.protocol.game.ClientboundLightUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundSectionBlocksUpdatePacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.neoforged.neoforge.network.payload.AuxiliaryLightDataPayload;
import org.jspecify.annotations.Nullable;

/** Viewer projections of vanilla arena terrain. Per-match, server-thread confined. */
public final class FogTerrainService {
    private final MatchSpace space;
    private final LongOpenHashSet[] dirty;
    private final List<Long2ObjectOpenHashMap<boolean[]>> maskedLight = new ArrayList<>();
    private final @Nullable VisionGrid[] lastCheckedSight;
    private final long[] lastCheckedVersion;
    private @Nullable FogTerrainBaseline baseline;

    public FogTerrainService(MatchSpace space, int factions, @Nullable FogTerrainBaseline baseline) {
        this.space = space;
        this.baseline = baseline;
        this.dirty = new LongOpenHashSet[factions + 1]; // last index is a seated client without a valid perspective
        for (int i = 0; i < dirty.length; i++) {
            dirty[i] = new LongOpenHashSet();
            maskedLight.add(new Long2ObjectOpenHashMap<>());
        }
        lastCheckedSight = new VisionGrid[factions];
        lastCheckedVersion = new long[factions];
    }

    public void baseline(FogTerrainBaseline value) {
        if (baseline != null) throw new IllegalStateException("fog terrain baseline was already captured");
        baseline = value;
    }

    /**
     * Called at the listener's transport boundary. Replacements go straight to the same connection, preserving the
     * listener's flush decision and avoiding re-entry into the outbound hook.
     */
    public static void send(
            Object listenerImpl,
            Connection connection,
            Packet<?> packet,
            @Nullable PacketSendListener listener,
            boolean flush) {
        if (!(listenerImpl instanceof ServerGamePacketListenerImpl game)) {
            NetGateway.sendTransportPacket(connection, packet, listener, flush);
            return;
        }
        List<? extends Packet<?>> replacements = replacements(game.player, packet);
        if (replacements == null) {
            NetGateway.sendTransportPacket(connection, packet, listener, flush);
        } else if (replacements.isEmpty()) {
            if (listener != null) listener.onSuccess();
        } else {
            for (int i = 0; i < replacements.size(); i++) {
                boolean last = i == replacements.size() - 1;
                NetGateway.sendTransportPacket(connection, replacements.get(i), last ? listener : null, last && flush);
            }
        }
    }

    private static @Nullable List<? extends Packet<?>> replacements(ServerPlayer player, Packet<?> packet) {
        if (!terrainPacket(packet) && !(packet instanceof ClientboundBundlePacket)) return null;
        ServerLevel level = player.serverLevel();
        var server = StrategosServer.getOrNull();
        if (server == null
                || !server.server().equals(level.getServer())
                || !server.server().isSameThread()) return null;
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
        if (packet instanceof ClientboundLevelChunkWithLightPacket chunk) {
            boolean[] masked = columns(sight, chunk.getX(), chunk.getZ());
            if (masked == null) return null;
            rememberLight(viewer, chunk.getX(), chunk.getZ(), masked);
            return List.of(FogChunkPacket.mask(level, chunk, masked, space, baseline, dirty[viewer]));
        }
        if (packet instanceof ClientboundLightUpdatePacket light) {
            boolean[] masked = columns(sight, light.getX(), light.getZ());
            if (masked == null) return null;
            rememberLight(viewer, light.getX(), light.getZ(), masked);
            return List.of(FogChunkPacket.maskLight(level, space, light, masked));
        }
        if (packet instanceof ClientboundCustomPayloadPacket custom
                && custom.payload() instanceof AuxiliaryLightDataPayload lights
                && intersects(lights.pos().x, lights.pos().z)) {
            Map<BlockPos, Byte> safe = new java.util.HashMap<>(lights.entries());
            if (safe.keySet().removeIf(pos -> hidden(sight, pos))) {
                return List.of(new ClientboundCustomPayloadPacket(new AuxiliaryLightDataPayload(lights.pos(), safe)));
            }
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

    private void rememberLight(int viewer, int cx, int cz, boolean[] mask) {
        if (viewer == dirty.length - 1) return;
        var pending = maskedLight.get(viewer);
        long key = ChunkPos.asLong(cx, cz);
        boolean[] previous = pending.get(key);
        if (previous == null) {
            pending.put(key, mask.clone());
        } else {
            for (int i = 0; i < mask.length; i++) previous[i] |= mask[i];
        }
    }

    /** Refreshes already-sent arena chunks under the recipient's new seat and its terrain filter. */
    public void resendTrackedChunks(ServerPlayer player) {
        ServerLevel level = player.serverLevel();
        if (!space.level().equals(level.dimension())) return;
        player.getChunkTrackingView().forEach(pos -> {
            if (!intersects(pos.x, pos.z) || player.connection.chunkSender.isPending(pos.toLong())) return;
            LevelChunk chunk = level.getChunkSource().getChunkNow(pos.x, pos.z);
            if (chunk == null) return;
            var packet = new ClientboundLevelChunkWithLightPacket(chunk, level.getLightEngine(), null, null);
            NetGateway.sendRawPacket(player, chunk.getAuxLightManager(pos).sendLightDataTo(packet));
        });
    }

    public static void refresh(StrategosServer server) {
        var players = server.server().getPlayerList().getPlayers();
        if (players.isEmpty()) return;
        for (MatchRuntime match : server.matches().all()) {
            var service = match.fogTerrain();
            var core = match.core();
            if (service == null || core == null || !active(match)) continue;
            var vision = core.vision();
            if (vision != null) service.reveal(server.matches(), match, vision, players);
        }
    }

    private void reveal(MatchRegistry registry, MatchRuntime match, VisionSystem vision, List<ServerPlayer> players) {
        for (int faction = 0; faction < dirty.length - 1; faction++) {
            if (dirty[faction].isEmpty() && maskedLight.get(faction).isEmpty()) continue;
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
            boolean lightDelivered = revealLight(faction, sight, recipients);
            if (delivered && lightDelivered) {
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

    private boolean revealLight(int faction, VisionGrid sight, List<ServerPlayer> recipients) {
        var level = recipients.getFirst().serverLevel();
        boolean complete = true;
        for (var it = maskedLight.get(faction).long2ObjectEntrySet().fastIterator(); it.hasNext(); ) {
            var entry = it.next();
            long key = entry.getLongKey();
            int cx = ChunkPos.getX(key);
            int cz = ChunkPos.getZ(key);
            boolean[] previous = entry.getValue();
            boolean revealed = false;
            for (int i = 0; i < previous.length; i++) {
                if (!previous[i]) continue;
                boolean visible = visible(sight, (cx << 4) + (i & 15), (cz << 4) + (i >> 4));
                revealed |= visible;
            }
            if (!revealed) continue;
            LevelChunk chunk = level.getChunkSource().getChunkNow(cx, cz);
            if (chunk == null) {
                complete = false;
                continue;
            }
            var light = new ClientboundLightUpdatePacket(chunk.getPos(), level.getLightEngine(), null, null);
            for (ServerPlayer recipient : recipients) {
                if (tracks(recipient, cx, cz, key)) NetGateway.sendRawPacket(recipient, light);
            }
            boolean stillMasked = false;
            for (int i = 0; i < previous.length; i++) {
                if (!previous[i]) continue;
                boolean hidden = !visible(sight, (cx << 4) + (i & 15), (cz << 4) + (i >> 4));
                previous[i] = hidden;
                stillMasked |= hidden;
            }
            if (!stillMasked) it.remove();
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
}
