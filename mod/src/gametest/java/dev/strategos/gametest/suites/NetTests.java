package dev.strategos.gametest.suites;

import static dev.strategos.gametest.suites.Units.check;
import static dev.strategos.gametest.suites.Units.core;
import static dev.strategos.gametest.suites.Units.handles;
import static dev.strategos.gametest.suites.Units.match;
import static dev.strategos.gametest.suites.Units.move;
import static dev.strategos.gametest.suites.Units.spawn;
import static dev.strategos.gametest.suites.Units.unit;

import dev.strategos.core.client.hud.HudRect;
import dev.strategos.core.client.hud.Minimap;
import dev.strategos.core.client.hud.MinimapOrders;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.CommandBatch;
import dev.strategos.core.protocol.CommandOutcome;
import dev.strategos.core.protocol.Feedback;
import dev.strategos.core.protocol.Fx;
import dev.strategos.core.protocol.FxKind;
import dev.strategos.core.protocol.Gather;
import dev.strategos.core.protocol.Limits;
import dev.strategos.core.protocol.MatchStateMsg;
import dev.strategos.core.protocol.Move;
import dev.strategos.core.protocol.RejectReason;
import dev.strategos.core.protocol.SpawnBuilding;
import dev.strategos.core.protocol.SpawnUnits;
import dev.strategos.core.protocol.TemplateAck;
import dev.strategos.core.protocol.TemplateSetView;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.protocol.WireWriter;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.sim.BodyFrame;
import dev.strategos.core.sim.CommandEnvelope;
import dev.strategos.core.sim.ExternalDamage;
import dev.strategos.core.sim.OutputEvent;
import dev.strategos.core.sim.ShotFired;
import dev.strategos.core.sim.ShotLanded;
import dev.strategos.core.sim.TickOutputs;
import dev.strategos.core.sim.UnitState;
import dev.strategos.core.sim.combat.ShotStore;
import dev.strategos.core.testkit.SimHarness;
import dev.strategos.gametest.MatchFixture;
import dev.strategos.gametest.StrategosTest;
import dev.strategos.gametest.net.MockViewer;
import dev.strategos.mod.StrategosServer;
import dev.strategos.mod.entity.UnitEntity;
import dev.strategos.mod.server.content.ServerTemplates;
import dev.strategos.mod.server.content.TemplateSync;
import dev.strategos.mod.server.match.MatchRuntime;
import dev.strategos.mod.server.net.FxSender;
import dev.strategos.mod.server.net.NetCounters;
import dev.strategos.mod.server.net.RateLimiter;
import dev.strategos.mod.server.net.payload.CommandsPayload;
import dev.strategos.mod.server.net.payload.FeedbackPayload;
import dev.strategos.mod.server.net.payload.FxPayload;
import dev.strategos.mod.server.net.payload.MatchJoinPayload;
import dev.strategos.mod.server.net.payload.MatchStatePayload;
import dev.strategos.mod.server.net.payload.TemplateAckPayload;
import dev.strategos.mod.server.net.payload.TemplateSetPayload;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.ClientboundDisconnectPacket;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.network.protocol.game.ClientboundMoveEntityPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket;
import net.minecraft.network.protocol.game.ClientboundTeleportEntityPacket;
import net.minecraft.network.protocol.game.VecDeltaCodec;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/**
 * The network test kit and the payload layer in a real server (QA-19, NET-01): viewers that see what a client would,
 * per player and type; batches a client sends; bodies' poses on the wire.
 */
public final class NetTests {
    private static final String TEMPLATE_SET = "payload/" + TemplateSetPayload.TYPE.id();

    private NetTests() {}

    /**
     * QA-19.1: a viewer that answers its chunk batches gets every chunk of its view; one beside it that never answers
     * gets its first batch only, as R8 feared a mock player would.
     */
    @StrategosTest(timeoutTicks = 600)
    public static void acknowledgingViewerTracksView(GameTestHelper h) {
        Vec3 at = h.absoluteVec(new Vec3(16.5, 2, 16.5));
        MockViewer viewer = MockViewer.join(h.getLevel(), "strategos-viewer", at.x, at.y, at.z, 4);
        MockViewer silent = MockViewer.join(h.getLevel(), "strategos-silent", at.x, at.y, at.z, 4, false);
        h.onEachTick(() -> {
            viewer.poll();
            silent.poll();
            Set<ChunkPos> view = new HashSet<>();
            viewer.player().getChunkTrackingView().forEach(view::add);
            if (view.size() > 9 && viewer.chunks().containsAll(view)) {
                check(silent.batches() == 1, "the silent viewer got " + silent.batches() + " batches");
                check(
                        silent.chunks().size() < view.size(),
                        "the silent viewer got " + silent.chunks().size() + " of " + view.size() + " chunks");
                viewer.close();
                silent.close();
                h.succeed();
            }
        });
    }

