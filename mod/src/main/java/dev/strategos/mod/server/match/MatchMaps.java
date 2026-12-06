package dev.strategos.mod.server.match;

import dev.strategos.core.content.MapManifest;
import dev.strategos.mod.server.content.MapPackage;
import dev.strategos.mod.server.content.MapPackageLoader;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;

/** The map package a match is created on (MAP-01), loaded and checked against its space. */
final class MatchMaps {
    private MatchMaps() {}

    /** The package, checked against the space: the same size, and a band as high as the map. */
    static MapPackage load(MinecraftServer server, ResourceLocation id, MatchSpace space) {
        MapPackage map;
        try {
            map = MapPackageLoader.load(server, id);
        } catch (IllegalArgumentException e) {
            throw new MatchRefusedException(String.valueOf(e.getMessage()));
        }
        MapManifest m = map.manifest();
        int height = space.maxY() - space.minY() + 1;
        if (m.sizeX() != space.sizeX() || m.sizeZ() != space.sizeZ() || m.height() != height) {
            throw new MatchRefusedException("map " + id + " is " + m.sizeX() + " x " + m.sizeZ() + " x " + m.height()
                    + ", the space " + space.sizeX() + " x " + space.sizeZ() + " x " + height);
        }
        return map;
    }
}
