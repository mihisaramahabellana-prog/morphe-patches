package app.morphe.extension.music.patches.askmusic;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import app.morphe.extension.shared.Logger;

public final class AskMusicMemoryStore {

    private static final int MAX_MEMORIES = 40;
    private static final int MAX_SESSIONS = 25;
    private static final int MAX_PLAYLISTS = 40;

    private final File memoryFile;
    private final File sessionsFile;
    private final File playlistsFile;
    private final File filesDir;

    public static final class SavedTurn {
        public final String role;
        public final String displayText;
        public final String modelRawJson;
        @Nullable public final AskMusicModels.PlaylistData playlist;
        @Nullable public final AskMusicModels.TrackItem singleTrack;
        @Nullable public final AskMusicModels.LyricsCardData lyricsCard;

        public SavedTurn(String role, String displayText, String modelRawJson,
                         @Nullable AskMusicModels.PlaylistData playlist,
                         @Nullable AskMusicModels.TrackItem singleTrack,
                         @Nullable AskMusicModels.LyricsCardData lyricsCard) {
            this.role = role;
            this.displayText = displayText == null ? "" : displayText;
            this.modelRawJson = modelRawJson == null ? "" : modelRawJson;
            this.playlist = playlist;
            this.singleTrack = singleTrack;
            this.lyricsCard = lyricsCard;
        }

        JSONObject toJson() {
            JSONObject obj = new JSONObject();
            try {
                obj.put("role", role);
                obj.put("displayText", displayText);
                obj.put("modelRawJson", modelRawJson);
                if (playlist != null) obj.put("playlist", playlist.toJson());
                if (singleTrack != null) obj.put("singleTrack", singleTrack.toJson());
                if (lyricsCard != null) obj.put("lyricsCard", lyricsCard.toJson());
            } catch (Exception ignored) {}
            return obj;
        }

        static SavedTurn fromJson(JSONObject obj) {
            return new SavedTurn(
                    obj.optString("role", "user"),
                    obj.optString("displayText", ""),
                    obj.optString("modelRawJson", ""),
                    AskMusicModels.PlaylistData.fromJson(obj.optJSONObject("playlist")),
                    AskMusicModels.TrackItem.fromJson(obj.optJSONObject("singleTrack")),
                    AskMusicModels.LyricsCardData.fromJson(obj.optJSONObject("lyricsCard"))
            );
        }
    }

    public static final class ChatSessionRecord {
        public final String id;
        public final String title;
        public final long updatedAt;
        public final List<SavedTurn> turns;

        public ChatSessionRecord(String id, String title, long updatedAt, List<SavedTurn> turns) {
            this.id = id;
            this.title = title;
            this.updatedAt = updatedAt;
            this.turns = turns;
        }
    }

    public static final class SavedPlaylistRecord {
        public final String id;
        public final long savedAt;
        public final AskMusicModels.PlaylistData plan;

        public SavedPlaylistRecord(String id, long savedAt, AskMusicModels.PlaylistData plan) {
            this.id = id;
            this.savedAt = savedAt;
            this.plan = plan;
        }
    }

    public AskMusicMemoryStore(File filesDir) {
        this.filesDir = filesDir;
        File dir = new File(filesDir, "AskMusic");
        if (!dir.exists()) // noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
        this.memoryFile = new File(dir, "personal_memory.json");
        this.sessionsFile = new File(dir, "chat_sessions.json");
        this.playlistsFile = new File(dir, "saved_playlists.json");
    }

    // -------------------------------------------------------------------------
    // Personal Memory
    // -------------------------------------------------------------------------

