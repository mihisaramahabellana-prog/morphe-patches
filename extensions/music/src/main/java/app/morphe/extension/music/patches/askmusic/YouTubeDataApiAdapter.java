package app.morphe.extension.music.patches.askmusic;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

public final class YouTubeDataApiAdapter {

    private static final String PLAYLISTS_ENDPOINT = "https://www.googleapis.com/youtube/v3/playlists?part=snippet,status";
    private static final String PLAYLIST_ITEMS_ENDPOINT = "https://www.googleapis.com/youtube/v3/playlistItems?part=snippet";

    private final String apiKey;
    private final String oauthToken;
    private final String privacyStatus;

    public YouTubeDataApiAdapter(String apiKey, String oauthToken, String privacyStatus) {
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.oauthToken = oauthToken == null ? "" : oauthToken.trim();
        this.privacyStatus = (privacyStatus == null || privacyStatus.trim().isEmpty())
                ? "private" : privacyStatus.trim();
    }

    public String savePlaylist(AskMusicModels.PlaylistData plan) throws IOException, JSONException {
        if (oauthToken.isEmpty()) {
            throw new IllegalArgumentException("YouTube OAuth token is required to sync playlists.");
        }

        JSONObject createBody = new JSONObject()
                .put("snippet", new JSONObject()
                        .put("title", plan.title)
                        .put("description", plan.description))
                .put("status", new JSONObject()
                        .put("privacyStatus", privacyStatus));

        String createResp = postJson(appendKey(PLAYLISTS_ENDPOINT), createBody.toString());
        String playlistId = new JSONObject(createResp).getString("id");

        for (AskMusicModels.TrackItem track : plan.tracks) {
            if (track.videoId == null || track.videoId.isEmpty()) continue;
            JSONObject itemBody = new JSONObject()
                    .put("snippet", new JSONObject()
                            .put("playlistId", playlistId)
                            .put("resourceId", new JSONObject()
                                    .put("kind", "youtube#video")
                                    .put("videoId", track.videoId)));
            postJson(appendKey(PLAYLIST_ITEMS_ENDPOINT), itemBody.toString());
        }

        return playlistId;
    }

    private String appendKey(String base) throws IOException {
        if (apiKey.isEmpty()) return base;
        return base + "&key=" + URLEncoder.encode(apiKey, "UTF-8");
    }

    private String postJson(String urlStr, String body) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        try {
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(15_000);
            conn.setReadTimeout(20_000);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            conn.setRequestProperty("Authorization", "Bearer " + oauthToken);

            try (OutputStream os = conn.getOutputStream()) {
                os.write(body.getBytes(StandardCharsets.UTF_8));
            }

            int status = conn.getResponseCode();
            InputStream stream = (status >= 200 && status < 300) ? conn.getInputStream() : conn.getErrorStream();
            String resp = readStream(stream);
            if (status < 200 || status >= 300) {
                throw new IOException("YouTube API error (" + status + "): " + resp);
            }
            return resp;
        } finally {
            conn.disconnect();
        }
    }

    private static String readStream(InputStream stream) throws IOException {
        if (stream == null) return "";
        StringBuilder sb = new StringBuilder();
        try (BufferedReader br = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) sb.append(line);
        }
        return sb.toString();
    }
}
