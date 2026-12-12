package dev.strategos.gametest;

import dev.strategos.gametest.net.MockViewer;
import dev.strategos.gametest.suites.AiSoak;
import dev.strategos.gametest.suites.CivTests;
import dev.strategos.gametest.suites.NavalPathTests;
import dev.strategos.gametest.suites.OpenWorldPerf;
import dev.strategos.gametest.suites.PerfTests;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import net.minecraft.gametest.framework.AfterBatch;
import net.minecraft.gametest.framework.GameTestGenerator;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.TestFunction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Rotation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** The one GameTest generator: every {@link StrategosTest} of the suites this run selects. */
public final class StrategosGameTests {
    private static final Logger LOG = LoggerFactory.getLogger(StrategosGameTests.class);
    // Gametest code: the static state below lives for one GameTest server JVM.
    private static final Map<String, AtomicInteger> ATTEMPTS = new ConcurrentHashMap<>();
    private static final Map<String, String> RETRY_REASONS = new ConcurrentHashMap<>();

    private static final String SLOW = "slow";

    /** The batches with an {@code @AfterBatch} hook below. */
    private static final Set<String> HOOKED = Arrays.stream(StrategosGameTests.class.getDeclaredMethods())
            .map(m -> m.getAnnotation(AfterBatch.class))
            .filter(Objects::nonNull)
            .map(AfterBatch::batch)
            .collect(Collectors.toUnmodifiableSet());

    private StrategosGameTests() {}

    // After each batch: its matches go, then nothing of it may be left (QA-04.6). Vanilla finds these
    // by batch name.

    @AfterBatch(batch = "scenario_campaign")
    public static void afterScenarioCampaign(ServerLevel level) {
        afterBatch(level, "scenario_campaign");
    }

    @AfterBatch(batch = "production")
    public static void afterProduction(ServerLevel level) {
        afterBatch(level, "production");
    }

    @AfterBatch(batch = "construction")
    public static void afterConstruction(ServerLevel level) {
        afterBatch(level, "construction");
    }

    @AfterBatch(batch = "construction_budget")
    public static void afterConstructionBudget(ServerLevel level) {
        afterBatch(level, "construction_budget");
    }

    @AfterBatch(batch = "construction_prep")
    public static void afterConstructionPrep(ServerLevel level) {
        afterBatch(level, "construction_prep");
    }

    @AfterBatch(batch = "protection")
    public static void afterProtection(ServerLevel level) {
        afterBatch(level, "protection");
    }

    @AfterBatch(batch = "eco_growth")
    public static void afterEcoGrowth(ServerLevel level) {
        dev.strategos.gametest.suites.EcoTests.restoreRandomTicks(level);
        afterBatch(level, "eco_growth");
    }

    @AfterBatch(batch = "eco_crops")
    public static void afterEcoCrops(ServerLevel level) {
        dev.strategos.gametest.suites.EcoTests.restoreRandomTicks(level);
        afterBatch(level, "eco_crops");
    }

    @AfterBatch(batch = "combat_burn")
    public static void afterCombatBurn(ServerLevel level) {
        dev.strategos.gametest.suites.CombatTests.restoreFireTick(level);
        afterBatch(level, "combat_burn");
    }

    @AfterBatch(batch = "eco_gather")
    public static void afterEcoGather(ServerLevel level) {
        afterBatch(level, "eco_gather");
    }

    @AfterBatch(batch = "eco_felling")
    public static void afterEcoFelling(ServerLevel level) {
        dev.strategos.gametest.suites.EcoTests.restoreRandomTicks(level);
        afterBatch(level, "eco_felling");
    }

    @AfterBatch(batch = "default")
    public static void afterDefault(ServerLevel level) {
        afterBatch(level, "default");
    }

    @AfterBatch(batch = SLOW)
    public static void afterSlow(ServerLevel level) {
        afterBatch(level, SLOW);
    }

    @AfterBatch(batch = "skeleton")
    public static void afterSkeleton(ServerLevel level) {
        afterBatch(level, "skeleton");
    }

    @AfterBatch(batch = "isolation")
    public static void afterIsolation(ServerLevel level) {
        afterBatch(level, "isolation");
    }

    @AfterBatch(batch = "perf_walk")
    public static void afterPerfWalk(ServerLevel level) {
        afterBatch(level, "perf_walk");
    }

    @AfterBatch(batch = "perf_viewer")
    public static void afterPerfViewer(ServerLevel level) {
        afterBatch(level, "perf_viewer");
    }

    @AfterBatch(batch = "perf_snapshot")
    public static void afterPerfSnapshot(ServerLevel level) {
        afterBatch(level, "perf_snapshot");
    }

    @AfterBatch(batch = "chunks")
    public static void afterChunks(ServerLevel level) {
        afterBatch(level, "chunks");
    }

