package dev.varg.wallpaper;

import android.app.KeyguardManager;
import android.app.WallpaperColors;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.res.AssetFileDescriptor;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.PorterDuff;
import android.graphics.SurfaceTexture;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.media.MediaPlayer;
import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLSurface;
import android.opengl.GLES11Ext;
import android.opengl.GLES20;
import android.opengl.GLUtils;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.SystemClock;
import android.service.wallpaper.WallpaperService;
import android.util.Log;
import android.view.Surface;
import android.view.SurfaceHolder;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Lock and home in one: the dithered forest loop drawn with GLES, with the field-log
 * overlay on top while the keyguard is up. Set for both screens, the same engine and
 * the same video carry on through unlock; only the overlay fades out.
 */
public class HomeWallpaper extends WallpaperService {
    static final String TAG = "VargHome";
    static final long FADE_MS = 280;

    @Override
    public Engine onCreateEngine() {
        return new VideoEngine();
    }

    class VideoEngine extends Engine implements SharedPreferences.OnSharedPreferenceChangeListener {
        private final Handler main = new Handler(Looper.getMainLooper());
        private HandlerThread glThread;
        private Handler gl;
        private boolean visible, registered;

        // Lock overlay state (main thread writes, GL thread reads).
        private volatile boolean locked;
        private volatile boolean overlayDirty = true;
        private float overlayAlpha;
        private long lastFrameMs;

        // GL thread state.
        private EGLDisplay dpy = EGL14.EGL_NO_DISPLAY;
        private EGLContext ctx = EGL14.EGL_NO_CONTEXT;
        private EGLSurface surf = EGL14.EGL_NO_SURFACE;
        private int videoProg, overlayProg, videoTex, overlayTex, posterTex, edgeTex, edgeProg, fireProg, fireTex, fireFbo;
        private int videoW, videoH, posterW, posterH;
        private final FloatBuffer uvVideo = floats(0, 0, 1, 0, 0, 1, 1, 1);
        private final FloatBuffer uvPoster = floats(0, 1, 1, 1, 0, 0, 1, 0);

        // Tilt parallax: gravity against a slowly re-centring baseline, in whole screen
        // pixels so the dither stays crisp. Sensor events arrive on the GL thread.
        static final float PARALLAX_PX_PER_G = 115f, MAX_X = 24f, MAX_Y = 18f, RECENTER_S = 2.5f;
        // Scripted tilt for screen recordings (Demo receiver): a slow figure-eight.
        static volatile long demoStart, demoUntil;
        // The ember edge line gathers where the screen is highest. upX and upY are the sines of
        // the tilt (right edge up, top edge up): an even frame up to LEVEL (2 degrees), all on
        // the high side from FULL (15 degrees).
        static final float LEVEL = 0.035f, FULL = 0.26f;
        private float upX, upY;
        // A phone in the hand always has its top edge up, so that counts for less than the
        // other ways: the line reaches down to a third of the height at 45 degrees, and
        // to about a sixth when upright.
        static final float UPRIGHT = 0.249f;

        private static float lift(float gy) {
            if (gy <= 0) return gy;
            float rest = 1f - (float) (Math.asin(Math.min(1f, gy)) / (Math.PI / 2));
            return UPRIGHT * (1f - rest * rest * rest);
        }

        private SensorManager sensors;
        private boolean sensing;
        private float baseX = Float.NaN, baseY, offX, offY;
        private long lastSensorNs;
        private final SensorEventListener tilt = new SensorEventListener() {
            @Override
            public void onSensorChanged(SensorEvent e) {
                float gx = e.values[0] / SensorManager.GRAVITY_EARTH, gy = e.values[1] / SensorManager.GRAVITY_EARTH;
                float dt = lastSensorNs == 0 ? 0 : (e.timestamp - lastSensorNs) / 1e9f;
                lastSensorNs = e.timestamp;
                if (Float.isNaN(baseX)) { baseX = gx; baseY = gy; upX = gx; upY = lift(gy); }
                upX += (gx - upX) * 0.1f;
                upY += (lift(gy) - upY) * 0.1f;
                float k = 1f - (float) Math.exp(-dt / RECENTER_S);
                baseX += (gx - baseX) * k;
                baseY += (gy - baseY) * k;
                float tx = clamp(-(gx - baseX) * PARALLAX_PX_PER_G, MAX_X);
                float ty = clamp((gy - baseY) * PARALLAX_PX_PER_G, MAX_Y);
                offX += (tx - offX) * 0.15f;
                offY += (ty - offY) * 0.15f;
                if (SystemClock.uptimeMillis() - lastFrameMs > 100) render(); // no video to draw with
            }

            @Override
            public void onAccuracyChanged(Sensor sensor, int accuracy) {
            }
        };
        // The clip's first frame, shown until the decoder delivers one (no black on rebind).
        private boolean videoReady, posterLoaded;
        private SurfaceTexture videoSt;
        private Surface videoSurface;
        private MediaPlayer player;
        private boolean prepared;
        private final float[] stMatrix = new float[16];
        private int width, height;
        private Bitmap overlay;
        private boolean edgeLoaded;
        private FieldLog fieldLog;
        private boolean overlayUploaded;

