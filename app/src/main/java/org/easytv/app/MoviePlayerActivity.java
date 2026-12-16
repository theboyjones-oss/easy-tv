package org.easytv.app;

import android.app.Activity;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.media3.common.AudioAttributes;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.datasource.DefaultDataSource;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.ui.PlayerView;

/**
 * Plays one film with the usual controls (OK pauses, ◀ ▶ skip). Picks up where she left off.
 * BACK goes back to the film list.
 */
public class MoviePlayerActivity extends Activity {
    private ExoPlayer player;
    private PlayerView pv;
    private TextView msg;
    private SharedPreferences resume;
    private int id;
    private boolean episode;
    private String key;
    private final Handler h = new Handler(Looper.getMainLooper());

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        resume = getSharedPreferences("resume", MODE_PRIVATE);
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

    @Override
    protected void onStart() {
        super.onStart();
        hideBars();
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
        player.setTrackSelectionParameters(player.getTrackSelectionParameters().buildUpon().setPreferredAudioLanguage("en").build());
        pv.setPlayer(player);
        player.addListener(new Player.Listener() {
            @Override public void onPlaybackStateChanged(int s) {
                if (s == Player.STATE_READY) msg.setVisibility(View.GONE);
                if (s == Player.STATE_ENDED) {
                    resume.edit().remove(key).apply();
                    setResult(RESULT_OK, new android.content.Intent().putExtra("ended", true));
                    finish();
                }
            }

            @Override public void onPlayerError(PlaybackException e) {
                msg.setText("Sorry, this film won't play right now.");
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
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (player != null) {
            long pos = player.getCurrentPosition(), dur = player.getDuration();
            SharedPreferences.Editor e = resume.edit();
            // remember where she was, unless it's barely started or nearly finished
            if (pos > 60_000 && (dur <= 0 || pos < dur - 5 * 60_000)) e.putLong(key, pos);
            else if (dur > 0 && pos >= dur - 5 * 60_000) e.remove(key);
            e.apply();
            player.release();
            player = null;
        }
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        if (e.getKeyCode() == KeyEvent.KEYCODE_BACK) return super.dispatchKeyEvent(e);
        return pv.dispatchKeyEvent(e) || super.dispatchKeyEvent(e);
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
