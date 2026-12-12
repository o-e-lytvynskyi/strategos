package dev.strategos.mod.server.tick;

import dev.strategos.core.content.TechDef;
import dev.strategos.core.protocol.Fx;
import dev.strategos.core.protocol.FxKind;
import dev.strategos.core.protocol.MatchNews;
import dev.strategos.core.protocol.NoticeMsg;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.sim.BellRung;
import dev.strategos.core.sim.BlockCracked;
import dev.strategos.core.sim.BlockFell;
import dev.strategos.core.sim.BuildingDestroyed;
import dev.strategos.core.sim.BuildingHurt;
import dev.strategos.core.sim.CarcassGone;
import dev.strategos.core.sim.CarcassLeft;
import dev.strategos.core.sim.CommandResult;
import dev.strategos.core.sim.CountdownCancelled;
import dev.strategos.core.sim.CountdownStarted;
import dev.strategos.core.sim.FactionDefeated;
import dev.strategos.core.sim.FlameShown;
import dev.strategos.core.sim.MatchEnded;
import dev.strategos.core.sim.Notice;
import dev.strategos.core.sim.OutputEvent;
import dev.strategos.core.sim.PageEvicted;
import dev.strategos.core.sim.PageWanted;
import dev.strategos.core.sim.ShotFired;
import dev.strategos.core.sim.ShotLanded;
import dev.strategos.core.sim.TechResearched;
import dev.strategos.core.sim.TickOutputs;
import dev.strategos.core.sim.UnderAttack;
import dev.strategos.core.sim.UnitCreated;
import dev.strategos.core.sim.UnitDeployChanged;
import dev.strategos.core.sim.UnitDied;
import dev.strategos.core.sim.UnitGear;
import dev.strategos.core.sim.UnitHurt;
import dev.strategos.core.sim.UnitRanked;
import dev.strategos.core.sim.UnitState;
import dev.strategos.core.sim.UnitStateChanged;
import dev.strategos.core.sim.UnitStruck;
import dev.strategos.core.sim.WaveAnnounced;
import dev.strategos.core.sim.WorldEffect;
import dev.strategos.core.sim.world.WriteSite;
import dev.strategos.mod.StrategosServer;
import dev.strategos.mod.entity.UnitEntity;
import dev.strategos.mod.registry.ModEntityTypes;
import dev.strategos.mod.server.body.GearItems;
import dev.strategos.mod.server.body.KinematicDriver;
import dev.strategos.mod.server.match.MatchRuntime;
import dev.strategos.mod.server.net.Audience;
import dev.strategos.mod.server.net.FxSender;
import dev.strategos.mod.server.net.payload.FeedbackPayload;
import dev.strategos.mod.server.net.payload.FxPayload;
import dev.strategos.mod.server.net.payload.MatchEventPayload;
import dev.strategos.mod.server.world.BlockWriter;
import dev.strategos.mod.server.world.FollowTickets;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import org.jspecify.annotations.Nullable;

/** Applies a step's outputs to the world: fx, replies, body requests, block writes for the writer, then the poses. */
public final class OutputAppliers {
    private OutputAppliers() {}

