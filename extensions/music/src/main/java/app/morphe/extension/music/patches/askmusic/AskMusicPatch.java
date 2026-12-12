package app.morphe.extension.music.patches.askmusic;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.Nullable;

import app.morphe.extension.shared.Logger;

public final class AskMusicPatch {

    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());

    private AskMusicPatch() {}

    public static void openStudio(Context context) {
        if (context == null) return;
        MAIN_HANDLER.post(() -> {
            try {
                new AskMusicStudioDialog(context, "", false, null, null).show();
            } catch (Exception ex) {
                Logger.printException(() -> "Failed to open Ask Music Studio", ex);
            }
        });
    }

    public static void openStudioForCurrentTrack(Context context) {
        if (context == null) return;
        MAIN_HANDLER.post(() -> {
            try {
                new AskMusicStudioDialog(context, "", true, null, null).show();
            } catch (Exception ex) {
                Logger.printException(() -> "Failed to open Ask Music Studio for current track", ex);
            }
        });
    }

    public static void openStudioForPlaylist(Context context, String playlistTitle) {
        if (context == null) return;
        MAIN_HANDLER.post(() -> {
            try {
                new AskMusicStudioDialog(context, "", false, null, playlistTitle).show();
            } catch (Exception ex) {
                Logger.printException(() -> "Failed to open Ask Music Studio for playlist", ex);
            }
        });
    }

    public static void openAuraCanvas(Context context, String playlistTitle, @Nullable String defaultMood) {
        if (context == null) return;
        MAIN_HANDLER.post(() -> {
            try {
                AskMusicArtworkDialog.show(context, playlistTitle, defaultMood, null);
            } catch (Exception ex) {
                Logger.printException(() -> "Failed to open Aura Canvas", ex);
            }
        });
    }

    public static void openStudioFromTrack(Context context, String seedTrack) {
        if (context == null) return;
        String seed = seedTrack == null ? "" : seedTrack.trim();
        String prompt = seed.isEmpty() ? "" : "Create a 15-song playlist inspired by " + seed;
        MAIN_HANDLER.post(() -> {
            try {
                new AskMusicStudioDialog(context, prompt, false, null, null).show();
            } catch (Exception ex) {
                Logger.printException(() -> "Failed to open Ask Music Studio from track", ex);
            }
        });
    }
}
