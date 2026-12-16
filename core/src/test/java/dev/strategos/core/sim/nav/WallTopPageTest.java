package dev.strategos.core.sim.nav;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.content.Blueprint;
import dev.strategos.core.content.Footprint;
import dev.strategos.core.content.PlaceholderBlueprints;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.SpawnBuilding;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.shared.Victory;
import dev.strategos.core.sim.CorePorts;
import dev.strategos.core.sim.KernelAccess;
import dev.strategos.core.sim.MatchBounds;
import dev.strategos.core.sim.MatchCore;
import dev.strategos.core.sim.MatchRules;
import dev.strategos.core.sim.MatchState;
import dev.strategos.core.sim.PlayRules;
import dev.strategos.core.sim.TerrainPage;
import dev.strategos.core.sim.build.BuildingLife;
import dev.strategos.core.sim.build.BuildingStore;
import dev.strategos.core.sim.build.Construction;
import dev.strategos.core.sim.build.WallTops;
import dev.strategos.core.sim.civ.RuleCatalogue;
import dev.strategos.core.sim.space.ChunkMask;
import dev.strategos.core.testkit.SimHarness;
import dev.strategos.core.testkit.VoxelFixtures;
import dev.strategos.core.testkit.VoxelWorld;
import java.util.List;
import java.util.Objects;
import org.junit.jupiter.api.Test;

/**
 * BLD-14 in L1 (M14 spec §2.3): a footprint column the overlay gives a walkable top has no terrain surface and one
 * infantry surface at the top's height; a tower's stair is columns whose tops rise a block each, which the ordinary
 * link rule joins to the ground and to the wall's top; a footprint with no top, a large body and a column that is
 * full of terrain are as before.
 */
class WallTopPageTest {
    private static final PageCoord ORIGIN = new PageCoord(0, 0);
    private static final int GROUND = 2; // blocks of solid ground: the floor is at y 2

    private static SurfacePage build(VoxelWorld w, NavOverlay overlay, MobilityClass mobility) {
        return new PageBuilder(mobility).build(w.slice(ORIGIN), overlay, ORIGIN);
    }

    private static SurfacePage infantry(NavOverlay overlay) {
        return build(VoxelFixtures.flat(16, 16, 16, GROUND), overlay, MobilityClass.INFANTRY);
    }

    private static int only(SurfacePage page, int x, int z) {
        int column = SurfacePage.column(x, z);
        assertThat(page.count(column)).as("surfaces in column %d, %d", x, z).isEqualTo(1);
        return page.surface(column, 0);
    }

    @Test
    void aWallColumnHasNoGroundAndATopFourBlocksUp() {
        NavOverlay overlay = NavOverlay.builder()
                .block(5, 5)
                .top(5, 5, GROUND + 4)
                .block(6, 5)
                .top(6, 5, GROUND + 4)
                .build();

        SurfacePage page = infantry(overlay);

        int top = only(page, 5, 5);
        assertThat(Surface.floor(top)).as("ground 2 + wall 4").isEqualTo(6 * 16);
        assertThat(Surface.kind(top)).isEqualTo(Surface.GROUND);
        assertThat(Surface.headroom(top)).isEqualTo(64);
        assertThat(Surface.linked(top, Dir.E)).as("along the wall's top").isTrue();
        assertThat(Surface.linked(top, Dir.W))
                .as("the ground beside is four blocks below")
                .isFalse();
        assertThat(Surface.linked(only(page, 4, 5), Dir.E))
                .as("and cannot climb it")
                .isFalse();
    }

    @Test
    void aFootprintWithoutATopIsAsBefore() {
        NavOverlay plain = NavOverlay.builder().block(5, 5).build();
        NavOverlay withOther = NavOverlay.builder().block(5, 5).top(9, 9, 6).build(); // a top over an open column

        SurfacePage page = infantry(plain);

        assertThat(page.count(SurfacePage.column(5, 5))).isZero();
        assertThat(infantry(withOther).count(SurfacePage.column(5, 5))).isZero();
        assertThat(page.surfaceCount()).isEqualTo(255);
    }

    @Test
    void largeBodiesNeverSeeATop() {
        NavOverlay overlay =
                NavOverlay.builder().block(8, 8).top(8, 8, GROUND + 4).build();

        SurfacePage large = build(VoxelFixtures.flat(16, 16, 16, GROUND), overlay, MobilityClass.LARGE);

        assertThat(large.count(SurfacePage.column(8, 8))).isZero();
        assertThat(overlay.hasTops()).isTrue();
    }

