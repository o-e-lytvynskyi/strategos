package dev.strategos.core.sim.scenario;

import dev.strategos.core.content.ScenarioScript.Action;
import dev.strategos.core.content.ScenarioScript.Condition;
import dev.strategos.core.content.ScenarioScript.State;
import dev.strategos.core.protocol.Command;
import dev.strategos.core.protocol.CommandOutcome;
import dev.strategos.core.protocol.Grant;
import dev.strategos.core.protocol.RejectReason;
import dev.strategos.core.protocol.SpawnUnits;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.sim.CommandEnvelope;
import dev.strategos.core.sim.MatchState;
import dev.strategos.core.sim.MatchSystem;
import dev.strategos.core.sim.Phase;
import dev.strategos.core.sim.build.BuildingStore;
import dev.strategos.core.sim.command.CommandRules;
import dev.strategos.core.sim.vision.VisionSystem;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** A single pass per tick. Actions are immediately visible to conditions, and events they raise run next tick. */
public final class ScenarioSystem implements MatchSystem {
    private final CommandRules commands;

    public ScenarioSystem(CommandRules commands) {
        this.commands = commands;
    }

    @Override
    public Phase phase() {
        return Phase.FINAL;
    }

    @Override
    public void run(MatchState state) {
        ScenarioRuntime runtime = state.scenario();
        if (runtime.empty() || state.outcome().ended() || !runtime.validInArena(state)) return;
        int before = state.entities().aliveCount();
        evaluate(state, runtime);
        VisionSystem vision = state.visionSystem();
        if (vision != null && state.entities().aliveCount() != before) {
            vision.refreshScenarioSpawns(state);
        }
    }

    private void evaluate(MatchState state, ScenarioRuntime runtime) {
        int events = runtime.takeEvents();
        var triggers = runtime.script().triggers();
        for (int i = 0; i < triggers.size(); i++) {
            var trigger = triggers.get(i);
            long fired = runtime.lastFired(i);
            if ((events & ScenarioRuntime.mask(trigger.event())) == 0
                    || fired == ScenarioRuntime.FAILED
                    || (fired >= 0 && (!trigger.repeatable() || state.tick() - fired < trigger.cooldownTicks()))
                    || !allowsAll(state, trigger.conditions())) {
                continue;
            }
            boolean warn = fired < 0 || state.tick() / 200 != fired / 200;
            boolean repeatable = trigger.repeatable();
            if ((repeatable || state.legacyReplay() || preflightOneShot(state, trigger.actions(), i, warn))
                    && (executeActions(state, trigger.actions(), i, warn) || repeatable)) {
                runtime.fired(i, state.tick());
            } else {
                runtime.failed(i);
            }
            if (state.outcome().ended()) return;
        }
    }

    private static boolean allowsAll(MatchState state, List<Condition> conditions) {
        for (int i = 0; i < conditions.size(); i++) {
            if (!allows(state, conditions.get(i))) return false;
        }
        return true;
    }

    private static boolean allows(MatchState state, Condition condition) {
        return switch (condition) {
            case Condition.OwnCount count -> owns(state, count);
            case Condition.AreaEntered area -> occupies(state, area);
            case Condition.TechResearched tech -> state.progress().researched(tech.faction(), tech.techId());
            case Condition.ObjectiveState objective ->
                state.scenario().hasState(objective.objectiveId(), objective.state());
            case Condition.ElapsedTicks elapsed -> state.tick() >= elapsed.minTick();
        };
    }

    private static boolean owns(MatchState state, Condition.OwnCount count) {
        int found = 0;
        for (int i = 0; i < state.entities().highWater(); i++) {
            if (state.entities().aliveAt(i)
                    && state.identity().faction(i) == count.faction()
                    && ScenarioValidation.matches(
                            state.templates().byIndex(state.identity().templateIndex(i)), count.target())
                    && ++found >= count.minCount()) return true;
        }
        BuildingStore buildings = state.buildings();
        for (int i = 0; i < buildings.capacity(); i++) {
            int handle = buildings.handleAt(i);
            if (handle != Handle.NONE
                    && buildings.faction(handle) == count.faction()
                    && buildings.state(handle) == BuildingStore.COMPLETE
                    && ScenarioValidation.matches(state.templates().byIndex(buildings.template(handle)), count.target())
                    && ++found >= count.minCount()) return true;
        }
        return false;
    }

