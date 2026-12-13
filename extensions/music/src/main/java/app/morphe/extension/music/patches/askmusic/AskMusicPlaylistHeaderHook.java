package app.morphe.extension.music.patches.askmusic;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class AskMusicPlaylistHeaderHook {

    private static final int HOOK_TAG_KEY = 0x7f0b9991;
    private static final int OBSERVER_TAG_KEY = 0x7f0b9992;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static Runnable pendingScan;

    private static final class TextNode {
        final String text;
        final int topY;

        TextNode(String text, int topY) {
            this.text = text;
            this.topY = topY;
        }
    }

    private AskMusicPlaylistHeaderHook() {}

    public static void installAndScan(@Nullable Activity activity) {
        if (activity == null || activity.isFinishing()) return;
        try {
            View decor = activity.getWindow().getDecorView();
            if (!Boolean.TRUE.equals(decor.getTag(OBSERVER_TAG_KEY))) {
                decor.setTag(OBSERVER_TAG_KEY, Boolean.TRUE);
                decor.getViewTreeObserver().addOnGlobalLayoutListener(new ViewTreeObserver.OnGlobalLayoutListener() {
                    @Override
                    public void onGlobalLayout() {
                        scheduleScan(activity, 450L);
                    }
                });
            }
            scheduleScan(activity, 350L);
        } catch (Exception ignored) {
        }
    }

    public static void tryAttach(@Nullable Activity activity, @Nullable String detectedPlaylistTitle) {
        installAndScan(activity);
    }

    private static void scheduleScan(Activity activity, long delayMs) {
        if (pendingScan != null) MAIN.removeCallbacks(pendingScan);
        pendingScan = () -> {
            if (!activity.isFinishing()) {
                attachIfPlaylistHeaderVisible(activity);
            }
        };
        MAIN.postDelayed(pendingScan, delayMs);
    }

    private static void attachIfPlaylistHeaderVisible(Activity activity) {
        try {
            View decor = activity.getWindow().getDecorView();
            ImageView cover = findSquareHeaderCover(decor, activity);
            if (cover == null) return;

            String playlistTitle = detectActivePlaylistTitle(activity);
            if (playlistTitle == null || playlistTitle.isEmpty()) return;

            Object currentTag = cover.getTag(HOOK_TAG_KEY);
            if (playlistTitle.equals(currentTag)) return;

            cover.setTag(HOOK_TAG_KEY, playlistTitle);
            cover.setClickable(true);
            cover.setFocusable(true);
            cover.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                AskMusicArtworkDialog.show(activity, playlistTitle, null, cover::setImageBitmap);
            });
        } catch (Exception ignored) {
        }
    }

    @Nullable
    public static String detectActivePlaylistTitle(@Nullable Activity activity) {
        if (activity == null) return null;
        try {
            View decor = activity.getWindow().getDecorView();
            int screenH = activity.getResources().getDisplayMetrics().heightPixels;
            float density = activity.getResources().getDisplayMetrics().density;
            int minTopY = Math.round(56f * density);
            int maxTopY = Math.round(screenH * 0.62f);

            List<TextNode> nodes = new ArrayList<>();
            collectHeaderTexts(decor, minTopY, maxTopY, nodes);

            TextNode clueNode = null;
            for (TextNode n : nodes) {
                if (isPlaylistClue(n.text)) {
                    clueNode = n;
                    break;
                }
            }
            if (clueNode == null) return null;

            // Find the closest valid title positioned just above (or near) the playlist clue
            TextNode bestTitle = null;
            int bestDist = Integer.MAX_VALUE;
            for (TextNode n : nodes) {
                if (n == clueNode || isPlaylistClue(n.text) || isIgnoredButtonLabel(n.text)) continue;
                int dist = clueNode.topY - n.topY;
                if (dist >= -10 && dist < bestDist && n.text.length() <= 90) {
                    bestDist = dist;
                    bestTitle = n;
                }
            }
            return bestTitle != null ? bestTitle.text : null;
        } catch (Exception ignored) {
            return null;
        }
    }

    private static void collectHeaderTexts(View view, int minY, int maxY, List<TextNode> out) {
        if (!view.isShown()) return;

        String found = null;
        if (view instanceof TextView) {
            CharSequence cs = ((TextView) view).getText();
            if (cs != null) found = cs.toString().trim();
        }
        if ((found == null || found.isEmpty()) && view.getContentDescription() != null) {
            found = view.getContentDescription().toString().trim();
        }

        if (found != null && !found.isEmpty()) {
            int[] loc = new int[2];
            view.getLocationOnScreen(loc);
            if (loc[1] >= minY && loc[1] <= maxY && loc[0] >= 0) {
                out.add(new TextNode(found, loc[1]));
            }
        }

        if (view instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) view;
            for (int i = 0; i < vg.getChildCount(); i++) {
                collectHeaderTexts(vg.getChildAt(i), minY, maxY, out);
            }
        }
    }

    private static boolean isPlaylistClue(String txt) {
        if (txt == null || txt.isEmpty()) return false;
        String l = txt.toLowerCase(Locale.US);
        boolean hasSep = l.contains("•") || l.contains("·");
        boolean hasCount = l.matches(".*\\b\\d+\\s+(songs?|tracks?)\\b.*");
        boolean hasMeta = l.contains("playlist") || l.contains("private")
                || l.contains("public") || l.contains("unlisted")
                || l.contains("minutes") || l.contains("hours") || l.contains("ගීත");
        return hasCount || (hasSep && hasMeta) || l.equals("playlist");
    }

    private static boolean isIgnoredButtonLabel(String txt) {
        String l = txt.trim().toLowerCase(Locale.US);
        return l.equals("play all") || l.equals("shuffle") || l.equals("edit")
                || l.equals("save") || l.equals("download") || l.equals("share")
                || l.equals("ask music") || l.equals("search") || l.equals("more options")
                || l.equals("navigate up") || l.equals("back");
    }

    @Nullable
    private static ImageView findSquareHeaderCover(View root, Activity activity) {
        if (!root.isShown()) return null;
        if (root instanceof ImageView) {
            ImageView iv = (ImageView) root;
            int w = iv.getWidth();
            int h = iv.getHeight();
            int minPx = Math.round(105f * activity.getResources().getDisplayMetrics().density);
            boolean isSquare = w >= minPx && h >= minPx && Math.abs(w - h) <= w * 0.25f;
            if (isSquare) {
                int[] loc = new int[2];
                iv.getLocationOnScreen(loc);
                int screenH = activity.getResources().getDisplayMetrics().heightPixels;
                int screenW = activity.getResources().getDisplayMetrics().widthPixels;
                if (loc[0] >= 0 && loc[0] < screenW && loc[1] > 0 && loc[1] < screenH * 0.58f) {
                    return iv;
                }
            }
            return null;
        }
        if (root instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) root;
            for (int i = 0; i < vg.getChildCount(); i++) {
                ImageView found = findSquareHeaderCover(vg.getChildAt(i), activity);
                if (found != null) return found;
            }
        }
        return null;
    }
}
