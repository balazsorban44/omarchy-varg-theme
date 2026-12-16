package dev.varg.wallpaper;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;

/**
 * Screen-recording helpers over adb (DUMP permission, like OuraSetup):
 *   --es stops demo|real   central Oslo stops instead of the home ones, or back
 *   --ei tilt SECONDS      scripted parallax, without moving the phone
 */
public class Demo extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent i) {
        String stops = i.getStringExtra("stops");
        if (stops != null) {
            Prefs.get(c).edit().putBoolean("demo_stops", "demo".equals(stops))
                    .remove("dep_json").remove("dep_at").commit();
            DeparturesWidget.refresh(c, true, null);
        }
        int tilt = i.getIntExtra("tilt", 0);
        if (tilt > 0) {
            long now = SystemClock.uptimeMillis();
            HomeWallpaper.VideoEngine.demoStart = now;
            HomeWallpaper.VideoEngine.demoUntil = now + tilt * 1000L;
        }
        setResultData("ok");
    }
}
