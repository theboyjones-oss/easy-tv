package org.easytv.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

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
 * A poster wall of everything in the IPTV account, with search, sorting, categories, "continue
 * watching" and favourites. Used for both Movies and TV Series (intent extra "kind").
 */
public class MoviesActivity extends Activity {
    static final class Movie {
        final int id; final String title; final String icon; final String ext; final long added;
        final double rating; final String cat;
        Movie(int id, String title, String icon, String ext, long added, double rating, String cat) {
            this.id = id; this.title = title; this.icon = icon; this.ext = ext; this.added = added; this.rating = rating; this.cat = cat;
        }
    }

    private static final int ALL = 0, CONTINUE = 1, FAVS = 2;
    private static final String[] SORTS = {"Newest", "A–Z", "Top rated"};
    private static final long WEEK = 7L * 24 * 3600;

    private static final Map<String, List<Movie>> cached = new java.util.HashMap<>();
    private static final Map<String, Long> cachedAt = new java.util.HashMap<>();

    private static final Pattern ADULT = Pattern.compile("(?i)(adult|xxx|18\\+|\\bporn|\\bsex\\b|for adults)");
    private static final Pattern PREFIX = Pattern.compile("^\\s*(\\|[^|]{1,8}\\||[A-Za-z]{2,4}\\s*[:|\\-]\\s+|\\[[^\\]]{1,8}\\]\\s*)");

    private String kind, noun;
    private boolean series, loadFailed;
    private int accent, section = ALL, sort = 0;

    private final List<Movie> all = new ArrayList<>();
    private final List<Movie> favs = new ArrayList<>();
    private final List<Movie> movies = new ArrayList<>();
    private SharedPreferences favPrefs, resume, seriesProgress, seriesTime, ui;

    private EditText search;
    private TextView tabAll, tabCont, tabFav, sortBtn, status, count;
    private GridView grid;
    private Adapter adapter;
    private int colW;
    private final ExecutorService bg = Executors.newSingleThreadExecutor();
    private final Handler h = new Handler(Looper.getMainLooper());
    private final Runnable doFilter = this::filter;

    private int dp(float v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        kind = "series".equals(getIntent().getStringExtra("kind")) ? "series" : "movie";
        series = kind.equals("series");
        noun = series ? "series" : "films";
        accent = series ? 0xFF0F766E : 0xFF6D28D9;
        favPrefs = getSharedPreferences(series ? "favourites_series" : "favourites", MODE_PRIVATE);
        resume = getSharedPreferences("resume", MODE_PRIVATE);
        seriesProgress = getSharedPreferences("series_progress", MODE_PRIVATE);
        seriesTime = getSharedPreferences("series_time", MODE_PRIVATE);
        ui = getSharedPreferences("ui_" + kind, MODE_PRIVATE);
        sort = Math.max(0, Math.min(2, ui.getInt("sort", 0)));

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(series ? 0xFF07161A : 0xFF120B1C);
        root.setPadding(dp(40), dp(20), dp(40), 0);

        LinearLayout row1 = new LinearLayout(this);
        row1.setGravity(Gravity.CENTER_VERTICAL);
        TextView t = new TextView(this);
        t.setText(series ? "TV Series" : "Movies");
        t.setTextSize(32);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setTextColor(Color.WHITE);
        row1.addView(t);
        tabAll = pill(series ? "All series" : "All films", () -> setSection(ALL));
        tabCont = pill("▶ Continue watching", () -> setSection(CONTINUE));
        tabFav = pill("★ Favourites", () -> setSection(FAVS));
        addPill(row1, tabAll, 28);
        addPill(row1, tabCont, 12);
        addPill(row1, tabFav, 12);
        row1.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
        count = new TextView(this);
        count.setTextSize(18);
        count.setTextColor(0xFFA79BBF);
        row1.addView(count);
        root.addView(row1);

        LinearLayout row2 = new LinearLayout(this);
        row2.setGravity(Gravity.CENTER_VERTICAL);
        row2.setPadding(0, dp(12), 0, 0);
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
        search.setPadding(dp(22), dp(14), dp(22), dp(14));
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
        row2.addView(search, new LinearLayout.LayoutParams(0, -2, 1));
        sortBtn = pill("", this::nextSort);
        addPill(row2, sortBtn, 20);
        root.addView(row2);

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
            @Override public void onScroll(AbsListView v, int first, int visible, int total) {
                int end = Math.min(total, first + visible * 3);   // the next two screens of posters, ahead of time
                for (int i = first + visible; i < end && i < movies.size(); i++) Logos.prefetch(movies.get(i).icon);
            }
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
        loadFavs();
        styleControls();
        load();
    }

