package dev.strategos.core.sim;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.client.setup.SetupPresets;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.FullSetup;
import dev.strategos.core.protocol.SkirmishSetup;
import dev.strategos.core.protocol.WireCodec;
import dev.strategos.core.shared.CivId;
import dev.strategos.core.sim.diplomacy.DiplomacyState;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** MATCH-11 setup option (M14 T18): {@code diplomacy} is {@code locked} (today, the default) or {@code open}. */
class OpenDiplomacySetupTest {
    private static SkirmishSetup base(boolean open) {
        SkirmishSetup d = SkirmishSetup.DEFAULTS;
        return new SkirmishSetup(
                d.map(), d.level(), d.resources(), d.populationCap(), d.visibility(), List.of(), false, false, open);
    }

    private static FullSetup full(boolean open) {
        FullSetup d = FullSetup.DEFAULTS;
        return new FullSetup(
                base(open),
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
    void lockedIsTheDefaultEverywhere() {
        assertThat(SkirmishSetup.DEFAULTS.openDiplomacy()).isFalse();
        assertThat(FullSetup.DEFAULTS.base().openDiplomacy()).isFalse();
        assertThat(new SkirmishSetup(
                                "a:b",
                                SkirmishSetup.Level.NORMAL,
                                SkirmishSetup.StartResources.MAP,
                                150,
                                SkirmishSetup.Visibility.FOG,
                                List.of(new CivId("strategos:civ")))
                        .openDiplomacy())
                .isFalse();
    }

    @Test
    void theOptionRidesTheFlagByteOfBothSetupCodecsAndALockedSetupKeepsItsBytes() {
        for (boolean open : new boolean[] {false, true}) {
            assertThat(WireCodec.decode(SkirmishSetup.WIRE, WireCodec.encode(SkirmishSetup.WIRE, base(open))))
                    .isEqualTo(base(open));
            assertThat(WireCodec.decode(FullSetup.WIRE, WireCodec.encode(FullSetup.WIRE, full(open))))
                    .isEqualTo(full(open));
        }
        assertThat(WireCodec.encode(SkirmishSetup.WIRE, base(true)))
                .as("open adds the civilisation count and the flags byte")
                .hasSize(WireCodec.encode(SkirmishSetup.WIRE, base(false)).length + 2);
        assertThat(WireCodec.encode(FullSetup.WIRE, full(true)))
                .hasSameSizeAs(WireCodec.encode(FullSetup.WIRE, full(false)));
        assertThat(WireCodec.encode(FullSetup.WIRE, full(true)))
                .isNotEqualTo(WireCodec.encode(FullSetup.WIRE, full(false)));
    }

    @Test
    void aLockedLaunchLocksTheTeamsAndAnOpenOneBuildsTheMatrixFromThem() {
        FullSetupPlan locked = FullSetupPlan.create(full(false), MatchRules.DEFAULTS, TemplateSet.builtin());
        assertThat(locked.authority().snapshot().teamsLocked()).isTrue();
        assertThat(locked.authority().snapshot().relations()).isEmpty();

        FullSetupPlan open = FullSetupPlan.create(full(true), MatchRules.DEFAULTS, TemplateSet.builtin());
        var snapshot = open.authority().snapshot();
        assertThat(snapshot.teamsLocked()).isFalse();
        DiplomacyState state = DiplomacyState.restore(snapshot);
        assertThat(state.hasRelations()).isTrue();
        assertThat(state.hostile(0, 1)).as("the defaults' two teams").isTrue();
        assertThat(state.alliedFactions(0, 0)).isTrue();
    }

    @Test
    void aTeamedOpenLobbyStartsAlliesAndEnemies() {
        FullSetup d = full(true);
        FullSetup teamed = new FullSetup(
                d.base(),
                d.mapKind(),
                d.size(),
                d.seed(),
                d.generatorVersion(),
                4,
                d.victory(),
                List.of(0, 0, 1, 1),
                List.of(d.ai().getFirst(), d.ai().getFirst(), d.ai().getFirst()));
        DiplomacyState state =
                DiplomacyState.restore(FullSetupPlan.create(teamed, MatchRules.DEFAULTS, TemplateSet.builtin())
                        .authority()
                        .snapshot());
        assertThat(state.alliedFactions(0, 1)).isTrue();
        assertThat(state.alliedFactions(2, 3)).isTrue();
        assertThat(state.hostile(1, 2)).isTrue();
        assertThat(state.hostile(0, 3)).isTrue();
    }

    @Test
    void presetsKeepTheOptionAndAnOldPresetIsLocked(@TempDir Path root) throws IOException {
        UUID profile = UUID.randomUUID();
        SetupPresets.save(root, profile, "open", full(true));
        SetupPresets.save(root, profile, "locked", full(false));
        var loaded = SetupPresets.load(root, profile);
        assertThat(loaded.get("open")).isEqualTo(full(true));
        assertThat(loaded.get("locked")).isEqualTo(full(false));
        assertThat(loaded.get("locked").base().openDiplomacy()).isFalse();
    }
}
