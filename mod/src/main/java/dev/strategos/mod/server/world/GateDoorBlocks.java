package dev.strategos.mod.server.world;

import dev.strategos.core.shared.Handle;
import dev.strategos.core.shared.MatchId;
import dev.strategos.core.sim.build.GateDoor;
import dev.strategos.core.sim.world.WritePriority;
import dev.strategos.core.sim.world.WriteSite;
import dev.strategos.mod.server.match.MatchSpace;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.jspecify.annotations.Nullable;

/**
 * A gate's door blocks follow the core's door state (BLD-13, M9 spec §2.10): open while an allied unit is near,
 * shut otherwise, and turned to face along the wall's run (the blueprint is written unturned). The blocks are the
 * picture only: what may cross is the core's. A gate's blocks are read where they stand and written through the {@link
 * BlockWriter} only when they differ from what is wanted, and not again while that write waits in its queue; a block
 * that is not a fence gate yet (still building, or fallen) is left alone. A write asked for is remembered for {@value
 * #RETRY} passes, then asked again in case the cosmetic write was dropped; what a pass does not reach (a gate gone from
 * the doors) is forgotten. Server thread only.
 *
 * <p>The door block and its height come from the gate's template (BLD-14): palisade gates are fence gates two layers
 * high; a gate whose {@link GateDoor#block()} is a plain block (stone gates: iron bars, three layers) stands shut as that
 * block and is air while open, and is put back by what the world holds: a shut door fills the air cells of its bars, an open one empties the cells that hold a bar, and no other block is touched, so a player's block in a cell stays and nothing is kept in memory.
 */
public final class GateDoorBlocks {
    /** The gap between passes, in ticks. */
    public static final int EVERY = 4;

    /** How many passes a write is taken as still queued before it is asked for again. */
    static final int RETRY = 20;

    /** What was asked for a block, and the pass it was asked in; {@code seen} is the last pass that reached the block. */
    private static final class Asked {
        final BlockState want;
        final int since;
        int seen;

        Asked(BlockState want, int since) {
            this.want = want;
            this.since = since;
            this.seen = since;
        }
    }

    private final Long2ObjectOpenHashMap<Asked> asked = new Long2ObjectOpenHashMap<>();
    private final Map<String, Block> barriers = new HashMap<>(); // door block id -> its block, looked up once
    private final Set<String> unknownBarriers = new HashSet<>(); // ids that name no block: asked about once
    private int pass;

    /** One pass: every gate of {@code doors} brought to what the core says; the caller makes it every {@link #EVERY} ticks. */
    public void apply(ServerLevel level, MatchSpace space, MatchId match, List<GateDoor> doors, BlockWriter writer) {
        pass++;
        if (doors.isEmpty()) {
            asked.clear();
            return;
        }
        for (GateDoor door : doors) {
            Direction facing = door.rotation() % 2 == 0 ? Direction.NORTH : Direction.EAST;
            Block barrier = barrier(door.block());
            for (int column : door.columns()) {
                for (int layer = 0; layer < door.layers(); layer++) {
                    BlockPos pos = new BlockPos(
                            space.origin().getX() + (column >>> 16),
                            door.baseY() + layer,
                            space.origin().getZ() + (column & 0xFFFF));
                    BlockState now = BlockWriter.loadedState(level, pos);
                    if (now == null) {
                        continue; // its chunk is not loaded: the pass after the load asks again
                    }
                    BlockState want = barrier == null ? fenceGate(now, door, facing, pos) : barrier(now, door, barrier);
                    if (want == null) {
                        continue;
                    }
                    if (want.equals(now)) {
                        asked.remove(pos.asLong()); // it stands as wanted: a later change asks again
                    } else if (stale(pos.asLong(), want)) {
                        asked.put(pos.asLong(), new Asked(want, pass));
                        writer.enqueue(
                                level,
                                new WriteSite(match.value(), Handle.index(door.building())),
                                WritePriority.COSMETIC,
                                pos,
                                want,
                                door.building());
                    }
                }
            }
        }
        asked.values().removeIf(a -> a.seen != pass); // blocks of gates that are gone
    }

    /** What a fence gate at {@code pos} is to be, or null when the block is no fence gate (yet, or any more). */
    private @Nullable BlockState fenceGate(BlockState now, GateDoor door, Direction facing, BlockPos pos) {
        if (!(now.getBlock() instanceof FenceGateBlock)) {
            asked.remove(pos.asLong());
            return null;
        }
        return now.setValue(FenceGateBlock.OPEN, door.open()).setValue(FenceGateBlock.FACING, facing);
    }

    /** The door block {@code id} names, looked up once; null for fence gates (an empty id) or an id that is no block. */
    private @Nullable Block barrier(String id) {
        if (id.isEmpty()) {
            return null;
        }
        Block known = barriers.get(id);
        if (known != null || unknownBarriers.contains(id)) {
            return known;
        }
        Block found = BuiltInRegistries.BLOCK
                .getOptional(ResourceLocation.tryParse(id))
                .orElse(null);
        if (found == null) {
            unknownBarriers.add(id);
        } else {
            barriers.put(id, found);
        }
        return found;
    }

    /**
     * What a barrier cell is to be, read from the world alone so that nothing is lost with a runtime or a chunk: air
     * while the door is open (where a bar stands), the block while shut (where the cell is air); any other block, a
     * player's, is never touched. Null to leave the cell alone.
     */
    private static @Nullable BlockState barrier(BlockState now, GateDoor door, Block barrier) {
        if (door.open()) {
            return now.is(barrier) ? Blocks.AIR.defaultBlockState() : null;
        }
        return now.isAir() ? barrier.defaultBlockState() : null;
    }

    /** Whether {@code want} is to be asked for at {@code key} now: not asked yet, or asked {@value #RETRY} passes ago. */
    private boolean stale(long key, BlockState want) {
        Asked a = asked.get(key);
        if (a != null) {
            a.seen = pass;
        }
        return a == null || !a.want.equals(want) || pass - a.since >= RETRY;
    }
}
