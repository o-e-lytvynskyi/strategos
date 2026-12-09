package dev.strategos.core.sim.victory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import dev.strategos.core.protocol.CommandKinds;
import dev.strategos.core.protocol.RuleChange;
import dev.strategos.core.protocol.WireCodec;
import dev.strategos.core.shared.Victory;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The data of MATCH-15 (M14 T13): {@code rules/victory.json}'s site fields, and the victory flag they ride on. */
class SiteRulesTest {
    private static JsonObject json(String text) {
        return JsonParser.parseString(text).getAsJsonObject();
    }

    @Test
    void theSiteFieldsAreOptionalAndFollowTheFile() {
        String old = "{\"wonderHoldTicks\":12000,\"relicHoldTicks\":12000,\"relicCount\":5}";
        assertThat(VictoryRules.fromJson(json(old)))
                .as("a file of an older build")
                .isEqualTo(VictoryRules.DEFAULTS);
        assertThat(VictoryRules.DEFAULTS.siteHoldTicks()).isEqualTo(6_000);
        assertThat(VictoryRules.DEFAULTS.sites()).isEqualTo(SiteRules.DEFAULTS);
        assertThat(SiteRules.DEFAULTS.radius()).isEqualTo(6);
        assertThat(SiteRules.DEFAULTS.incomeTicks()).isEqualTo(40);

        VictoryRules tuned = VictoryRules.fromJson(json("{\"wonderHoldTicks\":1,\"relicHoldTicks\":2,\"relicCount\":3,"
                + "\"siteHoldTicks\":4,\"siteCount\":5,\"sites\":{\"radius\":8,\"income\":2}}"));
        assertThat(tuned.siteHoldTicks()).isEqualTo(4);
        assertThat(tuned.siteCount()).isEqualTo(5);
        assertThat(tuned.sites().radius()).isEqualTo(8);
        assertThat(tuned.sites().income()).isEqualTo(2);
        assertThat(tuned.sites().maxPoints())
                .as("the rest keep their defaults")
                .isEqualTo(SiteRules.DEFAULT_MAX_POINTS);

        for (String bad : List.of(
                "\"siteHoldTicks\":0",
                "\"siteHoldTicks\":1.5",
                "\"siteCount\":17",
                "\"siteCount\":\"3\"",
                "\"sites\":3",
                "\"sites\":{\"radius\":0}",
                "\"sites\":{\"radius\":65}",
                "\"sites\":{\"capturePerSecond\":0}",
                "\"sites\":{\"incomeTicks\":0}",
                "\"sites\":{\"income\":-1}",
                "\"sites\":{\"radius\":6.5}",
                "\"sites\":{\"speed\":1}")) {
            assertThatThrownBy(() -> VictoryRules.fromJson(
                            json("{\"wonderHoldTicks\":1,\"relicHoldTicks\":2,\"relicCount\":3," + bad + "}")))
                    .as(bad)
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void theDefaultsAndOlderRulesHashAsBeforeAndTunedSitesAreStateOfTheirOwn() {
        assertThat(VictoryRules.DEFAULTS.mix(9L)).isEqualTo(9L);
        VictoryRules oldTuned = new VictoryRules(30, 30, 5);
        long base = oldTuned.mix(9L);
        VictoryRules siteTuned = new VictoryRules(30, 30, 5, 6_000, 3, new SiteRules(6, 3, 40, 1, 40, 1));
        assertThat(siteTuned.mix(9L)).isNotEqualTo(base);
        assertThat(new VictoryRules(30, 30, 5, 6_001, 3, SiteRules.DEFAULTS).mix(9L))
                .isNotEqualTo(base)
                .isNotEqualTo(siteTuned.mix(9L));
        assertThat(new VictoryRules(30, 30, 5, 6_000, 3, SiteRules.DEFAULTS).mix(9L))
                .isEqualTo(base);
    }

    @Test
    void theCodecKeepsTunedSitesAndLeavesTheFieldsOutOfOlderFiles() {
        VictoryRules tuned = new VictoryRules(30, 30, 5, 100, 4, new SiteRules(9, 3, 60, 0, 20, 5));
        var encoded = VictoryRules.CODEC.encodeStart(JsonOps.INSTANCE, tuned).getOrThrow();
        assertThat(VictoryRules.CODEC.parse(JsonOps.INSTANCE, encoded).getOrThrow())
                .isEqualTo(tuned);
        assertThat(VictoryRules.CODEC
                        .parse(JsonOps.INSTANCE, json("{\"wonderHoldTicks\":5}"))
                        .getOrThrow()
                        .sites())
                .isEqualTo(SiteRules.DEFAULTS);
    }

    @Test
    void theSitesFlagHasCode6TheLongestJoinedIdFitsARuleChangeAndEveryMaskRoundTrips() {
        assertThat(Victory.SITES.wireCode()).isEqualTo(6);
        assertThat(Victory.Flag.SITES.code()).isEqualTo(6);
        assertThat(Victory.SITES.id()).isEqualTo("sites");
        assertThat(Victory.of("sites")).isEqualTo(Victory.SITES);
        assertThat(Victory.fromWireCode(6)).isEqualTo(Victory.SITES);
        String all = "conquest+civic_centre+wonder+regicide+relics+sites";
        assertThat(Victory.of(all).mask()).isEqualTo(63);
        assertThat(Victory.of(all).id()).isEqualTo(all);
        assertThat(all.length()).as("RuleChange's strings may be 64 bytes").isLessThanOrEqualTo(64);
        RuleChange change = new RuleChange("victory", all);
        assertThat(WireCodec.decode(
                        CommandKinds.DEFAULT.wireCodec(), WireCodec.encode(CommandKinds.DEFAULT.wireCodec(), change)))
                .isEqualTo(change);
        for (int mask = 0; mask < 64; mask++) {
            Victory v = Victory.fromMask(mask);
            assertThat(Victory.fromWireCode(v.wireCode())).as("mask %d", mask).isEqualTo(v);
            assertThat(Victory.of(v.id())).as("mask %d", mask).isEqualTo(v);
        }
        assertThatThrownBy(() -> Victory.fromMask(64)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Victory.fromWireCode(7)).isInstanceOf(IllegalArgumentException.class);
        assertThat(Victory.RELICS.or(Victory.SITES).hasSites()).isTrue();
        assertThat(Victory.SITES.with(Victory.Flag.SITES, false).isNone()).isTrue();
    }
}
