package org.easytv.app;

import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/** Talks to an Xtream Codes IPTV service. All of these block, so call them off the main thread. */
final class Xtream {
    static final String UA = "VLC/3.0.20 LibVLC/3.0.20";

    static String base(String server) {
        String s = server.trim();
        while (s.endsWith("/")) s = s.substring(0, s.length() - 1);
        if (!s.startsWith("http://") && !s.startsWith("https://")) s = "http://" + s;
        return s;
    }

    private static String enc(String s) {
        try { return URLEncoder.encode(s, "UTF-8"); } catch (Exception e) { return s; }
    }

    private static String api(Store st, String extra) {
        return base(st.server()) + "/player_api.php?username=" + enc(st.user()) + "&password=" + enc(st.pass()) + extra;
    }

    static String get(String url) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(45000);
        c.setInstanceFollowRedirects(true);
        c.setRequestProperty("User-Agent", UA);
        try {
            int code = c.getResponseCode();
            if (code >= 400) throw new IOException("The TV service answered " + code);
            try (InputStream in = c.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[65536];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                return out.toString("UTF-8");
            }
        } finally {
            c.disconnect();
        }
    }

    /** Throws with a readable message if the login is wrong. */
    static void login(Store st) throws Exception {
        String body = get(api(st, ""));
        JSONObject o;
        try { o = new JSONObject(body); } catch (Exception e) { throw new IOException("That doesn't look like an Xtream server"); }
        JSONObject u = o.optJSONObject("user_info");
        if (u == null || u.optInt("auth", 0) != 1) throw new IOException("Username or password not accepted");
        String status = u.optString("status", "Active");
        if (!status.equalsIgnoreCase("Active")) throw new IOException("Account status: " + status);
    }

    static JSONArray liveStreams(Store st) throws Exception {
        return new JSONArray(get(api(st, "&action=get_live_streams")));
    }

    /** category_id -> category name */
    static Map<String, String> liveCategories(Store st) {
        Map<String, String> m = new HashMap<>();
        try {
            JSONArray a = new JSONArray(get(api(st, "&action=get_live_categories")));
            for (int i = 0; i < a.length(); i++) {
                JSONObject c = a.optJSONObject(i);
                if (c != null) m.put(c.optString("category_id"), c.optString("category_name"));
            }
        } catch (Exception ignored) { }
        return m;
    }

    /**
     * Reads a big list (films, series) piece by piece straight from the server, keeping only the
     * fields asked for. Far lighter than loading the whole reply into memory first.
     */
    static void readList(Store st, String action, java.util.Set<String> wanted,
                         java.util.function.Consumer<Map<String, String>> each) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(api(st, "&action=" + action)).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(90000);
        c.setInstanceFollowRedirects(true);
        c.setRequestProperty("User-Agent", UA);
        try (InputStream in = new java.io.BufferedInputStream(c.getInputStream(), 65536);
             android.util.JsonReader r = new android.util.JsonReader(new java.io.InputStreamReader(in, StandardCharsets.UTF_8))) {
            r.setLenient(true);
            if (r.peek() != android.util.JsonToken.BEGIN_ARRAY) throw new IOException("Unexpected reply");
            r.beginArray();
            while (r.hasNext()) {
                if (r.peek() != android.util.JsonToken.BEGIN_OBJECT) { r.skipValue(); continue; }
                Map<String, String> o = new HashMap<>();
                r.beginObject();
                while (r.hasNext()) {
                    String k = r.nextName();
                    android.util.JsonToken t = r.peek();
                    if (!wanted.contains(k) || t == android.util.JsonToken.BEGIN_ARRAY || t == android.util.JsonToken.BEGIN_OBJECT) { r.skipValue(); continue; }
                    if (t == android.util.JsonToken.NULL) { r.nextNull(); continue; }
                    if (t == android.util.JsonToken.BOOLEAN) { o.put(k, r.nextBoolean() ? "1" : "0"); continue; }
                    o.put(k, r.nextString());
                }
                r.endObject();
                each.accept(o);
            }
            r.endArray();
        } finally {
            c.disconnect();
        }
    }

    static JSONArray vodStreams(Store st) throws Exception {
        return new JSONArray(get(api(st, "&action=get_vod_streams")));
    }

    static Map<String, String> vodCategories(Store st) {
        Map<String, String> m = new HashMap<>();
        try {
            JSONArray a = new JSONArray(get(api(st, "&action=get_vod_categories")));
            for (int i = 0; i < a.length(); i++) {
                JSONObject c = a.optJSONObject(i);
                if (c != null) m.put(c.optString("category_id"), c.optString("category_name"));
            }
        } catch (Exception ignored) { }
        return m;
    }

    static JSONArray seriesList(Store st) throws Exception {
        return new JSONArray(get(api(st, "&action=get_series")));
    }

    static Map<String, String> seriesCategories(Store st) {
        Map<String, String> m = new HashMap<>();
        try {
            JSONArray a = new JSONArray(get(api(st, "&action=get_series_categories")));
            for (int i = 0; i < a.length(); i++) {
                JSONObject c = a.optJSONObject(i);
                if (c != null) m.put(c.optString("category_id"), c.optString("category_name"));
            }
        } catch (Exception ignored) { }
        return m;
    }

    static JSONObject vodInfo(Store st, int vodId) throws Exception {
        return new JSONObject(get(api(st, "&action=get_vod_info&vod_id=" + vodId)));
    }

    static JSONObject seriesInfo(Store st, int seriesId) throws Exception {
        return new JSONObject(get(api(st, "&action=get_series_info&series_id=" + seriesId)));
    }

    static String episodeUrl(Store st, int id, String ext) {
        String e = ext == null || ext.isEmpty() ? "mp4" : ext;
        return base(st.server()) + "/series/" + enc(st.user()) + "/" + enc(st.pass()) + "/" + id + "." + e;
    }

    static String movieUrl(Store st, int id, String ext) {
        String e = ext == null || ext.isEmpty() ? "mp4" : ext;
        return base(st.server()) + "/movie/" + enc(st.user()) + "/" + enc(st.pass()) + "/" + id + "." + e;
    }

    static String streamUrl(Store st, int id) {
        String ext = "m3u8".equals(st.format()) ? ".m3u8" : ".ts";
        return base(st.server()) + "/live/" + enc(st.user()) + "/" + enc(st.pass()) + "/" + id + ext;
    }

    /** One programme from the guide. */
    static final class Prog {
        final String title; final long start; final long end;
        Prog(String t, long s, long e) { title = t; start = s; end = e; }
    }

    /** Now and next for a channel: [now, next], either may be null. */
    static Prog[] nowNext(Store st, int id) {
        Prog[] out = new Prog[2];
        try {
            JSONObject o = new JSONObject(get(api(st, "&action=get_short_epg&limit=4&stream_id=" + id)));
            JSONArray a = o.optJSONArray("epg_listings");
            if (a == null) return out;
            long now = System.currentTimeMillis() / 1000;
            int k = 0;
            for (int i = 0; i < a.length() && k < 2; i++) {
                JSONObject p = a.optJSONObject(i);
                if (p == null) continue;
                long s = p.optLong("start_timestamp", 0), e = p.optLong("stop_timestamp", 0);
                if (e != 0 && e <= now) continue;            // already finished
                out[k++] = new Prog(decode(p.optString("title")), s * 1000, e * 1000);
            }
        } catch (Exception ignored) { }
        return out;
    }

    /** Guide titles usually arrive base64-encoded; some services send plain text. */
    static String decode(String s) {
        if (s == null) return "";
        String t = s.trim();
        if (t.matches("^[A-Za-z0-9+/=\\s]+$") && t.length() % 4 == 0 && t.length() >= 4) {
            try {
                String d = new String(Base64.decode(t, Base64.DEFAULT), StandardCharsets.UTF_8);
                if (!d.contains("�") && !d.isEmpty()) return d.trim();
            } catch (Exception ignored) { }
        }
        return t;
    }
}
