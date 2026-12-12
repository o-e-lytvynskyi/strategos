package dev.strategos.core.sim;

import dev.strategos.core.shared.CoreApi;

/**
 * Where a deploy unit's siege arm stands (CMB-15), as a view of the unit AI's states 34 to 36: unpacked means the arm
 * is up and the unit fires, packed that it is folded and the unit walks. {@link #NONE} is every unit without a
 * {@code Deploy}. The codes are the wire's and are never reused.
 */
@CoreApi
public enum DeployPhase {
    NONE(0),
    PACKED(1),
    UNPACKING(2),
    UNPACKED(3),
    PACKING(4);

    private final int code;

    DeployPhase(int code) {
        this.code = code;
    }

    /** The wire code. */
    public int code() {
        return code;
    }

    /** The phase of wire code {@code code}; {@link #NONE} for one unknown. */
    public static DeployPhase of(int code) {
        return switch (code) {
            case 1 -> PACKED;
            case 2 -> UNPACKING;
            case 3 -> UNPACKED;
            case 4 -> PACKING;
            default -> NONE;
        };
    }

    /** Whether the arm is rising or up. */
    public boolean raising() {
        return this == UNPACKING || this == UNPACKED;
    }
}
