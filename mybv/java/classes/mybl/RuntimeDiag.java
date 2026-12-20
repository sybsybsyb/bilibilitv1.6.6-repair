package mybl;

import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;

import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/**
 * Temporary on-device diagnostic for ordinary playback. No network or external I/O except txt logs.
 */
public final class RuntimeDiag {
    private static final Object LOCK = new Object();
    private static List<File> files;
    private static Context appContext;

    private RuntimeDiag() {
    }

    private static Context findContext() {
        if (appContext != null) {
            return appContext;
        }
        try {
            Class<?> cls = Class.forName("com.bilibili.tv.MainApplication");
            Method m = cls.getMethod("a");
            Object value = m.invoke(null);
            if (value instanceof Context) {
                appContext = ((Context) value).getApplicationContext();
            }
        } catch (Throwable ignored) {
        }
        return appContext;
    }

    private static String now() {
        SimpleDateFormat f = new SimpleDateFormat("HH:mm:ss.SSS", Locale.US);
        f.setTimeZone(TimeZone.getDefault());
        return f.format(new Date());
    }

    private static void ensureFiles() {
        if (files != null) {
            return;
        }
        List<File> candidates = new ArrayList<>();
        try {
            Context ctx = findContext();
            if (ctx != null) {
                File ext = ctx.getExternalFilesDir(null);
                if (ext != null) {
                    candidates.add(new File(ext, "bili_runtime_report.txt"));
                }
                candidates.add(new File(ctx.getFilesDir(), "bili_runtime_report.txt"));
            }
        } catch (Throwable ignored) {
        }
        try {
            File pubDir = new File(Environment.getExternalStorageDirectory(), "Download/BiliRuntimeDiag");
            if (pubDir.exists() || pubDir.mkdirs()) {
                candidates.add(new File(pubDir, "bili_runtime_report.txt"));
            }
        } catch (Throwable ignored) {
        }
        files = new ArrayList<>();
        for (File f : candidates) {
            try {
                File parent = f.getParentFile();
                if (parent != null && !parent.exists()) {
                    parent.mkdirs();
                }
                FileOutputStream out = new FileOutputStream(f, false);
                out.close();
                files.add(f);
            } catch (Throwable ignored) {
            }
        }
        StringBuilder header = new StringBuilder();
        header.append("==== BILI RUNTIME DIAGNOSTIC ====\n");
        header.append("started_at=").append(new Date()).append('\n');
        header.append("device=").append(Build.MANUFACTURER).append(' ').append(Build.MODEL)
                .append(" android=").append(Build.VERSION.RELEASE).append(" sdk=").append(Build.VERSION.SDK_INT).append('\n');
        header.append("abi=").append(Build.CPU_ABI).append('\n');
        for (File f : files) {
            header.append("report_file=").append(f.getAbsolutePath()).append('\n');
        }
        rawWrite(header.toString());
    }

