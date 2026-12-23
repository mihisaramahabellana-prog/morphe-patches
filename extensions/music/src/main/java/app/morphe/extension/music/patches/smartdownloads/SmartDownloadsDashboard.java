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
import android.graphics.Color;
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
import android.widget.CheckBox;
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

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

import app.morphe.extension.music.patches.smartdownloads.SmartDownloadsDashboardController.DashboardState;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.settings.BooleanSetting;
import app.morphe.extension.shared.settings.preference.CustomDialogListPreference;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;

/**
 * Smart Downloads V4 full-screen dark liquid-glass dashboard.
 */
public final class SmartDownloadsDashboard {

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
    private static final int LINK_BLUE = 0xFF93C5FD;

    private static final int MAX_RECENT_PREVIEW = 4;

    private final Activity activity;
    private final Dialog dialog;
    private final SmartDownloadsDashboardController controller = new SmartDownloadsDashboardController();

    private EditText searchInput;
    private LinearLayout searchContainer;
    private TextView statusPillText;
    private View statusDot;
    private LinearLayout statusPill;

    private TextView statTotalValue;
    private TextView statCacheValue;
    private TextView statPinnedValue;
    private TextView statQueuedValue;

    private LinearLayout recommendationsContainer;
    private LinearLayout recentActivityContainer;

    private String currentQuery = "";
    private boolean loadingRecommendations;
    @Nullable
    private DashboardState latestState;

