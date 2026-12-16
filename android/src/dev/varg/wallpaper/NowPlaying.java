package dev.varg.wallpaper;

import android.content.ComponentName;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;

import java.util.List;

/** Now-playing state for Spotify / YouTube Music, and the Varg-styled cover. */
final class NowPlaying {
    static final String[] PLAYERS = {"com.spotify.music", "com.google.android.apps.youtube.music"};

    static volatile String title, artist, pkg;
    static volatile boolean playing, present;
    static volatile Bitmap cover; // stylized
    private static String coverKey;
    static volatile long waveUntil; // song-change transition plays until then
    static final int SWAP_FRAMES = 8, SWAP_STEP_MS = 55;
    static final long WAVE_MS = (SWAP_FRAMES + 2) * SWAP_STEP_MS;
    static volatile long lastPlayingMs;
    static final long HIDE_AFTER_MS = 5 * 60_000; // paused this long: hide like Niagara
    private static final android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());

    static boolean waving() {
        return android.os.SystemClock.uptimeMillis() < waveUntil;
    }

    static boolean supported(String p) {
        for (String s : PLAYERS) if (s.equals(p)) return true;
        return false;
    }

    static boolean isPlaying(MediaController c) {
        PlaybackState s = c.getPlaybackState();
        return s != null && (s.getState() == PlaybackState.STATE_PLAYING || s.getState() == PlaybackState.STATE_BUFFERING);
    }

    /** A playing supported session, else the first supported one. */
    static MediaController choose(List<MediaController> list) {
        MediaController first = null;
        if (list == null) return null;
        for (MediaController c : list) {
            if (!supported(c.getPackageName())) continue;
            if (isPlaying(c)) return c;
            if (first == null) first = c;
        }
        return first;
    }

    /** The controller for the shown player, for the buttons (works without the listener object). */
    static MediaController controller(Context c) {
        try {
            MediaSessionManager msm = c.getSystemService(MediaSessionManager.class);
            List<MediaController> list = msm.getActiveSessions(new ComponentName(c, MediaListener.class));
            if (pkg != null) for (MediaController m : list) if (pkg.equals(m.getPackageName())) return m;
            return choose(list);
        } catch (SecurityException e) {
            return null; // notification access not granted
        }
    }

    /** Shown while playing, and for a while after a pause; hidden with no session. */
    static boolean visible() {
        return present && (playing || android.os.SystemClock.uptimeMillis() - lastPlayingMs < HIDE_AFTER_MS);
    }

    static void update(Context c, MediaController mc) {
        if (mc == null) {
            present = false;
        } else {
            MediaMetadata m = mc.getMetadata();
            present = m != null;
            pkg = mc.getPackageName();
            boolean was = playing;
            playing = isPlaying(mc);
            if (playing || was) lastPlayingMs = android.os.SystemClock.uptimeMillis();
            if (!playing) { // re-check once the hide delay has passed
                Context app = c.getApplicationContext();
                main.removeCallbacksAndMessages(HIDE_TOKEN);
                main.postAtTime(() -> DeparturesWidget.renderAsync(app), HIDE_TOKEN,
                        android.os.SystemClock.uptimeMillis() + HIDE_AFTER_MS + 1000);
            }
            if (m != null) {
                title = m.getString(MediaMetadata.METADATA_KEY_TITLE);
                artist = m.getString(MediaMetadata.METADATA_KEY_ARTIST);
                if (artist == null) artist = m.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST);
                Bitmap art = m.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
                if (art == null) art = m.getBitmap(MediaMetadata.METADATA_KEY_ART);
                if (art == null) art = m.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON);
                // Artwork often lands after the title, and Spotify sends a placeholder first:
                // commit a new cover only once it has held still for a moment.
                String key = pkg + "|" + title + "|" + artist + "|" + (art == null ? 0 : art.getGenerationId() + "x" + art.getWidth());
                if (art != null && !key.equals(pendingKey) && !key.equals(coverKey)) {
                    pendingKey = key;
                    final Bitmap pendingArt = art;
                    final Context app = c.getApplicationContext();
                    main.removeCallbacksAndMessages(COMMIT_TOKEN);
                    main.postAtTime(() -> commit(app, key, pendingArt), COMMIT_TOKEN,
                            android.os.SystemClock.uptimeMillis() + (coverKey == null ? 0 : SETTLE_MS));
                }
            }
        }
        DeparturesWidget.renderAsync(c);
    }

    /** Black square with the picture's edges traced in ember (Sobel on a softened copy). */
    static Bitmap contours(Bitmap src, int n) {
        Bitmap s = Bitmap.createScaledBitmap(src.copy(Bitmap.Config.ARGB_8888, false), n, n, true);
        int[] px = new int[n * n];
        s.getPixels(px, 0, n, 0, 0, n, n);
        float[] l = new float[n * n];
        for (int i = 0; i < px.length; i++) {
            int p = px[i];
            l[i] = (0.299f * ((p >> 16) & 255) + 0.587f * ((p >> 8) & 255) + 0.114f * (p & 255)) / 255f;
        }
        float[] b = new float[n * n]; // 3x3 box blur against dither/JPEG noise
        for (int y = 0; y < n; y++)
            for (int x = 0; x < n; x++) {
                float sum = 0;
                int k = 0;
                for (int dy = -1; dy <= 1; dy++)
                    for (int dx = -1; dx <= 1; dx++) {
                        int xx = x + dx, yy = y + dy;
                        if (xx < 0 || yy < 0 || xx >= n || yy >= n) continue;
                        sum += l[yy * n + xx];
                        k++;
                    }
                b[y * n + x] = sum / k;
            }
        float[] g = new float[n * n];
        float[] sorted = new float[(n - 2) * (n - 2)];
        int si = 0;
        for (int y = 1; y < n - 1; y++)
            for (int x = 1; x < n - 1; x++) {
                int i = y * n + x;
                float gx = b[i - n + 1] + 2 * b[i + 1] + b[i + n + 1] - b[i - n - 1] - 2 * b[i - 1] - b[i + n - 1];
                float gy = b[i + n - 1] + 2 * b[i + n] + b[i + n + 1] - b[i - n - 1] - 2 * b[i - n] - b[i - n + 1];
                g[i] = (float) Math.sqrt(gx * gx + gy * gy);
                sorted[si++] = g[i];
            }
        java.util.Arrays.sort(sorted);
        float lo = Math.max(0.08f, sorted[(int) (sorted.length * 0.80f)]); // strongest ~20% of edges
        float hi = Math.max(lo * 1.6f, sorted[(int) (sorted.length * 0.95f)]);
        int ember = LockWallpaper.EMBER & 0xffffff;
        for (int i = 0; i < px.length; i++) {
            float t = Math.min(1f, Math.max(0f, (g[i] - lo) / (hi - lo)));
            int a = Math.round(t * 255);
            int r = (0x05 * (255 - a) + ((ember >> 16) & 255) * a) / 255;
            int gg = (0x04 * (255 - a) + ((ember >> 8) & 255) * a) / 255;
            int bb = (0x03 * (255 - a) + (ember & 255) * a) / 255;
            px[i] = 0xff000000 | (r << 16) | (gg << 8) | bb;
        }
        Bitmap out = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888);
        out.setPixels(px, 0, n, 0, 0, n, n);
        if (false) { // the frame is drawn by the widget instead (it smeared grey into the swirl)
            Canvas cv = new Canvas(out);
            Paint f = new Paint();
            f.setStyle(Paint.Style.STROKE);
            f.setStrokeWidth(3);
            f.setColor(LockWallpaper.LINE);
            cv.drawRect(1.5f, 1.5f, n - 1.5f, n - 1.5f, f);
        }
        return out;
    }

    /** Rune-style transport glyphs: angular strokes, square caps. */
    static void glyph(Canvas cv, String which, float cx, float cy, float s, int color, float stroke) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(stroke);
        p.setStrokeCap(Paint.Cap.SQUARE);
        p.setStrokeJoin(Paint.Join.MITER);
        p.setColor(color);
        p.setShadowLayer(stroke * 2, 0, 0, 0xe6050403);
        Path path = new Path();
        float h = s / 2;
        switch (which) {
            case "play":
                path.moveTo(cx - h * 0.6f, cy - h);
                path.lineTo(cx + h * 0.8f, cy);
                path.lineTo(cx - h * 0.6f, cy + h);
                path.close();
                break;
            case "pause":
                path.moveTo(cx - h * 0.45f, cy - h);
                path.lineTo(cx - h * 0.45f, cy + h);
                path.moveTo(cx + h * 0.45f, cy - h);
                path.lineTo(cx + h * 0.45f, cy + h);
                break;
            case "next":
                path.moveTo(cx - h * 0.7f, cy - h);
                path.lineTo(cx + h * 0.3f, cy);
                path.lineTo(cx - h * 0.7f, cy + h);
                path.moveTo(cx + h * 0.7f, cy - h);
                path.lineTo(cx + h * 0.7f, cy + h);
                break;
            case "prev":
                path.moveTo(cx + h * 0.7f, cy - h);
                path.lineTo(cx - h * 0.3f, cy);
                path.lineTo(cx + h * 0.7f, cy + h);
                path.moveTo(cx - h * 0.7f, cy - h);
                path.lineTo(cx - h * 0.7f, cy + h);
                break;
        }
        cv.drawPath(path, p);
    }

    private static final Object HIDE_TOKEN = new Object(), COMMIT_TOKEN = new Object();
    private static String pendingKey;
    static final long SETTLE_MS = 500;

    /**
     * The settled artwork becomes the cover. With an old cover on screen, the swirl frames
     * are streamed into the cover view one by one, ending on the new cover; full renders
     * wait (waving) so nothing interrupts it.
     */
    private static void commit(Context app, String key, Bitmap art) {
        new Thread(() -> {
            Bitmap old = cover, next = stylize(art, 236);
            if (old != null && coverKey != null) {
                waveUntil = android.os.SystemClock.uptimeMillis() + 60_000; // until done below
                Bitmap[] frames = swirl(old, next, SWAP_FRAMES, 200);
                for (Bitmap f : frames) {
                    long t0 = android.os.SystemClock.uptimeMillis();
                    DeparturesWidget.pushCover(app, f);
                    long left = SWAP_STEP_MS - (android.os.SystemClock.uptimeMillis() - t0);
                    if (left > 0) android.os.SystemClock.sleep(left);
                }
            }
            cover = next;
            coverKey = key;
            waveUntil = 0;
            DeparturesWidget.renderAsync(app);
        }, "varg-cover").start();
    }

    /** Cover with more of the picture kept: an ember duotone of the photo, edges traced brighter. */
    static Bitmap stylize(Bitmap src, int n) {
        Bitmap edges = contours(src, n);
        Bitmap s = Bitmap.createScaledBitmap(src.copy(Bitmap.Config.ARGB_8888, false), n, n, true);
        int[] px = new int[n * n], ep = new int[n * n];
        s.getPixels(px, 0, n, 0, 0, n, n);
        edges.getPixels(ep, 0, n, 0, 0, n, n);
        for (int i = 0; i < px.length; i++) {
            int p = px[i];
            float l = (0.299f * ((p >> 16) & 255) + 0.587f * ((p >> 8) & 255) + 0.114f * (p & 255)) / 255f;
            // The photo itself, a little darker and half desaturated toward a warm grey,
            // with the traced edges added in ember at half strength.
            float k = 0.82f;
            float wr = l * 255 * 1.08f, wg = l * 255 * 0.96f, wb = l * 255 * 0.86f; // warm grey
            float r = (((p >> 16) & 255) * 0.5f + wr * 0.5f) * k;
            float g = (((p >> 8) & 255) * 0.5f + wg * 0.5f) * k;
            float b = ((p & 255) * 0.5f + wb * 0.5f) * k;
            int e = ep[i];
            float ea = (((e >> 16) & 255) - 5) / 250f * 0.5f; // edge strength 0..0.5
            r = r * (1 - ea) + 255 * ea;
            g = g * (1 - ea) + 90 * ea;
            b = b * (1 - ea) + 54 * ea;
            px[i] = 0xff000000 | (clamp8(r) << 16) | (clamp8(g) << 8) | clamp8(b);
        }
        Bitmap out = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888);
        out.setPixels(px, 0, n, 0, 0, n, n);
        return out;
    }

    /**
     * Niagara's song change, recreated: the old cover smears into liquid swirls that settle
     * into the new one. A smooth swirl field displaces both, and a noisy front sweeps across.
     */
    static Bitmap[] swirl(Bitmap from, Bitmap to, int frames, int n) {
        Bitmap a = Bitmap.createScaledBitmap(from != null ? from : to, n, n, true);
        Bitmap b = Bitmap.createScaledBitmap(to, n, n, true);
        int[] pa = new int[n * n], pb = new int[n * n];
        a.getPixels(pa, 0, n, 0, 0, n, n);
        b.getPixels(pb, 0, n, 0, 0, n, n);
        float[] dx = new float[n * n], dy = new float[n * n], front = new float[n * n];
        java.util.Random rnd = new java.util.Random(pa.length + pa[n * n / 2]);
        float p1 = rnd.nextFloat() * 6, p2 = rnd.nextFloat() * 6, p3 = rnd.nextFloat() * 6;
        for (int y = 0; y < n; y++)
            for (int x = 0; x < n; x++) {
                float u = x / (float) n, v = y / (float) n;
                // a few rotating sine layers make a cheap curl-like flow
                float fx = (float) (Math.sin(6.3 * v + p1) + 0.6 * Math.sin(11 * (u + v) + p2) + 0.35 * Math.sin(17 * v - 9 * u + p3));
                float fy = (float) (Math.cos(6.3 * u + p2) + 0.6 * Math.cos(11 * (u - v) + p3) + 0.35 * Math.cos(17 * u + 7 * v + p1));
                dx[y * n + x] = fx;
                dy[y * n + x] = fy;
                front[y * n + x] = 0.65f * u + 0.35f * (0.5f + 0.25f * (fx + fy)); // left to right, ragged
            }
        Bitmap[] out = new Bitmap[frames];
        int[] o = new int[n * n];
        for (int f = 0; f < frames; f++) {
            float t = (f + 1) / (float) frames;
            float amp = (float) Math.sin(Math.PI * t) * n * 0.07f; // gentle, strongest mid-way
            for (int y = 0; y < n; y++)
                for (int x = 0; x < n; x++) {
                    int i = y * n + x;
                    float m = Math.max(0, Math.min(1, (t * 1.6f - front[i]) * 2.2f)); // 0 old .. 1 new, soft front
                    m = m * m * (3 - 2 * m);
                    int ax = clampi(Math.round(x + dx[i] * amp), n), ay = clampi(Math.round(y + dy[i] * amp), n);
                    int bx = clampi(Math.round(x - dx[i] * amp * (1 - t)), n), by = clampi(Math.round(y - dy[i] * amp * (1 - t)), n);
                    o[i] = mix(pa[ay * n + ax], pb[by * n + bx], m);
                }
            Bitmap fr = Bitmap.createBitmap(n, n, Bitmap.Config.RGB_565);
            fr.setPixels(o, 0, n, 0, 0, n, n);
            out[f] = fr;
        }
        return out;
    }

    private static int clamp8(float v) {
        return v < 0 ? 0 : v > 255 ? 255 : (int) v;
    }

    private static int clampi(int v, int n) {
        return v < 0 ? 0 : v >= n ? n - 1 : v;
    }

    private static int mix(int p, int q, float m) {
        int r = (int) (((p >> 16) & 255) * (1 - m) + ((q >> 16) & 255) * m);
        int g = (int) (((p >> 8) & 255) * (1 - m) + ((q >> 8) & 255) * m);
        int b = (int) ((p & 255) * (1 - m) + (q & 255) * m);
        return 0xff000000 | (r << 16) | (g << 8) | b;
    }

    private NowPlaying() {}
}
