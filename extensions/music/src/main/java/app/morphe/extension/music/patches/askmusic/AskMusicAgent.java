package app.morphe.extension.music.patches.askmusic;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Date;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Random;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.music.settings.preference.AskMusicConfigPreference;

public final class AskMusicAgent {

    public static final String DEFAULT_GEMINI_MODEL = "gemini-3.5-flash-lite";
    private static final String GEMINI_ENDPOINT_TEMPLATE =
            "https://generativelanguage.googleapis.com/v1beta/models/%s:generateContent";
    private static final int CONNECT_TIMEOUT_MS = 20_000;
    private static final int MAX_CONTEXT_TURNS = 8;
    private static final int MAX_TOOL_ROUNDS = 3;

    private static final String[] RANDOM_VIBE_SEEDS = {
            "soulful late-night acoustic ballad",
            "upbeat retro 90s nostalgia",
            "dreamy synth-pop & midnight drive",
            "energetic modern Bollywood & indie fusion",
            "feel-good sunny weekend pop",
            "deep emotional piano & vocal gem",
            "chill lo-fi jazz & R&B groove",
            "iconic movie soundtrack masterpiece",
            "trending global viral hit"
    };

    public interface ProgressListener {
        void onStatus(String status);
    }

    private static final class HttpStatusException extends IOException {
        final int statusCode;

        HttpStatusException(int statusCode, String message) {
            super(message);
            this.statusCode = statusCode;
        }
    }

    private final String providerMode;
    private final String modelId;
    private final String thinkingEffort;

    public AskMusicAgent() {
        this(
                Settings.ASK_MUSIC_PROVIDER_MODE.get(),
                getActiveModelStatic(),
                Settings.ASK_MUSIC_THINKING_EFFORT.get()
        );
    }

    public AskMusicAgent(String providerMode, String modelId, String thinkingEffort) {
        this.providerMode = "openai".equalsIgnoreCase(providerMode) ? "openai" : "gemini";
        this.modelId = (modelId == null || modelId.trim().isEmpty()) ? DEFAULT_GEMINI_MODEL : modelId.trim();
        this.thinkingEffort = normalizeEffort(thinkingEffort);
    }

    public static boolean isOpenAiMode() {
        return "openai".equalsIgnoreCase(Settings.ASK_MUSIC_PROVIDER_MODE.get());
    }

    public static String getActiveModelStatic() {
        String m = isOpenAiMode() ? Settings.ASK_MUSIC_OPENAI_MODEL.get() : Settings.ASK_MUSIC_GEMINI_MODEL.get();
        return (m == null || m.trim().isEmpty())
                ? (isOpenAiMode() ? "gpt-4o-mini" : DEFAULT_GEMINI_MODEL) : m.trim();
    }

    public static String getActiveApiKeyStatic() {
        return (isOpenAiMode() ? Settings.ASK_MUSIC_OPENAI_API_KEY.get() : Settings.ASK_MUSIC_GEMINI_API_KEY.get()).trim();
    }

    public static String getTierDisplayTitle() {
        String model = getActiveModelStatic();
        if (!supportsThinking(model)) return "Ask Music";
        switch (normalizeEffort(Settings.ASK_MUSIC_THINKING_EFFORT.get())) {
            case "medium": return "Ask Music Plus";
            case "high": return "Ask Music Pro";
            case "xhigh": return "Ask Music Ultra";
            default: return "Ask Music";
        }
    }

    public static boolean supportsThinking(@Nullable String model) {
        if (model == null) return false;
        String m = model.toLowerCase(Locale.US);
        if (m.contains("tts") || m.contains("lyria") || m.contains("embedding") || m.contains("imagen")) {
            return false;
        }
        return m.contains("gemini-2.5") || m.contains("gemini-3") || m.contains("gemini-4")
                || m.contains("thinking") || m.contains("reasoner")
                || m.contains("deepseek-r1") || m.contains("o1") || m.contains("o3") || m.contains("o4")
                || m.contains("gpt-5") || m.contains("claude-3-7") || m.contains("claude-sonnet-4")
                || m.contains("claude-opus-4");
    }

    public static boolean supportsExtraHigh(@Nullable String model) {
        if (model == null) return false;
        String m = model.toLowerCase(Locale.US);
        return m.contains("gemini-4") || m.contains("o3") || m.contains("o4")
                || m.contains("gpt-5") || m.contains("opus-4");
    }

    private static String normalizeEffort(@Nullable String raw) {
        if (raw == null) return "low";
        String e = raw.trim().toLowerCase(Locale.US);
        if (e.equals("medium") || e.equals("high") || e.equals("xhigh") || e.equals("eh")) {
            return e.equals("eh") ? "xhigh" : e;
        }
        return "low";
    }

    private int getReadTimeoutMs() {
        switch (thinkingEffort) {
            case "medium": return 120_000;
            case "high": return 180_000;
            case "xhigh": return 240_000;
            default: return 75_000;
        }
    }

