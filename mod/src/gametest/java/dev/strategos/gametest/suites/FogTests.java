package dev.strategos.gametest.suites;

import static dev.strategos.gametest.suites.Units.check;
import static dev.strategos.gametest.suites.Units.core;

import dev.strategos.core.client.model.ClientMatchModel;
import dev.strategos.core.client.territory.ClientTerritory;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.port.MetricsSink;
import dev.strategos.core.protocol.BuildingMemoryState;
import dev.strategos.core.protocol.BuildingState;
import dev.strategos.core.protocol.CommandBatch;
import dev.strategos.core.protocol.Demolish;
import dev.strategos.core.protocol.DepositState;
import dev.strategos.core.protocol.Fx;
import dev.strategos.core.protocol.FxKind;
import dev.strategos.core.protocol.MatchControl;
import dev.strategos.core.protocol.ModeSwitch;
import dev.strategos.core.protocol.Move;
import dev.strategos.core.protocol.RuleChange;
import dev.strategos.core.protocol.SpawnBuilding;
import dev.strategos.core.protocol.SpawnDeposit;
import dev.strategos.core.protocol.SpawnUnits;
import dev.strategos.core.protocol.TerritoryUpdate;
import dev.strategos.core.protocol.UiQuery;
import dev.strategos.core.protocol.UnitDetail;
import dev.strategos.core.protocol.UnitHud;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.protocol.UnitSummary;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.shared.ObserverScope;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.shared.TerritoryGrid;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.sim.BlockCracked;
import dev.strategos.core.sim.BodyFrame;
import dev.strategos.core.sim.DiplomacySetup;
import dev.strategos.core.sim.ExternalDamage;
import dev.strategos.core.sim.PlayRules;
import dev.strategos.core.sim.TickOutputs;
import dev.strategos.core.sim.UnitView;
import dev.strategos.core.sim.diplomacy.DiplomacyState;
import dev.strategos.core.sim.vision.VisionGrid;
import dev.strategos.core.sim.vision.VisionSystem;
import dev.strategos.core.testkit.SimHarness;
import dev.strategos.gametest.MatchFixture;
import dev.strategos.gametest.StrategosTest;
import dev.strategos.gametest.net.MockViewer;
import dev.strategos.mod.StrategosServer;
import dev.strategos.mod.server.fog.TrackerRefresher;
import dev.strategos.mod.server.match.MatchOptions;
import dev.strategos.mod.server.match.MatchRecord;
import dev.strategos.mod.server.match.MatchRegistry;
import dev.strategos.mod.server.match.MatchRuntime;
import dev.strategos.mod.server.match.MatchSource;
import dev.strategos.mod.server.net.FxSender;
import dev.strategos.mod.server.net.IngressReason;
import dev.strategos.mod.server.net.NetGateway;
import dev.strategos.mod.server.net.payload.BuildingMemoryStatePayload;
import dev.strategos.mod.server.net.payload.BuildingStatePayload;
import dev.strategos.mod.server.net.payload.CommandsPayload;
import dev.strategos.mod.server.net.payload.DepositStatePayload;
import dev.strategos.mod.server.net.payload.FactionStatePayload;
import dev.strategos.mod.server.net.payload.MatchControlPayload;
import dev.strategos.mod.server.net.payload.ModeSwitchPayload;
import dev.strategos.mod.server.net.payload.PingPayload;
import dev.strategos.mod.server.net.payload.TeamPingPayload;
import dev.strategos.mod.server.net.payload.TerritoryPayload;
import dev.strategos.mod.server.net.payload.UiQueryPayload;
import dev.strategos.mod.server.net.payload.UnitDetailPayload;
import dev.strategos.mod.server.net.payload.UnitHudPayload;
import dev.strategos.mod.server.net.payload.UnitSummaryPayload;
import dev.strategos.mod.server.net.payload.VisionDeltaPayload;
import dev.strategos.mod.server.persist.MatchData;
import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestAssertException;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket;
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket;
import net.minecraft.network.protocol.game.ClientboundLightUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundRemoveEntitiesPacket;
import net.minecraft.network.protocol.game.ClientboundSectionBlocksUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundSetEquipmentPacket;
import net.minecraft.network.protocol.game.ClientboundSetPlayerTeamPacket;
import net.minecraft.network.protocol.game.ClientboundSoundEntityPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * Fog of war GameTests (FOW-07, UI-16, MATCH-07): pairing and {@code unit_summary} respect the visibility index. The
 * viewer stands at match-local (4, 4) with a view distance of 2 chunks, so vanilla tracks every body within 32 blocks
 * of it: a "hidden" enemy stands at (24, 4), 20 blocks off, outside faction 0's 12-block vision but inside the tracking
 * range, so only the fog gate keeps it from the viewer.
 */
public final class FogTests {
    private static final FactionSlot FACTION_0 = new FactionSlot(0);
    private static final FactionSlot FACTION_1 = new FactionSlot(1);
    private static final FactionSlot FACTION_2 = new FactionSlot(2);
    private static final TemplateId HOUSE = new TemplateId("strategos:building/house");
    private static final Vec2d OWN = new Vec2d(4, 4);
    private static final Vec2d IN_VISION = new Vec2d(10, 4);
    private static final Vec2d OUT_OF_VISION = new Vec2d(24, 4);
    private static final Vec2d HIDDEN_CORNER = new Vec2d(24, 24);
    /** FOW-07.3's limits, in ticks. */
    private static final int PAIRS_WITHIN = 6;

    private static final int UNPAIRS_WITHIN = 15;

    private FogTests() {}

    private static MatchRuntime fogMatch(GameTestHelper h) {
        return MatchFixture.create(h, MatchFixture.fogOptions(SimHarness.DEFAULT_SEED, h));
    }

    private static MatchRuntime teamFogMatch(GameTestHelper h, boolean persistent) {
        var options = new MatchOptions(
                SimHarness.DEFAULT_SEED,
                3,
                persistent,
                MatchSource.GAMETEST,
                null,
                MetricsSink.none(),
                Math.floor(h.getBounds().minY) + 1,
                null,
                PlayRules.DEFAULTS);
        MatchRuntime rt = MatchFixture.create(h, options);
        rt.initializeDiplomacy(new DiplomacySetup(
                DiplomacyState.identity(3).withTeam(FACTION_1, 0).lockTeams().snapshot()));
        return rt;
    }

    private static void spawn(MatchRuntime rt, FactionSlot faction, Vec2d at) {
        rt.submit(PlayerSlot.ADMIN, new SpawnUnits(TemplateSet.DEBUG_WALKER, faction, at, 1, 0));
    }

    private static MockViewer viewerAtOwn(ServerLevel level, MatchRuntime rt, String name) {
        MockViewer viewer = MockViewer.join(
                level,
                name,
                rt.space().origin().getX() + OWN.x(),
                rt.space().origin().getY() + 2,
                rt.space().origin().getZ() + OWN.z(),
                2);
        NetFixtures.seat(rt, viewer, 0);
        return viewer;
    }

    private static ChunkPos chunkOf(MatchRuntime rt, Vec2d at) {
        return new ChunkPos(BlockPos.containing(
                rt.space().origin().getX() + at.x(), 0, rt.space().origin().getZ() + at.z()));
    }

    /** "Not yet" until the viewer holds the chunks of every given place: sending a chunk pairs nothing by itself. */
    private static void chunksSent(MatchRuntime rt, MockViewer viewer, Vec2d... places) {
        viewer.poll();
        for (Vec2d at : places) {
            check(viewer.chunks().contains(chunkOf(rt, at)), "the chunk at " + at + " is not sent yet");
        }
    }

    /** The faction-1 unit nearest match-local {@code at}. */
    private static int enemyNear(MatchRuntime rt, Vec2d at) {
        int best = -1;
        double bestD = Double.MAX_VALUE;
        for (int handle : core(rt).queries().unitHandlesOf(FACTION_1)) {
            double d = dist2(core(rt).queries().unit(handle), at.x(), at.z());
            if (d < bestD) {
                bestD = d;
                best = handle;
            }
        }
        check(best >= 0, "no enemy near " + at);
        return best;
    }

    private static int bodyId(MatchRuntime rt, int handle) {
        return present(rt.bodies().get(handle), "unit " + Handle.toString(handle) + " has no body")
                .getId();
    }

    private static Set<Integer> added(MockViewer viewer) {
        Set<Integer> ids = new HashSet<>();
        for (ClientboundAddEntityPacket p : viewer.capture().of(ClientboundAddEntityPacket.class)) {
            ids.add(p.getId());
        }
        return ids;
    }

    private static boolean removed(MockViewer viewer, int id) {
        for (ClientboundRemoveEntitiesPacket p : viewer.capture().of(ClientboundRemoveEntitiesPacket.class)) {
            if (p.getEntityIds().contains(id)) {
                return true;
            }
        }
        return false;
    }

    private static VisionSystem vision(MatchRuntime rt) {
        return present(core(rt).vision(), "no vision");
    }

    /** Whether faction 0's vision covers the cell the unit stands in (VisibilityIndex's test). */
    private static boolean inVisionOf0(MatchRuntime rt, int handle) {
        UnitView unit = present(core(rt).queries().unit(handle), "unit " + Handle.toString(handle) + " is gone");
        return vision(rt).grid(0).count(VisionGrid.cellOf(unit.x()), VisionGrid.cellOf(unit.z())) > 0;
    }

