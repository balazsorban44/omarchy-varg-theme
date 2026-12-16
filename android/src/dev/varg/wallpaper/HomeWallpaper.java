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
        private int videoProg, overlayProg, videoTex, overlayTex, posterTex, edgeTex;
        private int videoW, videoH, posterW, posterH;
        private final FloatBuffer uvVideo = floats(0, 0, 1, 0, 0, 1, 1, 1);
        private final FloatBuffer uvPoster = floats(0, 1, 1, 1, 0, 0, 1, 0);

        // Tilt parallax: gravity against a slowly re-centring baseline, in whole screen
        // pixels so the dither stays crisp. Sensor events arrive on the GL thread.
        static final float PARALLAX_PX_PER_G = 115f, MAX_X = 24f, MAX_Y = 18f, RECENTER_S = 2.5f;
        // Scripted tilt for screen recordings (Demo receiver): a slow figure-eight.
        static volatile long demoStart, demoUntil;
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
                if (Float.isNaN(baseX)) { baseX = gx; baseY = gy; }
                float k = 1f - (float) Math.exp(-dt / RECENTER_S);
                baseX += (gx - baseX) * k;
                baseY += (gy - baseY) * k;
                float tx = clamp(-(gx - baseX) * PARALLAX_PX_PER_G, MAX_X);
                float ty = clamp((gy - baseY) * PARALLAX_PX_PER_G, MAX_Y);
                offX += (tx - offX) * 0.15f;
                offY += (ty - offY) * 0.15f;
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
        private final float[] stMatrix = new float[16];
        private int width, height;
        private Bitmap overlay, edge;
        private final android.graphics.Paint edgePaint = new android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG);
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
            sensors = getSystemService(SensorManager.class);
            fieldLog = new FieldLog(HomeWallpaper.this);
            try (java.io.InputStream in = getAssets().open("edge.png")) {
                android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
                o.inScaled = false;
                edge = android.graphics.BitmapFactory.decodeStream(in, null, o);
            } catch (Exception e) {
                Log.e(TAG, "no edge", e);
            }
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
                if (player == null) return;
                try {
                    if (v) player.start(); else player.pause();
                } catch (IllegalStateException ignored) {
                    // Not prepared yet; onPrepared starts it if visible.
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
            int[] tex = new int[4];
            GLES20.glGenTextures(4, tex, 0);
            videoTex = tex[0];
            overlayTex = tex[1];
            posterTex = tex[2];
            edgeTex = tex[3];
            if (edge != null) {
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, edgeTex);
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);
                GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, edge, 0);
            }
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
                mp.setOnPreparedListener(m -> { if (visible) m.start(); });
                mp.setOnErrorListener((m, what, extra) -> {
                    Log.w(TAG, "player error " + what + "/" + extra);
                    return true;
                });
                mp.prepareAsync();
                player = mp;
            } catch (Exception e) {
                Log.e(TAG, "cannot play " + clip, e);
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
            if (edge != null && wide) { // the ember edge line stays fixed to the screen
                GLES20.glEnable(GLES20.GL_BLEND);
                GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA);
                GLES20.glUseProgram(overlayProg);
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, edgeTex);
                GLES20.glUniform1f(GLES20.glGetUniformLocation(overlayProg, "uAlpha"), 1f);
                quad(overlayProg, UV_OVERLAY);
            }
            EGL14.eglSwapBuffers(dpy, surf);

            // Keep animating the fade even if the video is paused.
            if (overlayAlpha != target) gl.postDelayed(this::render, 16);
        }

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
            int aPos = GLES20.glGetAttribLocation(prog, "aPos");
            int aUv = GLES20.glGetAttribLocation(prog, "aUv");
            GLES20.glEnableVertexAttribArray(aPos);
            GLES20.glVertexAttribPointer(aPos, 2, GLES20.GL_FLOAT, false, 0, POS);
            GLES20.glEnableVertexAttribArray(aUv);
            GLES20.glVertexAttribPointer(aUv, 2, GLES20.GL_FLOAT, false, 0, uv);
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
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

    static final FloatBuffer POS = floats(-1, -1, 1, -1, -1, 1, 1, 1);
    static final FloatBuffer UV_VIDEO = floats(0, 0, 1, 0, 0, 1, 1, 1);
    // Bitmap rows run top-down, so the overlay is flipped relative to GL.
    static final FloatBuffer UV_OVERLAY = floats(0, 1, 1, 1, 0, 0, 1, 0);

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
