/*
 * Copyright 2026 Morphe.
 * Dual-Engine Lyrics Translator - Native Gemini 3.x / 4.x Turbo Client
 */

package app.morphe.extension.music.patches.lyrics.derive;

import static app.morphe.extension.shared.StringRef.str;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;

public final class GeminiClient {

    public static final String LABEL = "Gemini Default";
    public static final String DEFAULT_MODEL = "gemini-3-flash-preview";
    public static final String[] REASONING_EFFORTS = {"low", "medium", "high", "xhigh"};

    private static final String API_BASE = "https://generativelanguage.googleapis.com/v1beta";
    private static final int CONNECT_TIMEOUT_MS = 10_000;

    private enum SchemaMode {
        NONE,
        STRING_ARRAY,
        TRANSLATION_WITH_SECTIONS
    }

    private GeminiClient() {
    }

    public static String normalizeModel(@Nullable String model) {
        if (model == null) {
            return "";
        }
        String trimmed = model.trim();
        if (trimmed.startsWith("models/")) {
            trimmed = trimmed.substring("models/".length()).trim();
        }
        return trimmed;
    }

    public static boolean supportsExtraHigh(@Nullable String model) {
        String clean = normalizeModel(model).toLowerCase(Locale.ROOT);
        return clean.contains("hydrogen") || clean.contains("neon");
    }

    public static String sanitizeEffort(@Nullable String effort, @Nullable String model) {
        if (effort == null || effort.trim().isEmpty()) {
            return "low";
        }
        String clean = effort.trim().toLowerCase(Locale.ROOT);
        return switch (clean) {
            case "low", "medium", "high" -> clean;
            case "xhigh" -> supportsExtraHigh(model) ? "xhigh" : "high";
            default -> "low";
        };
    }

    public static String effortLabel(@Nullable String effort) {
        if (effort == null || effort.trim().isEmpty()) {
            return "Low";
        }
        return switch (effort.trim().toLowerCase(Locale.ROOT)) {
            case "medium" -> "Medium";
            case "high" -> "High";
            case "xhigh" -> "Extra High";
            default -> "Low";
        };
    }

    public static boolean validateConfig(String apiToken, String model) {
        return validationError(apiToken, model,
                Settings.LYRICS_AI_GEMINI_REASONING_EFFORT.get()) == null;
    }

    @Nullable
    public static String validationError(String apiToken, String model, String effort) {
        final String cleanModel = normalizeModel(model);
        if (apiToken == null || apiToken.trim().isEmpty() || cleanModel.isEmpty()) {
            return str("morphe_music_lyrics_ai_config_status_invalid");
        }
        final String cleanEffort = sanitizeEffort(effort, cleanModel);
        final int timeoutMs = OpenAIClient.TEST_READ_TIMEOUT_MS;
        final ResponseResult first = executeGenerate(
                apiToken.trim(), cleanModel, null, "hi",
                cleanEffort, true, SchemaMode.NONE, timeoutMs);
        if (first.code == 200) {
            return null;
        }
        if (shouldRetryWithoutThinking(first.code, first.errorBody)) {
            final ResponseResult fallback = executeGenerate(
                    apiToken.trim(), cleanModel, null, "hi",
                    cleanEffort, false, SchemaMode.NONE, timeoutMs);
            if (fallback.code == 200) {
                return null;
            }
            return fallback.formattedError();
        }
        return first.formattedError();
    }

