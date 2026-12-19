package dev.strategos.core.content;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.JsonOps;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.strategos.core.shared.TechId;
import dev.strategos.core.shared.TemplateId;
import java.nio.charset.StandardCharsets;
import java.util.List;

/** Ordered scenario definitions shared by data packs, commands and saved matches. */
public record ScenarioScript(List<ObjectiveDef> objectives, List<TriggerDef> triggers) {
    public static final int MAX_OBJECTIVES = 32;
    public static final int MAX_TRIGGERS = 128;
    public static final int MAX_ID_BYTES = 96;
    public static final int MAX_TITLE_BYTES = 192;
    public static final ScenarioScript EMPTY = new ScenarioScript(List.of(), List.of());

    private static final Codec<String> ID = boundedString(MAX_ID_BYTES);
    private static final Codec<String> TARGET = boundedString(MAX_TITLE_BYTES);
    private static final Codec<String> TITLE = boundedString(MAX_TITLE_BYTES);
    private static final Codec<Integer> FACTION = Codec.intRange(0, 15);
    private static final Codec<Integer> COUNT = Codec.intRange(1, Integer.MAX_VALUE);
    private static final Codec<Double> COORD = Codec.doubleRange(-30_000_000, 30_000_000);
    private static final Codec<Long> TICKS = longRange(0, Long.MAX_VALUE);
    private static final Codec<Integer> WAVE = Codec.intRange(1, 300);
    private static final Codec<Long> AMOUNT = longRange(1, 1_000_000_000L);
    private static final Codec<Integer> RADIUS = Codec.intRange(0, 1_024);
    private static final Codec<State> STATES = named(State.class);

    public static final MapCodec<ScenarioScript> FIELDS = RecordCodecBuilder.mapCodec(i -> i.group(
                    ObjectiveDef.FIELDS
                            .codec()
                            .listOf(0, MAX_OBJECTIVES)
                            .optionalFieldOf("objectives", List.of())
                            .forGetter(ScenarioScript::objectives),
                    TriggerDef.FIELDS
                            .codec()
                            .listOf(0, MAX_TRIGGERS)
                            .optionalFieldOf("triggers", List.of())
                            .forGetter(ScenarioScript::triggers))
            .apply(i, ScenarioScript::new));
    public static final Codec<ScenarioScript> CODEC = FIELDS.codec();

    public ScenarioScript {
        objectives = List.copyOf(objectives);
        triggers = List.copyOf(triggers);
    }

    public String canonicalJson() {
        return CanonicalJson.write(CODEC.encodeStart(JsonOps.INSTANCE, this).getOrThrow());
    }

    public boolean empty() {
        return objectives.isEmpty() && triggers.isEmpty();
    }

    public enum State {
        HIDDEN,
        ACTIVE,
        COMPLETED,
        FAILED
    }

    public enum Event {
        TICK,
        UNIT_CREATED,
        BUILDING_COMPLETED,
        TECH_RESEARCHED,
        OBJECTIVE_CHANGED
    }

    public record ObjectiveDef(String id, String titleKey, int faction, State initialState, int order) {
        static final MapCodec<ObjectiveDef> FIELDS = RecordCodecBuilder.mapCodec(i -> i.group(
                        ID.fieldOf("id").forGetter(ObjectiveDef::id),
                        TITLE.fieldOf("titleKey").forGetter(ObjectiveDef::titleKey),
                        Codec.intRange(-1, 15).optionalFieldOf("faction", -1).forGetter(ObjectiveDef::faction),
                        STATES.optionalFieldOf("initialState", State.HIDDEN).forGetter(ObjectiveDef::initialState),
                        Codec.INT.optionalFieldOf("order", 0).forGetter(ObjectiveDef::order))
                .apply(i, ObjectiveDef::new));
    }

    public record TriggerDef(
            String id,
            boolean repeatable,
            int cooldownTicks,
            Event event,
            List<Condition> conditions,
            List<Action> actions) {
        static final MapCodec<TriggerDef> FIELDS = RecordCodecBuilder.mapCodec(i -> i.group(
                        ID.fieldOf("id").forGetter(TriggerDef::id),
                        Codec.BOOL.optionalFieldOf("repeatable", false).forGetter(TriggerDef::repeatable),
                        Codec.intRange(0, Integer.MAX_VALUE)
                                .optionalFieldOf("cooldownTicks", 0)
                                .forGetter(TriggerDef::cooldownTicks),
                        named(Event.class).optionalFieldOf("event", Event.TICK).forGetter(TriggerDef::event),
                        Condition.CODEC
                                .listOf(0, 32)
                                .optionalFieldOf("conditions", List.of())
                                .forGetter(TriggerDef::conditions),
                        Action.CODEC
                                .listOf(0, 32)
                                .validate(actions -> actions.isEmpty()
                                        ? DataResult.error(() -> "trigger requires at least one action")
                                        : DataResult.success(actions))
                                .fieldOf("actions")
                                .forGetter(TriggerDef::actions))
                .apply(i, TriggerDef::new));

        public TriggerDef {
            conditions = List.copyOf(conditions);
            actions = List.copyOf(actions);
        }
    }

