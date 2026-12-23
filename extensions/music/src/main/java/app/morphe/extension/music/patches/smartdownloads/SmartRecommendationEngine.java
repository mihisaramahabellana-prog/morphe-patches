/*
 * Copyright 2026 Morphe.
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.music.patches.smartdownloads;

import static app.morphe.extension.shared.StringRef.str;

import android.graphics.Bitmap;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.music.shared.VideoInformation;
import app.morphe.extension.shared.Logger;

/**
 * Generates and ranks song recommendations using {@link SmartTasteAnalyzer} and YouTube Music's
 * WEB_REMIX next/related metadata, falling back to local uncached listening candidates when offline.
 * <p>
 * Approved recommendations are handed to {@link SmartDownloadsManager#requestDownload(String, String, String, String)}.
 */
public final class SmartRecommendationEngine {

    private static final String YTM_NEXT_URL = "https://music.youtube.com/youtubei/v1/next?prettyPrint=false";
    private static final String CLIENT_NAME = "WEB_REMIX";
    private static final String CLIENT_VERSION = "1.20250101.01.00";
    private static final int CONNECT_TIMEOUT_MS = 6000;
    private static final int READ_TIMEOUT_MS = 8000;
    private static final int MAX_SEED_QUERIES = 3;
    private static final int MAX_RECOMMENDATIONS = 20;
    private static final long CACHE_TTL_MS = TimeUnit.MINUTES.toMillis(20);

    @Nullable
    private static volatile SmartRecommendationEngine instance;

    private final SmartRecommendationFeedback feedback = new SmartRecommendationFeedback();
    private volatile List<SmartRecommendation> cachedRecommendations = Collections.emptyList();
    private volatile long lastFetchMs;
    @Nullable
    private volatile SmartTasteProfile lastProfile;

    private SmartRecommendationEngine() {
    }

    public static SmartRecommendationEngine getInstance() {
        SmartRecommendationEngine current = instance;
        if (current == null) {
            synchronized (SmartRecommendationEngine.class) {
                current = instance;
                if (current == null) {
                    current = new SmartRecommendationEngine();
                    instance = current;
                }
            }
        }
        return current;
    }

    public SmartRecommendationFeedback getFeedback() {
        return feedback;
    }

    @Nullable
    public SmartTasteProfile getLastProfile() {
        return lastProfile;
    }

    public List<SmartRecommendation> getCachedRecommendations() {
        return cachedRecommendations;
    }

