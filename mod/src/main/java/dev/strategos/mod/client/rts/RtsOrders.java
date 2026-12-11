package dev.strategos.mod.client.rts;

import dev.strategos.core.client.hud.CarrierNews;
import dev.strategos.core.client.hud.CommandCard;
import dev.strategos.core.client.hud.GroundFireCard;
import dev.strategos.core.client.hud.PickUpCard;
import dev.strategos.core.client.input.Action;
import dev.strategos.core.client.order.AbilityIntents;
import dev.strategos.core.client.order.OrderIntents;
import dev.strategos.core.client.order.SlotPreview;
import dev.strategos.core.client.order.TradeOrders;
import dev.strategos.core.client.pick.CrosshairPick;
import dev.strategos.core.client.pick.Picking;
import dev.strategos.core.client.select.FocusTargets;
import dev.strategos.core.content.AbilityDef;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.Attack;
import dev.strategos.core.protocol.AttackGround;
import dev.strategos.core.protocol.Build;
import dev.strategos.core.protocol.BuildingState;
import dev.strategos.core.protocol.Command;
import dev.strategos.core.protocol.CommandBatch;
import dev.strategos.core.protocol.FormationShape;
import dev.strategos.core.protocol.MatchJoin;
import dev.strategos.core.protocol.PickUp;
import dev.strategos.core.protocol.QueueMode;
import dev.strategos.core.protocol.SetRally;
import dev.strategos.core.protocol.Stop;
import dev.strategos.core.protocol.Target;
import dev.strategos.core.protocol.Trade;
import dev.strategos.core.protocol.UnitHud;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.protocol.UseAbility;
import dev.strategos.mod.client.StrategosClient;
import dev.strategos.mod.client.net.ClientPayloads;
import dev.strategos.mod.client.rts.RtsMode.Pick;
import dev.strategos.mod.entity.UnitEntity;
import dev.strategos.mod.entity.UnitSpawnData;
import dev.strategos.mod.registry.ModDataMaps;
import dev.strategos.mod.server.net.payload.CommandsPayload;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;
import org.jspecify.annotations.Nullable;

/**
 * The orders RTS mode sends (UI-05, ORD-04, CAM-07): the right click's context order with its preview and markers,
 * stop, and the first-person keys, each one command through the {@code commands} payload. Split out of {@link RtsMode}
 * in M3 T1; client thread only.
 */
final class RtsOrders {
    private static final DustParticleOptions PREVIEW = new DustParticleOptions(new Vector3f(0.35f, 0.65f, 1f), 3f);
    private static final DustParticleOptions MARKER = new DustParticleOptions(new Vector3f(1f, 1f, 1f), 4f);
    private static final DustParticleOptions ATTACK_MARKER = new DustParticleOptions(new Vector3f(1f, 0.2f, 0.15f), 4f);
    private static final DustParticleOptions ATTACK_MOVE_MARKER =
            new DustParticleOptions(new Vector3f(1f, 0.6f, 0.1f), 4f);
    private static final DustParticleOptions GATHER_MARKER =
            new DustParticleOptions(new Vector3f(0.3f, 0.9f, 0.3f), 4f);

    private static final int NO_ABILITY = -1;

    private final RtsMode mode;
    private boolean previewing;
    private int ordersSent;
    private final List<double[]> markers =
            new ArrayList<>(); // world x, y, z, ticks left, kind (0 move, 1 attack, 2 attack-move)
    private boolean attackMove;
    private boolean attackGround; // the card's attack-ground button armed: the next click picks the cell (CMB-15)
    private @Nullable FormationShape formation; // the armed formation march's shape (ORD-06)
    private int ability = NO_ABILITY; // the armed ability's index in the template set (UNIT-10)
    private final FocusTargets focus = new FocusTargets();
    private @Nullable Command lastCommand;

    private final StandingTargeting standing;
    private final RtsCarriers carriers;

    RtsOrders(RtsMode mode) {
        this.mode = mode;
        this.standing = new StandingTargeting(mode, this);
        this.carriers = new RtsCarriers(mode, this);
    }

    /** The card's unload button (UNIT-08): each selected transport with cargo unloads at the landing nearest it. */
    void unloadHere() {
        carriers.unloadHere();
    }

