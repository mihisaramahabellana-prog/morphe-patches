package app.morphe.extension.music.patches.askmusic;

public final class NowPlayingInfo {

    public final String videoId;
    public final String title;
    public final String artist;
    public final long positionMs;
    public final long durationMs;

    public NowPlayingInfo(String videoId, String title, String artist, long positionMs, long durationMs) {
        this.videoId = videoId == null ? "" : videoId.trim();
        this.title = title == null ? "" : title.trim();
        this.artist = artist == null ? "" : artist.trim();
        this.positionMs = positionMs;
        this.durationMs = durationMs;
    }

    public boolean hasTrackDetails() {
        return !videoId.isEmpty() && !title.isEmpty();
    }

    public String toPromptContext() {
        StringBuilder sb = new StringBuilder();
        sb.append("Title: ").append(title.isEmpty() ? "(unknown)" : title);
        if (!artist.isEmpty()) sb.append(" | Artist: ").append(artist);
        if (!videoId.isEmpty()) sb.append(" | videoId: ").append(videoId);
        if (durationMs > 0 && positionMs >= 0) {
            sb.append(" | Position: ").append(formatMs(positionMs)).append("/").append(formatMs(durationMs));
        }
        return sb.toString();
    }

    public static String formatMs(long ms) {
        if (ms < 0) return "0:00";
        long totalSec = ms / 1000L;
        long min = totalSec / 60L;
        long sec = totalSec % 60L;
        return min + ":" + (sec < 10 ? "0" : "") + sec;
    }
}