    public AskMusicModels.AgentReply chat(
            String apiKey,
            List<AskMusicModels.ChatTurn> fullHistory,
            int defaultTrackCount,
            String personalMemoryBlock,
            @Nullable NowPlayingInfo nowPlaying,
            @Nullable ProgressListener progress) throws IOException, JSONException {

        if (!"openai".equals(providerMode) && (apiKey == null || apiKey.trim().isEmpty())) {
            throw new IllegalArgumentException("Gemini API key is missing.");
        }
        if (fullHistory == null || fullHistory.isEmpty()) {
            throw new IllegalArgumentException("Message cannot be empty.");
        }

        int start = Math.max(0, fullHistory.size() - MAX_CONTEXT_TURNS);
        List<AskMusicModels.ChatTurn> history = fullHistory.subList(start, fullHistory.size());
        int safeCount = Math.max(5, Math.min(defaultTrackCount, 30));

        Date now = new Date();
        String todayDate = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(now);
        String timeContext = describeLocalTime(now);
        String randomVibe = RANDOM_VIBE_SEEDS[new Random().nextInt(RANDOM_VIBE_SEEDS.length)];

        String systemPrompt = buildSystemPrompt(todayDate, timeContext, randomVibe, safeCount, personalMemoryBlock, nowPlaying);

        ToolExecutionState toolState = new ToolExecutionState();
        String rawJson = "openai".equals(providerMode)
                ? runOpenAiAgentLoop(apiKey, systemPrompt, history, toolState, progress)
                : runGeminiAgentLoop(apiKey, systemPrompt, history, toolState, progress);

        return parseFinalReply(rawJson, history.get(history.size() - 1).text, toolState);
    }

    private String buildSystemPrompt(String todayDate, String timeContext, String randomVibe,
                                     int defaultCount, String memoryBlock, @Nullable NowPlayingInfo nowPlaying) {
        StringBuilder sb = new StringBuilder();
        sb.append("You are 'Morphe Ask Music', a perceptive AI music companion inside YouTube Music.\n")
          .append("Context: ").append(todayDate).append(", ").append(timeContext).append(".\n")
          .append("NEVER use emojis anywhere. NEVER invent songs, videoIds, or lyrics.\n");

        if (nowPlaying != null && nowPlaying.hasTrackDetails()) {
            sb.append("Live Currently Playing Track: ").append(nowPlaying.toPromptContext()).append("\n")
              .append("If the user asks about 'this song', 'current track', 'lyrics', or 'songs like this', use this live track directly.\n");
        }

        if (memoryBlock != null && !memoryBlock.trim().isEmpty()) {
            sb.append("User Memory (use ONLY for tastes/playlists, NEVER to bias unknown mystery song guesses):\n")
              .append(memoryBlock.trim()).append("\n");
        }

        sb.append("Tools available:\n")
          .append("- search_ytm(query, includeVideos): ALWAYS call this when finding specific songs, theme songs, music videos, or building playlists. ")
          .append("Convert non-Latin queries or conversational requests into clean search keywords (fixing spelling/transliteration typos), ")
          .append("set includeVideos=true for drama/movie themes, covers, live versions, or non-album tracks. ")
          .append("Copy the EXACT verified 'videoId', 'title', and 'artist' from tool results into tracks[].\n")
          .append("- fetch_lyrics(title, artist, videoId): ALWAYS call this before writing lyricsMeaning when user asks for lyrics or meaning.\n")
          .append("- search_lyric_snippet(snippet): Call when user pastes lyric lines asking to identify a song.\n")
          .append("- get_now_playing(): Call if you need fresh live track status.\n\n")
          .append("Reply ONLY with valid JSON matching this schema:\n")
          .append("{\n")
          .append("  \"assistantMessage\": string (in user's language),\n")
          .append("  \"responseMode\": \"chat\" | \"single_track\" | \"playlist\" | \"clarify\",\n")
          .append("  \"playlistTitle\": string,\n")
          .append("  \"playlistDescription\": string,\n")
          .append("  \"accentColorHex\": string,\n")
          .append("  \"tracks\": [{\"title\": string, \"artist\": string, \"videoId\": string, \"searchQuery\": string, \"reason\": string}],\n")
          .append("  \"questions\": [{\"q\": string, \"opts\": [string]}],\n")
          .append("  \"lyricsMeaning\": string,\n")
          .append("  \"showMeaningFirst\": boolean,\n")
          .append("  \"memoryToSave\": string\n")
          .append("}\n")
          .append("Mode Rules:\n")
          .append("- 'chat': Greetings (introduce as Morphe Ask Music + 1 fresh recommendation from vibe '").append(randomVibe)
          .append("'), Q&A/story/fact-checks, lyrics explanations (with verified lyrics fetched via fetch_lyrics), or when clues remain too vague.\n")
          .append("- 'clarify': When user describes an unknown song with ONLY broad vague clues (no title/lyrics/artist), return 1-2 short multiple-choice questions (last option 'Not sure').\n")
          .append("- 'single_track': When 1 specific song/theme is identified and verified via search_ytm (put 1 track in tracks[] with its exact videoId).\n")
          .append("- 'playlist': When user requests a mix/playlist/multiple songs (default ").append(defaultCount).append(" tracks; verify tracks via search_ytm).\n");

        return sb.toString();
    }

    // -------------------------------------------------------------------------
    // Gemini Native Tool Loop (Preserves thoughtSignature parts verbatim)
    // -------------------------------------------------------------------------

