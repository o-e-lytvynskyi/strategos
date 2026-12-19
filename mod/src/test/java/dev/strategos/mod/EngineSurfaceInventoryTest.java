package dev.strategos.mod;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.gson.JsonParser;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.tree.CommandNode;
import dev.strategos.core.shared.MatchId;
import dev.strategos.mod.registry.ModPayloads;
import dev.strategos.mod.registry.ModTickets;
import dev.strategos.mod.server.command.StrategosCommands;
import dev.strategos.mod.server.net.PayloadSpec;
import dev.strategos.mod.server.persist.MatchData;
import dev.strategos.mod.server.persist.RegistryData;
import dev.strategos.mod.testing.EngineSurface;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.ConnectionProtocol;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.PreparableReloadListener;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.network.registration.NetworkRegistry;
import net.neoforged.neoforge.registries.NeoForgeRegistries;
import net.neoforged.neoforge.registries.RegistryManager;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * QA-17.3, rule B12: the engine surface the code registers equals {@code engine-surface.json}, and every listed id
 * appears in the architecture's inventory (04 §2.5). The comparison is proved on three made-up surfaces.
 */
class EngineSurfaceInventoryTest {
    private static Path repo(String path) {
        return Path.of(System.getProperty("strategos.repoRoot"), path);
    }

    private static EngineSurface inventory() {
        return EngineSurface.read(repo("mod/src/test/resources/engine-surface.json"));
    }

    private static List<String> entityTypes() {
        return BuiltInRegistries.ENTITY_TYPE.keySet().stream()
                .map(ResourceLocation::toString)
                .toList();
    }

    private static List<String> attachmentTypes() {
        return NeoForgeRegistries.ATTACHMENT_TYPES.keySet().stream()
                .map(ResourceLocation::toString)
                .toList();
    }

    /** The saved-data names, a match's id written as {@code <id>}. */
    private static List<String> savedData() {
        return List.of(RegistryData.NAME, MatchData.name(new MatchId(7)).replace("7", "<id>"));
    }

    private static List<String> commandRoots() {
        CommandDispatcher<CommandSourceStack> dispatcher = new CommandDispatcher<>();
        StrategosCommands.register(dispatcher);
        List<String> roots = new ArrayList<>();
        for (CommandNode<CommandSourceStack> node : dispatcher.getRoot().getChildren()) {
            roots.add(node.getName());
        }
        return roots;
    }

    /** Every registered data map type, on any registry (RegistryManager.java:74). */
    private static List<String> dataMaps() {
        List<String> ids = new ArrayList<>();
        RegistryManager.getDataMaps().values().forEach(types -> types.keySet().forEach(id -> ids.add(id.toString())));
        return ids;
    }

    /**
     * The mod's world generation files and its tags on world generation registries, as {@code <registry dir> <id>}:
     * {@code worldgen/biome strategos:arena}, {@code tags/worldgen/world_preset #minecraft:normal}.
     */
    private static List<String> worldgen() throws IOException {
        Path data = modFile("data");
        List<String> ids = new ArrayList<>();
        try (Stream<Path> files = Files.walk(data)) {
            for (Path file : files.filter(p -> p.toString().endsWith(".json")).toList()) {
                List<String> parts = new ArrayList<>();
                data.relativize(file).forEach(part -> parts.add(part.toString()));
                boolean tag = parts.size() > 1 && parts.get(1).equals("tags");
                int at = tag ? 2 : 1;
                if (parts.size() < at + 3 || !parts.get(at).equals("worldgen")) {
                    continue;
                }
                String path = String.join("/", parts.subList(at + 2, parts.size()));
                ids.add((tag ? "tags/" : "") + "worldgen/" + parts.get(at + 1) + " " + (tag ? "#" : "") + parts.get(0)
                        + ":" + path.substring(0, path.length() - ".json".length()));
            }
        }
        return ids;
    }

    /** Our payloads that NeoForge's registry knows on the play protocol (NetworkRegistry.java:204). */
    private static List<String> payloads() {
        List<String> ids = new ArrayList<>();
        for (PayloadSpec spec : ModPayloads.specs()) {
            PacketFlow flow = spec.toClient() ? PacketFlow.CLIENTBOUND : PacketFlow.SERVERBOUND;
            if (NetworkRegistry.getCodec(spec.id(), ConnectionProtocol.PLAY, flow) != null) {
                ids.add(spec.id().toString());
            }
        }
        return ids;
    }

    private static List<String> ticketControllers() {
        return ModTickets.all().stream().map(c -> c.id().toString()).toList();
    }

    /** The names of the listeners the mod adds to every data pack reload. */
    private static List<String> reloadListeners() {
        return Strategos.reloadListeners().stream()
                .map(PreparableReloadListener::getName)
                .toList();
    }

