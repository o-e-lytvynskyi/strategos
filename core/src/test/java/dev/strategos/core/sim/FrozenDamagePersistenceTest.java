package dev.strategos.core.sim;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.Dynamic;
import com.mojang.serialization.JsonOps;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.sim.build.BuildingStore;
import dev.strategos.core.sim.combat.Damage;
import dev.strategos.core.sim.combat.DamageType;
import dev.strategos.core.sim.combat.ShotStore;
import dev.strategos.core.sim.diplomacy.DiplomacyState;
import dev.strategos.core.sim.persist.MatchSnapshotCodec;
import dev.strategos.core.sim.persist.Migrations;
import dev.strategos.core.testkit.SimHarness;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;
import org.junit.jupiter.api.Test;

/** Current origins are required for locked-team shots; legacy provenance is recovered only when it is knowable. */
class FrozenDamagePersistenceTest {
    private static SimHarness shot(boolean locked, boolean deadSource) {
        SimHarness h = SimHarness.builder().build();
        if (locked)
            h.schedule(
                    1,
                    new DiplomacySetup(DiplomacyState.identity(2)
                            .withTeam(new FactionSlot(1), 0)
                            .lockTeams()
                            .snapshot()));
        int source = h.spawn(new FactionSlot(0), new Vec2d(8.5, 8.5), 1, 0)[0];
        int target = h.spawn(new FactionSlot(1), new Vec2d(20.5, 8.5), 1, 0)[0];
        MatchState s = KernelAccess.state(h.core());
        Damage damage = Damage.of(target, source, DamageType.PIERCE, 10);
        if (locked) damage = damage.withSourceFaction(0);
        s.shots()
                .restore(new ShotStore.Snapshot(
                        2, List.of(new ShotStore.Shot(1, source, target, s.tick() + 4, 20.5, 1.9, 8.5, damage))));
        if (deadSource) {
            h.damage(new ExternalDamage(source, ExternalDamage.Kind.LETHAL, 0, ExternalDamage.SourceKind.NONE));
            h.step(); // snapshot a completed tick, after vision/hysteresis observes the source's death
        }
        return h;
    }

    private static JsonObject json(SimHarness h) {
        return MatchSnapshotCodec.encode(JsonOps.INSTANCE, h.core().snapshot()).getAsJsonObject();
    }

    private static JsonObject legacyShot(SimHarness h, int version) {
        JsonObject legacy = json(h);
        legacy.addProperty("v", version);
        JsonObject play = legacy.getAsJsonObject("play");
        play.remove("presentation");
        if (version < 4) play.remove("diplomacy");
        damage(legacy).remove("sourceFaction");
        return legacy;
    }

    private static JsonObject damage(JsonObject root) {
        return root.getAsJsonObject("play")
                .getAsJsonObject("shots")
                .getAsJsonArray("rows")
                .get(0)
                .getAsJsonObject()
                .getAsJsonObject("damage");
    }

    private static MatchCore restore(JsonObject root) {
        MatchSnapshot decoded = MatchSnapshotCodec.decode(
                        new Dynamic<>(JsonOps.INSTANCE, root), Migrations.production())
                .getOrThrow();
        return MatchCore.restore(decoded, TemplateSet.builtin(), CorePorts.of(() -> 0L));
    }

    @Test
    void currentSnapshotRetainsDeadSourceProvenanceAndContinuesWithEqualHashes() {
        SimHarness h = shot(true, true);
        JsonObject encoded = json(h);
        assertThat(encoded.get("v").getAsInt()).isEqualTo(dev.strategos.core.sim.persist.SchemaVersion.CURRENT);
        assertThat(damage(encoded).get("sourceFaction").getAsInt()).isZero();
        MatchCore back = restore(encoded);
        assertThat(back.stateHash()).isEqualTo(h.stateHash());
        assertThat(back.snapshot().play().shots().rows().getFirst().damage().sourceFaction())
                .isZero();
        for (int tick = 0; tick < 6; tick++) {
            long next = h.tick() + 1;
            h.core().step(TickInputs.empty(next));
            back.step(TickInputs.empty(next));
            assertThat(back.stateHash()).as("continuation tick %s", tick).isEqualTo(h.stateHash());
        }
    }

    @Test
    void currentLockedShotCannotInferMissingOriginFromALiveSource() {
        JsonObject missing = json(shot(true, false));
        damage(missing).remove("sourceFaction");
        var decoded = MatchSnapshotCodec.decode(new Dynamic<>(JsonOps.INSTANCE, missing), Migrations.production());
        assertThat(decoded.error()).isPresent();
        assertThat(decoded.error().orElseThrow().message()).contains("source");
    }

