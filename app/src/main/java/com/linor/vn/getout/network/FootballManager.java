package com.linor.vn.getout.network;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import com.linor.vn.getout.model.Channel;
import com.linor.vn.getout.model.MatchItem;
import com.linor.vn.getout.model.SectionItem;
import com.linor.vn.getout.model.StreamSource;
import com.linor.vn.getout.util.FavoritesManager;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

public class FootballManager {
    private static final String TAG = "FootballManager";
    private static final String CACHE_FILE_PREFIX = "m3u_pl_";
    private static final long MEMORY_CACHE_TTL_MS = 90_000L;
    private static final long STALE_LIVE_THRESHOLD_MS = 3L * 24 * 60 * 60 * 1000L;
    private static final long HALF_YEAR_MS = 180L * 24 * 60 * 60 * 1000L;
    private static final int MAX_SPOTLIGHT_LIVE = 25;

    private static final String[][] FOOTBALL_M3U_CANDIDATES = new String[][]{
            new String[]{"http://9.thethao9.workers.dev/", "https://9.thethao9.workers.dev/"},
            new String[]{"https://thtt.pages.dev/tttt.m3u", "http://thtt.pages.dev/tttt.m3u"}
    };

    private static final String[] FOOTBALL_SOURCE_LABELS = new String[]{
            "thethao9",
            "thtt.pages.dev"
    };

    private static final String UA_CHROME = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36";

    public interface OnDataLoadedListener {
        void onDataLoaded(List<SectionItem> sections);
        void onError(String message);
    }

    public interface OnStreamResolvedListener {
        void onStreamResolved(String streamUrl);
        void onError(String message);
    }

    public interface OnStreamSourcesResolvedListener {
        void onSourcesResolved(List<StreamSource> sources);
        void onError(String message);
    }

    private static FootballManager instance;
    private final OkHttpClient httpClient;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService ioExecutor;
    private final Object cacheLock = new Object();
    private Map<String, List<MatchItem>> cachedGrouped = new LinkedHashMap<>();
    private List<MatchItem> cachedAllMatches = new ArrayList<>();
    private long lastFetchMillis = 0L;

    private FootballManager() {
        this.httpClient = ApiClient.getOkHttpClient();
        this.ioExecutor = Executors.newFixedThreadPool(3, new ThreadFactory() {
            private int idx = 1;

            @Override
            public Thread newThread(Runnable r) {
                Thread t = new Thread(r, "GetoutIO-" + (idx++));
                t.setDaemon(true);
                return t;
            }
        });
    }

    public static synchronized FootballManager getInstance() {
        if (instance == null) {
            instance = new FootballManager();
        }
        return instance;
    }

    public void loadSections(Context context, int tabType, OnDataLoadedListener listener) {
        loadSections(context, tabType, false, listener);
    }

