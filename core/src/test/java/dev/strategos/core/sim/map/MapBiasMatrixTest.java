package dev.strategos.core.sim.map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.shared.MapGeneratorVersion;
import dev.strategos.core.sim.map.MapBiasMatrix.PlayedMatch;
import dev.strategos.core.sim.map.MapBiasMatrix.Row;
import dev.strategos.core.sim.map.MapBiasMatrix.ScriptTally;
import dev.strategos.core.sim.map.MapBiasMatrix.Summary;
import dev.strategos.core.sim.map.MapGenerationRequest.Script;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** MAP-04: verdict thresholds, headless launch smoke across all four scripts, and slow multi-seed batch check. */
final class MapBiasMatrixTest {
    private static final long SMOKE_TICKS = 300;
    private static final long SLOW_TICKS = 3_600;

    private static List<Row> syntheticRows(Script script, int start0Wins, int start1Wins, int draws) {
        int total = start0Wins + start1Wins + draws;
        List<Row> rows = new ArrayList<>(total);
        for (int i = 0; i < total; i++) {
            int winner = i < start0Wins ? 0 : i < start0Wins + start1Wins ? 1 : -1;
            rows.add(new Row(script.id(), i, winner, 12_000, i * 31L, List.of(10L, 10L), 5, ""));
        }
        return rows;
    }

    @Test
    void verdictPassesUpToOneHundredTwentyWinsAndFailsAtOneHundredTwentyOne() {
        List<Script> single = List.of(Script.MAINLAND);

        List<Row> even = syntheticRows(Script.MAINLAND, 100, 100, 0);
        ScriptTally evenTally = MapBiasMatrix.tally(Script.MAINLAND, even);
        assertThat(evenTally.passed()).isTrue();
        assertThat(evenTally.maxSideWins()).isEqualTo(100);
        assertThat(MapBiasMatrix.judge(single, even)).isEmpty();

        List<Row> boundary0 = syntheticRows(Script.MAINLAND, 120, 80, 0);
        assertThat(MapBiasMatrix.tally(Script.MAINLAND, boundary0).passed()).isTrue();
        assertThat(MapBiasMatrix.judge(single, boundary0)).isEmpty();

        List<Row> boundary1 = syntheticRows(Script.MAINLAND, 80, 120, 0);
        assertThat(MapBiasMatrix.tally(Script.MAINLAND, boundary1).passed()).isTrue();
        assertThat(MapBiasMatrix.judge(single, boundary1)).isEmpty();

        List<Row> withDraws = syntheticRows(Script.MAINLAND, 100, 90, 10);
        ScriptTally drawTally = MapBiasMatrix.tally(Script.MAINLAND, withDraws);
        assertThat(drawTally.draws()).isEqualTo(10);
        assertThat(drawTally.passed()).isTrue();
        assertThat(MapBiasMatrix.judge(single, withDraws)).isEmpty();

        List<Row> biased0 = syntheticRows(Script.MAINLAND, 121, 79, 0);
        ScriptTally biased0Tally = MapBiasMatrix.tally(Script.MAINLAND, biased0);
        assertThat(biased0Tally.passed()).isFalse();
        assertThat(biased0Tally.maxSideWins()).isEqualTo(121);
        assertThat(MapBiasMatrix.judge(single, biased0))
                .anyMatch(msg -> msg.contains("start 0 won 121") && msg.contains("121"));

        List<Row> biased1 = syntheticRows(Script.MAINLAND, 79, 121, 0);
        assertThat(MapBiasMatrix.tally(Script.MAINLAND, biased1).passed()).isFalse();
        assertThat(MapBiasMatrix.judge(single, biased1))
                .anyMatch(msg -> msg.contains("start 1 won 121") && msg.contains("121"));
    }

    @Test
    void verdictFailsOnAnyMatchError() {
        List<Row> rows = syntheticRows(Script.RIVER, 100, 99, 0);
        rows.add(new Row(Script.RIVER.id(), 199, -1, 42, 0, List.of(0L, 0L), 1, "exception at tick 42: boom"));
        ScriptTally tally = MapBiasMatrix.tally(Script.RIVER, rows);
        assertThat(tally.errors()).isEqualTo(1);
        assertThat(tally.passed()).isFalse();
        assertThat(MapBiasMatrix.judge(List.of(Script.RIVER), rows))
                .singleElement()
                .asString()
                .contains("river seed 199")
                .contains("exception at tick 42");
    }

    @Test
    void scriptSelectionAndReportWriterCoverAllFourScripts(@TempDir Path dir) throws Exception {
        assertThat(MapBiasMatrix.parseScripts(""))
                .containsExactly(Script.MAINLAND, Script.RIVER, Script.HIGHLANDS, Script.FOREST);
        assertThat(MapBiasMatrix.parseScripts("mainland, forest")).containsExactly(Script.MAINLAND, Script.FOREST);
        assertThatIllegalArgumentException().isThrownBy(() -> MapBiasMatrix.parseScripts("unknown"));

        List<Row> rows = new ArrayList<>();
        for (Script script : Script.values()) {
            rows.addAll(syntheticRows(script, 100, 100, 0));
        }
        Summary summary = MapBiasMatrix.writeReports(dir, List.of(Script.values()), rows, 200, MapBiasMatrix.LIMIT);
        assertThat(summary.failures()).isEmpty();
        assertThat(Files.exists(dir.resolve("summary.json"))).isTrue();
        assertThat(Files.readString(dir.resolve("summary.md")))
                .contains("| mainland | 200 | 100 | 100 | 0 | 0 | 100 |")
                .contains("| river |")
                .contains("| highlands |")
                .contains("| forest |")
                .contains("PASS");
    }

