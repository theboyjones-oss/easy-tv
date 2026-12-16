package org.easytv.app;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.widget.ImageView;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.LinkedBlockingDeque;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * Downloads logos and posters once and keeps them in memory. Newest requests go first, so what's
 * on screen loads before anything scrolled past; prefetch() warms up what's about to appear.
 */
final class Logos {
    private static final LruCache<String, Bitmap> cache =
            new LruCache<String, Bitmap>((int) Math.min(64L * 1024 * 1024, Runtime.getRuntime().maxMemory() / 6)) {
                @Override protected int sizeOf(String k, Bitmap b) { return b.getByteCount(); }
            };
    private static final Set<String> loading = new HashSet<>();
    private static final Set<String> failed = new HashSet<>();
    private static final Handler h = new Handler(Looper.getMainLooper());

    /** A queue that hands out the most recently added job first. */
    private static final class Lifo<T> extends LinkedBlockingDeque<T> {
        @Override public boolean offer(T t) { return super.offerFirst(t); }
        @Override public T take() throws InterruptedException { return super.takeFirst(); }
        @Override public T poll(long timeout, TimeUnit unit) throws InterruptedException { return super.pollFirst(timeout, unit); }
    }

    private static final ThreadPoolExecutor bg = new ThreadPoolExecutor(4, 4, 30, TimeUnit.SECONDS, new Lifo<>());

    static void show(String url, ImageView iv, Runnable whenLoaded) {
        iv.setTag(url);
        if (url == null || url.isEmpty() || failed.contains(url)) { iv.setImageDrawable(null); return; }
        Bitmap b = cache.get(url);
        if (b != null) { iv.setImageBitmap(b); return; }
        iv.setImageDrawable(null);
        load(url, res -> {
            if (url.equals(iv.getTag())) iv.setImageBitmap(res);
            if (whenLoaded != null) whenLoaded.run();
        });
    }

    /** Downloads a picture in the background so it's ready when it scrolls into view. */
    static void prefetch(String url) {
        if (url == null || url.isEmpty() || failed.contains(url) || cache.get(url) != null) return;
        load(url, null);
    }

    private interface Done { void run(Bitmap b); }

    private static final java.util.Map<String, java.util.List<Done>> waiting = new java.util.HashMap<>();

    private static void load(String url, Done done) {
        if (done != null) {
            java.util.List<Done> l = waiting.get(url);
            if (l == null) { l = new java.util.ArrayList<>(); waiting.put(url, l); }
            l.add(done);
        }
        if (!loading.add(url)) return;
        bg.execute(() -> {
            Bitmap got = null;
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
                c.setConnectTimeout(8000);
                c.setReadTimeout(10000);
                c.setInstanceFollowRedirects(true);
                c.setRequestProperty("User-Agent", Xtream.UA);
                try (InputStream in = c.getInputStream()) {
                    BitmapFactory.Options o = new BitmapFactory.Options();
                    o.inPreferredConfig = Bitmap.Config.ARGB_8888;
                    Bitmap full = BitmapFactory.decodeStream(in, null, o);
                    if (full != null) {
                        int w = full.getWidth(), ht = full.getHeight();
                        float s = Math.min(1f, 300f / Math.max(w, ht));
                        got = s < 1f ? Bitmap.createScaledBitmap(full, Math.max(1, (int) (w * s)), Math.max(1, (int) (ht * s)), true) : full;
                        if (got != full) full.recycle();
                    }
                } finally { c.disconnect(); }
            } catch (Throwable ignored) { }
            final Bitmap res = got;
            h.post(() -> {
                loading.remove(url);
                java.util.List<Done> l = waiting.remove(url);
                if (res == null) { failed.add(url); return; }
                cache.put(url, res);
                if (l != null) for (Done d : l) d.run(res);
            });
        });
    }
}
