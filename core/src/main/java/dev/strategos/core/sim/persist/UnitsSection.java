package dev.strategos.core.sim.persist;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.sim.AiStateStore;
import dev.strategos.core.sim.EntitySlots;
import dev.strategos.core.sim.MotionStore;
import dev.strategos.core.sim.UnitRecord;
import dev.strategos.core.sim.nav.AbstractTravel;
import dev.strategos.core.sim.nav.CoarseStretch;
import dev.strategos.core.sim.nav.MemberPath;
import dev.strategos.core.sim.nav.PathRequest;
import dev.strategos.core.sim.nav.PathResult;
import dev.strategos.core.sim.nav.PathStatus;
import dev.strategos.core.sim.nav.PathStore;
import dev.strategos.core.sim.order.OrderKind;
import dev.strategos.core.sim.order.OrderQueues;
import dev.strategos.core.sim.unitai.StateId;
import dev.strategos.core.sim.unitai.UnitAi;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;

/** Snapshot codecs for entity slots, pathing queues and unit records. */
final class UnitsSection {
    private static final Codec<int[]> INTS = Codec.INT_STREAM.xmap(IntStream::toArray, Arrays::stream);

    /** Arrays that are no slot table decode to an error, never an exception. */
    static final Codec<EntitySlots> SLOTS = RecordCodecBuilder.<int[][]>create(i -> i.group(
                            INTS.fieldOf("generations").forGetter(s -> s[0]),
                            INTS.fieldOf("free").forGetter(s -> s[1]))
                    .apply(i, (generations, free) -> new int[][] {generations, free}))
            .flatXmap(
                    s -> {
                        String problem = EntitySlots.problem(s[0], s[1]);
                        return problem == null
                                ? DataResult.success(new EntitySlots(s[0], s[1]))
                                : DataResult.error(() -> problem);
                    },
                    slots -> DataResult.success(new int[][] {slots.generations(), slots.freeIndices()}));

    private static final Codec<double[]> DOUBLES = Codec.DOUBLE
            .listOf()
            .xmap(
                    l -> l.stream().mapToDouble(Double::doubleValue).toArray(),
                    a -> Arrays.stream(a).boxed().toList());

    private static final Codec<PathStore.Waypoints> WAYPOINTS = RecordCodecBuilder.create(i -> i.group(
                    DOUBLES.fieldOf("x").forGetter(PathStore.Waypoints::xs),
                    DOUBLES.fieldOf("z").forGetter(PathStore.Waypoints::zs),
                    INTS.fieldOf("floor").forGetter(PathStore.Waypoints::floors),
                    Codec.BOOL.optionalFieldOf("truncated", false).forGetter(PathStore.Waypoints::truncated))
            .apply(i, PathStore.Waypoints::new));

    /** Each field defaults to a unit that never asked, the only path an M0 save has. */
    private static final Codec<PathStore.UnitPath> UNIT_PATH = RecordCodecBuilder.create(i -> i.group(
                    WAYPOINTS
                            .optionalFieldOf("waypoints", PathStore.Waypoints.NONE)
                            .forGetter(PathStore.UnitPath::waypoints),
                    Codec.INT.optionalFieldOf("cursor", 0).forGetter(PathStore.UnitPath::cursor),
                    PathStatus.CODEC.optionalFieldOf("status", PathStatus.OK).forGetter(PathStore.UnitPath::status),
                    Codec.INT.optionalFieldOf("request", 0).forGetter(PathStore.UnitPath::request),
                    Codec.LONG
                            .optionalFieldOf("lastRequest", PathStore.NEVER)
                            .forGetter(PathStore.UnitPath::lastRequest),
                    Codec.BOOL.optionalFieldOf("repath", false).forGetter(PathStore.UnitPath::repath),
                    Codec.BOOL.optionalFieldOf("wanted", false).forGetter(PathStore.UnitPath::wanted))
            .apply(i, PathStore.UnitPath::new));

