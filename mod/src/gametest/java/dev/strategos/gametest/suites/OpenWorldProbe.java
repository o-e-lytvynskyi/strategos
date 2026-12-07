package dev.strategos.gametest.suites;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.strategos.core.sim.MatchQueries;
import dev.strategos.core.sim.MatchRules;
import dev.strategos.gametest.net.MockViewer;
import dev.strategos.mod.server.area.AreaShape;
import dev.strategos.mod.server.area.Pregeneration;
import dev.strategos.mod.server.match.MatchRuntime;
import dev.strategos.mod.server.world.FollowTickets;
import dev.strategos.mod.server.world.OpenWorldPolicy;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.server.level.DistanceManager;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.Ticket;
import net.minecraft.util.SortedArraySet;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.ForcedChunksSavedData;
import net.minecraft.world.level.GameType;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.level.ChunkTicketLevelUpdatedEvent;
import org.jspecify.annotations.Nullable;

/**
 * PERF-13's people and counters (M13 §2.10), test-scoped: two survival walkers on scripted loops that leave the area
 * and come back, so chunks load and unload all the time, and the chunk policy's evidence over the measured window.
 *
 * <p><b>Tickets.</b> Every tick, the chunks holding a Strategos ticket are counted from the level's distance manager
 * (its {@code tickets} map, read by reflection: vanilla gives no accessor): those with a {@code strategos:follow} or
 * {@code strategos:pregen} ticket, and the area's anchor chunk while the level-alive forced chunk is held. The count
 * must never exceed {@code 1 + followTickets x 9} chunks. {@link ChunkTicketLevelUpdatedEvent} counts the level changes
 * and checks that no Strategos ticket sits outside the mask.
 *
 * <p><b>Loads.</b> A {@link ChunkEvent.Load} is Strategos's when the chunk held a Strategos ticket at that moment (the
 * ticket is what loaded it) or when the load runs inside a call of ours: a frame of {@code dev.strategos.mod} or {@code
 * dev.strategos.core} on the stack (a synchronous {@code getChunk} runs the chunk's loading tasks inside its caller). The
 * walkers' own loads are vanilla's and are only counted. No Strategos load may lie outside the area's mask.
 */
final class OpenWorldProbe {
    /** The walkers' pace: about a sprint, 6 blocks a second. */
    private static final double SPEED = 0.3;

    private static final int VIEW_DISTANCE = 10;
    private static final double Y = 100;

    /** How far past the area's edge the loops reach, and how far from its sides along it. */
    private static final int REACH = 128;

    private static final int MARGIN = 96;

    private static final Field TICKETS = ticketsField();
    private static final List<OpenWorldProbe> OPEN = new ArrayList<>();
    private static final String[] OURS = {"dev.strategos.mod.", "dev.strategos.core."};
    private static final StackWalker STACK = StackWalker.getInstance();

    private final ServerLevel level;
    private final AreaShape shape;
    private final int followTickets = MatchRules.DEFAULT_FOLLOW_TICKETS;
    private final List<MockViewer> walkers = new ArrayList<>();
    private @Nullable Consumer<ChunkTicketLevelUpdatedEvent> ticketListener;
    private @Nullable Consumer<ChunkEvent.Load> loadListener;
    private @Nullable Long2ObjectMap<SortedArraySet<Ticket<?>>> tickets;
    private ChunkPos anchor = new ChunkPos(0, 0);
    private boolean aliveSeen;
    private long ticks;
    private long holdersSum;
    private int holdersMost;
    private int holdersWithAliveMost;
    private int overLimitTicks;
    private long ticketUpdates;
    private long ticketsOutsideMask;
    private long loads;
    private long loadsByTicket;
    private long loadsByCall;
    private long strategosLoadsOutside;
    private long vanillaLoadsOutside;
    private final List<String> firstOutside = new ArrayList<>();
    private final List<String> stacks = new ArrayList<>();
    private final java.util.Set<String> stackKeys = new java.util.HashSet<>();
    private @Nullable MatchQueries queries;
    private long publicationsBefore;
    private long changedBefore;
    private long publicationTicks;
    private int publicationsMost;
    private long publicationsTotal;
    private long publicationsChangedTotal;

