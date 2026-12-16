package dev.varg.wallpaper;

import android.content.Context;
import android.content.SharedPreferences;
import android.location.Location;
import android.location.LocationManager;
import android.util.Log;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;

/**
 * Current weather from Open-Meteo (no key). Location is the last known coarse fix,
 * rounded to 0.1° (~10 km) before it leaves the phone. Cached for 30 minutes.
 */
final class Weather {
    static final long TTL_MS = 30 * 60 * 1000L;

    /** Rune, temperature and a one-word condition; null until the first fetch succeeds. */
    static final class Now {
        final String rune, temp, word;
        Now(String rune, String temp, String word) { this.rune = rune; this.temp = temp; this.word = word; }
    }

    static Now cached(Context c) {
        SharedPreferences p = Prefs.get(c);
        if (!p.contains("wx_code")) return null;
        int code = p.getInt("wx_code", 0);
        return new Now(rune(code), Math.round(p.getFloat("wx_temp", 0)) + "°", word(code));
    }

    static boolean stale(Context c) {
        return System.currentTimeMillis() - Prefs.get(c).getLong("wx_at", 0) > TTL_MS;
    }

    /** Blocking; call off the main thread. Returns true when the cache changed. */
    static boolean refresh(Context c) {
        try {
            Location loc = lastKnown(c);
            if (loc == null) {
                Log.w(LockWallpaper.TAG, "weather: no location");
                return false;
            }
            String url = String.format(Locale.ROOT,
                    "https://api.open-meteo.com/v1/forecast?latitude=%.1f&longitude=%.1f&current=temperature_2m,weather_code",
                    loc.getLatitude(), loc.getLongitude());
            HttpURLConnection con = (HttpURLConnection) new URL(url).openConnection();
            con.setConnectTimeout(8000);
            con.setReadTimeout(8000);
            try (InputStream in = con.getInputStream()) {
                ByteArrayOutputStream buf = new ByteArrayOutputStream();
                byte[] b = new byte[4096];
                for (int n; (n = in.read(b)) > 0; ) buf.write(b, 0, n);
                JSONObject cur = new JSONObject(buf.toString("UTF-8")).getJSONObject("current");
                Prefs.get(c).edit()
                        .putInt("wx_code", cur.getInt("weather_code"))
                        .putFloat("wx_temp", (float) cur.getDouble("temperature_2m"))
                        .putLong("wx_at", System.currentTimeMillis())
                        .apply();
                return true;
            } finally {
                con.disconnect();
            }
        } catch (Exception e) {
            Log.w(LockWallpaper.TAG, "weather failed: " + e);
            return false;
        }
    }

    private static Location lastKnown(Context c) {
        LocationManager lm = c.getSystemService(LocationManager.class);
        Location best = null;
        for (String p : new String[]{LocationManager.FUSED_PROVIDER, LocationManager.NETWORK_PROVIDER,
                LocationManager.GPS_PROVIDER, LocationManager.PASSIVE_PROVIDER}) {
            try {
                Location l = lm.getLastKnownLocation(p);
                if (l != null && (best == null || l.getTime() > best.getTime())) best = l;
            } catch (SecurityException | IllegalArgumentException ignored) {
            }
        }
        return best;
    }

    // WMO weather codes -> Elder Futhark: Sowilo sun, Hagalaz hail/snow, Laguz water,
    // Thurisaz thunder, Isa ice/fog, Wunjo fair, Dagaz overcast.
    static String rune(int code) {
        if (code == 0) return "ᛊ";
        if (code <= 2) return "ᚹ";
        if (code == 3) return "ᛞ";
        if (code == 45 || code == 48) return "ᛁ";
        if (code >= 95) return "ᚦ";
        if ((code >= 71 && code <= 77) || code == 85 || code == 86) return "ᚺ";
        return "ᛚ";
    }

    static String word(int code) {
        if (code == 0) return "CLEAR";
        if (code <= 2) return "FAIR";
        if (code == 3) return "CLOUD";
        if (code == 45 || code == 48) return "FOG";
        if (code >= 51 && code <= 57) return "DRIZZLE";
        if ((code >= 61 && code <= 67) || (code >= 80 && code <= 82)) return "RAIN";
        if ((code >= 71 && code <= 77) || code == 85 || code == 86) return "SNOW";
        if (code >= 95) return "STORM";
        return "—";
    }

    private Weather() {}
}