    /** The patrol and guard targeting (ORD-07). */
    StandingTargeting standing() {
        return standing;
    }

    /** Another targeting arms: attack-move, a formation march and an ability drop out. */
    void disarmOthers() {
        attackMove = false;
        attackGround = false;
        formation = null;
        ability = NO_ABILITY;
    }

    /** A marker of {@code kind} (see {@code markers}) at the world place, for the targeting's clicks. */
    void mark(double x, double y, double z, int kind) {
        markers.add(new double[] {x, y, z, 40, kind});
    }

    /** Attack-move arms for the next right click; cancelling or selecting disarms it. */
    void fired(Action action) {
        standing.fired(action);
        if (action == Action.ATTACK_GROUND) {
            armAttackGround(); // the next click picks the cell (CMB-15)
            return;
        }
        if (action == Action.PICK_UP) {
            pickUp(); // no targeting: the nearest relic on the ground (MATCH-10)
            return;
        }
        if (action == Action.ATTACK_MOVE) {
            attackMove = true; // for the next right click
            attackGround = false;
            ability = NO_ABILITY;
            formation = null;
        } else if (action == Action.FORMATION_BOX
                || action == Action.FORMATION_LINE
                || action == Action.FORMATION_STAGGERED
                || action == Action.FORMATION_FLANK) {
            armFormation(
                    switch (action) {
                        case FORMATION_BOX -> FormationShape.BOX;
                        case FORMATION_LINE -> FormationShape.LINE;
                        case FORMATION_STAGGERED -> FormationShape.STAGGERED;
                        case FORMATION_FLANK -> FormationShape.FLANK;
                        default -> throw new AssertionError(action);
                    });
        } else if (action == Action.CANCEL || action == Action.SELECT || action == Action.BOX_SELECT) {
            attackMove = false;
            if (action != Action.SELECT) {
                attackGround = false; // a click fires it, in the screen's handler; cancel and a box drop it
            }
            if (action != Action.SELECT) {
                formation = null; // a click fires it, in the screen's handler; cancel and a box drop it
            } // an armed ability keeps through a click, which fires it, and goes with cancel or a box
            if (action != Action.SELECT) {
                ability = NO_ABILITY;
            }
        }
    }

    /**
     * The pick-up key or card button (MATCH-10): of the selected infantry, the one nearest a relic lying on the ground
     * takes it, and the others keep their orders; nothing happens without a relic on the ground or a free infantry
     * unit selected.
     */
    void pickUp() {
        MatchJoin join = StrategosClient.match();
        Minecraft mc = Minecraft.getInstance();
        if (join == null || mc.level == null) {
            return;
        }
        TemplateSet templates = StrategosClient.templates();
        Set<Integer> chosen = new HashSet<>(mode.selection().handles());
        List<PickUpCard.Carrier> carriers = new ArrayList<>();
        for (Entity e : mc.level.entitiesForRendering()) {
            if (e instanceof UnitEntity body
                    && body.spawnData() != null
                    && body.spawnData().matchId() == join.matchId()
                    && chosen.contains(body.spawnData().handle())
                    && PickUpCard.canCarry(templates, body.spawnData().templateIndex())) {
                carriers.add(new PickUpCard.Carrier(
                        body.spawnData().handle(), body.getX() - join.originX(), body.getZ() - join.originZ()));
            }
        }
        PickUpCard.Choice choice =
                PickUpCard.nearest(carriers, StrategosClient.model().relics());
        if (choice != null) {
            send(PickUp.replace(UnitSet.of(choice.unit()), choice.relic()));
        }
    }

    /** The command card's attack-ground button: the next click bombards the cell it picks (CMB-15). */
    void armAttackGround() {
        standing.disarm();
        disarmOthers();
        attackGround = true;
    }

    /** Whether attack-ground targeting is armed, for the card's frame. */
    boolean attackGroundArmed() {
        return attackGround;
    }

    /** Escape: drops attack-ground targeting; true when it was armed, so the key does not also pause. */
    boolean cancelAttackGround() {
        boolean armed = attackGround;
        attackGround = false;
        return armed;
    }

