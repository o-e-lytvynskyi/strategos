package dev.strategos.core.sim.civ;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * CIV-05: the probe civilisation lives in test fixtures only. No file under {@code core/src/main} or {@code
 * mod/src/main}, resources and built-in templates included, names {@code strategos:probe}; and the GameTest pack's data
 * (read by the L1 tests too) does.
 */
class ProbeFixtureTest {
    private static final String PROBE = "strategos:probe";
    private static final String PROBE_FILE = "civs/probe";

    private static List<Path> sources(String root) throws IOException {
        Path dir = Path.of(root);
        assertThat(dir).as("a source root").isDirectory();
        try (Stream<Path> files = Files.walk(dir)) {
            return files.filter(Files::isRegularFile).toList();
        }
    }

    @Test
    void noMainSourceNamesTheProbe() throws IOException {
        for (String root : new String[] {"src/main", "../mod/src/main"}) {
            for (Path file : sources(root)) {
                assertThat(file.toString()).as("a probe file in main").doesNotContain(PROBE_FILE);
                if (file.toString().matches(".*\\.(java|json|lang|mcmeta|toml|txt|md|properties|snbt)$")) {
                    assertThat(Files.readString(file)).as(file.toString()).doesNotContain(PROBE);
                }
            }
        }
    }

    // Follow-up (m14-civs, after D-03): bind CIV-04 landmarks@1 and mercenaries@1 to CIV-03 and run
    // the four-civilisation QA-16 BalanceMatrix (80-120/200).
    @Test
    void signaturesAreOptIn() {
        var templates = dev.strategos.core.testkit.ProbeCiv.signatureSet();
        var probe = templates.civ(dev.strategos.core.testkit.ProbeCiv.SIGNATURE);
        assertThat(probe).isNotNull();
        var rules = RuleCatalogue.DEFAULT.resolve(probe);
        assertThat(rules.hints()).isEqualTo(AiHint.LANDMARK_PHASE.mask() | AiHint.MERCENARIES.mask());
        assertThat(CivRules.DEFAULTS.hints()).isEqualTo(AiHint.DEFAULT);
    }

    @Test
    void theFixtureHoldsTheProbe() throws IOException {
        Path civ = Path.of("../mod/src/gametest/resources/probe/civs/probe.json");
        assertThat(civ).isRegularFile();
        assertThat(sources("src/testFixtures").stream()
                        .anyMatch(f -> f.toString().endsWith("ProbeCiv.java")))
                .isTrue();
    }
}
