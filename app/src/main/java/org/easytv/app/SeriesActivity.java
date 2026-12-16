package org.easytv.app;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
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
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * One series: season buttons along the top, episodes underneath. OK plays an episode and the next
 * one follows on automatically. It reopens on the last episode she watched.
 */
public class SeriesActivity extends Activity {
    private static final int ACCENT = 0xFF0F766E;

    static final class Ep {
        final int id; final int num; final String title; final String ext; final String extra;
        Ep(int id, int num, String title, String ext, String extra) { this.id = id; this.num = num; this.title = title; this.ext = ext; this.extra = extra; }
    }

    private final List<String> seasonNames = new ArrayList<>();
    private final List<List<Ep>> seasons = new ArrayList<>();
    private final List<TextView> chips = new ArrayList<>();
    private int season = 0, lastSeason = -1, lastEp = -1;
    private int seriesId;
    private String seriesTitle;

    private LinearLayout chipRow;
    private ListView list;
    private TextView status;
    private EpAdapter adapter;
    private SharedPreferences progress;
    private final ExecutorService bg = Executors.newSingleThreadExecutor();
    private final Handler h = new Handler(Looper.getMainLooper());

    private int dp(float v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        seriesId = getIntent().getIntExtra("id", 0);
        seriesTitle = getIntent().getStringExtra("title");
        progress = getSharedPreferences("series_progress", MODE_PRIVATE);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF07161A);
        root.setPadding(dp(40), dp(24), dp(40), 0);

        TextView t = new TextView(this);
        t.setText(seriesTitle);
        t.setTextSize(30);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setTextColor(Color.WHITE);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        root.addView(t);

        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        chipRow = new LinearLayout(this);
        chipRow.setOrientation(LinearLayout.HORIZONTAL);
        chipRow.setPadding(0, dp(14), 0, dp(10));
        hs.addView(chipRow);
        root.addView(hs);

        FrameLayout body = new FrameLayout(this);
        list = new ListView(this);
        list.setDivider(null);
        list.setVerticalScrollBarEnabled(false);
        GradientDrawable sel = new GradientDrawable();
        sel.setColor(0x330F766E);
        sel.setStroke(dp(4), Color.WHITE);
        sel.setCornerRadius(dp(14));
        list.setSelector(sel);
        list.setDrawSelectorOnTop(true);
        adapter = new EpAdapter();
        list.setAdapter(adapter);
        list.setOnItemClickListener((p, v, pos, id) -> play(season, pos));
        body.addView(list, new FrameLayout.LayoutParams(-1, -1));
        status = new TextView(this);
        status.setTextSize(24);
        status.setTextColor(Color.WHITE);
        status.setGravity(Gravity.CENTER);
        status.setText("Loading episodes…");
        body.addView(status, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        root.addView(body, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);

        String saved = progress.getString(String.valueOf(seriesId), "");
        if (saved.contains(":")) {
            try {
                lastSeason = Integer.parseInt(saved.split(":")[0]);
                lastEp = Integer.parseInt(saved.split(":")[1]);
            } catch (Exception ignored) { }
        }
        load();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        bg.shutdownNow();
    }

    private static final Pattern SXXEYY = Pattern.compile("(?i)s\\d{1,2}\\s*e\\d{1,3}\\s*[-–:]?\\s*");

    private String cleanTitle(String raw, int num) {
        String s = raw == null ? "" : raw.trim();
        Matcher m = SXXEYY.matcher(s);
        if (m.find()) s = s.substring(m.end()).trim();   // "Show - S01E03 - Title" -> "Title"
        if (s.isEmpty() || s.equalsIgnoreCase(seriesTitle)) s = "Episode " + num;
        return s;
    }