    @AfterBatch(batch = "camera_pan")
    public static void afterCameraPan(ServerLevel level) {
        afterBatch(level, "camera_pan");
    }

    @AfterBatch(batch = "camera_repair")
    public static void afterCameraRepair(ServerLevel level) {
        afterBatch(level, "camera_repair");
    }

    @AfterBatch(batch = "content_errors")
    public static void afterContentErrors(ServerLevel level) {
        afterBatch(level, "content_errors");
    }

    @AfterBatch(batch = "content_used")
    public static void afterContentUsed(ServerLevel level) {
        afterBatch(level, "content_used");
    }

    @AfterBatch(batch = "content_speed")
    public static void afterContentSpeed(ServerLevel level) {
        afterBatch(level, "content_speed");
    }

    @AfterBatch(batch = "map_import")
    public static void afterMapImport(ServerLevel level) {
        afterBatch(level, "map_import");
    }

    @AfterBatch(batch = "import_light_writes")
    public static void afterImportLightWrites(ServerLevel level) {
        afterBatch(level, "import_light_writes");
    }

    @AfterBatch(batch = "map_twice")
    public static void afterMapTwice(ServerLevel level) {
        afterBatch(level, "map_twice");
    }

    @AfterBatch(batch = "map_roundtrip")
    public static void afterMapRoundtrip(ServerLevel level) {
        afterBatch(level, "map_roundtrip");
    }

    @AfterBatch(batch = "map_soak")
    public static void afterMapSoak(ServerLevel level) {
        afterBatch(level, "map_soak");
    }

    @AfterBatch(batch = "perf_soak")
    public static void afterPerfSoak(ServerLevel level) {
        afterBatch(level, "perf_soak");
    }

    @AfterBatch(batch = "perf_stress")
    public static void afterPerfStress(ServerLevel level) {
        afterBatch(level, "perf_stress");
    }

    @AfterBatch(batch = "perf_idle")
    public static void afterPerfIdle(ServerLevel level) {
        afterBatch(level, "perf_idle");
    }

    @AfterBatch(batch = "perf_mounted")
    public static void afterPerfMounted(ServerLevel level) {
        afterBatch(level, "perf_mounted");
    }

    @AfterBatch(batch = "perf_first_loop")
    public static void afterPerfFirstLoop(ServerLevel level) {
        afterBatch(level, "perf_first_loop");
    }

    @AfterBatch(batch = "perf_first_loop_stress")
    public static void afterPerfFirstLoopStress(ServerLevel level) {
        afterBatch(level, "perf_first_loop_stress");
    }

    @AfterBatch(batch = "perf_economy")
    public static void afterPerfEconomy(ServerLevel level) {
        afterBatch(level, "perf_economy");
    }

    @AfterBatch(batch = "perf_economy_stress")
    public static void afterPerfEconomyStress(ServerLevel level) {
        afterBatch(level, "perf_economy_stress");
    }

    @AfterBatch(batch = "perf_m7_multiplayer")
    public static void afterPerfM7Multiplayer(ServerLevel level) {
        afterBatch(level, "perf_m7_multiplayer");
    }

    @AfterBatch(batch = "perf_m7_stress")
    public static void afterPerfM7Stress(ServerLevel level) {
        afterBatch(level, "perf_m7_stress");
    }

    @AfterBatch(batch = "perf_m8_fog")
    public static void afterPerfM8Fog(ServerLevel level) {
        afterBatch(level, "perf_m8_fog");
    }

    @AfterBatch(batch = "perf_m8_stress")
    public static void afterPerfM8Stress(ServerLevel level) {
        afterBatch(level, "perf_m8_stress");
    }

    @AfterBatch(batch = "perf_s11_battle")
    public static void afterPerfS11Battle(ServerLevel level) {
        afterBatch(level, "perf_s11_battle");
    }

    @AfterBatch(batch = "perf_s11_pan")
    public static void afterPerfS11Pan(ServerLevel level) {
        afterBatch(level, "perf_s11_pan");
    }

    @AfterBatch(batch = "fog_terrain")
    public static void afterFogTerrain(ServerLevel level) {
        afterBatch(level, "fog_terrain");
    }

    @AfterBatch(batch = "fog_no_match_pairs")
    public static void afterFogNoMatchPairs(ServerLevel level) {
        afterBatch(level, "fog_no_match_pairs");
    }

    @AfterBatch(batch = "perf_s11_fog")
    public static void afterPerfS11Fog(ServerLevel level) {
        afterBatch(level, "perf_s11_fog");
    }

    @AfterBatch(batch = "perf_s11_construction")
    public static void afterPerfS11Construction(ServerLevel level) {
        afterBatch(level, "perf_s11_construction");
    }

    @AfterBatch(batch = "perf_battle")
    public static void afterPerfBattle(ServerLevel level) {
        afterBatch(level, "perf_battle");
    }

