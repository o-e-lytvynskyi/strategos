package dev.strategos.core.content;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.List;

/**
 * An ordered campaign catalogue. Carry-over flags describe the transition into a chapter from the immediately
 * preceding one. Each chapter defaults independently to no carry-over. The first has no incoming transition.
 */
public record CampaignDef(String id, String titleKey, String descriptionKey, List<Chapter> chapters) {
    private static final Codec<String> ID = ScenarioScript.boundedString(ScenarioScript.MAX_ID_BYTES);
    private static final Codec<String> KEY = ScenarioScript.boundedString(ScenarioScript.MAX_TITLE_BYTES);

    static final MapCodec<CampaignDef> FIELDS = RecordCodecBuilder.mapCodec(i -> i.group(
                    ID.fieldOf("id").forGetter(CampaignDef::id),
                    KEY.fieldOf("titleKey").forGetter(CampaignDef::titleKey),
                    KEY.fieldOf("descriptionKey").forGetter(CampaignDef::descriptionKey),
                    Chapter.FIELDS.codec().listOf(1, 128).fieldOf("chapters").forGetter(CampaignDef::chapters))
            .apply(i, CampaignDef::new));
    public static final Codec<CampaignDef> CODEC = FIELDS.codec();

    public CampaignDef {
        chapters = List.copyOf(chapters);
    }

    public record Chapter(String scenarioId, String titleKey, CarryOver carryOver) {
        static final MapCodec<Chapter> FIELDS = RecordCodecBuilder.mapCodec(i -> i.group(
                        ID.fieldOf("scenarioId").forGetter(Chapter::scenarioId),
                        KEY.fieldOf("titleKey").forGetter(Chapter::titleKey),
                        CarryOver.FIELDS
                                .codec()
                                .optionalFieldOf("carryOver", CarryOver.NONE)
                                .forGetter(Chapter::carryOver))
                .apply(i, Chapter::new));
    }

    public record CarryOver(boolean resources, boolean units, boolean technology) {
        public static final CarryOver NONE = new CarryOver(false, false, false);

        static final MapCodec<CarryOver> FIELDS = RecordCodecBuilder.mapCodec(i -> i.group(
                        Codec.BOOL.optionalFieldOf("resources", false).forGetter(CarryOver::resources),
                        Codec.BOOL.optionalFieldOf("units", false).forGetter(CarryOver::units),
                        Codec.BOOL.optionalFieldOf("technology", false).forGetter(CarryOver::technology))
                .apply(i, CarryOver::new));
    }
}
