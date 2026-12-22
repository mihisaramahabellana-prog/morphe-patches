/*
 * Copyright 2026 Morphe.
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.music.patches.smartdownloads;

import android.util.AtomicFile;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

/**
 * Persists Smart Taste AI feedback separately from {@link SmartDownloadStore}
 * so existing Smart Downloads data and backups remain untouched.
 */
public final class SmartRecommendationFeedback {

    private static final String DIR_NAME = "SmartDownloads";
    private static final String FEEDBACK_FILE = "taste_feedback.json";

    private static final double ACCEPT_BOOST = 0.25;
    private static final double NOT_THIS_TYPE_PENALTY = -0.60;
    private static final double MIN_ARTIST_BIAS = -0.85;
    private static final double MAX_ARTIST_BIAS = 1.50;

    private final Set<String> rejectedVideoIds = new HashSet<>();
    private final Set<String> acceptedVideoIds = new HashSet<>();
    private final Map<String, Double> artistBias = new HashMap<>();
    private boolean loaded;

    private synchronized void ensureLoaded() {
        if (loaded) return;
        loaded = true;
        AtomicFile file = feedbackFile();
        if (file == null || !file.getBaseFile().exists()) return;
        try {
            String raw = new String(file.readFully(), StandardCharsets.UTF_8);
            if (raw.isBlank()) return;
            JSONObject root = new JSONObject(raw);
            JSONArray rejected = root.optJSONArray("rejected");
            if (rejected != null) {
                for (int i = 0; i < rejected.length(); i++) {
                    String id = rejected.optString(i, "");
                    if (!id.isEmpty()) rejectedVideoIds.add(id);
                }
            }
            JSONArray accepted = root.optJSONArray("accepted");
            if (accepted != null) {
                for (int i = 0; i < accepted.length(); i++) {
                    String id = accepted.optString(i, "");
                    if (!id.isEmpty()) acceptedVideoIds.add(id);
                }
            }
            JSONObject biasObj = root.optJSONObject("artistBias");
            if (biasObj != null) {
                Iterator<String> keys = biasObj.keys();
                while (keys.hasNext()) {
                    String key = keys.next();
                    artistBias.put(key, biasObj.optDouble(key, 0.0));
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "SmartRecommendationFeedback: load failed", ex);
        }
    }

    public synchronized boolean isRejected(String videoId) {
        ensureLoaded();
        return rejectedVideoIds.contains(videoId);
    }

    public synchronized boolean isAccepted(String videoId) {
        ensureLoaded();
        return acceptedVideoIds.contains(videoId);
    }

    public synchronized double getArtistBias(@Nullable String artist) {
        ensureLoaded();
        if (artist == null || artist.isBlank()) return 0.0;
        Double val = artistBias.get(normalize(artist));
        return val != null ? val : 0.0;
    }

    public synchronized void recordAccepted(SmartRecommendation rec) {
        ensureLoaded();
        rejectedVideoIds.remove(rec.videoId);
        acceptedVideoIds.add(rec.videoId);
        adjustArtistBiasLocked(rec.artist, ACCEPT_BOOST);
        saveLocked();
    }

    public synchronized void recordRejected(SmartRecommendation rec, boolean notThisType) {
        ensureLoaded();
        rejectedVideoIds.add(rec.videoId);
        if (notThisType) {
            adjustArtistBiasLocked(rec.artist, NOT_THIS_TYPE_PENALTY);
            if (!rec.seedArtist.isEmpty() && !rec.seedArtist.equalsIgnoreCase(rec.artist)) {
                adjustArtistBiasLocked(rec.seedArtist, NOT_THIS_TYPE_PENALTY * 0.5);
            }
        }
        saveLocked();
    }

    public synchronized void reset() {
        ensureLoaded();
        rejectedVideoIds.clear();
        acceptedVideoIds.clear();
        artistBias.clear();
        saveLocked();
    }

    private void adjustArtistBiasLocked(@Nullable String artist, double delta) {
        if (artist == null || artist.isBlank()) return;
        String key = normalize(artist);
        double current = artistBias.getOrDefault(key, 0.0);
        double updated = Math.max(MIN_ARTIST_BIAS, Math.min(MAX_ARTIST_BIAS, current + delta));
        artistBias.put(key, updated);
    }

    static String normalize(String text) {
        return text.trim().toLowerCase(Locale.ROOT);
    }

    private void saveLocked() {
        AtomicFile file = feedbackFile();
        if (file == null) return;
        FileOutputStream out = null;
        try {
            JSONObject root = new JSONObject();
            JSONArray rejected = new JSONArray();
            for (String id : rejectedVideoIds) rejected.put(id);
            root.put("rejected", rejected);

            JSONArray accepted = new JSONArray();
            for (String id : acceptedVideoIds) accepted.put(id);
            root.put("accepted", accepted);

            JSONObject biasObj = new JSONObject();
            for (Map.Entry<String, Double> e : artistBias.entrySet()) {
                biasObj.put(e.getKey(), e.getValue());
            }
            root.put("artistBias", biasObj);

            out = file.startWrite();
            out.write(root.toString().getBytes(StandardCharsets.UTF_8));
            file.finishWrite(out);
        } catch (Exception ex) {
            if (out != null) file.failWrite(out);
            Logger.printException(() -> "SmartRecommendationFeedback: save failed", ex);
        }
    }

    @Nullable
    private static AtomicFile feedbackFile() {
        if (Utils.getContext() == null) return null;
        File dir = new File(Utils.getContext().getFilesDir(), DIR_NAME);
        if (!dir.exists() && !dir.mkdirs()) return null;
        return new AtomicFile(new File(dir, FEEDBACK_FILE));
    }
}
