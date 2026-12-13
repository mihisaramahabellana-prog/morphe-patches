package app.morphe.extension.music.patches.askmusic;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.text.TextPaint;
import android.text.TextUtils;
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
import java.util.Locale;

import app.morphe.extension.music.settings.Settings;

public final class NanoBananaClient {

    public enum Mode {
        EDITORIAL_AI,
        DIFFUSION_AI
    }

    public interface Callback {
        void onStatus(String message);
        void onSuccess(Bitmap artwork, String engineLabel);
        void onError(String message);
    }

    private static final String AI_HORDE_BASE = "https://aihorde.net/api/v2/generate";

    private NanoBananaClient() {}

    public static void generateCoverArt(
            String playlistTitle,
            String visualPrompt,
            Mode mode,
            Callback callback) {

        final String safeTitle = (playlistTitle == null || playlistTitle.trim().isEmpty())
                ? "Ask Music Mix" : playlistTitle.trim();
        final String safePrompt = (visualPrompt == null || visualPrompt.trim().isEmpty())
                ? safeTitle : visualPrompt.trim();

        new Thread(() -> {
            try {
                if (mode == Mode.DIFFUSION_AI) {
                    callback.onStatus("Connecting to free Diffusion AI...");
                    Bitmap sdBmp = tryAiHordeDiffusion(safePrompt, callback);
                    if (sdBmp != null) {
                        callback.onSuccess(sdBmp, "Diffusion AI");
                        return;
                    }
                    callback.onStatus("Queue busy, switching to Editorial AI...");
                }

                callback.onStatus("Designing cover palette with AI...");
                Bitmap editorial = renderEditorialCover(safeTitle, safePrompt);
                callback.onSuccess(editorial, "Editorial AI");
            } catch (Exception ex) {
                callback.onError(ex.getMessage() != null ? ex.getMessage() : "Cover generation failed.");
            }
        }).start();
    }

    @Nullable
    private static Bitmap tryAiHordeDiffusion(String prompt, Callback callback) {
        try {
            JSONObject payload = new JSONObject();
            payload.put("prompt", "music album cover art, square aesthetic, high quality, " + prompt
                    + " ### blurry, watermark, text, signature, low quality");
            payload.put("params", new JSONObject()
                    .put("width", 512)
                    .put("height", 512)
                    .put("steps", 20)
                    .put("n", 1));
            payload.put("nsfw", false);
            payload.put("r2", true);

            String submitResp = httpJson("POST", AI_HORDE_BASE + "/async", payload.toString(),
                    "apikey", "0000000000", "Client-Agent", "MorpheAskMusic:1.0:android");
            String id = new JSONObject(submitResp).optString("id", "");
            if (id.isEmpty()) return null;

            long deadline = System.currentTimeMillis() + 45_000L;
            while (System.currentTimeMillis() < deadline) {
                Thread.sleep(2_500L);
                String checkResp = httpJson("GET", AI_HORDE_BASE + "/check/" + id, null,
                        "Client-Agent", "MorpheAskMusic:1.0:android");
                JSONObject check = new JSONObject(checkResp);
                if (check.optBoolean("faulted", false)) return null;
                if (check.optBoolean("done", false)) break;

                int wait = check.optInt("wait_time", 0);
                callback.onStatus(wait > 0 ? "Diffusion queue (~" + wait + "s)..." : "Rendering AI artwork...");
            }

            String statusResp = httpJson("GET", AI_HORDE_BASE + "/status/" + id, null,
                    "Client-Agent", "MorpheAskMusic:1.0:android");
            JSONArray gens = new JSONObject(statusResp).optJSONArray("generations");
            if (gens == null || gens.length() == 0) return null;

            String imgData = gens.getJSONObject(0).optString("img", "");
            if (imgData.isEmpty()) return null;

            if (imgData.startsWith("http")) {
                return downloadBitmap(imgData);
            }
            byte[] bytes = Base64.decode(imgData, Base64.DEFAULT);
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
        } catch (Exception ignored) {
            return null;
        }
    }

    private static Bitmap renderEditorialCover(String title, String prompt) {
        String c1 = "#1E1B4B", c2 = "#6D28D9", c3 = "#EC4899", c4 = "#FDE047";
        String motif = detectStyleMotif(prompt);
        String moodTag = "CURATED MIX";

        try {
            JSONObject bp = fetchBlueprintFromActiveAi(title, prompt);
            if (bp != null) {
                c1 = safeHex(bp.optString("c1"), c1);
                c2 = safeHex(bp.optString("c2"), c2);
                c3 = safeHex(bp.optString("c3"), c3);
                c4 = safeHex(bp.optString("c4"), c4);
                String m = bp.optString("motif", "").toLowerCase(Locale.US);
                if (m.equals("synthwave") || m.equals("vinyl") || m.equals("lofi")
                        || m.equals("cyber") || m.equals("aurora")) {
                    motif = m;
                }
                String tag = bp.optString("mood", "").trim();
                if (!tag.isEmpty()) moodTag = tag.toUpperCase(Locale.US);
            }
        } catch (Exception ignored) {
        }

        final int size = 1024;
        Bitmap bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bmp);

