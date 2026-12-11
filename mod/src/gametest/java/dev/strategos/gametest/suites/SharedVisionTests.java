package dev.strategos.gametest.suites;

import static dev.strategos.gametest.suites.Units.check;
import static dev.strategos.gametest.suites.Units.core;

import com.google.gson.JsonObject;
import dev.strategos.core.content.TechDef;
import dev.strategos.core.content.TemplateCompiler;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.content.UnitTemplate;
import dev.strategos.core.port.MetricsSink;
import dev.strategos.core.protocol.Grant;
import dev.strategos.core.protocol.Research;
import dev.strategos.core.protocol.SpawnBuilding;
import dev.strategos.core.protocol.SpawnUnits;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.TechId;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.sim.ContentSwap;
import dev.strategos.core.sim.DiplomacySetup;
import dev.strategos.core.sim.PlayRules;
import dev.strategos.core.sim.build.BuildingStore;
import dev.strategos.core.sim.diplomacy.DiplomacyState;
import dev.strategos.core.sim.vision.SharedSight;
import dev.strategos.core.testkit.SimHarness;
import dev.strategos.gametest.MatchFixture;
import dev.strategos.gametest.StrategosTest;
import dev.strategos.mod.server.match.MatchOptions;
import dev.strategos.mod.server.match.MatchRuntime;
import dev.strategos.mod.server.match.MatchSource;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.gametest.framework.GameTestHelper;

/**
 * MATCH-11 shared vision by technology in a real server match (M14 T19): in a {@code technology} match two teammates
 * do not see each other's units until one of them has researched cartography at the market, through the real
 * {@code Research} command; then each sees the other's far scout.
 */
public final class SharedVisionTests {
    private static final FactionSlot F0 = new FactionSlot(0);
    private static final FactionSlot F1 = new FactionSlot(1);
    private static final TemplateId MARKET = new TemplateId("strategos:building/market");
    private static final Vec2d OWN = new Vec2d(4, 4);
    private static final Vec2d FAR = new Vec2d(40, 40);

    private SharedVisionTests() {}

    /** The built-in set whose cartography takes a second and needs no Town (the research path is the real one). */
    private static TemplateSet withCartographyAtOnce() {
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

    private static int scoutOf(MatchRuntime rt, FactionSlot faction) {
        int[] handles = core(rt).queries().unitHandlesOf(faction);
        check(handles.length == 1, "faction " + faction.value() + " has " + handles.length + " units");
        return handles[0];
    }

    private static boolean sees(MatchRuntime rt, int viewer, int handle) {
        var vision = core(rt).vision();
        check(vision != null, "no vision");
        return vision.visibility(viewer).isVisible(handle);
    }

    /** MATCH-11.2: an ally's far scout is invisible until cartography is researched at the market, then it is. */
    @StrategosTest(arena = "arena_flat_48", timeoutTicks = 800)
    public static void onlyAfterTechnology(GameTestHelper h) {
        var options = new MatchOptions(
                SimHarness.DEFAULT_SEED,
                2,
                false,
                MatchSource.GAMETEST,
                null,
                MetricsSink.none(),
                Math.floor(h.getBounds().minY) + 1,
                null,
                PlayRules.DEFAULTS.withTechVision(true));
        MatchRuntime rt = MatchFixture.create(h, options);
        rt.initializeDiplomacy(new DiplomacySetup(
                DiplomacyState.identity(2).withTeam(F1, 0).lockTeams().snapshot()));
        rt.queueSwap(new ContentSwap(withCartographyAtOnce()));
        rt.submit(PlayerSlot.ADMIN, new SpawnUnits(TemplateSet.DEBUG_WALKER, F0, OWN, 1, 0));
        rt.submit(PlayerSlot.ADMIN, new SpawnUnits(TemplateSet.DEBUG_WALKER, F1, FAR, 1, 0));
        for (String resource : List.of("food", "wood", "iron")) {
            rt.submit(PlayerSlot.ADMIN, new Grant(F0, resource, 1_000));
        }
        rt.submit(PlayerSlot.ADMIN, new SpawnBuilding(MARKET, F0, 1, 12, 0));
        int[] market = new int[1];
        h.startSequence()
                .thenWaitUntil(() -> {
                    int own = scoutOf(rt, F0);
                    int far = scoutOf(rt, F1);
                    check(sees(rt, 0, own), "faction 0 does not see its own scout");
                    check(sees(rt, 1, far), "faction 1 does not see its own scout");
                    check(
                            core(rt).queries().buildings().stream()
                                    .anyMatch(b -> b.template().equals(MARKET) && b.state() == BuildingStore.COMPLETE),
                            "the market is not up");
                })
                .thenExecuteAfter(10, () -> {
                    check(!sees(rt, 0, scoutOf(rt, F1)), "before cartography faction 0 sees its ally's scout");
                    check(!sees(rt, 1, scoutOf(rt, F0)), "before cartography faction 1 sees its ally's scout");
                    market[0] = core(rt).queries().buildings().stream()
                            .filter(b -> b.template().equals(MARKET))
                            .findFirst()
                            .orElseThrow()
                            .handle();
                    rt.submit(new PlayerSlot(0), new Research(market[0], SharedSight.CARTOGRAPHY));
                })
                .thenWaitUntil(() -> check(
                        core(rt).queries().researched(F0).contains(new TechId(SharedSight.CARTOGRAPHY.value())),
                        "cartography is not researched yet at market " + Handle.toString(market[0])))
                .thenExecuteAfter(5, () -> {
                    check(sees(rt, 0, scoutOf(rt, F1)), "after cartography faction 0 does not see its ally's scout");
                    check(sees(rt, 1, scoutOf(rt, F0)), "after cartography faction 1 does not see its ally's scout");
                })
                .thenSucceed();
    }
}