    public static void apply(MatchRuntime rt, ServerLevel level, TickOutputs out) {
        FxSender.send(rt, out, StrategosServer.get().net()); // while the dead still have their bodies
        @Nullable List<Fx.Event> fallen = null;
        for (OutputEvent event : out.events()) {
            switch (event) {
                case CommandResult result -> {
                    Consumer<CommandResult> reply = rt.takeReply(result);
                    if (reply != null) {
                        reply.accept(result);
                    } else {
                        rt.log().debug(out.tick(), "{}", result);
                    }
                }
                case UnitCreated created -> rt.bodies().want(created.handle());
                case UnitStruck struck -> {
                    UnitEntity body = rt.bodies().get(struck.attacker());
                    if (body != null) { // the arm's swing, for those who track the body
                        body.swing(InteractionHand.MAIN_HAND);
                    }
                }
                case ShotFired fired -> {
                    // the fx is FxSender's, from T3c.2; a siege arm's throw swings it for the trackers (CMB-15)
                    UnitEntity body = rt.bodies().get(fired.shooter());
                    if (body != null && body.getType().equals(ModEntityTypes.UNIT_LARGE.get())) {
                        body.swing(InteractionHand.MAIN_HAND);
                    }
                }
                case ShotLanded landed -> {} // as ShotFired
                case UnitHurt hurt -> {
                    UnitEntity body = rt.bodies().get(hurt.handle());
                    if (body != null) { // the red flash, for those who track the body
                        level.broadcastDamageEvent(body, level.damageSources().generic());
                    }
                }
                case UnitDied died -> {
                    int carcass = carcassOf(out, died.handle());
                    if (carcass != 0) {
                        rt.bodies().carcass(died.handle(), carcass); // an animal's body stays (ECO-16)
                    } else {
                        rt.bodies().die(died.handle(), level.damageSources().generic());
                    }
                }
                case BlockFell fell -> {
                    if (fell.x() >= 0
                            && fell.z() >= 0
                            && fell.x() < rt.space().sizeX()
                            && fell.z() < rt.space().sizeZ()) {
                        BlockState state = StrategosServer.get().writer().tryState(fell.state());
                        if (state != null) {
                            if (fallen == null) {
                                fallen = new ArrayList<>();
                            }
                            fallen.add(Fx.Event.block(
                                    FxKind.BLOCK_BREAK,
                                    fell.x(),
                                    fell.y() - rt.space().origin().getY(),
                                    fell.z(),
                                    Block.getId(state)));
                        }
                    }
                }
                case CarcassLeft left -> {} // its UnitDied kept the body
                case CarcassGone gone -> rt.bodies().carcassGone(gone.node());
                case BlockCracked cracked -> {} // FxSender sent it before the outputs applied
                case FlameShown flame -> {} // as a crack: FxSender sent it
                case BellRung bell -> {} // as a crack: FxSender sent it
                case BuildingHurt hurt -> {} // the under-attack alert's (UI-12)
                case FactionDefeated defeated ->
                    StrategosServer.get()
                            .net()
                            .send(
                                    new Audience.Match(rt.id()),
                                    new MatchEventPayload(new MatchNews(
                                            rt.id().value(),
                                            out.tick(),
                                            MatchNews.DEFEATED,
                                            defeated.faction().value(),
                                            out.tick())));
                case UnderAttack attacked ->
                    StrategosServer.get()
                            .net()
                            .send(
                                    new Audience.ViewingFaction(rt.id(), attacked.faction()),
                                    new MatchEventPayload(new MatchNews(
                                            rt.id().value(),
                                            out.tick(),
                                            MatchNews.ALERT,
                                            attacked.faction().value(),
                                            0,
                                            (float) attacked.x(),
                                            (float) attacked.z())));
                case WaveAnnounced wave ->
                    StrategosServer.get()
                            .net()
                            .send(
                                    new Audience.Match(rt.id()),
                                    new MatchEventPayload(new MatchNews(
                                            rt.id().value(),
                                            out.tick(),
                                            MatchNews.WAVE,
                                            wave.faction().value(),
                                            wave.leaves(),
                                            wave.x(),
                                            wave.z())));
                case TechResearched researched -> {
                    rt.log()
                            .debug(
                                    out.tick(),
                                    "faction {} researched {}",
                                    researched.faction().value(),
                                    researched.tech());
                    var core = rt.core(); // outputs come from a step, so the core is there
                    TechDef tech =
                            core == null ? null : core.queries().templates().tech(researched.tech());
                    if (tech != null && tech.isPhase()) { // a phase notice goes to every participant (TECH-02)
                        StrategosServer.get()
                                .net()
                                .send(
                                        new Audience.Match(rt.id()),
                                        new MatchEventPayload(new MatchNews(
                                                rt.id().value(),
                                                out.tick(),
                                                MatchNews.PHASE,
                                                researched.faction().value(),
                                                tech.ordinal())));
                    }
                    // any other tech has no visible effect yet: the feed shows it from T14 (UI-21)
                }
                case MatchEnded ended -> {
                    StrategosServer.get()
                            .net()
                            .send(
                                    new Audience.Match(rt.id()),
                                    new MatchEventPayload(new MatchNews(
                                            rt.id().value(),
                                            out.tick(),
                                            MatchNews.ENDED,
                                            ended.winner(),
                                            ended.ticks(),
                                            0,
                                            0,
                                            ended.winners())));
                    StrategosServer.get().matches().end(rt.id());
                }
                case CountdownStarted started ->
                    StrategosServer.get()
                            .net()
                            .send(
                                    new Audience.Match(rt.id()),
                                    new MatchEventPayload(MatchNews.countdownStart(
                                            rt.id().value(),
                                            out.tick(),
                                            started.condition(),
                                            started.holder().value(),
                                            started.endTick())));
                case CountdownCancelled cancelled ->
                    StrategosServer.get()
                            .net()
                            .send(
                                    new Audience.Match(rt.id()),
                                    new MatchEventPayload(MatchNews.countdownCancel(
                                            rt.id().value(),
                                            out.tick(),
                                            cancelled.condition(),
                                            cancelled.holder().value())));
                case BuildingDestroyed destroyed ->
                    rt.log().info(out.tick(), "building {} fell", destroyed.handle()); // its blocks are effects
                case WorldEffect effect -> {
                    BlockWriter writer = StrategosServer.get().writer();
                    BlockPos origin = rt.space().origin();
                    BlockPos pos = new BlockPos(origin.getX() + effect.x(), effect.y(), origin.getZ() + effect.z());
                    BlockState state;
                    if (effect.propertiesOnly()) { // set on the block standing there
                        BlockState current = BlockWriter.loadedState(level, pos);
                        if (current == null) { // an unloaded chunk: the last one per block waits for its load
                            writer.enqueueProperties(
                                    level,
                                    new WriteSite(rt.id().value(), effect.site()),
                                    effect.priority(),
                                    pos,
                                    effect.state(),
                                    effect.owner());
                        }
                        state = current == null ? null : BlockWriter.withProperties(current, effect.state());
                    } else {
                        state = writer.tryState(effect.state());
                    }
                    var marker = effect.marker();
                    if (state != null && marker != null) {
                        writer.enqueueMarker(
                                level, new WriteSite(rt.id().value(), effect.site()), pos, state, marker, () -> {
                                    var core = rt.core();
                                    return core != null
                                            && core.queries().activeTreasureId(effect.x(), effect.z()) == marker.id();
                                });
                    } else if (state != null) { // properties the block standing there lacks: someone replaced it
                        writer.enqueue(
                                level,
                                new WriteSite(rt.id().value(), effect.site()),
                                effect.priority(),
                                pos,
                                state,
                                effect.owner());
                    }
                }
                case UnitGear gear -> {
                    var core = rt.core(); // outputs come from a step, so the core is there
                    if (core != null) {
                        rt.bodies()
                                .gear(
                                        gear.handle(),
                                        GearItems.tool(gear.tool()),
                                        GearItems.load(
                                                core.queries().config().rules().economy(),
                                                gear.resource(),
                                                gear.subtype()));
                    }
                }
                case UnitDeployChanged deploy -> {
                    UnitEntity body = rt.bodies().get(deploy.handle()); // the arm's phase for the trackers (CMB-15)
                    if (body != null) {
                        body.setDeploy(deploy.deploy());
                    }
                }
                case UnitRanked ranked -> rt.bodies().rank(ranked.handle(), ranked.rank());
                case Notice notice ->
                    StrategosServer.get()
                            .net()
                            .send(
                                    new Audience.Faction(rt.id(), notice.faction()),
                                    new FeedbackPayload(
                                            new NoticeMsg(notice.kind(), notice.handle(), notice.detail())));
                case UnitStateChanged changed -> {
                    if (changed.to() == UnitState.GARRISONED) {
                        rt.bodies().shelter(changed.handle()); // inside a building: no body (BLD-16)
                    } else if (changed.from() == UnitState.GARRISONED) {
                        rt.bodies().want(changed.handle()); // out at the door: a body again
                    }
                    rt.log()
                            .debug(
                                    out.tick(),
                                    "unit {} {} -> {}",
                                    Handle.toString(changed.handle()),
                                    changed.from(),
                                    changed.to());
                }
                case PageEvicted evicted -> {
                    // a page a follow ticket still holds is captured again: its chunks stay loaded, no load event comes
                    var tickets = rt.existingFollowTickets();
                    if (tickets != null) {
                        tickets.evicted(evicted.px(), evicted.pz());
                    }
                    rt.log().debug(out.tick(), "page ({}, {}) evicted", evicted.px(), evicted.pz());
                }
                case PageWanted wanted -> {
                    if (wanted.follow()) { // CORE-09: the next page of a group across summary pages, every tick
                        rt.followTickets(level).want(wanted.px(), wanted.pz());
                    } else {
                        rt.log().debug(out.tick(), "page ({}, {}) wanted", wanted.px(), wanted.pz());
                    }
                }
            }
        }
        if (fallen != null) {
            for (int from = 0; from < fallen.size(); from += Fx.MAX_EVENTS) {
                List<Fx.Event> part = fallen.subList(from, Math.min(fallen.size(), from + Fx.MAX_EVENTS));
                Fx.Event first = part.getFirst();
                StrategosServer.get()
                        .net()
                        .send(
                                new Audience.SeesCell(rt.id(), (first.x8() >> 7) * 16, (first.z8() >> 7) * 16),
                                new FxPayload(new Fx(rt.id().value(), List.copyOf(part))));
            }
        }
        FollowTickets followed = rt.existingFollowTickets();
        if (followed != null) { // places, replaces and releases this tick's follow tickets (CORE-09, M13 section 2.6)
            var core = rt.core();
            followed.endTick(
                    out.tick(),
                    core == null ? 0 : core.queries().config().rules().followTickets());
        }
        KinematicDriver.apply(level, rt.space(), rt.bodies(), out.bodies());
        rt.bodies().tickDying();
    }