    /**
     * The click that ends attack-ground targeting (CMB-15): the capable units of the selection are ordered to bombard
     * the cell the cursor at window points picks, match-local, queued with Shift. It disarms; false when none was armed.
     */
    boolean fireAttackGround(double x, double y, boolean shift) {
        if (!attackGround) {
            return false;
        }
        attackGround = false;
        Pick pick = mode.pick(x, y);
        MatchJoin join = StrategosClient.match();
        Minecraft mc = Minecraft.getInstance();
        if (pick == null || join == null || mc.level == null) {
            return true;
        }
        TemplateSet templates = StrategosClient.templates();
        List<Integer> shooters = new ArrayList<>();
        Set<Integer> chosen = new HashSet<>(mode.selection().handles());
        for (Entity e : mc.level.entitiesForRendering()) {
            if (e instanceof UnitEntity body
                    && body.spawnData() != null
                    && body.spawnData().matchId() == join.matchId()
                    && chosen.contains(body.spawnData().handle())
                    && GroundFireCard.canFire(templates, body.spawnData().templateIndex())) {
                shooters.add(body.spawnData().handle());
            }
        }
        if (shooters.isEmpty()) {
            return true;
        }
        double wx = pick.entityId() < 0 ? pick.x() + 0.5 : pick.x();
        double wz = pick.entityId() < 0 ? pick.z() + 0.5 : pick.z();
        double wy = pick.entityId() < 0 ? pick.y() + 1 : pick.y();
        AttackGround command = new AttackGround(
                UnitSet.of(shooters.stream().mapToInt(Integer::intValue).toArray()),
                (int) Math.floor(wx) - join.originX(),
                (int) Math.floor(pick.y()),
                (int) Math.floor(wz) - join.originZ(),
                shift ? QueueMode.QUEUE : QueueMode.REPLACE);
        if (send(command)) {
            markers.add(new double[] {wx, wy, wz, shift ? 200 : 40, 1});
        }
        return true;
    }

    /** The next click on the ground marches the selection in a formation of {@code shape} (ORD-06). */
    void armFormation(FormationShape shape) {
        standing.disarm();
        formation = shape;
        attackMove = false;
        attackGround = false;
        ability = NO_ABILITY;
    }

    /** The armed formation's shape code, -1 for none. */
    int formationArmed() {
        FormationShape shape = formation;
        return shape == null ? -1 : shape.code();
    }

    /**
     * The click that ends a formation march's targeting (ORD-06): the selection marches to the ground the cursor at
     * window points picks, in one formation of the armed shape, replacing its orders (Shift is not offered). It
     * disarms; false when none was armed.
     */
    boolean fireFormation(double x, double y) {
        FormationShape shape = formation;
        formation = null;
        if (shape == null) {
            return false;
        }
        Pick pick = mode.pick(x, y);
        MatchJoin join = StrategosClient.match();
        if (pick == null || join == null) {
            return true;
        }
        double wx = pick.entityId() < 0 ? pick.x() + 0.5 : pick.x();
        double wz = pick.entityId() < 0 ? pick.z() + 0.5 : pick.z();
        Command command =
                OrderIntents.formation(mode.selection().handles(), wx - join.originX(), wz - join.originZ(), shape);
        if (command != null && send(command)) {
            markers.add(new double[] {wx, pick.entityId() < 0 ? pick.y() + 1 : pick.y(), wz, 40, 2});
        }
        return true;
    }

    /** Targeting arms with the ability at {@code index} of the set (UNIT-10): the next click aims it. */
    void armAbility(int index) {
        standing.disarm();
        ability = index;
        attackMove = false;
        attackGround = false;
        formation = null;
    }

    /** The armed ability's index in the template set, -1 for none. */
    int abilityArmed() {
        return ability;
    }

