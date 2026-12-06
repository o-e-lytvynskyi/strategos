package dev.strategos.core.sim;

/** {@code Rng} stream ids, one per purpose, so draws for one purpose never shift another's. */
public final class Streams {
    public static final int SPAWN = 1;
    public static final int SHOT = 2;
    /** A computer player's opening, drawn once at its first think (AI-04); M6's streams start at 10. */
    public static final int OPENING = 10;
    /** A computer player's personality, drawn once at its first think before its opening (AI-14). */
    public static final int PERSONALITY = 11;

    private Streams() {}
}
