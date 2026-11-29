package app.loadify.dm;

/** Engine contract used by the playback coordinator. */
public interface PlaybackEngine {
    String getName();
    boolean play(PlaybackSource source, PlayerView surface, Callbacks callbacks);

    interface Callbacks {
        void onReady();
        void onError();
        void onCompleted();
    }
}
