package app.loadify.dm;

import android.content.Context;
import android.media.MediaMetadataRetriever;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.view.SurfaceHolder;
import android.view.SurfaceView;

import org.videolan.libvlc.LibVLC;
import org.videolan.libvlc.Media;
import org.videolan.libvlc.interfaces.IMedia;
import org.videolan.libvlc.interfaces.IVLCVout;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Loadify's single playback engine: LibVLC.
 * VLC handles demuxing, hardware/software decoder selection, audio/video,
 * subtitles and network protocols. No MediaPlayer or Media3 fallback exists.
 */
public class PlayerView extends SurfaceView implements SurfaceHolder.Callback {
    private static final int TRACK_AUDIO = 1;
    private static final int TRACK_TEXT = 3;

    private LibVLC vlc;
    private org.videolan.libvlc.MediaPlayer player;
    private ParcelFileDescriptor pfd;
    private boolean surfaceReady, attached, ready;
    private int width, height, lengthMs, mode;
    private Uri currentUri;
    private Map<String, String> currentHeaders;
    private Runnable onReady, onError, onComplete;

    public static final class TrackItem {
        public final int groupIndex, trackIndex, type;
        public final String label;
        public final boolean selected;
        TrackItem(int group, int track, int trackType, String name, boolean isSelected) {
            groupIndex=group; trackIndex=track; type=trackType; label=name; selected=isSelected;
        }
    }

    public PlayerView(Context context) {
        super(context);
        getHolder().addCallback(this);
        setKeepScreenOn(true);
    }

    // Kept as source-compatible no-ops for older activity code. Loadify now routes
    // all playback through PlaybackCoordinator and LibVLC.
    public void setOnPreparedListener(MediaPlayer.OnPreparedListener listener) {}
    public void setOnCompletionListener(MediaPlayer.OnCompletionListener listener) {}
    public void setOnErrorListener(MediaPlayer.OnErrorListener listener) {}
    public void setOnInfoListener(MediaPlayer.OnInfoListener listener) {}
    public void setOnExoPreparedListener(Runnable listener) {}
    public void setOnExoErrorListener(Runnable listener) {}
    public void setOnExoCompletionListener(Runnable listener) {}

    public void setMode(int value) { mode=value; requestLayout(); }
    public int getMode() { return mode; }
    public int getVideoW() { return width; }
    public int getVideoH() { return height; }
    public int getVideoWidth() { return width; }
    public int getVideoHeight() { return height; }
    public boolean isVlcPlaying() { return player != null; }
    public boolean isVlcActive() { return player != null; }
    public boolean isMedia3Active() { return false; }
    public String getActiveEngineName() { return player == null ? "LibVLC (idle)" : "LibVLC"; }

    public void setVideoURI(Uri uri) { setVideoURI(uri, null); }
    public void setVideoURI(Uri uri, Map<String,String> headers) {
        playVlc(uri, headers, 0, null, null, null);
    }
    public void setVideoPath(String path) {
        playVlc(Uri.fromFile(new File(path)), null, 0, null, null, null);
    }

    /** Legacy entry point now delegates to the one and only LibVLC engine. */
    public boolean playExo(Uri uri, Map<String,String> headers, int startMs,
                           Runnable readyCallback, Runnable errorCallback, Runnable completionCallback) {
        return playVlc(uri, headers, startMs, readyCallback, errorCallback, completionCallback);
    }