    @StrategosTest(batch = "fog_terrain", timeoutTicks = 240)
    public static void fogTerrainBlockChangeSecrecy(GameTestHelper h) {
        var rt = fogMatch(h);
        var level = h.getLevel();
        var viewer = viewerAtOwn(level, rt, "stg-fog-block");
        BlockPos visible = rt.space().origin().offset(4, 1, 4);
        BlockPos hidden = rt.space().origin().offset(24, 1, 24);
        BlockPos hiddenInSameSection = hidden.offset((hidden.getX() & 15) == 15 ? -1 : 1, 0, 0);
        BlockState visibleState = Blocks.GOLD_BLOCK.defaultBlockState();
        BlockState hiddenState = Blocks.DIAMOND_BLOCK.defaultBlockState();
        spawn(rt, FACTION_0, OWN);
        h.startSequence()
                .thenWaitUntil(() -> {
                    chunksSent(rt, viewer, OWN, HIDDEN_CORNER);
                    check(core(rt).queries().visibleCell(0, 4, 4), "own terrain is not visible");
                    check(!core(rt).queries().visibleCell(0, 24, 24), "enemy terrain is visible");
                })
                .thenExecute(() -> {
                    viewer.capture().clear();
                    level.setBlock(hidden, hiddenState, Block.UPDATE_ALL);
                    level.setBlock(hiddenInSameSection, hiddenState, Block.UPDATE_ALL);
                    level.setBlock(visible, visibleState, Block.UPDATE_ALL);
                })
                .thenWaitUntil(() -> {
                    viewer.poll();
                    check(blockUpdates(viewer, visible).contains(visibleState), "visible block update was lost");
                })
                .thenExecuteAfter(3, () -> {
                    viewer.poll();
                    check(blockUpdates(viewer, hidden).isEmpty(), "a live block update reached a viewer in fog");
                    check(
                            blockUpdates(viewer, hiddenInSameSection).isEmpty(),
                            "a section update reached a viewer in fog");
                    spawn(rt, FACTION_0, new Vec2d(23, 24));
                })
                .thenWaitUntil(() -> {
                    viewer.poll();
                    check(
                            blockUpdates(viewer, hidden).contains(hiddenState),
                            "scouting did not resync the hidden edit");
                })
                .thenExecute(viewer::close)
                .thenSucceed();
    }

    @StrategosTest(batch = "fog_terrain", timeoutTicks = 240)
    public static void fogTerrainRejoinReceivesSnapshot(GameTestHelper h) {
        var rt = MatchFixture.create(
                h, MatchFixture.fogOptions(SimHarness.DEFAULT_SEED, h).withPersistent(true));
        var level = h.getLevel();
        var first = viewerAtOwn(level, rt, "stg-fog-rejoin");
        BlockPos visible = rt.space().origin().offset(4, 1, 4);
        BlockPos hidden = rt.space().origin().offset(24, 1, 24);
        BlockState baseline = level.getBlockState(hidden);
        BlockState visibleState = Blocks.GOLD_BLOCK.defaultBlockState();
        BlockState hiddenState = Blocks.DIAMOND_BLOCK.defaultBlockState();
        spawn(rt, FACTION_0, OWN);
        var state = new Object() {
            @Nullable MockViewer rejoined;
        };
        h.startSequence()
                .thenWaitUntil(() -> {
                    chunksSent(rt, first, OWN, HIDDEN_CORNER);
                    check(core(rt).queries().visibleCell(0, 4, 4), "own terrain is not visible");
                    check(!core(rt).queries().visibleCell(0, 24, 24), "enemy terrain is visible");
                })
                .thenExecute(() -> {
                    first.close();
                    level.setBlock(hidden, hiddenState, Block.UPDATE_ALL);
                    level.setBlock(visible, visibleState, Block.UPDATE_ALL);
                    var data = present(rt.data(), "persistent match did not create a save");
                    var restored = MatchData.load(rt.id(), data.save(new CompoundTag(), level.registryAccess()));
                    var savedBaseline = present(restored.fogTerrain(), "match baseline did not survive save and load");
                    check(
                            savedBaseline.state(hidden.getX(), hidden.getY(), hidden.getZ()) == baseline,
                            "saved baseline captured the live fogged edit");
                    StrategosServer.get().matches().join(rt, MockViewer.uuidOf("stg-fog-rejoin"), new PlayerSlot(0));
                    state.rejoined = viewerAtOwn(level, rt, "stg-fog-rejoin");
                })
                .thenWaitUntil(() -> {
                    var viewer = present(state.rejoined, "recipient did not reconnect");
                    chunksSent(rt, viewer, OWN, HIDDEN_CORNER);
                    check(
                            chunkBlock(level, viewer, hidden) == baseline,
                            "rejoining viewer received live hidden terrain");
                    check(
                            chunkBlock(level, viewer, visible) == visibleState,
                            "rejoining viewer missed visible terrain");
                    check(level.getBlockState(hidden).equals(hiddenState), "masking mutated the shared chunk");
                })
                .thenExecute(() ->
                        present(state.rejoined, "recipient did not reconnect").close())
                .thenSucceed();
    }