    /** A probe on {@code shape}, the area's footprint on {@code level}. */
    OpenWorldProbe(ServerLevel level, AreaShape shape) {
        this.level = level;
        this.shape = shape;
        OPEN.add(this);
    }

    private static Field ticketsField() {
        try {
            Field field = DistanceManager.class.getDeclaredField("tickets");
            field.setAccessible(true);
            return field;
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("DistanceManager has no tickets map to read", e);
        }
    }

    /** Detaches every probe's listeners and closes their walkers: a batch's cleanup. */
    static void cleanup() {
        for (OpenWorldProbe probe : List.copyOf(OPEN)) {
            probe.end();
        }
        OPEN.clear();
    }

    /** {@code limit}: the most chunks Strategos may hold tickets on, {@code 1 + followTickets x 9}. */
    int limit() {
        return 1 + followTickets * 9;
    }

    /** Two survival walkers at the start of their loops. */
    List<MockViewer> seat() {
        for (int k = 0; k < 2; k++) {
            double[] at = position(k, 0);
            MockViewer viewer = MockViewer.join(level, "ow-walker" + k, at[0], Y, at[1], VIEW_DISTANCE);
            viewer.capture().keep(false);
            if (!viewer.player().setGameMode(GameType.SURVIVAL)
                    && viewer.player().gameMode.getGameModeForPlayer() != GameType.SURVIVAL) {
                throw new IllegalStateException("walker " + k + " is not a survivor");
            }
            walkers.add(viewer);
        }
        return List.copyOf(walkers);
    }