    private static final Codec<PathRequest> REQUEST = RecordCodecBuilder.create(i -> i.group(
                    Codec.INT.fieldOf("id").forGetter(PathRequest::id),
                    Codec.INT.fieldOf("handle").forGetter(PathRequest::handle),
                    Codec.LONG.fieldOf("tick").forGetter(PathRequest::tick),
                    Codec.INT.fieldOf("fromNode").forGetter(PathRequest::fromNode),
                    Codec.DOUBLE.optionalFieldOf("fromX", Double.NaN).forGetter(PathRequest::fromX),
                    Codec.DOUBLE.optionalFieldOf("fromZ", Double.NaN).forGetter(PathRequest::fromZ),
                    Codec.DOUBLE.fieldOf("goalX").forGetter(PathRequest::goalX),
                    Codec.DOUBLE.fieldOf("goalZ").forGetter(PathRequest::goalZ),
                    Codec.INT.fieldOf("cap").forGetter(PathRequest::cap),
                    Codec.INT.optionalFieldOf("groupId", 0).forGetter(PathRequest::groupId),
                    Codec.BOOL.optionalFieldOf("join", false).forGetter(PathRequest::join))
            .apply(i, PathRequest::new));

    private static final Codec<MemberPath> MEMBER_PATH = RecordCodecBuilder.create(i -> i.group(
                    Codec.INT.fieldOf("handle").forGetter(MemberPath::handle),
                    Codec.INT.fieldOf("fromNode").forGetter(MemberPath::fromNode),
                    Codec.DOUBLE.fieldOf("fromX").forGetter(MemberPath::fromX),
                    Codec.DOUBLE.fieldOf("fromZ").forGetter(MemberPath::fromZ),
                    Codec.intRange(MemberPath.NONE, MemberPath.SEARCH)
                            .fieldOf("join")
                            .forGetter(MemberPath::join),
                    WAYPOINTS.fieldOf("waypoints").forGetter(MemberPath::waypoints))
            .apply(i, MemberPath::new));

    private static final Codec<CoarseStretch.Point> STRETCH_POINT = RecordCodecBuilder.create(i -> i.group(
                    Codec.INT.fieldOf("node").forGetter(CoarseStretch.Point::node),
                    Codec.DOUBLE.fieldOf("x").forGetter(CoarseStretch.Point::x),
                    Codec.DOUBLE.fieldOf("z").forGetter(CoarseStretch.Point::z),
                    Codec.INT.fieldOf("floor").forGetter(CoarseStretch.Point::absFloor))
            .apply(i, CoarseStretch.Point::new));

    /** A coarse path across summary pages (CORE-09), in a result in flight or a unit marching on it. */
    private static final Codec<CoarseStretch> STRETCH = RecordCodecBuilder.create(i -> i.group(
                    STRETCH_POINT.listOf().fieldOf("points").forGetter(CoarseStretch::points),
                    DOUBLES.fieldOf("legCosts").forGetter(CoarseStretch::legCosts),
                    INTS.fieldOf("pages").forGetter(CoarseStretch::pages))
            .apply(i, CoarseStretch::new));

    private static final Codec<AbstractTravel.Saved> TRAVEL = RecordCodecBuilder.create(i -> i.group(
                    STRETCH.fieldOf("stretch").forGetter(AbstractTravel.Saved::stretch),
                    Codec.BOOL.optionalFieldOf("active", false).forGetter(AbstractTravel.Saved::active),
                    Codec.INT.optionalFieldOf("leg", 0).forGetter(AbstractTravel.Saved::leg),
                    Codec.DOUBLE.optionalFieldOf("progress", 0.0).forGetter(AbstractTravel.Saved::progress),
                    Codec.LONG.optionalFieldOf("last", 0L).forGetter(AbstractTravel.Saved::last),
                    Codec.LONG.optionalFieldOf("since", 0L).forGetter(AbstractTravel.Saved::since),
                    Codec.BOOL.optionalFieldOf("waiting", false).forGetter(AbstractTravel.Saved::waiting),
                    Codec.BOOL.optionalFieldOf("alerted", false).forGetter(AbstractTravel.Saved::alerted),
                    Codec.DOUBLE.optionalFieldOf("offX", 0.0).forGetter(AbstractTravel.Saved::offX),
                    Codec.DOUBLE.optionalFieldOf("offZ", 0.0).forGetter(AbstractTravel.Saved::offZ),
                    Codec.BOOL.optionalFieldOf("redirect", false).forGetter(AbstractTravel.Saved::redirect))
            .apply(i, AbstractTravel.Saved::new));

