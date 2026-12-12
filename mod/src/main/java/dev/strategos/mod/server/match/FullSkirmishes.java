package dev.strategos.mod.server.match;

import com.google.gson.JsonParseException;
import dev.strategos.core.content.Scenario;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.Command;
import dev.strategos.core.protocol.FullSetup;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.sim.FullSetupPlan;
import dev.strategos.core.sim.MatchLifecycle;
import dev.strategos.core.sim.MatchRules;
import dev.strategos.core.sim.PlayRules;
import dev.strategos.mod.StrategosServer;
import dev.strategos.mod.server.content.AiProfiles;
import dev.strategos.mod.server.content.GeneratedMapPackage;
import dev.strategos.mod.server.content.MapPackage;
import dev.strategos.mod.server.content.MapPackageLoader;
import dev.strategos.mod.server.content.Scenarios;
import dev.strategos.mod.server.jobs.MapGenerationJobs;
import dev.strategos.mod.server.net.IngressReason;
import dev.strategos.mod.server.world.ArenaWorld;
import dev.strategos.mod.server.world.BlockClassTable;
import dev.strategos.mod.server.world.MaterialTable;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** One transient solo launch. The executor only builds a package; the server tick owns publication and seating. */
public final class FullSkirmishes {
    /** Production places the match in the arena; GameTests can supply an isolated space. */
    @FunctionalInterface
    public interface Placer {
        MatchRuntime place(
                MapPackage map,
                FullSetupPlan plan,
                List<Command> commands,
                BlockClassTable classes,
                MaterialTable materials);
    }

    private record Queued(
            UUID sender,
            FullSetupPlan plan,
            TemplateSet templates,
            @Nullable Scenario scenario,
            FullSetupPlan.AiScripts scripts,
            BlockClassTable classes,
            MaterialTable materials,
            Future<MapPackage> map,
            Placer placer) {}

    private record Importing(UUID sender, MatchRuntime match) {}

    private static final Logger LOG = LoggerFactory.getLogger(FullSkirmishes.class);

    private final MapGenerationJobs generation = new MapGenerationJobs();

    private @Nullable Queued queued;
    private @Nullable Importing importing;

    public boolean pending() {
        return queued != null || importing != null;
    }

    public void start(StrategosServer server, FullSetup setup, ServerPlayer player) {
        requireAvailable(server, player);
        if (!ArenaWorld.isArena(server.server())) {
            throw new MatchRefusedException("this world is not a Strategos arena");
        }
        queue(server, setup, player.getUUID(), server.matches()::createConfiguredInArena);
    }

    public void start(StrategosServer server, FullSetup setup, ServerPlayer player, Placer placer) {
        requireAvailable(server, player);
        queue(server, setup, player.getUUID(), placer);
    }

    private void requireAvailable(StrategosServer server, ServerPlayer player) {
        if (pending()
                || server.matches().occupiesMatchStart(player.getUUID())
                || server.tutorials().pending(player.getUUID())) {
            throw new MatchRefusedException("a skirmish or match is already active");
        }
        if (generation.isShutdown()) {
            throw new MatchRefusedException("the server is stopping");
        }
        server.lobby().requireSoloStartAllowed();
    }

    private void queue(StrategosServer server, FullSetup setup, UUID sender, Placer placer) {
        try {
            TemplateSet templates = server.templates().set();
            FullSetupPlan plan = FullSetupPlan.create(
                    setup,
                    MatchRules.DEFAULTS
                            .withEconomy(server.economy())
                            .withPlay(PlayRules.DEFAULTS
                                    .withVictoryRules(server.victoryRules())
                                    .withTerritoryRules(server.territoryRules())),
                    templates);
            ResourceLocation base = ResourceLocation.parse(setup.base().map());
            ResourceLocation scenarioId = Skirmishes.scenarioFor(server, base);
            Scenario scenario = scenarioId == null ? null : Scenarios.load(server.server(), scenarioId);
            FullSetupPlan.AiScripts scripts = pinScripts(server, setup, plan, templates);
            BlockClassTable classes = server.blockClasses();
            MaterialTable materials = server.materials();

            Future<MapPackage> map;
            if (plan.generation().isPresent()) {
                var request = plan.generation().orElseThrow();
                if (scenario != null) {
                    scenario = generatedScenario(
                            scenario, "strategos:generated/" + request.script().id(), setup);
                }
                var preparation = GeneratedMapPackage.prepare(
                        request, templates, classes, materials, plan.rules().economy());
                map = generation.submit(preparation::build);
            } else {
                map = CompletableFuture.completedFuture(MapPackageLoader.load(server.server(), base));
            }
            queued = new Queued(sender, plan, templates, scenario, scripts, classes, materials, map, placer);
        } catch (IllegalArgumentException | JsonParseException invalid) {
            LOG.warn("Invalid full setup for {}: {}", sender, invalid.toString());
            throw new MatchRefusedException("the setup or selected content is invalid");
        } catch (RejectedExecutionException busy) {
            throw new MatchRefusedException("map generation is busy");
        }
    }