    /**
     * Holistic Structured JSON mapping for lyrics translation/romanization,
     * optionally returning song structure sections (Verse, Chorus, etc.) in the same call.
     */
    @Nullable
    public static ProcessingProviders.Result mapLinesJson(String apiToken, String model,
                                                          String prompt, List<String> sourceLines,
                                                          boolean includeSections) {
        final String cleanModel = normalizeModel(model);
        if (apiToken == null || apiToken.trim().isEmpty() || cleanModel.isEmpty()) {
            OpenAIClient.setLastError("Invalid or missing API key. Please check your AI settings.");
            return null;
        }
        if (!OpenAIClient.fitsOneRequest(sourceLines)) {
            return null;
        }

        final String effort = sanitizeEffort(
                Settings.LYRICS_AI_GEMINI_REASONING_EFFORT.get(), cleanModel);
        final int readTimeoutMs = OpenAIClient.readTimeoutForEffort(effort);
        final SchemaMode mode = includeSections
                ? SchemaMode.TRANSLATION_WITH_SECTIONS
                : SchemaMode.STRING_ARRAY;
        final String systemInstruction = buildHolisticSystemInstruction(
                sourceLines.size(), includeSections);

        ResponseResult result = executeGenerate(
                apiToken.trim(), cleanModel, systemInstruction, prompt,
                effort, true, mode, readTimeoutMs);

        if (shouldRetryWithoutThinking(result.code, result.errorBody)) {
            Logger.printDebug(() -> "Retrying Gemini JSON request without thinkingConfig");
            result = executeGenerate(
                    apiToken.trim(), cleanModel, systemInstruction, prompt,
                    effort, false, mode, readTimeoutMs);
        }

        if (result.code != 200 || result.body == null) {
            if (result.exception != null) {
                OpenAIClient.recordExceptionError(result.exception);
            } else {
                OpenAIClient.recordHttpError(result.code, result.errorBody);
            }
            return null;
        }

        try {
            String jsonText = extractText(result.body);
            if (jsonText == null) {
                OpenAIClient.setLastError(
                        "AI returned an empty or blocked response. Please try again.");
                return null;
            }
            if (includeSections) {
                return parseObjectWithSectionsResult(jsonText, cleanModel, sourceLines);
            }
            return parseArrayResult(jsonText, cleanModel, sourceLines);
        } catch (JSONException ex) {
            Logger.printDebug(() -> "Failed to parse Gemini JSON response", ex);
            OpenAIClient.setLastError("AI returned an unexpected response format. Try again.");
            return null;
        }
    }

    /** Fast Structured JSON Array section detector for standalone SectionDetector calls. */
    @Nullable
    public static List<String> mapSectionsJson(String apiToken, String model,
                                               String prompt, List<String> sourceLines) {
        final String cleanModel = normalizeModel(model);
        if (apiToken == null || apiToken.trim().isEmpty() || cleanModel.isEmpty()) {
            return null;
        }
        if (!OpenAIClient.fitsOneRequest(sourceLines)) {
            return null;
        }
        final String effort = sanitizeEffort(
                Settings.LYRICS_AI_GEMINI_REASONING_EFFORT.get(), cleanModel);
        final int readTimeoutMs = OpenAIClient.readTimeoutForEffort(effort);
        final String sys = "Analyze the song structure holistically and output ONLY a JSON array "
                + "of length " + sourceLines.size() + " matching each input line 1-to-1.\n"
                + "Use exact section names on the FIRST line of each section: "
                + "Intro, Verse, Pre-Chorus, Chorus, Hook, Refrain, Bridge, Instrumental, "
                + "Transition, False-Chorus, Outro, Reprise (numbered in order: Verse 1, Chorus 1).\n"
                + "Use \"\" for all continuing lines in the same section.";

        ResponseResult result = executeGenerate(
                apiToken.trim(), cleanModel, sys, prompt,
                effort, true, SchemaMode.STRING_ARRAY, readTimeoutMs);
        if (shouldRetryWithoutThinking(result.code, result.errorBody)) {
            result = executeGenerate(
                    apiToken.trim(), cleanModel, sys, prompt,
                    effort, false, SchemaMode.STRING_ARRAY, readTimeoutMs);
        }
        if (result.code != 200 || result.body == null) {
            return null;
        }
        try {
            String jsonText = extractText(result.body);
            if (jsonText == null) {
                return null;
            }
            JSONArray array = extractJsonArray(jsonText);
            return normalizeSectionsArray(array, sourceLines.size());
        } catch (JSONException ex) {
            Logger.printDebug(() -> "Failed to parse Gemini sections JSON", ex);
            return null;
        }
    }

