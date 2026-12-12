package dev.strategos.mod.server.content;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import dev.strategos.core.content.Blueprint;
import dev.strategos.core.content.CivDef;
import dev.strategos.core.content.CivilisationArt;
import dev.strategos.core.content.TechDef;
import dev.strategos.core.content.TemplateProblem;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.content.UnitTemplate;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * What a compiled set may only learn on the server (spec §6.6): each body's entity type registered, its model one its
 * type's renderer draws, and its skin one M1 ships (fixed lists until UNIT-09's assets grow). The core compiler has already checked
 * the keys and types; M1's templates name no items, blocks or productions yet.
 */
public final class TemplateLint {
    private TemplateLint() {}

    /** The models the renderer of body type {@code type} draws: the humanoid, the animals' (ECO-16) the ram (CMB-09), the catapult (CMB-15) or the ships' (UNIT-08). */
    public static List<String> models(String type) {
        return switch (type) {
            case "strategos:unit_fauna" -> List.of("chicken", "pig", "sheep");
            case "strategos:unit_large" -> List.of("ram", "catapult");
            case "strategos:unit_ship" -> List.of("fishing_boat", "transport", "warship");
            default -> List.of("humanoid");
        };
    }

    /** The skins M1 ships, and none: the default civilisation's art. */
    static List<String> skins() {
        return skins(CivDef.Art.ROMAN);
    }

    private static List<String> skins(CivDef.Art art) {
        List<String> out = new ArrayList<>();
        out.add("");
        out.addAll(art.skins());
        return out;
    }

    /** The skins {@code set}'s civilisations offer (T26: each civilisation's {@code art}), and none. */
    static List<String> skins(TemplateSet set) {
        java.util.SortedSet<String> out = new java.util.TreeSet<>();
        set.civs().forEach(civ -> out.addAll(civ.art().skins()));
        return skins(new CivDef.Art(CivilisationArt.PLACEHOLDER, List.copyOf(out), ""));
    }

    /**
     * Whether {@code skin} is allowed: empty, a shipped {@code strategos} skin, or a valid non-{@code strategos}
     * resource location provided by a resource pack (DATA-05).
     */
    private static boolean isAllowedSkin(String skin, List<String> allowed) {
        if (allowed.contains(skin)) {
            return true;
        }
        ResourceLocation rl = ResourceLocation.tryParse(skin);
        if (rl == null || "strategos".equals(rl.getNamespace())) {
            return false;
        }
        return !rl.getPath().isEmpty() && !rl.getPath().contains("..");
    }

    /** The problems of {@code set} against the server's registries; {@code files} gives each template's file. */
    public static List<TemplateProblem> check(TemplateSet set, RegistryAccess registries, FileOf files) {
        return check(set, registries, files, tech -> tech.id().value());
    }

    /** As above, and each tech's icon an item of the registry; {@code techFiles} gives each tech's file (TECH-01). */
    public static List<TemplateProblem> check(
            TemplateSet set, RegistryAccess registries, FileOf files, TechFileOf techFiles) {
        List<TemplateProblem> problems = new ArrayList<>(templates(set, registries, files));
        var items = registries.registryOrThrow(Registries.ITEM);
        for (TechDef tech : set.techs()) {
            ResourceLocation icon = ResourceLocation.tryParse(tech.icon());
            if (icon == null || !items.containsKey(icon)) {
                problems.add(TemplateProblem.error(
                        techFiles.of(tech), "/icon", "unknown item '" + tech.icon() + "' for an icon"));
            }
        }
        return problems;
    }

    private static List<TemplateProblem> templates(TemplateSet set, RegistryAccess registries, FileOf files) {
        List<TemplateProblem> problems = new ArrayList<>();
        var entities = registries.registryOrThrow(Registries.ENTITY_TYPE);
        List<String> skins = skins(set);
        List<CivDef.Art> arts = set.civs().stream().map(CivDef::art).toList();
        for (UnitTemplate t : set.all()) {
            String file = files.of(t);
            if (t.isBuilding()) {
                Blueprint bp = set.blueprint(t.netIndex());
                if (bp != null) {
                    problems.addAll(palette(bp, file, arts));
                }
                continue;
            }
            ResourceLocation type = ResourceLocation.tryParse(t.bodyType());
            if (type == null || !entities.containsKey(type)) {
                problems.add(
                        TemplateProblem.error(file, "/Body/entityType", "unknown entity type '" + t.bodyType() + "'"));
            }
            if (!models(t.bodyType()).contains(t.model())) {
                problems.add(TemplateProblem.error(
                        file,
                        "/Body/model",
                        "unknown model '" + t.model() + "'; " + t.bodyType() + " draws " + models(t.bodyType())));
            }
            if (!isAllowedSkin(t.skin(), skins)) {
                String msg = "unknown skin '" + t.skin() + "'; expected a shipped skin or <namespace>:<path>";
                problems.add(TemplateProblem.error(file, "/Body/skin", msg));
            }
        }
        return problems;
    }

    /**
     * A blueprint's palette (BLD-01.2): every state parses, and none burns, since fire would remove a building's blocks
     * behind the core's back (04 §11.9); nor may a state carry a block entity, which M3's buildings never need, but the town bell (BLD-16): its entity holds
     * nothing the core keeps and the world creates it with the block.
     */
    static List<TemplateProblem> palette(Blueprint bp, String file) {
        return palette(bp, file, List.of(CivDef.Art.ROMAN));
    }

    /** As above, and each of {@code arts} (the civilisations') remap of the blueprint's states as well. */
    static List<TemplateProblem> palette(Blueprint bp, String file, List<CivDef.Art> arts) {
        List<TemplateProblem> problems = new ArrayList<>();
        var materials = new java.util.LinkedHashSet<>(bp.palette());
        for (CivDef.Art art : arts) {
            for (String text : bp.palette()) {
                materials.add(CivilisationArt.material(art, bp.id(), text));
            }
        }
        for (String text : materials) {
            BlockState state;
            try {
                state = BlockStateParser.parseForBlock(BuiltInRegistries.BLOCK.asLookup(), text, false)
                        .blockState();
            } catch (CommandSyntaxException e) {
                problems.add(TemplateProblem.error(file, "/Blueprint/palette", "not a block state: " + text));
                continue;
            }
            if (state.isFlammable(EmptyBlockGetter.INSTANCE, BlockPos.ZERO, Direction.UP)) {
                problems.add(TemplateProblem.error(
                        file, "/Blueprint/palette", bp.id() + " holds " + text + ", which burns"));
            }
            if (state.hasBlockEntity() && !state.is(Blocks.BELL)) {
                problems.add(TemplateProblem.error(
                        file, "/Blueprint/palette", bp.id() + " holds " + text + ", a block entity"));
            }
        }
        return problems;
    }

    /** The file a tech came from, for its problems. */
    @FunctionalInterface
    public interface TechFileOf {
        String of(TechDef tech);
    }

    /** The file a template came from, for its problems. */
    @FunctionalInterface
    public interface FileOf {
        String of(UnitTemplate template);
    }
}
