package dev.strategos.core.testkit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.Attack;
import dev.strategos.core.protocol.SpawnUnits;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.shared.MatchId;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.Stance;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.sim.KernelAccess;
import dev.strategos.core.sim.MatchBounds;
import dev.strategos.core.sim.MatchConfig;
import dev.strategos.core.sim.MatchQueries;
import dev.strategos.core.sim.MatchRules;
import dev.strategos.core.sim.MatchSnapshot;
import dev.strategos.core.sim.MatchState;
import dev.strategos.core.sim.MotionStore;
import dev.strategos.core.sim.PageRef;
import dev.strategos.core.sim.UnitCreated;
import dev.strategos.core.sim.UnitRecord;
import dev.strategos.core.sim.UnitState;
import dev.strategos.core.sim.UnitView;
import dev.strategos.core.sim.build.BuildingView;
import dev.strategos.core.sim.econ.FactionTreasury;
import dev.strategos.core.sim.econ.NodeView;
import dev.strategos.core.sim.nav.MobilityClass;
import dev.strategos.core.sim.nav.PathService;
import dev.strategos.core.sim.nav.PathStore;
import dev.strategos.core.sim.nav.SurfaceGrid;
import dev.strategos.core.sim.order.OrderQueues;
import dev.strategos.core.sim.stats.StatBreakdown;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

/** QA-02.3: each invariant catches its seeded defect, fed through a hand-built {@link MatchQueries}. */
class InvariantsTest {
    private static final Vec2d TARGET = new Vec2d(20.5, 8.5);

    private static UnitView unit(int index, double x, double y, double z, UnitState state, @Nullable Vec2d target) {
        return new UnitView(
                Handle.of(index, 1), TemplateSet.DEBUG_WALKER, 0, new FactionSlot(0), x, y, z, 0f, state, target);
    }

    @Test
    void aSoundMatchBreaksNothing() {
        FakeQueries q = new FakeQueries(4)
                .with(unit(0, 4.5, 1.0, 8.5, UnitState.IDLE, null))
                .with(unit(1, 0.0, 0.0, 31.999, UnitState.WALKING, TARGET));

        assertThat(new Invariants().check(q, 1)).isEmpty();
    }

    @Test
    void catchesAUnitOutsideTheMatchSpace() {
        Invariants invariants = new Invariants();
        for (UnitView outside : List.of(
                unit(0, 32.0, 1.0, 8.5, UnitState.IDLE, null),
                unit(0, 4.5, 1.0, -0.001, UnitState.IDLE, null),
                unit(0, 4.5, 16.5, 8.5, UnitState.IDLE, null),
                unit(0, 4.5, -1.0, 8.5, UnitState.IDLE, null),
                unit(0, Double.NaN, 1.0, 8.5, UnitState.IDLE, null))) {
            assertThat(invariants.check(new FakeQueries(4).with(outside), 1))
                    .as("%s", outside)
                    .singleElement()
                    .asString()
                    .startsWith("unit #0.1 at (")
                    .contains("outside the match space 32 x 32, y 0..16");
        }
    }

    @Test
    void catchesAWalkingUnitWithoutATarget() {
        FakeQueries q = new FakeQueries(4).with(unit(3, 4.5, 1.0, 8.5, UnitState.WALKING, null));

        assertThat(new Invariants().check(q, 1)).containsExactly("unit #3.1 is WALKING without a target");
    }

    @Test
    void catchesAWalkingUnitWithoutProgressForLongerThanTheLadderAllows() {
        Invariants invariants = new Invariants();
        FakeQueries q = new FakeQueries(4).with(unit(2, 4.5, 1.0, 8.5, UnitState.WALKING, TARGET));

        for (long tick = 0; tick <= Invariants.STUCK_TICKS; tick++) {
            assertThat(invariants.check(q, tick)).as("tick %d", tick).isEmpty();
        }
        assertThat(invariants.check(q, Invariants.STUCK_TICKS + 1))
                .containsExactly("unit #2.1 is WALKING without progress toward (20.5, 8.5) for "
                        + (Invariants.STUCK_TICKS + 1) + " ticks");
    }