    /**
     * The click that aims the armed ability (UNIT-10): a point on the ground for a point or area ability, the unit
     * under the cursor for a unit ability, as one {@code UseAbility} of the selected units that have it, queued with
     * Shift for an aimed ability. It disarms; false when none was armed.
     */
    boolean fireAbility(double x, double y, boolean shift) {
        int index = ability;
        ability = NO_ABILITY;
        if (index == NO_ABILITY) {
            return false;
        }
        TemplateSet templates = StrategosClient.templates();
        Pick pick = mode.pick(x, y);
        MatchJoin join = StrategosClient.match();
        Minecraft mc = Minecraft.getInstance();
        if (pick == null
                || join == null
                || mc.level == null
                || index >= templates.abilities().size()) {
            return true;
        }
        AbilityDef def = templates.abilities().get(index);
        Map<Integer, Integer> templateOf = new HashMap<>();
        for (Entity e : mc.level.entitiesForRendering()) {
            if (e instanceof UnitEntity body
                    && body.spawnData() != null
                    && body.spawnData().matchId() == join.matchId()) {
                templateOf.put(body.spawnData().handle(), body.spawnData().templateIndex());
            }
        }
        Target target;
        if (def.aim() == AbilityDef.Aim.UNIT) {
            Integer unit = pick.entityId() >= 0
                            && mc.level.getEntity(pick.entityId()) instanceof UnitEntity body
                            && body.spawnData() != null
                            && body.spawnData().matchId() == join.matchId()
                    ? body.spawnData().handle()
                    : null;
            if (unit == null) {
                return true; // not on a unit: nothing is sent
            }
            target = Target.unit(unit);
        } else {
            double wx = pick.entityId() < 0 ? pick.x() + 0.5 : pick.x();
            double wz = pick.entityId() < 0 ? pick.z() + 0.5 : pick.z();
            target = Target.point(wx - join.originX(), wz - join.originZ());
        }
        int[] owners =
                AbilityIntents.owners(templates, mode.selection().handles(), h -> templateOf.getOrDefault(h, -1), def);
        UseAbility use = AbilityIntents.use(owners, def, target, shift);
        if (use != null && send(use)) {
            double wx = pick.entityId() < 0 ? pick.x() + 0.5 : pick.x();
            double wz = pick.entityId() < 0 ? pick.z() + 0.5 : pick.z();
            markers.add(new double[] {wx, pick.entityId() < 0 ? pick.y() + 1 : pick.y(), wz, shift ? 200 : 40, 2});
        }
        return true;
    }

    /** The click that fires an armed ability, formation march or patrol or guard; false when none is armed. */
    boolean fireArmed(double x, double y, boolean shift) {
        return fireAbility(x, y, shift)
                || fireFormation(x, y)
                || fireAttackGround(x, y, shift)
                || standing.fire(x, y, shift);
    }

    void preview(boolean on) {
        previewing = on;
    }

    /** Orders sent from the RTS screen, for scenarios. */
    int ordersSent() {
        return ordersSent;
    }

    /** The last command a right click sent, for scenarios; null before any. */
    @Nullable Command lastCommand() {
        return lastCommand;
    }

    /** Whether the next right click attack-moves (ORD-04): its key was pressed since the last order. */
    boolean attackMoveArmed() {
        return attackMove;
    }

    /** The target every selected unit was last told to attack, or null (ORD-05's ring). */
    @Nullable Integer focusedTarget() {
        return focus.shared(mode.selection().handles());
    }

    /** STOP: the selection's orders end (ORD-02). */
    void stop() {
        if (mode.selection().handles().isEmpty()) {
            return;
        }
        int[] handles =
                mode.selection().handles().stream().mapToInt(Integer::intValue).toArray();
        if (ClientPayloads.toServer(new CommandsPayload(
                new CommandBatch(mode.nextCommandSequence(), List.of(new Stop(UnitSet.of(handles)))), ""))) {
            ordersSent++;
            focus.release(handles);
        }
    }

