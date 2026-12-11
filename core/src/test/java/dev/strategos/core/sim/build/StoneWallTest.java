package dev.strategos.core.sim.build;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.gson.JsonObject;
import dev.strategos.core.content.TechDef;
import dev.strategos.core.content.TemplateCompiler;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.content.UnitTemplate;
import dev.strategos.core.protocol.CommandOutcome;
import dev.strategos.core.protocol.Grant;
import dev.strategos.core.protocol.PlaceWall;
import dev.strategos.core.protocol.RejectReason;
import dev.strategos.core.protocol.SpawnBuilding;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.TechId;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.sim.CommandResult;
import dev.strategos.core.sim.KernelAccess;
import dev.strategos.core.sim.MatchState;
import dev.strategos.core.testkit.SimHarness;
import dev.strategos.core.testkit.VoxelFixtures;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * BLD-14 in L1 (M14 spec §2.3): the stone wall is a Town build; a line of it has a tower at both ends and every 12
 * blocks, each paid for as the tower template, centred on the two-thick wall; the stone gate stands over four columns
 * and says its door block and height; a palisade line has no towers and its gate keeps two columns and two layers.
 */
class StoneWallTest {
    static final TemplateId CENTRE = new TemplateId("strategos:building/civic_centre");
    static final TemplateId WALL = new TemplateId("strategos:building/stone_wall");
    static final TemplateId STONE_GATE = new TemplateId("strategos:building/stone_wall_gate");
    static final TemplateId TOWER = new TemplateId("strategos:building/stone_tower");
    static final TemplateId PALISADE = new TemplateId("strategos:building/palisade");
    static final TemplateId PALISADE_GATE = new TemplateId("strategos:building/palisade_gate");
    static final PlayerSlot P0 = new PlayerSlot(0);

    final SimHarness h =
            SimHarness.builder().size(320, 160).yBand(0, 31, 1).factions(2).build();
    final MatchState s;

    StoneWallTest() {
        h.publishAll(VoxelFixtures.flat(320, 160, 32, 1));
        h.submit(PlayerSlot.ADMIN, new SpawnBuilding(CENTRE, new FactionSlot(0), 40, 70, 0)); // land to x 101
        h.step();
        h.step();
        s = KernelAccess.state(h.core());
        for (String r : List.of("wood", "stone", "iron", "food")) {
            h.submit(PlayerSlot.ADMIN, new Grant(new FactionSlot(0), r, 5_000));
        }
        h.step();
    }

    void town() {
        s.progress().complete(0, new TechId("strategos:phase_town"));
        dev.strategos.core.sim.prod.Techs.reapply(s, null);
    }

    CommandResult wall(TemplateId template, int x1, int z1, int x2, int z2, List<Integer> gates) {
        h.submit(P0, new PlaceWall(template, x1, z1, x2, z2, gates, UnitSet.of()));
        h.step();
        return h.results().get(h.results().size() - 1);
    }

    /** The foundations laid, in order: template id, corner x, corner z. */
    List<Object[]> laid() {
        List<Object[]> out = new ArrayList<>();
        for (int handle : s.buildings().handles()) {
            String id =
                    s.templates().byIndex(s.buildings().template(handle)).id().value();
            if (id.contains("wall") || id.contains("palisade") || id.contains("stone_tower")) {
                var at = s.footprintOf(handle);
                out.add(new Object[] {id.substring(id.indexOf('/') + 1), at.anchorX(), at.anchorZ()});
            }
        }
        return out;
    }

    @Test
    void theStoneWallIsATownBuild() {
        CommandResult refused = wall(WALL, 60, 90, 75, 90, List.of());
        assertThat(refused.outcome()).isEqualTo(CommandOutcome.REJECTED);
        assertThat(refused.firstReason()).isEqualTo(RejectReason.REQUIREMENTS);
        assertThat(laid()).isEmpty();
        town();
        assertThat(wall(WALL, 60, 90, 75, 90, List.of()).outcome()).isEqualTo(CommandOutcome.ACCEPTED);
    }

    @Test
    void aLineHasTowersAtBothEndsAndEveryTwelveBlocksAndTheyAreCentredOnTheWall() {
        town();
        CommandResult result = wall(WALL, 44, 90, 91, 90, List.of(1)); // 12 segments, the second a gate
        assertThat(result.outcome()).isEqualTo(CommandOutcome.ACCEPTED);
        assertThat(result.accepted()).isEqualTo(12);
        List<Object[]> laid = laid();
        assertThat(laid)
                .extracting(f -> f[0])
                .containsExactly(
                        "stone_tower",
                        "stone_wall_gate",
                        "stone_wall",
                        "stone_tower",
                        "stone_wall",
                        "stone_wall",
                        "stone_tower",
                        "stone_wall",
                        "stone_wall",
                        "stone_tower",
                        "stone_wall",
                        "stone_tower");
        assertThat(laid).extracting(f -> f[1]).containsExactly(44, 48, 52, 56, 60, 64, 68, 72, 76, 80, 84, 88);
        assertThat(laid)
                .extracting(f -> f[2])
                .as("a tower, two wider than the wall, a block back across the run")
                .containsExactly(89, 90, 90, 89, 90, 90, 89, 90, 90, 89, 90, 89);
    }

    @Test
    void theTowersArePaidForAsTheTowerTemplate() {
        town();
        long stone = s.treasury().stock(0, 2);
        long wood = s.treasury().stock(0, 1);
        wall(WALL, 50, 90, 53, 90, List.of()); // one segment: a tower and nothing else
        assertThat(laid()).extracting(f -> f[0]).containsExactly("stone_tower");
        assertThat(stone - s.treasury().stock(0, 2)).isEqualTo(120_000L);
        assertThat(wood - s.treasury().stock(0, 1)).isEqualTo(20_000L);
    }