    private SmartDownloadsDashboard(Activity activity) {
        this.activity = activity;
        this.dialog = new Dialog(activity, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
    }

    public static void show(Activity activity) {
        new SmartDownloadsDashboard(activity).open();
    }

    private void open() {
        Window window = dialog.getWindow();
        if (window != null) {
            window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
            window.setStatusBarColor(BG_BASE);
            window.setNavigationBarColor(BG_BASE);
        }

        dialog.setContentView(buildRootView());
        dialog.show();

        refreshDashboard(true);
        refreshRecommendations(false);
    }

    private View buildRootView() {
        FrameLayout root = new FrameLayout(activity);
        root.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        root.setBackground(new AuraBackdropDrawable());

        LinearLayout mainCol = new LinearLayout(activity);
        mainCol.setOrientation(LinearLayout.VERTICAL);
        mainCol.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        mainCol.addView(buildTopAppBar());
        mainCol.addView(buildSearchContainer());

        ScrollView scroll = new ScrollView(activity);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout.LayoutParams scrollLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        scroll.setLayoutParams(scrollLp);

        LinearLayout body = new LinearLayout(activity);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(Dim.dp(16), Dim.dp(4), Dim.dp(16), Dim.dp(20));

        body.addView(buildHeroSection());
        body.addView(buildSummaryRow());
        body.addView(buildRecommendationsSection());
        body.addView(buildRecentActivitySection());

        scroll.addView(body);
        mainCol.addView(scroll);
        mainCol.addView(buildBottomBar());

        root.addView(mainCol);
        return root;
    }

    private View buildTopAppBar() {
        LinearLayout bar = new LinearLayout(activity);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(Dim.dp(8), Dim.dp(10), Dim.dp(8), Dim.dp(6));

        ImageView backBtn = createIconButton(new VectorIconDrawable(VectorIconDrawable.TYPE_BACK, TEXT_PRIMARY),
                v -> dialog.dismiss());
        bar.addView(backBtn);

        TextView title = new TextView(activity);
        title.setText(str("morphe_music_smart_downloads_dashboard_title"));
        title.setTextColor(TEXT_PRIMARY);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        titleLp.setMarginStart(Dim.dp(8));
        bar.addView(title, titleLp);

        ImageView searchBtn = createIconButton(new VectorIconDrawable(VectorIconDrawable.TYPE_SEARCH, TEXT_PRIMARY),
                v -> toggleSearchBar());
        bar.addView(searchBtn);

        ImageView overflowBtn = createIconButton(new VectorIconDrawable(VectorIconDrawable.TYPE_OVERFLOW, TEXT_PRIMARY),
                v -> showOverflowMenu());
        bar.addView(overflowBtn);

        return bar;
    }

    private View buildSearchContainer() {
        searchContainer = new LinearLayout(activity);
        searchContainer.setOrientation(LinearLayout.HORIZONTAL);
        searchContainer.setGravity(Gravity.CENTER_VERTICAL);
        searchContainer.setVisibility(View.GONE);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(Dim.dp(16), Dim.dp(2), Dim.dp(16), Dim.dp(8));
        searchContainer.setLayoutParams(lp);
        searchContainer.setBackground(createGlassDrawable(14, 0x1AFFFFFF, 0x2EFFFFFF));
        searchContainer.setPadding(Dim.dp(12), Dim.dp(4), Dim.dp(12), Dim.dp(4));

        searchInput = new EditText(activity);
        searchInput.setHint(str("morphe_music_smart_downloads_search_hint"));
        searchInput.setHintTextColor(TEXT_MUTED);
        searchInput.setTextColor(TEXT_PRIMARY);
        searchInput.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        searchInput.setBackground(null);
        searchInput.setSingleLine(true);
        searchInput.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        searchInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                currentQuery = s != null ? s.toString() : "";
                refreshDashboard(false);
            }
            @Override public void afterTextChanged(Editable s) {}
        });
        searchContainer.addView(searchInput);

        TextView clearBtn = new TextView(activity);
        clearBtn.setText("✕");
        clearBtn.setTextColor(TEXT_SECONDARY);
        clearBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        clearBtn.setPadding(Dim.dp(8), Dim.dp(4), Dim.dp(4), Dim.dp(4));
        clearBtn.setOnClickListener(v -> {
            searchInput.setText("");
            toggleSearchBar();
        });
        searchContainer.addView(clearBtn);

        return searchContainer;
    }

    private void toggleSearchBar() {
        boolean show = searchContainer.getVisibility() != View.VISIBLE;
        searchContainer.setVisibility(show ? View.VISIBLE : View.GONE);
        if (!show) {
            searchInput.setText("");
            currentQuery = "";
            refreshDashboard(false);
        } else {
            searchInput.requestFocus();
        }
    }

    private View buildHeroSection() {
        LinearLayout hero = new LinearLayout(activity);
        hero.setOrientation(LinearLayout.HORIZONTAL);
        hero.setGravity(Gravity.CENTER_VERTICAL);
        hero.setPadding(Dim.dp(4), Dim.dp(10), Dim.dp(4), Dim.dp(18));

        View orb = new View(activity);
        int orbSize = Dim.dp(92);
        LinearLayout.LayoutParams orbLp = new LinearLayout.LayoutParams(orbSize, orbSize);
        orbLp.setMarginEnd(Dim.dp(16));
        orb.setBackground(new HeroOrbDrawable());
        hero.addView(orb, orbLp);

        LinearLayout rightCol = new LinearLayout(activity);
        rightCol.setOrientation(LinearLayout.VERTICAL);
        rightCol.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        LinearLayout badgeWrapper = new LinearLayout(activity);
        badgeWrapper.setGravity(Gravity.END);
        statusPill = new LinearLayout(activity);
        statusPill.setOrientation(LinearLayout.HORIZONTAL);
        statusPill.setGravity(Gravity.CENTER_VERTICAL);
        statusPill.setPadding(Dim.dp(10), Dim.dp(4), Dim.dp(12), Dim.dp(4));
        statusPill.setOnClickListener(v -> {
            Settings.SMART_DOWNLOADS.save(!Settings.SMART_DOWNLOADS.get());
            refreshDashboard(false);
        });

        statusDot = new View(activity);
        int dotSize = Dim.dp(7);
        LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(dotSize, dotSize);
        dotLp.setMarginEnd(Dim.dp(6));
        statusPill.addView(statusDot, dotLp);

        statusPillText = new TextView(activity);
        statusPillText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        statusPillText.setTypeface(Typeface.DEFAULT_BOLD);
        statusPill.addView(statusPillText);

        badgeWrapper.addView(statusPill);
        rightCol.addView(badgeWrapper);

        TextView heroTitle = new TextView(activity);
        heroTitle.setText(str("morphe_music_smart_downloads_v4_hero_title"));
        heroTitle.setTextColor(TEXT_PRIMARY);
        heroTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        heroTitle.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams htLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        htLp.topMargin = Dim.dp(6);
        rightCol.addView(heroTitle, htLp);

        TextView heroSub = new TextView(activity);
        heroSub.setText(str("morphe_music_smart_downloads_v4_hero_subtitle"));
        heroSub.setTextColor(0xFFD4D4D8);
        heroSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        heroSub.setLineSpacing(Dim.dp(2), 1f);
        LinearLayout.LayoutParams hsLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hsLp.topMargin = Dim.dp(4);
        rightCol.addView(heroSub, hsLp);

        hero.addView(rightCol);
        return hero;
    }

    private View buildSummaryRow() {
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setWeightSum(4f);
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rowLp.bottomMargin = Dim.dp(18);
        row.setLayoutParams(rowLp);

        statTotalValue = new TextView(activity);
        statCacheValue = new TextView(activity);
        statPinnedValue = new TextView(activity);
        statQueuedValue = new TextView(activity);

        row.addView(createStatCard(
                VectorIconDrawable.TYPE_MUSIC, ACCENT_PURPLE, 0x22A855F7,
                statTotalValue, str("morphe_music_smart_downloads_v4_stat_total"),
                false, v -> SmartDownloadsSubScreens.showTotalSongsLibrary(
                        activity, controller, () -> refreshDashboard(true), dialog::dismiss)));
        row.addView(createStatCard(
                VectorIconDrawable.TYPE_DATABASE, ACCENT_GREEN, 0x2234D399,
                statCacheValue, str("morphe_music_smart_downloads_v4_stat_cache"),
                false, v -> SmartDownloadsSubScreens.showStorageOverview(
                        activity, controller, () -> refreshDashboard(true))));
        row.addView(createStatCard(
                VectorIconDrawable.TYPE_PIN, ACCENT_BLUE, 0x2238BDF8,
                statPinnedValue, str("morphe_music_smart_downloads_v4_stat_pinned"),
                false, v -> SmartDownloadsSubScreens.showPinnedSongs(
                        activity, controller, () -> refreshDashboard(true))));
        row.addView(createStatCard(
                VectorIconDrawable.TYPE_QUEUE, ACCENT_PINK, 0x22F472B6,
                statQueuedValue, str("morphe_music_smart_downloads_v4_stat_queued"),
                true, v -> SmartDownloadsSubScreens.showQueueManager(
                        activity, controller, () -> refreshDashboard(true))));

        return row;
    }

    private View createStatCard(int iconType, int accentColor, int glowTint,
                                TextView valueView, String labelText,
                                boolean isLast, View.OnClickListener onClick) {
        LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setPadding(Dim.dp(6), Dim.dp(12), Dim.dp(6), Dim.dp(12));
        card.setBackground(createStatGlassDrawable(glowTint));
        card.setOnClickListener(onClick);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        if (!isLast) lp.setMarginEnd(Dim.dp(8));
        card.setLayoutParams(lp);

        ImageView icon = new ImageView(activity);
        icon.setImageDrawable(new VectorIconDrawable(iconType, accentColor));
        int iconSize = Dim.dp(22);
        LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(iconSize, iconSize);
        iconLp.bottomMargin = Dim.dp(8);
        card.addView(icon, iconLp);

        valueView.setText("0");
        valueView.setTextColor(TEXT_PRIMARY);
        valueView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        valueView.setTypeface(Typeface.DEFAULT_BOLD);
        valueView.setMaxLines(1);
        card.addView(valueView);

        TextView label = new TextView(activity);
        label.setText(labelText);
        label.setTextColor(TEXT_SECONDARY);
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        label.setMaxLines(1);
        label.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams labelLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        labelLp.topMargin = Dim.dp(2);
        card.addView(label, labelLp);

        return card;
    }

    private View buildRecommendationsSection() {
        LinearLayout section = new LinearLayout(activity);
        section.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams secLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        secLp.bottomMargin = Dim.dp(20);
        section.setLayoutParams(secLp);

        LinearLayout headerRow = new LinearLayout(activity);
        headerRow.setOrientation(LinearLayout.HORIZONTAL);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);
        headerRow.setOnClickListener(v -> refreshRecommendations(true));

        ImageView sparkle = new ImageView(activity);
        sparkle.setImageDrawable(new VectorIconDrawable(VectorIconDrawable.TYPE_SPARKLE, 0xFF818CF8));
        LinearLayout.LayoutParams spLp = new LinearLayout.LayoutParams(Dim.dp(20), Dim.dp(20));
        spLp.setMarginEnd(Dim.dp(8));
        headerRow.addView(sparkle, spLp);

        TextView title = new TextView(activity);
        title.setText(str("morphe_music_smart_downloads_v4_rec_title"));
        title.setTextColor(TEXT_PRIMARY);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        headerRow.addView(title);

        ImageView chevron = new ImageView(activity);
        chevron.setImageDrawable(new VectorIconDrawable(VectorIconDrawable.TYPE_CHEVRON_RIGHT, TEXT_SECONDARY));
        headerRow.addView(chevron, new LinearLayout.LayoutParams(Dim.dp(18), Dim.dp(18)));
        section.addView(headerRow);

        TextView subtitle = new TextView(activity);
        subtitle.setText(str("morphe_music_smart_downloads_v4_rec_subtitle"));
        subtitle.setTextColor(TEXT_SECONDARY);
        subtitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        subLp.topMargin = Dim.dp(2);
        subLp.bottomMargin = Dim.dp(12);
        section.addView(subtitle, subLp);

        HorizontalScrollView scroll = new HorizontalScrollView(activity);
        scroll.setHorizontalScrollBarEnabled(false);
        recommendationsContainer = new LinearLayout(activity);
        recommendationsContainer.setOrientation(LinearLayout.HORIZONTAL);
        scroll.addView(recommendationsContainer);
        section.addView(scroll);

        return section;
    }

    private View buildRecentActivitySection() {
        LinearLayout section = new LinearLayout(activity);
        section.setOrientation(LinearLayout.VERTICAL);

        LinearLayout headerRow = new LinearLayout(activity);
        headerRow.setOrientation(LinearLayout.HORIZONTAL);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams hLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hLp.bottomMargin = Dim.dp(10);
        headerRow.setLayoutParams(hLp);

        TextView title = new TextView(activity);
        title.setText(str("morphe_music_smart_downloads_v4_recent_title"));
        title.setTextColor(TEXT_PRIMARY);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        headerRow.addView(title);

        TextView seeAll = new TextView(activity);
        seeAll.setText(str("morphe_music_smart_downloads_v4_see_all"));
        seeAll.setTextColor(LINK_BLUE);
        seeAll.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        seeAll.setTypeface(Typeface.DEFAULT_BOLD);
        seeAll.setPadding(Dim.dp(8), Dim.dp(4), 0, Dim.dp(4));
        seeAll.setOnClickListener(v -> showAllTracksDialog());
        headerRow.addView(seeAll);

        section.addView(headerRow);

        recentActivityContainer = new LinearLayout(activity);
        recentActivityContainer.setOrientation(LinearLayout.VERTICAL);
        section.addView(recentActivityContainer);

        return section;
    }

    private View buildBottomBar() {
        LinearLayout bar = new LinearLayout(activity);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(Dim.dp(16), Dim.dp(10), Dim.dp(16), Dim.dp(14));
        bar.setBackgroundColor(0xD907070D);

        bar.addView(createBottomPillButton(
                VectorIconDrawable.TYPE_BACKUP,
                str("morphe_music_smart_downloads_v4_btn_backup"),
                v -> controller.exportBackup()));

        View gap = new View(activity);
        bar.addView(gap, new LinearLayout.LayoutParams(Dim.dp(12), 1));

        bar.addView(createBottomPillButton(
                VectorIconDrawable.TYPE_RESTORE,
                str("morphe_music_smart_downloads_v4_btn_restore"),
                v -> controller.importBackup(() -> refreshDashboard(false))));

        View gap2 = new View(activity);
        bar.addView(gap2, new LinearLayout.LayoutParams(Dim.dp(12), 1));

        FrameLayout settingsBtn = new FrameLayout(activity);
        int circleSize = Dim.dp(48);
        settingsBtn.setLayoutParams(new LinearLayout.LayoutParams(circleSize, circleSize));
        settingsBtn.setBackground(createPurpleCircleButtonDrawable());
        settingsBtn.setOnClickListener(v -> showQuickSettingsDialog());

        ImageView gear = new ImageView(activity);
        gear.setImageDrawable(new VectorIconDrawable(VectorIconDrawable.TYPE_SETTINGS, TEXT_PRIMARY));
        FrameLayout.LayoutParams gearLp = new FrameLayout.LayoutParams(Dim.dp(22), Dim.dp(22), Gravity.CENTER);
        settingsBtn.addView(gear, gearLp);

        bar.addView(settingsBtn);
        return bar;
    }

    private View createBottomPillButton(int iconType, String labelText, View.OnClickListener onClick) {
        LinearLayout pill = new LinearLayout(activity);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER);
        pill.setLayoutParams(new LinearLayout.LayoutParams(0, Dim.dp(48), 1f));
        pill.setBackground(createGlassDrawable(24, 0x1E262338, 0x38FFFFFF));
        pill.setOnClickListener(onClick);

        ImageView icon = new ImageView(activity);
        icon.setImageDrawable(new VectorIconDrawable(iconType, TEXT_PRIMARY));
        LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(Dim.dp(18), Dim.dp(18));
        iconLp.setMarginEnd(Dim.dp(8));
        pill.addView(icon, iconLp);

        TextView text = new TextView(activity);
        text.setText(labelText);
        text.setTextColor(TEXT_PRIMARY);
        text.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        text.setTypeface(Typeface.DEFAULT_BOLD);
        pill.addView(text);

        return pill;
    }

    private void refreshDashboard(boolean syncStorage) {
        controller.loadState(currentQuery, syncStorage, this::bindState);
    }

    private void refreshRecommendations(boolean forceRefresh) {
        loadingRecommendations = true;
        renderRecommendations(latestState != null ? latestState.recommendations : List.of());
        controller.loadRecommendations(currentQuery, forceRefresh, recs -> {
            loadingRecommendations = false;
            renderRecommendations(recs);
        });
    }

    private void bindState(DashboardState state) {
        this.latestState = state;

        if (state.smartDownloadsEnabled) {
            statusPillText.setText(str("morphe_music_smart_downloads_v4_status_active"));
            statusPillText.setTextColor(ACCENT_GREEN);
            statusDot.setBackground(createCircleDrawable(ACCENT_GREEN));
            statusPill.setBackground(createGlassDrawable(16, 0x2610B981, 0x6634D399));
        } else {
            statusPillText.setText(str("morphe_music_smart_downloads_v4_status_paused"));
            statusPillText.setTextColor(ACCENT_AMBER);
            statusDot.setBackground(createCircleDrawable(ACCENT_AMBER));
            statusPill.setBackground(createGlassDrawable(16, 0x26F59E0B, 0x66FBBF24));
        }

        statTotalValue.setText(String.valueOf(state.totalSongs));
        statCacheValue.setText(str("morphe_music_smart_downloads_v4_stat_mb_format", state.cacheUsedMb));
        statPinnedValue.setText(String.valueOf(state.pinnedCount));
        statQueuedValue.setText(String.valueOf(state.queuedCount));

        renderRecommendations(state.recommendations);
        renderRecentActivity(state.recentTracks);
    }

    private void renderRecommendations(List<SmartRecommendation> recs) {
        recommendationsContainer.removeAllViews();

        if (recs.isEmpty()) {
            LinearLayout emptyCard = new LinearLayout(activity);
            emptyCard.setOrientation(LinearLayout.VERTICAL);
            emptyCard.setPadding(Dim.dp(16), Dim.dp(14), Dim.dp(16), Dim.dp(14));
            emptyCard.setBackground(createGlassDrawable(16, 0x14FFFFFF, 0x24FFFFFF));
            emptyCard.setLayoutParams(new LinearLayout.LayoutParams(Dim.dp(280), ViewGroup.LayoutParams.WRAP_CONTENT));

            TextView msg = new TextView(activity);
            msg.setText(str(loadingRecommendations
                    ? "morphe_music_smart_downloads_v4_rec_loading"
                    : "morphe_music_smart_downloads_v4_rec_empty"));
            msg.setTextColor(TEXT_SECONDARY);
            msg.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            emptyCard.addView(msg);

            if (!loadingRecommendations) {
                TextView refreshBtn = new TextView(activity);
                refreshBtn.setText(str("morphe_music_smart_downloads_v4_rec_refresh"));
                refreshBtn.setTextColor(LINK_BLUE);
                refreshBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
                refreshBtn.setTypeface(Typeface.DEFAULT_BOLD);
                refreshBtn.setPadding(0, Dim.dp(8), 0, 0);
                refreshBtn.setOnClickListener(v -> refreshRecommendations(true));
                emptyCard.addView(refreshBtn);
            }

            recommendationsContainer.addView(emptyCard);
            return;
        }

        for (SmartRecommendation rec : recs) {
            recommendationsContainer.addView(createRecommendationCard(rec));
        }
    }

    private View createRecommendationCard(SmartRecommendation rec) {
        LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(createGlassDrawable(16, 0x16FFFFFF, 0x26FFFFFF));
        card.setPadding(Dim.dp(6), Dim.dp(6), Dim.dp(6), Dim.dp(8));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                Dim.dp(136), ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMarginEnd(Dim.dp(10));
        card.setLayoutParams(lp);

        FrameLayout artFrame = new FrameLayout(activity);
        LinearLayout.LayoutParams artLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Dim.dp(116));
        artLp.bottomMargin = Dim.dp(8);
        artFrame.setLayoutParams(artLp);
        artFrame.setBackground(createGlassDrawable(12, 0xFF1A1A26, 0x1FFFFFFF));
        clipRounded(artFrame, Dim.dp(12));

        ImageView placeholder = new ImageView(activity);
        placeholder.setImageDrawable(new VectorIconDrawable(VectorIconDrawable.TYPE_MUSIC, 0x66FFFFFF));
        artFrame.addView(placeholder, new FrameLayout.LayoutParams(Dim.dp(34), Dim.dp(34), Gravity.CENTER));

        ImageView cover = new ImageView(activity);
        cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
        artFrame.addView(cover, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        controller.loadRecommendationThumbnail(rec, bmp -> {
            cover.setImageBitmap(bmp);
            placeholder.setVisibility(View.GONE);
        });

        TextView matchBadge = new TextView(activity);
        matchBadge.setText(str("morphe_music_smart_downloads_v4_rec_match_format", rec.matchPercent));
        matchBadge.setTextColor(TEXT_PRIMARY);
        matchBadge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        matchBadge.setTypeface(Typeface.DEFAULT_BOLD);
        matchBadge.setPadding(Dim.dp(8), Dim.dp(3), Dim.dp(8), Dim.dp(3));
        matchBadge.setBackground(createGlassDrawable(12, 0xB811111A, 0x33FFFFFF));
        FrameLayout.LayoutParams badgeLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.END);
        badgeLp.setMargins(0, Dim.dp(6), Dim.dp(6), 0);
        artFrame.addView(matchBadge, badgeLp);

        card.addView(artFrame);

        LinearLayout metaRow = new LinearLayout(activity);
        metaRow.setOrientation(LinearLayout.HORIZONTAL);
        metaRow.setGravity(Gravity.CENTER_VERTICAL);
        metaRow.setPadding(Dim.dp(4), 0, Dim.dp(2), Dim.dp(8));

        LinearLayout textCol = new LinearLayout(activity);
        textCol.setOrientation(LinearLayout.VERTICAL);
        textCol.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView title = new TextView(activity);
        title.setText(rec.title);
        title.setTextColor(TEXT_PRIMARY);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setMaxLines(1);
        title.setEllipsize(TextUtils.TruncateAt.END);
        textCol.addView(title);

        TextView artist = new TextView(activity);
        artist.setText(rec.artist.isEmpty() ? rec.reason : rec.artist);
        artist.setTextColor(TEXT_SECONDARY);
        artist.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        artist.setMaxLines(1);
        artist.setEllipsize(TextUtils.TruncateAt.END);
        textCol.addView(artist);

        metaRow.addView(textCol);

        ImageView menuBtn = new ImageView(activity);
        menuBtn.setImageDrawable(new VectorIconDrawable(VectorIconDrawable.TYPE_OVERFLOW, TEXT_SECONDARY));
        menuBtn.setPadding(Dim.dp(4), Dim.dp(4), Dim.dp(2), Dim.dp(4));
        menuBtn.setOnClickListener(v -> controller.showRecommendationMenu(activity, rec, () -> refreshDashboard(false)));
        metaRow.addView(menuBtn, new LinearLayout.LayoutParams(Dim.dp(22), Dim.dp(26)));

        card.addView(metaRow);

        LinearLayout downloadBtn = new LinearLayout(activity);
        downloadBtn.setOrientation(LinearLayout.HORIZONTAL);
        downloadBtn.setGravity(Gravity.CENTER);
        downloadBtn.setBackground(createSolidPillDrawable(0xFFF4F4F5, 16));
        LinearLayout.LayoutParams btnLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Dim.dp(32));
        btnLp.setMargins(Dim.dp(2), 0, Dim.dp(2), 0);
        downloadBtn.setLayoutParams(btnLp);
        downloadBtn.setOnClickListener(v ->
                controller.acceptRecommendation(activity, rec, () -> refreshDashboard(false)));

        ImageView dlIcon = new ImageView(activity);
        dlIcon.setImageDrawable(new VectorIconDrawable(VectorIconDrawable.TYPE_DOWNLOAD, 0xFF111118));
        LinearLayout.LayoutParams dlIconLp = new LinearLayout.LayoutParams(Dim.dp(14), Dim.dp(14));
        dlIconLp.setMarginEnd(Dim.dp(5));
        downloadBtn.addView(dlIcon, dlIconLp);

        TextView dlText = new TextView(activity);
        dlText.setText(str("morphe_music_smart_downloads_v4_rec_download"));
        dlText.setTextColor(0xFF111118);
        dlText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        dlText.setTypeface(Typeface.DEFAULT_BOLD);
        downloadBtn.addView(dlText);

        card.addView(downloadBtn);
        return card;
    }

    private void renderRecentActivity(List<SmartDownloadTrack> tracks) {
        recentActivityContainer.removeAllViews();

        if (tracks.isEmpty()) {
            TextView empty = new TextView(activity);
            empty.setText(str("morphe_music_smart_downloads_no_tracks"));
            empty.setTextColor(TEXT_SECONDARY);
            empty.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            empty.setPadding(Dim.dp(4), Dim.dp(8), Dim.dp(4), Dim.dp(12));
            recentActivityContainer.addView(empty);
            return;
        }

        int count = Math.min(MAX_RECENT_PREVIEW, tracks.size());
        for (int i = 0; i < count; i++) {
            recentActivityContainer.addView(createActivityRow(tracks.get(i)));
        }
    }

    private View createActivityRow(SmartDownloadTrack track) {
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(Dim.dp(2), Dim.dp(8), Dim.dp(2), Dim.dp(8));
        row.setOnClickListener(v -> controller.showTrackActions(activity, track, () -> refreshDashboard(false)));

        FrameLayout thumbBox = new FrameLayout(activity);
        int thumbSize = Dim.dp(48);
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(thumbSize, thumbSize);
        tLp.setMarginEnd(Dim.dp(12));
        thumbBox.setLayoutParams(tLp);
        thumbBox.setBackground(createGlassDrawable(10, 0xFF1A1A24, 0x22FFFFFF));
        clipRounded(thumbBox, Dim.dp(10));

        ImageView placeholder = new ImageView(activity);
        placeholder.setImageDrawable(new VectorIconDrawable(VectorIconDrawable.TYPE_MUSIC, 0x55FFFFFF));
        thumbBox.addView(placeholder, new FrameLayout.LayoutParams(Dim.dp(22), Dim.dp(22), Gravity.CENTER));

        ImageView thumb = new ImageView(activity);
        thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
        thumbBox.addView(thumb, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        controller.loadTrackThumbnail(track.videoId, bmp -> {
            thumb.setImageBitmap(bmp);
            placeholder.setVisibility(View.GONE);
        });
        row.addView(thumbBox);

        LinearLayout infoCol = new LinearLayout(activity);
        infoCol.setOrientation(LinearLayout.VERTICAL);
        infoCol.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView title = new TextView(activity);
        title.setText(track.title.isEmpty() ? track.videoId : track.title);
        title.setTextColor(TEXT_PRIMARY);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setMaxLines(1);
        title.setEllipsize(TextUtils.TruncateAt.END);
        infoCol.addView(title);

        TextView artist = new TextView(activity);
        artist.setText(track.artist.isEmpty() ? track.videoId : track.artist);
        artist.setTextColor(TEXT_SECONDARY);
        artist.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        artist.setMaxLines(1);
        artist.setEllipsize(TextUtils.TruncateAt.END);
        infoCol.addView(artist);

        row.addView(infoCol);

        LinearLayout statusCol = new LinearLayout(activity);
        statusCol.setOrientation(LinearLayout.VERTICAL);
        statusCol.setGravity(Gravity.END);
        LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        stLp.setMarginStart(Dim.dp(8));
        stLp.setMarginEnd(Dim.dp(6));
        statusCol.setLayoutParams(stLp);

        LinearLayout topStatus = new LinearLayout(activity);
        topStatus.setOrientation(LinearLayout.HORIZONTAL);
        topStatus.setGravity(Gravity.CENTER_VERTICAL);

        if (track.isDownloading) {
            ImageView icon = new ImageView(activity);
            icon.setImageDrawable(new VectorIconDrawable(VectorIconDrawable.TYPE_DOWNLOAD_CIRCLE, ACCENT_BLUE));
            LinearLayout.LayoutParams iLp = new LinearLayout.LayoutParams(Dim.dp(15), Dim.dp(15));
            iLp.setMarginEnd(Dim.dp(5));
            topStatus.addView(icon, iLp);

            TextView lbl = new TextView(activity);
            lbl.setText(str("morphe_music_smart_downloads_v4_state_downloading"));
            lbl.setTextColor(ACCENT_BLUE);
            lbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            topStatus.addView(lbl);
            statusCol.addView(topStatus);

            ProgressBar bar = new ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal);
            bar.setIndeterminate(true);
            bar.setIndeterminateTintList(ColorStateList.valueOf(ACCENT_PURPLE));
            LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(Dim.dp(74), Dim.dp(6));
            bLp.topMargin = Dim.dp(4);
            statusCol.addView(bar, bLp);
        } else if (track.isCached) {
            ImageView icon = new ImageView(activity);
            icon.setImageDrawable(new VectorIconDrawable(VectorIconDrawable.TYPE_CHECK_CIRCLE, 0xFF22C55E));
            LinearLayout.LayoutParams iLp = new LinearLayout.LayoutParams(Dim.dp(15), Dim.dp(15));
            iLp.setMarginEnd(Dim.dp(5));
            topStatus.addView(icon, iLp);

            TextView lbl = new TextView(activity);
            lbl.setText(str("morphe_music_smart_downloads_v4_state_cached"));
            lbl.setTextColor(0xFF4ADE80);
            lbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            topStatus.addView(lbl);
            statusCol.addView(topStatus);

            TextView time = new TextView(activity);
            time.setText(formatRelativeTime(track.cachedAtMs > 0 ? track.cachedAtMs : track.lastPlayedMs));
            time.setTextColor(TEXT_SECONDARY);
            time.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            statusCol.addView(time);
        } else if (!track.failureReason.isEmpty()) {
            TextView lbl = new TextView(activity);
            lbl.setText(str("morphe_music_smart_downloads_v4_state_failed"));
            lbl.setTextColor(ACCENT_RED);
            lbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            statusCol.addView(lbl);
        } else {
            TextView lbl = new TextView(activity);
            lbl.setText(str("morphe_music_smart_downloads_state_plays",
                    track.playCount, SmartDownloadsManager.getPlayThreshold()));
            lbl.setTextColor(TEXT_SECONDARY);
            lbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            statusCol.addView(lbl);
        }

        row.addView(statusCol);

        ImageView menuBtn = new ImageView(activity);
        menuBtn.setImageDrawable(new VectorIconDrawable(VectorIconDrawable.TYPE_OVERFLOW, TEXT_SECONDARY));
        menuBtn.setPadding(Dim.dp(4), Dim.dp(6), Dim.dp(2), Dim.dp(6));
        menuBtn.setOnClickListener(v -> controller.showTrackActions(activity, track, () -> refreshDashboard(false)));
        row.addView(menuBtn, new LinearLayout.LayoutParams(Dim.dp(22), Dim.dp(28)));

        return row;
    }

    private void showOverflowMenu() {
        String[] options = {
                str("morphe_music_smart_downloads_v4_menu_sync"),
                str("morphe_music_smart_downloads_v4_menu_refresh_ai"),
                str("morphe_music_smart_downloads_v4_menu_cleanup"),
                str("morphe_music_smart_downloads_v4_menu_reset_taste")
        };
        CustomDialogListPreference.createActionListDialog(
                activity,
                str("morphe_music_smart_downloads_dashboard_title"),
                options,
                which -> {
                    switch (which) {
                        case 0 -> controller.syncNow(() -> refreshDashboard(false));
                        case 1 -> refreshRecommendations(true);
                        case 2 -> controller.showCleanupPreview(activity, () -> refreshDashboard(true));
                        case 3 -> controller.resetTasteProfile(() -> refreshRecommendations(true));
                    }
                }).show();
    }

    private void showAllTracksDialog() {
        DashboardState state = latestState;
        if (state == null) return;

        LinearLayout content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);

        ScrollView scroll = new ScrollView(activity);
        scroll.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Dim.dp(360)));
        LinearLayout list = new LinearLayout(activity);
        list.setOrientation(LinearLayout.VERTICAL);

        if (state.allTracks.isEmpty()) {
            TextView empty = new TextView(activity);
            empty.setText(str("morphe_music_smart_downloads_no_tracks"));
            empty.setTextColor(TEXT_SECONDARY);
            list.addView(empty);
        } else {
            for (SmartDownloadTrack t : state.allTracks) {
                list.addView(createActivityRow(t));
            }
        }

        if (!state.activityEvents.isEmpty()) {
            TextView actHeader = new TextView(activity);
            actHeader.setText(str("morphe_music_smart_downloads_tab_activity"));
            actHeader.setTextColor(LINK_BLUE);
            actHeader.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            actHeader.setTypeface(Typeface.DEFAULT_BOLD);
            actHeader.setPadding(0, Dim.dp(14), 0, Dim.dp(6));
            list.addView(actHeader);

            SimpleDateFormat fmt = new SimpleDateFormat("MM-dd HH:mm", Locale.getDefault());
            int max = Math.min(20, state.activityEvents.size());
            for (int i = 0; i < max; i++) {
                SmartDownloadStore.ActivityEvent ev = state.activityEvents.get(i);
                TextView row = new TextView(activity);
                row.setText("[" + ev.type + "] " + fmt.format(new Date(ev.timestampMs))
                        + "\n" + ev.label + " — " + ev.detail);
                row.setTextColor(TEXT_SECONDARY);
                row.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
                row.setPadding(0, Dim.dp(4), 0, Dim.dp(4));
                list.addView(row);
            }
        }

        scroll.addView(list);
        content.addView(scroll);

        new CustomDialog.Builder(activity)
                .setTitle(str("morphe_music_smart_downloads_tab_tracks"))
                .addContent(content)
                .setOkButton(str("morphe_music_smart_downloads_btn_close"))
                .show();
    }

    private void showQuickSettingsDialog() {
        LinearLayout panel = new LinearLayout(activity);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(Dim.dp(4), Dim.dp(4), Dim.dp(4), Dim.dp(4));

        panel.addView(createSettingToggle(
                str("morphe_music_smart_downloads_title"),
                Settings.SMART_DOWNLOADS));
        panel.addView(createSettingToggle(
                str("morphe_music_smart_downloads_toolbar_launcher_title"),
                Settings.SMART_DOWNLOADS_TOOLBAR_LAUNCHER));
        panel.addView(createSettingToggle(
                str("morphe_music_smart_downloads_taste_ai_title"),
                Settings.SMART_DOWNLOADS_TASTE_AI));
        panel.addView(createSettingToggle(
                str("morphe_music_smart_downloads_wifi_only_title"),
                Settings.SMART_DOWNLOADS_WIFI_ONLY));
        panel.addView(createSettingToggle(
                str("morphe_music_smart_downloads_like_boost_title"),
                Settings.SMART_DOWNLOADS_LIKE_BOOST));
        panel.addView(createSettingToggle(
                str("morphe_music_smart_downloads_battery_guard_title"),
                Settings.SMART_DOWNLOADS_BATTERY_GUARD));

        new CustomDialog.Builder(activity)
                .setTitle(str("morphe_music_smart_downloads_v4_settings_title"))
                .addContent(panel)
                .setNeutralButton(str("morphe_music_smart_downloads_cleanup_title"),
                        () -> controller.showCleanupPreview(activity, () -> refreshDashboard(true)))
                .setOkButton(str("morphe_music_smart_downloads_done"), () -> {
                    refreshDashboard(false);
                    refreshRecommendations(false);
                })
                .show();
    }

    private View createSettingToggle(String label, BooleanSetting setting) {
        CheckBox cb = new CheckBox(activity);
        cb.setText(label);
        cb.setTextColor(TEXT_PRIMARY);
        cb.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        cb.setChecked(setting.get());
        cb.setPadding(Dim.dp(4), Dim.dp(8), Dim.dp(4), Dim.dp(8));
        cb.setOnCheckedChangeListener((buttonView, isChecked) -> setting.save(isChecked));
        return cb;
    }

    private ImageView createIconButton(Drawable icon, View.OnClickListener onClick) {
        ImageView btn = new ImageView(activity);
        btn.setImageDrawable(icon);
        int pad = Dim.dp(10);
        btn.setPadding(pad, pad, pad, pad);
        int size = Dim.dp(42);
        btn.setLayoutParams(new LinearLayout.LayoutParams(size, size));
        btn.setOnClickListener(onClick);
        return btn;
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

    private static void clipRounded(View view, int radiusPx) {
        view.setClipToOutline(true);
        view.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View v, Outline outline) {
                outline.setRoundRect(0, 0, v.getWidth(), v.getHeight(), radiusPx);
            }
        });
    }

    private static GradientDrawable createGlassDrawable(int radiusDp, int fillColor, int borderColor) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fillColor);
        d.setCornerRadius(Dim.dp(radiusDp));
        d.setStroke(Dim.dp(1), borderColor);
        return d;
    }

    private static GradientDrawable createStatGlassDrawable(int glowTint) {
        GradientDrawable d = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{blendWithDarkGlass(glowTint), 0x10FFFFFF});
        d.setCornerRadius(Dim.dp(16));
        d.setStroke(Dim.dp(1), 0x2CFFFFFF);
        return d;
    }

    private static int blendWithDarkGlass(int tint) {
        int r = Math.min(255, Color.red(tint) / 2 + 24);
        int g = Math.min(255, Color.green(tint) / 2 + 24);
        int b = Math.min(255, Color.blue(tint) / 2 + 34);
        return Color.argb(0x42, r, g, b);
    }

    private static GradientDrawable createPurpleCircleButtonDrawable() {
        GradientDrawable d = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{0xFF6D28D9, 0xFF3B1D6E});
        d.setShape(GradientDrawable.OVAL);
        d.setStroke(Dim.dp(1), 0x77C084FC);
        return d;
    }

    private static GradientDrawable createSolidPillDrawable(int color, int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(Dim.dp(radiusDp));
        return d;
    }

    private static GradientDrawable createCircleDrawable(int color) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(color);
        return d;
    }

    /**
     * Dark liquid-glass aura backdrop behind the hero header.
     */
    private static final class AuraBackdropDrawable extends Drawable {

        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path wavePath = new Path();

        @Override
        public void draw(@NonNull Canvas canvas) {
            float w = getBounds().width();
            float h = getBounds().height();
            if (w <= 0 || h <= 0) return;

            paint.setShader(null);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(BG_BASE);
            canvas.drawRect(0, 0, w, h, paint);

            paint.setShader(new RadialGradient(
                    w * 0.25f, h * 0.14f, w * 0.65f,
                    new int[]{0x442563EB, 0x1A4F46E5, 0x0007070D},
                    new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
            canvas.drawRect(0, 0, w, h * 0.45f, paint);

            paint.setShader(new RadialGradient(
                    w * 0.78f, h * 0.22f, w * 0.65f,
                    new int[]{0x40A855F7, 0x26DB2777, 0x0007070D},
                    new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP));
            canvas.drawRect(0, 0, w, h * 0.50f, paint);

            wavePath.reset();
            wavePath.moveTo(0, h * 0.21f);
            wavePath.cubicTo(w * 0.30f, h * 0.14f, w * 0.60f, h * 0.29f, w, h * 0.18f);
            wavePath.lineTo(w, h * 0.26f);
            wavePath.cubicTo(w * 0.58f, h * 0.34f, w * 0.28f, h * 0.20f, 0, h * 0.26f);
            wavePath.close();

            paint.setShader(new LinearGradient(
                    0, h * 0.14f, w, h * 0.28f,
                    new int[]{0x2038BDF8, 0x28A855F7, 0x28EC4899},
                    null, Shader.TileMode.CLAMP));
            canvas.drawPath(wavePath, paint);
            paint.setShader(null);
        }

        @Override public void setAlpha(int alpha) {}
        @Override public void setColorFilter(@Nullable ColorFilter colorFilter) {}
        @Override public int getOpacity() { return PixelFormat.OPAQUE; }
    }

    /**
     * Glowing circular liquid-glass orb with crisp download-tray icon.
     */
    private static final class HeroOrbDrawable extends Drawable {

        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path iconPath = new Path();

        @Override
        public void draw(@NonNull Canvas canvas) {
            float w = getBounds().width();
            float h = getBounds().height();
            float cx = w / 2f;
            float cy = h / 2f;
            float r = Math.min(w, h) / 2f;

            paint.setStyle(Paint.Style.FILL);
            paint.setShader(new RadialGradient(
                    cx * 0.85f, cy * 0.75f, r,
                    new int[]{0x6638BDF8, 0x446366F1, 0x22A855F7},
                    new float[]{0f, 0.62f, 1f}, Shader.TileMode.CLAMP));
            canvas.drawCircle(cx, cy, r - Dim.dp(2), paint);

            paint.setShader(null);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Dim.dp(2));
            paint.setColor(0x7093C5FD);
            canvas.drawCircle(cx, cy, r - Dim.dp(2), paint);

            paint.setColor(TEXT_PRIMARY);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            paint.setStrokeWidth(r * 0.085f);

            float s = r * 0.42f;
            iconPath.reset();
            iconPath.moveTo(cx, cy - s * 0.75f);
            iconPath.lineTo(cx, cy + s * 0.35f);
            iconPath.moveTo(cx - s * 0.42f, cy - s * 0.05f);
            iconPath.lineTo(cx, cy + s * 0.38f);
            iconPath.lineTo(cx + s * 0.42f, cy - s * 0.05f);
            iconPath.moveTo(cx - s * 0.65f, cy + s * 0.45f);
            iconPath.lineTo(cx - s * 0.65f, cy + s * 0.70f);
            iconPath.lineTo(cx + s * 0.65f, cy + s * 0.70f);
            iconPath.lineTo(cx + s * 0.65f, cy + s * 0.45f);
            canvas.drawPath(iconPath, paint);
        }

        @Override public void setAlpha(int alpha) {}
        @Override public void setColorFilter(@Nullable ColorFilter colorFilter) {}
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    /**
     * Self-contained crisp vector icons drawn cleanly without external APK drawable dependencies.
     */
    private static final class VectorIconDrawable extends Drawable {

        static final int TYPE_BACK = 0;
        static final int TYPE_SEARCH = 1;
        static final int TYPE_OVERFLOW = 2;
        static final int TYPE_MUSIC = 3;
        static final int TYPE_DATABASE = 4;
        static final int TYPE_PIN = 5;
        static final int TYPE_QUEUE = 6;
        static final int TYPE_SPARKLE = 7;
        static final int TYPE_CHEVRON_RIGHT = 8;
        static final int TYPE_DOWNLOAD = 9;
        static final int TYPE_CHECK_CIRCLE = 10;
        static final int TYPE_DOWNLOAD_CIRCLE = 11;
        static final int TYPE_BACKUP = 12;
        static final int TYPE_RESTORE = 13;
        static final int TYPE_SETTINGS = 14;

        private final int type;
        private final int color;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final RectF rect = new RectF();

        VectorIconDrawable(int type, int color) {
            this.type = type;
            this.color = color;
        }

        @Override
        public void draw(@NonNull Canvas canvas) {
            float w = getBounds().width();
            float h = getBounds().height();
            if (w <= 0 || h <= 0) return;

            float sx = w / 24f;
            float sy = h / 24f;
            paint.setColor(color);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            paint.setStrokeWidth(2f * sx);
            path.reset();

            switch (type) {
                case TYPE_BACK -> {
                    paint.setStyle(Paint.Style.STROKE);
                    path.moveTo(19 * sx, 12 * sy);
                    path.lineTo(5 * sx, 12 * sy);
                    path.moveTo(11 * sx, 6 * sy);
                    path.lineTo(5 * sx, 12 * sy);
                    path.lineTo(11 * sx, 18 * sy);
                    canvas.drawPath(path, paint);
                }
                case TYPE_SEARCH -> {
                    paint.setStyle(Paint.Style.STROKE);
                    canvas.drawCircle(10.5f * sx, 10.5f * sy, 6f * sx, paint);
                    canvas.drawLine(15 * sx, 15 * sy, 20 * sx, 20 * sy, paint);
                }
                case TYPE_OVERFLOW -> {
                    paint.setStyle(Paint.Style.FILL);
                    canvas.drawCircle(12 * sx, 6 * sy, 1.7f * sx, paint);
                    canvas.drawCircle(12 * sx, 12 * sy, 1.7f * sx, paint);
                    canvas.drawCircle(12 * sx, 18 * sy, 1.7f * sx, paint);
                }
                case TYPE_MUSIC -> {
                    paint.setStyle(Paint.Style.FILL);
                    canvas.drawCircle(9 * sx, 17 * sy, 3.2f * sx, paint);
                    paint.setStyle(Paint.Style.STROKE);
                    path.moveTo(12 * sx, 17 * sy);
                    path.lineTo(12 * sx, 5 * sy);
                    path.lineTo(18 * sx, 7 * sy);
                    canvas.drawPath(path, paint);
                }
                case TYPE_DATABASE -> {
                    paint.setStyle(Paint.Style.STROKE);
                    rect.set(5 * sx, 5 * sy, 19 * sx, 9 * sy);
                    canvas.drawOval(rect, paint);
                    path.moveTo(5 * sx, 7 * sy);
                    path.lineTo(5 * sx, 17 * sy);
                    path.arcTo(5 * sx, 15 * sy, 19 * sx, 19 * sy, 180, -180, false);
                    path.lineTo(19 * sx, 7 * sy);
                    canvas.drawPath(path, paint);
                    canvas.drawArc(5 * sx, 10 * sy, 19 * sx, 14 * sy, 0, 180, false, paint);
                }
                case TYPE_PIN -> {
                    paint.setStyle(Paint.Style.STROKE);
                    path.moveTo(15 * sx, 4 * sy);
                    path.lineTo(20 * sx, 9 * sy);
                    path.moveTo(16 * sx, 6 * sy);
                    path.lineTo(10 * sx, 12 * sy);
                    path.lineTo(7 * sx, 12 * sy);
                    path.lineTo(12 * sx, 17 * sy);
                    path.lineTo(12 * sx, 14 * sy);
                    path.lineTo(18 * sx, 8 * sy);
                    path.moveTo(9.5f * sx, 14.5f * sy);
                    path.lineTo(5 * sx, 19 * sy);
                    canvas.drawPath(path, paint);
                }
                case TYPE_QUEUE -> {
                    paint.setStyle(Paint.Style.STROKE);
                    canvas.drawLine(9 * sx, 7 * sy, 19 * sx, 7 * sy, paint);
                    canvas.drawLine(9 * sx, 12 * sy, 19 * sx, 12 * sy, paint);
                    canvas.drawLine(9 * sx, 17 * sy, 19 * sx, 17 * sy, paint);
                    paint.setStyle(Paint.Style.FILL);
                    canvas.drawCircle(5.5f * sx, 7 * sy, 1.3f * sx, paint);
                    canvas.drawCircle(5.5f * sx, 12 * sy, 1.3f * sx, paint);
                    canvas.drawCircle(5.5f * sx, 17 * sy, 1.3f * sx, paint);
                }
                case TYPE_SPARKLE -> {
                    paint.setStyle(Paint.Style.FILL);
                    path.moveTo(12 * sx, 3 * sy);
                    path.quadTo(12.5f * sx, 11.5f * sy, 21 * sx, 12 * sy);
                    path.quadTo(12.5f * sx, 12.5f * sy, 12 * sx, 21 * sy);
                    path.quadTo(11.5f * sx, 12.5f * sy, 3 * sx, 12 * sy);
                    path.quadTo(11.5f * sx, 11.5f * sy, 12 * sx, 3 * sy);
                    path.close();
                    canvas.drawPath(path, paint);
                }
                case TYPE_CHEVRON_RIGHT -> {
                    paint.setStyle(Paint.Style.STROKE);
                    path.moveTo(9 * sx, 6 * sy);
                    path.lineTo(15 * sx, 12 * sy);
                    path.lineTo(9 * sx, 18 * sy);
                    canvas.drawPath(path, paint);
                }
                case TYPE_DOWNLOAD -> {
                    paint.setStyle(Paint.Style.STROKE);
                    path.moveTo(12 * sx, 4 * sy);
                    path.lineTo(12 * sx, 15 * sy);
                    path.moveTo(8 * sx, 11 * sy);
                    path.lineTo(12 * sx, 15 * sy);
                    path.lineTo(16 * sx, 11 * sy);
                    path.moveTo(5 * sx, 18 * sy);
                    path.lineTo(19 * sx, 18 * sy);
                    canvas.drawPath(path, paint);
                }
                case TYPE_CHECK_CIRCLE -> {
                    paint.setStyle(Paint.Style.FILL);
                    canvas.drawCircle(12 * sx, 12 * sy, 10 * sx, paint);
                    paint.setStyle(Paint.Style.STROKE);
                    paint.setColor(0xFF07070D);
                    path.moveTo(7.5f * sx, 12.3f * sy);
                    path.lineTo(10.5f * sx, 15.2f * sy);
                    path.lineTo(16.5f * sx, 9 * sy);
                    canvas.drawPath(path, paint);
                }
                case TYPE_DOWNLOAD_CIRCLE -> {
                    paint.setStyle(Paint.Style.STROKE);
                    canvas.drawCircle(12 * sx, 12 * sy, 9.5f * sx, paint);
                    path.moveTo(12 * sx, 7.5f * sy);
                    path.lineTo(12 * sx, 15 * sy);
                    path.moveTo(9 * sx, 12.5f * sy);
                    path.lineTo(12 * sx, 15.5f * sy);
                    path.lineTo(15 * sx, 12.5f * sy);
                    canvas.drawPath(path, paint);
                }
                case TYPE_BACKUP -> {
                    paint.setStyle(Paint.Style.STROKE);
                    rect.set(5 * sx, 5 * sy, 19 * sx, 19 * sy);
                    canvas.drawArc(rect, -30, 290, false, paint);
                    path.moveTo(16 * sx, 5 * sy);
                    path.lineTo(19 * sx, 8 * sy);
                    path.lineTo(15 * sx, 9 * sy);
                    canvas.drawPath(path, paint);
                }
                case TYPE_RESTORE -> {
                    paint.setStyle(Paint.Style.STROKE);
                    rect.set(5 * sx, 5 * sy, 19 * sx, 19 * sy);
                    canvas.drawArc(rect, -150, 290, false, paint);
                    path.moveTo(12 * sx, 8.5f * sy);
                    path.lineTo(12 * sx, 12.5f * sy);
                    path.lineTo(15 * sx, 14 * sy);
                    canvas.drawPath(path, paint);
                }
                case TYPE_SETTINGS -> {
                    paint.setStyle(Paint.Style.STROKE);
                    paint.setStrokeWidth(1.9f * sx);
                    canvas.drawCircle(12 * sx, 12 * sy, 3.2f * sx, paint);
                    canvas.drawCircle(12 * sx, 12 * sy, 6.4f * sx, paint);
                    paint.setStrokeWidth(2.6f * sx);
                    for (int a = 0; a < 360; a += 60) {
                        double rad = Math.toRadians(a);
                        float x1 = (float) (12 + Math.cos(rad) * 6.8) * sx;
                        float y1 = (float) (12 + Math.sin(rad) * 6.8) * sy;
                        float x2 = (float) (12 + Math.cos(rad) * 9.0) * sx;
                        float y2 = (float) (12 + Math.sin(rad) * 9.0) * sy;
                        canvas.drawLine(x1, y1, x2, y2, paint);
                    }
                }
            }
        }

        @Override public void setAlpha(int alpha) {}
        @Override public void setColorFilter(@Nullable ColorFilter colorFilter) {}
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
