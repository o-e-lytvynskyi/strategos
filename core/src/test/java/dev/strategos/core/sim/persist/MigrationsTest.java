package dev.strategos.core.sim.persist;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.Dynamic;
import com.mojang.serialization.JsonOps;
import dev.strategos.core.sim.scenario.ScenarioRuntime;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;
import org.junit.jupiter.api.Test;

class MigrationsTest {

    /** A test-only step that appends its version to a "trail" string, so the order is visible. */
    private static MigrationStep step(int from) {
        return new MigrationStep() {
            @Override
            public int from() {
                return from;
            }

            @Override
            public <T> Dynamic<T> apply(Dynamic<T> input) {
                String trail = input.get("trail").asString("");
                return input.set("trail", input.createString(trail + from + ">"));
            }
        };
    }

    private static Dynamic<JsonElement> json(String text) {
        return new Dynamic<>(JsonOps.INSTANCE, JsonParser.parseString(text));
    }

    @Test
    void schemaThreeBlocksOldReadersAndBindsOnlyTheOriginalReservedTable() {
        Dynamic<JsonElement> old = json("{\"v\":2,\"buildings\":[{\"template\":31}]}");
        var migrated = Migrations.production().migrate(old, 3).getOrThrow();
        assertThat(migrated.get("v").asInt(0)).isEqualTo(3);
        assertThat(migrated.get("buildings").get().getOrThrow())
                .isEqualTo(old.get("buildings").get().getOrThrow());
        var bindings = migrated.get("templateBindings").asStream().toList();
        assertThat(bindings).hasSize(5);
        assertThat(bindings.getLast().get("index").asInt(-1)).isEqualTo(4);
        assertThat(bindings.getLast().get("id").asString("")).isEqualTo("strategos:building/civic_centre");
        assertThat(Migrations.production().migrate(migrated, 2).error()).isPresent();
    }

    @Test
    void schemaTenSuppliesEmptyScenarioStateWithoutInterpretingTheLegacyField() throws IOException {
        try (InputStream stream =
                Objects.requireNonNull(MigrationsTest.class.getResourceAsStream("/fixtures/match_v9.json"))) {
            var old = json(new String(stream.readAllBytes(), StandardCharsets.UTF_8));
            var migrated =
                    Migrations.production().migrate(old, SchemaVersion.CURRENT).getOrThrow();
            assertThat(migrated.get("v").asInt(-1)).isEqualTo(10);
            assertThat(migrated.get("play").get("scenario").result()).isEmpty();
            assertThat(migrated.get("play").get("legacyMetadata").get("source").asString(""))
                    .isEqualTo("fixture");
            assertThat(MatchSnapshotCodec.decode(old, Migrations.production())
                            .getOrThrow()
                            .play()
                            .depth()
                            .scenario())
                    .isEqualTo(ScenarioRuntime.Saved.EMPTY);
        }
    }

    @Test
    void schemaNineKeepsEveryM14SectionWhileDiscardingLegacyScenarioMetadata() throws IOException {
        try (InputStream stream =
                Objects.requireNonNull(MigrationsTest.class.getResourceAsStream("/fixtures/match_v9.json"))) {
            var old = json(new String(stream.readAllBytes(), StandardCharsets.UTF_8));
            var root = old.getValue().getAsJsonObject();
            var play = root.getAsJsonObject("play");
            assertThat(root.get("v").getAsInt()).isEqualTo(9);
            assertThat(play.has("scenario")).isTrue();
            var sections = JsonParser.parseString("""
                {
                  "victory":[{"condition":1,"holder":0,"endTick":200,"target":9}],
                  "relics":[{"kind":1,"a":3,"b":4,"c":5}],
                  "sites":[{"x":4,"y":1,"z":6,"owner":0}],
                  "herds":[{"handle":11,"owner":0}],
                  "market":[110,90,100,100],
                  "trade":[{"handle":12,"home":13,"far":14,"cargo":5}],
                  "auras":{"ids":["test:aura"],"rows":[{"emitter":15,"aura":0,"targets":[16]}]},
                  "heroes":[{"faction":0,"alive":15,"used":["test:hero"],"regicide":15}]
                }
                """).getAsJsonObject();
            sections.entrySet()
                    .forEach(entry -> play.add(entry.getKey(), entry.getValue().deepCopy()));
            root.add("pendingFootprints", JsonParser.parseString("[1,2,0,1]"));

            var migrations = Migrations.production();
            var migrated = migrations.migrate(old, SchemaVersion.CURRENT).getOrThrow();
            assertThat(migrated.get("v").asInt(-1)).isEqualTo(10);
            assertThat(migrated.get("play").get("scenario").result()).isEmpty();
            var decoded = MatchSnapshotCodec.decode(old, migrations).getOrThrow();
            assertThat(decoded.play().scenario()).isEqualTo(ScenarioRuntime.Saved.EMPTY);
            assertThat(decoded.pendingFootprints()).containsExactly(1, 2, 0, 1);
            var encoded = MatchSnapshotCodec.encode(JsonOps.INSTANCE, decoded).getAsJsonObject();
            for (var entry : sections.entrySet()) {
                assertThat(encoded.getAsJsonObject("play").get(entry.getKey()))
                        .as(entry.getKey())
                        .isEqualTo(entry.getValue());
            }
        }
    }

    @Test
    void aMissingVersionFails() {
        DataResult<Dynamic<JsonElement>> result = Migrations.production().migrate(json("{\"tick\":1}"), 1);
        assertThat(result.error()).isPresent();
        assertThat(result.error().get().message()).contains("\"v\"");
    }

    @Test
    void aVersionAboveTheTargetFailsNamingBoth() {
        DataResult<Dynamic<JsonElement>> result = Migrations.production().migrate(json("{\"v\":3}"), 1);
        assertThat(result.error()).isPresent();
        assertThat(result.error().get().message()).contains("3").contains("1");
    }

    @Test
    void aChainAppliesInOrderAndRewritesTheVersion() {
        Migrations chain = new Migrations(List.of(step(2), step(1)));

        JsonObject migrated =
                chain.migrate(json("{\"v\":1}"), 3).getOrThrow().getValue().getAsJsonObject();

        assertThat(migrated.get("trail").getAsString()).isEqualTo("1>2>");
        assertThat(migrated.get("v").getAsInt()).isEqualTo(3);
        assertThat(chain.migrate(json("{\"v\":3}"), 3)
                        .getOrThrow()
                        .getValue()
                        .getAsJsonObject()
                        .has("trail"))
                .as("an up-to-date snapshot is left alone")
                .isFalse();
    }

    @Test
    void aGapInTheChainFails() {
        Migrations gap = new Migrations(List.of(step(1), step(3)));
        DataResult<Dynamic<JsonElement>> result = gap.migrate(json("{\"v\":1}"), 4);
        assertThat(result.error()).isPresent();
        assertThat(result.error().get().message()).contains("2").contains("3");
    }
}
