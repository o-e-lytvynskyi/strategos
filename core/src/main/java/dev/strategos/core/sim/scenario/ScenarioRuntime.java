package dev.strategos.core.sim.scenario;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.strategos.core.content.ScenarioScript;
import dev.strategos.core.content.ScenarioScript.Event;
import dev.strategos.core.content.ScenarioScript.ObjectiveDef;
import dev.strategos.core.content.ScenarioScript.State;
import dev.strategos.core.protocol.ScenarioObjectivesView.ObjectiveView;
import dev.strategos.core.shared.Hasher;
import dev.strategos.core.sim.MatchState;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Match-owned objective state, trigger clocks and events raised after the scenario phase began. */
public final class ScenarioRuntime {
    static final long FAILED = -2;

    private boolean checkedArena;
    private ScenarioScript script = ScenarioScript.EMPTY;
    private long definitionHash;
    private State[] states = new State[0];
    private long[] lastFired = new long[0];
    private int events;
    private final Map<Integer, List<ObjectiveView>> views = new LinkedHashMap<>();
    private List<Integer> objectiveOrder = List.of();

    public record Saved(ScenarioScript script, List<State> states, List<Long> lastFired, int events) {
        public static final Saved EMPTY = new Saved(ScenarioScript.EMPTY, List.of(), List.of(), 0);

        public static final Codec<Saved> CODEC = RecordCodecBuilder.create(i -> i.group(
                        ScenarioScript.CODEC
                                .optionalFieldOf("script", ScenarioScript.EMPTY)
                                .forGetter(Saved::script),
                        ScenarioScript.named(State.class)
                                .listOf(0, ScenarioScript.MAX_OBJECTIVES)
                                .optionalFieldOf("states", List.of())
                                .forGetter(Saved::states),
                        Codec.LONG
                                .listOf(0, ScenarioScript.MAX_TRIGGERS)
                                .optionalFieldOf("lastFired", List.of())
                                .forGetter(Saved::lastFired),
                        Codec.intRange(0, 30).optionalFieldOf("events", 0).forGetter(Saved::events))
                .apply(i, Saved::new));

        public boolean validAt(long tick) {
            return states.size() == script.objectives().size()
                    && lastFired.size() == script.triggers().size()
                    && lastFired.stream().allMatch(fired -> fired >= FAILED && fired <= tick)
                    && (events & mask(Event.TICK)) == 0
                    && (!script.empty() || events == 0);
        }

        public Saved {
            states = List.copyOf(states);
            lastFired = List.copyOf(lastFired);
        }
    }

    public boolean empty() {
        return script.empty();
    }

    public ScenarioScript script() {
        return script;
    }

    public void install(ScenarioScript definition) {
        script = definition;
        checkedArena = false;
        definitionHash = new Hasher(0).putString(definition.canonicalJson()).finish();
        views.clear();
        states = new State[definition.objectives().size()];
        lastFired = new long[definition.triggers().size()];
        Arrays.fill(lastFired, -1);
        List<Integer> order = new ArrayList<>(states.length);
        for (int i = 0; i < states.length; i++) {
            states[i] = definition.objectives().get(i).initialState();
            order.add(i);
        }
        order.sort(Comparator.comparingInt(i -> definition.objectives().get(i).order()));
        objectiveOrder = List.copyOf(order);
    }

    boolean validInArena(MatchState state) {
        if (checkedArena) return true;
        var config = state.config();
        var problems = ScenarioValidation.problems(
                script,
                "scenario",
                config.factions(),
                state.templates(),
                config.rules().economy(),
                config.bounds());
        if (!problems.isEmpty()) {
            state.log().warn(state.tick(), "Rejected scenario script: {}", problems);
            install(ScenarioScript.EMPTY);
            return false;
        }
        checkedArena = true;
        return true;
    }

    public void signal(Event event) {
        if (!empty()) events |= mask(event);
    }

    static int mask(Event event) {
        return switch (event) {
            case TICK -> 1;
            case UNIT_CREATED -> 2;
            case BUILDING_COMPLETED -> 4;
            case TECH_RESEARCHED -> 8;
            case OBJECTIVE_CHANGED -> 16;
        };
    }

    int takeEvents() {
        int ready = events | mask(Event.TICK);
        events = 0;
        return ready;
    }

    long lastFired(int trigger) {
        return lastFired[trigger];
    }

    void fired(int trigger, long tick) {
        lastFired[trigger] = tick;
    }

    void failed(int trigger) {
        lastFired[trigger] = FAILED;
    }

    boolean hasState(String id, State expected) {
        int i = objectiveIndex(id);
        return i >= 0 && states[i] == expected;
    }

    void change(String id, State next) {
        int i = objectiveIndex(id);
        if (i < 0) return;
        State current = states[i];
        if (current == next || current == State.COMPLETED || current == State.FAILED) return;
        states[i] = next;
        views.clear();
        signal(Event.OBJECTIVE_CHANGED);
    }

    private int objectiveIndex(String id) {
        for (int i = 0; i < states.length; i++) {
            if (script.objectives().get(i).id().equals(id)) return i;
        }
        return -1;
    }

    public List<ObjectiveView> view(int faction, boolean omniscient) {
        if (objectiveOrder.isEmpty()) return List.of();
        int scopedFaction = faction >= 0 && faction < 16 ? faction : -1;
        int perspective = omniscient ? -2 : scopedFaction;
        return views.computeIfAbsent(perspective, this::project);
    }

    private List<ObjectiveView> project(int perspective) {
        List<ObjectiveView> result = new ArrayList<>();
        for (int i : objectiveOrder) {
            ObjectiveDef def = script.objectives().get(i);
            State state = states[i];
            if (state != State.HIDDEN && (perspective == -2 || def.faction() == -1 || def.faction() == perspective)) {
                result.add(new ObjectiveView(def.id(), def.titleKey(), state));
            }
        }
        return List.copyOf(result);
    }

    public Saved save() {
        return empty()
                ? Saved.EMPTY
                : new Saved(
                        script,
                        List.of(states),
                        Arrays.stream(lastFired).boxed().toList(),
                        events);
    }

    public void restore(Saved saved) {
        if (!saved.validAt(Long.MAX_VALUE)) {
            throw new IllegalArgumentException("invalid scenario runtime snapshot");
        }
        if (saved.script().empty()) return;
        install(saved.script());
        for (int i = 0; i < states.length; i++) states[i] = saved.states().get(i);
        for (int i = 0; i < lastFired.length; i++)
            lastFired[i] = saved.lastFired().get(i);
        events = saved.events();
    }

    public long mix(long h) {
        if (empty()) return h;
        h = Hasher.mix(h, definitionHash);
        h = Hasher.mix(h, events);
        for (State state : states) {
            h = Hasher.mix(
                    h,
                    switch (state) {
                        case HIDDEN -> 0;
                        case ACTIVE -> 1;
                        case COMPLETED -> 2;
                        case FAILED -> 3;
                    });
        }
        for (long tick : lastFired) h = Hasher.mix(h, tick);
        return h;
    }
}