    @AfterBatch(batch = "perf_battle_stress")
    public static void afterPerfBattleStress(ServerLevel level) {
        afterBatch(level, "perf_battle_stress");
    }

    @AfterBatch(batch = "perf_mvp")
    public static void afterPerfMvp(ServerLevel level) {
        afterBatch(level, "perf_mvp");
    }

    @AfterBatch(batch = "perf_mvp_stress")
    public static void afterPerfMvpStress(ServerLevel level) {
        afterBatch(level, "perf_mvp_stress");
    }

    @AfterBatch(batch = "perf_territory")
    public static void afterPerfTerritory(ServerLevel level) {
        afterBatch(level, "perf_territory");
    }

    @AfterBatch(batch = "perf_territory_stress")
    public static void afterPerfTerritoryStress(ServerLevel level) {
        afterBatch(level, "perf_territory_stress");
    }

    @AfterBatch(batch = "perf_m10")
    public static void afterPerfM10(ServerLevel level) {
        afterBatch(level, "perf_m10");
    }

    @AfterBatch(batch = "perf_m10_stress")
    public static void afterPerfM10Stress(ServerLevel level) {
        afterBatch(level, "perf_m10_stress");
    }

    @AfterBatch(batch = "perf_m11_ai")
    public static void afterPerfM11Ai(ServerLevel level) {
        afterBatch(level, "perf_m11_ai");
    }

    @AfterBatch(batch = "perf_m13_open_world")
    public static void afterPerfM13OpenWorld(ServerLevel level) {
        OpenWorldPerf.cleanup(level);
        afterBatch(level, "perf_m13_open_world");
    }

    @AfterBatch(batch = "perf_m13_open_world_cap")
    public static void afterPerfM13OpenWorldCap(ServerLevel level) {
        OpenWorldPerf.cleanup(level);
        afterBatch(level, "perf_m13_open_world_cap");
    }

    @AfterBatch(batch = "perf_m14_auras")
    public static void afterPerfM14Auras(ServerLevel level) {
        afterBatch(level, "perf_m14_auras");
    }

    @AfterBatch(batch = "perf_m14_expansion")
    public static void afterPerfM14Expansion(ServerLevel level) {
        afterBatch(level, "perf_m14_expansion");
    }

    @AfterBatch(batch = "perf_m14_expansion_stress")
    public static void afterPerfM14ExpansionStress(ServerLevel level) {
        afterBatch(level, "perf_m14_expansion_stress");
    }

    @AfterBatch(batch = "perf_first_loop_fast")
    public static void afterPerfFirstLoopFast(ServerLevel level) {
        afterBatch(level, "perf_first_loop_fast");
    }

    @AfterBatch(batch = "writer")
    public static void afterWriter(ServerLevel level) {
        afterBatch(level, "writer");
    }

    @AfterBatch(batch = "perf_commander")
    public static void afterPerfCommander(ServerLevel level) {
        afterBatch(level, "perf_commander");
    }

    @AfterBatch(batch = "perf_pages")
    public static void afterPerfPages(ServerLevel level) {
        afterBatch(level, "perf_pages");
    }

    @AfterBatch(batch = "perf_prewarm")
    public static void afterPerfPrewarm(ServerLevel level) {
        afterBatch(level, "perf_prewarm");
    }

    @AfterBatch(batch = "perf_writer")
    public static void afterPerfWriter(ServerLevel level) {
        afterBatch(level, "perf_writer");
    }

    @AfterBatch(batch = "selftest")
    public static void afterSelftest(ServerLevel level) {
        afterBatch(level, "selftest");
    }

    @AfterBatch(batch = "aisoak")
    public static void afterAiSoak(ServerLevel level) {
        afterBatch(level, "aisoak");
    }

    @AfterBatch(batch = "ai_sample")
    public static void afterAiSample(ServerLevel level) {
        level.getServer().tickRateManager().stopSprinting(); // a failed check must not leave the server sprinting
        afterBatch(level, "ai_sample");
    }

    @AfterBatch(batch = "ai_foundation")
    public static void afterAiFoundation(ServerLevel level) {
        afterBatch(level, "ai_foundation");
    }

    @AfterBatch(batch = "ai_starts")
    public static void afterAiStarts(ServerLevel level) {
        afterBatch(level, "ai_starts");
    }

    @AfterBatch(batch = "ai_battle")
    public static void afterAiBattle(ServerLevel level) {
        afterBatch(level, "ai_battle");
    }

    @AfterBatch(batch = "civ_two")
    public static void afterCivTwo(ServerLevel level) {
        afterBatch(level, "civ_two");
        CivTests.unloadProbe();
    }

    @AfterBatch(batch = "civ_signature")
    public static void afterCivSignature(ServerLevel level) {
        afterBatch(level, "civ_signature");
        CivTests.unloadProbe();
    }

    @AfterBatch(batch = "ai_economy")
    public static void afterAiEconomy(ServerLevel level) {
        afterBatch(level, "ai_economy");
    }

