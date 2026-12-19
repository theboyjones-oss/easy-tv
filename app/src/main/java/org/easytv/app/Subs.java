package org.easytv.app;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Finds and downloads subtitles from OpenSubtitles.com. Every call blocks: run them off the main thread. */
final class Subs {
    private static final String API = "https://api.opensubtitles.com/api/v1";
    private static final String UA = "NikiTV v1.0";
    private static String token;   // from logging in, if a username was given

    static final class Result {
        final int fileId; final String label;
        Result(int fileId, String label) { this.fileId = fileId; this.label = label; }
    }

    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("subs", Context.MODE_PRIVATE); }

    /** The key typed in Setup, or else the one built into the app from the private GitHub secret. */
    static String apiKey(Context c) {
        String k = prefs(c).getString("key", "").trim();
        return k.isEmpty() ? BuildConfig.OS_KEY : k;
    }

    static boolean configured(Context c) { return !apiKey(c).isEmpty(); }

    private static HttpURLConnection open(Context c, String url, String method) throws IOException {
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        h.setConnectTimeout(15000);
        h.setReadTimeout(30000);
        h.setInstanceFollowRedirects(true);
        h.setRequestMethod(method);
        h.setRequestProperty("Api-Key", apiKey(c));
        h.setRequestProperty("User-Agent", UA);
        h.setRequestProperty("Accept", "application/json");
        if (token != null) h.setRequestProperty("Authorization", "Bearer " + token);
        return h;
    }

    private static String read(HttpURLConnection h) throws IOException {
        int code = h.getResponseCode();
        InputStream in = code >= 400 ? h.getErrorStream() : h.getInputStream();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        if (in != null) try (InputStream i = in) {
            byte[] b = new byte[16384];
            int n;
            while ((n = i.read(b)) > 0) out.write(b, 0, n);
        }
        String body = out.toString("UTF-8");
        if (code == 401) throw new IOException("The OpenSubtitles API key or login wasn't accepted. Check them in Setup.");
        if (code == 406 || code == 429) throw new IOException("Today's subtitle download limit has been reached. Try again tomorrow.");
        if (code >= 400) {
            String m = "";
            try { m = new JSONObject(body).optString("message", ""); } catch (Exception ignored) { }
            throw new IOException(m.isEmpty() ? "OpenSubtitles answered " + code : m);
        }
        return body;
    }

    private static String post(Context c, String path, JSONObject body) throws IOException {
        HttpURLConnection h = open(c, API + path, "POST");
        h.setDoOutput(true);
        h.setRequestProperty("Content-Type", "application/json");
        try (OutputStream o = h.getOutputStream()) { o.write(body.toString().getBytes(StandardCharsets.UTF_8)); }
        try { return read(h); } finally { h.disconnect(); }
    }

    /** Logs in once if a username and password were given in Setup (raises the daily download limit). */
    private static void login(Context c) {
        if (token != null) return;
        SharedPreferences p = prefs(c);
        String u = p.getString("user", "").trim(), pw = p.getString("pass", "");
        if (u.isEmpty() || pw.isEmpty()) return;
        try {
            JSONObject r = new JSONObject(post(c, "/login", new JSONObject().put("username", u).put("password", pw)));
            String t = r.optString("token", "");
            if (!t.isEmpty()) token = t;
        } catch (Exception ignored) { }   // fall back to the API key alone
    }

    private static String enc(String s) {
        try { return URLEncoder.encode(s, "UTF-8"); } catch (Exception e) { return s; }
    }

    /** English subtitles for a film (season = 0) or one episode of a series. Best (most downloaded) first. */
    static List<Result> search(Context c, String title, int year, int season, int episode) throws Exception {
        login(c);
        String lang = prefs(c).getString("lang", "en");
        StringBuilder q = new StringBuilder(API + "/subtitles?languages=" + enc(lang) + "&order_by=download_count&query=" + enc(title.toLowerCase()));
        if (season > 0) q.append("&type=episode&season_number=").append(season).append("&episode_number=").append(episode);
        else {
            q.append("&type=movie");
            if (year > 1900) q.append("&year=").append(year);
        }
        HttpURLConnection h = open(c, q.toString(), "GET");
        String body;
        try { body = read(h); } finally { h.disconnect(); }
        JSONArray data = new JSONObject(body).optJSONArray("data");
        List<Result> out = new ArrayList<>();
        if (data == null) return out;
        for (int i = 0; i < data.length() && out.size() < 15; i++) {
            JSONObject a = data.getJSONObject(i).optJSONObject("attributes");
            if (a == null) continue;
            JSONArray files = a.optJSONArray("files");
            if (files == null || files.length() == 0) continue;
            int fileId = files.getJSONObject(0).optInt("file_id");
            String release = a.optString("release", "").trim();
            if (release.isEmpty()) release = files.getJSONObject(0).optString("file_name", "Subtitles");
            int dl = a.optInt("download_count", 0);
            boolean hi = a.optBoolean("hearing_impaired", false);
            String label = release + "\n" + (dl >= 1000 ? (dl / 1000) + "k" : String.valueOf(dl)) + " downloads" + (hi ? " · for the hard of hearing" : "");
            out.add(new Result(fileId, label));
        }
        return out;
    }

    /** Downloads one subtitle file to dest. Returns how many downloads are left today (or -1 if unknown). */
    static int download(Context c, int fileId, File dest) throws Exception {
        login(c);
        JSONObject r = new JSONObject(post(c, "/download", new JSONObject().put("file_id", fileId).put("sub_format", "srt")));
        String link = r.optString("link", "");
        if (link.isEmpty()) throw new IOException(r.optString("message", "No download link was given"));
        HttpURLConnection h = (HttpURLConnection) new URL(link).openConnection();
        h.setConnectTimeout(15000);
        h.setReadTimeout(30000);
        h.setInstanceFollowRedirects(true);
        h.setRequestProperty("User-Agent", UA);
        File parent = dest.getParentFile();
        if (parent != null) parent.mkdirs();
        try (InputStream in = h.getInputStream(); OutputStream out = new FileOutputStream(dest)) {
            byte[] b = new byte[16384];
            int n;
            while ((n = in.read(b)) > 0) out.write(b, 0, n);
        } finally { h.disconnect(); }
        return r.has("remaining") ? r.optInt("remaining", -1) : -1;
    }
}
