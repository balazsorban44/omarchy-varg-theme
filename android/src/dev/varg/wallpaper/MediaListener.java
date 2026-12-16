package dev.varg.wallpaper;

import android.content.ComponentName;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.Looper;
import android.service.notification.NotificationListenerService;

import java.util.List;

/**
 * Notification access is what lets an app see other apps' media sessions. This listener
 * watches Spotify and YouTube Music and keeps NowPlaying current for the board widget.
 */
public class MediaListener extends NotificationListenerService {
    private final Handler main = new Handler(Looper.getMainLooper());
    private MediaSessionManager msm;
    private MediaController current;

    private final MediaSessionManager.OnActiveSessionsChangedListener sessions = this::pick;

    private final MediaController.Callback callback = new MediaController.Callback() {
        @Override
        public void onMetadataChanged(MediaMetadata m) {
            publish();
        }

        @Override
        public void onPlaybackStateChanged(PlaybackState s) {
            if (current != null && !NowPlaying.isPlaying(current)) pick(null); // maybe another one took over
            publish();
        }

        @Override
        public void onSessionDestroyed() {
            pick(null);
        }
    };

    @Override
    public void onListenerConnected() {
        msm = getSystemService(MediaSessionManager.class);
        ComponentName me = new ComponentName(this, MediaListener.class);
        msm.addOnActiveSessionsChangedListener(sessions, me, main);
        pick(null);
    }

    @Override
    public void onListenerDisconnected() {
        if (msm != null) msm.removeOnActiveSessionsChangedListener(sessions);
        if (current != null) current.unregisterCallback(callback);
        current = null;
    }

    private void pick(List<MediaController> list) {
        if (msm == null) return;
        if (list == null) list = msm.getActiveSessions(new ComponentName(this, MediaListener.class));
        MediaController best = NowPlaying.choose(list);
        if (best == null || current == null || !best.getSessionToken().equals(current.getSessionToken())) {
            if (current != null) current.unregisterCallback(callback);
            current = best;
            if (current != null) current.registerCallback(callback, main);
        }
        publish();
    }

    private void publish() {
        NowPlaying.update(this, current);
    }
}
