package net.minecraft.server.level;

import net.minecraft.world.level.Level;

/** A same-named stub for M13 T7's fixtures. */
public class ServerLevel extends Level {
    public ServerChunkCache getChunkSource() {
        return new ServerChunkCache();
    }
}
