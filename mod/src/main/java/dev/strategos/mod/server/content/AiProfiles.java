package dev.strategos.mod.server.content;

import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.sim.ai.AiData;
import dev.strategos.mod.StrategosServer;
import java.io.BufferedReader;
import java.io.IOException;
import java.util.stream.Collectors;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import org.jspecify.annotations.Nullable;

/**
 * The data packs' computer strategies (AI-14, M11 §2.7): a profile {@code data/<ns>/strategos/ai/<profile>.json} names
 * its openings ({@code ai/openings/<id>.json}) and personalities ({@code ai/personalities/<id>.json}) by id, and this
 * reads them through the resource manager and composes the one self-contained script {@code SetAi} carries, so a journal
 * replays it alone. The rules and the validation, which names the file and the field, are the core's
 * ({@link AiData}); a failure is an {@link IllegalArgumentException}. Every caller that sends a profile's script gets it
 * here ({@link Scenarios#script}).
 */
public final class AiProfiles {
    private AiProfiles() {}

    /**
     * Strategy {@code profile}, composed with the profile's default personality; a profile without a namespace is
     * Strategos's. Null when no data pack has it. Build steps are checked against the running server's templates.
     */
    public static @Nullable String script(MinecraftServer server, String profile) {
        StrategosServer running = StrategosServer.getOrNull();
        TemplateSet templates =
                running == null ? TemplateSet.builtin() : running.templates().set();
        return compose(server.getResourceManager(), profile, templates, "");
    }

    /**
     * Strategy {@code profile} from {@code resources} with personality {@code personality} pinned ("" the profile's
     * default); null when the profile has no file.
     */
    public static @Nullable String compose(
            ResourceManager resources, String profile, TemplateSet templates, String personality) {
        ResourceLocation id = profile.contains(":")
                ? ResourceLocation.parse(profile)
                : ResourceLocation.fromNamespaceAndPath("strategos", profile);
        String text = read(resources, id.getNamespace(), "ai/" + id.getPath());
        if (text == null) {
            return null;
        }
        return AiData.compose(
                AiData.file("ai", id.getPath()),
                text,
                opening -> read(resources, id.getNamespace(), AiData.OPENINGS_DIR + "/" + opening),
                other -> read(resources, id.getNamespace(), AiData.PERSONALITIES_DIR + "/" + other),
                templates,
                personality);
    }

    /** {@code data/<namespace>/strategos/<path>.json}, or null when no pack has it. */
    private static @Nullable String read(ResourceManager resources, String namespace, String path) {
        ResourceLocation file = ResourceLocation.tryBuild(namespace, "strategos/" + path + ".json");
        if (file == null) {
            return null; // an id that is no resource path names no file
        }
        Resource resource = resources.getResource(file).orElse(null);
        if (resource == null) {
            return null;
        }
        try (BufferedReader reader = resource.openAsReader()) {
            return reader.lines().collect(Collectors.joining("\n"));
        } catch (IOException e) {
            throw new IllegalArgumentException(file + ": " + e.getMessage(), e);
        }
    }
}
