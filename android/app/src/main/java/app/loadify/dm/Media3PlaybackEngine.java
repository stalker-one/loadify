package app.loadify.dm;

/**
 * Primary playback engine. Media3 selects platform hardware decoders first;
 * NextLib's FFmpeg renderers provide software-decoder coverage where available.
 * PlayerView owns LibVLC fallback when Media3 reports a playback error.
 */
public final class Media3PlaybackEngine implements PlaybackEngine {
    @Override public String getName() {
        return "Media3 + FFmpeg (LibVLC fallback)";
    }

    @Override public boolean play(PlaybackSource source, PlayerView surface, Callbacks callbacks) {
        return surface.playExo(source.uri, source.headers, source.startPositionMs,
                callbacks::onReady, callbacks::onError, callbacks::onCompleted);
    }
}
