package app.morphe.extension.music.patches.askmusic;

import static app.morphe.extension.music.patches.EnableAudioVideoSwitchPatch.SEARCH_URL;
import static app.morphe.extension.music.shared.WebRequests.SONGS_FILTER;
import static app.morphe.extension.music.shared.WebRequests.collectRenderers;
import static app.morphe.extension.music.shared.WebRequests.requestWebRemix;

import android.util.LruCache;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import app.morphe.extension.music.shared.VideoInformation;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.requests.Requester;

public final class YtmSearchTool {

    private static final String NEXT_URL = "https://music.youtube.com/youtubei/v1/next";
    private static final LruCache<String, NowPlayingInfo> NOW_PLAYING_CACHE = new LruCache<>(24);

    public static final class YtmResult {
        public final String videoId;
        public final String title;
        public final String artist;
        public final String kind; // "Song", "Video", or "Top"

        public YtmResult(String videoId, String title, String artist, String kind) {
            this.videoId = videoId;
            this.title = title;
            this.artist = artist;
            this.kind = kind;
        }

        public JSONObject toJson() {
            JSONObject obj = new JSONObject();
            try {
                obj.put("videoId", videoId);
                obj.put("title", title);
                obj.put("artist", artist);
                obj.put("kind", kind);
            } catch (Exception ignored) {}
            return obj;
        }
    }

    private YtmSearchTool() {}

    /**
     * Resolves the currently playing track from VideoInformation + YTM next metadata (cached).
     */
    @Nullable
    public static NowPlayingInfo getCurrentPlayingTrack() {
        String vid = VideoInformation.getVideoId();
        if (vid == null || vid.trim().isEmpty()) return null;
        vid = vid.trim();

        long pos = VideoInformation.getVideoTime();
        long len = VideoInformation.getVideoLength();

        NowPlayingInfo cached = NOW_PLAYING_CACHE.get(vid);
        if (cached != null && cached.hasTrackDetails()) {
            return new NowPlayingInfo(vid, cached.title, cached.artist, pos, len);
        }

        NowPlayingInfo fetched = fetchTrackMetadata(vid, pos, len);
        if (fetched != null && fetched.hasTrackDetails()) {
            NOW_PLAYING_CACHE.put(vid, fetched);
            return fetched;
        }
        return new NowPlayingInfo(vid, "", "", pos, len);
    }