    @Test
    void aFullColumnKeepsItsTerrainLayersAndAFootprintColumnHoldsOnlyTops() {
        VoxelWorld w = VoxelFixtures.flat(16, 16, 16, 1);
        for (int storey = 1; storey <= 3; storey++) { // 4 floors in column (2, 2) and in (5, 5)
            for (int[] c : new int[][] {{2, 2}, {5, 5}}) {
                w.set(c[0], storey * 4, c[1], VoxelFixtures.SOLID);
            }
        }
        NavOverlay overlay =
                NavOverlay.builder().block(5, 5).top(5, 5, 9).top(5, 5, 7).build();

        SurfacePage page = build(w, overlay, MobilityClass.INFANTRY);

        assertThat(page.count(SurfacePage.column(2, 2)))
                .as("four terrain floors, none lost")
                .isEqualTo(SurfacePage.MAX_LAYERS);
        assertThat(page.overflow()).isZero();
        SurfacePage plain = build(w, NavOverlay.builder().block(5, 5).build(), MobilityClass.INFANTRY);
        assertThat(plain.count(SurfacePage.column(5, 5))).isZero();
        assertThat(page.count(SurfacePage.column(5, 5)))
                .as("the footprint column holds its two tops, upper first")
                .isEqualTo(2);
        assertThat(Surface.floor(page.surface(SurfacePage.column(5, 5), 0))).isEqualTo(9 * 16);
        assertThat(Surface.floor(page.surface(SurfacePage.column(5, 5), 1))).isEqualTo(7 * 16);
    }

    @Test
    void aTowersStairJoinsTheGroundToTheWallTop() {
        int base = GROUND - 1; // baseY is the ground's top block, so doorway base + 1 equals the standing ground
        // the doorway (5, 4) at base + 1 (= GROUND), stair (5, 5) at base + 2 and (6, 5) at base + 3, walk at base + 4
        NavOverlay.Builder b = NavOverlay.builder();
        b.block(5, 4).top(5, 4, base + 1);
        b.block(5, 5).top(5, 5, base + 2);
        b.block(6, 5).top(6, 5, base + 3);
        for (int x : new int[] {5, 6, 7, 8}) {
            for (int z : new int[] {5, 6}) {
                if (!(z == 5 && (x == 5 || x == 6))) {
                    b.block(x, z).top(x, z, base + 4);
                }
            }
        }
        SurfacePage page = infantry(b.build());

        int ground = only(page, 5, 3);
        int door = only(page, 5, 4);
        assertThat(Surface.floor(door)).isEqualTo(Surface.floor(ground));
        assertThat(Surface.linked(ground, Dir.S)).as("ground to the doorway").isTrue();
        assertThat(Surface.linked(door, Dir.N)).isTrue();
        int shaft = only(page, 5, 5);
        assertThat(Surface.floor(shaft)).isEqualTo((base + 2) * 16);
        assertThat(Surface.linked(door, Dir.S)).as("the doorway to the shaft").isTrue();
        assertThat(Surface.linked(shaft, Dir.N)).as("back to the doorway").isTrue();
        int step3 = only(page, 6, 5);
        assertThat(Surface.floor(step3)).isEqualTo((base + 3) * 16);
        assertThat(Surface.linked(shaft, Dir.E)).isTrue();
        assertThat(Surface.linked(step3, Dir.W)).as("back down the stair").isTrue();
        int top = only(page, 6, 6);
        assertThat(Surface.floor(top)).isEqualTo((base + 4) * 16);
        assertThat(Surface.linked(step3, Dir.S))
                .as("the last step onto the wall's top")
                .isTrue();
        assertThat(Surface.linked(top, Dir.N))
                .as("down from the wall's top onto the stair")
                .isTrue();
        assertThat(Surface.linked(shaft, Dir.S))
                .as("no shortcut from the second step to the top")
                .isFalse();
    }

