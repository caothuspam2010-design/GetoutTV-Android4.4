package com.linor.vn.getout.ui;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.IntentFilter;
import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.util.Log;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.RelativeLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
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
import com.google.android.exoplayer2.ext.ffmpeg.FfmpegLibrary;
import com.google.android.exoplayer2.ext.okhttp.OkHttpDataSource;
import com.google.android.exoplayer2.source.MediaSource;
import com.google.android.exoplayer2.source.ProgressiveMediaSource;
import com.google.android.exoplayer2.source.TrackGroup;
import com.google.android.exoplayer2.source.hls.HlsMediaSource;
import com.google.android.exoplayer2.trackselection.DefaultTrackSelector;
import com.google.android.exoplayer2.ui.PlayerView;
import com.google.android.exoplayer2.upstream.DataSource;
import com.google.android.exoplayer2.upstream.HttpDataSource;
import com.google.android.exoplayer2.util.MimeTypes;
import com.google.android.exoplayer2.video.VideoSize;
import com.linor.vn.getout.BuildConfig;
import com.linor.vn.getout.GetOutApplication;
import com.linor.vn.getout.R;
import com.linor.vn.getout.model.MatchItem;
import com.linor.vn.getout.model.SectionItem;
import com.linor.vn.getout.model.StreamSource;
import com.linor.vn.getout.model.TabItem;
import com.linor.vn.getout.network.ApiClient;
import com.linor.vn.getout.network.FootballManager;
import com.linor.vn.getout.update.AppUpdater;
import com.linor.vn.getout.util.FavoritesManager;
import com.linor.vn.getout.util.LiveSigner;

