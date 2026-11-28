package app.loadify.dm;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.IBinder;

import java.util.HashMap;
import java.util.Map;

/** Foreground media service for persistent background audio and player controls. */
public class BgPlayService extends Service {
    static final String TOGGLE = "app.loadify.dm.YT_TOGGLE", CLOSE = "app.loadify.dm.YT_CLOSE",
            NEXT = "app.loadify.dm.YT_NEXT", MUTE = "app.loadify.dm.YT_MUTE", LOOP = "app.loadify.dm.YT_LOOP", PIP = "app.loadify.dm.YT_PIP";
    private static final String AUDIO_PLAY = "app.loadify.dm.AUDIO_PLAY";
    private static final String AUDIO_STOP = "app.loadify.dm.AUDIO_STOP";
    private static final String AUDIO_TOGGLE = "app.loadify.dm.AUDIO_TOGGLE";
    private static final String AUDIO_MUTE = "app.loadify.dm.AUDIO_MUTE";
    static volatile String mode = "audio";
    static volatile boolean muted, looping;
    private static final String CH = "idm_play";
    private static final int ID = 7711;
    static volatile String title = "YouTube";
    static volatile boolean playing = true;
    static volatile Class<?> target = YouTubeActivity.class;
    private android.os.PowerManager.WakeLock lock;
    private MediaPlayer audioPlayer;
    private static volatile MediaPlayer activeAudio;
    private static volatile boolean audioMuted;

    static void start(Context c) { c.startForegroundService(new Intent(c, BgPlayService.class)); }
    static void stop(Context c) { c.stopService(new Intent(c, BgPlayService.class)); }
    static void refresh(Context c, String t, boolean p) {
        title = t == null || t.isEmpty() ? "YouTube" : t;
        playing = p;
        NotificationManager nm = (NotificationManager) c.getSystemService(NOTIFICATION_SERVICE);
        nm.notify(ID, build(c));
    }
    static void state(Context c, String m, boolean mu, boolean lp) {
        mode = m; muted = mu; looping = lp;
        NotificationManager nm = (NotificationManager) c.getSystemService(NOTIFICATION_SERVICE);
        nm.notify(ID, build(c));
    }

    static void playAudio(Context c, String url, Map<String, String> headers, long positionMs, String trackTitle) {
        Intent i = new Intent(c, BgPlayService.class).setAction(AUDIO_PLAY);
        i.putExtra("audio_url", url);
        i.putExtra("audio_position", positionMs);
        i.putExtra("audio_title", trackTitle);
        i.putExtra("audio_headers", new HashMap<>(headers));
        c.startForegroundService(i);
    }
    static void stopAudio(Context c) { c.startService(new Intent(c, BgPlayService.class).setAction(AUDIO_STOP)); }
    static void toggleAudio(Context c) { c.startService(new Intent(c, BgPlayService.class).setAction(AUDIO_TOGGLE)); }
    static void toggleAudioMute(Context c) { c.startService(new Intent(c, BgPlayService.class).setAction(AUDIO_MUTE)); }
    static boolean isAudioActive() { return activeAudio != null; }
    static boolean isAudioPlaying() {
        try { return activeAudio != null && activeAudio.isPlaying(); } catch (Exception e) { return false; }
    }
    static long audioPosition() {
        try { return activeAudio == null ? 0 : activeAudio.getCurrentPosition(); } catch (Exception e) { return 0; }
    }

    private void releaseAudio() {
        MediaPlayer p = audioPlayer;
        audioPlayer = null;
        activeAudio = null;
        if (p != null) {
            try { p.stop(); } catch (Exception ignored) { }
            try { p.release(); } catch (Exception ignored) { }
        }
    }

