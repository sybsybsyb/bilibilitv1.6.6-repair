package mybl;

import android.content.Context;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.net.Uri;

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

    private DashCompat() {
    }

    private static final class Companion {
        final MediaPlayer audio;
        boolean prepared;
        boolean wantStart;
        boolean released;
        long pendingSeekMs = -1L;
        float leftVolume = 1.0f;
        float rightVolume = 1.0f;

        Companion(MediaPlayer player) {
            this.audio = player;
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

    private static void prepareAudio(Object owner, Context context, String audioUrl) {
        try {
            final Companion companion = new Companion(new MediaPlayer());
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
                            mp.setVolume(companion.leftVolume, companion.rightVolume);
                            if (companion.pendingSeekMs >= 0L) {
                                mp.seekTo((int) companion.pendingSeekMs);
                                companion.pendingSeekMs = -1L;
                            }
                            if (companion.wantStart) {
                                mp.start();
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
            String audioUrl = pickAudio(dash);
            if (!audioUrl.isEmpty()) {
                prepareAudio(owner, context, audioUrl);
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
            if (c.prepared) {
                try {
                    if (!c.audio.isPlaying()) {
                        c.audio.start();
                    }
                } catch (Throwable ignored) {
                }
            }
        }
    }

    public static void onVideoPause(Object owner) {
        Companion c = companion(owner);
        if (c == null) {
            return;
        }
        synchronized (c) {
            c.wantStart = false;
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
            if (c.prepared) {
                try {
                    c.audio.seekTo((int) Math.max(0L, positionMs));
                } catch (Throwable ignored) {
                }
            } else {
                c.pendingSeekMs = Math.max(0L, positionMs);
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

    public static void onVideoError(Object owner) {
        releaseCompanion(owner);
    }

    public static void onVideoRelease(Object owner) {
        releaseCompanion(owner);
    }
}
