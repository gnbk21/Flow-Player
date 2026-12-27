package com.brouken.player;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import androidx.coordinatorlayout.widget.CoordinatorLayout;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.analytics.PlaybackStats;
import androidx.media3.exoplayer.analytics.PlaybackStatsListener;
import com.brouken.player.mpv.MpvPlayer;
import java.util.Locale;

/** Opt-in, device-only. Red bars are buffering samples, separate from the
 * event counters, which exclude startup, paused time and deliberate seeks. */
final class FlowBufferGraph extends View implements Player.Listener, Runnable {
    private final Player source;
    private final CoordinatorLayout parent;
    private final Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final int[] seconds = new int[60];
    private final boolean[] waiting = new boolean[60];
    private final PlaybackStatsListener stats = new PlaybackStatsListener(false, null);
    private int index;
    private final PlaybackClock clock = new PlaybackClock();
    private String label = "";

    FlowBufferGraph(CoordinatorLayout parent, Player source) {
        super(parent.getContext());
        this.parent = parent;
        this.source = source;
        CoordinatorLayout.LayoutParams lp = new CoordinatorLayout.LayoutParams(dp(306), dp(61));
        lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        lp.topMargin = dp(36);
        setBackgroundColor(0xc0101320);
        ink.setTextSize(dp(12));
        parent.addView(this, lp);
        if (source instanceof ExoPlayer) ((ExoPlayer) source).addAnalyticsListener(stats);
        source.addListener(this);
        post(this);
    }

    private int dp(int n) {
        return Math.round(n * getResources().getDisplayMetrics().density);
    }

    void close() {
        removeCallbacks(this);
        source.removeListener(this);
        if (source instanceof ExoPlayer) ((ExoPlayer) source).removeAnalyticsListener(stats);
        parent.removeView(this);
    }

    @Override public void onPositionDiscontinuity(Player.PositionInfo old, Player.PositionInfo next, int reason) {
        if (reason == Player.DISCONTINUITY_REASON_SEEK) {
            clock.observe(SystemClock.elapsedRealtime(), source.getPlayWhenReady(),
                    false, false, true);
        }
    }

    @Override public void onPlaybackStateChanged(int state) { observe(); }
    @Override public void onIsPlayingChanged(boolean playing) { observe(); }
    @Override public void onPlayWhenReadyChanged(boolean ready, int reason) { observe(); }

    private void observe() {
        clock.observe(SystemClock.elapsedRealtime(), source.getPlayWhenReady(),
                source.isPlaying(), source.getPlaybackState() == Player.STATE_BUFFERING, false);
    }

    @Override public void run() {
        observe();
        long buffer = Math.max(0, source.getTotalBufferedDuration());
        seconds[index] = (int) Math.min(30, buffer / 1000);
        waiting[index] = clock.waiting();
        index = (index + 1) % seconds.length;
        PlaybackStats s = source instanceof ExoPlayer ? stats.getPlaybackStats() : null;
        boolean mpv = source instanceof MpvPlayer;
        long drops = mpv ? ((MpvPlayer) source).flowDroppedFrames() : s == null ? -1 : s.totalDroppedFrames;
        label = String.format(Locale.US, "%tT  %s  %.1fs  ▶ %.1fs  ⏳ %d / %.1fs  ↷ %d / %s  ↓ %s",
                System.currentTimeMillis(), mpv ? "mpv" : "Media3", buffer / 1000.0,
                clock.startup / 1000.0, clock.count, clock.stalled / 1000.0, clock.seeks,
                clock.lastSeek < 0 ? "–" : clock.lastSeek + "ms", drops < 0 ? "–" : String.valueOf(drops));
        setContentDescription(label);
        invalidate();
        postDelayed(this, 1000);
    }

    @Override protected void onDraw(Canvas canvas) {
        ink.setColor(0xffffffff);
        ink.setTextScaleX(1);
        ink.setTextScaleX(Math.min(1, (getWidth() - dp(14)) / Math.max(1f, ink.measureText(label))));
        canvas.drawText(label, dp(7), dp(17), ink);
        float step = (getWidth() - dp(12)) / 60f;
        for (int i = 0; i < 60; i++) {
            int at = (index + i) % 60;
            ink.setColor(waiting[at] ? 0xffff826d : 0xff80e2ce);
            float left = dp(6) + step * i;
            canvas.drawRect(left, dp(55 - (waiting[at] ? 30 : Math.max(1, seconds[at]))),
                    left + step * .8f, dp(55), ink);
        }
    }
}
