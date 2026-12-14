package org.easytv.app;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

/** Everything Easy TV remembers: the IPTV login, your channel choices, the line-up and the last channel. */
final class Store {
    private final SharedPreferences p;

    Store(Context c) { p = c.getSharedPreferences("easytv", Context.MODE_PRIVATE); }

    String server() { return p.getString("server", ""); }
    String user() { return p.getString("user", ""); }
    String pass() { return p.getString("pass", ""); }
    /** "ts" or "m3u8" */
    String format() { return p.getString("format", "ts"); }

    boolean configured() { return !server().isEmpty() && !user().isEmpty(); }

    void saveLogin(String server, String user, String pass, String format) {
        p.edit().putString("server", server).putString("user", user).putString("pass", pass)
                .putString("format", format).apply();
    }

    /** Channel number -> chosen stream id (-1 = hidden). Only channels you changed by hand are in here. */
    JSONObject choices() {
        try { return new JSONObject(p.getString("choices", "{}")); } catch (Exception e) { return new JSONObject(); }
    }

    void saveChoices(JSONObject o) { p.edit().putString("choices", o.toString()).apply(); }

    JSONArray lineup() {
        try { return new JSONArray(p.getString("lineup", "[]")); } catch (Exception e) { return new JSONArray(); }
    }

    void saveLineup(JSONArray a) { p.edit().putString("lineup", a.toString()).apply(); }

    int lastLcn() { return p.getInt("last", 1); }

    void setLastLcn(int lcn) { p.edit().putInt("last", lcn).apply(); }
}
