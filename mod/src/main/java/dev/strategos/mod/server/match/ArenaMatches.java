package dev.strategos.mod.server.match;

import dev.strategos.core.content.MapManifest;
import dev.strategos.mod.server.content.MapPackageLoader;
import dev.strategos.mod.server.world.ArenaPolicy;
import dev.strategos.mod.server.world.ArenaWorld;
import net.minecraft.resources.ResourceLocation;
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

    /**
     * A match on map package {@code map} in the next slot: the map's size, its band from its {@code minY}, its units
     * standing at its first start slot until movement follows the terrain (M1 T9).
     */
    static MatchRuntime create(
            MatchRegistry registry, MinecraftServer server, ResourceLocation map, MatchOptions options) {
        requireArena(server);
        MapManifest m;
        try {
            m = MapPackageLoader.manifest(server, map);
        } catch (IllegalArgumentException e) {
            throw new MatchRefusedException(String.valueOf(e.getMessage()));
        }
        int slot = registry.allocateArenaSlot();
        MatchSpace space = ArenaPolicy.slotSpace(slot, m.sizeX(), m.sizeZ(), m.minY(), m.minY() + m.height() - 1);
        double floor =
                m.minY() + (m.startSlots().isEmpty() ? 0 : m.startSlots().get(0).y());
        return registry.create(server.overworld(), space, options.withMap(map, floor));
    }

    private static void requireArena(MinecraftServer server) {
        if (!ArenaWorld.isArena(server)) {
            throw new MatchRefusedException("this world is not a Strategos arena");
        }
    }
}