    /**
     * The context order for the selection to what the cursor at window points picks (UI-05, ORD-04): an Attack on an
     * enemy's body or building, a Build on an own unfinished building, else a Move to the block or unit there, or with
     * attack-move armed an AttackMove there, match-local, queued with Shift; one command per click. Attack-move disarms with the click.
     * With {@code force} (Ctrl) an own unit or building under the cursor is attacked too, and with {@code spread} (Alt)
     * an enemy's attack is shared over the enemies round it (ORD-05); with {@code capture} (the capture key held) an
     * enemy's building is captured instead of attacked (CMB-10).
     */
    void order(double x, double y, boolean shift, boolean force, boolean spread, boolean capture) {
        previewing = false;
        if (standing.rightClick()) { // a patrol being targeted is sent, or a targeting cancelled
            return;
        }
        if (fireAbility(x, y, shift)
                || fireFormation(x, y)
                || fireAttackGround(x, y, shift)) { // an armed targeting takes the click
            return;
        }
        boolean armed = attackMove;
        attackMove = false;
        Pick pick = mode.pick(x, y);
        MatchJoin join = StrategosClient.match();
        Minecraft mc = Minecraft.getInstance();
        if (pick == null || join == null || mc.level == null) {
            return;
        }
        double wx = pick.entityId() < 0 ? pick.x() + 0.5 : pick.x();
        double wz = pick.entityId() < 0 ? pick.z() + 0.5 : pick.z();
        Integer building = mode.selection().building();
        if (building != null) { // a selected building's right click sets its rally point (PROD-03)
            SetRally rally = new SetRally(
                    UnitSet.of(building),
                    (int) Math.floor(pick.x()) - join.originX(),
                    (int) Math.floor(pick.y()),
                    (int) Math.floor(pick.z()) - join.originZ());
            if (send(rally)) {
                markers.add(new double[] {wx, pick.entityId() < 0 ? pick.y() + 1 : pick.y(), wz, 40, 0});
            }
            return;
        }
        int enemy = 0;
        if (pick.entityId() >= 0
                && mc.level.getEntity(pick.entityId()) instanceof UnitEntity body
                && body.spawnData() != null
                && body.spawnData().matchId() == join.matchId()
                && !join.alliedFaction(body.spawnData().faction())) {
            enemy = body.spawnData().handle();
        }
        BuildingState.Entry struck = RtsPicks.buildingAt(pick);
        if (enemy == 0 && struck != null && !join.alliedFaction(struck.faction())) {
            enemy = struck.handle(); // an enemy's building: an attack, which torches carry out (CMB-03)
        }
        int ownTarget = 0;
        if (force && !armed && enemy == 0) { // Ctrl: an own unit or building is the target
            if (pick.entityId() >= 0
                    && mc.level.getEntity(pick.entityId()) instanceof UnitEntity body
                    && body.spawnData() != null
                    && body.spawnData().matchId() == join.matchId()
                    && join.controlsFaction(body.spawnData().faction())) {
                ownTarget = body.spawnData().handle();
            } else if (struck != null && join.controlsFaction(struck.faction())) {
                ownTarget = struck.handle();
            }
        }
        boolean modified = !armed && (ownTarget != 0 || (spread && enemy != 0));
        boolean resource = !armed && enemy == 0 && ownTarget == 0 && pick.entityId() < 0 && yieldsResource(mc, pick);
        BuildingState.Entry site = !armed
                        && enemy == 0
                        && ownTarget == 0
                        && struck != null
                        && join.controlsFaction(struck.faction())
                        && (struck.state() != CommandCard.COMPLETE || struck.health() < UnitHud.WHOLE)
                ? struck // an own foundation: the builders help (M4 T2); a damaged building: they repair it (BLD-06)
                : null;
        boolean help = site != null;
        BuildingState.Entry taken = capture
                        && !armed
                        && struck != null
                        && !join.alliedFaction(struck.faction()) // never one's own or an ally's (CMB-10)
                ? struck
                : null;
        Trade trade = struck == null || armed || taken != null || modified
                ? null
                : TradeOrders.at(
                        StrategosClient.templates(),
                        mode.selection().handles(),
                        StrategosClient.model()::unit,
                        struck,
                        join.alliedFaction(struck.faction()),
                        shift); // traders run a route to a market (ECO-13)
        List<Integer> rest = mode.selection().handles();
        if (trade != null && send(trade)) { // the traders trade; the others take the click's ordinary order
            markers.add(new double[] {wx, pick.entityId() < 0 ? pick.y() + 1 : pick.y(), wz, shift ? 200 : 40, 0});
        }
        if (trade != null) {
            rest = TradeOrders.others(rest, trade);
            if (rest.isEmpty()) {
                return;
            }
        }
        List<Integer> afterCarriers = trade != null || struck != null || armed || modified
                ? null
                : carriers.click(pick, rest); // land units board an own transport, a loaded transport unloads (UNIT-08)
        if (afterCarriers != null) {
            markers.add(new double[] {wx, pick.entityId() < 0 ? pick.y() + 1 : pick.y(), wz, 40, 0});
            rest = afterCarriers;
            if (rest.isEmpty()) {
                return;
            }
        }
        Command command = taken != null
                ? OrderIntents.capture(rest, taken.handle())
                : modified
                        ? OrderIntents.attack(rest, ownTarget != 0 ? ownTarget : enemy, shift, ownTarget != 0, spread)
                        : site != null
                                ? new Build(
                                        UnitSet.of(rest.stream()
                                                .mapToInt(Integer::intValue)
                                                .toArray()),
                                        site.handle(),
                                        shift ? QueueMode.QUEUE : QueueMode.REPLACE)
                                : resource
                                        ? OrderIntents.gather(
                                                rest,
                                                (int) Math.floor(pick.x()) - join.originX(),
                                                (int) Math.floor(pick.y()),
                                                (int) Math.floor(pick.z()) - join.originZ(),
                                                shift)
                                        : OrderIntents.context(
                                                rest, enemy, wx - join.originX(), wz - join.originZ(), shift, armed);
        if (command == null) {
            return;
        }
        if (ClientPayloads.toServer(
                new CommandsPayload(new CommandBatch(mode.nextCommandSequence(), List.of(command)), ""))) {
            ordersSent++;
            lastCommand = command;
            int[] ordered = rest.stream().mapToInt(Integer::intValue).toArray();
            if (command instanceof Attack attack) {
                focus.focus(ordered, attack.target(), shift);
            } else if (!shift) {
                focus.release(ordered); // a spread, a move or any other order holds no single target
            }
            boolean attacking = enemy != 0 || ownTarget != 0;
            int kind = armed ? 2 : attacking ? 1 : resource || help ? 3 : 0;
            double my = pick.entityId() < 0 ? pick.y() + 1 : pick.y() + (attacking ? 2.2 : 0); // over a target's head
            markers.add(new double[] {wx, my, wz, shift ? 200 : 40, kind});
        }
    }

