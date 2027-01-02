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
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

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

    private record SessionState(@Nullable Map<String, String> headers, long generation) {
    }

    private record HistorySnapshot(
            long generation,
            List<HistorySection> sections,
            long fetchedAtMs,
            @Nullable String continuation,
            String lastKey,
            String lastTitle,
            String clientVersion,
            Map<String, Integer> recentTrackCounts,
            Map<String, Integer> recentArtistCounts
    ) {
        static final HistorySnapshot EMPTY = new HistorySnapshot(
                0L, List.of(), 0L, null, "recent", "Recent", CLASSIC_CLIENT_VERSION, Map.of(), Map.of());
    }

    private record LikedSnapshot(
            long generation,
            List<HistoryTrack> tracks,
            int targetLimit,
            long fetchedAtMs,
            boolean exhausted
    ) {
        static final LikedSnapshot EMPTY = new LikedSnapshot(0L, List.of(), 0, 0L, false);
    }

    private record PlaylistsSnapshot(
            long generation,
            List<UserPlaylist> playlists,
            int targetLimit,
            long fetchedAtMs,
            boolean exhausted
    ) {
        static final PlaylistsSnapshot EMPTY = new PlaylistsSnapshot(0L, List.of(), 0, 0L, false);
    }

    private static final class HistoryAccumulator {
        final Map<String, String> titlesByKey = new LinkedHashMap<>();
        final Map<String, List<HistoryTrack>> tracksByKey = new LinkedHashMap<>();
        final Map<String, Set<String>> seenByKey = new LinkedHashMap<>();
        final Map<String, Integer> recentTrackCounts = new LinkedHashMap<>();
        final Map<String, Integer> recentArtistCounts = new LinkedHashMap<>();
        String lastKey = "recent";
        String lastTitle = "Recent";

        HistoryAccumulator() {
        }

        HistoryAccumulator(HistorySnapshot base) {
            for (HistorySection sec : base.sections()) {
                titlesByKey.put(sec.key(), sec.title());
                tracksByKey.put(sec.key(), new ArrayList<>(sec.tracks()));
                Set<String> seen = new HashSet<>(Math.max(16, sec.tracks().size() * 2));
                for (HistoryTrack t : sec.tracks()) {
                    seen.add(t.videoId());
                }
                seenByKey.put(sec.key(), seen);
            }
            recentTrackCounts.putAll(base.recentTrackCounts());
            recentArtistCounts.putAll(base.recentArtistCounts());
            lastKey = base.lastKey();
            lastTitle = base.lastTitle();
        }

        void addTrack(String key, String title, HistoryTrack track, @Nullable List<HistoryTrack> pageOut) {
            if (track.videoId().isEmpty() || track.title().isEmpty()) return;

            if (isRecentHabitWindow(key)) {
                recentTrackCounts.merge(track.videoId(), 1, Integer::sum);
                if (!track.artist().isEmpty()) {
                    recentArtistCounts.merge(track.artist(), 1, Integer::sum);
                }
            }

            titlesByKey.putIfAbsent(key, title);
            List<HistoryTrack> list = tracksByKey.computeIfAbsent(key, k -> new ArrayList<>());
            Set<String> seen = seenByKey.computeIfAbsent(key, k -> new LinkedHashSet<>());
            if (seen.add(track.videoId())) {
                list.add(track);
            }
            if (pageOut != null) {
                pageOut.add(track);
            }
        }

        List<HistorySection> buildSections() {
            List<HistorySection> sections = new ArrayList<>(tracksByKey.size());
            for (var e : tracksByKey.entrySet()) {
                List<HistoryTrack> tracks = e.getValue();
                if (!tracks.isEmpty()) {
                    sections.add(new HistorySection(
                            e.getKey(),
                            titlesByKey.getOrDefault(e.getKey(), "Recent"),
                            List.copyOf(tracks)));
                }
            }
            return List.copyOf(sections);
        }

        HistorySnapshot toSnapshot(long generation, long fetchedAtMs, @Nullable String token, String clientVersion) {
            return new HistorySnapshot(
                    generation,
                    buildSections(),
                    fetchedAtMs,
                    token,
                    lastKey,
                    lastTitle,
                    clientVersion,
                    Map.copyOf(recentTrackCounts),
                    Map.copyOf(recentArtistCounts));
        }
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
    private static final Set<String> SYSTEM_PLAYLIST_IDS = Set.of("LM", "SE");

    private static final String AUTH_HEADER = "Authorization";
    private static final String PAGE_ID_HEADER = "X-Goog-PageId";
    private static final String AUTH_USER_HEADER = "X-Goog-AuthUser";
    private static final String[] ACCOUNT_HEADERS = {
            AUTH_HEADER, "X-Goog-Visitor-Id", PAGE_ID_HEADER, AUTH_USER_HEADER
    };
    // Intentionally excludes "player": patches/spoofing may issue unauthenticated /player requests.
    private static final String[] ACCOUNT_ENDPOINTS = {"browse", "next"};

    private static final long CACHE_TTL_MS = TimeUnit.MINUTES.toMillis(10);
    private static final long EMPTY_CACHE_TTL_MS = TimeUnit.MINUTES.toMillis(1);
    private static final long DEEP_SEARCH_TIMEOUT_NANOS = TimeUnit.SECONDS.toNanos(7);
    private static final int MAX_LIBRARY_PAGES = 5;
    private static final int MAX_HISTORY_PAGES = 6;
    private static final int MAX_DEEP_SEARCH_PAGES = 20;
    private static final int MAX_LIKED_PAGES = 5;
    private static final int MAX_PLAYLIST_PAGES = 4;
    private static final int EDIT_PLAYLIST_BATCH_SIZE = 100;
    private static final int CONNECT_TIMEOUT_MS = 15_000;
    private static final int READ_TIMEOUT_MS = 20_000;

    private static final Set<String> MONTH_NAMES = Set.of(
            "january", "february", "march", "april", "may", "june",
            "july", "august", "september", "october", "november", "december"
    );
    private static final Set<String> GENERIC_HISTORY_HEADERS = Set.of(
            "history", "listening history", "watch history", "recent activity", "my history"
    );
    private static final Set<String> NON_ARTIST_PREFIXES = Set.of(
            "song", "video", "episode", "podcast", "single", "track", "live"
    );
    private static final Set<String> SKIP_HISTORY_KEYS = Set.of(
            "continuation", "continuations", "trackingParams", "responseContext",
            "topbar", "microformat", "frameworkUpdates", "menu", "navigationEndpoint",
            "serviceTrackingParams"
    );
    private static final Set<String> SKIP_DIAG_KEYS = Set.of(
            "responseContext", "trackingParams", "serviceTrackingParams", "menu", "icon", "thumbnail"
    );
    private static final Pattern MONTH_YEAR_KEY = Pattern.compile(
            "^(january|february|march|april|may|june|july|august|september|october|november|december)_20\\d\\d$");
    private static final Pattern DURATION_PATTERN = Pattern.compile("^\\d{1,2}:\\d{2}(:\\d{2})?$");
    private static final Pattern YEAR_PATTERN = Pattern.compile("^(19|20)\\d{2}$");
    private static final Pattern METRIC_PATTERN = Pattern.compile(
            "\\b(views?|plays?|subscribers?|listeners?|likes?|ago)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern SUBTITLE_SPLIT = Pattern.compile("\\s*[•·]\\s*");

    private static final String[] HISTORY_CONTINUATION_CONTAINERS = {
            "sectionListContinuation", "sectionListRenderer", "musicShelfContinuation"
    };
    private static final String[] PLAYLIST_CONTINUATION_CONTAINERS = {
            "musicPlaylistShelfContinuation", "musicPlaylistShelfRenderer", "musicShelfContinuation"
    };
    private static final String[] PANEL_CONTINUATION_CONTAINERS = {
            "playlistPanelContinuation", "playlistPanelRenderer"
    };

    // Strict lock ordering: *_FETCH_LOCK -> LIKED_STATE_LOCK -> SESSION_LOCK. SESSION_LOCK never takes another lock.
    private static final Object SESSION_LOCK = new Object();
    private static final Object HISTORY_FETCH_LOCK = new Object();
    private static final Object LIKED_FETCH_LOCK = new Object();
    private static final Object LIKED_STATE_LOCK = new Object();
    private static final Object PLAYLISTS_FETCH_LOCK = new Object();

    @Nullable private static volatile Map<String, String> accountHeaders;
    private static long sessionGeneration = 1L;
    @Nullable private static Runnable onSessionReadyListener;
    private static boolean wasSmartLikedEnabled;

    private static volatile HistorySnapshot historySnapshot = HistorySnapshot.EMPTY;
    private static volatile String lastHistoryDebug = "";

    private static volatile LikedSnapshot likedSnapshot = LikedSnapshot.EMPTY;
    private static long likedInvalidationSeq;
    private static boolean likedFetchInProgress;
    private static long pendingUnlikesGen;
    private static final Set<String> pendingUnlikes = new HashSet<>();

    private static volatile PlaylistsSnapshot playlistsSnapshot = PlaylistsSnapshot.EMPTY;
    private static long playlistsInvalidationSeq;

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
        boolean invoke = false;
        synchronized (SESSION_LOCK) {
            onSessionReadyListener = listener;
            if (listener != null && accountHeaders != null && isSmartDownloadsLikedEnabled()) {
                wasSmartLikedEnabled = true;
                invoke = true;
            }
        }
        if (invoke) {
            Utils.runOnBackgroundThread(listener);
        }
    }

    public static void setRequestHeaders(String url, Map<String, String> headers) {
        try {
            if (!isAnyFeatureEnabled()) {
                synchronized (SESSION_LOCK) {
                    wasSmartLikedEnabled = false;
                    resetSessionCachesLocked(true);
                }
                return;
            }
            if (!url.startsWith(YT_API_URL)) return;

            String auth = getHeaderIgnoreCase(headers, AUTH_HEADER);
            if (Utils.isNotEmpty(auth)) {
                Map<String, String> next = new HashMap<>();
                for (String name : ACCOUNT_HEADERS) {
                    String val = getHeaderIgnoreCase(headers, name);
                    if (Utils.isNotEmpty(val)) {
                        next.put(name, val);
                    }
                }
                Map<String, String> immutableNext = Map.copyOf(next);

                Runnable listener;
                boolean invokeListener;
                synchronized (SESSION_LOCK) {
                    Map<String, String> prev = accountHeaders;
                    boolean accountChanged = prev != null && isDifferentAccount(prev, immutableNext);
                    if (accountChanged) {
                        resetSessionCachesLocked(false);
                    }
                    accountHeaders = immutableNext;
                    boolean likedNowEnabled = isSmartDownloadsLikedEnabled();
                    boolean likedJustEnabled = likedNowEnabled && !wasSmartLikedEnabled;
                    wasSmartLikedEnabled = likedNowEnabled;
                    listener = onSessionReadyListener;
                    invokeListener = listener != null && (prev == null || accountChanged || likedJustEnabled);
                }
                if (invokeListener) {
                    Utils.runOnBackgroundThread(listener);
                }
            } else if (isAccountEndpoint(url)) {
                synchronized (SESSION_LOCK) {
                    wasSmartLikedEnabled = false;
                    resetSessionCachesLocked(true);
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "AccountHistoryClient.setRequestHeaders failure", ex);
        }
    }

    public static void clearSession() {
        synchronized (SESSION_LOCK) {
            wasSmartLikedEnabled = false;
            resetSessionCachesLocked(true);
        }
    }

    private static void resetSessionCachesLocked(boolean clearHeaders) {
        sessionGeneration++;
        if (clearHeaders) {
            accountHeaders = null;
        }
        historySnapshot = HistorySnapshot.EMPTY;
        likedSnapshot = LikedSnapshot.EMPTY;
        playlistsSnapshot = PlaylistsSnapshot.EMPTY;
    }

    private static void clearSessionIfGeneration(long expectedGen) {
        synchronized (SESSION_LOCK) {
            if (sessionGeneration == expectedGen) {
                wasSmartLikedEnabled = false;
                resetSessionCachesLocked(true);
            }
        }
    }

    private static SessionState currentSession() {
        synchronized (SESSION_LOCK) {
            return new SessionState(accountHeaders, sessionGeneration);
        }
    }

    private static boolean isSessionActive(long expectedGen) {
        synchronized (SESSION_LOCK) {
            return accountHeaders != null && sessionGeneration == expectedGen;
        }
    }

    private static long currentSessionGeneration() {
        synchronized (SESSION_LOCK) {
            return sessionGeneration;
        }
    }

    private static boolean isDifferentAccount(Map<String, String> prev, Map<String, String> next) {
        if (!prev.getOrDefault(PAGE_ID_HEADER, "").equals(next.getOrDefault(PAGE_ID_HEADER, ""))) {
            return true;
        }
        String prevAuthUser = prev.getOrDefault(AUTH_USER_HEADER, "");
        String nextAuthUser = next.getOrDefault(AUTH_USER_HEADER, "");
        return !prevAuthUser.isEmpty() && !nextAuthUser.isEmpty() && !prevAuthUser.equals(nextAuthUser);
    }

    @Nullable
    private static String getHeaderIgnoreCase(Map<String, String> headers, String target) {
        String exact = headers.get(target);
        if (exact != null) return exact;
        for (var e : headers.entrySet()) {
            if (target.equalsIgnoreCase(e.getKey())) return e.getValue();
        }
        return null;
    }

    public static void invalidateLikedCache() {
        synchronized (LIKED_STATE_LOCK) {
            likedInvalidationSeq++;
            LikedSnapshot snap = likedSnapshot;
            if (snap.fetchedAtMs() != 0L) {
                likedSnapshot = new LikedSnapshot(
                        snap.generation(), snap.tracks(), snap.targetLimit(), 0L, snap.exhausted());
            }
        }
    }

    private static void invalidatePlaylistsCache() {
        synchronized (SESSION_LOCK) {
            playlistsInvalidationSeq++;
            PlaylistsSnapshot snap = playlistsSnapshot;
            if (snap.fetchedAtMs() != 0L) {
                playlistsSnapshot = new PlaylistsSnapshot(
                        snap.generation(), snap.playlists(), snap.targetLimit(), 0L, snap.exhausted());
            }
        }
    }

    public static void removeLikedTrack(String videoId) {
        if (videoId == null || videoId.isEmpty()) return;
        long currentGen = currentSessionGeneration();
        synchronized (LIKED_STATE_LOCK) {
            if (pendingUnlikesGen != currentGen) {
                pendingUnlikes.clear();
                pendingUnlikesGen = currentGen;
            }
            LikedSnapshot snap = likedSnapshot;
            if (snap.generation() == currentGen && !snap.tracks().isEmpty()) {
                List<HistoryTrack> updated = new ArrayList<>(snap.tracks().size());
                boolean changed = false;
                for (HistoryTrack t : snap.tracks()) {
                    if (t.videoId().equals(videoId)) {
                        changed = true;
                    } else {
                        updated.add(t);
                    }
                }
                if (changed) {
                    likedSnapshot = new LikedSnapshot(
                            snap.generation(), List.copyOf(updated),
                            snap.targetLimit(), snap.fetchedAtMs(), snap.exhausted());
                }
            }
            if (likedFetchInProgress) {
                pendingUnlikes.add(videoId);
            }
        }
    }

    public static boolean isAuthenticated() {
        return accountHeaders != null;
    }

    public static List<String> getCachedHistorySectionKeys() {
        List<HistorySection> sections = historySnapshot.sections();
        List<String> keys = new ArrayList<>(sections.size());
        for (HistorySection sec : sections) {
            keys.add(sec.key());
        }
        return keys;
    }

    public static String getCachedHistorySectionSummary() {
        List<HistorySection> sections = historySnapshot.sections();
        if (sections.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (HistorySection sec : sections) {
            if (sb.length() > 0) sb.append(", ");
            sb.append('"').append(sec.key()).append("\"(").append(sec.tracks().size()).append(')');
        }
        return sb.toString();
    }

    public static boolean isMonthSectionKey(String key) {
        return MONTH_YEAR_KEY.matcher(key).matches() || MONTH_NAMES.contains(key);
    }

    public static boolean sectionKeyMatches(String sectionKey, String targetKey) {
        if (sectionKey.equals(targetKey)) return true;
        if ("month".equals(targetKey)) return isMonthSectionKey(sectionKey);
        if (MONTH_NAMES.contains(targetKey) && sectionKey.startsWith(targetKey + "_")) {
            return MONTH_YEAR_KEY.matcher(sectionKey).matches();
        }
        return false;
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
        SessionState session = currentSession();
        if (session.headers() == null) throw new IOException("Session not authenticated");

        String ver = resolveAppVersion();
        JSONObject body = createBody(ver, null)
                .put("title", title)
                .put("privacyStatus", privacyStatus.toUpperCase(Locale.ROOT))
                .put("description", description);

        List<String> cleanIds = cleanVideoIds(videoIds);
        if (!cleanIds.isEmpty()) {
            body.put("videoIds", new JSONArray(cleanIds));
        }

        String id = post(session, CREATE_PLAYLIST, body, ver).optString("playlistId");
        if (id.isEmpty()) throw new IOException("Playlist was not created");
        invalidatePlaylistsCache();
        return id;
    }

    public static void addVideosToPlaylist(String playlistId, List<String> videoIds)
            throws IOException, JSONException {
        SessionState session = currentSession();
        if (session.headers() == null) throw new IOException("Session not authenticated");

        String rawId = stripVl(playlistId == null ? "" : playlistId.trim());
        if (rawId.isEmpty()) throw new IOException("Invalid playlist ID");
        if (SYSTEM_PLAYLIST_IDS.contains(rawId)) {
            throw new IOException("Cannot edit system playlist: " + rawId);
        }

        List<String> cleanIds = cleanVideoIds(videoIds);
        if (cleanIds.isEmpty()) return;

        String ver = resolveAppVersion();
        for (int i = 0; i < cleanIds.size(); i += EDIT_PLAYLIST_BATCH_SIZE) {
            JSONArray actions = new JSONArray();
            int end = Math.min(cleanIds.size(), i + EDIT_PLAYLIST_BATCH_SIZE);
            for (int j = i; j < end; j++) {
                actions.put(new JSONObject()
                        .put("action", "ACTION_ADD_VIDEO")
                        .put("addedVideoId", cleanIds.get(j)));
            }
            String status = post(session, EDIT_PLAYLIST,
                    createBody(ver, null).put("playlistId", rawId).put("actions", actions), ver)
                    .optString("status");
            if (!"STATUS_SUCCEEDED".equals(status)) {
                throw new IOException("Failed to add tracks: " + status);
            }
        }
        invalidatePlaylistsCache();
    }

    private static List<String> cleanVideoIds(List<String> videoIds) {
        if (videoIds == null || videoIds.isEmpty()) return List.of();
        Set<String> unique = new LinkedHashSet<>(videoIds.size());
        for (String vid : videoIds) {
            if (vid != null) {
                String trimmed = vid.trim();
                if (!trimmed.isEmpty()) unique.add(trimmed);
            }
        }
        return unique.isEmpty() ? List.of() : new ArrayList<>(unique);
    }

    public static List<UserPlaylist> getUserPlaylists(int limit, boolean forceRefresh) {
        if (limit <= 0 || !isAnyFeatureEnabled()) return List.of();
        synchronized (PLAYLISTS_FETCH_LOCK) {
            SessionState session = currentSession();
            if (session.headers() == null) return List.of();

            long now = SystemClock.elapsedRealtime();
            PlaylistsSnapshot snap = playlistsSnapshot;
            if (!forceRefresh && snap.generation() == session.generation() && snap.fetchedAtMs() > 0L) {
                long ttl = snap.playlists().isEmpty() ? EMPTY_CACHE_TTL_MS : CACHE_TTL_MS;
                boolean coversLimit = snap.targetLimit() >= limit || snap.exhausted();
                if (coversLimit && now - snap.fetchedAtMs() < ttl) {
                    return slice(snap.playlists(), limit);
                }
            }

            long startInvSeq;
            synchronized (SESSION_LOCK) {
                startInvSeq = playlistsInvalidationSeq;
            }

            try {
                String ver = resolveAppVersion();
                Map<String, UserPlaylist> found = new LinkedHashMap<>();
                Set<String> seenTokens = new HashSet<>();
                JSONObject body = createBody(ver, "en").put("browseId", LIBRARY_PLAYLISTS_BROWSE_ID);
                boolean exhausted = false;

                for (int page = 0; page < MAX_LIBRARY_PAGES && found.size() < limit; page++) {
                    JSONObject resp = post(session, BROWSE, body, ver);
                    collectPlaylists(resp, found, limit);
                    if (found.size() >= limit) break;
                    String token = extractContinuationToken(resp, true, HISTORY_CONTINUATION_CONTAINERS);
                    if (token == null || !seenTokens.add(token)) {
                        exhausted = true;
                        break;
                    }
                    body = createBody(ver, "en").put("continuation", token);
                }

                List<UserPlaylist> list = List.copyOf(found.values());
                synchronized (SESSION_LOCK) {
                    if (sessionGeneration == session.generation()) {
                        long commitTime = (playlistsInvalidationSeq == startInvSeq) ? now : 0L;
                        playlistsSnapshot = new PlaylistsSnapshot(
                                session.generation(), list, limit, commitTime, exhausted);
                    } else {
                        return List.of();
                    }
                }
                return slice(list, limit);
            } catch (Exception ex) {
                RequestErrors.log("AccountHistoryClient.getUserPlaylists", ex);
                PlaylistsSnapshot fallback = playlistsSnapshot;
                return fallback.generation() == session.generation() ? slice(fallback.playlists(), limit) : List.of();
            }
        }
    }

    private static void collectPlaylists(JSONObject resp, Map<String, UserPlaylist> found, int limit) {
        List<JSONObject> twoRows = new ArrayList<>();
        WebRequests.collectRenderers(resp, "musicTwoRowItemRenderer", twoRows);
        for (JSONObject row : twoRows) {
            if (found.size() >= limit) return;
            addPlaylistItem(row, getText(row.opt("title")).trim(), getText(row.opt("subtitle")).trim(), found, true);
        }
        List<JSONObject> listRows = new ArrayList<>();
        WebRequests.collectRenderers(resp, "musicResponsiveListItemRenderer", listRows);
        for (JSONObject row : listRows) {
            if (found.size() >= limit) return;
            JSONArray cols = row.optJSONArray("flexColumns");
            if (cols == null || cols.length() == 0) continue;
            addPlaylistItem(row, columnText(cols.optJSONObject(0)).trim(),
                    cols.length() > 1 ? columnText(cols.optJSONObject(1)).trim() : "", found, true);
        }
        if (found.isEmpty()) {
            collectAnyPlaylists(resp, found, limit);
        }
    }

    private static void collectAnyPlaylists(@Nullable Object node, Map<String, UserPlaylist> out, int limit) {
        if (out.size() >= limit) return;
        if (node instanceof JSONObject obj) {
            boolean isContainer = obj.has("contents") || obj.has("items") || obj.has("tabs");
            if (!isContainer && obj.has("title")) {
                addPlaylistItem(obj, getText(obj.opt("title")).trim(), getText(obj.opt("subtitle")).trim(), out, false);
            }
            for (Iterator<String> it = obj.keys(); it.hasNext() && out.size() < limit; ) {
                String key = it.next();
                if (!"menu".equals(key) && !"header".equals(key)) {
                    collectAnyPlaylists(obj.opt(key), out, limit);
                }
            }
        } else if (node instanceof JSONArray arr) {
            for (int i = 0; i < arr.length() && out.size() < limit; i++) {
                collectAnyPlaylists(arr.opt(i), out, limit);
            }
        }
    }

    private static void addPlaylistItem(JSONObject row, String title, String subtitle,
                                        Map<String, UserPlaylist> out, boolean deepBrowseSearch) {
        if (title.isEmpty() || BACKUP_PLAYLIST_TITLE.equals(title)) return;
        String pid = stripVl(row.optString("playlistId").trim());
        if (pid.isEmpty()) {
            String bid = deepBrowseSearch ? findPlaylistBrowseId(row) : findDirectPlaylistBrowseId(row);
            if (bid != null) pid = stripVl(bid);
        }
        if (pid.isEmpty() || SYSTEM_PLAYLIST_IDS.contains(pid)) return;
        out.putIfAbsent(pid, new UserPlaylist(pid, title, subtitle));
    }

    @Nullable
    private static String findDirectPlaylistBrowseId(JSONObject row) {
        JSONObject nav = row.optJSONObject("navigationEndpoint");
        if (nav == null) return null;
        JSONObject browse = nav.optJSONObject("browseEndpoint");
        if (browse == null) return null;
        String bid = browse.optString("browseId");
        return bid.startsWith("VL") ? bid : null;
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

    public static List<HistoryTrack> getPlaylistTracks(String playlistId, int maxTracks) {
        if (playlistId == null || playlistId.isEmpty() || maxTracks <= 0 || !isAnyFeatureEnabled()) return List.of();
        SessionState session = currentSession();
        if (session.headers() == null) return List.of();

        try {
            String rawId = stripVl(playlistId.trim());
            if (rawId.isEmpty()) return List.of();

            List<HistoryTrack> out = new ArrayList<>();
            Set<String> seen = new LinkedHashSet<>();

            // Prefer BROWSE first: returns clean musicPlaylistShelfRenderer (avoids Suggestions/Automix).
            fetchPlaylistBrowse(session, "VL" + rawId, "Playlist", maxTracks, seen, out, CLASSIC_CLIENT_VERSION);
            String appVer = resolveAppVersion();
            if (out.isEmpty() && !CLASSIC_CLIENT_VERSION.equals(appVer) && isSessionActive(session.generation())) {
                fetchPlaylistBrowse(session, "VL" + rawId, "Playlist", maxTracks, seen, out, appVer);
            }
            if (out.isEmpty() && isSessionActive(session.generation())) {
                fetchPlaylistNext(session, rawId, "Playlist", maxTracks, seen, out, appVer);
            }
            return out;
        } catch (Exception ex) {
            RequestErrors.log("AccountHistoryClient.getPlaylistTracks", ex);
            return List.of();
        }
    }

    public static List<HistorySection> getHistorySections(boolean forceRefresh) {
        if (!isAnyFeatureEnabled()) {
            lastHistoryDebug = "skip:disabled";
            return List.of();
        }
        synchronized (HISTORY_FETCH_LOCK) {
            SessionState session = currentSession();
            if (session.headers() == null) {
                lastHistoryDebug = "skip:unauth";
                return List.of();
            }

            long now = SystemClock.elapsedRealtime();
            HistorySnapshot current = historySnapshot;
            if (!forceRefresh && current.generation() == session.generation() && current.fetchedAtMs() > 0L) {
                long ttl = current.sections().isEmpty() ? EMPTY_CACHE_TTL_MS : CACHE_TTL_MS;
                if (now - current.fetchedAtMs() < ttl) {
                    return current.sections();
                }
            }

            HistorySnapshot fetched = fetchHistorySafely(session, CLASSIC_CLIENT_VERSION, now);
            String firstDebug = lastHistoryDebug;
            String appVer = resolveAppVersion();
            if ((fetched == null || fetched.sections().isEmpty())
                    && !CLASSIC_CLIENT_VERSION.equals(appVer)
                    && isSessionActive(session.generation())) {
                HistorySnapshot fallback = fetchHistorySafely(session, appVer, now);
                String fallbackDebug = lastHistoryDebug;
                if (fallback != null && !fallback.sections().isEmpty()) {
                    fetched = fallback;
                } else {
                    lastHistoryDebug = firstDebug + " | " + fallbackDebug;
                    if (fetched == null) fetched = fallback;
                }
            }

            if (fetched == null) {
                HistorySnapshot existing = historySnapshot;
                return existing.generation() == session.generation() ? existing.sections() : List.of();
            }

            synchronized (SESSION_LOCK) {
                if (sessionGeneration != session.generation()) {
                    return List.of();
                }
                if (!fetched.sections().isEmpty()
                        || historySnapshot.generation() != session.generation()
                        || historySnapshot.sections().isEmpty()) {
                    historySnapshot = fetched;
                }
                return historySnapshot.sections();
            }
        }
    }

    /**
     * Ensures the requested history section key (e.g. "today", "yesterday", "this_week", "last_week",
     * "december_2026", "december", or "month") is loaded into the cached snapshot up to maxTracksNeeded
     * or until the section finishes, bounded by time and page limits.
     */
    public static List<HistorySection> ensureHistorySectionLoaded(String targetKey, int maxTracksNeeded) {
        if (!isAnyFeatureEnabled()) return List.of();
        String normalizedTarget = normalizeSectionKey(targetKey == null ? "" : targetKey);
        if (normalizedTarget.isEmpty() || maxTracksNeeded <= 0) {
            return getHistorySections(false);
        }

        // Ensure initial pages are loaded/fresh first.
        List<HistorySection> initial = getHistorySections(false);
        if (initial.isEmpty()) return initial;

        synchronized (HISTORY_FETCH_LOCK) {
            SessionState session = currentSession();
            if (session.headers() == null) return List.of();

            HistorySnapshot snap = historySnapshot;
            if (snap.generation() != session.generation()) return List.of();
            if (!needsMorePagesForSection(snap.sections(), snap.continuation(), normalizedTarget, maxTracksNeeded)) {
                return snap.sections();
            }

            HistoryAccumulator acc = new HistoryAccumulator(snap);
            String token = snap.continuation();
            String ver = snap.clientVersion();
            long deadline = System.nanoTime() + DEEP_SEARCH_TIMEOUT_NANOS;
            Set<String> seenTokens = new HashSet<>();
            if (token != null) seenTokens.add(token);
            boolean updated = false;

            try {
                for (int page = 0; page < MAX_DEEP_SEARCH_PAGES && token != null; page++) {
                    if (System.nanoTime() >= deadline) break;
                    JSONObject resp = post(session, BROWSE, createBody(ver, "en").put("continuation", token), ver);
                    walkHistoryPage(resp, acc, null);
                    updated = true;

                    String nextToken = extractContinuationToken(resp, true, HISTORY_CONTINUATION_CONTAINERS);
                    token = (nextToken != null && seenTokens.add(nextToken)) ? nextToken : null;

                    if (!needsMorePagesForSection(acc.buildSections(), token, normalizedTarget, maxTracksNeeded)) {
                        break;
                    }
                }
            } catch (Exception ex) {
                RequestErrors.log("AccountHistoryClient.ensureHistorySectionLoaded", ex);
            }

            if (!updated) {
                return isSessionActive(session.generation()) ? snap.sections() : List.of();
            }
            // Keep original fetchedAtMs so "today" still refreshes on schedule.
            HistorySnapshot expanded = acc.toSnapshot(session.generation(), snap.fetchedAtMs(), token, ver);
            synchronized (SESSION_LOCK) {
                if (sessionGeneration == session.generation()) {
                    historySnapshot = expanded;
                    return expanded.sections();
                }
                return List.of();
            }
        }
    }

    private static boolean needsMorePagesForSection(List<HistorySection> sections,
                                                    @Nullable String token,
                                                    String targetKey,
                                                    int maxTracksNeeded) {
        if (token == null) return false;
        int matchedIdx = -1;
        for (int i = 0; i < sections.size(); i++) {
            if (sectionKeyMatches(sections.get(i).key(), targetKey)) {
                matchedIdx = i;
                break;
            }
        }
        if (matchedIdx == -1) return true;
        if (matchedIdx < sections.size() - 1) return false;
        return sections.get(matchedIdx).tracks().size() < maxTracksNeeded;
    }

    public static List<HistoryTrack> searchHistoryDeep(String queryLower, int maxMatches) {
        String query = queryLower == null ? "" : queryLower.trim().toLowerCase(Locale.ROOT);
        if (query.isEmpty() || maxMatches <= 0 || !isAnyFeatureEnabled()) return List.of();

        List<HistorySection> sections = getHistorySections(false);
        List<HistoryTrack> matches = new ArrayList<>();
        Set<String> seenMatches = new LinkedHashSet<>();
        for (HistorySection sec : sections) {
            collectMatches(sec.tracks(), query, maxMatches, seenMatches, matches);
        }
        if (matches.size() >= maxMatches) return matches;

        synchronized (HISTORY_FETCH_LOCK) {
            SessionState session = currentSession();
            if (session.headers() == null) return List.of();

            HistorySnapshot snap = historySnapshot;
            if (snap.generation() != session.generation() || snap.continuation() == null) {
                return matches;
            }

            // Re-scan if another thread expanded historySnapshot before we acquired HISTORY_FETCH_LOCK.
            if (snap.sections() != sections) {
                matches.clear();
                seenMatches.clear();
                for (HistorySection sec : snap.sections()) {
                    collectMatches(sec.tracks(), query, maxMatches, seenMatches, matches);
                }
                if (matches.size() >= maxMatches) return matches;
            }

            HistoryAccumulator acc = new HistoryAccumulator(snap);
            String token = snap.continuation();
            String ver = snap.clientVersion();
            long deadline = System.nanoTime() + DEEP_SEARCH_TIMEOUT_NANOS;
            Set<String> seenTokens = new HashSet<>();
            seenTokens.add(token);
            boolean updated = false;

            try {
                for (int page = 0; page < MAX_DEEP_SEARCH_PAGES && token != null && matches.size() < maxMatches; page++) {
                    if (System.nanoTime() >= deadline) break;
                    JSONObject resp = post(session, BROWSE, createBody(ver, "en").put("continuation", token), ver);
                    List<HistoryTrack> pageTracks = new ArrayList<>();
                    walkHistoryPage(resp, acc, pageTracks);
                    updated = true;
                    collectMatches(pageTracks, query, maxMatches, seenMatches, matches);

                    String nextToken = extractContinuationToken(resp, true, HISTORY_CONTINUATION_CONTAINERS);
                    token = (nextToken != null && seenTokens.add(nextToken)) ? nextToken : null;
                }
            } catch (Exception ex) {
                RequestErrors.log("AccountHistoryClient.searchHistoryDeep", ex);
            }

            if (updated) {
                HistorySnapshot expanded = acc.toSnapshot(session.generation(), snap.fetchedAtMs(), token, ver);
                synchronized (SESSION_LOCK) {
                    if (sessionGeneration == session.generation()) {
                        historySnapshot = expanded;
                    }
                }
            }
            return matches;
        }
    }

    @Nullable
    private static HistorySnapshot fetchHistorySafely(SessionState session, String ver, long now) {
        try {
            return fetchHistory(session, ver, now);
        } catch (Exception ex) {
            lastHistoryDebug = "err(" + ver + "):" + ex.getClass().getSimpleName() + ":" + ex.getMessage();
            RequestErrors.log("AccountHistoryClient.fetchHistory", ex);
            return null;
        }
    }

    private static HistorySnapshot fetchHistory(SessionState session, String ver, long now)
            throws IOException, JSONException {
        HistoryAccumulator acc = new HistoryAccumulator();
        Set<String> seenTokens = new HashSet<>();
        String token = null;
        int pages = 0;
        JSONObject firstResp = null;

        JSONObject body = createBody(ver, "en").put("browseId", HISTORY_BROWSE_ID);
        for (int page = 0; page < MAX_HISTORY_PAGES; page++) {
            JSONObject resp = post(session, BROWSE, body, ver);
            if (firstResp == null) firstResp = resp;
            pages++;
            walkHistoryPage(resp, acc, null);
            String nextToken = extractContinuationToken(resp, true, HISTORY_CONTINUATION_CONTAINERS);
            if (nextToken == null || !seenTokens.add(nextToken)) {
                token = null;
                break;
            }
            token = nextToken;
            body = createBody(ver, "en").put("continuation", token);
        }

        HistorySnapshot snap = acc.toSnapshot(session.generation(), now, token, ver);
        if (snap.sections().isEmpty() && firstResp != null) {
            lastHistoryDebug = summarizeEmptyHistoryResponse(ver, pages, session.headers(), firstResp);
        } else {
            StringBuilder keys = new StringBuilder();
            for (HistorySection sec : snap.sections()) {
                if (keys.length() > 0) keys.append(',');
                keys.append(sec.key()).append(':').append(sec.tracks().size());
            }
            lastHistoryDebug = "ver=" + ver + ",pages=" + pages + ",sec=" + snap.sections().size()
                    + ",keys=[" + keys + "],cont=" + (token != null);
        }
        return snap;
    }

    private static String summarizeEmptyHistoryResponse(String ver, int pages,
                                                        @Nullable Map<String, String> headers,
                                                        JSONObject resp) {
        StringBuilder sb = new StringBuilder();
        sb.append("ver=").append(ver).append(",pages=").append(pages).append(",sec=0");
        sb.append(",loggedIn=").append(extractLoggedInFlag(resp));

        if (headers != null && !headers.isEmpty()) {
            sb.append(",hdrs=").append(headers.keySet());
        }

        List<String> topKeys = new ArrayList<>();
        for (Iterator<String> it = resp.keys(); it.hasNext() && topKeys.size() < 8; ) {
            topKeys.add(it.next());
        }
        sb.append(",top=").append(topKeys);

        Map<String, Integer> rendererCounts = new HashMap<>();
        collectRendererCounts(resp, rendererCounts);
        if (!rendererCounts.isEmpty()) {
            List<Map.Entry<String, Integer>> sorted = new ArrayList<>(rendererCounts.entrySet());
            sorted.sort((a, b) -> Integer.compare(b.getValue(), a.getValue()));
            sb.append(",rend=[");
            for (int i = 0; i < Math.min(8, sorted.size()); i++) {
                if (i > 0) sb.append(',');
                sb.append(sorted.get(i).getKey()).append(':').append(sorted.get(i).getValue());
            }
            sb.append(']');
        }

        String msg = extractMessageText(resp);
        if (!msg.isEmpty()) {
            sb.append(",msg=\"").append(msg).append('"');
        }
        return sb.toString();
    }

    private static String extractLoggedInFlag(JSONObject resp) {
        JSONObject ctx = resp.optJSONObject("responseContext");
        JSONArray tracking = ctx == null ? null : ctx.optJSONArray("serviceTrackingParams");
        if (tracking == null) return "?";
        for (int i = 0; i < tracking.length(); i++) {
            JSONObject entry = tracking.optJSONObject(i);
            JSONArray params = entry == null ? null : entry.optJSONArray("params");
            if (params == null) continue;
            for (int j = 0; j < params.length(); j++) {
                JSONObject p = params.optJSONObject(j);
                if (p != null && "logged_in".equals(p.optString("key"))) {
                    return p.optString("value", "?");
                }
            }
        }
        return "?";
    }

    private static void collectRendererCounts(@Nullable Object node, Map<String, Integer> counts) {
        if (node instanceof JSONObject obj) {
            for (Iterator<String> it = obj.keys(); it.hasNext(); ) {
                String k = it.next();
                if (SKIP_DIAG_KEYS.contains(k)) continue;
                if (k.endsWith("Renderer") || k.endsWith("Continuation")) {
                    counts.merge(k, 1, Integer::sum);
                }
                collectRendererCounts(obj.opt(k), counts);
            }
        } else if (node instanceof JSONArray arr) {
            for (int i = 0; i < arr.length(); i++) {
                collectRendererCounts(arr.opt(i), counts);
            }
        }
    }

    private static String extractMessageText(JSONObject resp) {
        List<JSONObject> msgs = new ArrayList<>();
        WebRequests.collectRenderers(resp, "messageRenderer", msgs);
        if (msgs.isEmpty()) return "";
        JSONObject m = msgs.get(0);
        String text = getText(m.opt("text")).trim();
        if (text.isEmpty()) text = getText(m.opt("subtext")).trim();
        text = text.replace('\n', ' ').replace('"', '\'');
        return text.length() > 60 ? text.substring(0, 60) : text;
    }

    private static void walkHistoryPage(JSONObject resp, HistoryAccumulator acc,
                                        @Nullable List<HistoryTrack> pageOut) {
        String[] cursor = {acc.lastKey, acc.lastTitle};
        walkHistoryNodes(resp, cursor, null, acc, pageOut, true);
        acc.lastKey = cursor[0];
        acc.lastTitle = cursor[1];
    }

    private static void walkHistoryNodes(@Nullable Object node,
                                         String[] cursor,
                                         @Nullable String scopedHeaderTitle,
                                         HistoryAccumulator acc,
                                         @Nullable List<HistoryTrack> pageOut,
                                         boolean isRoot) {
        if (node instanceof JSONObject obj) {
            for (String shelfKey : new String[]{
                    "musicShelfRenderer", "musicShelfContinuation",
                    "musicPlaylistShelfRenderer", "musicPlaylistShelfContinuation",
                    "musicCarouselShelfRenderer"
            }) {
                JSONObject shelf = obj.optJSONObject(shelfKey);
                if (shelf != null) {
                    String title = extractShelfTitle(shelf);
                    if (title.isEmpty() && scopedHeaderTitle != null) title = scopedHeaderTitle;
                    if (title.isEmpty()) title = cursor[1];
                    String key = normalizeSectionKey(title);
                    cursor[0] = key;
                    cursor[1] = title;
                    parseShelfItemsIntoHistory(shelf.optJSONArray("contents"), key, title, acc, pageOut);
                    return;
                }
            }
            JSONObject grid = obj.optJSONObject("gridRenderer");
            if (grid != null) {
                String title = extractShelfTitle(grid);
                if (title.isEmpty() && scopedHeaderTitle != null) title = scopedHeaderTitle;
                if (title.isEmpty()) title = cursor[1];
                String key = normalizeSectionKey(title);
                cursor[0] = key;
                cursor[1] = title;
                parseShelfItemsIntoHistory(grid.optJSONArray("items"), key, title, acc, pageOut);
                return;
            }
            JSONObject itemSection = obj.optJSONObject("itemSectionRenderer");
            if (itemSection != null) {
                String localTitle = extractScopedHeaderTitle(itemSection.opt("header"));
                walkHistoryNodes(itemSection.opt("contents"), cursor,
                        localTitle.isEmpty() ? scopedHeaderTitle : localTitle, acc, pageOut, false);
                return;
            }

            String nextScopedTitle = scopedHeaderTitle;
            if (!isRoot && obj.has("header")) {
                String localTitle = extractScopedHeaderTitle(obj.opt("header"));
                if (!localTitle.isEmpty()) {
                    nextScopedTitle = localTitle;
                }
            }
            for (Iterator<String> it = obj.keys(); it.hasNext(); ) {
                String k = it.next();
                if ("header".equals(k) || SKIP_HISTORY_KEYS.contains(k)) continue;
                walkHistoryNodes(obj.opt(k), cursor, nextScopedTitle, acc, pageOut, false);
            }
        } else if (node instanceof JSONArray arr) {
            for (int i = 0; i < arr.length(); i++) {
                walkHistoryNodes(arr.opt(i), cursor, scopedHeaderTitle, acc, pageOut, false);
            }
        }
    }

    private static String extractShelfTitle(JSONObject shelf) {
        String title = getText(shelf.opt("title")).trim();
        if (!title.isEmpty() && !isGenericHistoryHeader(title)) return title;
        return extractScopedHeaderTitle(shelf.opt("header"));
    }

    private static String extractScopedHeaderTitle(@Nullable Object header) {
        if (header == null) return "";
        String t = findTextForKey(header, "title");
        return (t != null && !isGenericHistoryHeader(t)) ? t : "";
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

    private static boolean isGenericHistoryHeader(String title) {
        return title.isEmpty() || GENERIC_HISTORY_HEADERS.contains(title.toLowerCase(Locale.ROOT).trim());
    }

    private static void parseShelfItemsIntoHistory(@Nullable JSONArray contents, String sectionKey, String sectionTitle,
                                                   HistoryAccumulator acc, @Nullable List<HistoryTrack> pageOut) {
        if (contents == null) return;
        for (int i = 0; i < contents.length(); i++) {
            JSONObject item = contents.optJSONObject(i);
            if (item == null) continue;
            JSONObject row = item.optJSONObject("musicResponsiveListItemRenderer");
            if (row != null) {
                HistoryTrack t = parseListItemTrack(row, sectionTitle);
                if (t != null) acc.addTrack(sectionKey, sectionTitle, t, pageOut);
                continue;
            }
            JSONObject twoRow = item.optJSONObject("musicTwoRowItemRenderer");
            if (twoRow != null) {
                String vid = extractVideoId(twoRow);
                String title = getText(twoRow.opt("title")).trim();
                if (!vid.isEmpty() && !title.isEmpty()) {
                    String artist = extractArtistFromTextNode(twoRow.opt("subtitle"));
                    acc.addTrack(sectionKey, sectionTitle, new HistoryTrack(vid, title, artist, sectionTitle), pageOut);
                }
            }
        }
    }

    private static void collectMatches(List<HistoryTrack> source, String queryLower, int max,
                                       Set<String> seen, List<HistoryTrack> out) {
        for (HistoryTrack t : source) {
            if (out.size() >= max) return;
            String haystack = (t.title() + ' ' + t.artist()).toLowerCase(Locale.ROOT);
            if (haystack.contains(queryLower) && seen.add(t.videoId() + '|' + t.section())) {
                out.add(t);
            }
        }
    }

    public static List<HistoryTrack> getLikedSongs(int limit, boolean forceRefresh) {
        if (limit <= 0 || !isAnyFeatureEnabled()) return List.of();
        synchronized (LIKED_FETCH_LOCK) {
            SessionState session = currentSession();
            if (session.headers() == null) return List.of();

            long now = SystemClock.elapsedRealtime();
            LikedSnapshot snap = likedSnapshot;
            if (!forceRefresh && snap.generation() == session.generation() && snap.fetchedAtMs() > 0L) {
                long ttl = snap.tracks().isEmpty() ? EMPTY_CACHE_TTL_MS : CACHE_TTL_MS;
                boolean coversLimit = snap.targetLimit() >= limit || snap.exhausted();
                if (coversLimit && now - snap.fetchedAtMs() < ttl) {
                    return slice(snap.tracks(), limit);
                }
            }

            long startInvSeq;
            synchronized (LIKED_STATE_LOCK) {
                startInvSeq = likedInvalidationSeq;
                if (pendingUnlikesGen != session.generation()) {
                    pendingUnlikes.clear();
                    pendingUnlikesGen = session.generation();
                }
                likedFetchInProgress = true;
            }

            try {
                List<HistoryTrack> out = new ArrayList<>();
                Set<String> seen = new LinkedHashSet<>();

                // Prefer VLLM browse first: ~100 liked songs/page in newest-first order.
                boolean exhausted = fetchPlaylistBrowse(
                        session, LIKED_BROWSE_ID, "Liked", limit, seen, out, CLASSIC_CLIENT_VERSION);
                String appVer = resolveAppVersion();
                if (out.isEmpty() && !CLASSIC_CLIENT_VERSION.equals(appVer) && isSessionActive(session.generation())) {
                    exhausted = fetchPlaylistBrowse(session, LIKED_BROWSE_ID, "Liked", limit, seen, out, appVer);
                }
                if (out.isEmpty() && isSessionActive(session.generation())) {
                    exhausted = fetchPlaylistNext(session, LIKED_PLAYLIST_ID, "Liked", limit, seen, out, appVer);
                }

                synchronized (LIKED_STATE_LOCK) {
                    if (pendingUnlikesGen == session.generation() && !pendingUnlikes.isEmpty()) {
                        out.removeIf(t -> pendingUnlikes.contains(t.videoId()));
                    }
                    List<HistoryTrack> immutable = List.copyOf(out);
                    long commitTime = (likedInvalidationSeq == startInvSeq) ? now : 0L;
                    synchronized (SESSION_LOCK) {
                        if (sessionGeneration == session.generation()) {
                            likedSnapshot = new LikedSnapshot(
                                    session.generation(), immutable, limit, commitTime, exhausted);
                        } else {
                            return List.of();
                        }
                    }
                    return slice(immutable, limit);
                }
            } catch (Exception ex) {
                RequestErrors.log("AccountHistoryClient.getLikedSongs", ex);
                LikedSnapshot fallback = likedSnapshot;
                return fallback.generation() == session.generation() ? slice(fallback.tracks(), limit) : List.of();
            } finally {
                synchronized (LIKED_STATE_LOCK) {
                    likedFetchInProgress = false;
                    if (pendingUnlikesGen == session.generation()) {
                        pendingUnlikes.clear();
                    }
                }
            }
        }
    }

    private static boolean fetchPlaylistBrowse(SessionState session, String browseId, String sectionTitle,
                                               int limit, Set<String> seen, List<HistoryTrack> out,
                                               String clientVersion) throws IOException, JSONException {
        Set<String> seenTokens = new HashSet<>();
        JSONObject body = createBody(clientVersion, "en").put("browseId", browseId);
        for (int page = 0; page < MAX_LIKED_PAGES && out.size() < limit; page++) {
            JSONObject resp = post(session, BROWSE, body, clientVersion);
            int before = out.size();
            collectPlaylistBrowseTracks(resp, sectionTitle, limit, seen, out);
            if (out.size() >= limit) return false;
            String token = extractContinuationToken(resp, false, PLAYLIST_CONTINUATION_CONTAINERS);
            if (token == null || out.size() == before || !seenTokens.add(token)) {
                return token == null;
            }
            body = createBody(clientVersion, "en").put("continuation", token);
        }
        return false;
    }

    private static boolean fetchPlaylistNext(SessionState session, String playlistId, String sectionTitle,
                                             int limit, Set<String> seen, List<HistoryTrack> out,
                                             String clientVersion) throws IOException, JSONException {
        Set<String> seenTokens = new HashSet<>();
        JSONObject body = createBody(clientVersion, "en").put("playlistId", playlistId);
        int maxPages = "LM".equals(playlistId) ? MAX_LIKED_PAGES : MAX_PLAYLIST_PAGES;
        for (int page = 0; page < maxPages && out.size() < limit; page++) {
            JSONObject resp = post(session, NEXT, body, clientVersion);
            int before = out.size();
            collectPanelTracks(resp, sectionTitle, limit, seen, out);
            if (out.size() >= limit) return false;
            String token = extractContinuationToken(resp, false, PANEL_CONTINUATION_CONTAINERS);
            if (token == null || out.size() == before || !seenTokens.add(token)) {
                return token == null;
            }
            body = createBody(clientVersion, "en").put("continuation", token);
        }
        return false;
    }

    public static String buildWeeklyHabitSummary(List<HistorySection> sections, int maxArtists, int maxRepeats) {
        if (sections == null || sections.isEmpty()) return "";

        Map<String, HistoryTrack> trackById = new LinkedHashMap<>();
        for (HistorySection sec : sections) {
            if (!isRecentHabitWindow(sec.key())) continue;
            for (HistoryTrack t : sec.tracks()) {
                trackById.putIfAbsent(t.videoId(), t);
            }
        }
        if (trackById.isEmpty()) return "";

        HistorySnapshot snap = historySnapshot;
        Map<String, Integer> artistCounts;
        Map<String, Integer> trackCounts;
        if (snap.sections() == sections && (!snap.recentTrackCounts().isEmpty() || !snap.recentArtistCounts().isEmpty())) {
            artistCounts = snap.recentArtistCounts();
            trackCounts = snap.recentTrackCounts();
        } else {
            artistCounts = new LinkedHashMap<>();
            trackCounts = new LinkedHashMap<>();
            for (HistorySection sec : sections) {
                if (!isRecentHabitWindow(sec.key())) continue;
                for (HistoryTrack t : sec.tracks()) {
                    if (!t.artist().isEmpty()) artistCounts.merge(t.artist(), 1, Integer::sum);
                    trackCounts.merge(t.videoId(), 1, Integer::sum);
                }
            }
        }

        List<Map.Entry<String, Integer>> topArtists = new ArrayList<>(artistCounts.entrySet());
        topArtists.sort((a, b) -> Integer.compare(b.getValue(), a.getValue()));
        List<Map.Entry<String, Integer>> repeats = new ArrayList<>(trackCounts.entrySet());
        repeats.sort((a, b) -> Integer.compare(b.getValue(), a.getValue()));

        StringBuilder sb = new StringBuilder();
        if (!topArtists.isEmpty() && maxArtists > 0) {
            sb.append("Weekly top artists: ");
            int count = Math.min(maxArtists, topArtists.size());
            for (int i = 0; i < count; i++) {
                if (i > 0) sb.append(", ");
                var e = topArtists.get(i);
                sb.append(e.getKey()).append(" (").append(e.getValue()).append(')');
            }
            sb.append('\n');
        }
        if (!repeats.isEmpty() && maxRepeats > 0) {
            sb.append("Weekly frequently played: ");
            int added = 0;
            for (var e : repeats) {
                if (added >= maxRepeats) break;
                HistoryTrack t = trackById.get(e.getKey());
                if (t == null) continue;
                if (added > 0) sb.append("; ");
                sb.append(t.label()).append(" [").append(t.videoId()).append(']');
                if (e.getValue() >= 2) {
                    sb.append(" (").append(e.getValue()).append("x)");
                }
                added++;
            }
            sb.append('\n');
        }
        return sb.toString();
    }

    private static boolean isRecentHabitWindow(String key) {
        return key.equals("today") || key.equals("yesterday")
                || key.equals("this_week") || key.equals("recent");
    }

    private static void collectPanelTracks(JSONObject resp, String sectionTitle, int max,
                                           Set<String> seen, List<HistoryTrack> out) {
        JSONObject panel = findFirstRenderer(resp, PANEL_CONTINUATION_CONTAINERS);
        if (panel != null) {
            JSONArray contents = panel.optJSONArray("contents");
            if (contents != null) {
                for (int i = 0; i < contents.length() && out.size() < max; i++) {
                    JSONObject item = contents.optJSONObject(i);
                    JSONObject row = item == null ? null : item.optJSONObject("playlistPanelVideoRenderer");
                    if (row != null) addPanelRow(row, sectionTitle, seen, out);
                }
                return;
            }
        }
        List<JSONObject> panels = new ArrayList<>();
        WebRequests.collectRenderers(resp, "playlistPanelVideoRenderer", panels);
        for (JSONObject row : panels) {
            if (out.size() >= max) break;
            addPanelRow(row, sectionTitle, seen, out);
        }
    }

    private static void addPanelRow(JSONObject row, String sectionTitle,
                                    Set<String> seen, List<HistoryTrack> out) {
        String vid = row.optString("videoId");
        String title = getText(row.opt("title")).trim();
        if (vid.isEmpty() || title.isEmpty() || !seen.add(vid)) return;

        String artist = extractArtistFromTextNode(row.opt("shortBylineText"));
        if (artist.isEmpty()) artist = extractArtistFromTextNode(row.opt("longBylineText"));
        out.add(new HistoryTrack(vid, title, artist, sectionTitle));
    }

    private static void collectPlaylistBrowseTracks(JSONObject resp, String sectionTitle, int max,
                                                    Set<String> seen, List<HistoryTrack> out) {
        List<JSONObject> playlistShelves = new ArrayList<>();
        WebRequests.collectRenderers(resp, "musicPlaylistShelfRenderer", playlistShelves);
        WebRequests.collectRenderers(resp, "musicPlaylistShelfContinuation", playlistShelves);

        if (!playlistShelves.isEmpty()) {
            for (JSONObject shelf : playlistShelves) {
                if (out.size() >= max) return;
                collectTracksFromShelfContents(shelf, sectionTitle, max, seen, out);
            }
            return;
        }

        // Fallback for older/unusual responses without musicPlaylistShelfRenderer; skip recommendation shelves.
        List<JSONObject> genericShelves = new ArrayList<>();
        WebRequests.collectRenderers(resp, "musicShelfRenderer", genericShelves);
        WebRequests.collectRenderers(resp, "musicShelfContinuation", genericShelves);
        for (JSONObject shelf : genericShelves) {
            if (out.size() >= max) return;
            String titleLower = getText(shelf.opt("title")).toLowerCase(Locale.ROOT);
            if (titleLower.contains("recommend") || titleLower.contains("suggestion")
                    || titleLower.contains("add song")) {
                continue;
            }
            collectTracksFromShelfContents(shelf, sectionTitle, max, seen, out);
        }
    }

    private static void collectTracksFromShelfContents(JSONObject shelf, String sectionTitle, int max,
                                                       Set<String> seen, List<HistoryTrack> out) {
        JSONArray contents = shelf.optJSONArray("contents");
        if (contents == null) return;
        for (int i = 0; i < contents.length() && out.size() < max; i++) {
            JSONObject item = contents.optJSONObject(i);
            JSONObject row = item == null ? null : item.optJSONObject("musicResponsiveListItemRenderer");
            if (row == null) continue;
            HistoryTrack t = parseListItemTrack(row, sectionTitle);
            if (t != null && seen.add(t.videoId())) {
                out.add(t);
            }
        }
    }

    @Nullable
    private static HistoryTrack parseListItemTrack(JSONObject row, String sectionTitle) {
        String videoId = extractVideoId(row);
        if (videoId.isEmpty()) return null;
        JSONArray cols = row.optJSONArray("flexColumns");
        String title = (cols != null && cols.length() > 0)
                ? columnText(cols.optJSONObject(0)).trim() : getText(row.opt("title")).trim();
        if (title.isEmpty()) return null;

        Object subtitleNode = (cols != null && cols.length() > 1)
                ? columnTextNode(cols.optJSONObject(1)) : row.opt("subtitle");
        String artist = extractArtistFromTextNode(subtitleNode);
        return new HistoryTrack(videoId, title, artist, sectionTitle);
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
                String key = it.next();
                if ("menu".equals(key)) continue;
                String res = findWatchVideoId(obj.opt(key));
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
    private static String extractContinuationToken(JSONObject resp, boolean allowGlobalFallback,
                                                     String... preferredContainerKeys) {
        JSONObject container = findFirstRenderer(resp, preferredContainerKeys);
        if (container != null) {
            String token = extractDirectContinuationFromContainer(container);
            if (token != null) return token;
        }

        // Check modern continuation action payloads (onResponseReceivedActions -> appendContinuationItemsAction).
        JSONArray actions = resp.optJSONArray("onResponseReceivedActions");
        if (actions != null) {
            for (int i = 0; i < actions.length(); i++) {
                JSONObject action = actions.optJSONObject(i);
                JSONObject append = action == null ? null : action.optJSONObject("appendContinuationItemsAction");
                if (append == null) continue;
                String token = findContinuationItemToken(append.optJSONArray("continuationItems"));
                if (token != null) return token;
            }
        }

        if (!allowGlobalFallback) return null;
        return findFallbackContinuationToken(resp);
    }

    @Nullable
    private static JSONObject findFirstRenderer(@Nullable Object node, String... keys) {
        if (node instanceof JSONObject obj) {
            for (String key : keys) {
                JSONObject match = obj.optJSONObject(key);
                if (match != null) return match;
            }
            for (Iterator<String> it = obj.keys(); it.hasNext(); ) {
                String k = it.next();
                if ("menu".equals(k) || "header".equals(k) || "responseContext".equals(k)) continue;
                JSONObject found = findFirstRenderer(obj.opt(k), keys);
                if (found != null) return found;
            }
        } else if (node instanceof JSONArray arr) {
            for (int i = 0; i < arr.length(); i++) {
                JSONObject found = findFirstRenderer(arr.opt(i), keys);
                if (found != null) return found;
            }
        }
        return null;
    }

    @Nullable
    private static String extractDirectContinuationFromContainer(JSONObject container) {
        JSONArray conts = container.optJSONArray("continuations");
        if (conts != null) {
            for (int i = 0; i < conts.length(); i++) {
                JSONObject item = conts.optJSONObject(i);
                JSONObject next = item == null ? null : item.optJSONObject("nextContinuationData");
                if (next != null) {
                    String token = next.optString("continuation");
                    if (!token.isEmpty()) return token;
                }
            }
        }
        String fromContents = findContinuationItemToken(container.optJSONArray("contents"));
        if (fromContents != null) return fromContents;
        return findContinuationItemToken(container.optJSONArray("items"));
    }

    @Nullable
    private static String findContinuationItemToken(@Nullable JSONArray items) {
        if (items == null) return null;
        for (int i = items.length() - 1; i >= 0; i--) {
            JSONObject item = items.optJSONObject(i);
            JSONObject contItem = item == null ? null : item.optJSONObject("continuationItemRenderer");
            if (contItem == null) continue;
            JSONObject endpoint = contItem.optJSONObject("continuationEndpoint");
            String token = extractCommandContinuationToken(endpoint);
            if (token != null) return token;
        }
        return null;
    }

    @Nullable
    private static String extractCommandContinuationToken(@Nullable JSONObject endpoint) {
        if (endpoint == null) return null;
        JSONObject cmd = endpoint.optJSONObject("continuationCommand");
        if (cmd != null) {
            String token = cmd.optString("token");
            if (!token.isEmpty()) return token;
        }
        JSONObject executor = endpoint.optJSONObject("commandExecutorCommand");
        JSONArray commands = executor == null ? null : executor.optJSONArray("commands");
        if (commands != null) {
            for (int i = 0; i < commands.length(); i++) {
                String token = extractCommandContinuationToken(commands.optJSONObject(i));
                if (token != null) return token;
            }
        }
        return null;
    }

    @Nullable
    private static String findFallbackContinuationToken(@Nullable Object node) {
        if (node instanceof JSONObject obj) {
            JSONObject next = obj.optJSONObject("nextContinuationData");
            if (next != null) {
                String token = next.optString("continuation");
                if (!token.isEmpty()) return token;
            }
            JSONObject contItem = obj.optJSONObject("continuationItemRenderer");
            if (contItem != null) {
                String token = extractCommandContinuationToken(contItem.optJSONObject("continuationEndpoint"));
                if (token != null) return token;
            }
            for (Iterator<String> it = obj.keys(); it.hasNext(); ) {
                String key = it.next();
                if ("menu".equals(key) || "header".equals(key) || "reloadContinuationData".equals(key)) continue;
                String found = findFallbackContinuationToken(obj.opt(key));
                if (found != null) return found;
            }
        } else if (node instanceof JSONArray arr) {
            for (int i = 0; i < arr.length(); i++) {
                String found = findFallbackContinuationToken(arr.opt(i));
                if (found != null) return found;
            }
        }
        return null;
    }

    @Nullable
    private static Object columnTextNode(@Nullable JSONObject column) {
        JSONObject renderer = JsonUtils.findObject(column, "musicResponsiveListItemFlexColumnRenderer");
        return renderer == null ? null : renderer.opt("text");
    }

    private static String columnText(@Nullable JSONObject column) {
        return getText(columnTextNode(column));
    }

    private static String getText(@Nullable Object node) {
        if (node instanceof String s) return s;
        return node instanceof JSONObject obj ? InnertubeText.of(obj) : "";
    }

    private static String extractArtistFromTextNode(@Nullable Object textNode) {
        if (textNode instanceof JSONObject obj) {
            JSONArray runs = obj.optJSONArray("runs");
            if (runs != null) {
                Set<String> artists = new LinkedHashSet<>();
                Set<String> channels = new LinkedHashSet<>();
                for (int i = 0; i < runs.length(); i++) {
                    JSONObject run = runs.optJSONObject(i);
                    if (run == null) continue;
                    String pageType = findMusicPageType(run);
                    if (pageType.isEmpty()) continue;
                    String text = run.optString("text").trim();
                    if (text.isEmpty()) continue;
                    if ("MUSIC_PAGE_TYPE_ARTIST".equals(pageType)) {
                        artists.add(text);
                    } else if ("MUSIC_PAGE_TYPE_USER_CHANNEL".equals(pageType)) {
                        channels.add(text);
                    }
                }
                if (!artists.isEmpty()) return String.join(", ", artists);
                if (!channels.isEmpty()) return String.join(", ", channels);
            }
        }
        return extractArtistFromText(getText(textNode).trim());
    }

    private static String findMusicPageType(JSONObject run) {
        JSONObject nav = run.optJSONObject("navigationEndpoint");
        if (nav == null) return "";
        JSONObject browse = nav.optJSONObject("browseEndpoint");
        if (browse == null) return "";
        JSONObject configs = browse.optJSONObject("browseEndpointContextSupportedConfigs");
        if (configs == null) return "";
        JSONObject musicConfig = configs.optJSONObject("browseEndpointContextMusicConfig");
        return musicConfig == null ? "" : musicConfig.optString("pageType");
    }

    private static String extractArtistFromText(String subtitle) {
        if (subtitle.isEmpty()) return "";
        String[] parts = SUBTITLE_SPLIT.split(subtitle);
        if (parts.length == 0) return "";
        if (parts.length == 1) {
            String single = parts[0].trim();
            return DURATION_PATTERN.matcher(single).matches() ? "" : single;
        }
        for (int i = 0; i < parts.length; i++) {
            String part = parts[i].trim();
            if (part.isEmpty()) continue;
            if (i == 0 && NON_ARTIST_PREFIXES.contains(part.toLowerCase(Locale.ROOT))) continue;
            if (DURATION_PATTERN.matcher(part).matches()) continue;
            if (YEAR_PATTERN.matcher(part).matches()) continue;
            if (METRIC_PATTERN.matcher(part).find()) continue;
            return part;
        }
        return "";
    }

    private static String normalizeSectionKey(String title) {
        String lower = title.toLowerCase(Locale.ROOT).trim();
        if (lower.isEmpty()) return "recent";
        if (lower.equals("today") || lower.equals("yesterday")
                || lower.equals("this week") || lower.equals("last week")
                || lower.equals("this month") || lower.equals("last month")) {
            return lower.replace(' ', '_');
        }
        String slug = lower.replaceAll("[^a-z0-9]+", "_").replaceAll("^_|_$", "");
        return slug.isEmpty() ? "section_" + Integer.toHexString(lower.hashCode()) : slug;
    }

    private static String stripVl(String id) {
        return id.startsWith("VL") ? id.substring(2) : id;
    }

    private static <T> List<T> slice(List<T> list, int limit) {
        return list.size() <= limit ? list : list.subList(0, limit);
    }

    private static String resolveAppVersion() {
        String ver = Utils.getAppVersionName();
        return Utils.isNotEmpty(ver) ? ver : CLASSIC_CLIENT_VERSION;
    }

    private static JSONObject createBody(String clientVersion, @Nullable String hlOverride) throws JSONException {
        return new JSONObject().put("context", new JSONObject().put("client", new JSONObject()
                .put("clientName", CLIENT_NAME)
                .put("clientVersion", clientVersion)
                .put("hl", hlOverride != null ? hlOverride : Requester.getAppLocale().getLanguage())));
    }

    private static JSONObject post(SessionState session, Route.CompiledRoute route,
                                   JSONObject body, String clientVersion)
            throws IOException, JSONException {
        Map<String, String> headers = session.headers();
        if (headers == null) throw new IOException("Session not authenticated");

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
                clearSessionIfGeneration(session.generation());
                throw new IOException("HTTP 401");
            }
            if (status != Requester.HTTP_STATUS_CODE_SUCCESS) throw new IOException("HTTP " + status);
            return Requester.parseJSONObject(conn);
        } finally {
            conn.disconnect();
        }
    }
}
