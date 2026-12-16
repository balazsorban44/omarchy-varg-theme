package dev.varg.wallpaper;

import android.app.WallpaperColors;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.BatteryManager;
import android.os.SystemClock;
import android.service.wallpaper.WallpaperService;
import android.util.Log;
import android.view.SurfaceHolder;

import java.io.InputStream;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.IsoFields;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Lock screen: the Varg "field log" lock design from the desktop (lock-designs/Varg.qml):
 * dithered still, weekday runes with today's in ember, a Doto dot-matrix clock and stats.
 * Redrawn only on time ticks, battery changes and when it becomes visible.
 */
public class LockWallpaper extends WallpaperService {
    static final String TAG = "VargLock";

    static final int BG = 0xff0d0b09, DEEPEST = 0xff050403, LINE = 0xff2f2722,
            MUTED = 0xff827c77, FG = 0xffd7d3d0, EMBER = 0xffff5a36,
            // Matches the system date row under the clock.
            BRIGHT = 0xffffffff;
    static final String[] RUNES = {"ᛗ", "ᛏ", "ᚹ", "ᚦ", "ᚠ", "ᛚ", "ᛊ"};

    @Override
    public Engine onCreateEngine() {
        return new FieldLogEngine();
    }

    class FieldLogEngine extends Engine {
        private Bitmap still, edge;
        private final Paint edgePaint = new Paint(Paint.FILTER_BITMAP_FLAG);
        private FieldLog fieldLog;
        private final Paint img = new Paint();
        private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint shade = new Paint();
        private boolean visible, registered;
        private final android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());

        private final BroadcastReceiver ticks = new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent i) {
                draw();
            }
        };

        @Override
        public void onCreate(SurfaceHolder holder) {
            super.onCreate(holder);
            setOffsetNotificationsEnabled(false);
            img.setFilterBitmap(false);
            try (InputStream in = getAssets().open("lockstill.png")) {
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inScaled = false;
                still = BitmapFactory.decodeStream(in, null, o);
            } catch (Exception e) {
                Log.e(TAG, "no still", e);
            }
            try (InputStream in = getAssets().open("edge.png")) {
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inScaled = false;
                edge = BitmapFactory.decodeStream(in, null, o);
            } catch (Exception e) {
                Log.e(TAG, "no edge", e);
            }
            fieldLog = new FieldLog(LockWallpaper.this);
        }

        @Override
        public void onVisibilityChanged(boolean v) {
            visible = v;
            if (v) {
                if (!registered) {
                    IntentFilter f = new IntentFilter();
                    f.addAction(Intent.ACTION_TIME_TICK);
                    f.addAction(Intent.ACTION_TIME_CHANGED);
                    f.addAction(Intent.ACTION_TIMEZONE_CHANGED);
                    f.addAction(Intent.ACTION_DATE_CHANGED);
                    f.addAction(Intent.ACTION_BATTERY_CHANGED);
                    registerReceiver(ticks, f, Context.RECEIVER_NOT_EXPORTED);
                    registered = true;
                }
                draw();
                if (Weather.stale(LockWallpaper.this)) {
                    new Thread(() -> {
                        if (Weather.refresh(LockWallpaper.this)) main.post(this::draw);
                    }, "varg-weather").start();
                }
            } else if (registered) {
                unregisterReceiver(ticks);
                registered = false;
            }
        }

        @Override
        public void onSurfaceChanged(SurfaceHolder holder, int format, int w, int h) {
            super.onSurfaceChanged(holder, format, w, h);
            draw();
        }

        @Override
        public void onSurfaceRedrawNeeded(SurfaceHolder holder) {
            draw();
        }

        @Override
        public void onDestroy() {
            if (registered) unregisterReceiver(ticks);
            registered = false;
            super.onDestroy();
        }

        @Override
        public WallpaperColors onComputeColors() {
            return new WallpaperColors(Color.valueOf(EMBER), Color.valueOf(BG),
                    Color.valueOf(LINE), WallpaperColors.HINT_SUPPORTS_DARK_THEME);
        }

        private void draw() {
            SurfaceHolder holder = getSurfaceHolder();
            Canvas c = null;
            try {
                c = holder.lockHardwareCanvas();
                if (c != null) paint(c);
            } catch (Exception e) {
                Log.e(TAG, "draw failed", e);
            } finally {
                if (c != null) holder.unlockCanvasAndPost(c);
            }
        }

        private void paint(Canvas c) {
            int w = c.getWidth(), h = c.getHeight();
            float s = w / 1080f;
            c.drawColor(DEEPEST);

            if (still != null) {
                // Center-crop, nearest neighbour, so the dither stays square.
                float scale = Math.max((float) w / still.getWidth(), (float) h / still.getHeight());
                int dw = Math.round(still.getWidth() * scale), dh = Math.round(still.getHeight() * scale);
                int left = (w - dw) / 2, top = (h - dh) / 2;
                c.drawBitmap(still, null, new Rect(left, top, left + dw, top + dh), img);
            }
            fieldLog.draw(c, w, h);
            // Ember edge line round the right side, above the bottom fall-off (assets/edge.png).
            if (edge != null) c.drawBitmap(edge, null, new Rect(0, 0, w, h), edgePaint);
        }

    }
}