    @Test
    void aSpawnedStoneTowerPutsOneSurfaceOnEachStairCellAndMatchesItsRealBlocks() {
        SimHarness h =
                SimHarness.builder().size(32, 32).yBand(0, 31, 1).factions(2).build();
        h.publishAll(VoxelFixtures.flat(32, 32, 32, 1));
        h.step();
        TemplateId tower = new TemplateId("strategos:building/stone_tower");
        h.submit(PlayerSlot.ADMIN, new SpawnBuilding(tower, new FactionSlot(0), 8, 8, 0));
        h.runTicks(10);

        MatchState s = KernelAccess.state(h.core());
        // doorway (9, 8) +1, stair (9, 9) +2 and (10, 9) +3, walk on (8, 9..10), (9..10, 10), (11, 9..10) at +4
        assertThat(s.surfaces().count(9, 8)).isEqualTo(1);
        assertThat(s.surfaces().absFloor(9, 8, 0)).isEqualTo(16);
        assertThat(s.surfaces().count(9, 9))
                .as("first stair step holds one surface")
                .isEqualTo(1);
        assertThat(s.surfaces().absFloor(9, 9, 0)).isEqualTo(2 * 16);
        assertThat(s.surfaces().count(10, 9))
                .as("second stair step holds one surface")
                .isEqualTo(1);
        assertThat(s.surfaces().absFloor(10, 9, 0)).isEqualTo(3 * 16);
        for (int[] c : new int[][] {{8, 9}, {8, 10}, {9, 10}, {10, 10}, {11, 9}, {11, 10}}) {
            assertThat(s.surfaces().count(c[0], c[1]))
                    .as("walk cell (%d, %d)", c[0], c[1])
                    .isEqualTo(1);
            assertThat(s.surfaces().absFloor(c[0], c[1], 0)).isEqualTo(4 * 16);
        }

        Blueprint towerBp = PlaceholderBlueprints.stoneTower();
        assertThat(blockAt(towerBp, 1, 1, 1)).isNotNegative(); // stair step 1
        assertThat(blockAt(towerBp, 1, 2, 1)).isEqualTo(-1); // stairwell headroom
        assertThat(blockAt(towerBp, 1, 3, 1)).isEqualTo(-1);
        assertThat(blockAt(towerBp, 2, 1, 1)).isNotNegative(); // stair step 2
        assertThat(blockAt(towerBp, 2, 2, 1)).isNotNegative();
        assertThat(blockAt(towerBp, 2, 3, 1)).isEqualTo(-1); // stairwell headroom
        assertThat(blockAt(towerBp, 1, 3, 2)).isEqualTo(2); // walk floor through shaft
        assertThat(blockAt(towerBp, 2, 3, 2)).isEqualTo(2);
        for (int x : new int[] {0, 3}) {
            for (int z : new int[] {1, 2}) {
                assertThat(blockAt(towerBp, x, 3, z)).isNotNegative(); // side walk floor
                assertThat(blockAt(towerBp, x, 4, z)).isEqualTo(-1); // side opening
                assertThat(blockAt(towerBp, x, 5, z)).isEqualTo(-1);
            }
        }
        Blueprint gateBp = PlaceholderBlueprints.stoneWallGate();
        for (int x : new int[] {1, 2}) {
            for (int z : new int[] {0, 1}) {
                for (int y = 0; y <= 2; y++) {
                    assertThat(blockAt(gateBp, x, y, z)).isEqualTo(3); // bars
                }
                assertThat(blockAt(gateBp, x, 3, z)).isEqualTo(2); // lintel cap
            }
        }
    }

    private static int blockAt(Blueprint b, int x, int y, int z) {
        for (int k = 0; k < b.count(); k++) {
            if (b.x(k) == x && b.y(k) == y && b.z(k) == z) {
                return b.state(k);
            }
        }
        return -1;
    }

    @Test
    void aTopOutsideTheBandIsLeftOut() {
        NavOverlay overlay = NavOverlay.builder().block(5, 5).top(5, 5, 300).build();

        assertThat(infantry(overlay).count(SurfacePage.column(5, 5)))
                .as("a floor past the packed range")
                .isZero();
    }

    @Test
    void theFootprintOverlayKeepsTopsPerColumnAndCopiesThem() {
        FootprintOverlay o = new FootprintOverlay(2, 2);
        o.block(5, 5);
        o.raiseTop(5, 5, 6);
        o.raiseTop(5, 5, 4);
        o.raiseTop(5, 5, 6);
        o.raiseTop(5, 5, 5); // a third: the two upper stay

        PageCoord page = new PageCoord(0, 0);
        NavOverlay of = o.of(page);
        assertThat(of.top(page, SurfacePage.column(5, 5), 0)).isEqualTo(6);
        assertThat(of.top(page, SurfacePage.column(5, 5), 1)).isEqualTo(5);
        assertThat(o.topAt(5, 5, 6 * 16)).isTrue();
        assertThat(o.topAt(5, 5, 4 * 16)).as("dropped for want of a slot").isFalse();
        assertThat(o.copy().topAt(5, 5, 5 * 16)).isTrue();

        assertThat(o.lowerTop(5, 5, 6)).isTrue();
        assertThat(o.lowerTop(5, 5, 6))
                .as("removing an absent top reports false")
                .isFalse();
        assertThat(o.lowerTop(5, 5, 5)).isTrue();
        assertThat(o.of(page).hasTops()).isFalse();
        assertThat(o.copy().topAt(5, 5, 5 * 16)).isFalse();
    }