    private static final Codec<PathResult> RESULT = RecordCodecBuilder.create(i -> i.group(
                    Codec.INT.fieldOf("requestId").forGetter(PathResult::requestId),
                    PathStatus.CODEC.fieldOf("status").forGetter(PathResult::status),
                    WAYPOINTS.fieldOf("waypoints").forGetter(PathResult::waypoints),
                    Codec.INT.fieldOf("expansions").forGetter(PathResult::expansions),
                    MEMBER_PATH.listOf().optionalFieldOf("members", List.of()).forGetter(PathResult::members),
                    STRETCH.optionalFieldOf("coarse").forGetter(r -> Optional.ofNullable(r.coarse())))
            .apply(
                    i,
                    (id, status, waypoints, expansions, members, coarse) ->
                            new PathResult(id, status, waypoints, expansions, members, coarse.orElse(null))));

    private static final Codec<PathStore.Delivery> DELIVERY = RecordCodecBuilder.create(i -> i.group(
                    REQUEST.fieldOf("request").forGetter(PathStore.Delivery::request),
                    Codec.LONG.fieldOf("due").forGetter(PathStore.Delivery::due),
                    RESULT.fieldOf("result").forGetter(PathStore.Delivery::result))
            .apply(i, PathStore.Delivery::new));

    private static final Codec<PathStore.Waiting> WAITING = RecordCodecBuilder.create(i -> i.group(
                    Codec.INT.fieldOf("id").forGetter(PathStore.Waiting::id),
                    Codec.INT.fieldOf("handle").forGetter(PathStore.Waiting::handle),
                    Codec.INT.optionalFieldOf("group", 0).forGetter(PathStore.Waiting::group))
            .apply(i, PathStore.Waiting::new));

    static final Codec<PathStore.Queue> QUEUE = RecordCodecBuilder.create(i -> i.group(
                    Codec.INT.optionalFieldOf("nextRequestId", 1).forGetter(PathStore.Queue::nextRequestId),
                    DELIVERY.listOf().optionalFieldOf("deliveries", List.of()).forGetter(PathStore.Queue::deliveries),
                    Codec.LONG
                            .optionalFieldOf("lastPageChange", PathStore.NEVER)
                            .forGetter(PathStore.Queue::lastPageChange),
                    WAITING.listOf().optionalFieldOf("waiting", List.of()).forGetter(PathStore.Queue::waiting))
            .apply(i, PathStore.Queue::new));

    private static final Codec<MotionStore.Ladder> LADDER = RecordCodecBuilder.create(i -> i.group(
                    Codec.DOUBLE.optionalFieldOf("detourX", 0.0).forGetter(MotionStore.Ladder::detourX),
                    Codec.DOUBLE.optionalFieldOf("detourZ", 0.0).forGetter(MotionStore.Ladder::detourZ),
                    Codec.INT.optionalFieldOf("detourTicks", 0).forGetter(MotionStore.Ladder::detourTicks),
                    Codec.INT.optionalFieldOf("ghostTicks", 0).forGetter(MotionStore.Ladder::ghostTicks),
                    Codec.DOUBLE.optionalFieldOf("netX", 0.0).forGetter(MotionStore.Ladder::netX),
                    Codec.DOUBLE.optionalFieldOf("netZ", 0.0).forGetter(MotionStore.Ladder::netZ),
                    Codec.INT.optionalFieldOf("net", 0).forGetter(MotionStore.Ladder::net),
                    Codec.INT.optionalFieldOf("settle", 0).forGetter(MotionStore.Ladder::settle),
                    Codec.LONG.optionalFieldOf("netOrder", 0L).forGetter(MotionStore.Ladder::netOrder),
                    Codec.DOUBLE.optionalFieldOf("netBest", 0.0).forGetter(MotionStore.Ladder::netBest),
                    Codec.DOUBLE.optionalFieldOf("netAimX", 0.0).forGetter(MotionStore.Ladder::netAimX),
                    Codec.DOUBLE.optionalFieldOf("netAimZ", 0.0).forGetter(MotionStore.Ladder::netAimZ))
            .apply(i, MotionStore.Ladder::new));