    /**
     * Loads recommendations synchronously on a background thread.
     */
    public List<SmartRecommendation> loadRecommendations(SmartDownloadsManager manager, boolean forceRefresh) {
        if (!Settings.SMART_DOWNLOADS_TASTE_AI.get()) {
            cachedRecommendations = Collections.emptyList();
            return cachedRecommendations;
        }

        final long now = System.currentTimeMillis();
        if (!forceRefresh && !cachedRecommendations.isEmpty() && (now - lastFetchMs) < CACHE_TTL_MS) {
            return filterActiveCandidates(cachedRecommendations, manager);
        }

        List<SmartDownloadTrack> allTracks = manager.getAllTracksSorted();
        SmartTasteProfile profile = SmartTasteAnalyzer.analyze(allTracks, feedback);
        lastProfile = profile;
        if (profile.isEmpty()) {
            cachedRecommendations = Collections.emptyList();
            return cachedRecommendations;
        }

        Map<String, SmartRecommendation> merged = new LinkedHashMap<>();
        Set<String> seenTitleKeys = new HashSet<>();

        // 1. Fetch related candidates from YouTube Music WEB_REMIX next endpoint using top seed tracks.
        int seedsChecked = 0;
        for (SmartDownloadTrack seed : profile.seedTracks) {
            if (seedsChecked >= MAX_SEED_QUERIES) break;
            if (!VideoInformation.isVideoId(seed.videoId)) continue;
            seedsChecked++;

            List<RawCandidate> related = fetchRelatedFromYtm(seed.videoId);
            for (RawCandidate raw : related) {
                if (merged.containsKey(raw.videoId)) continue;
                if (!isEligible(raw.videoId, manager)) continue;

                String titleKey = normalizeTitleKey(raw.title);
                if (!titleKey.isEmpty() && !seenTitleKeys.add(titleKey)) continue;

                int score = computeMatchScore(raw.title, raw.artist, seed.artist, profile);
                String seedDisplay = !seed.artist.isBlank()
                        ? SmartTasteAnalyzer.extractPrimaryArtist(seed.artist)
                        : seed.title;
                String reason = seedDisplay.isEmpty()
                        ? str("morphe_music_smart_downloads_rec_reason_taste")
                        : str("morphe_music_smart_downloads_rec_reason_artist", seedDisplay);
                merged.put(raw.videoId, new SmartRecommendation(
                        raw.videoId, raw.title, raw.artist, raw.thumbnailUrl,
                        score, reason, seedDisplay, false
                ));
            }
        }

        // 2. Include local uncached candidates (near-threshold or previously played songs).
        for (SmartDownloadTrack track : allTracks) {
            if (merged.containsKey(track.videoId)) continue;
            if (!isEligible(track.videoId, manager)) continue;
            if (track.title.isBlank()) continue;

            String titleKey = normalizeTitleKey(track.title);
            if (!titleKey.isEmpty() && !seenTitleKeys.add(titleKey)) continue;

            int score = computeMatchScore(track.title, track.artist, track.artist, profile);
            String primaryArtist = SmartTasteAnalyzer.extractPrimaryArtist(track.artist);
            String reason = primaryArtist.isEmpty()
                    ? str("morphe_music_smart_downloads_rec_reason_local")
                    : str("morphe_music_smart_downloads_rec_reason_artist", primaryArtist);
            merged.put(track.videoId, new SmartRecommendation(
                    track.videoId, track.title, track.artist, null,
                    score, reason, primaryArtist, true
            ));
        }

        List<SmartRecommendation> ranked = new ArrayList<>(merged.values());
        ranked.sort((a, b) -> Integer.compare(b.matchPercent, a.matchPercent));
        if (ranked.size() > MAX_RECOMMENDATIONS) {
            ranked = new ArrayList<>(ranked.subList(0, MAX_RECOMMENDATIONS));
        }

        cachedRecommendations = Collections.unmodifiableList(ranked);
        lastFetchMs = now;
        return cachedRecommendations;
    }

    private static String normalizeTitleKey(String title) {
        String cleaned = title
                .replaceAll("(?i)\\s*[(\\[](?:from|official|video|audio|lyrics|hd|4k|full).*?[)\\]]", "")
                .replaceAll("[^\\p{L}\\p{Nd}]+", "")
                .toLowerCase(Locale.ROOT);
        return cleaned;
    }

    public void acceptRecommendation(SmartDownloadsManager manager,
                                     SmartRecommendation rec,
                                     @Nullable Bitmap loadedThumbnail) {
        feedback.recordAccepted(rec);
        manager.requestDownload(rec.videoId, rec.title, rec.artist, SmartDownloadTrack.SOURCE_TASTE_AI);
        if (loadedThumbnail != null) {
            manager.saveRecommendationThumbnail(rec.videoId, loadedThumbnail);
        }
        removeFromCache(rec.videoId);
    }

    public void rejectRecommendation(SmartRecommendation rec, boolean notThisType) {
        feedback.recordRejected(rec, notThisType);
        removeFromCache(rec.videoId);
        if (notThisType) {
            lastFetchMs = 0L;
        }
    }

    public void resetTasteProfile() {
        feedback.reset();
        cachedRecommendations = Collections.emptyList();
        lastFetchMs = 0L;
    }

    private void removeFromCache(String videoId) {
        List<SmartRecommendation> filtered = new ArrayList<>();
        for (SmartRecommendation rec : cachedRecommendations) {
            if (!rec.videoId.equals(videoId)) {
                filtered.add(rec);
            }
        }
        cachedRecommendations = Collections.unmodifiableList(filtered);
    }