    /**
     * While the right button is held: each selected unit's place, as dust, every few ticks; forced, since a plain
     * particle further than 32 blocks from the camera, as the RTS camera always is, is never made (LevelRenderer).
     */
    void showPreview(Minecraft mc, long ticks) {
        MatchJoin join = StrategosClient.match();
        if (!previewing || join == null || mc.level == null || ticks % 3 != 0) {
            return;
        }
        Pick pick = mode.pick(mc.mouseHandler.xpos(), mc.mouseHandler.ypos());
        if (pick == null) {
            return;
        }
        double tx = (pick.entityId() < 0 ? pick.x() + 0.5 : pick.x()) - join.originX();
        double tz = (pick.entityId() < 0 ? pick.z() + 0.5 : pick.z()) - join.originZ();
        List<double[]> members = new ArrayList<>();
        double radius = 0;
        for (Entity e : mc.level.entitiesForRendering()) {
            if (e instanceof UnitEntity body
                    && body.spawnData() != null
                    && mode.selection().contains(body.spawnData().handle())) {
                members.add(new double[] {e.getX() - join.originX(), e.getZ() - join.originZ()});
                var template =
                        StrategosClient.templates().byIndex(body.spawnData().templateIndex());
                radius = Math.max(radius, template == null ? 0.35 : template.radius());
            }
        }
        double y = pick.entityId() < 0 ? pick.y() + 1.1 : pick.y() + 0.1;
        for (double[] place : SlotPreview.places(members, radius, tx, tz, join.sizeX(), join.sizeZ())) {
            mc.level.addParticle(PREVIEW, true, place[0] + join.originX(), y, place[1] + join.originZ(), 0, 0, 0);
        }
    }

    /** Whether the block picked has a {@code strategos:resource_yield} entry, which the server syncs (ECO-05). */
    private static boolean yieldsResource(Minecraft mc, Pick pick) {
        if (mc.level == null) {
            return false;
        }
        BlockState state = mc.level.getBlockState(BlockPos.containing(pick.x(), pick.y(), pick.z()));
        return state.getBlockHolder().getData(ModDataMaps.RESOURCE_YIELD) != null;
    }

    /**
     * The clicked point and queued waypoints, as dust, for a while: white a move, red an attack, orange attack-move,
     * green gathering.
     */
    void showMarkers(Minecraft mc, long ticks) {
        if (mc.level == null) {
            return;
        }
        markers.removeIf(m -> --m[3] <= 0);
        if (ticks % 4 == 0) {
            for (double[] m : markers) {
                DustParticleOptions dust =
                        m[4] == 1 ? ATTACK_MARKER : m[4] == 2 ? ATTACK_MOVE_MARKER : m[4] == 3 ? GATHER_MARKER : MARKER;
                mc.level.addParticle(dust, true, m[0], m[1] + 0.2, m[2], 0, 0.05, 0);
            }
        }
    }

