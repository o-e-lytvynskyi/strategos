package dev.strategos.mod.entity;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.mod.platform.Ids;
import dev.strategos.mod.registry.ModEntityTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.ai.attributes.DefaultAttributes;
import org.junit.jupiter.api.Test;

/** UNIT-08: the ships' body type is kinematic like the other unit bodies, 3 x 1.5, the largest hull. */
class UnitShipTypeTest {

    @Test
    void theShipBodyIsAKinematicUnitBodyAtAFishingBoatsSize() {
        EntityType<UnitEntity> type = ModEntityTypes.UNIT_SHIP.get();

        assertThat(BuiltInRegistries.ENTITY_TYPE.getKey(type)).isEqualTo(Ids.id("unit_ship"));
        assertThat(type.getCategory()).isEqualTo(MobCategory.MISC);
        assertThat(type.canSerialize()).as("noSave").isFalse();
        assertThat(type.canSummon()).isFalse();
        assertThat(type.fireImmune()).isTrue();
        assertThat(type.updateInterval()).isEqualTo(3);
        assertThat(type.trackDeltas()).as("no velocity packets").isFalse();
        assertThat(type.getWidth()).isEqualTo(3.0F);
        assertThat(type.getHeight()).isEqualTo(1.5F);
        assertThat(DefaultAttributes.hasSupplier(type)).isTrue();
    }

    @Test
    void theFishingBoatsTemplateNamesItAndItsModel() {
        TemplateSet set = TemplateSet.builtin();
        var boat = set.byId(new TemplateId("strategos:unit/fishing_boat"));

        assertThat(boat).isNotNull();
        assertThat(ModEntityTypes.forTemplate(set, boat.netIndex())).isSameAs(ModEntityTypes.UNIT_SHIP.get());
        assertThat(boat.model()).isEqualTo("fishing_boat");
    }

    @Test
    void everyShipTemplatesBodyFitsTheTypesSize() {
        EntityType<UnitEntity> type = ModEntityTypes.UNIT_SHIP.get();
        var ships = TemplateSet.builtin().all().stream()
                .filter(t -> "strategos:unit_ship".equals(t.bodyType()))
                .toList();

        assertThat(ships).as("the fishing boat at least").isNotEmpty();
        for (var ship : ships) {
            assertThat(ship.width()).as(ship.id() + " width").isLessThanOrEqualTo(type.getWidth());
            assertThat(ship.height()).as(ship.id() + " height").isLessThanOrEqualTo(type.getHeight());
        }
    }
}
