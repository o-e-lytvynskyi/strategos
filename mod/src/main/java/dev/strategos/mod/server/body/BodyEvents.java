package dev.strategos.mod.server.body;

import dev.strategos.core.diag.MatchLog;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.shared.MatchId;
import dev.strategos.core.sim.MatchCore;
import dev.strategos.core.sim.vision.VisibilityIndex;
import dev.strategos.core.sim.vision.VisionSystem;
import dev.strategos.mod.StrategosServer;
import dev.strategos.mod.entity.UnitEntity;
import dev.strategos.mod.entity.UnitSpawnData;
import dev.strategos.mod.server.fog.FogGate;
import dev.strategos.mod.server.match.MatchRegistry;
import dev.strategos.mod.server.match.MatchRuntime;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.neoforged.neoforge.event.PlayLevelSoundEvent;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** The world's events about unit bodies, routed to their match, server side only. */
public final class BodyEvents {
    private static final Logger LOG = LoggerFactory.getLogger(BodyEvents.class);

    private BodyEvents() {}

    /** Unit audio takes the fog-scoped FX route; vanilla entity-origin broadcasts are suppressed. */
    public static void onUnitSound(PlayLevelSoundEvent.AtEntity event) {
        if (!event.getLevel().isClientSide() && event.getEntity() instanceof UnitEntity) {
            event.setCanceled(true);
        }
    }

    /** Only a body registry creates bodies: an unbound unit body is refused and logged. */
    public static void onJoin(EntityJoinLevelEvent event) {
        if (event.getLevel().isClientSide() || !(event.getEntity() instanceof UnitEntity body) || body.isBound()) {
            return;
        }
        event.setCanceled(true);
        LOG.warn(
                MatchLog.NO_MATCH + "Refused an unbound unit body at {}: only a match's body registry creates bodies",
                body.position());
    }

    /**
     * A body left its level: its match's registry decides, inside the match's fault barrier. Bodies of no match (the
     * spikes' use id 0) and everything after the server stopped running (its shutdown unloads every body) are ignored.
     */
    public static void onLeave(EntityLeaveLevelEvent event) {
        if (event.getLevel().isClientSide() || !(event.getEntity() instanceof UnitEntity body)) {
            return;
        }
        StrategosServer server = StrategosServer.getOrNull();
        if (server == null || !server.server().isRunning()) {
            return;
        }
        MatchRuntime rt = runtimeOf(server, body);
        if (rt == null) {
            return;
        }
        server.faults().run(rt, "body left", () -> {
            if (rt.bodies().onLeft(body)) {
                UnitSpawnData data = body.spawnData();
                rt.log()
                        .warn(
                                rt.tick(),
                                "the body of unit {} left the level ({}); it comes back next tick",
                                data == null ? "?" : Handle.toString(data.handle()),
                                String.valueOf(body.getRemovalReason()));
            }
        });
    }

    /** From {@code UnitEntity#hurt}, server side: damage becomes core damage (CMB-01), except from non-members and mobs (MATCH-09, {@link DamageFilter}). */
    public static void onHurt(UnitEntity body, DamageSource source, float amount) {
        StrategosServer server = StrategosServer.getOrNull();
        if (server == null) {
            return;
        }
        MatchRuntime rt = runtimeOf(server, body);
        if (rt == null) {
            return;
        }
        UnitSpawnData data = body.spawnData();
        if (data == null) {
            return;
        }
        server.faults().run(rt, "hurt", () -> {
            Entity by = source.getEntity();
            DamageFilter.Cause cause = DamageFilter.causeOf(by, by instanceof UnitEntity);
            boolean member = false;
            if (by instanceof net.minecraft.world.entity.player.Player player) {
                MatchRegistry.Seat seat = server.matches().seatOf(player.getUUID());
                member = seat != null && seat.match() == rt;
            }
            if (by != null && !DamageFilter.accepts(cause, member)) {
                rt.log()
                        .debug(
                                rt.tick(),
                                "dropped {} damage to unit {} from {} {}: not a member of the match",
                                source.getMsgId(),
                                Handle.toString(data.handle()),
                                cause,
                                by.getName().getString());
                return;
            }
            var damage = DamageBridge.ofForMatch(server.matches(), rt, data.handle(), source, amount);
            if (damage != null) rt.damage(damage);
        });
    }

    /**
     * Whether vanilla's tracking may pair {@code player} with {@code body}'s unit (the fog gate, FOW-07 / MATCH-07):
     * match membership, then per-unit visibility from the viewer's {@code VisibilityIndex}; a revealed map shows every
     * body to every participant.
     */
    public static boolean canSee(UnitSpawnData body, ServerPlayer player) {
        @Nullable MatchRuntime rt = null;
        try {
            StrategosServer server = StrategosServer.getOrNull();
            if (server == null
                    || !server.server().isSameThread()
                    || !server.net().acceptsLogin(player)) {
                return false;
            }
            MatchRegistry.Seat seat = server.matches().seatOf(player.getUUID());
            if (seat == null || !seat.match().roster().isConnected(player.getUUID())) {
                return false;
            }
            int viewerMatch = seat.match().id().value();
            if (viewerMatch != body.matchId()) {
                return false;
            }
            rt = seat.match();
            MatchCore core = rt.core();
            if (core == null || !seat.hasPerspective()) {
                return false;
            }
            boolean revealMap = core.queries().config().rules().play().revealMap();
            int viewerFaction = seat.primaryFaction().map(f -> f.value()).orElse(-1);
            int factions = core.queries().config().factions();
            VisibilityIndex visibility = null;
            VisionSystem vision = core.vision();
            if (vision != null && viewerFaction >= 0 && viewerFaction < factions) {
                visibility = vision.visibility(viewerFaction);
            }
            return FogGate.canSee(
                    body.matchId(),
                    body.handle(),
                    body.faction(),
                    viewerMatch,
                    viewerFaction,
                    factions,
                    seat.slot().isAdmin(),
                    revealMap,
                    visibility);
        } catch (RuntimeException e) {
            if (rt != null) {
                rt.log().error(rt.tick(), "fog gate failed closed for body " + Handle.toString(body.handle()), e);
            } else {
                LOG.error(MatchLog.NO_MATCH + "fog gate failed closed for body {}", Handle.toString(body.handle()), e);
            }
            return false;
        }
    }

    /** A pairing began ({@code seen}) or ended: the player's interest set follows. */
    public static void paired(ServerPlayer player, UnitSpawnData body, boolean seen) {
        StrategosServer server = StrategosServer.getOrNull();
        if (server == null) {
            return;
        }
        if (seen) {
            server.interest().start(player.getUUID(), body.matchId(), body.handle());
        } else {
            server.interest().stop(player.getUUID(), body.matchId(), body.handle());
        }
    }

    private static @Nullable MatchRuntime runtimeOf(StrategosServer server, UnitEntity body) {
        UnitSpawnData data = body.spawnData();
        return data == null || data.matchId() < 1 ? null : server.matches().get(new MatchId(data.matchId()));
    }
}
