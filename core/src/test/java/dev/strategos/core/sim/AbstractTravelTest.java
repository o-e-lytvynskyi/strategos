package dev.strategos.core.sim;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import com.google.gson.JsonElement;
import com.mojang.serialization.Dynamic;
import com.mojang.serialization.JsonOps;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.Move;
import dev.strategos.core.protocol.Stop;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.shared.Victory;
import dev.strategos.core.sim.nav.AbstractTravel;
import dev.strategos.core.sim.nav.CoarseStretch;
import dev.strategos.core.sim.nav.MobilityClass;
import dev.strategos.core.sim.nav.PageBuilder;
import dev.strategos.core.sim.nav.PageCoord;
import dev.strategos.core.sim.nav.PageSummary;
import dev.strategos.core.sim.nav.PathService;
import dev.strategos.core.sim.nav.SurfaceGrid;
import dev.strategos.core.sim.persist.MatchSnapshotCodec;
import dev.strategos.core.sim.persist.Migrations;
import dev.strategos.core.sim.space.ChunkMask;
import dev.strategos.core.testkit.SimHarness;
import dev.strategos.core.testkit.VoxelFixtures;
import dev.strategos.core.testkit.VoxelWorld;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * M13 T10, CORE-09 1: units cross pages the core holds only as summaries along a coarse stretch (abstract travel),
 * arriving when a march over resident pages would, materialise on a surface of their component, wait for a page that
 * is not there, never fight while abstract, and keep the march across a snapshot.
 *
 * <p>The scene: a strip of 44 x 4 pages of flat ground, a resident cap of 64. A sentinel on the first and another on the
 * last page of row 0 keep those two resident while the pages between them (42 of them) are evicted, lowest id first.
 */
final class AbstractTravelTest {
    private static final int PAGES_X = 44;
    private static final int PAGES_Z = 4;
    private static final int SIZE_X = PAGES_X * ChunkMask.CHUNK;
    private static final int SIZE_Z = PAGES_Z * ChunkMask.CHUNK;
    private static final FactionSlot F0 = new FactionSlot(0);
    private static final FactionSlot F1 = new FactionSlot(1);
    private static final Vec2d START = new Vec2d(8.5, 8.5);
    private static final Vec2d GOAL = new Vec2d((PAGES_X - 1) * 16 + 6.5, 6.5);
    private static final int GROUP = 20;

    private static MatchRules rules(int cap) {
        return MatchRules.DEFAULTS
                .withPlay(new PlayRules(Victory.NONE, false, true, false))
                .withResidentPages(cap);
    }

    private static VoxelWorld world() {
        return VoxelFixtures.flat(SIZE_X, SIZE_Z, 16, 1);
    }

    private static SimHarness harness(int cap) {
        MatchBounds bounds = new MatchBounds(SIZE_X, SIZE_Z, 0, 16, 1.0, ChunkMask.full(PAGES_X, PAGES_Z));
        return SimHarness.builder().bounds(bounds).rules(rules(cap)).build();
    }

    /** The strip, its sentinels spawned (so their pages are kept) and, with a small cap, the pages between evicted. */
    private static SimHarness scene(int cap, int[] mates) {
        SimHarness h = harness(cap);
        h.publishAll(world());
        int[] west = h.spawn(F0, new Vec2d(2.5, 14.5), 1, 0);
        int[] east = h.spawn(F0, new Vec2d((PAGES_X - 1) * 16 + 14.5, 14.5), 1, 0);
        mates[0] = west[0];
        mates[1] = east[0];
        h.runTicks(10); // 16 pages a tick: 176 - 64 evicted
        return h;
    }

    private static MatchState state(SimHarness h) {
        return KernelAccess.state(h.core());
    }

    private static boolean abstractAny(SimHarness h, int[] units) {
        AbstractTravel travel = state(h).abstractTravel();
        for (int u : units) {
            if (travel.active(Handle.index(u))) {
                return true;
            }
        }
        return false;
    }

    private static boolean allIdle(SimHarness h, int[] units) {
        for (int u : units) {
            if (h.queries().unit(u).state() != UnitState.IDLE) {
                return false;
            }
        }
        return true;
    }

    /** Ticks from the order until every unit of the group stands idle; -1 when it never does within {@code max}. */
    private static long march(SimHarness h, int[] units, Vec2d goal, int max) {
        long from = h.tick();
        h.submit(PlayerSlot.ADMIN, Move.replace(UnitSet.of(units), goal));
        boolean done = h.runUntil(() -> allIdle(h, units) && h.tick() > from + 10, max);
        return done ? h.tick() - from : -1;
    }