    private void load() {
        Store st = new Store(this);
        bg.execute(() -> {
            try {
                JSONObject info = Xtream.seriesInfo(st, seriesId);
                List<String> names = new ArrayList<>();
                List<List<Ep>> eps = new ArrayList<>();
                JSONObject byS = info.optJSONObject("episodes");
                List<Integer> keys = new ArrayList<>();
                List<JSONArray> arrays = new ArrayList<>();
                if (byS != null) {
                    Iterator<String> it = byS.keys();
                    while (it.hasNext()) {
                        String k = it.next();
                        JSONArray a = byS.optJSONArray(k);
                        if (a == null) continue;
                        int n;
                        try { n = Integer.parseInt(k.trim()); } catch (Exception e) { n = 999; }
                        int pos = 0;
                        while (pos < keys.size() && keys.get(pos) <= n) pos++;
                        keys.add(pos, n);
                        arrays.add(pos, a);
                    }
                } else {
                    JSONArray outer = info.optJSONArray("episodes");
                    if (outer != null) for (int i = 0; i < outer.length(); i++) {
                        JSONArray a = outer.optJSONArray(i);
                        if (a != null) { keys.add(i + 1); arrays.add(a); }
                    }
                }
                for (int s = 0; s < arrays.size(); s++) {
                    JSONArray a = arrays.get(s);
                    List<Ep> l = new ArrayList<>();
                    for (int i = 0; i < a.length(); i++) {
                        JSONObject e = a.optJSONObject(i);
                        if (e == null) continue;
                        int num = e.optInt("episode_num", i + 1);
                        JSONObject inf = e.optJSONObject("info");
                        String extra = "";
                        if (inf != null) {
                            String dur = inf.optString("duration", "");
                            int secs = inf.optInt("duration_secs", 0);
                            if (secs > 0) extra = (secs / 60) + " min";
                            else if (dur.matches("\\d{1,2}:\\d{2}:\\d{2}")) {
                                String[] p = dur.split(":");
                                extra = (Integer.parseInt(p[0]) * 60 + Integer.parseInt(p[1])) + " min";
                            }
                            String plot = inf.optString("plot", "").trim();
                            if (!plot.isEmpty() && !plot.equalsIgnoreCase("null")) extra = extra.isEmpty() ? plot : extra + "   ·   " + plot;
                        }
                        int epId;
                        try { epId = Integer.parseInt(e.optString("id", "0").trim()); } catch (Exception x) { continue; }
                        l.add(new Ep(epId, num,
                                cleanTitle(e.optString("title"), num), e.optString("container_extension"), extra));
                    }
                    l.sort((x, y) -> x.num - y.num);
                    if (l.isEmpty()) continue;
                    eps.add(l);
                    int k = keys.get(s);
                    names.add(k == 0 ? "Specials" : k == 999 ? "Extras" : "Season " + k);
                }
                h.post(() -> show(names, eps));
            } catch (Exception e) {
                h.post(() -> status.setText("Couldn't load this series.\nCheck the internet and try again."));
            }
        });
    }

    private void show(List<String> names, List<List<Ep>> eps) {
        seasonNames.clear();
        seasonNames.addAll(names);
        seasons.clear();
        seasons.addAll(eps);
        if (seasons.isEmpty()) { status.setText("No episodes found for this series."); return; }
        status.setVisibility(View.GONE);
        chipRow.removeAllViews();
        chips.clear();
        for (int i = 0; i < seasonNames.size(); i++) {
            final int idx = i;
            TextView c = new TextView(this);
            c.setText(seasonNames.get(i));
            c.setTextSize(19);
            c.setTypeface(Typeface.DEFAULT_BOLD);
            c.setPadding(dp(22), dp(10), dp(22), dp(10));
            c.setFocusable(true);
            c.setClickable(true);
            c.setOnClickListener(v -> { selectSeason(idx, 0); list.requestFocus(); });
            c.setOnFocusChangeListener((v, has) -> styleChips());
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.setMargins(0, 0, dp(12), 0);
            chipRow.addView(c, lp);
            chips.add(c);
        }
        boolean resume = lastSeason >= 0 && lastSeason < seasons.size() && lastEp >= 0 && lastEp < seasons.get(lastSeason).size();
        selectSeason(resume ? lastSeason : 0, resume ? lastEp : 0);
        list.requestFocus();
    }

    private void selectSeason(int s, int ep) {
        season = s;
        styleChips();
        adapter.notifyDataSetChanged();
        list.setSelection(ep);
    }

    private void styleChips() {
        for (int i = 0; i < chips.size(); i++) {
            TextView c = chips.get(i);
            GradientDrawable g = new GradientDrawable();
            g.setColor(i == season ? ACCENT : 0xFF16302F);
            g.setCornerRadius(dp(24));
            if (c.isFocused()) g.setStroke(dp(3), Color.WHITE);
            c.setBackground(g);
            c.setTextColor(i == season ? Color.WHITE : 0xFFB7D3CF);
        }
    }

    private void play(int s, int i) {
        Ep e = seasons.get(s).get(i);
        lastSeason = s;
        lastEp = i;
        progress.edit().putString(String.valueOf(seriesId), s + ":" + i).apply();
        getSharedPreferences("series_time", MODE_PRIVATE).edit().putLong(String.valueOf(seriesId), System.currentTimeMillis()).apply();
        adapter.notifyDataSetChanged();
        Intent in = new Intent(this, MoviePlayerActivity.class);
        in.putExtra("id", e.id);
        in.putExtra("ext", e.ext);
        in.putExtra("title", seriesTitle + "\n" + seasonNames.get(s) + ", episode " + e.num);
        in.putExtra("episode", true);
        startActivityForResult(in, 1);
    }