    private static String buildHolisticSystemInstruction(int lineCount, boolean includeSections) {
        StringBuilder sb = new StringBuilder();
        sb.append("Read the entire song holistically first to understand its overall story, emotion, ")
          .append("slang, metaphors, and repeated choruses so every line fits together naturally.\n");
        if (includeSections) {
            sb.append("Output ONLY a JSON object with two arrays of exact length ")
              .append(lineCount).append(": \"translations\" and \"sections\".\n")
              .append("Rules for \"translations\":\n")
              .append("- Match each input line 1-to-1 in exact order without line numbers.\n")
              .append("- Use \"SKIP\" for any line that needs no change.\n")
              .append("Rules for \"sections\":\n")
              .append("- Label ONLY the FIRST opening line of each song section using: ")
              .append("Intro, Verse, Pre-Chorus, Chorus, Hook, Refrain, Bridge, Instrumental, ")
              .append("Transition, False-Chorus, Outro, Reprise (numbered in order like Verse 1, Chorus 1).\n")
              .append("- Use \"\" for every other continuing line in the same section.");
        } else {
            sb.append("Output ONLY a raw JSON array of strings with length ").append(lineCount)
              .append(", matching each input line 1-to-1 in exact order.\n")
              .append("Rules:\n")
              .append("- Do NOT include line numbers (like '1. ') inside the array strings.\n")
              .append("- Use \"SKIP\" for any line that needs no change.\n")
              .append("- Never merge or split lines; the JSON array must contain exactly ")
              .append(lineCount).append(" elements.");
        }
        return sb.toString();
    }

    @Nullable
    private static ProcessingProviders.Result parseObjectWithSectionsResult(
            String jsonText, String cleanModel, List<String> sourceLines) throws JSONException {
        String trimmed = jsonText.trim();
        int start = trimmed.indexOf('{');
        int end = trimmed.lastIndexOf('}');
        if (start >= 0 && end > start) {
            trimmed = trimmed.substring(start, end + 1);
        }
        JSONObject obj = new JSONObject(trimmed);
        JSONArray translations = obj.optJSONArray("translations");
        if (translations == null) {
            OpenAIClient.setLastError("AI returned an unexpected response format. Please try again.");
            return null;
        }
        JSONArray sectionsArr = obj.optJSONArray("sections");
        List<String> sections = sectionsArr == null
                ? null
                : normalizeSectionsArray(sectionsArr, sourceLines.size());

        return buildResultFromArray(translations, cleanModel, sourceLines, sections);
    }

    @Nullable
    private static ProcessingProviders.Result parseArrayResult(
            String jsonText, String cleanModel, List<String> sourceLines) throws JSONException {
        return buildResultFromArray(extractJsonArray(jsonText), cleanModel, sourceLines, null);
    }

    private static JSONArray extractJsonArray(String jsonText) throws JSONException {
        String trimmed = jsonText.trim();
        int start = trimmed.indexOf('[');
        int end = trimmed.lastIndexOf(']');
        if (start >= 0 && end > start) {
            trimmed = trimmed.substring(start, end + 1);
        }
        return new JSONArray(trimmed);
    }

    private static List<String> normalizeSectionsArray(JSONArray array, int expected) {
        List<String> sections = new ArrayList<>(expected);
        for (int i = 0; i < expected; i++) {
            String val = i < array.length() ? array.optString(i, "").trim() : "";
            if (OpenAIClient.isSkipToken(val)
                    || "none".equalsIgnoreCase(val)
                    || "null".equalsIgnoreCase(val)) {
                sections.add("");
            } else {
                sections.add(val);
            }
        }
        return sections;
    }

    @Nullable
    private static ProcessingProviders.Result buildResultFromArray(
            JSONArray array, String cleanModel, List<String> sourceLines,
            @Nullable List<String> sections) {
        final int expected = sourceLines.size();
        List<String> out = new ArrayList<>(expected);
        boolean allSkip = true;
        boolean anyValid = false;

        for (int i = 0; i < expected; i++) {
            String val = i < array.length() ? array.optString(i, "").trim() : "";
            if (OpenAIClient.isSkipToken(val)) {
                out.add("");
            } else {
                allSkip = false;
                if (OpenAIClient.isNoteOrEmptyLine(sourceLines.get(i))) {
                    out.add("");
                } else {
                    out.add(val);
                    anyValid = true;
                }
            }
        }

        if (allSkip && !sourceLines.isEmpty()) {
            OpenAIClient.clearLastError();
            return new ProcessingProviders.Result(null, cleanModel, true, sections);
        }
        if (!anyValid) {
            OpenAIClient.setLastError("AI returned an unexpected response format. Please try again.");
            return null;
        }
        OpenAIClient.clearLastError();
        return new ProcessingProviders.Result(out, cleanModel, false, sections);
    }

