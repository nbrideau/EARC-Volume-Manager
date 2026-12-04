package io.github.nbrideau.earcvolume;

import android.content.Context;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

/**
 * Small, non-focusable on-screen volume indicator. Uses an overlay window when
 * SYSTEM_ALERT_WINDOW is granted (adb: appops set <pkg> SYSTEM_ALERT_WINDOW allow),
 * otherwise falls back to a Toast.
 */
final class VolumeOsd {
    private static final String TAG = "EarcVolume";
    private static final long HIDE_DELAY_MS = 2500;

    private final Context context;
    private final WindowManager wm;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable hide = this::hide;

    private LinearLayout view;
    private TextView label;
    private ProgressBar bar;
    private boolean attached;

    VolumeOsd(Context context) {
        this.context = context;
        this.wm = context.getSystemService(WindowManager.class);
    }

    void show(int volume, int max, String note) {
        String text = "Volume  " + volume + (note == null ? "" : "   " + note);
        if (!Settings.canDrawOverlays(context)) {
            Toast.makeText(context, text, Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            ensureView();
            label.setText(text);
            bar.setMax(max);
            bar.setProgress(volume);
            if (!attached) {
                wm.addView(view, layoutParams());
                attached = true;
            }
            handler.removeCallbacks(hide);
            handler.postDelayed(hide, HIDE_DELAY_MS);
        } catch (RuntimeException e) {
            Log.w(TAG, "overlay failed, using toast", e);
            Toast.makeText(context, text, Toast.LENGTH_SHORT).show();
        }
    }

    void hide() {
        handler.removeCallbacks(hide);
        if (attached) {
            wm.removeViewImmediate(view);
            attached = false;
        }
    }

    private void ensureView() {
        if (view != null) return;
        int pad = dp(16);
        view = new LinearLayout(context);
        view.setOrientation(LinearLayout.VERTICAL);
        view.setPadding(pad, pad, pad, pad);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xD0202020);
        bg.setCornerRadius(dp(12));
        view.setBackground(bg);

        label = new TextView(context);
        label.setTextColor(0xFFFFFFFF);
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        view.addView(label);

        bar = new ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(320), dp(12));
        lp.topMargin = dp(8);
        view.addView(bar, lp);
    }

    private WindowManager.LayoutParams layoutParams() {
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.END;
        lp.x = dp(48);
        lp.y = dp(48);
        return lp;
    }

    private int dp(int v) {
        return Math.round(v * context.getResources().getDisplayMetrics().density);
    }
}
