package dev.strategos.mod.client;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.strategos.core.client.look.UnitLook;
import dev.strategos.core.content.CivilisationArt;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.FactionLook;
import dev.strategos.mod.entity.UnitEntity;
import dev.strategos.mod.entity.UnitSpawnData;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.HumanoidArmorModel;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.OutlineBufferSource;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.layers.HumanoidArmorLayer;
import net.minecraft.client.renderer.entity.layers.ItemInHandLayer;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.DyedItemColor;
import net.minecraft.world.level.block.entity.BannerPatternLayers;
import net.minecraft.world.level.block.entity.BannerPatterns;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * The unit renderer for the RTS view (UNIT-03, ART-01): the player model with the unit's skin, vanilla's armour and
 * held-item layers, no name tag, an outline in its faction's colour when
 * selected (the body's client glow), out to 192 blocks (the body's render distance). A body is dressed once, on its
 * first frame, in its {@link UnitLook}: the tunic dyed its faction's colour, its role's armour and its rest gear, and
 * again when its faction's equipment tiers move (TECH-03). Far or
 * crowded bodies draw without armour and items, and an outline is the body's alone ({@link UnitLod}, M4 T3).
 */
public final class UnitRenderer extends LivingEntityRenderer<UnitEntity, PlayerModel<UnitEntity>> {
    /** Referenced at run time, never copied into the mod (ADR-0005). */
    private static final ResourceLocation TEXTURE =
            ResourceLocation.withDefaultNamespace("textures/entity/player/wide/steve.png");

    private static final ResourceLocation ROMAN_TEXTURE =
            ResourceLocation.fromNamespaceAndPath("strategos", "textures/entity/roman.png");
    private static final int ROMAN_LOOK = 1 << 8;

    // Entity renderers are rebuilt on resource reload, so misses expire with the resource manager.
    private final Map<String, Optional<ResourceLocation>> skins = new HashMap<>();

    private boolean detailed = true; // this frame's verdict for the body being drawn (UnitLod)

    public UnitRenderer(EntityRendererProvider.Context ctx) {
        this(ctx, new PlayerModel<>(ctx.bakeLayer(ModelLayers.PLAYER), false));
    }

    /** With a model of its own: a mounted unit's rider (UNIT-06). */
    UnitRenderer(EntityRendererProvider.Context ctx, PlayerModel<UnitEntity> model) {
        super(ctx, model, 0.5F);
        addLayer(new Detailed(
                this,
                new HumanoidArmorLayer<>(
                        this,
                        new HumanoidArmorModel<>(ctx.bakeLayer(ModelLayers.PLAYER_INNER_ARMOR)),
                        new HumanoidArmorModel<>(ctx.bakeLayer(ModelLayers.PLAYER_OUTER_ARMOR)),
                        ctx.getModelManager())));
        addLayer(new Detailed(this, new ItemInHandLayer<>(this, ctx.getItemInHandRenderer())));
    }

    @Override
    public void render(
            UnitEntity entity, float yaw, float partialTicks, PoseStack pose, MultiBufferSource buffers, int light) {
        UnitSpawnData data = entity.spawnData();
        if (data != null) {
            var palette = StrategosClient.palette(data.matchId());
            var mode = StrategosClient.paletteMode();
            entity.factionColourOnClient(
                    mode != dev.strategos.core.client.look.PaletteMode.DEFAULT
                                    || palette.hasExplicitColour(data.faction())
                            ? (palette.colour(data.faction(), mode) & 0xFFFFFF)
                            : -1);
        }
        int tiers = data == null ? 0 : tiers(StrategosClient.looks(data.faction()));
        int appearance = isRoman(data) ? tiers | ROMAN_LOOK : tiers;
        if (!entity.dressed() || entity.dressedTiers() != appearance) {
            dress(entity, appearance);
        }
        Vec3 camera = entityRenderDispatcher.camera.getPosition();
        detailed = StrategosClient.unitLod().detailed(entity.position(), camera);
        MultiBufferSource into = buffers instanceof OutlineBufferSource
                ? UnitLod.bodyOnly(
                        buffers, Minecraft.getInstance().renderBuffers().bufferSource())
                : buffers;
        super.render(entity, yaw, partialTicks, pose, into, light);
    }

    /** A layer drawn only for a body {@link UnitLod} keeps detailed this frame. */
    private static final class Detailed extends RenderLayer<UnitEntity, PlayerModel<UnitEntity>> {
        private final UnitRenderer renderer;
        private final RenderLayer<UnitEntity, PlayerModel<UnitEntity>> layer;

        Detailed(UnitRenderer renderer, RenderLayer<UnitEntity, PlayerModel<UnitEntity>> layer) {
            super(renderer);
            this.renderer = renderer;
            this.layer = layer;
        }

        @Override
        public void render(
                PoseStack pose,
                MultiBufferSource buffers,
                int light,
                UnitEntity entity,
                float limbSwing,
                float limbSwingAmount,
                float partialTick,
                float ageInTicks,
                float netHeadYaw,
                float headPitch) {
            if (renderer.detailed) {
                layer.render(
                        pose,
                        buffers,
                        light,
                        entity,
                        limbSwing,
                        limbSwingAmount,
                        partialTick,
                        ageInTicks,
                        netHeadYaw,
                        headPitch);
            }
        }
    }