    public synchronized List<String> getMemories() {
        List<String> out = new ArrayList<>();
        String raw = readFile(memoryFile);
        if (raw.isEmpty()) return out;
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                String s = arr.optString(i, "").trim();
                if (!s.isEmpty()) out.add(s);
            }
        } catch (Exception ignored) {}
        return out;
    }

    public synchronized void addMemory(String note) {
        if (note == null || note.trim().isEmpty()) return;
        String clean = note.trim();
        List<String> current = getMemories();
        for (String existing : current) {
            if (existing.equalsIgnoreCase(clean)) return;
        }
        current.add(0, clean);
        while (current.size() > MAX_MEMORIES) {
            current.remove(current.size() - 1);
        }
        saveMemories(current);
    }

    public synchronized void removeMemoryAt(int index) {
        List<String> current = getMemories();
        if (index >= 0 && index < current.size()) {
            current.remove(index);
            saveMemories(current);
        }
    }

    public synchronized void clearMemories() {
        saveMemories(Collections.emptyList());
    }

    private void saveMemories(List<String> memories) {
        JSONArray arr = new JSONArray();
        for (String m : memories) arr.put(m);
        writeFile(memoryFile, arr.toString());
    }

    public String buildMemoryPromptBlock() {
        List<String> list = getMemories();
        String smartTaste = readSmartDownloadsTasteHint();
        if (list.isEmpty() && smartTaste.isEmpty()) return "";

        StringBuilder sb = new StringBuilder();
        for (String m : list) {
            sb.append("- ").append(m).append("\n");
        }
        if (!smartTaste.isEmpty()) {
            sb.append("Top Local Cached/Pinned Tracks: ").append(smartTaste).append("\n");
        }
        return sb.toString().trim();
    }

    /**
     * Safely reads pinned/frequently played tracks from Morphe SmartDownloads/index.json if present.
     */
    private String readSmartDownloadsTasteHint() {
        try {
            File indexFile = new File(new File(filesDir, "SmartDownloads"), "index.json");
            if (!indexFile.exists() || !indexFile.isFile()) return "";
            String raw = readFile(indexFile);
            if (raw.isEmpty()) return "";

            List<String> items = new ArrayList<>();
            if (raw.trim().startsWith("[")) {
                JSONArray arr = new JSONArray(raw);
                for (int i = 0; i < Math.min(8, arr.length()); i++) {
                    String label = extractSmartDownloadLabel(arr.optJSONObject(i));
                    if (!label.isEmpty()) items.add(label);
                }
            } else {
                JSONObject root = new JSONObject(raw);
                JSONArray entries = root.optJSONArray("entries");
                if (entries == null) entries = root.optJSONArray("tracks");
                if (entries == null) entries = root.optJSONArray("songs");
                if (entries != null) {
                    for (int i = 0; i < Math.min(8, entries.length()); i++) {
                        String label = extractSmartDownloadLabel(entries.optJSONObject(i));
                        if (!label.isEmpty()) items.add(label);
                    }
                } else {
                    Iterator<String> keys = root.keys();
                    while (keys.hasNext() && items.size() < 8) {
                        Object val = root.opt(keys.next());
                        if (val instanceof JSONObject) {
                            String label = extractSmartDownloadLabel((JSONObject) val);
                            if (!label.isEmpty()) items.add(label);
                        }
                    }
                }
            }
            return String.join(", ", items);
        } catch (Exception ignored) {
            return "";
        }
    }

    private static String extractSmartDownloadLabel(@Nullable JSONObject obj) {
        if (obj == null) return "";
        String title = obj.optString("title", obj.optString("name", "")).trim();
        String artist = obj.optString("artist", obj.optString("author", "")).trim();
        if (title.isEmpty()) return "";
        boolean pinned = obj.optBoolean("pinned", false);
        return title + (artist.isEmpty() ? "" : " - " + artist) + (pinned ? " [Pinned]" : "");
    }

    // -------------------------------------------------------------------------
    // Chat Sessions
    // -------------------------------------------------------------------------

    public String createNewSessionId() {
        return UUID.randomUUID().toString();
    }

    public synchronized List<ChatSessionRecord> listSessions() {
        List<ChatSessionRecord> out = new ArrayList<>();
        String raw = readFile(sessionsFile);
        if (raw.isEmpty()) return out;
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject obj = arr.optJSONObject(i);
                if (obj == null) continue;
                String id = obj.optString("id", "");
                String title = obj.optString("title", "Ask Music Chat");
                long updatedAt = obj.optLong("updatedAt", 0L);
                JSONArray turnsArr = obj.optJSONArray("turns");
                List<SavedTurn> turns = new ArrayList<>();
                if (turnsArr != null) {
                    for (int j = 0; j < turnsArr.length(); j++) {
                        JSONObject to = turnsArr.optJSONObject(j);
                        if (to != null) turns.add(SavedTurn.fromJson(to));
                    }
                }
                if (!id.isEmpty() && !turns.isEmpty()) {
                    out.add(new ChatSessionRecord(id, title, updatedAt, turns));
                }
            }
        } catch (Exception ignored) {}
        return out;
    }

    public synchronized void saveSession(String sessionId, String title, List<SavedTurn> turns) {
        if (sessionId == null || sessionId.isEmpty() || turns == null || turns.isEmpty()) return;
        List<ChatSessionRecord> all = listSessions();
        all.removeIf(s -> sessionId.equals(s.id));
        all.add(0, new ChatSessionRecord(sessionId, title, System.currentTimeMillis(), new ArrayList<>(turns)));
        while (all.size() > MAX_SESSIONS) {
            all.remove(all.size() - 1);
        }
        writeSessions(all);
    }

    public synchronized void deleteSession(String sessionId) {
        List<ChatSessionRecord> all = listSessions();
        all.removeIf(s -> sessionId.equals(s.id));
        writeSessions(all);
    }

    public synchronized void clearAllSessions() {
        writeSessions(Collections.emptyList());
    }

    private void writeSessions(List<ChatSessionRecord> sessions) {
        JSONArray arr = new JSONArray();
        try {
            for (ChatSessionRecord s : sessions) {
                JSONObject obj = new JSONObject();
                obj.put("id", s.id);
                obj.put("title", s.title);
                obj.put("updatedAt", s.updatedAt);
                JSONArray tArr = new JSONArray();
                for (SavedTurn t : s.turns) tArr.put(t.toJson());
                obj.put("turns", tArr);
                arr.put(obj);
            }
        } catch (Exception ignored) {}
        writeFile(sessionsFile, arr.toString());
    }

    // -------------------------------------------------------------------------
    // Local Saved Playlists & M3U Export
    // -------------------------------------------------------------------------

    public synchronized List<SavedPlaylistRecord> listSavedPlaylists() {
        List<SavedPlaylistRecord> out = new ArrayList<>();
        String raw = readFile(playlistsFile);
        if (raw.isEmpty()) return out;
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject obj = arr.optJSONObject(i);
                if (obj == null) continue;
                AskMusicModels.PlaylistData plan = AskMusicModels.PlaylistData.fromJson(obj.optJSONObject("plan"));
                if (plan != null) {
                    out.add(new SavedPlaylistRecord(
                            obj.optString("id", UUID.randomUUID().toString()),
                            obj.optLong("savedAt", 0L),
                            plan));
                }
            }
        } catch (Exception ignored) {}
        return out;
    }

    public synchronized void savePlaylist(AskMusicModels.PlaylistData plan) {
        if (plan == null || plan.tracks.isEmpty()) return;
        List<SavedPlaylistRecord> all = listSavedPlaylists();
        all.removeIf(r -> r.plan.title.equalsIgnoreCase(plan.title));
        all.add(0, new SavedPlaylistRecord(UUID.randomUUID().toString(), System.currentTimeMillis(), plan));
        while (all.size() > MAX_PLAYLISTS) {
            all.remove(all.size() - 1);
        }
        writePlaylists(all);
    }

    public synchronized void deleteSavedPlaylist(String id) {
        List<SavedPlaylistRecord> all = listSavedPlaylists();
        all.removeIf(r -> r.id.equals(id));
        writePlaylists(all);
    }

    private void writePlaylists(List<SavedPlaylistRecord> records) {
        JSONArray arr = new JSONArray();
        try {
            for (SavedPlaylistRecord r : records) {
                JSONObject obj = new JSONObject();
                obj.put("id", r.id);
                obj.put("savedAt", r.savedAt);
                obj.put("plan", r.plan.toJson());
                arr.put(obj);
            }
        } catch (Exception ignored) {}
        writeFile(playlistsFile, arr.toString());
    }

    public String exportAsM3U(AskMusicModels.PlaylistData plan) {
        StringBuilder sb = new StringBuilder("#EXTM3U\n");
        sb.append("#PLAYLIST:").append(plan.title).append("\n");
        for (AskMusicModels.TrackItem t : plan.tracks) {
            sb.append("#EXTINF:-1,").append(t.artist).append(" - ").append(t.title).append("\n");
            if (!t.videoId.isEmpty()) {
                sb.append("https://music.youtube.com/watch?v=").append(t.videoId).append("\n");
            } else {
                sb.append("https://music.youtube.com/search?q=")
                        .append(t.searchQuery.replace(" ", "+")).append("\n");
            }
        }
        return sb.toString();
    }

    // -------------------------------------------------------------------------
    // File I/O Helpers
    // -------------------------------------------------------------------------

    private static String readFile(File file) {
        if (!file.exists() || !file.isFile()) return "";
        try (FileInputStream fis = new FileInputStream(file);
             ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[4096];
            int n;
            while ((n = fis.read(buf)) != -1) bos.write(buf, 0, n);
            return new String(bos.toByteArray(), StandardCharsets.UTF_8);
        } catch (Exception ex) {
            Logger.printDebug(() -> "Read failed for " + file.getName() + ": " + ex.getMessage());
            return "";
        }
    }

    private static void writeFile(File file, String content) {
        try (FileOutputStream fos = new FileOutputStream(file, false)) {
            fos.write(content.getBytes(StandardCharsets.UTF_8));
        } catch (Exception ex) {
            Logger.printDebug(() -> "Write failed for " + file.getName() + ": " + ex.getMessage());
        }
    }
}
