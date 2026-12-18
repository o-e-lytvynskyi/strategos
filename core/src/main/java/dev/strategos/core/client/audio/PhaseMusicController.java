package dev.strategos.core.client.audio;

import dev.strategos.core.protocol.FactionState;
import dev.strategos.core.protocol.MatchJoin;
import org.jspecify.annotations.Nullable;

/** Chooses phase music from the joined viewer's primary faction snapshot. */
public final class PhaseMusicController {
    public enum Command {
        KEEP,
        STOP,
        PLAY_VILLAGE,
        PLAY_TOWN,
        PLAY_CITY
    }

    private Command playing = Command.STOP;
    private int match = -1;
    private int faction = -1;

    /** A null join represents leaving RTS mode or disconnecting. */
    public Command update(@Nullable MatchJoin join, @Nullable FactionState state, boolean ended) {
        if (ended
                || join == null
                || join.primaryFaction() < 0
                || state == null
                || state.matchId() != join.matchId()
                || state.faction() != join.primaryFaction()) {
            return stop();
        }
        Command next = switch (state.phase()) {
            case 0 -> Command.PLAY_VILLAGE;
            case 1 -> Command.PLAY_TOWN;
            case 2 -> Command.PLAY_CITY;
            default -> Command.STOP;
        };
        if (next == Command.STOP) {
            return stop();
        }
        if (next == playing && match == state.matchId() && faction == state.faction()) {
            return Command.KEEP;
        }
        playing = next;
        match = state.matchId();
        faction = state.faction();
        return next;
    }

    private Command stop() {
        if (playing == Command.STOP) {
            return Command.KEEP;
        }
        playing = Command.STOP;
        match = -1;
        faction = -1;
        return Command.STOP;
    }
}
