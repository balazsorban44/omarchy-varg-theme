package dev.varg.wallpaper;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.Bundle;
import android.widget.RemoteViews;

import java.util.List;

/**
 * Varg departure board: Doto line numbers and minutes, Space Mono destinations, one block
 * per stop. Drawn into a bitmap so it can use the theme's fonts. Ticks every minute with
 * a non-wakeup alarm (so it costs nothing while the screen is off) and refetches from
 * Entur when the data is older than 90 s.
 */
public class DeparturesWidget extends AppWidgetProvider {
    static final String TICK = "dev.varg.wallpaper.DEPARTURES_TICK";
    static final long FETCH_EVERY_MS = 90_000;

    @Override
    public void onUpdate(Context c, AppWidgetManager m, int[] ids) {
        refreshAsync(c, true);
    }

    @Override
    public void onAppWidgetOptionsChanged(Context c, AppWidgetManager m, int id, Bundle o) {
        render(c);
    }

    @Override
    public void onReceive(Context c, Intent i) {
        super.onReceive(c, i);
        if (TICK.equals(i.getAction())) refreshAsync(c, false);
    }

    @Override
    public void onDisabled(Context c) {
        c.getSystemService(AlarmManager.class).cancel(tickIntent(c));
    }

    private void refreshAsync(Context c, boolean force) {
        PendingResult pr = goAsync();
        refresh(c, force, pr::finish);
    }

    private static volatile long lastTickMs;

    /**
     * Called from the wallpaper on every TIME_TICK: the wallpaper runs in this process and
     * gets the tick on time, while the widget's own alarm is throttled by app standby.
     */
    static void tick(Context c) {
        long now = System.currentTimeMillis();
        if (now - lastTickMs < 30_000) return;
        lastTickMs = now;
        if (AppWidgetManager.getInstance(c).getAppWidgetIds(new ComponentName(c, DeparturesWidget.class)).length == 0) return;
        refresh(c, false, null);
    }

    static void refresh(Context c, boolean force, Runnable done) {
        new Thread(() -> {
            try {
                render(c); // minutes from the cache first
                if (force || System.currentTimeMillis() - Departures.fetchedAt(c) > FETCH_EVERY_MS) {
                    if (Departures.refresh(c)) render(c);
                }
                if (Oura.configured(c) && (force || System.currentTimeMillis() - Prefs.get(c).getLong("oura_at", 0) > 30 * 60_000)) {
                    if (Oura.refresh(c)) render(c);
                }
            } finally {
                schedule(c);
                if (done != null) done.run();
            }
        }, "varg-departures").start();
    }

    static PendingIntent tickIntent(Context c) {
        Intent i = new Intent(c, DeparturesWidget.class).setAction(TICK);
        return PendingIntent.getBroadcast(c, 1, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    /** Next tick at the top of the coming minute; RTC (not _WAKEUP) waits for the screen. */
    static void schedule(Context c) {
        long now = System.currentTimeMillis();
        long next = (now / 60_000 + 1) * 60_000 + 500;
        c.getSystemService(AlarmManager.class).setWindow(AlarmManager.RTC, next, 5_000, tickIntent(c));
    }

    /** One swirl frame into the cover view only (partial update: cheap, no relayout). */
    static void pushCover(Context c, Bitmap frame) {
        AppWidgetManager m = AppWidgetManager.getInstance(c);
        int[] ids = m.getAppWidgetIds(new ComponentName(c, DeparturesWidget.class));
        String pkg = c.getPackageName();
        RemoteViews v = new RemoteViews(pkg, c.getResources().getIdentifier("board_widget", "layout", pkg));
        v.setImageViewBitmap(c.getResources().getIdentifier("cover_img", "id", pkg), frame);
        m.partiallyUpdateAppWidget(ids, v);
    }

    static synchronized void render(Context c) {
        // A cover swirl is streaming: a full render now would cut it; the swirl renders after.
        if (NowPlaying.waving() || PlayerSwipe.busy()) return;
        AppWidgetManager m = AppWidgetManager.getInstance(c);
        int[] ids = m.getAppWidgetIds(new ComponentName(c, DeparturesWidget.class));
        if (ids.length == 0) return;
        float dens = c.getResources().getDisplayMetrics().density;
        List<Departures.Stop> stops = Departures.parse(Departures.cached(c), System.currentTimeMillis());
        String pkg = c.getPackageName();
        int layout = c.getResources().getIdentifier("board_widget", "layout", pkg);
        int img = c.getResources().getIdentifier("img", "id", pkg);
        int hitBody = c.getResources().getIdentifier("hit_body", "id", pkg);
        int hitDeps = c.getResources().getIdentifier("hit_deps", "id", pkg);
        int hitMusic = c.getResources().getIdentifier("hit_music", "id", pkg);
        int hitOpen = c.getResources().getIdentifier("hit_open", "id", pkg);
        int hitPrev = c.getResources().getIdentifier("hit_prev", "id", pkg);
        int hitPlay = c.getResources().getIdentifier("hit_play", "id", pkg);
        int hitNext = c.getResources().getIdentifier("hit_next", "id", pkg);
        for (int id : ids) {
            Bundle o = m.getAppWidgetOptions(id);
            int wdp = Math.max(200, o.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, 300));
            int hdp = Math.max(120, o.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 260));
            float[] split = new float[2]; // bottom of the player row, bottom of the body log
            int w = Math.round(wdp * dens), h = Math.round(hdp * dens);
            Bitmap player = null;
            if (NowPlaying.visible()) { // same size as the board, so both scale alike
                player = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                split[0] = drawPlayer(c, new Canvas(player), w, dens);
            }
            Bitmap bmp = draw(c, stops, w, h, dens, split);
            RemoteViews v = new RemoteViews(c.getPackageName(), layout);
            v.setImageViewBitmap(img, bmp);
            // Split where the body log ends: top opens Oura, the rest Ruter.
            v.setViewLayoutHeight(hitMusic, split[0] / dens, android.util.TypedValue.COMPLEX_UNIT_DIP);
            v.setViewLayoutHeight(hitBody, (split[1] - split[0]) / dens, android.util.TypedValue.COMPLEX_UNIT_DIP);
            int coverImg = c.getResources().getIdentifier("cover_img", "id", pkg);
            v.setImageViewBitmap(c.getResources().getIdentifier("player_img", "id", pkg), player);
            v.setImageViewBitmap(coverImg, player != null ? NowPlaying.cover : null);
            PlayerSwipe.reset(c, v);
            if (NowPlaying.pkg != null) {
                launch(c, v, hitOpen, NowPlaying.pkg, 4);
            }
            media(c, v, hitPrev, "prev", 5);
            media(c, v, hitPlay, "toggle", 6);
            media(c, v, hitNext, "next", 7);
            launch(c, v, hitBody, "com.ouraring.oura", 3);
            launch(c, v, hitDeps, "no.ruter.reise", 2);
            m.updateAppWidget(id, v);
        }
    }

