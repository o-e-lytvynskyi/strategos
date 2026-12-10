package dev.strategos.core.sim;

import static org.assertj.core.api.Assertions.assertThat;

import com.mojang.serialization.JsonOps;
import dev.strategos.core.client.setup.SetupPresets;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.FullSetup;
import dev.strategos.core.protocol.SkirmishSetup;
import dev.strategos.core.protocol.WireCodec;
import dev.strategos.core.shared.Victory;
import dev.strategos.core.testkit.SimHarness;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** MATCH-11 setup option (M14 T19): {@code sharedVision} is {@code start} (today, the default) or {@code technology}. */
class TechVisionSetupTest {
    private static SkirmishSetup base(boolean tech, boolean open) {
        SkirmishSetup d = SkirmishSetup.DEFAULTS;
        return new SkirmishSetup(
                d.map(),
                d.level(),
                d.resources(),
                d.populationCap(),
                d.visibility(),
                List.of(),
                false,
                false,
                open,
                tech);
    }

    private static FullSetup full(boolean tech) {
        FullSetup d = FullSetup.DEFAULTS;
        return new FullSetup(
                base(tech, false),
                d.mapKind(),
                d.size(),
                d.seed(),
                d.generatorVersion(),
                d.players(),
                d.victory(),
                d.teams(),
                d.ai());
    }

    @Test
    void startIsTheDefaultEverywhere() {
        assertThat(SkirmishSetup.DEFAULTS.techVision()).isFalse();
        assertThat(FullSetup.DEFAULTS.base().techVision()).isFalse();
        assertThat(PlayRules.DEFAULTS.techVision()).isFalse();
    }

    @Test
    void theOptionRidesTheFlagByteOfBothSetupCodecsAndAStartSetupKeepsItsBytes() {
        for (boolean tech : new boolean[] {false, true}) {
            for (boolean open : new boolean[] {false, true}) {
                SkirmishSetup s = base(tech, open);
                assertThat(WireCodec.decode(SkirmishSetup.WIRE, WireCodec.encode(SkirmishSetup.WIRE, s)))
                        .isEqualTo(s);
            }
            assertThat(WireCodec.decode(FullSetup.WIRE, WireCodec.encode(FullSetup.WIRE, full(tech))))
                    .isEqualTo(full(tech));
        }
        assertThat(WireCodec.encode(SkirmishSetup.WIRE, base(true, false)))
                .hasSize(WireCodec.encode(SkirmishSetup.WIRE, base(false, false)).length + 2);
        assertThat(WireCodec.encode(FullSetup.WIRE, full(true)))
                .hasSameSizeAs(WireCodec.encode(FullSetup.WIRE, full(false)))
                .isNotEqualTo(WireCodec.encode(FullSetup.WIRE, full(false)));
    }

    @Test
    void theLaunchCarriesTheOptionIntoTheMatchRulesAndTheirCodecAndHash() {
        MatchRules rules = FullSetupPlan.create(full(true), MatchRules.DEFAULTS, TemplateSet.builtin())
                .rules();
        assertThat(rules.play().techVision()).isTrue();
        assertThat(FullSetupPlan.create(full(false), MatchRules.DEFAULTS, TemplateSet.builtin())
                        .rules()
                        .play()
                        .techVision())
                .isFalse();
        var json = PlayRules.CODEC.encodeStart(JsonOps.INSTANCE, rules.play()).getOrThrow();
        assertThat(PlayRules.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow()).isEqualTo(rules.play());
        var legacy = PlayRules.CODEC
                .encodeStart(JsonOps.INSTANCE, new PlayRules(Victory.NONE, false, false, false))
                .getOrThrow();
        assertThat(legacy.getAsJsonObject().has("techVision"))
                .as("a start match's rules encode as before")
                .isFalse();
    }

    @Test
    void presetsKeepTheOptionAndAnOldPresetIsStart(@TempDir Path root) throws IOException {
        UUID profile = UUID.randomUUID();
        SetupPresets.save(root, profile, "tech", full(true));
        SetupPresets.save(root, profile, "start", full(false));
        var loaded = SetupPresets.load(root, profile);
        assertThat(loaded.get("tech")).isEqualTo(full(true));
        assertThat(loaded.get("start")).isEqualTo(full(false));
        assertThat(loaded.get("start").base().techVision()).isFalse();
    }

    private static long hash(PlayRules play) {
        return SimHarness.builder()
                .size(64, 64)
                .factions(2)
                .rules(MatchRules.DEFAULTS.withPlay(play))
                .build()
                .stateHash();
    }

    @Test
    void theHashSeesTheOptionAndAStartMatchHashesAsBefore() {
        PlayRules legacy = new PlayRules(Victory.NONE, false, false, false); // the rules every match had before it
        assertThat(hash(legacy.withTechVision(false))).isEqualTo(hash(legacy));
        assertThat(hash(legacy.withTechVision(true))).isNotEqualTo(hash(legacy));
        // the committed golden hashes of the other suites (replay, restore, journal) pin the start form to HEAD's
    }
}
