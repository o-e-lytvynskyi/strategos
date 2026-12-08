package dev.strategos.core.content;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.List;

/** An ordered campaign catalogue. Carry-over flags describe the transition into a chapter. */
public record CampaignDef(String id, String titleKey, String descriptionKey, List<Chapter> chapters) {
    private static final Codec<String> ID = ScenarioScript.boundedString(ScenarioScript.MAX_ID_BYTES);
    private static final Codec<String> KEY = ScenarioScript.boundedString(ScenarioScript.MAX_TITLE_BYTES);

    public static final Codec<CampaignDef> CODEC = RecordCodecBuilder.create(i -> i.group(
                    ID.fieldOf("id").forGetter(CampaignDef::id),
                    KEY.fieldOf("titleKey").forGetter(CampaignDef::titleKey),
                    KEY.fieldOf("descriptionKey").forGetter(CampaignDef::descriptionKey),
                    Chapter.CODEC.listOf(1, 128).fieldOf("chapters").forGetter(CampaignDef::chapters))
            .apply(i, CampaignDef::new));

    public CampaignDef {
        chapters = List.copyOf(chapters);
    }

    public record Chapter(String scenarioId, String titleKey, CarryOver carryOver) {
        private static final Codec<Chapter> CODEC = RecordCodecBuilder.create(i -> i.group(
                        ID.fieldOf("scenarioId").forGetter(Chapter::scenarioId),
                        KEY.fieldOf("titleKey").forGetter(Chapter::titleKey),
                        CarryOver.CODEC
                                .optionalFieldOf("carryOver", CarryOver.NONE)
                                .forGetter(Chapter::carryOver))
                .apply(i, Chapter::new));
    }

    public record CarryOver(boolean resources, boolean units, boolean technology) {
        public static final CarryOver NONE = new CarryOver(false, false, false);

        private static final Codec<CarryOver> CODEC = RecordCodecBuilder.create(i -> i.group(
                        Codec.BOOL.optionalFieldOf("resources", false).forGetter(CarryOver::resources),
                        Codec.BOOL.optionalFieldOf("units", false).forGetter(CarryOver::units),
                        Codec.BOOL.optionalFieldOf("technology", false).forGetter(CarryOver::technology))
                .apply(i, CarryOver::new));
    }
}
