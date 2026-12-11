package dev.strategos.core.sim.hero;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.serialization.Dynamic;
import com.mojang.serialization.JsonOps;
import dev.strategos.core.content.MapManifest;
import dev.strategos.core.content.StartSlot;
import dev.strategos.core.content.TemplateCompiler;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.content.UnitTemplate;
import dev.strategos.core.protocol.CancelTrain;
import dev.strategos.core.protocol.Command;
import dev.strategos.core.protocol.CommandOutcome;
import dev.strategos.core.protocol.DeleteUnits;
import dev.strategos.core.protocol.FullSetup;
import dev.strategos.core.protocol.Grant;
import dev.strategos.core.protocol.RejectReason;
import dev.strategos.core.protocol.Research;
import dev.strategos.core.protocol.RuleChange;
import dev.strategos.core.protocol.SetStance;
import dev.strategos.core.protocol.SkirmishSetup;
import dev.strategos.core.protocol.SpawnBuilding;
import dev.strategos.core.protocol.SpawnUnits;
import dev.strategos.core.protocol.Train;
import dev.strategos.core.protocol.TrainBatch;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.protocol.WireCodec;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.shared.MatchId;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.Stance;
import dev.strategos.core.shared.TechId;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.shared.Victory;
import dev.strategos.core.sim.CommandResult;
import dev.strategos.core.sim.ContentSwap;
import dev.strategos.core.sim.FullSetupPlan;
import dev.strategos.core.sim.KernelAccess;
import dev.strategos.core.sim.MatchBounds;
import dev.strategos.core.sim.MatchConfig;
import dev.strategos.core.sim.MatchRules;
import dev.strategos.core.sim.MatchSnapshot;
import dev.strategos.core.sim.MatchState;
import dev.strategos.core.sim.PlayRules;
import dev.strategos.core.sim.PlaySnapshot;
import dev.strategos.core.sim.UnitCreated;
import dev.strategos.core.sim.persist.MatchSnapshotCodec;
import dev.strategos.core.sim.persist.Migrations;
import dev.strategos.core.sim.prod.Techs;
import dev.strategos.core.testkit.SimHarness;
import dev.strategos.core.testkit.VoxelFixtures;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.junit.jupiter.api.Test;

/**
 * CMB-14 (M14 §2.5, §1.6 rows 6–7): {@link HeroRoster} lifecycle and save/hash identity, {@code TrainRules} single
 * living/used/queued hero refusals, the three default heroes' auras via {@code AuraSystem}, and the {@code
 * commanderHero} setup option.
 */
class HeroRosterTest {
    private static final FactionSlot F0 = new FactionSlot(0);
    private static final FactionSlot F1 = new FactionSlot(1);
    private static final PlayerSlot P0 = new PlayerSlot(0);
    private static final TemplateId CENTRE = new TemplateId("strategos:building/civic_centre");
    private static final TemplateId HOUSE = new TemplateId("strategos:building/house");
    private static final TemplateId TOWER = new TemplateId("strategos:building/tower");
    private static final TemplateId ARSENAL = new TemplateId("strategos:building/arsenal");
    private static final TemplateId TEMPLE = new TemplateId("strategos:building/temple");
    private static final TemplateId HERO_STRATEGOS = new TemplateId("strategos:unit/hero_strategos");
    private static final TemplateId HERO_QUARTERMASTER = new TemplateId("strategos:unit/hero_quartermaster");
    private static final TemplateId HERO_SHIELDBEARER = new TemplateId("strategos:unit/hero_shieldbearer");
    private static final TemplateId ARCHER = new TemplateId("strategos:unit/archer");
    private static final TemplateId HORSEMAN = new TemplateId("strategos:unit/horseman");
    private static final TechId TOWN = new TechId("strategos:phase_town");
    private static final TechId CITY = new TechId("strategos:phase_city");

    private static MatchState state(SimHarness h) {
        return KernelAccess.state(h.core());
    }

    private static SimHarness arenaMatch() {
        SimHarness h = SimHarness.builder()
                .size(96, 96)
                .yBand(0, 31, 1)
                .factions(2)
                .rules(MatchRules.DEFAULTS.withPlay(new PlayRules(Victory.NONE, true, true, false)))
                .build();
        h.publishAll(VoxelFixtures.flat(96, 96, 32, 1));
        h.step();
        return h;
    }

