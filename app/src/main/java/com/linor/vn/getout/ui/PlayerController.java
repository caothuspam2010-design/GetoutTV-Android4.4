package com.linor.vn.getout.ui;

import android.app.Activity;
import android.content.DialogInterface;
import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.util.Log;
import android.view.KeyEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ProgressBar;
import android.widget.RelativeLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;
import com.google.android.exoplayer2.C;
import com.google.android.exoplayer2.DefaultLoadControl;
import com.google.android.exoplayer2.DefaultRenderersFactory;
import com.google.android.exoplayer2.ExoPlayer;
import com.google.android.exoplayer2.Format;
import com.google.android.exoplayer2.MediaItem;
import com.google.android.exoplayer2.PlaybackException;
import com.google.android.exoplayer2.Player;
import com.google.android.exoplayer2.TracksInfo;
import com.google.android.exoplayer2.audio.AudioAttributes;
import com.google.android.exoplayer2.ext.okhttp.OkHttpDataSource;
import com.google.android.exoplayer2.source.MediaSource;
import com.google.android.exoplayer2.source.ProgressiveMediaSource;
import com.google.android.exoplayer2.source.TrackGroup;
import com.google.android.exoplayer2.source.hls.HlsMediaSource;
import com.google.android.exoplayer2.trackselection.DefaultTrackSelector;
import com.google.android.exoplayer2.ui.AspectRatioFrameLayout;
import com.google.android.exoplayer2.ui.PlayerView;
import com.google.android.exoplayer2.upstream.DataSource;
import com.google.android.exoplayer2.upstream.HttpDataSource;
import com.google.android.exoplayer2.util.MimeTypes;
import com.google.android.exoplayer2.video.VideoSize;
import com.linor.vn.getout.R;
import com.linor.vn.getout.model.MatchItem;
import com.linor.vn.getout.model.StreamSource;
import com.linor.vn.getout.network.ApiClient;
import com.linor.vn.getout.network.FootballManager;
import com.linor.vn.getout.util.AppPreferences;
import com.linor.vn.getout.util.BadStreamTracker;
import com.linor.vn.getout.util.FavoritesManager;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Player Pro controller: ExoPlayer 2.17.1 + FFmpeg Audio + H.265/HEVC guard + Smart Failover
 * + Aspect Ratio (Fit/Fill/Zoom) + Quality Selector + Quick Match Drawer.
 */
public final class PlayerController {
    private static final String TAG = "GetoutPlayer";
    private static final int MAX_AUTO_RETRY = 2;
    private static final String UA_CHROME = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36";

    public interface Host {
        List<MatchItem> getPlayableList();
        void onPlayerOpened();
        void onPlayerClosed();
    }

    private final Activity activity;
    private final Host host;
    private final Handler mainHandler;
    private final AppPreferences prefs;

    // Player Views
    private final FrameLayout playerContainer;
    private final PlayerView playerView;
    private final View playerBufferingBox;
    private final ProgressBar playerBuffering;
    private final TextView tvBufferingStatus;
    private final TextView tvPlayerError;
    private final RelativeLayout playerOverlay;
    private final TextView tvOsdTitle;
    private final TextView tvOsdSubtitle;
    private final TextView tvOsdAspect;
    private final TextView tvOsdQuality;
    private final TextView tvOsdClock;
    private final TextView tvOsdLive;

    // Quick Match Drawer Views
    private final View playerQuickDrawer;
    private final TextView tvQuickDrawerTitle;
    private final RecyclerView rvQuickMatches;
    private final QuickMatchAdapter quickMatchAdapter;
    private final LinearLayoutManager quickLayoutManager;

    // ExoPlayer & state
    private ExoPlayer player;
    private DefaultTrackSelector trackSelector;
    private MatchItem currentPlayingItem;
    private int currentPlayIndex = -1;
    private final List<StreamSource> activeStreamSources = new ArrayList<>();
    private int currentSourceIndex = 0;
    private int autoRetryCount = 0;
    private int streamFallbackStep = 0;
    private boolean wasPlayingBeforeStop = false;
    private boolean isHevcHardwareSupported = false;
    private boolean videoFrameRendered = false;
    private boolean handledUnsupportedCodecThisSource = false;
    private boolean okLongPressTriggered = false;

    private final Runnable hideOsdRunnable = new Runnable() {
        @Override
        public void run() {
            if (playerOverlay != null) {
                playerOverlay.setVisibility(View.GONE);
            }
        }
    };

    private final Runnable playerAutoRetryRunnable = new Runnable() {
        @Override
        public void run() {
            if (!activity.isFinishing() && isOpen() && !activeStreamSources.isEmpty()) {
                playStreamSource(currentSourceIndex);
            }
        }
    };

    private final Runnable videoCodecWatchdogRunnable = new Runnable() {
        @Override
        public void run() {
            if (player == null || !isOpen()) return;
            if (player.getPlaybackState() == Player.STATE_READY
                    && player.isPlaying()
                    && !videoFrameRendered
                    && !handledUnsupportedCodecThisSource) {
                Format videoFmt = player.getVideoFormat();
                if (videoFmt != null && MimeTypes.VIDEO_H265.equalsIgnoreCase(videoFmt.sampleMimeType)) {
                    handleUnsupportedVideoCodec("H.265 (HEVC)");
                } else {
                    String unsupported = hasUnsupportedVideoTrack(player.getCurrentTracksInfo());
                    if (unsupported != null) {
                        handleUnsupportedVideoCodec(unsupported);
                    }
                }
            }
        }
    };

