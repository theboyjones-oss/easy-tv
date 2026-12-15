package org.easytv.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Checks GitHub for a newer NikiTV build when the home screen opens, and installs it if she says yes.
 * Android always shows its own "Update this app?" confirmation; that part can't be skipped.
 */
final class Updater {
    private static final String API = "https://api.github.com/repos/theboyjones-oss/easy-tv/releases/latest";
    private static boolean checkedThisRun, busy;

    /** manual = from the setup screen: also says "up to date" or what went wrong. */
    static void check(Activity a, boolean manual) {
        if (busy || (checkedThisRun && !manual)) return;
        checkedThisRun = true;
        new Thread(() -> {
            try {
                JSONObject r = new JSONObject(fetch(API));
                Matcher m = Pattern.compile("(\\d+)\\s*$").matcher(r.optString("name"));
                int latest = m.find() ? Integer.parseInt(m.group(1)) : 0;
                String url = null;
                JSONArray assets = r.optJSONArray("assets");
                if (assets != null) for (int i = 0; i < assets.length(); i++) {
                    JSONObject as = assets.getJSONObject(i);
                    if ("NikiTV.apk".equals(as.optString("name"))) url = as.optString("browser_download_url");
                }
                long mine = myVersion(a);
                final String dl = url;
                a.runOnUiThread(() -> {
                    if (a.isFinishing()) return;
                    if (latest > mine && dl != null) offer(a, dl);
                    else if (manual) Toast.makeText(a, "NikiTV is up to date (version " + mine + ")", Toast.LENGTH_LONG).show();
                });
            } catch (Exception e) {
                if (manual) a.runOnUiThread(() -> Toast.makeText(a, "Couldn't check for updates", Toast.LENGTH_LONG).show());
            }
        }).start();
    }

    @SuppressWarnings("deprecation")
    private static long myVersion(Context c) throws Exception {
        PackageInfo p = c.getPackageManager().getPackageInfo(c.getPackageName(), 0);
        return Build.VERSION.SDK_INT >= 28 ? p.getLongVersionCode() : p.versionCode;
    }

    private static String fetch(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(10000);
        c.setReadTimeout(15000);
        c.setRequestProperty("User-Agent", "NikiTV");
        c.setRequestProperty("Accept", "application/vnd.github+json");
        try (InputStream in = c.getInputStream()) {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] b = new byte[16384];
            int n;
            while ((n = in.read(b)) > 0) out.write(b, 0, n);
            return out.toString("UTF-8");
        } finally { c.disconnect(); }
    }

    private static void offer(Activity a, String url) {
        new AlertDialog.Builder(a, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Update available")
                .setMessage("A newer version of NikiTV is ready.\nInstall it now? It only takes a moment.")
                .setPositiveButton("Install", (d, w) -> start(a, url))
                .setNegativeButton("Not now", null)
                .show();
    }

    private static void start(Activity a, String url) {
        if (Build.VERSION.SDK_INT >= 26 && !a.getPackageManager().canRequestPackageInstalls()) {
            // one-off: Android needs "Install unknown apps" allowed for NikiTV itself
            new AlertDialog.Builder(a, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                    .setTitle("One-time permission")
                    .setMessage("Turn on \"Allow from this source\" for NikiTV on the next screen, then press BACK. The update will be offered again.")
                    .setPositiveButton("OK", (d, w) -> {
                        checkedThisRun = false;
                        a.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                Uri.parse("package:" + a.getPackageName())));
                    })
                    .setNegativeButton("Not now", null)
                    .show();
            return;
        }
        busy = true;
        AlertDialog progress = new AlertDialog.Builder(a, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Updating NikiTV")
                .setMessage("Downloading… 0%")
                .setCancelable(false)
                .show();
        new Thread(() -> {
            File f = new File(a.getCacheDir(), "update.apk");
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
                c.setInstanceFollowRedirects(true);
                c.setConnectTimeout(15000);
                c.setReadTimeout(30000);
                c.setRequestProperty("User-Agent", "NikiTV");
                long total = c.getContentLengthLong(), got = 0;
                int lastPct = -1;
                try (InputStream in = c.getInputStream(); OutputStream out = new FileOutputStream(f)) {
                    byte[] b = new byte[65536];
                    int n;
                    while ((n = in.read(b)) > 0) {
                        out.write(b, 0, n);
                        got += n;
                        int pct = total > 0 ? (int) (got * 100 / total) : -1;
                        if (pct != lastPct && pct >= 0) {
                            lastPct = pct;
                            a.runOnUiThread(() -> progress.setMessage("Downloading… " + pct + "%"));
                        }
                    }
                } finally { c.disconnect(); }
                a.runOnUiThread(() -> progress.setMessage("Installing…"));
                install(a, f);
                a.runOnUiThread(progress::dismiss);
            } catch (Exception e) {
                a.runOnUiThread(() -> {
                    progress.dismiss();
                    Toast.makeText(a, "The update didn't download. Try again later.", Toast.LENGTH_LONG).show();
                });
            } finally {
                busy = false;
            }
        }).start();
    }

    private static void install(Context a, File f) throws Exception {
        PackageInstaller pi = a.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams p = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        p.setAppPackageName(a.getPackageName());
        int id = pi.createSession(p);
        try (PackageInstaller.Session s = pi.openSession(id)) {
            try (OutputStream out = s.openWrite("base.apk", 0, f.length()); InputStream in = new FileInputStream(f)) {
                byte[] b = new byte[65536];
                int n;
                while ((n = in.read(b)) > 0) out.write(b, 0, n);
                s.fsync(out);
            }
            int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
            PendingIntent done = PendingIntent.getBroadcast(a, 7, new Intent(a, Result.class), flags);
            s.commit(done.getIntentSender());
        }
    }

    /** Android reports back here: usually "needs the user to confirm", which shows its install screen. */
    public static class Result extends BroadcastReceiver {
        @Override
        @SuppressWarnings("deprecation")
        public void onReceive(Context c, Intent i) {
            int status = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
            if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                Intent confirm = i.getParcelableExtra(Intent.EXTRA_INTENT);
                if (confirm != null) {
                    confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    c.startActivity(confirm);
                }
            } else if (status != PackageInstaller.STATUS_SUCCESS) {
                String msg = i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
                Toast.makeText(c, "Update not installed" + (msg != null ? ": " + msg : ""), Toast.LENGTH_LONG).show();
            }
        }
    }
}