    public boolean playVlc(Uri uri, Map<String,String> headers, int startMs,
                           Runnable readyCallback, Runnable errorCallback, Runnable completionCallback) {
        if (uri == null) return false;
        stopPlayback();
        currentUri=uri;
        currentHeaders=headers;
        onReady=readyCallback; onError=errorCallback; onComplete=completionCallback;
        try {
            ArrayList<String> options = new ArrayList<>(Arrays.asList(
                    "--audio-time-stretch", "--network-caching=1500", "--avcodec-hw=any"));
            vlc = new LibVLC(getContext().getApplicationContext(), options);
            player = new org.videolan.libvlc.MediaPlayer(vlc);
            Media media = createMedia(uri, headers);
            media.setHWDecoderEnabled(true, false);
            player.setMedia(media);
            media.release();
            player.setEventListener(event -> {
                switch (event.type) {
                    case org.videolan.libvlc.MediaPlayer.Event.Playing:
                        if (!ready) {
                            ready=true;
                            long duration=player.getLength();
                            if (duration>0 && duration<=Integer.MAX_VALUE) lengthMs=(int)duration;
                            if (startMs>0) player.setTime(startMs);
                            post(() -> { if (onReady!=null) onReady.run(); });
                        }
                        break;
                    case org.videolan.libvlc.MediaPlayer.Event.Vout:
                        try {
                            IMedia.VideoTrack track=player.getCurrentVideoTrack();
                            if (track!=null && track.width>0 && track.height>0) {
                                width=track.width; height=track.height; post(this::requestLayout);
                            }
                        } catch (Throwable ignored) {}
                        break;
                    case org.videolan.libvlc.MediaPlayer.Event.LengthChanged:
                        long len=player.getLength();
                        if (len>0 && len<=Integer.MAX_VALUE) lengthMs=(int)len;
                        break;
                    case org.videolan.libvlc.MediaPlayer.Event.EndReached:
                        post(() -> { if (onComplete!=null) onComplete.run(); });
                        break;
                    case org.videolan.libvlc.MediaPlayer.Event.EncounteredError:
                        post(() -> { if (onError!=null) onError.run(); });
                        break;
                    default: break;
                }
            });
            if (surfaceReady) attachSurface();
            player.play();
            return true;
        } catch (Throwable error) {
            stopPlayback();
            return false;
        }
    }

    private Media createMedia(Uri uri, Map<String,String> headers) throws Exception {
        String scheme=uri.getScheme();
        Media media;
        if ("content".equalsIgnoreCase(scheme)) {
            pfd=getContext().getContentResolver().openFileDescriptor(uri,"r");
            if (pfd==null) throw new IllegalStateException("Cannot open content URI");
            media=new Media(vlc,pfd.getFileDescriptor());
        } else if (scheme==null || "file".equalsIgnoreCase(scheme)) {
            Uri local=scheme==null ? Uri.fromFile(new File(uri.toString())) : uri;
            media=new Media(vlc,local);
        } else {
            media=new Media(vlc,uri);
        }
        if (headers!=null) for (Map.Entry<String,String> item:headers.entrySet()) {
            String key=item.getKey()==null ? "" : item.getKey().toLowerCase(java.util.Locale.US);
            String value=item.getValue();
            if (value==null || value.isEmpty()) continue;
            if ("user-agent".equals(key)) media.addOption(":http-user-agent="+value);
            else if ("referer".equals(key) || "referrer".equals(key)) media.addOption(":http-referrer="+value);
            else if ("cookie".equals(key)) media.addOption(":http-cookie="+value);
        }
        return media;
    }

    private void attachSurface() {
        if (player==null || attached || !surfaceReady) return;
        try {
            IVLCVout output=player.getVLCVout();
            output.setVideoView(this);
            output.attachViews();
            output.setWindowSize(Math.max(1,getWidth()),Math.max(1,getHeight()));
            attached=true;
        } catch (Throwable ignored) {}
    }
    private void detachSurface() {
        if (player==null || !attached) return;
        try { player.getVLCVout().detachViews(); } catch (Throwable ignored) {}
        attached=false;
    }