    /** Plain-text request path (used by Story and Keyword extraction). */
    @Nullable
    public static String request(String apiToken, String model, String userPrompt) {
        final String cleanModel = normalizeModel(model);
        if (apiToken == null || apiToken.trim().isEmpty() || cleanModel.isEmpty()) {
            OpenAIClient.setLastError("Invalid or missing API key. Please check your AI settings.");
            return null;
        }
        final String effort = sanitizeEffort(
                Settings.LYRICS_AI_GEMINI_REASONING_EFFORT.get(), cleanModel);
        final int readTimeoutMs = OpenAIClient.readTimeoutForEffort(effort);

        ResponseResult result = executeGenerate(
                apiToken.trim(), cleanModel, null, userPrompt,
                effort, true, SchemaMode.NONE, readTimeoutMs);
        if (shouldRetryWithoutThinking(result.code, result.errorBody)) {
            Logger.printDebug(() -> "Retrying Gemini request without thinkingConfig");
            result = executeGenerate(
                    apiToken.trim(), cleanModel, null, userPrompt,
                    effort, false, SchemaMode.NONE, readTimeoutMs);
        }
        if (result.code != 200 || result.body == null) {
            if (result.exception != null) {
                OpenAIClient.recordExceptionError(result.exception);
            } else {
                OpenAIClient.recordHttpError(result.code, result.errorBody);
            }
            return null;
        }
        try {
            String extracted = extractText(result.body);
            if (extracted == null) {
                OpenAIClient.setLastError(
                        "AI returned an empty or blocked response. Please try again.");
            } else {
                OpenAIClient.clearLastError();
            }
            return extracted;
        } catch (JSONException ex) {
            Logger.printDebug(() -> "Failed to parse Gemini response", ex);
            OpenAIClient.setLastError("AI returned an unexpected response format. Try again.");
            return null;
        }
    }