    @AfterBatch(batch = "ai_seed_1")
    public static void afterAiSeed1(ServerLevel level) {
        afterBatch(level, "ai_seed_1");
    }

    @AfterBatch(batch = "ai_waves")
    public static void afterAiWaves(ServerLevel level) {
        afterBatch(level, "ai_waves");
    }

    @AfterBatch(batch = "ai_seed_2")
    public static void afterAiSeed2(ServerLevel level) {
        afterBatch(level, "ai_seed_2");
    }

    @AfterBatch(batch = "buildings")
    public static void afterBuildings(ServerLevel level) {
        afterBatch(level, "buildings");
    }

    @AfterBatch(batch = "content_ended")
    public static void afterContentEnded(ServerLevel level) {
        afterBatch(level, "content_ended");
    }

    @AfterBatch(batch = "content_faulted")
    public static void afterContentFaulted(ServerLevel level) {
        afterBatch(level, "content_faulted");
    }

    @AfterBatch(batch = "content_swap_race")
    public static void afterContentSwapRace(ServerLevel level) {
        afterBatch(level, "content_swap_race");
    }

    @AfterBatch(batch = "content_units")
    public static void afterContentUnits(ServerLevel level) {
        afterBatch(level, "content_units");
    }

    @AfterBatch(batch = "content_used_building")
    public static void afterContentUsedBuilding(ServerLevel level) {
        afterBatch(level, "content_used_building");
    }

    @AfterBatch(batch = "content_external_pack")
    public static void afterContentExternalPack(ServerLevel level) {
        afterBatch(level, "content_external_pack");
    }

    @AfterBatch(batch = "eco_nodes")
    public static void afterEcoNodes(ServerLevel level) {
        afterBatch(level, "eco_nodes");
    }

    @AfterBatch(batch = "map_battle")
    public static void afterMapBattle(ServerLevel level) {
        afterBatch(level, "map_battle");
    }

    @AfterBatch(batch = "map_body")
    public static void afterMapBody(ServerLevel level) {
        afterBatch(level, "map_body");
    }

    @AfterBatch(batch = "map_cross")
    public static void afterMapCross(ServerLevel level) {
        afterBatch(level, "map_cross");
    }

    @AfterBatch(batch = "map_crowd")
    public static void afterMapCrowd(ServerLevel level) {
        afterBatch(level, "map_crowd");
    }

    @AfterBatch(batch = "map_fifty")
    public static void afterMapFifty(ServerLevel level) {
        afterBatch(level, "map_fifty");
    }

    @AfterBatch(batch = "map_first_skirmish")
    public static void afterMapFirstSkirmish(ServerLevel level) {
        afterBatch(level, "map_first_skirmish");
    }

    @AfterBatch(batch = "map_horsemen")
    public static void afterMapHorsemen(ServerLevel level) {
        afterBatch(level, "map_horsemen");
    }

    @AfterBatch(batch = "ingress_aux_rate")
    public static void afterIngressAuxiliaryRate(ServerLevel level) {
        afterBatch(level, "ingress_aux_rate");
    }

    @AfterBatch(batch = "ingress_lobby_origin")
    public static void afterIngressLobbyOrigin(ServerLevel level) {
        afterBatch(level, "ingress_lobby_origin");
    }

    @AfterBatch(batch = "lobby_network")
    public static void afterLobbyNetwork(ServerLevel level) {
        afterBatch(level, "lobby_network");
    }

    @AfterBatch(batch = "ended_lobby_transfer")
    public static void afterEndedLobbyTransfer(ServerLevel level) {
        afterBatch(level, "ended_lobby_transfer");
    }

    @AfterBatch(batch = "lobby_preflight")
    public static void afterLobbyPreflight(ServerLevel level) {
        afterBatch(level, "lobby_preflight");
    }

    @AfterBatch(batch = "map_lobby_four")
    public static void afterMapLobbyFour(ServerLevel level) {
        afterBatch(level, "map_lobby_four");
    }

    @AfterBatch(batch = "map_lobby_coop")
    public static void afterMapLobbyCoop(ServerLevel level) {
        afterBatch(level, "map_lobby_coop");
    }

    @AfterBatch(batch = "map_lakeside")
    public static void afterMapLakeside(ServerLevel level) {
        try {
            afterBatch(level, "map_lakeside");
        } finally {
            NavalPathTests.unloadShip();
        }
    }

    @AfterBatch(batch = "map_lakeside_fishing")
    public static void afterMapLakesideFishing(ServerLevel level) {
        afterBatch(level, "map_lakeside_fishing");
    }

    @AfterBatch(batch = "map_lakeside_shoals")
    public static void afterMapLakesideShoals(ServerLevel level) {
        afterBatch(level, "map_lakeside_shoals");
    }