    @Test
    void shardReportIdentifiesTheSourceAndRangeWithoutIssuingAVerdict(@TempDir Path dir) throws Exception {
        String sourceSha = "a".repeat(40);
        Row row = new Row(Script.HIGHLANDS.id(), 150, -1, 12_000, 37, List.of(10L, 10L), 5, "");
        MapBiasMatrix.writeShard(dir, Script.HIGHLANDS, 150, 1, sourceSha, List.of(new PlayedMatch(row, true)));
        JsonObject report = JsonParser.parseString(Files.readString(dir.resolve("shard.json")))
                .getAsJsonObject();
        assertThat(report.get("script").getAsString()).isEqualTo("highlands");
        assertThat(report.get("seedStart").getAsInt()).isEqualTo(150);
        assertThat(report.get("seedCount").getAsInt()).isOne();
        assertThat(report.get("sourceSha").getAsString()).isEqualTo(sourceSha);
        assertThat(report.get("generatorVersion").getAsInt()).isEqualTo(MapGeneratorVersion.CURRENT);
        JsonObject match = report.getAsJsonArray("rows").get(0).getAsJsonObject();
        assertThat(match.getAsJsonObject("row").get("seed").getAsLong()).isEqualTo(150);
        assertThat(match.get("ended").getAsBoolean()).isTrue();
        assertThat(report.has("passed")).isFalse();
        assertThat(dir.resolve("summary.md")).doesNotExist();
    }

    @Test
    void everyScriptLaunchesCleanlyIntoHeadlessMatchWithActiveAisAndDeterministicHash() {
        TemplateSet templates = TemplateSet.builtin();
        String normalScript = MapBiasMatrix.normalSkirmishScript();
        for (Script script : Script.values()) {
            Row first = MapBiasMatrix.play(script, 0L, SMOKE_TICKS, templates, normalScript, null);
            Row repeat = MapBiasMatrix.play(script, 0L, SMOKE_TICKS, templates, normalScript, null);
            assertThat(first.failure()).as("%s failure", script.id()).isEmpty();
            assertThat(first.ticks()).as("%s ticks", script.id()).isEqualTo(SMOKE_TICKS);
            assertThat(first.commands().get(0))
                    .as("%s start 0 commands", script.id())
                    .isPositive();
            assertThat(first.commands().get(1))
                    .as("%s start 1 commands", script.id())
                    .isPositive();
            assertThat(repeat.stateHash())
                    .as("%s deterministic hash", script.id())
                    .isEqualTo(first.stateHash());
            assertThat(repeat.commands())
                    .as("%s deterministic commands", script.id())
                    .isEqualTo(first.commands());
        }
    }

    @Tag("slow")
    @Test
    void multiSeedHeadlessBatchAcrossAllFourScriptsRunsCleanly(@TempDir Path dir) throws Exception {
        TemplateSet templates = TemplateSet.builtin();
        String normalScript = MapBiasMatrix.normalSkirmishScript();
        List<Script> scripts = List.of(Script.values());
        int threads = Math.min(4, Runtime.getRuntime().availableProcessors());
        int seedsPerScript = 3;
        List<Row> rows =
                MapBiasMatrix.playAll(scripts, 0, seedsPerScript, SLOW_TICKS, threads, templates, normalScript, dir)
                        .stream()
                        .map(PlayedMatch::row)
                        .toList();
        assertThat(rows).hasSize(scripts.size() * seedsPerScript);
        assertThat(rows).allSatisfy(row -> {
            assertThat(row.failure()).as("%s seed %d", row.script(), row.seed()).isEmpty();
            assertThat(row.commands().get(0))
                    .as("%s seed %d start 0", row.script(), row.seed())
                    .isPositive();
            assertThat(row.commands().get(1))
                    .as("%s seed %d start 1", row.script(), row.seed())
                    .isPositive();
        });
        Summary summary = MapBiasMatrix.writeReports(dir, scripts, rows, seedsPerScript, SLOW_TICKS);
        assertThat(summary.failures()).isEmpty();
        assertThat(summary.scripts()).allMatch(ScriptTally::passed);
        assertThat(Files.exists(dir.resolve("summary.json"))).isTrue();
        assertThat(Files.exists(dir.resolve("summary.md"))).isTrue();
    }

    @Test
    void shardRangePlaysTheSameMatchesAsTheCorrespondingDirectSeeds() throws Exception {
        Script script = Script.HIGHLANDS;
        TemplateSet templates = TemplateSet.builtin();
        String normalScript = MapBiasMatrix.normalSkirmishScript();
        List<PlayedMatch> matches =
                MapBiasMatrix.playAll(List.of(script), 150, 2, SMOKE_TICKS, 1, templates, normalScript, null);
        assertThat(matches).extracting(match -> match.row().seed()).containsExactly(150L, 151L);
        for (PlayedMatch match : matches) {
            assertThat(match.ended()).isFalse();
            Row row = match.row();
            Row direct = MapBiasMatrix.play(script, row.seed(), SMOKE_TICKS, templates, normalScript, null);
            assertThat(row.failure()).isEmpty();
            assertThat(direct.failure()).isEmpty();
            assertThat(row.stateHash()).isEqualTo(direct.stateHash());
        }
    }
}