    private List<SmartRecommendation> filterActiveCandidates(List<SmartRecommendation> list,
                                                             SmartDownloadsManager manager) {
        List<SmartRecommendation> out = new ArrayList<>(list.size());
        for (SmartRecommendation rec : list) {
            if (isEligible(rec.videoId, manager)) {
                out.add(rec);
            }
        }
        return out;
    }

    private boolean isEligible(String videoId, SmartDownloadsManager manager) {
        if (!VideoInformation.isVideoId(videoId)) return false;
        if (feedback.isRejected(videoId)) return false;
        SmartDownloadTrack existing = manager.getTrack(videoId);
        if (existing != null && (existing.isCached || existing.isDownloading || existing.isExcluded)) {
            return false;
        }
        return true;
    }

    private int computeMatchScore(String title, String artist, String seedArtist, SmartTasteProfile profile) {
        double score = 68.0;

        String primary = SmartTasteAnalyzer.extractPrimaryArtist(artist);
        String normArtist = SmartRecommendationFeedback.normalize(primary);
        Double artistWeight = profile.artistAffinityMap.get(normArtist);
        if (artistWeight != null) {
            score += 22.0 * artistWeight;
        } else if (!seedArtist.isEmpty() && normArtist.equals(SmartRecommendationFeedback.normalize(
                SmartTasteAnalyzer.extractPrimaryArtist(seedArtist)))) {
            score += 18.0;
        } else {
            score += 8.0;
        }

        double bias = feedback.getArtistBias(primary);
        score += bias * 12.0;

        if (!title.isBlank() && !profile.recurringStyleTokens.isEmpty()) {
            String lower = title.toLowerCase(Locale.ROOT);
            for (String token : profile.recurringStyleTokens) {
                if (lower.contains(token)) {
                    score += 4.0;
                    break;
                }
            }
        }

        int rounded = (int) Math.round(score);
        return Math.max(55, Math.min(99, rounded));
    }

    private static List<RawCandidate> fetchRelatedFromYtm(String seedVideoId) {
        List<RawCandidate> results = new ArrayList<>();
        HttpURLConnection conn = null;
        try {
            URL url = new URL(YTM_NEXT_URL);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            conn.setRequestProperty("Origin", "https://music.youtube.com");
            conn.setRequestProperty("X-YouTube-Client-Name", "67");
            conn.setRequestProperty("X-YouTube-Client-Version", CLIENT_VERSION);

            JSONObject client = new JSONObject();
            client.put("clientName", CLIENT_NAME);
            client.put("clientVersion", CLIENT_VERSION);
            JSONObject context = new JSONObject();
            context.put("client", client);
            JSONObject body = new JSONObject();
            body.put("context", context);
            body.put("videoId", seedVideoId);
            body.put("playlistId", "RD" + seedVideoId);
            body.put("isAudioOnly", true);

            try (OutputStream os = conn.getOutputStream()) {
                os.write(body.toString().getBytes(StandardCharsets.UTF_8));
            }

            if (conn.getResponseCode() != HttpURLConnection.HTTP_OK) {
                return results;
            }

            StringBuilder sb = new StringBuilder();
            try (BufferedReader br = new BufferedReader(
                    new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) {
                    sb.append(line);
                }
            }

            JSONObject root = new JSONObject(sb.toString());
            extractPanelVideos(root, results);
        } catch (Exception ex) {
            Logger.printDebug(() -> "SmartRecommendationEngine: YTM fetch skipped/failed: " + ex.getMessage());
        } finally {
            if (conn != null) conn.disconnect();
        }
        return results;
    }

