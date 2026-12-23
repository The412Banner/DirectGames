package com.winlator.star.widget;

import android.os.SystemClock;

/**
 * Gives FusionHUD the frame times our screen engine measured at the display. It stands in the
 * library's package because only that package may make its result objects.
 */
public class DisplayTimes extends FpsCounter {
    private final long began = SystemClock.elapsedRealtime();
    private long frames, changed, sum;
    private int readings;
    private volatile float fps;
    private volatile FrametimeLows lows = FrametimeLows.EMPTY;

    /** The newest numbers; slow ones in milliseconds. */
    public synchronized void set(float fps, long frames, float slow1, float slow01, float slow001) {
        long now = SystemClock.elapsedRealtime();
        if (frames != this.frames) { this.frames = frames; changed = now; }
        this.fps = now - changed > 1500 ? 0f : fps;
        if (this.fps > 0) { sum += Math.round(fps); readings++; }
        lows = frames < 2 ? FrametimeLows.EMPTY : new FrametimeLows(rate(slow1), rate(slow01), rate(slow001), 0f, slow001, (int) Math.min(frames, 10_000));
    }

    private static float rate(float ms) { return ms > 0 ? 1000f / ms : 0f; }

    @Override public float getCurrentFPS() { return fps; }
    @Override public synchronized float getAvgFPS() { return readings == 0 ? 0f : (float) sum / readings; }
    @Override public FrametimeLows getFrametimeLows() { return lows; }
    @Override public synchronized float getSessionLengthSec() { return (SystemClock.elapsedRealtime() - began) / 1000f; }
}
