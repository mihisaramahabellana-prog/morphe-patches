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
import android.widget.Button;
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

    private static final String[][] STYLE_PRESETS = {
            {"Cinematic Concert", "realistic cinematic concert photography of singer performing on stage with acoustic guitar, microphone stand, warm dramatic spotlights, hazy bokeh crowd background, high resolution photography, 8k"},
            {"Studio Portrait", "intimate acoustic studio portrait photography, warm rim lighting, soft depth of field, analog film grain, vintage color grade"},
            {"Vibrant Synthwave", "80s retro synthwave neon aesthetic, glowing grid, magenta and cyan horizon, cyberpunk vibe"},
            {"Lo-Fi Aesthetic", "cozy warm lofi illustration, anime aesthetic, rainy window, soft pastel colors"},
            {"Vintage 70s Vinyl", "classic 1970s vinyl album cover, faded textured paper, warm golden hour palette"},
            {"Dark Cyberpunk", "moody cyberpunk city night, neon reflections in rain, cinematic atmospheric lighting"}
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

        // Header: Sparkle + Title + Token Shortcut + Close
        LinearLayout header = new LinearLayout(context);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        ImageView sparkle = new ImageView(context);
        sparkle.setImageDrawable(new AskMusicGlowViews.SparkleDrawable(Color.parseColor("#F472B6")));
        header.addView(sparkle, new LinearLayout.LayoutParams(dp(context, 20), dp(context, 20)));

        TextView titleTv = new TextView(context);
        titleTv.setText("Aura Canvas • AI Art");
        titleTv.setTextColor(Color.WHITE);
        titleTv.setTextSize(16.5f);
        titleTv.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tLp.leftMargin = dp(context, 8);
        header.addView(titleTv, tLp);

        TextView keyBtn = new TextView(context);
        keyBtn.setText(NanoBananaClient.getHfToken(context).isEmpty() ? "Free Key" : "Key ✓");
        keyBtn.setTextColor(Color.parseColor("#E9D5FF"));
        keyBtn.setTextSize(11);
        keyBtn.setTypeface(Typeface.DEFAULT_BOLD);
        keyBtn.setPadding(dp(context, 9), dp(context, 5), dp(context, 9), dp(context, 5));
        keyBtn.setBackground(roundedBg(context, "#261C38", 12, "#7C3AED"));
        keyBtn.setOnClickListener(v -> showHfTokenSetupDialog(context, keyBtn));
        header.addView(keyBtn);

        TextView closeBtn = new TextView(context);
        closeBtn.setText("✕");
        closeBtn.setTextColor(Color.parseColor("#A193B8"));
        closeBtn.setTextSize(15);
        closeBtn.setPadding(dp(context, 8), dp(context, 4), dp(context, 4), dp(context, 4));
        closeBtn.setOnClickListener(v -> dialog.dismiss());
        LinearLayout.LayoutParams cbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cbLp.leftMargin = dp(context, 6);
        header.addView(closeBtn, cbLp);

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

        // 1:1 Preview Box
        ImageView previewImage = new ImageView(context);
        previewImage.setScaleType(ImageView.ScaleType.CENTER_CROP);
        previewImage.setBackground(roundedBg(context, "#1E1832", 14, "#5B21B6"));
        previewImage.setClipToOutline(true);
        previewImage.setImageDrawable(new AskMusicGlowViews.SparkleDrawable(Color.parseColor("#5B21B6")));

        LinearLayout.LayoutParams piLp = new LinearLayout.LayoutParams(dp(context, 210), dp(context, 210));
        piLp.gravity = Gravity.CENTER_HORIZONTAL;
        piLp.bottomMargin = dp(context, 10);
        root.addView(previewImage, piLp);

        // Prompt Input
        String initialPrompt = (defaultMood != null && !defaultMood.isEmpty())
                ? defaultMood
                : (playlistTitle + ", " + STYLE_PRESETS[0][1]);

        EditText promptInput = new EditText(context);
        promptInput.setText(initialPrompt);
        promptInput.setHint("Describe cover mood, lighting, scene...");
        promptInput.setHintTextColor(Color.parseColor("#71717A"));
        promptInput.setTextColor(Color.WHITE);
        promptInput.setTextSize(13);
        promptInput.setMaxLines(3);
        promptInput.setPadding(dp(context, 12), dp(context, 9), dp(context, 12), dp(context, 9));
        promptInput.setBackground(roundedBg(context, "#181426", 10, "#4C1D95"));
        LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pLp.bottomMargin = dp(context, 8);
        root.addView(promptInput, pLp);

        // Style Chips Horizontal Scroll
        HorizontalScrollView chipScroll = new HorizontalScrollView(context);
        chipScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout chipRow = new LinearLayout(context);
        chipRow.setOrientation(LinearLayout.HORIZONTAL);

        for (String[] preset : STYLE_PRESETS) {
            TextView chip = new TextView(context);
            chip.setText(preset[0]);
            chip.setTextColor(Color.parseColor("#E9D5FF"));
            chip.setTextSize(11);
            chip.setPadding(dp(context, 10), dp(context, 6), dp(context, 10), dp(context, 6));
            chip.setBackground(roundedBg(context, "#1E1832", 8, "#5B21B6"));
            chip.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                promptInput.setText(playlistTitle + ", " + preset[1]);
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

        // Status Label
        TextView statusTv = new TextView(context);
        boolean hasHf = !NanoBananaClient.getHfToken(context).isEmpty();
        statusTv.setText(hasHf ? "FLUX.1 ready (Fast)" : "AI Horde ready (Tap 'Free Key' for FLUX.1)");
        statusTv.setTextColor(Color.parseColor("#C4B5FD"));
        statusTv.setTextSize(11.5f);
        statusTv.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams stLblLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        stLblLp.bottomMargin = dp(context, 10);
        root.addView(statusTv, stLblLp);

        // Buttons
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
            statusTv.setText("Starting AI generation...");

            NanoBananaClient.generateCoverArt(
                    context,
                    playlistTitle,
                    promptInput.getText().toString(),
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
            Toast.makeText(context, saved ? "Saved to Pictures/Morphe!" : "Save failed", Toast.LENGTH_SHORT).show();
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

    private static void showHfTokenSetupDialog(Context context, TextView badgeToUpdate) {
        Dialog td = new Dialog(context);
        td.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout box = new LinearLayout(context);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(context, 18), dp(context, 18), dp(context, 18), dp(context, 18));
        box.setBackground(roundedBg(context, "#161221", 18, "#7C3AED"));

        TextView title = new TextView(context);
        title.setText("Hugging Face Free Access Token");
        title.setTextColor(Color.WHITE);
        title.setTextSize(16);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        box.addView(title);

        TextView desc = new TextView(context);
        desc.setText("Paste your free user access token (hf_...) from huggingface.co/settings/tokens to enable 4-second FLUX.1 generation. No credit card required. Leave blank to use AI Horde.");
        desc.setTextColor(Color.parseColor("#C4B5FD"));
        desc.setTextSize(11.5f);
        desc.setLineSpacing(0, 1.25f);
        LinearLayout.LayoutParams dlLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dlLp.topMargin = dp(context, 6);
        box.addView(desc, dlLp);

        EditText input = new EditText(context);
        input.setHint("Paste hf_... token");
        input.setHintTextColor(Color.parseColor("#8B7AA8"));
        input.setText(NanoBananaClient.getHfToken(context));
        input.setTextColor(Color.WHITE);
        input.setTextSize(13);
        input.setSingleLine(true);
        input.setPadding(dp(context, 12), dp(context, 10), dp(context, 12), dp(context, 10));
        input.setBackground(roundedBg(context, "#0E0B14", 10, "#4C1D95"));
        LinearLayout.LayoutParams iLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        iLp.topMargin = dp(context, 12);
        box.addView(input, iLp);

        Button save = new Button(context);
        save.setText("Save Token");
        save.setAllCaps(false);
        save.setTextColor(Color.WHITE);
        GradientDrawable g = new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{Color.parseColor("#9333EA"), Color.parseColor("#EC4899")});
        g.setCornerRadius(dp(context, 12));
        save.setBackground(g);
        save.setOnClickListener(v -> {
            String val = input.getText().toString().trim();
            NanoBananaClient.saveHfToken(context, val);
            badgeToUpdate.setText(val.isEmpty() ? "Free Key" : "Key ✓");
            Toast.makeText(context, val.isEmpty() ? "Token cleared (Using AI Horde)" : "Hugging Face token saved!", Toast.LENGTH_SHORT).show();
            td.dismiss();
        });
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bLp.topMargin = dp(context, 14);
        box.addView(save, bLp);

        td.setContentView(box);
        if (td.getWindow() != null) {
            td.getWindow().setBackgroundDrawableResource(android.R.color.transparent);
            td.getWindow().setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        td.show();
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