    private static void rawWrite(String text) {
        byte[] data = text.getBytes(StandardCharsets.UTF_8);
        for (File f : files) {
            FileOutputStream out = null;
            try {
                out = new FileOutputStream(f, true);
                out.write(data);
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

    private static void line(String category, String message) {
        synchronized (LOCK) {
            ensureFiles();
            if (files == null || files.isEmpty()) {
                return;
            }
            rawWrite(now() + " [" + category + "] " + message + "\n");
        }
    }

    private static Object field(Object target, String name) {
        if (target == null) {
            return null;
        }
        Class<?> cls = target.getClass();
        while (cls != null) {
            try {
                Field f = cls.getDeclaredField(name);
                f.setAccessible(true);
                return f.get(target);
            } catch (Throwable ignored) {
                cls = cls.getSuperclass();
            }
        }
        return null;
    }

    private static String playerName(Object player) {
        if (player == null) {
            return "null";
        }
        if (player instanceof Enum) {
            return ((Enum<?>) player).name();
        }
        return String.valueOf(player);
    }

    private static String describeCodec(Object cfg) {
        if (cfg == null) {
            return "config=null";
        }
        return "config_class=" + cfg.getClass().getName()
                + " player=" + playerName(field(cfg, "a"))
                + " useList=" + field(cfg, "b")
                + " useIJKMediaCodec=" + field(cfg, "c")
                + " retry=" + field(cfg, "d")
                + " totalRetry=" + field(cfg, "e");
    }

    private static String stack(int max) {
        StackTraceElement[] trace = new Throwable().getStackTrace();
        StringBuilder b = new StringBuilder();
        for (int i = 2; i < trace.length && i < max + 2; i++) {
            b.append(" <- ").append(trace[i].getClassName()).append('.')
                    .append(trace[i].getMethodName()).append(':').append(trace[i].getLineNumber());
        }
        return b.toString();
    }

    public static void codecInitial(Object cfg, Object params) {
        line("CODEC_INITIAL", describeCodec(cfg) + " requested_mCodecMode=" + field(params, "mCodecMode"));
    }

    public static void codecFallback(Object cfg) {
        line("CODEC_FALLBACK", describeCodec(cfg) + " stack=" + stack(20));
    }

    public static void codecParams(Object params) {
        line("CODEC_PARAMS", "mode=" + field(params, "mCodecMode")
                + " ijkMediaCodec=" + field(params, "mCodecIJKMediaCodec"));
    }

    public static void androidAdapter(Object player) {
        line("ADAPTER", "AndroidMediaPlayerAdapter.createMediaPlayer -> "
                + (player == null ? "null" : player.getClass().getName()));
    }

    public static void ijkAdapter(Object player) {
        line("ADAPTER", "IjkMediaPlayerAdapter.createMediaPlayer -> "
                + (player == null ? "null" : player.getClass().getName()));
    }

    public static void factoryPlayer(Object player) {
        line("FACTORY_PLAYER", player == null ? "null" : player.getClass().getName());
    }

    public static void viewCreated(Object view, int type) {
        if (view == null) {
            line("VIEW_CREATED", "requested_type=" + type + " view=null");
            return;
        }
        Class<?> sup = view.getClass().getSuperclass();
        line("VIEW_CREATED", "requested_type=" + type + " view=" + view.getClass().getName()
                + " super=" + (sup == null ? "null" : sup.getName()));
    }

    public static void androidUrl(String url) {
        String safe;
        try {
            Uri uri = Uri.parse(url);
            String path = uri.getPath();
            if (path != null && path.length() > 120) {
                path = path.substring(0, 120) + "...";
            }
            safe = "scheme=" + uri.getScheme() + " host=" + uri.getHost() + " path=" + path;
        } catch (Throwable t) {
            safe = "unparseable";
        }
        line("ANDROID_URL", safe);
    }

    public static void androidUrl(Object uri) {
        androidUrl(String.valueOf(uri));
    }

    public static void durl(String format, int quality, int codecId, String url) {
        String safe;
        try {
            Uri uri = Uri.parse(url);
            String path = uri.getPath();
            if (path != null && path.length() > 120) {
                path = path.substring(0, 120) + "...";
            }
            safe = "scheme=" + uri.getScheme() + " host=" + uri.getHost() + " path=" + path;
        } catch (Throwable t) {
            safe = "unparseable";
        }
        line("DURL_SELECTED", "format=" + format + " quality=" + quality
                + " video_codec_id=" + codecId + " " + safe);
    }

    public static void androidHeaders(String headers) {
        line("ANDROID_HEADERS", headers);
    }

    public static void exception(String where, Throwable error) {
        if (error == null) {
            line("EXCEPTION", where + " error=null");
            return;
        }
        line("EXCEPTION", where + " type=" + error.getClass().getName()
                + " message=" + error.getMessage() + " stack=" + stack(12));
    }

    public static void caught(Throwable error) {
        exception("AndroidCommander.lambda caught", error);
    }

    public static void androidSetSurface(Object surface) {
        String valid = "n/a";
        try {
            if (surface != null) {
                Method m = surface.getClass().getMethod("isValid");
                valid = String.valueOf(m.invoke(surface));
            }
        } catch (Throwable ignored) {
        }
        line("ANDROID_SET_SURFACE", "surface_class=" + (surface == null ? "null" : surface.getClass().getName())
                + " valid=" + valid);
    }

    public static void androidPrepared(Object player) {
        line("ANDROID_PREPARED", "platform MediaPlayer onPrepared");
    }

    public static void androidError(int what, int extra) {
        line("ANDROID_ERROR", "platform MediaPlayer onError what=" + what + " extra=" + extra);
    }

    public static void androidInfo(int what, int extra) {
        line("ANDROID_INFO", "platform MediaPlayer onInfo what=" + what + " extra=" + extra);
    }

    public static void factoryError(int framework, int impl) {
        line("FACTORY_ERROR", "framework_err=" + framework + " impl_err=" + impl);
    }

    public static void event(String message) {
        line("EVENT", message);
    }
}