    private boolean resumedOnce;

    @Override
    protected void onResume() {
        super.onResume();
        if (resumedOnce) {   // back from a film: continue-watching and progress bars may have changed
            int keep = grid.getSelectedItemPosition();
            filter();
            if (keep >= 0 && keep < movies.size()) grid.setSelection(keep);
        }
        resumedOnce = true;
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        bg.shutdownNow();
    }

    private static final java.util.Set<String> FIELDS = new java.util.HashSet<>(java.util.Arrays.asList(
            "name", "stream_id", "series_id", "stream_icon", "cover", "container_extension", "added",
            "last_modified", "rating", "rating_5based", "category_id", "is_adult"));

    /**
     * Shows the saved copy straight away (if there is one), then quietly fetches a fresh list
     * from the server in the background and swaps it in.
     */
    private void load() {
        List<Movie> c = cached.get(kind);
        Long at = cachedAt.get(kind);
        if (c != null && at != null && System.currentTimeMillis() - at < 6 * 3600_000L) { show(c); return; }
        Store st = new Store(this);
        boolean hadMem = c != null;
        if (hadMem) show(c);
        bg.execute(() -> {
            List<Movie> disk = hadMem ? null : readDisk();
            if (disk != null && !disk.isEmpty()) h.post(() -> { cached.put(kind, disk); show(disk); });
            final boolean showing = hadMem || (disk != null && !disk.isEmpty());
            try {
                Map<String, String> cats = series ? Xtream.seriesCategories(st) : Xtream.vodCategories(st);
                List<Movie> l = new ArrayList<>();
                Xtream.readList(st, series ? "get_series" : "get_vod_streams", FIELDS, o -> {
                    String name = o.get("name");
                    if (name == null) return;
                    String cat = cats.get(o.get("category_id"));
                    if ("1".equals(o.get("is_adult")) || (cat != null && ADULT.matcher(cat).find()) || ADULT.matcher(name).find()) return;
                    String title = PREFIX.matcher(name).replaceFirst("").trim();
                    if (title.isEmpty()) title = name;
                    long added = parseLong(o.get(series ? "last_modified" : "added"));
                    double rating = parseDouble(o.get("rating"));
                    if (rating <= 0) rating = parseDouble(o.get("rating_5based")) * 2;
                    int id = (int) parseLong(o.get(series ? "series_id" : "stream_id"));
                    if (id == 0) return;
                    String icon = o.get(series ? "cover" : "stream_icon");
                    String ext = series ? "" : o.get("container_extension");
                    l.add(new Movie(id, title, icon == null ? "" : icon, ext == null ? "" : ext, added, rating, ""));
                });
                writeDisk(l);
                h.post(() -> {
                    cached.put(kind, l);
                    cachedAt.put(kind, System.currentTimeMillis());
                    if (!showing) show(l); else swapIn(l);
                });
            } catch (Throwable e) {
                h.post(() -> {
                    if (!showing) { loadFailed = true; filter(); }
                });
            }
        });
    }

    private static long parseLong(String s) {
        if (s == null) return 0;
        try { return Long.parseLong(s.trim()); } catch (Exception e) {
            try { return (long) Double.parseDouble(s.trim()); } catch (Exception e2) { return 0; }
        }
    }

    private static double parseDouble(String s) {
        if (s == null) return 0;
        try { return Double.parseDouble(s.trim()); } catch (Exception e) { return 0; }
    }

    /** Replaces the list with a fresher one without jumping her back to the top. */
    private void swapIn(List<Movie> l) {
        all.clear();
        all.addAll(l);
        int keep = grid.getSelectedItemPosition();
        filter();
        if (keep >= 0 && keep < movies.size()) grid.setSelection(keep);
    }

    private java.io.File diskFile() { return new java.io.File(getFilesDir(), "list_" + kind + ".bin"); }

    private List<Movie> readDisk() {
        java.io.File f = diskFile();
        if (!f.exists()) return null;
        try (java.io.DataInputStream in = new java.io.DataInputStream(new java.io.BufferedInputStream(new java.io.FileInputStream(f), 65536))) {
            if (in.readInt() != 1) return null;
            int n = in.readInt();
            List<Movie> l = new ArrayList<>(n);
            for (int i = 0; i < n; i++) {
                l.add(new Movie(in.readInt(), in.readUTF(), in.readUTF(), in.readUTF(), in.readLong(), in.readDouble(), ""));
            }
            return l;
        } catch (Throwable e) {
            return null;
        }
    }