    public List<TrackItem> exoTracks(boolean audio) {
        List<TrackItem> result=new ArrayList<>();
        if (player==null) return result;
        try {
            org.videolan.libvlc.MediaPlayer.TrackDescription[] tracks=audio?player.getAudioTracks():player.getSpuTracks();
            int selected=audio?player.getAudioTrack():player.getSpuTrack();
            if (tracks!=null) for (org.videolan.libvlc.MediaPlayer.TrackDescription track:tracks) {
                int type=audio?TRACK_AUDIO:TRACK_TEXT;
                String name=track.name==null?(audio?"Audio track":"Subtitle"):track.name;
                result.add(new TrackItem(track.id,track.id,type,name,track.id==selected));
            }
        } catch (Throwable ignored) {}
        return result;
    }
    public List<String> exoTracks(boolean audio,List<Integer> ids) {
        List<TrackItem> tracks=exoTracks(audio);
        List<String> labels=new ArrayList<>(); ids.clear();
        for (int i=0;i<tracks.size();i++) { labels.add(tracks.get(i).label); ids.add(i); }
        if (!audio) { labels.add(0,"Off"); ids.add(0,-1); }
        return labels;
    }
    public int exoCurrentTrack(boolean audio) {
        List<TrackItem> tracks=exoTracks(audio);
        for (int i=0;i<tracks.size();i++) if (tracks.get(i).selected) return audio?i:i+1;
        return -1;
    }
    public void exoSelect(boolean audio,int index) {
        List<TrackItem> tracks=exoTracks(audio);
        if (!audio && index==-1) { exoDisableText(); return; }
        if (index>=0 && index<tracks.size()) exoSelectTrack(tracks.get(index));
    }
    public void exoSelectTrack(TrackItem item) {
        if (item==null || player==null) return;
        try {
            if (item.type==TRACK_AUDIO) player.setAudioTrack(item.trackIndex);
            else player.setSpuTrack(item.trackIndex);
        } catch (Throwable ignored) {}
    }
    public void exoDisableText() {
        if (player!=null) try { player.setSpuTrack(-1); } catch (Throwable ignored) {}
    }
    public void exoAddSubtitle(Uri subtitle) {
        if (player!=null) try { player.addSlave(IMedia.Slave.Type.Subtitle,subtitle,true); } catch (Throwable ignored) {}
    }
    public void exoVolume(float value) {
        if (player!=null) try { player.setVolume(Math.max(0,Math.min(200,Math.round(value*100f)))); } catch (Throwable ignored) {}
    }
    public void exoRate(float rate) {
        if (player!=null) try { player.setRate(rate); } catch (Throwable ignored) {}
    }
    public int exoAudioSessionId() { return 0; }

    public void start() { if (player!=null) try { player.play(); } catch (Throwable ignored) {} }
    public void pause() { if (player!=null) try { player.pause(); } catch (Throwable ignored) {} }
    public boolean isPlaying() { try { return player!=null && player.isPlaying(); } catch (Throwable e) { return false; } }
    public int getDuration() {
        try { long d=player==null?-1:player.getLength(); return d>0?(int)Math.min(d,Integer.MAX_VALUE):lengthMs; }
        catch (Throwable e) { return lengthMs; }
    }
    public int getCurrentPosition() {
        try { return player==null?0:(int)Math.max(0,player.getTime()); } catch (Throwable e) { return 0; }
    }
    public void seekTo(int ms) { if (player!=null) try { player.setTime(Math.max(0,ms)); } catch (Throwable ignored) {} }
    public void setVolume(float left,float right) { exoVolume((left+right)/2f); }
    public void setPlaybackSpeed(float speed) { exoRate(speed); }
    public int getAudioSessionId() { return 0; }

    public void stopPlayback() {
        ready=false; attached=false;
        try {
            if (player!=null) {
                player.setEventListener(null);
                try { player.getVLCVout().detachViews(); } catch (Throwable ignored) {}
                player.stop(); player.release();
            }
        } catch (Throwable ignored) {}
        try { if (vlc!=null) vlc.release(); } catch (Throwable ignored) {}
        try { if (pfd!=null) pfd.close(); } catch (Exception ignored) {}
        player=null; vlc=null; pfd=null;
        width=0; height=0; lengthMs=0;
    }

    @Override public void surfaceCreated(SurfaceHolder holder) {
        surfaceReady=true; attachSurface();
    }
    @Override public void surfaceChanged(SurfaceHolder holder,int format,int w,int h) {
        if (player!=null) try { player.getVLCVout().setWindowSize(w,h); } catch (Throwable ignored) {}
    }
    @Override public void surfaceDestroyed(SurfaceHolder holder) {
        surfaceReady=false; detachSurface();
    }
    @Override protected void onMeasure(int widthSpec,int heightSpec) {
        int sw=MeasureSpec.getSize(widthSpec), sh=MeasureSpec.getSize(heightSpec);
        int w=getDefaultSize(width,widthSpec), h=getDefaultSize(height,heightSpec);
        if (width>0 && height>0 && sh>0) {
            float ratio=mode==3?16f/9f:mode==4?4f/3f:(float)width/height;
            if (mode==2) { w=sw; h=sh; }
            else if (mode==1) { if (sw*1f/sh>ratio) { w=sw; h=(int)(sw/ratio); } else { h=sh; w=(int)(sh*ratio); } }
            else if (sw/ratio>sh) { h=sh; w=(int)(sh*ratio); }
            else { w=sw; h=(int)(sw/ratio); }
        }
        setMeasuredDimension(w,h);
    }
}
