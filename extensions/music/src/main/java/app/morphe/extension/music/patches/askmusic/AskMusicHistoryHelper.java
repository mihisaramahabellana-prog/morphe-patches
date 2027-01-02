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
import java.util.Calendar;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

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

    private static final int MAX_DAILY_OR_WEEKLY_TRACKS = 80;
    private static final int MAX_MULTI_SLICE_TRACKS = 45;
    private static final int MAX_MONTH_TRACKS = 60;
    private static final int MAX_PLAYLISTS = 30;
    private static final int MAX_PLAYLIST_TRACKS = 50;
    private static final int MAX_MATCHED_PLAYLISTS = 2;
    private static final int MAX_LIKED_LOOKUP = 60;
    private static final int MAX_SEARCH_MATCHES = 15;
    private static final int MAX_EXTRA_LIKED_MATCHES = 5;
    private static final int COMPACT_TAG_THRESHOLD = 15;

    private static final Set<String> SYSTEM_PLAYLIST_IDS = Set.of("LM", "SE");
    private static final Set<String> GENERIC_QUERIES = Set.of(
            "song", "songs", "track", "tracks", "list", "history", "music",
            "today", "yesterday", "week", "month", "liked", "playlist", "playlists"
    );
    private static final Set<String> GENERIC_PLAYLIST_WORDS = Set.of(
            "music", "song", "songs", "track", "tracks", "liked", "playlist", "playlists",
            "mix", "new", "old", "top", "all", "day", "play", "the", "you", "for", "and"
    );

    private static final Pattern USER_PREFIX = Pattern.compile("^user\\s*:\\s*", Pattern.CASE_INSENSITIVE);
    private static final Pattern LAST_WEEK_PATTERN = Pattern.compile(
            "\\blast\\s+week\\b|ගිය\\s*සතිය(?:ේ|ෙ|ක්)?|\\bgiya\\s+sathiy[ae]\\b",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern THIS_WEEK_PATTERN = Pattern.compile(
            "\\bthis\\s+week\\b|මේ\\s*සතිය(?:ේ|ෙ|ක්)?|\\bme\\s+sathiy[ae]\\b",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern WEEKLY_HABIT_PATTERN = Pattern.compile(
            "\\bweekly\\b|\\bhabits?\\b|\\btop\\s+artists?\\b|\\bmost\\s+played\\b|\\bfrequently\\s+played\\b|\\brepeats?\\b",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern BARE_WEEK_PATTERN = Pattern.compile(
            "\\bweek\\b|(?<![\\u0D80-\\u0DFF])සතිය(?:ේ|ෙ|ක්)?(?![\\u0D80-\\u0DFF])",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern YESTERDAY_PATTERN = Pattern.compile(
            "\\byesterday\\b|(?<![\\u0D80-\\u0DFF])ඊය[ේෙ](?:ත්)?(?![\\u0D80-\\u0DFF])|\\biye\\b",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern TODAY_PATTERN = Pattern.compile(
            "\\btoday\\b|(?<![\\u0D80-\\u0DFF])අද(?:ත්)?(?![\\u0D80-\\u0DFF])"
                    + "|\\bada\\s+(?:ahapu|sindu|songs?|music|history|play|listen|mama|man|monada)\\b",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern LAST_MONTH_PATTERN = Pattern.compile(
            "\\blast\\s+month\\b|ගිය\\s*මාස(?:ේ|ෙ|ය)?|\\bgiya\\s+mase\\b",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern THIS_MONTH_PATTERN = Pattern.compile(
            "\\bthis\\s+month\\b|මේ\\s*මාස(?:ේ|ෙ|ය)?|\\bme\\s+mase\\b",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern BARE_MONTH_PATTERN = Pattern.compile(
            "\\bmonth\\b|(?<![\\u0D80-\\u0DFF])මාස(?:ේ|ෙ|ය|යක්)?(?![\\u0D80-\\u0DFF])",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern LIKED_PATTERN = Pattern.compile(
            "\\bliked\\b|\\blikes\\b|\\b(?:songs?|tracks?|music)\\s+i\\s+like\\b|\\bfavou?rites?\\b|ලයික්|ප්‍රියතම",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern PLAYLIST_KEYWORD_PATTERN = Pattern.compile(
            "\\bplaylists?\\b|ප්ලේලිස්ට්",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern HISTORY_KEYWORD_PATTERN = Pattern.compile(
            "\\bhistory\\b|හිස්ට්‍රි",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern YEAR_TOKEN_PATTERN = Pattern.compile("\\b(20\\d\\d)\\b");
    private static final Pattern MONTH_YEAR_KEY_PATTERN = Pattern.compile("^([a-z]+)_(20\\d\\d)$");

    private record MonthSpec(String name, Pattern pattern) {
    }

    private static final List<MonthSpec> MONTH_SPECS = List.of(
            monthSpec("january", "jan", "ජනවාරි"),
            monthSpec("february", "feb", "පෙබරවාරි"),
            monthSpec("march", "mar", "මාර්තු"),
            monthSpec("april", "apr", "අප්‍රේල්"),
            // Guard English "may" to avoid false positives from modal verb "may".
            new MonthSpec("may", Pattern.compile(
                    "(?:\\b(?:in|from|during|of)\\s+may(?:\\s+20\\d\\d)?\\b"
                            + "|\\b20\\d\\d\\s+(?:may\\b|මැයි)"
                            + "|(?:\\bmay(?=\\s+20\\d\\d\\b)|මැයි)(?:\\s+20\\d\\d\\b)?)",
                    Pattern.CASE_INSENSITIVE)),
            monthSpec("june", "jun", "ජූනි|ජුනි"),
            monthSpec("july", "jul", "ජූලි|ජුලි"),
            monthSpec("august", "aug", "අගෝස්තු"),
            monthSpec("september", "sept?", "සැප්තැම්බර්"),
            monthSpec("october", "oct", "ඔක්තෝබර්"),
            monthSpec("november", "nov", "නොවැම්බර්"),
            monthSpec("december", "dec", "දෙසැම්බර්")
    );

    private static final Map<String, Integer> MONTH_INDEX_BY_NAME = Map.ofEntries(
            Map.entry("january", Calendar.JANUARY),
            Map.entry("february", Calendar.FEBRUARY),
            Map.entry("march", Calendar.MARCH),
            Map.entry("april", Calendar.APRIL),
            Map.entry("may", Calendar.MAY),
            Map.entry("june", Calendar.JUNE),
            Map.entry("july", Calendar.JULY),
            Map.entry("august", Calendar.AUGUST),
            Map.entry("september", Calendar.SEPTEMBER),
            Map.entry("october", Calendar.OCTOBER),
            Map.entry("november", Calendar.NOVEMBER),
            Map.entry("december", Calendar.DECEMBER)
    );

    private static MonthSpec monthSpec(String name, String abbr, String sinhala) {
        Pattern p = Pattern.compile(
                "(?:\\b20\\d\\d\\s+(?:" + name + "\\b|" + abbr + "\\b|" + sinhala + ")"
                        + "|(?:\\b" + name + "\\b|\\b" + abbr + "(?=\\s+20\\d\\d\\b)|" + sinhala + ")(?:\\s+20\\d\\d\\b)?)",
                Pattern.CASE_INSENSITIVE);
        return new MonthSpec(name, p);
    }

    private AskMusicHistoryHelper() {}

    static String getLookupSchemaHint() {
        return isReady() ? ", \"historySlices\": [], \"historyQuery\": \"\", \"playlistQuery\": \"\"" : "";
    }

    static String getLookupInstructions() {
        if (!isReady()) return "";
        String summary = AccountHistoryClient.getCachedHistorySectionSummary();
        String available = summary.isEmpty()
                ? "\"today\", \"yesterday\", \"this_week\", \"last_week\", \"this_month\", \"last_month\", \"<month_year>\""
                : summary;
        return "- historySlices: ONLY requested slice(s) from [" + available
                + ", \"liked\", \"weekly_habits\", \"playlists\"]; use \"weekly_habits\" for taste/recommendations/habits instead of full track lists.\n"
                + "- historyQuery: specific song/artist to search in history & likes, or \"\".\n"
                + "- playlistQuery: name of an existing user playlist to inspect, or \"\".\n";
    }

    private static boolean isReady() {
        return AccountHistoryClient.isAskMusicAdvancedEnabled() && AccountHistoryClient.isAuthenticated();
    }

    static String buildContextForChat(JSONObject lookup, Map<String, Track> songs, String conversation) {
        if (!isReady()) return "";

        String query = lookup.optString("historyQuery").trim().toLowerCase(Locale.ROOT);
        if (GENERIC_QUERIES.contains(query)) query = "";
        String playlistQuery = lookup.optString("playlistQuery").trim().toLowerCase(Locale.ROOT);
        String lastMsg = extractLastUserMessage(conversation);

        Calendar nowCal = Calendar.getInstance();
        String currentMonthKey = formatMonthYear(nowCal.get(Calendar.YEAR), nowCal.get(Calendar.MONTH));
        String currentMonthName = monthName(nowCal.get(Calendar.MONTH));
        int currentDay = nowCal.get(Calendar.DAY_OF_MONTH);
        Calendar prevCal = (Calendar) nowCal.clone();
        prevCal.add(Calendar.MONTH, -1);
        String prevMonthKey = formatMonthYear(prevCal.get(Calendar.YEAR), prevCal.get(Calendar.MONTH));

        Set<String> llmSlices = new LinkedHashSet<>();
        for (String raw : JsonUtils.strings(lookup.optJSONArray("historySlices"))) {
            String normalized = normalizeSliceKey(raw);
            if (!normalized.isEmpty()) llmSlices.add(normalized);
        }

        Set<String> explicitSlices = detectExplicitSlices(lastMsg, prevMonthKey);
        Set<String> wanted = new LinkedHashSet<>();
        if (!explicitSlices.isEmpty()) {
            wanted.addAll(explicitSlices);
            // Preserve complementary non-conflicting LLM signals.
            if (llmSlices.contains("weekly_habits")) wanted.add("weekly_habits");
            if (llmSlices.contains("liked")) wanted.add("liked");
            if (llmSlices.contains("playlists")) wanted.add("playlists");
        } else {
            wanted.addAll(llmSlices);
            if (wanted.isEmpty() && query.isEmpty()) {
                addGenericFallback(lastMsg, wanted);
            }
        }

        StringBuilder out = new StringBuilder();

        // Only fetch playlists when actually relevant (saves network & prompt tokens).
        boolean shouldCheckPlaylists = wanted.contains("playlists")
                || !playlistQuery.isEmpty()
                || PLAYLIST_KEYWORD_PATTERN.matcher(lastMsg).find();
        if (shouldCheckPlaylists) {
            appendPlaylistContext(out, wanted.contains("playlists"), playlistQuery, lastMsg, songs);
        }

        boolean wantLiked = wanted.contains("liked");
        boolean wantHabits = wanted.contains("weekly_habits");
        Set<String> historySliceTargets = new LinkedHashSet<>();
        for (String w : wanted) {
            if (!w.equals("liked") && !w.equals("playlists") && !w.equals("weekly_habits")) {
                historySliceTargets.add(w);
            }
        }
        boolean needHistory = !query.isEmpty() || wantHabits || !historySliceTargets.isEmpty();

        List<HistorySection> sections = needHistory ? AccountHistoryClient.getHistorySections(false) : List.of();
        int perSliceCap = historySliceTargets.size() >= 2 ? MAX_MULTI_SLICE_TRACKS : MAX_DAILY_OR_WEEKLY_TRACKS;

        // Expand history lazily ONLY for requested sections that may lie past the initial pages.
        if (!historySliceTargets.isEmpty() && !sections.isEmpty()) {
            for (String rawTarget : historySliceTargets) {
                String loadTarget = resolveLoadTarget(rawTarget, sections, prevMonthKey);
                if (loadTarget == null) continue;
                int cap = isMonthLikeTarget(loadTarget) ? MAX_MONTH_TRACKS : perSliceCap;
                if (shouldDeepLoadSection(sections, loadTarget, nowCal)) {
                    sections = AccountHistoryClient.ensureHistorySectionLoaded(loadTarget, cap);
                }
            }
        }

        // Fetch liked songs when requested or during a specific song/artist query.
        List<HistoryTrack> liked = (wantLiked || !query.isEmpty())
                ? AccountHistoryClient.getLikedSongs(MAX_LIKED_LOOKUP, false) : List.of();
        Set<String> likedIds = new HashSet<>(Math.max(16, liked.size() * 2));
        for (HistoryTrack t : liked) {
            likedIds.add(t.videoId());
        }

        boolean appendedHabits = false;
        if (wantHabits) {
            String habits = AccountHistoryClient.buildWeeklyHabitSummary(sections, 6, 10);
            if (!habits.isEmpty()) {
                out.append('\n').append(habits);
                appendedHabits = true;
            }
        }

        boolean appendedHistory = false;
        if (!historySliceTargets.isEmpty()) {
            appendedHistory = appendHistorySlices(
                    out, sections, historySliceTargets, perSliceCap,
                    currentMonthKey, currentMonthName, currentDay, prevMonthKey,
                    songs, likedIds);
            if (!appendedHistory && query.isEmpty()) {
                out.append("\nHistory requested: no tracks found for ").append(historySliceTargets)
                        .append(". Available: [").append(formatAvailableSections(sections))
                        .append("] debug=").append(AccountHistoryClient.getLastHistoryDebug()).append('\n');
            }
        } else if (wantHabits && !appendedHabits && query.isEmpty()) {
            out.append("\nHistory requested: no recent tracks available for weekly habits. Available: [")
                    .append(formatAvailableSections(sections))
                    .append("] debug=").append(AccountHistoryClient.getLastHistoryDebug()).append('\n');
        }

        if (wantLiked) {
            appendTracks(out, "Account liked songs", liked, MAX_LIKED_LOOKUP, songs, likedIds, true, false);
        }

        boolean appendedQueryMatches = false;
        if (!query.isEmpty()) {
            List<HistoryTrack> matches = new ArrayList<>(AccountHistoryClient.searchHistoryDeep(query, MAX_SEARCH_MATCHES));
            Set<String> matchedVideoIds = new HashSet<>(Math.max(16, matches.size() * 2));
            for (HistoryTrack t : matches) {
                matchedVideoIds.add(t.videoId());
            }
            int addedLiked = 0;
            for (HistoryTrack t : liked) {
                if (addedLiked >= MAX_EXTRA_LIKED_MATCHES) break;
                if (!matchedVideoIds.contains(t.videoId())
                        && (t.title() + ' ' + t.artist()).toLowerCase(Locale.ROOT).contains(query)) {
                    matches.add(t);
                    matchedVideoIds.add(t.videoId());
                    addedLiked++;
                }
            }
            if (!matches.isEmpty()) {
                appendTracks(out, "History & likes matches for \"" + query + '"',
                        matches, MAX_SEARCH_MATCHES + MAX_EXTRA_LIKED_MATCHES, songs, likedIds, false, true);
                appendedQueryMatches = true;
            } else {
                out.append("\nHistory & likes matches for \"").append(query).append("\": none found.\n");
            }
        }

        if (needHistory || wantLiked) {
            appendStrictRule(out, !historySliceTargets.isEmpty(), wantLiked, appendedHabits, !query.isEmpty() || appendedQueryMatches);
        }
        return out.toString();
    }

    private static void appendPlaylistContext(StringBuilder out, boolean showAllPlaylists,
                                              String playlistQuery, String lastMsg,
                                              Map<String, Track> songs) {
        List<UserPlaylist> playlists = AccountHistoryClient.getUserPlaylists(MAX_PLAYLISTS, false);
        if (playlists.isEmpty()) return;

        List<UserPlaylist> matched = findMentionedPlaylists(playlists, playlistQuery, lastMsg);
        if (showAllPlaylists || matched.isEmpty()) {
            out.append("\nUser YouTube Music playlists:\n");
            for (UserPlaylist pl : playlists) {
                out.append("- [playlistId: ").append(pl.playlistId()).append("] ").append(pl.title());
                if (!pl.subtitle().isEmpty()) out.append(" (").append(pl.subtitle()).append(')');
                out.append('\n');
            }
        }

        int trackCap = matched.size() > 1 ? 30 : MAX_PLAYLIST_TRACKS;
        for (UserPlaylist pl : matched) {
            String header = "Tracks in \"" + pl.title() + "\" [playlistId: " + pl.playlistId() + "]";
            appendTracks(out, header,
                    AccountHistoryClient.getPlaylistTracks(pl.playlistId(), trackCap),
                    trackCap, songs, Set.of(), false, false);
        }
    }

    private static boolean appendHistorySlices(StringBuilder out, List<HistorySection> sections,
                                               Set<String> targets, int perSliceCap,
                                               String currentMonthKey, String currentMonthName, int currentDay,
                                               String prevMonthKey,
                                               Map<String, Track> songs, Set<String> likedIds) {
        if (sections.isEmpty()) return false;

        Set<String> emittedKeys = new HashSet<>();
        boolean appendedAny = false;
        boolean needCurrentMonthFallback = false;

        for (String target : targets) {
            if ("month".equals(target)) {
                // Token optimization: emit only the most recent month section for generic "month" queries.
                List<String> otherMonths = new ArrayList<>();
                boolean emittedOne = false;
                for (HistorySection sec : sections) {
                    if (!AccountHistoryClient.isMonthSectionKey(sec.key())) continue;
                    if (!emittedOne) {
                        if (emittedKeys.add(sec.key())) {
                            appendTracks(out, "History (" + sec.title() + ")", sec.tracks(),
                                    MAX_MONTH_TRACKS, songs, likedIds, false, false);
                            appendedAny = true;
                        }
                        emittedOne = true;
                    } else {
                        otherMonths.add(sec.key());
                    }
                }
                if (!otherMonths.isEmpty()) {
                    out.append("Other available months: ").append(String.join(", ", otherMonths)).append('\n');
                }
                continue;
            }

            if ("this_month".equals(target)) {
                boolean matched = appendMatchingSections(out, sections,
                        sec -> sec.key().equals("this_month")
                                || sec.key().equals(currentMonthKey)
                                || sec.key().equals(currentMonthName),
                        MAX_MONTH_TRACKS, false, emittedKeys, songs, likedIds);
                if (matched) {
                    appendedAny = true;
                } else {
                    needCurrentMonthFallback = true;
                }
                continue;
            }

            if ("last_month".equals(target)) {
                boolean matched = appendMatchingSections(out, sections,
                        sec -> sec.key().equals("last_month")
                                || AccountHistoryClient.sectionKeyMatches(sec.key(), prevMonthKey),
                        MAX_MONTH_TRACKS, false, emittedKeys, songs, likedIds);
                if (matched) appendedAny = true;
                continue;
            }

            int cap = isRecentWindow(target) ? perSliceCap : MAX_MONTH_TRACKS;
            // For bare month names like "december", emit only the most recent matching year to save tokens.
            boolean firstMatchOnly = MONTH_INDEX_BY_NAME.containsKey(target);
            boolean matched = appendMatchingSections(out, sections,
                    sec -> matchesWantedSection(sec, target),
                    cap, firstMatchOnly, emittedKeys, songs, likedIds);
            if (matched) appendedAny = true;
        }

        // Early in a calendar month, YouTube keeps current-month plays under Today/Yesterday/This week.
        if (needCurrentMonthFallback) {
            Set<String> fallbackKeys = new LinkedHashSet<>();
            fallbackKeys.add("today");
            if (currentDay >= 2) fallbackKeys.add("yesterday");
            if (currentDay >= 7) fallbackKeys.add("this_week");
            if (currentDay >= 14) fallbackKeys.add("last_week");

            boolean matched = appendMatchingSections(out, sections,
                    sec -> fallbackKeys.contains(sec.key()),
                    perSliceCap, false, emittedKeys, songs, likedIds);
            if (matched) {
                out.append("(Current month plays shown from recent history sections.)\n");
                appendedAny = true;
            }
        }
        return appendedAny;
    }

    private interface SectionPredicate {
        boolean test(HistorySection section);
    }

    private static boolean appendMatchingSections(StringBuilder out, List<HistorySection> sections,
                                                  SectionPredicate predicate, int maxTracks,
                                                  boolean firstMatchOnly,
                                                  Set<String> emittedKeys,
                                                  Map<String, Track> songs, Set<String> likedIds) {
        boolean matched = false;
        for (HistorySection sec : sections) {
            if (!predicate.test(sec)) continue;
            matched = true;
            if (emittedKeys.add(sec.key())) {
                appendTracks(out, "History (" + sec.title() + ")", sec.tracks(),
                        maxTracks, songs, likedIds, false, false);
            }
            if (firstMatchOnly) break;
        }
        return matched;
    }

    private static void appendStrictRule(StringBuilder out, boolean hasHistorySlices,
                                         boolean hasLiked, boolean hasHabits, boolean hasQueryMatches) {
        List<String> sources = new ArrayList<>();
        if (hasHistorySlices) sources.add("\"History (...)\"");
        if (hasLiked) sources.add("\"Account liked songs\"");
        if (hasQueryMatches) sources.add("\"History & likes matches for ...\"");
        if (hasHabits) sources.add("\"Weekly top artists / frequently played\"");
        if (sources.isEmpty()) return;

        out.append("\nSTRICT HISTORY RULE: For questions about played songs, dates, history, or likes, ")
                .append("answer ONLY from ").append(String.join(", ", sources))
                .append(" directly above, keeping their exact order. ")
                .append("NEVER substitute tracks from Smart downloads or Memory.\n");
    }

    private static Set<String> detectExplicitSlices(String lastMsg, String prevMonthKey) {
        Set<String> slices = new LinkedHashSet<>();

        boolean hasLastWeek = LAST_WEEK_PATTERN.matcher(lastMsg).find();
        boolean hasThisWeek = THIS_WEEK_PATTERN.matcher(lastMsg).find();
        boolean hasHabits = WEEKLY_HABIT_PATTERN.matcher(lastMsg).find();

        if (hasLastWeek) slices.add("last_week");
        if (hasThisWeek) slices.add("this_week");
        if (hasHabits) slices.add("weekly_habits");
        if (!hasLastWeek && !hasThisWeek && !hasHabits && BARE_WEEK_PATTERN.matcher(lastMsg).find()) {
            slices.add("this_week");
        }
        if (YESTERDAY_PATTERN.matcher(lastMsg).find()) slices.add("yesterday");
        if (TODAY_PATTERN.matcher(lastMsg).find()) slices.add("today");

        boolean hasSpecificMonth = detectExplicitMonths(lastMsg, slices);
        boolean hasLastMonth = LAST_MONTH_PATTERN.matcher(lastMsg).find();
        boolean hasThisMonth = THIS_MONTH_PATTERN.matcher(lastMsg).find();

        if (hasLastMonth) slices.add(hasSpecificMonth ? prevMonthKey : "last_month");
        if (hasThisMonth) slices.add("this_month");
        if (!hasSpecificMonth && !hasLastMonth && !hasThisMonth && BARE_MONTH_PATTERN.matcher(lastMsg).find()) {
            slices.add("month");
        }

        if (LIKED_PATTERN.matcher(lastMsg).find()) slices.add("liked");
        return slices;
    }

    private static boolean detectExplicitMonths(String lastMsg, Set<String> slices) {
        boolean foundAny = false;
        for (MonthSpec spec : MONTH_SPECS) {
            Matcher m = spec.pattern().matcher(lastMsg);
            if (!m.find()) continue;
            Matcher ym = YEAR_TOKEN_PATTERN.matcher(m.group());
            String key = ym.find() ? spec.name() + "_" + ym.group(1) : spec.name();
            slices.add(key);
            foundAny = true;
        }
        return foundAny;
    }

    private static void addGenericFallback(String lastMsg, Set<String> wanted) {
        if (LIKED_PATTERN.matcher(lastMsg).find()) {
            wanted.add("liked");
        } else if (HISTORY_KEYWORD_PATTERN.matcher(lastMsg).find()) {
            wanted.add("today");
            wanted.add("yesterday");
            wanted.add("this_week");
        }
    }

    @Nullable
    private static String resolveLoadTarget(String rawTarget, List<HistorySection> sections, String prevMonthKey) {
        if ("this_month".equals(rawTarget)) {
            // Do not deep-paginate for the current month; if present it is at the top of history.
            return null;
        }
        if ("last_month".equals(rawTarget)) {
            for (HistorySection sec : sections) {
                if ("last_month".equals(sec.key())) return "last_month";
            }
            return prevMonthKey;
        }
        return rawTarget;
    }

    private static boolean shouldDeepLoadSection(List<HistorySection> sections, String targetKey, Calendar nowCal) {
        if (sections.isEmpty()) return false;
        // If already present, let AccountHistoryClient decide whether its tail might be cut off.
        for (HistorySection sec : sections) {
            if (AccountHistoryClient.sectionKeyMatches(sec.key(), targetKey)) return true;
        }
        int targetRank = sectionOrderRank(targetKey, nowCal);
        if (targetRank == Integer.MAX_VALUE) return true;

        int oldestSeenRank = Integer.MIN_VALUE;
        for (HistorySection sec : sections) {
            int rank = sectionOrderRank(sec.key(), nowCal);
            if (rank != Integer.MAX_VALUE && rank > oldestSeenRank) {
                oldestSeenRank = rank;
            }
        }
        // Only paginate deeper if we have NOT already passed targetKey chronologically.
        return oldestSeenRank == Integer.MIN_VALUE || oldestSeenRank < targetRank;
    }

    private static int sectionOrderRank(String key, Calendar nowCal) {
        if ("today".equals(key)) return 1;
        if ("yesterday".equals(key)) return 2;
        if ("this_week".equals(key)) return 3;
        if ("last_week".equals(key)) return 4;
        if ("this_month".equals(key)) return 5;
        if ("month".equals(key)) return 10;

        Matcher ym = MONTH_YEAR_KEY_PATTERN.matcher(key);
        if (ym.matches()) {
            Integer monthIdx = MONTH_INDEX_BY_NAME.get(ym.group(1));
            if (monthIdx != null) {
                int year = Integer.parseInt(ym.group(2));
                return 100_000 - (year * 12 + monthIdx);
            }
        }
        Integer bareMonthIdx = MONTH_INDEX_BY_NAME.get(key);
        if (bareMonthIdx != null) {
            int currYear = nowCal.get(Calendar.YEAR);
            int currMonth = nowCal.get(Calendar.MONTH);
            int inferredYear = bareMonthIdx > currMonth ? currYear - 1 : currYear;
            return 100_000 - (inferredYear * 12 + bareMonthIdx);
        }
        return Integer.MAX_VALUE;
    }

    private static boolean matchesWantedSection(HistorySection sec, String target) {
        if (AccountHistoryClient.sectionKeyMatches(sec.key(), target)) return true;
        String titleLower = sec.title().toLowerCase(Locale.ROOT);
        return target.length() >= 4 && titleLower.contains(target.replace('_', ' '));
    }

    private static boolean isRecentWindow(String key) {
        return key.equals("today") || key.equals("yesterday")
                || key.equals("this_week") || key.equals("last_week") || key.equals("recent");
    }

    private static boolean isMonthLikeTarget(String key) {
        return key.equals("month") || key.equals("this_month") || key.equals("last_month")
                || AccountHistoryClient.isMonthSectionKey(key);
    }

    private static String normalizeSliceKey(String raw) {
        String s = raw.trim().toLowerCase(Locale.ROOT);
        if (s.isEmpty()) return "";
        if (s.equals("liked songs") || s.equals("liked music") || s.equals("likes")) return "liked";
        if (s.equals("playlist") || s.equals("my playlists")) return "playlists";
        if (s.equals("weekly") || s.equals("habits") || s.equals("weekly habit")
                || s.equals("top artists")) {
            return "weekly_habits";
        }
        return s.replaceAll("[^a-z0-9]+", "_").replaceAll("^_|_$", "");
    }

    private static String formatMonthYear(int year, int calendarMonth) {
        return monthName(calendarMonth) + "_" + year;
    }

    private static String monthName(int calendarMonth) {
        for (var e : MONTH_INDEX_BY_NAME.entrySet()) {
            if (e.getValue() == calendarMonth) return e.getKey();
        }
        return "january";
    }

    private static String formatAvailableSections(List<HistorySection> sections) {
        StringBuilder avail = new StringBuilder();
        for (HistorySection sec : sections) {
            if (avail.length() > 0) avail.append(", ");
            avail.append(sec.key()).append('(').append(sec.tracks().size()).append(')');
        }
        return avail.toString();
    }

    private static String extractLastUserMessage(String conversation) {
        String lower = conversation.toLowerCase(Locale.ROOT);
        int idx = lower.lastIndexOf("\nuser:");
        String segment;
        if (idx >= 0) {
            segment = lower.substring(idx + 1);
        } else if (lower.startsWith("user:")) {
            segment = lower;
        } else {
            return lower;
        }
        return USER_PREFIX.matcher(segment).replaceFirst("").trim();
    }

    private static List<UserPlaylist> findMentionedPlaylists(List<UserPlaylist> playlists,
                                                             String playlistQuery,
                                                             String lastMsg) {
        List<UserPlaylist> matched = new ArrayList<>();
        Set<String> seenIds = new HashSet<>();

        if (!playlistQuery.isEmpty()) {
            for (UserPlaylist pl : playlists) {
                if (pl.title().toLowerCase(Locale.ROOT).trim().equals(playlistQuery)
                        && seenIds.add(pl.playlistId())) {
                    matched.add(pl);
                    if (matched.size() >= MAX_MATCHED_PLAYLISTS) return matched;
                }
            }
            for (UserPlaylist pl : playlists) {
                if (pl.title().toLowerCase(Locale.ROOT).contains(playlistQuery)
                        && seenIds.add(pl.playlistId())) {
                    matched.add(pl);
                    if (matched.size() >= MAX_MATCHED_PLAYLISTS) return matched;
                }
            }
            if (!matched.isEmpty()) return matched;
        }

        for (UserPlaylist pl : playlists) {
            String titleLower = pl.title().toLowerCase(Locale.ROOT).trim();
            if (titleLower.length() < 3 || GENERIC_PLAYLIST_WORDS.contains(titleLower)) continue;
            if (containsWithWordBoundary(lastMsg, titleLower) && seenIds.add(pl.playlistId())) {
                matched.add(pl);
                if (matched.size() >= MAX_MATCHED_PLAYLISTS) return matched;
            }
        }
        return matched;
    }

    private static boolean containsWithWordBoundary(String text, String needle) {
        int from = 0;
        while (true) {
            int idx = text.indexOf(needle, from);
            if (idx < 0) return false;
            boolean startOk = idx == 0 || !isWordChar(text.charAt(idx - 1));
            int end = idx + needle.length();
            boolean endOk = end == text.length() || !isWordChar(text.charAt(end));
            if (startOk && endOk) return true;
            from = idx + 1;
        }
    }

    private static boolean isWordChar(char c) {
        return Character.isLetterOrDigit(c) || (c >= '\u0D80' && c <= '\u0DFF');
    }

    static void addToExistingPlaylist(@Nullable JSONObject action, List<Track> tracks, @Nullable Track playing) {
        if (action == null || !AccountHistoryClient.isAuthenticated()) return;
        String playlistId = action.optString("playlistId").trim();
        String rawId = playlistId.startsWith("VL") ? playlistId.substring(2) : playlistId;
        if (rawId.isEmpty() || SYSTEM_PLAYLIST_IDS.contains(rawId)) {
            Utils.showToastLong(str("morphe_music_ask_music_not_found"));
            return;
        }

        List<String> requestedIds = JsonUtils.strings(action.optJSONArray("videoIds"));
        Utils.runOnBackgroundThread(() -> {
            try {
                Set<String> ids = new LinkedHashSet<>();
                for (String id : requestedIds) {
                    if (id != null) {
                        String trimmed = id.trim();
                        if (!trimmed.isEmpty()) ids.add(trimmed);
                    }
                }
                if (ids.isEmpty()) {
                    for (Track t : tracks) {
                        String vid = AskMusicPlaylists.videoId(t);
                        if (vid != null && !vid.isEmpty()) ids.add(vid);
                    }
                }
                if (ids.isEmpty() && playing != null && !playing.videoId().isEmpty()) {
                    ids.add(playing.videoId());
                }
                if (ids.isEmpty()) {
                    Utils.showToastLong(str("morphe_music_ask_music_not_found"));
                    return;
                }
                AccountHistoryClient.addVideosToPlaylist(rawId, new ArrayList<>(ids));
                Utils.showToastLong(str("morphe_music_ask_music_synced"));
            } catch (Exception ex) {
                Logger.printInfo(() -> "Could not add tracks to playlist", ex);
                String msg = ex.getMessage() != null ? ex.getMessage() : ex.getClass().getSimpleName();
                Utils.showToastLong(str("morphe_music_ask_music_sync_failed", msg));
            }
        });
    }

    private static void appendTracks(StringBuilder out, String header, List<HistoryTrack> list, int max,
                                     Map<String, Track> songs, Set<String> likedIds,
                                     boolean isLikedList, boolean includeSectionLabel) {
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
            boolean isLiked = isLikedList || likedIds.contains(t.videoId());

            lines.append("- [").append(t.videoId()).append("] ").append(t.label());
            if (includeSectionLabel) lines.append(" (").append(t.section()).append(')');

            if (compact) {
                SmartDownloadTrack sd = SmartDownloadsPatch.isPatchIncluded()
                        ? SmartDownloadsManager.getInstance().getTrack(t.videoId()) : null;
                if ((sd != null && sd.isCached) || OfflineVideoExporter.isExportable(t.videoId())) {
                    lines.append(" [dl]");
                }
                if (isLiked || (sd != null && sd.isLiked)) {
                    lines.append(" [liked]");
                }
            } else {
                String tag = SmartDownloadsPatch.isPatchIncluded()
                        ? AskMusicSmartDownloads.getTag(t.videoId())
                        : (OfflineVideoExporter.isExportable(t.videoId()) ? " [downloaded=yes]" : "");
                if (isLiked) {
                    tag = ensureLikedTag(tag);
                }
                lines.append(tag);
            }
            lines.append('\n');
            count++;
        }
        if (count > 0) out.append('\n').append(header).append(" (").append(count).append("):\n").append(lines);
    }

    private static String ensureLikedTag(String tag) {
        String normalized = tag
                .replace("liked=no", "liked=yes")
                .replace("liked=false", "liked=true");
        if (normalized.contains("[liked]") || normalized.contains("liked=yes") || normalized.contains("liked=true")) {
            return normalized;
        }
        return normalized + " [liked]";
    }
}
