package com.linor.vn.getout.network;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.linor.vn.getout.model.Channel;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.Proxy;
import java.net.URLEncoder;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.ConnectionPool;
import okhttp3.Dns;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;

public class ApiClient {

    private static final String DEFAULT_SERVER = "https://tv.launchpad2.app";
    private static final String PREF_NAME = "watchtv_prefs";
    private static final String KEY_CACHE_M3U = "cached_m3u";
    private static final String KEY_LAST_CODE = "last_code";

    private final OkHttpClient httpClient;
    private final Context context;
    private static OkHttpClient sharedHttpClient;
    private static OkHttpClient fallbackHttpClient;
    private static OkHttpClient dohHttpClient;

    private static final long DOH_CACHE_TTL_MS = 5 * 60 * 1000L;
    private static final ConcurrentHashMap<String, DnsCacheEntry> DOH_CACHE = new ConcurrentHashMap<>();
    private static final String[] DOH_ENDPOINTS = new String[] {
            "https://1.1.1.1/dns-query?name=%s&type=A",
            "https://1.0.0.1/dns-query?name=%s&type=A",
            "https://8.8.8.8/resolve?name=%s&type=A"
    };

    private static final class DnsCacheEntry {
        final List<InetAddress> addresses;
        final long expiresAt;

        DnsCacheEntry(List<InetAddress> addresses, long expiresAt) {
            this.addresses = addresses;
            this.expiresAt = expiresAt;
        }
    }

    private static synchronized OkHttpClient getDohClient() {
        if (dohHttpClient == null) {
            OkHttpClient.Builder b = new OkHttpClient.Builder()
                    .connectTimeout(3, TimeUnit.SECONDS)
                    .readTimeout(4, TimeUnit.SECONDS)
                    .retryOnConnectionFailure(false);
            dohHttpClient = TLSSocketFactory.enableTls12(b).build();
        }
        return dohHttpClient;
    }

    /**
     * IPv4-first DNS with loopback/poison filtering, DoH fallback (1.1.1.1 / 1.0.0.1 / 8.8.8.8),
     * and emergency Cloudflare Anycast fallback for primary playlist hosts.
     */
    private static final Dns SMART_DNS = new Dns() {
        @Override
        public List<InetAddress> lookup(String hostname) throws UnknownHostException {
            if (hostname == null || hostname.trim().isEmpty()) {
                throw new UnknownHostException("Empty hostname");
            }
            String hostLower = hostname.trim().toLowerCase(Locale.ROOT);
            boolean allowLocal = "localhost".equals(hostLower) || "127.0.0.1".equals(hostLower);

            List<InetAddress> systemValid = null;
            try {
                List<InetAddress> sys = Dns.SYSTEM.lookup(hostname);
                systemValid = sanitizeAddresses(sys, allowLocal);
            } catch (UnknownHostException ignored) {
            }

            if (systemValid != null && !systemValid.isEmpty()) {
                return appendPlaylistFallbackIps(hostname, hostLower, systemValid);
            }

            if (allowLocal) {
                throw new UnknownHostException("Unable to resolve local host: " + hostname);
            }

            // System DNS failed or returned poisoned 127.0.0.1/0.0.0.0 -> check DoH cache & DoH servers
            DnsCacheEntry cached = DOH_CACHE.get(hostLower);
            long now = System.currentTimeMillis();
            if (cached != null && now < cached.expiresAt && !cached.addresses.isEmpty()) {
                return appendPlaylistFallbackIps(hostname, hostLower, cached.addresses);
            }

            List<InetAddress> dohResolved = resolveViaDoh(hostname, hostLower);
            if (!dohResolved.isEmpty()) {
                DOH_CACHE.put(hostLower, new DnsCacheEntry(dohResolved, now + DOH_CACHE_TTL_MS));
                Log.i("GetOutDNS", "DoH resolved " + hostLower + " -> " + dohResolved.get(0).getHostAddress());
                return appendPlaylistFallbackIps(hostname, hostLower, dohResolved);
            }

            // Emergency fallback for primary playlist hosts if ISP blocks both UDP DNS and DoH IPs
            List<InetAddress> emergency = getEmergencyPlaylistIps(hostname, hostLower);
            if (!emergency.isEmpty()) {
                Log.w("GetOutDNS", "Using emergency Cloudflare IP pool for " + hostLower);
                return emergency;
            }

            throw new UnknownHostException("Unable to resolve host \"" + hostname + "\" (System DNS & DoH failed/poisoned)");
        }
    };

