package dev.strategos.core.sim.ai;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.shared.Hasher;
import dev.strategos.core.sim.CommandEnvelope;
import dev.strategos.core.sim.TickOutputs;
import dev.strategos.core.testkit.SimHarness;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * M11 T10 (AI-12): turning the wave cycle into the attack plan changed no decision. A few seeded computer-against-
 * computer matches are played and the command stream the computers send is folded into a digest, which is compared with the
 * digest recorded on the parent commit (T9's code, the last before the attack package) in
 * {@code ai/attack-commands-golden.txt}. The computers' commands are not journaled (a replay thinks them again), so
 * the test reads them from the match's queue after each tick's think.
 *
 * <p>One line per match: {@code name/seed/limit}, the commands sent, then a running digest of every command with
 * its tick (issuer, sequence, tick received and the command's hash) at each {@value #EVERY}-tick mark and at the end,
 * so a divergence is placed within a few minutes. The golden is a statement about the AI's decisions: it is re-recorded
 * only when a task changes them on purpose ({@code STRATEGOS_WRITE_GOLDEN=<file>} writes the lines the run found).
 */
@Tag("slow") // five matches: verifySlow, not verify (core-test-budget)
class AttackJournalDiffTest {
    private static final long EVERY = 6_000;
    private static final long LIMIT = 24_000;
    private static final String GOLDEN = "ai/attack-commands-golden.txt";

    /** One match of the golden: a script, a seed, and whether the AI plays under fog. */
    private record Match(String script, long seed, boolean fogged) {
        String name() {
            return script + (fogged ? "-fog" : "") + "/" + seed + "/" + LIMIT;
        }
    }

    private static final List<Match> MATCHES = List.of(
            new Match("first_loop", 1, false),
            new Match("first_loop", 3, false),
            new Match("battle", 1, false),
            new Match("skirmish", 1, false),
            new Match("skirmish", 2, true));

    @Test
    void theCommandStreamsAreTheParentCommitsOwn() throws IOException {
        List<String> found = new ArrayList<>();
        for (Match m : MATCHES) {
            found.add(play(m));
        }
        String write = System.getenv("STRATEGOS_WRITE_GOLDEN");
        if (write != null) {
            Files.write(Path.of(write), found);
        }
        List<String> golden = Files.readAllLines(Path.of("src/test/resources", GOLDEN));
        assertThat(found).as("the commands each seeded match sends").isEqualTo(golden);
    }

    /** Folds each command the computers send into a running digest, and the digest at each mark. */
    private static final class Digest implements HeadlessMatch.Watcher {
        private long h = Hasher.start(1);
        private long commands;
        private long mark = EVERY;
        private final StringBuilder marks = new StringBuilder();

        @Override
        public void tick(SimHarness sim, TickOutputs out) {
            while (out.tick() >= mark) {
                marks.append(' ').append(Long.toHexString(Hasher.finish(h)));
                mark += EVERY;
            }
            // the computers' commands wait in the match's queue from their think until the next tick applies them
            for (CommandEnvelope c : sim.core().snapshot().pendingCommands()) {
                if (c.receivedTick() == out.tick()) {
                    Hasher hasher = Hasher.resume(h);
                    hasher.putLong(c.issuer().value());
                    hasher.putInt(c.clientSeq());
                    hasher.putLong(c.receivedTick());
                    c.command().hashInto(hasher);
                    h = hasher.state();
                    commands++;
                }
            }
        }
    }

    private static String play(Match m) {
        Digest digest = new Digest();
        HeadlessMatch.Result r = HeadlessMatch.run(
                m.seed(),
                LIMIT,
                HeadlessMatch.read("ai/" + m.script() + ".json"),
                digest,
                false,
                m.fogged() ? HeadlessMatch.FOGGED : HeadlessMatch.EXPLORED);
        while (digest.mark <= LIMIT) {
            digest.marks.append(' ').append(Long.toHexString(Hasher.finish(digest.h)));
            digest.mark += EVERY;
        }
        return m.name() + " commands=" + digest.commands + " ticks="
                + r.summary().ticks() + " marks" + digest.marks + " final=" + Long.toHexString(Hasher.finish(digest.h));
    }
}
