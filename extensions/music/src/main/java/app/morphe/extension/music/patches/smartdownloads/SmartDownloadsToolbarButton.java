/*
 * Copyright 2026 Morphe.
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.music.patches.smartdownloads;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.content.Context;
import android.content.res.Resources;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.drawable.Drawable;
import android.util.TypedValue;
import android.view.Menu;
import android.view.MenuItem;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Locale;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.ui.Dim;

/**
 * Top app bar launcher button for Smart Downloads V4.
 * Positioned to the left of the notification/activity button when present.
 */
@SuppressWarnings("unused")
public final class SmartDownloadsToolbarButton {

    private static final String MENU_ITEM_NAME = "morphe_music_smart_downloads_toolbar_button";
    private static final int DEFAULT_ICON_COLOR = 0xFFFFFFFF;
    private static final int BADGE_ACTIVE_COLOR = 0xFF38BDF8;
    private static final int BADGE_RECOMMEND_COLOR = 0xFFA855F7;

    private SmartDownloadsToolbarButton() {
    }

    /**
     * Injection point called from {@code ToolbarButtonPatch}.
     */
    public static void onMenuCreated(@Nullable Menu menu) {
        if (menu == null) return;
        try {
            final int itemId = ResourceUtils.getIdIdentifier(MENU_ITEM_NAME);
            if (itemId == 0) return;

            if (!Settings.SMART_DOWNLOADS_TOOLBAR_LAUNCHER.get()) {
                MenuItem existing = menu.findItem(itemId);
                if (existing != null) {
                    existing.setVisible(false);
                }
                return;
            }

            Context context = Utils.getActivity();
            if (context == null) context = Utils.getContext();
            if (context == null) return;

            final int targetOrder = resolveOrderLeftOfNotifications(context, menu, itemId);

            // Re-insert with targetOrder so it renders to the left of the notifications icon
            // both on initial inflation and after server-driven toolbar refreshes.
            if (menu.findItem(itemId) != null) {
                menu.removeItem(itemId);
            }

            String title = str("morphe_music_smart_downloads_toolbar_title");
            MenuItem button = menu.add(Menu.NONE, itemId, targetOrder, title);
            button.setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);
            button.setVisible(true);
            button.setContentDescription(title);
            button.setIcon(new ToolbarSmartDownloadDrawable(resolveToolbarIconColor(context)));
            button.setOnMenuItemClickListener(item -> {
                openDashboard();
                return true;
            });
        } catch (Exception ex) {
            Logger.printException(() -> "SmartDownloadsToolbarButton: onMenuCreated failure", ex);
        }
    }

    private static int resolveOrderLeftOfNotifications(Context context, Menu menu, int selfId) {
        Resources res = context.getResources();
        int notificationOrder = -1;
        int minOrder = Integer.MAX_VALUE;

        for (int i = 0; i < menu.size(); i++) {
            MenuItem item = menu.getItem(i);
            if (item.getItemId() == selfId || !item.isVisible()) continue;

            final int order = item.getOrder();
            if (order < minOrder) {
                minOrder = order;
            }

            String entryName = "";
            try {
                entryName = res.getResourceEntryName(item.getItemId()).toLowerCase(Locale.ROOT);
            } catch (Resources.NotFoundException ignored) {
            }

            CharSequence titleCs = item.getTitle();
            String itemTitle = titleCs != null ? titleCs.toString().toLowerCase(Locale.ROOT) : "";

            if (entryName.contains("notification")
                    || entryName.contains("activity")
                    || itemTitle.contains("notification")
                    || itemTitle.contains("activity")) {
                notificationOrder = order;
                break;
            }
        }

        if (notificationOrder > 0) {
            return notificationOrder - 1;
        }
        if (notificationOrder == 0) {
            return 0;
        }
        if (minOrder != Integer.MAX_VALUE && minOrder > 0) {
            return minOrder - 1;
        }
        return 0;
    }

    private static int resolveToolbarIconColor(Context context) {
        try {
            TypedValue out = new TypedValue();
            if (context.getTheme().resolveAttribute(android.R.attr.colorControlNormal, out, true)) {
                return out.data;
            }
        } catch (Exception ignored) {
        }
        return DEFAULT_ICON_COLOR;
    }

    public static void openDashboard() {
        Utils.runOnMainThreadNowOrLater(() -> {
            Activity activity = Utils.getActivity();
            if (activity == null || activity.isFinishing() || activity.isDestroyed()) {
                Logger.printDebug(() -> "SmartDownloadsToolbarButton: no active Activity");
                return;
            }
            SmartDownloadsDashboard.show(activity);
        });
    }

    /**
     * Crisp 24dp monochrome outline download icon matching YouTube Music toolbar style,
     * with a restrained status dot when downloads are active or AI recommendations are ready.
     */
    private static final class ToolbarSmartDownloadDrawable extends Drawable {

        private final int sizePx = Dim.dp(24);
        private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path iconPath = new Path();

        ToolbarSmartDownloadDrawable(int iconColor) {
            strokePaint.setColor(iconColor);
            strokePaint.setStyle(Paint.Style.STROKE);
            strokePaint.setStrokeCap(Paint.Cap.ROUND);
            strokePaint.setStrokeJoin(Paint.Join.ROUND);
            strokePaint.setStrokeWidth(sizePx * (1.85f / 24f));

            dotPaint.setStyle(Paint.Style.FILL);
        }

        @Override
        public void draw(@NonNull Canvas canvas) {
            final float w = getBounds().width() > 0 ? getBounds().width() : sizePx;
            final float h = getBounds().height() > 0 ? getBounds().height() : sizePx;
            final float sx = w / 24f;
            final float sy = h / 24f;

            canvas.save();
            canvas.translate(getBounds().left, getBounds().top);

            iconPath.reset();
            // Vertical arrow shaft
            iconPath.moveTo(12f * sx, 4.5f * sy);
            iconPath.lineTo(12f * sx, 14.5f * sy);
            // Arrow head
            iconPath.moveTo(7.8f * sx, 10.6f * sy);
            iconPath.lineTo(12f * sx, 14.8f * sy);
            iconPath.lineTo(16.2f * sx, 10.6f * sy);
            // Bottom tray
            iconPath.moveTo(5.0f * sx, 16.5f * sy);
            iconPath.lineTo(5.0f * sx, 18.2f * sy);
            iconPath.quadTo(5.0f * sx, 19.5f * sy, 6.3f * sx, 19.5f * sy);
            iconPath.lineTo(17.7f * sx, 19.5f * sy);
            iconPath.quadTo(19.0f * sx, 19.5f * sy, 19.0f * sx, 18.2f * sy);
            iconPath.lineTo(19.0f * sx, 16.5f * sy);
            canvas.drawPath(iconPath, strokePaint);

            // Subtle, static status indicator dot
            final boolean activeDownload = Settings.SMART_DOWNLOADS.get()
                    && (SmartDownloadsManager.getInstance().getDownloadingCount() > 0
                    || SmartDownloadsManager.getInstance().getPendingCount() > 0);
            final boolean hasRecs = !activeDownload
                    && Settings.SMART_DOWNLOADS_TASTE_AI.get()
                    && !SmartRecommendationEngine.getInstance().getCachedRecommendations().isEmpty();

            if (activeDownload || hasRecs) {
                dotPaint.setColor(activeDownload ? BADGE_ACTIVE_COLOR : BADGE_RECOMMEND_COLOR);
                canvas.drawCircle(19.2f * sx, 5.2f * sy, 2.3f * sx, dotPaint);
            }

            canvas.restore();
        }

        @Override
        public int getIntrinsicWidth() {
            return sizePx;
        }

        @Override
        public int getIntrinsicHeight() {
            return sizePx;
        }

        @Override
        public void setAlpha(int alpha) {
            strokePaint.setAlpha(alpha);
            dotPaint.setAlpha(alpha);
        }

        @Override
        public void setColorFilter(@Nullable ColorFilter colorFilter) {
            strokePaint.setColorFilter(colorFilter);
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }
}