    public PlayerController(@NonNull Activity activity, @NonNull Handler mainHandler, @NonNull Host host) {
        this.activity = activity;
        this.mainHandler = mainHandler;
        this.host = host;
        this.prefs = AppPreferences.getInstance(activity);

        this.playerContainer = (FrameLayout) activity.findViewById(R.id.playerContainer);
        this.playerView = (PlayerView) activity.findViewById(R.id.playerView);
        this.playerBufferingBox = activity.findViewById(R.id.playerBufferingBox);
        this.playerBuffering = (ProgressBar) activity.findViewById(R.id.playerBuffering);
        this.tvBufferingStatus = (TextView) activity.findViewById(R.id.tvBufferingStatus);
        this.tvPlayerError = (TextView) activity.findViewById(R.id.tvPlayerError);
        this.playerOverlay = (RelativeLayout) activity.findViewById(R.id.playerOverlay);
        this.tvOsdTitle = (TextView) activity.findViewById(R.id.tvOsdTitle);
        this.tvOsdSubtitle = (TextView) activity.findViewById(R.id.tvOsdSubtitle);
        this.tvOsdAspect = (TextView) activity.findViewById(R.id.tvOsdAspect);
        this.tvOsdQuality = (TextView) activity.findViewById(R.id.tvOsdQuality);
        this.tvOsdClock = (TextView) activity.findViewById(R.id.tvOsdClock);
        this.tvOsdLive = (TextView) activity.findViewById(R.id.tvOsdLive);

        this.playerQuickDrawer = activity.findViewById(R.id.playerQuickDrawer);
        this.tvQuickDrawerTitle = (TextView) activity.findViewById(R.id.tvQuickDrawerTitle);
        this.rvQuickMatches = (RecyclerView) activity.findViewById(R.id.rvQuickMatches);
        this.quickLayoutManager = new LinearLayoutManager(activity, LinearLayoutManager.VERTICAL, false);
        this.rvQuickMatches.setLayoutManager(quickLayoutManager);
        this.quickMatchAdapter = new QuickMatchAdapter(new QuickMatchAdapter.OnQuickMatchSelectedListener() {
            @Override
            public void onQuickMatchSelected(MatchItem item) {
                hideQuickMatchDrawer();
                playItem(item);
            }
        });
        this.rvQuickMatches.setAdapter(quickMatchAdapter);

        initPlayer();
        applyResizeMode(prefs.getResizeMode());
    }

    public boolean isOpen() {
        return playerContainer != null && playerContainer.getVisibility() == View.VISIBLE;
    }

    public boolean isQuickDrawerOpen() {
        return playerQuickDrawer != null && playerQuickDrawer.getVisibility() == View.VISIBLE;
    }

    public boolean isHevcHardwareSupported() {
        return isHevcHardwareSupported;
    }

    public void updateClockText(String nowText) {
        if (tvOsdClock != null) {
            tvOsdClock.setText(nowText);
        }
    }

    public void applyPreferredMaxHeight(int maxHeight) {
        prefs.setPreferredMaxHeight(maxHeight);
        if (trackSelector != null) {
            DefaultTrackSelector.ParametersBuilder b = trackSelector.buildUponParameters()
                    .setAllowVideoNonSeamlessAdaptiveness(true)
                    .setExceedVideoConstraintsIfNecessary(true)
                    .setExceedRendererCapabilitiesIfNecessary(true)
                    .setTunnelingEnabled(false);
            if (maxHeight > 0) {
                int maxWidth = (int) Math.round(maxHeight * 16.0 / 9.0);
                b.setMaxVideoSize(maxWidth, maxHeight);
            } else {
                b.clearVideoSizeConstraints();
            }
            trackSelector.setParameters(b);
        }
    }

    public void applyResizeMode(int mode) {
        prefs.setResizeMode(mode);
        if (playerView != null) {
            if (mode == AppPreferences.RESIZE_FILL) {
                playerView.setResizeMode(AspectRatioFrameLayout.RESIZE_MODE_FILL);
            } else if (mode == AppPreferences.RESIZE_ZOOM) {
                playerView.setResizeMode(AspectRatioFrameLayout.RESIZE_MODE_ZOOM);
            } else {
                playerView.setResizeMode(AspectRatioFrameLayout.RESIZE_MODE_FIT);
            }
        }
        if (tvOsdAspect != null) {
            tvOsdAspect.setText(AppPreferences.getResizeModeShortTag(mode));
        }
    }

    private void initPlayer() {
        if (player != null) return;

        isHevcHardwareSupported = detectHevcDecoderSupport();

        DefaultRenderersFactory renderersFactory = new DefaultRenderersFactory(activity)
                .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
                .setEnableDecoderFallback(true);

        trackSelector = new DefaultTrackSelector(activity);
        applyPreferredMaxHeight(prefs.getPreferredMaxHeight());

        // Strictly bounded fast-start buffer for 1GB RAM Android 4.4 TV boxes (max 8 MB)
        DefaultLoadControl loadControl = new DefaultLoadControl.Builder()
                .setBufferDurationsMs(2000, 10000, 500, 1500)
                .setTargetBufferBytes(8 * 1024 * 1024)
                .setPrioritizeTimeOverSizeThresholds(false)
                .build();

        player = new ExoPlayer.Builder(activity, renderersFactory)
                .setTrackSelector(trackSelector)
                .setLoadControl(loadControl)
                .build();

        AudioAttributes audioAttributes = new AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.CONTENT_TYPE_MOVIE)
                .build();
        player.setAudioAttributes(audioAttributes, true);

