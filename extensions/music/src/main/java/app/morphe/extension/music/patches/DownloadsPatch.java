/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/1881
 * https://github.com/MorpheApp/morphe-patches/pull/4698
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.music.patches;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.net.Uri;
import android.util.Base64;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.Nullable;

import com.google.protobuf.MessageLite;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

import app.morphe.extension.music.patches.album.AlbumRequests;
import app.morphe.extension.music.patches.components.PlaylistPageFilter;
import app.morphe.extension.music.patches.components.SongMenuFilter;
import app.morphe.extension.music.patches.downloads.InAppDownloadState;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.music.shared.VideoInformation;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.innertube.Offline.OfflineCommand;
import app.morphe.extension.shared.innertube.Offline.OfflineFormatType;
import app.morphe.extension.shared.innertube.Offline.OfflinePlayerResponse;
import app.morphe.extension.shared.innertube.Offline.OfflinePlaylistAction;
import app.morphe.extension.shared.innertube.Offline.OfflinePlaylistEndpoint;
import app.morphe.extension.shared.innertube.Offline.OfflineVideoAction;
import app.morphe.extension.shared.innertube.Offline.OfflineVideoEndpoint;
import app.morphe.extension.shared.innertube.PlayerResponseOuterClass.ThumbnailEntry;
import app.morphe.extension.shared.innertube.PlayerResponseOuterClass.ThumbnailList;
import app.morphe.extension.shared.innertube.PlayerResponseOuterClass.VideoDetails;
import app.morphe.extension.shared.innertube.queue.PlaylistQueueRenderer;
import app.morphe.extension.shared.patches.BaseInAppDownloadsPatch;
import app.morphe.extension.shared.patches.DownloadMode;
import app.morphe.extension.shared.patches.ExportVideoDownloader;
import app.morphe.extension.shared.patches.components.ByteArrayFilterGroup;
import app.morphe.extension.shared.patches.components.ContextInterface;
import app.morphe.extension.shared.settings.preference.ExternalDownloaderPreference;

@SuppressWarnings("unused")
public final class DownloadsPatch extends BaseInAppDownloadsPatch {

    private static final String ELEMENTS_SENDER_VIEW =
            "com.google.android.libraries.youtube.rendering.elements.sender_view";
    private static final int IGNORE_DOUBLE_CLICK_DURATION_MS = 1000;
    private static final byte[] EMPTY_COMMAND = new byte[0];

    private static volatile String downloadButtonLabel = "";

    private static final int UPSELL_PARAMETERS_VIDEO_ID = 4;
    private static final int UPSELL_PARAMETERS_PLAYLIST = 5;
    private static final int UPSELL_PLAYLIST_ITEM = 10;
    private static final int UPSELL_PLAYLIST_ID = 3;
    private static final long SONG_DETAILS_TIMEOUT_MILLISECONDS = 5 * 1000;

    @Nullable
    public static byte[] replaceDeclinedOfflinePlayerResponse(@Nullable Object playerResponse,
                                                               boolean saveStoryboards) {
        byte[] response = BaseInAppDownloadsPatch.replaceDeclinedOfflinePlayerResponse(
                playerResponse, saveStoryboards);
        return response == null ? null : withSongDetails(response);
    }