    /** The body's look, from its template's classes and its faction (ART-01's rules). */
    private static void dress(UnitEntity entity, int tiers) {
        UnitSpawnData data = entity.spawnData();
        TemplateSet templates = StrategosClient.templates();
        if (data == null || !templates.has(data.templateIndex())) {
            return;
        }
        UnitLook look = UnitLook.of(
                templates.byIndex(data.templateIndex()).classes(), data.faction(), tiers & 15, tiers >> 4 & 15);
        var palette = StrategosClient.palette(data.matchId());
        var mode = StrategosClient.paletteMode();
        if (mode != dev.strategos.core.client.look.PaletteMode.DEFAULT || palette.hasExplicitColour(data.faction())) {
            look = look.tinted(palette.colour(data.faction(), mode), palette.dyeName(data.faction(), mode));
        }
        ItemStack shield = item(look.shield(), look);
        if ((tiers & ROMAN_LOOK) != 0 && shield.is(Items.SHIELD)) {
            var patterns = entity.level().registryAccess().lookupOrThrow(Registries.BANNER_PATTERN);
            shield.set(
                    DataComponents.BANNER_PATTERNS,
                    new BannerPatternLayers.Builder()
                            .addIfRegistered(patterns, BannerPatterns.BORDER, DyeColor.YELLOW)
                            .addIfRegistered(patterns, BannerPatterns.STRIPE_CENTER, DyeColor.YELLOW)
                            .build());
        }
        entity.dress(
                item(look.head(), look),
                item(look.chest(), look),
                item(look.legs(), look),
                item(look.feet(), look),
                item(look.rest(), look),
                shield,
                tiers);
    }

    /** A faction's tiers in one number: the weapon low, the armour high. */
    private static int tiers(FactionLook look) {
        return look.weapon() | look.armour() << 4;
    }

    /** Vanilla item {@code id}: leather dyed the look's colour, a shield with its faction's banner; empty for none. */
    private static ItemStack item(String id, UnitLook look) {
        ResourceLocation rl = id.isEmpty() ? null : ResourceLocation.tryParse(id);
        if (rl == null) {
            return ItemStack.EMPTY;
        }
        ItemStack stack = new ItemStack(BuiltInRegistries.ITEM.get(rl));
        if (stack.is(ItemTags.DYEABLE)) {
            stack.set(DataComponents.DYED_COLOR, new DyedItemColor(look.dye(), false));
        }
        if (stack.is(Items.SHIELD)) {
            stack.set(DataComponents.BASE_COLOR, DyeColor.byName(look.shieldDye(), DyeColor.WHITE));
        }
        return stack;
    }

    @Override
    public ResourceLocation getTextureLocation(UnitEntity entity) {
        UnitSpawnData data = entity.spawnData();
        var templates = StrategosClient.templates();
        String skin = data != null && templates.has(data.templateIndex())
                ? templates.byIndex(data.templateIndex()).skin()
                : "";
        ResourceLocation fallback = isRoman(data) ? ROMAN_TEXTURE : TEXTURE;
        return skin.isEmpty()
                ? fallback
                : skins.computeIfAbsent(
                                skin,
                                key -> resolveSkin(
                                        key,
                                        id -> Minecraft.getInstance()
                                                .getResourceManager()
                                                .getResource(id)
                                                .isPresent()))
                        .orElse(fallback);
    }

    static Optional<ResourceLocation> resolveSkin(String skin, Predicate<ResourceLocation> present) {
        if ("steve".equals(skin)) return Optional.of(TEXTURE);
        if ("roman".equals(skin)) return Optional.of(ROMAN_TEXTURE).filter(present);
        if (skin.indexOf(':') <= 0) return Optional.empty();
        ResourceLocation location = ResourceLocation.tryParse(skin);
        if (location == null
                || location.getPath().isEmpty()
                || location.getPath().contains("..")) {
            return Optional.empty();
        }
        String path = location.getPath();
        if (path.endsWith(".png") && present.test(location)) return Optional.of(location);
        String texture = path.startsWith("textures/") ? path : "textures/entity/" + path;
        if (!texture.endsWith(".png")) texture += ".png";
        if (texture.equals(path)) return Optional.empty(); // the exact path was already checked
        ResourceLocation entityTexture = ResourceLocation.fromNamespaceAndPath(location.getNamespace(), texture);
        return Optional.of(entityTexture).filter(present);
    }

    private static boolean isRoman(@Nullable UnitSpawnData data) {
        var presentation = StrategosClient.presentation();
        return data != null
                && presentation != null
                && presentation.matchId() == data.matchId()
                && CivilisationArt.romanLook(
                        presentation.factions().style(data.faction()).civilisation());
    }

    /** No name tag: vanilla shows one over every living entity within 64 blocks, a crowd of labels from above (UNIT-03). */
    @Override
    protected boolean shouldShowName(UnitEntity entity) {
        return false;
    }
}