    private String runGeminiAgentLoop(String apiKey, String systemPrompt,
                                      List<AskMusicModels.ChatTurn> history,
                                      ToolExecutionState toolState,
                                      @Nullable ProgressListener progress) throws IOException, JSONException {
        JSONArray contents = new JSONArray();
        for (int i = 0; i < history.size(); i++) {
            AskMusicModels.ChatTurn turn = history.get(i);
            JSONArray parts = new JSONArray();
            if (turn.imageBase64 != null && !turn.imageBase64.isEmpty()) {
                parts.put(new JSONObject().put("inlineData", new JSONObject()
                        .put("mimeType", "image/jpeg")
                        .put("data", turn.imageBase64)));
            }
            String text = (i < history.size() - 1) ? compressPastTurn(turn) : turn.text;
            parts.put(new JSONObject().put("text", text));
            contents.put(new JSONObject().put("role", turn.role).put("parts", parts));
        }

        JSONArray tools = buildGeminiTools();

        for (int round = 0; round <= MAX_TOOL_ROUNDS; round++) {
            JSONObject root = new JSONObject();
            root.put("systemInstruction", new JSONObject().put("parts",
                    new JSONArray().put(new JSONObject().put("text", systemPrompt))));
            root.put("contents", contents);

            JSONObject genConfig = new JSONObject();
            applyGeminiThinkingConfig(genConfig, thinkingEffort);
            if (round == MAX_TOOL_ROUNDS) {
                genConfig.put("responseMimeType", "application/json");
            } else {
                root.put("tools", tools);
            }
            root.put("generationConfig", genConfig);

            String respBody = executeGeminiPostWithRetry(apiKey, root.toString(), thinkingEffort);
            JSONObject respJson = new JSONObject(respBody);

            JSONArray candidates = respJson.optJSONArray("candidates");
            if (candidates == null || candidates.length() == 0) {
                throw new IOException("Gemini returned empty candidates.");
            }
            JSONObject modelContent = candidates.getJSONObject(0).optJSONObject("content");
            if (modelContent == null) {
                throw new IOException("Gemini returned empty content.");
            }

            JSONArray modelParts = modelContent.optJSONArray("parts");
            List<JSONObject> functionCalls = new ArrayList<>();
            if (modelParts != null) {
                for (int i = 0; i < modelParts.length(); i++) {
                    JSONObject p = modelParts.optJSONObject(i);
                    if (p != null && p.has("functionCall")) {
                        functionCalls.add(p.getJSONObject("functionCall"));
                    }
                }
            }

            if (functionCalls.isEmpty() || round == MAX_TOOL_ROUNDS) {
                return extractTextFromParts(modelParts);
            }

            // Preserve the exact modelContent (including thoughtSignature!) for Gemini 3+
            contents.put(modelContent);

            JSONArray responseParts = new JSONArray();
            for (JSONObject call : functionCalls) {
                String fnName = call.optString("name", "");
                JSONObject fnArgs = call.optJSONObject("args");
                if (fnArgs == null) fnArgs = new JSONObject();

                notifyProgress(progress, describeToolAction(fnName, fnArgs));
                JSONObject result = executeTool(fnName, fnArgs, toolState);

                responseParts.put(new JSONObject().put("functionResponse", new JSONObject()
                        .put("name", fnName)
                        .put("response", result)));
            }
            contents.put(new JSONObject().put("role", "user").put("parts", responseParts));
        }

        return "{}";
    }

    // -------------------------------------------------------------------------
    // OpenAI-Compatible Tool Loop (with automatic tool-less fallback on HTTP 400)
    // -------------------------------------------------------------------------

