package app.loadify.dm;

/** The sole Loadify playback engine. */
public final class LibVlcPlaybackEngine implements PlaybackEngine {
    @Override public String getName() { return "LibVLC"; }

    @Override public boolean play(PlaybackSource source, PlayerView surface, Callbacks callbacks) {
        return surface.playVlc(source.uri, source.headers, source.startPositionMs,
                callbacks::onReady, callbacks::onError, callbacks::onCompleted);
    }
}
