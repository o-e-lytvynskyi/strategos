package dev.strategos.gametest;

import dev.strategos.core.content.Blueprint;
import dev.strategos.core.content.Footprint;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.Move;
import dev.strategos.core.protocol.SpawnBuilding;
import dev.strategos.core.protocol.SpawnUnits;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.sim.ExternalDamage;
import dev.strategos.core.sim.MatchCore;
import dev.strategos.core.sim.build.BuildingView;
import dev.strategos.core.sim.space.ChunkMask;
import dev.strategos.core.testkit.Seeds;
import dev.strategos.gametest.net.MockViewer;
import dev.strategos.mod.StrategosServer;
import dev.strategos.mod.entity.UnitEntity;
import dev.strategos.mod.server.area.AreaRecord;
import dev.strategos.mod.server.area.AreaShape;
import dev.strategos.mod.server.area.AreaState;
import dev.strategos.mod.server.match.MatchOptions;
import dev.strategos.mod.server.match.MatchRuntime;
import io.netty.buffer.ByteBufUtil;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestAssertException;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket;
import net.minecraft.network.protocol.game.ClientboundSectionBlocksUpdatePacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.piston.PistonBaseBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.entity.living.MobSpawnEvent;
import org.jspecify.annotations.Nullable;

/**
 * M13 T13 (MATCH-09, §2.8): survival players and vanilla mobs beside a match on an open-world area. Each test claims
 * its own small area (a 8 x 8 chunk square, the second with a hole in its mask), runs a match on it with a finished
 * house of faction 0, and lets a survival player or a zombie do what vanilla allows; the match's blocks, units and
 * buildings take no harm, and every viewer sees the same blocks.
 */
public final class CoexistenceTests {
    private static final TemplateId HOUSE = new TemplateId("strategos:building/house");
    private static final PlayerSlot P0 = new PlayerSlot(0);
    private static final FactionSlot F0 = new FactionSlot(0);
    private static final int SIDE = 8;
    private static final int HOUSE_X = 20;
    private static final int HOUSE_Z = 20;
    private static final String BLOCKS = "coexist_blocks";
    private static final String MOBS = "coexist_mobs";
    private static final String VIEWS = "coexist_views";
    private static final Set<String> TEST_AREAS = Set.of(BLOCKS, MOBS, VIEWS);

    private static @Nullable Consumer<MobSpawnEvent.PositionCheck> spawnListener;

    private CoexistenceTests() {}

    /** Batch cleanup for the three batches: the spawn listener, the areas and their matches. */
    public static void cleanup(ServerLevel level) {
        var listener = spawnListener;
        if (listener != null) {
            NeoForge.EVENT_BUS.unregister(listener);
            spawnListener = null;
        }
        StrategosServer server = StrategosServer.getOrNull();
        if (server == null) {
            return;
        }
        GameTestTickets.releaseAll(level);
        server.pregeneration().cancelAll(server.server());
        for (AreaRecord r : List.copyOf(server.areas().all())) {
            if (TEST_AREAS.contains(r.name())) {
                server.matches().disposeAreaMatch(r.id());
                server.areas().removeForTest(r.id());
            }
        }
    }

    // ---- 1. a survival player cannot alter buildings ------------------------------------------------------------

