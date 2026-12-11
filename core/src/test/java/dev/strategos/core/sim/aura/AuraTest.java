package dev.strategos.core.sim.aura;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.Dynamic;
import com.mojang.serialization.JsonOps;
import dev.strategos.core.content.AuraDef;
import dev.strategos.core.content.TemplateCompiler;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.content.UnitTemplate;
import dev.strategos.core.protocol.DeleteUnits;
import dev.strategos.core.protocol.Garrison;
import dev.strategos.core.protocol.SetStance;
import dev.strategos.core.protocol.SpawnBuilding;
import dev.strategos.core.protocol.SpawnUnits;
import dev.strategos.core.protocol.Target;
import dev.strategos.core.protocol.Ungarrison;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.protocol.UseAbility;
import dev.strategos.core.shared.AbilityId;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.Stance;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.shared.Victory;
import dev.strategos.core.sim.ContentSwap;
import dev.strategos.core.sim.KernelAccess;
import dev.strategos.core.sim.MatchRules;
import dev.strategos.core.sim.MatchSnapshot;
import dev.strategos.core.sim.MatchState;
import dev.strategos.core.sim.PlayRules;
import dev.strategos.core.sim.UnitCreated;
import dev.strategos.core.sim.garrison.Garrisons;
import dev.strategos.core.sim.journal.JournalExport;
import dev.strategos.core.sim.journal.JournalFormat;
import dev.strategos.core.sim.persist.MatchSnapshotCodec;
import dev.strategos.core.sim.persist.Migrations;
import dev.strategos.core.testkit.JournalFiles;
import dev.strategos.core.testkit.ReplayRunner;
import dev.strategos.core.testkit.ReplayRunner.ReplayReport;
import dev.strategos.core.testkit.SimHarness;
import dev.strategos.core.testkit.VoxelFixtures;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.junit.jupiter.api.Test;

/**
 * CMB-14 (M14 §2.5): L1 verification of {@link AuraSystem} and {@link AuraStore} — staggered cadence, range entry and
 * exit, non-stacking same aura vs stacking distinct auras, own/allied and target-class filters, emitter and covered
 * unit death, save/restore round-trip hash equality, content swap, and zero impact on matches without auras.
 */
class AuraTest {
    private static final FactionSlot F0 = new FactionSlot(0);
    private static final FactionSlot F1 = new FactionSlot(1);
    private static final FactionSlot F2 = new FactionSlot(2);
    private static final TemplateId HORSEMAN = new TemplateId("strategos:unit/horseman");
    private static final TemplateId ARCHER = new TemplateId("strategos:unit/archer");
    private static final TemplateId RAM = new TemplateId("strategos:unit/ram");

    private static final String HORSEMAN_AURAS = """
            {
              "inspire": {
                "radius": 6,
                "classes": "Infantry",
                "affects": "own",
                "modifiers": [ { "path": "Attack/Melee/hack", "op": "add", "value": 5 } ]
              }
            }
            """;

    private static final String ARCHER_AURAS = """
            {
              "march": {
                "radius": 8,
                "period": 10,
                "classes": "Infantry",
                "affects": "allied",
                "modifiers": [
                  { "path": "Attack/Melee/hack", "op": "add", "value": 3 },
                  { "path": "UnitMotion/walkSpeed", "op": "mul", "value": 1.25 }
                ]
              }
            }
            """;

    private static final String RAM_AURAS = """
            {
              "shield_wall": {
                "radius": 6,
                "period": 5,
                "classes": "Infantry+!Archer",
                "affects": "own",
                "modifiers": [ { "path": "Resistance/hack", "op": "add", "value": 2 } ]
              }
            }
            """;

    private static final String INFANTRY_ABILITY = """
            {
              "rally": {
                "target": "none",
                "cooldown": 100,
                "effects": [
                  {
                    "kind": "apply_modifiers",
                    "params": {
                      "ticks": 40,
                      "modifiers": [ { "path": "Attack/Melee/hack", "op": "add", "value": 2 } ]
                    }
                  }
                ]
              }
            }
            """;

    private static TemplateSet withAuras(boolean includeArcher, boolean includeRam, boolean includeAbility) {
        List<TemplateCompiler.Flat> flats = new ArrayList<>();
        for (UnitTemplate t : TemplateSet.builtin().all()) {
            JsonObject json = Objects.requireNonNull(TemplateSet.builtin().flattened(t.id()));
            if (t.id().equals(HORSEMAN)) {
                json.add("Auras", JsonParser.parseString(HORSEMAN_AURAS));
            } else if (includeArcher && t.id().equals(ARCHER)) {
                json.add("Auras", JsonParser.parseString(ARCHER_AURAS));
            } else if (includeRam && t.id().equals(RAM)) {
                json.add("Auras", JsonParser.parseString(RAM_AURAS));
            } else if (includeAbility && t.id().equals(TemplateSet.INFANTRY)) {
                json.add("Abilities", JsonParser.parseString(INFANTRY_ABILITY));
            }
            flats.add(new TemplateCompiler.Flat(t.id(), t.netIndex(), json));
        }
        TemplateCompiler.Result result = TemplateCompiler.fromFlattened(
                flats,
                TemplateSet.builtin().techs().stream()
                        .map(TemplateCompiler.TechFlat::of)
                        .toList());
        assertThat(result.problems()).isEmpty();
        return result.set();
    }