    public sealed interface Condition {
        Codec<Condition> CODEC = named(ConditionKind.class).dispatch("type", Condition::kind, ConditionKind::codec);

        ConditionKind kind();

        enum ConditionKind {
            OWN_COUNT,
            AREA_ENTERED,
            TECH_RESEARCHED,
            OBJECTIVE_STATE,
            ELAPSED_TICKS;

            MapCodec<? extends Condition> codec() {
                return switch (this) {
                    case OWN_COUNT -> OwnCount.CODEC;
                    case AREA_ENTERED -> AreaEntered.CODEC;
                    case TECH_RESEARCHED -> TechResearched.CODEC;
                    case OBJECTIVE_STATE -> ObjectiveState.CODEC;
                    case ELAPSED_TICKS -> ElapsedTicks.CODEC;
                };
            }
        }

        record OwnCount(int faction, String target, int minCount) implements Condition {
            private static final MapCodec<OwnCount> CODEC = RecordCodecBuilder.mapCodec(i -> i.group(
                            FACTION.fieldOf("faction").forGetter(OwnCount::faction),
                            TARGET.fieldOf("target").forGetter(OwnCount::target),
                            COUNT.fieldOf("minCount").forGetter(OwnCount::minCount))
                    .apply(i, OwnCount::new));

            @Override
            public ConditionKind kind() {
                return ConditionKind.OWN_COUNT;
            }
        }

        record AreaEntered(int faction, double x1, double z1, double x2, double z2, int minCount) implements Condition {
            private static final MapCodec<AreaEntered> CODEC = RecordCodecBuilder.mapCodec(i -> i.group(
                            FACTION.fieldOf("faction").forGetter(AreaEntered::faction),
                            COORD.fieldOf("x1").forGetter(AreaEntered::x1),
                            COORD.fieldOf("z1").forGetter(AreaEntered::z1),
                            COORD.fieldOf("x2").forGetter(AreaEntered::x2),
                            COORD.fieldOf("z2").forGetter(AreaEntered::z2),
                            COUNT.fieldOf("minCount").forGetter(AreaEntered::minCount))
                    .apply(i, AreaEntered::new));

            @Override
            public ConditionKind kind() {
                return ConditionKind.AREA_ENTERED;
            }
        }

        record TechResearched(int faction, TechId techId) implements Condition {
            private static final MapCodec<TechResearched> CODEC = RecordCodecBuilder.mapCodec(i -> i.group(
                            FACTION.fieldOf("faction").forGetter(TechResearched::faction),
                            TechId.CODEC.fieldOf("techId").forGetter(TechResearched::techId))
                    .apply(i, TechResearched::new));

            @Override
            public ConditionKind kind() {
                return ConditionKind.TECH_RESEARCHED;
            }
        }

        record ObjectiveState(String objectiveId, State state) implements Condition {
            private static final MapCodec<ObjectiveState> CODEC = RecordCodecBuilder.mapCodec(i -> i.group(
                            ID.fieldOf("objectiveId").forGetter(ObjectiveState::objectiveId),
                            STATES.fieldOf("state").forGetter(ObjectiveState::state))
                    .apply(i, ObjectiveState::new));

            @Override
            public ConditionKind kind() {
                return ConditionKind.OBJECTIVE_STATE;
            }
        }

        record ElapsedTicks(long minTick) implements Condition {
            private static final MapCodec<ElapsedTicks> CODEC = RecordCodecBuilder.mapCodec(
                    i -> i.group(TICKS.fieldOf("minTick").forGetter(ElapsedTicks::minTick))
                            .apply(i, ElapsedTicks::new));

            @Override
            public ConditionKind kind() {
                return ConditionKind.ELAPSED_TICKS;
            }
        }
    }

    public sealed interface Action {
        Codec<Action> CODEC = named(ActionKind.class).dispatch("type", Action::kind, ActionKind::codec);

        ActionKind kind();

        enum ActionKind {
            SHOW_OBJECTIVE,
            COMPLETE_OBJECTIVE,
            FAIL_OBJECTIVE,
            SPAWN_WAVE,
            GRANT,
            REVEAL_AREA,
            END_MATCH;

            MapCodec<? extends Action> codec() {
                return switch (this) {
                    case SHOW_OBJECTIVE -> ShowObjective.CODEC;
                    case COMPLETE_OBJECTIVE -> CompleteObjective.CODEC;
                    case FAIL_OBJECTIVE -> FailObjective.CODEC;
                    case SPAWN_WAVE -> SpawnWave.CODEC;
                    case GRANT -> Grant.CODEC;
                    case REVEAL_AREA -> RevealArea.CODEC;
                    case END_MATCH -> EndMatch.CODEC;
                };
            }
        }

