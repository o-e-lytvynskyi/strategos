package dev.strategos.core.content;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class CampaignDefTest {
    @Test
    void carryOverIsIncomingAndTheFirstChapterHasNoPredecessor() {
        var json = JsonParser.parseString("""
            {"id":"demo:campaign","titleKey":"demo.title","descriptionKey":"demo.description","chapters":[
              {"scenarioId":"demo:start","titleKey":"demo.first","carryOver":{"units":true}}
            ]}
            """).getAsJsonObject();
        List<TemplateProblem> problems = new ArrayList<>();
        assertThat(ContentSchema.migrate(ContentSchema.Kind.CAMPAIGN, json, "campaign.json", problems))
                .isNull();
        assertThat(problems).extracting(TemplateProblem::pointer).containsExactly("/chapters/0/carryOver");
        assertThat(problems.getFirst().message()).contains("first chapter");
    }

    @Test
    void campaignTyposReportTheirFileAndChapterEvenWhenTheFlagDefaultsToFalse() {
        var json = JsonParser.parseString("""
            {"titlKey":"demo","chapters":[{"carryOver":{"units":false}},{"title":"end",
                "carryOver":{"unit":true,"technology":true}}]}
            """).getAsJsonObject();
        List<TemplateProblem> problems = new ArrayList<>();
        assertThat(ContentSchema.migrate(ContentSchema.Kind.CAMPAIGN, json, "campaign.json", problems))
                .isNull();
        assertThat(problems)
                .allMatch(p -> p.file().equals("campaign.json") && p.message().contains("unknown key"))
                .extracting(TemplateProblem::pointer)
                .containsExactly("/titlKey", "/chapters/1/title", "/chapters/1/carryOver/unit");
    }

    @Test
    void carryOverFlagsAreBooleansAndNeverInheritFromThePreviousChapter() {
        var json = JsonParser.parseString("""
            {"id":"demo:campaign","titleKey":"demo.title","descriptionKey":"demo.description","chapters":[
              {"scenarioId":"demo:start","titleKey":"demo.first","carryOver":{"technology":false}},
              {"scenarioId":"demo:middle","titleKey":"demo.middle","carryOver":{"units":true}},
              {"scenarioId":"demo:end","titleKey":"demo.last","carryOver":{"resources":1}}
            ]}
            """).getAsJsonObject();
        List<TemplateProblem> problems = new ArrayList<>();
        assertThat(ContentSchema.migrate(ContentSchema.Kind.CAMPAIGN, json, "campaign.json", problems))
                .isNull();
        assertThat(problems).extracting(TemplateProblem::pointer).containsExactly("/chapters/2/carryOver/resources");
        json.getAsJsonArray("chapters").get(2).getAsJsonObject().remove("carryOver");
        var migrated = ContentSchema.migrate(ContentSchema.Kind.CAMPAIGN, json, "valid.json", problems);
        var campaign = CampaignDef.CODEC.parse(JsonOps.INSTANCE, migrated).getOrThrow();
        assertThat(campaign.chapters())
                .extracting(CampaignDef.Chapter::carryOver)
                .containsExactly(
                        CampaignDef.CarryOver.NONE,
                        new CampaignDef.CarryOver(false, true, false),
                        CampaignDef.CarryOver.NONE);
    }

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