        player.addListener(new Player.Listener() {
            @Override
            public void onPlaybackStateChanged(int playbackState) {
                if (playbackState == Player.STATE_BUFFERING) {
                    mainHandler.removeCallbacks(videoCodecWatchdogRunnable);
                    showPlayerBuffering(true, "Đang tải luồng...");
                    tvPlayerError.setVisibility(View.GONE);
                } else if (playbackState == Player.STATE_READY) {
                    autoRetryCount = 0;
                    showPlayerBuffering(false, null);
                    tvPlayerError.setVisibility(View.GONE);
                    if (currentSourceIndex < activeStreamSources.size()) {
                        BadStreamTracker.getInstance().markSucceeded(activeStreamSources.get(currentSourceIndex).getUrl());
                    }
                    if (!videoFrameRendered && !handledUnsupportedCodecThisSource) {
                        mainHandler.removeCallbacks(videoCodecWatchdogRunnable);
                        mainHandler.postDelayed(videoCodecWatchdogRunnable, 8000);
                    }
                } else if (playbackState == Player.STATE_ENDED || playbackState == Player.STATE_IDLE) {
                    mainHandler.removeCallbacks(videoCodecWatchdogRunnable);
                    showPlayerBuffering(false, null);
                }
            }

            @Override
            public void onRenderedFirstFrame() {
                videoFrameRendered = true;
                mainHandler.removeCallbacks(videoCodecWatchdogRunnable);
            }

            @Override
            public void onVideoSizeChanged(VideoSize videoSize) {
                if (videoSize != null && videoSize.width > 0 && videoSize.height > 0) {
                    videoFrameRendered = true;
                    mainHandler.removeCallbacks(videoCodecWatchdogRunnable);
                    updateOsdQualityBadge(videoSize.width, videoSize.height);
                }
            }

            @Override
            public void onTracksInfoChanged(TracksInfo tracksInfo) {
                if (!isOpen() || handledUnsupportedCodecThisSource) return;
                String unsupportedCodec = hasUnsupportedVideoTrack(tracksInfo);
                if (unsupportedCodec != null) {
                    handleUnsupportedVideoCodec(unsupportedCodec);
                }
            }

            @Override
            public void onPlayerError(PlaybackException error) {
                mainHandler.removeCallbacks(videoCodecWatchdogRunnable);
                Log.e(TAG, "ExoPlayer error: " + error.getMessage(), error);
                handlePlaybackError(error);
            }
        });

