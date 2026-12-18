package dev.strategos.core.sim.replicate;

import dev.strategos.core.shared.CoreApi;
import org.jspecify.annotations.Nullable;

/**
 * Pure audience-authorization decisions for fog-sensitive replication channels, evaluated from server-trusted
 * authoritative sight and recipient classification.
 */
@CoreApi
public final class FogAudience {
    public enum Channel {
        BODY,
        SOUND,
        PARTICLE,
        PROJECTILE,
        HEALTH,
        DETAIL,
        SUMMARY,
        PING,
        BLOCK_PROGRESS,
        SCOREBOARD_TEAM,
        COMMANDER,
        FIRST_PERSON,
        MIRAGE
    }

    /** Trusted evidence for one match, viewer and event; sharing means an explicitly authorized direct source. */
    public record Evidence(
            boolean member,
            boolean observer,
            boolean own,
            boolean sharing,
            boolean sourceVisible,
            boolean destinationVisible,
            boolean remembered) {}

    private FogAudience() {}

    public static boolean allows(@Nullable String channelId, Evidence evidence) {
        if (!evidence.member() || channelId == null) {
            return false;
        }
        Channel channel = channelOf(channelId);
        if (channel == null) {
            return false;
        }
        return allows(
                channel,
                evidence.member(),
                evidence.observer(),
                evidence.own(),
                evidence.sharing(),
                evidence.sourceVisible(),
                evidence.destinationVisible(),
                evidence.remembered());
    }

    private static @Nullable Channel channelOf(String channelId) {
        return switch (channelId) {
            case "BODY" -> Channel.BODY;
            case "SOUND" -> Channel.SOUND;
            case "PARTICLE" -> Channel.PARTICLE;
            case "PROJECTILE" -> Channel.PROJECTILE;
            case "HEALTH" -> Channel.HEALTH;
            case "DETAIL" -> Channel.DETAIL;
            case "SUMMARY" -> Channel.SUMMARY;
            case "PING" -> Channel.PING;
            case "BLOCK_PROGRESS" -> Channel.BLOCK_PROGRESS;
            case "SCOREBOARD_TEAM" -> Channel.SCOREBOARD_TEAM;
            case "COMMANDER" -> Channel.COMMANDER;
            case "FIRST_PERSON" -> Channel.FIRST_PERSON;
            case "MIRAGE" -> Channel.MIRAGE;
            default -> null;
        };
    }

    /** Allocation-free form, with the same argument order as {@link Evidence}. */
    public static boolean allows(
            Channel channel,
            boolean member,
            boolean observer,
            boolean own,
            boolean sharedControl,
            boolean sourceVisible,
            boolean cellVisible,
            boolean endpointVisible) {
        if (!member || channel == Channel.SCOREBOARD_TEAM) {
            return false;
        }
        if (observer || own) {
            return true;
        }
        return switch (channel) {
            case SCOREBOARD_TEAM, DETAIL -> false;
            case COMMANDER -> sharedControl;
            case BODY, FIRST_PERSON -> sharedControl || sourceVisible;
            case PROJECTILE -> sourceVisible || cellVisible;
            case MIRAGE -> sourceVisible || endpointVisible;
            case SOUND, PARTICLE, HEALTH, SUMMARY, PING, BLOCK_PROGRESS -> sourceVisible;
        };
    }
}
