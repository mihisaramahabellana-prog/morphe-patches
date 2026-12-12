package app.morphe.extension.music.patches.askmusic;

import static app.morphe.extension.music.shared.WebRequests.collectRenderers;
import static app.morphe.extension.music.shared.WebRequests.requestWebRemix;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.requests.Requester;

public final class AskLyricsEngine {

    private static final String NEXT_URL = "https://music.youtube.com/youtubei/v1/next";
    private static final String BROWSE_URL = "https://music.youtube.com/youtubei/v1/browse";

    private AskLyricsEngine() {}

    @Nullable
    public static AskMusicModels.LyricsCardData fetchLyrics(String title, String artist, @Nullable String knownVideoId) {
        if (title == null || title.trim().isEmpty()) return null;

        // 1. Try LRCLIB first (cleanest lyrics + metadata)
        AskMusicModels.LyricsCardData lrc = fetchFromLrclib(title.trim(), artist == null ? "" : artist.trim(), knownVideoId);
        if (lrc != null) return lrc;

        // 2. Fallback to YouTube Music native lyrics tab if we have or can find a videoId
        String vid = (knownVideoId != null && !knownVideoId.trim().isEmpty()) ? knownVideoId.trim() : null;
        if (vid == null) {
            List<YtmSearchTool.YtmResult> hits = YtmSearchTool.search(
                    (title + " " + (artist == null ? "" : artist)).trim(), false, 1);
            if (!hits.isEmpty()) vid = hits.get(0).videoId;
        }
        if (vid != null) {
            return fetchFromYtmNative(vid, title.trim(), artist == null ? "" : artist.trim());
        }
        return null;
    }

    @Nullable
    private static AskMusicModels.LyricsCardData fetchFromLrclib(String title, String artist, @Nullable String knownVideoId) {
        try {
            String query = artist.isEmpty() ? title : (title + " " + artist);
            String url = "https://lrclib.net/api/search?q=" + URLEncoder.encode(query, "UTF-8");
            String body = fetchHttpText(url);
            if (body.isEmpty()) return null;

            JSONArray arr = new JSONArray(body);
            String titleLower = title.toLowerCase(Locale.US);
            String artistLower = artist.toLowerCase(Locale.US);

            JSONObject bestObj = null;
            int bestScore = Integer.MIN_VALUE;
            for (int i = 0; i < Math.min(8, arr.length()); i++) {
                JSONObject item = arr.optJSONObject(i);
                if (item == null) continue;
                String plain = item.optString("plainLyrics", "").trim();
                if (plain.isEmpty()) plain = stripLrcTimestamps(item.optString("syncedLyrics", ""));
                if (plain.isEmpty()) continue;

                String trackName = item.optString("trackName", "").toLowerCase(Locale.US);
                String artistName = item.optString("artistName", "").toLowerCase(Locale.US);
                int score = 0;
                if (trackName.equals(titleLower)) score += 60;
                else if (trackName.contains(titleLower) || titleLower.contains(trackName)) score += 35;
                if (!artistLower.isEmpty() && (artistName.contains(artistLower) || artistLower.contains(artistName))) {
                    score += 30;
                }
                if (score > bestScore) {
                    bestScore = score;
                    bestObj = item;
                }
            }

            if (bestObj != null && bestScore >= 25) {
                String plain = bestObj.optString("plainLyrics", "").trim();
                if (plain.isEmpty()) plain = stripLrcTimestamps(bestObj.optString("syncedLyrics", ""));
                return new AskMusicModels.LyricsCardData(
                        bestObj.optString("trackName", title),
                        bestObj.optString("artistName", artist),
                        "LRCLIB",
                        plain,
                        "",
                        knownVideoId,
                        false
                );
            }
        } catch (Exception ex) {
            Logger.printDebug(() -> "LRCLIB lookup skipped: " + ex.getMessage());
        }
        return null;
    }

    @Nullable
    private static AskMusicModels.LyricsCardData fetchFromYtmNative(String videoId, String title, String artist) {
        try {
            JSONObject nextResp = requestWebRemix(NEXT_URL, new JSONObject().put("videoId", videoId));
            List<JSONObject> tabs = new ArrayList<>();
            collectRenderers(nextResp, "tabRenderer", tabs);

            String lyricsBrowseId = null;
            for (JSONObject tab : tabs) {
                String tabTitle = tab.optString("title", "").toLowerCase(Locale.US);
                if (tabTitle.contains("lyric")) {
                    JSONObject endpoint = tab.optJSONObject("endpoint");
                    if (endpoint != null) {
                        JSONObject browse = endpoint.optJSONObject("browseEndpoint");
                        if (browse != null) {
                            lyricsBrowseId = browse.optString("browseId", "");
                            if (!lyricsBrowseId.isEmpty()) break;
                        }
                    }
                }
            }

            if (lyricsBrowseId == null || lyricsBrowseId.isEmpty()) return null;

            JSONObject browseResp = requestWebRemix(BROWSE_URL, new JSONObject().put("browseId", lyricsBrowseId));
            List<JSONObject> shelves = new ArrayList<>();
            collectRenderers(browseResp, "musicDescriptionShelfRenderer", shelves);
            for (JSONObject shelf : shelves) {
                String text = readRuns(shelf.optJSONObject("description"));
                if (!text.isEmpty()) {
                    return new AskMusicModels.LyricsCardData(title, artist, "YouTube Music", text, "", videoId, false);
                }
            }
        } catch (Exception ex) {
            Logger.printDebug(() -> "YTM native lyrics lookup skipped: " + ex.getMessage());
        }
        return null;
    }

    public static List<String> searchByLyricSnippet(String snippet, int limit) {
        List<String> matches = new ArrayList<>();
        try {
            String clean = snippet.replace("\n", " ").trim();
            if (clean.length() > 140) clean = clean.substring(0, 140);
            String url = "https://lrclib.net/api/search?q=" + URLEncoder.encode(clean, "UTF-8");
            String body = fetchHttpText(url);
            if (body.isEmpty()) return matches;

            JSONArray arr = new JSONArray(body);
            for (int i = 0; i < Math.min(limit, arr.length()); i++) {
                JSONObject item = arr.optJSONObject(i);
                if (item == null) continue;
                String track = item.optString("trackName", "").trim();
                String artist = item.optString("artistName", "").trim();
                if (!track.isEmpty()) {
                    matches.add(track + (artist.isEmpty() ? "" : " - " + artist));
                }
            }
        } catch (Exception ignored) {}
        return matches;
    }

    private static String stripLrcTimestamps(String synced) {
        if (synced == null || synced.isEmpty()) return "";
        return synced.replaceAll("\\[\\d{1,2}:\\d{2}(?:\\.\\d{1,3})?\\]", "").trim();
    }

    private static String readRuns(@Nullable JSONObject textObj) {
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

    private static String fetchHttpText(String url) {
        HttpURLConnection conn = null;
        try {
            conn = Requester.openConnection(url);
            conn.setConnectTimeout(4_500);
            conn.setReadTimeout(5_000);
            conn.setRequestProperty("User-Agent", "MorpheAskMusic/2.0 (Android)");
            if (conn.getResponseCode() < 200 || conn.getResponseCode() >= 300) return "";
            try (BufferedReader br = new BufferedReader(
                    new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = br.readLine()) != null) sb.append(line);
                return sb.toString();
            }
        } catch (Exception ignored) {
            return "";
        } finally {
            if (conn != null) conn.disconnect();
        }
    }
}
