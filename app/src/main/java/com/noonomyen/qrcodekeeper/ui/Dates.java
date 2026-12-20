package com.noonomyen.qrcodekeeper.ui;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

public final class Dates {

    private static final DateTimeFormatter FORMATTER =
            DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm", Locale.US);

    private Dates() {
    }

    public static String format(long millis) {
        return FORMATTER.format(
                Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()));
    }
}
