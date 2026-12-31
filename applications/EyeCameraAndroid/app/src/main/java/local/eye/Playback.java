package local.eye;

// Only accept a frame if playback has not changed since its request started.
final class Playback {
    private boolean paused;
    private boolean step;
    private long generation;

    synchronized void pause(boolean value) {
        paused = value;
        step = false;
        generation++;
    }

    synchronized boolean paused() { return paused; }
    synchronized void next() { if (paused) step = true; }
    synchronized long request() { return paused && !step ? -1 : generation; }
    synchronized boolean accept(long ticket) {
        if (ticket != generation || (paused && !step)) return false;
        step = false;
        return true;
    }
}
