package dev.varg.wallpaper;

import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.BatteryManager;
import android.os.SystemClock;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.IsoFields;
import java.util.ArrayList;
import java.util.List;

import static dev.varg.wallpaper.LockWallpaper.BRIGHT;
import static dev.varg.wallpaper.LockWallpaper.EMBER;
import static dev.varg.wallpaper.LockWallpaper.LINE;
import static dev.varg.wallpaper.LockWallpaper.MUTED;
import static dev.varg.wallpaper.LockWallpaper.RUNES;

/**
 * The Varg "field log" lock overlay (port of lock-designs/Varg.qml): bottom fall-off,
 * weekday runes, Doto clock, battery/weather/week/uptime. Draws on a transparent canvas,
 * so it can sit on the still (LockWallpaper) or on the video (HomeWallpaper).
 */
final class FieldLog {
    /** Inactive weekday runes: a step lighter than LINE so they read on the black forest. */
    static final int RUNE_IDLE = 0xff473d39;

    private final Context ctx;
    private final Typeface dot, mono, runic;
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shade = new Paint();

    FieldLog(Context ctx) {
        this.ctx = ctx;
        dot = new Typeface.Builder(ctx.getAssets(), "doto.ttf").setFontVariationSettings("'wght' 900").build();
        mono = Typeface.createFromAsset(ctx.getAssets(), "spacemono.ttf");
        runic = Typeface.createFromAsset(ctx.getAssets(), "runic.ttf");
    }

    void draw(Canvas c, int w, int h) {
        float s = w / 1080f;
        shade.setShader(new LinearGradient(0, h * 0.4f, 0, h, 0x00050403, 0xbf050403, Shader.TileMode.CLAMP));
        c.drawRect(0, h * 0.4f, w, h, shade);

            LocalDate today = LocalDate.now();
            LocalTime now = LocalTime.now();

            // Weekday runes, bottom right over the dark forest (clear of the wallet shortcut); today's in ember.
            text.setTypeface(runic);
            text.setTextSize(84 * s);
            text.setLetterSpacing(0);
            text.setTextAlign(Paint.Align.CENTER);
            int todayIdx = today.getDayOfWeek().getValue() - 1;
            float cx = w - 110 * s, y = 2120 * s - 6 * 104 * s;
            for (int i = 0; i < RUNES.length; i++) {
                text.setColor(i == todayIdx ? EMBER : RUNE_IDLE);
                c.drawText(RUNES[i], cx, y, text);
                y += 104 * s;
            }

            // Dot-matrix clock, top left, in the slot of the (transparent) system clock.
            // The system date row stays at ~y 567, so clock + stats end above it.
            float margin = 72 * s;
            text.setTextAlign(Paint.Align.LEFT);
            text.setTypeface(dot);
            text.setTextSize(250 * s);
            text.setLetterSpacing(0.035f);
            text.setColor(BRIGHT);
            c.drawText(now.format(DateTimeFormatter.ofPattern("HH:mm")), margin - 10 * s, 340 * s, text);

            // Field stats under it: {label, value, rune or null}.
            List<String[]> cols = new ArrayList<>();
            Intent bat = ctx.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (bat != null) {
                int lvl = bat.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
                int scl = bat.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
                int st = bat.getIntExtra(BatteryManager.EXTRA_STATUS, 0);
                boolean charging = st == BatteryManager.BATTERY_STATUS_CHARGING;
                if (lvl >= 0) cols.add(new String[]{charging ? "CHARGING" : "BATTERY", Math.round(lvl * 100f / scl) + "%", null});
            }
            Weather.Now wx = Weather.cached(ctx);
            if (wx != null) cols.add(new String[]{"WEATHER", wx.temp + " " + wx.word, wx.rune});
            cols.add(new String[]{"WEEK", String.valueOf(today.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR)), null});
            cols.add(new String[]{"UPTIME", uptime(), null});

            Paint label = new Paint(text);
            label.setTypeface(mono);
            label.setTextSize(27 * s);
            label.setLetterSpacing(0.18f);
            label.setColor(MUTED);
            Paint value = new Paint(label);
            value.setTextSize(44 * s);
            value.setLetterSpacing(0.04f);
            value.setColor(BRIGHT);
            Paint rune = new Paint(text);
            rune.setTypeface(runic);
            rune.setTextSize(48 * s);
            rune.setColor(EMBER);
            float runeGap = 12 * s;

            // Drop columns from the end until the row fits.
            float gap = 52 * s, avail = w - 2 * margin;
            float[] widths = new float[cols.size()];
            for (int i = 0; i < cols.size(); i++) {
                String[] col = cols.get(i);
                float v = value.measureText(col[1]) + (col[2] != null ? rune.measureText(col[2]) + runeGap : 0);
                widths[i] = Math.max(label.measureText(col[0]), v);
            }
            int shown = cols.size();
            while (shown > 1) {
                float total = 0;
                for (int i = 0; i < shown; i++) total += widths[i] + (i > 0 ? gap : 0);
                if (total <= avail) break;
                shown--;
            }
            float x = margin;
            for (int i = 0; i < shown; i++) {
                String[] col = cols.get(i);
                c.drawText(col[0], x, 405 * s, label);
                float vx = x;
                if (col[2] != null) {
                    c.drawText(col[2], vx, 470 * s, rune);
                    vx += rune.measureText(col[2]) + runeGap;
                }
                c.drawText(col[1], vx, 468 * s, value);
                x += widths[i] + gap;
            }
    }

    private String uptime() {
        long sec = SystemClock.elapsedRealtime() / 1000;
        long d = sec / 86400, hr = (sec % 86400) / 3600, m = (sec % 3600) / 60;
        return d > 0 ? d + "D " + hr + "H" : hr + "H " + m + "M";
    }
}
