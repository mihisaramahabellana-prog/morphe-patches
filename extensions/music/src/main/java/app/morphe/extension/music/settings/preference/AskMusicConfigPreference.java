package app.morphe.extension.music.settings.preference;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.util.AttributeSet;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.preference.Preference;

import java.util.Collections;
import java.util.concurrent.Executors;

import app.morphe.extension.music.patches.askmusic.AskMusicAgent;
import app.morphe.extension.music.patches.askmusic.AskMusicModels;
import app.morphe.extension.music.settings.Settings;

@SuppressWarnings("unused")
public class AskMusicConfigPreference extends Preference {

    public AskMusicConfigPreference(@NonNull Context context, @Nullable AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
        init();
    }

    public AskMusicConfigPreference(@NonNull Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init();
    }

    public AskMusicConfigPreference(@NonNull Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    public AskMusicConfigPreference(@NonNull Context context) {
        super(context);
        init();
    }

    private void init() {
        setOnPreferenceClickListener(preference -> {
            showConfigDialog(getContext());
            return true;
        });
    }

    public static String toModelsUrl(String baseUrl) {
        String u = (baseUrl == null || baseUrl.trim().isEmpty())
                ? "https://api.openai.com/v1/chat/completions" : baseUrl.trim();
        if (u.endsWith("/chat/completions")) {
            return u.substring(0, u.length() - "/chat/completions".length()) + "/models";
        }
        if (u.endsWith("/completions")) {
            return u.substring(0, u.length() - "/completions".length()) + "/models";
        }
        if (u.endsWith("/")) return u + "models";
        return u + "/models";
    }

    public static void showConfigDialog(Context context) {
        Handler mainHandler = new Handler(Looper.getMainLooper());
        final boolean[] isOpenAi = {"openai".equalsIgnoreCase(Settings.ASK_MUSIC_PROVIDER_MODE.get())};

        LinearLayout container = new LinearLayout(context);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(dp(context, 18), dp(context, 18), dp(context, 18), dp(context, 12));
        container.setBackgroundColor(Color.parseColor("#120F1D"));

        TextView title = new TextView(context);
        title.setText("Ask Music Provider Config");
        title.setTextColor(Color.WHITE);
        title.setTextSize(17);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        container.addView(title);

        LinearLayout modeRow = new LinearLayout(context);
        modeRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams mrLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mrLp.topMargin = dp(context, 10);
        mrLp.bottomMargin = dp(context, 10);

        TextView geminiTab = makeChip(context, "Gemini Native", !isOpenAi[0]);
        TextView openAiTab = makeChip(context, "OpenAI Compatible", isOpenAi[0]);
        modeRow.addView(geminiTab, weightLp(context, 1f, 0, 6));
        modeRow.addView(openAiTab, weightLp(context, 1f, 0, 0));
        container.addView(modeRow, mrLp);

        ScrollView scroll = new ScrollView(context);
        LinearLayout form = new LinearLayout(context);
        form.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(form);
        container.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(context, 380)));

        // Gemini section
        LinearLayout geminiSection = new LinearLayout(context);
        geminiSection.setOrientation(LinearLayout.VERTICAL);
        EditText gemKey = addField(context, geminiSection, "Gemini API Key",
                Settings.ASK_MUSIC_GEMINI_API_KEY.get(), "AIza...", true);
        EditText gemModel = addField(context, geminiSection, "Gemini Model",
                Settings.ASK_MUSIC_GEMINI_MODEL.get(), AskMusicAgent.DEFAULT_GEMINI_MODEL, false);
        form.addView(geminiSection);

        // OpenAI section
        LinearLayout openAiSection = new LinearLayout(context);
        openAiSection.setOrientation(LinearLayout.VERTICAL);

        TextView presetLabel = makeFieldLabel(context, "Quick Service Presets");
        openAiSection.addView(presetLabel);
        LinearLayout presetRow = new LinearLayout(context);
        presetRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams prLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        prLp.bottomMargin = dp(context, 8);

        EditText oaUrl = addField(context, openAiSection, "Base URL (Chat Completions)",
                Settings.ASK_MUSIC_OPENAI_BASE_URL.get(), "https://api.openai.com/v1/chat/completions", false);
        EditText oaKey = addField(context, openAiSection, "API Key",
                Settings.ASK_MUSIC_OPENAI_API_KEY.get(), "sk-...", true);
        EditText oaModel = addField(context, openAiSection, "Model ID",
                Settings.ASK_MUSIC_OPENAI_MODEL.get(), "gpt-4o-mini", false);
        EditText oaHeaders = addField(context, openAiSection, "Extra Headers JSON (Optional)",
                Settings.ASK_MUSIC_OPENAI_EXTRA_HEADERS.get(), "{\"X-Title\":\"Morphe\"}", false);
        EditText oaBody = addField(context, openAiSection, "Extra Body JSON (Optional)",
                Settings.ASK_MUSIC_OPENAI_EXTRA_BODY.get(), "{\"temperature\":0.7}", false);