        playerView.setPlayer(player);
    }

    public void playItem(final MatchItem item) {
        if (item == null) return;
        mainHandler.removeCallbacks(playerAutoRetryRunnable);
        mainHandler.removeCallbacks(videoCodecWatchdogRunnable);
        hideQuickMatchDrawer();

        currentPlayingItem = item;
        currentPlayIndex = findPlayIndex(item);
        autoRetryCount = 0;
        currentSourceIndex = 0;
        streamFallbackStep = 0;
        activeStreamSources.clear();

        // Persist in Recent History
        prefs.addRecentMatch(item);

        if (tvOsdQuality != null) {
            tvOsdQuality.setVisibility(View.GONE);
        }

        // Free browse bitmap memory & hide browse UI for 1GB RAM Android 4.4 boxes
        try {
            Glide.get(activity).clearMemory();
        } catch (Throwable ignored) {
        }
        host.onPlayerOpened();
        playerContainer.setVisibility(View.VISIBLE);
        playerContainer.requestFocus();
        tvPlayerError.setVisibility(View.GONE);
        showPlayerBuffering(true, "Đang kết nối luồng...");
        showOsd(item.getTitle(), item.isLive());

        if (item.getStreamUrl() != null && !item.getStreamUrl().isEmpty()) {
            List<StreamSource> ordered = orderWithSmartFailover(item);
            activeStreamSources.addAll(ordered);
            playStreamSource(0);
        } else {
            FootballManager.getInstance().resolveItemStreams(item,
                    new FootballManager.OnStreamSourcesResolvedListener() {
                        @Override
                        public void onSourcesResolved(List<StreamSource> sources) {
                            if (currentPlayingItem != item || !isOpen()) return;
                            activeStreamSources.clear();
                            activeStreamSources.addAll(sources);
                            if (!sources.isEmpty()) {
                                item.setStreamUrl(sources.get(0).getUrl());
                                playStreamSource(0);
                            }
                        }

                        @Override
                        public void onError(String message) {
                            if (currentPlayingItem != item) return;
                            showPlayerBuffering(false, null);
                            tvPlayerError.setText("Lỗi: " + message);
                            tvPlayerError.setVisibility(View.VISIBLE);
                        }
                    });
        }
    }

    /**
     * Smart Failover ordering: puts healthy URLs ahead of URLs that failed within the last 5 minutes.
     */
    private List<StreamSource> orderWithSmartFailover(MatchItem item) {
        List<StreamSource> healthy = new ArrayList<>();
        List<StreamSource> recentlyBad = new ArrayList<>();
        List<StreamSource> raw = item.getStreamSources();
        if (raw == null || raw.isEmpty()) {
            healthy.add(new StreamSource("Server 1 • Mặc định", item.getStreamUrl(), item.getRoomNum(),
                    item.getReferer(), item.getUserAgent()));
            return healthy;
        }
        BadStreamTracker tracker = BadStreamTracker.getInstance();
        for (StreamSource src : raw) {
            if (tracker.isRecentlyFailed(src.getUrl())) {
                recentlyBad.add(src);
            } else {
                healthy.add(src);
            }
        }
        healthy.addAll(recentlyBad);
        return healthy;
    }

    private void playStreamSource(int index) {
        if (index < 0 || index >= activeStreamSources.size()) return;
        currentSourceIndex = index;
        streamFallbackStep = 0;
        videoFrameRendered = false;
        handledUnsupportedCodecThisSource = false;
        mainHandler.removeCallbacks(videoCodecWatchdogRunnable);
        mainHandler.removeCallbacks(playerAutoRetryRunnable);

        if (tvOsdQuality != null) {
            tvOsdQuality.setVisibility(View.GONE);
        }

        StreamSource source = activeStreamSources.get(index);
        tvPlayerError.setVisibility(View.GONE);
        showPlayerBuffering(true, "Đang tải " + source.getLabel() + "...");

        if (source.getUrl() != null && !source.getUrl().isEmpty()) {
            if (currentPlayingItem != null) {
                showOsd(currentPlayingItem.getTitle(), currentPlayingItem.isLive());
            }
            startStreamPlayback(source.getUrl(), source.getReferer(), source.getUserAgent(), false);
        }
    }

    private void startStreamPlayback(String playUrl, String referer, String userAgent, boolean useFallbackClient) {
        if (player == null) {
            initPlayer();
        }
        if (playerView.getPlayer() != player) {
            playerView.setPlayer(player);
        }
        playerView.onResume();

        try {
            String ua = (userAgent != null && !userAgent.trim().isEmpty()) ? userAgent.trim() : UA_CHROME;
            Map<String, String> props = new HashMap<>();
            if (referer != null && !referer.isEmpty()) {
                props.put("Referer", referer);
                String origin = referer;
                int thirdSlash = origin.indexOf('/', 8);
                if (thirdSlash > 0) {
                    origin = origin.substring(0, thirdSlash);
                }
                props.put("Origin", origin);
            }

            OkHttpDataSource.Factory okFactory = new OkHttpDataSource.Factory(
                    useFallbackClient ? ApiClient.getFallbackOkHttpClient() : ApiClient.getOkHttpClient())
                    .setUserAgent(ua);
            if (!props.isEmpty()) {
                okFactory.setDefaultRequestProperties(props);
            }
            DataSource.Factory dataSourceFactory = okFactory;

            MediaItem.Builder mediaItemBuilder = new MediaItem.Builder().setUri(Uri.parse(playUrl));
            MediaSource mediaSource;
            String lower = playUrl.toLowerCase(Locale.ROOT);
            if (lower.contains(".m3u8") || lower.contains("m3u8")) {
                mediaItemBuilder.setMimeType(MimeTypes.APPLICATION_M3U8);
                mediaSource = new HlsMediaSource.Factory(dataSourceFactory)
                        .setAllowChunklessPreparation(true)
                        .createMediaSource(mediaItemBuilder.build());
            } else {
                mediaSource = new ProgressiveMediaSource.Factory(dataSourceFactory)
                        .createMediaSource(mediaItemBuilder.build());
            }

            player.setMediaSource(mediaSource);
            player.prepare();
            player.setPlayWhenReady(true);
        } catch (Exception e) {
            Log.e(TAG, "Failed to start stream", e);
            showPlayerBuffering(false, null);
            tvPlayerError.setText("Lỗi phát video: " + e.getMessage());
            tvPlayerError.setVisibility(View.VISIBLE);
        }
    }

    private void handlePlaybackError(PlaybackException error) {
        if (!isOpen()) return;

        // 0. Recover immediately from BehindLiveWindowException on live HLS
        if (error != null && error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
            if (player != null) {
                player.seekToDefaultPosition();
                player.prepare();
                player.setPlayWhenReady(true);
            }
            return;
        }

        // 0b. Network fallback chain (SmartDNS + Conscrypt TLS preserved)
        boolean isUnknownHost = hasCause(error, java.net.UnknownHostException.class);
        boolean isBadHttpStatus = hasCause(error, HttpDataSource.InvalidResponseCodeException.class);
        if (!isUnknownHost && !isBadHttpStatus && currentSourceIndex < activeStreamSources.size() && error != null
                && (error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED
                || error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT
                || error.errorCode == PlaybackException.ERROR_CODE_IO_UNSPECIFIED)) {
            StreamSource cur = activeStreamSources.get(currentSourceIndex);
            if (streamFallbackStep == 0) {
                streamFallbackStep = 1;
                showPlayerBuffering(true, "Thử kết nối trực tiếp HTTP/1.1...");
                startStreamPlayback(cur.getUrl(), cur.getReferer(), cur.getUserAgent(), true);
                return;
            }
            String curUrl = cur.getUrl();
            if (streamFallbackStep == 1 && curUrl != null && curUrl.startsWith("https://")) {
                streamFallbackStep = 2;
                showPlayerBuffering(true, "Thử kết nối dự phòng HTTP...");
                String httpUrl = "http://" + curUrl.substring("https://".length());
                startStreamPlayback(httpUrl, cur.getReferer(), cur.getUserAgent(), true);
                return;
            }
        }
        streamFallbackStep = 0;

        // Record bad URL in 5-minute Smart Failover tracker
        if (currentSourceIndex < activeStreamSources.size()) {
            BadStreamTracker.getInstance().markFailed(activeStreamSources.get(currentSourceIndex).getUrl());
        }

        // 1. Switch to next server automatically
        if (currentSourceIndex + 1 < activeStreamSources.size()) {
            currentSourceIndex++;
            StreamSource nextSource = activeStreamSources.get(currentSourceIndex);
            showPlayerBuffering(true, "Chuyển sang " + nextSource.getLabel() + "...");
            Toast.makeText(activity, "Luồng lỗi, chuyển sang " + nextSource.getLabel() + "...", Toast.LENGTH_SHORT).show();
            playStreamSource(currentSourceIndex);
            return;
        }

        // 2. Retry up to MAX_AUTO_RETRY
        if (autoRetryCount < MAX_AUTO_RETRY && !activeStreamSources.isEmpty()) {
            autoRetryCount++;
            showPlayerBuffering(true, "Đang kết nối lại (" + autoRetryCount + "/" + MAX_AUTO_RETRY + ")...");
            Toast.makeText(activity, "Đang kết nối lại (" + autoRetryCount + "/" + MAX_AUTO_RETRY + ")...",
                    Toast.LENGTH_SHORT).show();
            mainHandler.removeCallbacks(playerAutoRetryRunnable);
            mainHandler.postDelayed(playerAutoRetryRunnable, 2000);
            return;
        }

        showPlayerBuffering(false, null);
        String codeName = (error != null) ? error.getErrorCodeName() : "NETWORK_ERROR";
        String detail = "";
        if (error != null && error.getCause() != null) {
            Throwable root = error.getCause();
            int depth = 0;
            while (root.getCause() != null && root.getCause() != root && depth < 10) {
                root = root.getCause();
                depth++;
            }
            detail = "\n" + root.getClass().getSimpleName() + (root.getMessage() != null ? ": " + root.getMessage() : "");
        }
        tvPlayerError.setText(
                "Không thể phát luồng này (" + codeName + ")." + detail
                        + "\nNhấn [Lên/Xuống] đổi trận, [Trái/Phải] đổi Server hoặc [Menu] Chọn trận nhanh.");
        tvPlayerError.setVisibility(View.VISIBLE);
    }

    private void handleUnsupportedVideoCodec(String codecLabel) {
        if (handledUnsupportedCodecThisSource || !isOpen()) return;
        handledUnsupportedCodecThisSource = true;
        mainHandler.removeCallbacks(videoCodecWatchdogRunnable);

        if (currentSourceIndex < activeStreamSources.size()) {
            BadStreamTracker.getInstance().markFailed(activeStreamSources.get(currentSourceIndex).getUrl());
        }

        if (currentSourceIndex + 1 < activeStreamSources.size()) {
            currentSourceIndex++;
            StreamSource nextSource = activeStreamSources.get(currentSourceIndex);
            showPlayerBuffering(true, "Chuyển sang " + nextSource.getLabel() + "...");
            Toast.makeText(activity,
                    "Luồng " + codecLabel + " không hỗ trợ, chuyển sang " + nextSource.getLabel() + "...",
                    Toast.LENGTH_SHORT).show();
            playStreamSource(currentSourceIndex);
            return;
        }

        if (player != null) {
            player.stop();
        }
        showPlayerBuffering(false, null);
        tvPlayerError.setText("Thiết bị Android 4.4 không hỗ trợ giải mã video " + codecLabel
                + ".\nNhấn [Lên/Xuống] đổi trận hoặc [Trái/Phải] đổi Server.");
        tvPlayerError.setVisibility(View.VISIBLE);
    }

    public void showQuickMatchDrawer() {
        if (!isOpen() || playerQuickDrawer == null) return;
        List<MatchItem> playable = host.getPlayableList();
        if (playable == null || playable.isEmpty()) {
            Toast.makeText(activity, "Chưa có danh sách trận để chuyển nhanh", Toast.LENGTH_SHORT).show();
            return;
        }
        // Prefer LIVE matches first inside quick drawer, falling back to full playable list
        List<MatchItem> drawerList = new ArrayList<>();
        for (MatchItem m : playable) {
            if (m.isLive()) {
                drawerList.add(m);
            }
        }
        if (drawerList.isEmpty()) {
            drawerList.addAll(playable);
            tvQuickDrawerTitle.setText("📺 CHỌN TRẬN NHANH (" + drawerList.size() + ")");
        } else {
            tvQuickDrawerTitle.setText("🔴 TRỰC TIẾP (" + drawerList.size() + " trận)");
        }

        String playingKey = currentPlayingItem != null ? currentPlayingItem.getUniqueKey() : "";
        quickMatchAdapter.setMatches(drawerList, playingKey);
        int focusIdx = quickMatchAdapter.findIndexByKey(playingKey);

        playerOverlay.setVisibility(View.GONE);
        playerQuickDrawer.setVisibility(View.VISIBLE);
        quickLayoutManager.scrollToPositionWithOffset(focusIdx, 120);
        rvQuickMatches.post(new Runnable() {
            @Override
            public void run() {
                RecyclerView.ViewHolder vh = rvQuickMatches.findViewHolderForAdapterPosition(focusIdx);
                if (vh != null) {
                    vh.itemView.requestFocus();
                } else {
                    rvQuickMatches.requestFocus();
                }
            }
        });
    }

    public void hideQuickMatchDrawer() {
        if (playerQuickDrawer != null && playerQuickDrawer.getVisibility() == View.VISIBLE) {
            playerQuickDrawer.setVisibility(View.GONE);
            if (isOpen()) {
                playerContainer.requestFocus();
            }
        }
    }

    public void showPlayerMenuDialog() {
        if (currentPlayingItem == null) return;
        final List<String> labels = new ArrayList<>();
        final int drawerIdx = 0;
        labels.add("📺 Chọn trận nhanh (LIVE Drawer)");

        final int aspectIdx = 1;
        labels.add("📐 Tỉ lệ khung hình: " + AppPreferences.getResizeModeLabel(prefs.getResizeMode()));

        final int qualityIdx = 2;
        labels.add("🎞️ Chất lượng tối đa: " + prefs.getPreferredQualityLabel());

        final int serverStartIdx = labels.size();
        for (int i = 0; i < activeStreamSources.size(); i++) {
            String prefix = (i == currentSourceIndex) ? "✔ " : "   ";
            labels.add(prefix + activeStreamSources.get(i).getLabel());
        }

        final int favIdx = labels.size();
        final boolean isFav = FavoritesManager.getInstance(activity).isFavorite(currentPlayingItem);
        labels.add(isFav ? "★ Xóa khỏi Yêu thích" : "☆ Thêm vào Yêu thích");

        final int closeIdx = labels.size();
        labels.add("✖ Đóng trình phát");

        AlertDialog.Builder builder = new AlertDialog.Builder(activity, R.style.Theme_Getout_Dialog);
        builder.setTitle("Tùy chọn phát: " + currentPlayingItem.getTitle());
        builder.setItems(labels.toArray(new String[0]), new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int which) {
                if (which == drawerIdx) {
                    showQuickMatchDrawer();
                } else if (which == aspectIdx) {
                    int nextMode = prefs.cycleResizeMode();
                    applyResizeMode(nextMode);
                    Toast.makeText(activity, "Tỉ lệ màn hình: " + AppPreferences.getResizeModeLabel(nextMode),
                            Toast.LENGTH_SHORT).show();
                    if (currentPlayingItem != null) {
                        showOsd(currentPlayingItem.getTitle(), currentPlayingItem.isLive());
                    }
                } else if (which == qualityIdx) {
                    showQualityPickerDialog();
                } else if (which >= serverStartIdx && which < favIdx) {
                    autoRetryCount = 0;
                    playStreamSource(which - serverStartIdx);
                } else if (which == favIdx) {
                    boolean added = FavoritesManager.getInstance(activity).toggleFavorite(currentPlayingItem);
                    Toast.makeText(activity,
                            added ? "Đã thêm vào Yêu thích" : "Đã xóa khỏi Yêu thích",
                            Toast.LENGTH_SHORT).show();
                } else if (which == closeIdx) {
                    close();
                }
            }
        });
        builder.show();
    }

    public void showQualityPickerDialog() {
        final int[] heights = new int[]{0, 1080, 720, 480, 360};
        final String[] labels = new String[]{
                "Tự động (Theo tốc độ mạng)",
                "1080p Full HD",
                "720p HD (Khuyên dùng Android 4.4)",
                "480p SD (Mạng yếu)",
                "360p Tiết kiệm"
        };
        int cur = prefs.getPreferredMaxHeight();
        int checked = 0;
        for (int i = 0; i < heights.length; i++) {
            if (heights[i] == cur) {
                checked = i;
                break;
            }
        }
        AlertDialog.Builder builder = new AlertDialog.Builder(activity, R.style.Theme_Getout_Dialog);
        builder.setTitle("Chọn chất lượng video tối đa");
        builder.setSingleChoiceItems(labels, checked, new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int which) {
                applyPreferredMaxHeight(heights[which]);
                Toast.makeText(activity, "Chất lượng tối đa: " + prefs.getPreferredQualityLabel(),
                        Toast.LENGTH_SHORT).show();
                dialog.dismiss();
                if (isOpen() && currentPlayingItem != null) {
                    showOsd(currentPlayingItem.getTitle(), currentPlayingItem.isLive());
                }
            }
        });
        builder.setNegativeButton("Đóng", null);
        builder.show();
    }

    public void close() {
        mainHandler.removeCallbacks(videoCodecWatchdogRunnable);
        mainHandler.removeCallbacks(playerAutoRetryRunnable);
        mainHandler.removeCallbacks(hideOsdRunnable);
        hideQuickMatchDrawer();
        wasPlayingBeforeStop = false;
        if (player != null) {
            player.stop();
            player.clearMediaItems();
        }
        playerContainer.setVisibility(View.GONE);
        showPlayerBuffering(false, null);
        tvPlayerError.setVisibility(View.GONE);
        if (tvOsdQuality != null) {
            tvOsdQuality.setVisibility(View.GONE);
        }
        currentPlayingItem = null;
        activeStreamSources.clear();
        host.onPlayerClosed();
    }

    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (!isOpen()) return false;

        if (isQuickDrawerOpen()) {
            if (keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                hideQuickMatchDrawer();
                return true;
            }
            return false; // Let RecyclerView handle DPAD_UP/DOWN/CENTER cleanly
        }

        switch (keyCode) {
            case KeyEvent.KEYCODE_BACK:
                close();
                return true;

            case KeyEvent.KEYCODE_MENU:
            case KeyEvent.KEYCODE_GUIDE:
            case KeyEvent.KEYCODE_BOOKMARK:
                showQuickMatchDrawer();
                return true;

            case KeyEvent.KEYCODE_INFO:
                showPlayerMenuDialog();
                return true;

            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
                if (event != null && event.getRepeatCount() == 0) {
                    okLongPressTriggered = false;
                    event.startTracking();
                }
                return true;

            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
                togglePlayPause();
                return true;

            case KeyEvent.KEYCODE_DPAD_UP:
            case KeyEvent.KEYCODE_CHANNEL_UP:
                switchChannel(-1);
                return true;

            case KeyEvent.KEYCODE_DPAD_DOWN:
            case KeyEvent.KEYCODE_CHANNEL_DOWN:
                switchChannel(1);
                return true;

            case KeyEvent.KEYCODE_DPAD_LEFT:
                if (activeStreamSources.size() > 1 || (currentPlayingItem != null && currentPlayingItem.isLive())) {
                    switchServer(-1);
                } else if (player != null) {
                    long pos = Math.max(0, player.getCurrentPosition() - 15000);
                    player.seekTo(pos);
                    if (currentPlayingItem != null) showOsd(currentPlayingItem.getTitle(), false);
                }
                return true;

            case KeyEvent.KEYCODE_DPAD_RIGHT:
                if (activeStreamSources.size() > 1 || (currentPlayingItem != null && currentPlayingItem.isLive())) {
                    switchServer(1);
                } else if (player != null) {
                    long dur = player.getDuration();
                    long pos = (dur > 0) ? Math.min(dur, player.getCurrentPosition() + 15000)
                            : player.getCurrentPosition() + 15000;
                    player.seekTo(pos);
                    if (currentPlayingItem != null) showOsd(currentPlayingItem.getTitle(), false);
                }
                return true;
        }
        return false;
    }

    public boolean onKeyLongPress(int keyCode, KeyEvent event) {
        if (isOpen() && !isQuickDrawerOpen()
                && (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)) {
            okLongPressTriggered = true;
            showPlayerMenuDialog();
            return true;
        }
        return false;
    }

    public boolean onKeyUp(int keyCode, KeyEvent event) {
        if (isOpen() && !isQuickDrawerOpen()
                && (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)) {
            if (!okLongPressTriggered && (event == null || !event.isCanceled())) {
                togglePlayPause();
            }
            okLongPressTriggered = false;
            return true;
        }
        return false;
    }

    public void onResume() {
        if (player != null && isOpen()) {
            if (wasPlayingBeforeStop && !activeStreamSources.isEmpty() && currentSourceIndex < activeStreamSources.size()) {
                wasPlayingBeforeStop = false;
                playStreamSource(currentSourceIndex);
            } else {
                player.play();
            }
        }
    }

    public void onPause() {
        mainHandler.removeCallbacks(videoCodecWatchdogRunnable);
        mainHandler.removeCallbacks(playerAutoRetryRunnable);
        if (player != null) {
            player.pause();
        }
    }

    public void onStop() {
        // Release Android 4.4 hardware MediaCodec cleanly when backgrounded
        if (player != null && isOpen()) {
            wasPlayingBeforeStop = true;
            player.stop();
        }
    }

    public void release() {
        mainHandler.removeCallbacks(hideOsdRunnable);
        mainHandler.removeCallbacks(videoCodecWatchdogRunnable);
        mainHandler.removeCallbacks(playerAutoRetryRunnable);
        if (player != null) {
            player.release();
            player = null;
        }
    }

    private void togglePlayPause() {
        if (player != null) {
            if (player.isPlaying()) {
                player.pause();
                Toast.makeText(activity, "Tạm dừng", Toast.LENGTH_SHORT).show();
            } else {
                player.play();
                Toast.makeText(activity, "Tiếp tục phát", Toast.LENGTH_SHORT).show();
            }
        }
        if (currentPlayingItem != null) {
            showOsd(currentPlayingItem.getTitle(), currentPlayingItem.isLive());
        }
    }

    private void switchChannel(int delta) {
        List<MatchItem> playable = host.getPlayableList();
        if (playable == null || playable.isEmpty()) return;
        int nextIdx = currentPlayIndex + delta;
        if (nextIdx < 0) nextIdx = playable.size() - 1;
        if (nextIdx >= playable.size()) nextIdx = 0;
        playItem(playable.get(nextIdx));
    }

    private void switchServer(int delta) {
        if (activeStreamSources.size() <= 1) {
            if (currentPlayingItem != null) {
                showOsd(currentPlayingItem.getTitle(), currentPlayingItem.isLive());
            }
            return;
        }
        int nextIdx = currentSourceIndex + delta;
        if (nextIdx < 0) nextIdx = activeStreamSources.size() - 1;
        if (nextIdx >= activeStreamSources.size()) nextIdx = 0;
        autoRetryCount = 0;
        StreamSource next = activeStreamSources.get(nextIdx);
        Toast.makeText(activity, "Đang chuyển: " + next.getLabel(), Toast.LENGTH_SHORT).show();
        playStreamSource(nextIdx);
    }

    private int findPlayIndex(MatchItem item) {
        List<MatchItem> playable = host.getPlayableList();
        if (item == null || playable == null || playable.isEmpty()) return -1;
        String key = item.getUniqueKey();
        for (int i = 0; i < playable.size(); i++) {
            if (key.equals(playable.get(i).getUniqueKey())) {
                return i;
            }
        }
        return -1;
    }

    private void showPlayerBuffering(boolean visible, String label) {
        if (tvBufferingStatus != null && label != null) {
            tvBufferingStatus.setText(label);
        }
        if (playerBufferingBox != null) {
            playerBufferingBox.setVisibility(visible ? View.VISIBLE : View.GONE);
        }
        if (playerBuffering != null) {
            playerBuffering.setVisibility(visible ? View.VISIBLE : View.GONE);
        }
    }

    private void showOsd(String title, boolean isLive) {
        tvOsdTitle.setText(title);
        tvOsdLive.setVisibility(isLive ? View.VISIBLE : View.GONE);
        if (tvOsdAspect != null) {
            tvOsdAspect.setText(AppPreferences.getResizeModeShortTag(prefs.getResizeMode()));
        }
        if (tvOsdSubtitle != null) {
            StringBuilder sub = new StringBuilder();
            List<MatchItem> playable = host.getPlayableList();
            if (currentPlayIndex >= 0 && playable != null && !playable.isEmpty()) {
                sub.append("[").append(currentPlayIndex + 1).append("/").append(playable.size()).append("] ");
            }
            if (!activeStreamSources.isEmpty() && currentSourceIndex < activeStreamSources.size()) {
                sub.append(activeStreamSources.get(currentSourceIndex).getLabel());
                if (activeStreamSources.size() > 1) {
                    sub.append(" (").append(currentSourceIndex + 1).append("/").append(activeStreamSources.size()).append(")");
                }
            } else if (currentPlayingItem != null && currentPlayingItem.getSubtitle() != null) {
                sub.append(currentPlayingItem.getSubtitle());
            }
            tvOsdSubtitle.setText(sub.toString());
        }

        playerOverlay.setVisibility(View.VISIBLE);
        mainHandler.removeCallbacks(hideOsdRunnable);
        mainHandler.postDelayed(hideOsdRunnable, 4500);
    }

    private void updateOsdQualityBadge(int width, int height) {
        if (tvOsdQuality == null) return;
        String tier = (height >= 1080) ? "FHD" : (height >= 720 ? "HD" : "SD");
        tvOsdQuality.setText(width + "×" + height + " " + tier);
        tvOsdQuality.setVisibility(View.VISIBLE);
    }

    @SuppressWarnings("deprecation")
    private boolean detectHevcDecoderSupport() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                MediaCodecList list = new MediaCodecList(MediaCodecList.REGULAR_CODECS);
                for (MediaCodecInfo info : list.getCodecInfos()) {
                    if (info.isEncoder()) continue;
                    for (String type : info.getSupportedTypes()) {
                        if (MimeTypes.VIDEO_H265.equalsIgnoreCase(type)) return true;
                    }
                }
            } else {
                int count = MediaCodecList.getCodecCount();
                for (int i = 0; i < count; i++) {
                    MediaCodecInfo info = MediaCodecList.getCodecInfoAt(i);
                    if (info.isEncoder()) continue;
                    for (String type : info.getSupportedTypes()) {
                        if (MimeTypes.VIDEO_H265.equalsIgnoreCase(type)) return true;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private String hasUnsupportedVideoTrack(TracksInfo tracksInfo) {
        if (tracksInfo == null || tracksInfo.isTypeSupportedOrEmpty(C.TRACK_TYPE_VIDEO, true)) {
            return null;
        }
        boolean hasH264 = false;
        boolean hasHevc = false;
        String otherMime = null;
        for (TracksInfo.TrackGroupInfo groupInfo : tracksInfo.getTrackGroupInfos()) {
            if (groupInfo.getTrackType() == C.TRACK_TYPE_VIDEO) {
                TrackGroup group = groupInfo.getTrackGroup();
                for (int i = 0; i < group.length; i++) {
                    Format fmt = group.getFormat(i);
                    if (fmt != null && fmt.sampleMimeType != null) {
                        if (MimeTypes.VIDEO_H264.equalsIgnoreCase(fmt.sampleMimeType)) {
                            hasH264 = true;
                        } else if (MimeTypes.VIDEO_H265.equalsIgnoreCase(fmt.sampleMimeType)) {
                            hasHevc = true;
                        } else if (otherMime == null) {
                            otherMime = fmt.sampleMimeType;
                        }
                    }
                }
            }
        }
        if (hasH264) return null;
        if (hasHevc) return "H.265 (HEVC)";
        return otherMime;
    }

    private static boolean hasCause(Throwable error, Class<?> targetClass) {
        Throwable cur = error;
        int depth = 0;
        while (cur != null && depth < 12) {
            if (targetClass.isInstance(cur)) return true;
            if (cur.getCause() == cur) break;
            cur = cur.getCause();
            depth++;
        }
        return false;
    }
}
