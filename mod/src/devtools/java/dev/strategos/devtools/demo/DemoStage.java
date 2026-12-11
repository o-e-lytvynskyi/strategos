package dev.strategos.devtools.demo;

import com.mojang.logging.LogUtils;
import dev.strategos.core.content.Blueprint;
import dev.strategos.core.content.MapManifest;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.content.UnitTemplate;
import dev.strategos.core.port.MetricsSink;
import dev.strategos.core.protocol.Command;
import dev.strategos.core.protocol.FullSetup;
import dev.strategos.core.protocol.SkirmishSetup;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.shared.Victory;
import dev.strategos.core.sim.CommandResult;
import dev.strategos.core.sim.FullSetupPlan;
import dev.strategos.core.sim.MatchCore;
import dev.strategos.core.sim.MatchLifecycle;
import dev.strategos.core.sim.MatchQueries;
import dev.strategos.core.sim.MatchRules;
import dev.strategos.core.sim.PlayRules;
import dev.strategos.core.sim.TickOutputs;
import dev.strategos.core.sim.ai.Levels;
import dev.strategos.core.sim.space.ChunkMask;
import dev.strategos.mod.StrategosServer;
import dev.strategos.mod.server.area.AreaRecord;
import dev.strategos.mod.server.area.AreaShape;
import dev.strategos.mod.server.area.AreaState;
import dev.strategos.mod.server.command.StrategosCommands;
import dev.strategos.mod.server.content.AiProfiles;
import dev.strategos.mod.server.content.GeneratedMapPackage;
import dev.strategos.mod.server.content.MapPackage;
import dev.strategos.mod.server.jobs.MapGenerationJobs;
import dev.strategos.mod.server.match.MatchOptions;
import dev.strategos.mod.server.match.MatchRuntime;
import dev.strategos.mod.server.match.MatchSource;
import dev.strategos.mod.server.match.MatchSpace;
import dev.strategos.mod.server.world.BlockClassTable;
import dev.strategos.mod.server.world.MaterialTable;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.SweetBerryBushBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;

/**
 * A chapter's plot of the demo world and its match: a square of flat ground of its own, so a chapter runs alone or
 * after any other. A chapter places blocks first ({@link #block}, {@link #oak}, {@link #fill}), then makes its match
 * ({@link #match}), which seats the watching player in slot 0; after that it speaks in the plot's own coordinates,
 * blocks from the plot's middle, which {@link #x} and {@link #z} turn into the match's. Server thread only.
 */
public final class DemoStage implements Stage {
    /** A flat chapter plot's side, in blocks. */
    public static final int PLOT = 192;

    private static final Logger LOG = LogUtils.getLogger();
    /** The usual match's side. */
    public static final int SIZE = 96;

    private final MinecraftServer server;
    private final ServerLevel level;
    private final ServerPlayer player;
    private BlockPos centre;
    private @Nullable MatchRuntime match;
    private @Nullable String area;
    private @Nullable Generation generation;
    private boolean seated;
    private final @Nullable CountDownLatch blockedGeneration;

    private record Generation(
            MapGenerationJobs jobs,
            Future<MapPackage> result,
            FullSetupPlan plan,
            TemplateSet templates,
            BlockClassTable classes,
            MaterialTable materials) {}

