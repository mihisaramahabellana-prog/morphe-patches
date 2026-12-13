package app.morphe.extension.music.patches.askmusic;

import android.content.Context;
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

    public interface Callback {
        void onStatus(String message);
        void onSuccess(Bitmap artwork, String engineLabel);
        void onError(String message);
    }

    private static final String PREFS_NAME = "ask_music_art_prefs";
    private static final String KEY_HF_TOKEN = "hf_api_token";
    // Hugging Face official inference router endpoint
    private static final String HF_FLUX_ENDPOINT =
            "https://router.huggingface.co/hf-inference/models/black-forest-labs/FLUX.1-schnell";
    private static final String HF_SD3_ENDPOINT =
            "https://router.huggingface.co/hf-inference/models/stabilityai/stable-diffusion-3.5-large-turbo";
    private static final String AI_HORDE_BASE = "https://aihorde.net/api/v2/generate";

    private NanoBananaClient() {}

    public static String getHfToken(Context context) {
        return context.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_HF_TOKEN, "").trim();
    }

    public static void saveHfToken(Context context, String token) {
        context.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_HF_TOKEN, token == null ? "" : token.trim())
                .apply();
    }

    public static void generateCoverArt(
            Context context,
            String playlistTitle,
            String visualPrompt,
            Callback callback) {

        final String safePrompt = (visualPrompt == null || visualPrompt.trim().isEmpty())
                ? (playlistTitle + " music album cover") : visualPrompt.trim();

        new Thread(() -> {
            try {
                String hfToken = getHfToken(context);
                if (!hfToken.isEmpty()) {
                    callback.onStatus("Generating FLUX.1 artwork via Hugging Face...");
                    Bitmap hfBmp = tryHuggingFaceRouter(hfToken, safePrompt, callback);
                    if (hfBmp != null) {
                        callback.onSuccess(hfBmp, "FLUX.1 (Hugging Face)");
                        return;
                    }
                    callback.onStatus("Hugging Face busy, falling back to AI Horde...");
                }

                // If no HF token or HF serverless models busy, fall back to free AI Horde
                callback.onStatus("Connecting to free AI Horde cluster...");
                Bitmap sdBmp = runAiHordeDiffusion(safePrompt, callback);
                callback.onSuccess(sdBmp, "AI Horde (SD)");
            } catch (Exception ex) {
                callback.onError(ex.getMessage() != null ? ex.getMessage() : "Image generation failed.");
            }
        }).start();
    }

    @Nullable
    private static Bitmap tryHuggingFaceRouter(String token, String prompt, Callback callback) throws Exception {
        String enhancedPrompt = "1:1 square music album cover art, " + prompt
                + ", ultra detailed, 8k resolution, professional lighting, award winning photography";

        JSONObject body = new JSONObject().put("inputs", enhancedPrompt);

        String[] targetEndpoints = { HF_FLUX_ENDPOINT, HF_SD3_ENDPOINT };

        for (String endpointUrl : targetEndpoints) {
            HttpURLConnection conn = (HttpURLConnection) new URL(endpointUrl).openConnection();
            try {
                conn.setRequestMethod("POST");
                conn.setConnectTimeout(15_000);
                conn.setReadTimeout(55_000);
                conn.setRequestProperty("Content-Type", "application/json");
                conn.setRequestProperty("Accept", "image/png");
                conn.setRequestProperty("Authorization", "Bearer " + token);
                conn.setDoOutput(true);

                try (OutputStream os = conn.getOutputStream()) {
                    os.write(body.toString().getBytes(StandardCharsets.UTF_8));
                }

                int code = conn.getResponseCode();
                if (code == 503) {
                    callback.onStatus("Model is warming up on server (~15s)...");
                    Thread.sleep(15_000L);
                    continue;
                }

                if (code >= 200 && code < 300) {
                    try (InputStream is = conn.getInputStream()) {
                        Bitmap bmp = BitmapFactory.decodeStream(is);
                        if (bmp != null) return bmp;
                    }
                } else if (code == 401 || code == 403) {
                    InputStream err = conn.getErrorStream();
                    String errStr = readStream(err);
                    throw new IOException("Invalid Hugging Face token. Tap Key to update.");
                }
            } finally {
                conn.disconnect();
            }
        }
        return null;
    }

    private static Bitmap runAiHordeDiffusion(String prompt, Callback callback) throws Exception {
        JSONObject payload = new JSONObject();
        payload.put("prompt", "1:1 square music album cover artwork, vivid cinematic aesthetic, highly detailed, "
                + prompt + " ### blurry, watermark, bad anatomy, deformed, text, letters, low quality");
        payload.put("params", new JSONObject()
                .put("width", 512)
                .put("height", 512)
                .put("steps", 16)
                .put("sampler_name", "k_euler")
                .put("n", 1));
        payload.put("nsfw", false);
        payload.put("censor_nsfw", true);

        HttpResponse submit = httpJson("POST", AI_HORDE_BASE + "/async", payload.toString(),
                "apikey", "0000000000",
                "Client-Agent", "MorpheAskMusic:1.0:android");
        if (submit.code < 200 || submit.code >= 300) {
            throw new IOException("AI Horde error (" + submit.code + "): " + cleanError(submit.body));
        }

        String id = new JSONObject(submit.body).optString("id", "");
        if (id.isEmpty()) throw new IOException("AI Horde returned no job ID.");

        long deadline = System.currentTimeMillis() + 85_000L;
        boolean done = false;
        while (System.currentTimeMillis() < deadline) {
            Thread.sleep(2_500L);
            HttpResponse checkResp = httpJson("GET", AI_HORDE_BASE + "/check/" + id, null,
                    "apikey", "0000000000",
                    "Client-Agent", "MorpheAskMusic:1.0:android");
            if (checkResp.code < 200 || checkResp.code >= 300) continue;

            JSONObject check = new JSONObject(checkResp.body);
            if (check.optBoolean("faulted", false)) {
                throw new IOException("AI Horde worker faulted. Tap Generate to retry.");
            }
            if (check.optBoolean("done", false)) {
                done = true;
                break;
            }
            int pos = check.optInt("queue_position", 0);
            int wait = check.optInt("wait_time", 0);
            callback.onStatus("AI Horde queue #" + pos + (wait > 0 ? " (~" + wait + "s)..." : "..."));
        }

        if (!done) {
            throw new IOException("AI Horde timed out. Check connection and try again.");
        }

        callback.onStatus("Downloading generated artwork...");
        HttpResponse statusResp = httpJson("GET", AI_HORDE_BASE + "/status/" + id, null,
                "apikey", "0000000000",
                "Client-Agent", "MorpheAskMusic:1.0:android");
        if (statusResp.code < 200 || statusResp.code >= 300) {
            throw new IOException("AI Horde status error (" + statusResp.code + ")");
        }

        JSONArray gens = new JSONObject(statusResp.body).optJSONArray("generations");
        if (gens == null || gens.length() == 0) {
            throw new IOException("No artwork generated.");
        }

        String imgData = gens.getJSONObject(0).optString("img", "");
        if (imgData.isEmpty()) throw new IOException("Empty image data.");

        Bitmap bmp;
        if (imgData.startsWith("http")) {
            bmp = downloadBitmap(imgData);
        } else {
            byte[] bytes = Base64.decode(imgData, Base64.DEFAULT);
            bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
        }
        if (bmp == null) throw new IOException("Failed to decode image.");
        return bmp;
    }

    private static Bitmap downloadBitmap(String url) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        try {
            conn.setConnectTimeout(15_000);
            conn.setReadTimeout(20_000);
            try (InputStream is = conn.getInputStream()) {
                return BitmapFactory.decodeStream(is);
            }
        } finally {
            conn.disconnect();
        }
    }

    private static final class HttpResponse {
        final int code;
        final String body;
        HttpResponse(int code, String body) {
            this.code = code;
            this.body = body;
        }
    }

    private static HttpResponse httpJson(String method, String urlStr, @Nullable String jsonBody, String... headers)
            throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        try {
            conn.setRequestMethod(method);
            conn.setConnectTimeout(15_000);
            conn.setReadTimeout(30_000);
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            for (int i = 0; i + 1 < headers.length; i += 2) {
                if (!headers[i + 1].isEmpty()) conn.setRequestProperty(headers[i], headers[i + 1]);
            }
            if (jsonBody != null) {
                conn.setDoOutput(true);
                try (OutputStream os = conn.getOutputStream()) {
                    os.write(jsonBody.getBytes(StandardCharsets.UTF_8));
                }
            }
            int code = conn.getResponseCode();
            InputStream is = (code >= 200 && code < 300) ? conn.getInputStream() : conn.getErrorStream();
            return new HttpResponse(code, readStream(is));
        } finally {
            conn.disconnect();
        }
    }

    private static String readStream(@Nullable InputStream is) throws IOException {
        if (is == null) return "";
        StringBuilder sb = new StringBuilder();
        try (BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) sb.append(line);
        }
        return sb.toString();
    }

    private static String cleanError(String raw) {
        if (raw == null) return "Unknown error";
        try {
            JSONObject obj = new JSONObject(raw);
            if (obj.has("message")) return obj.optString("message", raw);
            JSONArray errs = obj.optJSONArray("errors");
            if (errs != null && errs.length() > 0) {
                return errs.getJSONObject(0).optString("message", raw);
            }
        } catch (Exception ignored) {}
        return raw.length() > 140 ? raw.substring(0, 140) + "..." : raw;
    }
}
