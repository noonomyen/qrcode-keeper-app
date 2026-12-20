package com.noonomyen.qrcodekeeper.ui;

import android.content.Context;
import android.content.SharedPreferences;

public final class BoxBorderStyle {

    public static final int COLOR_WHITE = 0xFFFFFFFF;

    private static final String PREFS = "settings";
    private static final String KEY_BORDER_COLOR = "box_border_color";

    private BoxBorderStyle() {
    }

    public static int getColor(Context context) {
        return prefs(context).getInt(KEY_BORDER_COLOR, COLOR_WHITE);
    }

    public static void setColor(Context context, int color) {
        prefs(context).edit().putInt(KEY_BORDER_COLOR, color).apply();
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
}