    private static int spawnPassive(SimHarness h, TemplateId template, FactionSlot faction, double x, double z) {
        h.submit(PlayerSlot.ADMIN, new SpawnUnits(template, faction, new Vec2d(x, z), 1, 0));
        int handle = h.step().events().stream()
                .filter(UnitCreated.class::isInstance)
                .mapToInt(e -> ((UnitCreated) e).handle())
                .findFirst()
                .orElseThrow();
        h.submit(new PlayerSlot(faction.value()), new SetStance(UnitSet.of(handle), Stance.PASSIVE));
        h.step();
        return handle;
    }

    private static void place(MatchState s, int handle, double x, double z) {
        int i = Handle.index(handle);
        s.motion().set(i, x, s.motion().y(i), z, s.motion().yaw(i));
        s.spatial().rebuild(s);
    }

    private static int setupCityCentre(SimHarness h) {
        for (String r : List.of("food", "wood", "stone", "iron")) {
            h.submit(PlayerSlot.ADMIN, new Grant(F0, r, 20_000));
        }
        h.submit(PlayerSlot.ADMIN, new SpawnBuilding(CENTRE, F0, 40, 40, 0));
        h.step();
        int centre = state(h).buildings().handles()[0];
        for (int k = 0; k < 5; k++) {
            h.submit(PlayerSlot.ADMIN, new SpawnBuilding(HOUSE, F0, 10 + 10 * k, 10, 0));
        }
        h.step();
        h.submit(P0, new Research(centre, TOWN));
        h.runTicks(1_300);
        h.submit(PlayerSlot.ADMIN, new SpawnBuilding(TOWER, F0, 10, 70, 0));
        h.submit(PlayerSlot.ADMIN, new SpawnBuilding(ARSENAL, F0, 25, 70, 0));
        h.submit(PlayerSlot.ADMIN, new SpawnBuilding(TEMPLE, F0, 40, 70, 0));
        h.step();
        h.submit(P0, new Research(centre, CITY));
        h.runTicks(1_900);
        assertThat(Techs.phase(state(h), 0)).isEqualTo(2);
        return centre;
    }

    @Test
    void heroRosterTracksAliveUsedDeathRoundTripsWithEqualHashAndLeavesNoHeroMatchesBitIdentical() {
        SimHarness empty = arenaMatch();
        long emptyHash = empty.core().stateHash();
        assertThat(state(empty).play().heroes().empty()).isTrue();
        MatchSnapshot emptySnap = empty.core().snapshot();
        assertThat(emptySnap.play().heroes()).isEqualTo(HeroRoster.Saved.EMPTY);
        assertThat(emptySnap.play().heroes()).isEqualTo(PlaySnapshot.EMPTY.heroes());
        var emptyJson = MatchSnapshotCodec.encode(JsonOps.INSTANCE, emptySnap);
        assertThat(emptyJson.getAsJsonObject().getAsJsonObject("play").has("heroes"))
                .isFalse();
        assertThat(emptyJson
                        .getAsJsonObject()
                        .getAsJsonObject("config")
                        .getAsJsonObject("rules")
                        .getAsJsonObject("play")
                        .has("commanderHero"))
                .isFalse();
        assertThat(PlayRules.CODEC
                        .encodeStart(JsonOps.INSTANCE, PlayRules.DEFAULTS)
                        .getOrThrow()
                        .getAsJsonObject()
                        .has("commanderHero"))
                .isFalse();
        MatchSnapshot decodedEmpty = MatchSnapshotCodec.decode(
                        new Dynamic<>(JsonOps.INSTANCE, emptyJson), Migrations.production())
                .getOrThrow();
        SimHarness restoredEmpty = SimHarness.restore(decodedEmpty, TemplateSet.builtin());
        assertThat(restoredEmpty.core().stateHash()).isEqualTo(emptyHash);

        SimHarness h = arenaMatch();
        int hero = spawnPassive(h, HERO_STRATEGOS, F0, 24, 24);
        HeroRoster roster = state(h).play().heroes();
        int strategosIdx = TemplateSet.builtin()
                .heroIndex(TemplateSet.builtin().byId(HERO_STRATEGOS).netIndex());
        int quarterIdx = TemplateSet.builtin()
                .heroIndex(TemplateSet.builtin().byId(HERO_QUARTERMASTER).netIndex());
        assertThat(roster.empty()).isFalse();
        assertThat(roster.alive(0)).isEqualTo(hero);
        assertThat(roster.hasAlive(0)).isTrue();
        assertThat(roster.hasAlive(1)).isFalse();
        assertThat(roster.isUsed(0, strategosIdx)).isTrue();
        assertThat(roster.isUsed(0, quarterIdx)).isFalse();

        // Save/restore round trip with living hero preserves exact hash and roster state.
        long liveHash = h.core().stateHash();
        MatchSnapshot decodedLive = MatchSnapshotCodec.decode(
                        new Dynamic<>(
                                JsonOps.INSTANCE,
                                MatchSnapshotCodec.encode(
                                        JsonOps.INSTANCE, h.core().snapshot())),
                        Migrations.production())
                .getOrThrow();
        SimHarness restoredLive = SimHarness.restore(decodedLive, TemplateSet.builtin());
        assertThat(restoredLive.core().stateHash()).isEqualTo(liveHash);
        assertThat(state(restoredLive).play().heroes().alive(0)).isEqualTo(hero);
        assertThat(state(restoredLive).play().heroes().isUsed(0, strategosIdx)).isTrue();

        // Death clears living handle while preserving used bit.
        h.submit(P0, new DeleteUnits(UnitSet.of(hero)));
        h.step();
        assertThat(roster.alive(0)).isEqualTo(Handle.NONE);
        assertThat(roster.hasAlive(0)).isFalse();
        assertThat(roster.isUsed(0, strategosIdx)).isTrue();

        long deadHash = h.core().stateHash();
        MatchSnapshot decodedDead = MatchSnapshotCodec.decode(
                        new Dynamic<>(
                                JsonOps.INSTANCE,
                                MatchSnapshotCodec.encode(
                                        JsonOps.INSTANCE, h.core().snapshot())),
                        Migrations.production())
                .getOrThrow();
        SimHarness restoredDead = SimHarness.restore(decodedDead, TemplateSet.builtin());
        assertThat(restoredDead.core().stateHash()).isEqualTo(deadHash);
        assertThat(state(restoredDead).play().heroes().alive(0)).isEqualTo(Handle.NONE);
        assertThat(state(restoredDead).play().heroes().isUsed(0, strategosIdx)).isTrue();
    }

