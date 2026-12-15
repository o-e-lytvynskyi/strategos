package dev.strategos.mod.server.world;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import dev.strategos.core.protocol.FxKind;
import dev.strategos.core.sim.WorldEffect;
import dev.strategos.core.sim.world.WritePriority;
import dev.strategos.core.sim.world.WriteScheduler;
import dev.strategos.core.sim.world.WriteSite;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.village.poi.PoiTypes;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The only writer of blocks (rule B7, ADR-0021, BLD-15): every block Strategos places or removes goes through here.
 * Writes wait in one {@link WriteScheduler} per level and leave in its order:
 *
 * <ul>
 *   <li>one budget per server tick, shared by every level where a match runs ({@code writerBudget}, 64); a level
 *       where none runs writes under {@code importBudget} instead, outside the shared budget (MAP-01);
 *   <li>sites take turns, each writing in a burst at most every 4 ticks; inside a site, priorities, then arrival.
 * </ul>
 *
 * Each write uses {@code UPDATE_CLIENTS | UPDATE_KNOWN_SHAPE} (Block.java:78, 81), so neighbours do not cascade, with
 * {@link OwnWrite} set, and keeps the {@link ProtectedBlockIndex} in step. A site whose queue empties gets one
 * shape-update pass over the outside of what it wrote, except for {@code IMPORT} writes: a map's tiles hold their final
 * states, and a pass at a tile's edge would change them (leaves recount their distance on the tick it schedules).
 * Server thread only.
 */
public final class BlockWriter {
    public static final int FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
    private static final Logger LOG = LoggerFactory.getLogger(BlockWriter.class);
    private static final int MAX_UNKNOWN_STATES = 256;

    private int budget;
    private final int importBudget;
    private final Map<ResourceKey<Level>, LevelWrites> levels = new HashMap<>();
    private final Map<String, BlockState> states = new HashMap<>();
    private final Set<String> unknownStates = new HashSet<>();
    private final OwnWrite ownWrite = new OwnWrite();
    private final ChunkSectionWriter sections = new ChunkSectionWriter();
    private int left;
    private long placements;
    private long nanos;
    private @Nullable Observer observer;

    /** Sees every write right after its {@code setBlock}, inside the same {@link OwnWrite}; for GameTests. */
    @FunctionalInterface
    public interface Observer {
        void wrote(ServerLevel level, long tick, WriteSite site, BlockPos pos, BlockState state);
    }

    /** Cell counts from one {@link #writeChunk} pass: direct section writes and queued per-block writes. */
    record ChunkWriteCounts(int sectionCells, int perBlockCells) {
        int total() {
            return sectionCells + perBlockCells;
        }
    }

    /** Receiver for bulk chunk-section writes inside {@link #writeChunk}. */
    @FunctionalInterface
    public interface ChunkTarget {
        void set(int localX, int worldY, int localZ, BlockState state);
    }

    /** A write waiting: where, what, who protects it (0 for nobody), whether the shape pass covers it, its priority. */
    record Pending(
            BlockPos pos,
            BlockState state,
            int owner,
            boolean shaped,
            WritePriority priority,
            @Nullable TreasureWriteGuard marker) {}

    /** A write waiting in the per-chunk queue for an unloaded chunk, paired with its site. */
    record Deferred(WriteSite site, Pending pending) {}

    /**
     * A properties-only effect (ECO-05: a crop's {@code [age=2]}) on a block of an unloaded chunk: what the match
     * wanted there, applied to whatever block stands there when the chunk loads.
     */
    record DeferredProperties(WriteSite site, WritePriority priority, int owner, BlockPos pos, String text) {}

    /** The most properties-only effects waiting for unloaded chunks in one level; a further block's is dropped. */
    static final int PROPERTY_CAP = 4096;

    /**
     * A write the match's viewers see and hear (AUD-04): a block broken (a node's removal, a building's collapse) or
     * placed (construction), with the state that went or came, by its id.
     */
    public record Written(BlockPos pos, FxKind kind, int stateId) {}