    /** Authored resource grants can carry over; civ kits place armies on the new starts and population supplies nodes. */
    private static Scenario generatedScenario(Scenario authored, String map, FullSetup setup) {
        if (authored.slots().size() < setup.players()) {
            throw new IllegalArgumentException("starter scenario has too few slots");
        }
        List<Scenario.Slot> slots = new ArrayList<>(setup.players());
        for (int faction = 0; faction < setup.players(); faction++) {
            Scenario.Slot source = authored.slots().get(faction);
            slots.add(new Scenario.Slot("human", source.resources(), List.of(), source.civ(), true));
        }
        return new Scenario(map, authored.victory(), slots, authored.script());
    }

    private static FullSetupPlan.AiScripts pinScripts(
            StrategosServer server, FullSetup setup, FullSetupPlan plan, TemplateSet templates) {
        var resources = server.server().getResourceManager();
        FullSetupPlan.AiScripts load = FullSetupPlan.levelScripts(
                templates, (profile, personality) -> AiProfiles.compose(resources, profile, templates, personality));
        List<String> scripts = new ArrayList<>(setup.ai().size());
        for (int slot = 1; slot < setup.players(); slot++) {
            try {
                scripts.add(load.resolve(slot, plan.civs().get(slot), setup.ai().get(slot - 1)));
            } catch (IllegalArgumentException invalid) {
                throw new MatchRefusedException("computer slot " + (slot + 1) + ": " + invalid.getMessage());
            }
        }
        List<String> captured = List.copyOf(scripts);
        return (slot, civ, choice) -> captured.get(slot - 1);
    }

    public void tick(StrategosServer server) {
        Queued request = queued;
        if (request != null) {
            tickQueued(server, request);
        }
        Importing launch = importing;
        if (launch != null) {
            tickImporting(server, launch);
        }
    }

    private void tickQueued(StrategosServer server, Queued request) {
        ServerPlayer player = online(server, request.sender());
        if (player == null) {
            cancelQueued(request);
            return;
        }
        if (request.map().state() == Future.State.RUNNING) {
            if (server.server().getTickCount() % 10 == 0) {
                player.displayClientMessage(Component.translatable("strategos.skirmish.generating"), true);
            }
            return;
        }
        queued = null;
        try {
            server.lobby().requireSoloStartAllowed();
            requireUnseated(server, player);
            if (server.tutorials().pending(player.getUUID())) {
                throw new MatchRefusedException("a tutorial is already being prepared");
            }
            if (!server.templates().set().version().equals(request.plan().templateSetHash())) {
                throw new MatchRefusedException("templates changed while the map was being prepared");
            }
            if (request.map().state() == Future.State.FAILED) {
                LOG.warn(
                        "Map generation failed for {}",
                        request.sender(),
                        request.map().exceptionNow());
                throw new MatchRefusedException("the generated map failed its checks");
            }
            MapPackage map = request.map().resultNow();
            List<Command> commands =
                    request.plan().commands(request.scenario(), map.manifest(), request.templates(), request.scripts());
            MatchRuntime match =
                    request.placer().place(map, request.plan(), commands, request.classes(), request.materials());
            Importing launch = new Importing(request.sender(), match);
            importing = launch;
            try {
                var data = match.data();
                if (data != null) data.beginLobbyLaunch();
            } catch (RuntimeException failure) {
                discard(server, launch);
                throw failure;
            }
        } catch (MatchRefusedException refused) {
            refuse(server, player, refused.getMessage());
        } catch (RuntimeException failure) {
            LOG.warn("Full skirmish could not start for {}", request.sender(), failure);
            refuse(server, player, "the setup or selected content is invalid");
        }
    }

