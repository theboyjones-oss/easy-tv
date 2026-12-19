package org.easytv.app;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Gareth's screen, not hers: the IPTV login and a check of which stream each Freeview channel uses.
 * OK on a channel steps through the other matching streams, then "hidden", then back to automatic.
 */
public class SetupActivity extends Activity {
    private Store store;
    private EditText server, user, pass, osKey, osUser, osPass;
    private Button connect, fmt, save;
    private TextView status;
    private ListView list;
    private String format;
    private JSONObject choices;
    private JSONArray streams;
    private Map<Integer, List<Channels.Cand>> cands;
    private final List<Integer> rows = new ArrayList<>();
    private RowAdapter adapter;
    private final ExecutorService bg = Executors.newSingleThreadExecutor();
    private final Handler h = new Handler(Looper.getMainLooper());

    private int dp(float v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private EditText field(String hint, String value, boolean password) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setText(value);
        e.setSingleLine(true);
        e.setTextSize(18);
        e.setTextColor(Color.WHITE);
        e.setHintTextColor(0xFF6B7280);
        e.setImeOptions(EditorInfo.IME_ACTION_NEXT);
        e.setInputType(password ? InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                : InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        return e;
    }

    private Button button(String label) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextSize(17);
        b.setAllCaps(false);
        return b;
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        store = new Store(this);
        format = store.format();
        choices = store.choices();

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF0E1116);
        root.setPadding(dp(36), dp(24), dp(36), dp(16));

        TextView title = new TextView(this);
        title.setText("NikiTV setup");
        title.setTextSize(28);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(Color.WHITE);
        root.addView(title);

        LinearLayout r1 = new LinearLayout(this);
        r1.setOrientation(LinearLayout.HORIZONTAL);
        server = field("Server, e.g. http://example.com:8080", store.server(), false);
        user = field("Username", store.user(), false);
        pass = field("Password", store.pass(), true);
        r1.addView(server, new LinearLayout.LayoutParams(0, -2, 2));
        r1.addView(user, new LinearLayout.LayoutParams(0, -2, 1));
        r1.addView(pass, new LinearLayout.LayoutParams(0, -2, 1));
        root.addView(r1);

        LinearLayout r2 = new LinearLayout(this);
        r2.setOrientation(LinearLayout.HORIZONTAL);
        r2.setGravity(Gravity.CENTER_VERTICAL);
        connect = button("Connect");
        fmt = button("");
        save = button("Save & watch TV");
        status = new TextView(this);
        status.setTextSize(17);
        status.setTextColor(0xFFD1D5DB);
        status.setPadding(dp(16), 0, 0, 0);
        r2.addView(connect);
        r2.addView(fmt);
        r2.addView(save);
        Button upd = button("Check for update");
        upd.setOnClickListener(v -> Updater.check(this, true));
        r2.addView(upd);
        r2.addView(status, new LinearLayout.LayoutParams(0, -2, 1));
        root.addView(r2);

        // subtitles: free key from opensubtitles.com/en/consumers; a login is optional (more downloads a day)
        LinearLayout r3 = new LinearLayout(this);
        r3.setOrientation(LinearLayout.HORIZONTAL);
        android.content.SharedPreferences sp = Subs.prefs(this);
        osKey = field(BuildConfig.OS_KEY.isEmpty() ? "OpenSubtitles API key (for subtitle downloads)" : "OpenSubtitles key: built in (type here to override)", sp.getString("key", ""), false);
        osUser = field("OpenSubtitles username (optional)", sp.getString("user", ""), false);
        osPass = field("Password (optional)", sp.getString("pass", ""), true);
        r3.addView(osKey, new LinearLayout.LayoutParams(0, -2, 2));
        r3.addView(osUser, new LinearLayout.LayoutParams(0, -2, 1));
        r3.addView(osPass, new LinearLayout.LayoutParams(0, -2, 1));
        root.addView(r3);
        showFormat();

        TextView help = new TextView(this);
        help.setText("Press OK on a channel to try the next matching stream from your service, or hide it. "
                + "\"auto\" means NikiTV picked it. Changes are kept when you Save.");
        help.setTextSize(15);
        help.setTextColor(0xFF9CA3AF);
        help.setPadding(0, dp(8), 0, dp(8));
        root.addView(help);

