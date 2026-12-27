package com.brouken.player;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Extract just the numeric status. Native errors may include the complete bearer URL. */
public final class FlowHttpStatus {
    private static final Pattern HTTP = Pattern.compile(
            "(?im)^(?:\\[[^\\r\\n]{1,40}\\]\\s*)?(?:HTTP(?:/\\d(?:\\.\\d)?| error| status(?: code)?)?|Response code)\\s*:?\\s*([1-5]\\d\\d)\\b");
    private FlowHttpStatus() {}

    public static int read(String text) {
        if (text == null) return 0;
        Matcher m = HTTP.matcher(text.trim());
        return m.find() ? Integer.parseInt(m.group(1)) : 0;
    }

    public static String reason(String nativeText) {
        int code = read(nativeText);
        return code == 0 ? "mpv could not open the file" : "HTTP error " + code;
    }
}
