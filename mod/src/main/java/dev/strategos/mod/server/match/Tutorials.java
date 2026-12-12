package dev.strategos.mod.server.match;

import dev.strategos.core.content.MapManifest;
import dev.strategos.core.content.Scenario;
import dev.strategos.core.content.StartSlot;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.Victory;
import dev.strategos.core.sim.MatchLifecycle;
import dev.strategos.core.sim.PlayRules;
import dev.strategos.mod.StrategosServer;
import dev.strategos.mod.server.content.MapPackageLoader;
import dev.strategos.mod.server.net.Audience;
import dev.strategos.mod.server.net.payload.TutorialStartPayload;
import dev.strategos.mod.server.world.ArenaPolicy;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Server-thread owner of ephemeral tutorial matches, from map import through commander admission. */
public final class Tutorials {
    private static final Logger LOG = LoggerFactory.getLogger(Tutorials.class);
    private static final PlayerSlot COMMANDER = new PlayerSlot(0);
    /** Keeps the authored lesson's starting positions repeatable for players learning the controls. */
    private static final long TUTORIAL_SEED = 42L;

    private static final PlayRules TUTORIAL_PLAY = new PlayRules(Victory.NONE, true, false, false);

    private static final class Launch {
        final MatchRuntime match;
        final ServerPlayer owner;
        final StartSlot opening;
        boolean admitted;

        Launch(MatchRuntime match, ServerPlayer owner, StartSlot opening) {
            this.match = match;
            this.owner = owner;
            this.opening = opening;
        }
    }

    private final Map<UUID, Launch> launches = new HashMap<>();

    /** Entity.equals compares entity IDs; launch ownership must follow the exact live player instance. */
    @SuppressWarnings("ReferenceEquality")
    private static boolean currentPlayer(StrategosServer server, UUID id, ServerPlayer expected) {
        return server.server().getPlayerList().getPlayer(id) == expected;
    }

    public boolean pending(UUID player) {
        Launch launch = launches.get(player);
        return launch != null && !launch.admitted;
    }

    public MatchRuntime start(StrategosServer server, ServerPlayer player) {
        server.lobby().requireSoloStartAllowed();
        if (server.fullSkirmishes().pending()) throw new MatchRefusedException("a skirmish is preparing");
        return start(server, player, (map, options) -> server.matches().createInArena(map, options));
    }

    /** Launches the same tutorial transaction with an explicitly placed runtime (used in headless tests). */
    public MatchRuntime start(StrategosServer server, ServerPlayer player, Skirmishes.Placer placer) {
        UUID owner = player.getUUID();
        if (player.hasDisconnected() || !currentPlayer(server, owner, player)) {
            throw new MatchRefusedException("the tutorial owner is disconnected");
        }
        if (pending(owner) || server.matches().occupiesMatchStart(owner)) {
            throw new MatchRefusedException("you already play a match");
        }
        Scenario scenario = TutorialScenarios.load(server.server());
        ResourceLocation map = ResourceLocation.parse(scenario.map());
        MapManifest manifest = MapPackageLoader.manifest(server.server(), map);
        StartSlot opening = manifest.startSlots().getFirst();
        // The authored terrain has two very distant skirmish starts. Keep the tutorial's fight near the opening.
        StartSlot practice = new StartSlot(opening.x() + 24, opening.y(), opening.z() + 16, 90f);
        MatchOptions options = MatchOptions.generated(ArenaPolicy.FLOOR_Y)
                .withSeed(TUTORIAL_SEED)
                .withPersistent(false)
                .withPlay(TUTORIAL_PLAY);

        Launch old = launches.remove(owner);
        if (old != null) dispose(server, old.match);
        MatchRuntime rt = placer.place(map, options);
        try {
            TutorialScenarios.prepare(rt, scenario, opening, practice);
            launches.put(owner, new Launch(rt, player, opening));
            return rt;
        } catch (RuntimeException failure) {
            dispose(server, rt);
            throw failure;
        }
    }

    public void tick(StrategosServer server) {
        launches.values().removeIf(launch -> tick(server, launch));
    }

    private static boolean tick(StrategosServer server, Launch launch) {
        MatchRuntime rt = launch.match;
        ServerPlayer owner = launch.owner;
        UUID player = owner.getUUID();
        if (server.matches().get(rt.id()) != rt) return true;
        if (owner.hasDisconnected() || !currentPlayer(server, player, owner)) {
            dispose(server, rt);
            return true;
        }
        if (rt.lifecycle() == MatchLifecycle.FAULTED) {
            fail(server, launch);
            return true;
        }
        if (launch.admitted) {
            MatchRegistry.Seat seat = server.matches().seatOf(player);
            if (seat != null && seat.match() == rt) return false;
            dispose(server, rt);
            return true;
        }
        if (rt.lifecycle() == MatchLifecycle.PREPARING || rt.lifecycle() == MatchLifecycle.READY) {
            MapImporter importer = rt.importer();
            if (importer != null && server.server().getTickCount() % 10 == 0) {
                int percent = (int) Math.floor(importer.progress() * 100);
                owner.displayClientMessage(Component.translatable("strategos.tutorial.preparing", percent), true);
            }
            return false;
        }
        if (rt.lifecycle() != MatchLifecycle.RUNNING || server.matches().occupiesMatchStart(player)) {
            fail(server, launch);
            return true;
        }
        try {
            server.matches().join(rt, player, COMMANDER);
            server.commanders().enter(owner, rt);
            aimAtOpening(launch);
            server.net().joined(rt, owner, COMMANDER);
            server.net().send(new Audience.Player(owner), new TutorialStartPayload(rt.id()));
            launch.admitted = true;
            return false;
        } catch (RuntimeException failure) {
            LOG.warn("Unable to admit the commander to tutorial {}", rt.id(), failure);
            fail(server, launch);
            return true;
        }
    }

    private static void aimAtOpening(Launch launch) {
        var origin = launch.match.space().origin();
        StartSlot opening = launch.opening;
        // Face east and look down just behind the civic centre and infantry.
        launch.owner.connection.teleport(
                origin.getX() + opening.x() - 12.0,
                origin.getY() + opening.y() + 26.0,
                origin.getZ() + opening.z() + 3.0,
                270f,
                55f);
    }

    public void shutdown(StrategosServer server) {
        for (Launch launch : launches.values()) dispose(server, launch.match);
        launches.clear();
    }

    private static void fail(StrategosServer server, Launch launch) {
        dispose(server, launch.match);
        launch.owner.sendSystemMessage(Component.translatable("strategos.tutorial.start_failed"));
    }

    private static void dispose(StrategosServer server, MatchRuntime rt) {
        if (server.matches().get(rt.id()) == rt) server.matches().dispose(rt.id());
    }
}