    /**
     * NET-01.6: an oversized batch and 99 malformed ones are dropped and counted, and the player stays; the 101st
     * violation within the minute disconnects it with the gateway's reason.
     */
    @StrategosTest(timeoutTicks = 100)
    public static void badBatchesDroppedAndDisconnect(GameTestHelper h) {
        Vec3 at = h.absoluteVec(new Vec3(8.5, 2, 8.5));
        String name = "strategos-bad";
        MockViewer viewer = MockViewer.join(h.getLevel(), name, at.x, at.y, at.z, 2);
        NetCounters counters = StrategosServer.get().net().counters();
        int before = counters.violations(name);
        byte[] malformed = new WireWriter()
                .writeVarInt(0)
                .writeVarInt(Limits.BATCH_COMMANDS + 1)
                .toByteArray();
        viewer.send(NetFixtures.read(h, new byte[Limits.BATCH_BYTES + 1]));
        for (int k = 0; k < RateLimiter.VIOLATIONS_PER_MINUTE - 1; k++) {
            viewer.send(NetFixtures.read(h, malformed));
        }
        h.startSequence()
                .thenExecuteAfter(1, () -> {
                    check(
                            counters.violations(name) - before == RateLimiter.VIOLATIONS_PER_MINUTE,
                            "violations " + (counters.violations(name) - before));
                    check(!viewer.disconnected(), "disconnected at the 100th violation");
                    viewer.send(NetFixtures.read(h, malformed));
                })
                .thenExecuteAfter(1, () -> {
                    viewer.poll();
                    check(viewer.disconnected(), "still connected after the 101st violation");
                    check(
                            !viewer.capture()
                                    .of(ClientboundDisconnectPacket.class)
                                    .isEmpty(),
                            "no disconnect packet: " + viewer.capture().counts());
                    viewer.close();
                })
                .thenSucceed();
    }

    /**
     * UNIT-01.5, NET-01.8: a walking unit's body reaches a viewer with the pose the core set in this tick's {@code
     * LevelTickEvent.Pre}: each move packet, decoded as a client decodes it, puts the body where it stands now, not a
     * tick behind. And the walk sends no entity data and no teleport (no {@code onGround} flip).
     */
    @StrategosTest(timeoutTicks = 300)
    public static void poseSameTickNoEntityData(GameTestHelper h) {
        MatchRuntime rt = match(h);
        spawn(rt, 4.5, 16.5, 1, 0);
        Vec3 at = h.absoluteVec(new Vec3(16.5, 2, 8.5));
        MockViewer viewer = MockViewer.join(h.getLevel(), "strategos-pose", at.x, at.y, at.z, 4);
        NetFixtures.seat(rt, viewer, 0);
        var state = new Object() {
            int id = -1;
            boolean ordered;
            final VecDeltaCodec codec = new VecDeltaCodec();
            int moves;
            int seen;
        };
        h.onEachTick(() -> {
            viewer.poll();
            if (handles(rt).length != 1) {
                return;
            }
            int handle = handles(rt)[0];
            UnitEntity body = rt.bodies().get(handle);
            for (Packet<?> packet : viewer.capture()
                    .all()
                    .subList(state.seen, viewer.capture().all().size())) {
                if (packet instanceof ClientboundAddEntityPacket add && body != null && add.getId() == body.getId()) {
                    state.id = add.getId();
                    state.codec.setBase(new Vec3(add.getX(), add.getY(), add.getZ()));
                } else if (packet instanceof ClientboundMoveEntityPacket move
                        && state.id >= 0
                        && body != null
                        && NetFixtures.isBody(move.getEntity(h.getLevel()), body)
                        && move.hasPosition()) {
                    Vec3 sent = state.codec.decode(move.getXa(), move.getYa(), move.getZa());
                    state.codec.setBase(sent);
                    state.moves++;
                    check(
                            sent.distanceTo(body.position()) <= 1.0 / 4096,
                            "the body was sent at " + sent + " while it stands at " + body.position());
                } else if (packet instanceof ClientboundTeleportEntityPacket teleport && teleport.getId() == state.id) {
                    check(false, "a teleport packet for the walking body");
                } else if (packet instanceof ClientboundSetEntityDataPacket data
                        && data.id() == state.id
                        && state.moves > 0) {
                    check(false, "entity data for the walking body: " + data.packedItems());
                }
            }
            state.seen = viewer.capture().all().size();
            if (state.id >= 0 && !state.ordered) {
                state.ordered = true;
                move(rt, handle, 28.5, 16.5);
            }
            if (state.moves >= 20 && unit(rt, handle).state() == UnitState.IDLE) {
                viewer.close();
                h.succeed();
            }
        });
    }