    @Test
    @Tag("slow")
    void aGroupAcrossFortyNonResidentPagesArrivesWhenTheMarchOverResidentPagesWould() {
        int[] mates = new int[2];
        SimHarness abstractRun = scene(64, mates);
        MatchState s = state(abstractRun);
        int pagesHeld = 0;
        for (int p = 0; p < PAGES_X; p++) {
            if (!s.terrain().residency().isSummary(p)) {
                pagesHeld++;
            }
        }
        assertThat(pagesHeld).as("row 0's resident pages: the two sentinels'").isEqualTo(2);

        int[] group = abstractRun.spawn(F0, START, GROUP, 3.0);
        long from = abstractRun.tick();
        abstractRun.submit(PlayerSlot.ADMIN, Move.replace(UnitSet.of(group), GOAL));
        boolean everAbstract = false;
        CoarseStretch stretch = null;
        int limit = 20_000;
        while (abstractRun.tick() < from + limit && !(allIdle(abstractRun, group) && abstractRun.tick() > from + 10)) {
            abstractRun.step();
            if (abstractAny(abstractRun, group)) {
                everAbstract = true;
                if (stretch == null) {
                    stretch = s.abstractTravel().stretch(Handle.index(group[0]));
                }
            }
        }
        long abstractTicks = abstractRun.tick() - from;
        assertThat(everAbstract).as("the group travelled abstractly").isTrue();
        assertThat(stretch).isNotNull();
        assertThat(stretch.pages().length).isGreaterThanOrEqualTo(40);
        assertThat(allIdle(abstractRun, group)).as("arrived").isTrue();
        for (int u : group) {
            UnitView v = abstractRun.queries().unit(u);
            assertThat(Math.hypot(v.x() - GOAL.x(), v.z() - GOAL.z()))
                    .as("unit %s stands near the goal", Handle.toString(u))
                    .isLessThan(8);
        }

        // the coarse estimate: the stretch's cost over the walk speed, plus the resident legs, as straight lines
        double speed = s.stats().walkSpeed(Handle.index(group[0]));
        double stretchCost = 0;
        for (double c : stretch.legCosts()) {
            stretchCost += c;
        }
        CoarseStretch.Point entry = stretch.points().getFirst();
        CoarseStretch.Point exit = stretch.points().getLast();
        double resident = Math.hypot(entry.x() - START.x(), entry.z() - START.z())
                + Math.hypot(GOAL.x() - exit.x(), GOAL.z() - exit.z());
        double estimate = (stretchCost + resident) / speed;

        int[] mates2 = new int[2];
        SimHarness full = scene(4096, mates2);
        assertThat(state(full).terrain().residency().residentCount()).isEqualTo(PAGES_X * PAGES_Z);
        int[] group2 = full.spawn(F0, START, GROUP, 3.0);
        long residentTicks = march(full, group2, GOAL, limit);
        assertThat(residentTicks).as("the all-resident march arrives").isPositive();

        System.out.printf(
                "T10 MEASUREMENT: abstract %d ticks, all-resident %d ticks, coarse estimate %.0f ticks (stretch %d"
                        + " points, %d pages)%n",
                abstractTicks, residentTicks, estimate, stretch.points().size(), stretch.pages().length);
        assertThat((double) abstractTicks).isCloseTo(estimate, within(estimate * 0.10));
        assertThat((double) abstractTicks).isCloseTo(residentTicks, within(residentTicks * 0.10));
    }

    @Test
    void aUnitMaterialisesOnAStandableSurfaceOfItsComponent() {
        int[] mates = new int[2];
        SimHarness h = scene(64, mates);
        int[] unit = h.spawn(F0, START, 1, 0);
        h.submit(PlayerSlot.ADMIN, Move.replace(UnitSet.of(unit), GOAL));
        int i = Handle.index(unit[0]);
        MatchState s = state(h);
        boolean was = false;
        while (h.tick() < 30_000 && !(was && !s.abstractTravel().active(i))) {
            h.step();
            was |= s.abstractTravel().active(i);
        }
        assertThat(was).isTrue();
        assertThat(s.abstractTravel().has(i))
                .as("no stretch is kept once it left")
                .isFalse();
        SurfaceGrid grid = s.surfacesFor(i);
        int node = PathService.startNode(
                grid,
                s.motion().x(i),
                s.motion().y(i),
                s.motion().z(i),
                s.config().bounds().minY());
        assertThat(node).as("it stands on a surface").isGreaterThanOrEqualTo(0);
        assertThat(grid.resident(grid.nodeX(node) >> 4, grid.nodeZ(node) >> 4)).isTrue();
        assertThat(grid.component(node)).isEqualTo(grid.component(grid.node(GOAL_COLUMN_X, GOAL_COLUMN_Z, 0)));
        assertThat(s.motion().y(i)).isCloseTo(1.0, within(1e-9));
        assertThat(h.runUntil(() -> allIdle(h, unit), 3_000)).isTrue();
    }