    @AfterBatch(batch = "map_lakeside_transport")
    public static void afterMapLakesideTransport(ServerLevel level) {
        afterBatch(level, "map_lakeside_transport");
    }

    @AfterBatch(batch = "map_lakeside_again")
    public static void afterMapLakesideAgain(ServerLevel level) {
        afterBatch(level, "map_lakeside_again");
    }

    @AfterBatch(batch = "map_team_skirmish")
    public static void afterMapTeamSkirmish(ServerLevel level) {
        afterBatch(level, "map_team_skirmish");
    }

    @AfterBatch(batch = "map_lobby_start")
    public static void afterMapLobbyStart(ServerLevel level) {
        afterBatch(level, "map_lobby_start");
    }

    @AfterBatch(batch = "map_lobby_cancel")
    public static void afterMapLobbyCancel(ServerLevel level) {
        afterBatch(level, "map_lobby_cancel");
    }

    @AfterBatch(batch = "map_skirmish_setup")
    public static void afterMapSkirmishSetup(ServerLevel level) {
        afterBatch(level, "map_skirmish_setup");
    }

    @AfterBatch(batch = "map_skirmish_two")
    public static void afterMapSkirmishTwo(ServerLevel level) {
        afterBatch(level, "map_skirmish_two");
    }

    @AfterBatch(batch = "skirmish_payload")
    public static void afterSkirmishPayload(ServerLevel level) {
        afterBatch(level, "skirmish_payload");
    }

    @AfterBatch(batch = "map_skirmish")
    public static void afterMapSkirmish(ServerLevel level) {
        afterBatch(level, "map_skirmish");
    }

    @AfterBatch(batch = "map_generated")
    public static void afterMapGenerated(ServerLevel level) {
        afterBatch(level, "map_generated");
    }

    @AfterBatch(batch = "map_authoring")
    public static void afterMapAuthoring(ServerLevel level) {
        afterBatch(level, "map_authoring");
    }

    @AfterBatch(batch = "map_authoring_invalid")
    public static void afterMapAuthoringInvalid(ServerLevel level) {
        afterBatch(level, "map_authoring_invalid");
    }

    @AfterBatch(batch = "map_authoring_identifiers")
    public static void afterMapAuthoringIdentifiers(ServerLevel level) {
        afterBatch(level, "map_authoring_identifiers");
    }

    @AfterBatch(batch = "map_deposit_height")
    public static void afterMapDepositHeight(ServerLevel level) {
        afterBatch(level, "map_deposit_height");
    }

    @AfterBatch(batch = "relic_map_seeded")
    public static void afterRelicMapSeeded(ServerLevel level) {
        afterBatch(level, "relic_map_seeded");
    }

    @AfterBatch(batch = "relic_map_authored")
    public static void afterRelicMapAuthored(ServerLevel level) {
        afterBatch(level, "relic_map_authored");
    }

    @AfterBatch(batch = "relic_map_tiny")
    public static void afterRelicMapTiny(ServerLevel level) {
        afterBatch(level, "relic_map_tiny");
    }

    @AfterBatch(batch = "relic_map_blocked")
    public static void afterRelicMapBlocked(ServerLevel level) {
        afterBatch(level, "relic_map_blocked");
    }

    @AfterBatch(batch = "relic_scenario_victory")
    public static void afterRelicScenarioVictory(ServerLevel level) {
        afterBatch(level, "relic_scenario_victory");
    }

    @AfterBatch(batch = "relic_scenario_none_fit")
    public static void afterRelicScenarioNoneFit(ServerLevel level) {
        afterBatch(level, "relic_scenario_none_fit");
    }

    @AfterBatch(batch = "relic_scenario_building")
    public static void afterRelicScenarioBuilding(ServerLevel level) {
        afterBatch(level, "relic_scenario_building");
    }

    @AfterBatch(batch = "sites_proving_ground")
    public static void afterSitesProvingGround(ServerLevel level) {
        afterBatch(level, "sites_proving_ground");
    }

    @AfterBatch(batch = "sites_seeded")
    public static void afterSitesSeeded(ServerLevel level) {
        afterBatch(level, "sites_seeded");
    }

    @AfterBatch(batch = "sites_authored")
    public static void afterSitesAuthored(ServerLevel level) {
        afterBatch(level, "sites_authored");
    }

    @AfterBatch(batch = "sites_scenario_victory")
    public static void afterSitesScenarioVictory(ServerLevel level) {
        afterBatch(level, "sites_scenario_victory");
    }

    @AfterBatch(batch = "map_lobby_relics")
    public static void afterMapLobbyRelics(ServerLevel level) {
        afterBatch(level, "map_lobby_relics");
    }

    @AfterBatch(batch = "map_full_population")
    public static void afterMapFullPopulation(ServerLevel level) {
        afterBatch(level, "map_full_population");
    }

    @AfterBatch(batch = "map_full_skirmish_setup")
    public static void afterMapFullSkirmishSetup(ServerLevel level) {
        afterBatch(level, "map_full_skirmish_setup");
    }

