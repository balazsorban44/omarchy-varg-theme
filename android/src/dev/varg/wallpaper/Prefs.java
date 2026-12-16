package dev.varg.wallpaper;

import android.content.Context;
import android.content.SharedPreferences;

final class Prefs {
    static final String CLIP = "clip";

    static SharedPreferences get(Context c) {
        return c.getSharedPreferences("varg", Context.MODE_PRIVATE);
    }

    /** "ridge" or "larches": an mp4 in assets. */
    static String clip(Context c) {
        return get(c).getString(CLIP, "ridge");
    }

    private Prefs() {}
}