    @Test
    void trainRulesRefuseSecondLivingUsedAndQueuedHeroesAndBatchAboveOne() {
        SimHarness h = arenaMatch();
        int centre = setupCityCentre(h);

        // First hero queues cleanly; while queued, another hero (or duplicate) is refused with HERO_QUEUED.
        CommandResult first = submitAndResult(h, new Train(centre, HERO_STRATEGOS));
        assertThat(first.outcome()).isEqualTo(CommandOutcome.ACCEPTED);

        CommandResult whileQueued = submitAndResult(h, new Train(centre, HERO_QUARTERMASTER));
        assertThat(whileQueued.outcome()).isEqualTo(CommandOutcome.REJECTED);
        assertThat(whileQueued.firstReason()).isEqualTo(RejectReason.HERO_QUEUED);

        // Cancelling the queued hero allows queueing again.
        assertThat(submitAndResult(h, new CancelTrain(centre, 0)).outcome()).isEqualTo(CommandOutcome.ACCEPTED);

        // Batch > 1 for a hero is refused.
        CommandResult batch = submitAndResult(h, new TrainBatch(centre, HERO_STRATEGOS, 2));
        assertThat(batch.outcome()).isEqualTo(CommandOutcome.REJECTED);
        assertThat(batch.firstReason()).isEqualTo(RejectReason.LIMIT);

        // Train hero_strategos to completion (45 s = 900 ticks).
        assertThat(submitAndResult(h, new Train(centre, HERO_STRATEGOS)).outcome())
                .isEqualTo(CommandOutcome.ACCEPTED);
        h.runTicks(950);
        int living = state(h).play().heroes().alive(0);
        assertThat(living).isNotEqualTo(Handle.NONE);

        // While living, training either the same hero or a different hero is refused with HERO_ALIVE.
        assertThat(submitAndResult(h, new Train(centre, HERO_STRATEGOS)).firstReason())
                .isEqualTo(RejectReason.HERO_ALIVE);
        assertThat(submitAndResult(h, new Train(centre, HERO_QUARTERMASTER)).firstReason())
                .isEqualTo(RejectReason.HERO_ALIVE);

        // After hero_strategos dies, training hero_strategos again is refused with HERO_USED, while
        // hero_quartermaster is allowed.
        h.submit(P0, new DeleteUnits(UnitSet.of(living)));
        h.step();
        assertThat(submitAndResult(h, new Train(centre, HERO_STRATEGOS)).firstReason())
                .isEqualTo(RejectReason.HERO_USED);
        assertThat(submitAndResult(h, new Train(centre, HERO_QUARTERMASTER)).outcome())
                .isEqualTo(CommandOutcome.ACCEPTED);
    }

