package dev.strategos.core.sim.ai;

import dev.strategos.core.protocol.WireCodec;
import dev.strategos.core.protocol.WireException;
import dev.strategos.core.protocol.WireReader;
import dev.strategos.core.protocol.WireWriter;
import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.sim.PlayRules;
import java.util.ArrayList;
import java.util.List;

/**
 * What a computer player is given or denied, said openly (AI-15, D-19, M11 §2.8): for a level and a personality, every
 * handicap, every bonus and the fog rule as plain records, which the setup screen lists and the setup payload carries.
 * The numbers are the level's own knobs ({@link Levels.Knobs}), so the list cannot drift from what the script does.
 * A handicap is something the level does worse than Normal does; a bonus is something it does better than the
 * template, which only the top level has. Pace is a handicap below Normal's (think 20, reaction 60, commands 16) and
 * not a bonus above it: a faster think is skill, the open numbers are the cheat.
 *
 * <p>AFTER-M12: MATCH-08's setup screen reads these same records instead of its own list.
 */
@CoreApi
public final class AiDisclosure {
    /** What an entry is. */
    public enum Kind {
        /** The level plays worse than Normal in this. */
        HANDICAP(0),
        /** The level is given more than the template: only at {@link Levels#TOP}. */
        BONUS(1),
        /** The level sees through the fog (the rules allow it, and the level is the top one). */
        FOG(2),
        /** The personality's name: how this computer plays, shown with the level. */
        PERSONALITY(3);

        private final int code;

        Kind(int code) {
            this.code = code;
        }

        public int code() {
            return code;
        }
    }

    /** {@code what}: a stable lower-case key ({@code gather}, {@code train}, {@code think}, ...); {@code value}: its number, 0 for a yes-or-no one. */
    public record Entry(Kind kind, String what, double value) {
        public Entry {
            if (what.isEmpty() || what.length() > MAX_WHAT) {
                throw new IllegalArgumentException("a disclosure key of " + what.length() + " characters");
            }
        }
    }

    /** The longest key or personality name. */
    public static final int MAX_WHAT = 32;

    /** The most entries a list has. */
    public static final int MAX_ENTRIES = 24;

    private static final int NORMAL_THINK = 20;
    private static final int NORMAL_REACTION = 60;
    private static final int NORMAL_COMMANDS = 16;

    private AiDisclosure() {}

    /**
     * The disclosure of level {@code level} (its knobs {@code k}) playing as {@code personality} ("" none) under
     * {@code rules}: the handicaps first, then the bonuses, the fog rule and the personality.
     */
    public static List<Entry> of(String level, Levels.Knobs k, String personality, PlayRules rules) {
        List<Entry> out = new ArrayList<>();
        if (k.think() > NORMAL_THINK) {
            out.add(new Entry(Kind.HANDICAP, "think", k.think()));
        }
        if (k.reaction() > NORMAL_REACTION) {
            out.add(new Entry(Kind.HANDICAP, "reaction", k.reaction()));
        }
        if (k.commands() < NORMAL_COMMANDS) {
            out.add(new Entry(Kind.HANDICAP, "commands", k.commands()));
        }
        if (!k.expansion()) {
            out.add(new Entry(Kind.HANDICAP, "no_expansion", 0));
        } else if (k.expand() > 1) {
            out.add(new Entry(Kind.HANDICAP, "late_expansion", k.expand()));
        }
        if (k.tactics() && !k.battle().isEmpty()) {
            out.add(new Entry(Kind.HANDICAP, "weaker_battle", 0)); // the fight graded below the template's
        }
        if (k.counter() <= 0) {
            out.add(new Entry(Kind.HANDICAP, "no_counter", 0));
        }
        if (!k.allIn()) {
            out.add(new Entry(Kind.HANDICAP, "no_all_in", 0));
        }
        StrategyScript.Handicap h = k.handicap();
        if (h.gather() != 1) {
            out.add(new Entry(h.gather() < 1 ? Kind.HANDICAP : Kind.BONUS, "gather", h.gather()));
        }
        if (h.train() != 1) {
            out.add(new Entry(h.train() > 1 ? Kind.HANDICAP : Kind.BONUS, "train", h.train()));
        }
        if (level.equals(Levels.TOP) && rules.aiVision()) {
            out.add(new Entry(Kind.FOG, "sees_through_fog", 0));
        }
        if (!personality.isEmpty()) {
            out.add(new Entry(Kind.PERSONALITY, personality, 0));
        }
        return List.copyOf(out);
    }

    /** A list on the wire: a count, then each entry's kind, key and number. */
    public static final WireCodec<List<Entry>> WIRE = new WireCodec<>() {
        @Override
        public void write(WireWriter out, List<Entry> list) {
            out.writeByte(list.size());
            for (Entry e : list) {
                out.writeByte(e.kind().code()).writeString(e.what(), MAX_WHAT).writeDouble(e.value());
            }
        }

        @Override
        public List<Entry> read(WireReader in) {
            int n = in.readUnsignedByte();
            if (n > MAX_ENTRIES) {
                throw new WireException("a disclosure of " + n + " entries");
            }
            List<Entry> out = new ArrayList<>(n);
            for (int i = 0; i < n; i++) {
                Kind kind = kind(in.readUnsignedByte());
                String what = in.readString(MAX_WHAT);
                double value = in.readDouble();
                if (what.isEmpty() || Double.isNaN(value) || Double.isInfinite(value)) {
                    throw new WireException("a malformed disclosure entry");
                }
                out.add(new Entry(kind, what, value));
            }
            return List.copyOf(out);
        }

        @Override
        public int maxSize() {
            return 1 + MAX_ENTRIES * (1 + 5 + MAX_WHAT + 8);
        }
    };

    private static Kind kind(int code) {
        for (Kind k : Kind.values()) {
            if (k.code() == code) {
                return k;
            }
        }
        throw new WireException("unknown disclosure kind " + code);
    }
}
