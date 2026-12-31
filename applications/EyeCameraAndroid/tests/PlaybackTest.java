package local.eye;

public final class PlaybackTest {
    public static void main(String[] args) {
        Playback playback = new Playback();
        long inFlight = playback.request();
        playback.pause(true);
        assert !playback.accept(inFlight);
        assert playback.request() < 0;
        playback.next();
        playback.next();
        assert !playback.accept(inFlight);
        long step = playback.request();
        assert step >= 0 && playback.accept(step);
        assert !playback.accept(step);
        assert playback.request() < 0;
        playback.next();
        long stale = playback.request();
        playback.pause(false);
        assert !playback.accept(stale);
        assert playback.accept(playback.request());
        System.out.println("Playback checks passed");
    }
}