    private String runOpenAiAgentLoop(String apiKey, String systemPrompt,
                                      List<AskMusicModels.ChatTurn> history,
                                      ToolExecutionState toolState,
                                      @Nullable ProgressListener progress) throws IOException, JSONException {
        JSONArray messages = new JSONArray();
        messages.put(new JSONObject().put("role", "system").put("content", systemPrompt));

        for (int i = 0; i < history.size(); i++) {
            AskMusicModels.ChatTurn turn = history.get(i);
            String role = "model".equals(turn.role) ? "assistant" : "user";
            String text = (i < history.size() - 1) ? compressPastTurn(turn) : turn.text;

            if ("user".equals(role) && turn.imageBase64 != null && !turn.imageBase64.isEmpty()) {
                JSONArray contentParts = new JSONArray();
                contentParts.put(new JSONObject().put("type", "text").put("text", text));
                contentParts.put(new JSONObject().put("type", "image_url").put("image_url",
                        new JSONObject().put("url", "data:image/jpeg;base64," + turn.imageBase64)));
                messages.put(new JSONObject().put("role", role).put("content", contentParts));
            } else {
                messages.put(new JSONObject().put("role", role).put("content", text));
            }
        }

        JSONArray openAiTools = buildOpenAiTools();
        boolean useTools = true;

        for (int round = 0; round <= MAX_TOOL_ROUNDS; round++) {
            JSONObject root = new JSONObject();
            root.put("model", modelId);
            root.put("messages", messages);

            if (supportsThinking(modelId)) {
                String eff = ("xhigh".equals(thinkingEffort) && !supportsExtraHigh(modelId))
                        ? "high" : thinkingEffort;
                root.put("reasoning_effort", eff);
            }
            if (useTools && round < MAX_TOOL_ROUNDS) {
                root.put("tools", openAiTools);
            } else {
                root.put("response_format", new JSONObject().put("type", "json_object"));
            }
            applyExtraBody(root, Settings.ASK_MUSIC_OPENAI_EXTRA_BODY.get().trim());

            String body;
            try {
                body = executeOpenAiPostWithRetry(apiKey, root.toString());
            } catch (HttpStatusException ex) {
                if (ex.statusCode == 400 && (root.has("tools") || root.has("response_format") || root.has("reasoning_effort"))) {
                    useTools = false;
                    root.remove("tools");
                    root.remove("response_format");
                    root.remove("reasoning_effort");
                    body = executeOpenAiPostWithRetry(apiKey, root.toString());
                } else {
                    throw ex;
                }
            }

            JSONObject resp = new JSONObject(body);
            JSONArray choices = resp.optJSONArray("choices");
            if (choices == null || choices.length() == 0) {
                throw new IOException("Provider returned empty choices.");
            }
            JSONObject msg = choices.getJSONObject(0).optJSONObject("message");
            if (msg == null) throw new IOException("Provider returned empty message.");

            JSONArray toolCalls = msg.optJSONArray("tool_calls");
            if (toolCalls == null || toolCalls.length() == 0 || round == MAX_TOOL_ROUNDS) {
                return msg.optString("content", "");
            }

            messages.put(msg);
            for (int i = 0; i < toolCalls.length(); i++) {
                JSONObject tc = toolCalls.optJSONObject(i);
                if (tc == null) continue;
                String callId = tc.optString("id", "call_" + i);
                JSONObject fn = tc.optJSONObject("function");
                String fnName = fn == null ? "" : fn.optString("name", "");
                JSONObject fnArgs;
                try {
                    fnArgs = new JSONObject(fn == null ? "{}" : fn.optString("arguments", "{}"));
                } catch (Exception e) {
                    fnArgs = new JSONObject();
                }

                notifyProgress(progress, describeToolAction(fnName, fnArgs));
                JSONObject result = executeTool(fnName, fnArgs, toolState);

                messages.put(new JSONObject()
                        .put("role", "tool")
                        .put("tool_call_id", callId)
                        .put("content", result.toString()));
            }
        }

        return "{}";
    }

    // -------------------------------------------------------------------------
    // Tool Definitions & Execution
    // -------------------------------------------------------------------------

    private static final class ToolExecutionState {
        @Nullable AskMusicModels.LyricsCardData fetchedLyrics;
    }

    private JSONObject executeTool(String name, JSONObject args, ToolExecutionState state) {
        JSONObject out = new JSONObject();
        try {
            switch (name) {
                case "search_ytm": {
                    String q = args.optString("query", "").trim();
                    boolean includeVideos = args.optBoolean("includeVideos", true);
                    List<YtmSearchTool.YtmResult> hits = YtmSearchTool.search(q, includeVideos, 8);
                    JSONArray arr = new JSONArray();
                    for (YtmSearchTool.YtmResult r : hits) arr.put(r.toJson());
                    out.put("results", arr);
                    out.put("count", arr.length());
                    break;
                }
                case "fetch_lyrics": {
                    String title = args.optString("title", "").trim();
                    String artist = args.optString("artist", "").trim();
                    String vid = args.optString("videoId", "").trim();
                    AskMusicModels.LyricsCardData card = AskLyricsEngine.fetchLyrics(title, artist, vid);
                    if (card != null) {
                        state.fetchedLyrics = card;
                        String clipped = card.lyricsText.length() > 3000
                                ? card.lyricsText.substring(0, 3000) + "\n..." : card.lyricsText;
                        out.put("found", true);
                        out.put("provider", card.provider);
                        out.put("title", card.title);
                        out.put("artist", card.artist);
                        out.put("lyrics", clipped);
                    } else {
                        out.put("found", false);
                        out.put("error", "No verified lyrics found.");
                    }
                    break;
                }
                case "search_lyric_snippet": {
                    String snippet = args.optString("snippet", "").trim();
                    List<String> lrc = AskLyricsEngine.searchByLyricSnippet(snippet, 5);
                    List<YtmSearchTool.YtmResult> ytm = YtmSearchTool.search(snippet, true, 5);
                    out.put("lrclibMatches", new JSONArray(lrc));
                    JSONArray ytmArr = new JSONArray();
                    for (YtmSearchTool.YtmResult r : ytm) ytmArr.put(r.toJson());
                    out.put("ytmMatches", ytmArr);
                    break;
                }
                case "get_now_playing": {
                    NowPlayingInfo info = YtmSearchTool.getCurrentPlayingTrack();
                    if (info != null && info.hasTrackDetails()) {
                        out.put("playing", true);
                        out.put("videoId", info.videoId);
                        out.put("title", info.title);
                        out.put("artist", info.artist);
                        out.put("position", NowPlayingInfo.formatMs(info.positionMs));
                        out.put("duration", NowPlayingInfo.formatMs(info.durationMs));
                    } else {
                        out.put("playing", false);
                    }
                    break;
                }
                default:
                    out.put("error", "Unknown tool: " + name);
            }
        } catch (Exception e) {
            try {
                out.put("error", e.getMessage());
            } catch (Exception ignored) {}
        }
        return out;
    }