        private final BroadcastReceiver events = new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent i) {
                String a = i.getAction();
                if (Intent.ACTION_SCREEN_OFF.equals(a)) {
                    setLocked(true, true); // the keyguard comes back with the screen off
                } else if (Intent.ACTION_SCREEN_ON.equals(a)) {
                    setLocked(isKeyguardLocked(), true);
                } else if (Intent.ACTION_USER_PRESENT.equals(a)) {
                    setLocked(false, false);
                } else {
                    if (Intent.ACTION_TIME_TICK.equals(a)) DeparturesWidget.tick(getApplicationContext());
                    overlayDirty = true; // time tick, battery, ...
                    requestRender();
                }
            }
        };

        @Override
        public void onCreate(SurfaceHolder holder) {
            super.onCreate(holder);
            setOffsetNotificationsEnabled(false);
            setTouchEventsEnabled(true);
            sensors = getSystemService(SensorManager.class);
            fieldLog = new FieldLog(HomeWallpaper.this);
            locked = isKeyguardLocked();
            overlayAlpha = locked ? 1f : 0f;
            Prefs.get(HomeWallpaper.this).registerOnSharedPreferenceChangeListener(this);
            IntentFilter f = new IntentFilter();
            f.addAction(Intent.ACTION_SCREEN_OFF);
            f.addAction(Intent.ACTION_SCREEN_ON);
            f.addAction(Intent.ACTION_USER_PRESENT);
            f.addAction(Intent.ACTION_TIME_TICK);
            f.addAction(Intent.ACTION_TIME_CHANGED);
            f.addAction(Intent.ACTION_TIMEZONE_CHANGED);
            f.addAction(Intent.ACTION_DATE_CHANGED);
            f.addAction(Intent.ACTION_BATTERY_CHANGED);
            registerReceiver(events, f, Context.RECEIVER_NOT_EXPORTED);
            registered = true;
            glThread = new HandlerThread("varg-gl");
            glThread.start();
            gl = new Handler(glThread.getLooper());
        }

        @Override
        public void onTouchEvent(android.view.MotionEvent e) {
            if (locked) return;
            PlayerSwipe.onTouch(getApplicationContext(), e);
            switch (e.getActionMasked()) {
                case android.view.MotionEvent.ACTION_DOWN:
                    light(e.getRawX(), e.getRawY());
                    break;
                case android.view.MotionEvent.ACTION_MOVE:
                    if (releasedAt == 0) follow(e.getRawX(), e.getRawY());
                    break;
                default: // up, cancel or a second finger
                    letGo();
            }
        }

        // ---- the desktop rune cursor's fire, under the finger; it grows while held ----

        static final float COOLED = 1.2f; // seconds after release
        static final long MIN_BURN_MS = 350; // a quick tap burns this long too
        static final int FIRE_CELL = 4, FIRE_UNIT = 3; // px; a design pixel of the shader is FIRE_UNIT
        static final int POINTS = 24; // as in fire.frag
        static final float STEP = 0.05f;
        // Written on the main thread, read on the GL thread. Uptime in ms; 0 is not yet.
        private volatile long litAt, releasedAt;
        private volatile float fireSeed;
        // Where the finger went, a ring of its last second or so. Guarded by itself.
        private final long[] wentAt = new long[512];
        private final float[] wentX = new float[512], wentY = new float[512];
        private int went;

        private void light(float x, float y) {
            synchronized (wentAt) {
                went = 0;
            }
            follow(x, y);
            fireSeed = (float) Math.random();
            releasedAt = 0;
            litAt = SystemClock.uptimeMillis();
            requestRender();
        }

        private void follow(float x, float y) {
            synchronized (wentAt) {
                int i = went++ % wentAt.length;
                wentAt[i] = SystemClock.uptimeMillis();
                wentX[i] = x;
                wentY[i] = y;
            }
        }

        /** The finger's place at each of the uptimes in `at`, newest first, as x, y pairs. */
        private float[] whereabouts(long[] at) {
            float[] out = new float[at.length * 2];
            synchronized (wentAt) {
                int n = wentAt.length, i = went - 1, oldest = Math.max(0, went - n);
                for (int p = 0; p < at.length; p++) {
                    while (i > oldest && wentAt[i % n] > at[p]) i--;
                    int a = i % n, b = Math.min(i + 1, went - 1) % n;
                    float t = wentAt[b] > wentAt[a] ? (at[p] - wentAt[a]) / (float) (wentAt[b] - wentAt[a]) : 0f;
                    t = Math.max(0f, Math.min(1f, t));
                    out[2 * p] = wentX[a] + (wentX[b] - wentX[a]) * t;
                    out[2 * p + 1] = wentY[a] + (wentY[b] - wentY[a]) * t;
                }
            }
            return out;
        }

        /** The flames break off the bed, keep rising and cool away. */
        private void letGo() {
            if (litAt != 0 && releasedAt == 0) releasedAt = Math.max(SystemClock.uptimeMillis(), litAt + MIN_BURN_MS);
        }

        /**
         * Seconds on the fire's clock. The desktop's takes 1.5 s to grow, but most touches are
         * over long before that: here it is lit already burning and grown after 250 ms.
         */
        private float fireClock(long ms) {
            return (600 + ms + 3 * Math.min(ms, 250)) / 1000f;
        }

        /** The inverse: ms since it was lit. */
        private long sinceLit(float clock) {
            float ms = clock * 1000f - 600f;
            return Math.round(Math.max(0f, ms < 1000f ? ms / 4f : ms - 750f));
        }

        // The fire is drawn at one texel a dither cell, then laid over the screen.
        private int fireCols, fireRows; // size of the texture
        private int fireLeft, fireTop, fireW, fireH; // where it goes on the screen, in px
        private final long[] fireAt = new long[POINTS];
        private final FloatBuffer uvFire = floats(0, 0, 0, 0, 0, 0, 0, 0);

        /** Draws the fire to its texture. False when nothing burns. */
        private boolean drawFire(long now) {
            long lit = litAt, out = releasedAt;
            if (lit == 0 || fireProg == 0) return false;
            float held = fireClock(now - lit), released = out == 0 || now < out ? -1f : held - fireClock(out - lit);
            if (released > COOLED) {
                if (litAt == lit) litAt = 0; // and not a new touch
                return false;
            }
            for (int i = 0; i < POINTS; i++) fireAt[i] = lit + sinceLit(held - i * STEP);
            float[] trail = whereabouts(fireAt);
            float x = trail[0], y = trail[1], x0 = x, x1 = x, y0 = y, y1 = y;
            for (int i = 0; i < POINTS; i++) {
                x0 = Math.min(x0, trail[2 * i]);
                x1 = Math.max(x1, trail[2 * i]);
                y0 = Math.min(y0, trail[2 * i + 1]);
                y1 = Math.max(y1, trail[2 * i + 1]);
                trail[2 * i] = (trail[2 * i] - x) / FIRE_UNIT;
                trail[2 * i + 1] = (y - trail[2 * i + 1]) / FIRE_UNIT;
            }
            // Room for the flames all along the path: 80 to the sides, 200 up and 60 down.
            int c = FIRE_CELL;
            fireLeft = (int) Math.floor((x0 - 80 * FIRE_UNIT) / c) * c;
            fireTop = (int) Math.floor((y0 - 200 * FIRE_UNIT) / c) * c;
            int cols = (int) Math.ceil((x1 + 80 * FIRE_UNIT - fireLeft) / c), rows = (int) Math.ceil((y1 + 60 * FIRE_UNIT - fireTop) / c);
            fireW = cols * c;
            fireH = rows * c;
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fireFbo);
            if (cols > fireCols || rows > fireRows) {
                // Room for a path across the whole screen, so this happens once.
                fireCols = Math.max(cols, (width + 160 * FIRE_UNIT) / c + 2);
                fireRows = Math.max(rows, (height + 260 * FIRE_UNIT) / c + 2);
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, fireTex);
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_NEAREST);
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_NEAREST);
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);
                GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, fireCols, fireRows, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null);
                GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, fireTex, 0);
            }
            GLES20.glClearColor(0f, 0f, 0f, 0f);
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
            GLES20.glDisable(GLES20.GL_BLEND);
            GLES20.glViewport(0, 0, cols, rows);
            GLES20.glUseProgram(fireProg);
            GLES20.glUniform2f(GLES20.glGetUniformLocation(fireProg, "fireSize"), fireW, fireH);
            GLES20.glUniform2f(GLES20.glGetUniformLocation(fireProg, "corner"), fireLeft, fireTop);
            GLES20.glUniform2f(GLES20.glGetUniformLocation(fireProg, "finger"), x, y);
            GLES20.glUniform1f(GLES20.glGetUniformLocation(fireProg, "unit"), FIRE_UNIT);
            GLES20.glUniform2fv(GLES20.glGetUniformLocation(fireProg, "trail"), POINTS, trail, 0);
            GLES20.glUniform1f(GLES20.glGetUniformLocation(fireProg, "held"), held);
            GLES20.glUniform1f(GLES20.glGetUniformLocation(fireProg, "released"), released);
            GLES20.glUniform1f(GLES20.glGetUniformLocation(fireProg, "cell"), FIRE_CELL);
            GLES20.glUniform1f(GLES20.glGetUniformLocation(fireProg, "seed"), fireSeed);
            quad(fireProg, UV_OVERLAY);
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0);
            float u = cols / (float) fireCols, v = rows / (float) fireRows;
            uvFire.put(2, u).put(5, v).put(6, u).put(7, v);
            return true;
        }

        private void layFire() {
            GLES20.glViewport(fireLeft, height - fireTop - fireH, fireW, fireH);
            GLES20.glEnable(GLES20.GL_BLEND);
            GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA);
            GLES20.glUseProgram(overlayProg);
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, fireTex);
            GLES20.glUniform1f(GLES20.glGetUniformLocation(overlayProg, "uAlpha"), 1f);
            quad(overlayProg, uvFire);
        }

        @Override
        public void onDestroy() {
            setSensing(false);
            Prefs.get(HomeWallpaper.this).unregisterOnSharedPreferenceChangeListener(this);
            if (registered) unregisterReceiver(events);
            registered = false;
            runOnGlAndWait(this::teardownGl);
            glThread.quitSafely();
            super.onDestroy();
        }

        @Override
        public void onSurfaceCreated(SurfaceHolder holder) {
            super.onSurfaceCreated(holder);
            gl.post(() -> setupGl(holder));
        }

        @Override
        public void onSurfaceChanged(SurfaceHolder holder, int format, int w, int h) {
            super.onSurfaceChanged(holder, format, w, h);
            gl.post(() -> {
                width = w;
                height = h;
                overlayDirty = true;
                render();
            });
        }

        @Override
        public void onSurfaceRedrawNeeded(SurfaceHolder holder) {
            runOnGlAndWait(this::render);
        }

        @Override
        public void onSurfaceDestroyed(SurfaceHolder holder) {
            runOnGlAndWait(this::teardownGl);
            super.onSurfaceDestroyed(holder);
        }

        @Override
        public void onVisibilityChanged(boolean v) {
            visible = v;
            if (!v) litAt = 0;
            if (v) {
                setLocked(isKeyguardLocked(), true);
                if (locked && Weather.stale(HomeWallpaper.this)) {
                    new Thread(() -> {
                        if (Weather.refresh(HomeWallpaper.this)) {
                            overlayDirty = true;
                            requestRender();
                        }
                    }, "varg-weather").start();
                }
            }
            setSensing(v);
            gl.post(() -> {
                // start or pause before prepared would kill the player; onPrepared starts it.
                if (player != null && prepared) {
                    if (v) player.start(); else player.pause();
                }
            });
        }

        @Override
        public void onSharedPreferenceChanged(SharedPreferences p, String key) {
            if (Prefs.CLIP.equals(key)) gl.post(() -> { releasePlayer(); startPlayer(); });
        }

        @Override
        public WallpaperColors onComputeColors() {
            return new WallpaperColors(Color.valueOf(0xffff5a36), Color.valueOf(0xff0d0b09),
                    Color.valueOf(0xff2f2722), WallpaperColors.HINT_SUPPORTS_DARK_THEME);
        }

        private void setSensing(boolean on) {
            if (sensors == null || on == sensing || gl == null) return;
            Sensor g = sensors.getDefaultSensor(Sensor.TYPE_GRAVITY);
            if (g == null) return;
            sensing = on;
            if (on) {
                baseX = Float.NaN; // re-centre on however the phone is held now
                lastSensorNs = 0;
                sensors.registerListener(tilt, g, SensorManager.SENSOR_DELAY_GAME, gl);
            } else {
                sensors.unregisterListener(tilt);
            }
        }

        private boolean isKeyguardLocked() {
            KeyguardManager km = getSystemService(KeyguardManager.class);
            return km != null && km.isKeyguardLocked();
        }

        /**
         * USER_PRESENT can be missed or arrive before the keyguard has gone, so while the
         * overlay is up, poll the keyguard and drop the overlay as soon as it is unlocked.
         */
        private final Runnable keyguardWatch = new Runnable() {
            @Override
            public void run() {
                main.removeCallbacks(this);
                if (!visible || !locked) return;
                if (!isKeyguardLocked()) setLocked(false, false);
                else main.postDelayed(this, 200);
            }
        };

        /** instant: jump (screen is off or just turned on) instead of fading. */
        private void setLocked(boolean l, boolean instant) {
            locked = l;
            if (l && visible) main.postDelayed(keyguardWatch, 200);
            overlayDirty = overlayDirty || l;
            gl.post(() -> {
                if (instant) overlayAlpha = l ? 1f : 0f;
                lastFrameMs = SystemClock.uptimeMillis();
                render();
            });
        }

        private void requestRender() {
            gl.post(this::render);
        }

        private void runOnGlAndWait(Runnable r) {
            if (gl == null) return;
            CountDownLatch done = new CountDownLatch(1);
            if (!gl.post(() -> { try { r.run(); } finally { done.countDown(); } })) return;
            try {
                done.await(2, TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {
            }
        }

        // ---- GL thread ----

        private void setupGl(SurfaceHolder holder) {
            if (surf != EGL14.EGL_NO_SURFACE) return;
            dpy = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
            int[] ver = new int[2];
            EGL14.eglInitialize(dpy, ver, 0, ver, 1);
            int[] attrs = {EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8,
                    EGL14.EGL_ALPHA_SIZE, 8, EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                    EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT, EGL14.EGL_NONE};
            EGLConfig[] cfg = new EGLConfig[1];
            int[] n = new int[1];
            EGL14.eglChooseConfig(dpy, attrs, 0, cfg, 0, 1, n, 0);
            ctx = EGL14.eglCreateContext(dpy, cfg[0], EGL14.EGL_NO_CONTEXT,
                    new int[]{EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE}, 0);
            surf = EGL14.eglCreateWindowSurface(dpy, cfg[0], holder.getSurface(), new int[]{EGL14.EGL_NONE}, 0);
            EGL14.eglMakeCurrent(dpy, surf, surf, ctx);

            videoProg = program(VERT, FRAG_VIDEO);
            overlayProg = program(VERT, FRAG_OVERLAY);
            edgeProg = program(VERT, FRAG_EDGE);
            try (java.io.InputStream in = getAssets().open("fire.frag")) {
                fireProg = program(VERT, new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
            } catch (java.io.IOException e) {
                Log.e(TAG, "no fire", e);
            }
            int[] tex = new int[5];
            GLES20.glGenTextures(5, tex, 0);
            videoTex = tex[0];
            overlayTex = tex[1];
            posterTex = tex[2];
            edgeTex = tex[3];
            fireTex = tex[4];
            GLES20.glGenFramebuffers(1, tex, 0);
            fireFbo = tex[0];
            fireCols = fireRows = 0;
            loadEdge();
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, posterTex);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_NEAREST);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_NEAREST);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, videoTex);
            // Nearest: the clip is at screen resolution and the dither must stay crisp.
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_NEAREST);
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_NEAREST);
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, overlayTex);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);
            overlayUploaded = false;
            overlayDirty = true;

            videoSt = new SurfaceTexture(videoTex);
            videoSt.setOnFrameAvailableListener(st -> { videoReady = true; render(); }, gl);
            videoSurface = new Surface(videoSt);
            startPlayer();
        }

        private void teardownGl() {
            releasePlayer();
            if (videoSurface != null) { videoSurface.release(); videoSurface = null; }
            if (videoSt != null) { videoSt.release(); videoSt = null; }
            if (dpy != EGL14.EGL_NO_DISPLAY) {
                EGL14.eglMakeCurrent(dpy, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT);
                if (surf != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(dpy, surf);
                if (ctx != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(dpy, ctx);
                EGL14.eglTerminate(dpy);
            }
            surf = EGL14.EGL_NO_SURFACE;
            ctx = EGL14.EGL_NO_CONTEXT;
            dpy = EGL14.EGL_NO_DISPLAY;
        }

        private void startPlayer() {
            if (videoSurface == null) return;
            String clip = Prefs.clip(HomeWallpaper.this);
            videoReady = false;
            loadPoster(clip);
            try (AssetFileDescriptor fd = getAssets().openFd(clip + ".mp4")) {
                MediaPlayer mp = new MediaPlayer();
                mp.setDataSource(fd.getFileDescriptor(), fd.getStartOffset(), fd.getLength());
                mp.setSurface(videoSurface);
                mp.setLooping(true);
                mp.setOnVideoSizeChangedListener((m, vw, vh) -> { videoW = vw; videoH = vh; });
                mp.setVolume(0f, 0f);
                mp.setOnPreparedListener(m -> {
                    if (m != player) return;
                    prepared = true;
                    if (visible) m.start();
                });
                mp.setOnErrorListener((m, what, extra) -> {
                    Log.w(TAG, "player error " + what + "/" + extra);
                    gl.postDelayed(() -> { // e.g. the decoder was taken by another app
                        if (m != player) return;
                        releasePlayer();
                        startPlayer();
                    }, 2000);
                    return true;
                });
                mp.prepareAsync();
                player = mp;
            } catch (Exception e) {
                Log.e(TAG, "cannot play " + clip, e);
            }
        }

        private void loadEdge() {
            edgeLoaded = false;
            try (java.io.InputStream in = getAssets().open("edge-field.png")) {
                android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
                o.inScaled = false;
                o.inPreferredConfig = Bitmap.Config.ALPHA_8; // a gray PNG: a byte a pixel
                Bitmap b = android.graphics.BitmapFactory.decodeStream(in, null, o);
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, edgeTex);
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);
                GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, b, 0);
                b.recycle();
                edgeLoaded = true;
            } catch (Exception e) {
                Log.e(TAG, "no edge", e);
            }
        }

        private void loadPoster(String clip) {
            posterLoaded = false;
            try (java.io.InputStream in = getAssets().open(clip + "-poster.png")) {
                android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
                o.inScaled = false;
                Bitmap b = android.graphics.BitmapFactory.decodeStream(in, null, o);
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, posterTex);
                GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, b, 0);
                posterW = b.getWidth();
                posterH = b.getHeight();
                b.recycle();
                posterLoaded = true;
            } catch (Exception e) {
                Log.w(TAG, "no poster for " + clip + ": " + e);
            }
            render();
        }

        private void releasePlayer() {
            prepared = false;
            if (player != null) {
                player.release();
                player = null;
            }
        }

        private void render() {
            if (surf == EGL14.EGL_NO_SURFACE || width == 0) return;
            if (videoSt != null) {
                try {
                    videoSt.updateTexImage();
                    videoSt.getTransformMatrix(stMatrix);
                } catch (RuntimeException ignored) {
                }
            }

            // Fade the overlay toward the lock state.
            long nowMs = SystemClock.uptimeMillis();
            float target = locked ? 1f : 0f;
            float step = lastFrameMs == 0 ? 1f : (nowMs - lastFrameMs) / (float) FADE_MS;
            lastFrameMs = nowMs;
            if (overlayAlpha < target) overlayAlpha = Math.min(target, overlayAlpha + step);
            else if (overlayAlpha > target) overlayAlpha = Math.max(target, overlayAlpha - step);

            boolean burning = drawFire(nowMs); // before the screen, which would be saved and reloaded
            GLES20.glViewport(0, 0, width, height);
            GLES20.glClearColor(0.02f, 0.016f, 0.012f, 1f);
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);

            GLES20.glDisable(GLES20.GL_BLEND);
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
            // The clip is wider than the screen (side margins); show a screen-sized window
            // of it, moved by the tilt in whole pixels. Edge rows clamp vertically.
            // Older clips are screen-sized with the edge line burned in: no parallax, no extra edge.
            boolean wide = (videoReady || !posterLoaded ? videoW : posterW) > width;
            long now = SystemClock.uptimeMillis();
            if (now < demoUntil) {
                float t = (now - demoStart) / 1000f, edge = Math.min(t, (demoUntil - now) / 1000f);
                float env = Math.min(1f, edge / 0.8f);
                env = env * env * (3 - 2 * env);
                offX = env * MAX_X * (float) Math.sin(t * 2 * Math.PI / 4.0);
                offY = env * MAX_Y * 0.8f * (float) Math.sin(t * 4 * Math.PI / 4.0);
                upX = -offX / MAX_X * FULL;
                upY = offY / MAX_Y * FULL;
            }
            int sx = wide ? Math.round(offX) : 0, sy = wide ? Math.round(offY) : 0;
            if (videoReady || !posterLoaded) {
                int vw = videoW > 0 ? videoW : width, vh = videoH > 0 ? videoH : height;
                int mx = Math.max(0, (vw - width) / 2);
                int px = Math.max(-mx, Math.min(mx, sx));
                float u0 = (mx - px) / (float) vw, u1 = (mx - px + width) / (float) vw;
                float vb = sy / (float) vh, vt = (height + sy) / (float) vh;
                uvVideo.put(0, u0).put(1, vb).put(2, u1).put(3, vb).put(4, u0).put(5, vt).put(6, u1).put(7, vt);
                GLES20.glUseProgram(videoProg);
                GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, videoTex);
                GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(videoProg, "uTex"), 1, false, stMatrix, 0);
                quad(videoProg, uvVideo);
            } else {
                int mx = Math.max(0, (posterW - width) / 2);
                int px = Math.max(-mx, Math.min(mx, sx));
                float u0 = (mx - px) / (float) posterW, u1 = (mx - px + width) / (float) posterW;
                float vb = (height - sy) / (float) posterH, vt = -sy / (float) posterH; // bitmap rows run down
                uvPoster.put(0, u0).put(1, vb).put(2, u1).put(3, vb).put(4, u0).put(5, vt).put(6, u1).put(7, vt);
                GLES20.glUseProgram(overlayProg);
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, posterTex);
                GLES20.glUniform1f(GLES20.glGetUniformLocation(overlayProg, "uAlpha"), 1f);
                quad(overlayProg, uvPoster);
            }

            if (overlayAlpha > 0f) {
                if (overlayDirty || !overlayUploaded) uploadOverlay();
                GLES20.glEnable(GLES20.GL_BLEND);
                GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA); // premultiplied bitmap
                GLES20.glUseProgram(overlayProg);
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, overlayTex);
                GLES20.glUniform1f(GLES20.glGetUniformLocation(overlayProg, "uAlpha"), overlayAlpha);
                quad(overlayProg, UV_OVERLAY);
            }
            if (edgeLoaded && wide) {
                float tilt = Math.max(0f, Math.min(1f, ((float) Math.hypot(upX, upY) - LEVEL) / (FULL - LEVEL)));
                GLES20.glEnable(GLES20.GL_BLEND);
                GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA);
                GLES20.glUseProgram(edgeProg);
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, edgeTex);
                GLES20.glUniform1f(GLES20.glGetUniformLocation(edgeProg, "uTilt"), tilt);
                GLES20.glUniform1f(GLES20.glGetUniformLocation(edgeProg, "uTurn"), (float) (Math.atan2(upX, upY) / (2 * Math.PI)));
                draw(edgeProg, FRAME, FRAME_UV, GLES20.GL_TRIANGLES, 24);
            }
            if (burning) layFire();
            EGL14.eglSwapBuffers(dpy, surf);

            // The fade and the fire run faster than the video, and also without it.
            gl.removeCallbacks(nextFrame);
            if (overlayAlpha != target || litAt != 0) gl.postDelayed(nextFrame, 16);
        }

        private final Runnable nextFrame = this::render;

        private void uploadOverlay() {
            if (overlay == null || overlay.getWidth() != width || overlay.getHeight() != height) {
                if (overlay != null) overlay.recycle();
                overlay = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
            }
            Canvas c = new Canvas(overlay);
            c.drawColor(0, PorterDuff.Mode.CLEAR);
            fieldLog.draw(c, width, height);
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, overlayTex);
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, overlay, 0);
            overlayUploaded = true;
            overlayDirty = false;
        }

        private void quad(int prog, FloatBuffer uv) {
            draw(prog, POS, uv, GLES20.GL_TRIANGLE_STRIP, 4);
        }

        private void draw(int prog, FloatBuffer pos, FloatBuffer uv, int mode, int count) {
            int aPos = GLES20.glGetAttribLocation(prog, "aPos");
            int aUv = GLES20.glGetAttribLocation(prog, "aUv");
            GLES20.glEnableVertexAttribArray(aPos);
            GLES20.glVertexAttribPointer(aPos, 2, GLES20.GL_FLOAT, false, 0, pos);
            GLES20.glEnableVertexAttribArray(aUv);
            GLES20.glVertexAttribPointer(aUv, 2, GLES20.GL_FLOAT, false, 0, uv);
            GLES20.glDrawArrays(mode, 0, count);
        }
    }

    // ---- shaders and geometry ----

    static final String VERT =
            "attribute vec4 aPos; attribute vec4 aUv; uniform mat4 uTex; varying vec2 vUv;\n" +
            "void main() { gl_Position = aPos; vUv = (uTex * aUv).xy; }";
    static final String FRAG_VIDEO =
            "#extension GL_OES_EGL_image_external : require\n" +
            "precision mediump float; uniform samplerExternalOES sTex; varying vec2 vUv;\n" +
            "void main() { gl_FragColor = texture2D(sTex, vUv); }";
    static final String FRAG_OVERLAY =
            "precision mediump float; uniform sampler2D sTex; uniform float uAlpha; varying vec2 vUv;\n" +
            "void main() { gl_FragColor = texture2D(sTex, vUv) * uAlpha; }";

    /**
     * The ember line along the panel outline, from edge-field.png (edge.py has the same
     * numbers). Positions run clockwise along the outline from the middle of the top; uTurn
     * is the highest point, in turns from there. uTilt 0 is the whole frame; towards 1 the
     * line's ends run away from the lowest point, until they are EXTEND past the corners of
     * the highest edge.
     */
    static final String FRAG_EDGE =
            "precision highp float; uniform sampler2D sTex; uniform float uTilt, uTurn; varying vec2 vUv;\n" +
            "const vec2 SIZE = vec2(1080.0, 2410.0);\n" +
            "const float C = 150.0, ARC = C * 1.5707963, WIDTH = 6.0, EXTEND = 170.0, TAPER = 300.0;\n" +
            "const vec2 S = SIZE / 2.0 - C;\n" + // half of each straight edge
            "const float P = 4.0 * (S.x + ARC + S.y);\n" +
            "void main() {\n" +
            "  float d = (texture2D(sTex, vUv).a * 255.0 - 32.0) / 16.0;\n" +
            "  if (d > WIDTH + 1.0) { gl_FragColor = vec4(0.0); return; }\n" +
            "  vec2 q = vUv * SIZE - SIZE / 2.0, m = abs(q);\n" +
            "  float a = m.x < S.x ? m.x : m.y < S.y ? P / 4.0 - m.y : S.x + C * atan(m.x - S.x, m.y - S.y);\n" +
            "  if (q.y > 0.0) a = P / 2.0 - a;\n" +
            "  if (q.x < 0.0) a = -a;\n" +
            "  float away = abs(mod(a - uTurn * P + P / 2.0, P) - P / 2.0);\n" +
            "  float side = 1.0 - abs(1.0 - 4.0 * abs(uTurn));\n" + // 0 at top and bottom, 1 left and right
            "  float reach = mix(P / 2.0 + TAPER, mix(S.x, S.y, side) + ARC + EXTEND, uTilt);\n" +
            "  float width = WIDTH * smoothstep(0.0, TAPER, reach - away);\n" +
            "  float alpha = clamp(width - d + 0.5, 0.0, 1.0) * clamp(d + 0.5, 0.0, 1.0) * min(width, 1.0);\n" +
            "  gl_FragColor = vec4(vec3(1.0, 0.3529, 0.2118) * alpha, alpha);\n" +
            "}";

    static final FloatBuffer POS = floats(-1, -1, 1, -1, -1, 1, 1, 1);
    static final FloatBuffer UV_VIDEO = floats(0, 0, 1, 0, 0, 1, 1, 1);
    // Bitmap rows run top-down, so the overlay is flipped relative to GL.
    static final FloatBuffer UV_OVERLAY = floats(0, 1, 1, 1, 0, 0, 1, 0);

    // The edge line only comes this far in: 100 px from the top and bottom, 16 from the sides.
    static final FloatBuffer FRAME_UV = frame(16f / 1080, 100f / 2410);
    static final FloatBuffer FRAME = floats(new float[48]);
    static {
        for (int i = 0; i < 48; i += 2) FRAME.put(i, FRAME_UV.get(i) * 2 - 1).put(i + 1, 1 - FRAME_UV.get(i + 1) * 2);
    }

    /** Four rectangles as triangles: top, bottom, left and right of a frame x wide and y high. */
    static FloatBuffer frame(float x, float y) {
        float[][] rects = {{0, 0, 1, y}, {0, 1 - y, 1, 1}, {0, y, x, 1 - y}, {1 - x, y, 1, 1 - y}};
        float[] out = new float[48];
        int n = 0;
        for (float[] q : rects) {
            for (int i : new int[]{0, 1, 2, 1, 0, 3, 2, 1, 2, 3, 0, 3}) out[n++] = q[i];
        }
        return floats(out);
    }

    static float clamp(float v, float max) {
        return Math.max(-max, Math.min(max, v));
    }

    static FloatBuffer floats(float... v) {
        FloatBuffer b = ByteBuffer.allocateDirect(v.length * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
        b.put(v).position(0);
        return b;
    }

    static int program(String vs, String fs) {
        int p = GLES20.glCreateProgram();
        GLES20.glAttachShader(p, shader(GLES20.GL_VERTEX_SHADER, vs));
        GLES20.glAttachShader(p, shader(GLES20.GL_FRAGMENT_SHADER, fs));
        GLES20.glLinkProgram(p);
        int[] ok = new int[1];
        GLES20.glGetProgramiv(p, GLES20.GL_LINK_STATUS, ok, 0);
        if (ok[0] == 0) Log.e(TAG, "link: " + GLES20.glGetProgramInfoLog(p));
        // The overlay shader has no uTex; give it identity so the shared vertex shader works.
        GLES20.glUseProgram(p);
        int u = GLES20.glGetUniformLocation(p, "uTex");
        if (u >= 0) GLES20.glUniformMatrix4fv(u, 1, false, IDENTITY, 0);
        return p;
    }

    static final float[] IDENTITY = {1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1};

    static int shader(int type, String src) {
        int s = GLES20.glCreateShader(type);
        GLES20.glShaderSource(s, src);
        GLES20.glCompileShader(s);
        int[] ok = new int[1];
        GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0);
        if (ok[0] == 0) Log.e(TAG, "shader: " + GLES20.glGetShaderInfoLog(s));
        return s;
    }
}
