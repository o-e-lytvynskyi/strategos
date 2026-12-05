package dev.strategos.core.sim.persist;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.strategos.core.sim.ai.board.AiState;
import dev.strategos.core.sim.ai.board.ArmyRecord;
import dev.strategos.core.sim.ai.board.BaseRecord;
import dev.strategos.core.sim.ai.board.JobCursor;
import dev.strategos.core.sim.ai.board.PlanRecord;
import dev.strategos.core.sim.ai.board.RequestRecord;
import dev.strategos.core.sim.ai.board.WorkerRecord;
import java.util.List;

/** The planner's saved state (AI-10): bounded lists, decoded with every cap enforced and never truncated. */
final class AiStateCodec {
    private static final Codec<BaseRecord> BASE = RecordCodecBuilder.create(i -> i.group(
                    Codec.INT.fieldOf("id").forGetter(BaseRecord::id),
                    Codec.INT.fieldOf("centre").forGetter(BaseRecord::centre),
                    Codec.INT.fieldOf("x").forGetter(BaseRecord::anchorX),
                    Codec.INT.fieldOf("z").forGetter(BaseRecord::anchorZ),
                    Codec.LONG.fieldOf("founded").forGetter(BaseRecord::founded))
            .apply(i, BaseRecord::new));

    private static final Codec<PlanRecord> PLAN = RecordCodecBuilder.create(i -> i.group(
                    Codec.INT.fieldOf("id").forGetter(PlanRecord::id),
                    Codec.INT.fieldOf("type").forGetter(PlanRecord::type),
                    Codec.INT.fieldOf("state").forGetter(PlanRecord::state),
                    Codec.INT.fieldOf("targetX").forGetter(PlanRecord::targetX),
                    Codec.INT.fieldOf("targetZ").forGetter(PlanRecord::targetZ),
                    Codec.INT.fieldOf("stagingX").forGetter(PlanRecord::stagingX),
                    Codec.INT.fieldOf("stagingZ").forGetter(PlanRecord::stagingZ),
                    Codec.LONG.fieldOf("since").forGetter(PlanRecord::since),
                    Codec.LONG.fieldOf("launchStrength").forGetter(PlanRecord::launchStrength),
                    Codec.INT.listOf(0, PlanRecord.MEMBERS).fieldOf("members").forGetter(PlanRecord::members),
                    Codec.intRange(0, 1_000).optionalFieldOf("retreat", 0).forGetter(PlanRecord::retreat))
            .apply(i, PlanRecord::new));

    private static final Codec<ArmyRecord> ARMY = RecordCodecBuilder.create(i -> i.group(
                    Codec.INT.fieldOf("id").forGetter(ArmyRecord::id),
                    Codec.INT.fieldOf("threatX").forGetter(ArmyRecord::threatX),
                    Codec.INT.fieldOf("threatZ").forGetter(ArmyRecord::threatZ),
                    Codec.LONG.fieldOf("threat").forGetter(ArmyRecord::threat),
                    Codec.INT.listOf(0, ArmyRecord.MEMBERS).fieldOf("members").forGetter(ArmyRecord::members),
                    Codec.LONG.optionalFieldOf("since", 0L).forGetter(ArmyRecord::since),
                    Codec.LONG.optionalFieldOf("seen", 0L).forGetter(ArmyRecord::seen),
                    Codec.INT
                            .listOf(0, ArmyRecord.MEMBERS)
                            .optionalFieldOf("foes", List.of())
                            .forGetter(ArmyRecord::foes))
            .apply(i, ArmyRecord::new));

    private static final Codec<RequestRecord> REQUEST = RecordCodecBuilder.create(i -> i.group(
                    Codec.INT.fieldOf("requester").forGetter(RequestRecord::requester),
                    Codec.INT.fieldOf("category").forGetter(RequestRecord::category),
                    Codec.INT.fieldOf("priority").forGetter(RequestRecord::priority),
                    Codec.string(0, RequestRecord.ITEM).fieldOf("item").forGetter(RequestRecord::item),
                    Codec.INT.fieldOf("base").forGetter(RequestRecord::base),
                    Codec.LONG.fieldOf("since").forGetter(RequestRecord::since),
                    Codec.LONG.fieldOf("reserved").forGetter(RequestRecord::reserved),
                    Codec.LONG.fieldOf("lastAsked").forGetter(RequestRecord::lastAsked))
            .apply(i, RequestRecord::new));

    private static final Codec<JobCursor> JOB = RecordCodecBuilder.create(i -> i.group(
                    Codec.INT.fieldOf("kind").forGetter(JobCursor::kind),
                    Codec.LONG.fieldOf("cursor").forGetter(JobCursor::cursor),
                    Codec.LONG.fieldOf("since").forGetter(JobCursor::since),
                    Codec.LONG.fieldOf("result").forGetter(JobCursor::result))
            .apply(i, JobCursor::new));

    private static final Codec<WorkerRecord> WORKER = RecordCodecBuilder.create(i -> i.group(
                    Codec.INT.fieldOf("unit").forGetter(WorkerRecord::unit),
                    Codec.INT.fieldOf("base").forGetter(WorkerRecord::base))
            .apply(i, WorkerRecord::new));

    /** An oversized list fails decoding with the list codec's own message; order and repeats are checked after. */
    static final Codec<AiState.Saved> SAVED = RecordCodecBuilder.<AiState.Saved>create(i -> i.group(
                            BASE.listOf(0, AiState.MAX_BASES)
                                    .optionalFieldOf("bases", List.of())
                                    .forGetter(AiState.Saved::bases),
                            PLAN.listOf(0, AiState.MAX_PLANS)
                                    .optionalFieldOf("plans", List.of())
                                    .forGetter(AiState.Saved::plans),
                            ARMY.listOf(0, AiState.MAX_ARMIES)
                                    .optionalFieldOf("armies", List.of())
                                    .forGetter(AiState.Saved::armies),
                            REQUEST.listOf(0, AiState.MAX_REQUESTS)
                                    .optionalFieldOf("requests", List.of())
                                    .forGetter(AiState.Saved::requests),
                            JOB.listOf(0, AiState.MAX_JOBS)
                                    .optionalFieldOf("jobs", List.of())
                                    .forGetter(AiState.Saved::jobs),
                            WORKER.listOf(0, AiState.MAX_WORKERS)
                                    .optionalFieldOf("workers", List.of())
                                    .forGetter(AiState.Saved::workers))
                    .apply(i, AiState.Saved::new))
            .flatXmap(
                    s -> {
                        String problem = s.problem();
                        return problem == null ? DataResult.success(s) : DataResult.error(() -> problem);
                    },
                    DataResult::success);

    private AiStateCodec() {}
}