    private static String describeToolAction(String name, JSONObject args) {
        switch (name) {
            case "search_ytm":
                String q = args.optString("query", "");
                return q.isEmpty() ? "Searching YouTube Music..." : "Searching YouTube Music: " + q + "...";
            case "fetch_lyrics":
                return "Fetching verified lyrics...";
            case "search_lyric_snippet":
                return "Matching lyric lines...";
            case "get_now_playing":
                return "Reading current track...";
            default:
                return "Thinking...";
        }
    }

    private static JSONArray buildGeminiTools() throws JSONException {
        JSONArray decls = new JSONArray();

        decls.put(new JSONObject()
                .put("name", "search_ytm")
                .put("description", "Search YouTube Music for songs and music videos. Returns verified videoId, title, artist, and kind.")
                .put("parameters", new JSONObject()
                        .put("type", "OBJECT")
                        .put("properties", new JSONObject()
                                .put("query", new JSONObject().put("type", "STRING").put("description", "Clean search query keywords."))
                                .put("includeVideos", new JSONObject().put("type", "BOOLEAN").put("description", "True to include music videos/theme songs/live performances.")))
                        .put("required", new JSONArray().put("query"))));

        decls.put(new JSONObject()
                .put("name", "fetch_lyrics")
                .put("description", "Fetch verified lyrics for a song title and artist.")
                .put("parameters", new JSONObject()
                        .put("type", "OBJECT")
                        .put("properties", new JSONObject()
                                .put("title", new JSONObject().put("type", "STRING"))
                                .put("artist", new JSONObject().put("type", "STRING"))
                                .put("videoId", new JSONObject().put("type", "STRING")))
                        .put("required", new JSONArray().put("title"))));

        decls.put(new JSONObject()
                .put("name", "search_lyric_snippet")
                .put("description", "Find songs matching a pasted lyric line or snippet.")
                .put("parameters", new JSONObject()
                        .put("type", "OBJECT")
                        .put("properties", new JSONObject()
                                .put("snippet", new JSONObject().put("type", "STRING")))
                        .put("required", new JSONArray().put("snippet"))));

        decls.put(new JSONObject()
                .put("name", "get_now_playing")
                .put("description", "Get the currently playing song in YouTube Music.")
                .put("parameters", new JSONObject()
                        .put("type", "OBJECT")
                        .put("properties", new JSONObject())));

        return new JSONArray().put(new JSONObject().put("functionDeclarations", decls));
    }

    private static JSONArray buildOpenAiTools() throws JSONException {
        JSONArray geminiDecls = buildGeminiTools().getJSONObject(0).getJSONArray("functionDeclarations");
        JSONArray out = new JSONArray();
        for (int i = 0; i < geminiDecls.length(); i++) {
            JSONObject g = geminiDecls.getJSONObject(i);
            JSONObject params = new JSONObject(g.getJSONObject("parameters").toString().toLowerCase(Locale.US));
            // Restore original property keys while keeping lowercase JSON Schema types
            JSONObject origParams = g.getJSONObject("parameters");
            JSONObject cleanProps = new JSONObject();
            JSONObject origProps = origParams.optJSONObject("properties");
            if (origProps != null) {
                Iterator<String> keys = origProps.keys();
                while (keys.hasNext()) {
                    String k = keys.next();
                    JSONObject prop = new JSONObject(origProps.getJSONObject(k).toString());
                    prop.put("type", prop.optString("type", "string").toLowerCase(Locale.US));
                    cleanProps.put(k, prop);
                }
            }
            params.put("type", "object");
            params.put("properties", cleanProps);
            if (origParams.has("required")) params.put("required", origParams.getJSONArray("required"));

            out.put(new JSONObject()
                    .put("type", "function")
                    .put("function", new JSONObject()
                            .put("name", g.getString("name"))
                            .put("description", g.getString("description"))
                            .put("parameters", params)));
        }
        return out;
    }

    // -------------------------------------------------------------------------
    // Response Parsing & Memory Summarization
    // -------------------------------------------------------------------------

