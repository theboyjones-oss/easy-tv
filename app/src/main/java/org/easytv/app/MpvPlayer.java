package org.easytv.app;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.view.SurfaceHolder;
import android.view.SurfaceView;

import dev.jdtech.mpv.MPVLib;

/**
 * The mpv player (libmpv + FFmpeg, the same engine VyseTV and Onesie use) on a SurfaceView.
 * One instance per screen visit: create, start(), play(), release() in onStop.
 */
public class MpvPlayer implements SurfaceHolder.Callback {
    public interface Listener {
        void onPlaying();                 // first picture / sound after a load
        void onBuffering(boolean on);
        void onEnded();                   // reached the end (films) or the stream dropped (live)
        void onError();
    }

    public final SurfaceView view;
    private final Context ctx;
    private final boolean live;
    private final Listener l;
    private final Handler h = new Handler(Looper.getMainLooper());
    private MPVLib mpv;
    private boolean surface;
    private String url, pendingUrl;
    private long pendingStart;
    private volatile double pos, dur;
    private volatile boolean paused;

    public MpvPlayer(Context c, boolean live, Listener l) {
        this.ctx = c; this.live = live; this.l = l;
        view = new SurfaceView(c);
        view.setFocusable(false);
        view.getHolder().addCallback(this);
    }

    /** False if mpv can't run on this device; the caller then uses ExoPlayer instead. */
    public boolean start() {
        try {
            mpv = MPVLib.create(ctx);
            if (mpv == null) return false;
            opt("profile", "fast");
            opt("vo", "gpu");
            opt("gpu-context", "android");
            opt("opengl-es", "yes");
            opt("hwdec", "mediacodec-copy");          // the Shield's hardware decoder, software when it can't
            opt("hwdec-codecs", "h264,hevc,mpeg4,mpeg2video,vp8,vp9,av1");
            opt("ao", "audiotrack,opensles");
            opt("tls-verify", "no");
            opt("user-agent", Xtream.UA);
            opt("alang", "en,eng");
            opt("sid", "no");
            opt("cache", "yes");
            opt("demuxer-max-bytes", live ? "48MiB" : "192MiB");
            opt("demuxer-max-back-bytes", live ? "16MiB" : "64MiB");
            if (!live) { opt("cache-secs", "300"); opt("demuxer-readahead-secs", "60"); }
            opt("network-timeout", live ? "15" : "30");
            opt("input-default-bindings", "no");
            opt("force-window", "no");
            opt("keep-open", "no");
            opt("idle", "yes");
            mpv.init();
            mpv.addObserver(new MPVLib.EventObserver() {
                @Override public void event(int id) {
                    if (id == 21) h.post(l::onPlaying);        // playback (re)started: picture is up
                }
                @Override public void eventEndFile(int reason, int error) {
                    if (reason == 0) h.post(l::onEnded);       // end of file
                    else if (reason == 4) h.post(l::onError);  // couldn't play
                }                                              // 2 = replaced by the next channel: ignore
                @Override public void eventProperty(String p) { }
                @Override public void eventProperty(String p, long v) { }
                @Override public void eventProperty(String p, double v) {
                    if ("time-pos".equals(p)) pos = v; else if ("duration".equals(p)) dur = v;
                }
                @Override public void eventProperty(String p, boolean v) {
                    if ("paused-for-cache".equals(p)) h.post(() -> l.onBuffering(v));
                    else if ("pause".equals(p)) paused = v;
                }
                @Override public void eventProperty(String p, String v) { }
            });
            mpv.observeProperty("time-pos", 5);
            mpv.observeProperty("duration", 5);
            mpv.observeProperty("pause", 3);
            mpv.observeProperty("paused-for-cache", 3);
            return true;
        } catch (Throwable t) {
            mpv = null;
            return false;
        }
    }

    private void opt(String k, String v) { mpv.setOptionString(k, v); }

    public void play(String u, long startSec) {
        url = u;
        if (mpv == null) return;
        try {
            mpv.setPropertyString("start", startSec > 0 ? String.valueOf(startSec) : "none");
            if (!surface) { pendingUrl = u; pendingStart = startSec; return; }
            mpv.command(new String[]{"loadfile", u, "replace"});
            mpv.setPropertyBoolean("pause", false);
        } catch (Throwable ignored) { }
    }

