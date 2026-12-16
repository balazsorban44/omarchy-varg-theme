package dev.varg.wallpaper;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;

/** Body log row for the board widget: Oura readiness, sleep, HRV and resting HR. */
final class BodyWidget {
    static final float ICON = 16; // dp: section icon height
    // Niagara's icon centres, measured on the Pixel (dp from the widget's left edge).
    static final float COL_ICON = 17.7f;

    /** Heart in the gutter, then READY / SLEEP / HRV / RHR. Returns the bottom y. */
    static float drawStats(Context c, Canvas cv, float x0, float top, float w, float d) {
        Typeface dot = new Typeface.Builder(c.getAssets(), "doto.ttf").setFontVariationSettings("'wght' 900").build();
        Typeface mono = Typeface.createFromAsset(c.getAssets(), "spacemono.ttf");
        Paint label = new Paint(Paint.ANTI_ALIAS_FLAG);
        label.setTypeface(mono);
        label.setTextSize(8 * d);
        label.setLetterSpacing(0.18f);
        label.setColor(0xffb8b2ad);
        Paint value = new Paint(Paint.ANTI_ALIAS_FLAG);
        value.setTypeface(dot);
        value.setTextSize(17 * d);
        Paint unit = new Paint(label);
        unit.setLetterSpacing(0.05f);
        for (Paint p : new Paint[]{label, value, unit}) p.setShadowLayer(4 * d, 0, 0, 0xe6050403);

        // Icon on its own line above the section, left-aligned with the text.
        float hs = ICON * d;
        float ic = COL_ICON * d; // centred on Niagara's icon column
        icon(c, cv, "heart.png", new RectF(ic - hs / 2, top, ic + hs / 2, top + hs));
        float ly = top + hs + 11 * d, vy = ly + 18 * d, bottom = vy + 3 * d;
        float cx = x0;
        if (!Oura.configured(c)) {
            cv.drawText("NOT LINKED", cx, ly, label);
            return ly + 3 * d;
        }
        SharedPreferences p = Prefs.get(c);
        int ready = p.getInt("oura_ready", -1), sleep = p.getInt("oura_sleep", -1);
        int hrv = p.getInt("oura_hrv", -1), rhr = p.getInt("oura_rhr", -1), dur = p.getInt("oura_dur", -1);
        String[][] cols = {
                {"READY", num(ready), ""},
                {"SLEEP", num(sleep), dur > 0 ? String.format(java.util.Locale.ROOT, "%d:%02d", dur / 3600, dur / 60 % 60) : ""},
                {"HRV", num(hrv), "ms"},
                {"RHR", num(rhr), ""},
        };
        // Justify: equal gaps between columns, last one ending at the right edge.
        float[] cw = new float[cols.length];
        float total = 0;
        for (int i = 0; i < cols.length; i++) {
            float vw = value.measureText(cols[i][1]) + (cols[i][2].isEmpty() ? 0 : 3 * d + unit.measureText(cols[i][2]));
            cw[i] = Math.max(label.measureText(cols[i][0]), vw);
            total += cw[i];
        }
        float gap = Math.max(8 * d, (w - 2 * d - cx - total) / (cols.length - 1));
        float x = cx;
        for (int i = 0; i < cols.length; i++) {
            cv.drawText(cols[i][0], x, ly, label);
            value.setColor(i == 0 && ready >= 0 ? LockWallpaper.EMBER : LockWallpaper.BRIGHT);
            if (i == 0) { // readiness centres on the icon column, like the line numbers
                value.setTextAlign(Paint.Align.CENTER);
                cv.drawText(cols[i][1], ic, vy, value);
                value.setTextAlign(Paint.Align.LEFT);
            } else {
                cv.drawText(cols[i][1], x, vy, value);
            }
            if (!cols[i][2].isEmpty())
                cv.drawText(cols[i][2], x + value.measureText(cols[i][1]) + 3 * d, vy, unit);
            x += cw[i] + gap;
        }
        return bottom;
    }

    /** Draws an icon from assets into the given rect. */
    static void icon(Context c, Canvas cv, String asset, RectF r) {
        try (java.io.InputStream in = c.getAssets().open(asset)) {
            android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
            o.inScaled = false;
            Bitmap b = android.graphics.BitmapFactory.decodeStream(in, null, o);
            Paint p = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
            p.setShadowLayer(4, 0, 0, 0xe6050403);
            cv.drawBitmap(b, null, r, p);
        } catch (java.io.IOException ignored) {
        }
    }

    private BodyWidget() {}

    private static String num(int v) {
        return v < 0 ? "··" : String.valueOf(v);
    }
}
