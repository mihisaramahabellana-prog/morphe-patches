/*
 * Copyright 2026 Morphe.
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.music.patches.smartdownloads;

import static app.morphe.extension.shared.StringRef.str;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.os.BatteryManager;
import android.util.LruCache;

import androidx.annotation.Nullable;

import java.io.File;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

import app.morphe.extension.music.patches.smartdownloads.SmartCleanupEngine.StorageMode;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.preference.CustomDialogListPreference;
import app.morphe.extension.shared.ui.CustomDialog;

/**
 * Coordinates {@link SmartDownloadsManager} and {@link SmartRecommendationEngine} for the V4 Dashboard
 * and its four card detail screens. Keeps business logic separate from UI rendering.
 */
public final class SmartDownloadsDashboardController {

    public static final int LIBRARY_SORT_TITLE = 0;
    public static final int LIBRARY_SORT_ARTIST = 1;
    public static final int LIBRARY_SORT_RECENT = 2;
    public static final int LIBRARY_SORT_SIZE = 3;

    private static final long BYTES_PER_MB = 1024L * 1024L;
    private static final long MIN_DEVICE_FREE_BYTES = 500L * 1024L * 1024L;
    private static final int MIN_BATTERY_PERCENT = 15;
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

    public static final class StorageOverviewData {
        public final long totalDeviceBytes;
        public final long usedDeviceBytes;
        public final long freeDeviceBytes;
        public final long smartCacheBytes;
        public final long maxBudgetBytes;
        public final List<SmartDownloadTrack> cachedBySizeDesc;

        StorageOverviewData(long totalDeviceBytes,
                            long usedDeviceBytes,
                            long freeDeviceBytes,
                            long smartCacheBytes,
                            long maxBudgetBytes,
                            List<SmartDownloadTrack> cachedBySizeDesc) {
            this.totalDeviceBytes = totalDeviceBytes;
            this.usedDeviceBytes = usedDeviceBytes;
            this.freeDeviceBytes = freeDeviceBytes;
            this.smartCacheBytes = smartCacheBytes;
            this.maxBudgetBytes = maxBudgetBytes;
            this.cachedBySizeDesc = cachedBySizeDesc;
        }
    }

    public static final class WaitingItem {
        public final int position;
        public final SmartDownloadWorker.QueueItem queueItem;
        @Nullable
        public final SmartDownloadTrack track;

        WaitingItem(int position,
                    SmartDownloadWorker.QueueItem queueItem,
                    @Nullable SmartDownloadTrack track) {
            this.position = position;
            this.queueItem = queueItem;
            this.track = track;
        }
    }

    public static final class QueueOverviewData {
        public final List<SmartDownloadTrack> downloading;
        public final List<WaitingItem> waiting;
        public final List<SmartDownloadTrack> listeningActivity;
        public final String waitingConditionLabel;