    private void writeDisk(List<Movie> l) {
        java.io.File tmp = new java.io.File(getFilesDir(), "list_" + kind + ".tmp");
        try (java.io.DataOutputStream out = new java.io.DataOutputStream(new java.io.BufferedOutputStream(new java.io.FileOutputStream(tmp), 65536))) {
            out.writeInt(1);
            out.writeInt(l.size());
            for (Movie m : l) {
                out.writeInt(m.id);
                out.writeUTF(cut(m.title));
                out.writeUTF(cut(m.icon));
                out.writeUTF(cut(m.ext));
                out.writeLong(m.added);
                out.writeDouble(m.rating);
            }
        } catch (Throwable e) {
            tmp.delete();
            return;
        }
        tmp.renameTo(diskFile());
    }

    private static String cut(String s) { return s == null ? "" : s.length() > 2000 ? s.substring(0, 2000) : s; }

    private void show(List<Movie> l) {
        all.clear();
        all.addAll(l);
        filter();
        if (!movies.isEmpty()) { grid.requestFocus(); grid.setSelection(0); }
    }

    private static String norm(String s) {
        return s.toLowerCase(Locale.UK).replace("&", " and ").replaceAll("[^a-z0-9]+", " ").trim();
    }

    /** When she last watched it, or 0 if it isn't part-watched. */
    private long watchedAt(Movie m) {
        String k = String.valueOf(m.id);
        if (series) return seriesProgress.contains(k) ? seriesTime.getLong(k, 1) : 0;
        return resume.contains(k) ? resume.getLong("t" + k, 1) : 0;
    }

    private List<Movie> continueList() {
        List<Movie> l = new ArrayList<>();
        java.util.Set<Integer> seen = new java.util.HashSet<>();
        for (Movie m : all) if (watchedAt(m) > 0 && seen.add(m.id)) l.add(m);
        for (Movie m : favs) if (watchedAt(m) > 0 && seen.add(m.id)) l.add(m);
        l.sort((x, y) -> Long.compare(watchedAt(y), watchedAt(x)));
        return l;
    }

    private void filter() {
        List<Movie> src = section == FAVS ? favs : section == CONTINUE ? continueList() : all;
        String q = norm(search.getText().toString());
        String[] words = q.isEmpty() ? new String[0] : q.split(" ");
        movies.clear();
        for (Movie m : src) {
            if (words.length > 0) {
                String t = " " + norm(m.title) + " ";
                boolean ok = true;
                for (String w : words) if (!t.contains(w)) { ok = false; break; }
                if (!ok) continue;
            }
            movies.add(m);
        }
        if (section != CONTINUE) {   // continue-watching stays most-recent first
            if (sort == 0) movies.sort((x, y) -> Long.compare(y.added, x.added));
            else if (sort == 1) movies.sort((x, y) -> norm(x.title).compareTo(norm(y.title)));
            else movies.sort((x, y) -> Double.compare(y.rating, x.rating));
        }
        adapter.notifyDataSetChanged();
        styleControls();

        if (section == ALL && all.isEmpty()) {
            status.setText(loadFailed ? "Couldn't load the " + noun + ".\nCheck the internet and try again." : "Loading " + noun + "…");
            status.setVisibility(View.VISIBLE);
            count.setText("");
            return;
        }
        String unit = section == FAVS ? " favourites" : section == CONTINUE ? " to carry on" : " " + noun;
        boolean narrowed = !q.isEmpty();
        count.setText(src.isEmpty() ? "" : narrowed ? movies.size() + " of " + src.size() : src.size() + unit);
        if (src.isEmpty()) {
            status.setText(section == FAVS
                    ? "No favourites yet.\nPress OK on " + (series ? "a series" : "a film") + " and choose Add to favourites."
                    : section == CONTINUE ? "Nothing to carry on with yet.\nAnything stopped partway through will appear here."
                    : "No " + noun + " found on this TV service.");
            status.setVisibility(View.VISIBLE);
        } else if (movies.isEmpty()) {
            status.setText("Nothing matches \"" + search.getText().toString().trim() + "\"");
            status.setVisibility(View.VISIBLE);
        } else status.setVisibility(View.GONE);
    }

    private TextView pill(String label, Runnable click) {
        TextView v = new TextView(this);
        v.setText(label);
        v.setTextSize(18);
        v.setTypeface(Typeface.DEFAULT_BOLD);
        v.setPadding(dp(18), dp(10), dp(18), dp(10));
        v.setSingleLine(true);
        v.setFocusable(true);
        v.setClickable(true);
        v.setOnClickListener(x -> click.run());
        v.setOnFocusChangeListener((x, has) -> styleControls());
        return v;
    }

