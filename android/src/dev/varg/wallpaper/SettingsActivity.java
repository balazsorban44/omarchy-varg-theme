package dev.varg.wallpaper;

import android.app.Activity;
import android.app.WallpaperManager;
import android.content.ComponentName;
import android.content.Intent;
import android.graphics.Typeface;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Pick the home clip and open the system preview for either wallpaper. */
public class SettingsActivity extends Activity {
    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Typeface mono = Typeface.createFromAsset(getAssets(), "spacemono.ttf");
        int pad = (int) (24 * getResources().getDisplayMetrics().density);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_VERTICAL);
        col.setPadding(pad, pad, pad, pad);
        col.setBackgroundColor(LockWallpaper.BG);

        TextView title = new TextView(this);
        title.setText("VARG · ᚹ");
        title.setTypeface(mono);
        title.setLetterSpacing(0.18f);
        title.setTextColor(LockWallpaper.EMBER);
        title.setTextSize(22);
        col.addView(title);

        TextView status = new TextView(this);
        status.setTypeface(mono);
        status.setTextColor(LockWallpaper.MUTED);
        status.setPadding(0, pad / 2, 0, pad);
        col.addView(status);
        Runnable refresh = () -> status.setText("HOME CLIP: " + Prefs.clip(this).toUpperCase());
        refresh.run();

        for (String clip : new String[]{"ridge", "larches"}) {
            col.addView(button(mono, "Forest: " + clip, () -> {
                Prefs.get(this).edit().putString(Prefs.CLIP, clip).apply();
                refresh.run();
            }));
        }
        col.addView(button(mono, "Set home wallpaper…", () -> preview(HomeWallpaper.class)));
        col.addView(button(mono, "Set lock wallpaper…", () -> preview(LockWallpaper.class)));
        setContentView(col);
    }

    private Button button(Typeface tf, String label, Runnable r) {
        Button btn = new Button(this);
        btn.setText(label);
        btn.setTypeface(tf);
        btn.setAllCaps(false);
        btn.setOnClickListener(v -> r.run());
        return btn;
    }

    private void preview(Class<?> service) {
        Intent i = new Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER);
        i.putExtra(WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT, new ComponentName(this, service));
        startActivity(i);
    }
}
