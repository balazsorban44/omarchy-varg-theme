package dev.varg.wallpaper;

import android.app.Instrumentation;
import android.app.WallpaperManager;
import android.content.ComponentName;
import android.os.Bundle;

/**
 * adb shell am instrument -w --no-hidden-api-checks -e which shared|home|lock dev.varg.wallpaper/.Apply
 * shared (default): the animated wallpaper on both screens, so unlocking is seamless.
 * home / lock: set separately (lock = the still field-log wallpaper).
 * Borrows the shell's SET_WALLPAPER_COMPONENT for the hidden setWallpaperComponentWithFlags.
 */
public class Apply extends Instrumentation {
    private String which = "shared";

    @Override
    public void onCreate(Bundle args) {
        super.onCreate(args);
        if (args != null && args.getString("which") != null) which = args.getString("which");
        start();
    }

    @Override
    public void onStart() {
        Bundle out = new Bundle();
        int code = 0;
        getUiAutomation().adoptShellPermissionIdentity("android.permission.SET_WALLPAPER_COMPONENT");
        try {
            WallpaperManager wm = WallpaperManager.getInstance(getTargetContext());
            java.lang.reflect.Method set = WallpaperManager.class.getMethod(
                    "setWallpaperComponentWithFlags", ComponentName.class, int.class);
            String pkg = getTargetContext().getPackageName();
            if (which.equals("shared"))
                set.invoke(wm, new ComponentName(pkg, HomeWallpaper.class.getName()),
                        WallpaperManager.FLAG_SYSTEM | WallpaperManager.FLAG_LOCK);
            if (which.equals("home"))
                set.invoke(wm, new ComponentName(pkg, HomeWallpaper.class.getName()), WallpaperManager.FLAG_SYSTEM);
            if (which.equals("lock"))
                set.invoke(wm, new ComponentName(pkg, LockWallpaper.class.getName()), WallpaperManager.FLAG_LOCK);
            out.putString("stream", "applied " + which + "\n");
        } catch (Throwable t) {
            Throwable c = t.getCause() != null ? t.getCause() : t;
            out.putString("stream", "failed: " + c + "\n");
            code = 1;
        } finally {
            getUiAutomation().dropShellPermissionIdentity();
        }
        finish(code, out);
    }
}