    private static InetAddress withHostname(String hostname, InetAddress addr) {
        try {
            return InetAddress.getByAddress(hostname, addr.getAddress());
        } catch (Exception e) {
            return addr;
        }
    }

    private static List<InetAddress> appendPlaylistFallbackIps(String origHost, String hostLower, List<InetAddress> primary) {
        List<InetAddress> extras = getEmergencyPlaylistIps(origHost, hostLower);
        if (extras.isEmpty()) {
            return primary;
        }
        List<InetAddress> merged = new ArrayList<>(primary.size() + extras.size());
        Set<String> seen = new LinkedHashSet<>();
        for (InetAddress a : primary) {
            if (a != null && seen.add(a.getHostAddress())) {
                merged.add(a);
            }
        }
        for (InetAddress a : extras) {
            if (a != null && seen.add(a.getHostAddress())) {
                merged.add(a);
            }
        }
        return merged;
    }

    private static List<InetAddress> sanitizeAddresses(List<InetAddress> raw, boolean allowLocal) {
        List<InetAddress> ipv4 = new ArrayList<>();
        List<InetAddress> ipv6 = new ArrayList<>();
        if (raw != null) {
            for (InetAddress addr : raw) {
                if (addr == null) continue;
                if (!allowLocal && (addr.isLoopbackAddress() || addr.isAnyLocalAddress())) {
                    continue;
                }
                if (addr instanceof Inet4Address) {
                    ipv4.add(addr);
                } else {
                    ipv6.add(addr);
                }
            }
        }
        if (ipv4.isEmpty()) {
            return ipv6;
        }
        ipv4.addAll(ipv6);
        return ipv4;
    }

    private static List<InetAddress> resolveViaDoh(String origHost, String hostname) {
        List<InetAddress> results = new ArrayList<>();
        try {
            String encoded = URLEncoder.encode(hostname, "UTF-8");
            OkHttpClient client = getDohClient();
            for (String template : DOH_ENDPOINTS) {
                String url = String.format(Locale.ROOT, template, encoded);
                Request req = new Request.Builder()
                        .url(url)
                        .header("Accept", "application/dns-json")
                        .build();
                try (Response resp = client.newCall(req).execute()) {
                    if (!resp.isSuccessful() || resp.body() == null) {
                        continue;
                    }
                    String json = resp.body().string();
                    JsonObject obj = new JsonParser().parse(json).getAsJsonObject();
                    if (!obj.has("Answer") || !obj.get("Answer").isJsonArray()) {
                        continue;
                    }
                    JsonArray answers = obj.getAsJsonArray("Answer");
                    for (JsonElement el : answers) {
                        if (!el.isJsonObject()) continue;
                        JsonObject rec = el.getAsJsonObject();
                        int type = rec.has("type") ? rec.get("type").getAsInt() : 0;
                        if (type == 1 && rec.has("data")) {
                            String ip = rec.get("data").getAsString().trim();
                            if (!ip.startsWith("127.") && !"0.0.0.0".equals(ip)) {
                                for (InetAddress parsed : InetAddress.getAllByName(ip)) {
                                    if (!parsed.isLoopbackAddress() && !parsed.isAnyLocalAddress()) {
                                        results.add(withHostname(origHost, parsed));
                                    }
                                }
                            }
                        }
                    }
                    if (!results.isEmpty()) {
                        return results;
                    }
                } catch (Exception ignored) {
                }
            }
        } catch (Exception ignored) {
        }
        return results;
    }