    /**
     * NET-01.5: a player seated in the match beside its units is paired with their bodies (its interest set holds
     * them) and gets {@code match_join} and the match's {@code match_state}.
     */
    @StrategosTest(timeoutTicks = 300)
    public static void sameMatchPairedAndInformed(GameTestHelper h) {
        MatchRuntime rt = match(h);
        spawn(rt, 16.5, 16.5, 3, 1);
        Vec3 at = h.absoluteVec(new Vec3(16.5, 2, 8.5));
        MockViewer viewer = MockViewer.join(h.getLevel(), "strategos-same", at.x, at.y, at.z, 4);
        NetFixtures.seat(rt, viewer, 0);
        h.onEachTick(() -> {
            viewer.poll();
            Set<Integer> bodies = NetFixtures.bodyIds(rt);
            if (bodies.size() == 3 && NetFixtures.added(viewer).containsAll(bodies)) {
                List<Integer> paired = StrategosServer.get()
                        .interest()
                        .handles(viewer.player().getUUID(), rt.id().value());
                check(paired.size() == 3, "paired with " + paired);
                check(
                        NetFixtures.payloads(viewer, MatchJoinPayload.class).stream()
                                .anyMatch(p -> p.join().matchId() == rt.id().value()
                                        && p.join().slot().value() == 0),
                        "no match_join");
                check(
                        NetFixtures.payloads(viewer, MatchStatePayload.class).stream()
                                .anyMatch(p -> p.state().matchId() == rt.id().value()
                                        && p.state().lifecycle() == MatchStateMsg.Lifecycle.RUNNING),
                        "no match_state");
                viewer.close();
                h.succeed();
            }
        });
    }

    /** NET-01.5: a player seated while it was away hears, as it logs in, which match it sits in, and its state. */
    @StrategosTest(timeoutTicks = 100)
    public static void seatedPlayerRejoinsInformed(GameTestHelper h) {
        MatchRuntime rt = match(h);
        String name = "strategos-back";
        StrategosServer.get().matches().join(rt, MockViewer.uuidOf(name), new PlayerSlot(1));
        Vec3 at = h.absoluteVec(new Vec3(16.5, 2, 8.5));
        MockViewer viewer = MockViewer.join(h.getLevel(), name, at.x, at.y, at.z, 2);
        h.onEachTick(() -> {
            viewer.poll();
            boolean joined = NetFixtures.payloads(viewer, MatchJoinPayload.class).stream()
                    .anyMatch(p -> p.join().matchId() == rt.id().value()
                            && p.join().slot().value() == 1);
            boolean state = NetFixtures.payloads(viewer, MatchStatePayload.class).stream()
                    .anyMatch(p -> p.state().matchId() == rt.id().value());
            if (joined && state) {
                viewer.close();
                h.succeed();
            }
        });
    }

    /**
     * UNIT-05.4: two matches of one seed, the same units and the same orders at the same ticks, one with a seated
     * viewer standing over its units and one with nobody: their state hashes agree at every check, so no tier, think
     * or step depends on who watches.
     */
    @StrategosTest(timeoutTicks = 600)
    public static void aViewerChangesNoHash(GameTestHelper h) {
        MatchRuntime watched = MatchFixture.create(h, 0, 0, 14, 32, MatchFixture.options(SimHarness.DEFAULT_SEED, h));
        MatchRuntime alone = MatchFixture.create(h, 18, 0, 14, 32, MatchFixture.options(SimHarness.DEFAULT_SEED, h));
        spawn(watched, 4.5, 8.5, 6, 1);
        spawn(alone, 4.5, 8.5, 6, 1);
        Vec3 at = h.absoluteVec(new Vec3(7.5, 2, 16.5));
        MockViewer viewer = MockViewer.join(h.getLevel(), "strategos-watch", at.x, at.y, at.z, 4);
        NetFixtures.seat(watched, viewer, 0);
        var state = new Object() {
            int checks;
        };
        h.onEachTick(() -> {
            viewer.poll();
            long t = core(watched).queries().tick();
            if (t != core(alone).queries().tick()) {
                return; // the second match came a tick later: compare once their ticks agree
            }
            if (t == 40) {
                for (MatchRuntime rt : new MatchRuntime[] {watched, alone}) {
                    rt.submit(PlayerSlot.ADMIN, Move.replace(UnitSet.of(handles(rt)), new Vec2d(10.5, 24.5)));
                }
            }
            if (t > 40 && t % 20 == 0) {
                check(
                        core(watched).stateHash() == core(alone).stateHash(),
                        "the watched match's hash differs at tick " + t);
                if (++state.checks >= 10) {
                    viewer.close();
                    h.succeed();
                }
            }
        });
    }