    private static final int GOAL_COLUMN_X = (int) GOAL.x();
    private static final int GOAL_COLUMN_Z = (int) GOAL.z();

    @Test
    void aGoalOnAPageNotHeldMakesTheUnitWaitAtTheLastPortalAndWantItOnce() {
        int[] mates = new int[2];
        SimHarness h = scene(64, mates);
        int goalPage = 30;
        Vec2d goal = new Vec2d(goalPage * 16 + 8.5, 8.5);
        int[] unit = h.spawn(F0, START, 1, 0);
        int i = Handle.index(unit[0]);
        MatchState s = state(h);
        assertThat(s.terrain().residency().isSummary(goalPage)).isTrue();
        int wantedBefore = h.events(PageWanted.class).size();
        h.submit(PlayerSlot.ADMIN, Move.replace(UnitSet.of(unit), goal));
        boolean waited = h.runUntil(() -> s.abstractTravel().waiting(i), 20_000);
        assertThat(waited).isTrue();
        double waitX = s.motion().x(i);
        wantedBefore = h.events(PageWanted.class).size();
        h.runTicks(400);
        assertThat(s.abstractTravel().active(i)).isTrue();
        assertThat(s.motion().x(i)).as("it stays at the last portal").isEqualTo(waitX);
        List<PageWanted> wanted = h.events(PageWanted.class);
        List<PageWanted> mine = wanted.subList(wantedBefore, wanted.size());
        assertThat(mine)
                .as("the destination page only, as a follow want of the ranking, every tick it waits")
                .containsOnly(new PageWanted(goalPage, 0, true))
                .hasSize(400);

        // the page comes back: the unit materialises there and walks on to the goal
        PageBuilder builder = new PageBuilder(MobilityClass.INFANTRY);
        h.publish(TerrainPage.build(new PageCoord(goalPage, 0), world().slice(new PageCoord(goalPage, 0)), builder));
        assertThat(h.runUntil(() -> !s.abstractTravel().has(i), 100)).isTrue();
        assertThat(h.runUntil(() -> allIdle(h, unit), 2_000)).isTrue();
        UnitView v = h.queries().unit(unit[0]);
        assertThat(Math.hypot(v.x() - goal.x(), v.z() - goal.z())).isLessThan(2);
    }

    @Test
    void anEnemyInSightWantsTheAbstractUnitsPageAndNoFightHappens() {
        int[] mates = new int[2];
        SimHarness h = scene(64, mates);
        // an enemy on the last page, in sight of the abstract unit's march along its western neighbour
        int[] enemy = h.spawn(F1, new Vec2d((PAGES_X - 1) * 16 + 1.5, 8.5), 1, 0);
        int[] unit = h.spawn(F0, START, 1, 0);
        int i = Handle.index(unit[0]);
        MatchState s = state(h);
        int wantedBefore = h.events(PageWanted.class).size();
        h.submit(PlayerSlot.ADMIN, Move.replace(UnitSet.of(unit), GOAL));
        int hurt = h.events(UnitHurt.class).size();
        boolean sighted = false;
        for (int t = 0; t < 30_000 && !sighted; t++) {
            h.step();
            if (s.abstractTravel().active(i)) {
                assertThat(h.queries().unit(unit[0]).state()).isNotEqualTo(UnitState.COMBAT);
                List<PageWanted> wanted = h.events(PageWanted.class);
                sighted = wanted.subList(wantedBefore, wanted.size()).stream().anyMatch(w -> !w.follow());
            }
        }
        assertThat(sighted)
                .as("a page was wanted while the unit marched abstractly")
                .isTrue();
        List<PageWanted> wanted = h.events(PageWanted.class);
        PageWanted first = wanted.subList(wantedBefore, wanted.size()).stream()
                .filter(w -> !w.follow())
                .findFirst()
                .orElseThrow();
        assertThat(first.pz()).isZero();
        assertThat(first.px())
                .as("the page the unit stands on, within sight of the enemy")
                .isEqualTo((int) Math.floor(s.motion().x(i)) >> 4);
        assertThat(s.terrain().residency().isSummary(first.pz() * PAGES_X + first.px()))
                .isTrue();
        assertThat(h.events(UnitHurt.class)).hasSize(hurt);
        assertThat(h.queries().unit(enemy[0]).state()).isNotEqualTo(UnitState.COMBAT);
    }

