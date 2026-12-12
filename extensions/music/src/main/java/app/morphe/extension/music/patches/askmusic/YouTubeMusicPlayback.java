package app.morphe.extension.music.patches.askmusic;

import android.app.SearchManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.util.LruCache;

import androidx.annotation.Nullable;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.requests.Requester;

public final class YouTubeMusicPlayback {

    private static final String YT_MUSIC_WATCH_URL = "https://music.youtube.com/watch?v=";
    private static final String TEMPORARY_PLAYLIST_URL = "https://www.youtube.com/watch_videos?video_ids=";

    private static final LruCache<String, Bitmap> THUMB_CACHE = new LruCache<>(64);
    private static final ExecutorService IMAGE_EXECUTOR = Executors.newFixedThreadPool(4);
    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());

    public interface ThumbnailCallback {
        void onLoaded(@Nullable Bitmap bitmap);
    }

    private YouTubeMusicPlayback() {}

    /**
     * Ensures every track in the list has a videoId (used only as a fallback for tracks
     * where the AI agent didn't already bind a verified videoId from search_ytm).
     */
    public static void ensureResolvedIds(List<AskMusicModels.TrackItem> tracks) {
        if (tracks == null || tracks.isEmpty()) return;

        List<AskMusicModels.TrackItem> missing = new ArrayList<>();
        for (AskMusicModels.TrackItem t : tracks) {
            if (t.videoId == null || t.videoId.isEmpty()) missing.add(t);
        }
        if (missing.isEmpty()) return;

        ExecutorService pool = Executors.newFixedThreadPool(Math.min(6, missing.size()));
        try {
            List<Future<?>> futures = new ArrayList<>();
            for (AskMusicModels.TrackItem t : missing) {
                futures.add(pool.submit(() -> {
                    List<YtmSearchTool.YtmResult> hits = YtmSearchTool.search(t.searchQuery, true, 3);
                    if (hits.isEmpty() && !t.title.isEmpty()) {
                        hits = YtmSearchTool.search((t.title + " " + t.artist).trim(), true, 3);
                    }
                    if (!hits.isEmpty()) {
                        t.videoId = hits.get(0).videoId;
                    }
                }));
            }
            for (Future<?> f : futures) {
                try { f.get(); } catch (Exception ignored) {}
            }
        } finally {
            pool.shutdownNow();
        }
    }

    public static void playTrack(Context context, AskMusicModels.TrackItem track) {
        if (!track.videoId.isEmpty()) {
            launchWatchUri(context, Uri.parse(YT_MUSIC_WATCH_URL + track.videoId));
        } else {
            launchSearchPlay(context, (track.title + " " + track.artist).trim());
        }
    }

    public static void startRadio(Context context, String videoId, @Nullable String fallbackQuery) {
        if (videoId != null && !videoId.trim().isEmpty()) {
            String vid = videoId.trim();
            Uri radioUri = Uri.parse(YT_MUSIC_WATCH_URL + vid)
                    .buildUpon()
                    .appendQueryParameter("list", "RD" + vid)
                    .build();
            launchWatchUri(context, radioUri);
        } else if (fallbackQuery != null && !fallbackQuery.trim().isEmpty()) {
            launchSearchPlay(context, fallbackQuery.trim());
        }
    }

    public static void playPlaylist(Context context, AskMusicModels.PlaylistData plan) {
        List<String> ids = new ArrayList<>();
        for (AskMusicModels.TrackItem t : plan.tracks) {
            if (!t.videoId.isEmpty() && !ids.contains(t.videoId)) {
                ids.add(t.videoId);
            }
            if (ids.size() >= 50) break;
        }

        if (ids.isEmpty()) {
            if (!plan.tracks.isEmpty()) {
                AskMusicModels.TrackItem first = plan.tracks.get(0);
                launchSearchPlay(context, (first.title + " " + first.artist).trim());
            }
            return;
        }

        if (ids.size() == 1) {
            launchWatchUri(context, Uri.parse(YT_MUSIC_WATCH_URL + ids.get(0)));
            return;
        }

        String listId = createTemporaryPlaylistId(ids);
        Uri watchUri = Uri.parse(YT_MUSIC_WATCH_URL + ids.get(0));
        if (listId != null && !listId.isEmpty()) {
            watchUri = watchUri.buildUpon().appendQueryParameter("list", listId).build();
        }
        launchWatchUri(context, watchUri);
    }

    @Nullable
    private static String createTemporaryPlaylistId(List<String> ids) {
        HttpURLConnection conn = null;
        try {
            String url = TEMPORARY_PLAYLIST_URL + String.join(",", ids);
            conn = Requester.openConnection(url);
            conn.setConnectTimeout(6_000);
            conn.setReadTimeout(8_000);
            conn.setInstanceFollowRedirects(false);
            String location = conn.getHeaderField("Location");
            if (location == null) return null;
            return Uri.parse(location).getQueryParameter("list");
        } catch (Exception ex) {
            Logger.printDebug(() -> "Temporary playlist creation failed: " + ex.getMessage());
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static void launchWatchUri(Context context, Uri uri) {
        Intent intent = new Intent(Intent.ACTION_VIEW, uri);
        intent.setPackage(context.getPackageName());
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        context.startActivity(intent);
    }

    private static void launchSearchPlay(Context context, String query) {
        Intent intent = new Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH);
        intent.putExtra(SearchManager.QUERY, query);
        intent.setPackage(context.getPackageName());
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        context.startActivity(intent);
    }

    public static void loadThumbnail(@Nullable String videoId, ThumbnailCallback callback) {
        if (videoId == null || videoId.trim().isEmpty()) {
            callback.onLoaded(null);
            return;
        }
        String vid = videoId.trim();
        Bitmap cached = THUMB_CACHE.get(vid);
        if (cached != null) {
            callback.onLoaded(cached);
            return;
        }
        IMAGE_EXECUTOR.execute(() -> {
            Bitmap bmp = null;
            HttpURLConnection conn = null;
            try {
                conn = Requester.openConnection("https://i.ytimg.com/vi/" + vid + "/mqdefault.jpg");
                conn.setConnectTimeout(5_000);
                conn.setReadTimeout(6_000);
                try (InputStream is = conn.getInputStream()) {
                    bmp = BitmapFactory.decodeStream(is);
                }
                if (bmp != null) THUMB_CACHE.put(vid, bmp);
            } catch (Exception ignored) {
            } finally {
                if (conn != null) conn.disconnect();
            }
            final Bitmap finalBmp = bmp;
            MAIN_HANDLER.post(() -> callback.onLoaded(finalBmp));
        });
    }
}
