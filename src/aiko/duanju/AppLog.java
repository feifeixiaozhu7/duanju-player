package aiko.duanju;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.os.Build;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * In-app log: key events + uncaught-crash stack traces, stored in the app's
 * private files dir (files/app.log), rotated at ~512KB.
 * Never log passwords or Authorization headers here.
 */
final class AppLog {
    private static final long MAX_BYTES = 512L * 1024;
    private static File logFile;
    private static String versionInfo = "?";

    private AppLog() {}

    static synchronized void init(Context ctx) {
        try {
            logFile = new File(ctx.getFilesDir(), "app.log");
            PackageInfo pi = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0);
            versionInfo = pi.versionName + " (" + pi.getLongVersionCode() + ")";
        } catch (Exception ignored) {
        }
        Thread.UncaughtExceptionHandler prev = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, error) -> {
            log("CRASH", "thread=" + thread.getName() + " version=" + versionInfo
                    + " android=" + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")"
                    + " device=" + Build.MANUFACTURER + " " + Build.MODEL
                    + "\n" + stackTrace(error));
            if (prev != null) prev.uncaughtException(thread, error);
        });
    }

    static String versionInfo() { return versionInfo; }

    static synchronized void log(String tag, String msg) {
        if (logFile == null) return;
        try {
            rotateIfNeeded();
            String ts = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date());
            String line = ts + " [" + tag + "] " + msg + "\n";
            FileOutputStream out = new FileOutputStream(logFile, true);
            out.write(line.getBytes(StandardCharsets.UTF_8));
            out.flush();
            out.close();
        } catch (Exception ignored) {
        }
    }

    static void error(String tag, String msg, Throwable e) {
        log(tag, msg + (e == null ? "" : "\n" + stackTrace(e)));
    }

    static String stackTrace(Throwable e) {
        StringWriter sw = new StringWriter();
        e.printStackTrace(new PrintWriter(sw));
        return sw.toString();
    }

    private static void rotateIfNeeded() {
        try {
            if (logFile.exists() && logFile.length() > MAX_BYTES) {
                byte[] all = readAll();
                int keep = (int) (MAX_BYTES / 2);
                int start = Math.max(0, all.length - keep);
                // start at a line boundary
                while (start < all.length && all[start] != '\n') start++;
                if (start < all.length) start++;
                FileOutputStream out = new FileOutputStream(logFile, false);
                out.write(all, start, all.length - start);
                out.flush();
                out.close();
            }
        } catch (Exception ignored) {
        }
    }

    private static byte[] readAll() throws Exception {
        FileInputStream in = new FileInputStream(logFile);
        byte[] buf = new byte[(int) logFile.length()];
        int off = 0, n;
        while (off < buf.length && (n = in.read(buf, off, buf.length - off)) > 0) off += n;
        in.close();
        return buf;
    }

    /** Most recent log text, capped at ~64KB so the UI / clipboard stay usable. */
    static synchronized String readTail() {
        if (logFile == null || !logFile.exists()) return "（暂无日志）";
        try {
            byte[] all = readAll();
            int cap = 64 * 1024;
            int start = Math.max(0, all.length - cap);
            while (start > 0 && start < all.length && all[start] != '\n') start++;
            if (start > 0 && start < all.length) start++;
            String s = new String(all, start, all.length - start, StandardCharsets.UTF_8);
            return s.isEmpty() ? "（暂无日志）" : s;
        } catch (Exception e) {
            return "（读取日志失败：" + e.getMessage() + "）";
        }
    }

    static synchronized void clear() {
        try {
            if (logFile != null) new FileOutputStream(logFile, false).close();
        } catch (Exception ignored) {
        }
    }
}
