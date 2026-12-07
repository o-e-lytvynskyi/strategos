package dev.strategos.mod.server.net;

import dev.strategos.mod.StrategosServer;
import dev.strategos.mod.server.match.MatchRefusedException;
import dev.strategos.mod.server.net.payload.TutorialRequestPayload;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Authenticated ingress for the title screen's tutorial launch. */
public final class TutorialNetwork {
    private static final Logger LOG = LoggerFactory.getLogger(TutorialNetwork.class);

    private TutorialNetwork() {}

    public static void request(TutorialRequestPayload payload, IPayloadContext context) {
        StrategosServer server = StrategosServer.getOrNull();
        if (server == null || !(context.player() instanceof ServerPlayer player)) return;
        if (!payload.decoded()) {
            server.net().refused(player, IngressReason.UNREADABLE);
            return;
        }
        if (!server.net().allowAuxiliaryIntent(player)) return;
        if (!server.server().isSingleplayerOwner(player.getGameProfile()) && !player.hasPermissions(2)) {
            server.net().rejected(player, IngressReason.TUTORIAL_PERMISSION);
            return;
        }
        try {
            server.tutorials().start(server, player);
        } catch (MatchRefusedException refused) {
            server.net().rejected(player, IngressReason.TUTORIAL_REFUSED);
            player.sendSystemMessage(Component.translatable("strategos.tutorial.start_refused", refused.getMessage()));
        } catch (RuntimeException failure) {
            LOG.warn("Could not start the tutorial for {}", player.getScoreboardName(), failure);
            server.net().rejected(player, IngressReason.TUTORIAL_REFUSED);
            player.sendSystemMessage(Component.translatable("strategos.tutorial.start_failed"));
        }
    }
}
