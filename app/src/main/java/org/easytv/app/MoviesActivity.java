package org.easytv.app;

import android.app.Activity;
import android.app.Dialog;
import android.content.SharedPreferences;
import android.graphics.drawable.ColorDrawable;
import android.view.Window;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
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
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;

/**
 * A poster wall of everything in the IPTV account, newest first, with search and favourites.
 * Used for both Movies and TV Series (intent extra "kind" = "movie" or "series").
 */
public class MoviesActivity extends Activity {
    static final class Movie {
        final int id; final String title; final String icon; final String ext; final long added;
        Movie(int id, String title, String icon, String ext, long added) { this.id = id; this.title = title; this.icon = icon; this.ext = ext; this.added = added; }
    }

    // kept while the app is running so going back into Movies is instant
    private static final Map<String, List<Movie>> cached = new java.util.HashMap<>();
    private static final Map<String, Long> cachedAt = new java.util.HashMap<>();

    private String kind;
    private boolean series;
    private String noun;     // "films" / "series"
    private int accent;

    private static final Pattern ADULT = Pattern.compile("(?i)(adult|xxx|18\\+|\\bporn|\\bsex\\b|for adults)");
    private static final Pattern PREFIX = Pattern.compile("^\\s*(\\|[^|]{1,8}\\||[A-Za-z]{2,4}\\s*[:|\\-]\\s+|\\[[^\\]]{1,8}\\]\\s*)");

