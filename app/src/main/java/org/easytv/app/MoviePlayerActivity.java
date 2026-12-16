package org.easytv.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.TrackSelectionParameters;
import androidx.media3.common.Tracks;
import androidx.media3.datasource.DefaultDataSource;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.ui.PlayerView;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Plays one film or episode with the usual controls (OK pauses, ◀ ▶ skip). Picks up where she
 * left off, shows when it will end, remembers subtitles, and pauses to ask "Still watching?"
 * after 4 hours without a button press. BACK goes back.
 */
public class MoviePlayerActivity extends Activity {
    static final long STILL_WATCHING_MS = 4 * 3600_000L;

    private ExoPlayer player;
    private PlayerView pv;
    private TextView msg, endsAt;
    private SharedPreferences resume, settings;
    private int id;
    private boolean episode, asking;
    private String key;
    private long lastInput = System.currentTimeMillis();
    private final Handler h = new Handler(Looper.getMainLooper());
    private final SimpleDateFormat hhmm = new SimpleDateFormat("HH:mm", Locale.UK);

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            updateEndsAt();
            if (player != null && player.isPlaying() && !asking && System.currentTimeMillis() - lastInput > STILL_WATCHING_MS) askStillWatching();
            h.postDelayed(this, 15_000);
        }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        resume = getSharedPreferences("resume", MODE_PRIVATE);
        settings = getSharedPreferences("player", MODE_PRIVATE);
        id = getIntent().getIntExtra("id", 0);
        episode = getIntent().getBooleanExtra("episode", false);
        key = (episode ? "ep" : "") + id;

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        pv = new PlayerView(this);
        pv.setUseController(true);
        pv.setControllerShowTimeoutMs(4000);
        pv.setControllerAutoShow(true);
        pv.setShowNextButton(false);
        pv.setShowPreviousButton(false);
        pv.setShowShuffleButton(false);
        pv.setShowSubtitleButton(true);
        pv.setKeepScreenOn(true);
        root.addView(pv, new FrameLayout.LayoutParams(-1, -1));

        // "Ends at 21:45", top right, while the controls are showing
        endsAt = new TextView(this);
        endsAt.setTextSize(20);
        endsAt.setTypeface(Typeface.DEFAULT_BOLD);
        endsAt.setTextColor(Color.WHITE);
        endsAt.setPadding(dp(18), dp(8), dp(18), dp(8));
        GradientDrawable eg = new GradientDrawable();
        eg.setColor(0xB3000000);
        eg.setCornerRadius(dp(18));
        endsAt.setBackground(eg);
        endsAt.setVisibility(View.GONE);
        FrameLayout.LayoutParams elp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END);
        elp.setMargins(0, dp(28), dp(36), 0);
        root.addView(endsAt, elp);
        pv.setControllerVisibilityListener((PlayerView.ControllerVisibilityListener) vis -> {
            updateEndsAt();
            endsAt.setVisibility(vis == View.VISIBLE && endsAt.length() > 0 ? View.VISIBLE : View.GONE);
        });

        msg = new TextView(this);
        msg.setTextSize(26);
        msg.setTextColor(Color.WHITE);
        msg.setGravity(Gravity.CENTER);
        msg.setBackgroundColor(0xCC000000);
        msg.setPadding(48, 32, 48, 32);
        msg.setText(getIntent().getStringExtra("title"));
        root.addView(msg, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        setContentView(root);
    }

    private int dp(float v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    @Override
    protected void onStart() {
        super.onStart();
        hideBars();
        lastInput = System.currentTimeMillis();
        DefaultHttpDataSource.Factory http = new DefaultHttpDataSource.Factory()
                .setUserAgent(Xtream.UA)
                .setAllowCrossProtocolRedirects(true)
                .setConnectTimeoutMs(15000)
                .setReadTimeoutMs(30000);
        DefaultRenderersFactory rf = new DefaultRenderersFactory(this)
                .setEnableDecoderFallback(true)
                .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER);
        player = new ExoPlayer.Builder(this, rf)
                .setMediaSourceFactory(new DefaultMediaSourceFactory(new DefaultDataSource.Factory(this, http)))
                .setSeekBackIncrementMs(10_000)
                .setSeekForwardIncrementMs(30_000)
                .build();
        player.setAudioAttributes(AudioAttributes.DEFAULT, true);

        // subtitles: on if she had them on last time, in the same language
        TrackSelectionParameters.Builder tp = player.getTrackSelectionParameters().buildUpon().setPreferredAudioLanguage("en");
        if (settings.getBoolean("subs", false)) {
            tp.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                    .setPreferredTextLanguage(settings.getString("subsLang", "en"))
                    .setSelectUndeterminedTextLanguage(true);
        }
        player.setTrackSelectionParameters(tp.build());

        pv.setPlayer(player);
        player.addListener(new Player.Listener() {
            @Override public void onPlaybackStateChanged(int s) {
                if (s == Player.STATE_READY) { msg.setVisibility(View.GONE); updateEndsAt(); }
                if (s == Player.STATE_ENDED) {
                    resume.edit().remove(key).remove("t" + key).remove("d" + key).apply();
                    setResult(RESULT_OK, new Intent().putExtra("ended", true));
                    finish();
                }
            }

            @Override public void onTracksChanged(Tracks tracks) { rememberSubtitles(tracks); }

            @Override public void onPlayerError(PlaybackException e) {
                msg.setText("Sorry, this won't play right now.");
                msg.setVisibility(View.VISIBLE);
                h.postDelayed(MoviePlayerActivity.this::finish, 3500);
            }
        });
        Store st = new Store(this);
        String ext = getIntent().getStringExtra("ext");
        player.setMediaItem(MediaItem.fromUri(episode ? Xtream.episodeUrl(st, id, ext) : Xtream.movieUrl(st, id, ext)));
        long at = resume.getLong(key, 0);
        if (at > 0) player.seekTo(at);
        player.prepare();
        player.setPlayWhenReady(true);
        h.post(tick);
    }

    /** Remembers whether subtitles are on (and which language) for the next film or episode. */
    private void rememberSubtitles(Tracks tracks) {
        if (msg.getVisibility() == View.VISIBLE) return;   // still starting up: don't overwrite her choice
        boolean on = false, hasText = false;
        String lang = null;
        for (Tracks.Group g : tracks.getGroups()) {
            if (g.getType() != C.TRACK_TYPE_TEXT) continue;
            hasText = true;
            for (int i = 0; i < g.length; i++) {
                if (g.isTrackSelected(i)) { on = true; lang = g.getTrackFormat(i).language; }
            }
        }
        if (!hasText) return;   // nothing to choose from here, so keep her last choice
        SharedPreferences.Editor e = settings.edit().putBoolean("subs", on);
        if (on && lang != null && !lang.equals("und")) e.putString("subsLang", lang);
        e.apply();
    }

    private void updateEndsAt() {
        if (player == null || endsAt == null) return;
        long dur = player.getDuration(), pos = player.getCurrentPosition();
        if (dur == C.TIME_UNSET || dur <= 0) { endsAt.setText(""); endsAt.setVisibility(View.GONE); return; }
        long left = Math.max(0, dur - pos);
        endsAt.setText("Ends at " + hhmm.format(new Date(System.currentTimeMillis() + left)));
    }

    private void askStillWatching() {
        asking = true;
        player.pause();
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Are you still watching?")
                .setMessage("Paused after 4 hours without a button press.")
                .setPositiveButton("Keep watching", (d, w) -> { if (player != null) player.play(); })
                .setNegativeButton("Stop", (d, w) -> finish())
                .setOnDismissListener(d -> { asking = false; lastInput = System.currentTimeMillis(); })
                .show();
    }

    @Override
    protected void onStop() {
        super.onStop();
        h.removeCallbacks(tick);
        if (player != null) {
            long pos = player.getCurrentPosition(), dur = player.getDuration();
            SharedPreferences.Editor e = resume.edit();
            // remember where she was, unless it's barely started or nearly finished
            if (pos > 60_000 && (dur <= 0 || pos < dur - 5 * 60_000)) {
                e.putLong(key, pos).putLong("t" + key, System.currentTimeMillis());
                if (dur > 0) e.putLong("d" + key, dur);
            } else if (dur > 0 && pos >= dur - 5 * 60_000) e.remove(key).remove("t" + key).remove("d" + key);
            e.apply();
            player.release();
            player = null;
        }
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        lastInput = System.currentTimeMillis();
        if (e.getKeyCode() == KeyEvent.KEYCODE_BACK) return super.dispatchKeyEvent(e);
        return pv.dispatchKeyEvent(e) || super.dispatchKeyEvent(e);
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent e) {
        lastInput = System.currentTimeMillis();
        return super.dispatchTouchEvent(e);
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
