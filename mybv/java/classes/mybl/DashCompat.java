package mybl;

import android.content.Context;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import org.json.JSONArray;
import org.json.JSONObject;

import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Lets the Android platform MediaPlayer render Bilibili DASH streams.
 *
 * The platform player cannot consume Bilibili's "ijkdash" placeholder or a DASH manifest.
 * Each DASH representation, however, is a self-contained fragmented MP4. The video m4s is fed
 * to the existing platform video player (hardware decoder -> SurfaceView -> TV picture engine),
 * while the separate AAC m4s is played by a companion platform audio player following transport
 * controls. HEVC is preferred when present, with AVC as the fallback.
 */
public final class DashCompat {
    private static final Map<Object, Companion> COMPANIONS = new WeakHashMap<>();
    private static final long SYNC_INTERVAL_MS = 500L;
    private static final long RESYNC_THRESHOLD_MS = 180L;

    private DashCompat() {
    }

    private static final class Companion {
        final Object owner;
        final MediaPlayer audio;
        final MediaPlayer video;
        final long dashDurationMs;
        final Handler handler;
        final Runnable syncTask;
        boolean prepared;
        boolean wantStart;
        boolean released;
        long pendingSeekMs = -1L;
        float leftVolume = 1.0f;
        float rightVolume = 1.0f;
        boolean clockRunning;
        long clockBasePositionMs;
        long clockBaseRealtimeMs;
        long lastKnownPositionMs;
        long lastForcedSeekRealtimeMs;
        boolean syncScheduled;
        boolean seeking;
        long seekTargetMs;
        long seekRequestedRealtimeMs;

        Companion(Object owner, MediaPlayer player, MediaPlayer video, long dashDurationMs) {
            this.owner = owner;
            this.audio = player;
            this.video = video;
            this.dashDurationMs = dashDurationMs;
            this.handler = new Handler(Looper.getMainLooper());
            this.syncTask = new Runnable() {
                @Override
                public void run() {
                    synchronized (Companion.this) {
                        syncScheduled = false;
                    }
                    syncNow(Companion.this.owner);
                }
            };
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
        String u = string(track, "base_url");
        if (u.isEmpty()) {
            u = string(track, "baseUrl");
        }
        return u;
    }

    /**
     * Selects the highest usable quality, preferring HEVC (codecid 12) over AVC (codecid 7)
     * within that quality. AV1 is deliberately not selected because this TV has no AV1 decoder.
     */
    private static String pickVideo(JSONObject dash) {
        JSONArray videos = dash.optJSONArray("video");
        if (videos == null) {
            return "";
        }
        String bestHevc = "";
        String bestAvc = "";
        int bestHevcQuality = -1;
        int bestAvcQuality = -1;
        for (int i = 0; i < videos.length(); i++) {
            JSONObject track = videos.optJSONObject(i);
            if (track == null) {
                continue;
            }
            String u = url(track);
            if (u.isEmpty()) {
                continue;
            }
            int codecId = track.optInt("codecid", track.optInt("codec_id", -1));
            int quality = track.optInt("id", 0);
            if (codecId == 12) {
                if (quality >= bestHevcQuality) {
                    bestHevcQuality = quality;
                    bestHevc = u;
                }
            } else if (codecId == 7) {
                if (quality >= bestAvcQuality) {
                    bestAvcQuality = quality;
                    bestAvc = u;
                }
            }
        }
        if (!bestHevc.isEmpty() && bestHevcQuality >= bestAvcQuality) {
            return bestHevc;
        }
        return !bestHevc.isEmpty() && bestAvc.isEmpty() ? bestHevc : bestAvc;
    }

    private static String pickAudio(JSONObject dash) {
        JSONArray audios = dash.optJSONArray("audio");
        if (audios == null) {
            return "";
        }
        String best = "";
        int bestId = -1;
        for (int i = 0; i < audios.length(); i++) {
            JSONObject track = audios.optJSONObject(i);
            if (track == null) {
                continue;
            }
            String u = url(track);
            if (u.isEmpty()) {
                continue;
            }
            String mime = string(track, "mimeType");
            if (mime.isEmpty()) {
                mime = string(track, "mime_type");
            }
            if (!mime.isEmpty() && !mime.contains("audio/mp4")) {
                continue;
            }
            String codecs = string(track, "codecs");
            if (!codecs.isEmpty() && !codecs.startsWith("mp4a")) {
                continue;
            }
            int id = track.optInt("id", 0);
            if (id > bestId) {
                bestId = id;
                best = u;
            }
        }
        return best;
    }

