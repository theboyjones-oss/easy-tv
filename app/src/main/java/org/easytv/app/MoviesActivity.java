package org.easytv.app;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;

/** All the films in the IPTV account as a poster wall, newest first. OK plays; BACK goes home. */
public class MoviesActivity extends Activity {
    static final class Movie {
        final int id; final String title; final String icon; final String ext; final long added;
        Movie(int id, String title, String icon, String ext, long added) { this.id = id; this.title = title; this.icon = icon; this.ext = ext; this.added = added; }
    }

    // kept while the app is running so going back into Movies is instant
    private static List<Movie> cached;
    private static long cachedAt;

    private static final Pattern ADULT = Pattern.compile("(?i)(adult|xxx|18\\+|\\bporn|\\bsex\\b|for adults)");
    private static final Pattern PREFIX = Pattern.compile("^\\s*(\\|[^|]{1,8}\\||[A-Za-z]{2,4}\\s*[:|\\-]\\s+|\\[[^\\]]{1,8}\\]\\s*)");

    private final List<Movie> movies = new ArrayList<>();
    private GridView grid;
    private TextView status, count;
    private Adapter adapter;
    private final ExecutorService bg = Executors.newSingleThreadExecutor();
    private final Handler h = new Handler(Looper.getMainLooper());
    private int colW;

    private int dp(float v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF120B1C);
        root.setPadding(dp(40), dp(24), dp(40), 0);

        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView t = new TextView(this);
        t.setText("Movies");
        t.setTextSize(32);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setTextColor(Color.WHITE);
        head.addView(t);
        count = new TextView(this);
        count.setTextSize(18);
        count.setTextColor(0xFFA79BBF);
        count.setPadding(dp(20), 0, 0, 0);
        head.addView(count, new LinearLayout.LayoutParams(0, -2, 1));
        TextView hint = new TextView(this);
        hint.setText("Newest first   ·   OK to watch   ·   BACK for home");
        hint.setTextSize(16);
        hint.setTextColor(0xFFA79BBF);
        head.addView(hint);
        root.addView(head);

        FrameLayout body = new FrameLayout(this);
        grid = new GridView(this);
        boolean tv = getResources().getDisplayMetrics().widthPixels / getResources().getDisplayMetrics().density > 900;
        colW = dp(tv ? 150 : 112);
        grid.setColumnWidth(colW);
        grid.setNumColumns(GridView.AUTO_FIT);
        grid.setStretchMode(GridView.STRETCH_SPACING_UNIFORM);
        grid.setVerticalSpacing(dp(18));
        grid.setHorizontalSpacing(dp(14));
        grid.setPadding(0, dp(16), 0, dp(24));
        grid.setClipToPadding(false);
        grid.setDrawSelectorOnTop(true);
        GradientDrawable sel = new GradientDrawable();
        sel.setColor(Color.TRANSPARENT);
        sel.setStroke(dp(5), Color.WHITE);
        sel.setCornerRadius(dp(12));
        grid.setSelector(sel);
        grid.setVerticalScrollBarEnabled(false);
        adapter = new Adapter();
        grid.setAdapter(adapter);
        grid.setOnItemClickListener((p, v, pos, id) -> play(movies.get(pos)));
        grid.setOnScrollListener(new AbsListView.OnScrollListener() {
            @Override public void onScrollStateChanged(AbsListView v, int s) { }
            @Override public void onScroll(AbsListView v, int f, int c, int tot) { }
        });
        body.addView(grid, new FrameLayout.LayoutParams(-1, -1));

        status = new TextView(this);
        status.setTextSize(24);
        status.setTextColor(Color.WHITE);
        status.setGravity(Gravity.CENTER);
        status.setText("Loading films…");
        body.addView(status, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        root.addView(body, new LinearLayout.LayoutParams(-1, 0, 1));

        setContentView(root);
        load();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        bg.shutdownNow();
    }

