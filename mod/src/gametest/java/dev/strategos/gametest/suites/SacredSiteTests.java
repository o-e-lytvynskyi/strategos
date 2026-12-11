package dev.strategos.gametest.suites;

import static dev.strategos.gametest.suites.Units.check;
import static dev.strategos.gametest.suites.Units.core;

import dev.strategos.core.content.MapObject;
import dev.strategos.core.content.MapPopulation;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.Resign;
import dev.strategos.core.protocol.RuleChange;
import dev.strategos.core.protocol.SpawnSites;
import dev.strategos.core.protocol.SpawnUnits;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.shared.Victory;
import dev.strategos.core.sim.DiplomacySetup;
import dev.strategos.core.sim.MatchLifecycle;
import dev.strategos.core.sim.PlayRules;
import dev.strategos.core.sim.WorldEffect;
import dev.strategos.core.sim.diplomacy.DiplomacyState;
import dev.strategos.core.sim.victory.SiteRules;
import dev.strategos.core.sim.victory.VictoryRules;
import dev.strategos.core.testkit.SimHarness;
import dev.strategos.gametest.MatchFixture;
import dev.strategos.gametest.StrategosTest;
import dev.strategos.mod.StrategosServer;
import dev.strategos.mod.server.match.MatchOptions;
import dev.strategos.mod.server.match.MatchRuntime;
import dev.strategos.mod.server.match.MatchSpace;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * MATCH-15 sacred sites in a real server match (M14 T13): the iron pad and the beacon are built through the block
 * writer and protected, the glass above the beacon takes its owner's dye and goes when the owner does, and the real
 * start builds a map's own sites and a seeded match's counted ones.
 */
public final class SacredSiteTests {
    private static final FactionSlot F1 = new FactionSlot(1);
    private static final int PROVING_GROUND_LANE = 70;
    private static final int SEEDED_LANE = 71;
    private static final int AUTHORED_LANE = 72;
    private static final int SCENARIO_LANE = 73;

    /** One second of a unit beside a site takes it; a payment every two seconds; the rest as the shipped rules. */
    private static final VictoryRules QUICK =
            new VictoryRules(12_000, 12_000, 5, 6_000, 3, new SiteRules(6, 40, 40, 1, 40, 1));

    private SacredSiteTests() {}

    /** The beacons the match's blocks claim, as world positions. */
    private static List<BlockPos> beacons(MatchRuntime rt) {
        BlockPos origin = rt.space().origin();
        return core(rt).queries().worldClaims().stream()
                .filter(e -> e.state().equals("minecraft:beacon"))
                .map(e -> new BlockPos(origin.getX() + e.x(), e.y(), origin.getZ() + e.z()))
                .toList();
    }

    private static BlockState at(GameTestHelper h, BlockPos pos) {
        return h.getLevel().getBlockState(pos);
    }