    private static void extractPanelVideos(JSONObject root, List<RawCandidate> out) {
        try {
            JSONObject contents = root.optJSONObject("contents");
            if (contents == null) return;
            JSONObject singleCol = contents.optJSONObject("singleColumnMusicWatchNextResultsRenderer");
            if (singleCol == null) return;
            JSONObject tabbed = singleCol.optJSONObject("tabbedRenderer");
            if (tabbed == null) return;
            JSONObject watchNext = tabbed.optJSONObject("watchNextTabbedResultsRenderer");
            if (watchNext == null) return;
            JSONArray tabs = watchNext.optJSONArray("tabs");
            if (tabs == null || tabs.length() == 0) return;

            JSONObject firstTab = tabs.getJSONObject(0).optJSONObject("tabRenderer");
            if (firstTab == null) return;
            JSONObject tabContent = firstTab.optJSONObject("content");
            if (tabContent == null) return;
            JSONObject musicQueue = tabContent.optJSONObject("musicQueueRenderer");
            if (musicQueue == null) return;
            JSONObject queueContent = musicQueue.optJSONObject("content");
            if (queueContent == null) return;
            JSONObject panel = queueContent.optJSONObject("playlistPanelRenderer");
            if (panel == null) return;
            JSONArray items = panel.optJSONArray("contents");
            if (items == null) return;

            for (int i = 0; i < items.length(); i++) {
                JSONObject itemObj = items.optJSONObject(i);
                if (itemObj == null) continue;
                JSONObject renderer = itemObj.optJSONObject("playlistPanelVideoRenderer");
                if (renderer == null) continue;

                String videoId = renderer.optString("videoId", "");
                if (!VideoInformation.isVideoId(videoId)) continue;

                String title = readRunsText(renderer.optJSONObject("title"));
                if (title.isEmpty()) continue;

                String artist = readArtistFromLongByline(renderer.optJSONObject("longBylineText"));
                if (artist.isEmpty()) {
                    artist = readRunsText(renderer.optJSONObject("shortBylineText"));
                }

                String thumbUrl = extractBestThumbnailUrl(renderer.optJSONObject("thumbnail"));
                out.add(new RawCandidate(videoId, title, artist, thumbUrl));
            }
        } catch (Exception ex) {
            Logger.printDebug(() -> "SmartRecommendationEngine: parse panel failed: " + ex.getMessage());
        }
    }

    private static String readRunsText(@Nullable JSONObject textObj) {
        if (textObj == null) return "";
        JSONArray runs = textObj.optJSONArray("runs");
        if (runs == null || runs.length() == 0) {
            return textObj.optString("simpleText", "").trim();
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < runs.length(); i++) {
            JSONObject run = runs.optJSONObject(i);
            if (run != null) {
                sb.append(run.optString("text", ""));
            }
        }
        return sb.toString().trim();
    }

    private static String readArtistFromLongByline(@Nullable JSONObject bylineObj) {
        if (bylineObj == null) return "";
        JSONArray runs = bylineObj.optJSONArray("runs");
        if (runs == null || runs.length() == 0) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < runs.length(); i++) {
            JSONObject run = runs.optJSONObject(i);
            if (run == null) continue;
            String text = run.optString("text", "");
            if (text.contains("•")) break;
            sb.append(text);
        }
        return sb.toString().trim();
    }

    @Nullable
    private static String extractBestThumbnailUrl(@Nullable JSONObject thumbObj) {
        if (thumbObj == null) return null;
        JSONArray thumbs = thumbObj.optJSONArray("thumbnails");
        if (thumbs == null || thumbs.length() == 0) return null;
        JSONObject chosen = thumbs.optJSONObject(Math.min(thumbs.length() - 1, 2));
        if (chosen == null) chosen = thumbs.optJSONObject(0);
        if (chosen == null) return null;
        String url = chosen.optString("url", "");
        if (url.startsWith("//")) url = "https:" + url;
        return url.isEmpty() ? null : url;
    }

    private static final class RawCandidate {
        final String videoId;
        final String title;
        final String artist;
        @Nullable final String thumbnailUrl;

        RawCandidate(String videoId, String title, String artist, @Nullable String thumbnailUrl) {
            this.videoId = videoId;
            this.title = title;
            this.artist = artist;
            this.thumbnailUrl = thumbnailUrl;
        }
    }
}