    /**
     * NET-01.5: a member of another match standing beside this match's units is never paired with their bodies and
     * gets none of this match's payloads, while a player in no match beside it is paired with them.
     */
    @StrategosTest(timeoutTicks = 300)
    public static void otherMatchGetsNothing(GameTestHelper h) {
        MatchRuntime a = MatchFixture.create(h, 0, 0, 14, 32, MatchFixture.options(SimHarness.DEFAULT_SEED, h));
        MatchRuntime b = MatchFixture.create(h, 18, 0, 14, 32, MatchFixture.options(SimHarness.DEFAULT_SEED, h));
        spawn(a, 8.5, 16.5, 3, 1);
        Vec3 at = h.absoluteVec(new Vec3(9.5, 2, 12.5));
        MockViewer member = MockViewer.join(h.getLevel(), "strategos-other", at.x, at.y, at.z, 4);
        MockViewer outsider = MockViewer.join(h.getLevel(), "strategos-none", at.x, at.y, at.z, 4);
        MockViewer observer = MockViewer.join(h.getLevel(), "strategos-obs", at.x, at.y, at.z, 4);
        NetFixtures.seat(b, member, 0);
        StrategosServer.get().matches().join(a, observer.player().getUUID(), PlayerSlot.ADMIN);
        var state = new Object() {
            int ticks;
        };
        h.onEachTick(() -> {
            member.poll();
            outsider.poll();
            observer.poll();
            Set<Integer> bodies = NetFixtures.bodyIds(a);
            if (bodies.size() != 3 || !NetFixtures.added(observer).containsAll(bodies)) {
                return; // the observer sees them first: they are there to be seen
            }
            for (int id : NetFixtures.added(member)) {
                check(!bodies.contains(id), "the other match's member was sent body " + id);
            }
            for (int id : NetFixtures.added(outsider)) {
                check(!bodies.contains(id), "the unseated outsider was sent body " + id);
            }
            check(
                    StrategosServer.get()
                            .interest()
                            .handles(member.player().getUUID(), a.id().value())
                            .isEmpty(),
                    "the other match's member is paired with A's bodies");
            for (MatchStatePayload p : NetFixtures.payloads(member, MatchStatePayload.class)) {
                check(p.state().matchId() != a.id().value(), "the other match's member got A's state");
            }
            if (++state.ticks >= 20) {
                check(
                        NetFixtures.payloads(member, MatchStatePayload.class).stream()
                                .anyMatch(p -> p.state().matchId() == b.id().value()),
                        "B's member never got B's state");
                member.close();
                outsider.close();
                observer.close();
                h.succeed();
            }
        });
    }

    /**
     * NET-01.9: a seated player's commands carry the slot bound to its UUID as issuer: its batch's first command, for
     * its faction's units, is accepted, the second, for another faction's unit, refused as not its own; both arrive in
     * the journal under its slot and its numbers, and each result comes back to it as feedback.
     */
    @StrategosTest(timeoutTicks = 300)
    public static void issuerFromUuidSlot(GameTestHelper h) {
        MatchRuntime rt = match(h);
        rt.submit(
                PlayerSlot.ADMIN,
                new SpawnUnits(TemplateSet.DEBUG_WALKER, new FactionSlot(1), new Vec2d(16.5, 16.5), 2, 1));
        spawn(rt, 8.5, 8.5, 1, 0);
        Vec3 at = h.absoluteVec(new Vec3(16.5, 2, 8.5));
        MockViewer viewer = MockViewer.join(h.getLevel(), "strategos-slot", at.x, at.y, at.z, 2);
        NetFixtures.seat(rt, viewer, 1);
        var state = new Object() {
            boolean sent;
        };
        h.onEachTick(() -> {
            viewer.poll();
            int[] own = core(rt).queries().unitHandlesOf(new FactionSlot(1));
            int[] other = core(rt).queries().unitHandlesOf(new FactionSlot(0));
            if (own.length != 2 || other.length != 1) {
                return;
            }
            if (!state.sent) {
                state.sent = true;
                viewer.send(CommandsPayload.of(new CommandBatch(
                        7,
                        List.of(
                                Move.replace(UnitSet.of(own), new Vec2d(24.5, 24.5)),
                                Move.replace(UnitSet.of(other), new Vec2d(24.5, 24.5))))));
                return;
            }
            List<Feedback> results = new ArrayList<>();
            for (FeedbackPayload p : NetFixtures.payloads(viewer, FeedbackPayload.class)) {
                if (p.message() instanceof Feedback f) {
                    results.add(f);
                }
            }
            if (results.size() < 2) {
                return;
            }
            check(
                    results.contains(new Feedback(7, CommandOutcome.ACCEPTED, null, 2, 2)),
                    "the own move's feedback: " + results);
            check(
                    results.contains(new Feedback(8, CommandOutcome.REJECTED, RejectReason.NOT_OWNER, 0, 1)),
                    "the other faction's move's feedback: " + results);
            List<CommandEnvelope> sent = NetFixtures.envelopes(rt, 1);
            check(
                    sent.size() == 2
                            && sent.get(0).clientSeq() == 7
                            && sent.get(1).clientSeq() == 8,
                    "journaled under slot 1: " + sent);
            viewer.close();
            h.succeed();
        });
    }