    /** In first person: the selection moves to the block the player looks at, up to 128 blocks away (CAM-05). */
    void orderHere(Minecraft mc) {
        LocalPlayer player = mc.player;
        MatchJoin join = StrategosClient.match();
        if (player == null || mc.level == null || join == null) {
            return;
        }
        UnitEntity looked = crosshairUnit();
        UnitSpawnData data = looked == null ? null : looked.spawnData();
        Command command;
        if (data != null && !join.alliedFaction(data.faction())) {
            command = OrderIntents.context(mode.selection().handles(), data.handle(), 0, 0, false, false); // CAM-07
        } else {
            Vec3 eye = player.getEyePosition();
            Vec3 far = eye.add(player.getViewVector(1).scale(128));
            BlockHitResult hit =
                    mc.level.clip(new ClipContext(eye, far, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player));
            if (hit.getType() != HitResult.Type.BLOCK) {
                return;
            }
            double wx = hit.getBlockPos().getX() + 0.5;
            double wz = hit.getBlockPos().getZ() + 0.5;
            command = OrderIntents.move(mode.selection().handles(), wx - join.originX(), wz - join.originZ(), false);
        }
        send(command);
    }

    /** In first person: the selection follows the player, keeping places behind it (CAM-07). */
    void followMe() {
        send(OrderIntents.follow(mode.selection().handles()));
    }

    /** One command, as its own batch, the last sent; whether it went. */
    boolean send(@Nullable Command command) {
        return sendNumbered(command) >= 0;
    }

    /** As {@link #send}, answering the command's sequence number, -1 when nothing was sent. */
    int sendNumbered(@Nullable Command command) {
        if (command == null) {
            return -1;
        }
        int seq = mode.nextCommandSequence();
        if (ClientPayloads.toServer(new CommandsPayload(new CommandBatch(seq, List.of(command)), ""))) {
            ordersSent++;
            lastCommand = command;
            return seq;
        }
        return -1;
    }

    /** Sends a transport command and remembers its number, so its refusal is worded for a transport (UNIT-08). */
    boolean sendCarrier(Command command, CarrierNews.Sent sent) {
        int seq = sendNumbered(command);
        if (seq >= 0) {
            mode.carrierSent(seq, sent);
        }
        return seq >= 0;
    }

    /**
     * In first person: the match's body under the crosshair, the nearest the look's ray enters before any block within
     * reach (CAM-07.2); null for none.
     */
    @Nullable UnitEntity crosshairUnit() {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        MatchJoin join = StrategosClient.match();
        if (player == null || mc.level == null || join == null) {
            return null;
        }
        Vec3 eye = player.getEyePosition();
        Picking.Ray ray = CrosshairPick.ray(eye.x, eye.y, eye.z, player.getYRot(), player.getXRot());
        Vec3 far = eye.add(player.getViewVector(1).scale(CrosshairPick.REACH));
        BlockHitResult hit =
                mc.level.clip(new ClipContext(eye, far, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player));
        double block =
                hit.getType() == HitResult.Type.BLOCK ? hit.getLocation().distanceTo(eye) : Double.POSITIVE_INFINITY;
        List<CrosshairPick.Body> bodies = new ArrayList<>();
        Map<Integer, UnitEntity> byHandle = new HashMap<>();
        for (Entity e : mc.level.entitiesForRendering()) {
            if (e instanceof UnitEntity body
                    && body.spawnData() != null
                    && body.spawnData().matchId() == join.matchId()
                    && !body.isDeadOrDying()
                    && e.distanceToSqr(eye) < CrosshairPick.REACH * CrosshairPick.REACH) {
                var box = e.getBoundingBox();
                bodies.add(new CrosshairPick.Body(
                        body.spawnData().handle(), box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ));
                byHandle.put(body.spawnData().handle(), body);
            }
        }
        int handle = CrosshairPick.pick(ray, bodies, block);
        return handle == 0 ? null : byHandle.get(handle);
    }
}
