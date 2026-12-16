package org.easytv.app;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.app.UiModeManager;
import android.content.res.Configuration;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import androidx.media3.common.AudioAttributes;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.datasource.DefaultDataSource;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.ui.AspectRatioFrameLayout;
import androidx.media3.ui.PlayerView;

import org.json.JSONArray;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The whole app as she sees it: live TV, full screen.
 *   ▲ / ▼ (or CH+ / CH-)  change channel
 *   OK or BACK            show the channel list; OK in the list watches that channel
 *   ◀ / ▶                 show what's on
 * On a phone: tap the picture for buttons, swipe up / down to change channel, tap a channel in the list.
 * Hidden: hold OK for 3 seconds in the channel list (or press ◀ five times there, or long-press
 * the "Channels" heading) for setup.
 */
public class MainActivity extends Activity {
    private static final int ACCENT = 0xFF60A5FA;
    private static final int SELECT = 0xFF2563EB;

    private Store store;
    private ExoPlayer player;
    private PlayerView pv;
    private final Handler h = new Handler(Looper.getMainLooper());
    private final ExecutorService bg = Executors.newSingleThreadExecutor();
    private final ExecutorService epgBg = Executors.newSingleThreadExecutor();

    private List<Channels.Ch> chans = new ArrayList<>();
    private int cur = -1, sel = 0, retries = 0;
    private boolean started, refreshing;

    private final Map<Integer, Xtream.Prog[]> epg = new HashMap<>();
    private final Map<Integer, Long> epgAt = new HashMap<>();
    private final Set<Integer> epgPending = new HashSet<>();

    private TextView status, numBox, bNum, bName, bNow, bNext;
    private ImageView bLogo;
    private LinearLayout banner, listPanel, controls;
    private TextView hint;
    private boolean isTv;
    private ListView list;
    private ChanAdapter adapter;

    private String digits = "";
    private boolean okLongFired;
    private int leftPresses;
    private long leftFirst;

    private final SimpleDateFormat hhmm = new SimpleDateFormat("HH:mm", Locale.UK);

    private final Runnable hideBanner = () -> banner.setVisibility(View.GONE);
    private final Runnable hideControls = () -> controls.setVisibility(View.GONE);
    private final Runnable closeListLater = this::closeList;
    private final Runnable showTuning = () -> showStatus("Tuning in…");
    private final Runnable playPending = () -> play(cur);
    private final Runnable commitDigits = this::commitDigits;
    private final Runnable hideNumBox = () -> numBox.setVisibility(View.GONE);

    // "Are you still watching?" after 4 hours without a button press
    private long lastInput = System.currentTimeMillis();
    private boolean asking;
    private final Runnable stillWatching = new Runnable() {
        @Override public void run() {
            if (player != null && player.isPlaying() && !asking
                    && System.currentTimeMillis() - lastInput > MoviePlayerActivity.STILL_WATCHING_MS) askStillWatching();
            h.postDelayed(this, 60_000);
        }
    };

    private void askStillWatching() {
        asking = true;
        if (player != null) player.stop();
        closeList();
        new android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Are you still watching?")
                .setMessage("Live TV paused after 4 hours without a button press.")
                .setPositiveButton("Keep watching", (d, w) -> play(cur))
                .setNegativeButton("Stop", (d, w) -> finish())
                .setOnDismissListener(d -> { asking = false; lastInput = System.currentTimeMillis(); })
                .show();
    }

    @Override
    public boolean dispatchTouchEvent(android.view.MotionEvent e) {
        lastInput = System.currentTimeMillis();
        return super.dispatchTouchEvent(e);
    }