import java.io.File;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public class MainActivity extends AppCompatActivity {
    private static final String TAG = "GetoutTV";
    private static final int MAX_AUTO_RETRY = 2;
    private static final String UA_CHROME = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36";

    // Browse UI
    private View browseContainer;
    private RecyclerView rvTabs;
    private RecyclerView rvSections;
    private TabAdapter tabAdapter;
    private SectionAdapter sectionAdapter;
    private View loadingBox;
    private ProgressBar progressLoading;
    private TextView tvStatus;
    private TextView tvClock;

    // Focused Match Info Strip
    private TextView tvFocusBadge;
    private TextView tvFocusTitle;
    private TextView tvFocusMeta;
    private View lastFocusedCardView;

    // Player UI
    private FrameLayout playerContainer;
    private PlayerView playerView;
    private View playerBufferingBox;
    private ProgressBar playerBuffering;
    private TextView tvBufferingStatus;
    private TextView tvPlayerError;
    private RelativeLayout playerOverlay;
    private TextView tvOsdTitle;
    private TextView tvOsdSubtitle;
    private TextView tvOsdQuality;
    private TextView tvOsdClock;
    private TextView tvOsdLive;

    // ExoPlayer & Playback state
    private ExoPlayer player;
    private DefaultTrackSelector trackSelector;
    private MatchItem currentPlayingItem;
    private final List<MatchItem> flatPlayableList = new ArrayList<>();
    private int currentPlayIndex = -1;
    private final List<StreamSource> activeStreamSources = new ArrayList<>();
    private int currentSourceIndex = 0;
    private int autoRetryCount = 0;
    private int streamFallbackStep = 0; // 0 = primary OkHttp, 1 = HTTP/1.1 + NO_PROXY OkHttp, 2 = cleartext HTTP
    private boolean wasPlayingBeforeStop = false;

    private boolean isHevcHardwareSupported = false;
    private boolean videoFrameRendered = false;
    private boolean handledUnsupportedCodecThisSource = false;
    private boolean okLongPressTriggered = false;

    private int currentTabType = TabItem.TYPE_SOCCER;
    private int startupLoadRetryCount = 0;
    private int loadRequestSeq = 0;
    private boolean connectivityReceiverRegistered = false;

    // GitHub OTA Auto-Updater state
    private AppUpdater appUpdater;
    private AlertDialog activeUpdateDialog;
    private File pendingInstallApkFile;
    private boolean isCheckingUpdate = false;
    private int skippedUpdateVersionCode = -1;

    private final Runnable autoUpdateCheckRunnable = new Runnable() {
        @Override
        public void run() {
            if (!isFinishing()) {
                checkForAppUpdate(true);
            }
        }
    };

    // Handlers & tracked Runnables (prevents callback leaks on KitKat)
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private final Runnable hideOsdRunnable = new Runnable() {
        @Override
        public void run() {
            if (playerOverlay != null) {
                playerOverlay.setVisibility(View.GONE);
            }
        }
    };

    private final Runnable clockRunnable = new Runnable() {
        @Override
        public void run() {
            updateClock();
            mainHandler.postDelayed(this, 1000);
        }
    };

    private final Runnable startupLoadRetryRunnable = new Runnable() {
        @Override
        public void run() {
            if (!isFinishing()) {
                loadTabContent(currentTabType, true);
            }
        }
    };

    private final Runnable playerAutoRetryRunnable = new Runnable() {
        @Override
        public void run() {
            if (!isFinishing() && playerContainer.getVisibility() == View.VISIBLE && !activeStreamSources.isEmpty()) {
                playStreamSource(currentSourceIndex);
            }
        }
    };

    private final Runnable videoCodecWatchdogRunnable = new Runnable() {
        @Override
        public void run() {
            if (player == null || playerContainer.getVisibility() != View.VISIBLE) {
                return;
            }
            if (player.getPlaybackState() == Player.STATE_READY
                    && player.isPlaying()
                    && !videoFrameRendered
                    && !handledUnsupportedCodecThisSource) {
                // Never abort H.264 (video/avc) streams for slow keyframes; only watch H.265/HEVC black-screen fallback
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

    private final BroadcastReceiver connectivityReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (isFinishing()) return;
            if (isNetworkConnected()
                    && playerContainer != null
                    && playerContainer.getVisibility() != View.VISIBLE
                    && flatPlayableList.isEmpty()
                    && tvStatus != null
                    && tvStatus.getVisibility() == View.VISIBLE) {
                startupLoadRetryCount = 0;
                loadTabContent(currentTabType, true);
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        hideSystemUI();

        setContentView(R.layout.activity_main);

        initViews();
        initTabs();
        initPlayer();
        appUpdater = new AppUpdater();
        loadTabContent(currentTabType, false);

        mainHandler.post(clockRunnable);
        // Auto-check for newer GitHub release shortly after launch
        mainHandler.postDelayed(autoUpdateCheckRunnable, 2500);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            hideSystemUI();
        }
    }

    private void hideSystemUI() {
        try {
            View decorView = getWindow().getDecorView();
            int flags = View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
                flags |= View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY;
            }
            decorView.setSystemUiVisibility(flags);
        } catch (Exception ignored) {
        }
    }

    private void initViews() {
        browseContainer = findViewById(R.id.browseContainer);
        rvTabs = (RecyclerView) findViewById(R.id.rvTabs);
        rvSections = (RecyclerView) findViewById(R.id.rvSections);
        loadingBox = findViewById(R.id.loadingBox);
        progressLoading = (ProgressBar) findViewById(R.id.progressLoading);
        tvStatus = (TextView) findViewById(R.id.tvStatus);
        tvClock = (TextView) findViewById(R.id.tvClock);

        tvFocusBadge = (TextView) findViewById(R.id.tvFocusBadge);
        tvFocusTitle = (TextView) findViewById(R.id.tvFocusTitle);
        tvFocusMeta = (TextView) findViewById(R.id.tvFocusMeta);

        playerContainer = (FrameLayout) findViewById(R.id.playerContainer);
        playerView = (PlayerView) findViewById(R.id.playerView);
        playerBufferingBox = findViewById(R.id.playerBufferingBox);
        playerBuffering = (ProgressBar) findViewById(R.id.playerBuffering);
        tvBufferingStatus = (TextView) findViewById(R.id.tvBufferingStatus);
        tvPlayerError = (TextView) findViewById(R.id.tvPlayerError);
        playerOverlay = (RelativeLayout) findViewById(R.id.playerOverlay);
        tvOsdTitle = (TextView) findViewById(R.id.tvOsdTitle);
        tvOsdSubtitle = (TextView) findViewById(R.id.tvOsdSubtitle);
        tvOsdQuality = (TextView) findViewById(R.id.tvOsdQuality);
        tvOsdClock = (TextView) findViewById(R.id.tvOsdClock);
        tvOsdLive = (TextView) findViewById(R.id.tvOsdLive);

        // Setup rvSections (small cache for 1GB RAM Android 4.4 TV box)
        rvSections.setLayoutManager(new LinearLayoutManager(this, LinearLayoutManager.VERTICAL, false));
        rvSections.setItemViewCacheSize(2);
        sectionAdapter = new SectionAdapter(
                new ArrayList<SectionItem>(),
                new SectionAdapter.OnMatchItemClickListener() {
                    @Override
                    public void onMatchClick(MatchItem item) {
                        playItem(item);
                    }
                },
                new SectionAdapter.OnMatchItemLongClickListener() {
                    @Override
                    public void onMatchLongClick(MatchItem item) {
                        showItemOptionsDialog(item);
                    }
                },
                new SectionAdapter.OnMatchFocusListener() {
                    @Override
                    public void onMatchFocused(MatchItem item, View cardView) {
                        lastFocusedCardView = cardView;
                        updateFocusedInfoBar(item);
                    }
                });
        rvSections.setAdapter(sectionAdapter);
    }

    private void updateFocusedInfoBar(MatchItem item) {
        if (tvFocusTitle == null || tvFocusBadge == null || tvFocusMeta == null) return;
        if (item == null) {
            tvFocusBadge.setBackgroundResource(R.drawable.bg_badge_meta);
            tvFocusBadge.setTextColor(0xFF38BDF8);
            tvFocusBadge.setText("THỂ THAO");
            tvFocusTitle.setText("Chọn trận đấu bằng phím điều hướng và nhấn [OK] để phát");
            tvFocusMeta.setText("[OK] Xem  •  [Giữ OK] Yêu thích");
            return;
        }
        if (item.isLive()) {
            tvFocusBadge.setBackgroundResource(R.drawable.bg_live);
            tvFocusBadge.setTextColor(0xFFFFFFFF);
            tvFocusBadge.setText("● LIVE");
        } else if (item.isUpcomingSoon()) {
            tvFocusBadge.setBackgroundResource(R.drawable.bg_badge_soon);
            tvFocusBadge.setTextColor(0xFFFFFFFF);
            tvFocusBadge.setText("SẮP ĐÁ");
        } else {
            tvFocusBadge.setBackgroundResource(R.drawable.bg_badge_meta);
            tvFocusBadge.setTextColor(0xFF38BDF8);
            String t = (item.getTime() != null && !item.getTime().isEmpty()) ? item.getTime() : "LỊCH";
            tvFocusBadge.setText(t);
        }
        tvFocusTitle.setText(item.getTitle());
        int svCount = Math.max(1, item.getStreamSources().size());
        String sub = (item.getSubtitle() != null && !item.getSubtitle().isEmpty()) ? item.getSubtitle() + "  •  " : "";
        tvFocusMeta.setText(sub + svCount + " Server  •  [OK] Xem  •  [Giữ OK] Tùy chọn");
    }

    private void initTabs() {
        List<TabItem> tabs = new ArrayList<>();
        tabs.add(new TabItem("Bóng đá", R.drawable.soccerball, TabItem.TYPE_SOCCER));
        tabs.add(new TabItem("Trực tiếp", R.drawable.stars, TabItem.TYPE_LIVE_MATCHES));
        tabs.add(new TabItem("Yêu thích", R.drawable.stars, TabItem.TYPE_FAVORITES));
        tabs.add(new TabItem("Tìm kiếm", R.drawable.ball, TabItem.TYPE_SEARCH));
        tabs.add(new TabItem("Cập nhật", R.drawable.ic_update, TabItem.TYPE_UPDATE));
        tabs.add(new TabItem("Cài đặt", R.drawable.control, TabItem.TYPE_SETTINGS));

        rvTabs.setLayoutManager(new LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false));
        tabAdapter = new TabAdapter(tabs, new TabAdapter.OnTabClickListener() {
            @Override
            public void onTabClick(TabItem tab, int position) {
                if (tab.getType() == TabItem.TYPE_SETTINGS) {
                    showSettingsDialog();
                } else if (tab.getType() == TabItem.TYPE_SEARCH) {
                    showSearchDialog();
                } else if (tab.getType() == TabItem.TYPE_UPDATE) {
                    checkForAppUpdate(false);
                } else {
                    currentTabType = tab.getType();
                    startupLoadRetryCount = 0;
                    loadTabContent(currentTabType, false);
                }
            }
        });
        rvTabs.setAdapter(tabAdapter);
    }

    private void showBrowseLoading(boolean visible) {
        if (loadingBox != null) {
            loadingBox.setVisibility(visible ? View.VISIBLE : View.GONE);
        }
        if (progressLoading != null) {
            progressLoading.setVisibility(visible ? View.VISIBLE : View.GONE);
        }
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

    private void loadTabContent(final int tabType, boolean forceRefresh) {
        mainHandler.removeCallbacks(startupLoadRetryRunnable);
        final int requestId = ++loadRequestSeq;
        showBrowseLoading(true);
        tvStatus.setVisibility(View.GONE);

        FootballManager.getInstance().loadSections(this, tabType, forceRefresh, new FootballManager.OnDataLoadedListener() {
            @Override
            public void onDataLoaded(List<SectionItem> sections) {
                if (isFinishing() || requestId != loadRequestSeq) return;
                startupLoadRetryCount = 0;
                showBrowseLoading(false);
                applyLoadedSections(sections, tabType == TabItem.TYPE_FAVORITES
                        ? "Chưa có trận đấu yêu thích.\nNhấn giữ nút [OK] trên thẻ bất kỳ để thêm vào Yêu thích."
                        : (tabType == TabItem.TYPE_LIVE_MATCHES
                        ? "Hiện chưa có trận đấu nào đang trực tiếp.\nChọn tab [Bóng đá] để xem toàn bộ lịch thi đấu."
                        : "Không có nội dung. Nhấn [OK] để thử lại."));
            }

            @Override
            public void onError(String message) {
                if (isFinishing() || requestId != loadRequestSeq) return;
                if (startupLoadRetryCount < 2) {
                    startupLoadRetryCount++;
                    tvStatus.setText("Đang kết nối lại máy chủ (" + startupLoadRetryCount + "/2)...\n" + message);
                    tvStatus.setVisibility(View.VISIBLE);
                    mainHandler.removeCallbacks(startupLoadRetryRunnable);
                    mainHandler.postDelayed(startupLoadRetryRunnable, 3000);
                    return;
                }
                showBrowseLoading(false);
                String netHint = isNetworkConnected()
                        ? ""
                        : "\n(Thiết bị chưa có kết nối Wi-Fi/Mạng LAN)";
                tvStatus.setText("Lỗi kết nối: " + message + netHint + "\nNhấn [OK] để thử lại.");
                tvStatus.setVisibility(View.VISIBLE);
            }
        });
    }

    private boolean isNetworkConnected() {
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm != null) {
                NetworkInfo info = cm.getActiveNetworkInfo();
                return info != null && info.isConnected();
            }
        } catch (Throwable ignored) {
        }
        return true;
    }

    private void applyLoadedSections(List<SectionItem> sections, String emptyMsg) {
        flatPlayableList.clear();
        lastFocusedCardView = null;
        if (sections == null || sections.isEmpty()) {
            tvStatus.setText(emptyMsg);
            tvStatus.setVisibility(View.VISIBLE);
            sectionAdapter.setSections(new ArrayList<SectionItem>());
            updateFocusedInfoBar(null);
        } else {
            tvStatus.setVisibility(View.GONE);
            for (SectionItem sec : sections) {
                if (sec.getItems() != null) {
                    flatPlayableList.addAll(sec.getItems());
                }
            }
            sectionAdapter.setSections(sections);
            if (!flatPlayableList.isEmpty()) {
                updateFocusedInfoBar(flatPlayableList.get(0));
            }
        }
    }

    private void updateClock() {
        SimpleDateFormat sdf = new SimpleDateFormat("HH:mm • dd/MM", Locale.getDefault());
        String now = sdf.format(new Date());
        if (tvClock != null) {
            tvClock.setText(now);
        }
        if (tvOsdClock != null) {
            tvOsdClock.setText(now);
        }
    }

    // -------------------------------------------------------------
    // ExoPlayer Implementation
    // -------------------------------------------------------------

    private void initPlayer() {
        if (player != null) {
            return;
        }

        isHevcHardwareSupported = detectHevcDecoderSupport();

        DefaultRenderersFactory renderersFactory = new DefaultRenderersFactory(this)
                .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
                .setEnableDecoderFallback(true);

        trackSelector = new DefaultTrackSelector(this);
        DefaultTrackSelector.ParametersBuilder tsBuilder = trackSelector.buildUponParameters()
                .setAllowVideoNonSeamlessAdaptiveness(true)
                .setExceedVideoConstraintsIfNecessary(true)
                .setExceedRendererCapabilitiesIfNecessary(true)
                .setTunnelingEnabled(false);
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.KITKAT) {
            tsBuilder.setMaxVideoSize(1280, 720);
        }
        trackSelector.setParameters(tsBuilder);

        // Strictly bounded fast-start buffer for 1GB RAM Android 4.4 TV boxes (max 8 MB)
        DefaultLoadControl loadControl = new DefaultLoadControl.Builder()
                .setBufferDurationsMs(
                        2000,   // minBufferMs
                        10000,  // maxBufferMs
                        500,    // bufferForPlaybackMs
                        1500    // bufferForPlaybackAfterRebufferMs
                )
                .setTargetBufferBytes(8 * 1024 * 1024)
                .setPrioritizeTimeOverSizeThresholds(false)
                .build();

        player = new ExoPlayer.Builder(this, renderersFactory)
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
                if (playerContainer.getVisibility() != View.VISIBLE || handledUnsupportedCodecThisSource) {
                    return;
                }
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

    private void updateOsdQualityBadge(int width, int height) {
        if (tvOsdQuality == null) return;
        String tier;
        if (height >= 1080) {
            tier = "FHD";
        } else if (height >= 720) {
            tier = "HD";
        } else {
            tier = "SD";
        }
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
                        if (MimeTypes.VIDEO_H265.equalsIgnoreCase(type)) {
                            return true;
                        }
                    }
                }
            } else {
                int count = MediaCodecList.getCodecCount();
                for (int i = 0; i < count; i++) {
                    MediaCodecInfo info = MediaCodecList.getCodecInfoAt(i);
                    if (info.isEncoder()) continue;
                    for (String type : info.getSupportedTypes()) {
                        if (MimeTypes.VIDEO_H265.equalsIgnoreCase(type)) {
                            return true;
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private String hasUnsupportedVideoTrack(TracksInfo tracksInfo) {
        // Pass allowExceedsCapabilities=true so 1080p / high-profile H.264 on 720p KitKat boxes is NOT flagged unsupported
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
        if (hasH264) {
            return null;
        }
        if (hasHevc) {
            return "H.265 (HEVC)";
        }
        return otherMime;
    }

    private void handleUnsupportedVideoCodec(String codecLabel) {
        if (handledUnsupportedCodecThisSource || playerContainer.getVisibility() != View.VISIBLE) {
            return;
        }
        handledUnsupportedCodecThisSource = true;
        mainHandler.removeCallbacks(videoCodecWatchdogRunnable);

        if (currentSourceIndex + 1 < activeStreamSources.size()) {
            currentSourceIndex++;
            StreamSource nextSource = activeStreamSources.get(currentSourceIndex);
            showPlayerBuffering(true, "Chuyển sang " + nextSource.getLabel() + "...");
            Toast.makeText(this,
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
                + ".\nNhấn [Lên/Xuống] đổi kênh hoặc [Trái/Phải] đổi Server.");
        tvPlayerError.setVisibility(View.VISIBLE);
    }

    private void handlePlaybackError(PlaybackException error) {
        if (playerContainer.getVisibility() != View.VISIBLE)
            return;

        // 0. Recover immediately from BehindLiveWindowException on live HLS streams
        if (error != null && error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
            if (player != null) {
                player.seekToDefaultPosition();
                player.prepare();
                player.setPlayWhenReady(true);
            }
            return;
        }

        // 0b. Stream network fallback chain (keeps SmartDNS + Conscrypt TLS at every step!):
        //     step 0 -> step 1: OkHttp HTTP/1.1 + Proxy.NO_PROXY
        //     step 1 -> step 2: cleartext http:// (only if https:// and not UnknownHost / HTTP 4xx)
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

        // 1. Try next available server automatically
        if (currentSourceIndex + 1 < activeStreamSources.size()) {
            currentSourceIndex++;
            StreamSource nextSource = activeStreamSources.get(currentSourceIndex);
            showPlayerBuffering(true, "Chuyển sang " + nextSource.getLabel() + "...");
            Toast.makeText(this, "Luồng lỗi, chuyển sang " + nextSource.getLabel() + "...", Toast.LENGTH_SHORT).show();
            playStreamSource(currentSourceIndex);
            return;
        }

        // 2. Otherwise retry current source up to MAX_AUTO_RETRY
        if (autoRetryCount < MAX_AUTO_RETRY && !activeStreamSources.isEmpty()) {
            autoRetryCount++;
            showPlayerBuffering(true, "Đang kết nối lại (" + autoRetryCount + "/" + MAX_AUTO_RETRY + ")...");
            Toast.makeText(this, "Đang kết nối lại (" + autoRetryCount + "/" + MAX_AUTO_RETRY + ")...",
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
                "Không thể phát luồng này (" + codeName + ")." + detail + "\nNhấn [Lên/Xuống] đổi trận hoặc [Trái/Phải] đổi Server.");
        tvPlayerError.setVisibility(View.VISIBLE);
    }

    private static boolean hasCause(Throwable error, Class<?> targetClass) {
        Throwable cur = error;
        int depth = 0;
        while (cur != null && depth < 12) {
            if (targetClass.isInstance(cur)) {
                return true;
            }
            if (cur.getCause() == cur) break;
            cur = cur.getCause();
            depth++;
        }
        return false;
    }

    public void playItem(final MatchItem item) {
        if (item == null)
            return;
        mainHandler.removeCallbacks(playerAutoRetryRunnable);
        mainHandler.removeCallbacks(videoCodecWatchdogRunnable);

        currentPlayingItem = item;
        currentPlayIndex = findPlayIndex(item);
        autoRetryCount = 0;
        currentSourceIndex = 0;
        streamFallbackStep = 0;
        activeStreamSources.clear();

        if (tvOsdQuality != null) {
            tvOsdQuality.setVisibility(View.GONE);
        }

        // Free browse bitmap memory & hide browse UI to eliminate KitKat GPU overdraw and D-Pad focus leaks
        try {
            Glide.get(this).clearMemory();
        } catch (Throwable ignored) {
        }
        if (browseContainer != null) {
            browseContainer.setVisibility(View.INVISIBLE);
        }
        playerContainer.setVisibility(View.VISIBLE);
        playerContainer.requestFocus();
        tvPlayerError.setVisibility(View.GONE);
        showPlayerBuffering(true, "Đang kết nối luồng...");

        showOsd(item.getTitle(), item.isLive());

        // 1. Direct stream URL already available
        if (item.getStreamUrl() != null && !item.getStreamUrl().isEmpty()) {
            if (item.getStreamSources() != null && !item.getStreamSources().isEmpty()) {
                activeStreamSources.addAll(item.getStreamSources());
            } else {
                activeStreamSources.add(new StreamSource("Server 1 • Mặc định", item.getStreamUrl(), item.getRoomNum(),
                        item.getReferer(), item.getUserAgent()));
            }
            playStreamSource(0);
        } else if ((item.getRoomNum() != null && !item.getRoomNum().isEmpty())
                || "giovang".equals(item.getSourceProvider())
                || "khoga".equals(item.getSourceProvider())) {
            FootballManager.getInstance().resolveItemStreams(item,
                    new FootballManager.OnStreamSourcesResolvedListener() {
                        @Override
                        public void onSourcesResolved(List<StreamSource> sources) {
                            if (currentPlayingItem != item || playerContainer.getVisibility() != View.VISIBLE)
                                return;
                            activeStreamSources.clear();
                            activeStreamSources.addAll(sources);
                            if (item.getStreamSources() != null) {
                                for (StreamSource extra : item.getStreamSources()) {
                                    if (extra.getRoomNum() != null && !extra.getRoomNum().isEmpty()
                                            && !extra.getRoomNum().equals(item.getRoomNum())) {
                                        activeStreamSources.add(extra);
                                    }
                                }
                            }
                            item.setStreamUrl(sources.get(0).getUrl());
                            playStreamSource(0);
                        }

                        @Override
                        public void onError(String message) {
                            if (currentPlayingItem != item)
                                return;
                            showPlayerBuffering(false, null);
                            tvPlayerError.setText("Lỗi: " + message);
                            tvPlayerError.setVisibility(View.VISIBLE);
                        }
                    });
        } else {
            showPlayerBuffering(false, null);
            tvPlayerError.setText("Chưa có link phát cho trận này");
            tvPlayerError.setVisibility(View.VISIBLE);
        }
    }

    private int findPlayIndex(MatchItem item) {
        if (item == null || flatPlayableList.isEmpty())
            return -1;
        String key = item.getUniqueKey();
        for (int i = 0; i < flatPlayableList.size(); i++) {
            if (key.equals(flatPlayableList.get(i).getUniqueKey())) {
                return i;
            }
        }
        return -1;
    }

    private void playStreamSource(final int index) {
        if (index < 0 || index >= activeStreamSources.size())
            return;
        currentSourceIndex = index;
        streamFallbackStep = 0;
        videoFrameRendered = false;
        handledUnsupportedCodecThisSource = false;
        mainHandler.removeCallbacks(videoCodecWatchdogRunnable);
        mainHandler.removeCallbacks(playerAutoRetryRunnable);

        if (tvOsdQuality != null) {
            tvOsdQuality.setVisibility(View.GONE);
        }

        final StreamSource source = activeStreamSources.get(index);
        tvPlayerError.setVisibility(View.GONE);
        showPlayerBuffering(true, "Đang tải " + source.getLabel() + "...");

        if (source.getUrl() != null && !source.getUrl().isEmpty()) {
            if (currentPlayingItem != null) {
                showOsd(currentPlayingItem.getTitle(), currentPlayingItem.isLive());
            }
            startStreamPlayback(source.getUrl(), source.getReferer(), source.getUserAgent(), false);
        } else if (source.getRoomNum() != null && !source.getRoomNum().isEmpty()) {
            FootballManager.getInstance().resolveStreamUrl(source.getRoomNum(),
                    new FootballManager.OnStreamResolvedListener() {
                        @Override
                        public void onStreamResolved(String streamUrl) {
                            if (playerContainer.getVisibility() != View.VISIBLE)
                                return;
                            source.setUrl(streamUrl);
                            if (currentPlayingItem != null) {
                                showOsd(currentPlayingItem.getTitle(), currentPlayingItem.isLive());
                            }
                            startStreamPlayback(streamUrl, source.getReferer(), source.getUserAgent(), false);
                        }

                        @Override
                        public void onError(String message) {
                            handlePlaybackError(null);
                        }
                    });
        }
    }

    private void switchChannel(int delta) {
        if (flatPlayableList.isEmpty())
            return;
        int nextIdx = currentPlayIndex + delta;
        if (nextIdx < 0)
            nextIdx = flatPlayableList.size() - 1;
        if (nextIdx >= flatPlayableList.size())
            nextIdx = 0;
        playItem(flatPlayableList.get(nextIdx));
    }

    private void switchServer(int delta) {
        if (activeStreamSources.size() <= 1) {
            if (currentPlayingItem != null) {
                showOsd(currentPlayingItem.getTitle(), currentPlayingItem.isLive());
            }
            return;
        }
        int nextIdx = currentSourceIndex + delta;
        if (nextIdx < 0)
            nextIdx = activeStreamSources.size() - 1;
        if (nextIdx >= activeStreamSources.size())
            nextIdx = 0;
        autoRetryCount = 0;
        StreamSource next = activeStreamSources.get(nextIdx);
        Toast.makeText(this, "Đang chuyển: " + next.getLabel(), Toast.LENGTH_SHORT).show();
        playStreamSource(nextIdx);
    }

    private void startStreamPlayback(String rawUrl, String referer, String userAgent, boolean useFallbackClient) {
        if (player == null) {
            initPlayer();
        }
        if (playerView.getPlayer() != player) {
            playerView.setPlayer(player);
        }
        playerView.onResume();

        try {
            String playUrl = LiveSigner.signUrl(rawUrl);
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

    private void showOsd(String title, boolean isLive) {
        tvOsdTitle.setText(title);
        tvOsdLive.setVisibility(isLive ? View.VISIBLE : View.GONE);

        if (tvOsdSubtitle != null) {
            StringBuilder sub = new StringBuilder();
            if (currentPlayIndex >= 0 && !flatPlayableList.isEmpty()) {
                sub.append("[").append(currentPlayIndex + 1).append("/").append(flatPlayableList.size()).append("] ");
            }
            if (!activeStreamSources.isEmpty() && currentSourceIndex < activeStreamSources.size()) {
                sub.append(activeStreamSources.get(currentSourceIndex).getLabel());
                if (activeStreamSources.size() > 1) {
                    sub.append(" (").append(currentSourceIndex + 1).append("/").append(activeStreamSources.size())
                            .append(")");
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

    private void closePlayer() {
        mainHandler.removeCallbacks(videoCodecWatchdogRunnable);
        mainHandler.removeCallbacks(playerAutoRetryRunnable);
        mainHandler.removeCallbacks(hideOsdRunnable);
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

        if (browseContainer != null) {
            browseContainer.setVisibility(View.VISIBLE);
        }

        // Restore exact focus to last focused match card if still attached
        if (lastFocusedCardView != null && lastFocusedCardView.getWindowToken() != null && lastFocusedCardView.isShown()) {
            lastFocusedCardView.requestFocus();
        } else {
            rvSections.requestFocus();
        }
    }

    private void showItemOptionsDialog(final MatchItem item) {
        if (item == null)
            return;
        final boolean isFav = FavoritesManager.getInstance(this).isFavorite(item);
        String[] options = new String[] {
                "▶ Phát ngay",
                isFav ? "★ Xóa khỏi Yêu thích" : "☆ Thêm vào Yêu thích",
                "Đóng"
        };
        AlertDialog.Builder builder = new AlertDialog.Builder(this, R.style.Theme_Getout_Dialog);
        builder.setTitle(item.getTitle());
        builder.setItems(options, new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int which) {
                if (which == 0) {
                    playItem(item);
                } else if (which == 1) {
                    boolean added = FavoritesManager.getInstance(MainActivity.this).toggleFavorite(item);
                    Toast.makeText(MainActivity.this,
                            added ? "Đã thêm vào Yêu thích" : "Đã xóa khỏi Yêu thích",
                            Toast.LENGTH_SHORT).show();
                    if (currentTabType == TabItem.TYPE_FAVORITES) {
                        loadTabContent(TabItem.TYPE_FAVORITES, false);
                    }
                }
            }
        });
        builder.show();
    }

    private void showPlayerMenuDialog() {
        if (currentPlayingItem == null)
            return;
        final List<String> labels = new ArrayList<>();
        for (int i = 0; i < activeStreamSources.size(); i++) {
            String prefix = (i == currentSourceIndex) ? "✔ " : "   ";
            labels.add(prefix + activeStreamSources.get(i).getLabel());
        }
        final int favIdx = labels.size();
        final boolean isFav = FavoritesManager.getInstance(this).isFavorite(currentPlayingItem);
        labels.add(isFav ? "★ Xóa khỏi Yêu thích" : "☆ Thêm vào Yêu thích");
        final int closeIdx = labels.size();
        labels.add("✖ Đóng trình phát");

        AlertDialog.Builder builder = new AlertDialog.Builder(this, R.style.Theme_Getout_Dialog);
        builder.setTitle("Tùy chọn phát: " + currentPlayingItem.getTitle());
        builder.setItems(labels.toArray(new String[0]), new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int which) {
                if (which < activeStreamSources.size()) {
                    autoRetryCount = 0;
                    playStreamSource(which);
                } else if (which == favIdx) {
                    boolean added = FavoritesManager.getInstance(MainActivity.this).toggleFavorite(currentPlayingItem);
                    Toast.makeText(MainActivity.this,
                            added ? "Đã thêm vào Yêu thích" : "Đã xóa khỏi Yêu thích",
                            Toast.LENGTH_SHORT).show();
                } else if (which == closeIdx) {
                    closePlayer();
                }
            }
        });
        builder.show();
    }

    private void showSearchDialog() {
        AlertDialog.Builder builder = new AlertDialog.Builder(this, R.style.Theme_Getout_Dialog);
        builder.setTitle("Tìm kiếm trận đấu & BLV");

        FrameLayout wrapper = new FrameLayout(this);
        int padH = (int) (20 * getResources().getDisplayMetrics().density);
        int padV = (int) (10 * getResources().getDisplayMetrics().density);
        wrapper.setPadding(padH, padV, padH, padV);

        final EditText input = new EditText(this);
        input.setHint("Nhập tên đội, giải đấu hoặc BLV (VD: Arsenal, C1, Xôi Lạc...)");
        input.setTextColor(0xFFFFFFFF);
        input.setHintTextColor(0xFF94A3B8);
        input.setInputType(InputType.TYPE_CLASS_TEXT);
        input.setSingleLine(true);
        wrapper.addView(input, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        builder.setView(wrapper);

        builder.setPositiveButton("Tìm kiếm", new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int which) {
                String q = input.getText().toString().trim();
                if (q.isEmpty()) {
                    Toast.makeText(MainActivity.this, "Vui lòng nhập từ khóa", Toast.LENGTH_SHORT).show();
                    return;
                }
                final int reqId = ++loadRequestSeq;
                showBrowseLoading(true);
                tvStatus.setVisibility(View.GONE);
                FootballManager.getInstance().searchAll(MainActivity.this, q,
                        new FootballManager.OnDataLoadedListener() {
                            @Override
                            public void onDataLoaded(List<SectionItem> sections) {
                                if (isFinishing() || reqId != loadRequestSeq) return;
                                showBrowseLoading(false);
                                applyLoadedSections(sections, "Không tìm thấy kết quả phù hợp.");
                                rvSections.requestFocus();
                            }

                            @Override
                            public void onError(String message) {
                                if (isFinishing() || reqId != loadRequestSeq) return;
                                showBrowseLoading(false);
                                tvStatus.setText("Lỗi tìm kiếm: " + message);
                                tvStatus.setVisibility(View.VISIBLE);
                            }
                        });
            }
        });
        builder.setNegativeButton("Hủy", null);
        builder.show();
    }

    private void showSettingsDialog() {
        boolean ffmpegAudio = false;
        try {
            ffmpegAudio = FfmpegLibrary.isAvailable();
        } catch (Throwable ignored) {
        }
        AlertDialog.Builder builder = new AlertDialog.Builder(this, R.style.Theme_Getout_Dialog);
        builder.setTitle("Getout TV v" + BuildConfig.VERSION_NAME + " - Cài đặt");
        builder.setMessage("Phiên bản: " + BuildConfig.VERSION_NAME + " (Build " + BuildConfig.VERSION_CODE + ")\n"
                + "Nguồn cập nhật: GitHub (" + AppUpdater.GITHUB_OWNER + "/" + AppUpdater.GITHUB_REPO + ")\n\n"
                + "• TLS Engine: " + GetOutApplication.getTlsEngineStatus() + "\n"
                + "• SmartDNS: System + DoH (1.1.1.1 / 8.8.8.8) + Anycast + HTTP/1.1 No-Proxy\n"
                + "• FFmpeg Audio (AC3/E-AC3/DTS): " + (ffmpegAudio ? "Đã kích hoạt" : "Chưa sẵn sàng") + "\n"
                + "• Giải mã H.265/HEVC phần cứng: " + (isHevcHardwareSupported ? "Có hỗ trợ" : "Không (Tự chuyển Server H.264)") + "\n"
                + "• Tối ưu 1GB RAM: Buffer tối đa 8MB, Glide RGB_565, ẩn UI nền khi phát\n"
                + "• Tự động kiểm tra & tải cập nhật mới mỗi lần mở ứng dụng\n"
                + "• Remote TV: [OK] Tạm dừng, [Giữ OK/Menu] Đổi Server, [Lên/Xuống] Đổi trận");
        builder.setPositiveButton("Làm mới dữ liệu", new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int which) {
                startupLoadRetryCount = 0;
                loadTabContent(currentTabType, true);
                Toast.makeText(MainActivity.this, "Đang tải lại dữ liệu mới nhất...", Toast.LENGTH_SHORT).show();
            }
        });
        builder.setNeutralButton("Kiểm tra cập nhật", new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int which) {
                checkForAppUpdate(false);
            }
        });
        builder.setNegativeButton("Đóng", null);
        builder.show();
    }

    // -------------------------------------------------------------
    // GitHub OTA Auto-Updater UI Flow
    // -------------------------------------------------------------

    private void checkForAppUpdate(final boolean silentAuto) {
        if (appUpdater == null || isFinishing()) {
            return;
        }
        if (isCheckingUpdate) {
            if (!silentAuto) {
                Toast.makeText(this, "Đang kiểm tra bản cập nhật...", Toast.LENGTH_SHORT).show();
            }
            return;
        }
        if (silentAuto && !isNetworkConnected()) {
            return;
        }

        isCheckingUpdate = true;
        if (!silentAuto) {
            showCheckingUpdateDialog();
        }

        appUpdater.checkForUpdate(new AppUpdater.CheckCallback() {
            @Override
            public void onResult(@NonNull AppUpdater.UpdateInfo info) {
                isCheckingUpdate = false;
                if (isFinishing()) return;
                if (!silentAuto) {
                    dismissActiveUpdateDialog();
                }

                boolean hasNew = info.isNewerThan(BuildConfig.VERSION_CODE, BuildConfig.VERSION_NAME);
                if (hasNew) {
                    if (tabAdapter != null) {
                        tabAdapter.updateTabTitle(TabItem.TYPE_UPDATE, "Cập nhật ●");
                    }
                    if (silentAuto) {
                        if (!info.forceUpdate && info.versionCode > 0 && info.versionCode == skippedUpdateVersionCode) {
                            return;
                        }
                        if (playerContainer != null && playerContainer.getVisibility() == View.VISIBLE) {
                            Toast.makeText(MainActivity.this,
                                    "Có bản cập nhật mới v" + info.versionName + " — chọn mục Cập nhật để cài đặt",
                                    Toast.LENGTH_LONG).show();
                            return;
                        }
                        // Auto-download & launch installer automatically when a newer version is published on GitHub
                        startApkDownloadAndInstall(info, true);
                    } else {
                        showUpdateAvailableDialog(info);
                    }
                } else {
                    if (tabAdapter != null) {
                        tabAdapter.updateTabTitle(TabItem.TYPE_UPDATE, "Cập nhật");
                    }
                    if (!silentAuto) {
                        showUpToDateDialog(info);
                    }
                }
            }

            @Override
            public void onError(@NonNull String message) {
                isCheckingUpdate = false;
                if (isFinishing()) return;
                if (!silentAuto) {
                    dismissActiveUpdateDialog();
                    AlertDialog.Builder builder = new AlertDialog.Builder(MainActivity.this, R.style.Theme_Getout_Dialog);
                    builder.setTitle("Không kiểm tra được cập nhật");
                    builder.setMessage("Không thể kết nối GitHub để kiểm tra phiên bản mới.\n\nChi tiết: " + message);
                    builder.setPositiveButton("Thử lại", new DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(DialogInterface dialog, int which) {
                            checkForAppUpdate(false);
                        }
                    });
                    builder.setNegativeButton("Đóng", null);
                    activeUpdateDialog = builder.show();
                }
            }
        });
    }

    private void showCheckingUpdateDialog() {
        dismissActiveUpdateDialog();
        float d = getResources().getDisplayMetrics().density;
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(android.view.Gravity.CENTER_VERTICAL);
        box.setPadding((int) (22 * d), (int) (18 * d), (int) (22 * d), (int) (18 * d));

        ProgressBar pb = new ProgressBar(this);
        box.addView(pb, new LinearLayout.LayoutParams((int) (34 * d), (int) (34 * d)));

        TextView tv = new TextView(this);
        tv.setText("Đang kiểm tra bản cập nhật mới từ GitHub...");
        tv.setTextColor(0xFFFFFFFF);
        tv.setTextSize(14.5f);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = (int) (14 * d);
        box.addView(tv, lp);

        AlertDialog.Builder builder = new AlertDialog.Builder(this, R.style.Theme_Getout_Dialog);
        builder.setTitle("Cập nhật Getout TV");
        builder.setView(box);
        builder.setCancelable(true);
        activeUpdateDialog = builder.show();
    }

    private void showUpdateAvailableDialog(@NonNull final AppUpdater.UpdateInfo info) {
        dismissActiveUpdateDialog();
        StringBuilder msg = new StringBuilder();
        msg.append("Phiên bản hiện tại: v").append(BuildConfig.VERSION_NAME)
                .append(" (Build ").append(BuildConfig.VERSION_CODE).append(")\n");
        msg.append("Phiên bản mới: v").append(info.versionName);
        if (info.versionCode > 0) {
            msg.append(" (Build ").append(info.versionCode).append(")");
        }
        if (!info.changelog.isEmpty()) {
            msg.append("\n\nThay đổi mới:\n").append(info.changelog);
        }

        AlertDialog.Builder builder = new AlertDialog.Builder(this, R.style.Theme_Getout_Dialog);
        builder.setTitle("Có bản cập nhật mới!");
        builder.setMessage(msg.toString());
        builder.setCancelable(!info.forceUpdate);
        builder.setPositiveButton("Tải & Cài đặt ngay", new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int which) {
                startApkDownloadAndInstall(info, false);
            }
        });
        if (!info.forceUpdate) {
            builder.setNegativeButton("Để sau", new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface dialog, int which) {
                    skippedUpdateVersionCode = info.versionCode;
                }
            });
        }
        activeUpdateDialog = builder.show();
    }

    private void showUpToDateDialog(@NonNull final AppUpdater.UpdateInfo info) {
        dismissActiveUpdateDialog();
        StringBuilder msg = new StringBuilder();
        msg.append("Ứng dụng đang ở phiên bản mới nhất!\n\n");
        msg.append("• Hiện tại: v").append(BuildConfig.VERSION_NAME)
                .append(" (Build ").append(BuildConfig.VERSION_CODE).append(")\n");
        msg.append("• Trên GitHub: v").append(info.versionName);
        if (info.versionCode > 0) {
            msg.append(" (Build ").append(info.versionCode).append(")");
        }
        msg.append("\n• Tự động cập nhật: Đã bật (tự kiểm tra & tải mỗi khi mở app)");
        if (!info.changelog.isEmpty()) {
            msg.append("\n\nGhi chú phiên bản:\n").append(info.changelog);
        }

        AlertDialog.Builder builder = new AlertDialog.Builder(this, R.style.Theme_Getout_Dialog);
        builder.setTitle("Đã là bản mới nhất");
        builder.setMessage(msg.toString());
        builder.setPositiveButton("Đóng", null);
        if (!info.apkUrl.isEmpty()) {
            builder.setNeutralButton("Tải lại & Cài lại", new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface dialog, int which) {
                    startApkDownloadAndInstall(info, false);
                }
            });
        }
        activeUpdateDialog = builder.show();
    }

    private void startApkDownloadAndInstall(@NonNull final AppUpdater.UpdateInfo info, final boolean isAuto) {
        if (appUpdater == null || isFinishing()) return;
        dismissActiveUpdateDialog();

        float d = getResources().getDisplayMetrics().density;
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding((int) (22 * d), (int) (14 * d), (int) (22 * d), (int) (12 * d));

        if (!info.changelog.isEmpty()) {
            TextView tvNotes = new TextView(this);
            tvNotes.setText(info.changelog);
            tvNotes.setTextColor(0xFFCBD5E1);
            tvNotes.setTextSize(13f);
            tvNotes.setPadding(0, 0, 0, (int) (12 * d));
            box.addView(tvNotes);
        }

        final ProgressBar progressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setIndeterminate(true);
        progressBar.setMax(100);
        box.addView(progressBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        final TextView tvProgress = new TextView(this);
        tvProgress.setText("Đang kết nối tới GitHub Releases...");
        tvProgress.setTextColor(0xFF00E5FF);
        tvProgress.setTextSize(13.5f);
        LinearLayout.LayoutParams tpLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tpLp.topMargin = (int) (8 * d);
        box.addView(tvProgress, tpLp);

        AlertDialog.Builder builder = new AlertDialog.Builder(this, R.style.Theme_Getout_Dialog);
        builder.setTitle((isAuto ? "Tự động cập nhật lên v" : "Đang tải Getout TV v") + info.versionName);
        builder.setView(box);
        builder.setCancelable(false);
        if (!info.forceUpdate) {
            builder.setNegativeButton("Hủy / Để sau", new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface dialog, int which) {
                    skippedUpdateVersionCode = info.versionCode;
                    appUpdater.cancelDownload();
                }
            });
        }
        activeUpdateDialog = builder.show();

        appUpdater.downloadApk(this, info.apkUrl, new AppUpdater.DownloadCallback() {
            @Override
            public void onProgress(long downloadedBytes, long totalBytes) {
                if (isFinishing()) return;
                if (totalBytes > 0) {
                    int pct = (int) Math.min(100L, (downloadedBytes * 100L) / totalBytes);
                    progressBar.setIndeterminate(false);
                    progressBar.setProgress(pct);
                    tvProgress.setText(String.format(Locale.ROOT,
                            "Đang tải: %d%% (%.1f / %.1f MB)",
                            pct, downloadedBytes / 1048576.0, totalBytes / 1048576.0));
                } else {
                    progressBar.setIndeterminate(true);
                    tvProgress.setText(String.format(Locale.ROOT,
                            "Đang tải: %.1f MB...", downloadedBytes / 1048576.0));
                }
            }

            @Override
            public void onSuccess(@NonNull File apkFile) {
                if (isFinishing()) return;
                dismissActiveUpdateDialog();
                launchApkInstaller(apkFile);
            }

            @Override
            public void onError(@NonNull String message) {
                if (isFinishing()) return;
                dismissActiveUpdateDialog();
                AlertDialog.Builder errBuilder = new AlertDialog.Builder(MainActivity.this, R.style.Theme_Getout_Dialog);
                errBuilder.setTitle("Tải bản cập nhật thất bại");
                errBuilder.setMessage("Không thể tải file APK từ GitHub.\n\nChi tiết: " + message);
                errBuilder.setPositiveButton("Thử lại", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        startApkDownloadAndInstall(info, false);
                    }
                });
                errBuilder.setNegativeButton("Đóng", null);
                activeUpdateDialog = errBuilder.show();
            }
        });
    }

    private void launchApkInstaller(@NonNull File apkFile) {
        try {
            boolean launched = AppUpdater.installApk(this, apkFile);
            if (!launched) {
                pendingInstallApkFile = apkFile;
                Toast.makeText(this,
                        "Vui lòng bật cho phép cài đặt ứng dụng cho Getout TV rồi nhấn Quay lại",
                        Toast.LENGTH_LONG).show();
            } else {
                pendingInstallApkFile = null;
            }
        } catch (Exception e) {
            Log.e(TAG, "Failed to launch APK installer", e);
            Toast.makeText(this, "Lỗi mở trình cài đặt APK: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void dismissActiveUpdateDialog() {
        if (activeUpdateDialog != null) {
            try {
                if (activeUpdateDialog.isShowing()) {
                    activeUpdateDialog.dismiss();
                }
            } catch (Exception ignored) {
            }
            activeUpdateDialog = null;
        }
    }

    // -------------------------------------------------------------
    // Android TV Remote Key Handling
    // -------------------------------------------------------------

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        // If in player mode
        if (playerContainer.getVisibility() == View.VISIBLE) {
            switch (keyCode) {
                case KeyEvent.KEYCODE_BACK:
                    closePlayer();
                    return true;

                case KeyEvent.KEYCODE_MENU:
                case KeyEvent.KEYCODE_INFO:
                case KeyEvent.KEYCODE_BOOKMARK:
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
                        if (currentPlayingItem != null)
                            showOsd(currentPlayingItem.getTitle(), false);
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
                        if (currentPlayingItem != null)
                            showOsd(currentPlayingItem.getTitle(), false);
                    }
                    return true;
            }
            return super.onKeyDown(keyCode, event);
        }

        // If in browse mode
        if ((keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)
                && tvStatus.getVisibility() == View.VISIBLE
                && flatPlayableList.isEmpty()) {
            startupLoadRetryCount = 0;
            loadTabContent(currentTabType, true);
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            showExitConfirm();
            return true;
        }

        return super.onKeyDown(keyCode, event);
    }

    @Override
    public boolean onKeyLongPress(int keyCode, KeyEvent event) {
        if (playerContainer.getVisibility() == View.VISIBLE
                && (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)) {
            okLongPressTriggered = true;
            showPlayerMenuDialog();
            return true;
        }
        return super.onKeyLongPress(keyCode, event);
    }

    @Override
    public boolean onKeyUp(int keyCode, KeyEvent event) {
        if (playerContainer.getVisibility() == View.VISIBLE
                && (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)) {
            if (!okLongPressTriggered && (event == null || !event.isCanceled())) {
                togglePlayPause();
            }
            okLongPressTriggered = false;
            return true;
        }
        return super.onKeyUp(keyCode, event);
    }

    private void togglePlayPause() {
        if (player != null) {
            if (player.isPlaying()) {
                player.pause();
                Toast.makeText(this, "Tạm dừng", Toast.LENGTH_SHORT).show();
            } else {
                player.play();
                Toast.makeText(this, "Tiếp tục phát", Toast.LENGTH_SHORT).show();
            }
        }
        if (currentPlayingItem != null) {
            showOsd(currentPlayingItem.getTitle(), currentPlayingItem.isLive());
        }
    }

    private void showExitConfirm() {
        AlertDialog.Builder builder = new AlertDialog.Builder(this, R.style.Theme_Getout_Dialog);
        builder.setTitle("Thoát Getout TV");
        builder.setMessage("Bạn có chắc chắn muốn thoát ứng dụng không?");
        builder.setPositiveButton("Thoát", new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int which) {
                finish();
            }
        });
        builder.setNegativeButton("Ở lại", null);
        builder.show();
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (!connectivityReceiverRegistered) {
            try {
                registerReceiver(connectivityReceiver, new IntentFilter(ConnectivityManager.CONNECTIVITY_ACTION));
                connectivityReceiverRegistered = true;
            } catch (Throwable ignored) {
            }
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        hideSystemUI();
        // Resume pending APK installation after returning from Android 8+ "Install unknown apps" permission screen
        if (pendingInstallApkFile != null && pendingInstallApkFile.exists()) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || getPackageManager().canRequestPackageInstalls()) {
                File apk = pendingInstallApkFile;
                pendingInstallApkFile = null;
                launchApkInstaller(apk);
            }
        }
        if (player != null && playerContainer.getVisibility() == View.VISIBLE) {
            if (wasPlayingBeforeStop && !activeStreamSources.isEmpty() && currentSourceIndex < activeStreamSources.size()) {
                wasPlayingBeforeStop = false;
                playStreamSource(currentSourceIndex);
            } else {
                player.play();
            }
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        mainHandler.removeCallbacks(videoCodecWatchdogRunnable);
        mainHandler.removeCallbacks(playerAutoRetryRunnable);
        mainHandler.removeCallbacks(startupLoadRetryRunnable);
        if (player != null) {
            player.pause();
        }
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (connectivityReceiverRegistered) {
            try {
                unregisterReceiver(connectivityReceiver);
            } catch (Throwable ignored) {
            }
            connectivityReceiverRegistered = false;
        }
        // Release KitKat hardware MediaCodec cleanly when backgrounded
        if (player != null && playerContainer.getVisibility() == View.VISIBLE) {
            wasPlayingBeforeStop = true;
            player.stop();
        }
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        try {
            Glide.get(this).trimMemory(level);
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onLowMemory() {
        super.onLowMemory();
        try {
            Glide.get(this).clearMemory();
        } catch (Throwable ignored) {
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        mainHandler.removeCallbacks(clockRunnable);
        mainHandler.removeCallbacks(hideOsdRunnable);
        mainHandler.removeCallbacks(videoCodecWatchdogRunnable);
        mainHandler.removeCallbacks(playerAutoRetryRunnable);
        mainHandler.removeCallbacks(startupLoadRetryRunnable);
        mainHandler.removeCallbacks(autoUpdateCheckRunnable);
        dismissActiveUpdateDialog();
        if (appUpdater != null) {
            appUpdater.shutdown();
            appUpdater = null;
        }
        if (player != null) {
            player.release();
            player = null;
        }
    }
}
