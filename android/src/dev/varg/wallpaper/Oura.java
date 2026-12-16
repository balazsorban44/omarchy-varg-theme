package dev.varg.wallpaper;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;

/**
 * Oura API v2 over OAuth2. Client id/secret and the first refresh token arrive once over
 * adb (OuraSetup). Access tokens are refreshed here; Oura rotates refresh tokens, so the
 * new one is stored every time.
 */
final class Oura {
    static final String TAG = "VargOura";
    static final String API = "https://api.ouraring.com";

    static boolean configured(Context c) {
        return Prefs.get(c).getString("oura_refresh", null) != null;
    }

    /** Blocking; off the main thread. Stores readiness/sleep/hrv/rhr in prefs. */
    static boolean refresh(Context c) {
        SharedPreferences p = Prefs.get(c);
        try {
            String token = p.getString("oura_access", null);
            if (token == null || System.currentTimeMillis() > p.getLong("oura_exp", 0) - 60_000) token = renew(c);
            if (token == null) return false;
            String end = LocalDate.now().plusDays(1).toString(), start = LocalDate.now().minusDays(2).toString();
            String q = "?start_date=" + start + "&end_date=" + end;
            JSONObject ready = last(get(token, "/v2/usercollection/daily_readiness" + q), null);
            JSONObject sleepDay = last(get(token, "/v2/usercollection/daily_sleep" + q), null);
            JSONObject sleep = last(get(token, "/v2/usercollection/sleep" + q), "long_sleep");
            SharedPreferences.Editor e = p.edit();
            if (ready != null) e.putInt("oura_ready", ready.optInt("score", -1)).putString("oura_day", ready.optString("day"));
            if (sleepDay != null) e.putInt("oura_sleep", sleepDay.optInt("score", -1));
            if (sleep != null) {
                e.putInt("oura_hrv", sleep.optInt("average_hrv", -1));
                e.putInt("oura_rhr", sleep.optInt("lowest_heart_rate", -1));
                e.putInt("oura_dur", sleep.optInt("total_sleep_duration", -1));
            }
            e.putLong("oura_at", System.currentTimeMillis()).apply();
            return true;
        } catch (Exception ex) {
            Log.w(TAG, "refresh failed: " + ex);
            return false;
        }
    }

    /** Latest entry by array order; with type, only entries of that type. */
    private static JSONObject last(JSONObject res, String type) {
        if (res == null) return null;
        JSONArray a = res.optJSONArray("data");
        if (a == null) return null;
        for (int i = a.length() - 1; i >= 0; i--) {
            JSONObject o = a.optJSONObject(i);
            if (o != null && (type == null || type.equals(o.optString("type")))) return o;
        }
        return null;
    }

    private static String renew(Context c) throws Exception {
        SharedPreferences p = Prefs.get(c);
        String body = "grant_type=refresh_token"
                + "&refresh_token=" + enc(p.getString("oura_refresh", ""))
                + "&client_id=" + enc(p.getString("oura_id", ""))
                + "&client_secret=" + enc(p.getString("oura_secret", ""));
        HttpURLConnection con = open(API + "/oauth/token");
        con.setRequestMethod("POST");
        con.setDoOutput(true);
        con.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
        try (OutputStream out = con.getOutputStream()) {
            out.write(body.getBytes(StandardCharsets.UTF_8));
        }
        int code = con.getResponseCode();
        if (code != 200) {
            Log.w(TAG, "token refresh HTTP " + code);
            return null;
        }
        JSONObject t = new JSONObject(read(con.getInputStream()));
        p.edit().putString("oura_access", t.getString("access_token"))
                .putString("oura_refresh", t.optString("refresh_token", p.getString("oura_refresh", null)))
                .putLong("oura_exp", System.currentTimeMillis() + t.optLong("expires_in", 3600) * 1000)
                .commit();
        return t.getString("access_token");
    }

    private static JSONObject get(String token, String path) throws Exception {
        HttpURLConnection con = open(API + path);
        con.setRequestProperty("Authorization", "Bearer " + token);
        int code = con.getResponseCode();
        if (code != 200) {
            Log.w(TAG, path + " HTTP " + code);
            return null;
        }
        return new JSONObject(read(con.getInputStream()));
    }

    private static HttpURLConnection open(String url) throws Exception {
        HttpURLConnection con = (HttpURLConnection) new URL(url).openConnection();
        con.setConnectTimeout(10_000);
        con.setReadTimeout(10_000);
        return con;
    }

    private static String read(InputStream in) throws Exception {
        try (in) {
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            byte[] b = new byte[8192];
            for (int n; (n = in.read(b)) > 0; ) buf.write(b, 0, n);
            return buf.toString("UTF-8");
        }
    }

    private static String enc(String s) throws Exception {
        return URLEncoder.encode(s, "UTF-8");
    }

    private Oura() {}
}