    @Nullable
    private static NowPlayingInfo fetchTrackMetadata(String videoId, long pos, long len) {
        try {
            JSONObject resp = requestWebRemix(NEXT_URL, new JSONObject().put("videoId", videoId));
            List<JSONObject> panelItems = new ArrayList<>();
            collectRenderers(resp, "playlistPanelVideoRenderer", panelItems);

            for (JSONObject item : panelItems) {
                String itemId = item.optString("videoId", "");
                if (!itemId.isEmpty() && !videoId.equals(itemId)) continue;

                String title = readRunsText(item.optJSONObject("title"));
                String byline = readRunsText(item.optJSONObject("longBylineText"));
                if (byline.isEmpty()) byline = readRunsText(item.optJSONObject("shortBylineText"));
                String artist = cleanBylineArtist(byline);

                if (!title.isEmpty()) {
                    return new NowPlayingInfo(videoId, title, artist, pos, len);
                }
            }
        } catch (Exception ex) {
            Logger.printDebug(() -> "YTM next metadata lookup failed for " + videoId + ": " + ex.getMessage());
        }

        // Fallback to YouTube oEmbed
        HttpURLConnection conn = null;
        try {
            String url = "https://www.youtube.com/oembed?url="
                    + URLEncoder.encode("https://www.youtube.com/watch?v=" + videoId, "UTF-8")
                    + "&format=json";
            conn = Requester.openConnection(url);
            conn.setConnectTimeout(4_000);
            conn.setReadTimeout(4_000);
            if (conn.getResponseCode() == 200) {
                try (BufferedReader br = new BufferedReader(
                        new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                    StringBuilder sb = new StringBuilder();
                    String line;
                    while ((line = br.readLine()) != null) sb.append(line);
                    JSONObject obj = new JSONObject(sb.toString());
                    String title = obj.optString("title", "").trim();
                    String author = obj.optString("author_name", "").trim();
                    if (!title.isEmpty()) {
                        return new NowPlayingInfo(videoId, title, author, pos, len);
                    }
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (conn != null) conn.disconnect();
        }
        return null;
    }

    /**
     * Searches YouTube Music returning verified candidates with exact videoId, title, and artist.
     * Used directly by the AI agent's search_ytm tool so AI binds exact videoIds.
     */
    public static List<YtmResult> search(String query, boolean includeVideos, int maxResults) {
        Map<String, YtmResult> results = new LinkedHashMap<>();
        if (query == null || query.trim().isEmpty()) return new ArrayList<>();
        String q = query.trim();

        try {
            if (includeVideos) {
                collectFromSearchRequest(new JSONObject().put("query", q), results, maxResults);
            }
            if (results.size() < maxResults) {
                collectFromSearchRequest(
                        new JSONObject().put("query", q).put("params", SONGS_FILTER),
                        results, maxResults);
            }
            if (!includeVideos && results.isEmpty()) {
                collectFromSearchRequest(new JSONObject().put("query", q), results, maxResults);
            }
        } catch (Exception ex) {
            Logger.printDebug(() -> "YtmSearchTool search failed for '" + q + "': " + ex.getMessage());
        }

        return new ArrayList<>(results.values());
    }

    private static void collectFromSearchRequest(JSONObject body, Map<String, YtmResult> out, int max) {
        try {
            JSONObject resp = requestWebRemix(SEARCH_URL, body);

            // 1. Top Result Card (only Songs / Videos, skip Artist/Album/Playlist cards)
            List<JSONObject> cards = new ArrayList<>();
            collectRenderers(resp, "musicCardShelfRenderer", cards);
            for (int i = 0; i < cards.size() && out.size() < max; i++) {
                JSONObject card = cards.get(i);
                String title = readRunsText(card.optJSONObject("title"));
                String subtitle = readRunsText(card.optJSONObject("subtitle"));
                if (title.isEmpty() || isNonTrackSubtitle(subtitle)) continue;
                String vid = extractCardVideoId(card);
                if (vid != null && !out.containsKey(vid)) {
                    out.put(vid, new YtmResult(vid, title, cleanBylineArtist(subtitle), "Top"));
                }
            }

            // 2. Standard List Rows (Songs / Videos)
            List<JSONObject> rows = new ArrayList<>();
            collectRenderers(resp, "musicResponsiveListItemRenderer", rows);
            for (int i = 0; i < rows.size() && out.size() < max; i++) {
                JSONObject row = rows.get(i);
                JSONArray cols = row.optJSONArray("flexColumns");
                if (cols == null || cols.length() == 0) continue;

                String title = readFlexColumn(cols.optJSONObject(0));
                String subtitle = cols.length() > 1 ? readFlexColumn(cols.optJSONObject(1)) : "";
                if (title.isEmpty()) continue;

                String vid = extractRowVideoId(row);
                if (vid != null && !out.containsKey(vid)) {
                    String kind = subtitle.toLowerCase(Locale.US).contains("video") ? "Video" : "Song";
                    out.put(vid, new YtmResult(vid, title, cleanBylineArtist(subtitle), kind));
                }
            }
        } catch (Exception ignored) {
        }
    }

    private static boolean isNonTrackSubtitle(String subtitle) {
        String s = subtitle.toLowerCase(Locale.US);
        return s.startsWith("artist") || s.startsWith("album") || s.startsWith("playlist")
                || s.startsWith("ep") || s.startsWith("single") || s.startsWith("podcast");
    }

    private static String cleanBylineArtist(String subtitle) {
        if (subtitle == null || subtitle.isEmpty()) return "";
        // YTM subtitles look like: "Song • Pradeep Rangana • 3:45" or "Pradeep Rangana • Album • 2024"
        String[] parts = subtitle.split("\\s*[•·]\\s*");
        List<String> clean = new ArrayList<>();
        for (String p : parts) {
            String t = p.trim();
            String lower = t.toLowerCase(Locale.US);
            if (t.isEmpty() || lower.equals("song") || lower.equals("video")
                    || lower.endsWith("views") || lower.endsWith("plays")
                    || t.matches("^\\d{1,2}:\\d{2}(:\\d{2})?$")
                    || t.matches("^\\d{4}$")) {
                continue;
            }
            clean.add(t);
        }
        return clean.isEmpty() ? subtitle.trim() : clean.get(0);
    }

    @Nullable
    private static String extractCardVideoId(JSONObject card) {
        JSONObject onTap = card.optJSONObject("onTap");
        if (onTap != null) {
            JSONObject we = onTap.optJSONObject("watchEndpoint");
            if (we != null) {
                String id = we.optString("videoId", "");
                if (!id.isEmpty()) return id;
            }
        }
        List<JSONObject> items = new ArrayList<>();
        collectRenderers(card, "playlistItemData", items);
        for (JSONObject item : items) {
            String id = item.optString("videoId", "");
            if (!id.isEmpty()) return id;
        }
        return null;
    }

    @Nullable
    private static String extractRowVideoId(JSONObject row) {
        List<JSONObject> items = new ArrayList<>();
        collectRenderers(row, "playlistItemData", items);
        for (JSONObject item : items) {
            String id = item.optString("videoId", "");
            if (!id.isEmpty()) return id;
        }
        JSONObject overlay = row.optJSONObject("overlay");
        if (overlay != null) {
            List<JSONObject> eps = new ArrayList<>();
            collectRenderers(overlay, "watchEndpoint", eps);
            for (JSONObject ep : eps) {
                String id = ep.optString("videoId", "");
                if (!id.isEmpty()) return id;
            }
        }
        return null;
    }

    private static String readFlexColumn(@Nullable JSONObject col) {
        if (col == null) return "";
        JSONObject renderer = col.optJSONObject("musicResponsiveListItemFlexColumnRenderer");
        return renderer == null ? "" : readRunsText(renderer.optJSONObject("text"));
    }

    private static String readRunsText(@Nullable JSONObject textObj) {
        if (textObj == null) return "";
        JSONArray runs = textObj.optJSONArray("runs");
        if (runs == null) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < runs.length(); i++) {
            JSONObject r = runs.optJSONObject(i);
            if (r != null) sb.append(r.optString("text", ""));
        }
        return sb.toString().trim();
    }
}