    /**
     * MATCH-09 1: a survival {@code FakePlayer}, a member of nothing, breaks, places, empties a bucket, pushes with a
     * piston, lights TNT and strikes flint on a finished house of an area match: every block of the house's box, the
     * walls and the air inside, is as it was.
     */
    @StrategosTest(batch = BLOCKS, solo = true, timeoutTicks = AreaClaimTests.PREGEN_TIMEOUT_TICKS)
    public static void survivalPlayerCannotAlterBuildings(GameTestHelper h) {
        StrategosServer server = StrategosServer.get();
        ServerLevel level = h.getLevel();
        Calm calm = new Calm();
        AreaRecord claimed = server.areas().claim(level.dimension(), BLOCKS, square(512, 64));
        FakePlayer player = FakePlayerFactory.getMinecraft(level);
        var state = new Object() {
            @Nullable MatchRuntime rt;

            Map<BlockPos, BlockState> before = new LinkedHashMap<>();
        };
        h.startSequence()
                .thenWaitUntil(() -> ready(server, claimed))
                .thenExecute(() -> {
                    MatchRuntime rt = startMatch(server, level, claimed);
                    state.rt = rt;
                    rt.submit(PlayerSlot.ADMIN, new SpawnBuilding(HOUSE, F0, HOUSE_X, HOUSE_Z, 0));
                })
                .thenWaitUntil(() -> {
                    MatchRuntime rt = Objects.requireNonNull(state.rt);
                    built(server, level, rt, calm);
                })
                .thenExecute(() -> {
                    MatchRuntime rt = Objects.requireNonNull(state.rt);
                    check(player.gameMode.getGameModeForPlayer() == GameType.SURVIVAL, "the player is no survivor");
                    state.before = snapshot(level, rt);
                    check(!state.before.isEmpty(), "an empty box");
                    BlockPos wall = exteriorWall(level, rt);
                    Direction out = outward(level, rt, wall);
                    BlockPos outside = wall.relative(out);

                    // break
                    check(!player.gameMode.destroyBlock(wall), "the wall broke");

                    // place, on the floor of the house's own air: the box is the match's
                    BlockPos inside = insideCell(level, rt);
                    player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.DIRT));
                    player.gameMode.useItemOn(
                            player,
                            level,
                            player.getItemInHand(InteractionHand.MAIN_HAND),
                            InteractionHand.MAIN_HAND,
                            new BlockHitResult(Vec3.atCenterOf(inside.below()), Direction.UP, inside.below(), false));

                    // bucket: from inside the house, looking at its floor, and from outside, at the wall's face
                    player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.WATER_BUCKET));
                    player.moveTo(inside.getX() + 0.5, inside.getY(), inside.getZ() + 0.5, 0, 90);
                    player.gameMode.useItem(
                            player, level, player.getItemInHand(InteractionHand.MAIN_HAND), InteractionHand.MAIN_HAND);
                    player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.WATER_BUCKET));
                    player.moveTo(
                            outside.getX() + 0.5 + out.getStepX(),
                            outside.getY(),
                            outside.getZ() + 0.5 + out.getStepZ(),
                            out.getOpposite().toYRot(),
                            0);
                    player.gameMode.useItem(
                            player, level, player.getItemInHand(InteractionHand.MAIN_HAND), InteractionHand.MAIN_HAND);

                    // flint and steel on the wall's outer face
                    player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.FLINT_AND_STEEL));
                    player.gameMode.useItemOn(
                            player,
                            level,
                            player.getItemInHand(InteractionHand.MAIN_HAND),
                            InteractionHand.MAIN_HAND,
                            new BlockHitResult(Vec3.atCenterOf(wall), out, wall, false));

                    // a piston beside the wall, powered, facing it
                    BlockPos piston = outside;
                    level.setBlockAndUpdate(
                            piston,
                            Blocks.PISTON.defaultBlockState().setValue(PistonBaseBlock.FACING, out.getOpposite()));
                    level.setBlockAndUpdate(piston.relative(out), Blocks.REDSTONE_BLOCK.defaultBlockState());

                    // TNT beside the wall
                    level.explode(
                            null,
                            outside.getX() + 0.5,
                            outside.getY() + 0.5,
                            outside.getZ() + 0.5,
                            3f,
                            Level.ExplosionInteraction.TNT);
                })
                .thenExecuteAfter(60, () -> {
                    MatchRuntime rt = Objects.requireNonNull(state.rt);
                    for (var e : state.before.entrySet()) {
                        BlockState now = level.getBlockState(e.getKey());
                        check(now.equals(e.getValue()), e.getKey() + " changed from " + e.getValue() + " to " + now);
                    }
                    BlockPos wall = exteriorWall(level, rt);
                    BlockPos piston = wall.relative(outward(level, rt, wall));
                    check(
                            !level.getBlockState(piston).hasProperty(PistonBaseBlock.EXTENDED)
                                    || !level.getBlockState(piston).getValue(PistonBaseBlock.EXTENDED),
                            "the piston extended into the house");
                })
                .thenSucceed();
    }

    // ---- 2. mobs follow the match's rules -----------------------------------------------------------------------

    /**
     * MATCH-09 2: in a 8 x 8 area with a hole in its mask no hostile spawn passes inside the mask (the hole, inside the
     * box, is vanilla's), while a survival viewer stands there; a zombie beside a unit and another beside the house
     * hurt neither; a unit ordered along a line with a zombie on it walks round the zombie and arrives.
     */
    @StrategosTest(batch = MOBS, solo = true, timeoutTicks = AreaClaimTests.PREGEN_TIMEOUT_TICKS)
    public static void mobsFollowMatchRules(GameTestHelper h) {
        StrategosServer server = StrategosServer.get();
        ServerLevel level = h.getLevel();
        Calm calm = new Calm();
        int ox = 576;
        int oz = 64;
        // a 8 x 8 square with its chunk (4, 4) cut out
        AreaShape shape = new AreaShape(ox, oz, ChunkMask.of(SIDE, SIDE, (cx, cz) -> !(cx == 4 && cz == 4)));
        AreaRecord claimed = server.areas().claim(level.dimension(), MOBS, shape);
        var state = new Object() {
            @Nullable MatchRuntime rt;

            @Nullable MockViewer viewer;

            int attempts;
            int passed;
            int unit0;
            int unit1;
            double hpUnit1;
            double hpHouse;

            @Nullable Zombie guard;

            @Nullable Zombie blocker;

            @Nullable Zombie neighbour;

            double nearest = Double.MAX_VALUE;
            Map<BlockPos, BlockState> walls = new LinkedHashMap<>();
        };
        Consumer<MobSpawnEvent.PositionCheck> listener = event -> {
            if (event.getEntity().getType().getCategory() != MobCategory.MONSTER
                    || event.getSpawnType() == MobSpawnType.COMMAND
                    || event.getEntity().equals(state.blocker)
                    || event.getEntity().equals(state.neighbour)) {
                return;
            }
            MatchRuntime rt = state.rt;
            BlockPos at = BlockPos.containing(event.getX(), event.getY(), event.getZ());
            if (rt != null && rt.space().contains(at)) {
                state.attempts++;
                if (event.getResult() != MobSpawnEvent.PositionCheck.Result.FAIL) {
                    state.passed++;
                }
            }
        };
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, true, MobSpawnEvent.PositionCheck.class, listener);
        spawnListener = listener;

        h.startSequence()
                .thenWaitUntil(() -> ready(server, claimed))
                .thenExecute(() -> {
                    MatchRuntime rt = startMatch(server, level, claimed);
                    state.rt = rt;
                    BlockPos origin = rt.space().origin();
                    for (int cx = 0; cx < 4; cx++) {
                        for (int cz = 0; cz < 4; cz++) {
                            GameTestTickets.forceTicking(
                                    level, new net.minecraft.world.level.ChunkPos(ox + cx, oz + cz));
                        }
                    }
                    rt.submit(PlayerSlot.ADMIN, new SpawnBuilding(HOUSE, F0, HOUSE_X, HOUSE_Z, 0));
                    rt.submit(
                            PlayerSlot.ADMIN,
                            new SpawnUnits(TemplateSet.DEBUG_WALKER, F0, new Vec2d(40.5, 44.5), 1, 0));
                    rt.submit(
                            PlayerSlot.ADMIN,
                            new SpawnUnits(TemplateSet.DEBUG_WALKER, F0, new Vec2d(40.5, 52.5), 1, 0));
                    // a survivor in the mask draws vanilla's spawner there
                    state.viewer = MockViewer.join(
                            level, "coexist-mob", origin.getX() + 48.5, origin.getY() + 70, origin.getZ() + 48.5, 4);
                })
                .thenWaitUntil(() -> {
                    MatchRuntime rt = Objects.requireNonNull(state.rt);
                    Objects.requireNonNull(state.viewer).poll();
                    Objects.requireNonNull(state.viewer).moved();
                    int[] units =
                            rt.core() == null ? new int[0] : rt.core().queries().unitHandles();
                    check(units.length == 2, units.length + " units");
                    built(server, level, rt, calm);
                    for (int u : units) {
                        check(rt.bodies().get(u) != null, "a unit has no body yet");
                    }
                    state.unit0 = units[0];
                    state.unit1 = units[1];
                })
                .thenExecute(() -> {
                    MatchRuntime rt = Objects.requireNonNull(state.rt);
                    UnitEntity u0 = Objects.requireNonNull(rt.bodies().get(state.unit0));
                    UnitEntity u1 = Objects.requireNonNull(rt.bodies().get(state.unit1));
                    BlockPos origin = rt.space().origin();
                    state.hpUnit1 = rt.core().queries().hitPoints(state.unit1);
                    state.hpHouse = house(rt).hitPoints();
                    for (BlockPos pos : walls(rt)) {
                        state.walls.put(pos, level.getBlockState(pos));
                    }
                    // direct rules: a hostile spawn fails inside the mask and is vanilla's in the hole
                    Zombie probe = new Zombie(level);
                    try {
                        check(
                                post(probe, level, origin.getX() + 8, u0.getY(), origin.getZ() + 8)
                                        == MobSpawnEvent.PositionCheck.Result.FAIL,
                                "a zombie may spawn in the mask");
                        check(
                                post(probe, level, origin.getX() + 4 * 16 + 8, u0.getY(), origin.getZ() + 4 * 16 + 8)
                                        == MobSpawnEvent.PositionCheck.Result.DEFAULT,
                                "the hole in the mask is not vanilla's");
                        var sheep = EntityType.SHEEP.create(level);
                        check(sheep != null, "no sheep");
                        check(
                                post(sheep, level, origin.getX() + 8, u0.getY(), origin.getZ() + 8)
                                        == MobSpawnEvent.PositionCheck.Result.DEFAULT,
                                "a passive spawn is not vanilla's in the mask");
                    } finally {
                        probe.discard();
                    }
                    // a zombie that wants to hit a unit, one beside the house, one in a unit's way
                    state.guard = zombie(level, u1.getX() + 1.0, u1.getY(), u1.getZ());
                    state.guard.setTarget(u1);
                    BuildingView b = house(rt);
                    state.neighbour = zombie(
                            level,
                            origin.getX() + b.footprint().anchorX() - 1.5,
                            u1.getY(),
                            origin.getZ() + b.footprint().anchorZ() + 1.5);
                    state.blocker = zombie(level, u0.getX() + 8.0, u0.getY(), u0.getZ());
                    state.blocker.setNoAi(true);
                    state.guard.doHurtTarget(
                            u1); // a body's hurt says false either way; the core's hit points are the witness
                    rt.submit(PlayerSlot.ADMIN, Move.replace(UnitSet.of(state.unit0), new Vec2d(56.5, 44.5)));
                })
                .thenWaitUntil(() -> {
                    MatchRuntime rt = Objects.requireNonNull(state.rt);
                    Zombie blocker = Objects.requireNonNull(state.blocker);
                    // a body may be absent for a tick (a chunk at the ticking edge); the core's position is the witness
                    // of arrival, the body's of the distance kept from the zombie
                    UnitEntity u0 = rt.bodies().get(state.unit0);
                    if (u0 != null) {
                        state.nearest = Math.min(
                                state.nearest, Math.hypot(u0.getX() - blocker.getX(), u0.getZ() - blocker.getZ()));
                    }
                    var uv = Objects.requireNonNull(rt.core().queries().unit(state.unit0));
                    double toGo = Math.hypot(uv.x() - 56.5, uv.z() - 44.5);
                    check(
                            toGo < 1.5,
                            "the unit has not arrived: " + toGo + " at " + uv.x() + ", " + uv.z() + " " + uv.state()
                                    + " zombie " + blocker.position());
                })
                .thenExecute(() -> {
                    // a mob's explosion beside the house (as a creeper's): its blocks stay, and the crush is dropped
                    // like a mob's blow (Protection#onDetonate, MATCH-09); TNT interaction so blocks are affected.
                    // External damage lands at the next ticks, so the checks below run after a few.
                    Zombie bomber = Objects.requireNonNull(state.neighbour);
                    level.explode(
                            bomber,
                            bomber.getX(),
                            bomber.getY() + 0.5,
                            bomber.getZ(),
                            3f,
                            Level.ExplosionInteraction.TNT);
                })
                .thenExecuteAfter(5, () -> {
                    MatchRuntime rt = Objects.requireNonNull(state.rt);
                    check(state.nearest >= 0.5, "the unit walked through the zombie: " + state.nearest);
                    check(
                            rt.core().queries().hitPoints(state.unit1) == state.hpUnit1,
                            "a zombie hurt a unit: " + rt.core().queries().hitPoints(state.unit1));
                    check(house(rt).hitPoints() == state.hpHouse, "a zombie hurt the house");
                    for (var e : state.walls.entrySet()) {
                        check(level.getBlockState(e.getKey()).equals(e.getValue()), e.getKey() + " changed");
                    }
                    check(state.passed == 0, state.passed + " of " + state.attempts + " hostile spawns passed");
                    // the viewer too must not have been bothered: no monster stands in the mask
                    for (var m : level.getEntities(
                            net.minecraft.world.level.entity.EntityTypeTest.forClass(
                                    net.minecraft.world.entity.Mob.class),
                            mob -> mob.getType().getCategory() == MobCategory.MONSTER
                                    && !mob.equals(state.guard)
                                    && !mob.equals(state.blocker)
                                    && !mob.equals(state.neighbour)
                                    && rt.space().contains(mob.blockPosition()))) {
                        throw new GameTestAssertException("a monster spawned in the mask: " + m);
                    }
                    for (Zombie z : List.of(state.guard, state.blocker, state.neighbour)) {
                        if (z != null) {
                            z.discard();
                        }
                    }
                    MockViewer v = state.viewer;
                    if (v != null) {
                        v.close();
                    }
                })
                .thenSucceed();
    }

    // ---- 3. every viewer sees the same blocks -------------------------------------------------------------------

    /**
     * MATCH-09 3: a survival viewer and a commander hold the same blocks over the house's chunks, after construction
     * and after damage. MockViewer keeps its packets, so what is compared is what each received: the chunks' section
     * bytes, and every block update after the house was damaged; the server's states over the box are the third view.
     */
    @StrategosTest(batch = VIEWS, solo = true, timeoutTicks = AreaClaimTests.PREGEN_TIMEOUT_TICKS)
    public static void sameBuildingStates(GameTestHelper h) {
        StrategosServer server = StrategosServer.get();
        ServerLevel level = h.getLevel();
        Calm calm = new Calm();
        AreaRecord claimed = server.areas().claim(level.dimension(), VIEWS, square(640, 64));
        var state = new Object() {
            @Nullable MatchRuntime rt;

            @Nullable MockViewer survivor;

            @Nullable MockViewer commander;

            Map<BlockPos, BlockState> afterBuild = new LinkedHashMap<>();
        };
        h.startSequence()
                .thenWaitUntil(() -> ready(server, claimed))
                .thenExecute(() -> {
                    MatchRuntime rt = startMatch(server, level, claimed);
                    state.rt = rt;
                    rt.submit(PlayerSlot.ADMIN, new SpawnBuilding(HOUSE, F0, HOUSE_X, HOUSE_Z, 0));
                })
                .thenWaitUntil(() -> {
                    MatchRuntime rt = Objects.requireNonNull(state.rt);
                    built(server, level, rt, calm);
                })
                .thenExecute(() -> {
                    MatchRuntime rt = Objects.requireNonNull(state.rt);
                    BlockPos origin = rt.space().origin();
                    double x = origin.getX() + HOUSE_X;
                    double y = house(rt).baseY() + 12;
                    double z = origin.getZ() + HOUSE_Z;
                    state.survivor = MockViewer.join(level, "coexist-surv", x, y, z, 3);
                    state.commander = MockViewer.join(level, "coexist-comm", x + 1, y, z, 3);
                    server.matches().join(rt, state.commander.player().getUUID(), P0);
                    server.net().joined(rt, state.commander.player(), P0);
                    state.afterBuild = snapshot(level, rt);
                })
                .thenWaitUntil(() -> {
                    MatchRuntime rt = Objects.requireNonNull(state.rt);
                    MockViewer a = Objects.requireNonNull(state.survivor);
                    MockViewer b = Objects.requireNonNull(state.commander);
                    a.poll();
                    b.poll();
                    a.moved();
                    b.moved();
                    for (ChunkKey key : footprintChunks(rt)) {
                        check(
                                a.chunks().contains(key.pos()) && b.chunks().contains(key.pos()),
                                "a viewer has not received chunk " + key.pos());
                    }
                })
                .thenExecute(() -> {
                    MatchRuntime rt = Objects.requireNonNull(state.rt);
                    MockViewer a = Objects.requireNonNull(state.survivor);
                    MockViewer b = Objects.requireNonNull(state.commander);
                    for (ChunkKey key : footprintChunks(rt)) {
                        check(
                                Arrays.equals(chunkBytes(a, key), chunkBytes(b, key)),
                                "the viewers' chunk " + key.pos() + " differs after construction");
                    }
                    check(
                            state.afterBuild.equals(snapshot(level, rt)),
                            "the server's states changed after construction");
                    a.capture().clear();
                    b.capture().clear();
                    rt.damage(new ExternalDamage(
                            house(rt).handle(),
                            ExternalDamage.Kind.CRUSH,
                            (float) (house(rt).maxHitPoints() * 0.6),
                            ExternalDamage.SourceKind.NONE));
                })
                .thenExecuteAfter(40, () -> {
                    MatchRuntime rt = Objects.requireNonNull(state.rt);
                    MockViewer a = Objects.requireNonNull(state.survivor);
                    MockViewer b = Objects.requireNonNull(state.commander);
                    a.poll();
                    b.poll();
                    check(house(rt).hitPoints() < house(rt).maxHitPoints(), "the house took no damage");
                    Map<BlockPos, BlockState> seenA = updates(a);
                    Map<BlockPos, BlockState> seenB = updates(b);
                    check(
                            seenA.equals(seenB),
                            "the viewers saw different updates: " + seenA.size() + " vs " + seenB.size());
                    // what both saw last for a position is what the server holds
                    for (var e : seenA.entrySet()) {
                        check(
                                level.getBlockState(e.getKey()).equals(e.getValue()),
                                e.getKey() + " is " + level.getBlockState(e.getKey()) + ", the viewers saw "
                                        + e.getValue());
                    }
                    a.close();
                    b.close();
                })
                .thenSucceed();
    }

    /** Counts the ticks the house's box has stood unchanged. */
    private static final class Calm {
        Map<BlockPos, BlockState> last = new LinkedHashMap<>();
        int ticks;
    }

    /** The writer has finished the house: every block is indexed and the box has not changed for 10 ticks. */
    private static void built(StrategosServer server, ServerLevel level, MatchRuntime rt, Calm calm) {
        for (BlockPos pos : walls(rt)) {
            check(server.writer().protectedBlocks(level).owner(pos) == house(rt).handle(), pos + " not protected yet");
        }
        Map<BlockPos, BlockState> now = snapshot(level, rt);
        calm.ticks = now.equals(calm.last) ? calm.ticks + 1 : 0;
        calm.last = now;
        check(calm.ticks >= 10, "the house is still being written");
    }

    // ---- helpers ------------------------------------------------------------------------------------------------

    private record ChunkKey(int x, int z) {
        net.minecraft.world.level.ChunkPos pos() {
            return new net.minecraft.world.level.ChunkPos(x, z);
        }
    }

    private static AreaShape square(int originChunkX, int originChunkZ) {
        return new AreaShape(originChunkX, originChunkZ, ChunkMask.full(SIDE, SIDE));
    }

    private static void ready(StrategosServer server, AreaRecord claimed) {
        AreaRecord rec = server.areas().byId(claimed.id());
        check(rec != null && rec.state() == AreaState.READY, "waiting for area READY");
    }

    private static MatchRuntime startMatch(StrategosServer server, ServerLevel level, AreaRecord claimed) {
        AreaRecord ready = Objects.requireNonNull(server.areas().byId(claimed.id()));
        long seed = Seeds.set("skeleton-20").skip(3).findFirst().orElseThrow();
        MatchRuntime match = server.matches().create(level, ready, MatchOptions.gameTest(seed, 64));
        check(match.fogTerrain() == null, "an open-world match applied arena terrain masking");
        return match;
    }

    private static MobSpawnEvent.PositionCheck.Result post(
            net.minecraft.world.entity.Mob mob, ServerLevel level, double x, double y, double z) {
        mob.setPos(x, y, z);
        return NeoForge.EVENT_BUS
                .post(new MobSpawnEvent.PositionCheck(mob, level, MobSpawnType.NATURAL, null))
                .getResult();
    }

    private static Zombie zombie(ServerLevel level, double x, double y, double z) {
        Zombie zombie = EntityType.ZOMBIE.create(level);
        check(zombie != null, "no zombie");
        zombie.moveTo(x, y, z, 0, 0);
        zombie.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.IRON_HELMET)); // no burning in daylight
        zombie.setPersistenceRequired();
        level.addFreshEntity(zombie);
        return zombie;
    }

    private static MatchCore core(MatchRuntime rt) {
        MatchCore core = rt.core();
        check(core != null, "match " + rt.id() + " has no core");
        return core;
    }

    private static BuildingView house(MatchRuntime rt) {
        List<BuildingView> houses = core(rt).queries().buildings().stream()
                .filter(b -> b.template().equals(HOUSE))
                .toList();
        check(!houses.isEmpty(), "no house yet");
        return houses.get(0);
    }

    private static Blueprint blueprint(MatchRuntime rt, BuildingView b) {
        var templates = core(rt).queries().templates();
        return Objects.requireNonNull(templates.blueprint(
                Objects.requireNonNull(templates.byId(b.template())).netIndex()));
    }

    /** Every block of the house's blueprint, floor included, absolute. */
    private static List<BlockPos> walls(MatchRuntime rt) {
        BuildingView b = house(rt);
        Blueprint bp = blueprint(rt, b);
        Footprint at = b.footprint();
        BlockPos origin = rt.space().origin();
        List<BlockPos> out = new ArrayList<>();
        for (int k = 0; k < bp.count(); k++) {
            if (bp.y(k) >= 0) {
                out.add(new BlockPos(
                        origin.getX() + at.worldX(bp.x(k), bp.z(k)),
                        b.baseY() + bp.y(k),
                        origin.getZ() + at.worldZ(bp.x(k), bp.z(k))));
            }
        }
        return out;
    }

    private static boolean inBox(MatchRuntime rt, BlockPos pos) {
        BuildingView b = house(rt);
        Footprint at = b.footprint();
        BlockPos origin = rt.space().origin();
        int x = pos.getX() - origin.getX();
        int z = pos.getZ() - origin.getZ();
        return x >= at.anchorX()
                && x < at.anchorX() + at.spanX()
                && z >= at.anchorZ()
                && z < at.anchorZ() + at.spanZ()
                && pos.getY() >= b.baseY()
                && pos.getY() < b.baseY() + blueprint(rt, b).sizeY();
    }

    /** Every block state of the house's box, from its floor up. */
    private static Map<BlockPos, BlockState> snapshot(ServerLevel level, MatchRuntime rt) {
        BuildingView b = house(rt);
        Footprint at = b.footprint();
        BlockPos origin = rt.space().origin();
        Map<BlockPos, BlockState> out = new LinkedHashMap<>();
        for (int x = 0; x < at.spanX(); x++) {
            for (int z = 0; z < at.spanZ(); z++) {
                for (int y = 0; y < blueprint(rt, b).sizeY(); y++) {
                    BlockPos pos = new BlockPos(
                            origin.getX() + at.anchorX() + x, b.baseY() + y, origin.getZ() + at.anchorZ() + z);
                    out.put(pos, level.getBlockState(pos));
                }
            }
        }
        return out;
    }

    /** A wall block with a horizontal neighbour outside the box that is air. */
    private static BlockPos exteriorWall(ServerLevel level, MatchRuntime rt) {
        for (BlockPos w : walls(rt)) {
            for (Direction d : Direction.Plane.HORIZONTAL) {
                BlockPos n = w.relative(d);
                if (!inBox(rt, n) && level.getBlockState(n).isAir()) {
                    return w;
                }
            }
        }
        throw new GameTestAssertException("no wall block with air outside it");
    }

    private static Direction outward(ServerLevel level, MatchRuntime rt, BlockPos wall) {
        for (Direction d : Direction.Plane.HORIZONTAL) {
            BlockPos n = wall.relative(d);
            if (!inBox(rt, n)
                    && level.getBlockState(n).isAir()
                    && level.getBlockState(n.relative(d)).isAir()) {
                return d;
            }
        }
        throw new GameTestAssertException("no free way out of " + wall);
    }

    /** An air cell inside the box with a solid block under it. */
    private static BlockPos insideCell(ServerLevel level, MatchRuntime rt) {
        for (BlockPos pos : snapshot(level, rt).keySet()) {
            if (level.getBlockState(pos).isAir()
                    && !level.getBlockState(pos.below()).isAir()) {
                return pos;
            }
        }
        throw new GameTestAssertException("no air cell inside the house");
    }

    private static List<ChunkKey> footprintChunks(MatchRuntime rt) {
        Set<ChunkKey> keys = new HashSet<>();
        for (BlockPos pos : walls(rt)) {
            keys.add(new ChunkKey(pos.getX() >> 4, pos.getZ() >> 4));
        }
        return List.copyOf(keys);
    }

    private static byte[] chunkBytes(MockViewer viewer, ChunkKey key) {
        List<ClientboundLevelChunkWithLightPacket> all =
                viewer.capture().of(ClientboundLevelChunkWithLightPacket.class);
        for (int i = all.size() - 1; i >= 0; i--) {
            var p = all.get(i);
            if (p.getX() == key.x() && p.getZ() == key.z()) {
                return ByteBufUtil.getBytes(p.getChunkData().getReadBuffer());
            }
        }
        throw new GameTestAssertException("no chunk packet for " + key.pos());
    }

    /** The last state of every position the viewer was told about since its capture was cleared. */
    private static Map<BlockPos, BlockState> updates(MockViewer viewer) {
        Map<BlockPos, BlockState> out = new LinkedHashMap<>();
        for (var p : viewer.capture().all()) {
            if (p instanceof ClientboundBlockUpdatePacket u) {
                out.put(u.getPos().immutable(), u.getBlockState());
            } else if (p instanceof ClientboundSectionBlocksUpdatePacket s) {
                s.runUpdates((pos, st) -> out.put(pos.immutable(), st));
            }
        }
        return out;
    }

    private static void check(boolean ok, String message) {
        if (!ok) {
            throw new GameTestAssertException(message);
        }
    }
}