    @Test
    void foundationChecksSlopeOnlyWithSightOrLegacyRulesUntilCommit() {
        var templates = TemplateSet.builtin();
        var h = SimHarness.builder()
                .templates(templates)
                .size(32, 32)
                .yBand(0, 31, 1)
                .build();
        var world = VoxelFixtures.flat(32, 32, 32, 1);
        world.fill(10, 1, 5, 11, 1, 8, VoxelFixtures.SOLID);
        h.publishAll(world);
        h.step();
        var snapshot = h.core().snapshot();
        var segment = h.core().journal().segments().getLast();
        int wall = Objects.requireNonNull(templates.byId(new TemplateId("strategos:building/stone_wall")))
                .netIndex();
        var at = Footprint.of(Objects.requireNonNull(templates.blueprint(wall)), 8, 6, 0);
        for (boolean legacy : List.of(false, true)) {
            for (boolean visible : List.of(false, true)) {
                var core = MatchCore.restoreReplay(
                        snapshot, templates, RuleCatalogue.DEFAULT, CorePorts.of(() -> 0L), segment::slice, legacy);
                var state = KernelAccess.state(core);
                var grid = Objects.requireNonNull(core.vision()).grid(0);
                if (visible) grid.revealAll();
                var cost = new long[state.config().rules().economy().size()];
                int site = BuildingLife.placeFoundation(state, wall, 0, at, 1, cost);
                assertThat(state.buildings().state(site)).isEqualTo(BuildingStore.FOUNDATION);
                assertThat(state.buildings().sloped(site)).isEqualTo(visible || legacy);
                if (legacy) {
                    // Model a foundation recorded flat before the terrain changed. M14 kept that decision.
                    state.buildings().setSloped(site, false);
                    assertThat(Construction.commit(state, site)).isTrue();
                    assertThat(state.buildings().state(site)).isEqualTo(BuildingStore.CONSTRUCTING);
                    assertThat(state.buildings().sloped(site)).isFalse();
                }
                if (!visible && !legacy) {
                    assertThat(Construction.commit(state, site)).isTrue();
                    assertThat(state.buildings().state(site)).isEqualTo(BuildingStore.FOUNDATION);
                    assertThat(state.buildings().sloped(site)).isFalse();
                    grid.revealAll();
                    assertThat(Construction.commit(state, site)).isTrue();
                    assertThat(state.buildings().state(site)).isEqualTo(BuildingStore.CONSTRUCTING);
                    assertThat(state.buildings().sloped(site)).isTrue();
                }
            }
        }
    }

    @Test
    void aSlopedWallGetsNoWalkableTopWhileAFlatOneDoes() {
        SimHarness h =
                SimHarness.builder().size(32, 32).yBand(0, 31, 1).factions(2).build();
        VoxelWorld w = VoxelFixtures.flat(32, 32, 32, 1);
        for (int x = 10; x < 12; x++) {
            for (int z = 5; z < 9; z++) {
                w.set(x, 1, z, VoxelFixtures.SOLID); // one-block step across the 4-block run x=8..11
            }
        }
        h.publishAll(w);
        h.step();
        TemplateId wall = new TemplateId("strategos:building/stone_wall");
        FactionSlot own = new FactionSlot(0);
        h.submit(PlayerSlot.ADMIN, new SpawnBuilding(wall, own, 8, 6, 0)); // sloped: x=8..9 at y=1, x=10..11 at y=2
        h.submit(PlayerSlot.ADMIN, new SpawnBuilding(wall, own, 8, 12, 0)); // flat: x=8..11 all at y=1
        h.runTicks(10);

        MatchState s = KernelAccess.state(h.core());
        assertThat(s.surfaces().count(8, 6))
                .as("sloped wall keeps no walkable top")
                .isZero();
        assertThat(s.surfaces().count(11, 6)).isZero();
        assertThat(s.surfaces().count(8, 12))
                .as("flat wall gets its walkable top")
                .isEqualTo(1);
        assertThat(s.surfaces().absFloor(8, 12, 0)).isEqualTo(4 * 16);
    }