    /** When an episode finishes, the next one starts by itself. */
    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != 1 || res != RESULT_OK || data == null || !data.getBooleanExtra("ended", false)) return;
        int s = lastSeason, i = lastEp + 1;
        if (s < 0) return;
        if (i >= seasons.get(s).size()) { s++; i = 0; }
        if (s >= seasons.size()) return;   // that was the last episode
        selectSeason(s, i);
        countdown(s, i);
    }

    /** "Next episode in 10…" with Play now / Cancel, then it starts by itself. */
    private void countdown(int s, int i) {
        Ep e = seasons.get(s).get(i);
        android.app.Dialog d = new android.app.Dialog(this);
        d.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(32), dp(28), dp(32), dp(28));
        GradientDrawable bgd = new GradientDrawable();
        bgd.setColor(0xFF0E2226);
        bgd.setCornerRadius(dp(24));
        box.setBackground(bgd);
        TextView what = new TextView(this);
        what.setText(seasonNames.get(s) + ", episode " + e.num + "\n" + e.title);
        what.setTextSize(22);
        what.setTypeface(Typeface.DEFAULT_BOLD);
        what.setTextColor(Color.WHITE);
        box.addView(what);
        TextView when = new TextView(this);
        when.setTextSize(18);
        when.setTextColor(0xFF5EEAD4);
        when.setPadding(0, dp(8), 0, dp(18));
        box.addView(when);
        LinearLayout row = new LinearLayout(this);
        TextView now = dlgButton("▶  Play now", ACCENT);
        TextView cancel = dlgButton("Cancel", 0xFF16302F);
        LinearLayout.LayoutParams a = new LinearLayout.LayoutParams(dp(220), dp(58));
        a.setMargins(0, 0, dp(16), 0);
        row.addView(now, a);
        row.addView(cancel, new LinearLayout.LayoutParams(dp(180), dp(58)));
        box.addView(row);
        d.setContentView(box);
        if (d.getWindow() != null) d.getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        final int[] left = {10};
        final Runnable[] step = new Runnable[1];
        step[0] = () -> {
            if (left[0] <= 0) { d.dismiss(); play(s, i); return; }
            when.setText("Next episode in " + left[0] + "…");
            left[0]--;
            h.postDelayed(step[0], 1000);
        };
        now.setOnClickListener(v -> { h.removeCallbacks(step[0]); d.dismiss(); play(s, i); });
        cancel.setOnClickListener(v -> { h.removeCallbacks(step[0]); d.dismiss(); });
        d.setOnCancelListener(x -> h.removeCallbacks(step[0]));
        d.show();
        now.requestFocus();
        step[0].run();
    }

    private TextView dlgButton(String label, int color) {
        TextView b = new TextView(this);
        b.setText(label);
        b.setTextSize(19);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setTextColor(Color.WHITE);
        b.setGravity(Gravity.CENTER);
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

    private final class EpAdapter extends BaseAdapter {
        @Override public int getCount() { return seasons.isEmpty() ? 0 : seasons.get(season).size(); }
        @Override public Object getItem(int i) { return seasons.get(season).get(i); }
        @Override public long getItemId(int i) { return seasons.get(season).get(i).id; }

        @Override
        public View getView(int i, View v, ViewGroup parent) {
            if (v == null) {
                LinearLayout l = new LinearLayout(SeriesActivity.this);
                l.setOrientation(LinearLayout.VERTICAL);
                l.setPadding(dp(20), dp(14), dp(20), dp(14));
                TextView a = new TextView(SeriesActivity.this);
                a.setTextSize(21);
                a.setTypeface(Typeface.DEFAULT_BOLD);
                a.setTextColor(Color.WHITE);
                a.setSingleLine(true);
                a.setEllipsize(TextUtils.TruncateAt.END);
                TextView c = new TextView(SeriesActivity.this);
                c.setTextSize(15);
                c.setTextColor(0xFF9FB8B4);
                c.setSingleLine(true);
                c.setEllipsize(TextUtils.TruncateAt.END);
                l.addView(a);
                l.addView(c);
                l.setTag(new TextView[]{a, c});
                v = l;
            }
            TextView[] tv = (TextView[]) v.getTag();
            Ep e = seasons.get(season).get(i);
            boolean last = season == lastSeason && i == lastEp;
            tv[0].setText(e.num + ".   " + e.title + (last ? "      ● last watched" : ""));
            tv[0].setTextColor(last ? 0xFF5EEAD4 : Color.WHITE);
            tv[1].setText(e.extra);
            tv[1].setVisibility(e.extra.isEmpty() ? View.GONE : View.VISIBLE);
            return v;
        }
    }
}
