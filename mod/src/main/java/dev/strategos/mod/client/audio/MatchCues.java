package dev.strategos.mod.client.audio;

import dev.strategos.core.client.audio.Sounds.MatchCue;
import dev.strategos.core.client.hud.AlertSoundPlan;
import dev.strategos.core.protocol.MatchNews;
import dev.strategos.mod.client.StrategosClient;
import org.jspecify.annotations.Nullable;

/** One-shot cues for the joined player's match. A terminal snapshot alone does not replay an old result. */
public final class MatchCues {
    private boolean started;
    private boolean resolved;

    public void tick(int faction, boolean running, boolean defeated, @Nullable MatchNews end) {
        if (!started && running && end == null) {
            started = true;
            play(MatchCue.MATCH_START);
        }
        if (!started || resolved) {
            return;
        }
        if (end != null) {
            resolved = true;
            if (!end.winners().isEmpty()) {
                play(end.winners().contains(faction) ? MatchCue.VICTORY : MatchCue.DEFEAT);
            }
        } else if (defeated) {
            resolved = true;
            play(MatchCue.DEFEAT);
        }
    }

    public void reset() {
        started = false;
        resolved = false;
    }

    private static void play(MatchCue cue) {
        AlertSounds.play(StrategosClient.sounds(), cue.sound(), AlertSoundPlan.Category.NEUTRAL, 1.0F, 1.0F);
    }
}