    DemoStage(MinecraftServer server, ServerPlayer player, int plot, boolean holdGeneration) {
        this.server = server;
        this.player = player;
        this.blockedGeneration = holdGeneration ? new CountDownLatch(1) : null;
        this.level = player.serverLevel();
        int x = plot * (PLOT + 64);
        level.getChunk(x >> 4, 0); // loaded first: an unloaded chunk's heightmap says the world's bottom
        this.centre = new BlockPos(x, level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, 0), 0);
    }

    /** The plot's middle on the ground: (0, 0) of its coordinates. */
    @Override
    public BlockPos centre() {
        return centre;
    }

    /** The ground's height, the first free block above the floor. */
    @Override
    public int floor() {
        return centre.getY();
    }

    @Override
    public ServerLevel level() {
        return level;
    }

    /** A block at plot (dx, dy above the floor, dz); before {@link #match}, so the match's pages hold it. */
    @Override
    public void block(int dx, int dy, int dz, BlockState state) {
        level.setBlockAndUpdate(centre.offset(dx, dy, dz), state);
    }

    /** A box of {@code state} from (x0, y0, z0) to (x1, y1, z1), plot coordinates, ends included. */
    @Override
    public void fill(int x0, int y0, int z0, int x1, int y1, int z1, BlockState state) {
        for (int x = Math.min(x0, x1); x <= Math.max(x0, x1); x++) {
            for (int y = Math.min(y0, y1); y <= Math.max(y0, y1); y++) {
                for (int z = Math.min(z0, z1); z <= Math.max(z0, z1); z++) {
                    block(x, y, z, state);
                }
            }
        }
    }

    /** An oak at plot (dx, dz): a trunk of {@code trunk} logs and a small crown. */
    @Override
    public void oak(int dx, int dz, int trunk) {
        for (int y = 0; y < trunk; y++) {
            block(dx, y, dz, Blocks.OAK_LOG.defaultBlockState());
        }
        for (int x = -1; x <= 1; x++) {
            for (int z = -1; z <= 1; z++) {
                block(
                        dx + x,
                        trunk,
                        dz + z,
                        Blocks.OAK_LEAVES.defaultBlockState().setValue(LeavesBlock.PERSISTENT, true));
            }
        }
    }

    /** A ripe berry bush at plot (dx, dz). */
    @Override
    public void bush(int dx, int dz) {
        block(dx, 0, dz, Blocks.SWEET_BERRY_BUSH.defaultBlockState().setValue(SweetBerryBushBlock.AGE, 3));
    }

    /**
     * The plot's match, two factions on a square of {@link #SIZE} round its middle, made now, with the watching player
     * seated in slot 0 and in command of it.
     */
    @Override
    public void match() {
        match(SIZE);
    }

    /** As {@link #match()}, on a square of side {@code size}, {@link #PLOT} at most; the map is revealed. */
    @Override
    public void match(int size) {
        make(size, rules(false));
    }

    /** As {@link #match()} under Fog: only the chapter about fog opts in. */
    @Override
    public void fogMatch() {
        make(SIZE, rules(true));
    }

    @Override
    public void startGeneratedMatch(FullSetup setup) {
        requireEmptyStage();
        StrategosServer host = StrategosServer.get();
        TemplateSet templates = host.templates().set();
        FullSetupPlan plan = FullSetupPlan.create(setup, MatchRules.DEFAULTS.withEconomy(host.economy()), templates);
        BlockClassTable classes = host.blockClasses();
        MaterialTable materials = host.materials();
        var request = plan.generation().orElseThrow();
        var preparation = GeneratedMapPackage.prepare(
                request, templates, classes, materials, plan.rules().economy());
        MapGenerationJobs jobs = new MapGenerationJobs();
        try {
            CountDownLatch blocked = blockedGeneration;
            Future<MapPackage> result = jobs.submit(() -> {
                if (blocked != null) {
                    // The abort probe keeps this real job cancellable until the client quits the world.
                    blocked.countDown();
                    new CountDownLatch(1).await();
                }
                return preparation.build();
            });
            generation = new Generation(jobs, result, plan, templates, classes, materials);
        } catch (RuntimeException failure) {
            jobs.close();
            throw failure;
        }
    }

    @Override
    public boolean generatedMatchReady() {
        Generation pending = generation;
        if (pending != null) {
            if (!pending.result().isDone()) {
                return false;
            }
            MapPackage map = completedMap(pending);
            MapManifest manifest = map.manifest();
            int floorY = manifest.minY() + manifest.startSlots().getFirst().y();
            MatchSpace space = MatchSpace.centredOn(
                    level.dimension(),
                    new BlockPos(centre.getX(), floorY, centre.getZ()),
                    manifest.sizeX(),
                    manifest.sizeZ(),
                    floorY - manifest.minY(),
                    manifest.minY() + manifest.height() - 1 - floorY);
            FullSetupPlan.AiScripts scripts = FullSetupPlan.levelScripts(
                    pending.templates(),
                    (profile, personality) ->
                            AiProfiles.compose(server.getResourceManager(), profile, pending.templates(), personality));
            List<Command> commands = pending.plan().commands(null, manifest, pending.templates(), scripts);
            MatchRuntime rt = StrategosServer.get()
                    .matches()
                    .createConfigured(
                            level, space, map, pending.plan(), commands, pending.classes(), pending.materials());
            watch(rt);
            centre = new BlockPos(
                    space.origin().getX() + space.sizeX() / 2,
                    floorY,
                    space.origin().getZ() + space.sizeZ() / 2);
        }
        MatchRuntime rt = rt();
        return switch (rt.lifecycle()) {
            case PREPARING, READY -> false;
            case RUNNING -> {
                if (!seated) {
                    seat(rt);
                }
                yield true;
            }
            default -> throw new IllegalStateException("generated match is " + rt.lifecycle());
        };
    }

    private MapPackage completedMap(Generation pending) {
        try {
            return pending.result().get();
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted before importing the generated map", failure);
        } catch (ExecutionException failure) {
            throw new IllegalStateException("cannot generate the map: " + failure.getCause(), failure.getCause());
        } finally {
            pending.jobs().close();
            generation = null;
        }
    }

    private void requireEmptyStage() {
        if (match != null || generation != null) {
            throw new IllegalStateException("the chapter made its match twice");
        }
    }

    @Override
    public void listen(Consumer<TickOutputs> listener) {
        rt().addListener(listener);
    }

    /** The play rules of a chapter's match: the map revealed, so the scene shows everything, unless {@code fog}. */
    static PlayRules rules(boolean fog) {
        return new PlayRules(Victory.NONE, !fog, false, false);
    }

    private void make(int size, PlayRules play) {
        requireEmptyStage();
        MatchRuntime rt = StrategosServer.get()
                .matches()
                .create(
                        level,
                        StrategosCommands.spaceAround(level, centre, size, size),
                        new MatchOptions(
                                7L, 2, false, MatchSource.GAMETEST, null, MetricsSink.none(), floor(), null, play));
        watch(rt);
        seat(rt);
    }

    private void watch(MatchRuntime rt) {
        match = rt;
        rt.addListener(out -> out.events().forEach(e -> {
            if (e instanceof CommandResult r && r.rejected() > 0) { // a refusal is a chapter's bug, or the mod's
                LOG.info(
                        "DEMO refused {} {}: {} of {}, {} {}",
                        r.issuer(),
                        r.kind(),
                        r.rejected(),
                        r.accepted() + r.rejected(),
                        r.firstReason(),
                        r.missing());
            }
        }));
    }

    private void seat(MatchRuntime rt) {
        StrategosServer host = StrategosServer.get();
        PlayerSlot slot = new PlayerSlot(0);
        host.matches().join(rt, player.getUUID(), slot);
        host.commanders().enter(player, rt);
        host.net().joined(rt, player, slot);
        seated = true;
    }

    /** The match, once made. */
    @Override
    public MatchRuntime rt() {
        return Objects.requireNonNull(match, "the chapter made no match yet");
    }

    /** Its queries, or null until the match steps. */
    @Override
    public @Nullable MatchQueries queries() {
        MatchCore core = match == null ? null : match.core();
        return core == null ? null : core.queries();
    }

    /** As {@link #queries}, for a step that runs once the match does. */
    @Override
    public MatchQueries q() {
        return Objects.requireNonNull(queries(), "the match does not step yet");
    }

    /** Plot X {@code dx} as the match's X. */
    @Override
    public double x(double dx) {
        return rt().space().localX(centre.getX() + dx);
    }

    /** Plot Z {@code dz} as the match's Z. */
    @Override
    public double z(double dz) {
        return rt().space().localZ(centre.getZ() + dz);
    }

    /** A command from the admin: spawns, grants, the world's hand. */
    @Override
    public void admin(Command command) {
        rt().submit(PlayerSlot.ADMIN, command);
    }

    /** A command from faction {@code faction}'s seat, as its player would send it. */
    @Override
    public void order(int faction, Command command) {
        rt().submit(new PlayerSlot(faction), command);
    }

    /** The match corner of {@code template}'s footprint with its middle at plot (dx, dz). */
    @Override
    public int[] corner(TemplateId template, double dx, double dz) {
        TemplateSet templates = StrategosServer.get().templates().set();
        UnitTemplate t = Objects.requireNonNull(templates.byId(template), template.value());
        Blueprint bp = Objects.requireNonNull(templates.blueprint(t.netIndex()), template.value());
        return new int[] {(int) Math.floor(x(dx)) - bp.sizeX() / 2, (int) Math.floor(z(dz)) - bp.sizeZ() / 2};
    }

    /** {@code units[from..to)}. */
    public static int[] part(int[] units, int from, int to) {
        return java.util.Arrays.copyOfRange(units, Math.min(from, units.length), Math.min(to, units.length));
    }

    /** A server command, its output kept out of the chat. */
    @Override
    public void command(String command) {
        server.getCommands()
                .performPrefixedCommand(server.createCommandSourceStack().withSuppressedOutput(), command);
    }

    @Override
    public MinecraftServer server() {
        return server;
    }

    @Override
    public String skirmishScript(String level, String opening, String personality) {
        StrategosServer running = Objects.requireNonNull(StrategosServer.getOrNull(), "the server's content");
        String composed = Objects.requireNonNull(
                AiProfiles.compose(
                        server.getResourceManager(),
                        "skirmish",
                        running.templates().set(),
                        personality),
                "the skirmish strategy");
        return Levels.resolve(composed, level, opening, personality);
    }

    /** The watching player. */
    @Override
    public ServerPlayer player() {
        return player;
    }

    @Override
    public String claimArea(String name, int chunks) {
        int origin = -chunks / 2;
        AreaShape shape = new AreaShape(
                (centre.getX() >> 4) + origin,
                (centre.getZ() >> 4) + origin,
                ChunkMask.of(chunks, chunks, (x, z) -> true));
        StrategosServer.get().areas().claim(level.dimension(), name, shape);
        area = name;
        return name;
    }

    private AreaRecord areaRecord(String name) {
        return Objects.requireNonNull(StrategosServer.get().areas().byName(name), "no live area " + name);
    }

    @Override
    public boolean areaReady(String name) {
        return areaRecord(name).state() == AreaState.READY;
    }

    @Override
    public String areaProgress(String name) {
        AreaRecord r = areaRecord(name);
        return "Area " + name + ": " + r.state() + ", " + r.pregenCursor() + " / "
                + r.shape().chunkCount() + " chunks";
    }

    @Override
    public MatchRuntime openSkirmish(String name) {
        StrategosServer server = StrategosServer.get();
        SkirmishSetup setup = new SkirmishSetup(
                "strategos:open_skirmish",
                SkirmishSetup.Level.EASY,
                SkirmishSetup.StartResources.MAP,
                SkirmishSetup.DEFAULT_POPULATION,
                SkirmishSetup.Visibility.REVEALED);
        // slot 0 starts where the player stands: the plot's middle, on the ground
        player.teleportTo(level, centre.getX() + 0.5, floor(), centre.getZ() + 0.5, 0, 50);
        MatchRuntime rt = server.skirmishes().startOnArea(server, setup, areaRecord(name), player);
        match = rt;
        return rt;
    }

    boolean generationBlocked() {
        Generation pending = generation;
        return blockedGeneration != null
                && blockedGeneration.getCount() == 0
                && pending != null
                && !pending.result().isDone();
    }

    boolean matchImporting() {
        return match != null && match.lifecycle() == MatchLifecycle.PREPARING;
    }

    /** Cancels generation and disposes the plot's match, if it made one. */
    void dispose(boolean restorePlayer) {
        Generation pending = generation;
        if (pending != null) {
            try {
                pending.result().cancel(true);
            } finally {
                pending.jobs().close();
                generation = null;
            }
            if (blockedGeneration != null
                    && (!pending.result().isCancelled() || !pending.jobs().isShutdown())) {
                throw new IllegalStateException("the blocked generation job survived cleanup");
            }
        }
        String claimed = area;
        if (claimed != null) { // an area match: releasing the area ends it
            area = null;
            if (restorePlayer) {
                StrategosServer.get().commanders().leave(server, player);
            }
            match = null;
            seated = false;
            AreaRecord r = StrategosServer.get().areas().byName(claimed);
            if (r != null && r.state() != AreaState.CLAIMING) {
                StrategosServer.get().areas().release(claimed);
            }
            return;
        }
        MatchRuntime rt = match;
        if (rt != null) {
            StrategosServer host = StrategosServer.get();
            try {
                if (restorePlayer) {
                    host.commanders().leave(server, player);
                }
            } finally {
                if (host.matches().get(rt.id()) == rt) {
                    host.matches().dispose(rt.id());
                }
                if (rt.lifecycle() != MatchLifecycle.DISPOSED
                        || host.matches().get(rt.id()) != null
                        || host.matches().record(rt.id()) != null) {
                    throw new IllegalStateException("the demo match survived cleanup: " + rt.id());
                }
                match = null;
                seated = false;
            }
        }
    }
}
