package app.morphe.extension.music.patches.askmusic;

import android.app.Dialog;
import android.content.ContentValues;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;

public final class AskMusicArtworkDialog {

    public interface OnArtworkAppliedListener {
        void onApplied(Bitmap artwork);
    }

    private static final String[] STYLE_PRESETS = {
            "Vibrant Synthwave", "Lo-Fi Aesthetic", "Vintage 70s Vinyl",
            "Dark Cyberpunk", "Neon Holographic", "Acoustic Watercolor"
    };

    private AskMusicArtworkDialog() {}

    public static void show(Context context, String playlistTitle, @Nullable String defaultMood,
                            @Nullable OnArtworkAppliedListener appliedListener) {
        Handler mainHandler = new Handler(Looper.getMainLooper());
        Dialog dialog = new Dialog(context);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(context, 18), dp(context, 18), dp(context, 18), dp(context, 16));
        root.setBackground(roundedBg(context, "#120E1F", 20, "#7C3AED"));

        LinearLayout header = new LinearLayout(context);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        ImageView sparkle = new ImageView(context);
        sparkle.setImageDrawable(new AskMusicGlowViews.SparkleDrawable(Color.parseColor("#F472B6")));
        header.addView(sparkle, new LinearLayout.LayoutParams(dp(context, 20), dp(context, 20)));

        TextView titleTv = new TextView(context);
        titleTv.setText("Aura Canvas • Cover Art");
        titleTv.setTextColor(Color.WHITE);
        titleTv.setTextSize(16.5f);
        titleTv.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tLp.leftMargin = dp(context, 8);
        header.addView(titleTv, tLp);

        TextView closeBtn = new TextView(context);
        closeBtn.setText("✕");
        closeBtn.setTextColor(Color.parseColor("#A193B8"));
        closeBtn.setTextSize(15);
        closeBtn.setPadding(dp(context, 8), dp(context, 4), dp(context, 4), dp(context, 4));
        closeBtn.setOnClickListener(v -> dialog.dismiss());
        header.addView(closeBtn);
        root.addView(header);

        TextView subTv = new TextView(context);
        subTv.setText("Playlist: " + playlistTitle);
        subTv.setTextColor(Color.parseColor("#C4B5FD"));
        subTv.setTextSize(12);
        LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        stLp.topMargin = dp(context, 4);
        stLp.bottomMargin = dp(context, 10);
        root.addView(subTv, stLp);

        ImageView previewImage = new ImageView(context);
        previewImage.setScaleType(ImageView.ScaleType.CENTER_CROP);
        previewImage.setBackground(roundedBg(context, "#1E1832", 14, "#5B21B6"));
        previewImage.setClipToOutline(true);
        previewImage.setImageDrawable(new AskMusicGlowViews.SparkleDrawable(Color.parseColor("#5B21B6")));

        LinearLayout.LayoutParams piLp = new LinearLayout.LayoutParams(dp(context, 210), dp(context, 210));
        piLp.gravity = Gravity.CENTER_HORIZONTAL;
        piLp.bottomMargin = dp(context, 12);
        root.addView(previewImage, piLp);

        final NanoBananaClient.Mode[] selectedMode = {NanoBananaClient.Mode.EDITORIAL_AI};
        LinearLayout modeRow = new LinearLayout(context);
        modeRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams mrLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mrLp.bottomMargin = dp(context, 10);