    /**
     * UI-20.3: the move a right click on the minimap builds (the selection to the mapped point, replacing the units'
     * orders) is accepted from the seated player and walks its units to that point.
     */
    @StrategosTest(timeoutTicks = 400)
    public static void aMinimapOrderApplies(GameTestHelper h) {
        MatchRuntime rt = match(h);
        spawn(rt, 8.5, 8.5, 2, 1);
        Vec3 at = h.absoluteVec(new Vec3(16.5, 2, 8.5));
        MockViewer viewer = MockViewer.join(h.getLevel(), "strategos-map", at.x, at.y, at.z, 2);
        NetFixtures.seat(rt, viewer, 0);
        Minimap map = new Minimap(new HudRect(10, 20, 128, 128), 32, 32);
        double[] click = map.toMap(24.5, 24.5);
        var state = new Object() {
            boolean sent;
        };
        h.onEachTick(() -> {
            viewer.poll();
            int[] units = handles(rt);
            if (units.length != 2) {
                return;
            }
            if (!state.sent) {
                state.sent = true;
                Move move = MinimapOrders.rightClick(
                                map,
                                click[0],
                                click[1],
                                java.util.Arrays.stream(units).boxed().toList(),
                                false)
                        .orElseThrow();
                viewer.send(CommandsPayload.of(new CommandBatch(1, List.of(move))));
                return;
            }
            for (int unit : units) {
                var u = unit(rt, unit);
                if (Math.hypot(u.x() - 24.5, u.z() - 24.5) > 3) {
                    return;
                }
            }
            check(NetFixtures.envelopes(rt, 0).size() == 1, "one command reached the core");
            viewer.close();
            h.succeed();
        });
    }

    /**
     * NET-01.9: a player with no seat in the match sends a move for its units: nothing reaches the core, the units
     * stay, no feedback comes back, and the gateway counts the violation.
     */
    @StrategosTest(timeoutTicks = 200)
    public static void unseatedPlayerCommandsIgnored(GameTestHelper h) {
        MatchRuntime rt = match(h);
        spawn(rt, 8.5, 8.5, 2, 1);
        Vec3 at = h.absoluteVec(new Vec3(16.5, 2, 8.5));
        String name = "strategos-lone";
        MockViewer viewer = MockViewer.join(h.getLevel(), name, at.x, at.y, at.z, 2);
        NetCounters counters = StrategosServer.get().net().counters();
        var state = new Object() {
            long sentAt = -1;
            int before;
        };
        h.onEachTick(() -> {
            viewer.poll();
            int[] units = handles(rt);
            if (units.length != 2) {
                return;
            }
            if (state.sentAt < 0) {
                state.sentAt = core(rt).queries().tick();
                state.before = counters.violations(name);
                viewer.send(CommandsPayload.of(
                        new CommandBatch(1, List.of(Move.replace(UnitSet.of(units), new Vec2d(24.5, 24.5))))));
                return;
            }
            if (core(rt).queries().tick() < state.sentAt + 20) {
                return;
            }
            for (int unit : units) {
                check(unit(rt, unit).state() == UnitState.IDLE, "a unit moved for an unseated player");
            }
            check(NetFixtures.envelopes(rt, 0).isEmpty(), "a command of a player slot reached the core");
            check(NetFixtures.payloads(viewer, FeedbackPayload.class).isEmpty(), "feedback for an unseated player");
            check(counters.violations(name) == state.before + 1, "violations " + counters.violations(name));
            viewer.close();
            h.succeed();
        });
    }

    /**
     * DATA-03.6, §1.6 D row 9: a player joining beside a match's bodies gets the server's template set, its table
     * with it, before the packet that adds any body: its client knows each body's template when it sees one.
     */
    @StrategosTest(timeoutTicks = 200)
    public static void templateSetBeforePairing(GameTestHelper h) {
        MatchRuntime rt = match(h);
        spawn(rt, 16.5, 16.5, 4, 2);
        Vec3 at = h.absoluteVec(new Vec3(16.5, 2, 16.5));
        MockViewer[] viewer = new MockViewer[1];
        h.startSequence()
                .thenWaitUntil(() -> check(
                        NetFixtures.bodyIds(rt).size() == 4,
                        "bodies " + NetFixtures.bodyIds(rt).size()))
                .thenExecute(() -> {
                    viewer[0] = MockViewer.join(h.getLevel(), "strategos-tset", at.x, at.y, at.z, 4);
                    NetFixtures.seat(rt, viewer[0], 0); // its own faction's bodies: fog hides no one
                })
                .thenWaitUntil(() -> {
                    viewer[0].moved();
                    viewer[0].poll();
                    check(
                            NetFixtures.added(viewer[0]).containsAll(NetFixtures.bodyIds(rt)),
                            "the viewer sees " + NetFixtures.added(viewer[0]) + " of " + NetFixtures.bodyIds(rt)
                                    + "; chunks "
                                    + viewer[0].chunks().size() + "; "
                                    + viewer[0].capture().counts());
                })
                .thenExecute(() -> {
                    List<Packet<?>> all = viewer[0].capture().all();
                    Set<Integer> bodies = NetFixtures.bodyIds(rt);
                    int set = -1;
                    int body = -1;
                    for (int k = 0; k < all.size(); k++) {
                        Packet<?> p = all.get(k);
                        if (set < 0
                                && p instanceof ClientboundCustomPayloadPacket c
                                && c.payload() instanceof TemplateSetPayload) {
                            set = k;
                        }
                        if (body < 0 && p instanceof ClientboundAddEntityPacket a && bodies.contains(a.getId())) {
                            body = k;
                        }
                    }
                    check(set >= 0, "no template set: " + viewer[0].capture().counts());
                    check(set < body, "the template set came at packet " + set + ", the first body at " + body);
                    ServerTemplates server = StrategosServer.get().templates();
                    TemplateSetView view = NetFixtures.payloads(viewer[0], TemplateSetPayload.class)
                            .get(0)
                            .view();
                    check(
                            view.toSet().version().equals(server.set().version()),
                            "the viewer got " + view.version() + ", the server runs "
                                    + server.set().version());
                    check(view.table().equals(server.table().ids()), "the viewer got the table " + view.table());
                    viewer[0].close();
                })
                .thenSucceed();
    }