    @Test
    void aPalisadeLineKeepsItsPlainSegments() {
        wall(PALISADE, 44, 90, 91, 90, List.of(2));
        assertThat(laid())
                .extracting(f -> f[0])
                .hasSize(12)
                .containsOnly("palisade", "palisade_gate")
                .filteredOn("palisade_gate"::equals)
                .hasSize(1);
        assertThat(laid()).extracting(f -> f[2]).containsOnly(90);
    }

    @Test
    void theGateTemplatesSayTheirDoorBlockAndHeight() {
        TemplateSet set = s.templates();
        assertThat(set.valuePaths().byPath(WallGates.GATE_LAYERS)).isNotNull();
        int stone = set.byId(STONE_GATE).netIndex();
        int fence = set.byId(PALISADE_GATE).netIndex();
        assertThat(set.value(
                        stone, set.valuePaths().byPath(WallGates.GATE_LAYERS).id()))
                .isEqualTo(3);
        assertThat(set.text(stone, set.tokenPaths().byPath(WallGates.GATE_BLOCK).id()))
                .isEqualTo("minecraft:iron_bars");
        assertThat(set.value(
                        fence, set.valuePaths().byPath(WallGates.GATE_LAYERS).id()))
                .as("the palisade gate sets neither: fence gates, two layers")
                .isNaN();
        assertThat(set.text(fence, set.tokenPaths().byPath(WallGates.GATE_BLOCK).id()))
                .isNull();
    }

    @Test
    void aFinishedStoneGateStandsOverFourColumnsAndAPalisadeGateOverTwo() {
        h.submit(PlayerSlot.ADMIN, new SpawnBuilding(STONE_GATE, new FactionSlot(0), 40, 100, 0));
        h.submit(PlayerSlot.ADMIN, new SpawnBuilding(PALISADE_GATE, new FactionSlot(0), 40, 120, 0));
        h.step();
        var doors = h.queries().gateDoors();
        assertThat(doors).hasSize(2);
        var stone = doors.get(0);
        assertThat(stone.layers()).isEqualTo(3);
        assertThat(stone.block()).isEqualTo("minecraft:iron_bars");
        assertThat(stone.columns()).containsExactly(41 << 16 | 100, 41 << 16 | 101, 42 << 16 | 100, 42 << 16 | 101);
        var fence = doors.get(1);
        assertThat(fence.layers()).isEqualTo(GateDoor.DEFAULT_LAYERS);
        assertThat(fence.block()).isEmpty();
        assertThat(fence.columns()).containsExactly(41 << 16 | 120, 42 << 16 | 120);
        assertThat(s.play().gates().count()).isEqualTo(2);
    }

    /** The built-in set with {@code listed} on the worker's build list, so a Village faction may lay them. */
    private static TemplateSet listing(List<TemplateId> listed) {
        TemplateSet b = TemplateSet.builtin();
        List<TemplateCompiler.Flat> flats = new ArrayList<>();
        for (UnitTemplate t : b.all()) {
            JsonObject json = b.flattened(t.id()).deepCopy();
            if (t.id().equals(TemplateSet.WORKER)) {
                JsonObject builder = json.getAsJsonObject("Builder");
                StringBuilder list = new StringBuilder(builder.get("buildings").getAsString());
                for (TemplateId id : listed) {
                    list.append(' ').append(id.value());
                }
                builder.addProperty("buildings", list.toString());
            }
            flats.add(new TemplateCompiler.Flat(t.id(), t.netIndex(), json));
        }
        List<TemplateCompiler.TechFlat> techs = new ArrayList<>();
        for (TechDef t : b.techs()) {
            techs.add(new TemplateCompiler.TechFlat(t.id(), t.netIndex(), t.toJson()));
        }
        return TemplateCompiler.fromFlattened(flats, techs).set();
    }

    private CommandResult lineWith(List<TemplateId> listed) {
        SimHarness own = SimHarness.builder()
                .size(320, 160)
                .yBand(0, 31, 1)
                .factions(2)
                .templates(listing(listed))
                .build();
        own.publishAll(VoxelFixtures.flat(320, 160, 32, 1));
        own.submit(PlayerSlot.ADMIN, new SpawnBuilding(CENTRE, new FactionSlot(0), 40, 70, 0));
        own.step();
        own.step();
        for (String r : List.of("wood", "stone", "iron", "food")) {
            own.submit(PlayerSlot.ADMIN, new Grant(new FactionSlot(0), r, 5_000));
        }
        own.step();
        own.submit(P0, new PlaceWall(WALL, 44, 90, 91, 90, List.of(), UnitSet.of()));
        own.step();
        return own.results().get(own.results().size() - 1);
    }

    /** A wall whose tower is not on the builder's list is a requirement, as the wall's own listing is. */
    @Test
    void anUnlistedTowerIsRefusedAsARequirementAndPaysNothing() {
        CommandResult refused = lineWith(List.of(WALL, STONE_GATE));
        assertThat(refused.outcome()).isEqualTo(CommandOutcome.REJECTED);
        assertThat(refused.firstReason()).isEqualTo(RejectReason.REQUIREMENTS);
        assertThat(refused.accepted()).isZero();
        assertThat(lineWith(List.of(WALL, STONE_GATE, TOWER)).outcome()).isEqualTo(CommandOutcome.ACCEPTED);
    }
}