    private void tickImporting(StrategosServer server, Importing launch) {
        ServerPlayer player = online(server, launch.sender());
        MatchRuntime match = launch.match();
        try {
            if (player == null) {
                discard(server, launch);
                return;
            }
            requireUnseated(server, player);
            if (match.lifecycle() == MatchLifecycle.PREPARING) {
                MapImporter importer = match.importer();
                if (importer != null && server.server().getTickCount() % 10 == 0) {
                    int percent = (int) Math.floor(100 * importer.progress());
                    player.displayClientMessage(Component.translatable("strategos.skirmish.preparing", percent), true);
                }
                return;
            }
            if (match.lifecycle() != MatchLifecycle.RUNNING) {
                throw new MatchRefusedException("the configured match failed to prepare");
            }
            PlayerSlot slot = new PlayerSlot(0);
            server.matches().join(match, launch.sender(), slot);
            server.commanders().enter(player, match);
            aimAtOpening(player, match, slot);
            server.net().joined(match, player, slot);
            var data = match.data();
            if (data != null) data.completeLobbyLaunch();
            importing = null;
        } catch (RuntimeException failure) {
            LOG.warn("Full skirmish {} could not seat its sender", match.id(), failure);
            discard(server, launch);
            if (player != null) {
                refuse(server, player, "the configured match failed to prepare");
            }
        }
    }

    private static @Nullable ServerPlayer online(StrategosServer server, UUID sender) {
        ServerPlayer player = server.server().getPlayerList().getPlayer(sender);
        if (player == null || player.hasDisconnected()) {
            return null;
        }
        return player;
    }

    private static void aimAtOpening(ServerPlayer player, MatchRuntime match, PlayerSlot slot) {
        var core = match.core();
        if (core == null) throw new MatchRefusedException("the configured match has no simulation");
        var opening = core.queries().config().starts().get(slot.value());
        var origin = match.space().origin();
        // Use the tutorial's opening pose so the first RTS view includes the player's town.
        player.connection.teleport(
                origin.getX() + opening.x() - 12.0,
                origin.getY() + opening.y() + 26.0,
                origin.getZ() + opening.z() + 3.0,
                270f,
                55f);
    }

    private static void requireUnseated(StrategosServer server, ServerPlayer player) {
        if (server.matches().occupiesMatchStart(player.getUUID())) {
            throw new MatchRefusedException("you already play a match");
        }
        if (!server.server().isSingleplayerOwner(player.getGameProfile()) && !player.hasPermissions(2)) {
            throw new MatchRefusedException("only the host or an operator can start a skirmish");
        }
    }

    private void cancelQueued(Queued request) {
        queued = null;
        request.map().cancel(true);
        generation.purge();
    }

    private void discard(StrategosServer server, Importing launch) {
        importing = null;
        MatchRuntime match = launch.match();
        if (match.lifecycle() == MatchLifecycle.DISPOSED) {
            return;
        }
        try {
            MatchRegistry.Seat seat = server.matches().seatOf(launch.sender());
            if (seat != null && seat.match() == match) {
                server.net().discardQueued(launch.sender());
                server.replication().forget(launch.sender());
            }
            server.matches().dispose(match.id());
        } catch (RuntimeException failure) {
            LOG.error("Could not dispose unstarted full skirmish {}", match.id(), failure);
            match.fault(failure, "full skirmish cleanup");
        }
    }

    public static void refuse(StrategosServer server, ServerPlayer player, @Nullable String reason) {
        server.net().rejected(player, IngressReason.SKIRMISH_REFUSED);
        String message = reason == null ? "the configured match could not start" : reason;
        player.sendSystemMessage(Component.literal("[Strategos] skirmish refused: " + message));
    }

    /** Sealed before match persistence so the worker cannot outlive its opportunity to publish. */
    public void shutdown(StrategosServer server) {
        Queued request = queued;
        if (request != null) {
            cancelQueued(request);
        }
        generation.close();
        Importing launch = importing;
        if (launch != null) {
            discard(server, launch);
        }
    }
}
