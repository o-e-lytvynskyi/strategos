package dev.strategos.core.sim;

import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.diag.MatchLog;
import dev.strategos.core.diag.PhaseTimers;
import dev.strategos.core.port.MetricsSink;
import dev.strategos.core.protocol.CommandKinds;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.TerritoryGrid;
import dev.strategos.core.sim.ability.AbilitySystem;
import dev.strategos.core.sim.aura.AuraSystem;
import dev.strategos.core.sim.capture.CaptureSystem;
import dev.strategos.core.sim.civ.RuleCatalogue;
import dev.strategos.core.sim.combat.CombatSystem;
import dev.strategos.core.sim.combat.ShotSystem;
import dev.strategos.core.sim.combat.TownArrows;
import dev.strategos.core.sim.command.CommandRules;
import dev.strategos.core.sim.command.CommandSystem;
import dev.strategos.core.sim.formation.FormationSystem;
import dev.strategos.core.sim.garrison.GarrisonSystem;
import dev.strategos.core.sim.journal.Journal;
import dev.strategos.core.sim.journal.JournalWriter;
import dev.strategos.core.sim.move.AbstractTravelSystem;
import dev.strategos.core.sim.move.MotionSystem;
import dev.strategos.core.sim.nav.PathService;
import dev.strategos.core.sim.replicate.BuildingMemory;
import dev.strategos.core.sim.scenario.ScenarioSystem;
import dev.strategos.core.sim.territory.Decay;
import dev.strategos.core.sim.territory.TerritorySystem;
import dev.strategos.core.sim.trade.MarketSystem;
import dev.strategos.core.sim.unitai.UnitAiSystem;
import dev.strategos.core.sim.vision.VisionSystem;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** The match kernel: the systems registered in phase order and the nine-phase step. */
final class MatchCoreImpl implements MatchCore {
    /** The timers' window: 30 seconds of ticks. */
    private static final int TIMER_WINDOW = 600;

    private final MatchState state;
    private final Scheduler scheduler = new Scheduler();
    private final PhaseTimers timers;
    private final MetricsSink metrics;
    private final FinalSystem finalSystem;
    private final QueriesImpl queries;
    private final JournalWriter journal;
    private final PathService paths;
    private final Phase[] phases = Phase.values();

    private MatchCoreImpl(
            MatchState state,
            CorePorts ports,
            SliceSource slices,
            int checkpointEvery,
            int maxJournalTicks,
            List<Long> savedVision,
            FogSnapshot savedFog,
            List<Long> savedTerritory) {
        CommandRules rules = CommandRules.m0();
        rules.verifyCovers(CommandKinds.DEFAULT);
        this.state = state;
        VisionSystem vision = new VisionSystem(state.config());
        state.setVisionSystem(vision);
        if (!savedVision.isEmpty() || !savedFog.received().isEmpty()) {
            vision.restore(savedVision);
            vision.restoreReceived(savedFog.received());
            vision.rebuild(state);
        }
        state.buildingMemories().restore(savedFog.memories(), state.tick());
        TerritorySystem territory = new TerritorySystem(
                state.config().bounds().sizeX(),
                state.config().bounds().sizeZ(),
                state.config().factions(),
                ports.jobs());
        state.play().setTerritorySystem(territory);
        territory.restore(savedTerritory);
        this.timers = new PhaseTimers(Phase.names(), ports.clock(), TIMER_WINDOW);
        this.metrics = ports.metrics();
        this.journal = new JournalWriter(
                Snapshots.take(state), slices, checkpointEvery, maxJournalTicks, state.legacyReplay());
        this.paths = new PathService(state, ports.jobs(), ports.clock());
        state.scratch().economyTimes().clock(ports.clock());
        state.scratch().combatTimes().clock(ports.clock());
        state.scratch().systemTimes().clock(ports.clock());
        state.scratch().aiTimers().clock(ports.clock());
        CommandSystem commands = new CommandSystem(state, rules);
        scheduler.register(new IngestSystem(commands, journal));
        scheduler.register(paths.delivery());
        scheduler.register(commands);
        this.queries = new QueriesImpl(state, paths);
        scheduler.register(new AiSystem(queries)); // computer players, after the commands
        scheduler.register(new AbilitySystem()); // UNIT-10: the tick boundary of cooldowns and buffs, and autocast
        scheduler.register(new AuraSystem()); // CMB-14: periodic aura covers and personal modifier diffs
        scheduler.register(new FormationSystem()); // ORD-06: the formations walk before their members' machines think
        scheduler.register(
                new AbstractTravelSystem(state)); // CORE-09: before the machines think and the paths are asked
        scheduler.register(new UnitAiSystem(state));
        scheduler.register(new TownArrows()); // a centre's volley is an intent like a unit's, after the units'
        scheduler.register(paths.requests());
        scheduler.register(new MotionSystem(state));
        scheduler.register(state.spatial()); // the grid's rebuild ends MOVEMENT
        scheduler.register(new ShotSystem(state));
        scheduler.register(new CombatSystem());
        scheduler.register(new CaptureSystem()); // CMB-10: after the blows, so this tick's damage speeds capture
        scheduler.register(new EconomySystem());
        scheduler.register(new MarketSystem()); // ECO-13: barter prices heal, after the economy's step
        scheduler.register(new GarrisonSystem()); // BLD-10: heals and ejects, after the tick's blows
        scheduler.register(vision); // FOW-01: the grids and the visibility, before the terrain's edits
        scheduler.register(territory); // TERR-01: after vision, as 04 §10.6 orders the WORLD phase
        scheduler.register(new Decay()); // TERR-04: after the land it judges, and before the tick ends
        scheduler.register(new TerrainSystem());
        scheduler.register(state.buildingMemories());
        scheduler.register(new GearSystem());
        scheduler.register(new AlertSystem());
        this.finalSystem = new FinalSystem(metrics, timers, journal, ports.journal());
        scheduler.register(new ScenarioSystem(rules));
        scheduler.register(finalSystem);
    }

