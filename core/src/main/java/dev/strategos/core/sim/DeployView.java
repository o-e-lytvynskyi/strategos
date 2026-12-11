package dev.strategos.core.sim;

import dev.strategos.core.shared.CoreApi;

/**
 * A deploy unit's arm for a client to show (CMB-15): its {@code phase}, how far it is raised now in thousandths
 * ({@code raised}, 0 folded to 1000 up) and the ticks a full raise or fold takes ({@code ticks}, for the phases that
 * move it; 0 otherwise). A client eases the arm by itself between changes, so this is sent when the phase changes and
 * when a body comes into view, never every tick. A unit with no {@code Deploy} has {@link #NONE}.
 */
@CoreApi
public record DeployView(DeployPhase phase, int raised, int ticks) {
    public static final DeployView NONE = new DeployView(DeployPhase.NONE, 0, 0);

    /** The longest travel the packed form keeps: eleven bits. */
    static final int MAX_TICKS = 2047;

    private static final int PHASE_BITS = 3;
    private static final int RAISED_BITS = 10;

    public DeployView {
        raised = Math.max(0, Math.min(1000, raised));
        ticks = Math.max(0, Math.min(MAX_TICKS, ticks));
    }

    /** This view with its arm {@code raised} thousandths up. */
    public DeployView withRaised(int raised) {
        return new DeployView(phase, raised, ticks);
    }

    /** The view in one int, for an entity's synched data: phase, raised and ticks; {@link #NONE} is 0. */
    public int pack() {
        return phase.code() | raised << PHASE_BITS | ticks << (PHASE_BITS + RAISED_BITS);
    }

    /** The view {@link #pack} made. */
    public static DeployView unpack(int packed) {
        int p = packed & ((1 << PHASE_BITS) - 1);
        return new DeployView(
                DeployPhase.of(p),
                (packed >>> PHASE_BITS) & ((1 << RAISED_BITS) - 1),
                packed >>> (PHASE_BITS + RAISED_BITS));
    }
}