        QueueOverviewData(List<SmartDownloadTrack> downloading,
                          List<WaitingItem> waiting,
                          List<SmartDownloadTrack> listeningActivity,
                          String waitingConditionLabel) {
            this.downloading = downloading;
            this.waiting = waiting;
            this.listeningActivity = listeningActivity;
            this.waitingConditionLabel = waitingConditionLabel;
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
                        manager.getPendingCount() + manager.getDownloadingCount(),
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

    public void loadCachedLibrary(String query, int sortMode, Consumer<List<SmartDownloadTrack>> callback) {
        ioExecutor.execute(() -> {
            try {
                final String q = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
                List<SmartDownloadTrack> all = manager.getAllTracksSorted();
                List<SmartDownloadTrack> cached = new ArrayList<>();
                for (SmartDownloadTrack t : all) {
                    if (!t.isCached) continue;
                    if (q.isEmpty() || t.displayName().toLowerCase(Locale.ROOT).contains(q)) {
                        cached.add(t);
                    }
                }
                cached.sort((a, b) -> switch (sortMode) {
                    case LIBRARY_SORT_ARTIST -> {
                        String aa = a.artist.isEmpty() ? a.title : a.artist;
                        String ba = b.artist.isEmpty() ? b.title : b.artist;
                        int cmp = aa.compareToIgnoreCase(ba);
                        yield cmp != 0 ? cmp : a.title.compareToIgnoreCase(b.title);
                    }
                    case LIBRARY_SORT_RECENT -> Long.compare(
                            Math.max(b.cachedAtMs, b.lastPlayedMs),
                            Math.max(a.cachedAtMs, a.lastPlayedMs));
                    case LIBRARY_SORT_SIZE -> Long.compare(b.effectiveSizeBytes(), a.effectiveSizeBytes());
                    default -> {
                        String at = a.title.isEmpty() ? a.videoId : a.title;
                        String bt = b.title.isEmpty() ? b.videoId : b.title;
                        yield at.compareToIgnoreCase(bt);
                    }
                });
                Utils.runOnMainThreadNowOrLater(() -> callback.accept(cached));
            } catch (Exception ex) {
                Logger.printException(() -> "SmartDownloadsDashboardController: loadCachedLibrary failed", ex);
            }
        });
    }

    public void loadStorageOverview(Consumer<StorageOverviewData> callback) {
        ioExecutor.execute(() -> {
            try {
                long totalDevice = manager.getTotalDeviceBytes();
                long freeDevice = manager.getAvailableDeviceBytes();
                long usedDevice = Math.max(0L, totalDevice - freeDevice);
                long smartCache = manager.getUsedStorageBytes();
                StorageMode mode = Settings.SMART_DOWNLOADS_STORAGE_MODE.get();
                long maxBudget = SmartCleanupEngine.effectiveStorageBudgetBytes(
                        SmartDownloadsManager.getMaxStorageBytes(), mode);

                List<SmartDownloadTrack> cached = new ArrayList<>();
                for (SmartDownloadTrack t : manager.getAllTracksSorted()) {
                    if (t.isCached) cached.add(t);
                }
                cached.sort((a, b) -> {
                    int cmp = Long.compare(b.effectiveSizeBytes(), a.effectiveSizeBytes());
                    if (cmp != 0) return cmp;
                    return a.displayName().compareToIgnoreCase(b.displayName());
                });

                StorageOverviewData data = new StorageOverviewData(
                        totalDevice, usedDevice, freeDevice, smartCache, maxBudget, cached);
                Utils.runOnMainThreadNowOrLater(() -> callback.accept(data));
            } catch (Exception ex) {
                Logger.printException(() -> "SmartDownloadsDashboardController: loadStorageOverview failed", ex);
            }
        });
    }

    public void loadPinnedTracks(Consumer<List<SmartDownloadTrack>> callback) {
        ioExecutor.execute(() -> {
            try {
                List<SmartDownloadTrack> pinned = new ArrayList<>();
                for (SmartDownloadTrack t : manager.getAllTracksSorted()) {
                    if (t.isPinned) pinned.add(t);
                }
                Utils.runOnMainThreadNowOrLater(() -> callback.accept(pinned));
            } catch (Exception ex) {
                Logger.printException(() -> "SmartDownloadsDashboardController: loadPinnedTracks failed", ex);
            }
        });
    }

    public void loadUnpinnedTracks(Consumer<List<SmartDownloadTrack>> callback) {
        ioExecutor.execute(() -> {
            try {
                List<SmartDownloadTrack> unpinned = new ArrayList<>();
                for (SmartDownloadTrack t : manager.getAllTracksSorted()) {
                    if (!t.isPinned && !t.isExcluded) unpinned.add(t);
                }
                Utils.runOnMainThreadNowOrLater(() -> callback.accept(unpinned));
            } catch (Exception ex) {
                Logger.printException(() -> "SmartDownloadsDashboardController: loadUnpinnedTracks failed", ex);
            }
        });
    }

    public void loadQueueOverview(Consumer<QueueOverviewData> callback) {
        ioExecutor.execute(() -> {
            try {
                List<SmartDownloadTrack> all = manager.getAllTracksSorted();
                List<SmartDownloadWorker.QueueItem> pending = manager.getPendingQueue();

                Set<String> pendingIds = new HashSet<>();
                List<WaitingItem> waiting = new ArrayList<>(pending.size());
                for (int i = 0; i < pending.size(); i++) {
                    SmartDownloadWorker.QueueItem qItem = pending.get(i);
                    pendingIds.add(qItem.videoId);
                    waiting.add(new WaitingItem(i + 1, qItem, manager.getTrack(qItem.videoId)));
                }

                List<SmartDownloadTrack> downloading = new ArrayList<>();
                List<SmartDownloadTrack> listening = new ArrayList<>();
                for (SmartDownloadTrack t : all) {
                    if (t.isDownloading) {
                        downloading.add(t);
                    } else if (!t.isCached && !pendingIds.contains(t.videoId)
                            && (t.playCount > 0 || t.isLiked || t.isExcluded)) {
                        listening.add(t);
                    }
                }
                listening.sort((a, b) -> Long.compare(b.lastPlayedMs, a.lastPlayedMs));

                String condition = resolveWaitingCondition();
                QueueOverviewData data = new QueueOverviewData(downloading, waiting, listening, condition);
                Utils.runOnMainThreadNowOrLater(() -> callback.accept(data));
            } catch (Exception ex) {
                Logger.printException(() -> "SmartDownloadsDashboardController: loadQueueOverview failed", ex);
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

    public void playTrack(Activity activity, String videoId, @Nullable Runnable onAfterLaunch) {
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW,
                    Uri.parse("https://music.youtube.com/watch?v=" + videoId));
            intent.setPackage(activity.getPackageName());
            intent.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            activity.startActivity(intent);
            if (onAfterLaunch != null) {
                onAfterLaunch.run();
            }
        } catch (Exception ex) {
            Logger.printException(() -> "SmartDownloadsDashboardController: playTrack failed", ex);
            Utils.showToastShort(str("morphe_music_smart_downloads_v4_play_failed"));
        }
    }

    public void togglePin(SmartDownloadTrack track, Runnable onDone) {
        ioExecutor.execute(() -> {
            boolean pinned = manager.togglePin(track.videoId, track.title, track.artist);
            Utils.runOnMainThreadNowOrLater(() -> {
                Utils.showToastShort(str(pinned
                        ? "morphe_music_smart_downloads_toast_pinned"
                        : "morphe_music_smart_downloads_toast_unpinned"));
                onDone.run();
            });
        });
    }

    public void pinSelectedTracks(List<SmartDownloadTrack> tracks, Runnable onDone) {
        ioExecutor.execute(() -> {
            for (SmartDownloadTrack t : tracks) {
                if (!t.isPinned) {
                    manager.togglePin(t.videoId, t.title, t.artist);
                }
            }
            Utils.runOnMainThreadNowOrLater(() -> {
                Utils.showToastShort(str("morphe_music_smart_downloads_toast_pinned"));
                onDone.run();
            });
        });
    }

    public void removeTrack(String videoId, Runnable onDone) {
        ioExecutor.execute(() -> {
            boolean removed = manager.deleteTrack(videoId);
            Utils.runOnMainThreadNowOrLater(() -> {
                Utils.showToastShort(str(removed
                        ? "morphe_music_smart_downloads_toast_deleted"
                        : "morphe_music_smart_downloads_remove_unavailable"));
                onDone.run();
            });
        });
    }

    public void removeFromQueue(String videoId, Runnable onDone) {
        ioExecutor.execute(() -> {
            manager.removeFromQueue(videoId);
            Utils.runOnMainThreadNowOrLater(() -> {
                Utils.showToastShort(str("morphe_music_smart_downloads_v4_toast_dequeued"));
                onDone.run();
            });
        });
    }

    public void cancelActiveDownload(String videoId, Runnable onDone) {
        ioExecutor.execute(() -> {
            manager.cancelActiveDownload(videoId);
            Utils.runOnMainThreadNowOrLater(() -> {
                Utils.showToastShort(str("morphe_music_smart_downloads_v4_toast_cancelled"));
                onDone.run();
            });
        });
    }

    public void requestDownload(String videoId, Runnable onDone) {
        ioExecutor.execute(() -> {
            manager.requestDownload(videoId);
            Utils.runOnMainThreadNowOrLater(() -> {
                Utils.showToastShort(str("morphe_music_smart_downloads_toast_queued_critical"));
                onDone.run();
            });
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

    private String resolveWaitingCondition() {
        if (!Settings.SMART_DOWNLOADS.get()) {
            return str("morphe_music_smart_downloads_v4_queue_waiting_paused");
        }
        if (Settings.SMART_DOWNLOADS_WIFI_ONLY.get() && !isOnUnmeteredWifi()) {
            return str("morphe_music_smart_downloads_v4_queue_waiting_wifi");
        }
        if (Settings.SMART_DOWNLOADS_BATTERY_GUARD.get() && isBatteryLow()) {
            return str("morphe_music_smart_downloads_v4_queue_waiting_battery");
        }
        if (manager.getAvailableDeviceBytes() < MIN_DEVICE_FREE_BYTES) {
            return str("morphe_music_smart_downloads_v4_queue_waiting_space");
        }
        return str("morphe_music_smart_downloads_v4_queue_waiting_ready");
    }

    @SuppressLint("MissingPermission")
    private static boolean isOnUnmeteredWifi() {
        try {
            Context context = Utils.getContext();
            if (context == null) return false;
            ConnectivityManager cm = context.getSystemService(ConnectivityManager.class);
            if (cm == null) return false;
            Network network = cm.getActiveNetwork();
            if (network == null) return false;
            NetworkCapabilities caps = cm.getNetworkCapabilities(network);
            return caps != null
                    && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                    && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED);
        } catch (Exception ignored) {
            return false;
        }
    }

    private static boolean isBatteryLow() {
        try {
            Context context = Utils.getContext();
            if (context == null) return false;
            BatteryManager bm = context.getSystemService(BatteryManager.class);
            if (bm == null) return false;
            int percent = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
            return !bm.isCharging() && percent > 0 && percent < MIN_BATTERY_PERCENT;
        } catch (Exception ignored) {
            return false;
        }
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
