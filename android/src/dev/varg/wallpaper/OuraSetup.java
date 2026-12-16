package dev.varg.wallpaper;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * One-time credential hand-off from the computer (oura-auth.py) over adb. Guarded by the
 * DUMP permission, which the adb shell holds and ordinary apps cannot get.
 */
public class OuraSetup extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent i) {
        String id = i.getStringExtra("id"), secret = i.getStringExtra("secret"), refresh = i.getStringExtra("refresh");
        if (id == null || secret == null || refresh == null) {
            setResultData("missing extras");
            return;
        }
        Prefs.get(c).edit().putString("oura_id", id).putString("oura_secret", secret)
                .putString("oura_refresh", refresh).remove("oura_access").remove("oura_exp").commit();
        setResultData("stored");
        new Thread(() -> {
            Oura.refresh(c);
            DeparturesWidget.render(c);
        }, "varg-oura").start();
    }
}