    private static byte[] withSongDetails(byte[] response) {
        try {
            OfflinePlayerResponse playerResponse = OfflinePlayerResponse.parseFrom(response);
            VideoDetails details = playerResponse.getVideoDetails();
            String videoId = details.getVideoId();
            if (videoId.isEmpty()) return response;

            byte[] entry = AlbumRequests.getSongs(List.of(videoId), SONG_DETAILS_TIMEOUT_MILLISECONDS).get(videoId);
            if (entry == null) {
                Logger.printDebug(() -> "No queue entry for the video details of: " + videoId);
                return response;
            }

            PlaylistQueueRenderer.Video song = PlaylistQueueRenderer.Video.parseFrom(entry);
            VideoDetails.Builder builder = details.toBuilder();

            String title = AlbumRequests.songTitle(song);
            if (!title.isEmpty()) builder.setTitle(title);

            String artist = AlbumRequests.songArtist(song);
            if (!artist.isEmpty()) builder.setOwnerChannelName(artist);

            if (song.getThumbnails().getImagesCount() > 0) {
                ThumbnailList.Builder thumbnails = ThumbnailList.newBuilder();
                for (PlaylistQueueRenderer.Thumbnail image : song.getThumbnails().getImagesList()) {
                    thumbnails.addThumbnails(ThumbnailEntry.newBuilder()
                            .setUrl(image.getUrl())
                            .setWidth(image.getWidth())
                            .setHeight(image.getHeight()));
                }
                builder.setThumbnail(thumbnails);
            }

            final int musicVideoType = song.getNavigationEndpoint().getWatchEndpoint()
                    .getMusicSupportedConfigs().getMusicConfig().getMusicVideoType();
            if (musicVideoType != 0) builder.setMusicVideoType(musicVideoType);

            Logger.printDebug(() -> "Saving the video details of the queue entry of: " + videoId
                    + " title: " + title + " artist: " + artist + " music video type: " + musicVideoType);
            return playerResponse.toBuilder().setVideoDetails(builder).build().toByteArray();
        } catch (Exception ex) {
            Logger.printException(() -> "withSongDetails failure", ex);
            return response;
        }
    }

    public static final Pattern PLAYLIST_ID = Pattern.compile(
            "(VL)?(LM|PL(?:[A-Za-z0-9_-]{11}|[A-Za-z0-9_-]{16,})"
                    + "|OLAK5uy_[A-Za-z0-9_-]{11,}|RD[A-Za-z0-9_-]{10,})|MPRE[A-Za-z0-9_-]{8,}");

    private static volatile long lastFlyoutDownloadTime;
    private static volatile long lastPlaylistDownloadTime;
    private static volatile long lastMainPlayerDownloadTime;

    private static final ByteArrayFilterGroup PREMIUM_UPSELL_COMMAND =
            new ByteArrayFilterGroup(null, "premium_upsell");
    private static final ByteArrayFilterGroup MENU_COMMAND =
            new ByteArrayFilterGroup(null, "panel_header.", "tile_button_carousel.");