    /**
     * DATA-03.6: a client that acknowledges another set gets the server's again, at most once a second; one that
     * acknowledges the server's gets nothing more.
     */
    @StrategosTest(timeoutTicks = 100)
    public static void templateHashMismatchResends(GameTestHelper h) {
        Vec3 at = h.absoluteVec(new Vec3(8.5, 2, 8.5));
        MockViewer viewer = MockViewer.join(h.getLevel(), "strategos-tack", at.x, at.y, at.z, 2);
        TemplateSync sync = StrategosServer.get().templateSync();
        long resent = sync.resent();
        int[] sets = new int[1];
        h.startSequence()
                .thenExecute(() -> {
                    viewer.poll();
                    sets[0] = NetFixtures.payloads(viewer, TemplateSetPayload.class)
                            .size();
                    check(sets[0] == 1, "the join sent " + sets[0] + " template sets");
                    viewer.send(new TemplateAckPayload(new TemplateAck(
                            StrategosServer.get().templates().set().sha())));
                })
                .thenExecuteAfter(1, () -> {
                    viewer.poll();
                    check(
                            NetFixtures.payloads(viewer, TemplateSetPayload.class)
                                            .size()
                                    == 1,
                            "a matching ack got a resend");
                    viewer.send(new TemplateAckPayload(new TemplateAck(new byte[TemplateAck.SHA_BYTES])));
                    viewer.send(new TemplateAckPayload(new TemplateAck(new byte[TemplateAck.SHA_BYTES])));
                })
                .thenExecuteAfter(1, () -> {
                    viewer.poll();
                    int now = NetFixtures.payloads(viewer, TemplateSetPayload.class)
                            .size();
                    check(now == 2, "two mismatched acks within a second got " + (now - 1) + " resends");
                    check(sync.resent() - resent == 1, "resends counted " + (sync.resent() - resent));
                    viewer.close();
                })
                .thenSucceed();
    }

    /**
     * AUD-01.3: a unit's hit and its death reach the seated player who tracks its body as {@code fx}, at the body, and
     * never the one seated in the match 240 blocks off, whom every member's payload reaches (until fog, every cell's
     * too): it gets the match's state, so it is listening.
     */
    @StrategosTest(timeoutTicks = 400)
    public static void fxAudience(GameTestHelper h) {
        MatchRuntime rt = match(h);
        spawn(rt, 16.5, 16.5, 1, 0);
        Vec3 at = h.absoluteVec(new Vec3(12.5, 2, 12.5));
        MockViewer near = MockViewer.join(h.getLevel(), "strategos-fxnear", at.x, at.y, at.z, 4);
        MockViewer far = MockViewer.join(h.getLevel(), "strategos-fxfar", at.x + 240, at.y, at.z, 2);
        NetFixtures.seat(rt, near, 0);
        NetFixtures.seat(rt, far, 1);
        var state = new Object() {
            int unit = -1;
            int step;
            int ticks;
        };
        h.onEachTick(() -> {
            near.poll();
            far.poll();
            state.ticks++;
            switch (state.step) {
                case 0 -> { // the near player tracks the body before anything happens to it
                    int[] units = handles(rt);
                    UnitEntity body = units.length == 1 ? rt.bodies().get(units[0]) : null;
                    if (body != null && NetFixtures.added(near).contains(body.getId())) {
                        state.unit = units[0];
                        near.capture().clear();
                        rt.damage(new ExternalDamage(
                                state.unit, ExternalDamage.Kind.HACK, 10, ExternalDamage.SourceKind.NONE));
                        state.step++;
                        state.ticks = 0;
                    }
                }
                case 1, 2 -> {
                    List<Fx.Event> got = NetFixtures.fxOf(near, rt);
                    if (got.isEmpty()) {
                        check(
                                state.ticks < 10,
                                "no fx " + state.ticks + " ticks after the " + (state.step == 1 ? "hit" : "kill"));
                        return;
                    }
                    FxKind expected = state.step == 1 ? FxKind.UNIT_HIT : FxKind.UNIT_DIED;
                    check(
                            got.size() == 1 && got.get(0).kind() == expected,
                            "the near player got " + got + ", not one " + expected);
                    UnitEntity body = Units.bodiesOf(h.getLevel(), rt).get(0);
                    Fx.Event e = got.get(0);
                    double dx = rt.space().worldX(e.x8() / 8.0) - body.getX();
                    double dz = rt.space().worldZ(e.z8() / 8.0) - body.getZ();
                    double dy = rt.space().origin().getY() + e.y8() / 8.0 - body.getY();
                    check(
                            Math.abs(dx) <= 0.0625 && Math.abs(dy) <= 0.0625 && Math.abs(dz) <= 0.0625,
                            "the fx is off its body by " + dx + ", " + dy + ", " + dz);
                    near.capture().clear();
                    if (state.step == 1) {
                        rt.damage(new ExternalDamage(
                                state.unit, ExternalDamage.Kind.LETHAL, 0, ExternalDamage.SourceKind.NONE));
                    }
                    state.step++;
                    state.ticks = 0;
                }
                default -> {
                    if (state.ticks < 20) {
                        return;
                    }
                    check(
                            NetFixtures.payloads(far, FxPayload.class).isEmpty(),
                            "the far player got fx: " + NetFixtures.payloads(far, FxPayload.class));
                    check(
                            NetFixtures.payloads(far, MatchStatePayload.class).stream()
                                    .anyMatch(
                                            p -> p.state().matchId() == rt.id().value()),
                            "the far player never got the match's state: it hears nothing");
                    near.close();
                    far.close();
                    h.succeed();
                }
            }
        });
    }

