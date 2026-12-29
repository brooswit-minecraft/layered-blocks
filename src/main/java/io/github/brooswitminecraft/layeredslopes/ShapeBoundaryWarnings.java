package io.github.brooswitminecraft.layeredslopes;

/** Server-thread diagnostic window; never changes the underlying tick counters or geometry. */
final class ShapeBoundaryWarnings {
    static final int WINDOW_TICKS = 200;
    record Summary(long excluded, int affectedTicks, long maxPerTick, int ticks, boolean saturated) {}

    private int ticks, affected;
    private long excluded, max;
    private boolean saturated;

    Summary tick(long count) {
        ticks++;
        if (count > 0) {
            affected++;
            max = Math.max(max, count);
            if (Long.MAX_VALUE - excluded < count) {
                excluded = Long.MAX_VALUE;
                saturated = true;
            } else {
                excluded += count;
            }
        }
        return ticks == WINDOW_TICKS ? flush() : null;
    }

    /** Also called when a server stops, so the final partial window is not lost. */
    Summary flush() {
        Summary summary = affected == 0 ? null : new Summary(excluded, affected, max, ticks, saturated);
        ticks = affected = 0;
        excluded = max = 0;
        saturated = false;
        return summary;
    }
}