    private void load() {
        if (cached != null && System.currentTimeMillis() - cachedAt < 6 * 3600_000L) { show(cached); return; }
        Store st = new Store(this);
        bg.execute(() -> {
            try {
                Map<String, String> cats = Xtream.vodCategories(st);
                JSONArray a = Xtream.vodStreams(st);
                List<Movie> l = new ArrayList<>(a.length());
                for (int i = 0; i < a.length(); i++) {
                    JSONObject o = a.optJSONObject(i);
                    if (o == null) continue;
                    String name = o.optString("name");
                    String cat = cats.get(o.optString("category_id"));
                    if ("1".equals(o.optString("is_adult")) || (cat != null && ADULT.matcher(cat).find()) || ADULT.matcher(name).find()) continue;
                    String title = PREFIX.matcher(name).replaceFirst("").trim();
                    if (title.isEmpty()) title = name;
                    long added = 0;
                    try { added = Long.parseLong(o.optString("added", "0")); } catch (Exception ignored) { }
                    l.add(new Movie(o.optInt("stream_id"), title, o.optString("stream_icon"), o.optString("container_extension"), added));
                }
                l.sort((x, y) -> Long.compare(y.added, x.added));
                h.post(() -> { cached = l; cachedAt = System.currentTimeMillis(); show(l); });
            } catch (Exception e) {
                h.post(() -> status.setText("Couldn't load the films.\nCheck the internet and try again."));
            }
        });
    }

    private void show(List<Movie> l) {
        movies.clear();
        movies.addAll(l);
        adapter.notifyDataSetChanged();
        count.setText(l.size() + " films");
        if (l.isEmpty()) { status.setText("No films found on this TV service."); return; }
        status.setVisibility(View.GONE);
        grid.requestFocus();
        grid.setSelection(0);
    }

    private void play(Movie m) {
        Intent i = new Intent(this, MoviePlayerActivity.class);
        i.putExtra("id", m.id);
        i.putExtra("ext", m.ext);
        i.putExtra("title", m.title);
        startActivity(i);
    }

    private final class Adapter extends BaseAdapter {
        @Override public int getCount() { return movies.size(); }
        @Override public Object getItem(int i) { return movies.get(i); }
        @Override public long getItemId(int i) { return movies.get(i).id; }

        @Override
        public View getView(int i, View v, ViewGroup parent) {
            if (v == null) {
                LinearLayout l = new LinearLayout(MoviesActivity.this);
                l.setOrientation(LinearLayout.VERTICAL);
                l.setPadding(dp(6), dp(6), dp(6), dp(6));
                FrameLayout frame = new FrameLayout(MoviesActivity.this);
                GradientDrawable ph = new GradientDrawable();
                ph.setColor(0xFF2A1F3D);
                ph.setCornerRadius(dp(8));
                frame.setBackground(ph);
                frame.setClipToOutline(true);
                TextView fallback = new TextView(MoviesActivity.this);
                fallback.setTextSize(15);
                fallback.setTextColor(0xFFD8CFEA);
                fallback.setGravity(Gravity.CENTER);
                fallback.setPadding(dp(8), 0, dp(8), 0);
                frame.addView(fallback, new FrameLayout.LayoutParams(-1, -1));
                ImageView img = new ImageView(MoviesActivity.this);
                img.setScaleType(ImageView.ScaleType.CENTER_CROP);
                frame.addView(img, new FrameLayout.LayoutParams(-1, -1));
                int w = colW - dp(12);
                l.addView(frame, new LinearLayout.LayoutParams(w, (int) (w * 1.5f)));
                TextView title = new TextView(MoviesActivity.this);
                title.setTextSize(14);
                title.setTextColor(Color.WHITE);
                title.setMaxLines(2);
                title.setEllipsize(TextUtils.TruncateAt.END);
                title.setPadding(0, dp(6), 0, 0);
                l.addView(title, new LinearLayout.LayoutParams(w, -2));
                l.setTag(new Object[]{img, title, fallback});
                v = l;
            }
            Object[] tag = (Object[]) v.getTag();
            Movie m = movies.get(i);
            ((TextView) tag[1]).setText(m.title);
            ((TextView) tag[2]).setText(m.title);
            Logos.show(m.icon, (ImageView) tag[0], null);
            return v;
        }
    }
}
