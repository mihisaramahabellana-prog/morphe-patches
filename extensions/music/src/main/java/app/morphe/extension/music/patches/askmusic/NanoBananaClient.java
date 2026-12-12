package app.morphe.extension.music.patches.askmusic;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.Base64;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

public final class NanoBananaClient {

    private static final String IMAGEN_ENDPOINT =
            "https://generativelanguage.googleapis.com/v1beta/models/imagen-3.0-generate-002:predict";
    private static final int TIMEOUT_MS = 35_000;

    public interface Callback {
        void onSuccess(Bitmap artwork);
        void onError(String message);
    }

    private NanoBananaClient() {}

    /**
     * Generates a 1:1 high-resolution square album cover artwork via Google AI Studio.
     */
    public static void generateCoverArt(String apiKey, String visualPrompt, Callback callback) {
        if (apiKey == null || apiKey.trim().isEmpty()) {
            callback.onError("Google AI Studio API Key is missing. Set it in Ask Music settings.");
            return;
        }
        if (visualPrompt == null || visualPrompt.trim().isEmpty()) {
            callback.onError("Prompt cannot be empty.");
            return;
        }

        new Thread(() -> {
            try {
                String enhancedPrompt = "1:1 square music album cover art, aesthetic, high quality, "
                        + visualPrompt.trim();

                JSONObject root = new JSONObject();
                JSONArray instances = new JSONArray();
                instances.put(new JSONObject().put("prompt", enhancedPrompt));
                root.put("instances", instances);

                JSONObject params = new JSONObject();
                params.put("sampleCount", 1);
                params.put("aspectRatio", "1:1");
                params.put("outputMimeType", "image/jpeg");
                root.put("parameters", params);

                URL url = new URL(IMAGEN_ENDPOINT);
                HttpURLConnection conn = (HttpURLConnection) url.openConnection();
                try {
                    conn.setRequestMethod("POST");
                    conn.setConnectTimeout(TIMEOUT_MS);
                    conn.setReadTimeout(TIMEOUT_MS);
                    conn.setDoOutput(true);
                    conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
                    conn.setRequestProperty("x-goog-api-key", apiKey.trim());

                    try (OutputStream os = conn.getOutputStream()) {
                        os.write(root.toString().getBytes(StandardCharsets.UTF_8));
                    }

                    int status = conn.getResponseCode();
                    InputStream stream = (status >= 200 && status < 300)
                            ? conn.getInputStream() : conn.getErrorStream();
                    String resp = readStream(stream);

                    if (status < 200 || status >= 300) {
                        callback.onError("Image generation error (" + status + "): " + cleanError(resp));
                        return;
                    }

                    JSONObject respJson = new JSONObject(resp);
                    JSONArray predictions = respJson.optJSONArray("predictions");
                    if (predictions == null || predictions.length() == 0) {
                        callback.onError("No image returned by provider.");
                        return;
                    }

                    JSONObject first = predictions.getJSONObject(0);
                    String b64 = first.optString("bytesBase64Encoded", "");
                    if (b64.isEmpty()) {
                        callback.onError("Image bytes empty.");
                        return;
                    }

                    byte[] decoded = Base64.decode(b64, Base64.DEFAULT);
                    Bitmap bmp = BitmapFactory.decodeByteArray(decoded, 0, decoded.length);
                    if (bmp != null) {
                        callback.onSuccess(bmp);
                    } else {
                        callback.onError("Failed to decode image bitmap.");
                    }
                } finally {
                    conn.disconnect();
                }
            } catch (Exception ex) {
                callback.onError(ex.getMessage() != null ? ex.getMessage() : "Network error");
            }
        }).start();
    }

    private static String cleanError(String raw) {
        try {
            JSONObject obj = new JSONObject(raw);
            JSONObject err = obj.optJSONObject("error");
            if (err != null) return err.optString("message", raw);
        } catch (Exception ignored) {}
        return raw.length() > 140 ? raw.substring(0, 140) + "..." : raw;
    }

    private static String readStream(@Nullable InputStream stream) throws IOException {
        if (stream == null) return "";
        StringBuilder sb = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) sb.append(line);
        }
        return sb.toString();
    }
}
