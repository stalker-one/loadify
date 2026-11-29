package app.loadify.dm;

import android.net.Uri;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

/** Immutable source description shared by Loadify playback engines. */
public final class PlaybackSource {
    public final Uri uri;
    public final Map<String, String> headers;
    public final int startPositionMs;

    public PlaybackSource(Uri uri, Map<String, String> headers, int startPositionMs) {
        if (uri == null) throw new IllegalArgumentException("Playback URI is required");
        this.uri = uri;
        this.headers = headers == null ? Collections.emptyMap()
                : Collections.unmodifiableMap(new HashMap<>(headers));
        this.startPositionMs = Math.max(0, startPositionMs);
    }

    public boolean isNetworkSource() {
        String scheme = uri.getScheme();
        return "http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme)
                || "rtsp".equalsIgnoreCase(scheme);
    }
}