    private static Path modFile(String... path) {
        return ModList.get().getModFileById(Strategos.MOD_ID).getFile().findResource(path);
    }

    /** Declared classes, including optional side lists, without loading a mixin class through the game loader. */
    private static List<String> mixinClasses() {
        List<String> names = new ArrayList<>();
        try {
            for (String config : EngineSurface.mixinConfigs(modsToml())) {
                var json = JsonParser.parseString(Files.readString(modFile(config), StandardCharsets.UTF_8))
                        .getAsJsonObject();
                String prefix = json.has("package") ? json.get("package").getAsString() + "." : "";
                for (String side : List.of("mixins", "client", "server")) {
                    if (json.has(side))
                        for (var name : json.getAsJsonArray(side)) names.add(prefix + name.getAsString());
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException("cannot probe declared mixin classes", e);
        }
        return List.copyOf(names);
    }

    /** Read actual injection targets from original class bytes, never by defining a mixin class. */
    private static List<String> mixinHooks(List<String> mixins) {
        List<String> hooks = new ArrayList<>();
        try {
            for (String mixin : mixins) {
                var reader = new ClassReader(Files.readAllBytes(modFile(mixin.replace('.', '/') + ".class")));
                reader.accept(
                        new ClassVisitor(Opcodes.ASM9) {
                            @Override
                            public MethodVisitor visitMethod(
                                    int access,
                                    String name,
                                    String descriptor,
                                    @Nullable String signature,
                                    String @Nullable [] exceptions) {
                                return new MethodVisitor(Opcodes.ASM9) {
                                    @Override
                                    public @Nullable AnnotationVisitor visitAnnotation(
                                            String descriptor, boolean visible) {
                                        boolean wraps = descriptor.equals(
                                                "Lcom/llamalad7/mixinextras/injector/wrapoperation/WrapOperation;");
                                        if (!wraps && !descriptor.startsWith("Lorg/spongepowered/asm/mixin/injection/"))
                                            return null;
                                        String hook = (wraps ? "@WrapOperation " : "") + mixin + "#";
                                        return new AnnotationVisitor(Opcodes.ASM9) {
                                            @Override
                                            public @Nullable AnnotationVisitor visitArray(String name) {
                                                if (!name.equals("method")) return null;
                                                return new AnnotationVisitor(Opcodes.ASM9) {
                                                    @Override
                                                    public void visit(@Nullable String name, @Nullable Object value) {
                                                        if (value instanceof String target) hooks.add(hook + target);
                                                    }
                                                };
                                            }
                                        };
                                    }
                                };
                            }
                        },
                        ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("cannot probe mixin injection targets", e);
        }
        return List.copyOf(hooks);
    }

    private static String modsToml() throws IOException {
        return Files.readString(modFile("META-INF", "neoforge.mods.toml"), StandardCharsets.UTF_8);
    }

    private static @Nullable String accessTransformers() throws IOException {
        Path cfg = modFile("META-INF", "accesstransformer.cfg");
        return Files.exists(cfg) ? Files.readString(cfg, StandardCharsets.UTF_8) : null;
    }

    private static EngineSurface code(List<String> entityTypes, String modsToml, @Nullable String transformers)
            throws IOException {
        return code(entityTypes, modsToml, transformers, worldgen());
    }

    private static EngineSurface code(
            List<String> entityTypes, String modsToml, @Nullable String transformers, List<String> worldgen) {
        return code(entityTypes, modsToml, transformers, worldgen, attachmentTypes());
    }

    private static EngineSurface code(
            List<String> entityTypes,
            String modsToml,
            @Nullable String transformers,
            List<String> worldgen,
            List<String> attachments) {
        List<String> mixins = mixinClasses();
        return code(entityTypes, modsToml, transformers, worldgen, attachments, mixins, mixinHooks(mixins));
    }

    private static EngineSurface code(
            List<String> entityTypes,
            String modsToml,
            @Nullable String transformers,
            List<String> worldgen,
            List<String> attachments,
            List<String> mixins,
            List<String> hooks) {
        return EngineSurface.ofCode(
                entityTypes,
                attachments,
                savedData(),
                commandRoots(),
                dataMaps(),
                modsToml,
                transformers,
                worldgen,
                ticketControllers(),
                reloadListeners(),
                StrategosConfig.files(),
                payloads(),
                mixins,
                hooks,
                inventory());
    }

    @Test
    void anUnlistedMixinClassIsReported() throws IOException {
        List<String> mixins = new ArrayList<>(mixinClasses());
        List<String> hooks = mixinHooks(mixins);
        mixins.add("dev.strategos.mod.mixin.UnlistedMixin");
        assertThat(EngineSurface.diff(
                        inventory(),
                        code(
                                entityTypes(),
                                modsToml(),
                                accessTransformers(),
                                worldgen(),
                                attachmentTypes(),
                                mixins,
                                hooks)))
                .containsExactly(
                        "mixins: dev.strategos.mod.mixin.UnlistedMixin is in the code but not in the inventory");
    }

    @Test
    void anUnlistedMixinInjectionIsReported() throws IOException {
        List<String> mixins = mixinClasses();
        List<String> hooks = new ArrayList<>(mixinHooks(mixins));
        hooks.add("dev.strategos.mod.mixin.ServerPlayerMixin#unlistedTarget");
        assertThat(EngineSurface.diff(
                        inventory(),
                        code(
                                entityTypes(),
                                modsToml(),
                                accessTransformers(),
                                worldgen(),
                                attachmentTypes(),
                                mixins,
                                hooks)))
                .containsExactly(
                        "mixinHooks: dev.strategos.mod.mixin.ServerPlayerMixin#unlistedTarget is in the code but not in the inventory");
    }

    @Test
    void theCodeRegistersExactlyTheInventory() throws IOException {
        assertThat(modsToml()).as("the mod's own metadata").contains("modId=\"strategos\"");
        assertThat(code(entityTypes(), modsToml(), accessTransformers()).of("accessTransformers"))
                .containsExactly(
                        "public net.minecraft.server.level.ChunkMap entityMap",
                        "public net.minecraft.server.level.ChunkMap$TrackedEntity");
        assertThat(commandRoots()).containsExactly("strategos");

        assertThat(EngineSurface.diff(inventory(), code(entityTypes(), modsToml(), accessTransformers())))
                .isEmpty();
    }

    @Test
    void everyListedIdIsInTheArchitecturesInventory() throws IOException {
        String doc = Files.readString(repo("docs/04-architecture.md"), StandardCharsets.UTF_8);
        int start = doc.indexOf("### 2.5 Engine-surface inventory");
        String section = doc.substring(start, doc.indexOf("\n## ", start));
        EngineSurface inventory = inventory();

        for (String kind : EngineSurface.KINDS) {
            for (String id : inventory.of(kind)) {
                String written = kind.equals("commands") || kind.equals("clientCommands")
                        ? "/" + id
                        : kind.equals("worldgen") ? id.substring(id.indexOf(' ') + 1) : id;
                assertThat(section).as("%s %s in 04 §2.5", kind, id).contains(written);
            }
        }
    }

    @Test
    void anUnlistedEntityTypeIsReported() throws IOException {
        List<String> types = new ArrayList<>(entityTypes());
        types.add("strategos:unit_spy");

        assertThat(EngineSurface.diff(inventory(), code(types, modsToml(), accessTransformers())))
                .containsExactly("entityTypes: strategos:unit_spy is in the code but not in the inventory");
    }

    @Test
    void anUnlistedAttachmentTypeIsReported() throws IOException {
        List<String> attachments = new ArrayList<>(attachmentTypes());
        attachments.add("strategos:unlisted_attachment");
        assertThat(EngineSurface.diff(
                        inventory(), code(entityTypes(), modsToml(), accessTransformers(), worldgen(), attachments)))
                .containsExactly(
                        "attachmentTypes: strategos:unlisted_attachment is in the code but not in the inventory");
    }

    @Test
    void aMixinsEntryIsReported() throws IOException {
        String toml = modsToml() + "\n[[mixins]]\nconfig=\"strategos.extra.mixins.json\"\n";

        assertThat(EngineSurface.diff(inventory(), code(entityTypes(), toml, accessTransformers())))
                .containsExactly("mixinConfigs: strategos.extra.mixins.json is in the code but not in the inventory");
    }

    @Test
    void aWorldgenFileIsReported() throws IOException {
        List<String> worldgen = new ArrayList<>(worldgen());
        worldgen.add("worldgen/structure strategos:fort");

        assertThat(EngineSurface.diff(inventory(), code(entityTypes(), modsToml(), accessTransformers(), worldgen)))
                .containsExactly("worldgen: worldgen/structure strategos:fort is in the code but not in the inventory");
    }

    @Test
    void anAccessTransformerLineIsReported() throws IOException {
        String cfg = accessTransformers() + "\n# a comment\npublic net.minecraft.server.level.ChunkMap extraField\n";

        assertThat(EngineSurface.diff(inventory(), code(entityTypes(), modsToml(), cfg)))
                .containsExactly("accessTransformers: public net.minecraft.server.level.ChunkMap extraField"
                        + " is in the code but not in the inventory");
    }

    @Test
    void inventoryHasNoUpdatePlayerCancellationHook() throws IOException {
        assertThat(inventory().of("mixinHooks")).noneMatch(hook -> hook.contains("updatePlayer"));
    }
}
