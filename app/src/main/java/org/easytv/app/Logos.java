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
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Downloads channel logos once and keeps them in memory. */
final class Logos {
    private static final LruCache<String, Bitmap> cache = new LruCache<>(120);
    private static final Set<String> loading = new HashSet<>();
    private static final Set<String> failed = new HashSet<>();
    private static final ExecutorService bg = Executors.newFixedThreadPool(3);
    private static final Handler h = new Handler(Looper.getMainLooper());

    static void show(String url, ImageView iv, Runnable whenLoaded) {
        iv.setTag(url);
        if (url == null || url.isEmpty() || failed.contains(url)) { iv.setImageDrawable(null); return; }
        Bitmap b = cache.get(url);
        if (b != null) { iv.setImageBitmap(b); return; }
        iv.setImageDrawable(null);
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
                        float s = Math.min(1f, 240f / Math.max(w, ht));
                        got = s < 1f ? Bitmap.createScaledBitmap(full, Math.max(1, (int) (w * s)), Math.max(1, (int) (ht * s)), true) : full;
                    }
                } finally { c.disconnect(); }
            } catch (Exception ignored) { }
            final Bitmap res = got;
            h.post(() -> {
                loading.remove(url);
                if (res == null) { failed.add(url); return; }
                cache.put(url, res);
                if (url.equals(iv.getTag())) iv.setImageBitmap(res);
                if (whenLoaded != null) whenLoaded.run();
            });
        });
    }
}
