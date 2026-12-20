package dev.varg.wallpaper;

import android.content.Context;
import android.location.Location;
import android.location.LocationManager;
import android.location.LocationRequest;
import android.os.CancellationSignal;
import android.os.SystemClock;
import android.util.Log;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/** Where the phone is. A cached fix is used where possible, so the board rarely wakes a radio. */
final class Whereabouts {
    static final long FRESH_MS = 3 * 60_000;

    /** Blocking; off the main thread. A fresh fix, else the last known one, else null. */
    static Location current(Context c) {
        Location last = lastKnown(c);
        if (last != null && ageMs(last) < FRESH_MS) return last;
        CancellationSignal cancel = new CancellationSignal();
        try {
            CompletableFuture<Location> fix = new CompletableFuture<>();
            LocationRequest req = new LocationRequest.Builder(0)
                    .setQuality(LocationRequest.QUALITY_BALANCED_POWER_ACCURACY)
                    .setDurationMillis(8000).build();
            c.getSystemService(LocationManager.class).getCurrentLocation(
                    LocationManager.FUSED_PROVIDER, req, cancel, Runnable::run, fix::complete);
            Location now = fix.get(8, TimeUnit.SECONDS);
            if (now != null) return now;
        } catch (Exception e) {
            Log.w(Departures.TAG, "no fresh location: " + e);
        } finally {
            cancel.cancel();
        }
        return last;
    }

    static Location lastKnown(Context c) {
        LocationManager lm = c.getSystemService(LocationManager.class);
        Location best = null;
        for (String p : new String[]{LocationManager.FUSED_PROVIDER, LocationManager.NETWORK_PROVIDER,
                LocationManager.GPS_PROVIDER, LocationManager.PASSIVE_PROVIDER}) {
            try {
                Location l = lm.getLastKnownLocation(p);
                if (l != null && (best == null || l.getElapsedRealtimeNanos() > best.getElapsedRealtimeNanos())) best = l;
            } catch (SecurityException | IllegalArgumentException ignored) {
            }
        }
        return best;
    }

    private static long ageMs(Location l) {
        return SystemClock.elapsedRealtime() - l.getElapsedRealtimeNanos() / 1_000_000;
    }

    private Whereabouts() {}
}