        addPreset(context, presetRow, "OpenAI", () -> {
            oaUrl.setText("https://api.openai.com/v1/chat/completions");
            oaModel.setText("gpt-4o-mini");
        });
        addPreset(context, presetRow, "OpenRouter", () -> {
            oaUrl.setText("https://openrouter.ai/api/v1/chat/completions");
            oaModel.setText("google/gemini-2.5-flash");
        });
        addPreset(context, presetRow, "Groq", () -> {
            oaUrl.setText("https://api.groq.com/openai/v1/chat/completions");
            oaModel.setText("llama-3.3-70b-versatile");
        });
        addPreset(context, presetRow, "Ollama", () -> {
            oaUrl.setText("http://127.0.0.1:11434/v1/chat/completions");
            oaModel.setText("llama3.2");
        });
        openAiSection.addView(presetRow, 1, prLp);
        form.addView(openAiSection);

        // Live Test Connection button + status
        TextView testBtn = new TextView(context);
        testBtn.setText("▶ Test Connection");
        testBtn.setTextColor(Color.WHITE);
        testBtn.setTextSize(13);
        testBtn.setTypeface(Typeface.DEFAULT_BOLD);
        testBtn.setGravity(Gravity.CENTER);
        testBtn.setPadding(dp(context, 12), dp(10), dp(12), dp(10));
        GradientDrawable testBg = new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{Color.parseColor("#7C3AED"), Color.parseColor("#EC4899")});
        testBg.setCornerRadius(dp(12));
        testBtn.setBackground(testBg);
        LinearLayout.LayoutParams tbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tbLp.topMargin = dp(6);
        tbLp.bottomMargin = dp(8);
        form.addView(testBtn, tbLp);

        TextView testStatus = new TextView(context);
        testStatus.setTextColor(Color.parseColor("#C4B5FD"));
        testStatus.setTextSize(11.5f);
        testStatus.setVisibility(View.GONE);
        form.addView(testStatus);

        // YouTube Data API v3 Sync Section
        TextView ytHeader = new TextView(context);
        ytHeader.setText("YouTube Data API v3 Sync (Optional)");
        ytHeader.setTextColor(Color.parseColor("#F472B6"));
        ytHeader.setTextSize(13);
        ytHeader.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams yhLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        yhLp.topMargin = dp(12);
        yhLp.bottomMargin = dp(4);
        form.addView(ytHeader, yhLp);

        EditText ytApiKey = addField(context, form, "YouTube API Key",
                Settings.ASK_MUSIC_YT_API_KEY.get(), "Optional", true);
        EditText ytOauth = addField(context, form, "YouTube OAuth Bearer Token",
                Settings.ASK_MUSIC_YT_OAUTH_TOKEN.get(), "ya29...", true);
        EditText ytPrivacy = addField(context, form, "Playlist Privacy (private / unlisted / public)",
                Settings.ASK_MUSIC_YT_PRIVACY.get(), "private", false);

        Runnable syncVisibility = () -> {
            geminiSection.setVisibility(isOpenAi[0] ? View.GONE : View.VISIBLE);
            openAiSection.setVisibility(isOpenAi[0] ? View.VISIBLE : View.GONE);
            styleChip(context, geminiTab, !isOpenAi[0]);
            styleChip(context, openAiTab, isOpenAi[0]);
        };
        syncVisibility.run();

        geminiTab.setOnClickListener(v -> {
            isOpenAi[0] = false;
            syncVisibility.run();
        });
        openAiTab.setOnClickListener(v -> {
            isOpenAi[0] = true;
            syncVisibility.run();
        });

        Runnable persistInputs = () -> {
            Settings.ASK_MUSIC_PROVIDER_MODE.save(isOpenAi[0] ? "openai" : "gemini");
            Settings.ASK_MUSIC_GEMINI_API_KEY.save(gemKey.getText().toString().trim());
            String gm = gemModel.getText().toString().trim();
            Settings.ASK_MUSIC_GEMINI_MODEL.save(gm.isEmpty() ? AskMusicAgent.DEFAULT_GEMINI_MODEL : gm);
            Settings.ASK_MUSIC_OPENAI_BASE_URL.save(oaUrl.getText().toString().trim());
            Settings.ASK_MUSIC_OPENAI_API_KEY.save(oaKey.getText().toString().trim());
            String om = oaModel.getText().toString().trim();
            Settings.ASK_MUSIC_OPENAI_MODEL.save(om.isEmpty() ? "gpt-4o-mini" : om);
            Settings.ASK_MUSIC_OPENAI_EXTRA_HEADERS.save(oaHeaders.getText().toString().trim());
            Settings.ASK_MUSIC_OPENAI_EXTRA_BODY.save(oaBody.getText().toString().trim());
            Settings.ASK_MUSIC_YT_API_KEY.save(ytApiKey.getText().toString().trim());
            Settings.ASK_MUSIC_YT_OAUTH_TOKEN.save(ytOauth.getText().toString().trim());
            String priv = ytPrivacy.getText().toString().trim();
            Settings.ASK_MUSIC_YT_PRIVACY.save(priv.isEmpty() ? "private" : priv);
        };

        testBtn.setOnClickListener(v -> {
            persistInputs.run();
            testStatus.setVisibility(View.VISIBLE);
            testStatus.setTextColor(Color.parseColor("#C4B5FD"));
            testStatus.setText("Testing connection...");
            Executors.newSingleThreadExecutor().execute(() -> {
                try {
                    AskMusicAgent agent = new AskMusicAgent();
                    AskMusicModels.AgentReply r = agent.chat(
                            AskMusicAgent.getActiveApiKeyStatic(),
                            Collections.singletonList(new AskMusicModels.ChatTurn("user", "hi", null)),
                            5, "", null, null);
                    mainHandler.post(() -> {
                        testStatus.setTextColor(Color.parseColor("#86EFAC"));
                        testStatus.setText("Connected! Reply: " + r.assistantMessage);
                    });
                } catch (Exception ex) {
                    mainHandler.post(() -> {
                        testStatus.setTextColor(Color.parseColor("#FCA5A5"));
                        testStatus.setText("Failed: " + ex.getMessage());
                    });
                }
            });
        });

        AlertDialog dlg = new AlertDialog.Builder(context)
                .setView(container)
                .setPositiveButton("Save", (d, w) -> {
                    persistInputs.run();
                    Toast.makeText(context, "Ask Music config saved", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("Cancel", null)
                .create();
        dlg.setOnShowListener(d -> {
            if (dlg.getWindow() != null) {
                GradientDrawable bg = new GradientDrawable();
                bg.setColor(Color.parseColor("#120F1D"));
                bg.setCornerRadius(32f);
                bg.setStroke(2, Color.parseColor("#6D28D9"));
                dlg.getWindow().setBackgroundDrawable(bg);
            }
        });
        dlg.show();
    }

    private static void addPreset(Context context, LinearLayout row, String label, Runnable onClick) {
        TextView chip = new TextView(context);
        chip.setText(label);
        chip.setTextColor(Color.parseColor("#E9D5FF"));
        chip.setTextSize(11);
        chip.setGravity(Gravity.CENTER);
        chip.setPadding(dp(context, 6), dp(context, 6), dp(context, 6), dp(context, 6));
        chip.setBackground(roundedBg(context, "#1E1832", 8, "#4C1D95"));
        chip.setOnClickListener(v -> onClick.run());
        row.addView(chip, weightLp(context, 1f, 0, 4));
    }

    private static EditText addField(Context context, LinearLayout parent, String label,
                                     String value, String hint, boolean secret) {
        parent.addView(makeFieldLabel(context, label));
        EditText et = new EditText(context);
        et.setText(value == null ? "" : value);
        et.setHint(hint);
        et.setHintTextColor(Color.parseColor("#71717A"));
        et.setTextColor(Color.WHITE);
        et.setTextSize(13);
        if (secret) et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        et.setPadding(dp(context, 10), dp(context, 9), dp(context, 10), dp(context, 9));
        et.setBackground(roundedBg(context, "#1C162B", 10, "#4C1D95"));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(context, 8);
        parent.addView(et, lp);
        return et;
    }

    private static TextView makeFieldLabel(Context context, String text) {
        TextView tv = new TextView(context);
        tv.setText(text);
        tv.setTextColor(Color.parseColor("#C4B5FD"));
        tv.setTextSize(11.5f);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(context, 3);
        tv.setLayoutParams(lp);
        return tv;
    }

    private static TextView makeChip(Context context, String label, boolean selected) {
        TextView tv = new TextView(context);
        tv.setText(label);
        tv.setTextSize(12.5f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(context, 10), dp(context, 9), dp(context, 10), dp(context, 9));
        styleChip(context, tv, selected);
        return tv;
    }

    private static void styleChip(Context context, TextView tv, boolean selected) {
        tv.setTextColor(selected ? Color.WHITE : Color.parseColor("#A193B8"));
        tv.setBackground(roundedBg(context, selected ? "#2E1C47" : "#181326",
                12, selected ? "#EC4899" : "#34284D"));
    }

    private static LinearLayout.LayoutParams weightLp(Context context, float w, int leftDp, int rightDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, w);
        lp.leftMargin = dp(context, leftDp);
        lp.rightMargin = dp(context, rightDp);
        return lp;
    }

    private static GradientDrawable roundedBg(Context context, String fillHex, int radiusDp, String strokeHex) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(Color.parseColor(fillHex));
        gd.setCornerRadius(dp(context, radiusDp));
        if (strokeHex != null) gd.setStroke(dp(context, 1), Color.parseColor(strokeHex));
        return gd;
    }

    private static int dp(Context context, float value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
}
