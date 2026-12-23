/*
 * Copyright 2026 Morphe.
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.music.patches.smartdownloads;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.app.Dialog;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import app.morphe.extension.music.patches.smartdownloads.SmartDownloadsDashboardController.QueueOverviewData;
import app.morphe.extension.music.patches.smartdownloads.SmartDownloadsDashboardController.StorageOverviewData;
import app.morphe.extension.music.patches.smartdownloads.SmartDownloadsDashboardController.WaitingItem;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.preference.CustomDialogListPreference;
import app.morphe.extension.shared.settings.preference.MultiChoiceDialog;
import app.morphe.extension.shared.ui.Dim;

/**
 * Dedicated full-screen V4 sub-screens opened from the four summary cards:
 * Total songs, Cache used, Pinned, and Queued.
 */
final class SmartDownloadsSubScreens {

    private static final int BG_BASE = 0xFF07070D;
    private static final int TEXT_PRIMARY = 0xFFFFFFFF;
    private static final int TEXT_SECONDARY = 0xFFA1A1AA;
    private static final int TEXT_MUTED = 0xFF71717A;

    private static final int ACCENT_PURPLE = 0xFFA855F7;
    private static final int ACCENT_GREEN = 0xFF34D399;
    private static final int ACCENT_BLUE = 0xFF38BDF8;
    private static final int ACCENT_PINK = 0xFFF472B6;
    private static final int ACCENT_AMBER = 0xFFFBBF24;
    private static final int ACCENT_RED = 0xFFF87171;

    private SmartDownloadsSubScreens() {
    }

    // region 1. Total Songs - Downloaded Music Library