    @Test
    void aLongDetourAwayFromTheTargetIsNoStall() {
        Invariants invariants = new Invariants();
        for (long tick = 0; tick <= 1_400; tick++) {
            double z =
                    3.0 + tick * 0.02; // round an obstacle: 0.02 blocks a tick, farther from the target all the while
            FakeQueries q = new FakeQueries(4).with(unit(2, 4.5, 1.0, z, UnitState.WALKING, new Vec2d(4.5, 1.5)));
            assertThat(invariants.check(q, tick)).as("tick %d", tick).isEmpty();
        }
    }

    @Test
    void aUnitTurningOnTheSpotIsStillAStall() {
        Invariants invariants = new Invariants();
        List<String> last = List.of();
        for (long tick = 0; tick <= Invariants.STUCK_TICKS + 3; tick++) {
            double x = tick % 2 == 0 ? 4.5 : 6.5; // two blocks to and fro, never nearer, never 8 blocks on
            last = invariants.check(new FakeQueries(4).with(unit(2, x, 1.0, 8.5, UnitState.WALKING, TARGET)), tick);
        }
        assertThat(last).singleElement().asString().contains("WALKING without progress");
    }

    @Test
    void progressOrANewTargetRestartsTheStuckClock() {
        Invariants invariants = new Invariants();
        for (long tick = 0; tick <= 1_000; tick++) {
            double x = 4.5 + Math.floorDiv(tick, 300) * 0.25; // a step closer every 300 ticks
            Vec2d target = tick < 900 ? TARGET : new Vec2d(30.5, 8.5);
            FakeQueries q = new FakeQueries(4).with(unit(2, x, 1.0, 8.5, UnitState.WALKING, target));
            assertThat(invariants.check(q, tick)).as("tick %d", tick).isEmpty();
        }
    }

    @Test
    void aReusedIndexIsANewWalk() {
        Invariants invariants = new Invariants();
        UnitView first = unit(2, 4.5, 1.0, 8.5, UnitState.WALKING, TARGET);
        UnitView reused = new UnitView(
                Handle.of(2, 2),
                TemplateSet.DEBUG_WALKER,
                0,
                new FactionSlot(0),
                4.5,
                1.0,
                8.5,
                0f,
                UnitState.WALKING,
                TARGET);

        assertThat(invariants.check(new FakeQueries(4).with(first), 0)).isEmpty();
        assertThat(invariants.check(new FakeQueries(4).with(reused), 300)).isEmpty();
        assertThat(invariants.check(new FakeQueries(4).with(reused), 700)).isEmpty();
    }

    @Test
    void catchesAliveUnitsAboveTheCap() {
        FakeQueries q = new FakeQueries(2);
        for (int i = 0; i < 3; i++) {
            q.with(unit(i, 4.5 + i, 1.0, 8.5, UnitState.IDLE, null));
        }

        assertThat(new Invariants().check(q, 1)).containsExactly("alive units 3 above the unit cap 2");
    }

    @Test
    void lootIsASourceTheTreasuryConservesEveryTickOfASeededFight() {
        long looted = 0;
        for (long seed = 1; seed <= 5; seed++) {
            SimHarness h = SimHarness.builder()
                    .seed(seed)
                    .size(64, 64)
                    .yBand(0, 31, 1)
                    .factions(2)
                    .build();
            h.publishAll(VoxelFixtures.flat(64, 64, 32, 1));
            h.step();
            MatchState s = KernelAccess.state(h.core());
            int[] reds = spawn(h, 0, 20, 5);
            int[] blues = spawn(h, 1, 26, 3);
            for (int blue : blues) { // each blue carries wood the reds take with its life
                s.ledger().found(1, 10_000);
                s.ledger().taken(1, 10_000);
                s.carry().ensureCapacity(Handle.index(blue) + 1);
                s.carry().add(Handle.index(blue), 1, 0, 10_000);
            }
            h.submit(new PlayerSlot(0), Attack.replace(UnitSet.of(reds), blues[0]));
            h.submit(new PlayerSlot(1), Attack.replace(UnitSet.of(blues), reds[0]));
            for (int tick = 0; tick < 500; tick++) {
                h.step(); // the core's FINAL throws on a broken balance; the harness's invariants too
                for (int f = 0; f < 2; f++) {
                    FactionTreasury t = h.queries().treasury(new FactionSlot(f));
                    for (int r = 0; r < t.stock().size(); r++) {
                        assertThat(t.granted().get(r)
                                        + t.gathered().get(r)
                                        + t.refunded().get(r)
                                        + t.looted().get(r))
                                .as("seed %d tick %d faction %d resource %d", seed, tick, f, r)
                                .isEqualTo(t.stock().get(r) + t.spent().get(r));
                    }
                }
            }
            h.assertInvariants();
            for (int f = 0; f < 2; f++) {
                looted += h.queries().treasury(new FactionSlot(f)).looted().stream()
                        .mapToLong(Long::longValue)
                        .sum();
            }
        }
        assertThat(looted).as("kills paid in the fights").isPositive();
    }

