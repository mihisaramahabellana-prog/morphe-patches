/*
 * Copyright 2026 Morphe.
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.music.shared;

import android.os.Build;
import android.os.SystemClock;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.innertube.utils.InnertubeText;
import app.morphe.extension.shared.requests.RequestErrors;
import app.morphe.extension.shared.requests.Requester;
import app.morphe.extension.shared.requests.Route;
import app.morphe.extension.shared.utils.JsonUtils;

@SuppressWarnings("unused")
public final class AccountHistoryClient {

    public record HistoryTrack(String videoId, String title, String artist, String section) {
        public String label() {
            return artist.isEmpty() ? title : title + " - " + artist;
        }
    }

    public record HistorySection(String key, String title, List<HistoryTrack> tracks) {
    }

    public record UserPlaylist(String playlistId, String title, String subtitle) {
    }

    private static final String YT_API_URL = "https://youtubei.googleapis.com/youtubei/v1/";
    private static final Route.CompiledRoute BROWSE =
            new Route(Route.Method.POST, "browse?prettyPrint=false").compile();
    private static final Route.CompiledRoute CREATE_PLAYLIST =
            new Route(Route.Method.POST, "playlist/create?prettyPrint=false").compile();
    private static final Route.CompiledRoute EDIT_PLAYLIST =
            new Route(Route.Method.POST, "browse/edit_playlist?prettyPrint=false").compile();
    private static final Route.CompiledRoute NEXT =
            new Route(Route.Method.POST, "next?prettyPrint=false").compile();

    private static final String CLIENT_NAME = "ANDROID_MUSIC";
    private static final int CLIENT_ID = 21;
    private static final String CLASSIC_CLIENT_VERSION = "7.16.53";
    private static final String HISTORY_BROWSE_ID = "FEmusic_history";
    private static final String LIKED_PLAYLIST_ID = "LM";
    private static final String LIKED_BROWSE_ID = "VLLM";
    private static final String LIBRARY_PLAYLISTS_BROWSE_ID = "FEmusic_liked_playlists";
    private static final String BACKUP_PLAYLIST_TITLE = "Morphe Smart Downloads Backup";

    private static final String AUTH_HEADER = "Authorization";
    private static final String[] ACCOUNT_HEADERS = {AUTH_HEADER, "X-Goog-Visitor-Id", "X-Goog-PageId"};
    private static final String[] ACCOUNT_ENDPOINTS = {"browse", "next", "player"};

    private static final long CACHE_TTL_MS = TimeUnit.MINUTES.toMillis(10);
    private static final long DEEP_SEARCH_TIMEOUT_NANOS = TimeUnit.SECONDS.toNanos(7);
    private static final int MAX_LIBRARY_PAGES = 5;
    private static final int MAX_HISTORY_PAGES = 6;
    private static final int MAX_DEEP_SEARCH_PAGES = 20;
    private static final int MAX_LIKED_PAGES = 4;
    private static final int CONNECT_TIMEOUT_MS = 15_000;
    private static final int READ_TIMEOUT_MS = 20_000;

    @Nullable private static volatile Map<String, String> accountHeaders;
    @Nullable private static volatile Runnable onSessionReadyListener;
    private static volatile boolean wasSmartLikedEnabled;

    private static volatile List<HistorySection> cachedHistory = List.of();
    private static volatile long historyFetchedAtMs;
    @Nullable private static volatile String historyContinuation;
    private static volatile String historyLastKey = "recent";
    private static volatile String historyLastTitle = "Recent";
    private static volatile String historyClientVersion = CLASSIC_CLIENT_VERSION;
    private static volatile String lastHistoryDebug = "";

    private static volatile List<HistoryTrack> cachedLiked = List.of();
    private static volatile long likedFetchedAtMs;
    private static volatile int cachedLikedTarget;
    private static volatile List<UserPlaylist> cachedPlaylists = List.of();
    private static volatile long playlistsFetchedAtMs;

    private AccountHistoryClient() {}

    public static String getLastHistoryDebug() {
        return lastHistoryDebug;
    }

    public static boolean isAskMusicAdvancedEnabled() {
        return Settings.ASK_MUSIC_ENABLED.get() && Settings.ASK_MUSIC_ADVANCED_MODE.get();
    }

    public static boolean isSmartDownloadsLikedEnabled() {
        return Settings.SMART_DOWNLOADS.get() && Settings.SMART_DOWNLOADS_LIKED_SYNC.get();
    }

    private static boolean isAnyFeatureEnabled() {
        return isAskMusicAdvancedEnabled() || isSmartDownloadsLikedEnabled();
    }

    public static void setOnSessionReadyListener(@Nullable Runnable listener) {
        onSessionReadyListener = listener;
        if (listener != null && accountHeaders != null && isSmartDownloadsLikedEnabled()) {
            wasSmartLikedEnabled = true;
            Utils.runOnBackgroundThread(listener);
        }
    }

    public static void setRequestHeaders(String url, Map<String, String> headers) {
        try {
            if (!isAnyFeatureEnabled()) {
                wasSmartLikedEnabled = false;
                clearSession();
                return;
            }
            if (!url.startsWith(YT_API_URL)) return;

            if (Utils.isNotEmpty(headers.get(AUTH_HEADER))) {
                Map<String, String> next = new HashMap<>();
                for (String name : ACCOUNT_HEADERS) {
                    String val = headers.get(name);
                    if (Utils.isNotEmpty(val)) next.put(name, val);
                }
                Map<String, String> prev = accountHeaders;
                boolean accountChanged = prev != null && !next.getOrDefault("X-Goog-PageId", "")
                        .equals(prev.getOrDefault("X-Goog-PageId", ""));
                if (accountChanged) clearDataCache();

                accountHeaders = next;
                boolean likedNowEnabled = isSmartDownloadsLikedEnabled();
                boolean likedJustEnabled = likedNowEnabled && !wasSmartLikedEnabled;
                wasSmartLikedEnabled = likedNowEnabled;

                if (onSessionReadyListener != null && (prev == null || accountChanged || likedJustEnabled)) {
                    Utils.runOnBackgroundThread(onSessionReadyListener);
                }
            } else if (isAccountEndpoint(url)) {
                wasSmartLikedEnabled = false;
                clearSession();
            }
        } catch (Exception ex) {
            Logger.printException(() -> "AccountHistoryClient.setRequestHeaders failure", ex);
        }
    }

    public static void clearSession() {
        accountHeaders = null;
        clearDataCache();
    }

    private static void clearDataCache() {
        cachedHistory = List.of();
        historyFetchedAtMs = 0L;
        historyContinuation = null;
        cachedLiked = List.of();
        likedFetchedAtMs = 0L;
        cachedLikedTarget = 0;
        cachedPlaylists = List.of();
        playlistsFetchedAtMs = 0L;
    }

    public static synchronized void invalidateLikedCache() {
        likedFetchedAtMs = 0L;
    }

    public static synchronized void removeLikedTrack(String videoId) {
        if (videoId == null || videoId.isEmpty() || cachedLiked.isEmpty()) return;
        List<HistoryTrack> updated = new ArrayList<>(cachedLiked.size());
        for (HistoryTrack t : cachedLiked) {
            if (!t.videoId().equals(videoId)) updated.add(t);
        }
        cachedLiked = List.copyOf(updated);
    }

    public static boolean isAuthenticated() {
        return accountHeaders != null;
    }

    public static List<String> getCachedHistorySectionKeys() {
        List<String> keys = new ArrayList<>(cachedHistory.size());
        for (HistorySection sec : cachedHistory) keys.add(sec.key());
        return keys;
    }

    private static boolean isAccountEndpoint(String url) {
        int start = YT_API_URL.length();
        for (String ep : ACCOUNT_ENDPOINTS) {
            int end = start + ep.length();
            if (url.startsWith(ep, start) && (url.length() == end || url.charAt(end) == '?')) return true;
        }
        return false;
    }

    public static String createYouTubePlaylist(String title, String description,
                                               String privacyStatus, List<String> videoIds)
            throws IOException, JSONException {
        Map<String, String> headers = accountHeaders;
        if (headers == null) throw new IOException("Session not authenticated");

        String ver = Utils.getAppVersionName();
        JSONObject body = createBody(ver, null)
                .put("title", title)
                .put("privacyStatus", privacyStatus.toUpperCase(Locale.ROOT))
                .put("description", description);
        if (!videoIds.isEmpty()) body.put("videoIds", new JSONArray(videoIds));

        String id = post(headers, CREATE_PLAYLIST, body, ver).optString("playlistId");
        if (id.isEmpty()) throw new IOException("Playlist was not created");
        playlistsFetchedAtMs = 0L;
        return id;
    }

    public static void addVideosToPlaylist(String playlistId, List<String> videoIds)
            throws IOException, JSONException {
        Map<String, String> headers = accountHeaders;
        if (headers == null) throw new IOException("Session not authenticated");
        if (videoIds.isEmpty()) return;

        JSONArray actions = new JSONArray();
        for (String vid : videoIds) {
            if (vid != null && !vid.isEmpty()) {
                actions.put(new JSONObject().put("action", "ACTION_ADD_VIDEO").put("addedVideoId", vid));
            }
        }
        if (actions.length() == 0) return;

        String ver = Utils.getAppVersionName();
        String status = post(headers, EDIT_PLAYLIST,
                createBody(ver, null).put("playlistId", stripVl(playlistId)).put("actions", actions), ver)
                .optString("status");
        if (!"STATUS_SUCCEEDED".equals(status)) throw new IOException("Failed to add tracks: " + status);
        playlistsFetchedAtMs = 0L;
    }

    public static synchronized List<UserPlaylist> getUserPlaylists(int limit, boolean forceRefresh) {
        Map<String, String> headers = accountHeaders;
        if (headers == null || limit <= 0 || !isAnyFeatureEnabled()) return List.of();

        long now = SystemClock.elapsedRealtime();
        if (!forceRefresh && !cachedPlaylists.isEmpty() && now - playlistsFetchedAtMs < CACHE_TTL_MS) {
            return cachedPlaylists.subList(0, Math.min(limit, cachedPlaylists.size()));
        }

        try {
            String ver = Utils.getAppVersionName();
            Map<String, UserPlaylist> found = new LinkedHashMap<>();
            JSONObject body = createBody(ver, null).put("browseId", LIBRARY_PLAYLISTS_BROWSE_ID);

            for (int page = 0; page < MAX_LIBRARY_PAGES && found.size() < limit; page++) {
                JSONObject resp = post(headers, BROWSE, body, ver);
                collectPlaylists(resp, found, limit);
                String token = nextContinuationToken(resp);
                if (found.size() >= limit || token == null) break;
                body = createBody(ver, null).put("continuation", token);
            }

            cachedPlaylists = List.copyOf(found.values());
            playlistsFetchedAtMs = now;
            return cachedPlaylists;
        } catch (Exception ex) {
            RequestErrors.log("AccountHistoryClient.getUserPlaylists", ex);
            return cachedPlaylists.subList(0, Math.min(limit, cachedPlaylists.size()));
        }
    }

    private static void collectPlaylists(JSONObject resp, Map<String, UserPlaylist> found, int limit) {
        List<JSONObject> twoRows = new ArrayList<>();
        WebRequests.collectRenderers(resp, "musicTwoRowItemRenderer", twoRows);
        for (JSONObject row : twoRows) {
            if (found.size() >= limit) return;
            addPlaylistItem(row, getText(row.opt("title")).trim(), getText(row.opt("subtitle")).trim(), found);
        }
        List<JSONObject> listRows = new ArrayList<>();
        WebRequests.collectRenderers(resp, "musicResponsiveListItemRenderer", listRows);
        for (JSONObject row : listRows) {
            if (found.size() >= limit) return;
            JSONArray cols = row.optJSONArray("flexColumns");
            if (cols == null || cols.length() == 0) continue;
            addPlaylistItem(row, columnText(cols.optJSONObject(0)).trim(),
                    cols.length() > 1 ? columnText(cols.optJSONObject(1)).trim() : "", found);
        }
        if (found.isEmpty()) collectAnyPlaylists(resp, found, limit);
    }

    private static void collectAnyPlaylists(@Nullable Object node, Map<String, UserPlaylist> out, int limit) {
        if (out.size() >= limit) return;
        if (node instanceof JSONObject obj) {
            boolean isContainer = obj.has("contents") || obj.has("items") || obj.has("tabs");
            if (!isContainer && obj.has("title")) {
                addPlaylistItem(obj, getText(obj.opt("title")).trim(), getText(obj.opt("subtitle")).trim(), out);
            }
            for (Iterator<String> it = obj.keys(); it.hasNext() && out.size() < limit; ) {
                String key = it.next();
                if (!"menu".equals(key)) collectAnyPlaylists(obj.opt(key), out, limit);
            }
        } else if (node instanceof JSONArray arr) {
            for (int i = 0; i < arr.length() && out.size() < limit; i++) {
                collectAnyPlaylists(arr.opt(i), out, limit);
            }
        }
    }

    private static void addPlaylistItem(JSONObject row, String title, String subtitle, Map<String, UserPlaylist> out) {
        if (title.isEmpty() || BACKUP_PLAYLIST_TITLE.equals(title)) return;
        String pid = row.optString("playlistId");
        if (pid.isEmpty()) {
            String bid = findPlaylistBrowseId(row);
            if (bid != null) pid = stripVl(bid);
        }
        if (!pid.isEmpty()) out.putIfAbsent(pid, new UserPlaylist(pid, title, subtitle));
    }

    @Nullable
    private static String findPlaylistBrowseId(@Nullable Object node) {
        if (node instanceof JSONObject obj) {
            String bid = obj.optString("browseId");
            if (bid.startsWith("VL")) return bid;
            for (Iterator<String> it = obj.keys(); it.hasNext(); ) {
                String key = it.next();
                if ("menu".equals(key)) continue;
                String found = findPlaylistBrowseId(obj.opt(key));
                if (found != null) return found;
            }
        } else if (node instanceof JSONArray arr) {
            for (int i = 0; i < arr.length(); i++) {
                String found = findPlaylistBrowseId(arr.opt(i));
                if (found != null) return found;
            }
        }
        return null;
    }

    public static synchronized List<HistoryTrack> getPlaylistTracks(String playlistId, int maxTracks) {
        Map<String, String> headers = accountHeaders;
        if (headers == null || playlistId.isEmpty() || maxTracks <= 0 || !isAnyFeatureEnabled()) return List.of();
        try {
            String rawId = stripVl(playlistId);
            List<HistoryTrack> out = new ArrayList<>();
            Set<String> seen = new LinkedHashSet<>();

            String ver = Utils.getAppVersionName();
            collectPanelTracks(post(headers, NEXT, createBody(ver, null).put("playlistId", rawId), ver),
                    "Playlist", maxTracks, seen, out);
            if (out.isEmpty()) {
                collectBrowseTracks(post(headers, BROWSE,
                        createBody(CLASSIC_CLIENT_VERSION, null).put("browseId", "VL" + rawId), CLASSIC_CLIENT_VERSION),
                        "Playlist", maxTracks, seen, out);
            }
            return out;
        } catch (Exception ex) {
            RequestErrors.log("AccountHistoryClient.getPlaylistTracks", ex);
            return List.of();
        }
    }

    public static synchronized List<HistorySection> getHistorySections(boolean forceRefresh) {
        Map<String, String> headers = accountHeaders;
        if (headers == null || !isAnyFeatureEnabled()) {
            lastHistoryDebug = "skip:auth=" + (headers != null);
            return List.of();
        }

        long now = SystemClock.elapsedRealtime();
        if (!forceRefresh && !cachedHistory.isEmpty() && now - historyFetchedAtMs < CACHE_TTL_MS) {
            return cachedHistory;
        }

        try {
            List<HistorySection> sections = fetchHistory(headers, CLASSIC_CLIENT_VERSION);
            if (sections.isEmpty()) sections = fetchHistory(headers, Utils.getAppVersionName());
            if (!sections.isEmpty()) {
                cachedHistory = List.copyOf(sections);
                historyFetchedAtMs = now;
            }
            return cachedHistory;
        } catch (Exception ex) {
            lastHistoryDebug = "err:" + ex.getClass().getSimpleName() + ":" + ex.getMessage();
            RequestErrors.log("AccountHistoryClient.getHistorySections", ex);
            return cachedHistory;
        }
    }

    public static synchronized List<HistoryTrack> searchHistoryDeep(String queryLower, int maxMatches) {
        List<HistorySection> sections = getHistorySections(false);
        List<HistoryTrack> matches = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (HistorySection sec : sections) {
            collectMatches(sec.tracks(), queryLower, maxMatches, seen, matches);
        }

        Map<String, String> headers = accountHeaders;
        String token = historyContinuation;
        if (matches.size() >= maxMatches || headers == null || token == null || !isAnyFeatureEnabled()) {
            return matches;
        }

        Map<String, String> titlesByKey = new LinkedHashMap<>();
        Map<String, List<HistoryTrack>> tracksByKey = new LinkedHashMap<>();
        Map<String, Set<String>> seenByKey = new LinkedHashMap<>();
        for (HistorySection sec : sections) {
            titlesByKey.put(sec.key(), sec.title());
            tracksByKey.put(sec.key(), new ArrayList<>(sec.tracks()));
            Set<String> s = new LinkedHashSet<>();
            for (HistoryTrack t : sec.tracks()) s.add(t.videoId());
            seenByKey.put(sec.key(), s);
        }

        long deadline = System.nanoTime() + DEEP_SEARCH_TIMEOUT_NANOS;
        String ver = historyClientVersion;
        String[] cursor = {historyLastKey, historyLastTitle};
        try {
            for (int page = 0; page < MAX_DEEP_SEARCH_PAGES && token != null && matches.size() < maxMatches; page++) {
                if (System.nanoTime() >= deadline) break;
                JSONObject resp = post(headers, BROWSE, createBody(ver, "en").put("continuation", token), ver);
                List<HistoryTrack> pageTracks = new ArrayList<>();
                walkHistoryNodes(resp, cursor, titlesByKey, tracksByKey, seenByKey, pageTracks);
                collectMatches(pageTracks, queryLower, maxMatches, seen, matches);
                token = nextContinuationToken(resp);
            }
            historyContinuation = token;
            historyLastKey = cursor[0];
            historyLastTitle = cursor[1];
            cachedHistory = buildSectionList(titlesByKey, tracksByKey);
            historyFetchedAtMs = SystemClock.elapsedRealtime();
        } catch (Exception ex) {
            RequestErrors.log("AccountHistoryClient.searchHistoryDeep", ex);
        }
        return matches;
    }

    private static List<HistorySection> fetchHistory(Map<String, String> headers, String ver)
            throws IOException, JSONException {
        Map<String, String> titlesByKey = new LinkedHashMap<>();
        Map<String, List<HistoryTrack>> tracksByKey = new LinkedHashMap<>();
        Map<String, Set<String>> seenByKey = new LinkedHashMap<>();
        String[] cursor = {"recent", "Recent"};
        String token = null;
        int pages = 0;

        JSONObject body = createBody(ver, "en").put("browseId", HISTORY_BROWSE_ID);
        for (int page = 0; page < MAX_HISTORY_PAGES; page++) {
            JSONObject resp = post(headers, BROWSE, body, ver);
            pages++;
            walkHistoryNodes(resp, cursor, titlesByKey, tracksByKey, seenByKey, null);
            token = nextContinuationToken(resp);
            if (token == null) break;
            body = createBody(ver, "en").put("continuation", token);
        }

        historyContinuation = token;
        historyLastKey = cursor[0];
        historyLastTitle = cursor[1];
        historyClientVersion = ver;
        List<HistorySection> sections = buildSectionList(titlesByKey, tracksByKey);
        lastHistoryDebug = "ver=" + ver + ",pages=" + pages + ",sec=" + sections.size();
        return sections;
    }

    private static void walkHistoryNodes(@Nullable Object node, String[] cursor,
                                         Map<String, String> titlesByKey,
                                         Map<String, List<HistoryTrack>> tracksByKey,
                                         Map<String, Set<String>> seenByKey,
                                         @Nullable List<HistoryTrack> pageOut) {
        if (node instanceof JSONObject obj) {
            if (obj.has("header")) {
                String hdrTitle = extractSectionHeaderTitle(obj.opt("header"));
                if (!hdrTitle.isEmpty()) {
                    cursor[1] = hdrTitle;
                    cursor[0] = normalizeSectionKey(hdrTitle);
                }
            }
            JSONObject shelf = obj.optJSONObject("musicShelfRenderer");
            if (shelf != null) {
                String title = getText(shelf.opt("title")).trim();
                if (title.isEmpty()) title = extractSectionHeaderTitle(shelf.opt("header"));
                if (title.isEmpty()) title = cursor[1];
                String key = normalizeSectionKey(title);
                cursor[0] = key;
                cursor[1] = title;
                List<HistoryTrack> items = parseShelfTracks(shelf, title);
                appendIntoSection(key, title, items, titlesByKey, tracksByKey, seenByKey);
                if (pageOut != null) pageOut.addAll(items);
                return;
            }
            JSONObject contShelf = obj.optJSONObject("musicShelfContinuation");
            if (contShelf != null) {
                String title = getText(contShelf.opt("title")).trim();
                if (title.isEmpty()) title = cursor[1];
                String key = normalizeSectionKey(title);
                cursor[0] = key;
                cursor[1] = title;
                List<HistoryTrack> items = parseShelfTracks(contShelf, title);
                appendIntoSection(key, title, items, titlesByKey, tracksByKey, seenByKey);
                if (pageOut != null) pageOut.addAll(items);
                return;
            }
            for (Iterator<String> it = obj.keys(); it.hasNext(); ) {
                String k = it.next();
                if (!"header".equals(k) && !"continuation".equals(k)) {
                    walkHistoryNodes(obj.opt(k), cursor, titlesByKey, tracksByKey, seenByKey, pageOut);
                }
            }
        } else if (node instanceof JSONArray arr) {
            for (int i = 0; i < arr.length(); i++) {
                walkHistoryNodes(arr.opt(i), cursor, titlesByKey, tracksByKey, seenByKey, pageOut);
            }
        }
    }

    private static String extractSectionHeaderTitle(@Nullable Object headerNode) {
        if (headerNode == null) return "";
        String t = findTextForKey(headerNode, "title");
        return t != null ? t : "";
    }

    @Nullable
    private static String findTextForKey(@Nullable Object node, String targetKey) {
        if (node instanceof JSONObject obj) {
            if (obj.has(targetKey)) {
                String txt = getText(obj.opt(targetKey)).trim();
                if (!txt.isEmpty()) return txt;
            }
            for (Iterator<String> it = obj.keys(); it.hasNext(); ) {
                String found = findTextForKey(obj.opt(it.next()), targetKey);
                if (found != null) return found;
            }
        } else if (node instanceof JSONArray arr) {
            for (int i = 0; i < arr.length(); i++) {
                String found = findTextForKey(arr.opt(i), targetKey);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static List<HistorySection> buildSectionList(Map<String, String> titlesByKey,
                                                         Map<String, List<HistoryTrack>> tracksByKey) {
        List<HistorySection> sections = new ArrayList<>();
        for (var e : tracksByKey.entrySet()) {
            if (!e.getValue().isEmpty()) {
                sections.add(new HistorySection(e.getKey(), titlesByKey.getOrDefault(e.getKey(), "Recent"),
                        List.copyOf(e.getValue())));
            }
        }
        return sections;
    }

    private static void appendIntoSection(String key, String title, List<HistoryTrack> items,
                                          Map<String, String> titlesByKey,
                                          Map<String, List<HistoryTrack>> tracksByKey,
                                          Map<String, Set<String>> seenByKey) {
        if (items.isEmpty()) return;
        titlesByKey.putIfAbsent(key, title);
        List<HistoryTrack> list = tracksByKey.computeIfAbsent(key, k -> new ArrayList<>());
        Set<String> seen = seenByKey.computeIfAbsent(key, k -> new LinkedHashSet<>());
        for (HistoryTrack t : items) {
            if (seen.add(t.videoId())) list.add(t);
        }
    }

    private static void collectMatches(List<HistoryTrack> source, String queryLower, int max,
                                       Set<String> seen, List<HistoryTrack> out) {
        for (HistoryTrack t : source) {
            if (out.size() >= max) return;
            if ((t.title() + ' ' + t.artist()).toLowerCase(Locale.ROOT).contains(queryLower)
                    && seen.add(t.videoId() + '|' + t.section())) {
                out.add(t);
            }
        }
    }

    public static synchronized List<HistoryTrack> getLikedSongs(int limit, boolean forceRefresh) {
        Map<String, String> headers = accountHeaders;
        if (headers == null || limit <= 0 || !isAnyFeatureEnabled()) return List.of();

        long now = SystemClock.elapsedRealtime();
        if (!forceRefresh && !cachedLiked.isEmpty() && cachedLikedTarget >= limit
                && now - likedFetchedAtMs < CACHE_TTL_MS) {
            return cachedLiked.subList(0, Math.min(limit, cachedLiked.size()));
        }

        try {
            List<HistoryTrack> out = new ArrayList<>();
            Set<String> seen = new LinkedHashSet<>();

            String appVer = Utils.getAppVersionName();
            JSONObject nextBody = createBody(appVer, null).put("playlistId", LIKED_PLAYLIST_ID);
            for (int page = 0; page < MAX_LIKED_PAGES && out.size() < limit; page++) {
                JSONObject resp = post(headers, NEXT, nextBody, appVer);
                int before = out.size();
                collectPanelTracks(resp, "Liked", limit, seen, out);
                String token = nextContinuationToken(resp);
                if (out.size() >= limit || out.size() == before || token == null) break;
                nextBody = createBody(appVer, null).put("continuation", token);
            }

            if (out.size() < limit) {
                JSONObject body = createBody(CLASSIC_CLIENT_VERSION, null).put("browseId", LIKED_BROWSE_ID);
                for (int page = 0; page < MAX_LIKED_PAGES && out.size() < limit; page++) {
                    JSONObject resp = post(headers, BROWSE, body, CLASSIC_CLIENT_VERSION);
                    int before = out.size();
                    collectBrowseTracks(resp, "Liked", limit, seen, out);
                    String token = nextContinuationToken(resp);
                    if (out.size() >= limit || out.size() == before || token == null) break;
                    body = createBody(CLASSIC_CLIENT_VERSION, null).put("continuation", token);
                }
            }

            cachedLiked = List.copyOf(out);
            likedFetchedAtMs = now;
            cachedLikedTarget = limit;
            return cachedLiked.subList(0, Math.min(limit, cachedLiked.size()));
        } catch (Exception ex) {
            RequestErrors.log("AccountHistoryClient.getLikedSongs", ex);
            return cachedLiked.subList(0, Math.min(limit, cachedLiked.size()));
        }
    }

    public static String buildWeeklyHabitSummary(List<HistorySection> sections, int maxArtists, int maxRepeats) {
        Map<String, Integer> artistCounts = new LinkedHashMap<>();
        Map<String, Integer> trackCounts = new LinkedHashMap<>();
        Map<String, HistoryTrack> trackById = new LinkedHashMap<>();

        for (HistorySection sec : sections) {
            if (!sec.key().equals("today") && !sec.key().equals("yesterday")
                    && !sec.key().equals("this_week") && !sec.key().equals("recent")) continue;
            for (HistoryTrack t : sec.tracks()) {
                if (!t.artist().isEmpty()) artistCounts.merge(t.artist(), 1, Integer::sum);
                trackCounts.merge(t.videoId(), 1, Integer::sum);
                trackById.putIfAbsent(t.videoId(), t);
            }
        }

        List<Map.Entry<String, Integer>> topArtists = new ArrayList<>(artistCounts.entrySet());
        topArtists.sort((a, b) -> Integer.compare(b.getValue(), a.getValue()));
        List<Map.Entry<String, Integer>> repeats = new ArrayList<>(trackCounts.entrySet());
        repeats.sort((a, b) -> Integer.compare(b.getValue(), a.getValue()));

        StringBuilder sb = new StringBuilder();
        if (!topArtists.isEmpty()) {
            sb.append("Weekly top artists: ");
            for (int i = 0; i < Math.min(maxArtists, topArtists.size()); i++) {
                if (i > 0) sb.append(", ");
                var e = topArtists.get(i);
                sb.append(e.getKey()).append(" (").append(e.getValue()).append(')');
            }
            sb.append('\n');
        }
        if (!repeats.isEmpty()) {
            sb.append("Weekly frequently played: ");
            int added = 0;
            for (var e : repeats) {
                if (added >= maxRepeats) break;
                HistoryTrack t = trackById.get(e.getKey());
                if (t == null) continue;
                if (added > 0) sb.append("; ");
                sb.append(t.label()).append(" [").append(t.videoId()).append(']');
                added++;
            }
            sb.append('\n');
        }
        return sb.toString();
    }

    private static void collectPanelTracks(JSONObject resp, String sectionTitle, int max,
                                           Set<String> seen, List<HistoryTrack> out) {
        List<JSONObject> panels = new ArrayList<>();
        WebRequests.collectRenderers(resp, "playlistPanelVideoRenderer", panels);
        for (JSONObject row : panels) {
            if (out.size() >= max) break;
            String vid = row.optString("videoId");
            String title = getText(row.opt("title")).trim();
            String byline = getText(row.opt("shortBylineText")).trim();
            if (byline.isEmpty()) byline = getText(row.opt("longBylineText")).trim();
            if (!vid.isEmpty() && !title.isEmpty() && seen.add(vid)) {
                out.add(new HistoryTrack(vid, title, extractArtist(byline), sectionTitle));
            }
        }
    }

    private static void collectBrowseTracks(JSONObject resp, String sectionTitle, int max,
                                            Set<String> seen, List<HistoryTrack> out) {
        List<JSONObject> rows = new ArrayList<>();
        WebRequests.collectRenderers(resp, "musicResponsiveListItemRenderer", rows);
        for (JSONObject row : rows) {
            if (out.size() >= max) break;
            HistoryTrack t = parseListItemTrack(row, sectionTitle);
            if (t != null && seen.add(t.videoId())) out.add(t);
        }
    }

    private static List<HistoryTrack> parseShelfTracks(JSONObject shelf, String sectionTitle) {
        List<HistoryTrack> out = new ArrayList<>();
        JSONArray contents = shelf.optJSONArray("contents");
        if (contents == null) return out;
        for (int i = 0; i < contents.length(); i++) {
            JSONObject item = contents.optJSONObject(i);
            if (item == null) continue;
            JSONObject row = item.optJSONObject("musicResponsiveListItemRenderer");
            if (row != null) {
                HistoryTrack t = parseListItemTrack(row, sectionTitle);
                if (t != null) out.add(t);
                continue;
            }
            JSONObject twoRow = item.optJSONObject("musicTwoRowItemRenderer");
            if (twoRow != null) {
                String vid = extractVideoId(twoRow);
                String title = getText(twoRow.opt("title")).trim();
                if (!vid.isEmpty() && !title.isEmpty()) {
                    out.add(new HistoryTrack(vid, title, extractArtist(getText(twoRow.opt("subtitle")).trim()), sectionTitle));
                }
            }
        }
        return out;
    }

    @Nullable
    private static HistoryTrack parseListItemTrack(JSONObject row, String sectionTitle) {
        String videoId = extractVideoId(row);
        if (videoId.isEmpty()) return null;
        JSONArray cols = row.optJSONArray("flexColumns");
        String title = (cols != null && cols.length() > 0)
                ? columnText(cols.optJSONObject(0)).trim() : getText(row.opt("title")).trim();
        if (title.isEmpty()) return null;
        String subtitle = (cols != null && cols.length() > 1)
                ? columnText(cols.optJSONObject(1)).trim() : getText(row.opt("subtitle")).trim();
        return new HistoryTrack(videoId, title, extractArtist(subtitle), sectionTitle);
    }

    private static String extractVideoId(JSONObject row) {
        JSONObject itemData = row.optJSONObject("playlistItemData");
        if (itemData != null) {
            String vid = itemData.optString("videoId");
            if (!vid.isEmpty()) return vid;
        }
        String found = findWatchVideoId(row);
        return found != null ? found : "";
    }

    @Nullable
    private static String findWatchVideoId(@Nullable Object node) {
        if (node instanceof JSONObject obj) {
            JSONObject watch = obj.optJSONObject("watchEndpoint");
            if (watch != null) {
                String vid = watch.optString("videoId");
                if (!vid.isEmpty()) return vid;
            }
            for (Iterator<String> it = obj.keys(); it.hasNext(); ) {
                String res = findWatchVideoId(obj.opt(it.next()));
                if (res != null) return res;
            }
        } else if (node instanceof JSONArray arr) {
            for (int i = 0; i < arr.length(); i++) {
                String res = findWatchVideoId(arr.opt(i));
                if (res != null) return res;
            }
        }
        return null;
    }

    @Nullable
    private static String nextContinuationToken(JSONObject resp) {
        List<JSONObject> cont = new ArrayList<>();
        WebRequests.collectRenderers(resp, "nextContinuationData", cont);
        if (cont.isEmpty()) return null;
        String token = cont.get(0).optString("continuation");
        return token.isEmpty() ? null : token;
    }

    private static String columnText(@Nullable JSONObject column) {
        JSONObject renderer = JsonUtils.findObject(column, "musicResponsiveListItemFlexColumnRenderer");
        return renderer == null ? "" : getText(renderer.opt("text"));
    }

    private static String getText(@Nullable Object node) {
        if (node instanceof String s) return s;
        return node instanceof JSONObject obj ? InnertubeText.of(obj) : "";
    }

    private static String extractArtist(String subtitle) {
        if (subtitle.isEmpty()) return "";
        String[] parts = subtitle.split(" • ");
        if (parts.length == 0) return "";
        String first = parts[0].trim();
        if ((first.equals("Song") || first.equals("Video")) && parts.length > 1) return parts[1].trim();
        return first;
    }

    private static String normalizeSectionKey(String title) {
        String lower = title.toLowerCase(Locale.ROOT).trim();
        if (lower.equals("today") || lower.equals("yesterday")
                || lower.equals("this week") || lower.equals("last week")) {
            return lower.replace(' ', '_');
        }
        String slug = lower.replaceAll("[^a-z0-9]+", "_").replaceAll("^_|_$", "");
        return slug.isEmpty() ? "older" : slug;
    }

    private static String stripVl(String id) {
        return id.startsWith("VL") ? id.substring(2) : id;
    }

    private static JSONObject createBody(String clientVersion, @Nullable String hlOverride) throws JSONException {
        return new JSONObject().put("context", new JSONObject().put("client", new JSONObject()
                .put("clientName", CLIENT_NAME)
                .put("clientVersion", clientVersion)
                .put("hl", hlOverride != null ? hlOverride : Requester.getAppLocale().getLanguage())));
    }

    private static JSONObject post(Map<String, String> headers, Route.CompiledRoute route,
                                   JSONObject body, String clientVersion)
            throws IOException, JSONException {
        HttpURLConnection conn = Requester.getConnectionFromCompiledRoute(YT_API_URL, route);
        try {
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            conn.setRequestProperty("User-Agent", "com.google.android.apps.youtube.music/"
                    + clientVersion + " (Linux; U; Android " + Build.VERSION.RELEASE + ") gzip");
            conn.setRequestProperty("X-YouTube-Client-Name", String.valueOf(CLIENT_ID));
            conn.setRequestProperty("X-YouTube-Client-Version", clientVersion);
            Requester.setHeaders(conn, headers);
            conn.setInstanceFollowRedirects(false);
            conn.setUseCaches(false);
            conn.setDoOutput(true);
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            Requester.writeBody(conn, body.toString().getBytes(StandardCharsets.UTF_8));

            int status = conn.getResponseCode();
            if (status == HttpURLConnection.HTTP_UNAUTHORIZED) {
                accountHeaders = null;
                throw new IOException("HTTP 401");
            }
            if (status != Requester.HTTP_STATUS_CODE_SUCCESS) throw new IOException("HTTP " + status);
            return Requester.parseJSONObject(conn);
        } finally {
            conn.disconnect();
        }
    }
}