    /** Each field defaults to a unit that never touched terrain, the only motion an M0 save has. */
    private static final Codec<MotionStore.Extra> MOTION = RecordCodecBuilder.create(i -> i.group(
                    Codec.DOUBLE.optionalFieldOf("vx", 0.0).forGetter(MotionStore.Extra::vx),
                    Codec.DOUBLE.optionalFieldOf("vz", 0.0).forGetter(MotionStore.Extra::vz),
                    Codec.INT.optionalFieldOf("floor", MotionStore.NO_FLOOR).forGetter(MotionStore.Extra::floor),
                    Codec.BOOL.optionalFieldOf("rising", false).forGetter(MotionStore.Extra::rising),
                    Codec.DOUBLE.optionalFieldOf("aimX", 0.0).forGetter(MotionStore.Extra::aimX),
                    Codec.DOUBLE.optionalFieldOf("aimZ", 0.0).forGetter(MotionStore.Extra::aimZ),
                    Codec.DOUBLE
                            .optionalFieldOf("best", Double.POSITIVE_INFINITY)
                            .forGetter(MotionStore.Extra::best),
                    Codec.INT.optionalFieldOf("stuck", 0).forGetter(MotionStore.Extra::stuck),
                    Codec.BOOL.optionalFieldOf("latched", false).forGetter(MotionStore.Extra::latched),
                    Codec.DOUBLE.optionalFieldOf("latchX", 0.0).forGetter(MotionStore.Extra::latchX),
                    Codec.DOUBLE.optionalFieldOf("latchZ", 0.0).forGetter(MotionStore.Extra::latchZ),
                    Codec.INT.optionalFieldOf("pushed", 0).forGetter(MotionStore.Extra::pushed),
                    LADDER.optionalFieldOf("ladder", MotionStore.Ladder.NONE).forGetter(MotionStore.Extra::ladder))
            .apply(i, MotionStore.Extra::new));

    /** A leaf of the unit tree by its name; M0's {@code "idle"} and {@code "walking"} name its two leaves. */
    private static final Codec<StateId> LEAF = Codec.STRING.comapFlatMap(
            name -> {
                StateId leaf = UnitAi.leaf(name);
                return leaf != null
                        ? DataResult.success(leaf)
                        : DataResult.error(() -> "unknown unit state '" + name + "'");
            },
            StateId::name);

    private static final Codec<List<Integer>> DATA = Codec.INT
            .listOf()
            .validate(words -> words.size() == 2
                    ? DataResult.success(words)
                    : DataResult.error(() -> "a unit state holds 2 data words, not " + words.size()));

    /**
     * A unit's machine, inlined into the unit: {@code "state"} as in M0, and {@code "data"} only once a word is set, so
     * a unit with both words 0 saves exactly as before.
     */
    private static final MapCodec<AiStateStore.Saved> AI = RecordCodecBuilder.mapCodec(i -> i.group(
                    LEAF.fieldOf("state").forGetter(AiStateStore.Saved::state),
                    DATA.optionalFieldOf("data", List.of(0, 0)).forGetter(s -> List.of(s.data0(), s.data1())))
            .apply(i, (state, data) -> new AiStateStore.Saved(state, data.get(0), data.get(1))));

    private static final Codec<Integer> ORDER_KIND = Codec.STRING.comapFlatMap(
            name -> {
                Integer kind = OrderKind.of(name);
                return kind != null
                        ? DataResult.success(kind)
                        : DataResult.error(() -> "unknown order kind '" + name + "'");
            },
            OrderKind::name);

