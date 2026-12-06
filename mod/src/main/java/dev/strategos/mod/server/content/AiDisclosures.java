package dev.strategos.mod.server.content;

import dev.strategos.core.protocol.SkirmishSetup;
import dev.strategos.core.sim.PlayRules;
import dev.strategos.core.sim.ai.AiDisclosure;
import dev.strategos.core.sim.ai.Levels;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * The disclosure of a setup's computer level (AI-15, D-19), from the level knobs of the shipped
 * {@code ai/skirmish.json}: the setup screen shows it before any world exists, and the lobby state carries it to every
 * member. A data pack that changes the numbers changes the match's script, not this list: the list is the shipped
 * ladder's, which is what a setup chooses from.
 */
public final class AiDisclosures {
    private static final String SHIPPED = "/data/strategos/strategos/ai/skirmish.json";

    private AiDisclosures() {}

    /** The records for the computer at {@code level}, under the setup's rules (AI vision off: the skirmish never sets it). */
    public static List<AiDisclosure.Entry> of(SkirmishSetup.Level level) {
        return AiDisclosure.of(level.id(), Levels.knobs(Holder.JSON, level.id()), "", PlayRules.DEFAULTS);
    }

    /** The shipped script, read once. */
    private static final class Holder {
        static final String JSON = read();

        private static String read() {
            try (InputStream in = AiDisclosures.class.getResourceAsStream(SHIPPED)) {
                if (in == null) {
                    throw new IllegalStateException("the mod jar has no " + SHIPPED);
                }
                return new String(in.readAllBytes(), StandardCharsets.UTF_8);
            } catch (IOException e) {
                throw new IllegalStateException(SHIPPED + ": " + e.getMessage(), e);
            }
        }
    }
}