    @AfterBatch(batch = "map_generated_dense_population")
    public static void afterMapGeneratedDensePopulation(ServerLevel level) {
        afterBatch(level, "map_generated_dense_population");
    }

    @AfterBatch(batch = "map_generated_deposit_height")
    public static void afterMapGeneratedDepositHeight(ServerLevel level) {
        afterBatch(level, "map_generated_deposit_height");
    }

    @AfterBatch(batch = "map_generated_factions")
    public static void afterMapGeneratedFactions(ServerLevel level) {
        afterBatch(level, "map_generated_factions");
    }

    @AfterBatch(batch = "map_seed_forest")
    public static void afterMapSeedForest(ServerLevel level) {
        afterBatch(level, "map_seed_forest");
    }

    @AfterBatch(batch = "map_seed_highlands")
    public static void afterMapSeedHighlands(ServerLevel level) {
        afterBatch(level, "map_seed_highlands");
    }

    @AfterBatch(batch = "map_seed_mainland")
    public static void afterMapSeedMainland(ServerLevel level) {
        afterBatch(level, "map_seed_mainland");
    }

    @AfterBatch(batch = "map_seed_river")
    public static void afterMapSeedRiver(ServerLevel level) {
        afterBatch(level, "map_seed_river");
    }

    @AfterBatch(batch = "map_startup_snapshot_floor")
    public static void afterMapStartupSnapshotFloor(ServerLevel level) {
        afterBatch(level, "map_startup_snapshot_floor");
    }

    @AfterBatch(batch = "map_tutorial_launch")
    public static void afterMapTutorialLaunch(ServerLevel level) {
        afterBatch(level, "map_tutorial_launch");
    }

    @AfterBatch(batch = "perf_m12_startup")
    public static void afterPerfM12Startup(ServerLevel level) {
        afterBatch(level, "perf_m12_startup");
    }

    @AfterBatch(batch = "perf_m12_workload")
    public static void afterPerfM12Workload(ServerLevel level) {
        PerfTests.releaseM12BaselineChunks(level);
        afterBatch(level, "perf_m12_workload");
    }

    @AfterBatch(batch = "perf_m12_workload_stress")
    public static void afterPerfM12WorkloadStress(ServerLevel level) {
        PerfTests.releaseM12BaselineChunks(level);
        afterBatch(level, "perf_m12_workload_stress");
    }

    @AfterBatch(batch = "perf_m12_path_latency")
    public static void afterPerfM12PathLatency(ServerLevel level) {
        afterBatch(level, "perf_m12_path_latency");
    }

    @AfterBatch(batch = "perf_m12_network")
    public static void afterPerfM12Network(ServerLevel level) {
        afterBatch(level, "perf_m12_network");
    }

    @AfterBatch(batch = "tutorial_runtime")
    public static void afterTutorialRuntime(ServerLevel level) {
        afterBatch(level, "tutorial_runtime");
    }

    @AfterBatch(batch = "pacing")
    public static void afterPacing(ServerLevel level) {
        afterBatch(level, "pacing");
    }

    @AfterBatch(batch = "perf_group_paths")
    public static void afterPerfGroupPaths(ServerLevel level) {
        afterBatch(level, "perf_group_paths");
    }

    @AfterBatch(batch = "perf_melee")
    public static void afterPerfMelee(ServerLevel level) {
        afterBatch(level, "perf_melee");
    }

    @AfterBatch(batch = "perf_paths")
    public static void afterPerfPaths(ServerLevel level) {
        afterBatch(level, "perf_paths");
    }

    @AfterBatch(batch = "perf_protected")
    public static void afterPerfProtected(ServerLevel level) {
        afterBatch(level, "perf_protected");
    }

    @AfterBatch(batch = "tech")
    public static void afterTech(ServerLevel level) {
        afterBatch(level, "tech");
    }

    @AfterBatch(batch = "writer_capture")
    public static void afterWriterCapture(ServerLevel level) {
        afterBatch(level, "writer_capture");
    }

    @AfterBatch(batch = "no_chunk_load")
    public static void afterNoChunkLoad(ServerLevel level) {
        NoChunkLoadTests.cleanupListener();
        afterBatch(level, "no_chunk_load");
    }

    @AfterBatch(batch = "no_chunk_load_reconcile")
    public static void afterNoChunkLoadReconcile(ServerLevel level) {
        afterBatch(level, "no_chunk_load_reconcile");
    }

    @AfterBatch(batch = "area_claim")
    public static void afterAreaClaim(ServerLevel level) {
        AreaClaimTests.cleanup(level);
        afterBatch(level, "area_claim");
    }

    @AfterBatch(batch = "area_claim_restart")
    public static void afterAreaClaimRestart(ServerLevel level) {
        AreaClaimTests.cleanup(level);
        afterBatch(level, "area_claim_restart");
    }

