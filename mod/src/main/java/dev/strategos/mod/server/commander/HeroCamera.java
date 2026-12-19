package dev.strategos.mod.server.commander;

import dev.strategos.core.protocol.CameraJump;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.mod.StrategosServer;
import dev.strategos.mod.entity.UnitEntity;
import dev.strategos.mod.server.match.MatchRuntime;
import dev.strategos.mod.server.net.NetGateway;
import net.minecraft.network.protocol.game.ClientboundSetCameraPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import org.jspecify.annotations.Nullable;

/** CAM-08. Pin one physical body across the queued switch and every tick of spectator observation. */
record HeroCamera(MatchRuntime match, int handle, UnitEntity body) {
    static @Nullable HeroCamera find(ServerPlayer player, MatchRuntime match) {
        var faction = primary(player, match);
        var core = match.core();
        if (faction == null || core == null) return null;
        var queries = core.queries();
        for (int handle : queries.unitHandlesOf(faction)) {
            var unit = queries.unit(handle);
            if (unit == null || !queries.templates().isHero(unit.templateIndex())) continue;
            var body = match.bodies().get(handle);
            if (body != null) {
                var target = new HeroCamera(match, handle, body);
                if (target.allowed(player)) return target;
            }
        }
        return null;
    }

    /** A grant, the observer's fog perspective and a client-supplied focus confer no identity. */
    private static @Nullable FactionSlot primary(ServerPlayer player, MatchRuntime match) {
        var seat = StrategosServer.get().matches().seatOf(player.getUUID());
        if (seat == null || seat.match() != match || seat.slot().isAdmin()) return null;
        return seat.primaryFaction().orElse(null);
    }

    @SuppressWarnings("ReferenceEquality") // A replacement can reuse an entity id. Pin the actual player and body.
    private static boolean sameEntity(@Nullable Entity first, Entity second) {
        return first == second;
    }

    boolean allowed(ServerPlayer player) {
        var core = match.core();
        var faction = primary(player, match);
        if (core == null
                || faction == null
                || !player.isSpectator()
                || !player.isAlive()
                || !body.isAlive()
                || !body.level().equals(player.level())
                || !match.space().level().equals(player.level().dimension())
                || !match.space().contains(body.blockPosition())
                || !sameEntity(match.bodies().get(handle), body)) return false;
        var queries = core.queries();
        var unit = queries.unit(handle);
        var data = body.spawnData();
        return queries.config().rules().play().commanderHero()
                && unit != null
                && unit.faction().equals(faction)
                && queries.templates().isHero(unit.templateIndex())
                && data != null
                && data.handle() == handle
                && data.faction() == faction.value()
                && body.broadcastToPlayer(player); // exact login, connected seat, match and fog gate
    }

    /** Vanilla follows the body and handles sneak-to-stop. Keep the commander's pose before setCamera teleports it. */
    static final class Binding {
        private static final int PAIR_TIMEOUT = 100;
        private final ServerPlayer viewer;
        private final HeroCamera target;
        private final CameraJump previous;
        private int waiting;

        Binding(ServerPlayer player, HeroCamera target) {
            this.viewer = player;
            this.target = target;
            previous = new CameraJump(player.getX(), player.getY(), player.getZ(), player.getYRot(), player.getXRot());
            waiting = paired() ? 0 : PAIR_TIMEOUT;
            player.setCamera(target.body());
        }

        private boolean paired() {
            return viewer.serverLevel()
                    .getChunkSource()
                    .chunkMap
                    .getPlayersWatching(target.body())
                    .contains(viewer);
        }

        void unpaired(ServerPlayer player, int matchId, int handle) {
            if (waiting == 0
                    && sameEntity(player, viewer)
                    && matchId == target.match().id().value()
                    && handle == target.handle()) {
                waiting = PAIR_TIMEOUT;
            }
        }

        boolean maintain(ServerPlayer player) {
            if (!sameEntity(player, viewer)
                    || !sameEntity(player.getCamera(), target.body())
                    || !target.allowed(player)) return false;
            // ClientPacketListener ignores a camera id received before its spawn. A long jump may just now
            // have brought the body into tracking range. Send the camera once more after the pairing bundle.
            if (waiting > 0) {
                if (paired()) {
                    NetGateway.sendRawPacket(player, new ClientboundSetCameraPacket(target.body()));
                    waiting = 0;
                } else if (--waiting == 0) {
                    return false;
                }
            }
            return true;
        }

        void restore(ServerPlayer player) {
            if (!sameEntity(player, viewer)) return;
            player.setCamera(player);
            if (player.level().dimension().equals(target.match().space().level())) {
                player.connection.teleport(previous.x(), previous.y(), previous.z(), previous.yaw(), previous.pitch());
            }
        }
    }
}