    /** One level's queue, deferred unloaded-chunk queue, protected blocks, and what each site wrote since its last shape pass. */
    static final class LevelWrites {
        final WriteScheduler<Pending> scheduler = new WriteScheduler<>();
        final ChunkWriteQueue<Deferred> deferred = new ChunkWriteQueue<>();
        final ChunkWriteQueue<DeferredProperties> properties = new ChunkWriteQueue<>();
        final ProtectedBlockIndex protectedBlocks = new ProtectedBlockIndex();
        final Map<WriteSite, LongOpenHashSet> written = new HashMap<>();
        final Map<Integer, List<Written>> fx = new TreeMap<>();
        boolean markerQueued;
    }

    public BlockWriter(int budget, int importBudget) {
        this.budget = budget;
        this.importBudget = importBudget;
        this.left = budget;
    }

    public void enqueue(
            ServerLevel level, WriteSite site, WritePriority priority, BlockPos pos, BlockState state, int owner) {
        boolean loaded = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4) != null;
        enqueue(writesOf(level), loaded, site, priority, pos, state, owner);
    }

    static LevelWrites newLevelWrites() {
        return new LevelWrites();
    }

    void enqueue(
            LevelWrites writes,
            boolean chunkLoaded,
            WriteSite site,
            WritePriority priority,
            BlockPos pos,
            BlockState state,
            int owner) {
        Pending write = new Pending(pos.immutable(), state, owner, priority != WritePriority.IMPORT, priority, null);
        if (chunkLoaded) {
            writes.scheduler.enqueue(site, priority, write);
        } else {
            writes.deferred.enqueue(site.match(), write.pos(), new Deferred(site, write));
        }
    }

    /**
     * Keeps a properties-only effect for the unloaded chunk of {@code pos}: the last one per block, at most {@link
     * #PROPERTY_CAP} blocks a level (a further block's is dropped, returning false). It is applied, through the normal
     * budgeted write path, when the chunk loads ({@link #onChunkLoad}); a match's end or release drops it.
     */
    public boolean enqueueProperties(
            ServerLevel level, WriteSite site, WritePriority priority, BlockPos pos, String text, int owner) {
        return enqueueProperties(writesOf(level), site, priority, pos, text, owner);
    }

    boolean enqueueProperties(
            LevelWrites writes, WriteSite site, WritePriority priority, BlockPos pos, String text, int owner) {
        if (writes.properties.pending() >= PROPERTY_CAP && !writes.properties.contains(pos)) {
            return false;
        }
        BlockPos at = pos.immutable();
        writes.properties.enqueue(site.match(), at, new DeferredProperties(site, priority, owner, at, text));
        return true;
    }

    /**
     * Moves any writes waiting on the chunk into the normal budgeted write path (M13 §2.5), and the properties-only
     * effects kept for it onto the blocks now standing there.
     */
    public void onChunkLoad(ServerLevel level, ChunkAccess chunk) {
        LevelWrites writes = levels.get(level.dimension());
        if (writes != null) {
            ChunkPos at = chunk.getPos();
            onChunkLoad(writes, at.x, at.z, chunk::getBlockState);
        }
    }

    void onChunkLoad(LevelWrites writes, int chunkX, int chunkZ, Function<BlockPos, BlockState> stateAt) {
        onChunkLoad(writes, chunkX, chunkZ);
        writes.properties.drainChunk(chunkX, chunkZ, d -> {
            BlockState state = withProperties(stateAt.apply(d.pos()), d.text());
            if (state != null) { // properties the block standing there lacks: someone replaced it
                writes.scheduler.enqueue(
                        d.site(),
                        d.priority(),
                        new Pending(
                                d.pos(), state, d.owner(), d.priority() != WritePriority.IMPORT, d.priority(), null));
            }
        });
    }

    void onChunkLoad(LevelWrites writes, int chunkX, int chunkZ) {
        writes.deferred.drainChunk(
                chunkX,
                chunkZ,
                d -> writes.scheduler.enqueue(d.site(), d.pending().priority(), d.pending()));
    }

    /** A deferred neutral marker. The active predicate always reads the match's current completed state. */
    public void enqueueMarker(
            ServerLevel level,
            WriteSite site,
            BlockPos pos,
            BlockState target,
            WorldEffect.Marker marker,
            BooleanSupplier active) {
        BlockState expected = tryState(marker.block());
        if (expected == null) {
            return;
        }
        boolean removal = target.isAir();
        int owner = TreasureWriteGuard.ownerFor(marker.id());
        var guard = new TreasureWriteGuard(owner, expected, removal, active);
        var writes = writesOf(level);
        writes.markerQueued = true;
        writes.scheduler.enqueue(
                site,
                WritePriority.COSMETIC,
                new Pending(pos.immutable(), target, removal ? 0 : owner, true, WritePriority.COSMETIC, guard));
    }

    /** A block state written as Minecraft prints it, such as {@code minecraft:oak_stairs[facing=east]}; cached. */
    public BlockState state(String text) {
        BlockState cached = states.get(text);
        if (cached != null) {
            return cached;
        }
        try {
            BlockState parsed = BlockStateParser.parseForBlock(BuiltInRegistries.BLOCK.asLookup(), text, false)
                    .blockState();
            states.put(text, parsed);
            return parsed;
        } catch (CommandSyntaxException e) {
            throw new IllegalArgumentException("not a block state: " + text + " (" + e.getMessage() + ")", e);
        }
    }

    /** Like {@link #state(String)}, returning null and logging once when {@code text} is unknown or malformed. */
    public @Nullable BlockState tryState(String text) {
        BlockState cached = states.get(text);
        if (cached != null) {
            return cached;
        }
        if (unknownStates.contains(text)) {
            return null;
        }
        try {
            BlockState parsed = BlockStateParser.parseForBlock(BuiltInRegistries.BLOCK.asLookup(), text, false)
                    .blockState();
            states.put(text, parsed);
            return parsed;
        } catch (CommandSyntaxException e) {
            if (unknownStates.size() < MAX_UNKNOWN_STATES) {
                unknownStates.add(text);
            }
            LOG.warn("ignoring unknown or unparseable block state '{}': {}", text, e.getMessage());
            return null;
        }
    }

    /**
     * The block state at {@code pos} when its chunk is loaded, else null: {@code Level#getBlockState} loads the chunk
     * and waits for it (and runs other chunks' tasks meanwhile), which Strategos never does (PATH-13, M13 §2.5).
     */
    public static @Nullable BlockState loadedState(ServerLevel level, BlockPos pos) {
        LevelChunk chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        return chunk == null ? null : chunk.getBlockState(pos);
    }

    /**
     * {@code current} with the properties {@code text} names, {@code [age=2]} or {@code [age=2,facing=east]} (a
     * core's property-only effect, ECO-05); null when the block has no such property or value, or the text is malformed.
     */
    public static @Nullable BlockState withProperties(BlockState current, String text) {
        if (text.length() < 2 || text.charAt(0) != '[' || text.charAt(text.length() - 1) != ']') {
            return null;
        }
        BlockState out = current;
        for (String pair : text.substring(1, text.length() - 1).split(",", -1)) {
            int eq = pair.indexOf('=');
            if (eq <= 0) {
                return null;
            }
            Property<?> property = current.getBlock()
                    .getStateDefinition()
                    .getProperty(pair.substring(0, eq).trim());
            if (property == null) {
                return null;
            }
            BlockState next = with(out, property, pair.substring(eq + 1).trim());
            if (next == null) {
                return null;
            }
            out = next;
        }
        return out;
    }

    private static <T extends Comparable<T>> @Nullable BlockState with(
            BlockState state, Property<T> property, String value) {
        return property.getValue(value).map(v -> state.setValue(property, v)).orElse(null);
    }

    /** The placements a tick shares while a match runs. */
    public int budget() {
        return budget;
    }

    /** The cell work budget a map import gets per tick when no match in its level runs. */
    public int importBudget() {
        return importBudget;
    }

    /** Remaining work budget for map imports this tick: shared {@code left} while a match runs, else {@code importBudget}. */
    public int importWorkBudget(boolean matchRunning) {
        return matchRunning ? Math.max(0, left) : importBudget;
    }

    /** Deducts {@code work} cells from the shared tick budget when a match in the level runs. */
    public void spendImportWork(int work, boolean matchRunning) {
        if (matchRunning && work > 0) {
            left = Math.max(0, left - work);
        }
    }

    /** A new shared budget from the next tick on: a GameTest's, which shows the core's state never waits on it. */
    public void budget(int placements) {
        if (placements < 1) {
            throw new IllegalArgumentException("a writer budget of " + placements);
        }
        this.budget = placements;
    }

    /** At the start of each server tick: the shared budget refills. */
    public void startTick() {
        left = budget;
    }

    /**
     * Writes {@code level}'s share of tick {@code tick}: under the shared budget when a match there runs, under the
     * import budget otherwise.
     */
    public void flush(ServerLevel level, long tick, boolean matchRunning) {
        LevelWrites writes = levels.get(level.dimension());
        if (writes == null || writes.scheduler.pending() == 0) {
            return;
        }
        int allowed = matchRunning ? left : importBudget;
        int[] count = new int[1];
        List<WriteSite> emptied = drain(writes, tick, allowed, (site, w) -> {
            if (write(level, writes, tick, site, w)) {
                count[0]++;
            }
        });
        if (matchRunning) {
            left -= count[0];
        }
        if (writes.scheduler.pending() == 0) writes.markerQueued = false;
        for (WriteSite site : emptied) {
            shapePass(level, writes.written.remove(site));
        }
    }

    List<WriteSite> drain(LevelWrites writes, long tick, int allowed, BiConsumer<WriteSite, Pending> consumer) {
        return writes.scheduler.drain(tick, allowed, consumer);
    }

    private boolean write(ServerLevel level, LevelWrites writes, long tick, WriteSite site, Pending w) {
        LevelChunk chunk =
                level.getChunkSource().getChunkNow(w.pos().getX() >> 4, w.pos().getZ() >> 4);
        if (chunk == null) {
            writes.deferred.enqueue(site.match(), w.pos(), new Deferred(site, w));
            return false;
        }
        var guard = w.marker();
        if (guard != null
                && !guard.allows(
                        level,
                        w.pos(),
                        chunk.getBlockState(w.pos()),
                        site.match(),
                        writes.protectedBlocks.matchOf(w.pos()),
                        writes.protectedBlocks.owner(w.pos()))) {
            return false;
        }
        Observer o = observer;
        long start = System.nanoTime();
        if (site.match() != 0) {
            Written seen = seen(chunk.getBlockState(w.pos()), w);
            if (seen != null) {
                writes.fx.computeIfAbsent(site.match(), k -> new ArrayList<>()).add(seen);
            }
        }
        ownWrite.around(() -> {
            level.setBlock(w.pos(), w.state(), FLAGS);
            if (o != null) {
                o.wrote(level, tick, site, w.pos(), w.state());
            }
        });
        nanos += System.nanoTime() - start;
        placements++;
        if (w.owner() != 0 && !w.state().isAir() && site.match() != 0) {
            writes.protectedBlocks.protect(w.pos(), site.match(), w.owner());
        } else {
            writes.protectedBlocks.release(w.pos());
        }
        if (w.shaped()) {
            writes.written
                    .computeIfAbsent(site, k -> new LongOpenHashSet())
                    .add(w.pos().asLong());
        }
        return true;
    }

    /**
     * After a site's burst emptied its queue: the blocks it wrote that touch something it did not write update their
     * own shape, and their neighbours'. Inside the site the written states already connect.
     */
    private void shapePass(ServerLevel level, @Nullable LongOpenHashSet written) {
        if (written == null) {
            return;
        }
        BlockPos.MutableBlockPos neighbour = new BlockPos.MutableBlockPos();
        ownWrite.around(() -> written.forEach((long packed) -> {
            BlockPos pos = BlockPos.of(packed);
            boolean edge = false;
            for (Direction d : Direction.values()) {
                if (!written.contains(neighbour.setWithOffset(pos, d).asLong())) {
                    edge = true;
                    break;
                }
            }
            if (!edge) {
                return;
            }
            LevelChunk chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
            if (chunk == null || !neighbourChunksLoaded(level, pos)) {
                return;
            }
            BlockState state = chunk.getBlockState(pos);
            BlockState shaped = Block.updateFromNeighbourShapes(state, level, pos);
            if (!shaped.equals(state)) {
                level.setBlock(pos, shaped, Block.UPDATE_CLIENTS);
            }
            shaped.updateNeighbourShapes(level, pos, Block.UPDATE_CLIENTS);
        }));
    }

    private static boolean neighbourChunksLoaded(ServerLevel level, BlockPos pos) {
        int cx = pos.getX() >> 4;
        int cz = pos.getZ() >> 4;
        int lx = pos.getX() & 15;
        int lz = pos.getZ() & 15;
        if (lx == 0 && level.getChunkSource().getChunkNow(cx - 1, cz) == null) return false;
        if (lx == 15 && level.getChunkSource().getChunkNow(cx + 1, cz) == null) return false;
        if (lz == 0 && level.getChunkSource().getChunkNow(cx, cz - 1) == null) return false;
        return lz != 15 || level.getChunkSource().getChunkNow(cx, cz + 1) != null;
    }

    /** What a write shows: a removal by a node or a collapse breaks the block there, construction places one. */
    private static @Nullable Written seen(BlockState before, Pending w) {
        boolean removes = w.state().isAir() && !before.isAir();
        if (removes && (w.priority() == WritePriority.NODE_REMOVAL || w.priority() == WritePriority.DAMAGE_STAGE)) {
            return new Written(w.pos(), FxKind.BLOCK_BREAK, Block.getId(before));
        }
        if (!w.state().isAir() && w.priority() == WritePriority.CONSTRUCTION) {
            return new Written(w.pos(), FxKind.BLOCK_PLACE, Block.getId(w.state()));
        }
        return null;
    }

    /** The writes of {@code level} seen since the last call, by match id, ascending; the record is cleared. */
    public Map<Integer, List<Written>> takeWritten(ServerLevel level) {
        LevelWrites writes = levels.get(level.dimension());
        if (writes == null || writes.fx.isEmpty()) {
            return Map.of();
        }
        Map<Integer, List<Written>> out = new TreeMap<>(writes.fx);
        writes.fx.clear();
        return out;
    }

    /** A disposed match: its waiting writes are dropped and its blocks are no longer protected. */
    public void forget(ServerLevel level, int match) {
        forget(level.dimension(), match);
    }

    public void forget(ResourceKey<Level> dimension, int match) {
        LevelWrites writes = levels.get(dimension);
        if (writes == null) {
            return;
        }
        writes.scheduler.drop(match);
        writes.deferred.dropMatch(match);
        writes.properties.dropMatch(match);
        writes.protectedBlocks.releaseMatch(match);
        writes.written.keySet().removeIf(site -> site.match() == match);
        writes.fx.remove(match);
    }

    public OwnWrite ownWrite() {
        return ownWrite;
    }

    /**
     * Puts back a protected block something changed behind the writer's back (BLD-07's backstop): at once, outside the
     * budget, with the writer's flag set so the change router ignores it; skipped when its chunk is not loaded.
     */
    public void restore(ServerLevel level, BlockPos pos, BlockState state) {
        if (level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4) == null) {
            return;
        }
        ownWrite.around(() -> level.setBlock(pos, state, FLAGS));
    }

    public ProtectedBlockIndex protectedBlocks(ServerLevel level) {
        return protectedBlocks(level.dimension());
    }

    public ProtectedBlockIndex protectedBlocks(ResourceKey<Level> dimension) {
        return levels.computeIfAbsent(dimension, k -> new LevelWrites()).protectedBlocks;
    }

    /**
     * The states match {@code match}'s waiting writes will leave in the box from {@code min} to {@code max}
     * (inclusive), the last write of a position winning: what a page capture lays over the blocks it copies.
     */
    public Map<BlockPos, BlockState> pendingIn(ServerLevel level, int match, BlockPos min, BlockPos max) {
        Map<BlockPos, BlockState> out = new HashMap<>();
        LevelWrites writes = levels.get(level.dimension());
        if (writes == null || (writes.scheduler.pending() == 0 && writes.deferred.pending() == 0)) {
            return out;
        }
        // Prior writes to the same position affect both the block and its protection, including a pickup
        // that frees a position for a newer pile. These maps contain only the requested capture box.
        Map<BlockPos, Integer> owners = writes.markerQueued ? new HashMap<>() : null;
        writes.scheduler.forEachPending(match, w -> {
            BlockPos p = w.pos();
            if (p.getX() >= min.getX()
                    && p.getX() <= max.getX()
                    && p.getY() >= min.getY()
                    && p.getY() <= max.getY()
                    && p.getZ() >= min.getZ()
                    && p.getZ() <= max.getZ()) {
                var guard = w.marker();
                if (guard != null && owners != null) {
                    BlockState projected = out.get(p);
                    int ownerMatch = projected == null ? writes.protectedBlocks.matchOf(p) : match;
                    int owner = projected == null ? writes.protectedBlocks.owner(p) : owners.getOrDefault(p, 0);
                    BlockState here = projected == null ? loadedState(level, p) : projected;
                    if (here != null // an unloaded chunk is never read here; its write decides when it lands
                            && !guard.allows(level, p, here, match, ownerMatch, owner)) return;
                }
                out.put(p, w.state());
                if (owners != null) owners.put(p, w.owner());
            }
        });
        writes.deferred.forEachIn(
                match, min, max, d -> out.put(d.pending().pos(), d.pending().state()));
        return out;
    }

    /** Writes waiting at one site of {@code level}. */
    public int pending(ServerLevel level, WriteSite site) {
        LevelWrites writes = levels.get(level.dimension());
        return writes == null
                ? 0
                : writes.scheduler.pending(site)
                        + writes.deferred.countMatching(d -> d.site().equals(site));
    }

    /** Writes waiting in {@code level}. */
    public int pending(ServerLevel level) {
        LevelWrites writes = levels.get(level.dimension());
        return writes == null ? 0 : writes.scheduler.pending() + writes.deferred.pending();
    }

    /** Blocks written since the server started, and the time their {@code setBlock} calls took. */
    public long placements() {
        return placements;
    }

    public long writeNanos() {
        return nanos;
    }

    public void observe(@Nullable Observer observer) {
        this.observer = observer;
    }

    /** Chunk-section bulk write and chunk-level lighting helper for map imports (MAP-08). */
    public ChunkSectionWriter sections() {
        return sections;
    }

    /**
     * Writes one chunk's imported blocks directly into its {@link LevelChunkSection}s (MAP-08), keeping {@link
     * OwnWrite}, {@link ProtectedBlockIndex}, {@link Observer}, placement count, and timing in step. Cells whose old or
     * new state has a block entity or POI type are routed through the per-block {@link #enqueue} path so block entities,
     * {@code onRemove}/{@code onPlace}, and POI updates run cleanly.
     */
    ChunkWriteCounts writeChunk(
            ServerLevel level, WriteSite site, LevelChunk chunk, java.util.function.Consumer<ChunkTarget> body) {
        LevelWrites writes = writesOf(level);
        Observer o = observer;
        long tick = o != null ? level.getServer().getTickCount() : 0;
        int minY = chunk.getMinBuildHeight();
        int maxY = chunk.getMaxBuildHeight();
        int baseX = chunk.getPos().getMinBlockX();
        int baseZ = chunk.getPos().getMinBlockZ();
        boolean checkProtection = writes.protectedBlocks.size() > 0;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        int[] sectionCount = new int[1];
        int[] perBlockCount = new int[1];
        long start = System.nanoTime();
        ownWrite.around(() -> body.accept((lx, wy, lz, state) -> {
            if (wy < minY || wy >= maxY) {
                return;
            }
            LevelChunkSection section = chunk.getSection(chunk.getSectionIndex(wy));
            BlockState old =
                    section.hasOnlyAir() ? Blocks.AIR.defaultBlockState() : section.getBlockState(lx, wy & 15, lz);
            if (needsPerBlockPath(old, state)) {
                enqueue(writes, true, site, WritePriority.IMPORT, new BlockPos(baseX + lx, wy, baseZ + lz), state, 0);
                perBlockCount[0]++;
                return;
            }
            if (!(section.hasOnlyAir() && state.isAir())) {
                section.setBlockState(lx, wy & 15, lz, state, false);
            }
            sectionCount[0]++;
            if (checkProtection || o != null) {
                pos.set(baseX + lx, wy, baseZ + lz);
                if (checkProtection) {
                    writes.protectedBlocks.release(pos);
                }
                if (o != null) {
                    o.wrote(level, tick, site, pos.immutable(), state);
                }
            }
        }));
        nanos += System.nanoTime() - start;
        placements += sectionCount[0];
        return new ChunkWriteCounts(sectionCount[0], perBlockCount[0]);
    }

    private static boolean needsPerBlockPath(BlockState oldState, BlockState newState) {
        return oldState.hasBlockEntity()
                || newState.hasBlockEntity()
                || PoiTypes.hasPoi(oldState)
                || PoiTypes.hasPoi(newState);
    }

    private LevelWrites writesOf(ServerLevel level) {
        return levels.computeIfAbsent(level.dimension(), k -> new LevelWrites());
    }
}
