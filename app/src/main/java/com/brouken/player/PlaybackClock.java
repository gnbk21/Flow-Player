package com.brouken.player;

/** Measure requested-play time only. Startup and seeks are not rebuffers. */
final class PlaybackClock {
    int seeks, count;
    long startup, lastSeek = -1, stalled;
    private long previous = -1;
    private boolean started, seeking, waiting, requested;

    void observe(long now, boolean play, boolean playing, boolean empty, boolean seek) {
        if (previous >= 0 && requested) {
            long elapsed = Math.max(0, now - previous);
            if (seeking) lastSeek += elapsed;
            else if (!started) startup += elapsed;
            else if (waiting) stalled += elapsed;
        }
        previous = now;
        requested = play;
        if (seek) {
            seeking = true;
            lastSeek = 0;
            seeks++;
        } else if (playing) {
            started = true;
            seeking = false;
        }
        boolean next = started && !seeking && play && empty;
        if (next && !waiting) count++;
        waiting = next;
    }

    boolean waiting() { return waiting; }
}