    private static CommandResult submitAndResult(SimHarness h, Command command) {
        h.submit(P0, command);
        h.step();
        return h.events(CommandResult.class).getLast();
    }

    @Test
    void eachDefaultHeroAuraAppliesIntendedStatChangeToIntendedClassWithinRadius() {
        SimHarness h = arenaMatch();
        int soldier = spawnPassive(h, TemplateSet.INFANTRY, F0, 20, 20);
        int archer = spawnPassive(h, ARCHER, F0, 22, 20);
        int horseman = spawnPassive(h, HORSEMAN, F0, 24, 20);
        int worker = spawnPassive(h, TemplateSet.WORKER, F0, 26, 20);
        int enemySoldier = spawnPassive(h, TemplateSet.INFANTRY, F1, 21, 20);

        int soldierIdx = Handle.index(soldier);
        int archerIdx = Handle.index(archer);
        int horseIdx = Handle.index(horseman);
        int workerIdx = Handle.index(worker);
        int enemyIdx = Handle.index(enemySoldier);

        int pathWood = state(h).stats().path("ResourceGatherer/rates/wood/tree");
        int pathGrain = state(h).stats().path("ResourceGatherer/rates/food/grain");
        double baseInfHack = state(h).stats().meleeDamage(soldierIdx, 0);
        double baseInfPierce = state(h).stats().meleeDamage(soldierIdx, 1);
        double baseArcherPierce = state(h).stats().rangedDamage(archerIdx, 1);
        double baseHorseHack = state(h).stats().meleeDamage(horseIdx, 0);
        double baseInfResistHack = state(h).stats().resistance(soldierIdx, 0);
        double baseInfResistPierce = state(h).stats().resistance(soldierIdx, 1);
        double baseWoodRate = state(h).stats().read(workerIdx, pathWood);
        double baseGrainRate = state(h).stats().read(workerIdx, pathGrain);

        int strategos = spawnPassive(h, HERO_STRATEGOS, F0, 20, 22);
        int quartermaster = spawnPassive(h, HERO_QUARTERMASTER, F0, 26, 22);
        int shieldbearer = spawnPassive(h, HERO_SHIELDBEARER, F0, 21, 22);

        // Advance one full period (20 ticks) so all staggered emitters evaluate.
        h.runTicks(20);

        // Strategos: +15% attack to Infantry and Cavalry within 12, not workers or enemies.
        assertThat(state(h).stats().meleeDamage(soldierIdx, 0)).isCloseTo(baseInfHack * 1.15, within(1e-6));
        assertThat(state(h).stats().meleeDamage(soldierIdx, 1)).isCloseTo(baseInfPierce * 1.15, within(1e-6));
        assertThat(state(h).stats().rangedDamage(archerIdx, 1)).isCloseTo(baseArcherPierce * 1.15, within(1e-6));
        assertThat(state(h).stats().meleeDamage(horseIdx, 0)).isCloseTo(baseHorseHack * 1.15, within(1e-6));
        assertThat(state(h).stats().meleeDamage(enemyIdx, 0)).isCloseTo(baseInfHack, within(1e-6));

        // Shieldbearer: +2 hack and pierce armour to Infantry and Cavalry within 10, not workers or enemies.
        assertThat(state(h).stats().resistance(soldierIdx, 0)).isCloseTo(baseInfResistHack + 2, within(1e-6));
        assertThat(state(h).stats().resistance(soldierIdx, 1)).isCloseTo(baseInfResistPierce + 2, within(1e-6));
        assertThat(state(h).stats().resistance(enemyIdx, 0)).isCloseTo(baseInfResistHack, within(1e-6));
        assertThat(state(h).stats().resistance(workerIdx, 0)).isCloseTo(0, within(1e-6));

        // Quartermaster: +20% gather rate to Worker within 16, not soldiers.
        assertThat(state(h).stats().read(workerIdx, pathWood)).isCloseTo(baseWoodRate * 1.2, within(1e-6));
        assertThat(state(h).stats().read(workerIdx, pathGrain)).isCloseTo(baseGrainRate * 1.2, within(1e-6));

        // Move soldier and worker outside all aura radii and step one full period.
        place(state(h), strategos, 80, 80);
        place(state(h), quartermaster, 80, 80);
        place(state(h), shieldbearer, 80, 80);
        h.runTicks(20);
        assertThat(state(h).stats().meleeDamage(soldierIdx, 0)).isCloseTo(baseInfHack, within(1e-6));
        assertThat(state(h).stats().resistance(soldierIdx, 0)).isCloseTo(baseInfResistHack, within(1e-6));
        assertThat(state(h).stats().read(workerIdx, pathWood)).isCloseTo(baseWoodRate, within(1e-6));
    }