    private static Map<String, String> headers() {
        Map<String, String> headers = new HashMap<>();
        headers.put("User-Agent", "Bilibili Freedoooooom/MarkII");
        headers.put("Referer", "https://www.bilibili.com");
        headers.put("Origin", "https://www.bilibili.com");
        return headers;
    }

    private static void releaseCompanion(Object owner) {
        final Companion companion;
        synchronized (COMPANIONS) {
            companion = COMPANIONS.remove(owner);
        }
        if (companion == null) {
            return;
        }
        synchronized (companion) {
            if (companion.released) {
                return;
            }
            companion.released = true;
            companion.prepared = false;
            companion.wantStart = false;
            companion.clockRunning = false;
            companion.syncScheduled = false;
            try {
                companion.handler.removeCallbacks(companion.syncTask);
            } catch (Throwable ignored) {
            }
            try {
                companion.audio.reset();
            } catch (Throwable ignored) {
            }
            try {
                companion.audio.release();
            } catch (Throwable ignored) {
            }
        }
    }

    private static void prepareAudio(Object owner, Context context, String audioUrl, MediaPlayer videoPlayer, long dashDurationMs) {
        try {
            final Companion companion = new Companion(owner, new MediaPlayer(), videoPlayer, dashDurationMs);
            synchronized (COMPANIONS) {
                COMPANIONS.put(owner, companion);
            }
            companion.audio.setAudioStreamType(AudioManager.STREAM_MUSIC);
            companion.audio.setDataSource(context, Uri.parse(audioUrl), headers());
            companion.audio.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
                @Override
                public void onPrepared(MediaPlayer mp) {
                    synchronized (companion) {
                        if (companion.released) {
                            return;
                        }
                        companion.prepared = true;
                        try {
                            DashTrace.log("audio_prepared videoPos=" + videoPosition(companion)
                                    + " audioDur=" + mp.getDuration() + " pending=" + companion.pendingSeekMs
                                    + " want=" + companion.wantStart + " seeking=" + companion.seeking);
                            mp.setVolume(companion.leftVolume, companion.rightVolume);
                            if (companion.pendingSeekMs >= 0L) {
                                mp.seekTo((int) companion.pendingSeekMs);
                                companion.pendingSeekMs = -1L;
                            }
                            if (companion.wantStart && !companion.seeking) {
                                long videoPosition = videoPosition(companion);
                                if (videoPosition > 100L) {
                                    mp.seekTo((int) videoPosition);
                                }
                                mp.start();
                                scheduleSync(companion);
                            }
                        } catch (Throwable ignored) {
                        }
                    }
                }
            });
            companion.audio.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                @Override
                public boolean onError(MediaPlayer mp, int what, int extra) {
                    synchronized (companion) {
                        companion.prepared = false;
                        companion.wantStart = false;
                    }
                    return true;
                }
            });
            companion.audio.prepareAsync();
        } catch (Throwable ignored) {
        }
    }

    /**
     * Called by AndroidCommander in place of the platform player's data source.
     * Returns the real video representation URL, or null when this is not a DASH request.
     */
    public static Uri prepare(Object owner, Context context, Object videoParams) {
        try {
            DashTrace.init(context);
            Object resource = field(videoParams, "mMediaResource");
            Object dashValue = field(resource, "dash");
            if (!(dashValue instanceof JSONObject)) {
                return null;
            }
            JSONObject dash = (JSONObject) dashValue;
            String videoUrl = pickVideo(dash);
            if (videoUrl.isEmpty()) {
                return null;
            }
            releaseCompanion(owner);
            long dashDurationMs = 0L;
            try {
                dashDurationMs = dash.optLong("duration", 0L) * 1000L;
            } catch (Throwable ignored) {
            }
            DashTrace.log("prepare dashDurationMs=" + dashDurationMs + " hasVideo=" + !videoUrl.isEmpty());
            MediaPlayer videoPlayer = null;
            Object nativeVideo = field(owner, "mMediaPlayer");
            if (nativeVideo instanceof MediaPlayer) {
                videoPlayer = (MediaPlayer) nativeVideo;
            }
            String audioUrl = pickAudio(dash);
            if (!audioUrl.isEmpty()) {
                prepareAudio(owner, context, audioUrl, videoPlayer, dashDurationMs);
            }
            return Uri.parse(videoUrl);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Companion companion(Object owner) {
        synchronized (COMPANIONS) {
            return COMPANIONS.get(owner);
        }
    }

    private static long videoPosition(Companion c) {
        if (c.video == null) {
            return -1L;
        }
        try {
            int position = c.video.getCurrentPosition();
            return position < 0 ? -1L : position;
        } catch (Throwable ignored) {
            return -1L;
        }
    }

    private static long safeAudioPosition(Companion c) {
        if (c == null || c.audio == null) {
            return -1L;
        }
        try {
            return c.audio.getCurrentPosition();
        } catch (Throwable ignored) {
            return -1L;
        }
    }

    private static long clockPositionLocked(Companion c) {
        long position = c.lastKnownPositionMs;
        if (c.clockRunning) {
            position = c.clockBasePositionMs + Math.max(0L, SystemClock.elapsedRealtime() - c.clockBaseRealtimeMs);
        }
        if (c.dashDurationMs > 0L && position > c.dashDurationMs) {
            position = c.dashDurationMs;
        }
        return Math.max(0L, position);
    }

    private static void scheduleSync(Companion c) {
        if (c.released || c.video == null || c.syncScheduled) {
            return;
        }
        c.syncScheduled = true;
        c.handler.postDelayed(c.syncTask, SYNC_INTERVAL_MS);
    }

    private static void stopSync(Companion c) {
        c.syncScheduled = false;
        try {
            c.handler.removeCallbacks(c.syncTask);
        } catch (Throwable ignored) {
        }
    }

    /**
     * Periodic video-master/audio-follower correction. Platform MediaPlayer instances have
     * independent clocks; without this loop the AAC track slowly drifts away from the HEVC track
     * (or starts late while audio is still preparing). We never seek the video during correction.
     */
    private static void syncNow(Object owner) {
        Companion c = companion(owner);
        if (c == null) {
            return;
        }
        synchronized (c) {
            if (c.released || !c.wantStart || c.video == null) {
                return;
            }
            if (c.seeking) {
                long now = SystemClock.elapsedRealtime();
                if (now - c.seekRequestedRealtimeMs > 2500L) {
                    // Some platform codecs omit the seek-complete callback. Do not leave audio
                    // paused forever; adopt the actual video position and resume the servo.
                    c.seeking = false;
                    long actual = videoPosition(c);
                    DashTrace.log("seek_timeout target=" + c.seekTargetMs + " actual=" + actual);
                    if (actual >= 0L) {
                        c.lastKnownPositionMs = actual;
                        c.clockBasePositionMs = actual;
                        c.clockBaseRealtimeMs = now;
                        if (c.prepared) {
                            c.lastForcedSeekRealtimeMs = now;
                            c.audio.seekTo((int) Math.max(0L, actual));
                            if (c.wantStart && !c.audio.isPlaying()) {
                                c.audio.start();
                            }
                        }
                    }
                }
                scheduleSync(c);
                return;
            }
            try {
                if (!c.video.isPlaying()) {
                    // Buffering/stalled video: freeze companion audio instead of letting it run ahead.
                    if (c.prepared && c.audio.isPlaying()) {
                        c.audio.pause();
                    }
                    c.lastKnownPositionMs = clockPositionLocked(c);
                    c.clockBasePositionMs = c.lastKnownPositionMs;
                    c.clockBaseRealtimeMs = SystemClock.elapsedRealtime();
                    c.clockRunning = false;
                    scheduleSync(c);
                    return;
                }
                long videoPos = videoPosition(c);
                if (videoPos >= 0L) {
                    c.lastKnownPositionMs = videoPos;
                    c.clockBasePositionMs = videoPos;
                    c.clockBaseRealtimeMs = SystemClock.elapsedRealtime();
                    c.clockRunning = true;
                }
                if (c.prepared) {
                    boolean audioPlaying = c.audio.isPlaying();
                    if (!audioPlaying) {
                        if (videoPos < 0L || c.dashDurationMs <= 0L || videoPos < c.dashDurationMs - 500L) {
                            c.audio.start();
                            audioPlaying = true;
                        }
                    }
                    if (audioPlaying && videoPos >= 0L) {
                        long audioPos = c.audio.getCurrentPosition();
                        long drift = videoPos - audioPos;
                        long now = SystemClock.elapsedRealtime();
                        if (Math.abs(drift) >= RESYNC_THRESHOLD_MS
                                && (now - c.lastForcedSeekRealtimeMs) >= 1500L) {
                            c.lastForcedSeekRealtimeMs = now;
                            DashTrace.log("resync video=" + videoPos + " audio=" + audioPos + " drift=" + drift);
                            c.audio.seekTo((int) Math.max(0L, videoPos));
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
            scheduleSync(c);
        }
    }

    /** Total duration supplied by DASH metadata when the platform reports an invalid value. */
    public static long getDurationMs(Object owner) {
        Companion c = companion(owner);
        if (c == null) {
            return 0L;
        }
        DashTrace.log("duration_fallback dashDurationMs=" + c.dashDurationMs + " videoRaw=" + videoPosition(c));
        return c.dashDurationMs;
    }

    /** Monotonic fallback clock for progress display if the platform stops reporting position. */
    public static long getCurrentPositionFallback(Object owner) {
        Companion c = companion(owner);
        if (c == null) {
            return -1L;
        }
        synchronized (c) {
            if (c.released) {
                return -1L;
            }
            long pos = clockPositionLocked(c);
            return c.clockRunning || c.lastKnownPositionMs > 0L ? pos : -1L;
        }
    }

    public static void onVideoStart(Object owner) {
        Companion c = companion(owner);
        if (c == null) {
            return;
        }
        synchronized (c) {
            if (c.released) {
                return;
            }
            c.wantStart = true;
            long now = SystemClock.elapsedRealtime();
            c.clockBasePositionMs = c.lastKnownPositionMs;
            c.clockBaseRealtimeMs = now;
            c.clockRunning = true;
            long startVideoPos = videoPosition(c);
            long startAudioPos = -1L;
            try {
                startAudioPos = c.audio.getCurrentPosition();
            } catch (Throwable ignored) {
            }
            DashTrace.log("video_start videoPos=" + startVideoPos + " audioPos=" + startAudioPos
                    + " prepared=" + c.prepared + " seeking=" + c.seeking + " lastKnown=" + c.lastKnownPositionMs);
            if (c.prepared && !c.seeking) {
                try {
                    long videoPos = videoPosition(c);
                    if (videoPos >= 0L && Math.abs(videoPos - c.audio.getCurrentPosition()) > 40L) {
                        c.audio.seekTo((int) videoPos);
                    }
                    if (!c.audio.isPlaying()) {
                        c.audio.start();
                    }
                } catch (Throwable ignored) {
                }
            }
            scheduleSync(c);
        }
    }

    public static void onVideoPause(Object owner) {
        Companion c = companion(owner);
        if (c == null) {
            return;
        }
        synchronized (c) {
            c.wantStart = false;
            c.lastKnownPositionMs = clockPositionLocked(c);
            c.clockRunning = false;
            stopSync(c);
            DashTrace.log("video_pause videoPos=" + videoPosition(c) + " clockLast=" + c.lastKnownPositionMs
                    + " prepared=" + c.prepared);
            if (!c.released && c.prepared) {
                try {
                    if (c.audio.isPlaying()) {
                        c.audio.pause();
                    }
                } catch (Throwable ignored) {
                }
            }
        }
    }

    public static void onVideoStop(Object owner) {
        Companion c = companion(owner);
        if (c == null) {
            return;
        }
        synchronized (c) {
            c.wantStart = false;
            c.seeking = false;
            c.lastKnownPositionMs = 0L;
            c.clockBasePositionMs = 0L;
            c.clockRunning = false;
            stopSync(c);
            DashTrace.log("video_stop videoPos=" + videoPosition(c));
            if (!c.released && c.prepared) {
                try {
                    if (c.audio.isPlaying()) {
                        c.audio.pause();
                    }
                } catch (Throwable ignored) {
                }
                try {
                    c.audio.seekTo(0);
                } catch (Throwable ignored) {
                }
            } else {
                c.pendingSeekMs = 0L;
            }
        }
    }

    public static void onVideoSeek(Object owner, long positionMs) {
        Companion c = companion(owner);
        if (c == null) {
            return;
        }
        synchronized (c) {
            if (c.released) {
                return;
            }
            long target = Math.max(0L, positionMs);
            c.lastKnownPositionMs = target;
            c.clockBasePositionMs = target;
            c.clockBaseRealtimeMs = SystemClock.elapsedRealtime();
            c.lastForcedSeekRealtimeMs = 0L;
            c.seeking = true;
            c.seekTargetMs = target;
            c.seekRequestedRealtimeMs = SystemClock.elapsedRealtime();
            long beforeAudio = -1L;
            try {
                beforeAudio = c.audio.getCurrentPosition();
            } catch (Throwable ignored) {
            }
            DashTrace.log("seek_request target=" + target + " videoBefore=" + videoPosition(c)
                    + " audioBefore=" + beforeAudio + " prepared=" + c.prepared + " want=" + c.wantStart);
            // Do not seek audio independently while video is locating its new sync sample.
            // onVideoSeekComplete will align AAC to the actual video landing position.
            if (c.prepared) {
                try {
                    if (c.audio.isPlaying()) {
                        c.audio.pause();
                    }
                } catch (Throwable ignored) {
                }
            } else {
                c.pendingSeekMs = target;
            }
        }
    }

    public static void onVideoVolume(Object owner, float left, float right) {
        Companion c = companion(owner);
        if (c == null) {
            return;
        }
        synchronized (c) {
            c.leftVolume = left;
            c.rightVolume = right;
            if (!c.released) {
                try {
                    c.audio.setVolume(left, right);
                } catch (Throwable ignored) {
                }
            }
        }
    }

    public static void onVideoCompleted(Object owner) {
        Companion c = companion(owner);
        if (c == null) {
            return;
        }
        synchronized (c) {
            c.wantStart = false;
            c.seeking = false;
            c.lastKnownPositionMs = c.dashDurationMs > 0L ? c.dashDurationMs : clockPositionLocked(c);
            c.clockRunning = false;
            stopSync(c);
            DashTrace.log("video_completed videoPos=" + videoPosition(c) + " audioPos=" + safeAudioPosition(c));
            if (!c.released && c.prepared) {
                try {
                    if (c.audio.isPlaying()) {
                        c.audio.pause();
                    }
                } catch (Throwable ignored) {
                }
            }
        }
    }

    public static void onVideoSeekComplete(Object owner) {
        Companion c = companion(owner);
        if (c == null) {
            return;
        }
        synchronized (c) {
            if (c.released) {
                return;
            }
            c.seeking = false;
            long videoPos = videoPosition(c);
            long actualPos = videoPos >= 0L ? videoPos : c.seekTargetMs;
            long audioNow = -1L;
            try {
                audioNow = c.audio.getCurrentPosition();
            } catch (Throwable ignored) {
            }
            DashTrace.log("seek_complete requested=" + c.seekTargetMs + " videoActual=" + videoPos
                    + " audioBeforeRealign=" + audioNow + " want=" + c.wantStart
                    + " elapsed=" + (SystemClock.elapsedRealtime() - c.seekRequestedRealtimeMs));
            c.lastKnownPositionMs = actualPos;
            c.clockBasePositionMs = actualPos;
            c.clockBaseRealtimeMs = SystemClock.elapsedRealtime();
            if (c.prepared) {
                try {
                    c.lastForcedSeekRealtimeMs = SystemClock.elapsedRealtime();
                    c.audio.seekTo((int) Math.max(0L, actualPos));
                    if (c.wantStart && !c.audio.isPlaying()) {
                        c.audio.start();
                    }
                } catch (Throwable ignored) {
                }
            }
            scheduleSync(c);
        }
    }

    public static void onVideoError(Object owner) {
        releaseCompanion(owner);
    }

    public static void onVideoRelease(Object owner) {
        releaseCompanion(owner);
    }
}