        // 1. Rich angled backdrop gradient
        Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        bgPaint.setShader(new LinearGradient(0, 0, size, size,
                new int[]{Color.parseColor(c1), Color.parseColor(c2), darken(c1)},
                new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
        canvas.drawRect(0, 0, size, size, bgPaint);

        // 2. Atmospheric radial glow orbs
        Paint orbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        orbPaint.setShader(new RadialGradient(size * 0.72f, size * 0.28f, size * 0.58f,
                new int[]{withAlpha(c3, 180), Color.TRANSPARENT}, null, Shader.TileMode.CLAMP));
        canvas.drawRect(0, 0, size, size, orbPaint);

        orbPaint.setShader(new RadialGradient(size * 0.24f, size * 0.76f, size * 0.52f,
                new int[]{withAlpha(c4, 110), Color.TRANSPARENT}, null, Shader.TileMode.CLAMP));
        canvas.drawRect(0, 0, size, size, orbPaint);

        // 3. Centerpiece Style Motif
        drawMotif(canvas, size, motif, c1, c2, c3, c4);

        // 4. Bottom legibility vignette + clean editorial typography
        Paint vig = new Paint(Paint.ANTI_ALIAS_FLAG);
        vig.setShader(new LinearGradient(0, size * 0.52f, 0, size,
                Color.TRANSPARENT, Color.parseColor("#CC07060B"), Shader.TileMode.CLAMP));
        canvas.drawRect(0, size * 0.52f, size, size, vig);

        TextPaint tagPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        tagPaint.setColor(Color.parseColor(c4));
        tagPaint.setTextSize(30f);
        tagPaint.setTypeface(Typeface.DEFAULT_BOLD);
        tagPaint.setLetterSpacing(0.16f);
        canvas.drawText(moodTag, 72f, size - 156f, tagPaint);

        TextPaint titlePaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        titlePaint.setColor(Color.WHITE);
        titlePaint.setTextSize(72f);
        titlePaint.setTypeface(Typeface.SERIF);
        titlePaint.setFakeBoldText(true);
        titlePaint.setShadowLayer(18f, 0f, 4f, Color.parseColor("#99000000"));
        CharSequence ellipsized = TextUtils.ellipsize(title, titlePaint, size - 144f, TextUtils.TruncateAt.END);
        canvas.drawText(ellipsized, 0, ellipsized.length(), 72f, size - 74f, titlePaint);

        return bmp;
    }

    private static void drawMotif(Canvas canvas, int size, String motif, String c1, String c2, String c3, String c4) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        float cx = size * 0.5f;
        float cy = size * 0.43f;

        if ("vinyl".equals(motif)) {
            p.setColor(Color.parseColor("#111015"));
            canvas.drawCircle(cx, cy, 270f, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(2.2f);
            p.setColor(Color.parseColor("#33FFFFFF"));
            for (int r = 130; r <= 255; r += 16) canvas.drawCircle(cx, cy, r, p);
            p.setStyle(Paint.Style.FILL);
            p.setShader(new LinearGradient(cx - 100, cy - 100, cx + 100, cy + 100,
                    Color.parseColor(c3), Color.parseColor(c4), Shader.TileMode.CLAMP));
            canvas.drawCircle(cx, cy, 102f, p);
            p.setShader(null);
            p.setColor(Color.parseColor(c1));
            canvas.drawCircle(cx, cy, 20f, p);
        } else if ("synthwave".equals(motif)) {
            p.setShader(new LinearGradient(cx, cy - 220, cx, cy + 200,
                    Color.parseColor(c4), Color.parseColor(c3), Shader.TileMode.CLAMP));
            canvas.drawCircle(cx, cy, 220f, p);
            p.setShader(null);
            p.setColor(Color.parseColor(c1));
            for (int y = 0; y < 5; y++) {
                float top = cy + 35f + y * 36f;
                canvas.drawRect(cx - 230f, top, cx + 230f, top + 8f + y * 3.5f, p);
            }
        } else if ("cyber".equals(motif)) {
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(6f);
            p.setColor(withAlpha(c4, 210));
            canvas.save();
            canvas.rotate(45f, cx, cy);
            canvas.drawRect(cx - 170, cy - 170, cx + 170, cy + 170, p);
            p.setColor(withAlpha(c3, 210));
            canvas.rotate(22.5f, cx, cy);
            canvas.drawRect(cx - 140, cy - 140, cx + 140, cy + 140, p);
            canvas.restore();
        } else if ("lofi".equals(motif)) {
            p.setColor(withAlpha(c4, 225));
            canvas.drawCircle(cx + 80f, cy - 60f, 95f, p);
            p.setColor(withAlpha(c1, 200));
            canvas.drawCircle(cx + 115f, cy - 82f, 82f, p);
            p.setColor(withAlpha("#FFFFFF", 65));
            for (int i = 0; i < 6; i++) {
                canvas.drawCircle(200f + i * 125f, cy + 140f - (i % 3) * 55f, 22f + (i % 2) * 18f, p);
            }
        } else {
            // Aurora waves
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeCap(Paint.Cap.ROUND);
            for (int i = 0; i < 5; i++) {
                p.setStrokeWidth(26f - i * 3f);
                p.setColor(withAlpha(i % 2 == 0 ? c3 : c4, 175 - i * 20));
                Path wave = new Path();
                float yBase = cy - 90f + i * 52f;
                wave.moveTo(110f, yBase);
                wave.cubicTo(size * 0.35f, yBase - 110f, size * 0.65f, yBase + 110f, size - 110f, yBase);
                canvas.drawPath(wave, p);
            }
        }
    }

    @Nullable
    private static JSONObject fetchBlueprintFromActiveAi(String title, String prompt) {
        try {
            boolean isOpenAi = "openai".equalsIgnoreCase(Settings.ASK_MUSIC_PROVIDER_MODE.get());
            String key = (isOpenAi ? Settings.ASK_MUSIC_OPENAI_API_KEY.get()
                    : Settings.ASK_MUSIC_GEMINI_API_KEY.get()).trim();
            if (key.isEmpty() && !isOpenAi) return null;

            String ask = "Return ONLY JSON {\"c1\":\"#hex\",\"c2\":\"#hex\",\"c3\":\"#hex\",\"c4\":\"#hex\","
                    + "\"motif\":\"synthwave|vinyl|lofi|cyber|aurora\",\"mood\":\"2-word label\"} "
                    + "for album cover: '" + title + "' (" + prompt + "). Use vivid harmonious colors.";

            String rawText;
            if (isOpenAi) {
                String model = Settings.ASK_MUSIC_OPENAI_MODEL.get().trim();
                String base = Settings.ASK_MUSIC_OPENAI_BASE_URL.get().trim();
                if (base.isEmpty()) base = "https://api.openai.com/v1/chat/completions";
                JSONObject body = new JSONObject()
                        .put("model", model.isEmpty() ? "gpt-4o-mini" : model)
                        .put("messages", new JSONArray().put(new JSONObject().put("role", "user").put("content", ask)));
                String resp = httpJson("POST", base, body.toString(),
                        "Authorization", "Bearer " + key);
                rawText = new JSONObject(resp).getJSONArray("choices")
                        .getJSONObject(0).getJSONObject("message").getString("content");
            } else {
                String model = Settings.ASK_MUSIC_GEMINI_MODEL.get().trim();
                if (model.isEmpty()) model = "gemini-3.5-flash-lite";
                if (model.startsWith("models/")) model = model.substring("models/".length());
                String url = "https://generativelanguage.googleapis.com/v1beta/models/" + model + ":generateContent";
                JSONObject body = new JSONObject()
                        .put("contents", new JSONArray().put(new JSONObject()
                                .put("role", "user")
                                .put("parts", new JSONArray().put(new JSONObject().put("text", ask)))))
                        .put("generationConfig", new JSONObject().put("responseMimeType", "application/json"));
                String resp = httpJson("POST", url, body.toString(), "x-goog-api-key", key);
                rawText = new JSONObject(resp).getJSONArray("candidates").getJSONObject(0)
                        .getJSONObject("content").getJSONArray("parts").getJSONObject(0).getString("text");
            }
            int s = rawText.indexOf('{');
            int e = rawText.lastIndexOf('}');
            if (s >= 0 && e > s) return new JSONObject(rawText.substring(s, e + 1));
        } catch (Exception ignored) {
        }
        return null;
    }

    private static String detectStyleMotif(String prompt) {
        String p = prompt.toLowerCase(Locale.US);
        if (p.contains("vinyl") || p.contains("70s") || p.contains("vintage")) return "vinyl";
        if (p.contains("synth") || p.contains("retro")) return "synthwave";
        if (p.contains("cyber") || p.contains("neon") || p.contains("dark")) return "cyber";
        if (p.contains("lofi") || p.contains("lo-fi") || p.contains("chill")) return "lofi";
        return "aurora";
    }

    private static String safeHex(String val, String fallback) {
        return (val != null && val.matches("^#[0-9A-Fa-f]{6}$")) ? val : fallback;
    }

    private static int withAlpha(String hex, int alpha) {
        int c = Color.parseColor(hex);
        return Color.argb(alpha, Color.red(c), Color.green(c), Color.blue(c));
    }

    private static int darken(String hex) {
        int c = Color.parseColor(hex);
        return Color.rgb(Color.red(c) / 3, Color.green(c) / 3, Color.blue(c) / 3);
    }

    @Nullable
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

    private static String httpJson(String method, String urlStr, @Nullable String jsonBody, String... headers)
            throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        try {
            conn.setRequestMethod(method);
            conn.setConnectTimeout(15_000);
            conn.setReadTimeout(25_000);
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
            InputStream is = (conn.getResponseCode() >= 200 && conn.getResponseCode() < 300)
                    ? conn.getInputStream() : conn.getErrorStream();
            if (is == null) return "";
            StringBuilder sb = new StringBuilder();
            try (BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) sb.append(line);
            }
            return sb.toString();
        } finally {
            conn.disconnect();
        }
    }
}
