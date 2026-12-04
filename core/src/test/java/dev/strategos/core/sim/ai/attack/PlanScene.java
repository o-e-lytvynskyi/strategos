package dev.strategos.core.sim.ai.attack;

import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.Command;
import dev.strategos.core.protocol.SpawnBuilding;
import dev.strategos.core.protocol.SpawnUnits;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.sim.MatchRules;
import dev.strategos.core.sim.PlayRules;
import dev.strategos.core.sim.UnitCreated;
import dev.strategos.core.sim.ai.AiBudget;
import dev.strategos.core.sim.ai.AiMemory;
import dev.strategos.core.sim.ai.AiView;
import dev.strategos.core.sim.ai.HeadlessMatch;
import dev.strategos.core.sim.ai.StrategyScript;
import dev.strategos.core.sim.ai.board.AiState;
import dev.strategos.core.sim.ai.board.Blackboard;
import dev.strategos.core.sim.ai.board.PlanRecord;
import dev.strategos.core.testkit.SimHarness;
import dev.strategos.core.testkit.VoxelFixtures;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * A seeded scene for the plan types (M11 AI-12): a 160 by 160 flat map, our centre at (20, 20) and the enemy's at (120,
 * 120), the computer seeing all unless a test puts it under fog, and a bot that only plans attacks. The wave comes at tick 72,000 unless a test moves it.
 */
final class PlanScene {
    static final TemplateId CENTRE = new TemplateId("strategos:building/civic_centre");
    static final TemplateId STOREHOUSE = new TemplateId("strategos:building/storehouse");

    /** The plans' block of every test: the numbers the shipped script ships, with short waits. */
    static final String PLANS = "{\"rush\":{\"retreat\":0.5},"
            + "\"raid\":{\"min\":4,\"max\":6,\"announce\":15,\"every\":10,\"retreat\":0.8},"
            + "\"allIn\":{\"ahead\":2.0,\"min\":8,\"stall\":60,\"guard\":4,\"retreat\":0.3}}";

    final SimHarness h;

    final AiMemory memory = new AiMemory();
    final AiState state = new AiState();
    final StrategyScript script;
    final Blackboard board;
    final AttackManager manager;

    /** A bot with {@code early} soldiers past the reserve, {@code first} seconds to its wave and the plans {@code plans}. */
    PlanScene(int early, int first, String plans) {
        this(early, first, plans, HeadlessMatch.EXPLORED);
    }

    /** As above, under the play rules {@code play}: {@link HeadlessMatch#FOGGED} for a computer that sees only its own. */
    PlanScene(int early, int first, String plans, PlayRules play) {
        h = SimHarness.builder()
                .size(160, 160)
                .yBand(0, 8, 1)
                .factions(2)
                .rules(MatchRules.DEFAULTS.withPlay(play))
                .build();
        script = StrategyScript.parse("{\"maxWorkers\":0,\"ratio\":{},\"build\":[],\"housingMargin\":0,"
                + "\"soldierQueue\":0,\"early\":" + early + ",\"attack\":{\"first\":" + first
                + ",\"every\":600,\"min\":30,\"muster\":24,\"announce\":30},\"sites\":[],"
                + "\"battle\":{\"focus\":\"wounded\",\"behind\":4,\"retreat\":0.6,\"reach\":28,\"defence\":0,"
                + "\"finish\":true},\"plans\":" + plans + "}");
        board = new Blackboard(script, memory, state);
        manager = new AttackManager(script, memory, board);
        h.publishAll(VoxelFixtures.flat(160, 160, 8, 1));
        h.step();
        h.submit(PlayerSlot.ADMIN, new SpawnBuilding(CENTRE, new FactionSlot(0), 20, 20, 0));
        h.step();
        h.submit(PlayerSlot.ADMIN, new SpawnBuilding(CENTRE, new FactionSlot(1), 120, 120, 0));
        h.step();
    }

    /** {@code n} soldiers of {@code template} for faction {@code faction} round ({@code x}, {@code z}); their handles. */
    int[] spawn(TemplateId template, int faction, double x, double z, int n) {
        h.submit(PlayerSlot.ADMIN, new SpawnUnits(template, new FactionSlot(faction), new Vec2d(x, z), n, 3));
        List<Integer> out = new ArrayList<>();
        h.step().events().stream()
                .filter(UnitCreated.class::isInstance)
                .forEach(e -> out.add(((UnitCreated) e).handle()));
        return out.stream().mapToInt(Integer::intValue).toArray();
    }

    int[] infantry(int faction, double x, double z, int n) {
        return spawn(TemplateSet.INFANTRY, faction, x, z, n);
    }

    void building(TemplateId template, int faction, int x, int z) {
        h.submit(PlayerSlot.ADMIN, new SpawnBuilding(template, new FactionSlot(faction), x, z, 0));
        h.step();
    }

    void wait(int ticks) {
        for (int i = 0; i < ticks; i++) {
            h.step();
        }
    }

    /** One think of the attack manager; the commands it sent. */
    List<Command> think() {
        List<Command> sent = new ArrayList<>();
        AiBudget budget = new AiBudget(AiBudget.CAP);
        AiView view = new AiView(h.core().queries(), 0, budget);
        board.begin(view);
        manager.think(view, budget, sent::add);
        return sent;
    }

    /** The saved plan of type {@code type}, null when there is none. */
    @Nullable AttackPlan plan(PlanType type) {
        for (PlanRecord r : state.plans()) {
            if (r.type() == type.code()) {
                return AttackPlan.of(r);
            }
        }
        return null;
    }

    static Integer[] boxed(int[] a) {
        Integer[] out = new Integer[a.length];
        for (int i = 0; i < a.length; i++) {
            out[i] = a[i];
        }
        return out;
    }
}