    private static List<InetAddress> getEmergencyPlaylistIps(String origHost, String hostLower) {
        List<InetAddress> ips = new ArrayList<>();
        String[] candidates = null;
        if ("9.thethao9.workers.dev".equals(hostLower)) {
            candidates = new String[]{"162.159.135.42", "172.66.47.116", "104.21.68.103", "172.67.193.231"};
        } else if ("thtt.pages.dev".equals(hostLower)) {
            candidates = new String[]{"172.66.47.116", "172.66.44.140", "162.159.135.42", "104.21.68.103"};
        }
        if (candidates != null) {
            for (String ip : candidates) {
                try {
                    ips.add(withHostname(origHost, InetAddress.getByName(ip)));
                } catch (Exception ignored) {
                }
            }
        }
        return ips;
    }

    private static OkHttpClient.Builder createBaseBuilder() {
        OkHttpClient.Builder builder = new OkHttpClient.Builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(15, TimeUnit.SECONDS)
                .connectionPool(new ConnectionPool(5, 30, TimeUnit.SECONDS))
                .dns(SMART_DNS)
                .followRedirects(true)
                .followSslRedirects(true)
                .retryOnConnectionFailure(true);
        return TLSSocketFactory.enableTls12(builder);
    }

    public static synchronized OkHttpClient getOkHttpClient() {
        if (sharedHttpClient == null) {
            sharedHttpClient = createBaseBuilder().build();
        }
        return sharedHttpClient;
    }

    /**
     * Streaming fallback OkHttp client: forces HTTP/1.1 + Proxy.NO_PROXY while keeping SmartDNS + Conscrypt TLS.
     * Fixes Android TV broken Wi-Fi HTTP proxy configs and HLS CDNs that reset HTTP/2 connections.
     */
    public static synchronized OkHttpClient getFallbackOkHttpClient() {
        if (fallbackHttpClient == null) {
            OkHttpClient.Builder builder = new OkHttpClient.Builder()
                    .connectTimeout(8, TimeUnit.SECONDS)
                    .readTimeout(12, TimeUnit.SECONDS)
                    .connectionPool(new ConnectionPool(4, 20, TimeUnit.SECONDS))
                    .dns(SMART_DNS)
                    .proxy(Proxy.NO_PROXY)
                    .protocols(Collections.singletonList(Protocol.HTTP_1_1))
                    .followRedirects(true)
                    .followSslRedirects(true)
                    .retryOnConnectionFailure(true);
            fallbackHttpClient = TLSSocketFactory.enableTls12(builder).build();
        }
        return fallbackHttpClient;
    }

    public interface ChannelCallback {
        void onSuccess(List<Channel> channels);
        void onError(String message);
    }

    public ApiClient(Context context) {
        this.context = context.getApplicationContext();
        this.httpClient = createBaseBuilder().build();
    }

    public OkHttpClient getHttpClient() {
        return httpClient;
    }