    @Test
    void commanderHeroIsOffByDefaultAndSpawnsOneHeroPerFactionWhenEnabled() {
        assertThat(PlayRules.DEFAULTS.commanderHero()).isFalse();
        assertThat(SkirmishSetup.DEFAULTS.commanderHero()).isFalse();

        // Wire round-trip preserves commanderHero without changing defaults encoding.
        SkirmishSetup off = SkirmishSetup.DEFAULTS;
        SkirmishSetup on = new SkirmishSetup(
                off.map(), off.level(), off.resources(), off.populationCap(), off.visibility(), List.of(), false, true);
        assertThat(WireCodec.decode(SkirmishSetup.WIRE, WireCodec.encode(SkirmishSetup.WIRE, on)))
                .isEqualTo(on);
        assertThat(WireCodec.decode(SkirmishSetup.WIRE, WireCodec.encode(SkirmishSetup.WIRE, off)))
                .isEqualTo(off);

        // FullSetupPlan with commanderHero = true spawns hero_strategos beside each faction's civic centre.
        FullSetup full = new FullSetup(
                on,
                FullSetup.MapKind.AUTHORED,
                384,
                0L,
                2,
                Victory.CONQUEST,
                List.of(0, 1),
                List.of(new FullSetup.AiChoice(SkirmishSetup.Level.NORMAL, java.util.Optional.empty())));
        TemplateSet templates = TemplateSet.builtin();
        FullSetupPlan plan = FullSetupPlan.create(full, MatchRules.DEFAULTS, templates);
        assertThat(plan.rules().play().commanderHero()).isTrue();

        List<StartSlot> starts = List.of(new StartSlot(32, 1, 32, 270f), new StartSlot(64, 1, 64, 90f));
        MapManifest manifest = new MapManifest(
                SkirmishSetup.FIRST_SKIRMISH,
                96,
                96,
                0,
                32,
                "minecraft:stone",
                1,
                List.of("minecraft:air", "minecraft:stone"),
                starts,
                java.util.Map.of(),
                1,
                "0".repeat(64));
        String customAi = """
                {"ratio":{"food":3,"wood":1},"build":[],"attack":{"first":480,"every":120,"min":8},"level":{"name":"normal"}}
                """;
        List<Command> cmds = plan.commands(null, manifest, templates, (f, c, ch) -> customAi);

        MatchConfig cfg = plan.config(new MatchId(1), new MatchBounds(96, 96, 0, 31, 1), manifest);
        SimHarness h = SimHarness.builder()
                .size(96, 96)
                .yBand(0, 31, 1)
                .factions(2)
                .rules(cfg.rules())
                .build();
        h.publishAll(VoxelFixtures.flat(96, 96, 32, 1));
        h.step();
        for (Command cmd : cmds) {
            h.submit(PlayerSlot.ADMIN, cmd);
        }
        h.step();

        HeroRoster heroes = state(h).play().heroes();
        int heroIdx = templates.heroIndex(
                Objects.requireNonNull(templates.byId(HERO_STRATEGOS)).netIndex());
        assertThat(heroes.hasAlive(0)).isTrue();
        assertThat(heroes.hasAlive(1)).isTrue();
        assertThat(heroes.isUsed(0, heroIdx)).isTrue();
        assertThat(heroes.isUsed(1, heroIdx)).isTrue();
        assertThat(state(h).identity().templateIndex(Handle.index(heroes.alive(0))))
                .isEqualTo(
                        Objects.requireNonNull(templates.byId(HERO_STRATEGOS)).netIndex());

        // RuleChange toggles commanderHero.
        h.submit(PlayerSlot.ADMIN, new RuleChange("commanderHero", "false"));
        h.step();
        assertThat(state(h).config().rules().play().commanderHero()).isFalse();
    }

