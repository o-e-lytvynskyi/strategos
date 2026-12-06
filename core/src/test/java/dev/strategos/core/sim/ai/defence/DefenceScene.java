package dev.strategos.core.sim.ai.defence;

import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.Command;
import dev.strategos.core.protocol.SpawnBuilding;
import dev.strategos.core.protocol.SpawnUnits;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.sim.DiplomacySetup;
import dev.strategos.core.sim.ExternalDamage;
import dev.strategos.core.sim.KernelAccess;
import dev.strategos.core.sim.MatchRules;
import dev.strategos.core.sim.PlayRules;
import dev.strategos.core.sim.UnitCreated;
import dev.strategos.core.sim.UnitView;
import dev.strategos.core.sim.ai.AiBudget;
import dev.strategos.core.sim.ai.AiMemory;
import dev.strategos.core.sim.ai.AiView;
import dev.strategos.core.sim.ai.HeadlessMatch;
import dev.strategos.core.sim.ai.StrategyScript;
import dev.strategos.core.sim.ai.attack.AttackManager;
import dev.strategos.core.sim.ai.board.AiState;
import dev.strategos.core.sim.ai.board.ArmyRecord;
import dev.strategos.core.sim.ai.board.Blackboard;
import dev.strategos.core.sim.ai.board.PlanRecord;
import dev.strategos.core.sim.diplomacy.DiplomacyState;
import dev.strategos.core.testkit.SimHarness;
import dev.strategos.core.testkit.VoxelFixtures;
import java.util.ArrayList;
import java.util.List;

/**
 * A seeded scene for the defence (M11 AI-13): a 160 by 160 flat map and three factions, faction 1 our ally. Our centre
 * stands at (20, 20) (a second may be raised at (20, 100)), the ally's at (120, 20), the enemy's (faction 2) at (120, 120). The computer (faction 0) thinks
 * through its defence and its attack manager over one board; a test steps the sim itself, so its units stand where it
 * puts them. The bot plays no wave of its own, and a raid is only the counter-attack's.
 */
final class DefenceScene {
    static final TemplateId CENTRE = new TemplateId("strategos:building/civic_centre");

    /** The plans' block: a raid is four to six units, 15 s of telegraph, and the level's warning is 30 s. */
    static final String PLANS =
            "{\"raid\":{\"min\":4,\"max\":6,\"announce\":15,\"every\":10,\"retreat\":0.8},\"warn\":30}";

    final SimHarness h;
    final AiMemory memory = new AiMemory();
    final AiState state = new AiState();
    final StrategyScript script;
    final Blackboard board;
    final DefenceManager defence;
    final AttackManager attack;

    DefenceScene(String defence, int reaction, PlayRules play) {
        this(defence, PLANS, reaction, play);
    }

    DefenceScene(String defence, String plans, int reaction, PlayRules play) {
        h = SimHarness.builder()
                .size(160, 160)
                .yBand(0, 8, 1)
                .factions(3)
                .rules(MatchRules.DEFAULTS.withPlay(play))
                .build();
        script = StrategyScript.parse("{\"maxWorkers\":0,\"ratio\":{},\"build\":[],\"housingMargin\":0,"
                + "\"soldierQueue\":0,\"attack\":{\"first\":100000,\"every\":100000,\"min\":30,\"muster\":24,"
                + "\"announce\":30},\"sites\":[],\"plans\":" + plans
                + (defence.isEmpty() ? "" : ",\"defence\":" + defence)
                + "}");
        board = new Blackboard(script, memory, state);
        this.defence = new DefenceManager(script, memory, reaction, board);
        attack = new AttackManager(script, memory, board);
        h.publishAll(VoxelFixtures.flat(160, 160, 8, 1));
        h.schedule(
                1,
                new DiplomacySetup(DiplomacyState.identity(3)
                        .withTeam(new FactionSlot(1), 0)
                        .lockTeams()
                        .snapshot()));
        h.step();
        building(0, 20, 20);
        building(1, 120, 20);
        building(2, 120, 120);
        wait(80); // the territory is recomputed from time to time
    }

    DefenceScene() {
        this("", 0, HeadlessMatch.EXPLORED);
    }

    void building(int faction, int x, int z) {
        h.submit(PlayerSlot.ADMIN, new SpawnBuilding(CENTRE, new FactionSlot(faction), x, z, 0));
        h.step();
    }

    /**
     * A second own centre at (20, 100), 80 blocks from the home one: a threat at its door (within 32 blocks) is an army's,
     * while what comes within 64 blocks of the home centre is the home defence's.
     */
    void secondBase() {
        building(0, 20, 100);
        wait(80); // the territory is recomputed from time to time
    }

    /** {@code n} infantry of {@code faction} round ({@code x}, {@code z}); their handles. */
    int[] infantry(int faction, double x, double z, int n) {
        h.submit(
                PlayerSlot.ADMIN,
                new SpawnUnits(TemplateSet.INFANTRY, new FactionSlot(faction), new Vec2d(x, z), n, n == 1 ? 0 : 3));
        List<Integer> out = new ArrayList<>();
        h.step().events().stream()
                .filter(UnitCreated.class::isInstance)
                .forEach(e -> out.add(((UnitCreated) e).handle()));
        return out.stream().mapToInt(Integer::intValue).toArray();
    }

    void kill(int... handles) {
        for (int handle : handles) {
            h.damage(new ExternalDamage(handle, ExternalDamage.Kind.LETHAL, 0, ExternalDamage.SourceKind.NONE));
        }
        h.step();
    }

    void wound(int handle, double share) {
        KernelAccess.state(h.core())
                .health()
                .setDamage(Handle.index(handle), share * h.core().queries().maxHitPoints(handle));
    }

    void wait(int ticks) {
        for (int i = 0; i < ticks; i++) {
            h.step();
        }
    }

    /** The saved record of an attack plan: its type's code, its state's code, its members. */
    void plan(int type, int state, List<Integer> members) {
        this.state.putPlan(new PlanRecord(type + 1, type, state, 100, 100, 30, 30, h.tick(), 0, members));
    }

    /** One think of the defence alone; the commands it sent. */
    List<Command> thinkDefence() {
        return think(false);
    }

    /** One think of the defence and then the attack manager over one board; the commands they sent. */
    List<Command> think() {
        return think(true);
    }

    private List<Command> think(boolean withAttack) {
        List<Command> sent = new ArrayList<>();
        AiBudget budget = new AiBudget(AiBudget.CAP);
        AiView view = new AiView(h.core().queries(), 0, budget);
        board.begin(view);
        defence.think(view, budget, sent::add);
        if (withAttack) {
            attack.think(view, budget, sent::add);
        }
        return sent;
    }

    /** The worth times health of one unit of ours, whole units. */
    double strengthOf(int... handles) {
        AiView view = new AiView(h.core().queries(), 0, new AiBudget(AiBudget.CAP));
        double sum = 0;
        for (int handle : handles) {
            UnitView u = h.core().queries().unit(handle);
            sum += view.worth(u) * view.health(u);
        }
        return sum;
    }

    ArmyRecord army(int id) {
        for (ArmyRecord a : state.armies()) {
            if (a.id() == id) {
                return a;
            }
        }
        throw new AssertionError("no army " + id);
    }

    static Integer[] boxed(int[] a) {
        Integer[] out = new Integer[a.length];
        for (int i = 0; i < a.length; i++) {
            out[i] = a[i];
        }
        return out;
    }
}
