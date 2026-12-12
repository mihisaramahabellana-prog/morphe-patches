package app.morphe.extension.music.patches.askmusic;

import android.app.Activity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;

import androidx.annotation.Nullable;

public final class AskMusicPlaylistHeaderHook {

    private static final int HOOK_TAG_KEY = 0x7f0b9991;

    private AskMusicPlaylistHeaderHook() {}

    /**
     * Finds the prominent playlist header cover image in the current activity
     * and binds a tap listener to launch Aura Canvas.
     */
    public static void tryAttach(Activity activity, @Nullable String detectedPlaylistTitle) {
        if (activity == null || detectedPlaylistTitle == null || detectedPlaylistTitle.isEmpty()) return;
        try {
            View decor = activity.getWindow().getDecorView();
            decor.post(() -> attachHeaderCoverListener(decor, activity, detectedPlaylistTitle));
        } catch (Exception ignored) {}
    }

    private static void attachHeaderCoverListener(View root, Activity activity, String playlistTitle) {
        ImageView cover = findHeaderCoverImage(root, activity);
        if (cover == null) return;

        Object currentTag = cover.getTag(HOOK_TAG_KEY);
        if (playlistTitle.equals(currentTag)) return; // Already attached for this playlist

        cover.setTag(HOOK_TAG_KEY, playlistTitle);
        cover.setClickable(true);
        cover.setFocusable(true);
        cover.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            AskMusicPatch.openAuraCanvas(activity, playlistTitle, null);
        });
    }

    @Nullable
    private static ImageView findHeaderCoverImage(View root, Activity activity) {
        if (!(root instanceof ViewGroup)) return null;
        ViewGroup vg = (ViewGroup) root;
        int minSizePx = Math.round(110f * activity.getResources().getDisplayMetrics().density);

        for (int i = 0; i < vg.getChildCount(); i++) {
            View child = vg.getChildAt(i);
            if (child instanceof ImageView) {
                ImageView iv = (ImageView) child;
                int w = iv.getWidth();
                int h = iv.getHeight();
                // Header cover is large (>= 110dp) and in the upper half of screen
                if (w >= minSizePx && h >= minSizePx) {
                    int[] loc = new int[2];
                    iv.getLocationOnScreen(loc);
                    if (loc[1] < activity.getResources().getDisplayMetrics().heightPixels * 0.6f) {
                        return iv;
                    }
                }
            } else if (child instanceof ViewGroup) {
                ImageView found = findHeaderCoverImage(child, activity);
                if (found != null) return found;
            }
        }
        return null;
    }
}