    @Test
    void restoreRejectsInvalidAliveHandlesAndDropsUnknownHeroIdsConsistentlyWithRemap() {
        SimHarness h = arenaMatch();
        int f0Hero = spawnPassive(h, HERO_STRATEGOS, F0, 20, 20);
        int f0Inf = spawnPassive(h, TemplateSet.INFANTRY, F0, 22, 20);
        int f1Hero = spawnPassive(h, HERO_QUARTERMASTER, F1, 30, 20);
        JsonObject encoded =
                MatchSnapshotCodec.encode(JsonOps.INSTANCE, h.core().snapshot()).getAsJsonObject();

        // Dead/stale alive handle throws.
        JsonObject deadAlive = encoded.deepCopy();
        deadAlive
                .getAsJsonObject("play")
                .getAsJsonArray("heroes")
                .get(0)
                .getAsJsonObject()
                .addProperty("alive", 0x7FFFF);
        assertThatThrownBy(() -> restoreJson(deadAlive, TemplateSet.builtin()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("no live unit");

        // Alive handle belonging to another faction throws.
        JsonObject wrongFaction = encoded.deepCopy();
        wrongFaction
                .getAsJsonObject("play")
                .getAsJsonArray("heroes")
                .get(0)
                .getAsJsonObject()
                .addProperty("alive", f1Hero);
        assertThatThrownBy(() -> restoreJson(wrongFaction, TemplateSet.builtin()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("belongs to faction");

        // Alive handle whose template is not a hero throws.
        JsonObject nonHero = encoded.deepCopy();
        nonHero.getAsJsonObject("play")
                .getAsJsonArray("heroes")
                .get(0)
                .getAsJsonObject()
                .addProperty("alive", f0Inf);
        assertThatThrownBy(() -> restoreJson(nonHero, TemplateSet.builtin()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("not a hero");

        // Alive handle whose hero template is omitted from used throws.
        JsonObject missingUsed = encoded.deepCopy();
        missingUsed
                .getAsJsonObject("play")
                .getAsJsonArray("heroes")
                .get(0)
                .getAsJsonObject()
                .add("used", new JsonArray());
        assertThatThrownBy(() -> restoreJson(missingUsed, TemplateSet.builtin()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("missing from used");

        // Dead/stale regicide handle throws.
        JsonObject deadRegicide = encoded.deepCopy();
        deadRegicide
                .getAsJsonObject("play")
                .getAsJsonArray("heroes")
                .get(0)
                .getAsJsonObject()
                .addProperty("regicide", 0x7FFFF);
        assertThatThrownBy(() -> restoreJson(deadRegicide, TemplateSet.builtin()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("regicide")
                .hasMessageContaining("no live unit");

        // Unknown / retired hero id in used is dropped without error on both restore and content swap (remap).
        h.submit(P0, new DeleteUnits(UnitSet.of(f0Hero)));
        h.step();
        JsonObject withRetiredId =
                MatchSnapshotCodec.encode(JsonOps.INSTANCE, h.core().snapshot()).getAsJsonObject();
        withRetiredId
                .getAsJsonObject("play")
                .getAsJsonArray("heroes")
                .get(0)
                .getAsJsonObject()
                .getAsJsonArray("used")
                .add("strategos:unit/retired_hero");
        SimHarness restored = restoreJson(withRetiredId, TemplateSet.builtin());
        int strategosIdx = TemplateSet.builtin()
                .heroIndex(TemplateSet.builtin().byId(HERO_STRATEGOS).netIndex());
        assertThat(state(restored).play().heroes().isUsed(0, strategosIdx)).isTrue();
        assertThat(Long.bitCount(state(restored).play().heroes().usedMask(0))).isEqualTo(1);

        // Content swap (remap) dropping Hero class from a dead hero drops its used bit cleanly without throwing.
        List<TemplateCompiler.Flat> flats = new ArrayList<>();
        for (UnitTemplate t : TemplateSet.builtin().all()) {
            JsonObject json = Objects.requireNonNull(TemplateSet.builtin().flattened(t.id()));
            if (t.id().equals(HERO_STRATEGOS)) {
                json.getAsJsonObject("Identity").addProperty("classes", "Unit Infantry Organic");
            }
            flats.add(new TemplateCompiler.Flat(t.id(), t.netIndex(), json));
        }
        TemplateSet withoutStrategosHero = TemplateCompiler.fromFlattened(
                        flats,
                        TemplateSet.builtin().techs().stream()
                                .map(TemplateCompiler.TechFlat::of)
                                .toList())
                .set();
        restored.schedule(restored.tick() + 1, new ContentSwap(withoutStrategosHero));
        restored.step();
        assertThat(state(restored).play().heroes().usedMask(0)).isZero();
    }

    @Test
    void eachHeroAuraAppliesJustInsideAndNotJustOutsideItsRadius() {
        SimHarness h = arenaMatch();
        int quartermaster = spawnPassive(h, HERO_QUARTERMASTER, F0, 20, 20);
        int workerIn = spawnPassive(h, TemplateSet.WORKER, F0, 35.9, 20);
        int workerOut = spawnPassive(h, TemplateSet.WORKER, F0, 36.1, 20);

        int shieldbearer = spawnPassive(h, HERO_SHIELDBEARER, F0, 20, 60);
        int infShieldIn = spawnPassive(h, TemplateSet.INFANTRY, F0, 29.9, 60);
        int infShieldOut = spawnPassive(h, TemplateSet.INFANTRY, F0, 30.1, 60);

        int strategos = spawnPassive(h, HERO_STRATEGOS, F0, 60, 20);
        int infStratIn = spawnPassive(h, TemplateSet.INFANTRY, F0, 71.9, 20);
        int infStratOut = spawnPassive(h, TemplateSet.INFANTRY, F0, 72.1, 20);

        int pathWood = state(h).stats().path("ResourceGatherer/rates/wood/tree");
        double baseWood = state(h).stats().read(Handle.index(workerOut), pathWood);
        double baseResistHack = state(h).stats().resistance(Handle.index(infShieldOut), 0);
        double baseResistPierce = state(h).stats().resistance(Handle.index(infShieldOut), 1);
        double baseMeleeHack = state(h).stats().meleeDamage(Handle.index(infStratOut), 0);

        h.runTicks(20);

        // Quartermaster radius 16: 15.9 inside, 16.1 outside.
        assertThat(state(h).play().auras().targetsOf(quartermaster, "logistics"))
                .containsExactly(workerIn);
        assertThat(state(h).stats().read(Handle.index(workerIn), pathWood)).isCloseTo(baseWood * 1.2, within(1e-6));
        assertThat(state(h).stats().read(Handle.index(workerOut), pathWood)).isCloseTo(baseWood, within(1e-6));

        // Shieldbearer radius 10: 9.9 inside, 10.1 outside.
        assertThat(state(h).play().auras().targetsOf(shieldbearer, "aegis")).contains(infShieldIn);
        assertThat(state(h).play().auras().targetsOf(shieldbearer, "aegis")).doesNotContain(infShieldOut);
        assertThat(state(h).stats().resistance(Handle.index(infShieldIn), 0))
                .isCloseTo(baseResistHack + 2, within(1e-6));
        assertThat(state(h).stats().resistance(Handle.index(infShieldIn), 1))
                .isCloseTo(baseResistPierce + 2, within(1e-6));
        assertThat(state(h).stats().resistance(Handle.index(infShieldOut), 0)).isCloseTo(baseResistHack, within(1e-6));

        // Strategos radius 12: 11.9 inside, 12.1 outside.
        assertThat(state(h).play().auras().targetsOf(strategos, "battle_cry")).contains(infStratIn);
        assertThat(state(h).play().auras().targetsOf(strategos, "battle_cry")).doesNotContain(infStratOut);
        assertThat(state(h).stats().meleeDamage(Handle.index(infStratIn), 0))
                .isCloseTo(baseMeleeHack * 1.15, within(1e-6));
        assertThat(state(h).stats().meleeDamage(Handle.index(infStratOut), 0)).isCloseTo(baseMeleeHack, within(1e-6));
    }

    private static SimHarness restoreJson(JsonObject json, TemplateSet templates) {
        return SimHarness.restore(
                MatchSnapshotCodec.decode(new Dynamic<>(JsonOps.INSTANCE, json), Migrations.production())
                        .getOrThrow(),
                templates);
    }
}