    @AfterBatch(batch = "area_two_independent")
    public static void afterAreaTwoIndependent(ServerLevel level) {
        AreaClaimTests.cleanup(level);
        afterBatch(level, "area_two_independent");
    }

    @AfterBatch(batch = "area_match_restart")
    public static void afterAreaMatchRestart(ServerLevel level) {
        AreaClaimTests.cleanup(level);
        afterBatch(level, "area_match_restart");
    }

    @AfterBatch(batch = "area_faulted_restart")
    public static void afterAreaFaultedRestart(ServerLevel level) {
        AreaClaimTests.cleanup(level);
        afterBatch(level, "area_faulted_restart");
    }

    @AfterBatch(batch = "area_release")
    public static void afterAreaRelease(ServerLevel level) {
        AreaClaimTests.cleanup(level);
        afterBatch(level, "area_release");
    }

    @AfterBatch(batch = "follow_tickets")
    public static void afterFollowTickets(ServerLevel level) {
        FollowTicketTests.cleanup(level);
        afterBatch(level, "follow_tickets");
    }

    @AfterBatch(batch = "follow_tickets_shared")
    public static void afterFollowTicketsShared(ServerLevel level) {
        afterBatch(level, "follow_tickets_shared");
    }

    @AfterBatch(batch = "march_cross")
    public static void afterMarchCross(ServerLevel level) {
        OpenWorldMarchTests.cleanup(level);
        afterBatch(level, "march_cross");
    }

    @AfterBatch(batch = "materialise_reload")
    public static void afterMaterialiseReload(ServerLevel level) {
        MaterialiseOnceTests.cleanupReload(level);
        afterBatch(level, "materialise_reload");
    }

    @AfterBatch(batch = "materialise_restart")
    public static void afterMaterialiseRestart(ServerLevel level) {
        MaterialiseOnceTests.cleanupRestart(level);
        afterBatch(level, "materialise_restart");
    }

    @AfterBatch(batch = "coexist_blocks")
    public static void afterCoexistBlocks(ServerLevel level) {
        CoexistenceTests.cleanup(level);
        afterBatch(level, "coexist_blocks");
    }

    @AfterBatch(batch = "coexist_mobs")
    public static void afterCoexistMobs(ServerLevel level) {
        CoexistenceTests.cleanup(level);
        afterBatch(level, "coexist_mobs");
    }

    @AfterBatch(batch = "coexist_views")
    public static void afterCoexistViews(ServerLevel level) {
        CoexistenceTests.cleanup(level);
        afterBatch(level, "coexist_views");
    }

    @AfterBatch(batch = "writer_treasures")
    public static void afterWriterTreasures(ServerLevel level) {
        afterBatch(level, "writer_treasures");
    }

    @AfterBatch(batch = "observer_commands")
    public static void afterObserverCommands(ServerLevel level) {
        afterBatch(level, "observer_commands");
    }

    @AfterBatch(batch = "observer_vision")
    public static void afterObserverVision(ServerLevel level) {
        afterBatch(level, "observer_vision");
    }

    /** The batches of {@code runGameTestSlow}: {@code slow} and the map batches ({@code map_…}), which only it runs. */
    private static boolean slow(String batch) {
        return batch.equals(SLOW) || batch.startsWith("map_") || batch.startsWith("ai_"); // QA-11's sample is slow too
    }

    private static void afterBatch(ServerLevel level, String batch) {
        TickPacer.pace(false);
        MockViewer.closeAll();
        MatchFixture.disposeAll(level);
        BatchEndCheck.verify(level, batch);
    }

    @GameTestGenerator
    public static Collection<TestFunction> all() {
        boolean perf = Boolean.getBoolean("strategos.gametest.perf");
        boolean slow = Boolean.getBoolean("strategos.gametest.slow"); // runGameTestSlow keeps batch slow, alone
        boolean soak = Boolean.getBoolean("strategos.gametest.soak"); // runGameTestSoak keeps batch aisoak, alone
        String selftest = System.getProperty("strategos.selftest", "");
        String filter = System.getProperty("strategos.gametest.filter", "");
        List<Declared> declared = new ArrayList<>();
        for (Class<?> suite : Suites.forRun(perf, selftest)) {
            for (Method method : suite.getDeclaredMethods()) {
                StrategosTest test = method.getAnnotation(StrategosTest.class);
                if (test != null) {
                    declared.add(new Declared(name(suite, method), method, test));
                }
            }
        }
        reject(declared);
        List<Candidate> candidates = new ArrayList<>();
        for (Declared d : declared) {
            candidates.add(new Candidate(d.name(), d.test().batch(), () -> function(d)));
        }
        if (!perf && selftest.isEmpty()) { // the shared scenarios join the functional runs only
            for (ScenarioGameTests.ScenarioTest test : ScenarioGameTests.tests()) {
                candidates.add(new Candidate(test.name(), test.batch(), () -> ScenarioGameTests.function(test)));
            }
        }
        List<String> unhooked = candidates.stream()
                .map(Candidate::batch)
                .filter(b -> !HOOKED.contains(b))
                .distinct()
                .sorted()
                .toList();
        if (!unhooked.isEmpty()) { // QA-04.6: a batch without its hook leaks its matches into the next one
            throw new IllegalStateException("batches without an @AfterBatch hook here: " + unhooked);
        }
        Pattern pattern = Pattern.compile(filter);
        List<TestFunction> functions = candidates.stream()
                .filter(c -> c.batch().equals(AiSoak.BATCH) == soak)
                .filter(c -> slow(c.batch()) == slow)
                .filter(c -> pattern.matcher(c.name()).find())
                .sorted(Comparator.comparing(Candidate::name))
                .map(c -> c.function().get())
                .toList();
        if (functions.isEmpty()) {
            LOG.error("filter '{}' matched no GameTest", filter);
        }
        return functions;
    }

