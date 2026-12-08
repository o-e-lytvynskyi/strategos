package dev.strategos.mod.server.match;

import dev.strategos.mod.server.world.ArenaPolicy;
import dev.strategos.mod.server.world.ArenaWorld;
import net.minecraft.server.MinecraftServer;

/** Matches in an arena world's slots (04 §3.1): the arena's half of {@link MatchRegistry#createInArena}, out of it. */
final class ArenaMatches {
    private ArenaMatches() {}

    /** A RUNNING match of {@code sizeX} x {@code sizeZ} in the next slot; refused outside an arena world. */
    static MatchRuntime create(
            MatchRegistry registry, MinecraftServer server, int sizeX, int sizeZ, MatchOptions options) {
        requireArena(server);
        int slot = registry.allocateArenaSlot();
        return registry.create(server.overworld(), ArenaPolicy.slotSpace(slot, sizeX, sizeZ), options);
    }

    private static void requireArena(MinecraftServer server) {
        if (!ArenaWorld.isArena(server)) {
            throw new MatchRefusedException("this world is not a Strategos arena");
        }
    }
}
