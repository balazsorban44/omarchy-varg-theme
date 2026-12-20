package dev.varg.wallpaper;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.Rect;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.ViewConfiguration;
import android.widget.RemoteViews;

/**
 * Swipe the player off the board, either way. Widgets have no swipe gesture, so two halves
 * work together:
 *   - the launcher forwards its touches to the wallpaper, which runs in this process: that
 *     gives the finger's position, to slide the player along with it;
 *   - the player's tap targets are invisible Switches, which report a drag: that proves the
 *     swipe was on the player, and not on the app list or the shade in the same place.
 * A drag flips a Switch one way only, so once the direction is known arm() sets the state
 * that this drag will flip.
 */
final class PlayerSwipe {
    static final String CMD = "swipe";
    static final String[] TARGETS = {"hit_open", "hit_prev", "hit_play", "hit_next"};
    private static final int FRAME_MS = 16, SLIDE_MS = 180, CONFIRM_MS = 400, STALE_MS = 10_000;
    private static final float FLICK_DP = 120; // per second, as in androidx's ItemTouchHelper

    private static final Handler main = new Handler(Looper.getMainLooper());
    private static Handler anim;

    // Main thread only.
    private static VelocityTracker velocity;
    private static float downX, downY, dx;
    private static boolean tracking, dragging, follow;
    private static int wanted; // direction of a finished swipe that waits for its Switch, else 0
    private static long confirmedAt;

    private static volatile long busyUntil;
    private static volatile float target; // latest offset for the follow loop

    /** A swipe is moving the player: a full render would reset it. */
    static boolean busy() {
        return SystemClock.uptimeMillis() < busyUntil;
    }

