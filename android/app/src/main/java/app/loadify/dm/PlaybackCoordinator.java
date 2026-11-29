package app.loadify.dm;

/**
 * Single orchestration point for video playback. Keeps UI callbacks independent
 * of the decoder implementation and preserves a single surface across fallback.
 */
public final class PlaybackCoordinator {
    public enum State { IDLE, PREPARING, READY, ERROR, ENDED }

    public interface Listener {
        void onStateChanged(State state, String engineName);
    }

    private final PlayerView surface;
    private final PlaybackEngine primary;
    private State state = State.IDLE;
    private Listener listener;

    public PlaybackCoordinator(PlayerView surface) {
        if (surface == null) throw new IllegalArgumentException("Player surface is required");
        this.surface = surface;
        this.primary = new Media3PlaybackEngine();
    }

    public void setListener(Listener listener) { this.listener = listener; }
    public State getState() { return state; }
    public String getEngineName() { return surface.getActiveEngineName(); }

    public boolean play(PlaybackSource source, PlaybackEngine.Callbacks callbacks) {
        setState(State.PREPARING);
        boolean started = primary.play(source, surface, new PlaybackEngine.Callbacks() {
            @Override public void onReady() {
                setState(State.READY);
                if (callbacks != null) callbacks.onReady();
            }
            @Override public void onError() {
                setState(State.ERROR);
                if (callbacks != null) callbacks.onError();
            }
            @Override public void onCompleted() {
                setState(State.ENDED);
                if (callbacks != null) callbacks.onCompleted();
            }
        });
        if (!started) setState(State.ERROR);
        return started;
    }

    public void stop() {
        surface.stopPlayback();
        setState(State.IDLE);
    }

    private void setState(State next) {
        state = next;
        if (listener != null) listener.onStateChanged(next, getEngineName());
    }
}