    /** The carcass node animal {@code handle} left this step, or 0. */
    private static int carcassOf(TickOutputs out, int handle) {
        for (OutputEvent e : out.events()) {
            if (e instanceof CarcassLeft left && left.handle() == handle) {
                return left.node();
            }
        }
        return 0;
    }

    /** The leaf output types {@link #apply} handles; L2 checks they are all of them. */
    public static List<Class<? extends OutputEvent>> handledTypes() {
        return List.of(
                CommandResult.class,
                UnitCreated.class,
                UnitStateChanged.class,
                UnitStruck.class,
                ShotFired.class,
                ShotLanded.class,
                UnitHurt.class,
                UnitDied.class,
                BuildingDestroyed.class,
                BuildingHurt.class,
                BlockCracked.class,
                FlameShown.class,
                BellRung.class,
                BlockFell.class,
                CarcassLeft.class,
                CarcassGone.class,
                FactionDefeated.class,
                MatchEnded.class,
                CountdownStarted.class,
                CountdownCancelled.class,
                UnderAttack.class,
                WaveAnnounced.class,
                TechResearched.class,
                UnitGear.class,
                UnitRanked.class,
                UnitDeployChanged.class,
                WorldEffect.class,
                Notice.class,
                PageEvicted.class,
                PageWanted.class);
    }
}