    private final List<Movie> all = new ArrayList<>();
    private final List<Movie> movies = new ArrayList<>();
    private EditText search;
    private final Runnable doFilter = this::filter;
    private final List<Movie> favs = new ArrayList<>();
    private boolean showFavs, loadFailed;
    private TextView tabAll, tabFav;
    private SharedPreferences favPrefs;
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
        kind = "series".equals(getIntent().getStringExtra("kind")) ? "series" : "movie";
        series = kind.equals("series");
        noun = series ? "series" : "films";
        accent = series ? 0xFF0F766E : 0xFF6D28D9;
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(series ? 0xFF07161A : 0xFF120B1C);
        root.setPadding(dp(40), dp(24), dp(40), 0);

        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView t = new TextView(this);
        t.setText(series ? "TV Series" : "Movies");
        t.setTextSize(32);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setTextColor(Color.WHITE);
        head.addView(t);
        tabAll = tab(series ? "All series" : "All films", () -> setSection(false));
        tabFav = tab("★ Favourites", () -> setSection(true));
        LinearLayout.LayoutParams ta = new LinearLayout.LayoutParams(-2, -2);
        ta.setMargins(dp(28), 0, 0, 0);
        head.addView(tabAll, ta);
        LinearLayout.LayoutParams tf = new LinearLayout.LayoutParams(-2, -2);
        tf.setMargins(dp(12), 0, 0, 0);
        head.addView(tabFav, tf);
        search = new EditText(this);
        search.setHint(series ? "Search series" : "Search films");
        search.setSingleLine(true);
        search.setTextSize(26);
        search.setTextColor(Color.WHITE);
        search.setHintTextColor(0xFF8A7DA3);
        search.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        search.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        search.setCompoundDrawablesRelativeWithIntrinsicBounds(android.R.drawable.ic_menu_search, 0, 0, 0);
        search.setCompoundDrawablePadding(dp(8));
        search.setPadding(dp(22), dp(16), dp(22), dp(16));
        search.setMinWidth(dp(360));
        GradientDrawable sb = new GradientDrawable();
        sb.setColor(0xFF2A1F3D);
        sb.setCornerRadius(dp(32));
        search.setBackground(sb);
        search.setOnFocusChangeListener((v, has) -> sb.setStroke(has ? dp(3) : 0, Color.WHITE));
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence c, int a, int b2, int d) { }
            @Override public void onTextChanged(CharSequence c, int a, int b2, int d) { }
            @Override public void afterTextChanged(Editable e) { h.removeCallbacks(doFilter); h.postDelayed(doFilter, 250); }
        });
        search.setOnEditorActionListener((v, action, ev) -> {
            filter();
            hideKeyboard();
            if (!movies.isEmpty()) { grid.requestFocus(); grid.setSelection(0); }
            return true;
        });
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0, -2, 1);
        slp.setMargins(dp(28), 0, dp(20), 0);
        head.addView(search, slp);
        count = new TextView(this);
        count.setTextSize(18);
        count.setTextColor(0xFFA79BBF);
        head.addView(count);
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
        grid.setOnItemClickListener((p, v, pos, id) -> choose(movies.get(pos)));
        grid.setOnScrollListener(new AbsListView.OnScrollListener() {
            @Override public void onScrollStateChanged(AbsListView v, int s) { }
            @Override public void onScroll(AbsListView v, int f, int c, int tot) { }
        });
        body.addView(grid, new FrameLayout.LayoutParams(-1, -1));

        status = new TextView(this);
        status.setTextSize(24);
        status.setTextColor(Color.WHITE);
        status.setGravity(Gravity.CENTER);
        status.setText("Loading " + noun + "…");
        body.addView(status, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        root.addView(body, new LinearLayout.LayoutParams(-1, 0, 1));

        setContentView(root);
        favPrefs = getSharedPreferences(series ? "favourites_series" : "favourites", MODE_PRIVATE);
        loadFavs();
        styleTabs();
        load();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        bg.shutdownNow();
    }

    private void load() {
        List<Movie> c = cached.get(kind);
        Long at = cachedAt.get(kind);
        if (c != null && at != null && System.currentTimeMillis() - at < 6 * 3600_000L) { show(c); return; }
        Store st = new Store(this);
        bg.execute(() -> {
            try {
                Map<String, String> cats = series ? Xtream.seriesCategories(st) : Xtream.vodCategories(st);
                JSONArray a = series ? Xtream.seriesList(st) : Xtream.vodStreams(st);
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
                    try { added = Long.parseLong(o.optString(series ? "last_modified" : "added", "0")); } catch (Exception ignored) { }
                    if (series) l.add(new Movie(o.optInt("series_id"), title, o.optString("cover"), "", added));
                    else l.add(new Movie(o.optInt("stream_id"), title, o.optString("stream_icon"), o.optString("container_extension"), added));
                }
                l.sort((x, y) -> Long.compare(y.added, x.added));
                h.post(() -> { cached.put(kind, l); cachedAt.put(kind, System.currentTimeMillis()); show(l); });
            } catch (Exception e) {
                h.post(() -> { loadFailed = true; if (!showFavs) { status.setText("Couldn't load the " + noun + ".\nCheck the internet and try again."); status.setVisibility(View.VISIBLE); } });
            }
        });
    }

    private void show(List<Movie> l) {
        all.clear();
        all.addAll(l);
        filter();
        if (!movies.isEmpty()) { grid.requestFocus(); grid.setSelection(0); }
    }

    private static String norm(String s) {
        return s.toLowerCase(Locale.UK).replace("&", " and ").replaceAll("[^a-z0-9]+", " ").trim();
    }

    /** Shows the films (all, or just favourites) whose title contains every word typed, in any order. */
    private void filter() {
        List<Movie> src = showFavs ? favs : all;
        String q = norm(search.getText().toString());
        movies.clear();
        if (q.isEmpty()) movies.addAll(src);
        else {
            String[] words = q.split(" ");
            for (Movie m : src) {
                String t = " " + norm(m.title) + " ";
                boolean ok = true;
                for (String w : words) if (!t.contains(w)) { ok = false; break; }
                if (ok) movies.add(m);
            }
        }
        adapter.notifyDataSetChanged();
        if (!showFavs && all.isEmpty()) {
            status.setText(loadFailed ? "Couldn't load the " + noun + ".\nCheck the internet and try again." : "Loading " + noun + "…");
            status.setVisibility(View.VISIBLE);
            count.setText("");
            return;
        }
        boolean loading = false;
        String unit = showFavs ? " favourites" : " " + noun;
        count.setText(src.isEmpty() ? "" : q.isEmpty() ? src.size() + unit : movies.size() + " of " + src.size());
        if (loading) { status.setVisibility(View.VISIBLE); return; }
        if (src.isEmpty()) {
            status.setText(showFavs ? "No favourites yet.\nPress OK on " + (series ? "a series" : "a film") + " and choose Add to favourites." : "No " + noun + " found on this TV service.");
            status.setVisibility(View.VISIBLE);
        } else if (movies.isEmpty()) {
            status.setText("No " + noun + " match \"" + search.getText().toString().trim() + "\"");
            status.setVisibility(View.VISIBLE);
        } else status.setVisibility(View.GONE);
    }

    // ---- sections -------------------------------------------------------------------------

    private TextView tab(String label, Runnable click) {
        TextView v = new TextView(this);
        v.setText(label);
        v.setTextSize(19);
        v.setTypeface(Typeface.DEFAULT_BOLD);
        v.setPadding(dp(20), dp(10), dp(20), dp(10));
        v.setFocusable(true);
        v.setClickable(true);
        v.setOnClickListener(x -> click.run());
        v.setOnFocusChangeListener((x, has) -> styleTabs());
        return v;
    }

    private void styleTabs() {
        styleTab(tabAll, !showFavs);
        styleTab(tabFav, showFavs);
        tabFav.setText("★ Favourites" + (favs.isEmpty() ? "" : " (" + favs.size() + ")"));
    }

    private void styleTab(TextView v, boolean on) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(on ? accent : 0xFF2A1F3D);
        g.setCornerRadius(dp(24));
        if (v.isFocused()) g.setStroke(dp(3), Color.WHITE);
        v.setBackground(g);
        v.setTextColor(on ? Color.WHITE : 0xFFC9BEDD);
    }

    private void setSection(boolean favourites) {
        showFavs = favourites;
        styleTabs();
        filter();
        grid.setSelection(0);
    }

    // ---- favourites ----------------------------------------------------------------------------

    private void loadFavs() {
        favs.clear();
        try {
            JSONArray a = new JSONArray(favPrefs.getString("list", "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                favs.add(new Movie(o.optInt("id"), o.optString("title"), o.optString("icon"), o.optString("ext"), o.optLong("added")));
            }
        } catch (Exception ignored) { }
    }

    private void saveFavs() {
        JSONArray a = new JSONArray();
        for (Movie m : favs) {
            try { a.put(new JSONObject().put("id", m.id).put("title", m.title).put("icon", m.icon).put("ext", m.ext).put("added", m.added)); }
            catch (Exception ignored) { }
        }
        favPrefs.edit().putString("list", a.toString()).apply();
    }

    private boolean isFav(Movie m) {
        for (Movie f : favs) if (f.id == m.id) return true;
        return false;
    }

    private void toggleFav(Movie m) {
        if (isFav(m)) {
            for (int i = favs.size() - 1; i >= 0; i--) if (favs.get(i).id == m.id) favs.remove(i);
            android.widget.Toast.makeText(this, "Removed from favourites", android.widget.Toast.LENGTH_SHORT).show();
        } else {
            favs.add(0, m);
            android.widget.Toast.makeText(this, "Added to favourites", android.widget.Toast.LENGTH_SHORT).show();
        }
        saveFavs();
        styleTabs();
        int keep = grid.getSelectedItemPosition();
        filter();
        if (!movies.isEmpty()) {
            grid.requestFocus();
            grid.setSelection(Math.max(0, Math.min(keep, movies.size() - 1)));
        }
    }

    /** The pop-up when a film is chosen: Play, or add to / remove from favourites. */
    private void choose(Movie m) {
        // fit the pop-up to the screen: a phone held sideways is short, so shrink things there
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        float wDp = dm.widthPixels / dm.density, hDp = dm.heightPixels / dm.density;
        boolean small = hDp < 480;   // phones sideways are ~360-420dp tall; the Shield is 540
        int posterW = small ? 104 : 170;
        int boxW = (int) Math.min(480, wDp - posterW - 130);
        Dialog d = new Dialog(this);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.HORIZONTAL);
        outer.setPadding(dp(small ? 18 : 28), dp(small ? 16 : 28), dp(small ? 20 : 32), dp(small ? 16 : 28));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(series ? 0xFF0E2226 : 0xFF1E1530);
        bg.setCornerRadius(dp(24));
        outer.setBackground(bg);
        android.widget.ImageView poster = new android.widget.ImageView(this);
        poster.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
        poster.setClipToOutline(true);
        GradientDrawable pbg = new GradientDrawable();
        pbg.setColor(0xFF2A1F3D);
        pbg.setCornerRadius(dp(12));
        poster.setBackground(pbg);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(dp(posterW), dp(posterW * 1.5f));
        plp.setMargins(0, 0, dp(28), 0);
        outer.addView(poster, plp);
        Logos.show(m.icon, poster, null);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        outer.addView(box, new LinearLayout.LayoutParams(dp(boxW), -2));
        TextView name = new TextView(this);
        name.setText(m.title);
        name.setTextSize(small ? 19 : 24);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        name.setTextColor(Color.WHITE);
        name.setMaxLines(2);
        name.setEllipsize(TextUtils.TruncateAt.END);
        name.setPadding(dp(4), 0, dp(4), dp(6));
        box.addView(name);
        TextView meta = new TextView(this);
        meta.setTextSize(16);
        meta.setTextColor(0xFFFBBF24);
        meta.setPadding(dp(4), 0, dp(4), dp(8));
        meta.setVisibility(View.GONE);
        box.addView(meta);
        TextView plot = new TextView(this);
        plot.setTextSize(16);
        plot.setTextColor(0xFFD8CFEA);
        plot.setMaxLines(small ? 3 : 6);
        plot.setEllipsize(TextUtils.TruncateAt.END);
        plot.setLineSpacing(0, 1.15f);
        plot.setPadding(dp(4), 0, dp(4), dp(small ? 10 : 16));
        if (small) plot.setTextSize(14);
        plot.setText("Loading description…");
        box.addView(plot);
        describe(m, meta, plot);
        TextView play = popButton(series ? "▶   Episodes" : "▶   Play", accent);
        boolean fav = isFav(m);
        TextView favBtn = popButton(fav ? "✕   Remove from favourites" : "★   Add to favourites", fav ? 0xFF7F1D1D : 0xFF3B2A57);
        play.setOnClickListener(v -> { d.dismiss(); play(m); });
        favBtn.setOnClickListener(v -> { d.dismiss(); toggleFav(m); });
        if (small) {
            // side by side so both buttons fit on a phone
            play.setTextSize(17);
            favBtn.setTextSize(17);
            favBtn.setText(fav ? "✕  Remove favourite" : "★  Favourite");
            play.setGravity(Gravity.CENTER);
            favBtn.setGravity(Gravity.CENTER);
            play.setPadding(dp(10), 0, dp(10), 0);
            favBtn.setPadding(dp(10), 0, dp(10), 0);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams a1 = new LinearLayout.LayoutParams(0, dp(52), 1);
            a1.setMargins(0, 0, dp(10), 0);
            row.addView(play, a1);
            row.addView(favBtn, new LinearLayout.LayoutParams(0, dp(52), 1));
            box.addView(row, new LinearLayout.LayoutParams(-1, -2));
        } else {
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(Math.min(dp(420), dp(boxW)), dp(64));
            bp.setMargins(0, dp(8), 0, dp(8));
            box.addView(play, bp);
            LinearLayout.LayoutParams fp = new LinearLayout.LayoutParams(Math.min(dp(420), dp(boxW)), dp(64));
            fp.setMargins(0, dp(8), 0, dp(8));
            box.addView(favBtn, fp);
        }
        d.setContentView(outer);
        if (d.getWindow() != null) d.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        d.show();
        play.requestFocus();
    }

    private static final Map<String, String[]> details = new java.util.HashMap<>();

    /** Year, genre, rating, length and the plot, from the IPTV account's own film information. */
    private void describe(Movie m, TextView meta, TextView plot) {
        String key = kind + m.id;
        String[] got = details.get(key);
        if (got != null) { fill(got, meta, plot); return; }
        Store st = new Store(this);
        bg.execute(() -> {
            String[] r = {"", ""};
            try {
                JSONObject o = series ? Xtream.seriesInfo(st, m.id) : Xtream.vodInfo(st, m.id);
                JSONObject info = o.optJSONObject("info");
                if (info != null) {
                    List<String> bits = new ArrayList<>();
                    String date = first(info, "releasedate", "releaseDate", "release_date", "year");
                    if (date.length() >= 4 && date.substring(0, 4).matches("\\d{4}")) bits.add(date.substring(0, 4));
                    String genre = first(info, "genre");
                    if (!genre.isEmpty()) bits.add(genre.replace(" / ", ", "));
                    try {
                        String r10 = first(info, "rating"), r5 = first(info, "rating_5based");
                        double v = !r10.isEmpty() ? Double.parseDouble(r10) : !r5.isEmpty() ? Double.parseDouble(r5) * 2 : 0;
                        if (v > 0) bits.add("★ " + String.format(Locale.UK, "%.1f", v));
                    } catch (Exception ignored) { }
                    int secs = info.optInt("duration_secs", 0);
                    if (secs > 0) bits.add(secs / 3600 > 0 ? (secs / 3600) + "h " + (secs % 3600 / 60) + "m" : (secs / 60) + " min");
                    r[0] = TextUtils.join("   ·   ", bits);
                    r[1] = first(info, "plot", "description", "overview");
                }
            } catch (Exception ignored) { }
            h.post(() -> { details.put(key, r); fill(r, meta, plot); });
        });
    }

    private static String first(JSONObject o, String... keys) {
        for (String k : keys) {
            String v = o.optString(k, "").trim();
            if (!v.isEmpty() && !v.equalsIgnoreCase("null") && !v.equals("0")) return v;
        }
        return "";
    }

    private void fill(String[] r, TextView meta, TextView plot) {
        meta.setText(r[0]);
        meta.setVisibility(r[0].isEmpty() ? View.GONE : View.VISIBLE);
        plot.setText(r[1].isEmpty() ? "No description available." : r[1]);
    }

    private TextView popButton(String label, int color) {
        TextView b = new TextView(this);
        b.setText(label);
        b.setTextSize(21);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setTextColor(Color.WHITE);
        b.setGravity(Gravity.CENTER_VERTICAL);
        b.setPadding(dp(24), 0, dp(24), 0);
        b.setFocusable(true);
        b.setClickable(true);
        Runnable paint = () -> {
            GradientDrawable g = new GradientDrawable();
            g.setColor(color);
            g.setCornerRadius(dp(16));
            if (b.isFocused()) g.setStroke(dp(4), Color.WHITE);
            b.setBackground(g);
        };
        paint.run();
        b.setOnFocusChangeListener((v, has) -> paint.run());
        return b;
    }

    private void hideKeyboard() {
        InputMethodManager im = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (im != null) im.hideSoftInputFromWindow(search.getWindowToken(), 0);
    }

    private void play(Movie m) {
        if (series) {
            Intent si = new Intent(this, SeriesActivity.class);
            si.putExtra("id", m.id);
            si.putExtra("title", m.title);
            startActivity(si);
            return;
        }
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
