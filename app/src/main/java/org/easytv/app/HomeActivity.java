package org.easytv.app;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * The first thing she sees: two big tiles. Live TV opens channel 1; Movies opens every film in the
 * IPTV account. BACK here closes the app.
 */
public class HomeActivity extends Activity {
    private LinearLayout live, movies, seriesTile;
    private TextView clock;
    private final Handler h = new Handler(Looper.getMainLooper());
    private final SimpleDateFormat fmt = new SimpleDateFormat("EEEE d MMMM   HH:mm", Locale.UK);
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            clock.setText(fmt.format(new Date()));
            h.postDelayed(this, 20_000);
        }
    };

    private int dp(float v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF140E08);

        TextView title = new TextView(this);
        title.setText("NikiTV");
        title.setTextSize(30);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(0xFFEF9F27);
        FrameLayout.LayoutParams tlp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START);
        tlp.setMargins(dp(48), dp(32), 0, 0);
        root.addView(title, tlp);

        clock = new TextView(this);
        clock.setTextSize(22);
        clock.setTextColor(0xFFD6CBB8);
        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END);
        clp.setMargins(0, dp(38), dp(48), 0);
        root.addView(clock, clp);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER);
        live = tile("📺", "Live TV", 0xFFC2410C, () -> startActivity(new Intent(this, MainActivity.class)));
        movies = tile("🎬", "Movies", 0xFF6D28D9, () -> startActivity(new Intent(this, MoviesActivity.class).putExtra("kind", "movie")));
        seriesTile = tile("🍿", "TV Series", 0xFF0F766E, () -> startActivity(new Intent(this, MoviesActivity.class).putExtra("kind", "series")));
        int w = Math.min(dp(330), (int) (getResources().getDisplayMetrics().widthPixels * 0.27f));
        int ht = Math.min(dp(300), (int) (getResources().getDisplayMetrics().heightPixels * 0.5f));
        LinearLayout.LayoutParams l1 = new LinearLayout.LayoutParams(w, ht);
        l1.setMargins(dp(24), 0, dp(24), 0);
        LinearLayout.LayoutParams l2 = new LinearLayout.LayoutParams(w, ht);
        l2.setMargins(dp(24), 0, dp(24), 0);
        row.addView(live, l1);
        row.addView(movies, l2);
        LinearLayout.LayoutParams l3 = new LinearLayout.LayoutParams(w, ht);
        l3.setMargins(dp(24), 0, dp(24), 0);
        row.addView(seriesTile, l3);
        live.setNextFocusRightId(movies.getId());
        movies.setNextFocusLeftId(live.getId());
        movies.setNextFocusRightId(seriesTile.getId());
        seriesTile.setNextFocusLeftId(movies.getId());
        root.addView(row, new FrameLayout.LayoutParams(-1, -1));

        setContentView(root);
    }

    private LinearLayout tile(String icon, String label, int color, Runnable open) {
        LinearLayout t = new LinearLayout(this);
        t.setId(View.generateViewId());
        t.setOrientation(LinearLayout.VERTICAL);
        t.setGravity(Gravity.CENTER);
        t.setFocusable(true);
        t.setFocusableInTouchMode(false);
        t.setClickable(true);
        TextView i = new TextView(this);
        i.setText(icon);
        i.setTextSize(78);
        i.setGravity(Gravity.CENTER);
        TextView l = new TextView(this);
        l.setText(label);
        l.setTextSize(34);
        l.setTypeface(Typeface.DEFAULT_BOLD);
        l.setTextColor(Color.WHITE);
        l.setGravity(Gravity.CENTER);
        l.setPadding(0, dp(12), 0, 0);
        t.addView(i);
        t.addView(l);
        style(t, color, false);
        t.setOnFocusChangeListener((v, has) -> {
            style(t, color, has);
            v.animate().scaleX(has ? 1.08f : 1f).scaleY(has ? 1.08f : 1f).setDuration(140).start();
        });
        t.setOnClickListener(v -> open.run());
        return t;
    }

    private void style(LinearLayout t, int color, boolean focused) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(28));
        if (focused) g.setStroke(dp(6), Color.WHITE);
        t.setBackground(g);
        t.setAlpha(focused ? 1f : 0.8f);
    }

    @Override
    protected void onResume() {
        super.onResume();
        hideBars();
        if (!new Store(this).configured()) { startActivity(new Intent(this, SetupActivity.class)); return; }
        if (!live.hasFocus() && !movies.hasFocus() && !seriesTile.hasFocus()) live.requestFocus();
        h.post(tick);
        Updater.check(this, false);
    }

    @Override
    protected void onPause() {
        super.onPause();
        h.removeCallbacks(tick);
    }

    @Override
    public boolean onKeyUp(int k, KeyEvent e) {
        if (k == KeyEvent.KEYCODE_BACK) { finish(); return true; }
        return super.onKeyUp(k, e);
    }

    @Override
    public boolean onKeyDown(int k, KeyEvent e) {
        if (k == KeyEvent.KEYCODE_BACK) return true;   // close on release, so a held BACK doesn't skip anything
        return super.onKeyDown(k, e);
    }

    @SuppressWarnings("deprecation")
    private void hideBars() {
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController c = getWindow().getInsetsController();
            if (c != null) {
                c.hide(WindowInsets.Type.systemBars());
                c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } else {
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION);
        }
    }
}