    private static SimHarness match(TemplateSet set, int factions) {
        return SimHarness.builder()
                .factions(factions)
                .templates(set)
                .rules(MatchRules.DEFAULTS.withPlay(new PlayRules(Victory.NONE, true, true, false)))
                .build();
    }

    private static SimHarness arenaMatch(TemplateSet set, int factions) {
        SimHarness h = SimHarness.builder()
                .size(64, 64)
                .yBand(0, 31, 1)
                .factions(factions)
                .templates(set)
                .rules(MatchRules.DEFAULTS.withPlay(new PlayRules(Victory.NONE, true, true, false)))
                .build();
        h.publishAll(VoxelFixtures.flat(64, 64, 32, 1));
        h.step();
        return h;
    }

    private static MatchState state(SimHarness h) {
        return KernelAccess.state(h.core());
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

    @Test
    void appliesOnEvaluationTickNotBeforeAndExpiresOnePeriodAfterLeaving() {
        TemplateSet set = withAuras(false, false, false);
        SimHarness h = match(set, 2);
        // Spawn target first (slot 0) so emitter takes slot 1 -> evaluates at tick % 20 == 1.
        int target = spawnPassive(h, TemplateSet.INFANTRY, F0, 10, 16);
        int emitter = spawnPassive(h, HORSEMAN, F0, 12, 16);
        assertThat(Handle.index(emitter)).isEqualTo(1);
        double baseHack = state(h).stats().meleeDamage(Handle.index(target), 0);

        // Before evaluation tick 21, target does not have the aura modifier.
        while (h.tick() < 20) {
            h.step();
            assertThat(state(h).stats().meleeDamage(Handle.index(target), 0)).isEqualTo(baseHack);
            assertThat(state(h).play().auras().empty()).isTrue();
        }
        // Tick 21: emitter slot 1 evaluates (1 % 20 == 21 % 20).
        h.step();
        assertThat(h.tick()).isEqualTo(21);
        assertThat(state(h).stats().meleeDamage(Handle.index(target), 0)).isEqualTo(baseHack + 5);
        // Horseman is Cavalry (not Infantry), so it does not cover itself.
        assertThat(state(h).play().auras().coverCount(emitter, "inspire")).isZero();

        // Move target out of range (radius 6) right after tick 21.
        place(state(h), target, 25, 16);
        // Must remain covered until the next evaluation tick (tick 41).
        while (h.tick() < 40) {
            h.step();
            assertThat(state(h).stats().meleeDamage(Handle.index(target), 0))
                    .as("stays buffed until next eval tick at 41 (tick=%d)", h.tick())
                    .isEqualTo(baseHack + 5);
        }
        h.step();
        assertThat(h.tick()).isEqualTo(41);
        assertThat(state(h).stats().meleeDamage(Handle.index(target), 0))
                .as("removed on next eval tick 41")
                .isEqualTo(baseHack);
        assertThat(state(h).play().auras().empty()).isTrue();
        h.assertInvariants();
    }

    @Test
    void sameAuraNeverStacksWhileTwoDifferentAurasOnSameStatStack() {
        TemplateSet set = withAuras(true, false, false);
        SimHarness h = match(set, 2);
        int target = spawnPassive(h, TemplateSet.INFANTRY, F0, 10, 16); // slot 0
        int emitterA = spawnPassive(h, HORSEMAN, F0, 12, 16); // slot 1 (inspire, period 20)
        int emitterB = spawnPassive(h, HORSEMAN, F0, 13, 16); // slot 2 (inspire, period 20)
        int archer = spawnPassive(h, ARCHER, F0, 11, 16); // slot 3 (march, period 10)
        double baseHack = state(h).stats().meleeDamage(Handle.index(target), 0);

        // Run past tick 23 so slot 1 (tick 21), slot 2 (tick 22), and slot 3 (tick 23) have all evaluated.
        while (h.tick() < 23) {
            h.step();
        }
        assertThat(state(h).play().auras().coverCount(target, "inspire")).isEqualTo(2);
        assertThat(state(h).play().auras().coverCount(target, "march")).isEqualTo(1);
        // inspire (+5 once, not +10) + march (+3) = +8.
        assertThat(state(h).stats().meleeDamage(Handle.index(target), 0)).isEqualTo(baseHack + 8);

        // Move emitterA out of range and step past emitterA's next eval tick (41); inspire stays via emitterB.
        place(state(h), emitterA, 28, 16);
        while (h.tick() < 41) {
            h.step();
        }
        assertThat(state(h).play().auras().coverCount(target, "inspire")).isEqualTo(1);
        assertThat(state(h).stats().meleeDamage(Handle.index(target), 0)).isEqualTo(baseHack + 8);

        // Move emitterB out of range and step past emitterB's next eval tick (42); inspire is removed, march stays.
        place(state(h), emitterB, 28, 16);
        h.step();
        assertThat(h.tick()).isEqualTo(42);
        assertThat(state(h).play().auras().coverCount(target, "inspire")).isZero();
        assertThat(state(h).stats().meleeDamage(Handle.index(target), 0)).isEqualTo(baseHack + 3);
        assertThat(Handle.index(archer)).isEqualTo(3);
        h.assertInvariants();
    }

    @Test
    void ownVsAlliedAndTargetClassFiltersIncludingSelfMatch() {
        TemplateSet set = withAuras(true, true, false);
        SimHarness h = match(set, 3);
        KernelAccess.teams(state(h), 0, 0, 1); // F0 and F1 allied; F2 enemy.

        int ownInfantry = spawnPassive(h, TemplateSet.INFANTRY, F0, 10, 16); // slot 0
        double baseInfHack = state(h).stats().meleeDamage(Handle.index(ownInfantry), 0);
        double baseInfWalk = state(h).stats().walkSpeed(Handle.index(ownInfantry));
        double baseInfRes = state(h).stats().resistance(Handle.index(ownInfantry), 0);
        int alliedInfantry = spawnPassive(h, TemplateSet.INFANTRY, F1, 11, 16); // slot 1
        int enemyInfantry = spawnPassive(h, TemplateSet.INFANTRY, F2, 12, 16); // slot 2
        int f0Horse = spawnPassive(h, HORSEMAN, F0, 10, 17); // slot 3: inspire (own, Infantry)
        double baseHorseHack = state(h).stats().meleeDamage(Handle.index(f0Horse), 0);
        int f0Archer = spawnPassive(h, ARCHER, F0, 11, 17); // slot 4: march (allied, Infantry, period 10)
        double baseArcherWalk = state(h).stats().walkSpeed(Handle.index(f0Archer));
        double baseArcherRes = state(h).stats().resistance(Handle.index(f0Archer), 0);
        int f0Ram = spawnPassive(h, RAM, F0, 12, 17); // slot 5: shield_wall (own, Infantry+!Archer, period 5)
        int f0Worker = spawnPassive(h, TemplateSet.WORKER, F0, 12, 18); // slot 6: Worker
        double baseWorkerWalk = state(h).stats().walkSpeed(Handle.index(f0Worker));

        while (h.tick() < 25) {
            h.step();
        }
        // F0 infantry gets inspire (+5) + march (+3 hack, *1.25 walk) + shield_wall (+2 hack res).
        assertThat(state(h).stats().meleeDamage(Handle.index(ownInfantry), 0)).isEqualTo(baseInfHack + 8);
        assertThat(state(h).stats().walkSpeed(Handle.index(ownInfantry))).isCloseTo(baseInfWalk * 1.25, within(1e-12));
        assertThat(state(h).stats().resistance(Handle.index(ownInfantry), 0)).isEqualTo(baseInfRes + 2);

        // Allied F1 infantry gets F0 archer's allied "march" (+3 hack, *1.25 walk), NOT own-only inspire or
        // shield_wall.
        assertThat(state(h).stats().meleeDamage(Handle.index(alliedInfantry), 0))
                .isEqualTo(baseInfHack + 3);
        assertThat(state(h).stats().walkSpeed(Handle.index(alliedInfantry)))
                .isCloseTo(baseInfWalk * 1.25, within(1e-12));
        assertThat(state(h).stats().resistance(Handle.index(alliedInfantry), 0)).isEqualTo(baseInfRes);

        // Enemy F2 infantry gets none of F0's auras.
        assertThat(state(h).stats().meleeDamage(Handle.index(enemyInfantry), 0)).isEqualTo(baseInfHack);
        assertThat(state(h).stats().walkSpeed(Handle.index(enemyInfantry))).isEqualTo(baseInfWalk);
        assertThat(state(h).stats().resistance(Handle.index(enemyInfantry), 0)).isEqualTo(baseInfRes);

        // F0 archer matches Infantry on its own "march" aura, so it affects itself!
        assertThat(state(h).stats().walkSpeed(Handle.index(f0Archer)))
                .as("emitter affects itself when its own classes match")
                .isCloseTo(baseArcherWalk * 1.25, within(1e-12));
        // F0 archer is excluded from shield_wall ("Infantry+!Archer").
        assertThat(state(h).stats().resistance(Handle.index(f0Archer), 0)).isEqualTo(baseArcherRes);

        // F0 horseman is Cavalry (not Infantry): does not match its own "inspire".
        assertThat(state(h).stats().meleeDamage(Handle.index(f0Horse), 0)).isEqualTo(baseHorseHack);
        // F0 worker is not Infantry: untouched by march.
        assertThat(state(h).stats().walkSpeed(Handle.index(f0Worker))).isEqualTo(baseWorkerWalk);
        assertThat(Handle.index(f0Ram)).isEqualTo(5);
        h.assertInvariants();
    }

    @Test
    void emitterDeathReleasesSameTickAndCoveredDeathDropsCleanly() {
        TemplateSet set = withAuras(false, false, false);
        SimHarness h = match(set, 2);
        int targetA = spawnPassive(h, TemplateSet.INFANTRY, F0, 10, 16); // slot 0
        int targetB = spawnPassive(h, TemplateSet.INFANTRY, F0, 11, 16); // slot 1
        int emitter = spawnPassive(h, HORSEMAN, F0, 12, 16); // slot 2 -> evaluates at tick 22
        double baseHack = state(h).stats().meleeDamage(Handle.index(targetB), 0);

        while (h.tick() < 22) {
            h.step();
        }
        assertThat(state(h).stats().meleeDamage(Handle.index(targetA), 0)).isEqualTo(baseHack + 5);
        assertThat(state(h).stats().meleeDamage(Handle.index(targetB), 0)).isEqualTo(baseHack + 5);

        // Covered unit targetA dies: its entries are dropped cleanly without touching its stats after death.
        state(h).removeUnit(targetA);
        assertThat(state(h).entities().isAlive(targetA)).isFalse();
        assertThat(state(h).play().auras().coverCount(targetA, "inspire")).isZero();
        assertThat(state(h).play().auras().targetsOf(emitter, "inspire")).containsExactly(targetB);

        // Emitter dies: its remaining cover on targetB is released on the same tick (not 20 ticks later).
        state(h).removeUnit(emitter);
        assertThat(state(h).stats().meleeDamage(Handle.index(targetB), 0))
                .as("emitter removal releases covers on the same tick")
                .isEqualTo(baseHack);
        assertThat(state(h).play().auras().empty()).isTrue();
        h.step();
        h.assertInvariants();
    }

    @Test
    void saveRestoreRoundTripMidCoverPreservesHashAndStatsAndDisjointAbilitySources() {
        TemplateSet set = withAuras(true, false, true);
        SimHarness h = match(set, 2);
        int inf = spawnPassive(h, TemplateSet.INFANTRY, F0, 10, 16); // slot 0
        int horse = spawnPassive(h, HORSEMAN, F0, 12, 16); // slot 1 -> inspire at tick 21
        int archer = spawnPassive(h, ARCHER, F0, 11, 16); // slot 2 -> march at tick 22
        double baseHack = state(h).stats().meleeDamage(Handle.index(inf), 0);

        while (h.tick() < 22) {
            h.step();
        }
        // Also activate ability "rally" (+2 hack) to prove disjoint source ids with abilities.
        h.submit(new PlayerSlot(0), UseAbility.replace(UnitSet.of(inf), new AbilityId("rally"), Target.none()));
        h.step();
        assertThat(state(h).stats().meleeDamage(Handle.index(inf), 0)).isEqualTo(baseHack + 5 + 3 + 2);
        assertThat(AuraDef.source(0)).isGreaterThan(Integer.MIN_VALUE + 4095);

        MatchSnapshot raw = h.core().snapshot();
        JsonObject encoded = MatchSnapshotCodec.encode(JsonOps.INSTANCE, raw).getAsJsonObject();
        assertThat(encoded.getAsJsonObject("play").has("auras")).isTrue();
        MatchSnapshot decoded = MatchSnapshotCodec.decode(
                        new Dynamic<>(JsonOps.INSTANCE, encoded), Migrations.production())
                .getOrThrow();

        SimHarness restored = SimHarness.restore(decoded, set);
        assertThat(restored.stateHash()).isEqualTo(h.stateHash());
        assertThat(state(restored).stats().meleeDamage(Handle.index(inf), 0))
                .isEqualTo(state(h).stats().meleeDamage(Handle.index(inf), 0));
        assertThat(state(restored).play().auras().coverCount(inf, "inspire"))
                .isEqualTo(state(h).play().auras().coverCount(inf, "inspire"));
        assertThat(state(restored).play().auras().targetsOf(horse, "inspire"))
                .isEqualTo(state(h).play().auras().targetsOf(horse, "inspire"));
        assertThat(state(restored).play().auras().targetsOf(archer, "march"))
                .isEqualTo(state(h).play().auras().targetsOf(archer, "march"));

        // Stepping both matches forward produces identical hashes.
        h.runTicks(25);
        restored.runTicks(25);
        assertThat(restored.stateHash()).isEqualTo(h.stateHash());

        // Bad restore rows are rejected cleanly.
        JsonObject badEmitter = encoded.deepCopy();
        badEmitter
                .getAsJsonObject("play")
                .getAsJsonObject("auras")
                .getAsJsonArray("rows")
                .get(0)
                .getAsJsonObject()
                .addProperty("emitter", 0x7FFFF);
        assertThatThrownBy(() -> SimHarness.restore(
                        MatchSnapshotCodec.decode(new Dynamic<>(JsonOps.INSTANCE, badEmitter), Migrations.production())
                                .getOrThrow(),
                        set))
                .hasMessageContaining("no live unit");
        h.assertInvariants();
    }

    @Test
    void emptyAuraStoreLeavesSnapshotHashAndGoldenJournalBitIdentical() throws IOException {
        SimHarness plain = match(TemplateSet.builtin(), 2);
        spawnPassive(plain, TemplateSet.INFANTRY, F0, 10, 16);
        long beforeHash = plain.stateHash();
        plain.runTicks(30);
        assertThat(state(plain).play().auras().empty()).isTrue();
        JsonObject json = MatchSnapshotCodec.encode(
                        JsonOps.INSTANCE, plain.core().snapshot())
                .getAsJsonObject();
        assertThat(json.has("play") && json.getAsJsonObject("play").has("auras"))
                .isFalse();
        assertThat(plain.stateHash()).isNotEqualTo(beforeHash);

        // Pin against an existing golden journal to prove zero hash perturbation when no auras exist.
        String resource = "/journals/canary" + JournalFiles.EXTENSION;
        JournalExport golden;
        try (InputStream in = AuraTest.class.getResourceAsStream(resource)) {
            assertThat(in).isNotNull();
            golden = JournalFormat.decode(in.readAllBytes());
        }
        ReplayReport report = ReplayRunner.check(golden.journal(), TemplateSet.builtin(), golden.liveHash());
        assertThat(report.ok()).as("canary golden replay: %s", report.message()).isTrue();
    }

    @Test
    void contentSwapReappliesActiveAurasUnderNewIndices() {
        TemplateSet before = withAuras(false, false, false); // only "inspire" (index 0)
        TemplateSet after = withAuras(true, true, false); // "inspire" (0), "march" (1), "shield_wall" (2)
        SimHarness h = match(before, 2);
        int target = spawnPassive(h, TemplateSet.INFANTRY, F0, 10, 16); // slot 0
        spawnPassive(h, HORSEMAN, F0, 12, 16); // slot 1 -> evaluates at tick 21
        double baseHack = state(h).stats().meleeDamage(Handle.index(target), 0);
        while (h.tick() < 21) {
            h.step();
        }
        assertThat(state(h).stats().meleeDamage(Handle.index(target), 0)).isEqualTo(baseHack + 5);

        h.schedule(h.tick() + 1, new ContentSwap(after));
        h.step();
        assertThat(state(h).templates().auras()).hasSize(before.auras().size() + 2);
        assertThat(state(h).stats().meleeDamage(Handle.index(target), 0)).isEqualTo(baseHack + 5);
        h.assertInvariants();
    }

    @Test
    void contentSwapRemovingAuraFromEmitterWhileKeepingInSetDropsRowAndModifiers() {
        TemplateSet before = withAuras(true, false, false); // HORSEMAN: inspire, ARCHER: march
        // Move "inspire" from HORSEMAN to RAM so the aura stays in the set while HORSEMAN loses it.
        List<TemplateCompiler.Flat> flats = new ArrayList<>();
        for (UnitTemplate t : TemplateSet.builtin().all()) {
            JsonObject json = Objects.requireNonNull(TemplateSet.builtin().flattened(t.id()));
            if (t.id().equals(ARCHER)) {
                json.add("Auras", JsonParser.parseString(ARCHER_AURAS));
            } else if (t.id().equals(RAM)) {
                json.add("Auras", JsonParser.parseString(HORSEMAN_AURAS));
            }
            flats.add(new TemplateCompiler.Flat(t.id(), t.netIndex(), json));
        }
        TemplateCompiler.Result compiled = TemplateCompiler.fromFlattened(
                flats,
                TemplateSet.builtin().techs().stream()
                        .map(TemplateCompiler.TechFlat::of)
                        .toList());
        assertThat(compiled.problems()).isEmpty();
        TemplateSet after = compiled.set();
        assertThat(after.auraIndex("inspire")).isGreaterThanOrEqualTo(0);

        SimHarness h = match(before, 2);
        int inf = spawnPassive(h, TemplateSet.INFANTRY, F0, 10, 16); // slot 0
        int horse = spawnPassive(h, HORSEMAN, F0, 12, 16); // slot 1 -> inspire at tick 21
        spawnPassive(h, ARCHER, F0, 11, 16); // slot 2 -> march at tick 22
        double baseHack = state(h).stats().meleeDamage(Handle.index(inf), 0);
        while (h.tick() < 22) {
            h.step();
        }
        assertThat(state(h).stats().meleeDamage(Handle.index(inf), 0)).isEqualTo(baseHack + 5 + 3);

        h.schedule(h.tick() + 1, new ContentSwap(after));
        h.step();
        assertThat(state(h).play().auras().targetsOf(horse, "inspire")).isEmpty();
        assertThat(state(h).play().auras().coverCount(inf, "inspire")).isZero();
        assertThat(state(h).play().auras().coverCount(inf, "march")).isEqualTo(1);
        assertThat(state(h).stats().meleeDamage(Handle.index(inf), 0)).isEqualTo(baseHack + 3);
        int inspireIdx = after.auraIndex("inspire");
        assertThat(state(h).play().auras().save(state(h)).rows())
                .noneMatch(r -> r.emitter() == horse && r.aura() == inspireIdx);

        h.runTicks(30);
        assertThat(state(h).play().auras().coverCount(inf, "inspire")).isZero();
        assertThat(state(h).stats().meleeDamage(Handle.index(inf), 0)).isEqualTo(baseHack + 3);
        h.assertInvariants();
    }

    @Test
    void garrisonedEmitterReleasesCoversOnNextEvalAndReappliesAfterUngarrison() {
        TemplateSet set = withAuras(true, false, false);
        SimHarness h = arenaMatch(set, 2);
        h.submit(PlayerSlot.ADMIN, new SpawnBuilding(new TemplateId("strategos:building/civic_centre"), F0, 32, 32, 0));
        h.step();
        int centre = state(h).buildings().handles()[0];
        int[] door = Objects.requireNonNull(Garrisons.door(state(h), centre));

        int inf = spawnPassive(h, TemplateSet.INFANTRY, F0, door[0] + 0.5, door[1] + 2.5); // slot 0
        int archer = spawnPassive(h, ARCHER, F0, door[0] + 0.5, door[1] + 1.5); // slot 1 -> march period 10
        double baseInfWalk = state(h).stats().walkSpeed(Handle.index(inf));

        while (h.tick() < 11) {
            h.step();
        }
        assertThat(state(h).stats().walkSpeed(Handle.index(inf))).isCloseTo(baseInfWalk * 1.25, within(1e-12));
        assertThat(state(h).play().auras().coverCount(inf, "march")).isEqualTo(1);

        h.submit(new PlayerSlot(0), new Garrison(UnitSet.of(archer), centre));
        assertThat(h.runUntil(() -> state(h).garrison().inside(Handle.index(archer)), 200))
                .isTrue();
        // Step to the archer's next evaluation tick (slot 1 % 10 == tick % 10).
        do {
            h.step();
        } while (h.tick() % 10 != 1);
        assertThat(state(h).play().auras().coverCount(inf, "march")).isZero();
        assertThat(state(h).play().auras().empty()).isTrue();
        assertThat(state(h).stats().walkSpeed(Handle.index(inf))).isEqualTo(baseInfWalk);

        h.submit(new PlayerSlot(0), new Ungarrison(centre, UnitSet.of(archer)));
        assertThat(h.runUntil(() -> !state(h).garrisoned(Handle.index(archer)), 20))
                .isTrue();
        do {
            h.step();
        } while (h.tick() % 10 != 1);
        assertThat(state(h).play().auras().coverCount(inf, "march")).isEqualTo(1);
        assertThat(state(h).stats().walkSpeed(Handle.index(inf))).isCloseTo(baseInfWalk * 1.25, within(1e-12));
        h.assertInvariants();
    }

    @Test
    void garrisonedTargetIsReleasedAndUncoveredWhileInside() {
        TemplateSet set = withAuras(false, false, false);
        SimHarness h = arenaMatch(set, 2);
        h.submit(PlayerSlot.ADMIN, new SpawnBuilding(new TemplateId("strategos:building/civic_centre"), F0, 32, 32, 0));
        h.step();
        int centre = state(h).buildings().handles()[0];
        int[] door = Objects.requireNonNull(Garrisons.door(state(h), centre));

        int inf = spawnPassive(h, TemplateSet.INFANTRY, F0, door[0] + 0.5, door[1] + 1.5); // slot 0
        int horse = spawnPassive(h, HORSEMAN, F0, door[0] + 1.5, door[1] + 1.5); // slot 1 -> inspire period 20
        double baseHack = state(h).stats().meleeDamage(Handle.index(inf), 0);

        while (h.tick() < 21) {
            h.step();
        }
        assertThat(state(h).play().auras().coverCount(inf, "inspire")).isEqualTo(1);
        assertThat(state(h).stats().meleeDamage(Handle.index(inf), 0)).isEqualTo(baseHack + 5);

        h.submit(new PlayerSlot(0), new Garrison(UnitSet.of(inf), centre));
        assertThat(h.runUntil(() -> state(h).garrison().inside(Handle.index(inf)), 200))
                .isTrue();
        do {
            h.step();
        } while (h.tick() % 20 != 1);
        assertThat(state(h).play().auras().coverCount(inf, "inspire")).isZero();
        assertThat(state(h).play().auras().targetsOf(horse, "inspire")).isEmpty();
        assertThat(state(h).stats().meleeDamage(Handle.index(inf), 0)).isEqualTo(baseHack);

        h.runTicks(25);
        assertThat(state(h).play().auras().coverCount(inf, "inspire")).isZero();

        h.submit(new PlayerSlot(0), new Ungarrison(centre, UnitSet.of(inf)));
        assertThat(h.runUntil(() -> !state(h).garrisoned(Handle.index(inf)), 20))
                .isTrue();
        do {
            h.step();
        } while (h.tick() % 20 != 1);
        assertThat(state(h).play().auras().coverCount(inf, "inspire")).isEqualTo(1);
        assertThat(state(h).stats().meleeDamage(Handle.index(inf), 0)).isEqualTo(baseHack + 5);
        h.assertInvariants();
    }

    @Test
    void coveredUnitDeathAndSlotReuseBeforeNextEvalLeavesNoStaleModifier() {
        TemplateSet set = withAuras(false, false, false);
        SimHarness h = match(set, 2);
        int targetA = spawnPassive(h, TemplateSet.INFANTRY, F0, 10, 16); // slot 0
        int targetB = spawnPassive(h, TemplateSet.INFANTRY, F0, 11, 16); // slot 1
        int emitter = spawnPassive(h, HORSEMAN, F0, 12, 16); // slot 2 -> evals at tick % 20 == 2
        double baseHack = state(h).stats().meleeDamage(Handle.index(targetA), 0);

        while (h.tick() < 22) {
            h.step();
        }
        assertThat(state(h).stats().meleeDamage(Handle.index(targetA), 0)).isEqualTo(baseHack + 5);
        assertThat(state(h).stats().meleeDamage(Handle.index(targetB), 0)).isEqualTo(baseHack + 5);

        // Kill targetA and reuse its slot out of range before emitter's next evaluation tick (42).
        state(h).removeUnit(targetA);
        int newcomer = spawnPassive(h, TemplateSet.INFANTRY, F0, 28, 16);
        assertThat(Handle.index(newcomer)).isEqualTo(Handle.index(targetA));
        assertThat(Handle.generation(newcomer)).isNotEqualTo(Handle.generation(targetA));

        assertThat(state(h).stats().meleeDamage(Handle.index(newcomer), 0)).isEqualTo(baseHack);
        assertThat(state(h).play().auras().coverCount(newcomer, "inspire")).isZero();
        assertThat(state(h).play().auras().coverCount(targetB, "inspire")).isEqualTo(1);
        assertThat(state(h).play().auras().targetsOf(emitter, "inspire")).containsExactly(targetB);

        while (h.tick() < 42) {
            h.step();
        }
        assertThat(state(h).stats().meleeDamage(Handle.index(newcomer), 0)).isEqualTo(baseHack);
        assertThat(state(h).play().auras().coverCount(newcomer, "inspire")).isZero();
        assertThat(state(h).play().auras().coverCount(targetB, "inspire")).isEqualTo(1);
        assertThat(state(h).play().auras().targetsOf(emitter, "inspire")).containsExactly(targetB);

        // Moving newcomer into range covers it cleanly on the following evaluation tick (62).
        place(state(h), newcomer, 10, 16);
        while (h.tick() < 62) {
            h.step();
        }
        assertThat(state(h).stats().meleeDamage(Handle.index(newcomer), 0)).isEqualTo(baseHack + 5);
        assertThat(state(h).play().auras().coverCount(newcomer, "inspire")).isEqualTo(1);
        assertThat(state(h).play().auras().targetsOf(emitter, "inspire")).containsExactly(targetB, newcomer);
        h.assertInvariants();
    }

    @Test
    void emitterAndTargetDieInSameTick() {
        TemplateSet set = withAuras(true, false, false);
        SimHarness h = match(set, 2);
        int inf1 = spawnPassive(h, TemplateSet.INFANTRY, F0, 6, 16); // slot 0
        int horse1 = spawnPassive(h, HORSEMAN, F0, 7, 16); // slot 1 -> inspire at tick 21
        int inf2 = spawnPassive(h, TemplateSet.INFANTRY, F0, 24, 16); // slot 2
        int archer2 = spawnPassive(h, ARCHER, F0, 25, 16); // slot 3 -> march at tick 23 (also self-covers)

        while (h.tick() < 23) {
            h.step();
        }
        assertThat(state(h).play().auras().coverCount(inf1, "inspire")).isEqualTo(1);
        assertThat(state(h).play().auras().coverCount(inf2, "march")).isEqualTo(1);
        assertThat(state(h).play().auras().coverCount(archer2, "march")).isEqualTo(1);

        // Emitter dies first, then target in the same tick.
        state(h).removeUnit(horse1);
        state(h).removeUnit(inf1);
        // Target dies first, then self-covering emitter in the same tick.
        state(h).removeUnit(inf2);
        state(h).removeUnit(archer2);

        assertThat(state(h).play().auras().empty()).isTrue();
        h.runTicks(25);
        assertThat(state(h).play().auras().empty()).isTrue();
        h.assertInvariants();
    }

    @Test
    void steadyStateEvaluationWithOver100TargetsKeepsCoversAndModifiersUnchanged() {
        List<TemplateCompiler.Flat> flats = new ArrayList<>();
        for (UnitTemplate t : TemplateSet.builtin().all()) {
            JsonObject json = Objects.requireNonNull(TemplateSet.builtin().flattened(t.id()));
            if (t.id().equals(HORSEMAN)) {
                json.add("Auras", JsonParser.parseString("""
                                {
                                  "inspire": {
                                    "radius": 20,
                                    "classes": "Infantry",
                                    "affects": "own",
                                    "modifiers": [ { "path": "Attack/Melee/hack", "op": "add", "value": 5 } ]
                                  }
                                }
                                """));
            }
            flats.add(new TemplateCompiler.Flat(t.id(), t.netIndex(), json));
        }
        TemplateCompiler.Result compiled = TemplateCompiler.fromFlattened(
                flats,
                TemplateSet.builtin().techs().stream()
                        .map(TemplateCompiler.TechFlat::of)
                        .toList());
        assertThat(compiled.problems()).isEmpty();

        SimHarness h = match(compiled.set(), 2);
        // 121 infantry across a 16.5x16.5 grid (3x3 spatial cells) so UnitGrid produces multiple sorted runs.
        h.submit(PlayerSlot.ADMIN, new SpawnUnits(TemplateSet.INFANTRY, F0, new Vec2d(20, 20), 121, 1.5));
        int[] infHandles = h.step().events().stream()
                .filter(UnitCreated.class::isInstance)
                .mapToInt(e -> ((UnitCreated) e).handle())
                .toArray();
        assertThat(infHandles).hasSize(121);
        h.submit(new PlayerSlot(0), new SetStance(UnitSet.of(infHandles), Stance.PASSIVE));
        h.step();

        double baseHack = state(h).stats().meleeDamage(Handle.index(infHandles[0]), 0);
        int emitter = spawnPassive(h, HORSEMAN, F0, 20, 20); // slot 121 -> evaluates at tick % 20 == 1
        assertThat(Handle.index(emitter)).isEqualTo(121);
        while (h.tick() < 21) {
            h.step();
        }
        MatchState s = state(h);
        List<Integer> expectedTargets = s.play().auras().targetsOf(emitter, "inspire");
        assertThat(expectedTargets).hasSize(121);
        long initialHash = h.stateHash();

        AuraSystem system = new AuraSystem();
        for (int k = 0; k < 50; k++) {
            system.run(s);
            assertThat(s.play().auras().targetsOf(emitter, "inspire")).isEqualTo(expectedTargets);
        }
        for (int target : expectedTargets) {
            assertThat(s.play().auras().coverCount(target, "inspire")).isEqualTo(1);
            assertThat(s.stats().meleeDamage(Handle.index(target), 0)).isEqualTo(baseHack + 5);
        }
        assertThat(h.stateHash()).isEqualTo(initialHash);
        h.assertInvariants();
    }

    @Test
    void builtinContentWithNoHeroSkipsAuraWorkAndTracksLivingEmitterCountAcrossSpawnDeathSwapAndRestore() {
        SimHarness h = match(TemplateSet.builtin(), 2);
        assertThat(state(h).templates().hasAuras()).isTrue();
        int inf = spawnPassive(h, TemplateSet.INFANTRY, F0, 16, 16);
        spawnPassive(h, TemplateSet.WORKER, F0, 18, 16);
        h.runTicks(25);

        MatchState s = state(h);
        assertThat(s.play().auras().livingEmitterUnits()).isZero();
        assertThat(s.play().auras().empty()).isTrue();
        assertThat(s.play().auras().emitterEntryCount()).isZero();

        // With no living emitters, AuraSystem skips before touching the spatial grid.
        s.motion().set(Handle.index(inf), 17, 1, 16, 0);
        assertThat(s.spatial().gridMatches(s.motion())).isFalse();
        new AuraSystem().run(s);
        assertThat(s.spatial().gridMatches(s.motion())).isFalse();
        assertThat(s.play().auras().empty()).isTrue();

        // Spawning and removing emitters updates the derived counter, even before evaluation or with zero targets.
        TemplateId strategos = new TemplateId("strategos:unit/hero_strategos");
        TemplateId quartermaster = new TemplateId("strategos:unit/hero_quartermaster");
        int h1 = spawnPassive(h, strategos, F0, 16, 16);
        assertThat(s.play().auras().livingEmitterUnits()).isEqualTo(1);
        int h2 = spawnPassive(h, quartermaster, F1, 24, 24);
        assertThat(s.play().auras().livingEmitterUnits()).isEqualTo(2);

        // Save/restore preserves livingEmitterUnits accurately, even when one emitter has zero targets.
        MatchSnapshot snap = h.core().snapshot();
        SimHarness restored = SimHarness.restore(snap, TemplateSet.builtin());
        assertThat(state(restored).play().auras().livingEmitterUnits()).isEqualTo(2);
        assertThat(restored.stateHash()).isEqualTo(h.stateHash());

        h.submit(new PlayerSlot(1), new DeleteUnits(UnitSet.of(h2)));
        h.step();
        assertThat(s.play().auras().livingEmitterUnits()).isEqualTo(1);

        h.submit(new PlayerSlot(0), new DeleteUnits(UnitSet.of(h1)));
        h.step();
        assertThat(s.play().auras().livingEmitterUnits()).isZero();
        assertThat(s.play().auras().empty()).isTrue();

        // Content swap recomputes livingEmitterUnits for living units whose templates gain or lose auras.
        SimHarness swapMatch = match(TemplateSet.builtin(), 2);
        spawnPassive(swapMatch, HORSEMAN, F0, 16, 16);
        assertThat(state(swapMatch).play().auras().livingEmitterUnits()).isZero();
        TemplateSet horsemanAura = withAuras(false, false, false);
        swapMatch.schedule(swapMatch.tick() + 1, new ContentSwap(horsemanAura));
        swapMatch.step();
        assertThat(state(swapMatch).play().auras().livingEmitterUnits()).isEqualTo(1);
        swapMatch.schedule(swapMatch.tick() + 1, new ContentSwap(TemplateSet.builtin()));
        swapMatch.step();
        assertThat(state(swapMatch).play().auras().livingEmitterUnits()).isZero();
    }
}
