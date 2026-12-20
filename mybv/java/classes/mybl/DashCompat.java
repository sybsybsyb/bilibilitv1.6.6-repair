package mybl;

import android.content.Context;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;
import android.view.Surface;

import com.google.android.exoplayer2.C;
import com.google.android.exoplayer2.DefaultRenderersFactory;
import com.google.android.exoplayer2.MediaItem;
import com.google.android.exoplayer2.PlaybackException;
import com.google.android.exoplayer2.Player;
import com.google.android.exoplayer2.SimpleExoPlayer;
import com.google.android.exoplayer2.audio.AudioAttributes;
import com.google.android.exoplayer2.source.MediaSource;
import com.google.android.exoplayer2.source.dash.DashMediaSource;
import com.google.android.exoplayer2.upstream.DataSource;
import com.google.android.exoplayer2.upstream.DefaultDataSource;
import com.google.android.exoplayer2.upstream.DefaultHttpDataSource;
import com.google.android.exoplayer2.video.VideoSize;

import org.json.JSONArray;
import org.json.JSONObject;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * DASH playback bridge for the Android platform player path.
 *
 * The TV's platform MediaPlayer cannot resolve Bilibili's ijkdash placeholder and, when handed a
 * standalone DASH m4s, its seekTo is a no-op. ExoPlayer handles the DASH manifest, HEVC video and
 * AAC audio with one clock, accurate seeking and A/V sync. Its MediaCodec video renderer writes
 * directly to the existing SurfaceView, so the TV still receives a hardware YUV video layer.
 */
public final class DashCompat {
    private static final Map<Object, Engine> ENGINES = new WeakHashMap<>();
    private static final Map<Object, Surface> PENDING_SURFACES = new WeakHashMap<>();
    private static final String USER_AGENT = "Bilibili Freedoooooom/MarkII";

    private DashCompat() {
    }

    private static final class Engine {
        final Object owner;
        final Context context;
        final SimpleExoPlayer player;
        final int videoWidth;
        final int videoHeight;
        final int videoCodecId;
        final long manifestDurationMs;
        Surface surface;
        boolean preparedNotified;
        boolean released;

