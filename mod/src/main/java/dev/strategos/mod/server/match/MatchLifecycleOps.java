package dev.strategos.mod.server.match;

import dev.strategos.core.content.MapPopulation;
import dev.strategos.core.shared.MatchId;
import dev.strategos.core.sim.MatchCore;
import dev.strategos.core.sim.MatchLifecycle;
import dev.strategos.mod.server.area.AreaRegistry;
import dev.strategos.mod.server.match.MatchRuntime.InitialTerrain;
import dev.strategos.mod.server.world.SpacePolicy;
import dev.strategos.mod.server.world.WorldReconciler;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

/**
 * Preparing, stepping, pausing, resuming, ending, disposing, unloading and chunk-load reconciliation for matches in
 * {@link MatchRegistry}.
 */
final class MatchLifecycleOps {
    private MatchLifecycleOps() {}

    /** Every page of the match captured now, built and published on its next tick (PATH-15: prewarm at prepare). */
    static InitialTerrain captureInitialTerrain(MatchRegistry registry) {
        return new InitialTerrain(
                registry.blockClasses().get(), registry.materials().get());
    }

    static void prewarm(MatchRegistry registry, ServerLevel level, MatchRuntime rt, InitialTerrain terrain) {
        rt.pages().prewarm(level, rt.tick() + 1, terrain.classes(), terrain.materials(), registry.jobs());
    }

    /** {@code /strategos nav rebuild}: every page captured again now and published on the match's next tick. */
    static void rebuildPages(MatchRegistry registry, MatchRuntime rt) {
        ServerLevel level = registry.server().getLevel(rt.space().level());
        if (level == null) {
            throw new MatchRefusedException(rt.id() + "'s level is not loaded");
        }
        if (rt.lifecycle() == MatchLifecycle.PREPARING) {
            throw new MatchRefusedException(rt.id() + " is still preparing its terrain");
        }
        prewarm(registry, level, rt, captureInitialTerrain(registry));
    }

    /** The matches still importing their map or processing launch inputs. */
    static List<MatchRuntime> preparing(MatchRegistry registry) {
        List<MatchRuntime> list = new ArrayList<>();
        for (MatchRuntime rt : registry.matchesMap().values()) {
            if (rt.lifecycle() == MatchLifecycle.PREPARING) {
                list.add(rt);
            }
        }
        return list;
    }

    /** Advance the import or process one budgeted startup step, then release the completed match. */
    static void stepPreparing(MatchRegistry registry, MatchRuntime rt) {
        if (rt.lifecycle() != MatchLifecycle.PREPARING) {
            return;
        }
        ServerLevel level = registry.server().getLevel(rt.space().level());
        if (level == null) {
            throw new IllegalStateException(rt.id() + "'s level is not loaded for startup");
        }
        MapImporter importer = rt.importer();
        if (importer != null) {
            if (!importer.step()) {
                return;
            }
            InitialTerrain terrain = rt.finishImport();
            rt.imported(importer.hash(), importer.millis());
            String expected = importer.map().manifest().terrainHash();
            if (!expected.equals(importer.hash())) {
                rt.fault(
                        new IllegalStateException("the imported terrain hashes to " + importer.hash()
                                + ", the manifest of " + rt.map() + " says " + expected),
                        "import");
                return;
            }
            rt.log().info(rt.tick(), "map {} imported in {} ms", String.valueOf(rt.map()), importer.millis());
            rt.captureFogTerrain(level);
            prewarm(registry, level, rt, terrain);
            MapPopulation population = importer.map().manifest().population();
            if (rt.needsStartupStep(population)) {
                try {
                    rt.beginStartup(level, population);
                } catch (RuntimeException failure) {
                    faultStartup(rt, failure);
                }
                return;
            }
        } else if (rt.hasPendingStartup()) {
            try {
                rt.continueStartup(level);
            } catch (RuntimeException failure) {
                faultStartup(rt, failure);
            }
            return;
        }

        // Only release on a server tick that has not already stepped the core in PREPARING.
        registry.persistence().updateMinimumSnapshotTick(rt);
        rt.transition(MatchLifecycle.READY);
        rt.transition(MatchLifecycle.RUNNING);
    }

    /** The match's space policy: an arena match, or one on a map, holds tickets over its whole space (M13 T3). */
    static SpacePolicy spacePolicy(MinecraftServer server, MatchRuntime rt) {
        return SpacePolicy.of(server, rt.space(), rt.source(), rt.map() != null);
    }

    private static void faultStartup(MatchRuntime rt, RuntimeException failure) {
        rt.log().error(rt.tick(), "map " + rt.map() + " startup failed", failure);
        rt.fault(failure, "startup");
    }