        list = new ListView(this);
        adapter = new RowAdapter();
        list.setAdapter(adapter);
        list.setOnItemClickListener((p, v, pos, id) -> cycle(rows.get(pos)));
        root.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));

        setContentView(root);

        connect.setOnClickListener(v -> connect());
        fmt.setOnClickListener(v -> { format = "ts".equals(format) ? "m3u8" : "ts"; showFormat(); });
        save.setOnClickListener(v -> save());
        save.setEnabled(store.configured());

        if (store.configured()) { connect(); connect.requestFocus(); }
        else server.requestFocus();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        bg.shutdownNow();
    }

    private void showFormat() { fmt.setText("Stream type: " + ("ts".equals(format) ? "TS" : "HLS")); }

    private void connect() {
        String s = server.getText().toString().trim(), u = user.getText().toString().trim(), p = pass.getText().toString();
        if (s.isEmpty() || u.isEmpty()) { status.setText("Enter the server and username first."); return; }
        store.saveLogin(s, u, p, format);
        status.setText("Connecting…");
        connect.setEnabled(false);
        bg.execute(() -> {
            try {
                Xtream.login(store);
                JSONArray st = Xtream.liveStreams(store);
                Map<String, String> cats = Xtream.liveCategories(store);
                Map<Integer, List<Channels.Cand>> c = Channels.candidates(st, cats);
                h.post(() -> {
                    streams = st;
                    cands = c;
                    rows.clear();
                    int found = 0;
                    for (Object[] r : Channels.FREEVIEW) {
                        int lcn = (Integer) r[0];
                        rows.add(lcn);
                        if (!c.get(lcn).isEmpty()) found++;
                    }
                    adapter.notifyDataSetChanged();
                    status.setText("Connected. Found " + found + " of " + Channels.FREEVIEW.length
                            + " channels among " + st.length() + " streams.");
                    connect.setEnabled(true);
                    save.setEnabled(true);
                    save.requestFocus();
                });
            } catch (Exception e) {
                h.post(() -> {
                    status.setText("Couldn't connect: " + (e.getMessage() == null ? e.toString() : e.getMessage()));
                    connect.setEnabled(true);
                });
            }
        });
    }

    /** The stream a channel will use: -1 hidden, 0 none found. */
    private int effective(int lcn) {
        String k = String.valueOf(lcn);
        if (choices.has(k)) return choices.optInt(k, -1);
        List<Channels.Cand> l = cands == null ? null : cands.get(lcn);
        return l == null || l.isEmpty() ? 0 : l.get(0).id;
    }

    private void cycle(int lcn) {
        List<Channels.Cand> l = cands == null ? null : cands.get(lcn);
        if (l == null || l.isEmpty()) { status.setText(Channels.nameFor(lcn) + " isn't on your service."); return; }
        List<Integer> order = new ArrayList<>();
        for (Channels.Cand c : l) order.add(c.id);
        order.add(-1);
        int at = order.indexOf(effective(lcn));
        int next = order.get((at + 1) % order.size());
        try {
            if (next == l.get(0).id) choices.remove(String.valueOf(lcn));   // back to automatic
            else choices.put(String.valueOf(lcn), next);
        } catch (Exception ignored) { }
        adapter.notifyDataSetChanged();
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (osKey != null) saveSubs();
    }

    private void saveSubs() {
        Subs.prefs(this).edit().putString("key", osKey.getText().toString().trim())
                .putString("user", osUser.getText().toString().trim())
                .putString("pass", osPass.getText().toString()).apply();
    }

    private void save() {
        saveSubs();
        store.saveLogin(server.getText().toString().trim(), user.getText().toString().trim(),
                pass.getText().toString(), format);
        store.saveChoices(choices);
        if (cands != null) store.saveLineup(Channels.toJson(Channels.build(cands, choices, streams)));
        finish();
    }

    private final class RowAdapter extends BaseAdapter {
        @Override public int getCount() { return cands == null ? 0 : rows.size(); }
        @Override public Object getItem(int i) { return rows.get(i); }
        @Override public long getItemId(int i) { return i; }

        @Override
        public View getView(int i, View v, ViewGroup parent) {
            LinearLayout l;
            TextView num, name, match;
            if (v == null) {
                l = new LinearLayout(SetupActivity.this);
                l.setOrientation(LinearLayout.HORIZONTAL);
                l.setPadding(dp(8), dp(10), dp(8), dp(10));
                num = new TextView(SetupActivity.this);
                name = new TextView(SetupActivity.this);
                match = new TextView(SetupActivity.this);
                for (TextView t : new TextView[]{num, name, match}) {
                    t.setTextSize(18);
                    t.setSingleLine(true);
                    t.setEllipsize(TextUtils.TruncateAt.END);
                }
                l.addView(num, new LinearLayout.LayoutParams(dp(70), -2));
                l.addView(name, new LinearLayout.LayoutParams(dp(260), -2));
                l.addView(match, new LinearLayout.LayoutParams(0, -2, 1));
                l.setTag(new TextView[]{num, name, match});
                v = l;
            }
            TextView[] t = (TextView[]) v.getTag();
            int lcn = rows.get(i);
            t[0].setText(String.valueOf(lcn));
            t[0].setTextColor(0xFF60A5FA);
            t[1].setText(Channels.nameFor(lcn));
            t[1].setTextColor(Color.WHITE);
            List<Channels.Cand> c = cands.get(lcn);
            int eff = effective(lcn);
            String m;
            int col = 0xFFD1D5DB;
            if (eff == -1) { m = "✕  hidden"; col = 0xFFF87171; }
            else if (eff == 0) { m = "—  not on your service"; col = 0xFF6B7280; }
            else {
                int idx = -1;
                String sn = "stream " + eff;
                for (int k = 0; k < c.size(); k++) if (c.get(k).id == eff) { idx = k; sn = c.get(k).name; }
                boolean auto = !choices.has(String.valueOf(lcn));
                m = sn + (auto ? "   · auto" : "") + (c.size() > 1 ? "   (" + (idx + 1) + " of " + c.size() + ")" : "");
                if (!auto) col = 0xFFFBBF24;
            }
            t[2].setText(m);
            t[2].setTextColor(col);
            return v;
        }
    }
}