    private static int[] spawn(SimHarness h, int faction, double x, int count) {
        h.submit(
                PlayerSlot.ADMIN,
                new SpawnUnits(TemplateSet.INFANTRY, new FactionSlot(faction), new Vec2d(x, 20), count, 1.5));
        return h.step().events().stream()
                .filter(UnitCreated.class::isInstance)
                .mapToInt(e -> ((UnitCreated) e).handle())
                .toArray();
    }

    @Test
    void aHarnessWhoseStepBreaksAnInvariantThrowsNamingSeedAndTick() {
        SimHarness live = SimHarness.builder().build();
        int unit = live.spawn(new FactionSlot(0), new Vec2d(8.5, 8.5), 1, 0)[0];
        MatchSnapshot snapshot = live.core().snapshot();
        UnitRecord sound = snapshot.units().get(0);
        UnitRecord outside = new UnitRecord(
                unit, sound.template(), sound.faction(), 40.5, sound.y(), sound.z(), 0f, sound.ai(), null);
        SimHarness broken = SimHarness.restore(
                new MatchSnapshot(
                        snapshot.config(),
                        snapshot.tick(),
                        snapshot.templateSetHash(),
                        snapshot.slots(),
                        List.of(outside),
                        snapshot.pendingCommands()),
                TemplateSet.builtin());

        assertThatThrownBy(broken::step)
                .isInstanceOf(InvariantViolation.class)
                .isInstanceOf(AssertionError.class)
                .hasMessageStartingWith("seed=" + SimHarness.DEFAULT_SEED + " tick=" + (snapshot.tick() + 1) + ": ")
                .hasMessageContaining("unit #0.1 at (40.5, 1.0, 8.5) outside the match space");
        assertThat(broken.invariantViolations()).hasSize(1);
        assertThatThrownBy(broken::assertInvariants).isInstanceOf(InvariantViolation.class);
    }

    /** A 32 x 32 match, y 0..16, holding exactly the units it is given; {@code cap} is its unit cap. */
    private static final class FakeQueries implements MatchQueries {
        @Override
        public boolean computerControlled(FactionSlot faction) {
            throw new UnsupportedOperationException();
        }

        @Override
        public dev.strategos.core.sim.ComputerStyle computerStyle(FactionSlot faction) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean factionDefeated(FactionSlot faction) {
            throw new UnsupportedOperationException();
        }

        @Override
        public dev.strategos.core.protocol.FactionPresentation presentation() {
            throw new UnsupportedOperationException();
        }

        @Override
        public dev.strategos.core.sim.diplomacy.DiplomacyView diplomacy() {
            throw new UnsupportedOperationException();
        }

        @Override
        public int abilityCooldown(int handle, String ability) {
            throw new UnsupportedOperationException();
        }

        @Override
        public String templateSwapProblem(TemplateSet next) {
            throw new UnsupportedOperationException();
        }

        @Override
        public int phase(FactionSlot faction) {
            throw new UnsupportedOperationException();
        }

