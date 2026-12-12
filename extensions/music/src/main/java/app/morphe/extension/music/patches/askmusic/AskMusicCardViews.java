package app.morphe.extension.music.patches.askmusic;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class AskMusicCardViews {

    public interface Actions {
        void onSendMessage(String text);
        void onPlaySingleTrack(AskMusicModels.TrackItem track);
        void onStartRadio(AskMusicModels.TrackItem track);
        void onPlayPlaylist(AskMusicModels.PlaylistData plan);
        void onSavePlaylist(AskMusicModels.PlaylistData plan);
        void onCopyText(String label, String text);
        void onHaptic(View v);
        boolean isBusy();
    }

    private static final String[][] TRANSLATE_LANGUAGES = {
            {"Sinhala", "සිංහල (Sinhala)"},
            {"English", "English"},
            {"Tamil", "தமிழ் (Tamil)"},
            {"Hindi", "हिन्दी (Hindi)"},
            {"Japanese", "日本語 (Japanese)"},
            {"Spanish", "Español (Spanish)"},
            {"Korean", "한국어 (Korean)"},
            {"French", "Français (French)"}
    };

    private AskMusicCardViews() {}

    // -------------------------------------------------------------------------
    // 1. Quick Clues Card (Clarify Mode)
    // -------------------------------------------------------------------------
    public static View buildClarifyCard(Context context,
                                        List<AskMusicModels.ClarifyQuestion> questions,
                                        Actions actions) {
        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(context, 14), dp(context, 14), dp(context, 14), dp(context, 14));
        card.setBackground(roundedBg(context, "#161224", 16, "#7C3AED"));

        TextView badge = new TextView(context);
        badge.setText("Quick Clues");
        badge.setTextColor(Color.parseColor("#F472B6"));
        badge.setTextSize(11);
        badge.setTypeface(Typeface.DEFAULT_BOLD);
        card.addView(badge);

        final Map<Integer, String> selectedMap = new LinkedHashMap<>();
        final List<View> interactiveControls = new ArrayList<>();
        final boolean[] locked = {false};

        for (int qi = 0; qi < questions.size(); qi++) {
            final int qIndex = qi;
            AskMusicModels.ClarifyQuestion q = questions.get(qi);

            TextView qTv = new TextView(context);
            qTv.setText(q.question);
            qTv.setTextColor(Color.WHITE);
            qTv.setTextSize(14);
            qTv.setTypeface(Typeface.DEFAULT_BOLD);
            LinearLayout.LayoutParams qLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            qLp.topMargin = dp(context, qi == 0 ? 8 : 12);
            qLp.bottomMargin = dp(context, 6);
            card.addView(qTv, qLp);

            final List<View[]> optionRows = new ArrayList<>();

            for (String opt : q.options) {
                LinearLayout optRow = new LinearLayout(context);
                optRow.setOrientation(LinearLayout.HORIZONTAL);
                optRow.setGravity(Gravity.CENTER_VERTICAL);
                optRow.setPadding(dp(context, 10), dp(context, 9), dp(context, 10), dp(context, 9));
                optRow.setBackground(roundedBg(context, "#1E1832", 12, "#3B2D5E"));

                View radioDot = new View(context);
                radioDot.setBackground(radioDrawable(context, false));
                optRow.addView(radioDot, new LinearLayout.LayoutParams(dp(context, 16), dp(context, 16)));

                TextView optTv = new TextView(context);
                optTv.setText(opt);
                optTv.setTextColor(Color.parseColor("#E9D5FF"));
                optTv.setTextSize(13);
                LinearLayout.LayoutParams oLp = new LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                oLp.leftMargin = dp(context, 10);
                optRow.addView(optTv, oLp);

                optionRows.add(new View[]{optRow, radioDot, optTv});
                interactiveControls.add(optRow);

                optRow.setOnClickListener(v -> {
                    if (locked[0] || actions.isBusy()) return;
                    actions.onHaptic(v);
                    String current = selectedMap.get(qIndex);
                    if (opt.equals(current)) {
                        selectedMap.remove(qIndex);
                    } else {
                        selectedMap.put(qIndex, opt);
                    }
                    String nowSelected = selectedMap.get(qIndex);
                    for (View[] pair : optionRows) {
                        TextView tv = (TextView) pair[2];
                        boolean sel = tv.getText().toString().equals(nowSelected);
                        pair[0].setBackground(roundedBg(context, sel ? "#2E1C47" : "#1E1832",
                                12, sel ? "#EC4899" : "#3B2D5E"));
                        pair[1].setBackground(radioDrawable(context, sel));
                        tv.setTextColor(sel ? Color.WHITE : Color.parseColor("#E9D5FF"));
                    }
                });

                LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                rowLp.bottomMargin = dp(context, 5);
                card.addView(optRow, rowLp);
            }
        }

        TextView hint = new TextView(context);
        hint.setText("Don't remember these? Type whatever details you recall below.");
        hint.setTextColor(Color.parseColor("#A193B8"));
        hint.setTextSize(11);
        LinearLayout.LayoutParams hLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hLp.topMargin = dp(context, 6);
        hLp.bottomMargin = dp(context, 10);
        card.addView(hint, hLp);

        LinearLayout btnRow = new LinearLayout(context);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);

        TextView submitBtn = makeGradientBtn(context, "Submit Clues");
        interactiveControls.add(submitBtn);
        submitBtn.setOnClickListener(v -> {
            if (locked[0] || actions.isBusy() || selectedMap.isEmpty()) return;
            actions.onHaptic(v);
            locked[0] = true;
            for (View c : interactiveControls) c.setAlpha(0.6f);

            StringBuilder sb = new StringBuilder();
            for (Map.Entry<Integer, String> entry : selectedMap.entrySet()) {
                if (sb.length() > 0) sb.append(", ");
                sb.append(questions.get(entry.getKey()).question)
                        .append(": ").append(entry.getValue());
            }
            actions.onSendMessage(sb.toString());
        });
        btnRow.addView(submitBtn, weightLp(context, 1.3f, 0, 6));

        TextView skipBtn = makeOutlineBtn(context, "Not Sure");
        interactiveControls.add(skipBtn);
        skipBtn.setOnClickListener(v -> {
            if (locked[0] || actions.isBusy()) return;
            actions.onHaptic(v);
            locked[0] = true;
            for (View c : interactiveControls) c.setAlpha(0.6f);
            actions.onSendMessage("I'm not sure about those clues.");
        });
        btnRow.addView(skipBtn, weightLp(context, 1f, 0, 0));

        card.addView(btnRow);

        LinearLayout.LayoutParams rootLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rootLp.bottomMargin = dp(context, 14);
        card.setLayoutParams(rootLp);
        return card;
    }

    // -------------------------------------------------------------------------
    // 2. Single Track Card
    // -------------------------------------------------------------------------
    public static View buildSingleTrackCard(Context context, AskMusicModels.TrackItem track, Actions actions) {
        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(context, 14), dp(context, 14), dp(context, 14), dp(context, 14));
        card.setBackground(roundedBg(context, "#161224", 16, "#6D28D9"));

        TextView badge = new TextView(context);
        badge.setText("Single Track");
        badge.setTextColor(Color.parseColor("#F472B6"));
        badge.setTextSize(11);
        badge.setTypeface(Typeface.DEFAULT_BOLD);
        card.addView(badge);

        LinearLayout top = new LinearLayout(context);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tLp.topMargin = dp(context, 8);
        tLp.bottomMargin = dp(context, 12);

        ImageView art = new ImageView(context);
        art.setScaleType(ImageView.ScaleType.CENTER_CROP);
        art.setBackground(roundedBg(context, "#251E38", 12, "#5B21B6"));
        art.setClipToOutline(true);
        YouTubeMusicPlayback.loadThumbnail(track.videoId, bmp -> {
            if (bmp != null) art.setImageBitmap(bmp);
            else art.setImageDrawable(new AskMusicGlowViews.SparkleDrawable(Color.parseColor("#C084FC")));
        });
        top.addView(art, new LinearLayout.LayoutParams(dp(context, 64), dp(context, 64)));

        LinearLayout meta = new LinearLayout(context);
        meta.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams mLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        mLp.leftMargin = dp(context, 12);

        TextView titleTv = new TextView(context);
        titleTv.setText(track.title);
        titleTv.setTextColor(Color.WHITE);
        titleTv.setTextSize(16);
        titleTv.setTypeface(Typeface.DEFAULT_BOLD);
        titleTv.setMaxLines(2);
        titleTv.setEllipsize(TextUtils.TruncateAt.END);
        meta.addView(titleTv);

        if (!track.artist.isEmpty()) {
            TextView artTv = new TextView(context);
            artTv.setText(track.artist);
            artTv.setTextColor(Color.parseColor("#C4B5FD"));
            artTv.setTextSize(13);
            artTv.setMaxLines(1);
            artTv.setEllipsize(TextUtils.TruncateAt.END);
            meta.addView(artTv);
        }

        if (!track.reason.isEmpty()) {
            TextView reasonTv = new TextView(context);
            reasonTv.setText(track.reason);
            reasonTv.setTextColor(Color.parseColor("#A193B8"));
            reasonTv.setTextSize(11);
            reasonTv.setMaxLines(2);
            reasonTv.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rLp.topMargin = dp(context, 3);
            meta.addView(reasonTv, rLp);
        }

        top.addView(meta, mLp);
        card.addView(top, tLp);

        LinearLayout btnRow = new LinearLayout(context);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);

        TextView playBtn = makeGradientBtn(context, "▶ Play");
        playBtn.setOnClickListener(v -> {
            actions.onHaptic(v);
            actions.onPlaySingleTrack(track);
        });
        btnRow.addView(playBtn, weightLp(context, 1.1f, 0, 5));

        TextView radioBtn = makeOutlineBtn(context, "Radio");
        radioBtn.setOnClickListener(v -> {
            actions.onHaptic(v);
            actions.onStartRadio(track);
        });
        btnRow.addView(radioBtn, weightLp(context, 0.9f, 0, 5));

        TextView lyricsBtn = makeOutlineBtn(context, "Lyrics");
        lyricsBtn.setOnClickListener(v -> {
            if (actions.isBusy()) return;
            actions.onHaptic(v);
            actions.onSendMessage("Show lyrics and meaning for " + track.title + " by " + track.artist);
        });
        btnRow.addView(lyricsBtn, weightLp(context, 0.9f, 0, 5));

        TextView mixBtn = makeOutlineBtn(context, "Similar");
        mixBtn.setOnClickListener(v -> {
            if (actions.isBusy()) return;
            actions.onHaptic(v);
            actions.onSendMessage("Create a 15-song playlist similar to " + track.title + " by " + track.artist);
        });
        btnRow.addView(mixBtn, weightLp(context, 1f, 0, 0));

        card.addView(btnRow);

        LinearLayout.LayoutParams rootLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rootLp.bottomMargin = dp(context, 14);
        card.setLayoutParams(rootLp);
        return card;
    }

    // -------------------------------------------------------------------------
    // 3. Lyrics & Meaning Card (with 1-Tap Language Translate)
    // -------------------------------------------------------------------------
    public static View buildLyricsCard(Context context, AskMusicModels.LyricsCardData data, Actions actions) {
        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(context, 14), dp(context, 14), dp(context, 14), dp(context, 14));
        card.setBackground(roundedBg(context, "#161224", 16, "#7C3AED"));

        TextView badge = new TextView(context);
        badge.setText("Lyrics • " + data.provider);
        badge.setTextColor(Color.parseColor("#F472B6"));
        badge.setTextSize(11);
        badge.setTypeface(Typeface.DEFAULT_BOLD);
        card.addView(badge);

        LinearLayout header = new LinearLayout(context);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams hLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hLp.topMargin = dp(context, 8);
        hLp.bottomMargin = dp(context, 10);

        ImageView art = new ImageView(context);
        art.setScaleType(ImageView.ScaleType.CENTER_CROP);
        art.setBackground(roundedBg(context, "#251E38", 10, "#5B21B6"));
        art.setClipToOutline(true);
        YouTubeMusicPlayback.loadThumbnail(data.videoId, bmp -> {
            if (bmp != null) art.setImageBitmap(bmp);
            else art.setImageDrawable(new AskMusicGlowViews.SparkleDrawable(Color.parseColor("#C084FC")));
        });
        header.addView(art, new LinearLayout.LayoutParams(dp(context, 58), dp(context, 58)));

        LinearLayout meta = new LinearLayout(context);
        meta.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams mLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        mLp.leftMargin = dp(context, 12);

        TextView titleTv = new TextView(context);
        titleTv.setText(data.title);
        titleTv.setTextColor(Color.WHITE);
        titleTv.setTextSize(15);
        titleTv.setTypeface(Typeface.DEFAULT_BOLD);
        meta.addView(titleTv);

        TextView artTv = new TextView(context);
        artTv.setText(data.artist);
        artTv.setTextColor(Color.parseColor("#C4B5FD"));
        artTv.setTextSize(12);
        meta.addView(artTv);

        header.addView(meta, mLp);
        card.addView(header, hLp);

        boolean hasMeaning = !data.meaningText.isEmpty();
        final boolean[] showingMeaning = {hasMeaning && data.showMeaningFirst};
        final boolean[] expanded = {false};

        TextView bodyTv = new TextView(context);
        bodyTv.setTextColor(Color.parseColor("#F5F3FF"));
        bodyTv.setTextSize(13.5f);
        bodyTv.setLineSpacing(0, 1.3f);

        TextView toggleExpand = new TextView(context);
        toggleExpand.setTextColor(Color.parseColor("#F472B6"));
        toggleExpand.setTextSize(12);
        toggleExpand.setTypeface(Typeface.DEFAULT_BOLD);
        toggleExpand.setPadding(0, dp(context, 6), 0, dp(context, 8));

        Runnable refreshBody = () -> {
            if (showingMeaning[0]) {
                bodyTv.setText(data.meaningText);
                bodyTv.setMaxLines(Integer.MAX_VALUE);
                toggleExpand.setVisibility(View.GONE);
            } else {
                bodyTv.setText(data.lyricsText);
                bodyTv.setMaxLines(expanded[0] ? Integer.MAX_VALUE : 10);
                bodyTv.setEllipsize(expanded[0] ? null : TextUtils.TruncateAt.END);
                boolean longText = data.lyricsText.split("\n").length > 10 || data.lyricsText.length() > 380;
                toggleExpand.setVisibility(longText ? View.VISIBLE : View.GONE);
                toggleExpand.setText(expanded[0] ? "Show less" : "Show full lyrics");
            }
        };

        if (hasMeaning) {
            LinearLayout tabs = new LinearLayout(context);
            tabs.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams tabLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tabLp.bottomMargin = dp(context, 8);

            TextView tabLyrics = makeTabChip(context, "Lyrics", !showingMeaning[0]);
            TextView tabMeaning = makeTabChip(context, "Meaning", showingMeaning[0]);

            tabLyrics.setOnClickListener(v -> {
                actions.onHaptic(v);
                showingMeaning[0] = false;
                styleTabChip(context, tabLyrics, true);
                styleTabChip(context, tabMeaning, false);
                refreshBody.run();
            });
            tabMeaning.setOnClickListener(v -> {
                actions.onHaptic(v);
                showingMeaning[0] = true;
                styleTabChip(context, tabLyrics, false);
                styleTabChip(context, tabMeaning, true);
                refreshBody.run();
            });

            tabs.addView(tabLyrics, weightLp(context, 1f, 0, 6));
            tabs.addView(tabMeaning, weightLp(context, 1f, 0, 0));
            card.addView(tabs, tabLp);
        }

        refreshBody.run();
        card.addView(bodyTv);
        toggleExpand.setOnClickListener(v -> {
            expanded[0] = !expanded[0];
            refreshBody.run();
        });
        card.addView(toggleExpand);

        LinearLayout btnRow = new LinearLayout(context);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams brLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        brLp.topMargin = dp(context, 6);

        TextView playBtn = makeGradientBtn(context, "▶ Play");
        playBtn.setOnClickListener(v -> {
            actions.onHaptic(v);
            actions.onPlaySingleTrack(new AskMusicModels.TrackItem(
                    data.title, data.artist, data.title + " " + data.artist, "", data.videoId));
        });
        btnRow.addView(playBtn, weightLp(context, 0.9f, 0, 5));

        TextView copyBtn = makeOutlineBtn(context, "Copy");
        copyBtn.setOnClickListener(v -> {
            actions.onHaptic(v);
            actions.onCopyText(data.title + " Lyrics", showingMeaning[0] ? data.meaningText : data.lyricsText);
        });
        btnRow.addView(copyBtn, weightLp(context, 0.8f, 0, 5));

        // 1-Tap Translate Meaning Button
        TextView translateBtn = makeOutlineBtn(context, "Translate");
        translateBtn.setOnClickListener(v -> {
            if (actions.isBusy()) return;
            actions.onHaptic(v);
            showTranslateLanguagePicker(context, data, actions);
        });
        btnRow.addView(translateBtn, weightLp(context, 1f, 0, 5));

        TextView vibeBtn = makeOutlineBtn(context, "Similar");
        vibeBtn.setOnClickListener(v -> {
            if (actions.isBusy()) return;
            actions.onHaptic(v);
            actions.onSendMessage("Create a 15-song playlist matching the vibe of " + data.title + " by " + data.artist);
        });
        btnRow.addView(vibeBtn, weightLp(context, 0.9f, 0, 0));

        card.addView(btnRow, brLp);

        LinearLayout.LayoutParams rootLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rootLp.bottomMargin = dp(context, 14);
        card.setLayoutParams(rootLp);
        return card;
    }

    private static void showTranslateLanguagePicker(Context context, AskMusicModels.LyricsCardData data, Actions actions) {
        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(context, 18), dp(context, 16), dp(context, 18), dp(context, 12));
        root.setBackgroundColor(Color.parseColor("#120F1D"));

        TextView title = new TextView(context);
        title.setText("Translate Meaning To");
        title.setTextColor(Color.WHITE);
        title.setTextSize(16);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tLp.bottomMargin = dp(context, 10);
        root.addView(title, tLp);

        AlertDialog dlg = new AlertDialog.Builder(context)
                .setView(root)
                .setNegativeButton("Cancel", null)
                .create();

        dlg.setOnShowListener(d -> {
            if (dlg.getWindow() != null) {
                GradientDrawable bg = new GradientDrawable();
                bg.setColor(Color.parseColor("#120F1D"));
                bg.setCornerRadius(dp(context, 16));
                bg.setStroke(dp(context, 1), Color.parseColor("#7C3AED"));
                dlg.getWindow().setBackgroundDrawable(bg);
            }
        });

        for (String[] lang : TRANSLATE_LANGUAGES) {
            TextView row = new TextView(context);
            row.setText(lang[1]);
            row.setTextColor(Color.parseColor("#F5F3FF"));
            row.setTextSize(13.5f);
            row.setPadding(dp(context, 12), dp(context, 10), dp(context, 12), dp(context, 10));
            row.setBackground(roundedBg(context, "#1C162E", 10, "#3B2D5E"));

            row.setOnClickListener(v -> {
                actions.onHaptic(v);
                dlg.dismiss();
                actions.onSendMessage("Explain the lyrics meaning of " + data.title
                        + " by " + data.artist + " in " + lang[0] + ".");
            });

            LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rLp.bottomMargin = dp(context, 6);
            root.addView(row, rLp);
        }

        dlg.show();
    }

    // -------------------------------------------------------------------------
    // 4. Playlist Card (with ✦ Cover / Aura Canvas Button)
    // -------------------------------------------------------------------------
    public static View buildPlaylistCard(Context context, AskMusicModels.PlaylistData plan, Actions actions) {
        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(context, 14), dp(context, 14), dp(context, 14), dp(context, 14));
        card.setBackground(roundedBg(context, "#161224", 16, "#7C3AED"));

        TextView headerBadge = new TextView(context);
        headerBadge.setText("YouTube Music • " + plan.tracks.size() + " tracks");
        headerBadge.setTextColor(Color.parseColor("#F472B6"));
        headerBadge.setTextSize(11);
        headerBadge.setTypeface(Typeface.DEFAULT_BOLD);
        card.addView(headerBadge);

        LinearLayout hero = new LinearLayout(context);
        hero.setOrientation(LinearLayout.HORIZONTAL);
        hero.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams hLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hLp.topMargin = dp(context, 8);
        hLp.bottomMargin = dp(context, 10);

        ImageView cover = new ImageView(context);
        cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
        cover.setBackground(roundedBg(context, "#251E38", 12, "#5B21B6"));
        cover.setClipToOutline(true);
        String coverVid = "";
        for (AskMusicModels.TrackItem t : plan.tracks) {
            if (!t.videoId.isEmpty()) {
                coverVid = t.videoId;
                break;
            }
        }
        YouTubeMusicPlayback.loadThumbnail(coverVid, bmp -> {
            if (bmp != null) cover.setImageBitmap(bmp);
            else cover.setImageDrawable(new AskMusicGlowViews.SparkleDrawable(Color.parseColor("#C084FC")));
        });
        hero.addView(cover, new LinearLayout.LayoutParams(dp(context, 72), dp(context, 72)));

        LinearLayout meta = new LinearLayout(context);
        meta.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams mLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        mLp.leftMargin = dp(context, 12);

        TextView titleTv = new TextView(context);
        titleTv.setText(plan.title);
        titleTv.setTextColor(Color.WHITE);
        titleTv.setTextSize(16);
        titleTv.setTypeface(Typeface.DEFAULT_BOLD);
        titleTv.setMaxLines(2);
        titleTv.setEllipsize(TextUtils.TruncateAt.END);
        meta.addView(titleTv);

        if (!plan.description.isEmpty()) {
            TextView descTv = new TextView(context);
            descTv.setText(plan.description);
            descTv.setTextColor(Color.parseColor("#C4B5FD"));
            descTv.setTextSize(12);
            descTv.setMaxLines(2);
            descTv.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            dLp.topMargin = dp(context, 3);
            meta.addView(descTv, dLp);
        }

        hero.addView(meta, mLp);
        card.addView(hero, hLp);

        LinearLayout listBox = new LinearLayout(context);
        listBox.setOrientation(LinearLayout.VERTICAL);
        final List<View> extraRows = new ArrayList<>();

        for (int i = 0; i < plan.tracks.size(); i++) {
            AskMusicModels.TrackItem t = plan.tracks.get(i);
            LinearLayout row = new LinearLayout(context);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(context, 8), dp(context, 7), dp(context, 8), dp(context, 7));
            row.setBackground(roundedBg(context, "#1C162E", 10, "#2E224A"));

            TextView num = new TextView(context);
            num.setText(String.valueOf(i + 1));
            num.setTextColor(Color.parseColor("#A193B8"));
            num.setTextSize(12);
            num.setGravity(Gravity.CENTER);
            row.addView(num, new LinearLayout.LayoutParams(dp(context, 24), ViewGroup.LayoutParams.WRAP_CONTENT));

            LinearLayout tInfo = new LinearLayout(context);
            tInfo.setOrientation(LinearLayout.VERTICAL);
            TextView tt = new TextView(context);
            tt.setText(t.title);
            tt.setTextColor(Color.WHITE);
            tt.setTextSize(13.5f);
            tt.setMaxLines(1);
            tt.setEllipsize(TextUtils.TruncateAt.END);
            tInfo.addView(tt);

            if (!t.artist.isEmpty()) {
                TextView ta = new TextView(context);
                ta.setText(t.artist);
                ta.setTextColor(Color.parseColor("#A193B8"));
                ta.setTextSize(11);
                ta.setMaxLines(1);
                ta.setEllipsize(TextUtils.TruncateAt.END);
                tInfo.addView(ta);
            }
            LinearLayout.LayoutParams tiLp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            tiLp.leftMargin = dp(context, 6);
            row.addView(tInfo, tiLp);

            row.setOnClickListener(v -> {
                actions.onHaptic(v);
                actions.onPlaySingleTrack(t);
            });
            row.setOnLongClickListener(v -> {
                if (actions.isBusy()) return true;
                actions.onHaptic(v);
                actions.onSendMessage("Replace '" + t.title + "' by " + t.artist
                        + " in this playlist with another fitting track.");
                return true;
            });

            LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rLp.bottomMargin = dp(context, 5);
            if (i >= 5) {
                row.setVisibility(View.GONE);
                extraRows.add(row);
            }
            listBox.addView(row, rLp);
        }
        card.addView(listBox);

        if (!extraRows.isEmpty()) {
            final boolean[] expanded = {false};
            TextView toggleAll = new TextView(context);
            toggleAll.setText("Show all " + plan.tracks.size() + " songs");
            toggleAll.setTextColor(Color.parseColor("#C4B5FD"));
            toggleAll.setTextSize(12);
            toggleAll.setTypeface(Typeface.DEFAULT_BOLD);
            toggleAll.setGravity(Gravity.CENTER);
            toggleAll.setPadding(0, dp(context, 6), 0, dp(context, 8));
            toggleAll.setOnClickListener(v -> {
                expanded[0] = !expanded[0];
                for (View r : extraRows) r.setVisibility(expanded[0] ? View.VISIBLE : View.GONE);
                toggleAll.setText(expanded[0] ? "Show fewer songs" : "Show all " + plan.tracks.size() + " songs");
            });
            card.addView(toggleAll);
        }

        // Action Buttons Row (Play | ✦ Cover | Save)
        LinearLayout btnRow = new LinearLayout(context);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams brLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        brLp.topMargin = dp(context, 8);

        TextView playAllBtn = makeGradientBtn(context, "▶ Play");
        playAllBtn.setOnClickListener(v -> {
            actions.onHaptic(v);
            actions.onPlayPlaylist(plan);
        });
        btnRow.addView(playAllBtn, weightLp(context, 1.2f, 0, 5));

        // ✦ Cover Button (Aura Canvas)
        TextView artBtn = makeOutlineBtn(context, "✦ Cover");
        artBtn.setOnClickListener(v -> {
            actions.onHaptic(v);
            AskMusicArtworkDialog.show(context, plan.title, plan.description, cover::setImageBitmap);
        });
        btnRow.addView(artBtn, weightLp(context, 1f, 0, 5));

        TextView saveBtn = makeOutlineBtn(context, "Save");
        saveBtn.setOnClickListener(v -> {
            actions.onHaptic(v);
            actions.onSavePlaylist(plan);
        });
        btnRow.addView(saveBtn, weightLp(context, 0.85f, 0, 0));

        card.addView(btnRow, brLp);

        LinearLayout.LayoutParams rootLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rootLp.bottomMargin = dp(context, 14);
        card.setLayoutParams(rootLp);
        return card;
    }

    // -------------------------------------------------------------------------
    // UI Style Helpers
    // -------------------------------------------------------------------------

    private static TextView makeTabChip(Context context, String label, boolean selected) {
        TextView tv = new TextView(context);
        tv.setText(label);
        tv.setTextSize(12);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(context, 10), dp(context, 7), dp(context, 10), dp(context, 7));
        styleTabChip(context, tv, selected);
        return tv;
    }

    private static void styleTabChip(Context context, TextView tv, boolean selected) {
        tv.setTextColor(selected ? Color.WHITE : Color.parseColor("#A193B8"));
        tv.setBackground(roundedBg(context, selected ? "#2E1C47" : "#1B162B",
                10, selected ? "#EC4899" : "#34284D"));
    }

    private static TextView makeGradientBtn(Context context, String label) {
        TextView tv = new TextView(context);
        tv.setText(label);
        tv.setTextColor(Color.WHITE);
        tv.setTextSize(12.5f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(context, 8), dp(context, 10), dp(context, 8), dp(context, 10));
        GradientDrawable gd = new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{Color.parseColor("#9333EA"), Color.parseColor("#EC4899")});
        gd.setCornerRadius(dp(context, 12));
        tv.setBackground(gd);
        return tv;
    }

    private static TextView makeOutlineBtn(Context context, String label) {
        TextView tv = new TextView(context);
        tv.setText(label);
        tv.setTextColor(Color.parseColor("#F5F3FF"));
        tv.setTextSize(12.5f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(context, 8), dp(context, 10), dp(context, 8), dp(context, 10));
        tv.setBackground(roundedBg(context, "#1E1830", 12, "#5B21B6"));
        return tv;
    }

    private static GradientDrawable radioDrawable(Context context, boolean selected) {
        GradientDrawable gd = new GradientDrawable();
        gd.setShape(GradientDrawable.OVAL);
        if (selected) {
            gd.setColor(Color.parseColor("#EC4899"));
            gd.setStroke(dp(context, 2), Color.parseColor("#F5D0FE"));
        } else {
            gd.setColor(Color.TRANSPARENT);
            gd.setStroke(dp(context, 1.5f), Color.parseColor("#7C3AED"));
        }
        return gd;
    }

    private static LinearLayout.LayoutParams weightLp(Context context, float w, int leftDp, int rightDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, w);
        lp.leftMargin = dp(context, leftDp);
        lp.rightMargin = dp(context, rightDp);
        return lp;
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
