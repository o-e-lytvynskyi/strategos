package dev.strategos.core.client.replay;

/** The replay timeline's presentation and fraction-to-tick mapping. */
public record ReplayBarModel(
        long startTick, long currentTick, long endTick, int totalSegments, boolean paused, int speed) {
    public ReplayBarModel {
        if (startTick < 0 || currentTick < startTick || currentTick > endTick || totalSegments < 1) {
            throw new IllegalArgumentException("invalid replay timeline");
        }
    }

    public float fraction() {
        return endTick == startTick ? 0 : (float) ((double) (currentTick - startTick) / (endTick - startTick));
    }

    public long tickAt(float fraction) {
        if (!Float.isFinite(fraction)) {
            throw new IllegalArgumentException("invalid scrub fraction: " + fraction);
        }
        double clamped = Math.max(0, Math.min(1, fraction));
        long duration = endTick - startTick;
        return startTick + Math.min(duration, Math.round(duration * clamped));
    }
}