    private AskMusicModels.AgentReply parseFinalReply(String rawText, String userPrompt, ToolExecutionState toolState) {
        String jsonSlice = extractJsonObject(rawText);
        if (!jsonSlice.startsWith("{")) {
            return new AskMusicModels.AgentReply(
                    rawText == null || rawText.trim().isEmpty() ? "Here is what I found." : rawText.trim(),
                    "chat", null, null, toolState.fetchedLyrics, Collections.emptyList(), "", rawText == null ? "" : rawText);
        }

        try {
            JSONObject parsed = new JSONObject(jsonSlice);
            String assistantMessage = parsed.optString("assistantMessage", "Here is what I found.");
            String responseMode = parsed.optString("responseMode", "chat").trim().toLowerCase(Locale.US);
            String memoryToSave = parsed.optString("memoryToSave", "").trim();
            String lyricsMeaning = parsed.optString("lyricsMeaning", "").trim();
            boolean showMeaningFirst = parsed.optBoolean("showMeaningFirst", false);

            List<AskMusicModels.ClarifyQuestion> clarifyQuestions = new ArrayList<>();
            JSONArray qArr = parsed.optJSONArray("questions");
            if ("clarify".equals(responseMode) && qArr != null) {
                for (int i = 0; i < Math.min(3, qArr.length()); i++) {
                    JSONObject qo = qArr.optJSONObject(i);
                    if (qo == null) continue;
                    String qText = qo.optString("q", qo.optString("question", "")).trim();
                    JSONArray optsArr = qo.optJSONArray("opts");
                    if (optsArr == null) optsArr = qo.optJSONArray("options");
                    List<String> opts = new ArrayList<>();
                    if (optsArr != null) {
                        for (int j = 0; j < Math.min(5, optsArr.length()); j++) {
                            String opt = optsArr.optString(j, "").trim();
                            if (!opt.isEmpty()) opts.add(opt);
                        }
                    }
                    if (!qText.isEmpty() && !opts.isEmpty()) {
                        clarifyQuestions.add(new AskMusicModels.ClarifyQuestion(qText, opts));
                    }
                }
            }

            List<AskMusicModels.TrackItem> tracks = new ArrayList<>();
            JSONArray tracksArr = parsed.optJSONArray("tracks");
            if (tracksArr != null && !"clarify".equals(responseMode)) {
                for (int i = 0; i < tracksArr.length(); i++) {
                    AskMusicModels.TrackItem item = AskMusicModels.TrackItem.fromJson(tracksArr.optJSONObject(i));
                    if (item != null) tracks.add(item);
                }
            }

            AskMusicModels.PlaylistData playlist = null;
            AskMusicModels.TrackItem singleTrack = null;

            if ("single_track".equals(responseMode) && !tracks.isEmpty()) {
                singleTrack = tracks.get(0);
            } else if ("playlist".equals(responseMode) && !tracks.isEmpty()) {
                if (tracks.size() == 1 && !userPrompt.toLowerCase(Locale.US).contains("playlist")) {
                    singleTrack = tracks.get(0);
                } else {
                    playlist = new AskMusicModels.PlaylistData(
                            parsed.optString("playlistTitle", "Ask Music Mix"),
                            parsed.optString("playlistDescription", ""),
                            parsed.optString("accentColorHex", "#A855F7"),
                            tracks
                    );
                }
            }

            AskMusicModels.LyricsCardData finalLyrics = null;
            if (toolState.fetchedLyrics != null) {
                finalLyrics = new AskMusicModels.LyricsCardData(
                        toolState.fetchedLyrics.title,
                        toolState.fetchedLyrics.artist,
                        toolState.fetchedLyrics.provider,
                        toolState.fetchedLyrics.lyricsText,
                        lyricsMeaning,
                        toolState.fetchedLyrics.videoId,
                        showMeaningFirst
                );
            }

            return new AskMusicModels.AgentReply(
                    assistantMessage, responseMode, playlist, singleTrack,
                    finalLyrics, clarifyQuestions, memoryToSave, jsonSlice);
        } catch (Exception e) {
            return new AskMusicModels.AgentReply(
                    rawText, "chat", null, null, toolState.fetchedLyrics, Collections.emptyList(), "", rawText);
        }
    }

