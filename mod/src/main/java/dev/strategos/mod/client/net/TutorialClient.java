package dev.strategos.mod.client.net;

import dev.strategos.mod.client.StrategosClient;
import dev.strategos.mod.server.net.payload.TutorialStartPayload;

/** Client-side binding from the tutorial launch response to the active commander's HUD. */
public final class TutorialClient {
    private TutorialClient() {}

    public static void begin(TutorialStartPayload payload) {
        var match = StrategosClient.match();
        if (match != null
                && match.matchId() == payload.match().value()
                && match.slot().value() == 0) {
            StrategosClient.hud().beginTutorial(payload.match(), true);
        }
    }
}
