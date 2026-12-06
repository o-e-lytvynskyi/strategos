package dev.strategos.core.testkit;

import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.sim.ai.AiData;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.jspecify.annotations.Nullable;

/**
 * The shipped computer-player profiles as a data pack's {@code AiProfiles} composes them (AI-14): a profile's
 * openings and personalities read from the {@code ai/} folder beside it, composed against the built-in templates with
 * the profile's default personality pinned. Tests and benchmarks that play {@code skirmish.json} read it here, so they
 * play the script a match plays.
 */
public final class AiProfileFiles {
    private AiProfileFiles() {}

    /** Profile {@code profile} ({@code skirmish} for {@code ai/skirmish.json}) of the data folder {@code strategosData}. */
    public static String script(Path strategosData, String profile) {
        return script(strategosData, profile, "");
    }

    /** As above with personality {@code personality} pinned ("" leaves the draw to the match, as in play). */
    public static String script(Path strategosData, String profile, String personality) {
        Path ai = strategosData.resolve("ai");
        String file = "ai/" + profile + ".json";
        return AiData.compose(
                file,
                read(ai.resolve(profile + ".json")),
                id -> readOrNull(ai.resolve("openings").resolve(id + ".json")),
                id -> readOrNull(ai.resolve("personalities").resolve(id + ".json")),
                TemplateSet.builtin(),
                personality);
    }

    private static String read(Path file) {
        try {
            return Files.readString(file);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static @Nullable String readOrNull(Path file) {
        return Files.isRegularFile(file) ? read(file) : null;
    }
}
