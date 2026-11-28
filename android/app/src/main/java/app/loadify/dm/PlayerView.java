package app.loadify.dm;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.view.SurfaceHolder;
import android.view.SurfaceView;

import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.PlaybackParameters;
import androidx.media3.common.TrackSelectionOverride;
import androidx.media3.common.Tracks;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.DefaultDataSource;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;

import io.github.anilbeesetti.nextlib.media3ext.ffdecoder.NextRenderersFactory;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/** Loadify's in-app video surface. Media3 + FFmpeg is the compatibility engine; Android MediaPlayer remains the fast path. */
@UnstableApi
public class PlayerView extends SurfaceView implements SurfaceHolder.Callback {
    private MediaPlayer mp;
    private ExoPlayer exo;
    private boolean prepared, surfaceReady, exoOn;
    private int vw, vh, seekAfter = -1, mode;
    private volatile int durationHintMs;
    private Uri uri;
    private Map<String, String> headers;
    private String path;
    private MediaPlayer.OnPreparedListener onPrepared;
    private MediaPlayer.OnCompletionListener onCompletion;
    private MediaPlayer.OnErrorListener onError;
    private MediaPlayer.OnInfoListener onInfo;
    private Runnable onExoPrepared, onExoError, onExoCompletion;

    /** 0 fit, 1 fill (crop), 2 stretch, 3 16:9, 4 4:3 */
    public void setMode(int m) { mode = m; requestLayout(); }
    public int getMode() { return mode; }
    public int getVideoW() { return vw; }
    public int getVideoH() { return vh; }
    public boolean isExo() { return exoOn; }

    public static final class TrackItem {
        public final int groupIndex, trackIndex, type;
        public final String label;
        public final boolean selected;
        TrackItem(int g, int t, int ty, String l, boolean s) {
            groupIndex = g; trackIndex = t; type = ty; label = l; selected = s;
        }
    }

    public PlayerView(Context c) {
        super(c);
        getHolder().addCallback(this);
    }

    public void setOnPreparedListener(MediaPlayer.OnPreparedListener l) { onPrepared = l; }
    public void setOnCompletionListener(MediaPlayer.OnCompletionListener l) { onCompletion = l; }
    public void setOnErrorListener(MediaPlayer.OnErrorListener l) { onError = l; }
    public void setOnInfoListener(MediaPlayer.OnInfoListener l) { onInfo = l; }
    public void setOnExoPreparedListener(Runnable r) { onExoPrepared = r; }
    public void setOnExoErrorListener(Runnable r) { onExoError = r; }
    public void setOnExoCompletionListener(Runnable r) { onExoCompletion = r; }

    public void setVideoURI(Uri u) { setVideoURI(u, null); }
    public void setVideoURI(Uri u, Map<String, String> h) {
        uri = u; headers = h; path = null;
        openNative();
    }
    public void setVideoPath(String p) {
        path = p; uri = null; headers = null;
        openNative();
    }

