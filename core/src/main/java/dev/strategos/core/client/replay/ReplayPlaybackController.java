package dev.strategos.core.client.replay;

import dev.strategos.core.client.model.ClientMatchModel;
import dev.strategos.core.protocol.ReplaySource;
import org.jspecify.annotations.Nullable;

/** Read-only playback transport, advanced on the client tick cadence. */
public final class ReplayPlaybackController {
    private final ReplaySource source;
    private boolean paused = true;
    private int speed = 1;
    private boolean projectionReset = true;
    private @Nullable ClientMatchModel projectedModel;
    private int projectedMatch;
    private long projectedTick = -1;

    public ReplayPlaybackController(ReplaySource source) {
        this.source = source;
    }

    public ReplayBarModel bar() {
        return new ReplayBarModel(
                source.startTick(), source.tick(), source.endTick(), source.segmentCount(), paused, speed);
    }

    public void advanceTicks(int clientTicks) {
        if (clientTicks < 0) throw new IllegalArgumentException("negative client ticks: " + clientTicks);
        if (paused) return;
        long count = Math.min((long) clientTicks * speed, source.endTick() - source.tick());
        for (long i = 0; i < count; i++) {
            source.step();
        }
        if (source.tick() == source.endTick()) paused = true;
    }

    public void togglePause() {
        if (!paused || source.tick() < source.endTick()) paused = !paused;
    }

    public void setSpeed(int speed) {
        if (speed != 1 && speed != 2 && speed != 4) {
            throw new IllegalArgumentException("invalid replay speed: " + speed);
        }
        this.speed = speed;
    }

    public void seekToTick(long tick) {
        if (tick == source.tick()) return;
        source.seekToTick(tick);
        projectionReset = true;
        if (tick == source.endTick()) paused = true;
    }

    public void seekFraction(float fraction) {
        seekToTick(bar().tickAt(fraction));
    }

    public void stepSegment(int delta) {
        int index = (int) Math.max(0, Math.min(source.segmentCount() - 1L, (long) source.segmentIndex() + delta));
        if (index != source.segmentIndex()) {
            seekToTick(source.segmentStart(index));
        }
    }

    public void projectTo(ClientMatchModel model, int matchId) {
        boolean reset = projectionReset || model != projectedModel || matchId != projectedMatch;
        if (!reset && projectedTick == source.tick()) return;
        ReplaySource.Frame frame = source.frame(matchId, reset);
        if (reset) model.clear();
        model.accept(frame.clock(), matchId);
        model.accept(frame.units(), matchId);
        model.accept(frame.buildings(), matchId);
        model.accept(frame.deposits(), matchId);
        frame.factions().forEach(faction -> model.accept(faction, matchId));
        var vision = frame.vision();
        if (vision != null) model.acceptVision(vision, matchId);
        frame.territory().forEach(part -> model.acceptTerritory(part, matchId));
        projectedModel = model;
        projectedMatch = matchId;
        projectedTick = source.tick();
        projectionReset = false;
    }
}
