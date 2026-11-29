package app.loadify.dm;

import android.content.Context;
import android.hardware.display.DisplayManager;
import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.os.Build;
import android.view.Display;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Device decoder and HDR capability report; it never promises unsupported formats. */
public final class PlaybackCapabilities {
    private PlaybackCapabilities() {}

    public static List<String> supportedVideoMimeTypes() {
        List<String> result = new ArrayList<>();
        MediaCodecList codecs = new MediaCodecList(MediaCodecList.REGULAR_CODECS);
        for (MediaCodecInfo codec : codecs.getCodecInfos()) {
            if (codec.isEncoder()) continue;
            for (String type : codec.getSupportedTypes()) {
                String mime = type.toLowerCase(Locale.US);
                if (mime.startsWith("video/") && !result.contains(mime)) result.add(mime);
            }
        }
        return result;
    }

    public static boolean supportsHdrDisplay(Context context) {
        if (Build.VERSION.SDK_INT < 24) return false;
        DisplayManager manager = (DisplayManager) context.getSystemService(Context.DISPLAY_SERVICE);
        Display display = manager == null ? null : manager.getDisplay(Display.DEFAULT_DISPLAY);
        if (display == null) return false;
        Display.HdrCapabilities hdr = display.getHdrCapabilities();
        return hdr != null && hdr.getSupportedHdrTypes().length > 0;
    }

    public static String describe(Context context) {
        List<String> codecs = supportedVideoMimeTypes();
        StringBuilder out = new StringBuilder();
        out.append("Device: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL)
                .append("\nAndroid: ").append(Build.VERSION.RELEASE)
                .append("\nHDR display: ").append(supportsHdrDisplay(context) ? "supported" : "not reported")
                .append("\nAvailable video decoder MIME types:");
        for (String mime : codecs) out.append("\n• ").append(mime);
        return out.toString();
    }
}
