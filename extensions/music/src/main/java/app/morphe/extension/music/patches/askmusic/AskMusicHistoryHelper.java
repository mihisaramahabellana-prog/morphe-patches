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
import app.morphe.extension.music.patches.smartdownloads.SmartDownloadTrack;
import app.morphe.extension.music.patches.smartdownloads.SmartDownloadsManager;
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

    private static final int MAX_DAILY_OR_WEEKLY_TRACKS = 100;
    private static final int MAX_MONTH_TRACKS = 80;
    private static final int MAX_PLAYLISTS = 30;
    private static final int MAX_PLAYLIST_TRACKS = 50;
    private static final int MAX_LIKED_LOOKUP = 60;
    private static final int MAX_SEARCH_MATCHES = 15;
    private static final int COMPACT_TAG_THRESHOLD = 20;

    private static final Set<String> GENERIC_QUERIES = Set.of(
            "song", "songs", "track", "tracks", "list", "history", "music", "today", "yesterday", "week", "month"
    );

    private AskMusicHistoryHelper() {}

    static String getLookupSchemaHint() {
        return isReady() ? ", \"historySlices\": [], \"historyQuery\": \"\", \"playlistQuery\": \"\"" : "";
    }

    static String getLookupInstructions() {
        if (!isReady()) return "";
        List<String> cachedKeys = AccountHistoryClient.getCachedHistorySectionKeys();
        String available = cachedKeys.isEmpty()
                ? "\"today\", \"yesterday\", \"this_week\", \"last_week\", \"<month_year>\" (e.g. \"december_2026\")"
                : String.join(", ", cachedKeys.stream().map(k -> '"' + k + '"').toList());
        return "- historySlices: ONLY the exact slice(s) the user asked for from ["
                + available + ", \"liked\", \"weekly_habits\", \"playlists\"]; empty if none or searching a specific song.\n"
                + "- historyQuery: specific song title or artist name to search across history and likes, or \"\". Never put generic words like \"songs\" or \"yesterday\".\n"
                + "- playlistQuery: name of an existing user playlist to read its tracks when the user asks about it, or \"\".\n";
    }

    private static boolean isReady() {
        return AccountHistoryClient.isAskMusicAdvancedEnabled() && AccountHistoryClient.isAuthenticated();
    }

    static String buildContextForChat(JSONObject lookup, Map<String, Track> songs, String conversation) {
        if (!isReady()) return "";

        List<String> slices = JsonUtils.strings(lookup.optJSONArray("historySlices"));
        String query = lookup.optString("historyQuery").trim().toLowerCase(Locale.ROOT);
        if (GENERIC_QUERIES.contains(query)) query = "";
        String playlistQuery = lookup.optString("playlistQuery").trim().toLowerCase(Locale.ROOT);
        String lastMsg = extractLastUserMessage(conversation);

        Set<String> wanted = new LinkedHashSet<>();
        String explicitSlice = detectExplicitTimeSlice(lastMsg);
        if (explicitSlice != null) {
            wanted.add(explicitSlice);
            if (lastMsg.contains("liked") || lastMsg.contains("ලයික්")) wanted.add("liked");
        } else {
            for (String s : slices) wanted.add(s.trim().toLowerCase(Locale.ROOT).replace(' ', '_'));
            if (wanted.isEmpty() && query.isEmpty()) addGenericFallback(lastMsg, wanted);
        }

        StringBuilder out = new StringBuilder();

        List<UserPlaylist> playlists = AccountHistoryClient.getUserPlaylists(MAX_PLAYLISTS, false);
        UserPlaylist matchedPlaylist = findMentionedPlaylist(playlists, playlistQuery, lastMsg);
        if (!playlists.isEmpty() && (wanted.contains("playlists") || matchedPlaylist != null
                || lastMsg.contains("playlist") || lastMsg.contains("ප්ලේලිස්ට්"))) {
            out.append("\nUser YouTube Music playlists:\n");
            for (UserPlaylist pl : playlists) {
                out.append("- [playlistId: ").append(pl.playlistId()).append("] ").append(pl.title());
                if (!pl.subtitle().isEmpty()) out.append(" (").append(pl.subtitle()).append(')');
                out.append('\n');
            }
            if (matchedPlaylist != null) {
                appendTracks(out, "Tracks in \"" + matchedPlaylist.title() + '"',
                        AccountHistoryClient.getPlaylistTracks(matchedPlaylist.playlistId(), MAX_PLAYLIST_TRACKS),
                        MAX_PLAYLIST_TRACKS, songs, false, false);
            }
        }

        boolean needHistory = !query.isEmpty() || wanted.stream().anyMatch(s -> !s.equals("liked") && !s.equals("playlists"));
        List<HistorySection> sections = needHistory ? AccountHistoryClient.getHistorySections(false) : List.of();
        List<HistoryTrack> liked = (wanted.contains("liked") || !query.isEmpty())
                ? AccountHistoryClient.getLikedSongs(MAX_LIKED_LOOKUP, false) : List.of();

        if (wanted.contains("weekly_habits")) {
            String habits = AccountHistoryClient.buildWeeklyHabitSummary(sections, 5, 10);
            if (!habits.isEmpty()) out.append('\n').append(habits);
        }

        boolean appendedHistory = false;
        for (HistorySection sec : sections) {
            if (matchesWantedSection(sec, wanted)) {
                int max = isRecentWindow(sec.key()) ? MAX_DAILY_OR_WEEKLY_TRACKS : MAX_MONTH_TRACKS;
                appendTracks(out, "History (" + sec.title() + ")", sec.tracks(), max, songs, false, false);
                appendedHistory = true;
            }
        }
        if (needHistory && query.isEmpty() && !appendedHistory) {
            StringBuilder avail = new StringBuilder();
            for (HistorySection sec : sections) {
                if (avail.length() > 0) avail.append(", ");
                avail.append(sec.key()).append('(').append(sec.title()).append(':').append(sec.tracks().size()).append(')');
            }
            out.append("\nHistory requested: no tracks found for ").append(wanted)
                    .append(". Available: [").append(avail).append("] debug=").append(AccountHistoryClient.getLastHistoryDebug()).append('\n');
        }

        if (wanted.contains("liked")) {
            appendTracks(out, "Account liked songs", liked, MAX_LIKED_LOOKUP, songs, true, false);
        }

        if (!query.isEmpty()) {
            List<HistoryTrack> matches = new ArrayList<>(AccountHistoryClient.searchHistoryDeep(query, MAX_SEARCH_MATCHES));
            for (HistoryTrack t : liked) {
                if (matches.size() >= MAX_SEARCH_MATCHES) break;
                if ((t.title() + ' ' + t.artist()).toLowerCase(Locale.ROOT).contains(query)) matches.add(t);
            }
            appendTracks(out, "History & likes matches for \"" + query + '"', matches, MAX_SEARCH_MATCHES, songs, false, true);
        }

        if (needHistory || wanted.contains("liked")) {
            out.append("\nSTRICT HISTORY RULE: For questions about what the user played on a specific day, week, month, or in their history/likes, ")
                    .append("answer ONLY from the \"History (...)\" or \"Account liked songs\" lists directly above, in their exact order. ")
                    .append("NEVER include or substitute songs from Smart downloads (Downloaded/Played/Only opened) or Memory.\n");
        }
        return out.toString();
    }

    @Nullable
    private static String detectExplicitTimeSlice(String lastMsg) {
        if (lastMsg.contains("last week") || lastMsg.contains("ගිය සතිය")) return "last_week";
        if (lastMsg.contains("this week") || lastMsg.contains("මේ සතිය") || lastMsg.contains("week") || lastMsg.contains("සතිය")) return "this_week";
        if (lastMsg.contains("yesterday") || lastMsg.contains("ඊයේ")) return "yesterday";
        if (lastMsg.contains("today") || lastMsg.contains("අද")) return "today";
        if (lastMsg.contains("month") || lastMsg.contains("මාස")) return "month";
        return null;
    }

    private static void addGenericFallback(String lastMsg, Set<String> wanted) {
        if (lastMsg.contains("liked") || lastMsg.contains("ලයික්")) wanted.add("liked");
        else if (lastMsg.contains("history") || lastMsg.contains("හිස්ට්‍රි")) {
            wanted.add("today");
            wanted.add("yesterday");
            wanted.add("this_week");
        }
    }

    private static boolean matchesWantedSection(HistorySection sec, Set<String> wanted) {
        if (wanted.contains(sec.key())) return true;
        String titleLower = sec.title().toLowerCase(Locale.ROOT);
        for (String w : wanted) {
            if (w.equals("month") && isMonthSection(sec.key())) return true;
            if (w.length() >= 4 && titleLower.contains(w.replace('_', ' '))) return true;
        }
        return false;
    }

    private static boolean isRecentWindow(String key) {
        return key.equals("today") || key.equals("yesterday")
                || key.equals("this_week") || key.equals("last_week") || key.equals("recent");
    }

    private static boolean isMonthSection(String key) {
        return key.matches("[a-z]+_20\\d\\d");
    }

    private static String extractLastUserMessage(String conversation) {
        String lower = conversation.toLowerCase(Locale.ROOT);
        int lastUser = lower.lastIndexOf("user:");
        return lastUser >= 0 ? lower.substring(lastUser) : lower;
    }

    @Nullable
    private static UserPlaylist findMentionedPlaylist(List<UserPlaylist> playlists, String playlistQuery, String lastMsg) {
        if (!playlistQuery.isEmpty()) {
            for (UserPlaylist pl : playlists) {
                if (pl.title().toLowerCase(Locale.ROOT).contains(playlistQuery)) return pl;
            }
        }
        for (UserPlaylist pl : playlists) {
            String titleLower = pl.title().toLowerCase(Locale.ROOT).trim();
            if (titleLower.length() >= 3 && lastMsg.contains(titleLower)) return pl;
        }
        return null;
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

    private static void appendTracks(StringBuilder out, String header, List<HistoryTrack> list, int max,
                                     Map<String, Track> songs, boolean isLikedList, boolean includeSectionLabel) {
        if (list.isEmpty()) return;
        boolean compact = list.size() > COMPACT_TAG_THRESHOLD && !includeSectionLabel;
        Set<String> sectionSeen = new LinkedHashSet<>();
        StringBuilder lines = new StringBuilder();
        int count = 0;

        for (HistoryTrack t : list) {
            if (count >= max) break;
            String dedupKey = includeSectionLabel ? (t.videoId() + '|' + t.section()) : t.videoId();
            if (!sectionSeen.add(dedupKey)) continue;

            songs.putIfAbsent(t.videoId(), new Track(t.title(), t.artist(), t.videoId()));
            lines.append("- [").append(t.videoId()).append("] ").append(t.label());
            if (includeSectionLabel) lines.append(" (").append(t.section()).append(')');

            if (compact) {
                SmartDownloadTrack sd = SmartDownloadsPatch.isPatchIncluded()
                        ? SmartDownloadsManager.getInstance().getTrack(t.videoId()) : null;
                if ((sd != null && sd.isCached) || OfflineVideoExporter.isExportable(t.videoId())) lines.append(" [dl]");
                if (isLikedList || (sd != null && sd.isLiked)) lines.append(" [liked]");
            } else {
                String tag = SmartDownloadsPatch.isPatchIncluded()
                        ? AskMusicSmartDownloads.getTag(t.videoId())
                        : (OfflineVideoExporter.isExportable(t.videoId()) ? " [downloaded=yes]" : "");
                if (isLikedList && !tag.contains("liked")) tag += " [liked]";
                lines.append(tag);
            }
            lines.append('\n');
            count++;
        }
        if (count > 0) out.append('\n').append(header).append(" (").append(count).append("):\n").append(lines);
    }
}