    /** Whether the beacon at {@code beacon} stands on a 3 by 3 iron pad and the writer protects every block of it. */
    private static void checkBuilt(GameTestHelper h, BlockPos beacon) {
        check(at(h, beacon).is(Blocks.BEACON), "no beacon at " + beacon + ": " + at(h, beacon));
        var protectedBlocks = StrategosServer.get().writer().protectedBlocks(h.getLevel());
        check(protectedBlocks.owner(beacon) != 0, "the beacon at " + beacon + " is not protected");
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                BlockPos pad = beacon.offset(dx, -1, dz);
                check(at(h, pad).is(Blocks.IRON_BLOCK), "no iron at " + pad + ": " + at(h, pad));
                check(protectedBlocks.owner(pad) != 0, "the pad block at " + pad + " is not protected");
            }
        }
    }

    /** MATCH-15.3: the beacon is built, the glass above it follows the owner's dye, and a neutral site shows none. */
    @StrategosTest(arena = "arena_flat_48", timeoutTicks = 1_200)
    public static void glassFollowsOwner(GameTestHelper h) {
        PlayRules rules = new PlayRules(Victory.SITES, false, true, false, false, false, QUICK);
        MatchRuntime rt = MatchFixture.create(
                h, MatchFixture.options(SimHarness.DEFAULT_SEED, h).withPlay(rules));
        BlockPos[] beacon = new BlockPos[1];
        h.startSequence()
                .thenExecute(() -> rt.submit(PlayerSlot.ADMIN, new SpawnSites(List.of(new SpawnSites.Cell(24, 24)), 0)))
                .thenWaitUntil(() -> {
                    List<BlockPos> built = beacons(rt);
                    check(built.size() == 1, "the site has not been placed yet");
                    beacon[0] = built.getFirst();
                    checkBuilt(h, beacon[0]);
                    check(at(h, beacon[0].above()).isAir(), "a neutral site shows glass");
                })
                .thenExecute(() -> rt.submit(
                        PlayerSlot.ADMIN, new SpawnUnits(TemplateSet.INFANTRY, F1, new Vec2d(24.5, 26.5), 1, 0)))
                .thenWaitUntil(() -> {
                    check(
                            at(h, beacon[0].above()).is(Blocks.RED_STAINED_GLASS),
                            "the glass is not faction 1's red yet: " + at(h, beacon[0].above()));
                    check(
                            StrategosServer.get()
                                            .writer()
                                            .protectedBlocks(h.getLevel())
                                            .owner(beacon[0].above())
                                    != 0,
                            "the glass is not protected");
                })
                .thenExecute(() -> rt.submit(PlayerSlot.ADMIN, new Resign(F1)))
                .thenWaitUntil(() -> {
                    check(at(h, beacon[0].above()).isAir(), "the glass stays after its owner's defeat");
                    check(
                            StrategosServer.get()
                                            .writer()
                                            .protectedBlocks(h.getLevel())
                                            .owner(beacon[0].above())
                                    == 0,
                            "air stays protected");
                    check(at(h, beacon[0]).is(Blocks.BEACON), "the beacon went with the glass");
                })
                .thenSucceed();
    }

    /** The shipped devtools map {@code strategos:proving_ground_sites}: its four sites are built by the real start. */
    @StrategosTest(batch = "sites_proving_ground", solo = true, timeoutTicks = 40_000)
    public static void provingGroundSitesBuildsItsFourSitesAtStart(GameTestHelper h) {
        MatchRuntime rt = MapTests.provingGround(h, PROVING_GROUND_LANE, 0, false, MapTests.PROVING_GROUND_SITES);
        h.startSequence()
                .thenWaitUntil(() -> h.assertTrue(rt.lifecycle() != MatchLifecycle.PREPARING, "importing"))
                .thenExecute(() -> {
                    h.assertTrue(rt.lifecycle() == MatchLifecycle.RUNNING, "launch fault: " + rt.faultMessage());
                    h.assertTrue(
                            beacons(rt).size() == 4,
                            "expected the map's four sites, found "
                                    + beacons(rt).size());
                })
                .thenWaitUntil(() -> beacons(rt).forEach(b -> checkBuilt(h, b)))
                .thenSucceed();
    }

    /** MATCH-15: a flat map with a victory that includes sites and none of its own gets the rules' count, seeded. */
    @StrategosTest(batch = "sites_seeded", solo = true, timeoutTicks = 40_000)
    public static void aSeededMatchBuildsTheRulesCountOfSites(GameTestHelper h) {
        MatchSpace space = MapTests.startupSpace(h, SEEDED_LANE, 96);
        PlayRules rules = new PlayRules(Victory.SITES, false, true, false, false, false, QUICK);
        MatchOptions options =
                MatchOptions.gameTest(SimHarness.DEFAULT_SEED, space.minY() + 1).withPlay(rules);
        MatchRuntime rt = StrategosServer.get()
                .matches()
                .create(h.getLevel(), space, options, MapTests.flatStartupMap(96, MapPopulation.EMPTY));
        h.startSequence()
                .thenWaitUntil(() -> h.assertTrue(rt.lifecycle() != MatchLifecycle.PREPARING, "preparing"))
                .thenExecute(() -> {
                    h.assertTrue(rt.lifecycle() == MatchLifecycle.RUNNING, "launch fault: " + rt.faultMessage());
                    h.assertTrue(
                            beacons(rt).size() == 3,
                            "expected three sites, found " + beacons(rt).size());
                })
                .thenWaitUntil(() -> beacons(rt).forEach(b -> checkBuilt(h, b)))
                .thenSucceed();
    }

    /** MATCH-15: a map's own sites are built whatever the victory rules say, and the rules' count is not added. */
    @StrategosTest(batch = "sites_authored", solo = true, timeoutTicks = 40_000)
    public static void aMapsOwnSitesAreBuiltWithoutTheVictoryRule(GameTestHelper h) {
        MapPopulation population = new MapPopulation(
                List.of(),
                List.of(),
                List.of(),
                List.of(
                        new MapObject(MapPopulation.DEFAULT_SITE, 20, 1, 20),
                        new MapObject(MapPopulation.DEFAULT_SITE, 60, 1, 60)));
        MatchSpace space = MapTests.startupSpace(h, AUTHORED_LANE, 96);
        PlayRules rules = new PlayRules(Victory.CONQUEST, false, true, false, false, false, QUICK);
        MatchOptions options =
                MatchOptions.gameTest(SimHarness.DEFAULT_SEED, space.minY() + 1).withPlay(rules);
        MatchRuntime rt = StrategosServer.get()
                .matches()
                .create(h.getLevel(), space, options, MapTests.flatStartupMap(96, population));
        h.startSequence()
                .thenWaitUntil(() -> h.assertTrue(rt.lifecycle() != MatchLifecycle.PREPARING, "preparing"))
                .thenExecute(() -> {
                    h.assertTrue(rt.lifecycle() == MatchLifecycle.RUNNING, "launch fault: " + rt.faultMessage());
                    List<BlockPos> built = beacons(rt);
                    h.assertTrue(built.size() == 2, "expected the two authored sites, found " + built.size());
                    BlockPos origin = rt.space().origin();
                    h.assertTrue(
                            built.stream()
                                            .anyMatch(b ->
                                                    b.getX() == origin.getX() + 20 && b.getZ() == origin.getZ() + 20)
                                    && built.stream()
                                            .anyMatch(b ->
                                                    b.getX() == origin.getX() + 60 && b.getZ() == origin.getZ() + 60),
                            "the sites are not on their authored columns: " + built);
                    BlockPos zero = rt.space().origin();
                    h.assertTrue(
                            core(rt).queries().worldClaims().stream()
                                    .filter(WorldEffect::removes)
                                    .allMatch(e -> built.contains(
                                            new BlockPos(zero.getX() + e.x(), e.y() - 1, zero.getZ() + e.z()))),
                            "a claim removes a block but the air over a neutral beacon");
                })
                .thenWaitUntil(() -> beacons(rt).forEach(b -> checkBuilt(h, b)))
                .thenSucceed();
    }

    /**
     * MATCH-15: a scenario's startup {@code RuleChange} that turns sites (and relics) on on a conquest match is applied
     * by the real start: the sites are placed first, the relics after them, and neither is refused.
     */
    @StrategosTest(batch = "sites_scenario_victory", solo = true, timeoutTicks = 40_000)
    public static void aScenarioVictoryWithSitesTurnsTheRuleOnAndBuildsThem(GameTestHelper h) {
        MatchSpace space = MapTests.startupSpace(h, SCENARIO_LANE, 96);
        PlayRules rules = new PlayRules(Victory.CONQUEST, false, true, false, false, false, QUICK);
        MatchOptions options =
                MatchOptions.gameTest(SimHarness.DEFAULT_SEED, space.minY() + 1).withPlay(rules);
        MatchRuntime rt = StrategosServer.get()
                .matches()
                .create(h.getLevel(), space, options, MapTests.flatStartupMap(96, MapPopulation.EMPTY));
        rt.initializeDiplomacy(
                new DiplomacySetup(DiplomacyState.identity(2).lockTeams().snapshot()));
        rt.submit(PlayerSlot.ADMIN, new RuleChange("victory", "conquest+sites+relics"));
        h.startSequence()
                .thenWaitUntil(() -> h.assertTrue(rt.lifecycle() != MatchLifecycle.PREPARING, "preparing"))
                .thenExecute(() -> {
                    h.assertTrue(rt.lifecycle() == MatchLifecycle.RUNNING, "launch fault: " + rt.faultMessage());
                    Victory victory = core(rt).queries().config().rules().play().victory();
                    h.assertTrue(victory.hasSites() && victory.hasRelics(), "the scenario's victory was refused");
                    h.assertTrue(
                            beacons(rt).size() == 3,
                            "expected three sites, found " + beacons(rt).size());
                    h.assertTrue(core(rt).queries().relics().size() == 5, "the relics were not placed");
                })
                .thenWaitUntil(() -> beacons(rt).forEach(b -> checkBuilt(h, b)))
                .thenSucceed();
    }
}
