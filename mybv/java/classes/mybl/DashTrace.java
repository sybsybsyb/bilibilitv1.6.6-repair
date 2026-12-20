package mybl;

import android.content.Context;
import android.os.Environment;
import android.os.SystemClock;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** Temporary numeric-only trace for diagnosing seek on the TV. No URLs, cookies or tokens. */
public final class DashTrace {
    private static final List<File> FILES = new ArrayList<>();
    private static boolean initialized;
    private static final SimpleDateFormat TIME = new SimpleDateFormat("HH:mm:ss.SSS", Locale.US);

    private DashTrace() {
    }

    public static synchronized void init(Context context) {
        if (initialized || context == null) {
            return;
        }
        initialized = true;
        List<File> candidates = new ArrayList<>();
        try {
            File ext = context.getExternalFilesDir(null);
            if (ext != null) {
                candidates.add(new File(ext, "dash_diag.txt"));
            }
            candidates.add(new File(context.getFilesDir(), "dash_diag.txt"));
        } catch (Throwable ignored) {
        }
        try {
            File pub = new File(Environment.getExternalStorageDirectory(), "Download/BiliDashDiag");
            if (pub.exists() || pub.mkdirs()) {
                candidates.add(new File(pub, "dash_diag.txt"));
            }
        } catch (Throwable ignored) {
        }
        for (File f : candidates) {
            try {
                File parent = f.getParentFile();
                if (parent != null && !parent.exists()) {
                    parent.mkdirs();
                }
                FileOutputStream out = new FileOutputStream(f, false);
                out.close();
                FILES.add(f);
            } catch (Throwable ignored) {
            }
        }
        log("=== DASH SEEK TRACE START ===");
    }

    public static synchronized void log(String message) {
        if (!initialized || FILES.isEmpty()) {
            return;
        }
        String line = TIME.format(new Date()) + " t=" + SystemClock.elapsedRealtime() + " " + message + "\n";
        byte[] bytes = line.getBytes(StandardCharsets.UTF_8);
        for (File f : FILES) {
            FileOutputStream out = null;
            try {
                out = new FileOutputStream(f, true);
                out.write(bytes);
                out.flush();
            } catch (Throwable ignored) {
            } finally {
                if (out != null) {
                    try {
                        out.close();
                    } catch (Throwable ignored) {
                    }
                }
            }
        }
    }

    public static long pos(Object owner) {
        if (owner == null) {
            return -999L;
        }
        try {
            java.lang.reflect.Field f = owner.getClass().getDeclaredField("mMediaPlayer");
            f.setAccessible(true);
            Object value = f.get(owner);
            if (value instanceof android.media.MediaPlayer) {
                return ((android.media.MediaPlayer) value).getCurrentPosition();
            }
        } catch (Throwable ignored) {
        }
        return -998L;
    }
}
