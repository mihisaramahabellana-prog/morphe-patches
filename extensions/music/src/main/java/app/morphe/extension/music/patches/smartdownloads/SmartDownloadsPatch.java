/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5782
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.music.patches.smartdownloads;

import android.media.MediaMetadata;

import androidx.annotation.Nullable;

import java.util.List;

import app.morphe.extension.music.patches.DownloadsPatch;
import app.morphe.extension.music.patches.downloads.InAppDownloadState;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.music.shared.CommandResolvers;
import app.morphe.extension.music.shared.CommandResolvers.CommandResolver;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

@SuppressWarnings("unused")
public final class SmartDownloadsPatch {

    public interface TrackRemover {
        void patch_removeTrack(String videoId, String playlistId);
    }

    private static final String SAVED_VIDEOS_PLAYLIST_ID = "PPSV";

    @Nullable
    private static volatile TrackRemover trackRemover;

    private SmartDownloadsPatch() {}

    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    public static void setTrackRemover(TrackRemover remover) {
        trackRemover = remover;
    }

    public static void onVideoTimeUpdate(long currentPlaybackTimeMs) {
        if (!Settings.SMART_DOWNLOADS.get()) return;
        try {
            SmartDownloadsManager.getInstance().onPlaybackTick(currentPlaybackTimeMs);
        } catch (Exception ex) {
            Logger.printException(() -> "onVideoTimeUpdate failure", ex);
        }
    }

    public static void onSetMetadata(@Nullable MediaMetadata metadata) {
        if (!Settings.SMART_DOWNLOADS.get() || metadata == null) return;
        try {
            SmartDownloadsManager.getInstance().onMetadataUpdated(metadata);
        } catch (Exception ex) {
            Logger.printException(() -> "onSetMetadata failure", ex);
        }
    }

    public static void onLikeClicked(@Nullable String serviceName, @Nullable String videoId) {
        if (!Settings.SMART_DOWNLOADS.get()) return;
        try {
            SmartDownloadsManager.getInstance().onLikeClicked(serviceName, videoId);
        } catch (Exception ex) {
            Logger.printException(() -> "onLikeClicked failure", ex);
        }
    }

    static boolean saveTrack(String videoId) {
        return resolveCommand(DownloadsPatch.saveVideoCommand(videoId), videoId);
    }

    public static boolean savePlaylist(String playlistId) {
        if (playlistId == null || playlistId.isEmpty()) return false;
        String cleanId = playlistId.startsWith("VL") ? playlistId.substring(2) : playlistId;
        return resolveCommand(DownloadsPatch.savePlaylistCommand(cleanId), "playlist:" + cleanId);
    }

    private static boolean resolveCommand(byte[] command, String label) {
        InAppDownloadState.EndpointResolver endpointResolver = InAppDownloadState.getEndpointResolver();
        List<CommandResolver> resolvers = CommandResolvers.getCommandResolvers();
        if (endpointResolver == null && resolvers.isEmpty()) {
            Logger.printDebug(() -> "resolveCommand: no resolvers for " + label);
            return false;
        }

        Utils.runOnMainThreadNowOrLater(() -> {
            try {
                InAppDownloadState.EndpointResolver currentEndpoint = InAppDownloadState.getEndpointResolver();
                if (currentEndpoint != null) {
                    Logger.printDebug(() -> "resolveCommand via EndpointResolver: " + label);
                    currentEndpoint.patch_resolveCommand(command);
                    return;
                }
                for (CommandResolver resolver : resolvers) {
                    Logger.printDebug(() -> "resolveCommand trying CommandResolver "
                            + Integer.toHexString(System.identityHashCode(resolver)) + " for " + label);
                    resolver.patch_resolveCommand(command);
                    if (InAppDownloadState.getEndpointResolver() != null) break;
                }
                if (InAppDownloadState.getEndpointResolver() == null) {
                    Logger.printDebug(() -> "resolveCommand finished without EndpointResolver for " + label);
                }
            } catch (Exception ex) {
                Logger.printException(() -> "resolveCommand failure: " + label, ex);
            }
        });
        return true;
    }

    static boolean canRemoveTracks() {
        return trackRemover != null;
    }

    static void removeTrack(String videoId) {
        TrackRemover remover = trackRemover;
        if (remover == null) {
            Logger.printException(() -> "No download controller to remove: " + videoId);
            return;
        }

        Utils.runOnMainThreadNowOrLater(() -> {
            try {
                remover.patch_removeTrack(videoId, SAVED_VIDEOS_PLAYLIST_ID);
            } catch (Exception ex) {
                Logger.printException(() -> "removeTrack failure: " + videoId, ex);
            }
        });
    }
}
