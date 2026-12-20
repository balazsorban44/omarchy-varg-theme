package dev.varg.wallpaper;

import android.content.Context;
import android.location.Location;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Live departures from Entur's journey planner (public, no key; ET-Client-Name is required). */
final class Departures {
    static final String TAG = "VargDepartures";
    static final int MAX_STOPS = 3;
    // Used until there is a location fix.
    static final String[][] STOPS = {
            {"NSR:StopPlace:6389", "TORSHOVPARKEN"},
            {"NSR:StopPlace:6453", "KØBENHAVNGATA"},
            {"NSR:StopPlace:61989", "NYBRUA"},
    };
    // Central stops for screen recordings (Demo receiver), so a promo shows no home area.
    static final String[][] DEMO = {
            {"NSR:StopPlace:58366", "JERNBANETORGET"},
            {"NSR:StopPlace:58404", "NATIONALTHEATRET"},
            {"NSR:StopPlace:4029", "STORTINGET"},
    };
    static final class Row {
        final String line, mode, dest;
        final List<Long> times = new ArrayList<>(); // epoch ms, ascending
        Row(String line, String mode, String dest) { this.line = line; this.mode = mode; this.dest = dest; }
    }

    static final class Stop {
        final String name;
        final List<Row> rows = new ArrayList<>();
        Stop(String name) { this.name = name; }
    }

    /** Cached JSON so the widget can redraw minutes between fetches. */
    static String cached(Context c) {
        return Prefs.get(c).getString("dep_json", null);
    }

    static long fetchedAt(Context c) {
        return Prefs.get(c).getLong("dep_at", 0);
    }

    /** Blocking; off the main thread. */
    static boolean refresh(Context c) {
        String calls = "id name estimatedCalls(numberOfDepartures: 24, timeRange: 7200) {"
                + " expectedDepartureTime destinationDisplay { frontText }"
                + " serviceJourney { line { publicCode transportMode transportSubmode } } }";
        boolean demo = Prefs.get(c).getBoolean("demo_stops", false);
        Location loc = demo ? null : Whereabouts.current(c);
        String q;
        if (loc != null) {
            // More than MAX_STOPS, as a stop can be without departures (parse skips those).
            q = String.format(Locale.ROOT, "{ nearest(latitude: %.4f, longitude: %.4f, maximumDistance: 3000,"
                    + " maximumResults: 10, filterByPlaceTypes: [stopPlace], multiModalMode: parent)"
                    + " { edges { node { place { ... on StopPlace { %s } } } } } }",
                    loc.getLatitude(), loc.getLongitude(), calls);
        } else {
            StringBuilder ids = new StringBuilder();
            for (String[] s : demo ? DEMO : STOPS) ids.append(ids.length() > 0 ? "," : "").append('"').append(s[0]).append('"');
            q = "{ stopPlaces(ids:[" + ids + "]) { " + calls + " } }";
        }
        try {
            HttpURLConnection con = (HttpURLConnection) new URL("https://api.entur.io/journey-planner/v3/graphql").openConnection();
            con.setConnectTimeout(8000);
            con.setReadTimeout(8000);
            con.setRequestMethod("POST");
            con.setDoOutput(true);
            con.setRequestProperty("Content-Type", "application/json");
            con.setRequestProperty("ET-Client-Name", "varg-widget");
            try (OutputStream out = con.getOutputStream()) {
                out.write(new JSONObject().put("query", q).toString().getBytes(StandardCharsets.UTF_8));
            }
            try (InputStream in = con.getInputStream()) {
                ByteArrayOutputStream buf = new ByteArrayOutputStream();
                byte[] b = new byte[8192];
                for (int n; (n = in.read(b)) > 0; ) buf.write(b, 0, n);
                String body = buf.toString("UTF-8");
                new JSONObject(body).getJSONObject("data"); // validate
                Prefs.get(c).edit().putString("dep_json", body).putLong("dep_at", System.currentTimeMillis()).apply();
                return true;
            } finally {
                con.disconnect();
            }
        } catch (Exception e) {
            Log.w(TAG, "fetch failed: " + e);
            return false;
        }
    }

    /** The stop places of either query, nearest first. */
    private static List<JSONObject> places(String json) throws JSONException {
        JSONObject data = new JSONObject(json).getJSONObject("data");
        JSONObject nearest = data.optJSONObject("nearest");
        JSONArray list = nearest != null ? nearest.getJSONArray("edges") : data.getJSONArray("stopPlaces");
        List<JSONObject> out = new ArrayList<>();
        for (int i = 0; i < list.length(); i++) {
            JSONObject o = list.optJSONObject(i);
            if (o != null && nearest != null) o = o.getJSONObject("node").optJSONObject("place");
            if (o != null && o.has("estimatedCalls")) out.add(o);
        }
        return out;
    }

    /** Group calls per stop by (line, destination), departures still ahead of now. */
    static List<Stop> parse(String json, long now) {
        List<Stop> out = new ArrayList<>();
        if (json == null) return out;
        try {
            for (JSONObject sp : places(json)) {
                if (out.size() == MAX_STOPS) break;
                Stop stop = new Stop(sp.getString("name").toUpperCase(Locale.ROOT));
                Map<String, Row> rows = new LinkedHashMap<>();
                JSONArray calls = sp.getJSONArray("estimatedCalls");
                for (int j = 0; j < calls.length(); j++) {
                    JSONObject call = calls.getJSONObject(j);
                    long t = OffsetDateTime.parse(call.getString("expectedDepartureTime")).toInstant().toEpochMilli();
                    if (t < now - 30_000) continue;
                    JSONObject line = call.getJSONObject("serviceJourney").getJSONObject("line");
                    if ("airportLinkBus".equals(line.optString("transportSubmode"))) continue;
                    String code = line.optString("publicCode");
                    String dest = call.getJSONObject("destinationDisplay").optString("frontText");
                    String key = code + "|" + dest;
                    Row r = rows.get(key);
                    if (r == null) rows.put(key, r = new Row(code, line.optString("transportMode"), dest));
                    if (r.times.size() < 2) r.times.add(t);
                }
                if (rows.isEmpty()) continue;
                stop.rows.addAll(rows.values());
                stop.rows.sort((a, b) -> Long.compare(a.times.get(0), b.times.get(0)));
                out.add(stop);
            }
        } catch (Exception e) {
            Log.w(TAG, "parse failed: " + e);
        }
        return out;
    }

    private Departures() {}
}