    @StrategosTest(batch = "fog_terrain", timeoutTicks = 240)
    public static void hiddenLightCannotChangeTerrainBytesAcrossAChunkBorder(GameTestHelper h) {
        var rt = fogMatch(h);
        var level = h.getLevel();
        var viewer = viewerAtOwn(level, rt, "stg-fog-light");
        spawn(rt, FACTION_0, OWN);
        var trial = new Object() {
            @Nullable LightBoundary boundary;

            int unlit;

            @Nullable TerrainProbe rawControl;

            List<byte[]> projectedControl = List.of();
        };
        h.startSequence()
                .thenWaitUntil(() -> {
                    chunksSent(rt, viewer, OWN, HIDDEN_CORNER);
                    check(core(rt).queries().visibleCell(0, 4, 4), "own terrain is not visible");
                    var boundary = lightBoundary(rt, level);
                    check(viewer.chunks().containsAll(boundary.chunks()), "boundary chunks are not sent yet");
                    trial.boundary = boundary;
                })
                .thenExecute(() -> {
                    var boundary = present(trial.boundary, "missing boundary");
                    trial.unlit = blockLight(level, boundary.visible());
                    trial.rawControl = sendTerrainProbe(level, viewer, boundary, false);
                    trial.projectedControl = projectedTerrainBytes(level, viewer, boundary);
                    level.setBlock(boundary.hidden(), Blocks.GLOWSTONE.defaultBlockState(), Block.UPDATE_ALL);
                })
                .thenWaitUntil(() -> {
                    var boundary = present(trial.boundary, "missing boundary");
                    check(blockLight(level, boundary.visible()) > trial.unlit, "engine has not lit the visible chunk");
                })
                .thenExecute(() -> {
                    var boundary = present(trial.boundary, "missing boundary");
                    var lit = sendTerrainProbe(level, viewer, boundary, true);
                    var control = present(trial.rawControl, "missing control packets");
                    check(
                            !Arrays.equals(
                                    control.chunks().getLast(), lit.chunks().getLast()),
                            "raw visible chunk bytes must depend on hidden lighting");
                    check(
                            !Arrays.equals(
                                    control.light().getLast(), lit.light().getLast()),
                            "raw visible light packet must depend on hidden lighting");
                    var projected = projectedTerrainBytes(level, viewer, boundary);
                    for (int i = 0; i < projected.size(); i++) {
                        check(
                                Arrays.equals(trial.projectedControl.get(i), projected.get(i)),
                                "hidden light changed projected chunk "
                                        + boundary.chunks().get(i));
                    }
                    level.setBlock(boundary.hidden(), Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
                })
                .thenExecute(viewer::close)
                .thenSucceed();
    }

    private record LightBoundary(BlockPos hidden, BlockPos visible) {
        List<ChunkPos> chunks() {
            return List.of(new ChunkPos(hidden), new ChunkPos(visible));
        }
    }

    private static LightBoundary lightBoundary(MatchRuntime rt, ServerLevel level) {
        var space = rt.space();
        for (int z = 1; z < space.sizeZ() - 1; z++) {
            for (int x = 1; x < space.sizeX() - 1; x++) {
                if (core(rt).queries().visibleCell(0, x, z)) continue;
                BlockPos hidden = space.origin().offset(x, 2, z);
                if (!level.getBlockState(hidden).is(Blocks.AIR)) continue;
                for (Direction direction : Direction.Plane.HORIZONTAL) {
                    for (int distance = 1; distance <= 8; distance++) {
                        BlockPos at = hidden.relative(direction, distance);
                        if (!space.contains(at) || !level.getBlockState(at).isAir()) break;
                        boolean acrossChunk =
                                (at.getX() >> 4) != (hidden.getX() >> 4) || (at.getZ() >> 4) != (hidden.getZ() >> 4);
                        if (acrossChunk
                                && core(rt).queries()
                                        .visibleCell(
                                                0,
                                                at.getX() - space.origin().getX(),
                                                at.getZ() - space.origin().getZ())
                                && blockLight(level, at) < 15 - distance) {
                            return new LightBoundary(hidden, at);
                        }
                    }
                }
            }
        }
        throw new GameTestAssertException("need an open sight boundary near a chunk border");
    }

    private static int blockLight(ServerLevel level, BlockPos pos) {
        return level.getLightEngine().getLayerListener(LightLayer.BLOCK).getLightValue(pos);
    }

    private record TerrainProbe(List<byte[]> chunks, List<byte[]> light) {}

    private static TerrainProbe sendTerrainProbe(
            ServerLevel level, MockViewer viewer, LightBoundary boundary, boolean changed) {
        viewer.poll();
        if (changed) checkNoBoundaryLightUpdates(viewer, boundary);
        viewer.capture().clear();
        List<byte[]> chunks = new ArrayList<>();
        List<byte[]> updates = new ArrayList<>();
        for (ChunkPos pos : boundary.chunks()) {
            var chunk = present(level.getChunkSource().getChunkNow(pos.x, pos.z), "boundary chunk is not loaded");
            var terrain = new ClientboundLevelChunkWithLightPacket(chunk, level.getLightEngine(), null, null);
            var light = new ClientboundLightUpdatePacket(pos, level.getLightEngine(), null, null);
            chunks.add(chunkBytes(level, terrain));
            updates.add(lightBytes(light));
            NetGateway.sendRawPacket(viewer.player(), terrain);
            NetGateway.sendRawPacket(viewer.player(), light);
        }
        viewer.poll();
        checkNoBoundaryLightUpdates(viewer, boundary);
        return new TerrainProbe(chunks, updates);
    }

    private static void checkNoBoundaryLightUpdates(MockViewer viewer, LightBoundary boundary) {
        for (var light : viewer.capture().of(ClientboundLightUpdatePacket.class)) {
            check(
                    !boundary.chunks().contains(new ChunkPos(light.getX(), light.getZ())),
                    "an engine light update crossed the fog boundary");
        }
    }

    private static List<byte[]> projectedTerrainBytes(ServerLevel level, MockViewer viewer, LightBoundary boundary) {
        return List.of(
                chunkBytes(level, chunkPacket(viewer, boundary.hidden())),
                chunkBytes(level, chunkPacket(viewer, boundary.visible())));
    }

    @StrategosTest(batch = "fog_terrain", timeoutTicks = 240)
    public static void stationaryFactionObserverReceivesLiveChunkWhenSwitchingToAll(GameTestHelper h) {
        var rt = fogMatch(h);
        var level = h.getLevel();
        var viewer = viewerAtOwn(level, rt, "stg-fog-scope");
        var player = viewer.player();
        var host = StrategosServer.get();
        BlockPos hidden = rt.space().origin().offset(24, 1, 24);
        BlockState baseline = level.getBlockState(hidden);
        BlockState live = Blocks.DIAMOND_BLOCK.defaultBlockState();
        spawn(rt, FACTION_0, OWN);
        var state = new Object() {
            @Nullable Vec3 positionBeforeSwitch;
        };
        h.startSequence()
                .thenWaitUntil(() -> {
                    chunksSent(rt, viewer, OWN, HIDDEN_CORNER);
                    check(!core(rt).queries().visibleCell(0, 24, 24), "test column must be in fog");
                })
                .thenExecute(() -> {
                    level.setBlock(hidden, live, Block.UPDATE_ALL);
                    viewer.capture().clear();
                    host.matches().join(rt, player.getUUID(), PlayerSlot.ADMIN, ObserverScope.ofFaction(FACTION_0));
                    host.net().joined(rt, player, PlayerSlot.ADMIN);
                })
                .thenWaitUntil(() -> {
                    viewer.poll();
                    check(chunkBlock(level, viewer, hidden).equals(baseline), "faction observer saw the fogged block");
                })
                .thenExecute(() -> {
                    viewer.capture().clear();
                    state.positionBeforeSwitch = player.position();
                    host.matches().join(rt, player.getUUID(), PlayerSlot.ADMIN, ObserverScope.ALL);
                    host.net().joined(rt, player, PlayerSlot.ADMIN);
                })
                .thenWaitUntil(() -> {
                    viewer.poll();
                    check(chunkBlock(level, viewer, hidden).equals(live), "full observer kept the masked chunk");
                    check(player.position().equals(state.positionBeforeSwitch), "observer moved while switching scope");
                })
                .thenExecute(viewer::close)
                .thenSucceed();
    }

    private static byte[] chunkBytes(ServerLevel level, ClientboundLevelChunkWithLightPacket packet) {
        var wire = new RegistryFriendlyByteBuf(Unpooled.buffer(), level.registryAccess());
        try {
            ClientboundLevelChunkWithLightPacket.STREAM_CODEC.encode(wire, packet);
            byte[] bytes = new byte[wire.readableBytes()];
            wire.readBytes(bytes);
            return bytes;
        } finally {
            wire.release();
        }
    }

    private static byte[] lightBytes(ClientboundLightUpdatePacket packet) {
        var wire = new FriendlyByteBuf(Unpooled.buffer());
        try {
            ClientboundLightUpdatePacket.STREAM_CODEC.encode(wire, packet);
            byte[] bytes = new byte[wire.readableBytes()];
            wire.readBytes(bytes);
            return bytes;
        } finally {
            wire.release();
        }
    }

    private static List<BlockState> blockUpdates(MockViewer viewer, BlockPos target) {
        List<BlockState> states = new ArrayList<>();
        for (var packet : viewer.capture().of(ClientboundBlockUpdatePacket.class)) {
            if (packet.getPos().equals(target)) states.add(packet.getBlockState());
        }
        for (var packet : viewer.capture().of(ClientboundSectionBlocksUpdatePacket.class)) {
            packet.runUpdates((pos, state) -> {
                if (pos.equals(target)) states.add(state);
            });
        }
        return states;
    }

    private static ClientboundLevelChunkWithLightPacket chunkPacket(MockViewer viewer, BlockPos target) {
        var pos = new ChunkPos(target);
        return viewer.capture().of(ClientboundLevelChunkWithLightPacket.class).stream()
                .filter(p -> p.getX() == pos.x && p.getZ() == pos.z)
                .findFirst()
                .orElseThrow(() -> new GameTestAssertException("arena chunk did not reach the viewer"));
    }

    private static BlockState chunkBlock(ServerLevel level, MockViewer viewer, BlockPos target) {
        var packet = chunkPacket(viewer, target);
        var buffer = packet.getChunkData().getReadBuffer();
        try {
            var section = new LevelChunkSection(level.registryAccess().registryOrThrow(Registries.BIOME));
            int last = level.getSectionIndex(target.getY());
            for (int i = 0; i <= last; i++) section.read(buffer);
            return section.getBlockState(target.getX() & 15, target.getY() & 15, target.getZ() & 15);
        } finally {
            buffer.release();
        }
    }

    @StrategosTest(batch = "fog_no_match_pairs", solo = true, timeoutTicks = 200)
    public static void ordinaryPlayersDoNotScheduleStrategosTrackingRepairs(GameTestHelper h) {
        var server = StrategosServer.get();
        var level = h.getLevel();
        var at = h.absolutePos(BlockPos.ZERO);
        var first = MockViewer.join(level, "stg-fog-normal-a", at.getX(), at.getY() + 16, at.getZ(), 2);
        var second = MockViewer.join(level, "stg-fog-normal-b", at.getX() + 2, at.getY() + 16, at.getZ(), 2);
        var state = new Object() {
            @Nullable MatchRuntime active;

            int registryReads;
        };
        var isolated = new TrackerRefresher(
                server.server(),
                () -> {
                    state.registryReads++;
                    return server.matches();
                },
                server.interest());

        h.startSequence()
                .thenWaitUntil(() -> {
                    var entries = level.getChunkSource().chunkMap.entityMap;
                    check(entries.containsKey(first.player().getId()), "first player has no vanilla tracker");
                    check(entries.containsKey(second.player().getId()), "second player has no vanilla tracker");
                    check(server.server().getTickCount() % 5 == 1, "waiting for a periodic tracker tick");
                })
                .thenExecute(() -> {
                    check(server.matches().all().isEmpty(), "ordinary pairing fixture must have no matches");
                    isolated.chunkSent(first.player(), level, first.player().chunkPosition());
                    isolated.chunkSent(second.player(), level, second.player().chunkPosition());
                    check(
                            isolated.pendingChunks() == 0,
                            "empty server allocated chunk-send state for ordinary players");
                    // With no pending chunks only a periodic refresh reads the registry inside tick().
                    int before = state.registryReads;
                    isolated.tick();
                    check(state.registryReads > before, "empty server skipped the periodic refresh");
                    check(isolated.targetedPairs() == 0, "ordinary player pairs reached Strategos tracking");
                    check(isolated.trackedViews() == 0, "empty server allocated tracking views for ordinary players");

                    // Also prove ordinary non-match players remain zero-overhead while an active match is
                    // running.
                    MatchRuntime rt = fogMatch(h);
                    spawn(rt, FACTION_0, OWN);
                    state.active = rt;
                })
                .thenWaitUntil(() -> {
                    MatchRuntime rt = present(state.active, "active match not created");
                    check(core(rt).queries().unitHandlesOf(FACTION_0).length == 1, "active match unit not spawned");
                    check(server.server().getTickCount() % 5 == 1, "waiting for periodic tick with active match");
                })
                .thenExecute(() -> {
                    check(!server.matches().all().isEmpty(), "active match must be registered");
                    isolated.chunkSent(first.player(), level, first.player().chunkPosition());
                    isolated.chunkSent(second.player(), level, second.player().chunkPosition());
                    check(
                            isolated.pendingChunks() == 0,
                            "active match queued chunk-send repairs for ordinary non-match players");
                    int before = state.registryReads;
                    isolated.tick();
                    check(state.registryReads > before, "active match skipped the periodic refresh");
                    check(
                            isolated.targetedPairs() == 0,
                            "ordinary non-match players triggered tracking repairs during an active match");
                    check(
                            isolated.trackedViews() == 0,
                            "ordinary non-match players grew Strategos tracking view state during an active"
                                    + " match");
                    first.close();
                    second.close();
                })
                .thenSucceed();
    }

    /**
     * FOW-07.2: an enemy outside vision is never paired to the viewer, though it stands inside vanilla's tracking
     * range, while a visible enemy, the control, is; the viewer's own unit is paired too.
     */
    @StrategosTest(timeoutTicks = 200)
    public static void aHiddenEnemyIsNeverPaired(GameTestHelper h) {
        MatchRuntime rt = fogMatch(h);
        spawn(rt, FACTION_0, OWN);
        spawn(rt, FACTION_1, IN_VISION);
        spawn(rt, FACTION_1, OUT_OF_VISION);
        ServerLevel level = h.getLevel();
        var state = new Object() {
            @Nullable MockViewer viewer;

            int own;
            int visible;
            int hidden;
        };
        h.startSequence()
                .thenWaitUntil(() -> {
                    int[] own = core(rt).queries().unitHandlesOf(FACTION_0);
                    check(own.length == 1 && core(rt).queries().unitHandlesOf(FACTION_1).length == 2, "not spawned");
                    state.own = own[0];
                    state.visible = enemyNear(rt, IN_VISION);
                    state.hidden = enemyNear(rt, OUT_OF_VISION);
                    bodyId(rt, state.own);
                    bodyId(rt, state.visible);
                    bodyId(rt, state.hidden);
                })
                .thenWaitUntil(() -> {
                    check(vision(rt).visibility(0).isVisible(state.visible), "the near enemy is not visible yet");
                    check(!vision(rt).visibility(0).isVisible(state.hidden), "the far enemy is visible");
                })
                .thenExecute(() -> state.viewer = viewerAtOwn(level, rt, "fogviewer"))
                .thenWaitUntil(() -> chunksSent(rt, viewer(state.viewer), OWN, IN_VISION, OUT_OF_VISION))
                .thenWaitUntil(() -> {
                    MockViewer viewer = viewer(state.viewer);
                    viewer.poll();
                    Set<Integer> added = added(viewer);
                    check(added.contains(bodyId(rt, state.own)), "own body not paired yet");
                    check(added.contains(bodyId(rt, state.visible)), "the visible enemy not paired yet (control)");
                })
                .thenExecuteAfter(20, () -> {
                    MockViewer viewer = viewer(state.viewer);
                    viewer.poll();
                    check(
                            !added(viewer).contains(bodyId(rt, state.hidden)),
                            "the hidden enemy was paired with the viewer");
                    check(!vision(rt).visibility(0).isVisible(state.hidden), "the far enemy became visible");
                    viewer.close();
                })
                .thenSucceed();
    }

    /**
     * FOW-07.3: an enemy walking into faction 0's vision is paired within {@value #PAIRS_WITHIN} ticks of the tick its
     * cell is first seen; walking out, it is unpaired within {@value #UNPAIRS_WITHIN} ticks of the first tick its cell
     * is no longer seen (the index's hysteresis, then the tracker refresh).
     */
    @StrategosTest(timeoutTicks = 800)
    public static void pairsWithin6UnpairsWithin15(GameTestHelper h) {
        MatchRuntime rt = fogMatch(h);
        spawn(rt, FACTION_0, OWN);
        spawn(rt, FACTION_1, OUT_OF_VISION);
        ServerLevel level = h.getLevel();
        var state = new Object() {
            @Nullable MockViewer viewer;

            int phase;
            int enemy;
            int enemyId;
            long settleAt;
            long visibleAt = -1;
            long leftAt = -1;
        };
        h.onEachTick(() -> {
            long tick = h.getTick();
            switch (state.phase) {
                case 0 -> {
                    if (core(rt).queries().unitHandlesOf(FACTION_0).length == 1
                            && core(rt).queries().unitHandlesOf(FACTION_1).length == 1
                            && rt.bodies().get(core(rt).queries().unitHandlesOf(FACTION_1)[0]) != null) {
                        state.enemy = core(rt).queries().unitHandlesOf(FACTION_1)[0];
                        state.enemyId = bodyId(rt, state.enemy);
                        state.viewer = viewerAtOwn(level, rt, "fogpairing");
                        state.settleAt = tick + 40;
                        state.phase = 1;
                    }
                }
                case 1 -> {
                    MockViewer viewer = viewer(state.viewer);
                    viewer.poll();
                    if (tick % 20 == 0) {
                        viewer.moved();
                    }
                    if (tick >= state.settleAt
                            && viewer.chunks().contains(chunkOf(rt, OWN))
                            && viewer.chunks().contains(chunkOf(rt, IN_VISION))
                            && viewer.chunks().contains(chunkOf(rt, OUT_OF_VISION))) {
                        viewer.moved();
                        viewer.poll();
                        check(!added(viewer).contains(state.enemyId), "the enemy was paired before it was seen");
                        rt.submit(PlayerSlot.ADMIN, Move.replace(UnitSet.of(state.enemy), IN_VISION));
                        state.phase = 2;
                    }
                }
                case 2 -> {
                    MockViewer viewer = viewer(state.viewer);
                    viewer.poll();
                    if (state.visibleAt < 0 && inVisionOf0(rt, state.enemy)) {
                        state.visibleAt = tick;
                    }
                    if (added(viewer).contains(state.enemyId)) {
                        check(state.visibleAt >= 0, "the enemy was paired before its cell was seen");
                        check(
                                tick - state.visibleAt <= PAIRS_WITHIN,
                                "paired " + (tick - state.visibleAt) + " ticks after entering vision");
                        rt.submit(PlayerSlot.ADMIN, Move.replace(UnitSet.of(state.enemy), OUT_OF_VISION));
                        state.phase = 3;
                    }
                }
                case 3 -> {
                    MockViewer viewer = viewer(state.viewer);
                    viewer.poll();
                    if (state.leftAt < 0 && !inVisionOf0(rt, state.enemy)) {
                        state.leftAt = tick;
                    }
                    if (removed(viewer, state.enemyId)) {
                        check(state.leftAt >= 0, "the enemy was unpaired while still in vision");
                        check(
                                tick - state.leftAt <= UNPAIRS_WITHIN,
                                "unpaired " + (tick - state.leftAt) + " ticks after leaving vision");
                        viewer.close();
                        state.phase = 4;
                        h.succeed();
                    }
                }
                default -> {}
            }
        });
    }

    /**
     * UI-16.2: {@code unit_summary} (minimap dot data) holds the viewer's own unit and a visible enemy, never a fogged
     * enemy.
     */
    @StrategosTest(timeoutTicks = 200)
    public static void noDotDataForFoggedUnits(GameTestHelper h) {
        MatchRuntime rt = fogMatch(h);
        spawn(rt, FACTION_0, OWN);
        spawn(rt, FACTION_1, IN_VISION);
        spawn(rt, FACTION_1, OUT_OF_VISION);
        ServerLevel level = h.getLevel();
        var state = new Object() {
            @Nullable MockViewer viewer;

            int own;
            int visible;
            int fogged;
        };
        h.startSequence()
                .thenWaitUntil(() -> {
                    int[] own = core(rt).queries().unitHandlesOf(FACTION_0);
                    check(own.length == 1 && core(rt).queries().unitHandlesOf(FACTION_1).length == 2, "not spawned");
                    state.own = own[0];
                    state.visible = enemyNear(rt, IN_VISION);
                    state.fogged = enemyNear(rt, OUT_OF_VISION);
                })
                .thenWaitUntil(() -> {
                    check(vision(rt).visibility(0).isVisible(state.visible), "near enemy not yet visible");
                    check(!vision(rt).visibility(0).isVisible(state.fogged), "far enemy should stay fogged");
                })
                .thenExecute(() -> state.viewer = viewerAtOwn(level, rt, "fogdots"))
                .thenExecuteAfter(40, () -> {
                    MockViewer viewer = viewer(state.viewer);
                    viewer.poll();
                    viewer.capture().clear();
                })
                .thenExecuteAfter(20, () -> {
                    MockViewer viewer = viewer(state.viewer);
                    viewer.poll();
                    List<UnitSummary> frames = new ArrayList<>();
                    for (ClientboundCustomPayloadPacket p : viewer.capture().of(ClientboundCustomPayloadPacket.class)) {
                        if (p.payload() instanceof UnitSummaryPayload s
                                && s.summary().matchId() == rt.id().value()) {
                            frames.add(s.summary());
                        }
                    }
                    check(!frames.isEmpty(), "no unit_summary reached the viewer");
                    for (UnitSummary frame : frames) {
                        Set<Integer> indices = new HashSet<>();
                        frame.units().forEach(e -> indices.add(e.index()));
                        check(indices.contains(Handle.index(state.own)), "own unit missing from summary");
                        check(
                                indices.contains(Handle.index(state.visible)),
                                "visible enemy missing from summary (positive control)");
                        check(
                                !indices.contains(Handle.index(state.fogged)),
                                "fogged enemy reached the client as dot data");
                        check(indices.size() == 2, "summary holds " + indices.size() + " units, not 2");
                    }
                    viewer.close();
                })
                .thenSucceed();
    }

    /**
     * MATCH-07.2: with {@code revealMap}, FogGate shows every body to every participant — the enemy outside faction 0's
     * vision included.
     */
    @StrategosTest(timeoutTicks = 200)
    public static void aRevealedMapShowsEverything(GameTestHelper h) {
        MatchRuntime rt = fogMatch(h);
        rt.submit(PlayerSlot.ADMIN, new RuleChange("revealMap", "true"));
        spawn(rt, FACTION_0, OWN);
        spawn(rt, FACTION_1, OUT_OF_VISION);
        ServerLevel level = h.getLevel();
        var state = new Object() {
            @Nullable MockViewer viewer;
        };
        h.startSequence()
                .thenWaitUntil(() -> {
                    int[] own = core(rt).queries().unitHandlesOf(FACTION_0);
                    int[] enemy = core(rt).queries().unitHandlesOf(FACTION_1);
                    check(own.length == 1 && enemy.length == 1, "not spawned yet");
                    check(rt.bodies().get(own[0]) != null && rt.bodies().get(enemy[0]) != null, "no bodies yet");
                    check(core(rt).queries().config().rules().play().revealMap(), "revealMap not on");
                })
                .thenExecute(() -> state.viewer = viewerAtOwn(level, rt, "revealed"))
                .thenWaitUntil(() -> chunksSent(rt, viewer(state.viewer), OWN, OUT_OF_VISION))
                .thenWaitUntil(() -> {
                    MockViewer viewer = viewer(state.viewer);
                    viewer.moved();
                    viewer.poll();
                    int own = core(rt).queries().unitHandlesOf(FACTION_0)[0];
                    int enemy = core(rt).queries().unitHandlesOf(FACTION_1)[0];
                    Set<Integer> added = added(viewer);
                    check(added.contains(bodyId(rt, own)), "own body not paired yet under revealMap");
                    check(added.contains(bodyId(rt, enemy)), "enemy body not paired yet under revealMap");
                })
                .thenExecute(() -> {
                    int enemy = core(rt).queries().unitHandlesOf(FACTION_1)[0];
                    check(vision(rt).visibility(0).isVisible(enemy), "revealMap should make the enemy visible");
                    viewer(state.viewer).close();
                })
                .thenSucceed();
    }

    /**
     * FOW-02.3 + T7c: locked allies share vision so a stationary viewer pairs an enemy seen only by its ally, unpairs
     * it within 15 ticks when the ally leaves (without the viewer moving), never pairs an enemy outside both allies'
     * sight, and keeps unseated outsiders denied while explicit ADMIN observers see all.
     */
    @StrategosTest(arena = "arena_flat_48", timeoutTicks = 600)
    public static void alliedVisionPairsEnemyForStationaryViewerAndUnpairsOnRetreat(GameTestHelper h) {
        MatchRuntime rt = teamFogMatch(h, false);
        spawn(rt, FACTION_0, OWN);
        spawn(rt, FACTION_1, new Vec2d(22, 4));
        spawn(rt, FACTION_2, OUT_OF_VISION);
        spawn(rt, FACTION_2, HIDDEN_CORNER);
        ServerLevel level = h.getLevel();
        var state = new Object() {
            @Nullable MockViewer viewer;

            @Nullable MockViewer outsider;

            @Nullable MockViewer observer;

            int ally;
            int allySeen;
            int hidden;
            int allySeenId;
            int hiddenId;
            long leftAt = -1;
            int phase;
        };
        h.onEachTick(() -> {
            long tick = h.getTick();
            switch (state.phase) {
                case 0 -> {
                    int[] own = core(rt).queries().unitHandlesOf(FACTION_0);
                    int[] ally = core(rt).queries().unitHandlesOf(FACTION_1);
                    int[] enemies = core(rt).queries().unitHandlesOf(FACTION_2);
                    if (own.length == 1 && ally.length == 1 && enemies.length == 2) {
                        int a = enemies[0];
                        int b = enemies[1];
                        boolean aNear = dist2(core(rt).queries().unit(a), OUT_OF_VISION.x(), OUT_OF_VISION.z())
                                < dist2(core(rt).queries().unit(b), OUT_OF_VISION.x(), OUT_OF_VISION.z());
                        state.ally = ally[0];
                        state.allySeen = aNear ? a : b;
                        state.hidden = aNear ? b : a;
                        if (rt.bodies().get(state.allySeen) != null
                                && rt.bodies().get(state.hidden) != null
                                && vision(rt).visibility(0).isVisible(state.allySeen)
                                && !vision(rt).visibility(0).isVisible(state.hidden)) {
                            state.allySeenId = bodyId(rt, state.allySeen);
                            state.hiddenId = bodyId(rt, state.hidden);
                            state.viewer = viewerAtOwn(level, rt, "teamfogview");
                            state.outsider = MockViewer.join(
                                    level,
                                    "teamfogout",
                                    rt.space().origin().getX() + OWN.x(),
                                    rt.space().origin().getY() + 2,
                                    rt.space().origin().getZ() + OWN.z(),
                                    2);
                            state.observer = MockViewer.join(
                                    level,
                                    "teamfogobs",
                                    rt.space().origin().getX() + OWN.x(),
                                    rt.space().origin().getY() + 2,
                                    rt.space().origin().getZ() + OWN.z(),
                                    2);
                            StrategosServer.get()
                                    .matches()
                                    .join(rt, state.observer.player().getUUID(), PlayerSlot.ADMIN);
                            state.phase = 1;
                        }
                    }
                }
                case 1 -> {
                    MockViewer viewer = viewer(state.viewer);
                    MockViewer outsider = viewer(state.outsider);
                    MockViewer observer = viewer(state.observer);
                    viewer.poll();
                    outsider.poll();
                    observer.poll();
                    if (viewer.chunks().contains(chunkOf(rt, OUT_OF_VISION))
                            && viewer.chunks().contains(chunkOf(rt, HIDDEN_CORNER))
                            && added(viewer).contains(state.allySeenId)
                            && added(observer).contains(state.hiddenId)) {
                        check(!added(viewer).contains(state.hiddenId), "hidden enemy paired to allied viewer");
                        check(!added(outsider).contains(state.allySeenId), "unseated outsider paired a match unit");
                        check(!added(outsider).contains(state.hiddenId), "unseated outsider paired a hidden unit");
                        outsider.close();
                        observer.close();
                        // Move ally away without ever moving the stationary viewer.
                        rt.submit(PlayerSlot.ADMIN, Move.replace(UnitSet.of(state.ally), OWN));
                        state.phase = 2;
                    }
                }
                case 2 -> {
                    MockViewer viewer = viewer(state.viewer);
                    viewer.poll();
                    if (state.leftAt < 0 && !inVisionOf0(rt, state.allySeen)) {
                        state.leftAt = tick;
                    }
                    if (removed(viewer, state.allySeenId)) {
                        check(state.leftAt >= 0, "enemy unpaired while still in allied sight");
                        check(
                                tick - state.leftAt <= UNPAIRS_WITHIN,
                                "stationary viewer unpaired " + (tick - state.leftAt) + " ticks after ally left");
                        viewer.close();
                        state.phase = 3;
                        h.succeed();
                    }
                }
                default -> {}
            }
        });
    }

    /**
     * FOW-03.3 + T8: an enemy building scouted via an ally and destroyed while fogged stays in the separate
     * {@code building_memory} channel (while an unscouted building stays absent from both live and memory), survives
     * full {@link MatchData} save and reload together with ally-received exploration at identical state hash, and
     * clears once positively re-scouted empty.
     */
    @StrategosTest(arena = "arena_flat_48", timeoutTicks = 600)
    public static void buildingMemoryAndSharedExplorationSurviveSaveAndLoad(GameTestHelper h) {
        MatchRuntime rt = teamFogMatch(h, true);
        spawn(rt, FACTION_0, OWN);
        spawn(rt, FACTION_1, new Vec2d(22, 10));
        rt.submit(PlayerSlot.ADMIN, new SpawnBuilding(HOUSE, FACTION_2, 24, 8, 0));
        rt.submit(PlayerSlot.ADMIN, new SpawnBuilding(HOUSE, FACTION_2, 36, 36, 0));
        ServerLevel level = h.getLevel();
        var state = new Object() {
            int scoutedBuilding;
            int unscoutedBuilding;
            int allyUnit;
            int ownUnit;

            @Nullable MockViewer viewer;

            @Nullable MatchRuntime reloaded;
        };
        h.startSequence()
                .thenWaitUntil(() -> {
                    var buildings = core(rt).queries().buildings();
                    check(buildings.size() == 2, "two enemy houses not spawned yet");
                    check(core(rt).queries().unitHandlesOf(FACTION_0).length == 1, "own unit missing");
                    check(core(rt).queries().unitHandlesOf(FACTION_1).length == 1, "ally unit missing");
                    state.ownUnit = core(rt).queries().unitHandlesOf(FACTION_0)[0];
                    state.allyUnit = core(rt).queries().unitHandlesOf(FACTION_1)[0];
                    for (var b : buildings) {
                        if (b.footprint().anchorX() == 24) state.scoutedBuilding = b.handle();
                        else state.unscoutedBuilding = b.handle();
                    }
                    check(
                            core(rt).buildingMemory(FACTION_0).buildings().stream()
                                    .anyMatch(s -> s.handle() == state.scoutedBuilding),
                            "faction 0 has not observed the ally-scouted building yet");
                    check(
                            core(rt).buildingMemory(FACTION_0).buildings().stream()
                                    .noneMatch(s -> s.handle() == state.unscoutedBuilding),
                            "unscouted enemy building leaked into memory");
                    check(
                            vision(rt).grid(0).isExplored(VisionGrid.cellOf(22), VisionGrid.cellOf(10)),
                            "ally exploration not shared yet");
                })
                .thenExecute(() -> rt.submit(PlayerSlot.ADMIN, Move.replace(UnitSet.of(state.allyUnit), OWN)))
                .thenWaitUntil(() -> check(
                        vision(rt).grid(0).count(VisionGrid.cellOf(24), VisionGrid.cellOf(8)) == 0
                                && vision(rt).grid(0).count(VisionGrid.cellOf(26), VisionGrid.cellOf(10)) == 0,
                        "ally has not left the scouted building's sight yet"))
                .thenExecute(() -> {
                    rt.submit(PlayerSlot.ADMIN, new Demolish(state.scoutedBuilding));
                    state.viewer = viewerAtOwn(level, rt, "fogmemview");
                })
                .thenWaitUntil(() -> {
                    MockViewer viewer = viewer(state.viewer);
                    viewer.poll();
                    check(
                            !core(rt).queries().buildings().stream().anyMatch(b -> b.handle() == state.scoutedBuilding),
                            "scouted building not demolished yet");
                    List<BuildingMemoryState> memories = new ArrayList<>();
                    List<BuildingState> lives = new ArrayList<>();
                    for (ClientboundCustomPayloadPacket p : viewer.capture().of(ClientboundCustomPayloadPacket.class)) {
                        if (p.payload() instanceof BuildingMemoryStatePayload m
                                && m.state().matchId() == rt.id().value()) {
                            memories.add(m.state());
                        } else if (p.payload() instanceof BuildingStatePayload b
                                && b.state().matchId() == rt.id().value()) {
                            lives.add(b.state());
                        }
                    }
                    check(!memories.isEmpty() && !lives.isEmpty(), "waiting for building_memory and building_state");
                    BuildingMemoryState lastMem = memories.getLast();
                    BuildingState lastLive = lives.getLast();
                    check(
                            lastMem.entries().stream().anyMatch(e -> e.handle() == state.scoutedBuilding),
                            "destroyed fogged building missing from building_memory (positive control)");
                    check(
                            lastMem.entries().stream().noneMatch(e -> e.handle() == state.unscoutedBuilding),
                            "unscouted enemy building leaked into building_memory");
                    check(
                            lastLive.buildings().stream()
                                    .noneMatch(e -> e.handle() == state.scoutedBuilding
                                            || e.handle() == state.unscoutedBuilding),
                            "hidden or demolished enemy building leaked into live building_state");
                })
                .thenExecute(() -> {
                    viewer(state.viewer).close();
                    MatchRegistry registry = StrategosServer.get().matches();
                    long hashBefore = core(rt).stateHash();
                    MatchData data = present(rt.data(), "persistent fog match has no MatchData");
                    MatchRecord record = present(registry.record(rt.id()), "persistent fog match has no record");
                    CompoundTag saved = data.save(new CompoundTag(), level.registryAccess());
                    registry.unload(rt.id());
                    MatchRuntime back = registry.restore(level, record, MatchData.load(rt.id(), saved));
                    state.reloaded = back;
                    check(core(back).stateHash() == hashBefore, "save/reload changed fog state hash");
                    check(
                            core(back).buildingMemory(FACTION_0).buildings().stream()
                                    .anyMatch(s -> s.handle() == state.scoutedBuilding),
                            "building memory ghost lost across save/reload");
                    check(
                            vision(back).grid(0).isExplored(VisionGrid.cellOf(22), VisionGrid.cellOf(10)),
                            "shared ally exploration lost across save/reload");
                    registry.resume(back.id());
                    back.submit(PlayerSlot.ADMIN, Move.replace(UnitSet.of(state.ownUnit), new Vec2d(25, 9)));
                })
                .thenWaitUntil(() -> {
                    MatchRuntime back = present(state.reloaded, "no reloaded match");
                    check(
                            core(back).buildingMemory(FACTION_0).buildings().isEmpty(),
                            "re-scouting the demolished site did not clear its building memory ghost");
                })
                .thenSucceed();
    }

    @StrategosTest(timeoutTicks = 300)
    public static void entitySoundIsSuppressedAndPathParticlesStayWithTheOperator(GameTestHelper h) {
        MatchRuntime rt = fogMatch(h);
        spawn(rt, FACTION_0, OWN);
        ServerLevel level = h.getLevel();
        var state = new Object() {
            int handle;

            @Nullable MockViewer operator;

            @Nullable MockViewer outsider;
        };
        h.startSequence()
                .thenWaitUntil(() -> {
                    int[] handles = core(rt).queries().unitHandlesOf(FACTION_0);
                    check(handles.length == 1, "sound fixture needs one body");
                    state.handle = handles[0];
                    bodyId(rt, state.handle);
                })
                .thenExecute(() -> {
                    var body = java.util.Objects.requireNonNull(rt.bodies().get(state.handle));
                    state.operator = MockViewer.join(level, "stg-path-op", body.getX(), body.getY() + 1, body.getZ(), 2)
                            .operator(2);
                    state.outsider =
                            MockViewer.join(level, "stg-path-peer", body.getX() + 1, body.getY() + 1, body.getZ(), 2);
                    rt.submit(PlayerSlot.ADMIN, Move.replace(UnitSet.of(state.handle), OUT_OF_VISION));
                })
                .thenWaitUntil(() -> {
                    var path = core(rt).queries().path(state.handle);
                    check(path != null && path.waypoints().count() > 0, "diagnostic path not ready");
                })
                .thenExecute(() -> {
                    MockViewer operator = viewer(state.operator);
                    var body = java.util.Objects.requireNonNull(rt.bodies().get(state.handle));
                    level.playSeededSound(
                            null, operator.player(), SoundEvents.NOTE_BLOCK_BELL, SoundSource.NEUTRAL, 1, 1, 1L);
                    level.playSeededSound(null, body, SoundEvents.NOTE_BLOCK_BELL, SoundSource.NEUTRAL, 1, 1, 2L);
                    level.getServer()
                            .getCommands()
                            .performPrefixedCommand(
                                    operator.player().createCommandSourceStack(), "strategos nav path " + state.handle);
                })
                .thenExecuteAfter(1, () -> {
                    MockViewer operator = viewer(state.operator);
                    MockViewer outsider = viewer(state.outsider);
                    operator.poll();
                    outsider.poll();
                    var heard = outsider.capture().of(ClientboundSoundEntityPacket.class);
                    check(
                            heard.stream()
                                    .anyMatch(
                                            p -> p.getId() == operator.player().getId()),
                            "nearby outsider missed the vanilla non-unit sound control");
                    check(
                            heard.stream().noneMatch(p -> p.getId() == bodyId(rt, state.handle)),
                            "hidden unit leaked an entity-sound packet");
                    check(
                            !operator.capture()
                                    .of(ClientboundLevelParticlesPacket.class)
                                    .isEmpty(),
                            "invoking operator missed its path marker control");
                    check(
                            outsider.capture()
                                    .of(ClientboundLevelParticlesPacket.class)
                                    .isEmpty(),
                            "unseated outsider got the operator's path marker");
                    operator.close();
                    outsider.close();
                })
                .thenSucceed();
    }

    /**
     * FOW-05: vanilla equipment packets follow authorized pairing; a hidden enemy never sends equipment updates while
     * a visible control enemy does.
     */
    @StrategosTest(timeoutTicks = 250)
    public static void equipmentUpdatesFollowAuthorizedPairingOnly(GameTestHelper h) {
        MatchRuntime rt = fogMatch(h);
        spawn(rt, FACTION_0, OWN);
        spawn(rt, FACTION_1, IN_VISION);
        spawn(rt, FACTION_1, OUT_OF_VISION);
        ServerLevel level = h.getLevel();
        var state = new Object() {
            @Nullable MockViewer viewer;

            int visible;
            int hidden;
        };
        h.startSequence()
                .thenWaitUntil(() -> {
                    check(
                            core(rt).queries().unitHandlesOf(FACTION_0).length == 1
                                    && core(rt).queries().unitHandlesOf(FACTION_1).length == 2,
                            "units not spawned");
                    state.visible = enemyNear(rt, IN_VISION);
                    state.hidden = enemyNear(rt, OUT_OF_VISION);
                    bodyId(rt, state.visible);
                    bodyId(rt, state.hidden);
                    check(
                            vision(rt).visibility(0).isVisible(state.visible)
                                    && !vision(rt).visibility(0).isVisible(state.hidden),
                            "fog precondition failed");
                })
                .thenExecute(() -> state.viewer = viewerAtOwn(level, rt, "fogequip"))
                .thenWaitUntil(() -> {
                    MockViewer viewer = viewer(state.viewer);
                    chunksSent(rt, viewer, OWN, IN_VISION, OUT_OF_VISION);
                    check(added(viewer).contains(bodyId(rt, state.visible)), "visible enemy not paired yet");
                })
                .thenExecute(() -> {
                    MockViewer viewer = viewer(state.viewer);
                    viewer.capture().clear();
                    var net = StrategosServer.get().net();
                    net.equipment(
                            present(rt.bodies().get(state.visible), "visible body gone"),
                            new ItemStack(Items.IRON_AXE),
                            ItemStack.EMPTY);
                    net.equipment(
                            present(rt.bodies().get(state.hidden), "hidden body gone"),
                            new ItemStack(Items.IRON_PICKAXE),
                            ItemStack.EMPTY);
                })
                .thenExecuteAfter(2, () -> {
                    MockViewer viewer = viewer(state.viewer);
                    viewer.poll();
                    var packets = viewer.capture().of(ClientboundSetEquipmentPacket.class);
                    check(
                            packets.stream().anyMatch(p -> p.getEntity() == bodyId(rt, state.visible)),
                            "visible enemy equipment positive control missing");
                    check(
                            packets.stream().noneMatch(p -> p.getEntity() == bodyId(rt, state.hidden)),
                            "hidden enemy leaked an equipment packet");
                    viewer.close();
                })
                .thenSucceed();
    }

    /**
     * FOW-05: mock-player positive and negative controls for {@code unit_hud}, {@code unit_detail},
     * {@code deposit_state}, block-break progress FX, scoreboard teams and fog-masked {@code territory}.
     */
    @StrategosTest(arena = "arena_flat_48", timeoutTicks = 400)
    public static void outboundChannelsRespectFogWithPositiveAndNegativeControls(GameTestHelper h) {
        var options = new MatchOptions(
                SimHarness.DEFAULT_SEED,
                2,
                false,
                MatchSource.GAMETEST,
                null,
                MetricsSink.none(),
                Math.floor(h.getBounds().minY) + 1,
                null,
                PlayRules.DEFAULTS);
        MatchRuntime rt = MatchFixture.create(h, options);
        rt.initializeDiplomacy(
                new DiplomacySetup(DiplomacyState.identity(2).lockTeams().snapshot()));
        var centre = new TemplateId("strategos:building/civic_centre");
        var mine = new TemplateId("strategos:building/iron_mine");
        rt.submit(PlayerSlot.ADMIN, new SpawnBuilding(centre, FACTION_0, 2, 2, 0));
        rt.submit(PlayerSlot.ADMIN, new SpawnBuilding(centre, FACTION_1, 34, 34, 0));
        rt.submit(PlayerSlot.ADMIN, new SpawnDeposit(mine, 14, 14));
        rt.submit(PlayerSlot.ADMIN, new SpawnDeposit(mine, 36, 22));
        spawn(rt, FACTION_0, new Vec2d(6, 10));
        spawn(rt, FACTION_1, new Vec2d(10, 10));
        spawn(rt, FACTION_1, new Vec2d(36, 10));
        ServerLevel level = h.getLevel();
        var state = new Object() {
            @Nullable MockViewer viewer;

            int own;
            int visible;
            int hidden;
            boolean closed;
        };
        h.onEachTick(() -> {
            if (state.viewer != null && !state.closed) {
                state.viewer.poll();
            }
        });
        h.startSequence()
                .thenWaitUntil(() -> {
                    int[] own = core(rt).queries().unitHandlesOf(FACTION_0);
                    int[] foes = core(rt).queries().unitHandlesOf(FACTION_1);
                    check(own.length == 1 && foes.length == 2, "units not spawned");
                    check(core(rt).queries().buildings().size() == 2, "centres not spawned");
                    check(
                            core(rt).queries().nodes().stream()
                                            .filter(n -> n.kind() == dev.strategos.core.sim.nav.MaterialKind.DEPOSIT)
                                            .count()
                                    == 2,
                            "deposits not spawned");
                    check(core(rt).territory() != null, "territory grid not built yet");
                    state.own = own[0];
                    state.visible = enemyNear(rt, new Vec2d(10, 10));
                    state.hidden = enemyNear(rt, new Vec2d(36, 10));
                    check(
                            vision(rt).visibility(0).isVisible(state.visible)
                                    && !vision(rt).visibility(0).isVisible(state.hidden),
                            "fog visibility precondition failed");
                })
                .thenExecute(() -> {
                    state.viewer = viewerAtOwn(level, rt, "fogchans");
                    rt.damage(new ExternalDamage(
                            state.visible, ExternalDamage.Kind.HACK, 20, ExternalDamage.SourceKind.NONE));
                    rt.damage(new ExternalDamage(
                            state.hidden, ExternalDamage.Kind.HACK, 20, ExternalDamage.SourceKind.NONE));
                    state.viewer.send(new UiQueryPayload(new UiQuery(List.of(state.own, state.visible, state.hidden))));
                    int y = rt.space().origin().getY() + 2;
                    FxSender.send(
                            rt,
                            new TickOutputs(
                                    core(rt).queries().tick(),
                                    BodyFrame.EMPTY,
                                    List.of(new BlockCracked(6, y, 10, 4), new BlockCracked(36, y, 36, 4))),
                            StrategosServer.get().net());
                })
                .thenExecuteAfter(25, () -> {
                    MockViewer viewer = viewer(state.viewer);
                    viewer.poll();
                    // 1. unit_hud: damaged visible enemy positive, damaged hidden enemy negative.
                    Set<Integer> hudIndices = new HashSet<>();
                    for (ClientboundCustomPayloadPacket p : viewer.capture().of(ClientboundCustomPayloadPacket.class)) {
                        if (p.payload() instanceof UnitHudPayload hp
                                && hp.hud().matchId() == rt.id().value()) {
                            for (UnitHud.Entry e : hp.hud().units()) hudIndices.add(e.index());
                        }
                    }
                    check(
                            hudIndices.contains(Handle.index(state.visible)),
                            "visible damaged enemy missing from unit_hud");
                    check(
                            !hudIndices.contains(Handle.index(state.hidden)),
                            "hidden damaged enemy leaked into unit_hud");

                    // 2. unit_detail: own unit positive, visible and hidden enemy excluded.
                    List<UnitDetail> details = new ArrayList<>();
                    for (ClientboundCustomPayloadPacket p : viewer.capture().of(ClientboundCustomPayloadPacket.class)) {
                        if (p.payload() instanceof UnitDetailPayload dp
                                && dp.detail().matchId() == rt.id().value()) {
                            details.add(dp.detail());
                        }
                    }
                    check(!details.isEmpty(), "own unit_detail positive control missing");
                    UnitDetail lastDetail = details.getLast();
                    check(
                            lastDetail.units().stream().anyMatch(u -> u.handle() == state.own),
                            "own unit missing from unit_detail");
                    check(
                            lastDetail.units().stream()
                                    .noneMatch(u -> u.handle() == state.visible || u.handle() == state.hidden),
                            "enemy unit leaked into unit_detail");

                    // 3. deposit_state: visible deposit positive, hidden deposit negative.
                    List<DepositState> depFrames = new ArrayList<>();
                    for (ClientboundCustomPayloadPacket p : viewer.capture().of(ClientboundCustomPayloadPacket.class)) {
                        if (p.payload() instanceof DepositStatePayload dp
                                && dp.state().matchId() == rt.id().value()) {
                            depFrames.add(dp.state());
                        }
                    }
                    check(!depFrames.isEmpty(), "deposit_state positive control missing");
                    DepositState lastDep = depFrames.getLast();
                    check(
                            lastDep.deposits().stream().anyMatch(d -> d.x() == 14 && d.z() == 14),
                            "visible deposit missing from deposit_state");
                    check(
                            lastDep.deposits().stream().noneMatch(d -> d.x() == 36 && d.z() == 22),
                            "hidden deposit leaked into deposit_state");

                    // 4. Block-break progress FX: visible crack positive, hidden crack negative.
                    List<Fx.Event> cracks = NetFixtures.fxOf(viewer, rt).stream()
                            .filter(e -> e.kind() == FxKind.BLOCK_CRACK)
                            .toList();
                    check(
                            cracks.stream().anyMatch(e -> (e.x8() >> 3) == 6 && (e.z8() >> 3) == 10),
                            "visible block crack positive control missing");
                    check(
                            cracks.stream().noneMatch(e -> (e.x8() >> 3) == 36 && (e.z8() >> 3) == 36),
                            "hidden block crack leaked through fog");

                    // 5. Scoreboard teams: only public connected player names, never unit bodies.
                    var teamPackets = viewer.capture().of(ClientboundSetPlayerTeamPacket.class).stream()
                            .filter(p -> p.getName()
                                    .startsWith("stg_m"
                                            + Integer.toHexString(rt.id().value()) + "_"))
                            .toList();
                    check(!teamPackets.isEmpty(), "public player-name team positive control missing");
                    for (var tp : teamPackets) {
                        for (String entry : tp.getPlayers()) {
                            check(entry.equals("fogchans"), "unexpected scoreboard team member: " + entry);
                        }
                    }

                    // 6. Territory: own territory positive, unexplored enemy base territory masked neutral.
                    var terrUpdates = new ArrayList<TerritoryUpdate>();
                    for (ClientboundCustomPayloadPacket p : viewer.capture().of(ClientboundCustomPayloadPacket.class)) {
                        if (p.payload() instanceof TerritoryPayload tp
                                && tp.update().matchId() == rt.id().value()) {
                            terrUpdates.add(tp.update());
                        }
                    }
                    check(!terrUpdates.isEmpty(), "territory positive control missing");
                    var clientTerritory = new ClientTerritory();
                    for (TerritoryUpdate u : terrUpdates) {
                        clientTerritory.accept(u);
                    }
                    TerritoryGrid clientGrid = present(clientTerritory.grid(), "territory version did not complete");
                    check(clientGrid.ownerAt(2, 2) == 0, "own territory missing from territory channel");
                    check(
                            clientGrid.ownerAt(34, 34) == -1,
                            "unexplored enemy territory leaked through fog: owner " + clientGrid.ownerAt(34, 34));
                    state.closed = true;
                    viewer.close();
                })
                .thenSucceed();
    }

    private static MockViewer viewer(@Nullable MockViewer viewer) {
        return present(viewer, "no viewer yet");
    }

    @StrategosTest(batch = "observer_commands", timeoutTicks = 200)
    public static void observerCannotIssueMatchCommands(GameTestHelper h) {
        MatchRuntime rt = fogMatch(h);
        spawn(rt, FACTION_0, OWN);
        MockViewer player = viewerAtOwn(h.getLevel(), rt, "obs-cmd-player");
        MockViewer team = observerAtOwn(h, rt, "obs-cmd-team", ObserverScope.ofFaction(FACTION_0));
        MockViewer all = observerAtOwn(h, rt, "obs-cmd-all", ObserverScope.ALL);
        var counters = StrategosServer.get().net().counters();
        var state = new Object() {
            int handle;
            int journalSize;
            Vec2d start = OWN;
        };
        h.startSequence()
                .thenWaitUntil(() -> {
                    int[] units = core(rt).queries().unitHandlesOf(FACTION_0);
                    check(units.length == 1, "waiting for the command target");
                    state.handle = units[0];
                    team.poll();
                    all.poll();
                    player.poll();
                    check(team.epoch() > 0 && all.epoch() > 0 && player.epoch() > 0, "waiting for the three joins");
                })
                .thenExecute(() -> {
                    state.journalSize = NetFixtures.envelopes(rt, -1).size();
                    UnitView unit = present(core(rt).queries().unit(state.handle), "command target disappeared");
                    state.start = new Vec2d(unit.x(), unit.z());
                    var move = Move.replace(UnitSet.of(state.handle), OUT_OF_VISION);
                    for (MockViewer observer : List.of(team, all)) {
                        observer.send(CommandsPayload.of(new CommandBatch(1, List.of(move))));
                        observer.send(new PingPayload(0, 5, 7));
                        observer.send(new ModeSwitchPayload(new ModeSwitch(true, 5, 7)));
                        observer.send(new MatchControlPayload(MatchControl.PAUSE_NOW));
                    }
                })
                .thenExecuteAfter(5, () -> {
                    player.poll();
                    check(NetFixtures.envelopes(rt, -1).size() == state.journalSize, "observer wrote the journal");
                    UnitView unit = present(core(rt).queries().unit(state.handle), "command target disappeared");
                    check(dist2(unit, state.start.x(), state.start.z()) < 0.01, "observer moved the target");
                    check(NetFixtures.payloads(player, TeamPingPayload.class).isEmpty(), "observer sent a team ping");
                    var rejections = counters.toJson().getAsJsonObject("rejections");
                    for (MockViewer observer : List.of(team, all)) {
                        String key = observer.player().getGameProfile().getName() + " " + IngressReason.OBSERVER.code();
                        check(
                                rejections.has(key) && rejections.get(key).getAsInt() == 4,
                                "observer ingress was not denied");
                    }

                    player.send(CommandsPayload.of(
                            new CommandBatch(1, List.of(Move.replace(UnitSet.of(state.handle), OUT_OF_VISION)))));
                    player.send(new PingPayload(0, 6, 7));
                })
                .thenWaitUntil(() -> {
                    player.poll();
                    check(
                            NetFixtures.envelopes(rt, -1).size() == state.journalSize + 1,
                            "player did not write the journal");
                    UnitView unit = present(core(rt).queries().unit(state.handle), "command target disappeared");
                    check(dist2(unit, state.start.x(), state.start.z()) > 1, "player's unit has not moved");
                    check(
                            NetFixtures.payloads(player, TeamPingPayload.class).size() == 1,
                            "player's ping not delivered");
                })
                .thenExecute(team::close)
                .thenExecute(all::close)
                .thenExecute(player::close)
                .thenSucceed();
    }

    @StrategosTest(arena = "arena_flat_48", batch = "observer_vision", timeoutTicks = 600)
    public static void teamObserverSeesOnlyTeamVisionWithPositiveControl(GameTestHelper h) {
        MatchRuntime rt = fogMatch(h);
        spawn(rt, FACTION_0, OWN);
        spawn(rt, FACTION_1, IN_VISION);
        spawn(rt, FACTION_1, OUT_OF_VISION);
        rt.submit(PlayerSlot.ADMIN, new SpawnBuilding(HOUSE, FACTION_0, 4, 8, 0));
        rt.submit(PlayerSlot.ADMIN, new SpawnBuilding(HOUSE, FACTION_1, 26, 8, 0));
        MockViewer team = observerAtOwn(h, rt, "obs-fog-team", ObserverScope.ofFaction(FACTION_0));
        MockViewer all = observerAtOwn(h, rt, "obs-fog-all", ObserverScope.ALL);
        var state = new Object() {
            int own;
            int near;
            int hidden;
            int hiddenBuilding;
        };
        h.startSequence()
                .thenWaitUntil(() -> {
                    chunksSent(rt, team, OWN, OUT_OF_VISION);
                    chunksSent(rt, all, OWN, OUT_OF_VISION);
                    int[] units = core(rt).queries().unitHandlesOf(FACTION_0);
                    var buildings = core(rt).queries().buildings();
                    check(
                            units.length == 1
                                    && buildings.size() == 2
                                    && core(rt).queries().unitHandlesOf(FACTION_1).length == 2,
                            "waiting for the fixture");
                    state.own = units[0];
                    state.near = enemyNear(rt, IN_VISION);
                    state.hidden = enemyNear(rt, OUT_OF_VISION);
                    state.hiddenBuilding = buildings.stream()
                            .filter(b -> b.faction() == FACTION_1.value())
                            .findFirst()
                            .orElseThrow()
                            .handle();
                    check(
                            vision(rt).visibility(0).isVisible(state.near)
                                    && !vision(rt).visibility(0).isVisible(state.hidden),
                            "waiting for team vision");
                    check(
                            added(all).containsAll(List.of(bodyId(rt, state.own), bodyId(rt, state.hidden))),
                            "all-scope tracking positive control");
                    check(
                            added(team).containsAll(List.of(bodyId(rt, state.own), bodyId(rt, state.near))),
                            "team has not paired its own and the visible enemy body");
                    check(!added(team).contains(bodyId(rt, state.hidden)), "team tracked a hidden body");
                })
                .thenExecute(() -> {
                    var net = StrategosServer.get().net();
                    int y = rt.space().origin().getY() + 2;
                    FxSender.send(
                            rt,
                            new TickOutputs(
                                    core(rt).queries().tick(),
                                    BodyFrame.EMPTY,
                                    List.of(new BlockCracked(4, y, 4, 4), new BlockCracked(24, y, 4, 4))),
                            net);
                    rt.damage(new ExternalDamage(
                            state.hidden, ExternalDamage.Kind.HACK, 20, ExternalDamage.SourceKind.NONE));
                })
                .thenExecuteAfter(20, () -> {
                    team.poll();
                    all.poll();
                    check(
                            summaryContains(team, state.own) && summaryContains(team, state.near),
                            "team summaries missed own or visible enemy units");
                    check(
                            !summaryContains(team, state.hidden) && summaryContains(all, state.hidden),
                            "hidden unit summary differs from expected scopes");
                    check(
                            NetFixtures.payloads(team, FactionStatePayload.class).stream()
                                    .map(p -> p.state().faction())
                                    .distinct()
                                    .toList()
                                    .equals(List.of(0)),
                            "team faction state should contain only faction zero");
                    check(
                            NetFixtures.payloads(all, FactionStatePayload.class).stream()
                                    .map(p -> p.state().faction())
                                    .distinct()
                                    .sorted()
                                    .toList()
                                    .equals(List.of(0, 1)),
                            "all factions' state did not reach the global observer");
                    check(
                            buildingKnown(team, FACTION_0.value())
                                    && !buildingKnown(team, FACTION_1.value())
                                    && buildingKnown(all, FACTION_1.value()),
                            "live buildings differ from scoped sight");
                    check(
                            NetFixtures.payloads(team, BuildingMemoryStatePayload.class).stream()
                                    .noneMatch(p -> p.state().entries().stream()
                                            .anyMatch(e -> e.handle() == state.hiddenBuilding)),
                            "unseen building leaked as memory");
                    check(
                            !hudContains(team, state.hidden) && hudContains(all, state.hidden),
                            "hidden health update differs from expected scopes");
                    check(
                            hasCrack(team, rt, 4) && !hasCrack(team, rt, 24) && hasCrack(all, rt, 24),
                            "world FX differ from scoped sight");
                    check(!hasEnemyHit(team, rt) && hasEnemyHit(all, rt), "hidden unit FX differ from scoped sight");
                    check(
                            observerVision(team, rt).isVisible(1, 1)
                                    && !observerVision(team, rt).isVisible(6, 1)
                                    && observerVision(all, rt).isVisible(6, 1),
                            "vision bitmap differs from scoped sight");
                    rt.submit(PlayerSlot.ADMIN, Move.replace(UnitSet.of(state.own), new Vec2d(24, 8)));
                })
                .thenWaitUntil(() -> {
                    team.poll();
                    check(added(team).contains(bodyId(rt, state.hidden)), "revealed enemy body has not paired");
                    check(
                            summaryContains(team, state.hidden) && buildingKnown(team, FACTION_1.value()),
                            "revealed enemy is missing from live replication");
                    check(observerVision(team, rt).isVisible(6, 1), "team has not received the vision delta");
                })
                .thenExecute(() -> {
                    int y = rt.space().origin().getY() + 2;
                    FxSender.send(
                            rt,
                            new TickOutputs(
                                    core(rt).queries().tick(), BodyFrame.EMPTY, List.of(new BlockCracked(24, y, 4, 4))),
                            StrategosServer.get().net());
                    rt.submit(PlayerSlot.ADMIN, Move.replace(UnitSet.of(state.own), OWN));
                })
                .thenWaitUntil(() -> {
                    team.poll();
                    check(hasCrack(team, rt, 24), "FX for the scouted cell did not reach the team observer");
                    check(
                            NetFixtures.payloads(team, BuildingMemoryStatePayload.class).stream()
                                    .anyMatch(p -> p.state().entries().stream()
                                            .anyMatch(e -> e.handle() == state.hiddenBuilding)),
                            "previously scouted building did not enter team memory");
                })
                .thenExecute(team::close)
                .thenExecute(all::close)
                .thenSucceed();
    }

    private static MockViewer observerAtOwn(GameTestHelper h, MatchRuntime rt, String name, ObserverScope scope) {
        BlockPos origin = rt.space().origin();
        MockViewer viewer = MockViewer.join(
                h.getLevel(), name, origin.getX() + OWN.x(), origin.getY() + 2, origin.getZ() + OWN.z(), 2);
        var server = StrategosServer.get();
        server.matches().join(rt, viewer.player().getUUID(), PlayerSlot.ADMIN, scope);
        server.net().joined(rt, viewer.player(), PlayerSlot.ADMIN);
        return viewer;
    }

    private static boolean summaryContains(MockViewer viewer, int handle) {
        return NetFixtures.payloads(viewer, UnitSummaryPayload.class).stream()
                .anyMatch(p -> p.summary().units().stream().anyMatch(u -> u.index() == Handle.index(handle)));
    }

    private static boolean buildingKnown(MockViewer viewer, int faction) {
        return NetFixtures.payloads(viewer, BuildingStatePayload.class).stream()
                .anyMatch(p -> p.state().buildings().stream().anyMatch(b -> b.faction() == faction));
    }

    private static boolean hudContains(MockViewer viewer, int handle) {
        return NetFixtures.payloads(viewer, UnitHudPayload.class).stream()
                .anyMatch(p -> p.hud().units().stream().anyMatch(u -> u.index() == Handle.index(handle)));
    }

    private static boolean hasCrack(MockViewer viewer, MatchRuntime rt, int x) {
        return NetFixtures.fxOf(viewer, rt).stream()
                .anyMatch(fx -> fx.kind() == FxKind.BLOCK_CRACK && (fx.x8() >> 3) == x);
    }

    private static boolean hasEnemyHit(MockViewer viewer, MatchRuntime rt) {
        return NetFixtures.fxOf(viewer, rt).stream().anyMatch(fx -> fx.kind() == FxKind.UNIT_HIT && fx.x8() >= 20 * 8);
    }

    private static ClientMatchModel observerVision(MockViewer viewer, MatchRuntime rt) {
        var model = new ClientMatchModel();
        for (var frame : NetFixtures.payloads(viewer, VisionDeltaPayload.class)) {
            model.acceptVision(frame.delta(), rt.id().value());
        }
        return model;
    }

    private static <T> T present(@Nullable T value, String failure) {
        if (value == null) {
            throw new GameTestAssertException(failure);
        }
        return value;
    }

    private static double dist2(@Nullable UnitView view, double x, double z) {
        UnitView unit = present(view, "unit missing");
        double dx = unit.x() - x;
        double dz = unit.z() - z;
        return dx * dx + dz * dz;
    }
}
