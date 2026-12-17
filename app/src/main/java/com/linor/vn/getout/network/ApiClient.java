package com.linor.vn.getout.network;

import android.content.Context;
import android.util.Log;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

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

import okhttp3.ConnectionPool;
import okhttp3.Dns;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;

/**
 * Centralized OkHttp + SmartDNS factory for Android TV 4.4 KitKat+.
 * - Streaming clients (getOkHttpClient / getFallbackOkHttpClient): relaxed TLS for live media CDNs.
 * - Verified OTA clients (getSecureOkHttpClient / getSecureFallbackOkHttpClient): strict TLS certificate
 *   & hostname validation backed by System CAs + bundled modern Root CAs (ota_root_cas.pem).
 */
public final class ApiClient {

    private static Context appContext;
    private static OkHttpClient sharedHttpClient;
    private static OkHttpClient fallbackHttpClient;
    private static OkHttpClient secureHttpClient;
    private static OkHttpClient secureFallbackHttpClient;
    private static OkHttpClient dohHttpClient;

    private static final long DOH_CACHE_TTL_MS = 5 * 60 * 1000L;
    private static final ConcurrentHashMap<String, DnsCacheEntry> DOH_CACHE = new ConcurrentHashMap<>();
    private static final String[] DOH_ENDPOINTS = new String[]{
            "https://1.1.1.1/dns-query?name=%s&type=A",
            "https://1.0.0.1/dns-query?name=%s&type=A",
            "https://8.8.8.8/resolve?name=%s&type=A"
    };

    private ApiClient() {
    }

    public static synchronized void init(Context context) {
        if (context != null) {
            appContext = context.getApplicationContext();
        }
    }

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

    public static synchronized OkHttpClient getOkHttpClient() {
        if (sharedHttpClient == null) {
            OkHttpClient.Builder builder = new OkHttpClient.Builder()
                    .connectTimeout(7, TimeUnit.SECONDS)
                    .readTimeout(12, TimeUnit.SECONDS)
                    .connectionPool(new ConnectionPool(5, 30, TimeUnit.SECONDS))
                    .dns(SMART_DNS)
                    .followRedirects(true)
                    .followSslRedirects(true)
                    .retryOnConnectionFailure(true);
            sharedHttpClient = TLSSocketFactory.enableTls12(builder).build();
        }
        return sharedHttpClient;
    }

    /**
     * Streaming fallback OkHttp client: forces HTTP/1.1 + Proxy.NO_PROXY while keeping SmartDNS + Conscrypt TLS.
     */
    public static synchronized OkHttpClient getFallbackOkHttpClient() {
        if (fallbackHttpClient == null) {
            OkHttpClient.Builder builder = new OkHttpClient.Builder()
                    .connectTimeout(6, TimeUnit.SECONDS)
                    .readTimeout(10, TimeUnit.SECONDS)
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

    /**
     * Verified HTTPS OkHttp client for GitHub OTA updates & remote configs (strict cert + hostname check).
     */
    public static synchronized OkHttpClient getSecureOkHttpClient() {
        if (secureHttpClient == null) {
            OkHttpClient.Builder builder = new OkHttpClient.Builder()
                    .connectTimeout(10, TimeUnit.SECONDS)
                    .readTimeout(20, TimeUnit.SECONDS)
                    .connectionPool(new ConnectionPool(4, 30, TimeUnit.SECONDS))
                    .dns(SMART_DNS)
                    .followRedirects(true)
                    .followSslRedirects(true)
                    .retryOnConnectionFailure(true);
            secureHttpClient = TLSSocketFactory.enableVerifiedTls12(builder, appContext).build();
        }
        return secureHttpClient;
    }

    /**
     * Verified HTTPS fallback client (HTTP/1.1 + Proxy.NO_PROXY) for GitHub OTA on TV boxes with broken proxy settings.
     */
    public static synchronized OkHttpClient getSecureFallbackOkHttpClient() {
        if (secureFallbackHttpClient == null) {
            OkHttpClient.Builder builder = new OkHttpClient.Builder()
                    .connectTimeout(10, TimeUnit.SECONDS)
                    .readTimeout(20, TimeUnit.SECONDS)
                    .connectionPool(new ConnectionPool(4, 20, TimeUnit.SECONDS))
                    .dns(SMART_DNS)
                    .proxy(Proxy.NO_PROXY)
                    .protocols(Collections.singletonList(Protocol.HTTP_1_1))
                    .followRedirects(true)
                    .followSslRedirects(true)
                    .retryOnConnectionFailure(true);
            secureFallbackHttpClient = TLSSocketFactory.enableVerifiedTls12(builder, appContext).build();
        }
        return secureFallbackHttpClient;
    }
}