    public static CharSequence onLithoTextLoaded(ContextInterface conversionContext, CharSequence original) {
        try {
            if (Utils.isEmpty(original)) return original;

            StringBuilder path = conversionContext.patch_getPathBuilder();
            if (isFlyoutMenuOverridden()
                    && downloadButtonLabel.isEmpty()
                    && Utils.contains(path, "music_download_button.")) {
                downloadButtonLabel = original.toString();
                Logger.printDebug(() -> "Found download button label: " + downloadButtonLabel);
            }
            if (InAppDownloadState.isMenuSyncEnabled() && InAppDownloadState.isLithoMenuPath(path)) {
                return InAppDownloadState.onLithoMenuTextLoaded(original, downloadButtonLabel);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onLithoTextLoaded failure", ex);
        }
        return original;
    }

    @SuppressWarnings("BooleanMethodIsAlwaysInverted")
    private static boolean isActionButtonOverridden() {
        return Settings.DOWNLOAD_MODE.get() != DownloadMode.DEFAULT;
    }

    public static boolean isFlyoutMenuOverridden() {
        return Settings.DOWNLOAD_MODE.get() != DownloadMode.DEFAULT
                || Settings.EXTERNAL_DOWNLOADER_MENU.get();
    }

    private static boolean isExportDownloadMode() {
        return Settings.DOWNLOAD_MODE.get() == DownloadMode.EXPORT;
    }

    private static boolean flyoutMenuUsesExternalDownloader() {
        return Settings.DOWNLOAD_MODE.get() == DownloadMode.EXTERNAL
                || Settings.EXTERNAL_DOWNLOADER_MENU.get();
    }

    private static boolean useExternalDownloader(boolean insideDialog) {
        return insideDialog
                ? flyoutMenuUsesExternalDownloader()
                : Settings.DOWNLOAD_MODE.get() == DownloadMode.EXTERNAL;
    }

    private static final OfflineFormatType[] FORMAT_TYPES = {
            OfflineFormatType.OFFLINE_FORMAT_TYPE_AUDIO_ONLY,
            OfflineFormatType.OFFLINE_FORMAT_TYPE_SD,
            OfflineFormatType.OFFLINE_FORMAT_TYPE_SD_480,
            OfflineFormatType.OFFLINE_FORMAT_TYPE_HD,
            OfflineFormatType.OFFLINE_FORMAT_TYPE_HD_1080,
            OfflineFormatType.OFFLINE_FORMAT_TYPE_HD_1440,
            OfflineFormatType.OFFLINE_FORMAT_TYPE_HD_2160,
    };

    public static List<?> getDownloadQualityFormatTypes(List<?> formatTypes) {
        try {
            if (!isInAppDownloadMode() || formatTypes.isEmpty()) return formatTypes;
            if (!(formatTypes.get(0) instanceof Enum<?> type)) {
                Logger.printException(() -> "Unknown format type: " + formatTypes.get(0));
                return formatTypes;
            }
            return appFormatTypes(type, FORMAT_TYPES);
        } catch (Exception ex) {
            Logger.printException(() -> "getDownloadQualityFormatTypes failure", ex);
            return formatTypes;
        }
    }

    @Nullable
    public static FormatStreamInterface selectDownloadVideoStream(@Nullable FormatStreamInterface stream, int quality,
                                                                  StreamingDataInterface streamingData,
                                                                  boolean audioOnly) {
        return audioOnly ? stream : selectDownloadVideoStream(stream, quality, streamingData);
    }

    @Nullable
    public static byte[] replaceOfflineUpsell(@Nullable MessageLite command, @Nullable Object response) {
        if (Settings.EXTERNAL_DOWNLOADER_MENU.get()) return null;
        return BaseInAppDownloadsPatch.replaceOfflineUpsell(command, response);
    }

    @Nullable
    public static byte[] replaceDownloadCommand(@Nullable MessageLite command, @Nullable Map<Object, Object> map) {
        try {
            if (!isFlyoutMenuOverridden() || command == null) return null;

            byte[] commandBytes = command.toByteArray();
            if (commandBytes.length == 0) return null;

            final boolean insideDialog = map != null && isViewInsideDialog(map.get(ELEMENTS_SENDER_VIEW));
            OfflineCommand offlineCommand = OfflineCommand.parseFrom(commandBytes);

            final boolean hasUpsell = PREMIUM_UPSELL_COMMAND.check(commandBytes).isFiltered();
            final boolean syncMenu = InAppDownloadState.isMenuSyncEnabled();
            final boolean opensMenu = (hasUpsell || syncMenu) && MENU_COMMAND.check(commandBytes).isFiltered();
            final boolean premiumUpsell = hasUpsell && !opensMenu && !offlineCommand.hasCommandExecutorContainer();

            if (syncMenu && opensMenu) SongMenuFilter.readMenuDownloadState(commandBytes);

            if (insideDialog && premiumUpsell) {
                String videoId = SongMenuFilter.getMenuVideoId();
                if (videoId != null && !videoId.isEmpty()) return menuVideoDownload(videoId);

                String playlistId = PlaylistPageFilter.getMenuPlaylistId();
                if (playlistId == null || playlistId.isEmpty()) playlistId = PlaylistPageFilter.getPagePlaylistId();
                return playlistDownload(playlistId, true);
            }

            if (!insideDialog && isPlayerDownloadButton(map)) {
                if (!isActionButtonOverridden()) return null;
                String videoId = VideoInformation.getVideoId();
                if (videoId.isEmpty()) return null;

                final long now = System.currentTimeMillis();
                if (now - lastMainPlayerDownloadTime < IGNORE_DOUBLE_CLICK_DURATION_MS) return EMPTY_COMMAND;
                lastMainPlayerDownloadTime = now;

                return videoDownload(videoId, useExternalDownloader(false));
            }

            if (!insideDialog && premiumUpsell
                    && map != null
                    && map.get(ELEMENTS_SENDER_VIEW) instanceof View senderView
                    && !isViewInsideActionBar(senderView)) {
                return playlistDownload(PlaylistPageFilter.getPagePlaylistId(), false);
            }

            if (offlineCommand.hasOfflineUpsellEndpoint()) {
                String value = offlineCommand.getOfflineUpsellEndpoint().getVideoId();
                if (value.isEmpty()) return null;
                if (VideoInformation.isVideoId(value)) {
                    return insideDialog ? menuVideoDownload(value) : videoDownload(value, useExternalDownloader(false));
                }

                ProtoMessage parameters = new ProtoMessage(Base64.decode(Uri.decode(value), Base64.URL_SAFE));
                String videoId = getOfflineUpsellVideoId(parameters);
                if (videoId != null) {
                    return insideDialog ? menuVideoDownload(videoId) : videoDownload(videoId, useExternalDownloader(false));
                }

                String playlistId = parameters.messagePath(UPSELL_PARAMETERS_PLAYLIST, UPSELL_PLAYLIST_ITEM)
                        .stringField(UPSELL_PLAYLIST_ID);
                if (!PLAYLIST_ID.matcher(playlistId).matches()) {
                    playlistId = insideDialog ? PlaylistPageFilter.getMenuPlaylistId() : PlaylistPageFilter.getPagePlaylistId();
                }
                return playlistDownload(playlistId, insideDialog);
            }

            if (offlineCommand.hasOfflineVideoEndpoint()) {
                OfflineVideoEndpoint endpoint = offlineCommand.getOfflineVideoEndpoint();
                String videoId = endpoint.getVideoId();
                if (endpoint.getAction() == OfflineVideoAction.OFFLINE_VIDEO_ACTION_ADD
                        && VideoInformation.isVideoId(videoId)) {
                    if (useExternalDownloader(insideDialog)) return videoDownload(videoId, true);
                    if (isExportDownloadMode()) return videoDownload(videoId, false);
                    if (map != null && map.get(ELEMENTS_SENDER_VIEW) instanceof View) {
                        InAppDownloadState.onDownloadTapped(videoId);
                    }
                }
                return null;
            }

            if (offlineCommand.hasOfflinePlaylistEndpoint()) {
                OfflinePlaylistEndpoint endpoint = offlineCommand.getOfflinePlaylistEndpoint();
                String playlistId = endpoint.getPlaylistId();
                if (endpoint.getAction() == OfflinePlaylistAction.OFFLINE_PLAYLIST_ACTION_ADD
                        && useExternalDownloader(insideDialog)) {
                    return playlistDownload(playlistId, insideDialog);
                }
                return null;
            }
        } catch (Exception ex) {
            Logger.printException(() -> "replaceDownloadCommand failure", ex);
        }
        return null;
    }

    @Nullable
    private static byte[] menuVideoDownload(String videoId) {
        final long now = System.currentTimeMillis();
        if (now - lastFlyoutDownloadTime < IGNORE_DOUBLE_CLICK_DURATION_MS) return EMPTY_COMMAND;
        lastFlyoutDownloadTime = now;

        Logger.printDebug(() -> "Menu download of " + videoId);
        return videoDownload(videoId, flyoutMenuUsesExternalDownloader());
    }

    @Nullable
    private static byte[] videoDownload(String videoId, boolean externalDownloader) {
        if (externalDownloader) {
            Utils.runOnMainThreadNowOrLater(() -> ExternalDownloaderPreference.launchExternalDownloader(
                    videoId, Utils.getActivity(), "https://music.youtube.com/watch?v=" + videoId));
            return EMPTY_COMMAND;
        }
        if (isExportDownloadMode()) {
            Utils.runOnMainThreadNowOrLater(() -> ExportVideoDownloader.download(videoId));
            return EMPTY_COMMAND;
        }
        if (isInAppDownloadMode()) {
            InAppDownloadState.onDownloadTapped(videoId);
            return saveVideoCommand(videoId);
        }
        return null;
    }

    public static byte[] saveVideoCommand(String videoId) {
        return saveVideoCommand(videoId, List.of()).toByteArray();
    }

    /**
     * @return A command of the offline playlist endpoint that saves the playlist or album.
     */
    public static byte[] savePlaylistCommand(String playlistId) {
        return savePlaylistCommand(playlistId, List.of()).toByteArray();
    }

    @Nullable
    private static byte[] playlistDownload(@Nullable String playlistId, boolean insideDialog) {
        if (playlistId == null || !PLAYLIST_ID.matcher(playlistId).matches()) return null;
        if (!insideDialog && !isActionButtonOverridden()) return null;

        final long now = System.currentTimeMillis();
        if (now - lastPlaylistDownloadTime < IGNORE_DOUBLE_CLICK_DURATION_MS) return EMPTY_COMMAND;
        lastPlaylistDownloadTime = now;

        Logger.printDebug(() -> "Playlist download of " + playlistId);
        if (useExternalDownloader(insideDialog)) {
            Utils.runOnMainThreadNowOrLater(() -> ExternalDownloaderPreference.launchExternalDownloader(
                    playlistId, Utils.getActivity(), playlistUrl(playlistId)));
            return EMPTY_COMMAND;
        }
        if (isInAppDownloadMode()) return savePlaylistCommand(playlistId, List.of()).toByteArray();
        if (isExportDownloadMode()) {
            Utils.showToastShort(str("morphe_export_video_download_playlist_unsupported"));
            return EMPTY_COMMAND;
        }
        return null;
    }

    private static String playlistUrl(String playlistId) {
        if (playlistId.startsWith("MPRE")) return "https://music.youtube.com/browse/" + playlistId;
        return "https://music.youtube.com/playlist?list=" + playlistId.replaceFirst("^VL", "");
    }

    @Nullable
    private static String getOfflineUpsellVideoId(ProtoMessage parameters) {
        try {
            String videoId = parameters.stringField(UPSELL_PARAMETERS_VIDEO_ID);
            return VideoInformation.isVideoId(videoId) ? videoId : null;
        } catch (IllegalArgumentException ex) {
            Logger.printDebug(() -> "Offline upsell parameters are not those of a song", ex);
            return null;
        }
    }

    private static boolean isViewInsideDialog(@Nullable Object viewObj) {
        if (viewObj instanceof View view) {
            View buttonRoot = view.getRootView();
            Activity activity = Utils.getActivity();
            if (activity != null) return buttonRoot != activity.getWindow().getDecorView();
        }
        return false;
    }

    private static boolean isPlayerDownloadButton(@Nullable Map<Object, Object> map) {
        if (map == null || downloadButtonLabel.isEmpty()
                || !(map.get(ELEMENTS_SENDER_VIEW) instanceof ViewGroup senderViewGroup)) {
            return false;
        }
        CharSequence description = senderViewGroup.getContentDescription();
        if (Utils.isEmpty(description)) return false;

        String value = description.toString().toLowerCase(Locale.ROOT);
        String label = downloadButtonLabel.toLowerCase(Locale.ROOT);
        if (!value.contains(label) && !label.contains(value)) return false;

        return isViewInsideActionBar(senderViewGroup);
    }

    private static boolean isViewInsideActionBar(View view) {
        int actionBarId = ResourceUtils.getIdIdentifier("video_action_bar");
        while (view.getParent() instanceof View parent) {
            if (parent.getId() == actionBarId) return true;
            view = parent;
        }
        return false;
    }
}
