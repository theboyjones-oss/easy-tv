package org.easytv.app;

import android.app.Application;

import java.io.File;
import java.io.FileWriter;
import java.io.PrintWriter;
import java.io.StringWriter;

/** Catches any crash and saves what went wrong, so the home screen can show it next time. */
public class App extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> {
            try {
                StringWriter sw = new StringWriter();
                e.printStackTrace(new PrintWriter(sw));
                String version = "?";
                try { version = String.valueOf(getPackageManager().getPackageInfo(getPackageName(), 0).versionCode); } catch (Exception ignored) { }
                try (FileWriter w = new FileWriter(new File(getFilesDir(), "crash.txt"))) {
                    w.write("NikiTV build " + version + "\n" + sw);
                }
            } catch (Throwable ignored) { }
            if (previous != null) previous.uncaughtException(t, e);
        });
    }

    static String lastCrash(android.content.Context c) {
        File f = new File(c.getFilesDir(), "crash.txt");
        if (!f.exists()) return null;
        try {
            String s = new String(java.nio.file.Files.readAllBytes(f.toPath()), "UTF-8");
            f.delete();
            return s;
        } catch (Exception e) { f.delete(); return null; }
    }
}