    /** Load the same stream again (live TV reconnects). */
    public void retry() { if (url != null) play(url, 0); }

    /** Load the same file again from a point (a film whose connection dropped). */
    public void resumeAt(long sec) { if (url != null) play(url, sec); }

    public void togglePause() { try { if (mpv != null) mpv.command(new String[]{"cycle", "pause"}); } catch (Throwable ignored) { } }
    public boolean isPaused() { return paused; }
    public void seekBy(int secs) { try { if (mpv != null) mpv.command(new String[]{"seek", String.valueOf(secs), "relative"}); } catch (Throwable ignored) { } }
    public void seekTo(long secs) { try { if (mpv != null) mpv.command(new String[]{"seek", String.valueOf(Math.max(0, secs)), "absolute"}); } catch (Throwable ignored) { } }
    public void addSubtitle(String path) { try { if (mpv != null) mpv.command(new String[]{"sub-add", path, "select"}); } catch (Throwable ignored) { } }
    public void setSubDelay(double secs) { try { if (mpv != null) mpv.command(new String[]{"set", "sub-delay", String.valueOf(secs)}); } catch (Throwable ignored) { } }
    public void setSubScale(double scale) { try { if (mpv != null) mpv.command(new String[]{"set", "sub-scale", String.valueOf(scale)}); } catch (Throwable ignored) { } }
    public void subtitlesOff() { try { if (mpv != null) mpv.command(new String[]{"set", "sid", "no"}); } catch (Throwable ignored) { } }
    public void cycleSubtitles() { try { if (mpv != null) mpv.command(new String[]{"cycle", "sid"}); } catch (Throwable ignored) { } }
    public String subtitleName() {
        try {
            int subs = 0;
            try {
                int n = Integer.parseInt(mpv.getPropertyString("track-list/count"));
                for (int i = 0; i < n; i++) if ("sub".equals(mpv.getPropertyString("track-list/" + i + "/type"))) subs++;
            } catch (Throwable ignored) { subs = -1; }
            if (subs == 0) return "No subtitles available for this one";
            String id = mpv.getPropertyString("sid");
            if (id == null || "no".equals(id)) return "Subtitles off";
            String lang = mpv.getPropertyString("current-tracks/sub/lang");
            return "Subtitles on" + (lang != null && !lang.isEmpty() ? " (" + lang + ")" : "");
        } catch (Throwable t) { return "Subtitles"; }
    }
    public long positionMs() { return (long) (pos * 1000); }
    public long durationMs() { return (long) (dur * 1000); }

    public void release() {
        h.removeCallbacksAndMessages(null);
        if (mpv == null) return;
        MPVLib m = mpv;
        mpv = null;
        try { m.command(new String[]{"stop"}); } catch (Throwable ignored) { }
        try { m.detachSurface(); } catch (Throwable ignored) { }
        try { m.destroy(); } catch (Throwable ignored) { }
    }

    // ---------- surface ----------

    @Override public void surfaceCreated(SurfaceHolder holder) {
        if (mpv == null) return;
        try {
            mpv.attachSurface(holder.getSurface());
            mpv.setOptionString("force-window", "yes");
            surface = true;
            if (pendingUrl != null) { String u = pendingUrl; pendingUrl = null; play(u, pendingStart); }
            else mpv.setPropertyString("vo", "gpu");
        } catch (Throwable ignored) { }
    }

    @Override public void surfaceChanged(SurfaceHolder holder, int format, int w, int hgt) {
        try { if (mpv != null) mpv.setPropertyString("android-surface-size", w + "x" + hgt); } catch (Throwable ignored) { }
    }

    @Override public void surfaceDestroyed(SurfaceHolder holder) {
        surface = false;
        if (mpv == null) return;
        try {
            mpv.setPropertyString("vo", "null");
            mpv.setOptionString("force-window", "no");
            mpv.detachSurface();
        } catch (Throwable ignored) { }
    }
}
