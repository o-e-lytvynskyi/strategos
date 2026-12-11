package dev.strategos.core.shared;

/**
 * How a match ends (MATCH-10): an immutable value over a bitmask of {@link Flag}s where {@link #NONE} has mask 0,
 * single flags keep their fixed legacy wire/rule codes (CONQUEST 0, CIVIC_CENTRE 1, NONE 2, WONDER 3, REGICIDE 4,
 * RELICS 5, SITES 6), and combinations join their ids with {@code '+'} and encode on the wire as {@code 0x80 | mask}.
 */
@CoreApi
public record Victory(int mask) {
    /** Individual victory conditions with fixed wire/rule codes. */
    @CoreApi
    public enum Flag {
        /** A faction with no unit and no building but fields and decorations left loses (M6 §2.3). */
        CONQUEST(0, 0, "conquest"),
        /** A faction whose last civic centre falls, or who resigns, loses; the last one standing wins. */
        CIVIC_CENTRE(1, 1, "civic_centre"),
        /** A City-phase wonder building held complete for {@code wonderHoldTicks} wins (MATCH-10). */
        WONDER(3, 2, "wonder"),
        /** Each faction starts with a hero; its death defeats the faction (MATCH-10). */
        REGICIDE(4, 3, "regicide"),
        /** Hold {@code relicCount} relics for {@code relicHoldTicks} to win (MATCH-10 T12). */
        RELICS(5, 4, "relics"),
        /** Own every sacred site for {@code siteHoldTicks} to win (MATCH-15 T13). */
        SITES(6, 5, "sites");

        private final int code;
        private final int bit;
        private final String id;

        Flag(int code, int bit, String id) {
            this.code = code;
            this.bit = bit;
            this.id = id;
        }

        /** Fixed protocol/data code (CONQUEST 0, CIVIC_CENTRE 1, WONDER 3, REGICIDE 4, RELICS 5, SITES 6). */
        public int code() {
            return code;
        }

        int bitMask() {
            return 1 << bit;
        }

        public String id() {
            return id;
        }

        public static Flag byId(String id) {
            for (Flag flag : values()) {
                if (flag.id.equals(id)) {
                    return flag;
                }
            }
            throw new IllegalArgumentException("unknown victory rule '" + id + "'");
        }
    }

    public static final int NONE_CODE = 2;
    private static final int MULTI_BIT = 0x80;
    private static final int ALL_MASK = (1 << 6) - 1;

    /** It never ends by itself: tests and sandboxes. */
    public static final Victory NONE = new Victory(0);
    /** A faction with no unit and no building but fields and decorations left loses (M6 §2.3). */
    public static final Victory CONQUEST = new Victory(Flag.CONQUEST.bitMask());
    /** A faction whose last civic centre falls, or who resigns, loses; the last one standing wins (§1.6 row 18). */
    public static final Victory CIVIC_CENTRE = new Victory(Flag.CIVIC_CENTRE.bitMask());
    /** A faction that builds and holds a Wonder for the configured duration wins (MATCH-10). */
    public static final Victory WONDER = new Victory(Flag.WONDER.bitMask());
    /** Each faction starts with a hero; its death defeats the faction (MATCH-10). */
    public static final Victory REGICIDE = new Victory(Flag.REGICIDE.bitMask());
    /** A faction that collects and holds all relics for the configured duration wins (MATCH-10 T12). */
    public static final Victory RELICS = new Victory(Flag.RELICS.bitMask());

    /** A faction that owns every sacred site for the configured duration wins (MATCH-15 T13). */
    public static final Victory SITES = new Victory(Flag.SITES.bitMask());

    public Victory {
        if (mask < 0 || mask > ALL_MASK) {
            throw new IllegalArgumentException("invalid victory mask " + mask);
        }
    }

    public boolean isNone() {
        return mask == 0;
    }

    public boolean has(Flag flag) {
        return (mask & flag.bitMask()) != 0;
    }

    public boolean hasConquest() {
        return has(Flag.CONQUEST);
    }

    public boolean hasCivicCentre() {
        return has(Flag.CIVIC_CENTRE);
    }

    public boolean hasWonder() {
        return has(Flag.WONDER);
    }

    public boolean hasRegicide() {
        return has(Flag.REGICIDE);
    }

    public boolean hasRelics() {
        return has(Flag.RELICS);
    }

    public boolean hasSites() {
        return has(Flag.SITES);
    }

    /** Returns the flag set with {@code flag} turned on or off. */
    public Victory with(Flag flag, boolean enabled) {
        return new Victory(enabled ? (mask | flag.bitMask()) : (mask & ~flag.bitMask()));
    }

    /** Returns the union of this flag set and {@code other}. */
    public Victory or(Victory other) {
        return new Victory(mask | other.mask);
    }

    public static Victory fromMask(int mask) {
        return new Victory(mask);
    }

    public static Victory of(Flag... flags) {
        int mask = 0;
        for (Flag flag : flags) {
            mask |= flag.bitMask();
        }
        return new Victory(mask);
    }

    /** Single-byte wire encoding preserving legacy single codes (0..6) and using {@code 0x80 | mask} for combinations. */
    public int wireCode() {
        if (mask == 0) {
            return NONE_CODE;
        }
        if (Integer.bitCount(mask) == 1) {
            for (Flag flag : Flag.values()) {
                if (has(flag)) {
                    return flag.code();
                }
            }
        }
        return MULTI_BIT | mask;
    }

    /** Decodes a single-byte wire code produced by {@link #wireCode()}. */
    public static Victory fromWireCode(int code) {
        if (code == NONE_CODE) {
            return NONE;
        }
        for (Flag flag : Flag.values()) {
            if (flag.code() == code) {
                return new Victory(flag.bitMask());
            }
        }
        if ((code & MULTI_BIT) != 0 && (code & ~(MULTI_BIT | ALL_MASK)) == 0) {
            int mask = code & ALL_MASK;
            if (Integer.bitCount(mask) >= 2) {
                return new Victory(mask);
            }
        }
        throw new IllegalArgumentException("unknown victory code " + code);
    }

    /** Canonical string id: {@code "none"}, a single flag id, or flag ids in declaration order joined by {@code '+'}. */
    public String id() {
        if (mask == 0) {
            return "none";
        }
        StringBuilder sb = new StringBuilder();
        for (Flag flag : Flag.values()) {
            if (has(flag)) {
                if (!sb.isEmpty()) {
                    sb.append('+');
                }
                sb.append(flag.id());
            }
        }
        return sb.toString();
    }

    /** Parses {@code "none"}, a single flag id, or {@code '+'}-separated flag ids. */
    public static Victory of(String id) {
        if ("none".equals(id)) {
            return NONE;
        }
        if (id.isEmpty()) {
            throw new IllegalArgumentException("unknown victory rule '" + id + "'");
        }
        int mask = 0;
        int start = 0;
        while (start <= id.length()) {
            int plus = id.indexOf('+', start);
            String part = plus < 0 ? id.substring(start) : id.substring(start, plus);
            if (part.isEmpty() || "none".equals(part)) {
                throw new IllegalArgumentException("unknown victory rule '" + id + "'");
            }
            mask |= Flag.byId(part).bitMask();
            if (plus < 0) {
                break;
            }
            start = plus + 1;
        }
        return new Victory(mask);
    }

    @Override
    public String toString() {
        return id();
    }
}
