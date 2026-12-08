package dev.strategos.core.content;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class CampaignDefTest {
    @Test
    void orderedChaptersRoundTripWithDefaultsAndExplicitCarryOver() {
        var json = JsonParser.parseString("""
            {"id":"demo:campaign","titleKey":"demo.title","descriptionKey":"demo.description","chapters":[
              {"scenarioId":"demo:start","titleKey":"demo.first"},
              {"scenarioId":"demo:finish","titleKey":"demo.last","carryOver":{"resources":true,"technology":true}}
            ]}
            """).getAsJsonObject();
        List<TemplateProblem> problems = new ArrayList<>();
        var migrated = ContentSchema.migrate(ContentSchema.Kind.CAMPAIGN, json, "campaign.json", problems);
        assertThat(problems).isEmpty();
        var campaign = CampaignDef.CODEC.parse(JsonOps.INSTANCE, migrated).getOrThrow();
        assertThat(campaign.chapters())
                .extracting(CampaignDef.Chapter::scenarioId)
                .containsExactly("demo:start", "demo:finish");
        assertThat(campaign.chapters())
                .extracting(CampaignDef.Chapter::carryOver)
                .containsExactly(CampaignDef.CarryOver.NONE, new CampaignDef.CarryOver(true, false, true));
        assertThat(CampaignDef.CODEC.encodeStart(JsonOps.INSTANCE, campaign).getOrThrow())
                .isEqualTo(json);
    }
}