        TextView pillEditorial = makeModePill(context, "Editorial AI (Instant)");
        TextView pillDiffusion = makeModePill(context, "Diffusion AI (Free)");
        Runnable refreshPills = () -> {
            boolean ed = selectedMode[0] == NanoBananaClient.Mode.EDITORIAL_AI;
            styleModePill(context, pillEditorial, ed);
            styleModePill(context, pillDiffusion, !ed);
        };
        pillEditorial.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            selectedMode[0] = NanoBananaClient.Mode.EDITORIAL_AI;
            refreshPills.run();
        });
        pillDiffusion.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            selectedMode[0] = NanoBananaClient.Mode.DIFFUSION_AI;
            refreshPills.run();
        });
        refreshPills.run();

        LinearLayout.LayoutParams p1Lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        p1Lp.rightMargin = dp(context, 6);
        modeRow.addView(pillEditorial, p1Lp);
        modeRow.addView(pillDiffusion, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        root.addView(modeRow, mrLp);

        String initialPrompt = (defaultMood != null && !defaultMood.isEmpty())
                ? defaultMood : (playlistTitle + ", aesthetic music cover");

        EditText promptInput = new EditText(context);
        promptInput.setText(initialPrompt);
        promptInput.setHint("Describe cover mood or style...");
        promptInput.setHintTextColor(Color.parseColor("#71717A"));
        promptInput.setTextColor(Color.WHITE);
        promptInput.setTextSize(13);
        promptInput.setMaxLines(2);
        promptInput.setPadding(dp(context, 12), dp(context, 9), dp(context, 12), dp(context, 9));
        promptInput.setBackground(roundedBg(context, "#181426", 10, "#4C1D95"));
        LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pLp.bottomMargin = dp(context, 8);
        root.addView(promptInput, pLp);

        HorizontalScrollView chipScroll = new HorizontalScrollView(context);
        chipScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout chipRow = new LinearLayout(context);
        chipRow.setOrientation(LinearLayout.HORIZONTAL);
        for (String style : STYLE_PRESETS) {
            TextView chip = new TextView(context);
            chip.setText(style);
            chip.setTextColor(Color.parseColor("#E9D5FF"));
            chip.setTextSize(11);
            chip.setPadding(dp(context, 10), dp(context, 6), dp(context, 10), dp(context, 6));
            chip.setBackground(roundedBg(context, "#1E1832", 8, "#5B21B6"));
            chip.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                promptInput.setText(playlistTitle + ", " + style);
            });
            LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            cLp.rightMargin = dp(context, 6);
            chipRow.addView(chip, cLp);
        }
        chipScroll.addView(chipRow);
        LinearLayout.LayoutParams csLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        csLp.bottomMargin = dp(context, 10);
        root.addView(chipScroll, csLp);

        TextView statusTv = new TextView(context);
        statusTv.setText("100% Free cover generator ready");
        statusTv.setTextColor(Color.parseColor("#C4B5FD"));
        statusTv.setTextSize(11.5f);
        statusTv.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams stLblLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        stLblLp.bottomMargin = dp(context, 10);
        root.addView(statusTv, stLblLp);

        LinearLayout btnRow = new LinearLayout(context);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);

        TextView genBtn = new TextView(context);
        genBtn.setText("✦ Generate");
        genBtn.setTextColor(Color.WHITE);
        genBtn.setTextSize(13);
        genBtn.setTypeface(Typeface.DEFAULT_BOLD);
        genBtn.setGravity(Gravity.CENTER);
        genBtn.setPadding(dp(context, 10), dp(context, 10), dp(context, 10), dp(context, 10));
        GradientDrawable gBg = new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{Color.parseColor("#7C3AED"), Color.parseColor("#EC4899")});
        gBg.setCornerRadius(dp(context, 12));
        genBtn.setBackground(gBg);

        TextView saveBtn = new TextView(context);
        saveBtn.setText("Save to Gallery");
        saveBtn.setTextColor(Color.WHITE);
        saveBtn.setTextSize(12.5f);
        saveBtn.setTypeface(Typeface.DEFAULT_BOLD);
        saveBtn.setGravity(Gravity.CENTER);
        saveBtn.setPadding(dp(context, 10), dp(context, 10), dp(context, 10), dp(context, 10));
        saveBtn.setBackground(roundedBg(context, "#261C38", 12, "#7C3AED"));
        saveBtn.setVisibility(View.GONE);

        final Bitmap[] currentBitmap = {null};
        final boolean[] generating = {false};

        genBtn.setOnClickListener(v -> {
            if (generating[0]) return;
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            generating[0] = true;
            genBtn.setAlpha(0.5f);
            statusTv.setTextColor(Color.parseColor("#F472B6"));
            statusTv.setText("Starting Aura Canvas...");

            NanoBananaClient.generateCoverArt(
                    playlistTitle,
                    promptInput.getText().toString(),
                    selectedMode[0],
                    new NanoBananaClient.Callback() {
                        @Override
                        public void onStatus(String message) {
                            mainHandler.post(() -> {
                                if (dialog.isShowing()) statusTv.setText(message);
                            });
                        }

                        @Override
                        public void onSuccess(Bitmap artwork, String engineLabel) {
                            mainHandler.post(() -> {
                                if (!dialog.isShowing()) return;
                                generating[0] = false;
                                genBtn.setAlpha(1.0f);
                                genBtn.setText("Re-roll");
                                currentBitmap[0] = artwork;
                                previewImage.setImageBitmap(artwork);
                                statusTv.setTextColor(Color.parseColor("#86EFAC"));
                                statusTv.setText("Crafted via " + engineLabel);
                                saveBtn.setVisibility(View.VISIBLE);
                                if (appliedListener != null) appliedListener.onApplied(artwork);
                            });
                        }

                        @Override
                        public void onError(String message) {
                            mainHandler.post(() -> {
                                if (!dialog.isShowing()) return;
                                generating[0] = false;
                                genBtn.setAlpha(1.0f);
                                statusTv.setTextColor(Color.parseColor("#FCA5A5"));
                                statusTv.setText(message);
                            });
                        }
                    });
        });

        saveBtn.setOnClickListener(v -> {
            if (currentBitmap[0] == null) return;
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            boolean saved = saveBitmapToGallery(context, currentBitmap[0], playlistTitle);
            Toast.makeText(context, saved ? "Saved to Pictures/Morphe" : "Save failed", Toast.LENGTH_SHORT).show();
        });

        LinearLayout.LayoutParams gbLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.2f);
        gbLp.rightMargin = dp(context, 6);
        btnRow.addView(genBtn, gbLp);
        btnRow.addView(saveBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        root.addView(btnRow);

        dialog.setContentView(root);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawableResource(android.R.color.transparent);
            dialog.getWindow().setLayout(
                    Math.min(dp(context, 340), (int) (context.getResources().getDisplayMetrics().widthPixels * 0.92f)),
                    ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        dialog.show();
    }

    private static TextView makeModePill(Context context, String label) {
        TextView tv = new TextView(context);
        tv.setText(label);
        tv.setTextSize(11.5f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(context, 8), dp(context, 8), dp(context, 8), dp(context, 8));
        return tv;
    }

    private static void styleModePill(Context context, TextView tv, boolean active) {
        tv.setTextColor(active ? Color.WHITE : Color.parseColor("#A193B8"));
        tv.setBackground(roundedBg(context, active ? "#2E1C47" : "#181426",
                12, active ? "#EC4899" : "#3B2D5E"));
    }

    private static boolean saveBitmapToGallery(Context context, Bitmap bmp, String title) {
        String cleanTitle = title.replaceAll("[^a-zA-Z0-9_-]", "_");
        String filename = "Cover_" + cleanTitle + "_" + System.currentTimeMillis() + ".jpg";
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ContentValues values = new ContentValues();
                values.put(MediaStore.Images.Media.DISPLAY_NAME, filename);
                values.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
                values.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Morphe");
                values.put(MediaStore.Images.Media.IS_PENDING, 1);

                Uri uri = context.getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
                if (uri == null) return false;
                try (OutputStream os = context.getContentResolver().openOutputStream(uri)) {
                    if (os != null) bmp.compress(Bitmap.CompressFormat.JPEG, 95, os);
                }
                values.clear();
                values.put(MediaStore.Images.Media.IS_PENDING, 0);
                context.getContentResolver().update(uri, values, null, null);
                return true;
            } else {
                File dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "Morphe");
                if (!dir.exists()) //noinspection ResultOfMethodCallIgnored
                    dir.mkdirs();
                File file = new File(dir, filename);
                try (FileOutputStream fos = new FileOutputStream(file)) {
                    bmp.compress(Bitmap.CompressFormat.JPEG, 95, fos);
                }
                return true;
            }
        } catch (Exception ignored) {
            return false;
        }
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
