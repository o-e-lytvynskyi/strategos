package dev.strategos.mod.server.net;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.gson.JsonObject;
import dev.strategos.core.content.TechDef;
import dev.strategos.core.content.TemplateCompiler;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.content.UnitTemplate;
import dev.strategos.core.protocol.Grant;
import dev.strategos.core.protocol.Research;
import dev.strategos.core.protocol.SpawnBuilding;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.shared.TerritoryGrid;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.shared.Victory;
import dev.strategos.core.sim.DiplomacySetup;
import dev.strategos.core.sim.MatchRules;
import dev.strategos.core.sim.PlayRules;
import dev.strategos.core.sim.diplomacy.DiplomacyState;
import dev.strategos.core.sim.vision.SharedSight;
import dev.strategos.core.testkit.SimHarness;
import dev.strategos.core.testkit.VoxelFixtures;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** MATCH-11 (M14 T19): an ally's territory is shown at once in a {@code start} match, and only after cartography otherwise. */
class AlliedTerritoryFogTest {
    private static final FactionSlot VIEWER = new FactionSlot(0);
    private static final FactionSlot ALLY = new FactionSlot(1);
    private static final TemplateId MARKET = new TemplateId("strategos:building/market");

    private static TemplateSet cartographyAtOnce() {
        TemplateSet b = TemplateSet.builtin();
        List<TemplateCompiler.Flat> flats = new ArrayList<>();
        for (UnitTemplate t : b.all()) {
            flats.add(new TemplateCompiler.Flat(
                    t.id(), t.netIndex(), b.flattened(t.id()).deepCopy()));
        }
        List<TemplateCompiler.TechFlat> techs = new ArrayList<>();
        for (TechDef t : b.techs()) {
            JsonObject json = t.toJson();
            if (t.id().equals(SharedSight.CARTOGRAPHY)) {
                json.addProperty("time", 1);
                json.remove("requires");
            }
            techs.add(new TemplateCompiler.TechFlat(t.id(), t.netIndex(), json));
        }
        return TemplateCompiler.fromFlattened(flats, techs).set();
    }

    private static SimHarness match(boolean techVision) {
        PlayRules play = new PlayRules(Victory.NONE, false, false, false).withTechVision(techVision);
        SimHarness h = SimHarness.builder()
                .templates(cartographyAtOnce())
                .size(128, 128)
                .yBand(0, 31, 1)
                .factions(2)
                .rules(MatchRules.DEFAULTS.withPlay(play))
                .build();
        h.publishAll(VoxelFixtures.flat(128, 128, 32, 1));
        h.schedule(
                1,
                new DiplomacySetup(
                        DiplomacyState.identity(2).withTeam(ALLY, 0).lockTeams().snapshot()));
        h.spawn(VIEWER, new Vec2d(8, 8), 1, 0);
        h.spawn(ALLY, new Vec2d(110, 110), 1, 0);
        h.runTicks(3);
        return h;
    }

    /** A grid whose far tile (13, 13) belongs to the ally, seen from faction 0. */
    private static boolean allyTileShown(SimHarness h) {
        TerritoryGrid raw = new TerritoryGrid(16, 16);
        raw.set(13 * 16 + 13, (byte) ALLY.value());
        TerritoryGrid shown = Replication.fogTerritory(h.core(), VIEWER, raw);
        return shown.owner(13, 13) == ALLY.value();
    }

    @Test
    void aStartMatchShowsAnAlliesFarTerritoryAtOnce() {
        assertThat(allyTileShown(match(false))).isTrue();
    }

    @Test
    void aTechnologyMatchMasksItUntilCartographyIsResearched() {
        SimHarness h = match(true);
        assertThat(allyTileShown(h)).isFalse();
        for (String resource : List.of("food", "wood", "iron")) {
            h.submit(PlayerSlot.ADMIN, new Grant(VIEWER, resource, 1_000));
        }
        h.submit(PlayerSlot.ADMIN, new SpawnBuilding(MARKET, VIEWER, 30, 30, 0));
        h.runTicks(3);
        int market = h.queries().buildings().getFirst().handle();
        h.submit(new PlayerSlot(0), new Research(market, SharedSight.CARTOGRAPHY));
        h.runTicks(60);
        assertThat(h.queries().researched(VIEWER)).contains(SharedSight.CARTOGRAPHY);
        assertThat(allyTileShown(h)).isTrue();
    }
}