    /**
     * AUD-04.1: the world's edits reach those who see their cells (until fog, the match's members): a seated player gets
     * a civic centre's placements, the cracks of the log a worker chops, rising, and the log's break with the oak log's
     * state; a player standing beside it with no seat, the control, gets none of them.
     */
    @StrategosTest(timeoutTicks = 1_200)
    public static void worldFxReachWhoSeesTheCell(GameTestHelper h) {
        for (int y = 2; y <= 3; y++) {
            h.setBlock(new BlockPos(8, y, 8), Blocks.OAK_LOG);
        }
        MatchRuntime rt = match(h);
        Vec3 at = h.absoluteVec(new Vec3(10.5, 2, 10.5));
        MockViewer member = MockViewer.join(h.getLevel(), "strategos-wfxin", at.x, at.y, at.z, 4);
        MockViewer outsider = MockViewer.join(h.getLevel(), "strategos-wfxout", at.x + 1, at.y, at.z, 4);
        NetFixtures.seat(rt, member, 0);
        rt.submit(
                PlayerSlot.ADMIN,
                new SpawnBuilding(new TemplateId("strategos:building/civic_centre"), new FactionSlot(0), 14, 14, 0));
        rt.submit(
                PlayerSlot.ADMIN, new SpawnUnits(TemplateSet.WORKER, new FactionSlot(0), new Vec2d(10.5, 10.5), 1, 0));
        int y = h.absolutePos(new BlockPos(8, 2, 8)).getY();
        var state = new Object() {
            boolean ordered;
        };
        h.onEachTick(() -> {
            member.poll();
            outsider.poll();
            if (!state.ordered && handles(rt).length == 1) {
                rt.submit(PlayerSlot.ADMIN, Gather.replace(UnitSet.of(handles(rt)), 8, y, 8));
                state.ordered = true;
            }
        });
        h.startSequence()
                .thenWaitUntil(() -> {
                    List<Fx.Event> got = NetFixtures.fxOf(member, rt);
                    long places = got.stream()
                            .filter(e -> e.kind() == FxKind.BLOCK_PLACE)
                            .count();
                    List<Integer> cracks = got.stream()
                            .filter(e -> e.kind() == FxKind.BLOCK_CRACK)
                            .map(Fx.Event::data)
                            .toList();
                    List<Fx.Event> breaks = got.stream()
                            .filter(e -> e.kind() == FxKind.BLOCK_BREAK)
                            .toList();
                    check(!breaks.isEmpty(), "no log broken yet");
                    check(places > 100, "only " + places + " placements of the centre");
                    check(cracks.size() >= 5, "only the cracks " + cracks);
                    for (int k = 1; k < cracks.size() && k < 5; k++) {
                        check(cracks.get(k) > cracks.get(k - 1), "the first log's cracks do not rise: " + cracks);
                    }
                    Fx.Event log = breaks.get(0);
                    check(
                            Block.stateById(log.data()).is(Blocks.OAK_LOG),
                            "the break is of " + Block.stateById(log.data()));
                    check(
                            (int) Math.floor(log.x8() / 8.0) == 8 && (int) Math.floor(log.z8() / 8.0) == 8,
                            "the break is at " + log);
                })
                .thenExecute(() -> {
                    check(NetFixtures.payloads(outsider, FxPayload.class).isEmpty(), "the outsider got fx");
                    member.close();
                    outsider.close();
                })
                .thenSucceed();
    }