    static void showTotalSongsLibrary(Activity activity,
                                      SmartDownloadsDashboardController controller,
                                      Runnable onDashboardChanged,
                                      @Nullable Runnable dismissDashboard) {
        Dialog dialog = createFullscreenDialog(activity);
        LinearLayout body = createScreenShell(activity, dialog,
                str("morphe_music_smart_downloads_v4_lib_title"), null);

        TextView subtitle = new TextView(activity);
        subtitle.setTextColor(TEXT_SECONDARY);
        subtitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        subtitle.setPadding(0, 0, 0, Dim.dp(10));
        body.addView(subtitle);

        // Search input
        LinearLayout searchBox = new LinearLayout(activity);
        searchBox.setOrientation(LinearLayout.HORIZONTAL);
        searchBox.setGravity(Gravity.CENTER_VERTICAL);
        searchBox.setBackground(glass(14, 0x1AFFFFFF, 0x2EFFFFFF));
        searchBox.setPadding(Dim.dp(12), Dim.dp(4), Dim.dp(12), Dim.dp(4));
        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sLp.bottomMargin = Dim.dp(10);
        body.addView(searchBox, sLp);

        EditText searchInput = new EditText(activity);
        searchInput.setHint(str("morphe_music_smart_downloads_search_hint"));
        searchInput.setHintTextColor(TEXT_MUTED);
        searchInput.setTextColor(TEXT_PRIMARY);
        searchInput.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        searchInput.setBackground(null);
        searchInput.setSingleLine(true);
        searchBox.addView(searchInput, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        // Sort chips
        HorizontalScrollView sortScroll = new HorizontalScrollView(activity);
        sortScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout sortRow = new LinearLayout(activity);
        sortRow.setOrientation(LinearLayout.HORIZONTAL);
        sortScroll.addView(sortRow);
        LinearLayout.LayoutParams sortLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sortLp.bottomMargin = Dim.dp(12);
        body.addView(sortScroll, sortLp);

        LinearLayout listContainer = new LinearLayout(activity);
        listContainer.setOrientation(LinearLayout.VERTICAL);
        body.addView(listContainer);

        final int[] sortMode = {SmartDownloadsDashboardController.LIBRARY_SORT_TITLE};
        final String[] query = {""};

        TextView chipTitle = createChip(activity, str("morphe_music_smart_downloads_v4_lib_sort_title"));
        TextView chipArtist = createChip(activity, str("morphe_music_smart_downloads_v4_lib_sort_artist"));
        TextView chipRecent = createChip(activity, str("morphe_music_smart_downloads_v4_lib_sort_recent"));
        TextView chipSize = createChip(activity, str("morphe_music_smart_downloads_v4_lib_sort_size"));
        TextView[] chips = {chipTitle, chipArtist, chipRecent, chipSize};
        for (TextView c : chips) sortRow.addView(c);

        Runnable[] reload = new Runnable[1];
        reload[0] = () -> {
            updateSortChips(chips, sortMode[0]);
            controller.loadCachedLibrary(query[0], sortMode[0], tracks -> {
                subtitle.setText(str("morphe_music_smart_downloads_v4_lib_subtitle",
                        tracks.size(), SmartDownloadsManager.getMaxSongs()));
                listContainer.removeAllViews();
                if (tracks.isEmpty()) {
                    listContainer.addView(emptyText(activity, str("morphe_music_smart_downloads_v4_lib_empty")));
                    return;
                }
                for (SmartDownloadTrack t : tracks) {
                    listContainer.addView(createLibraryTrackRow(
                            activity, controller, t, dialog, dismissDashboard, () -> {
                                onDashboardChanged.run();
                                reload[0].run();
                            }));
                }
            });
        };

        chipTitle.setOnClickListener(v -> { sortMode[0] = SmartDownloadsDashboardController.LIBRARY_SORT_TITLE; reload[0].run(); });
        chipArtist.setOnClickListener(v -> { sortMode[0] = SmartDownloadsDashboardController.LIBRARY_SORT_ARTIST; reload[0].run(); });
        chipRecent.setOnClickListener(v -> { sortMode[0] = SmartDownloadsDashboardController.LIBRARY_SORT_RECENT; reload[0].run(); });
        chipSize.setOnClickListener(v -> { sortMode[0] = SmartDownloadsDashboardController.LIBRARY_SORT_SIZE; reload[0].run(); });

        searchInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                query[0] = s != null ? s.toString() : "";
                reload[0].run();
            }
            @Override public void afterTextChanged(Editable s) {}
        });

        reload[0].run();
        dialog.show();
    }

    private static View createLibraryTrackRow(Activity activity,
                                              SmartDownloadsDashboardController controller,
                                              SmartDownloadTrack track,
                                              Dialog dialog,
                                              @Nullable Runnable dismissDashboard,
                                              Runnable onChanged) {
        LinearLayout card = createRowCard(activity);

        card.addView(createThumbView(activity, controller, track.videoId));

        LinearLayout info = new LinearLayout(activity);
        info.setOrientation(LinearLayout.VERTICAL);
        info.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView title = new TextView(activity);
        title.setText(track.title.isEmpty() ? track.videoId : track.title);
        title.setTextColor(TEXT_PRIMARY);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setMaxLines(1);
        title.setEllipsize(TextUtils.TruncateAt.END);
        info.addView(title);

        TextView artist = new TextView(activity);
        artist.setText(track.artist.isEmpty() ? track.videoId : track.artist);
        artist.setTextColor(TEXT_SECONDARY);
        artist.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        artist.setMaxLines(1);
        artist.setEllipsize(TextUtils.TruncateAt.END);
        info.addView(artist);

        StringBuilder meta = new StringBuilder();
        meta.append(formatBytes(track.effectiveSizeBytes()))
                .append(" • ")
                .append(str("morphe_music_smart_downloads_v4_state_cached"));
        if (track.isPinned) {
            meta.append(" • ").append(str("morphe_music_smart_downloads_tag_pinned"));
        }
        TextView metaTv = new TextView(activity);
        metaTv.setText(meta.toString());
        metaTv.setTextColor(track.isPinned ? ACCENT_BLUE : ACCENT_GREEN);
        metaTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        info.addView(metaTv);

        card.addView(info);

        // Quick Play button
        TextView playBtn = createPillAction(activity, "▶", 0x2634D399, ACCENT_GREEN, v ->
                controller.playTrack(activity, track.videoId, () -> {
                    dialog.dismiss();
                    if (dismissDashboard != null) dismissDashboard.run();
                }));
        ((LinearLayout.LayoutParams) playBtn.getLayoutParams()).setMarginEnd(Dim.dp(6));
        card.addView(playBtn);

        // Pin / Unpin toggle
        TextView pinBtn = createPillAction(activity,
                str(track.isPinned
                        ? "morphe_music_smart_downloads_action_unpin"
                        : "morphe_music_smart_downloads_action_pin"),
                track.isPinned ? 0x3338BDF8 : 0x1AFFFFFF,
                track.isPinned ? ACCENT_BLUE : TEXT_PRIMARY,
                v -> controller.togglePin(track, onChanged));
        ((LinearLayout.LayoutParams) pinBtn.getLayoutParams()).setMarginEnd(Dim.dp(6));
        card.addView(pinBtn);

        // Remove button
        TextView removeBtn = createPillAction(activity, "✕", 0x22F87171, ACCENT_RED,
                v -> controller.removeTrack(track.videoId, onChanged));
        card.addView(removeBtn);

        card.setOnClickListener(v -> {
            String[] opts = {
                    str("morphe_music_smart_downloads_v4_action_play"),
                    str(track.isPinned
                            ? "morphe_music_smart_downloads_action_unpin"
                            : "morphe_music_smart_downloads_action_pin"),
                    str("morphe_music_smart_downloads_action_delete")
            };
            CustomDialogListPreference.createActionListDialog(activity, track.displayName(), opts, which -> {
                switch (which) {
                    case 0 -> controller.playTrack(activity, track.videoId, () -> {
                        dialog.dismiss();
                        if (dismissDashboard != null) dismissDashboard.run();
                    });
                    case 1 -> controller.togglePin(track, onChanged);
                    case 2 -> controller.removeTrack(track.videoId, onChanged);
                }
            }).show();
        });

        return card;
    }

    // endregion

    // region 2. Cache Used - Smart Downloads Storage

    static void showStorageOverview(Activity activity,
                                    SmartDownloadsDashboardController controller,
                                    Runnable onDashboardChanged) {
        Dialog dialog = createFullscreenDialog(activity);
        LinearLayout body = createScreenShell(activity, dialog,
                str("morphe_music_smart_downloads_v4_storage_title"), null);

        LinearLayout summaryCard = new LinearLayout(activity);
        summaryCard.setOrientation(LinearLayout.VERTICAL);
        summaryCard.setBackground(glass(16, 0x18FFFFFF, 0x2EFFFFFF));
        summaryCard.setPadding(Dim.dp(14), Dim.dp(14), Dim.dp(14), Dim.dp(14));
        LinearLayout.LayoutParams scLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        scLp.bottomMargin = Dim.dp(16);
        body.addView(summaryCard, scLp);

        TextView filesHeader = new TextView(activity);
        filesHeader.setText(str("morphe_music_smart_downloads_v4_storage_files_header"));
        filesHeader.setTextColor(TEXT_PRIMARY);
        filesHeader.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        filesHeader.setTypeface(Typeface.DEFAULT_BOLD);
        filesHeader.setPadding(0, 0, 0, Dim.dp(10));
        body.addView(filesHeader);

        LinearLayout filesContainer = new LinearLayout(activity);
        filesContainer.setOrientation(LinearLayout.VERTICAL);
        body.addView(filesContainer);

        Runnable[] reload = new Runnable[1];
        reload[0] = () -> controller.loadStorageOverview(data -> {
            renderStorageSummaryCard(activity, summaryCard, data);
            filesContainer.removeAllViews();
            if (data.cachedBySizeDesc.isEmpty()) {
                filesContainer.addView(emptyText(activity, str("morphe_music_smart_downloads_v4_lib_empty")));
                return;
            }
            for (SmartDownloadTrack t : data.cachedBySizeDesc) {
                filesContainer.addView(createStorageFileRow(activity, controller, t, () -> {
                    onDashboardChanged.run();
                    reload[0].run();
                }));
            }
        });

        reload[0].run();
        dialog.show();
    }

    private static void renderStorageSummaryCard(Activity activity,
                                                 LinearLayout container,
                                                 StorageOverviewData data) {
        container.removeAllViews();

        // Highlighted Smart Downloads Cache header
        TextView cacheHero = new TextView(activity);
        cacheHero.setText(formatBytes(data.smartCacheBytes));
        cacheHero.setTextColor(ACCENT_PURPLE);
        cacheHero.setTextSize(TypedValue.COMPLEX_UNIT_SP, 26);
        cacheHero.setTypeface(Typeface.DEFAULT_BOLD);
        container.addView(cacheHero);

        TextView budgetSub = new TextView(activity);
        budgetSub.setText(str("morphe_music_smart_downloads_v4_storage_budget_format",
                formatBytes(data.smartCacheBytes), formatBytes(data.maxBudgetBytes)));
        budgetSub.setTextColor(TEXT_SECONDARY);
        budgetSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bLp.bottomMargin = Dim.dp(12);
        container.addView(budgetSub, bLp);

        // Graphical bar: Used other device storage + Smart Downloads Cache + Free device storage
        StorageBarView bar = new StorageBarView(activity,
                data.totalDeviceBytes, data.usedDeviceBytes, data.smartCacheBytes);
        LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Dim.dp(16));
        barLp.bottomMargin = Dim.dp(14);
        container.addView(bar, barLp);

        container.addView(createLegendRow(activity, ACCENT_PURPLE,
                str("morphe_music_smart_downloads_v4_storage_smart_cache"),
                formatBytes(data.smartCacheBytes), true));
        container.addView(createLegendRow(activity, 0xFF64748B,
                str("morphe_music_smart_downloads_v4_storage_used_device"),
                formatBytes(data.usedDeviceBytes), false));
        container.addView(createLegendRow(activity, ACCENT_GREEN,
                str("morphe_music_smart_downloads_v4_storage_free_device"),
                formatBytes(data.freeDeviceBytes), false));
        container.addView(createLegendRow(activity, TEXT_SECONDARY,
                str("morphe_music_smart_downloads_v4_storage_total_device"),
                formatBytes(data.totalDeviceBytes), false));
    }

    private static View createLegendRow(Activity activity, int dotColor, String label, String value, boolean highlight) {
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, Dim.dp(4), 0, Dim.dp(4));

        View dot = new View(activity);
        GradientDrawable gd = new GradientDrawable();
        gd.setShape(GradientDrawable.OVAL);
        gd.setColor(dotColor);
        dot.setBackground(gd);
        LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(Dim.dp(9), Dim.dp(9));
        dLp.setMarginEnd(Dim.dp(8));
        row.addView(dot, dLp);

        TextView lbl = new TextView(activity);
        lbl.setText(label);
        lbl.setTextColor(highlight ? TEXT_PRIMARY : TEXT_SECONDARY);
        lbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        if (highlight) lbl.setTypeface(Typeface.DEFAULT_BOLD);
        lbl.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(lbl);

        TextView val = new TextView(activity);
        val.setText(value);
        val.setTextColor(highlight ? ACCENT_PURPLE : TEXT_PRIMARY);
        val.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        val.setTypeface(Typeface.DEFAULT_BOLD);
        row.addView(val);

        return row;
    }

    private static View createStorageFileRow(Activity activity,
                                             SmartDownloadsDashboardController controller,
                                             SmartDownloadTrack track,
                                             Runnable onChanged) {
        LinearLayout card = createRowCard(activity);
        card.addView(createThumbView(activity, controller, track.videoId));

        LinearLayout info = new LinearLayout(activity);
        info.setOrientation(LinearLayout.VERTICAL);
        info.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView title = new TextView(activity);
        title.setText(track.title.isEmpty() ? track.videoId : track.title);
        title.setTextColor(TEXT_PRIMARY);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setMaxLines(1);
        title.setEllipsize(TextUtils.TruncateAt.END);
        info.addView(title);

        TextView artist = new TextView(activity);
        artist.setText(track.artist.isEmpty() ? track.videoId : track.artist);
        artist.setTextColor(TEXT_SECONDARY);
        artist.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        artist.setMaxLines(1);
        artist.setEllipsize(TextUtils.TruncateAt.END);
        info.addView(artist);

        card.addView(info);

        TextView sizeTv = new TextView(activity);
        sizeTv.setText(formatBytes(track.effectiveSizeBytes()));
        sizeTv.setTextColor(ACCENT_GREEN);
        sizeTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        sizeTv.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams szLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        szLp.setMarginEnd(Dim.dp(8));
        card.addView(sizeTv, szLp);

        TextView removeBtn = createPillAction(activity,
                str("morphe_music_smart_downloads_v4_queue_remove"),
                0x22F87171, ACCENT_RED,
                v -> controller.removeTrack(track.videoId, onChanged));
        card.addView(removeBtn);

        return card;
    }

    // endregion

    // region 3. Pinned - Protected Songs

    static void showPinnedSongs(Activity activity,
                                SmartDownloadsDashboardController controller,
                                Runnable onDashboardChanged) {
        Dialog dialog = createFullscreenDialog(activity);
        Runnable[] onAddPin = new Runnable[1];
        LinearLayout body = createScreenShell(activity, dialog,
                str("morphe_music_smart_downloads_v4_pinned_title"),
                () -> {
                    if (onAddPin[0] != null) onAddPin[0].run();
                },
                str("morphe_music_smart_downloads_v4_pinned_add"));

        TextView infoBanner = new TextView(activity);
        infoBanner.setText(str("morphe_music_smart_downloads_v4_pinned_subtitle"));
        infoBanner.setTextColor(ACCENT_BLUE);
        infoBanner.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        infoBanner.setBackground(glass(12, 0x1A38BDF8, 0x4438BDF8));
        infoBanner.setPadding(Dim.dp(12), Dim.dp(8), Dim.dp(12), Dim.dp(8));
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bLp.bottomMargin = Dim.dp(12);
        body.addView(infoBanner, bLp);

        LinearLayout listContainer = new LinearLayout(activity);
        listContainer.setOrientation(LinearLayout.VERTICAL);
        body.addView(listContainer);

        Runnable[] reload = new Runnable[1];
        reload[0] = () -> controller.loadPinnedTracks(pinned -> {
            listContainer.removeAllViews();
            if (pinned.isEmpty()) {
                listContainer.addView(emptyText(activity, str("morphe_music_smart_downloads_v4_pinned_empty")));
                return;
            }
            for (SmartDownloadTrack t : pinned) {
                LinearLayout card = createRowCard(activity);
                card.addView(createThumbView(activity, controller, t.videoId));

                LinearLayout info = new LinearLayout(activity);
                info.setOrientation(LinearLayout.VERTICAL);
                info.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                TextView title = new TextView(activity);
                title.setText(t.title.isEmpty() ? t.videoId : t.title);
                title.setTextColor(TEXT_PRIMARY);
                title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
                title.setTypeface(Typeface.DEFAULT_BOLD);
                title.setMaxLines(1);
                title.setEllipsize(TextUtils.TruncateAt.END);
                info.addView(title);

                TextView artist = new TextView(activity);
                artist.setText(t.artist.isEmpty() ? t.videoId : t.artist);
                artist.setTextColor(TEXT_SECONDARY);
                artist.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
                artist.setMaxLines(1);
                artist.setEllipsize(TextUtils.TruncateAt.END);
                info.addView(artist);

                card.addView(info);

                TextView unpinBtn = createPillAction(activity,
                        str("morphe_music_smart_downloads_action_unpin"),
                        0x3338BDF8, ACCENT_BLUE,
                        v -> controller.togglePin(t, () -> {
                            onDashboardChanged.run();
                            reload[0].run();
                        }));
                card.addView(unpinBtn);
                listContainer.addView(card);
            }
        });

        onAddPin[0] = () -> controller.loadUnpinnedTracks(unpinned -> {
            if (unpinned.isEmpty()) {
                Utils.showToastShort(str("morphe_music_smart_downloads_no_tracks"));
                return;
            }
            List<MultiChoiceDialog.Choice> choices = new ArrayList<>(unpinned.size());
            Map<String, SmartDownloadTrack> byId = new HashMap<>();
            for (SmartDownloadTrack t : unpinned) {
                choices.add(new MultiChoiceDialog.Choice(t.videoId, t.displayName()));
                byId.put(t.videoId, t);
            }
            new MultiChoiceDialog.Builder(activity,
                    str("morphe_music_smart_downloads_v4_pinned_pick_title"),
                    choices, List.of())
                    .setSaveText(str("morphe_music_smart_downloads_action_pin"))
                    .setOnSave(selected -> {
                        List<SmartDownloadTrack> toPin = new ArrayList<>();
                        for (String id : selected) {
                            SmartDownloadTrack t = byId.get(id);
                            if (t != null) toPin.add(t);
                        }
                        controller.pinSelectedTracks(toPin, () -> {
                            onDashboardChanged.run();
                            reload[0].run();
                        });
                    })
                    .show();
        });

        reload[0].run();
        dialog.show();
    }

    // endregion

    // region 4. Queued - Pending Downloads Manager

    static void showQueueManager(Activity activity,
                                 SmartDownloadsDashboardController controller,
                                 Runnable onDashboardChanged) {
        Dialog dialog = createFullscreenDialog(activity);
        LinearLayout body = createScreenShell(activity, dialog,
                str("morphe_music_smart_downloads_v4_queue_title"), null);

        LinearLayout content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);
        body.addView(content);

        Runnable[] reload = new Runnable[1];
        reload[0] = () -> controller.loadQueueOverview(data -> {
            content.removeAllViews();

            // A. Downloading
            content.addView(createSectionHeader(activity,
                    str("morphe_music_smart_downloads_v4_queue_sec_downloading"), ACCENT_BLUE));
            if (data.downloading.isEmpty()) {
                content.addView(emptyText(activity, str("morphe_music_smart_downloads_v4_queue_none_downloading")));
            } else {
                for (SmartDownloadTrack t : data.downloading) {
                    content.addView(createDownloadingRow(activity, controller, t, () -> {
                        onDashboardChanged.run();
                        reload[0].run();
                    }));
                }
            }

            // B. Waiting
            content.addView(createSectionHeader(activity,
                    str("morphe_music_smart_downloads_v4_queue_sec_waiting"), ACCENT_PINK));
            if (data.waiting.isEmpty()) {
                content.addView(emptyText(activity, str("morphe_music_smart_downloads_v4_queue_none_waiting")));
            } else {
                for (WaitingItem item : data.waiting) {
                    content.addView(createWaitingRow(activity, controller, item,
                            data.waitingConditionLabel, () -> {
                                onDashboardChanged.run();
                                reload[0].run();
                            }));
                }
            }

            // C. Listening Activity (strictly separated from actual download queue)
            content.addView(createSectionHeader(activity,
                    str("morphe_music_smart_downloads_v4_queue_sec_listening"), ACCENT_PURPLE));
            if (data.listeningActivity.isEmpty()) {
                content.addView(emptyText(activity, str("morphe_music_smart_downloads_v4_queue_none_listening")));
            } else {
                for (SmartDownloadTrack t : data.listeningActivity) {
                    content.addView(createListeningActivityRow(activity, controller, t, () -> {
                        onDashboardChanged.run();
                        reload[0].run();
                    }));
                }
            }
        });

        reload[0].run();
        dialog.show();
    }

    private static View createDownloadingRow(Activity activity,
                                             SmartDownloadsDashboardController controller,
                                             SmartDownloadTrack track,
                                             Runnable onChanged) {
        LinearLayout card = createRowCard(activity);
        card.addView(createThumbView(activity, controller, track.videoId));

        LinearLayout info = new LinearLayout(activity);
        info.setOrientation(LinearLayout.VERTICAL);
        info.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView title = new TextView(activity);
        title.setText(track.title.isEmpty() ? track.videoId : track.title);
        title.setTextColor(TEXT_PRIMARY);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setMaxLines(1);
        title.setEllipsize(TextUtils.TruncateAt.END);
        info.addView(title);

        TextView artist = new TextView(activity);
        artist.setText(track.artist.isEmpty() ? track.videoId : track.artist);
        artist.setTextColor(TEXT_SECONDARY);
        artist.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        artist.setMaxLines(1);
        artist.setEllipsize(TextUtils.TruncateAt.END);
        info.addView(artist);

        LinearLayout statusRow = new LinearLayout(activity);
        statusRow.setOrientation(LinearLayout.HORIZONTAL);
        statusRow.setGravity(Gravity.CENTER_VERTICAL);
        statusRow.setPadding(0, Dim.dp(4), 0, 0);

        ProgressBar bar = new ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal);
        bar.setIndeterminate(true);
        bar.setIndeterminateTintList(ColorStateList.valueOf(ACCENT_BLUE));
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(0, Dim.dp(6), 1f);
        bLp.setMarginEnd(Dim.dp(8));
        statusRow.addView(bar, bLp);

        TextView pct = new TextView(activity);
        pct.setText(str("morphe_music_smart_downloads_v4_queue_progress_active"));
        pct.setTextColor(ACCENT_BLUE);
        pct.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        statusRow.addView(pct);

        info.addView(statusRow);
        card.addView(info);

        TextView cancelBtn = createPillAction(activity,
                str("morphe_music_smart_downloads_v4_queue_cancel"),
                0x22F87171, ACCENT_RED,
                v -> controller.cancelActiveDownload(track.videoId, onChanged));
        ((LinearLayout.LayoutParams) cancelBtn.getLayoutParams()).setMarginStart(Dim.dp(8));
        card.addView(cancelBtn);

        return card;
    }

    private static View createWaitingRow(Activity activity,
                                         SmartDownloadsDashboardController controller,
                                         WaitingItem item,
                                         String waitingCondition,
                                         Runnable onChanged) {
        LinearLayout card = createRowCard(activity);
        String videoId = item.queueItem.videoId;
        SmartDownloadTrack track = item.track;
        card.addView(createThumbView(activity, controller, videoId));

        LinearLayout info = new LinearLayout(activity);
        info.setOrientation(LinearLayout.VERTICAL);
        info.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView title = new TextView(activity);
        title.setText(track != null && !track.title.isEmpty() ? track.title : videoId);
        title.setTextColor(TEXT_PRIMARY);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setMaxLines(1);
        title.setEllipsize(TextUtils.TruncateAt.END);
        info.addView(title);

        if (track != null && !track.artist.isEmpty()) {
            TextView artist = new TextView(activity);
            artist.setText(track.artist);
            artist.setTextColor(TEXT_SECONDARY);
            artist.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            artist.setMaxLines(1);
            artist.setEllipsize(TextUtils.TruncateAt.END);
            info.addView(artist);
        }

        TextView meta = new TextView(activity);
        meta.setText(str("morphe_music_smart_downloads_v4_queue_pos_format", item.position)
                + " • " + waitingCondition);
        meta.setTextColor(ACCENT_PINK);
        meta.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        info.addView(meta);

        card.addView(info);

        TextView removeBtn = createPillAction(activity,
                str("morphe_music_smart_downloads_v4_queue_remove"),
                0x22F87171, ACCENT_RED,
                v -> controller.removeFromQueue(videoId, onChanged));
        ((LinearLayout.LayoutParams) removeBtn.getLayoutParams()).setMarginStart(Dim.dp(8));
        card.addView(removeBtn);

        return card;
    }

    private static View createListeningActivityRow(Activity activity,
                                                   SmartDownloadsDashboardController controller,
                                                   SmartDownloadTrack track,
                                                   Runnable onChanged) {
        LinearLayout card = createRowCard(activity);
        card.addView(createThumbView(activity, controller, track.videoId));

        LinearLayout info = new LinearLayout(activity);
        info.setOrientation(LinearLayout.VERTICAL);
        info.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView title = new TextView(activity);
        title.setText(track.title.isEmpty() ? track.videoId : track.title);
        title.setTextColor(TEXT_PRIMARY);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setMaxLines(1);
        title.setEllipsize(TextUtils.TruncateAt.END);
        info.addView(title);

        TextView artist = new TextView(activity);
        artist.setText(track.artist.isEmpty() ? track.videoId : track.artist);
        artist.setTextColor(TEXT_SECONDARY);
        artist.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        artist.setMaxLines(1);
        artist.setEllipsize(TextUtils.TruncateAt.END);
        info.addView(artist);

        int threshold = SmartDownloadsManager.getPlayThreshold();
        String eligibilityText;
        int eligibilityColor;
        if (track.isExcluded) {
            eligibilityText = str("morphe_music_smart_downloads_v4_listening_excluded");
            eligibilityColor = ACCENT_RED;
        } else if (track.playCount >= threshold) {
            eligibilityText = str("morphe_music_smart_downloads_v4_listening_eligible");
            eligibilityColor = ACCENT_GREEN;
        } else {
            int remaining = Math.max(1, threshold - track.playCount);
            eligibilityText = remaining == 1
                    ? str("morphe_music_smart_downloads_v4_listening_needs_one_play")
                    : str("morphe_music_smart_downloads_v4_listening_needs_plays", remaining);
            eligibilityColor = ACCENT_AMBER;
        }

        String playsLabel = str("morphe_music_smart_downloads_state_plays", track.playCount, threshold);
        String timeAgo = formatRelativeTime(track.lastPlayedMs);
        String line = playsLabel + (timeAgo.isEmpty() ? "" : " • " + timeAgo) + " • " + eligibilityText;

        TextView meta = new TextView(activity);
        meta.setText(line);
        meta.setTextColor(eligibilityColor);
        meta.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        info.addView(meta);

        card.addView(info);

        if (!track.isExcluded) {
            TextView queueBtn = createPillAction(activity,
                    str("morphe_music_smart_downloads_v4_rec_download"),
                    0x26A855F7, ACCENT_PURPLE,
                    v -> controller.requestDownload(track.videoId, onChanged));
            ((LinearLayout.LayoutParams) queueBtn.getLayoutParams()).setMarginStart(Dim.dp(8));
            card.addView(queueBtn);
        }

        return card;
    }

    // endregion

    // region Shared UI helpers

    private static Dialog createFullscreenDialog(Activity activity) {
        Dialog dialog = new Dialog(activity, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        Window window = dialog.getWindow();
        if (window != null) {
            window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
            window.setStatusBarColor(BG_BASE);
            window.setNavigationBarColor(BG_BASE);
        }
        return dialog;
    }

    private static LinearLayout createScreenShell(Activity activity,
                                                  Dialog dialog,
                                                  String titleText,
                                                  @Nullable Runnable extraAction) {
        return createScreenShell(activity, dialog, titleText, extraAction, null);
    }

    private static LinearLayout createScreenShell(Activity activity,
                                                  Dialog dialog,
                                                  String titleText,
                                                  @Nullable Runnable extraAction,
                                                  @Nullable String extraActionText) {
        FrameLayout root = new FrameLayout(activity);
        root.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        root.setBackground(new SubBackdropDrawable());

        LinearLayout main = new LinearLayout(activity);
        main.setOrientation(LinearLayout.VERTICAL);
        main.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout topBar = new LinearLayout(activity);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(Dim.dp(8), Dim.dp(10), Dim.dp(12), Dim.dp(6));

        ImageView backBtn = new ImageView(activity);
        backBtn.setImageDrawable(new BackArrowDrawable());
        int pad = Dim.dp(10);
        backBtn.setPadding(pad, pad, pad, pad);
        backBtn.setOnClickListener(v -> dialog.dismiss());
        topBar.addView(backBtn, new LinearLayout.LayoutParams(Dim.dp(42), Dim.dp(42)));

        TextView title = new TextView(activity);
        title.setText(titleText);
        title.setTextColor(TEXT_PRIMARY);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 19);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tLp.setMarginStart(Dim.dp(6));
        topBar.addView(title, tLp);

        if (extraAction != null && extraActionText != null) {
            TextView action = createPillAction(activity, extraActionText, 0x3338BDF8, ACCENT_BLUE,
                    v -> extraAction.run());
            topBar.addView(action);
        }

        main.addView(topBar);

        ScrollView scroll = new ScrollView(activity);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout body = new LinearLayout(activity);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(Dim.dp(16), Dim.dp(4), Dim.dp(16), Dim.dp(24));
        scroll.addView(body);
        main.addView(scroll);

        root.addView(main);
        dialog.setContentView(root);
        return body;
    }

    private static LinearLayout createRowCard(Activity activity) {
        LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setBackground(glass(14, 0x14FFFFFF, 0x24FFFFFF));
        card.setPadding(Dim.dp(10), Dim.dp(10), Dim.dp(10), Dim.dp(10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = Dim.dp(8);
        card.setLayoutParams(lp);
        return card;
    }

    private static View createThumbView(Activity activity,
                                        SmartDownloadsDashboardController controller,
                                        String videoId) {
        FrameLayout box = new FrameLayout(activity);
        int size = Dim.dp(46);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(size, size);
        lp.setMarginEnd(Dim.dp(12));
        box.setLayoutParams(lp);
        box.setBackground(glass(10, 0xFF1A1A26, 0x24FFFFFF));
        box.setClipToOutline(true);
        box.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View v, Outline outline) {
                outline.setRoundRect(0, 0, v.getWidth(), v.getHeight(), Dim.dp(10));
            }
        });

        ImageView img = new ImageView(activity);
        img.setScaleType(ImageView.ScaleType.CENTER_CROP);
        box.addView(img, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        controller.loadTrackThumbnail(videoId, img::setImageBitmap);
        return box;
    }

    private static TextView createChip(Activity activity, String label) {
        TextView tv = new TextView(activity);
        tv.setText(label);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setPadding(Dim.dp(12), Dim.dp(6), Dim.dp(12), Dim.dp(6));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMarginEnd(Dim.dp(8));
        tv.setLayoutParams(lp);
        return tv;
    }

    private static void updateSortChips(TextView[] chips, int activeIdx) {
        for (int i = 0; i < chips.length; i++) {
            boolean active = (i == activeIdx);
            chips[i].setTextColor(active ? 0xFF07070D : TEXT_SECONDARY);
            chips[i].setBackground(glass(16, active ? 0xFFF4F4F5 : 0x18FFFFFF, active ? 0xFFFFFFFF : 0x2EFFFFFF));
        }
    }

    private static TextView createPillAction(Activity activity, String label, int bg, int fg,
                                             View.OnClickListener onClick) {
        TextView btn = new TextView(activity);
        btn.setText(label);
        btn.setTextColor(fg);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        btn.setTypeface(Typeface.DEFAULT_BOLD);
        btn.setPadding(Dim.dp(10), Dim.dp(6), Dim.dp(10), Dim.dp(6));
        btn.setBackground(glass(14, bg, 0x33FFFFFF));
        btn.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        btn.setOnClickListener(onClick);
        return btn;
    }

    private static TextView createSectionHeader(Activity activity, String text, int color) {
        TextView tv = new TextView(activity);
        tv.setText(text);
        tv.setTextColor(color);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setPadding(Dim.dp(2), Dim.dp(12), Dim.dp(2), Dim.dp(8));
        return tv;
    }

    private static TextView emptyText(Activity activity, String text) {
        TextView tv = new TextView(activity);
        tv.setText(text);
        tv.setTextColor(TEXT_SECONDARY);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        tv.setPadding(Dim.dp(4), Dim.dp(6), Dim.dp(4), Dim.dp(10));
        return tv;
    }

    private static GradientDrawable glass(int radiusDp, int fill, int border) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(Dim.dp(radiusDp));
        d.setStroke(Dim.dp(1), border);
        return d;
    }

    private static String formatBytes(long bytes) {
        if (bytes <= 0L) return "0 MB";
        double gb = bytes / (1024.0 * 1024.0 * 1024.0);
        if (gb >= 1.0) {
            return String.format(Locale.US, "%.1f GB", gb);
        }
        double mb = bytes / (1024.0 * 1024.0);
        if (mb >= 1.0) {
            return String.format(Locale.US, "%.1f MB", mb);
        }
        long kb = Math.max(1L, bytes / 1024L);
        return kb + " KB";
    }

    private static String formatRelativeTime(long timestampMs) {
        if (timestampMs <= 0) return "";
        long diff = Math.max(0, System.currentTimeMillis() - timestampMs);
        long mins = TimeUnit.MILLISECONDS.toMinutes(diff);
        if (mins < 1) return str("morphe_music_smart_downloads_v4_time_just_now");
        if (mins < 60) return str("morphe_music_smart_downloads_v4_time_min_ago", mins);
        long hrs = TimeUnit.MILLISECONDS.toHours(diff);
        if (hrs < 24) return str("morphe_music_smart_downloads_v4_time_hr_ago", hrs);
        return str("morphe_music_smart_downloads_v4_time_day_ago", TimeUnit.MILLISECONDS.toDays(diff));
    }

    private static final class StorageBarView extends View {
        private final long totalBytes;
        private final long usedBytes;
        private final long smartBytes;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private final Path clipPath = new Path();

        StorageBarView(Activity activity, long totalBytes, long usedBytes, long smartBytes) {
            super(activity);
            this.totalBytes = Math.max(1L, totalBytes);
            this.usedBytes = Math.max(0L, Math.min(this.totalBytes, usedBytes));
            this.smartBytes = Math.max(0L, Math.min(this.usedBytes, smartBytes));
        }

        @Override
        protected void onDraw(@NonNull Canvas canvas) {
            float w = getWidth();
            float h = getHeight();
            if (w <= 0 || h <= 0) return;
            float r = h / 2f;

            clipPath.reset();
            rect.set(0, 0, w, h);
            clipPath.addRoundRect(rect, r, r, Path.Direction.CW);
            canvas.save();
            canvas.clipPath(clipPath);

            // Free storage track
            paint.setColor(0xFF1E2233);
            canvas.drawRect(0, 0, w, h, paint);

            float otherUsedBytes = Math.max(0f, usedBytes - smartBytes);
            float otherW = (otherUsedBytes / (float) totalBytes) * w;
            float smartW = smartBytes > 0
                    ? Math.max(Dim.dp(8), (smartBytes / (float) totalBytes) * w)
                    : 0f;
            if (otherW + smartW > w) {
                otherW = Math.max(0f, w - smartW);
            }

            if (otherW > 0f) {
                paint.setColor(0xFF64748B);
                canvas.drawRect(0, 0, otherW, h, paint);
            }
            if (smartW > 0f) {
                paint.setShader(new LinearGradient(
                        otherW, 0, otherW + smartW, 0,
                        ACCENT_PURPLE, ACCENT_PINK, Shader.TileMode.CLAMP));
                canvas.drawRect(otherW, 0, otherW + smartW, h, paint);
                paint.setShader(null);
            }

            canvas.restore();
        }
    }

    private static final class BackArrowDrawable extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();

        @Override
        public void draw(@NonNull Canvas canvas) {
            float w = getBounds().width();
            float h = getBounds().height();
            float sx = w / 24f;
            float sy = h / 24f;
            paint.setColor(TEXT_PRIMARY);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            paint.setStrokeWidth(2f * sx);
            path.reset();
            path.moveTo(19 * sx, 12 * sy);
            path.lineTo(5 * sx, 12 * sy);
            path.moveTo(11 * sx, 6 * sy);
            path.lineTo(5 * sx, 12 * sy);
            path.lineTo(11 * sx, 18 * sy);
            canvas.drawPath(path, paint);
        }

        @Override public void setAlpha(int alpha) {}
        @Override public void setColorFilter(@Nullable ColorFilter colorFilter) {}
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    private static final class SubBackdropDrawable extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        @Override
        public void draw(@NonNull Canvas canvas) {
            float w = getBounds().width();
            float h = getBounds().height();
            if (w <= 0 || h <= 0) return;
            paint.setShader(null);
            paint.setColor(BG_BASE);
            canvas.drawRect(0, 0, w, h, paint);

            paint.setShader(new RadialGradient(
                    w * 0.8f, h * 0.08f, w * 0.7f,
                    new int[]{0x336366F1, 0x1AA855F7, 0x0007070D},
                    new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
            canvas.drawRect(0, 0, w, h * 0.45f, paint);
            paint.setShader(null);
        }

        @Override public void setAlpha(int alpha) {}
        @Override public void setColorFilter(@Nullable ColorFilter colorFilter) {}
        @Override public int getOpacity() { return PixelFormat.OPAQUE; }
    }

    // endregion
}
