package dev.strategos.mod.server.match;

/** A valid intent arrived after the lobby or its configuration changed. */
public final class LobbyUnavailableException extends IllegalStateException {
    public LobbyUnavailableException(String message) {
        super(message);
    }
}