    /** Tests the minimum number of units present on the map in the inclusive rectangle. */
    private static boolean occupies(MatchState state, Condition.AreaEntered area) {
        int found = 0;
        for (int i = 0; i < state.entities().highWater(); i++) {
            if (state.entities().aliveAt(i)
                    && !state.garrisoned(i)
                    && state.identity().faction(i) == area.faction()
                    && state.motion().x(i) >= area.x1()
                    && state.motion().x(i) <= area.x2()
                    && state.motion().z(i) >= area.z1()
                    && state.motion().z(i) <= area.z2()
                    && ++found >= area.minCount()) return true;
        }
        return false;
    }

    /**
     * Arena validation checks templates, resource IDs, factions, objectives and bounds before evaluate runs.
     * Project unit capacity through the whole one-shot before applying any action. Commands still validate at execution.
     */
    private static boolean preflightOneShot(MatchState state, List<Action> actions, int trigger, boolean warn) {
        int remaining = state.config().rules().unitCap() - state.entities().aliveCount();
        for (int i = 0; i < actions.size(); i++) {
            Action action = actions.get(i);
            if (action instanceof Action.EndMatch) break; // execution ends here too
            if (action instanceof Action.SpawnWave wave) {
                remaining -= wave.count();
                if (remaining < 0) {
                    warnRejected(state, trigger * 32 + i, warn, RejectReason.UNIT_CAP);
                    return false;
                }
            }
        }
        return true;
    }

    /** Actions run in order until rejected. Repeatable triggers may try again after their normal cooldown. */
    private boolean executeActions(MatchState state, List<Action> actions, int trigger, boolean warn) {
        for (int i = 0; i < actions.size(); i++) {
            if (!execute(state, actions.get(i), trigger * 32 + i, warn)) return false;
            if (state.outcome().ended()) break;
        }
        return true;
    }

    private boolean execute(MatchState state, Action action, int sequence, boolean warn) {
        switch (action) {
            case Action.ShowObjective show -> state.scenario().change(show.objectiveId(), State.ACTIVE);
            case Action.CompleteObjective complete -> state.scenario().change(complete.objectiveId(), State.COMPLETED);
            case Action.FailObjective fail -> state.scenario().change(fail.objectiveId(), State.FAILED);
            case Action.SpawnWave wave -> {
                return apply(
                        state,
                        sequence,
                        warn,
                        new SpawnUnits(
                                wave.template(),
                                new FactionSlot(wave.faction()),
                                new Vec2d(wave.x(), wave.z()),
                                wave.count(),
                                0));
            }
            case Action.Grant grant -> {
                return apply(
                        state,
                        sequence,
                        warn,
                        new Grant(new FactionSlot(grant.faction()), grant.resource(), grant.amount()));
            }
            case Action.RevealArea reveal -> {
                VisionSystem vision = state.visionSystem();
                if (vision != null) vision.explore(state, reveal.faction(), reveal.x(), reveal.z(), reveal.radius());
            }
            case Action.EndMatch end -> state.endScenario(end.winnerFaction());
        }
        return true;
    }

    private boolean apply(MatchState state, int sequence, boolean warn, Command command) {
        var result = commands.apply(new CommandEnvelope(PlayerSlot.ADMIN, sequence, state.tick(), command), state);
        if (result.outcome() == CommandOutcome.ACCEPTED) return true;
        warnRejected(state, sequence, warn, result.firstReason());
        return false;
    }

    private static void warnRejected(MatchState state, int sequence, boolean warn, @Nullable RejectReason reason) {
        if (warn)
            state.log()
                    .warn(
                            state.tick(),
                            "Scenario trigger {} stopped at action {}: {}",
                            state.scenario()
                                    .script()
                                    .triggers()
                                    .get(sequence / 32)
                                    .id(),
                            sequence % 32,
                            String.valueOf(reason));
    }
}
