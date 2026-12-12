package app.morphe.extension.music.patches.askmusic;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;

import app.morphe.extension.music.settings.Settings;

public final class AskMusicPanelDialogs {

    public interface Host {
        void onModelOrThinkingChanged();
        void onApiKeySaved();
        void onMemoryUpdated();
    }

    private AskMusicPanelDialogs() {}

    public static void showModelPickerDialog(Context context, ExecutorService executor,
                                             Handler mainHandler, Host host) {
        LinearLayout root = createSheetBox(context);

        TextView title = makeDialogTitle(context, "Select Model");
        root.addView(title);

        EditText searchBox = new EditText(context);
        searchBox.setHint("Filter models...");
        searchBox.setHintTextColor(Color.parseColor("#A193B8"));
        searchBox.setTextColor(Color.WHITE);
        searchBox.setTextSize(14);
        searchBox.setPadding(dp(context, 12), dp(context, 10), dp(context, 12), dp(context, 10));
        searchBox.setBackground(roundedBg(context, "#1C162B", 12, "#5B21B6"));
        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sLp.topMargin = dp(context, 10);
        sLp.bottomMargin = dp(context, 10);
        root.addView(searchBox, sLp);

        TextView statusTv = new TextView(context);
        statusTv.setText("Fetching available models...");
        statusTv.setTextColor(Color.parseColor("#C4B5FD"));
        statusTv.setTextSize(12);
        root.addView(statusTv);

        ScrollView scroll = new ScrollView(context);
        LinearLayout listBox = new LinearLayout(context);
        listBox.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(listBox);
        root.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(context, 320)));

        AlertDialog dlg = new AlertDialog.Builder(context)
                .setView(root)
                .setNegativeButton("Close", null)
                .create();
        styleAlertDialog(dlg);

        final List<String> allModels = new ArrayList<>();
        Runnable renderList = () -> {
            listBox.removeAllViews();
            String filter = searchBox.getText().toString().trim().toLowerCase(Locale.US);
            String current = AskMusicAgent.getActiveModelStatic();

            for (String m : allModels) {
                if (!filter.isEmpty() && !m.toLowerCase(Locale.US).contains(filter)) continue;
                boolean selected = m.equals(current);

                TextView row = new TextView(context);
                row.setText(m + (AskMusicAgent.supportsThinking(m) ? "  [Thinking]" : ""));
                row.setTextColor(selected ? Color.WHITE : Color.parseColor("#E9D5FF"));
                row.setTextSize(13.5f);
                row.setPadding(dp(context, 12), dp(context, 11), dp(context, 12), dp(context, 11));
                row.setBackground(roundedBg(context, selected ? "#2E1C47" : "#181326",
                        10, selected ? "#EC4899" : "#34284D"));
                row.setOnClickListener(v -> {
                    if (AskMusicAgent.isOpenAiMode()) Settings.ASK_MUSIC_OPENAI_MODEL.save(m);
                    else Settings.ASK_MUSIC_GEMINI_MODEL.save(m);
                    host.onModelOrThinkingChanged();
                    dlg.dismiss();
                });

                LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                rLp.bottomMargin = dp(context, 6);
                listBox.addView(row, rLp);
            }
        };

        searchBox.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { renderList.run(); }
            @Override public void afterTextChanged(Editable s) {}
        });

        dlg.show();

        executor.execute(() -> {
            try {
                List<String> fetched = AskMusicAgent.fetchAvailableModels();
                mainHandler.post(() -> {
                    allModels.clear();
                    allModels.addAll(fetched);
                    statusTv.setText(fetched.size() + " models available");
                    renderList.run();
                });
            } catch (Exception ex) {
                mainHandler.post(() -> {
                    statusTv.setText("Using fallback models (" + ex.getMessage() + ")");
                    allModels.clear();
                    if (AskMusicAgent.isOpenAiMode()) {
                        allModels.add("gpt-4o-mini");
                        allModels.add("gpt-4o");
                        allModels.add("o3-mini");
                    } else {
                        allModels.add("gemini-3.5-flash-lite");
                        allModels.add("gemini-2.5-flash");
                        allModels.add("gemini-2.5-pro");
                    }
                    renderList.run();
                });
            }
        });
    }

    public static void showThinkingEffortPicker(Context context, Host host) {
        String activeModel = AskMusicAgent.getActiveModelStatic();
        boolean ehSupported = AskMusicAgent.supportsExtraHigh(activeModel);
        String current = Settings.ASK_MUSIC_THINKING_EFFORT.get().toLowerCase(Locale.US);

        String[][] options = {
                {"low", "Low (Fastest — Ask Music)"},
                {"medium", "Medium (Balanced — Ask Music Plus)"},
                {"high", "High (Deep — Ask Music Pro)"},
                {"xhigh", ehSupported ? "EH (Maximum — Ask Music Ultra)" : "EH (Clamps to High on this model)"}
        };

        LinearLayout root = createSheetBox(context);
        root.addView(makeDialogTitle(context, "Thinking Effort"));

        AlertDialog dlg = new AlertDialog.Builder(context)
                .setView(root)
                .setNegativeButton("Close", null)
                .create();
        styleAlertDialog(dlg);

        for (String[] opt : options) {
            boolean sel = opt[0].equals(current) || ("eh".equals(current) && "xhigh".equals(opt[0]));
            TextView tv = new TextView(context);
            tv.setText(opt[1]);
            tv.setTextColor(sel ? Color.WHITE : Color.parseColor("#E9D5FF"));
            tv.setTextSize(14);
            tv.setPadding(dp(context, 14), dp(context, 12), dp(context, 14), dp(context, 12));
            tv.setBackground(roundedBg(context, sel ? "#2E1C47" : "#181326",
                    12, sel ? "#EC4899" : "#34284D"));
            tv.setOnClickListener(v -> {
                Settings.ASK_MUSIC_THINKING_EFFORT.save(opt[0]);
                host.onModelOrThinkingChanged();
                dlg.dismiss();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = dp(context, 8);
            root.addView(tv, lp);
        }

        dlg.show();
    }

    public static void showQuickApiKeyDialog(Context context, Host host) {
        LinearLayout root = createSheetBox(context);
        boolean openAi = AskMusicAgent.isOpenAiMode();

        root.addView(makeDialogTitle(context, openAi ? "OpenAI-Compatible API Key" : "Gemini API Key"));

        TextView modeHint = new TextView(context);
        modeHint.setText("Stored locally on your device. Tap below to switch provider mode.");
        modeHint.setTextColor(Color.parseColor("#A193B8"));
        modeHint.setTextSize(12);
        LinearLayout.LayoutParams mhLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mhLp.topMargin = dp(context, 6);
        mhLp.bottomMargin = dp(context, 10);
        root.addView(modeHint, mhLp);

        EditText keyInput = new EditText(context);
        keyInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        keyInput.setHint(openAi ? "sk-..." : "AIza...");
        keyInput.setHintTextColor(Color.parseColor("#71717A"));
        keyInput.setTextColor(Color.WHITE);
        keyInput.setText(AskMusicAgent.getActiveApiKeyStatic());
        keyInput.setPadding(dp(context, 12), dp(context, 11), dp(context, 12), dp(context, 11));
        keyInput.setBackground(roundedBg(context, "#1C162B", 12, "#7C3AED"));
        root.addView(keyInput);

        AlertDialog dlg = new AlertDialog.Builder(context)
                .setView(root)
                .setPositiveButton("Save", (d, w) -> {
                    String val = keyInput.getText().toString().trim();
                    if (AskMusicAgent.isOpenAiMode()) Settings.ASK_MUSIC_OPENAI_API_KEY.save(val);
                    else Settings.ASK_MUSIC_GEMINI_API_KEY.save(val);
                    host.onApiKeySaved();
                    Toast.makeText(context, "API key saved", Toast.LENGTH_SHORT).show();
                })
                .setNeutralButton(openAi ? "Switch to Gemini" : "Switch to OpenAI", (d, w) -> {
                    Settings.ASK_MUSIC_PROVIDER_MODE.save(openAi ? "gemini" : "openai");
                    host.onModelOrThinkingChanged();
                    showQuickApiKeyDialog(context, host);
                })
                .setNegativeButton("Cancel", null)
                .create();
        styleAlertDialog(dlg);
        dlg.show();
    }

    public static void showMemoryPersonalizeDialog(Context context, AskMusicMemoryStore store,
                                                   ExecutorService executor, Handler mainHandler, Host host) {
        LinearLayout root = createSheetBox(context);
        root.addView(makeDialogTitle(context, "Memory Personalize"));

        TextView sub = new TextView(context);
        sub.setText("Guides playlists & taste suggestions (never biases mystery song guessing).");
        sub.setTextColor(Color.parseColor("#A193B8"));
        sub.setTextSize(11.5f);
        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sLp.topMargin = dp(context, 4);
        sLp.bottomMargin = dp(context, 10);
        root.addView(sub, sLp);

        EditText summaryInput = new EditText(context);
        summaryInput.setHint("Profile taste summary (optional)...");
        summaryInput.setHintTextColor(Color.parseColor("#71717A"));
        summaryInput.setTextColor(Color.WHITE);
        summaryInput.setTextSize(13);
        summaryInput.setText(Settings.ASK_MUSIC_MEMORY_SUMMARY.get());
        summaryInput.setPadding(dp(context, 10), dp(context, 9), dp(context, 10), dp(context, 9));
        summaryInput.setBackground(roundedBg(context, "#1C162B", 10, "#5B21B6"));
        root.addView(summaryInput);

        LinearLayout addRow = new LinearLayout(context);
        addRow.setOrientation(LinearLayout.HORIZONTAL);
        addRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams arLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        arLp.topMargin = dp(context, 8);
        arLp.bottomMargin = dp(context, 8);

        EditText noteInput = new EditText(context);
        noteInput.setHint("Add taste note (e.g. Love 90s acoustic)");
        noteInput.setHintTextColor(Color.parseColor("#71717A"));
        noteInput.setTextColor(Color.WHITE);
        noteInput.setTextSize(13);
        noteInput.setPadding(dp(context, 10), dp(context, 9), dp(context, 10), dp(context, 9));
        noteInput.setBackground(roundedBg(context, "#1C162B", 10, "#3B2D5E"));
        addRow.addView(noteInput, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView addBtn = new TextView(context);
        addBtn.setText("+ Add");
        addBtn.setTextColor(Color.WHITE);
        addBtn.setTextSize(12);
        addBtn.setTypeface(Typeface.DEFAULT_BOLD);
        addBtn.setPadding(dp(context, 12), dp(context, 9), dp(context, 12), dp(context, 9));
        addBtn.setBackground(roundedBg(context, "#7C3AED", 10, "#EC4899"));
        LinearLayout.LayoutParams abLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        abLp.leftMargin = dp(context, 8);
        addRow.addView(addBtn, abLp);
        root.addView(addRow, arLp);

        ScrollView scroll = new ScrollView(context);
        LinearLayout listBox = new LinearLayout(context);
        listBox.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(listBox);
        root.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(context, 210)));

        Runnable refreshList = new Runnable() {
            @Override
            public void run() {
                listBox.removeAllViews();
                List<String> notes = store.getMemories();
                if (notes.isEmpty()) {
                    TextView empty = new TextView(context);
                    empty.setText("No saved preference notes yet.");
                    empty.setTextColor(Color.parseColor("#A193B8"));
                    empty.setTextSize(12);
                    empty.setPadding(dp(context, 4), dp(context, 12), dp(context, 4), dp(context, 12));
                    listBox.addView(empty);
                    return;
                }
                for (int i = 0; i < notes.size(); i++) {
                    final int idx = i;
                    LinearLayout row = new LinearLayout(context);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    row.setPadding(dp(context, 10), dp(context, 8), dp(context, 10), dp(context, 8));
                    row.setBackground(roundedBg(context, "#181326", 10, "#34284D"));

                    TextView tv = new TextView(context);
                    tv.setText(notes.get(i));
                    tv.setTextColor(Color.parseColor("#F5F3FF"));
                    tv.setTextSize(12.5f);
                    row.addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                    TextView del = new TextView(context);
                    del.setText("✕");
                    del.setTextColor(Color.parseColor("#FCA5A5"));
                    del.setTextSize(13);
                    del.setPadding(dp(context, 10), dp(context, 2), dp(context, 2), dp(context, 2));
                    del.setOnClickListener(v -> {
                        store.removeMemoryAt(idx);
                        host.onMemoryUpdated();
                        this.run();
                    });
                    row.addView(del);

                    LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    rLp.bottomMargin = dp(context, 6);
                    listBox.addView(row, rLp);
                }
            }
        };
        refreshList.run();

        addBtn.setOnClickListener(v -> {
            String note = noteInput.getText().toString().trim();
            if (note.isEmpty()) return;
            store.addMemory(note);
            noteInput.setText("");
            host.onMemoryUpdated();
            refreshList.run();
        });

        AlertDialog dlg = new AlertDialog.Builder(context)
                .setView(root)
                .setPositiveButton("Save", (d, w) -> {
                    Settings.ASK_MUSIC_MEMORY_SUMMARY.save(summaryInput.getText().toString().trim());
                    host.onMemoryUpdated();
                })
                .setNeutralButton("Summarize AI", (d, w) -> {
                    String apiKey = AskMusicAgent.getActiveApiKeyStatic();
                    List<String> notes = store.getMemories();
                    if (notes.isEmpty() || (apiKey.isEmpty() && !AskMusicAgent.isOpenAiMode())) {
                        Toast.makeText(context, "Add notes and API key first", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    executor.execute(() -> {
                        try {
                            String sum = new AskMusicAgent().summarizeMemory(apiKey, notes);
                            mainHandler.post(() -> {
                                if (!sum.isEmpty()) {
                                    Settings.ASK_MUSIC_MEMORY_SUMMARY.save(sum);
                                    host.onMemoryUpdated();
                                    Toast.makeText(context, "Taste summary updated", Toast.LENGTH_SHORT).show();
                                }
                            });
                        } catch (Exception ex) {
                            mainHandler.post(() -> Toast.makeText(context, "Failed: " + ex.getMessage(), Toast.LENGTH_SHORT).show());
                        }
                    });
                })
                .setNegativeButton("Clear All", (d, w) -> {
                    store.clearMemories();
                    Settings.ASK_MUSIC_MEMORY_SUMMARY.save("");
                    host.onMemoryUpdated();
                })
                .create();
        styleAlertDialog(dlg);
        dlg.show();
    }

    private static LinearLayout createSheetBox(Context context) {
        LinearLayout box = new LinearLayout(context);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(context, 18), dp(context, 18), dp(context, 18), dp(context, 12));
        box.setBackgroundColor(Color.parseColor("#120F1D"));
        return box;
    }

    private static TextView makeDialogTitle(Context context, String text) {
        TextView tv = new TextView(context);
        tv.setText(text);
        tv.setTextColor(Color.WHITE);
        tv.setTextSize(17);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        return tv;
    }

    private static void styleAlertDialog(AlertDialog dlg) {
        dlg.setOnShowListener(d -> {
            if (dlg.getWindow() != null) {
                GradientDrawable bg = new GradientDrawable();
                bg.setColor(Color.parseColor("#120F1D"));
                bg.setCornerRadius(32f);
                bg.setStroke(2, Color.parseColor("#6D28D9"));
                dlg.getWindow().setBackgroundDrawable(bg);
            }
        });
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