        @Override
        public String centreClass(FactionSlot faction) {
            throw new UnsupportedOperationException();
        }

        @Override
        public dev.strategos.core.shared.TemplateId role(FactionSlot faction, String role) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean trains(
                FactionSlot faction,
                dev.strategos.core.shared.TemplateId building,
                dev.strategos.core.shared.TemplateId unit) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean usesResource(FactionSlot faction, String resource) {
            throw new UnsupportedOperationException();
        }

        @Override
        public FactionTreasury treasury(FactionSlot faction) {
            throw new UnsupportedOperationException();
        }

        @Override
        public int populationUsed(FactionSlot faction) {
            throw new UnsupportedOperationException();
        }

        @Override
        public int populationCap(FactionSlot faction) {
            throw new UnsupportedOperationException();
        }

        @Override
        public int[] workers(FactionSlot faction) {
            throw new UnsupportedOperationException();
        }

        @Override
        public @Nullable Stance explicitStance(int handle) {
            return null;
        }

        @Override
        public int carriedResource(int handle) {
            return -1;
        }

        @Override
        public long carriedAmount(int handle) {
            return 0;
        }

        @Override
        public List<NodeView> nodes() {
            return List.of();
        }

        @Override
        public List<BuildingView> buildings() {
            return List.of();
        }

        private final MatchConfig config;
        private final List<UnitView> units = new ArrayList<>();

        FakeQueries(int cap) {
            config = new MatchConfig(
                    new MatchId(1),
                    SimHarness.DEFAULT_SEED,
                    new MatchBounds(32, 32, 0, 16, 1.0),
                    2,
                    new MatchRules(MatchRules.DEFAULTS.commandsPerTick(), cap));
        }

        FakeQueries with(UnitView unit) {
            units.add(unit);
            return this;
        }

        @Override
        public double hitPoints(int handle) {
            return Double.NaN;
        }

        @Override
        public double maxHitPoints(int handle) {
            return Double.NaN;
        }

        @Override
        public long tick() {
            return 0;
        }

        @Override
        public MatchConfig config() {
            return config;
        }

        @Override
        public TemplateSet templates() {
            return TemplateSet.builtin();
        }

        @Override
        public int unitCount() {
            return units.size();
        }

        @Override
        public boolean isAlive(int handle) {
            return unit(handle) != null;
        }

        @Override
        public @Nullable UnitView unit(int handle) {
            return units.stream().filter(u -> u.handle() == handle).findFirst().orElse(null);
        }

        @Override
        public int[] unitHandles() {
            int[] handles = units.stream().mapToInt(UnitView::handle).toArray();
            Arrays.sort(handles);
            return handles;
        }

        @Override
        public int[] unitHandlesOf(FactionSlot faction) {
            return units.stream()
                    .filter(u -> u.faction().equals(faction))
                    .mapToInt(UnitView::handle)
                    .sorted()
                    .toArray();
        }

        @Override
        public SurfaceGrid surfaces() {
            return SurfaceGrid.empty(config.bounds().sizeX(), config.bounds().sizeZ(), MobilityClass.INFANTRY);
        }

        @Override
        public List<PageRef> pageRefs() {
            return List.of();
        }

        @Override
        public PathStore.@Nullable UnitPath path(int handle) {
            return null;
        }

        @Override
        public long[] ladderRungs() {
            return new long[6];
        }

        @Override
        public dev.strategos.core.sim.unitai.ActivityTier tier(int handle) {
            return dev.strategos.core.sim.unitai.ActivityTier.IDLE;
        }

        @Override
        public int[] tierCounts() {
            return new int[4];
        }

        @Override
        public int[] finishedPathJobs(long tick) {
            return new int[0];
        }

        @Override
        public List<OrderQueues.Order> orders(int handle) {
            return List.of();
        }

        @Override
        public MotionStore.@Nullable Extra motion(int handle) {
            return null;
        }

        @Override
        public @Nullable StatBreakdown stats(int handle, String path) {
            return null;
        }

        @Override
        public PathService.Stats pathStats() {
            return new PathService.Stats(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0);
        }
    }
}