    private void openNative() {
        releasePlayers();
        try {
            mp = new MediaPlayer();
            mp.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build());
            mp.setScreenOnWhilePlaying(true);
            if (path != null) mp.setDataSource(path); else mp.setDataSource(getContext(), uri, headers);
            mp.setOnVideoSizeChangedListener((m, w, h) -> { vw = w; vh = h; requestLayout(); });
            mp.setOnPreparedListener(m -> {
                prepared = true; vw = m.getVideoWidth(); vh = m.getVideoHeight(); requestLayout();
                if (onPrepared != null) onPrepared.onPrepared(m);
                if (seekAfter >= 0) { m.seekTo(seekAfter); seekAfter = -1; }
            });
            mp.setOnCompletionListener(m -> { if (onCompletion != null) onCompletion.onCompletion(m); });
            mp.setOnErrorListener((m, w, e) -> { prepared = false; return onError != null && onError.onError(m, w, e); });
            mp.setOnInfoListener((m, w, e) -> onInfo != null && onInfo.onInfo(m, w, e));
            if (surfaceReady) mp.setDisplay(getHolder());
            mp.prepareAsync();
        } catch (Exception e) {
            if (onError != null) onError.onError(mp, MediaPlayer.MEDIA_ERROR_UNKNOWN, 0);
        }
    }

    /** Starts the software-decoder compatibility path without leaving Loadify's player UI. */
    public boolean playExo(Uri u, Map<String, String> h, int startMs, Runnable ready, Runnable error, Runnable complete) {
        try {
            releasePlayers();
            uri = u; headers = h; path = null;
            readLocalDurationHint(u);
            onExoPrepared = ready; onExoError = error; onExoCompletion = complete;
            DefaultHttpDataSource.Factory http = new DefaultHttpDataSource.Factory()
                    .setAllowCrossProtocolRedirects(true);
            if (h != null && !h.isEmpty()) http.setDefaultRequestProperties(h);
            DefaultDataSource.Factory data = new DefaultDataSource.Factory(getContext(), http);
            NextRenderersFactory renderers = new NextRenderersFactory(getContext());
            renderers.setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON);
            exo = new ExoPlayer.Builder(getContext()).setRenderersFactory(renderers).build();
            exoOn = true;
            exo.addListener(new androidx.media3.common.Player.Listener() {
                private boolean notified;
                @Override public void onPlaybackStateChanged(int state) {
                    if (state == androidx.media3.common.Player.STATE_READY && !notified) {
                        notified = true;
                        androidx.media3.common.VideoSize size = exo.getVideoSize();
                        vw = size.width; vh = size.height; requestLayout();
                        if (startMs > 0) exo.seekTo(startMs);
                        if (onExoPrepared != null) post(onExoPrepared);
                    } else if (state == androidx.media3.common.Player.STATE_ENDED) {
                        if (onExoCompletion != null) post(onExoCompletion);
                    }
                }
                @Override public void onVideoSizeChanged(androidx.media3.common.VideoSize size) {
                    vw = size.width; vh = size.height; post(PlayerView.this::requestLayout);
                }
                @Override public void onPlayerError(PlaybackException error) {
                    if (onExoError != null) post(onExoError);
                }
            });
            MediaItem item = new MediaItem.Builder().setUri(u).build();
            exo.setMediaSource(new DefaultMediaSourceFactory(data).createMediaSource(item));
            if (surfaceReady) exo.setVideoSurfaceView(this);
            exo.prepare();
            exo.play();
            return true;
        } catch (Throwable e) {
            releaseExo();
            return false;
        }
    }

    private void releaseExo() {
        exoOn = false;
        if (exo != null) {
            try { exo.clearVideoSurface(); exo.stop(); exo.release(); } catch (Exception ignored) { }
            exo = null;
        }
    }
    private void releasePlayers() {
        prepared = false;
        releaseExo();
        if (mp != null) { try { mp.release(); } catch (Exception ignored) { } mp = null; }
    }

    public List<TrackItem> exoTracks(boolean audio) {
        List<TrackItem> out = new ArrayList<>();
        if (exo == null) return out;
        int type = audio ? C.TRACK_TYPE_AUDIO : C.TRACK_TYPE_TEXT;
        Tracks tracks = exo.getCurrentTracks();
        int gi = 0;
        for (Tracks.Group group : tracks.getGroups()) {
            if (group.getType() == type) {
                for (int ti = 0; ti < group.length; ti++) {
                    androidx.media3.common.Format f = group.getTrackFormat(ti);
                    String lang = f.language == null || f.language.equals("und") ? "" : " · " + f.language;
                    out.add(new TrackItem(gi, ti, type, (audio ? "Audio " : "Subtitle ") + (out.size() + 1) + lang, group.isTrackSelected(ti)));
                }
            }
            gi++;
        }
        return out;
    }
    public void exoSelectTrack(TrackItem item) {
        if (exo == null || item == null) return;
        Tracks tracks = exo.getCurrentTracks();
        if (item.groupIndex < tracks.getGroups().size()) {
            androidx.media3.common.TrackGroup group = tracks.getGroups().get(item.groupIndex).getMediaTrackGroup();
            exo.setTrackSelectionParameters(exo.getTrackSelectionParameters().buildUpon()
                    .setTrackTypeDisabled(item.type, false)
                    .setOverrideForType(new TrackSelectionOverride(group, Collections.singletonList(item.trackIndex))).build());
        }
    }
    // Compatibility helpers used by the existing Loadify audio/subtitle menus.
    public List<String> exoTracks(boolean audio, List<Integer> ids) {
        List<TrackItem> tracks = exoTracks(audio);
        List<String> names = new ArrayList<>();
        ids.clear();
        int selected = -1;
        for (int i = 0; i < tracks.size(); i++) {
            TrackItem t = tracks.get(i);
            names.add(t.label);
            ids.add(i);
            if (t.selected) selected = i;
        }
        if (!audio) { names.add(0, "Off"); ids.add(0, -1); }
        return names;
    }
    public int exoCurrentTrack(boolean audio) {
        List<TrackItem> tracks = exoTracks(audio);
        for (int i = 0; i < tracks.size(); i++) if (tracks.get(i).selected) return audio ? i : i + 1;
        return -1;
    }
    public void exoSelect(boolean audio, int index) {
        List<TrackItem> tracks = exoTracks(audio);
        if (!audio && index == -1) { exoDisableText(); return; }
        if (index >= 0 && index < tracks.size()) exoSelectTrack(tracks.get(index));
    }
    public void exoDisableText() {
        if (exo != null) exo.setTrackSelectionParameters(exo.getTrackSelectionParameters().buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).clearOverridesOfType(C.TRACK_TYPE_TEXT).build());
    }
    public void exoAddSubtitle(Uri subtitle) {
        if (exo == null || uri == null) return;
        try {
            String p = subtitle.getLastPathSegment() == null ? "" : subtitle.getLastPathSegment().toLowerCase(java.util.Locale.US);
            String mime = p.endsWith(".vtt") ? androidx.media3.common.MimeTypes.TEXT_VTT : androidx.media3.common.MimeTypes.APPLICATION_SUBRIP;
            MediaItem.SubtitleConfiguration cfg = new MediaItem.SubtitleConfiguration.Builder(subtitle)
                    .setMimeType(mime).setLanguage("und").setSelectionFlags(C.SELECTION_FLAG_DEFAULT).build();
            long at = exo.getCurrentPosition();
            boolean wasPlaying = exo.isPlaying();
            MediaItem item = new MediaItem.Builder().setUri(uri).setSubtitleConfigurations(Collections.singletonList(cfg)).build();
            DefaultHttpDataSource.Factory http = new DefaultHttpDataSource.Factory().setAllowCrossProtocolRedirects(true);
            if (headers != null && !headers.isEmpty()) http.setDefaultRequestProperties(headers);
            DefaultDataSource.Factory data = new DefaultDataSource.Factory(getContext(), http);
            exo.setMediaSource(new DefaultMediaSourceFactory(data).createMediaSource(item));
            exo.prepare();
            exo.seekTo(at);
            if (wasPlaying) exo.play();
        } catch (Exception ignored) { }
    }
    public void exoVolume(float v) { if (exo != null) exo.setVolume(v); }
    public void exoRate(float r) { if (exo != null) exo.setPlaybackParameters(new PlaybackParameters(r)); }
    public int exoAudioSessionId() { return exo == null ? 0 : exo.getAudioSessionId(); }

    public void start() {
        if (exoOn && exo != null) { exo.play(); return; }
        if (mp != null && prepared) { try { mp.start(); } catch (Exception ignored) { } }
    }
    public void pause() {
        if (exoOn && exo != null) { exo.pause(); return; }
        if (mp != null && prepared) { try { if (mp.isPlaying()) mp.pause(); } catch (Exception ignored) { } }
    }
    public boolean isPlaying() {
        if (exoOn) return exo != null && exo.isPlaying();
        try { return mp != null && prepared && mp.isPlaying(); } catch (Exception e) { return false; }
    }
    private void readLocalDurationHint(Uri source) {
        durationHintMs = 0;
        if (source == null) return;
        String scheme = source.getScheme();
        if (!"file".equalsIgnoreCase(scheme) && !"content".equalsIgnoreCase(scheme)) return;
        new Thread(() -> {
            MediaMetadataRetriever retriever = new MediaMetadataRetriever();
            try {
                retriever.setDataSource(getContext(), source);
                String value = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
                if (value != null) {
                    long parsed = Long.parseLong(value);
                    if (parsed > 0 && parsed <= Integer.MAX_VALUE) durationHintMs = (int) parsed;
                }
            } catch (Exception ignored) {
            } finally {
                try { retriever.release(); } catch (Exception ignored) { }
            }
        }, "LoadifyDuration").start();
    }

    public int getDuration() {
        if (exoOn) {
            if (exo == null) return durationHintMs;
            long duration = exo.getDuration();
            return duration == C.TIME_UNSET || duration <= 0
                    ? durationHintMs : (int) Math.min(duration, Integer.MAX_VALUE);
        }
        try { return mp != null && prepared ? mp.getDuration() : 0; } catch (Exception e) { return 0; }
    }
    public int getCurrentPosition() {
        if (exoOn) return exo == null ? 0 : (int) exo.getCurrentPosition();
        try { return mp != null && prepared ? mp.getCurrentPosition() : 0; } catch (Exception e) { return 0; }
    }
    public void seekTo(int ms) {
        if (exoOn && exo != null) { exo.seekTo(Math.max(0, ms)); return; }
        if (mp != null && prepared) { try { mp.seekTo(ms); } catch (Exception ignored) { } }
    }
    public void setVolume(float left, float right) {
        if (exoOn && exo != null) exo.setVolume((left + right) / 2f);
        else if (mp != null) try { mp.setVolume(left, right); } catch (Exception ignored) { }
    }
    public void setPlaybackSpeed(float speed) {
        if (exoOn && exo != null) exo.setPlaybackParameters(new PlaybackParameters(speed));
        else if (mp != null && prepared) try { mp.setPlaybackParams(mp.getPlaybackParams().setSpeed(speed)); } catch (Exception ignored) { }
    }
    public int getAudioSessionId() {
        if (exoOn) return exoAudioSessionId();
        try { return mp == null ? 0 : mp.getAudioSessionId(); } catch (Exception e) { return 0; }
    }
    public int getVideoWidth() { return exoOn ? vw : (mp == null ? 0 : mp.getVideoWidth()); }
    public int getVideoHeight() { return exoOn ? vh : (mp == null ? 0 : mp.getVideoHeight()); }
    public void stopPlayback() { releasePlayers(); }

    @Override public void surfaceCreated(SurfaceHolder h) {
        surfaceReady = true;
        if (exoOn && exo != null) exo.setVideoSurfaceView(this);
        if (mp != null) try { mp.setDisplay(h); } catch (Exception ignored) { }
    }
    @Override public void surfaceChanged(SurfaceHolder h, int f, int w, int hh) { }
    @Override public void surfaceDestroyed(SurfaceHolder h) {
        surfaceReady = false;
        if (exoOn && exo != null) exo.clearVideoSurfaceView(this);
        if (mp != null) try { mp.setDisplay(null); } catch (Exception ignored) { }
    }

    @Override protected void onMeasure(int wSpec, int hSpec) {
        int sw = MeasureSpec.getSize(wSpec), sh = MeasureSpec.getSize(hSpec);
        int w = getDefaultSize(vw, wSpec), h = getDefaultSize(vh, hSpec);
        if (vw > 0 && vh > 0) {
            float ar = mode == 3 ? 16f / 9f : mode == 4 ? 4f / 3f : (float) vw / vh;
            if (mode == 2) { w = sw; h = sh; }
            else if (mode == 1) { if (sw * 1f / sh > ar) { w = sw; h = (int) (sw / ar); } else { h = sh; w = (int) (sh * ar); } }
            else { if (sw / ar > sh) { h = sh; w = (int) (sh * ar); } else { w = sw; h = (int) (sw / ar); } }
        }
        setMeasuredDimension(w, h);
    }
}