    /**
     * CMB-04: a volley's shot events (three launches and an impact with both ends in two pages) reach a seated member
     * once each, in one batch of the two pages; a player seated in no match gets none.
     */
    @StrategosTest(timeoutTicks = 200)
    public static void shotFxAudience(GameTestHelper h) {
        MatchRuntime rt = match(h);
        spawn(rt, 10, 10, 1, 0);
        Vec3 at = h.absoluteVec(new Vec3(12.5, 2, 12.5));
        MockViewer member = MockViewer.join(h.getLevel(), "strat-shotin", at.x, at.y, at.z, 4);
        MockViewer outsider = MockViewer.join(h.getLevel(), "strat-shotout", at.x + 1, at.y, at.z, 4);
        NetFixtures.seat(rt, member, 0);
        double y = rt.space().origin().getY() + 2;
        List<OutputEvent> volley = new ArrayList<>();
        for (int k = 0; k < 3; k++) {
            volley.add(new ShotFired(1 + k, 9, 10 + k, y, 10, 30, y, 12, 5, 9));
        }
        volley.add(new ShotLanded(1, 9, 9, new ShotStore.Release(10, y, 10, 5), 30, y, 12, 9));
        var state = new Object() {
            boolean sent;
        };
        h.onEachTick(() -> {
            member.poll();
            outsider.poll();
            var matchCore = rt.core();
            var vision = matchCore == null ? null : matchCore.vision();
            if (!state.sent && vision != null && vision.grid(0).count(2, 2) > 0) {
                FxSender.send(
                        rt,
                        new TickOutputs(1, BodyFrame.EMPTY, volley),
                        StrategosServer.get().net());
                state.sent = true;
            }
        });
        h.startSequence()
                .thenWaitUntil(() -> {
                    List<Fx.Event> got = NetFixtures.fxOf(member, rt);
                    check(!got.isEmpty(), "no shot fx yet");
                    long launches = got.stream()
                            .filter(e -> e.kind() == FxKind.SHOT_LAUNCH)
                            .count();
                    long impacts = got.stream()
                            .filter(e -> e.kind() == FxKind.SHOT_IMPACT)
                            .count();
                    check(
                            launches == 3 && impacts == 1,
                            "the member got " + launches + " launches, " + impacts + " impacts");
                    check(got.get(0).toX8() == 30 * 8 && got.get(0).flightTicks() == 4, "the launch is " + got.get(0));
                })
                .thenExecute(() -> {
                    check(NetFixtures.payloads(outsider, FxPayload.class).isEmpty(), "the outsider got shot fx");
                    member.close();
                    outsider.close();
                })
                .thenSucceed();
    }

    /**
     * QA-19.2: three units' bodies reach the viewer beside them as add-entity packets, with their bytes counted under
     * that type; a viewer 400 blocks away gets none of them; neither, seated in no match, gets a payload of ours but
     * the template set every player gets at login (DATA-03).
     */
    @StrategosTest(timeoutTicks = 400)
    public static void capturePerPlayerAndType(GameTestHelper h) {
        MatchRuntime rt = match(h);
        spawn(rt, 16.5, 16.5, 3, 1);
        Vec3 near = h.absoluteVec(new Vec3(16.5, 2, 4.5));
        MockViewer close = MockViewer.join(h.getLevel(), "strategos-near", near.x, near.y, near.z, 4);
        MockViewer far = MockViewer.join(h.getLevel(), "strategos-far", near.x + 400, near.y, near.z, 2);
        StrategosServer.get().matches().join(rt, close.player().getUUID(), PlayerSlot.ADMIN);
        h.onEachTick(() -> {
            close.poll();
            far.poll();
            Set<Integer> bodies = new HashSet<>();
            for (int handle : handles(rt)) {
                UnitEntity body = rt.bodies().get(handle);
                if (body != null) {
                    bodies.add(body.getId());
                }
            }
            Set<Integer> added = new HashSet<>();
            for (ClientboundAddEntityPacket p : close.capture().of(ClientboundAddEntityPacket.class)) {
                added.add(p.getId());
            }
            if (bodies.size() == 3 && added.containsAll(bodies)) {
                for (ClientboundAddEntityPacket p : far.capture().of(ClientboundAddEntityPacket.class)) {
                    check(!bodies.contains(p.getId()), "the far viewer was sent body " + p.getId());
                }
                check(
                        close.bytes().bytes("minecraft:add_entity") > 0,
                        "no add-entity bytes: " + close.bytes().toJson());
                check(
                        close.capture().counts().get("minecraft:add_entity") >= 3,
                        "counts " + close.capture().counts());
                check(
                        close.bytes().bytes(TEMPLATE_SET) > 0,
                        "near viewer missed template set: " + close.bytes().toJson());
                check(
                        far.bytes().ours() == far.bytes().bytes(TEMPLATE_SET)
                                && far.bytes().bytes(TEMPLATE_SET) > 0,
                        "unseated far viewer got payloads beyond the template set: "
                                + far.bytes().toJson());
                check(
                        close.bytes().failures().isEmpty(),
                        "unencodable packets: " + close.bytes().failures());
                close.close();
                far.close();
                h.succeed();
            }
        });
    }
}