    @Test
    void aLegacyLockedShotRecoversOnlyTheMatchingLiveSourceGeneration() {
        SimHarness h = shot(true, false);
        // Schema four has no received exploration; compare the shot migration against that legacy state.
        java.util.Objects.requireNonNull(h.core().vision()).restoreReceived(List.of());
        JsonObject old = legacyShot(h, 4);
        MatchCore back = restore(old);
        assertThat(back.snapshot().play().shots().rows().getFirst().damage().sourceFaction())
                .isZero();
        assertThat(back.stateHash()).isEqualTo(h.stateHash());
    }

    @Test
    void aLegacyLockedShotWithADeadSourceFailsRatherThanGuessingOrDroppingTheShot() {
        JsonObject old = legacyShot(shot(true, true), 4);
        var decoded = MatchSnapshotCodec.decode(new Dynamic<>(JsonOps.INSTANCE, old), Migrations.production());
        assertThat(decoded.error()).isPresent();
        assertThat(decoded.error().orElseThrow().message()).contains("source");
    }

    @Test
    void unlockedLegacyShotWithADeadSourcePreservesHashesAndMeaning() {
        SimHarness h = shot(false, true);
        JsonObject old = legacyShot(h, 3);
        MatchCore back = restore(old);
        assertThat(back.snapshot().play().shots())
                .isEqualTo(h.core().snapshot().play().shots());
        assertThat(back.stateHash()).isEqualTo(h.stateHash());
        for (int tick = 0; tick < 6; tick++) {
            long next = h.tick() + 1;
            h.core().step(TickInputs.empty(next));
            back.step(TickInputs.empty(next));
            assertThat(back.stateHash()).isEqualTo(h.stateHash());
        }
    }

    @Test
    void releasedSchemaThreeActiveShotFixtureRestoresAndContinues() throws IOException {
        // The released schema-three canary with one idle target and one shot from its first civic centre.
        JsonObject legacy;
        try (var in = Objects.requireNonNull(getClass().getResourceAsStream("/fixtures/match_v3_active_shot.json"))) {
            legacy = JsonParser.parseString(new String(in.readAllBytes(), StandardCharsets.UTF_8))
                    .getAsJsonObject();
        }
        assertThat(legacy.get("v").getAsInt()).isEqualTo(3);
        MatchCore restored = restore(legacy);

        int shooter = Handle.of(BuildingStore.BASE, 1);
        int target = Handle.of(0, 1);
        long impact = 12;
        ShotStore.Snapshot expectedShot = new ShotStore.Snapshot(
                2,
                List.of(new ShotStore.Shot(
                        1,
                        shooter,
                        target,
                        impact,
                        15.5,
                        1.5,
                        7.5,
                        Damage.of(target, shooter, DamageType.PIERCE, 5),
                        new ShotStore.Release(5.5, 3.0, 5.5, 9))));
        assertThat(restored.snapshot().play().shots()).isEqualTo(expectedShot);

        legacy.remove("play");
        MatchCore reference = restore(legacy);
        KernelAccess.state(reference).shots().restore(expectedShot);
        assertThat(restored.stateHash()).isEqualTo(reference.stateHash());
        for (long tick = legacy.get("tick").getAsLong() + 1; tick <= impact + 1; tick++) {
            TickInputs input = TickInputs.empty(tick);
            TickOutputs resumed = restored.step(input);
            TickOutputs expected = reference.step(input);
            assertThat(resumed.events()).isEqualTo(expected.events());
            assertThat(restored.stateHash()).as("tick %s", tick).isEqualTo(reference.stateHash());
            if (tick == impact) {
                assertThat(resumed.events()).anyMatch(event -> event instanceof ShotLanded);
            }
        }
        assertThat(restored.snapshot().play().shots().rows()).isEmpty();
    }

    @Test
    void frozenSourceFactionContributesToTheStateHash() {
        SimHarness h = shot(true, true);
        MatchState s = KernelAccess.state(h.core());
        long before = h.stateHash();
        ShotStore.Shot original = s.shots().shot(0);
        s.shots()
                .restore(new ShotStore.Snapshot(
                        2,
                        List.of(new ShotStore.Shot(
                                original.id(),
                                original.shooter(),
                                original.target(),
                                original.landTick(),
                                original.landingX(),
                                original.landingY(),
                                original.landingZ(),
                                original.damage().withSourceFaction(1),
                                original.release()))));
        assertThat(h.stateHash()).isNotEqualTo(before);
    }
}
