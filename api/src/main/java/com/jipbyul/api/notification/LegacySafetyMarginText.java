package com.jipbyul.api.notification;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Phase 0 동안 저장된 알림 원문은 보존하면서 공개·발송 projection에서 legacy 마진 suffix를 가린다. */
public final class LegacySafetyMarginText {

    private static final Pattern MARKER = Pattern.compile("안전\\s*마진");

    private LegacySafetyMarginText() {}

    public static String redact(String value) {
        if (value == null || value.isBlank()) {
            return value;
        }
        int marker = markerIndex(value);
        if (marker < 0) {
            return value;
        }
        int cut = marker;
        while (cut > 0 && Character.isWhitespace(value.charAt(cut - 1))) {
            cut--;
        }
        if (cut > 0 && isSeparator(value.charAt(cut - 1))) {
            cut--;
            while (cut > 0 && Character.isWhitespace(value.charAt(cut - 1))) {
                cut--;
            }
        }
        return value.substring(0, cut).stripTrailing();
    }

    public static String redactOrDefault(String value, String fallback) {
        String redacted = redact(value);
        return redacted == null || redacted.isBlank() ? fallback : redacted;
    }

    private static int markerIndex(String value) {
        Matcher matcher = MARKER.matcher(value);
        return matcher.find() ? matcher.start() : -1;
    }

    private static boolean isSeparator(char value) {
        return value == '·' || value == '—' || value == '-';
    }
}