        record ShowObjective(String objectiveId) implements Action {
            private static final MapCodec<ShowObjective> CODEC = RecordCodecBuilder.mapCodec(
                    i -> i.group(ID.fieldOf("objectiveId").forGetter(ShowObjective::objectiveId))
                            .apply(i, ShowObjective::new));

            @Override
            public ActionKind kind() {
                return ActionKind.SHOW_OBJECTIVE;
            }
        }

        record CompleteObjective(String objectiveId) implements Action {
            private static final MapCodec<CompleteObjective> CODEC = RecordCodecBuilder.mapCodec(
                    i -> i.group(ID.fieldOf("objectiveId").forGetter(CompleteObjective::objectiveId))
                            .apply(i, CompleteObjective::new));

            @Override
            public ActionKind kind() {
                return ActionKind.COMPLETE_OBJECTIVE;
            }
        }

        record FailObjective(String objectiveId) implements Action {
            private static final MapCodec<FailObjective> CODEC = RecordCodecBuilder.mapCodec(
                    i -> i.group(ID.fieldOf("objectiveId").forGetter(FailObjective::objectiveId))
                            .apply(i, FailObjective::new));

            @Override
            public ActionKind kind() {
                return ActionKind.FAIL_OBJECTIVE;
            }
        }

        record SpawnWave(int faction, TemplateId template, double x, double z, int count) implements Action {
            private static final MapCodec<SpawnWave> CODEC = RecordCodecBuilder.mapCodec(i -> i.group(
                            FACTION.fieldOf("faction").forGetter(SpawnWave::faction),
                            TemplateId.CODEC.fieldOf("template").forGetter(SpawnWave::template),
                            COORD.fieldOf("x").forGetter(SpawnWave::x),
                            COORD.fieldOf("z").forGetter(SpawnWave::z),
                            WAVE.fieldOf("count").forGetter(SpawnWave::count))
                    .apply(i, SpawnWave::new));

            @Override
            public ActionKind kind() {
                return ActionKind.SPAWN_WAVE;
            }
        }

        record Grant(int faction, String resource, long amount) implements Action {
            private static final MapCodec<Grant> CODEC = RecordCodecBuilder.mapCodec(i -> i.group(
                            FACTION.fieldOf("faction").forGetter(Grant::faction),
                            ID.fieldOf("resource").forGetter(Grant::resource),
                            AMOUNT.fieldOf("amount").forGetter(Grant::amount))
                    .apply(i, Grant::new));

            @Override
            public ActionKind kind() {
                return ActionKind.GRANT;
            }
        }

        record RevealArea(int faction, double x, double z, int radius) implements Action {
            private static final MapCodec<RevealArea> CODEC = RecordCodecBuilder.mapCodec(i -> i.group(
                            FACTION.fieldOf("faction").forGetter(RevealArea::faction),
                            COORD.fieldOf("x").forGetter(RevealArea::x),
                            COORD.fieldOf("z").forGetter(RevealArea::z),
                            RADIUS.fieldOf("radius").forGetter(RevealArea::radius))
                    .apply(i, RevealArea::new));

            @Override
            public ActionKind kind() {
                return ActionKind.REVEAL_AREA;
            }
        }

        record EndMatch(int winnerFaction) implements Action {
            private static final MapCodec<EndMatch> CODEC = RecordCodecBuilder.mapCodec(
                    i -> i.group(FACTION.fieldOf("winnerFaction").forGetter(EndMatch::winnerFaction))
                            .apply(i, EndMatch::new));

            @Override
            public ActionKind kind() {
                return ActionKind.END_MATCH;
            }
        }
    }

    private static Codec<Long> longRange(long min, long max) {
        return Codec.LONG.validate(value -> value < min || value > max
                ? DataResult.error(() -> "expected " + min + ".." + max)
                : DataResult.success(value));
    }

    public static <E extends Enum<E>> Codec<E> named(Class<E> type) {
        return Codec.STRING.comapFlatMap(
                value -> {
                    try {
                        return DataResult.success(Enum.valueOf(type, value));
                    } catch (IllegalArgumentException e) {
                        return DataResult.error(() -> "unknown " + type.getSimpleName() + " '" + value + "'");
                    }
                },
                Enum::name);
    }

    public static Codec<String> boundedString(int bytes) {
        return Codec.STRING.validate(value -> value.isBlank()
                        || value.getBytes(StandardCharsets.UTF_8).length > bytes
                        || !StandardCharsets.UTF_8.newEncoder().canEncode(value)
                ? DataResult.error(() -> "expected a nonblank string of at most " + bytes + " UTF-8 bytes")
                : DataResult.success(value));
    }
}