    /** The live harness saved through the codec and restored with its resident slices and evicted summaries. */
    private static SimHarness restoreOf(SimHarness live) {
        MatchSnapshot raw = live.core().snapshot();
        JsonElement json = MatchSnapshotCodec.encode(JsonOps.INSTANCE, raw);
        MatchSnapshot decoded = MatchSnapshotCodec.decode(
                        new Dynamic<>(JsonOps.INSTANCE, json), Migrations.production())
                .getOrThrow();
        assertThat(decoded).isEqualTo(raw);

        Map<Long, byte[]> slices = new TreeMap<>();
        Map<Integer, PageSummary> infantry = new TreeMap<>();
        Map<Integer, PageSummary> large = new TreeMap<>();
        Map<Integer, PageSummary> water = new TreeMap<>();
        MatchQueries q = live.queries();
        for (int p = 0; p < PAGES_X * PAGES_Z; p++) {
            MatchQueries.PageState st = q.pageState(p);
            if (st == MatchQueries.PageState.RESIDENT) {
                slices.put(q.pageSliceHash(p), q.pageSlice(p));
            } else if (st == MatchQueries.PageState.SUMMARY) {
                infantry.put(p, q.pageSummary(p, MobilityClass.INFANTRY));
                large.put(p, q.pageSummary(p, MobilityClass.LARGE));
                water.put(p, q.pageSummary(p, MobilityClass.NAVAL));
            }
        }
        SummarySource source = (page, mobility) -> (mobility == MobilityClass.INFANTRY
                        ? infantry
                        : mobility == MobilityClass.NAVAL ? water : large)
                .get(page);
        return SimHarness.restore(decoded, TemplateSet.builtin(), slices::get, source);
    }

    private static void publishPage(SimHarness h, int px) {
        PageBuilder builder = new PageBuilder(MobilityClass.INFANTRY);
        h.publish(TerrainPage.build(new PageCoord(px, 0), world().slice(new PageCoord(px, 0)), builder));
    }

    @Test
    void aStopMidMarchLeavesTheUnitNearWhereItWasStopped() {
        int[] mates = new int[2];
        SimHarness h = scene(64, mates);
        int[] unit = h.spawn(F0, START, 1, 0);
        int i = Handle.index(unit[0]);
        MatchState s = state(h);
        h.submit(PlayerSlot.ADMIN, Move.replace(UnitSet.of(unit), GOAL));
        assertThat(h.runUntil(() -> s.abstractTravel().active(i), 2_000)).isTrue();
        h.runTicks(400);
        h.submit(PlayerSlot.ADMIN, new Stop(UnitSet.of(unit)));
        h.runTicks(25);
        double stopped = s.motion().x(i);
        assertThat(stopped).isBetween(100.0, 500.0);
        int page = (int) stopped >> 4;
        publishPage(h, page);
        assertThat(h.runUntil(() -> !s.abstractTravel().has(i), 100)).isTrue();
        h.runTicks(100);
        assertThat(s.motion().x(i)).isBetween(stopped - 6, stopped + 6);
        assertThat(h.queries().unit(unit[0]).state()).isEqualTo(UnitState.IDLE);
    }

    @Test
    void aNewOrderMidMarchReachesTheNewGoal() {
        int[] mates = new int[2];
        SimHarness h = scene(64, mates);
        int[] unit = h.spawn(F0, START, 1, 0);
        int i = Handle.index(unit[0]);
        MatchState s = state(h);
        h.submit(PlayerSlot.ADMIN, Move.replace(UnitSet.of(unit), GOAL));
        assertThat(h.runUntil(() -> s.abstractTravel().active(i), 2_000)).isTrue();
        h.runTicks(400);
        Vec2d other = new Vec2d((PAGES_X - 1) * 16 + 3.5, 3.5);
        h.submit(PlayerSlot.ADMIN, Move.replace(UnitSet.of(unit), other));
        h.runTicks(25);
        publishPage(h, (int) s.motion().x(i) >> 4);
        assertThat(h.runUntil(() -> allIdle(h, unit), 20_000)).isTrue();
        UnitView v = h.queries().unit(unit[0]);
        assertThat(Math.hypot(v.x() - other.x(), v.z() - other.z())).isLessThan(8);
    }

