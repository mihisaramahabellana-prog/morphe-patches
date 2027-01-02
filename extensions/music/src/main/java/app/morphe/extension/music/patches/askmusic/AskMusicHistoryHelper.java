/*
 * Copyright 2026 Morphe.
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.music.patches.askmusic;

import static app.morphe.extension.shared.StringRef.str;

import androidx.annotation.Nullable;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import app.morphe.extension.music.patches.askmusic.AskMusicData.Track;
import app.morphe.extension.music.patches.smartdownloads.SmartDownloadsPatch;
import app.morphe.extension.music.shared.AccountHistoryClient;
import app.morphe.extension.music.shared.AccountHistoryClient.HistorySection;
import app.morphe.extension.music.shared.AccountHistoryClient.HistoryTrack;
import app.morphe.extension.music.shared.AccountHistoryClient.UserPlaylist;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.OfflineVideoExporter;
import app.morphe.extension.shared.utils.JsonUtils;

final class AskMusicHistoryHelper {

    private static final int MAX_SLICE_TRACKS = 30;
    private static final int MAX_PLAYLISTS = 30;
    private static final int MAX_PLAYLIST_TRACKS = 30;
    private static final int MAX_LIKED_LOOKUP = 60;
    private static final int MAX_SEARCH_MATCHES = 12;

    private AskMusicHistoryHelper() {}

    static String getLookupSchemaHint() {
        return isReady() ? ", \"historySlices\": [], \"historyQuery\": \"\", \"playlistQuery\": \"\"" : "";
    }

    static String getLookupInstructions() {
        if (!isReady()) return "";
        return """
                - historySlices: account slices to inspect if relevant \
                (from: "today", "yesterday", "this_week", "last_week", "this_month", "last_month", "older", "liked", "weekly_habits", "playlists"), or [].
                - historyQuery: artist/song keyword to search in history/likes, or "".
                - playlistQuery: name of an existing user playlist to read its tracks (check prior turns if user says "it"/"that playlist"), or "".
                """;
    }

    private static boolean isReady() {
        return AccountHistoryClient.isAskMusicAdvancedEnabled() && AccountHistoryClient.isAuthenticated();
    }

    static String buildContextForChat(JSONObject lookup, Map<String, Track> songs, String conversation) {
        if (!isReady()) return "";

        List<String> slices = JsonUtils.strings(lookup.optJSONArray("historySlices"));
        String query = lookup.optString("historyQuery").trim().toLowerCase(Locale.ROOT);
        String playlistQuery = lookup.optString("playlistQuery").trim().toLowerCase(Locale.ROOT);
        String convLower = conversation.toLowerCase(Locale.ROOT);

        Set<String> wanted = new LinkedHashSet<>();
        for (String s : slices) wanted.add(s.trim().toLowerCase(Locale.ROOT));
        addKeywordFallbackSlices(convLower, wanted);

        StringBuilder out = new StringBuilder();
        Set<String> seenIds = new LinkedHashSet<>();

        List<UserPlaylist> playlists = AccountHistoryClient.getUserPlaylists(MAX_PLAYLISTS, false);
        UserPlaylist matchedPlaylist = findMentionedPlaylist(playlists, playlistQuery, convLower);
        if (!playlists.isEmpty()) {
            out.append("\nUser YouTube Music playlists:\n");
            for (UserPlaylist pl : playlists) {
                out.append("- [playlistId: ").append(pl.playlistId()).append("] ").append(pl.title());
                if (!pl.subtitle().isEmpty()) out.append(" (").append(pl.subtitle()).append(')');
                out.append('\n');
            }
            if (matchedPlaylist != null) {
                List<HistoryTrack> pTracks = AccountHistoryClient.getPlaylistTracks(matchedPlaylist.playlistId(), MAX_PLAYLIST_TRACKS);
                if (!pTracks.isEmpty()) {
                    appendTracks(out, "Tracks in \"" + matchedPlaylist.title() + '"', pTracks,
                            MAX_PLAYLIST_TRACKS, seenIds, songs, false);
                } else {
                    out.append("\nTracks in \"").append(matchedPlaylist.title())
                            .append("\": none (debug=").append(AccountHistoryClient.getLastTracksDebug()).append(")\n");
                }
            }
        } else {
            out.append("\nUser YouTube Music playlists: none (debug=")
                    .append(AccountHistoryClient.getLastPlaylistsDebug()).append(")\n");
        }

        boolean needHistory = !query.isEmpty() || wanted.stream().anyMatch(s -> !s.equals("liked") && !s.equals("playlists"));
        List<HistorySection> sections = needHistory ? AccountHistoryClient.getHistorySections(false) : List.of();
        List<HistoryTrack> liked = (wanted.contains("liked") || !query.isEmpty())
                ? AccountHistoryClient.getLikedSongs(MAX_LIKED_LOOKUP, false) : List.of();

        if (wanted.contains("weekly_habits") || wanted.contains("this_week")) {
            String habits = AccountHistoryClient.buildWeeklyHabitSummary(sections, 5, 10);
            if (!habits.isEmpty()) out.append('\n').append(habits);
        }
        boolean appendedAnyHistory = false;
        for (HistorySection sec : sections) {
            if (wanted.contains(sec.key()) || (wanted.contains("today") && sec.key().equals("recent"))) {
                appendTracks(out, "History (" + sec.title() + ")", sec.tracks(), MAX_SLICE_TRACKS, seenIds, songs, false);
                appendedAnyHistory = true;
            }
        }
        if (needHistory && !appendedAnyHistory && sections.isEmpty()) {
            out.append("\nAccount listening history: none (debug=")
                    .append(AccountHistoryClient.getLastHistoryDebug()).append(")\n");
        }
        if (wanted.contains("liked")) {
            appendTracks(out, "Account liked songs", liked, MAX_LIKED_LOOKUP, seenIds, songs, true);
        }
        if (!query.isEmpty()) {
            List<HistoryTrack> matches = new ArrayList<>();
            for (HistorySection sec : sections) collectMatches(sec.tracks(), query, matches);
            collectMatches(liked, query, matches);
            appendTracks(out, "History matches for \"" + query + '"', matches, MAX_SEARCH_MATCHES, seenIds, songs, false);
        }
        return out.toString();
    }

    private static void addKeywordFallbackSlices(String convLower, Set<String> wanted) {
        String lastMsg = convLower;
        int lastUser = convLower.lastIndexOf("user:");
        if (lastUser >= 0) lastMsg = convLower.substring(lastUser);

        if (lastMsg.contains("history") || lastMsg.contains("හිස්ට්‍රි")
                || lastMsg.contains("අහපු") || lastMsg.contains("played") || lastMsg.contains("listened")
                || lastMsg.contains("ඊයේ") || lastMsg.contains("yesterday")
                || lastMsg.contains("අද") || lastMsg.contains("today")
                || lastMsg.contains("සතිය") || lastMsg.contains("week")) {
            wanted.add("today");
            wanted.add("yesterday");
            wanted.add("this_week");
            wanted.add("recent");
        }
        if (lastMsg.contains("month") || lastMsg.contains("මාස")
                || lastMsg.contains("පරණ") || lastMsg.contains("older")) {
            wanted.add("this_month");
            wanted.add("last_month");
            wanted.add("older");
        }
        if (lastMsg.contains("liked") || lastMsg.contains("ලයික්")) {
            wanted.add("liked");
        }
    }

    @Nullable
    private static UserPlaylist findMentionedPlaylist(List<UserPlaylist> playlists, String playlistQuery, String convLower) {
        if (!playlistQuery.isEmpty()) {
            for (UserPlaylist pl : playlists) {
                if (pl.title().toLowerCase(Locale.ROOT).contains(playlistQuery)) return pl;
            }
        }
        UserPlaylist lastMatch = null;
        int lastIdx = -1;
        for (UserPlaylist pl : playlists) {
            String titleLower = pl.title().toLowerCase(Locale.ROOT).trim();
            if (titleLower.length() < 3) continue;
            int idx = convLower.lastIndexOf(titleLower);
            if (idx > lastIdx) {
                lastIdx = idx;
                lastMatch = pl;
            }
        }
        return lastMatch;
    }

    static void addToExistingPlaylist(@Nullable JSONObject action, List<Track> tracks, @Nullable Track playing) {
        if (action == null || !AccountHistoryClient.isAuthenticated()) return;
        String playlistId = action.optString("playlistId").trim();
        if (playlistId.isEmpty()) return;

        List<String> requestedIds = JsonUtils.strings(action.optJSONArray("videoIds"));
        Utils.runOnBackgroundThread(() -> {
            try {
                List<String> ids = new ArrayList<>();
                for (String id : requestedIds) if (!id.isEmpty()) ids.add(id);
                if (ids.isEmpty()) {
                    for (Track t : tracks) {
                        String vid = AskMusicPlaylists.videoId(t);
                        if (vid != null) ids.add(vid);
                    }
                }
                if (ids.isEmpty() && playing != null && !playing.videoId().isEmpty()) {
                    ids.add(playing.videoId());
                }
                if (ids.isEmpty()) {
                    Utils.showToastLong(str("morphe_music_ask_music_not_found"));
                    return;
                }
                AccountHistoryClient.addVideosToPlaylist(playlistId, ids);
                Utils.showToastLong(str("morphe_music_ask_music_synced"));
            } catch (Exception ex) {
                Logger.printInfo(() -> "Could not add tracks to playlist", ex);
                Utils.showToastLong(str("morphe_music_ask_music_sync_failed", ex.getMessage()));
            }
        });
    }

    private static void collectMatches(List<HistoryTrack> source, String query, List<HistoryTrack> out) {
        for (HistoryTrack t : source) {
            if (out.size() >= MAX_SEARCH_MATCHES) return;
            if ((t.title() + ' ' + t.artist()).toLowerCase(Locale.ROOT).contains(query)) out.add(t);
        }
    }

    private static void appendTracks(StringBuilder out, String header, List<HistoryTrack> list, int max,
                                     Set<String> seenIds, Map<String, Track> songs, boolean isLikedList) {
        if (list.isEmpty()) return;
        StringBuilder lines = new StringBuilder();
        int count = 0;
        for (HistoryTrack t : list) {
            if (count >= max) break;
            if (!seenIds.add(t.videoId())) continue;
            songs.putIfAbsent(t.videoId(), new Track(t.title(), t.artist(), t.videoId()));
            String tag = SmartDownloadsPatch.isPatchIncluded()
                    ? AskMusicSmartDownloads.getTag(t.videoId())
                    : (OfflineVideoExporter.isExportable(t.videoId()) ? " [downloaded=yes]" : "");
            if (isLikedList && !tag.contains("liked")) tag += " [liked]";
            lines.append("- [videoId: ").append(t.videoId()).append("] ")
                    .append(t.label()).append(tag).append('\n');
            count++;
        }
        if (count > 0) out.append('\n').append(header).append(":\n").append(lines);
    }
}
