package com.linor.vn.getout.ui;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;
import com.google.android.exoplayer2.ext.ffmpeg.FfmpegLibrary;
import com.linor.vn.getout.BuildConfig;
import com.linor.vn.getout.GetOutApplication;
import com.linor.vn.getout.R;
import com.linor.vn.getout.model.MatchItem;
import com.linor.vn.getout.model.SectionItem;
import com.linor.vn.getout.model.TabItem;
import com.linor.vn.getout.network.FootballManager;
import com.linor.vn.getout.update.AppUpdater;
import com.linor.vn.getout.util.AppPreferences;
import com.linor.vn.getout.util.BadStreamTracker;
import com.linor.vn.getout.util.FavoritesManager;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class MainActivity extends AppCompatActivity {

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

    // Sport Filter Chips
    private TextView chipSportAll;
    private TextView chipSportFootball;
    private TextView chipSportBasketball;
    private TextView chipSportVolleyball;
    private TextView chipSportEsports;
    private String activeSportFilter = "all";

    // Focused Match Info Strip
    private TextView tvFocusBadge;
    private TextView tvFocusTitle;
    private TextView tvFocusMeta;
    private View lastFocusedCardView;

    // Controllers & State
    private PlayerController playerController;
    private UpdateController updateController;
    private AppPreferences prefs;
    private final List<MatchItem> flatPlayableList = new ArrayList<>();
    private int currentTabType = TabItem.TYPE_SOCCER;
    private int startupLoadRetryCount = 0;
    private int loadRequestSeq = 0;
    private boolean connectivityReceiverRegistered = false;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());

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

    private final Runnable autoUpdateCheckRunnable = new Runnable() {
        @Override
        public void run() {
            if (!isFinishing() && updateController != null) {
                updateController.checkForUpdate(true);
            }
        }
    };

    private final BroadcastReceiver connectivityReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (isFinishing()) return;
            if (isNetworkConnected()
                    && (playerController == null || !playerController.isOpen())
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
        prefs = AppPreferences.getInstance(this);

        initViews();
        initTabs();
        initSportFilters();
        initControllers();

        loadTabContent(currentTabType, false);
        mainHandler.post(clockRunnable);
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

        rvSections.setLayoutManager(new LinearLayoutManager(this, LinearLayoutManager.VERTICAL, false));
        rvSections.setItemViewCacheSize(2);
        sectionAdapter = new SectionAdapter(
                new ArrayList<SectionItem>(),
                new SectionAdapter.OnMatchItemClickListener() {
                    @Override
                    public void onMatchClick(MatchItem item) {
                        if (playerController != null) {
                            playerController.playItem(item);
                        }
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
                    showSettingsMenuDialog();
                } else if (tab.getType() == TabItem.TYPE_SEARCH) {
                    showSearchDialog();
                } else if (tab.getType() == TabItem.TYPE_UPDATE) {
                    if (updateController != null) {
                        updateController.checkForUpdate(false);
                    }
                } else {
                    currentTabType = tab.getType();
                    startupLoadRetryCount = 0;
                    loadTabContent(currentTabType, false);
                }
            }
        });
        rvTabs.setAdapter(tabAdapter);
    }

    private void initSportFilters() {
        chipSportAll = (TextView) findViewById(R.id.chipSportAll);
        chipSportFootball = (TextView) findViewById(R.id.chipSportFootball);
        chipSportBasketball = (TextView) findViewById(R.id.chipSportBasketball);
        chipSportVolleyball = (TextView) findViewById(R.id.chipSportVolleyball);
        chipSportEsports = (TextView) findViewById(R.id.chipSportEsports);

        bindSportChip(chipSportAll, "all");
        bindSportChip(chipSportFootball, MatchItem.SPORT_FOOTBALL);
        bindSportChip(chipSportBasketball, MatchItem.SPORT_BASKETBALL);
        bindSportChip(chipSportVolleyball, MatchItem.SPORT_VOLLEYBALL);
        bindSportChip(chipSportEsports, MatchItem.SPORT_ESPORTS);
        updateSportChipStates();
    }

    private void bindSportChip(TextView chip, final String sportCode) {
        if (chip == null) return;
        chip.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!sportCode.equals(activeSportFilter)) {
                    activeSportFilter = sportCode;
                    updateSportChipStates();
                    loadTabContent(currentTabType, false);
                }
            }
        });
    }

    private void updateSportChipStates() {
        if (chipSportAll != null) chipSportAll.setSelected("all".equals(activeSportFilter));
        if (chipSportFootball != null) chipSportFootball.setSelected(MatchItem.SPORT_FOOTBALL.equals(activeSportFilter));
        if (chipSportBasketball != null) chipSportBasketball.setSelected(MatchItem.SPORT_BASKETBALL.equals(activeSportFilter));
        if (chipSportVolleyball != null) chipSportVolleyball.setSelected(MatchItem.SPORT_VOLLEYBALL.equals(activeSportFilter));
        if (chipSportEsports != null) chipSportEsports.setSelected(MatchItem.SPORT_ESPORTS.equals(activeSportFilter));
    }

    private void initControllers() {
        playerController = new PlayerController(this, mainHandler, new PlayerController.Host() {
            @Override
            public List<MatchItem> getPlayableList() {
                return flatPlayableList;
            }

            @Override
            public void onPlayerOpened() {
                if (browseContainer != null) {
                    browseContainer.setVisibility(View.INVISIBLE);
                }
            }

            @Override
            public void onPlayerClosed() {
                if (browseContainer != null) {
                    browseContainer.setVisibility(View.VISIBLE);
                }
                if (currentTabType == TabItem.TYPE_FAVORITES) {
                    loadTabContent(TabItem.TYPE_FAVORITES, false);
                }
                if (lastFocusedCardView != null && lastFocusedCardView.getWindowToken() != null && lastFocusedCardView.isShown()) {
                    lastFocusedCardView.requestFocus();
                } else {
                    rvSections.requestFocus();
                }
            }
        });

        updateController = new UpdateController(this, new UpdateController.Host() {
            @Override
            public boolean isNetworkConnected() {
                return MainActivity.this.isNetworkConnected();
            }

            @Override
            public boolean isPlayerOpen() {
                return playerController != null && playerController.isOpen();
            }

            @Override
            public void onUpdateBadgeChanged(boolean hasNewUpdate) {
                if (tabAdapter != null) {
                    tabAdapter.updateTabTitle(TabItem.TYPE_UPDATE, hasNewUpdate ? "Cập nhật ●" : "Cập nhật");
                }
            }
        });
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

    private void showBrowseLoading(boolean visible) {
        if (loadingBox != null) loadingBox.setVisibility(visible ? View.VISIBLE : View.GONE);
        if (progressLoading != null) progressLoading.setVisibility(visible ? View.VISIBLE : View.GONE);
    }

    private void loadTabContent(final int tabType, boolean forceRefresh) {
        mainHandler.removeCallbacks(startupLoadRetryRunnable);
        final int requestId = ++loadRequestSeq;
        showBrowseLoading(true);
        tvStatus.setVisibility(View.GONE);

        FootballManager.getInstance().loadSections(this, tabType, activeSportFilter, forceRefresh,
                new FootballManager.OnDataLoadedListener() {
                    @Override
                    public void onDataLoaded(List<SectionItem> sections) {
                        if (isFinishing() || requestId != loadRequestSeq) return;
                        startupLoadRetryCount = 0;
                        showBrowseLoading(false);
                        applyLoadedSections(sections, buildEmptyMessage(tabType));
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
                        String netHint = isNetworkConnected() ? "" : "\n(Thiết bị chưa có kết nối Wi-Fi/Mạng LAN)";
                        tvStatus.setText("Lỗi kết nối: " + message + netHint + "\nNhấn [OK] để thử lại.");
                        tvStatus.setVisibility(View.VISIBLE);
                    }
                });
    }

    private String buildEmptyMessage(int tabType) {
        if (!"all".equals(activeSportFilter)) {
            return "Không có trận nào thuộc bộ lọc môn thể thao đã chọn.\nChọn [Tất cả] để xem toàn bộ lịch.";
        }
        if (tabType == TabItem.TYPE_FAVORITES) {
            return "Chưa có trận yêu thích hoặc lịch sử xem.\nNhấn giữ nút [OK] trên thẻ bất kỳ để thêm vào Yêu thích.";
        }
        if (tabType == TabItem.TYPE_LIVE_MATCHES) {
            return "Hiện chưa có trận đấu nào đang trực tiếp.\nChọn tab [Bóng đá] để xem toàn bộ lịch thi đấu.";
        }
        return "Không có nội dung. Nhấn [OK] để thử lại.";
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
        if (tvClock != null) tvClock.setText(now);
        if (playerController != null) playerController.updateClockText(now);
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

    // -------------------------------------------------------------
    // Browse Dialogs & Interactive Advanced Settings
    // -------------------------------------------------------------

    private void showItemOptionsDialog(final MatchItem item) {
        if (item == null) return;
        final boolean isFav = FavoritesManager.getInstance(this).isFavorite(item);
        String[] options = new String[]{
                "▶ Phát ngay",
                isFav ? "★ Xóa khỏi Yêu thích" : "☆ Thêm vào Yêu thích",
                "Đóng"
        };
        AlertDialog.Builder builder = new AlertDialog.Builder(this, R.style.Theme_Getout_Dialog);
        builder.setTitle(item.getTitle());
        builder.setItems(options, new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int which) {
                if (which == 0 && playerController != null) {
                    playerController.playItem(item);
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

    private void showSearchDialog() {
        AlertDialog.Builder builder = new AlertDialog.Builder(this, R.style.Theme_Getout_Dialog);
        builder.setTitle("Tìm kiếm trận đấu & BLV");

        FrameLayout wrapper = new FrameLayout(this);
        int padH = (int) (20 * getResources().getDisplayMetrics().density);
        int padV = (int) (10 * getResources().getDisplayMetrics().density);
        wrapper.setPadding(padH, padV, padH, padV);

        final EditText input = new EditText(this);
        input.setHint("Nhập tên đội, giải đấu hoặc BLV (VD: Arsenal, NBA, Xôi Lạc...)");
        input.setTextColor(0xFFFFFFFF);
        input.setHintTextColor(0xFF94A3B8);
        input.setInputType(InputType.TYPE_CLASS_TEXT);
        input.setSingleLine(true);
        wrapper.addView(input, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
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

    private void showSettingsMenuDialog() {
        boolean autoUpd = prefs.isAutoUpdateEnabled();
        String customUrl = prefs.getCustomM3uUrl();
        String customLabel = customUrl.isEmpty() ? "Chưa thiết lập" : "Đã gắn nguồn riêng";

        String[] items = new String[]{
                "🔄 Tự động cập nhật khi mở app: " + (autoUpd ? "BẬT" : "TẮT"),
                "🎞️ Chất lượng video tối đa: " + prefs.getPreferredQualityLabel(),
                "📐 Tỉ lệ khung hình mặc định: " + AppPreferences.getResizeModeLabel(prefs.getResizeMode()),
                "🔗 Nguồn M3U bổ sung (cá nhân): " + customLabel,
                "🔄 Làm mới lịch & nguồn từ GitHub",
                "🧹 Xóa bộ nhớ đệm (Cache ảnh, M3U & lịch sử lỗi)",
                "⬇️ Kiểm tra cập nhật ngay (GitHub)",
                "ℹ️ Thông tin hệ thống & chẩn đoán"
        };

        AlertDialog.Builder builder = new AlertDialog.Builder(this, R.style.Theme_Getout_Dialog);
        builder.setTitle("Cài đặt Getout TV v" + BuildConfig.VERSION_NAME);
        builder.setItems(items, new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int which) {
                switch (which) {
                    case 0:
                        boolean next = !prefs.isAutoUpdateEnabled();
                        prefs.setAutoUpdateEnabled(next);
                        Toast.makeText(MainActivity.this,
                                "Tự động cập nhật: " + (next ? "Đã bật" : "Đã tắt"),
                                Toast.LENGTH_SHORT).show();
                        showSettingsMenuDialog();
                        break;
                    case 1:
                        if (playerController != null) playerController.showQualityPickerDialog();
                        break;
                    case 2:
                        int nextMode = prefs.cycleResizeMode();
                        if (playerController != null) playerController.applyResizeMode(nextMode);
                        Toast.makeText(MainActivity.this,
                                "Tỉ lệ khung hình: " + AppPreferences.getResizeModeLabel(nextMode),
                                Toast.LENGTH_SHORT).show();
                        showSettingsMenuDialog();
                        break;
                    case 3:
                        showCustomM3uDialog();
                        break;
                    case 4:
                        BadStreamTracker.getInstance().clear();
                        startupLoadRetryCount = 0;
                        loadTabContent(currentTabType, true);
                        Toast.makeText(MainActivity.this, "Đang tải lại nguồn động & lịch mới nhất...", Toast.LENGTH_SHORT).show();
                        break;
                    case 5:
                        clearAllCaches();
                        break;
                    case 6:
                        if (updateController != null) updateController.checkForUpdate(false);
                        break;
                    case 7:
                        showDiagnosticsDialog();
                        break;
                }
            }
        });
        builder.setNegativeButton("Đóng", null);
        builder.show();
    }

    private void showCustomM3uDialog() {
        AlertDialog.Builder builder = new AlertDialog.Builder(this, R.style.Theme_Getout_Dialog);
        builder.setTitle("Nguồn M3U cá nhân (tùy chọn)");

        FrameLayout wrapper = new FrameLayout(this);
        int padH = (int) (20 * getResources().getDisplayMetrics().density);
        int padV = (int) (10 * getResources().getDisplayMetrics().density);
        wrapper.setPadding(padH, padV, padH, padV);

        final EditText input = new EditText(this);
        input.setHint("https://example.com/playlist.m3u");
        input.setText(prefs.getCustomM3uUrl());
        input.setTextColor(0xFFFFFFFF);
        input.setHintTextColor(0xFF94A3B8);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        input.setSingleLine(true);
        wrapper.addView(input, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        builder.setView(wrapper);

        builder.setPositiveButton("Lưu & Tải lại", new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int which) {
                String url = input.getText().toString().trim();
                if (!url.isEmpty() && !url.startsWith("http://") && !url.startsWith("https://")) {
                    Toast.makeText(MainActivity.this, "Link M3U phải bắt đầu bằng http:// hoặc https://", Toast.LENGTH_LONG).show();
                    return;
                }
                prefs.setCustomM3uUrl(url);
                loadTabContent(currentTabType, true);
                Toast.makeText(MainActivity.this,
                        url.isEmpty() ? "Đã xóa nguồn M3U cá nhân" : "Đã lưu nguồn M3U cá nhân",
                        Toast.LENGTH_SHORT).show();
            }
        });
        builder.setNeutralButton("Xóa nguồn", new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int which) {
                prefs.setCustomM3uUrl("");
                loadTabContent(currentTabType, true);
                Toast.makeText(MainActivity.this, "Đã xóa nguồn M3U cá nhân", Toast.LENGTH_SHORT).show();
            }
        });
        builder.setNegativeButton("Hủy", null);
        builder.show();
    }

    private void clearAllCaches() {
        FootballManager.getInstance().clearCache(this);
        BadStreamTracker.getInstance().clear();
        try {
            Glide.get(this).clearMemory();
            new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        Glide.get(getApplicationContext()).clearDiskCache();
                    } catch (Throwable ignored) {
                    }
                }
            }).start();
        } catch (Throwable ignored) {
        }
        Toast.makeText(this, "Đã xóa toàn bộ bộ nhớ đệm. Đang tải lại dữ liệu...", Toast.LENGTH_SHORT).show();
        loadTabContent(currentTabType, true);
    }

    private void showDiagnosticsDialog() {
        boolean ffmpegAudio = false;
        try {
            ffmpegAudio = FfmpegLibrary.isAvailable();
        } catch (Throwable ignored) {
        }
        boolean hevcHw = playerController != null && playerController.isHevcHardwareSupported();
        AlertDialog.Builder builder = new AlertDialog.Builder(this, R.style.Theme_Getout_Dialog);
        builder.setTitle("Thông tin hệ thống • v" + BuildConfig.VERSION_NAME);
        builder.setMessage("Phiên bản: " + BuildConfig.VERSION_NAME + " (Build " + BuildConfig.VERSION_CODE + ")\n"
                + "Android API: " + Build.VERSION.SDK_INT + " (" + Build.MODEL + ")\n"
                + "Kho GitHub: " + AppUpdater.GITHUB_OWNER + "/" + AppUpdater.GITHUB_REPO + "\n\n"
                + "• Nguồn lịch thi đấu: " + FootballManager.getInstance().getActiveSourcesSummary() + "\n"
                + "• TLS Engine: " + GetOutApplication.getTlsEngineStatus() + "\n"
                + "• Bảo mật OTA: HTTPS xác thực (Root CA tích hợp + SHA-256)\n"
                + "• SmartDNS: System + DoH (1.1.1.1 / 8.8.8.8) + Anycast + No-Proxy\n"
                + "• FFmpeg Audio (AC3/E-AC3/DTS): " + (ffmpegAudio ? "Đã kích hoạt" : "Chưa sẵn sàng") + "\n"
                + "• Giải mã H.265/HEVC phần cứng: " + (hevcHw ? "Có hỗ trợ" : "Không (Tự chuyển Server H.264)") + "\n"
                + "• Smart Failover: Đang ghi nhận " + BadStreamTracker.getInstance().size() + " link lỗi gần đây\n"
                + "• Tối ưu 1GB RAM: Buffer 8MB, Glide RGB_565, Single DEX");
        builder.setPositiveButton("Đóng", null);
        builder.show();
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

    // -------------------------------------------------------------
    // Remote Key Routing & Lifecycle
    // -------------------------------------------------------------

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (playerController != null && playerController.isOpen()) {
            if (playerController.onKeyDown(keyCode, event)) {
                return true;
            }
            return super.onKeyDown(keyCode, event);
        }

        if (keyCode == KeyEvent.KEYCODE_MENU) {
            startupLoadRetryCount = 0;
            loadTabContent(currentTabType, true);
            Toast.makeText(this, "Đang làm mới lịch thi đấu...", Toast.LENGTH_SHORT).show();
            return true;
        }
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
        if (playerController != null && playerController.onKeyLongPress(keyCode, event)) {
            return true;
        }
        return super.onKeyLongPress(keyCode, event);
    }

    @Override
    public boolean onKeyUp(int keyCode, KeyEvent event) {
        if (playerController != null && playerController.onKeyUp(keyCode, event)) {
            return true;
        }
        return super.onKeyUp(keyCode, event);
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
        if (updateController != null) updateController.onResume();
        if (playerController != null) playerController.onResume();
    }

    @Override
    protected void onPause() {
        super.onPause();
        mainHandler.removeCallbacks(startupLoadRetryRunnable);
        if (playerController != null) playerController.onPause();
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
        if (playerController != null) playerController.onStop();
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
        mainHandler.removeCallbacks(startupLoadRetryRunnable);
        mainHandler.removeCallbacks(autoUpdateCheckRunnable);
        if (updateController != null) {
            updateController.shutdown();
            updateController = null;
        }
        if (playerController != null) {
            playerController.release();
            playerController = null;
        }
    }
}