    @Test
    void aUnitWaitingForAPageStillWaitsAcrossARestoreAndArrivesWhenItComes() {
        int[] mates = new int[2];
        SimHarness live = scene(64, mates);
        int goalPage = 30;
        Vec2d goal = new Vec2d(goalPage * 16 + 8.5, 8.5);
        int[] unit = live.spawn(F0, START, 1, 0);
        int i = Handle.index(unit[0]);
        live.submit(PlayerSlot.ADMIN, Move.replace(UnitSet.of(unit), goal));
        assertThat(live.runUntil(() -> state(live).abstractTravel().waiting(i), 20_000))
                .isTrue();
        live.runTicks(50);

        SimHarness restored = restoreOf(live);
        assertThat(restored.stateHash()).isEqualTo(live.stateHash());
        int before = restored.events(PageWanted.class).size();
        restored.runTicks(25);
        assertThat(restored.events(PageWanted.class)
                        .subList(before, restored.events(PageWanted.class).size()))
                .as("the restored waiter's group is ranked again at once")
                .contains(new PageWanted(goalPage, 0, true));
        publishPage(restored, goalPage);
        assertThat(restored.runUntil(() -> allIdle(restored, unit), 2_000)).isTrue();
        UnitView v = restored.queries().unit(unit[0]);
        assertThat(Math.hypot(v.x() - goal.x(), v.z() - goal.z())).isLessThan(2);
    }

    @Test
    void aStaleStretchOfADeadUnitIsNotSavedOrHashedForTheUnitThatReusesItsSlot() {
        int[] mates = new int[2];
        SimHarness live = scene(64, mates);
        int[] unit = live.spawn(F0, START, 1, 0);
        int i = Handle.index(unit[0]);
        MatchState s = state(live);
        live.submit(PlayerSlot.ADMIN, Move.replace(UnitSet.of(unit), GOAL));
        assertThat(live.runUntil(() -> s.abstractTravel().active(i), 2_000)).isTrue();
        live.runTicks(100);
        live.damage(new ExternalDamage(unit[0], ExternalDamage.Kind.HACK, 100_000f, ExternalDamage.SourceKind.NONE));
        live.runTicks(2);
        assertThat(s.entities().isAlive(unit[0])).isFalse();
        int[] fresh = live.spawn(F0, new Vec2d(8.5, 40.5), 1, 0);
        live.runTicks(3);
        assertThat(Handle.index(fresh[0])).as("the slot is reused").isEqualTo(i);
        assertThat(s.abstractTravel().save(i, fresh[0])).isNull();
        SimHarness restored = restoreOf(live);
        assertThat(restored.stateHash()).isEqualTo(live.stateHash());
        live.runTicks(40);
        restored.runTicks(40);
        assertThat(restored.stateHash()).isEqualTo(live.stateHash());
    }

    @Test
    void aSnapshotInTheMiddleOfAnAbstractMarchRestoresToTheSameTrajectory() {
        int[] mates = new int[2];
        SimHarness live = scene(64, mates);
        int[] group = live.spawn(F0, START, 6, 2.0);
        live.submit(PlayerSlot.ADMIN, Move.replace(UnitSet.of(group), GOAL));
        live.runUntil(() -> abstractAny(live, group), 5_000);
        live.runTicks(300);
        assertThat(abstractAny(live, group)).isTrue();
        assertThat(state(live).abstractTravel().noneActive()).isFalse();

        SimHarness restored = restoreOf(live);
        assertThat(restored.stateHash()).isEqualTo(live.stateHash());
        assertThat(state(restored).abstractTravel().noneActive()).isFalse();

        for (int t = 0; t < 4_000 && !allIdle(live, group); t++) {
            live.step();
            restored.step();
            assertThat(restored.stateHash()).as("tick %d", live.tick()).isEqualTo(live.stateHash());
        }
        assertThat(allIdle(live, group)).isTrue();
        assertThat(allIdle(restored, group)).isTrue();
    }
}