    /** {@code "<test>: <n> attempts; <retryReason>"} for each test that ran more than once, by name (QA-04.4). */
    static List<String> retried() {
        return ATTEMPTS.entrySet().stream()
                .filter(e -> e.getValue().get() > 1)
                .sorted(Map.Entry.comparingByKey())
                .map(e -> e.getKey() + ": " + e.getValue().get() + " attempts; "
                        + RETRY_REASONS.getOrDefault(e.getKey(), ""))
                .toList();
    }

    /**
     * {@code <suite simple name in lower case>.<method name in snake_case>}, a digit run being a word of its own:
     * {@code rootRequiresPermission2} gives {@code root_requires_permission_2}.
     */
    static String name(Class<?> suite, Method method) {
        StringBuilder name = new StringBuilder(suite.getSimpleName().toLowerCase(Locale.ROOT)).append('.');
        char previous = '_';
        for (char c : method.getName().toCharArray()) {
            boolean wordStart = Character.isUpperCase(c) || (Character.isDigit(c) && !Character.isDigit(previous));
            if (wordStart && previous != '_') {
                name.append('_');
            }
            name.append(Character.toLowerCase(c));
            previous = c;
        }
        return name.toString();
    }

    /** Fails the run before any server starts: a retry without a reason, or a solo test that shares its batch. */
    private static void reject(List<Declared> declared) {
        List<String> problems = new ArrayList<>();
        for (Declared d : declared) {
            if (d.test().attempts() > 1 && d.test().retryReason().isBlank()) {
                problems.add(d.name() + ": " + d.test().attempts() + " attempts without a retryReason (QA-04.4)");
            }
        }
        Map<String, List<Declared>> byBatch = declared.stream()
                .collect(Collectors.groupingBy(d -> d.test().batch(), TreeMap::new, Collectors.toList()));
        byBatch.forEach((batch, tests) -> {
            boolean alone = batch.startsWith("perf_")
                    || tests.stream().anyMatch(d -> d.test().solo());
            if (alone && tests.size() > 1) {
                List<String> names = tests.stream().map(Declared::name).sorted().toList();
                problems.add("batch '" + batch + "' must hold one test but holds " + names + " (QA-04.5)");
            }
        });
        if (!problems.isEmpty()) {
            problems.forEach(p -> LOG.error("GameTest rejected: {}", p));
            throw new IllegalStateException("GameTests rejected: " + problems);
        }
    }

    private static TestFunction function(Declared d) {
        StrategosTest t = d.test();
        if (t.attempts() > 1) {
            RETRY_REASONS.put(d.name(), t.retryReason());
        }
        return new TestFunction(
                t.batch(),
                d.name(),
                "strategos:" + t.arena(),
                Rotation.NONE,
                t.timeoutTicks(),
                t.setupTicks(),
                t.required(),
                false,
                t.attempts(),
                t.successes(),
                t.skyAccess(),
                helper -> invoke(d, helper));
    }

    /** Counts the attempt, then runs the test; the cause of a failure is rethrown, so assertions keep their type. */
    private static void invoke(Declared d, GameTestHelper helper) {
        ATTEMPTS.computeIfAbsent(d.name(), n -> new AtomicInteger()).incrementAndGet();
        try {
            d.method().invoke(null, helper);
        } catch (InvocationTargetException e) {
            Throwable cause = e.getCause();
            if (cause instanceof RuntimeException runtime) {
                throw runtime;
            }
            if (cause instanceof Error error) {
                throw error;
            }
            throw new IllegalStateException("GameTest " + d.name() + " threw " + cause, cause);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException("GameTest " + d.name() + " must be public and static", e);
        }
    }

    private record Declared(String name, Method method, StrategosTest test) {}

    /** A test this run may hold, before the slow rule and the filter. */
    private record Candidate(String name, String batch, Supplier<TestFunction> function) {}
}