    private void startAudio(Intent i) {
        releaseAudio();
        String url = i.getStringExtra("audio_url");
        if (url == null || url.isEmpty()) return;
        @SuppressWarnings("unchecked")
        HashMap<String, String> headers = (HashMap<String, String>) i.getSerializableExtra("audio_headers");
        long position = i.getLongExtra("audio_position", 0);
        String trackTitle = i.getStringExtra("audio_title");
        try {
            MediaPlayer p = new MediaPlayer();
            audioPlayer = p;
            activeAudio = p;
            p.setAudioAttributes(new android.media.AudioAttributes.Builder()
                    .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                    .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC).build());
            p.setDataSource(this, Uri.parse(url), headers == null ? new HashMap<>() : headers);
            p.setOnPreparedListener(mp -> {
                try {
                    mp.seekTo((int) Math.max(0, position));
                    mp.setVolume(audioMuted ? 0f : 1f, audioMuted ? 0f : 1f);
                    mp.start();
                    refresh(this, trackTitle, true);
                } catch (Exception e) { releaseAudio(); }
            });
            p.setOnCompletionListener(mp -> { releaseAudio(); refresh(this, trackTitle, false); });
            p.setOnErrorListener((mp, what, extra) -> { releaseAudio(); refresh(this, trackTitle, false); return true; });
            p.prepareAsync();
        } catch (Exception e) {
            releaseAudio();
            refresh(this, trackTitle, false);
        }
    }

    private void forwardToActivity(String action) {
        sendBroadcast(new Intent(action).setPackage(getPackageName()));
    }

    private static PendingIntent bc(Context c, int code, String act) {
        return PendingIntent.getService(c, code, new Intent(c, BgPlayService.class).setAction(act),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }
    private static Notification.Action act(Context c, int res, String label, PendingIntent pi) {
        return new Notification.Action.Builder(android.graphics.drawable.Icon.createWithResource(c, res), label, pi).build();
    }
    private static Notification build(Context c) {
        PendingIntent open = PendingIntent.getActivity(c, 0, new Intent(c, target).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        boolean pip = "pip".equals(mode);
        return new Notification.Builder(c, CH)
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setContentTitle(title)
                .setContentText(pip ? "Mini window playing" : "Background playing · audio only")
                .setSubText("Loadify – Download Manager")
                .setContentIntent(open)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .addAction(act(c, playing ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play, playing ? "Pause" : "Play", bc(c, 1, TOGGLE)))
                .addAction(act(c, android.R.drawable.ic_media_next, "Next", bc(c, 3, NEXT)))
                .addAction(act(c, muted ? android.R.drawable.ic_lock_silent_mode : android.R.drawable.ic_lock_silent_mode_off, muted ? "Unmute" : "Mute", bc(c, 4, MUTE)))
                .addAction(act(c, android.R.drawable.ic_menu_rotate, looping ? "Loop: on" : "Loop", bc(c, 5, LOOP)))
                .addAction(act(c, pip ? android.R.drawable.ic_menu_close_clear_cancel : android.R.drawable.ic_menu_slideshow, pip ? "Close" : "Mini window", pip ? bc(c, 6, CLOSE) : PendingIntent.getActivity(c, 7,
                        new Intent(c, target).putExtra("pipnow", true).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT | Intent.FLAG_ACTIVITY_SINGLE_TOP),
                        PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT)))
                .setStyle(new Notification.MediaStyle().setShowActionsInCompactView(0, 1, 2))
                .build();
    }

    @Override
    public int onStartCommand(Intent i, int f, int id) {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        nm.createNotificationChannel(new NotificationChannel(CH, "Background playback", NotificationManager.IMPORTANCE_LOW));
        startForeground(ID, build(this), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
        if (i != null && i.getAction() != null) {
            String a = i.getAction();
            if (AUDIO_PLAY.equals(a)) startAudio(i);
            else if (AUDIO_STOP.equals(a)) { releaseAudio(); refresh(this, title, false); }
            else if (AUDIO_TOGGLE.equals(a) || TOGGLE.equals(a)) {
                if (audioPlayer != null) {
                    try { if (audioPlayer.isPlaying()) audioPlayer.pause(); else audioPlayer.start(); } catch (Exception ignored) { }
                    refresh(this, title, isAudioPlaying());
                } else forwardToActivity(TOGGLE);
            } else if (AUDIO_MUTE.equals(a) || MUTE.equals(a)) {
                if (audioPlayer != null) {
                    audioMuted = !audioMuted;
                    muted = audioMuted;
                    try { audioPlayer.setVolume(audioMuted ? 0f : 1f, audioMuted ? 0f : 1f); } catch (Exception ignored) { }
                    refresh(this, title, playing);
                } else forwardToActivity(MUTE);
            } else if (NEXT.equals(a) || LOOP.equals(a) || CLOSE.equals(a)) {
                forwardToActivity(a);
                if (CLOSE.equals(a) && audioPlayer != null) releaseAudio();
            }
        }
        if (lock == null) {
            android.os.PowerManager pm = (android.os.PowerManager) getSystemService(POWER_SERVICE);
            lock = pm.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "idm:youtube");
            lock.acquire(6 * 60 * 60 * 1000L);
        }
        return activeAudio != null ? START_STICKY : START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        releaseAudio();
        if (lock != null && lock.isHeld()) lock.release();
        super.onDestroy();
    }
    @Override public IBinder onBind(Intent i) { return null; }
}
