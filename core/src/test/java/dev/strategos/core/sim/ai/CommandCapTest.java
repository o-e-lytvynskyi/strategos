package dev.strategos.core.sim.ai;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.protocol.Command;
import dev.strategos.core.protocol.Move;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.shared.Vec2d;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * M11 T7 (1.6 row 1): a think sends at most {@value ComputerPlayer#MAX_COMMANDS} commands, so the envelope id
 * {@code (tick << 7) | k} of AiSystem never repeats, whatever the level's command limit (none, at the open level).
 */
final class CommandCapTest {
    private static final Command MOVE = Move.replace(UnitSet.of(1), new Vec2d(1, 1));

    private static ComputerPlayer player() {
        return new ComputerPlayer(0, "t", Levels.resolve(HeadlessMatch.read("ai/skirmish.json"), "normal"));
    }

    @Test
    void aThinkTryingToSend200SendsTheFirst127AndEndsAndTheIdsAreUnique() {
        ComputerPlayer p = player();
        AiBudget budget = new AiBudget(AiBudget.CAP);
        List<Command> sent = new ArrayList<>();
        CommandSink sink = p.counting(100, budget, sent::add, 0);
        for (int i = 0; i < 200; i++) {
            sink.send(MOVE);
        }
        assertThat(sent).hasSize(ComputerPlayer.MAX_COMMANDS);
        assertThat(p.commands()).isEqualTo(ComputerPlayer.MAX_COMMANDS);
        assertThat(budget.exhausted())
                .as("the rest of the think waits for the next")
                .isTrue();
        Set<Integer> ids = new HashSet<>();
        for (long tick = 100; tick < 102; tick++) { // AiSystem's id, two consecutive ticks of full thinks
            for (int k = 0; k < sent.size(); k++) {
                ids.add((int) ((tick << 7) | k));
            }
        }
        assertThat(ids).hasSize(2 * ComputerPlayer.MAX_COMMANDS);
    }

    @Test
    void aLevelsOwnLimitStillEndsTheThinkFirst() {
        ComputerPlayer p = player();
        AiBudget budget = new AiBudget(AiBudget.CAP);
        List<Command> sent = new ArrayList<>();
        CommandSink sink = p.counting(100, budget, sent::add, 3);
        for (int i = 0; i < 10; i++) {
            if (!budget.exhausted()) {
                sink.send(MOVE);
            }
        }
        assertThat(sent).hasSize(3);
    }
}
