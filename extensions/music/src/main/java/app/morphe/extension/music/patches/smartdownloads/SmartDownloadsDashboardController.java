/*
 * Copyright 2026 Morphe.
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.music.patches.smartdownloads;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.LruCache;

import androidx.annotation.Nullable;

import java.io.File;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.preference.CustomDialogListPreference;
import app.morphe.extension.shared.ui.CustomDialog;

/**
 * Coordinates {@link SmartDownloadsManager} and {@link SmartRecommendationEngine} for the V4 Dashboard.
 * Keeps business logic separate from UI rendering.
 */
public final class SmartDownloadsDashboardController {

    private static final long BYTES_PER_MB = 1024L * 1024L;
    private static final int IMAGE_CONNECT_TIMEOUT_MS = 5000;
    private static final int IMAGE_READ_TIMEOUT_MS = 6000;

    public static final class DashboardState {
        public final boolean smartDownloadsEnabled;
        public final boolean tasteAiEnabled;
        public final int totalSongs;
        public final long cacheUsedMb;
        public final int pinnedCount;
        public final int queuedCount;
        public final List<SmartDownloadTrack> recentTracks;
        public final List<SmartDownloadTrack> allTracks;
        public final List<SmartDownloadStore.ActivityEvent> activityEvents;
        public final List<SmartRecommendation> recommendations;

        DashboardState(boolean smartDownloadsEnabled,
                       boolean tasteAiEnabled,
                       int totalSongs,
                       long cacheUsedMb,
                       int pinnedCount,
                       int queuedCount,
                       List<SmartDownloadTrack> recentTracks,
                       List<SmartDownloadTrack> allTracks,
                       List<SmartDownloadStore.ActivityEvent> activityEvents,
                       List<SmartRecommendation> recommendations) {
            this.smartDownloadsEnabled = smartDownloadsEnabled;
            this.tasteAiEnabled = tasteAiEnabled;
            this.totalSongs = totalSongs;
            this.cacheUsedMb = cacheUsedMb;
            this.pinnedCount = pinnedCount;
            this.queuedCount = queuedCount;
            this.recentTracks = recentTracks;
            this.allTracks = allTracks;
            this.activityEvents = activityEvents;
            this.recommendations = recommendations;
        }
    }

    private final SmartDownloadsManager manager = SmartDownloadsManager.getInstance();
    private final SmartRecommendationEngine recEngine = SmartRecommendationEngine.getInstance();
    private final ExecutorService ioExecutor = Executors.newFixedThreadPool(3);
    private final LruCache<String, Bitmap> bitmapCache = new LruCache<>(48);

    public void loadState(String query, boolean syncStorage, Consumer<DashboardState> callback) {
        ioExecutor.execute(() -> {
            try {
                if (syncStorage) {
                    manager.syncWithOfflineStorage();
                }

                final String q = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
                List<SmartDownloadTrack> all = manager.getAllTracksSorted();
                List<SmartDownloadTrack> filteredAll = filterTracks(all, q);

                List<SmartDownloadTrack> recent = new ArrayList<>(filteredAll);
                recent.sort((a, b) -> {
                    if (a.isDownloading != b.isDownloading) return a.isDownloading ? -1 : 1;
                    long aTime = Math.max(a.cachedAtMs, a.lastPlayedMs);
                    long bTime = Math.max(b.cachedAtMs, b.lastPlayedMs);
                    return Long.compare(bTime, aTime);
                });

                List<SmartRecommendation> recs = filterRecommendations(
                        recEngine.getCachedRecommendations(), q);

                DashboardState state = new DashboardState(
                        Settings.SMART_DOWNLOADS.get(),
                        Settings.SMART_DOWNLOADS_TASTE_AI.get(),
                        manager.getCachedCount(),
                        manager.getUsedStorageBytes() / BYTES_PER_MB,
                        manager.getPinnedCount(),
                        manager.getPendingCount(),
                        recent,
                        filteredAll,
                        manager.getActivityLog(),
                        recs
                );
                Utils.runOnMainThreadNowOrLater(() -> callback.accept(state));
            } catch (Exception ex) {
                Logger.printException(() -> "SmartDownloadsDashboardController: loadState failed", ex);
            }
        });
    }

    public void loadRecommendations(String query, boolean forceRefresh,
                                    Consumer<List<SmartRecommendation>> callback) {
        ioExecutor.execute(() -> {
            try {
                List<SmartRecommendation> recs = recEngine.loadRecommendations(manager, forceRefresh);
                String q = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
                List<SmartRecommendation> filtered = filterRecommendations(recs, q);
                Utils.runOnMainThreadNowOrLater(() -> callback.accept(filtered));
            } catch (Exception ex) {
                Logger.printException(() -> "SmartDownloadsDashboardController: loadRecommendations failed", ex);
                Utils.runOnMainThreadNowOrLater(() -> callback.accept(Collections.emptyList()));
            }
        });
    }

