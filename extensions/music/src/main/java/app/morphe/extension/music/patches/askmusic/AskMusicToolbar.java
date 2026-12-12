package app.morphe.extension.music.patches.askmusic;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Executors;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;

@SuppressWarnings("unused")
public final class AskMusicToolbar {

    private static final int MENU_ITEM_ID = ResourceUtils.getIdIdentifier("morphe_ask_music_menu_item");
    private static final int TOOLBAR_ORDER = 1;

    private AskMusicToolbar() {}

    /**
     * Injection point called from MusicActivity.onCreateOptionsMenu and ToolbarServerButtons.
     */
    public static void showToolbarButton(Menu menu) {
        if (menu == null || !Settings.ASK_MUSIC_ENABLED.get()) return;

        try {
            MenuItem item = menu.findItem(MENU_ITEM_ID);
            if (item == null) {
                item = menu.add(Menu.NONE, MENU_ITEM_ID, TOOLBAR_ORDER, "Ask Music");
                item.setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM);
            }

            if (item.getActionView() == null) {
                Activity activity = Utils.getActivity();
                if (activity == null) return;
                item.setActionView(createToolbarButton(activity));
            }
            item.setVisible(true);
            Activity act = Utils.getActivity();
            AskMusicPlaylistHeaderHook.tryAttach(act, detectActivePlaylistTitle(act));
        } catch (Exception ex) {
            Logger.printException(() -> "AskMusicToolbar.showToolbarButton failure", ex);
        }
    }

    private static View createToolbarButton(Activity activity) {
        ImageView button = (ImageView) LayoutInflater.from(activity)
                .inflate(ResourceUtils.getLayoutIdentifier("search_button"), null);
        button.setId(MENU_ITEM_ID);
        int pad = Math.round(11f * activity.getResources().getDisplayMetrics().density);
        button.setPadding(pad, pad, pad, pad);
        button.setScaleType(ImageView.ScaleType.FIT_CENTER);
        button.setImageDrawable(new AskMusicGlowViews.SparkleDrawable(Color.WHITE));
        button.setContentDescription("Ask Music");

        button.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            Activity act = Utils.getActivity();
            String detectedPlaylist = detectActivePlaylistTitle(act);
            if (detectedPlaylist != null && !detectedPlaylist.isEmpty()) {
                AskMusicPatch.openStudioForPlaylist(v.getContext(), detectedPlaylist);
            } else {
                AskMusicPatch.openStudio(v.getContext());
            }
        });

        button.setOnLongClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            Activity act = Utils.getActivity();
            String detectedPlaylist = detectActivePlaylistTitle(act);
            if (detectedPlaylist != null && !detectedPlaylist.isEmpty()) {
                AskMusicPatch.openAuraCanvas(v.getContext(), detectedPlaylist, null);
            } else {
                showSavedPlaylistsDialog(v.getContext());
            }
            return true;
        });

        return button;
    }

    @Nullable
    private static String detectActivePlaylistTitle(@Nullable Activity activity) {
        if (activity == null) return null;
        try {
            View decor = activity.getWindow().getDecorView();
            return searchPlaylistTitleInViewGroup(decor);
        } catch (Exception ignored) {
            return null;
        }
    }

    @Nullable
    private static String searchPlaylistTitleInViewGroup(View root) {
        if (!(root instanceof ViewGroup)) return null;
        ViewGroup vg = (ViewGroup) root;

        for (int i = 0; i < vg.getChildCount(); i++) {
            View child = vg.getChildAt(i);
            if (child instanceof TextView) {
                String txt = ((TextView) child).getText().toString();
                if (isPlaylistSubtitleClue(txt)) {
                    String nearbyTitle = findNearbyTitleText(vg, i);
                    if (nearbyTitle != null) return nearbyTitle;
                }
            } else if (child instanceof ViewGroup) {
                String res = searchPlaylistTitleInViewGroup(child);
                if (res != null) return res;
            }
        }
        return null;
    }

    private static boolean isPlaylistSubtitleClue(String txt) {
        if (txt == null || txt.isEmpty()) return false;
        String l = txt.toLowerCase(Locale.US);
        boolean hasDot = l.contains("•") || l.contains("·");
        boolean hasKeywords = l.contains("private") || l.contains("public") || l.contains("unlisted")
                || l.contains("tracks") || l.contains("songs") || l.contains("minutes")
                || l.contains("hours") || l.contains("seconds");
        return hasDot && hasKeywords;
    }

    @Nullable
    private static String findNearbyTitleText(ViewGroup parent, int subtitleIndex) {
        for (int j = subtitleIndex - 1; j >= Math.max(0, subtitleIndex - 3); j--) {
            View v = parent.getChildAt(j);
            if (v instanceof TextView) {
                String t = ((TextView) v).getText().toString().trim();
                if (!t.isEmpty() && !isPlaylistSubtitleClue(t) && t.length() < 90) {
                    return t;
                }
            }
        }
        return null;
    }

    public static void showSavedPlaylistsDialog(Context context) {
        AskMusicMemoryStore store = new AskMusicMemoryStore(context.getFilesDir());
        Handler mainHandler = new Handler(Looper.getMainLooper());

        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(context, 18), dp(context, 18), dp(context, 18), dp(context, 12));
        root.setBackgroundColor(Color.parseColor("#120F1D"));

        TextView titleTv = new TextView(context);
        titleTv.setText("Saved Ask Music Playlists");
        titleTv.setTextColor(Color.WHITE);
        titleTv.setTextSize(17);
        titleTv.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(titleTv);

        ScrollView scroll = new ScrollView(context);
        LinearLayout listBox = new LinearLayout(context);
        listBox.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(listBox);

        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(context, 340));
        sLp.topMargin = dp(context, 12);
        root.addView(scroll, sLp);

        AlertDialog dlg = new AlertDialog.Builder(context)
                .setView(root)
                .setNegativeButton("Close", null)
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

        Runnable render = new Runnable() {
            @Override
            public void run() {
                listBox.removeAllViews();
                List<AskMusicMemoryStore.SavedPlaylistRecord> saved = store.listSavedPlaylists();
                if (saved.isEmpty()) {
                    TextView empty = new TextView(context);
                    empty.setText("No saved playlists yet. Tap 'Save' on any Ask Music playlist card.");
                    empty.setTextColor(Color.parseColor("#A193B8"));
                    empty.setTextSize(13);
                    empty.setPadding(dp(context, 4), dp(context, 16), dp(context, 4), dp(context, 16));
                    listBox.addView(empty);
                    return;
                }

                SimpleDateFormat df = new SimpleDateFormat("MMM dd, HH:mm", Locale.US);
                for (AskMusicMemoryStore.SavedPlaylistRecord rec : saved) {
                    LinearLayout card = new LinearLayout(context);
                    card.setOrientation(LinearLayout.VERTICAL);
                    card.setPadding(dp(context, 12), dp(context, 10), dp(context, 12), dp(context, 10));
                    card.setBackground(roundedBg(context, "#1B152A", 12, "#4C1D95"));

                    TextView pt = new TextView(context);
                    pt.setText(rec.plan.title);
                    pt.setTextColor(Color.WHITE);
                    pt.setTextSize(14);
                    pt.setTypeface(Typeface.DEFAULT_BOLD);
                    pt.setMaxLines(1);
                    pt.setEllipsize(TextUtils.TruncateAt.END);
                    card.addView(pt);

                    TextView pm = new TextView(context);
                    pm.setText(rec.plan.tracks.size() + " tracks • " + df.format(new Date(rec.savedAt)));
                    pm.setTextColor(Color.parseColor("#A193B8"));
                    pm.setTextSize(11);
                    card.addView(pm);

                    LinearLayout actionsRow = new LinearLayout(context);
                    actionsRow.setOrientation(LinearLayout.HORIZONTAL);
                    LinearLayout.LayoutParams arLp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    arLp.topMargin = dp(context, 8);

                    TextView playBtn = makeMiniBtn(context, "▶ Play", "#7C3AED");
                    playBtn.setOnClickListener(v -> {
                        dlg.dismiss();
                        Executors.newSingleThreadExecutor().execute(() ->
                                YouTubeMusicPlayback.playPlaylist(context, rec.plan));
                    });
                    actionsRow.addView(playBtn, weightLp(context, 1f, 0, 5));

                    TextView copyBtn = makeMiniBtn(context, "Copy M3U", "#251D3A");
                    copyBtn.setOnClickListener(v -> {
                        String m3u = store.exportAsM3U(rec.plan);
                        ClipboardManager cm = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
                        if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("Ask Music M3U", m3u));
                        Toast.makeText(context, "M3U copied to clipboard", Toast.LENGTH_SHORT).show();
                    });
                    actionsRow.addView(copyBtn, weightLp(context, 1.1f, 0, 5));

                    TextView canvasBtn = makeMiniBtn(context, "✦ Canvas", "#251D3A");
                    canvasBtn.setOnClickListener(v -> {
                        AskMusicArtworkDialog.show(context, rec.plan.title, rec.plan.description, null);
                    });
                    actionsRow.addView(canvasBtn, weightLp(context, 1f, 0, 5));

                    TextView delBtn = makeMiniBtn(context, "Delete", "#3B1826");
                    delBtn.setOnClickListener(v -> {
                        store.deleteSavedPlaylist(rec.id);
                        this.run();
                    });
                    actionsRow.addView(delBtn, weightLp(context, 0.9f, 0, 0));

                    card.addView(actionsRow, arLp);

                    LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    cLp.bottomMargin = dp(context, 8);
                    listBox.addView(card, cLp);
                }
            }
        };

        render.run();
        dlg.show();
    }

    private static TextView makeMiniBtn(Context context, String label, String fillHex) {
        TextView tv = new TextView(context);
        tv.setText(label);
        tv.setTextColor(Color.WHITE);
        tv.setTextSize(11.5f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(context, 6), dp(context, 7), dp(context, 6), dp(context, 7));
        tv.setBackground(roundedBg(context, fillHex, 8, "#5B21B6"));
        return tv;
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
