package org.easytv.app;

import android.app.Activity;
import android.content.SharedPreferences;
import android.graphics.Color;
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
import android.widget.LinearLayout;
import android.widget.ProgressBar;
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
    private MpvPlayer mp;               // mpv (the VyseTV engine); ExoPlayer only if mpv can't run here
    private FrameLayout root;
    private LinearLayout bar;
    private ProgressBar prog;
    private TextView timeView, stateView;
    private int drops;
    private TextView msg;
    private SharedPreferences resume;
    private int id;
    private boolean episode;
    private String key;
    private final Handler h = new Handler(Looper.getMainLooper());

    // ---- phone touch: tap top-left/top-right = back/forward 30 s, tap bottom half (or hold) = controls,
    //      slide sideways anywhere = seek
    private TextView seekLabel;
    private float downX, downY;
    private long downAt, slideFrom, slideTo;
    private boolean sliding, held, touchTracking;
    private final Runnable hideSeekLabel = () -> seekLabel.setVisibility(View.GONE);
    private final Runnable holdForControls = () -> { held = true; showControls(); };

    private long posMs() { return mp != null ? mp.positionMs() : player != null ? player.getCurrentPosition() : 0; }

    private long durMs() {
        if (mp != null) return mp.durationMs();
        if (player != null) { long d = player.getDuration(); return d > 0 ? d : 0; }
        return 0;
    }

    private void seekToMs(long ms) {
        long d = durMs();
        long t = Math.max(0, d > 0 ? Math.min(ms, d - 1000) : ms);
        if (mp != null) mp.seekTo(t / 1000);
        else if (player != null) player.seekTo(t);
    }

    private boolean controlsShowing() {
        if (mp != null) return bar.getVisibility() == View.VISIBLE;
        return pv.isControllerFullyVisible();
    }

    private void showControls() {
        if (mp != null) showBar(); else pv.showController();
    }

    private void flashLabel(String text, long ms) {
        seekLabel.setText(text);
        seekLabel.setVisibility(View.VISIBLE);
        h.removeCallbacks(hideSeekLabel);
        if (ms > 0) h.postDelayed(hideSeekLabel, ms);
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent e) {
        // with the controls showing, touches work them as normal
        boolean panelUp = (syncPanel != null && syncPanel.getVisibility() == View.VISIBLE)
                || (sizePanel != null && sizePanel.getVisibility() == View.VISIBLE);
        if ((mp == null && player == null) || (!touchTracking && (controlsShowing() || panelUp) && e.getActionMasked() == MotionEvent.ACTION_DOWN))
            return super.dispatchTouchEvent(e);
        if (!touchTracking && e.getActionMasked() != MotionEvent.ACTION_DOWN) return super.dispatchTouchEvent(e);
        float density = getResources().getDisplayMetrics().density;
        int width = root.getWidth() > 0 ? root.getWidth() : getResources().getDisplayMetrics().widthPixels;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                touchTracking = true;
                downX = e.getX();
                downY = e.getY();
                downAt = System.currentTimeMillis();
                sliding = false;
                held = false;
                slideFrom = posMs();
                h.postDelayed(holdForControls, 600);
                return true;
            case MotionEvent.ACTION_MOVE: {
                float dx = e.getX() - downX, dy = e.getY() - downY;
                if (!sliding && Math.abs(dx) > 24 * density && Math.abs(dx) > Math.abs(dy) * 1.2f && !held) {
                    sliding = true;
                    h.removeCallbacks(holdForControls);
                }
                if (Math.hypot(dx, dy) > 12 * density) h.removeCallbacks(holdForControls);
                if (sliding) {
                    // a full swipe across the screen moves 5 minutes
                    slideTo = Math.max(0, slideFrom + (long) (dx / width * 300_000));
                    long d = durMs();
                    if (d > 0) slideTo = Math.min(slideTo, d - 1000);
                    long diff = slideTo - slideFrom;
                    flashLabel((diff >= 0 ? "▶▶  " : "◀◀  ") + fmt(slideTo) + "\n" + (diff >= 0 ? "+" : "−") + fmt(Math.abs(diff)), 0);
                }
                return true;
            }
            case MotionEvent.ACTION_UP: {
                touchTracking = false;
                h.removeCallbacks(holdForControls);
                if (sliding) {
                    seekToMs(slideTo);
                    h.postDelayed(hideSeekLabel, 700);
                } else if (!held && System.currentTimeMillis() - downAt < 400) {
                    int height = root.getHeight() > 0 ? root.getHeight() : getResources().getDisplayMetrics().heightPixels;
                    if (e.getY() > height / 2f) { showControls(); return true; }   // bottom half: the controls
                    boolean forward = e.getX() > width / 2f;
                    seekToMs(posMs() + (forward ? 30_000 : -30_000));
                    flashLabel(forward ? "+30 s  ▶▶" : "◀◀  −30 s", 800);
                }
                return true;
            }
            case MotionEvent.ACTION_CANCEL:
                touchTracking = false;
                h.removeCallbacks(holdForControls);
                if (sliding) h.post(hideSeekLabel);
                return true;
            default:
                return true;
        }
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        resume = getSharedPreferences("resume", MODE_PRIVATE);
        id = getIntent().getIntExtra("id", 0);
        episode = getIntent().getBooleanExtra("episode", false);
        key = (episode ? "ep" : "") + id;

        root = new FrameLayout(this);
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

        // the simple control bar used with mpv: title, progress and time
        bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.VERTICAL);
        bar.setBackgroundColor(0xCC000000);
        bar.setPadding(64, 28, 64, 36);
        TextView t = new TextView(this);
        t.setTextColor(Color.WHITE);
        t.setTextSize(24);
        t.setText(getIntent().getStringExtra("title"));
        bar.addView(t);
        prog = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        prog.setMax(1000);
        prog.setPadding(0, 18, 0, 10);
        bar.addView(prog, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout row = new LinearLayout(this);
        stateView = new TextView(this);
        stateView.setTextColor(Color.WHITE);
        stateView.setTextSize(20);
        row.addView(stateView, new LinearLayout.LayoutParams(0, -2, 1));
        timeView = new TextView(this);
        timeView.setTextColor(0xFFDDDDDD);
        timeView.setTextSize(20);
        row.addView(timeView);
        bar.addView(row);
        TextView help = new TextView(this);
        help.setTextColor(0xFFAAAAAA);
        help.setTextSize(16);
        help.setText("OK pause / play   ◀ back 10 s   ▶ forward 30 s   ▼ subtitles (download, timing)");
        help.setPadding(0, 10, 0, 0);
        android.app.UiModeManager um = (android.app.UiModeManager) getSystemService(UI_MODE_SERVICE);
        boolean tv = um != null && um.getCurrentModeType() == android.content.res.Configuration.UI_MODE_TYPE_TELEVISION;
        if (tv) bar.addView(help);
        else {
            // phone: real buttons to tap instead of remote-control hints
            LinearLayout btns = new LinearLayout(this);
            btns.setOrientation(LinearLayout.HORIZONTAL);
            btns.setPadding(0, 18, 0, 0);
            pauseBtn = barButton("⏸  Pause", v -> { if (mp != null) mp.togglePause(); h.postDelayed(this::syncPauseBtn, 250); showBar(); });
            btns.addView(pauseBtn, barParams());
            btns.addView(barButton("◀◀  10 s", v -> { if (mp != null) mp.seekBy(-10); showBar(); }), barParams());
            btns.addView(barButton("30 s  ▶▶", v -> { if (mp != null) mp.seekBy(30); showBar(); }), barParams());
            btns.addView(barButton("CC  Subtitles", v -> subtitleMenu()), barParams());
            bar.addView(btns);
        }
        bar.setVisibility(View.GONE);
        root.addView(bar, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        root.setOnClickListener(v -> { if (mp != null) { mp.togglePause(); showBar(); } });

        // big "+30s" / "1:02:10" label for touch seeking on phones
        seekLabel = new TextView(this);
        seekLabel.setTextSize(30);
        seekLabel.setTextColor(Color.WHITE);
        seekLabel.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        seekLabel.setGravity(Gravity.CENTER);
        android.graphics.drawable.GradientDrawable sg = new android.graphics.drawable.GradientDrawable();
        sg.setColor(0xB3000000);
        sg.setCornerRadius(40);
        seekLabel.setBackground(sg);
        seekLabel.setPadding(48, 20, 48, 20);
        seekLabel.setVisibility(View.GONE);
        root.addView(seekLabel, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        setContentView(root);
    }

    @Override
    protected void onStart() {
        super.onStart();
        hideBars();
        // first time on a phone: say how the touch controls work
        SharedPreferences tips = getSharedPreferences("tips", MODE_PRIVATE);
        if (getPackageManager().hasSystemFeature("android.hardware.touchscreen") && !tips.getBoolean("touchSeek2", false)) {
            tips.edit().putBoolean("touchSeek2", true).apply();
            android.widget.Toast.makeText(this, "Top half: tap left or right to skip 30 seconds.\nBottom half: tap for pause and subtitles.\nSlide sideways to move through the film.", android.widget.Toast.LENGTH_LONG).show();
        }
        if (startMpv()) return;
        pv.setVisibility(View.VISIBLE);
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
        h.removeCallbacks(tick);
        h.removeCallbacks(hideBar);
        if (mp != null) {
            savePosition(mp.positionMs(), mp.durationMs());
            mp.release();
            root.removeView(mp.view);
            mp = null;
        }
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
        if (sizePanel != null && sizePanel.getVisibility() == View.VISIBLE) {
            if (e.getAction() != KeyEvent.ACTION_DOWN) return true;
            switch (e.getKeyCode()) {
                case KeyEvent.KEYCODE_DPAD_LEFT: case KeyEvent.KEYCODE_DPAD_DOWN: resize(-0.1); break;
                case KeyEvent.KEYCODE_DPAD_RIGHT: case KeyEvent.KEYCODE_DPAD_UP: resize(0.1); break;
                case KeyEvent.KEYCODE_BACK: case KeyEvent.KEYCODE_DPAD_CENTER: case KeyEvent.KEYCODE_ENTER:
                    sizePanel.setVisibility(View.GONE); break;
                default: break;
            }
            return true;
        }
        if (syncPanel != null && syncPanel.getVisibility() == View.VISIBLE) {
            if (e.getAction() != KeyEvent.ACTION_DOWN) return true;
            switch (e.getKeyCode()) {
                case KeyEvent.KEYCODE_DPAD_LEFT: nudge(-0.5); break;
                case KeyEvent.KEYCODE_DPAD_RIGHT: nudge(0.5); break;
                case KeyEvent.KEYCODE_DPAD_UP: nudge(0.1); break;
                case KeyEvent.KEYCODE_DPAD_DOWN: nudge(-0.1); break;
                case KeyEvent.KEYCODE_BACK: case KeyEvent.KEYCODE_DPAD_CENTER: case KeyEvent.KEYCODE_ENTER:
                    syncPanel.setVisibility(View.GONE); break;
                default: break;
            }
            return true;
        }
        if (e.getKeyCode() == KeyEvent.KEYCODE_BACK) return super.dispatchKeyEvent(e);
        if (mp != null) {
            if (e.getAction() != KeyEvent.ACTION_DOWN) return true;
            switch (e.getKeyCode()) {
                case KeyEvent.KEYCODE_DPAD_CENTER: case KeyEvent.KEYCODE_ENTER: case KeyEvent.KEYCODE_SPACE:
                case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE: case KeyEvent.KEYCODE_MEDIA_PLAY: case KeyEvent.KEYCODE_MEDIA_PAUSE:
                    if (e.getRepeatCount() == 0) mp.togglePause();
                    break;
                case KeyEvent.KEYCODE_DPAD_LEFT: case KeyEvent.KEYCODE_MEDIA_REWIND:
                    mp.seekBy(-10); break;
                case KeyEvent.KEYCODE_DPAD_RIGHT: case KeyEvent.KEYCODE_MEDIA_FAST_FORWARD:
                    mp.seekBy(30); break;
                case KeyEvent.KEYCODE_DPAD_DOWN: case KeyEvent.KEYCODE_CAPTIONS:
                    if (e.getRepeatCount() == 0) subtitleMenu();
                    return true;
                default: return super.dispatchKeyEvent(e);
            }
            showBar();
            return true;
        }
        return pv.dispatchKeyEvent(e) || super.dispatchKeyEvent(e);
    }

    // ---------- mpv ----------

    private boolean startMpv() {
        MpvPlayer m = new MpvPlayer(this, false, new MpvPlayer.Listener() {
            @Override public void onPlaying() { msg.setVisibility(View.GONE); loadSavedSubtitles(); }
            @Override public void onBuffering(boolean on) {
                if (on) { msg.setText("Loading…"); msg.setVisibility(View.VISIBLE); } else msg.setVisibility(View.GONE);
            }
            @Override public void onEnded() {
                long pos = mp == null ? 0 : mp.positionMs(), dur = mp == null ? 0 : mp.durationMs();
                // stopped well before the end: the connection dropped, so carry on from where it was
                if (mp != null && dur > 0 && pos < dur - 120_000 && drops++ < 5) { mp.resumeAt(pos / 1000); return; }
                resume.edit().remove(key).apply();
                setResult(RESULT_OK, new android.content.Intent().putExtra("ended", true));
                finish();
            }
            @Override public void onError() {
                msg.setText("Sorry, this film won't play right now.");
                msg.setVisibility(View.VISIBLE);
                h.postDelayed(MoviePlayerActivity.this::finish, 3500);
            }
        });
        if (!m.start()) return false;
        mp = m;
        pv.setVisibility(View.GONE);
        root.addView(m.view, 0, new FrameLayout.LayoutParams(-1, -1));
        Store st = new Store(this);
        String ext = getIntent().getStringExtra("ext");
        long at = resume.getLong(key, 0);
        m.play(episode ? Xtream.episodeUrl(st, id, ext) : Xtream.movieUrl(st, id, ext), at / 1000);
        h.post(tick);
        showBar();
        return true;
    }

    private final Runnable hideBar = () -> bar.setVisibility(View.GONE);

    // ================= subtitles: download, choose, sync =================

    private LinearLayout syncPanel;
    private TextView syncText;
    private boolean subsLoaded;
    private final java.util.concurrent.ExecutorService subBg = java.util.concurrent.Executors.newSingleThreadExecutor();

    private java.io.File subFile() { return new java.io.File(new java.io.File(getFilesDir(), "subs"), key + ".srt"); }

    private double savedDelay() { return Subs.prefs(this).getFloat("delay_" + key, 0f); }

    /** A downloaded subtitle file comes back automatically, with its timing, next time this is played. */
    private void loadSavedSubtitles() {
        if (mp != null) mp.setSubScale(subScale());
        if (subsLoaded || mp == null) return;
        subsLoaded = true;
        java.io.File f = subFile();
        if (!f.exists()) return;
        mp.addSubtitle(f.getAbsolutePath());
        mp.setSubDelay(savedDelay());
    }

    private void note(String text, long ms) {
        msg.setText(text);
        msg.setVisibility(View.VISIBLE);
        h.removeCallbacks(hideMsg);
        if (ms > 0) h.postDelayed(hideMsg, ms);
    }

    private final Runnable hideMsg = () -> msg.setVisibility(View.GONE);

    private void subtitleMenu() {
        if (mp == null) { note("Subtitles need the main player, which isn't available on this device.", 3000); return; }
        String[] items = {
                "⬇   Download subtitles",
                "⏱   Adjust timing (if they're out of sync)",
                "Aa   Subtitle size (bigger or smaller)",
                "⇄   Next subtitle track",
                "✕   Subtitles off"};
        new android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Subtitles")
                .setItems(items, (d, w) -> {
                    if (w == 0) findSubtitles();
                    else if (w == 1) openSync();
                    else if (w == 2) openSize();
                    else if (w == 3) {
                        mp.cycleSubtitles();
                        h.postDelayed(() -> { if (mp != null) note(mp.subtitleName(), 2000); }, 300);
                    } else { mp.subtitlesOff(); note("Subtitles off", 1500); }
                })
                .show();
    }

    private void findSubtitles() {
        if (!Subs.configured(this)) {
            new android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                    .setTitle("Subtitle downloads aren't set up")
                    .setMessage("Get a free API key at opensubtitles.com (sign in, then go to API Consumers and create one), "
                            + "and enter it in NikiTV's setup screen. Adding your OpenSubtitles username and password there gives more downloads a day.")
                    .setPositiveButton("OK", null)
                    .show();
            return;
        }
        String q;
        int year = 0, season = getIntent().getIntExtra("season", 0), ep = getIntent().getIntExtra("epnum", 0);
        if (episode) {
            q = getIntent().getStringExtra("subTitle");
            if (q == null) q = String.valueOf(getIntent().getStringExtra("title")).split("\n")[0];
            if (season <= 0) season = 1;
        } else {
            q = String.valueOf(getIntent().getStringExtra("title")).split("\n")[0];
            java.util.regex.Matcher ym = java.util.regex.Pattern.compile("[\\(\\[\\-–]\\s*((?:19|20)\\d{2})\\s*[\\)\\]]?\\s*$").matcher(q);
            if (ym.find()) { year = Integer.parseInt(ym.group(1)); q = q.substring(0, ym.start()).trim(); }
            season = 0;
        }
        final String query = q.replaceAll("[\\[\\(].*?[\\]\\)]", " ").replaceAll("\\s+", " ").trim();
        final int fy = year, fs = season, fe = ep;
        note("Looking for subtitles…", 0);
        subBg.execute(() -> {
            try {
                java.util.List<Subs.Result> found = Subs.search(this, query, fy, fs, fe);
                h.post(() -> {
                    msg.setVisibility(View.GONE);
                    if (found.isEmpty()) { note("No subtitles found for \"" + query + "\"", 3500); return; }
                    String[] labels = new String[found.size()];
                    for (int i = 0; i < labels.length; i++) labels[i] = found.get(i).label;
                    new android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                            .setTitle("Choose subtitles (most popular first)")
                            .setItems(labels, (d, w) -> fetchSubtitles(found.get(w)))
                            .setNegativeButton("Cancel", null)
                            .show();
                });
            } catch (Exception ex) {
                h.post(() -> note(ex.getMessage() == null ? "Couldn't search for subtitles" : ex.getMessage(), 4000));
            }
        });
    }

    private void fetchSubtitles(Subs.Result r) {
        note("Downloading subtitles…", 0);
        subBg.execute(() -> {
            try {
                java.io.File f = subFile();
                int left = Subs.download(this, r.fileId, f);
                h.post(() -> {
                    if (mp == null) return;
                    Subs.prefs(this).edit().putFloat("delay_" + key, 0f).apply();
                    mp.addSubtitle(f.getAbsolutePath());
                    mp.setSubDelay(0);
                    subsLoaded = true;
                    note("Subtitles on" + (left >= 0 ? "  (" + left + " downloads left today)" : "")
                            + "\nOut of sync? Open Subtitles → Adjust timing", 4500);
                });
            } catch (Exception ex) {
                h.post(() -> note(ex.getMessage() == null ? "Couldn't download the subtitles" : ex.getMessage(), 4000));
            }
        });
    }

    // ---- subtitle size: one setting for everything she watches

    private LinearLayout sizePanel;
    private TextView sizeText;

    private double subScale() { return Subs.prefs(this).getFloat("scale", 1f); }

    private void resize(double step) {
        double sc = Math.max(0.5, Math.min(3.0, Math.round((subScale() + step) * 10) / 10.0));
        Subs.prefs(this).edit().putFloat("scale", (float) sc).apply();
        if (mp != null) mp.setSubScale(sc);
        updateSizeText();
    }

    private void updateSizeText() {
        boolean tv = getPackageManager().hasSystemFeature("android.software.leanback");
        sizeText.setText("Subtitle size: " + Math.round(subScale() * 100) + "%" + (tv ? "\n◀ smaller     ▶ bigger     OK  done" : ""));
    }

    private void openSize() {
        if (sizePanel == null) {
            float dpx = getResources().getDisplayMetrics().density;
            sizePanel = new LinearLayout(this);
            sizePanel.setOrientation(LinearLayout.VERTICAL);
            sizePanel.setGravity(Gravity.CENTER_HORIZONTAL);
            android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
            g.setColor(0xE6111111);
            g.setCornerRadius(24 * dpx);
            sizePanel.setBackground(g);
            sizePanel.setPadding((int) (24 * dpx), (int) (14 * dpx), (int) (24 * dpx), (int) (14 * dpx));
            sizeText = new TextView(this);
            sizeText.setTextColor(Color.WHITE);
            sizeText.setTextSize(19);
            sizeText.setGravity(Gravity.CENTER);
            sizePanel.addView(sizeText);
            if (!getPackageManager().hasSystemFeature("android.software.leanback")) {
                LinearLayout row = new LinearLayout(this);
                row.setPadding(0, (int) (10 * dpx), 0, 0);
                String[] labels = {"A−  Smaller", "A+  Bigger", "Normal", "Done"};
                for (int i = 0; i < labels.length; i++) {
                    final int which = i;
                    TextView b = barButton(labels[i], v -> {
                        if (which == 0) resize(-0.1);
                        else if (which == 1) resize(0.1);
                        else if (which == 2) resize(1.0 - subScale());
                        else sizePanel.setVisibility(View.GONE);
                    });
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams((int) (110 * dpx), (int) (44 * dpx));
                    lp.setMargins((int) (4 * dpx), 0, (int) (4 * dpx), 0);
                    row.addView(b, lp);
                }
                sizePanel.addView(row);
            }
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
            lp.topMargin = (int) (24 * dpx);
            root.addView(sizePanel, lp);
        }
        if (syncPanel != null) syncPanel.setVisibility(View.GONE);
        updateSizeText();
        sizePanel.setVisibility(View.VISIBLE);
    }

    /** The timing panel: subtitles earlier or later, in half-second (or tenth-of-a-second) steps. */
    private void openSync() {
        if (syncPanel == null) buildSyncPanel();
        updateSyncText();
        syncPanel.setVisibility(View.VISIBLE);
    }

    private void nudge(double secs) {
        double d = Math.round((savedDelay() + secs) * 10) / 10.0;
        Subs.prefs(this).edit().putFloat("delay_" + key, (float) d).apply();
        if (mp != null) mp.setSubDelay(d);
        updateSyncText();
    }

    private void updateSyncText() {
        double d = savedDelay();
        String when = Math.abs(d) < 0.05 ? "as downloaded" : (d < 0 ? String.format(java.util.Locale.UK, "%.1f s earlier", -d) : String.format(java.util.Locale.UK, "%.1f s later", d));
        boolean tv = getPackageManager().hasSystemFeature("android.software.leanback");
        syncText.setText("Subtitle timing: " + when + (tv ? "\n◀ ▶  half a second     ▲ ▼  a tenth     OK  done" : ""));
    }

    private void buildSyncPanel() {
        float dpx = getResources().getDisplayMetrics().density;
        syncPanel = new LinearLayout(this);
        syncPanel.setOrientation(LinearLayout.VERTICAL);
        syncPanel.setGravity(Gravity.CENTER_HORIZONTAL);
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
        g.setColor(0xE6111111);
        g.setCornerRadius(24 * dpx);
        syncPanel.setBackground(g);
        syncPanel.setPadding((int) (24 * dpx), (int) (14 * dpx), (int) (24 * dpx), (int) (14 * dpx));
        syncText = new TextView(this);
        syncText.setTextColor(Color.WHITE);
        syncText.setTextSize(19);
        syncText.setGravity(Gravity.CENTER);
        syncPanel.addView(syncText);
        if (!getPackageManager().hasSystemFeature("android.software.leanback")) {
            LinearLayout row = new LinearLayout(this);
            row.setPadding(0, (int) (10 * dpx), 0, 0);
            String[] labels = {"◀◀ 0.5 s", "◀ 0.1 s", "0.1 s ▶", "0.5 s ▶▶", "Done"};
            double[] steps = {-0.5, -0.1, 0.1, 0.5, 0};
            for (int i = 0; i < labels.length; i++) {
                final double st = steps[i];
                TextView b = barButton(labels[i], v -> { if (st == 0) syncPanel.setVisibility(View.GONE); else nudge(st); });
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams((int) (92 * dpx), (int) (44 * dpx));
                lp.setMargins((int) (4 * dpx), 0, (int) (4 * dpx), 0);
                row.addView(b, lp);
            }
            syncPanel.addView(row);
            TextView tip = new TextView(this);
            tip.setText("◀ = subtitles sooner    ▶ = subtitles later");
            tip.setTextColor(0xFFAAAAAA);
            tip.setTextSize(13);
            tip.setPadding(0, (int) (8 * dpx), 0, 0);
            syncPanel.addView(tip);
        }
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        lp.topMargin = (int) (24 * dpx);
        root.addView(syncPanel, lp);
        syncPanel.setVisibility(View.GONE);
    }
    private TextView pauseBtn;

    private TextView barButton(String label, View.OnClickListener click) {
        TextView b = new TextView(this);
        b.setText(label);
        b.setTextSize(17);
        b.setTextColor(Color.WHITE);
        b.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        b.setGravity(Gravity.CENTER);
        b.setSingleLine(true);
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
        g.setColor(0xFF2D2D2D);
        g.setCornerRadius(60);
        b.setBackground(g);
        b.setClickable(true);
        b.setOnClickListener(click);
        return b;
    }

    private LinearLayout.LayoutParams barParams() {
        float d = getResources().getDisplayMetrics().density;
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, (int) (48 * d), 1);
        lp.setMargins(0, 0, (int) (12 * d), 0);
        return lp;
    }

    private void syncPauseBtn() {
        if (pauseBtn != null && mp != null) pauseBtn.setText(mp.isPaused() ? "▶  Play" : "⏸  Pause");
    }

    private void showBar() {
        bar.setVisibility(View.VISIBLE);
        h.removeCallbacks(hideBar);
        if (mp == null || !mp.isPaused()) h.postDelayed(hideBar, 4000);
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (mp == null) return;
            long pos = mp.positionMs(), dur = mp.durationMs();
            prog.setProgress(dur > 0 ? (int) (pos * 1000 / dur) : 0);
            timeView.setText(fmt(pos) + (dur > 0 ? " / " + fmt(dur) : ""));
            stateView.setText(mp.isPaused() ? "⏸ Paused" : "▶ Playing");
            syncPauseBtn();
            if (mp.isPaused() && bar.getVisibility() != View.VISIBLE) showBar();
            h.postDelayed(this, 500);
        }
    };

    private static String fmt(long ms) {
        long s = ms / 1000, hh = s / 3600, mm = (s / 60) % 60, ss = s % 60;
        return hh > 0 ? String.format(java.util.Locale.UK, "%d:%02d:%02d", hh, mm, ss) : String.format(java.util.Locale.UK, "%d:%02d", mm, ss);
    }

    private void savePosition(long pos, long dur) {
        SharedPreferences.Editor e = resume.edit();
        // remember where she was, unless it's barely started or nearly finished
        if (pos > 60_000 && (dur <= 0 || pos < dur - 5 * 60_000)) e.putLong(key, pos);
        else if (dur > 0 && pos >= dur - 5 * 60_000) e.remove(key);
        e.apply();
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