    /** Starts counting: the match runs and its area is held. */
    void begin(MatchRuntime rt) {
        anchor = OpenWorldPolicy.anchorChunk(rt.space());
        MatchQueries q = Units.core(rt).queries();
        queries = q;
        publicationsBefore = q.pagePublications();
        changedBefore = q.pagePublicationsChanged();
        try {
            @SuppressWarnings("unchecked")
            Long2ObjectMap<SortedArraySet<Ticket<?>>> map = (Long2ObjectMap<SortedArraySet<Ticket<?>>>)
                    TICKETS.get(level.getChunkSource().chunkMap.getDistanceManager());
            tickets = map;
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
        Consumer<ChunkTicketLevelUpdatedEvent> onTicket = event -> {
            if (!level.equals(event.getLevel())) {
                return;
            }
            ticketUpdates++;
            long pos = event.getChunkPos();
            if (holdsOurs(pos) && !inMask(new ChunkPos(pos))) {
                ticketsOutsideMask++;
                note("ticket", new ChunkPos(pos));
            }
        };
        ticketListener = onTicket;
        NeoForge.EVENT_BUS.addListener(ChunkTicketLevelUpdatedEvent.class, onTicket);
        Consumer<ChunkEvent.Load> onLoad = event -> {
            if (!level.equals(event.getLevel())) {
                return;
            }
            ChunkPos pos = event.getChunk().getPos();
            loads++;
            boolean ticketed = holdsOurs(pos.toLong());
            boolean called = !ticketed && inOurCall();
            if (ticketed) {
                loadsByTicket++;
            } else if (called) {
                loadsByCall++;
            }
            if (!inMask(pos)) {
                if (ticketed || called) {
                    strategosLoadsOutside++;
                    note("load", pos);
                    recordStack(pos);
                } else {
                    vanillaLoadsOutside++;
                }
            }
        };
        loadListener = onLoad;
        NeoForge.EVENT_BUS.addListener(ChunkEvent.Load.class, onLoad);
    }

    /** One soak tick: the walkers step along their loops, then the chunks holding a Strategos ticket are counted. */
    void step(long tick) {
        for (int k = 0; k < walkers.size(); k++) {
            MockViewer viewer = walkers.get(k);
            double[] at = position(k, tick);
            viewer.player().moveTo(at[0], Y, at[1], 0, 0);
            viewer.player().fallDistance = 0;
            viewer.moved();
        }
        MatchQueries q = queries;
        if (q != null) { // the pages the core ingested this tick, and those among them that changed
            long now = q.pagePublications();
            int delta = (int) (now - publicationsBefore);
            publicationsBefore = now;
            long changedNow = q.pagePublicationsChanged();
            publicationsChangedTotal += changedNow - changedBefore;
            changedBefore = changedNow;
            publicationsTotal += delta;
            if (delta > 0) {
                publicationTicks++;
            }
            publicationsMost = Math.max(publicationsMost, delta);
        }
        int held = 0;
        Long2ObjectMap<SortedArraySet<Ticket<?>>> map = tickets;
        if (map != null) {
            for (Long2ObjectMap.Entry<SortedArraySet<Ticket<?>>> entry : map.long2ObjectEntrySet()) {
                if (holdsOurs(entry.getValue())) {
                    held++;
                }
            }
        }
        boolean alive = levelAliveHeld();
        aliveSeen |= alive;
        int withAlive = held + (alive ? 1 : 0);
        ticks++;
        holdersSum += withAlive;
        holdersMost = Math.max(holdersMost, held);
        holdersWithAliveMost = Math.max(holdersWithAliveMost, withAlive);
        if (withAlive > limit()) {
            overLimitTicks++;
        }
    }

    /** Stops counting and lets the walkers leave. */
    void end() {
        Consumer<ChunkTicketLevelUpdatedEvent> t = ticketListener;
        if (t != null) {
            NeoForge.EVENT_BUS.unregister(t);
            ticketListener = null;
        }
        Consumer<ChunkEvent.Load> l = loadListener;
        if (l != null) {
            NeoForge.EVENT_BUS.unregister(l);
            loadListener = null;
        }
        walkers.forEach(MockViewer::close);
        walkers.clear();
    }

    /** The counters, as the report's {@code openWorld}; the breaches are added to {@code broken}. */
    JsonObject report(List<String> broken) {
        if (ticks == 0) {
            broken.add("PERF-13: the chunk counters never ran");
        }
        if (overLimitTicks > 0) {
            broken.add("PERF-13: Strategos held tickets on " + holdersWithAliveMost + " chunks (limit " + limit()
                    + ") on " + overLimitTicks + " ticks");
        }
        if (strategosLoadsOutside > 0) {
            broken.add("PERF-13: " + strategosLoadsOutside + " chunk loads outside the mask were Strategos's: "
                    + firstOutside);
        }
        if (ticketsOutsideMask > 0) {
            broken.add("PERF-13: " + ticketsOutsideMask + " Strategos tickets outside the mask: " + firstOutside);
        }
        JsonObject json = new JsonObject();
        json.addProperty("ticks", ticks);
        json.addProperty("followTickets", followTickets);
        JsonObject held = new JsonObject();
        held.addProperty("limit", limit());
        held.addProperty("mostFollowAndPregen", holdersMost);
        held.addProperty("mostWithLevelAlive", holdersWithAliveMost);
        held.addProperty("mean", ticks == 0 ? 0 : (double) holdersSum / ticks);
        held.addProperty("levelAliveHeld", aliveSeen);
        held.addProperty("ticksOverLimit", overLimitTicks);
        held.addProperty("levelChanges", ticketUpdates);
        held.addProperty("outsideMask", ticketsOutsideMask);
        json.add("tickets", held);
        JsonObject loaded = new JsonObject();
        loaded.addProperty("all", loads);
        loaded.addProperty("byStrategosTicket", loadsByTicket);
        loaded.addProperty("insideStrategosCall", loadsByCall);
        loaded.addProperty("strategosOutsideMask", strategosLoadsOutside);
        loaded.addProperty("vanillaOutsideMask", vanillaLoadsOutside);
        loaded.addProperty(
                "attribution", "a Strategos ticket on the chunk at load time, or a dev.strategos.mod/core stack frame");
        json.add("loads", loaded);
        JsonObject ingest = new JsonObject();
        ingest.addProperty("pagesPublished", publicationsTotal);
        ingest.addProperty("pagesChanged", publicationsChangedTotal);
        ingest.addProperty("ticksWithPublications", publicationTicks);
        ingest.addProperty("mostInATick", publicationsMost);
        json.add("publications", ingest);
        JsonArray stackArray = new JsonArray();
        stacks.forEach(stackArray::add);
        json.add("firstStacks", stackArray);
        JsonArray outside = new JsonArray();
        firstOutside.forEach(outside::add);
        json.add("firstOutside", outside);
        return json;
    }

    /** The viewer {@code k}'s place on its loop {@code tick} ticks in, as world (x, z). */
    double[] position(int k, long tick) {
        int sx = shape.sizeX();
        int[][] loop = {
            {-REACH, MARGIN}, {REACH, MARGIN}, {REACH, shape.sizeZ() - MARGIN}, {-REACH, shape.sizeZ() - MARGIN}
        };
        double length = 0;
        double[] side = new double[4];
        for (int i = 0; i < 4; i++) {
            int[] a = loop[i];
            int[] b = loop[(i + 1) % 4];
            side[i] = Math.hypot(b[0] - a[0], b[1] - a[1]);
            length += side[i];
        }
        double along = (tick * SPEED + k * length / 2) % length;
        int i = 0;
        while (along > side[i]) {
            along -= side[i];
            i++;
        }
        int[] a = loop[i];
        int[] b = loop[(i + 1) % 4];
        double f = side[i] == 0 ? 0 : along / side[i];
        double lx = a[0] + (b[0] - a[0]) * f;
        double lz = a[1] + (b[1] - a[1]) * f;
        // the first walker loops along the area's west edge, the second along its east edge, mirrored
        double x = k == 0 ? lx : sx - lx;
        return new double[] {shape.minBlockX() + x, shape.minBlockZ() + lz};
    }

    /** The first five distinct stacks of Strategos's loads outside the mask: top 25 frames, ours marked with a star. */
    private void recordStack(ChunkPos pos) {
        if (stacks.size() >= 5) {
            return;
        }
        String stack = STACK.walk(frames -> frames.limit(25)
                .map(f -> (isOurs(f.getClassName()) ? "* " : "  ") + f.getClassName() + "." + f.getMethodName() + ":"
                        + f.getLineNumber())
                .collect(java.util.stream.Collectors.joining("\n")));
        if (stackKeys.add(stack)) {
            stacks.add(pos + "\n" + stack);
        }
    }

    private static boolean isOurs(String name) {
        for (String prefix : OURS) {
            if (name.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    private boolean inMask(ChunkPos pos) {
        return shape.containsChunk(pos.x, pos.z);
    }

    private void note(String what, ChunkPos pos) {
        if (firstOutside.size() < 8) {
            firstOutside.add(what + " " + pos);
        }
    }

    private boolean holdsOurs(long chunk) {
        Long2ObjectMap<SortedArraySet<Ticket<?>>> map = tickets;
        return map != null && holdsOurs(map.get(chunk));
    }

    private static boolean holdsOurs(@Nullable SortedArraySet<Ticket<?>> set) {
        if (set == null) {
            return false;
        }
        for (Ticket<?> ticket : set) {
            if (FollowTickets.TICKET.equals(ticket.getType()) || Pregeneration.PREGEN_TICKET.equals(ticket.getType())) {
                return true;
            }
        }
        return false;
    }

    private static boolean inOurCall() {
        return STACK.walk(frames -> frames.anyMatch(f -> {
            String name = f.getClassName();
            for (String prefix : OURS) {
                if (name.startsWith(prefix)) {
                    return true;
                }
            }
            return false;
        }));
    }

    /** Whether the level-alive forced chunk of the match is held (the area's anchor chunk, forced by the mod). */
    private boolean levelAliveHeld() {
        ForcedChunksSavedData data =
                level.getDataStorage().get(ForcedChunksSavedData.factory(), ForcedChunksSavedData.FILE_ID);
        if (data == null) {
            return false;
        }
        for (LongSet chunks : data.getEntityForcedChunks().getChunks().values()) {
            if (chunks.contains(anchor.toLong())) {
                return true;
            }
        }
        return false;
    }
}