        Engine(Object owner, Context context, SimpleExoPlayer player, int width, int height,
               int codecId, long durationMs) {
            this.owner = owner;
            this.context = context;
            this.player = player;
            this.videoWidth = width;
            this.videoHeight = height;
            this.videoCodecId = codecId;
            this.manifestDurationMs = durationMs;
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
            } catch (NoSuchFieldException e) {
                cls = cls.getSuperclass();
            } catch (Throwable ignored) {
                return null;
            }
        }
        return null;
    }

    private static String string(JSONObject obj, String key) {
        if (obj == null) {
            return "";
        }
        String value = obj.optString(key, "");
        return value == null ? "" : value;
    }

    private static String url(JSONObject track) {
        String value = string(track, "base_url");
        if (value.isEmpty()) {
            value = string(track, "baseUrl");
        }
        return value;
    }

    private static String initRange(JSONObject track) {
        Object base = track.opt("SegmentBase");
        if (!(base instanceof JSONObject)) {
            base = track.opt("segment_base");
        }
        if (base instanceof JSONObject) {
            JSONObject obj = (JSONObject) base;
            String value = string(obj, "Initialization");
            if (value.isEmpty()) {
                value = string(obj, "initialization");
            }
            return value;
        }
        return "";
    }

    private static String indexRange(JSONObject track) {
        Object base = track.opt("SegmentBase");
        if (!(base instanceof JSONObject)) {
            base = track.opt("segment_base");
        }
        if (base instanceof JSONObject) {
            JSONObject obj = (JSONObject) base;
            String value = string(obj, "indexRange");
            if (value.isEmpty()) {
                value = string(obj, "index_range");
            }
            return value;
        }
        return "";
    }

    /** Highest quality among hardware codecs on this TV; within a quality HEVC wins over AVC. */
    private static JSONObject pickVideo(JSONArray videos) {
        JSONObject bestHevc = null;
        JSONObject bestAvc = null;
        int hevcQuality = -1;
        int avcQuality = -1;
        for (int i = 0; videos != null && i < videos.length(); i++) {
            JSONObject track = videos.optJSONObject(i);
            if (track == null || url(track).isEmpty()) {
                continue;
            }
            int codec = track.optInt("codecid", track.optInt("codec_id", -1));
            int quality = track.optInt("id", 0);
            if (codec == 12 && quality >= hevcQuality) {
                hevcQuality = quality;
                bestHevc = track;
            } else if (codec == 7 && quality >= avcQuality) {
                avcQuality = quality;
                bestAvc = track;
            }
        }
        if (bestHevc != null && (bestAvc == null || hevcQuality >= avcQuality)) {
            return bestHevc;
        }
        return bestAvc;
    }

    private static JSONObject pickAudio(JSONArray audios) {
        JSONObject best = null;
        int bestId = -1;
        for (int i = 0; audios != null && i < audios.length(); i++) {
            JSONObject track = audios.optJSONObject(i);
            if (track == null || url(track).isEmpty()) {
                continue;
            }
            String mime = string(track, "mimeType");
            if (mime.isEmpty()) {
                mime = string(track, "mime_type");
            }
            String codecs = string(track, "codecs");
            if (!mime.isEmpty() && !mime.contains("audio/mp4")) {
                continue;
            }
            if (!codecs.isEmpty() && !codecs.startsWith("mp4a")) {
                continue;
            }
            int id = track.optInt("id", 0);
            if (id > bestId) {
                bestId = id;
                best = track;
            }
        }
        return best;
    }

    private static String xml(String value) {
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&apos;");
    }

    private static int bandwidth(JSONObject track, int fallback) {
        int value = track.optInt("bandwidth", 0);
        if (value <= 0) {
            value = track.optInt("bandWidth", fallback);
        }
        return Math.max(1, value);
    }

    /** Builds a two-representation on-demand DASH manifest from Bilibili's playurl metadata. */
    private static String buildMpd(JSONObject dash, JSONObject video, JSONObject audio,
                                   long durationMs, String selectedVideoCodecs) {
        StringBuilder x = new StringBuilder(2048);
        x.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>");
        x.append("<MPD xmlns=\"urn:mpeg:dash:schema:mpd:2011\" ");
        x.append("profiles=\"urn:mpeg:dash:profile:isoff-on-demand:2011\" type=\"static\" ");
        x.append("mediaPresentationDuration=\"PT").append(Math.max(1L, durationMs)).append("MS\" ");
        x.append("minBufferTime=\"PT1.5S\"><Period id=\"0\" start=\"PT0S\">");
        x.append("<AdaptationSet id=\"0\" contentType=\"video\" mimeType=\"video/mp4\" ");
        x.append("segmentAlignment=\"true\" startWithSAP=\"1\">");
        x.append("<Representation id=\"").append(xml(string(video, "id"))).append("\" ");
        x.append("bandwidth=\"").append(bandwidth(video, 2000000)).append("\" ");
        String codecs = string(video, "codecs");
        if (codecs.isEmpty()) {
            codecs = selectedVideoCodecs;
        }
        x.append("codecs=\"").append(xml(codecs)).append("\" ");
        x.append("width=\"").append(video.optInt("width", 1920)).append("\" ");
        x.append("height=\"").append(video.optInt("height", 1080)).append("\">");
        x.append("<BaseURL>").append(xml(url(video))).append("</BaseURL>");
        appendSegmentBase(x, video);
        x.append("</Representation></AdaptationSet>");
        if (audio != null) {
            x.append("<AdaptationSet id=\"1\" contentType=\"audio\" mimeType=\"audio/mp4\" ");
            x.append("lang=\"und\" segmentAlignment=\"true\" startWithSAP=\"1\">");
            x.append("<Representation id=\"").append(xml(string(audio, "id"))).append("\" ");
            x.append("bandwidth=\"").append(bandwidth(audio, 192000)).append("\" codecs=\"");
            String acodecs = string(audio, "codecs");
            if (acodecs.isEmpty()) {
                acodecs = "mp4a.40.2";
            }
            x.append(xml(acodecs)).append("\" audioSamplingRate=\"48000\">");
            x.append("<BaseURL>").append(xml(url(audio))).append("</BaseURL>");
            appendSegmentBase(x, audio);
            x.append("</Representation></AdaptationSet>");
        }
        x.append("</Period></MPD>");
        return x.toString();
    }

    private static void appendSegmentBase(StringBuilder x, JSONObject track) {
        String init = initRange(track);
        String index = indexRange(track);
        if (!init.isEmpty() && !index.isEmpty()) {
            x.append("<SegmentBase indexRange=\"").append(xml(index)).append("\">");
            x.append("<Initialization range=\"").append(xml(init)).append("\"/></SegmentBase>");
        }
    }

    private static Map<String, String> headers() {
        Map<String, String> headers = new HashMap<>();
        headers.put("User-Agent", USER_AGENT);
        headers.put("Referer", "https://www.bilibili.com");
        headers.put("Origin", "https://www.bilibili.com");
        return headers;
    }

    private static void notifyOwner(Object owner, String method, Class<?>[] types, Object... args) {
        try {
            Class<?> cls = owner.getClass();
            Method m = null;
            while (cls != null && m == null) {
                try {
                    m = cls.getDeclaredMethod(method, types);
                } catch (NoSuchMethodException e) {
                    cls = cls.getSuperclass();
                }
            }
            if (m != null) {
                m.setAccessible(true);
                m.invoke(owner, args);
            }
        } catch (Throwable ignored) {
        }
    }

    private static void notifyError(Engine e, int extra) {
        notifyOwner(e.owner, "notifyOnError", new Class<?>[]{int.class, int.class}, 1, extra);
    }

    /**
     * Initializes the DASH engine. Returns a non-null token when ExoPlayer has taken ownership;
     * AndroidCommander then returns without invoking the platform MediaPlayer data source.
     */
    public static Uri prepare(Object owner, Context context, Object videoParams) {
        try {
            Object resource = field(videoParams, "mMediaResource");
            Object dashValue = field(resource, "dash");
            if (!(dashValue instanceof JSONObject)) {
                return null;
            }
            JSONObject dash = (JSONObject) dashValue;
            JSONObject video = pickVideo(dash.optJSONArray("video"));
            if (video == null) {
                return null;
            }
            JSONObject audio = pickAudio(dash.optJSONArray("audio"));
            long durationMs = dash.optLong("duration", 0L) * 1000L;
            int codecId = video.optInt("codecid", video.optInt("codec_id", 7));
            String codecs = codecId == 12 ? "hvc1.1.6.L150.90" : "avc1.640032";
            String mpd = buildMpd(dash, video, audio, durationMs, codecs);
            String manifestUri = "data:application/dash+xml;base64,"
                    + Base64.encodeToString(mpd.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
            releaseEngine(owner);
            DefaultHttpDataSource.Factory http = new DefaultHttpDataSource.Factory()
                    .setUserAgent(USER_AGENT)
                    .setDefaultRequestProperties(headers())
                    .setAllowCrossProtocolRedirects(true);
            DataSource.Factory data = new DefaultDataSource.Factory(context, http);
            DefaultRenderersFactory renderers = new DefaultRenderersFactory(context)
                    .setEnableDecoderFallback(true);
            SimpleExoPlayer player = new SimpleExoPlayer.Builder(context, renderers)
                    .setLooper(Looper.getMainLooper())
                    .setAudioAttributes(AudioAttributes.DEFAULT, true)
                    .build();
            final Engine engine = new Engine(owner, context, player,
                    video.optInt("width", 1920), video.optInt("height", 1080), codecId, durationMs);
            synchronized (ENGINES) {
                ENGINES.put(owner, engine);
            }
            Surface pending;
            synchronized (PENDING_SURFACES) {
                pending = PENDING_SURFACES.get(owner);
                PENDING_SURFACES.remove(owner);
            }
            if (pending != null && pending.isValid()) {
                engine.surface = pending;
                player.setVideoSurface(pending);
            }
            player.addListener(new Player.Listener() {
                @Override
                public void onPlaybackStateChanged(int state) {
                    if (engine.released) {
                        return;
                    }
                    if (state == Player.STATE_READY) {
                        if (!engine.preparedNotified) {
                            engine.preparedNotified = true;
                            notifyOwner(engine.owner, "notifyOnVideoSizeChanged",
                                    new Class<?>[]{int.class, int.class, int.class, int.class},
                                    engine.videoWidth, engine.videoHeight, 1, 1);
                            notifyOwner(engine.owner, "notifyOnPrepared", new Class<?>[0]);
                        }
                    } else if (state == Player.STATE_BUFFERING) {
                        notifyOwner(engine.owner, "notifyOnInfo",
                                new Class<?>[]{int.class, int.class, long.class},
                                701, 0, android.os.SystemClock.elapsedRealtime());
                    } else if (state == Player.STATE_ENDED) {
                        notifyOwner(engine.owner, "notifyOnCompletion", new Class<?>[0]);
                    }
                }

                @Override
                public void onIsPlayingChanged(boolean isPlaying) {
                    if (!isPlaying && !engine.released) {
                        notifyOwner(engine.owner, "notifyOnInfo",
                                new Class<?>[]{int.class, int.class, long.class},
                                702, 0, android.os.SystemClock.elapsedRealtime());
                    }
                }

                @Override
                public void onPlayerError(PlaybackException error) {
                    if (!engine.released) {
                        notifyError(engine, error == null ? -1 : error.errorCode);
                    }
                }

                @Override
                public void onVideoSizeChanged(VideoSize size) {
                    if (!engine.released && size != null && size.width > 0 && size.height > 0) {
                        notifyOwner(engine.owner, "notifyOnVideoSizeChanged",
                                new Class<?>[]{int.class, int.class, int.class, int.class},
                                size.width, size.height, 1, 1);
                    }
                }

                @Override
                public void onSeekProcessed() {
                    if (!engine.released) {
                        notifyOwner(engine.owner, "notifyOnSeekComplete", new Class<?>[0]);
                    }
                }

                @Override
                public void onRenderedFirstFrame() {
                    if (!engine.released) {
                        notifyOwner(engine.owner, "notifyOnInfo",
                                new Class<?>[]{int.class, int.class, long.class},
                                3, 0, android.os.SystemClock.elapsedRealtime());
                    }
                }
            });
            MediaSource source = new DashMediaSource.Factory(data).createMediaSource(MediaItem.fromUri(manifestUri));
            player.setMediaSource(source);
            player.prepare();
            return Uri.parse("exodash://ready");
        } catch (Throwable error) {
            releaseEngine(owner);
            return null;
        }
    }

    private static Engine engine(Object owner) {
        synchronized (ENGINES) {
            return ENGINES.get(owner);
        }
    }

    public static boolean isActive(Object owner) {
        return engine(owner) != null;
    }

    public static void onVideoSetSurface(Object owner, Surface surface) {
        Engine e = engine(owner);
        if (e != null) {
            e.surface = surface;
            try {
                if (surface != null && surface.isValid()) {
                    e.player.setVideoSurface(surface);
                } else {
                    e.player.clearVideoSurface();
                }
            } catch (Throwable ignored) {
            }
        } else if (surface != null) {
            synchronized (PENDING_SURFACES) {
                PENDING_SURFACES.put(owner, surface);
            }
        } else {
            synchronized (PENDING_SURFACES) {
                PENDING_SURFACES.remove(owner);
            }
        }
    }

    public static boolean handleStart(Object owner) {
        Engine e = engine(owner);
        if (e == null) {
            return false;
        }
        try {
            e.player.setPlayWhenReady(true);
        } catch (Throwable ignored) {
        }
        return true;
    }

    public static boolean handlePause(Object owner) {
        Engine e = engine(owner);
        if (e == null) {
            return false;
        }
        try {
            e.player.setPlayWhenReady(false);
        } catch (Throwable ignored) {
        }
        return true;
    }

    public static boolean handleSeek(Object owner, long positionMs) {
        Engine e = engine(owner);
        if (e == null) {
            return false;
        }
        try {
            e.player.seekTo(Math.max(0L, positionMs));
        } catch (Throwable ignored) {
        }
        return true;
    }

    public static boolean handleStop(Object owner) {
        Engine e = engine(owner);
        if (e == null) {
            return false;
        }
        try {
            e.player.stop();
        } catch (Throwable ignored) {
        }
        return true;
    }

    /** Returns -1 when Exo is not active, otherwise 0 (not playing) or 1 (playing). */
    public static int handleIsPlaying(Object owner) {
        Engine e = engine(owner);
        if (e == null) {
            return -1;
        }
        return (e.player.getPlaybackState() == Player.STATE_READY && e.player.getPlayWhenReady()) ? 1 : 0;
    }

    /** Returns -1 when Exo is not active. */
    public static long handleGetDuration(Object owner) {
        Engine e = engine(owner);
        if (e == null) {
            return -1L;
        }
        long value = C.TIME_UNSET;
        try {
            value = e.player.getDuration();
        } catch (Throwable ignored) {
        }
        if (value <= 0L || value == C.TIME_UNSET || value > 24L * 3600L * 1000L) {
            value = e.manifestDurationMs;
        }
        return value;
    }

    /** Returns -1 when Exo is not active. */
    public static long handleGetPosition(Object owner) {
        Engine e = engine(owner);
        if (e == null) {
            return -1L;
        }
        long value = 0L;
        try {
            value = e.player.getCurrentPosition();
        } catch (Throwable ignored) {
        }
        return Math.max(0L, value);
    }

    /** Returns -1 when Exo is not active. */
    public static int handleGetVideoWidth(Object owner) {
        Engine e = engine(owner);
        if (e == null) {
            return -1;
        }
        return e.videoWidth;
    }

    /** Returns -1 when Exo is not active. */
    public static int handleGetVideoHeight(Object owner) {
        Engine e = engine(owner);
        if (e == null) {
            return -1;
        }
        return e.videoHeight;
    }

    public static boolean handleSetVolume(Object owner, float left, float right) {
        Engine e = engine(owner);
        if (e == null) {
            return false;
        }
        try {
            e.player.setVolume(Math.max(0.0f, Math.min(1.0f, Math.max(left, right))));
        } catch (Throwable ignored) {
        }
        return true;
    }

    public static boolean handleReset(Object owner) {
        Engine e = engine(owner);
        if (e == null) {
            return false;
        }
        releaseEngine(owner);
        return true;
    }

    public static boolean handleRelease(Object owner) {
        Engine e = engine(owner);
        if (e == null) {
            return false;
        }
        releaseEngine(owner);
        return true;
    }

    private static void releaseEngine(Object owner) {
        final Engine e;
        synchronized (ENGINES) {
            e = ENGINES.remove(owner);
        }
        synchronized (PENDING_SURFACES) {
            PENDING_SURFACES.remove(owner);
        }
        if (e == null) {
            return;
        }
        e.released = true;
        try {
            e.player.clearVideoSurface();
        } catch (Throwable ignored) {
        }
        try {
            e.player.release();
        } catch (Throwable ignored) {
        }
    }
}
