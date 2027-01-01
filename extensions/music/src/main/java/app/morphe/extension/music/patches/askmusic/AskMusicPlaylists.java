/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6285
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.music.patches.askmusic;

import static app.morphe.extension.music.patches.EnableAudioVideoSwitchPatch.SEARCH_URL;
import static app.morphe.extension.music.shared.WebRequests.SONGS_FILTER;
import static app.morphe.extension.music.shared.WebRequests.collectRenderers;
import static app.morphe.extension.music.shared.WebRequests.requestWebRemix;
import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;

import app.morphe.extension.music.patches.askmusic.AskMusicData.Playlist;
import app.morphe.extension.music.patches.askmusic.AskMusicData.Track;
import app.morphe.extension.music.patches.musiclinks.MusicLinks;
import app.morphe.extension.music.patches.smartdownloads.SmartDownloadsPatch;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.music.shared.AccountHistoryClient;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.innertube.utils.InnertubeText;
import app.morphe.extension.shared.requests.Requester;
import app.morphe.extension.shared.utils.JsonUtils;

final class AskMusicPlaylists {

    private static final String YOUTUBE_API_URL = "https://www.googleapis.com/youtube/v3";
    private static final String WATCH_URL = "https://music.youtube.com/watch?v=";

    private static final int MAX_SEARCHES = 10;
    private static final int MAX_RESULTS = 20;
    private static final int MAX_RESULTS_OF_SEARCH = 8;
    private static final int MAX_RESULTS_TO_MATCH = 5;
    private static final int SEARCH_THREAD_KEEP_ALIVE_SECONDS = 10;
    private static final long MAX_SEARCH_NANOSECONDS = TimeUnit.SECONDS.toNanos(15);
    private static final long OFFLINE_PROPAGATION_DELAY_MS = 1200;

    private static final ThreadPoolExecutor searchExecutor = new ThreadPoolExecutor(MAX_SEARCHES, MAX_SEARCHES,
            SEARCH_THREAD_KEEP_ALIVE_SECONDS, TimeUnit.SECONDS, new LinkedBlockingQueue<>());

    static {
        searchExecutor.allowCoreThreadTimeOut(true);
    }

    private static final Set<String> RESULT_TYPES = Set.of("Song", "Video");
    private static final String SUBTITLE_SEPARATOR = " • ";
    private static final Map<String, String> videoIds = new ConcurrentHashMap<>();

    record SearchHit(String videoId, String title, String subtitle) {
        String promptLine() {
            return "[videoId: " + videoId + "] " + title + (subtitle.isEmpty() ? "" : " - " + subtitle);
        }

        Track toTrack() {
            String[] parts = subtitle.split(SUBTITLE_SEPARATOR);
            final int artistIndex = parts.length > 1 && RESULT_TYPES.contains(parts[0]) ? 1 : 0;
            return new Track(title, parts[artistIndex].trim(), videoId);
        }
    }

    private AskMusicPlaylists() {}

    static List<SearchHit> search(List<String> queries, boolean includeVideos) throws Exception {
        Map<String, String> uniqueQueries = new LinkedHashMap<>();
        for (String query : queries) {
            if (uniqueQueries.size() == MAX_SEARCHES) break;
            uniqueQueries.putIfAbsent(query.toLowerCase(Locale.ROOT), query);
        }
        if (uniqueQueries.isEmpty()) return List.of();

        final long deadline = System.nanoTime() + MAX_SEARCH_NANOSECONDS;
        List<Future<List<SearchHit>>> searches = new ArrayList<>();
        for (String query : uniqueQueries.values()) {
            searches.add(searchExecutor.submit(() -> {
                List<SearchHit> hits = new ArrayList<>();
                try {
                    if (includeVideos) hits.addAll(request(query, false));
                    hits.addAll(request(query, true));
                } catch (Exception ex) {
                    Logger.printInfo(() -> "Search failed: " + query, ex);
                }
                return hits;
            }));
        }

        final int maxResults = Math.min(MAX_RESULTS_OF_SEARCH, MAX_RESULTS / searches.size());
        Map<String, SearchHit> results = new LinkedHashMap<>();
        for (Future<List<SearchHit>> search : searches) {
            int added = 0;
            for (SearchHit hit : getUntil(deadline, search, List.of())) {
                if (added == maxResults) break;
                if (results.putIfAbsent(hit.videoId(), hit) == null) added++;
            }
        }
        return new ArrayList<>(results.values());
    }