    private void addPill(LinearLayout row, TextView v, int leftDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.setMargins(dp(leftDp), 0, 0, 0);
        row.addView(v, lp);
    }

    private void stylePill(TextView v, boolean on) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(on ? accent : 0xFF2A1F3D);
        g.setCornerRadius(dp(24));
        if (v.isFocused()) g.setStroke(dp(3), Color.WHITE);
        v.setBackground(g);
        v.setTextColor(on ? Color.WHITE : 0xFFC9BEDD);
    }

    private void styleControls() {
        if (tabAll == null || sortBtn == null) return;
        stylePill(tabAll, section == ALL);
        stylePill(tabCont, section == CONTINUE);
        stylePill(tabFav, section == FAVS);
        tabFav.setText("★ Favourites" + (favs.isEmpty() ? "" : " (" + favs.size() + ")"));
        sortBtn.setText("Sort: " + SORTS[sort]);
        stylePill(sortBtn, false);
    }

    private void setSection(int s) {
        section = s;
        filter();
        grid.setSelection(0);
    }

    private void nextSort() {
        sort = (sort + 1) % SORTS.length;
        ui.edit().putInt("sort", sort).apply();
        filter();
        grid.setSelection(0);
    }

    private void hideKeyboard() {
        InputMethodManager im = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (im != null) im.hideSoftInputFromWindow(search.getWindowToken(), 0);
    }

    private void loadFavs() {
        favs.clear();
        try {
            JSONArray a = new JSONArray(favPrefs.getString("list", "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                favs.add(new Movie(o.optInt("id"), o.optString("title"), o.optString("icon"), o.optString("ext"),
                        o.optLong("added"), o.optDouble("rating", 0), o.optString("cat")));
            }
        } catch (Exception ignored) { }
    }

    private void saveFavs() {
        JSONArray a = new JSONArray();
        for (Movie m : favs) {
            try {
                a.put(new JSONObject().put("id", m.id).put("title", m.title).put("icon", m.icon).put("ext", m.ext)
                        .put("added", m.added).put("rating", m.rating).put("cat", m.cat));
            } catch (Exception ignored) { }
        }
        favPrefs.edit().putString("list", a.toString()).apply();
    }

    private boolean isFav(Movie m) {
        for (Movie f : favs) if (f.id == m.id) return true;
        return false;
    }

    private void refreshKeepingPlace() {
        int keep = grid.getSelectedItemPosition();
        filter();
        if (!movies.isEmpty()) {
            grid.requestFocus();
            grid.setSelection(Math.max(0, Math.min(keep, movies.size() - 1)));
        }
    }

    private void toggleFav(Movie m) {
        if (isFav(m)) {
            for (int i = favs.size() - 1; i >= 0; i--) if (favs.get(i).id == m.id) favs.remove(i);
            Toast.makeText(this, "Removed from favourites", Toast.LENGTH_SHORT).show();
        } else {
            favs.add(0, m);
            Toast.makeText(this, "Added to favourites", Toast.LENGTH_SHORT).show();
        }
        saveFavs();
        refreshKeepingPlace();
    }

    private void forget(Movie m) {
        String k = String.valueOf(m.id);
        if (series) {
            seriesProgress.edit().remove(k).apply();
            seriesTime.edit().remove(k).apply();
        } else resume.edit().remove(k).remove("t" + k).remove("d" + k).apply();
        Toast.makeText(this, "Removed from Continue watching", Toast.LENGTH_SHORT).show();
        refreshKeepingPlace();
    }

    /** The pop-up when something is chosen: Play/Episodes, favourites, and (in Continue) remove. */
    private void choose(Movie m) {
        Dialog d = new Dialog(this);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.HORIZONTAL);
        outer.setPadding(dp(28), dp(28), dp(32), dp(28));
        GradientDrawable bgd = new GradientDrawable();
        bgd.setColor(series ? 0xFF0E2226 : 0xFF1E1530);
        bgd.setCornerRadius(dp(24));
        outer.setBackground(bgd);
        ImageView poster = new ImageView(this);
        poster.setScaleType(ImageView.ScaleType.CENTER_CROP);
        poster.setClipToOutline(true);
        GradientDrawable pbg = new GradientDrawable();
        pbg.setColor(0xFF2A1F3D);
        pbg.setCornerRadius(dp(12));
        poster.setBackground(pbg);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(dp(170), dp(255));
        plp.setMargins(0, 0, dp(28), 0);
        outer.addView(poster, plp);
        Logos.show(m.icon, poster, null);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        outer.addView(box, new LinearLayout.LayoutParams(dp(480), -2));
        TextView name = new TextView(this);
        name.setText(m.title);
        name.setTextSize(24);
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
        plot.setMaxLines(section == CONTINUE ? 4 : 6);
        plot.setEllipsize(TextUtils.TruncateAt.END);
        plot.setLineSpacing(0, 1.15f);
        plot.setPadding(dp(4), 0, dp(4), dp(16));
        plot.setText("Loading description…");
        box.addView(plot);
        describe(m, meta, plot);

        boolean started = watchedAt(m) > 0;
        TextView play = popButton(series ? "▶   Episodes" : started ? "▶   Carry on watching" : "▶   Play", accent);
        boolean fav = isFav(m);
        TextView favBtn = popButton(fav ? "✕   Remove from favourites" : "★   Add to favourites", fav ? 0xFF7F1D1D : 0xFF3B2A57);
        play.setOnClickListener(v -> { d.dismiss(); play(m); });
        favBtn.setOnClickListener(v -> { d.dismiss(); toggleFav(m); });
        box.addView(play, buttonParams());
        box.addView(favBtn, buttonParams());
        if (section == CONTINUE) {
            TextView rm = popButton("✕   Remove from Continue watching", 0xFF4B3B2A);
            rm.setOnClickListener(v -> { d.dismiss(); forget(m); });
            box.addView(rm, buttonParams());
        }
        d.setContentView(outer);
        if (d.getWindow() != null) d.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        d.show();
        play.requestFocus();
    }

    private LinearLayout.LayoutParams buttonParams() {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(440), dp(60));
        p.setMargins(0, dp(6), 0, dp(6));
        return p;
    }

    private static final Map<String, String[]> details = new java.util.HashMap<>();

    /** Year, genre, rating, length and the plot, from the IPTV account's own information. */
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
        b.setTextSize(20);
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
            int w = colW - dp(12);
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
                TextView badge = new TextView(MoviesActivity.this);
                badge.setText("NEW");
                badge.setTextSize(12);
                badge.setTypeface(Typeface.DEFAULT_BOLD);
                badge.setTextColor(Color.WHITE);
                badge.setPadding(dp(8), dp(3), dp(8), dp(3));
                GradientDrawable bb = new GradientDrawable();
                bb.setColor(0xFFDC2626);
                bb.setCornerRadius(dp(6));
                badge.setBackground(bb);
                FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START);
                blp.setMargins(dp(6), dp(6), 0, 0);
                frame.addView(badge, blp);
                View bar = new View(MoviesActivity.this);
                bar.setBackgroundColor(0xFFFBBF24);
                frame.addView(bar, new FrameLayout.LayoutParams(0, dp(5), Gravity.BOTTOM | Gravity.START));
                l.addView(frame, new LinearLayout.LayoutParams(w, (int) (w * 1.5f)));
                TextView title = new TextView(MoviesActivity.this);
                title.setTextSize(14);
                title.setTextColor(Color.WHITE);
                title.setMaxLines(2);
                title.setEllipsize(TextUtils.TruncateAt.END);
                title.setPadding(0, dp(6), 0, 0);
                l.addView(title, new LinearLayout.LayoutParams(w, -2));
                l.setTag(new Object[]{img, title, fallback, badge, bar});
                v = l;
            }
            Object[] tag = (Object[]) v.getTag();
            Movie m = movies.get(i);
            ((TextView) tag[1]).setText(m.title);
            ((TextView) tag[2]).setText(m.title);
            long now = System.currentTimeMillis() / 1000;
            boolean isNew = m.added > 0 && now - m.added < WEEK;
            ((View) tag[3]).setVisibility(isNew ? View.VISIBLE : View.GONE);
            View bar = (View) tag[4];
            float frac = 0;
            if (!series) {   // how far through a part-watched film she is
                String k = String.valueOf(m.id);
                long pos = resume.getLong(k, 0), dur = resume.getLong("d" + k, 0);
                if (pos > 0 && dur > 0) frac = Math.min(1f, pos / (float) dur);
            }
            bar.getLayoutParams().width = Math.max(1, (int) (w * frac));
            bar.setVisibility(frac > 0 ? View.VISIBLE : View.GONE);
            bar.requestLayout();
            Logos.show(m.icon, (ImageView) tag[0], null);
            return v;
        }
    }
}