    @Test
    void everyStonePieceWalkCellHasSolidFloorBelowAndInfantryHeadroomAbove() {
        int headroom = (MobilityClass.INFANTRY.clearance() + 15) / 16;
        List<Object[]> pieces = List.of(
                new Object[] {new TemplateId("strategos:building/stone_wall"), PlaceholderBlueprints.stoneWall(), 8, -1
                },
                new Object[] {
                    new TemplateId("strategos:building/stone_wall_gate"), PlaceholderBlueprints.stoneWallGate(), 8, -1
                },
                new Object[] {
                    new TemplateId("strategos:building/stone_wall_gate"),
                    PlaceholderBlueprints.stoneWallGate(),
                    8,
                    3 // gate open: bars removed
                },
                new Object[] {
                    new TemplateId("strategos:building/stone_tower"), PlaceholderBlueprints.stoneTower(), 9, -1
                });
        for (Object[] piece : pieces) {
            TemplateId id = (TemplateId) piece[0];
            Blueprint bp = (Blueprint) piece[1];
            int expectedCells = (Integer) piece[2];
            int removedState = (Integer) piece[3];

            SimHarness h = SimHarness.builder()
                    .size(32, 32)
                    .yBand(0, 31, 1)
                    .factions(2)
                    .build();
            h.publishAll(VoxelFixtures.flat(32, 32, 32, 1));
            h.step();
            h.submit(PlayerSlot.ADMIN, new SpawnBuilding(id, new FactionSlot(0), 8, 8, 0));
            h.runTicks(10);

            MatchState s = KernelAccess.state(h.core());
            int handle = s.buildings().handles()[0];
            Footprint at = s.footprintOf(handle);
            int baseY = s.buildings().baseY(handle);
            int minY = s.config().bounds().minY();
            int cells = 0;
            for (int cell : at.columns(bp)) {
                int wx = cell >>> 16;
                int wz = cell & 0xFFFF;
                int count = s.surfaces().count(wx, wz);
                if (count == 0) {
                    continue;
                }
                assertThat(count).isEqualTo(1);
                int floor = s.surfaces().absFloor(wx, wz, 0);
                assertThat(s.topAt(wx, wz, floor)).isTrue();
                int lx = wx - at.anchorX();
                int lz = wz - at.anchorZ();
                int fy = minY + floor / 16 - baseY;
                int under = blockAt(bp, lx, fy - 1, lz);
                assertThat(under)
                        .as("%s (%d, %d) floor y=%d has solid block directly below", id.value(), lx, lz, fy)
                        .isNotNegative();
                if (removedState >= 0) {
                    assertThat(under)
                            .as("%s (%d, %d) floor support does not depend on removed bars", id.value(), lx, lz)
                            .isNotEqualTo(removedState);
                }
                for (int dy = 0; dy < headroom; dy++) {
                    int above = blockAt(bp, lx, fy + dy, lz);
                    if (removedState >= 0 && above == removedState) {
                        above = -1;
                    }
                    assertThat(above)
                            .as("%s (%d, %d) air at headroom y=%d", id.value(), lx, lz, fy + dy)
                            .isEqualTo(-1);
                }
                cells++;
            }
            assertThat(cells).as("walkable cells for %s", id.value()).isEqualTo(expectedCells);
        }
    }

    @Test
    void anInstantBuildOnANonResidentPageIsNotMarkedSlopedAndGetsItsTopWhenPublished() {
        int pages = 9; // 81 pages > MIN_RESIDENT_PAGES (64), so oldest pages evict cheaply
        int size = pages * 16;
        MatchBounds bounds = new MatchBounds(size, size, 0, 16, 1.0, ChunkMask.full(pages, pages));
        MatchRules rules = MatchRules.DEFAULTS
                .withPlay(new PlayRules(Victory.NONE, false, true, false))
                .withResidentPages(MatchRules.MIN_RESIDENT_PAGES);
        SimHarness h = SimHarness.builder().bounds(bounds).rules(rules).build();
        VoxelWorld w = VoxelFixtures.flat(size, size, 16, 1);
        h.publishAll(w);
        h.runTicks(3);
        MatchState s = KernelAccess.state(h.core());
        assertThat(s.surfaces().resident(0, 0)).as("oldest page evicted").isFalse();

        h.submit(
                PlayerSlot.ADMIN,
                new SpawnBuilding(new TemplateId("strategos:building/stone_wall"), new FactionSlot(0), 4, 4, 0));
        h.runTicks(2);
        int wall = s.buildings().handles()[0];
        assertThat(s.buildings().sloped(wall))
                .as("non-resident page does not mark an instant build sloped")
                .isFalse();
        assertThat(WallTops.isFlat(s, s.blueprintOf(wall), s.footprintOf(wall))).isTrue();

        h.publish(TerrainPage.build(
                new PageCoord(0, 0), w.slice(new PageCoord(0, 0)), new PageBuilder(MobilityClass.INFANTRY)));
        h.runTicks(2);
        assertThat(s.surfaces().count(4, 4)).isEqualTo(1);
        assertThat(s.surfaces().absFloor(4, 4, 0)).isEqualTo(4 * 16);
    }
}