    private static <T> T getUntil(long deadline, Future<T> search, T fallback) throws Exception {
        try {
            return search.get(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
        } catch (TimeoutException ex) {
            Logger.printInfo(() -> "Search takes too long, continuing without it", ex);
            search.cancel(false);
            return fallback;
        }
    }

    private static List<SearchHit> request(String query, boolean songsOnly) throws Exception {
        JSONObject body = new JSONObject().put("query", query);
        if (songsOnly) body.put("params", SONGS_FILTER);
        Map<String, SearchHit> hits = new LinkedHashMap<>();
        addSearchHits(requestWebRemix(SEARCH_URL, body), hits);
        return new ArrayList<>(hits.values());
    }

    private static String findSong(Track song, boolean includeVideos) throws Exception {
        String query = song.query();
        String saved = videoIds.get(query);
        if (saved != null && !(saved.isEmpty() && includeVideos)) return saved;

        Track found = findMatch(song, request(query, true));
        if (found == null && includeVideos) found = findMatch(song, request(query, false));
        String videoId = found == null ? "" : found.videoId();
        videoIds.put(query, videoId);
        return videoId;
    }

    @Nullable
    private static Track findMatch(Track song, List<SearchHit> hits) {
        List<Track> results = new ArrayList<>();
        for (SearchHit hit : hits.subList(0, Math.min(MAX_RESULTS_TO_MATCH, hits.size()))) {
            results.add(hit.toTrack());
        }
        return AskMusicSongMatch.find(song, results);
    }

    static List<Track> verify(List<Track> tracks, Map<String, Track> songs, boolean includeVideos) throws Exception {
        final long deadline = System.nanoTime() + MAX_SEARCH_NANOSECONDS;
        List<Future<Track>> searches = new ArrayList<>();
        for (Track track : tracks) {
            Track known = songs.get(track.videoId());
            searches.add(known != null && AskMusicSongMatch.find(track, List.of(known)) != null
                    ? CompletableFuture.completedFuture(track)
                    : searchExecutor.submit(() -> verify(track, known, includeVideos)));
        }

        List<Track> verified = new ArrayList<>();
        Set<String> added = new HashSet<>();
        for (int i = 0; i < tracks.size(); i++) {
            Track picked = tracks.get(i);
            Track track = getUntil(deadline, searches.get(i), picked.withoutId());
            if (track == null) continue;

            for (String id : List.of(track.videoId(), picked.videoId())) {
                if (!id.isEmpty()) songs.putIfAbsent(id, track);
            }

            final boolean isNewId = track.videoId().isEmpty() || added.add(track.videoId());
            if (added.add(AskMusicSongMatch.key(track)) && isNewId) verified.add(track);
        }
        return verified;
    }

    @Nullable
    private static Track verify(Track track, @Nullable Track known, boolean includeVideos) {
        try {
            String videoId = findSong(track, includeVideos);
            return videoId.isEmpty() ? known : new Track(track.title(), track.artist(), videoId);
        } catch (Exception ex) {
            Logger.printInfo(() -> "Could not search: " + track.label(), ex);
            return track.withoutId();
        }
    }

    private static void addSearchHits(JSONObject results, Map<String, SearchHit> hits) {
        List<JSONObject> cards = new ArrayList<>();
        collectRenderers(results, "musicCardShelfRenderer", cards);
        for (JSONObject card : cards) {
            JSONObject watch = JsonUtils.findObject(card, "onTap", "watchEndpoint");
            addSearchHit(hits, watch, InnertubeText.of(card.optJSONObject("title")).trim(),
                    InnertubeText.of(card.optJSONObject("subtitle")).trim());
        }

        List<JSONObject> rows = new ArrayList<>();
        collectRenderers(results, "musicResponsiveListItemRenderer", rows);
        for (JSONObject row : rows) {
            JSONArray columns = row.optJSONArray("flexColumns");
            if (columns == null) continue;
            addSearchHit(hits, row.optJSONObject("playlistItemData"),
                    columnText(columns.optJSONObject(0)), columnText(columns.optJSONObject(1)));
        }
    }

    private static void addSearchHit(Map<String, SearchHit> hits, @Nullable JSONObject item,
                                     String title, String subtitle) {
        String videoId = item == null ? "" : item.optString("videoId");
        if (!videoId.isEmpty() && !title.isEmpty()) {
            hits.putIfAbsent(videoId, new SearchHit(videoId, title, subtitle));
        }
    }

    private static String columnText(@Nullable JSONObject column) {
        JSONObject renderer = JsonUtils.findObject(column, "musicResponsiveListItemFlexColumnRenderer");
        return renderer == null ? "" : InnertubeText.of(renderer.optJSONObject("text")).trim();
    }

    static void findVideoId(Track track, Consumer<String> onFound) {
        if (!track.videoId().isEmpty()) {
            onFound.accept(track.videoId());
            return;
        }
        String saved = videoIds.get(track.query());
        if (saved != null) {
            onFound.accept(saved.isEmpty() ? null : saved);
            return;
        }
        searchExecutor.execute(() -> {
            String id = videoId(track);
            Utils.runOnMainThread(() -> onFound.accept(id));
        });
    }

    @Nullable
    static String videoId(Track track) {
        if (!track.videoId().isEmpty()) return track.videoId();

        try {
            String videoId = MusicLinks.retryOnce(() -> findSong(track, false));
            return videoId.isEmpty() ? null : videoId;
        } catch (Exception ex) {
            Logger.printInfo(() -> "Could not search: " + track.label(), ex);
            return null;
        }
    }

    static void play(Context context, List<Track> tracks) {
        Utils.showToastShort(str("morphe_music_ask_music_playing"));
        Utils.runOnBackgroundThread(() -> {
            try {
                List<Future<String>> searches = new ArrayList<>();
                for (Track track : tracks) {
                    searches.add(searchExecutor.submit(() -> videoId(track)));
                }
                List<String> ids = new ArrayList<>();
                for (Future<String> search : searches) {
                    String id = search.get();
                    if (id != null && !ids.contains(id)) ids.add(id);
                }

                if (ids.isEmpty()) {
                    Utils.showToastLong(str("morphe_music_ask_music_not_found"));
                } else {
                    MusicLinks.playVideos(context, ids, tracks.size());
                }
            } catch (Exception ex) {
                Logger.printInfo(() -> "Could not play: " + tracks, ex);
                Utils.showToastLong(str("morphe_music_ask_music_not_found"));
            }
        });
    }

    static String toM3u(Playlist playlist) {
        StringBuilder m3u = new StringBuilder("#EXTM3U\n#PLAYLIST:").append(playlist.title()).append('\n');
        for (Track track : playlist.tracks()) {
            m3u.append("#EXTINF:-1,").append(track.artist()).append(" - ").append(track.title()).append('\n');
            String id = !track.videoId().isEmpty() ? track.videoId() : videoIds.get(track.query());
            m3u.append(id == null || id.isEmpty() ? "ytsearch:" + track.query() : WATCH_URL + id).append('\n');
        }
        return m3u.toString();
    }

    static void syncToYouTube(Playlist playlist) {
        syncToYouTube(playlist, false);
    }

    static void syncToYouTube(Playlist playlist, boolean downloadAsPlaylist) {
        String token = Settings.ASK_MUSIC_YOUTUBE_TOKEN.get().trim();
        if (token.isEmpty() && AccountHistoryClient.isAuthenticated()) {
            Utils.showToastShort(str("morphe_music_ask_music_syncing"));
            Utils.runOnBackgroundThread(() -> {
                try {
                    List<String> ids = new ArrayList<>();
                    for (Track track : playlist.tracks()) {
                        String vid = videoId(track);
                        if (vid != null) ids.add(vid);
                    }
                    String playlistId = AccountHistoryClient.createYouTubePlaylist(
                            playlist.title(), playlist.description(),
                            Settings.ASK_MUSIC_YOUTUBE_PRIVACY.get(), ids);
                    triggerPlaylistDownloadIfRequested(playlistId, downloadAsPlaylist);
                    Utils.showToastLong(str("morphe_music_ask_music_synced"));
                } catch (Exception ex) {
                    Logger.printInfo(() -> "Could not sync playlist via InnerTube", ex);
                    Utils.showToastLong(str("morphe_music_ask_music_sync_failed", ex.getMessage()));
                }
            });
            return;
        }

        if (token.isEmpty()) {
            Utils.showToastLong(str("morphe_music_ask_music_youtube_token_missing"));
            return;
        }

        Utils.showToastShort(str("morphe_music_ask_music_syncing"));
        Utils.runOnBackgroundThread(() -> {
            try {
                JSONObject created = postYouTube(token, "/playlists?part=snippet,status", new JSONObject()
                        .put("snippet", new JSONObject()
                                .put("title", playlist.title())
                                .put("description", playlist.description()))
                        .put("status", new JSONObject()
                                .put("privacyStatus", Settings.ASK_MUSIC_YOUTUBE_PRIVACY.get())));
                String playlistId = created.getString("id");

                for (Track track : playlist.tracks()) {
                    String videoId = videoId(track);
                    if (videoId == null) continue;
                    postYouTube(token, "/playlistItems?part=snippet", new JSONObject()
                            .put("snippet", new JSONObject()
                                    .put("playlistId", playlistId)
                                    .put("resourceId", new JSONObject()
                                            .put("kind", "youtube#video")
                                            .put("videoId", videoId))));
                }
                triggerPlaylistDownloadIfRequested(playlistId, downloadAsPlaylist);
                Utils.showToastLong(str("morphe_music_ask_music_synced"));
            } catch (Exception ex) {
                Logger.printInfo(() -> "Could not sync the playlist", ex);
                Utils.showToastLong(str("morphe_music_ask_music_sync_failed", ex.getMessage()));
            }
        });
    }

    private static void triggerPlaylistDownloadIfRequested(String playlistId, boolean downloadAsPlaylist) {
        if (!downloadAsPlaylist || !SmartDownloadsPatch.isPatchIncluded()) return;
        try {
            Thread.sleep(OFFLINE_PROPAGATION_DELAY_MS);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
        SmartDownloadsPatch.savePlaylist(playlistId);
    }

    private static JSONObject postYouTube(String token, String path, JSONObject body) throws Exception {
        HttpURLConnection connection = Requester.openConnection(YOUTUBE_API_URL + path);
        try {
            connection.setRequestMethod("POST");
            connection.setRequestProperty("Authorization", "Bearer " + token);
            connection.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            connection.setDoOutput(true);
            Requester.writeBody(connection, body.toString().getBytes(StandardCharsets.UTF_8));

            int code = connection.getResponseCode();
            if (code < 200 || code >= 300) {
                throw new IOException(code + " " + Requester.parseErrorString(connection));
            }
            return Requester.parseJSONObject(connection);
        } finally {
            connection.disconnect();
        }
    }
}