    // ---------------------------------------------------------------- set-up

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        store = new Store(this);
        UiModeManager um = (UiModeManager) getSystemService(UI_MODE_SERVICE);
        isTv = um != null && um.getCurrentModeType() == Configuration.UI_MODE_TYPE_TELEVISION;
        buildUi();
    }

    @Override
    protected void onStart() {
        super.onStart();
        started = true;
        lastInput = System.currentTimeMillis();
        h.removeCallbacks(stillWatching);
        h.postDelayed(stillWatching, 60_000);
        hideSystemBars();
        if (!store.configured()) { openSetup(); return; }
        int lcn = 1;   // always open on channel 1 (BBC One), or the first channel if 1 isn't there
        cur = -1;
        chans = Channels.fromJson(store.lineup());
        adapter.notifyDataSetChanged();
        if (!chans.isEmpty()) { cur = indexOfLcn(lcn); play(cur); }
        else showStatus("Getting your channels…");
        refresh();
    }

    @Override
    protected void onStop() {
        super.onStop();
        started = false;
        h.removeCallbacks(playPending);
        h.removeCallbacks(stillWatching);
        if (player != null) { player.release(); player = null; }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        bg.shutdownNow();
        epgBg.shutdownNow();
    }

    private int dp(float v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private TextView text(float sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        return t;
    }

    private GradientDrawable rounded(int color, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radiusDp));
        return g;
    }

    private void buildUi() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);

        pv = new PlayerView(this);
        pv.setUseController(false);
        pv.setShutterBackgroundColor(Color.BLACK);
        pv.setKeepContentOnPlayerReset(true);
        pv.setResizeMode(AspectRatioFrameLayout.RESIZE_MODE_FIT);
        pv.setFocusable(false);
        root.addView(pv, new FrameLayout.LayoutParams(-1, -1));

        // touch: tap for buttons, swipe up / down to change channel
        View touch = new View(this);
        GestureDetector gd = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDown(MotionEvent e) { return true; }
            @Override public boolean onSingleTapConfirmed(MotionEvent e) {
                if (listOpen()) closeList();
                else if (controls.getVisibility() == View.VISIBLE) hideTouchControls();
                else showTouchControls();
                return true;
            }
            @Override public boolean onDoubleTap(MotionEvent e) { openList(); return true; }
            @Override public boolean onFling(MotionEvent a, MotionEvent b, float vx, float vy) {
                if (listOpen() || a == null) return false;
                float dy = b.getY() - a.getY(), dx = b.getX() - a.getX();
                if (Math.abs(dy) > dp(60) && Math.abs(dy) > Math.abs(dx) * 1.3f) { zap(dy < 0 ? 1 : -1); return true; }
                return false;
            }
        });
        touch.setOnTouchListener((v, e) -> gd.onTouchEvent(e));
        root.addView(touch, new FrameLayout.LayoutParams(-1, -1));

        // "Tuning in…" / problems, centre of the screen
        status = text(26, Color.WHITE, true);
        status.setSingleLine(false);
        status.setGravity(Gravity.CENTER);
        status.setBackground(rounded(0xD0000000, 18));
        status.setPadding(dp(32), dp(20), dp(32), dp(20));
        status.setVisibility(View.GONE);
        root.addView(status, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));

        // what's on, along the bottom
        banner = new LinearLayout(this);
        banner.setOrientation(LinearLayout.HORIZONTAL);
        banner.setGravity(Gravity.CENTER_VERTICAL);
        banner.setBackground(rounded(0xE6101418, 22));
        banner.setPadding(dp(28), dp(18), dp(28), dp(18));
        bNum = text(46, ACCENT, true);
        bNum.setMinWidth(dp(90));
        banner.addView(bNum);
        bLogo = new ImageView(this);
        bLogo.setScaleType(ImageView.ScaleType.FIT_CENTER);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(130), dp(74));
        lp.setMargins(dp(8), 0, dp(24), 0);
        banner.addView(bLogo, lp);
        LinearLayout bt = new LinearLayout(this);
        bt.setOrientation(LinearLayout.VERTICAL);
        bName = text(34, Color.WHITE, true);
        bNow = text(22, 0xFFE5E7EB, false);
        bNext = text(18, 0xFF9CA3AF, false);
        bt.addView(bName);
        bt.addView(bNow);
        bt.addView(bNext);
        banner.addView(bt, new LinearLayout.LayoutParams(0, -2, 1));
        banner.setVisibility(View.GONE);
        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        blp.setMargins(dp(48), 0, dp(48), dp(36));
        root.addView(banner, blp);

        // the channel list, down the left
        listPanel = new LinearLayout(this);
        listPanel.setOrientation(LinearLayout.VERTICAL);
        listPanel.setBackgroundColor(0xF20B0F14);
        listPanel.setPadding(dp(24), dp(24), dp(24), dp(16));
        TextView head = text(30, Color.WHITE, true);
        head.setText("Channels");
        head.setOnLongClickListener(v -> { openSetup(); return true; });   // phone way into setup (hold it)
        head.setPadding(dp(8), 0, 0, dp(12));
        listPanel.addView(head);
        list = new ListView(this);
        list.setFocusable(false);
        list.setItemsCanFocus(false);
        list.setDivider(null);
        list.setSelector(new ColorDrawable(Color.TRANSPARENT));
        list.setVerticalScrollBarEnabled(false);
        adapter = new ChanAdapter();
        list.setAdapter(adapter);
        list.setOnItemClickListener((parent, v, pos, id) -> {
            sel = pos;
            closeList();
            if (sel != cur) play(sel); else showBanner();
        });
        list.setOnScrollListener(new android.widget.AbsListView.OnScrollListener() {
            @Override public void onScrollStateChanged(android.widget.AbsListView v, int st) {
                h.removeCallbacks(closeListLater);
                h.postDelayed(closeListLater, 30000);
                if (st == SCROLL_STATE_IDLE) fetchEpgAround(list.getFirstVisiblePosition());
            }
            @Override public void onScroll(android.widget.AbsListView v, int f, int c, int t) { }
        });
        listPanel.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        hint = text(17, 0xFF9CA3AF, false);
        hint.setText(isTv ? "▲ ▼  choose        OK  watch        BACK  close" : "Tap a channel to watch  ·  tap the picture to close");
        hint.setPadding(dp(8), dp(12), 0, 0);
        listPanel.addView(hint);
        listPanel.setVisibility(View.GONE);
        int w = (int) (getResources().getDisplayMetrics().widthPixels * 0.46f);
        root.addView(listPanel, new FrameLayout.LayoutParams(Math.max(w, dp(420)), -1, Gravity.START));

        // touch buttons, right-hand side (shown when the picture is tapped)
        controls = new LinearLayout(this);
        controls.setOrientation(LinearLayout.VERTICAL);
        controls.setGravity(Gravity.CENTER);
        controls.addView(roundButton("▲", v -> { zap(1); showTouchControls(); }));
        controls.addView(roundButton("☰", v -> openList()));
        controls.addView(roundButton("▼", v -> { zap(-1); showTouchControls(); }));
        controls.setVisibility(View.GONE);
        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(-2, -2, Gravity.END | Gravity.CENTER_VERTICAL);
        clp.setMargins(0, 0, dp(28), 0);
        root.addView(controls, clp);

        // typed channel numbers, top right
        numBox = text(48, Color.WHITE, true);
        numBox.setBackground(rounded(0xD0000000, 16));
        numBox.setPadding(dp(24), dp(8), dp(24), dp(8));
        numBox.setVisibility(View.GONE);
        FrameLayout.LayoutParams nlp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END);
        nlp.setMargins(0, dp(36), dp(48), 0);
        root.addView(numBox, nlp);

        setContentView(root);
        root.setFocusable(true);
        root.requestFocus();
    }

    private TextView roundButton(String label, View.OnClickListener click) {
        TextView b = text(30, Color.WHITE, true);
        b.setText(label);
        b.setGravity(Gravity.CENTER);
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(0xCC1F2937);
        g.setStroke(dp(2), 0x66FFFFFF);
        b.setBackground(g);
        b.setOnClickListener(click);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(76), dp(76));
        lp.setMargins(0, dp(10), 0, dp(10));
        b.setLayoutParams(lp);
        return b;
    }

    private void showTouchControls() {
        if (chans.isEmpty()) return;
        controls.setVisibility(View.VISIBLE);
        showBanner();
        h.removeCallbacks(hideControls);
        h.postDelayed(hideControls, 6000);
    }

    private void hideTouchControls() {
        h.removeCallbacks(hideControls);
        controls.setVisibility(View.GONE);
        h.removeCallbacks(hideBanner);
        banner.setVisibility(View.GONE);
    }

    @SuppressWarnings("deprecation")
    private void hideSystemBars() {
        if (isTv) return;
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController c = getWindow().getInsetsController();
            if (c != null) {
                c.hide(WindowInsets.Type.systemBars());
                c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } else {
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        }
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideSystemBars();
    }

    // ---------------------------------------------------------------- channels

    private int indexOfLcn(int lcn) {
        for (int i = 0; i < chans.size(); i++) if (chans.get(i).lcn == lcn) return i;
        return 0;
    }

    /** Fetches the account's channel list again (new logos, changed streams). */
    private void refresh() {
        if (refreshing) return;
        refreshing = true;
        bg.execute(() -> {
            try {
                JSONArray s = Xtream.liveStreams(store);
                Map<String, String> cats = Xtream.liveCategories(store);
                List<Channels.Ch> l = Channels.build(Channels.candidates(s, cats), store.choices(), s);
                store.saveLineup(Channels.toJson(l));
                h.post(() -> { refreshing = false; applyLineup(l); });
            } catch (Exception e) {
                h.post(() -> {
                    refreshing = false;
                    if (chans.isEmpty() && started) {
                        showStatus("Can't reach the TV service.\nCheck the internet is working – trying again…");
                        h.postDelayed(this::refresh, 20000);
                    }
                });
            }
        });
    }

    private void applyLineup(List<Channels.Ch> l) {
        Channels.Ch was = cur >= 0 && cur < chans.size() ? chans.get(cur) : null;
        int lcn = was != null ? was.lcn : 1;
        chans = l;
        cur = chans.isEmpty() ? -1 : indexOfLcn(lcn);
        if (sel >= chans.size()) sel = Math.max(0, cur);
        adapter.notifyDataSetChanged();
        if (!started) return;
        if (chans.isEmpty()) { showStatus("No Freeview channels were found on this TV service."); return; }
        Channels.Ch now = chans.get(cur);
        if (was == null || player == null || was.streamId != now.streamId) play(cur);
    }

    // ---------------------------------------------------------------- playing

    private void ensurePlayer() {
        if (player != null) return;
        DefaultHttpDataSource.Factory http = new DefaultHttpDataSource.Factory()
                .setUserAgent(Xtream.UA)
                .setAllowCrossProtocolRedirects(true)
                .setConnectTimeoutMs(15000)
                .setReadTimeoutMs(30000);
        DefaultMediaSourceFactory msf = new DefaultMediaSourceFactory(new DefaultDataSource.Factory(this, http));
        DefaultRenderersFactory rf = new DefaultRenderersFactory(this)
                .setEnableDecoderFallback(true)
                .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER);
        DefaultLoadControl lc = new DefaultLoadControl.Builder()
                .setBufferDurationsMs(15_000, 50_000, 1_000, 2_500)
                .build();
        player = new ExoPlayer.Builder(this, rf).setLoadControl(lc).setMediaSourceFactory(msf).build();
        player.setAudioAttributes(AudioAttributes.DEFAULT, true);
        player.setTrackSelectionParameters(player.getTrackSelectionParameters().buildUpon()
                .setPreferredAudioLanguage("en").build());
        pv.setPlayer(player);
        player.addListener(new Player.Listener() {
            @Override public void onPlaybackStateChanged(int s) {
                if (s == Player.STATE_BUFFERING) { h.removeCallbacks(showTuning); h.postDelayed(showTuning, 900); }
                if (s == Player.STATE_READY) { retries = 0; h.removeCallbacks(showTuning); hideStatus(); }
                if (s == Player.STATE_ENDED) reconnect();   // a live stream "ending" means it dropped
            }

            @Override public void onPlayerError(PlaybackException e) { reconnect(); }
        });
    }

    /** Live streams drop now and then: quietly try again, and only say something if it keeps failing. */
    private void reconnect() {
        if (player == null) return;
        retries++;
        if (retries > 8) {
            h.removeCallbacks(showTuning);
            showStatus("Sorry, this channel isn't working right now.\nPress ▲ or ▼ to watch another.");
            return;
        }
        if (retries > 2) showStatus("Reconnecting…");
        h.postDelayed(() -> {
            if (player == null) return;
            player.seekToDefaultPosition();
            player.prepare();
            player.setPlayWhenReady(true);
        }, Math.min(6000, 1000L * retries));
    }

    private void play(int idx) {
        if (chans.isEmpty() || !started) return;
        int n = chans.size();
        cur = ((idx % n) + n) % n;
        Channels.Ch c = chans.get(cur);
        store.setLastLcn(c.lcn);
        retries = 0;
        hideStatus();
        ensurePlayer();
        MediaItem item = new MediaItem.Builder()
                .setUri(Xtream.streamUrl(store, c.streamId))
                .setMimeType("m3u8".equals(store.format()) ? MimeTypes.APPLICATION_M3U8 : MimeTypes.VIDEO_MP2T)
                .build();
        player.setMediaItem(item);
        player.prepare();
        player.setPlayWhenReady(true);
        showBanner();
        fetchEpg(c.streamId);
    }

    /** ▲ / ▼ while watching: the banner changes straight away, the picture follows once she stops pressing. */
    private void zap(int d) {
        if (chans.isEmpty()) return;
        int n = chans.size();
        cur = ((cur + d) % n + n) % n;
        showBanner();
        fetchEpg(chans.get(cur).streamId);
        h.removeCallbacks(playPending);
        h.postDelayed(playPending, 450);
    }

    // ---------------------------------------------------------------- what's on

    private void fetchEpg(int streamId) {
        Long at = epgAt.get(streamId);
        Xtream.Prog[] got = epg.get(streamId);
        long now = System.currentTimeMillis();
        boolean fresh = at != null && now - at < 10 * 60_000
                && (got == null || got[0] == null || got[0].end == 0 || got[0].end > now);
        if (fresh || !epgPending.add(streamId)) return;
        epgBg.execute(() -> {
            Xtream.Prog[] r = Xtream.nowNext(store, streamId);
            h.post(() -> {
                epgPending.remove(streamId);
                epg.put(streamId, r);
                epgAt.put(streamId, System.currentTimeMillis());
                if (banner.getVisibility() == View.VISIBLE && cur >= 0 && cur < chans.size()
                        && chans.get(cur).streamId == streamId) fillBanner();
                if (listPanel.getVisibility() == View.VISIBLE) adapter.notifyDataSetChanged();
            });
        });
    }

    private void fetchEpgAround(int i) {
        int n = chans.size();
        if (n == 0) return;
        for (int k = 0; k <= 8; k++) fetchEpg(chans.get(((i + k) % n + n) % n).streamId);
        for (int k = 1; k <= 5; k++) fetchEpg(chans.get(((i - k) % n + n) % n).streamId);
    }

    private String nowLine(int streamId, boolean withTime) {
        Xtream.Prog[] p = epg.get(streamId);
        if (p == null || p[0] == null || p[0].title.isEmpty()) return "";
        if (!withTime || p[0].end == 0) return p[0].title;
        return p[0].title + "   ·   until " + hhmm.format(new Date(p[0].end));
    }

    private String nextLine(int streamId) {
        Xtream.Prog[] p = epg.get(streamId);
        if (p == null || p[1] == null || p[1].title.isEmpty()) return "";
        return "Next   " + (p[1].start > 0 ? hhmm.format(new Date(p[1].start)) + "   " : "") + p[1].title;
    }

    private void showBanner() {
        if (chans.isEmpty() || listPanel.getVisibility() == View.VISIBLE) return;
        fillBanner();
        banner.setVisibility(View.VISIBLE);
        h.removeCallbacks(hideBanner);
        h.postDelayed(hideBanner, 6000);
    }

    private void fillBanner() {
        Channels.Ch c = chans.get(cur);
        bNum.setText(String.valueOf(c.lcn));
        bName.setText(c.name);
        String now = nowLine(c.streamId, true);
        bNow.setText(now.isEmpty() ? "" : "Now   " + now);
        bNow.setVisibility(now.isEmpty() ? View.GONE : View.VISIBLE);
        String next = nextLine(c.streamId);
        bNext.setText(next);
        bNext.setVisibility(next.isEmpty() ? View.GONE : View.VISIBLE);
        Logos.show(c.icon, bLogo, null);
    }

    // ---------------------------------------------------------------- the list

    private void openList() {
        if (chans.isEmpty()) return;
        h.removeCallbacks(hideBanner);
        banner.setVisibility(View.GONE);
        h.removeCallbacks(hideControls);
        controls.setVisibility(View.GONE);
        sel = Math.max(0, cur);
        listPanel.setVisibility(View.VISIBLE);
        adapter.notifyDataSetChanged();
        list.post(this::centreSelection);
        fetchEpgAround(sel);
        h.removeCallbacks(closeListLater);
        h.postDelayed(closeListLater, 30000);
    }

    private void closeList() {
        h.removeCallbacks(closeListLater);
        listPanel.setVisibility(View.GONE);
        leftPresses = 0;
    }

    private boolean listOpen() { return listPanel.getVisibility() == View.VISIBLE; }

    private void moveSel(int d) {
        int n = chans.size();
        if (n == 0) return;
        sel = ((sel + d) % n + n) % n;
        adapter.notifyDataSetChanged();
        centreSelection();
        fetchEpgAround(sel);
        h.removeCallbacks(closeListLater);
        h.postDelayed(closeListLater, 30000);
    }

    private void centreSelection() {
        int row = dp(84);
        list.setSelectionFromTop(sel, Math.max(0, list.getHeight() / 2 - row / 2));
    }

    private final class ChanAdapter extends BaseAdapter {
        @Override public int getCount() { return chans.size(); }
        @Override public Object getItem(int i) { return chans.get(i); }
        @Override public long getItemId(int i) { return i; }

        @Override
        public View getView(int i, View v, ViewGroup parent) {
            Row r;
            if (v == null) {
                r = new Row();
                LinearLayout l = new LinearLayout(MainActivity.this);
                l.setOrientation(LinearLayout.HORIZONTAL);
                l.setGravity(Gravity.CENTER_VERTICAL);
                l.setPadding(dp(12), 0, dp(12), 0);
                l.setLayoutParams(new ListView.LayoutParams(-1, dp(84)));
                r.num = text(28, Color.WHITE, true);
                r.num.setMinWidth(dp(72));
                l.addView(r.num);
                r.logo = new ImageView(MainActivity.this);
                r.logo.setScaleType(ImageView.ScaleType.FIT_CENTER);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(96), dp(54));
                lp.setMargins(0, 0, dp(18), 0);
                l.addView(r.logo, lp);
                LinearLayout t = new LinearLayout(MainActivity.this);
                t.setOrientation(LinearLayout.VERTICAL);
                r.name = text(25, Color.WHITE, true);
                r.now = text(17, 0xFFB0B7C3, false);
                t.addView(r.name);
                t.addView(r.now);
                l.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
                l.setTag(r);
                v = l;
            } else r = (Row) v.getTag();

            Channels.Ch c = chans.get(i);
            boolean selected = i == sel, playing = i == cur;
            v.setBackground(selected ? rounded(SELECT, 14) : null);
            r.num.setText(String.valueOf(c.lcn));
            r.num.setTextColor(selected ? Color.WHITE : playing ? ACCENT : 0xFFD1D5DB);
            r.name.setText(playing ? c.name + "   ●" : c.name);
            r.name.setTextColor(selected ? Color.WHITE : playing ? ACCENT : Color.WHITE);
            String now = nowLine(c.streamId, false);
            r.now.setText(now);
            r.now.setVisibility(now.isEmpty() ? View.GONE : View.VISIBLE);
            r.now.setTextColor(selected ? 0xFFE0E7FF : 0xFFB0B7C3);
            Logos.show(c.icon, r.logo, null);
            return v;
        }
    }

    private static final class Row { TextView num, name, now; ImageView logo; }

    // ---------------------------------------------------------------- the remote

    private static boolean isOk(int k) {
        return k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_ENTER || k == KeyEvent.KEYCODE_NUMPAD_ENTER;
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        lastInput = System.currentTimeMillis();
        if (asking) return super.dispatchKeyEvent(e);
        int k = e.getKeyCode();
        switch (k) {
            case KeyEvent.KEYCODE_VOLUME_UP: case KeyEvent.KEYCODE_VOLUME_DOWN: case KeyEvent.KEYCODE_VOLUME_MUTE:
            case KeyEvent.KEYCODE_HOME: case KeyEvent.KEYCODE_POWER: case KeyEvent.KEYCODE_SLEEP:
            case KeyEvent.KEYCODE_WAKEUP: case KeyEvent.KEYCODE_SETTINGS: case KeyEvent.KEYCODE_SEARCH:
            case KeyEvent.KEYCODE_ASSIST: case KeyEvent.KEYCODE_VOICE_ASSIST:
                return super.dispatchKeyEvent(e);
            default: break;
        }
        boolean down = e.getAction() == KeyEvent.ACTION_DOWN, up = e.getAction() == KeyEvent.ACTION_UP;

        if (isOk(k)) {
            if (down) {
                if (e.getRepeatCount() == 0) okLongFired = false;
                else if (!okLongFired && (listOpen() || chans.isEmpty()) && e.getEventTime() - e.getDownTime() >= 3000) {
                    okLongFired = true;
                    openSetup();
                }
            } else if (up) {
                if (!okLongFired && !e.isCanceled()) onOk();
                okLongFired = false;
            }
            return true;
        }
        if (k == KeyEvent.KEYCODE_BACK) {
            if (up && !e.isCanceled()) onBack();
            return true;
        }
        if (down) onKey(k);
        return true;
    }

    private void onOk() {
        if (chans.isEmpty()) return;
        if (listOpen()) {
            closeList();
            if (sel != cur) play(sel); else showBanner();
        } else openList();
    }

    /** BACK closes the channel list if it's open, otherwise goes back to the home screen. */
    private void onBack() {
        if (listOpen()) closeList();
        else finish();
    }

    private void onKey(int k) {
        if (listOpen()) {
            switch (k) {
                case KeyEvent.KEYCODE_DPAD_UP: moveSel(-1); break;
                case KeyEvent.KEYCODE_DPAD_DOWN: moveSel(1); break;
                case KeyEvent.KEYCODE_CHANNEL_UP: case KeyEvent.KEYCODE_PAGE_UP: moveSel(-7); break;
                case KeyEvent.KEYCODE_CHANNEL_DOWN: case KeyEvent.KEYCODE_PAGE_DOWN: moveSel(7); break;
                case KeyEvent.KEYCODE_DPAD_LEFT: secretLeft(); break;
                default:
                    if (digit(k) >= 0) { closeList(); typeDigit(digit(k)); }
                    break;
            }
            return;
        }
        switch (k) {
            case KeyEvent.KEYCODE_DPAD_UP: case KeyEvent.KEYCODE_CHANNEL_UP: zap(1); break;
            case KeyEvent.KEYCODE_DPAD_DOWN: case KeyEvent.KEYCODE_CHANNEL_DOWN: zap(-1); break;
            case KeyEvent.KEYCODE_DPAD_LEFT: case KeyEvent.KEYCODE_DPAD_RIGHT: case KeyEvent.KEYCODE_INFO:
                showBanner(); break;
            case KeyEvent.KEYCODE_MENU: case KeyEvent.KEYCODE_GUIDE: case KeyEvent.KEYCODE_TV_INPUT:
                openList(); break;
            default:
                if (digit(k) >= 0) typeDigit(digit(k));
                break;
        }
    }

    /** Backup way into setup: ◀ five times within 4 seconds while the list is open. */
    private void secretLeft() {
        long now = System.currentTimeMillis();
        if (now - leftFirst > 4000) { leftFirst = now; leftPresses = 0; }
        if (++leftPresses >= 5) { leftPresses = 0; openSetup(); }
    }

    private static int digit(int k) {
        if (k >= KeyEvent.KEYCODE_0 && k <= KeyEvent.KEYCODE_9) return k - KeyEvent.KEYCODE_0;
        if (k >= KeyEvent.KEYCODE_NUMPAD_0 && k <= KeyEvent.KEYCODE_NUMPAD_9) return k - KeyEvent.KEYCODE_NUMPAD_0;
        return -1;
    }

    private void typeDigit(int d) {
        digits += d;
        numBox.setText(digits);
        numBox.setVisibility(View.VISIBLE);
        h.removeCallbacks(hideNumBox);
        h.removeCallbacks(commitDigits);
        if (digits.length() >= 3) commitDigits();
        else h.postDelayed(commitDigits, 1600);
    }

    private void commitDigits() {
        h.removeCallbacks(commitDigits);
        if (digits.isEmpty()) return;
        int lcn = Integer.parseInt(digits);
        digits = "";
        for (int i = 0; i < chans.size(); i++) {
            if (chans.get(i).lcn == lcn) {
                numBox.setVisibility(View.GONE);
                h.removeCallbacks(playPending);
                play(i);
                return;
            }
        }
        numBox.setText("No channel " + lcn);
        h.postDelayed(hideNumBox, 1800);
    }

    // ---------------------------------------------------------------- bits

    private void showStatus(String s) {
        status.setText(s);
        status.setVisibility(View.VISIBLE);
    }

    private void hideStatus() { status.setVisibility(View.GONE); }

    private void openSetup() {
        closeList();
        startActivity(new Intent(this, SetupActivity.class));
    }
}
