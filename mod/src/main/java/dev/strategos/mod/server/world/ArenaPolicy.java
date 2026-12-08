package dev.strategos.mod.server.world;

import dev.strategos.core.shared.MatchId;
import dev.strategos.mod.server.match.MatchSource;
import dev.strategos.mod.server.match.MatchSpace;
import dev.strategos.mod.server.match.SlotAllocator;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;

/**
 * The assumptions that hold only in an arena world (04 §3.2), and for a match on a map package anywhere. There, every
 * match a player makes takes the next slot and force-loads its whole space; M1's later tasks add page prewarm, a body
 * for every unit, adventure mode, protection and the camera box. Any other world keeps M0's behaviour ({@link
 * RegionPolicy}), and M13's {@code OpenWorldPolicy} governs an open-world area.
 */
public final class ArenaPolicy implements SpacePolicy {
    public static final ArenaPolicy INSTANCE = new ArenaPolicy();

    /** The Y band of a match made in a slot without a map: the map's own band replaces it (MAP-01). */
    public static final int MIN_Y = 0;

    public static final int MAX_Y = 127;

    /** Where such a match's units stand. */
    public static final int FLOOR_Y = 64;

    private ArenaPolicy() {}

    @Override
    public boolean holdsTickets() {
        return true;
    }

    /** Every chunk of the space, and its border, is force-loaded (04 §3.4). */
    @Override
    public void prepare(ServerLevel level, MatchId id, MatchSpace space) {
        ArenaTickets.force(level, id, space);
    }

    @Override
    public void release(ServerLevel level, MatchId id, MatchSpace space) {
        ArenaTickets.release(level, id, space);
    }

    /** Whether the arena's rules govern a match: one a player made, in the overworld of an arena world. */
    public static boolean governs(MinecraftServer server, MatchSpace space, MatchSource source) {
        return source == MatchSource.GENERATED && space.level().equals(Level.OVERWORLD) && ArenaWorld.isArena(server);
    }

    /** Slot {@code slot}'s space of {@code sizeX} x {@code sizeZ} blocks over {@link #MIN_Y}..{@link #MAX_Y}. */
    public static MatchSpace slotSpace(int slot, int sizeX, int sizeZ) {
        return slotSpace(slot, sizeX, sizeZ, MIN_Y, MAX_Y);
    }

    /** Slot {@code slot}'s space over a map's own band, {@code minY}..{@code maxY}. */
    public static MatchSpace slotSpace(int slot, int sizeX, int sizeZ, int minY, int maxY) {
        return new MatchSpace(
                Level.OVERWORLD, new BlockPos(SlotAllocator.originX(slot), minY, 0), sizeX, sizeZ, minY, maxY);
    }
}