    /** Every touch on the launcher, from the wallpaper engine. */
    static void onTouch(Context c, MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                tracking = NowPlaying.visible() && !busy();
                dragging = false;
                if (!tracking) return;
                confirmedAt = 0;
                downX = e.getRawX();
                downY = e.getRawY();
                follow = row(c).contains((int) downX, (int) downY);
                if (velocity == null) velocity = VelocityTracker.obtain();
                velocity.clear();
                velocity.addMovement(e);
                break;
            case MotionEvent.ACTION_MOVE:
                if (!tracking) return;
                velocity.addMovement(e);
                dx = e.getRawX() - downX;
                if (!dragging) {
                    int slop = ViewConfiguration.get(c).getScaledTouchSlop();
                    float ax = Math.abs(dx), ay = Math.abs(e.getRawY() - downY);
                    if (Math.max(ax, ay) <= slop) return;
                    if (ay >= ax) { // a scroll
                        tracking = false;
                        return;
                    }
                    dragging = true;
                    busyUntil = SystemClock.uptimeMillis() + STALE_MS;
                    anim().post(() -> arm(c, dx > 0));
                    if (follow) anim().post(() -> followLoop(c));
                }
                target = dx;
                break;
            case MotionEvent.ACTION_UP:
                if (!tracking || !dragging) return;
                tracking = dragging = false;
                velocity.addMovement(e);
                velocity.computeCurrentVelocity(1000);
                float v = velocity.getXVelocity(), flick = FLICK_DP * c.getResources().getDisplayMetrics().density;
                boolean far = Math.abs(dx) > row(c).width() / 2f && row(c).width() > 0;
                boolean flicked = Math.abs(v) > flick && Math.signum(v) == Math.signum(dx);
                boolean back = Math.abs(v) > flick && !flicked;
                if (back || !(far || flicked)) {
                    slide(c, 0);
                    return;
                }
                wanted = dx > 0 ? 1 : -1;
                if (confirmedAt != 0) close(c);
                else main.postDelayed(() -> {
                    if (wanted == 0) return;
                    wanted = 0;
                    slide(c, 0);
                }, CONFIRM_MS);
                break;
            case MotionEvent.ACTION_CANCEL:
                if (tracking && dragging) slide(c, 0);
                tracking = dragging = false;
                break;
        }
    }

    /** A Switch flipped: by a swipe (before or after its ACTION_UP gets here) or by a tap. */
    static void onSwitch(Context c, Intent i) {
        if (i.getSourceBounds() != null && TARGETS[0].equals(i.getStringExtra("target")))
            Prefs.get(c).edit().putString("player_row", i.getSourceBounds().flattenToString()).apply();
        confirmedAt = SystemClock.uptimeMillis();
        if (wanted != 0) close(c);
        else if (!busy()) DeparturesWidget.renderAsync(c); // puts the Switches back
    }

    private static void close(Context c) {
        float to = wanted * Math.max(row(c).width(), c.getResources().getDisplayMetrics().widthPixels * 0.8f);
        wanted = 0;
        NowPlaying.close(c);
        slide(c, to);
    }

    /** Where the player was on screen when last touched; empty until then. */
    private static Rect row(Context c) {
        Rect r = Rect.unflattenFromString(Prefs.get(c).getString("player_row", ""));
        return r == null ? new Rect() : r;
    }

    // ---- animation thread ----

    private static synchronized Handler anim() {
        if (anim == null) {
            HandlerThread t = new HandlerThread("varg-swipe");
            t.start();
            anim = new Handler(t.getLooper());
        }
        return anim;
    }

    private static float shown;
    private static boolean sliding;

    private static void followLoop(Context c) {
        if (sliding || !busy()) return;
        if (target != shown) push(c, target);
        anim().postDelayed(() -> followLoop(c), FRAME_MS);
    }

    /** Ease from where the player is to x, then hand back to the normal render. */
    private static void slide(Context c, float x) {
        busyUntil = SystemClock.uptimeMillis() + STALE_MS;
        anim().post(() -> {
            sliding = true;
            float from = shown;
            long t0 = SystemClock.uptimeMillis();
            for (float t = 0; t < 1 && from != x; ) {
                t = Math.min(1, (SystemClock.uptimeMillis() - t0) / (float) SLIDE_MS);
                push(c, from + (x - from) * (1 - (1 - t) * (1 - t)));
                SystemClock.sleep(FRAME_MS);
            }
            shown = target = 0;
            sliding = false;
            busyUntil = 0;
            DeparturesWidget.render(c);
        });
    }

    private static void push(Context c, float x) {
        RemoteViews v = views(c);
        place(c, v, x);
        update(c, v);
        shown = x;
    }

    static void place(Context c, RemoteViews v, float x) {
        int id = id(c, "player");
        v.setFloat(id, "setTranslationX", x);
        v.setFloat(id, "setAlpha", Math.max(0, 1 - Math.abs(x) / c.getResources().getDisplayMetrics().widthPixels));
    }

    private static void arm(Context c, boolean right) {
        RemoteViews v = views(c);
        for (String t : TARGETS) v.setCompoundButtonChecked(id(c, t), right);
        update(c, v);
    }

    private static RemoteViews views(Context c) {
        return new RemoteViews(c.getPackageName(), c.getResources().getIdentifier("board_widget", "layout", c.getPackageName()));
    }

    private static void update(Context c, RemoteViews v) {
        AppWidgetManager m = AppWidgetManager.getInstance(c);
        m.partiallyUpdateAppWidget(m.getAppWidgetIds(new ComponentName(c, DeparturesWidget.class)), v);
    }

    private static int id(Context c, String name) {
        return c.getResources().getIdentifier(name, "id", c.getPackageName());
    }

    /** At render: the player in place, and its Switches armed for a swipe to the right. */
    static void reset(Context c, RemoteViews v) {
        place(c, v, 0);
        for (int n = 0; n < TARGETS.length; n++) {
            Intent i = new Intent(c, MediaButtons.class).setAction(MediaButtons.ACTION)
                    .putExtra("cmd", CMD).putExtra("target", TARGETS[n]);
            // Mutable, so the launcher can fill in the bounds of the touched view.
            PendingIntent p = PendingIntent.getBroadcast(c, 20 + n, i, PendingIntent.FLAG_MUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            v.setCompoundButtonChecked(id(c, TARGETS[n]), true);
            v.setOnCheckedChangeResponse(id(c, TARGETS[n]), RemoteViews.RemoteResponse.fromPendingIntent(p));
        }
    }

    private PlayerSwipe() {}
}