    public String summarizeMemory(String apiKey, List<String> memories) throws IOException, JSONException {
        if (memories == null || memories.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (String m : memories) sb.append("- ").append(m).append("\n");

        String sys = "Summarize the user's music preferences into 2 concise sentences in plain text.";
        String usr = "Notes:\n" + sb;

        if ("openai".equals(providerMode)) {
            JSONObject req = new JSONObject()
                    .put("model", modelId)
                    .put("messages", new JSONArray()
                            .put(new JSONObject().put("role", "system").put("content", sys))
                            .put(new JSONObject().put("role", "user").put("content", usr)));
            return extractOpenAiText(new JSONObject(executeOpenAiPostWithRetry(apiKey, req.toString()))).trim();
        } else {
            JSONObject req = new JSONObject()
                    .put("systemInstruction", new JSONObject().put("parts",
                            new JSONArray().put(new JSONObject().put("text", sys))))
                    .put("contents", new JSONArray().put(new JSONObject()
                            .put("role", "user")
                            .put("parts", new JSONArray().put(new JSONObject().put("text", usr)))));
            JSONObject resp = new JSONObject(executeGeminiPostWithRetry(apiKey, req.toString(), "low"));
            JSONArray cands = resp.optJSONArray("candidates");
            if (cands == null || cands.length() == 0) return "";
            JSONObject content = cands.getJSONObject(0).optJSONObject("content");
            return extractTextFromParts(content == null ? null : content.optJSONArray("parts")).trim();
        }
    }

    public static List<String> fetchAvailableModels() throws IOException, JSONException {
        String mode = Settings.ASK_MUSIC_PROVIDER_MODE.get();
        List<String> recommended = new ArrayList<>();
        List<String> others = new ArrayList<>();

        if ("openai".equalsIgnoreCase(mode)) {
            String urlStr = AskMusicConfigPreference.toModelsUrl(Settings.ASK_MUSIC_OPENAI_BASE_URL.get());
            String key = Settings.ASK_MUSIC_OPENAI_API_KEY.get().trim();
            HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
            try {
                conn.setRequestMethod("GET");
                conn.setConnectTimeout(12_000);
                conn.setReadTimeout(12_000);
                if (!key.isEmpty()) conn.setRequestProperty("Authorization", "Bearer " + key);
                applyExtraHeaders(conn, Settings.ASK_MUSIC_OPENAI_EXTRA_HEADERS.get().trim());

                int status = conn.getResponseCode();
                String body = readStream(status >= 200 && status < 300 ? conn.getInputStream() : conn.getErrorStream());
                if (status < 200 || status >= 300) throw new IOException("Failed (" + status + "): " + body);

                JSONObject root = new JSONObject(body);
                JSONArray data = root.has("data") ? root.optJSONArray("data") : root.optJSONArray("models");
                if (data != null) {
                    for (int i = 0; i < data.length(); i++) {
                        JSONObject item = data.optJSONObject(i);
                        if (item == null) continue;
                        String id = item.optString("id", item.optString("name", "")).trim();
                        if (id.isEmpty()) continue;
                        if (isNoiseModel(id)) others.add(id);
                        else recommended.add(id);
                    }
                }
            } finally {
                conn.disconnect();
            }
        } else {
            String key = Settings.ASK_MUSIC_GEMINI_API_KEY.get().trim();
            if (key.isEmpty()) throw new IllegalArgumentException("Set your Gemini API key first.");
            HttpURLConnection conn = (HttpURLConnection) new URL(
                    "https://generativelanguage.googleapis.com/v1beta/models?pageSize=100").openConnection();
            try {
                conn.setRequestMethod("GET");
                conn.setConnectTimeout(12_000);
                conn.setReadTimeout(12_000);
                conn.setRequestProperty("x-goog-api-key", key);

                int status = conn.getResponseCode();
                String body = readStream(status >= 200 && status < 300 ? conn.getInputStream() : conn.getErrorStream());
                if (status < 200 || status >= 300) throw new IOException("Failed (" + status + "): " + body);

                JSONArray models = new JSONObject(body).optJSONArray("models");
                if (models != null) {
                    for (int i = 0; i < models.length(); i++) {
                        JSONObject item = models.optJSONObject(i);
                        if (item == null) continue;
                        JSONArray methods = item.optJSONArray("supportedGenerationMethods");
                        if (!containsString(methods, "generateContent")) continue;
                        String name = item.optString("name", "").trim();
                        if (name.startsWith("models/")) name = name.substring("models/".length());
                        if (name.isEmpty()) continue;
                        if (isNoiseModel(name)) others.add(name);
                        else recommended.add(name);
                    }
                }
            } finally {
                conn.disconnect();
            }
        }

        Collections.reverse(recommended);
        recommended.addAll(others);
        return recommended;
    }

    // -------------------------------------------------------------------------
    // HTTP & Helpers
    // -------------------------------------------------------------------------

    private String executeGeminiPostWithRetry(String apiKey, String jsonBody, String effort) throws IOException {
        try {
            return executeGeminiPost(apiKey, jsonBody);
        } catch (HttpStatusException ex) {
            if (ex.statusCode == 503 || ex.statusCode == 502 || ex.statusCode == 504 || ex.statusCode == 429) {
                try { Thread.sleep(1600); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
                return executeGeminiPost(apiKey, jsonBody);
            }
            throw ex;
        }
    }

    private String executeOpenAiPostWithRetry(String apiKey, String jsonBody) throws IOException {
        try {
            return executeOpenAiPost(apiKey, jsonBody);
        } catch (HttpStatusException ex) {
            if (ex.statusCode == 503 || ex.statusCode == 502 || ex.statusCode == 504 || ex.statusCode == 429) {
                try { Thread.sleep(1600); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
                return executeOpenAiPost(apiKey, jsonBody);
            }
            throw ex;
        }
    }

    private String executeGeminiPost(String apiKey, String jsonBody) throws IOException {
        String cleanModel = modelId.startsWith("models/") ? modelId.substring("models/".length()) : modelId;
        URL url = new URL(String.format(GEMINI_ENDPOINT_TEMPLATE, cleanModel));
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        try {
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(getReadTimeoutMs());
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            conn.setRequestProperty("x-goog-api-key", apiKey.trim());

            try (OutputStream os = conn.getOutputStream()) {
                os.write(jsonBody.getBytes(StandardCharsets.UTF_8));
            }
            int status = conn.getResponseCode();
            InputStream stream = (status >= 200 && status < 300) ? conn.getInputStream() : conn.getErrorStream();
            String body = readStream(stream);
            if (status < 200 || status >= 300) throw new HttpStatusException(status, "Gemini error (" + status + "): " + body);
            return body;
        } finally {
            conn.disconnect();
        }
    }

    private String executeOpenAiPost(String apiKey, String jsonBody) throws IOException {
        String baseUrl = Settings.ASK_MUSIC_OPENAI_BASE_URL.get().trim();
        if (baseUrl.isEmpty()) baseUrl = "https://api.openai.com/v1/chat/completions";

        HttpURLConnection conn = (HttpURLConnection) new URL(baseUrl).openConnection();
        try {
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(getReadTimeoutMs());
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            if (apiKey != null && !apiKey.trim().isEmpty()) {
                conn.setRequestProperty("Authorization", "Bearer " + apiKey.trim());
            }
            applyExtraHeaders(conn, Settings.ASK_MUSIC_OPENAI_EXTRA_HEADERS.get().trim());

            try (OutputStream os = conn.getOutputStream()) {
                os.write(jsonBody.getBytes(StandardCharsets.UTF_8));
            }
            int status = conn.getResponseCode();
            InputStream stream = (status >= 200 && status < 300) ? conn.getInputStream() : conn.getErrorStream();
            String body = readStream(stream);
            if (status < 200 || status >= 300) throw new HttpStatusException(status, "API error (" + status + "): " + body);
            return body;
        } finally {
            conn.disconnect();
        }
    }

    private void applyGeminiThinkingConfig(JSONObject genConfig, String effort) throws JSONException {
        if (!supportsThinking(modelId)) return;
        String m = modelId.toLowerCase(Locale.US);
        if (m.contains("gemini-2.5")) {
            int budget = switch (effort) {
                case "medium" -> 8192;
                case "high" -> 16384;
                case "xhigh" -> 24576;
                default -> 1024;
            };
            genConfig.put("thinkingConfig", new JSONObject().put("thinkingBudget", budget));
        } else {
            String level = ("xhigh".equals(effort) && !supportsExtraHigh(modelId)) ? "high" : effort;
            genConfig.put("thinkingConfig", new JSONObject().put("thinkingLevel", level));
        }
    }

    private static String compressPastTurn(AskMusicModels.ChatTurn turn) {
        String text = turn.text.trim();
        if (!"model".equals(turn.role) || !text.startsWith("{")) return text;
        try {
            JSONObject obj = new JSONObject(extractJsonObject(text));
            StringBuilder sb = new StringBuilder();
            String msg = obj.optString("assistantMessage", "").trim();
            if (!msg.isEmpty()) sb.append(msg);
            JSONArray tracks = obj.optJSONArray("tracks");
            if (tracks != null && tracks.length() > 0) {
                sb.append(" [Tracks: ");
                for (int i = 0; i < Math.min(5, tracks.length()); i++) {
                    JSONObject t = tracks.optJSONObject(i);
                    if (t != null) {
                        if (i > 0) sb.append(", ");
                        sb.append(t.optString("title", "")).append(" - ").append(t.optString("artist", ""));
                    }
                }
                sb.append("]");
            }
            return sb.length() > 0 ? sb.toString() : text;
        } catch (Exception ignored) {
            return text;
        }
    }

    private static String describeLocalTime(Date now) {
        Calendar cal = Calendar.getInstance();
        cal.setTime(now);
        int hour = cal.get(Calendar.HOUR_OF_DAY);
        String period = (hour >= 5 && hour < 12) ? "Morning"
                : (hour < 17) ? "Afternoon"
                : (hour < 21) ? "Evening" : "Late Night";
        return new SimpleDateFormat("HH:mm", Locale.US).format(now) + " (" + period + ")";
    }

    private static void notifyProgress(@Nullable ProgressListener progress, String status) {
        if (progress != null) progress.onStatus(status);
    }

    private static String extractTextFromParts(@Nullable JSONArray parts) {
        if (parts == null) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.length(); i++) {
            JSONObject p = parts.optJSONObject(i);
            if (p != null && p.has("text") && !p.optBoolean("thought", false)) {
                sb.append(p.optString("text", ""));
            }
        }
        return sb.toString();
    }

    private static String extractOpenAiText(JSONObject resp) {
        JSONArray choices = resp.optJSONArray("choices");
        if (choices == null || choices.length() == 0) return "";
        JSONObject msg = choices.optJSONObject(0).optJSONObject("message");
        return msg == null ? "" : msg.optString("content", "");
    }

    private static String extractJsonObject(@Nullable String raw) {
        if (raw == null) return "";
        String t = raw.trim();
        int s = t.indexOf('{');
        int e = t.lastIndexOf('}');
        return (s >= 0 && e > s) ? t.substring(s, e + 1) : t;
    }

    private static boolean isNoiseModel(String name) {
        String n = name.toLowerCase(Locale.US);
        return n.contains("tts") || n.contains("lyria") || n.contains("embedding")
                || n.contains("imagen") || n.contains("robotics")
                || n.contains("computer-use") || n.contains("aqa");
    }

    private static boolean containsString(@Nullable JSONArray arr, String target) {
        if (arr == null) return false;
        for (int i = 0; i < arr.length(); i++) {
            if (target.equals(arr.optString(i))) return true;
        }
        return false;
    }

    private static void applyExtraHeaders(HttpURLConnection conn, String headersJson) {
        if (headersJson.isEmpty()) return;
        try {
            JSONObject hdrs = new JSONObject(headersJson);
            Iterator<String> keys = hdrs.keys();
            while (keys.hasNext()) {
                String k = keys.next();
                String v = hdrs.optString(k, "");
                if (!v.isEmpty()) conn.setRequestProperty(k, v);
            }
        } catch (Exception ignored) {}
    }

    private static void applyExtraBody(JSONObject root, String extraBodyJson) {
        if (extraBodyJson.isEmpty()) return;
        try {
            JSONObject extra = new JSONObject(extraBodyJson);
            Iterator<String> keys = extra.keys();
            while (keys.hasNext()) {
                String k = keys.next();
                if ("model".equals(k) || "messages".equals(k)) continue;
                root.put(k, extra.get(k));
            }
        } catch (Exception ignored) {}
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