    static final float BTN = 40; // dp per transport tap slot, right-anchored

    static void media(Context c, RemoteViews v, int id, String cmd, int req) {
        Intent i = new Intent(c, MediaButtons.class).setAction(MediaButtons.ACTION).putExtra("cmd", cmd);
        v.setOnClickPendingIntent(id, PendingIntent.getBroadcast(c, req, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
    }

    static void renderAsync(Context c) {
        new Thread(() -> render(c), "varg-board").start();
    }

    static void launch(Context c, RemoteViews v, int id, String pkg, int req) {
        Intent open = c.getPackageManager().getLaunchIntentForPackage(pkg);
        if (open != null) v.setOnClickPendingIntent(id, PendingIntent.getActivity(c, req, open, PendingIntent.FLAG_IMMUTABLE));
    }

    static Bitmap draw(Context c, List<Departures.Stop> stops, int w, int h, float d, float[] split) {
        Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(bmp);
        Typeface dot = new Typeface.Builder(c.getAssets(), "doto.ttf").setFontVariationSettings("'wght' 900").build();
        Typeface mono = Typeface.createFromAsset(c.getAssets(), "spacemono.ttf");

        Paint label = new Paint(Paint.ANTI_ALIAS_FLAG);
        label.setTypeface(mono);
        label.setTextSize(10 * d);
        label.setLetterSpacing(0.18f);
        label.setColor(0xffb8b2ad);
        Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
        line.setTypeface(dot);
        line.setTextSize(15 * d);
        line.setColor(LockWallpaper.EMBER);
        Paint dest = new Paint(Paint.ANTI_ALIAS_FLAG);
        dest.setTypeface(dot);
        dest.setTextSize(11 * d);
        dest.setLetterSpacing(0.04f);
        dest.setColor(LockWallpaper.FG);
        Paint mins = new Paint(line);
        mins.setColor(LockWallpaper.BRIGHT);
        mins.setTextAlign(Paint.Align.RIGHT);

        for (Paint p : new Paint[]{label, line, dest, mins}) p.setShadowLayer(4 * d, 0, 0, 0xe6050403);
        // Line numbers centre on Niagara's icon column; the rest stays left.
        float ic = BodyWidget.COL_ICON * d, x0 = 2 * d, xd = ic + 20 * d, x1 = w - 2 * d;
        line.setTextAlign(Paint.Align.CENTER);
        long now = System.currentTimeMillis();
        float mTop = split[0];
        float top = BodyWidget.drawStats(c, cv, x0, mTop, w, d) + 7 * d;
        split[1] = top - 3 * d;
        float sh = BodyWidget.ICON * d; // same frame and scale as the heart
        BodyWidget.icon(c, cv, "skis.png", new android.graphics.RectF(ic - sh / 2, top, ic + sh / 2, top + sh));
        top += sh;
        if (stops.isEmpty()) {
            cv.drawText("NO SIGNAL", x0, top + 14 * d, label);
            return bmp;
        }

        // A stop name line, then rows. To fit the height the lines first move closer, then
        // the rows per stop go down.
        float minCol = Math.max(mins.measureText("88"), mins.measureText("NÅ")) + 12 * d;
        float minW = 2 * minCol;
        int perStop = 2;
        float room = h - 2 * d - top;
        while (perStop > 1 && stops.size() * (1 + perStop) * 14 * d > room) perStop--;
        float rowH = Math.max(14 * d, Math.min(17 * d, room / (stops.size() * (1 + perStop))));

        float y = top;
        for (Departures.Stop s : stops) {
            y += rowH;
            cv.drawText(ellipsize(s.name, label, x1 - x0), x0, y - d, label);
            int n = 0;
            for (Departures.Row r : s.rows) {
                if (n++ >= perStop) break;
                y += rowH;
                cv.drawText(r.line, ic, y, line);
                String dst = ellipsize(r.dest.toUpperCase(), dest, x1 - minW - xd - 6 * d);
                cv.drawText(dst, xd, y, dest); // same baseline as the Doto line number
                // Two right-aligned columns, so 1- and 2-digit minutes line up.
                for (int k = 0; k < r.times.size() && k < 2; k++) {
                    long mn = Math.max(0, (r.times.get(k) - now) / 60_000);
                    cv.drawText(mn == 0 ? "NÅ" : String.valueOf(mn), k == 0 ? x1 - minCol : x1, y, mins);
                }
            }
        }
        return bmp;
    }

    /** Player row (stylized cover, title, artist, rune transport under the text). Returns its bottom. */
    static float drawPlayer(Context c, Canvas cv, int w, float d) {
        Typeface dot = new Typeface.Builder(c.getAssets(), "doto.ttf").setFontVariationSettings("'wght' 900").build();
        // Must match board_widget.xml: cover 90dp at (6, 3) (Niagara's player: ~88dp on
        // screen after the host's slight downscale), text column from 109dp. The inset
        // keeps the sharp corner clear of the launcher's rounded clip on the widget.
        float cs = 90 * d, top = 3 * d, x0 = 6 * d, x1 = w - 2 * d;
        // The cover itself is the cover_img view; only an empty frame is drawn without art.
        RectF cr = new RectF(x0, top, x0 + cs, top + cs);
        if (NowPlaying.cover == null) {
            Paint f = new Paint(Paint.ANTI_ALIAS_FLAG);
            f.setStyle(Paint.Style.STROKE);
            f.setStrokeWidth(Math.max(1, d));
            f.setColor(LockWallpaper.LINE);
            cv.drawRect(cr, f);
        }
        float tx = 109 * d, tw = x1 - tx;
        Paint artist = new Paint(Paint.ANTI_ALIAS_FLAG);
        artist.setTypeface(dot);
        artist.setTextSize(11 * d);
        artist.setColor(0xffb8b2ad);
        artist.setShadowLayer(4 * d, 0, 0, 0xe6050403);
        Paint title = new Paint(artist);
        title.setTextSize(15 * d);
        title.setColor(LockWallpaper.BRIGHT);
        String t = NowPlaying.title == null ? "" : NowPlaying.title.toUpperCase();
        String a = NowPlaying.artist == null ? "" : NowPlaying.artist.toUpperCase();
        cv.drawText(ellipsize(t, title, tw), tx, top + 24 * d, title);
        cv.drawText(ellipsize(a, artist, tw), tx, top + 44 * d, artist);
        // Controls under the text: prev at its left edge, play in the middle, next flush right.
        float gs = 14 * d, sw = 2.2f * d, cy = top + 74 * d;
        // Each glyph centred in its 56dp tap slot (board_widget.xml, right-aligned), so next
        // sits ~28dp in from the edge, clear of Niagara's edge scroller.
        float cNext = w - 28 * d, cPlay = cNext - 56 * d, cPrev = cPlay - 56 * d;
        NowPlaying.glyph(cv, "prev", cPrev, cy, gs, LockWallpaper.FG, sw);
        NowPlaying.glyph(cv, NowPlaying.playing ? "pause" : "play", cPlay, cy, gs * 1.15f, LockWallpaper.FG, sw);
        NowPlaying.glyph(cv, "next", cNext, cy, gs, LockWallpaper.FG, sw);
        return top + cs + 6 * d;
    }

    static String ellipsize(String s, Paint p, float max) {
        if (p.measureText(s) <= max) return s;
        while (s.length() > 1 && p.measureText(s + "…") > max) s = s.substring(0, s.length() - 1);
        return s.trim() + "…";
    }
}