    /**
     * Chunk {@code (chunkX, chunkZ)} loaded in {@code level}: ticketless matches covering it reconcile their claims in
     * that chunk and mark its overlapping pages for re-capture under the existing budget (M13 §2.5, PATH-13). Arena
     * matches hold tickets and never unload, so they are skipped.
     */
    static void onChunkLoad(MatchRegistry registry, ServerLevel level, int chunkX, int chunkZ) {
        MatchRegionIndex index = registry.regionsMap().get(level.dimension());
        if (index == null) {
            return;
        }
        int[] ids = index.inChunk(chunkX, chunkZ);
        if (ids == null) {
            return;
        }
        for (int id : ids) {
            MatchRuntime rt = registry.matchesMap().get(id);
            if (rt == null || spacePolicy(registry.server(), rt).holdsTickets()) {
                continue;
            }
            MatchLifecycle lifecycle = rt.lifecycle();
            if (lifecycle != MatchLifecycle.RUNNING && lifecycle != MatchLifecycle.PAUSED) {
                continue;
            }
            MatchCore core = rt.core();
            if (core != null) {
                WorldReconciler.reconcileChunk(registry.writer(), level, rt, core, chunkX, chunkZ);
            }
            rt.pages().chunkLoaded(chunkX, chunkZ, rt.tick());
        }
    }

    static void pause(MatchRegistry registry, MatchId id) {
        MatchRuntime rt = registry.require(id);
        rt.transition(MatchLifecycle.PAUSED);
        rt.releaseFollowTickets(); // a paused match wants no page
        ServerLevel level = registry.server().getLevel(rt.space().level());
        if (level != null && !registry.settings().leakTickets()) {
            spacePolicy(registry.server(), rt).onPause(level, id, rt.space());
        }
    }

    static void resume(MatchRegistry registry, MatchId id) {
        MatchRuntime rt = registry.require(id);
        rt.transition(MatchLifecycle.RUNNING);
        ServerLevel level = registry.server().getLevel(rt.space().level());
        if (level != null) {
            spacePolicy(registry.server(), rt).onResume(level, id, rt.space());
        }
    }

    /** The match is over (MATCH-01): it steps no more and takes no commands; its world stays until it is disposed. */
    static void end(MatchRegistry registry, MatchId id) {
        MatchRuntime rt = registry.require(id);
        if (rt.lifecycle().canTransitionTo(MatchLifecycle.ENDED)) {
            rt.transition(MatchLifecycle.ENDED);
        }
        rt.releaseFollowTickets(); // an ended match steps no more
        ServerLevel level = registry.server().getLevel(rt.space().level());
        if (level != null && !registry.settings().leakTickets()) {
            spacePolicy(registry.server(), rt).onPause(level, id, rt.space());
        }
        normalPace(registry.server());
    }

    /** In singleplayer, a match's game speed (MATCH-05) is the server's tick rate: once it is over, back to 20. */
    private static void normalPace(MinecraftServer server) {
        if (server.isSingleplayer() && server.tickRateManager().tickrate() != 20) {
            server.tickRateManager().setTickRate(20);
        }
    }

    /**
     * Ends the match for good: its bodies are discarded, its region freed, its waiting block writes dropped and its
     * blocks unprotected, its chunk tickets released, its record and blob file removed.
     */
    static void dispose(MatchRegistry registry, MatchId id) {
        MatchRuntime rt = registry.require(id);
        registry.persistence().writeJournal(rt);
        if (rt.lifecycle().canTransitionTo(MatchLifecycle.ENDED)) {
            rt.transition(MatchLifecycle.ENDED);
        } else if (rt.lifecycle() == MatchLifecycle.PREPARING || rt.lifecycle() == MatchLifecycle.READY) {
            rt.fault(new IllegalStateException("disposed before it started"), "dispose"); // no direct way to DISPOSED
        }
        rt.clearImport();
        rt.transition(MatchLifecycle.DISPOSED);
        rt.releaseFollowTickets();
        normalPace(registry.server());
        registry.drop(rt);
        if (rt.persistent()) {
            registry.persistence().forget(rt);
        }
        ServerLevel level = registry.server().getLevel(rt.space().level());
        if (level != null) {
            registry.writer().forget(level, id.value());
            if (!registry.settings().leakTickets()) {
                spacePolicy(registry.server(), rt).release(level, id, rt.space());
            }
        }
        Integer areaId = rt.areaId();
        AreaRegistry areas = registry.areas();
        if (areaId != null && areas != null) {
            areas.markReadyAfterMatch(areaId);
        }
    }

    /** Disposes the match currently running on {@code areaId}, if any; used by {@code AreaRegistry#release}. */
    static void disposeAreaMatch(MatchRegistry registry, int areaId) {
        for (MatchRuntime rt : registry.all()) {
            if (Integer.valueOf(areaId).equals(rt.areaId())) {
                dispose(registry, rt.id());
            }
        }
    }

    /** Disposes every match of {@code level} made by {@code source}: a GameTest batch's cleanup. */
    static void disposeAll(MatchRegistry registry, ServerLevel level, MatchSource source) {
        for (MatchRuntime rt : registry.all()) {
            if (rt.source() == source && rt.space().level().equals(level.dimension())) {
                dispose(registry, rt.id());
            }
        }
    }

    /** A test hook: drops the runtime and its bodies as a server stop does, keeping its record and blob. */
    static void unload(MatchRegistry registry, MatchId id) {
        MatchRuntime rt = registry.require(id);
        registry.persistence().writeJournal(rt);
        registry.drop(rt);
    }
}