    public static List<String> fetchModels(@Nullable String apiToken) {
        List<String> ids = new ArrayList<>();
        if (apiToken == null || apiToken.trim().isEmpty()) {
            return ids;
        }
        HttpURLConnection conn = null;
        try {
            URL url = new URL(API_BASE + "/models?pageSize=100");
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(OpenAIClient.TEST_READ_TIMEOUT_MS);
            conn.setRequestProperty("x-goog-api-key", apiToken.trim());
            if (conn.getResponseCode() != 200) {
                return ids;
            }
            String raw = OpenAIClient.readResponse(conn);
            JSONArray models = new JSONObject(raw).optJSONArray("models");
            if (models == null) {
                return ids;
            }
            for (int i = 0; i < models.length(); i++) {
                JSONObject item = models.optJSONObject(i);
                if (item == null || !supportsGenerateContent(item)) {
                    continue;
                }
                String name = normalizeModel(item.optString("name", ""));
                if (!name.isEmpty()) {
                    ids.add(name);
                }
            }
        } catch (Exception ex) {
            Logger.printDebug(() -> "Could not fetch Gemini models", ex);
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
        return ids;
    }

    private static boolean supportsGenerateContent(JSONObject item) {
        JSONArray methods = item.optJSONArray("supportedGenerationMethods");
        if (methods == null) {
            return true;
        }
        for (int i = 0; i < methods.length(); i++) {
            if ("generateContent".equalsIgnoreCase(methods.optString(i, ""))) {
                return true;
            }
        }
        return false;
    }

    private static ResponseResult executeGenerate(String apiToken, String cleanModel,
                                                @Nullable String systemInstruction,
                                                String prompt, String effort,
                                                boolean includeThinking, SchemaMode schemaMode,
                                                int readTimeoutMs) {
        HttpURLConnection conn = null;
        try {
            JSONObject body = buildRequestBody(
                    cleanModel, systemInstruction, prompt, effort, includeThinking, schemaMode);
            byte[] payload = body.toString().getBytes(StandardCharsets.UTF_8);

            URL url = new URL(API_BASE + "/models/" + cleanModel + ":generateContent");
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(readTimeoutMs);
            conn.setRequestProperty("Content-Type", "application/json");
            conn.setRequestProperty("x-goog-api-key", apiToken);
            conn.setDoOutput(true);
            conn.setFixedLengthStreamingMode(payload.length);

            try (OutputStream os = conn.getOutputStream()) {
                os.write(payload);
            }

            int code = conn.getResponseCode();
            if (code == 200) {
                return new ResponseResult(200, OpenAIClient.readResponse(conn), "", null);
            }
            String errBody = OpenAIClient.readErrorBody(conn);
            Logger.printDebug(() -> "Gemini request failed (" + code + "): " + errBody);
            return new ResponseResult(code, null, errBody, null);
        } catch (Exception ex) {
            Logger.printDebug(() -> "Gemini connection error", ex);
            return new ResponseResult(-1, null, "", ex);
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private static JSONObject buildRequestBody(String cleanModel,
                                               @Nullable String systemInstruction,
                                               String userPrompt,
                                               String effort,
                                               boolean includeThinking,
                                               SchemaMode schemaMode)
            throws JSONException {
        JSONObject body = new JSONObject();

        if (systemInstruction != null && !systemInstruction.isEmpty()) {
            JSONArray sysParts = new JSONArray();
            sysParts.put(new JSONObject().put("text", systemInstruction));
            body.put("systemInstruction", new JSONObject().put("parts", sysParts));
        }

        JSONArray contents = new JSONArray();
        JSONArray parts = new JSONArray();
        parts.put(new JSONObject().put("text", userPrompt));
        contents.put(new JSONObject()
                .put("role", "user")
                .put("parts", parts));
        body.put("contents", contents);

        JSONObject generationConfig = new JSONObject();
        generationConfig.put("candidateCount", 1);

        if (schemaMode == SchemaMode.STRING_ARRAY) {
            generationConfig.put("responseMimeType", "application/json");
            generationConfig.put("responseSchema", stringArraySchema());
        } else if (schemaMode == SchemaMode.TRANSLATION_WITH_SECTIONS) {
            generationConfig.put("responseMimeType", "application/json");
            JSONObject props = new JSONObject();
            props.put("translations", stringArraySchema());
            props.put("sections", stringArraySchema());

            JSONObject schema = new JSONObject();
            schema.put("type", "OBJECT");
            schema.put("properties", props);
            schema.put("required", new JSONArray().put("translations").put("sections"));
            generationConfig.put("responseSchema", schema);
        }

        if (includeThinking) {
            JSONObject thinkingConfig = new JSONObject();
            thinkingConfig.put("includeThoughts", false);
            String level = switch (effort) {
                case "medium" -> "MEDIUM";
                case "high" -> "HIGH";
                case "xhigh" -> supportsExtraHigh(cleanModel) ? "XHIGH" : "HIGH";
                default -> "LOW";
            };
            thinkingConfig.put("thinkingLevel", level);
            generationConfig.put("thinkingConfig", thinkingConfig);
        }

        body.put("generationConfig", generationConfig);
        return body;
    }

    private static JSONObject stringArraySchema() throws JSONException {
        JSONObject schema = new JSONObject();
        schema.put("type", "ARRAY");
        schema.put("items", new JSONObject().put("type", "STRING"));
        return schema;
    }

    private static boolean shouldRetryWithoutThinking(int code, @Nullable String errorBody) {
        if (code != 400 || errorBody == null) {
            return false;
        }
        String lower = errorBody.toLowerCase(Locale.ROOT);
        return lower.contains("thinking")
                || lower.contains("thinkinglevel");
    }

    @Nullable
    private static String extractText(String jsonResponse) throws JSONException {
        JSONObject json = new JSONObject(jsonResponse);
        JSONArray candidates = json.optJSONArray("candidates");
        if (candidates == null || candidates.length() == 0) {
            return null;
        }
        JSONObject content = candidates.getJSONObject(0).optJSONObject("content");
        if (content == null) {
            return null;
        }
        JSONArray parts = content.optJSONArray("parts");
        if (parts == null) {
            return null;
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.length(); i++) {
            JSONObject part = parts.optJSONObject(i);
            if (part == null || part.optBoolean("thought", false)) {
                continue;
            }
            String text = part.optString("text", "");
            if (!text.isEmpty()) {
                sb.append(text);
            }
        }
        return sb.length() > 0 ? sb.toString() : null;
    }

    private record ResponseResult(int code, @Nullable String body,
                                  String errorBody, @Nullable Exception exception) {
        String formattedError() {
            return OpenAIClient.friendlyErrorMessage(code, errorBody, exception);
        }
    }
}
