package dev.strategos.core.sim.ai.attack;

import dev.strategos.core.protocol.AnnounceWave;
import dev.strategos.core.protocol.Attack;
import dev.strategos.core.protocol.AttackMove;
import dev.strategos.core.protocol.Command;
import dev.strategos.core.protocol.Move;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.shared.DetMath;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.sim.UnitState;
import dev.strategos.core.sim.UnitView;
import dev.strategos.core.sim.ai.AiBudget;
import dev.strategos.core.sim.ai.AiMemory;
import dev.strategos.core.sim.ai.AiModule;
import dev.strategos.core.sim.ai.AiView;
import dev.strategos.core.sim.ai.AllyAssist;
import dev.strategos.core.sim.ai.Base;
import dev.strategos.core.sim.ai.CampSite;
import dev.strategos.core.sim.ai.CommandSink;
import dev.strategos.core.sim.ai.Depth;
import dev.strategos.core.sim.ai.March;
import dev.strategos.core.sim.ai.MopUp;
import dev.strategos.core.sim.ai.ScoutKnowledge;
import dev.strategos.core.sim.ai.Seize;
import dev.strategos.core.sim.ai.Slots;
import dev.strategos.core.sim.ai.StrategyScript;
import dev.strategos.core.sim.ai.Tactics;
import dev.strategos.core.sim.ai.board.AiState;
import dev.strategos.core.sim.ai.board.Blackboard;
import dev.strategos.core.sim.ai.board.CounterOffer;
import dev.strategos.core.sim.ai.board.PlanRecord;
import dev.strategos.core.sim.build.BuildingView;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * Attacks in announced waves (AI-17, AI-18, 04 §14's MilitaryManager; M11 AI-12's attack plans): when a wave is due by
 * the schedule and enough spearmen stand, they muster {@code muster} blocks from the civic centre toward the enemy's
 * (or the enemy start when none is visible), and the wave is announced to the other players; once its warning has run,
 * every spearman goes to burn the enemy's civic centre, or attack-moves to the enemy start under fog until a building
 * is seen. Waves repeat on the schedule until the match is won.
 *
 * <p>The wave is the {@link PlanType#ATTACK} plan, and its decisions are those of the wave cycle before there were
 * plans (a journal of seeded matches pins the commands, {@code AttackJournalDiffTest}). Its working state stays in the
 * player's memory (the slots {@code Tactics}, the scout and the player's projections read); after each think it is
 * published as the plan's saved record in the planner's table, which also holds what the memory never did: the staging
 * point, the target, the units and the strength the wave left with. A plan goes through:
 *
 * <ul>
 *   <li>{@link PlanState#FORMING}: not visited, the wave not yet due has no plan (there is nothing to save);
 *   <li>{@link PlanState#STAGING}: not visited, the units walk to the camp while the warning runs, so staging and
 *       announcing are one phase;
 *   <li>{@link PlanState#ANNOUNCED}: the muster order and the announcement went out ({@code MUSTER} set), until the
 *       warning has run and the wave leaves;
 *   <li>{@link PlanState#MARCHING}: the wave is out ({@code FIGHT} 1: marching and fighting are one state of
 *       {@code Tactics.fight}), or, with no battle tactics, pushing on the enemy start between waves;
 *   <li>{@link PlanState#ENGAGED}: not visited, see marching;
 *   <li>{@link PlanState#RETREATING}: {@code FIGHT} 2, the wave is falling back;
 *   <li>{@link PlanState#DONE}: the wave is gone home or lost ({@code FIGHT} back to 0): the record is removed.
 * </ul>
 */
public final class AttackManager implements AiModule {
    private static final long MAX_ALLIED_DELAY = 1_200;

    private final StrategyScript script;
    private final AiMemory memory;
    private final Blackboard board;
    private final Sorties sorties;

    /** What this think decided for the plan's record: set where the wave musters and leaves, read when it is published. */
    private @Nullable List<Integer> staged;

    private int stageX;
    private int stageZ;
    private @Nullable List<Integer> launched;
    private int targetX;
    private int targetZ;
    private long strength;
    private PlanType startsAs = PlanType.ATTACK;
    private @Nullable Vec2d aim; // this think's: where a rush goes, null when not known or not a rush

    public AttackManager(StrategyScript script, AiMemory memory, Blackboard board) {
        this.script = script;
        this.memory = memory;
        this.board = board;
        this.sorties = new Sorties(script, memory, board);
    }

    @Override
    public void think(AiView view, AiBudget budget, CommandSink sink) {
        staged = null;
        launched = null;
        aim = null;
        Base base = Base.of(view);
        if (base != null && !budget.exhausted()) {
            counterAttack(view, budget, sink, base);
            run(view, budget, sink, base);
            sorties.think(view, budget, sink, base);
        }
        publish(view.tick());
    }

    private void run(AiView view, AiBudget budget, CommandSink sink, Base home) {
        Base base = home;
        int scout = board.scoutHandle();
        if (view.hasAlliedFaction()
                && memory.get(Slots.MUSTER) == 0
                && memory.get(Slots.FIGHT) == 0
                && !board.defending()
                && AllyAssist.assistAlly(view, budget, sink, base, scout)) {
            return;
        }
        if (budget.exhausted()
                || (base.enemy() == null
                        && view.rememberedDestination(base.x(), base.z()) == null
                        && Base.enemyStart(view, base.x(), base.z()) == null)) {
            return; // no visible enemy, remembered building or start to march on
        }
        StrategyScript.Attack a = script.attack();
        int lead = Math.max(a.announce(), script.plans().warn()); // a level's promise of warning (AI-04)
        long tick = view.tick();
        StrategyScript.Plans.AllIn allIn = script.plans().allIn();
        if (script.battle().finish() || allIn.ahead() > 0) {
            watch(view, memory, tick);
        }
        StrategyScript.Battle battle = script.battle();
        PlanType type = waveType();
        Set<Integer> sortied = Sorties.held(board.state().plans());
        Set<Integer> defending = board.defenders(); // the defence armies' units are theirs while the threat stands
        List<Integer> army = new ArrayList<>();
        List<UnitView> soldiers = new ArrayList<>();
        Depth.Veterans veterans = script.depth().veterans();
        for (UnitView u : view.units()) {
            // those inside cannot muster; with battle tactics on, the horsemen march too (AI-03); a veteran healing
            // stays out (AI-09); the active start scout finishes scouting before joining a wave (AI-07)
            if (u.handle() != scout
                    && !sortied.contains(u.handle())
                    && !defending.contains(u.handle())
                    && u.state() != UnitState.GARRISONED
                    && (battle.enabled() ? view.role(u) != AiView.ROLE_NONE : view.is(u.template(), "Infantry"))
                    && !(veterans.on() && board.resting(u, veterans))) {
                army.add(u.handle());
                soldiers.add(u);
            }
        }
        boolean rushTurnsAllIn =
                type == PlanType.RUSH && memory.get(Slots.MUSTER) == 0 && allInDue(view, soldiers, army.size(), tick);
        if (rushTurnsAllIn) {
            type = PlanType.ALL_IN; // the stronger plan goes first: it is aimed and guarded as an all-in from this
            // think
        }
        if (type == PlanType.RUSH) { // the rush goes at the enemy's economy: the wave's base is aimed there
            base = aimedAtEconomy(view, home);
        }
        if (battle.finish() && base.fallen() && memory.get(Slots.FELL) == 0) {
            memory.set(Slots.FELL, tick + 1); // QA-12: the enemy's centre is down: the mop-up
        }
        if (battle.finish() && memory.get(Slots.FELL) != 0 && MopUp.run(view, budget, sink, base, soldiers)) {
            return;
        }
        if (battle.rams() > 0
                && memory.get(Slots.FELL) == 0
                && memory.get(Slots.WAVE) > 0
                && away(base, soldiers, Tactics.home(a))) {
            rams(view, budget, sink, base);
        }
        int keep = type == PlanType.ALL_IN ? allIn.guard() : battle.spears(); // an all-in leaves its home guard
        if (battle.spears() > 0 && reserve(view, budget, sink, memory, base, battle, keep, army, soldiers)) {
            return; // the way is clear: the spearmen are at its centre
        }
        if (type == PlanType.ALL_IN && battle.spears() == 0) {
            guard(army, soldiers, allIn.guard(), base, Tactics.home(a));
        }
        if (memory.get(Slots.FIGHT) != 0
                && Tactics.fight(view, budget, sink, memory, base, script, soldiers, retreatFor(type))) {
            return; // a wave is out: its fight is this think's work
        }
        int[] handles = army.stream().mapToInt(Integer::intValue).toArray();
        long mustered = memory.get(Slots.MUSTER);
        if (mustered == 0) {
            long wave = memory.get(Slots.WAVE);
            long due = board.nominalMuster(a, wave);
            boolean waveDue;
            startsAs = type == PlanType.RUSH ? PlanType.RUSH : PlanType.ATTACK;
            if (rushTurnsAllIn
                    || allInDue(view, soldiers, army.size(), tick)) { // the stronger plan goes first, schedule or not
                waveDue = true;
                startsAs = PlanType.ALL_IN;
                if (battle.spears() == 0 && !rushTurnsAllIn) { // a rush turned all-in left its guard above
                    guard(army, soldiers, allIn.guard(), base, Tactics.home(a));
                    handles = army.stream().mapToInt(Integer::intValue).toArray();
                }
            } else {
                waveDue = tick >= due && army.size() >= a.min() && strongEnough(view, battle, soldiers);
                waveDue |= battle.finish()
                        && (tick >= due || script.active().plan("attack").time() <= 1) // AI-14: a cautious one waits
                        && outnumbers(memory, army.size(), tick)
                        && strongEnough(view, battle, soldiers);
            }
            // AI-18: between waves, keep marching on the enemy start, or burn the centre once seen
            if (!waveDue
                    && memory.get(Slots.WAVE) > 0
                    && handles.length > 0
                    && away(base, soldiers, Tactics.home(a))
                    && pushFogMarch(view, budget, sink, memory, base, battle, soldiers)) {
                return;
            }
            if (!waveDue) {
                return;
            }
            if (board.defending()) {
                return; // the base is under attack: its soldiers stay to defend it (AI-04)
            }
            if (startsAs == PlanType.ATTACK && tick >= due && view.hasAlliedFaction()) {
                long allyMuster = view.latestAlliedLaunch(wave) - 20L * a.announce();
                long dueWithAllies = Math.min(due + MAX_ALLIED_DELAY, allyMuster);
                if (tick < dueWithAllies) return;
            }
            int[] camp =
                    CampSite.find(view, budget, base, a.muster(), script.camp().minDistance());
            int mx = camp[0];
            int mz = camp[1];
            budget.spend(20);
            sink.send(Move.replace(UnitSet.of(handles), new Vec2d(mx + 0.5, mz + 0.5)));
            if (battle.finish()) { // QA-12: the rams muster with the wave and leave with it
                List<Integer> ramHandles = new ArrayList<>();
                for (UnitView u : view.units()) {
                    if (view.is(u.template(), "Ram") && u.state() != UnitState.GARRISONED) {
                        ramHandles.add(u.handle());
                    }
                }
                if (!ramHandles.isEmpty()) {
                    sink.send(Move.replace(
                            UnitSet.of(ramHandles.stream()
                                    .mapToInt(Integer::intValue)
                                    .toArray()),
                            new Vec2d(mx + 0.5, mz + 0.5)));
                }
            }
            sink.send(new AnnounceWave(mx, mz, 20 * lead));
            memory.set(Slots.MUSTER, tick + 1);
            staged = AttackPlan.members(handles);
            stageX = mx;
            stageZ = mz;
            return;
        }
        if (tick - (mustered - 1) >= 20L * lead && handles.length > 0) {
            budget.spend(10);
            if (base.enemy() == null) {
                // AI-18: no enemy building in sight — attack-move short of the enemy start (not onto its footprint); a
                // long way goes as one formation (AI-09)
                sink.send(March.order(script, soldiers, handles, Tactics.front(base)));
            } else if (battle.fights()) { // AI-03: attack-move, so every kind engages the units on the way
                sink.send(March.order(script, soldiers, handles, Tactics.front(base)));
            } else {
                sink.send(strike(view, memory, handles, java.util.Objects.requireNonNull(base.enemy())));
            }
            launched = AttackPlan.members(handles);
            targetX =
                    (int) Math.floor(base.enemy() == null ? Tactics.front(base).x() : base.enemyX());
            targetZ =
                    (int) Math.floor(base.enemy() == null ? Tactics.front(base).z() : base.enemyZ());
            strength = AttackPlan.strengthOf(view, soldiers);
            memory.set(Slots.WAVE, memory.get(Slots.WAVE) + 1);
            if (battle.finish() && battle.rams() > 0) {
                rams(view, budget, sink, base);
            }
            memory.set(Slots.MUSTER, 0);
            memory.set(Slots.LAST_ATTACK, tick + 1);
            if (battle.fights()) {
                memory.set(Slots.FIGHT, 1);
                memory.set(Slots.FOCUS, 0);
            }
        }
    }

    /**
     * AI-13: a defence army that beat its threat off is offered for a counter-attack: when no raid is out and the
     * planner holds fewer than two plans, it becomes the raid, staged and telegraphed like any (the level's warning
     * holds); else the offer lapses and the units are free.
     */
    private void counterAttack(AiView view, AiBudget budget, CommandSink sink, Base base) {
        CounterOffer offer = board.counterOffer();
        if (offer == null
                || Sorties.out(board.state().plans()) != null
                || board.state().plans().size() >= AttackPlan.MOST_AT_ONCE) {
            return;
        }
        Set<Integer> members = new java.util.TreeSet<>(offer.members());
        List<UnitView> group = new ArrayList<>();
        for (UnitView u : view.units()) {
            if (members.contains(u.handle()) && u.state() != UnitState.GARRISONED) {
                group.add(u);
            }
        }
        if (!group.isEmpty()) {
            sorties.counter(view, budget, sink, base, group, new Vec2d(offer.targetX() + 0.5, offer.targetZ() + 0.5));
        }
    }

    /**
     * Where the wave stands, from the memory's slots: null once it is over, and with it the plan. {@code pushing}: a
     * wave with no battle tactics that has left keeps pushing on the enemy start until the next one musters.
     */
    static @Nullable PlanState stateOf(long muster, long fight, boolean pushing) {
        if (muster != 0) {
            return PlanState.ANNOUNCED;
        }
        if (fight == 2) {
            return PlanState.RETREATING;
        }
        return fight == 1 || pushing ? PlanState.MARCHING : null;
    }

    private @Nullable PlanState stateNow(@Nullable AttackPlan was) {
        boolean pushing = !script.battle().fights()
                && was != null
                && (was.state() == PlanState.ANNOUNCED || was.state() == PlanState.MARCHING)
                && memory.get(Slots.WAVE) > 0;
        return stateOf(memory.get(Slots.MUSTER), memory.get(Slots.FIGHT), pushing);
    }

    /**
     * The type of the wave that is out: its saved record's. With none, the wave about to muster is a rush when it is the
     * first of an opening that trains soldiers early and the rush is played, else the attack plan.
     */
    private PlanType waveType() {
        PlanRecord saved = savedWave(board.state());
        PlanType type = saved == null ? null : PlanType.of(saved.type());
        if (type != null) {
            return type;
        }
        return script.plans().rush().on() && script.early() > 0 && memory.get(Slots.WAVE) == 0
                ? PlanType.RUSH
                : PlanType.ATTACK;
    }

    /**
     * The base the rush aims at: the enemy's economy, the spot of the plan's record once it has left (kept, so the aim
     * does not drift as the front is short of it), else the nearest economy building known (never the centre first); the
     * base itself when none is known.
     */
    private Base aimedAtEconomy(AiView view, Base home) {
        PlanRecord saved = savedWave(board.state());
        if (saved != null && saved.launchStrength() > 0) {
            aim = new Vec2d(saved.targetX() + 0.5, saved.targetZ() + 0.5);
        } else {
            aim = Sorties.economy(view, home, false);
        }
        Vec2d at = aim;
        return at == null ? home : home.aimedAt(at.x(), at.z());
    }

    private static @Nullable PlanRecord savedWave(AiState state) {
        for (PlanRecord r : state.plans()) {
            if (r.type() == PlanType.ATTACK.code()
                    || r.type() == PlanType.ALL_IN.code()
                    || r.type() == PlanType.RUSH.code()) {
                return r;
            }
        }
        return null;
    }

    /** The strength ratio below which a wave of {@code type} falls back: its type's threshold, in the script. */
    private double retreatFor(PlanType type) {
        return switch (type) {
            case ALL_IN -> script.plans().allIn().retreat();
            case RUSH -> script.plans().rush().retreat();
            default -> script.battle().retreat();
        };
    }

    /**
     * Holds {@code guard} soldiers out of {@code army} and {@code soldiers}: an all-in's home guard, the lowest handles
     * among those at home (within {@code home} of the base), so the guard is the same ones while the others are away.
     */
    private static void guard(List<Integer> army, List<UnitView> soldiers, int guard, Base base, double home) {
        List<Integer> here = new ArrayList<>();
        for (UnitView u : soldiers) {
            if (DetMath.length(u.x() - base.x(), u.z() - base.z()) <= home) {
                here.add(u.handle());
            }
        }
        here.sort(Integer::compare);
        for (Integer h : here.subList(0, Math.min(guard, here.size()))) {
            army.remove(Integer.valueOf(h));
            soldiers.removeIf(u -> u.handle() == h);
        }
    }

    /**
     * Whether an all-in leaves now (AI-12): the army, without its guard, is at least {@code allIn.min} and either clearly
     * ahead or stalled. <b>Ahead</b> is fog-fair: the enemy's army has been in sight within the last {@value
     * #SEEN_FOR} ticks, the army outnumbers the most enemy soldiers seen at once by {@code ahead}, and its strength (worth
     * times health) is {@code ahead} times that of the enemy soldiers in sight now plus the civic centre's defence.
     * <b>Stalled</b> is the population at its cap with no wave out and none left for {@code stall} seconds.
     */
    private boolean allInDue(AiView view, List<UnitView> soldiers, int armySize, long tick) {
        StrategyScript.Plans.AllIn g = script.plans().allIn();
        if (g.ahead() <= 0 || board.defending()) {
            return false;
        }
        int going = armySize - (script.battle().spears() == 0 ? Math.min(g.guard(), armySize) : 0);
        if (going < g.min()) {
            return false;
        }
        long lastLeft = memory.get(Slots.LAST_ATTACK) == 0 ? 0 : memory.get(Slots.LAST_ATTACK) - 1;
        if (view.populationUsed() >= view.populationCap() && tick - lastLeft >= 20L * g.stall()) {
            return true;
        }
        long seen = memory.get(Slots.SEEN);
        long at = memory.get(Slots.SEEN_AT) - 1;
        if (seen <= 0 || at < 0 || tick - at > SEEN_FOR || going < g.ahead() * seen) {
            return false;
        }
        double theirs = script.battle().defence();
        for (ScoutKnowledge.Target e : view.enemyUnits()) {
            if (view.role(e) != AiView.ROLE_NONE) {
                theirs += view.worth(e) * view.health(e);
            }
        }
        return AttackPlan.strengthOf(view, soldiers) / 1_000.0 >= g.ahead() * theirs;
    }

    /** Saves the wave as its plan's record (or removes it when it is over), writing only what changed. */
    private void publish(long tick) {
        AiState state = board.state();
        PlanRecord saved = savedWave(state);
        AttackPlan was = saved == null ? null : AttackPlan.of(saved);
        PlanState now = stateNow(was);
        if (now == null) {
            if (saved != null) {
                state.removePlan(saved.id());
            }
            return;
        }
        AttackPlan plan = was != null && staged == null
                ? released(was)
                : new AttackPlan(
                        startsAs, now, 0, 0, 0, 0, tick, 0, List.of(), AttackPlan.permille(retreatFor(startsAs)));
        List<Integer> unitsStaged = staged;
        if (unitsStaged != null) { // a new wave musters: a fresh plan
            plan = plan.staged(stageX, stageZ, unitsStaged);
            if (saved != null && saved.id() != plan.type().id()) {
                state.removePlan(saved.id()); // the last wave's record, of the other type
            }
        }
        List<Integer> unitsOut = launched;
        if (unitsOut != null) {
            Vec2d spot = aim;
            plan = plan.type() == PlanType.RUSH && spot != null
                    ? plan.launched((int) Math.floor(spot.x()), (int) Math.floor(spot.z()), strength, unitsOut)
                    : plan.launched(targetX, targetZ, strength, unitsOut);
        }
        plan = plan.in(now, tick);
        PlanRecord next = plan.record();
        if (!next.equals(saved)) {
            if (saved == null && state.plans().size() >= AttackPlan.MOST_AT_ONCE) {
                return; // the planner holds two plans at once
            }
            state.putPlan(next);
        }
    }

    /** {@code plan} without the units a defence army holds. */
    private AttackPlan released(AttackPlan plan) {
        Set<Integer> defending = board.defenders();
        if (defending.isEmpty() || plan.members().stream().noneMatch(defending::contains)) {
            return plan;
        }
        List<Integer> rest = new ArrayList<>(plan.members());
        rest.removeIf(defending::contains);
        return plan.holding(rest);
    }

    /**
     * Under fog (AI-18): while a wave is out with no battle tactics, keep attack-moving toward the enemy start, and
     * once a civic centre is visible send every soldier to burn it.
     */
    private static boolean pushFogMarch(
            AiView view,
            AiBudget budget,
            CommandSink sink,
            AiMemory memory,
            Base base,
            StrategyScript.Battle battle,
            List<UnitView> soldiers) {
        if (battle.fights()) {
            return false;
        }
        // only soldiers not already on it: an order sent again resets a unit's stuck count, so a unit held up in a
        // crowd round the centre would never climb the ladder to its end (a think's re-order every 20 ticks)
        Vec2d front = Tactics.front(base);
        List<Integer> idle = new ArrayList<>();
        for (UnitView u : soldiers) {
            boolean onIt = base.enemy() == null
                    ? u.target() != null
                            && DetMath.length(
                                            u.target().x() - front.x(),
                                            u.target().z() - front.z())
                                    < 4
                    : view.attackTarget(u) == base.enemy().handle()
                            || view.burning(u, base.enemy().handle())
                            || view.capturing(u, base.enemy().handle());
            if (!onIt) {
                idle.add(u.handle());
            }
        }
        if (idle.isEmpty()) {
            return true; // all on their way: nothing to say, and the think is done
        }
        int[] handles = idle.stream().mapToInt(Integer::intValue).toArray();
        budget.spend(10);
        if (base.enemy() == null) {
            sink.send(AttackMove.replace(UnitSet.of(handles), front));
        } else {
            sink.send(strike(view, memory, handles, base.enemy()));
        }
        return true;
    }

    /**
     * QA-12: once a wave is out, the rams strike the enemy's nearest building (a ram attacks buildings only, and an
     * attack-move would not pick one), or attack-move to its front while none is in sight.
     */
    private static void rams(AiView view, AiBudget budget, CommandSink sink, Base base) {
        List<Integer> going = new ArrayList<>();
        BuildingView target = base.enemy();
        Vec2d front = Tactics.front(base);
        for (UnitView u : view.units()) {
            if (!view.is(u.template(), "Ram") || u.state() == UnitState.GARRISONED) {
                continue;
            }
            boolean busy = target != null
                    ? view.attackTarget(u) == target.handle() || view.burning(u, target.handle())
                    : u.state() != UnitState.IDLE
                            || DetMath.length(u.x() - front.x(), u.z() - front.z()) <= 2 * Tactics.ARROWS;
            if (!busy) {
                going.add(u.handle());
            }
        }
        if (going.isEmpty() || budget.exhausted()) {
            return;
        }
        budget.spend(10);
        int[] handles = going.stream().mapToInt(Integer::intValue).toArray();
        sink.send(
                target != null
                        ? Attack.replace(UnitSet.of(handles), target.handle())
                        : AttackMove.replace(UnitSet.of(handles), front));
    }

    /**
     * AI-08: the order that sends {@code handles} at the enemy building {@code b}: a capture when they take it by half
     * faster than it regenerates and the wave has not been at it for {@value Seize#GIVE_UP} ticks, else a burn. Keeps
     * the building and the tick the capture began.
     */
    private static Command strike(AiView view, AiMemory memory, int[] handles, BuildingView b) {
        long tick = view.tick();
        boolean capture = Seize.beats(view, handles, b);
        if (capture) {
            if (memory.get(Slots.CAPTURE) != b.handle() + 1L) {
                memory.set(Slots.CAPTURE, b.handle() + 1L);
                memory.set(Slots.CAPTURE_SINCE, tick + 1);
            } else if (tick - (memory.get(Slots.CAPTURE_SINCE) - 1) > Seize.GIVE_UP) {
                capture = false; // it holds: burn it
            }
        }
        return Seize.order(handles, b, capture);
    }

    /** How long the most enemy soldiers seen at once stay what the army knows of the enemy's: three minutes. */
    static final long SEEN_FOR = 3_600;

    /** The smallest army that goes on its numbers alone. */
    static final int DECISIVE = 8;

    /**
     * QA-12: the army clearly outnumbers what it has seen of the enemy's (at least {@value #DECISIVE} soldiers and twice
     * the most enemy soldiers seen at once in the last {@value #SEEN_FOR} ticks): it goes, without waiting for the
     * script's size or hour. Under fog the enemy's army is known by sight only, so nothing is seen before a first contact.
     */
    private static boolean outnumbers(AiMemory memory, int army, long tick) {
        long seen = memory.get(Slots.SEEN);
        long at = memory.get(Slots.SEEN_AT) - 1;
        return seen > 0 && at >= 0 && tick - at <= SEEN_FOR && army >= DECISIVE && army >= 2 * seen;
    }

    /** Keeps the most enemy soldiers seen at once (see {@link #outnumbers}). */
    private static void watch(AiView view, AiMemory memory, long tick) {
        long count = 0;
        for (ScoutKnowledge.Target e : view.enemyUnits()) {
            if (view.role(e) != AiView.ROLE_NONE) {
                count++;
            }
        }
        long at = memory.get(Slots.SEEN_AT) - 1;
        if (count > 0 && (count >= memory.get(Slots.SEEN) || at < 0 || tick - at > SEEN_FOR)) {
            memory.set(Slots.SEEN, count);
            memory.set(Slots.SEEN_AT, tick + 1);
        }
    }

    /** Whether any soldier stands farther than {@code home} from the civic centre. */
    private static boolean away(Base base, List<UnitView> soldiers, double home) {
        for (UnitView u : soldiers) {
            if (DetMath.length(u.x() - base.x(), u.z() - base.z()) > home) {
                return true;
            }
        }
        return false;
    }

    /**
     * The reserve of spearmen (AI-03's {@code spears}): the {@code spears} oldest stay home out of {@code army} and
     * {@code soldiers}, so no wave takes them. Once the way is clear (the wave's last fight think saw it at the enemy centre with no enemy soldier
     * near it, or the enemy fields no army that is not garrisoned), every spearman
     * without a target is sent at the enemy's civic centre, the reserve with them; true when it was, and the think is
     * done.
     */
    private static boolean reserve(
            AiView view,
            AiBudget budget,
            CommandSink sink,
            AiMemory memory,
            Base base,
            StrategyScript.Battle battle,
            int keep,
            List<Integer> army,
            List<UnitView> soldiers) {
        boolean retreating = memory.get(Slots.FIGHT) == 2 && battle.finish(); // QA-12: no spearman goes out meanwhile
        boolean clear = memory.get(Slots.CLEAR) != 0 && !retreating;
        if (!clear && !retreating) { // or the enemy fields no army at all
            clear = true;
            for (ScoutKnowledge.Target e : view.enemyUnits()) {
                if (view.role(e) != AiView.ROLE_NONE) {
                    clear = false;
                    break;
                }
            }
        }
        List<UnitView> spears = new ArrayList<>();
        for (UnitView u : soldiers) {
            if (view.role(u) == AiView.ROLE_SPEAR) {
                spears.add(u);
            }
        }
        if (clear) {
            List<Integer> going = new ArrayList<>();
            Vec2d front = Tactics.front(base);
            for (UnitView u : spears) {
                // none in sight to attack: those already at the front are not sent there again (QA-12: this order,
                // sent every think, kept the wave's sweep of the enemy's ground from ever being thought)
                if (view.attackTarget(u) == 0
                        && ((base.enemy() != null
                                        && !view.capturing(u, base.enemy().handle()))
                                || DetMath.length(u.x() - front.x(), u.z() - front.z()) > 2 * Tactics.ARROWS)) {
                    going.add(u.handle());
                }
            }
            if (going.isEmpty()) {
                return false;
            }
            budget.spend(10);
            if (base.enemy() == null) {
                sink.send(AttackMove.replace(
                        UnitSet.of(going.stream().mapToInt(Integer::intValue).toArray()), Tactics.front(base)));
            } else {
                sink.send(strike(
                        view, memory, going.stream().mapToInt(Integer::intValue).toArray(), base.enemy()));
            }
            return true;
        }
        spears.sort(java.util.Comparator.comparingInt(UnitView::handle));
        List<Integer> home = new ArrayList<>();
        Vec2d centre = new Vec2d(base.x(), base.z());
        for (UnitView u : spears.subList(0, Math.min(keep, spears.size()))) {
            army.remove(Integer.valueOf(u.handle()));
            soldiers.remove(u);
            Vec2d t = u.target();
            if (t == null
                    ? DetMath.length(u.x() - centre.x(), u.z() - centre.z()) > Tactics.HOME_RESERVE
                    : DetMath.length(t.x() - centre.x(), t.z() - centre.z()) > Tactics.HOME_RESERVE) {
                home.add(u.handle());
            }
        }
        if (!home.isEmpty()) {
            budget.spend(10);
            sink.send(Move.replace(
                    UnitSet.of(home.stream().mapToInt(Integer::intValue).toArray()), centre));
        }
        return false;
    }

    /**
     * AI-03's launch gate: the wave leaves when its strength is at least {@code launch} times the enemy army's and its
     * civic centre's defence together; a script without the knob always passes.
     */
    private static boolean strongEnough(AiView view, StrategyScript.Battle battle, List<UnitView> own) {
        if (battle.launch() <= 0) {
            return true;
        }
        double mine = 0;
        for (UnitView u : own) {
            mine += view.worth(u) * view.health(u);
        }
        double theirs = battle.defence();
        for (ScoutKnowledge.Target e : view.enemyUnits()) {
            if (view.role(e) != AiView.ROLE_NONE) {
                theirs += view.worth(e) * view.health(e);
            }
        }
        return mine >= battle.launch() * theirs;
    }
}