    public void loadTrackThumbnail(String videoId, Consumer<Bitmap> callback) {
        String key = "track_" + videoId;
        Bitmap cached = bitmapCache.get(key);
        if (cached != null && !cached.isRecycled()) {
            callback.accept(cached);
            return;
        }
        ioExecutor.execute(() -> {
            File file = manager.getThumbnailFile(videoId);
            if (file != null && file.exists()) {
                Bitmap bmp = BitmapFactory.decodeFile(file.getAbsolutePath());
                if (bmp != null) {
                    bitmapCache.put(key, bmp);
                    Utils.runOnMainThreadNowOrLater(() -> callback.accept(bmp));
                }
            }
        });
    }

    public void loadRecommendationThumbnail(SmartRecommendation rec, Consumer<Bitmap> callback) {
        String cacheKey = "rec_" + rec.videoId;
        Bitmap cached = bitmapCache.get(cacheKey);
        if (cached != null && !cached.isRecycled()) {
            callback.accept(cached);
            return;
        }
        ioExecutor.execute(() -> {
            // Check local file first
            File local = manager.getThumbnailFile(rec.videoId);
            if (local != null && local.exists()) {
                Bitmap bmp = BitmapFactory.decodeFile(local.getAbsolutePath());
                if (bmp != null) {
                    bitmapCache.put(cacheKey, bmp);
                    Utils.runOnMainThreadNowOrLater(() -> callback.accept(bmp));
                    return;
                }
            }
            if (rec.thumbnailUrl == null || rec.thumbnailUrl.isEmpty()) return;

            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection) new URL(rec.thumbnailUrl).openConnection();
                conn.setConnectTimeout(IMAGE_CONNECT_TIMEOUT_MS);
                conn.setReadTimeout(IMAGE_READ_TIMEOUT_MS);
                if (conn.getResponseCode() == HttpURLConnection.HTTP_OK) {
                    try (InputStream in = conn.getInputStream()) {
                        Bitmap bmp = BitmapFactory.decodeStream(in);
                        if (bmp != null) {
                            bitmapCache.put(cacheKey, bmp);
                            Utils.runOnMainThreadNowOrLater(() -> callback.accept(bmp));
                        }
                    }
                }
            } catch (Exception ignored) {
            } finally {
                if (conn != null) conn.disconnect();
            }
        });
    }

    public void acceptRecommendation(Context context, SmartRecommendation rec, Runnable onDone) {
        if (!Settings.SMART_DOWNLOADS.get()) {
            new CustomDialog.Builder(context)
                    .setTitle(str("morphe_music_smart_downloads_v4_enable_prompt_title"))
                    .setMessage(str("morphe_music_smart_downloads_v4_enable_prompt_msg"))
                    .setOkButton(str("morphe_music_smart_downloads_v4_enable_prompt_yes"), () -> {
                        Settings.SMART_DOWNLOADS.save(true);
                        performAcceptRecommendation(rec, onDone);
                    })
                    .setCancelButton()
                    .show();
            return;
        }
        performAcceptRecommendation(rec, onDone);
    }

    private void performAcceptRecommendation(SmartRecommendation rec, Runnable onDone) {
        Bitmap cachedThumb = bitmapCache.get("rec_" + rec.videoId);
        ioExecutor.execute(() -> {
            recEngine.acceptRecommendation(manager, rec, cachedThumb);
            Utils.runOnMainThreadNowOrLater(() -> {
                Utils.showToastShort(str("morphe_music_smart_downloads_v4_rec_toast_queued"));
                onDone.run();
            });
        });
    }

    public void rejectRecommendation(SmartRecommendation rec, boolean notThisType, Runnable onDone) {
        ioExecutor.execute(() -> {
            recEngine.rejectRecommendation(rec, notThisType);
            Utils.runOnMainThreadNowOrLater(() -> {
                Utils.showToastShort(str(notThisType
                        ? "morphe_music_smart_downloads_v4_rec_toast_not_this_type"
                        : "morphe_music_smart_downloads_v4_rec_toast_rejected"));
                onDone.run();
            });
        });
    }

    public void showRecommendationMenu(Context context, SmartRecommendation rec, Runnable onDone) {
        String[] actions = {
                str("morphe_music_smart_downloads_v4_rec_download"),
                str("morphe_music_smart_downloads_v4_rec_action_reject"),
                str("morphe_music_smart_downloads_v4_rec_action_not_this_type")
        };
        CustomDialogListPreference.createActionListDialog(context, rec.title, actions, which -> {
            switch (which) {
                case 0 -> acceptRecommendation(context, rec, onDone);
                case 1 -> rejectRecommendation(rec, false, onDone);
                case 2 -> rejectRecommendation(rec, true, onDone);
            }
        }).show();
    }

    public void showTrackActions(Context context, SmartDownloadTrack track, Runnable onChanged) {
        String pinLabel = str(track.isPinned
                ? "morphe_music_smart_downloads_action_unpin"
                : "morphe_music_smart_downloads_action_pin");
        String protectLabel = str(track.isProtected
                ? "morphe_music_smart_downloads_action_unprotect"
                : "morphe_music_smart_downloads_action_protect");
        String[] actions = {
                pinLabel,
                protectLabel,
                str("morphe_music_smart_downloads_action_cache_now"),
                str("morphe_music_smart_downloads_action_exclude"),
                str("morphe_music_smart_downloads_action_delete")
        };

        CustomDialogListPreference.createActionListDialog(context, track.displayName(), actions, which -> {
            switch (which) {
                case 0 -> Utils.showToastShort(str(manager.togglePin(track.videoId, track.title, track.artist)
                        ? "morphe_music_smart_downloads_toast_pinned"
                        : "morphe_music_smart_downloads_toast_unpinned"));
                case 1 -> Utils.showToastShort(str(manager.toggleProtected(track.videoId)
                        ? "morphe_music_smart_downloads_toast_protected"
                        : "morphe_music_smart_downloads_toast_unprotected"));
                case 2 -> {
                    manager.requestDownload(track.videoId);
                    Utils.showToastShort(str("morphe_music_smart_downloads_toast_queued_critical"));
                }
                case 3 -> Utils.showToastShort(str(manager.excludeTrack(track.videoId)
                        ? "morphe_music_smart_downloads_toast_excluded"
                        : "morphe_music_smart_downloads_remove_unavailable"));
                case 4 -> Utils.showToastShort(str(manager.deleteTrack(track.videoId)
                        ? "morphe_music_smart_downloads_toast_deleted"
                        : "morphe_music_smart_downloads_remove_unavailable"));
            }
            onChanged.run();
        }).show();
    }

    public void exportBackup() {
        ioExecutor.execute(() -> {
            String path = manager.exportBackup();
            Utils.runOnMainThreadNowOrLater(() -> Utils.showToastLong(path != null
                    ? str("morphe_music_smart_downloads_backup_saved", path)
                    : str("morphe_music_smart_downloads_backup_failed")));
        });
    }

    public void importBackup(Runnable onDone) {
        ioExecutor.execute(() -> {
            SmartDownloadStore.RestoreResult res = manager.importBackup();
            Utils.runOnMainThreadNowOrLater(() -> {
                Utils.showToastLong(res != null
                        ? str("morphe_music_smart_downloads_restore_ok", res.restoredCount, res.requeueVideoIds.size())
                        : str("morphe_music_smart_downloads_restore_none"));
                onDone.run();
            });
        });
    }

    public void syncNow(Runnable onDone) {
        ioExecutor.execute(() -> {
            manager.syncWithOfflineStorage();
            Utils.runOnMainThreadNowOrLater(() -> {
                Utils.showToastShort(str("morphe_music_smart_downloads_v4_toast_synced"));
                onDone.run();
            });
        });
    }

    public void resetTasteProfile(Runnable onDone) {
        ioExecutor.execute(() -> {
            recEngine.resetTasteProfile();
            Utils.runOnMainThreadNowOrLater(() -> {
                Utils.showToastShort(str("morphe_music_smart_downloads_v4_toast_taste_reset"));
                onDone.run();
            });
        });
    }

    public void showCleanupPreview(Context context, Runnable onDone) {
        List<SmartDownloadTrack> candidates = manager.getCleanupCandidates();
        if (candidates.isEmpty()) {
            new CustomDialog.Builder(context)
                    .setTitle(str("morphe_music_smart_downloads_preview_title"))
                    .setMessage(str("morphe_music_smart_downloads_preview_empty"))
                    .setOkButton()
                    .show();
            return;
        }
        StringBuilder sb = new StringBuilder();
        for (SmartDownloadTrack t : candidates) {
            sb.append("- ").append(t.displayName())
                    .append(" (").append(t.recommendationScore).append(")\n");
        }
        new CustomDialog.Builder(context)
                .setTitle(str("morphe_music_smart_downloads_preview_candidates_title", candidates.size()))
                .setMessage(sb.toString())
                .setOkButton(str("morphe_music_smart_downloads_preview_run"), () -> {
                    int removed = manager.runManualCleanup();
                    Utils.showToastShort(removed < 0
                            ? str("morphe_music_smart_downloads_remove_unavailable")
                            : str("morphe_music_smart_downloads_preview_cleaned", removed));
                    onDone.run();
                })
                .setCancelButton()
                .show();
    }

    public SmartDownloadsManager getManager() {
        return manager;
    }

    private static List<SmartDownloadTrack> filterTracks(List<SmartDownloadTrack> tracks, String q) {
        if (q.isEmpty()) return tracks;
        List<SmartDownloadTrack> out = new ArrayList<>();
        for (SmartDownloadTrack t : tracks) {
            if (t.displayName().toLowerCase(Locale.ROOT).contains(q)) {
                out.add(t);
            }
        }
        return out;
    }

    private static List<SmartRecommendation> filterRecommendations(List<SmartRecommendation> recs, String q) {
        if (q.isEmpty()) return recs;
        List<SmartRecommendation> out = new ArrayList<>();
        for (SmartRecommendation r : recs) {
            if (r.title.toLowerCase(Locale.ROOT).contains(q)
                    || r.artist.toLowerCase(Locale.ROOT).contains(q)) {
                out.add(r);
            }
        }
        return out;
    }
}
