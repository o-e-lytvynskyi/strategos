package dev.strategos.core.protocol;

import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.shared.Winners;
import java.util.List;

/**
 * The {@code match_event} payload (MATCH-01, UI-12, MATCH-10): at {@code tick}, faction {@code faction} was defeated
 * ({@link #DEFEATED}), or the match ended ({@link #ENDED}), {@code winners} its full ordered surviving coalition and
 * {@code faction} its first member (-1 for a draw), after {@code ticks} ticks, both to every participant of match
 * {@code matchId}; or {@code faction} is under attack at match-local ({@code x}, {@code z}) ({@link #ALERT}), to that
 * faction's players only; or {@code faction}'s computer player announced a wave mustering at ({@code x}, {@code z})
 * that leaves at tick {@code ticks} ({@link #WAVE}), to every participant; or {@code faction} reached a phase
 * ({@link #PHASE}): {@code ticks} carries the phase's ordinal (1 for Town) and there is no place, to every participant;
 * or a hold-to-win countdown started ({@link #COUNTDOWN_START}) with {@code condition} and end tick {@code ticks}, or
 * was cancelled ({@link #COUNTDOWN_CANCEL}), to every participant.
 */
@CoreApi
public record MatchNews(
        int matchId,
        long tick,
        int kind,
        int faction,
        long ticks,
        float x,
        float z,
        List<Integer> winners,
        int condition) {
    public static final int DEFEATED = 0;
    public static final int ENDED = 1;
    public static final int ALERT = 2;
    public static final int WAVE = 3;
    public static final int PHASE = 4;
    public static final int COUNTDOWN_START = 5;
    public static final int COUNTDOWN_CANCEL = 6;

    /** A defeat or the end or a phase notice, at no place. */
    public MatchNews(int matchId, long tick, int kind, int faction, long ticks) {
        this(matchId, tick, kind, faction, ticks, 0, 0);
    }

    public MatchNews(int matchId, long tick, int kind, int faction, long ticks, float x, float z) {
        this(matchId, tick, kind, faction, ticks, x, z, kind == ENDED ? Winners.legacy(faction) : List.of(), 0);
    }

    public MatchNews(
            int matchId, long tick, int kind, int faction, long ticks, float x, float z, List<Integer> winners) {
        this(matchId, tick, kind, faction, ticks, x, z, winners, 0);
    }

    /** A hold-to-win countdown start notice, carrying {@code condition} and {@code endTick}. */
    public static MatchNews countdownStart(int matchId, long tick, int condition, int holder, long endTick) {
        return new MatchNews(matchId, tick, COUNTDOWN_START, holder, endTick, 0, 0, List.of(), condition);
    }

    /** A hold-to-win countdown cancellation notice for {@code (condition, holder)}. */
    public static MatchNews countdownCancel(int matchId, long tick, int condition, int holder) {
        return new MatchNews(matchId, tick, COUNTDOWN_CANCEL, holder, 0, 0, 0, List.of(), condition);
    }

    public MatchNews {
        if (kind < DEFEATED || kind > COUNTDOWN_CANCEL) {
            throw new IllegalArgumentException("no match news of kind " + kind);
        }
        int mask = Winners.mask(winners);
        if ((kind == ENDED && faction != Winners.first(mask)) || (kind != ENDED && mask != 0)) {
            throw new IllegalArgumentException("winner set disagrees with match news");
        }
        boolean countdown = kind == COUNTDOWN_START || kind == COUNTDOWN_CANCEL;
        if (countdown && (condition < 0 || condition > 255)) {
            throw new IllegalArgumentException("countdown condition " + condition + " out of range");
        }
        if (!countdown && condition != 0) {
            throw new IllegalArgumentException("unexpected condition on match news kind " + kind);
        }
        winners = List.copyOf(winners);
    }

    public static final WireCodec<MatchNews> WIRE = new WireCodec<>() {
        @Override
        public void write(WireWriter out, MatchNews n) {
            out.writeVarInt(n.matchId()).writeVarLong(n.tick()).writeByte(n.kind());
            if (n.kind() == ENDED) WinnerWire.write(out, n.winners());
            else out.writeZigZag(n.faction());
            out.writeVarLong(n.ticks());
            if (n.kind() == ALERT || n.kind() == WAVE) {
                out.writeFloat(n.x()).writeFloat(n.z());
            } else if (n.kind() == COUNTDOWN_START || n.kind() == COUNTDOWN_CANCEL) {
                out.writeByte(n.condition());
            }
        }

        @Override
        public MatchNews read(WireReader in) {
            int matchId = in.readVarInt();
            long tick = in.readVarLong();
            int kind = in.readUnsignedByte();
            if (kind < DEFEATED || kind > COUNTDOWN_CANCEL) {
                throw new WireException("unknown match news kind " + kind);
            }
            List<Integer> winners = kind == ENDED ? WinnerWire.read(in) : List.of();
            int faction = kind == ENDED ? (winners.isEmpty() ? -1 : winners.getFirst()) : in.readZigZagInt();
            long ticks = in.readVarLong();
            if (kind == ALERT || kind == WAVE) {
                return new MatchNews(matchId, tick, kind, faction, ticks, in.readFloat(), in.readFloat());
            }
            int condition = (kind == COUNTDOWN_START || kind == COUNTDOWN_CANCEL) ? in.readUnsignedByte() : 0;
            return new MatchNews(matchId, tick, kind, faction, ticks, 0, 0, winners, condition);
        }

        @Override
        public int maxSize() {
            return 5 + 10 + 1 + 5 + 10 + 8 + 3;
        }
    };
}
