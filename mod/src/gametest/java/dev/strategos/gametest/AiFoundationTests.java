package dev.strategos.gametest;

import dev.strategos.core.content.Scenario;
import dev.strategos.core.content.StartSlot;
import dev.strategos.core.protocol.Command;
import dev.strategos.core.protocol.Grant;
import dev.strategos.core.protocol.PlaceBuilding;
import dev.strategos.core.protocol.RejectReason;
import dev.strategos.core.protocol.RuleChange;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.Victory;
import dev.strategos.core.sim.CommandResult;
import dev.strategos.core.sim.MatchCore;
import dev.strategos.core.sim.MatchLifecycle;
import dev.strategos.core.sim.PlayRules;
import dev.strategos.core.sim.ai.Levels;
import dev.strategos.core.sim.build.BuildingStore;
import dev.strategos.core.sim.build.BuildingView;
import dev.strategos.core.sim.command.ScenarioSetup;
import dev.strategos.core.sim.map.StartSites;
import dev.strategos.core.sim.nav.BlockClass;
import dev.strategos.core.sim.nav.PageCoord;
import dev.strategos.core.sim.nav.SliceMaterials;
import dev.strategos.core.sim.nav.VoxelSlice;
import dev.strategos.core.sim.space.ChunkMask;
import dev.strategos.core.testkit.Seeds;
import dev.strategos.core.testkit.TerrainFixture;
import dev.strategos.mod.platform.Ids;
import dev.strategos.mod.server.content.Scenarios;
import dev.strategos.mod.server.match.MatchRuntime;
import dev.strategos.mod.server.match.MatchSpace;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestAssertException;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * AI-16 (M13 T15) in a real level: three captured terrains (taiga, jungle and forest: the ones where the AI met LAND and FLAT refusals before T15), each written into the level from the class-run fixture of
 * L1 (its voxel classes become dirt, water, air and leaves; its materials become oak logs, stone and iron ore, so the match
 * finds the same nodes), and on each an arena-style match whose computer player starts where {@link StartSites} puts it. With
 * stock to build as the opening asks, the AI places {@value #FOUNDATIONS} buildings; the server refuses none of the
 * placements and none of its foundations stands still for {@value #STALLED} ticks.
 *
 * <p>The terrain is written into the level, not imported from a map package: the L3 map packages are not committed
 * (T8's decision) and a crop of 192 x 192 columns takes seconds to write. The three matches run side by side in three
 * lanes of the level.
 */
public final class AiFoundationTests {
    /** The buildings each AI places: a taiga's trees leave room for 26 to 36 within the AI's reach, so 20, not a round 40. */
    static final int FOUNDATIONS = 20;

    static final int STALLED = 2_400;
    static final List<String> TERRAINS = List.of("taiga", "jungle", "forest");

    /** The refusals that are the ground's doing; a phase's requirement or a limit is not. */
    private static final Set<RejectReason> TERRAIN = EnumSet.of(
            RejectReason.OUT_OF_BOUNDS,
            RejectReason.BLOCKED,
            RejectReason.NOT_ON_LAND,
            RejectReason.NOT_EXPLORED,
            RejectReason.NOT_FLAT,
            RejectReason.OUTSIDE_TERRITORY);

    /** The population cap: a high one asks the computer player for houses for as long as it has room. */
    private static final int POPULATION = 400;

    /** Game ticks (an hour) after which a computer player that has not placed its {@value #FOUNDATIONS} has stopped. */
    private static final int GIVE_UP = 72_000;

    private static final int FIRST_LANE = 20;
    private static final int PAGES = 12;
    private static final PlayRules AI_SEES = new PlayRules(Victory.NONE, true, true, false);

    private static final Logger LOG = LoggerFactory.getLogger(AiFoundationTests.class);

    private AiFoundationTests() {}

    /** What one terrain's match counts. */
    private static final class Run {
        final String terrain;
        final MatchRuntime rt;
        int placed;
        final List<String> refused = new ArrayList<>();
        final Map<Integer, long[]> progress = new HashMap<>(); // handle -> {progress, since tick}
        final List<String> stalled = new ArrayList<>();
        boolean started;
        boolean finished; // placed its share without a refusal or a stall: no longer watched, its builders may be
        // queued

        Run(String terrain, MatchRuntime rt) {
            this.terrain = terrain;
            this.rt = rt;
        }
    }

    @StrategosTest(batch = "ai_foundation", solo = true, timeoutTicks = 120_000)
    public static void noBlockedFoundation(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        BlockPos corner = h.absolutePos(BlockPos.ZERO);
        List<Run> runs = new ArrayList<>();
        for (int k = 0; k < TERRAINS.size(); k++) {
            runs.add(begin(h, TERRAINS.get(k), FIRST_LANE + k, corner));
        }
        h.onEachTick(() -> {
            int done = 0;
            for (Run r : runs) {
                if (r.finished) {
                    done++;
                    continue;
                }
                if (r.rt.lifecycle() == MatchLifecycle.PREPARING) {
                    continue;
                }
                if (r.rt.lifecycle() != MatchLifecycle.RUNNING) {
                    throw new GameTestAssertException(
                            r.terrain + ": the match is " + r.rt.lifecycle() + ": " + r.rt.faultMessage());
                }
                if (!r.started) {
                    r.started = true;
                    setUp(level, r);
                    continue;
                }
                if (!r.refused.isEmpty()) {
                    throw new GameTestAssertException(r.terrain + ": the server refused " + r.refused);
                }
                MatchCore core = r.rt.core();
                if (core == null) {
                    throw new GameTestAssertException(r.terrain + ": no core");
                }
                long tick = core.queries().tick();
                if (tick % 20 == 0) {
                    watch(r, core, tick);
                }
                if (tick % 6_000 == 0) {
                    LOG.info(
                            "AI foundations {} at {}: placed {}, refused {}, stalled {}, buildings {}, units {}",
                            r.terrain,
                            tick,
                            r.placed,
                            r.refused,
                            r.stalled,
                            core.queries().buildings().size(),
                            core.queries().unitHandles().length);
                }
                if (!r.stalled.isEmpty()) {
                    throw new GameTestAssertException(r.terrain + ": foundations stalled " + r.stalled);
                }
                if (tick >= GIVE_UP && r.placed < FOUNDATIONS) {
                    throw new GameTestAssertException(
                            r.terrain + ": the AI placed " + r.placed + " buildings in " + tick + " ticks");
                }
                if (r.placed >= FOUNDATIONS) {
                    r.finished = true;
                    done++;
                }
            }
            if (done == runs.size()) {
                h.succeed();
            }
        });
    }

    /** Writes the terrain's crop into the level and creates the match over it. */
    private static Run begin(GameTestHelper h, String terrain, int lane, BlockPos corner) {
        ServerLevel level = h.getLevel();
        TerrainFixture full = TerrainFixture.load(terrain);
        List<StartSlot> first = sites(full);
        int px0 = Math.max(
                0,
                Math.min(
                        full.pagesX() - PAGES,
                        (first.isEmpty() ? 0 : first.getFirst().x() >> 4) - PAGES / 2));
        int pz0 = Math.max(
                0,
                Math.min(
                        full.pagesZ() - PAGES,
                        (first.isEmpty() ? 0 : first.getFirst().z() >> 4) - PAGES / 2));
        BlockPos origin =
                new BlockPos(((corner.getX() >> 4) << 4) + lane * 2_048, full.minY(), (corner.getZ() >> 4) << 4);
        for (int pz = 0; pz < PAGES; pz++) {
            for (int px = 0; px < PAGES; px++) {
                write(level, origin, px, pz, full.slice(new PageCoord(px0 + px, pz0 + pz)), full.minY());
            }
        }
        // a masked space: the open world's full band (a box space keeps to 128 blocks)
        MatchSpace space = new MatchSpace(
                level.dimension(),
                origin,
                PAGES * 16,
                PAGES * 16,
                full.minY(),
                full.maxY() - 1,
                ChunkMask.full(PAGES, PAGES));
        MatchRuntime rt = MatchFixture.create(
                h,
                space,
                MatchFixture.options(
                                Seeds.set("skeleton-20").skip(3).findFirst().orElseThrow(), h)
                        .withPlay(AI_SEES));
        Run run = new Run(terrain, rt);
        rt.addListener(out -> out.events().forEach(e -> {
            if (e instanceof CommandResult c && c.source() != null && c.source().command() instanceof PlaceBuilding p) {
                if (c.accepted() > 0 || c.rejected() == 0) {
                    run.placed++;
                } else if (TERRAIN.contains(c.firstReason())) {
                    run.refused.add(p.template().value() + " " + c.firstReason());
                }
            }
        }));
        cropOf.put(terrain, new int[] {px0, pz0});
        return run;
    }

    private static final Map<String, int[]> cropOf = new HashMap<>();

    /** StartSites on the whole fixture: where the AI would start (used to centre the crop). */
    private static List<StartSlot> sites(TerrainFixture fixture) {
        List<StartSites.Resource> nodes = StartSites.resources(
                fixture.pagesX(),
                fixture.pagesZ(),
                fixture.minY(),
                p -> fixture.slice(new PageCoord(p % fixture.pagesX(), p / fixture.pagesX())));
        return StartSites.pick(StartSites.ofGrid(fixture.grid(), 0), nodes, List.of(), 1, 270f);
    }

    /** The AI's start in the crop, its script, its stock. */
    private static void setUp(ServerLevel level, Run r) {
        TerrainFixture full = TerrainFixture.load(r.terrain);
        int[] at = cropOf.get(r.terrain);
        List<StartSites.Resource> nodes = StartSites.resources(
                PAGES, PAGES, full.minY(), p -> full.slice(new PageCoord(at[0] + p % PAGES, at[1] + p / PAGES)));
        TerrainFixture crop = crop(full, at[0], at[1]);
        List<StartSlot> starts = StartSites.pick(StartSites.ofGrid(crop.grid(), 0), nodes, List.of(), 1, 270f);
        if (starts.isEmpty()) {
            throw new GameTestAssertException(r.terrain + ": StartSites found no start in the crop");
        }
        LOG.info("AI foundations {}: crop pages {},{} start {}", r.terrain, at[0], at[1], starts.getFirst());
        var server = level.getServer();
        Scenario scenario = Scenarios.load(server, Ids.id("first_skirmish"));
        Scenario.Slot slot = scenario.slots().getFirst();
        String script =
                Levels.resolve(java.util.Objects.requireNonNull(Scenarios.script(server, Levels.PROFILE)), "normal");
        Scenario played = new Scenario(
                scenario.map(),
                "none",
                List.of(new Scenario.Slot(ScenarioSetup.AI + "first_loop", slot.resources(), slot.entities())));
        MatchCore core = java.util.Objects.requireNonNull(r.rt.core());
        for (Command c : ScenarioSetup.commands(played, starts, core.queries().templates(), p -> script)) {
            r.rt.submit(PlayerSlot.ADMIN, c);
        }
        r.rt.submit(PlayerSlot.ADMIN, new RuleChange("populationMax", String.valueOf(POPULATION)));
        for (String resource : List.of("food", "wood", "stone", "iron")) {
            r.rt.submit(PlayerSlot.ADMIN, new Grant(new FactionSlot(0), resource, 40_000));
        }
    }

    private static TerrainFixture crop(TerrainFixture full, int px0, int pz0) {
        List<VoxelSlice> slices = new ArrayList<>();
        for (int pz = 0; pz < PAGES; pz++) {
            for (int px = 0; px < PAGES; px++) {
                slices.add(full.slice(new PageCoord(px0 + px, pz0 + pz)));
            }
        }
        return TerrainFixture.of(PAGES, PAGES, full.minY(), full.maxY(), full.sliceHeight(), slices);
    }

    /** One tick's look: a foundation or site whose progress has not moved for {@value #STALLED} ticks is stalled. */
    private static void watch(Run r, MatchCore core, long tick) {
        for (BuildingView b : core.queries().buildings()) {
            if (b.faction() != 0) {
                continue;
            }
            if (b.state() == BuildingStore.COMPLETE) {
                r.progress.remove(b.handle());
                continue;
            }
            long[] seen = r.progress.get(b.handle());
            if (seen == null || seen[0] != b.progress()) {
                r.progress.put(b.handle(), new long[] {b.progress(), tick});
            } else if (tick - seen[1] >= STALLED) {
                r.stalled.add(b.template().value() + "@" + b.footprint().anchorX() + ","
                        + b.footprint().anchorZ());
                seen[1] = tick;
            }
        }
    }

    /**
     * One page of the fixture into the level at page ({@code px}, {@code pz}) of the match: its voxel classes as
     * stone, water, leaves and air, and its materials as the blocks that make them: oak logs, stone, iron ore (ground with no material is dirt).
     */
    public static void write(ServerLevel level, BlockPos origin, int px, int pz, VoxelSlice slice, int minY) {
        BlockState dirt = Blocks.DIRT.defaultBlockState(); // ground with no material: not a rock, not an ore
        BlockState water = Blocks.WATER.defaultBlockState();
        BlockState leaves = Blocks.OAK_LEAVES.defaultBlockState().setValue(LeavesBlock.PERSISTENT, true);
        BlockState log = Blocks.OAK_LOG.defaultBlockState();
        BlockState stone = Blocks.STONE.defaultBlockState();
        BlockState ore = Blocks.IRON_ORE.defaultBlockState();
        BlockState air = Blocks.AIR.defaultBlockState();
        int x0 = origin.getX() + px * 16;
        int z0 = origin.getZ() + pz * 16;
        LevelChunk chunk = level.getChunk(x0 >> 4, z0 >> 4);
        int height = slice.height();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int x = 0; x < VoxelSlice.SIDE; x++) {
            for (int z = 0; z < VoxelSlice.SIDE; z++) {
                for (int y = 0; y < height; y++) {
                    short c = slice.get(x, y, z);
                    BlockState state;
                    if (BlockClass.is(c, BlockClass.WATER)) {
                        state = water;
                    } else if (BlockClass.is(c, BlockClass.LEAVES)) {
                        state = leaves;
                    } else if (BlockClass.is(c, BlockClass.STANDABLE)) {
                        state = dirt;
                    } else {
                        state = air;
                    }
                    pos.set(x0 + x, minY + slice.base() + y, z0 + z);
                    chunk.setBlockState(pos, state, false);
                }
            }
        }
        SliceMaterials m = slice.materials();
        for (int k = 0; k < m.size(); k++) {
            BlockState state = switch (m.material(k).kind()) {
                case LOG -> log;
                case STONE -> stone;
                case ORE -> ore;
                default -> null;
            };
            if (state != null) {
                int column = m.voxel(k) / height;
                int band = m.voxel(k) % height;
                pos.set(x0 + column / VoxelSlice.SIDE, minY + slice.base() + band, z0 + column % VoxelSlice.SIDE);
                chunk.setBlockState(pos, state, false);
            }
        }
        chunk.setUnsaved(true);
    }
}
