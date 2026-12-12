package app.morphe.extension.music.patches.askmusic;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class AskMusicModels {

    private AskMusicModels() {}

    public static final class TrackItem {
        public final String title;
        public final String artist;
        public final String searchQuery;
        public final String reason;
        public volatile String videoId;

        public TrackItem(String title, String artist, String searchQuery, String reason, @Nullable String videoId) {
            this.title = title == null ? "" : title.trim();
            this.artist = artist == null ? "" : artist.trim();
            this.searchQuery = (searchQuery == null || searchQuery.trim().isEmpty())
                    ? (this.title + " " + this.artist).trim() : searchQuery.trim();
            this.reason = reason == null ? "" : reason.trim();
            this.videoId = videoId == null ? "" : videoId.trim();
        }

        public JSONObject toJson() {
            JSONObject obj = new JSONObject();
            try {
                obj.put("title", title);
                obj.put("artist", artist);
                obj.put("searchQuery", searchQuery);
                obj.put("reason", reason);
                obj.put("videoId", videoId);
            } catch (Exception ignored) {}
            return obj;
        }

        @Nullable
        public static TrackItem fromJson(@Nullable JSONObject obj) {
            if (obj == null) return null;
            String t = obj.optString("title", "").trim();
            if (t.isEmpty()) return null;
            return new TrackItem(
                    t,
                    obj.optString("artist", ""),
                    obj.optString("searchQuery", ""),
                    obj.optString("reason", ""),
                    obj.optString("videoId", "")
            );
        }
    }

    public static final class PlaylistData {
        public final String title;
        public final String description;
        public final String accentColorHex;
        public final List<TrackItem> tracks;

        public PlaylistData(String title, String description, String accentColorHex, List<TrackItem> tracks) {
            this.title = (title == null || title.trim().isEmpty()) ? "Ask Music Mix" : title.trim();
            this.description = description == null ? "" : description.trim();
            this.accentColorHex = (accentColorHex == null || accentColorHex.trim().isEmpty())
                    ? "#A855F7" : accentColorHex.trim();
            this.tracks = tracks == null ? Collections.emptyList() : Collections.unmodifiableList(new ArrayList<>(tracks));
        }

        public JSONObject toJson() {
            JSONObject obj = new JSONObject();
            try {
                obj.put("title", title);
                obj.put("description", description);
                obj.put("accentColorHex", accentColorHex);
                JSONArray arr = new JSONArray();
                for (TrackItem t : tracks) arr.put(t.toJson());
                obj.put("tracks", arr);
            } catch (Exception ignored) {}
            return obj;
        }

        @Nullable
        public static PlaylistData fromJson(@Nullable JSONObject obj) {
            if (obj == null) return null;
            JSONArray arr = obj.optJSONArray("tracks");
            List<TrackItem> list = new ArrayList<>();
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    TrackItem item = TrackItem.fromJson(arr.optJSONObject(i));
                    if (item != null) list.add(item);
                }
            }
            if (list.isEmpty()) return null;
            return new PlaylistData(
                    obj.optString("title", "Ask Music Mix"),
                    obj.optString("description", ""),
                    obj.optString("accentColorHex", "#A855F7"),
                    list
            );
        }
    }

    public static final class LyricsCardData {
        public final String title;
        public final String artist;
        public final String provider;
        public final String lyricsText;
        public final String meaningText;
        public final String videoId;
        public final boolean showMeaningFirst;

        public LyricsCardData(String title, String artist, String provider, String lyricsText,
                              String meaningText, @Nullable String videoId, boolean showMeaningFirst) {
            this.title = title == null ? "" : title.trim();
            this.artist = artist == null ? "" : artist.trim();
            this.provider = (provider == null || provider.trim().isEmpty()) ? "LRCLIB" : provider.trim();
            this.lyricsText = lyricsText == null ? "" : lyricsText.trim();
            this.meaningText = meaningText == null ? "" : meaningText.trim();
            this.videoId = videoId == null ? "" : videoId.trim();
            this.showMeaningFirst = showMeaningFirst;
        }

        public JSONObject toJson() {
            JSONObject obj = new JSONObject();
            try {
                obj.put("title", title);
                obj.put("artist", artist);
                obj.put("provider", provider);
                obj.put("lyricsText", lyricsText);
                obj.put("meaningText", meaningText);
                obj.put("videoId", videoId);
                obj.put("showMeaningFirst", showMeaningFirst);
            } catch (Exception ignored) {}
            return obj;
        }

        @Nullable
        public static LyricsCardData fromJson(@Nullable JSONObject obj) {
            if (obj == null) return null;
            String l = obj.optString("lyricsText", "").trim();
            String m = obj.optString("meaningText", "").trim();
            if (l.isEmpty() && m.isEmpty()) return null;
            return new LyricsCardData(
                    obj.optString("title", ""),
                    obj.optString("artist", ""),
                    obj.optString("provider", "LRCLIB"),
                    l,
                    m,
                    obj.optString("videoId", ""),
                    obj.optBoolean("showMeaningFirst", false)
            );
        }
    }

    public static final class ClarifyQuestion {
        public final String question;
        public final List<String> options;

        public ClarifyQuestion(String question, List<String> options) {
            this.question = question == null ? "" : question.trim();
            this.options = options == null ? Collections.emptyList() : Collections.unmodifiableList(new ArrayList<>(options));
        }
    }

    public static final class ChatTurn {
        public final String role; // "user" or "model"
        public final String text;
        @Nullable public final String imageBase64;

        public ChatTurn(String role, String text, @Nullable String imageBase64) {
            this.role = role;
            this.text = text == null ? "" : text;
            this.imageBase64 = imageBase64;
        }
    }

    public static final class AgentReply {
        public final String assistantMessage;
        public final String responseMode; // "chat" | "single_track" | "playlist" | "clarify"
        @Nullable public final PlaylistData playlist;
        @Nullable public final TrackItem singleTrack;
        @Nullable public final LyricsCardData lyricsCard;
        public final List<ClarifyQuestion> clarifyQuestions;
        public final String memoryToSave;
        public final String rawModelJson;

        public AgentReply(String assistantMessage,
                          String responseMode,
                          @Nullable PlaylistData playlist,
                          @Nullable TrackItem singleTrack,
                          @Nullable LyricsCardData lyricsCard,
                          List<ClarifyQuestion> clarifyQuestions,
                          String memoryToSave,
                          String rawModelJson) {
            this.assistantMessage = assistantMessage == null ? "" : assistantMessage.trim();
            this.responseMode = responseMode == null ? "chat" : responseMode;
            this.playlist = playlist;
            this.singleTrack = singleTrack;
            this.lyricsCard = lyricsCard;
            this.clarifyQuestions = clarifyQuestions == null
                    ? Collections.emptyList()
                    : Collections.unmodifiableList(new ArrayList<>(clarifyQuestions));
            this.memoryToSave = memoryToSave == null ? "" : memoryToSave.trim();
            this.rawModelJson = rawModelJson == null ? "" : rawModelJson;
        }
    }
}
