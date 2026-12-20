package dev.varg.wallpaper;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.media.session.MediaController;

/** Widget buttons: prev / play-pause / next on the shown player, and its swipe. */
public class MediaButtons extends BroadcastReceiver {
    static final String ACTION = "dev.varg.wallpaper.MEDIA";

    @Override
    public void onReceive(Context c, Intent i) {
        if (PlayerSwipe.CMD.equals(i.getStringExtra("cmd"))) {
            PlayerSwipe.onSwitch(c.getApplicationContext(), i);
            return;
        }
        MediaController mc = NowPlaying.controller(c);
        if (mc == null) return;
        MediaController.TransportControls t = mc.getTransportControls();
        switch (String.valueOf(i.getStringExtra("cmd"))) {
            case "prev": t.skipToPrevious(); break;
            case "next": t.skipToNext(); break;
            case "toggle":
                if (NowPlaying.isPlaying(mc)) t.pause(); else t.play();
                break;
        }
    }
}
