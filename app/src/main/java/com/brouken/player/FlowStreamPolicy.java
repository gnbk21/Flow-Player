package com.brouken.player;

import java.net.URI;
import java.util.regex.Pattern;

/** Transport hint only. The server still checks every grant and range. */
public final class FlowStreamPolicy {
    // Flow can wait 60 s for an urgent piece. Leave time for the response
    // and the demuxer's own range retry before destroying the decoder.
    public static final int READ_MS = 65_000;
    public static final long NO_PROGRESS_MS = READ_MS + 15_000L;
    private static final Pattern VIDEO = Pattern.compile(
            "/flow/play/[A-Za-z0-9_-]{16,1800}\\.[A-Za-z0-9_-]{16,128}"
            + "(?:/media\\.(?:mp4|mkv|mov|webm|m4v|avi|ts|m2ts|mpg|mpeg))?");

    private FlowStreamPolicy() {}

    // A torrent can repeatedly stall at exactly the same missing piece.
    // A known, substantial remaining runtime rules out a natural ending.
    static boolean interrupted(String address, long position, long duration) {
        return duration > 0 && position >= 0
                && position < duration - Math.min(10_000L, duration / 4)
                && isDirect(address);
    }

    // A decoder may report zero temporarily while rebuilding its index.
    // Re-reading the same range must not count as progress indefinitely.
    static boolean confirmedEnd(long position, long duration) {
        return duration > 0 && position >= 0 && position <= duration + 2000
                && position >= duration - Math.min(2000L, duration / 20);
    }

    // Only a known direct source may continue locally. A handoff, an expired
    // grant or a near-end demuxer error must stay on the normal recovery path.
    static String recoveryJournal(String key,String address,long position,long duration,int status) {
        if (key==null || !key.matches("flow:(?:[a-f0-9]{40}|[a-f0-9]{64}):[1-9][0-9]{0,8}")
                || stopHttpRecovery(status) || position<=0 || position>Integer.MAX_VALUE
                || !interrupted(address,position,duration)) return null;
        return key.substring(5).replace(':','-')+".job";
    }

    static boolean stopHttpRecovery(int status) {
        return status >= 400 && status < 500 && status != 408 && status != 429;
    }

    static final class Progress {
        private final long timeout;
        private long last, buffered, position;

        Progress(long timeout, long now, long buffered, long position) {
            this.timeout = timeout;
            this.last = now;
            this.buffered = Math.max(0, buffered);
            this.position = Math.max(0, position);
        }

        boolean waiting(long now, long end, long current) {
            if (Math.max(0, end) - buffered >= 250 || Math.max(0, current) - position >= 250) {
                last = now;
                buffered = Math.max(buffered, end);
                position = Math.max(position, current);
            }
            return now - last < timeout;
        }
    }

    public static boolean isDirect(String address) {
        if (address == null || !address.contains("/flow/play/")) return false;
        try {
            URI uri = URI.create(address);
            return ("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))
                    && uri.getHost() != null && uri.getRawUserInfo() == null
                    && VIDEO.matcher(uri.getRawPath()).matches();
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }
}