    /**
     * Loads football matches from the 2 configured M3U sources with 90s memory cache + offline disk cache.
     */
    public void loadSections(final Context context, final int tabType, final boolean forceRefresh, final OnDataLoadedListener listener) {
        ioExecutor.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    final List<SectionItem> sections = new ArrayList<>();

                    if (tabType == 6) { // Yêu thích
                        List<MatchItem> favs = FavoritesManager.getInstance(context).getFavorites();
                        if (favs != null && !favs.isEmpty()) {
                            sections.add(new SectionItem("⭐ TRẬN ĐẤU YÊU THÍCH", favs));
                        }
                        deliverSections(listener, sections);
                        return;
                    }

                    final String[] lastError = new String[]{""};
                    Map<String, List<MatchItem>> grouped = getOrFetchGrouped(context, forceRefresh, lastError);
                    if (grouped.isEmpty()) {
                        if (!lastError[0].isEmpty()) {
                            final String err = lastError[0];
                            mainHandler.post(new Runnable() {
                                @Override
                                public void run() {
                                    if (listener != null) {
                                        listener.onError(err);
                                    }
                                }
                            });
                            return;
                        }
                        deliverSections(listener, sections);
                        return;
                    }

                    if (tabType == 1) { // Trực tiếp: chỉ lấy trận đang LIVE, nhóm có nhiều trận LIVE lên đầu
                        List<Map.Entry<String, List<MatchItem>>> liveGroups = new ArrayList<>();
                        for (Map.Entry<String, List<MatchItem>> entry : grouped.entrySet()) {
                            List<MatchItem> liveItems = filterByLive(entry.getValue(), true);
                            if (!liveItems.isEmpty()) {
                                liveGroups.add(new HashMap.SimpleEntry<>(entry.getKey(), liveItems));
                            }
                        }
                        Collections.sort(liveGroups, new Comparator<Map.Entry<String, List<MatchItem>>>() {
                            @Override
                            public int compare(Map.Entry<String, List<MatchItem>> a, Map.Entry<String, List<MatchItem>> b) {
                                return Integer.compare(b.getValue().size(), a.getValue().size());
                            }
                        });
                        for (Map.Entry<String, List<MatchItem>> entry : liveGroups) {
                            sections.add(new SectionItem("🔴 " + entry.getKey() + " • Trực tiếp", entry.getValue()));
                        }
                    } else { // Bóng đá: Spotlight ĐANG TRỰC TIẾP lên đầu + các nhóm ưu tiên có trận LIVE
                        List<MatchItem> spotlightLive = buildSpotlightLive(grouped);
                        if (!spotlightLive.isEmpty()) {
                            sections.add(new SectionItem("🔴 ĐANG TRỰC TIẾP", spotlightLive));
                        }

                        List<Map.Entry<String, List<MatchItem>>> orderedGroups = new ArrayList<>(grouped.entrySet());
                        Collections.sort(orderedGroups, new Comparator<Map.Entry<String, List<MatchItem>>>() {
                            @Override
                            public int compare(Map.Entry<String, List<MatchItem>> a, Map.Entry<String, List<MatchItem>> b) {
                                int liveA = countLive(a.getValue());
                                int liveB = countLive(b.getValue());
                                if ((liveA > 0) != (liveB > 0)) {
                                    return liveA > 0 ? -1 : 1;
                                }
                                if (liveA != liveB) {
                                    return Integer.compare(liveB, liveA);
                                }
                                return Integer.compare(b.getValue().size(), a.getValue().size());
                            }
                        });

                        for (Map.Entry<String, List<MatchItem>> entry : orderedGroups) {
                            List<MatchItem> items = entry.getValue();
                            if (items != null && !items.isEmpty()) {
                                sections.add(new SectionItem(entry.getKey(), items));
                            }
                        }
                    }

                    deliverSections(listener, sections);

                } catch (Exception e) {
                    Log.e(TAG, "Error loading football sections", e);
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (listener != null) {
                                listener.onError("Không thể tải dữ liệu bóng đá. Vui lòng thử lại.");
                            }
                        }
                    });
                }
            }
        });
    }

    private Map<String, List<MatchItem>> getOrFetchGrouped(Context context, boolean forceRefresh, String[] lastError) {
        long now = System.currentTimeMillis();
        synchronized (cacheLock) {
            if (!forceRefresh && !cachedGrouped.isEmpty() && (now - lastFetchMillis) < MEMORY_CACHE_TTL_MS) {
                return cachedGrouped;
            }
        }

        Map<String, List<MatchItem>> fresh = fetchFootballM3uGroups(context, lastError);
        if (!fresh.isEmpty()) {
            List<MatchItem> flat = new ArrayList<>();
            for (List<MatchItem> items : fresh.values()) {
                flat.addAll(items);
            }
            synchronized (cacheLock) {
                cachedGrouped = fresh;
                cachedAllMatches = flat;
                lastFetchMillis = System.currentTimeMillis();
            }
            return fresh;
        }

        // If forceRefresh failed due to transient network error, fall back to last in-memory cache if available
        synchronized (cacheLock) {
            if (!cachedGrouped.isEmpty()) {
                return cachedGrouped;
            }
        }
        return fresh;
    }

    private List<MatchItem> buildSpotlightLive(Map<String, List<MatchItem>> grouped) {
        List<MatchItem> candidates = new ArrayList<>();
        Set<String> seenMatchKeys = new HashSet<>();
        for (List<MatchItem> list : grouped.values()) {
            for (MatchItem item : list) {
                if (!item.isLive()) continue;
                String normKey = normalizePoolKey(item.getTitle());
                if (!normKey.isEmpty() && seenMatchKeys.add(normKey)) {
                    candidates.add(item);
                }
            }
        }
        Collections.sort(candidates, new Comparator<MatchItem>() {
            @Override
            public int compare(MatchItem a, MatchItem b) {
                int rankA = bestSourceRank(a);
                int rankB = bestSourceRank(b);
                if (rankA != rankB) {
                    return Integer.compare(rankA, rankB);
                }
                int svCompare = Integer.compare(b.getStreamSources().size(), a.getStreamSources().size());
                if (svCompare != 0) {
                    return svCompare;
                }
                long ta = a.getStartTimeMillis() > 0 ? a.getStartTimeMillis() : Long.MAX_VALUE;
                long tb = b.getStartTimeMillis() > 0 ? b.getStartTimeMillis() : Long.MAX_VALUE;
                return Long.compare(ta, tb);
            }
        });
        if (candidates.size() > MAX_SPOTLIGHT_LIVE) {
            return new ArrayList<>(candidates.subList(0, MAX_SPOTLIGHT_LIVE));
        }
        return candidates;
    }

    private static int countLive(List<MatchItem> items) {
        if (items == null) return 0;
        int c = 0;
        for (MatchItem item : items) {
            if (item.isLive()) c++;
        }
        return c;
    }

    private static int bestSourceRank(MatchItem item) {
        if (item == null || item.getStreamSources().isEmpty()) return 99;
        StreamSource first = item.getStreamSources().get(0);
        return rankStreamUrl(first.getUrl(), first.getLabel());
    }

    private static int rankStreamUrl(String url, String hintText) {
        String u = url != null ? url.toLowerCase(Locale.ROOT) : "";
        String h = hintText != null ? hintText.toLowerCase(Locale.ROOT) : "";
        if (u.contains("pull1.digitalcdn.net") || u.contains("127.0.0.1") || u.contains("localhost")) {
            return 4;
        }
        boolean isHls = u.contains(".m3u8") || u.contains("m3u8");
        boolean isFlv = u.contains(".flv");
        boolean isGeo = h.contains("[geo]");
        if (isHls && !isGeo) return 0;
        if (isHls) return 1;
        if (!isFlv) return 2;
        return 3;
    }

    private static boolean isKnownLoopbackUrl(String url) {
        if (url == null) return true;
        String lower = url.toLowerCase(Locale.ROOT);
        return lower.contains("pull1.digitalcdn.net")
                || lower.contains("://127.0.0.1")
                || lower.contains("://localhost");
    }

    private static String normalizePoolKey(String title) {
        if (title == null) return "";
        return title.replaceAll("\\s*\\([^)]*\\)\\s*$", "").trim().toLowerCase(Locale.ROOT);
    }

    private static boolean isNetworkConnected(Context context) {
        if (context == null) return true;
        try {
            ConnectivityManager cm = (ConnectivityManager) context.getApplicationContext()
                    .getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm != null) {
                NetworkInfo info = cm.getActiveNetworkInfo();
                return info != null && info.isConnected();
            }
        } catch (Throwable ignored) {
        }
        return true;
    }

    private Map<String, List<MatchItem>> fetchFootballM3uGroups(final Context context, final String[] lastError) {
        final Map<String, List<MatchItem>> grouped = new LinkedHashMap<>();
        final Map<String, MatchItem> matchByGroupAndTitle = new HashMap<>();
        final Map<String, List<StreamSource>> crossSourcePool = new HashMap<>();
        final Map<MatchItem, String> itemToPoolKey = new HashMap<>();
        final Set<String> seenUrls = new HashSet<>();
        final String[] rawPlaylists = new String[FOOTBALL_M3U_CANDIDATES.length];
        final boolean online = isNetworkConnected(context);

        if (!online && context != null) {
            boolean hasAnyCache = false;
            for (int i = 0; i < FOOTBALL_M3U_CANDIDATES.length; i++) {
                String cached = loadCachedPlaylist(context, "pl_" + i);
                if (cached != null && cached.contains("#EXTINF")) {
                    rawPlaylists[i] = cached;
                    hasAnyCache = true;
                }
            }
            if (hasAnyCache) {
                Log.i(TAG, "Device offline -> serving cached playlists immediately");
            }
        }

        if (online || (rawPlaylists[0] == null && rawPlaylists[1] == null)) {
            final CountDownLatch latch = new CountDownLatch(FOOTBALL_M3U_CANDIDATES.length);
            for (int i = 0; i < FOOTBALL_M3U_CANDIDATES.length; i++) {
                final int idx = i;
                final String[] candidates = FOOTBALL_M3U_CANDIDATES[i];
                ioExecutor.execute(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            for (String url : candidates) {
                                String body = downloadPlaylist(url, lastError);
                                if (body != null && body.contains("#EXTINF")) {
                                    rawPlaylists[idx] = body;
                                    saveCachedPlaylist(context, "pl_" + idx, body);
                                    break;
                                }
                            }
                            if (rawPlaylists[idx] == null && context != null) {
                                String cached = loadCachedPlaylist(context, "pl_" + idx);
                                if (cached != null && cached.contains("#EXTINF")) {
                                    rawPlaylists[idx] = cached;
                                }
                            }
                        } catch (Exception e) {
                            Log.w(TAG, "Failed to fetch M3U group " + idx, e);
                        } finally {
                            latch.countDown();
                        }
                    }
                });
            }

            try {
                latch.await(25, TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {
            }
        }

        Pattern timeDatePattern = Pattern.compile("(\\d{1,2}:\\d{2}(?:\\s+\\d{1,2}/\\d{1,2})?)");
        SimpleDateFormat parseDt = new SimpleDateFormat("HH:mm dd/MM yyyy", Locale.getDefault());
        long nowMs = System.currentTimeMillis();
        String currentYear = new SimpleDateFormat("yyyy", Locale.getDefault()).format(new Date(nowMs));

        for (int i = 0; i < rawPlaylists.length; i++) {
            String m3u = rawPlaylists[i];
            rawPlaylists[i] = null; // Release raw string reference immediately for 1GB RAM GC
            if (m3u == null || m3u.isEmpty()) continue;
            String sourceLabel = FOOTBALL_SOURCE_LABELS[i];

            List<Channel> channels = M3uParser.parse(m3u);
            m3u = null;
            for (Channel ch : channels) {
                String streamUrl = ch.getStreamUrl();
                if (streamUrl == null || streamUrl.isEmpty() || streamUrl.contains("no-signal")) continue;
                if (!streamUrl.startsWith("http://") && !streamUrl.startsWith("https://")) continue;

                String grp = ch.getGroup();
                if (grp == null || grp.isEmpty() || grp.startsWith("Updated")) continue;

                String rawName = ch.getName() != null ? ch.getName().trim() : "";
                boolean isLive = rawName.contains("🟢") || rawName.contains("🔴")
                        || rawName.toUpperCase(Locale.ROOT).contains("LIVE");

                String timeStr = isLive ? "LIVE" : "00:00";
                long startMs = 0;
                Matcher tm = timeDatePattern.matcher(rawName);
                if (tm.find()) {
                    timeStr = tm.group(1).trim();
                    if (timeStr.contains(" ")) {
                        try {
                            Date d = parseDt.parse(timeStr + " " + currentYear);
                            if (d != null) {
                                long parsedMs = d.getTime();
                                long diff = parsedMs - nowMs;
                                if (diff < -HALF_YEAR_MS) {
                                    Calendar cal = Calendar.getInstance();
                                    cal.setTimeInMillis(parsedMs);
                                    cal.add(Calendar.YEAR, 1);
                                    parsedMs = cal.getTimeInMillis();
                                } else if (diff > HALF_YEAR_MS) {
                                    Calendar cal = Calendar.getInstance();
                                    cal.setTimeInMillis(parsedMs);
                                    cal.add(Calendar.YEAR, -1);
                                    parsedMs = cal.getTimeInMillis();
                                }
                                startMs = parsedMs;
                            }
                        } catch (Exception ignored) {
                        }
                    }
                }

                // Demote stale LIVE entries older than 3 days (e.g. old dead 404 channels left in M3U)
                if (isLive && startMs > 0 && (nowMs - startMs) > STALE_LIVE_THRESHOLD_MS) {
                    isLive = false;
                }
                boolean isUpcomingSoon = !isLive && rawName.contains("🟡");

                String cleanTitle = rawName
                        .replaceAll("^[🟢🔴🟡⚪⚽🔥\\s]+", "")
                        .replaceAll("^\\d{1,2}:\\d{2}(?:\\s+\\d{1,2}/\\d{1,2})?\\s*", "")
                        .replaceAll("^[⚽🔥\\s]+", "")
                        .trim();
                if (cleanTitle.isEmpty()) cleanTitle = rawName;

                String baseTitle = cleanTitle
                        .replaceAll("(?i)\\s*\\[(fhd|hd|sd|hls|flv|geo|live)\\]", "")
                        .trim();
                if (baseTitle.isEmpty()) baseTitle = cleanTitle;

                boolean isHls = streamUrl.toLowerCase(Locale.ROOT).contains(".m3u8");
                boolean isGeo = rawName.toLowerCase(Locale.ROOT).contains("[geo]");
                String fmtTag = (isHls ? "HLS" : (streamUrl.toLowerCase(Locale.ROOT).contains(".flv") ? "FLV" : "Stream"))
                        + (isGeo ? " • GEO" : "");

                // Pool across all BLV sources for the same match so every card has working fallbacks
                String matchPoolKey = normalizePoolKey(baseTitle);
                if (!matchPoolKey.isEmpty() && !isKnownLoopbackUrl(streamUrl)) {
                    List<StreamSource> pool = crossSourcePool.get(matchPoolKey);
                    if (pool == null) {
                        pool = new ArrayList<>();
                        crossSourcePool.put(matchPoolKey, pool);
                    }
                    boolean urlInPool = false;
                    for (StreamSource ps : pool) {
                        if (streamUrl.equals(ps.getUrl())) {
                            urlInPool = true;
                            break;
                        }
                    }
                    if (!urlInPool) {
                        StreamSource poolSrc = new StreamSource("Dự phòng • " + grp + " (" + fmtTag + ")", streamUrl, "", ch.getReferer(), ch.getUserAgent());
                        pool.add(poolSrc);
                    }
                }

                String dedupKey = grp + "|" + baseTitle + "|" + timeStr;
                MatchItem existing = matchByGroupAndTitle.get(dedupKey);
                if (existing != null) {
                    if (!seenUrls.contains(streamUrl)) {
                        seenUrls.add(streamUrl);
                        int serverNum = existing.getStreamSources().size() + 1;
                        StreamSource newSrc = new StreamSource("Server " + serverNum + " • " + sourceLabel + " (" + fmtTag + ")", streamUrl, "", ch.getReferer(), ch.getUserAgent());
                        existing.addStreamSource(newSrc);
                        if (isLive && !existing.isLive()) {
                            existing.setLive(true);
                            existing.setUpcomingSoon(false);
                        } else if (isUpcomingSoon && !existing.isLive()) {
                            existing.setUpcomingSoon(true);
                        }
                    }
                    continue;
                }

                if (seenUrls.contains(streamUrl)) continue;
                seenUrls.add(streamUrl);

                MatchItem item = MatchItem.createMatch(
                        baseTitle,
                        grp,
                        timeStr,
                        isLive,
                        "",
                        "",
                        "",
                        "",
                        streamUrl,
                        "",
                        grp
                );
                item.setUpcomingSoon(isUpcomingSoon);
                item.setSourceProvider("football_m3u");
                item.setPosterUrl(ch.getLogoUrl());
                item.setReferer(ch.getReferer());
                item.setUserAgent(ch.getUserAgent());
                item.setStartTimeMillis(startMs);
                item.addStreamSource(new StreamSource("Server 1 • " + sourceLabel + " (" + fmtTag + ")", streamUrl, "", ch.getReferer(), ch.getUserAgent()));

                itemToPoolKey.put(item, matchPoolKey);
                matchByGroupAndTitle.put(dedupKey, item);

                List<MatchItem> list = grouped.get(grp);
                if (list == null) {
                    list = new ArrayList<>();
                    grouped.put(grp, list);
                }
                list.add(item);
            }
        }

        // Rank cross-source pools (clean HLS first, GEO/FLV later)
        Comparator<StreamSource> sourceRankComparator = new Comparator<StreamSource>() {
            @Override
            public int compare(StreamSource a, StreamSource b) {
                return Integer.compare(
                        rankStreamUrl(a.getUrl(), a.getLabel()),
                        rankStreamUrl(b.getUrl(), b.getLabel()));
            }
        };
        for (List<StreamSource> pool : crossSourcePool.values()) {
            Collections.sort(pool, sourceRankComparator);
        }

        // Append up to 4 cross-BLV backup servers, rank each card's servers (HLS first, demote FLV/loopback), and sort chronologically
        for (List<MatchItem> list : grouped.values()) {
            for (MatchItem item : list) {
                String pKey = itemToPoolKey.get(item);
                List<StreamSource> pool = (pKey != null) ? crossSourcePool.get(pKey) : null;
                if (pool != null && pool.size() > 1) {
                    int added = 0;
                    for (StreamSource backup : pool) {
                        boolean dup = false;
                        for (StreamSource own : item.getStreamSources()) {
                            if (backup.getUrl().equals(own.getUrl())) {
                                dup = true;
                                break;
                            }
                        }
                        if (!dup) {
                            item.addStreamSource(backup);
                            added++;
                            if (added >= 4) break;
                        }
                    }
                }
                List<StreamSource> sources = item.getStreamSources();
                if (sources.size() > 1) {
                    Collections.sort(sources, sourceRankComparator);
                }
                if (!sources.isEmpty()) {
                    StreamSource primary = sources.get(0);
                    item.setStreamUrl(primary.getUrl());
                    item.setReferer(primary.getReferer());
                    item.setUserAgent(primary.getUserAgent());
                }
            }
            sortMatchesByTime(list);
        }

        return grouped;
    }

    private String downloadPlaylist(String urlStr, String[] lastError) {
        // 1. Try OkHttp (SmartDns + Anycast fallback, 4s connect per IP so multi-IP stays fast)
        String firstOkBody = executeOkHttp(urlStr, false, lastError);
        if (firstOkBody != null) {
            return firstOkBody;
        }

        // 2. Retry OkHttp bypassing any broken TV system Wi-Fi HTTP proxy
        String noProxyBody = executeOkHttp(urlStr, true, lastError);
        if (noProxyBody != null) {
            return noProxyBody;
        }

        // 3. Fallback to HttpURLConnection (NO_PROXY)
        HttpURLConnection conn = null;
        try {
            URL url = new URL(urlStr);
            conn = (HttpURLConnection) url.openConnection(Proxy.NO_PROXY);
            conn.setConnectTimeout(5000);
            conn.setReadTimeout(8000);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("User-Agent", UA_CHROME);
            if (conn.getResponseCode() == 200) {
                InputStream is = conn.getInputStream();
                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = is.read(buf)) != -1) {
                    baos.write(buf, 0, n);
                }
                is.close();
                String body = new String(baos.toByteArray(), "UTF-8");
                if (body.contains("#EXTINF")) {
                    return body;
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "HttpURLConnection failed for " + urlStr + ": " + e.getMessage());
            recordError(lastError, urlStr + " -> " + describeException(e));
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
        return null;
    }

    private String executeOkHttp(String urlStr, boolean bypassProxy, String[] lastError) {
        try {
            OkHttpClient.Builder b = httpClient.newBuilder()
                    .connectTimeout(4, TimeUnit.SECONDS)
                    .readTimeout(8, TimeUnit.SECONDS)
                    .followRedirects(true)
                    .followSslRedirects(true);
            if (bypassProxy) {
                b.proxy(Proxy.NO_PROXY);
            }
            Request req = new Request.Builder()
                    .url(urlStr)
                    .header("User-Agent", UA_CHROME)
                    .build();
            try (Response resp = b.build().newCall(req).execute()) {
                if (resp.isSuccessful() && resp.body() != null) {
                    String body = resp.body().string();
                    if (body != null && body.contains("#EXTINF")) {
                        return body;
                    }
                } else {
                    recordError(lastError, urlStr + " -> HTTP " + resp.code());
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "OkHttp(noProxy=" + bypassProxy + ") failed for " + urlStr + ": " + describeException(e));
            recordError(lastError, urlStr + " -> " + describeException(e));
        }
        return null;
    }

    private static String describeException(Throwable e) {
        if (e == null) return "Unknown error";
        String base = e.getClass().getSimpleName() + ": " + e.getMessage();
        Throwable root = e.getCause();
        int depth = 0;
        while (root != null && root.getCause() != null && root.getCause() != root && depth < 6) {
            root = root.getCause();
            depth++;
        }
        if (root != null && root != e && root.getMessage() != null && !base.contains(root.getMessage())) {
            base += " (" + root.getMessage() + ")";
        }
        return base;
    }

    private static void recordError(String[] lastError, String msg) {
        if (lastError == null || lastError.length == 0 || msg == null) return;
        synchronized (lastError) {
            if (lastError[0] == null || lastError[0].isEmpty()) {
                lastError[0] = msg;
            } else if (!lastError[0].contains(msg) && lastError[0].length() < 260) {
                lastError[0] = lastError[0] + "\n" + msg;
            }
        }
    }

    private void saveCachedPlaylist(Context context, String key, String content) {
        if (context == null || content == null || content.isEmpty()) return;
        try {
            File file = new File(context.getApplicationContext().getCacheDir(), CACHE_FILE_PREFIX + key + ".m3u");
            try (FileOutputStream fos = new FileOutputStream(file)) {
                fos.write(content.getBytes("UTF-8"));
            }
        } catch (Exception ignored) {
        }
    }

    private String loadCachedPlaylist(Context context, String key) {
        if (context == null) return null;
        try {
            File file = new File(context.getApplicationContext().getCacheDir(), CACHE_FILE_PREFIX + key + ".m3u");
            if (!file.exists() || file.length() <= 0) return null;
            try (FileInputStream fis = new FileInputStream(file)) {
                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = fis.read(buf)) != -1) {
                    baos.write(buf, 0, n);
                }
                return new String(baos.toByteArray(), "UTF-8");
            }
        } catch (Exception ignored) {
            return null;
        }
    }

    private void sortMatchesByTime(List<MatchItem> list) {
        if (list == null || list.size() <= 1) return;
        Collections.sort(list, new Comparator<MatchItem>() {
            @Override
            public int compare(MatchItem a, MatchItem b) {
                if (a.isLive() != b.isLive()) {
                    return a.isLive() ? -1 : 1;
                }
                if (a.isUpcomingSoon() != b.isUpcomingSoon()) {
                    return a.isUpcomingSoon() ? -1 : 1;
                }
                long ta = a.getStartTimeMillis() > 0 ? a.getStartTimeMillis() : Long.MAX_VALUE;
                long tb = b.getStartTimeMillis() > 0 ? b.getStartTimeMillis() : Long.MAX_VALUE;
                return Long.compare(ta, tb);
            }
        });
    }

    private List<MatchItem> filterByLive(List<MatchItem> source, boolean wantLive) {
        List<MatchItem> out = new ArrayList<>();
        if (source == null) return out;
        for (MatchItem m : source) {
            if (m.isLive() == wantLive) {
                out.add(m);
            }
        }
        sortMatchesByTime(out);
        return out;
    }

    private void deliverSections(final OnDataLoadedListener listener, final List<SectionItem> sections) {
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                if (listener != null) {
                    listener.onDataLoaded(sections);
                }
            }
        });
    }

    // =========================================================================
    // Stream resolution & Search
    // =========================================================================
    public void resolveItemStreams(MatchItem item, final OnStreamSourcesResolvedListener listener) {
        if (item != null && !item.getStreamSources().isEmpty()) {
            final List<StreamSource> sources = new ArrayList<>(item.getStreamSources());
            mainHandler.post(new Runnable() {
                @Override
                public void run() {
                    if (listener != null) listener.onSourcesResolved(sources);
                }
            });
            return;
        }
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                if (listener != null) listener.onError("Chưa có link phát cho trận này");
            }
        });
    }

    public void resolveStreamUrl(final String roomNum, final OnStreamResolvedListener listener) {
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                if (listener != null) listener.onError("Không hỗ trợ");
            }
        });
    }

    public void searchAll(final Context context, final String query, final OnDataLoadedListener listener) {
        ioExecutor.execute(new Runnable() {
            @Override
            public void run() {
                final List<SectionItem> results = new ArrayList<>();
                try {
                    String q = query != null ? query.trim().toLowerCase(Locale.ROOT) : "";
                    List<MatchItem> snapshot;
                    synchronized (cacheLock) {
                        snapshot = new ArrayList<>(cachedAllMatches);
                    }
                    if (snapshot.isEmpty()) {
                        Map<String, List<MatchItem>> grouped = getOrFetchGrouped(context, false, null);
                        for (List<MatchItem> items : grouped.values()) {
                            snapshot.addAll(items);
                        }
                    }

                    List<MatchItem> hits = new ArrayList<>();
                    for (MatchItem m : snapshot) {
                        if (matchesQuery(m, q)) {
                            hits.add(m);
                        }
                    }
                    if (!hits.isEmpty()) {
                        sortMatchesByTime(hits);
                        results.add(new SectionItem("⚽ KẾT QUẢ TÌM KIẾM \"" + query + "\"", hits));
                    }
                } catch (Exception e) {
                    Log.e(TAG, "Error searching", e);
                }
                deliverSections(listener, results);
            }
        });
    }

    private boolean matchesQuery(MatchItem item, String q) {
        if (q.isEmpty()) return true;
        return containsIgnoreCase(item.getTitle(), q)
                || containsIgnoreCase(item.getSubtitle(), q)
                || containsIgnoreCase(item.getSectionTitle(), q);
    }

    private boolean containsIgnoreCase(String text, String q) {
        return text != null && text.toLowerCase(Locale.ROOT).contains(q);
    }
}