    static MatchCoreImpl create(
            MatchConfig config, TemplateSet templates, CorePorts ports, int checkpointEvery, int maxJournalTicks) {
        return create(config, templates, RuleCatalogue.DEFAULT, ports, checkpointEvery, maxJournalTicks);
    }

    static MatchCoreImpl create(
            MatchConfig config,
            TemplateSet templates,
            RuleCatalogue catalogue,
            CorePorts ports,
            int checkpointEvery,
            int maxJournalTicks) {
        MatchState state =
                new MatchState(config, templates, catalogue, new EntityStore(), MatchLog.forSim(config.id()));
        return new MatchCoreImpl(
                state,
                ports,
                SliceSource.NONE,
                checkpointEvery,
                maxJournalTicks,
                List.of(),
                FogSnapshot.EMPTY,
                List.of());
    }

    static MatchCoreImpl restore(
            MatchSnapshot snapshot,
            TemplateSet templates,
            RuleCatalogue catalogue,
            CorePorts ports,
            SliceSource slices,
            SummarySource summaries,
            boolean legacyReplay,
            int checkpointEvery,
            int maxJournalTicks) {
        MatchState state = Snapshots.restore(
                snapshot,
                templates,
                catalogue,
                MatchLog.forSim(snapshot.config().id()),
                slices,
                summaries,
                legacyReplay);
        return new MatchCoreImpl(
                state,
                ports,
                slices,
                checkpointEvery,
                maxJournalTicks,
                snapshot.play().vision(),
                snapshot.play().fog(),
                snapshot.play().territory());
    }

    @Override
    public TickOutputs step(TickInputs in) {
        if (in.tick() != state.tick() + 1) {
            throw new IllegalArgumentException("inputs for tick " + in.tick() + " after tick " + state.tick()
                    + "; the next is " + (state.tick() + 1));
        }
        state.beginTick(in);
        // The unit grid is rebuilt where MOVEMENT ends; a unit set down, born, garrisoned or killed after that leaves
        // the
        // grid behind until then, while a match restored from this tick's snapshot builds it from the poses. Rebuilt
        // here as well, every tick starts from the grid a restore builds, so a journal started mid-match replays.
        state.spatial().rebuild(state);
        timers.beginTick();
        for (int i = 0; i < phases.length; i++) {
            if (i == 0) {
                timers.beginPhase(0);
            } else {
                timers.nextPhase(i - 1, i);
            }
            metrics.onPhase(in.tick(), i);
            scheduler.runPhase(phases[i], state);
        }
        timers.endPhase(phases.length - 1);
        timers.endTick();
        return finalSystem.outputs();
    }

    @Override
    public MatchQueries queries() {
        return queries;
    }

    @Override
    public long stateHash() {
        return StateHasher.hash(state);
    }

    @Override
    public MatchSnapshot snapshot() {
        return Snapshots.take(state);
    }

    @Override
    public Journal journal() {
        return journal.view();
    }

    @Override
    public void flushJournal() {
        finalSystem.flushJournal(state);
    }

    @Override
    public PhaseTimers timers() {
        return timers;
    }

    @Override
    public BuildingMemory buildingMemory(FactionSlot viewer) {
        return state.buildingMemories().get(viewer);
    }

    @Override
    public @Nullable VisionSystem vision() {
        return state.visionSystem();
    }

    @Override
    public @Nullable TerritoryGrid territory() {
        TerritorySystem t = state.play().territorySystem();
        return t == null || t.recomputes() == 0 ? null : t.grid();
    }

    @Override
    public long territoryVersion() {
        TerritorySystem t = state.play().territorySystem();
        return t == null ? 0 : t.recomputes();
    }

    /** For the kernel's own tests. */
    MatchState state() {
        return state;
    }
}