    public void loadChannels(String codeOrUrl, final ChannelCallback callback) {
        final List<Channel> initialChannels = getCachedChannels();
        if (!initialChannels.isEmpty()) {
            callback.onSuccess(initialChannels);
        }

        final String input = (codeOrUrl != null && !codeOrUrl.trim().isEmpty()) ? codeOrUrl.trim() : "000000";

        // If it's a direct URL
        if (input.startsWith("http://") || input.startsWith("https://")) {
            fetchM3uContent(input, callback, initialChannels.isEmpty());
            return;
        }

        // Auto connect and fetch playlist from tv.launchpad2.app/code/000000
        String apiUrl = DEFAULT_SERVER + "/code/" + input.toUpperCase(Locale.ROOT) + "?type=iptv&region=VN";
        Request request = new Request.Builder()
                .url(apiUrl)
                .header("User-Agent", "LaunchPadTV/1.0.8 (Android)")
                .build();

        httpClient.newCall(request).enqueue(new Callback() {
            @Override
            public void onFailure(Call call, IOException e) {
                if (initialChannels.isEmpty()) {
                    callback.onError("Lỗi kết nối máy chủ: " + e.getMessage());
                }
            }

            @Override
            public void onResponse(Call call, Response response) throws IOException {
                if (!response.isSuccessful()) {
                    if (initialChannels.isEmpty()) {
                        callback.onError("Máy chủ bận (HTTP " + response.code() + ")");
                    }
                    return;
                }

                String jsonStr = response.body() != null ? response.body().string() : "";
                try {
                    JsonObject jsonObject = new JsonParser().parse(jsonStr).getAsJsonObject();
                    if (jsonObject.has("url")) {
                        String playlistUrl = jsonObject.get("url").getAsString();
                        fetchM3uContent(playlistUrl, callback, initialChannels.isEmpty());
                    } else if (initialChannels.isEmpty()) {
                        callback.onError("Không tìm thấy đường dẫn danh sách kênh");
                    }
                } catch (Exception e) {
                    if (initialChannels.isEmpty()) {
                        callback.onError("Lỗi phân tích dữ liệu: " + e.getMessage());
                    }
                }
            }
        });
    }

    private void fetchM3uContent(String url, final ChannelCallback callback, final boolean notifyOnError) {
        Request request = new Request.Builder()
                .url(url)
                .header("User-Agent", "Mozilla/5.0 (SMART-TV; LINUX; Tizen 10.0)")
                .build();

        httpClient.newCall(request).enqueue(new Callback() {
            @Override
            public void onFailure(Call call, IOException e) {
                if (notifyOnError) {
                    callback.onError("Lỗi tải playlist M3U: " + e.getMessage());
                }
            }

            @Override
            public void onResponse(Call call, Response response) throws IOException {
                if (!response.isSuccessful()) {
                    if (notifyOnError) {
                        callback.onError("Không tải được playlist (HTTP " + response.code() + ")");
                    }
                    return;
                }

                String m3uContent = response.body() != null ? response.body().string() : "";
                if (m3uContent.length() > 50) {
                    saveM3uCache(m3uContent);
                }

                List<Channel> channels = M3uParser.parse(m3uContent);
                if (!channels.isEmpty()) {
                    callback.onSuccess(channels);
                } else if (notifyOnError) {
                    callback.onError("Playlist không có kênh nào khả dụng");
                }
            }
        });
    }

    private void saveM3uCache(String content) {
        SharedPreferences sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        sp.edit().putString(KEY_CACHE_M3U, content).apply();
    }

    public void clearAllChannels() {
        SharedPreferences sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        sp.edit().clear().apply();
    }

    public List<Channel> getCachedChannels() {
        SharedPreferences sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        String cached = sp.getString(KEY_CACHE_M3U, null);
        if (cached != null && !cached.trim().isEmpty()) {
            List<Channel> list = M3uParser.parse(cached);
            if (!list.isEmpty()) {
                return list;
            }
        }
        return loadAssetChannels();
    }

    public List<Channel> loadAssetChannels() {
        try (InputStream is = context.getAssets().open("default_channels.m3u");
             ByteArrayOutputStream buffer = new ByteArrayOutputStream()) {
            int nRead;
            byte[] data = new byte[8192];
            while ((nRead = is.read(data, 0, data.length)) != -1) {
                buffer.write(data, 0, nRead);
            }
            buffer.flush();
            String m3u = new String(buffer.toByteArray(), "UTF-8");
            return M3uParser.parse(m3u);
        } catch (Exception e) {
            e.printStackTrace();
            return new ArrayList<>();
        }
    }
}