    private static final Codec<OrderQueues.Order> ORDER = RecordCodecBuilder.create(i -> i.group(
                    ORDER_KIND.fieldOf("kind").forGetter(OrderQueues.Order::kind),
                    Vec2d.CODEC.fieldOf("target").forGetter(o -> new Vec2d(o.x(), o.z())),
                    Codec.INT.optionalFieldOf("group", 0).forGetter(OrderQueues.Order::group),
                    Codec.INT.optionalFieldOf("slot", 0).forGetter(OrderQueues.Order::slot),
                    Codec.INT.optionalFieldOf("attacks", 0).forGetter(OrderQueues.Order::target),
                    Vec2d.CODEC.listOf().optionalFieldOf("anchors", List.of()).forGetter(OrderQueues.Order::anchors))
            .apply(
                    i,
                    (kind, target, group, slot, unit, anchors) ->
                            new OrderQueues.Order(kind, target.x(), target.z(), group, slot, unit, anchors)));

    /**
     * The rest of a unit's queue, inlined into the unit beside its {@code "target"}: the current order's kind, group,
     * slot, attacked unit and anchors, and the orders after it, each written only when set, so M0's single order saves
     * exactly as before.
     */
    private static final MapCodec<OrderQueues.Saved> ORDERS = RecordCodecBuilder.mapCodec(i -> i.group(
                    ORDER_KIND.optionalFieldOf("kind", OrderKind.MOVE).forGetter(OrderQueues.Saved::kind),
                    Codec.INT.optionalFieldOf("group", 0).forGetter(OrderQueues.Saved::group),
                    Codec.INT.optionalFieldOf("slot", 0).forGetter(OrderQueues.Saved::slot),
                    Codec.INT.optionalFieldOf("attacks", 0).forGetter(OrderQueues.Saved::target),
                    ORDER.listOf().optionalFieldOf("queue", List.of()).forGetter(OrderQueues.Saved::next),
                    Vec2d.CODEC.listOf().optionalFieldOf("anchors", List.of()).forGetter(OrderQueues.Saved::anchors))
            .apply(i, OrderQueues.Saved::new));

    static final Codec<UnitRecord> UNIT = RecordCodecBuilder.create(i -> i.group(
                    Codec.INT.fieldOf("handle").forGetter(UnitRecord::handle),
                    TemplateId.CODEC.fieldOf("template").forGetter(UnitRecord::template),
                    FactionSlot.CODEC.fieldOf("faction").forGetter(UnitRecord::faction),
                    Codec.DOUBLE.fieldOf("x").forGetter(UnitRecord::x),
                    Codec.DOUBLE.fieldOf("y").forGetter(UnitRecord::y),
                    Codec.DOUBLE.fieldOf("z").forGetter(UnitRecord::z),
                    Codec.FLOAT.fieldOf("yaw").forGetter(UnitRecord::yaw),
                    AI.forGetter(UnitRecord::ai),
                    Vec2d.CODEC.optionalFieldOf("target").forGetter(u -> Optional.ofNullable(u.target())),
                    UNIT_PATH.optionalFieldOf("path", PathStore.UnitPath.NONE).forGetter(UnitRecord::path),
                    MOTION.optionalFieldOf("motion", MotionStore.Extra.NONE).forGetter(UnitRecord::motion),
                    ORDERS.forGetter(UnitRecord::orders),
                    Codec.DOUBLE.optionalFieldOf("damage", 0.0).forGetter(UnitRecord::damage),
                    TRAVEL.optionalFieldOf("travel").forGetter(u -> Optional.ofNullable(u.travel())))
            .apply(
                    i,
                    (handle, template, faction, x, y, z, yaw, ai, target, path, motion, orders, damage, travel) ->
                            new UnitRecord(
                                    handle,
                                    template,
                                    faction,
                                    x,
                                    y,
                                    z,
                                    yaw,
                                    ai,
                                    target.orElse(null),
                                    path,
                                    motion,
                                    orders,
                                    damage,
                                    travel.orElse(null))));

    private UnitsSection() {}
}
