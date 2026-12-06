package dev.strategos.core.sim;

import dev.strategos.core.shared.CoreApi;

/**
 * How a computer player plays (AI-14): the personality and the opening it drew, "" for each it has none of (a script
 * without them, or a player that has not thought yet). The mod names them in the server log's line for each seat.
 */
@CoreApi
public record ComputerStyle(String personality, String opening) {
    /** A faction no computer plays. */
    public static final ComputerStyle NONE = new ComputerStyle("", "");
}
